package com.example

import android.app.Application
import com.example.data.archive.ComicArchiveEngine
import com.example.data.local.QuadriBoxDatabase
import com.example.data.local.ReaderPreferences
import com.example.data.notifications.DownloadNotificationHelper
import com.example.data.repository.ComicRepository
import com.example.data.repository.DiscoveryRepository
import com.example.data.repository.TrailDiscoveryRepository

/**
 * Application-scoped dependency container shared between MainActivity / ViewModels
 * and BackgroundImportService so background scans, unpacks, and downloads stay alive
 * even when the user switches screens or leaves the app.
 */
class QuadriBoxApplication : Application() {

    val database: QuadriBoxDatabase by lazy { QuadriBoxDatabase.getInstance(this) }
    val archiveEngine: ComicArchiveEngine by lazy { ComicArchiveEngine(this) }
    val readerPreferences: ReaderPreferences by lazy { ReaderPreferences(this) }
    val comicRepository: ComicRepository by lazy {
        ComicRepository(
            context = this,
            comicDao = database.comicDao(),
            archiveEngine = archiveEngine,
            readerPreferences = readerPreferences
        )
    }
    val discoveryRepository: DiscoveryRepository by lazy { DiscoveryRepository() }
    val trailRepository: TrailDiscoveryRepository by lazy {
        TrailDiscoveryRepository(database.readingTrailDao(), discoveryRepository)
    }

    override fun onCreate() {
        super.onCreate()
        instance = this
        DownloadNotificationHelper.ensureChannel(this)
    }

    companion object {
        @Volatile
        private var instance: QuadriBoxApplication? = null

        fun getInstance(context: android.content.Context): QuadriBoxApplication {
            return instance ?: (context.applicationContext as QuadriBoxApplication)
        }
    }
}
