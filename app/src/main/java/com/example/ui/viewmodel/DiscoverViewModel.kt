package com.example.ui.viewmodel

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.example.data.local.BuiltInRepositories
import com.example.data.local.ComicRepositorySource
import com.example.data.local.ReaderPreferences
import com.example.data.local.SaveDestination
import com.example.data.repository.ActiveTransfer
import com.example.data.repository.CatalogComicItem
import com.example.data.repository.ComicRepository
import com.example.data.repository.DiscoveryRepository
import com.example.data.repository.OnlineDownloadableComic
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

enum class DiscoverMode(val labelPt: String) {
    REPOSITORIES("Repertórios PT-BR"),
    DOWNLOADABLE("Baixar .CBZ/.CBR"),
    CATALOG("Capas e Séries")
}

data class DiscoverUiState(
    val query: String = "",
    val mode: DiscoverMode = DiscoverMode.REPOSITORIES,
    val isLoading: Boolean = false,
    val repositories: List<ComicRepositorySource> = BuiltInRepositories.officialAndOpenSources,
    val saveDestination: SaveDestination = SaveDestination.ANDROID_LOCAL,
    val androidExportFolderLabel: String? = null,
    val hasDriveToken: Boolean = false,
    val directUrlInput: String = "",
    val directSeriesHintInput: String = "",
    val isDownloadingDirectUrl: Boolean = false,
    val downloadableComics: List<OnlineDownloadableComic> = emptyList(),
    val catalogItems: List<CatalogComicItem> = emptyList(),
    val downloadedExternalIds: Map<String, Long> = emptyMap(),
    val activeTransfers: List<ActiveTransfer> = emptyList(),
    val error: String? = null,
    val snackbarMessage: String? = null
)

