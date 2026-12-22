package com.example.ui.screens

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.Image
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
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.Sort
import androidx.compose.material.icons.filled.AccountCircle
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.AutoAwesome
import androidx.compose.material.icons.filled.CleaningServices
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.CloudDone
import androidx.compose.material.icons.filled.CloudOff
import androidx.compose.material.icons.filled.DarkMode
import androidx.compose.material.icons.filled.Download
import androidx.compose.material.icons.filled.Explore
import androidx.compose.material.icons.filled.Folder
import androidx.compose.material.icons.filled.FolderZip
import androidx.compose.material.icons.filled.Language
import androidx.compose.material.icons.filled.Layers
import androidx.compose.material.icons.filled.LightMode
import androidx.compose.material.icons.filled.Menu
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Public
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.SystemUpdate
import androidx.compose.material.icons.filled.VerifiedUser
import androidx.compose.material.icons.filled.VisibilityOff
import androidx.compose.material.icons.outlined.CloudDownload
import androidx.compose.material3.AssistChip
import androidx.compose.material3.Badge
import androidx.compose.material3.BadgedBox
import androidx.compose.material3.Button
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExtendedFloatingActionButton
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
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import kotlinx.coroutines.flow.first
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import coil.compose.AsyncImage
import androidx.compose.material.icons.automirrored.filled.ViewList
import androidx.compose.material.icons.filled.AutoAwesome
import androidx.compose.material.icons.filled.GridView
import com.example.R
import com.example.data.archive.ComicMetadataParser
import com.example.data.local.ComicEntity
import com.example.data.local.ComicRepositorySource
import com.example.data.local.LibraryViewMode
import com.example.data.remote.AppUpdateInfo
import com.example.data.repository.CoverEnrichmentProgress
import androidx.compose.material.icons.filled.FolderCopy
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.LinearProgressIndicator
import com.example.ui.components.AccountSyncBottomSheet
import com.example.ui.components.ActiveTransfersBanner
import com.example.ui.components.AndroidPermissionsSheet
import com.example.ui.components.ComicArtworkCover
import com.example.ui.components.ComicCoverCard
import com.example.ui.components.DownsampledDrawableBanner
import com.example.ui.components.ComicEditBottomSheet
import com.example.ui.components.ComicFolderCard
import com.example.ui.components.ComicFolderListRow
import com.example.ui.components.ComicListRow
import com.example.ui.components.CoverSearchBottomSheet
import com.example.ui.components.DeleteFromAppAndFirebaseConfirmDialog
import com.example.ui.components.FolderTreeCard
import com.example.ui.components.FolderTreeListRow
import com.example.ui.components.HiddenFolderPasswordDialog
import com.example.ui.components.HiddenFolderSheetDialog
import com.example.ui.components.InAppCatalogViewerDialog
import com.example.ui.components.LibraryRightSideMenuOverlay
import com.example.ui.components.LibrarySelectionBottomBar
import com.example.ui.components.NextVolumesBottomSheet
import com.example.ui.components.StorageCleanupBottomSheet
import com.example.ui.viewmodel.LibraryFilter
import com.example.ui.viewmodel.LibrarySelectionActionMode
import com.example.ui.viewmodel.LibrarySort
import com.example.ui.viewmodel.LibraryViewModel

