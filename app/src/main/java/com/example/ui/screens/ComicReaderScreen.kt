package com.example.ui.screens

import android.app.Activity
import android.content.pm.ActivityInfo
import android.graphics.Bitmap
import android.os.Build
import android.view.WindowManager
import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.spring
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.focusable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.calculateCentroidSize
import androidx.compose.foundation.gestures.calculatePan
import androidx.compose.foundation.gestures.calculateZoom
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowLeft
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material.icons.filled.AspectRatio
import androidx.compose.material.icons.filled.Bookmark
import androidx.compose.material.icons.filled.BookmarkBorder
import androidx.compose.material.icons.filled.CloudDownload
import androidx.compose.material.icons.filled.Fullscreen
import androidx.compose.material.icons.filled.FullscreenExit
import androidx.compose.material.icons.filled.GridView
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.LockOpen
import androidx.compose.material.icons.filled.Tune
import androidx.compose.material.icons.outlined.AutoStories
import androidx.compose.material.icons.outlined.SwapHoriz
import androidx.compose.material.icons.outlined.ViewDay
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Slider
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.graphics.ColorMatrix
import androidx.compose.ui.graphics.FilterQuality
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.positionChanged
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.platform.LocalViewConfiguration
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.example.MainActivity
import com.example.R
import com.example.data.local.PageFitMode
import com.example.data.local.ReaderOrientation
import com.example.data.local.ReaderTintMode
import com.example.data.local.ReadingMode
import com.example.data.remote.NetworkModule
import com.example.ui.components.EndOfIssueOverlayCard
import com.example.ui.components.PageThumbnailsSheet
import com.example.ui.components.ReaderSettingsSheet
import com.example.ui.viewmodel.OnlineStreamRequest
import com.example.ui.viewmodel.ReaderLoadState
import com.example.ui.viewmodel.ReaderViewModel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.launch
import kotlin.math.abs
import kotlin.math.hypot
import kotlin.math.roundToInt

