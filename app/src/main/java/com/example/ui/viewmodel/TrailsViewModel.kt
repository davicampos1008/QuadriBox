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
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.conflate
import kotlinx.coroutines.flow.flowOn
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

    private val localState = MutableStateFlow(TrailsUiState())

    val uiState: StateFlow<TrailsUiState> = combine(
        localState,
        trailRepository.savedTrailsFlow,
        comicRepository.allComicsFlow,
        readerPreferences.settingsFlow
    ) { state, savedTrails, allUserComics, settings ->
        val userComics = allUserComics.filter { !it.isHidden }
        val comicsById = userComics.associateBy { it.id }
        val comicIndex = trailRepository.buildComicSearchIndex(userComics)
        val resolvedMap = HashMap<String, ComicEntity>()

        state.discoveredTrail?.let { discovered ->
            discovered.steps.forEach { step ->
                val direct = step.matchedOfflineComicId?.let { comicsById[it] }
                    ?: comicIndex.findMatch(step.issueTitle, discovered.title)
                if (direct != null) {
                    resolvedMap["disc_${step.orderIndex}_${step.issueTitle}"] = direct
                }
            }
        }

        val activeSaved = savedTrails.firstOrNull { it.trail.id == state.selectedSavedTrailId }
            ?: savedTrails.firstOrNull()
        activeSaved?.let { active ->
            active.orderedSteps.forEach { step ->
                val direct = step.linkedComicId?.let { comicsById[it] }
                    ?: comicIndex.findMatch(step.issueTitle, active.trail.title)
                if (direct != null) {
                    resolvedMap["saved_${step.id}"] = direct
                }
            }
        }

        val shelfTrails = trailRepository.buildAutoShelfTrails(userComics)
        val curated = trailRepository.curatedTrails
        val ownedCounts = HashMap<String, Int>(curated.size)
        for (trail in curated) {
            val count = comicIndex.countMatchingSteps(trail)
            if (count > 0) {
                ownedCounts[trail.title] = count
            }
        }

        state.copy(
            curatedTrails = curated,
            shelfTrails = shelfTrails,
            curatedOwnedCounts = ownedCounts,
            savedTrails = savedTrails,
            offlineComics = userComics,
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
