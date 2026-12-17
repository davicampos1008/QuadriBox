package com.example

import android.content.Intent
import android.net.Uri
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.core.content.IntentCompat
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.example.data.local.ReaderSettings
import com.example.data.notifications.DownloadNotificationHelper
import com.example.data.remote.FirebaseAuthHelper
import com.example.ui.QuadriBoxApp
import com.example.ui.screens.GoogleAuthScreen
import com.example.ui.theme.QuadriBoxTheme
import com.example.ui.viewmodel.DiscoverViewModel
import com.example.ui.viewmodel.DriveViewModel
import com.example.ui.viewmodel.LibraryViewModel
import com.example.ui.viewmodel.ReaderViewModel
import com.example.ui.viewmodel.TrailsViewModel
import com.google.firebase.Firebase
import com.google.firebase.auth.auth
import kotlinx.coroutines.launch

class MainActivity : ComponentActivity() {

    private var incomingUri by mutableStateOf<Uri?>(null)
    private var incomingSharedLink by mutableStateOf<String?>(null)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()

        incomingUri = extractIncomingComicUri(intent)
        incomingSharedLink = extractIncomingSharedLink(intent)

        val app = QuadriBoxApplication.getInstance(applicationContext)
        DownloadNotificationHelper.ensureChannel(applicationContext)

        val comicRepository = app.comicRepository
        val discoveryRepository = app.discoveryRepository
        val trailRepository = app.trailRepository
        val readerPreferences = app.readerPreferences

        val factory = object : ViewModelProvider.Factory {
            @Suppress("UNCHECKED_CAST")
            override fun <T : ViewModel> create(modelClass: Class<T>): T = when {
                modelClass.isAssignableFrom(LibraryViewModel::class.java) ->
                    LibraryViewModel(comicRepository, discoveryRepository, readerPreferences) as T
                modelClass.isAssignableFrom(TrailsViewModel::class.java) ->
                    TrailsViewModel(trailRepository, comicRepository, readerPreferences) as T
                modelClass.isAssignableFrom(DriveViewModel::class.java) ->
                    DriveViewModel(applicationContext, comicRepository, readerPreferences) as T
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
            val scope = rememberCoroutineScope()
            var currentUser by remember {
                mutableStateOf(FirebaseAuthHelper.currentUserOrNull(applicationContext))
            }
            androidx.compose.runtime.DisposableEffect(Unit) {
                if (!FirebaseAuthHelper.isFirebaseConfigured(applicationContext)) {
                    onDispose { }
                } else {
                    val listener = com.google.firebase.auth.FirebaseAuth.AuthStateListener { auth ->
                        currentUser = auth.currentUser
                    }
                    Firebase.auth.addAuthStateListener(listener)
                    onDispose { Firebase.auth.removeAuthStateListener(listener) }
                }
            }

            QuadriBoxTheme(darkTheme = settings.darkTheme) {
                val signedInUser = currentUser
                if (signedInUser == null) {
                    GoogleAuthScreen(
                        savedGithubRepo = settings.githubUpdateRepo,
                        onSaveGithubRepo = { repo ->
                            scope.launch { readerPreferences.setGithubUpdateRepo(repo) }
                        },
                        onSignedIn = {
                            currentUser = FirebaseAuthHelper.currentUserOrNull(applicationContext)
                        }
                    )
                } else {
                    key(signedInUser.uid) {
                        QuadriBoxApp(
                            currentUser = signedInUser,
                            firestoreSyncRepository = app.firestoreSyncRepository,
                            comicRepository = comicRepository,
                            libraryViewModel = libraryViewModel,
                            trailsViewModel = trailsViewModel,
                            driveViewModel = driveViewModel,
                            discoverViewModel = discoverViewModel,
                            readerViewModel = readerViewModel,
                            readerPreferences = readerPreferences,
                            darkTheme = settings.darkTheme,
                            androidExportFolderLabel = settings.androidExportFolderLabel,
                            savedGithubRepo = settings.githubUpdateRepo,
                            onToggleTheme = {
                                scope.launch {
                                    readerPreferences.setDarkTheme(!settings.darkTheme)
                                }
                            },
                            onSignOut = {
                                scope.launch {
                                    FirebaseAuthHelper.signOutSafely(this@MainActivity)
                                }
                            },
                            incomingFileUri = incomingUri,
                            onConsumedIncomingUri = { incomingUri = null },
                            incomingSharedLink = incomingSharedLink,
                            onConsumedIncomingLink = { incomingSharedLink = null }
                        )
                    }
                }
            }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        extractIncomingComicUri(intent)?.let { incomingUri = it }
        extractIncomingSharedLink(intent)?.let { incomingSharedLink = it }
    }

    private fun extractIncomingComicUri(intent: Intent?): Uri? {
        if (intent == null) return null
        return when (intent.action) {
            Intent.ACTION_VIEW -> intent.data
            Intent.ACTION_SEND -> IntentCompat.getParcelableExtra(intent, Intent.EXTRA_STREAM, Uri::class.java)
            else -> null
        }
    }

    private fun extractIncomingSharedLink(intent: Intent?): String? {
        if (intent == null || intent.action != Intent.ACTION_SEND) return null
        if (intent.type != "text/plain") return null
        val sharedText = intent.getStringExtra(Intent.EXTRA_TEXT)?.trim().orEmpty()
        if (sharedText.isBlank()) return null
        val urlMatch = Regex("""https://[^\s"'<>]+""").find(sharedText)
        return urlMatch?.value?.trimEnd('.', ',', ';', ')')
    }
}
