package com.example.ui.components

import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.OpenInNew
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.SystemUpdate
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.example.BuildConfig
import com.example.data.remote.AppUpdateInfo

/**
 * Bottom sheet showing the current QuadriBox version, GitHub repository slug, live update check
 * status, signing compatibility indicator, and 1-tap jump to the GitHub Release page.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun UpdateCheckerSheet(
    currentRepo: String,
    isChecking: Boolean,
    updateInfo: AppUpdateInfo?,
    errorMessage: String?,
    onSaveAndCheckRepo: (String) -> Unit,
    onOpenReleaseInBrowser: (String) -> Unit,
    onDismiss: () -> Unit
) {
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    var repoInput by remember(currentRepo) { mutableStateOf(currentRepo) }

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState,
        containerColor = MaterialTheme.colorScheme.surface
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .navigationBarsPadding()
                .padding(horizontal = 20.dp, vertical = 10.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Icon(
                    imageVector = Icons.Default.SystemUpdate,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.primary
                )
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = "Atualizações do GitHub",
                        style = MaterialTheme.typography.headlineSmall
                    )
                    Text(
                        text = "Instalado: v${BuildConfig.VERSION_NAME} (Build ${BuildConfig.VERSION_CODE})",
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }

            OutlinedTextField(
                value = repoInput,
                onValueChange = { repoInput = it },
                label = { Text("Repositório GitHub (usuario/repositorio)") },
                placeholder = { Text("ex: meuusuario/QuadriBox") },
                singleLine = true,
                modifier = Modifier
                    .fillMaxWidth()
                    .testTag("update_repo_input")
            )

            OutlinedButton(
                onClick = { onSaveAndCheckRepo(repoInput) },
                enabled = !isChecking && repoInput.isNotBlank(),
                modifier = Modifier
                    .fillMaxWidth()
                    .height(48.dp)
                    .testTag("update_check_now_button")
            ) {
                if (isChecking) {
                    CircularProgressIndicator(modifier = Modifier.size(18.dp), strokeWidth = 2.dp)
                    Spacer(modifier = Modifier.width(8.dp))
                    Text("Verificando nova versão no GitHub…")
                } else {
                    Icon(Icons.Default.Refresh, contentDescription = null, modifier = Modifier.size(18.dp))
                    Spacer(modifier = Modifier.width(8.dp))
                    Text("Verificar Atualização Agora")
                }
            }

            if (!errorMessage.isNullOrBlank()) {
                Surface(
                    shape = RoundedCornerShape(12.dp),
                    color = MaterialTheme.colorScheme.errorContainer.copy(alpha = 0.35f),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Text(
                        text = errorMessage,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.error,
                        modifier = Modifier.padding(12.dp)
                    )
                }
            }

            val directReleaseUrl = remember(repoInput) {
                com.example.data.remote.AppUpdateChecker.buildDirectReleaseUrl(repoInput)
            }
            if (updateInfo == null && directReleaseUrl != null) {
                Button(
                    onClick = { onOpenReleaseInBrowser(directReleaseUrl) },
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(48.dp)
                        .testTag("update_open_direct_release_button")
                ) {
                    Icon(Icons.AutoMirrored.Filled.OpenInNew, contentDescription = null, modifier = Modifier.size(18.dp))
                    Spacer(modifier = Modifier.width(8.dp))
                    Text("Abrir Releases no GitHub (Direto)")
                }
            }

            Text(
                text = "O QuadriBox verifica todas as versões publicadas no GitHub e puxa sempre a última versão disponível. Suas HQs, capas, pastas e progresso sincronizam automaticamente na nuvem.",
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )

            if (updateInfo != null) {
                Surface(
                    shape = RoundedCornerShape(14.dp),
                    color = MaterialTheme.colorScheme.surfaceContainer,
                    modifier = Modifier
                        .fillMaxWidth()
                        .border(
                            1.dp,
                            if (updateInfo.hasUpdate) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.outlineVariant,
                            RoundedCornerShape(14.dp)
                        )
                ) {
                    Column(
                        modifier = Modifier.padding(14.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            Icon(
                                imageVector = if (updateInfo.hasUpdate) Icons.Default.SystemUpdate else Icons.Default.CheckCircle,
                                contentDescription = null,
                                tint = if (updateInfo.hasUpdate) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.secondary
                            )
                            Text(
                                text = if (updateInfo.hasUpdate) {
                                    "Última versão disponível: v${updateInfo.remoteVersionName} (Build ${updateInfo.remoteVersionCode})"
                                } else {
                                    "Você já está na última versão (v${updateInfo.currentVersionName})"
                                },
                                style = MaterialTheme.typography.titleSmall,
                                fontWeight = FontWeight.Bold
                            )
                        }

                        if (updateInfo.signatureMatches == true) {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(6.dp)
                            ) {
                                Icon(
                                    imageVector = Icons.Default.CheckCircle,
                                    contentDescription = null,
                                    tint = MaterialTheme.colorScheme.secondary,
                                    modifier = Modifier.size(16.dp)
                                )
                                Text(
                                    text = "Assinatura compatível! Ao instalar, o Android atualiza por cima mantendo suas HQs e dados sem conflito.",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.secondary
                                )
                            }
                        } else if (updateInfo.signatureMatches == false) {
                            Row(
                                verticalAlignment = Alignment.Top,
                                horizontalArrangement = Arrangement.spacedBy(6.dp)
                            ) {
                                Icon(
                                    imageVector = Icons.Default.Warning,
                                    contentDescription = null,
                                    tint = MaterialTheme.colorScheme.error,
                                    modifier = Modifier.size(16.dp)
                                )
                                Text(
                                    text = "Este APK instalado no celular usa uma chave antiga diferente da chave fixa atual do GitHub. Por segurança do Android, desinstale esta versão antiga 1 única vez antes de instalar a nova — todas as atualizações seguintes serão automáticas sem conflito!",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                        }

                        val primaryUrl = if (updateInfo.hasUpdate && !updateInfo.directApkUrl.isNullOrBlank()) {
                            updateInfo.directApkUrl
                        } else {
                            updateInfo.releaseHtmlUrl
                        }
                        Button(
                            onClick = { onOpenReleaseInBrowser(primaryUrl) },
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(48.dp)
                                .testTag("update_open_github_release_button")
                        ) {
                            Icon(Icons.AutoMirrored.Filled.OpenInNew, contentDescription = null, modifier = Modifier.size(18.dp))
                            Spacer(modifier = Modifier.width(8.dp))
                            Text(
                                if (updateInfo.hasUpdate) "Baixar Última Versão (v${updateInfo.remoteVersionName})" else "Abrir Release no GitHub"
                            )
                        }

                        if (updateInfo.hasUpdate && !updateInfo.directApkUrl.isNullOrBlank()) {
                            OutlinedButton(
                                onClick = { onOpenReleaseInBrowser(updateInfo.releaseHtmlUrl) },
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .height(48.dp)
                                    .testTag("update_view_release_notes_button")
                            ) {
                                Text("Ver página da Release no GitHub")
                            }
                        }
                    }
                }
            }

            Spacer(modifier = Modifier.height(6.dp))
        }
    }
}

/**
 * Automatic Material 3 alert dialog triggered whenever the silent 5-second update checker detects
 * a newer QuadriBox build published on GitHub Releases. Opens the direct APK / release URL in the
 * system browser (Play-Policy compliant, zero in-app APK execution).
 */
