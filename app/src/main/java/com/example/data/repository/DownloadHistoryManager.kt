package com.example.data.repository

import android.content.Context
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import java.io.BufferedInputStream
import java.io.BufferedOutputStream
import java.io.DataInputStream
import java.io.DataOutputStream
import java.io.File
import java.util.zip.GZIPInputStream
import java.util.zip.GZIPOutputStream

enum class DownloadRecordStatus {
    IN_PROGRESS,
    COMPLETED,
    FAILED
}

enum class DownloadRetryKind {
    NONE,
    CLOUD_COMIC,
    VISITED_SITE,
    DIRECT_URL,
    ONLINE_COMIC,
    MANGADEX_CHAPTER
}

data class DownloadRecord(
    val id: String,
    val title: String,
    val sourceLabel: String,
    val status: DownloadRecordStatus,
    val progress: Float = 0f,
    val statusText: String = "",
    val errorMessage: String? = null,
    val comicId: Long? = null,
    val retryKind: DownloadRetryKind = DownloadRetryKind.NONE,
    val retryUrl: String? = null,
    val retrySiteName: String? = null,
    val retrySuggestedFileName: String? = null,
    val retrySeriesHint: String? = null,
    val retryFormat: String? = null,
    val retryChapterId: String? = null,
    val retryExternalId: String? = null,
    val updatedAtMs: Long = System.currentTimeMillis()
) {
    val canRetry: Boolean
        get() = status == DownloadRecordStatus.FAILED && retryKind != DownloadRetryKind.NONE
}

/**
 * Tracks all public downloads (in-progress, completed, and failed with 1-tap retry)
 * in a compact binary-gzipped store.
 *
 * PRIVACY RULE: Items downloaded for or moved into the hidden password-protected folder
 * are NEVER stored here and are IMMEDIATELY purged from memory and disk when hidden.
 */
object DownloadHistoryManager {

    private const val MAGIC = 0x5142444C // "QBDL"
    private const val VERSION = 1
    private const val MAX_HISTORY_RECORDS = 150
    private const val FILE_NAME = "download_history_v1.bin.gz"

    private val _records = MutableStateFlow<List<DownloadRecord>>(emptyList())
    val records: StateFlow<List<DownloadRecord>> = _records.asStateFlow()

    @Volatile
    private var loaded = false

    @Volatile
    private var appContextRef: Context? = null

    fun warmUpAsync(context: Context) {
        val appCtx = context.applicationContext
        appContextRef = appCtx
        if (loaded) return
        Thread(
            { runCatching { ensureLoaded(appCtx) } },
            "quadribox-downloads-warmup"
        ).apply {
            isDaemon = true
            start()
        }
    }

