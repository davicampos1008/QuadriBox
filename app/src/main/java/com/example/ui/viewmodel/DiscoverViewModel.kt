package com.example.ui.viewmodel

import android.content.Context
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.example.data.local.BuiltInRepositories
import com.example.data.local.ComicRepositorySource
import com.example.data.local.ReaderPreferences
import com.example.data.local.SaveDestination
import com.example.data.repository.ActiveTransfer
import com.example.data.repository.AdultCategory
import com.example.data.repository.CatalogComicItem
import com.example.data.repository.ComicDownloadOption
import com.example.data.repository.ComicRepository
import com.example.data.repository.DiscoverGeneralCategory
import com.example.data.repository.DiscoverLanguageFilter
import com.example.data.repository.DiscoverSearchFilters
import com.example.data.repository.DiscoverThemeFilter
import com.example.data.repository.DiscoveryRepository
import com.example.data.repository.DownloadHistoryManager
import com.example.data.repository.DownloadRetryKind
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
    val generalCategory: DiscoverGeneralCategory = DiscoverGeneralCategory.ALL,
    val adultCategory: AdultCategory = AdultCategory.ALL,
    val languageFilter: DiscoverLanguageFilter = DiscoverLanguageFilter.ALL,
    val themeFilter: DiscoverThemeFilter = DiscoverThemeFilter.ALL,
    val onlyCompletedStories: Boolean = true,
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
    val activeFilters: DiscoverSearchFilters
        get() = DiscoverSearchFilters(
            generalCategory = generalCategory,
            adultCategory = if (mode == DiscoverMode.ADULT_18) adultCategory else AdultCategory.ALL,
            language = languageFilter,
            theme = if (mode == DiscoverMode.ADULT_18) themeFilter else DiscoverThemeFilter.ALL,
            onlyCompletedStories = onlyCompletedStories,
            lowBandwidthMode = lowBandwidthDownloadMode
        )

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
        val adultSites = (BuiltInRepositories.adultAndHentaiSources + settings.customRepositories)
            .distinctBy { it.id }
        state.copy(
            downloadableSites = downloadSites,
            onlineReadingSites = onlineSites,
            repositories = (downloadSites + onlineSites).distinctBy { it.id },
            adultRepositories = adultSites,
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
            runSearch(current.query.ifBlank { current.generalCategory.defaultQuery }, DiscoverMode.DOWNLOADABLE)
        }
    }

    fun onQueryChange(value: String) {
        localState.update { it.copy(query = value) }
    }

    fun onSourceFilterChange(source: String?) {
        localState.update { it.copy(sourceFilter = source) }
    }

    fun onGeneralCategoryChange(category: DiscoverGeneralCategory) {
        localState.update { it.copy(generalCategory = category, sourceFilter = null, error = null) }
        if (localState.value.mode == DiscoverMode.DOWNLOADABLE) {
            val q = localState.value.query.ifBlank { category.defaultQuery }
            runSearch(q, DiscoverMode.DOWNLOADABLE)
        }
    }

    fun onAdultCategoryChange(category: AdultCategory) {
        localState.update { it.copy(adultCategory = category, sourceFilter = null, error = null) }
        if (localState.value.mode == DiscoverMode.ADULT_18 && uiState.value.adultUnlocked) {
            runSearch(localState.value.query, DiscoverMode.ADULT_18, forceAdultAllowed = true)
        }
    }

    fun onLanguageFilterChange(language: DiscoverLanguageFilter) {
        localState.update { it.copy(languageFilter = language, sourceFilter = null, error = null) }
        triggerActiveModeSearch()
    }

    fun onThemeFilterChange(theme: DiscoverThemeFilter) {
        localState.update { it.copy(themeFilter = theme, sourceFilter = null, error = null) }
        if (localState.value.mode == DiscoverMode.ADULT_18 && uiState.value.adultUnlocked) {
            runSearch(localState.value.query, DiscoverMode.ADULT_18, forceAdultAllowed = true)
        }
    }

    fun toggleOnlyCompletedStories() {
        val next = !localState.value.onlyCompletedStories
        localState.update {
            it.copy(
                onlyCompletedStories = next,
                sourceFilter = null,
                error = null,
                snackbarMessage = if (next) {
                    "Filtrando somente histórias completas."
                } else {
                    "Mostrando histórias completas e em andamento."
                }
            )
        }
        triggerActiveModeSearch()
    }

    private fun triggerActiveModeSearch() {
        val current = localState.value
        when (current.mode) {
            DiscoverMode.DOWNLOADABLE -> {
                val q = current.query.ifBlank { current.generalCategory.defaultQuery }
                runSearch(q, DiscoverMode.DOWNLOADABLE)
            }
            DiscoverMode.ADULT_18 -> {
                if (uiState.value.adultUnlocked) {
                    runSearch(current.query, DiscoverMode.ADULT_18, forceAdultAllowed = true)
                }
            }
            else -> Unit
        }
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
                val q = localState.value.query.ifBlank { localState.value.generalCategory.defaultQuery }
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
                        snackbarMessage = "Seção Adulto +18 liberada com filtros por categoria, idioma, tema e histórias completas."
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
                        "Modo Economia ativado: 100% da qualidade das páginas mantida! Economiza dados nas capas, buscas e pré-carregamento."
                    } else {
                        "Modo Economia desativado: buscas completas e pré-carregamento amplo ativados."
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
        val fullTitle = "${chapter.seriesTitle} — ${chapter.displayLabel}"
        val recordId = "md_${chapter.chapterId}"
        runMangaDexChapterDownload(
            recordId = recordId,
            chapterId = chapter.chapterId,
            displayTitle = fullTitle,
            seriesTitle = chapter.seriesTitle,
            chapterLabel = chapter.displayLabel
        )
    }

    fun retryMangaDexChapterDownload(
        recordId: String,
        chapterId: String,
        title: String,
        seriesTitle: String
    ) {
        val label = title.substringAfter("—", missingDelimiterValue = "Capítulo").trim().ifBlank { "Capítulo" }
        runMangaDexChapterDownload(
            recordId = recordId,
            chapterId = chapterId,
            displayTitle = title,
            seriesTitle = seriesTitle,
            chapterLabel = label
        )
    }

    private fun runMangaDexChapterDownload(
        recordId: String,
        chapterId: String,
        displayTitle: String,
        seriesTitle: String,
        chapterLabel: String
    ) {
        viewModelScope.launch {
            localState.update {
                it.copy(snackbarMessage = "Preparando .CBZ em qualidade original de \"$displayTitle\"…")
            }
            DownloadHistoryManager.recordInProgress(
                id = recordId,
                title = displayTitle,
                sourceLabel = "MangaDex",
                progress = -1f,
                statusText = "Obtendo páginas em qualidade original…",
                retryKind = DownloadRetryKind.MANGADEX_CHAPTER,
                retryChapterId = chapterId,
                retrySeriesHint = seriesTitle
            )
            // Lossless Economy Mode: NEVER downgrade comic page resolution (always preferDataSaver = false)
            val pageUrls = runCatching {
                discoveryRepository.resolveMangaDexChapterPageUrls(
                    chapterId = chapterId,
                    preferDataSaver = false
                )
            }.getOrDefault(emptyList())

            if (pageUrls.isEmpty()) {
                val errMsg = "Não foi possível obter as páginas deste capítulo agora."
                DownloadHistoryManager.recordFailed(
                    id = recordId,
                    title = displayTitle,
                    sourceLabel = "MangaDex",
                    errorMessage = errMsg,
                    retryKind = DownloadRetryKind.MANGADEX_CHAPTER,
                    retryChapterId = chapterId,
                    retrySeriesHint = seriesTitle
                )
                localState.update { it.copy(snackbarMessage = errMsg) }
                return@launch
            }

            DownloadHistoryManager.recordInProgress(
                id = recordId,
                title = displayTitle,
                sourceLabel = "MangaDex",
                progress = 0.2f,
                statusText = "Baixando ${pageUrls.size} páginas em qualidade original…",
                retryKind = DownloadRetryKind.MANGADEX_CHAPTER,
                retryChapterId = chapterId,
                retrySeriesHint = seriesTitle
            )

            val res = comicRepository.downloadChapterPagesAsCbz(
                seriesTitle = seriesTitle,
                chapterLabel = chapterLabel,
                pageUrls = pageUrls,
                externalId = "md_$chapterId",
                sourceLabel = "MangaDex"
            )
            res.onSuccess { saved ->
                DownloadHistoryManager.recordCompleted(
                    id = recordId,
                    title = saved.comic.title,
                    sourceLabel = "MangaDex",
                    detail = saved.folderSummary,
                    comicId = saved.comic.id,
                    isPrivate = saved.comic.isHidden
                )
                localState.update {
                    it.copy(snackbarMessage = "\"${saved.comic.title}\" salvo! ${saved.folderSummary}")
                }
            }.onFailure { err ->
                val msg = err.message ?: "Falha ao salvar capítulo em .CBZ."
                DownloadHistoryManager.recordFailed(
                    id = recordId,
                    title = displayTitle,
                    sourceLabel = "MangaDex",
                    errorMessage = msg,
                    retryKind = DownloadRetryKind.MANGADEX_CHAPTER,
                    retryChapterId = chapterId,
                    retrySeriesHint = seriesTitle
                )
                localState.update { it.copy(snackbarMessage = msg) }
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
        val titleHint = seriesHint ?: url.substringAfterLast('/').substringBefore('?').ifBlank { "Download Direto" }
        val recordId = "direct_${url.hashCode()}"
        executeDirectArchiveDownload(
            recordId = recordId,
            url = url,
            title = titleHint,
            seriesHint = seriesHint,
            clearInputsOnSuccess = overrideUrl == null
        )
    }

    fun retryDirectArchiveDownload(
        recordId: String,
        url: String,
        title: String,
        seriesHint: String?
    ) {
        executeDirectArchiveDownload(
            recordId = recordId,
            url = url,
            title = title,
            seriesHint = seriesHint,
            clearInputsOnSuccess = false
        )
    }

    private fun executeDirectArchiveDownload(
        recordId: String,
        url: String,
        title: String,
        seriesHint: String?,
        clearInputsOnSuccess: Boolean
    ) {
        viewModelScope.launch {
            localState.update {
                it.copy(
                    isDownloadingDirectUrl = true,
                    snackbarMessage = "Baixando e verificando \"$title\" com segurança…"
                )
            }
            DownloadHistoryManager.recordInProgress(
                id = recordId,
                title = title,
                sourceLabel = "Link Direto",
                progress = -1f,
                statusText = "Baixando arquivo…",
                retryKind = DownloadRetryKind.DIRECT_URL,
                retryUrl = url,
                retrySeriesHint = seriesHint
            )
            val res = comicRepository.downloadDirectSafeArchiveUrl(url, seriesHint)
            res.onSuccess { saved ->
                DownloadHistoryManager.recordCompleted(
                    id = recordId,
                    title = saved.comic.title,
                    sourceLabel = "Link Direto",
                    detail = saved.folderSummary,
                    comicId = saved.comic.id,
                    isPrivate = saved.comic.isHidden
                )
                localState.update {
                    it.copy(
                        isDownloadingDirectUrl = false,
                        directUrlInput = if (clearInputsOnSuccess) "" else it.directUrlInput,
                        directSeriesHintInput = if (clearInputsOnSuccess) "" else it.directSeriesHintInput,
                        snackbarMessage = "\"${saved.comic.title}\" salvo! ${saved.folderSummary}"
                    )
                }
            }.onFailure { err ->
                val msg = err.message ?: "Download bloqueado ou link inválido."
                DownloadHistoryManager.recordFailed(
                    id = recordId,
                    title = title,
                    sourceLabel = "Link Direto",
                    errorMessage = msg,
                    retryKind = DownloadRetryKind.DIRECT_URL,
                    retryUrl = url,
                    retrySeriesHint = seriesHint
                )
                localState.update {
                    it.copy(
                        isDownloadingDirectUrl = false,
                        snackbarMessage = msg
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
            val lowBandwidth = runCatching {
                readerPreferences.settingsFlow.first().lowBandwidthDownloadMode
            }.getOrDefault(uiState.value.lowBandwidthDownloadMode)
            val s = localState.value
            val isAdultSearch = mode == DiscoverMode.ADULT_18
            val filters = DiscoverSearchFilters(
                generalCategory = s.generalCategory,
                adultCategory = if (isAdultSearch) s.adultCategory else AdultCategory.ALL,
                language = s.languageFilter,
                theme = if (isAdultSearch) s.themeFilter else DiscoverThemeFilter.ALL,
                onlyCompletedStories = s.onlyCompletedStories,
                lowBandwidthMode = lowBandwidth
            )

            localState.update { it.copy(isLoading = true, error = null) }
            try {
                when (mode) {
                    DiscoverMode.DOWNLOADABLE -> {
                        val items = discoveryRepository.searchDownloadableComics(query, filters)
                        localState.update {
                            it.copy(
                                isLoading = false,
                                downloadableComics = items,
                                error = if (items.isEmpty()) {
                                    "Nenhuma HQ encontrada com esses filtros. Tente mudar a categoria/idioma ou toque em \"Sites no App\"."
                                } else null
                            )
                        }
                    }

                    DiscoverMode.ADULT_18 -> {
                        val items = discoveryRepository.searchAdultComics(query, filters)
                        localState.update {
                            it.copy(
                                isLoading = false,
                                adultComics = items,
                                error = if (items.isEmpty()) {
                                    "Nenhum título +18 encontrado na busca direta com esses filtros. Use os sites +18 abaixo (já com a busca filtrada)."
                                } else null
                            )
                        }
                    }

                    DiscoverMode.CATALOG -> {
                        val items = discoveryRepository.searchCatalog(
                            query = query.ifBlank { "Batman" },
                            lowBandwidthMode = lowBandwidth
                        )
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
            val recordId = "opt_${option.downloadUrl.hashCode()}"
            localState.update {
                it.copy(snackbarMessage = "Baixando ${option.format}: \"${option.label}\"…")
            }
            DownloadHistoryManager.recordInProgress(
                id = recordId,
                title = option.label.ifBlank { item.title },
                sourceLabel = item.source,
                progress = -1f,
                statusText = "Baixando ${option.format}…",
                retryKind = DownloadRetryKind.ONLINE_COMIC,
                retryUrl = option.downloadUrl,
                retrySeriesHint = item.title,
                retryFormat = option.format
            )
            val result = comicRepository.downloadComicOption(item, option)
            result.onSuccess { saved ->
                DownloadHistoryManager.recordCompleted(
                    id = recordId,
                    title = saved.comic.title,
                    sourceLabel = item.source,
                    detail = saved.folderSummary,
                    comicId = saved.comic.id,
                    isPrivate = saved.comic.isHidden
                )
                localState.update {
                    it.copy(snackbarMessage = "\"${saved.comic.title}\" salvo! ${saved.folderSummary}")
                }
            }.onFailure { err ->
                val msg = err.message ?: "Não foi possível baixar este arquivo."
                DownloadHistoryManager.recordFailed(
                    id = recordId,
                    title = option.label.ifBlank { item.title },
                    sourceLabel = item.source,
                    errorMessage = msg,
                    retryKind = DownloadRetryKind.ONLINE_COMIC,
                    retryUrl = option.downloadUrl,
                    retrySeriesHint = item.title,
                    retryFormat = option.format
                )
                localState.update { it.copy(snackbarMessage = msg) }
            }
        }
    }

    fun downloadComic(item: OnlineDownloadableComic) {
        viewModelScope.launch {
            val recordId = "online_${item.id}"
            localState.update { it.copy(snackbarMessage = "Baixando \"${item.title}\" com verificação segura…") }
            DownloadHistoryManager.recordInProgress(
                id = recordId,
                title = item.title,
                sourceLabel = item.source,
                progress = -1f,
                statusText = "Baixando ${item.format}…",
                retryKind = DownloadRetryKind.ONLINE_COMIC,
                retryUrl = item.downloadUrl,
                retrySeriesHint = item.title,
                retryFormat = item.format
            )
            val result = comicRepository.downloadOnlineComic(item)
            result.onSuccess { saved ->
                DownloadHistoryManager.recordCompleted(
                    id = recordId,
                    title = saved.comic.title,
                    sourceLabel = item.source,
                    detail = saved.folderSummary,
                    comicId = saved.comic.id,
                    isPrivate = saved.comic.isHidden
                )
                localState.update {
                    it.copy(snackbarMessage = "\"${saved.comic.title}\" salvo! ${saved.folderSummary}")
                }
            }.onFailure { err ->
                val msg = err.message ?: "Não foi possível concluir o download."
                DownloadHistoryManager.recordFailed(
                    id = recordId,
                    title = item.title,
                    sourceLabel = item.source,
                    errorMessage = msg,
                    retryKind = DownloadRetryKind.ONLINE_COMIC,
                    retryUrl = item.downloadUrl,
                    retrySeriesHint = item.title,
                    retryFormat = item.format
                )
                localState.update { it.copy(snackbarMessage = msg) }
            }
        }
    }
}
