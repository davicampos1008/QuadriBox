package com.example.data.repository

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.net.Uri
import android.provider.DocumentsContract
import android.provider.OpenableColumns
import com.example.data.archive.ComicArchiveEngine
import com.example.data.archive.ComicArchiveException
import com.example.data.archive.ComicMetadataParser
import com.example.data.archive.ComicUnpacker
import com.example.data.archive.DetectedArchiveFormat
import com.example.data.archive.IndexedComicArchive
import com.example.data.archive.OnlineCbzStreamer
import com.example.data.archive.SmartFolderMatcher
import com.example.data.local.ComicDao
import com.example.data.local.ComicEntity
import com.example.data.local.HiddenVaultGuard
import com.example.data.local.ReaderPreferences
import com.example.data.local.ReadingMode
import com.example.data.local.SaveDestination
import com.example.data.notifications.DownloadNotificationHelper
import com.example.data.remote.CloudComic
import com.example.data.remote.DriveFileDto
import com.example.data.remote.FirestoreComicSyncRepository
import com.example.data.remote.GoogleDriveAuthManager
import com.example.data.remote.NetworkModule
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.conflate
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.merge
import kotlinx.coroutines.flow.shareIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext
import kotlinx.coroutines.yield
import okhttp3.Request
import java.io.BufferedOutputStream
import java.io.File
import java.io.FileOutputStream
import java.util.ArrayDeque
import java.util.Collections
import java.util.UUID
import java.util.concurrent.atomic.AtomicInteger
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

data class MaterializedComicResult(
    val primaryComicId: Long,
    val unpackedCount: Int,
    val summary: String
)

data class CoverEnrichmentProgress(
    val processedCount: Int,
    val totalPendingCount: Int,
    val currentTitle: String
) {
    val fraction: Float
        get() = if (totalPendingCount > 0) {
            (processedCount.toFloat() / totalPendingCount.toFloat()).coerceIn(0f, 1f)
        } else 0f
}

data class WebSiteDownloadRequest(
    val url: String,
    val siteName: String,
    val suggestedFileName: String? = null,
    val cookieHeader: String? = null,
    val refererUrl: String? = null,
    val userAgent: String? = null
)