    fun ensureLoaded(context: Context) {
        val appCtx = context.applicationContext
        appContextRef = appCtx
        if (loaded) return
        loaded = true
        val file = File(appCtx.filesDir, FILE_NAME)
        if (!file.exists() || file.length() <= 0L) return
        val restored = runCatching {
            DataInputStream(BufferedInputStream(GZIPInputStream(file.inputStream()))).use { dis ->
                if (dis.readInt() != MAGIC || dis.readInt() != VERSION) return@use emptyList()
                val count = dis.readInt().coerceIn(0, MAX_HISTORY_RECORDS)
                val out = ArrayList<DownloadRecord>(count)
                repeat(count) {
                    val rawStatus = DownloadRecordStatus.entries.getOrNull(dis.readInt()) ?: DownloadRecordStatus.FAILED
                    // Any item that was still IN_PROGRESS when the process died becomes FAILED so user can retry it
                    val normalizedStatus = if (rawStatus == DownloadRecordStatus.IN_PROGRESS) {
                        DownloadRecordStatus.FAILED
                    } else rawStatus
                    val id = dis.readUTF()
                    val title = dis.readUTF()
                    val sourceLabel = dis.readUTF()
                    val progress = dis.readFloat()
                    val statusText = dis.readUTF()
                    val errorMsg = dis.readNullableString()
                        ?: if (rawStatus == DownloadRecordStatus.IN_PROGRESS) "Download interrompido — toque em Repetir" else null
                    val comicId = dis.readNullableLong()
                    val retryKind = DownloadRetryKind.entries.getOrNull(dis.readInt()) ?: DownloadRetryKind.NONE
                    val retryUrl = dis.readNullableString()
                    val retrySiteName = dis.readNullableString()
                    val retrySuggestedFileName = dis.readNullableString()
                    val retrySeriesHint = dis.readNullableString()
                    val retryFormat = dis.readNullableString()
                    val retryChapterId = dis.readNullableString()
                    val retryExternalId = dis.readNullableString()
                    val updatedAtMs = dis.readLong()
                    out.add(
                        DownloadRecord(
                            id = id,
                            title = title,
                            sourceLabel = sourceLabel,
                            status = normalizedStatus,
                            progress = if (normalizedStatus == DownloadRecordStatus.COMPLETED) 1f else progress,
                            statusText = if (rawStatus == DownloadRecordStatus.IN_PROGRESS) "Interrompido" else statusText,
                            errorMessage = errorMsg,
                            comicId = comicId,
                            retryKind = retryKind,
                            retryUrl = retryUrl,
                            retrySiteName = retrySiteName,
                            retrySuggestedFileName = retrySuggestedFileName,
                            retrySeriesHint = retrySeriesHint,
                            retryFormat = retryFormat,
                            retryChapterId = retryChapterId,
                            retryExternalId = retryExternalId,
                            updatedAtMs = updatedAtMs
                        )
                    )
                }
                out
            }
        }.getOrDefault(emptyList())

        if (restored.isNotEmpty()) {
            _records.update { current ->
                val byId = LinkedHashMap<String, DownloadRecord>()
                for (r in current) byId[r.id] = r
                for (r in restored) byId.putIfAbsent(r.id, r)
                byId.values.sortedByDescending { it.updatedAtMs }.take(MAX_HISTORY_RECORDS)
            }
        }
    }

    fun recordInProgress(
        id: String,
        title: String,
        sourceLabel: String,
        progress: Float,
        statusText: String,
        comicId: Long? = null,
        isPrivate: Boolean = false,
        retryKind: DownloadRetryKind = DownloadRetryKind.NONE,
        retryUrl: String? = null,
        retrySiteName: String? = null,
        retrySuggestedFileName: String? = null,
        retrySeriesHint: String? = null,
        retryFormat: String? = null,
        retryChapterId: String? = null,
        retryExternalId: String? = null
    ) {
        if (isPrivate) return
        val now = System.currentTimeMillis()
        _records.update { list ->
            val existing = list.firstOrNull { it.id == id }
            val updated = DownloadRecord(
                id = id,
                title = title.ifBlank { existing?.title ?: "Download" },
                sourceLabel = sourceLabel.ifBlank { existing?.sourceLabel ?: "QuadriBox" },
                status = DownloadRecordStatus.IN_PROGRESS,
                progress = progress,
                statusText = statusText,
                errorMessage = null,
                comicId = comicId ?: existing?.comicId,
                retryKind = if (retryKind != DownloadRetryKind.NONE) retryKind else (existing?.retryKind ?: DownloadRetryKind.NONE),
                retryUrl = retryUrl ?: existing?.retryUrl,
                retrySiteName = retrySiteName ?: existing?.retrySiteName,
                retrySuggestedFileName = retrySuggestedFileName ?: existing?.retrySuggestedFileName,
                retrySeriesHint = retrySeriesHint ?: existing?.retrySeriesHint,
                retryFormat = retryFormat ?: existing?.retryFormat,
                retryChapterId = retryChapterId ?: existing?.retryChapterId,
                retryExternalId = retryExternalId ?: existing?.retryExternalId,
                updatedAtMs = now
            )
            (listOf(updated) + list.filterNot { it.id == id }).take(MAX_HISTORY_RECORDS)
        }
    }

