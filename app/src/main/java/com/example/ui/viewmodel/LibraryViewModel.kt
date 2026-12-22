package com.example.ui.viewmodel

import android.content.Context
import android.net.Uri
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.example.data.archive.ComicMetadataParser
import com.example.data.local.BuiltInRepositories
import com.example.data.local.ComicEntity
import com.example.data.local.ComicRepositorySource
import com.example.data.local.LastSectionSnapshot
import com.example.data.local.LastSectionSnapshotStore
import com.example.data.local.LibraryViewMode
import com.example.data.local.ReaderPreferences
import com.example.data.local.ReadingMode
import com.example.data.local.SnapshotComicItem
import com.example.data.repository.ActiveTransfer
import com.example.data.repository.ComicRepository
import com.example.data.repository.CoverCandidate
import com.example.data.repository.CoverEnrichmentProgress
import com.example.data.repository.DiscoveryRepository
import com.example.data.repository.NextVolumeResult
import com.example.data.repository.OnlineDownloadableComic
import com.example.data.repository.WebSiteDownloadRequest
import com.example.data.service.BackgroundImportService
import com.example.data.service.BackgroundImportTask
import com.example.ui.components.isLikelyBrokenDriveArchiveThumb
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.FlowPreview
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.conflate
import kotlinx.coroutines.flow.debounce
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.onStart
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import java.text.Normalizer
import java.util.concurrent.ConcurrentHashMap

enum class LibraryFilter(val labelPt: String) {
    ALL("Todos"),
    CLOUD_ONLY("Na Nuvem"),
    OFFLINE("Offline"),
    READING("Lendo"),
    FAVORITES("Favoritos"),
    COMPLETED("Concluídos")
}

enum class LibrarySort(val labelPt: String) {
    RECENT("Recentes"),
    TITLE("Título A–Z"),
    SERIES("Série / Pasta")
}

data class ComicFolderGroup(
    val folderName: String,
    val comics: List<ComicEntity>,
    val coverComic: ComicEntity,
    val totalCount: Int,
    val offlineCount: Int,
    val cloudCount: Int,
    val completedCount: Int,
    val averageProgress: Float,
    val issueRangeLabel: String = ""
)

data class ComicFranchiseFolder(
    val franchiseName: String,
    val subfolders: List<ComicFolderGroup>,
    val allComics: List<ComicEntity>,
    val coverComic: ComicEntity,
    val previewCovers: List<ComicEntity>,
    val totalCount: Int,
    val offlineCount: Int,
    val cloudCount: Int,
    val completedCount: Int,
    val averageProgress: Float
) {
    val hasMultipleSubfolders: Boolean
        get() = subfolders.size > 1
}

data class ComicFolderNode(
    val pathSegments: List<String>,
    val fullPathKey: String,
    val name: String,
    val subfolders: List<ComicFolderNode>,
    val directComics: List<ComicEntity>,
    val coverComic: ComicEntity,
    val totalCount: Int,
    val offlineCount: Int,
    val cloudCount: Int,
    val completedCount: Int,
    val averageProgress: Float,
    val latestTimestamp: Long = 0L,
    val issueRangeLabel: String = ""
) {
    val hasSubfolders: Boolean
        get() = subfolders.isNotEmpty()

    /**
     * Computed on demand (not stored on every ancestor node and excluded from data-class equality)
     * to prevent duplicating 5,000+ references across 1,400+ folders and deep-comparing them on recomposition.
     */
    val allComics: List<ComicEntity>
        get() {
            if (subfolders.isEmpty()) return directComics
            val out = ArrayList<ComicEntity>(totalCount)
            collectComicsInto(out)
            return out
        }

    val allComicIds: List<Long>
        get() {
            val out = ArrayList<Long>(totalCount)
            collectIdsInto(out)
            return out
        }

    fun isFullySelectedIn(selectedIds: Set<Long>): Boolean {
        if (selectedIds.isEmpty() || totalCount == 0) return false
        for (comic in directComics) {
            if (comic.id !in selectedIds) return false
        }
        for (sub in subfolders) {
            if (!sub.isFullySelectedIn(selectedIds)) return false
        }
        return true
    }

    private fun collectComicsInto(target: MutableList<ComicEntity>) {
        target.addAll(directComics)
        for (sub in subfolders) {
            sub.collectComicsInto(target)
        }
    }

    private fun collectIdsInto(target: MutableList<Long>) {
        for (comic in directComics) {
            target.add(comic.id)
        }
        for (sub in subfolders) {
            sub.collectIdsInto(target)
        }
    }
}

data class CoverSearchState(
    val comic: ComicEntity? = null,
    val query: String = "",
    val isLoading: Boolean = false,
    val candidates: List<CoverCandidate> = emptyList(),
    val error: String? = null
)

data class NextVolumeState(
    val comic: ComicEntity? = null,
    val isLoading: Boolean = false,
    val results: List<NextVolumeResult> = emptyList(),
    val error: String? = null
)

enum class LibrarySelectionActionMode(val labelPt: String) {
    DELETE("Apagar (App e Firebase)"),
    HIDE("Ocultar Visualização")
}

data class LibraryUiState(
    val isLibraryLoaded: Boolean = false,
    val allComics: List<ComicEntity> = emptyList(),
    val hiddenComics: List<ComicEntity> = emptyList(),
    val hiddenFolderNodes: List<ComicFolderNode> = emptyList(),
    val filteredComics: List<ComicEntity> = emptyList(),
    val folderGroups: List<ComicFolderGroup> = emptyList(),
    val franchiseFolders: List<ComicFranchiseFolder> = emptyList(),
    val rootFolderNodes: List<ComicFolderNode> = emptyList(),
    val currentFolderPath: List<String> = emptyList(),
    val activeFolderNode: ComicFolderNode? = null,
    val selectedFranchiseName: String? = null,
    val selectedFolderName: String? = null,
    val activeFranchiseFolder: ComicFranchiseFolder? = null,
    val activeFolderGroup: ComicFolderGroup? = null,
    val continueReadingComic: ComicEntity? = null,
    val nextFolderComicForContinue: ComicEntity? = null,
    val hiddenContinueReadingComic: ComicEntity? = null,
    val searchQuery: String = "",
    val isSimilarSearchResults: Boolean = false,
    val filter: LibraryFilter = LibraryFilter.ALL,
    val sort: LibrarySort = LibrarySort.RECENT,
    val groupBySeries: Boolean = true,
    val viewMode: LibraryViewMode = LibraryViewMode.GRID,
    val cloudOnlyCount: Int = 0,
    val offlineCount: Int = 0,
    val totalStorageBytes: Long = 0L,
    val cbrCacheBytes: Long = 0L,
    val activeTransfers: List<ActiveTransfer> = emptyList(),
    val repositories: List<ComicRepositorySource> = BuiltInRepositories.officialAndOpenSources,
    val coverSearch: CoverSearchState = CoverSearchState(),
    val nextVolumeSearch: NextVolumeState = NextVolumeState(),
    val editingComic: ComicEntity? = null,
    val snackbarMessage: String? = null,
    val cloudSyncStatus: String? = null,
    val isSyncingExistingComics: Boolean = false,
    val coverUpdateProgress: CoverEnrichmentProgress? = null,
    val selectionMode: LibrarySelectionActionMode? = null,
    val selectedComicIds: Set<Long> = emptySet(),
    val hasHiddenPassword: Boolean = false,
    val isHiddenFolderUnlocked: Boolean = false
)

