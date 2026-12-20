package com.example.ui.components

import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items as gridItems
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.ViewList
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.DeleteForever
import androidx.compose.material.icons.filled.GridView
import androidx.compose.material.icons.filled.Key
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.RadioButtonUnchecked
import androidx.compose.material.icons.filled.SelectAll
import androidx.compose.material.icons.filled.Visibility
import androidx.compose.material.icons.filled.VisibilityOff
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.AssistChip
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import android.view.WindowManager
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.compose.ui.window.DialogWindowProvider
import androidx.compose.ui.window.SecureFlagPolicy
import com.example.data.archive.ComicMetadataParser
import com.example.data.local.ComicEntity
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material.icons.filled.Folder
import androidx.compose.material.icons.filled.FolderCopy
import androidx.compose.material3.FilterChip
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.ui.graphics.Brush
import com.example.ui.viewmodel.ComicFolderNode
import com.example.ui.viewmodel.LibrarySelectionActionMode
import com.example.ui.viewmodel.LibraryViewModel
import kotlinx.coroutines.launch

@Composable
fun LibraryRightSideMenuOverlay(
    visible: Boolean,
    hiddenCount: Int,
    hasHiddenPassword: Boolean,
    onStartDeleteMode: () -> Unit,
    onStartHideMode: () -> Unit,
    onOpenHiddenFolder: () -> Unit,
    onDismiss: () -> Unit
) {
    BackHandler(enabled = visible) {
        onDismiss()
    }

    Box(modifier = Modifier.fillMaxSize()) {
        AnimatedVisibility(
            visible = visible,
            enter = fadeIn(),
            exit = fadeOut()
        ) {
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .background(Color.Black.copy(alpha = 0.54f))
                    .clickable(
                        interactionSource = remember { MutableInteractionSource() },
                        indication = null,
                        onClick = onDismiss
                    )
                    .testTag("right_menu_scrim")
            )
        }

        AnimatedVisibility(
            visible = visible,
            enter = slideInHorizontally(initialOffsetX = { it }),
            exit = slideOutHorizontally(targetOffsetX = { it }),
            modifier = Modifier.align(Alignment.CenterEnd)
        ) {
            Surface(
                shape = RoundedCornerShape(topStart = 24.dp, bottomStart = 24.dp),
                color = MaterialTheme.colorScheme.surfaceContainerHigh,
                tonalElevation = 8.dp,
                shadowElevation = 16.dp,
                modifier = Modifier
                    .width(304.dp)
                    .fillMaxHeight()
                    .clickable(
                        interactionSource = remember { MutableInteractionSource() },
                        indication = null,
                        onClick = {}
                    )
                    .testTag("right_side_menu_drawer")
            ) {
                Column(
                    modifier = Modifier
                        .fillMaxSize()
                        .statusBarsPadding()
                        .navigationBarsPadding()
                        .verticalScroll(rememberScrollState())
                        .padding(horizontal = 16.dp, vertical = 14.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = "Gerenciar Estante",
                                style = MaterialTheme.typography.titleMedium,
                                fontWeight = FontWeight.Bold,
                                color = MaterialTheme.colorScheme.onSurface
                            )
                            Text(
                                text = "Mantém a tela exatamente onde está",
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                        IconButton(
                            onClick = onDismiss,
                            modifier = Modifier.testTag("right_menu_close_button")
                        ) {
                            Icon(
                                imageVector = Icons.Default.Close,
                                contentDescription = "Fechar menu lateral"
                            )
                        }
                    }

                    HorizontalDivider()

                    RightMenuActionCard(
                        icon = Icons.Default.DeleteForever,
                        title = "Apagar (App e Firebase)",
                        subtitle = "Marque pastas ou HQs aqui para remover do app e do Firebase. Nunca apaga do Google Drive.",
                        containerColor = MaterialTheme.colorScheme.errorContainer.copy(alpha = 0.55f),
                        accentColor = MaterialTheme.colorScheme.error,
                        onClick = onStartDeleteMode,
                        testTag = "right_menu_delete_action"
                    )

                    RightMenuActionCard(
                        icon = Icons.Default.VisibilityOff,
                        title = "Ocultar Visualização",
                        subtitle = "Marque pastas ou HQs para mover para a Pasta Oculta protegida por senha.",
                        containerColor = MaterialTheme.colorScheme.secondaryContainer.copy(alpha = 0.65f),
                        accentColor = MaterialTheme.colorScheme.secondary,
                        onClick = onStartHideMode,
                        testTag = "right_menu_hide_action"
                    )

                    Spacer(modifier = Modifier.weight(1f, fill = true))

                    HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f))

                    Text(
                        text = "ÁREA RESERVADA",
                        style = MaterialTheme.typography.labelSmall,
                        fontWeight = FontWeight.Bold,
                        color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.78f),
                        modifier = Modifier.padding(top = 4.dp)
                    )

                    Surface(
                        shape = MaterialTheme.shapes.medium,
                        color = MaterialTheme.colorScheme.surfaceContainer,
                        modifier = Modifier
                            .fillMaxWidth()
                            .heightIn(min = 56.dp)
                            .border(
                                1.dp,
                                MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.6f),
                                MaterialTheme.shapes.medium
                            )
                            .clip(MaterialTheme.shapes.medium)
                            .clickable(onClick = onOpenHiddenFolder)
                            .testTag("right_menu_hidden_folder_action")
                    ) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 14.dp, vertical = 12.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(12.dp)
                        ) {
                            Icon(
                                imageVector = Icons.Default.Lock,
                                contentDescription = null,
                                tint = MaterialTheme.colorScheme.tertiary,
                                modifier = Modifier.size(20.dp)
                            )
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    text = "Pasta Oculta",
                                    style = MaterialTheme.typography.titleSmall,
                                    fontWeight = FontWeight.Bold
                                )
                                Text(
                                    text = if (hasHiddenPassword) {
                                        "Protegida por senha • Acesso restrito"
                                    } else {
                                        "Cadastrar senha de acesso"
                                    },
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun RightMenuActionCard(
    icon: ImageVector,
    title: String,
    subtitle: String,
    containerColor: Color,
    accentColor: Color,
    onClick: () -> Unit,
    testTag: String
) {
    Surface(
        shape = MaterialTheme.shapes.large,
        color = containerColor,
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(min = 72.dp)
            .border(1.dp, accentColor.copy(alpha = 0.4f), MaterialTheme.shapes.large)
            .clip(MaterialTheme.shapes.large)
            .clickable(onClick = onClick)
            .testTag(testTag)
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(14.dp),
            verticalAlignment = Alignment.Top,
            horizontalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Icon(
                imageVector = icon,
                contentDescription = null,
                tint = accentColor,
                modifier = Modifier
                    .padding(top = 2.dp)
                    .size(24.dp)
            )
            Column(
                modifier = Modifier.weight(1f),
                verticalArrangement = Arrangement.spacedBy(4.dp)
            ) {
                Text(
                    text = title,
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.Bold,
                    color = MaterialTheme.colorScheme.onSurface
                )
                Text(
                    text = subtitle,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        }
    }
}

@Composable
fun LibrarySelectionBottomBar(
    selectionMode: LibrarySelectionActionMode,
    selectedCount: Int,
    onSwitchMode: (LibrarySelectionActionMode) -> Unit,
    onSelectAll: () -> Unit,
    onCancel: () -> Unit,
    onConfirm: () -> Unit,
    modifier: Modifier = Modifier
) {
    val isDelete = selectionMode == LibrarySelectionActionMode.DELETE
    Surface(
        shape = MaterialTheme.shapes.extraLarge,
        color = MaterialTheme.colorScheme.surfaceContainerHigh,
        tonalElevation = 8.dp,
        shadowElevation = 12.dp,
        modifier = modifier
            .fillMaxWidth()
            .navigationBarsPadding()
            .padding(horizontal = 12.dp, vertical = 10.dp)
            .border(
                1.5.dp,
                if (isDelete) MaterialTheme.colorScheme.error.copy(alpha = 0.5f)
                else MaterialTheme.colorScheme.primary.copy(alpha = 0.5f),
                MaterialTheme.shapes.extraLarge
            )
            .testTag("library_selection_bottom_bar")
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 14.dp, vertical = 10.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Text(
                    text = if (selectedCount == 0) {
                        "Toque nos itens ou pastas para marcar"
                    } else {
                        "$selectedCount selecionado(s)"
                    },
                    style = MaterialTheme.typography.labelLarge,
                    fontWeight = FontWeight.Bold,
                    color = MaterialTheme.colorScheme.onSurface,
                    modifier = Modifier.weight(1f),
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )

                TextButton(
                    onClick = onSelectAll,
                    modifier = Modifier
                        .heightIn(min = 48.dp)
                        .testTag("selection_select_all_button")
                ) {
                    Icon(
                        imageVector = Icons.Default.SelectAll,
                        contentDescription = null,
                        modifier = Modifier.size(18.dp)
                    )
                    Spacer(modifier = Modifier.width(4.dp))
                    Text("Tudo")
                }
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                ModePillButton(
                    selected = selectionMode == LibrarySelectionActionMode.DELETE,
                    label = "Apagar",
                    activeColor = MaterialTheme.colorScheme.error,
                    onClick = { onSwitchMode(LibrarySelectionActionMode.DELETE) },
                    modifier = Modifier.weight(1f),
                    testTag = "selection_mode_delete_pill"
                )
                ModePillButton(
                    selected = selectionMode == LibrarySelectionActionMode.HIDE,
                    label = "Ocultar",
                    activeColor = MaterialTheme.colorScheme.secondary,
                    onClick = { onSwitchMode(LibrarySelectionActionMode.HIDE) },
                    modifier = Modifier.weight(1f),
                    testTag = "selection_mode_hide_pill"
                )
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                OutlinedButton(
                    onClick = onCancel,
                    modifier = Modifier
                        .weight(1f)
                        .height(48.dp)
                        .testTag("selection_cancel_button")
                ) {
                    Text("Cancelar")
                }
                Button(
                    onClick = onConfirm,
                    enabled = selectedCount > 0,
                    colors = if (isDelete) {
                        ButtonDefaults.buttonColors(
                            containerColor = MaterialTheme.colorScheme.error,
                            contentColor = MaterialTheme.colorScheme.onError
                        )
                    } else {
                        ButtonDefaults.buttonColors()
                    },
                    modifier = Modifier
                        .weight(1.35f)
                        .height(48.dp)
                        .testTag("selection_confirm_button")
                ) {
                    Icon(
                        imageVector = if (isDelete) Icons.Default.DeleteForever else Icons.Default.VisibilityOff,
                        contentDescription = null,
                        modifier = Modifier.size(18.dp)
                    )
                    Spacer(modifier = Modifier.width(6.dp))
                    Text(
                        text = if (isDelete) "Apagar ($selectedCount)" else "Ocultar ($selectedCount)",
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
            }
        }
    }
}

@Composable
private fun ModePillButton(
    selected: Boolean,
    label: String,
    activeColor: Color,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    testTag: String
) {
    Surface(
        shape = RoundedCornerShape(12.dp),
        color = if (selected) activeColor.copy(alpha = 0.16f) else MaterialTheme.colorScheme.surfaceContainer,
        modifier = modifier
            .heightIn(min = 48.dp)
            .border(
                width = if (selected) 1.5.dp else 1.dp,
                color = if (selected) activeColor else MaterialTheme.colorScheme.outlineVariant,
                shape = RoundedCornerShape(12.dp)
            )
            .clip(RoundedCornerShape(12.dp))
            .clickable(onClick = onClick)
            .testTag(testTag)
    ) {
        Box(
            contentAlignment = Alignment.Center,
            modifier = Modifier.padding(horizontal = 10.dp, vertical = 8.dp)
        ) {
            Text(
                text = label,
                style = MaterialTheme.typography.labelLarge,
                fontWeight = if (selected) FontWeight.Bold else FontWeight.Medium,
                color = if (selected) activeColor else MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
    }
}

@Composable
fun DeleteFromAppAndFirebaseConfirmDialog(
    count: Int,
    onConfirm: () -> Unit,
    onDismiss: () -> Unit
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        icon = {
            Icon(
                imageVector = Icons.Default.DeleteForever,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.error
            )
        },
        title = {
            Text("Apagar $count item(ns)?")
        },
        text = {
            Text(
                "Os itens selecionados serão apagados apenas do aplicativo (incluindo arquivos offline e capas) e do Firebase.\n\nOs arquivos originais no seu Google Drive NÃO serão apagados."
            )
        },
        confirmButton = {
            Button(
                onClick = onConfirm,
                colors = ButtonDefaults.buttonColors(
                    containerColor = MaterialTheme.colorScheme.error,
                    contentColor = MaterialTheme.colorScheme.onError
                ),
                modifier = Modifier
                    .heightIn(min = 48.dp)
                    .testTag("confirm_delete_dialog_button")
            ) {
                Text("Apagar do App")
            }
        },
        dismissButton = {
            TextButton(
                onClick = onDismiss,
                modifier = Modifier
                    .heightIn(min = 48.dp)
                    .testTag("cancel_delete_dialog_button")
            ) {
                Text("Cancelar")
            }
        }
    )
}

@Composable
fun HiddenFolderPasswordDialog(
    hasPassword: Boolean,
    isChangePasswordMode: Boolean = false,
    onRegisterPassword: suspend (String) -> Boolean,
    onVerifyPassword: suspend (String) -> Boolean,
    onDismiss: () -> Unit
) {
    val scope = rememberCoroutineScope()
    val isRegistration = !hasPassword || isChangePasswordMode
    var password by remember { mutableStateOf("") }
    var confirmPassword by remember { mutableStateOf("") }
    var showPassword by remember { mutableStateOf(false) }
    var errorMessage by remember { mutableStateOf<String?>(null) }
    var isSubmitting by remember { mutableStateOf(false) }

    AlertDialog(
        onDismissRequest = onDismiss,
        icon = {
            Icon(
                imageVector = if (isRegistration) Icons.Default.Key else Icons.Default.Lock,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.primary
            )
        },
        title = {
            Text(
                text = when {
                    isChangePasswordMode -> "Trocar Senha da Pasta Secreta"
                    !hasPassword -> "Cadastrar Senha da Pasta Secreta"
                    else -> "Pasta Secreta Protegida"
                }
            )
        },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text(
                    text = when {
                        isChangePasswordMode ->
                            "Defina a nova senha (mínimo 4 caracteres). Ela será atualizada automaticamente em todos os dispositivos logados nesta conta."
                        !hasPassword ->
                            "Crie uma senha (mínimo 4 caracteres) para proteger os quadrinhos ocultos em todos os dispositivos da sua conta."
                        else ->
                            "Digite a senha da sua conta para desbloquear os quadrinhos ocultos."
                    },
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )

                OutlinedTextField(
                    value = password,
                    onValueChange = {
                        password = it
                        errorMessage = null
                    },
                    label = { Text(if (isRegistration) "Nova senha" else "Senha") },
                    singleLine = true,
                    visualTransformation = if (showPassword) VisualTransformation.None else PasswordVisualTransformation(),
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password),
                    trailingIcon = {
                        IconButton(onClick = { showPassword = !showPassword }) {
                            Icon(
                                imageVector = if (showPassword) Icons.Default.VisibilityOff else Icons.Default.Visibility,
                                contentDescription = if (showPassword) "Ocultar senha" else "Mostrar senha"
                            )
                        }
                    },
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("hidden_password_input")
                )

                if (isRegistration) {
                    OutlinedTextField(
                        value = confirmPassword,
                        onValueChange = {
                            confirmPassword = it
                            errorMessage = null
                        },
                        label = { Text("Confirmar senha") },
                        singleLine = true,
                        visualTransformation = if (showPassword) VisualTransformation.None else PasswordVisualTransformation(),
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password),
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("hidden_password_confirm_input")
                    )
                }

                errorMessage?.let { msg ->
                    Text(
                        text = msg,
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.error
                    )
                }
            }
        },
        confirmButton = {
            Button(
                enabled = !isSubmitting,
                onClick = {
                    val clean = password.trim()
                    if (isRegistration) {
                        when {
                            clean.length < 4 -> {
                                errorMessage = "A senha precisa ter pelo menos 4 caracteres."
                            }
                            clean != confirmPassword.trim() -> {
                                errorMessage = "As senhas não coincidem."
                            }
                            else -> {
                                isSubmitting = true
                                scope.launch {
                                    val ok = onRegisterPassword(clean)
                                    isSubmitting = false
                                    if (!ok) {
                                        errorMessage = "Não foi possível salvar a senha."
                                    } else {
                                        onDismiss()
                                    }
                                }
                            }
                        }
                    } else {
                        if (clean.isEmpty()) {
                            errorMessage = "Digite sua senha."
                        } else {
                            isSubmitting = true
                            scope.launch {
                                val ok = onVerifyPassword(clean)
                                isSubmitting = false
                                if (!ok) {
                                    errorMessage = "Senha incorreta. Tente novamente."
                                } else {
                                    onDismiss()
                                }
                            }
                        }
                    }
                },
                modifier = Modifier
                    .heightIn(min = 48.dp)
                    .testTag(if (isRegistration) "hidden_password_register_submit" else "hidden_password_verify_submit")
            ) {
                Text(
                    when {
                        isChangePasswordMode -> "Salvar Nova Senha"
                        isRegistration -> "Salvar e Abrir"
                        else -> "Desbloquear"
                    }
                )
            }
        },
        dismissButton = {
            TextButton(
                onClick = onDismiss,
                modifier = Modifier.heightIn(min = 48.dp)
            ) {
                Text("Cancelar")
            }
        }
    )
}

