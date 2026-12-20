package com.example.ui.components

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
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
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.AccountCircle
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.CloudDone
import androidx.compose.material.icons.filled.CloudSync
import androidx.compose.material.icons.filled.Folder
import androidx.compose.material.icons.filled.FolderCopy
import androidx.compose.material.icons.automirrored.filled.Logout
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.RadioButtonUnchecked
import androidx.compose.material.icons.filled.Sync
import androidx.compose.material.icons.filled.VisibilityOff
import androidx.compose.material.icons.outlined.CloudDownload
import androidx.compose.material3.Button
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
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
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import coil.compose.AsyncImage
import com.example.data.local.ComicEntity
import com.example.ui.viewmodel.ComicFolderGroup
import com.example.ui.viewmodel.ComicFolderNode
import com.example.ui.viewmodel.ComicFranchiseFolder
import java.io.File

/**
 * Arbitrary-depth Folder Card supporting nested hierarchies such as
 * Marvel -> Individual -> Homem-Aranha -> HQ.
 */
@Composable
fun FolderTreeCard(
    node: ComicFolderNode,
    onOpenFolder: () -> Unit,
    onDownloadFolderOffline: (() -> Unit)? = null,
    onHideFolder: (() -> Unit)? = null,
    isSelectionMode: Boolean = false,
    isSelected: Boolean = false,
    onToggleSelect: (() -> Unit)? = null,
    modifier: Modifier = Modifier
) {
    val hasSubfolders = node.hasSubfolders
    var menuExpanded by remember { mutableStateOf(false) }

    Surface(
        shape = MaterialTheme.shapes.large,
        color = if (isSelectionMode && isSelected) {
            MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.25f)
        } else {
            MaterialTheme.colorScheme.surfaceContainer
        },
        tonalElevation = if (hasSubfolders) 4.dp else 2.dp,
        modifier = modifier
            .fillMaxWidth()
            .border(
                width = when {
                    isSelectionMode && isSelected -> 2.5.dp
                    hasSubfolders -> 1.5.dp
                    else -> 1.dp
                },
                color = when {
                    isSelectionMode && isSelected -> MaterialTheme.colorScheme.primary
                    hasSubfolders -> MaterialTheme.colorScheme.primary.copy(alpha = 0.55f)
                    else -> MaterialTheme.colorScheme.outlineVariant
                },
                shape = MaterialTheme.shapes.large
            )
            .clip(MaterialTheme.shapes.large)
            .clickable {
                if (isSelectionMode) {
                    onToggleSelect?.invoke()
                } else {
                    onOpenFolder()
                }
            }
            .testTag("library_tree_folder_card_${node.fullPathKey}")
    ) {
        Column {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .background(
                        if (hasSubfolders) {
                            MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.72f)
                        } else {
                            MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.44f)
                        }
                    )
                    .padding(horizontal = 10.dp, vertical = 6.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(5.dp),
                    modifier = Modifier.weight(1f)
                ) {
                    Icon(
                        imageVector = if (hasSubfolders) Icons.Default.FolderCopy else Icons.Default.Folder,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.primary,
                        modifier = Modifier.size(16.dp)
                    )
                    Text(
                        text = when {
                            hasSubfolders -> "${node.subfolders.size} pastas • ${node.totalCount} HQs"
                            node.totalCount == 1 -> "1 HQ"
                            else -> "${node.totalCount} HQs"
                        },
                        style = MaterialTheme.typography.labelSmall,
                        fontWeight = FontWeight.Bold,
                        color = MaterialTheme.colorScheme.onPrimaryContainer,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
                if (node.cloudCount > 0) {
                    Icon(
                        imageVector = Icons.Default.CloudDone,
                        contentDescription = "Sincronizado na nuvem",
                        tint = MaterialTheme.colorScheme.secondary,
                        modifier = Modifier.size(15.dp)
                    )
                }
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
                    ComicCoverPreviewImage(
                        comic = node.coverComic,
                        contentDescription = "Pasta ${node.name}"
                    )

                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(66.dp)
                            .align(Alignment.BottomCenter)
                            .background(
                                Brush.verticalGradient(
                                    colors = listOf(Color.Transparent, Color(0xD90D1017))
                                )
                            )
                    )
                }

                val statusLabel = when {
                    hasSubfolders -> node.issueRangeLabel
                    node.offlineCount == node.totalCount -> "Offline"
                    node.offlineCount > 0 -> "${node.offlineCount} offline • ${node.cloudCount} nuvem"
                    else -> "Nuvem (0 MB)"
                }
                Surface(
                    shape = RoundedCornerShape(6.dp),
                    color = if (hasSubfolders) {
                        MaterialTheme.colorScheme.surfaceContainerHighest.copy(alpha = 0.92f)
                    } else {
                        Color(0xBF12151E)
                    },
                    modifier = Modifier
                        .align(Alignment.BottomStart)
                        .padding(8.dp)
                ) {
                    Text(
                        text = statusLabel,
                        style = MaterialTheme.typography.labelSmall,
                        color = if (hasSubfolders) MaterialTheme.colorScheme.onSurfaceVariant else Color.White,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp)
                    )
                }

                if (isSelectionMode) {
                    IconButton(
                        onClick = { onToggleSelect?.invoke() },
                        modifier = Modifier
                            .align(Alignment.TopEnd)
                            .testTag("tree_folder_select_${node.fullPathKey}")
                    ) {
                        Box(
                            modifier = Modifier
                                .size(32.dp)
                                .clip(CircleShape)
                                .background(
                                    if (isSelected) MaterialTheme.colorScheme.primary else Color(0x990B0D14)
                                ),
                            contentAlignment = Alignment.Center
                        ) {
                            Icon(
                                imageVector = if (isSelected) Icons.Default.CheckCircle else Icons.Default.RadioButtonUnchecked,
                                contentDescription = if (isSelected) "Pasta selecionada" else "Selecionar pasta",
                                tint = if (isSelected) MaterialTheme.colorScheme.onPrimary else Color.White,
                                modifier = Modifier.size(20.dp)
                            )
                        }
                    }
                } else if ((node.cloudCount > 0 && onDownloadFolderOffline != null) || onHideFolder != null) {
                    val canDownload = node.cloudCount > 0 && onDownloadFolderOffline != null
                    Box(modifier = Modifier.align(Alignment.TopEnd)) {
                        IconButton(
                            onClick = { menuExpanded = true },
                            modifier = Modifier.testTag("tree_folder_download_menu_${node.fullPathKey}")
                        ) {
                            Box(
                                modifier = Modifier
                                    .size(32.dp)
                                    .clip(CircleShape)
                                    .background(Color(0x990B0D14)),
                                contentAlignment = Alignment.Center
                            ) {
                                Icon(
                                    imageVector = Icons.Default.MoreVert,
                                    contentDescription = "Opções da pasta ${node.name}",
                                    tint = Color.White,
                                    modifier = Modifier.size(18.dp)
                                )
                            }
                        }
                        DropdownMenu(
                            expanded = menuExpanded,
                            onDismissRequest = { menuExpanded = false }
                        ) {
                            if (canDownload) {
                                DropdownMenuItem(
                                    text = { Text("Baixar pasta toda (${node.cloudCount})") },
                                    leadingIcon = {
                                        Icon(Icons.Outlined.CloudDownload, contentDescription = null)
                                    },
                                    onClick = {
                                        menuExpanded = false
                                        onDownloadFolderOffline?.invoke()
                                    }
                                )
                            }
                            if (onHideFolder != null) {
                                DropdownMenuItem(
                                    text = { Text("Ocultar pasta (${node.totalCount})") },
                                    leadingIcon = {
                                        Icon(Icons.Default.VisibilityOff, contentDescription = null)
                                    },
                                    onClick = {
                                        menuExpanded = false
                                        onHideFolder()
                                    },
                                    modifier = Modifier.testTag("tree_folder_hide_item_${node.fullPathKey}")
                                )
                            }
                        }
                    }
                }
            }

            Column(
                modifier = Modifier.padding(horizontal = 10.dp, vertical = 10.dp),
                verticalArrangement = Arrangement.spacedBy(4.dp)
            ) {
                Text(
                    text = node.name,
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.Bold,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                    color = MaterialTheme.colorScheme.onSurface
                )

                val subtitle = when {
                    hasSubfolders -> node.subfolders.take(2).joinToString(" • ") { it.name }
                    node.issueRangeLabel.isNotBlank() -> node.issueRangeLabel
                    node.completedCount > 0 -> "${node.completedCount}/${node.totalCount} lidas"
                    else -> "Toque para abrir"
                }
                Text(
                    text = subtitle,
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
        }
    }
}

