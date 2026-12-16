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
    val queuedCount: Int = 0
)

data class BackgroundJobOutcome(
    val message: String,
    val isError: Boolean,
    val openComicId: Long? = null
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
        override val label: String = "Preparando \"$comicTitle\""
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

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == DownloadNotificationHelper.ACTION_CANCEL_BACKGROUND_IMPORT) {
            cancelAllInternal()
            stopSelfSafely()
            return START_NOT_STICKY
        }

        promoteToForeground(
            title = _progress.value?.title ?: "QuadriBox • Importação em segundo plano",
            statusText = _progress.value?.statusText ?: "Preparando varredura…",
            progress = _progress.value?.progress ?: -1f
        )

        ensureProcessorRunning()
        return START_NOT_STICKY
    }

    private fun ensureProcessorRunning() {
        if (processorJob?.isActive == true) return
        val app = QuadriBoxApplication.getInstance(applicationContext)
        val repo = app.comicRepository

        processorJob = serviceScope.launch {
            while (true) {
                val task = pendingQueue.poll() ?: break
                val jobId = "bg_${System.currentTimeMillis()}"
                val updateStatus: (String, String, Float) -> Unit = { title, status, pct ->
                    val state = BackgroundJobProgress(
                        jobId = jobId,
                        title = title,
                        statusText = status,
                        progress = pct,
                        isActive = true,
                        queuedCount = pendingQueue.size
                    )
                    _progress.value = state
                    updateForegroundNotification(title, status, pct)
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
                                val res = repo.materializeCloudComicOnDemand(
                                    comicId = task.comicId,
                                    onProgress = { status, pct ->
                                        updateStatus(task.comicTitle, status, pct)
                                    }
                                )
                                res.onSuccess { materialized ->
                                    emitOutcome(
                                        message = materialized.summary,
                                        isError = false,
                                        openComicId = if (task.openWhenReady) materialized.primaryComicId else null
                                    )
                                    DownloadNotificationHelper.notifyImportCompleted(
                                        applicationContext,
                                        "Pronto para ler",
                                        materialized.summary
                                    )
                                }.onFailure { err ->
                                    val msg = err.message ?: "Erro ao baixar ou descompactar esta HQ."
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

    private fun emitOutcome(message: String, isError: Boolean, openComicId: Long? = null) {
        _outcomes.tryEmit(BackgroundJobOutcome(message, isError, openComicId))
    }

    private fun promoteToForeground(title: String, statusText: String, progress: Float) {
        val notification = DownloadNotificationHelper.buildOngoingProgressNotification(
            context = applicationContext,
            title = title,
            statusText = statusText,
            progress = progress,
            cancelServiceIntent = buildCancelPendingIntent()
        )
        runCatching {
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
        }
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

        fun enqueue(context: Context, task: BackgroundImportTask) {
            pendingQueue.add(task)
            if (_progress.value == null) {
                _progress.value = BackgroundJobProgress(
                    jobId = "queued_${System.currentTimeMillis()}",
                    title = task.label,
                    statusText = "Preparando importação em segundo plano…",
                    progress = -1f,
                    isActive = true,
                    queuedCount = pendingQueue.size
                )
            }
            val intent = Intent(context.applicationContext, BackgroundImportService::class.java)
            runCatching {
                ContextCompat.startForegroundService(context.applicationContext, intent)
            }.onFailure {
                // Fallback for restricted background start contexts
                runCatching { context.applicationContext.startService(intent) }
            }
        }

        fun cancelAll(context: Context) {
            pendingQueue.clear()
            _progress.value = null
            val intent = Intent(context.applicationContext, BackgroundImportService::class.java).apply {
                action = DownloadNotificationHelper.ACTION_CANCEL_BACKGROUND_IMPORT
            }
            runCatching { context.applicationContext.startService(intent) }
        }
    }
}