@Composable
fun HiddenFolderSheetDialog(
    hiddenComics: List<ComicEntity>,
    hiddenFolderNodes: List<ComicFolderNode> = emptyList(),
    lastReadHiddenComicOverride: ComicEntity? = null,
    showPrivacyBlackout: Boolean = false,
    onOpenComic: (ComicEntity) -> Unit,
    onUnhideComics: (List<ComicEntity>) -> Unit,
    onDeleteFromAppAndFirebase: (List<ComicEntity>) -> Unit,
    onChangePassword: suspend (String) -> Boolean,
    onCloseAndLock: () -> Unit
) {
    var selectedIds by remember(hiddenComics) { mutableStateOf<Set<Long>>(emptySet()) }
    var pendingDeleteTargets by remember { mutableStateOf<List<ComicEntity>>(emptyList()) }
    var showChangePasswordDialog by remember { mutableStateOf(false) }
    var isGridView by remember { mutableStateOf(true) }
    var groupByFolders by remember { mutableStateOf(true) }
    var currentHiddenPath by remember { mutableStateOf<List<String>>(emptyList()) }

    val activeHiddenNode = remember(hiddenFolderNodes, currentHiddenPath, groupByFolders) {
        if (groupByFolders) {
            LibraryViewModel.resolveFolderNodeByPath(hiddenFolderNodes, currentHiddenPath)
        } else {
            null
        }
    }
    val effectiveHiddenPath = activeHiddenNode?.pathSegments ?: emptyList()

    LaunchedEffect(hiddenFolderNodes, activeHiddenNode) {
        if (currentHiddenPath != effectiveHiddenPath && activeHiddenNode != null) {
            currentHiddenPath = effectiveHiddenPath
        } else if (currentHiddenPath.isNotEmpty() && activeHiddenNode == null) {
            currentHiddenPath = emptyList()
        }
    }

    val visibleSubfolders: List<ComicFolderNode> = remember(groupByFolders, activeHiddenNode, hiddenFolderNodes) {
        when {
            !groupByFolders -> emptyList()
            activeHiddenNode != null -> activeHiddenNode.subfolders
            else -> hiddenFolderNodes
        }
    }
    val visibleComics: List<ComicEntity> = remember(groupByFolders, activeHiddenNode, hiddenComics) {
        when {
            !groupByFolders -> hiddenComics
            activeHiddenNode != null -> activeHiddenNode.directComics
            hiddenFolderNodes.isEmpty() -> hiddenComics
            else -> emptyList()
        }
    }
    val visibleScopeComics: List<ComicEntity> = remember(groupByFolders, activeHiddenNode, hiddenComics) {
        if (groupByFolders && activeHiddenNode != null) {
            activeHiddenNode.allComics
        } else {
            hiddenComics
        }
    }
    val visibleScopeIds: Set<Long> = remember(visibleScopeComics) {
        visibleScopeComics.map { it.id }.toSet()
    }

    val selectedComics = remember(hiddenComics, selectedIds) {
        hiddenComics.filter { it.id in selectedIds }
    }
    val lastReadHiddenComic = remember(hiddenComics, lastReadHiddenComicOverride) {
        lastReadHiddenComicOverride ?: LibraryViewModel.selectHiddenContinueReadingComic(hiddenComics)
    }
    val allSelected = visibleScopeIds.isNotEmpty() && visibleScopeIds.all { it in selectedIds }

    Dialog(
        onDismissRequest = onCloseAndLock,
        properties = DialogProperties(
            usePlatformDefaultWidth = false,
            securePolicy = SecureFlagPolicy.SecureOn
        )
    ) {
        val dialogView = LocalView.current
        DisposableEffect(dialogView) {
            val dialogWindow = (dialogView.parent as? DialogWindowProvider)?.window
            dialogWindow?.addFlags(WindowManager.LayoutParams.FLAG_SECURE)
            onDispose {
                dialogWindow?.clearFlags(WindowManager.LayoutParams.FLAG_SECURE)
            }
        }

        BackHandler {
            when {
                showChangePasswordDialog -> showChangePasswordDialog = false
                groupByFolders && effectiveHiddenPath.isNotEmpty() -> {
                    currentHiddenPath = effectiveHiddenPath.dropLast(1)
                }
                else -> onCloseAndLock()
            }
        }

        Box(modifier = Modifier.fillMaxSize()) {
            Surface(
                color = MaterialTheme.colorScheme.background,
                modifier = Modifier
                    .fillMaxSize()
                    .testTag("hidden_folder_dialog")
            ) {
                Column(
                    modifier = Modifier
                        .fillMaxSize()
                        .statusBarsPadding()
                        .navigationBarsPadding()
                ) {
                // Top Bar
                Surface(
                    color = MaterialTheme.colorScheme.surfaceContainerHigh,
                    tonalElevation = 4.dp
                ) {
                    Column(modifier = Modifier.fillMaxWidth()) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 8.dp, vertical = 8.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(4.dp)
                        ) {
                            IconButton(
                                onClick = {
                                    if (groupByFolders && effectiveHiddenPath.isNotEmpty()) {
                                        currentHiddenPath = effectiveHiddenPath.dropLast(1)
                                    } else {
                                        onCloseAndLock()
                                    }
                                },
                                modifier = Modifier.testTag("hidden_folder_close_button")
                            ) {
                                Icon(
                                    imageVector = Icons.AutoMirrored.Filled.ArrowBack,
                                    contentDescription = if (groupByFolders && effectiveHiddenPath.isNotEmpty()) {
                                        "Voltar para pasta anterior"
                                    } else {
                                        "Bloquear e voltar"
                                    }
                                )
                            }
                            Icon(
                                imageVector = Icons.Default.Lock,
                                contentDescription = null,
                                tint = MaterialTheme.colorScheme.tertiary
                            )
                            Column(
                                modifier = Modifier
                                    .weight(1f)
                                    .padding(start = 4.dp)
                            ) {
                                Text(
                                    text = activeHiddenNode?.let { "${it.name} (${it.totalCount})" }
                                        ?: "Pasta Secreta (${hiddenComics.size})",
                                    style = MaterialTheme.typography.titleMedium,
                                    fontWeight = FontWeight.Bold,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                                Text(
                                    text = if (activeHiddenNode != null) {
                                        effectiveHiddenPath.joinToString(" › ")
                                    } else {
                                        "Organizada por pastas • Sincronizada na sua conta"
                                    },
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                            }
                            TextButton(
                                onClick = onCloseAndLock,
                                modifier = Modifier
                                    .heightIn(min = 48.dp)
                                    .testTag("hidden_folder_lock_button")
                            ) {
                                Text("Bloquear")
                            }
                        }

                        // Action strip accessible strictly after unlocking: Change Password + Pastas + View Mode + Select All
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(start = 12.dp, end = 12.dp, bottom = 10.dp),
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Row(
                                modifier = Modifier
                                    .weight(1f)
                                    .horizontalScroll(rememberScrollState()),
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                AssistChip(
                                    onClick = { showChangePasswordDialog = true },
                                    leadingIcon = {
                                        Icon(
                                            imageVector = Icons.Default.Key,
                                            contentDescription = null,
                                            modifier = Modifier.size(18.dp)
                                        )
                                    },
                                    label = { Text("Trocar senha") },
                                    modifier = Modifier
                                        .heightIn(min = 48.dp)
                                        .testTag("hidden_folder_change_password_button")
                                )

                                if (hiddenComics.isNotEmpty()) {
                                    FilterChip(
                                        selected = groupByFolders,
                                        onClick = {
                                            groupByFolders = !groupByFolders
                                            if (!groupByFolders) currentHiddenPath = emptyList()
                                        },
                                        leadingIcon = {
                                            Icon(
                                                imageVector = Icons.Default.FolderCopy,
                                                contentDescription = null,
                                                modifier = Modifier.size(18.dp)
                                            )
                                        },
                                        label = { Text("Pastas (${hiddenFolderNodes.size})") },
                                        modifier = Modifier
                                            .heightIn(min = 48.dp)
                                            .testTag("hidden_folder_toggle_group")
                                    )

                                    AssistChip(
                                        onClick = { isGridView = !isGridView },
                                        leadingIcon = {
                                            Icon(
                                                imageVector = if (isGridView) Icons.AutoMirrored.Filled.ViewList else Icons.Default.GridView,
                                                contentDescription = null,
                                                modifier = Modifier.size(18.dp)
                                            )
                                        },
                                        label = { Text(if (isGridView) "Lista" else "Grade") },
                                        modifier = Modifier
                                            .heightIn(min = 48.dp)
                                            .testTag("hidden_folder_toggle_view_mode")
                                    )
                                }
                            }

                            if (hiddenComics.isNotEmpty()) {
                                IconButton(
                                    onClick = {
                                        selectedIds = if (allSelected) {
                                            selectedIds - visibleScopeIds
                                        } else {
                                            selectedIds + visibleScopeIds
                                        }
                                    },
                                    modifier = Modifier.testTag("hidden_folder_select_all_button")
                                ) {
                                    Icon(
                                        imageVector = Icons.Default.SelectAll,
                                        contentDescription = if (allSelected) "Desmarcar tudo" else "Selecionar tudo",
                                        tint = if (allSelected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant
                                    )
                                }
                            }
                        }

                        // Clickable nested folder breadcrumbs inside Secret Folder
                        if (groupByFolders && effectiveHiddenPath.isNotEmpty()) {
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .horizontalScroll(rememberScrollState())
                                    .padding(start = 12.dp, end = 12.dp, bottom = 10.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(4.dp)
                            ) {
                                AssistChip(
                                    onClick = { currentHiddenPath = emptyList() },
                                    label = { Text("Pasta Secreta") },
                                    modifier = Modifier
                                        .heightIn(min = 48.dp)
                                        .testTag("hidden_folder_breadcrumb_root")
                                )
                                effectiveHiddenPath.forEachIndexed { idx, segment ->
                                    val isCurrent = idx == effectiveHiddenPath.lastIndex
                                    Text(
                                        text = "›",
                                        style = MaterialTheme.typography.titleSmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant
                                    )
                                    FilterChip(
                                        selected = isCurrent,
                                        onClick = {
                                            if (!isCurrent) {
                                                currentHiddenPath = effectiveHiddenPath.take(idx + 1)
                                            }
                                        },
                                        label = {
                                            Text(
                                                text = segment,
                                                maxLines = 1,
                                                overflow = TextOverflow.Ellipsis
                                            )
                                        },
                                        modifier = Modifier
                                            .heightIn(min = 48.dp)
                                            .testTag("hidden_folder_breadcrumb_$idx")
                                    )
                                }
                            }
                        }
                    }
                }

                if (hiddenComics.isEmpty()) {
                    Box(
                        modifier = Modifier
                            .weight(1f)
                            .fillMaxWidth()
                            .padding(28.dp),
                        contentAlignment = Alignment.Center
                    ) {
                        Column(
                            horizontalAlignment = Alignment.CenterHorizontally,
                            verticalArrangement = Arrangement.spacedBy(10.dp)
                        ) {
                            Icon(
                                imageVector = Icons.Default.VisibilityOff,
                                contentDescription = null,
                                tint = MaterialTheme.colorScheme.onSurfaceVariant,
                                modifier = Modifier.size(48.dp)
                            )
                            Text(
                                text = "Nenhuma HQ oculta no momento",
                                style = MaterialTheme.typography.titleMedium,
                                fontWeight = FontWeight.Bold
                            )
                            Text(
                                text = "Toque nos 3 pontos de qualquer pasta ou use \"Ocultar Visualização\" no menu lateral para guardar aqui mantendo a organização em pastas.",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                    }
                } else {
                    if (isGridView) {
                        LazyVerticalGrid(
                            columns = GridCells.Adaptive(minSize = 152.dp),
                            modifier = Modifier
                                .weight(1f)
                                .testTag("hidden_folder_grid"),
                            contentPadding = PaddingValues(16.dp),
                            horizontalArrangement = Arrangement.spacedBy(12.dp),
                            verticalArrangement = Arrangement.spacedBy(12.dp)
                        ) {
                            if (lastReadHiddenComic != null && effectiveHiddenPath.isEmpty()) {
                                item(key = "hidden_last_read_header", span = { GridItemSpan(maxLineSpan) }) {
                                    HiddenLastReadCard(
                                        comic = lastReadHiddenComic,
                                        onContinue = { onOpenComic(lastReadHiddenComic) }
                                    )
                                }
                            }
                            if (visibleSubfolders.isNotEmpty()) {
                                gridItems(visibleSubfolders, key = { "hidden_tree_${it.fullPathKey}" }) { node ->
                                    val folderIds = node.allComicIds.toSet()
                                    val isFolderSelected = folderIds.isNotEmpty() && folderIds.all { it in selectedIds }
                                    val hasSubfolders = node.hasSubfolders
                                    Surface(
                                        shape = MaterialTheme.shapes.large,
                                        color = if (isFolderSelected) {
                                            MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.28f)
                                        } else {
                                            MaterialTheme.colorScheme.surfaceContainer
                                        },
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .border(
                                                width = if (isFolderSelected) 2.dp else if (hasSubfolders) 1.5.dp else 1.dp,
                                                color = when {
                                                    isFolderSelected -> MaterialTheme.colorScheme.primary
                                                    hasSubfolders -> MaterialTheme.colorScheme.primary.copy(alpha = 0.5f)
                                                    else -> MaterialTheme.colorScheme.outlineVariant
                                                },
                                                shape = MaterialTheme.shapes.large
                                            )
                                            .clip(MaterialTheme.shapes.large)
                                            .clickable { currentHiddenPath = node.pathSegments }
                                            .testTag("hidden_folder_grid_node_${node.fullPathKey}")
                                    ) {
                                        Column {
                                            Row(
                                                modifier = Modifier
                                                    .fillMaxWidth()
                                                    .background(
                                                        MaterialTheme.colorScheme.primaryContainer.copy(
                                                            alpha = if (hasSubfolders) 0.72f else 0.44f
                                                        )
                                                    )
                                                    .padding(horizontal = 10.dp, vertical = 6.dp),
                                                verticalAlignment = Alignment.CenterVertically,
                                                horizontalArrangement = Arrangement.spacedBy(5.dp)
                                            ) {
                                                Icon(
                                                    imageVector = if (hasSubfolders) Icons.Default.FolderCopy else Icons.Default.Folder,
                                                    contentDescription = null,
                                                    tint = MaterialTheme.colorScheme.primary,
                                                    modifier = Modifier.size(16.dp)
                                                )
                                                Text(
                                                    text = if (hasSubfolders) {
                                                        "${node.subfolders.size} pastas • ${node.totalCount} HQs"
                                                    } else {
                                                        "${node.totalCount} HQ(s)"
                                                    },
                                                    style = MaterialTheme.typography.labelSmall,
                                                    fontWeight = FontWeight.Bold,
                                                    color = MaterialTheme.colorScheme.onPrimaryContainer,
                                                    maxLines = 1,
                                                    overflow = TextOverflow.Ellipsis
                                                )
                                            }
                                            Box(
                                                modifier = Modifier
                                                    .fillMaxWidth()
                                                    .aspectRatio(0.78f)
                                                    .background(MaterialTheme.colorScheme.surfaceContainerHigh)
                                            ) {
                                                if (hasSubfolders) {
                                                    ParentFolderTypographicCover(
                                                        folderName = node.name,
                                                        modifier = Modifier.fillMaxSize()
                                                    )
                                                } else {
                                                    ComicArtworkCover(
                                                        comic = node.coverComic,
                                                        contentDescription = "Pasta ${node.name}",
                                                        compact = true,
                                                        modifier = Modifier.fillMaxSize()
                                                    )
                                                    Box(
                                                        modifier = Modifier
                                                            .fillMaxWidth()
                                                            .height(56.dp)
                                                            .align(Alignment.BottomCenter)
                                                            .background(
                                                                Brush.verticalGradient(
                                                                    colors = listOf(Color.Transparent, Color(0xD90D1017))
                                                                )
                                                            )
                                                    )
                                                }

                                                IconButton(
                                                    onClick = {
                                                        selectedIds = if (isFolderSelected) {
                                                            selectedIds - folderIds
                                                        } else {
                                                            selectedIds + folderIds
                                                        }
                                                    },
                                                    modifier = Modifier
                                                        .align(Alignment.TopStart)
                                                        .testTag("hidden_folder_select_${node.fullPathKey}")
                                                ) {
                                                    Box(
                                                        modifier = Modifier
                                                            .size(30.dp)
                                                            .clip(CircleShape)
                                                            .background(Color(0x990B0D14)),
                                                        contentAlignment = Alignment.Center
                                                    ) {
                                                        Icon(
                                                            imageVector = if (isFolderSelected) Icons.Default.CheckCircle else Icons.Default.RadioButtonUnchecked,
                                                            contentDescription = if (isFolderSelected) "Desmarcar pasta" else "Marcar pasta",
                                                            tint = if (isFolderSelected) MaterialTheme.colorScheme.primary else Color.White,
                                                            modifier = Modifier.size(20.dp)
                                                        )
                                                    }
                                                }
                                            }
                                            Column(
                                                modifier = Modifier.padding(horizontal = 10.dp, vertical = 8.dp),
                                                verticalArrangement = Arrangement.spacedBy(3.dp)
                                            ) {
                                                Text(
                                                    text = node.name,
                                                    style = MaterialTheme.typography.titleSmall,
                                                    fontWeight = FontWeight.Bold,
                                                    maxLines = 2,
                                                    overflow = TextOverflow.Ellipsis
                                                )
                                                Text(
                                                    text = if (hasSubfolders) {
                                                        node.subfolders.take(2).joinToString(" • ") { it.name }
                                                    } else {
                                                        node.issueRangeLabel.ifBlank { "${node.totalCount} edição(ões)" }
                                                    },
                                                    style = MaterialTheme.typography.labelSmall,
                                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                                    maxLines = 1,
                                                    overflow = TextOverflow.Ellipsis
                                                )
                                                if (node.averageProgress > 0f) {
                                                    LinearProgressIndicator(
                                                        progress = { node.averageProgress },
                                                        modifier = Modifier
                                                            .fillMaxWidth()
                                                            .height(4.dp)
                                                            .clip(RoundedCornerShape(3.dp)),
                                                        color = MaterialTheme.colorScheme.primary
                                                    )
                                                }
                                            }
                                            HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.45f))
                                            Row(
                                                modifier = Modifier
                                                    .fillMaxWidth()
                                                    .padding(horizontal = 4.dp),
                                                horizontalArrangement = Arrangement.SpaceEvenly,
                                                verticalAlignment = Alignment.CenterVertically
                                            ) {
                                                IconButton(
                                                    onClick = {
                                                        onUnhideComics(node.allComics)
                                                        selectedIds = selectedIds - folderIds
                                                    },
                                                    modifier = Modifier.testTag("hidden_folder_unhide_${node.fullPathKey}")
                                                ) {
                                                    Icon(
                                                        imageVector = Icons.Default.Visibility,
                                                        contentDescription = "Desocultar pasta ${node.name}",
                                                        tint = MaterialTheme.colorScheme.primary
                                                    )
                                                }
                                                IconButton(
                                                    onClick = { pendingDeleteTargets = node.allComics },
                                                    modifier = Modifier.testTag("hidden_folder_delete_${node.fullPathKey}")
                                                ) {
                                                    Icon(
                                                        imageVector = Icons.Default.DeleteForever,
                                                        contentDescription = "Apagar pasta ${node.name}",
                                                        tint = MaterialTheme.colorScheme.error
                                                    )
                                                }
                                            }
                                        }
                                    }
                                }
                            }
                            gridItems(visibleComics, key = { it.id }) { comic ->
                                val isSelected = comic.id in selectedIds
                                val progressLabel = formatHiddenComicProgressLabel(comic)
                                Surface(
                                    shape = MaterialTheme.shapes.medium,
                                    color = if (isSelected) {
                                        MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.28f)
                                    } else {
                                        MaterialTheme.colorScheme.surfaceContainer
                                    },
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .border(
                                            width = if (isSelected) 2.dp else 1.dp,
                                            color = if (isSelected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.outlineVariant,
                                            shape = MaterialTheme.shapes.medium
                                        )
                                        .clip(MaterialTheme.shapes.medium)
                                        .clickable { onOpenComic(comic) }
                                        .testTag("hidden_comic_grid_card_${comic.id}")
                                ) {
                                    Column {
                                        Box(
                                            modifier = Modifier
                                                .fillMaxWidth()
                                                .aspectRatio(0.68f)
                                                .background(MaterialTheme.colorScheme.surfaceContainerHigh)
                                        ) {
                                            ComicArtworkCover(
                                                comic = comic,
                                                contentDescription = comic.title,
                                                compact = true,
                                                modifier = Modifier.fillMaxSize()
                                            )
                                            IconButton(
                                                onClick = {
                                                    selectedIds = if (isSelected) selectedIds - comic.id else selectedIds + comic.id
                                                },
                                                modifier = Modifier
                                                    .align(Alignment.TopStart)
                                                    .testTag("hidden_comic_select_${comic.id}")
                                            ) {
                                                Surface(
                                                    shape = RoundedCornerShape(50),
                                                    color = MaterialTheme.colorScheme.scrim.copy(alpha = 0.65f)
                                                ) {
                                                    Icon(
                                                        imageVector = if (isSelected) Icons.Default.CheckCircle else Icons.Default.RadioButtonUnchecked,
                                                        contentDescription = if (isSelected) "Desmarcar" else "Marcar",
                                                        tint = if (isSelected) MaterialTheme.colorScheme.primary else Color.White,
                                                        modifier = Modifier.padding(4.dp).size(20.dp)
                                                    )
                                                }
                                            }
                                            Surface(
                                                shape = RoundedCornerShape(6.dp),
                                                color = MaterialTheme.colorScheme.surfaceContainerHigh.copy(alpha = 0.9f),
                                                modifier = Modifier
                                                    .align(Alignment.TopEnd)
                                                    .padding(8.dp)
                                            ) {
                                                Text(
                                                    text = if (comic.isCloudOnly) "${comic.format.uppercase()} • Nuvem" else comic.format.uppercase(),
                                                    style = MaterialTheme.typography.labelSmall,
                                                    fontWeight = FontWeight.Bold,
                                                    modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp)
                                                )
                                            }
                                        }
                                        Column(
                                            modifier = Modifier.padding(horizontal = 10.dp, vertical = 8.dp),
                                            verticalArrangement = Arrangement.spacedBy(3.dp)
                                        ) {
                                            Text(
                                                text = comic.title,
                                                style = MaterialTheme.typography.titleSmall,
                                                fontWeight = FontWeight.SemiBold,
                                                maxLines = 2,
                                                overflow = TextOverflow.Ellipsis
                                            )
                                            Text(
                                                text = progressLabel,
                                                style = MaterialTheme.typography.labelSmall,
                                                color = if (comic.progressFraction > 0f || comic.isCompleted) {
                                                    MaterialTheme.colorScheme.primary
                                                } else {
                                                    MaterialTheme.colorScheme.onSurfaceVariant
                                                },
                                                fontWeight = if (comic.progressFraction > 0f || comic.isCompleted) FontWeight.SemiBold else FontWeight.Normal,
                                                maxLines = 1,
                                                overflow = TextOverflow.Ellipsis
                                            )
                                            if (comic.progressFraction > 0f) {
                                                LinearProgressIndicator(
                                                    progress = { comic.progressFraction },
                                                    modifier = Modifier
                                                        .fillMaxWidth()
                                                        .height(4.dp)
                                                        .clip(RoundedCornerShape(3.dp)),
                                                    color = MaterialTheme.colorScheme.primary
                                                )
                                            }
                                            if (!groupByFolders && comic.folderPath.isNotBlank()) {
                                                Text(
                                                    text = comic.folderPath,
                                                    style = MaterialTheme.typography.labelSmall,
                                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                                    maxLines = 1,
                                                    overflow = TextOverflow.Ellipsis
                                                )
                                            }
                                        }
                                        HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.45f))
                                        Row(
                                            modifier = Modifier
                                                .fillMaxWidth()
                                                .padding(horizontal = 4.dp),
                                            horizontalArrangement = Arrangement.SpaceEvenly,
                                            verticalAlignment = Alignment.CenterVertically
                                        ) {
                                            IconButton(
                                                onClick = { onUnhideComics(listOf(comic)) },
                                                modifier = Modifier.testTag("hidden_comic_unhide_${comic.id}")
                                            ) {
                                                Icon(
                                                    imageVector = Icons.Default.Visibility,
                                                    contentDescription = "Desocultar ${comic.title}",
                                                    tint = MaterialTheme.colorScheme.primary
                                                )
                                            }
                                            IconButton(
                                                onClick = { pendingDeleteTargets = listOf(comic) },
                                                modifier = Modifier.testTag("hidden_comic_delete_${comic.id}")
                                            ) {
                                                Icon(
                                                    imageVector = Icons.Default.DeleteForever,
                                                    contentDescription = "Apagar ${comic.title}",
                                                    tint = MaterialTheme.colorScheme.error
                                                )
                                            }
                                        }
                                    }
                                }
                            }
                        }
                    } else {
                        LazyColumn(
                            modifier = Modifier
                                .weight(1f)
                                .testTag("hidden_folder_list"),
                            contentPadding = PaddingValues(16.dp),
                            verticalArrangement = Arrangement.spacedBy(10.dp)
                        ) {
                            if (lastReadHiddenComic != null && effectiveHiddenPath.isEmpty()) {
                                item(key = "hidden_last_read_header_list") {
                                    HiddenLastReadCard(
                                        comic = lastReadHiddenComic,
                                        onContinue = { onOpenComic(lastReadHiddenComic) }
                                    )
                                }
                            }
                            if (visibleSubfolders.isNotEmpty()) {
                                items(visibleSubfolders, key = { "hidden_tree_row_${it.fullPathKey}" }) { node ->
                                    val folderIds = node.allComicIds.toSet()
                                    val isFolderSelected = folderIds.isNotEmpty() && folderIds.all { it in selectedIds }
                                    val hasSubfolders = node.hasSubfolders
                                    Surface(
                                        shape = MaterialTheme.shapes.medium,
                                        color = if (isFolderSelected) {
                                            MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.25f)
                                        } else {
                                            MaterialTheme.colorScheme.surfaceContainer
                                        },
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .border(
                                                width = if (isFolderSelected) 2.dp else 1.dp,
                                                color = when {
                                                    isFolderSelected -> MaterialTheme.colorScheme.primary
                                                    hasSubfolders -> MaterialTheme.colorScheme.primary.copy(alpha = 0.42f)
                                                    else -> MaterialTheme.colorScheme.outlineVariant
                                                },
                                                shape = MaterialTheme.shapes.medium
                                            )
                                            .clip(MaterialTheme.shapes.medium)
                                            .clickable { currentHiddenPath = node.pathSegments }
                                            .testTag("hidden_folder_list_node_${node.fullPathKey}")
                                    ) {
                                        Row(
                                            modifier = Modifier
                                                .fillMaxWidth()
                                                .padding(start = 4.dp, end = 6.dp, top = 8.dp, bottom = 8.dp),
                                            verticalAlignment = Alignment.CenterVertically,
                                            horizontalArrangement = Arrangement.spacedBy(6.dp)
                                        ) {
                                            IconButton(
                                                onClick = {
                                                    selectedIds = if (isFolderSelected) {
                                                        selectedIds - folderIds
                                                    } else {
                                                        selectedIds + folderIds
                                                    }
                                                },
                                                modifier = Modifier.testTag("hidden_folder_select_${node.fullPathKey}")
                                            ) {
                                                Icon(
                                                    imageVector = if (isFolderSelected) Icons.Default.CheckCircle else Icons.Default.RadioButtonUnchecked,
                                                    contentDescription = if (isFolderSelected) "Desmarcar pasta" else "Marcar pasta",
                                                    tint = if (isFolderSelected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant
                                                )
                                            }
                                            Box(
                                                modifier = Modifier
                                                    .size(40.dp)
                                                    .clip(RoundedCornerShape(10.dp))
                                                    .background(
                                                        if (hasSubfolders) {
                                                            MaterialTheme.colorScheme.primaryContainer
                                                        } else {
                                                            MaterialTheme.colorScheme.surfaceContainerHigh
                                                        }
                                                    ),
                                                contentAlignment = Alignment.Center
                                            ) {
                                                Icon(
                                                    imageVector = if (hasSubfolders) Icons.Default.FolderCopy else Icons.Default.Folder,
                                                    contentDescription = null,
                                                    tint = MaterialTheme.colorScheme.primary,
                                                    modifier = Modifier.size(21.dp)
                                                )
                                            }
                                            Column(
                                                modifier = Modifier.weight(1f),
                                                verticalArrangement = Arrangement.spacedBy(2.dp)
                                            ) {
                                                Text(
                                                    text = node.name,
                                                    style = MaterialTheme.typography.titleSmall,
                                                    fontWeight = FontWeight.Bold,
                                                    maxLines = 1,
                                                    overflow = TextOverflow.Ellipsis
                                                )
                                                Text(
                                                    text = if (hasSubfolders) {
                                                        "${node.subfolders.size} subpasta(s) • ${node.totalCount} HQ(s)"
                                                    } else {
                                                        "${node.totalCount} HQ(s) • ${node.issueRangeLabel}"
                                                    },
                                                    style = MaterialTheme.typography.labelSmall,
                                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                                    maxLines = 1,
                                                    overflow = TextOverflow.Ellipsis
                                                )
                                                if (node.averageProgress > 0f) {
                                                    LinearProgressIndicator(
                                                        progress = { node.averageProgress },
                                                        modifier = Modifier
                                                            .fillMaxWidth()
                                                            .height(3.dp)
                                                            .clip(RoundedCornerShape(2.dp)),
                                                        color = MaterialTheme.colorScheme.primary
                                                    )
                                                }
                                            }
                                            IconButton(
                                                onClick = {
                                                    onUnhideComics(node.allComics)
                                                    selectedIds = selectedIds - folderIds
                                                },
                                                modifier = Modifier.testTag("hidden_folder_unhide_${node.fullPathKey}")
                                            ) {
                                                Icon(
                                                    imageVector = Icons.Default.Visibility,
                                                    contentDescription = "Desocultar pasta ${node.name}",
                                                    tint = MaterialTheme.colorScheme.primary
                                                )
                                            }
                                            IconButton(
                                                onClick = { pendingDeleteTargets = node.allComics },
                                                modifier = Modifier.testTag("hidden_folder_delete_${node.fullPathKey}")
                                            ) {
                                                Icon(
                                                    imageVector = Icons.Default.DeleteForever,
                                                    contentDescription = "Apagar pasta ${node.name}",
                                                    tint = MaterialTheme.colorScheme.error
                                                )
                                            }
                                            Icon(
                                                imageVector = Icons.AutoMirrored.Filled.KeyboardArrowRight,
                                                contentDescription = "Abrir pasta",
                                                tint = MaterialTheme.colorScheme.onSurfaceVariant,
                                                modifier = Modifier.size(20.dp)
                                            )
                                        }
                                    }
                                }
                            }
                            items(visibleComics, key = { it.id }) { comic ->
                                val isSelected = comic.id in selectedIds
                                val progressLabel = formatHiddenComicProgressLabel(comic)
                                Surface(
                                    shape = MaterialTheme.shapes.medium,
                                    color = if (isSelected) {
                                        MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.25f)
                                    } else {
                                        MaterialTheme.colorScheme.surfaceContainer
                                    },
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .border(
                                            width = if (isSelected) 2.dp else 1.dp,
                                            color = if (isSelected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.outlineVariant,
                                            shape = MaterialTheme.shapes.medium
                                        )
                                        .clip(MaterialTheme.shapes.medium)
                                        .clickable { onOpenComic(comic) }
                                        .testTag("hidden_comic_row_${comic.id}")
                                ) {
                                    Row(
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .padding(start = 4.dp, end = 6.dp, top = 8.dp, bottom = 8.dp),
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                                    ) {
                                        IconButton(
                                            onClick = {
                                                selectedIds = if (isSelected) {
                                                    selectedIds - comic.id
                                                } else {
                                                    selectedIds + comic.id
                                                }
                                            },
                                            modifier = Modifier.testTag("hidden_comic_select_${comic.id}")
                                        ) {
                                            Icon(
                                                imageVector = if (isSelected) Icons.Default.CheckCircle else Icons.Default.RadioButtonUnchecked,
                                                contentDescription = if (isSelected) "Desmarcar" else "Marcar",
                                                tint = if (isSelected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant
                                            )
                                        }

                                        Box(
                                            modifier = Modifier
                                                .width(48.dp)
                                                .height(68.dp)
                                                .clip(RoundedCornerShape(8.dp))
                                                .background(MaterialTheme.colorScheme.surfaceContainerHigh)
                                        ) {
                                            ComicArtworkCover(
                                                comic = comic,
                                                contentDescription = comic.title,
                                                compact = true,
                                                modifier = Modifier.fillMaxSize()
                                            )
                                        }

                                        Column(
                                            modifier = Modifier.weight(1f),
                                            verticalArrangement = Arrangement.spacedBy(3.dp)
                                        ) {
                                            Text(
                                                text = comic.title,
                                                style = MaterialTheme.typography.titleSmall,
                                                fontWeight = FontWeight.SemiBold,
                                                maxLines = 2,
                                                overflow = TextOverflow.Ellipsis
                                            )
                                            Text(
                                                text = buildString {
                                                    append(comic.format.uppercase())
                                                    if (!comic.isCloudOnly && comic.fileSizeBytes > 0L) {
                                                        append(" • ")
                                                        append(ComicMetadataParser.formatFileSize(comic.fileSizeBytes))
                                                    } else if (comic.isCloudOnly) {
                                                        append(" • Nuvem")
                                                    }
                                                    if (!groupByFolders && comic.folderPath.isNotBlank()) {
                                                        append(" • ")
                                                        append(comic.folderPath)
                                                    }
                                                },
                                                style = MaterialTheme.typography.labelSmall,
                                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                                maxLines = 1,
                                                overflow = TextOverflow.Ellipsis
                                            )
                                            Text(
                                                text = progressLabel,
                                                style = MaterialTheme.typography.labelSmall,
                                                color = if (comic.progressFraction > 0f || comic.isCompleted) {
                                                    MaterialTheme.colorScheme.primary
                                                } else {
                                                    MaterialTheme.colorScheme.onSurfaceVariant
                                                },
                                                fontWeight = if (comic.progressFraction > 0f || comic.isCompleted) FontWeight.SemiBold else FontWeight.Normal,
                                                maxLines = 1,
                                                overflow = TextOverflow.Ellipsis
                                            )
                                            if (comic.progressFraction > 0f) {
                                                LinearProgressIndicator(
                                                    progress = { comic.progressFraction },
                                                    modifier = Modifier
                                                        .fillMaxWidth()
                                                        .height(4.dp)
                                                        .clip(RoundedCornerShape(3.dp)),
                                                    color = MaterialTheme.colorScheme.primary
                                                )
                                            }
                                        }

                                        IconButton(
                                            onClick = { onUnhideComics(listOf(comic)) },
                                            modifier = Modifier.testTag("hidden_comic_unhide_${comic.id}")
                                        ) {
                                            Icon(
                                                imageVector = Icons.Default.Visibility,
                                                contentDescription = "Desocultar ${comic.title}",
                                                tint = MaterialTheme.colorScheme.primary
                                            )
                                        }

                                        IconButton(
                                            onClick = { pendingDeleteTargets = listOf(comic) },
                                            modifier = Modifier.testTag("hidden_comic_delete_${comic.id}")
                                        ) {
                                            Icon(
                                                imageVector = Icons.Default.DeleteForever,
                                                contentDescription = "Apagar ${comic.title}",
                                                tint = MaterialTheme.colorScheme.error
                                            )
                                        }
                                    }
                                }
                            }
                        }
                    }

                    // Batch action footer inside Secret Folder
                    Surface(
                        color = MaterialTheme.colorScheme.surfaceContainerHigh,
                        tonalElevation = 6.dp
                    ) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 14.dp, vertical = 10.dp),
                            horizontalArrangement = Arrangement.spacedBy(10.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            OutlinedButton(
                                onClick = {
                                    val targets = if (selectedComics.isNotEmpty()) selectedComics else visibleScopeComics
                                    onUnhideComics(targets)
                                    selectedIds = emptySet()
                                },
                                modifier = Modifier
                                    .weight(1f)
                                    .height(48.dp)
                                    .testTag("hidden_folder_unhide_batch")
                            ) {
                                Icon(Icons.Default.Visibility, contentDescription = null, modifier = Modifier.size(18.dp))
                                Spacer(modifier = Modifier.width(6.dp))
                                Text(
                                    text = when {
                                        selectedComics.isNotEmpty() -> "Desocultar (${selectedComics.size})"
                                        activeHiddenNode != null -> "Desocultar Pasta"
                                        else -> "Desocultar Tudo"
                                    },
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                            }

                            Button(
                                enabled = selectedComics.isNotEmpty(),
                                onClick = { pendingDeleteTargets = selectedComics },
                                colors = ButtonDefaults.buttonColors(
                                    containerColor = MaterialTheme.colorScheme.error,
                                    contentColor = MaterialTheme.colorScheme.onError
                                ),
                                modifier = Modifier
                                    .weight(1f)
                                    .height(48.dp)
                                    .testTag("hidden_folder_delete_batch")
                            ) {
                                Icon(Icons.Default.DeleteForever, contentDescription = null, modifier = Modifier.size(18.dp))
                                Spacer(modifier = Modifier.width(6.dp))
                                Text("Apagar (${selectedComics.size})")
                            }
                        }
                    }
                }
            }
            }
            if (showPrivacyBlackout) {
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .background(Color.Black)
                        .testTag("hidden_folder_privacy_blackout")
                )
            }
        }
    }

    if (pendingDeleteTargets.isNotEmpty()) {
        DeleteFromAppAndFirebaseConfirmDialog(
            count = pendingDeleteTargets.size,
            onConfirm = {
                onDeleteFromAppAndFirebase(pendingDeleteTargets)
                selectedIds = emptySet()
                pendingDeleteTargets = emptyList()
            },
            onDismiss = { pendingDeleteTargets = emptyList() }
        )
    }

    if (showChangePasswordDialog) {
        HiddenFolderPasswordDialog(
            hasPassword = true,
            isChangePasswordMode = true,
            onRegisterPassword = onChangePassword,
            onVerifyPassword = { false },
            onDismiss = { showChangePasswordDialog = false }
        )
    }
}

