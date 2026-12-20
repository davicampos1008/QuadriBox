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
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.MenuBook
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.CloudDownload
import androidx.compose.material.icons.filled.DeleteOutline
import androidx.compose.material.icons.filled.Download
import androidx.compose.material.icons.filled.FolderSpecial
import androidx.compose.material.icons.filled.Language
import androidx.compose.material.icons.filled.Link
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.Stream
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.AssistChip
import androidx.compose.material3.Badge
import androidx.compose.material3.BadgedBox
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
import com.example.data.local.ComicRepositorySource
import com.example.data.local.SaveDestination
import com.example.data.repository.AdultCategory
import com.example.data.repository.CatalogComicItem
import com.example.data.repository.DiscoverGeneralCategory
import com.example.data.repository.DiscoverLanguageFilter
import com.example.data.repository.DiscoverThemeFilter
import com.example.data.repository.OnlineDownloadableComic
import com.example.ui.components.ActiveTransfersBanner
import com.example.ui.components.ComicArtworkCover
import com.example.ui.components.ChapterPickerBottomSheet
import com.example.ui.components.DownloadOptionsBottomSheet
import com.example.ui.components.InAppCatalogViewerDialog
import com.example.ui.viewmodel.DiscoverMode
import com.example.ui.viewmodel.DiscoverViewModel
import com.example.ui.viewmodel.OnlineStreamRequest

private data class InAppViewerState(
    val title: String,
    val url: String
)

