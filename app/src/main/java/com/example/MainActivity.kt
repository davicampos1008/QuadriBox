package com.example

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.view.KeyEvent
import android.view.WindowManager
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import androidx.core.content.IntentCompat
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.example.data.local.LastSectionSnapshotStore
import com.example.data.local.LibraryViewMode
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
import com.example.util.CrashGuard
import com.google.firebase.Firebase
import com.google.firebase.auth.auth
import kotlinx.coroutines.launch

class MainActivity : ComponentActivity() {

    private var incomingUri by mutableStateOf<Uri?>(null)
    private var incomingSharedLink by mutableStateOf<String?>(null)
    private var incomingOpenComicId by mutableStateOf<Long?>(null)
    private var isWindowFocused by mutableStateOf(true)
    private var isActivityPaused by mutableStateOf(false)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()

        incomingUri = extractIncomingComicUri(intent)
        incomingSharedLink = extractIncomingSharedLink(intent)
        incomingOpenComicId = extractNotificationOpenComicId(intent)

        val app = QuadriBoxApplication.getInstance(applicationContext)
        runCatching { DownloadNotificationHelper.ensureChannel(applicationContext) }

        val comicRepository = app.comicRepository
        val discoveryRepository = app.discoveryRepository
        val trailRepository = app.trailRepository
        val readerPreferences = app.readerPreferences
        val initialSnapshot = LastSectionSnapshotStore.getOrLoadFast(applicationContext)

        val factory = object : ViewModelProvider.Factory {
            @Suppress("UNCHECKED_CAST")
            override fun <T : ViewModel> create(modelClass: Class<T>): T = when {
                modelClass.isAssignableFrom(LibraryViewModel::class.java) ->
                    LibraryViewModel(
                        comicRepository = comicRepository,
                        discoveryRepository = discoveryRepository,
                        readerPreferences = readerPreferences,
                        appContext = applicationContext,
                        initialSnapshot = initialSnapshot
                    ) as T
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
            val initialSettings = remember(initialSnapshot) {
                initialSnapshot?.let { snap ->
                    ReaderSettings(
                        darkTheme = snap.darkTheme,
                        hasHiddenPassword = snap.hasHiddenPassword,
                        libraryViewMode = LibraryViewMode.fromString(snap.viewMode),
                        lastActiveTabRoute = snap.lastActiveTabRoute,
                        lastLibraryFilter = snap.libraryFilter,
                        lastLibrarySort = snap.librarySort,
                        lastLibraryGroupBySeries = snap.groupBySeries,
                        lastLibraryFolderPath = snap.folderPath
                    )
                }
            }
            val loadedSettings by readerPreferences.settingsFlow.collectAsStateWithLifecycle(
                initialValue = initialSettings
            )
            val settings = loadedSettings ?: ReaderSettings()
            val scope = rememberCoroutineScope()
            var pendingCrashReport by remember {
                mutableStateOf(CrashGuard.consumeLastCrashReport(applicationContext))
            }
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
                    runCatching { Firebase.auth.addAuthStateListener(listener) }
                    onDispose {
                        runCatching { Firebase.auth.removeAuthStateListener(listener) }
                    }
                }
            }

