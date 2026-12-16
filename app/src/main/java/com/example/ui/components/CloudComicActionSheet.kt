package com.example.ui.components

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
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
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Cloud
import androidx.compose.material.icons.filled.CloudDownload
import androidx.compose.material.icons.filled.FolderZip
import androidx.compose.material.icons.filled.MenuBook
import androidx.compose.material.icons.filled.Stream
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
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

/**
 * Bottom sheet shown when the user taps an online-cataloged (0 MB on device) comic or compressed
 * ZIP/RAR bundle in their library, letting them stream online without downloading, download on demand,
 * or automatically unpack all HQs inside a compressed folder.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun CloudComicActionSheet(
    comic: ComicEntity,
    onReadOnlineNow: () -> Unit,
    onDownloadAndOpen: () -> Unit,
    onDismiss: () -> Unit
) {
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    val canStreamOnline = comic.format.equals("CBZ", ignoreCase = true) && !comic.isCompressedBundle
    val isBundle = comic.isCompressedBundle ||
        comic.format.equals("ZIP", ignoreCase = true) ||
        comic.format.equals("RAR", ignoreCase = true)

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
            verticalArrangement = Arrangement.spacedBy(14.dp)
        ) {
            Row(
                horizontalArrangement = Arrangement.spacedBy(14.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Box(
                    modifier = Modifier
                        .width(68.dp)
                        .aspectRatio(0.68f)
                        .clip(RoundedCornerShape(10.dp))
                        .background(MaterialTheme.colorScheme.surfaceContainerHigh),
                    contentAlignment = Alignment.Center
                ) {
                    if (!comic.thumbnailUrl.isNullOrBlank()) {
                        AsyncImage(
                            model = comic.thumbnailUrl,
                            contentDescription = comic.title,
                            contentScale = ContentScale.Crop,
                            modifier = Modifier.fillMaxSize()
                        )
                    } else {
                        Icon(
                            imageVector = if (isBundle) Icons.Default.FolderZip else Icons.Default.MenuBook,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.primary,
                            modifier = Modifier.size(30.dp)
                        )
                    }
                }

                Column(
                    modifier = Modifier.weight(1f),
                    verticalArrangement = Arrangement.spacedBy(4.dp)
                ) {
                    Surface(
                        shape = RoundedCornerShape(6.dp),
                        color = MaterialTheme.colorScheme.tertiaryContainer
                    ) {
                        Row(
                            modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(4.dp)
                        ) {
                            Icon(
                                imageVector = if (isBundle) Icons.Default.FolderZip else Icons.Default.Cloud,
                                contentDescription = null,
                                tint = MaterialTheme.colorScheme.onTertiaryContainer,
                                modifier = Modifier.size(13.dp)
                            )
                            Text(
                                text = if (isBundle) {
                                    "PASTA COMPACTADA (${comic.format}) • 0 MB"
                                } else {
                                    "NA NUVEM (${comic.format}) • 0 MB NO CELULAR"
                                },
                                style = MaterialTheme.typography.labelSmall,
                                fontWeight = FontWeight.Bold,
                                color = MaterialTheme.colorScheme.onTertiaryContainer
                            )
                        }
                    }

                    Text(
                        text = comic.title,
                        style = MaterialTheme.typography.titleMedium,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis
                    )

                    if (comic.folderPath.isNotBlank()) {
                        Text(
                            text = "Pasta: ${comic.folderPath}",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }

                    val sizeHint = if (comic.fileSizeBytes > 0L) {
                        ComicMetadataParser.formatFileSize(comic.fileSizeBytes)
                    } else {
                        "Tamanho sob demanda"
                    }
                    Text(
                        text = buildString {
                            append(sizeHint)
                            append(" • ")
                            append(comic.sourceLabel)
                            if (!comic.driveAccountEmail.isNullOrBlank()) {
                                append(" (${comic.driveAccountEmail})")
                            }
                        },
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
            }

            Text(
                text = when {
                    isBundle -> "Este item é um pacote compactado (.${comic.format}). O QuadriBox vai baixar em segundo plano, descompactar automaticamente todas as HQs dentro dele (.CBR, .CBZ, .PDF, .MOBI, .EPUB) e abrir a leitura."
                    canStreamOnline -> "Esta HQ está catalogada 100% online sem ocupar espaço. Você pode ler página por página online agora ou baixar para ler sem internet."
                    else -> "Esta HQ está catalogada online sem ocupar memória. Ao abrir, o QuadriBox baixa em segundo plano com barra de progresso no topo e abre assim que terminar."
                },
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )

            if (canStreamOnline) {
                Button(
                    onClick = onReadOnlineNow,
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(50.dp)
                        .testTag("cloud_comic_stream_button")
                ) {
                    Icon(Icons.Default.Stream, contentDescription = null)
                    Spacer(modifier = Modifier.width(8.dp))
                    Text("Ler Online Agora (Sem Baixar Tudo)")
                }

                OutlinedButton(
                    onClick = onDownloadAndOpen,
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(48.dp)
                        .testTag("cloud_comic_download_button")
                ) {
                    Icon(Icons.Default.CloudDownload, contentDescription = null)
                    Spacer(modifier = Modifier.width(8.dp))
                    Text("Baixar para Ler Offline")
                }
            } else {
                Button(
                    onClick = onDownloadAndOpen,
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(50.dp)
                        .testTag("cloud_comic_download_open_button")
                ) {
                    Icon(
                        imageVector = if (isBundle) Icons.Default.FolderZip else Icons.Default.CloudDownload,
                        contentDescription = null
                    )
                    Spacer(modifier = Modifier.width(8.dp))
                    Text(
                        if (isBundle) {
                            "Baixar e Descompactar Todas as HQs"
                        } else {
                            "Baixar em 2º Plano e Abrir (${comic.format})"
                        }
                    )
                }
            }

            Spacer(modifier = Modifier.height(6.dp))
        }
    }
}