private fun formatHiddenComicProgressLabel(comic: ComicEntity): String {
    return when {
        comic.isCompleted && comic.totalPages > 0 -> "Concluído • ${comic.totalPages} págs"
        comic.isCompleted -> "Concluído"
        comic.totalPages > 0 && comic.currentPage > 0 -> {
            val pct = (comic.progressFraction * 100f).toInt().coerceIn(0, 100)
            "Pág. ${comic.currentPage + 1}/${comic.totalPages} • $pct%"
        }
        comic.currentPage > 0 -> "Pág. ${comic.currentPage + 1}"
        comic.totalPages > 0 -> "${comic.totalPages} págs • Não lido"
        else -> if (comic.isCloudOnly) "Na nuvem • Toque para ler/baixar" else "Não lido"
    }
}

@Composable
private fun HiddenLastReadCard(
    comic: ComicEntity,
    onContinue: () -> Unit
) {
    val progressLabel = formatHiddenComicProgressLabel(comic)
    Surface(
        shape = MaterialTheme.shapes.large,
        color = MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.32f),
        modifier = Modifier
            .fillMaxWidth()
            .border(
                width = 1.dp,
                color = MaterialTheme.colorScheme.primary.copy(alpha = 0.45f),
                shape = MaterialTheme.shapes.large
            )
            .clip(MaterialTheme.shapes.large)
            .clickable(onClick = onContinue)
            .testTag("hidden_last_read_card")
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(12.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Box(
                modifier = Modifier
                    .width(56.dp)
                    .height(80.dp)
                    .clip(RoundedCornerShape(10.dp))
                    .background(MaterialTheme.colorScheme.surfaceContainerHigh)
            ) {
                ComicArtworkCover(
                    comic = comic,
                    contentDescription = comic.title,
                    compact = true,
                    modifier = Modifier.fillMaxSize()
                )
            }
            Column(
                modifier = Modifier.weight(1f),
                verticalArrangement = Arrangement.spacedBy(4.dp)
            ) {
                Text(
                    text = "ÚLTIMA LEITURA NA PASTA SECRETA",
                    style = MaterialTheme.typography.labelSmall,
                    fontWeight = FontWeight.ExtraBold,
                    color = MaterialTheme.colorScheme.primary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                Text(
                    text = comic.title,
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.Bold,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis
                )
                Text(
                    text = progressLabel,
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                if (comic.progressFraction > 0f) {
                    LinearProgressIndicator(
                        progress = { comic.progressFraction },
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(5.dp)
                            .clip(RoundedCornerShape(4.dp)),
                        color = MaterialTheme.colorScheme.primary
                    )
                }
            }
            Button(
                onClick = onContinue,
                modifier = Modifier
                    .heightIn(min = 48.dp)
                    .testTag("hidden_last_read_continue_button")
            ) {
                Icon(
                    imageVector = Icons.Default.PlayArrow,
                    contentDescription = null,
                    modifier = Modifier.size(18.dp)
                )
                Spacer(modifier = Modifier.width(4.dp))
                Text("Ler")
            }
        }
    }
}