class ComicRepository(
    private val context: Context,
    private val comicDao: ComicDao,
    val archiveEngine: ComicArchiveEngine,
    private val readerPreferences: ReaderPreferences,
    private val firestoreSyncRepositoryProvider: () -> FirestoreComicSyncRepository? = { null }
) {
    private val firestoreSyncRepository: FirestoreComicSyncRepository?
        get() = firestoreSyncRepositoryProvider()
    private val cloudSyncScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val cloudBatchUploadMutex = Mutex()
    private val recentDeletedKeys = java.util.concurrent.ConcurrentHashMap<String, Long>()
    private val recentHiddenOverrides = java.util.concurrent.ConcurrentHashMap<Long, Pair<Boolean, Long>>()
    private val smartStorage = SmartStorageManager(context)
    private val remoteStreamer = OnlineCbzStreamer()
    private val driveScanner = DriveCatalogScanner(
        comicDao = comicDao,
        onComicCataloged = { comic ->
            cloudSyncScope.launch {
                runCatching { firestoreSyncRepository?.syncComicToCloud(comic, preferDirectCreate = true) }
            }
        },
        onComicsBatchCataloged = { comics ->
            if (comics.isNotEmpty()) {
                val snapshot = comics.toList()
                cloudSyncScope.launch {
                    cloudBatchUploadMutex.withLock {
                        runCatching { firestoreSyncRepository?.uploadMissingComicsBatch(snapshot) }
                    }
                }
            }
        },
        getDismissedDriveIds = { readerPreferences.getDismissedDriveFileIds() }
    )

    private val localCatalogRefreshTrigger = MutableStateFlow(0L)
    @Volatile
    private var lastLoadedCatalog: List<ComicEntity> = emptyList()

    /**
     * Single shared, crash-proof catalog stream:
     * - Triggered by Room's 4-byte `SELECT COUNT(*)` invalidation flow (never overflows 2 MB CursorWindow).
     * - Reads rows in bounded 100-row keyset pages (`getAllComicsSafelyPaged`) ONCE and shares the
     *   exact same list across all ViewModels via `shareIn(..., replay = 1)` (5x less DB contention).
     * - Enforces `HiddenVaultGuard` on every emission so locked comics can NEVER surface as visible.
     */
    val allComicsFlow: Flow<List<ComicEntity>> = merge(
        comicDao.observeComicsTableInvalidation().map { Unit },
        localCatalogRefreshTrigger.drop(1).map { Unit }
    )
        .conflate()
        .map {
            val rows = runCatching { comicDao.getAllComicsSafelyPaged(pageSize = 100) }
                .getOrElse { lastLoadedCatalog }
            HiddenVaultGuard.seedFromHiddenRoomComics(context, rows)
            val guarded = HiddenVaultGuard.enforceHiddenState(context, rows)
            lastLoadedCatalog = guarded
            guarded
        }
        .flowOn(Dispatchers.IO)
        .shareIn(
            scope = cloudSyncScope,
            started = SharingStarted.Eagerly,
            replay = 1
        )

    private fun notifyLocalCatalogChanged() {
        localCatalogRefreshTrigger.update { it + 1L }
    }

    /**
     * Merges comics synced from the user's Firebase Firestore account into the local Room shelf.
     * - Comics not present on this device are imported as cloud-ready (0 MB) with their link, cover URL,
     *   normalized folder name, and reading progress/favorites/bookmarks intact so opening them downloads locally.
     * - Existing local comics adopt newer cross-device reading progress, favorites, bookmarks, and cover URLs.
     */
    suspend fun mergeCloudComicsIntoLocal(
        cloudComics: List<CloudComic>,
        pruneDeletedCloudItems: Boolean = false
    ): Int = withContext(Dispatchers.IO) {
        if (cloudComics.isEmpty() && !pruneDeletedCloudItems) return@withContext 0
        val existingList = comicDao.getAllComicsSafelyPaged()
        HiddenVaultGuard.seedFromHiddenRoomComics(context, existingList)
        val byDocId = mutableMapOf<String, ComicEntity>()
        val byRemoteUrl = mutableMapOf<String, ComicEntity>()
        val byDriveId = mutableMapOf<String, ComicEntity>()

        for (local in existingList) {
            firestoreSyncRepository?.computeCloudDocId(local)?.let { byDocId[it] = local }
            local.remoteUrl?.trim()?.takeIf { it.isNotBlank() }?.let { byRemoteUrl[it] = local }
            local.driveFileId?.trim()?.takeIf { it.isNotBlank() }?.let { byDriveId[it] = local }
        }

        val nowMs = System.currentTimeMillis()
        recentDeletedKeys.entries.removeIf { nowMs - it.value > 45_000L }
        recentHiddenOverrides.entries.removeIf { nowMs - it.value.second > 45_000L }

        val dismissedDriveIds = runCatching { readerPreferences.getDismissedDriveFileIds() }.getOrDefault(emptySet())
        val toInsert = mutableListOf<ComicEntity>()
        val toUpdate = mutableListOf<ComicEntity>()
        val legacyLocalHiddenToPush = mutableListOf<ComicEntity>()
        val localNewerProgressToPush = mutableListOf<ComicEntity>()
        val matchedLocalIds = HashSet<Long>(cloudComics.size)
        for (cloud in cloudComics) {
            val extractedDriveId = cloud.remoteUrl?.let { extractDriveFileId(it) }
            val trimmedRemote = cloud.remoteUrl?.trim()
            if (recentDeletedKeys.containsKey(cloud.id) ||
                (trimmedRemote != null && recentDeletedKeys.containsKey(trimmedRemote)) ||
                (extractedDriveId != null && (extractedDriveId in dismissedDriveIds || recentDeletedKeys.containsKey(extractedDriveId)))
            ) {
                continue
            }
            val matchedLocal = byDocId[cloud.id]
                ?: trimmedRemote?.takeIf { it.isNotBlank() }?.let { byRemoteUrl[it] }
                ?: extractedDriveId?.let { byDriveId[it] }

            val cloudFolderSegments = ComicMetadataParser.extractFolderPathSegments(
                folderPath = cloud.folderPath.ifBlank { cloud.folderName },
                fallbackSeries = cloud.seriesName.ifBlank {
                    ComicMetadataParser.extractCleanFolderName(cloud.title, cloud.folderName)
                }
            )
            val cloudFolderName = cloudFolderSegments.lastOrNull() ?: "Avulsos"
            val preservedFolderPath = cloudFolderSegments.joinToString(" / ")
            val resolvedCloudTitle = ComicMetadataParser.formatDisplayTitleForFolder(
                folderName = cloudFolderName,
                rawTitle = cloud.title.ifBlank { "Quadrinho Sem Título" }
            )

            if (matchedLocal == null) {
                val newItemLockedLocally = HiddenVaultGuard.isHiddenLocked(
                    context = context,
                    driveFileId = extractedDriveId,
                    remoteUrl = trimmedRemote,
                    cloudDocId = cloud.id
                )
                val entity = ComicEntity(
                    title = resolvedCloudTitle,
                    seriesName = cloudFolderName,
                    volumeNumber = cloud.volumeNumber,
                    author = cloud.author,
                    format = cloud.format.ifBlank { "CBZ" },
                    filePath = "",
                    coverPath = null,
                    fileSizeBytes = cloud.fileSizeBytes,
                    totalPages = cloud.totalPages,
                    currentPage = cloud.currentPage,
                    isFavorite = cloud.favorite,
                    isCompleted = cloud.completed,
                    readingMode = cloud.readingMode.ifBlank { ReadingMode.LTR.name },
                    sourceLabel = cloud.sourceLabel.ifBlank { "Nuvem Firebase" },
                    driveFileId = extractedDriveId,
                    bookmarkedPagesCsv = cloud.bookmarks,
                    addedAt = cloud.createdAt?.toDate()?.time ?: System.currentTimeMillis(),
                    lastReadAt = cloud.lastReadAtMs.takeIf { it > 0L },
                    isDownloaded = false,
                    remoteUrl = cloud.remoteUrl,
                    folderPath = preservedFolderPath,
                    thumbnailUrl = cloud.thumbnailUrl,
                    driveAccountEmail = cloud.driveAccountEmail,
                    isDriveAuthRequired = cloud.driveAuthRequired,
                    isCompressedBundle = cloud.compressedBundle,
                    isHidden = (cloud.hidden == true) || newItemLockedLocally
                )
                toInsert.add(entity)
                if (newItemLockedLocally && cloud.hidden != true) {
                    legacyLocalHiddenToPush.add(entity)
                }
                byDocId[cloud.id] = entity
                cloud.remoteUrl?.let { byRemoteUrl[it] = entity }
                extractedDriveId?.let { byDriveId[it] = entity }
            } else {
                if (matchedLocal.id > 0L) {
                    matchedLocalIds.add(matchedLocal.id)
                }
                val localLastRead = matchedLocal.lastReadAt ?: 0L
                val cloudNewerRead = cloud.lastReadAtMs > localLastRead
                val mergedCurrentPage = if (cloudNewerRead) cloud.currentPage else matchedLocal.currentPage
                val mergedCompleted = if (cloudNewerRead) cloud.completed else (matchedLocal.isCompleted || cloud.completed)
                val mergedLastRead = maxOf(localLastRead, cloud.lastReadAtMs).takeIf { it > 0L }
                val mergedTotalPages = maxOf(matchedLocal.totalPages, cloud.totalPages)
                val mergedBookmarks = (matchedLocal.bookmarkedPages + cloud.bookmarks.split(",").mapNotNull { it.trim().toIntOrNull() })
                    .sorted()
                    .joinToString(",")
                val mergedThumb = matchedLocal.thumbnailUrl?.takeIf { it.isNotBlank() } ?: cloud.thumbnailUrl
                val mergedRemote = matchedLocal.remoteUrl?.takeIf { it.isNotBlank() } ?: cloud.remoteUrl

                val localSegments = ComicMetadataParser.extractFolderPathSegments(
                    folderPath = matchedLocal.folderPath,
                    fallbackSeries = matchedLocal.seriesName
                )
                val mergedFolderPath = when {
                    matchedLocal.folderPath.isBlank() -> preservedFolderPath
                    cloudFolderSegments.size > localSegments.size -> preservedFolderPath
                    else -> localSegments.joinToString(" / ")
                }
                val mergedFolderName = ComicMetadataParser.extractContainingFolderName(
                    folderPath = mergedFolderPath,
                    fallbackSeries = matchedLocal.seriesName.ifBlank { cloudFolderName }
                )
                val mergedTitle = ComicMetadataParser.formatDisplayTitleForFolder(
                    folderName = mergedFolderName,
                    rawTitle = matchedLocal.title
                )
                // Crash-resilient lock/hide sync: never allow a stale cloud snapshot (`hidden = false/null`)
                // to resurface a locally locked comic onto the public shelf, even after restart/crash.
                val localOverride = recentHiddenOverrides[matchedLocal.id]
                    ?.takeIf { nowMs - it.second <= 45_000L }
                    ?.first
                val lockedLocally = HiddenVaultGuard.isHiddenLocked(
                    context = context,
                    id = matchedLocal.id,
                    driveFileId = matchedLocal.driveFileId ?: extractedDriveId,
                    remoteUrl = mergedRemote,
                    cloudDocId = cloud.id
                )
                val explicitlyUnhiddenRecently = HiddenVaultGuard.isExplicitlyUnhiddenRecently(
                    context = context,
                    id = matchedLocal.id,
                    driveFileId = matchedLocal.driveFileId ?: extractedDriveId,
                    remoteUrl = mergedRemote,
                    cloudDocId = cloud.id
                )
                val mergedHidden = localOverride ?: HiddenVaultGuard.resolveMergedHiddenState(
                    lockedLocally = lockedLocally,
                    explicitlyUnhiddenRecently = explicitlyUnhiddenRecently,
                    localIsHidden = matchedLocal.isHidden,
                    cloudHidden = cloud.hidden
                )

                val updated = matchedLocal.copy(
                    title = mergedTitle,
                    seriesName = mergedFolderName,
                    folderPath = mergedFolderPath,
                    volumeNumber = matchedLocal.volumeNumber ?: cloud.volumeNumber,
                    author = matchedLocal.author.ifBlank { cloud.author },
                    currentPage = mergedCurrentPage,
                    totalPages = mergedTotalPages,
                    isCompleted = mergedCompleted,
                    isFavorite = if (cloudNewerRead) cloud.favorite else (matchedLocal.isFavorite || cloud.favorite),
                    bookmarkedPagesCsv = mergedBookmarks,
                    readingMode = if (cloudNewerRead && cloud.readingMode.isNotBlank()) cloud.readingMode else matchedLocal.readingMode,
                    lastReadAt = mergedLastRead,
                    thumbnailUrl = mergedThumb,
                    remoteUrl = mergedRemote,
                    driveFileId = matchedLocal.driveFileId ?: extractedDriveId,
                    isHidden = mergedHidden
                )
                if (mergedHidden && cloud.hidden != true) {
                    legacyLocalHiddenToPush.add(updated)
                }
                val localHasNewerProgress = (localLastRead > cloud.lastReadAtMs && (matchedLocal.currentPage > 0 || matchedLocal.isCompleted)) ||
                    (localLastRead == 0L && cloud.lastReadAtMs == 0L && matchedLocal.currentPage > cloud.currentPage)
                if (localHasNewerProgress) {
                    localNewerProgressToPush.add(updated)
                }
                if (updated != matchedLocal) {
                    toUpdate.add(updated)
                }
            }
        }
        if (toInsert.isNotEmpty()) {
            for (chunk in toInsert.chunked(500)) {
                comicDao.insertComics(chunk)
            }
        }
        if (toUpdate.isNotEmpty()) {
            for (chunk in toUpdate.chunked(500)) {
                comicDao.updateComics(chunk)
            }
        }

        // Prune local items that were deleted from Firestore on another device
        // (ONLY on authoritative server-confirmed snapshots, after initial upload, with a 90s grace window for active imports).
        var deletedCount = 0
        if (pruneDeletedCloudItems && existingList.isNotEmpty()) {
            val nowMs = System.currentTimeMillis()
            val graceCutoffMs = nowMs - 90_000L
            val cloudDocIds = cloudComics.mapTo(HashSet(cloudComics.size)) { it.id }
            val toDelete = existingList.filter { local ->
                if (local.id <= 0L || local.id in matchedLocalIds) return@filter false
                if (local.addedAt > graceCutoffMs) return@filter false
                val isCloudBacked = local.isCloudOnly ||
                    !local.remoteUrl.isNullOrBlank() ||
                    !local.driveFileId.isNullOrBlank()
                if (!isCloudBacked) return@filter false
                val computedId = firestoreSyncRepository?.computeCloudDocId(local)
                computedId == null || computedId !in cloudDocIds
            }
            if (toDelete.isNotEmpty()) {
                for (chunk in toDelete.chunked(400)) {
                    comicDao.deleteComicsByIds(chunk.map { it.id })
                }
                toDelete.forEach { removed ->
                    if (removed.filePath.isNotBlank()) {
                        runCatching { File(removed.filePath).takeIf { it.exists() }?.delete() }
                    }
                    if (!removed.coverPath.isNullOrBlank()) {
                        runCatching { File(removed.coverPath).takeIf { it.exists() }?.delete() }
                    }
                }
                deletedCount = toDelete.size
            }
        }

        if (legacyLocalHiddenToPush.isNotEmpty() || localNewerProgressToPush.isNotEmpty()) {
            val hiddenToHeal = legacyLocalHiddenToPush.toList()
            val progressToHeal = localNewerProgressToPush.toList()
            cloudSyncScope.launch {
                if (hiddenToHeal.isNotEmpty()) {
                    runCatching {
                        firestoreSyncRepository?.syncComicsHiddenStateToCloud(hiddenToHeal, isHidden = true)
                    }
                }
                if (progressToHeal.isNotEmpty()) {
                    progressToHeal.forEach { progressComic ->
                        runCatching {
                            firestoreSyncRepository?.syncReadingStateToCloud(progressComic)
                        }
                    }
                }
            }
        }
        val totalChanged = toInsert.size + toUpdate.size + deletedCount
        if (totalChanged > 0) {
            notifyLocalCatalogChanged()
        }
        totalChanged
    }

    /**
     * Scans existing comics on disk + Room, normalizes their franchise/subfolder hierarchy,
     * and uploads only missing comics to Firebase Firestore (or all when `forceFullUpload = true`).
     * Batches Room writes and throttles progress callbacks to eliminate UI/database storms.
     */
    suspend fun scanAndSyncExistingComicsToCloud(
        forceFullUpload: Boolean = false,
        knownCloudDocIds: Set<String>? = null,
        onProgress: (synced: Int, total: Int) -> Unit = { _, _ -> }
    ): Int = withContext(Dispatchers.IO) {
        val syncRepo = firestoreSyncRepository ?: return@withContext 0
        val uid = syncRepo.currentUserId() ?: return@withContext 0

        // 1. Discover any comic files already present in the local comics folder that aren't indexed yet
        val existingList = comicDao.getAllComicsSafelyPaged()
        val existingPaths = existingList
            .map { it.filePath.trim() }
            .filter { it.isNotBlank() }
            .toMutableSet()

        val diskFiles = archiveEngine.comicsDir
            .walkTopDown()
            .maxDepth(4)
            .filter { file ->
                file.isFile &&
                    !file.name.endsWith(".tmp", ignoreCase = true) &&
                    ComicMetadataParser.extractFormatFromNameOrMime(file.name) != null &&
                    !ComicMetadataParser.isCompressedBundleName(file.name) &&
                    file.absolutePath !in existingPaths
            }
            .toList()

        val newlyIndexed = mutableListOf<ComicEntity>()
        for (file in diskFiles) {
            runCatching {
                val detected = archiveEngine.detectArchiveFormat(file)
                val formatLabel = formatLabelForDetected(detected) ?: return@runCatching
                val parsed = ComicMetadataParser.parseFilename(file.name)
                val parentDirName = file.parentFile
                    ?.takeIf { it != archiveEngine.comicsDir }
                    ?.name
                    .orEmpty()
                val grandParentDirName = file.parentFile?.parentFile
                    ?.takeIf { it != archiveEngine.comicsDir }
                    ?.name
                    .orEmpty()
                val isVisitedSiteFile = grandParentDirName.equals(SITE_DOWNLOADS_ROOT_FOLDER, ignoreCase = true) ||
                    parentDirName.equals(SITE_DOWNLOADS_ROOT_FOLDER, ignoreCase = true)
                val cleanFolder = when {
                    isVisitedSiteFile -> parentDirName.ifBlank { SITE_DOWNLOADS_ROOT_FOLDER }
                    parentDirName.isNotBlank() -> parentDirName
                    else -> ComicMetadataParser.extractCleanFolderName(parsed.title, parsed.seriesName)
                }
                val savedFolderPath = if (isVisitedSiteFile) {
                    "$SITE_DOWNLOADS_ROOT_FOLDER / $cleanFolder"
                } else {
                    cleanFolder
                }
                val displayTitle = ComicMetadataParser.formatDisplayTitleForFolder(cleanFolder, parsed.title)
                val (coverPath, totalPages) = archiveEngine.extractCoverImage(file)
                newlyIndexed.add(
                    ComicEntity(
                        title = displayTitle,
                        seriesName = cleanFolder,
                        volumeNumber = parsed.volumeNumber,
                        format = formatLabel,
                        filePath = file.absolutePath,
                        coverPath = coverPath,
                        fileSizeBytes = file.length(),
                        totalPages = totalPages,
                        currentPage = 0,
                        sourceLabel = if (isVisitedSiteFile) "Site: $cleanFolder" else "Dispositivo",
                        addedAt = file.lastModified().takeIf { it > 0L } ?: System.currentTimeMillis(),
                        isDownloaded = true,
                        folderPath = savedFolderPath
                    )
                )
                existingPaths.add(file.absolutePath)
            }
        }
        if (newlyIndexed.isNotEmpty()) {
            comicDao.insertComics(newlyIndexed)
        }

        // 2. Compare local comics against already-known cloud doc IDs and upload ONLY missing ones
        val allLocal = if (newlyIndexed.isNotEmpty()) comicDao.getAllComicsSafelyPaged() else existingList
        if (allLocal.isEmpty()) {
            onProgress(0, 0)
            return@withContext 0
        }

        val existingCloudIds = if (forceFullUpload) {
            emptySet()
        } else if (knownCloudDocIds != null) {
            knownCloudDocIds
        } else {
            val fetched = syncRepo.fetchExistingCloudDocIds(uid)
            if (fetched.isFailure) {
                // Never re-upload the whole library when Firestore is offline or unreachable
                return@withContext 0
            }
            fetched.getOrThrow()
        }

        val dirtyLocalUpdates = mutableListOf<ComicEntity>()
        val comicsToUpload = mutableListOf<ComicEntity>()

        for (comic in allLocal) {
            val parsed = ComicMetadataParser.parseFilename(comic.title)
            val containingFolder = ComicMetadataParser.extractContainingFolderName(
                folderPath = comic.folderPath,
                fallbackSeries = comic.seriesName.ifBlank {
                    ComicMetadataParser.extractCleanFolderName(comic.title, comic.seriesName)
                }
            )
            val preservedFolderPath = comic.folderPath.trim().ifBlank { containingFolder }
            val resolvedTitle = ComicMetadataParser.formatDisplayTitleForFolder(containingFolder, comic.title)
            val resolvedVolume = comic.volumeNumber ?: parsed.volumeNumber

            var refreshedCoverPath = comic.coverPath
            var refreshedPages = comic.totalPages
            if (forceFullUpload && !comic.isCloudOnly && comic.filePath.isNotBlank()) {
                val localFile = File(comic.filePath)
                val coverMissing = refreshedCoverPath.isNullOrBlank() || !File(refreshedCoverPath).exists()
                if (localFile.exists() && (coverMissing || refreshedPages <= 0)) {
                    runCatching { archiveEngine.extractCoverImage(localFile) }
                        .onSuccess { (newCover, pages) ->
                            if (!newCover.isNullOrBlank()) refreshedCoverPath = newCover
                            if (pages > 0) refreshedPages = pages
                        }
                }
            }

            val updatedComic = comic.copy(
                title = resolvedTitle,
                seriesName = containingFolder,
                folderPath = preservedFolderPath,
                volumeNumber = resolvedVolume,
                coverPath = refreshedCoverPath,
                totalPages = refreshedPages
            )
            if (updatedComic != comic) {
                dirtyLocalUpdates.add(updatedComic)
            }

            val docId = syncRepo.computeCloudDocId(updatedComic)
            if (forceFullUpload || docId !in existingCloudIds) {
                comicsToUpload.add(updatedComic)
            }
        }

        if (dirtyLocalUpdates.isNotEmpty()) {
            for (chunk in dirtyLocalUpdates.chunked(500)) {
                comicDao.updateComics(chunk)
            }
        }

        val totalToUpload = comicsToUpload.size
        if (totalToUpload == 0) {
            onProgress(0, 0)
            return@withContext 0
        }

        if (!forceFullUpload) {
            return@withContext syncRepo.uploadMissingComicsBatch(
                comics = comicsToUpload,
                knownExistingDocIds = existingCloudIds,
                onProgress = onProgress
            )
        }

        var syncedCount = 0
        var lastProgressEmitMs = 0L
        comicsToUpload.forEachIndexed { index, comic ->
            if (syncRepo.syncComicToCloud(comic, preferDirectCreate = false).isSuccess) {
                syncedCount++
            }
            val now = System.currentTimeMillis()
            if (now - lastProgressEmitMs >= 450L || index == totalToUpload - 1) {
                lastProgressEmitMs = now
                onProgress(index + 1, totalToUpload)
            }
        }
        syncedCount
    }

    suspend fun syncAllLocalComicsToCloud() {
        scanAndSyncExistingComicsToCloud(forceFullUpload = true)
    }

    private val attemptedAutoCoverComicIds = java.util.Collections.synchronizedSet(mutableSetOf<Long>())
    private val seriesCatalogCoverCache = java.util.concurrent.ConcurrentHashMap<String, String>()
    private val isEnrichingCovers = java.util.concurrent.atomic.AtomicBoolean(false)

    private val _coverEnrichmentProgress = MutableStateFlow<CoverEnrichmentProgress?>(null)
    val coverEnrichmentProgress: StateFlow<CoverEnrichmentProgress?> = _coverEnrichmentProgress.asStateFlow()

    @Volatile
    private var coverSessionTotalCount: Int = 0

    @Volatile
    private var coverSessionDoneCount: Int = 0

    fun finishCoverEnrichmentSweep() {
        coverSessionTotalCount = 0
        coverSessionDoneCount = 0
        _coverEnrichmentProgress.value = null
    }

    private fun hasValidLocalCoverFile(coverPath: String?): Boolean {
        if (coverPath.isNullOrBlank()) return false
        val file = File(coverPath)
        return file.exists() && file.length() > 128L
    }

    private fun isBrokenDriveArchiveThumbnail(url: String, format: String): Boolean {
        return url.contains("drive.google.com/thumbnail", ignoreCase = true) &&
            format.lowercase() in setOf("cbz", "cbr", "zip", "rar", "mobi", "epub")
    }

    private suspend fun resolveRemoteArchiveUrlAndAuth(comic: ComicEntity): Pair<String, String?>? {
        val rawUrl = comic.remoteUrl?.takeIf { NetworkModule.isSafeHttpsUrl(it) }
            ?: comic.driveFileId?.let { id ->
                if (comic.isDriveAuthRequired) {
                    "https://www.googleapis.com/drive/v3/files/$id?alt=media&supportsAllDrives=true"
                } else {
                    "https://drive.usercontent.google.com/download?id=$id&export=download&confirm=t"
                }
            }
            ?: return null

        val url = if (rawUrl.contains("googleapis.com/drive/v3/files/", ignoreCase = true) &&
            !rawUrl.contains("supportsAllDrives=", ignoreCase = true)
        ) {
            val sep = if (rawUrl.contains('?')) '&' else '?'
            "${rawUrl}${sep}supportsAllDrives=true"
        } else {
            rawUrl
        }

        val needsDriveToken = comic.isDriveAuthRequired || url.contains("googleapis.com", ignoreCase = true)
        val token = if (needsDriveToken) {
            ensureFreshDriveToken(comic.driveAccountEmail, forceRefresh = false)
        } else {
            getDriveTokenForAccount(comic.driveAccountEmail)
        }

        val authHeader = when {
            token.isNotBlank() && (comic.isDriveAuthRequired || url.contains("googleapis.com", ignoreCase = true)) ->
                "Bearer $token"
            comic.isDriveAuthRequired && !comic.driveFileId.isNullOrBlank() ->
                null // OnlineCbzStreamer will fall back cleanly to public Drive URL
            comic.isDriveAuthRequired -> return null
            else -> null
        }
        return url to authHeader
    }

    private fun saveBitmapAsLocalCover(bitmap: Bitmap): String? {
        return try {
            val coverFile = File(archiveEngine.coversDir, "cover_ext_${UUID.randomUUID()}.jpg")
            FileOutputStream(coverFile).use { out ->
                bitmap.compress(Bitmap.CompressFormat.JPEG, 86, out)
            }
            if (coverFile.exists() && coverFile.length() > 128L) {
                coverFile.absolutePath
            } else {
                coverFile.delete()
                null
            }
        } catch (_: Throwable) {
            null
        } finally {
            if (!bitmap.isRecycled) bitmap.recycle()
        }
    }

    /**
     * Quietly extracts missing cover images ONLY for locally downloaded offline comics in a single
     * batched Room write, with zero progress-banner churn and zero network requests for cloud items.
     */
    suspend fun extractMissingOfflineCoversQuietly(maxPerPass: Int = 12): Int = withContext(Dispatchers.IO) {
        if (_activeTransfers.value.isNotEmpty()) return@withContext 0
        if (!isEnrichingCovers.compareAndSet(false, true)) return@withContext 0
        try {
            val candidates = comicDao.getAllComicsSafelyPaged().filter { comic ->
                !comic.isHidden &&
                    !comic.isCloudOnly &&
                    comic.filePath.isNotBlank() &&
                    !hasValidLocalCoverFile(comic.coverPath) &&
                    comic.id !in attemptedAutoCoverComicIds
            }.take(maxPerPass)
            if (candidates.isEmpty()) return@withContext 0

            val updates = mutableListOf<ComicEntity>()
            for (comic in candidates) {
                attemptedAutoCoverComicIds.add(comic.id)
                val localFile = File(comic.filePath)
                if (!localFile.exists()) continue
                val extracted = runCatching { archiveEngine.extractCoverImage(localFile) }.getOrNull()
                val newPath = extracted?.first
                if (!newPath.isNullOrBlank()) {
                    val pages = extracted.second.takeIf { it > 0 } ?: comic.totalPages
                    updates.add(comic.copy(coverPath = newPath, totalPages = pages))
                }
                yield()
            }
            if (updates.isNotEmpty()) {
                comicDao.updateComics(updates)
            }
            updates.size
        } finally {
            isEnrichingCovers.set(false)
        }
    }

    private fun downloadValidCoverFileOnly(imageUrl: String): String? {
        if (!NetworkModule.isSafeHttpsUrl(imageUrl)) return null
        return runCatching {
            val request = Request.Builder()
                .url(imageUrl)
                .header("User-Agent", "QuadriBox/1.2 (Android Comic Reader)")
                .header("Accept", "image/*,*/*;q=0.8")
                .build()
            NetworkModule.okHttpClient.newCall(request).execute().use { response ->
                if (!response.isSuccessful) return@use null
                val body = response.body ?: return@use null
                val coverFile = File(archiveEngine.coversDir, "cover_net_${UUID.randomUUID()}.jpg")
                body.byteStream().use { input ->
                    FileOutputStream(coverFile).use { output ->
                        input.copyTo(output)
                    }
                }
                val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
                BitmapFactory.decodeFile(coverFile.absolutePath, bounds)
                if (bounds.outWidth < 40 || bounds.outHeight < 40) {
                    coverFile.delete()
                    null
                } else {
                    coverFile.absolutePath
                }
            }
        }.getOrNull()
    }

    /**
     * Quickly resolves missing covers in parallel batches (offline archives first, then cloud
     * CBZ/ZIP Range extracts, thumbnails, and catalog lookups) and commits a single Room batch write.
     */
    suspend fun enrichMissingCoversAutomatically(
        discoveryRepository: DiscoveryRepository,
        maxSeriesPerPass: Int = 12
    ): Int = withContext(Dispatchers.IO) {
        // Yield 100% of bandwidth & disk I/O to active downloads (especially critical in Economy Mode)
        if (_activeTransfers.value.isNotEmpty()) return@withContext 0
        if (!isEnrichingCovers.compareAndSet(false, true)) return@withContext 0
        try {
            val allComics = comicDao.getAllComicsSafelyPaged().filter { !it.isHidden }
            if (allComics.isEmpty()) {
                finishCoverEnrichmentSweep()
                return@withContext 0
            }

            val pendingTotalNow = allComics.count { comic ->
                !hasValidLocalCoverFile(comic.coverPath) && comic.id !in attemptedAutoCoverComicIds
            }
            if (pendingTotalNow == 0) {
                finishCoverEnrichmentSweep()
                return@withContext 0
            }
            if (coverSessionTotalCount == 0 || coverSessionDoneCount >= coverSessionTotalCount) {
                coverSessionTotalCount = pendingTotalNow
                coverSessionDoneCount = 0
            } else {
                val estimatedTotal = coverSessionDoneCount + pendingTotalNow
                if (estimatedTotal > coverSessionTotalCount) {
                    coverSessionTotalCount = estimatedTotal
                }
            }

            val assignments = ComicMetadataParser.resolveCollectionFolderAssignments(
                allComics.map { it.id to it.title }
            )

            // Step 1: Extract pages 1..5 from offline archives in light batches
            val workingMap = allComics.associateBy { it.id }.toMutableMap()
            val localExtractedUpdates = mutableListOf<ComicEntity>()
            val offlineBatchLimit = 8
            var offlineProcessed = 0
            for (comic in allComics) {
                if (offlineProcessed >= offlineBatchLimit) break
                if (!hasValidLocalCoverFile(comic.coverPath) &&
                    !comic.isCloudOnly &&
                    comic.filePath.isNotBlank() &&
                    comic.id !in attemptedAutoCoverComicIds
                ) {
                    val localFile = File(comic.filePath)
                    if (localFile.exists()) {
                        attemptedAutoCoverComicIds.add(comic.id)
                        offlineProcessed++
                        coverSessionDoneCount++
                        _coverEnrichmentProgress.value = CoverEnrichmentProgress(
                            processedCount = coverSessionDoneCount,
                            totalPendingCount = maxOf(coverSessionTotalCount, coverSessionDoneCount),
                            currentTitle = comic.title
                        )
                        val extracted = runCatching { archiveEngine.extractCoverImage(localFile) }.getOrNull()
                        val newPath = extracted?.first
                        if (!newPath.isNullOrBlank()) {
                            val pages = extracted.second.takeIf { it > 0 } ?: comic.totalPages
                            val updated = comic.copy(coverPath = newPath, totalPages = pages)
                            localExtractedUpdates.add(updated)
                            workingMap[comic.id] = updated
                        }
                        yield()
                    }
                }
            }
            if (localExtractedUpdates.isNotEmpty()) {
                comicDao.updateComics(localExtractedUpdates)
            }

            fun resolveFolderName(comic: ComicEntity): String =
                assignments[comic.id]?.folderName?.takeIf { it.isNotBlank() }
                    ?: ComicMetadataParser.extractCleanFolderName(comic.title, comic.seriesName)

            fun resolveIssueNum(comic: ComicEntity): Int =
                assignments[comic.id]?.volumeNumber?.takeIf { it >= 0 }
                    ?: ComicMetadataParser.extractSortableIssueNumber(comic.title, comic.volumeNumber)

            // Step 2: Group ALL comics by clean folder sorted 0/1..N so Volume 1 gets priority
            val workingComics = workingMap.values.toList()
            val folders = workingComics
                .groupBy { resolveFolderName(it).lowercase() }
                .values
                .map { group ->
                    val displayName = group.map { resolveFolderName(it) }
                        .firstOrNull { name -> name.any { it.isUpperCase() } }
                        ?: resolveFolderName(group.first())
                    val ordered = group.sortedWith { a, b ->
                        val cmp = resolveIssueNum(a).compareTo(resolveIssueNum(b))
                        if (cmp != 0) cmp else ComicMetadataParser.naturalCompare(a.title, b.title)
                    }
                    displayName to ordered
                }

            // Build prioritized queue of coverless cloud comics (Volume 1 of each folder first, then remaining volumes)
            val prioritizedCloudCandidates = mutableListOf<Pair<String, ComicEntity>>()
            for ((displayName, orderedGroup) in folders) {
                val firstMissing = orderedGroup.firstOrNull {
                    it.isCloudOnly && !hasValidLocalCoverFile(it.coverPath) && it.id !in attemptedAutoCoverComicIds
                }
                if (firstMissing != null) {
                    prioritizedCloudCandidates.add(displayName to firstMissing)
                }
            }
            val alreadyQueuedIds = prioritizedCloudCandidates.map { it.second.id }.toMutableSet()
            for ((displayName, orderedGroup) in folders) {
                for (comic in orderedGroup) {
                    if (comic.isCloudOnly &&
                        !hasValidLocalCoverFile(comic.coverPath) &&
                        comic.id !in attemptedAutoCoverComicIds &&
                        alreadyQueuedIds.add(comic.id)
                    ) {
                        prioritizedCloudCandidates.add(displayName to comic)
                    }
                }
            }

            val batchCandidates = mutableListOf<Pair<String, ComicEntity>>()
            for (pair in prioritizedCloudCandidates) {
                if (batchCandidates.size >= maxSeriesPerPass) break
                if (attemptedAutoCoverComicIds.add(pair.second.id)) {
                    batchCandidates.add(pair)
                }
            }

            // Refresh Drive OAuth once upfront if any candidate requires authenticated Drive access
            if (batchCandidates.any { it.second.isDriveAuthRequired }) {
                ensureFreshDriveToken(
                    accountEmail = batchCandidates.firstOrNull { it.second.isDriveAuthRequired }?.second?.driveAccountEmail,
                    forceRefresh = false
                )
            }

            // Step 3: Concurrently resolve cloud covers (Semaphore 4) & batch-write once to Room
            val cloudExtractedUpdates = Collections.synchronizedList(mutableListOf<ComicEntity>())
            val doneCounter = java.util.concurrent.atomic.AtomicInteger(coverSessionDoneCount)
            val semaphore = Semaphore(4)

            if (batchCandidates.isNotEmpty()) {
                coroutineScope {
                    batchCandidates.map { (displayName, comic) ->
                        async {
                            semaphore.withPermit {
                                val doneNow = doneCounter.incrementAndGet()
                                coverSessionDoneCount = doneNow
                                _coverEnrichmentProgress.value = CoverEnrichmentProgress(
                                    processedCount = doneNow,
                                    totalPendingCount = maxOf(coverSessionTotalCount, doneNow),
                                    currentTitle = comic.title
                                )

                                var appliedLocalPath: String? = null
                                var appliedRemoteUrl: String? = comic.thumbnailUrl

                                val fmtUpper = comic.format.uppercase()
                                if ((fmtUpper == "CBZ" || fmtUpper == "ZIP") && !comic.isCompressedBundle) {
                                    val urlAndAuth = resolveRemoteArchiveUrlAndAuth(comic)
                                    if (urlAndAuth != null) {
                                        val bmp = runCatching {
                                            remoteStreamer.extractRemoteCoverBitmap(
                                                archiveUrl = urlAndAuth.first,
                                                authHeader = urlAndAuth.second,
                                                maxPagesToTry = 5,
                                                refreshAuthHeader = {
                                                    ensureFreshDriveToken(comic.driveAccountEmail, forceRefresh = true)
                                                        .takeIf { it.isNotBlank() }
                                                        ?.let { "Bearer $it" }
                                                }
                                            )
                                        }.getOrNull()
                                        if (bmp != null) {
                                            val savedPath = saveBitmapAsLocalCover(bmp)
                                            if (!savedPath.isNullOrBlank()) {
                                                appliedLocalPath = savedPath
                                            }
                                        }
                                    }
                                }

                                if (appliedLocalPath.isNullOrBlank()) {
                                    val existingThumb = comic.thumbnailUrl?.trim().takeIf { !it.isNullOrBlank() }
                                        ?: if (fmtUpper == "PDF" && !comic.driveFileId.isNullOrBlank()) {
                                            "https://drive.google.com/thumbnail?id=${comic.driveFileId}&sz=w600"
                                        } else {
                                            ""
                                        }
                                    if (existingThumb.startsWith("https://", ignoreCase = true) &&
                                        !isBrokenDriveArchiveThumbnail(existingThumb, comic.format)
                                    ) {
                                        val localPath = downloadValidCoverFileOnly(existingThumb)
                                        if (!localPath.isNullOrBlank()) {
                                            appliedLocalPath = localPath
                                            appliedRemoteUrl = existingThumb
                                        }
                                    }
                                }

                                if (appliedLocalPath.isNullOrBlank() &&
                                    displayName.isNotBlank() &&
                                    !displayName.equals("Avulsos", ignoreCase = true)
                                ) {
                                    val seriesKey = displayName.lowercase()
                                    val cachedUrl = seriesCatalogCoverCache[seriesKey]
                                    val candidateUrls = if (!cachedUrl.isNullOrBlank()) {
                                        listOf(cachedUrl)
                                    } else {
                                        runCatching {
                                            discoveryRepository.findCoversForComic(
                                                title = "$displayName #1",
                                                seriesName = displayName
                                            )
                                        }.getOrDefault(emptyList()).take(3).map { it.imageUrl }
                                    }
                                    for (url in candidateUrls) {
                                        val localPath = downloadValidCoverFileOnly(url)
                                        if (!localPath.isNullOrBlank()) {
                                            seriesCatalogCoverCache.putIfAbsent(seriesKey, url)
                                            appliedLocalPath = localPath
                                            appliedRemoteUrl = url
                                            break
                                        }
                                    }
                                }

                                if (!appliedLocalPath.isNullOrBlank()) {
                                    val updated = comic.copy(
                                        coverPath = appliedLocalPath,
                                        thumbnailUrl = appliedRemoteUrl ?: comic.thumbnailUrl
                                    )
                                    cloudExtractedUpdates.add(updated)
                                }
                            }
                        }
                    }.awaitAll()
                }
            }

            if (cloudExtractedUpdates.isNotEmpty()) {
                for (updated in cloudExtractedUpdates) {
                    workingMap[updated.id] = updated
                }
                comicDao.updateComics(cloudExtractedUpdates)
            }

            val cloudProcessed = batchCandidates.size

            // Step 4: Share Volume 1's (or earliest covered issue's) cover as fallback for siblings
            // whose own pages 1..5 are unavailable (e.g. cloud CBR/RAR bundles or already attempted)
            val updatedComics = workingMap.values.toList()
            val refreshedFolders = updatedComics
                .groupBy { resolveFolderName(it).lowercase() }
                .values
                .map { group ->
                    group.sortedWith { a, b ->
                        val cmp = resolveIssueNum(a).compareTo(resolveIssueNum(b))
                        if (cmp != 0) cmp else ComicMetadataParser.naturalCompare(a.title, b.title)
                    }
                }

            val siblingBatchUpdates = mutableListOf<ComicEntity>()
            for (orderedGroup in refreshedFolders) {
                val donor = orderedGroup.firstOrNull { hasValidLocalCoverFile(it.coverPath) } ?: continue
                for (member in orderedGroup) {
                    if (member.id == donor.id || hasValidLocalCoverFile(member.coverPath)) continue
                    val cannotExtractOwnPages = member.id in attemptedAutoCoverComicIds ||
                        member.isCompressedBundle ||
                        member.format.equals("CBR", ignoreCase = true) ||
                        member.format.equals("RAR", ignoreCase = true)
                    if (cannotExtractOwnPages) {
                        siblingBatchUpdates.add(
                            member.copy(
                                coverPath = donor.coverPath,
                                thumbnailUrl = member.thumbnailUrl?.takeIf {
                                    it.startsWith("https://", ignoreCase = true) &&
                                        !isBrokenDriveArchiveThumbnail(it, member.format)
                                } ?: donor.thumbnailUrl
                            )
                        )
                    }
                }
            }
            if (siblingBatchUpdates.isNotEmpty()) {
                comicDao.updateComics(siblingBatchUpdates)
            }

            val totalProcessed = offlineProcessed + cloudProcessed
            if (totalProcessed == 0) {
                finishCoverEnrichmentSweep()
            }
            totalProcessed
        } finally {
            isEnrichingCovers.set(false)
        }
    }

    private val _activeTransfers = MutableStateFlow<Map<String, ActiveTransfer>>(emptyMap())
    val activeTransfers: StateFlow<Map<String, ActiveTransfer>> = _activeTransfers.asStateFlow()

    // Session-scoped OAuth2 Bearer tokens per Google account (never logged or written to disk)
    private val _driveAccessToken = MutableStateFlow("")
    val driveAccessToken: StateFlow<String> = _driveAccessToken.asStateFlow()

    private val _activeDriveAccountEmail = MutableStateFlow<String?>(null)
    val activeDriveAccountEmail: StateFlow<String?> = _activeDriveAccountEmail.asStateFlow()

    private val accountTokens = mutableMapOf<String, String>()

    fun setDriveAccessToken(token: String) {
        val clean = token.trim().removePrefix("Bearer ").trim()
        _driveAccessToken.value = clean
        _activeDriveAccountEmail.value?.let { email ->
            if (clean.isNotBlank()) accountTokens[email.lowercase()] = clean
        }
    }

    fun setDriveAccountToken(email: String?, token: String) {
        val clean = token.trim().removePrefix("Bearer ").trim()
        _driveAccessToken.value = clean
        val cleanEmail = email?.trim()?.takeIf { it.isNotBlank() }
        if (cleanEmail != null) {
            _activeDriveAccountEmail.value = cleanEmail
            if (clean.isNotBlank()) {
                accountTokens[cleanEmail.lowercase()] = clean
            }
        }
    }

    fun getDriveTokenForAccount(accountEmail: String?): String {
        val key = accountEmail?.trim()?.lowercase()
        if (!key.isNullOrBlank()) {
            accountTokens[key]?.takeIf { it.isNotBlank() }?.let { return it }
        }
        return _driveAccessToken.value.trim()
    }

    /**
     * Returns an active Google Drive OAuth2 access token, transparently obtaining or refreshing it
     * silently via Google Play Services AuthorizationClient when missing or expired (e.g. on a second
     * device logged into the same account or after the 1-hour OAuth token lifetime expires).
     */
    suspend fun ensureFreshDriveToken(
        accountEmail: String? = null,
        forceRefresh: Boolean = false
    ): String = withContext(Dispatchers.IO) {
        if (!forceRefresh) {
            val cached = getDriveTokenForAccount(accountEmail)
            if (cached.isNotBlank()) return@withContext cached
        }
        val silentToken = GoogleDriveAuthManager.tryGetDriveTokenSilently(context)?.trim().orEmpty()
        if (silentToken.isNotBlank()) {
            val resolvedEmail = accountEmail?.takeIf { it.isNotBlank() }
                ?: _activeDriveAccountEmail.value?.takeIf { it.isNotBlank() }
                ?: resolveDriveAccountEmail(silentToken).getOrNull()
            setDriveAccountToken(resolvedEmail, silentToken)
            return@withContext silentToken
        }
        if (forceRefresh) "" else getDriveTokenForAccount(accountEmail)
    }

    suspend fun resolveDriveAccountEmail(accessToken: String): Result<String> = withContext(Dispatchers.IO) {
        val clean = accessToken.trim().removePrefix("Bearer ").trim()
        if (clean.isBlank()) {
            return@withContext Result.failure(IllegalArgumentException("Token OAuth2 vazio."))
        }
        runCatching {
            val about = NetworkModule.googleDriveApi.getAboutUser(authorization = "Bearer $clean")
            about.user?.emailAddress?.trim()?.takeIf { it.contains("@") }
                ?: about.user?.displayName?.trim()?.takeIf { it.isNotBlank() }
                ?: "Conta Google Drive"
        }
    }

    fun removeDriveAccountToken(email: String) {
        accountTokens.remove(email.trim().lowercase())
        if (_activeDriveAccountEmail.value.equals(email.trim(), ignoreCase = true)) {
            val nextEntry = accountTokens.entries.firstOrNull()
            _activeDriveAccountEmail.value = nextEntry?.key
            _driveAccessToken.value = nextEntry?.value.orEmpty()
        }
    }

    suspend fun browseDriveFolder(
        parentFolderId: String,
        searchTerm: String = "",
        accountEmail: String? = null
    ): Result<DriveBrowseResult> {
        val token = ensureFreshDriveToken(accountEmail, forceRefresh = false)
        val first = driveScanner.browseDriveFolder(token, parentFolderId, searchTerm)
        if (first.isSuccess) return first
        val refreshed = ensureFreshDriveToken(accountEmail, forceRefresh = true)
        if (refreshed.isNotBlank() && refreshed != token) {
            return driveScanner.browseDriveFolder(refreshed, parentFolderId, searchTerm)
        }
        return first
    }

    suspend fun catalogDriveApiFolderRecursiveOnline(
        folderId: String,
        folderName: String,
        accountEmail: String?,
        onProgress: (statusText: String, progress: Float) -> Unit = { _, _ -> }
    ): Result<BatchImportResult> {
        val token = ensureFreshDriveToken(accountEmail, forceRefresh = false)
        return driveScanner.catalogDriveApiFolderRecursiveOnline(
            accessToken = token,
            folderId = folderId,
            folderName = folderName,
            accountEmail = accountEmail ?: _activeDriveAccountEmail.value,
            onProgress = onProgress,
            refreshTokenProvider = { ensureFreshDriveToken(accountEmail, forceRefresh = true) }
        )
    }

    /**
     * Online-only cataloging for a shared Google Drive folder link OR single file/archive link.
     * - For Drive folders: scans ALL nested subfolders & formats (.CBR, .CBZ, .PDF, .MOBI, .EPUB, .ZIP, .RAR)
     *   and registers EVERY title in the app with 0 MB downloaded!
     * - Uses authenticated Drive API v3 automatically when a Google account is connected (works on private folders!),
     *   falling back to enhanced public Drive HTML/metadata parsing for anonymous public links.
     */
    suspend fun catalogFromDriveLinkOrFolderOnline(
        rawLink: String,
        onProgress: (statusText: String, progress: Float) -> Unit = { _, _ -> }
    ): Result<String> = withContext(Dispatchers.IO) {
        val rawInput = rawLink.trim()
        if (rawInput.isBlank()) {
            return@withContext Result.failure(
                ComicArchiveException("Link inválido. Cole um link de pasta ou arquivo do Google Drive, ou um link HTTPS direto.")
            )
        }

        // Resolve redirects for shortened links (bit.ly, goo.gl, drive.app.goo.gl, etc.) when a single non-Drive URL is pasted
        val extractedInitial = DriveLinkAndHtmlParser.extractLinksFromText(rawInput)
        val firstRawUrl = DriveLinkAndHtmlParser.extractAllUrls(rawInput).firstOrNull()
        val effectiveInput = if (
            extractedInitial.driveFolders.isEmpty() &&
            extractedInitial.driveFiles.isEmpty() &&
            extractedInitial.driveOpenIds.isEmpty() &&
            extractedInitial.googleDocIds.isEmpty() &&
            extractedInitial.googleSheetIds.isEmpty() &&
            firstRawUrl != null &&
            NetworkModule.isSafeHttpsUrl(firstRawUrl)
        ) {
            resolveRedirectUrlIfNeeded(firstRawUrl) ?: rawInput
        } else {
            rawInput
        }

        val bundle = DriveLinkAndHtmlParser.extractLinksFromText(effectiveInput)

        // 1. One or more Google Drive folder links (including /drive/folders/, /drive/u/0/folders/, /folderview?id=, /embeddedfolderview?id=)
        if (bundle.driveFolders.isNotEmpty()) {
            val primaryFolder = bundle.driveFolders.first()
            val extraFolders = bundle.driveFolders.drop(1)
            val token = ensureFreshDriveToken(accountEmail = null, forceRefresh = false)
            val email = _activeDriveAccountEmail.value

            val batchRes = if (token.isNotBlank()) {
                val apiAttempt = driveScanner.catalogDriveApiFolderRecursiveOnline(
                    accessToken = token,
                    folderId = primaryFolder.id,
                    folderName = "Pasta do Drive",
                    accountEmail = email,
                    onProgress = onProgress,
                    resourceKey = primaryFolder.resourceKey,
                    seedFolderRefs = extraFolders + bundle.driveOpenIds,
                    seedFileRefs = bundle.driveFiles,
                    seedDirectUrls = bundle.directComicUrls,
                    refreshTokenProvider = { ensureFreshDriveToken(email, forceRefresh = true) }
                )
                if (apiAttempt.isSuccess) {
                    apiAttempt
                } else {
                    driveScanner.catalogPublicDriveFolderLinkRecursiveOnline(
                        rootFolderId = primaryFolder.id,
                        onProgress = onProgress,
                        rootResourceKey = primaryFolder.resourceKey,
                        seedFolderRefs = extraFolders + bundle.driveOpenIds,
                        seedFileRefs = bundle.driveFiles,
                        seedDirectUrls = bundle.directComicUrls
                    )
                }
            } else {
                driveScanner.catalogPublicDriveFolderLinkRecursiveOnline(
                    rootFolderId = primaryFolder.id,
                    onProgress = onProgress,
                    rootResourceKey = primaryFolder.resourceKey,
                    seedFolderRefs = extraFolders + bundle.driveOpenIds,
                    seedFileRefs = bundle.driveFiles,
                    seedDirectUrls = bundle.directComicUrls
                )
            }
            return@withContext batchRes.map { batch ->
                val fText = if (batch.foldersScanned > 1) "${batch.foldersScanned} pastas/subpastas" else "1 pasta"
                if (batch.importedCount > 0) {
                    "${batch.importedCount} título(s) catalogados online ($fText) sem ocupar memória! Toque em qualquer HQ para abrir."
                } else {
                    "Todos os ${batch.skippedCount} títulos encontrados já estavam na sua estante ($fText)."
                }
            }
        }

        // 2. Google Docs / Sheets link containing lists of Drive folders or comic links
        if (bundle.googleDocIds.isNotEmpty() || bundle.googleSheetIds.isNotEmpty()) {
            onProgress("Extraindo links do documento/planilha do Google…", -1f)
            val collectedText = buildString {
                bundle.googleDocIds.forEach { docId ->
                    appendLine(driveScanner.fetchDriveLinkDocumentText(docId, DriveParsedItemKind.LINK_DOC))
                }
                bundle.googleSheetIds.forEach { sheetId ->
                    appendLine(driveScanner.fetchDriveLinkDocumentText(sheetId, DriveParsedItemKind.LINK_SHEET))
                }
            }
            val nestedLinks = DriveLinkAndHtmlParser.extractLinksFromText(collectedText)
            if (!nestedLinks.isEmpty) {
                val batchRes = driveScanner.catalogPublicDriveFolderLinkRecursiveOnline(
                    rootFolderId = "",
                    onProgress = onProgress,
                    seedFolderRefs = nestedLinks.driveFolders + nestedLinks.driveOpenIds,
                    seedFileRefs = nestedLinks.driveFiles,
                    seedDirectUrls = nestedLinks.directComicUrls
                )
                return@withContext batchRes.map { batch ->
                    val fText = if (batch.foldersScanned > 1) "${batch.foldersScanned} pastas/subpastas" else "lista de links"
                    if (batch.importedCount > 0) {
                        "${batch.importedCount} título(s) catalogados online ($fText) sem ocupar memória!"
                    } else {
                        "Todos os ${batch.skippedCount} títulos encontrados já estavam na sua estante."
                    }
                }
            }
        }

        // 3. `drive.google.com/open?id=...` — could be a FOLDER OR a FILE! Check folder first even without OAuth!
        val openRef = bundle.driveOpenIds.firstOrNull()
        if (openRef != null) {
            val email = _activeDriveAccountEmail.value
            val token = ensureFreshDriveToken(email, forceRefresh = false)
            if (token.isNotBlank()) {
                val rkHeader = openRef.resourceKey?.let { "${openRef.id}/$it" }
                val meta = runCatching {
                    NetworkModule.googleDriveApi.getFileMetadata("Bearer $token", openRef.id, resourceKeys = rkHeader)
                }.getOrNull()
                if (meta != null && meta.isFolderOrFolderShortcut) {
                    val batchRes = driveScanner.catalogDriveApiFolderRecursiveOnline(
                        accessToken = token,
                        folderId = meta.resolvedTargetId,
                        folderName = meta.name,
                        accountEmail = email,
                        onProgress = onProgress,
                        resourceKey = openRef.resourceKey,
                        refreshTokenProvider = { ensureFreshDriveToken(email, forceRefresh = true) }
                    )
                    return@withContext batchRes.map { batch ->
                        "\"${meta.name}\": ${batch.importedCount} título(s) catalogados online (${batch.foldersScanned} pastas) sem ocupar memória!"
                    }
                }
            }
            onProgress("Verificando se o link é uma pasta do Google Drive…", -1f)
            if (driveScanner.isPublicDriveFolder(openRef.id, openRef.resourceKey)) {
                val batchRes = driveScanner.catalogPublicDriveFolderLinkRecursiveOnline(
                    rootFolderId = openRef.id,
                    onProgress = onProgress,
                    rootResourceKey = openRef.resourceKey,
                    seedFolderRefs = bundle.driveOpenIds.drop(1),
                    seedFileRefs = bundle.driveFiles,
                    seedDirectUrls = bundle.directComicUrls
                )
                return@withContext batchRes.map { batch ->
                    val fText = if (batch.foldersScanned > 1) "${batch.foldersScanned} pastas/subpastas" else "1 pasta"
                    if (batch.importedCount > 0) {
                        "${batch.importedCount} título(s) catalogados online ($fText) sem ocupar memória!"
                    } else {
                        "Todos os ${batch.skippedCount} títulos encontrados já estavam na sua estante ($fText)."
                    }
                }
            }
        }

        // 4. Single or multiple Google Drive file links (or raw Drive ID)
        val fileRef = bundle.driveFiles.firstOrNull()
            ?: openRef?.let { DriveFileRef(it.id, it.resourceKey) }
            ?: extractDriveFileId(effectiveInput)?.let { DriveFileRef(it, DriveLinkAndHtmlParser.extractResourceKey(effectiveInput)) }

        if (fileRef != null) {
            if (bundle.driveFiles.size > 1) {
                val batchRes = driveScanner.catalogPublicDriveFolderLinkRecursiveOnline(
                    rootFolderId = "",
                    onProgress = onProgress,
                    seedFileRefs = bundle.driveFiles,
                    seedDirectUrls = bundle.directComicUrls
                )
                return@withContext batchRes.map { batch ->
                    if (batch.importedCount > 0) {
                        "${batch.importedCount} título(s) catalogados online sem ocupar memória!"
                    } else {
                        "Todos os ${batch.skippedCount} títulos já estavam na sua estante."
                    }
                }
            }

            val fileId = fileRef.id
            val email = _activeDriveAccountEmail.value
            val token = ensureFreshDriveToken(email, forceRefresh = false)
            if (token.isNotBlank()) {
                val rkHeader = fileRef.resourceKey?.let { "$fileId/$it" }
                val meta = runCatching {
                    NetworkModule.googleDriveApi.getFileMetadata("Bearer $token", fileId, resourceKeys = rkHeader)
                }.getOrNull()
                if (meta != null) {
                    if (meta.isFolderOrFolderShortcut) {
                        val batchRes = driveScanner.catalogDriveApiFolderRecursiveOnline(
                            accessToken = token,
                            folderId = meta.resolvedTargetId,
                            folderName = meta.name,
                            accountEmail = email,
                            onProgress = onProgress,
                            resourceKey = fileRef.resourceKey,
                            refreshTokenProvider = { ensureFreshDriveToken(email, forceRefresh = true) }
                        )
                        return@withContext batchRes.map { batch ->
                            "\"${meta.name}\": ${batch.importedCount} título(s) catalogados online (${batch.foldersScanned} pastas) sem ocupar memória!"
                        }
                    }
                    val targetId = meta.resolvedTargetId
                    val existing = comicDao.getComicByDriveFileId(targetId)
                    if (existing != null) {
                        return@withContext Result.success("\"${existing.title}\" já está na sua estante!")
                    }
                    val fmt = ComicMetadataParser.extractFormatFromNameOrMime(meta.name, meta.resolvedMimeType) ?: "CBZ"
                    val parsed = ComicMetadataParser.parseFilename(meta.name)
                    val cleanFolder = ComicMetadataParser.extractCleanFolderName(parsed.title, parsed.seriesName)
                    val entity = ComicEntity(
                        title = parsed.title,
                        seriesName = cleanFolder,
                        volumeNumber = parsed.volumeNumber,
                        format = fmt,
                        filePath = "",
                        fileSizeBytes = meta.sizeBytes,
                        sourceLabel = if (email != null) "Drive (${email.substringBefore('@')})" else "Google Drive (Online)",
                        driveFileId = targetId,
                        addedAt = System.currentTimeMillis(),
                        isDownloaded = false,
                        remoteUrl = "https://www.googleapis.com/drive/v3/files/$targetId?alt=media",
                        folderPath = cleanFolder,
                        thumbnailUrl = meta.thumbnailLink?.takeIf { it.isNotBlank() }
                            ?: if (fmt.equals("PDF", ignoreCase = true)) {
                                "https://drive.google.com/thumbnail?id=$targetId&sz=w400"
                            } else null,
                        driveAccountEmail = email,
                        isDriveAuthRequired = true,
                        isCompressedBundle = fmt == "ZIP" || fmt == "RAR"
                    )
                    val insertedId = comicDao.insertComic(entity)
                    runCatching { firestoreSyncRepository?.syncComicToCloud(entity.copy(id = insertedId), preferDirectCreate = true) }
                    return@withContext Result.success("\"${entity.title}\" ($fmt) adicionado online e salvo na sua conta! Toque nele na estante para abrir.")
                }
            }

            // If it was a raw Drive ID (no /file/d/ prefix), also check if it's actually a public Drive folder!
            if (!effectiveInput.contains("/file/d/", ignoreCase = true) && driveScanner.isPublicDriveFolder(fileId, fileRef.resourceKey)) {
                val batchRes = driveScanner.catalogPublicDriveFolderLinkRecursiveOnline(
                    rootFolderId = fileId,
                    onProgress = onProgress,
                    rootResourceKey = fileRef.resourceKey
                )
                return@withContext batchRes.map { batch ->
                    val fText = if (batch.foldersScanned > 1) "${batch.foldersScanned} pastas/subpastas" else "1 pasta"
                    if (batch.importedCount > 0) {
                        "${batch.importedCount} título(s) catalogados online ($fText) sem ocupar memória!"
                    } else {
                        "Todos os ${batch.skippedCount} títulos encontrados já estavam na sua estante ($fText)."
                    }
                }
            }

            // Anonymous single Drive file link: catalog online immediately with zero memory used
            val existing = comicDao.getComicByDriveFileId(fileId)
            if (existing != null) {
                return@withContext Result.success("\"${existing.title}\" já está na sua estante!")
            }
            onProgress("Verificando informações do arquivo no Drive…", -1f)
            val rkQuery = fileRef.resourceKey?.takeIf { it.isNotBlank() }?.let { "&resourcekey=$it" }.orEmpty()
            val downloadUrl = "https://drive.usercontent.google.com/download?id=$fileId&export=download&confirm=t$rkQuery"
            val probedName = probeRemoteFilename(downloadUrl) ?: "Quadrinho Drive ($fileId).cbz"
            val fmt = ComicMetadataParser.extractFormatFromNameOrMime(probedName) ?: "CBZ"
            val parsed = ComicMetadataParser.parseFilename(probedName)
            val cleanFolder = ComicMetadataParser.extractCleanFolderName(parsed.title, parsed.seriesName)
            val entity = ComicEntity(
                title = parsed.title,
                seriesName = cleanFolder,
                volumeNumber = parsed.volumeNumber,
                format = fmt,
                filePath = "",
                sourceLabel = "Drive Link (Online)",
                driveFileId = fileId,
                addedAt = System.currentTimeMillis(),
                isDownloaded = false,
                remoteUrl = downloadUrl,
                folderPath = cleanFolder,
                thumbnailUrl = if (fmt.equals("PDF", ignoreCase = true)) {
                    "https://drive.google.com/thumbnail?id=$fileId&sz=w400$rkQuery"
                } else null,
                driveAccountEmail = null,
                isDriveAuthRequired = false,
                isCompressedBundle = fmt == "ZIP" || fmt == "RAR"
            )
            val insertedId = comicDao.insertComic(entity)
            runCatching { firestoreSyncRepository?.syncComicToCloud(entity.copy(id = insertedId), preferDirectCreate = true) }
            return@withContext Result.success("\"${entity.title}\" ($fmt) adicionado online e salvo na sua conta! Toque para abrir.")
        }

        // 5. Direct HTTPS comic archive URL OR webpage containing Drive/comic links!
        val candidateUrl = firstRawUrl ?: effectiveInput
        if (NetworkModule.isSafeHttpsUrl(candidateUrl)) {
            val cleanPath = candidateUrl.substringBefore('?').substringBefore('#')
            val directFmt = ComicMetadataParser.extractFormatFromNameOrMime(cleanPath)
            if (directFmt == null) {
                // Might be an HTML directory / link-tree / blog page containing Google Drive links or direct comic links
                onProgress("Analisando página em busca de links de HQs e pastas…", -1f)
                val pageHtml = fetchPublicWebpageText(candidateUrl)
                if (pageHtml.isNotBlank()) {
                    val pageLinks = DriveLinkAndHtmlParser.extractLinksFromText(pageHtml)
                    if (!pageLinks.isEmpty) {
                        val pageTitle = DriveLinkAndHtmlParser.extractFolderTitleFromHtml(pageHtml) ?: "Links Online"
                        val batchRes = driveScanner.catalogPublicDriveFolderLinkRecursiveOnline(
                            rootFolderId = "",
                            onProgress = onProgress,
                            seedFolderRefs = pageLinks.driveFolders + pageLinks.driveOpenIds,
                            seedFileRefs = pageLinks.driveFiles,
                            seedDirectUrls = pageLinks.directComicUrls,
                            seedFolderName = pageTitle
                        )
                        return@withContext batchRes.map { batch ->
                            if (batch.importedCount > 0) {
                                "${batch.importedCount} título(s) encontrados e catalogados online a partir da página!"
                            } else {
                                "Todos os ${batch.skippedCount} títulos encontrados já estavam na sua estante."
                            }
                        }
                    }
                }
            }

            val existing = comicDao.getComicByRemoteUrl(candidateUrl)
            if (existing != null) {
                return@withContext Result.success("\"${existing.title}\" já está catalogado na estante!")
            }
            val rawName = Uri.parse(candidateUrl).lastPathSegment?.substringAfterLast('/').orEmpty()
                .ifBlank { probeRemoteFilename(candidateUrl) ?: "Quadrinho Online.cbz" }
            val fmt = directFmt ?: ComicMetadataParser.extractFormatFromNameOrMime(rawName) ?: "CBZ"
            val parsed = ComicMetadataParser.parseFilename(rawName)
            val cleanFolder = ComicMetadataParser.extractCleanFolderName(parsed.title, parsed.seriesName)
            val entity = ComicEntity(
                title = parsed.title,
                seriesName = cleanFolder,
                volumeNumber = parsed.volumeNumber,
                format = fmt,
                filePath = "",
                sourceLabel = "Link Online",
                driveFileId = null,
                addedAt = System.currentTimeMillis(),
                isDownloaded = false,
                remoteUrl = candidateUrl,
                folderPath = cleanFolder,
                isCompressedBundle = fmt == "ZIP" || fmt == "RAR"
            )
            val insertedId = comicDao.insertComic(entity)
            runCatching { firestoreSyncRepository?.syncComicToCloud(entity.copy(id = insertedId), preferDirectCreate = true) }
            return@withContext Result.success("\"${entity.title}\" ($fmt) catalogado online e sincronizado na conta!")
        }

        Result.failure(
            ComicArchiveException("Link inválido. Cole um link de pasta ou arquivo do Google Drive, ou um link HTTPS direto.")
        )
    }

    private fun resolveRedirectUrlIfNeeded(url: String): String? {
        return runCatching {
            val req = Request.Builder()
                .url(url)
                .head()
                .header("User-Agent", DriveCatalogScanner.DESKTOP_CHROME_UA)
                .build()
            NetworkModule.okHttpClient.newCall(req).execute().use { resp ->
                resp.request.url.toString().takeIf { it != url && NetworkModule.isSafeHttpsUrl(it) }
            }
        }.getOrNull()
    }

    private fun fetchPublicWebpageText(url: String): String {
        return runCatching {
            val req = Request.Builder()
                .url(url)
                .header("User-Agent", DriveCatalogScanner.DESKTOP_CHROME_UA)
                .header("Accept", "text/html,text/plain,*/*;q=0.8")
                .build()
            NetworkModule.okHttpClient.newCall(req).execute().use { resp ->
                if (!resp.isSuccessful) return@use ""
                val contentType = resp.header("Content-Type").orEmpty().lowercase()
                if (!contentType.contains("text") && !contentType.contains("html") && !contentType.contains("json")) {
                    return@use ""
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

    /**
     * Imports a local/SAF URI and automatically unpacks .ZIP/.RAR compressed bundles
     * containing multiple .CBR, .CBZ, .PDF, .MOBI, or .EPUB files inside.
     */
    suspend fun importFromUriWithUnpack(
        uri: Uri,
        sourceLabel: String = "Google Drive / Local",
        overrideSeries: String? = null,
        onProgress: (String) -> Unit = {}
    ): Result<Int> = withContext(Dispatchers.IO) {
        val displayName = resolveDisplayName(uri) ?: "quadrinho_${System.currentTimeMillis()}.cbz"
        onProgress("Copiando \"$displayName\"…")
        runCatching {
            val tempFile = File(archiveEngine.comicsDir, "import_${UUID.randomUUID()}.tmp")
            context.contentResolver.openInputStream(uri)?.use { input ->
                FileOutputStream(tempFile).use { output ->
                    input.copyTo(output, bufferSize = 32 * 1024)
                }
            } ?: throw ComicArchiveException("Não foi possível ler o arquivo selecionado.")

            importTempFileOrUnpackBundle(
                tempFile = tempFile,
                originalFileName = displayName,
                sourceLabel = sourceLabel,
                driveFileId = null,
                overrideSeries = overrideSeries,
                applyExternalDestinationSync = false,
                onProgress = onProgress
            ).size
        }
    }

    /**
     * Scans a local Android SAF folder + ALL nested subfolders (up to depth 10) for every
     * .CBR, .CBZ, .PDF, .MOBI, .EPUB, .ZIP, and .RAR file, automatically unpacking compressed bundles.
     */
    suspend fun importFolderTreeWithUnpack(
        treeUri: Uri,
        onProgress: (title: String, status: String, progress: Float) -> Unit = { _, _, _ -> }
    ): Result<BatchImportResult> = withContext(Dispatchers.IO) {
        onProgress("Varrendo pasta e subpastas…", "Procurando CBR, CBZ, PDF, MOBI, EPUB, ZIP e RAR…", -1f)
        runCatching {
            val rootDocId = DocumentsContract.getTreeDocumentId(treeUri)
            val rootFolderName = resolveTreeRootFolderName(treeUri, rootDocId)
            val comicDocs = mutableListOf<Triple<Uri, String, String?>>()
            var foldersScanned = 1
            collectComicDocsFromTree(
                treeUri = treeUri,
                parentDocId = rootDocId,
                currentFolderName = rootFolderName,
                results = comicDocs,
                maxDepth = 10,
                onFolderEntered = {
                    foldersScanned++
                    onProgress("Varrendo pastas ($foldersScanned)", "${comicDocs.size} arquivo(s) encontrado(s)…", -1f)
                }
            )
            if (comicDocs.isEmpty()) {
                throw ComicArchiveException(
                    "Nenhum arquivo CBR, CBZ, PDF, MOBI, EPUB, ZIP ou RAR encontrado nesta pasta. " +
                        "Se quiser importar do Google Drive, conecte sua conta na aba Drive para navegar em todas as pastas!"
                )
            }

            var importedCount = 0
            var skippedCount = 0
            comicDocs.forEachIndexed { index, (docUri, name, subFolderName) ->
                val pct = (index + 1).toFloat() / comicDocs.size.toFloat()
                onProgress(
                    "Importando ${index + 1}/${comicDocs.size}",
                    "$name ($foldersScanned pastas)",
                    pct
                )
                val res = importFromUriWithUnpack(
                    uri = docUri,
                    sourceLabel = "Pasta Local",
                    overrideSeries = subFolderName,
                    onProgress = { subStatus -> onProgress(name, subStatus, pct) }
                )
                res.onSuccess { added -> importedCount += added }
                    .onFailure { skippedCount++ }
            }
            BatchImportResult(
                importedCount = importedCount,
                skippedCount = skippedCount,
                foldersScanned = foldersScanned
            )
        }
    }

    /**
     * Downloads an online-cataloged comic on demand when the user taps to open it.
     * If it turns out to be a compressed .ZIP/.RAR bundle containing nested HQs, automatically
     * unpacks ALL HQs inside, imports them, removes the placeholder bundle, and returns the first HQ ID.
     */
    suspend fun materializeCloudComicOnDemand(
        comicId: Long,
        onProgress: (statusText: String, progress: Float) -> Unit = { _, _ -> }
    ): Result<MaterializedComicResult> = withContext(Dispatchers.IO) {
        val comic = comicDao.getComicById(comicId)
            ?: return@withContext Result.failure(ComicArchiveException("HQ não encontrada no catálogo."))

        if (!comic.isCloudOnly && File(comic.filePath).exists()) {
            return@withContext Result.success(
                MaterializedComicResult(comic.id, 1, "\"${comic.title}\" já está pronta offline.")
            )
        }

        val rawUrl = comic.remoteUrl?.takeIf { NetworkModule.isSafeHttpsUrl(it) }
            ?: comic.driveFileId?.let { id ->
                if (comic.isDriveAuthRequired) {
                    "https://www.googleapis.com/drive/v3/files/$id?alt=media&supportsAllDrives=true"
                } else {
                    "https://drive.usercontent.google.com/download?id=$id&export=download&confirm=t"
                }
            }
            ?: return@withContext Result.failure(ComicArchiveException("Link de origem indisponível para esta HQ."))

        val transferKey = "cloud_dl_${comic.id}"
        val isPrivateHidden = comic.isHidden
        onProgress(if (isPrivateHidden) "Sincronizando dados…" else "Baixando \"${comic.title}\"…", 0f)
        if (!isPrivateHidden) {
            updateTransfer(transferKey, comic.title, 0f, "Baixando sob demanda…")
        }

        val tempFile = File(archiveEngine.comicsDir, "cloud_${UUID.randomUUID()}.tmp")
        try {
            downloadUrlToFileWithDriveFallback(
                rawUrl = rawUrl,
                destFile = tempFile,
                driveFileId = comic.driveFileId,
                driveAccountEmail = comic.driveAccountEmail,
                preferDriveAuth = comic.isDriveAuthRequired,
                explicitAuthHeader = null,
                onDownloadProgress = { downloaded, totalBytes ->
                    val pct = if (totalBytes > 0L) (downloaded.toFloat() / totalBytes.toFloat()).coerceIn(0f, 1f) else -1f
                    val label = if (totalBytes > 0L) {
                        "${ComicMetadataParser.formatFileSize(downloaded)} / ${ComicMetadataParser.formatFileSize(totalBytes)}"
                    } else {
                        "Baixado ${ComicMetadataParser.formatFileSize(downloaded)}…"
                    }
                    onProgress(if (isPrivateHidden) "Sincronizando dados…" else label, pct)
                    if (!isPrivateHidden) {
                        updateTransfer(transferKey, comic.title, pct, label)
                    }
                }
            )

            // Detect magic bytes & check if this is a compressed folder bundle (.ZIP / .RAR with nested HQs)
            val detected = archiveEngine.detectArchiveFormat(tempFile)
            if (ComicUnpacker.isCompressedComicBundle(tempFile, detected)) {
                onProgress(if (isPrivateHidden) "Sincronizando dados…" else "Descompactando pasta compactada…", -1f)
                if (!isPrivateHidden) {
                    updateTransfer(transferKey, comic.title, -1f, "Descompactando HQs internas…")
                }
                val unpacked = ComicUnpacker.unpackBundle(
                    archiveFile = tempFile,
                    detectedFormat = detected,
                    stagingRoot = archiveEngine.unpackStagingDir,
                    parentSeriesHint = comic.seriesName.ifBlank { comic.title },
                    onProgress = { count, entryName ->
                        onProgress(if (isPrivateHidden) "Sincronizando dados…" else "Descompactado #$count: $entryName", -1f)
                    }
                )
                tempFile.delete()
                if (unpacked.isEmpty()) {
                    throw ComicArchiveException("Nenhuma HQ legível encontrada dentro deste pacote compactado.")
                }

                val savedIds = mutableListOf<Long>()
                unpacked.forEachIndexed { idx, candidate ->
                    onProgress(
                        "Importando ${idx + 1}/${unpacked.size}: ${candidate.originalName}",
                        (idx + 1).toFloat() / unpacked.size.toFloat()
                    )
                    runCatching {
                        finalizeImportedFile(
                            tempFile = candidate.file,
                            originalFileName = candidate.originalName,
                            sourceLabel = "${comic.sourceLabel} (Descompactado)",
                            driveFileId = null,
                            overrideSeries = candidate.subfolderSeries ?: comic.seriesName,
                            applyExternalDestinationSync = false,
                            isHidden = comic.isHidden
                        )
                    }.onSuccess { savedIds.add(it.comic.id) }
                }
                if (savedIds.isEmpty()) {
                    throw ComicArchiveException("Os arquivos dentro do pacote compactado não puderam ser abertos.")
                }
                // Remove placeholder bundle row now that its unpacked comics are on the shelf
                comicDao.deleteComicById(comic.id)
                return@withContext Result.success(
                    MaterializedComicResult(
                        primaryComicId = savedIds.first(),
                        unpackedCount = savedIds.size,
                        summary = "Pacote descompactado! ${savedIds.size} HQ(s) extraídas e prontas para leitura."
                    )
                )
            }

            // Standard single comic/ebook (.CBZ, .CBR, .PDF, .MOBI, .EPUB)
            val formatLabel = formatLabelForDetected(detected)
                ?: throw ComicArchiveException("Formato de arquivo não suportado (${detected.name}).")

            val (seriesDir, _) = smartStorage.resolveAppSeriesFolder(
                comicsRoot = archiveEngine.comicsDir,
                seriesName = comic.seriesName.ifBlank { comic.title }
            )
            val ext = extensionForFormat(formatLabel)
            val safeBase = SmartFolderMatcher.sanitizeFolderName(comic.title).take(48).ifBlank { "quadrinho" }
            val finalFile = File(seriesDir, "${safeBase}_${UUID.randomUUID().toString().take(6)}.$ext")
            if (!tempFile.renameTo(finalFile)) {
                tempFile.copyTo(finalFile, overwrite = true)
                tempFile.delete()
            }

            onProgress("Finalizando capa e salvando…", 0.95f)
            val extractedCover = runCatching {
                archiveEngine.extractCoverImage(finalFile)
            }.getOrNull()
            val coverPath = extractedCover?.first?.takeIf { it.isNotBlank() } ?: comic.coverPath
            val totalPages = extractedCover?.second?.takeIf { it > 0 } ?: comic.totalPages

            comicDao.markComicDownloaded(
                comicId = comic.id,
                filePath = finalFile.absolutePath,
                coverPath = coverPath,
                fileSizeBytes = finalFile.length(),
                totalPages = totalPages,
                format = formatLabel
            )
            notifyLocalCatalogChanged()
            // Sync updated metadata asynchronously so downloads complete immediately without blocking on Firestore
            val downloadedComicId = comic.id
            cloudSyncScope.launch {
                runCatching {
                    comicDao.getComicById(downloadedComicId)?.let { updated ->
                        firestoreSyncRepository?.syncComicToCloud(updated)
                    }
                }
            }
            Result.success(
                MaterializedComicResult(
                    primaryComicId = comic.id,
                    unpackedCount = 1,
                    summary = "\"${comic.title}\" ($formatLabel) salva neste aparelho e pronta para leitura!"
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
     * Resilient cross-device downloader for Google Drive and HTTPS comic links:
     * 1. Automatically appends `supportsAllDrives=true` on Drive API v3 calls (fixes shared/friend folders).
     * 2. Silently acquires or refreshes the Google Drive OAuth2 access token via Play Services if missing or expired (401/403).
     * 3. Seamlessly falls back between authenticated Drive API v3 and public `drive.usercontent.google.com/download`.
     * 4. Automatically parses Google Drive's large-file virus-scan HTML confirmation form (`confirm=` / `uuid=`).
     * 5. Supports resumable `.part` downloads with HTTP `Range` + automatic retry on transient weak-network drops.
     *
     * @return Server `Content-Disposition` filename if present, or null.
     */
    private suspend fun downloadUrlToFileWithDriveFallback(
        rawUrl: String,
        destFile: File,
        driveFileId: String?,
        driveAccountEmail: String?,
        preferDriveAuth: Boolean,
        explicitAuthHeader: String?,
        extraHeaders: Map<String, String> = emptyMap(),
        onDownloadProgress: (downloadedBytes: Long, totalBytes: Long) -> Unit = { _, _ -> }
    ): String? {
        val resolvedDriveId = driveFileId?.takeIf { it.isNotBlank() }
            ?: DriveLinkAndHtmlParser.extractAnyDriveFileId(rawUrl)
        val resourceKey = DriveLinkAndHtmlParser.extractResourceKey(rawUrl)

        val lowBandwidth = isLowBandwidthDownloadMode()
        val partFile = File(destFile.parentFile, "${destFile.name}.part")
        var resolvedServerFileName: String? = null

        suspend fun executeResumableSingleAttempt(
            attemptUrl: String,
            authHeader: String?,
            extraResourceKeyHeader: String?,
            depth: Int = 0
        ): Pair<Boolean, Int> {
            val maxRetries = if (lowBandwidth) 3 else 2
            var lastCode = 500
            for (retry in 0 until maxRetries) {
                val existingBytes = if (partFile.exists()) partFile.length().coerceAtLeast(0L) else 0L
                val reqBuilder = Request.Builder()
                    .url(attemptUrl)
                    .header("User-Agent", DriveCatalogScanner.DESKTOP_CHROME_UA)
                    .header("Accept", "*/*")
                    .header("Connection", "keep-alive")
                extraHeaders.forEach { (k, v) -> reqBuilder.header(k, v) }
                if (!authHeader.isNullOrBlank()) {
                    reqBuilder.header("Authorization", authHeader)
                }
                if (!extraResourceKeyHeader.isNullOrBlank()) {
                    reqBuilder.header("X-Goog-Drive-Resource-Keys", extraResourceKeyHeader)
                }
                if (existingBytes > 0L) {
                    reqBuilder.header("Range", "bytes=$existingBytes-")
                }

                try {
                    NetworkModule.downloadOkHttpClient.newCall(reqBuilder.build()).execute().use { response ->
                        if (response.code == 416 && existingBytes > 0L) {
                            // Partial file already complete
                            if (partFile.renameTo(destFile)) {
                                return true to 200
                            }
                        }
                        if (!response.isSuccessful) {
                            lastCode = response.code
                            if (response.code in 500..599 && retry < maxRetries - 1) {
                                delay(if (lowBandwidth) 200L * (retry + 1) else 300L * (retry + 1))
                                return@use
                            }
                            // Fast-fail on deterministic 401/403/404 instead of wasting retry loops
                            return false to response.code
                        }

                        extractFilenameFromHeader(response.header("Content-Disposition"))?.let {
                            resolvedServerFileName = it
                        }
                        val contentType = response.header("Content-Type").orEmpty().lowercase()
                        val body = response.body ?: return false to 204

                        if (contentType.contains("text/html") || contentType.contains("application/xhtml")) {
                            if (partFile.exists()) partFile.delete()
                            val htmlSnippet = runCatching {
                                val stream = body.byteStream()
                                val cap = 256 * 1024
                                val buf = ByteArray(cap)
                                var readTotal = 0
                                while (readTotal < cap) {
                                    val r = stream.read(buf, readTotal, cap - readTotal)
                                    if (r <= 0) break
                                    readTotal += r
                                }
                                String(buf, 0, readTotal, Charsets.UTF_8)
                            }.getOrDefault("")

                            val confirmUrl = if (!resolvedDriveId.isNullOrBlank() && depth < 2) {
                                DriveLinkAndHtmlParser.extractDriveVirusScanConfirmUrl(htmlSnippet, resolvedDriveId)
                            } else null

                            if (!confirmUrl.isNullOrBlank() && NetworkModule.isSafeHttpsUrl(confirmUrl) && confirmUrl != attemptUrl) {
                                return executeResumableSingleAttempt(
                                    attemptUrl = confirmUrl,
                                    authHeader = null,
                                    extraResourceKeyHeader = null,
                                    depth = depth + 1
                                )
                            }
                            return false to 403
                        }

                        val isPartialAppend = response.code == 206 && existingBytes > 0L
                        val bodyLen = body.contentLength()
                        val totalBytes = if (bodyLen > 0L) {
                            if (isPartialAppend) existingBytes + bodyLen else bodyLen
                        } else -1L
                        var downloaded = if (isPartialAppend) existingBytes else 0L
                        var firstChunkPrefix: String? = null

                        body.byteStream().use { input ->
                            BufferedOutputStream(FileOutputStream(partFile, isPartialAppend), 64 * 1024).use { output ->
                                val buf = ByteArray(64 * 1024)
                                var lastEmitMs = 0L
                                while (true) {
                                    val read = input.read(buf)
                                    if (read == -1) break
                                    if (!isPartialAppend && firstChunkPrefix == null && read > 0) {
                                        firstChunkPrefix = String(buf, 0, read.coerceAtMost(96), Charsets.UTF_8)
                                            .trimStart()
                                            .lowercase()
                                    }
                                    output.write(buf, 0, read)
                                    downloaded += read
                                    val now = System.currentTimeMillis()
                                    if (now - lastEmitMs >= 160L || (totalBytes in 1L..downloaded)) {
                                        lastEmitMs = now
                                        onDownloadProgress(downloaded, totalBytes)
                                    }
                                }
                            }
                        }

                        // Guard against servers returning an HTML confirmation/error page without `text/html` header
                        val looksLikeHtml = !isPartialAppend &&
                            downloaded in 1L..(512L * 1024L) &&
                            firstChunkPrefix != null &&
                            (firstChunkPrefix!!.startsWith("<!doctype html") ||
                                firstChunkPrefix!!.startsWith("<html") ||
                                firstChunkPrefix!!.startsWith("<?xml") && firstChunkPrefix!!.contains("<html"))
                        if (looksLikeHtml) {
                            val htmlText = runCatching { partFile.readText(Charsets.UTF_8) }.getOrDefault("")
                            partFile.delete()
                            val confirmUrl = if (!resolvedDriveId.isNullOrBlank() && depth < 2) {
                                DriveLinkAndHtmlParser.extractDriveVirusScanConfirmUrl(htmlText, resolvedDriveId)
                            } else null
                            if (!confirmUrl.isNullOrBlank() && NetworkModule.isSafeHttpsUrl(confirmUrl) && confirmUrl != attemptUrl) {
                                return executeResumableSingleAttempt(
                                    attemptUrl = confirmUrl,
                                    authHeader = null,
                                    extraResourceKeyHeader = null,
                                    depth = depth + 1
                                )
                            }
                            return false to 403
                        }

                        if (downloaded > 0L) {
                            if (destFile.exists()) destFile.delete()
                            if (!partFile.renameTo(destFile)) {
                                partFile.copyTo(destFile, overwrite = true)
                                partFile.delete()
                            }
                            onDownloadProgress(downloaded, totalBytes)
                            return true to 200
                        }
                        return false to 204
                    }
                } catch (ioe: java.io.IOException) {
                    if (retry >= maxRetries - 1) {
                        return false to lastCode
                    }
                    delay(350L * (retry + 1))
                }
            }
            return false to lastCode
        }

        try {
            // Non-Drive direct HTTPS URL
            if (resolvedDriveId.isNullOrBlank()) {
                val (ok, code) = executeResumableSingleAttempt(rawUrl, explicitAuthHeader, null)
                if (ok) return resolvedServerFileName
                throw ComicArchiveException(
                    when (code) {
                        401, 403 -> "Acesso bloqueado pelo servidor (HTTP $code)."
                        else -> "Erro ao baixar da nuvem (HTTP $code)."
                    }
                )
            }

            var activeDriveId: String = resolvedDriveId
            var activeResourceKey: String? = resourceKey
            var authHttpCode: Int? = null
            var publicHttpCode: Int? = null
            var hadDriveToken = false

            fun buildApiMediaUrl(): String =
                "https://www.googleapis.com/drive/v3/files/$activeDriveId?alt=media&supportsAllDrives=true"

            fun buildRkParam(): String =
                activeResourceKey?.takeIf { it.isNotBlank() }
                    ?.let { "&resourcekey=${java.net.URLEncoder.encode(it, "UTF-8")}" }.orEmpty()

            fun buildRkHeader(): String? =
                if (activeDriveId.isNotBlank() && !activeResourceKey.isNullOrBlank()) {
                    "$activeDriveId/$activeResourceKey"
                } else null

            fun clearPartFile() {
                if (partFile.exists()) partFile.delete()
            }

            val shouldTryAuthFirst = preferDriveAuth ||
                rawUrl.contains("googleapis.com", ignoreCase = true) ||
                !explicitAuthHeader.isNullOrBlank()

            suspend fun tryResolveShortcutViaApi(token: String): Boolean {
                val meta = runCatching {
                    NetworkModule.googleDriveApi.getFileMetadata(
                        authorization = "Bearer $token",
                        fileId = activeDriveId,
                        resourceKeys = buildRkHeader()
                    )
                }.getOrNull() ?: return false

                if (meta.isFolder) {
                    throw ComicArchiveException("Este link aponta para uma pasta do Google Drive, não para um arquivo de HQ.")
                }
                if (meta.isShortcut) {
                    val targetId = meta.resolvedTargetId
                    if (targetId.isNotBlank() && targetId != activeDriveId) {
                        activeDriveId = targetId
                        activeResourceKey = meta.shortcutDetails?.targetResourceKey
                            ?: meta.resourceKey
                            ?: activeResourceKey
                        return true
                    }
                }
                val discoveredRk = meta.resourceKey?.takeIf { it.isNotBlank() }
                if (discoveredRk != null && discoveredRk != activeResourceKey) {
                    activeResourceKey = discoveredRk
                    return true
                }
                return false
            }

            suspend fun tryAuthenticatedDriveApi(): Boolean {
                clearPartFile()
                var token = explicitAuthHeader?.removePrefix("Bearer ")?.trim()?.takeIf { it.isNotBlank() }
                    ?: ensureFreshDriveToken(driveAccountEmail, forceRefresh = false)
                if (token.isBlank()) return false
                hadDriveToken = true

                val (ok, code) = executeResumableSingleAttempt(buildApiMediaUrl(), "Bearer $token", buildRkHeader())
                if (ok) return true
                authHttpCode = code

                if (code == 401 || code == 403) {
                    clearPartFile()
                    val refreshedToken = ensureFreshDriveToken(driveAccountEmail, forceRefresh = true)
                    if (refreshedToken.isNotBlank() && refreshedToken != token) {
                        token = refreshedToken
                        val (okRetry, codeRetry) = executeResumableSingleAttempt(buildApiMediaUrl(), "Bearer $token", buildRkHeader())
                        if (okRetry) return true
                        authHttpCode = codeRetry
                    }
                }

                // If 404 or 403, probe metadata in case this Drive ID is a shortcut or needs a resourceKey
                if (authHttpCode == 404 || authHttpCode == 403) {
                    if (tryResolveShortcutViaApi(token)) {
                        clearPartFile()
                        val (okTarget, codeTarget) = executeResumableSingleAttempt(buildApiMediaUrl(), "Bearer $token", buildRkHeader())
                        if (okTarget) return true
                        authHttpCode = codeTarget
                    }
                }
                return false
            }

            suspend fun tryPublicDriveDownload(): Boolean {
                val rkQ = buildRkParam()
                val candidates = linkedSetOf(
                    "https://drive.usercontent.google.com/download?id=$activeDriveId&export=download&confirm=t$rkQ",
                    "https://drive.google.com/uc?export=download&id=$activeDriveId&confirm=t$rkQ"
                )
                if (NetworkModule.isSafeHttpsUrl(rawUrl) &&
                    !rawUrl.contains("googleapis.com", ignoreCase = true) &&
                    !rawUrl.contains("/view", ignoreCase = true)
                ) {
                    candidates.add(rawUrl)
                }
                for (url in candidates) {
                    clearPartFile()
                    val (ok, code) = executeResumableSingleAttempt(url, authHeader = null, extraResourceKeyHeader = null)
                    if (ok) return true
                    // Prefer reporting 403/429 over a secondary 404 if one endpoint returned 403
                    if (publicHttpCode == null || publicHttpCode == 404 || code == 429) {
                        publicHttpCode = code
                    }
                }
                return false
            }

            if (shouldTryAuthFirst) {
                if (tryAuthenticatedDriveApi()) return resolvedServerFileName
                if (tryPublicDriveDownload()) return resolvedServerFileName
            } else {
                if (tryPublicDriveDownload()) return resolvedServerFileName
                val idBeforeAuth = activeDriveId
                if (tryAuthenticatedDriveApi()) return resolvedServerFileName
                // If Drive API resolved a shortcut to a new target ID, retry public download on the target ID too
                if (activeDriveId != idBeforeAuth && tryPublicDriveDownload()) {
                    return resolvedServerFileName
                }
            }

            throw ComicArchiveException(
                DriveLinkAndHtmlParser.classifyDriveDownloadError(
                    authHttpCode = authHttpCode,
                    publicHttpCode = publicHttpCode,
                    preferDriveAuth = shouldTryAuthFirst,
                    hadDriveToken = hadDriveToken,
                    accountEmail = driveAccountEmail
                )
            )
        } finally {
            if (partFile.exists()) partFile.delete()
        }
    }

    /**
     * Universal Online Reader cache loader: downloads any CBZ, CBR, PDF, MOBI, EPUB, ZIP, or RAR
     * into a temporary cache folder (`online_stream_cache`) without adding it to offline storage,
     * allowing instant online reading even when the server doesn't support HTTP Range requests or is CBR/PDF.
     */
    suspend fun downloadToOnlineStreamCache(
        rawUrl: String,
        authHeader: String?,
        fallbackTitle: String,
        driveFileId: String? = null,
        driveAccountEmail: String? = null,
        preferDriveAuth: Boolean = !authHeader.isNullOrBlank()
    ): Pair<File, IndexedComicArchive> = withContext(Dispatchers.IO) {
        val effectiveUrl = remoteStreamer.normalizeDirectDownloadUrl(rawUrl, authHeader)
        if (!NetworkModule.isSafeHttpsUrl(effectiveUrl)) {
            throw ComicArchiveException("Link de leitura online inválido ou inseguro (use HTTPS).")
        }

        archiveEngine.clearOnlineStreamCache()
        val cacheDir = archiveEngine.onlineStreamCacheDir
        val tempFile = File(cacheDir, "stream_${UUID.randomUUID()}.tmp")

        try {
            downloadUrlToFileWithDriveFallback(
                rawUrl = effectiveUrl,
                destFile = tempFile,
                driveFileId = driveFileId,
                driveAccountEmail = driveAccountEmail,
                preferDriveAuth = preferDriveAuth,
                explicitAuthHeader = authHeader
            )

            val detected = archiveEngine.detectArchiveFormat(tempFile)
            if (ComicUnpacker.isCompressedComicBundle(tempFile, detected)) {
                val unpacked = ComicUnpacker.unpackBundle(
                    archiveFile = tempFile,
                    detectedFormat = detected,
                    stagingRoot = cacheDir,
                    parentSeriesHint = fallbackTitle
                )
                tempFile.delete()
                val firstComic = unpacked.firstOrNull()?.file
                    ?: throw ComicArchiveException("Nenhuma HQ legível encontrada dentro deste pacote online.")
                val indexed = archiveEngine.indexArchive(firstComic)
                return@withContext firstComic to indexed
            }

            val indexed = archiveEngine.indexArchive(tempFile)
            tempFile to indexed
        } catch (t: Throwable) {
            if (tempFile.exists()) tempFile.delete()
            throw t
        }
    }

    private suspend fun importTempFileOrUnpackBundle(
        tempFile: File,
        originalFileName: String,
        sourceLabel: String,
        driveFileId: String?,
        overrideSeries: String?,
        applyExternalDestinationSync: Boolean,
        dedicatedParentFolder: String? = null,
        onProgress: (String) -> Unit
    ): List<SavedComicResult> {
        val detected = archiveEngine.detectArchiveFormat(tempFile)
        if (ComicUnpacker.isCompressedComicBundle(tempFile, detected)) {
            onProgress("Descompactando \"$originalFileName\"…")
            val candidates = ComicUnpacker.unpackBundle(
                archiveFile = tempFile,
                detectedFormat = detected,
                stagingRoot = archiveEngine.unpackStagingDir,
                parentSeriesHint = overrideSeries ?: ComicMetadataParser.parseFilename(originalFileName).seriesName,
                onProgress = { count, name -> onProgress("Descompactando #$count: $name") }
            )
            tempFile.delete()
            if (candidates.isEmpty()) {
                throw ComicArchiveException("O arquivo compactado \"$originalFileName\" não contém HQs válidas.")
            }
            val savedList = mutableListOf<SavedComicResult>()
            for (candidate in candidates) {
                runCatching {
                    finalizeImportedFile(
                        tempFile = candidate.file,
                        originalFileName = candidate.originalName,
                        sourceLabel = "$sourceLabel (Descompactado)",
                        driveFileId = null,
                        overrideSeries = if (!dedicatedParentFolder.isNullOrBlank()) {
                            overrideSeries ?: candidate.subfolderSeries
                        } else {
                            candidate.subfolderSeries ?: overrideSeries
                        },
                        applyExternalDestinationSync = applyExternalDestinationSync,
                        dedicatedParentFolder = dedicatedParentFolder
                    )
                }.onSuccess { savedList.add(it) }
                    .onFailure { candidate.file.delete() }
            }
            if (savedList.isEmpty()) {
                throw ComicArchiveException("Nenhuma HQ interna de \"$originalFileName\" pôde ser importada.")
            }
            return savedList
        }

        val saved = finalizeImportedFile(
            tempFile = tempFile,
            originalFileName = originalFileName,
            sourceLabel = sourceLabel,
            driveFileId = driveFileId,
            overrideSeries = overrideSeries?.takeIf { it.isNotBlank() },
            applyExternalDestinationSync = applyExternalDestinationSync,
            dedicatedParentFolder = dedicatedParentFolder
        )
        return listOf(saved)
    }

    private fun probeRemoteFilename(url: String): String? {
        return runCatching {
            val req = Request.Builder()
                .url(url)
                .head()
                .header("User-Agent", "QuadriBox/1.2 (Android Comic Reader)")
                .build()
            NetworkModule.okHttpClient.newCall(req).execute().use { resp ->
                extractFilenameFromHeader(resp.header("Content-Disposition"))
            }
        }.getOrNull()
    }

    private fun formatLabelForDetected(detected: DetectedArchiveFormat): String? = when (detected) {
        DetectedArchiveFormat.ZIP_CBZ -> "CBZ"
        DetectedArchiveFormat.RAR4_CBR -> "CBR"
        DetectedArchiveFormat.PDF -> "PDF"
        DetectedArchiveFormat.MOBI -> "MOBI"
        DetectedArchiveFormat.EPUB -> "EPUB"
        DetectedArchiveFormat.RAR5_UNSUPPORTED -> throw ComicArchiveException(
            "Este arquivo CBR/RAR usa compressão RAR5 (não suportada). Use CBZ, CBR (RAR4), PDF, MOBI ou EPUB."
        )
        DetectedArchiveFormat.UNKNOWN -> null
    }

    private fun extensionForFormat(formatLabel: String): String = when (formatLabel.uppercase()) {
        "CBR" -> "cbr"
        "PDF" -> "pdf"
        "MOBI" -> "mobi"
        "EPUB" -> "epub"
        else -> "cbz"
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
            val rootFolderName = resolveTreeRootFolderName(treeUri, rootDocId)
            val comicDocs = mutableListOf<Triple<Uri, String, String?>>()
            var foldersScanned = 1
            collectComicDocsFromTree(
                treeUri = treeUri,
                parentDocId = rootDocId,
                currentFolderName = rootFolderName,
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

                while (queue.isNotEmpty() && discoveredFiles.size < maxFilesCap) {
                    val current = queue.removeFirst()
                    foldersScanned++
                    updateTransfer(
                        transferKey,
                        current.name ?: "Pasta do Google Drive",
                        -1f,
                        "Escaneando $foldersScanned pasta(s) • ${discoveredFiles.size} HQ(s) encontrada(s)…"
                    )

                    val parsedPage = driveScanner.fetchAndParsePublicDriveFolder(current.id, null)
                    val resolvedFolderName = current.name ?: parsedPage.folderTitle
                    for (item in parsedPage.items) {
                        when (item.kind) {
                            DriveParsedItemKind.FOLDER -> {
                                if (current.depth < maxDepth && visitedFolders.add(item.id)) {
                                    queue.add(
                                        FolderQueueItem(
                                            id = item.id,
                                            name = item.name.ifBlank { resolvedFolderName },
                                            depth = current.depth + 1
                                        )
                                    )
                                }
                            }
                            DriveParsedItemKind.FILE -> {
                                if (discoveredFiles.size < maxFilesCap) {
                                    discoveredFiles.putIfAbsent(
                                        item.id,
                                        DiscoveredFile(
                                            id = item.id,
                                            name = item.name.ifBlank { "Quadrinho_${item.id}.${item.format ?: "cbz"}" },
                                            folderSeries = resolvedFolderName
                                        )
                                    )
                                }
                            }
                            DriveParsedItemKind.LINK_DOC,
                            DriveParsedItemKind.LINK_SHEET,
                            DriveParsedItemKind.LINK_TEXT_FILE -> {
                                val text = driveScanner.fetchDriveLinkDocumentText(item.id, item.kind)
                                val links = DriveLinkAndHtmlParser.extractLinksFromText(text)
                                links.driveFolders.forEach { ref ->
                                    if (current.depth < maxDepth && visitedFolders.add(ref.id)) {
                                        queue.add(FolderQueueItem(ref.id, null, current.depth + 1))
                                    }
                                }
                                links.driveFiles.forEach { ref ->
                                    if (discoveredFiles.size < maxFilesCap) {
                                        discoveredFiles.putIfAbsent(
                                            ref.id,
                                            DiscoveredFile(ref.id, "Quadrinho_${ref.id}.cbz", resolvedFolderName)
                                        )
                                    }
                                }
                            }
                            DriveParsedItemKind.UNKNOWN_DRIVE_ID -> {
                                if (current.depth < maxDepth && visitedFolders.add(item.id)) {
                                    queue.add(FolderQueueItem(item.id, item.name.ifBlank { resolvedFolderName }, current.depth + 1))
                                }
                            }
                        }
                    }
                }

                if (discoveredFiles.isEmpty()) {
                    throw ComicArchiveException(
                        "Nenhum arquivo .CBR, .CBZ ou .PDF acessível foi encontrado nesta pasta. " +
                            "No app do Drive, verifique se o compartilhamento está em \"Qualquer pessoa com o link\" antes de copiar."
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
     * Downloads a comic/manga directly from an in-app visited website into a dedicated
     * separate folder (`Downloads dos Sites / <Site>`) without disrupting browsing.
     * Supports cookies, referer, multi-format archives, and auto-unpacking of .ZIP/.RAR bundles.
     */
    suspend fun downloadFromVisitedSite(
        request: WebSiteDownloadRequest,
        onProgress: (String, Float) -> Unit = { _, _ -> }
    ): Result<SavedComicResult> = withContext(Dispatchers.IO) {
        val cleanUrl = request.url.trim()
        if (!NetworkModule.isSafeHttpsUrl(cleanUrl)) {
            return@withContext Result.failure(
                ComicArchiveException("Por segurança, apenas downloads HTTPS são aceitos.")
            )
        }
        if (cleanUrl.contains("drive.google.com", ignoreCase = true)) {
            return@withContext importFromDriveShareLink(cleanUrl, explicitSeries = request.siteName)
        }

        val cleanSiteName = SmartFolderMatcher.sanitizeFolderName(
            request.siteName.ifBlank { Uri.parse(cleanUrl).host.orEmpty().ifBlank { "Sites" } }
        ).take(40).ifBlank { "Sites" }

        val guessedName = request.suggestedFileName
            ?.trim()
            ?.takeIf { it.isNotBlank() }
            ?: Uri.parse(cleanUrl).lastPathSegment?.substringAfterLast('/')?.takeIf { it.isNotBlank() }
            ?: "quadrinho_${cleanSiteName.lowercase()}.cbz"

        val transferKey = "web_${cleanUrl.hashCode()}"
        updateTransfer(transferKey, guessedName, 0f, "Baixando para pasta \"$SITE_DOWNLOADS_ROOT_FOLDER / $cleanSiteName\"…")
        onProgress("Baixando para pasta separada…", 0f)

        val tempFile = File(archiveEngine.comicsDir, "webdl_${UUID.randomUUID()}.tmp")
        val partFile = File(tempFile.parentFile, "${tempFile.name}.part")
        var resolvedFileName = guessedName
        try {
            val headers = LinkedHashMap<String, String>()
            headers["User-Agent"] = request.userAgent?.takeIf { it.isNotBlank() } ?: DriveCatalogScanner.DESKTOP_CHROME_UA
            request.cookieHeader?.takeIf { it.isNotBlank() }?.let { headers["Cookie"] = it }
            request.refererUrl?.takeIf { NetworkModule.isSafeHttpsUrl(it) }?.let { headers["Referer"] = it }

            val serverName = downloadUrlToFileWithDriveFallback(
                rawUrl = cleanUrl,
                destFile = tempFile,
                driveFileId = null,
                driveAccountEmail = null,
                preferDriveAuth = false,
                explicitAuthHeader = null,
                extraHeaders = headers,
                onDownloadProgress = { downloaded, totalBytes ->
                    val pct = if (totalBytes > 0L) (downloaded.toFloat() / totalBytes.toFloat()).coerceIn(0f, 1f) else -1f
                    val status = if (totalBytes > 0L) {
                        "Pasta $cleanSiteName • ${ComicMetadataParser.formatFileSize(downloaded)} / ${ComicMetadataParser.formatFileSize(totalBytes)}"
                    } else {
                        "Pasta $cleanSiteName • ${ComicMetadataParser.formatFileSize(downloaded)}…"
                    }
                    updateTransfer(transferKey, resolvedFileName, pct, status)
                    onProgress(status, pct)
                }
            )
            if (!serverName.isNullOrBlank()) {
                resolvedFileName = serverName
            }

            val savedList = importTempFileOrUnpackBundle(
                tempFile = tempFile,
                originalFileName = resolvedFileName,
                sourceLabel = "Site: $cleanSiteName",
                driveFileId = null,
                overrideSeries = cleanSiteName,
                applyExternalDestinationSync = true,
                dedicatedParentFolder = SITE_DOWNLOADS_ROOT_FOLDER,
                onProgress = { status -> onProgress(status, -1f) }
            )
            Result.success(savedList.first())
        } catch (t: Throwable) {
            if (tempFile.exists()) tempFile.delete()
            if (partFile.exists()) partFile.delete()
            Result.failure(t)
        } finally {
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

        val lowBandwidth = runCatching {
            readerPreferences.settingsFlow.first().lowBandwidthDownloadMode
        }.getOrDefault(false)
        val tempFile = File(archiveEngine.comicsDir, "cbz_${UUID.randomUUID()}.tmp")
        try {
            var writtenPages = 0
            // Economy Mode uses 3 warm keep-alive sockets (zero image quality reduction, skips redundant deflate)
            val concurrency = if (lowBandwidth) 3 else 5
            val batchSize = concurrency * 4
            val completedPages = AtomicInteger(0)
            ZipOutputStream(BufferedOutputStream(FileOutputStream(tempFile), 64 * 1024)).use { zos ->
                // Comic images (JPG/PNG/WEBP) are already compressed — STORED/level-0 avoids CPU waste & speeds up CBZ creation ~5x
                zos.setLevel(java.util.zip.Deflater.NO_COMPRESSION)
                for (batchStart in safeUrls.indices step batchSize) {
                    val batchEnd = (batchStart + batchSize).coerceAtMost(safeUrls.size)
                    val semaphore = Semaphore(concurrency)
                    val batchResults = coroutineScope {
                        (batchStart until batchEnd).map { idx ->
                            val pageUrl = safeUrls[idx]
                            async(Dispatchers.IO) {
                                semaphore.withPermit {
                                    var pageBytes: ByteArray? = null
                                    val maxAttempts = if (lowBandwidth) 3 else 2
                                    for (attempt in 0 until maxAttempts) {
                                        val req = Request.Builder()
                                            .url(pageUrl)
                                            .header("User-Agent", DriveCatalogScanner.DESKTOP_CHROME_UA)
                                            .header("Connection", "keep-alive")
                                            .build()
                                        val fetched = runCatching {
                                            NetworkModule.downloadOkHttpClient.newCall(req).execute().use { resp ->
                                                if (resp.isSuccessful) resp.body?.bytes()?.takeIf { it.isNotEmpty() } else null
                                            }
                                        }.getOrNull()
                                        if (fetched != null) {
                                            pageBytes = fetched
                                            break
                                        }
                                        if (attempt < maxAttempts - 1) {
                                            delay(180L * (attempt + 1))
                                        }
                                    }
                                    val doneNow = completedPages.incrementAndGet()
                                    updateTransfer(
                                        transferKey,
                                        fullTitle,
                                        doneNow.toFloat() / safeUrls.size.toFloat(),
                                        if (lowBandwidth) {
                                            "Modo economia rápido (qualidade original) • pág. $doneNow de ${safeUrls.size}…"
                                        } else {
                                            "Baixando página $doneNow de ${safeUrls.size}…"
                                        }
                                    )
                                    Triple(idx, pageUrl, pageBytes)
                                }
                            }
                        }.awaitAll()
                    }
                    for ((idx, pageUrl, pageBytes) in batchResults) {
                        if (pageBytes != null) {
                            val ext = when {
                                pageUrl.lowercase().contains(".png") -> "png"
                                pageUrl.lowercase().contains(".webp") -> "webp"
                                else -> "jpg"
                            }
                            val entryName = String.format("%04d.%s", idx + 1, ext)
                            zos.putNextEntry(ZipEntry(entryName))
                            zos.write(pageBytes)
                            zos.closeEntry()
                            writtenPages++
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
                val request = Request.Builder()
                    .url(imageUrl)
                    .header("User-Agent", "QuadriBox/1.2 (Android Comic Reader)")
                    .header("Accept", "image/*,*/*;q=0.8")
                    .build()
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
                    // Reject 1x1 placeholder GIFs (e.g., OpenLibrary missing cover) or HTML error pages
                    val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
                    BitmapFactory.decodeFile(coverFile.absolutePath, bounds)
                    if (bounds.outWidth < 40 || bounds.outHeight < 40) {
                        coverFile.delete()
                        throw ComicArchiveException("A imagem retornada não é uma capa válida.")
                    }
                    val oldPath = comicDao.getComicById(comicId)?.coverPath
                    comicDao.updateCoverAndThumbnail(comicId, coverFile.absolutePath, imageUrl)
                    if (!oldPath.isNullOrBlank() && oldPath != coverFile.absolutePath) {
                        val stillReferenced = comicDao.isCoverPathReferenced(oldPath)
                        if (!stillReferenced) {
                            val oldFile = File(oldPath)
                            if (oldFile.exists() && oldFile.canonicalPath.startsWith(archiveEngine.coversDir.canonicalPath)) {
                                oldFile.delete()
                            }
                        }
                    }
                    comicDao.getComicById(comicId)?.let { updated ->
                        firestoreSyncRepository?.syncComicToCloud(updated)
                    }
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
        comicDao.getComicById(comicId)?.let { updated ->
            firestoreSyncRepository?.syncReadingStateToCloud(updated)
        }
    }

    suspend fun toggleFavorite(comic: ComicEntity) {
        comicDao.updateFavorite(comic.id, !comic.isFavorite)
        comicDao.getComicById(comic.id)?.let { updated ->
            firestoreSyncRepository?.syncReadingStateToCloud(updated)
        }
    }

    suspend fun updateReadingMode(comicId: Long, mode: ReadingMode) {
        comicDao.updateReadingMode(comicId, mode.name)
        comicDao.getComicById(comicId)?.let { updated ->
            firestoreSyncRepository?.syncReadingStateToCloud(updated)
        }
    }

    suspend fun toggleBookmark(comic: ComicEntity, pageIndex: Int): Set<Int> {
        val current = comic.bookmarkedPages.toMutableSet()
        if (!current.add(pageIndex)) {
            current.remove(pageIndex)
        }
        val csv = current.sorted().joinToString(",")
        comicDao.updateBookmarks(comic.id, csv)
        comicDao.getComicById(comic.id)?.let { updated ->
            firestoreSyncRepository?.syncReadingStateToCloud(updated)
        }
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
        val cleanSeries = seriesName.trim().ifBlank { comic.seriesName.ifBlank { "Avulsos" } }
        val cleanTitle = ComicMetadataParser.formatDisplayTitleForFolder(
            folderName = cleanSeries,
            rawTitle = title.trim().ifBlank { comic.title }
        )
        val updated = comic.copy(
            title = cleanTitle,
            seriesName = cleanSeries,
            folderPath = cleanSeries,
            volumeNumber = volumeNumber,
            author = author.trim(),
            readingMode = readingMode.name
        )
        comicDao.updateComic(updated)
        firestoreSyncRepository?.syncComicToCloud(updated)
    }

    suspend fun deleteComic(comic: ComicEntity) = withContext(Dispatchers.IO) {
        deleteComicsFromAppAndFirebase(listOf(comic))
    }

    /**
     * Permanently removes the given comics from the app (Room + local files/covers/caches)
     * AND from Firebase Firestore, while NEVER deleting anything in the user's Google Drive.
     */
    suspend fun deleteComicsFromAppAndFirebase(comics: List<ComicEntity>): Int = withContext(Dispatchers.IO) {
        if (comics.isEmpty()) return@withContext 0
        val nowMs = System.currentTimeMillis()
        val idsToDelete = comics.map { it.id }.filter { it > 0L }.distinct()
        val idSet = idsToDelete.toSet()
        val titlesSet = comics.map { it.title }.toSet()
        val dismissedDriveIds = comics.mapNotNull { it.driveFileId?.trim()?.takeIf { id -> id.isNotBlank() } }

        // Register immediate tombstones so no in-flight Firestore snapshot can resurrect deleted items
        for (comic in comics) {
            firestoreSyncRepository?.computeCloudDocId(comic)?.let { recentDeletedKeys[it] = nowMs }
            comic.remoteUrl?.trim()?.takeIf { it.isNotBlank() }?.let { recentDeletedKeys[it] = nowMs }
            comic.driveFileId?.trim()?.takeIf { it.isNotBlank() }?.let { recentDeletedKeys[it] = nowMs }
            recentHiddenOverrides.remove(comic.id)
        }

        // Immediately wipe every visible trace (transfers, downloads history, notifications, snapshot)
        _activeTransfers.update { current ->
            current.filterKeys { key ->
                val dlId = key.removePrefix("cloud_dl_").toLongOrNull()
                dlId == null || dlId !in idSet
            }
        }
        DownloadHistoryManager.purgeHiddenComics(
            hiddenComicIds = idSet,
            hiddenTitles = titlesSet,
            context = context
        )
        DownloadNotificationHelper.cancelAllDownloadNotifications(context)

        // Delete from Room FIRST so UI reflects the removal immediately without waiting on disk/network
        HiddenVaultGuard.forgetDeletedComics(context, comics, extraIds = idSet)
        for (chunk in idsToDelete.chunked(500)) {
            comicDao.deleteComicsByIds(chunk)
        }
        notifyLocalCatalogChanged()
        runCatching { com.example.data.local.LastSectionSnapshotStore.purgeHiddenIds(context, idSet) }

        if (dismissedDriveIds.isNotEmpty()) {
            runCatching { readerPreferences.addDismissedDriveFileIds(dismissedDriveIds) }
        }
        val fallbackNonHiddenRead = runCatching { comicDao.getLatestVisibleReadComic() }.getOrNull()
        runCatching {
            readerPreferences.clearOrReplaceLastReadComicIdIfMatches(
                hiddenIds = idSet,
                fallbackNonHiddenId = fallbackNonHiddenRead?.id
            )
        }

        // Clean up local files/covers and Firebase cloud docs asynchronously so UI never stalls
        val comicsSnapshot = comics.toList()
        cloudSyncScope.launch {
            for (comic in comicsSnapshot) {
                runCatching { deleteLocalFileForComic(comic) }
                comic.coverPath?.let { cover ->
                    runCatching {
                        val coverFile = File(cover)
                        if (coverFile.exists() && coverFile.canonicalPath.startsWith(archiveEngine.coversDir.canonicalPath)) {
                            coverFile.delete()
                        }
                    }
                }
            }
            runCatching { firestoreSyncRepository?.deleteComicsFromCloudBatch(comicsSnapshot) }
        }
        comics.size
    }

    /**
     * Moves comics into or out of the protected Secret Folder (`isHidden = true/false`)
     * AND syncs the lock state to Firebase Firestore asynchronously so the UI updates
     * immediately without waiting on network latency.
     */
    suspend fun setComicsHiddenState(comicIds: List<Long>, isHidden: Boolean) = withContext(Dispatchers.IO) {
        val cleanIds = comicIds.filter { it > 0L }.distinct()
        if (cleanIds.isEmpty()) return@withContext
        val nowMs = System.currentTimeMillis()
        val idSet = cleanIds.toSet()
        for (id in cleanIds) {
            recentHiddenOverrides[id] = isHidden to nowMs
        }
        // Fetch ONLY the affected rows in 100-row chunks (stays well under Android's 2 MB CursorWindow)
        val affectedComics = ArrayList<ComicEntity>(cleanIds.size)
        for (chunk in cleanIds.chunked(100)) {
            runCatching { comicDao.getComicsByIds(chunk) }.getOrNull()?.let { affectedComics.addAll(it) }
        }
        val affectedDocIds = affectedComics.mapNotNull { firestoreSyncRepository?.computeCloudDocId(it) }

        // Commit persistent local guard synchronously to disk BEFORE returning so a restart/crash
        // or stale Firestore snapshot can NEVER resurrect hidden files on the public shelf.
        if (isHidden) {
            HiddenVaultGuard.markComicsHidden(
                context = context,
                comics = affectedComics,
                extraIds = idSet,
                cloudDocIds = affectedDocIds,
                commitSync = true
            )
        } else {
            HiddenVaultGuard.markComicsUnhidden(
                context = context,
                comics = affectedComics,
                extraIds = idSet,
                cloudDocIds = affectedDocIds,
                commitSync = true
            )
        }

        for (chunk in cleanIds.chunked(500)) {
            comicDao.updateHiddenForIds(chunk, isHidden)
        }
        notifyLocalCatalogChanged()

        if (isHidden) {
            // Immediately wipe all visible traces: active transfer cards, Downloads Manager records,
            // Android notifications, offline snapshot, and public last-read pointer
            _activeTransfers.update { current ->
                current.filterKeys { key ->
                    val dlId = key.removePrefix("cloud_dl_").toLongOrNull()
                    dlId == null || dlId !in idSet
                }
            }
            DownloadHistoryManager.purgeHiddenComics(
                hiddenComicIds = idSet,
                hiddenTitles = affectedComics.map { it.title }.toSet(),
                context = context
            )
            DownloadNotificationHelper.cancelAllDownloadNotifications(context)
            runCatching { com.example.data.local.LastSectionSnapshotStore.purgeHiddenIds(context, idSet) }
            val fallbackNonHiddenRead = runCatching { comicDao.getLatestVisibleReadComic() }.getOrNull()
            runCatching {
                readerPreferences.clearOrReplaceLastReadComicIdIfMatches(
                    hiddenIds = idSet,
                    fallbackNonHiddenId = fallbackNonHiddenRead?.id
                )
            }
        }
        if (affectedComics.isNotEmpty()) {
            val snapshot = affectedComics.map { it.copy(isHidden = isHidden) }
            cloudSyncScope.launch {
                runCatching {
                    firestoreSyncRepository?.syncComicsHiddenStateToCloud(snapshot, isHidden)
                }
            }
        }
    }

    suspend fun syncHiddenPasswordHashToCloud(passwordHash: String): Result<Unit> = withContext(Dispatchers.IO) {
        val syncRepo = firestoreSyncRepository ?: return@withContext Result.success(Unit)
        syncRepo.syncHiddenPasswordHash(passwordHash)
    }

    suspend fun fetchCloudHiddenPasswordHashOnce(): String? = withContext(Dispatchers.IO) {
        val syncRepo = firestoreSyncRepository ?: return@withContext null
        val uid = syncRepo.currentUserId() ?: return@withContext null
        syncRepo.fetchHiddenPasswordHashOnce(uid).getOrNull()
    }

    /**
     * Frees local device memory for a downloaded comic while keeping its cloud title in the
     * catalog (if it came from Google Drive or a remote link), or deletes it if purely local.
     */
    suspend fun freeLocalStorageForComic(comic: ComicEntity) = withContext(Dispatchers.IO) {
        deleteLocalFileForComic(comic)
        val hasRemoteSource = !comic.remoteUrl.isNullOrBlank() || !comic.driveFileId.isNullOrBlank()
        if (hasRemoteSource) {
            comicDao.revertToCloudOnly(comic.id)
        } else {
            comicDao.deleteComicById(comic.id)
        }
    }

    private fun deleteLocalFileForComic(comic: ComicEntity) {
        if (comic.filePath.isBlank()) return
        val file = File(comic.filePath)
        archiveEngine.clearCbrCacheFor(file)
        if (file.exists() && file.canonicalPath.startsWith(archiveEngine.comicsDir.canonicalPath)) {
            file.delete()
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
        val tempFile = File(archiveEngine.comicsDir, "dl_${UUID.randomUUID()}.tmp")
        try {
            val serverFileName = downloadUrlToFileWithDriveFallback(
                rawUrl = url,
                destFile = tempFile,
                driveFileId = driveFileId,
                driveAccountEmail = _activeDriveAccountEmail.value,
                preferDriveAuth = !authorizationHeader.isNullOrBlank() || url.contains("googleapis.com", ignoreCase = true),
                explicitAuthHeader = authorizationHeader,
                onDownloadProgress = { downloaded, totalBytes ->
                    val progress = if (totalBytes > 0L) {
                        (downloaded.toFloat() / totalBytes.toFloat()).coerceIn(0f, 1f)
                    } else {
                        -1f
                    }
                    updateTransfer(
                        transferKey,
                        overrideTitle ?: fallbackTitle,
                        progress,
                        if (totalBytes > 0L) {
                            "${ComicMetadataParser.formatFileSize(downloaded)} / ${ComicMetadataParser.formatFileSize(totalBytes)}"
                        } else {
                            "Baixado ${ComicMetadataParser.formatFileSize(downloaded)}…"
                        }
                    )
                }
            )
            val resolvedFileName = serverFileName?.takeIf { it.isNotBlank() } ?: fallbackTitle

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
        applyExternalDestinationSync: Boolean = true,
        dedicatedParentFolder: String? = null,
        isHidden: Boolean = false
    ): SavedComicResult {
        // Strict binary magic-byte validation (blocks HTML, APK, DEX, EXE, scripts)
        val detected = archiveEngine.detectArchiveFormat(tempFile)
        val formatLabel = when (detected) {
            DetectedArchiveFormat.ZIP_CBZ -> "CBZ"
            DetectedArchiveFormat.RAR4_CBR -> "CBR"
            DetectedArchiveFormat.PDF -> "PDF"
            DetectedArchiveFormat.MOBI -> "MOBI"
            DetectedArchiveFormat.EPUB -> "EPUB"
            DetectedArchiveFormat.RAR5_UNSUPPORTED -> {
                tempFile.delete()
                throw ComicArchiveException("Este CBR/RAR usa RAR5 (não suportado). Use arquivos CBZ, CBR (RAR4), PDF, MOBI ou EPUB.")
            }
            DetectedArchiveFormat.UNKNOWN -> {
                tempFile.delete()
                throw ComicArchiveException("Download bloqueado por segurança: arquivo não é um CBZ, CBR, PDF, MOBI ou EPUB válido.")
            }
        }

        val parsed = ComicMetadataParser.parseFilename(originalFileName)
        val explicitFolderRaw = overrideSeries?.trim()?.takeIf { it.isNotBlank() }
        val explicitFolderSegments = explicitFolderRaw?.let {
            ComicMetadataParser.extractFolderPathSegments(it, parsed.seriesName)
        }.orEmpty()
        val explicitLeafFolder = explicitFolderSegments.lastOrNull()
        val finalSeries = explicitLeafFolder ?: parsed.seriesName
        val rawTitle = overrideTitle?.takeIf { it.isNotBlank() } ?: parsed.title
        val finalTitle = ComicMetadataParser.formatDisplayTitleForFolder(finalSeries, rawTitle)

        // 1. Place inside fuzzy-matched (or newly created) series folder on Android
        val (seriesDir, localFolderOutcome) = smartStorage.resolveAppSeriesFolder(
            comicsRoot = archiveEngine.comicsDir,
            seriesName = finalSeries,
            dedicatedParentFolder = dedicatedParentFolder
        )
        val ext = extensionForFormat(formatLabel)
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

        val normalizedSeries = when {
            !dedicatedParentFolder.isNullOrBlank() ->
                SmartFolderMatcher.sanitizeFolderName(finalSeries).ifBlank { SITE_DOWNLOADS_ROOT_FOLDER }
            !explicitLeafFolder.isNullOrBlank() -> explicitLeafFolder
            else -> ComicMetadataParser.extractCleanFolderName(finalTitle, finalSeries)
        }
        val entityFolderPath = when {
            !dedicatedParentFolder.isNullOrBlank() ->
                "${SmartFolderMatcher.sanitizeFolderName(dedicatedParentFolder)} / $normalizedSeries"
            explicitFolderSegments.size > 1 ->
                explicitFolderSegments.joinToString(" / ")
            else -> normalizedSeries
        }
        val entity = ComicEntity(
            title = finalTitle,
            seriesName = normalizedSeries,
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
            addedAt = System.currentTimeMillis(),
            folderPath = entityFolderPath,
            remoteUrl = resolvedDriveId?.let { "https://www.googleapis.com/drive/v3/files/$it?alt=media&supportsAllDrives=true" },
            thumbnailUrl = resolvedDriveId?.let { "https://drive.google.com/thumbnail?id=$it&sz=w400" },
            driveAccountEmail = if (resolvedDriveId != null) _activeDriveAccountEmail.value else null,
            isDriveAuthRequired = resolvedDriveId != null,
            isHidden = isHidden
        )
        val insertedId = comicDao.insertComic(entity)
        val savedEntity = entity.copy(id = insertedId)
        runCatching { firestoreSyncRepository?.syncComicToCloud(savedEntity, preferDirectCreate = true) }
        val folderSummary = summaryParts.joinToString(" • ")
        if (applyExternalDestinationSync && !isHidden) {
            DownloadNotificationHelper.notifyComicDownloaded(
                context = context,
                title = finalTitle,
                folderSummary = folderSummary
            )
        }
        return SavedComicResult(
            comic = savedEntity,
            folderSummary = folderSummary
        )
    }

    private fun resolveTreeRootFolderName(treeUri: Uri, rootDocId: String): String? {
        val docUri = runCatching { DocumentsContract.buildDocumentUriUsingTree(treeUri, rootDocId) }.getOrNull()
        val queried = docUri?.let { uri ->
            runCatching {
                context.contentResolver.query(
                    uri,
                    arrayOf(DocumentsContract.Document.COLUMN_DISPLAY_NAME),
                    null,
                    null,
                    null
                )?.use { cursor -> if (cursor.moveToFirst()) cursor.getString(0) else null }
            }.getOrNull()
        }
        return queried?.trim()?.takeIf { it.isNotBlank() }
            ?: rootDocId.substringAfterLast('/').substringAfterLast(':').trim().takeIf { it.isNotBlank() }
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
                    val nestedPath = if (currentFolderName.isNullOrBlank()) name else "$currentFolderName / $name"
                    collectComicDocsFromTree(
                        treeUri = treeUri,
                        parentDocId = docId,
                        currentFolderName = nestedPath,
                        results = results,
                        maxDepth = maxDepth - 1,
                        onFolderEntered = onFolderEntered
                    )
                } else {
                    val detectedFormat = ComicMetadataParser.extractFormatFromNameOrMime(name, mime)
                    if (detectedFormat != null) {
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
        return DriveLinkAndHtmlParser.extractDriveFolderRef(input)?.id
    }

    private fun extractDriveFileId(input: String): String? {
        DriveLinkAndHtmlParser.extractDriveFileRef(input)?.id?.let { return it }
        DriveLinkAndHtmlParser.extractDriveOpenRef(input)?.id?.let { return it }
        val trimmed = input.trim()
        val rawIdMatch = Regex("""^([a-zA-Z0-9_-]{20,60})$""").find(trimmed)
        return rawIdMatch?.groupValues?.get(1)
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

    suspend fun isLowBandwidthDownloadMode(): Boolean = runCatching {
        readerPreferences.settingsFlow.first().lowBandwidthDownloadMode
    }.getOrDefault(false)

    suspend fun findNextComicInSameFolder(currentComic: ComicEntity): ComicEntity? {
        val catalog = runCatching { allComicsFlow.first() }.getOrNull() ?: return null
        return findNextComicInSameFolder(currentComic, catalog)
    }

    companion object {
        const val SITE_DOWNLOADS_ROOT_FOLDER = "Downloads dos Sites"
        private val SAFE_DRIVE_ID_REGEX = Regex("^[a-zA-Z0-9_-]{10,80}$")

        /**
         * Finds the immediate next volume/issue inside the exact same folder as [currentComic]
         * (strictly preserving hidden vs. public isolation so hidden volumes never leak).
         */
        fun findNextComicInSameFolder(
            currentComic: ComicEntity,
            catalog: List<ComicEntity>
        ): ComicEntity? {
            if (catalog.isEmpty()) return null
            val currentSegments = ComicMetadataParser.extractFolderPathSegments(
                folderPath = currentComic.folderPath,
                fallbackSeries = currentComic.seriesName.ifBlank {
                    ComicMetadataParser.extractCleanFolderName(currentComic.title)
                }
            )
            val currentKey = currentSegments.joinToString("/").lowercase()
            if (currentKey.isBlank()) return null

            val siblings = catalog.filter { candidate ->
                candidate.isHidden == currentComic.isHidden &&
                    ComicMetadataParser.extractFolderPathSegments(
                        folderPath = candidate.folderPath,
                        fallbackSeries = candidate.seriesName.ifBlank {
                            ComicMetadataParser.extractCleanFolderName(candidate.title)
                        }
                    ).joinToString("/").equals(currentKey, ignoreCase = true)
            }
            if (siblings.size <= 1) return null

            val ordered = siblings.sortedWith { a, b ->
                val numA = ComicMetadataParser.extractSortableIssueNumber(a.title, a.volumeNumber)
                val numB = ComicMetadataParser.extractSortableIssueNumber(b.title, b.volumeNumber)
                val cmp = numA.compareTo(numB)
                if (cmp != 0) cmp else ComicMetadataParser.naturalCompare(a.title, b.title)
            }
            val currentIdx = ordered.indexOfFirst { it.id == currentComic.id }
            if (currentIdx < 0 || currentIdx + 1 >= ordered.size) return null
            return ordered[currentIdx + 1]
        }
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
