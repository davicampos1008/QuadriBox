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
    version = 2,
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

        fun getInstance(context: Context): QuadriBoxDatabase {
            return instance ?: synchronized(this) {
                instance ?: Room.databaseBuilder(
                    context.applicationContext,
                    QuadriBoxDatabase::class.java,
                    "quadribox_offline.db"
                )
                    .addMigrations(MIGRATION_1_2)
                    .build()
                    .also { instance = it }
            }
        }
    }
}