@Composable
fun ComicReaderScreen(
    comicId: Long,
    isOnlineStreamMode: Boolean = false,
    viewModel: ReaderViewModel,
    onNavigateBack: () -> Unit,
    onOpenAnotherComic: (Long) -> Unit = {},
    onOpenNextFolderComic: (com.example.data.local.ComicEntity) -> Unit = {},
    onDownloadNextFolderComic: (com.example.data.local.ComicEntity) -> Unit = {},
    onSearchNextInDiscover: (String) -> Unit = {},
    onOpenOnlineStreamStep: (OnlineStreamRequest, Boolean) -> Unit = { _, _ -> }
) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    val settings by viewModel.readerSettings.collectAsStateWithLifecycle()
    val context = LocalContext.current
    val view = LocalView.current
    val activity = context as? Activity
    val lifecycleOwner = LocalLifecycleOwner.current
    val readerFocusRequester = remember { FocusRequester() }

    var hudVisible by remember { mutableStateOf(true) }
    var isFullscreenMode by rememberSaveable(comicId, isOnlineStreamMode) { mutableStateOf(false) }
    var isTouchLocked by rememberSaveable(comicId, isOnlineStreamMode) { mutableStateOf(false) }
    var showUnlockOverlay by remember { mutableStateOf(false) }
    var showSettingsSheet by remember { mutableStateOf(false) }
    var showPagesGridSheet by remember { mutableStateOf(false) }
    val activeReadyIdentity = (state as? ReaderLoadState.Ready)?.let { "${it.comic?.id ?: -1L}|${it.title}" }
    var dismissedEndCard by remember(comicId, isOnlineStreamMode, activeReadyIdentity) { mutableStateOf(false) }

    val immersiveActive = isFullscreenMode || isTouchLocked

    BackHandler {
        if (isTouchLocked) {
            showUnlockOverlay = true
        } else {
            viewModel.flushCurrentProgress()
            onNavigateBack()
        }
    }

    // Guarantee last-page persistence whenever the app is paused, backgrounded, or closed
    DisposableEffect(lifecycleOwner) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_PAUSE || event == Lifecycle.Event.ON_STOP) {
                viewModel.flushCurrentProgress()
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose {
            lifecycleOwner.lifecycle.removeObserver(observer)
            viewModel.flushCurrentProgress()
        }
    }

    LaunchedEffect(comicId, isOnlineStreamMode) {
        if (!isOnlineStreamMode && comicId > 0L) {
            viewModel.openComic(comicId)
        }
    }

    // Keep screen on while reading if enabled in settings
    DisposableEffect(settings.keepScreenOn, activity) {
        val window = activity?.window
        if (settings.keepScreenOn) {
            window?.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        }
        onDispose {
            window?.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        }
    }

    // Apply orientation lock while reading and restore on exit
    DisposableEffect(settings.orientationLock, activity) {
        activity?.requestedOrientation = when (settings.orientationLock) {
            ReaderOrientation.AUTO -> ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED
            ReaderOrientation.PORTRAIT -> ActivityInfo.SCREEN_ORIENTATION_SENSOR_PORTRAIT
            ReaderOrientation.LANDSCAPE -> ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE
        }
        onDispose {
            activity?.requestedOrientation = ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED
        }
    }

    // Apply real screen brightness override while reading and restore system brightness on exit
    DisposableEffect(settings.readerBrightness, activity) {
        val window = activity?.window
        if (window != null) {
            val lp = window.attributes
            lp.screenBrightness = if (settings.readerBrightness >= 0f) {
                settings.readerBrightness.coerceIn(0.05f, 1f)
            } else {
                WindowManager.LayoutParams.BRIGHTNESS_OVERRIDE_NONE
            }
            window.attributes = lp
        }
        onDispose {
            if (window != null) {
                val lp = window.attributes
                lp.screenBrightness = WindowManager.LayoutParams.BRIGHTNESS_OVERRIDE_NONE
                window.attributes = lp
            }
        }
    }

    // Immersive fullscreen system-bar + display-cutout (notch) edge-to-edge controller
    DisposableEffect(immersiveActive, activity, view) {
        val window = activity?.window
        val originalCutoutMode = if (window != null && Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            window.attributes.layoutInDisplayCutoutMode
        } else 0
        if (window != null) {
            val controller = WindowCompat.getInsetsController(window, view)
            controller.systemBarsBehavior = WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
            if (immersiveActive) {
                controller.hide(WindowInsetsCompat.Type.systemBars())
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                    val lp = window.attributes
                    lp.layoutInDisplayCutoutMode = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                        WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_ALWAYS
                    } else {
                        WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES
                    }
                    window.attributes = lp
                }
            } else {
                controller.show(WindowInsetsCompat.Type.systemBars())
            }
        }
        onDispose {
            val w = activity?.window
            if (w != null) {
                WindowCompat.getInsetsController(w, view).show(WindowInsetsCompat.Type.systemBars())
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                    val lp = w.attributes
                    lp.layoutInDisplayCutoutMode = originalCutoutMode
                    w.attributes = lp
                }
            }
        }
    }

    LaunchedEffect(showUnlockOverlay, isTouchLocked) {
        if (showUnlockOverlay && isTouchLocked) {
            delay(4_000L)
            showUnlockOverlay = false
        }
    }

    val volumeTurnEnabled = isTouchLocked || settings.volumeKeyPageTurn
    val stepPageByVolume: (Boolean) -> Boolean = { isVolumeDown ->
        val ready = state as? ReaderLoadState.Ready
        if (ready == null || ready.totalPages <= 0) {
            false
        } else {
            val delta = if (isVolumeDown) 1 else -1
            val next = (ready.currentPage + delta).coerceIn(0, (ready.totalPages - 1).coerceAtLeast(0))
            viewModel.onPageChanged(next)
            true
        }
    }

    DisposableEffect(volumeTurnEnabled, isOnlineStreamMode, comicId, state) {
        MainActivity.activeVolumeKeyHandler = if (volumeTurnEnabled) stepPageByVolume else null
        onDispose {
            MainActivity.activeVolumeKeyHandler = null
        }
    }

    LaunchedEffect(volumeTurnEnabled) {
        if (volumeTurnEnabled) {
            runCatching { readerFocusRequester.requestFocus() }
        }
    }

    val pageColorFilter = remember(settings.grayscaleMode) {
        if (settings.grayscaleMode) {
            ColorFilter.colorMatrix(ColorMatrix().apply { setToSaturation(0f) })
        } else null
    }

    val effectiveCanvasColor = if (isFullscreenMode) {
        Color.Black
    } else {
        Color(settings.readerBackgroundTheme.colorHex)
    }

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(effectiveCanvasColor)
            .focusRequester(readerFocusRequester)
            .focusable()
            .onPreviewKeyEvent { keyEvent ->
                if (!volumeTurnEnabled || keyEvent.type != KeyEventType.KeyDown) {
                    false
                } else {
                    when (keyEvent.key) {
                        Key.VolumeDown -> stepPageByVolume(true)
                        Key.VolumeUp -> stepPageByVolume(false)
                        else -> false
                    }
                }
            }
    ) {
        when (val current = state) {
            is ReaderLoadState.Loading -> {
                Column(
                    modifier = Modifier.align(Alignment.Center),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(16.dp)
                ) {
                    CircularProgressIndicator(color = MaterialTheme.colorScheme.primary)
                    Text(
                        text = if (isOnlineStreamMode) {
                            "Carregando leitura online (sem baixar tudo)…"
                        } else {
                            "Preparando páginas do quadrinho…"
                        },
                        style = MaterialTheme.typography.bodyMedium,
                        color = Color(0xFFD0D5E2)
                    )
                }
            }

            is ReaderLoadState.Error -> {
                Column(
                    modifier = Modifier
                        .align(Alignment.Center)
                        .padding(32.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(16.dp)
                ) {
                    Text(
                        text = "Não foi possível abrir",
                        style = MaterialTheme.typography.headlineSmall,
                        color = Color.White
                    )
                    Text(
                        text = current.message,
                        style = MaterialTheme.typography.bodyMedium,
                        color = Color(0xFFB3BACB)
                    )
                    Button(
                        onClick = onNavigateBack,
                        modifier = Modifier.testTag("reader_error_back_button")
                    ) {
                        Text("Voltar")
                    }
                }
            }

            is ReaderLoadState.Ready -> {
                val totalPages = current.totalPages
                val scope = rememberCoroutineScope()

                LaunchedEffect(current.currentPage) {
                    if (current.currentPage < totalPages - 1) {
                        dismissedEndCard = false
                    }
                }

                val comicSessionKey = current.comic?.id ?: current.title
                val pagePaddingDp = if (isFullscreenMode) 0 else settings.pagePaddingDp
                val singlePageTargetWidth = if (!current.isOnlineStream) {
                    ReaderViewModel.OFFLINE_PAGE_TARGET_WIDTH_PX
                } else if (isFullscreenMode) {
                    2048
                } else {
                    1600
                }
                val webtoonTargetWidth = if (!current.isOnlineStream) {
                    ReaderViewModel.OFFLINE_PAGE_TARGET_WIDTH_PX
                } else if (isFullscreenMode) {
                    1600
                } else {
                    1320
                }
                val toggleHudSafe = {
                    if (isTouchLocked) {
                        showUnlockOverlay = !showUnlockOverlay
                    } else {
                        hudVisible = !hudVisible
                    }
                }
                val activateFullscreen = {
                    isFullscreenMode = true
                    hudVisible = false
                }
                val exitFullscreen = {
                    isFullscreenMode = false
                    hudVisible = true
                }
                val activateTouchLock = {
                    isTouchLocked = true
                    isFullscreenMode = true
                    hudVisible = false
                    showUnlockOverlay = false
                }
                val exitTouchLock = {
                    isTouchLocked = false
                    isFullscreenMode = false
                    showUnlockOverlay = false
                    hudVisible = true
                }

                key(comicSessionKey, current.readingMode) {
                    when (current.readingMode) {
                        ReadingMode.WEBTOON -> {
                            WebtoonReaderCanvas(
                                totalPages = totalPages,
                                currentPage = current.currentPage,
                                isOnlineStream = current.isOnlineStream,
                                userScrollEnabled = !isTouchLocked,
                                pagePaddingDp = pagePaddingDp,
                                animatePageTurn = settings.animatePageTurn,
                                colorFilter = pageColorFilter,
                                getCachedBitmap = { idx -> viewModel.getCachedPageBitmap(idx, webtoonTargetWidth) },
                                loadBitmap = { idx -> viewModel.loadPageBitmap(idx, webtoonTargetWidth) },
                                onPageVisible = viewModel::onPageChanged,
                                onToggleHud = toggleHudSafe
                            )

                            ReaderHudLayer(
                                hudVisible = hudVisible && !isTouchLocked,
                                isFullscreenMode = isFullscreenMode,
                                isTouchLocked = isTouchLocked,
                                pageFitMode = settings.pageFitMode,
                                ready = current,
                                totalPages = totalPages,
                                showMiniProgress = settings.showMiniProgressBar,
                                onBack = {
                                    viewModel.flushCurrentProgress()
                                    onNavigateBack()
                                },
                                onToggleBookmark = viewModel::toggleBookmarkCurrentPage,
                                onSaveOffline = viewModel::saveCurrentStreamOfflineInBackground,
                                onOpenGrid = { showPagesGridSheet = true },
                                onOpenSettings = { showSettingsSheet = true },
                                onToggleFullscreen = {
                                    if (isFullscreenMode) exitFullscreen() else activateFullscreen()
                                },
                                onActivateTouchLock = activateTouchLock,
                                onCycleMode = { viewModel.setReadingMode(nextReadingMode(current.readingMode)) },
                                onCycleFitMode = { viewModel.setPageFitMode(nextPageFitMode(settings.pageFitMode)) },
                                onJumpToPage = { page -> viewModel.onPageChanged(page) }
                            )
                        }

                        ReadingMode.LTR, ReadingMode.RTL -> {
                            val isRtl = current.readingMode == ReadingMode.RTL
                            val pagerState = rememberPagerState(
                                initialPage = current.currentPage,
                                pageCount = { totalPages }
                            )
                            var isCurrentPageZoomed by remember { mutableStateOf(false) }

                            LaunchedEffect(pagerState) {
                                snapshotFlow { pagerState.currentPage }
                                    .distinctUntilChanged()
                                    .collect { idx ->
                                        isCurrentPageZoomed = false
                                        viewModel.onPageChanged(idx)
                                    }
                            }

                            LaunchedEffect(current.currentPage, settings.animatePageTurn) {
                                if (pagerState.currentPage != current.currentPage && !pagerState.isScrollInProgress) {
                                    if (settings.animatePageTurn && abs(pagerState.currentPage - current.currentPage) <= 2) {
                                        pagerState.animateScrollToPage(current.currentPage)
                                    } else {
                                        pagerState.scrollToPage(current.currentPage)
                                    }
                                }
                            }

                            HorizontalPager(
                                state = pagerState,
                                reverseLayout = isRtl,
                                userScrollEnabled = !isCurrentPageZoomed && !isTouchLocked,
                                beyondViewportPageCount = if (current.isOnlineStream) 1 else 2,
                                modifier = Modifier.fillMaxSize()
                            ) { pageIndex ->
                                ZoomableComicPage(
                                    pageIndex = pageIndex,
                                    isOnlineStream = current.isOnlineStream,
                                    fitMode = settings.pageFitMode,
                                    isRtl = isRtl,
                                    splitDoublePages = settings.splitDoublePages,
                                    tapZonesEnabled = settings.tapZonesEnabled && !isTouchLocked,
                                    pagePaddingDp = pagePaddingDp,
                                    colorFilter = pageColorFilter,
                                    getCachedBitmap = { viewModel.getCachedPageBitmap(pageIndex, singlePageTargetWidth) },
                                    loadBitmap = { viewModel.loadPageBitmap(pageIndex, singlePageTargetWidth) },
                                    onZoomStateChange = { zoomed ->
                                        if (pageIndex == pagerState.currentPage) {
                                            isCurrentPageZoomed = zoomed
                                        }
                                    },
                                    onToggleHud = toggleHudSafe,
                                    onStepPage = { delta ->
                                        val target = (pagerState.currentPage + delta)
                                            .coerceIn(0, (totalPages - 1).coerceAtLeast(0))
                                        scope.launch {
                                            if (settings.animatePageTurn) {
                                                pagerState.animateScrollToPage(target)
                                            } else {
                                                pagerState.scrollToPage(target)
                                            }
                                        }
                                    }
                                )
                            }

                            ReaderHudLayer(
                                hudVisible = hudVisible && !isTouchLocked,
                                isFullscreenMode = isFullscreenMode,
                                isTouchLocked = isTouchLocked,
                                pageFitMode = settings.pageFitMode,
                                ready = current,
                                totalPages = totalPages,
                                showMiniProgress = settings.showMiniProgressBar,
                                onBack = {
                                    viewModel.flushCurrentProgress()
                                    onNavigateBack()
                                },
                                onToggleBookmark = viewModel::toggleBookmarkCurrentPage,
                                onSaveOffline = viewModel::saveCurrentStreamOfflineInBackground,
                                onOpenGrid = { showPagesGridSheet = true },
                                onOpenSettings = { showSettingsSheet = true },
                                onToggleFullscreen = {
                                    if (isFullscreenMode) exitFullscreen() else activateFullscreen()
                                },
                                onActivateTouchLock = activateTouchLock,
                                onCycleMode = { viewModel.setReadingMode(nextReadingMode(current.readingMode)) },
                                onCycleFitMode = { viewModel.setPageFitMode(nextPageFitMode(settings.pageFitMode)) },
                                onJumpToPage = { page ->
                                    scope.launch {
                                        val clamped = page.coerceIn(0, (totalPages - 1).coerceAtLeast(0))
                                        if (settings.animatePageTurn && abs(pagerState.currentPage - clamped) <= 2) {
                                            pagerState.animateScrollToPage(clamped)
                                        } else {
                                            pagerState.scrollToPage(clamped)
                                        }
                                    }
                                }
                            )
                        }
                    }
                }

                // Touch-Lock Fullscreen Interceptor (blocks all swipe/zoom/tap touches, only taps reveal unlock button; volume keys turn pages)
                if (isTouchLocked) {
                    val touchSlop = LocalViewConfiguration.current.touchSlop
                    Box(
                        modifier = Modifier
                            .fillMaxSize()
                            .pointerInput(touchSlop) {
                                awaitEachGesture {
                                    val down = awaitFirstDown(requireUnconsumed = false)
                                    val startPos = down.position
                                    var movedBeyondTap = false
                                    do {
                                        val event = awaitPointerEvent()
                                        if (event.changes.count { it.pressed } > 1) {
                                            movedBeyondTap = true
                                        }
                                        for (change in event.changes) {
                                            if (hypot(change.position.x - startPos.x, change.position.y - startPos.y) > touchSlop) {
                                                movedBeyondTap = true
                                            }
                                            change.consume()
                                        }
                                    } while (event.changes.any { it.pressed })
                                    if (!movedBeyondTap) {
                                        showUnlockOverlay = !showUnlockOverlay
                                    }
                                }
                            }
                    )

                    AnimatedVisibility(
                        visible = showUnlockOverlay,
                        enter = fadeIn() + slideInVertically { -it },
                        exit = fadeOut() + slideOutVertically { -it },
                        modifier = Modifier
                            .align(Alignment.TopCenter)
                            .statusBarsPadding()
                            .padding(top = 18.dp, start = 20.dp, end = 20.dp)
                    ) {
                        Surface(
                            shape = RoundedCornerShape(20.dp),
                            color = Color(0xEB101420),
                            border = androidx.compose.foundation.BorderStroke(1.dp, MaterialTheme.colorScheme.secondary.copy(alpha = 0.65f)),
                            modifier = Modifier.testTag("reader_unlock_card")
                        ) {
                            Column(
                                modifier = Modifier.padding(horizontal = 16.dp, vertical = 12.dp),
                                horizontalAlignment = Alignment.CenterHorizontally,
                                verticalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                Button(
                                    onClick = exitTouchLock,
                                    colors = ButtonDefaults.buttonColors(
                                        containerColor = MaterialTheme.colorScheme.primary,
                                        contentColor = MaterialTheme.colorScheme.onPrimary
                                    ),
                                    modifier = Modifier
                                        .height(48.dp)
                                        .testTag("reader_unlock_button")
                                ) {
                                    Icon(Icons.Default.LockOpen, contentDescription = null, modifier = Modifier.size(18.dp))
                                    Spacer(Modifier.width(8.dp))
                                    Text("Desbloquear Tela")
                                }
                                Text(
                                    text = "Modo Cadeado • Use Vol- / Vol+ para passar páginas",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = Color(0xFFCFD6E6)
                                )
                            }
                        }
                    }
                }

                // Fullscreen quick controls (Fit Mode + Exit Fullscreen) are integrated cleanly into ReaderHudLayer's top HUD bar so they never overlap.

                // End-of-issue quick card on the last page (Next in Trail / Search Next / Free Storage)
                val showEndCard = totalPages > 1 && current.currentPage == totalPages - 1 && !dismissedEndCard && !isTouchLocked
                AnimatedVisibility(
                    visible = showEndCard,
                    enter = fadeIn() + slideInVertically { it / 2 },
                    exit = fadeOut() + slideOutVertically { it / 2 },
                    modifier = Modifier
                        .align(Alignment.BottomCenter)
                        .navigationBarsPadding()
                        .padding(bottom = if (hudVisible) 134.dp else 28.dp)
                ) {
                    EndOfIssueOverlayCard(
                        ready = current,
                        onDismiss = { dismissedEndCard = true },
                        onOpenNextFolderComic = { nextComic ->
                            viewModel.flushCurrentProgress()
                            onOpenNextFolderComic(nextComic)
                        },
                        onDownloadNextFolderComic = { nextComic ->
                            viewModel.markNextFolderComicDownloadStarted()
                            onDownloadNextFolderComic(nextComic)
                        },
                        onOpenNextTrailStep = { nextStep ->
                            when {
                                nextStep.linkedComicId != null -> onOpenAnotherComic(nextStep.linkedComicId)
                                !nextStep.archiveDownloadUrl.isNullOrBlank() &&
                                    NetworkModule.isSafeHttpsUrl(nextStep.archiveDownloadUrl) -> {
                                    onOpenOnlineStreamStep(
                                        OnlineStreamRequest(
                                            title = nextStep.issueTitle,
                                            archiveUrl = nextStep.archiveDownloadUrl,
                                            format = if (nextStep.archiveDownloadUrl.lowercase().endsWith(".cbr")) "CBR" else "CBZ",
                                            archiveIdentifier = nextStep.archiveIdentifier
                                        ),
                                        false
                                    )
                                }
                                else -> onSearchNextInDiscover(nextStep.searchQuery.ifBlank { nextStep.issueTitle })
                            }
                        },
                        onSearchNextVolume = onSearchNextInDiscover,
                        onDeleteCompletedComic = {
                            viewModel.deleteCurrentOfflineComic(onDeleted = onNavigateBack)
                        }
                    )
                }

                // Tint preset overlays (non-blocking)
                when (settings.tintMode) {
                    ReaderTintMode.SEPIA -> Box(
                        modifier = Modifier
                            .fillMaxSize()
                            .background(Color(0x28FF9800))
                    )
                    ReaderTintMode.NIGHT -> Box(
                        modifier = Modifier
                            .fillMaxSize()
                            .background(Color(0x36080D18))
                    )
                    ReaderTintMode.ORIGINAL -> Unit
                }
                if (settings.readerDimLevel > 0.01f) {
                    Box(
                        modifier = Modifier
                            .fillMaxSize()
                            .background(Color.Black.copy(alpha = settings.readerDimLevel))
                    )
                }

                // Reader Settings Sheet
                if (showSettingsSheet) {
                    ReaderSettingsSheet(
                        readingMode = current.readingMode,
                        settings = settings,
                        onDismiss = { showSettingsSheet = false },
                        onSelectReadingMode = viewModel::setReadingMode,
                        onSelectFitMode = viewModel::setPageFitMode,
                        onSelectTintMode = viewModel::setTintMode,
                        onSelectBackgroundTheme = viewModel::setReaderBackgroundTheme,
                        onSelectPagePaddingDp = viewModel::setPagePaddingDp,
                        onSelectOrientation = viewModel::setOrientationLock,
                        onBrightnessChange = viewModel::setReaderBrightness,
                        onDimChange = viewModel::setReaderDimLevel,
                        onToggleSplitDoublePages = viewModel::setSplitDoublePages,
                        onToggleMiniProgressBar = viewModel::setShowMiniProgressBar,
                        onToggleKeepScreenOn = viewModel::setKeepScreenOn,
                        onToggleTapZones = viewModel::setTapZonesEnabled,
                        onToggleVolumeKeyTurn = viewModel::setVolumeKeyPageTurn,
                        onToggleAnimateTurn = viewModel::setAnimatePageTurn,
                        onToggleGrayscale = viewModel::setGrayscaleMode
                    )
                }

                // Page Thumbnails Quick-Jump Sheet
                if (showPagesGridSheet) {
                    PageThumbnailsSheet(
                        totalPages = totalPages,
                        currentPage = current.currentPage,
                        bookmarkedPages = current.bookmarkedPages,
                        loadThumbnail = { idx -> viewModel.loadThumbnailBitmap(idx) },
                        onSelectPage = { idx ->
                            showPagesGridSheet = false
                            viewModel.onPageChanged(idx)
                        },
                        onDismiss = { showPagesGridSheet = false }
                    )
                }
            }
        }
    }
}