/**
 * Top-level Franchise / Universe Folder Card (e.g. "Batman", "Vingadores", "Homem-Aranha").
 * Displays stacked mini-cover strips when grouping multiple series subfolders, or clean cover art
 * for standalone series.
 */
@Composable
fun FranchiseFolderCard(
    franchise: ComicFranchiseFolder,
    onOpenFranchise: () -> Unit,
    onDownloadFolderOffline: (() -> Unit)? = null,
    isSelectionMode: Boolean = false,
    isSelected: Boolean = false,
    onToggleSelect: (() -> Unit)? = null,
    modifier: Modifier = Modifier
) {
    val isMultiSeries = franchise.hasMultipleSubfolders
    val primaryCover = franchise.coverComic
    var menuExpanded by remember { mutableStateOf(false) }

    Surface(
        shape = MaterialTheme.shapes.large,
        color = if (isSelectionMode && isSelected) {
            MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.25f)
        } else {
            MaterialTheme.colorScheme.surfaceContainer
        },
        tonalElevation = if (isMultiSeries) 4.dp else 2.dp,
        modifier = modifier
            .fillMaxWidth()
            .border(
                width = when {
                    isSelectionMode && isSelected -> 2.5.dp
                    isMultiSeries -> 1.5.dp
                    else -> 1.dp
                },
                color = when {
                    isSelectionMode && isSelected -> MaterialTheme.colorScheme.primary
                    isMultiSeries -> MaterialTheme.colorScheme.primary.copy(alpha = 0.55f)
                    else -> MaterialTheme.colorScheme.outlineVariant
                },
                shape = MaterialTheme.shapes.large
            )
            .clip(MaterialTheme.shapes.large)
            .clickable {
                if (isSelectionMode) {
                    onToggleSelect?.invoke()
                } else {
                    onOpenFranchise()
                }
            }
            .testTag("library_franchise_card_${franchise.franchiseName}")
    ) {
        Column {
            // Top folder tab strip showing series & issue counts
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .background(
                        if (isMultiSeries) {
                            MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.72f)
                        } else {
                            MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.42f)
                        }
                    )
                    .padding(horizontal = 10.dp, vertical = 6.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(5.dp),
                    modifier = Modifier.weight(1f)
                ) {
                    Icon(
                        imageVector = if (isMultiSeries) Icons.Default.FolderCopy else Icons.Default.Folder,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.primary,
                        modifier = Modifier.size(16.dp)
                    )
                    Text(
                        text = if (isMultiSeries) {
                            "${franchise.subfolders.size} pastas • ${franchise.totalCount} HQs"
                        } else if (franchise.totalCount == 1) {
                            "1 HQ"
                        } else {
                            "${franchise.totalCount} HQs"
                        },
                        style = MaterialTheme.typography.labelSmall,
                        fontWeight = FontWeight.Bold,
                        color = MaterialTheme.colorScheme.onPrimaryContainer,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
                if (franchise.cloudCount > 0) {
                    Icon(
                        imageVector = Icons.Default.CloudDone,
                        contentDescription = "Sincronizado na nuvem",
                        tint = MaterialTheme.colorScheme.secondary,
                        modifier = Modifier.size(15.dp)
                    )
                }
            }

            // Parent folders with subfolders display large typography only (no cover image);
            // leaf folders containing files directly show cover artwork.
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .aspectRatio(0.78f)
                    .background(MaterialTheme.colorScheme.surfaceContainerHigh)
            ) {
                if (isMultiSeries) {
                    ParentFolderTypographicCover(
                        folderName = franchise.franchiseName,
                        modifier = Modifier.fillMaxSize()
                    )
                } else {
                    ComicCoverPreviewImage(
                        comic = primaryCover,
                        contentDescription = "Pasta ${franchise.franchiseName}"
                    )

                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(66.dp)
                            .align(Alignment.BottomCenter)
                            .background(
                                Brush.verticalGradient(
                                    colors = listOf(Color.Transparent, Color(0xD90D1017))
                                )
                            )
                    )
                }

                val statusLabel = when {
                    isMultiSeries -> "${franchise.subfolders.size} títulos organizados"
                    franchise.offlineCount == franchise.totalCount -> "Offline"
                    franchise.offlineCount > 0 -> "${franchise.offlineCount} offline • ${franchise.cloudCount} nuvem"
                    else -> "Nuvem (0 MB)"
                }
                Surface(
                    shape = RoundedCornerShape(6.dp),
                    color = if (isMultiSeries) {
                        MaterialTheme.colorScheme.surfaceContainerHighest.copy(alpha = 0.92f)
                    } else {
                        Color(0xBF12151E)
                    },
                    modifier = Modifier
                        .align(Alignment.BottomStart)
                        .padding(8.dp)
                ) {
                    Text(
                        text = statusLabel,
                        style = MaterialTheme.typography.labelSmall,
                        color = if (isMultiSeries) MaterialTheme.colorScheme.onSurfaceVariant else Color.White,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp)
                    )
                }

                if (isSelectionMode) {
                    IconButton(
                        onClick = { onToggleSelect?.invoke() },
                        modifier = Modifier
                            .align(Alignment.TopEnd)
                            .testTag("franchise_select_${franchise.franchiseName}")
                    ) {
                        Box(
                            modifier = Modifier
                                .size(32.dp)
                                .clip(CircleShape)
                                .background(
                                    if (isSelected) MaterialTheme.colorScheme.primary else Color(0x990B0D14)
                                ),
                            contentAlignment = Alignment.Center
                        ) {
                            Icon(
                                imageVector = if (isSelected) Icons.Default.CheckCircle else Icons.Default.RadioButtonUnchecked,
                                contentDescription = if (isSelected) "Pasta selecionada" else "Selecionar pasta",
                                tint = if (isSelected) MaterialTheme.colorScheme.onPrimary else Color.White,
                                modifier = Modifier.size(20.dp)
                            )
                        }
                    }
                } else if (franchise.cloudCount > 0 && onDownloadFolderOffline != null) {
                    Box(modifier = Modifier.align(Alignment.TopEnd)) {
                        IconButton(
                            onClick = { menuExpanded = true },
                            modifier = Modifier.testTag("franchise_download_menu_${franchise.franchiseName}")
                        ) {
                            Box(
                                modifier = Modifier
                                    .size(32.dp)
                                    .clip(CircleShape)
                                    .background(Color(0x990B0D14)),
                                contentAlignment = Alignment.Center
                            ) {
                                Icon(
                                    imageVector = Icons.Outlined.CloudDownload,
                                    contentDescription = "Baixar pasta ${franchise.franchiseName}",
                                    tint = Color.White,
                                    modifier = Modifier.size(18.dp)
                                )
                            }
                        }
                        DropdownMenu(
                            expanded = menuExpanded,
                            onDismissRequest = { menuExpanded = false }
                        ) {
                            DropdownMenuItem(
                                text = { Text("Baixar pasta toda (${franchise.cloudCount})") },
                                leadingIcon = {
                                    Icon(Icons.Outlined.CloudDownload, contentDescription = null)
                                },
                                onClick = {
                                    menuExpanded = false
                                    onDownloadFolderOffline()
                                }
                            )
                        }
                    }
                }
            }

            Column(
                modifier = Modifier.padding(horizontal = 10.dp, vertical = 10.dp),
                verticalArrangement = Arrangement.spacedBy(4.dp)
            ) {
                Text(
                    text = franchise.franchiseName,
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.Bold,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                    color = MaterialTheme.colorScheme.onSurface
                )

                val subtitle = when {
                    isMultiSeries -> franchise.subfolders.take(2).joinToString(" • ") { it.folderName }
                    franchise.subfolders.firstOrNull()?.issueRangeLabel?.isNotBlank() == true ->
                        franchise.subfolders.first().issueRangeLabel
                    franchise.completedCount > 0 -> "${franchise.completedCount}/${franchise.totalCount} lidas"
                    else -> "Toque para abrir"
                }
                Text(
                    text = subtitle,
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )

                if (franchise.averageProgress > 0f) {
                    LinearProgressIndicator(
                        progress = { franchise.averageProgress },
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(4.dp)
                            .clip(RoundedCornerShape(3.dp)),
                        color = MaterialTheme.colorScheme.primary
                    )
                }
            }
        }
    }
}

