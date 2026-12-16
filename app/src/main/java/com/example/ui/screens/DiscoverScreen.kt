package com.example.ui.screens

import androidx.compose.foundation.background
import androidx.compose.foundation.border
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
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.OpenInNew
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.CloudDownload
import androidx.compose.material.icons.filled.DeleteOutline
import androidx.compose.material.icons.filled.FolderSpecial
import androidx.compose.material.icons.filled.Link
import androidx.compose.material.icons.filled.MenuBook
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Public
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.Stream
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.AssistChip
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import coil.compose.AsyncImage
import com.example.R
import com.example.data.archive.ComicMetadataParser
import com.example.data.local.BuiltInRepositories
import com.example.data.local.ComicRepositorySource
import com.example.data.local.SaveDestination
import com.example.data.repository.CatalogComicItem
import com.example.data.repository.OnlineDownloadableComic
import com.example.ui.components.ActiveTransfersBanner
import com.example.ui.components.openSafeHttpsInBrowser
import com.example.ui.viewmodel.DiscoverMode
import com.example.ui.viewmodel.DiscoverViewModel
import com.example.ui.viewmodel.OnlineStreamRequest

@Composable
fun DiscoverScreen(
    viewModel: DiscoverViewModel,
    initialSearchQuery: String?,
    onConsumeInitialQuery: () -> Unit,
    onOpenReader: (Long) -> Unit,
    onOpenOnlineStream: (OnlineStreamRequest, Boolean) -> Unit
) {
    val uiState by viewModel.uiState.collectAsStateWithLifecycle()
    val snackbarHostState = remember { SnackbarHostState() }
    val context = LocalContext.current
    var showAddRepoDialog by remember { mutableStateOf(false) }

    LaunchedEffect(initialSearchQuery) {
        if (!initialSearchQuery.isNullOrBlank()) {
            viewModel.submitSearch(initialSearchQuery)
            onConsumeInitialQuery()
        }
    }

    LaunchedEffect(uiState.snackbarMessage) {
        uiState.snackbarMessage?.let { msg ->
            snackbarHostState.showSnackbar(msg)
            viewModel.clearSnackbar()
        }
    }

    val quickTopics = remember(uiState.mode) {
        when (uiState.mode) {
            DiscoverMode.REPOSITORIES -> listOf(
                "HQ Nacional" to "HQ nacional",
                "Batman" to "Batman",
                "Sandman" to "Sandman",
                "Mangá PT-BR" to "manga portugues",
                "Webcomic" to "webcomic"
            )
            DiscoverMode.DOWNLOADABLE -> listOf(
                "Super-Heróis" to "superhero comic",
                "Ficção Científica" to "science fiction comic",
                "Aventura Clássica" to "adventure comic",
                "Mistério & Noir" to "detective crime comic",
                "Faroeste" to "western comic"
            )
            DiscoverMode.CATALOG -> listOf(
                "Batman" to "Batman",
                "Sandman" to "Sandman",
                "One Piece" to "One Piece",
                "Berserk" to "Berserk",
                "Watchmen" to "Watchmen",
                "Turma da Mônica" to "Turma da Monica"
            )
        }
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
                        text = stringResource(R.string.discover_title),
                        style = MaterialTheme.typography.headlineLarge
                    )
                    Text(
                        text = "Repertórios PT-BR, leitura online sem baixar e salvamento automático em pastas",
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }

            if (uiState.activeTransfers.isNotEmpty()) {
                item { ActiveTransfersBanner(transfers = uiState.activeTransfers) }
            }

            // Smart Save Destination quick switcher
            item {
                Surface(
                    shape = MaterialTheme.shapes.medium,
                    color = MaterialTheme.colorScheme.surfaceContainer,
                    modifier = Modifier
                        .fillMaxWidth()
                        .border(1.dp, MaterialTheme.colorScheme.outlineVariant, MaterialTheme.shapes.medium)
                ) {
                    Column(
                        modifier = Modifier.padding(12.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            Icon(
                                imageVector = Icons.Default.FolderSpecial,
                                contentDescription = null,
                                tint = MaterialTheme.colorScheme.secondary,
                                modifier = Modifier.size(18.dp)
                            )
                            Text(
                                text = "Salvar automaticamente com Pasta Inteligente em:",
                                style = MaterialTheme.typography.labelLarge
                            )
                        }
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .horizontalScroll(rememberScrollState()),
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            SaveDestination.entries.forEach { dest ->
                                FilterChip(
                                    selected = uiState.saveDestination == dest,
                                    onClick = { viewModel.onSelectSaveDestination(dest) },
                                    label = { Text(dest.shortLabel) },
                                    modifier = Modifier.testTag("discover_dest_${dest.name.lowercase()}")
                                )
                            }
                        }
                    }
                }
            }

            // Mode switcher + Search input + Curated topic chips
            item {
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .horizontalScroll(rememberScrollState()),
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        DiscoverMode.entries.forEach { mode ->
                            FilterChip(
                                selected = uiState.mode == mode,
                                onClick = { viewModel.onModeChange(mode) },
                                label = { Text(mode.labelPt) },
                                modifier = Modifier.testTag("discover_mode_${mode.name.lowercase()}")
                            )
                        }
                    }

                    OutlinedTextField(
                        value = uiState.query,
                        onValueChange = viewModel::onQueryChange,
                        placeholder = {
                            Text(
                                when (uiState.mode) {
                                    DiscoverMode.REPOSITORIES -> "Pesquisar volume ou HQ nos repertórios…"
                                    DiscoverMode.DOWNLOADABLE -> "Buscar HQs abertas em CBR/CBZ…"
                                    DiscoverMode.CATALOG -> "Pesquisar série, capas ou volumes…"
                                }
                            )
                        },
                        singleLine = true,
                        shape = MaterialTheme.shapes.large,
                        keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
                        keyboardActions = KeyboardActions(onSearch = { viewModel.submitSearch() }),
                        trailingIcon = {
                            IconButton(
                                onClick = { viewModel.submitSearch() },
                                modifier = Modifier.testTag("discover_search_submit")
                            ) {
                                Icon(Icons.Default.Search, contentDescription = "Pesquisar")
                            }
                        },
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("discover_search_input")
                    )

                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .horizontalScroll(rememberScrollState()),
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        quickTopics.forEach { (label, queryVal) ->
                            AssistChip(
                                onClick = { viewModel.submitSearch(queryVal) },
                                label = { Text(label) }
                            )
                        }
                    }
                }
            }

            // MODE 1: PT-BR Repositories + Google Site-Scoped Search + Safe Direct Archive Downloader
            if (uiState.mode == DiscoverMode.REPOSITORIES) {
                item {
                    val activeQuery = uiState.query.trim().ifBlank { "quadrinhos gratis portugues" }
                    Surface(
                        shape = MaterialTheme.shapes.large,
                        color = MaterialTheme.colorScheme.surfaceContainer,
                        modifier = Modifier
                            .fillMaxWidth()
                            .border(
                                1.dp,
                                MaterialTheme.colorScheme.primary.copy(alpha = 0.45f),
                                MaterialTheme.shapes.large
                            )
                    ) {
                        Column(
                            modifier = Modifier.padding(16.dp),
                            verticalArrangement = Arrangement.spacedBy(10.dp)
                        ) {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                Icon(
                                    imageVector = Icons.Default.Public,
                                    contentDescription = null,
                                    tint = MaterialTheme.colorScheme.primary
                                )
                                Text(
                                    text = "Busca Google nos Repertórios",
                                    style = MaterialTheme.typography.titleMedium
                                )
                            }
                            Text(
                                text = "Pesquisa automaticamente dentro de Digital Comics, Zinnes, WEBTOON, Tapas, Archive.org e seus repertórios personalizados.",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                            Button(
                                onClick = {
                                    val url = BuiltInRepositories.buildCombinedGoogleSearchUrl(
                                        activeQuery,
                                        uiState.repositories
                                    )
                                    openSafeHttpsInBrowser(context, url)
                                },
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .height(48.dp)
                                    .testTag("discover_google_all_repos_button")
                            ) {
                                Icon(Icons.AutoMirrored.Filled.OpenInNew, contentDescription = null, modifier = Modifier.size(18.dp))
                                Spacer(modifier = Modifier.width(8.dp))
                                Text(
                                    if (uiState.query.isBlank()) {
                                        "Pesquisar no Google nestes Repertórios"
                                    } else {
                                        "Buscar \"${uiState.query.trim()}\" no Google"
                                    },
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                            }
                        }
                    }
                }

                // Safe Direct HTTPS .CBZ/.CBR Downloader + Streamer
                item {
                    Surface(
                        shape = MaterialTheme.shapes.large,
                        color = MaterialTheme.colorScheme.surfaceContainer,
                        modifier = Modifier
                            .fillMaxWidth()
                            .border(1.dp, MaterialTheme.colorScheme.outlineVariant, MaterialTheme.shapes.large)
                    ) {
                        Column(
                            modifier = Modifier.padding(16.dp),
                            verticalArrangement = Arrangement.spacedBy(10.dp)
                        ) {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                Icon(
                                    imageVector = Icons.Default.Link,
                                    contentDescription = null,
                                    tint = MaterialTheme.colorScheme.tertiary
                                )
                                Text(
                                    text = "Baixar ou Ler Online via Link (.CBZ/.CBR)",
                                    style = MaterialTheme.typography.titleMedium
                                )
                            }
                            Text(
                                text = "Cole o link HTTPS de um arquivo .CBZ/.CBR: o QuadriBox valida a segurança do arquivo e salva automaticamente na pasta da série (ou cria se não existir).",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                            OutlinedTextField(
                                value = uiState.directUrlInput,
                                onValueChange = viewModel::onDirectUrlChange,
                                placeholder = { Text("https://…/quadrinho.cbz") },
                                singleLine = true,
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .testTag("discover_direct_url_input")
                            )
                            OutlinedTextField(
                                value = uiState.directSeriesHintInput,
                                onValueChange = viewModel::onDirectSeriesHintChange,
                                placeholder = { Text("Nome da série/pasta (opcional — auto-detectado)") },
                                singleLine = true,
                                modifier = Modifier.fillMaxWidth()
                            )
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                Button(
                                    onClick = viewModel::downloadDirectSafeUrl,
                                    enabled = !uiState.isDownloadingDirectUrl && uiState.directUrlInput.isNotBlank(),
                                    modifier = Modifier
                                        .weight(1f)
                                        .height(48.dp)
                                        .testTag("discover_direct_download_button")
                                ) {
                                    if (uiState.isDownloadingDirectUrl) {
                                        CircularProgressIndicator(modifier = Modifier.size(18.dp), strokeWidth = 2.dp)
                                    } else {
                                        Icon(Icons.Default.CloudDownload, contentDescription = null, modifier = Modifier.size(18.dp))
                                        Spacer(modifier = Modifier.width(6.dp))
                                        Text("Baixar Seguro")
                                    }
                                }
                                OutlinedButton(
                                    onClick = {
                                        val url = uiState.directUrlInput.trim()
                                        if (url.isNotBlank()) {
                                            val title = uiState.directSeriesHintInput.trim().ifBlank { "Leitura Online" }
                                            onOpenOnlineStream(
                                                OnlineStreamRequest(
                                                    title = title,
                                                    archiveUrl = url,
                                                    format = if (url.lowercase().endsWith(".cbr")) "CBR" else "CBZ"
                                                ),
                                                false
                                            )
                                        }
                                    },
                                    enabled = uiState.directUrlInput.isNotBlank(),
                                    modifier = Modifier
                                        .weight(1f)
                                        .height(48.dp)
                                        .testTag("discover_direct_stream_button")
                                ) {
                                    Icon(Icons.Default.Stream, contentDescription = null, modifier = Modifier.size(18.dp))
                                    Spacer(modifier = Modifier.width(6.dp))
                                    Text("Ler Online")
                                }
                            }
                        }
                    }
                }

                // Header for Repository Sources list + Add Custom button
                item {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Text(
                            text = "Plataformas e Repertórios (${uiState.repositories.size})",
                            style = MaterialTheme.typography.titleLarge
                        )
                        OutlinedButton(
                            onClick = { showAddRepoDialog = true },
                            contentPadding = PaddingValues(horizontal = 12.dp, vertical = 6.dp),
                            modifier = Modifier.testTag("discover_add_repo_button")
                        ) {
                            Icon(Icons.Default.Add, contentDescription = null, modifier = Modifier.size(16.dp))
                            Spacer(modifier = Modifier.width(4.dp))
                            Text("Adicionar")
                        }
                    }
                }

                items(uiState.repositories, key = { it.id }) { repo ->
                    RepositorySourceCard(
                        repo = repo,
                        searchQuery = uiState.query.trim(),
                        onOpenSite = { openSafeHttpsInBrowser(context, repo.baseUrl) },
                        onGoogleSearchSite = {
                            val q = uiState.query.trim().ifBlank { "quadrinhos" }
                            openSafeHttpsInBrowser(context, repo.buildGoogleSiteSearchUrl(q))
                        },
                        onBrowseArchiveDirect = if (repo.supportsDirectArchive) {
                            { viewModel.onModeChange(DiscoverMode.DOWNLOADABLE) }
                        } else null,
                        onRemoveCustom = if (repo.isCustom) {
                            { viewModel.removeCustomRepository(repo.domain) }
                        } else null
                    )
                }
            } else if (uiState.isLoading) {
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
                                text = "Pesquisando acervos online…",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                    }
                }
            } else if (uiState.error != null) {
                item {
                    Surface(
                        shape = MaterialTheme.shapes.medium,
                        color = MaterialTheme.colorScheme.surfaceContainer,
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Text(
                            text = uiState.error.orEmpty(),
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.padding(16.dp)
                        )
                    }
                }
            } else if (uiState.mode == DiscoverMode.DOWNLOADABLE) {
                items(uiState.downloadableComics, key = { it.id }) { comic ->
                    val savedId = uiState.downloadedExternalIds["ia_${comic.id}"]
                    DownloadableComicRowCard(
                        item = comic,
                        downloadedComicId = savedId,
                        onDownload = { viewModel.downloadComic(comic) },
                        onStreamOnline = {
                            onOpenOnlineStream(
                                OnlineStreamRequest(
                                    title = comic.title,
                                    archiveUrl = comic.downloadUrl,
                                    format = comic.format,
                                    archiveIdentifier = comic.id,
                                    downloadableComic = comic
                                ),
                                false
                            )
                        },
                        onStreamWhileDownloading = {
                            onOpenOnlineStream(
                                OnlineStreamRequest(
                                    title = comic.title,
                                    archiveUrl = comic.downloadUrl,
                                    format = comic.format,
                                    archiveIdentifier = comic.id,
                                    downloadableComic = comic
                                ),
                                true
                            )
                        },
                        onOpenOffline = { if (savedId != null) onOpenReader(savedId) }
                    )
                }
            } else {
                items(uiState.catalogItems, key = { it.id }) { catalogItem ->
                    CatalogComicRowCard(
                        item = catalogItem,
                        onSearchDownload = {
                            viewModel.onModeChange(DiscoverMode.DOWNLOADABLE)
                            viewModel.submitSearch(catalogItem.title)
                        },
                        onSearchGoogleRepos = {
                            val url = BuiltInRepositories.buildCombinedGoogleSearchUrl(
                                catalogItem.title,
                                uiState.repositories
                            )
                            openSafeHttpsInBrowser(context, url)
                        }
                    )
                }
            }
        }
    }

    if (showAddRepoDialog) {
        AddCustomRepositoryDialog(
            onConfirm = { name, domain ->
                viewModel.addCustomRepository(name, domain)
                showAddRepoDialog = false
            },
            onDismiss = { showAddRepoDialog = false }
        )
    }
}

