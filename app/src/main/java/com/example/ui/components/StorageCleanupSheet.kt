package com.example.ui.components

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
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
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.CleaningServices
import androidx.compose.material.icons.filled.DeleteSweep
import androidx.compose.material.icons.filled.Favorite
import androidx.compose.material.icons.filled.MenuBook
import androidx.compose.material.icons.filled.Storage
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Checkbox
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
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
import androidx.compose.ui.draw.clip
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import coil.compose.AsyncImage
import com.example.data.archive.ComicMetadataParser
import com.example.data.local.ComicEntity
import java.io.File

private enum class StorageListFilter(val labelPt: String) {
    COMPLETED("Já Lidas"),
    LARGEST("Maiores Arquivos")
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun StorageCleanupBottomSheet(
    allComics: List<ComicEntity>,
    cbrCacheBytes: Long,
    onDeleteComics: (List<ComicEntity>) -> Unit,
    onClearCbrCache: () -> Unit,
    onDismiss: () -> Unit
) {
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    var listFilter by remember { mutableStateOf(StorageListFilter.COMPLETED) }
    var protectFavorites by remember { mutableStateOf(true) }
    var selectedIds by remember { mutableStateOf(emptySet<Long>()) }
    var confirmBatchDelete by remember { mutableStateOf<List<ComicEntity>?>(null) }

    val offlineComics = remember(allComics) { allComics.filter { !it.isCloudOnly } }
    val totalComicsBytes = remember(offlineComics) { offlineComics.sumOf { it.fileSizeBytes } }
    val completedComics = remember(offlineComics, protectFavorites) {
        offlineComics.filter { it.isCompleted && (!protectFavorites || !it.isFavorite) }
    }
    val completedBytes = remember(completedComics) { completedComics.sumOf { it.fileSizeBytes } }

    val displayedComics = remember(offlineComics, listFilter) {
        when (listFilter) {
            StorageListFilter.COMPLETED -> offlineComics.filter { it.isCompleted }.sortedByDescending { it.fileSizeBytes }
            StorageListFilter.LARGEST -> offlineComics.sortedByDescending { it.fileSizeBytes }
        }
    }

    val selectedComics = remember(offlineComics, selectedIds) {
        offlineComics.filter { it.id in selectedIds }
    }
    val selectedBytes = remember(selectedComics) { selectedComics.sumOf { it.fileSizeBytes } }

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState,
        containerColor = MaterialTheme.colorScheme.surface
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .height(600.dp)
                .navigationBarsPadding()
                .padding(horizontal = 16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Icon(
                    imageVector = Icons.Default.Storage,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.primary
                )
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = "Liberar Memória do Celular",
                        style = MaterialTheme.typography.headlineSmall
                    )
                    Text(
                        text = "Total offline: ${ComicMetadataParser.formatFileSize(totalComicsBytes + cbrCacheBytes)}",
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }

            // Storage summary & quick cleanup card
            Surface(
                shape = MaterialTheme.shapes.medium,
                color = MaterialTheme.colorScheme.surfaceContainer,
                modifier = Modifier
                    .fillMaxWidth()
                    .border(1.dp, MaterialTheme.colorScheme.outlineVariant, MaterialTheme.shapes.medium)
            ) {
                Column(
                    modifier = Modifier.padding(14.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    val readRatio = if (totalComicsBytes > 0L) {
                        (completedBytes.toFloat() / totalComicsBytes.toFloat()).coerceIn(0f, 1f)
                    } else 0f

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Text(
                            text = "${completedComics.size} HQ(s) concluída(s) prontas p/ limpar",
                            style = MaterialTheme.typography.titleSmall
                        )
                        Text(
                            text = ComicMetadataParser.formatFileSize(completedBytes),
                            style = MaterialTheme.typography.labelMedium,
                            color = MaterialTheme.colorScheme.secondary,
                            fontWeight = FontWeight.Bold
                        )
                    }

                    LinearProgressIndicator(
                        progress = { readRatio },
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(6.dp)
                            .clip(RoundedCornerShape(4.dp)),
                        color = MaterialTheme.colorScheme.secondary
                    )

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Text(
                            text = "Proteger HQs marcadas como Favoritas",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                        Switch(
                            checked = protectFavorites,
                            onCheckedChange = { protectFavorites = it }
                        )
                    }

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Button(
                            onClick = { confirmBatchDelete = completedComics },
                            enabled = completedComics.isNotEmpty(),
                            colors = ButtonDefaults.buttonColors(
                                containerColor = MaterialTheme.colorScheme.error,
                                contentColor = MaterialTheme.colorScheme.onError
                            ),
                            contentPadding = PaddingValues(horizontal = 12.dp, vertical = 10.dp),
                            modifier = Modifier
                                .weight(1.3f)
                                .testTag("storage_clean_all_read_button")
                        ) {
                            Icon(Icons.Default.DeleteSweep, contentDescription = null, modifier = Modifier.size(18.dp))
                            Spacer(modifier = Modifier.width(6.dp))
                            Text("Apagar Já Lidas", maxLines = 1, overflow = TextOverflow.Ellipsis)
                        }

                        OutlinedButton(
                            onClick = onClearCbrCache,
                            enabled = cbrCacheBytes > 0L,
                            contentPadding = PaddingValues(horizontal = 10.dp, vertical = 10.dp),
                            modifier = Modifier
                                .weight(1f)
                                .testTag("storage_clear_cache_button")
                        ) {
                            Icon(Icons.Default.CleaningServices, contentDescription = null, modifier = Modifier.size(16.dp))
                            Spacer(modifier = Modifier.width(4.dp))
                            Text(
                                "Cache (${ComicMetadataParser.formatFileSize(cbrCacheBytes)})",
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                    }
                }
            }

            // Filter tabs for individual selection
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                StorageListFilter.entries.forEach { tab ->
                    FilterChip(
                        selected = listFilter == tab,
                        onClick = { listFilter = tab },
                        label = { Text(tab.labelPt) },
                        modifier = Modifier.weight(1f)
                    )
                }
            }

            if (displayedComics.isEmpty()) {
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .weight(1f),
                    contentAlignment = Alignment.Center
                ) {
                    Text(
                        text = if (listFilter == StorageListFilter.COMPLETED) {
                            "Nenhuma HQ concluída ainda. Quando você chegar à última página, ela aparecerá aqui para limpeza rápida."
                        } else {
                            "Nenhum arquivo offline salvo na coleção."
                        },
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(horizontal = 16.dp)
                    )
                }
            } else {
                LazyColumn(
                    modifier = Modifier.weight(1f),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                    contentPadding = PaddingValues(bottom = 12.dp)
                ) {
                    items(displayedComics, key = { it.id }) { comic ->
                        val checked = comic.id in selectedIds
                        Surface(
                            shape = MaterialTheme.shapes.small,
                            color = if (checked) {
                                MaterialTheme.colorScheme.errorContainer.copy(alpha = 0.28f)
                            } else {
                                MaterialTheme.colorScheme.surfaceContainer
                            },
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(MaterialTheme.shapes.small)
                                .clickable {
                                    selectedIds = if (checked) selectedIds - comic.id else selectedIds + comic.id
                                }
                        ) {
                            Row(
                                modifier = Modifier.padding(horizontal = 10.dp, vertical = 8.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(10.dp)
                            ) {
                                Checkbox(
                                    checked = checked,
                                    onCheckedChange = { isChecked ->
                                        selectedIds = if (isChecked) selectedIds + comic.id else selectedIds - comic.id
                                    }
                                )

                                Box(
                                    modifier = Modifier
                                        .width(42.dp)
                                        .aspectRatio(0.68f)
                                        .clip(RoundedCornerShape(6.dp))
                                        .background(MaterialTheme.colorScheme.surfaceContainerHigh),
                                    contentAlignment = Alignment.Center
                                ) {
                                    if (!comic.coverPath.isNullOrBlank() && File(comic.coverPath).exists()) {
                                        AsyncImage(
                                            model = File(comic.coverPath),
                                            contentDescription = comic.title,
                                            contentScale = ContentScale.Crop,
                                            modifier = Modifier.fillMaxSize()
                                        )
                                    } else {
                                        Icon(Icons.Default.MenuBook, contentDescription = null, modifier = Modifier.size(18.dp))
                                    }
                                }

                                Column(modifier = Modifier.weight(1f)) {
                                    Text(
                                        text = comic.title,
                                        style = MaterialTheme.typography.titleSmall,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                    Row(
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                                    ) {
                                        Text(
                                            text = "${comic.format} • ${ComicMetadataParser.formatFileSize(comic.fileSizeBytes)}",
                                            style = MaterialTheme.typography.labelSmall,
                                            color = MaterialTheme.colorScheme.onSurfaceVariant
                                        )
                                        if (comic.isCompleted) {
                                            Icon(
                                                Icons.Default.CheckCircle,
                                                contentDescription = "Lido",
                                                tint = MaterialTheme.colorScheme.secondary,
                                                modifier = Modifier.size(13.dp)
                                            )
                                        }
                                        if (comic.isFavorite) {
                                            Icon(
                                                Icons.Default.Favorite,
                                                contentDescription = "Favorito",
                                                tint = MaterialTheme.colorScheme.primary,
                                                modifier = Modifier.size(13.dp)
                                            )
                                        }
                                    }
                                }
                            }
                        }
                    }
                }
            }

            if (selectedComics.isNotEmpty()) {
                HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
                Button(
                    onClick = { confirmBatchDelete = selectedComics },
                    colors = ButtonDefaults.buttonColors(
                        containerColor = MaterialTheme.colorScheme.error,
                        contentColor = MaterialTheme.colorScheme.onError
                    ),
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(48.dp)
                        .testTag("storage_delete_selected_button")
                ) {
                    Text(
                        "Liberar ${ComicMetadataParser.formatFileSize(selectedBytes)} (${selectedComics.size} selecionada(s))"
                    )
                }
            }
        }
    }

    confirmBatchDelete?.let { toDelete ->
        val freedText = ComicMetadataParser.formatFileSize(toDelete.sumOf { it.fileSizeBytes })
        AlertDialog(
            onDismissRequest = { confirmBatchDelete = null },
            title = { Text("Liberar $freedText?") },
            text = {
                Text("Serão removidos os arquivos locais de ${toDelete.size} HQ(s) para liberar memória. HQs do Google Drive continuarão visíveis no catálogo online (0 MB) para baixar de novo quando quiser.")
            },
            confirmButton = {
                Button(
                    onClick = {
                        onDeleteComics(toDelete)
                        selectedIds = emptySet()
                        confirmBatchDelete = null
                    },
                    colors = ButtonDefaults.buttonColors(
                        containerColor = MaterialTheme.colorScheme.error,
                        contentColor = MaterialTheme.colorScheme.onError
                    )
                ) {
                    Text("Apagar e Liberar")
                }
            },
            dismissButton = {
                TextButton(onClick = { confirmBatchDelete = null }) {
                    Text("Cancelar")
                }
            }
        )
    }
}
