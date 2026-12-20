package com.example.data.repository

import com.example.data.archive.ComicArchiveException
import com.example.data.archive.ComicMetadataParser
import com.example.data.local.ComicDao
import com.example.data.local.ComicEntity
import com.example.data.remote.DriveFileDto
import com.example.data.remote.NetworkModule
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext
import okhttp3.Request
import retrofit2.HttpException
import java.net.URLEncoder
import java.util.Collections
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicInteger

data class DriveBrowseResult(
    val folders: List<DriveFileDto>,
    val files: List<DriveFileDto>
)

/**
 * Recursively crawls Google Drive folders (via authenticated Drive REST API v3 OR public shared links),
 * resolves Google Drive shortcuts, follows embedded link lists (Google Docs/Sheets/.txt/.url),
 * and catalogs EVERY recognized comic/ebook/archive (.CBR, .CBZ, .CB7, .PDF, .MOBI, .EPUB, .ZIP, .RAR)
 * into Room as online-only entries (0 bytes downloaded) using delta-only rescanning and batched writes.
 */
class DriveCatalogScanner(
    private val comicDao: ComicDao,
    private val onComicCataloged: suspend (ComicEntity) -> Unit = {},
    private val onComicsBatchCataloged: suspend (List<ComicEntity>) -> Unit = {},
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
                    if ((code == 401 || code == 403) && !triedTokenRefresh && refreshTokenProvider != null) {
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

            val frontier = mutableListOf<FolderNode>()
            val visited = Collections.synchronizedSet(mutableSetOf<String>())
            val discovered = ConcurrentHashMap<String, FoundEntry>()
            val extraDirectUrls = ConcurrentHashMap<String, Pair<String, String>>() // url -> (folderName, folderPath)

            val initialPath = if (isVirtualRoot ||
                resolvedRootName.equals("Meu Drive", ignoreCase = true) ||
                resolvedRootName.equals("Compartilhados comigo", ignoreCase = true) ||
                resolvedRootName.equals("Pasta do Drive", ignoreCase = true)
            ) {
                ""
            } else {
                resolvedRootName
            }
            frontier.add(FolderNode(folderId, resolvedRootName, initialPath, 0, resourceKey))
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
                        frontier.add(FolderNode(meta?.resolvedTargetId ?: ref.id, subName, subPath, 0, ref.resourceKey))
                    }
                }
            }
            seedFileRefs.forEach { ref ->
                if (SAFE_DRIVE_ID_REGEX.matches(ref.id) && !discovered.containsKey(ref.id)) {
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

            val foldersScanned = AtomicInteger(0)
            val linkDocsScanned = AtomicInteger(0)
            val anyApiPageSucceeded = java.util.concurrent.atomic.AtomicBoolean(false)
            val maxDepth = 20
            val maxItems = 50000
            val maxLinkDocs = 150
            val semaphore = Semaphore(6)

            while (frontier.isNotEmpty() && discovered.size < maxItems) {
                currentCoroutineContext().ensureActive()
                val currentWave = frontier.toList()
                frontier.clear()

                val nextWaveLists = coroutineScope {
                    currentWave.map { node ->
                        async {
                            semaphore.withPermit {
                                currentCoroutineContext().ensureActive()
                                val childFolders = mutableListOf<FolderNode>()
                                val scannedNow = foldersScanned.incrementAndGet()
                                if (scannedNow == 1 || scannedNow % 4 == 0) {
                                    onProgress(
                                        "Analisando pasta \"${node.name}\" ($scannedNow pastas • ${discovered.size} títulos)…",
                                        -1f
                                    )
                                }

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
                                    anyApiPageSucceeded.set(true)

                                    for (entry in resp.files) {
                                        var effectiveId = entry.resolvedTargetId
                                        var effectiveMime = entry.resolvedMimeType
                                        var effectiveIsFolder = entry.isFolderOrFolderShortcut
                                        val childRk = entry.shortcutDetails?.targetResourceKey ?: entry.resourceKey

                                        // Probe ambiguous shortcuts missing targetMimeType
                                        if (entry.isShortcut && entry.shortcutDetails?.targetMimeType.isNullOrBlank()) {
                                            val targetMeta = runCatching {
                                                val trk = childRk?.let { "$effectiveId/$it" }
                                                executeDriveApiWithRetry { auth ->
                                                    NetworkModule.googleDriveApi.getFileMetadata(auth, effectiveId, resourceKeys = trk)
                                                }
                                            }.getOrNull()
                                            if (targetMeta != null) {
                                                effectiveId = targetMeta.resolvedTargetId
                                                effectiveMime = targetMeta.resolvedMimeType
                                                effectiveIsFolder = targetMeta.isFolderOrFolderShortcut
                                            }
                                        }

                                        if (effectiveIsFolder) {
                                            if (node.depth < maxDepth && SAFE_DRIVE_ID_REGEX.matches(effectiveId) && visited.add(effectiveId)) {
                                                val nextPath = if (node.path.isBlank()) entry.name else "${node.path} / ${entry.name}"
                                                childFolders.add(FolderNode(effectiveId, entry.name, nextPath, node.depth + 1, childRk))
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

                                        // Inspect link documents (.txt, .url, .html, Google Docs/Sheets) inside folders
                                        val lowerMime = effectiveMime.orEmpty().lowercase()
                                        val lowerName = entry.name.lowercase()
                                        val isLinkDoc = lowerMime == "application/vnd.google-apps.document"
                                        val isLinkSheet = lowerMime == "application/vnd.google-apps.spreadsheet"
                                        val isSmallLinkText = (lowerMime == "text/plain" || lowerMime == "text/html" ||
                                            lowerName.endsWith(".txt") || lowerName.endsWith(".url") || lowerName.endsWith(".html") || lowerName.endsWith(".webloc")) &&
                                            entry.sizeBytes <= 512L * 1024L

                                        if ((isLinkDoc || isLinkSheet || isSmallLinkText) && linkDocsScanned.incrementAndGet() <= maxLinkDocs) {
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
                                                        childFolders.add(FolderNode(ref.id, subName, nextPath, node.depth + 1, ref.resourceKey))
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
                                                            childFolders.add(FolderNode(meta.resolvedTargetId, meta.name, nextPath, node.depth + 1, ref.resourceKey))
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
                                                    if (discovered.size < maxItems && !discovered.containsKey(ref.id)) {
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

                                // Fall back to public HTML parsing if a specific shared subfolder failed via Drive API
                                if (folderApiFailed && node.id != "shared" && node.id != "root") {
                                    val publicPage = fetchAndParsePublicDriveFolder(node.id, node.resourceKey)
                                    for (pubItem in publicPage.items) {
                                        when (pubItem.kind) {
                                            DriveParsedItemKind.FOLDER -> {
                                                if (node.depth < maxDepth && SAFE_DRIVE_ID_REGEX.matches(pubItem.id) && visited.add(pubItem.id)) {
                                                    val subName = pubItem.name.ifBlank { node.name }
                                                    val nextPath = if (node.path.isBlank()) subName else "${node.path} / $subName"
                                                    childFolders.add(FolderNode(pubItem.id, subName, nextPath, node.depth + 1, pubItem.resourceKey ?: node.resourceKey))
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
                                childFolders
                            }
                        }
                    }.awaitAll()
                }
                nextWaveLists.forEach { frontier.addAll(it) }
            }

            if (discovered.isEmpty() && extraDirectUrls.isEmpty()) {
                if (!anyApiPageSucceeded.get()) {
                    throw ComicArchiveException("Não foi possível listar esta pasta pela API do Google Drive.")
                }
                throw ComicArchiveException(
                    "Nenhum arquivo CBR, CBZ, PDF, MOBI, EPUB, ZIP ou RAR foi encontrado em \"$resolvedRootName\" ou nas subpastas."
                )
            }

            // Delta-only cataloging: preload all existing comics + dismissed IDs ONCE in memory
            val dismissedIds = runCatching { getDismissedDriveIds() }.getOrDefault(emptySet())
            val existingByDriveId = HashMap<String, ComicEntity>()
            val existingByRemoteUrl = HashMap<String, ComicEntity>()
            comicDao.getAllComicsOnce().forEach { c ->
                c.driveFileId?.trim()?.takeIf { it.isNotBlank() }?.let { existingByDriveId[it] = c }
                c.remoteUrl?.trim()?.takeIf { it.isNotBlank() }?.let { existingByRemoteUrl[it] = c }
            }

            val toInsert = mutableListOf<ComicEntity>()
            val toUpdate = mutableListOf<ComicEntity>()
            var skippedCount = 0
            val discoveredList = discovered.values.toList()
            val totalScannedCount = discoveredList.size + extraDirectUrls.size
            val scannedFoldersTotal = foldersScanned.get()

            onProgress(
                "Comparando $totalScannedCount títulos ($scannedFoldersTotal pastas) para importar só o que falta…",
                0.75f
            )

            val nowBase = System.currentTimeMillis()
            for ((idx, item) in discoveredList.withIndex()) {
                currentCoroutineContext().ensureActive()
                if (item.effectiveId in dismissedIds) {
                    skippedCount++
                    continue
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

                val existing = existingByDriveId[item.effectiveId]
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
                        toUpdate.add(refreshed)
                    }
                    skippedCount++
                    continue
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
                    addedAt = nowBase + idx,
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
                toInsert.add(entity)
                existingByDriveId[item.effectiveId] = entity
            }

            for ((directUrl, folderPair) in extraDirectUrls) {
                if (existingByRemoteUrl.containsKey(directUrl)) {
                    skippedCount++
                } else {
                    val entity = buildDirectUrlComicEntity(directUrl, folderPair.first, folderPair.second)
                    toInsert.add(entity)
                    existingByRemoteUrl[directUrl] = entity
                }
            }

            // Batch Room updates + inserts + batch Firestore sync (only missing/changed items!)
            if (toUpdate.isNotEmpty()) {
                for (chunk in toUpdate.chunked(250)) {
                    comicDao.updateComics(chunk)
                }
                runCatching { onComicsBatchCataloged(toUpdate) }
            }

            if (toInsert.isNotEmpty()) {
                var insertedSoFar = 0
                val insertedAll = ArrayList<ComicEntity>(toInsert.size)
                for (chunk in toInsert.chunked(250)) {
                    currentCoroutineContext().ensureActive()
                    val ids = comicDao.insertComics(chunk)
                    chunk.forEachIndexed { i, entity ->
                        val rowId = ids.getOrNull(i) ?: 0L
                        insertedAll.add(if (rowId > 0L) entity.copy(id = rowId) else entity)
                    }
                    insertedSoFar += chunk.size
                    onProgress(
                        "Importando novos $insertedSoFar/${toInsert.size} ($scannedFoldersTotal pastas) • 0 MB baixados",
                        0.75f + 0.25f * (insertedSoFar.toFloat() / toInsert.size.toFloat())
                    )
                }
                runCatching { onComicsBatchCataloged(insertedAll) }
            }

            BatchImportResult(
                importedCount = toInsert.size,
                skippedCount = skippedCount,
                foldersScanned = scannedFoldersTotal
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

            val frontier = mutableListOf<FolderQueueItem>()
            val visitedFolders = Collections.synchronizedSet(mutableSetOf<String>())
            val discoveredFiles = ConcurrentHashMap<String, DiscoveredPublicFile>()
            val discoveredDirectUrls = ConcurrentHashMap<String, Pair<String, String>>() // url -> (folderName, folderPath)
            val scannedLinkDocIds = Collections.synchronizedSet(mutableSetOf<String>())

            if (rootFolderId.isNotBlank()) {
                frontier.add(FolderQueueItem(rootFolderId, seedFolderName, seedFolderName, 0, rootResourceKey))
                visitedFolders.add(rootFolderId)
            }
            seedFolderRefs.forEach { ref ->
                if (SAFE_DRIVE_ID_REGEX.matches(ref.id) && visitedFolders.add(ref.id)) {
                    frontier.add(FolderQueueItem(ref.id, seedFolderName, seedFolderName, 0, ref.resourceKey))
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

            val foldersScanned = AtomicInteger(0)
            val maxDepth = 20
            val maxFilesCap = 50000
            val maxLinkDocsCap = 150
            val semaphore = Semaphore(5)

            while (frontier.isNotEmpty() && discoveredFiles.size < maxFilesCap) {
                currentCoroutineContext().ensureActive()
                val currentWave = frontier.toList()
                frontier.clear()

                val nextWaveLists = coroutineScope {
                    currentWave.map { current ->
                        async {
                            semaphore.withPermit {
                                currentCoroutineContext().ensureActive()
                                val childFolders = mutableListOf<FolderQueueItem>()
                                val scannedNow = foldersScanned.incrementAndGet()
                                if (scannedNow == 1 || scannedNow % 4 == 0) {
                                    onProgress(
                                        "Varrendo pasta \"${current.name}\" ($scannedNow pastas • ${discoveredFiles.size + discoveredDirectUrls.size} títulos)…",
                                        -1f
                                    )
                                }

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
                                    return@withPermit emptyList()
                                }

                                if (pageResult.items.isEmpty()) return@withPermit emptyList()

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
                                                childFolders.add(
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
                                                childFolders.add(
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
                                                val docText = fetchDriveLinkDocumentText(
                                                    fileId = item.id,
                                                    kind = item.kind,
                                                    resourceKey = item.resourceKey ?: current.resourceKey
                                                )
                                                if (docText.isNotBlank()) {
                                                    val extracted = DriveLinkAndHtmlParser.extractLinksFromText(docText)
                                                    extracted.driveFolders.forEach { ref ->
                                                        if (current.depth < maxDepth && SAFE_DRIVE_ID_REGEX.matches(ref.id) && visitedFolders.add(ref.id)) {
                                                            childFolders.add(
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
                                                            childFolders.add(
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
                                                        if (discoveredFiles.size < maxFilesCap && !discoveredFiles.containsKey(ref.id) && SAFE_DRIVE_ID_REGEX.matches(ref.id)) {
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
                                childFolders
                            }
                        }
                    }.awaitAll()
                }
                nextWaveLists.forEach { frontier.addAll(it) }
            }

            if (discoveredFiles.isEmpty() && discoveredDirectUrls.isEmpty()) {
                throw ComicArchiveException(
                    "Nenhum arquivo CBR, CBZ, PDF, MOBI, EPUB, ZIP ou RAR acessível foi encontrado neste link. " +
                        "No Google Drive, abra os 3 pontinhos da pasta → Compartilhar e mude para \"Qualquer pessoa com o link\" antes de copiar!"
                )
            }

            // Delta-only cataloging: preload all existing comics + dismissed IDs ONCE in memory
            val dismissedIds = runCatching { getDismissedDriveIds() }.getOrDefault(emptySet())
            val existingByDriveId = HashMap<String, ComicEntity>()
            val existingByRemoteUrl = HashMap<String, ComicEntity>()
            comicDao.getAllComicsOnce().forEach { c ->
                c.driveFileId?.trim()?.takeIf { it.isNotBlank() }?.let { existingByDriveId[it] = c }
                c.remoteUrl?.trim()?.takeIf { it.isNotBlank() }?.let { existingByRemoteUrl[it] = c }
            }

            val toInsert = mutableListOf<ComicEntity>()
            val toUpdate = mutableListOf<ComicEntity>()
            var skipped = 0
            val list = discoveredFiles.values.toList()
            val totalScanned = (list.size + discoveredDirectUrls.size).coerceAtLeast(1)
            val scannedFoldersTotal = foldersScanned.get()

            onProgress(
                "Comparando $totalScanned títulos ($scannedFoldersTotal pastas) para importar só o que falta…",
                0.75f
            )

            val nowBase = System.currentTimeMillis()
            for ((idx, item) in list.withIndex()) {
                currentCoroutineContext().ensureActive()
                if (item.id in dismissedIds) {
                    skipped++
                    continue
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

                val existing = existingByDriveId[item.id]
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
                        toUpdate.add(refreshed)
                    }
                    skipped++
                    continue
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
                    addedAt = nowBase + idx,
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
                toInsert.add(entity)
                existingByDriveId[item.id] = entity
            }

            for ((directUrl, folderPair) in discoveredDirectUrls) {
                if (existingByRemoteUrl.containsKey(directUrl)) {
                    skipped++
                } else {
                    val entity = buildDirectUrlComicEntity(directUrl, folderPair.first, folderPair.second)
                    toInsert.add(entity)
                    existingByRemoteUrl[directUrl] = entity
                }
            }

            if (toUpdate.isNotEmpty()) {
                for (chunk in toUpdate.chunked(250)) {
                    comicDao.updateComics(chunk)
                }
                runCatching { onComicsBatchCataloged(toUpdate) }
            }

            if (toInsert.isNotEmpty()) {
                var insertedSoFar = 0
                val insertedAll = ArrayList<ComicEntity>(toInsert.size)
                for (chunk in toInsert.chunked(250)) {
                    currentCoroutineContext().ensureActive()
                    val ids = comicDao.insertComics(chunk)
                    chunk.forEachIndexed { i, entity ->
                        val rowId = ids.getOrNull(i) ?: 0L
                        insertedAll.add(if (rowId > 0L) entity.copy(id = rowId) else entity)
                    }
                    insertedSoFar += chunk.size
                    onProgress(
                        "Importando novos $insertedSoFar/${toInsert.size} ($scannedFoldersTotal pastas) • 0 MB baixados",
                        0.75f + 0.25f * (insertedSoFar.toFloat() / toInsert.size.toFloat())
                    )
                }
                runCatching { onComicsBatchCataloged(insertedAll) }
            }

            BatchImportResult(
                importedCount = toInsert.size,
                skippedCount = skipped,
                foldersScanned = scannedFoldersTotal
            )
        }
    }

    /**
     * Fetches a public Drive folder via BOTH `/drive/folders/<ID>` (`_DRIVE_ivd` + `AF_initDataCallback`)
     * AND `embeddedfolderview?id=<ID>#list`, always merging results so SSR truncation never drops items.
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

    private fun buildDirectUrlComicEntity(
        directUrl: String,
        folderName: String,
        folderPath: String
    ): ComicEntity {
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

        return ComicEntity(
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
    }

    private suspend fun catalogDirectComicUrlOnline(
        directUrl: String,
        folderName: String,
        folderPath: String
    ): Boolean {
        val existing = comicDao.getComicByRemoteUrl(directUrl)
        if (existing != null) return false
        val entity = buildDirectUrlComicEntity(directUrl, folderName, folderPath)
        val insertedId = comicDao.insertComic(entity)
        runCatching { onComicCataloged(entity.copy(id = insertedId)) }
        return true
    }

    internal fun resolveDriveApiComicFormat(fileName: String, mimeType: String?): String? {
        val explicit = ComicMetadataParser.extractFormatFromNameOrMime(fileName, mimeType)
        if (explicit != null) return explicit

        val lowerMime = mimeType.orEmpty().lowercase().trim()
        val lowerName = fileName.lowercase().trim()
        val ext = lowerName.substringAfterLast('.', "").takeIf { lowerName.contains('.') && it.length in 2..6 }
        if (ext == "cb7" || ext == "7z" || lowerMime.contains("7z")) return "ZIP"
        if (ext == "cbt") return "CBZ"
        if (lowerMime == "application/x-zip" || lowerMime == "application/x-zip-compressed" || lowerMime == "application/x-compressed") return "ZIP"
        if (lowerMime == "application/x-rar" || lowerMime == "application/x-rar-compressed" || lowerMime == "application/vnd.rar") return "RAR"
        if (lowerMime.startsWith("image/") || lowerMime.startsWith("video/") || lowerMime.startsWith("audio/")) return null
        if (lowerMime.startsWith("application/vnd.google-apps.")) return null

        // Recognize binary comic files uploaded to Drive without file extension (e.g. "01", "Vol 02")
        if (lowerMime == "application/octet-stream" || lowerMime == "binary/octet-stream" || lowerMime.isBlank()) {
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
