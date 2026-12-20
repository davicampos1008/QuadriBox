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
import com.example.data.notifications.DownloadNotificationHelper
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
import kotlinx.coroutines.launch
import java.util.concurrent.ConcurrentLinkedQueue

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
 * Foreground Service (dataSync) that keeps Drive folder cataloging, archive unpacking (.ZIP/.RAR),
 * and comic downloads running smoothly even when the user switches screens or minimizes the app,
 * displaying real-time progress in both Android's top status bar and QuadriBox's global top bar.
 */
class BackgroundImportService : Service() {

    private val serviceScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private var processorJob: Job? = null
    private var currentTaskJob: Job? = null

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
                title = _progress.value?.title ?: "QuadriBox • Importação em segundo plano",
                statusText = _progress.value?.statusText ?: "Preparando varredura…",
                progress = _progress.value?.progress ?: -1f
            )
            if (!promoted) {
                stopSelfSafely()
                runQueueInFallbackScope(applicationContext)
                return START_NOT_STICKY
            }

            ensureProcessorRunning()
            START_NOT_STICKY
        } catch (_: Throwable) {
            runCatching { stopSelfSafely() }
            runQueueInFallbackScope(applicationContext)
            START_NOT_STICKY
        }
    }

    override fun onTimeout(startId: Int, fgsType: Int) {
        // Android 15+ requires dataSync foreground services to stop cleanly on timeout to avoid RemoteServiceException
        stopSelfSafely()
        if (pendingQueue.isNotEmpty()) {
            runQueueInFallbackScope(applicationContext)
        }
    }

    private fun ensureProcessorRunning() {
        if (processorJob?.isActive == true) return
        val app = QuadriBoxApplication.getInstance(applicationContext)
        val repo = app.comicRepository

        processorJob = serviceScope.launch {
            while (true) {
                val task = pendingQueue.poll() ?: break
                val jobId = "bg_${System.currentTimeMillis()}"
                val taskIsPrivate = task is BackgroundImportTask.DownloadOrUnpackCloudComic && task.isPrivate
                val taskComicId = (task as? BackgroundImportTask.DownloadOrUnpackCloudComic)?.comicId
                val updateStatus: (String, String, Float) -> Unit = { title, status, pct ->
                    val safeTitle = if (taskIsPrivate) "QuadriBox" else title
                    val safeStatus = if (taskIsPrivate) "Sincronizando dados…" else status
                    val state = BackgroundJobProgress(
                        jobId = jobId,
                        title = safeTitle,
                        statusText = safeStatus,
                        progress = pct,
                        isActive = true,
                        queuedCount = pendingQueue.size,
                        isPrivate = taskIsPrivate,
                        comicId = taskComicId
                    )
                    _progress.value = state
                    val now = System.currentTimeMillis()
                    if (now - lastNotificationUpdateMs >= 500L || pct >= 0.99f) {
                        lastNotificationUpdateMs = now
                        updateForegroundNotification(title, status, pct)
                    }
                }

                updateStatus(task.label, "Iniciando em segundo plano…", -1f)

                currentTaskJob = launch {
                    try {
                        when (task) {
                            is BackgroundImportTask.CatalogDriveLinkOrFolder -> {
                                val res = repo.catalogFromDriveLinkOrFolderOnline(
                                    rawLink = task.rawLink,
                                    onProgress = { status, pct -> updateStatus("Catalogando Drive", status, pct) }
                                )
                                res.onSuccess { summary ->
                                    emitOutcome(summary, isError = false)
                                    DownloadNotificationHelper.notifyImportCompleted(
                                        applicationContext,
                                        "Pasta do Drive catalogada online",
                                        summary
                                    )
                                }.onFailure { err ->
                                    val msg = err.message ?: "Não foi possível analisar o link do Drive."
                                    emitOutcome(msg, isError = true)
                                    DownloadNotificationHelper.notifyImportCompleted(
                                        applicationContext,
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
                                        updateStatus("Drive: ${task.folderName}", status, pct)
                                    }
                                )
                                res.onSuccess { batch ->
                                    val msg = buildCatalogSummary(task.folderName, batch.importedCount, batch.skippedCount, batch.foldersScanned)
                                    emitOutcome(msg, isError = false)
                                    DownloadNotificationHelper.notifyImportCompleted(
                                        applicationContext,
                                        "Catalogação concluída",
                                        msg
                                    )
                                }.onFailure { err ->
                                    val msg = err.message ?: "Falha ao catalogar pasta do Google Drive."
                                    emitOutcome(msg, isError = true)
                                    DownloadNotificationHelper.notifyImportCompleted(
                                        applicationContext,
                                        "Erro no Google Drive",
                                        msg,
                                        isError = true
                                    )
                                }
                            }

                            is BackgroundImportTask.CatalogLocalFolderTree -> {
                                val res = repo.importFolderTreeWithUnpack(
                                    treeUri = task.treeUri,
                                    onProgress = { title, status, pct -> updateStatus(title, status, pct) }
                                )
                                res.onSuccess { batch ->
                                    val msg = "${batch.importedCount} HQ(s) adicionadas (${batch.foldersScanned} pasta(s) varridas; ${batch.skippedCount} ignoradas)."
                                    emitOutcome(msg, isError = false)
                                    DownloadNotificationHelper.notifyImportCompleted(
                                        applicationContext,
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
                                    updateStatus(
                                        "Importando arquivos (${idx + 1}/${task.uris.size})",
                                        "Verificando e descompactando se necessário…",
                                        pct
                                    )
                                    val res = repo.importFromUriWithUnpack(
                                        uri = uri,
                                        sourceLabel = task.sourceLabel,
                                        onProgress = { status ->
                                            updateStatus("Importando (${idx + 1}/${task.uris.size})", status, pct)
                                        }
                                    )
                                    res.onSuccess { count -> totalAdded += count }
                                        .onFailure { err -> lastError = err.message }
                                }
                                if (totalAdded > 0) {
                                    val msg = "$totalAdded HQ(s) importadas e prontas na sua estante!"
                                    emitOutcome(msg, isError = false)
                                    DownloadNotificationHelper.notifyImportCompleted(
                                        applicationContext,
                                        "Importação concluída",
                                        msg
                                    )
                                } else {
                                    emitOutcome(lastError ?: "Nenhum arquivo válido foi importado.", isError = true)
                                }
                            }

                            is BackgroundImportTask.DownloadOrUnpackCloudComic -> {
                                val isHiddenNow = task.isPrivate || (repo.getComic(task.comicId)?.isHidden == true)
                                val recordId = "cloud_dl_${task.comicId}"
                                if (!isHiddenNow) {
                                    DownloadHistoryManager.recordInProgress(
                                        id = recordId,
                                        title = task.comicTitle,
                                        sourceLabel = "Google Drive / Nuvem",
                                        progress = 0f,
                                        statusText = "Preparando download…",
                                        comicId = task.comicId,
                                        isPrivate = false,
                                        retryKind = DownloadRetryKind.CLOUD_COMIC
                                    )
                                }
                                val res = repo.materializeCloudComicOnDemand(
                                    comicId = task.comicId,
                                    onProgress = { status, pct ->
                                        if (isHiddenNow) {
                                            updateStatus("QuadriBox", "Sincronizando dados…", pct)
                                        } else {
                                            updateStatus(task.comicTitle, status, pct)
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
                                val stillHidden = isHiddenNow || (repo.getComic(task.comicId)?.isHidden == true)
                                if (stillHidden) {
                                    DownloadHistoryManager.purgeHiddenComics(setOf(task.comicId), setOf(task.comicTitle), applicationContext)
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
                                            context = applicationContext,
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
                                            applicationContext,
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
                                        updateStatus(task.request.siteName, status, pct)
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
                                        context = applicationContext,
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
                                        applicationContext,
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
                currentTaskJob?.join()
                currentTaskJob = null
            }

            _progress.value = null
            stopSelfSafely()
        }
    }

    private fun buildCatalogSummary(folderName: String, added: Int, skipped: Int, folders: Int): String {
        val fLabel = if (folders > 1) "$folders pastas e subpastas" else "1 pasta"
        return when {
            added > 0 -> "\"$folderName\": $added HQ(s) catalogadas online ($fLabel) sem ocupar memória! Toque em qualquer título para abrir."
            skipped > 0 -> "\"$folderName\": todos os $skipped títulos encontrados já estavam catalogados ($fLabel)."
            else -> "\"$folderName\": nenhum arquivo de HQ encontrado ($fLabel)."
        }
    }

    private fun emitOutcome(
        message: String,
        isError: Boolean,
        readyComicId: Long? = null,
        readyComicTitle: String? = null
    ) {
        _outcomes.tryEmit(BackgroundJobOutcome(message, isError, readyComicId, readyComicTitle))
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
        pendingQueue.clear()
        currentTaskJob?.cancel()
        processorJob?.cancel()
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
        _progress.value = null
        super.onDestroy()
    }

    companion object {
        private val pendingQueue = ConcurrentLinkedQueue<BackgroundImportTask>()

        private val _progress = MutableStateFlow<BackgroundJobProgress?>(null)
        val progress: StateFlow<BackgroundJobProgress?> = _progress.asStateFlow()

        private val _outcomes = MutableSharedFlow<BackgroundJobOutcome>(extraBufferCapacity = 16)
        val outcomes: SharedFlow<BackgroundJobOutcome> = _outcomes.asSharedFlow()

        private val fallbackScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
        private var fallbackJob: Job? = null

        private fun runQueueInFallbackScope(context: Context) {
            if (fallbackJob?.isActive == true) return
            val appContext = context.applicationContext
            val repo = QuadriBoxApplication.getInstance(appContext).comicRepository
            fallbackJob = fallbackScope.launch {
                while (true) {
                    val task = pendingQueue.poll() ?: break
                    val jobId = "bg_fb_${System.currentTimeMillis()}"
                    _progress.value = BackgroundJobProgress(
                        jobId = jobId,
                        title = task.label,
                        statusText = "Processando…",
                        progress = -1f,
                        isActive = true,
                        queuedCount = pendingQueue.size
                    )
                    runCatching {
                        when (task) {
                            is BackgroundImportTask.CatalogDriveLinkOrFolder -> {
                                repo.catalogFromDriveLinkOrFolderOnline(task.rawLink) { status, pct ->
                                    _progress.value = BackgroundJobProgress(jobId, "Catalogando Drive", status, pct, true, pendingQueue.size)
                                }.onSuccess { _outcomes.tryEmit(BackgroundJobOutcome(it, false)) }
                                    .onFailure { _outcomes.tryEmit(BackgroundJobOutcome(it.message ?: "Erro ao catalogar Drive.", true)) }
                            }
                            is BackgroundImportTask.CatalogDriveApiFolder -> {
                                repo.catalogDriveApiFolderRecursiveOnline(task.folderId, task.folderName, task.accountEmail) { status, pct ->
                                    _progress.value = BackgroundJobProgress(jobId, "Drive: ${task.folderName}", status, pct, true, pendingQueue.size)
                                }.onSuccess {
                                    _outcomes.tryEmit(BackgroundJobOutcome("${it.importedCount} HQ(s) catalogadas de \"${task.folderName}\".", false))
                                }.onFailure { _outcomes.tryEmit(BackgroundJobOutcome(it.message ?: "Falha ao catalogar pasta.", true)) }
                            }
                            is BackgroundImportTask.CatalogLocalFolderTree -> {
                                repo.importFolderTreeWithUnpack(task.treeUri) { title, status, pct ->
                                    _progress.value = BackgroundJobProgress(jobId, title, status, pct, true, pendingQueue.size)
                                }.onSuccess {
                                    _outcomes.tryEmit(BackgroundJobOutcome("${it.importedCount} HQ(s) adicionadas.", false))
                                }.onFailure { _outcomes.tryEmit(BackgroundJobOutcome(it.message ?: "Erro ao importar pasta.", true)) }
                            }
                            is BackgroundImportTask.ImportLocalUris -> {
                                var added = 0
                                task.uris.forEachIndexed { idx, uri ->
                                    val pct = idx.toFloat() / task.uris.size.coerceAtLeast(1)
                                    _progress.value = BackgroundJobProgress(jobId, "Importando (${idx + 1}/${task.uris.size})", "Verificando arquivo…", pct, true, pendingQueue.size)
                                    repo.importFromUriWithUnpack(uri, task.sourceLabel).onSuccess { added += it }
                                }
                                _outcomes.tryEmit(
                                    if (added > 0) BackgroundJobOutcome("$added HQ(s) importadas!", false)
                                    else BackgroundJobOutcome("Nenhum arquivo válido importado.", true)
                                )
                            }
                            is BackgroundImportTask.DownloadOrUnpackCloudComic -> {
                                val isHiddenNow = task.isPrivate || (repo.getComic(task.comicId)?.isHidden == true)
                                repo.materializeCloudComicOnDemand(task.comicId) { status, pct ->
                                    _progress.value = BackgroundJobProgress(
                                        jobId = jobId,
                                        title = if (isHiddenNow) "QuadriBox" else task.comicTitle,
                                        statusText = if (isHiddenNow) "Sincronizando dados…" else status,
                                        progress = pct,
                                        isActive = true,
                                        queuedCount = pendingQueue.size,
                                        isPrivate = isHiddenNow,
                                        comicId = task.comicId
                                    )
                                }.onSuccess {
                                    val stillHidden = isHiddenNow || (repo.getComic(task.comicId)?.isHidden == true)
                                    if (!stillHidden) {
                                        _outcomes.tryEmit(
                                            BackgroundJobOutcome(
                                                message = it.summary,
                                                isError = false,
                                                readyComicId = it.primaryComicId,
                                                readyComicTitle = task.comicTitle,
                                                isPrivate = false
                                            )
                                        )
                                    }
                                }.onFailure {
                                    if (!isHiddenNow) {
                                        _outcomes.tryEmit(BackgroundJobOutcome(it.message ?: "Erro ao preparar HQ.", true))
                                    }
                                }
                            }
                            is BackgroundImportTask.DownloadVisitedSiteUrl -> {
                                repo.downloadFromVisitedSite(task.request) { status, pct ->
                                    _progress.value = BackgroundJobProgress(jobId, task.request.siteName, status, pct, true, pendingQueue.size)
                                }.onSuccess { saved ->
                                    _outcomes.tryEmit(
                                        BackgroundJobOutcome(
                                            message = "\"${saved.comic.title}\" salvo na pasta ${saved.comic.folderPath}!",
                                            isError = false,
                                            readyComicId = saved.comic.id,
                                            readyComicTitle = saved.comic.title
                                        )
                                    )
                                }.onFailure { err ->
                                    _outcomes.tryEmit(BackgroundJobOutcome(err.message ?: "Erro no download do site.", true))
                                }
                            }
                        }
                    }.onFailure { err ->
                        if (err is CancellationException) throw err
                        _outcomes.tryEmit(BackgroundJobOutcome(err.message ?: "Erro na importação.", true))
                    }
                }
                _progress.value = null
            }
        }

        fun enqueue(context: Context, task: BackgroundImportTask) {
            enqueueBatch(context, listOf(task))
        }

        fun enqueueBatch(context: Context, tasks: List<BackgroundImportTask>) {
            if (tasks.isEmpty()) return
            pendingQueue.addAll(tasks)
            val first = tasks.first()
            val isPrivateTask = first is BackgroundImportTask.DownloadOrUnpackCloudComic && first.isPrivate
            val comicId = (first as? BackgroundImportTask.DownloadOrUnpackCloudComic)?.comicId
            val currentProgress = _progress.value
            if (currentProgress == null) {
                _progress.value = BackgroundJobProgress(
                    jobId = "queued_${System.currentTimeMillis()}",
                    title = if (isPrivateTask) "QuadriBox" else first.label,
                    statusText = when {
                        isPrivateTask -> "Sincronizando dados…"
                        tasks.size > 1 -> "Preparando download (${tasks.size} HQs na fila)…"
                        else -> "Preparando importação em segundo plano…"
                    },
                    progress = -1f,
                    isActive = true,
                    queuedCount = (pendingQueue.size - 1).coerceAtLeast(0),
                    isPrivate = isPrivateTask,
                    comicId = comicId
                )
            } else {
                _progress.value = currentProgress.copy(queuedCount = pendingQueue.size)
            }
            val intent = Intent(context.applicationContext, BackgroundImportService::class.java)
            runCatching {
                ContextCompat.startForegroundService(context.applicationContext, intent)
            }.onFailure {
                runCatching { context.applicationContext.startService(intent) }
                    .onFailure { runQueueInFallbackScope(context) }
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
            pendingQueue.clear()
            fallbackJob?.cancel()
            _progress.value = null
            DownloadHistoryManager.markAllInProgressCancelled()
            val intent = Intent(context.applicationContext, BackgroundImportService::class.java).apply {
                action = DownloadNotificationHelper.ACTION_CANCEL_BACKGROUND_IMPORT
            }
            runCatching { context.applicationContext.startService(intent) }
        }
    }
}
