package com.example.ui.screens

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
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.BookmarkAdded
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.DeleteOutline
import androidx.compose.material.icons.filled.Explore
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Route
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.Stream
import androidx.compose.material3.AssistChip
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
import androidx.compose.runtime.remember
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

    LaunchedEffect(uiState.snackbarMessage) {
        uiState.snackbarMessage?.let { msg ->
            snackbarHostState.showSnackbar(msg)
            viewModel.clearSnackbar()
        }
    }

    val iconicCampaigns = remember {
        listOf(
            "Guerras Secretas (Marvel)" to "Guerras Secretas Marvel",
            "Guerra Civil (Marvel)" to "Guerra Civil Marvel",
            "Desafio Infinito" to "Desafio Infinito Marvel",
            "Crise nas Infinitas Terras" to "Crise nas Infinitas Terras DC",
            "Ponto de Ignição (Flashpoint)" to "Ponto de Ignição DC",
            "Planeta Hulk" to "Planeta Hulk Marvel",
            "Dinastia M" to "Dinastia M Marvel",
            "Sandman" to "Sandman Vertigo"
        )
    }

    Scaffold(
        containerColor = MaterialTheme.colorScheme.background,
        snackbarHost = { SnackbarHost(snackbarHostState) }
    ) { innerPadding ->
        LazyColumn(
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
                        text = "Pesquise uma saga completa na internet, salve a ordem de leitura e saiba sempre qual é a próxima HQ",
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }

            // Tab Switcher: Search Online Campaigns vs My Saved Trails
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
                                .testTag("trails_tab_${tab.name.lowercase()}")
                        )
                    }
                }
            }

            if (uiState.tabMode == TrailsTabMode.SEARCH) {
                // Search Bar + Quick Saga Chips
                item {
                    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                        OutlinedTextField(
                            value = uiState.searchQuery,
                            onValueChange = viewModel::onQueryChange,
                            placeholder = { Text("Ex: Guerras Secretas Marvel, Guerra Civil…") },
                            singleLine = true,
                            shape = MaterialTheme.shapes.large,
                            keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
                            keyboardActions = KeyboardActions(onSearch = { viewModel.searchCampaign() }),
                            trailingIcon = {
                                IconButton(
                                    onClick = { viewModel.searchCampaign() },
                                    modifier = Modifier.testTag("trails_search_submit")
                                ) {
                                    Icon(Icons.Default.Search, contentDescription = "Pesquisar campanha")
                                }
                            },
                            modifier = Modifier
                                .fillMaxWidth()
                                .testTag("trails_search_input")
                        )

                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .horizontalScroll(rememberScrollState()),
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            iconicCampaigns.forEach { (label, query) ->
                                AssistChip(
                                    onClick = { viewModel.searchCampaign(query) },
                                    label = { Text(label) }
                                )
                            }
                        }
                    }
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
                } else if (uiState.searchError != null) {
                    item {
                        Surface(
                            shape = MaterialTheme.shapes.medium,
                            color = MaterialTheme.colorScheme.surfaceContainer,
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Text(
                                text = uiState.searchError.orEmpty(),
                                style = MaterialTheme.typography.bodyMedium,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                modifier = Modifier.padding(16.dp)
                            )
                        }
                    }
                } else if (uiState.discoveredTrail != null) {
                    val trail = uiState.discoveredTrail!!
                    item {
                        DiscoveredCampaignHeaderCard(
                            trail = trail,
                            onSaveFullCampaign = viewModel::saveDiscoveredTrail
                        )
                    }

                    itemsIndexed(trail.steps, key = { idx, s -> "${idx}_${s.issueTitle}" }) { idx, step ->
                        val matchedComic = uiState.matchedComicsByStepKey["disc_${step.orderIndex}_${step.issueTitle}"]
                            ?: step.matchedOfflineComicId?.let { id -> uiState.offlineComics.firstOrNull { it.id == id } }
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
                                    imageVector = Icons.Default.Route,
                                    contentDescription = null,
                                    tint = MaterialTheme.colorScheme.secondary,
                                    modifier = Modifier.size(44.dp)
                                )
                                Text(
                                    text = "Descubra a ordem certa de qualquer saga",
                                    style = MaterialTheme.typography.titleLarge
                                )
                                Text(
                                    text = "Toque em uma campanha acima ou digite o nome de qualquer arco (Marvel, DC, Vertigo, Mangás) para montar a trilha completa com links de pesquisa e salvar no app.",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                        }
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
                                ?: next.linkedComicId?.let { id -> uiState.offlineComics.firstOrNull { it.id == id } }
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
                                ?: step.linkedComicId?.let { id -> uiState.offlineComics.firstOrNull { it.id == id } }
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
