package com.example.data.local

import androidx.room.Embedded
import androidx.room.Entity
import androidx.room.ForeignKey
import androidx.room.Index
import androidx.room.PrimaryKey
import androidx.room.Relation

@Entity(tableName = "reading_trails")
data class ReadingTrailEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0L,
    val title: String,
    val universeOrPublisher: String = "",
    val summary: String = "",
    val coverUrl: String? = null,
    val sourceQuery: String = "",
    val createdAt: Long = System.currentTimeMillis(),
    val updatedAt: Long = System.currentTimeMillis()
)

@Entity(
    tableName = "reading_trail_steps",
    foreignKeys = [
        ForeignKey(
            entity = ReadingTrailEntity::class,
            parentColumns = ["id"],
            childColumns = ["trailId"],
            onDelete = ForeignKey.CASCADE
        )
    ],
    indices = [Index(value = ["trailId"])]
)
data class ReadingTrailStepEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0L,
    val trailId: Long,
    val orderIndex: Int,
    val phaseLabel: String, // e.g., "Prólogo", "Principal", "Tie-in", "Epílogo"
    val issueTitle: String,
    val notes: String = "",
    val year: String = "",
    val coverUrl: String? = null,
    val searchQuery: String = "",
    val archiveDownloadUrl: String? = null,
    val archiveIdentifier: String? = null,
    val isRead: Boolean = false,
    val linkedComicId: Long? = null
)

data class ReadingTrailWithSteps(
    @Embedded val trail: ReadingTrailEntity,
    @Relation(
        parentColumn = "id",
        entityColumn = "trailId"
    )
    val steps: List<ReadingTrailStepEntity>
) {
    val orderedSteps: List<ReadingTrailStepEntity>
        get() = steps.sortedBy { it.orderIndex }

    val completedCount: Int
        get() = steps.count { it.isRead }

    val progressFraction: Float
        get() = if (steps.isEmpty()) 0f else (completedCount.toFloat() / steps.size.toFloat()).coerceIn(0f, 1f)

    val nextUnreadStep: ReadingTrailStepEntity?
        get() = orderedSteps.firstOrNull { !it.isRead }
}
