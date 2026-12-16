package com.example.data.repository

import android.content.Context
import android.net.Uri
import android.provider.DocumentsContract
import android.provider.OpenableColumns
import com.example.data.archive.ComicArchiveEngine
import com.example.data.archive.ComicArchiveException
import com.example.data.archive.ComicMetadataParser
import com.example.data.archive.DetectedArchiveFormat
import com.example.data.archive.SmartFolderMatcher
import com.example.data.local.ComicDao
import com.example.data.local.ComicEntity
import com.example.data.local.ReaderPreferences
import com.example.data.local.ReadingMode
import com.example.data.local.SaveDestination
import com.example.data.notifications.DownloadNotificationHelper
import com.example.data.remote.DriveFileDto
import com.example.data.remote.NetworkModule
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.withContext
import okhttp3.Request
import java.io.File
import java.io.FileOutputStream
import java.util.UUID

data class ActiveTransfer(
    val key: String,
    val title: String,
    val progress: Float, // 0f..1f, negative = indeterminate
    val statusText: String
)

data class SavedComicResult(
    val comic: ComicEntity,
    val folderSummary: String
)

class ComicRepository(
    private val context: Context,
    private val comicDao: ComicDao,
    val archiveEngine: ComicArchiveEngine,
    private val readerPreferences: ReaderPreferences
) {
    private val smartStorage = SmartStorageManager(context)

    val allComicsFlow: Flow<List<ComicEntity>> = comicDao.observeAllComics()

    private val _activeTransfers = MutableStateFlow<Map<String, ActiveTransfer>>(emptyMap())
    val activeTransfers: StateFlow<Map<String, ActiveTransfer>> = _activeTransfers.asStateFlow()

    // Session-scoped OAuth2 Bearer token for Google Drive REST API v3 (never logged or written to disk)
    private val _driveAccessToken = MutableStateFlow("")
    val driveAccessToken: StateFlow<String> = _driveAccessToken.asStateFlow()

    fun setDriveAccessToken(token: String) {
        _driveAccessToken.value = token.trim()
    }

    fun observeComic(comicId: Long): Flow<ComicEntity?> = comicDao.observeComicById(comicId)

    suspend fun getComic(comicId: Long): ComicEntity? = comicDao.getComicById(comicId)

    suspend fun importFromUri(
        uri: Uri,
        sourceLabel: String = "Google Drive / Local"
    ): Result<SavedComicResult> = withContext(Dispatchers.IO) {
        val transferKey = "uri_${uri.hashCode()}"
        val displayName = resolveDisplayName(uri) ?: "quadrinho_${System.currentTimeMillis()}.cbz"
        updateTransfer(transferKey, displayName, -1f, "Importando para coleção offline…")

        runCatching {
            val tempFile = File(archiveEngine.comicsDir, "import_${UUID.randomUUID()}.tmp")
            context.contentResolver.openInputStream(uri)?.use { input ->
                FileOutputStream(tempFile).use { output ->
                    input.copyTo(output, bufferSize = 32 * 1024)
                }
            } ?: throw ComicArchiveException("Não foi possível ler o arquivo selecionado.")

            finalizeImportedFile(
                tempFile = tempFile,
                originalFileName = displayName,
                sourceLabel = sourceLabel,
                driveFileId = null,
                applyExternalDestinationSync = false
            )
        }.also {
            removeTransfer(transferKey)
        }
    }

    suspend fun importFolderTree(treeUri: Uri): Result<Int> = withContext(Dispatchers.IO) {
        val transferKey = "folder_${treeUri.hashCode()}"
        updateTransfer(transferKey, "Pasta selecionada", -1f, "Procurando arquivos CBR e CBZ…")
        runCatching {
            val rootDocId = DocumentsContract.getTreeDocumentId(treeUri)
            val comicUris = mutableListOf<Pair<Uri, String>>()
            collectComicDocsFromTree(treeUri, rootDocId, comicUris, maxDepth = 3)
            if (comicUris.isEmpty()) {
                throw ComicArchiveException("Nenhum arquivo .CBR ou .CBZ encontrado nesta pasta.")
            }

            var importedCount = 0
            comicUris.forEachIndexed { index, (docUri, name) ->
                updateTransfer(
                    transferKey,
                    name,
                    (index + 1).toFloat() / comicUris.size.toFloat(),
                    "Importando ${index + 1} de ${comicUris.size}…"
                )
                val res = importFromUri(docUri, sourceLabel = "Pasta Local")
                if (res.isSuccess) importedCount++
            }
            importedCount
        }.also {
            removeTransfer(transferKey)
        }
    }

    /**
     * Downloads a shared Google Drive file link directly to offline storage.
     */
    suspend fun importFromDriveShareLink(rawLink: String): Result<SavedComicResult> = withContext(Dispatchers.IO) {
        val fileId = extractDriveFileId(rawLink)
            ?: return@withContext Result.failure(
                ComicArchiveException("Link do Google Drive inválido. Cole um link de arquivo compartilhado (drive.google.com/file/d/…).")
            )

        val existing = comicDao.getComicByDriveFileId(fileId)
        if (existing != null && File(existing.filePath).exists()) {
            return@withContext Result.success(
                SavedComicResult(existing, "Já disponível na sua estante offline.")
            )
        }

        val transferKey = "drive_link_$fileId"
        updateTransfer(transferKey, "Arquivo do Google Drive", -1f, "Conectando ao Google Drive…")

        runCatching {
            val primaryUrl = "https://drive.usercontent.google.com/download?id=$fileId&export=download&confirm=t"
            downloadArchiveToOffline(
                transferKey = transferKey,
                url = primaryUrl,
                authorizationHeader = null,
                fallbackTitle = "Quadrinho Drive ($fileId)",
                explicitSeries = null,
                explicitVolume = null,
                explicitAuthor = "",
                sourceLabel = "Google Drive",
                driveFileId = fileId,
                applyExternalDestinationSync = false
            )
        }.also {
            removeTransfer(transferKey)
        }
    }

    /**
     * Safely downloads a direct HTTPS .cbz / .cbr URL (e.g. from an open repository),
     * validates archive magic bytes, and automatically saves into a smart-matched folder
     * on Android and/or Google Drive according to user destination preference.
     */
    suspend fun downloadDirectSafeArchiveUrl(
        rawUrl: String,
        preferredSeriesName: String? = null
    ): Result<SavedComicResult> = withContext(Dispatchers.IO) {
        val cleanUrl = rawUrl.trim()
        if (!NetworkModule.isSafeHttpsUrl(cleanUrl)) {
            return@withContext Result.failure(
                ComicArchiveException("Por segurança, apenas links diretos HTTPS públicos são aceitos.")
            )
        }
        // If user pasted a Google Drive share link, delegate to the Drive link handler
        if (cleanUrl.contains("drive.google.com", ignoreCase = true)) {
            return@withContext importFromDriveShareLink(cleanUrl)
        }

        val urlFileName = Uri.parse(cleanUrl).lastPathSegment
            ?.substringAfterLast('/')
            ?.takeIf { it.isNotBlank() }
            ?: "quadrinho_download.cbz"

        val transferKey = "direct_${cleanUrl.hashCode()}"
        updateTransfer(transferKey, urlFileName, 0f, "Baixando e verificando segurança do arquivo…")

        runCatching {
            downloadArchiveToOffline(
                transferKey = transferKey,
                url = cleanUrl,
                authorizationHeader = null,
                fallbackTitle = urlFileName,
                explicitSeries = preferredSeriesName?.takeIf { it.isNotBlank() },
                explicitVolume = null,
                explicitAuthor = "",
                sourceLabel = "Download Seguro",
                driveFileId = null,
                applyExternalDestinationSync = true
            )
        }.also {
            removeTransfer(transferKey)
        }
    }

    /**
     * Lists .cbz and .cbr files from the user's Google Drive via Drive REST API v3.
     */
    suspend fun listDriveApiFiles(accessToken: String, searchTerm: String = ""): Result<List<DriveFileDto>> =
        withContext(Dispatchers.IO) {
            runCatching {
                val cleanToken = accessToken.trim().removePrefix("Bearer ").trim()
                if (cleanToken.isBlank()) {
                    throw ComicArchiveException("Informe um token OAuth2 válido do Google Drive.")
                }
                _driveAccessToken.value = cleanToken
                val sanitizedSearch = searchTerm.trim().replace("'", "\\'")
                val query = buildString {
                    append("(name contains '.cbz' or name contains '.cbr' or mimeType = 'application/vnd.comicbook+zip' or mimeType = 'application/vnd.comicbook-rar') and trashed = false")
                    if (sanitizedSearch.isNotBlank()) {
                        append(" and name contains '$sanitizedSearch'")
                    }
                }
                NetworkModule.googleDriveApi.listComicFiles(
                    authorization = "Bearer $cleanToken",
                    query = query
                ).files
            }
        }

    suspend fun downloadFromDriveApi(
        accessToken: String,
        driveFile: DriveFileDto
    ): Result<SavedComicResult> = withContext(Dispatchers.IO) {
        val existing = comicDao.getComicByDriveFileId(driveFile.id)
        if (existing != null && File(existing.filePath).exists()) {
            return@withContext Result.success(
                SavedComicResult(existing, "Já disponível na sua estante offline.")
            )
        }

        val cleanToken = accessToken.trim().removePrefix("Bearer ").trim()
        _driveAccessToken.value = cleanToken
        val transferKey = "drive_api_${driveFile.id}"
        updateTransfer(transferKey, driveFile.name, 0f, "Baixando do Google Drive…")

        runCatching {
            val downloadUrl = "https://www.googleapis.com/drive/v3/files/${driveFile.id}?alt=media"
            downloadArchiveToOffline(
                transferKey = transferKey,
                url = downloadUrl,
                authorizationHeader = "Bearer $cleanToken",
                fallbackTitle = driveFile.name,
                explicitSeries = null,
                explicitVolume = null,
                explicitAuthor = "",
                sourceLabel = "Google Drive",
                driveFileId = driveFile.id,
                applyExternalDestinationSync = false
            )
        }.also {
            removeTransfer(transferKey)
        }
    }

    suspend fun downloadOnlineComic(item: OnlineDownloadableComic): Result<SavedComicResult> =
        withContext(Dispatchers.IO) {
            if (!NetworkModule.isSafeHttpsUrl(item.downloadUrl)) {
                return@withContext Result.failure(ComicArchiveException("URL de download não permitida."))
            }
            val transferKey = "online_${item.id}"
            updateTransfer(transferKey, item.title, 0f, "Baixando ${item.format} com verificação segura…")

            runCatching {
                val parsed = ComicMetadataParser.parseFilename(item.title)
                downloadArchiveToOffline(
                    transferKey = transferKey,
                    url = item.downloadUrl,
                    authorizationHeader = null,
                    fallbackTitle = item.fileName,
                    explicitSeries = parsed.seriesName,
                    explicitVolume = parsed.volumeNumber,
                    explicitAuthor = item.author,
                    sourceLabel = item.source,
                    driveFileId = "ia_${item.id}",
                    overrideTitle = item.title,
                    overrideSynopsis = item.description,
                    applyExternalDestinationSync = true
                )
            }.also {
                removeTransfer(transferKey)
            }
        }

    /**
     * Uploads an already-offline comic into a fuzzy-matched (or newly created) folder in Google Drive.
     */
    suspend fun uploadExistingComicToDrive(comic: ComicEntity): Result<SmartSaveOutcome> =
        withContext(Dispatchers.IO) {
            val token = _driveAccessToken.value.trim()
            if (token.isBlank()) {
                return@withContext Result.failure(
                    ComicArchiveException("Conecte um token OAuth2 do Google Drive na aba Drive primeiro.")
                )
            }
            val file = File(comic.filePath)
            if (!file.exists()) {
                return@withContext Result.failure(
                    ComicArchiveException("Arquivo offline não encontrado no aparelho.")
                )
            }
            val settings = readerPreferences.settingsFlow.first()
            val transferKey = "upload_drive_${comic.id}"
            updateTransfer(transferKey, comic.title, -1f, "Salvando na pasta inteligente do Google Drive…")
            try {
                smartStorage.uploadToGoogleDriveSmartFolder(
                    accessToken = token,
                    driveRootFolderName = settings.driveRootFolderName,
                    seriesName = comic.seriesName.ifBlank { comic.title },
                    sourceFile = file,
                    desiredFileName = comic.title,
                    format = comic.format
                )
            } finally {
                removeTransfer(transferKey)
            }
        }

    suspend fun downloadAndApplyCover(comicId: Long, imageUrl: String): Result<String> =
        withContext(Dispatchers.IO) {
            if (!NetworkModule.isSafeHttpsUrl(imageUrl)) {
                return@withContext Result.failure(ComicArchiveException("Endereço de imagem inválido."))
            }
            runCatching {
                val request = Request.Builder().url(imageUrl).build()
                NetworkModule.okHttpClient.newCall(request).execute().use { response ->
                    if (!response.isSuccessful) {
                        throw ComicArchiveException("Falha ao baixar capa (HTTP ${response.code}).")
                    }
                    val body = response.body ?: throw ComicArchiveException("Imagem vazia.")
                    val coverFile = File(archiveEngine.coversDir, "cover_net_${UUID.randomUUID()}.jpg")
                    body.byteStream().use { input ->
                        FileOutputStream(coverFile).use { output ->
                            input.copyTo(output)
                        }
                    }
                    comicDao.getComicById(comicId)?.coverPath?.let { oldPath ->
                        val oldFile = File(oldPath)
                        if (oldFile.exists() && oldFile.canonicalPath.startsWith(archiveEngine.coversDir.canonicalPath)) {
                            oldFile.delete()
                        }
                    }
                    comicDao.updateCoverPath(comicId, coverFile.absolutePath)
                    coverFile.absolutePath
                }
            }
        }

    suspend fun updateReadingProgress(
        comicId: Long,
        currentPage: Int,
        totalPages: Int
    ) {
        val completed = totalPages > 0 && currentPage >= totalPages - 1
        comicDao.updateReadingProgress(
            comicId = comicId,
            currentPage = currentPage.coerceAtLeast(0),
            totalPages = totalPages,
            isCompleted = completed,
            lastReadAt = System.currentTimeMillis()
        )
    }

    suspend fun toggleFavorite(comic: ComicEntity) {
        comicDao.updateFavorite(comic.id, !comic.isFavorite)
    }

    suspend fun updateReadingMode(comicId: Long, mode: ReadingMode) {
        comicDao.updateReadingMode(comicId, mode.name)
    }

    suspend fun toggleBookmark(comic: ComicEntity, pageIndex: Int): Set<Int> {
        val current = comic.bookmarkedPages.toMutableSet()
        if (!current.add(pageIndex)) {
            current.remove(pageIndex)
        }
        val csv = current.sorted().joinToString(",")
        comicDao.updateBookmarks(comic.id, csv)
        return current
    }

    suspend fun updateComicMetadata(
        comic: ComicEntity,
        title: String,
        seriesName: String,
        volumeNumber: Int?,
        author: String,
        readingMode: ReadingMode
    ) {
        comicDao.updateComic(
            comic.copy(
                title = title.trim().ifBlank { comic.title },
                seriesName = seriesName.trim().ifBlank { comic.seriesName },
                volumeNumber = volumeNumber,
                author = author.trim(),
                readingMode = readingMode.name
            )
        )
    }

    suspend fun deleteComic(comic: ComicEntity) = withContext(Dispatchers.IO) {
        comicDao.deleteComicById(comic.id)
        val file = File(comic.filePath)
        archiveEngine.clearCbrCacheFor(file)
        if (file.exists() && file.canonicalPath.startsWith(archiveEngine.comicsDir.canonicalPath)) {
            file.delete()
        }
        comic.coverPath?.let { cover ->
            val coverFile = File(cover)
            if (coverFile.exists() && coverFile.canonicalPath.startsWith(archiveEngine.coversDir.canonicalPath)) {
                coverFile.delete()
            }
        }
    }

    private suspend fun downloadArchiveToOffline(
        transferKey: String,
        url: String,
        authorizationHeader: String?,
        fallbackTitle: String,
        explicitSeries: String?,
        explicitVolume: Int?,
        explicitAuthor: String,
        sourceLabel: String,
        driveFileId: String?,
        overrideTitle: String? = null,
        overrideSynopsis: String = "",
        applyExternalDestinationSync: Boolean = true
    ): SavedComicResult {
        val reqBuilder = Request.Builder().url(url)
        if (!authorizationHeader.isNullOrBlank()) {
            reqBuilder.header("Authorization", authorizationHeader)
        }

        val tempFile = File(archiveEngine.comicsDir, "dl_${UUID.randomUUID()}.tmp")
        var resolvedFileName = fallbackTitle

        try {
            NetworkModule.okHttpClient.newCall(reqBuilder.build()).execute().use { response ->
                if (!response.isSuccessful) {
                    val hint = if (response.code == 401 || response.code == 403) {
                        "Acesso negado (HTTP ${response.code}). Verifique se o link está liberado ou se o token é válido."
                    } else {
                        "Falha no download (HTTP ${response.code})."
                    }
                    throw ComicArchiveException(hint)
                }

                val contentDisposition = response.header("Content-Disposition")
                extractFilenameFromHeader(contentDisposition)?.let { resolvedFileName = it }

                val contentType = response.header("Content-Type").orEmpty().lowercase()
                if (contentType.contains("text/html")) {
                    throw ComicArchiveException(
                        "O link retornou uma página HTML em vez de um arquivo .CBR/.CBZ válido."
                    )
                }

                val body = response.body ?: throw ComicArchiveException("Resposta de download vazia.")
                val totalBytes = body.contentLength()
                var downloaded = 0L

                body.byteStream().use { input ->
                    FileOutputStream(tempFile).use { output ->
                        val buffer = ByteArray(32 * 1024)
                        while (true) {
                            val read = input.read(buffer)
                            if (read == -1) break
                            output.write(buffer, 0, read)
                            downloaded += read
                            val progress = if (totalBytes > 0L) {
                                (downloaded.toFloat() / totalBytes.toFloat()).coerceIn(0f, 1f)
                            } else {
                                -1f
                            }
                            updateTransfer(
                                transferKey,
                                overrideTitle ?: resolvedFileName,
                                progress,
                                if (totalBytes > 0L) {
                                    "${ComicMetadataParser.formatFileSize(downloaded)} / ${ComicMetadataParser.formatFileSize(totalBytes)}"
                                } else {
                                    "Baixado ${ComicMetadataParser.formatFileSize(downloaded)}…"
                                }
                            )
                        }
                    }
                }
            }

            return finalizeImportedFile(
                tempFile = tempFile,
                originalFileName = resolvedFileName,
                sourceLabel = sourceLabel,
                driveFileId = driveFileId,
                overrideTitle = overrideTitle,
                overrideSeries = explicitSeries,
                overrideVolume = explicitVolume,
                overrideAuthor = explicitAuthor,
                overrideSynopsis = overrideSynopsis,
                applyExternalDestinationSync = applyExternalDestinationSync
            )
        } catch (t: Throwable) {
            if (tempFile.exists()) tempFile.delete()
            throw t
        }
    }

    private suspend fun finalizeImportedFile(
        tempFile: File,
        originalFileName: String,
        sourceLabel: String,
        driveFileId: String?,
        overrideTitle: String? = null,
        overrideSeries: String? = null,
        overrideVolume: Int? = null,
        overrideAuthor: String = "",
        overrideSynopsis: String = "",
        applyExternalDestinationSync: Boolean = true
    ): SavedComicResult {
        // Strict binary magic-byte validation (blocks HTML, APK, DEX, EXE, scripts)
        val detected = archiveEngine.detectArchiveFormat(tempFile)
        val formatLabel = when (detected) {
            DetectedArchiveFormat.ZIP_CBZ -> "CBZ"
            DetectedArchiveFormat.RAR4_CBR -> "CBR"
            DetectedArchiveFormat.RAR5_UNSUPPORTED -> {
                tempFile.delete()
                throw ComicArchiveException("Este CBR usa RAR5 (não suportado). Use arquivos CBZ ou CBR (RAR4).")
            }
            DetectedArchiveFormat.UNKNOWN -> {
                tempFile.delete()
                throw ComicArchiveException("Download bloqueado por segurança: arquivo não é um CBZ ou CBR válido.")
            }
        }

        val parsed = ComicMetadataParser.parseFilename(originalFileName)
        val finalTitle = overrideTitle?.takeIf { it.isNotBlank() } ?: parsed.title
        val finalSeries = overrideSeries?.takeIf { it.isNotBlank() } ?: parsed.seriesName

        // 1. Place inside fuzzy-matched (or newly created) series folder on Android
        val (seriesDir, localFolderOutcome) = smartStorage.resolveAppSeriesFolder(
            comicsRoot = archiveEngine.comicsDir,
            seriesName = finalSeries
        )
        val ext = if (formatLabel == "CBR") "cbr" else "cbz"
        val safeBase = SmartFolderMatcher.sanitizeFolderName(finalTitle)
            .take(48)
            .ifBlank { "quadrinho" }
        val finalFile = File(seriesDir, "${safeBase}_${UUID.randomUUID().toString().take(6)}.$ext")
        if (!tempFile.renameTo(finalFile)) {
            tempFile.copyTo(finalFile, overwrite = true)
            tempFile.delete()
        }

        val (coverPath, totalPages) = try {
            archiveEngine.extractCoverImage(finalFile)
        } catch (t: Throwable) {
            finalFile.delete()
            throw t
        }

        // 2. Sync to user's chosen destination (Android SAF folder and/or Google Drive smart folder)
        val summaryParts = mutableListOf<String>()
        summaryParts.add(
            if (localFolderOutcome.matchedExisting) {
                "Android: pasta existente \"${localFolderOutcome.folderName}\""
            } else {
                "Android: pasta \"${localFolderOutcome.folderName}\" criada"
            }
        )

        var resolvedDriveId = driveFileId
        if (applyExternalDestinationSync) {
            val settings = readerPreferences.settingsFlow.first()
            val shouldExportAndroidSaf = (settings.saveDestination == SaveDestination.ANDROID_SAF_FOLDER ||
                settings.saveDestination == SaveDestination.BOTH_ANDROID_AND_DRIVE) &&
                !settings.androidExportTreeUri.isNullOrBlank()

            if (shouldExportAndroidSaf) {
                val safResult = smartStorage.exportToAndroidSafFolder(
                    treeUriString = settings.androidExportTreeUri.orEmpty(),
                    seriesName = finalSeries,
                    sourceFile = finalFile,
                    desiredFileName = finalTitle,
                    format = formatLabel
                )
                safResult.onSuccess { outcome ->
                    summaryParts.add(
                        if (outcome.matchedExisting) {
                            "Meus Arquivos: pasta \"${outcome.folderName}\""
                        } else {
                            "Meus Arquivos: nova pasta \"${outcome.folderName}\""
                        }
                    )
                }
            }

            val shouldUploadDrive = settings.saveDestination == SaveDestination.GOOGLE_DRIVE ||
                settings.saveDestination == SaveDestination.BOTH_ANDROID_AND_DRIVE
            if (shouldUploadDrive) {
                val token = _driveAccessToken.value.trim()
                if (token.isNotBlank()) {
                    val driveRes = smartStorage.uploadToGoogleDriveSmartFolder(
                        accessToken = token,
                        driveRootFolderName = settings.driveRootFolderName,
                        seriesName = finalSeries,
                        sourceFile = finalFile,
                        desiredFileName = finalTitle,
                        format = formatLabel
                    )
                    driveRes.onSuccess { outcome ->
                        if (outcome.driveFileId != null) resolvedDriveId = outcome.driveFileId
                        summaryParts.add(
                            if (outcome.matchedExisting) {
                                "Drive: pasta existente \"${outcome.folderName}\""
                            } else {
                                "Drive: pasta \"${outcome.folderName}\" criada"
                            }
                        )
                    }.onFailure {
                        summaryParts.add("Drive pendente (conecte token com permissão de escrita na aba Drive)")
                    }
                } else {
                    summaryParts.add("Drive: conecte token na aba Drive para backup automático")
                }
            }
        }

        val entity = ComicEntity(
            title = finalTitle,
            seriesName = finalSeries,
            volumeNumber = overrideVolume ?: parsed.volumeNumber,
            author = overrideAuthor,
            synopsis = overrideSynopsis,
            format = formatLabel,
            filePath = finalFile.absolutePath,
            coverPath = coverPath,
            fileSizeBytes = finalFile.length(),
            totalPages = totalPages,
            currentPage = 0,
            sourceLabel = sourceLabel,
            driveFileId = resolvedDriveId,
            addedAt = System.currentTimeMillis()
        )
        val insertedId = comicDao.insertComic(entity)
        val folderSummary = summaryParts.joinToString(" • ")
        if (applyExternalDestinationSync) {
            DownloadNotificationHelper.notifyComicDownloaded(
                context = context,
                title = finalTitle,
                folderSummary = folderSummary
            )
        }
        return SavedComicResult(
            comic = entity.copy(id = insertedId),
            folderSummary = folderSummary
        )
    }

    private fun collectComicDocsFromTree(
        treeUri: Uri,
        parentDocId: String,
        results: MutableList<Pair<Uri, String>>,
        maxDepth: Int
    ) {
        if (maxDepth < 0) return
        val childrenUri = DocumentsContract.buildChildDocumentsUriUsingTree(treeUri, parentDocId)
        val projection = arrayOf(
            DocumentsContract.Document.COLUMN_DOCUMENT_ID,
            DocumentsContract.Document.COLUMN_DISPLAY_NAME,
            DocumentsContract.Document.COLUMN_MIME_TYPE
        )
        context.contentResolver.query(childrenUri, projection, null, null, null)?.use { cursor ->
            val idIdx = cursor.getColumnIndexOrThrow(DocumentsContract.Document.COLUMN_DOCUMENT_ID)
            val nameIdx = cursor.getColumnIndexOrThrow(DocumentsContract.Document.COLUMN_DISPLAY_NAME)
            val mimeIdx = cursor.getColumnIndexOrThrow(DocumentsContract.Document.COLUMN_MIME_TYPE)
            while (cursor.moveToNext()) {
                val docId = cursor.getString(idIdx) ?: continue
                val name = cursor.getString(nameIdx) ?: continue
                val mime = cursor.getString(mimeIdx) ?: ""
                if (mime == DocumentsContract.Document.MIME_TYPE_DIR) {
                    collectComicDocsFromTree(treeUri, docId, results, maxDepth - 1)
                } else {
                    val lower = name.lowercase()
                    if (lower.endsWith(".cbz") || lower.endsWith(".cbr")) {
                        val docUri = DocumentsContract.buildDocumentUriUsingTree(treeUri, docId)
                        results.add(docUri to name)
                    }
                }
            }
        }
    }

    private fun resolveDisplayName(uri: Uri): String? {
        context.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)
            ?.use { cursor ->
                if (cursor.moveToFirst()) {
                    val idx = cursor.getColumnIndex(OpenableColumns.DISPLAY_NAME)
                    if (idx >= 0) return cursor.getString(idx)
                }
            }
        return uri.lastPathSegment?.substringAfterLast('/')
    }

    private fun extractDriveFileId(input: String): String? {
        val trimmed = input.trim()
        val patterns = listOf(
            Regex("""/file/d/([a-zA-Z0-9_-]{15,})"""),
            Regex("""[?&]id=([a-zA-Z0-9_-]{15,})"""),
            Regex("""^([a-zA-Z0-9_-]{20,60})$""")
        )
        for (regex in patterns) {
            val match = regex.find(trimmed)
            if (match != null) return match.groupValues[1]
        }
        return null
    }

    private fun extractFilenameFromHeader(header: String?): String? {
        if (header.isNullOrBlank()) return null
        val utf8Match = Regex("""filename\*=UTF-8''([^;\r\n]+)""", RegexOption.IGNORE_CASE).find(header)
        if (utf8Match != null) {
            return runCatching { java.net.URLDecoder.decode(utf8Match.groupValues[1], "UTF-8") }.getOrNull()
        }
        val quotedMatch = Regex("""filename="?([^";\r\n]+)"?""", RegexOption.IGNORE_CASE).find(header)
        return quotedMatch?.groupValues?.get(1)?.trim()
    }

    private fun updateTransfer(key: String, title: String, progress: Float, statusText: String) {
        _activeTransfers.update { current ->
            current + (key to ActiveTransfer(key, title, progress, statusText))
        }
    }

    private fun removeTransfer(key: String) {
        _activeTransfers.update { it - key }
    }
}