@Composable
fun LibraryScreen(
    viewModel: LibraryViewModel,
    darkTheme: Boolean,
    userDisplayName: String? = null,
    userEmail: String? = null,
    userPhotoUrl: String? = null,
    androidExportFolderLabel: String? = null,
    updateInfo: AppUpdateInfo? = null,
    onOpenUpdateChecker: () -> Unit = {},
    onSyncNow: () -> Unit = {},
    onSignOut: () -> Unit = {},
    onToggleTheme: () -> Unit,
    onRequestAndroidFolderAccess: () -> Unit = {},
    onOpenComic: (ComicEntity) -> Unit,
    onDownloadFolderOffline: (folderName: String, comics: List<ComicEntity>) -> Unit = { _, _ -> },
    onPickComicFiles: () -> Unit,
    onGoToDriveTab: () -> Unit,
    onGoToDiscoverTab: (String?) -> Unit,
    isOfflineMode: Boolean = false,
    activeDownloadsCount: Int = 0,
    failedDownloadsCount: Int = 0,
    onOpenDownloadsManager: () -> Unit = {},
    showPrivacyBlackout: Boolean = false
) {
    val uiState by viewModel.uiState.collectAsStateWithLifecycle()
    val searchInputText by viewModel.searchInputText.collectAsStateWithLifecycle()
    val context = LocalContext.current
    val snackbarHostState = remember { SnackbarHostState() }
    val gridState = rememberLazyGridState()
    var sortMenuExpanded by remember { mutableStateOf(false) }
    var moreMenuExpanded by remember { mutableStateOf(false) }
    var showStorageSheet by remember { mutableStateOf(false) }
    var showPermissionsSheet by remember { mutableStateOf(false) }
    var showAccountSheet by remember { mutableStateOf(false) }
    var showRightMenu by remember { mutableStateOf(false) }
    var showDeleteConfirmDialog by remember { mutableStateOf(false) }
    var showHiddenPasswordDialog by remember { mutableStateOf(false) }
    var inAppRepoViewer by remember { mutableStateOf<Pair<String, String>?>(null) }

    // Cancel in-place selection mode first on Back press; otherwise navigate folder backstack
    BackHandler(enabled = uiState.selectionMode != null) {
        viewModel.cancelSelectionMode()
    }
    BackHandler(enabled = uiState.selectionMode == null && uiState.activeFolderNode != null) {
        viewModel.navigateFolderBack()
    }

    LaunchedEffect(uiState.snackbarMessage) {
        uiState.snackbarMessage?.let { msg ->
            snackbarHostState.showSnackbar(msg)
            viewModel.clearSnackbar()
        }
    }

    var previousFolderKey by remember { mutableStateOf<String?>(null) }
    var isRestoringFolderScroll by remember { mutableStateOf(true) }
    val currentFolderKey = remember(uiState.currentFolderPath) {
        uiState.currentFolderPath.joinToString("/")
    }
    val openFolderPreservingScroll: (com.example.ui.viewmodel.ComicFolderNode) -> Unit = { targetNode ->
        viewModel.saveFolderScrollPosition(
            folderKey = currentFolderKey,
            index = gridState.firstVisibleItemIndex,
            offset = gridState.firstVisibleItemScrollOffset
        )
        viewModel.openFolderNode(targetNode)
    }

    // Continuously record scroll position for the active folder once restoration completes
    LaunchedEffect(gridState, currentFolderKey) {
        snapshotFlow {
            gridState.firstVisibleItemIndex to gridState.firstVisibleItemScrollOffset
        }.collect { (idx, offset) ->
            if (!isRestoringFolderScroll) {
                viewModel.saveFolderScrollPosition(currentFolderKey, idx, offset)
            }
        }
    }

    // Depth-aware scroll restoration:
    // - Drilling DEEPER into a subfolder starts cleanly at top (0, 0).
    // - Returning BACK to parent/root OR re-entering LibraryScreen restores exact saved position (e.g. folder #40 of 50).
    LaunchedEffect(currentFolderKey) {
        isRestoringFolderScroll = true
        val prevKey = previousFolderKey
        val prevDepth = prevKey?.takeIf { it.isNotEmpty() }?.split("/")?.size ?: 0
        val currDepth = currentFolderKey.takeIf { it.isNotEmpty() }?.split("/")?.size ?: 0
        try {
            if (prevKey != null && prevKey != currentFolderKey && currDepth > prevDepth) {
                gridState.scrollToItem(0, 0)
            } else {
                val (savedIdx, savedOffset) = viewModel.getFolderScrollPosition(currentFolderKey) ?: (0 to 0)
                if (savedIdx > 0 || savedOffset > 0) {
                    if (gridState.layoutInfo.totalItemsCount <= savedIdx) {
                        kotlinx.coroutines.withTimeoutOrNull(800L) {
                            snapshotFlow { gridState.layoutInfo.totalItemsCount }.first { it > savedIdx }
                        }
                    }
                    gridState.scrollToItem(savedIdx, savedOffset)
                } else if (prevKey != null && prevKey != currentFolderKey) {
                    gridState.scrollToItem(0, 0)
                }
            }
        } finally {
            previousFolderKey = currentFolderKey
            isRestoringFolderScroll = false
        }
    }

    Box(modifier = Modifier.fillMaxSize()) {
        Scaffold(
            containerColor = MaterialTheme.colorScheme.background,
            snackbarHost = { SnackbarHost(snackbarHostState) },
            floatingActionButton = {
                if (uiState.allComics.isNotEmpty() && uiState.selectionMode == null) {
                    ExtendedFloatingActionButton(
                        onClick = onPickComicFiles,
                        icon = { Icon(Icons.Default.Add, contentDescription = null) },
                        text = { Text("Importar HQ") },
                        containerColor = MaterialTheme.colorScheme.primary,
                        contentColor = MaterialTheme.colorScheme.onPrimary,
                        modifier = Modifier.testTag("library_fab_import")
                    )
                }
            }
        ) { innerPadding ->
            val isListMode = uiState.viewMode == LibraryViewMode.LIST
            LazyVerticalGrid(
                state = gridState,
                columns = GridCells.Adaptive(minSize = 156.dp),
                contentPadding = PaddingValues(
                    start = 16.dp,
                    end = 16.dp,
                    top = 8.dp,
                    bottom = innerPadding.calculateBottomPadding() + if (uiState.selectionMode != null) 144.dp else 92.dp
                ),
                horizontalArrangement = Arrangement.spacedBy(12.dp),
                verticalArrangement = Arrangement.spacedBy(if (isListMode) 8.dp else 14.dp),
                modifier = Modifier
                    .fillMaxSize()
                    .statusBarsPadding()
            ) {
            // Editorial Header
            item(span = { GridItemSpan(maxLineSpan) }) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(top = 8.dp, bottom = 4.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            Text(
                                text = stringResource(R.string.app_name),
                                style = MaterialTheme.typography.headlineMedium,
                                fontWeight = FontWeight.ExtraBold,
                                maxLines = 1,
                                softWrap = false,
                                overflow = TextOverflow.Ellipsis,
                                color = MaterialTheme.colorScheme.onBackground
                            )
                            if (isOfflineMode) {
                                Surface(
                                    shape = RoundedCornerShape(8.dp),
                                    color = MaterialTheme.colorScheme.secondaryContainer
                                ) {
                                    Row(
                                        modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp),
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.spacedBy(3.dp)
                                    ) {
                                        Icon(
                                            imageVector = Icons.Default.CloudOff,
                                            contentDescription = "Modo Offline ativo",
                                            tint = MaterialTheme.colorScheme.onSecondaryContainer,
                                            modifier = Modifier.size(12.dp)
                                        )
                                        Text(
                                            text = "Offline",
                                            style = MaterialTheme.typography.labelSmall,
                                            fontWeight = FontWeight.Bold,
                                            color = MaterialTheme.colorScheme.onSecondaryContainer
                                        )
                                    }
                                }
                            }
                        }
                        Text(
                            text = when {
                                uiState.allComics.isEmpty() -> stringResource(R.string.library_subtitle)
                                uiState.cloudOnlyCount > 0 ->
                                    "${uiState.cloudOnlyCount} na nuvem (0 MB) • ${uiState.offlineCount} offline (${ComicMetadataParser.formatFileSize(uiState.totalStorageBytes)})"
                                else ->
                                    "${uiState.offlineCount} HQ(s) offline • ${ComicMetadataParser.formatFileSize(uiState.totalStorageBytes)}"
                            },
                            style = MaterialTheme.typography.labelMedium,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }

                    Row(verticalAlignment = Alignment.CenterVertically) {
                        val badgeCount = activeDownloadsCount + failedDownloadsCount
                        IconButton(
                            onClick = onOpenDownloadsManager,
                            modifier = Modifier.testTag("library_downloads_button")
                        ) {
                            BadgedBox(
                                badge = {
                                    if (badgeCount > 0) {
                                        Badge(
                                            containerColor = if (failedDownloadsCount > 0 && activeDownloadsCount == 0) {
                                                MaterialTheme.colorScheme.error
                                            } else {
                                                MaterialTheme.colorScheme.primary
                                            }
                                        ) {
                                            Text(badgeCount.coerceAtMost(99).toString())
                                        }
                                    }
                                }
                            ) {
                                Icon(
                                    imageVector = Icons.Default.Download,
                                    contentDescription = "Ver downloads em andamento, concluídos e com erro",
                                    tint = when {
                                        activeDownloadsCount > 0 -> MaterialTheme.colorScheme.primary
                                        failedDownloadsCount > 0 -> MaterialTheme.colorScheme.error
                                        else -> MaterialTheme.colorScheme.onSurface
                                    }
                                )
                            }
                        }

                        IconButton(
                            onClick = { showAccountSheet = true },
                            modifier = Modifier.testTag("library_account_sync_button")
                        ) {
                            if (!userPhotoUrl.isNullOrBlank()) {
                                AsyncImage(
                                    model = userPhotoUrl,
                                    contentDescription = "Conta Google e sincronização Firebase",
                                    contentScale = ContentScale.Crop,
                                    modifier = Modifier
                                        .size(28.dp)
                                        .clip(CircleShape)
                                        .border(1.5.dp, MaterialTheme.colorScheme.secondary, CircleShape)
                                )
                            } else {
                                Icon(
                                    imageVector = Icons.Default.AccountCircle,
                                    contentDescription = "Conta Google e sincronização Firebase",
                                    tint = MaterialTheme.colorScheme.secondary
                                )
                            }
                        }

                        Box {
                            IconButton(
                                onClick = { sortMenuExpanded = true },
                                modifier = Modifier.testTag("library_sort_button")
                            ) {
                                Icon(
                                    imageVector = Icons.AutoMirrored.Filled.Sort,
                                    contentDescription = "Ordenar coleção"
                                )
                            }
                            DropdownMenu(
                                expanded = sortMenuExpanded,
                                onDismissRequest = { sortMenuExpanded = false }
                            ) {
                                LibrarySort.entries.forEach { sortOption ->
                                    DropdownMenuItem(
                                        text = {
                                            Text(
                                                text = sortOption.labelPt,
                                                fontWeight = if (uiState.sort == sortOption) FontWeight.Bold else FontWeight.Normal,
                                                color = if (uiState.sort == sortOption) {
                                                    MaterialTheme.colorScheme.primary
                                                } else {
                                                    MaterialTheme.colorScheme.onSurface
                                                }
                                            )
                                        },
                                        onClick = {
                                            sortMenuExpanded = false
                                            viewModel.onSortChange(sortOption)
                                        }
                                    )
                                }
                            }
                        }

                        Box {
                            IconButton(
                                onClick = { moreMenuExpanded = true },
                                modifier = Modifier.testTag("library_more_options_button")
                            ) {
                                Icon(
                                    imageVector = Icons.Default.MoreVert,
                                    contentDescription = "Mais opções da estante",
                                    tint = if (updateInfo?.hasUpdate == true) {
                                        MaterialTheme.colorScheme.primary
                                    } else {
                                        MaterialTheme.colorScheme.onSurface
                                    }
                                )
                            }
                            DropdownMenu(
                                expanded = moreMenuExpanded,
                                onDismissRequest = { moreMenuExpanded = false }
                            ) {
                                DropdownMenuItem(
                                    text = {
                                        Text(
                                            text = if (updateInfo?.hasUpdate == true) {
                                                "Nova versão v${updateInfo.remoteVersionName}"
                                            } else {
                                                "Atualizações do GitHub"
                                            },
                                            fontWeight = if (updateInfo?.hasUpdate == true) FontWeight.Bold else FontWeight.Normal,
                                            color = if (updateInfo?.hasUpdate == true) {
                                                MaterialTheme.colorScheme.primary
                                            } else {
                                                MaterialTheme.colorScheme.onSurface
                                            }
                                        )
                                    },
                                    leadingIcon = {
                                        Icon(
                                            imageVector = Icons.Default.SystemUpdate,
                                            contentDescription = null,
                                            tint = if (updateInfo?.hasUpdate == true) {
                                                MaterialTheme.colorScheme.primary
                                            } else {
                                                MaterialTheme.colorScheme.onSurfaceVariant
                                            }
                                        )
                                    },
                                    onClick = {
                                        moreMenuExpanded = false
                                        onOpenUpdateChecker()
                                    },
                                    modifier = Modifier.testTag("library_update_checker_button")
                                )
                                DropdownMenuItem(
                                    text = { Text("Liberar memória / cache") },
                                    leadingIcon = {
                                        Icon(
                                            imageVector = Icons.Default.CleaningServices,
                                            contentDescription = null
                                        )
                                    },
                                    onClick = {
                                        moreMenuExpanded = false
                                        viewModel.refreshCbrCacheSize()
                                        showStorageSheet = true
                                    },
                                    modifier = Modifier.testTag("library_storage_cleanup_button")
                                )
                                DropdownMenuItem(
                                    text = { Text("Permissões do Android") },
                                    leadingIcon = {
                                        Icon(
                                            imageVector = Icons.Default.VerifiedUser,
                                            contentDescription = null,
                                            tint = MaterialTheme.colorScheme.tertiary
                                        )
                                    },
                                    onClick = {
                                        moreMenuExpanded = false
                                        showPermissionsSheet = true
                                    },
                                    modifier = Modifier.testTag("library_permissions_button")
                                )
                                DropdownMenuItem(
                                    text = { Text(if (darkTheme) "Tema Claro" else "Tema Escuro") },
                                    leadingIcon = {
                                        Icon(
                                            imageVector = if (darkTheme) Icons.Default.LightMode else Icons.Default.DarkMode,
                                            contentDescription = null
                                        )
                                    },
                                    onClick = {
                                        moreMenuExpanded = false
                                        onToggleTheme()
                                    },
                                    modifier = Modifier.testTag("library_theme_toggle")
                                )
                            }
                        }

                        IconButton(
                            onClick = { showRightMenu = true },
                            modifier = Modifier.testTag("library_right_menu_button")
                        ) {
                            Icon(
                                imageVector = Icons.Default.Menu,
                                contentDescription = "Abrir menu lateral direito",
                                tint = MaterialTheme.colorScheme.onSurface
                            )
                        }
                    }
                }
            }

            // GitHub Update Available Banner
            if (updateInfo?.hasUpdate == true) {
                item(span = { GridItemSpan(maxLineSpan) }) {
                    Surface(
                        shape = MaterialTheme.shapes.medium,
                        color = MaterialTheme.colorScheme.primaryContainer,
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(MaterialTheme.shapes.medium)
                            .clickable(onClick = onOpenUpdateChecker)
                            .testTag("library_update_available_banner")
                    ) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 14.dp, vertical = 12.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(10.dp)
                        ) {
                            Icon(
                                imageVector = Icons.Default.SystemUpdate,
                                contentDescription = null,
                                tint = MaterialTheme.colorScheme.primary
                            )
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    text = "Nova versão v${updateInfo.remoteVersionName} disponível no GitHub!",
                                    style = MaterialTheme.typography.titleSmall,
                                    fontWeight = FontWeight.Bold,
                                    color = MaterialTheme.colorScheme.onPrimaryContainer
                                )
                                Text(
                                    text = "Toque para ver detalhes e baixar a atualização.",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onPrimaryContainer.copy(alpha = 0.85f)
                                )
                            }
                        }
                    }
                }
            }

            // Live Firebase Sync Progress Banner (when scanning & uploading existing local HQs)
            if (uiState.isSyncingExistingComics && !uiState.cloudSyncStatus.isNullOrBlank()) {
                item(span = { GridItemSpan(maxLineSpan) }) {
                    Surface(
                        shape = MaterialTheme.shapes.medium,
                        color = MaterialTheme.colorScheme.secondaryContainer.copy(alpha = 0.7f),
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("library_firebase_sync_banner")
                    ) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 14.dp, vertical = 10.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(10.dp)
                        ) {
                            CircularProgressIndicator(
                                modifier = Modifier.size(18.dp),
                                strokeWidth = 2.dp,
                                color = MaterialTheme.colorScheme.secondary
                            )
                            Text(
                                text = uiState.cloudSyncStatus.orEmpty(),
                                style = MaterialTheme.typography.labelLarge,
                                color = MaterialTheme.colorScheme.onSecondaryContainer,
                                modifier = Modifier.weight(1f)
                            )
                        }
                    }
                }
            }

            // Active transfers progress
            if (uiState.activeTransfers.isNotEmpty()) {
                item(span = { GridItemSpan(maxLineSpan) }) {
                    ActiveTransfersBanner(transfers = uiState.activeTransfers)
                }
            }

            // Always-accessible smart search bar (instant input + fuzzy similar-title fallback + online fallback)
            item(span = { GridItemSpan(maxLineSpan) }) {
                OutlinedTextField(
                    value = searchInputText,
                    onValueChange = viewModel::onSearchChange,
                    placeholder = { Text(stringResource(R.string.library_search_hint)) },
                    leadingIcon = { Icon(Icons.Default.Search, contentDescription = null) },
                    trailingIcon = {
                        if (searchInputText.isNotEmpty()) {
                            IconButton(
                                onClick = { viewModel.onSearchChange("") },
                                modifier = Modifier.testTag("library_search_clear_button")
                            ) {
                                Icon(Icons.Default.Close, contentDescription = "Limpar busca")
                            }
                        }
                    },
                    singleLine = true,
                    shape = MaterialTheme.shapes.large,
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("library_search_input")
                )
            }

            // Wait quietly for local cache before ever showing empty-library state (zero empty flash on launch)
            if (!uiState.isLibraryLoaded) {
                item(span = { GridItemSpan(maxLineSpan) }) {
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(vertical = 48.dp),
                        contentAlignment = Alignment.Center
                    ) {
                        CircularProgressIndicator(
                            modifier = Modifier.size(28.dp),
                            strokeWidth = 2.5.dp,
                            color = MaterialTheme.colorScheme.primary
                        )
                    }
                }
            } else if (uiState.allComics.isEmpty() && searchInputText.isBlank()) {
                item(span = { GridItemSpan(maxLineSpan) }) {
                    EmptyLibraryShowcase(
                        onPickComicFiles = onPickComicFiles,
                        onGoToDriveTab = onGoToDriveTab,
                        onGoToDiscoverTab = { onGoToDiscoverTab(null) }
                    )
                }
            } else if (uiState.allComics.isNotEmpty()) {
                // Featured "Continue Reading" Hero Card (hide while actively searching)
                if (searchInputText.isBlank()) {
                    uiState.continueReadingComic?.let { heroComic ->
                        item(span = { GridItemSpan(maxLineSpan) }) {
                            ContinueReadingHeroCard(
                                comic = heroComic,
                                nextFolderComic = uiState.nextFolderComicForContinue,
                                onContinue = { onOpenComic(heroComic) },
                                onOpenNextFolderComic = { next -> onOpenComic(next) },
                                onDownloadNextFolderComic = { next ->
                                    viewModel.downloadComicOfflineInBackground(context, next)
                                },
                                onFindNextVolumes = { viewModel.openNextVolumesSearch(heroComic) }
                            )
                        }
                    }
                }

                // View mode (Quadrados vs Lista) + Filter chips (including Pastas toggle)
                item(span = { GridItemSpan(maxLineSpan) }) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .horizontalScroll(rememberScrollState()),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        FilterChip(
                            selected = uiState.viewMode == LibraryViewMode.GRID,
                            onClick = { viewModel.setViewMode(LibraryViewMode.GRID) },
                            leadingIcon = {
                                Icon(
                                    Icons.Default.GridView,
                                    contentDescription = null,
                                    modifier = Modifier.size(16.dp)
                                )
                            },
                            label = { Text("Quadrados") },
                            modifier = Modifier.testTag("library_view_mode_grid")
                        )
                        FilterChip(
                            selected = uiState.viewMode == LibraryViewMode.LIST,
                            onClick = { viewModel.setViewMode(LibraryViewMode.LIST) },
                            leadingIcon = {
                                Icon(
                                    Icons.AutoMirrored.Filled.ViewList,
                                    contentDescription = null,
                                    modifier = Modifier.size(16.dp)
                                )
                            },
                            label = { Text("Lista") },
                            modifier = Modifier.testTag("library_view_mode_list")
                        )
                        FilterChip(
                            selected = uiState.groupBySeries,
                            onClick = viewModel::toggleGroupBySeries,
                            leadingIcon = {
                                Icon(
                                    Icons.Default.FolderCopy,
                                    contentDescription = null,
                                    modifier = Modifier.size(16.dp)
                                )
                            },
                            label = { Text("Pastas (${uiState.rootFolderNodes.size})") },
                            modifier = Modifier.testTag("library_group_series_chip")
                        )
                        LibraryFilter.entries.forEach { filter ->
                            FilterChip(
                                selected = uiState.filter == filter,
                                onClick = { viewModel.onFilterChange(filter) },
                                label = { Text(filter.labelPt) },
                                modifier = Modifier.testTag("library_filter_${filter.name.lowercase()}")
                            )
                        }
                    }
                }

                // Comics Grid:
                // 0) Active search query -> show direct matching HQs immediately (with similar-title banner if fuzzy fallback matched)
                // 1) Inside any nested folder (Marvel -> Individual -> Homem-Aranha -> HQ) -> Breadcrumbs + Subfolders + Direct HQs
                // 2) Root Shelf (Pastas mode) -> Alphabetical Root Folder Cards
                // 3) Flat All Comics mode -> All ComicCoverCards
                val isSearching = uiState.searchQuery.isNotBlank()
                val openedNode = uiState.activeFolderNode
                if (!isSearching && uiState.groupBySeries && openedNode != null) {
                    item(span = { GridItemSpan(maxLineSpan) }, key = "opened_tree_folder_header") {
                        Surface(
                            shape = MaterialTheme.shapes.large,
                            color = MaterialTheme.colorScheme.surfaceContainer,
                            modifier = Modifier
                                .fillMaxWidth()
                                .border(
                                    1.2.dp,
                                    MaterialTheme.colorScheme.primary.copy(alpha = 0.5f),
                                    MaterialTheme.shapes.large
                                )
                                .testTag("library_opened_folder_header")
                        ) {
                            Column(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(horizontal = 8.dp, vertical = 10.dp),
                                verticalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                // Clickable Breadcrumbs showing full Drive path (Estante › Marvel › Individual › Homem-Aranha)
                                Row(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .horizontalScroll(rememberScrollState())
                                        .padding(horizontal = 6.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(4.dp)
                                ) {
                                    AssistChip(
                                        onClick = { viewModel.navigateToFolderDepth(0) },
                                        label = { Text("Estante") },
                                        modifier = Modifier.testTag("folder_breadcrumb_root")
                                    )
                                    openedNode.pathSegments.forEachIndexed { idx, segment ->
                                        val isCurrent = idx == openedNode.pathSegments.lastIndex
                                        Text(
                                            text = "›",
                                            style = MaterialTheme.typography.titleSmall,
                                            color = MaterialTheme.colorScheme.onSurfaceVariant
                                        )
                                        FilterChip(
                                            selected = isCurrent,
                                            onClick = {
                                                if (!isCurrent) {
                                                    viewModel.navigateToFolderDepth(idx + 1)
                                                }
                                            },
                                            label = {
                                                Text(
                                                    text = segment,
                                                    maxLines = 1,
                                                    overflow = TextOverflow.Ellipsis
                                                )
                                            },
                                            modifier = Modifier.testTag("folder_breadcrumb_$idx")
                                        )
                                    }
                                }

                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                                ) {
                                    IconButton(
                                        onClick = viewModel::navigateFolderBack,
                                        modifier = Modifier.testTag("library_folder_back_button")
                                    ) {
                                        Icon(
                                            imageVector = Icons.AutoMirrored.Filled.ArrowBack,
                                            contentDescription = "Voltar"
                                        )
                                    }
                                    Icon(
                                        imageVector = if (openedNode.hasSubfolders) Icons.Default.FolderCopy else Icons.Default.Folder,
                                        contentDescription = null,
                                        tint = MaterialTheme.colorScheme.primary
                                    )
                                    Column(modifier = Modifier.weight(1f)) {
                                        Text(
                                            text = openedNode.name,
                                            style = MaterialTheme.typography.titleLarge,
                                            fontWeight = FontWeight.Bold,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis
                                        )
                                        val summaryText = buildString {
                                            if (openedNode.hasSubfolders) {
                                                append("${openedNode.subfolders.size} pasta(s)")
                                                if (openedNode.directComics.isNotEmpty()) {
                                                    append(" • ${openedNode.directComics.size} HQ(s) aqui")
                                                }
                                                append(" • ${openedNode.totalCount} no total")
                                            } else {
                                                append("${openedNode.totalCount} edição(ões) do 1º ao último • ${openedNode.offlineCount} offline • ${openedNode.cloudCount} nuvem")
                                            }
                                        }
                                        Text(
                                            text = summaryText,
                                            style = MaterialTheme.typography.labelMedium,
                                            color = MaterialTheme.colorScheme.onSurfaceVariant
                                        )
                                    }
                                }

                                Row(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .padding(horizontal = 6.dp),
                                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                                ) {
                                    if (openedNode.cloudCount > 0) {
                                        Button(
                                            onClick = {
                                                onDownloadFolderOffline(
                                                    openedNode.name,
                                                    openedNode.allComics
                                                )
                                            },
                                            modifier = Modifier
                                                .weight(1f)
                                                .height(48.dp)
                                                .testTag("library_download_subfolder_button")
                                        ) {
                                            Icon(Icons.Outlined.CloudDownload, contentDescription = null)
                                            Spacer(modifier = Modifier.width(6.dp))
                                            Text(
                                                text = "Baixar (${openedNode.cloudCount})",
                                                maxLines = 1,
                                                overflow = TextOverflow.Ellipsis
                                            )
                                        }
                                    }
                                    OutlinedButton(
                                        onClick = { viewModel.hideFolderNode(openedNode) },
                                        modifier = Modifier
                                            .weight(1f)
                                            .height(48.dp)
                                            .testTag("library_hide_opened_folder_button")
                                    ) {
                                        Icon(Icons.Default.VisibilityOff, contentDescription = null)
                                        Spacer(modifier = Modifier.width(6.dp))
                                        Text(
                                            text = "Ocultar Pasta",
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis
                                        )
                                    }
                                }
                            }
                        }
                    }

                    if (openedNode.subfolders.isNotEmpty()) {
                        items(
                            items = openedNode.subfolders,
                            key = { "tree_sub_${it.fullPathKey}" },
                            span = if (isListMode) { _ -> GridItemSpan(maxLineSpan) } else null,
                            contentType = { if (isListMode) "tree_sub_list" else "tree_sub_grid" }
                        ) { childNode ->
                            val isSelectionMode = uiState.selectionMode != null
                            val isSelected = isSelectionMode && childNode.isFullySelectedIn(uiState.selectedComicIds)
                            if (isListMode) {
                                FolderTreeListRow(
                                    node = childNode,
                                    onOpenFolder = { openFolderPreservingScroll(childNode) },
                                    onDownloadFolderOffline = {
                                        onDownloadFolderOffline(childNode.name, childNode.allComics)
                                    },
                                    onHideFolder = { viewModel.hideFolderNode(childNode) },
                                    isSelectionMode = isSelectionMode,
                                    isSelected = isSelected,
                                    onToggleSelect = { viewModel.toggleFolderSelection(childNode.allComicIds) }
                                )
                            } else {
                                FolderTreeCard(
                                    node = childNode,
                                    onOpenFolder = { openFolderPreservingScroll(childNode) },
                                    onDownloadFolderOffline = {
                                        onDownloadFolderOffline(childNode.name, childNode.allComics)
                                    },
                                    onHideFolder = { viewModel.hideFolderNode(childNode) },
                                    isSelectionMode = isSelectionMode,
                                    isSelected = isSelected,
                                    onToggleSelect = { viewModel.toggleFolderSelection(childNode.allComicIds) }
                                )
                            }
                        }
                    }

                    if (openedNode.directComics.isNotEmpty()) {
                        items(
                            items = openedNode.directComics,
                            key = { it.id },
                            span = if (isListMode) { _ -> GridItemSpan(maxLineSpan) } else null,
                            contentType = { if (isListMode) "comic_list" else "comic_grid" }
                        ) { comic ->
                            val isSelectionMode = uiState.selectionMode != null
                            val isSelected = comic.id in uiState.selectedComicIds
                            if (isListMode) {
                                ComicListRow(
                                    comic = comic,
                                    onOpenReader = { onOpenComic(comic) },
                                    onToggleFavorite = { viewModel.toggleFavorite(comic) },
                                    onSearchCover = { viewModel.openCoverSearch(comic) },
                                    onSearchNextVolumes = { viewModel.openNextVolumesSearch(comic) },
                                    onEditDetails = { viewModel.openEditComic(comic) },
                                    onDelete = { viewModel.deleteComic(comic) },
                                    isSelectionMode = isSelectionMode,
                                    isSelected = isSelected,
                                    onToggleSelect = { viewModel.toggleComicSelection(comic.id) }
                                )
                            } else {
                                ComicCoverCard(
                                    comic = comic,
                                    onOpenReader = { onOpenComic(comic) },
                                    onToggleFavorite = { viewModel.toggleFavorite(comic) },
                                    onSearchCover = { viewModel.openCoverSearch(comic) },
                                    onSearchNextVolumes = { viewModel.openNextVolumesSearch(comic) },
                                    onEditDetails = { viewModel.openEditComic(comic) },
                                    onDelete = { viewModel.deleteComic(comic) },
                                    isSelectionMode = isSelectionMode,
                                    isSelected = isSelected,
                                    onToggleSelect = { viewModel.toggleComicSelection(comic.id) }
                                )
                            }
                        }
                    }
                } else if (!isSearching && uiState.groupBySeries && uiState.rootFolderNodes.isNotEmpty()) {
                    items(
                        items = uiState.rootFolderNodes,
                        key = { "tree_root_${it.fullPathKey}" },
                        span = if (isListMode) { _ -> GridItemSpan(maxLineSpan) } else null,
                        contentType = { if (isListMode) "tree_root_list" else "tree_root_grid" }
                    ) { rootNode ->
                        val isSelectionMode = uiState.selectionMode != null
                        val isSelected = isSelectionMode && rootNode.isFullySelectedIn(uiState.selectedComicIds)
                        if (isListMode) {
                            FolderTreeListRow(
                                node = rootNode,
                                onOpenFolder = { openFolderPreservingScroll(rootNode) },
                                onDownloadFolderOffline = {
                                    onDownloadFolderOffline(rootNode.name, rootNode.allComics)
                                },
                                onHideFolder = { viewModel.hideFolderNode(rootNode) },
                                isSelectionMode = isSelectionMode,
                                isSelected = isSelected,
                                onToggleSelect = { viewModel.toggleFolderSelection(rootNode.allComicIds) }
                            )
                        } else {
                            FolderTreeCard(
                                node = rootNode,
                                onOpenFolder = { openFolderPreservingScroll(rootNode) },
                                onDownloadFolderOffline = {
                                    onDownloadFolderOffline(rootNode.name, rootNode.allComics)
                                },
                                onHideFolder = { viewModel.hideFolderNode(rootNode) },
                                isSelectionMode = isSelectionMode,
                                isSelected = isSelected,
                                onToggleSelect = { viewModel.toggleFolderSelection(rootNode.allComicIds) }
                            )
                        }
                    }
                } else if (uiState.filteredComics.isNotEmpty()) {
                    if (isSearching && uiState.isSimilarSearchResults) {
                        item(span = { GridItemSpan(maxLineSpan) }, key = "similar_search_banner") {
                            Surface(
                                shape = MaterialTheme.shapes.medium,
                                color = MaterialTheme.colorScheme.secondaryContainer.copy(alpha = 0.78f),
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .testTag("library_similar_search_banner")
                            ) {
                                Row(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .padding(horizontal = 14.dp, vertical = 10.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                                ) {
                                    Icon(
                                        imageVector = Icons.Default.AutoAwesome,
                                        contentDescription = null,
                                        tint = MaterialTheme.colorScheme.onSecondaryContainer,
                                        modifier = Modifier.size(18.dp)
                                    )
                                    Text(
                                        text = "Nenhum título exato encontrado • Mostrando títulos semelhantes a \"${uiState.searchQuery.trim()}\"",
                                        style = MaterialTheme.typography.labelLarge,
                                        color = MaterialTheme.colorScheme.onSecondaryContainer
                                    )
                                }
                            }
                        }
                    }
                    items(
                        items = uiState.filteredComics,
                        key = { it.id },
                        span = if (isListMode) { _ -> GridItemSpan(maxLineSpan) } else null,
                        contentType = { if (isListMode) "comic_list" else "comic_grid" }
                    ) { comic ->
                        val isSelectionMode = uiState.selectionMode != null
                        val isSelected = comic.id in uiState.selectedComicIds
                        if (isListMode) {
                            ComicListRow(
                                comic = comic,
                                onOpenReader = { onOpenComic(comic) },
                                onToggleFavorite = { viewModel.toggleFavorite(comic) },
                                onSearchCover = { viewModel.openCoverSearch(comic) },
                                onSearchNextVolumes = { viewModel.openNextVolumesSearch(comic) },
                                onEditDetails = { viewModel.openEditComic(comic) },
                                onDelete = { viewModel.deleteComic(comic) },
                                isSelectionMode = isSelectionMode,
                                isSelected = isSelected,
                                onToggleSelect = { viewModel.toggleComicSelection(comic.id) }
                            )
                        } else {
                            ComicCoverCard(
                                comic = comic,
                                onOpenReader = { onOpenComic(comic) },
                                onToggleFavorite = { viewModel.toggleFavorite(comic) },
                                onSearchCover = { viewModel.openCoverSearch(comic) },
                                onSearchNextVolumes = { viewModel.openNextVolumesSearch(comic) },
                                onEditDetails = { viewModel.openEditComic(comic) },
                                onDelete = { viewModel.deleteComic(comic) },
                                isSelectionMode = isSelectionMode,
                                isSelected = isSelected,
                                onToggleSelect = { viewModel.toggleComicSelection(comic.id) }
                            )
                        }
                    }
                }
            }

            // Direct in-app online search fallback when searching for a volume not in library
            if (uiState.searchQuery.isNotBlank()) {
                item(span = { GridItemSpan(maxLineSpan) }) {
                    LibraryOnlineSearchCard(
                        query = uiState.searchQuery.trim(),
                        hasLocalMatches = uiState.filteredComics.isNotEmpty(),
                        repositories = uiState.repositories,
                        onOpenSiteInApp = { repo ->
                            inAppRepoViewer = repo.name to repo.buildDirectSearchUrl(uiState.searchQuery.trim())
                        },
                        onSearchInDiscover = { onGoToDiscoverTab(uiState.searchQuery.trim()) }
                    )
                }
            }
        }
    }

        // Floating In-Place Multi-Selection Confirmation Bar (anchored at bottom without shifting grid scroll)
        uiState.selectionMode?.let { mode ->
            LibrarySelectionBottomBar(
                selectionMode = mode,
                selectedCount = uiState.selectedComicIds.size,
                onSwitchMode = viewModel::switchSelectionMode,
                onSelectAll = viewModel::selectAllVisibleInCurrentView,
                onCancel = viewModel::cancelSelectionMode,
                onConfirm = {
                    when (mode) {
                        LibrarySelectionActionMode.DELETE -> showDeleteConfirmDialog = true
                        LibrarySelectionActionMode.HIDE -> viewModel.confirmHideSelected()
                    }
                },
                modifier = Modifier.align(Alignment.BottomCenter)
            )
        }

        // Right-Side Lateral Menu (Apagar / Ocultar / Pasta Oculta)
        LibraryRightSideMenuOverlay(
            visible = showRightMenu,
            hiddenCount = uiState.hiddenComics.size,
            hasHiddenPassword = uiState.hasHiddenPassword,
            onStartDeleteMode = {
                showRightMenu = false
                viewModel.startSelectionMode(LibrarySelectionActionMode.DELETE)
            },
            onStartHideMode = {
                showRightMenu = false
                viewModel.startSelectionMode(LibrarySelectionActionMode.HIDE)
            },
            onOpenHiddenFolder = {
                showRightMenu = false
                if (!uiState.isHiddenFolderUnlocked) {
                    viewModel.refreshHiddenPasswordFromCloud()
                    showHiddenPasswordDialog = true
                }
            },
            onDismiss = { showRightMenu = false }
        )
    }

    if (showDeleteConfirmDialog) {
        DeleteFromAppAndFirebaseConfirmDialog(
            count = uiState.selectedComicIds.size,
            onConfirm = {
                showDeleteConfirmDialog = false
                viewModel.confirmDeleteSelectedFromAppAndFirebase()
            },
            onDismiss = { showDeleteConfirmDialog = false }
        )
    }

    if (showHiddenPasswordDialog) {
        HiddenFolderPasswordDialog(
            hasPassword = uiState.hasHiddenPassword,
            isChangePasswordMode = false,
            onRegisterPassword = viewModel::registerHiddenPassword,
            onVerifyPassword = viewModel::verifyHiddenPassword,
            onDismiss = { showHiddenPasswordDialog = false }
        )
    }

    if (uiState.isHiddenFolderUnlocked) {
        HiddenFolderSheetDialog(
            hiddenComics = uiState.hiddenComics,
            hiddenFolderNodes = uiState.hiddenFolderNodes,
            lastReadHiddenComicOverride = uiState.hiddenContinueReadingComic,
            showPrivacyBlackout = showPrivacyBlackout,
            onOpenComic = { comic ->
                onOpenComic(comic)
                viewModel.lockHiddenFolder()
            },
            onUnhideComics = viewModel::unhideComics,
            onDeleteFromAppAndFirebase = viewModel::deleteHiddenComicsFromAppAndFirebase,
            onChangePassword = viewModel::changeHiddenPassword,
            onCloseAndLock = viewModel::lockHiddenFolder
        )
    }

    // Bottom Sheets for Cover Search, Next Volumes, and Metadata Editing
    if (uiState.coverSearch.comic != null) {
        CoverSearchBottomSheet(
            state = uiState.coverSearch,
            onQueryChange = viewModel::updateCoverSearchQuery,
            onSubmitSearch = viewModel::submitCoverSearch,
            onSelectCover = viewModel::applyCoverCandidate,
            onDismiss = viewModel::dismissCoverSearch
        )
    }

    if (uiState.nextVolumeSearch.comic != null) {
        NextVolumesBottomSheet(
            state = uiState.nextVolumeSearch,
            onDownloadVolume = viewModel::downloadNextVolume,
            onExploreSeries = { series ->
                viewModel.dismissNextVolumesSearch()
                onGoToDiscoverTab(series)
            },
            onSearchGoogleRepos = { query ->
                viewModel.dismissNextVolumesSearch()
                onGoToDiscoverTab(query)
            },
            onDismiss = viewModel::dismissNextVolumesSearch
        )
    }

    uiState.editingComic?.let { comicToEdit ->
        ComicEditBottomSheet(
            comic = comicToEdit,
            onSave = { title, series, vol, author, mode ->
                viewModel.saveComicMetadata(comicToEdit, title, series, vol, author, mode)
            },
            onDelete = { viewModel.deleteComic(comicToEdit) },
            onDismiss = viewModel::dismissEditComic
        )
    }

    if (showStorageSheet) {
        StorageCleanupBottomSheet(
            allComics = uiState.allComics,
            cbrCacheBytes = uiState.cbrCacheBytes,
            onDeleteComics = viewModel::deleteComicsBatch,
            onClearCbrCache = viewModel::clearCbrCache,
            onDismiss = { showStorageSheet = false }
        )
    }

    if (showPermissionsSheet) {
        AndroidPermissionsSheet(
            persistedFolderLabel = androidExportFolderLabel,
            onRequestAndroidFolderAccess = onRequestAndroidFolderAccess,
            onDismiss = { showPermissionsSheet = false }
        )
    }

    if (showAccountSheet) {
        AccountSyncBottomSheet(
            displayName = userDisplayName,
            email = userEmail,
            photoUrl = userPhotoUrl,
            cloudSyncStatus = uiState.cloudSyncStatus,
            onSyncNow = onSyncNow,
            onSignOut = onSignOut,
            onDismiss = { showAccountSheet = false }
        )
    }

    inAppRepoViewer?.let { (repoName, repoUrl) ->
        InAppCatalogViewerDialog(
            title = repoName,
            initialUrl = repoUrl,
            onInterceptArchiveUrl = { request ->
                viewModel.downloadFromVisitedSite(context, request)
            },
            onDismiss = { inAppRepoViewer = null }
        )
    }
}