class DiscoverViewModel(
    private val comicRepository: ComicRepository,
    private val discoveryRepository: DiscoveryRepository,
    private val readerPreferences: ReaderPreferences
) : ViewModel() {

    private val localState = MutableStateFlow(DiscoverUiState())

    val uiState: StateFlow<DiscoverUiState> = combine(
        localState,
        comicRepository.allComicsFlow,
        comicRepository.activeTransfers,
        readerPreferences.settingsFlow,
        comicRepository.driveAccessToken
    ) { state, offlineComics, transfers, settings, driveToken ->
        val idMap = offlineComics
            .mapNotNull { comic -> comic.driveFileId?.let { it to comic.id } }
            .toMap()
        state.copy(
            repositories = BuiltInRepositories.officialAndOpenSources + settings.customRepositories,
            saveDestination = settings.saveDestination,
            androidExportFolderLabel = settings.androidExportFolderLabel,
            hasDriveToken = driveToken.isNotBlank(),
            downloadedExternalIds = idMap,
            activeTransfers = transfers.values.toList()
        )
    }.stateIn(
        scope = viewModelScope,
        started = SharingStarted.WhileSubscribed(5000),
        initialValue = DiscoverUiState()
    )

    init {
        runSearch("classic superhero adventure", DiscoverMode.DOWNLOADABLE)
    }

    fun onQueryChange(value: String) {
        localState.update { it.copy(query = value) }
    }

    fun onDirectUrlChange(value: String) {
        localState.update { it.copy(directUrlInput = value) }
    }

    fun onDirectSeriesHintChange(value: String) {
        localState.update { it.copy(directSeriesHintInput = value) }
    }

    fun onModeChange(mode: DiscoverMode) {
        localState.update { it.copy(mode = mode, error = null) }
        if (mode != DiscoverMode.REPOSITORIES) {
            val q = localState.value.query.ifBlank {
                if (mode == DiscoverMode.DOWNLOADABLE) "classic superhero adventure" else "Batman"
            }
            runSearch(q, mode)
        }
    }

    fun onSelectSaveDestination(destination: SaveDestination) {
        viewModelScope.launch {
            readerPreferences.setSaveDestination(destination)
            localState.update {
                it.copy(snackbarMessage = "Salvamento automático definido para: ${destination.labelPt}")
            }
        }
    }

    fun addCustomRepository(name: String, domain: String) {
        viewModelScope.launch {
            readerPreferences.addCustomRepository(name, domain)
            localState.update {
                it.copy(snackbarMessage = "Repertório \"$name\" adicionado às buscas do Google!")
            }
        }
    }

    fun removeCustomRepository(domain: String) {
        viewModelScope.launch {
            readerPreferences.removeCustomRepository(domain)
            localState.update { it.copy(snackbarMessage = "Repertório removido.") }
        }
    }

    fun submitSearch(customQuery: String? = null) {
        val query = (customQuery ?: localState.value.query).trim()
        if (customQuery != null) {
            localState.update { it.copy(query = customQuery) }
        }
        val activeMode = localState.value.mode
        if (activeMode == DiscoverMode.REPOSITORIES) {
            // Also refresh downloadable Archive.org matches silently for instant safe download
            if (query.isNotBlank()) {
                runSearch(query, DiscoverMode.DOWNLOADABLE)
            }
        } else {
            runSearch(query, activeMode)
        }
    }

    fun clearSnackbar() {
        localState.update { it.copy(snackbarMessage = null) }
    }

    fun downloadDirectSafeUrl() {
        val url = localState.value.directUrlInput.trim()
        val seriesHint = localState.value.directSeriesHintInput.trim().takeIf { it.isNotBlank() }
        if (url.isBlank()) {
            localState.update { it.copy(snackbarMessage = "Cole o link HTTPS direto de um arquivo .CBZ ou .CBR.") }
            return
        }
        viewModelScope.launch {
            localState.update { it.copy(isDownloadingDirectUrl = true) }
            val res = comicRepository.downloadDirectSafeArchiveUrl(url, seriesHint)
            res.onSuccess { saved ->
                localState.update {
                    it.copy(
                        isDownloadingDirectUrl = false,
                        directUrlInput = "",
                        directSeriesHintInput = "",
                        snackbarMessage = "\"${saved.comic.title}\" salvo! ${saved.folderSummary}"
                    )
                }
            }.onFailure { err ->
                localState.update {
                    it.copy(
                        isDownloadingDirectUrl = false,
                        snackbarMessage = err.message ?: "Download bloqueado ou link inválido."
                    )
                }
            }
        }
    }

    private fun runSearch(query: String, mode: DiscoverMode) {
        viewModelScope.launch {
            localState.update { it.copy(isLoading = true, error = null) }
            try {
                when (mode) {
                    DiscoverMode.DOWNLOADABLE -> {
                        val items = discoveryRepository.searchDownloadableComics(query)
                        localState.update {
                            it.copy(
                                isLoading = false,
                                downloadableComics = items,
                                error = if (items.isEmpty()) {
                                    "Nenhum arquivo CBR/CBZ público encontrado para \"$query\". Experimente pesquisar nos Repertórios PT-BR."
                                } else null
                            )
                        }
                    }

                    DiscoverMode.CATALOG -> {
                        val items = discoveryRepository.searchCatalog(query.ifBlank { "Batman" })
                        localState.update {
                            it.copy(
                                isLoading = false,
                                catalogItems = items,
                                error = if (items.isEmpty()) "Nenhum quadrinho ou mangá encontrado." else null
                            )
                        }
                    }

                    DiscoverMode.REPOSITORIES -> {
                        localState.update { it.copy(isLoading = false) }
                    }
                }
            } catch (_: Exception) {
                localState.update {
                    it.copy(
                        isLoading = false,
                        error = "Sem conexão ou serviço temporariamente indisponível."
                    )
                }
            }
        }
    }

    fun downloadComic(item: OnlineDownloadableComic) {
        viewModelScope.launch {
            localState.update { it.copy(snackbarMessage = "Baixando \"${item.title}\" com verificação segura…") }
            val result = comicRepository.downloadOnlineComic(item)
            result.onSuccess { saved ->
                localState.update {
                    it.copy(snackbarMessage = "\"${saved.comic.title}\" salvo! ${saved.folderSummary}")
                }
            }.onFailure { err ->
                localState.update {
                    it.copy(snackbarMessage = err.message ?: "Não foi possível concluir o download.")
                }
            }
        }
    }
}