@Composable
private fun RepositorySourceCard(
    repo: ComicRepositorySource,
    searchQuery: String,
    onOpenSite: () -> Unit,
    onGoogleSearchSite: () -> Unit,
    onBrowseArchiveDirect: (() -> Unit)?,
    onRemoveCustom: (() -> Unit)?
) {
    Surface(
        shape = MaterialTheme.shapes.medium,
        color = MaterialTheme.colorScheme.surfaceContainer,
        modifier = Modifier
            .fillMaxWidth()
            .border(1.dp, MaterialTheme.colorScheme.outlineVariant, MaterialTheme.shapes.medium)
    ) {
        Column(
            modifier = Modifier.padding(14.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Text(
                            text = repo.name,
                            style = MaterialTheme.typography.titleMedium
                        )
                        Surface(
                            shape = RoundedCornerShape(6.dp),
                            color = MaterialTheme.colorScheme.secondaryContainer
                        ) {
                            Text(
                                text = repo.category,
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSecondaryContainer,
                                modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp)
                            )
                        }
                    }
                    Text(
                        text = repo.domain,
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.tertiary
                    )
                }

                if (onRemoveCustom != null) {
                    IconButton(onClick = onRemoveCustom) {
                        Icon(
                            imageVector = Icons.Default.DeleteOutline,
                            contentDescription = "Remover repertório ${repo.name}",
                            tint = MaterialTheme.colorScheme.error
                        )
                    }
                }
            }

            Text(
                text = repo.description,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                OutlinedButton(
                    onClick = onGoogleSearchSite,
                    contentPadding = PaddingValues(horizontal = 12.dp, vertical = 8.dp),
                    modifier = Modifier.weight(1f)
                ) {
                    Icon(Icons.Default.Search, contentDescription = null, modifier = Modifier.size(16.dp))
                    Spacer(modifier = Modifier.width(6.dp))
                    Text(
                        if (searchQuery.isBlank()) "Buscar no Google" else "Buscar \"$searchQuery\"",
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }

                if (onBrowseArchiveDirect != null) {
                    Button(
                        onClick = onBrowseArchiveDirect,
                        contentPadding = PaddingValues(horizontal = 12.dp, vertical = 8.dp)
                    ) {
                        Text("Baixar / Ler")
                    }
                } else {
                    OutlinedButton(
                        onClick = onOpenSite,
                        contentPadding = PaddingValues(horizontal = 12.dp, vertical = 8.dp)
                    ) {
                        Icon(Icons.AutoMirrored.Filled.OpenInNew, contentDescription = null, modifier = Modifier.size(16.dp))
                        Spacer(modifier = Modifier.width(4.dp))
                        Text("Abrir")
                    }
                }
            }
        }
    }
}