    fun recordCompleted(
        id: String,
        title: String,
        sourceLabel: String,
        detail: String,
        comicId: Long? = null,
        isPrivate: Boolean = false
    ) {
        if (isPrivate) {
            removeById(id)
            return
        }
        val now = System.currentTimeMillis()
        _records.update { list ->
            val existing = list.firstOrNull { it.id == id }
            val updated = DownloadRecord(
                id = id,
                title = title.ifBlank { existing?.title ?: "HQ baixada" },
                sourceLabel = sourceLabel.ifBlank { existing?.sourceLabel ?: "QuadriBox" },
                status = DownloadRecordStatus.COMPLETED,
                progress = 1f,
                statusText = detail.ifBlank { "Salvo offline" },
                errorMessage = null,
                comicId = comicId ?: existing?.comicId,
                retryKind = DownloadRetryKind.NONE,
                updatedAtMs = now
            )
            (listOf(updated) + list.filterNot { it.id == id }).take(MAX_HISTORY_RECORDS)
        }
        persistAsync()
    }

    fun recordFailed(
        id: String,
        title: String,
        sourceLabel: String,
        errorMessage: String,
        comicId: Long? = null,
        isPrivate: Boolean = false,
        retryKind: DownloadRetryKind = DownloadRetryKind.NONE,
        retryUrl: String? = null,
        retrySiteName: String? = null,
        retrySuggestedFileName: String? = null,
        retrySeriesHint: String? = null,
        retryFormat: String? = null,
        retryChapterId: String? = null,
        retryExternalId: String? = null
    ) {
        if (isPrivate) {
            removeById(id)
            return
        }
        val now = System.currentTimeMillis()
        _records.update { list ->
            val existing = list.firstOrNull { it.id == id }
            val updated = DownloadRecord(
                id = id,
                title = title.ifBlank { existing?.title ?: "Download" },
                sourceLabel = sourceLabel.ifBlank { existing?.sourceLabel ?: "QuadriBox" },
                status = DownloadRecordStatus.FAILED,
                progress = 0f,
                statusText = "Falha no download",
                errorMessage = errorMessage.ifBlank { "Erro na conexão. Toque em Repetir." },
                comicId = comicId ?: existing?.comicId,
                retryKind = if (retryKind != DownloadRetryKind.NONE) retryKind else (existing?.retryKind ?: DownloadRetryKind.NONE),
                retryUrl = retryUrl ?: existing?.retryUrl,
                retrySiteName = retrySiteName ?: existing?.retrySiteName,
                retrySuggestedFileName = retrySuggestedFileName ?: existing?.retrySuggestedFileName,
                retrySeriesHint = retrySeriesHint ?: existing?.retrySeriesHint,
                retryFormat = retryFormat ?: existing?.retryFormat,
                retryChapterId = retryChapterId ?: existing?.retryChapterId,
                retryExternalId = retryExternalId ?: existing?.retryExternalId,
                updatedAtMs = now
            )
            (listOf(updated) + list.filterNot { it.id == id }).take(MAX_HISTORY_RECORDS)
        }
        persistAsync()
    }

    /**
     * Immediately removes ALL records (in-progress, completed, and failed) linked to comics
     * moved into the protected Hidden Folder so zero traces ever remain in Downloads.
     */
    fun purgeHiddenComics(
        hiddenComicIds: Set<Long>,
        hiddenTitles: Set<String> = emptySet(),
        context: Context? = null
    ) {
        if (context != null) appContextRef = context.applicationContext
        if (hiddenComicIds.isEmpty() && hiddenTitles.isEmpty()) return
        val normalizedTitles = hiddenTitles.map { it.trim().lowercase() }.filter { it.isNotBlank() }.toSet()
        var changed = false
        _records.update { list ->
            val filtered = list.filterNot { rec ->
                val matchesId = rec.comicId != null && rec.comicId in hiddenComicIds
                val matchesCloudKey = rec.id.removePrefix("cloud_dl_").toLongOrNull()?.let { it in hiddenComicIds } == true
                val matchesTitle = normalizedTitles.isNotEmpty() && rec.title.trim().lowercase() in normalizedTitles
                matchesId || matchesCloudKey || matchesTitle
            }
            changed = filtered.size != list.size
            filtered
        }
        if (changed) {
            persistAsync()
        }
    }

