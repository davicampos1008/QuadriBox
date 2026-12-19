package com.example.data.repository

import com.example.data.archive.ComicArchiveException
import com.example.data.archive.ComicMetadataParser
import com.example.data.local.ComicDao
import com.example.data.local.ComicEntity
import com.example.data.remote.DriveFileDto
import com.example.data.remote.NetworkModule
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import okhttp3.Request
import retrofit2.HttpException
import java.net.URLEncoder
import java.util.ArrayDeque

data class DriveBrowseResult(
    val folders: List<DriveFileDto>,
    val files: List<DriveFileDto>
)

/**
 * Recursively crawls Google Drive folders (via authenticated Drive REST API v3 OR public shared links),
 * resolves Google Drive shortcuts, follows embedded link lists (Google Docs/Sheets/.txt/.url),
 * and catalogs EVERY recognized comic/ebook/archive (.CBR, .CBZ, .PDF, .MOBI, .EPUB, .ZIP, .RAR)
 * into Room as online-only entries (0 bytes downloaded) so device memory stays free until opened.
 */
class DriveCatalogScanner(
    private val comicDao: ComicDao,
    private val onComicCataloged: suspend (ComicEntity) -> Unit = {},
    private val getDismissedDriveIds: suspend () -> Set<String> = { emptySet() }
) {

    suspend fun browseDriveFolder(
        accessToken: String,
        parentFolderId: String, // "root", "shared", or a real folder ID
        searchTerm: String = ""
    ): Result<DriveBrowseResult> = withContext(Dispatchers.IO) {
        runCatching {
            val cleanToken = accessToken.trim().removePrefix("Bearer ").trim()
            if (cleanToken.isBlank()) {
                throw ComicArchiveException("Conecte uma conta do Google Drive primeiro.")
            }
            val authHeader = "Bearer $cleanToken"
            val sanitizedSearch = searchTerm.trim().replace("'", "\\'")

            val query = when {
                sanitizedSearch.isNotBlank() ->
                    "trashed = false and name contains '$sanitizedSearch'"
                parentFolderId == "shared" ->
                    "sharedWithMe = true and trashed = false"
                parentFolderId == "root" ->
                    "'root' in parents and trashed = false"
                else -> {
                    if (!SAFE_DRIVE_ID_REGEX.matches(parentFolderId)) {
                        throw ComicArchiveException("ID de pasta inválido.")
                    }
                    "'$parentFolderId' in parents and trashed = false"
                }
            }

            val allEntries = mutableListOf<DriveFileDto>()
            var pageToken: String? = null
            var pages = 0
            do {
                currentCoroutineContext().ensureActive()
                val resp = NetworkModule.googleDriveApi.listComicFiles(
                    authorization = authHeader,
                    query = query,
                    orderBy = null,
                    pageSize = 1000,
                    pageToken = pageToken
                )
                allEntries.addAll(resp.files)
                pageToken = resp.nextPageToken
                pages++
            } while (!pageToken.isNullOrBlank() && pages < 20)

            val folders = allEntries.filter { it.isFolderOrFolderShortcut }.sortedBy { it.name.lowercase() }
            val supportedFiles = allEntries
                .filter { !it.isFolderOrFolderShortcut && resolveDriveApiComicFormat(it.name, it.resolvedMimeType) != null }
                .sortedBy { it.name.lowercase() }

            DriveBrowseResult(folders = folders, files = supportedFiles)
        }
    }

    /**
     * Recursively scans a Google Drive folder + ALL nested subfolders & shortcuts via Drive API v3
     * and inserts every .CBR, .CBZ, .PDF, .MOBI, .EPUB, .ZIP, .RAR title into Room as
     * online-only (isDownloaded = false) WITHOUT downloading any file bytes.
     */
    suspend fun catalogDriveApiFolderRecursiveOnline(
        accessToken: String,
        folderId: String,
        folderName: String,
        accountEmail: String?,
        onProgress: (statusText: String, progress: Float) -> Unit,
        resourceKey: String? = null,
        seedFolderRefs: List<DriveFolderRef> = emptyList(),
        seedFileRefs: List<DriveFileRef> = emptyList(),
        seedDirectUrls: List<String> = emptyList(),
        refreshTokenProvider: (suspend () -> String)? = null
    ): Result<BatchImportResult> = withContext(Dispatchers.IO) {
        val cleanToken = accessToken.trim().removePrefix("Bearer ").trim()
        if (cleanToken.isBlank()) {
            return@withContext Result.failure(
                ComicArchiveException("Conecte sua conta Google Drive na aba Drive para acessar pastas privadas.")
            )
        }
        var currentAuthHeader = "Bearer $cleanToken"
        val isVirtualRoot = folderId == "root" || folderId == "shared"
        if (!isVirtualRoot && !SAFE_DRIVE_ID_REGEX.matches(folderId)) {
            return@withContext Result.failure(ComicArchiveException("ID de pasta do Google Drive inválido."))
        }

        suspend fun <T> executeDriveApiWithRetry(block: suspend (auth: String) -> T): T {
            var lastErr: Throwable? = null
            var triedTokenRefresh = false
            for (attempt in 0..3) {
                currentCoroutineContext().ensureActive()
                try {
                    return block(currentAuthHeader)
                } catch (e: HttpException) {
                    lastErr = e
                    val code = e.code()
                    if (code == 401 && !triedTokenRefresh && refreshTokenProvider != null) {
                        triedTokenRefresh = true
                        val refreshed = runCatching { refreshTokenProvider() }.getOrNull()?.trim().orEmpty()
                        if (refreshed.isNotBlank()) {
                            currentAuthHeader = "Bearer $refreshed"
                            continue
                        }
                    }
                    if (code == 429 || code in 500..599) {
                        delay(600L * (1L shl attempt))
                        continue
                    }
                    throw e
                } catch (e: java.io.IOException) {
                    lastErr = e
                    if (attempt < 3) {
                        delay(600L * (1L shl attempt))
                        continue
                    }
                    throw e
                }
            }
            throw lastErr ?: ComicArchiveException("Falha temporária ao consultar o Google Drive.")
        }

        runCatching {
            val rootRkHeader = resourceKey?.takeIf { it.isNotBlank() }?.let { "$folderId/$it" }
            val resolvedRootName = if (!isVirtualRoot && (folderName.isBlank() || folderName == "Pasta do Drive")) {
                runCatching {
                    executeDriveApiWithRetry { auth ->
                        NetworkModule.googleDriveApi.getFileMetadata(auth, folderId, resourceKeys = rootRkHeader).name
                    }
                }.getOrDefault(folderName.ifBlank { "Google Drive" })
            } else {
                folderName.ifBlank { "Google Drive" }
            }

            data class FolderNode(val id: String, val name: String, val path: String, val depth: Int, val resourceKey: String? = null)
            data class FoundEntry(val dto: DriveFileDto, val effectiveId: String, val seriesFolder: String, val fullFolderPath: String, val format: String)

            val queue = ArrayDeque<FolderNode>()
            val visited = mutableSetOf<String>()
            val discovered = linkedMapOf<String, FoundEntry>()
            val extraDirectUrls = linkedMapOf<String, Pair<String, String>>() // url -> (folderName, folderPath)

            val initialPath = if (isVirtualRoot ||
                resolvedRootName.equals("Meu Drive", ignoreCase = true) ||
                resolvedRootName.equals("Compartilhados comigo", ignoreCase = true) ||
                resolvedRootName.equals("Pasta do Drive", ignoreCase = true)
            ) {
                ""
            } else {
                resolvedRootName
            }
            queue.add(FolderNode(folderId, resolvedRootName, initialPath, 0, resourceKey))
            visited.add(folderId)

            seedFolderRefs.forEach { ref ->
                if (SAFE_DRIVE_ID_REGEX.matches(ref.id) && visited.add(ref.id)) {
                    val meta = runCatching {
                        val rkh = ref.resourceKey?.let { "${ref.id}/$it" }
                        executeDriveApiWithRetry { auth ->
                            NetworkModule.googleDriveApi.getFileMetadata(auth, ref.id, resourceKeys = rkh)
                        }
                    }.getOrNull()
                    if (meta != null && !meta.isFolderOrFolderShortcut) {
                        val f = resolveDriveApiComicFormat(meta.name, meta.resolvedMimeType) ?: "CBZ"
                        discovered.putIfAbsent(
                            meta.resolvedTargetId,
                            FoundEntry(meta, meta.resolvedTargetId, resolvedRootName, initialPath, f)
                        )
                    } else {
                        val subName = meta?.name?.takeIf { it.isNotBlank() } ?: resolvedRootName
                        val subPath = if (initialPath.isBlank()) subName else "$initialPath / $subName"
                        queue.add(FolderNode(meta?.resolvedTargetId ?: ref.id, subName, subPath, 0, ref.resourceKey))
                    }
                }
            }
            seedFileRefs.forEach { ref ->
                if (SAFE_DRIVE_ID_REGEX.matches(ref.id) && ref.id !in discovered) {
                    val meta = runCatching {
                        val rkh = ref.resourceKey?.let { "${ref.id}/$it" }
                        executeDriveApiWithRetry { auth ->
                            NetworkModule.googleDriveApi.getFileMetadata(auth, ref.id, resourceKeys = rkh)
                        }
                    }.getOrNull()
                    val fName = meta?.name ?: "Quadrinho_${ref.id}.cbz"
                    val fFmt = resolveDriveApiComicFormat(fName, meta?.resolvedMimeType) ?: "CBZ"
                    discovered.putIfAbsent(
                        ref.id,
                        FoundEntry(
                            dto = meta ?: DriveFileDto(id = ref.id, name = fName),
                            effectiveId = ref.id,
                            seriesFolder = resolvedRootName,
                            fullFolderPath = initialPath,
                            format = fFmt
                        )
                    )
                }
            }
            seedDirectUrls.forEach { url ->
                if (NetworkModule.isSafeHttpsUrl(url)) {
                    extraDirectUrls.putIfAbsent(url, resolvedRootName to initialPath)
                }
            }

            var foldersScanned = 0
            var linkDocsScanned = 0
            var anyApiPageSucceeded = false
            val maxDepth = 20
            val maxItems = 15000
            val maxLinkDocs = 150

            while (queue.isNotEmpty() && discovered.size < maxItems) {
                currentCoroutineContext().ensureActive()
                val node = queue.removeFirst()
                foldersScanned++
                onProgress(
                    "Analisando pasta \"${node.name}\" ($foldersScanned pastas • ${discovered.size} títulos encontrados)…",
                    -1f
                )

                val query = when (node.id) {
                    "shared" -> "sharedWithMe = true and trashed = false"
                    "root" -> "'root' in parents and trashed = false"
                    else -> "'${node.id}' in parents and trashed = false"
                }
                val rkHeader = node.resourceKey?.takeIf { it.isNotBlank() }?.let { "${node.id}/$it" }

                var pageToken: String? = null
                var folderApiFailed = false
                do {
                    currentCoroutineContext().ensureActive()
                    val pageResult = runCatching {
                        executeDriveApiWithRetry { auth ->
                            NetworkModule.googleDriveApi.listComicFiles(
                                authorization = auth,
                                query = query,
                                orderBy = null,
                                pageSize = 1000,
                                pageToken = pageToken,
                                resourceKeys = rkHeader
                            )
                        }
                    }
                    val resp = pageResult.getOrNull()
                    if (resp == null) {
                        folderApiFailed = true
                        break
                    }
                    anyApiPageSucceeded = true

                    for (entry in resp.files) {
                        val effectiveId = entry.resolvedTargetId
                        val effectiveMime = entry.resolvedMimeType
                        val childRk = entry.shortcutDetails?.targetResourceKey ?: entry.resourceKey

                        if (entry.isFolderOrFolderShortcut) {
                            if (node.depth < maxDepth && SAFE_DRIVE_ID_REGEX.matches(effectiveId) && visited.add(effectiveId)) {
                                val nextPath = if (node.path.isBlank()) entry.name else "${node.path} / ${entry.name}"
                                queue.add(FolderNode(effectiveId, entry.name, nextPath, node.depth + 1, childRk))
                            }
                            continue
                        }

                        val fmt = resolveDriveApiComicFormat(entry.name, effectiveMime)
                        if (fmt != null && discovered.size < maxItems) {
                            discovered.putIfAbsent(
                                effectiveId,
                                FoundEntry(
                                    dto = entry,
                                    effectiveId = effectiveId,
                                    seriesFolder = node.name,
                                    fullFolderPath = node.path,
                                    format = fmt
                                )
                            )
                            continue
                        }

                        // Inspect link documents (.txt, .url, .html, Google Docs/Sheets) inside folders for embedded Drive/HQ links
                        val lowerMime = effectiveMime.orEmpty().lowercase()
                        val lowerName = entry.name.lowercase()
                        val isLinkDoc = lowerMime == "application/vnd.google-apps.document"
                        val isLinkSheet = lowerMime == "application/vnd.google-apps.spreadsheet"
                        val isSmallLinkText = (lowerMime == "text/plain" || lowerMime == "text/html" ||
                            lowerName.endsWith(".txt") || lowerName.endsWith(".url") || lowerName.endsWith(".html") || lowerName.endsWith(".webloc")) &&
                            entry.sizeBytes <= 512L * 1024L

                        if ((isLinkDoc || isLinkSheet || isSmallLinkText) && linkDocsScanned < maxLinkDocs) {
                            linkDocsScanned++
                            val text = fetchDriveLinkDocumentText(
                                fileId = effectiveId,
                                kind = when {
                                    isLinkDoc -> DriveParsedItemKind.LINK_DOC
                                    isLinkSheet -> DriveParsedItemKind.LINK_SHEET
                                    else -> DriveParsedItemKind.LINK_TEXT_FILE
                                },
                                resourceKey = childRk,
                                authHeader = currentAuthHeader
                            )
                            if (text.isNotBlank()) {
                                val links = DriveLinkAndHtmlParser.extractLinksFromText(text)
                                links.driveFolders.forEach { ref ->
                                    if (node.depth < maxDepth && SAFE_DRIVE_ID_REGEX.matches(ref.id) && visited.add(ref.id)) {
                                        val subName = runCatching {
                                            val rkh = ref.resourceKey?.let { "${ref.id}/$it" }
                                            executeDriveApiWithRetry { auth ->
                                                NetworkModule.googleDriveApi.getFileMetadata(auth, ref.id, resourceKeys = rkh).name
                                            }
                                        }.getOrDefault(node.name)
                                        val nextPath = if (subName.equals(node.name, ignoreCase = true)) node.path else "${node.path} / $subName"
                                        queue.add(FolderNode(ref.id, subName, nextPath, node.depth + 1, ref.resourceKey))
                                    }
                                }
                                links.driveOpenIds.forEach { ref ->
                                    if (node.depth < maxDepth && SAFE_DRIVE_ID_REGEX.matches(ref.id) && visited.add(ref.id)) {
                                        val meta = runCatching {
                                            val rkh = ref.resourceKey?.let { "${ref.id}/$it" }
                                            executeDriveApiWithRetry { auth ->
                                                NetworkModule.googleDriveApi.getFileMetadata(auth, ref.id, resourceKeys = rkh)
                                            }
                                        }.getOrNull()
                                        if (meta != null && meta.isFolderOrFolderShortcut) {
                                            val nextPath = if (node.path.isBlank()) meta.name else "${node.path} / ${meta.name}"
                                            queue.add(FolderNode(meta.resolvedTargetId, meta.name, nextPath, node.depth + 1, ref.resourceKey))
                                        } else if (meta != null) {
                                            val f = resolveDriveApiComicFormat(meta.name, meta.resolvedMimeType) ?: "CBZ"
                                            discovered.putIfAbsent(
                                                meta.resolvedTargetId,
                                                FoundEntry(meta, meta.resolvedTargetId, node.name, node.path, f)
                                            )
                                        }
                                    }
                                }
                                links.driveFiles.forEach { ref ->
                                    if (discovered.size < maxItems && ref.id !in discovered) {
                                        val meta = runCatching {
                                            val rkh = ref.resourceKey?.let { "${ref.id}/$it" }
                                            executeDriveApiWithRetry { auth ->
                                                NetworkModule.googleDriveApi.getFileMetadata(auth, ref.id, resourceKeys = rkh)
                                            }
                                        }.getOrNull()
                                        val fName = meta?.name ?: "Quadrinho_${ref.id}.cbz"
                                        val fFmt = resolveDriveApiComicFormat(fName, meta?.resolvedMimeType) ?: "CBZ"
                                        discovered.putIfAbsent(
                                            ref.id,
                                            FoundEntry(
                                                dto = meta ?: DriveFileDto(id = ref.id, name = fName),
                                                effectiveId = ref.id,
                                                seriesFolder = node.name,
                                                fullFolderPath = node.path,
                                                format = fFmt
                                            )
                                        )
                                    }
                                }
                                links.directComicUrls.forEach { directUrl ->
                                    if (NetworkModule.isSafeHttpsUrl(directUrl)) {
                                        extraDirectUrls.putIfAbsent(directUrl, node.name to node.path)
                                    }
                                }
                            }
                        }
                    }
                    pageToken = resp.nextPageToken
                } while (!pageToken.isNullOrBlank() && discovered.size < maxItems)

                // If a specific shared subfolder failed via Drive API (e.g. 403 on a public friend link),
                // gracefully fall back to public HTML parsing ONLY for that subfolder instead of aborting the whole scan!
                if (folderApiFailed && node.id != "shared" && node.id != "root") {
                    val publicPage = fetchAndParsePublicDriveFolder(node.id, node.resourceKey)
                    for (pubItem in publicPage.items) {
                        when (pubItem.kind) {
                            DriveParsedItemKind.FOLDER -> {
                                if (node.depth < maxDepth && SAFE_DRIVE_ID_REGEX.matches(pubItem.id) && visited.add(pubItem.id)) {
                                    val subName = pubItem.name.ifBlank { node.name }
                                    val nextPath = if (node.path.isBlank()) subName else "${node.path} / $subName"
                                    queue.add(FolderNode(pubItem.id, subName, nextPath, node.depth + 1, pubItem.resourceKey ?: node.resourceKey))
                                }
                            }
                            DriveParsedItemKind.FILE -> {
                                if (discovered.size < maxItems && SAFE_DRIVE_ID_REGEX.matches(pubItem.id)) {
                                    val fmt = pubItem.format ?: resolveDriveApiComicFormat(pubItem.name, pubItem.mimeType) ?: "CBZ"
                                    discovered.putIfAbsent(
                                        pubItem.id,
                                        FoundEntry(
                                            dto = DriveFileDto(
                                                id = pubItem.id,
                                                name = pubItem.name.ifBlank { "Quadrinho_${pubItem.id}.$fmt" },
                                                mimeType = pubItem.mimeType,
                                                size = pubItem.sizeBytes.takeIf { it > 0L }?.toString()
                                            ),
                                            effectiveId = pubItem.id,
                                            seriesFolder = node.name,
                                            fullFolderPath = node.path,
                                            format = fmt
                                        )
                                    )
                                }
                            }
                            else -> Unit
                        }
                    }
                }
            }

            if (discovered.isEmpty() && extraDirectUrls.isEmpty()) {
                if (!anyApiPageSucceeded) {
                    throw ComicArchiveException("Não foi possível listar esta pasta pela API do Google Drive.")
                }
                throw ComicArchiveException(
                    "Nenhum arquivo CBR, CBZ, PDF, MOBI, EPUB, ZIP ou RAR foi encontrado em \"$resolvedRootName\" ou nas subpastas."
                )
            }

            val dismissedIds = runCatching { getDismissedDriveIds() }.getOrDefault(emptySet())
            var addedCount = 0
            var skippedCount = 0
            val discoveredList = discovered.values.toList()
            discoveredList.forEachIndexed { idx, item ->
                currentCoroutineContext().ensureActive()
                val pct = (idx + 1).toFloat() / (discoveredList.size + extraDirectUrls.size).coerceAtLeast(1).toFloat()
                if (idx % 5 == 0 || idx == discoveredList.lastIndex) {
                    onProgress(
                        "Catalogando online ${idx + 1}/${discoveredList.size} ($foldersScanned pastas) • 0 MB baixados",
                        pct
                    )
                }

                if (item.effectiveId in dismissedIds) {
                    skippedCount++
                    return@forEachIndexed
                }

                val parsed = ComicMetadataParser.parseFilename(item.dto.name)
                val realFolderName = item.seriesFolder
                    .trim()
                    .takeIf {
                        it.isNotBlank() &&
                            !it.equals("Meu Drive", ignoreCase = true) &&
                            !it.equals("Pasta do Drive", ignoreCase = true) &&
                            !it.equals("Compartilhados comigo", ignoreCase = true)
                    } ?: ComicMetadataParser.extractCleanFolderName(parsed.title, parsed.seriesName)
                val realFolderPath = item.fullFolderPath
                    .trim()
                    .takeIf {
                        it.isNotBlank() &&
                            !it.equals("Meu Drive", ignoreCase = true) &&
                            !it.equals("Pasta do Drive", ignoreCase = true) &&
                            !it.equals("Compartilhados comigo", ignoreCase = true)
                    } ?: realFolderName
                val displayTitle = ComicMetadataParser.formatDisplayTitleForFolder(realFolderName, parsed.title)

                val existing = comicDao.getComicByDriveFileId(item.effectiveId)
                if (existing != null) {
                    val refreshedTitle = if (
                        ComicMetadataParser.isVolumeOrNumberOnlyTitle(existing.title) ||
                        existing.title.equals(parsed.title, ignoreCase = true)
                    ) {
                        displayTitle
                    } else {
                        existing.title
                    }
                    val refreshed = existing.copy(
                        title = refreshedTitle,
                        seriesName = realFolderName,
                        folderPath = realFolderPath,
                        volumeNumber = existing.volumeNumber ?: parsed.volumeNumber,
                        driveAccountEmail = existing.driveAccountEmail ?: accountEmail,
                        thumbnailUrl = existing.thumbnailUrl ?: item.dto.thumbnailLink
                    )
                    if (refreshed != existing) {
                        comicDao.updateComic(refreshed)
                        runCatching { onComicCataloged(refreshed) }
                    }
                    skippedCount++
                    return@forEachIndexed
                }

                val isBundle = item.format == "ZIP" || item.format == "RAR"

                val entity = ComicEntity(
                    title = displayTitle,
                    seriesName = realFolderName,
                    volumeNumber = parsed.volumeNumber,
                    format = item.format,
                    filePath = "",
                    coverPath = null,
                    fileSizeBytes = item.dto.sizeBytes,
                    totalPages = 0,
                    currentPage = 0,
                    sourceLabel = if (accountEmail != null) "Drive (${accountEmail.substringBefore('@')})" else "Google Drive (Online)",
                    driveFileId = item.effectiveId,
                    addedAt = System.currentTimeMillis(),
                    isDownloaded = false,
                    remoteUrl = "https://www.googleapis.com/drive/v3/files/${item.effectiveId}?alt=media&supportsAllDrives=true",
                    folderPath = realFolderPath,
                    thumbnailUrl = item.dto.thumbnailLink?.takeIf { it.isNotBlank() }
                        ?: if (item.format.equals("PDF", ignoreCase = true)) {
                            "https://drive.google.com/thumbnail?id=${item.effectiveId}&sz=w400"
                        } else null,
                    driveAccountEmail = accountEmail,
                    isDriveAuthRequired = true,
                    isCompressedBundle = isBundle
                )
                val insertedId = comicDao.insertComic(entity)
                runCatching { onComicCataloged(entity.copy(id = insertedId)) }
                addedCount++
            }

            for ((directUrl, folderPair) in extraDirectUrls) {
                if (catalogDirectComicUrlOnline(directUrl, folderPair.first, folderPair.second)) {
                    addedCount++
                } else {
                    skippedCount++
                }
            }

            BatchImportResult(
                importedCount = addedCount,
                skippedCount = skippedCount,
                foldersScanned = foldersScanned
            )
        }
    }

    /**
     * Recursively scans a PUBLIC shared Google Drive folder link (without OAuth) using BOTH:
     * 1) `https://drive.google.com/drive/folders/<ID>` (`_DRIVE_ivd` JSON + `AF_initDataCallback` + `data-id`),
     * 2) `https://drive.google.com/embeddedfolderview?id=<ID>#list` (`flip-entry` + all Drive anchor formats),
     * plus Google Drive shortcuts, `resourcekey` propagation, and link lists inside Docs/Sheets/.txt/.url files.
     */
    suspend fun catalogPublicDriveFolderLinkRecursiveOnline(
        rootFolderId: String,
        onProgress: (statusText: String, progress: Float) -> Unit,
        rootResourceKey: String? = null,
        seedFolderRefs: List<DriveFolderRef> = emptyList(),
        seedFileRefs: List<DriveFileRef> = emptyList(),
        seedDirectUrls: List<String> = emptyList(),
        seedFolderName: String = "Pasta Compartilhada"
    ): Result<BatchImportResult> = withContext(Dispatchers.IO) {
        if (rootFolderId.isNotBlank() && !SAFE_DRIVE_ID_REGEX.matches(rootFolderId)) {
            return@withContext Result.failure(ComicArchiveException("ID de pasta do Google Drive inválido."))
        }

        runCatching {
            data class FolderQueueItem(
                val id: String,
                val name: String,
                val path: String,
                val depth: Int,
                val resourceKey: String? = null,
                val treatAsFileIfEmptyFolder: Boolean = false
            )
            data class DiscoveredPublicFile(
                val id: String,
                val name: String,
                val format: String,
                val sizeBytes: Long,
                val folderSeries: String,
                val folderPath: String,
                val resourceKey: String? = null
            )

            val queue = ArrayDeque<FolderQueueItem>()
            val visitedFolders = mutableSetOf<String>()
            val discoveredFiles = linkedMapOf<String, DiscoveredPublicFile>()
            val discoveredDirectUrls = linkedMapOf<String, Pair<String, String>>() // url -> (folderName, folderPath)
            val scannedLinkDocIds = mutableSetOf<String>()

            if (rootFolderId.isNotBlank()) {
                queue.add(FolderQueueItem(rootFolderId, seedFolderName, seedFolderName, 0, rootResourceKey))
                visitedFolders.add(rootFolderId)
            }
            seedFolderRefs.forEach { ref ->
                if (SAFE_DRIVE_ID_REGEX.matches(ref.id) && visitedFolders.add(ref.id)) {
                    queue.add(FolderQueueItem(ref.id, seedFolderName, seedFolderName, 0, ref.resourceKey))
                }
            }
            seedFileRefs.forEach { ref ->
                if (SAFE_DRIVE_ID_REGEX.matches(ref.id)) {
                    val probedName = probePublicDriveFilename(ref.id, ref.resourceKey) ?: "Quadrinho_${ref.id}.cbz"
                    val fmt = ComicMetadataParser.extractFormatFromNameOrMime(probedName) ?: "CBZ"
                    discoveredFiles.putIfAbsent(
                        ref.id,
                        DiscoveredPublicFile(
                            id = ref.id,
                            name = probedName,
                            format = fmt,
                            sizeBytes = 0L,
                            folderSeries = seedFolderName,
                            folderPath = seedFolderName,
                            resourceKey = ref.resourceKey
                        )
                    )
                }
            }
            seedDirectUrls.forEach { url ->
                if (NetworkModule.isSafeHttpsUrl(url)) {
                    discoveredDirectUrls.putIfAbsent(url, seedFolderName to seedFolderName)
                }
            }

            var foldersScanned = 0
            val maxDepth = 20
            val maxFilesCap = 10000
            val maxLinkDocsCap = 150

            while (queue.isNotEmpty() && discoveredFiles.size < maxFilesCap) {
                currentCoroutineContext().ensureActive()
                val current = queue.removeFirst()
                foldersScanned++
                onProgress(
                    "Varrendo pasta \"${current.name}\" ($foldersScanned pastas • ${discoveredFiles.size + discoveredDirectUrls.size} títulos)…",
                    -1f
                )

                val pageResult = fetchAndParsePublicDriveFolder(current.id, current.resourceKey)

                // If this ID was probed from `open?id=` or an unknown shortcut and returned NO folder items, treat it as a file!
                if (pageResult.items.isEmpty() && current.treatAsFileIfEmptyFolder) {
                    val probedName = probePublicDriveFilename(current.id, current.resourceKey)
                        ?: current.name.takeIf { it.isNotBlank() && it != "Pasta Compartilhada" }
                        ?: "Quadrinho_${current.id}.cbz"
                    val fmt = ComicMetadataParser.extractFormatFromNameOrMime(probedName) ?: "CBZ"
                    discoveredFiles.putIfAbsent(
                        current.id,
                        DiscoveredPublicFile(
                            id = current.id,
                            name = probedName,
                            format = fmt,
                            sizeBytes = 0L,
                            folderSeries = current.name,
                            folderPath = current.path,
                            resourceKey = current.resourceKey
                        )
                    )
                    continue
                }

                if (pageResult.items.isEmpty()) continue

                val resolvedTitle = pageResult.folderTitle?.takeIf { it.isNotBlank() }
                val effectiveFolderName = if (current.name == "Pasta Compartilhada" && resolvedTitle != null) {
                    resolvedTitle
                } else {
                    current.name
                }
                val effectiveFolderPath = if (current.path == "Pasta Compartilhada" && resolvedTitle != null) {
                    resolvedTitle
                } else if (current.name == "Pasta Compartilhada" && resolvedTitle != null) {
                    "${current.path} / $resolvedTitle"
                } else {
                    current.path
                }

                for (item in pageResult.items) {
                    when (item.kind) {
                        DriveParsedItemKind.FOLDER -> {
                            if (current.depth < maxDepth && SAFE_DRIVE_ID_REGEX.matches(item.id) && visitedFolders.add(item.id)) {
                                val subName = item.name.ifBlank { "Pasta Compartilhada" }
                                val subPath = if (effectiveFolderPath == "Pasta Compartilhada") {
                                    subName
                                } else {
                                    "$effectiveFolderPath / $subName"
                                }
                                queue.add(
                                    FolderQueueItem(
                                        id = item.id,
                                        name = subName,
                                        path = subPath,
                                        depth = current.depth + 1,
                                        resourceKey = item.resourceKey ?: current.resourceKey
                                    )
                                )
                            }
                        }

                        DriveParsedItemKind.FILE -> {
                            if (discoveredFiles.size < maxFilesCap && SAFE_DRIVE_ID_REGEX.matches(item.id)) {
                                val fmt = item.format
                                    ?: ComicMetadataParser.extractFormatFromNameOrMime(item.name, item.mimeType)
                                    ?: "CBZ"
                                discoveredFiles.putIfAbsent(
                                    item.id,
                                    DiscoveredPublicFile(
                                        id = item.id,
                                        name = item.name.ifBlank { "Quadrinho_${item.id}.$fmt" },
                                        format = fmt,
                                        sizeBytes = item.sizeBytes,
                                        folderSeries = effectiveFolderName,
                                        folderPath = effectiveFolderPath,
                                        resourceKey = item.resourceKey ?: current.resourceKey
                                    )
                                )
                            }
                        }

                        DriveParsedItemKind.UNKNOWN_DRIVE_ID -> {
                            if (current.depth < maxDepth && SAFE_DRIVE_ID_REGEX.matches(item.id) && visitedFolders.add(item.id)) {
                                val subName = item.name.ifBlank { effectiveFolderName }
                                val subPath = if (effectiveFolderPath == "Pasta Compartilhada") subName else "$effectiveFolderPath / $subName"
                                queue.add(
                                    FolderQueueItem(
                                        id = item.id,
                                        name = subName,
                                        path = subPath,
                                        depth = current.depth + 1,
                                        resourceKey = item.resourceKey ?: current.resourceKey,
                                        treatAsFileIfEmptyFolder = true
                                    )
                                )
                            }
                        }

                        DriveParsedItemKind.LINK_DOC,
                        DriveParsedItemKind.LINK_SHEET,
                        DriveParsedItemKind.LINK_TEXT_FILE -> {
                            if (scannedLinkDocIds.size < maxLinkDocsCap && scannedLinkDocIds.add(item.id)) {
                                onProgress(
                                    "Lendo lista de links \"${item.name.ifBlank { "Links" }}\" ($foldersScanned pastas • ${discoveredFiles.size} títulos)…",
                                    -1f
                                )
                                val docText = fetchDriveLinkDocumentText(
                                    fileId = item.id,
                                    kind = item.kind,
                                    resourceKey = item.resourceKey ?: current.resourceKey
                                )
                                if (docText.isNotBlank()) {
                                    val extracted = DriveLinkAndHtmlParser.extractLinksFromText(docText)
                                    extracted.driveFolders.forEach { ref ->
                                        if (current.depth < maxDepth && SAFE_DRIVE_ID_REGEX.matches(ref.id) && visitedFolders.add(ref.id)) {
                                            queue.add(
                                                FolderQueueItem(
                                                    id = ref.id,
                                                    name = "Pasta Compartilhada",
                                                    path = effectiveFolderPath,
                                                    depth = current.depth + 1,
                                                    resourceKey = ref.resourceKey
                                                )
                                            )
                                        }
                                    }
                                    extracted.driveOpenIds.forEach { ref ->
                                        if (current.depth < maxDepth && SAFE_DRIVE_ID_REGEX.matches(ref.id) && visitedFolders.add(ref.id)) {
                                            queue.add(
                                                FolderQueueItem(
                                                    id = ref.id,
                                                    name = "Pasta Compartilhada",
                                                    path = effectiveFolderPath,
                                                    depth = current.depth + 1,
                                                    resourceKey = ref.resourceKey,
                                                    treatAsFileIfEmptyFolder = true
                                                )
                                            )
                                        }
                                    }
                                    extracted.driveFiles.forEach { ref ->
                                        if (discoveredFiles.size < maxFilesCap && ref.id !in discoveredFiles && SAFE_DRIVE_ID_REGEX.matches(ref.id)) {
                                            val probedName = probePublicDriveFilename(ref.id, ref.resourceKey) ?: "Quadrinho_${ref.id}.cbz"
                                            val fmt = ComicMetadataParser.extractFormatFromNameOrMime(probedName) ?: "CBZ"
                                            discoveredFiles.putIfAbsent(
                                                ref.id,
                                                DiscoveredPublicFile(
                                                    id = ref.id,
                                                    name = probedName,
                                                    format = fmt,
                                                    sizeBytes = 0L,
                                                    folderSeries = effectiveFolderName,
                                                    folderPath = effectiveFolderPath,
                                                    resourceKey = ref.resourceKey
                                                )
                                            )
                                        }
                                    }
                                    extracted.directComicUrls.forEach { directUrl ->
                                        if (NetworkModule.isSafeHttpsUrl(directUrl)) {
                                            discoveredDirectUrls.putIfAbsent(directUrl, effectiveFolderName to effectiveFolderPath)
                                        }
                                    }
                                }
                            }
                        }
                    }
                }
            }

            if (discoveredFiles.isEmpty() && discoveredDirectUrls.isEmpty()) {
                throw ComicArchiveException(
                    "Nenhum arquivo CBR, CBZ, PDF, MOBI, EPUB, ZIP ou RAR acessível foi encontrado neste link. " +
                        "No Google Drive, abra os 3 pontinhos da pasta → Compartilhar e mude para \"Qualquer pessoa com o link\" antes de copiar!"
                )
            }

            val dismissedIds = runCatching { getDismissedDriveIds() }.getOrDefault(emptySet())
            var added = 0
            var skipped = 0
            val list = discoveredFiles.values.toList()
            val totalToCatalog = (list.size + discoveredDirectUrls.size).coerceAtLeast(1)

            list.forEachIndexed { idx, item ->
                currentCoroutineContext().ensureActive()
                val pct = (idx + 1).toFloat() / totalToCatalog.toFloat()
                if (idx % 5 == 0 || idx == list.lastIndex) {
                    onProgress("Catalogando online ${idx + 1}/$totalToCatalog ($foldersScanned pastas) • 0 MB baixados", pct)
                }

                if (item.id in dismissedIds) {
                    skipped++
                    return@forEachIndexed
                }

                val parsed = ComicMetadataParser.parseFilename(item.name)
                val realFolderName = item.folderSeries
                    .trim()
                    .takeIf { it.isNotBlank() && it != "Pasta Compartilhada" }
                    ?: ComicMetadataParser.extractCleanFolderName(parsed.title, parsed.seriesName)
                val realFolderPath = item.folderPath
                    .trim()
                    .takeIf { it.isNotBlank() && it != "Pasta Compartilhada" }
                    ?: realFolderName
                val displayTitle = ComicMetadataParser.formatDisplayTitleForFolder(realFolderName, parsed.title)

                val existing = comicDao.getComicByDriveFileId(item.id)
                if (existing != null) {
                    val refreshedTitle = if (
                        ComicMetadataParser.isVolumeOrNumberOnlyTitle(existing.title) ||
                        existing.title.equals(parsed.title, ignoreCase = true)
                    ) {
                        displayTitle
                    } else {
                        existing.title
                    }
                    val refreshed = existing.copy(
                        title = refreshedTitle,
                        seriesName = realFolderName,
                        folderPath = realFolderPath,
                        volumeNumber = existing.volumeNumber ?: parsed.volumeNumber
                    )
                    if (refreshed != existing) {
                        comicDao.updateComic(refreshed)
                        runCatching { onComicCataloged(refreshed) }
                    }
                    skipped++
                    return@forEachIndexed
                }

                val isBundle = item.format == "ZIP" || item.format == "RAR"
                val rkQuery = item.resourceKey?.takeIf { it.isNotBlank() }?.let { "&resourcekey=${URLEncoder.encode(it, "UTF-8")}" }.orEmpty()

                val entity = ComicEntity(
                    title = displayTitle,
                    seriesName = realFolderName,
                    volumeNumber = parsed.volumeNumber,
                    format = item.format,
                    filePath = "",
                    coverPath = null,
                    fileSizeBytes = item.sizeBytes,
                    totalPages = 0,
                    currentPage = 0,
                    sourceLabel = "Drive Link (Online)",
                    driveFileId = item.id,
                    addedAt = System.currentTimeMillis(),
                    isDownloaded = false,
                    remoteUrl = "https://drive.usercontent.google.com/download?id=${item.id}&export=download&confirm=t$rkQuery",
                    folderPath = realFolderPath,
                    thumbnailUrl = if (item.format.equals("PDF", ignoreCase = true)) {
                        "https://drive.google.com/thumbnail?id=${item.id}&sz=w400$rkQuery"
                    } else null,
                    driveAccountEmail = null,
                    isDriveAuthRequired = false,
                    isCompressedBundle = isBundle
                )
                val insertedId = comicDao.insertComic(entity)
                runCatching { onComicCataloged(entity.copy(id = insertedId)) }
                added++
            }

            for ((directUrl, folderPair) in discoveredDirectUrls) {
                currentCoroutineContext().ensureActive()
                if (catalogDirectComicUrlOnline(directUrl, folderPair.first, folderPair.second)) {
                    added++
                } else {
                    skipped++
                }
            }

            BatchImportResult(
                importedCount = added,
                skippedCount = skipped,
                foldersScanned = foldersScanned
            )
        }
    }

    /**
     * Fetches a public Drive folder via BOTH `/drive/folders/<ID>` (complete `_DRIVE_ivd` JSON
     * with shortcuts, MIME types, sizes) and `embeddedfolderview?id=<ID>#list` fallback, merging results.
     */
    internal fun fetchAndParsePublicDriveFolder(folderId: String, resourceKey: String?): ParsedDrivePageResult {
        val rkParam = resourceKey?.takeIf { it.isNotBlank() }?.let { URLEncoder.encode(it, "UTF-8") }

        val folderUrl = buildString {
            append("https://drive.google.com/drive/folders/")
            append(folderId)
            if (rkParam != null) append("?resourcekey=").append(rkParam).append("&usp=sharing")
            else append("?usp=sharing")
        }
        val mainHtml = fetchHtmlWithBrowserAgent(folderUrl, desktop = true)
        val primaryResult = if (mainHtml.isNotBlank()) {
            DriveLinkAndHtmlParser.parseDriveFolderPageHtml(mainHtml, folderId)
        } else {
            ParsedDrivePageResult()
        }

        // If structured `_DRIVE_ivd` JSON succeeded with items, we already have the complete list with exact MIME types & shortcuts.
        if (primaryResult.usedStructuredJson && primaryResult.items.isNotEmpty()) {
            return primaryResult
        }

        // Otherwise also fetch `embeddedfolderview` (which works great on classic/shared folders) and merge!
        val embeddedUrl = buildString {
            append("https://drive.google.com/embeddedfolderview?id=")
            append(folderId)
            if (rkParam != null) append("&resourcekey=").append(rkParam)
            append("#list")
        }
        val embeddedHtml = fetchHtmlWithBrowserAgent(embeddedUrl, desktop = true)
        val embeddedResult = if (embeddedHtml.isNotBlank()) {
            DriveLinkAndHtmlParser.parseEmbeddedFolderViewHtml(embeddedHtml, folderId)
        } else {
            ParsedDrivePageResult()
        }

        val merged = linkedMapOf<String, ParsedDrivePageItem>()
        primaryResult.items.forEach { merged.putIfAbsent(it.id, it) }
        embeddedResult.items.forEach { merged.putIfAbsent(it.id, it) }

        return ParsedDrivePageResult(
            folderTitle = primaryResult.folderTitle ?: embeddedResult.folderTitle,
            items = merged.values.toList(),
            usedStructuredJson = primaryResult.usedStructuredJson
        )
    }

    /**
     * Checks whether a given Drive ID (e.g. from `drive.google.com/open?id=...`) resolves to a readable public folder.
     */
    fun isPublicDriveFolder(id: String, resourceKey: String? = null): Boolean {
        if (!SAFE_DRIVE_ID_REGEX.matches(id)) return false
        val parsed = fetchAndParsePublicDriveFolder(id, resourceKey)
        return parsed.items.isNotEmpty()
    }

    /**
     * Fetches text from a Google Doc, Google Sheet, or small text/link file inside a Drive folder
     * so embedded Google Drive folder/file links inside link-lists are automatically discovered.
     */
    fun fetchDriveLinkDocumentText(
        fileId: String,
        kind: DriveParsedItemKind,
        resourceKey: String? = null,
        authHeader: String? = null
    ): String {
        val rkParam = resourceKey?.takeIf { it.isNotBlank() }?.let { "&resourcekey=${URLEncoder.encode(it, "UTF-8")}" }.orEmpty()
        val url = when (kind) {
            DriveParsedItemKind.LINK_DOC ->
                "https://docs.google.com/document/d/$fileId/export?format=txt$rkParam"
            DriveParsedItemKind.LINK_SHEET ->
                "https://docs.google.com/spreadsheets/d/$fileId/export?format=csv$rkParam"
            else ->
                if (!authHeader.isNullOrBlank()) {
                    "https://www.googleapis.com/drive/v3/files/$fileId?alt=media"
                } else {
                    "https://drive.usercontent.google.com/download?id=$fileId&export=download&confirm=t$rkParam"
                }
        }
        return runCatching {
            val builder = Request.Builder()
                .url(url)
                .header("User-Agent", DESKTOP_CHROME_UA)
                .header("Accept", "text/plain,text/csv,text/html,*/*;q=0.8")
            if (!authHeader.isNullOrBlank()) {
                builder.header("Authorization", authHeader)
            }
            NetworkModule.okHttpClient.newCall(builder.build()).execute().use { resp ->
                if (!resp.isSuccessful) return@use ""
                val contentType = resp.header("Content-Type").orEmpty().lowercase()
                if (contentType.contains("octet-stream") && kind == DriveParsedItemKind.LINK_TEXT_FILE) {
                    // Still allow small .url / .txt files served as octet-stream, capped below
                }
                val stream = resp.body?.byteStream() ?: return@use ""
                val maxBytes = 512 * 1024
                val buffer = ByteArray(maxBytes)
                var totalRead = 0
                while (totalRead < maxBytes) {
                    val read = stream.read(buffer, totalRead, maxBytes - totalRead)
                    if (read <= 0) break
                    totalRead += read
                }
                String(buffer, 0, totalRead, Charsets.UTF_8)
            }
        }.getOrDefault("")
    }

    private fun fetchHtmlWithBrowserAgent(url: String, desktop: Boolean): String {
        return runCatching {
            val req = Request.Builder()
                .url(url)
                .header("User-Agent", if (desktop) DESKTOP_CHROME_UA else MOBILE_CHROME_UA)
                .header("Accept", "text/html,application/xhtml+xml,application/xml;q=0.9,*/*;q=0.8")
                .header("Accept-Language", "pt-BR,pt;q=0.9,en-US;q=0.8,en;q=0.7")
                .build()
            NetworkModule.okHttpClient.newCall(req).execute().use { resp ->
                if (!resp.isSuccessful) "" else resp.body?.string().orEmpty()
            }
        }.getOrDefault("")
    }

    private fun probePublicDriveFilename(fileId: String, resourceKey: String?): String? {
        val rkParam = resourceKey?.takeIf { it.isNotBlank() }?.let { "&resourcekey=${URLEncoder.encode(it, "UTF-8")}" }.orEmpty()
        val url = "https://drive.usercontent.google.com/download?id=$fileId&export=download&confirm=t$rkParam"
        return runCatching {
            val req = Request.Builder()
                .url(url)
                .head()
                .header("User-Agent", DESKTOP_CHROME_UA)
                .build()
            NetworkModule.okHttpClient.newCall(req).execute().use { resp ->
                val cd = resp.header("Content-Disposition")
                extractFilenameFromContentDisposition(cd)
            }
        }.getOrNull() ?: runCatching {
            val viewHtml = fetchHtmlWithBrowserAgent("https://drive.google.com/file/d/$fileId/view", desktop = true)
            DriveLinkAndHtmlParser.extractFolderTitleFromHtml(viewHtml)
        }.getOrNull()
    }

    private fun extractFilenameFromContentDisposition(header: String?): String? {
        if (header.isNullOrBlank()) return null
        val utf8Match = Regex("""filename\*=UTF-8''([^;\r\n]+)""", RegexOption.IGNORE_CASE).find(header)
        if (utf8Match != null) {
            return runCatching { java.net.URLDecoder.decode(utf8Match.groupValues[1], "UTF-8") }.getOrNull()
        }
        val quotedMatch = Regex("""filename="?([^";\r\n]+)"?""", RegexOption.IGNORE_CASE).find(header)
        return quotedMatch?.groupValues?.get(1)?.trim()
    }

    private suspend fun catalogDirectComicUrlOnline(
        directUrl: String,
        folderName: String,
        folderPath: String
    ): Boolean {
        val existing = comicDao.getComicByRemoteUrl(directUrl)
        if (existing != null) return false

        val cleanPath = directUrl.substringBefore('?').substringBefore('#')
        val rawName = runCatching {
            java.net.URLDecoder.decode(cleanPath.substringAfterLast('/'), "UTF-8")
        }.getOrDefault(cleanPath.substringAfterLast('/')).ifBlank { "Quadrinho Online.cbz" }
        val fmt = ComicMetadataParser.extractFormatFromNameOrMime(rawName) ?: "CBZ"
        val parsed = ComicMetadataParser.parseFilename(rawName)
        val realFolderName = folderName.trim().takeIf { it.isNotBlank() && it != "Pasta Compartilhada" }
            ?: ComicMetadataParser.extractCleanFolderName(parsed.title, parsed.seriesName)
        val realFolderPath = folderPath.trim().takeIf { it.isNotBlank() && it != "Pasta Compartilhada" }
            ?: realFolderName
        val displayTitle = ComicMetadataParser.formatDisplayTitleForFolder(realFolderName, parsed.title)

        val entity = ComicEntity(
            title = displayTitle,
            seriesName = realFolderName,
            volumeNumber = parsed.volumeNumber,
            format = fmt,
            filePath = "",
            sourceLabel = "Link Online",
            driveFileId = null,
            addedAt = System.currentTimeMillis(),
            isDownloaded = false,
            remoteUrl = directUrl,
            folderPath = realFolderPath,
            isCompressedBundle = fmt == "ZIP" || fmt == "RAR"
        )
        val insertedId = comicDao.insertComic(entity)
        runCatching { onComicCataloged(entity.copy(id = insertedId)) }
        return true
    }

    private fun resolveDriveApiComicFormat(fileName: String, mimeType: String?): String? {
        val explicit = ComicMetadataParser.extractFormatFromNameOrMime(fileName, mimeType)
        if (explicit != null) return explicit

        val lowerMime = mimeType.orEmpty().lowercase().trim()
        if (lowerMime == "application/x-zip" || lowerMime == "application/x-compressed") return "ZIP"
        if (lowerMime.startsWith("image/") || lowerMime.startsWith("video/") || lowerMime.startsWith("audio/")) return null
        if (lowerMime.startsWith("application/vnd.google-apps.")) return null

        // Recognize binary comic files uploaded to Drive without file extension (e.g. "01", "Vol 02")
        if (lowerMime == "application/octet-stream" || lowerMime == "binary/octet-stream" || lowerMime.isBlank()) {
            val lowerName = fileName.lowercase().trim()
            val ext = lowerName.substringAfterLast('.', "").takeIf { lowerName.contains('.') && it.length in 2..6 }
            if (ext == null || ext !in NON_COMIC_EXTENSIONS) {
                return "CBZ"
            }
        }
        return null
    }

    companion object {
        val SAFE_DRIVE_ID_REGEX = Regex("^[a-zA-Z0-9_-]{10,80}$")
        private val NON_COMIC_EXTENSIONS = setOf(
            "jpg", "jpeg", "png", "gif", "webp", "bmp", "svg", "ico", "heic", "tiff",
            "mp4", "mkv", "avi", "mov", "wmv", "webm", "flv", "m4v",
            "mp3", "wav", "flac", "aac", "ogg", "m4a",
            "exe", "msi", "apk", "aab", "dmg", "iso", "bat", "sh", "dll", "so",
            "doc", "docx", "xls", "xlsx", "ppt", "pptx", "odt", "ods", "odp",
            "txt", "url", "webloc", "html", "htm", "md", "csv",
            "ini", "nfo", "sfv", "par2", "torrent", "json", "xml", "yaml", "yml", "db", "sqlite"
        )
        const val DESKTOP_CHROME_UA =
            "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/128.0.0.0 Safari/537.36"
        const val MOBILE_CHROME_UA =
            "Mozilla/5.0 (Linux; Android 14; Pixel 8) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/128.0.0.0 Mobile Safari/537.36"
    }
}
