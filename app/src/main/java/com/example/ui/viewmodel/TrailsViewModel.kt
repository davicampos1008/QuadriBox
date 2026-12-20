package com.example.ui.viewmodel

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.example.data.local.BuiltInRepositories
import com.example.data.local.ComicEntity
import com.example.data.local.ComicRepositorySource
import com.example.data.local.ReaderPreferences
import com.example.data.local.ReadingTrailStepEntity
import com.example.data.local.ReadingTrailWithSteps
import com.example.data.repository.ComicRepository
import com.example.data.repository.CuratedReadingTrails
import com.example.data.repository.DiscoveredReadingTrail
import com.example.data.repository.TrailDiscoveryRepository
import com.example.data.local.ReaderSettings
import com.example.data.repository.UserComicSearchIndex
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.conflate
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.onStart
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

enum class TrailsTabMode(val labelPt: String) {
    SEARCH("Explorar Trilhas"),
    SAVED("Minhas Trilhas")
}

data class TrailsUiState(
    val tabMode: TrailsTabMode = TrailsTabMode.SEARCH,
    val searchQuery: String = "",
    val isSearching: Boolean = false,
    val discoveredTrail: DiscoveredReadingTrail? = null,
    val searchError: String? = null,
    val curatedTrails: List<DiscoveredReadingTrail> = CuratedReadingTrails.all,
    val shelfTrails: List<DiscoveredReadingTrail> = emptyList(),
    val curatedOwnedCounts: Map<String, Int> = emptyMap(),
    val savedTrails: List<ReadingTrailWithSteps> = emptyList(),
    val selectedSavedTrailId: Long? = null,
    val offlineComics: List<ComicEntity> = emptyList(),
    val comicsById: Map<Long, ComicEntity> = emptyMap(),
    val matchedComicsByStepKey: Map<String, ComicEntity> = emptyMap(),
    val repositories: List<ComicRepositorySource> = BuiltInRepositories.officialAndOpenSources,
    val snackbarMessage: String? = null
) {
    val selectedSavedTrail: ReadingTrailWithSteps?
        get() = savedTrails.firstOrNull { it.trail.id == selectedSavedTrailId }
            ?: savedTrails.firstOrNull()
}

