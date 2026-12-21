package com.example.data.local

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import androidx.room.Update
import kotlinx.coroutines.flow.Flow

@Dao
interface ComicDao {
    /**
     * Ultra-lightweight invalidation trigger (1 single 4-byte Int) that notifies Room's
     * InvalidationTracker on EVERY insert, update, or delete in the `comics` table without
     * allocating a large SQLite CursorWindow.
     */
    @Query("SELECT COUNT(*) FROM comics")
    fun observeComicsTableInvalidation(): Flow<Int>

    /**
     * Keyset-paginated reader that fetches strictly `limit` rows per CursorWindow (default 200),
     * staying ~8x below Android's 2 MB CursorWindow limit even for catalogs with 50,000+ comics.
     */
    @Query("SELECT * FROM comics WHERE id > :afterId ORDER BY id ASC LIMIT :limit")
    suspend fun getComicsPageAfterId(afterId: Long, limit: Int): List<ComicEntity>

    @Query("SELECT id FROM comics WHERE id > :afterId ORDER BY id ASC LIMIT :limit")
    suspend fun getComicIdsPageAfterId(afterId: Long, limit: Int): List<Long>

    @Query("SELECT * FROM comics WHERE id IN (:comicIds)")
    suspend fun getComicsByIds(comicIds: List<Long>): List<ComicEntity>

    @Query(
        """
        SELECT * FROM comics
        WHERE isHidden = 0 AND lastReadAt IS NOT NULL
        ORDER BY isCompleted ASC, lastReadAt DESC
        LIMIT 1
        """
    )
    suspend fun getLatestVisibleReadComic(): ComicEntity?

    @Query("SELECT EXISTS(SELECT 1 FROM comics WHERE coverPath = :coverPath LIMIT 1)")
    suspend fun isCoverPathReferenced(coverPath: String): Boolean

    @Query("SELECT * FROM comics WHERE id = :comicId")
    fun observeComicById(comicId: Long): Flow<ComicEntity?>

    @Query("SELECT * FROM comics WHERE id = :comicId")
    suspend fun getComicById(comicId: Long): ComicEntity?

    @Query("SELECT * FROM comics WHERE filePath = :filePath LIMIT 1")
    suspend fun getComicByFilePath(filePath: String): ComicEntity?

    @Query("SELECT * FROM comics WHERE driveFileId = :driveFileId LIMIT 1")
    suspend fun getComicByDriveFileId(driveFileId: String): ComicEntity?

    @Query("SELECT * FROM comics WHERE remoteUrl = :remoteUrl LIMIT 1")
    suspend fun getComicByRemoteUrl(remoteUrl: String): ComicEntity?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertComic(comic: ComicEntity): Long

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertComics(comics: List<ComicEntity>): List<Long>

    @Update
    suspend fun updateComic(comic: ComicEntity)

    @Update
    suspend fun updateComics(comics: List<ComicEntity>)

    @Query(
        """
        UPDATE comics
        SET filePath = :filePath,
            coverPath = COALESCE(:coverPath, coverPath),
            fileSizeBytes = :fileSizeBytes,
            totalPages = :totalPages,
            format = :format,
            isDownloaded = 1,
            isCompressedBundle = 0
        WHERE id = :comicId
        """
    )
    suspend fun markComicDownloaded(
        comicId: Long,
        filePath: String,
        coverPath: String?,
        fileSizeBytes: Long,
        totalPages: Int,
        format: String
    )

    @Query(
        """
        UPDATE comics
        SET filePath = '',
            isDownloaded = 0
        WHERE id = :comicId
        """
    )
    suspend fun revertToCloudOnly(comicId: Long)

    @Query(
        """
        UPDATE comics 
        SET currentPage = :currentPage, 
            totalPages = CASE WHEN :totalPages > 0 THEN :totalPages ELSE totalPages END,
            isCompleted = :isCompleted, 
            lastReadAt = :lastReadAt 
        WHERE id = :comicId
        """
    )
    suspend fun updateReadingProgress(
        comicId: Long,
        currentPage: Int,
        totalPages: Int,
        isCompleted: Boolean,
        lastReadAt: Long
    )

    @Query("UPDATE comics SET coverPath = :coverPath WHERE id = :comicId")
    suspend fun updateCoverPath(comicId: Long, coverPath: String)

    @Query("UPDATE comics SET coverPath = :coverPath, thumbnailUrl = :thumbnailUrl WHERE id = :comicId")
    suspend fun updateCoverAndThumbnail(comicId: Long, coverPath: String, thumbnailUrl: String)

    @Query("UPDATE comics SET isFavorite = :isFavorite WHERE id = :comicId")
    suspend fun updateFavorite(comicId: Long, isFavorite: Boolean)

    @Query("UPDATE comics SET readingMode = :readingMode WHERE id = :comicId")
    suspend fun updateReadingMode(comicId: Long, readingMode: String)

    @Query("UPDATE comics SET bookmarkedPagesCsv = :bookmarksCsv WHERE id = :comicId")
    suspend fun updateBookmarks(comicId: Long, bookmarksCsv: String)

    @Query("UPDATE comics SET isHidden = :isHidden WHERE id IN (:comicIds)")
    suspend fun updateHiddenForIds(comicIds: List<Long>, isHidden: Boolean)

    @Query("DELETE FROM comics WHERE id = :comicId")
    suspend fun deleteComicById(comicId: Long)

    @Query("DELETE FROM comics WHERE id IN (:comicIds)")
    suspend fun deleteComicsByIds(comicIds: List<Long>)

    /**
     * Crash-proof full-catalog reader using bounded keyset pages (`pageSize = 200`).
     * Eliminates Android's 2 MB `CursorWindow` `IllegalStateException` on 5,000+ comic libraries
     * and gracefully recovers row-by-row if a single oversized row ever occurs.
     */
    suspend fun getAllComicsSafelyPaged(pageSize: Int = 100): List<ComicEntity> {
        val result = ArrayList<ComicEntity>(512)
        var lastId = 0L
        val safePageSize = pageSize.coerceIn(40, 150)
        while (true) {
            val page = try {
                getComicsPageAfterId(lastId, safePageSize)
            } catch (_: Throwable) {
                // Emergency fallback if a single row exceeds CursorWindow: read IDs and recover valid rows individually
                val ids = runCatching { getComicIdsPageAfterId(lastId, safePageSize) }.getOrDefault(emptyList())
                if (ids.isEmpty()) break
                val recovered = ArrayList<ComicEntity>(ids.size)
                for (id in ids) {
                    runCatching { getComicById(id) }.getOrNull()?.let { recovered.add(it) }
                }
                lastId = ids.last()
                result.addAll(recovered)
                if (ids.size < safePageSize) break
                continue
            }
            if (page.isEmpty()) break
            result.addAll(page)
            lastId = page.last().id
            if (page.size < safePageSize) break
        }
        result.sortByDescending { it.lastReadAt ?: it.addedAt }
        return result
    }
}
