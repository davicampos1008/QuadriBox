package com.example.ui.viewmodel

import android.graphics.Bitmap
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.example.data.archive.IndexedComicArchive
import com.example.data.archive.OnlineCbzStreamer
import com.example.data.archive.OnlineStreamIndex
import com.example.data.local.ComicEntity
import com.example.data.local.PageFitMode
import com.example.data.local.ReaderBackgroundTheme
import com.example.data.local.ReaderOrientation
import com.example.data.local.ReaderPreferences
import com.example.data.local.ReaderSettings
import com.example.data.local.ReaderTintMode
import com.example.data.local.ReadingMode
import com.example.data.local.ReadingTrailStepEntity
import com.example.data.repository.ComicRepository
import com.example.data.repository.DiscoveryRepository
import com.example.data.repository.OnlineDownloadableComic
import com.example.data.repository.TrailDiscoveryRepository
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File

data class OnlineStreamRequest(
    val title: String,
    val archiveUrl: String,
    val format: String = "CBZ",
    val archiveIdentifier: String? = null,
    val useDriveAuth: Boolean = false,
    val driveAccountEmail: String? = null,
    val downloadableComic: OnlineDownloadableComic? = null,
    val directPageUrls: List<String>? = null,
    val mangaDexChapterId: String? = null,
    val seriesTitle: String? = null,
    val comicId: Long? = null,
    val isPrivateHidden: Boolean = false
)

sealed interface ReaderLoadState {
    data object Loading : ReaderLoadState
    data class Ready(
        val title: String,
        val formatLabel: String,
        val totalPages: Int,
        val currentPage: Int,
        val readingMode: ReadingMode,
        val bookmarkedPages: Set<Int>,
        val isOnlineStream: Boolean,
        val isPrivateHiddenComic: Boolean = false,
        val isBackgroundDownloading: Boolean = false,
        val backgroundSavedMessage: String? = null,
        val canSaveOffline: Boolean = false,
        val comic: ComicEntity? = null,
        val nextTrailStep: ReadingTrailStepEntity? = null
    ) : ReaderLoadState
    data class Error(val message: String) : ReaderLoadState
}