@Composable
fun UpdateAvailableAlertDialog(
    updateInfo: AppUpdateInfo,
    onUpdateNow: (String) -> Unit,
    onDismissLater: () -> Unit
) {
    val targetUrl = updateInfo.directApkUrl?.takeIf { it.isNotBlank() } ?: updateInfo.releaseHtmlUrl

    AlertDialog(
        onDismissRequest = onDismissLater,
        icon = {
            Icon(
                imageVector = Icons.Default.SystemUpdate,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.primary
            )
        },
        title = {
            Text(
                text = "Nova atualização disponível!",
                style = MaterialTheme.typography.headlineSmall
            )
        },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text(
                    text = "A versão v${updateInfo.remoteVersionName} (Build ${updateInfo.remoteVersionCode}) do QuadriBox já está disponível no GitHub.",
                    style = MaterialTheme.typography.bodyMedium
                )
                Text(
                    text = "Versão atual: v${updateInfo.currentVersionName} (Build ${updateInfo.currentVersionCode})",
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                if (updateInfo.signatureMatches == true) {
                    Surface(
                        shape = RoundedCornerShape(10.dp),
                        color = MaterialTheme.colorScheme.secondaryContainer.copy(alpha = 0.45f),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Row(
                            modifier = Modifier.padding(10.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            Icon(
                                imageVector = Icons.Default.CheckCircle,
                                contentDescription = null,
                                tint = MaterialTheme.colorScheme.secondary,
                                modifier = Modifier.size(18.dp)
                            )
                            Text(
                                text = "Atualiza por cima mantendo suas HQs, contas e progresso.",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSecondaryContainer
                            )
                        }
                    }
                } else if (updateInfo.signatureMatches == false) {
                    Surface(
                        shape = RoundedCornerShape(10.dp),
                        color = MaterialTheme.colorScheme.errorContainer.copy(alpha = 0.35f),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Row(
                            modifier = Modifier.padding(10.dp),
                            verticalAlignment = Alignment.Top,
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            Icon(
                                imageVector = Icons.Default.Warning,
                                contentDescription = null,
                                tint = MaterialTheme.colorScheme.error,
                                modifier = Modifier.size(18.dp)
                            )
                            Text(
                                text = "Esta versão usa uma chave antiga diferente. Desinstale 1 única vez antes de instalar a nova.",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                    }
                }
            }
        },
        confirmButton = {
            Button(
                onClick = { onUpdateNow(targetUrl) },
                modifier = Modifier
                    .height(48.dp)
                    .testTag("update_alert_confirm_button")
            ) {
                Icon(
                    imageVector = Icons.AutoMirrored.Filled.OpenInNew,
                    contentDescription = null,
                    modifier = Modifier.size(18.dp)
                )
                Spacer(modifier = Modifier.width(6.dp))
                Text("Atualizar Agora")
            }
        },
        dismissButton = {
            TextButton(
                onClick = onDismissLater,
                modifier = Modifier
                    .height(48.dp)
                    .testTag("update_alert_dismiss_button")
            ) {
                Text("Mais tarde")
            }
        }
    )
}