@Composable
internal fun ParentFolderTypographicCover(
    folderName: String,
    modifier: Modifier = Modifier
) {
    val bgBrush = Brush.verticalGradient(
        colors = listOf(
            MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.36f),
            MaterialTheme.colorScheme.surfaceContainerHighest,
            MaterialTheme.colorScheme.surfaceContainerHigh
        )
    )
    Box(
        modifier = modifier
            .background(bgBrush)
            .padding(horizontal = 14.dp, vertical = 28.dp),
        contentAlignment = Alignment.Center
    ) {
        Icon(
            imageVector = Icons.Default.FolderCopy,
            contentDescription = null,
            tint = MaterialTheme.colorScheme.primary.copy(alpha = 0.08f),
            modifier = Modifier
                .size(96.dp)
                .align(Alignment.Center)
        )
        Text(
            text = folderName,
            style = if (folderName.length <= 10) {
                MaterialTheme.typography.headlineMedium
            } else if (folderName.length <= 22) {
                MaterialTheme.typography.headlineSmall
            } else {
                MaterialTheme.typography.titleLarge
            },
            fontWeight = FontWeight.ExtraBold,
            color = MaterialTheme.colorScheme.onSurface,
            textAlign = TextAlign.Center,
            maxLines = 4,
            overflow = TextOverflow.Ellipsis
        )
    }
}

