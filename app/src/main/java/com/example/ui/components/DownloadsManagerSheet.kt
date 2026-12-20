package com.example.ui.components

import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.DeleteOutline
import androidx.compose.material.icons.filled.Download
import androidx.compose.material.icons.filled.ErrorOutline
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.StopCircle
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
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
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.example.data.repository.DownloadRecord
import com.example.data.repository.DownloadRecordStatus
import kotlin.math.roundToInt

private enum class DownloadsTab(val labelPt: String) {
    IN_PROGRESS("Em andamento"),
    COMPLETED("Concluídos"),
    FAILED("Com erro")
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun DownloadsManagerSheet(
    records: List<DownloadRecord>,
    onOpenCompletedComic: (Long) -> Unit,
    onRetryRecord: (DownloadRecord) -> Unit,
    onRetryAllFailed: (List<DownloadRecord>) -> Unit,
    onCancelAllActive: () -> Unit,
    onRemoveRecord: (String) -> Unit,
    onClearStatus: (DownloadRecordStatus) -> Unit,
    onDismiss: () -> Unit
) {
    val inProgress = remember(records) { records.filter { it.status == DownloadRecordStatus.IN_PROGRESS } }
    val completed = remember(records) { records.filter { it.status == DownloadRecordStatus.COMPLETED } }
    val failed = remember(records) { records.filter { it.status == DownloadRecordStatus.FAILED } }

    var selectedTab by remember {
        mutableStateOf(
            when {
                inProgress.isNotEmpty() -> DownloadsTab.IN_PROGRESS
                failed.isNotEmpty() -> DownloadsTab.FAILED
                else -> DownloadsTab.COMPLETED
            }
        )
    }

    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState,
        containerColor = MaterialTheme.colorScheme.surface
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .navigationBarsPadding()
                .padding(horizontal = 16.dp)
                .padding(bottom = 20.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    Icon(
                        imageVector = Icons.Default.Download,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.primary
                    )
                    Column {
                        Text(
                            text = "Downloads",
                            style = MaterialTheme.typography.titleLarge,
                            fontWeight = FontWeight.Bold
                        )
                        Text(
                            text = "HQs ocultas na pasta segura nunca aparecem aqui",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }
                IconButton(
                    onClick = onDismiss,
                    modifier = Modifier.testTag("downloads_sheet_close_button")
                ) {
                    Icon(Icons.Default.Close, contentDescription = "Fechar downloads")
                }
            }

            // 3 status tabs
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                FilterChip(
                    selected = selectedTab == DownloadsTab.IN_PROGRESS,
                    onClick = { selectedTab = DownloadsTab.IN_PROGRESS },
                    label = { Text("Em andamento (${inProgress.size})", maxLines = 1) },
                    modifier = Modifier
                        .weight(1f)
                        .testTag("downloads_tab_in_progress")
                )
                FilterChip(
                    selected = selectedTab == DownloadsTab.COMPLETED,
                    onClick = { selectedTab = DownloadsTab.COMPLETED },
                    label = { Text("Concluídos (${completed.size})", maxLines = 1) },
                    modifier = Modifier
                        .weight(1f)
                        .testTag("downloads_tab_completed")
                )
                FilterChip(
                    selected = selectedTab == DownloadsTab.FAILED,
                    onClick = { selectedTab = DownloadsTab.FAILED },
                    label = { Text("Com erro (${failed.size})", maxLines = 1) },
                    modifier = Modifier
                        .weight(1f)
                        .testTag("downloads_tab_failed")
                )
            }

            val visibleList = when (selectedTab) {
                DownloadsTab.IN_PROGRESS -> inProgress
                DownloadsTab.COMPLETED -> completed
                DownloadsTab.FAILED -> failed
            }

            // Action bar for active tab
            if (visibleList.isNotEmpty()) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.End,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    when (selectedTab) {
                        DownloadsTab.IN_PROGRESS -> {
                            TextButton(
                                onClick = onCancelAllActive,
                                modifier = Modifier.testTag("downloads_cancel_all_button")
                            ) {
                                Icon(Icons.Default.StopCircle, contentDescription = null, modifier = Modifier.size(16.dp))
                                Spacer(Modifier.width(6.dp))
                                Text("Cancelar ativos")
                            }
                        }
                        DownloadsTab.COMPLETED -> {
                            TextButton(
                                onClick = { onClearStatus(DownloadRecordStatus.COMPLETED) },
                                modifier = Modifier.testTag("downloads_clear_completed_button")
                            ) {
                                Icon(Icons.Default.DeleteOutline, contentDescription = null, modifier = Modifier.size(16.dp))
                                Spacer(Modifier.width(6.dp))
                                Text("Limpar concluídos")
                            }
                        }
                        DownloadsTab.FAILED -> {
                            val retryables = failed.filter { it.canRetry }
                            if (retryables.size > 1) {
                                Button(
                                    onClick = { onRetryAllFailed(retryables) },
                                    contentPadding = PaddingValues(horizontal = 12.dp, vertical = 6.dp),
                                    modifier = Modifier.testTag("downloads_retry_all_button")
                                ) {
                                    Icon(Icons.Default.Refresh, contentDescription = null, modifier = Modifier.size(16.dp))
                                    Spacer(Modifier.width(6.dp))
                                    Text("Repetir todos (${retryables.size})")
                                }
                                Spacer(Modifier.width(8.dp))
                            }
                            TextButton(
                                onClick = { onClearStatus(DownloadRecordStatus.FAILED) },
                                modifier = Modifier.testTag("downloads_clear_failed_button")
                            ) {
                                Icon(Icons.Default.DeleteOutline, contentDescription = null, modifier = Modifier.size(16.dp))
                                Spacer(Modifier.width(6.dp))
                                Text("Limpar erros")
                            }
                        }
                    }
                }
            }

            if (visibleList.isEmpty()) {
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(vertical = 36.dp),
                    contentAlignment = Alignment.Center
                ) {
                    Column(
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Icon(
                            imageVector = when (selectedTab) {
                                DownloadsTab.IN_PROGRESS -> Icons.Default.Download
                                DownloadsTab.COMPLETED -> Icons.Default.CheckCircle
                                DownloadsTab.FAILED -> Icons.Default.ErrorOutline
                            },
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.6f),
                            modifier = Modifier.size(36.dp)
                        )
                        Text(
                            text = when (selectedTab) {
                                DownloadsTab.IN_PROGRESS -> "Nenhum download em andamento agora."
                                DownloadsTab.COMPLETED -> "Nenhum download concluído listado ainda."
                                DownloadsTab.FAILED -> "Nenhum download com erro."
                            },
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }
            } else {
                LazyColumn(
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(max = 440.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp),
                    contentPadding = PaddingValues(bottom = 8.dp)
                ) {
                    items(visibleList, key = { it.id }) { record ->
                        DownloadRecordCard(
                            record = record,
                            onOpenCompleted = { comicId ->
                                onDismiss()
                                onOpenCompletedComic(comicId)
                            },
                            onRetry = { onRetryRecord(record) },
                            onRemove = { onRemoveRecord(record.id) }
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun DownloadRecordCard(
    record: DownloadRecord,
    onOpenCompleted: (Long) -> Unit,
    onRetry: () -> Unit,
    onRemove: () -> Unit
) {
    Surface(
        shape = RoundedCornerShape(14.dp),
        color = MaterialTheme.colorScheme.surfaceContainer,
        modifier = Modifier
            .fillMaxWidth()
            .border(
                width = 1.dp,
                color = when (record.status) {
                    DownloadRecordStatus.FAILED -> MaterialTheme.colorScheme.error.copy(alpha = 0.45f)
                    DownloadRecordStatus.IN_PROGRESS -> MaterialTheme.colorScheme.primary.copy(alpha = 0.45f)
                    DownloadRecordStatus.COMPLETED -> MaterialTheme.colorScheme.outlineVariant
                },
                shape = RoundedCornerShape(14.dp)
            )
    ) {
        Column(
            modifier = Modifier.padding(12.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Icon(
                    imageVector = when (record.status) {
                        DownloadRecordStatus.IN_PROGRESS -> Icons.Default.Download
                        DownloadRecordStatus.COMPLETED -> Icons.Default.CheckCircle
                        DownloadRecordStatus.FAILED -> Icons.Default.ErrorOutline
                    },
                    contentDescription = null,
                    tint = when (record.status) {
                        DownloadRecordStatus.IN_PROGRESS -> MaterialTheme.colorScheme.primary
                        DownloadRecordStatus.COMPLETED -> MaterialTheme.colorScheme.tertiary
                        DownloadRecordStatus.FAILED -> MaterialTheme.colorScheme.error
                    }
                )
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = record.title,
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.SemiBold,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis
                    )
                    Text(
                        text = record.sourceLabel,
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
                if (record.status != DownloadRecordStatus.IN_PROGRESS) {
                    IconButton(onClick = onRemove) {
                        Icon(
                            imageVector = Icons.Default.DeleteOutline,
                            contentDescription = "Remover item da lista",
                            tint = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }
            }

            when (record.status) {
                DownloadRecordStatus.IN_PROGRESS -> {
                    if (record.progress in 0f..1f && record.progress > 0f) {
                        LinearProgressIndicator(
                            progress = { record.progress.coerceIn(0f, 1f) },
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(6.dp)
                        )
                    } else {
                        LinearProgressIndicator(
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(6.dp)
                        )
                    }
                    val pctText = if (record.progress > 0f) "${(record.progress * 100f).roundToInt()}% • " else ""
                    Text(
                        text = "$pctText${record.statusText.ifBlank { "Baixando…" }}",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis
                    )
                }

                DownloadRecordStatus.COMPLETED -> {
                    Text(
                        text = record.statusText.ifBlank { "Salvo offline na estante" },
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis
                    )
                    record.comicId?.takeIf { it > 0L }?.let { cid ->
                        Button(
                            onClick = { onOpenCompleted(cid) },
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(48.dp)
                                .testTag("download_open_completed_$cid")
                        ) {
                            Icon(Icons.Default.PlayArrow, contentDescription = null, modifier = Modifier.size(18.dp))
                            Spacer(Modifier.width(6.dp))
                            Text("Abrir HQ Offline")
                        }
                    }
                }

                DownloadRecordStatus.FAILED -> {
                    Text(
                        text = record.errorMessage ?: "Não foi possível concluir o download.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.error,
                        maxLines = 3,
                        overflow = TextOverflow.Ellipsis
                    )
                    if (record.canRetry) {
                        OutlinedButton(
                            onClick = onRetry,
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(48.dp)
                                .testTag("download_retry_${record.id}")
                        ) {
                            Icon(Icons.Default.Refresh, contentDescription = null, modifier = Modifier.size(18.dp))
                            Spacer(Modifier.width(6.dp))
                            Text("Repetir Download")
                        }
                    }
                }
            }
        }
    }
}
