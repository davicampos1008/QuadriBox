package com.example.ui.components

import android.Manifest
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.provider.Settings
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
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
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import android.widget.Toast
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.AddToHomeScreen
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.FolderOpen
import androidx.compose.material.icons.filled.NotificationsActive
import androidx.compose.material.icons.filled.Public
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.filled.Share
import androidx.compose.material.icons.filled.VerifiedUser
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.example.data.notifications.DownloadNotificationHelper
import com.example.data.shortcuts.HomeShortcutHelper

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun AndroidPermissionsSheet(
    persistedFolderLabel: String?,
    onRequestAndroidFolderAccess: () -> Unit,
    onDismiss: () -> Unit
) {
    val context = LocalContext.current
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)

    var notificationsGranted by remember {
        mutableStateOf(DownloadNotificationHelper.hasNotificationPermission(context))
    }
    var notificationRequestedOnce by remember { mutableStateOf(false) }

    val notificationLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestPermission()
    ) { granted ->
        notificationsGranted = granted || DownloadNotificationHelper.hasNotificationPermission(context)
        notificationRequestedOnce = true
        if (notificationsGranted) {
            DownloadNotificationHelper.ensureChannel(context)
        }
    }

    val persistedSafCount = remember(persistedFolderLabel) {
        runCatching { context.contentResolver.persistedUriPermissions.size }.getOrDefault(0)
    }
    val hasFolderGrant = !persistedFolderLabel.isNullOrBlank() || persistedSafCount > 0

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState,
        containerColor = MaterialTheme.colorScheme.surface
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .verticalScroll(rememberScrollState())
                .navigationBarsPadding()
                .padding(horizontal = 20.dp, vertical = 8.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp)
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Icon(
                    imageVector = Icons.Default.VerifiedUser,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.primary
                )
                Column {
                    Text(
                        text = "Permissões e Acesso no Android",
                        style = MaterialTheme.typography.headlineSmall
                    )
                    Text(
                        text = "Configure os acessos nativos para uso 100% fluido no aparelho",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }

            // 1. Notifications (Android 13+ runtime permission)
            PermissionStatusCard(
                icon = Icons.Default.NotificationsActive,
                title = "Notificações de Download",
                subtitle = if (notificationsGranted) {
                    "Autorizado! Você será avisado quando uma HQ terminar de baixar."
                } else {
                    "Permite avisar quando downloads de CBR/CBZ terminarem em segundo plano."
                },
                isGranted = notificationsGranted,
                actionLabel = when {
                    notificationsGranted -> null
                    Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU && !notificationRequestedOnce -> "Permitir Notificações"
                    else -> "Abrir Ajustes do App"
                },
                actionTestTag = "permissions_request_notifications_button",
                onAction = {
                    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU && !notificationRequestedOnce) {
                        notificationLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
                    } else {
                        openAppSettings(context)
                    }
                }
            )

            // 2. Android Folder Access (SAF - Google Play compliant, works on Android 7-16)
            PermissionStatusCard(
                icon = Icons.Default.FolderOpen,
                title = "Pasta de Quadrinhos no Android",
                subtitle = if (hasFolderGrant) {
                    "Pasta autorizada: ${persistedFolderLabel ?: "Armazenamento do aparelho"}. O app salva e organiza séries automaticamente."
                } else {
                    "Autorize uma pasta do celular (ex: Downloads/HQs) pelo seletor seguro do Android para salvar e importar coleções."
                },
                isGranted = hasFolderGrant,
                actionLabel = if (hasFolderGrant) "Alterar Pasta Autorizada" else "Autorizar Pasta no Android",
                actionTestTag = "permissions_request_folder_button",
                onAction = {
                    onRequestAndroidFolderAccess()
                }
            )

            // 3. Network & Internet (Install-time normal permissions)
            PermissionStatusCard(
                icon = Icons.Default.Public,
                title = "Internet, Capas, Trilhas e Streaming",
                subtitle = "Acesso à rede ativo para buscar campanhas, baixar capas, ler online e sincronizar Google Drive.",
                isGranted = true,
                actionLabel = null,
                actionTestTag = "permissions_network_status",
                onAction = {}
            )

            // 4. Open / Share CBR & CBZ from other apps
            PermissionStatusCard(
                icon = Icons.Default.Share,
                title = "Abrir e Receber .CBR / .CBZ",
                subtitle = "Registrado no Android para abrir quadrinhos tocando neles ou usando Compartilhar → QuadriBox no Drive e Arquivos.",
                isGranted = true,
                actionLabel = null,
                actionTestTag = "permissions_intent_status",
                onAction = {}
            )

            // 5. Home Screen Shortcut (Área de Trabalho)
            PermissionStatusCard(
                icon = Icons.Default.AddToHomeScreen,
                title = "Atalho na Tela Inicial (Área de Trabalho)",
                subtitle = "Crie ou recrie o ícone do QuadriBox diretamente na tela inicial do seu Android.",
                isGranted = false,
                actionLabel = "Criar Atalho na Tela Inicial",
                actionTestTag = "permissions_create_shortcut_button",
                onAction = {
                    val ok = HomeShortcutHelper.requestPinAppShortcut(context)
                    if (!ok) {
                        Toast.makeText(
                            context,
                            "Seu launcher atual não suporta fixar atalho automaticamente.",
                            Toast.LENGTH_LONG
                        ).show()
                    }
                }
            )

            HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)

            OutlinedButton(
                onClick = { openAppSettings(context) },
                modifier = Modifier
                    .fillMaxWidth()
                    .testTag("permissions_open_system_settings_button")
            ) {
                Icon(Icons.Default.Settings, contentDescription = null, modifier = Modifier.size(18.dp))
                Spacer(Modifier.width(8.dp))
                Text("Abrir Configurações do QuadriBox no Android")
            }

            Spacer(modifier = Modifier.height(8.dp))
        }
    }
}

@Composable
private fun PermissionStatusCard(
    icon: ImageVector,
    title: String,
    subtitle: String,
    isGranted: Boolean,
    actionLabel: String?,
    actionTestTag: String,
    onAction: () -> Unit
) {
    Surface(
        shape = RoundedCornerShape(16.dp),
        color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.55f),
        modifier = Modifier.fillMaxWidth()
    ) {
        Column(
            modifier = Modifier.padding(14.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Icon(
                    imageVector = icon,
                    contentDescription = null,
                    tint = if (isGranted) MaterialTheme.colorScheme.tertiary else MaterialTheme.colorScheme.secondary
                )
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = title,
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.SemiBold
                    )
                    Text(
                        text = subtitle,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
                if (isGranted) {
                    Icon(
                        imageVector = Icons.Default.CheckCircle,
                        contentDescription = "Autorizado",
                        tint = MaterialTheme.colorScheme.tertiary,
                        modifier = Modifier.size(20.dp)
                    )
                }
            }

            if (actionLabel != null) {
                if (isGranted) {
                    OutlinedButton(
                        onClick = onAction,
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag(actionTestTag)
                    ) {
                        Text(actionLabel)
                    }
                } else {
                    Button(
                        onClick = onAction,
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag(actionTestTag)
                    ) {
                        Text(actionLabel)
                    }
                }
            }
        }
    }
}

private fun openAppSettings(context: Context) {
    runCatching {
        val intent = Intent(
            Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
            Uri.fromParts("package", context.packageName, null)
        ).apply {
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        context.startActivity(intent)
    }
}