@Composable
private fun WebtoonReaderCanvas(
    totalPages: Int,
    currentPage: Int,
    isOnlineStream: Boolean,
    userScrollEnabled: Boolean,
    pagePaddingDp: Int,
    animatePageTurn: Boolean,
    colorFilter: ColorFilter?,
    getCachedBitmap: (Int) -> Bitmap?,
    loadBitmap: suspend (Int) -> Bitmap?,
    onPageVisible: (Int) -> Unit,
    onToggleHud: () -> Unit
) {
    val listState = rememberLazyListState(initialFirstVisibleItemIndex = currentPage)
    val scope = rememberCoroutineScope()
    val scaleAnim = remember { Animatable(1f) }
    var offsetX by remember { mutableFloatStateOf(0f) }
    var containerWidth by remember { mutableFloatStateOf(1f) }

    LaunchedEffect(listState) {
        snapshotFlow { listState.firstVisibleItemIndex }
            .distinctUntilChanged()
            .collect { idx -> onPageVisible(idx) }
    }

    LaunchedEffect(currentPage, animatePageTurn) {
        if (listState.firstVisibleItemIndex != currentPage && !listState.isScrollInProgress) {
            val target = currentPage.coerceIn(0, (totalPages - 1).coerceAtLeast(0))
            if (animatePageTurn && abs(listState.firstVisibleItemIndex - target) <= 2) {
                listState.animateScrollToItem(target)
            } else {
                listState.scrollToItem(target)
            }
        }
    }

    Box(
        modifier = Modifier
            .fillMaxSize()
            .onSizeChanged { containerWidth = it.width.toFloat().coerceAtLeast(1f) }
            .pointerInput(Unit) {
                detectTapGestures(
                    onTap = { onToggleHud() },
                    onDoubleTap = { tapOffset ->
                        scope.launch {
                            if (scaleAnim.value > 1.08f) {
                                offsetX = 0f
                                scaleAnim.animateTo(1f, spring(stiffness = Spring.StiffnessMediumLow))
                            } else {
                                val targetScale = 1.9f
                                val maxX = (containerWidth * (targetScale - 1f)) / 2f
                                offsetX = ((containerWidth / 2f - tapOffset.x) * (targetScale - 1f))
                                    .coerceIn(-maxX, maxX)
                                scaleAnim.animateTo(targetScale, spring(stiffness = Spring.StiffnessMediumLow))
                            }
                        }
                    }
                )
            }
            .pointerInput(Unit) {
                awaitEachGesture {
                    awaitFirstDown(requireUnconsumed = false)
                    do {
                        val event = awaitPointerEvent()
                        val pointerCount = event.changes.count { it.pressed }
                        if (pointerCount >= 2) {
                            val zoomChange = event.calculateZoom()
                            val panChange = event.calculatePan()
                            if (zoomChange != 1f) {
                                val newScale = (scaleAnim.value * zoomChange).coerceIn(1f, 2.8f)
                                val maxX = (containerWidth * (newScale - 1f)) / 2f
                                scope.launch { scaleAnim.snapTo(newScale) }
                                offsetX = if (newScale <= 1.03f) 0f else (offsetX + panChange.x).coerceIn(-maxX, maxX)
                                event.changes.forEach { if (it.positionChanged()) it.consume() }
                            }
                        } else if (pointerCount == 1 && scaleAnim.value > 1.05f) {
                            val panChange = event.calculatePan()
                            if (abs(panChange.x) > abs(panChange.y)) {
                                val maxX = (containerWidth * (scaleAnim.value - 1f)) / 2f
                                offsetX = (offsetX + panChange.x).coerceIn(-maxX, maxX)
                            }
                        }
                    } while (event.changes.any { it.pressed })
                }
            }
    ) {
        LazyColumn(
            state = listState,
            userScrollEnabled = userScrollEnabled,
            verticalArrangement = Arrangement.spacedBy((pagePaddingDp / 2).dp),
            modifier = Modifier
                .fillMaxSize()
                .padding(horizontal = pagePaddingDp.dp)
                .graphicsLayer {
                    scaleX = scaleAnim.value
                    scaleY = scaleAnim.value
                    translationX = offsetX
                }
        ) {
            items(count = totalPages, key = { it }) { pageIndex ->
                WebtoonPageItem(
                    pageIndex = pageIndex,
                    isOnlineStream = isOnlineStream,
                    colorFilter = colorFilter,
                    getCachedBitmap = { getCachedBitmap(pageIndex) },
                    loadBitmap = { loadBitmap(pageIndex) }
                )
            }
        }
    }
}

