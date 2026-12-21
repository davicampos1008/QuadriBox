package com.example.data.local

import android.content.Context
import androidx.room.Database
import androidx.room.Room
import androidx.room.RoomDatabase
import androidx.room.migration.Migration
import androidx.sqlite.db.SupportSQLiteDatabase

@Database(
    entities = [
        ComicEntity::class,
        ReadingTrailEntity::class,
        ReadingTrailStepEntity::class
    ],
    version = 4,
    exportSchema = false
)
abstract class QuadriBoxDatabase : RoomDatabase() {
    abstract fun comicDao(): ComicDao
    abstract fun readingTrailDao(): ReadingTrailDao

    companion object {
        @Volatile
        private var instance: QuadriBoxDatabase? = null

        private val MIGRATION_1_2 = object : Migration(1, 2) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL(
                    """
                    CREATE TABLE IF NOT EXISTS `reading_trails` (
                        `id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL,
                        `title` TEXT NOT NULL,
                        `universeOrPublisher` TEXT NOT NULL,
                        `summary` TEXT NOT NULL,
                        `coverUrl` TEXT,
                        `sourceQuery` TEXT NOT NULL,
                        `createdAt` INTEGER NOT NULL,
                        `updatedAt` INTEGER NOT NULL
                    )
                    """.trimIndent()
                )
                db.execSQL(
                    """
                    CREATE TABLE IF NOT EXISTS `reading_trail_steps` (
                        `id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL,
                        `trailId` INTEGER NOT NULL,
                        `orderIndex` INTEGER NOT NULL,
                        `phaseLabel` TEXT NOT NULL,
                        `issueTitle` TEXT NOT NULL,
                        `notes` TEXT NOT NULL,
                        `year` TEXT NOT NULL,
                        `coverUrl` TEXT,
                        `searchQuery` TEXT NOT NULL,
                        `archiveDownloadUrl` TEXT,
                        `archiveIdentifier` TEXT,
                        `isRead` INTEGER NOT NULL,
                        `linkedComicId` INTEGER,
                        FOREIGN KEY(`trailId`) REFERENCES `reading_trails`(`id`) ON UPDATE NO ACTION ON DELETE CASCADE
                    )
                    """.trimIndent()
                )
                db.execSQL(
                    "CREATE INDEX IF NOT EXISTS `index_reading_trail_steps_trailId` ON `reading_trail_steps` (`trailId`)"
                )
            }
        }

        private val MIGRATION_2_3 = object : Migration(2, 3) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE `comics` ADD COLUMN `isDownloaded` INTEGER NOT NULL DEFAULT 1")
                db.execSQL("ALTER TABLE `comics` ADD COLUMN `remoteUrl` TEXT")
                db.execSQL("ALTER TABLE `comics` ADD COLUMN `folderPath` TEXT NOT NULL DEFAULT ''")
                db.execSQL("ALTER TABLE `comics` ADD COLUMN `thumbnailUrl` TEXT")
                db.execSQL("ALTER TABLE `comics` ADD COLUMN `driveAccountEmail` TEXT")
                db.execSQL("ALTER TABLE `comics` ADD COLUMN `isDriveAuthRequired` INTEGER NOT NULL DEFAULT 0")
                db.execSQL("ALTER TABLE `comics` ADD COLUMN `isCompressedBundle` INTEGER NOT NULL DEFAULT 0")
            }
        }

        private val MIGRATION_3_4 = object : Migration(3, 4) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE `comics` ADD COLUMN `isHidden` INTEGER NOT NULL DEFAULT 0")
            }
        }

        fun getInstance(context: Context): QuadriBoxDatabase {
            return instance ?: synchronized(this) {
                instance ?: Room.databaseBuilder(
                    context.applicationContext,
                    QuadriBoxDatabase::class.java,
                    "quadribox_offline.db"
                )
                    .setJournalMode(RoomDatabase.JournalMode.WRITE_AHEAD_LOGGING)
                    .addMigrations(MIGRATION_1_2, MIGRATION_2_3, MIGRATION_3_4)
                    .build()
                    .also { instance = it }
            }
        }
    }
}