    fun removeById(id: String) {
        _records.update { list -> list.filterNot { it.id == id } }
        persistAsync()
    }

    fun clearByStatus(status: DownloadRecordStatus) {
        _records.update { list -> list.filterNot { it.status == status } }
        persistAsync()
    }

    fun markAllInProgressCancelled() {
        _records.update { list ->
            list.map { rec ->
                if (rec.status == DownloadRecordStatus.IN_PROGRESS) {
                    rec.copy(
                        status = DownloadRecordStatus.FAILED,
                        statusText = "Cancelado",
                        errorMessage = "Cancelado pelo usuário — toque em Repetir para baixar novamente.",
                        updatedAtMs = System.currentTimeMillis()
                    )
                } else rec
            }
        }
        persistAsync()
    }

    internal fun clearAllForTest() {
        _records.value = emptyList()
    }

    private fun persistAsync() {
        val ctx = appContextRef ?: return
        val snapshot = _records.value.take(MAX_HISTORY_RECORDS)
        Thread(
            {
                runCatching { writeToDisk(ctx, snapshot) }
            },
            "quadribox-downloads-save"
        ).apply {
            isDaemon = true
            start()
        }
    }

    private fun writeToDisk(context: Context, list: List<DownloadRecord>) {
        val target = File(context.filesDir, FILE_NAME)
        val tmp = File(context.filesDir, "$FILE_NAME.tmp")
        try {
            DataOutputStream(BufferedOutputStream(GZIPOutputStream(tmp.outputStream()))).use { dos ->
                dos.writeInt(MAGIC)
                dos.writeInt(VERSION)
                dos.writeInt(list.size)
                for (r in list) {
                    dos.writeInt(r.status.ordinal)
                    dos.writeUTF(r.id)
                    dos.writeUTF(r.title)
                    dos.writeUTF(r.sourceLabel)
                    dos.writeFloat(r.progress)
                    dos.writeUTF(r.statusText)
                    dos.writeNullableString(r.errorMessage)
                    dos.writeNullableLong(r.comicId)
                    dos.writeInt(r.retryKind.ordinal)
                    dos.writeNullableString(r.retryUrl)
                    dos.writeNullableString(r.retrySiteName)
                    dos.writeNullableString(r.retrySuggestedFileName)
                    dos.writeNullableString(r.retrySeriesHint)
                    dos.writeNullableString(r.retryFormat)
                    dos.writeNullableString(r.retryChapterId)
                    dos.writeNullableString(r.retryExternalId)
                    dos.writeLong(r.updatedAtMs)
                }
            }
            if (target.exists()) target.delete()
            if (!tmp.renameTo(target)) {
                tmp.copyTo(target, overwrite = true)
                tmp.delete()
            }
        } catch (_: Throwable) {
            runCatching { tmp.delete() }
        }
    }

    private fun DataOutputStream.writeNullableString(value: String?) {
        if (value == null) writeBoolean(false) else {
            writeBoolean(true)
            writeUTF(value)
        }
    }

    private fun DataInputStream.readNullableString(): String? =
        if (readBoolean()) readUTF() else null

    private fun DataOutputStream.writeNullableLong(value: Long?) {
        if (value == null) writeBoolean(false) else {
            writeBoolean(true)
            writeLong(value)
        }
    }

    private fun DataInputStream.readNullableLong(): Long? =
        if (readBoolean()) readLong() else null
}