class ReaderViewModel(
    private val comicRepository: ComicRepository,
    private val readerPreferences: ReaderPreferences,
    private val trailRepository: TrailDiscoveryRepository,
    private val discoveryRepository: DiscoveryRepository = DiscoveryRepository()
) : ViewModel() {

    private val onlineStreamer = OnlineCbzStreamer()

    private val _state = MutableStateFlow<ReaderLoadState>(ReaderLoadState.Loading)
    val state: StateFlow<ReaderLoadState> = _state.asStateFlow()

    val readerSettings: StateFlow<ReaderSettings> = readerPreferences.settingsFlow.stateIn(
        scope = viewModelScope,
        started = SharingStarted.WhileSubscribed(5000),
        initialValue = ReaderSettings()
    )

    private var activeComicFile: File? = null
    private var activeArchive: IndexedComicArchive? = null
    private var activeOnlineIndex: OnlineStreamIndex? = null
    private var activeStreamRequest: OnlineStreamRequest? = null
    private var activeResolvedPageUrls: List<String>? = null

    fun openComic(comicId: Long) {
        viewModelScope.launch {
            _state.value = ReaderLoadState.Loading
            activeOnlineIndex = null
            activeStreamRequest = null
            comicRepository.archiveEngine.clearOnlineStreamCache()
            val comic = comicRepository.getComic(comicId)
            if (comic == null) {
                _state.value = ReaderLoadState.Error("Quadrinho não encontrado na coleção.")
                return@launch
            }
            val file = File(comic.filePath)
            try {
                val indexed = comicRepository.archiveEngine.indexArchive(file)
                activeComicFile = file
                activeArchive = indexed

                val clampedPage = comic.currentPage.coerceIn(0, (indexed.pageEntries.size - 1).coerceAtLeast(0))
                val mode = ReadingMode.fromString(comic.readingMode)
                val nextStep = trailRepository.findNextStepForComic(comic.id)

                _state.value = ReaderLoadState.Ready(
                    title = comic.title,
                    formatLabel = comic.format,
                    totalPages = indexed.pageEntries.size,
                    currentPage = clampedPage,
                    readingMode = mode,
                    bookmarkedPages = comic.bookmarkedPages,
                    isOnlineStream = false,
                    isPrivateHiddenComic = comic.isHidden,
                    comic = comic.copy(totalPages = indexed.pageEntries.size),
                    nextTrailStep = nextStep
                )
                comicRepository.updateReadingProgress(comic.id, clampedPage, indexed.pageEntries.size)
                if (!comic.isHidden) {
                    readerPreferences.setLastReadComicId(comic.id)
                }
                if (indexed.pageEntries.isNotEmpty() && clampedPage >= indexed.pageEntries.size - 1) {
                    trailRepository.markLinkedComicAsRead(comic.id)
                }
                prefetchAround(clampedPage)
            } catch (t: Throwable) {
                _state.value = ReaderLoadState.Error(
                    t.message ?: "Não foi possível abrir o arquivo CBR/CBZ/PDF/MOBI."
                )
            }
        }
    }

    /**
     * Opens any remote comic (CBZ, CBR, PDF, MOBI, EPUB, Drive, Archive.org, or MangaDex)
     * for immediate online reading. Tries direct Range/page streaming first and automatically falls
     * back to a temporary auto-cleaned stream cache when the format or server doesn't support Range.
     */
    fun openOnlineStream(request: OnlineStreamRequest, autoStartBackgroundDownload: Boolean = false) {
        viewModelScope.launch {
            _state.value = ReaderLoadState.Loading
            activeComicFile = null
            activeArchive = null
            activeOnlineIndex = null
            activeStreamRequest = request
            activeResolvedPageUrls = null
            comicRepository.archiveEngine.clearOnlineStreamCache()
            try {
                val linkedComic = request.comicId?.let { comicRepository.getComic(it) }
                val effectiveAccountEmail = request.driveAccountEmail ?: linkedComic?.driveAccountEmail
                val wantsDriveAuth = request.useDriveAuth ||
                    linkedComic?.isDriveAuthRequired == true ||
                    request.archiveUrl.contains("googleapis.com", ignoreCase = true)

                val freshToken = if (wantsDriveAuth || linkedComic?.driveFileId != null) {
                    comicRepository.ensureFreshDriveToken(effectiveAccountEmail, forceRefresh = false)
                } else {
                    ""
                }
                val authHeader = if (freshToken.isNotBlank()) "Bearer $freshToken" else null

                val resolvedPageUrls = when {
                    !request.directPageUrls.isNullOrEmpty() -> request.directPageUrls
                    !request.mangaDexChapterId.isNullOrBlank() -> {
                        // Always preserve 100% original comic page resolution even in Internet Economy mode
                        discoveryRepository.resolveMangaDexChapterPageUrls(
                            chapterId = request.mangaDexChapterId,
                            preferDataSaver = false
                        )
                    }
                    else -> null
                }
                if (!request.mangaDexChapterId.isNullOrBlank() && resolvedPageUrls.isNullOrEmpty()) {
                    throw IllegalStateException("Não foi possível carregar as páginas deste capítulo no MangaDex.")
                }
                activeResolvedPageUrls = resolvedPageUrls

                val fastIndex = runCatching {
                    onlineStreamer.openOnlineStream(
                        archiveUrl = request.archiveUrl,
                        archiveIdentifier = request.archiveIdentifier,
                        authHeader = authHeader,
                        directPageUrls = resolvedPageUrls,
                        refreshAuthHeader = {
                            comicRepository.ensureFreshDriveToken(effectiveAccountEmail, forceRefresh = true)
                                .takeIf { it.isNotBlank() }
                                ?.let { "Bearer $it" }
                        }
                    )
                }.getOrNull()

                val totalPages: Int = if (fastIndex != null) {
                    activeOnlineIndex = fastIndex
                    fastIndex.totalPages
                } else {
                    val (cachedFile, indexedArchive) = comicRepository.downloadToOnlineStreamCache(
                        rawUrl = request.archiveUrl,
                        authHeader = authHeader,
                        fallbackTitle = request.title,
                        driveFileId = linkedComic?.driveFileId,
                        driveAccountEmail = effectiveAccountEmail,
                        preferDriveAuth = wantsDriveAuth
                    )
                    activeComicFile = cachedFile
                    activeArchive = indexedArchive
                    indexedArchive.pageEntries.size
                }

                val defaultMode = linkedComic?.let { ReadingMode.fromString(it.readingMode) }
                    ?: readerPreferences.settingsFlow.first().defaultReadingMode
                val streamKey = resolveStreamProgressKey(request)
                val savedOnlinePage = readerPreferences.getOnlineStreamPage(streamKey)
                val startPage = maxOf(savedOnlinePage, linkedComic?.currentPage ?: 0)
                    .coerceIn(0, (totalPages - 1).coerceAtLeast(0))

                _state.value = ReaderLoadState.Ready(
                    title = linkedComic?.title ?: request.title,
                    formatLabel = "${request.format} • ONLINE",
                    totalPages = totalPages,
                    currentPage = startPage,
                    readingMode = defaultMode,
                    bookmarkedPages = linkedComic?.bookmarkedPages ?: emptySet(),
                    isOnlineStream = true,
                    isPrivateHiddenComic = (linkedComic?.isHidden == true) || request.isPrivateHidden,
                    canSaveOffline = request.downloadableComic != null ||
                        !resolvedPageUrls.isNullOrEmpty() ||
                        request.archiveUrl.isNotBlank() ||
                        linkedComic != null,
                    comic = linkedComic?.copy(totalPages = totalPages),
                    nextTrailStep = linkedComic?.let { trailRepository.findNextStepForComic(it.id) }
                )

                if (linkedComic != null) {
                    comicRepository.updateReadingProgress(linkedComic.id, startPage, totalPages)
                    if (!linkedComic.isHidden) {
                        readerPreferences.setLastReadComicId(linkedComic.id)
                    }
                    if (totalPages > 0 && startPage >= totalPages - 1) {
                        trailRepository.markLinkedComicAsRead(linkedComic.id)
                    }
                }
                prefetchAround(startPage)

                if (autoStartBackgroundDownload) {
                    saveCurrentStreamOfflineInBackground()
                }
            } catch (t: Throwable) {
                _state.value = ReaderLoadState.Error(
                    t.message ?: "Não foi possível abrir a leitura online. Verifique sua conexão ou tente baixar."
                )
            }
        }
    }

    /**
     * Downloads the currently streamed comic or chapter in the background while the user keeps reading.
     */
    fun saveCurrentStreamOfflineInBackground() {
        val ready = _state.value as? ReaderLoadState.Ready ?: return
        if (!ready.isOnlineStream || ready.isBackgroundDownloading) return
        val req = activeStreamRequest ?: return

        _state.update {
            (it as? ReaderLoadState.Ready)?.copy(
                isBackgroundDownloading = true,
                backgroundSavedMessage = "Baixando em segundo plano enquanto você lê…"
            ) ?: it
        }

        viewModelScope.launch {
            val existingComicId = req.comicId ?: ready.comic?.id
            if (existingComicId != null) {
                val matRes = comicRepository.materializeCloudComicOnDemand(existingComicId)
                matRes.onSuccess { mat ->
                    val refreshedComic = comicRepository.getComic(mat.primaryComicId)
                    _state.update {
                        (it as? ReaderLoadState.Ready)?.copy(
                            isBackgroundDownloading = false,
                            canSaveOffline = false,
                            backgroundSavedMessage = mat.summary,
                            comic = refreshedComic ?: it.comic
                        ) ?: it
                    }
                }.onFailure { err ->
                    _state.update {
                        (it as? ReaderLoadState.Ready)?.copy(
                            isBackgroundDownloading = false,
                            backgroundSavedMessage = err.message ?: "Falha ao salvar offline."
                        ) ?: it
                    }
                }
                return@launch
            }

            val chapterPages = activeResolvedPageUrls
            val res = when {
                !chapterPages.isNullOrEmpty() -> {
                    val externalId = req.mangaDexChapterId?.let { "md_$it" } ?: "stream_${req.title.hashCode()}"
                    comicRepository.downloadChapterPagesAsCbz(
                        seriesTitle = req.seriesTitle?.takeIf { it.isNotBlank() } ?: req.title,
                        chapterLabel = req.title,
                        pageUrls = chapterPages,
                        externalId = externalId,
                        sourceLabel = if (req.mangaDexChapterId != null) "MangaDex" else "Streaming Online"
                    )
                }
                req.downloadableComic != null -> comicRepository.downloadOnlineComic(req.downloadableComic)
                else -> comicRepository.downloadDirectSafeArchiveUrl(req.archiveUrl, req.title)
            }
            res.onSuccess { saved ->
                _state.update {
                    (it as? ReaderLoadState.Ready)?.copy(
                        isBackgroundDownloading = false,
                        canSaveOffline = false,
                        backgroundSavedMessage = "Salvo! ${saved.folderSummary}",
                        comic = saved.comic
                    ) ?: it
                }
            }.onFailure { err ->
                _state.update {
                    (it as? ReaderLoadState.Ready)?.copy(
                        isBackgroundDownloading = false,
                        backgroundSavedMessage = err.message ?: "Falha ao salvar offline."
                    ) ?: it
                }
            }
        }
    }

    private fun resolveStreamProgressKey(request: OnlineStreamRequest): String {
        return request.mangaDexChapterId?.takeIf { it.isNotBlank() }?.let { "md_$it" }
            ?: request.archiveIdentifier?.takeIf { it.isNotBlank() }
            ?: request.archiveUrl
    }

    fun clearBackgroundMessage() {
        _state.update {
            (it as? ReaderLoadState.Ready)?.copy(backgroundSavedMessage = null) ?: it
        }
    }

    fun onPageChanged(newPage: Int) {
        val ready = _state.value as? ReaderLoadState.Ready ?: return
        val total = ready.totalPages
        val clamped = newPage.coerceIn(0, (total - 1).coerceAtLeast(0))
        if (clamped == ready.currentPage) return

        _state.update {
            (it as? ReaderLoadState.Ready)?.copy(currentPage = clamped) ?: it
        }
        persistProgressAsync(ready.copy(currentPage = clamped))
        prefetchAround(clamped)
    }

    /**
     * Flushes the exact current page to Room & DataStore inside a NonCancellable IO scope
     * when the app is paused, backgrounded, or closed so reading position is never lost.
     */
    fun flushCurrentProgress() {
        val ready = _state.value as? ReaderLoadState.Ready ?: return
        persistProgressAsync(ready)
    }

    /**
     * Immediately flushes the hidden comic's reading progress and wipes active reader state &
     * cached stream buffers when auto-locking on app exit so nothing leaks.
     */
    fun clearActiveComicForPrivacy() {
        flushCurrentProgress()
        activeComicFile = null
        activeArchive = null
        activeOnlineIndex = null
        activeStreamRequest = null
        activeResolvedPageUrls = null
        onlineStreamer.clearCache()
        comicRepository.archiveEngine.clearOnlineStreamCache()
        _state.value = ReaderLoadState.Loading
    }

    private fun persistProgressAsync(ready: ReaderLoadState.Ready) {
        val streamReq = activeStreamRequest
        CoroutineScope(Dispatchers.IO + NonCancellable).launch {
            withContext(NonCancellable) {
                ready.comic?.let { savedComic ->
                    comicRepository.updateReadingProgress(savedComic.id, ready.currentPage, ready.totalPages)
                    if (!savedComic.isHidden) {
                        readerPreferences.setLastReadComicId(savedComic.id)
                    }
                    if (ready.totalPages > 0 && ready.currentPage >= ready.totalPages - 1) {
                        trailRepository.markLinkedComicAsRead(savedComic.id)
                    }
                }
                if (ready.isOnlineStream && streamReq != null) {
                    readerPreferences.saveOnlineStreamPage(resolveStreamProgressKey(streamReq), ready.currentPage)
                }
            }
        }
    }

    fun setReadingMode(mode: ReadingMode) {
        val ready = _state.value as? ReaderLoadState.Ready ?: return
        _state.update { (it as? ReaderLoadState.Ready)?.copy(readingMode = mode) ?: it }
        viewModelScope.launch {
            ready.comic?.let { comicRepository.updateReadingMode(it.id, mode) }
            readerPreferences.setDefaultReadingMode(mode)
        }
    }

    fun toggleBookmarkCurrentPage() {
        val ready = _state.value as? ReaderLoadState.Ready ?: return
        val comic = ready.comic
        if (comic == null) {
            val next = ready.bookmarkedPages.toMutableSet()
            if (!next.add(ready.currentPage)) next.remove(ready.currentPage)
            _state.update { (it as? ReaderLoadState.Ready)?.copy(bookmarkedPages = next) ?: it }
            return
        }
        viewModelScope.launch {
            val updated = comicRepository.toggleBookmark(comic, ready.currentPage)
            _state.update {
                (it as? ReaderLoadState.Ready)?.copy(
                    bookmarkedPages = updated,
                    comic = comic.copy(bookmarkedPagesCsv = updated.sorted().joinToString(","))
                ) ?: it
            }
        }
    }

    fun deleteCurrentOfflineComic(onDeleted: () -> Unit) {
        val comic = (_state.value as? ReaderLoadState.Ready)?.comic ?: return
        viewModelScope.launch {
            comicRepository.deleteComic(comic)
            activeComicFile = null
            activeArchive = null
            onDeleted()
        }
    }

    fun setPageFitMode(fitMode: PageFitMode) {
        viewModelScope.launch { readerPreferences.setPageFitMode(fitMode) }
    }

    fun setTintMode(mode: ReaderTintMode) {
        viewModelScope.launch { readerPreferences.setTintMode(mode) }
    }

    fun setReaderBrightness(brightness: Float) {
        viewModelScope.launch { readerPreferences.setReaderBrightness(brightness) }
    }

    fun setReaderDimLevel(level: Float) {
        viewModelScope.launch { readerPreferences.setReaderDimLevel(level) }
    }

    fun setSplitDoublePages(enabled: Boolean) {
        viewModelScope.launch { readerPreferences.setSplitDoublePages(enabled) }
    }

    fun setShowMiniProgressBar(enabled: Boolean) {
        viewModelScope.launch { readerPreferences.setShowMiniProgressBar(enabled) }
    }

    fun setOrientationLock(orientation: ReaderOrientation) {
        viewModelScope.launch { readerPreferences.setOrientationLock(orientation) }
    }

    fun setKeepScreenOn(enabled: Boolean) {
        viewModelScope.launch { readerPreferences.setKeepScreenOn(enabled) }
    }

    fun setReaderBackgroundTheme(theme: ReaderBackgroundTheme) {
        viewModelScope.launch { readerPreferences.setReaderBackgroundTheme(theme) }
    }

    fun setPagePaddingDp(dp: Int) {
        viewModelScope.launch { readerPreferences.setPagePaddingDp(dp) }
    }

    fun setTapZonesEnabled(enabled: Boolean) {
        viewModelScope.launch { readerPreferences.setTapZonesEnabled(enabled) }
    }

    fun setVolumeKeyPageTurn(enabled: Boolean) {
        viewModelScope.launch { readerPreferences.setVolumeKeyPageTurn(enabled) }
    }

    fun setAnimatePageTurn(enabled: Boolean) {
        viewModelScope.launch { readerPreferences.setAnimatePageTurn(enabled) }
    }

    fun setGrayscaleMode(enabled: Boolean) {
        viewModelScope.launch { readerPreferences.setGrayscaleMode(enabled) }
    }

    override fun onCleared() {
        super.onCleared()
        onlineStreamer.clearCache()
        comicRepository.archiveEngine.clearOnlineStreamCache()
    }

    suspend fun loadPageBitmap(pageIndex: Int, targetWidthPx: Int = 1440): Bitmap? {
        return try {
            val online = activeOnlineIndex
            if (online != null) {
                onlineStreamer.loadOnlinePageBitmap(online, pageIndex, targetWidthPx)
            } else {
                val file = activeComicFile ?: return null
                val archive = activeArchive ?: return null
                comicRepository.archiveEngine.loadPageBitmap(file, archive, pageIndex, targetWidthPx)
            }
        } catch (e: CancellationException) {
            throw e
        } catch (_: Throwable) {
            null
        }
    }

    suspend fun loadThumbnailBitmap(pageIndex: Int): Bitmap? {
        return try {
            val online = activeOnlineIndex
            if (online != null) {
                onlineStreamer.loadOnlinePageBitmap(online, pageIndex, targetWidthPx = 220)
            } else {
                val file = activeComicFile ?: return null
                val archive = activeArchive ?: return null
                comicRepository.archiveEngine.loadThumbnailBitmap(file, archive, pageIndex)
            }
        } catch (e: CancellationException) {
            throw e
        } catch (_: Throwable) {
            null
        }
    }

    private fun prefetchAround(pageIndex: Int) {
        val ready = _state.value as? ReaderLoadState.Ready ?: return
        val total = ready.totalPages
        val lowBandwidth = readerSettings.value.lowBandwidthDownloadMode
        val targets = if (lowBandwidth && ready.isOnlineStream) {
            // Economy mode: cut background speculative page downloads by 66% without reducing image quality
            listOf(pageIndex + 1)
        } else {
            listOf(pageIndex + 1, pageIndex + 2, pageIndex - 1)
        }
        viewModelScope.launch(Dispatchers.IO) {
            targets
                .filter { it in 0 until total }
                .forEach { idx ->
                    runCatching { loadPageBitmap(idx, targetWidthPx = 1800) }
                }
        }
    }
}