@Composable
private fun LibraryCoverProgressBanner(progress: CoverEnrichmentProgress) {
    val pct = (progress.fraction * 100f).toInt().coerceIn(0, 100)
    Surface(
        shape = MaterialTheme.shapes.medium,
        color = MaterialTheme.colorScheme.tertiaryContainer.copy(alpha = 0.72f),
        modifier = Modifier
            .fillMaxWidth()
            .testTag("library_cover_progress_banner")
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 14.dp, vertical = 10.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Icon(
                    imageVector = Icons.Default.AutoAwesome,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.onTertiaryContainer,
                    modifier = Modifier.size(18.dp)
                )
                Text(
                    text = "Atualizando capas (${progress.processedCount}/${progress.totalPendingCount})",
                    style = MaterialTheme.typography.labelLarge,
                    fontWeight = FontWeight.Bold,
                    color = MaterialTheme.colorScheme.onTertiaryContainer,
                    modifier = Modifier.weight(1f)
                )
                Text(
                    text = "$pct%",
                    style = MaterialTheme.typography.labelMedium,
                    fontWeight = FontWeight.Bold,
                    color = MaterialTheme.colorScheme.onTertiaryContainer
                )
            }
            LinearProgressIndicator(
                progress = { progress.fraction },
                color = MaterialTheme.colorScheme.tertiary,
                trackColor = MaterialTheme.colorScheme.onTertiaryContainer.copy(alpha = 0.16f),
                modifier = Modifier
                    .fillMaxWidth()
                    .height(6.dp)
                    .clip(RoundedCornerShape(3.dp))
            )
            if (progress.currentTitle.isNotBlank()) {
                Text(
                    text = progress.currentTitle,
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onTertiaryContainer.copy(alpha = 0.85f),
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
        }
    }
}

