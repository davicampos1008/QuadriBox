package com.example

import android.content.Intent
import android.net.Uri
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.core.content.IntentCompat
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.example.data.archive.ComicArchiveEngine
import com.example.data.local.QuadriBoxDatabase
import com.example.data.local.ReaderPreferences
import com.example.data.local.ReaderSettings
import com.example.data.notifications.DownloadNotificationHelper
import com.example.data.repository.ComicRepository
import com.example.data.repository.DiscoveryRepository
import com.example.data.repository.TrailDiscoveryRepository
import com.example.ui.QuadriBoxApp
import com.example.ui.theme.QuadriBoxTheme
import com.example.ui.viewmodel.DiscoverViewModel
import com.example.ui.viewmodel.DriveViewModel
import com.example.ui.viewmodel.LibraryViewModel
import com.example.ui.viewmodel.ReaderViewModel
import com.example.ui.viewmodel.TrailsViewModel
import kotlinx.coroutines.launch

class MainActivity : ComponentActivity() {

    private var incomingUri by mutableStateOf<Uri?>(null)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()

        incomingUri = extractIncomingComicUri(intent)

        val appContext = applicationContext
        DownloadNotificationHelper.ensureChannel(appContext)
        val database = QuadriBoxDatabase.getInstance(appContext)
        val archiveEngine = ComicArchiveEngine(appContext)
        val readerPreferences = ReaderPreferences(appContext)
        val comicRepository = ComicRepository(appContext, database.comicDao(), archiveEngine, readerPreferences)
        val discoveryRepository = DiscoveryRepository()
        val trailRepository = TrailDiscoveryRepository(database.readingTrailDao(), discoveryRepository)

        val factory = object : ViewModelProvider.Factory {
            @Suppress("UNCHECKED_CAST")
            override fun <T : ViewModel> create(modelClass: Class<T>): T = when {
                modelClass.isAssignableFrom(LibraryViewModel::class.java) ->
                    LibraryViewModel(comicRepository, discoveryRepository, readerPreferences) as T
                modelClass.isAssignableFrom(TrailsViewModel::class.java) ->
                    TrailsViewModel(trailRepository, comicRepository, readerPreferences) as T
                modelClass.isAssignableFrom(DriveViewModel::class.java) ->
                    DriveViewModel(comicRepository, readerPreferences) as T
                modelClass.isAssignableFrom(DiscoverViewModel::class.java) ->
                    DiscoverViewModel(comicRepository, discoveryRepository, readerPreferences) as T
                modelClass.isAssignableFrom(ReaderViewModel::class.java) ->
                    ReaderViewModel(comicRepository, readerPreferences, trailRepository, discoveryRepository) as T
                else -> throw IllegalArgumentException("Unknown ViewModel: ${modelClass.name}")
            }
        }

        val libraryViewModel = ViewModelProvider(this, factory)[LibraryViewModel::class.java]
        val trailsViewModel = ViewModelProvider(this, factory)[TrailsViewModel::class.java]
        val driveViewModel = ViewModelProvider(this, factory)[DriveViewModel::class.java]
        val discoverViewModel = ViewModelProvider(this, factory)[DiscoverViewModel::class.java]
        val readerViewModel = ViewModelProvider(this, factory)[ReaderViewModel::class.java]

        setContent {
            val loadedSettings by readerPreferences.settingsFlow.collectAsStateWithLifecycle(
                initialValue = null
            )
            val settings = loadedSettings ?: ReaderSettings()
            val showFirstRunShortcutPrompt = loadedSettings != null && !settings.homeShortcutPromptShown
            val scope = rememberCoroutineScope()

            QuadriBoxTheme(darkTheme = settings.darkTheme) {
                QuadriBoxApp(
                    libraryViewModel = libraryViewModel,
                    trailsViewModel = trailsViewModel,
                    driveViewModel = driveViewModel,
                    discoverViewModel = discoverViewModel,
                    readerViewModel = readerViewModel,
                    darkTheme = settings.darkTheme,
                    androidExportFolderLabel = settings.androidExportFolderLabel,
                    showFirstRunShortcutPrompt = showFirstRunShortcutPrompt,
                    onDismissFirstRunShortcutPrompt = {
                        scope.launch {
                            readerPreferences.markHomeShortcutPromptShown()
                        }
                    },
                    onToggleTheme = {
                        scope.launch {
                            readerPreferences.setDarkTheme(!settings.darkTheme)
                        }
                    },
                    incomingFileUri = incomingUri,
                    onConsumedIncomingUri = { incomingUri = null }
                )
            }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        extractIncomingComicUri(intent)?.let { incomingUri = it }
    }

    private fun extractIncomingComicUri(intent: Intent?): Uri? {
        if (intent == null) return null
        return when (intent.action) {
            Intent.ACTION_VIEW -> intent.data
            Intent.ACTION_SEND -> IntentCompat.getParcelableExtra(intent, Intent.EXTRA_STREAM, Uri::class.java)
            else -> null
        }
    }
}
