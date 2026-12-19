package com.example.ui.viewmodel

import android.net.Uri
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.example.data.archive.ComicMetadataParser
import com.example.data.local.BuiltInRepositories
import com.example.data.local.ComicEntity
import com.example.data.local.ComicRepositorySource
import com.example.data.local.LibraryViewMode
import com.example.data.local.ReaderPreferences
import com.example.data.local.ReadingMode
import com.example.data.repository.ActiveTransfer
import com.example.data.repository.ComicRepository
import com.example.data.repository.CoverCandidate
import com.example.data.repository.DiscoveryRepository
import com.example.data.repository.NextVolumeResult
import com.example.data.repository.OnlineDownloadableComic
import com.example.ui.components.isLikelyBrokenDriveArchiveThumb
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.FlowPreview
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.debounce
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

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

data class LibraryUiState(
    val allComics: List<ComicEntity> = emptyList(),
    val filteredComics: List<ComicEntity> = emptyList(),
    val folderGroups: List<ComicFolderGroup> = emptyList(),
    val franchiseFolders: List<ComicFranchiseFolder> = emptyList(),
    val selectedFranchiseName: String? = null,
    val selectedFolderName: String? = null,
    val activeFranchiseFolder: ComicFranchiseFolder? = null,
    val activeFolderGroup: ComicFolderGroup? = null,
    val continueReadingComic: ComicEntity? = null,
    val searchQuery: String = "",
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
    val isSyncingExistingComics: Boolean = false
)

