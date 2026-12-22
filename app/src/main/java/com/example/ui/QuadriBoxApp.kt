package com.example.ui

import android.Manifest
import android.app.Activity
import android.content.Context
import android.content.ContextWrapper
import android.content.Intent
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.net.Uri
import android.os.Build
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.IntentSenderRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.AddToDrive
import androidx.compose.material.icons.filled.CollectionsBookmark
import androidx.compose.material.icons.filled.Explore
import androidx.compose.material.icons.filled.Route
import androidx.compose.material.icons.outlined.AddToDrive
import androidx.compose.material.icons.outlined.CollectionsBookmark
import androidx.compose.material.icons.outlined.Explore
import androidx.compose.material.icons.outlined.Route
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.NavigationRail
import androidx.compose.material3.NavigationRailItem
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.repeatOnLifecycle
import androidx.navigation.NavGraph.Companion.findStartDestination
import androidx.navigation.NavType
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.currentBackStackEntryAsState
import androidx.navigation.compose.rememberNavController
import androidx.navigation.navArgument
import com.example.R
import com.example.data.archive.ComicMetadataParser
import com.example.data.local.ComicEntity
import com.example.data.local.ReaderPreferences
import com.example.data.notifications.DownloadNotificationHelper
import com.example.data.remote.AppUpdateChecker
import com.example.data.remote.AppUpdateInfo
import com.example.data.remote.FirestoreComicSyncRepository
import com.example.data.remote.GoogleDriveAuthManager
import com.example.data.remote.NetworkModule
import com.example.data.repository.ComicRepository
import com.example.data.repository.DownloadHistoryManager
import com.example.data.repository.DownloadRecord
import com.example.data.repository.DownloadRecordStatus
import com.example.data.repository.DownloadRetryKind
import com.example.data.repository.WebSiteDownloadRequest
import com.example.data.service.BackgroundImportService
import com.example.data.service.BackgroundImportTask
import com.example.ui.components.CloudComicActionSheet
import com.example.ui.components.DownloadCompletedPrompt
import com.example.ui.components.DownloadsManagerSheet
import com.example.ui.components.GlobalBackgroundImportBar
import com.example.ui.components.GlobalDownloadCompletedBar
import com.example.ui.components.UpdateAvailableAlertDialog
import com.example.ui.components.UpdateCheckerSheet
import com.example.ui.screens.ComicReaderScreen
import com.example.ui.screens.DiscoverScreen
import com.example.ui.screens.DriveHubScreen
import com.example.ui.screens.LibraryScreen
import com.example.ui.screens.TrailsScreen
import com.example.ui.viewmodel.DiscoverViewModel
import com.example.ui.viewmodel.DriveViewModel
import com.example.ui.viewmodel.LibraryViewModel
import com.example.ui.viewmodel.OnlineStreamRequest
import com.example.ui.viewmodel.ReaderLoadState
import com.example.ui.viewmodel.ReaderViewModel
import com.example.ui.viewmodel.TrailsViewModel
import com.google.firebase.auth.FirebaseUser
import com.google.firebase.firestore.FirebaseFirestoreException
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.FlowPreview
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.debounce
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch

object QuadriBoxRoutes {
    const val ROUTE_LIBRARY = "library"
    const val ROUTE_TRAILS = "trails"
    const val ROUTE_DRIVE = "drive"
    const val ROUTE_DISCOVER = "discover"
    const val ROUTE_READER = "reader/{comicId}"
    const val ROUTE_ONLINE_READER = "online_reader"

    fun readerRoute(comicId: Long): String = "reader/$comicId"
}

private data class TopDestination(
    val route: String,
    val labelRes: Int,
    val selectedIcon: ImageVector,
    val unselectedIcon: ImageVector,
    val testTag: String
)

private val topDestinations = listOf(
    TopDestination(
        route = QuadriBoxRoutes.ROUTE_LIBRARY,
        labelRes = R.string.nav_library,
        selectedIcon = Icons.Filled.CollectionsBookmark,
        unselectedIcon = Icons.Outlined.CollectionsBookmark,
        testTag = "nav_tab_library"
    ),
    TopDestination(
        route = QuadriBoxRoutes.ROUTE_TRAILS,
        labelRes = R.string.nav_trails,
        selectedIcon = Icons.Filled.Route,
        unselectedIcon = Icons.Outlined.Route,
        testTag = "nav_tab_trails"
    ),
    TopDestination(
        route = QuadriBoxRoutes.ROUTE_DRIVE,
        labelRes = R.string.nav_drive,
        selectedIcon = Icons.Filled.AddToDrive,
        unselectedIcon = Icons.Outlined.AddToDrive,
        testTag = "nav_tab_drive"
    ),
    TopDestination(
        route = QuadriBoxRoutes.ROUTE_DISCOVER,
        labelRes = R.string.nav_discover,
        selectedIcon = Icons.Filled.Explore,
        unselectedIcon = Icons.Outlined.Explore,
        testTag = "nav_tab_discover"
    )
)