@Composable
private fun AddCustomRepositoryDialog(
    onConfirm: (String, String) -> Unit,
    onDismiss: () -> Unit
) {
    var name by remember { mutableStateOf("") }
    var domain by remember { mutableStateOf("") }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Adicionar Repertório") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text(
                    "Adicione um site ou catálogo pessoal para incluí-lo automaticamente na busca do Google do app.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                OutlinedTextField(
                    value = name,
                    onValueChange = { name = it },
                    label = { Text("Nome (ex: Meu Acervo)") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
                OutlinedTextField(
                    value = domain,
                    onValueChange = { domain = it },
                    label = { Text("Domínio (ex: exemplo.com.br)") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
            }
        },
        confirmButton = {
            Button(
                onClick = { onConfirm(name, domain) },
                enabled = name.isNotBlank() && domain.contains('.')
            ) {
                Text("Salvar")
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text("Cancelar")
            }
        }
    )
}

@Composable
private fun DownloadableComicRowCard(
    item: OnlineDownloadableComic,
    downloadedComicId: Long?,
    onDownload: () -> Unit,
    onStreamOnline: () -> Unit,
    onStreamWhileDownloading: () -> Unit,
    onOpenOffline: () -> Unit
) {
    Surface(
        shape = MaterialTheme.shapes.medium,
        color = MaterialTheme.colorScheme.surfaceContainer,
        modifier = Modifier
            .fillMaxWidth()
            .border(1.dp, MaterialTheme.colorScheme.outlineVariant, MaterialTheme.shapes.medium)
    ) {
        Row(
            modifier = Modifier.padding(12.dp),
            horizontalArrangement = Arrangement.spacedBy(12.dp),
            verticalAlignment = Alignment.Top
        ) {
            Box(
                modifier = Modifier
                    .width(84.dp)
                    .aspectRatio(0.68f)
                    .clip(MaterialTheme.shapes.small)
                    .background(MaterialTheme.colorScheme.surfaceContainerHigh),
                contentAlignment = Alignment.Center
            ) {
                AsyncImage(
                    model = item.coverUrl,
                    contentDescription = item.title,
                    contentScale = ContentScale.Crop,
                    modifier = Modifier.fillMaxSize()
                )
                Surface(
                    modifier = Modifier
                        .align(Alignment.TopStart)
                        .padding(5.dp),
                    shape = RoundedCornerShape(5.dp),
                    color = if (item.format == "CBR") MaterialTheme.colorScheme.secondary else MaterialTheme.colorScheme.primary
                ) {
                    Text(
                        text = item.format,
                        style = MaterialTheme.typography.labelSmall,
                        color = if (item.format == "CBR") MaterialTheme.colorScheme.onSecondary else MaterialTheme.colorScheme.onPrimary,
                        fontWeight = FontWeight.Bold,
                        modifier = Modifier.padding(horizontal = 5.dp, vertical = 1.dp)
                    )
                }
            }

            Column(
                modifier = Modifier.weight(1f),
                verticalArrangement = Arrangement.spacedBy(4.dp)
            ) {
                Text(
                    text = item.title,
                    style = MaterialTheme.typography.titleMedium,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis
                )
                Text(
                    text = listOfNotNull(
                        item.author.takeIf { it.isNotBlank() },
                        item.year.takeIf { it.isNotBlank() },
                        ComicMetadataParser.formatFileSize(item.fileSizeBytes).takeIf { item.fileSizeBytes > 0 }
                    ).joinToString(" • "),
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                if (item.description.isNotBlank()) {
                    Text(
                        text = item.description,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis
                    )
                }

                Spacer(modifier = Modifier.height(6.dp))

                if (downloadedComicId != null) {
                    Button(
                        onClick = onOpenOffline,
                        colors = ButtonDefaults.buttonColors(
                            containerColor = MaterialTheme.colorScheme.secondary,
                            contentColor = MaterialTheme.colorScheme.onSecondary
                        ),
                        contentPadding = PaddingValues(horizontal = 14.dp, vertical = 8.dp),
                        modifier = Modifier.testTag("discover_open_${item.id}")
                    ) {
                        Icon(Icons.Default.PlayArrow, contentDescription = null, modifier = Modifier.size(18.dp))
                        Spacer(modifier = Modifier.width(6.dp))
                        Text("Ler Offline")
                    }
                } else {
                    Row(
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Button(
                            onClick = onStreamOnline,
                            contentPadding = PaddingValues(horizontal = 12.dp, vertical = 8.dp),
                            modifier = Modifier.testTag("discover_stream_${item.id}")
                        ) {
                            Icon(Icons.Default.Stream, contentDescription = null, modifier = Modifier.size(16.dp))
                            Spacer(modifier = Modifier.width(5.dp))
                            Text("Ler Online")
                        }
                        OutlinedButton(
                            onClick = onStreamWhileDownloading,
                            contentPadding = PaddingValues(horizontal = 10.dp, vertical = 8.dp),
                            modifier = Modifier.testTag("discover_download_${item.id}")
                        ) {
                            Icon(Icons.Default.CloudDownload, contentDescription = null, modifier = Modifier.size(16.dp))
                            Spacer(modifier = Modifier.width(5.dp))
                            Text("Baixar e Ler")
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun CatalogComicRowCard(
    item: CatalogComicItem,
    onSearchDownload: () -> Unit,
    onSearchGoogleRepos: () -> Unit
) {
    Surface(
        shape = MaterialTheme.shapes.medium,
        color = MaterialTheme.colorScheme.surfaceContainer,
        modifier = Modifier
            .fillMaxWidth()
            .border(1.dp, MaterialTheme.colorScheme.outlineVariant, MaterialTheme.shapes.medium)
    ) {
        Row(
            modifier = Modifier.padding(12.dp),
            horizontalArrangement = Arrangement.spacedBy(12.dp),
            verticalAlignment = Alignment.Top
        ) {
            Box(
                modifier = Modifier
                    .width(80.dp)
                    .aspectRatio(0.68f)
                    .clip(MaterialTheme.shapes.small)
                    .background(MaterialTheme.colorScheme.surfaceContainerHigh),
                contentAlignment = Alignment.Center
            ) {
                if (!item.coverUrl.isNullOrBlank()) {
                    AsyncImage(
                        model = item.coverUrl,
                        contentDescription = item.title,
                        contentScale = ContentScale.Crop,
                        modifier = Modifier.fillMaxSize()
                    )
                } else {
                    Icon(Icons.Default.MenuBook, contentDescription = null)
                }
            }

            Column(
                modifier = Modifier.weight(1f),
                verticalArrangement = Arrangement.spacedBy(4.dp)
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    Text(
                        text = item.source,
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.secondary,
                        fontWeight = FontWeight.Bold
                    )
                    item.volumesCount?.let { count ->
                        Text(
                            text = "• $count vol./ed.",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.tertiary
                        )
                    }
                }

                Text(
                    text = item.title,
                    style = MaterialTheme.typography.titleMedium,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis
                )

                Text(
                    text = listOfNotNull(
                        item.author.takeIf { it.isNotBlank() },
                        item.yearOrStatus.takeIf { it.isNotBlank() }
                    ).joinToString(" • "),
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )

                if (item.synopsis.isNotBlank()) {
                    Text(
                        text = item.synopsis,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis
                    )
                }

                Spacer(modifier = Modifier.height(4.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedButton(
                        onClick = onSearchDownload,
                        contentPadding = PaddingValues(horizontal = 10.dp, vertical = 6.dp)
                    ) {
                        Icon(Icons.Default.CheckCircle, contentDescription = null, modifier = Modifier.size(15.dp))
                        Spacer(modifier = Modifier.width(4.dp))
                        Text("CBZ Aberto")
                    }
                    OutlinedButton(
                        onClick = onSearchGoogleRepos,
                        contentPadding = PaddingValues(horizontal = 10.dp, vertical = 6.dp)
                    ) {
                        Icon(Icons.AutoMirrored.Filled.OpenInNew, contentDescription = null, modifier = Modifier.size(15.dp))
                        Spacer(modifier = Modifier.width(4.dp))
                        Text("Google")
                    }
                }
            }
        }
    }
}
