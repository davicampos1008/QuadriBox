package com.example.ui.screens

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.AutoStories
import androidx.compose.material.icons.filled.BookmarkAdded
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.DeleteOutline
import androidx.compose.material.icons.filled.Explore
import androidx.compose.material.icons.filled.FolderOpen
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Route
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.Stream
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import coil.compose.AsyncImage
import com.example.data.local.ComicEntity
import com.example.data.local.ComicRepositorySource
import com.example.data.local.ReadingTrailStepEntity
import com.example.data.local.ReadingTrailWithSteps
import com.example.data.repository.DiscoveredReadingTrail
import com.example.data.repository.DiscoveredTrailStep
import com.example.ui.viewmodel.OnlineStreamRequest
import com.example.ui.viewmodel.TrailsTabMode
import com.example.ui.viewmodel.TrailsViewModel

@Composable
fun TrailsScreen(
    viewModel: TrailsViewModel,
    onOpenUserComic: (ComicEntity) -> Unit,
    onOpenOfflineComic: (Long) -> Unit,
    onOpenOnlineStream: (OnlineStreamRequest, Boolean) -> Unit,
    onSearchInDiscover: (String) -> Unit
) {
    val uiState by viewModel.uiState.collectAsStateWithLifecycle()
    val snackbarHostState = remember { SnackbarHostState() }
    val listState = rememberLazyListState()
    var selectedPublisherFilter by rememberSaveable { mutableStateOf("Todas") }

    BackHandler(enabled = uiState.tabMode == TrailsTabMode.SEARCH && uiState.discoveredTrail != null) {
        viewModel.clearDiscoveredTrail()
    }

    LaunchedEffect(uiState.discoveredTrail?.title, uiState.tabMode) {
        listState.scrollToItem(0)
    }

    LaunchedEffect(uiState.snackbarMessage) {
        uiState.snackbarMessage?.let { msg ->
            snackbarHostState.showSnackbar(msg)
            viewModel.clearSnackbar()
        }
    }

    val publisherFilters = remember { listOf("Todas", "Marvel", "DC", "Vertigo / Image") }
    val visibleCuratedTrails = remember(uiState.curatedTrails, selectedPublisherFilter) {
        when (selectedPublisherFilter) {
            "Marvel" -> uiState.curatedTrails.filter { it.universeOrPublisher.contains("Marvel", ignoreCase = true) }
            "DC" -> uiState.curatedTrails.filter { it.universeOrPublisher.equals("DC Comics", ignoreCase = true) }
            "Vertigo / Image" -> uiState.curatedTrails.filter {
                it.universeOrPublisher.contains("Vertigo", ignoreCase = true) ||
                    it.universeOrPublisher.contains("Image", ignoreCase = true)
            }
            else -> uiState.curatedTrails
        }
    }

    Scaffold(
        containerColor = MaterialTheme.colorScheme.background,
        snackbarHost = { SnackbarHost(snackbarHostState) }
    ) { innerPadding ->
        LazyColumn(
            state = listState,
            modifier = Modifier
                .fillMaxSize()
                .statusBarsPadding(),
            contentPadding = PaddingValues(
                start = 16.dp,
                end = 16.dp,
                top = 8.dp,
                bottom = innerPadding.calculateBottomPadding() + 28.dp
            ),
            verticalArrangement = Arrangement.spacedBy(14.dp)
        ) {
            item {
                Column(modifier = Modifier.padding(top = 8.dp)) {
                    Text(
                        text = "Trilhas de Campanhas",
                        style = MaterialTheme.typography.headlineLarge
                    )
                    Text(
                        text = "Escolha uma trilha pronta, siga as pastas da sua estante ou pesquise qualquer saga para ler na ordem certa",
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }

            // Tab Switcher: Explore Trails vs My Saved Trails
            item {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    TrailsTabMode.entries.forEach { tab ->
                        val countBadge = if (tab == TrailsTabMode.SAVED && uiState.savedTrails.isNotEmpty()) {
                            " (${uiState.savedTrails.size})"
                        } else ""
                        FilterChip(
                            selected = uiState.tabMode == tab,
                            onClick = { viewModel.onTabModeChange(tab) },
                            label = { Text("${tab.labelPt}$countBadge") },
                            modifier = Modifier
                                .weight(1f)
                                .heightIn(min = 48.dp)
                                .testTag("trails_tab_${tab.name.lowercase()}")
                        )
                    }
                }
            }

            if (uiState.tabMode == TrailsTabMode.SEARCH) {
                // Search Bar
                item {
                    OutlinedTextField(
                        value = uiState.searchQuery,
                        onValueChange = viewModel::onQueryChange,
                        placeholder = { Text("Pesquisar outra saga (ex: Guerra Civil, Batman…)") },
                        singleLine = true,
                        shape = MaterialTheme.shapes.large,
                        keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
                        keyboardActions = KeyboardActions(onSearch = { viewModel.searchCampaign() }),
                        trailingIcon = {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                if (uiState.searchQuery.isNotBlank()) {
                                    IconButton(
                                        onClick = { viewModel.onQueryChange("") },
                                        modifier = Modifier.testTag("trails_search_clear")
                                    ) {
                                        Icon(Icons.Default.Close, contentDescription = "Limpar busca")
                                    }
                                }
                                IconButton(
                                    onClick = { viewModel.searchCampaign() },
                                    modifier = Modifier.testTag("trails_search_submit")
                                ) {
                                    Icon(Icons.Default.Search, contentDescription = "Pesquisar campanha")
                                }
                            }
                        },
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("trails_search_input")
                    )
                }

                if (uiState.isSearching) {
                    item {
                        Box(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(vertical = 48.dp),
                            contentAlignment = Alignment.Center
                        ) {
                            Column(
                                horizontalAlignment = Alignment.CenterHorizontally,
                                verticalArrangement = Arrangement.spacedBy(12.dp)
                            ) {
                                CircularProgressIndicator()
                                Text(
                                    text = "Montando a linha de leitura completa da campanha…",
                                    style = MaterialTheme.typography.bodyMedium,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                        }
                    }
                } else if (uiState.discoveredTrail != null) {
                    val trail = uiState.discoveredTrail!!
                    item {
                        OutlinedButton(
                            onClick = viewModel::clearDiscoveredTrail,
                            modifier = Modifier
                                .heightIn(min = 48.dp)
                                .testTag("trails_back_to_catalog")
                        ) {
                            Icon(
                                imageVector = Icons.AutoMirrored.Filled.ArrowBack,
                                contentDescription = "Voltar para todas as trilhas",
                                modifier = Modifier.size(18.dp)
                            )
                            Spacer(modifier = Modifier.width(8.dp))
                            Text("Voltar para todas as trilhas")
                        }
                    }

                    item {
                        DiscoveredCampaignHeaderCard(
                            trail = trail,
                            onSaveFullCampaign = viewModel::saveDiscoveredTrail
                        )
                    }

                    itemsIndexed(trail.steps, key = { idx, s -> "${idx}_${s.issueTitle}" }) { idx, step ->
                        val matchedComic = uiState.matchedComicsByStepKey["disc_${step.orderIndex}_${step.issueTitle}"]
                            ?: step.matchedOfflineComicId?.let { id -> uiState.comicsById[id] }
                        DiscoveredTrailStepCard(
                            stepNumber = idx + 1,
                            step = step,
                            matchedUserComic = matchedComic,
                            onOpenUserComic = onOpenUserComic,
                            onStreamArchive = { url, identifier ->
                                onOpenOnlineStream(
                                    OnlineStreamRequest(
                                        title = step.issueTitle,
                                        archiveUrl = url,
                                        format = if (url.lowercase().endsWith(".cbr")) "CBR" else "CBZ",
                                        archiveIdentifier = identifier
                                    ),
                                    false
                                )
                            },
                            onGoogleSearchIssue = {
                                onSearchInDiscover(step.searchQuery.ifBlank { step.issueTitle })
                            }
                        )
                    }
                } else {
                    if (uiState.searchError != null) {
                        item {
                            Surface(
                                shape = MaterialTheme.shapes.medium,
                                color = MaterialTheme.colorScheme.errorContainer.copy(alpha = 0.45f),
                                modifier = Modifier.fillMaxWidth()
                            ) {
                                Text(
                                    text = uiState.searchError.orEmpty(),
                                    style = MaterialTheme.typography.bodyMedium,
                                    color = MaterialTheme.colorScheme.onSurface,
                                    modifier = Modifier.padding(14.dp)
                                )
                            }
                        }
                    }

                    // 1. Auto-detected Reading Trails from User's own Drive / Offline Shelf (0ms, works offline!)
                    if (uiState.shelfTrails.isNotEmpty()) {
                        item {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                                modifier = Modifier.padding(top = 4.dp)
                            ) {
                                Icon(
                                    imageVector = Icons.Default.FolderOpen,
                                    contentDescription = null,
                                    tint = MaterialTheme.colorScheme.primary,
                                    modifier = Modifier.size(20.dp)
                                )
                                Text(
                                    text = "Trilhas da Sua Estante e Drive",
                                    style = MaterialTheme.typography.titleMedium,
                                    fontWeight = FontWeight.Bold
                                )
                            }
                        }
                        item {
                            LazyRow(
                                horizontalArrangement = Arrangement.spacedBy(12.dp),
                                modifier = Modifier.testTag("trails_shelf_row")
                            ) {
                                items(uiState.shelfTrails, key = { "shelf_${it.title}" }) { shelfTrail ->
                                    ShelfAutoTrailCard(
                                        trail = shelfTrail,
                                        onClick = { viewModel.openPrebuiltTrail(shelfTrail) }
                                    )
                                }
                            }
                        }
                    }

                    // 2. Ready-to-read Curated Chronological Trails (always populated in 0ms, even offline!)
                    item {
                        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                                modifier = Modifier.padding(top = 4.dp)
                            ) {
                                Icon(
                                    imageVector = Icons.Default.Route,
                                    contentDescription = null,
                                    tint = MaterialTheme.colorScheme.secondary,
                                    modifier = Modifier.size(20.dp)
                                )
                                Text(
                                    text = "Trilhas Prontas (${visibleCuratedTrails.size})",
                                    style = MaterialTheme.typography.titleMedium,
                                    fontWeight = FontWeight.Bold
                                )
                            }

                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .horizontalScroll(rememberScrollState()),
                                horizontalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                publisherFilters.forEach { label ->
                                    FilterChip(
                                        selected = selectedPublisherFilter == label,
                                        onClick = { selectedPublisherFilter = label },
                                        label = { Text(label) },
                                        modifier = Modifier
                                            .heightIn(min = 48.dp)
                                            .testTag("trails_filter_${label.lowercase().replace(" ", "_")}")
                                    )
                                }
                            }
                        }
                    }

                    items(visibleCuratedTrails, key = { "curated_${it.title}" }) { curatedTrail ->
                        CuratedTrailCatalogCard(
                            trail = curatedTrail,
                            ownedMatchCount = uiState.curatedOwnedCounts[curatedTrail.title] ?: 0,
                            onClick = { viewModel.openPrebuiltTrail(curatedTrail) }
                        )
                    }
                }
            } else {
                // SAVED TRAILS TAB
                if (uiState.savedTrails.isEmpty()) {
                    item {
                        Surface(
                            shape = MaterialTheme.shapes.large,
                            color = MaterialTheme.colorScheme.surfaceContainer,
                            modifier = Modifier
                                .fillMaxWidth()
                                .border(1.dp, MaterialTheme.colorScheme.outlineVariant, MaterialTheme.shapes.large)
                        ) {
                            Column(
                                modifier = Modifier.padding(20.dp),
                                verticalArrangement = Arrangement.spacedBy(10.dp),
                                horizontalAlignment = Alignment.CenterHorizontally
                            ) {
                                Icon(
                                    imageVector = Icons.Default.BookmarkAdded,
                                    contentDescription = null,
                                    tint = MaterialTheme.colorScheme.primary,
                                    modifier = Modifier.size(40.dp)
                                )
                                Text(
                                    text = "Nenhuma campanha salva ainda",
                                    style = MaterialTheme.typography.titleLarge
                                )
                                Text(
                                    text = "Pesquise uma campanha como \"Guerras Secretas Marvel\" e toque em Salvar Trilha Completa para acompanhar seu progresso e saber sempre qual HQ ler em seguida.",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                                Button(onClick = { viewModel.onTabModeChange(TrailsTabMode.SEARCH) }) {
                                    Text("Pesquisar Campanhas")
                                }
                            }
                        }
                    }
                } else {
                    // Horizontal Selector of Saved Trails
                    item {
                        LazyRow(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                            items(uiState.savedTrails, key = { it.trail.id }) { item ->
                                val selected = item.trail.id == uiState.selectedSavedTrail?.trail?.id
                                Surface(
                                    shape = MaterialTheme.shapes.medium,
                                    color = if (selected) {
                                        MaterialTheme.colorScheme.primaryContainer
                                    } else {
                                        MaterialTheme.colorScheme.surfaceContainer
                                    },
                                    modifier = Modifier
                                        .width(196.dp)
                                        .border(
                                            width = if (selected) 2.dp else 1.dp,
                                            color = if (selected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.outlineVariant,
                                            shape = MaterialTheme.shapes.medium
                                        )
                                        .clip(MaterialTheme.shapes.medium)
                                        .clickable { viewModel.selectSavedTrail(item.trail.id) }
                                ) {
                                    Column(
                                        modifier = Modifier.padding(12.dp),
                                        verticalArrangement = Arrangement.spacedBy(6.dp)
                                    ) {
                                        Text(
                                            text = item.trail.title,
                                            style = MaterialTheme.typography.titleSmall,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis
                                        )
                                        Text(
                                            text = "${item.completedCount}/${item.steps.size} lidas • ${(item.progressFraction * 100).toInt()}%",
                                            style = MaterialTheme.typography.labelSmall,
                                            color = MaterialTheme.colorScheme.secondary
                                        )
                                        LinearProgressIndicator(
                                            progress = { item.progressFraction },
                                            modifier = Modifier
                                                .fillMaxWidth()
                                                .height(4.dp)
                                                .clip(RoundedCornerShape(4.dp))
                                        )
                                    }
                                }
                            }
                        }
                    }

                    uiState.selectedSavedTrail?.let { activeTrail ->
                        val nextMatchedComic = activeTrail.nextUnreadStep?.let { next ->
                            uiState.matchedComicsByStepKey["saved_${next.id}"]
                                ?: next.linkedComicId?.let { id -> uiState.comicsById[id] }
                        }
                        // Active Saved Trail Header + "Next Up" Spotlight
                        item {
                            SavedTrailOverviewCard(
                                trailWithSteps = activeTrail,
                                nextMatchedUserComic = nextMatchedComic,
                                onOpenUserComic = onOpenUserComic,
                                onGoogleSearchNext = { step ->
                                    onSearchInDiscover(step.issueTitle)
                                },
                                onDeleteTrail = {
                                    viewModel.deleteSavedTrail(activeTrail.trail.id, activeTrail.trail.title)
                                }
                            )
                        }

                        // Full Interactive Campaign Checklist
                        itemsIndexed(activeTrail.orderedSteps, key = { _, step -> step.id }) { idx, step ->
                            val matchedComic = uiState.matchedComicsByStepKey["saved_${step.id}"]
                                ?: step.linkedComicId?.let { id -> uiState.comicsById[id] }
                            SavedTrailStepRow(
                                stepNumber = idx + 1,
                                step = step,
                                isNextUp = activeTrail.nextUnreadStep?.id == step.id,
                                matchedUserComic = matchedComic,
                                onToggleRead = { viewModel.toggleStepRead(step) },
                                onOpenUserComic = onOpenUserComic,
                                onStreamArchive = { url, identifier ->
                                    onOpenOnlineStream(
                                        OnlineStreamRequest(
                                            title = step.issueTitle,
                                            archiveUrl = url,
                                            format = if (url.lowercase().endsWith(".cbr")) "CBR" else "CBZ",
                                            archiveIdentifier = identifier
                                        ),
                                        false
                                    )
                                },
                                onSearchInDiscover = { onSearchInDiscover(step.issueTitle) }
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun DiscoveredCampaignHeaderCard(
    trail: DiscoveredReadingTrail,
    onSaveFullCampaign: () -> Unit
) {
    Surface(
        shape = MaterialTheme.shapes.large,
        color = MaterialTheme.colorScheme.surfaceContainer,
        modifier = Modifier
            .fillMaxWidth()
            .border(1.dp, MaterialTheme.colorScheme.primary.copy(alpha = 0.5f), MaterialTheme.shapes.large)
    ) {
        Column(
            modifier = Modifier
                .background(
                    Brush.verticalGradient(
                        listOf(
                            MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.25f),
                            MaterialTheme.colorScheme.surfaceContainer
                        )
                    )
                )
                .padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Row(
                horizontalArrangement = Arrangement.spacedBy(12.dp),
                verticalAlignment = Alignment.Top
            ) {
                if (!trail.coverUrl.isNullOrBlank()) {
                    AsyncImage(
                        model = trail.coverUrl,
                        contentDescription = trail.title,
                        contentScale = ContentScale.Crop,
                        modifier = Modifier
                            .width(84.dp)
                            .aspectRatio(0.68f)
                            .clip(MaterialTheme.shapes.small)
                    )
                }
                Column(
                    modifier = Modifier.weight(1f),
                    verticalArrangement = Arrangement.spacedBy(4.dp)
                ) {
                    Text(
                        text = trail.universeOrPublisher.uppercase(),
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.secondary,
                        fontWeight = FontWeight.Bold
                    )
                    Text(
                        text = trail.title,
                        style = MaterialTheme.typography.headlineSmall
                    )
                    Text(
                        text = "${trail.steps.size} HQs/edições organizadas em ordem de leitura",
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.tertiary
                    )
                }
            }

            Text(
                text = trail.summary,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 4,
                overflow = TextOverflow.Ellipsis
            )

            Button(
                onClick = onSaveFullCampaign,
                modifier = Modifier
                    .fillMaxWidth()
                    .height(48.dp)
                    .testTag("trails_save_campaign_button")
            ) {
                Icon(Icons.Default.BookmarkAdded, contentDescription = null)
                Spacer(modifier = Modifier.width(8.dp))
                Text("Salvar Trilha Completa (${trail.steps.size} HQs)")
            }
        }
    }
}

@Composable
private fun DiscoveredTrailStepCard(
    stepNumber: Int,
    step: DiscoveredTrailStep,
    matchedUserComic: ComicEntity?,
    onOpenUserComic: (ComicEntity) -> Unit,
    onStreamArchive: (String, String?) -> Unit,
    onGoogleSearchIssue: () -> Unit
) {
    Surface(
        shape = MaterialTheme.shapes.medium,
        color = MaterialTheme.colorScheme.surfaceContainer,
        modifier = Modifier
            .fillMaxWidth()
            .border(
                width = if (matchedUserComic != null) 1.5.dp else 1.dp,
                color = if (matchedUserComic != null) MaterialTheme.colorScheme.primary.copy(alpha = 0.65f) else MaterialTheme.colorScheme.outlineVariant,
                shape = MaterialTheme.shapes.medium
            )
    ) {
        Row(
            modifier = Modifier.padding(12.dp),
            horizontalArrangement = Arrangement.spacedBy(12.dp),
            verticalAlignment = Alignment.Top
        ) {
            Box(
                modifier = Modifier
                    .size(32.dp)
                    .clip(CircleShape)
                    .background(MaterialTheme.colorScheme.primary),
                contentAlignment = Alignment.Center
            ) {
                Text(
                    text = "$stepNumber",
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.onPrimary,
                    fontWeight = FontWeight.Bold
                )
            }

            Column(
                modifier = Modifier.weight(1f),
                verticalArrangement = Arrangement.spacedBy(4.dp)
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    Surface(
                        shape = RoundedCornerShape(6.dp),
                        color = MaterialTheme.colorScheme.secondaryContainer
                    ) {
                        Text(
                            text = step.phaseLabel,
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSecondaryContainer,
                            modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp)
                        )
                    }
                    if (matchedUserComic != null) {
                        Surface(
                            shape = RoundedCornerShape(6.dp),
                            color = MaterialTheme.colorScheme.primaryContainer
                        ) {
                            Text(
                                text = if (matchedUserComic.isCloudOnly) "No seu Drive" else "Na sua estante",
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onPrimaryContainer,
                                fontWeight = FontWeight.Bold,
                                modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp)
                            )
                        }
                    }
                    if (step.year.isNotBlank()) {
                        Text(
                            text = step.year,
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }

                Text(
                    text = step.issueTitle,
                    style = MaterialTheme.typography.titleMedium,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis
                )
                if (step.notes.isNotBlank()) {
                    Text(
                        text = step.notes,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis
                    )
                }

                Spacer(modifier = Modifier.height(4.dp))

                Row(
                    modifier = Modifier.horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    if (matchedUserComic != null) {
                        Button(
                            onClick = { onOpenUserComic(matchedUserComic) },
                            contentPadding = PaddingValues(horizontal = 14.dp, vertical = 8.dp),
                            modifier = Modifier.testTag("trails_open_owned_${matchedUserComic.id}")
                        ) {
                            Icon(Icons.Default.PlayArrow, contentDescription = null, modifier = Modifier.size(16.dp))
                            Spacer(modifier = Modifier.width(6.dp))
                            Text(if (matchedUserComic.isCloudOnly) "Abrir do Meu Drive" else "Ler da Estante")
                        }
                    } else {
                        if (!step.archiveDownloadUrl.isNullOrBlank()) {
                            Button(
                                onClick = { onStreamArchive(step.archiveDownloadUrl, step.archiveIdentifier) },
                                colors = ButtonDefaults.buttonColors(
                                    containerColor = MaterialTheme.colorScheme.tertiary,
                                    contentColor = MaterialTheme.colorScheme.onTertiary
                                ),
                                contentPadding = PaddingValues(horizontal = 12.dp, vertical = 6.dp)
                            ) {
                                Icon(Icons.Default.Stream, contentDescription = null, modifier = Modifier.size(16.dp))
                                Spacer(modifier = Modifier.width(4.dp))
                                Text("Ler Online")
                            }
                        }
                        OutlinedButton(
                            onClick = onGoogleSearchIssue,
                            contentPadding = PaddingValues(horizontal = 12.dp, vertical = 6.dp)
                        ) {
                            Icon(Icons.Default.Explore, contentDescription = null, modifier = Modifier.size(16.dp))
                            Spacer(modifier = Modifier.width(6.dp))
                            Text("Baixar / Buscar HQ")
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun SavedTrailOverviewCard(
    trailWithSteps: ReadingTrailWithSteps,
    nextMatchedUserComic: ComicEntity?,
    onOpenUserComic: (ComicEntity) -> Unit,
    onGoogleSearchNext: (ReadingTrailStepEntity) -> Unit,
    onDeleteTrail: () -> Unit
) {
    val nextStep = trailWithSteps.nextUnreadStep

    Surface(
        shape = MaterialTheme.shapes.large,
        color = MaterialTheme.colorScheme.surfaceContainer,
        modifier = Modifier
            .fillMaxWidth()
            .border(1.dp, MaterialTheme.colorScheme.secondary.copy(alpha = 0.5f), MaterialTheme.shapes.large)
    ) {
        Column(
            modifier = Modifier.padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = trailWithSteps.trail.universeOrPublisher.uppercase(),
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.secondary,
                        fontWeight = FontWeight.Bold
                    )
                    Text(
                        text = trailWithSteps.trail.title,
                        style = MaterialTheme.typography.headlineSmall
                    )
                }
                IconButton(onClick = onDeleteTrail) {
                    Icon(
                        imageVector = Icons.Default.DeleteOutline,
                        contentDescription = "Remover trilha salva",
                        tint = MaterialTheme.colorScheme.error
                    )
                }
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Text(
                    text = "${trailWithSteps.completedCount} de ${trailWithSteps.steps.size} HQs concluídas",
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                Text(
                    text = "${(trailWithSteps.progressFraction * 100).toInt()}%",
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.secondary,
                    fontWeight = FontWeight.Bold
                )
            }
            LinearProgressIndicator(
                progress = { trailWithSteps.progressFraction },
                modifier = Modifier
                    .fillMaxWidth()
                    .height(6.dp)
                    .clip(RoundedCornerShape(4.dp))
            )

            if (nextStep != null) {
                Surface(
                    shape = MaterialTheme.shapes.medium,
                    color = MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.45f),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Column(
                        modifier = Modifier.padding(12.dp),
                        verticalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        Text(
                            text = "PRÓXIMO NA TRILHA (#${nextStep.orderIndex + 1} • ${nextStep.phaseLabel})",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.secondary,
                            fontWeight = FontWeight.Bold
                        )
                        Text(
                            text = nextStep.issueTitle,
                            style = MaterialTheme.typography.titleMedium
                        )
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            if (nextMatchedUserComic != null) {
                                Button(
                                    onClick = { onOpenUserComic(nextMatchedUserComic) },
                                    contentPadding = PaddingValues(horizontal = 14.dp, vertical = 8.dp)
                                ) {
                                    Icon(Icons.Default.PlayArrow, contentDescription = null, modifier = Modifier.size(18.dp))
                                    Spacer(modifier = Modifier.width(6.dp))
                                    Text(if (nextMatchedUserComic.isCloudOnly) "Abrir do Meu Drive" else "Ler da Estante")
                                }
                            } else {
                                OutlinedButton(
                                    onClick = { onGoogleSearchNext(nextStep) },
                                    contentPadding = PaddingValues(horizontal = 12.dp, vertical = 8.dp)
                                ) {
                                    Icon(Icons.Default.Explore, contentDescription = null, modifier = Modifier.size(16.dp))
                                    Spacer(modifier = Modifier.width(6.dp))
                                    Text("Baixar / Buscar HQ")
                                }
                            }
                        }
                    }
                }
            } else {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Icon(Icons.Default.CheckCircle, contentDescription = null, tint = MaterialTheme.colorScheme.secondary)
                    Text(
                        text = "Campanha 100% concluída!",
                        style = MaterialTheme.typography.titleSmall,
                        color = MaterialTheme.colorScheme.secondary
                    )
                }
            }
        }
    }
}

@Composable
private fun SavedTrailStepRow(
    stepNumber: Int,
    step: ReadingTrailStepEntity,
    isNextUp: Boolean,
    matchedUserComic: ComicEntity?,
    onToggleRead: () -> Unit,
    onOpenUserComic: (ComicEntity) -> Unit,
    onStreamArchive: (String, String?) -> Unit,
    onSearchInDiscover: () -> Unit
) {
    Surface(
        shape = MaterialTheme.shapes.medium,
        color = if (isNextUp) {
            MaterialTheme.colorScheme.surfaceContainerHigh
        } else {
            MaterialTheme.colorScheme.surfaceContainer
        },
        modifier = Modifier
            .fillMaxWidth()
            .border(
                width = if (isNextUp) 1.5.dp else 1.dp,
                color = if (isNextUp) MaterialTheme.colorScheme.secondary else MaterialTheme.colorScheme.outlineVariant,
                shape = MaterialTheme.shapes.medium
            )
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 8.dp, vertical = 10.dp),
            verticalAlignment = Alignment.Top,
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Checkbox(
                checked = step.isRead,
                onCheckedChange = { onToggleRead() }
            )

            Column(
                modifier = Modifier
                    .weight(1f)
                    .padding(end = 6.dp),
                verticalArrangement = Arrangement.spacedBy(4.dp)
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    Text(
                        text = "#$stepNumber • ${step.phaseLabel}",
                        style = MaterialTheme.typography.labelSmall,
                        color = if (isNextUp) MaterialTheme.colorScheme.secondary else MaterialTheme.colorScheme.tertiary,
                        fontWeight = FontWeight.Bold
                    )
                    if (matchedUserComic != null) {
                        Surface(
                            shape = RoundedCornerShape(4.dp),
                            color = MaterialTheme.colorScheme.primaryContainer
                        ) {
                            Text(
                                text = if (matchedUserComic.isCloudOnly) "No seu Drive" else "Na sua estante",
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onPrimaryContainer,
                                fontWeight = FontWeight.Bold,
                                modifier = Modifier.padding(horizontal = 5.dp, vertical = 1.dp)
                            )
                        }
                    }
                    if (isNextUp) {
                        Surface(
                            shape = RoundedCornerShape(4.dp),
                            color = MaterialTheme.colorScheme.secondary
                        ) {
                            Text(
                                text = "PRÓXIMO",
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSecondary,
                                fontWeight = FontWeight.Bold,
                                modifier = Modifier.padding(horizontal = 5.dp, vertical = 1.dp)
                            )
                        }
                    }
                }

                Text(
                    text = step.issueTitle,
                    style = MaterialTheme.typography.titleSmall,
                    textDecoration = if (step.isRead) TextDecoration.LineThrough else TextDecoration.None,
                    color = if (step.isRead) MaterialTheme.colorScheme.onSurfaceVariant else MaterialTheme.colorScheme.onSurface
                )

                Row(
                    modifier = Modifier.horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    if (matchedUserComic != null) {
                        Button(
                            onClick = { onOpenUserComic(matchedUserComic) },
                            contentPadding = PaddingValues(horizontal = 12.dp, vertical = 6.dp)
                        ) {
                            Icon(Icons.Default.PlayArrow, contentDescription = null, modifier = Modifier.size(15.dp))
                            Spacer(modifier = Modifier.width(4.dp))
                            Text(if (matchedUserComic.isCloudOnly) "Abrir do Meu Drive" else "Ler da Estante")
                        }
                    } else {
                        if (!step.archiveDownloadUrl.isNullOrBlank()) {
                            OutlinedButton(
                                onClick = { onStreamArchive(step.archiveDownloadUrl, step.archiveIdentifier) },
                                contentPadding = PaddingValues(horizontal = 10.dp, vertical = 4.dp)
                            ) {
                                Icon(Icons.Default.Stream, contentDescription = null, modifier = Modifier.size(15.dp))
                                Spacer(modifier = Modifier.width(4.dp))
                                Text("Ler Online")
                            }
                        }
                        OutlinedButton(
                            onClick = onSearchInDiscover,
                            contentPadding = PaddingValues(horizontal = 10.dp, vertical = 4.dp)
                        ) {
                            Icon(Icons.Default.Explore, contentDescription = null, modifier = Modifier.size(14.dp))
                            Spacer(modifier = Modifier.width(4.dp))
                            Text("Baixar HQ no App")
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun ShelfAutoTrailCard(
    trail: DiscoveredReadingTrail,
    onClick: () -> Unit
) {
    Surface(
        shape = MaterialTheme.shapes.large,
        color = MaterialTheme.colorScheme.surfaceContainerHigh,
        modifier = Modifier
            .width(236.dp)
            .border(1.dp, MaterialTheme.colorScheme.primary.copy(alpha = 0.45f), MaterialTheme.shapes.large)
            .clip(MaterialTheme.shapes.large)
            .clickable(onClick = onClick)
            .testTag("trails_shelf_card_${trail.title.lowercase().replace(" ", "_")}")
    ) {
        Column(
            modifier = Modifier.padding(14.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                Surface(
                    shape = RoundedCornerShape(6.dp),
                    color = MaterialTheme.colorScheme.primaryContainer
                ) {
                    Text(
                        text = "${trail.steps.size} HQs na sequência",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onPrimaryContainer,
                        fontWeight = FontWeight.Bold,
                        modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp)
                    )
                }
            }
            Text(
                text = trail.title,
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.SemiBold,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis
            )
            Text(
                text = trail.summary,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis
            )
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(4.dp)
            ) {
                Icon(
                    imageVector = Icons.Default.AutoStories,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.primary,
                    modifier = Modifier.size(16.dp)
                )
                Text(
                    text = "Abrir trilha da pasta",
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.primary,
                    fontWeight = FontWeight.SemiBold
                )
            }
        }
    }
}

@Composable
private fun CuratedTrailCatalogCard(
    trail: DiscoveredReadingTrail,
    ownedMatchCount: Int,
    onClick: () -> Unit
) {
    Surface(
        shape = MaterialTheme.shapes.large,
        color = MaterialTheme.colorScheme.surfaceContainer,
        modifier = Modifier
            .fillMaxWidth()
            .border(
                width = if (ownedMatchCount > 0) 1.5.dp else 1.dp,
                color = if (ownedMatchCount > 0) {
                    MaterialTheme.colorScheme.primary.copy(alpha = 0.55f)
                } else {
                    MaterialTheme.colorScheme.outlineVariant
                },
                shape = MaterialTheme.shapes.large
            )
            .clip(MaterialTheme.shapes.large)
            .clickable(onClick = onClick)
            .testTag("trails_curated_card_${trail.title.lowercase().replace(" ", "_")}")
    ) {
        Column(
            modifier = Modifier.padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Surface(
                    shape = RoundedCornerShape(6.dp),
                    color = MaterialTheme.colorScheme.secondaryContainer
                ) {
                    Text(
                        text = trail.universeOrPublisher.uppercase(),
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSecondaryContainer,
                        fontWeight = FontWeight.Bold,
                        modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp)
                    )
                }
                Row(
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    if (ownedMatchCount > 0) {
                        Surface(
                            shape = RoundedCornerShape(6.dp),
                            color = MaterialTheme.colorScheme.primaryContainer
                        ) {
                            Text(
                                text = "$ownedMatchCount na estante",
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onPrimaryContainer,
                                fontWeight = FontWeight.Bold,
                                modifier = Modifier.padding(horizontal = 7.dp, vertical = 3.dp)
                            )
                        }
                    }
                    Text(
                        text = "${trail.steps.size} etapas",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.tertiary,
                        fontWeight = FontWeight.SemiBold
                    )
                }
            }

            Text(
                text = trail.title,
                style = MaterialTheme.typography.titleLarge,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis
            )

            Text(
                text = trail.summary,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 3,
                overflow = TextOverflow.Ellipsis
            )

            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                Icon(
                    imageVector = Icons.Default.PlayArrow,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.primary,
                    modifier = Modifier.size(18.dp)
                )
                Text(
                    text = "Ver ordem completa de leitura",
                    style = MaterialTheme.typography.labelLarge,
                    color = MaterialTheme.colorScheme.primary,
                    fontWeight = FontWeight.SemiBold
                )
            }
        }
    }
}
