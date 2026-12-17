package com.example.ui.screens

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.Image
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
import androidx.compose.material.icons.automirrored.filled.MenuBook
import androidx.compose.material.icons.filled.AccountCircle
import androidx.compose.material.icons.filled.AddToDrive
import androidx.compose.material.icons.filled.ChevronRight
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Cloud
import androidx.compose.material.icons.filled.CloudDone
import androidx.compose.material.icons.filled.CloudDownload
import androidx.compose.material.icons.filled.CreateNewFolder
import androidx.compose.material.icons.filled.ExpandLess
import androidx.compose.material.icons.filled.ExpandMore
import androidx.compose.material.icons.filled.Folder
import androidx.compose.material.icons.filled.FolderSpecial
import androidx.compose.material.icons.filled.FolderZip
import androidx.compose.material.icons.filled.Key
import androidx.compose.material.icons.filled.Link
import androidx.compose.material.icons.filled.PersonAdd
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.Stream
import androidx.compose.material.icons.filled.VerifiedUser
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.InputChip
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
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import coil.compose.AsyncImage
import com.example.R
import com.example.data.archive.ComicMetadataParser
import com.example.data.local.ComicEntity
import com.example.data.local.SaveDestination
import com.example.ui.components.ActiveTransfersBanner
import com.example.ui.viewmodel.DriveViewModel
import com.example.ui.viewmodel.OnlineStreamRequest
import java.io.File