@Composable
private fun LibraryOnlineSearchCard(
    query: String,
    hasLocalMatches: Boolean,
    repositories: List<ComicRepositorySource>,
    onOpenSiteInApp: (ComicRepositorySource) -> Unit,
    onSearchInDiscover: () -> Unit
) {
    Surface(
        shape = MaterialTheme.shapes.large,
        color = MaterialTheme.colorScheme.surfaceContainer,
        modifier = Modifier
            .fillMaxWidth()
            .border(
                1.dp,
                MaterialTheme.colorScheme.tertiary.copy(alpha = 0.45f),
                MaterialTheme.shapes.large
            )
            .testTag("library_google_fallback_card")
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
                    tint = MaterialTheme.colorScheme.tertiary
                )
                Text(
                    text = if (hasLocalMatches) {
                        "Procurar mais volumes de \"$query\" no app"
                    } else {
                        "\"$query\" não está na sua estante offline"
                    },
                    style = MaterialTheme.typography.titleMedium
                )
            }
            Text(
                text = "Veja capas e prévias de HQs e mangás disponíveis para ler agora ou baixar (.CBZ, .CBR, .PDF, .MOBI e .EPUB) direto no QuadriBox — sem sair do app.",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )

            Button(
                onClick = onSearchInDiscover,
                modifier = Modifier
                    .fillMaxWidth()
                    .height(48.dp)
                    .testTag("library_fallback_discover_button")
            ) {
                Icon(Icons.Default.Explore, contentDescription = null, modifier = Modifier.size(18.dp))
                Spacer(modifier = Modifier.width(8.dp))
                Text("Buscar \"$query\" com Prévias no App")
            }

            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                repositories.forEach { repo ->
                    AssistChip(
                        onClick = { onOpenSiteInApp(repo) },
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

@Composable
private fun ContinueReadingHeroCard(
    comic: ComicEntity,
    nextFolderComic: ComicEntity?,
    onContinue: () -> Unit,
    onOpenNextFolderComic: (ComicEntity) -> Unit,
    onDownloadNextFolderComic: (ComicEntity) -> Unit,
    onFindNextVolumes: () -> Unit
) {
    val isNearlyOrFullyDone = comic.isCompleted || comic.progressFraction >= 0.85f

    Surface(
        shape = MaterialTheme.shapes.large,
        color = MaterialTheme.colorScheme.surfaceContainer,
        tonalElevation = 4.dp,
        modifier = Modifier
            .fillMaxWidth()
            .border(
                1.dp,
                MaterialTheme.colorScheme.outlineVariant,
                MaterialTheme.shapes.large
            )
            .clip(MaterialTheme.shapes.large)
            .clickable(onClick = onContinue)
            .testTag("library_continue_hero")
    ) {
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .background(
                    Brush.horizontalGradient(
                        colors = listOf(
                            MaterialTheme.colorScheme.surfaceContainer,
                            MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.25f)
                        )
                    )
                )
                .padding(14.dp)
        ) {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Row(
                    horizontalArrangement = Arrangement.spacedBy(14.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Box(
                        modifier = Modifier
                            .width(86.dp)
                            .aspectRatio(0.68f)
                            .clip(MaterialTheme.shapes.small)
                            .background(MaterialTheme.colorScheme.surfaceContainerHigh)
                    ) {
                        ComicArtworkCover(
                            comic = comic,
                            contentDescription = comic.title,
                            compact = true,
                            modifier = Modifier.fillMaxSize()
                        )
                    }

                    Column(
                        modifier = Modifier.weight(1f),
                        verticalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        Text(
                            text = if (comic.isCompleted) {
                                "EDIÇÃO FINALIZADA"
                            } else {
                                stringResource(R.string.action_continue_reading).uppercase()
                            },
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.secondary,
                            fontWeight = FontWeight.Bold
                        )
                        Text(
                            text = comic.title,
                            style = MaterialTheme.typography.titleLarge,
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis
                        )
                        val pct = (comic.progressFraction * 100).toInt()
                        Text(
                            text = "Página ${comic.currentPage + 1} de ${comic.totalPages.coerceAtLeast(1)} • $pct%",
                            style = MaterialTheme.typography.labelMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                        LinearProgressIndicator(
                            progress = { comic.progressFraction },
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(5.dp)
                                .clip(RoundedCornerShape(4.dp)),
                            color = MaterialTheme.colorScheme.primary
                        )

                        Row(
                            modifier = Modifier.padding(top = 4.dp),
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            Button(
                                onClick = onContinue,
                                contentPadding = PaddingValues(horizontal = 14.dp, vertical = 8.dp),
                                modifier = Modifier.testTag("hero_continue_button")
                            ) {
                                Icon(Icons.Default.PlayArrow, contentDescription = null, modifier = Modifier.size(18.dp))
                                Spacer(modifier = Modifier.width(4.dp))
                                Text(if (comic.isCompleted) "Reler" else "Ler Agora")
                            }
                            if (nextFolderComic != null && !isNearlyOrFullyDone) {
                                OutlinedButton(
                                    onClick = {
                                        if (nextFolderComic.isCloudOnly) {
                                            onDownloadNextFolderComic(nextFolderComic)
                                        } else {
                                            onOpenNextFolderComic(nextFolderComic)
                                        }
                                    },
                                    contentPadding = PaddingValues(horizontal = 12.dp, vertical = 8.dp),
                                    modifier = Modifier.testTag("hero_next_folder_quick_button")
                                ) {
                                    Icon(
                                        imageVector = if (nextFolderComic.isCloudOnly) Icons.Outlined.CloudDownload else Icons.Default.PlayArrow,
                                        contentDescription = null,
                                        modifier = Modifier.size(16.dp)
                                    )
                                    Spacer(modifier = Modifier.width(4.dp))
                                    Text(if (nextFolderComic.isCloudOnly) "Baixar Próx." else "Próx. Vol.")
                                }
                            } else if (nextFolderComic == null) {
                                OutlinedButton(
                                    onClick = onFindNextVolumes,
                                    contentPadding = PaddingValues(horizontal = 12.dp, vertical = 8.dp),
                                    modifier = Modifier.testTag("hero_next_volumes_button")
                                ) {
                                    Icon(Icons.Default.AutoAwesome, contentDescription = null, modifier = Modifier.size(16.dp))
                                    Spacer(modifier = Modifier.width(4.dp))
                                    Text("Próx. Vol.")
                                }
                            }
                        }
                    }
                }

                // Proactive Next-Volume-in-Folder suggestion whenever current issue is nearly done or completed
                if (nextFolderComic != null && isNearlyOrFullyDone) {
                    Surface(
                        shape = MaterialTheme.shapes.medium,
                        color = MaterialTheme.colorScheme.secondaryContainer.copy(alpha = 0.65f),
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("hero_next_folder_suggestion_banner")
                    ) {
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 12.dp, vertical = 10.dp),
                            verticalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            Text(
                                text = if (!nextFolderComic.isCloudOnly) {
                                    "Próximo da pasta já baixado: ${nextFolderComic.title}"
                                } else {
                                    "Próximo da pasta disponível: ${nextFolderComic.title}"
                                },
                                style = MaterialTheme.typography.labelLarge,
                                fontWeight = FontWeight.Bold,
                                color = MaterialTheme.colorScheme.onSecondaryContainer,
                                maxLines = 2,
                                overflow = TextOverflow.Ellipsis
                            )
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                if (!nextFolderComic.isCloudOnly) {
                                    Button(
                                        onClick = { onOpenNextFolderComic(nextFolderComic) },
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .height(48.dp)
                                            .testTag("hero_open_next_folder_button")
                                    ) {
                                        Icon(Icons.Default.PlayArrow, contentDescription = null, modifier = Modifier.size(18.dp))
                                        Spacer(modifier = Modifier.width(6.dp))
                                        Text(
                                            text = "Abrir Próximo Volume",
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis
                                        )
                                    }
                                } else {
                                    Button(
                                        onClick = { onDownloadNextFolderComic(nextFolderComic) },
                                        modifier = Modifier
                                            .weight(1f)
                                            .height(48.dp)
                                            .testTag("hero_download_next_folder_button")
                                    ) {
                                        Icon(Icons.Outlined.CloudDownload, contentDescription = null, modifier = Modifier.size(18.dp))
                                        Spacer(modifier = Modifier.width(6.dp))
                                        Text(
                                            text = "Baixar Próximo",
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis
                                        )
                                    }
                                    OutlinedButton(
                                        onClick = { onOpenNextFolderComic(nextFolderComic) },
                                        modifier = Modifier
                                            .height(48.dp)
                                            .testTag("hero_stream_next_folder_button")
                                    ) {
                                        Text("Ler Online")
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun EmptyLibraryShowcase(
    onPickComicFiles: () -> Unit,
    onGoToDriveTab: () -> Unit,
    onGoToDiscoverTab: () -> Unit
) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(vertical = 8.dp),
        verticalArrangement = Arrangement.spacedBy(18.dp)
    ) {
        Surface(
            shape = MaterialTheme.shapes.extraLarge,
            color = MaterialTheme.colorScheme.surfaceContainer,
            modifier = Modifier
                .fillMaxWidth()
                .border(1.dp, MaterialTheme.colorScheme.outlineVariant, MaterialTheme.shapes.extraLarge)
        ) {
            Column {
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .aspectRatio(16f / 9f)
                ) {
                    DownsampledDrawableBanner(
                        drawableResId = R.drawable.img_empty_shelf_1797429898567,
                        contentDescription = stringResource(R.string.cd_empty_shelf_art),
                        modifier = Modifier.fillMaxSize()
                    )
                    Box(
                        modifier = Modifier
                            .fillMaxSize()
                            .background(
                                Brush.verticalGradient(
                                    colors = listOf(Color.Transparent, Color(0xCC12141C))
                                )
                            )
                    )
                    Surface(
                        shape = RoundedCornerShape(10.dp),
                        color = MaterialTheme.colorScheme.primary,
                        modifier = Modifier
                            .align(Alignment.BottomStart)
                            .padding(14.dp)
                    ) {
                        Text(
                            text = "CBR • CBZ • PDF • MOBI • EPUB • ZIP",
                            style = MaterialTheme.typography.labelMedium,
                            color = MaterialTheme.colorScheme.onPrimary,
                            fontWeight = FontWeight.Bold,
                            modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp)
                        )
                    }
                }

                Column(
                    modifier = Modifier.padding(20.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    Text(
                        text = stringResource(R.string.library_empty_title),
                        style = MaterialTheme.typography.headlineMedium
                    )
                    Text(
                        text = stringResource(R.string.library_empty_subtitle),
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )

                    Spacer(modifier = Modifier.height(6.dp))

                    Button(
                        onClick = onPickComicFiles,
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(52.dp)
                            .testTag("empty_import_button")
                    ) {
                        Icon(Icons.Default.FolderZip, contentDescription = null)
                        Spacer(modifier = Modifier.width(8.dp))
                        Text(stringResource(R.string.action_import_files))
                    }

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        OutlinedButton(
                            onClick = onGoToDriveTab,
                            modifier = Modifier
                                .weight(1f)
                                .height(48.dp)
                                .testTag("empty_drive_button")
                        ) {
                            Icon(Icons.Outlined.CloudDownload, contentDescription = null, modifier = Modifier.size(18.dp))
                            Spacer(modifier = Modifier.width(6.dp))
                            Text("Google Drive")
                        }
                        OutlinedButton(
                            onClick = onGoToDiscoverTab,
                            modifier = Modifier
                                .weight(1f)
                                .height(48.dp)
                                .testTag("empty_discover_button")
                        ) {
                            Icon(Icons.Default.Explore, contentDescription = null, modifier = Modifier.size(18.dp))
                            Spacer(modifier = Modifier.width(6.dp))
                            Text("Explorar")
                        }
                    }
                }
            }
        }
    }
}