@Composable
private fun ZoomableComicPage(
    pageIndex: Int,
    isOnlineStream: Boolean,
    fitMode: PageFitMode,
    isRtl: Boolean,
    splitDoublePages: Boolean,
    tapZonesEnabled: Boolean,
    pagePaddingDp: Int,
    colorFilter: ColorFilter?,
    getCachedBitmap: () -> Bitmap?,
    loadBitmap: suspend () -> Bitmap?,
    onZoomStateChange: (Boolean) -> Unit,
    onToggleHud: () -> Unit,
    onStepPage: (Int) -> Unit
) {
    val cachedOnFirstFrame = remember(pageIndex) { getCachedBitmap() }
    var rawBitmap by remember(pageIndex) { mutableStateOf(cachedOnFirstFrame) }
    var isLoading by remember(pageIndex) { mutableStateOf(cachedOnFirstFrame == null) }
    var showSpinner by remember(pageIndex) { mutableStateOf(cachedOnFirstFrame == null && isOnlineStream) }
    val scope = rememberCoroutineScope()

    LaunchedEffect(pageIndex) {
        val current = rawBitmap
        if (current != null && !current.isRecycled) {
            isLoading = false
            showSpinner = false
            return@LaunchedEffect
        }
        val freshCached = getCachedBitmap()
        if (freshCached != null && !freshCached.isRecycled) {
            rawBitmap = freshCached
            isLoading = false
            showSpinner = false
            return@LaunchedEffect
        }
        isLoading = true
        val spinnerDelayJob = if (!isOnlineStream) {
            launch {
                delay(180L)
                if (isLoading) showSpinner = true
            }
        } else {
            showSpinner = true
            null
        }
        rawBitmap = loadBitmap()
        spinnerDelayJob?.cancel()
        isLoading = false
        showSpinner = false
    }

    val scaleAnim = remember(pageIndex) { Animatable(1f) }
    val offsetXAnim = remember(pageIndex) { Animatable(0f) }
    val offsetYAnim = remember(pageIndex) { Animatable(0f) }
    var containerSize by remember { mutableStateOf(IntSize.Zero) }

    val isPortraitContainer = containerSize.height > containerSize.width
    val loadedRaw = rawBitmap
    val isWideSpread = loadedRaw != null && !loadedRaw.isRecycled &&
        loadedRaw.width > loadedRaw.height * 1.18f
    val activeSplit = splitDoublePages && isWideSpread && isPortraitContainer

    // 0 = left half, 1 = right half; LTR starts left (0), RTL starts right (1)
    var spreadHalf by remember(pageIndex, isRtl) { mutableIntStateOf(if (isRtl) 1 else 0) }

    val displayBitmap: Bitmap? = remember(loadedRaw, activeSplit, spreadHalf) {
        if (loadedRaw == null || loadedRaw.isRecycled) {
            null
        } else if (!activeSplit) {
            loadedRaw
        } else {
            val halfW = (loadedRaw.width / 2).coerceAtLeast(1)
            val startX = if (spreadHalf == 0) 0 else (loadedRaw.width - halfW).coerceAtLeast(0)
            runCatching {
                Bitmap.createBitmap(loadedRaw, startX, 0, halfW, loadedRaw.height)
            }.getOrDefault(loadedRaw)
        }
    }

    val isZoomed by remember { derivedStateOf { scaleAnim.value > 1.04f } }
    LaunchedEffect(isZoomed) { onZoomStateChange(isZoomed) }

    val contentScale = when (fitMode) {
        PageFitMode.FIT_PAGE -> ContentScale.Fit
        PageFitMode.FIT_WIDTH -> ContentScale.FillWidth
        PageFitMode.FILL -> ContentScale.Crop
    }

    // Compute true pan bounds taking FIT_WIDTH vertical overflow into account even at 1x
    fun panBoundsFor(targetScale: Float): Pair<Float, Float> {
        val cw = containerSize.width.toFloat().coerceAtLeast(1f)
        val ch = containerSize.height.toFloat().coerceAtLeast(1f)
        val bmp = displayBitmap
        val (baseW, baseH) = if (bmp != null && !bmp.isRecycled && bmp.width > 0 && bmp.height > 0) {
            val aspect = bmp.width.toFloat() / bmp.height.toFloat()
            when (fitMode) {
                PageFitMode.FIT_WIDTH -> cw to (cw / aspect)
                PageFitMode.FILL -> {
                    val containerAspect = cw / ch
                    if (aspect > containerAspect) (ch * aspect) to ch else cw to (cw / aspect)
                }
                PageFitMode.FIT_PAGE -> {
                    val containerAspect = cw / ch
                    if (aspect > containerAspect) cw to (cw / aspect) else (ch * aspect) to ch
                }
            }
        } else {
            cw to ch
        }
        val maxX = ((baseW * targetScale - cw) / 2f).coerceAtLeast(0f)
        val maxY = ((baseH * targetScale - ch) / 2f).coerceAtLeast(0f)
        return maxX to maxY
    }

    // Reset zoom/pan cleanly if switching split half
    LaunchedEffect(spreadHalf, fitMode) {
        scaleAnim.snapTo(1f)
        offsetXAnim.snapTo(0f)
        val (_, maxY) = panBoundsFor(1f)
        offsetYAnim.snapTo(if (fitMode == PageFitMode.FIT_WIDTH && maxY > 0f) maxY else 0f)
    }

    fun advanceOrFlipHalf(forward: Boolean) {
        if (activeSplit) {
            val firstHalf = if (isRtl) 1 else 0
            val secondHalf = if (isRtl) 0 else 1
            if (forward && spreadHalf == firstHalf) {
                spreadHalf = secondHalf
                return
            }
            if (!forward && spreadHalf == secondHalf) {
                spreadHalf = firstHalf
                return
            }
        }
        onStepPage(if (forward) +1 else -1)
    }

    Box(
        modifier = Modifier
            .fillMaxSize()
            .onSizeChanged { containerSize = it }
            .pointerInput(pageIndex, isRtl, activeSplit, spreadHalf, fitMode, tapZonesEnabled) {
                detectTapGestures(
                    onDoubleTap = { tapOffset ->
                        scope.launch {
                            val currentScale = scaleAnim.value
                            val targetScale = when {
                                currentScale < 1.35f -> 2.0f
                                currentScale < 2.65f -> 3.2f
                                else -> 1.0f
                            }
                            if (targetScale <= 1.01f) {
                                launch { scaleAnim.animateTo(1f, spring(stiffness = Spring.StiffnessMediumLow)) }
                                launch { offsetXAnim.animateTo(0f, spring(stiffness = Spring.StiffnessMediumLow)) }
                                val (_, maxY1x) = panBoundsFor(1f)
                                launch {
                                    offsetYAnim.animateTo(
                                        offsetYAnim.value.coerceIn(-maxY1x, maxY1x),
                                        spring(stiffness = Spring.StiffnessMediumLow)
                                    )
                                }
                            } else {
                                val (maxX, maxY) = panBoundsFor(targetScale)
                                val centerX = containerSize.width / 2f
                                val centerY = containerSize.height / 2f
                                val targetX = ((centerX - tapOffset.x) * (targetScale - 1f)).coerceIn(-maxX, maxX)
                                val targetY = ((centerY - tapOffset.y) * (targetScale - 1f)).coerceIn(-maxY, maxY)
                                launch { scaleAnim.animateTo(targetScale, spring(stiffness = Spring.StiffnessMediumLow)) }
                                launch { offsetXAnim.animateTo(targetX, spring(stiffness = Spring.StiffnessMediumLow)) }
                                launch { offsetYAnim.animateTo(targetY, spring(stiffness = Spring.StiffnessMediumLow)) }
                            }
                        }
                    },
                    onTap = { tapOffset ->
                        if (scaleAnim.value > 1.08f || !tapZonesEnabled) {
                            onToggleHud()
                        } else {
                            val width = containerSize.width.toFloat().coerceAtLeast(1f)
                            val relX = tapOffset.x / width
                            when {
                                relX < 0.24f -> advanceOrFlipHalf(forward = isRtl)
                                relX > 0.76f -> advanceOrFlipHalf(forward = !isRtl)
                                else -> onToggleHud()
                            }
                        }
                    }
                )
            }
            .pointerInput(pageIndex, fitMode, activeSplit) {
                awaitEachGesture {
                    awaitFirstDown(requireUnconsumed = false)
                    do {
                        val event = awaitPointerEvent()
                        val pointerCount = event.changes.count { it.pressed }
                        if (pointerCount >= 2) {
                            val zoomChange = event.calculateZoom()
                            val panChange = event.calculatePan()
                            val centroidSize = event.calculateCentroidSize(useCurrent = false)
                            if (zoomChange != 1f || centroidSize > 0f) {
                                val newScale = (scaleAnim.value * zoomChange).coerceIn(1f, 4.2f)
                                val (maxX, maxY) = panBoundsFor(newScale)
                                val nextX = if (newScale <= 1.02f) 0f else (offsetXAnim.value + panChange.x).coerceIn(-maxX, maxX)
                                val nextY = (offsetYAnim.value + panChange.y).coerceIn(-maxY, maxY)
                                scope.launch {
                                    scaleAnim.snapTo(newScale)
                                    offsetXAnim.snapTo(nextX)
                                    offsetYAnim.snapTo(nextY)
                                }
                                event.changes.forEach { if (it.positionChanged()) it.consume() }
                            }
                        } else if (pointerCount == 1) {
                            val panChange = event.calculatePan()
                            val (maxX, maxY) = panBoundsFor(scaleAnim.value)
                            if (scaleAnim.value > 1.04f) {
                                val nextX = (offsetXAnim.value + panChange.x).coerceIn(-maxX, maxX)
                                val nextY = (offsetYAnim.value + panChange.y).coerceIn(-maxY, maxY)
                                scope.launch {
                                    offsetXAnim.snapTo(nextX)
                                    offsetYAnim.snapTo(nextY)
                                }
                                event.changes.forEach { if (it.positionChanged()) it.consume() }
                            } else if (maxY > 4f && abs(panChange.y) > abs(panChange.x)) {
                                // Smooth vertical pan in FIT_WIDTH mode without stealing horizontal pager swipes
                                val nextY = (offsetYAnim.value + panChange.y).coerceIn(-maxY, maxY)
                                scope.launch { offsetYAnim.snapTo(nextY) }
                                event.changes.forEach { if (it.positionChanged()) it.consume() }
                            }
                        }
                    } while (event.changes.any { it.pressed })
                }
            },
        contentAlignment = Alignment.Center
    ) {
        val bmp = displayBitmap
        if (bmp != null && !bmp.isRecycled) {
            Image(
                bitmap = bmp.asImageBitmap(),
                contentDescription = "Página ${pageIndex + 1}",
                contentScale = contentScale,
                colorFilter = colorFilter,
                filterQuality = FilterQuality.High,
                modifier = Modifier
                    .fillMaxSize()
                    .padding(pagePaddingDp.dp)
                    .graphicsLayer {
                        scaleX = scaleAnim.value
                        scaleY = scaleAnim.value
                        translationX = offsetXAnim.value
                        translationY = offsetYAnim.value
                    }
            )

            // Quick half-flip pill when auto-splitting a wide double-page spread in portrait
            if (activeSplit) {
                val halfLabel = if ((isRtl && spreadHalf == 1) || (!isRtl && spreadHalf == 0)) "1/2" else "2/2"
                Surface(
                    onClick = { spreadHalf = if (spreadHalf == 0) 1 else 0 },
                    shape = RoundedCornerShape(18.dp),
                    color = Color(0xC8141824),
                    modifier = Modifier
                        .align(Alignment.TopEnd)
                        .statusBarsPadding()
                        .padding(top = 60.dp, end = 12.dp)
                        .testTag("reader_split_half_badge")
                ) {
                    Text(
                        text = "Página Dupla • $halfLabel",
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.secondary,
                        modifier = Modifier.padding(horizontal = 12.dp, vertical = 12.dp)
                    )
                }
            }
        } else if (isLoading) {
            if (showSpinner) {
                CircularProgressIndicator(
                    color = MaterialTheme.colorScheme.primary,
                    strokeWidth = 2.5.dp,
                    modifier = Modifier.size(36.dp)
                )
            }
        } else {
            Text(
                text = "Página ${pageIndex + 1} indisponível",
                color = Color(0xFF9EA6B8),
                style = MaterialTheme.typography.bodyMedium
            )
        }
    }
}

