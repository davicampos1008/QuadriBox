package com.example.data.local

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import androidx.room.Transaction
import kotlinx.coroutines.flow.Flow

@Dao
interface ReadingTrailDao {
    @Transaction
    @Query("SELECT * FROM reading_trails ORDER BY updatedAt DESC")
    fun observeAllTrailsWithSteps(): Flow<List<ReadingTrailWithSteps>>

    @Transaction
    @Query("SELECT * FROM reading_trails WHERE id = :trailId")
    fun observeTrailById(trailId: Long): Flow<ReadingTrailWithSteps?>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertTrail(trail: ReadingTrailEntity): Long

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertSteps(steps: List<ReadingTrailStepEntity>)

    @Transaction
    suspend fun saveTrailWithSteps(
        trail: ReadingTrailEntity,
        steps: List<ReadingTrailStepEntity>
    ): Long {
        val trailId = insertTrail(trail)
        val boundSteps = steps.mapIndexed { idx, step ->
            step.copy(id = 0L, trailId = trailId, orderIndex = idx)
        }
        insertSteps(boundSteps)
        return trailId
    }

    @Query("UPDATE reading_trail_steps SET isRead = :isRead WHERE id = :stepId")
    suspend fun updateStepReadStatus(stepId: Long, isRead: Boolean)

    @Query("UPDATE reading_trail_steps SET linkedComicId = :comicId WHERE id = :stepId")
    suspend fun linkComicToStep(stepId: Long, comicId: Long?)

    @Query("UPDATE reading_trails SET updatedAt = :timestamp WHERE id = :trailId")
    suspend fun touchTrail(trailId: Long, timestamp: Long = System.currentTimeMillis())

    @Query("DELETE FROM reading_trails WHERE id = :trailId")
    suspend fun deleteTrailById(trailId: Long)

    @Query("SELECT * FROM reading_trail_steps WHERE linkedComicId = :comicId LIMIT 1")
    suspend fun findStepByLinkedComicId(comicId: Long): ReadingTrailStepEntity?

    @Query("SELECT * FROM reading_trail_steps WHERE trailId = :trailId AND orderIndex > :afterOrder ORDER BY orderIndex ASC LIMIT 1")
    suspend fun findNextStepInTrail(trailId: Long, afterOrder: Int): ReadingTrailStepEntity?
}
