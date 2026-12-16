package com.example.ui.viewmodel

import android.net.Uri
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.example.data.local.BuiltInRepositories
import com.example.data.local.ComicEntity
import com.example.data.local.ComicRepositorySource
import com.example.data.local.ReaderPreferences
import com.example.data.local.ReadingMode
import com.example.data.repository.ActiveTransfer
import com.example.data.repository.ComicRepository
import com.example.data.repository.CoverCandidate
import com.example.data.repository.DiscoveryRepository
import com.example.data.repository.NextVolumeResult
import com.example.data.repository.OnlineDownloadableComic
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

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
    val continueReadingComic: ComicEntity? = null,
    val searchQuery: String = "",
    val filter: LibraryFilter = LibraryFilter.ALL,
    val sort: LibrarySort = LibrarySort.RECENT,
    val groupBySeries: Boolean = false,
    val cloudOnlyCount: Int = 0,
    val offlineCount: Int = 0,
    val totalStorageBytes: Long = 0L,
    val cbrCacheBytes: Long = 0L,
    val activeTransfers: List<ActiveTransfer> = emptyList(),
    val repositories: List<ComicRepositorySource> = BuiltInRepositories.officialAndOpenSources,
    val coverSearch: CoverSearchState = CoverSearchState(),
    val nextVolumeSearch: NextVolumeState = NextVolumeState(),
    val editingComic: ComicEntity? = null,
    val snackbarMessage: String? = null
)

class LibraryViewModel(
    private val comicRepository: ComicRepository,
    private val discoveryRepository: DiscoveryRepository,
    private val readerPreferences: ReaderPreferences
) : ViewModel() {

    private val searchQuery = MutableStateFlow("")
    private val selectedFilter = MutableStateFlow(LibraryFilter.ALL)
    private val selectedSort = MutableStateFlow(LibrarySort.RECENT)
    private val groupBySeries = MutableStateFlow(false)
    private val coverSearchState = MutableStateFlow(CoverSearchState())
    private val nextVolumeState = MutableStateFlow(NextVolumeState())
    private val editingComic = MutableStateFlow<ComicEntity?>(null)
    private val snackbarMessage = MutableStateFlow<String?>(null)

    private data class QueryConfig(
        val query: String,
        val filter: LibraryFilter,
        val sort: LibrarySort,
        val groupBySeries: Boolean
    )

    private val queryConfigFlow = combine(
        searchQuery,
        selectedFilter,
        selectedSort,
        groupBySeries
    ) { q, f, s, g -> QueryConfig(q, f, s, g) }

    private val sheetStateFlow = combine(
        coverSearchState,
        nextVolumeState,
        editingComic,
        snackbarMessage
    ) { cover, next, edit, snack -> QuadState(cover, next, edit, snack) }

    private data class QuadState(
        val cover: CoverSearchState,
        val next: NextVolumeState,
        val edit: ComicEntity?,
        val snack: String?
    )

    val uiState: StateFlow<LibraryUiState> = combine(
        comicRepository.allComicsFlow,
        comicRepository.activeTransfers,
        queryConfigFlow,
        sheetStateFlow,
        readerPreferences.settingsFlow
    ) { comics, transfers, cfg, sheets, settings ->
        val query = cfg.query.trim().lowercase()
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
                val matchesQuery = query.isBlank() ||
                    comic.title.lowercase().contains(query) ||
                    comic.seriesName.lowercase().contains(query) ||
                    comic.folderPath.lowercase().contains(query) ||
                    comic.author.lowercase().contains(query)
                matchesFilter && matchesQuery
            }
            .let { list ->
                when (cfg.sort) {
                    LibrarySort.RECENT -> list.sortedByDescending { it.lastReadAt ?: it.addedAt }
                    LibrarySort.TITLE -> list.sortedBy { it.title.lowercase() }
                    LibrarySort.SERIES -> list.sortedWith(
                        compareBy<ComicEntity> { it.folderPath.ifBlank { it.seriesName }.lowercase() }
                            .thenBy { it.volumeNumber ?: Int.MAX_VALUE }
                            .thenBy { it.title.lowercase() }
                    )
                }
            }

        val offlineComics = comics.filter { !it.isCloudOnly }
        val cloudCount = comics.size - offlineComics.size

        val continueComic = offlineComics
            .filter { it.lastReadAt != null && !it.isCompleted }
            .maxByOrNull { it.lastReadAt ?: 0L }
            ?: offlineComics.firstOrNull { !it.isCompleted }

        LibraryUiState(
            allComics = comics,
            filteredComics = filtered,
            continueReadingComic = continueComic,
            searchQuery = cfg.query,
            filter = cfg.filter,
            sort = cfg.sort,
            groupBySeries = cfg.groupBySeries,
            cloudOnlyCount = cloudCount,
            offlineCount = offlineComics.size,
            totalStorageBytes = offlineComics.sumOf { it.fileSizeBytes },
            cbrCacheBytes = comicRepository.archiveEngine.getCbrCacheSizeBytes(),
            activeTransfers = transfers.values.toList(),
            repositories = BuiltInRepositories.officialAndOpenSources + settings.customRepositories,
            coverSearch = sheets.cover,
            nextVolumeSearch = sheets.next,
            editingComic = sheets.edit,
            snackbarMessage = sheets.snack
        )
    }.stateIn(
        scope = viewModelScope,
        started = SharingStarted.WhileSubscribed(5000),
        initialValue = LibraryUiState()
    )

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
        groupBySeries.update { !it }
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

    fun uploadComicToDrive(comic: ComicEntity) {
        viewModelScope.launch {
            val res = comicRepository.uploadExistingComicToDrive(comic)
            res.onSuccess { outcome ->
                snackbarMessage.value = if (outcome.matchedExisting) {
                    "Enviado para pasta existente \"${outcome.folderName}\" no Google Drive!"
                } else {
                    "Pasta \"${outcome.folderName}\" criada no Google Drive e HQ salva!"
                }
            }.onFailure { err ->
                snackbarMessage.value = err.message ?: "Erro ao enviar para o Google Drive."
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
            val freed = comicRepository.archiveEngine.clearAllCbrCache()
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
            val results = discoveryRepository.findCoversForComic(comic.title, query)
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
            )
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
}