@Composable
private fun WebtoonPageItem(
    pageIndex: Int,
    isOnlineStream: Boolean,
    colorFilter: ColorFilter?,
    getCachedBitmap: () -> Bitmap?,
    loadBitmap: suspend () -> Bitmap?
) {
    val cachedOnFirstFrame = remember(pageIndex) { getCachedBitmap() }
    var bitmap by remember(pageIndex) { mutableStateOf(cachedOnFirstFrame) }
    var showSpinner by remember(pageIndex) { mutableStateOf(cachedOnFirstFrame == null && isOnlineStream) }

    LaunchedEffect(pageIndex) {
        val current = bitmap
        if (current != null && !current.isRecycled) {
            showSpinner = false
            return@LaunchedEffect
        }
        val freshCached = getCachedBitmap()
        if (freshCached != null && !freshCached.isRecycled) {
            bitmap = freshCached
            showSpinner = false
            return@LaunchedEffect
        }
        val spinnerDelayJob = if (!isOnlineStream) {
            launch {
                delay(180L)
                if (bitmap == null) showSpinner = true
            }
        } else {
            showSpinner = true
            null
        }
        bitmap = loadBitmap()
        spinnerDelayJob?.cancel()
        showSpinner = false
    }

    val loaded = bitmap
    if (loaded != null && !loaded.isRecycled) {
        val aspect = (loaded.width.toFloat() / loaded.height.toFloat()).coerceIn(0.2f, 3f)
        Image(
            bitmap = loaded.asImageBitmap(),
            contentDescription = "Página ${pageIndex + 1}",
            contentScale = ContentScale.FillWidth,
            colorFilter = colorFilter,
            filterQuality = FilterQuality.High,
            modifier = Modifier
                .fillMaxWidth()
                .aspectRatio(aspect)
        )
    } else {
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .height(360.dp)
                .background(Color(0xFF101218)),
            contentAlignment = Alignment.Center
        ) {
            if (showSpinner) {
                CircularProgressIndicator(
                    color = MaterialTheme.colorScheme.primary,
                    strokeWidth = 2.dp,
                    modifier = Modifier.size(28.dp)
                )
            }
        }
    }
}