            QuadriBoxTheme(darkTheme = settings.darkTheme) {
                var isPrivateVaultActive by remember { mutableStateOf(false) }
                LaunchedEffect(isPrivateVaultActive) {
                    if (isPrivateVaultActive) {
                        window.addFlags(WindowManager.LayoutParams.FLAG_SECURE)
                    } else {
                        window.clearFlags(WindowManager.LayoutParams.FLAG_SECURE)
                    }
                }
                val showPrivacyBlackout = isPrivateVaultActive && (!isWindowFocused || isActivityPaused)
                val signedInUser = currentUser
                val effectiveSettings = loadedSettings ?: initialSettings ?: ReaderSettings()
                Box(modifier = Modifier.fillMaxSize()) {
                    if (signedInUser == null) {
                        GoogleAuthScreen(
                            savedGithubRepo = effectiveSettings.githubUpdateRepo,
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
                                firestoreSyncRepositoryProvider = { app.firestoreSyncRepositoryOrNull },
                                comicRepository = comicRepository,
                                libraryViewModel = libraryViewModel,
                                trailsViewModel = trailsViewModel,
                                driveViewModel = driveViewModel,
                                discoverViewModel = discoverViewModel,
                                readerViewModel = readerViewModel,
                                readerPreferences = readerPreferences,
                                initialTabRoute = effectiveSettings.lastActiveTabRoute,
                                darkTheme = effectiveSettings.darkTheme,
                                androidExportFolderLabel = effectiveSettings.androidExportFolderLabel,
                                savedGithubRepo = effectiveSettings.githubUpdateRepo,
                                onToggleTheme = {
                                    scope.launch {
                                        readerPreferences.setDarkTheme(!effectiveSettings.darkTheme)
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
                                onConsumedIncomingLink = { incomingSharedLink = null },
                                incomingOpenComicId = incomingOpenComicId,
                                onConsumedOpenComicId = { incomingOpenComicId = null },
                                showPrivacyBlackout = showPrivacyBlackout,
                                onPrivateVaultActiveChanged = { active ->
                                    isPrivateVaultActive = active
                                }
                            )
                        }
                    }

                    if (showPrivacyBlackout) {
                        Box(
                            modifier = Modifier
                                .fillMaxSize()
                                .background(Color.Black)
                                .testTag("privacy_recents_blackout")
                        )
                    }
                }

                pendingCrashReport?.let { crash ->
                    AlertDialog(
                        onDismissRequest = { pendingCrashReport = null },
                        icon = {
                            Icon(
                                imageVector = Icons.Default.Warning,
                                contentDescription = null,
                                tint = MaterialTheme.colorScheme.error
                            )
                        },
                        title = {
                            Text("O app fechou na sessão anterior")
                        },
                        text = {
                            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                                Text(
                                    text = "Registramos o motivo (${crash.formattedTime}) para ajudar a diagnosticar qualquer falha:",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                                Surface(
                                    shape = MaterialTheme.shapes.small,
                                    color = MaterialTheme.colorScheme.surfaceContainerHigh,
                                    modifier = Modifier.heightIn(max = 220.dp)
                                ) {
                                    Text(
                                        text = crash.fullDetails,
                                        style = MaterialTheme.typography.labelSmall,
                                        modifier = Modifier
                                            .verticalScroll(rememberScrollState())
                                            .padding(10.dp)
                                    )
                                }
                            }
                        },
                        confirmButton = {
                            Button(
                                onClick = { pendingCrashReport = null },
                                modifier = Modifier
                                    .height(48.dp)
                                    .testTag("crash_report_close_button")
                            ) {
                                Text("Fechar")
                            }
                        },
                        dismissButton = {
                            OutlinedButton(
                                onClick = {
                                    val clipboard = getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
                                    clipboard?.setPrimaryClip(
                                        ClipData.newPlainText("QuadriBox Crash", crash.fullDetails)
                                    )
                                    Toast.makeText(
                                        this@MainActivity,
                                        "Relatório do erro copiado!",
                                        Toast.LENGTH_SHORT
                                    ).show()
                                },
                                modifier = Modifier
                                    .height(48.dp)
                                    .testTag("crash_report_copy_button")
                            ) {
                                Text("Copiar Erro")
                            }
                        }
                    )
                }
            }
        }
    }

    override fun onPause() {
        isActivityPaused = true
        super.onPause()
    }

    override fun onResume() {
        super.onResume()
        isActivityPaused = false
    }

    override fun onWindowFocusChanged(hasFocus: Boolean) {
        super.onWindowFocusChanged(hasFocus)
        isWindowFocused = hasFocus
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        extractIncomingComicUri(intent)?.let { incomingUri = it }
        extractIncomingSharedLink(intent)?.let { incomingSharedLink = it }
        extractNotificationOpenComicId(intent)?.let { incomingOpenComicId = it }
    }

    private fun extractNotificationOpenComicId(intent: Intent?): Long? {
        val comicId = intent?.getLongExtra(DownloadNotificationHelper.EXTRA_OPEN_COMIC_ID, -1L) ?: -1L
        return comicId.takeIf { it > 0L }
    }

    private fun extractIncomingComicUri(intent: Intent?): Uri? {
        if (intent == null) return null
        return when (intent.action) {
            Intent.ACTION_VIEW -> intent.data
            Intent.ACTION_SEND -> IntentCompat.getParcelableExtra(intent, Intent.EXTRA_STREAM, Uri::class.java)
            else -> null
        }
    }

    override fun dispatchKeyEvent(event: KeyEvent): Boolean {
        val handler = activeVolumeKeyHandler
        if (handler != null && (event.keyCode == KeyEvent.KEYCODE_VOLUME_DOWN || event.keyCode == KeyEvent.KEYCODE_VOLUME_UP)) {
            if (event.action == KeyEvent.ACTION_DOWN) {
                val handled = handler(event.keyCode == KeyEvent.KEYCODE_VOLUME_DOWN)
                if (handled) return true
            } else if (event.action == KeyEvent.ACTION_UP) {
                return true
            }
        }
        return super.dispatchKeyEvent(event)
    }

    private fun extractIncomingSharedLink(intent: Intent?): String? {
        if (intent == null || intent.action != Intent.ACTION_SEND) return null
        if (intent.type != "text/plain") return null
        val sharedText = intent.getStringExtra(Intent.EXTRA_TEXT)?.trim().orEmpty()
        if (sharedText.isBlank()) return null
        val urlMatch = Regex("""https://[^\s"'<>]+""").find(sharedText)
        return urlMatch?.value?.trimEnd('.', ',', ';', ')')
    }

    companion object {
        @Volatile
        var activeVolumeKeyHandler: ((isVolumeDown: Boolean) -> Boolean)? = null
    }
}
