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
    val totalCatalogCount: Int = 0,
    val totalOfflineCount: Int = 0,
    val totalCloudCount: Int = 0,
    val totalStorageBytes: Long = 0L,
    val comics: List<SnapshotComicItem> = emptyList()
) {
    companion object {
        const val SNAPSHOT_VERSION = 2
        const val MAX_SNAPSHOT_COMICS = 360
    }
}

/**
 * Stores a compact gzipped JSON snapshot of the user's last opened shelf section (capped at
 * [LastSectionSnapshot.MAX_SNAPSHOT_COMICS] prioritized items, ~10-20 KB) in app-private storage
 * (`filesDir/last_section_snapshot_v2.json.gz`).
 * Never blocks Main Thread on disk IO; loads on Dispatchers.IO in < 10ms and seamlessly yields
 * to full Room SQLite data right after.
 */
object LastSectionSnapshotStore {

    private const val LEGACY_V1_FILE_NAME = "last_section_snapshot_v1.json.gz"
    private const val SNAPSHOT_FILE_NAME = "last_section_snapshot_v2.json.gz"
    private const val MAX_SNAPSHOT_FILE_BYTES = 512L * 1024L

    private val adapter by lazy {
        NetworkModule.moshi.adapter(LastSectionSnapshot::class.java)
    }

    @Volatile
    private var inMemorySnapshot: LastSectionSnapshot? = null

    @Volatile
    private var warmUpStarted = false

    fun snapshotFile(context: Context): File = File(context.filesDir, SNAPSHOT_FILE_NAME)

    /**
     * Starts loading the compact (<25 KB) offline snapshot on a background IO thread immediately
     * during Application.onCreate() so it is already in memory when MainActivity builds Frame 1.
     */
    fun warmUpAsync(context: Context) {
        if (inMemorySnapshot != null || warmUpStarted) return
        warmUpStarted = true
        val appCtx = context.applicationContext
        Thread(
            {
                runCatching { readCachedOrLoad(appCtx) }
            },
            "quadribox-snapshot-warmup"
        ).apply {
            priority = Thread.MAX_PRIORITY
            isDaemon = true
            start()
        }
    }

    /**
     * Zero-IO in-memory lookup safe to call on the Main Thread during Activity creation.
     */
    fun peekInMemory(): LastSectionSnapshot? = inMemorySnapshot

    /**
     * Immediately removes any newly hidden comic IDs from both the in-memory snapshot and the
     * persisted offline snapshot file so hidden titles can never flash on next launch.
     */
    fun purgeHiddenIds(context: Context?, hiddenIds: Set<Long>) {
        if (hiddenIds.isEmpty()) return
        val current = inMemorySnapshot
        if (current != null) {
            val cleanedComics = current.comics.filterNot { it.id in hiddenIds }
            val nextContinue = current.continueReadingComicId?.takeIf { it !in hiddenIds }
            val updated = current.copy(
                savedAtMs = System.currentTimeMillis(),
                continueReadingComicId = nextContinue,
                comics = cleanedComics,
                totalCatalogCount = (current.totalCatalogCount - (current.comics.size - cleanedComics.size)).coerceAtLeast(cleanedComics.size)
            )
            inMemorySnapshot = updated
            if (context != null) {
                writeAtomic(context.applicationContext, updated)
            }
        } else if (context != null) {
            val loaded = readCachedOrLoad(context.applicationContext) ?: return
            val cleanedComics = loaded.comics.filterNot { it.id in hiddenIds }
            val nextContinue = loaded.continueReadingComicId?.takeIf { it !in hiddenIds }
            val updated = loaded.copy(
                savedAtMs = System.currentTimeMillis(),
                continueReadingComicId = nextContinue,
                comics = cleanedComics
            )
            writeAtomic(context.applicationContext, updated)
        }
    }

    fun readCachedOrLoad(context: Context): LastSectionSnapshot? {
        inMemorySnapshot?.let { return it }
        return try {
            // Silently remove any legacy bloated v1 multi-MB snapshot file
            runCatching {
                val legacy = File(context.filesDir, LEGACY_V1_FILE_NAME)
                if (legacy.exists()) legacy.delete()
            }
            val file = snapshotFile(context)
            if (!file.exists() || file.length() <= 0L) return null
            if (file.length() > MAX_SNAPSHOT_FILE_BYTES) {
                runCatching { file.delete() }
                return null
            }
            val loaded = file.inputStream().buffered().use { readSnapshotFromStream(it) }
            if (loaded != null) {
                val capped = if (loaded.comics.size > LastSectionSnapshot.MAX_SNAPSHOT_COMICS) {
                    loaded.copy(comics = loaded.comics.take(LastSectionSnapshot.MAX_SNAPSHOT_COMICS))
                } else {
                    loaded
                }
                inMemorySnapshot = capped
                capped
            } else {
                // Corrupt or obsolete snapshot file — remove so future boots stay clean
                runCatching { file.delete() }
                null
            }
        } catch (_: Throwable) {
            runCatching { snapshotFile(context).delete() }
            null
        }
    }

    /**
     * Picks the smallest high-value subset of NON-HIDDEN comics needed to render the user's last
     * opened shelf section immediately offline without serializing thousands of off-screen rows.
     */
    fun selectCompactSnapshotComics(
        allComics: List<ComicEntity>,
        prioritizedComics: List<ComicEntity>,
        continueReadingComic: ComicEntity?,
        maxCount: Int = LastSectionSnapshot.MAX_SNAPSHOT_COMICS
    ): List<SnapshotComicItem> {
        val visibleComics = allComics.filterNot { it.isHidden }
        if (visibleComics.isEmpty() || maxCount <= 0) return emptyList()
        if (visibleComics.size <= maxCount) {
            return visibleComics.map { SnapshotComicItem.fromComicEntity(it) }
        }

        val picked = LinkedHashMap<Long, ComicEntity>(maxCount)
        fun addIfRoom(comic: ComicEntity?) {
            if (comic != null && !comic.isHidden && picked.size < maxCount) {
                picked.putIfAbsent(comic.id, comic)
            }
        }

        addIfRoom(continueReadingComic)
        for (comic in prioritizedComics) {
            if (picked.size >= maxCount) break
            addIfRoom(comic)
        }
        // Prioritize offline downloaded comics so offline reading works instantly on cold start
        if (picked.size < maxCount) {
            for (comic in visibleComics) {
                if (picked.size >= maxCount) break
                if (!comic.isCloudOnly) addIfRoom(comic)
            }
        }
        // Fill remaining slots with most recently read or added items
        if (picked.size < maxCount) {
            for (comic in visibleComics) {
                if (picked.size >= maxCount) break
                addIfRoom(comic)
            }
        }
        return picked.values.map { SnapshotComicItem.fromComicEntity(it) }
    }

    fun writeAtomic(context: Context, snapshot: LastSectionSnapshot) {
        try {
            val cappedComics = if (snapshot.comics.size > LastSectionSnapshot.MAX_SNAPSHOT_COMICS) {
                snapshot.comics.take(LastSectionSnapshot.MAX_SNAPSHOT_COMICS)
            } else {
                snapshot.comics
            }
            val normalized = snapshot.copy(
                version = LastSectionSnapshot.SNAPSHOT_VERSION,
                savedAtMs = if (snapshot.savedAtMs > 0L) snapshot.savedAtMs else System.currentTimeMillis(),
                comics = cappedComics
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