@Composable
private fun ComicCoverPreviewImage(
    comic: ComicEntity,
    contentDescription: String?,
    compact: Boolean = false
) {
    ComicArtworkCover(
        comic = comic,
        contentDescription = contentDescription,
        compact = compact,
        modifier = Modifier.fillMaxSize()
    )
}

/**
 * Interactive Series Subfolder Card (inside a Franchise folder or standalone) that groups all
 * issues sharing the same clean title (without number or `#number`) ordered from first to last.
 */
@Composable
fun ComicFolderCard(
    folder: ComicFolderGroup,
    onOpenFolder: () -> Unit,
    onDownloadFolderOffline: (() -> Unit)? = null,
    isSelectionMode: Boolean = false,
    isSelected: Boolean = false,
    onToggleSelect: (() -> Unit)? = null,
    modifier: Modifier = Modifier
) {
    var menuExpanded by remember { mutableStateOf(false) }
    Surface(
        shape = MaterialTheme.shapes.large,
        color = if (isSelectionMode && isSelected) {
            MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.25f)
        } else {
            MaterialTheme.colorScheme.surfaceContainer
        },
        tonalElevation = 2.dp,
        modifier = modifier
            .fillMaxWidth()
            .border(
                width = if (isSelectionMode && isSelected) 2.5.dp else 1.dp,
                color = if (isSelectionMode && isSelected) {
                    MaterialTheme.colorScheme.primary
                } else {
                    MaterialTheme.colorScheme.outlineVariant
                },
                shape = MaterialTheme.shapes.large
            )
            .clip(MaterialTheme.shapes.large)
            .clickable {
                if (isSelectionMode) {
                    onToggleSelect?.invoke()
                } else {
                    onOpenFolder()
                }
            }
            .testTag("library_folder_card_${folder.folderName}")
    ) {
        Column {
            // Folder tab accent strip on top
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .background(MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.45f))
                    .padding(horizontal = 10.dp, vertical = 5.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(5.dp)
                ) {
                    Icon(
                        imageVector = Icons.Default.Folder,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.primary,
                        modifier = Modifier.size(16.dp)
                    )
                    Text(
                        text = if (folder.totalCount == 1) "1 HQ" else "${folder.totalCount} HQs",
                        style = MaterialTheme.typography.labelSmall,
                        fontWeight = FontWeight.Bold,
                        color = MaterialTheme.colorScheme.onPrimaryContainer
                    )
                }
                if (folder.cloudCount > 0) {
                    Icon(
                        imageVector = Icons.Default.CloudDone,
                        contentDescription = "Sincronizado na nuvem",
                        tint = MaterialTheme.colorScheme.secondary,
                        modifier = Modifier.size(15.dp)
                    )
                }
            }

            // Cover preview area
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .aspectRatio(0.76f)
                    .background(MaterialTheme.colorScheme.surfaceContainerHigh)
            ) {
                ComicCoverPreviewImage(
                    comic = folder.coverComic,
                    contentDescription = "Subpasta ${folder.folderName}"
                )

                // Bottom gradient scrim for readability
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(64.dp)
                        .align(Alignment.BottomCenter)
                        .background(
                            Brush.verticalGradient(
                                colors = listOf(Color.Transparent, Color(0xCC0D1017))
                            )
                        )
                )

                val statusLabel = when {
                    folder.issueRangeLabel.isNotBlank() -> folder.issueRangeLabel
                    folder.offlineCount == folder.totalCount -> "Offline"
                    folder.offlineCount > 0 -> "${folder.offlineCount} offline • ${folder.cloudCount} nuvem"
                    else -> "Nuvem (0 MB)"
                }
                Surface(
                    shape = RoundedCornerShape(6.dp),
                    color = Color(0xB312151E),
                    modifier = Modifier
                        .align(Alignment.BottomStart)
                        .padding(8.dp)
                ) {
                    Text(
                        text = statusLabel,
                        style = MaterialTheme.typography.labelSmall,
                        color = Color.White,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp)
                    )
                }

                if (isSelectionMode) {
                    IconButton(
                        onClick = { onToggleSelect?.invoke() },
                        modifier = Modifier
                            .align(Alignment.TopEnd)
                            .testTag("folder_select_${folder.folderName}")
                    ) {
                        Box(
                            modifier = Modifier
                                .size(32.dp)
                                .clip(CircleShape)
                                .background(
                                    if (isSelected) MaterialTheme.colorScheme.primary else Color(0x990B0D14)
                                ),
                            contentAlignment = Alignment.Center
                        ) {
                            Icon(
                                imageVector = if (isSelected) Icons.Default.CheckCircle else Icons.Default.RadioButtonUnchecked,
                                contentDescription = if (isSelected) "Subpasta selecionada" else "Selecionar subpasta",
                                tint = if (isSelected) MaterialTheme.colorScheme.onPrimary else Color.White,
                                modifier = Modifier.size(20.dp)
                            )
                        }
                    }
                } else if (folder.cloudCount > 0 && onDownloadFolderOffline != null) {
                    Box(modifier = Modifier.align(Alignment.TopEnd)) {
                        IconButton(
                            onClick = { menuExpanded = true },
                            modifier = Modifier.testTag("folder_download_menu_${folder.folderName}")
                        ) {
                            Box(
                                modifier = Modifier
                                    .size(32.dp)
                                    .clip(CircleShape)
                                    .background(Color(0x990B0D14)),
                                contentAlignment = Alignment.Center
                            ) {
                                Icon(
                                    imageVector = Icons.Outlined.CloudDownload,
                                    contentDescription = "Baixar pasta ${folder.folderName}",
                                    tint = Color.White,
                                    modifier = Modifier.size(18.dp)
                                )
                            }
                        }
                        DropdownMenu(
                            expanded = menuExpanded,
                            onDismissRequest = { menuExpanded = false }
                        ) {
                            DropdownMenuItem(
                                text = { Text("Baixar pasta toda (${folder.cloudCount})") },
                                leadingIcon = {
                                    Icon(Icons.Outlined.CloudDownload, contentDescription = null)
                                },
                                onClick = {
                                    menuExpanded = false
                                    onDownloadFolderOffline()
                                }
                            )
                        }
                    }
                }
            }

            // Folder Title & Progress Footer
            Column(
                modifier = Modifier.padding(horizontal = 10.dp, vertical = 10.dp),
                verticalArrangement = Arrangement.spacedBy(5.dp)
            ) {
                Text(
                    text = folder.folderName,
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.Bold,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                    color = MaterialTheme.colorScheme.onSurface
                )

                val issueSummary = buildString {
                    if (folder.completedCount > 0) {
                        append("${folder.completedCount}/${folder.totalCount} lidas")
                    } else {
                        append("Do 1º ao último")
                    }
                }
                Text(
                    text = issueSummary,
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )

                if (folder.averageProgress > 0f) {
                    LinearProgressIndicator(
                        progress = { folder.averageProgress },
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(4.dp)
                            .clip(RoundedCornerShape(3.dp)),
                        color = MaterialTheme.colorScheme.primary
                    )
                }
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun AccountSyncBottomSheet(
    displayName: String?,
    email: String?,
    photoUrl: String?,
    cloudSyncStatus: String?,
    onSyncNow: () -> Unit,
    onSignOut: () -> Unit,
    onDismiss: () -> Unit
) {
    ModalBottomSheet(onDismissRequest = onDismiss) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 20.dp)
                .padding(bottom = 28.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp)
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                if (!photoUrl.isNullOrBlank()) {
                    AsyncImage(
                        model = photoUrl,
                        contentDescription = "Foto da conta Google",
                        contentScale = ContentScale.Crop,
                        modifier = Modifier
                            .size(52.dp)
                            .clip(CircleShape)
                    )
                } else {
                    Icon(
                        imageVector = Icons.Default.AccountCircle,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.primary,
                        modifier = Modifier.size(52.dp)
                    )
                }
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = displayName?.takeIf { it.isNotBlank() } ?: "Conta Google Conectada",
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.Bold
                    )
                    if (!email.isNullOrBlank()) {
                        Text(
                            text = email,
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }
            }

            Surface(
                shape = MaterialTheme.shapes.medium,
                color = MaterialTheme.colorScheme.secondaryContainer.copy(alpha = 0.55f),
                modifier = Modifier.fillMaxWidth()
            ) {
                Row(
                    modifier = Modifier.padding(14.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    Icon(
                        imageVector = Icons.Default.CloudSync,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.secondary
                    )
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = cloudSyncStatus ?: "Sincronização Firebase ativa",
                            style = MaterialTheme.typography.titleSmall,
                            fontWeight = FontWeight.Bold
                        )
                        Text(
                            text = "Links, capas, pastas e páginas lidas são salvos automaticamente na sua conta para abrir em qualquer dispositivo.",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }
            }

            Button(
                onClick = {
                    onSyncNow()
                    onDismiss()
                },
                modifier = Modifier
                    .fillMaxWidth()
                    .height(48.dp)
                    .testTag("account_sync_now_button")
            ) {
                Icon(Icons.Default.Sync, contentDescription = null)
                Spacer(modifier = Modifier.width(8.dp))
                Text("Sincronizar Coleção Agora")
            }

            OutlinedButton(
                onClick = {
                    onDismiss()
                    onSignOut()
                },
                modifier = Modifier
                    .fillMaxWidth()
                    .height(48.dp)
                    .testTag("account_sign_out_button")
            ) {
                Icon(Icons.AutoMirrored.Filled.Logout, contentDescription = null)
                Spacer(modifier = Modifier.width(8.dp))
                Text("Trocar Conta Google / Sair")
            }
        }
    }
}
