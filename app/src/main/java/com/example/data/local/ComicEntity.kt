package com.example.data.local

import androidx.room.Entity
import androidx.room.PrimaryKey

@Entity(tableName = "comics")
data class ComicEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0L,
    val title: String,
    val seriesName: String,
    val volumeNumber: Int? = null,
    val author: String = "",
    val publisher: String = "",
    val synopsis: String = "",
    val format: String = "CBZ", // "CBZ", "CBR", "PDF", "MOBI", "EPUB", "ZIP", "RAR"
    val filePath: String,
    val coverPath: String? = null,
    val fileSizeBytes: Long = 0L,
    val totalPages: Int = 0,
    val currentPage: Int = 0,
    val isFavorite: Boolean = false,
    val isCompleted: Boolean = false,
    val readingMode: String = ReadingMode.LTR.name,
    val sourceLabel: String = "Dispositivo",
    val driveFileId: String? = null,
    val bookmarkedPagesCsv: String = "",
    val addedAt: Long = System.currentTimeMillis(),
    val lastReadAt: Long? = null,
    val isDownloaded: Boolean = true,
    val remoteUrl: String? = null,
    val folderPath: String = "",
    val thumbnailUrl: String? = null,
    val driveAccountEmail: String? = null,
    val isDriveAuthRequired: Boolean = false,
    val isCompressedBundle: Boolean = false,
    val isHidden: Boolean = false
) {
    val isCloudOnly: Boolean
        get() = !isDownloaded || filePath.isBlank()

    val progressFraction: Float
        get() = if (totalPages <= 1) {
            if (isCompleted) 1f else 0f
        } else {
            ((currentPage + 1).toFloat() / totalPages.toFloat()).coerceIn(0f, 1f)
        }

    val bookmarkedPages: Set<Int>
        get() = bookmarkedPagesCsv
            .split(",")
            .mapNotNull { it.trim().toIntOrNull() }
            .toSet()
}

enum class ReadingMode(val labelPt: String, val shortLabel: String) {
    LTR("Páginas (Esq → Dir)", "HQ"),
    RTL("Mangá (Dir → Esq)", "Mangá"),
    WEBTOON("Rolagem Vertical", "Webtoon");

    companion object {
        fun fromString(value: String?): ReadingMode =
            entries.firstOrNull { it.name == value } ?: LTR
    }
}

enum class PageFitMode(val labelPt: String) {
    FIT_PAGE("Ajustar à Tela"),
    FIT_WIDTH("Ajustar à Largura"),
    FILL("Preencher Tela");

    companion object {
        fun fromString(value: String?): PageFitMode =
            entries.firstOrNull { it.name == value } ?: FIT_PAGE
    }
}
