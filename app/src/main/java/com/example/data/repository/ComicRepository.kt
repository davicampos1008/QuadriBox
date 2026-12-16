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
import java.util.ArrayDeque
import java.util.UUID
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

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

data class BatchImportResult(
    val importedCount: Int,
    val skippedCount: Int,
    val foldersScanned: Int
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
        sourceLabel: String = "Google Drive / Local",
        overrideSeries: String? = null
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
                overrideSeries = overrideSeries?.takeIf { it.isNotBlank() },
                applyExternalDestinationSync = false
            )
        }.also {
            removeTransfer(transferKey)
        }
    }

    suspend fun importFolderTree(treeUri: Uri): Result<BatchImportResult> = withContext(Dispatchers.IO) {
        val transferKey = "folder_${treeUri.hashCode()}"
        updateTransfer(transferKey, "Pasta selecionada", -1f, "Varrendo pasta e subpastas por CBR, CBZ e PDF…")
        runCatching {
            val rootDocId = DocumentsContract.getTreeDocumentId(treeUri)
            val comicDocs = mutableListOf<Triple<Uri, String, String?>>()
            var foldersScanned = 1
            collectComicDocsFromTree(
                treeUri = treeUri,
                parentDocId = rootDocId,
                currentFolderName = null,
                results = comicDocs,
                maxDepth = 8,
                onFolderEntered = { foldersScanned++ }
            )
            if (comicDocs.isEmpty()) {
                throw ComicArchiveException("Nenhum arquivo .CBR, .CBZ ou .PDF encontrado nesta pasta ou subpastas.")
            }

            var importedCount = 0
            var skippedCount = 0
            comicDocs.forEachIndexed { index, (docUri, name, subFolderName) ->
                updateTransfer(
                    transferKey,
                    name,
                    (index + 1).toFloat() / comicDocs.size.toFloat(),
                    "Importando ${index + 1} de ${comicDocs.size} ($foldersScanned pastas)…"
                )
                val res = importFromUri(
                    uri = docUri,
                    sourceLabel = "Pasta Local / Drive",
                    overrideSeries = subFolderName
                )
                if (res.isSuccess) importedCount++ else skippedCount++
            }
            BatchImportResult(
                importedCount = importedCount,
                skippedCount = skippedCount,
                foldersScanned = foldersScanned
            )
        }.also {
            removeTransfer(transferKey)
        }
    }

    /**
     * Imports either a shared Google Drive file link OR an entire shared Google Drive folder
     * (recursively traversing all nested subfolders and .cbz/.cbr files).
     */
    suspend fun importFromDriveLinkOrFolder(rawLink: String): Result<String> = withContext(Dispatchers.IO) {
        val folderId = extractDriveFolderId(rawLink)
        if (folderId != null) {
            val token = _driveAccessToken.value.trim()
            val batchRes = if (token.isNotBlank()) {
                importDriveApiFolderRecursive(token, folderId, "Pasta do Drive")
            } else {
                importPublicDriveFolderLinkRecursive(folderId)
            }
            return@withContext batchRes.map { batch ->
                buildBatchImportMessage(batch, "Pasta do Google Drive")
            }
        }
        importFromDriveShareLink(rawLink).map { saved ->
            "\"${saved.comic.title}\" salvo! ${saved.folderSummary}"
        }
    }

    /**
     * Downloads a shared Google Drive file link directly to offline storage.
     */
    suspend fun importFromDriveShareLink(
        rawLink: String,
        explicitSeries: String? = null
    ): Result<SavedComicResult> = withContext(Dispatchers.IO) {
        val fileId = extractDriveFileId(rawLink)
            ?: return@withContext Result.failure(
                ComicArchiveException("Link do Google Drive inválido. Cole um link de arquivo (/file/d/…) ou pasta (/drive/folders/…).")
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
                explicitSeries = explicitSeries,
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
     * Recursively crawls a public shared Google Drive folder (including nested subfolders)
     * via HTTPS embeddedfolderview and imports every valid .cbz/.cbr file found.
     */
    private suspend fun importPublicDriveFolderLinkRecursive(rootFolderId: String): Result<BatchImportResult> =
        withContext(Dispatchers.IO) {
            if (!SAFE_DRIVE_ID_REGEX.matches(rootFolderId)) {
                return@withContext Result.failure(ComicArchiveException("ID de pasta do Google Drive inválido."))
            }
            val transferKey = "drive_pub_folder_$rootFolderId"
            updateTransfer(transferKey, "Pasta do Google Drive", -1f, "Varrendo pasta e subpastas compartilhadas…")

            runCatching {
                data class FolderQueueItem(val id: String, val name: String?, val depth: Int)
                data class DiscoveredFile(val id: String, val name: String, val folderSeries: String?)

                val queue = ArrayDeque<FolderQueueItem>()
                val visitedFolders = mutableSetOf<String>()
                val discoveredFiles = linkedMapOf<String, DiscoveredFile>()
                queue.add(FolderQueueItem(rootFolderId, null, 0))
                visitedFolders.add(rootFolderId)

                var foldersScanned = 0
                val maxDepth = 6
                val maxFilesCap = 120

                val entryBlockRegex = Regex(
                    """href="https://drive\.google\.com/(file/d|drive/folders)/([a-zA-Z0-9_-]{15,})[^"]*"[^>]*>(.*?)</a>""",
                    setOf(RegexOption.IGNORE_CASE, RegexOption.DOT_MATCHES_ALL)
                )
                val htmlTagRegex = Regex("""<[^>]+>""")

                while (queue.isNotEmpty() && discoveredFiles.size < maxFilesCap) {
                    val current = queue.removeFirst()
                    foldersScanned++
                    updateTransfer(
                        transferKey,
                        current.name ?: "Pasta do Google Drive",
                        -1f,
                        "Escaneando $foldersScanned pasta(s) • ${discoveredFiles.size} HQ(s) encontrada(s)…"
                    )

                    val viewUrl = "https://drive.google.com/embeddedfolderview?id=${current.id}#list"
                    val html = runCatching {
                        val req = Request.Builder()
                            .url(viewUrl)
                            .header("User-Agent", "Mozilla/5.0 (Android 14; Mobile) QuadriBox/1.1")
                            .build()
                        NetworkModule.okHttpClient.newCall(req).execute().use { resp ->
                            if (!resp.isSuccessful) "" else resp.body?.string().orEmpty()
                        }
                    }.getOrDefault("")

                    if (html.isBlank()) continue

                    entryBlockRegex.findAll(html).forEach { match ->
                        val kind = match.groupValues[1].lowercase()
                        val itemId = match.groupValues[2]
                        val rawTitle = htmlTagRegex.replace(match.groupValues[3], " ")
                            .replace("&amp;", "&")
                            .replace("&quot;", "\"")
                            .replace("&#39;", "'")
                            .replace(Regex("""\s+"""), " ")
                            .trim()

                        if (kind == "drive/folders") {
                            if (current.depth < maxDepth && visitedFolders.add(itemId)) {
                                queue.add(
                                    FolderQueueItem(
                                        id = itemId,
                                        name = rawTitle.ifBlank { current.name },
                                        depth = current.depth + 1
                                    )
                                )
                            }
                        } else if (kind == "file/d") {
                            val lower = rawTitle.lowercase()
                            val looksLikeComic = lower.endsWith(".cbz") || lower.endsWith(".cbr") || lower.endsWith(".pdf") ||
                                lower.contains(".cbz") || lower.contains(".cbr") || lower.contains(".pdf") || rawTitle.isBlank()
                            if (looksLikeComic && discoveredFiles.size < maxFilesCap) {
                                discoveredFiles.putIfAbsent(
                                    itemId,
                                    DiscoveredFile(
                                        id = itemId,
                                        name = rawTitle.ifBlank { "Quadrinho_$itemId.cbz" },
                                        folderSeries = current.name
                                    )
                                )
                            }
                        }
                    }
                }

                if (discoveredFiles.isEmpty()) {
                    throw ComicArchiveException(
                        "Nenhum arquivo .CBR, .CBZ ou .PDF acessível foi encontrado nesta pasta. " +
                            "Verifique se o link está liberado como \"Qualquer pessoa com o link\" ou conecte sua conta via token OAuth2 abaixo."
                    )
                }

                var imported = 0
                var skipped = 0
                val fileList = discoveredFiles.values.toList()
                fileList.forEachIndexed { index, item ->
                    val existing = comicDao.getComicByDriveFileId(item.id)
                    if (existing != null && File(existing.filePath).exists()) {
                        skipped++
                        return@forEachIndexed
                    }
                    updateTransfer(
                        transferKey,
                        item.name,
                        (index + 1).toFloat() / fileList.size.toFloat(),
                        "Baixando ${index + 1} de ${fileList.size} ($foldersScanned pastas)…"
                    )
                    val res = runCatching {
                        val primaryUrl = "https://drive.usercontent.google.com/download?id=${item.id}&export=download&confirm=t"
                        downloadArchiveToOffline(
                            transferKey = "drive_item_${item.id}",
                            url = primaryUrl,
                            authorizationHeader = null,
                            fallbackTitle = item.name,
                            explicitSeries = item.folderSeries,
                            explicitVolume = null,
                            explicitAuthor = "",
                            sourceLabel = "Google Drive",
                            driveFileId = item.id,
                            applyExternalDestinationSync = false
                        )
                    }.also { removeTransfer("drive_item_${item.id}") }
                    if (res.isSuccess) imported++ else skipped++
                }

                BatchImportResult(
                    importedCount = imported,
                    skippedCount = skipped,
                    foldersScanned = foldersScanned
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
                    append("(name contains '.cbz' or name contains '.cbr' or name contains '.pdf' or mimeType = 'application/vnd.comicbook+zip' or mimeType = 'application/vnd.comicbook-rar' or mimeType = 'application/pdf') and trashed = false")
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

    /**
     * Lists folders from the user's Google Drive via Drive REST API v3 so they can
     * import an entire folder + all subfolders in 1 tap.
     */
    suspend fun listDriveFolders(
        accessToken: String,
        searchTerm: String = ""
    ): Result<List<DriveFileDto>> = withContext(Dispatchers.IO) {
        runCatching {
            val cleanToken = accessToken.trim().removePrefix("Bearer ").trim()
            if (cleanToken.isBlank()) {
                throw ComicArchiveException("Informe um token OAuth2 válido do Google Drive.")
            }
            _driveAccessToken.value = cleanToken
            val sanitizedSearch = searchTerm.trim().replace("'", "\\'")
            val query = buildString {
                append("mimeType = 'application/vnd.google-apps.folder' and trashed = false")
                if (sanitizedSearch.isNotBlank()) {
                    append(" and name contains '$sanitizedSearch'")
                }
            }
            val collected = mutableListOf<DriveFileDto>()
            var pageToken: String? = null
            var pages = 0
            do {
                val resp = NetworkModule.googleDriveApi.listFolders(
                    authorization = "Bearer $cleanToken",
                    query = query,
                    pageToken = pageToken
                )
                collected.addAll(resp.files)
                pageToken = resp.nextPageToken
                pages++
            } while (!pageToken.isNullOrBlank() && pages < 3)
            collected.sortedBy { it.name.lowercase() }
        }
    }

    /**
     * Recursively imports an entire Google Drive folder and all nested subfolders via Drive REST API v3.
     */
    suspend fun importDriveApiFolderRecursive(
        accessToken: String,
        folderId: String,
        folderName: String
    ): Result<BatchImportResult> = withContext(Dispatchers.IO) {
        val cleanToken = accessToken.trim().removePrefix("Bearer ").trim()
        if (cleanToken.isBlank()) {
            return@withContext Result.failure(ComicArchiveException("Informe um token OAuth2 válido do Google Drive."))
        }
        if (!SAFE_DRIVE_ID_REGEX.matches(folderId)) {
            return@withContext Result.failure(ComicArchiveException("ID de pasta do Google Drive inválido."))
        }
        _driveAccessToken.value = cleanToken
        val transferKey = "drive_api_folder_$folderId"
        updateTransfer(transferKey, folderName, -1f, "Listando arquivos e subpastas no Drive…")

        runCatching {
            data class FolderNode(val id: String, val name: String, val depth: Int)
            data class QueuedDriveFile(val file: DriveFileDto, val seriesFolderName: String)

            val queue = ArrayDeque<FolderNode>()
            val visited = mutableSetOf<String>()
            val filesToImport = mutableListOf<QueuedDriveFile>()
            queue.add(FolderNode(folderId, folderName, 0))
            visited.add(folderId)

            var foldersScanned = 0
            val maxDepth = 8

            while (queue.isNotEmpty()) {
                val node = queue.removeFirst()
                foldersScanned++
                updateTransfer(
                    transferKey,
                    node.name,
                    -1f,
                    "Escaneando $foldersScanned pasta(s) • ${filesToImport.size} HQ(s) encontradas…"
                )
                var pageToken: String? = null
                do {
                    val resp = NetworkModule.googleDriveApi.listComicFiles(
                        authorization = "Bearer $cleanToken",
                        query = "'${node.id}' in parents and trashed = false",
                        orderBy = "name",
                        pageToken = pageToken
                    )
                    for (entry in resp.files) {
                        if (entry.mimeType == "application/vnd.google-apps.folder") {
                            if (node.depth < maxDepth && SAFE_DRIVE_ID_REGEX.matches(entry.id) && visited.add(entry.id)) {
                                queue.add(FolderNode(entry.id, entry.name, node.depth + 1))
                            }
                        } else {
                            val lower = entry.name.lowercase()
                            val isComic = lower.endsWith(".cbz") || lower.endsWith(".cbr") || lower.endsWith(".pdf") ||
                                entry.mimeType.equals("application/vnd.comicbook+zip", ignoreCase = true) ||
                                entry.mimeType.equals("application/vnd.comicbook-rar", ignoreCase = true) ||
                                entry.mimeType.equals("application/pdf", ignoreCase = true)
                            if (isComic) {
                                filesToImport.add(QueuedDriveFile(entry, node.name))
                            }
                        }
                    }
                    pageToken = resp.nextPageToken
                } while (!pageToken.isNullOrBlank())
            }

            if (filesToImport.isEmpty()) {
                throw ComicArchiveException("Nenhum arquivo .CBR, .CBZ ou .PDF encontrado em \"$folderName\" ou suas subpastas.")
            }

            var imported = 0
            var skipped = 0
            filesToImport.forEachIndexed { idx, item ->
                val existing = comicDao.getComicByDriveFileId(item.file.id)
                if (existing != null && File(existing.filePath).exists()) {
                    skipped++
                    return@forEachIndexed
                }
                updateTransfer(
                    transferKey,
                    item.file.name,
                    (idx + 1).toFloat() / filesToImport.size.toFloat(),
                    "Importando ${idx + 1} de ${filesToImport.size} ($foldersScanned pastas)…"
                )
                val res = downloadFromDriveApi(
                    accessToken = cleanToken,
                    driveFile = item.file,
                    explicitSeries = item.seriesFolderName
                )
                if (res.isSuccess) imported++ else skipped++
            }
            BatchImportResult(
                importedCount = imported,
                skippedCount = skipped,
                foldersScanned = foldersScanned
            )
        }.also {
            removeTransfer(transferKey)
        }
    }

    /**
     * Imports a batch of listed Google Drive files in one action.
     */
    suspend fun importDriveFilesBatch(
        accessToken: String,
        files: List<DriveFileDto>
    ): Result<BatchImportResult> = withContext(Dispatchers.IO) {
        if (files.isEmpty()) {
            return@withContext Result.failure(ComicArchiveException("Nenhum arquivo listado para importar."))
        }
        val transferKey = "drive_batch_${files.size}"
        updateTransfer(transferKey, "Lote do Google Drive", 0f, "Iniciando importação em lote…")
        runCatching {
            var imported = 0
            var skipped = 0
            files.forEachIndexed { idx, file ->
                val existing = comicDao.getComicByDriveFileId(file.id)
                if (existing != null && File(existing.filePath).exists()) {
                    skipped++
                    return@forEachIndexed
                }
                updateTransfer(
                    transferKey,
                    file.name,
                    (idx + 1).toFloat() / files.size.toFloat(),
                    "Importando ${idx + 1} de ${files.size}…"
                )
                val res = downloadFromDriveApi(accessToken, file)
                if (res.isSuccess) imported++ else skipped++
            }
            BatchImportResult(importedCount = imported, skippedCount = skipped, foldersScanned = 1)
        }.also {
            removeTransfer(transferKey)
        }
    }

    suspend fun downloadFromDriveApi(
        accessToken: String,
        driveFile: DriveFileDto,
        explicitSeries: String? = null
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
                explicitSeries = explicitSeries,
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
            val candidates: List<ComicDownloadOption> = if (item.downloadOptions.isNotEmpty()) {
                item.downloadOptions
            } else if (NetworkModule.isSafeHttpsUrl(item.downloadUrl)) {
                listOf(
                    ComicDownloadOption(
                        label = item.fileName,
                        format = item.format,
                        fileName = item.fileName,
                        downloadUrl = item.downloadUrl,
                        fileSizeBytes = item.fileSizeBytes
                    )
                )
            } else {
                emptyList()
            }

            if (candidates.isEmpty()) {
                return@withContext Result.failure(ComicArchiveException("Nenhum link público de download disponível para esta HQ."))
            }

            var lastError: Throwable? = null
            for ((index, option) in candidates.take(4).withIndex()) {
                val res = downloadComicOption(
                    item = item,
                    option = option,
                    externalId = if (index == 0) "ia_${item.id}" else "ia_${item.id}_${option.fileName.hashCode()}"
                )
                if (res.isSuccess) return@withContext res
                lastError = res.exceptionOrNull()
            }
            Result.failure(
                lastError ?: ComicArchiveException("Não foi possível baixar esta HQ. Tente outra opção de formato ou abra a página no app.")
            )
        }

    suspend fun downloadComicOption(
        item: OnlineDownloadableComic,
        option: ComicDownloadOption,
        externalId: String = "ia_${item.id}_${option.fileName.hashCode()}"
    ): Result<SavedComicResult> = withContext(Dispatchers.IO) {
        if (!NetworkModule.isSafeHttpsUrl(option.downloadUrl)) {
            return@withContext Result.failure(ComicArchiveException("URL de download não permitida."))
        }
        val transferKey = "online_${item.id}_${option.fileName.hashCode()}"
        val displayTitle = if (item.downloadOptions.size > 1) {
            "${item.title} (${option.format})"
        } else {
            item.title
        }
        updateTransfer(transferKey, displayTitle, 0f, "Baixando ${option.format} com verificação segura…")

        runCatching {
            val parsed = ComicMetadataParser.parseFilename(option.fileName.ifBlank { item.title })
            downloadArchiveToOffline(
                transferKey = transferKey,
                url = option.downloadUrl,
                authorizationHeader = null,
                fallbackTitle = option.fileName,
                explicitSeries = ComicMetadataParser.parseFilename(item.title).seriesName,
                explicitVolume = parsed.volumeNumber,
                explicitAuthor = item.author,
                sourceLabel = item.source,
                driveFileId = externalId,
                overrideTitle = if (item.downloadOptions.size > 1) {
                    option.fileName.replace(Regex("""(?i)\.(cbz|cbr|pdf)$"""), "")
                } else {
                    item.title
                },
                overrideSynopsis = item.description,
                applyExternalDestinationSync = true
            )
        }.also {
            removeTransfer(transferKey)
        }
    }

    /**
     * Packages an online multi-page comic/manga chapter (e.g. from MangaDex) into a standard
     * offline .CBZ archive saved automatically in the user's smart series folder.
     */
    suspend fun downloadChapterPagesAsCbz(
        seriesTitle: String,
        chapterLabel: String,
        pageUrls: List<String>,
        externalId: String,
        sourceLabel: String = "MangaDex"
    ): Result<SavedComicResult> = withContext(Dispatchers.IO) {
        val existing = comicDao.getComicByDriveFileId(externalId)
        if (existing != null && File(existing.filePath).exists()) {
            return@withContext Result.success(
                SavedComicResult(existing, "Já disponível na sua estante offline.")
            )
        }
        val safeUrls = pageUrls.filter { NetworkModule.isSafeHttpsUrl(it) }
        if (safeUrls.isEmpty()) {
            return@withContext Result.failure(
                ComicArchiveException("Nenhuma página válida encontrada para salvar este capítulo.")
            )
        }

        val fullTitle = "$seriesTitle — $chapterLabel"
        val transferKey = "chapter_$externalId"
        updateTransfer(transferKey, fullTitle, 0f, "Preparando .CBZ (0/${safeUrls.size} páginas)…")

        val tempFile = File(archiveEngine.comicsDir, "cbz_${UUID.randomUUID()}.tmp")
        try {
            var writtenPages = 0
            ZipOutputStream(FileOutputStream(tempFile)).use { zos ->
                safeUrls.forEachIndexed { idx, pageUrl ->
                    updateTransfer(
                        transferKey,
                        fullTitle,
                        (idx + 1).toFloat() / safeUrls.size.toFloat(),
                        "Baixando página ${idx + 1} de ${safeUrls.size}…"
                    )
                    val req = Request.Builder()
                        .url(pageUrl)
                        .header("User-Agent", "QuadriBox/1.1 (Android Comic Reader)")
                        .build()
                    NetworkModule.okHttpClient.newCall(req).execute().use { resp ->
                        if (resp.isSuccessful) {
                            val bytes = resp.body?.bytes()
                            if (bytes != null && bytes.isNotEmpty()) {
                                val ext = when {
                                    pageUrl.lowercase().contains(".png") -> "png"
                                    pageUrl.lowercase().contains(".webp") -> "webp"
                                    else -> "jpg"
                                }
                                val entryName = String.format("%04d.%s", idx + 1, ext)
                                zos.putNextEntry(ZipEntry(entryName))
                                zos.write(bytes)
                                zos.closeEntry()
                                writtenPages++
                            }
                        }
                    }
                }
            }

            if (writtenPages == 0) {
                tempFile.delete()
                return@withContext Result.failure(
                    ComicArchiveException("Não foi possível baixar as páginas deste capítulo.")
                )
            }

            val parsed = ComicMetadataParser.parseFilename(fullTitle)
            Result.success(
                finalizeImportedFile(
                    tempFile = tempFile,
                    originalFileName = "$fullTitle.cbz",
                    sourceLabel = sourceLabel,
                    driveFileId = externalId,
                    overrideTitle = fullTitle,
                    overrideSeries = seriesTitle.ifBlank { parsed.seriesName },
                    overrideVolume = parsed.volumeNumber,
                    applyExternalDestinationSync = true
                )
            )
        } catch (t: Throwable) {
            if (tempFile.exists()) tempFile.delete()
            Result.failure(t)
        } finally {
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
        val reqBuilder = Request.Builder()
            .url(url)
            .header("User-Agent", "QuadriBox/1.1 (Android Comic Reader)")
            .header("Accept", "*/*")
        if (!authorizationHeader.isNullOrBlank()) {
            reqBuilder.header("Authorization", authorizationHeader)
        }

        val tempFile = File(archiveEngine.comicsDir, "dl_${UUID.randomUUID()}.tmp")
        var resolvedFileName = fallbackTitle

        try {
            NetworkModule.okHttpClient.newCall(reqBuilder.build()).execute().use { response ->
                if (!response.isSuccessful) {
                    val hint = when {
                        (response.code == 401 || response.code == 403) && !authorizationHeader.isNullOrBlank() ->
                            "Acesso negado no Drive (HTTP ${response.code}). Verifique o token OAuth2 na aba Drive."
                        response.code == 401 || response.code == 403 ->
                            "Este arquivo é restrito ou exige empréstimo no site de origem (HTTP ${response.code}). Toque em \"Opções\" para escolher outro formato ou abrir a página no app."
                        else ->
                            "Falha no download (HTTP ${response.code}). Tente outro formato em \"Opções\"."
                    }
                    throw ComicArchiveException(hint)
                }

                val contentDisposition = response.header("Content-Disposition")
                extractFilenameFromHeader(contentDisposition)?.let { resolvedFileName = it }

                val contentType = response.header("Content-Type").orEmpty().lowercase()
                if (contentType.contains("text/html")) {
                    throw ComicArchiveException(
                        "O link retornou uma página HTML em vez de um arquivo .CBR, .CBZ ou .PDF válido."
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
            DetectedArchiveFormat.PDF -> "PDF"
            DetectedArchiveFormat.RAR5_UNSUPPORTED -> {
                tempFile.delete()
                throw ComicArchiveException("Este CBR usa RAR5 (não suportado). Use arquivos CBZ, CBR (RAR4) ou PDF.")
            }
            DetectedArchiveFormat.UNKNOWN -> {
                tempFile.delete()
                throw ComicArchiveException("Download bloqueado por segurança: arquivo não é um CBZ, CBR ou PDF válido.")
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
        val ext = when (formatLabel) {
            "CBR" -> "cbr"
            "PDF" -> "pdf"
            else -> "cbz"
        }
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
        currentFolderName: String?,
        results: MutableList<Triple<Uri, String, String?>>,
        maxDepth: Int,
        onFolderEntered: () -> Unit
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
                    onFolderEntered()
                    collectComicDocsFromTree(
                        treeUri = treeUri,
                        parentDocId = docId,
                        currentFolderName = name,
                        results = results,
                        maxDepth = maxDepth - 1,
                        onFolderEntered = onFolderEntered
                    )
                } else {
                    val lower = name.lowercase()
                    if (lower.endsWith(".cbz") || lower.endsWith(".cbr") || lower.endsWith(".pdf")) {
                        val docUri = DocumentsContract.buildDocumentUriUsingTree(treeUri, docId)
                        results.add(Triple(docUri, name, currentFolderName))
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

    fun extractDriveFolderId(input: String): String? {
        val trimmed = input.trim()
        val match = Regex("""/folders/([a-zA-Z0-9_-]{15,})""").find(trimmed)
        return match?.groupValues?.get(1)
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

    private fun buildBatchImportMessage(batch: BatchImportResult, originLabel: String): String {
        val folderText = if (batch.foldersScanned > 1) {
            "${batch.foldersScanned} pastas e subpastas varridas"
        } else {
            "1 pasta varrida"
        }
        return when {
            batch.importedCount > 0 && batch.skippedCount > 0 ->
                "$originLabel: ${batch.importedCount} HQ(s) importadas ($folderText; ${batch.skippedCount} já estavam na estante ou foram ignoradas)."
            batch.importedCount > 0 ->
                "$originLabel: ${batch.importedCount} HQ(s) importadas e organizadas por série ($folderText)!"
            else ->
                "$originLabel: todos os quadrinhos encontrados já estavam na sua estante offline ($folderText)."
        }
    }

    companion object {
        private val SAFE_DRIVE_ID_REGEX = Regex("^[a-zA-Z0-9_-]{10,80}$")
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