class TrailsViewModel(
    private val trailRepository: TrailDiscoveryRepository,
    private val comicRepository: ComicRepository,
    private val readerPreferences: ReaderPreferences
) : ViewModel() {

    private data class IndexedLibrarySnapshot(
        val visibleComics: List<ComicEntity> = emptyList(),
        val comicsById: Map<Long, ComicEntity> = emptyMap(),
        val searchIndex: UserComicSearchIndex = UserComicSearchIndex(emptyList()),
        val shelfTrails: List<DiscoveredReadingTrail> = emptyList(),
        val curatedOwnedCounts: Map<String, Int> = emptyMap()
    )

    private val localState = MutableStateFlow(TrailsUiState())

    // Stage 1: Expensive index + shelf trails recompute ONLY when the comic database itself changes,
    // never when the user taps a trail, types a query, or switches tabs.
    private val indexedLibraryFlow: StateFlow<IndexedLibrarySnapshot> = comicRepository.allComicsFlow
        .distinctUntilChanged()
        .conflate()
        .map { allUserComics ->
            val visibleComics = allUserComics.filter { !it.isHidden }
            val comicsById = HashMap<Long, ComicEntity>(visibleComics.size)
            for (c in visibleComics) {
                comicsById[c.id] = c
            }
            val searchIndex = trailRepository.buildComicSearchIndex(visibleComics)
            val shelfTrails = trailRepository.buildAutoShelfTrails(visibleComics)
            val curated = trailRepository.curatedTrails
            val ownedCounts = HashMap<String, Int>(curated.size)
            for (trail in curated) {
                val count = searchIndex.countMatchingSteps(trail)
                if (count > 0) {
                    ownedCounts[trail.title] = count
                }
            }
            IndexedLibrarySnapshot(
                visibleComics = visibleComics,
                comicsById = comicsById,
                searchIndex = searchIndex,
                shelfTrails = shelfTrails,
                curatedOwnedCounts = ownedCounts
            )
        }
        .flowOn(Dispatchers.Default)
        .stateIn(
            scope = viewModelScope,
            started = SharingStarted.WhileSubscribed(5000),
            initialValue = IndexedLibrarySnapshot()
        )

    // Stage 2: Instant (<1ms) UI projection — tapping any curated or shelf trail opens immediately
    // without waiting for Room or re-indexing 6,000+ comics.
    val uiState: StateFlow<TrailsUiState> = combine(
        localState,
        trailRepository.savedTrailsFlow.onStart { emit(emptyList()) },
        indexedLibraryFlow,
        readerPreferences.settingsFlow.onStart { emit(ReaderSettings()) }
    ) { state, savedTrails, lib, settings ->
        val resolvedMap = HashMap<String, ComicEntity>()

        state.discoveredTrail?.let { discovered ->
            discovered.steps.forEach { step ->
                val direct = step.matchedOfflineComicId?.let { lib.comicsById[it] }
                    ?: lib.searchIndex.findMatch(step.issueTitle, discovered.title)
                if (direct != null) {
                    resolvedMap["disc_${step.orderIndex}_${step.issueTitle}"] = direct
                }
            }
        }

        val activeSaved = savedTrails.firstOrNull { it.trail.id == state.selectedSavedTrailId }
            ?: savedTrails.firstOrNull()
        activeSaved?.let { active ->
            active.orderedSteps.forEach { step ->
                val direct = step.linkedComicId?.let { lib.comicsById[it] }
                    ?: lib.searchIndex.findMatch(step.issueTitle, active.trail.title)
                if (direct != null) {
                    resolvedMap["saved_${step.id}"] = direct
                }
            }
        }

        state.copy(
            curatedTrails = trailRepository.curatedTrails,
            shelfTrails = lib.shelfTrails,
            curatedOwnedCounts = lib.curatedOwnedCounts,
            savedTrails = savedTrails,
            offlineComics = lib.visibleComics,
            comicsById = lib.comicsById,
            matchedComicsByStepKey = resolvedMap,
            repositories = BuiltInRepositories.officialAndOpenSources + settings.customRepositories
        )
    }
        .conflate()
        .flowOn(Dispatchers.Default)
        .stateIn(
            scope = viewModelScope,
            started = SharingStarted.WhileSubscribed(5000),
            initialValue = TrailsUiState()
        )

    fun onTabModeChange(mode: TrailsTabMode) {
        localState.update { it.copy(tabMode = mode) }
    }

    fun onQueryChange(value: String) {
        localState.update { it.copy(searchQuery = value) }
    }

    fun selectSavedTrail(trailId: Long) {
        localState.update { it.copy(selectedSavedTrailId = trailId) }
    }

    fun clearSnackbar() {
        localState.update { it.copy(snackbarMessage = null) }
    }

    /**
     * Opens any curated or auto-detected user-shelf trail in 0ms without network latency.
     */
    fun openPrebuiltTrail(trail: DiscoveredReadingTrail) {
        localState.update {
            it.copy(
                tabMode = TrailsTabMode.SEARCH,
                isSearching = false,
                searchError = null,
                discoveredTrail = trail
            )
        }
    }

    fun clearDiscoveredTrail() {
        localState.update {
            it.copy(
                discoveredTrail = null,
                searchError = null
            )
        }
    }

    fun searchCampaign(customQuery: String? = null) {
        val query = (customQuery ?: localState.value.searchQuery).trim()
        if (query.isBlank()) {
            localState.update { it.copy(searchError = "Digite o nome de uma saga ou escolha uma trilha pronta abaixo.") }
            return
        }
        if (customQuery != null) {
            localState.update { it.copy(searchQuery = customQuery) }
        }
        viewModelScope.launch {
            localState.update {
                it.copy(
                    tabMode = TrailsTabMode.SEARCH,
                    isSearching = true,
                    searchError = null
                )
            }
            val currentOffline = uiState.value.offlineComics
            val res = trailRepository.searchCampaignTrailOnline(query, currentOffline)
            res.onSuccess { trail ->
                localState.update {
                    it.copy(
                        isSearching = false,
                        discoveredTrail = trail,
                        searchError = null
                    )
                }
            }.onFailure { err ->
                localState.update {
                    it.copy(
                        isSearching = false,
                        searchError = err.message ?: "Não foi possível pesquisar esta campanha agora."
                    )
                }
            }
        }
    }

    fun saveDiscoveredTrail() {
        val trail = localState.value.discoveredTrail ?: return
        viewModelScope.launch {
            val savedId = trailRepository.saveTrailOffline(trail)
            localState.update {
                it.copy(
                    tabMode = TrailsTabMode.SAVED,
                    selectedSavedTrailId = savedId,
                    snackbarMessage = "Trilha \"${trail.title}\" salva! Acompanhe o próximo volume na aba Minhas Trilhas."
                )
            }
        }
    }

    fun toggleStepRead(step: ReadingTrailStepEntity) {
        viewModelScope.launch {
            trailRepository.toggleStepRead(step.trailId, step.id, !step.isRead)
        }
    }

    fun deleteSavedTrail(trailId: Long, title: String) {
        viewModelScope.launch {
            trailRepository.deleteTrail(trailId)
            localState.update {
                it.copy(
                    selectedSavedTrailId = null,
                    snackbarMessage = "Trilha \"$title\" removida."
                )
            }
        }
    }
}
