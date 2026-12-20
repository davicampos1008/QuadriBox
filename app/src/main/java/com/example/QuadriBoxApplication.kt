package com.example

import android.app.Application
import coil.ImageLoader
import coil.ImageLoaderFactory
import coil.disk.DiskCache
import coil.memory.MemoryCache
import com.example.data.archive.ComicArchiveEngine
import com.example.data.local.LastSectionSnapshotStore
import com.example.data.local.QuadriBoxDatabase
import com.example.data.local.ReaderPreferences
import com.example.data.notifications.DownloadNotificationHelper
import com.example.data.remote.FirestoreComicSyncRepository
import com.example.data.repository.ComicRepository
import com.example.data.repository.DiscoveryRepository
import com.example.data.repository.TrailDiscoveryRepository
import com.example.util.CrashGuard
import com.google.firebase.FirebaseApp
import com.google.firebase.firestore.FirebaseFirestore
import java.io.File

/**
 * Application-scoped dependency container shared between MainActivity / ViewModels
 * and BackgroundImportService so background scans, unpacks, and downloads stay alive
 * even when the user switches screens or leaves the app.
 */
class QuadriBoxApplication : Application(), ImageLoaderFactory {

    val database: QuadriBoxDatabase by lazy { QuadriBoxDatabase.getInstance(this) }
    val archiveEngine: ComicArchiveEngine by lazy { ComicArchiveEngine(this) }
    val readerPreferences: ReaderPreferences by lazy { ReaderPreferences(this) }
    val firestore: FirebaseFirestore by lazy {
        FirebaseFirestore.getInstance(getString(R.string.firestore_database_id))
    }
    val firestoreSyncRepository: FirestoreComicSyncRepository by lazy {
        FirestoreComicSyncRepository(firestore)
    }
    val firestoreSyncRepositoryOrNull: FirestoreComicSyncRepository? by lazy {
        if (runCatching { FirebaseApp.getApps(this).isNotEmpty() }.getOrDefault(false)) {
            firestoreSyncRepository
        } else {
            null
        }
    }
    val comicRepository: ComicRepository by lazy {
        ComicRepository(
            context = this,
            comicDao = database.comicDao(),
            archiveEngine = archiveEngine,
            readerPreferences = readerPreferences,
            firestoreSyncRepositoryProvider = { firestoreSyncRepositoryOrNull }
        )
    }
    val discoveryRepository: DiscoveryRepository by lazy { DiscoveryRepository() }
    val trailRepository: TrailDiscoveryRepository by lazy {
        TrailDiscoveryRepository(database.readingTrailDao(), discoveryRepository)
    }

    override fun onCreate() {
        super.onCreate()
        CrashGuard.install(this)
        instance = this
        // Immediately warm up the tiny (<20 KB) binary offline snapshot & download history off Main Thread
        LastSectionSnapshotStore.warmUpAsync(this)
        com.example.data.repository.DownloadHistoryManager.warmUpAsync(this)
        runCatching { DownloadNotificationHelper.ensureChannel(this) }
    }

    override fun newImageLoader(): ImageLoader {
        return ImageLoader.Builder(this)
            .memoryCache {
                MemoryCache.Builder(this)
                    .maxSizePercent(0.15)
                    .build()
            }
            .diskCache {
                DiskCache.Builder()
                    .directory(File(cacheDir, "coil_covers_cache"))
                    .maxSizeBytes(150L * 1024L * 1024L)
                    .build()
            }
            .allowRgb565(true)
            .respectCacheHeaders(false)
            .crossfade(false)
            .build()
    }

    companion object {
        @Volatile
        private var instance: QuadriBoxApplication? = null

        fun getInstance(context: android.content.Context): QuadriBoxApplication {
            return instance ?: (context.applicationContext as QuadriBoxApplication)
        }
    }
}
