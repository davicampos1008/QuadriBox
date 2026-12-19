package com.example.ui.screens

import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.CloudSync
import androidx.compose.material.icons.filled.Devices
import androidx.compose.material.icons.filled.FolderCopy
import androidx.compose.material.icons.filled.Login
import androidx.compose.material.icons.filled.SystemUpdate
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.repeatOnLifecycle
import com.example.R
import com.example.data.remote.AppUpdateChecker
import com.example.data.remote.AppUpdateInfo
import com.example.data.remote.FirebaseAuthHelper
import com.example.data.remote.GoogleSignInOutcome
import com.example.ui.components.UpdateAvailableAlertDialog
import com.example.ui.components.UpdateCheckerSheet
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

@Composable
fun GoogleAuthScreen(
    savedGithubRepo: String = "",
    onSaveGithubRepo: (String) -> Unit = {},
    onSignedIn: () -> Unit = {}
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val firebaseReady = remember { FirebaseAuthHelper.isFirebaseConfigured(context) }
    val signingDiag = remember { FirebaseAuthHelper.inspectSigningDiagnostic(context) }
    var isLoading by remember { mutableStateOf(false) }
    var isCheckingAutoSignIn by remember { mutableStateOf(firebaseReady) }
    var errorMessage by remember { mutableStateOf<String?>(null) }
    var sha1CopiedFeedback by remember { mutableStateOf(false) }

    // Allow checking GitHub releases directly from the auth screen + silent 5-second auto-check
    val lifecycleOwner = LocalLifecycleOwner.current
    var showUpdateSheet by remember { mutableStateOf(false) }
    var githubRepoInput by remember(savedGithubRepo) {
        mutableStateOf(AppUpdateChecker.resolveEffectiveRepo(savedGithubRepo))
    }
    var isCheckingUpdate by remember { mutableStateOf(false) }
    var updateInfo by remember { mutableStateOf<AppUpdateInfo?>(null) }
    var updateError by remember { mutableStateOf<String?>(null) }
    var dismissedPromptVersionCode by rememberSaveable { mutableIntStateOf(0) }

    LaunchedEffect(githubRepoInput, lifecycleOwner) {
        if (githubRepoInput.isBlank()) return@LaunchedEffect
        lifecycleOwner.lifecycle.repeatOnLifecycle(Lifecycle.State.STARTED) {
            while (true) {
                val fresh = AppUpdateChecker.checkVersionLightweight(context, githubRepoInput)
                if (fresh != null) {
                    updateInfo = fresh
                }
                delay(5_000L)
            }
        }
    }

    // Silent auto sign-in for returning users
    LaunchedEffect(firebaseReady) {
        if (!firebaseReady) {
            isCheckingAutoSignIn = false
            return@LaunchedEffect
        }
        val user = FirebaseAuthHelper.attemptAutoSignIn(context)
        isCheckingAutoSignIn = false
        if (user != null) {
            onSignedIn()
        }
    }

    val startInteractiveSignIn: () -> Unit = {
        scope.launch {
            isLoading = true
            errorMessage = null
            sha1CopiedFeedback = false
            when (val outcome = FirebaseAuthHelper.signInWithGoogleInteractive(context)) {
                is GoogleSignInOutcome.Success -> {
                    isLoading = false
                    onSignedIn()
                }
                GoogleSignInOutcome.Cancelled -> {
                    isLoading = false
                }
                is GoogleSignInOutcome.Error -> {
                    isLoading = false
                    errorMessage = outcome.message
                }
            }
        }
    }

    Surface(
        modifier = Modifier.fillMaxSize(),
        color = MaterialTheme.colorScheme.background
    ) {
        Box(
            modifier = Modifier
                .fillMaxSize()
                .statusBarsPadding()
                .padding(horizontal = 20.dp, vertical = 20.dp),
            contentAlignment = Alignment.Center
        ) {
            Column(
                modifier = Modifier
                    .widthIn(max = 520.dp)
                    .fillMaxWidth()
                    .verticalScroll(rememberScrollState()),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(18.dp)
            ) {
                // Hero Artwork Card
                Surface(
                    shape = MaterialTheme.shapes.extraLarge,
                    color = MaterialTheme.colorScheme.surfaceContainer,
                    modifier = Modifier
                        .fillMaxWidth()
                        .border(
                            1.dp,
                            MaterialTheme.colorScheme.outlineVariant,
                            MaterialTheme.shapes.extraLarge
                        )
                ) {
                    Column {
                        Box(
                            modifier = Modifier
                                .fillMaxWidth()
                                .aspectRatio(16f / 9f)
                        ) {
                            Image(
                                painter = painterResource(id = R.drawable.img_empty_shelf_1797429898567),
                                contentDescription = stringResource(R.string.cd_empty_shelf_art),
                                contentScale = ContentScale.Crop,
                                modifier = Modifier.fillMaxSize()
                            )
                            Box(
                                modifier = Modifier
                                    .fillMaxSize()
                                    .background(
                                        Brush.verticalGradient(
                                            colors = listOf(Color(0x220B0D14), Color(0xEA12141C))
                                        )
                                    )
                            )
                            Column(
                                modifier = Modifier
                                    .align(Alignment.BottomStart)
                                    .padding(18.dp)
                            ) {
                                Surface(
                                    shape = RoundedCornerShape(8.dp),
                                    color = MaterialTheme.colorScheme.primary
                                ) {
                                    Text(
                                        text = "ESTANTE NA NUVEM FIREBASE",
                                        style = MaterialTheme.typography.labelSmall,
                                        fontWeight = FontWeight.Bold,
                                        color = MaterialTheme.colorScheme.onPrimary,
                                        modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp)
                                    )
                                }
                                Spacer(modifier = Modifier.height(6.dp))
                                Text(
                                    text = stringResource(R.string.app_name),
                                    style = MaterialTheme.typography.headlineLarge,
                                    color = Color.White,
                                    fontWeight = FontWeight.Bold
                                )
                                Text(
                                    text = "Suas HQs, capas, links e leituras em todos os aparelhos",
                                    style = MaterialTheme.typography.bodyMedium,
                                    color = Color.White.copy(alpha = 0.88f)
                                )
                            }
                        }

                        Column(
                            modifier = Modifier.padding(20.dp),
                            verticalArrangement = Arrangement.spacedBy(12.dp)
                        ) {
                            AuthBenefitRow(
                                icon = Icons.Default.CloudSync,
                                title = "Backup automático de links e capas",
                                subtitle = "Toda HQ puxada salva o link, a capa e o progresso na sua conta."
                            )
                            AuthBenefitRow(
                                icon = Icons.Default.Devices,
                                title = "Sincronização entre aparelhos",
                                subtitle = "Entre na mesma conta Google em outro celular ou tablet e sua estante aparece pronta."
                            )
                            AuthBenefitRow(
                                icon = Icons.Default.FolderCopy,
                                title = "Pastas automáticas por universo",
                                subtitle = "Batman, Vingadores e Homem-Aranha ficam organizados em pastas e subpastas do 1º ao último."
                            )
                        }
                    }
                }

                if (!firebaseReady || errorMessage != null) {
                    Surface(
                        shape = MaterialTheme.shapes.medium,
                        color = MaterialTheme.colorScheme.errorContainer,
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Column(
                            modifier = Modifier.padding(14.dp),
                            verticalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            Text(
                                text = errorMessage ?: "Configuração do Firebase ausente neste APK do GitHub.",
                                style = MaterialTheme.typography.bodySmall,
                                fontWeight = FontWeight.Bold,
                                color = MaterialTheme.colorScheme.onErrorContainer
                            )
                            if (!firebaseReady) {
                                Text(
                                    text = "No GitHub, abra Settings → Secrets and variables → Actions → New repository secret, crie GOOGLE_SERVICES_JSON com o conteúdo de app/google-services.json e rode o Actions novamente.",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.onErrorContainer.copy(alpha = 0.92f)
                                )
                            } else if (signingDiag.isMismatch && !signingDiag.actualSha1Hex.isNullOrBlank()) {
                                val formattedSha1 = signingDiag.formatColons(signingDiag.actualSha1Hex)
                                OutlinedButton(
                                    onClick = {
                                        val clipboard = context.getSystemService(android.content.Context.CLIPBOARD_SERVICE)
                                            as? android.content.ClipboardManager
                                        clipboard?.setPrimaryClip(
                                            android.content.ClipData.newPlainText("QuadriBox SHA-1", formattedSha1)
                                        )
                                        sha1CopiedFeedback = true
                                    },
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .height(48.dp)
                                        .testTag("copy_apk_sha1_button")
                                ) {
                                    Text(
                                        if (sha1CopiedFeedback) "SHA-1 copiado!" else "Copiar SHA-1 deste APK"
                                    )
                                }
                            }
                        }
                    }
                }

                Button(
                    onClick = startInteractiveSignIn,
                    enabled = !isLoading && !isCheckingAutoSignIn,
                    shape = MaterialTheme.shapes.large,
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(54.dp)
                        .testTag("google_sign_in_button")
                ) {
                    if (isLoading || isCheckingAutoSignIn) {
                        CircularProgressIndicator(
                            modifier = Modifier.size(20.dp),
                            strokeWidth = 2.5.dp,
                            color = MaterialTheme.colorScheme.onPrimary
                        )
                        Spacer(modifier = Modifier.width(10.dp))
                        Text(
                            text = if (isCheckingAutoSignIn) "Verificando sua conta…" else "Conectando com Google…",
                            style = MaterialTheme.typography.titleMedium
                        )
                    } else {
                        Icon(Icons.Default.Login, contentDescription = null)
                        Spacer(modifier = Modifier.width(10.dp))
                        Text(
                            text = "Entrar com Conta Google",
                            style = MaterialTheme.typography.titleMedium,
                            fontWeight = FontWeight.Bold
                        )
                    }
                }

                OutlinedButton(
                    onClick = { showUpdateSheet = true },
                    shape = MaterialTheme.shapes.large,
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(48.dp)
                        .testTag("auth_check_apk_update_button")
                ) {
                    Icon(Icons.Default.SystemUpdate, contentDescription = null)
                    Spacer(modifier = Modifier.width(8.dp))
                    Text("Atualizações no GitHub")
                }

                Text(
                    text = "Escolha sua conta Google com 1 toque. Ao abrir qualquer HQ sincronizada, ela é baixada naquele aparelho para leitura rápida e dinâmica.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    textAlign = TextAlign.Center,
                    modifier = Modifier.padding(horizontal = 8.dp)
                )
            }
        }
    }

    val latestUpdate = updateInfo
    if (latestUpdate != null &&
        latestUpdate.hasUpdate &&
        latestUpdate.remoteVersionCode > dismissedPromptVersionCode &&
        !showUpdateSheet
    ) {
        UpdateAvailableAlertDialog(
            updateInfo = latestUpdate,
            onUpdateNow = { targetUrl ->
                dismissedPromptVersionCode = latestUpdate.remoteVersionCode
                com.example.ui.components.openSafeHttpsInBrowser(context, targetUrl)
            },
            onDismissLater = {
                dismissedPromptVersionCode = latestUpdate.remoteVersionCode
            }
        )
    }

    if (showUpdateSheet) {
        UpdateCheckerSheet(
            currentRepo = githubRepoInput,
            isChecking = isCheckingUpdate,
            updateInfo = updateInfo,
            errorMessage = updateError,
            onSaveAndCheckRepo = { repoRaw ->
                val clean = AppUpdateChecker.sanitizeRepoSlug(repoRaw)
                githubRepoInput = clean.ifBlank { repoRaw.trim() }
                if (clean.isNotBlank()) onSaveGithubRepo(clean)
                scope.launch {
                    isCheckingUpdate = true
                    updateError = null
                    val res = AppUpdateChecker.checkForUpdate(context, repoRaw)
                    isCheckingUpdate = false
                    res.onSuccess { info ->
                        updateInfo = info
                        updateError = null
                    }.onFailure { err ->
                        updateError = err.message ?: "Não foi possível verificar atualizações."
                    }
                }
            },
            onOpenReleaseInBrowser = { releaseUrl ->
                com.example.ui.components.openSafeHttpsInBrowser(context, releaseUrl)
            },
            onDismiss = { showUpdateSheet = false }
        )
    }
}

@Composable
private fun AuthBenefitRow(
    icon: ImageVector,
    title: String,
    subtitle: String
) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.Top,
        horizontalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        Surface(
            shape = RoundedCornerShape(10.dp),
            color = MaterialTheme.colorScheme.primaryContainer,
            modifier = Modifier.size(38.dp)
        ) {
            Box(contentAlignment = Alignment.Center) {
                Icon(
                    imageVector = icon,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.onPrimaryContainer,
                    modifier = Modifier.size(20.dp)
                )
            }
        }
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = title,
                style = MaterialTheme.typography.titleSmall,
                fontWeight = FontWeight.Bold
            )
            Text(
                text = subtitle,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
    }
}