@Composable
private fun ReaderHudLayer(
    hudVisible: Boolean,
    isFullscreenMode: Boolean,
    isTouchLocked: Boolean,
    pageFitMode: PageFitMode,
    ready: ReaderLoadState.Ready,
    totalPages: Int,
    showMiniProgress: Boolean,
    onBack: () -> Unit,
    onToggleBookmark: () -> Unit,
    onSaveOffline: () -> Unit,
    onOpenGrid: () -> Unit,
    onOpenSettings: () -> Unit,
    onToggleFullscreen: () -> Unit,
    onActivateTouchLock: () -> Unit,
    onCycleMode: () -> Unit,
    onCycleFitMode: () -> Unit,
    onJumpToPage: (Int) -> Unit
) {
    val isBookmarked = ready.currentPage in ready.bookmarkedPages
    val progressFraction = if (totalPages > 0) {
        ((ready.currentPage + 1).toFloat() / totalPages.toFloat()).coerceIn(0f, 1f)
    } else 0f

    Box(modifier = Modifier.fillMaxSize()) {
        // Subtle mini progress bar when HUD is hidden (hairline-only in fullscreen so zero artwork is obscured!)
        AnimatedVisibility(
            visible = !hudVisible && showMiniProgress && totalPages > 0,
            enter = fadeIn(),
            exit = fadeOut(),
            modifier = Modifier
                .align(Alignment.BottomCenter)
                .fillMaxWidth()
                .then(if (isFullscreenMode) Modifier else Modifier.navigationBarsPadding())
        ) {
            Column(modifier = Modifier.fillMaxWidth()) {
                if (!isFullscreenMode) {
                    Surface(
                        shape = RoundedCornerShape(12.dp),
                        color = Color(0xA60A0C12),
                        modifier = Modifier
                            .align(Alignment.End)
                            .padding(end = 10.dp, bottom = 6.dp)
                    ) {
                        Text(
                            text = "${ready.currentPage + 1}/$totalPages • ${(progressFraction * 100f).roundToInt()}%",
                            style = MaterialTheme.typography.labelSmall,
                            color = Color(0xFFDCE2F0),
                            modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp)
                        )
                    }
                }
                LinearProgressIndicator(
                    progress = { progressFraction },
                    color = MaterialTheme.colorScheme.primary.copy(alpha = if (isFullscreenMode) 0.72f else 0.85f),
                    trackColor = if (isFullscreenMode) Color(0x331F2433) else Color(0x551F2433),
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(if (isFullscreenMode) 2.dp else 3.dp)
                )
            }
        }

        // Top HUD bar
        AnimatedVisibility(
            visible = hudVisible,
            enter = fadeIn() + slideInVertically { -it },
            exit = fadeOut() + slideOutVertically { -it },
            modifier = Modifier.align(Alignment.TopCenter)
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .background(
                        Brush.verticalGradient(
                            colors = listOf(Color(0xE80A0C12), Color(0x990A0C12), Color.Transparent)
                        )
                    )
                    .statusBarsPadding()
                    .padding(horizontal = 8.dp, vertical = 6.dp)
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    IconButton(
                        onClick = onBack,
                        modifier = Modifier.testTag("reader_back_button")
                    ) {
                        Icon(
                            imageVector = Icons.AutoMirrored.Filled.ArrowBack,
                            contentDescription = stringResource(R.string.reader_back),
                            tint = Color.White
                        )
                    }

                    Column(
                        modifier = Modifier
                            .weight(1f)
                            .padding(horizontal = 4.dp)
                    ) {
                        Text(
                            text = ready.title,
                            style = MaterialTheme.typography.titleMedium,
                            color = Color.White,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                        Text(
                            text = "${ready.formatLabel} • ${ready.readingMode.shortLabel} • Página ${ready.currentPage + 1} de $totalPages",
                            style = MaterialTheme.typography.labelMedium,
                            color = if (ready.isOnlineStream) MaterialTheme.colorScheme.tertiary else Color(0xFFB5BECE),
                            maxLines = 1
                        )
                    }

                    if (ready.isOnlineStream && ready.canSaveOffline) {
                        IconButton(
                            onClick = onSaveOffline,
                            enabled = !ready.isBackgroundDownloading,
                            modifier = Modifier.testTag("reader_save_offline_button")
                        ) {
                            if (ready.isBackgroundDownloading) {
                                CircularProgressIndicator(
                                    color = MaterialTheme.colorScheme.tertiary,
                                    strokeWidth = 2.dp,
                                    modifier = Modifier.size(20.dp)
                                )
                            } else {
                                Icon(
                                    imageVector = Icons.Default.CloudDownload,
                                    contentDescription = "Salvar offline enquanto lê",
                                    tint = MaterialTheme.colorScheme.tertiary
                                )
                            }
                        }
                    }

                    IconButton(
                        onClick = onToggleBookmark,
                        modifier = Modifier.testTag("reader_bookmark_button")
                    ) {
                        Icon(
                            imageVector = if (isBookmarked) Icons.Default.Bookmark else Icons.Default.BookmarkBorder,
                            contentDescription = stringResource(R.string.reader_bookmark),
                            tint = if (isBookmarked) MaterialTheme.colorScheme.secondary else Color.White
                        )
                    }

                    IconButton(
                        onClick = onActivateTouchLock,
                        modifier = Modifier.testTag("reader_lock_mode_button")
                    ) {
                        Icon(
                            imageVector = Icons.Default.Lock,
                            contentDescription = "Ativar modo cadeado",
                            tint = Color.White
                        )
                    }

                    IconButton(
                        onClick = onToggleFullscreen,
                        modifier = Modifier.testTag("reader_fullscreen_button")
                    ) {
                        Icon(
                            imageVector = if (isFullscreenMode) Icons.Default.FullscreenExit else Icons.Default.Fullscreen,
                            contentDescription = if (isFullscreenMode) "Sair da tela cheia" else "Modo tela cheia",
                            tint = if (isFullscreenMode) MaterialTheme.colorScheme.primary else Color.White
                        )
                    }

                    IconButton(
                        onClick = onOpenGrid,
                        modifier = Modifier.testTag("reader_grid_button")
                    ) {
                        Icon(
                            imageVector = Icons.Default.GridView,
                            contentDescription = stringResource(R.string.reader_pages_grid),
                            tint = Color.White
                        )
                    }

                    IconButton(
                        onClick = onOpenSettings,
                        modifier = Modifier.testTag("reader_settings_button")
                    ) {
                        Icon(
                            imageVector = Icons.Default.Tune,
                            contentDescription = stringResource(R.string.reader_settings),
                            tint = Color.White
                        )
                    }
                }

                // Clean, non-overlapping Fullscreen quick bar (Fit Mode cycler + Exit Fullscreen)
                if (isFullscreenMode && !isTouchLocked) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 8.dp, vertical = 6.dp),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Surface(
                            onClick = onToggleFullscreen,
                            shape = RoundedCornerShape(24.dp),
                            color = Color(0xE6141824),
                            border = androidx.compose.foundation.BorderStroke(
                                1.dp,
                                MaterialTheme.colorScheme.primary.copy(alpha = 0.7f)
                            ),
                            modifier = Modifier
                                .height(48.dp)
                                .testTag("reader_exit_fullscreen_button")
                        ) {
                            Row(
                                modifier = Modifier.padding(horizontal = 14.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(6.dp)
                            ) {
                                Icon(
                                    imageVector = Icons.Default.FullscreenExit,
                                    contentDescription = "Sair do modo tela cheia",
                                    tint = MaterialTheme.colorScheme.primary,
                                    modifier = Modifier.size(18.dp)
                                )
                                Text(
                                    text = "Sair da Tela Cheia",
                                    style = MaterialTheme.typography.labelMedium,
                                    color = Color.White,
                                    fontWeight = FontWeight.SemiBold
                                )
                            }
                        }

                        if (ready.readingMode != ReadingMode.WEBTOON) {
                            Surface(
                                onClick = onCycleFitMode,
                                shape = RoundedCornerShape(24.dp),
                                color = Color(0xE6141824),
                                border = androidx.compose.foundation.BorderStroke(
                                    1.dp,
                                    MaterialTheme.colorScheme.secondary.copy(alpha = 0.6f)
                                ),
                                modifier = Modifier
                                    .height(48.dp)
                                    .testTag("reader_fullscreen_fit_chip")
                            ) {
                                Row(
                                    modifier = Modifier.padding(horizontal = 14.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                                ) {
                                    Icon(
                                        imageVector = Icons.Default.AspectRatio,
                                        contentDescription = "Alternar enquadramento da página",
                                        tint = MaterialTheme.colorScheme.secondary,
                                        modifier = Modifier.size(18.dp)
                                    )
                                    Text(
                                        text = pageFitMode.labelPt,
                                        style = MaterialTheme.typography.labelMedium,
                                        color = Color.White,
                                        fontWeight = FontWeight.Medium
                                    )
                                }
                            }
                        }
                    }
                }

                ready.backgroundSavedMessage?.let { msg ->
                    Surface(
                        shape = RoundedCornerShape(10.dp),
                        color = Color(0xD9102533),
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 8.dp, vertical = 4.dp)
                    ) {
                        Text(
                            text = msg,
                            style = MaterialTheme.typography.labelMedium,
                            color = Color(0xFFC5ECFF),
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp)
                        )
                    }
                }
            }
        }

        // Bottom HUD scrubber
        AnimatedVisibility(
            visible = hudVisible,
            enter = fadeIn() + slideInVertically { it },
            exit = fadeOut() + slideOutVertically { it },
            modifier = Modifier.align(Alignment.BottomCenter)
        ) {
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .background(
                        Brush.verticalGradient(
                            colors = listOf(Color.Transparent, Color(0xCC0A0C12), Color(0xF20A0C12))
                        )
                    )
                    .navigationBarsPadding()
                    .padding(horizontal = 16.dp, vertical = 12.dp)
            ) {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Surface(
                            onClick = onCycleMode,
                            shape = RoundedCornerShape(20.dp),
                            color = Color(0xFF202534),
                            modifier = Modifier.testTag("reader_mode_pill")
                        ) {
                            Row(
                                modifier = Modifier.padding(horizontal = 14.dp, vertical = 12.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(6.dp)
                            ) {
                                Icon(
                                    imageVector = when (ready.readingMode) {
                                        ReadingMode.LTR -> Icons.Outlined.AutoStories
                                        ReadingMode.RTL -> Icons.Outlined.SwapHoriz
                                        ReadingMode.WEBTOON -> Icons.Outlined.ViewDay
                                    },
                                    contentDescription = null,
                                    tint = MaterialTheme.colorScheme.secondary,
                                    modifier = Modifier.size(16.dp)
                                )
                                Text(
                                    text = ready.readingMode.labelPt,
                                    style = MaterialTheme.typography.labelLarge,
                                    color = Color.White
                                )
                            }
                        }

                        Text(
                            text = "${ready.currentPage + 1} / $totalPages (${(progressFraction * 100f).roundToInt()}%)",
                            style = MaterialTheme.typography.labelMedium,
                            color = Color.White,
                            fontWeight = FontWeight.SemiBold
                        )
                    }

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        IconButton(
                            onClick = { onJumpToPage((ready.currentPage - 1).coerceAtLeast(0)) },
                            enabled = ready.currentPage > 0,
                            modifier = Modifier.testTag("reader_prev_page_button")
                        ) {
                            Icon(
                                imageVector = Icons.AutoMirrored.Filled.KeyboardArrowLeft,
                                contentDescription = "Página anterior",
                                tint = if (ready.currentPage > 0) Color.White else Color(0xFF565E70)
                            )
                        }

                        if (totalPages > 1) {
                            Slider(
                                value = ready.currentPage.toFloat(),
                                onValueChange = { onJumpToPage(it.toInt()) },
                                valueRange = 0f..(totalPages - 1).toFloat(),
                                modifier = Modifier
                                    .weight(1f)
                                    .testTag("reader_page_slider")
                            )
                        } else {
                            Spacer(modifier = Modifier.weight(1f))
                        }

                        IconButton(
                            onClick = { onJumpToPage((ready.currentPage + 1).coerceAtMost(totalPages - 1)) },
                            enabled = ready.currentPage < totalPages - 1,
                            modifier = Modifier.testTag("reader_next_page_button")
                        ) {
                            Icon(
                                imageVector = Icons.AutoMirrored.Filled.KeyboardArrowRight,
                                contentDescription = "Próxima página",
                                tint = if (ready.currentPage < totalPages - 1) Color.White else Color(0xFF565E70)
                            )
                        }
                    }
                }
            }
        }
    }
}

private fun nextReadingMode(current: ReadingMode): ReadingMode = when (current) {
    ReadingMode.LTR -> ReadingMode.RTL
    ReadingMode.RTL -> ReadingMode.WEBTOON
    ReadingMode.WEBTOON -> ReadingMode.LTR
}

private fun nextPageFitMode(current: PageFitMode): PageFitMode = when (current) {
    PageFitMode.FIT_PAGE -> PageFitMode.FIT_WIDTH
    PageFitMode.FIT_WIDTH -> PageFitMode.FILL
    PageFitMode.FILL -> PageFitMode.FIT_PAGE
}