@OptIn(FlowPreview::class)
class LibraryViewModel(
    private val comicRepository: ComicRepository,
    private val discoveryRepository: DiscoveryRepository,
    private val readerPreferences: ReaderPreferences
) : ViewModel() {

    private val searchQuery = MutableStateFlow("")
    private val selectedFilter = MutableStateFlow(LibraryFilter.ALL)
    private val selectedSort = MutableStateFlow(LibrarySort.RECENT)
    private val groupBySeries = MutableStateFlow(true)
    private val selectedFranchiseName = MutableStateFlow<String?>(null)
    private val selectedFolderName = MutableStateFlow<String?>(null)
    private val coverSearchState = MutableStateFlow(CoverSearchState())
    private val nextVolumeState = MutableStateFlow(NextVolumeState())
    private val editingComic = MutableStateFlow<ComicEntity?>(null)
    private val snackbarMessage = MutableStateFlow<String?>(null)
    private val cloudSyncStatus = MutableStateFlow<String?>(null)
    private val isSyncingExistingComics = MutableStateFlow(false)
    private val cbrCacheBytes = MutableStateFlow(0L)

    init {
        viewModelScope.launch {
            comicRepository.allComicsFlow
                .map { list ->
                    list.count { comic -> comic.coverPath.isNullOrBlank() }
                }
                .distinctUntilChanged()
                .debounce(1200L)
                .flowOn(Dispatchers.Default)
                .collectLatest { missingCount ->
                    if (missingCount > 0) {
                        var passes = 0
                        while (passes < 80) {
                            val processed = runCatching {
                                comicRepository.enrichMissingCoversAutomatically(
                                    discoveryRepository = discoveryRepository,
                                    maxSeriesPerPass = 6
                                )
                            }.getOrDefault(0)
                            if (processed <= 0) break
                            passes++
                            delay(300L)
                        }
                    }
                }
        }
    }

    private data class FolderNavState(
        val franchise: String?,
        val subfolder: String?
    )

    private data class QueryConfig(
        val query: String,
        val filter: LibraryFilter,
        val sort: LibrarySort,
        val groupBySeries: Boolean,
        val folderNav: FolderNavState
    )

    private val folderNavFlow = combine(
        selectedFranchiseName,
        selectedFolderName
    ) { franchise, subfolder -> FolderNavState(franchise, subfolder) }

    private val queryConfigFlow = combine(
        searchQuery,
        selectedFilter,
        selectedSort,
        groupBySeries,
        folderNavFlow
    ) { q, f, s, g, nav -> QueryConfig(q, f, s, g, nav) }

    private data class SyncUiStatus(
        val statusText: String?,
        val isSyncing: Boolean
    )

    private val syncStatusFlow = combine(
        cloudSyncStatus,
        isSyncingExistingComics
    ) { text, active -> SyncUiStatus(text, active) }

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
        val filteredComics: List<ComicEntity> = emptyList(),
        val folderGroups: List<ComicFolderGroup> = emptyList(),
        val franchiseFolders: List<ComicFranchiseFolder> = emptyList(),
        val activeFranchiseFolder: ComicFranchiseFolder? = null,
        val activeFolderGroup: ComicFolderGroup? = null,
        val continueReadingComic: ComicEntity? = null,
        val queryConfig: QueryConfig = QueryConfig("", LibraryFilter.ALL, LibrarySort.RECENT, true, FolderNavState(null, null)),
        val cloudOnlyCount: Int = 0,
        val offlineCount: Int = 0,
        val totalStorageBytes: Long = 0L
    )

    // Heavy filtering, sorting, and franchise/subfolder grouping runs strictly off the Main Thread
    // and only recomputes when comics or search/filter/sort/folder nav change — NEVER on snackbars/sync text!
    private val catalogFlow = combine(
        comicRepository.allComicsFlow,
        queryConfigFlow
    ) { comics, cfg ->
        val query = cfg.query.trim().lowercase()
        // Analyze the ENTIRE collection together so varying issue numbers are removed while fixed title numbers stay!
        val collectionAssignments = ComicMetadataParser.resolveCollectionFolderAssignments(
            comics.map { it.id to it.title }
        )
        val folderCache = HashMap<Long, String>(comics.size)
        fun cachedFolderName(comic: ComicEntity): String =
            folderCache.getOrPut(comic.id) {
                collectionAssignments[comic.id]?.folderName?.takeIf { it.isNotBlank() }
                    ?: resolveFolderName(comic)
            }

        fun resolvedIssueNumber(comic: ComicEntity): Int {
            val assigned = collectionAssignments[comic.id]?.volumeNumber
            if (assigned != null && assigned >= 0) return assigned
            return ComicMetadataParser.extractSortableIssueNumber(comic.title, comic.volumeNumber)
        }

        fun compareIssuesAscending(a: ComicEntity, b: ComicEntity): Int {
            val numA = resolvedIssueNumber(a)
            val numB = resolvedIssueNumber(b)
            val cmpNum = numA.compareTo(numB)
            return if (cmpNum != 0) cmpNum else ComicMetadataParser.naturalCompare(a.title, b.title)
        }

        val filtered = comics
            .filter { comic ->
                val matchesFilter = when (cfg.filter) {
                    LibraryFilter.ALL -> true
                    LibraryFilter.CLOUD_ONLY -> comic.isCloudOnly
                    LibraryFilter.OFFLINE -> !comic.isCloudOnly
                    LibraryFilter.READING -> !comic.isCompleted && (comic.currentPage > 0 || comic.lastReadAt != null)
                    LibraryFilter.FAVORITES -> comic.isFavorite
                    LibraryFilter.COMPLETED -> comic.isCompleted
                }
                if (!matchesFilter) return@filter false
                if (query.isBlank()) return@filter true

                val cleanFolder = cachedFolderName(comic).lowercase()
                val franchise = ComicMetadataParser.detectKnownFranchise(comic.title, cleanFolder).orEmpty().lowercase()
                comic.title.lowercase().contains(query) ||
                    comic.seriesName.lowercase().contains(query) ||
                    cleanFolder.contains(query) ||
                    franchise.contains(query) ||
                    comic.folderPath.lowercase().contains(query) ||
                    comic.author.lowercase().contains(query)
            }
            .let { list ->
                when (cfg.sort) {
                    LibrarySort.RECENT -> list.sortedByDescending { it.lastReadAt ?: it.addedAt }
                    LibrarySort.TITLE -> list.sortedWith { a, b -> ComicMetadataParser.naturalCompare(a.title, b.title) }
                    LibrarySort.SERIES -> list.sortedWith(
                        Comparator { a, b ->
                            val cmpFolder = ComicMetadataParser.naturalCompare(cachedFolderName(a), cachedFolderName(b))
                            if (cmpFolder != 0) return@Comparator cmpFolder
                            compareIssuesAscending(a, b)
                        }
                    )
                }
            }

        // Level 2: Series subfolders (varying numbers/symbols stripped, strictly ascending 0 -> 1 -> 2 -> N)
        val seriesSubfolders = filtered
            .groupBy { cachedFolderName(it).lowercase() }
            .values
            .map { groupComics ->
                val displayFolderName = groupComics
                    .map { cachedFolderName(it) }
                    .firstOrNull { name -> name.any { it.isUpperCase() } }
                    ?: cachedFolderName(groupComics.first())

                val orderedIssues = groupComics.sortedWith(::compareIssuesAscending)
                val firstVolume = orderedIssues.first()
                // Always prioritize the FIRST volume's cover (Vol. 0 / Vol. 1) as the folder cover!
                val coverCandidate = when {
                    firstVolume.hasUsableCover() -> firstVolume
                    else -> orderedIssues.firstOrNull { it.hasUsableCover() } ?: firstVolume
                }
                val offlineInFolder = orderedIssues.count { !it.isCloudOnly }
                val completedInFolder = orderedIssues.count { it.isCompleted }
                val avgProgress = if (orderedIssues.isEmpty()) 0f else {
                    orderedIssues.map { it.progressFraction }.average().toFloat().coerceIn(0f, 1f)
                }
                val issueNumbers = orderedIssues
                    .map { resolvedIssueNumber(it) }
                    .filter { it != Int.MAX_VALUE }
                val rangeLabel = when {
                    issueNumbers.size >= 2 -> "#${issueNumbers.first()} ao #${issueNumbers.last()}"
                    issueNumbers.size == 1 -> "#${issueNumbers.first()}"
                    orderedIssues.size > 1 -> "${orderedIssues.size} edições (1º ao último)"
                    else -> "1 edição"
                }

                ComicFolderGroup(
                    folderName = displayFolderName,
                    comics = orderedIssues,
                    coverComic = coverCandidate,
                    totalCount = orderedIssues.size,
                    offlineCount = offlineInFolder,
                    cloudCount = orderedIssues.size - offlineInFolder,
                    completedCount = completedInFolder,
                    averageProgress = avgProgress,
                    issueRangeLabel = rangeLabel
                )
            }
            .sortedWith { a, b -> ComicMetadataParser.naturalCompare(a.folderName, b.folderName) }

        // Level 1: Franchise / Universe parent folders
        val franchiseFolders = buildFranchiseFolders(seriesSubfolders, cfg.sort)

        val activeFranchiseFolder = cfg.folderNav.franchise?.let { selectedKey ->
            franchiseFolders.firstOrNull { it.franchiseName.equals(selectedKey, ignoreCase = true) }
        }
        val activeFolderGroup = cfg.folderNav.subfolder?.let { subKey ->
            activeFranchiseFolder?.subfolders?.firstOrNull { it.folderName.equals(subKey, ignoreCase = true) }
                ?: seriesSubfolders.firstOrNull { it.folderName.equals(subKey, ignoreCase = true) }
        }

        var offlineCount = 0
        var totalStorage = 0L
        var continueComic: ComicEntity? = null
        var firstUnreadOffline: ComicEntity? = null
        for (comic in comics) {
            if (!comic.isCloudOnly) {
                offlineCount++
                totalStorage += comic.fileSizeBytes
                if (firstUnreadOffline == null && !comic.isCompleted) {
                    firstUnreadOffline = comic
                }
            }
            if (comic.lastReadAt != null && !comic.isCompleted) {
                if (continueComic == null || (comic.lastReadAt > (continueComic.lastReadAt ?: 0L))) {
                    continueComic = comic
                }
            }
        }

        ComputedCatalog(
            allComics = comics,
            filteredComics = filtered,
            folderGroups = seriesSubfolders,
            franchiseFolders = franchiseFolders,
            activeFranchiseFolder = activeFranchiseFolder,
            activeFolderGroup = activeFolderGroup,
            continueReadingComic = continueComic ?: firstUnreadOffline,
            queryConfig = cfg,
            cloudOnlyCount = comics.size - offlineCount,
            offlineCount = offlineCount,
            totalStorageBytes = totalStorage
        )
    }.flowOn(Dispatchers.Default)

    val uiState: StateFlow<LibraryUiState> = combine(
        catalogFlow,
        comicRepository.activeTransfers,
        sheetStateFlow,
        readerPreferences.settingsFlow,
        cbrCacheBytes
    ) { catalog, transfers, sheets, settings, cacheBytes ->
        LibraryUiState(
            allComics = catalog.allComics,
            filteredComics = catalog.filteredComics,
            folderGroups = catalog.folderGroups,
            franchiseFolders = catalog.franchiseFolders,
            selectedFranchiseName = catalog.activeFranchiseFolder?.franchiseName,
            selectedFolderName = catalog.activeFolderGroup?.folderName,
            activeFranchiseFolder = catalog.activeFranchiseFolder,
            activeFolderGroup = catalog.activeFolderGroup,
            continueReadingComic = catalog.continueReadingComic,
            searchQuery = catalog.queryConfig.query,
            filter = catalog.queryConfig.filter,
            sort = catalog.queryConfig.sort,
            groupBySeries = catalog.queryConfig.groupBySeries,
            viewMode = settings.libraryViewMode,
            cloudOnlyCount = catalog.cloudOnlyCount,
            offlineCount = catalog.offlineCount,
            totalStorageBytes = catalog.totalStorageBytes,
            cbrCacheBytes = cacheBytes,
            activeTransfers = transfers.values.toList(),
            repositories = BuiltInRepositories.officialAndOpenSources + settings.customRepositories,
            coverSearch = sheets.cover,
            nextVolumeSearch = sheets.next,
            editingComic = sheets.edit,
            snackbarMessage = sheets.snack,
            cloudSyncStatus = sheets.sync.statusText,
            isSyncingExistingComics = sheets.sync.isSyncing
        )
    }.stateIn(
        scope = viewModelScope,
        started = SharingStarted.WhileSubscribed(5000),
        initialValue = LibraryUiState()
    )

    private fun buildFranchiseFolders(
        subfolders: List<ComicFolderGroup>,
        sort: LibrarySort
    ): List<ComicFranchiseFolder> = Companion.buildFranchiseFolders(subfolders, sort)

    private fun ComicEntity.hasUsableCover(): Boolean = Companion.hasUsableCover(this)
    private fun resolveFolderName(comic: ComicEntity): String {
        val fallback = comic.seriesName.ifBlank {
            comic.folderPath.substringAfterLast(" / ").trim()
        }
        return ComicMetadataParser.extractCleanFolderName(comic.title, fallback)
    }

    fun onSearchChange(value: String) {
        searchQuery.value = value
    }

    fun onFilterChange(filter: LibraryFilter) {
        selectedFilter.value = filter
    }

    fun onSortChange(sort: LibrarySort) {
        selectedSort.value = sort
    }

    fun toggleGroupBySeries() {
        val next = !groupBySeries.value
        groupBySeries.value = next
        if (!next) {
            selectedFranchiseName.value = null
            selectedFolderName.value = null
        }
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
    }

    fun closeFolder() {
        selectedFolderName.value = null
        selectedFranchiseName.value = null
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
                    .filter { !it.isCloudOnly }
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
        viewModelScope.launch {
            comicRepository.deleteComic(comic)
            if (editingComic.value?.id == comic.id) editingComic.value = null
            snackbarMessage.value = "\"${comic.title}\" removido do armazenamento offline."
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
        internal fun hasUsableCover(comic: ComicEntity): Boolean {
            if (!comic.coverPath.isNullOrBlank()) return true
            val thumb = comic.thumbnailUrl?.trim().orEmpty()
            return thumb.startsWith("https://", ignoreCase = true) &&
                !isLikelyBrokenDriveArchiveThumb(thumb, comic.format)
        }

        internal fun buildFranchiseFolders(
            subfolders: List<ComicFolderGroup>,
            sort: LibrarySort
        ): List<ComicFranchiseFolder> {
            if (subfolders.isEmpty()) return emptyList()

            val dynamicPrefixCounts = mutableMapOf<String, Int>()
            subfolders.forEach { folder ->
                val known = ComicMetadataParser.detectKnownFranchise(folder.folderName)
                if (known == null) {
                    val prefix = ComicMetadataParser.extractDynamicPrefix(folder.folderName)?.lowercase()
                    if (prefix != null) {
                        dynamicPrefixCounts[prefix] = (dynamicPrefixCounts[prefix] ?: 0) + 1
                    }
                }
            }

            val knownFranchiseCounts = mutableMapOf<String, Int>()
            subfolders.forEach { folder ->
                val known = ComicMetadataParser.detectKnownFranchise(folder.folderName)
                if (known != null) {
                    knownFranchiseCounts[known.lowercase()] = (knownFranchiseCounts[known.lowercase()] ?: 0) + 1
                }
            }

            val canonicalNames = mutableMapOf<String, String>()
            val groupedByLowerKey = subfolders.groupBy { folder ->
                val known = ComicMetadataParser.detectKnownFranchise(folder.folderName)
                val rawName = when {
                    known != null && (knownFranchiseCounts[known.lowercase()] ?: 0) >= 2 -> known
                    else -> {
                        val dynamicPrefix = ComicMetadataParser.extractDynamicPrefix(folder.folderName)
                        if (dynamicPrefix != null && (dynamicPrefixCounts[dynamicPrefix.lowercase()] ?: 0) >= 2) {
                            dynamicPrefix
                        } else {
                            folder.folderName
                        }
                    }
                }.ifBlank { "Sem Pasta" }

                val key = rawName.lowercase()
                val existing = canonicalNames[key]
                if (existing == null || (!existing.any { it.isUpperCase() } && rawName.any { it.isUpperCase() })) {
                    canonicalNames[key] = rawName
                }
                key
            }

            return groupedByLowerKey.map { (lowerKey, rawChildren) ->
                val franchiseName = canonicalNames[lowerKey] ?: rawChildren.first().folderName.ifBlank { "Sem Pasta" }
                val children = rawChildren.distinctBy { it.folderName.lowercase() }
                val orderedSubfolders = children.sortedWith(
                    Comparator { a, b ->
                        val aExact = a.folderName.equals(franchiseName, ignoreCase = true)
                        val bExact = b.folderName.equals(franchiseName, ignoreCase = true)
                        when {
                            aExact && !bExact -> -1
                            !aExact && bExact -> 1
                            else -> ComicMetadataParser.naturalCompare(a.folderName, b.folderName)
                        }
                    }
                )
                val allComicsInFranchise = orderedSubfolders.flatMap { it.comics }
                val previewCovers = orderedSubfolders
                    .map { it.coverComic }
                    .distinctBy { it.id }
                    .take(3)
                val firstSubCover = orderedSubfolders.first().coverComic
                val primaryCover = if (hasUsableCover(firstSubCover)) {
                    firstSubCover
                } else {
                    previewCovers.firstOrNull { hasUsableCover(it) } ?: firstSubCover
                }
                val offlineCount = allComicsInFranchise.count { !it.isCloudOnly }
                val completedCount = allComicsInFranchise.count { it.isCompleted }
                val avgProgress = if (allComicsInFranchise.isEmpty()) 0f else {
                    allComicsInFranchise.map { it.progressFraction }.average().toFloat().coerceIn(0f, 1f)
                }
                ComicFranchiseFolder(
                    franchiseName = franchiseName,
                    subfolders = orderedSubfolders,
                    allComics = allComicsInFranchise,
                    coverComic = primaryCover,
                    previewCovers = previewCovers,
                    totalCount = allComicsInFranchise.size,
                    offlineCount = offlineCount,
                    cloudCount = allComicsInFranchise.size - offlineCount,
                    completedCount = completedCount,
                    averageProgress = avgProgress
                )
            }.distinctBy { it.franchiseName.lowercase() }
                .let { folders ->
                    when (sort) {
                        LibrarySort.RECENT -> folders.sortedByDescending { grp ->
                            grp.allComics.maxOfOrNull { it.lastReadAt ?: it.addedAt } ?: 0L
                        }
                        LibrarySort.TITLE, LibrarySort.SERIES -> folders.sortedWith { a, b ->
                            ComicMetadataParser.naturalCompare(a.franchiseName, b.franchiseName)
                        }
                    }
                }
        }
    }
}
