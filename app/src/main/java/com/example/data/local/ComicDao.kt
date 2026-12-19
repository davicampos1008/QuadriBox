package com.example.data.local

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import androidx.room.Update
import kotlinx.coroutines.flow.Flow

@Dao
interface ComicDao {
    @Query("SELECT * FROM comics ORDER BY COALESCE(lastReadAt, addedAt) DESC")
    fun observeAllComics(): Flow<List<ComicEntity>>

    @Query("SELECT * FROM comics ORDER BY COALESCE(lastReadAt, addedAt) DESC")
    suspend fun getAllComicsOnce(): List<ComicEntity>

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
}