@Composable
fun DiscoverScreen(
    viewModel: DiscoverViewModel,
    initialSearchQuery: String?,
    onConsumeInitialQuery: () -> Unit,
    onOpenReader: (Long) -> Unit,
    onOpenOnlineStream: (OnlineStreamRequest, Boolean) -> Unit,
    activeDownloadsCount: Int = 0,
    failedDownloadsCount: Int = 0,
    onOpenDownloadsManager: () -> Unit = {}
) {
    val context = LocalContext.current
    val uiState by viewModel.uiState.collectAsStateWithLifecycle()
    val snackbarHostState = remember { SnackbarHostState() }
    var showAddRepoDialog by remember { mutableStateOf(false) }
    var inAppViewer by remember { mutableStateOf<InAppViewerState?>(null) }

    LaunchedEffect(Unit) {
        viewModel.ensureInitialLoaded()
    }

    LaunchedEffect(initialSearchQuery) {
        if (!initialSearchQuery.isNullOrBlank()) {
            viewModel.submitSearch(initialSearchQuery, forceDirectComics = true)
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
            DiscoverMode.DOWNLOADABLE -> listOf(
                "Super-Heróis" to "superhero comic",
                "One Piece" to "One Piece",
                "Solo Leveling" to "Solo Leveling",
                "Batman" to "Batman",
                "Ficção Científica" to "science fiction comic",
                "Berserk" to "Berserk",
                "Aventura Clássica" to "adventure comic"
            )
            DiscoverMode.REPOSITORIES -> listOf(
                "HQ Nacional" to "HQ nacional",
                "Batman" to "Batman",
                "Sandman" to "Sandman",
                "Mangá PT-BR" to "manga",
                "Webcomic" to "webcomic"
            )
            DiscoverMode.CATALOG -> listOf(
                "Batman" to "Batman",
                "Sandman" to "Sandman",
                "One Piece" to "One Piece",
                "Berserk" to "Berserk",
                "Watchmen" to "Watchmen",
                "Turma da Mônica" to "Turma da Monica"
            )
            DiscoverMode.ADULT_18 -> listOf(
                "Populares +18" to "",
                "Simpsons / Paródias" to "simpsons parody",
                "Futurama / Animadas" to "futurama cartoon",
                "Família Sacana / Tufos" to "familia sacana",
                "Manhwa +18" to "manhwa",
                "Doujinshi" to "doujinshi",
                "Revistas +18" to "adult magazine",
                "Underground Comix" to "underground"
            )
        }
    }

    val availableSources = remember(uiState.downloadableComics) {
        uiState.downloadableComics.map { it.source }.distinct()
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
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(top = 8.dp),
                    verticalAlignment = Alignment.Top,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = stringResource(R.string.discover_title),
                            style = MaterialTheme.typography.headlineLarge
                        )
                        Text(
                            text = "Pesquise HQs e mangás por categoria, idioma e tema para ler online ou baixar (.CBZ, .CBR e .PDF)",
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                    val totalDownloadBadge = activeDownloadsCount + failedDownloadsCount
                    IconButton(
                        onClick = onOpenDownloadsManager,
                        modifier = Modifier.testTag("discover_downloads_button")
                    ) {
                        BadgedBox(
                            badge = {
                                if (totalDownloadBadge > 0) {
                                    Badge(
                                        containerColor = if (failedDownloadsCount > 0) {
                                            MaterialTheme.colorScheme.error
                                        } else {
                                            MaterialTheme.colorScheme.primary
                                        }
                                    ) {
                                        Text(
                                            text = if (totalDownloadBadge > 99) "99+" else totalDownloadBadge.toString()
                                        )
                                    }
                                }
                            }
                        ) {
                            Icon(
                                imageVector = Icons.Default.Download,
                                contentDescription = "Ver downloads (em andamento, concluídos e com erro)",
                                tint = if (failedDownloadsCount > 0) {
                                    MaterialTheme.colorScheme.error
                                } else if (activeDownloadsCount > 0) {
                                    MaterialTheme.colorScheme.primary
                                } else {
                                    MaterialTheme.colorScheme.onSurface
                                }
                            )
                        }
                    }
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
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween
                        ) {
                            FilterChip(
                                selected = uiState.lowBandwidthDownloadMode,
                                onClick = viewModel::toggleLowBandwidthDownloadMode,
                                leadingIcon = {
                                    Icon(
                                        imageVector = Icons.Default.CloudDownload,
                                        contentDescription = null,
                                        modifier = Modifier.size(16.dp)
                                    )
                                },
                                label = {
                                    Text(
                                        if (uiState.lowBandwidthDownloadMode) {
                                            "Modo Economia / Internet Lenta (Ativo)"
                                        } else {
                                            "Modo Economia / Internet Lenta"
                                        }
                                    )
                                },
                                modifier = Modifier.testTag("discover_low_bandwidth_toggle")
                            )
                        }
                        Text(
                            text = if (uiState.lowBandwidthDownloadMode) {
                                "Ativado: mantém 100% da qualidade original das páginas das HQs, economizando dados nas capas, buscas e pré-carregamento + retomada automática (.part)."
                            } else {
                                "Downloads usam retomada automática (.part / Range) mesmo em conexões instáveis."
                            },
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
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
                                    DiscoverMode.DOWNLOADABLE -> "Buscar HQ ou mangá para ler direto no app…"
                                    DiscoverMode.REPOSITORIES -> "Pesquisar dentro dos sites no app…"
                                    DiscoverMode.CATALOG -> "Pesquisar série, capas ou volumes…"
                                    DiscoverMode.ADULT_18 -> "Pesquisar mangás, hentai ou HQs +18…"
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

            // MODE 1 (DEFAULT): Live Visual Comic Previews across MangaDex + Internet Archive + Golden Age
            if (uiState.mode == DiscoverMode.DOWNLOADABLE) {
                // Structured category, language, theme & completed-only filters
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
                            Text(
                                text = "Categorias",
                                style = MaterialTheme.typography.labelLarge,
                                color = MaterialTheme.colorScheme.primary
                            )
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .horizontalScroll(rememberScrollState()),
                                horizontalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                DiscoverGeneralCategory.entries.forEach { cat ->
                                    FilterChip(
                                        selected = uiState.generalCategory == cat,
                                        onClick = { viewModel.onGeneralCategoryChange(cat) },
                                        label = { Text(cat.labelPt) },
                                        modifier = Modifier.testTag("discover_cat_${cat.name.lowercase()}")
                                    )
                                }
                            }
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .horizontalScroll(rememberScrollState()),
                                horizontalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                DiscoverLanguageFilter.entries.forEach { lang ->
                                    FilterChip(
                                        selected = uiState.languageFilter == lang,
                                        onClick = { viewModel.onLanguageFilterChange(lang) },
                                        label = { Text(lang.labelPt) },
                                        modifier = Modifier.testTag("discover_lang_${lang.name.lowercase()}")
                                    )
                                }
                            }
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .horizontalScroll(rememberScrollState()),
                                horizontalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                FilterChip(
                                    selected = uiState.onlyCompletedStories,
                                    onClick = viewModel::toggleOnlyCompletedStories,
                                    leadingIcon = {
                                        Icon(
                                            imageVector = Icons.Default.CheckCircle,
                                            contentDescription = null,
                                            modifier = Modifier.size(16.dp)
                                        )
                                    },
                                    label = { Text("Somente completas") },
                                    modifier = Modifier.testTag("discover_only_completed_toggle")
                                )
                                DiscoverThemeFilter.entries.forEach { theme ->
                                    FilterChip(
                                        selected = uiState.themeFilter == theme,
                                        onClick = { viewModel.onThemeFilterChange(theme) },
                                        label = { Text(theme.labelPt) },
                                        modifier = Modifier.testTag("discover_theme_${theme.name.lowercase()}")
                                    )
                                }
                            }
                        }
                    }
                }

                if (availableSources.size > 1 && !uiState.isLoading) {
                    item {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .horizontalScroll(rememberScrollState()),
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            FilterChip(
                                selected = uiState.sourceFilter == null,
                                onClick = { viewModel.onSourceFilterChange(null) },
                                label = { Text("Todos (${uiState.downloadableComics.size})") }
                            )
                            availableSources.forEach { sourceName ->
                                val count = uiState.downloadableComics.count { it.source == sourceName }
                                FilterChip(
                                    selected = uiState.sourceFilter == sourceName,
                                    onClick = { viewModel.onSourceFilterChange(sourceName) },
                                    label = { Text("$sourceName ($count)") }
                                )
                            }
                        }
                    }
                }

                if (uiState.isLoading) {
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
                                    text = "Buscando HQs e capas nos acervos online…",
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
                            Column(
                                modifier = Modifier.padding(16.dp),
                                verticalArrangement = Arrangement.spacedBy(10.dp)
                            ) {
                                Text(
                                    text = uiState.error.orEmpty(),
                                    style = MaterialTheme.typography.bodyMedium,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                                Button(
                                    onClick = { viewModel.onModeChange(DiscoverMode.REPOSITORIES) },
                                    modifier = Modifier.fillMaxWidth()
                                ) {
                                    Icon(Icons.Default.Language, contentDescription = null, modifier = Modifier.size(18.dp))
                                    Spacer(modifier = Modifier.width(8.dp))
                                    Text("Abrir Catálogos e Sites no App (${uiState.repositories.size})")
                                }
                            }
                        }
                    }
                } else {
                    itemsIndexed(uiState.filteredDownloadableComics, key = { idx, item -> "dl_${idx}_${item.id}" }) { _, comic ->
                        val savedId = uiState.downloadedExternalIds["ia_${comic.id}"]
                        DownloadableComicRowCard(
                            item = comic,
                            downloadedComicId = savedId,
                            onOpenChapters = { viewModel.openChaptersForSeries(comic) },
                            onOpenDownloadOptions = { viewModel.openDownloadOptions(comic) },
                            onOpenWebInApp = comic.webViewerUrl?.let { webUrl ->
                                { inAppViewer = InAppViewerState(title = comic.title, url = webUrl) }
                            },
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

                    // Quick 1-tap in-app search across ALL 10+ repositories for the active query
                    item {
                        val activeQuery = uiState.query.trim()
                        Surface(
                            shape = MaterialTheme.shapes.large,
                            color = MaterialTheme.colorScheme.surfaceContainer,
                            modifier = Modifier
                                .fillMaxWidth()
                                .border(1.dp, MaterialTheme.colorScheme.outlineVariant, MaterialTheme.shapes.large)
                        ) {
                            Column(
                                modifier = Modifier.padding(14.dp),
                                verticalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                Text(
                                    text = if (activeQuery.isBlank()) {
                                        "Mais opções de sites e acervos no app"
                                    } else {
                                        "Mais opções para \"$activeQuery\" direto no app"
                                    },
                                    style = MaterialTheme.typography.titleSmall
                                )
                                Text(
                                    text = "Abra qualquer catálogo abaixo dentro do próprio QuadriBox — downloads .CBZ, .CBR e .PDF são capturados automaticamente.",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                                Row(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .horizontalScroll(rememberScrollState()),
                                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                                ) {
                                    uiState.repositories.forEach { repo ->
                                        AssistChip(
                                            onClick = {
                                                val targetUrl = if (activeQuery.isNotBlank()) {
                                                    repo.buildDirectSearchUrl(activeQuery)
                                                } else {
                                                    repo.baseUrl
                                                }
                                                inAppViewer = InAppViewerState(title = repo.name, url = targetUrl)
                                            },
                                            leadingIcon = {
                                                Icon(Icons.Default.Language, contentDescription = null, modifier = Modifier.size(16.dp))
                                            },
                                            label = { Text(repo.name) }
                                        )
                                    }
                                }
                            }
                        }
                    }
                }
            } else if (uiState.mode == DiscoverMode.REPOSITORIES) {
                // Safe Direct HTTPS .CBZ / .CBR / .PDF Downloader + Streamer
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
                                    text = "Baixar ou Ler Online via Link (.CBZ/.CBR/.PDF)",
                                    style = MaterialTheme.typography.titleMedium
                                )
                            }
                            Text(
                                text = "Cole o link HTTPS de um arquivo .CBZ, .CBR ou .PDF: o QuadriBox valida a segurança do arquivo e salva automaticamente na pasta da série.",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                            OutlinedTextField(
                                value = uiState.directUrlInput,
                                onValueChange = viewModel::onDirectUrlChange,
                                placeholder = { Text("https://…/quadrinho.cbz ou .pdf") },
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
                                    onClick = { viewModel.downloadDirectSafeUrl() },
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
                                            val cleanPath = url.substringBefore('?').lowercase()
                                            val detectedFormat = when {
                                                cleanPath.endsWith(".pdf") -> "PDF"
                                                cleanPath.endsWith(".cbr") || cleanPath.endsWith(".rar") -> "CBR"
                                                cleanPath.endsWith(".epub") -> "EPUB"
                                                cleanPath.endsWith(".mobi") || cleanPath.endsWith(".azw3") -> "MOBI"
                                                else -> "CBZ"
                                            }
                                            val title = uiState.directSeriesHintInput.trim().ifBlank { "Leitura Online" }
                                            onOpenOnlineStream(
                                                OnlineStreamRequest(
                                                    title = title,
                                                    archiveUrl = url,
                                                    format = detectedFormat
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

                // Section 1: Sites verified for direct file downloads (.CBZ / .CBR / .PDF / .EPUB)
                item {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = "Sites para Baixar (${uiState.downloadableSites.size})",
                                style = MaterialTheme.typography.titleLarge
                            )
                            Text(
                                text = "Apenas sites onde é possível baixar .CBZ, .CBR, .PDF e pacotes — salvos em \"Downloads dos Sites\" sem sair da página.",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                        Spacer(modifier = Modifier.width(8.dp))
                        OutlinedButton(
                            onClick = { showAddRepoDialog = true },
                            contentPadding = PaddingValues(horizontal = 12.dp, vertical = 8.dp),
                            modifier = Modifier.testTag("discover_add_repo_button")
                        ) {
                            Icon(Icons.Default.Add, contentDescription = null, modifier = Modifier.size(16.dp))
                            Spacer(modifier = Modifier.width(4.dp))
                            Text("Adicionar")
                        }
                    }
                }

                itemsIndexed(uiState.downloadableSites, key = { idx, repo -> "dl_repo_${idx}_${repo.id}" }) { _, repo ->
                    RepositorySourceCard(
                        repo = repo,
                        searchQuery = uiState.query.trim(),
                        onOpenSiteInApp = {
                            inAppViewer = InAppViewerState(title = repo.name, url = repo.baseUrl)
                        },
                        onSearchSiteInApp = {
                            val q = uiState.query.trim()
                            val url = if (q.isNotBlank()) repo.buildDirectSearchUrl(q) else repo.baseUrl
                            inAppViewer = InAppViewerState(title = repo.name, url = url)
                        },
                        onBrowseNativePreviews = if (repo.supportsDirectArchive) {
                            { viewModel.onModeChange(DiscoverMode.DOWNLOADABLE) }
                        } else null,
                        onRemoveCustom = if (repo.isCustom) {
                            { viewModel.removeCustomRepository(repo.domain) }
                        } else null
                    )
                }

                // Section 2: Repertórios dedicated to online reading directly inside QuadriBox
                item {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(top = 8.dp),
                        verticalArrangement = Arrangement.spacedBy(2.dp)
                    ) {
                        Text(
                            text = "Repertórios para Ler Online no App (${uiState.onlineReadingSites.size})",
                            style = MaterialTheme.typography.titleLarge
                        )
                        Text(
                            text = "Plataformas gratuitas e webcomics para ler capítulos e edições direto dentro do aplicativo sem preocupação.",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }

                itemsIndexed(uiState.onlineReadingSites, key = { idx, repo -> "online_repo_${idx}_${repo.id}" }) { _, repo ->
                    RepositorySourceCard(
                        repo = repo,
                        searchQuery = uiState.query.trim(),
                        onOpenSiteInApp = {
                            inAppViewer = InAppViewerState(title = repo.name, url = repo.baseUrl)
                        },
                        onSearchSiteInApp = {
                            val q = uiState.query.trim()
                            val url = if (q.isNotBlank()) repo.buildDirectSearchUrl(q) else repo.baseUrl
                            inAppViewer = InAppViewerState(title = repo.name, url = url)
                        },
                        onBrowseNativePreviews = if (repo.supportsDirectArchive) {
                            { viewModel.onModeChange(DiscoverMode.DOWNLOADABLE) }
                        } else null,
                        onRemoveCustom = if (repo.isCustom) {
                            { viewModel.removeCustomRepository(repo.domain) }
                        } else null
                    )
                }
            } else if (uiState.mode == DiscoverMode.ADULT_18) {
                if (!uiState.adultUnlocked) {
                    item {
                        Surface(
                            shape = MaterialTheme.shapes.large,
                            color = MaterialTheme.colorScheme.surfaceContainer,
                            modifier = Modifier
                                .fillMaxWidth()
                                .border(1.dp, MaterialTheme.colorScheme.outlineVariant, MaterialTheme.shapes.large)
                        ) {
                            Column(
                                modifier = Modifier.padding(18.dp),
                                verticalArrangement = Arrangement.spacedBy(12.dp)
                            ) {
                                Row(
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                                ) {
                                    Icon(
                                        imageVector = Icons.Default.Lock,
                                        contentDescription = null,
                                        tint = MaterialTheme.colorScheme.error
                                    )
                                    Text(
                                        text = "Seção Adulta +18 (Mangás, Hentai e HQs)",
                                        style = MaterialTheme.typography.titleMedium
                                    )
                                }
                                Text(
                                    text = "Esta seção contém títulos eróticos, doujinshis, hentai e quadrinhos adultos destinados exclusivamente a maiores de 18 anos. Você poderá pesquisar, ler online ou baixar diretamente no app.",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                                Button(
                                    onClick = { viewModel.unlockAdultContent(true) },
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .height(48.dp)
                                        .testTag("discover_unlock_adult_button")
                                ) {
                                    Text("Confirmar +18 e Liberar Seção")
                                }
                            }
                        }
                    }
                } else {
                    item {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween
                        ) {
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    text = "Catálogo Adulto & Hentai (+18)",
                                    style = MaterialTheme.typography.titleMedium
                                )
                                Text(
                                    text = "Escolha categoria, idioma, tema e histórias completas para buscar ou abrir sites no app.",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                            Spacer(modifier = Modifier.width(8.dp))
                            OutlinedButton(
                                onClick = { viewModel.unlockAdultContent(false) },
                                modifier = Modifier.testTag("discover_lock_adult_button")
                            ) {
                                Icon(Icons.Default.Lock, contentDescription = null, modifier = Modifier.size(16.dp))
                                Spacer(modifier = Modifier.width(4.dp))
                                Text("Bloquear")
                            }
                        }
                    }

                    // Rich Adult (+18) Categories + Nested Language, Theme & Completed-Only Filters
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
                                Text(
                                    text = "Categoria +18",
                                    style = MaterialTheme.typography.labelLarge,
                                    color = MaterialTheme.colorScheme.primary
                                )
                                Row(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .horizontalScroll(rememberScrollState()),
                                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                                ) {
                                    AdultCategory.entries.forEach { cat ->
                                        FilterChip(
                                            selected = uiState.adultCategory == cat,
                                            onClick = { viewModel.onAdultCategoryChange(cat) },
                                            label = { Text(cat.labelPt) },
                                            modifier = Modifier.testTag("discover_adult_cat_${cat.name.lowercase()}")
                                        )
                                    }
                                }
                                Text(
                                    text = uiState.adultCategory.subtitlePt,
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )

                                Text(
                                    text = "Idioma",
                                    style = MaterialTheme.typography.labelMedium,
                                    color = MaterialTheme.colorScheme.secondary
                                )
                                Row(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .horizontalScroll(rememberScrollState()),
                                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                                ) {
                                    DiscoverLanguageFilter.entries.forEach { lang ->
                                        FilterChip(
                                            selected = uiState.languageFilter == lang,
                                            onClick = { viewModel.onLanguageFilterChange(lang) },
                                            label = { Text(lang.labelPt) },
                                            modifier = Modifier.testTag("discover_adult_lang_${lang.name.lowercase()}")
                                        )
                                    }
                                }

                                Text(
                                    text = "Tema / Gênero e Status",
                                    style = MaterialTheme.typography.labelMedium,
                                    color = MaterialTheme.colorScheme.secondary
                                )
                                Row(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .horizontalScroll(rememberScrollState()),
                                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                                ) {
                                    FilterChip(
                                        selected = uiState.onlyCompletedStories,
                                        onClick = viewModel::toggleOnlyCompletedStories,
                                        leadingIcon = {
                                            Icon(
                                                imageVector = Icons.Default.CheckCircle,
                                                contentDescription = null,
                                                modifier = Modifier.size(16.dp)
                                            )
                                        },
                                        label = { Text("Somente histórias completas") },
                                        modifier = Modifier.testTag("discover_adult_only_completed_toggle")
                                    )
                                    DiscoverThemeFilter.entries.forEach { theme ->
                                        FilterChip(
                                            selected = uiState.themeFilter == theme,
                                            onClick = { viewModel.onThemeFilterChange(theme) },
                                            label = { Text(theme.labelPt) },
                                            modifier = Modifier.testTag("discover_adult_theme_${theme.name.lowercase()}")
                                        )
                                    }
                                }
                            }
                        }
                    }

                    val adultSources = uiState.adultComics.map { it.source }.distinct()
                    if (adultSources.size > 1 && !uiState.isLoading) {
                        item {
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .horizontalScroll(rememberScrollState()),
                                horizontalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                FilterChip(
                                    selected = uiState.sourceFilter == null,
                                    onClick = { viewModel.onSourceFilterChange(null) },
                                    label = { Text("Todos (${uiState.adultComics.size})") }
                                )
                                adultSources.forEach { sourceName ->
                                    val count = uiState.adultComics.count { it.source == sourceName }
                                    FilterChip(
                                        selected = uiState.sourceFilter == sourceName,
                                        onClick = { viewModel.onSourceFilterChange(sourceName) },
                                        label = { Text("$sourceName ($count)") }
                                    )
                                }
                            }
                        }
                    }

                    if (uiState.isLoading) {
                        item {
                            Box(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(vertical = 36.dp),
                                contentAlignment = Alignment.Center
                            ) {
                                CircularProgressIndicator()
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
                    } else {
                        itemsIndexed(uiState.filteredAdultComics, key = { idx, item -> "adult_${idx}_${item.id}" }) { _, comic ->
                            val savedId = uiState.downloadedExternalIds["ia_${comic.id}"]
                            DownloadableComicRowCard(
                                item = comic,
                                downloadedComicId = savedId,
                                onOpenChapters = { viewModel.openChaptersForSeries(comic) },
                                onOpenDownloadOptions = { viewModel.openDownloadOptions(comic) },
                                onOpenWebInApp = comic.webViewerUrl?.let { webUrl ->
                                    { inAppViewer = InAppViewerState(title = comic.title, url = webUrl) }
                                },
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
                    }

                    item {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(top = 6.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween
                        ) {
                            Column(
                                modifier = Modifier.weight(1f),
                                verticalArrangement = Arrangement.spacedBy(2.dp)
                            ) {
                                Text(
                                    text = "Sites e Catálogos +18 no App (${uiState.adultRepositories.size})",
                                    style = MaterialTheme.typography.titleMedium
                                )
                                Text(
                                    text = "A busca nos sites abaixo já aplica sua categoria, idioma, tema e filtro de histórias completas.",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                            Spacer(modifier = Modifier.width(8.dp))
                            OutlinedButton(
                                onClick = { showAddRepoDialog = true },
                                contentPadding = PaddingValues(horizontal = 12.dp, vertical = 8.dp),
                                modifier = Modifier.testTag("discover_adult_add_repo_button")
                            ) {
                                Icon(Icons.Default.Add, contentDescription = null, modifier = Modifier.size(16.dp))
                                Spacer(modifier = Modifier.width(4.dp))
                                Text("Adicionar")
                            }
                        }
                    }

                    val enrichedAdultWebQuery = uiState.activeFilters.buildWebSearchQuery(
                        rawQuery = uiState.query,
                        isAdultMode = true
                    )
                    itemsIndexed(uiState.adultRepositories, key = { idx, repo -> "adult_repo_${idx}_${repo.id}" }) { _, repo ->
                        RepositorySourceCard(
                            repo = repo,
                            searchQuery = enrichedAdultWebQuery,
                            onOpenSiteInApp = {
                                inAppViewer = InAppViewerState(title = repo.name, url = repo.baseUrl)
                            },
                            onSearchSiteInApp = {
                                val url = if (enrichedAdultWebQuery.isNotBlank()) {
                                    repo.buildDirectSearchUrl(enrichedAdultWebQuery)
                                } else {
                                    repo.baseUrl
                                }
                                inAppViewer = InAppViewerState(title = repo.name, url = url)
                            },
                            onBrowseNativePreviews = null,
                            onRemoveCustom = if (repo.isCustom) {
                                { viewModel.removeCustomRepository(repo.domain) }
                            } else null
                        )
                    }
                }
            } else if (uiState.isLoading) {
                item {
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(vertical = 48.dp),
                        contentAlignment = Alignment.Center
                    ) {
                        CircularProgressIndicator()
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
            } else {
                itemsIndexed(uiState.catalogItems, key = { idx, item -> "cat_${idx}_${item.id}" }) { _, catalogItem ->
                    CatalogComicRowCard(
                        item = catalogItem,
                        onFindAndReadInApp = {
                            viewModel.submitSearch(catalogItem.title, forceDirectComics = true)
                        }
                    )
                }
            }
        }
    }

    // MangaDex / Multi-Chapter Picker Sheet (read or save .CBZ directly inside QuadriBox)
    uiState.selectedSeriesForChapters?.let { selectedSeries ->
        ChapterPickerBottomSheet(
            series = selectedSeries,
            chapters = uiState.chaptersForSeries,
            isLoading = uiState.isLoadingChapters,
            downloadedExternalIds = uiState.downloadedExternalIds,
            onReadChapter = { chapter ->
                viewModel.dismissChapters()
                onOpenOnlineStream(
                    OnlineStreamRequest(
                        title = "${chapter.seriesTitle} — ${chapter.displayLabel}",
                        archiveUrl = "https://api.mangadex.org/chapter/${chapter.chapterId}",
                        format = "MANGADEX",
                        mangaDexChapterId = chapter.chapterId,
                        seriesTitle = chapter.seriesTitle
                    ),
                    false
                )
            },
            onDownloadChapter = { chapter ->
                viewModel.downloadMangaDexChapter(chapter)
            },
            onOpenOfflineComic = { comicId ->
                viewModel.dismissChapters()
                onOpenReader(comicId)
            },
            onDismiss = viewModel::dismissChapters
        )
    }

    // Multi-format download & reading options sheet (CBZ, CBR, PDF, Stream, In-App Page)
    uiState.selectedComicForDownloadOptions?.let { comicForOpts ->
        DownloadOptionsBottomSheet(
            comic = comicForOpts,
            onDownloadOption = { opt ->
                viewModel.downloadSpecificOption(comicForOpts, opt)
            },
            onStreamOnline = {
                onOpenOnlineStream(
                    OnlineStreamRequest(
                        title = comicForOpts.title,
                        archiveUrl = comicForOpts.downloadUrl,
                        format = comicForOpts.format,
                        archiveIdentifier = comicForOpts.id,
                        downloadableComic = comicForOpts
                    ),
                    false
                )
            },
            onOpenWebPageInApp = comicForOpts.webViewerUrl?.let { webUrl ->
                { inAppViewer = InAppViewerState(title = comicForOpts.title, url = webUrl) }
            },
            onDismiss = viewModel::dismissDownloadOptions
        )
    }

    // In-App HTTPS Repository Viewer (NEVER leaves the app and captures downloads into Downloads dos Sites!)
    inAppViewer?.let { viewer ->
        InAppCatalogViewerDialog(
            title = viewer.title,
            initialUrl = viewer.url,
            onInterceptArchiveUrl = { request ->
                viewModel.downloadFromVisitedSite(context, request)
            },
            onDismiss = { inAppViewer = null }
        )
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
    onOpenSiteInApp: () -> Unit,
    onSearchSiteInApp: () -> Unit,
    onBrowseNativePreviews: (() -> Unit)?,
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
                if (onBrowseNativePreviews != null) {
                    Button(
                        onClick = onBrowseNativePreviews,
                        contentPadding = PaddingValues(horizontal = 12.dp, vertical = 8.dp),
                        modifier = Modifier.weight(1f)
                    ) {
                        Icon(Icons.Default.PlayArrow, contentDescription = null, modifier = Modifier.size(16.dp))
                        Spacer(modifier = Modifier.width(4.dp))
                        Text("Ver Prévias e Ler")
                    }
                    OutlinedButton(
                        onClick = onOpenSiteInApp,
                        contentPadding = PaddingValues(horizontal = 12.dp, vertical = 8.dp)
                    ) {
                        Icon(Icons.Default.Language, contentDescription = null, modifier = Modifier.size(16.dp))
                        Spacer(modifier = Modifier.width(4.dp))
                        Text("Abrir no App")
                    }
                } else {
                    Button(
                        onClick = onSearchSiteInApp,
                        contentPadding = PaddingValues(horizontal = 12.dp, vertical = 8.dp),
                        modifier = Modifier.weight(1f)
                    ) {
                        Icon(Icons.Default.Language, contentDescription = null, modifier = Modifier.size(16.dp))
                        Spacer(modifier = Modifier.width(6.dp))
                        Text(
                            if (searchQuery.isBlank()) "Abrir no App" else "Buscar \"$searchQuery\" no App",
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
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
                    "Adicione um site ou catálogo HTTPS para abrir e ler diretamente dentro do QuadriBox.",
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
    onOpenChapters: () -> Unit,
    onOpenDownloadOptions: () -> Unit,
    onOpenWebInApp: (() -> Unit)?,
    onDownload: () -> Unit,
    onStreamOnline: () -> Unit,
    onStreamWhileDownloading: () -> Unit,
    onOpenOffline: () -> Unit
) {
    val isMangaDexSeries = !item.mangaDexMangaId.isNullOrBlank()
    val isPdfArchive = item.format.equals("PDF", ignoreCase = true)
    val formatSummary = remember(item.downloadOptions) {
        item.downloadOptions.map { it.format }.distinct().joinToString(" • ")
    }

    Surface(
        shape = MaterialTheme.shapes.medium,
        color = MaterialTheme.colorScheme.surfaceContainer,
        modifier = Modifier
            .fillMaxWidth()
            .border(1.dp, MaterialTheme.colorScheme.outlineVariant, MaterialTheme.shapes.medium)
            .clip(MaterialTheme.shapes.medium)
            .clickable {
                when {
                    downloadedComicId != null -> onOpenOffline()
                    isMangaDexSeries -> onOpenChapters()
                    item.downloadOptions.size > 1 -> onOpenDownloadOptions()
                    isPdfArchive -> onDownload()
                    else -> onStreamOnline()
                }
            }
    ) {
        Row(
            modifier = Modifier.padding(12.dp),
            horizontalArrangement = Arrangement.spacedBy(12.dp),
            verticalAlignment = Alignment.Top
        ) {
            Box(
                modifier = Modifier
                    .width(90.dp)
                    .aspectRatio(0.68f)
                    .clip(MaterialTheme.shapes.small)
                    .background(MaterialTheme.colorScheme.surfaceContainerHigh),
                contentAlignment = Alignment.Center
            ) {
                ComicArtworkCover(
                    title = item.title,
                    format = item.format,
                    thumbnailUrl = item.coverUrl,
                    contentDescription = item.title,
                    compact = true,
                    modifier = Modifier.fillMaxSize()
                )
                Surface(
                    modifier = Modifier
                        .align(Alignment.TopStart)
                        .padding(5.dp),
                    shape = RoundedCornerShape(5.dp),
                    color = when {
                        isMangaDexSeries -> MaterialTheme.colorScheme.tertiary
                        isPdfArchive -> MaterialTheme.colorScheme.secondary
                        item.format == "CBR" -> MaterialTheme.colorScheme.secondary
                        else -> MaterialTheme.colorScheme.primary
                    }
                ) {
                    Text(
                        text = if (isMangaDexSeries && item.languageTag.isNotBlank()) item.languageTag else item.format,
                        style = MaterialTheme.typography.labelSmall,
                        color = when {
                            isMangaDexSeries -> MaterialTheme.colorScheme.onTertiary
                            isPdfArchive || item.format == "CBR" -> MaterialTheme.colorScheme.onSecondary
                            else -> MaterialTheme.colorScheme.onPrimary
                        },
                        fontWeight = FontWeight.Bold,
                        modifier = Modifier.padding(horizontal = 5.dp, vertical = 1.dp)
                    )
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
                        text = listOfNotNull(
                            item.source.uppercase(),
                            formatSummary.takeIf { it.isNotBlank() && item.downloadOptions.size > 1 }
                        ).joinToString(" • "),
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.secondary,
                        fontWeight = FontWeight.Bold,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f, fill = false)
                    )
                    if (item.isCompletedStory) {
                        Surface(
                            shape = RoundedCornerShape(4.dp),
                            color = MaterialTheme.colorScheme.primaryContainer
                        ) {
                            Text(
                                text = "COMPLETA",
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onPrimaryContainer,
                                fontWeight = FontWeight.Bold,
                                modifier = Modifier.padding(horizontal = 5.dp, vertical = 1.dp)
                            )
                        }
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
                        item.author.takeIf { it.isNotBlank() && it != item.source },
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

                when {
                    downloadedComicId != null -> {
                        Row(
                            modifier = Modifier.horizontalScroll(rememberScrollState()),
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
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
                            if (item.downloadOptions.size > 1) {
                                OutlinedButton(
                                    onClick = onOpenDownloadOptions,
                                    contentPadding = PaddingValues(horizontal = 10.dp, vertical = 8.dp)
                                ) {
                                    Text("Opções (${item.downloadOptions.size})")
                                }
                            }
                        }
                    }

                    isMangaDexSeries -> {
                        Row(
                            modifier = Modifier.horizontalScroll(rememberScrollState()),
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            Button(
                                onClick = onOpenChapters,
                                contentPadding = PaddingValues(horizontal = 14.dp, vertical = 8.dp),
                                modifier = Modifier.testTag("discover_chapters_${item.id}")
                            ) {
                                Icon(Icons.AutoMirrored.Filled.MenuBook, contentDescription = null, modifier = Modifier.size(16.dp))
                                Spacer(modifier = Modifier.width(6.dp))
                                Text("Capítulos e Baixar")
                            }
                            if (onOpenWebInApp != null) {
                                OutlinedButton(
                                    onClick = onOpenWebInApp,
                                    contentPadding = PaddingValues(horizontal = 10.dp, vertical = 8.dp)
                                ) {
                                    Icon(Icons.Default.Language, contentDescription = null, modifier = Modifier.size(16.dp))
                                    Spacer(modifier = Modifier.width(4.dp))
                                    Text("Abrir Site")
                                }
                            }
                        }
                    }

                    isPdfArchive -> {
                        Row(
                            modifier = Modifier.horizontalScroll(rememberScrollState()),
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            Button(
                                onClick = onStreamOnline,
                                contentPadding = PaddingValues(horizontal = 12.dp, vertical = 8.dp),
                                modifier = Modifier.testTag("discover_stream_${item.id}")
                            ) {
                                Icon(Icons.Default.Stream, contentDescription = null, modifier = Modifier.size(16.dp))
                                Spacer(modifier = Modifier.width(5.dp))
                                Text("Ler Agora")
                            }
                            OutlinedButton(
                                onClick = onDownload,
                                contentPadding = PaddingValues(horizontal = 10.dp, vertical = 8.dp),
                                modifier = Modifier.testTag("discover_download_${item.id}")
                            ) {
                                Icon(Icons.Default.CloudDownload, contentDescription = null, modifier = Modifier.size(16.dp))
                                Spacer(modifier = Modifier.width(5.dp))
                                Text("Baixar PDF")
                            }
                            OutlinedButton(
                                onClick = onOpenDownloadOptions,
                                contentPadding = PaddingValues(horizontal = 10.dp, vertical = 8.dp),
                                modifier = Modifier.testTag("discover_options_${item.id}")
                            ) {
                                Text(
                                    if (item.downloadOptions.size > 1) {
                                        "Opções (${item.downloadOptions.size})"
                                    } else {
                                        "Opções"
                                    }
                                )
                            }
                        }
                    }

                    else -> {
                        Row(
                            modifier = Modifier.horizontalScroll(rememberScrollState()),
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            Button(
                                onClick = onStreamOnline,
                                contentPadding = PaddingValues(horizontal = 12.dp, vertical = 8.dp),
                                modifier = Modifier.testTag("discover_stream_${item.id}")
                            ) {
                                Icon(Icons.Default.Stream, contentDescription = null, modifier = Modifier.size(16.dp))
                                Spacer(modifier = Modifier.width(5.dp))
                                Text("Ler Agora")
                            }
                            if (item.hasDirectArchiveDownload) {
                                OutlinedButton(
                                    onClick = onStreamWhileDownloading,
                                    contentPadding = PaddingValues(horizontal = 10.dp, vertical = 8.dp),
                                    modifier = Modifier.testTag("discover_download_${item.id}")
                                ) {
                                    Icon(Icons.Default.CloudDownload, contentDescription = null, modifier = Modifier.size(16.dp))
                                    Spacer(modifier = Modifier.width(5.dp))
                                    Text("Baixar ${item.format}")
                                }
                            }
                            OutlinedButton(
                                onClick = onOpenDownloadOptions,
                                contentPadding = PaddingValues(horizontal = 10.dp, vertical = 8.dp),
                                modifier = Modifier.testTag("discover_options_${item.id}")
                            ) {
                                Text(
                                    if (item.downloadOptions.size > 1) {
                                        "+${item.downloadOptions.size} Opções"
                                    } else {
                                        "Opções"
                                    }
                                )
                            }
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
    onFindAndReadInApp: () -> Unit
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
                ComicArtworkCover(
                    title = item.title,
                    thumbnailUrl = item.coverUrl,
                    contentDescription = item.title,
                    compact = true,
                    modifier = Modifier.fillMaxSize()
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
                Button(
                    onClick = onFindAndReadInApp,
                    contentPadding = PaddingValues(horizontal = 12.dp, vertical = 6.dp)
                ) {
                    Icon(Icons.Default.PlayArrow, contentDescription = null, modifier = Modifier.size(16.dp))
                    Spacer(modifier = Modifier.width(4.dp))
                    Text("Buscar e Ler no App")
                }
            }
        }
    }
}
