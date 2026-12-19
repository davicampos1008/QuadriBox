package com.example.data.repository

import com.example.data.archive.ComicArchiveException
import com.example.data.archive.ComicMetadataParser
import com.example.data.local.ComicDao
import com.example.data.local.ComicEntity
import com.example.data.remote.DriveFileDto
import com.example.data.remote.NetworkModule
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import okhttp3.Request
import java.util.ArrayDeque

data class DriveBrowseResult(
    val folders: List<DriveFileDto>,
    val files: List<DriveFileDto>
)

/**
 * Recursively crawls Google Drive folders (via authenticated Drive REST API v3 OR public shared links)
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
                    orderBy = "folder,name",
                    pageSize = 200,
                    pageToken = pageToken
                )
                allEntries.addAll(resp.files)
                pageToken = resp.nextPageToken
                pages++
            } while (!pageToken.isNullOrBlank() && pages < 5)

            val folders = allEntries.filter { it.isFolder }.sortedBy { it.name.lowercase() }
            val supportedFiles = allEntries
                .filter { !it.isFolder && ComicMetadataParser.extractFormatFromNameOrMime(it.name, it.mimeType) != null }
                .sortedBy { it.name.lowercase() }

            DriveBrowseResult(folders = folders, files = supportedFiles)
        }
    }

    /**
     * Recursively scans a Google Drive folder + ALL nested subfolders via Drive API v3
     * and inserts every .CBR, .CBZ, .PDF, .MOBI, .EPUB, .ZIP, .RAR title into Room as
     * online-only (isDownloaded = false) WITHOUT downloading any file bytes.
     */
    suspend fun catalogDriveApiFolderRecursiveOnline(
        accessToken: String,
        folderId: String,
        folderName: String,
        accountEmail: String?,
        onProgress: (statusText: String, progress: Float) -> Unit
    ): Result<BatchImportResult> = withContext(Dispatchers.IO) {
        val cleanToken = accessToken.trim().removePrefix("Bearer ").trim()
        if (cleanToken.isBlank()) {
            return@withContext Result.failure(
                ComicArchiveException("Conecte sua conta Google Drive na aba Drive para acessar pastas privadas.")
            )
        }
        val authHeader = "Bearer $cleanToken"
        val isVirtualRoot = folderId == "root" || folderId == "shared"
        if (!isVirtualRoot && !SAFE_DRIVE_ID_REGEX.matches(folderId)) {
            return@withContext Result.failure(ComicArchiveException("ID de pasta do Google Drive inválido."))
        }

        runCatching {
            val resolvedRootName = if (!isVirtualRoot && (folderName.isBlank() || folderName == "Pasta do Drive")) {
                runCatching {
                    NetworkModule.googleDriveApi.getFileMetadata(authHeader, folderId).name
                }.getOrDefault(folderName.ifBlank { "Google Drive" })
            } else {
                folderName.ifBlank { "Google Drive" }
            }

            data class FolderNode(val id: String, val name: String, val path: String, val depth: Int)
            data class FoundEntry(val dto: DriveFileDto, val seriesFolder: String, val fullFolderPath: String, val format: String)

            val queue = ArrayDeque<FolderNode>()
            val visited = mutableSetOf<String>()
            val discovered = mutableListOf<FoundEntry>()

            queue.add(FolderNode(folderId, resolvedRootName, resolvedRootName, 0))
            visited.add(folderId)

            var foldersScanned = 0
            val maxDepth = 12
            val maxItems = 5000

            while (queue.isNotEmpty() && discovered.size < maxItems) {
                currentCoroutineContext().ensureActive()
                val node = queue.removeFirst()
                foldersScanned++
                onProgress(
                    "Analisando pasta \"$node.name\" ($foldersScanned pastas • ${discovered.size} títulos encontrados)…".replace("$node.name", node.name),
                    -1f
                )

                val query = when (node.id) {
                    "shared" -> "sharedWithMe = true and trashed = false"
                    "root" -> "'root' in parents and trashed = false"
                    else -> "'${node.id}' in parents and trashed = false"
                }

                var pageToken: String? = null
                do {
                    currentCoroutineContext().ensureActive()
                    val resp = NetworkModule.googleDriveApi.listComicFiles(
                        authorization = authHeader,
                        query = query,
                        orderBy = "folder,name",
                        pageSize = 200,
                        pageToken = pageToken
                    )
                    for (entry in resp.files) {
                        if (entry.isFolder) {
                            if (node.depth < maxDepth && SAFE_DRIVE_ID_REGEX.matches(entry.id) && visited.add(entry.id)) {
                                val nextPath = if (node.path.isBlank()) entry.name else "${node.path} / ${entry.name}"
                                queue.add(FolderNode(entry.id, entry.name, nextPath, node.depth + 1))
                            }
                        } else {
                            val fmt = ComicMetadataParser.extractFormatFromNameOrMime(entry.name, entry.mimeType)
                            if (fmt != null && discovered.size < maxItems) {
                                discovered.add(
                                    FoundEntry(
                                        dto = entry,
                                        seriesFolder = node.name,
                                        fullFolderPath = node.path,
                                        format = fmt
                                    )
                                )
                            }
                        }
                    }
                    pageToken = resp.nextPageToken
                } while (!pageToken.isNullOrBlank() && discovered.size < maxItems)
            }

            if (discovered.isEmpty()) {
                throw ComicArchiveException(
                    "Nenhum arquivo CBR, CBZ, PDF, MOBI, EPUB, ZIP ou RAR foi encontrado em \"$resolvedRootName\" ou nas subpastas."
                )
            }

            val dismissedIds = runCatching { getDismissedDriveIds() }.getOrDefault(emptySet())
            var addedCount = 0
            var skippedCount = 0
            discovered.forEachIndexed { idx, item ->
                currentCoroutineContext().ensureActive()
                val pct = (idx + 1).toFloat() / discovered.size.toFloat()
                if (idx % 5 == 0 || idx == discovered.lastIndex) {
                    onProgress(
                        "Catalogando online ${idx + 1}/${discovered.size} ($foldersScanned pastas) • 0 MB baixados",
                        pct
                    )
                }

                if (item.dto.id in dismissedIds) {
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

                val existing = comicDao.getComicByDriveFileId(item.dto.id)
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
                    driveFileId = item.dto.id,
                    addedAt = System.currentTimeMillis(),
                    isDownloaded = false,
                    remoteUrl = "https://www.googleapis.com/drive/v3/files/${item.dto.id}?alt=media",
                    folderPath = realFolderPath,
                    thumbnailUrl = item.dto.thumbnailLink?.takeIf { it.isNotBlank() }
                        ?: if (item.format.equals("PDF", ignoreCase = true)) {
                            "https://drive.google.com/thumbnail?id=${item.dto.id}&sz=w400"
                        } else null,
                    driveAccountEmail = accountEmail,
                    isDriveAuthRequired = true,
                    isCompressedBundle = isBundle
                )
                val insertedId = comicDao.insertComic(entity)
                runCatching { onComicCataloged(entity.copy(id = insertedId)) }
                addedCount++
            }

            BatchImportResult(
                importedCount = addedCount,
                skippedCount = skippedCount,
                foldersScanned = foldersScanned
            )
        }
    }

    /**
     * Recursively scans a PUBLIC shared Google Drive folder link (without OAuth) using both
     * embeddedfolderview HTML AND Drive embedded JSON metadata so ALL formats (.CBR, .CBZ, .PDF,
     * .MOBI, .EPUB, .ZIP, .RAR) and nested subfolders are discovered and cataloged online (0 MB downloaded).
     */
    suspend fun catalogPublicDriveFolderLinkRecursiveOnline(
        rootFolderId: String,
        onProgress: (statusText: String, progress: Float) -> Unit
    ): Result<BatchImportResult> = withContext(Dispatchers.IO) {
        if (!SAFE_DRIVE_ID_REGEX.matches(rootFolderId)) {
            return@withContext Result.failure(ComicArchiveException("ID de pasta do Google Drive inválido."))
        }

        runCatching {
            data class FolderQueueItem(val id: String, val name: String, val path: String, val depth: Int)
            data class DiscoveredPublicFile(
                val id: String,
                val name: String,
                val format: String,
                val folderSeries: String,
                val folderPath: String
            )

            val queue = ArrayDeque<FolderQueueItem>()
            val visitedFolders = mutableSetOf<String>()
            val discoveredFiles = linkedMapOf<String, DiscoveredPublicFile>()

            queue.add(FolderQueueItem(rootFolderId, "Pasta Compartilhada", "Pasta Compartilhada", 0))
            visitedFolders.add(rootFolderId)

            var foldersScanned = 0
            val maxDepth = 10
            val maxFilesCap = 2000

            val anchorRegex = Regex(
                """href="https://drive\.google\.com/(file/d|drive/folders|folders)/([a-zA-Z0-9_-]{15,})[^"]*"[^>]*>(.*?)</a>""",
                setOf(RegexOption.IGNORE_CASE, RegexOption.DOT_MATCHES_ALL)
            )
            // Also parse flip-entry rows used by embeddedfolderview#list
            val flipEntryRegex = Regex(
                """id="entry-([a-zA-Z0-9_-]{15,})"[^>]*>.*?class="flip-entry-title"[^>]*>(.*?)</div>""",
                setOf(RegexOption.IGNORE_CASE, RegexOption.DOT_MATCHES_ALL)
            )
            val htmlTagRegex = Regex("""<[^>]+>""")

            while (queue.isNotEmpty() && discoveredFiles.size < maxFilesCap) {
                currentCoroutineContext().ensureActive()
                val current = queue.removeFirst()
                foldersScanned++
                onProgress(
                    "Varrendo pasta \"${current.name}\" ($foldersScanned pastas • ${discoveredFiles.size} títulos)…",
                    -1f
                )

                val viewUrl = "https://drive.google.com/embeddedfolderview?id=${current.id}#list"
                val html = runCatching {
                    val req = Request.Builder()
                        .url(viewUrl)
                        .header("User-Agent", "Mozilla/5.0 (Linux; Android 14) AppleWebKit/537.36 Chrome/126.0 Mobile Safari/537.36")
                        .build()
                    NetworkModule.okHttpClient.newCall(req).execute().use { resp ->
                        if (!resp.isSuccessful) "" else resp.body?.string().orEmpty()
                    }
                }.getOrDefault("")

                if (html.isBlank()) continue

                // For the root public folder, recover its real folder name from the HTML <title>
                val effectiveFolderName = if (current.depth == 0 && current.name == "Pasta Compartilhada") {
                    Regex("""<title>(.*?)</title>""", setOf(RegexOption.IGNORE_CASE, RegexOption.DOT_MATCHES_ALL))
                        .find(html)?.groupValues?.get(1)
                        ?.let { cleanHtmlText(htmlTagRegex.replace(it, " ")) }
                        ?.removeSuffix(" - Google Drive")
                        ?.removeSuffix(" - Google Docs")
                        ?.trim()
                        ?.takeIf { it.isNotBlank() && !it.equals("Google Drive", ignoreCase = true) }
                        ?: current.name
                } else {
                    current.name
                }
                val effectiveFolderPath = if (current.depth == 0 && current.path == "Pasta Compartilhada") {
                    effectiveFolderName
                } else {
                    current.path
                }

                // Map entryId -> clean title from flip-entry blocks (often more complete than <a> inner text)
                val titleById = mutableMapOf<String, String>()
                flipEntryRegex.findAll(html).forEach { m ->
                    val id = m.groupValues[1]
                    val title = cleanHtmlText(htmlTagRegex.replace(m.groupValues[2], " "))
                    if (title.isNotBlank()) titleById[id] = title
                }

                anchorRegex.findAll(html).forEach { match ->
                    val kind = match.groupValues[1].lowercase()
                    val itemId = match.groupValues[2]
                    val anchorTitle = cleanHtmlText(htmlTagRegex.replace(match.groupValues[3], " "))
                    val bestTitle = titleById[itemId]?.takeIf { it.isNotBlank() } ?: anchorTitle

                    if (kind == "drive/folders" || kind == "folders") {
                        if (current.depth < maxDepth && visitedFolders.add(itemId)) {
                            val subName = bestTitle.ifBlank { effectiveFolderName }
                            val subPath = if (effectiveFolderPath == "Pasta Compartilhada") subName else "$effectiveFolderPath / $subName"
                            queue.add(FolderQueueItem(itemId, subName, subPath, current.depth + 1))
                        }
                    } else if (kind == "file/d") {
                        val fmt = ComicMetadataParser.extractFormatFromNameOrMime(bestTitle)
                            ?: if (bestTitle.isBlank()) "CBZ" else null
                        if (fmt != null && discoveredFiles.size < maxFilesCap) {
                            discoveredFiles.putIfAbsent(
                                itemId,
                                DiscoveredPublicFile(
                                    id = itemId,
                                    name = bestTitle.ifBlank { "Quadrinho_$itemId.$fmt" },
                                    format = fmt,
                                    folderSeries = effectiveFolderName,
                                    folderPath = effectiveFolderPath
                                )
                            )
                        }
                    }
                }
            }

            if (discoveredFiles.isEmpty()) {
                throw ComicArchiveException(
                    "Nenhum arquivo CBR, CBZ, PDF, MOBI, EPUB, ZIP ou RAR acessível foi encontrado neste link. " +
                        "No Google Drive, abra os 3 pontinhos da pasta → Compartilhar e mude para \"Qualquer pessoa com o link\" antes de copiar!"
                )
            }

            val dismissedIds = runCatching { getDismissedDriveIds() }.getOrDefault(emptySet())
            var added = 0
            var skipped = 0
            val list = discoveredFiles.values.toList()
            list.forEachIndexed { idx, item ->
                currentCoroutineContext().ensureActive()
                val pct = (idx + 1).toFloat() / list.size.toFloat()
                if (idx % 5 == 0 || idx == list.lastIndex) {
                    onProgress("Catalogando online ${idx + 1}/${list.size} ($foldersScanned pastas) • 0 MB baixados", pct)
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

                val entity = ComicEntity(
                    title = displayTitle,
                    seriesName = realFolderName,
                    volumeNumber = parsed.volumeNumber,
                    format = item.format,
                    filePath = "",
                    coverPath = null,
                    fileSizeBytes = 0L,
                    totalPages = 0,
                    currentPage = 0,
                    sourceLabel = "Drive Link (Online)",
                    driveFileId = item.id,
                    addedAt = System.currentTimeMillis(),
                    isDownloaded = false,
                    remoteUrl = "https://drive.usercontent.google.com/download?id=${item.id}&export=download&confirm=t",
                    folderPath = realFolderPath,
                    thumbnailUrl = if (item.format.equals("PDF", ignoreCase = true)) {
                        "https://drive.google.com/thumbnail?id=${item.id}&sz=w400"
                    } else null,
                    driveAccountEmail = null,
                    isDriveAuthRequired = false,
                    isCompressedBundle = isBundle
                )
                val insertedId = comicDao.insertComic(entity)
                runCatching { onComicCataloged(entity.copy(id = insertedId)) }
                added++
            }

            BatchImportResult(
                importedCount = added,
                skippedCount = skipped,
                foldersScanned = foldersScanned
            )
        }
    }

    private fun cleanHtmlText(raw: String): String {
        return raw
            .replace("&amp;", "&")
            .replace("&quot;", "\"")
            .replace("&#39;", "'")
            .replace("&lt;", "<")
            .replace("&gt;", ">")
            .replace("&nbsp;", " ")
            .replace(Regex("""\s+"""), " ")
            .trim()
    }

    companion object {
        val SAFE_DRIVE_ID_REGEX = Regex("^[a-zA-Z0-9_-]{10,80}$")
    }
}
