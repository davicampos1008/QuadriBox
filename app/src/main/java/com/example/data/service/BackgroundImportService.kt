package com.example.data.service

import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.net.Uri
import android.os.Build
import android.os.IBinder
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat
import com.example.QuadriBoxApplication
import com.example.data.local.HiddenVaultGuard
import com.example.data.notifications.DownloadNotificationHelper
import com.example.data.repository.ComicRepository
import com.example.data.repository.DownloadHistoryManager
import com.example.data.repository.DownloadRetryKind
import com.example.data.repository.WebSiteDownloadRequest
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.joinAll
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.ConcurrentLinkedQueue
import java.util.concurrent.atomic.AtomicInteger

data class BackgroundJobProgress(
    val jobId: String,
    val title: String,
    val statusText: String,
    val progress: Float, // 0f..1f or -1f indeterminate
    val isActive: Boolean = true,
    val queuedCount: Int = 0,
    val isPrivate: Boolean = false,
    val comicId: Long? = null
)

data class BackgroundJobOutcome(
    val message: String,
    val isError: Boolean,
    val readyComicId: Long? = null,
    val readyComicTitle: String? = null,
    val isPrivate: Boolean = false
)

sealed interface BackgroundImportTask {
    val label: String

    data class CatalogDriveLinkOrFolder(
        val rawLink: String,
        override val label: String = "Catalogando link do Drive…"
    ) : BackgroundImportTask

    data class CatalogDriveApiFolder(
        val folderId: String,
        val folderName: String,
        val accountEmail: String?,
        override val label: String = "Catalogando pasta \"$folderName\""
    ) : BackgroundImportTask

    data class CatalogLocalFolderTree(
        val treeUri: Uri,
        override val label: String = "Varrendo pasta e subpastas…"
    ) : BackgroundImportTask

    data class ImportLocalUris(
        val uris: List<Uri>,
        val sourceLabel: String,
        val unpackArchives: Boolean = true,
        override val label: String = "Importando e descompactando arquivos…"
    ) : BackgroundImportTask

    data class DownloadOrUnpackCloudComic(
        val comicId: Long,
        val comicTitle: String,
        val openWhenReady: Boolean = true,
        val isPrivate: Boolean = false,
        override val label: String = if (isPrivate) "QuadriBox" else "Preparando \"$comicTitle\""
    ) : BackgroundImportTask

    data class DownloadVisitedSiteUrl(
        val request: WebSiteDownloadRequest,
        override val label: String = "Baixando de ${request.siteName}"
    ) : BackgroundImportTask
}

/**
 * Foreground Service (dataSync) with isolated queues:
 * - Fast download lane (`downloadQueue`, up to 2 concurrent downloads) so active downloads
 *   never get blocked behind long Google Drive folder scans and finish up to 2x faster.
 * - Sequential cataloging/import lane (`catalogQueue`) so folder scans stay gentle on Room/Drive API.
 * - Automatic deduplication per comicId/URL + shared execution engine for both FGS and fallback mode
 *   so DownloadHistoryManager and notifications are always accurate.
 */
class BackgroundImportService : Service() {

    private val serviceScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private var catalogProcessorJob: Job? = null
    private var downloadProcessorJob: Job? = null