@OptIn(FlowPreview::class)
class LibraryViewModel(
    private val comicRepository: ComicRepository,
    private val discoveryRepository: DiscoveryRepository,
    private val readerPreferences: ReaderPreferences,
    private val appContext: Context? = null,
    private val initialSnapshot: LastSectionSnapshot? = null
) : ViewModel() {

    private val searchQuery = MutableStateFlow("")
    /** Un-debounced live search text so OutlinedTextField never drops or resets keystrokes. */
    val searchInputText: StateFlow<String> = searchQuery.asStateFlow()

    private val folderScrollPositions = ConcurrentHashMap<String, Pair<Int, Int>>()

    fun saveFolderScrollPosition(folderKey: String, index: Int, offset: Int) {
        folderScrollPositions[folderKey] = index.coerceAtLeast(0) to offset.coerceAtLeast(0)
    }

    fun getFolderScrollPosition(folderKey: String): Pair<Int, Int>? =
        folderScrollPositions[folderKey]

    private val selectedFilter = MutableStateFlow(
        LibraryFilter.entries.firstOrNull { it.name == initialSnapshot?.libraryFilter } ?: LibraryFilter.ALL
    )
    private val selectedSort = MutableStateFlow(
        LibrarySort.entries.firstOrNull { it.name == initialSnapshot?.librarySort } ?: LibrarySort.RECENT
    )
    private val groupBySeries = MutableStateFlow(initialSnapshot?.groupBySeries ?: true)
    private val selectedFranchiseName = MutableStateFlow<String?>(null)
    private val selectedFolderName = MutableStateFlow<String?>(null)
    private val currentFolderPath = MutableStateFlow(initialSnapshot?.folderPath ?: emptyList())
    private val coverSearchState = MutableStateFlow(CoverSearchState())
    private val nextVolumeState = MutableStateFlow(NextVolumeState())
    private val editingComic = MutableStateFlow<ComicEntity?>(null)
    private val snackbarMessage = MutableStateFlow<String?>(null)
    private val cloudSyncStatus = MutableStateFlow<String?>(null)
    private val isSyncingExistingComics = MutableStateFlow(false)
    private val cbrCacheBytes = MutableStateFlow(0L)
    private val selectionActionMode = MutableStateFlow<LibrarySelectionActionMode?>(null)
    private val selectedComicIds = MutableStateFlow<Set<Long>>(emptySet())
    private val isHiddenFolderUnlocked = MutableStateFlow(false)
    private val optimisticDeletedIds = MutableStateFlow<Set<Long>>(emptySet())
    private val optimisticHiddenOverrides = MutableStateFlow<Map<Long, Boolean>>(emptyMap())

    @Volatile
    private var hasRoomCatalogEmitted = false

    private val asyncSnapshotState = MutableStateFlow<LibraryUiState?>(
        initialSnapshot?.let { runCatching { buildInitialUiState(it) }.getOrNull() }
    )

    private data class CachedComicNorm(
        val resolvedFolder: String,
        val displayTitle: String,
        val issueNum: Int,
        val pathSegments: List<String>
    )

    private val normalizationCache = HashMap<String, CachedComicNorm>(4096)

    private data class FolderNavState(
        val franchise: String?,
        val subfolder: String?,
        val path: List<String>
    )

    private data class FilterSortConfig(
        val query: String,
        val filter: LibraryFilter,
        val sort: LibrarySort,
        val groupBySeries: Boolean
    )

    private data class CollectionBaseData(
        val allComics: List<ComicEntity>,
        val hiddenComics: List<ComicEntity>,
        val hiddenFolderNodes: List<ComicFolderNode>,
        val folderById: Map<Long, String>,
        val issueNumById: Map<Long, Int>,
        val pathSegmentsById: Map<Long, List<String>>,
        val franchiseById: Map<Long, String>,
        val continueReadingComic: ComicEntity?,
        val nextFolderComicForContinue: ComicEntity?,
        val hiddenContinueReadingComic: ComicEntity?,
        val offlineCount: Int,
        val cloudOnlyCount: Int,
        val totalStorageBytes: Long
    )

    private data class OrganizedCatalogData(
        val base: CollectionBaseData,
        val filteredComics: List<ComicEntity>,
        val isSimilarSearchResults: Boolean,
        val folderGroups: List<ComicFolderGroup>,
        val franchiseFolders: List<ComicFranchiseFolder>,
        val rootFolderNodes: List<ComicFolderNode>,
        val filterConfig: FilterSortConfig
    )

    private val folderNavFlow = combine(
        selectedFranchiseName,
        selectedFolderName,
        currentFolderPath
    ) { franchise, subfolder, path -> FolderNavState(franchise, subfolder, path) }

    private val filterSortConfigFlow = combine(
        searchQuery.debounce { if (it.isBlank()) 0L else 180L }.distinctUntilChanged(),
        selectedFilter,
        selectedSort,
        groupBySeries
    ) { q, f, s, g -> FilterSortConfig(q, f, s, g) }

    private data class SyncUiStatus(
        val statusText: String?,
        val isSyncing: Boolean,
        val selectionMode: LibrarySelectionActionMode?,
        val selectedIds: Set<Long>,
        val hiddenUnlocked: Boolean
    )

    private val selectionUiFlow = combine(
        selectionActionMode,
        selectedComicIds,
        isHiddenFolderUnlocked
    ) { mode, ids, unlocked -> Triple(mode, ids, unlocked) }

    private val syncStatusFlow = combine(
        cloudSyncStatus,
        isSyncingExistingComics,
        selectionUiFlow
    ) { text, active, sel ->
        SyncUiStatus(
            statusText = text,
            isSyncing = active,
            selectionMode = sel.first,
            selectedIds = sel.second,
            hiddenUnlocked = sel.third
        )
    }

    private val sheetStateFlow = combine(
        coverSearchState,
        nextVolumeState,
        editingComic,
        snackbarMessage,
        syncStatusFlow
    ) { cover, next, edit, snack, sync -> SheetBundle(cover, next, edit, snack, sync) }

    private data class SheetBundle(
        val cover: CoverSearchState,
        val next: NextVolumeState,
        val edit: ComicEntity?,
        val snack: String?,
        val sync: SyncUiStatus
    )

    private data class ComputedCatalog(
        val allComics: List<ComicEntity> = emptyList(),
        val hiddenComics: List<ComicEntity> = emptyList(),
        val hiddenFolderNodes: List<ComicFolderNode> = emptyList(),
        val filteredComics: List<ComicEntity> = emptyList(),
        val folderGroups: List<ComicFolderGroup> = emptyList(),
        val franchiseFolders: List<ComicFranchiseFolder> = emptyList(),
        val rootFolderNodes: List<ComicFolderNode> = emptyList(),
        val currentFolderPath: List<String> = emptyList(),
        val activeFolderNode: ComicFolderNode? = null,
        val activeFranchiseFolder: ComicFranchiseFolder? = null,
        val activeFolderGroup: ComicFolderGroup? = null,
        val continueReadingComic: ComicEntity? = null,
        val nextFolderComicForContinue: ComicEntity? = null,
        val hiddenContinueReadingComic: ComicEntity? = null,
        val isSimilarSearchResults: Boolean = false,
        val queryConfig: FilterSortConfig = FilterSortConfig("", LibraryFilter.ALL, LibrarySort.RECENT, true),
        val cloudOnlyCount: Int = 0,
        val offlineCount: Int = 0,
        val totalStorageBytes: Long = 0L
    )

    // Stage 1: Folder-based organization with per-item regex memoization so 6,000+ comics reprocess in < 10ms.
    // Combines Room with synchronous optimistic hide/delete overrides so items vanish immediately on tap (0ms).
    private val collectionBaseFlow = combine(
        comicRepository.allComicsFlow.distinctUntilChanged(),
        optimisticDeletedIds,
        optimisticHiddenOverrides
    ) { rawComics, deletedIds, hiddenOverrides ->
        applyOptimisticOverrides(rawComics, deletedIds, hiddenOverrides)
    }
        .conflate()
        .map { rawComics ->
            hasRoomCatalogEmitted = true
            if (normalizationCache.size > 15_000) {
                normalizationCache.clear()
            }
            val hiddenComics = ArrayList<ComicEntity>()
            val visibleRawComics = ArrayList<ComicEntity>(rawComics.size)
            for (c in rawComics) {
                if (c.isHidden) hiddenComics.add(c) else visibleRawComics.add(c)
            }

            fun cachedNormalize(rawComic: ComicEntity): CachedComicNorm {
                val cacheKey = "${rawComic.title}|${rawComic.seriesName}|${rawComic.folderPath}|${rawComic.sourceLabel}|${rawComic.volumeNumber ?: -1}"
                normalizationCache[cacheKey]?.let { return it }
                val fromSite = isFromVisitedSite(rawComic)
                val resolvedFolder = if (fromSite) {
                    rawComic.folderPath.substringAfter(" / ").trim()
                        .ifBlank { ComicRepository.SITE_DOWNLOADS_ROOT_FOLDER }
                } else {
                    resolveFolderName(rawComic)
                }
                val displayTitle = ComicMetadataParser.formatDisplayTitleForFolder(
                    folderName = resolvedFolder,
                    rawTitle = rawComic.title
                )
                val issueNum = ComicMetadataParser.extractSortableIssueNumber(displayTitle, rawComic.volumeNumber)
                val fallback = rawComic.seriesName.ifBlank { resolvedFolder }
                val rawSegs = ComicMetadataParser.extractFolderPathSegments(
                    folderPath = rawComic.folderPath,
                    fallbackSeries = fallback
                )
                val finalSegments = if (fromSite) {
                    if (rawSegs.firstOrNull()?.equals(ComicRepository.SITE_DOWNLOADS_ROOT_FOLDER, ignoreCase = true) == true) {
                        rawSegs
                    } else {
                        listOf(ComicRepository.SITE_DOWNLOADS_ROOT_FOLDER) + rawSegs
                    }
                } else {
                    rawSegs.ifEmpty { listOf("Avulsos") }
                }
                return CachedComicNorm(resolvedFolder, displayTitle, issueNum, finalSegments).also {
                    normalizationCache[cacheKey] = it
                }
            }

            val hiddenPathSegmentsById = if (hiddenComics.isEmpty()) emptyMap() else HashMap<Long, List<String>>(hiddenComics.size)
            val hiddenIssueNumById = if (hiddenComics.isEmpty()) emptyMap() else HashMap<Long, Int>(hiddenComics.size)
            val normalizedHidden = if (hiddenComics.isEmpty()) {
                emptyList()
            } else {
                hiddenComics.map { rawComic ->
                    val norm = cachedNormalize(rawComic)
                    val comic = if (norm.displayTitle != rawComic.title) rawComic.copy(title = norm.displayTitle) else rawComic
                    (hiddenPathSegmentsById as HashMap)[comic.id] = norm.pathSegments
                    (hiddenIssueNumById as HashMap)[comic.id] = norm.issueNum
                    comic
                }
            }

            val normalizedComics = ArrayList<ComicEntity>(visibleRawComics.size)
            val folderById = HashMap<Long, String>(visibleRawComics.size)
            val issueNumById = HashMap<Long, Int>(visibleRawComics.size)
            val pathSegmentsById = HashMap<Long, List<String>>(visibleRawComics.size)
            val franchiseById = HashMap<Long, String>(visibleRawComics.size)

            var offlineCount = 0
            var totalStorage = 0L
            var firstUnreadOffline: ComicEntity? = null

            for (rawComic in visibleRawComics) {
                val norm = cachedNormalize(rawComic)
                val comic = if (norm.displayTitle != rawComic.title) {
                    rawComic.copy(title = norm.displayTitle)
                } else {
                    rawComic
                }
                normalizedComics.add(comic)
                folderById[comic.id] = norm.resolvedFolder
                issueNumById[comic.id] = norm.issueNum
                pathSegmentsById[comic.id] = norm.pathSegments
                franchiseById[comic.id] = norm.resolvedFolder

                if (!comic.isCloudOnly) {
                    offlineCount++
                    totalStorage += comic.fileSizeBytes
                    if (firstUnreadOffline == null && !comic.isCompleted) {
                        firstUnreadOffline = comic
                    }
                }
            }

            val publicContinueComic = selectPublicContinueReadingComic(
                visibleComics = normalizedComics,
                fallbackUnreadOffline = firstUnreadOffline
            )
            val nextFolderComic = publicContinueComic?.let { current ->
                ComicRepository.findNextComicInSameFolder(current, normalizedComics)
            }
            val hiddenContinueComic = selectHiddenContinueReadingComic(normalizedHidden)

            val hiddenFolderNodes = if (normalizedHidden.isEmpty()) {
                emptyList()
            } else {
                buildFolderTree(
                    comics = normalizedHidden,
                    sort = LibrarySort.TITLE,
                    precomputedIssueNums = hiddenIssueNumById,
                    precomputedPathSegments = hiddenPathSegmentsById
                )
            }

            CollectionBaseData(
                allComics = normalizedComics,
                hiddenComics = normalizedHidden,
                hiddenFolderNodes = hiddenFolderNodes,
                folderById = folderById,
                issueNumById = issueNumById,
                pathSegmentsById = pathSegmentsById,
                franchiseById = franchiseById,
                continueReadingComic = publicContinueComic,
                nextFolderComicForContinue = nextFolderComic,
                hiddenContinueReadingComic = hiddenContinueComic,
                offlineCount = offlineCount,
                cloudOnlyCount = normalizedComics.size - offlineCount,
                totalStorageBytes = totalStorage
            )
        }
        .flowOn(Dispatchers.Default)

    // Stage 2: Filtering, sorting, and franchise consolidation run off Main thread ONLY when comics/filter/sort change.
    private val organizedCatalogFlow = combine(
        collectionBaseFlow,
        filterSortConfigFlow
    ) { base, cfg ->
        val comics = base.allComics
        val query = cfg.query.trim().lowercase()

        fun cachedFolderName(comic: ComicEntity): String =
            base.folderById[comic.id] ?: resolveFolderName(comic)

        fun resolvedIssueNumber(comic: ComicEntity): Int =
            base.issueNumById[comic.id] ?: Int.MAX_VALUE

        fun compareIssuesAscending(a: ComicEntity, b: ComicEntity): Int {
            val numA = resolvedIssueNumber(a)
            val numB = resolvedIssueNumber(b)
            val cmpNum = numA.compareTo(numB)
            return if (cmpNum != 0) cmpNum else ComicMetadataParser.naturalCompare(a.title, b.title)
        }

        val filterMatched = if (cfg.filter == LibraryFilter.ALL) {
            comics
        } else {
            comics.filter { comic ->
                when (cfg.filter) {
                    LibraryFilter.ALL -> true
                    LibraryFilter.CLOUD_ONLY -> comic.isCloudOnly
                    LibraryFilter.OFFLINE -> !comic.isCloudOnly
                    LibraryFilter.READING -> !comic.isCompleted && (comic.currentPage > 0 || comic.lastReadAt != null)
                    LibraryFilter.FAVORITES -> comic.isFavorite
                    LibraryFilter.COMPLETED -> comic.isCompleted
                }
            }
        }

        val (filteredUnsorted, usedSimilarFallback) = if (query.isBlank()) {
            filterMatched to false
        } else {
            val primarySearch = searchComicsWithFuzzyFallback(
                comics = filterMatched,
                rawQuery = cfg.query,
                folderById = base.folderById,
                franchiseById = base.franchiseById
            )
            // If active chip filter hid matches, broaden similar fallback to the full visible shelf
            if (primarySearch.first.isEmpty() && cfg.filter != LibraryFilter.ALL) {
                searchComicsWithFuzzyFallback(
                    comics = comics,
                    rawQuery = cfg.query,
                    folderById = base.folderById,
                    franchiseById = base.franchiseById
                )
            } else {
                primarySearch
            }
        }

        // Preserve similarity ranking when fuzzy fallback matched; otherwise apply user sort
        val filtered = when {
            usedSimilarFallback -> filteredUnsorted
            cfg.groupBySeries && query.isBlank() -> filteredUnsorted
            else -> when (cfg.sort) {
                LibrarySort.RECENT -> filteredUnsorted.sortedByDescending { it.lastReadAt ?: it.addedAt }
                LibrarySort.TITLE -> filteredUnsorted.sortedWith { a, b -> ComicMetadataParser.naturalCompare(a.title, b.title) }
                LibrarySort.SERIES -> filteredUnsorted.sortedWith(
                    Comparator { a, b ->
                        val cmpFolder = ComicMetadataParser.naturalCompare(cachedFolderName(a), cachedFolderName(b))
                        if (cmpFolder != 0) return@Comparator cmpFolder
                        compareIssuesAscending(a, b)
                    }
                )
            }
        }

        val rootFolderNodes = if (cfg.groupBySeries) {
            buildFolderTree(
                comics = filtered,
                sort = cfg.sort,
                precomputedIssueNums = base.issueNumById,
                precomputedPathSegments = base.pathSegmentsById
            )
        } else {
            emptyList()
        }

        OrganizedCatalogData(
            base = base,
            filteredComics = filtered,
            isSimilarSearchResults = usedSimilarFallback,
            folderGroups = emptyList(),
            franchiseFolders = emptyList(),
            rootFolderNodes = rootFolderNodes,
            filterConfig = cfg
        )
    }.flowOn(Dispatchers.Default)

    // Stage 3: Instant (<1ms) folder open / close lookup — zero recomputation of regex or sorting!
    private val catalogFlow = combine(
        organizedCatalogFlow,
        folderNavFlow
    ) { org, nav ->
        val activeFranchiseFolder = nav.franchise?.let { selectedKey ->
            org.franchiseFolders.firstOrNull { it.franchiseName.equals(selectedKey, ignoreCase = true) }
        }
        val activeFolderGroup = nav.subfolder?.let { subKey ->
            activeFranchiseFolder?.subfolders?.firstOrNull { it.folderName.equals(subKey, ignoreCase = true) }
                ?: org.folderGroups.firstOrNull { it.folderName.equals(subKey, ignoreCase = true) }
        }

        val resolvedActiveNode = resolveFolderNodeByPath(org.rootFolderNodes, nav.path)
        val resolvedPath = resolvedActiveNode?.pathSegments ?: emptyList()

        ComputedCatalog(
            allComics = org.base.allComics,
            hiddenComics = org.base.hiddenComics,
            hiddenFolderNodes = org.base.hiddenFolderNodes,
            filteredComics = org.filteredComics,
            folderGroups = org.folderGroups,
            franchiseFolders = org.franchiseFolders,
            rootFolderNodes = org.rootFolderNodes,
            currentFolderPath = resolvedPath,
            activeFolderNode = resolvedActiveNode,
            activeFranchiseFolder = activeFranchiseFolder,
            activeFolderGroup = activeFolderGroup,
            continueReadingComic = org.base.continueReadingComic,
            nextFolderComicForContinue = org.base.nextFolderComicForContinue,
            hiddenContinueReadingComic = org.base.hiddenContinueReadingComic,
            isSimilarSearchResults = org.isSimilarSearchResults,
            queryConfig = org.filterConfig,
            cloudOnlyCount = org.base.cloudOnlyCount,
            offlineCount = org.base.offlineCount,
            totalStorageBytes = org.base.totalStorageBytes
        )
    }

    private val liveRoomUiStateFlow = combine(
        catalogFlow,
        comicRepository.activeTransfers,
        sheetStateFlow,
        readerPreferences.settingsFlow,
        cbrCacheBytes
    ) { catalog, transfers, sheets, settings, cacheBytes ->
        val validSelectionIds = if (sheets.sync.selectionMode != null && sheets.sync.selectedIds.isNotEmpty()) {
            val allVisibleIds = HashSet<Long>(catalog.allComics.size)
            for (c in catalog.allComics) allVisibleIds.add(c.id)
            sheets.sync.selectedIds.filterTo(HashSet()) { it in allVisibleIds }
        } else emptySet()

        LibraryUiState(
            isLibraryLoaded = true,
            allComics = catalog.allComics,
            hiddenComics = catalog.hiddenComics,
            hiddenFolderNodes = catalog.hiddenFolderNodes,
            filteredComics = catalog.filteredComics,
            folderGroups = catalog.folderGroups,
            franchiseFolders = catalog.franchiseFolders,
            rootFolderNodes = catalog.rootFolderNodes,
            currentFolderPath = catalog.currentFolderPath,
            activeFolderNode = catalog.activeFolderNode,
            selectedFranchiseName = catalog.activeFranchiseFolder?.franchiseName,
            selectedFolderName = catalog.activeFolderGroup?.folderName,
            activeFranchiseFolder = catalog.activeFranchiseFolder,
            activeFolderGroup = catalog.activeFolderGroup,
            continueReadingComic = catalog.continueReadingComic,
            nextFolderComicForContinue = catalog.nextFolderComicForContinue,
            hiddenContinueReadingComic = catalog.hiddenContinueReadingComic,
            searchQuery = catalog.queryConfig.query,
            isSimilarSearchResults = catalog.isSimilarSearchResults,
            filter = catalog.queryConfig.filter,
            sort = catalog.queryConfig.sort,
            groupBySeries = catalog.queryConfig.groupBySeries,
            viewMode = settings.libraryViewMode,
            cloudOnlyCount = catalog.cloudOnlyCount,
            offlineCount = catalog.offlineCount,
            totalStorageBytes = catalog.totalStorageBytes,
            cbrCacheBytes = cacheBytes,
            activeTransfers = transfers.values.toList(),
            repositories = BuiltInRepositories.downloadableSites + BuiltInRepositories.onlineReadingSources + settings.customRepositories,
            coverSearch = sheets.cover,
            nextVolumeSearch = sheets.next,
            editingComic = sheets.edit,
            snackbarMessage = sheets.snack,
            cloudSyncStatus = sheets.sync.statusText,
            isSyncingExistingComics = sheets.sync.isSyncing,
            coverUpdateProgress = null,
            selectionMode = sheets.sync.selectionMode,
            selectedComicIds = validSelectionIds,
            hasHiddenPassword = settings.hasHiddenPassword,
            isHiddenFolderUnlocked = sheets.sync.hiddenUnlocked
        )
    }

    // Emits the compact offline snapshot IMMEDIATELY on cold start (< 10ms) and seamlessly replaces
    // it with live Room data the moment SQLite finishes — zero blank screen, zero UI freeze.
    val uiState: StateFlow<LibraryUiState> = combine(
        liveRoomUiStateFlow.map<LibraryUiState, LibraryUiState?> { it }.onStart { emit(null) },
        asyncSnapshotState
    ) { live, snapshotUi ->
        live ?: snapshotUi ?: LibraryUiState(isLibraryLoaded = false)
    }
        .conflate()
        .flowOn(Dispatchers.Default)
        .stateIn(
            scope = viewModelScope,
            started = SharingStarted.Eagerly,
            initialValue = asyncSnapshotState.value ?: LibraryUiState(isLibraryLoaded = false)
        )

    // IMPORTANT: Keep init AFTER uiState & all flow properties so launched coroutines never observe uninitialized null flows.
    init {
        if (initialSnapshot == null) {
            // Restore compact disk snapshot & last saved shelf section asynchronously off Main Thread
            viewModelScope.launch(Dispatchers.IO) {
                runCatching {
                    val diskSnap = appContext?.let { LastSectionSnapshotStore.readCachedOrLoad(it) }
                    if (diskSnap != null) {
                        if (!hasRoomCatalogEmitted) {
                            asyncSnapshotState.value = buildInitialUiState(diskSnap)
                        }
                        selectedFilter.value = LibraryFilter.entries.firstOrNull { it.name == diskSnap.libraryFilter }
                            ?: LibraryFilter.ALL
                        selectedSort.value = LibrarySort.entries.firstOrNull { it.name == diskSnap.librarySort }
                            ?: LibrarySort.RECENT
                        groupBySeries.value = diskSnap.groupBySeries
                        if (diskSnap.folderPath.isNotEmpty() && currentFolderPath.value.isEmpty()) {
                            currentFolderPath.value = diskSnap.folderPath
                        }
                    } else {
                        val saved = readerPreferences.settingsFlow.first()
                        selectedFilter.value = LibraryFilter.entries.firstOrNull { it.name == saved.lastLibraryFilter }
                            ?: LibraryFilter.ALL
                        selectedSort.value = LibrarySort.entries.firstOrNull { it.name == saved.lastLibrarySort }
                            ?: LibrarySort.RECENT
                        groupBySeries.value = saved.lastLibraryGroupBySeries
                        if (saved.lastLibraryFolderPath.isNotEmpty() && currentFolderPath.value.isEmpty()) {
                            currentFolderPath.value = saved.lastLibraryFolderPath
                        }
                    }
                }
            }
        }

        // Silently persist a tiny (<20 KB) gzipped snapshot of the current shelf section off Main Thread.
        // Observes ONLY catalogFlow + settings (NEVER activeTransfers/snackbars!) so downloads never churn disk IO.
        if (appContext != null) {
            viewModelScope.launch(Dispatchers.IO) {
                try {
                    var lastSavedSignature = ""
                    var hasWrittenOnce = false
                    combine(
                        catalogFlow,
                        readerPreferences.settingsFlow
                            .map { listOf(it.lastActiveTabRoute, it.darkTheme.toString(), it.hasHiddenPassword.toString(), it.libraryViewMode.name) }
                            .distinctUntilChanged(),
                        BackgroundImportService.progress.map { it != null }.distinctUntilChanged()
                    ) { catalog, meta, isImporting ->
                        Triple(catalog, meta, isImporting)
                    }
                        .debounce { if (hasWrittenOnce) 1_800L else 350L }
                        .collectLatest { (catalog, meta, isImporting) ->
                            if (!hasRoomCatalogEmitted || isImporting) return@collectLatest
                            hasWrittenOnce = true
                            val viewModeName = meta[3]
                            val signature = buildString {
                                append(meta[0]).append('|')
                                append(meta[1]).append('|')
                                append(meta[2]).append('|')
                                append(viewModeName).append('|')
                                append(catalog.queryConfig.filter.name).append('|')
                                append(catalog.queryConfig.sort.name).append('|')
                                append(catalog.queryConfig.groupBySeries).append('|')
                                append(catalog.currentFolderPath.joinToString("/")).append('|')
                                append(catalog.allComics.size).append('|')
                                append(catalog.offlineCount).append('|')
                                append(catalog.continueReadingComic?.id ?: -1L).append('|')
                                var acc = 17L
                                val sampleStep = (catalog.allComics.size / 256).coerceAtLeast(1)
                                var i = 0
                                while (i < catalog.allComics.size) {
                                    val c = catalog.allComics[i]
                                    acc = acc * 31L + c.id
                                    acc = acc * 31L + c.currentPage
                                    acc = acc * 31L + (if (c.isDownloaded) 1 else 0)
                                    acc = acc * 31L + (c.coverPath?.hashCode() ?: 0)
                                    acc = acc * 31L + c.folderPath.hashCode()
                                    i += sampleStep
                                }
                                append(acc)
                            }
                            if (signature == lastSavedSignature) return@collectLatest
                            lastSavedSignature = signature

                            val prioritized = ArrayList<ComicEntity>(LastSectionSnapshot.MAX_SNAPSHOT_COMICS)
                            catalog.activeFolderNode?.let { active ->
                                prioritized.addAll(active.directComics.take(180))
                                for (sub in active.subfolders.take(100)) {
                                    prioritized.add(sub.coverComic)
                                }
                            }
                            for (root in catalog.rootFolderNodes.take(80)) {
                                prioritized.add(root.coverComic)
                            }
                            val compactItems = LastSectionSnapshotStore.selectCompactSnapshotComics(
                                allComics = catalog.allComics,
                                prioritizedComics = prioritized,
                                continueReadingComic = catalog.continueReadingComic
                            )
                            val snapshot = LastSectionSnapshot(
                                version = LastSectionSnapshot.SNAPSHOT_VERSION,
                                savedAtMs = System.currentTimeMillis(),
                                lastActiveTabRoute = meta[0],
                                darkTheme = meta[1].toBoolean(),
                                libraryFilter = catalog.queryConfig.filter.name,
                                librarySort = catalog.queryConfig.sort.name,
                                groupBySeries = catalog.queryConfig.groupBySeries,
                                viewMode = viewModeName,
                                folderPath = catalog.currentFolderPath,
                                hasHiddenPassword = meta[2].toBoolean(),
                                continueReadingComicId = catalog.continueReadingComic?.id,
                                totalCatalogCount = catalog.allComics.size,
                                totalOfflineCount = catalog.offlineCount,
                                totalCloudCount = catalog.cloudOnlyCount,
                                totalStorageBytes = catalog.totalStorageBytes,
                                comics = compactItems
                            )
                            LastSectionSnapshotStore.writeAtomic(appContext, snapshot)
                        }
                } catch (ce: CancellationException) {
                    throw ce
                } catch (_: Throwable) {
                    // Snapshot persistence is best-effort and must never crash the app
                }
            }
        }

        // Quietly extract covers ONLY for locally downloaded offline comics missing a cover file.
        // Never churn Room or spam progress banners for cloud-only items.
        viewModelScope.launch {
            try {
                comicRepository.allComicsFlow
                    .map { list ->
                        list.count { comic ->
                            !comic.isHidden &&
                                !comic.isCloudOnly &&
                                comic.coverPath.isNullOrBlank() &&
                                comic.filePath.isNotBlank()
                        }
                    }
                    .distinctUntilChanged()
                    .debounce(1_500L)
                    .flowOn(Dispatchers.Default)
                    .collectLatest { missingOfflineCount ->
                        if (missingOfflineCount > 0) {
                            runCatching {
                                comicRepository.extractMissingOfflineCoversQuietly(maxPerPass = 12)
                            }
                        }
                    }
            } catch (ce: CancellationException) {
                throw ce
            } catch (_: Throwable) {
                // Best-effort offline cover extraction
            }
        }
    }

    private fun buildFranchiseFolders(
        subfolders: List<ComicFolderGroup>,
        sort: LibrarySort
    ): List<ComicFranchiseFolder> = Companion.buildFranchiseFolders(subfolders, sort)

    private fun ComicEntity.hasUsableCover(): Boolean = Companion.hasUsableCover(this)
    private fun resolveFolderName(comic: ComicEntity): String {
        val fallback = comic.seriesName.ifBlank {
            ComicMetadataParser.extractCleanFolderName(comic.title)
        }
        return ComicMetadataParser.extractContainingFolderName(
            folderPath = comic.folderPath,
            fallbackSeries = fallback
        )
    }

    fun onSearchChange(value: String) {
        searchQuery.value = value
    }

    fun onFilterChange(filter: LibraryFilter) {
        selectedFilter.value = filter
        viewModelScope.launch { readerPreferences.setLastLibraryFilter(filter.name) }
    }

    fun onSortChange(sort: LibrarySort) {
        selectedSort.value = sort
        viewModelScope.launch { readerPreferences.setLastLibrarySort(sort.name) }
    }

    fun toggleGroupBySeries() {
        val next = !groupBySeries.value
        groupBySeries.value = next
        if (!next) {
            selectedFranchiseName.value = null
            selectedFolderName.value = null
            currentFolderPath.value = emptyList()
            viewModelScope.launch { readerPreferences.setLastLibraryFolderPath(emptyList()) }
        }
        viewModelScope.launch { readerPreferences.setLastLibraryGroupBySeries(next) }
    }

    fun setViewMode(mode: LibraryViewMode) {
        viewModelScope.launch {
            readerPreferences.setLibraryViewMode(mode)
        }
    }

    fun toggleViewMode() {
        val next = if (uiState.value.viewMode == LibraryViewMode.GRID) {
            LibraryViewMode.LIST
        } else {
            LibraryViewMode.GRID
        }
        setViewMode(next)
    }

    fun refreshCbrCacheSize() {
        viewModelScope.launch {
            cbrCacheBytes.value = withContext(Dispatchers.IO) {
                comicRepository.archiveEngine.getCbrCacheSizeBytes()
            }
        }
    }

    fun openFolderNode(node: ComicFolderNode) {
        currentFolderPath.value = node.pathSegments
        viewModelScope.launch { readerPreferences.setLastLibraryFolderPath(node.pathSegments) }
    }

    fun navigateToFolderDepth(depth: Int) {
        val nextPath = if (depth <= 0) emptyList() else currentFolderPath.value.take(depth)
        currentFolderPath.value = nextPath
        viewModelScope.launch { readerPreferences.setLastLibraryFolderPath(nextPath) }
    }

    fun openFranchiseFolder(franchise: ComicFranchiseFolder) {
        selectedFranchiseName.value = franchise.franchiseName
        selectedFolderName.value = if (franchise.hasMultipleSubfolders) {
            null
        } else {
            franchise.subfolders.firstOrNull()?.folderName
        }
    }

    fun openSubfolder(folderName: String) {
        selectedFolderName.value = folderName
    }

    fun openFolder(folderName: String) {
        selectedFolderName.value = folderName
    }

    fun navigateFolderBack() {
        if (currentFolderPath.value.isNotEmpty()) {
            val nextPath = currentFolderPath.value.dropLast(1)
            currentFolderPath.value = nextPath
            viewModelScope.launch { readerPreferences.setLastLibraryFolderPath(nextPath) }
            return
        }
        val activeFranchise = uiState.value.activeFranchiseFolder
        if (selectedFolderName.value != null && activeFranchise?.hasMultipleSubfolders == true) {
            selectedFolderName.value = null
        } else {
            selectedFolderName.value = null
            selectedFranchiseName.value = null
        }
    }

    fun returnToFranchiseRoot() {
        selectedFolderName.value = null
        val nextPath = currentFolderPath.value.take(1)
        currentFolderPath.value = nextPath
        viewModelScope.launch { readerPreferences.setLastLibraryFolderPath(nextPath) }
    }

    fun closeFolder() {
        selectedFolderName.value = null
        selectedFranchiseName.value = null
        currentFolderPath.value = emptyList()
        viewModelScope.launch { readerPreferences.setLastLibraryFolderPath(emptyList()) }
    }

    fun setCloudSyncStatus(status: String?) {
        cloudSyncStatus.value = status
    }

    fun setSyncingExistingComics(active: Boolean) {
        isSyncingExistingComics.value = active
    }

    fun showMessage(message: String) {
        snackbarMessage.value = message
    }

    fun downloadComicOfflineInBackground(context: Context, comic: ComicEntity) {
        if (!comic.isCloudOnly) return
        BackgroundImportService.enqueue(
            context = context,
            task = BackgroundImportTask.DownloadOrUnpackCloudComic(
                comicId = comic.id,
                comicTitle = comic.title,
                openWhenReady = false,
                isPrivate = comic.isHidden
            )
        )
        snackbarMessage.value = "Baixando próximo volume \"${comic.title}\" em 2º plano…"
    }

    fun clearSnackbar() {
        snackbarMessage.value = null
    }

    fun importUris(uris: List<Uri>, sourceLabel: String = "Google Drive / Local") {
        if (uris.isEmpty()) return
        viewModelScope.launch {
            var successCount = 0
            var lastSummary: String? = null
            var lastError: String? = null
            for (uri in uris) {
                val res = comicRepository.importFromUri(uri, sourceLabel)
                res.onSuccess { saved ->
                    successCount++
                    lastSummary = saved.folderSummary
                }.onFailure { err ->
                    lastError = err.message
                }
            }
            snackbarMessage.value = when {
                successCount > 1 -> "$successCount quadrinhos importados e organizados por série!"
                successCount == 1 -> "Importado! ${lastSummary.orEmpty()}"
                else -> lastError ?: "Não foi possível importar o arquivo selecionado."
            }
        }
    }

    fun importSingleExternalUri(uri: Uri, onImportedOpen: (Long) -> Unit) {
        viewModelScope.launch {
            val res = comicRepository.importFromUriWithUnpack(uri, sourceLabel = "Arquivo Externo")
            res.onSuccess { count ->
                val latest = comicRepository.allComicsFlow.first()
                    .filter { !it.isHidden && !it.isCloudOnly }
                    .maxByOrNull { it.addedAt }
                if (latest != null) {
                    snackbarMessage.value = if (count > 1) {
                        "Pacote descompactado: $count HQs importadas! Abrindo ${latest.title}"
                    } else {
                        "Abrindo ${latest.title}"
                    }
                    onImportedOpen(latest.id)
                }
            }.onFailure { err ->
                snackbarMessage.value = err.message ?: "Erro ao abrir arquivo CBR/CBZ/PDF/MOBI/EPUB/ZIP."
            }
        }
    }

    fun downloadDirectSafeUrl(url: String, seriesHint: String? = null) {
        viewModelScope.launch {
            snackbarMessage.value = "Baixando e verificando arquivo com segurança…"
            val res = comicRepository.downloadDirectSafeArchiveUrl(url, seriesHint)
            res.onSuccess { saved ->
                snackbarMessage.value = "\"${saved.comic.title}\" salvo! ${saved.folderSummary}"
            }.onFailure { err ->
                snackbarMessage.value = err.message ?: "Download bloqueado ou link inválido."
            }
        }
    }

    fun downloadFromVisitedSite(context: Context, request: WebSiteDownloadRequest) {
        BackgroundImportService.enqueue(
            context = context,
            task = BackgroundImportTask.DownloadVisitedSiteUrl(request)
        )
        snackbarMessage.value = "Baixando de \"${request.siteName}\" direto para pasta ${ComicRepository.SITE_DOWNLOADS_ROOT_FOLDER}!"
    }

    fun toggleFavorite(comic: ComicEntity) {
        viewModelScope.launch {
            comicRepository.toggleFavorite(comic)
        }
    }

    fun openEditComic(comic: ComicEntity) {
        editingComic.value = comic
    }

    fun dismissEditComic() {
        editingComic.value = null
    }

    fun saveComicMetadata(
        comic: ComicEntity,
        title: String,
        seriesName: String,
        volumeNumber: Int?,
        author: String,
        readingMode: ReadingMode
    ) {
        viewModelScope.launch {
            comicRepository.updateComicMetadata(comic, title, seriesName, volumeNumber, author, readingMode)
            editingComic.value = null
            snackbarMessage.value = "Detalhes atualizados."
        }
    }

    fun deleteComic(comic: ComicEntity) {
        val targetSet = setOf(comic.id)
        // Instant 0ms UI removal + trace wipe before Room/IO even start
        optimisticDeletedIds.update { it + targetSet }
        selectedComicIds.update { it - targetSet }
        clearTransientUiTracesForHiddenIds(targetSet)
        com.example.data.local.HiddenVaultGuard.forgetDeletedComics(appContext, listOf(comic), extraIds = targetSet)
        runCatching { com.example.data.local.LastSectionSnapshotStore.purgeHiddenIds(appContext, targetSet) }
        com.example.data.repository.DownloadHistoryManager.purgeHiddenComics(
            hiddenComicIds = targetSet,
            hiddenTitles = setOf(comic.title),
            context = appContext
        )
        BackgroundImportService.dismissHiddenTraces(appContext, targetSet)
        snackbarMessage.value = "\"${comic.title}\" apagado do app e do Firebase (Google Drive mantido intacto)."
        viewModelScope.launch {
            comicRepository.deleteComicsFromAppAndFirebase(listOf(comic))
            withTimeoutOrNull(2_000L) {
                comicRepository.allComicsFlow.first { list -> list.none { it.id in targetSet } }
            }
            optimisticDeletedIds.update { it - targetSet }
        }
    }

    // --- In-place Multi-Selection (Delete from App+Firebase or Hide into Protected Folder) ---

    fun startSelectionMode(mode: LibrarySelectionActionMode) {
        // Deliberately preserves open folder, filters, sort, and LazyVerticalGrid scroll position.
        selectionActionMode.value = mode
    }

    fun switchSelectionMode(mode: LibrarySelectionActionMode) {
        selectionActionMode.value = mode
    }

    fun cancelSelectionMode() {
        selectionActionMode.value = null
        selectedComicIds.value = emptySet()
    }

    fun toggleComicSelection(comicId: Long) {
        selectedComicIds.update { current ->
            if (comicId in current) current - comicId else current + comicId
        }
    }

    fun toggleFolderSelection(comicIds: List<Long>) {
        if (comicIds.isEmpty()) return
        selectedComicIds.update { current ->
            val allAlreadySelected = comicIds.all { it in current }
            if (allAlreadySelected) {
                current - comicIds.toSet()
            } else {
                current + comicIds
            }
        }
    }

    fun selectAllVisibleInCurrentView() {
        val state = uiState.value
        val currentComics = when {
            state.groupBySeries && state.activeFolderNode != null -> state.activeFolderNode.allComics
            state.groupBySeries && state.rootFolderNodes.isNotEmpty() -> state.rootFolderNodes.flatMap { it.allComics }
            state.groupBySeries && state.activeFolderGroup != null -> state.activeFolderGroup.comics
            state.groupBySeries && state.activeFranchiseFolder != null && state.activeFranchiseFolder.hasMultipleSubfolders ->
                state.activeFranchiseFolder.allComics
            state.groupBySeries && state.franchiseFolders.isNotEmpty() ->
                state.franchiseFolders.flatMap { it.allComics }
            else -> state.filteredComics
        }
        val visibleIds = currentComics.map { it.id }.toSet()
        if (visibleIds.isEmpty()) return
        selectedComicIds.update { current ->
            if (visibleIds.all { it in current }) {
                current - visibleIds
            } else {
                current + visibleIds
            }
        }
    }

    fun confirmDeleteSelectedFromAppAndFirebase() {
        val targetIds = selectedComicIds.value
        if (targetIds.isEmpty()) return
        val targets = uiState.value.allComics.filter { it.id in targetIds }
        if (targets.isEmpty()) return
        val targetSet = targets.map { it.id }.toSet()
        // Instant 0ms UI removal + exit selection mode + wipe every visible trace
        optimisticDeletedIds.update { it + targetSet }
        selectionActionMode.value = null
        selectedComicIds.value = emptySet()
        clearTransientUiTracesForHiddenIds(targetSet)
        com.example.data.local.HiddenVaultGuard.forgetDeletedComics(appContext, targets, extraIds = targetSet)
        runCatching { com.example.data.local.LastSectionSnapshotStore.purgeHiddenIds(appContext, targetSet) }
        com.example.data.repository.DownloadHistoryManager.purgeHiddenComics(
            hiddenComicIds = targetSet,
            hiddenTitles = targets.map { it.title }.toSet(),
            context = appContext
        )
        BackgroundImportService.dismissHiddenTraces(appContext, targetSet)
        snackbarMessage.value = "${targets.size} item(ns) apagado(s) do app e do Firebase (Google Drive intacto)."
        viewModelScope.launch {
            comicRepository.deleteComicsFromAppAndFirebase(targets)
            withTimeoutOrNull(2_000L) {
                comicRepository.allComicsFlow.first { list -> list.none { it.id in targetSet } }
            }
            optimisticDeletedIds.update { it - targetSet }
        }
    }

    fun confirmHideSelected() {
        val targetIds = selectedComicIds.value.toList()
        if (targetIds.isEmpty()) return
        val targetSet = targetIds.toSet()
        val targetComics = uiState.value.allComics.filter { it.id in targetSet }
        val targetTitles = targetComics.map { it.title }.toSet()
        // Instant 0ms UI removal + persistent vault lock + wipe selection, open sheets, downloads, notifications, and snapshot traces
        optimisticHiddenOverrides.update { current -> current + targetIds.associateWith { true } }
        selectionActionMode.value = null
        selectedComicIds.value = emptySet()
        clearTransientUiTracesForHiddenIds(targetSet)
        com.example.data.local.HiddenVaultGuard.markComicsHidden(
            context = appContext,
            comics = targetComics,
            extraIds = targetSet,
            commitSync = false
        )
        runCatching { com.example.data.local.LastSectionSnapshotStore.purgeHiddenIds(appContext, targetSet) }
        com.example.data.repository.DownloadHistoryManager.purgeHiddenComics(
            hiddenComicIds = targetSet,
            hiddenTitles = targetTitles,
            context = appContext
        )
        BackgroundImportService.dismissHiddenTraces(appContext, targetSet)
        snackbarMessage.value = "Movido para a pasta segura."
        viewModelScope.launch {
            comicRepository.setComicsHiddenState(targetIds, isHidden = true)
            withTimeoutOrNull(2_000L) {
                comicRepository.allComicsFlow.first { list ->
                    list.filter { it.id in targetSet }.all { it.isHidden }
                }
            }
            optimisticHiddenOverrides.update { it - targetSet }
        }
    }

    fun hideFolderNode(node: ComicFolderNode) {
        val targetIds = node.allComicIds
        if (targetIds.isEmpty()) return
        val targetSet = targetIds.toSet()
        val targetTitles = node.allComics.map { it.title }.toSet()
        // Instant 0ms UI removal + persistent vault lock + leave hidden folder + wipe all UI/downloads/notification traces
        optimisticHiddenOverrides.update { current -> current + targetIds.associateWith { true } }
        selectedComicIds.update { it - targetSet }
        clearTransientUiTracesForHiddenIds(targetSet)
        com.example.data.local.HiddenVaultGuard.markComicsHidden(
            context = appContext,
            comics = node.allComics,
            extraIds = targetSet,
            commitSync = false
        )
        runCatching { com.example.data.local.LastSectionSnapshotStore.purgeHiddenIds(appContext, targetSet) }
        com.example.data.repository.DownloadHistoryManager.purgeHiddenComics(
            hiddenComicIds = targetSet,
            hiddenTitles = targetTitles,
            context = appContext
        )
        val currentPathKey = currentFolderPath.value.joinToString("/").lowercase()
        var poppedPath: List<String>? = null
        if (currentPathKey.isNotBlank() &&
            (currentPathKey == node.fullPathKey || currentPathKey.startsWith("${node.fullPathKey}/"))
        ) {
            val parentDepth = (node.pathSegments.size - 1).coerceAtLeast(0)
            val nextPath = currentFolderPath.value.take(parentDepth)
            currentFolderPath.value = nextPath
            poppedPath = nextPath
        }
        BackgroundImportService.dismissHiddenTraces(appContext, targetSet)
        snackbarMessage.value = "Pasta ocultada com segurança."
        viewModelScope.launch {
            comicRepository.setComicsHiddenState(targetIds, isHidden = true)
            if (poppedPath != null) {
                readerPreferences.setLastLibraryFolderPath(poppedPath)
            }
            withTimeoutOrNull(2_000L) {
                comicRepository.allComicsFlow.first { list ->
                    list.filter { it.id in targetSet }.all { it.isHidden }
                }
            }
            optimisticHiddenOverrides.update { it - targetSet }
        }
    }

    private fun clearTransientUiTracesForHiddenIds(hiddenIds: Set<Long>) {
        if (editingComic.value?.id in hiddenIds) {
            editingComic.value = null
        }
        if (coverSearchState.value.comic?.id in hiddenIds) {
            coverSearchState.value = CoverSearchState()
        }
        if (nextVolumeState.value.comic?.id in hiddenIds) {
            nextVolumeState.value = NextVolumeState()
        }
    }

    // --- Password-Protected Hidden Folder (Cross-Device Synced via Account) ---

    fun refreshHiddenPasswordFromCloud() {
        viewModelScope.launch {
            val remoteHash = comicRepository.fetchCloudHiddenPasswordHashOnce()
            if (!remoteHash.isNullOrBlank()) {
                readerPreferences.applySyncedHiddenFolderPasswordHash(remoteHash)
            }
        }
    }

    suspend fun registerHiddenPassword(password: String): Boolean {
        val clean = password.trim()
        if (clean.length < 4) return false
        val savedHash = readerPreferences.setHiddenFolderPassword(clean) ?: return false
        comicRepository.syncHiddenPasswordHashToCloud(savedHash)
        isHiddenFolderUnlocked.value = true
        snackbarMessage.value = "Senha cadastrada e sincronizada em todos os seus dispositivos."
        return true
    }

    suspend fun changeHiddenPassword(newPassword: String): Boolean {
        if (!isHiddenFolderUnlocked.value) return false
        val clean = newPassword.trim()
        if (clean.length < 4) return false
        val savedHash = readerPreferences.setHiddenFolderPassword(clean) ?: return false
        comicRepository.syncHiddenPasswordHashToCloud(savedHash)
        snackbarMessage.value = "Senha da Pasta Secreta alterada e sincronizada na sua conta!"
        return true
    }

    suspend fun verifyHiddenPassword(password: String): Boolean {
        var ok = readerPreferences.verifyHiddenFolderPassword(password)
        if (!ok) {
            val remoteHash = comicRepository.fetchCloudHiddenPasswordHashOnce()
            if (!remoteHash.isNullOrBlank()) {
                readerPreferences.applySyncedHiddenFolderPasswordHash(remoteHash)
                ok = readerPreferences.verifyHiddenFolderPassword(password)
            }
        }
        if (ok) {
            isHiddenFolderUnlocked.value = true
        }
        return ok
    }

    fun lockHiddenFolder() {
        isHiddenFolderUnlocked.value = false
    }

    fun unhideComics(comics: List<ComicEntity>) {
        if (comics.isEmpty()) return
        val ids = comics.map { it.id }
        val idSet = ids.toSet()
        optimisticHiddenOverrides.update { current -> current + ids.associateWith { false } }
        com.example.data.local.HiddenVaultGuard.markComicsUnhidden(
            context = appContext,
            comics = comics,
            extraIds = idSet,
            commitSync = false
        )
        snackbarMessage.value = "${comics.size} HQ(s) restaurada(s) para a estante."
        viewModelScope.launch {
            comicRepository.setComicsHiddenState(ids, isHidden = false)
            withTimeoutOrNull(2_000L) {
                comicRepository.allComicsFlow.first { list ->
                    list.filter { it.id in idSet }.none { it.isHidden }
                }
            }
            optimisticHiddenOverrides.update { it - idSet }
        }
    }

    fun deleteHiddenComicsFromAppAndFirebase(comics: List<ComicEntity>) {
        if (comics.isEmpty()) return
        val targetSet = comics.map { it.id }.toSet()
        optimisticDeletedIds.update { it + targetSet }
        clearTransientUiTracesForHiddenIds(targetSet)
        com.example.data.local.HiddenVaultGuard.forgetDeletedComics(appContext, comics, extraIds = targetSet)
        runCatching { com.example.data.local.LastSectionSnapshotStore.purgeHiddenIds(appContext, targetSet) }
        com.example.data.repository.DownloadHistoryManager.purgeHiddenComics(
            hiddenComicIds = targetSet,
            hiddenTitles = comics.map { it.title }.toSet(),
            context = appContext
        )
        BackgroundImportService.dismissHiddenTraces(appContext, targetSet)
        snackbarMessage.value = "${comics.size} HQ(s) oculta(s) apagada(s) do app e do Firebase (Google Drive intacto)."
        viewModelScope.launch {
            comicRepository.deleteComicsFromAppAndFirebase(comics)
            withTimeoutOrNull(2_000L) {
                comicRepository.allComicsFlow.first { list -> list.none { it.id in targetSet } }
            }
            optimisticDeletedIds.update { it - targetSet }
        }
    }

    fun deleteComicsBatch(comics: List<ComicEntity>) {
        if (comics.isEmpty()) return
        viewModelScope.launch {
            val totalFreed = comics.sumOf { if (it.isCloudOnly) 0L else it.fileSizeBytes }
            comics.forEach { comicRepository.freeLocalStorageForComic(it) }
            val freedLabel = com.example.data.archive.ComicMetadataParser.formatFileSize(totalFreed)
            snackbarMessage.value = "Memória liberada: $freedLabel (${comics.size} HQ(s))! Títulos do Drive continuam catalogados online."
        }
    }

    fun clearCbrCache() {
        viewModelScope.launch {
            val freed = withContext(Dispatchers.IO) {
                comicRepository.archiveEngine.clearAllCbrCache()
            }
            cbrCacheBytes.value = 0L
            val freedLabel = com.example.data.archive.ComicMetadataParser.formatFileSize(freed)
            snackbarMessage.value = "Cache temporário limpo ($freedLabel liberados)!"
        }
    }

    // --- Online Cover Search ---

    fun openCoverSearch(comic: ComicEntity) {
        val initialQuery = comic.seriesName.ifBlank { comic.title }
        coverSearchState.value = CoverSearchState(
            comic = comic,
            query = initialQuery,
            isLoading = true
        )
        runCoverQuery(comic, initialQuery)
    }

    fun updateCoverSearchQuery(newQuery: String) {
        coverSearchState.update { it.copy(query = newQuery) }
    }

    fun submitCoverSearch() {
        val current = coverSearchState.value
        val comic = current.comic ?: return
        runCoverQuery(comic, current.query)
    }

    private fun runCoverQuery(comic: ComicEntity, query: String) {
        viewModelScope.launch {
            coverSearchState.update { it.copy(isLoading = true, error = null) }
            val results = discoveryRepository.findCoversForComic(comic.title, query).distinctBy { it.id }
            coverSearchState.update {
                it.copy(
                    isLoading = false,
                    candidates = results,
                    error = if (results.isEmpty()) "Nenhuma capa encontrada para \"$query\"." else null
                )
            }
        }
    }

    fun applyCoverCandidate(candidate: CoverCandidate) {
        val comic = coverSearchState.value.comic ?: return
        viewModelScope.launch {
            coverSearchState.update { it.copy(isLoading = true) }
            val result = comicRepository.downloadAndApplyCover(comic.id, candidate.imageUrl)
            result.onSuccess {
                coverSearchState.value = CoverSearchState()
                snackbarMessage.value = "Nova capa salva offline para \"${comic.title}\"!"
            }.onFailure { err ->
                coverSearchState.update { it.copy(isLoading = false, error = err.message) }
            }
        }
    }

    fun dismissCoverSearch() {
        coverSearchState.value = CoverSearchState()
    }

    // --- Next Volumes Discovery ---

    fun openNextVolumesSearch(comic: ComicEntity) {
        nextVolumeState.value = NextVolumeState(comic = comic, isLoading = true)
        viewModelScope.launch {
            val results = discoveryRepository.findNextVolumes(
                seriesName = comic.seriesName.ifBlank { comic.title },
                currentVolume = comic.volumeNumber
            ).distinctBy { it.id }
            nextVolumeState.update {
                it.copy(
                    isLoading = false,
                    results = results,
                    error = if (results.isEmpty()) "Nenhum próximo volume encontrado diretamente. Use a busca no Google abaixo." else null
                )
            }
        }
    }

    fun downloadNextVolume(item: OnlineDownloadableComic) {
        viewModelScope.launch {
            snackbarMessage.value = "Baixando \"${item.title}\" de forma segura…"
            val res = comicRepository.downloadOnlineComic(item)
            res.onSuccess { saved ->
                nextVolumeState.value = NextVolumeState()
                snackbarMessage.value = "Salvo! ${saved.folderSummary}"
            }.onFailure { err ->
                snackbarMessage.value = err.message ?: "Erro ao baixar o volume."
            }
        }
    }

    fun dismissNextVolumesSearch() {
        nextVolumeState.value = NextVolumeState()
    }

    companion object {
        internal fun buildInitialUiState(snapshot: LastSectionSnapshot?): LibraryUiState {
            if (snapshot == null) return LibraryUiState(isLibraryLoaded = false)
            val filter = LibraryFilter.entries.firstOrNull { it.name == snapshot.libraryFilter } ?: LibraryFilter.ALL
            val sort = LibrarySort.entries.firstOrNull { it.name == snapshot.librarySort } ?: LibrarySort.RECENT
            val viewMode = LibraryViewMode.fromString(snapshot.viewMode)
            val comics = snapshot.comics.map { it.toComicEntity() }

            var offlineCount = 0
            var totalStorage = 0L
            val issueNums = HashMap<Long, Int>(comics.size)
            for (c in comics) {
                if (!c.isCloudOnly) {
                    offlineCount++
                    totalStorage += c.fileSizeBytes
                }
                issueNums[c.id] = ComicMetadataParser.extractSortableIssueNumber(c.title, c.volumeNumber)
            }

            val continueComic = snapshot.continueReadingComicId?.let { id ->
                comics.firstOrNull { it.id == id }
            } ?: comics.firstOrNull { it.lastReadAt != null && !it.isCompleted }
                ?: comics.firstOrNull { !it.isCloudOnly && !it.isCompleted }

            val filtered = comics.filter { comic ->
                when (filter) {
                    LibraryFilter.ALL -> true
                    LibraryFilter.CLOUD_ONLY -> comic.isCloudOnly
                    LibraryFilter.OFFLINE -> !comic.isCloudOnly
                    LibraryFilter.READING -> !comic.isCompleted && (comic.currentPage > 0 || comic.lastReadAt != null)
                    LibraryFilter.FAVORITES -> comic.isFavorite
                    LibraryFilter.COMPLETED -> comic.isCompleted
                }
            }.let { list ->
                when (sort) {
                    LibrarySort.RECENT -> list.sortedByDescending { it.lastReadAt ?: it.addedAt }
                    LibrarySort.TITLE -> list.sortedWith { a, b -> ComicMetadataParser.naturalCompare(a.title, b.title) }
                    LibrarySort.SERIES -> list.sortedWith { a, b ->
                        val cmp = ComicMetadataParser.naturalCompare(a.seriesName, b.seriesName)
                        if (cmp != 0) cmp else (issueNums[a.id] ?: Int.MAX_VALUE).compareTo(issueNums[b.id] ?: Int.MAX_VALUE)
                    }
                }
            }

            val roots = if (snapshot.groupBySeries) {
                buildFolderTree(filtered, sort, issueNums)
            } else {
                emptyList()
            }
            val activeNode = resolveFolderNodeByPath(roots, snapshot.folderPath)

            val nextContinueComic = continueComic?.let { current ->
                ComicRepository.findNextComicInSameFolder(current, comics)
            }

            return LibraryUiState(
                isLibraryLoaded = true,
                allComics = comics,
                filteredComics = filtered,
                rootFolderNodes = roots,
                currentFolderPath = activeNode?.pathSegments ?: emptyList(),
                activeFolderNode = activeNode,
                continueReadingComic = continueComic,
                nextFolderComicForContinue = nextContinueComic,
                filter = filter,
                sort = sort,
                groupBySeries = snapshot.groupBySeries,
                viewMode = viewMode,
                cloudOnlyCount = if (snapshot.totalCatalogCount > comics.size) snapshot.totalCloudCount else (comics.size - offlineCount),
                offlineCount = if (snapshot.totalCatalogCount > comics.size) snapshot.totalOfflineCount else offlineCount,
                totalStorageBytes = if (snapshot.totalCatalogCount > comics.size && snapshot.totalStorageBytes > 0L) snapshot.totalStorageBytes else totalStorage,
                hasHiddenPassword = snapshot.hasHiddenPassword
            )
        }

        internal fun isFromVisitedSite(comic: ComicEntity): Boolean =
            comic.folderPath.startsWith(ComicRepository.SITE_DOWNLOADS_ROOT_FOLDER, ignoreCase = true) ||
                comic.sourceLabel.startsWith("Site:", ignoreCase = true)

        internal fun hasUsableCover(comic: ComicEntity): Boolean {
            if (!comic.coverPath.isNullOrBlank()) return true
            val thumb = comic.thumbnailUrl?.trim().orEmpty()
            return thumb.startsWith("https://", ignoreCase = true) &&
                !isLikelyBrokenDriveArchiveThumb(thumb, comic.format)
        }

        private class MutableFolderTrieNode(
            val key: String,
            var displayName: String,
            val children: LinkedHashMap<String, MutableFolderTrieNode> = LinkedHashMap(),
            val directComics: MutableList<ComicEntity> = mutableListOf()
        )

        private fun compareComicsAscending(a: ComicEntity, b: ComicEntity): Int {
            val numA = ComicMetadataParser.extractSortableIssueNumber(a.title, a.volumeNumber)
            val numB = ComicMetadataParser.extractSortableIssueNumber(b.title, b.volumeNumber)
            val cmp = numA.compareTo(numB)
            return if (cmp != 0) cmp else ComicMetadataParser.naturalCompare(a.title, b.title)
        }

        internal fun selectPublicContinueReadingComic(
            visibleComics: List<ComicEntity>,
            fallbackUnreadOffline: ComicEntity? = null
        ): ComicEntity? {
            var latestUnreadRead: ComicEntity? = null
            var latestAnyRead: ComicEntity? = null
            for (comic in visibleComics) {
                if (comic.isHidden) continue
                val readAt = comic.lastReadAt
                if (readAt != null && readAt > 0L) {
                    if (latestAnyRead == null || readAt > (latestAnyRead.lastReadAt ?: 0L)) {
                        latestAnyRead = comic
                    }
                    if (!comic.isCompleted && (latestUnreadRead == null || readAt > (latestUnreadRead.lastReadAt ?: 0L))) {
                        latestUnreadRead = comic
                    }
                }
            }
            return latestUnreadRead
                ?: latestAnyRead
                ?: fallbackUnreadOffline?.takeIf { !it.isHidden }
                ?: visibleComics.firstOrNull { !it.isHidden && !it.isCloudOnly && !it.isCompleted }
        }

        internal fun selectHiddenContinueReadingComic(hiddenComics: List<ComicEntity>): ComicEntity? {
            var latestUnread: ComicEntity? = null
            var latestAny: ComicEntity? = null
            for (comic in hiddenComics) {
                if (!comic.isHidden) continue
                val readAt = comic.lastReadAt ?: 0L
                if (readAt > 0L || comic.currentPage > 0) {
                    if (latestAny == null || readAt > (latestAny.lastReadAt ?: 0L)) {
                        latestAny = comic
                    }
                    if (!comic.isCompleted && (latestUnread == null || readAt > (latestUnread.lastReadAt ?: 0L))) {
                        latestUnread = comic
                    }
                }
            }
            return latestUnread ?: latestAny
        }

        internal fun resolveFolderNodeByPath(
            roots: List<ComicFolderNode>,
            path: List<String>
        ): ComicFolderNode? {
            if (path.isEmpty()) return null
            var currentList = roots
            var matched: ComicFolderNode? = null
            for (segment in path) {
                val next = currentList.firstOrNull { it.name.equals(segment, ignoreCase = true) }
                    ?: return matched
                matched = next
                currentList = next.subfolders
            }
            return matched
        }

        /**
         * Builds an arbitrary-depth folder hierarchy preserving EVERY folder segment from Google Drive
         * or local SAF trees (e.g., "Marvel / Individual / Homem-Aranha" -> Marvel -> Individual -> Homem-Aranha -> HQ).
         * Uses precomputed issue numbers & path segments and bottom-up aggregates so 6,000+ comics build in < 15ms.
         */
        internal fun buildFolderTree(
            comics: List<ComicEntity>,
            sort: LibrarySort,
            precomputedIssueNums: Map<Long, Int>? = null,
            precomputedPathSegments: Map<Long, List<String>>? = null
        ): List<ComicFolderNode> {
            if (comics.isEmpty()) return emptyList()

            val issueNums = precomputedIssueNums ?: HashMap<Long, Int>(comics.size).also { map ->
                for (c in comics) {
                    map[c.id] = ComicMetadataParser.extractSortableIssueNumber(c.title, c.volumeNumber)
                }
            }

            fun compareFast(a: ComicEntity, b: ComicEntity): Int {
                val numA = issueNums[a.id] ?: Int.MAX_VALUE
                val numB = issueNums[b.id] ?: Int.MAX_VALUE
                val cmp = numA.compareTo(numB)
                return if (cmp != 0) cmp else ComicMetadataParser.naturalCompare(a.title, b.title)
            }

            val virtualRoot = MutableFolderTrieNode(key = "", displayName = "")

            for (comic in comics) {
                val finalSegments = precomputedPathSegments?.get(comic.id) ?: run {
                    val fallback = comic.seriesName.ifBlank {
                        ComicMetadataParser.extractCleanFolderName(comic.title)
                    }
                    val rawSegments = ComicMetadataParser.extractFolderPathSegments(
                        folderPath = comic.folderPath,
                        fallbackSeries = fallback
                    )
                    if (isFromVisitedSite(comic)) {
                        if (rawSegments.firstOrNull()?.equals(ComicRepository.SITE_DOWNLOADS_ROOT_FOLDER, ignoreCase = true) == true) {
                            rawSegments
                        } else {
                            listOf(ComicRepository.SITE_DOWNLOADS_ROOT_FOLDER) + rawSegments
                        }
                    } else {
                        rawSegments.ifEmpty { listOf("Avulsos") }
                    }
                }

                var cursor = virtualRoot
                for (rawSeg in finalSegments) {
                    val cleanSeg = rawSeg.trim().ifBlank { "Avulsos" }
                    val key = cleanSeg.lowercase()
                    val existing = cursor.children[key]
                    cursor = if (existing == null) {
                        MutableFolderTrieNode(key = key, displayName = cleanSeg).also {
                            cursor.children[key] = it
                        }
                    } else {
                        if (!existing.displayName.any { it.isUpperCase() } && cleanSeg.any { it.isUpperCase() }) {
                            existing.displayName = cleanSeg
                        }
                        existing
                    }
                }
                cursor.directComics.add(comic)
            }

            fun sortFolderNodes(nodes: List<ComicFolderNode>): List<ComicFolderNode> {
                return nodes.sortedWith { a, b ->
                    ComicMetadataParser.naturalCompare(a.name, b.name)
                }
            }

            fun materialize(node: MutableFolderTrieNode, parentPath: List<String>): ComicFolderNode {
                val currentPath = parentPath + node.displayName
                val sortedDirect = if (node.directComics.size <= 1) {
                    node.directComics.toList()
                } else {
                    node.directComics.sortedWith(::compareFast)
                }
                val builtChildren = if (node.children.isEmpty()) {
                    emptyList()
                } else {
                    sortFolderNodes(
                        node.children.values.map { child -> materialize(child, currentPath) }
                    )
                }

                val totalSize = sortedDirect.size + builtChildren.sumOf { it.totalCount }

                var offlineCount = 0
                var completedCount = 0
                var progressSum = 0f
                var latestTs = 0L
                var firstUsableCover: ComicEntity? = null
                for (c in sortedDirect) {
                    if (!c.isCloudOnly) offlineCount++
                    if (c.isCompleted) completedCount++
                    progressSum += c.progressFraction
                    val ts = c.lastReadAt ?: c.addedAt
                    if (ts > latestTs) latestTs = ts
                    if (firstUsableCover == null && hasUsableCover(c)) firstUsableCover = c
                }
                for (child in builtChildren) {
                    offlineCount += child.offlineCount
                    completedCount += child.completedCount
                    progressSum += child.averageProgress * child.totalCount
                    if (child.latestTimestamp > latestTs) latestTs = child.latestTimestamp
                    if (firstUsableCover == null && hasUsableCover(child.coverComic)) {
                        firstUsableCover = child.coverComic
                    }
                }

                val coverComic = firstUsableCover
                    ?: sortedDirect.firstOrNull()
                    ?: builtChildren.first().coverComic
                val avgProgress = if (totalSize == 0) 0f else (progressSum / totalSize).coerceIn(0f, 1f)

                var firstDirectIssue = Int.MAX_VALUE
                var lastDirectIssue = Int.MIN_VALUE
                var directIssueCount = 0
                for (c in sortedDirect) {
                    val num = issueNums[c.id] ?: Int.MAX_VALUE
                    if (num != Int.MAX_VALUE) {
                        if (directIssueCount == 0) firstDirectIssue = num
                        lastDirectIssue = num
                        directIssueCount++
                    }
                }
                val issueRangeLabel = when {
                    builtChildren.isNotEmpty() && sortedDirect.isNotEmpty() ->
                        "${builtChildren.size} pasta(s) • ${sortedDirect.size} HQ(s)"
                    builtChildren.isNotEmpty() ->
                        "${builtChildren.size} subpasta(s)"
                    directIssueCount >= 2 -> "#$firstDirectIssue ao #$lastDirectIssue"
                    directIssueCount == 1 -> "#$firstDirectIssue"
                    sortedDirect.size > 1 -> "${sortedDirect.size} edições (1º ao último)"
                    else -> "1 edição"
                }

                return ComicFolderNode(
                    pathSegments = currentPath,
                    fullPathKey = currentPath.joinToString("/") { it.lowercase() },
                    name = node.displayName,
                    subfolders = builtChildren,
                    directComics = sortedDirect,
                    coverComic = coverComic,
                    totalCount = totalSize,
                    offlineCount = offlineCount,
                    cloudCount = totalSize - offlineCount,
                    completedCount = completedCount,
                    averageProgress = avgProgress,
                    latestTimestamp = latestTs,
                    issueRangeLabel = issueRangeLabel
                )
            }

            val materializedRoots = virtualRoot.children.values.map { materialize(it, emptyList()) }
            return sortFolderNodes(materializedRoots)
        }

        internal fun buildFranchiseFolders(
            subfolders: List<ComicFolderGroup>,
            sort: LibrarySort
        ): List<ComicFranchiseFolder> {
            if (subfolders.isEmpty()) return emptyList()

            val siteSubfolders = subfolders.filter { folder ->
                folder.comics.isNotEmpty() && folder.comics.all { isFromVisitedSite(it) }
            }
            val regularSubfolders = subfolders.filterNot { folder ->
                folder.comics.isNotEmpty() && folder.comics.all { isFromVisitedSite(it) }
            }

            // Organize strictly by each comic's exact containing folder (no automatic franchise/prefix splitting or merging).
            val builtFolders = regularSubfolders
                .groupBy { it.folderName.trim().lowercase().ifBlank { "avulsos" } }
                .values
                .map { sameKeyGroups ->
                    val displayName = sameKeyGroups
                        .map { it.folderName.trim() }
                        .firstOrNull { name -> name.any { it.isUpperCase() } }
                        ?: sameKeyGroups.first().folderName.trim().ifBlank { "Avulsos" }
                    val mergedComics = sameKeyGroups.flatMap { it.comics }.distinctBy { it.id }
                    val mergedGroup = if (sameKeyGroups.size == 1) {
                        sameKeyGroups.first().copy(folderName = displayName)
                    } else {
                        val firstCover = sameKeyGroups.first().coverComic
                        val cover = if (hasUsableCover(firstCover)) firstCover
                        else mergedComics.firstOrNull { hasUsableCover(it) } ?: firstCover
                        val offline = mergedComics.count { !it.isCloudOnly }
                        val completed = mergedComics.count { it.isCompleted }
                        val avgProg = if (mergedComics.isEmpty()) 0f else {
                            mergedComics.map { it.progressFraction }.average().toFloat().coerceIn(0f, 1f)
                        }
                        ComicFolderGroup(
                            folderName = displayName,
                            comics = mergedComics,
                            coverComic = cover,
                            totalCount = mergedComics.size,
                            offlineCount = offline,
                            cloudCount = mergedComics.size - offline,
                            completedCount = completed,
                            averageProgress = avgProg,
                            issueRangeLabel = sameKeyGroups.first().issueRangeLabel
                        )
                    }
                    ComicFranchiseFolder(
                        franchiseName = displayName,
                        subfolders = listOf(mergedGroup),
                        allComics = mergedGroup.comics,
                        coverComic = mergedGroup.coverComic,
                        previewCovers = listOf(mergedGroup.coverComic),
                        totalCount = mergedGroup.totalCount,
                        offlineCount = mergedGroup.offlineCount,
                        cloudCount = mergedGroup.cloudCount,
                        completedCount = mergedGroup.completedCount,
                        averageProgress = mergedGroup.averageProgress
                    )
                }
                .sortedWith { a, b ->
                    ComicMetadataParser.naturalCompare(a.franchiseName, b.franchiseName)
                }

            return if (siteSubfolders.isNotEmpty()) {
                val orderedSites = siteSubfolders.sortedWith { a, b ->
                    ComicMetadataParser.naturalCompare(a.folderName, b.folderName)
                }
                val allSiteComics = orderedSites.flatMap { it.comics }
                val previews = orderedSites.map { it.coverComic }.distinctBy { it.id }.take(3)
                val firstCover = orderedSites.first().coverComic
                val primaryCover = if (hasUsableCover(firstCover)) firstCover else {
                    previews.firstOrNull { hasUsableCover(it) } ?: firstCover
                }
                val offline = allSiteComics.count { !it.isCloudOnly }
                val completed = allSiteComics.count { it.isCompleted }
                val avgProg = if (allSiteComics.isEmpty()) 0f else {
                    allSiteComics.map { it.progressFraction }.average().toFloat().coerceIn(0f, 1f)
                }
                val dedicatedSiteFolder = ComicFranchiseFolder(
                    franchiseName = ComicRepository.SITE_DOWNLOADS_ROOT_FOLDER,
                    subfolders = orderedSites,
                    allComics = allSiteComics,
                    coverComic = primaryCover,
                    previewCovers = previews,
                    totalCount = allSiteComics.size,
                    offlineCount = offline,
                    cloudCount = allSiteComics.size - offline,
                    completedCount = completed,
                    averageProgress = avgProg
                )
                listOf(dedicatedSiteFolder) + builtFolders
            } else {
                builtFolders
            }
        }

        internal fun applyOptimisticOverrides(
            rawComics: List<ComicEntity>,
            deletedIds: Set<Long>,
            hiddenOverrides: Map<Long, Boolean>
        ): List<ComicEntity> {
            if (deletedIds.isEmpty() && hiddenOverrides.isEmpty()) return rawComics
            val out = ArrayList<ComicEntity>(rawComics.size)
            for (c in rawComics) {
                if (c.id in deletedIds) continue
                val hiddenOverride = hiddenOverrides[c.id]
                if (hiddenOverride != null && hiddenOverride != c.isHidden) {
                    out.add(c.copy(isHidden = hiddenOverride))
                } else {
                    out.add(c)
                }
            }
            return out
        }

        private val COMBINING_MARKS_REGEX = Regex("\\p{InCombiningDiacriticalMarks}+")
        private val NON_ALNUM_REGEX = Regex("[^a-z0-9]+")

        internal fun normalizeForSearch(raw: String): String {
            if (raw.isBlank()) return ""
            val nfd = Normalizer.normalize(raw.lowercase(), Normalizer.Form.NFD)
            val noAccents = COMBINING_MARKS_REGEX.replace(nfd, "")
            return NON_ALNUM_REGEX.replace(noAccents, " ").trim()
        }

        private fun buildBigrams(text: String): Set<String> {
            val compact = text.replace(" ", "")
            if (compact.length < 2) return if (compact.isEmpty()) emptySet() else setOf(compact)
            val set = HashSet<String>(compact.length)
            for (i in 0 until compact.length - 1) {
                set.add(compact.substring(i, i + 2))
            }
            return set
        }

        private fun diceSimilarity(a: Set<String>, b: Set<String>): Double {
            if (a.isEmpty() || b.isEmpty()) return 0.0
            var shared = 0
            for (item in a) {
                if (item in b) shared++
            }
            return (2.0 * shared) / (a.size + b.size)
        }

        private fun boundedLevenshtein(a: String, b: String, maxDist: Int = 3): Int {
            val la = a.length
            val lb = b.length
            if (kotlin.math.abs(la - lb) > maxDist) return maxDist + 1
            if (la == 0) return lb
            if (lb == 0) return la
            var prev = IntArray(lb + 1) { it }
            var curr = IntArray(lb + 1)
            for (i in 1..la) {
                curr[0] = i
                var rowMin = i
                val ca = a[i - 1]
                for (j in 1..lb) {
                    val cost = if (ca == b[j - 1]) 0 else 1
                    val v = minOf(prev[j] + 1, curr[j - 1] + 1, prev[j - 1] + cost)
                    curr[j] = v
                    if (v < rowMin) rowMin = v
                }
                if (rowMin > maxDist) return maxDist + 1
                val tmp = prev
                prev = curr
                curr = tmp
            }
            return prev[lb]
        }

        /**
         * Smart accent- & punctuation-insensitive search with automatic fuzzy/similar-title fallback:
         * 1) Returns exact normalized substring + multi-token matches (`usedSimilarFallback = false`).
         * 2) When zero exact matches exist, scores every comic by bigram Dice similarity, token prefix
         *    overlap, and typo-tolerant Levenshtein distance to return the closest similar titles (`usedSimilarFallback = true`).
         */
        internal fun searchComicsWithFuzzyFallback(
            comics: List<ComicEntity>,
            rawQuery: String,
            folderById: Map<Long, String> = emptyMap(),
            franchiseById: Map<Long, String> = emptyMap(),
            maxSimilarResults: Int = 40
        ): Pair<List<ComicEntity>, Boolean> {
            val normQuery = normalizeForSearch(rawQuery)
            if (normQuery.isBlank()) return comics to false
            val queryTokens = normQuery.split(' ').filter { it.isNotBlank() }

            // Tier 1: Accent- & punctuation-insensitive exact / multi-token match
            val exactMatches = ArrayList<ComicEntity>()
            for (comic in comics) {
                val haystack = buildString(128) {
                    append(normalizeForSearch(comic.title))
                    append(' ')
                    append(normalizeForSearch(comic.seriesName))
                    append(' ')
                    append(normalizeForSearch(folderById[comic.id].orEmpty()))
                    append(' ')
                    append(normalizeForSearch(franchiseById[comic.id].orEmpty()))
                    append(' ')
                    append(normalizeForSearch(comic.folderPath))
                    if (comic.author.isNotBlank()) {
                        append(' ')
                        append(normalizeForSearch(comic.author))
                    }
                }
                if (haystack.contains(normQuery) || (queryTokens.size > 1 && queryTokens.all { haystack.contains(it) })) {
                    exactMatches.add(comic)
                }
            }
            if (exactMatches.isNotEmpty() || normQuery.length < 2) {
                return exactMatches to false
            }

            // Tier 2: Similar-title fuzzy fallback (handles typos, partial words, and related titles)
            val queryBigrams = buildBigrams(normQuery)
            val scored = ArrayList<Pair<ComicEntity, Double>>()
            for (comic in comics) {
                val normTitle = normalizeForSearch(comic.title)
                val normFolder = normalizeForSearch(folderById[comic.id] ?: comic.seriesName)
                val normPath = normalizeForSearch(comic.folderPath)

                val titleDice = diceSimilarity(queryBigrams, buildBigrams(normTitle))
                val folderDice = if (normFolder.isNotBlank()) diceSimilarity(queryBigrams, buildBigrams(normFolder)) else 0.0
                val pathDice = if (normPath.isNotBlank()) diceSimilarity(queryBigrams, buildBigrams(normPath)) else 0.0

                val candidateWords = ("$normTitle $normFolder").split(' ').filter { it.length >= 2 }
                var tokenScoreSum = 0.0
                for (qt in queryTokens) {
                    var bestWordScore = 0.0
                    for (cw in candidateWords) {
                        val s = when {
                            cw == qt -> 1.0
                            cw.startsWith(qt) || qt.startsWith(cw) -> 0.85
                            cw.contains(qt) || qt.contains(cw) -> 0.72
                            else -> {
                                val maxD = if (qt.length <= 4) 1 else 2
                                val dist = boundedLevenshtein(qt, cw, maxD)
                                if (dist <= maxD) {
                                    1.0 - (dist.toDouble() / maxOf(qt.length, cw.length).coerceAtLeast(1))
                                } else 0.0
                            }
                        }
                        if (s > bestWordScore) bestWordScore = s
                        if (bestWordScore >= 0.99) break
                    }
                    tokenScoreSum += bestWordScore
                }
                val tokenAvg = if (queryTokens.isNotEmpty()) tokenScoreSum / queryTokens.size else 0.0
                val combined = maxOf(titleDice, folderDice * 0.96, pathDice * 0.85, tokenAvg * 0.95)
                if (combined >= 0.34) {
                    scored.add(comic to combined)
                }
            }

            if (scored.isEmpty()) return emptyList<ComicEntity>() to false
            scored.sortWith(compareByDescending<Pair<ComicEntity, Double>> { it.second }.thenBy { it.first.title })
            return scored.take(maxSimilarResults).map { it.first } to true
        }
    }
}