@OptIn(FlowPreview::class)
@Composable
fun QuadriBoxApp(
    currentUser: FirebaseUser,
    firestoreSyncRepositoryProvider: () -> FirestoreComicSyncRepository?,
    comicRepository: ComicRepository,
    libraryViewModel: LibraryViewModel,
    trailsViewModel: TrailsViewModel,
    driveViewModel: DriveViewModel,
    discoverViewModel: DiscoverViewModel,
    readerViewModel: ReaderViewModel,
    readerPreferences: ReaderPreferences,
    initialTabRoute: String = QuadriBoxRoutes.ROUTE_LIBRARY,
    darkTheme: Boolean,
    androidExportFolderLabel: String?,
    savedGithubRepo: String,
    onToggleTheme: () -> Unit,
    onSignOut: () -> Unit,
    incomingFileUri: Uri?,
    onConsumedIncomingUri: () -> Unit,
    incomingSharedLink: String?,
    onConsumedIncomingLink: () -> Unit,
    incomingOpenComicId: Long? = null,
    onConsumedOpenComicId: () -> Unit = {},
    showPrivacyBlackout: Boolean = false,
    onPrivateVaultActiveChanged: (Boolean) -> Unit = {}
) {
    val resolvedStartDestination = remember {
        initialTabRoute.takeIf { route -> topDestinations.any { it.route == route } }
            ?: QuadriBoxRoutes.ROUTE_LIBRARY
    }
    val navController = rememberNavController()
    val context = LocalContext.current
    val coroutineScope = rememberCoroutineScope()
    val backStackEntry by navController.currentBackStackEntryAsState()
    val currentRoute = backStackEntry?.destination?.route
    val isReaderScreen = currentRoute?.startsWith("reader/") == true ||
        currentRoute == QuadriBoxRoutes.ROUTE_ONLINE_READER

    LaunchedEffect(currentRoute) {
        if (currentRoute != null && topDestinations.any { it.route == currentRoute }) {
            readerPreferences.setLastActiveTabRoute(currentRoute)
        }
    }

    val backgroundProgress by BackgroundImportService.progress.collectAsStateWithLifecycle()
    val isHiddenFolderUnlocked by remember(libraryViewModel) {
        libraryViewModel.uiState.map { it.isHiddenFolderUnlocked }.distinctUntilChanged()
    }.collectAsStateWithLifecycle(initialValue = false)
    val hiddenComicIds by remember(libraryViewModel) {
        libraryViewModel.uiState.map { state -> state.hiddenComics.map { it.id }.toSet() }.distinctUntilChanged()
    }.collectAsStateWithLifecycle(initialValue = emptySet())
    val readerState by readerViewModel.state.collectAsStateWithLifecycle()

    var pendingDiscoverQuery by remember { mutableStateOf<String?>(null) }
    var selectedCloudComic by remember { mutableStateOf<ComicEntity?>(null) }
    var completedDownloadPrompt by remember { mutableStateOf<DownloadCompletedPrompt?>(null) }
    var openingHiddenComic by remember { mutableStateOf(false) }
    var showDownloadsSheet by remember { mutableStateOf(false) }

    val allDownloadRecords by DownloadHistoryManager.records.collectAsStateWithLifecycle()
    val visibleDownloadRecords = remember(allDownloadRecords, hiddenComicIds) {
        if (hiddenComicIds.isEmpty()) allDownloadRecords
        else allDownloadRecords.filterNot { rec -> rec.comicId != null && rec.comicId in hiddenComicIds }
    }
    val activeDownloadsCount = remember(visibleDownloadRecords) {
        visibleDownloadRecords.count { it.status == DownloadRecordStatus.IN_PROGRESS }
    }
    val failedDownloadsCount = remember(visibleDownloadRecords) {
        visibleDownloadRecords.count { it.status == DownloadRecordStatus.FAILED }
    }
    val isOfflineNow = !isDeviceOnline(context)

    LaunchedEffect(isReaderScreen) {
        if (!isReaderScreen) {
            openingHiddenComic = false
        }
    }

    val existingComicIds by remember(libraryViewModel) {
        libraryViewModel.uiState
            .map { state ->
                if (!state.isLibraryLoaded) null
                else (state.allComics.map { it.id } + state.hiddenComics.map { it.id }).toSet()
            }
            .distinctUntilChanged()
    }.collectAsStateWithLifecycle(initialValue = null)

    // Immediately wipe any in-app banners, Downloads Manager items, or open sheets if their comic was hidden OR deleted
    LaunchedEffect(hiddenComicIds, existingComicIds) {
        if (hiddenComicIds.isNotEmpty()) {
            DownloadHistoryManager.purgeHiddenComics(hiddenComicIds, context = context)
        }
        val promptId = completedDownloadPrompt?.comicId
        if (promptId != null && (promptId in hiddenComicIds || (existingComicIds != null && promptId !in existingComicIds!!))) {
            completedDownloadPrompt = null
        }
        val cloudId = selectedCloudComic?.id
        if (cloudId != null) {
            val deleted = existingComicIds != null && cloudId !in existingComicIds!!
            val newlyHiddenOutsideVault = cloudId in hiddenComicIds && !isHiddenFolderUnlocked && !openingHiddenComic
            if (deleted || newlyHiddenOutsideVault) {
                selectedCloudComic = null
            }
        }
    }

    val retryDownloadRecord: (DownloadRecord) -> Unit = { rec ->
        if (!isDeviceOnline(context)) {
            Toast.makeText(
                context,
                "Sem internet no momento. Conecte-se para repetir \"${rec.title}\".",
                Toast.LENGTH_SHORT
            ).show()
        } else {
            when (rec.retryKind) {
                DownloadRetryKind.CLOUD_COMIC -> {
                    val cid = rec.comicId
                    if (cid != null) {
                        BackgroundImportService.enqueue(
                            context,
                            BackgroundImportTask.DownloadOrUnpackCloudComic(
                                comicId = cid,
                                comicTitle = rec.title,
                                openWhenReady = false,
                                isPrivate = false
                            )
                        )
                    }
                }
                DownloadRetryKind.VISITED_SITE -> {
                    val url = rec.retryUrl
                    if (!url.isNullOrBlank()) {
                        BackgroundImportService.enqueue(
                            context,
                            BackgroundImportTask.DownloadVisitedSiteUrl(
                                WebSiteDownloadRequest(
                                    url = url,
                                    siteName = rec.retrySiteName ?: rec.sourceLabel.removePrefix("Site: "),
                                    suggestedFileName = rec.retrySuggestedFileName ?: rec.title
                                )
                            )
                        )
                    }
                }
                DownloadRetryKind.DIRECT_URL, DownloadRetryKind.ONLINE_COMIC -> {
                    val url = rec.retryUrl
                    if (!url.isNullOrBlank()) {
                        discoverViewModel.retryDirectArchiveDownload(
                            recordId = rec.id,
                            url = url,
                            title = rec.title,
                            seriesHint = rec.retrySeriesHint
                        )
                    }
                }
                DownloadRetryKind.MANGADEX_CHAPTER -> {
                    val chapterId = rec.retryChapterId
                    if (!chapterId.isNullOrBlank()) {
                        discoverViewModel.retryMangaDexChapterDownload(
                            recordId = rec.id,
                            chapterId = chapterId,
                            title = rec.title,
                            seriesTitle = rec.retrySeriesHint ?: rec.title
                        )
                    }
                }
                DownloadRetryKind.NONE -> Unit
            }
        }
    }

    val isReadingHiddenComic = isReaderScreen && (
        openingHiddenComic ||
            ((readerState as? ReaderLoadState.Ready)?.isPrivateHiddenComic == true)
        )
    val isPrivateVaultActive = isHiddenFolderUnlocked ||
        selectedCloudComic?.isHidden == true ||
        isReadingHiddenComic

    LaunchedEffect(isPrivateVaultActive) {
        onPrivateVaultActiveChanged(isPrivateVaultActive)
    }

    // Real-time, silent Firebase Firestore bidirectional sync (runs strictly off Main Thread after instant offline startup)
    LaunchedEffect(currentUser.uid) {
        if (!isDeviceOnline(context)) {
            libraryViewModel.setCloudSyncStatus("Modo offline • HQs baixados abrem normalmente")
        }
        // Let Frame 1 render instantaneously from the compact binary offline snapshot + Room before waking Firestore
        delay(1_800L)
        val firestoreSyncRepository = kotlinx.coroutines.withContext(Dispatchers.IO) {
            runCatching { firestoreSyncRepositoryProvider() }.getOrNull()
        }
        if (firestoreSyncRepository == null) {
            libraryViewModel.setCloudSyncStatus("Modo offline • sincronização indisponível")
            return@LaunchedEffect
        }
        launch(Dispatchers.IO) {
            runCatching { firestoreSyncRepository.upsertUserProfile(currentUser) }
        }
        launch(Dispatchers.IO) {
            if (isDeviceOnline(context)) {
                runCatching { comicRepository.ensureFreshDriveToken(currentUser.email, forceRefresh = false) }
            }
        }
        launch(Dispatchers.IO) {
            try {
                firestoreSyncRepository.observeUserHiddenPasswordHash(currentUser.uid)
                    .catch { error ->
                        if (error is CancellationException) throw error
                    }
                    .collect { remoteHash ->
                        if (!remoteHash.isNullOrBlank()) {
                            readerPreferences.applySyncedHiddenFolderPasswordHash(remoteHash)
                        } else {
                            val localHash = readerPreferences.getHiddenFolderPasswordHash()
                            if (!localHash.isNullOrBlank()) {
                                runCatching { firestoreSyncRepository.syncHiddenPasswordHash(localHash) }
                            }
                        }
                    }
            } catch (e: CancellationException) {
                throw e
            } catch (_: Throwable) {
            }
        }
        var didInitialMissingUpload = false
        var didAuthoritativePrune = false
        val initialUploadDone = java.util.concurrent.atomic.AtomicBoolean(false)
        var lastDataFingerprint: String? = null
        launch(Dispatchers.IO) {
            try {
                firestoreSyncRepository.observeUserComicsSnapshots(currentUser.uid)
                    .debounce(3_000L)
                    .catch { error ->
                        if (error is CancellationException) throw error
                        val message = if (!isDeviceOnline(context)) {
                            "Modo offline • seus downloads abrem normalmente"
                        } else {
                            when (error) {
                                is FirebaseFirestoreException -> "Sincronização pausada (${error.code.name})"
                                else -> "Sincronização temporariamente indisponível"
                            }
                        }
                        libraryViewModel.setCloudSyncStatus(message)
                    }
                    .collect { snapshot ->
                        // Ignore our own local pending write echoes (e.g. 15 batch uploads after cataloging 5,877 HQs)
                        // and pause heavy cloud merges while BackgroundImportService is actively writing to Room.
                        if (didInitialMissingUpload && (snapshot.hasPendingWrites || BackgroundImportService.progress.value != null)) {
                            return@collect
                        }

                        val cloudComics = snapshot.comics
                        val dataFingerprint = buildString {
                            append(cloudComics.size).append('|')
                            var acc = 17L
                            for (c in cloudComics) {
                                acc = acc * 31L + c.id.hashCode()
                                acc = acc * 31L + (c.hidden?.hashCode() ?: 0)
                                acc = acc * 31L + c.currentPage
                                acc = acc * 31L + c.lastReadAtMs
                                acc = acc * 31L + c.folderPath.hashCode()
                                acc = acc * 31L + c.title.hashCode()
                            }
                            append(acc)
                        }
                        val canPruneDeleted = !snapshot.isFromCache &&
                            !snapshot.hasPendingWrites &&
                            initialUploadDone.get() &&
                            BackgroundImportService.progress.value == null

                        if (dataFingerprint == lastDataFingerprint &&
                            didInitialMissingUpload &&
                            (!canPruneDeleted || didAuthoritativePrune)
                        ) {
                            return@collect
                        }
                        lastDataFingerprint = dataFingerprint
                        if (canPruneDeleted) {
                            didAuthoritativePrune = true
                        }

                        // Reconcile additions, updates, and (on authoritative server snapshots after initial upload) removals
                        runCatching {
                            comicRepository.mergeCloudComicsIntoLocal(
                                cloudComics = cloudComics,
                                pruneDeletedCloudItems = canPruneDeleted
                            )
                        }
                        libraryViewModel.setCloudSyncStatus(
                            "Firebase sincronizado • ${cloudComics.size} HQ(s) na conta"
                        )

                        // Once per session, silently upload ONLY local comics genuinely missing from Firebase
                        if (!didInitialMissingUpload) {
                            didInitialMissingUpload = true
                            val existingCloudIds = cloudComics.map { it.id }.toSet()
                            launch(Dispatchers.IO) {
                                runCatching {
                                    comicRepository.scanAndSyncExistingComicsToCloud(
                                        forceFullUpload = false,
                                        knownCloudDocIds = existingCloudIds
                                    )
                                }
                                initialUploadDone.set(true)
                                // If the first snapshot was already server-authoritative, reconcile any remote deletions now
                                if (!snapshot.isFromCache && !snapshot.hasPendingWrites && BackgroundImportService.progress.value == null) {
                                    runCatching {
                                        comicRepository.mergeCloudComicsIntoLocal(
                                            cloudComics = cloudComics,
                                            pruneDeletedCloudItems = true
                                        )
                                    }
                                }
                            }
                        }
                    }
            } catch (e: CancellationException) {
                throw e
            } catch (_: Throwable) {
                libraryViewModel.setCloudSyncStatus("Modo offline • sincroniza ao reconectar")
            }
        }
    }

    // GitHub Release Update Checker state + silent 5-second foreground polling
    val lifecycleOwner = LocalLifecycleOwner.current
    val effectiveGithubRepo = remember(savedGithubRepo) {
        AppUpdateChecker.resolveEffectiveRepo(savedGithubRepo)
    }
    var showUpdateSheet by remember { mutableStateOf(false) }
    var isCheckingUpdate by remember { mutableStateOf(false) }
    var updateInfo by remember { mutableStateOf<AppUpdateInfo?>(null) }
    var updateError by remember { mutableStateOf<String?>(null) }
    var dismissedPromptVersionCode by rememberSaveable { mutableIntStateOf(0) }

    val runUpdateCheck: (String) -> Unit = { repo ->
        coroutineScope.launch {
            isCheckingUpdate = true
            updateError = null
            val res = AppUpdateChecker.checkForUpdate(context, repo)
            isCheckingUpdate = false
            res.onSuccess { info ->
                updateInfo = info
                updateError = null
            }.onFailure { err ->
                updateError = err.message ?: "Não foi possível verificar atualizações no GitHub."
            }
        }
    }

    // Light silent check (4s after launch, then once every 3 minutes — never interrupts active reading)
    LaunchedEffect(effectiveGithubRepo, lifecycleOwner) {
        if (effectiveGithubRepo.isBlank()) return@LaunchedEffect
        lifecycleOwner.lifecycle.repeatOnLifecycle(Lifecycle.State.STARTED) {
            delay(4_000L)
            while (true) {
                val activeRoute = navController.currentBackStackEntry?.destination?.route
                val currentlyReading = activeRoute?.startsWith("reader/") == true ||
                    activeRoute == QuadriBoxRoutes.ROUTE_ONLINE_READER
                if (!currentlyReading) {
                    val fresh = AppUpdateChecker.checkVersionLightweight(context, effectiveGithubRepo)
                    if (fresh != null) {
                        updateInfo = fresh
                    }
                }
                delay(180_000L)
            }
        }
    }

    // Android 13+ (API 33+) runtime notification permission launcher for top-bar background progress
    val notificationPermissionLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestPermission()
    ) { granted ->
        if (granted) {
            DownloadNotificationHelper.ensureChannel(context)
        }
    }

    LaunchedEffect(Unit) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
            !DownloadNotificationHelper.hasNotificationPermission(context)
        ) {
            notificationPermissionLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
        }
    }

    // Auto-lock and return cleanly to the Home screen (Estante) when leaving the app strictly while
    // inside the Hidden Folder or reading a hidden comic. All other screens remain untouched.
    val latestIsPrivateVaultActive by rememberUpdatedState(isPrivateVaultActive)
    val latestIsReaderScreen by rememberUpdatedState(isReaderScreen)
    val latestCurrentRoute by rememberUpdatedState(currentRoute)
    DisposableEffect(lifecycleOwner) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_STOP && latestIsPrivateVaultActive) {
                libraryViewModel.lockHiddenFolder()
                if (selectedCloudComic?.isHidden == true) {
                    selectedCloudComic = null
                }
                if (latestIsReaderScreen) {
                    readerViewModel.clearActiveComicForPrivacy()
                }
                openingHiddenComic = false
                if (latestCurrentRoute != QuadriBoxRoutes.ROUTE_LIBRARY) {
                    val popped = navController.popBackStack(
                        route = QuadriBoxRoutes.ROUTE_LIBRARY,
                        inclusive = false
                    )
                    if (!popped) {
                        navController.navigate(QuadriBoxRoutes.ROUTE_LIBRARY) {
                            popUpTo(navController.graph.findStartDestination().id) {
                                inclusive = true
                            }
                            launchSingleTop = true
                        }
                    }
                }
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose {
            lifecycleOwner.lifecycle.removeObserver(observer)
        }
    }

    // Listen to background completions: NEVER auto-open the reader; NEVER leak private/hidden comic downloads
    LaunchedEffect(Unit) {
        BackgroundImportService.outcomes.collect { outcome ->
            if (outcome.isPrivate) return@collect
            val readyId = outcome.readyComicId
            if (readyId != null && !outcome.isError) {
                val comic = runCatching { comicRepository.getComic(readyId) }.getOrNull()
                if (comic?.isHidden == true) return@collect
                val title = outcome.readyComicTitle?.takeIf { it.isNotBlank() } ?: "HQ pronta para ler"
                completedDownloadPrompt = DownloadCompletedPrompt(
                    comicId = readyId,
                    title = title,
                    completedCount = (completedDownloadPrompt?.completedCount ?: 0) + 1
                )
            } else {
                Toast.makeText(
                    context,
                    outcome.message,
                    if (outcome.isError) Toast.LENGTH_LONG else Toast.LENGTH_SHORT
                ).show()
            }
        }
    }

    // Only open a downloaded comic automatically if the user explicitly tapped "Abrir" in Android notification
    // AND the comic is NOT hidden behind the password-protected vault.
    LaunchedEffect(incomingOpenComicId) {
        val targetId = incomingOpenComicId ?: return@LaunchedEffect
        if (targetId > 0L) {
            val comic = runCatching { comicRepository.getComic(targetId) }.getOrNull()
            if (comic != null && !comic.isHidden) {
                completedDownloadPrompt = null
                navController.navigate(QuadriBoxRoutes.readerRoute(targetId))
            }
        }
        onConsumedOpenComicId()
    }

    val openInstalledGoogleDriveApp: () -> Unit = {
        val driveIntent = context.packageManager.getLaunchIntentForPackage("com.google.android.apps.docs")
        if (driveIntent != null) {
            driveIntent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            runCatching {
                context.startActivity(driveIntent)
                Toast.makeText(
                    context,
                    "No Drive, copie o link da pasta (libere para 'Qualquer pessoa com o link') e cole aqui no QuadriBox!",
                    Toast.LENGTH_LONG
                ).show()
            }.onFailure {
                Toast.makeText(context, "Não foi possível abrir o app do Google Drive.", Toast.LENGTH_SHORT).show()
            }
        } else {
            runCatching {
                context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse("https://drive.google.com")))
            }.onFailure {
                Toast.makeText(context, "Instale ou abra o Google Drive para copiar o link da sua pasta.", Toast.LENGTH_LONG).show()
            }
        }
    }

    val driveAuthConsentLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.StartIntentSenderForResult()
    ) { activityResult ->
        val activity = context.findHostActivity()
        if (activity == null) {
            driveViewModel.onDriveAuthorizationError("Não foi possível concluir a autorização do Drive.")
            return@rememberLauncherForActivityResult
        }
        if (activityResult.resultCode == Activity.RESULT_OK) {
            GoogleDriveAuthManager.handleAuthorizationResult(
                activity = activity,
                data = activityResult.data,
                onAccessToken = { token -> driveViewModel.onDriveAccessTokenGranted(token) },
                onError = { msg -> driveViewModel.onDriveAuthorizationError(msg) }
            )
        } else {
            driveViewModel.onDriveAuthorizationError("Permissão do Google Drive cancelada.")
        }
    }

    val connectGoogleDriveInApp: () -> Unit = {
        val activity = context.findHostActivity()
        if (activity == null) {
            driveViewModel.onDriveAuthorizationError("Tela indisponível para solicitar permissão do Google Drive.")
        } else {
            driveViewModel.setAuthorizingDrive(true)
            GoogleDriveAuthManager.requestDriveAuthorization(
                activity = activity,
                onAccessToken = { token -> driveViewModel.onDriveAccessTokenGranted(token) },
                onNeedsUserConsent = { intentSender ->
                    runCatching {
                        driveAuthConsentLauncher.launch(IntentSenderRequest.Builder(intentSender).build())
                    }.onFailure { err ->
                        driveViewModel.onDriveAuthorizationError(
                            err.localizedMessage ?: "Erro ao abrir tela de permissão do Google Drive."
                        )
                    }
                },
                onError = { msg -> driveViewModel.onDriveAuthorizationError(msg) }
            )
        }
    }

    // SAF Multi-document picker (runs in BackgroundImportService with automatic ZIP/RAR unpacking!)
    val comicFilesPicker = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenMultipleDocuments()
    ) { uris ->
        if (uris.isNotEmpty()) {
            driveViewModel.importFromSystemPickerInBackground(uris)
        }
    }

    // SAF Folder Tree picker for recursive folder + subfolders + ZIP/RAR unpack in background
    val folderTreePicker = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocumentTree()
    ) { treeUri ->
        if (treeUri != null) {
            driveViewModel.importFromFolderTreeInBackground(treeUri)
        }
    }

    // SAF Folder Tree picker for persistent Android destination folder (auto-creates series subfolders!)
    val androidDestFolderPicker = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocumentTree()
    ) { treeUri ->
        if (treeUri != null) {
            runCatching {
                context.contentResolver.takePersistableUriPermission(
                    treeUri,
                    Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION
                )
            }
            driveViewModel.onAndroidExportFolderPicked(treeUri)
        }
    }

    val launchComicPicker = {
        comicFilesPicker.launch(
            arrayOf(
                "application/vnd.comicbook+zip",
                "application/vnd.comicbook-rar",
                "application/x-cbz",
                "application/x-cbr",
                "application/pdf",
                "application/x-mobipocket-ebook",
                "application/vnd.amazon.ebook",
                "application/epub+zip",
                "application/zip",
                "application/x-rar-compressed",
                "application/vnd.rar",
                "application/octet-stream",
                "*/*"
            )
        )
    }

    val openOnlineStream: (OnlineStreamRequest, Boolean) -> Unit = { request, autoBgDownload ->
        if (!isDeviceOnline(context)) {
            Toast.makeText(
                context,
                "Você está offline. Conecte-se para ler da nuvem — os HQs baixados offline abrem normalmente.",
                Toast.LENGTH_LONG
            ).show()
        } else {
            openingHiddenComic = request.isPrivateHidden
            readerViewModel.openOnlineStream(request, autoStartBackgroundDownload = autoBgDownload)
            navController.navigate(QuadriBoxRoutes.ROUTE_ONLINE_READER)
        }
    }

    // Unified handler for tapping ANY comic (offline opens directly even without internet; cloud-only requires connection)
    val openComicOrCloud: (ComicEntity) -> Unit = { comic ->
        if (!comic.isCloudOnly) {
            openingHiddenComic = comic.isHidden
            navController.navigate(QuadriBoxRoutes.readerRoute(comic.id))
        } else if (!isDeviceOnline(context)) {
            val offlineMsg = if (comic.isHidden) {
                "Sem internet no momento. Conecte-se para ler ou baixar este item."
            } else {
                "Sem internet no momento. Os HQs baixados offline abrem normalmente; conecte-se para ler ou baixar \"${comic.title}\"."
            }
            Toast.makeText(
                context,
                offlineMsg,
                Toast.LENGTH_LONG
            ).show()
        } else {
            selectedCloudComic = comic
        }
    }

    // Handle external ACTION_VIEW intents for .cbr / .cbz / .pdf / .mobi / .epub / .zip / .rar files
    LaunchedEffect(incomingFileUri) {
        if (incomingFileUri != null) {
            libraryViewModel.importSingleExternalUri(incomingFileUri) { comicId ->
                navController.navigate(QuadriBoxRoutes.readerRoute(comicId))
            }
            onConsumedIncomingUri()
        }
    }

    // Handle shared Google Drive folder / file links sent directly from the installed Google Drive app
    LaunchedEffect(incomingSharedLink) {
        val link = incomingSharedLink?.trim().orEmpty()
        if (link.isNotBlank()) {
            BackgroundImportService.enqueue(
                context,
                BackgroundImportTask.CatalogDriveLinkOrFolder(rawLink = link)
            )
            Toast.makeText(
                context,
                "Link do Google Drive recebido! Catalogando e salvando na sua conta Firebase…",
                Toast.LENGTH_LONG
            ).show()
            onConsumedIncomingLink()
        }
    }

    val navigateTopLevel: (String) -> Unit = { route ->
        navController.navigate(route) {
            popUpTo(navController.graph.findStartDestination().id) {
                saveState = true
            }
            launchSingleTop = true
            restoreState = true
        }
    }

    BoxWithConstraints(modifier = Modifier.fillMaxSize()) {
        val useNavigationRail = maxWidth >= 640.dp

        Scaffold(
            containerColor = MaterialTheme.colorScheme.background,
            contentWindowInsets = WindowInsets(0, 0, 0, 0),
            bottomBar = {
                if (!isReaderScreen && !useNavigationRail) {
                    NavigationBar(
                        containerColor = MaterialTheme.colorScheme.surface,
                        windowInsets = WindowInsets.navigationBars
                    ) {
                        topDestinations.forEach { dest ->
                            val selected = currentRoute == dest.route
                            NavigationBarItem(
                                selected = selected,
                                onClick = { navigateTopLevel(dest.route) },
                                icon = {
                                    Icon(
                                        imageVector = if (selected) dest.selectedIcon else dest.unselectedIcon,
                                        contentDescription = stringResource(dest.labelRes)
                                    )
                                },
                                label = { Text(stringResource(dest.labelRes)) },
                                modifier = Modifier.testTag(dest.testTag)
                            )
                        }
                    }
                }
            }
        ) { innerPadding ->
            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(bottom = if (!isReaderScreen && !useNavigationRail) innerPadding.calculateBottomPadding() else 0.dp)
            ) {
                // Global Top Background Progress Bar (strictly hides private/hidden downloads so zero traces leak)
                if (!isReaderScreen) {
                    GlobalBackgroundImportBar(
                        progress = backgroundProgress?.takeUnless { it.isPrivate },
                        onCancel = { BackgroundImportService.cancelAll(context) }
                    )
                }

                Row(modifier = Modifier.weight(1f)) {
                    if (!isReaderScreen && useNavigationRail) {
                        NavigationRail(
                            containerColor = MaterialTheme.colorScheme.surface,
                            modifier = Modifier.statusBarsPadding()
                        ) {
                            topDestinations.forEach { dest ->
                                val selected = currentRoute == dest.route
                                NavigationRailItem(
                                    selected = selected,
                                    onClick = { navigateTopLevel(dest.route) },
                                    icon = {
                                        Icon(
                                            imageVector = if (selected) dest.selectedIcon else dest.unselectedIcon,
                                            contentDescription = stringResource(dest.labelRes)
                                        )
                                    },
                                    label = { Text(stringResource(dest.labelRes)) },
                                    modifier = Modifier.testTag(dest.testTag)
                                )
                            }
                        }
                    }

                    Box(modifier = Modifier.weight(1f)) {
                        NavHost(
                            navController = navController,
                            startDestination = resolvedStartDestination
                        ) {
                            composable(QuadriBoxRoutes.ROUTE_LIBRARY) {
                                LibraryScreen(
                                    viewModel = libraryViewModel,
                                    darkTheme = darkTheme,
                                    userDisplayName = currentUser.displayName,
                                    userEmail = currentUser.email,
                                    userPhotoUrl = currentUser.photoUrl?.toString(),
                                    androidExportFolderLabel = androidExportFolderLabel,
                                    updateInfo = updateInfo,
                                    onOpenUpdateChecker = { showUpdateSheet = true },
                                    onSyncNow = {
                                        coroutineScope.launch {
                                            libraryViewModel.setSyncingExistingComics(true)
                                            libraryViewModel.setCloudSyncStatus("Lendo e atualizando coleção no Firebase…")
                                            try {
                                                val uploaded = comicRepository.scanAndSyncExistingComicsToCloud(
                                                    forceFullUpload = true
                                                ) { done, total ->
                                                    if (total > 0) {
                                                        libraryViewModel.setCloudSyncStatus("Enviando HQs para o Firebase ($done/$total)…")
                                                    }
                                                }
                                                libraryViewModel.showMessage(
                                                    if (uploaded > 0) {
                                                        "$uploaded HQ(s) lidas e atualizadas no Firebase!"
                                                    } else {
                                                        "Coleção sincronizada na sua conta Google!"
                                                    }
                                                )
                                            } finally {
                                                libraryViewModel.setSyncingExistingComics(false)
                                            }
                                        }
                                    },
                                    onSignOut = onSignOut,
                                    onToggleTheme = onToggleTheme,
                                    onRequestAndroidFolderAccess = { androidDestFolderPicker.launch(null) },
                                    onOpenComic = openComicOrCloud,
                                    onDownloadFolderOffline = { folderName, comics ->
                                        val cloudComics = comics
                                            .filter { it.isCloudOnly }
                                            .sortedWith { a, b ->
                                                val cmp = ComicMetadataParser.extractSortableIssueNumber(a.title, a.volumeNumber)
                                                    .compareTo(ComicMetadataParser.extractSortableIssueNumber(b.title, b.volumeNumber))
                                                if (cmp != 0) cmp else ComicMetadataParser.naturalCompare(a.title, b.title)
                                            }
                                        if (cloudComics.isNotEmpty()) {
                                            val tasks = cloudComics.map { comic ->
                                                BackgroundImportTask.DownloadOrUnpackCloudComic(
                                                    comicId = comic.id,
                                                    comicTitle = comic.title,
                                                    openWhenReady = false,
                                                    isPrivate = comic.isHidden
                                                )
                                            }
                                            BackgroundImportService.enqueueBatch(context, tasks)
                                            libraryViewModel.showMessage(
                                                "Baixando ${cloudComics.size} HQ(s) de \"$folderName\" em 2º plano…"
                                            )
                                        }
                                    },
                                    onPickComicFiles = launchComicPicker,
                                    onGoToDriveTab = { navigateTopLevel(QuadriBoxRoutes.ROUTE_DRIVE) },
                                    onGoToDiscoverTab = { query ->
                                        pendingDiscoverQuery = query
                                        navigateTopLevel(QuadriBoxRoutes.ROUTE_DISCOVER)
                                    },
                                    isOfflineMode = isOfflineNow,
                                    activeDownloadsCount = activeDownloadsCount,
                                    failedDownloadsCount = failedDownloadsCount,
                                    onOpenDownloadsManager = { showDownloadsSheet = true },
                                    showPrivacyBlackout = showPrivacyBlackout
                                )
                            }

                            composable(QuadriBoxRoutes.ROUTE_TRAILS) {
                                TrailsScreen(
                                    viewModel = trailsViewModel,
                                    onOpenUserComic = openComicOrCloud,
                                    onOpenOfflineComic = { comicId ->
                                        navController.navigate(QuadriBoxRoutes.readerRoute(comicId))
                                    },
                                    onOpenOnlineStream = openOnlineStream,
                                    onSearchInDiscover = { query ->
                                        pendingDiscoverQuery = query
                                        navigateTopLevel(QuadriBoxRoutes.ROUTE_DISCOVER)
                                    }
                                )
                            }

                            composable(QuadriBoxRoutes.ROUTE_DRIVE) {
                                DriveHubScreen(
                                    viewModel = driveViewModel,
                                    onConnectGoogleDrive = connectGoogleDriveInApp,
                                    onOpenInstalledDriveApp = openInstalledGoogleDriveApp,
                                    onPickFromDriveDocuments = launchComicPicker,
                                    onPickFolderTree = { folderTreePicker.launch(null) },
                                    onPickAndroidDestinationFolder = { androidDestFolderPicker.launch(null) },
                                    onOpenComicOrCloud = openComicOrCloud
                                )
                            }

                            composable(QuadriBoxRoutes.ROUTE_DISCOVER) {
                                DiscoverScreen(
                                    viewModel = discoverViewModel,
                                    initialSearchQuery = pendingDiscoverQuery,
                                    onConsumeInitialQuery = { pendingDiscoverQuery = null },
                                    onOpenReader = { comicId ->
                                        navController.navigate(QuadriBoxRoutes.readerRoute(comicId))
                                    },
                                    onOpenOnlineStream = openOnlineStream,
                                    activeDownloadsCount = activeDownloadsCount,
                                    failedDownloadsCount = failedDownloadsCount,
                                    onOpenDownloadsManager = { showDownloadsSheet = true }
                                )
                            }

                            composable(
                                route = QuadriBoxRoutes.ROUTE_READER,
                                arguments = listOf(navArgument("comicId") { type = NavType.LongType })
                            ) { entry ->
                                val comicId = entry.arguments?.getLong("comicId") ?: -1L
                                ComicReaderScreen(
                                    comicId = comicId,
                                    isOnlineStreamMode = false,
                                    viewModel = readerViewModel,
                                    onNavigateBack = { navController.popBackStack() },
                                    onOpenAnotherComic = { nextComicId ->
                                        navController.navigate(QuadriBoxRoutes.readerRoute(nextComicId)) {
                                            popUpTo(QuadriBoxRoutes.ROUTE_READER) { inclusive = true }
                                        }
                                    },
                                    onOpenNextFolderComic = { nextComic ->
                                        if (!nextComic.isCloudOnly) {
                                            openingHiddenComic = nextComic.isHidden
                                            navController.navigate(QuadriBoxRoutes.readerRoute(nextComic.id)) {
                                                popUpTo(QuadriBoxRoutes.ROUTE_READER) { inclusive = true }
                                            }
                                        } else if (!isDeviceOnline(context)) {
                                            Toast.makeText(
                                                context,
                                                "Sem internet no momento. Conecte-se para ler ou baixar o próximo volume.",
                                                Toast.LENGTH_LONG
                                            ).show()
                                        } else {
                                            val url = nextComic.remoteUrl?.takeIf { it.isNotBlank() }
                                                ?: nextComic.driveFileId?.let { id ->
                                                    if (nextComic.isDriveAuthRequired) {
                                                        "https://www.googleapis.com/drive/v3/files/$id?alt=media&supportsAllDrives=true"
                                                    } else {
                                                        "https://drive.usercontent.google.com/download?id=$id&export=download&confirm=t"
                                                    }
                                                }.orEmpty()
                                            if (url.isNotBlank()) {
                                                openingHiddenComic = nextComic.isHidden
                                                readerViewModel.openOnlineStream(
                                                    OnlineStreamRequest(
                                                        title = nextComic.title,
                                                        archiveUrl = url,
                                                        format = nextComic.format,
                                                        useDriveAuth = nextComic.isDriveAuthRequired,
                                                        driveAccountEmail = nextComic.driveAccountEmail,
                                                        seriesTitle = nextComic.seriesName.ifBlank { null },
                                                        comicId = nextComic.id,
                                                        isPrivateHidden = nextComic.isHidden
                                                    ),
                                                    autoStartBackgroundDownload = false
                                                )
                                                navController.navigate(QuadriBoxRoutes.ROUTE_ONLINE_READER) {
                                                    popUpTo(QuadriBoxRoutes.ROUTE_READER) { inclusive = true }
                                                }
                                            } else {
                                                navController.popBackStack()
                                                openComicOrCloud(nextComic)
                                            }
                                        }
                                    },
                                    onDownloadNextFolderComic = { nextComic ->
                                        BackgroundImportService.enqueue(
                                            context,
                                            BackgroundImportTask.DownloadOrUnpackCloudComic(
                                                comicId = nextComic.id,
                                                comicTitle = nextComic.title,
                                                openWhenReady = false,
                                                isPrivate = nextComic.isHidden
                                            )
                                        )
                                        if (!nextComic.isHidden) {
                                            Toast.makeText(
                                                context,
                                                "Baixando \"${nextComic.title}\" em 2º plano…",
                                                Toast.LENGTH_SHORT
                                            ).show()
                                        }
                                    },
                                    onSearchNextInDiscover = { query ->
                                        pendingDiscoverQuery = query
                                        navController.popBackStack()
                                        navigateTopLevel(QuadriBoxRoutes.ROUTE_DISCOVER)
                                    },
                                    onOpenOnlineStreamStep = { request, autoBg ->
                                        readerViewModel.openOnlineStream(request, autoStartBackgroundDownload = autoBg)
                                        navController.navigate(QuadriBoxRoutes.ROUTE_ONLINE_READER) {
                                            popUpTo(QuadriBoxRoutes.ROUTE_READER) { inclusive = true }
                                        }
                                    }
                                )
                            }

                            composable(QuadriBoxRoutes.ROUTE_ONLINE_READER) {
                                ComicReaderScreen(
                                    comicId = -1L,
                                    isOnlineStreamMode = true,
                                    viewModel = readerViewModel,
                                    onNavigateBack = { navController.popBackStack() },
                                    onOpenAnotherComic = { nextComicId ->
                                        navController.navigate(QuadriBoxRoutes.readerRoute(nextComicId)) {
                                            popUpTo(QuadriBoxRoutes.ROUTE_ONLINE_READER) { inclusive = true }
                                        }
                                    },
                                    onOpenNextFolderComic = { nextComic ->
                                        if (!nextComic.isCloudOnly) {
                                            openingHiddenComic = nextComic.isHidden
                                            navController.navigate(QuadriBoxRoutes.readerRoute(nextComic.id)) {
                                                popUpTo(QuadriBoxRoutes.ROUTE_ONLINE_READER) { inclusive = true }
                                            }
                                        } else if (!isDeviceOnline(context)) {
                                            Toast.makeText(
                                                context,
                                                "Sem internet no momento. Conecte-se para ler ou baixar o próximo volume.",
                                                Toast.LENGTH_LONG
                                            ).show()
                                        } else {
                                            val url = nextComic.remoteUrl?.takeIf { it.isNotBlank() }
                                                ?: nextComic.driveFileId?.let { id ->
                                                    if (nextComic.isDriveAuthRequired) {
                                                        "https://www.googleapis.com/drive/v3/files/$id?alt=media&supportsAllDrives=true"
                                                    } else {
                                                        "https://drive.usercontent.google.com/download?id=$id&export=download&confirm=t"
                                                    }
                                                }.orEmpty()
                                            if (url.isNotBlank()) {
                                                openingHiddenComic = nextComic.isHidden
                                                readerViewModel.openOnlineStream(
                                                    OnlineStreamRequest(
                                                        title = nextComic.title,
                                                        archiveUrl = url,
                                                        format = nextComic.format,
                                                        useDriveAuth = nextComic.isDriveAuthRequired,
                                                        driveAccountEmail = nextComic.driveAccountEmail,
                                                        seriesTitle = nextComic.seriesName.ifBlank { null },
                                                        comicId = nextComic.id,
                                                        isPrivateHidden = nextComic.isHidden
                                                    ),
                                                    autoStartBackgroundDownload = false
                                                )
                                            }
                                        }
                                    },
                                    onDownloadNextFolderComic = { nextComic ->
                                        BackgroundImportService.enqueue(
                                            context,
                                            BackgroundImportTask.DownloadOrUnpackCloudComic(
                                                comicId = nextComic.id,
                                                comicTitle = nextComic.title,
                                                openWhenReady = false,
                                                isPrivate = nextComic.isHidden
                                            )
                                        )
                                        if (!nextComic.isHidden) {
                                            Toast.makeText(
                                                context,
                                                "Baixando \"${nextComic.title}\" em 2º plano…",
                                                Toast.LENGTH_SHORT
                                            ).show()
                                        }
                                    },
                                    onSearchNextInDiscover = { query ->
                                        pendingDiscoverQuery = query
                                        navController.popBackStack()
                                        navigateTopLevel(QuadriBoxRoutes.ROUTE_DISCOVER)
                                    }
                                )
                            }
                        }
                    }
                }
            }
        }

        // Top Download Complete Banner with explicit "Abrir" and "Não" choices (never interrupts reading)
        GlobalDownloadCompletedBar(
            prompt = completedDownloadPrompt,
            onOpen = { targetComicId ->
                completedDownloadPrompt = null
                navController.navigate(QuadriBoxRoutes.readerRoute(targetComicId)) {
                    when {
                        currentRoute?.startsWith("reader/") == true ->
                            popUpTo(QuadriBoxRoutes.ROUTE_READER) { inclusive = true }
                        currentRoute == QuadriBoxRoutes.ROUTE_ONLINE_READER ->
                            popUpTo(QuadriBoxRoutes.ROUTE_ONLINE_READER) { inclusive = true }
                    }
                }
            },
            onDismiss = { completedDownloadPrompt = null },
            modifier = Modifier.align(Alignment.TopCenter)
        )
    }

    // Automatic Update Alert Dialog whenever silent 5s poll detects a newer GitHub version (never interrupts reader)
    val latestUpdate = updateInfo
    if (latestUpdate != null &&
        latestUpdate.hasUpdate &&
        latestUpdate.remoteVersionCode > dismissedPromptVersionCode &&
        !isReaderScreen &&
        !showUpdateSheet
    ) {
        UpdateAvailableAlertDialog(
            updateInfo = latestUpdate,
            onUpdateNow = { targetUrl ->
                dismissedPromptVersionCode = latestUpdate.remoteVersionCode
                if (NetworkModule.isSafeHttpsUrl(targetUrl)) {
                    val intent = Intent(Intent.ACTION_VIEW, Uri.parse(targetUrl)).apply {
                        addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                    }
                    runCatching { context.startActivity(intent) }.onFailure {
                        Toast.makeText(context, "Não foi possível abrir o download no navegador.", Toast.LENGTH_SHORT).show()
                    }
                } else {
                    Toast.makeText(context, "Link de atualização inválido.", Toast.LENGTH_SHORT).show()
                }
            },
            onDismissLater = {
                dismissedPromptVersionCode = latestUpdate.remoteVersionCode
            }
        )
    }

    // GitHub Release Update Checker Sheet (Play-Policy compliant — opens GitHub Release in browser)
    if (showUpdateSheet) {
        UpdateCheckerSheet(
            currentRepo = effectiveGithubRepo,
            isChecking = isCheckingUpdate,
            updateInfo = updateInfo,
            errorMessage = updateError,
            onSaveAndCheckRepo = { rawRepo ->
                val sanitized = AppUpdateChecker.sanitizeRepoSlug(rawRepo)
                if (sanitized.isNotBlank()) {
                    coroutineScope.launch {
                        readerPreferences.setGithubUpdateRepo(sanitized)
                    }
                    runUpdateCheck(sanitized)
                } else {
                    updateError = "Formato inválido. Use usuario/repositorio (ex: meuusuario/QuadriBox)."
                }
            },
            onOpenReleaseInBrowser = { releaseUrl ->
                if (NetworkModule.isSafeHttpsUrl(releaseUrl)) {
                    val intent = Intent(Intent.ACTION_VIEW, Uri.parse(releaseUrl)).apply {
                        addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                    }
                    runCatching { context.startActivity(intent) }.onFailure {
                        Toast.makeText(context, "Não foi possível abrir o GitHub no navegador.", Toast.LENGTH_SHORT).show()
                    }
                } else {
                    Toast.makeText(context, "Link do GitHub inválido.", Toast.LENGTH_SHORT).show()
                }
            },
            onDismiss = { showUpdateSheet = false }
        )
    }

    // On-Demand Cloud Comic Action Sheet (Stream CBZ online OR Download/Unpack in background!)
    selectedCloudComic?.let { cloudComic ->
        CloudComicActionSheet(
            comic = cloudComic,
            showPrivacyBlackout = showPrivacyBlackout,
            onReadOnlineNow = {
                val url = cloudComic.remoteUrl?.takeIf { it.isNotBlank() }
                    ?: cloudComic.driveFileId?.let { id ->
                        if (cloudComic.isDriveAuthRequired) {
                            "https://www.googleapis.com/drive/v3/files/$id?alt=media&supportsAllDrives=true"
                        } else {
                            "https://drive.usercontent.google.com/download?id=$id&export=download&confirm=t"
                        }
                    }.orEmpty()
                selectedCloudComic = null
                if (url.isNotBlank()) {
                    openOnlineStream(
                        OnlineStreamRequest(
                            title = cloudComic.title,
                            archiveUrl = url,
                            format = cloudComic.format,
                            useDriveAuth = cloudComic.isDriveAuthRequired,
                            driveAccountEmail = cloudComic.driveAccountEmail,
                            seriesTitle = cloudComic.seriesName.ifBlank { null },
                            comicId = cloudComic.id,
                            isPrivateHidden = cloudComic.isHidden
                        ),
                        false
                    )
                }
            },
            onDownloadAndOpen = {
                selectedCloudComic = null
                BackgroundImportService.enqueue(
                    context,
                    BackgroundImportTask.DownloadOrUnpackCloudComic(
                        comicId = cloudComic.id,
                        comicTitle = cloudComic.title,
                        openWhenReady = false,
                        isPrivate = cloudComic.isHidden
                    )
                )
                if (!cloudComic.isHidden) {
                    Toast.makeText(
                        context,
                        "Baixando \"${cloudComic.title}\" em 2º plano…",
                        Toast.LENGTH_SHORT
                    ).show()
                }
            },
            onDismiss = { selectedCloudComic = null }
        )
    }

    // Downloads Manager Sheet (In Progress / Completed / Failed with 1-tap Retry — zero hidden vault leaks)
    if (showDownloadsSheet) {
        DownloadsManagerSheet(
            records = visibleDownloadRecords,
            onOpenCompletedComic = { targetComicId ->
                coroutineScope.launch {
                    val comic = runCatching { comicRepository.getComic(targetComicId) }.getOrNull()
                    if (comic != null && !comic.isHidden) {
                        navController.navigate(QuadriBoxRoutes.readerRoute(targetComicId))
                    }
                }
            },
            onRetryRecord = { record -> retryDownloadRecord(record) },
            onRetryAllFailed = { failedList ->
                failedList.forEach { retryDownloadRecord(it) }
            },
            onCancelAllActive = {
                BackgroundImportService.cancelAll(context)
            },
            onRemoveRecord = { id ->
                DownloadHistoryManager.removeById(id)
            },
            onClearStatus = { status ->
                DownloadHistoryManager.clearByStatus(status)
            },
            onDismiss = { showDownloadsSheet = false }
        )
    }
}

private fun isDeviceOnline(context: Context): Boolean = runCatching {
    val cm = context.getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager ?: return true
    val network = cm.activeNetwork ?: return false
    val caps = cm.getNetworkCapabilities(network) ?: return false
    caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)
}.getOrDefault(true)

private tailrec fun Context.findHostActivity(): Activity? = when (this) {
    is Activity -> this
    is ContextWrapper -> baseContext.findHostActivity()
    else -> null
}
