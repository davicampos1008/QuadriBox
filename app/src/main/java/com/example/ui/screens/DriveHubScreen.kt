package com.example.ui.screens

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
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
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.AddToDrive
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.CloudDownload
import androidx.compose.material.icons.filled.ContentPaste
import androidx.compose.material.icons.filled.CreateNewFolder
import androidx.compose.material.icons.filled.ExpandLess
import androidx.compose.material.icons.filled.ExpandMore
import androidx.compose.material.icons.filled.FolderOpen
import androidx.compose.material.icons.filled.FolderSpecial
import androidx.compose.material.icons.filled.FolderZip
import androidx.compose.material.icons.filled.Link
import androidx.compose.material.icons.filled.VerifiedUser
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.example.R
import com.example.data.local.ComicEntity
import com.example.data.local.SaveDestination
import com.example.ui.components.ActiveTransfersBanner
import com.example.ui.components.ComicArtworkCover
import com.example.ui.components.DownsampledDrawableBanner
import com.example.ui.components.DriveInAppBrowserCard
import com.example.ui.viewmodel.DriveViewModel

@Composable
fun DriveHubScreen(
    viewModel: DriveViewModel,
    onConnectGoogleDrive: () -> Unit = {},
    onOpenInstalledDriveApp: () -> Unit = {},
    onPickFromDriveDocuments: () -> Unit,
    onPickFolderTree: () -> Unit,
    onPickAndroidDestinationFolder: () -> Unit,
    onOpenComicOrCloud: (ComicEntity) -> Unit
) {
    val uiState by viewModel.uiState.collectAsStateWithLifecycle()
    val snackbarHostState = remember { SnackbarHostState() }
    @Suppress("DEPRECATION")
    val clipboardManager = LocalClipboardManager.current
    var smartFolderExpanded by remember { mutableStateOf(false) }

    LaunchedEffect(uiState.statusMessage) {
        uiState.statusMessage?.let { message ->
            snackbarHostState.showSnackbar(message)
            viewModel.clearMessage()
        }
    }

    Scaffold(
        containerColor = MaterialTheme.colorScheme.background,
        snackbarHost = { SnackbarHost(snackbarHostState) }
    ) { innerPadding ->
        LazyColumn(
            modifier = Modifier
                .fillMaxSize()
                .statusBarsPadding(),
            contentPadding = PaddingValues(
                start = 16.dp,
                end = 16.dp,
                top = 8.dp,
                bottom = innerPadding.calculateBottomPadding() + 28.dp
            ),
            verticalArrangement = Arrangement.spacedBy(16.dp)
        ) {
            item {
                Column(modifier = Modifier.padding(top = 8.dp)) {
                    Text(
                        text = stringResource(R.string.drive_title),
                        style = MaterialTheme.typography.headlineLarge
                    )
                    Text(
                        text = stringResource(R.string.drive_subtitle),
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }

            if (uiState.activeTransfers.isNotEmpty()) {
                item { ActiveTransfersBanner(transfers = uiState.activeTransfers) }
            }

            // 1. ZERO-PERMISSION GOOGLE DRIVE LAUNCHER (OPEN DRIVE -> COPY LINK -> PASTE BELOW)
            item {
                Surface(
                    shape = MaterialTheme.shapes.extraLarge,
                    color = MaterialTheme.colorScheme.surfaceContainer,
                    modifier = Modifier
                        .fillMaxWidth()
                        .border(
                            1.dp,
                            MaterialTheme.colorScheme.secondary.copy(alpha = 0.55f),
                            MaterialTheme.shapes.extraLarge
                        )
                ) {
                    Column {
                        Box(
                            modifier = Modifier
                                .fillMaxWidth()
                                .aspectRatio(16f / 7.2f)
                        ) {
                            DownsampledDrawableBanner(
                                drawableResId = R.drawable.img_drive_hub_banner_1797429928038,
                                contentDescription = stringResource(R.string.cd_drive_banner),
                                modifier = Modifier.fillMaxSize()
                            )
                            Box(
                                modifier = Modifier
                                    .fillMaxSize()
                                    .background(
                                        Brush.verticalGradient(
                                            colors = listOf(Color(0x330B0D14), Color(0xE612151E))
                                        )
                                    )
                            )
                            Column(
                                modifier = Modifier
                                    .align(Alignment.BottomStart)
                                    .padding(16.dp)
                            ) {
                                Row(
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                                ) {
                                    Icon(
                                        imageVector = Icons.Default.VerifiedUser,
                                        contentDescription = null,
                                        tint = MaterialTheme.colorScheme.secondary,
                                        modifier = Modifier.size(16.dp)
                                    )
                                    Text(
                                        text = "GOOGLE DRIVE • MEU DRIVE + COMPARTILHADOS COMIGO",
                                        style = MaterialTheme.typography.labelSmall,
                                        color = MaterialTheme.colorScheme.secondary,
                                        fontWeight = FontWeight.Bold
                                    )
                                }
                                Text(
                                    text = if (uiState.isDriveConnected) {
                                        "Drive conectado direto no app"
                                    } else {
                                        "Permita acesso ao Drive para puxar links de amigos"
                                    },
                                    style = MaterialTheme.typography.titleLarge,
                                    color = Color.White
                                )
                            }
                        }

                        Column(
                            modifier = Modifier.padding(16.dp),
                            verticalArrangement = Arrangement.spacedBy(10.dp)
                        ) {
                            Text(
                                text = if (uiState.isDriveConnected) {
                                    "Conta autorizada (${uiState.connectedDriveEmail ?: "Google Drive"}). Pastas de amigos em \"Compartilhados comigo\", atalhos e links privados colados abaixo agora funcionam automaticamente!"
                                } else {
                                    "Autorize sua conta Google Drive direto aqui para acessar pastas compartilhadas por amigos (\"Compartilhados comigo\"), atalhos e links privados sem erro de pasta vazia."
                                },
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )

                            if (!uiState.isDriveConnected) {
                                Button(
                                    onClick = onConnectGoogleDrive,
                                    enabled = !uiState.isAuthorizingDrive,
                                    colors = ButtonDefaults.buttonColors(
                                        containerColor = MaterialTheme.colorScheme.primary,
                                        contentColor = MaterialTheme.colorScheme.onPrimary
                                    ),
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .height(52.dp)
                                        .testTag("drive_authorize_in_app_button")
                                ) {
                                    if (uiState.isAuthorizingDrive) {
                                        CircularProgressIndicator(
                                            strokeWidth = 2.dp,
                                            color = MaterialTheme.colorScheme.onPrimary,
                                            modifier = Modifier.size(18.dp)
                                        )
                                        Spacer(modifier = Modifier.width(8.dp))
                                        Text("Conectando Google Drive…", fontWeight = FontWeight.Bold)
                                    } else {
                                        Icon(Icons.Default.VerifiedUser, contentDescription = null)
                                        Spacer(modifier = Modifier.width(8.dp))
                                        Text("Conectar e Permitir Google Drive", fontWeight = FontWeight.Bold)
                                    }
                                }
                            }

                            OutlinedButton(
                                onClick = onOpenInstalledDriveApp,
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .height(48.dp)
                                    .testTag("drive_open_installed_app_button")
                            ) {
                                Icon(Icons.Default.AddToDrive, contentDescription = null, modifier = Modifier.size(18.dp))
                                Spacer(modifier = Modifier.width(8.dp))
                                Text("Abrir App do Google Drive")
                            }

                            OutlinedButton(
                                onClick = onPickFromDriveDocuments,
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .height(48.dp)
                                    .testTag("drive_open_native_picker")
                            ) {
                                Icon(
                                    imageVector = Icons.Default.FolderOpen,
                                    contentDescription = null,
                                    modifier = Modifier.size(18.dp)
                                )
                                Spacer(modifier = Modifier.width(8.dp))
                                Text("Ou Selecionar Arquivos pelo Seletor do Android")
                            }
                        }
                    }
                }
            }

            if (uiState.isDriveConnected) {
                item {
                    DriveInAppBrowserCard(
                        uiState = uiState,
                        onSwitchRootTab = viewModel::switchDriveRootTab,
                        onOpenFolder = viewModel::openDriveBrowserFolder,
                        onNavigateUp = viewModel::navigateDriveBrowserUp,
                        onNavigateBreadcrumb = viewModel::navigateDriveBreadcrumb,
                        onSearchQueryChange = viewModel::onDriveSearchQueryChange,
                        onRunSearch = viewModel::searchDriveBrowser,
                        onRefresh = viewModel::refreshDriveBrowser,
                        onCatalogFolder = viewModel::catalogDriveFolderInBackground,
                        onCatalogFile = viewModel::catalogSingleDriveFileInBackground,
                        onDisconnect = viewModel::disconnectDriveAccount
                    )
                }
            }

            // 2. SHARE LINK SCANNER (ONLINE-ONLY 0 MB + 1-TAP CLIPBOARD PASTE + BACKGROUND SERVICE)
            item {
                Surface(
                    shape = MaterialTheme.shapes.large,
                    color = MaterialTheme.colorScheme.surfaceContainer,
                    modifier = Modifier
                        .fillMaxWidth()
                        .border(1.dp, MaterialTheme.colorScheme.outlineVariant, MaterialTheme.shapes.large)
                ) {
                    Column(
                        modifier = Modifier.padding(16.dp),
                        verticalArrangement = Arrangement.spacedBy(12.dp)
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            Icon(
                                imageVector = Icons.Default.Link,
                                contentDescription = null,
                                tint = MaterialTheme.colorScheme.secondary
                            )
                            Text(
                                text = "Colar Link da Pasta e Puxar Itens (Online 0 MB)",
                                style = MaterialTheme.typography.titleMedium
                            )
                        }
                        Text(
                            text = "Cole aqui o link copiado do Google Drive (/drive/folders/… ou /file/d/…). O QuadriBox varre todas as subpastas em segundo plano, identifica .CBR, .CBZ, .PDF, .MOBI, .EPUB, .ZIP e .RAR e adiciona na estante + Firebase sem ocupar memória!",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )

                        OutlinedTextField(
                            value = uiState.shareLinkInput,
                            onValueChange = viewModel::onShareLinkChange,
                            placeholder = { Text("https://drive.google.com/drive/folders/… ou /file/d/…") },
                            singleLine = true,
                            shape = MaterialTheme.shapes.medium,
                            trailingIcon = {
                                if (uiState.shareLinkInput.isBlank()) {
                                    TextButton(
                                        onClick = {
                                            val clip = clipboardManager.getText()?.text
                                            viewModel.pasteShareLink(clip)
                                        },
                                        modifier = Modifier.testTag("drive_paste_link_button")
                                    ) {
                                        Icon(
                                            imageVector = Icons.Default.ContentPaste,
                                            contentDescription = "Colar link copiado",
                                            modifier = Modifier.size(16.dp)
                                        )
                                        Spacer(modifier = Modifier.width(4.dp))
                                        Text("Colar")
                                    }
                                } else {
                                    IconButton(
                                        onClick = { viewModel.onShareLinkChange("") },
                                        modifier = Modifier.testTag("drive_clear_link_button")
                                    ) {
                                        Icon(
                                            imageVector = Icons.Default.Close,
                                            contentDescription = "Limpar link"
                                        )
                                    }
                                }
                            },
                            keyboardOptions = KeyboardOptions(imeAction = ImeAction.Done),
                            keyboardActions = KeyboardActions(onDone = { viewModel.catalogFromDriveShareLinkInBackground() }),
                            modifier = Modifier
                                .fillMaxWidth()
                                .testTag("drive_link_input")
                        )

                        Button(
                            onClick = viewModel::catalogFromDriveShareLinkInBackground,
                            enabled = uiState.shareLinkInput.isNotBlank(),
                            colors = ButtonDefaults.buttonColors(
                                containerColor = MaterialTheme.colorScheme.tertiary,
                                contentColor = MaterialTheme.colorScheme.onTertiary
                            ),
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(50.dp)
                                .testTag("drive_link_download_button")
                        ) {
                            Icon(Icons.Default.CloudDownload, contentDescription = null)
                            Spacer(modifier = Modifier.width(8.dp))
                            Text("Varrer e Puxar Itens (Online 0 MB)")
                        }
                    }
                }
            }

            // 3. LOCAL FOLDER + BUILT-IN ZIP/RAR UNPACKER (RUNS IN BACKGROUND)
            item {
                Surface(
                    shape = MaterialTheme.shapes.large,
                    color = MaterialTheme.colorScheme.surfaceContainer,
                    modifier = Modifier
                        .fillMaxWidth()
                        .border(1.dp, MaterialTheme.colorScheme.outlineVariant, MaterialTheme.shapes.large)
                ) {
                    Column(
                        modifier = Modifier.padding(16.dp),
                        verticalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            Icon(
                                imageVector = Icons.Default.FolderZip,
                                contentDescription = null,
                                tint = MaterialTheme.colorScheme.primary
                            )
                            Text(
                                text = "Descompactador (.ZIP/.RAR) e Pastas do Aparelho",
                                style = MaterialTheme.typography.titleMedium
                            )
                        }
                        Text(
                            text = "Importe uma pasta inteira do celular ou selecione arquivos .CBR, .CBZ, .PDF, .MOBI, .EPUB ou pastas compactadas (.ZIP / .RAR). O descompactador extrai todas as HQs automaticamente em segundo plano!",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )

                        Button(
                            onClick = onPickFolderTree,
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(48.dp)
                                .testTag("drive_import_folder_button")
                        ) {
                            Icon(Icons.Default.CreateNewFolder, contentDescription = null)
                            Spacer(modifier = Modifier.width(8.dp))
                            Text("Importar Pasta do Aparelho + Subpastas")
                        }

                        OutlinedButton(
                            onClick = onPickFromDriveDocuments,
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(48.dp)
                                .testTag("drive_unpack_archive_button")
                        ) {
                            Icon(Icons.Default.FolderZip, contentDescription = null)
                            Spacer(modifier = Modifier.width(8.dp))
                            Text("Descompactar .ZIP/.RAR ou Selecionar HQs")
                        }
                    }
                }
            }

            // 4. COLLAPSIBLE SMART DESTINATION CONFIG (LOCAL / ANDROID SAF)
            item {
                val localDestinations = remember {
                    listOf(SaveDestination.ANDROID_LOCAL, SaveDestination.ANDROID_SAF_FOLDER)
                }
                Surface(
                    shape = MaterialTheme.shapes.large,
                    color = MaterialTheme.colorScheme.surfaceContainer,
                    modifier = Modifier
                        .fillMaxWidth()
                        .border(1.dp, MaterialTheme.colorScheme.outlineVariant, MaterialTheme.shapes.large)
                ) {
                    Column(modifier = Modifier.padding(16.dp)) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(MaterialTheme.shapes.small)
                                .clickable { smartFolderExpanded = !smartFolderExpanded }
                                .padding(vertical = 4.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween
                        ) {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                                modifier = Modifier.weight(1f)
                            ) {
                                Icon(
                                    imageVector = Icons.Default.FolderSpecial,
                                    contentDescription = null,
                                    tint = MaterialTheme.colorScheme.secondary
                                )
                                Column {
                                    Text("Pastas Inteligentes ao Baixar", style = MaterialTheme.typography.titleMedium)
                                    Text(
                                        text = "Destino atual: ${uiState.saveDestination.shortLabel}",
                                        style = MaterialTheme.typography.bodySmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant
                                    )
                                }
                            }
                            Icon(
                                imageVector = if (smartFolderExpanded) Icons.Default.ExpandLess else Icons.Default.ExpandMore,
                                contentDescription = if (smartFolderExpanded) "Recolher" else "Expandir"
                            )
                        }

                        AnimatedVisibility(visible = smartFolderExpanded) {
                            Column(
                                modifier = Modifier.padding(top = 12.dp),
                                verticalArrangement = Arrangement.spacedBy(10.dp)
                            ) {
                                Row(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .horizontalScroll(rememberScrollState()),
                                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                                ) {
                                    localDestinations.forEach { dest ->
                                        FilterChip(
                                            selected = uiState.saveDestination == dest,
                                            onClick = { viewModel.onSelectSaveDestination(dest) },
                                            label = { Text(dest.shortLabel) },
                                            modifier = Modifier.testTag("drive_dest_${dest.name.lowercase()}")
                                        )
                                    }
                                }

                                if (uiState.saveDestination == SaveDestination.ANDROID_SAF_FOLDER) {
                                    OutlinedButton(
                                        onClick = onPickAndroidDestinationFolder,
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .height(48.dp)
                                            .testTag("drive_pick_android_dest_folder")
                                    ) {
                                        Icon(Icons.Default.CreateNewFolder, contentDescription = null)
                                        Spacer(modifier = Modifier.width(8.dp))
                                        Text(
                                            uiState.androidExportFolderLabel?.let { "Pasta Android: $it (Alterar)" }
                                                ?: "Escolher Pasta de Destino no Android"
                                        )
                                    }
                                }
                            }
                        }
                    }
                }
            }

            // 5. RECENTLY CATALOGED / PULLED FROM DRIVE
            if (uiState.recentDriveComics.isNotEmpty()) {
                item {
                    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                        Text(
                            text = "Catalogados do Drive (${uiState.recentDriveComics.size})",
                            style = MaterialTheme.typography.titleLarge
                        )
                        LazyRow(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                            items(uiState.recentDriveComics, key = { it.id }) { comic ->
                                Surface(
                                    shape = MaterialTheme.shapes.medium,
                                    color = MaterialTheme.colorScheme.surfaceContainer,
                                    modifier = Modifier
                                        .width(128.dp)
                                        .clip(MaterialTheme.shapes.medium)
                                        .clickable { onOpenComicOrCloud(comic) }
                                ) {
                                    Column {
                                        Box(
                                            modifier = Modifier
                                                .fillMaxWidth()
                                                .aspectRatio(0.68f)
                                                .background(MaterialTheme.colorScheme.surfaceContainerHigh),
                                            contentAlignment = Alignment.Center
                                        ) {
                                            ComicArtworkCover(
                                                comic = comic,
                                                contentDescription = comic.title,
                                                compact = true,
                                                modifier = Modifier.fillMaxSize()
                                            )
                                            if (comic.isCloudOnly) {
                                                Surface(
                                                    shape = RoundedCornerShape(6.dp),
                                                    color = MaterialTheme.colorScheme.tertiary,
                                                    modifier = Modifier
                                                        .align(Alignment.TopStart)
                                                        .padding(6.dp)
                                                ) {
                                                    Text(
                                                        text = "ONLINE",
                                                        style = MaterialTheme.typography.labelSmall,
                                                        color = MaterialTheme.colorScheme.onTertiary,
                                                        fontWeight = FontWeight.Bold,
                                                        modifier = Modifier.padding(horizontal = 5.dp, vertical = 2.dp)
                                                    )
                                                }
                                            }
                                        }
                                        Text(
                                            text = comic.title,
                                            style = MaterialTheme.typography.labelLarge,
                                            maxLines = 2,
                                            overflow = TextOverflow.Ellipsis,
                                            modifier = Modifier.padding(8.dp)
                                        )
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}
