package com.example.data.local

import android.content.Context
import androidx.annotation.Keep
import com.example.data.remote.NetworkModule
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.InputStream
import java.io.OutputStream
import java.util.zip.GZIPInputStream
import java.util.zip.GZIPOutputStream

@Keep
data class SnapshotComicItem(
    val id: Long,
    val title: String,
    val seriesName: String,
    val volumeNumber: Int? = null,
    val author: String = "",
    val format: String = "CBZ",
    val filePath: String = "",
    val coverPath: String? = null,
    val fileSizeBytes: Long = 0L,
    val totalPages: Int = 0,
    val currentPage: Int = 0,
    val isFavorite: Boolean = false,
    val isCompleted: Boolean = false,
    val readingMode: String = ReadingMode.LTR.name,
    val sourceLabel: String = "Dispositivo",
    val driveFileId: String? = null,
    val addedAt: Long = 0L,
    val lastReadAt: Long? = null,
    val isDownloaded: Boolean = true,
    val remoteUrl: String? = null,
    val folderPath: String = "",
    val thumbnailUrl: String? = null,
    val driveAccountEmail: String? = null,
    val isDriveAuthRequired: Boolean = false,
    val isCompressedBundle: Boolean = false
) {
    fun toComicEntity(): ComicEntity = ComicEntity(
        id = id,
        title = title,
        seriesName = seriesName,
        volumeNumber = volumeNumber,
        author = author,
        format = format,
        filePath = filePath,
        coverPath = coverPath,
        fileSizeBytes = fileSizeBytes,
        totalPages = totalPages,
        currentPage = currentPage,
        isFavorite = isFavorite,
        isCompleted = isCompleted,
        readingMode = readingMode,
        sourceLabel = sourceLabel,
        driveFileId = driveFileId,
        addedAt = addedAt,
        lastReadAt = lastReadAt,
        isDownloaded = isDownloaded,
        remoteUrl = remoteUrl,
        folderPath = folderPath,
        thumbnailUrl = thumbnailUrl,
        driveAccountEmail = driveAccountEmail,
        isDriveAuthRequired = isDriveAuthRequired,
        isCompressedBundle = isCompressedBundle,
        isHidden = false
    )

    companion object {
        fun fromComicEntity(entity: ComicEntity): SnapshotComicItem = SnapshotComicItem(
            id = entity.id,
            title = entity.title,
            seriesName = entity.seriesName,
            volumeNumber = entity.volumeNumber,
            author = entity.author,
            format = entity.format,
            filePath = entity.filePath,
            coverPath = entity.coverPath,
            fileSizeBytes = entity.fileSizeBytes,
            totalPages = entity.totalPages,
            currentPage = entity.currentPage,
            isFavorite = entity.isFavorite,
            isCompleted = entity.isCompleted,
            readingMode = entity.readingMode,
            sourceLabel = entity.sourceLabel,
            driveFileId = entity.driveFileId,
            addedAt = entity.addedAt,
            lastReadAt = entity.lastReadAt,
            isDownloaded = entity.isDownloaded,
            remoteUrl = entity.remoteUrl,
            folderPath = entity.folderPath,
            thumbnailUrl = entity.thumbnailUrl,
            driveAccountEmail = entity.driveAccountEmail,
            isDriveAuthRequired = entity.isDriveAuthRequired,
            isCompressedBundle = entity.isCompressedBundle
        )
    }
}

@Keep
data class LastSectionSnapshot(
    val version: Int = SNAPSHOT_VERSION,
    val savedAtMs: Long = 0L,
    val lastActiveTabRoute: String = "library",
    val darkTheme: Boolean = true,
    val libraryFilter: String = "ALL",
    val librarySort: String = "RECENT",
    val groupBySeries: Boolean = true,
    val viewMode: String = LibraryViewMode.GRID.name,
    val folderPath: List<String> = emptyList(),
    val hasHiddenPassword: Boolean = false,
    val continueReadingComicId: Long? = null,
    val comics: List<SnapshotComicItem> = emptyList()
) {
    companion object {
        const val SNAPSHOT_VERSION = 1
    }
}

/**
 * Stores a compact gzipped JSON snapshot of the user's last opened shelf section and catalog
 * in app-private storage (`filesDir/last_section_snapshot_v1.json.gz`).
 * Opens offline on cold start in a few milliseconds without waiting for Room or network.
 */
object LastSectionSnapshotStore {

    private const val SNAPSHOT_FILE_NAME = "last_section_snapshot_v1.json.gz"

    private val adapter by lazy {
        NetworkModule.moshi.adapter(LastSectionSnapshot::class.java)
    }

    @Volatile
    private var inMemorySnapshot: LastSectionSnapshot? = null

    fun snapshotFile(context: Context): File = File(context.filesDir, SNAPSHOT_FILE_NAME)

    fun readCachedOrLoad(context: Context): LastSectionSnapshot? {
        inMemorySnapshot?.let { return it }
        return try {
            val file = snapshotFile(context)
            if (!file.exists() || file.length() <= 0L) return null
            val loaded = file.inputStream().buffered().use { readSnapshotFromStream(it) }
            if (loaded != null) {
                inMemorySnapshot = loaded
            } else {
                // Corrupt or obsolete snapshot file — remove so future boots stay clean
                runCatching { file.delete() }
            }
            loaded
        } catch (_: Throwable) {
            runCatching { snapshotFile(context).delete() }
            null
        }
    }

    fun writeAtomic(context: Context, snapshot: LastSectionSnapshot) {
        try {
            val normalized = snapshot.copy(
                version = LastSectionSnapshot.SNAPSHOT_VERSION,
                savedAtMs = if (snapshot.savedAtMs > 0L) snapshot.savedAtMs else System.currentTimeMillis()
            )
            inMemorySnapshot = normalized
            val targetFile = snapshotFile(context)
            val tmpFile = File(context.filesDir, "$SNAPSHOT_FILE_NAME.tmp")
            try {
                tmpFile.outputStream().buffered().use { out ->
                    writeSnapshotToStream(normalized, out)
                }
                if (targetFile.exists()) {
                    targetFile.delete()
                }
                if (!tmpFile.renameTo(targetFile)) {
                    tmpFile.copyTo(targetFile, overwrite = true)
                    tmpFile.delete()
                }
            } catch (_: Throwable) {
                runCatching { tmpFile.delete() }
            }
        } catch (_: Throwable) {
            // Snapshot persistence is strictly best-effort
        }
    }

    fun serializeSnapshotToBytes(snapshot: LastSectionSnapshot): ByteArray {
        val baos = ByteArrayOutputStream()
        writeSnapshotToStream(snapshot, baos)
        return baos.toByteArray()
    }

    fun deserializeSnapshotFromBytes(bytes: ByteArray): LastSectionSnapshot? {
        if (bytes.isEmpty()) return null
        return readSnapshotFromStream(ByteArrayInputStream(bytes))
    }

    fun writeSnapshotToStream(snapshot: LastSectionSnapshot, output: OutputStream) {
        val json = adapter.toJson(snapshot)
        GZIPOutputStream(output).bufferedWriter(Charsets.UTF_8).use { writer ->
            writer.write(json)
        }
    }

    fun readSnapshotFromStream(input: InputStream): LastSectionSnapshot? {
        return runCatching {
            GZIPInputStream(input).bufferedReader(Charsets.UTF_8).use { reader ->
                val json = reader.readText()
                if (json.isBlank()) null else adapter.fromJson(json)
            }
        }.getOrNull()?.takeIf { it.version == LastSectionSnapshot.SNAPSHOT_VERSION }
    }
}