    @Volatile
    private var lastNotificationUpdateMs = 0L

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        return try {
            if (intent?.action == DownloadNotificationHelper.ACTION_CANCEL_BACKGROUND_IMPORT) {
                cancelAllInternal()
                stopSelfSafely()
                return START_NOT_STICKY
            }

            val promoted = promoteToForeground(
                title = _progress.value?.title ?: "QuadriBox • Em segundo plano",
                statusText = _progress.value?.statusText ?: "Preparando…",
                progress = _progress.value?.progress ?: -1f
            )
            if (!promoted) {
                stopSelfSafely()
                runQueuesInFallbackScope(applicationContext)
                return START_NOT_STICKY
            }

            ensureProcessorsRunning()
            START_NOT_STICKY
        } catch (_: Throwable) {
            runCatching { stopSelfSafely() }
            runQueuesInFallbackScope(applicationContext)
            START_NOT_STICKY
        }
    }

    override fun onTimeout(startId: Int, fgsType: Int) {
        // Android 15+ requires dataSync foreground services to stop cleanly on timeout to avoid RemoteServiceException
        stopSelfSafely()
        if (hasPendingWork()) {
            runQueuesInFallbackScope(applicationContext)
        }
    }

    private fun ensureProcessorsRunning() {
        val app = QuadriBoxApplication.getInstance(applicationContext)
        val repo = app.comicRepository

        if (catalogProcessorJob?.isActive != true && catalogQueue.isNotEmpty()) {
            catalogProcessorJob = serviceScope.launch {
                try {
                    while (true) {
                        val task = catalogQueue.poll() ?: break
                        activeWorkerCount.incrementAndGet()
                        try {
                            executeTask(
                                appContext = applicationContext,
                                repo = repo,
                                task = task,
                                onProgressBanner = { title, status, pct, isPrivate, comicId ->
                                    publishProgress(title, status, pct, isPrivate, comicId, updateNotification = true)
                                }
                            )
                        } finally {
                            releaseTaskKey(task)
                            activeWorkerCount.decrementAndGet()
                        }
                    }
                } finally {
                    maybeStopWhenIdle()
                }
            }
        }

        if (downloadProcessorJob?.isActive != true && downloadQueue.isNotEmpty()) {
            downloadProcessorJob = serviceScope.launch {
                val lowBandwidth = repo.isLowBandwidthDownloadMode()
                val downloadSemaphore = Semaphore(if (lowBandwidth) 1 else MAX_CONCURRENT_DOWNLOADS)
                val activeJobs = mutableListOf<Job>()
                try {
                    while (true) {
                        val task = downloadQueue.poll() ?: break
                        downloadSemaphore.acquire()
                        activeWorkerCount.incrementAndGet()
                        val worker = launch {
                            try {
                                executeTask(
                                    appContext = applicationContext,
                                    repo = repo,
                                    task = task,
                                    onProgressBanner = { title, status, pct, isPrivate, comicId ->
                                        publishProgress(title, status, pct, isPrivate, comicId, updateNotification = true)
                                    }
                                )
                            } finally {
                                releaseTaskKey(task)
                                activeWorkerCount.decrementAndGet()
                                downloadSemaphore.release()
                            }
                        }
                        activeJobs.add(worker)
                        activeJobs.removeAll { it.isCompleted }
                    }
                    activeJobs.joinAll()
                } finally {
                    maybeStopWhenIdle()
                }
            }
        }

        maybeStopWhenIdle()
    }

    private fun publishProgress(
        title: String,
        status: String,
        pct: Float,
        isPrivate: Boolean,
        comicId: Long?,
        updateNotification: Boolean
    ) {
        val safeTitle = if (isPrivate) "QuadriBox" else title
        val safeStatus = if (isPrivate) "Sincronizando dados…" else status
        val remainingQueued = catalogQueue.size + downloadQueue.size
        _progress.value = BackgroundJobProgress(
            jobId = "bg_${comicId ?: safeTitle.hashCode()}",
            title = safeTitle,
            statusText = safeStatus,
            progress = pct,
            isActive = true,
            queuedCount = remainingQueued,
            isPrivate = isPrivate,
            comicId = comicId
        )
        if (updateNotification) {
            val now = System.currentTimeMillis()
            if (now - lastNotificationUpdateMs >= 500L || pct >= 0.99f) {
                lastNotificationUpdateMs = now
                updateForegroundNotification(safeTitle, safeStatus, pct)
            }
        }
    }

    private fun maybeStopWhenIdle() {
        if (catalogQueue.isEmpty() && downloadQueue.isEmpty() && activeWorkerCount.get() <= 0) {
            _progress.value = null
            stopSelfSafely()
        }
    }

    private fun promoteToForeground(title: String, statusText: String, progress: Float): Boolean {
        val notification = DownloadNotificationHelper.buildOngoingProgressNotification(
            context = applicationContext,
            title = title,
            statusText = statusText,
            progress = progress,
            cancelServiceIntent = buildCancelPendingIntent()
        )
        return runCatching {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                startForeground(
                    DownloadNotificationHelper.FOREGROUND_IMPORT_NOTIFICATION_ID,
                    notification,
                    ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC
                )
            } else {
                startForeground(
                    DownloadNotificationHelper.FOREGROUND_IMPORT_NOTIFICATION_ID,
                    notification
                )
            }
            true
        }.getOrElse { false }
    }

    private fun updateForegroundNotification(title: String, statusText: String, progress: Float) {
        if (!DownloadNotificationHelper.hasNotificationPermission(applicationContext)) return
        val notification = DownloadNotificationHelper.buildOngoingProgressNotification(
            context = applicationContext,
            title = title,
            statusText = statusText,
            progress = progress,
            cancelServiceIntent = buildCancelPendingIntent()
        )
        runCatching {
            NotificationManagerCompat.from(applicationContext)
                .notify(DownloadNotificationHelper.FOREGROUND_IMPORT_NOTIFICATION_ID, notification)
        }
    }

    private fun buildCancelPendingIntent(): PendingIntent {
        val cancelIntent = Intent(applicationContext, BackgroundImportService::class.java).apply {
            action = DownloadNotificationHelper.ACTION_CANCEL_BACKGROUND_IMPORT
        }
        return PendingIntent.getService(
            applicationContext,
            9911,
            cancelIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
    }

    private fun cancelAllInternal() {
        catalogQueue.clear()
        downloadQueue.clear()
        activeOrQueuedKeys.clear()
        catalogProcessorJob?.cancel()
        downloadProcessorJob?.cancel()
        activeWorkerCount.set(0)
        _progress.value = null
        DownloadHistoryManager.markAllInProgressCancelled()
    }

    private fun stopSelfSafely() {
        runCatching {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.N) {
                stopForeground(STOP_FOREGROUND_REMOVE)
            } else {
                @Suppress("DEPRECATION")
                stopForeground(true)
            }
        }
        stopSelf()
    }

    override fun onDestroy() {
        serviceScope.cancel()
        if (activeWorkerCount.get() <= 0) {
            _progress.value = null
        }
        super.onDestroy()
    }

    companion object {
        private const val MAX_CONCURRENT_DOWNLOADS = 2

        private val catalogQueue = ConcurrentLinkedQueue<BackgroundImportTask>()
        private val downloadQueue = ConcurrentLinkedQueue<BackgroundImportTask>()
        private val activeOrQueuedKeys = ConcurrentHashMap.newKeySet<String>()
        private val activeWorkerCount = AtomicInteger(0)

        private val _progress = MutableStateFlow<BackgroundJobProgress?>(null)
        val progress: StateFlow<BackgroundJobProgress?> = _progress.asStateFlow()

        private val _outcomes = MutableSharedFlow<BackgroundJobOutcome>(extraBufferCapacity = 32)
        val outcomes: SharedFlow<BackgroundJobOutcome> = _outcomes.asSharedFlow()

        private val fallbackScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
        private var fallbackCatalogJob: Job? = null
        private var fallbackDownloadJob: Job? = null

        private fun isDownloadTask(task: BackgroundImportTask): Boolean =
            task is BackgroundImportTask.DownloadOrUnpackCloudComic ||
                task is BackgroundImportTask.DownloadVisitedSiteUrl

        private fun dedupKeyFor(task: BackgroundImportTask): String? = when (task) {
            is BackgroundImportTask.DownloadOrUnpackCloudComic -> "dl_comic_${task.comicId}"
            is BackgroundImportTask.DownloadVisitedSiteUrl -> "dl_site_${task.request.url.trim()}"
            else -> null
        }

        private fun releaseTaskKey(task: BackgroundImportTask) {
            dedupKeyFor(task)?.let { activeOrQueuedKeys.remove(it) }
        }

        private fun hasPendingWork(): Boolean =
            catalogQueue.isNotEmpty() || downloadQueue.isNotEmpty()

        private fun emitOutcome(
            message: String,
            isError: Boolean,
            readyComicId: Long? = null,
            readyComicTitle: String? = null,
            isPrivate: Boolean = false
        ) {
            _outcomes.tryEmit(BackgroundJobOutcome(message, isError, readyComicId, readyComicTitle, isPrivate))
        }

        private fun buildCatalogSummary(folderName: String, added: Int, skipped: Int, folders: Int): String {
            val fLabel = if (folders > 1) "$folders pastas e subpastas" else "1 pasta"
            return when {
                added > 0 -> "\"$folderName\": $added HQ(s) catalogadas online ($fLabel) sem ocupar memória! Toque em qualquer título para abrir."
                skipped > 0 -> "\"$folderName\": todos os $skipped títulos encontrados já estavam catalogados ($fLabel)."
                else -> "\"$folderName\": nenhum arquivo de HQ encontrado ($fLabel)."
            }
        }

        private suspend fun executeTask(
            appContext: Context,
            repo: ComicRepository,
            task: BackgroundImportTask,
            onProgressBanner: (title: String, status: String, pct: Float, isPrivate: Boolean, comicId: Long?) -> Unit
        ) {
            val taskIsPrivate = task is BackgroundImportTask.DownloadOrUnpackCloudComic &&
                (task.isPrivate || HiddenVaultGuard.isHiddenLocked(appContext, id = task.comicId))
            val taskComicId = (task as? BackgroundImportTask.DownloadOrUnpackCloudComic)?.comicId
            onProgressBanner(task.label, "Iniciando…", -1f, taskIsPrivate, taskComicId)

            try {
                when (task) {
                    is BackgroundImportTask.CatalogDriveLinkOrFolder -> {
                        val res = repo.catalogFromDriveLinkOrFolderOnline(
                            rawLink = task.rawLink,
                            onProgress = { status, pct ->
                                onProgressBanner("Catalogando Drive", status, pct, false, null)
                            }
                        )
                        res.onSuccess { summary ->
                            emitOutcome(summary, isError = false)
                            DownloadNotificationHelper.notifyImportCompleted(
                                appContext,
                                "Pasta do Drive catalogada online",
                                summary
                            )
                        }.onFailure { err ->
                            val msg = err.message ?: "Não foi possível analisar o link do Drive."
                            emitOutcome(msg, isError = true)
                            DownloadNotificationHelper.notifyImportCompleted(
                                appContext,
                                "Erro ao catalogar Drive",
                                msg,
                                isError = true
                            )
                        }
                    }

                    is BackgroundImportTask.CatalogDriveApiFolder -> {
                        val res = repo.catalogDriveApiFolderRecursiveOnline(
                            folderId = task.folderId,
                            folderName = task.folderName,
                            accountEmail = task.accountEmail,
                            onProgress = { status, pct ->
                                onProgressBanner("Drive: ${task.folderName}", status, pct, false, null)
                            }
                        )
                        res.onSuccess { batch ->
                            val msg = buildCatalogSummary(task.folderName, batch.importedCount, batch.skippedCount, batch.foldersScanned)
                            emitOutcome(msg, isError = false)
                            DownloadNotificationHelper.notifyImportCompleted(
                                appContext,
                                "Catalogação concluída",
                                msg
                            )
                        }.onFailure { err ->
                            val msg = err.message ?: "Falha ao catalogar pasta do Google Drive."
                            emitOutcome(msg, isError = true)
                            DownloadNotificationHelper.notifyImportCompleted(
                                appContext,
                                "Erro no Google Drive",
                                msg,
                                isError = true
                            )
                        }
                    }

                    is BackgroundImportTask.CatalogLocalFolderTree -> {
                        val res = repo.importFolderTreeWithUnpack(
                            treeUri = task.treeUri,
                            onProgress = { title, status, pct ->
                                onProgressBanner(title, status, pct, false, null)
                            }
                        )
                        res.onSuccess { batch ->
                            val msg = "${batch.importedCount} HQ(s) adicionadas (${batch.foldersScanned} pasta(s) varridas; ${batch.skippedCount} ignoradas)."
                            emitOutcome(msg, isError = false)
                            DownloadNotificationHelper.notifyImportCompleted(
                                appContext,
                                "Importação de pasta concluída",
                                msg
                            )
                        }.onFailure { err ->
                            val msg = err.message ?: "Não foi possível importar a pasta."
                            emitOutcome(msg, isError = true)
                        }
                    }

                    is BackgroundImportTask.ImportLocalUris -> {
                        var totalAdded = 0
                        var lastError: String? = null
                        task.uris.forEachIndexed { idx, uri ->
                            val pct = (idx.toFloat() / task.uris.size.coerceAtLeast(1).toFloat())
                            onProgressBanner(
                                "Importando arquivos (${idx + 1}/${task.uris.size})",
                                "Verificando e descompactando se necessário…",
                                pct,
                                false,
                                null
                            )
                            val res = repo.importFromUriWithUnpack(
                                uri = uri,
                                sourceLabel = task.sourceLabel,
                                onProgress = { status ->
                                    onProgressBanner("Importando (${idx + 1}/${task.uris.size})", status, pct, false, null)
                                }
                            )
                            res.onSuccess { count -> totalAdded += count }
                                .onFailure { err -> lastError = err.message }
                        }
                        if (totalAdded > 0) {
                            val msg = "$totalAdded HQ(s) importadas e prontas na sua estante!"
                            emitOutcome(msg, isError = false)
                            DownloadNotificationHelper.notifyImportCompleted(
                                appContext,
                                "Importação concluída",
                                msg
                            )
                        } else {
                            emitOutcome(lastError ?: "Nenhum arquivo válido foi importado.", isError = true)
                        }
                    }

                    is BackgroundImportTask.DownloadOrUnpackCloudComic -> {
                        val isHiddenNow = task.isPrivate ||
                            HiddenVaultGuard.isHiddenLocked(appContext, id = task.comicId) ||
                            (repo.getComic(task.comicId)?.isHidden == true)
                        val recordId = "cloud_dl_${task.comicId}"
                        if (!isHiddenNow) {
                            DownloadHistoryManager.recordInProgress(
                                id = recordId,
                                title = task.comicTitle,
                                sourceLabel = "Google Drive / Nuvem",
                                progress = 0f,
                                statusText = "Conectando para baixar…",
                                comicId = task.comicId,
                                isPrivate = false,
                                retryKind = DownloadRetryKind.CLOUD_COMIC
                            )
                        }
                        val res = repo.materializeCloudComicOnDemand(
                            comicId = task.comicId,
                            onProgress = { status, pct ->
                                val hiddenDuringDownload = isHiddenNow ||
                                    HiddenVaultGuard.isHiddenLocked(appContext, id = task.comicId)
                                if (hiddenDuringDownload) {
                                    onProgressBanner("QuadriBox", "Sincronizando dados…", pct, true, task.comicId)
                                } else {
                                    onProgressBanner(task.comicTitle, status, pct, false, task.comicId)
                                    DownloadHistoryManager.recordInProgress(
                                        id = recordId,
                                        title = task.comicTitle,
                                        sourceLabel = "Google Drive / Nuvem",
                                        progress = pct,
                                        statusText = status,
                                        comicId = task.comicId,
                                        isPrivate = false,
                                        retryKind = DownloadRetryKind.CLOUD_COMIC
                                    )
                                }
                            }
                        )
                        val stillHidden = isHiddenNow ||
                            HiddenVaultGuard.isHiddenLocked(appContext, id = task.comicId) ||
                            (repo.getComic(task.comicId)?.isHidden == true)
                        if (stillHidden) {
                            DownloadHistoryManager.purgeHiddenComics(
                                hiddenComicIds = setOf(task.comicId),
                                hiddenTitles = setOf(task.comicTitle),
                                context = appContext
                            )
                        }
                        res.onSuccess { materialized ->
                            if (!stillHidden) {
                                DownloadHistoryManager.recordCompleted(
                                    id = recordId,
                                    title = task.comicTitle,
                                    sourceLabel = "Google Drive / Nuvem",
                                    detail = materialized.summary,
                                    comicId = materialized.primaryComicId,
                                    isPrivate = false
                                )
                                emitOutcome(
                                    message = materialized.summary,
                                    isError = false,
                                    readyComicId = materialized.primaryComicId,
                                    readyComicTitle = task.comicTitle
                                )
                                DownloadNotificationHelper.notifyComicDownloaded(
                                    context = appContext,
                                    title = task.comicTitle,
                                    folderSummary = materialized.summary,
                                    comicId = materialized.primaryComicId
                                )
                            }
                        }.onFailure { err ->
                            if (!stillHidden) {
                                val msg = err.message ?: "Erro ao baixar ou descompactar esta HQ."
                                DownloadHistoryManager.recordFailed(
                                    id = recordId,
                                    title = task.comicTitle,
                                    sourceLabel = "Google Drive / Nuvem",
                                    errorMessage = msg,
                                    comicId = task.comicId,
                                    isPrivate = false,
                                    retryKind = DownloadRetryKind.CLOUD_COMIC
                                )
                                emitOutcome(msg, isError = true)
                                DownloadNotificationHelper.notifyImportCompleted(
                                    appContext,
                                    "Erro ao preparar HQ",
                                    msg,
                                    isError = true
                                )
                            }
                        }
                    }

                    is BackgroundImportTask.DownloadVisitedSiteUrl -> {
                        val recordId = "site_${task.request.url.hashCode()}"
                        val displayTitle = task.request.suggestedFileName?.takeIf { it.isNotBlank() } ?: task.request.siteName
                        DownloadHistoryManager.recordInProgress(
                            id = recordId,
                            title = displayTitle,
                            sourceLabel = "Site: ${task.request.siteName}",
                            progress = 0f,
                            statusText = "Conectando ao site…",
                            retryKind = DownloadRetryKind.VISITED_SITE,
                            retryUrl = task.request.url,
                            retrySiteName = task.request.siteName,
                            retrySuggestedFileName = task.request.suggestedFileName
                        )
                        val res = repo.downloadFromVisitedSite(
                            request = task.request,
                            onProgress = { status, pct ->
                                onProgressBanner(task.request.siteName, status, pct, false, null)
                                DownloadHistoryManager.recordInProgress(
                                    id = recordId,
                                    title = displayTitle,
                                    sourceLabel = "Site: ${task.request.siteName}",
                                    progress = pct,
                                    statusText = status,
                                    retryKind = DownloadRetryKind.VISITED_SITE,
                                    retryUrl = task.request.url,
                                    retrySiteName = task.request.siteName,
                                    retrySuggestedFileName = task.request.suggestedFileName
                                )
                            }
                        )
                        res.onSuccess { saved ->
                            val msg = "\"${saved.comic.title}\" salvo na pasta ${saved.comic.folderPath}!"
                            DownloadHistoryManager.recordCompleted(
                                id = recordId,
                                title = saved.comic.title,
                                sourceLabel = "Site: ${task.request.siteName}",
                                detail = saved.folderSummary,
                                comicId = saved.comic.id
                            )
                            emitOutcome(
                                message = msg,
                                isError = false,
                                readyComicId = saved.comic.id,
                                readyComicTitle = saved.comic.title
                            )
                            DownloadNotificationHelper.notifyComicDownloaded(
                                context = appContext,
                                title = saved.comic.title,
                                folderSummary = saved.folderSummary,
                                comicId = saved.comic.id
                            )
                        }.onFailure { err ->
                            val msg = err.message ?: "Não foi possível baixar o arquivo do site."
                            DownloadHistoryManager.recordFailed(
                                id = recordId,
                                title = displayTitle,
                                sourceLabel = "Site: ${task.request.siteName}",
                                errorMessage = msg,
                                retryKind = DownloadRetryKind.VISITED_SITE,
                                retryUrl = task.request.url,
                                retrySiteName = task.request.siteName,
                                retrySuggestedFileName = task.request.suggestedFileName
                            )
                            emitOutcome(msg, isError = true)
                            DownloadNotificationHelper.notifyImportCompleted(
                                appContext,
                                "Erro no download do site",
                                msg,
                                isError = true
                            )
                        }
                    }
                }
            } catch (_: CancellationException) {
                emitOutcome("Importação em segundo plano cancelada.", isError = false)
            } catch (t: Throwable) {
                emitOutcome(t.message ?: "Erro inesperado na importação.", isError = true)
            }
        }

        private fun runQueuesInFallbackScope(context: Context) {
            val appContext = context.applicationContext
            val repo = QuadriBoxApplication.getInstance(appContext).comicRepository

            if (fallbackCatalogJob?.isActive != true && catalogQueue.isNotEmpty()) {
                fallbackCatalogJob = fallbackScope.launch {
                    while (true) {
                        val task = catalogQueue.poll() ?: break
                        activeWorkerCount.incrementAndGet()
                        try {
                            executeTask(
                                appContext = appContext,
                                repo = repo,
                                task = task,
                                onProgressBanner = { title, status, pct, isPrivate, comicId ->
                                    _progress.value = BackgroundJobProgress(
                                        jobId = "bg_fb_${comicId ?: title.hashCode()}",
                                        title = if (isPrivate) "QuadriBox" else title,
                                        statusText = if (isPrivate) "Sincronizando dados…" else status,
                                        progress = pct,
                                        isActive = true,
                                        queuedCount = catalogQueue.size + downloadQueue.size,
                                        isPrivate = isPrivate,
                                        comicId = comicId
                                    )
                                }
                            )
                        } finally {
                            releaseTaskKey(task)
                            activeWorkerCount.decrementAndGet()
                        }
                    }
                    if (!hasPendingWork() && activeWorkerCount.get() <= 0) {
                        _progress.value = null
                    }
                }
            }

            if (fallbackDownloadJob?.isActive != true && downloadQueue.isNotEmpty()) {
                fallbackDownloadJob = fallbackScope.launch {
                    val lowBandwidth = repo.isLowBandwidthDownloadMode()
                    val downloadSemaphore = Semaphore(if (lowBandwidth) 1 else MAX_CONCURRENT_DOWNLOADS)
                    val jobs = mutableListOf<Job>()
                    while (true) {
                        val task = downloadQueue.poll() ?: break
                        downloadSemaphore.acquire()
                        activeWorkerCount.incrementAndGet()
                        val worker = launch {
                            try {
                                executeTask(
                                    appContext = appContext,
                                    repo = repo,
                                    task = task,
                                    onProgressBanner = { title, status, pct, isPrivate, comicId ->
                                        _progress.value = BackgroundJobProgress(
                                            jobId = "bg_fb_${comicId ?: title.hashCode()}",
                                            title = if (isPrivate) "QuadriBox" else title,
                                            statusText = if (isPrivate) "Sincronizando dados…" else status,
                                            progress = pct,
                                            isActive = true,
                                            queuedCount = catalogQueue.size + downloadQueue.size,
                                            isPrivate = isPrivate,
                                            comicId = comicId
                                        )
                                    }
                                )
                            } finally {
                                releaseTaskKey(task)
                                activeWorkerCount.decrementAndGet()
                                downloadSemaphore.release()
                            }
                        }
                        jobs.add(worker)
                        jobs.removeAll { it.isCompleted }
                    }
                    jobs.joinAll()
                    if (!hasPendingWork() && activeWorkerCount.get() <= 0) {
                        _progress.value = null
                    }
                }
            }
        }

        fun enqueue(context: Context, task: BackgroundImportTask) {
            enqueueBatch(context, listOf(task))
        }

        fun enqueueBatch(context: Context, tasks: List<BackgroundImportTask>) {
            if (tasks.isEmpty()) return
            val accepted = mutableListOf<BackgroundImportTask>()
            for (task in tasks) {
                val key = dedupKeyFor(task)
                if (key != null && !activeOrQueuedKeys.add(key)) {
                    continue
                }
                if (isDownloadTask(task)) {
                    downloadQueue.add(task)
                } else {
                    catalogQueue.add(task)
                }
                accepted.add(task)
            }
            if (accepted.isEmpty()) return

            val first = accepted.first()
            val isPrivateTask = first is BackgroundImportTask.DownloadOrUnpackCloudComic &&
                (first.isPrivate || HiddenVaultGuard.isHiddenLocked(context, id = first.comicId))
            val comicId = (first as? BackgroundImportTask.DownloadOrUnpackCloudComic)?.comicId
            val totalQueued = catalogQueue.size + downloadQueue.size
            val currentProgress = _progress.value
            if (currentProgress == null) {
                _progress.value = BackgroundJobProgress(
                    jobId = "queued_${System.currentTimeMillis()}",
                    title = if (isPrivateTask) "QuadriBox" else first.label,
                    statusText = when {
                        isPrivateTask -> "Sincronizando dados…"
                        accepted.size > 1 -> "Preparando download (${accepted.size} HQs na fila)…"
                        else -> "Preparando em segundo plano…"
                    },
                    progress = -1f,
                    isActive = true,
                    queuedCount = (totalQueued - 1).coerceAtLeast(0),
                    isPrivate = isPrivateTask,
                    comicId = comicId
                )
            } else {
                _progress.value = currentProgress.copy(queuedCount = totalQueued)
            }
            val intent = Intent(context.applicationContext, BackgroundImportService::class.java)
            runCatching {
                ContextCompat.startForegroundService(context.applicationContext, intent)
            }.onFailure {
                runCatching { context.applicationContext.startService(intent) }
                    .onFailure { runQueuesInFallbackScope(context) }
            }
        }

        /**
         * Immediately masks any active foreground progress banner/notification referencing a newly
         * hidden comic ID and clears any completed download notifications from Android's shade.
         */
        fun dismissHiddenTraces(context: Context?, hiddenIds: Set<Long>) {
            if (hiddenIds.isEmpty()) return
            val current = _progress.value
            if (current != null && current.comicId != null && current.comicId in hiddenIds) {
                _progress.value = current.copy(
                    title = "QuadriBox",
                    statusText = "Sincronizando dados…",
                    isPrivate = true
                )
            }
            DownloadHistoryManager.purgeHiddenComics(hiddenIds, context = context)
            if (context != null) {
                DownloadNotificationHelper.cancelAllDownloadNotifications(context)
            }
        }

        fun cancelAll(context: Context) {
            catalogQueue.clear()
            downloadQueue.clear()
            activeOrQueuedKeys.clear()
            fallbackCatalogJob?.cancel()
            fallbackDownloadJob?.cancel()
            activeWorkerCount.set(0)
            _progress.value = null
            DownloadHistoryManager.markAllInProgressCancelled()
            val intent = Intent(context.applicationContext, BackgroundImportService::class.java).apply {
                action = DownloadNotificationHelper.ACTION_CANCEL_BACKGROUND_IMPORT
            }
            runCatching { context.applicationContext.startService(intent) }
        }
    }
}