@Composable
fun DriveHubScreen(
    viewModel: DriveViewModel,
    onAuthorizeGoogleAccount: (emailOrNullToPickNew: String?) -> Unit,
    onOpenInstalledDriveApp: () -> Unit = {},
    onPickFromDriveDocuments: () -> Unit,
    onPickFolderTree: () -> Unit,
    onPickAndroidDestinationFolder: () -> Unit,
    onOpenComicOrCloud: (ComicEntity) -> Unit,
    onOpenOnlineStream: (OnlineStreamRequest, Boolean) -> Unit
) {
    val uiState by viewModel.uiState.collectAsStateWithLifecycle()
    val snackbarHostState = remember { SnackbarHostState() }
    var manualTokenExpanded by remember { mutableStateOf(false) }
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
                        text = "Acesse suas contas do Google Drive, catalogue pastas online (0 MB) e descompacte .ZIP/.RAR em segundo plano",
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }

            if (uiState.activeTransfers.isNotEmpty()) {
                item { ActiveTransfersBanner(transfers = uiState.activeTransfers) }
            }

            // 1. MULTI-ACCOUNT IN-APP GOOGLE DRIVE AUTHORIZATION & REAL FOLDER BROWSER
            item {
                Surface(
                    shape = MaterialTheme.shapes.extraLarge,
                    color = MaterialTheme.colorScheme.surfaceContainer,
                    modifier = Modifier
                        .fillMaxWidth()
                        .border(
                            1.dp,
                            if (uiState.driveApiConnected) {
                                MaterialTheme.colorScheme.secondary.copy(alpha = 0.6f)
                            } else {
                                MaterialTheme.colorScheme.primary.copy(alpha = 0.5f)
                            },
                            MaterialTheme.shapes.extraLarge
                        )
                ) {
                    Column {
                        Box(
                            modifier = Modifier
                                .fillMaxWidth()
                                .aspectRatio(16f / 7.2f)
                        ) {
                            Image(
                                painter = painterResource(id = R.drawable.img_drive_hub_banner_1797429928038),
                                contentDescription = stringResource(R.string.cd_drive_banner),
                                contentScale = ContentScale.Crop,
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
                                        imageVector = if (uiState.driveApiConnected) Icons.Default.CloudDone else Icons.Default.VerifiedUser,
                                        contentDescription = null,
                                        tint = if (uiState.driveApiConnected) MaterialTheme.colorScheme.secondary else MaterialTheme.colorScheme.tertiary,
                                        modifier = Modifier.size(16.dp)
                                    )
                                    Text(
                                        text = if (uiState.driveApiConnected) {
                                            "GOOGLE DRIVE CONECTADO • ${uiState.activeAccountEmail ?: "ATIVO"}"
                                        } else {
                                            "AUTORIZAÇÃO GOOGLE DRIVE NO APP"
                                        },
                                        style = MaterialTheme.typography.labelSmall,
                                        color = if (uiState.driveApiConnected) MaterialTheme.colorScheme.secondary else MaterialTheme.colorScheme.tertiary,
                                        fontWeight = FontWeight.Bold
                                    )
                                }
                                Text(
                                    text = "Acesse suas pastas reais e adicione várias contas",
                                    style = MaterialTheme.typography.titleLarge,
                                    color = Color.White
                                )
                            }
                        }

                        Column(
                            modifier = Modifier.padding(16.dp),
                            verticalArrangement = Arrangement.spacedBy(12.dp)
                        ) {
                            Text(
                                text = "Use o app do Google Drive instalado no seu celular (toque em Compartilhar → QuadriBox em qualquer pasta ou HQ) ou conecte sua conta Google abaixo. Tudo que você catalogar é salvo automaticamente na sua conta Firebase para todos os seus aparelhos!",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )

                            // Primary 1-tap button to open the already-working installed Google Drive app directly!
                            Button(
                                onClick = onOpenInstalledDriveApp,
                                colors = ButtonDefaults.buttonColors(
                                    containerColor = MaterialTheme.colorScheme.secondary,
                                    contentColor = MaterialTheme.colorScheme.onSecondary
                                ),
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .height(52.dp)
                                    .testTag("drive_open_installed_app_button")
                            ) {
                                Icon(Icons.Default.AddToDrive, contentDescription = null)
                                Spacer(modifier = Modifier.width(8.dp))
                                Text(
                                    text = "Abrir App do Google Drive",
                                    fontWeight = FontWeight.Bold
                                )
                            }

                            // Multi-account switcher chips
                            if (uiState.connectedAccounts.isNotEmpty()) {
                                Text(
                                    text = "Contas Google conectadas (${uiState.connectedAccounts.size})",
                                    style = MaterialTheme.typography.labelMedium,
                                    color = MaterialTheme.colorScheme.secondary,
                                    fontWeight = FontWeight.Bold
                                )
                                Row(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .horizontalScroll(rememberScrollState()),
                                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                                ) {
                                    uiState.connectedAccounts.forEach { email ->
                                        val isActive = email.equals(uiState.activeAccountEmail, ignoreCase = true) && uiState.driveApiConnected
                                        InputChip(
                                            selected = isActive,
                                            onClick = { onAuthorizeGoogleAccount(email) },
                                            leadingIcon = {
                                                Icon(
                                                    imageVector = Icons.Default.AccountCircle,
                                                    contentDescription = null,
                                                    modifier = Modifier.size(18.dp)
                                                )
                                            },
                                            label = { Text(email, maxLines = 1, overflow = TextOverflow.Ellipsis) },
                                            trailingIcon = {
                                                IconButton(
                                                    onClick = { viewModel.onRemoveDriveAccount(email) },
                                                    modifier = Modifier.testTag("drive_remove_account_$email")
                                                ) {
                                                    Icon(
                                                        imageVector = Icons.Default.Close,
                                                        contentDescription = "Remover conta $email",
                                                        modifier = Modifier.size(16.dp)
                                                    )
                                                }
                                            },
                                            modifier = Modifier.testTag("drive_account_chip_$email")
                                        )
                                    }
                                }
                            }

                            OutlinedButton(
                                onClick = { onAuthorizeGoogleAccount(null) },
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .height(48.dp)
                                    .testTag("drive_connect_google_account_button")
                            ) {
                                Icon(
                                    imageVector = if (uiState.connectedAccounts.isEmpty()) Icons.Default.VerifiedUser else Icons.Default.PersonAdd,
                                    contentDescription = null,
                                    modifier = Modifier.size(18.dp)
                                )
                                Spacer(modifier = Modifier.width(8.dp))
                                Text(
                                    if (uiState.connectedAccounts.isEmpty()) {
                                        "Autorizar Drive Dentro do App"
                                    } else {
                                        "Adicionar Outra Conta Google"
                                    },
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                            }

                            // Interactive Real Google Drive Folder Browser when authorized
                            if (uiState.driveApiConnected) {
                                Surface(
                                    shape = MaterialTheme.shapes.medium,
                                    color = MaterialTheme.colorScheme.surfaceContainerHigh,
                                    modifier = Modifier.fillMaxWidth()
                                ) {
                                    Column(
                                        modifier = Modifier.padding(12.dp),
                                        verticalArrangement = Arrangement.spacedBy(10.dp)
                                    ) {
                                        // Meu Drive / Compartilhados Tabs + Refresh
                                        Row(
                                            modifier = Modifier.fillMaxWidth(),
                                            verticalAlignment = Alignment.CenterVertically,
                                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                                        ) {
                                            FilterChip(
                                                selected = uiState.activeDriveSection == "root",
                                                onClick = { viewModel.switchDriveSection("root") },
                                                label = { Text("Meu Drive") },
                                                modifier = Modifier.testTag("drive_tab_my_drive")
                                            )
                                            FilterChip(
                                                selected = uiState.activeDriveSection == "shared",
                                                onClick = { viewModel.switchDriveSection("shared") },
                                                label = { Text("Compartilhados") },
                                                modifier = Modifier.testTag("drive_tab_shared")
                                            )
                                            Spacer(modifier = Modifier.weight(1f))
                                            IconButton(
                                                onClick = viewModel::browseCurrentDriveFolder,
                                                modifier = Modifier.testTag("drive_refresh_folder_button")
                                            ) {
                                                Icon(
                                                    imageVector = Icons.Default.Refresh,
                                                    contentDescription = "Atualizar pastas do Drive"
                                                )
                                            }
                                        }

                                        // Search inside connected Drive
                                        OutlinedTextField(
                                            value = uiState.driveSearchFilter,
                                            onValueChange = viewModel::onDriveSearchChange,
                                            placeholder = { Text("Pesquisar pasta ou HQ no seu Drive…") },
                                            singleLine = true,
                                            leadingIcon = { Icon(Icons.Default.Search, contentDescription = null) },
                                            keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
                                            keyboardActions = KeyboardActions(onSearch = { viewModel.browseCurrentDriveFolder() }),
                                            trailingIcon = {
                                                TextButton(onClick = viewModel::browseCurrentDriveFolder) {
                                                    Text("Buscar")
                                                }
                                            },
                                            modifier = Modifier
                                                .fillMaxWidth()
                                                .testTag("drive_browser_search_input")
                                        )

                                        // Breadcrumb Navigation + Catalog Entire Current Folder Button
                                        Row(
                                            modifier = Modifier
                                                .fillMaxWidth()
                                                .horizontalScroll(rememberScrollState()),
                                            verticalAlignment = Alignment.CenterVertically,
                                            horizontalArrangement = Arrangement.spacedBy(4.dp)
                                        ) {
                                            uiState.folderBreadcrumbs.forEachIndexed { idx, crumb ->
                                                if (idx > 0) {
                                                    Icon(
                                                        imageVector = Icons.Default.ChevronRight,
                                                        contentDescription = null,
                                                        tint = MaterialTheme.colorScheme.onSurfaceVariant,
                                                        modifier = Modifier.size(16.dp)
                                                    )
                                                }
                                                TextButton(
                                                    onClick = { viewModel.navigateBreadcrumbTo(idx) },
                                                    contentPadding = PaddingValues(horizontal = 8.dp, vertical = 4.dp)
                                                ) {
                                                    Text(
                                                        text = crumb.name,
                                                        fontWeight = if (idx == uiState.folderBreadcrumbs.lastIndex) FontWeight.Bold else FontWeight.Normal
                                                    )
                                                }
                                            }
                                        }

                                        val currentCrumb = uiState.folderBreadcrumbs.lastOrNull()
                                        if (currentCrumb != null) {
                                            Button(
                                                onClick = {
                                                    viewModel.catalogDriveFolderOnlineInBackground(
                                                        folderId = currentCrumb.id,
                                                        folderName = currentCrumb.name
                                                    )
                                                },
                                                colors = ButtonDefaults.buttonColors(
                                                    containerColor = MaterialTheme.colorScheme.secondary,
                                                    contentColor = MaterialTheme.colorScheme.onSecondary
                                                ),
                                                modifier = Modifier
                                                    .fillMaxWidth()
                                                    .height(48.dp)
                                                    .testTag("drive_catalog_current_folder_button")
                                            ) {
                                                Icon(Icons.Default.Cloud, contentDescription = null)
                                                Spacer(modifier = Modifier.width(8.dp))
                                                Text(
                                                    "Catalogar \"${currentCrumb.name}\" + Subpastas (Online 0 MB)",
                                                    maxLines = 1,
                                                    overflow = TextOverflow.Ellipsis
                                                )
                                            }
                                        }

                                        if (uiState.isLoadingDriveApi) {
                                            Row(
                                                modifier = Modifier
                                                    .fillMaxWidth()
                                                    .padding(vertical = 12.dp),
                                                horizontalArrangement = Arrangement.Center,
                                                verticalAlignment = Alignment.CenterVertically
                                            ) {
                                                CircularProgressIndicator(modifier = Modifier.size(22.dp), strokeWidth = 2.5.dp)
                                                Spacer(modifier = Modifier.width(10.dp))
                                                Text("Lendo pastas e arquivos do Drive…", style = MaterialTheme.typography.bodySmall)
                                            }
                                        } else {
                                            // Folders list
                                            if (uiState.driveApiFolders.isNotEmpty()) {
                                                Text(
                                                    text = "Pastas (${uiState.driveApiFolders.size}) — toque para abrir ou catalogue online",
                                                    style = MaterialTheme.typography.labelMedium,
                                                    color = MaterialTheme.colorScheme.tertiary
                                                )
                                                uiState.driveApiFolders.take(40).forEach { folder ->
                                                    Surface(
                                                        shape = MaterialTheme.shapes.small,
                                                        color = MaterialTheme.colorScheme.surfaceContainer,
                                                        modifier = Modifier
                                                            .fillMaxWidth()
                                                            .clip(MaterialTheme.shapes.small)
                                                            .clickable { viewModel.openDriveFolder(folder) }
                                                    ) {
                                                        Row(
                                                            modifier = Modifier
                                                                .fillMaxWidth()
                                                                .padding(horizontal = 10.dp, vertical = 8.dp),
                                                            verticalAlignment = Alignment.CenterVertically,
                                                            horizontalArrangement = Arrangement.SpaceBetween
                                                        ) {
                                                            Row(
                                                                modifier = Modifier.weight(1f),
                                                                verticalAlignment = Alignment.CenterVertically,
                                                                horizontalArrangement = Arrangement.spacedBy(8.dp)
                                                            ) {
                                                                Icon(
                                                                    imageVector = Icons.Default.Folder,
                                                                    contentDescription = null,
                                                                    tint = MaterialTheme.colorScheme.tertiary
                                                                )
                                                                Column {
                                                                    Text(
                                                                        text = folder.name,
                                                                        style = MaterialTheme.typography.titleSmall,
                                                                        maxLines = 1,
                                                                        overflow = TextOverflow.Ellipsis
                                                                    )
                                                                    Text(
                                                                        text = "Toque para explorar • ou catalogue tudo online",
                                                                        style = MaterialTheme.typography.labelSmall,
                                                                        color = MaterialTheme.colorScheme.onSurfaceVariant
                                                                    )
                                                                }
                                                            }
                                                            Spacer(modifier = Modifier.width(6.dp))
                                                            OutlinedButton(
                                                                onClick = {
                                                                    viewModel.catalogDriveFolderOnlineInBackground(
                                                                        folderId = folder.id,
                                                                        folderName = folder.name
                                                                    )
                                                                },
                                                                contentPadding = PaddingValues(horizontal = 10.dp, vertical = 6.dp),
                                                                modifier = Modifier.testTag("drive_catalog_folder_${folder.id}")
                                                            ) {
                                                                Text("Catalogar")
                                                            }
                                                        }
                                                    }
                                                }
                                            }

                                            // Files list (CBR, CBZ, PDF, MOBI, EPUB, ZIP, RAR)
                                            if (uiState.driveApiFiles.isNotEmpty()) {
                                                Text(
                                                    text = "HQs e Pacotes nesta pasta (${uiState.driveApiFiles.size})",
                                                    style = MaterialTheme.typography.labelMedium,
                                                    color = MaterialTheme.colorScheme.secondary,
                                                    modifier = Modifier.padding(top = 4.dp)
                                                )
                                                uiState.driveApiFiles.take(60).forEach { driveFile ->
                                                    val fmt = ComicMetadataParser.extractFormatFromNameOrMime(
                                                        driveFile.name,
                                                        driveFile.mimeType
                                                    ) ?: "HQ"
                                                    val isCbz = fmt == "CBZ"
                                                    Surface(
                                                        shape = MaterialTheme.shapes.small,
                                                        color = MaterialTheme.colorScheme.surfaceContainer,
                                                        modifier = Modifier.fillMaxWidth()
                                                    ) {
                                                        Column(
                                                            modifier = Modifier.padding(horizontal = 10.dp, vertical = 8.dp),
                                                            verticalArrangement = Arrangement.spacedBy(6.dp)
                                                        ) {
                                                            Row(
                                                                verticalAlignment = Alignment.CenterVertically,
                                                                horizontalArrangement = Arrangement.spacedBy(6.dp)
                                                            ) {
                                                                Surface(
                                                                    shape = RoundedCornerShape(4.dp),
                                                                    color = MaterialTheme.colorScheme.primaryContainer
                                                                ) {
                                                                    Text(
                                                                        text = fmt,
                                                                        style = MaterialTheme.typography.labelSmall,
                                                                        fontWeight = FontWeight.Bold,
                                                                        color = MaterialTheme.colorScheme.onPrimaryContainer,
                                                                        modifier = Modifier.padding(horizontal = 5.dp, vertical = 2.dp)
                                                                    )
                                                                }
                                                                Text(
                                                                    text = driveFile.name,
                                                                    style = MaterialTheme.typography.titleSmall,
                                                                    maxLines = 1,
                                                                    overflow = TextOverflow.Ellipsis,
                                                                    modifier = Modifier.weight(1f)
                                                                )
                                                            }
                                                            Row(
                                                                modifier = Modifier.fillMaxWidth(),
                                                                verticalAlignment = Alignment.CenterVertically,
                                                                horizontalArrangement = Arrangement.SpaceBetween
                                                            ) {
                                                                Text(
                                                                    text = ComicMetadataParser.formatFileSize(driveFile.sizeBytes),
                                                                    style = MaterialTheme.typography.labelSmall,
                                                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                                                )
                                                                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                                                    if (isCbz) {
                                                                        OutlinedButton(
                                                                            onClick = {
                                                                                onOpenOnlineStream(
                                                                                    OnlineStreamRequest(
                                                                                        title = driveFile.name,
                                                                                        archiveUrl = "https://www.googleapis.com/drive/v3/files/${driveFile.id}?alt=media",
                                                                                        format = "CBZ",
                                                                                        useDriveAuth = true,
                                                                                        driveAccountEmail = uiState.activeAccountEmail
                                                                                    ),
                                                                                    false
                                                                                )
                                                                            },
                                                                            contentPadding = PaddingValues(horizontal = 8.dp, vertical = 4.dp)
                                                                        ) {
                                                                            Icon(Icons.Default.Stream, contentDescription = null, modifier = Modifier.size(14.dp))
                                                                            Spacer(modifier = Modifier.width(4.dp))
                                                                            Text("Ler Online")
                                                                        }
                                                                    }
                                                                    OutlinedButton(
                                                                        onClick = { viewModel.catalogSingleDriveFileOnline(driveFile) },
                                                                        contentPadding = PaddingValues(horizontal = 8.dp, vertical = 4.dp)
                                                                    ) {
                                                                        Text("+ Estante (0 MB)")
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
                            }
                        }
                    }
                }
            }

            // 2. SHARE LINK SCANNER (ONLINE-ONLY 0 MB + ALL FORMATS + BACKGROUND SERVICE)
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
                                text = "Varrer Link de Pasta ou Arquivo (Online 0 MB)",
                                style = MaterialTheme.typography.titleMedium
                            )
                        }
                        Text(
                            text = "Cole o link de uma PASTA do Google Drive (/drive/folders/…) ou arquivo único. O QuadriBox varre todas as subpastas em segundo plano, identifica TODOS os .CBR, .CBZ, .PDF, .MOBI, .EPUB, .ZIP e .RAR e exibe na sua estante sem baixar nada para a memória!",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )

                        OutlinedTextField(
                            value = uiState.shareLinkInput,
                            onValueChange = viewModel::onShareLinkChange,
                            placeholder = { Text("https://drive.google.com/drive/folders/… ou /file/d/…") },
                            singleLine = true,
                            shape = MaterialTheme.shapes.medium,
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
                            Text("Varrer e Catalogar Online (2º Plano)")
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
                                .testTag("drive_open_native_picker")
                        ) {
                            Icon(Icons.Default.FolderZip, contentDescription = null)
                            Spacer(modifier = Modifier.width(8.dp))
                            Text("Descompactar .ZIP/.RAR ou Selecionar HQs")
                        }
                    }
                }
            }

            // 4. COLLAPSIBLE SMART DESTINATION CONFIG
            item {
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
                                    SaveDestination.entries.forEach { dest ->
                                        FilterChip(
                                            selected = uiState.saveDestination == dest,
                                            onClick = { viewModel.onSelectSaveDestination(dest) },
                                            label = { Text(dest.shortLabel) },
                                            modifier = Modifier.testTag("drive_dest_${dest.name.lowercase()}")
                                        )
                                    }
                                }

                                if (uiState.saveDestination == SaveDestination.ANDROID_SAF_FOLDER ||
                                    uiState.saveDestination == SaveDestination.BOTH_ANDROID_AND_DRIVE
                                ) {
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

                                if (uiState.saveDestination == SaveDestination.GOOGLE_DRIVE ||
                                    uiState.saveDestination == SaveDestination.BOTH_ANDROID_AND_DRIVE
                                ) {
                                    OutlinedTextField(
                                        value = uiState.driveRootFolderName,
                                        onValueChange = viewModel::onDriveRootFolderChange,
                                        label = { Text("Pasta raiz para novas séries no Drive") },
                                        singleLine = true,
                                        modifier = Modifier.fillMaxWidth()
                                    )
                                }
                            }
                        }
                    }
                }
            }

            // 5. ADVANCED MANUAL TOKEN FALLBACK (ONLY FOR DEVICES WITHOUT GOOGLE PLAY SERVICES)
            item {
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
                                .clickable { manualTokenExpanded = !manualTokenExpanded }
                                .padding(vertical = 4.dp)
                                .testTag("drive_api_expand_toggle"),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween
                        ) {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                                modifier = Modifier.weight(1f)
                            ) {
                                Icon(
                                    imageVector = Icons.Default.Key,
                                    contentDescription = null,
                                    tint = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                                Column {
                                    Text("Opções Avançadas (Token OAuth2 Manual)", style = MaterialTheme.typography.titleSmall)
                                    Text(
                                        text = "Alternativa caso seu aparelho não use Google Play Services",
                                        style = MaterialTheme.typography.bodySmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant
                                    )
                                }
                            }
                            Icon(
                                imageVector = if (manualTokenExpanded) Icons.Default.ExpandLess else Icons.Default.ExpandMore,
                                contentDescription = if (manualTokenExpanded) "Recolher" else "Expandir"
                            )
                        }

                        AnimatedVisibility(visible = manualTokenExpanded) {
                            Column(
                                modifier = Modifier.padding(top = 12.dp),
                                verticalArrangement = Arrangement.spacedBy(10.dp)
                            ) {
                                OutlinedTextField(
                                    value = uiState.oauthTokenInput,
                                    onValueChange = viewModel::onOAuthTokenChange,
                                    label = { Text("Token OAuth2 (drive.readonly / drive.file)") },
                                    singleLine = true,
                                    visualTransformation = PasswordVisualTransformation(),
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .testTag("drive_api_token_input")
                                )
                                OutlinedButton(
                                    onClick = viewModel::browseCurrentDriveFolder,
                                    enabled = uiState.oauthTokenInput.isNotBlank() && !uiState.isLoadingDriveApi,
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .height(48.dp)
                                        .testTag("drive_api_fetch_button")
                                ) {
                                    Text("Conectar com Token Manual")
                                }
                            }
                        }
                    }
                }
            }

            // 6. RECENTLY CATALOGED / PULLED FROM DRIVE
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
                                            when {
                                                !comic.coverPath.isNullOrBlank() && File(comic.coverPath).exists() -> {
                                                    AsyncImage(
                                                        model = File(comic.coverPath),
                                                        contentDescription = comic.title,
                                                        contentScale = ContentScale.Crop,
                                                        modifier = Modifier.fillMaxSize()
                                                    )
                                                }
                                                !comic.thumbnailUrl.isNullOrBlank() -> {
                                                    AsyncImage(
                                                        model = comic.thumbnailUrl,
                                                        contentDescription = comic.title,
                                                        contentScale = ContentScale.Crop,
                                                        modifier = Modifier.fillMaxSize()
                                                    )
                                                }
                                                else -> {
                                                    Icon(Icons.AutoMirrored.Filled.MenuBook, contentDescription = null)
                                                }
                                            }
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
