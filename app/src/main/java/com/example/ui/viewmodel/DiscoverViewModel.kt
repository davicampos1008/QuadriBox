package com.example.ui.viewmodel

import android.content.Context
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.example.data.local.BuiltInRepositories
import com.example.data.local.ComicRepositorySource
import com.example.data.local.ReaderPreferences
import com.example.data.local.SaveDestination
import com.example.data.repository.ActiveTransfer
import com.example.data.repository.CatalogComicItem
import com.example.data.repository.ComicDownloadOption
import com.example.data.repository.ComicRepository
import com.example.data.repository.DiscoveryRepository
import com.example.data.repository.OnlineChapterItem
import com.example.data.repository.OnlineDownloadableComic
import com.example.data.repository.WebSiteDownloadRequest
import com.example.data.service.BackgroundImportService
import com.example.data.service.BackgroundImportTask
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.conflate
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

enum class DiscoverMode(val labelPt: String) {
    DOWNLOADABLE("HQs Online"),
    REPOSITORIES("Sites no App"),
    CATALOG("Capas e Séries"),
    ADULT_18("Adulto +18")
}

data class DiscoverUiState(
    val query: String = "",
    val mode: DiscoverMode = DiscoverMode.DOWNLOADABLE,
    val sourceFilter: String? = null,
    val isLoading: Boolean = false,
    val downloadableSites: List<ComicRepositorySource> = BuiltInRepositories.downloadableSites,
    val onlineReadingSites: List<ComicRepositorySource> = BuiltInRepositories.onlineReadingSources,
    val repositories: List<ComicRepositorySource> = BuiltInRepositories.officialAndOpenSources,
    val adultRepositories: List<ComicRepositorySource> = BuiltInRepositories.adultAndHentaiSources,
    val adultUnlocked: Boolean = false,
    val lowBandwidthDownloadMode: Boolean = false,
    val saveDestination: SaveDestination = SaveDestination.ANDROID_LOCAL,
    val androidExportFolderLabel: String? = null,
    val hasDriveToken: Boolean = false,
    val directUrlInput: String = "",
    val directSeriesHintInput: String = "",
    val isDownloadingDirectUrl: Boolean = false,
    val downloadableComics: List<OnlineDownloadableComic> = emptyList(),
    val adultComics: List<OnlineDownloadableComic> = emptyList(),
    val catalogItems: List<CatalogComicItem> = emptyList(),
    val downloadedExternalIds: Map<String, Long> = emptyMap(),
    val activeTransfers: List<ActiveTransfer> = emptyList(),
    val selectedSeriesForChapters: OnlineDownloadableComic? = null,
    val chaptersForSeries: List<OnlineChapterItem> = emptyList(),
    val isLoadingChapters: Boolean = false,
    val selectedComicForDownloadOptions: OnlineDownloadableComic? = null,
    val error: String? = null,
    val snackbarMessage: String? = null
) {
    val filteredDownloadableComics: List<OnlineDownloadableComic>
        get() = if (sourceFilter.isNullOrBlank()) {
            downloadableComics
        } else {
            downloadableComics.filter { it.source.equals(sourceFilter, ignoreCase = true) }
        }

    val filteredAdultComics: List<OnlineDownloadableComic>
        get() = if (sourceFilter.isNullOrBlank()) {
            adultComics
        } else {
            adultComics.filter { it.source.equals(sourceFilter, ignoreCase = true) }
        }
}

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
            .filter { !it.isHidden }
            .mapNotNull { comic -> comic.driveFileId?.let { it to comic.id } }
            .toMap()
        val downloadSites = BuiltInRepositories.downloadableSites + settings.customRepositories
        val onlineSites = BuiltInRepositories.onlineReadingSources + settings.customRepositories
        state.copy(
            downloadableSites = downloadSites,
            onlineReadingSites = onlineSites,
            repositories = (downloadSites + onlineSites).distinctBy { it.id },
            adultRepositories = BuiltInRepositories.adultAndHentaiSources,
            adultUnlocked = settings.adultContentUnlocked,
            lowBandwidthDownloadMode = settings.lowBandwidthDownloadMode,
            saveDestination = settings.saveDestination,
            androidExportFolderLabel = settings.androidExportFolderLabel,
            hasDriveToken = driveToken.isNotBlank(),
            downloadedExternalIds = idMap,
            activeTransfers = transfers.values.toList()
        )
    }
        .conflate()
        .flowOn(Dispatchers.Default)
        .stateIn(
            scope = viewModelScope,
            started = SharingStarted.WhileSubscribed(5000),
            initialValue = DiscoverUiState()
        )

    fun ensureInitialLoaded() {
        val current = localState.value
        if (current.downloadableComics.isEmpty() && !current.isLoading && current.error == null) {
            runSearch(current.query.ifBlank { "superhero adventure" }, DiscoverMode.DOWNLOADABLE)
        }
    }

    fun onQueryChange(value: String) {
        localState.update { it.copy(query = value) }
    }

    fun onSourceFilterChange(source: String?) {
        localState.update { it.copy(sourceFilter = source) }
    }

    fun onDirectUrlChange(value: String) {
        localState.update { it.copy(directUrlInput = value) }
    }

    fun onDirectSeriesHintChange(value: String) {
        localState.update { it.copy(directSeriesHintInput = value) }
    }

    fun onModeChange(mode: DiscoverMode) {
        localState.update { it.copy(mode = mode, sourceFilter = null, error = null) }
        when (mode) {
            DiscoverMode.REPOSITORIES -> Unit
            DiscoverMode.ADULT_18 -> {
                if (uiState.value.adultUnlocked && localState.value.adultComics.isEmpty()) {
                    runSearch(localState.value.query, DiscoverMode.ADULT_18, forceAdultAllowed = true)
                }
            }
            DiscoverMode.DOWNLOADABLE -> {
                val q = localState.value.query.ifBlank { "superhero adventure" }
                runSearch(q, DiscoverMode.DOWNLOADABLE)
            }
            DiscoverMode.CATALOG -> {
                val q = localState.value.query.ifBlank { "Batman" }
                runSearch(q, DiscoverMode.CATALOG)
            }
        }
    }

    fun unlockAdultContent(unlocked: Boolean) {
        viewModelScope.launch {
            readerPreferences.setAdultContentUnlocked(unlocked)
            if (unlocked) {
                localState.update {
                    it.copy(
                        adultUnlocked = true,
                        snackbarMessage = "Seção Adulto +18 liberada para pesquisa, leitura online e download."
                    )
                }
                runSearch(localState.value.query, DiscoverMode.ADULT_18, forceAdultAllowed = true)
            } else {
                localState.update {
                    it.copy(
                        adultUnlocked = false,
                        adultComics = emptyList(),
                        sourceFilter = null,
                        snackbarMessage = "Seção Adulto +18 bloqueada novamente."
                    )
                }
            }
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

    fun toggleLowBandwidthDownloadMode() {
        val next = !uiState.value.lowBandwidthDownloadMode
        viewModelScope.launch {
            readerPreferences.setLowBandwidthDownloadMode(next)
            localState.update {
                it.copy(
                    snackbarMessage = if (next) {
                        "Modo Economia ativado: compacta páginas (data-saver) e retoma downloads via HTTP Range."
                    } else {
                        "Modo Economia desativado: priorizando resolução máxima (mantendo retomada automática)."
                    }
                )
            }
        }
    }

    fun addCustomRepository(name: String, domain: String) {
        viewModelScope.launch {
            readerPreferences.addCustomRepository(name, domain)
            localState.update {
                it.copy(snackbarMessage = "Site \"$name\" adicionado para abrir direto dentro do app!")
            }
        }
    }

    fun removeCustomRepository(domain: String) {
        viewModelScope.launch {
            readerPreferences.removeCustomRepository(domain)
            localState.update { it.copy(snackbarMessage = "Repertório removido.") }
        }
    }

    fun submitSearch(customQuery: String? = null, forceDirectComics: Boolean = false) {
        val query = (customQuery ?: localState.value.query).trim()
        val targetMode = when {
            forceDirectComics -> DiscoverMode.DOWNLOADABLE
            localState.value.mode == DiscoverMode.REPOSITORIES && query.isNotBlank() -> DiscoverMode.DOWNLOADABLE
            else -> localState.value.mode
        }
        localState.update {
            it.copy(
                query = customQuery ?: it.query,
                mode = targetMode,
                sourceFilter = null
            )
        }
        if (targetMode != DiscoverMode.REPOSITORIES) {
            runSearch(query, targetMode)
        }
    }

    fun clearSnackbar() {
        localState.update { it.copy(snackbarMessage = null) }
    }

    fun openChaptersForSeries(item: OnlineDownloadableComic) {
        val mangaId = item.mangaDexMangaId ?: return
        localState.update {
            it.copy(
                selectedSeriesForChapters = item,
                chaptersForSeries = emptyList(),
                isLoadingChapters = true
            )
        }
        viewModelScope.launch {
            val chapters = discoveryRepository.fetchMangaDexChapters(
                mangaId = mangaId,
                seriesTitle = item.title,
                includeAdult = item.includeAdultChapters
            )
            localState.update {
                it.copy(
                    chaptersForSeries = chapters,
                    isLoadingChapters = false
                )
            }
        }
    }

    fun dismissChapters() {
        localState.update {
            it.copy(
                selectedSeriesForChapters = null,
                chaptersForSeries = emptyList(),
                isLoadingChapters = false
            )
        }
    }

    fun downloadMangaDexChapter(chapter: OnlineChapterItem) {
        viewModelScope.launch {
            localState.update {
                it.copy(snackbarMessage = "Preparando .CBZ de \"${chapter.seriesTitle} — ${chapter.displayLabel}\"…")
            }
            val lowBandwidth = readerPreferences.settingsFlow.first().lowBandwidthDownloadMode
            val pageUrls = runCatching {
                discoveryRepository.resolveMangaDexChapterPageUrls(
                    chapterId = chapter.chapterId,
                    preferDataSaver = lowBandwidth
                )
            }.getOrDefault(emptyList())

            if (pageUrls.isEmpty()) {
                localState.update {
                    it.copy(snackbarMessage = "Não foi possível obter as páginas deste capítulo agora.")
                }
                return@launch
            }

            val res = comicRepository.downloadChapterPagesAsCbz(
                seriesTitle = chapter.seriesTitle,
                chapterLabel = chapter.displayLabel,
                pageUrls = pageUrls,
                externalId = "md_${chapter.chapterId}",
                sourceLabel = "MangaDex"
            )
            res.onSuccess { saved ->
                localState.update {
                    it.copy(snackbarMessage = "\"${saved.comic.title}\" salvo! ${saved.folderSummary}")
                }
            }.onFailure { err ->
                localState.update {
                    it.copy(snackbarMessage = err.message ?: "Falha ao salvar capítulo em .CBZ.")
                }
            }
        }
    }

    fun downloadDirectSafeUrl(overrideUrl: String? = null) {
        val url = (overrideUrl ?: localState.value.directUrlInput).trim()
        val seriesHint = localState.value.directSeriesHintInput.trim().takeIf { it.isNotBlank() }
        if (url.isBlank()) {
            localState.update { it.copy(snackbarMessage = "Cole o link HTTPS direto de um arquivo .CBZ, .CBR ou .PDF.") }
            return
        }
        viewModelScope.launch {
            localState.update {
                it.copy(
                    isDownloadingDirectUrl = true,
                    snackbarMessage = "Baixando e verificando arquivo com segurança…"
                )
            }
            val res = comicRepository.downloadDirectSafeArchiveUrl(url, seriesHint)
            res.onSuccess { saved ->
                localState.update {
                    it.copy(
                        isDownloadingDirectUrl = false,
                        directUrlInput = if (overrideUrl == null) "" else it.directUrlInput,
                        directSeriesHintInput = if (overrideUrl == null) "" else it.directSeriesHintInput,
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

    fun downloadFromVisitedSite(context: Context, request: WebSiteDownloadRequest) {
        BackgroundImportService.enqueue(
            context = context,
            task = BackgroundImportTask.DownloadVisitedSiteUrl(request)
        )
        localState.update {
            it.copy(
                snackbarMessage = "Baixando \"${request.suggestedFileName ?: "HQ"}\" direto para pasta Downloads dos Sites / ${request.siteName}…"
            )
        }
    }

    private fun runSearch(
        query: String,
        mode: DiscoverMode,
        forceAdultAllowed: Boolean = false
    ) {
        viewModelScope.launch {
            if (mode == DiscoverMode.ADULT_18 && !forceAdultAllowed && !uiState.value.adultUnlocked) {
                return@launch
            }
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
                                    "Nenhuma HQ direta encontrada para \"$query\" nos acervos abertos. Toque em \"Sites no App\" para abrir outros catálogos direto aqui."
                                } else null
                            )
                        }
                    }

                    DiscoverMode.ADULT_18 -> {
                        val items = discoveryRepository.searchAdultComics(query)
                        localState.update {
                            it.copy(
                                isLoading = false,
                                adultComics = items,
                                error = if (items.isEmpty()) {
                                    "Nenhum título +18 encontrado para \"$query\" na busca direta. Use os sites +18 abaixo direto no app."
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

    fun openDownloadOptions(item: OnlineDownloadableComic) {
        localState.update { it.copy(selectedComicForDownloadOptions = item) }
    }

    fun dismissDownloadOptions() {
        localState.update { it.copy(selectedComicForDownloadOptions = null) }
    }

    fun downloadSpecificOption(item: OnlineDownloadableComic, option: ComicDownloadOption) {
        viewModelScope.launch {
            localState.update {
                it.copy(snackbarMessage = "Baixando ${option.format}: \"${option.label}\"…")
            }
            val result = comicRepository.downloadComicOption(item, option)
            result.onSuccess { saved ->
                localState.update {
                    it.copy(snackbarMessage = "\"${saved.comic.title}\" salvo! ${saved.folderSummary}")
                }
            }.onFailure { err ->
                localState.update {
                    it.copy(snackbarMessage = err.message ?: "Não foi possível baixar este arquivo.")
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
