package com.example.ui.components

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material.icons.filled.AutoAwesome
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.CloudDone
import androidx.compose.material.icons.filled.CloudDownload
import androidx.compose.material.icons.filled.DeleteOutline
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.Favorite
import androidx.compose.material.icons.filled.FavoriteBorder
import androidx.compose.material.icons.filled.Folder
import androidx.compose.material.icons.filled.FolderCopy
import androidx.compose.material.icons.filled.ImageSearch
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.RadioButtonUnchecked
import androidx.compose.material.icons.filled.VisibilityOff
import androidx.compose.material.icons.outlined.CloudDownload
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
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
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.example.data.archive.ComicMetadataParser
import com.example.data.local.ComicEntity
import com.example.ui.viewmodel.ComicFolderGroup
import com.example.ui.viewmodel.ComicFolderNode
import com.example.ui.viewmodel.ComicFranchiseFolder

/**
 * Compact list row for arbitrary-depth nested folders (e.g., Marvel -> Individual -> Homem-Aranha).
 */
@Composable
fun FolderTreeListRow(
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
        shape = MaterialTheme.shapes.medium,
        color = if (isSelectionMode && isSelected) {
            MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.25f)
        } else {
            MaterialTheme.colorScheme.surfaceContainer
        },
        modifier = modifier
            .fillMaxWidth()
            .border(
                width = if (isSelectionMode && isSelected) 2.dp else 1.dp,
                color = when {
                    isSelectionMode && isSelected -> MaterialTheme.colorScheme.primary
                    hasSubfolders -> MaterialTheme.colorScheme.primary.copy(alpha = 0.42f)
                    else -> MaterialTheme.colorScheme.outlineVariant
                },
                shape = MaterialTheme.shapes.medium
            )
            .clip(MaterialTheme.shapes.medium)
            .clickable {
                if (isSelectionMode) {
                    onToggleSelect?.invoke()
                } else {
                    onOpenFolder()
                }
            }
            .testTag("library_tree_folder_list_row_${node.fullPathKey}")
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 12.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Box(
                modifier = Modifier
                    .size(42.dp)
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
                    modifier = Modifier.size(22.dp)
                )
            }

            Column(
                modifier = Modifier.weight(1f),
                verticalArrangement = Arrangement.spacedBy(3.dp)
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    Text(
                        text = node.name,
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.Bold,
                        color = MaterialTheme.colorScheme.onSurface,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f, fill = false)
                    )
                    if (node.cloudCount > 0) {
                        Icon(
                            imageVector = Icons.Default.CloudDone,
                            contentDescription = "Na nuvem",
                            tint = MaterialTheme.colorScheme.secondary,
                            modifier = Modifier.size(14.dp)
                        )
                    }
                }

                val subtitle = when {
                    hasSubfolders -> "${node.subfolders.size} subpasta(s) • ${node.totalCount} HQs"
                    node.issueRangeLabel.isNotBlank() -> "${node.totalCount} HQ(s) • ${node.issueRangeLabel}"
                    else -> "${node.totalCount} HQ(s)"
                }
                Text(
                    text = subtitle,
                    style = MaterialTheme.typography.labelMedium,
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

            Surface(
                shape = RoundedCornerShape(8.dp),
                color = MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.6f)
            ) {
                Text(
                    text = "${node.totalCount}",
                    style = MaterialTheme.typography.labelMedium,
                    fontWeight = FontWeight.Bold,
                    color = MaterialTheme.colorScheme.onPrimaryContainer,
                    modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp)
                )
            }

            if (isSelectionMode) {
                IconButton(onClick = { onToggleSelect?.invoke() }) {
                    Icon(
                        imageVector = if (isSelected) Icons.Default.CheckCircle else Icons.Default.RadioButtonUnchecked,
                        contentDescription = if (isSelected) "Selecionada" else "Selecionar pasta",
                        tint = if (isSelected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            } else {
                val canDownload = node.cloudCount > 0 && onDownloadFolderOffline != null
                if (canDownload || onHideFolder != null) {
                    Box {
                        IconButton(
                            onClick = { menuExpanded = true },
                            modifier = Modifier.testTag("tree_folder_row_download_menu_${node.fullPathKey}")
                        ) {
                            Icon(
                                imageVector = Icons.Default.MoreVert,
                                contentDescription = "Opções da pasta ${node.name}",
                                tint = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                        DropdownMenu(
                            expanded = menuExpanded,
                            onDismissRequest = { menuExpanded = false }
                        ) {
                            if (canDownload) {
                                DropdownMenuItem(
                                    text = { Text("Baixar pasta toda (${node.cloudCount})") },
                                    leadingIcon = { Icon(Icons.Outlined.CloudDownload, contentDescription = null) },
                                    onClick = {
                                        menuExpanded = false
                                        onDownloadFolderOffline?.invoke()
                                    }
                                )
                            }
                            if (onHideFolder != null) {
                                DropdownMenuItem(
                                    text = { Text("Ocultar pasta (${node.totalCount})") },
                                    leadingIcon = { Icon(Icons.Default.VisibilityOff, contentDescription = null) },
                                    onClick = {
                                        menuExpanded = false
                                        onHideFolder()
                                    },
                                    modifier = Modifier.testTag("tree_folder_row_hide_${node.fullPathKey}")
                                )
                            }
                        }
                    }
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

/**
 * Ultra-fast compact list row for top-level Franchise / Universe folders (e.g. Batman, Vingadores).
 * Avoids heavy multi-image decoding so browsing hundreds of folders is instantaneous.
 */
@Composable
fun FranchiseFolderListRow(
    franchise: ComicFranchiseFolder,
    onOpenFranchise: () -> Unit,
    onDownloadFolderOffline: (() -> Unit)? = null,
    isSelectionMode: Boolean = false,
    isSelected: Boolean = false,
    onToggleSelect: (() -> Unit)? = null,
    modifier: Modifier = Modifier
) {
    val isMultiSeries = franchise.hasMultipleSubfolders
    var menuExpanded by remember { mutableStateOf(false) }
    Surface(
        shape = MaterialTheme.shapes.medium,
        color = if (isSelectionMode && isSelected) {
            MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.25f)
        } else {
            MaterialTheme.colorScheme.surfaceContainer
        },
        modifier = modifier
            .fillMaxWidth()
            .border(
                width = if (isSelectionMode && isSelected) 2.dp else 1.dp,
                color = when {
                    isSelectionMode && isSelected -> MaterialTheme.colorScheme.primary
                    isMultiSeries -> MaterialTheme.colorScheme.primary.copy(alpha = 0.42f)
                    else -> MaterialTheme.colorScheme.outlineVariant
                },
                shape = MaterialTheme.shapes.medium
            )
            .clip(MaterialTheme.shapes.medium)
            .clickable {
                if (isSelectionMode) {
                    onToggleSelect?.invoke()
                } else {
                    onOpenFranchise()
                }
            }
            .testTag("library_franchise_list_row_${franchise.franchiseName}")
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 12.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Box(
                modifier = Modifier
                    .size(42.dp)
                    .clip(RoundedCornerShape(10.dp))
                    .background(
                        if (isMultiSeries) {
                            MaterialTheme.colorScheme.primaryContainer
                        } else {
                            MaterialTheme.colorScheme.surfaceContainerHigh
                        }
                    ),
                contentAlignment = Alignment.Center
            ) {
                Icon(
                    imageVector = if (isMultiSeries) Icons.Default.FolderCopy else Icons.Default.Folder,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.primary,
                    modifier = Modifier.size(22.dp)
                )
            }

            Column(
                modifier = Modifier.weight(1f),
                verticalArrangement = Arrangement.spacedBy(3.dp)
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    Text(
                        text = franchise.franchiseName,
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.Bold,
                        color = MaterialTheme.colorScheme.onSurface,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f, fill = false)
                    )
                    if (franchise.cloudCount > 0) {
                        Icon(
                            imageVector = Icons.Default.CloudDone,
                            contentDescription = "Na nuvem",
                            tint = MaterialTheme.colorScheme.secondary,
                            modifier = Modifier.size(14.dp)
                        )
                    }
                }

                val subtitle = when {
                    isMultiSeries -> "${franchise.subfolders.size} subpastas • ${franchise.totalCount} HQs"
                    franchise.subfolders.firstOrNull()?.issueRangeLabel?.isNotBlank() == true ->
                        "${franchise.totalCount} HQ(s) • ${franchise.subfolders.first().issueRangeLabel}"
                    else -> "${franchise.totalCount} HQ(s)"
                }
                Text(
                    text = subtitle,
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )

                if (franchise.averageProgress > 0f) {
                    LinearProgressIndicator(
                        progress = { franchise.averageProgress },
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(3.dp)
                            .clip(RoundedCornerShape(2.dp)),
                        color = MaterialTheme.colorScheme.primary
                    )
                }
            }

            Surface(
                shape = RoundedCornerShape(8.dp),
                color = MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.6f)
            ) {
                Text(
                    text = "${franchise.totalCount}",
                    style = MaterialTheme.typography.labelMedium,
                    fontWeight = FontWeight.Bold,
                    color = MaterialTheme.colorScheme.onPrimaryContainer,
                    modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp)
                )
            }

            if (isSelectionMode) {
                IconButton(onClick = { onToggleSelect?.invoke() }) {
                    Icon(
                        imageVector = if (isSelected) Icons.Default.CheckCircle else Icons.Default.RadioButtonUnchecked,
                        contentDescription = if (isSelected) "Selecionada" else "Selecionar pasta",
                        tint = if (isSelected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            } else {
                if (franchise.cloudCount > 0 && onDownloadFolderOffline != null) {
                    Box {
                        IconButton(
                            onClick = { menuExpanded = true },
                            modifier = Modifier.testTag("franchise_row_download_menu_${franchise.franchiseName}")
                        ) {
                            Icon(
                                imageVector = Icons.Outlined.CloudDownload,
                                contentDescription = "Baixar pasta ${franchise.franchiseName}",
                                tint = MaterialTheme.colorScheme.primary
                            )
                        }
                        DropdownMenu(
                            expanded = menuExpanded,
                            onDismissRequest = { menuExpanded = false }
                        ) {
                            DropdownMenuItem(
                                text = { Text("Baixar pasta toda (${franchise.cloudCount})") },
                                leadingIcon = { Icon(Icons.Outlined.CloudDownload, contentDescription = null) },
                                onClick = {
                                    menuExpanded = false
                                    onDownloadFolderOffline()
                                }
                            )
                        }
                    }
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

/**
 * Ultra-fast compact list row for Series Subfolders inside a Franchise folder.
 */
@Composable
fun ComicFolderListRow(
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
        shape = MaterialTheme.shapes.medium,
        color = if (isSelectionMode && isSelected) {
            MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.25f)
        } else {
            MaterialTheme.colorScheme.surfaceContainer
        },
        modifier = modifier
            .fillMaxWidth()
            .border(
                width = if (isSelectionMode && isSelected) 2.dp else 1.dp,
                color = if (isSelectionMode && isSelected) {
                    MaterialTheme.colorScheme.primary
                } else {
                    MaterialTheme.colorScheme.outlineVariant
                },
                shape = MaterialTheme.shapes.medium
            )
            .clip(MaterialTheme.shapes.medium)
            .clickable {
                if (isSelectionMode) {
                    onToggleSelect?.invoke()
                } else {
                    onOpenFolder()
                }
            }
            .testTag("library_folder_list_row_${folder.folderName}")
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 12.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Box(
                modifier = Modifier
                    .size(40.dp)
                    .clip(RoundedCornerShape(10.dp))
                    .background(MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.6f)),
                contentAlignment = Alignment.Center
            ) {
                Icon(
                    imageVector = Icons.Default.Folder,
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
                    text = folder.folderName,
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.Bold,
                    color = MaterialTheme.colorScheme.onSurface,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                val infoLine = buildString {
                    append(folder.issueRangeLabel.ifBlank { "${folder.totalCount} HQ(s)" })
                    if (folder.offlineCount > 0 && folder.cloudCount > 0) {
                        append(" • ${folder.offlineCount} offline, ${folder.cloudCount} nuvem")
                    } else if (folder.cloudCount > 0) {
                        append(" • Nuvem (0 MB)")
                    } else {
                        append(" • Offline")
                    }
                }
                Text(
                    text = infoLine,
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                if (folder.averageProgress > 0f) {
                    Spacer(modifier = Modifier.height(2.dp))
                    LinearProgressIndicator(
                        progress = { folder.averageProgress },
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(3.dp)
                            .clip(RoundedCornerShape(2.dp)),
                        color = MaterialTheme.colorScheme.primary
                    )
                }
            }

            Surface(
                shape = RoundedCornerShape(8.dp),
                color = MaterialTheme.colorScheme.secondaryContainer.copy(alpha = 0.7f)
            ) {
                Text(
                    text = "${folder.totalCount}",
                    style = MaterialTheme.typography.labelMedium,
                    fontWeight = FontWeight.Bold,
                    color = MaterialTheme.colorScheme.onSecondaryContainer,
                    modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp)
                )
            }

            if (isSelectionMode) {
                IconButton(onClick = { onToggleSelect?.invoke() }) {
                    Icon(
                        imageVector = if (isSelected) Icons.Default.CheckCircle else Icons.Default.RadioButtonUnchecked,
                        contentDescription = if (isSelected) "Selecionada" else "Selecionar subpasta",
                        tint = if (isSelected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            } else {
                if (folder.cloudCount > 0 && onDownloadFolderOffline != null) {
                    Box {
                        IconButton(
                            onClick = { menuExpanded = true },
                            modifier = Modifier.testTag("folder_row_download_menu_${folder.folderName}")
                        ) {
                            Icon(
                                imageVector = Icons.Outlined.CloudDownload,
                                contentDescription = "Baixar subpasta ${folder.folderName}",
                                tint = MaterialTheme.colorScheme.primary
                            )
                        }
                        DropdownMenu(
                            expanded = menuExpanded,
                            onDismissRequest = { menuExpanded = false }
                        ) {
                            DropdownMenuItem(
                                text = { Text("Baixar pasta toda (${folder.cloudCount})") },
                                leadingIcon = { Icon(Icons.Outlined.CloudDownload, contentDescription = null) },
                                onClick = {
                                    menuExpanded = false
                                    onDownloadFolderOffline()
                                }
                            )
                        }
                    }
                }

                Icon(
                    imageVector = Icons.AutoMirrored.Filled.KeyboardArrowRight,
                    contentDescription = "Abrir subpasta",
                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.size(20.dp)
                )
            }
        }
    }
}

/**
 * Ultra-fast compact list row for an individual comic issue.
 * Uses a lightweight format/issue badge instead of heavy cover decoding so scrolling through
 * hundreds of HQs is instant and smooth; switch to "Quadrados" anytime to browse full covers.
 */
@Composable
fun ComicListRow(
    comic: ComicEntity,
    onOpenReader: () -> Unit,
    onToggleFavorite: () -> Unit,
    onSearchCover: () -> Unit,
    onSearchNextVolumes: () -> Unit,
    onEditDetails: () -> Unit,
    onDelete: () -> Unit,
    isSelectionMode: Boolean = false,
    isSelected: Boolean = false,
    onToggleSelect: (() -> Unit)? = null,
    modifier: Modifier = Modifier
) {
    var menuExpanded by remember { mutableStateOf(false) }
    val fmtUpper = comic.format.uppercase()
    val isSecondaryFmt = fmtUpper == "CBR" || fmtUpper == "MOBI" || fmtUpper == "EPUB"
    val isTertiaryFmt = fmtUpper == "PDF" || fmtUpper == "ZIP" || fmtUpper == "RAR"

    Surface(
        shape = MaterialTheme.shapes.medium,
        color = if (isSelectionMode && isSelected) {
            MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.25f)
        } else {
            MaterialTheme.colorScheme.surfaceContainer
        },
        modifier = modifier
            .fillMaxWidth()
            .border(
                width = if (isSelectionMode && isSelected) 2.dp else 1.dp,
                color = if (isSelectionMode && isSelected) {
                    MaterialTheme.colorScheme.primary
                } else {
                    MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.7f)
                },
                shape = MaterialTheme.shapes.medium
            )
            .clip(MaterialTheme.shapes.medium)
            .clickable {
                if (isSelectionMode) {
                    onToggleSelect?.invoke()
                } else {
                    onOpenReader()
                }
            }
            .testTag("comic_list_row_${comic.id}")
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(start = 12.dp, end = 2.dp, top = 8.dp, bottom = 8.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            // Compact format + issue pill (instant draw, zero bitmap allocation!)
            Surface(
                shape = RoundedCornerShape(8.dp),
                color = when {
                    isTertiaryFmt -> MaterialTheme.colorScheme.tertiaryContainer
                    isSecondaryFmt -> MaterialTheme.colorScheme.secondaryContainer
                    else -> MaterialTheme.colorScheme.primaryContainer
                },
                modifier = Modifier.width(48.dp)
            ) {
                Column(
                    modifier = Modifier.padding(vertical = 6.dp, horizontal = 4.dp),
                    horizontalAlignment = Alignment.CenterHorizontally
                ) {
                    Text(
                        text = comic.volumeNumber?.let { "#$it" } ?: fmtUpper,
                        style = MaterialTheme.typography.labelMedium,
                        fontWeight = FontWeight.ExtraBold,
                        color = when {
                            isTertiaryFmt -> MaterialTheme.colorScheme.onTertiaryContainer
                            isSecondaryFmt -> MaterialTheme.colorScheme.onSecondaryContainer
                            else -> MaterialTheme.colorScheme.onPrimaryContainer
                        },
                        maxLines = 1
                    )
                    if (comic.volumeNumber != null) {
                        Text(
                            text = fmtUpper,
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 1
                        )
                    }
                }
            }

            Spacer(modifier = Modifier.width(10.dp))

            Column(
                modifier = Modifier.weight(1f),
                verticalArrangement = Arrangement.spacedBy(2.dp)
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(5.dp)
                ) {
                    Text(
                        text = comic.title,
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.SemiBold,
                        color = MaterialTheme.colorScheme.onSurface,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f, fill = false)
                    )
                    if (comic.isCompleted) {
                        Icon(
                            imageVector = Icons.Default.CheckCircle,
                            contentDescription = "Lido",
                            tint = MaterialTheme.colorScheme.secondary,
                            modifier = Modifier.size(15.dp)
                        )
                    }
                }

                val metaText = remember(comic.id, comic.isCloudOnly, comic.currentPage, comic.totalPages, comic.fileSizeBytes, comic.isCompleted) {
                    buildString {
                        when {
                            comic.isCompleted -> append("Lido")
                            comic.totalPages > 0 -> append("Pág. ${comic.currentPage + 1}/${comic.totalPages}")
                            comic.isCloudOnly -> append("Na nuvem (0 MB)")
                            else -> append("Não iniciado")
                        }
                        if (!comic.isCloudOnly && comic.fileSizeBytes > 0L) {
                            append(" • ")
                            append(ComicMetadataParser.formatFileSize(comic.fileSizeBytes))
                        } else if (comic.isCloudOnly && comic.totalPages > 0) {
                            append(" • Nuvem")
                        }
                    }
                }
                Text(
                    text = metaText,
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )

                if (comic.totalPages > 1 && (comic.currentPage > 0 || comic.isCompleted)) {
                    Spacer(modifier = Modifier.height(2.dp))
                    LinearProgressIndicator(
                        progress = { comic.progressFraction },
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(3.dp)
                            .clip(RoundedCornerShape(2.dp)),
                        color = if (comic.isCompleted) MaterialTheme.colorScheme.secondary else MaterialTheme.colorScheme.primary
                    )
                }
            }

            if (isSelectionMode) {
                IconButton(
                    onClick = { onToggleSelect?.invoke() },
                    modifier = Modifier.testTag("comic_list_select_${comic.id}")
                ) {
                    Icon(
                        imageVector = if (isSelected) Icons.Default.CheckCircle else Icons.Default.RadioButtonUnchecked,
                        contentDescription = if (isSelected) "Selecionado" else "Selecionar HQ",
                        tint = if (isSelected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            } else {
                IconButton(
                    onClick = onToggleFavorite,
                    modifier = Modifier.testTag("comic_list_fav_${comic.id}")
                ) {
                    Icon(
                        imageVector = if (comic.isFavorite) Icons.Default.Favorite else Icons.Default.FavoriteBorder,
                        contentDescription = if (comic.isFavorite) "Remover dos favoritos" else "Favoritar",
                        tint = if (comic.isFavorite) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.size(20.dp)
                    )
                }

                Box {
                    IconButton(
                        onClick = { menuExpanded = true },
                        modifier = Modifier.testTag("comic_list_menu_${comic.id}")
                    ) {
                        Icon(
                            imageVector = Icons.Default.MoreVert,
                            contentDescription = "Mais opções para ${comic.title}",
                            tint = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.size(20.dp)
                        )
                    }

                    DropdownMenu(
                        expanded = menuExpanded,
                        onDismissRequest = { menuExpanded = false }
                    ) {
                        DropdownMenuItem(
                            text = { Text("Buscar Capa Online") },
                            leadingIcon = { Icon(Icons.Default.ImageSearch, contentDescription = null) },
                            onClick = {
                                menuExpanded = false
                                onSearchCover()
                            }
                        )
                        DropdownMenuItem(
                            text = { Text("Próximos Volumes") },
                            leadingIcon = { Icon(Icons.Default.AutoAwesome, contentDescription = null) },
                            onClick = {
                                menuExpanded = false
                                onSearchNextVolumes()
                            }
                        )
                        DropdownMenuItem(
                            text = { Text("Editar Detalhes") },
                            leadingIcon = { Icon(Icons.Default.Edit, contentDescription = null) },
                            onClick = {
                                menuExpanded = false
                                onEditDetails()
                            }
                        )
                        DropdownMenuItem(
                            text = { Text("Excluir Offline", color = MaterialTheme.colorScheme.error) },
                            leadingIcon = {
                                Icon(
                                    Icons.Default.DeleteOutline,
                                    contentDescription = null,
                                    tint = MaterialTheme.colorScheme.error
                                )
                            },
                            onClick = {
                                menuExpanded = false
                                onDelete()
                            }
                        )
                    }
                }
            }
        }
    }
}
