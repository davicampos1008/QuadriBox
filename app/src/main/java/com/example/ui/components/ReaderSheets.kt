package com.example.ui.components

import android.graphics.Bitmap
import androidx.compose.foundation.Image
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
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Bookmark
import androidx.compose.material.icons.filled.Brightness6
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.CloudDownload
import androidx.compose.material.icons.filled.DeleteOutline
import androidx.compose.material.icons.filled.Explore
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Route
import androidx.compose.material.icons.filled.WbSunny
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Slider
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.example.data.local.PageFitMode
import com.example.data.local.ReaderBackgroundTheme
import com.example.data.local.ReaderOrientation
import com.example.data.local.ReaderSettings
import com.example.data.local.ReaderTintMode
import com.example.data.local.ReadingMode
import com.example.data.local.ReadingTrailStepEntity
import com.example.ui.viewmodel.ReaderLoadState
import kotlin.math.roundToInt

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ReaderSettingsSheet(
    readingMode: ReadingMode,
    settings: ReaderSettings,
    onDismiss: () -> Unit,
    onSelectReadingMode: (ReadingMode) -> Unit,
    onSelectFitMode: (PageFitMode) -> Unit,
    onSelectTintMode: (ReaderTintMode) -> Unit,
    onSelectBackgroundTheme: (ReaderBackgroundTheme) -> Unit,
    onSelectPagePaddingDp: (Int) -> Unit,
    onSelectOrientation: (ReaderOrientation) -> Unit,
    onBrightnessChange: (Float) -> Unit,
    onDimChange: (Float) -> Unit,
    onToggleSplitDoublePages: (Boolean) -> Unit,
    onToggleMiniProgressBar: (Boolean) -> Unit,
    onToggleKeepScreenOn: (Boolean) -> Unit,
    onToggleTapZones: (Boolean) -> Unit,
    onToggleVolumeKeyTurn: (Boolean) -> Unit,
    onToggleAnimateTurn: (Boolean) -> Unit,
    onToggleGrayscale: (Boolean) -> Unit
) {
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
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
            Text(
                text = "Ajustes do Leitor Móvel",
                style = MaterialTheme.typography.headlineSmall
            )

            Text(
                text = "Direção e Fluxo de Leitura",
                style = MaterialTheme.typography.titleSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                ReadingMode.entries.forEach { mode ->
                    FilterChip(
                        selected = mode == readingMode,
                        onClick = { onSelectReadingMode(mode) },
                        label = { Text(mode.shortLabel) },
                        modifier = Modifier
                            .weight(1f)
                            .testTag("reader_setting_mode_${mode.name.lowercase()}")
                    )
                }
            }

            Text(
                text = "Ajuste de Página na Tela",
                style = MaterialTheme.typography.titleSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                PageFitMode.entries.forEach { fit ->
                    FilterChip(
                        selected = fit == settings.pageFitMode,
                        onClick = { onSelectFitMode(fit) },
                        label = { Text(fit.labelPt, maxLines = 1, overflow = TextOverflow.Ellipsis) },
                        modifier = Modifier
                            .weight(1f)
                            .testTag("reader_setting_fit_${fit.name.lowercase()}")
                    )
                }
            }

            Text(
                text = "Orientação da Tela",
                style = MaterialTheme.typography.titleSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                ReaderOrientation.entries.forEach { orientation ->
                    FilterChip(
                        selected = orientation == settings.orientationLock,
                        onClick = { onSelectOrientation(orientation) },
                        label = { Text(orientation.labelPt, maxLines = 1, overflow = TextOverflow.Ellipsis) },
                        modifier = Modifier
                            .weight(1f)
                            .testTag("reader_setting_orientation_${orientation.name.lowercase()}")
                    )
                }
            }

            Text(
                text = "Tom de Leitura (Conforto Ocular)",
                style = MaterialTheme.typography.titleSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                ReaderTintMode.entries.forEach { tint ->
                    FilterChip(
                        selected = tint == settings.tintMode,
                        onClick = { onSelectTintMode(tint) },
                        label = { Text(tint.labelPt, maxLines = 1, overflow = TextOverflow.Ellipsis) },
                        modifier = Modifier
                            .weight(1f)
                            .testTag("reader_setting_tint_${tint.name.lowercase()}")
                    )
                }
            }

            Text(
                text = "Cor de Fundo do Leitor",
                style = MaterialTheme.typography.titleSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                ReaderBackgroundTheme.entries.forEach { bgTheme ->
                    FilterChip(
                        selected = bgTheme == settings.readerBackgroundTheme,
                        onClick = { onSelectBackgroundTheme(bgTheme) },
                        label = { Text(bgTheme.labelPt, maxLines = 1, overflow = TextOverflow.Ellipsis) },
                        modifier = Modifier
                            .weight(1f)
                            .testTag("reader_setting_bg_${bgTheme.name.lowercase()}")
                    )
                }
            }

            Text(
                text = "Margem das Páginas",
                style = MaterialTheme.typography.titleSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                listOf(0 to "Sem Borda", 8 to "Média", 16 to "Larga").forEach { (padValue, padLabel) ->
                    FilterChip(
                        selected = settings.pagePaddingDp == padValue,
                        onClick = { onSelectPagePaddingDp(padValue) },
                        label = { Text(padLabel, maxLines = 1, overflow = TextOverflow.Ellipsis) },
                        modifier = Modifier
                            .weight(1f)
                            .testTag("reader_setting_padding_$padValue")
                    )
                }
            }

            HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)

            // Real Screen Brightness override
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                Icon(
                    imageVector = Icons.Default.WbSunny,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.secondary
                )
                Column(modifier = Modifier.weight(1f)) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            text = if (settings.readerBrightness < 0f) {
                                "Brilho: Sistema"
                            } else {
                                "Brilho do Leitor: ${(settings.readerBrightness * 100f).roundToInt()}%"
                            },
                            style = MaterialTheme.typography.titleSmall
                        )
                        if (settings.readerBrightness >= 0f) {
                            TextButton(
                                onClick = { onBrightnessChange(-1f) },
                                modifier = Modifier.testTag("reader_reset_brightness_button")
                            ) {
                                Text("Automático")
                            }
                        }
                    }
                    Slider(
                        value = if (settings.readerBrightness < 0f) 0.65f else settings.readerBrightness,
                        onValueChange = { onBrightnessChange(it.coerceIn(0.05f, 1f)) },
                        valueRange = 0.05f..1f,
                        modifier = Modifier.testTag("reader_brightness_slider")
                    )
                }
            }

            // Extra darkroom dimmer
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                Icon(
                    imageVector = Icons.Default.Brightness6,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.tertiary
                )
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = "Redutor Noturno Extra (${(settings.readerDimLevel * 100f).roundToInt()}%)",
                        style = MaterialTheme.typography.titleSmall
                    )
                    Slider(
                        value = settings.readerDimLevel,
                        onValueChange = onDimChange,
                        valueRange = 0f..0.55f,
                        modifier = Modifier.testTag("reader_dim_slider")
                    )
                }
            }

            HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)

            ReaderSwitchRow(
                title = "Dividir Páginas Duplas no Celular",
                subtitle = "Fatia páginas panorâmicas em 2 metades legíveis na vertical",
                checked = settings.splitDoublePages,
                onCheckedChange = onToggleSplitDoublePages,
                testTag = "reader_switch_split_double"
            )

            ReaderSwitchRow(
                title = "Barra de Progresso Discreta",
                subtitle = "Mantém uma linha fina e contador no rodapé com controles ocultos",
                checked = settings.showMiniProgressBar,
                onCheckedChange = onToggleMiniProgressBar,
                testTag = "reader_switch_mini_progress"
            )

            ReaderSwitchRow(
                title = "Manter Tela Ligada",
                subtitle = "Evita bloqueio automático durante a leitura",
                checked = settings.keepScreenOn,
                onCheckedChange = onToggleKeepScreenOn,
                testTag = "reader_switch_keep_screen_on"
            )

            ReaderSwitchRow(
                title = "Toque nas Bordas para Virar Página",
                subtitle = "Toque na esquerda/direita para avançar ou voltar página",
                checked = settings.tapZonesEnabled,
                onCheckedChange = onToggleTapZones,
                testTag = "reader_switch_tap_zones"
            )

            ReaderSwitchRow(
                title = "Botões de Volume para Passar Páginas",
                subtitle = "Vol- avança e Vol+ retorna (ativo também no Modo Cadeado)",
                checked = settings.volumeKeyPageTurn,
                onCheckedChange = onToggleVolumeKeyTurn,
                testTag = "reader_switch_volume_keys"
            )

            ReaderSwitchRow(
                title = "Animação Suave ao Virar Página",
                subtitle = "Desative para troca instantânea e ainda mais leve",
                checked = settings.animatePageTurn,
                onCheckedChange = onToggleAnimateTurn,
                testTag = "reader_switch_animate_turn"
            )

            ReaderSwitchRow(
                title = "Modo Preto e Branco (P&B)",
                subtitle = "Exibe as páginas em escala de cinza para conforto ou estilo clássico",
                checked = settings.grayscaleMode,
                onCheckedChange = onToggleGrayscale,
                testTag = "reader_switch_grayscale"
            )

            Spacer(modifier = Modifier.height(12.dp))
        }
    }
}

@Composable
private fun ReaderSwitchRow(
    title: String,
    subtitle: String,
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit,
    testTag: String
) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween
    ) {
        Column(modifier = Modifier.weight(1f).padding(end = 12.dp)) {
            Text(title, style = MaterialTheme.typography.titleSmall)
            Text(
                text = subtitle,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
        Switch(
            checked = checked,
            onCheckedChange = onCheckedChange,
            modifier = Modifier.testTag(testTag)
        )
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun PageThumbnailsSheet(
    totalPages: Int,
    currentPage: Int,
    bookmarkedPages: Set<Int>,
    loadThumbnail: suspend (Int) -> Bitmap?,
    onSelectPage: (Int) -> Unit,
    onDismiss: () -> Unit
) {
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState,
        containerColor = MaterialTheme.colorScheme.surface
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .height(480.dp)
                .navigationBarsPadding()
                .padding(horizontal = 16.dp)
        ) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(bottom = 12.dp),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = "Ir para Página ($totalPages)",
                    style = MaterialTheme.typography.headlineSmall
                )
                if (bookmarkedPages.isNotEmpty()) {
                    Text(
                        text = "${bookmarkedPages.size} marcada(s)",
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.secondary
                    )
                }
            }

            LazyVerticalGrid(
                columns = GridCells.Adaptive(minSize = 96.dp),
                contentPadding = PaddingValues(bottom = 24.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp),
                horizontalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                items(count = totalPages, key = { it }) { pageIdx ->
                    PageThumbnailCell(
                        pageIndex = pageIdx,
                        isCurrent = pageIdx == currentPage,
                        isBookmarked = pageIdx in bookmarkedPages,
                        loadThumbnail = { loadThumbnail(pageIdx) },
                        onClick = { onSelectPage(pageIdx) }
                    )
                }
            }
        }
    }
}

@Composable
private fun PageThumbnailCell(
    pageIndex: Int,
    isCurrent: Boolean,
    isBookmarked: Boolean,
    loadThumbnail: suspend () -> Bitmap?,
    onClick: () -> Unit
) {
    var thumb by remember(pageIndex) { mutableStateOf<Bitmap?>(null) }
    LaunchedEffect(pageIndex) { thumb = loadThumbnail() }

    val borderColor = when {
        isCurrent -> MaterialTheme.colorScheme.primary
        isBookmarked -> MaterialTheme.colorScheme.secondary
        else -> MaterialTheme.colorScheme.outlineVariant
    }

    Box(
        modifier = Modifier
            .aspectRatio(0.68f)
            .clip(RoundedCornerShape(10.dp))
            .background(MaterialTheme.colorScheme.surfaceVariant)
            .border(
                width = if (isCurrent) 2.5.dp else 1.dp,
                color = borderColor,
                shape = RoundedCornerShape(10.dp)
            )
            .clickable(onClick = onClick)
    ) {
        val bmp = thumb
        if (bmp != null && !bmp.isRecycled) {
            Image(
                bitmap = bmp.asImageBitmap(),
                contentDescription = "Miniatura página ${pageIndex + 1}",
                contentScale = ContentScale.Crop,
                modifier = Modifier.fillMaxSize()
            )
        }
        Box(
            modifier = Modifier
                .align(Alignment.BottomCenter)
                .fillMaxWidth()
                .background(Color(0xBF0B0D14))
                .padding(vertical = 3.dp),
            contentAlignment = Alignment.Center
        ) {
            Text(
                text = "${pageIndex + 1}",
                style = MaterialTheme.typography.labelMedium,
                color = if (isCurrent) MaterialTheme.colorScheme.primary else Color.White
            )
        }
        if (isBookmarked) {
            Box(
                modifier = Modifier
                    .align(Alignment.TopEnd)
                    .padding(4.dp)
                    .size(20.dp)
                    .clip(CircleShape)
                    .background(MaterialTheme.colorScheme.secondary),
                contentAlignment = Alignment.Center
            ) {
                Icon(
                    imageVector = Icons.Default.Bookmark,
                    contentDescription = "Página marcada",
                    tint = MaterialTheme.colorScheme.onSecondary,
                    modifier = Modifier.size(12.dp)
                )
            }
        }
    }
}

@Composable
fun EndOfIssueOverlayCard(
    ready: ReaderLoadState.Ready,
    onDismiss: () -> Unit,
    onOpenNextFolderComic: (com.example.data.local.ComicEntity) -> Unit = {},
    onDownloadNextFolderComic: (com.example.data.local.ComicEntity) -> Unit = {},
    onOpenNextTrailStep: (ReadingTrailStepEntity) -> Unit,
    onSearchNextVolume: (String) -> Unit,
    onDeleteCompletedComic: () -> Unit,
    modifier: Modifier = Modifier
) {
    var confirmDelete by remember { mutableStateOf(false) }

    if (confirmDelete && ready.comic != null) {
        val sizeMb = String.format("%.1f MB", ready.comic.fileSizeBytes / (1024.0 * 1024.0))
        AlertDialog(
            onDismissRequest = { confirmDelete = false },
            title = { Text("Apagar HQ lida?") },
            text = {
                Text("Isso removerá \"${ready.title}\" da memória do aparelho e liberará cerca de $sizeMb.")
            },
            confirmButton = {
                Button(
                    onClick = {
                        confirmDelete = false
                        onDeleteCompletedComic()
                    },
                    colors = ButtonDefaults.buttonColors(containerColor = MaterialTheme.colorScheme.error),
                    modifier = Modifier.testTag("reader_confirm_delete_button")
                ) {
                    Text("Apagar e Liberar")
                }
            },
            dismissButton = {
                TextButton(onClick = { confirmDelete = false }) {
                    Text("Cancelar")
                }
            }
        )
    }

    Surface(
        shape = RoundedCornerShape(20.dp),
        color = Color(0xEB141824),
        border = androidx.compose.foundation.BorderStroke(1.dp, Color(0xFF2B3247)),
        modifier = modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp)
            .testTag("reader_end_of_issue_card")
    ) {
        Column(
            modifier = Modifier.padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Icon(
                        imageVector = Icons.Default.CheckCircle,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.tertiary,
                        modifier = Modifier.size(20.dp)
                    )
                    Text(
                        text = "Fim da Edição • 100% Lido",
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.Bold,
                        color = Color.White
                    )
                }
                IconButton(
                    onClick = onDismiss,
                    modifier = Modifier.testTag("reader_dismiss_end_card_button")
                ) {
                    Icon(
                        imageVector = Icons.Default.Close,
                        contentDescription = "Fechar aviso de fim da edição",
                        tint = Color(0xFFB0B8CC)
                    )
                }
            }

            val nextFolderComic = ready.nextFolderComic
            val nextStep = ready.nextTrailStep
            if (nextFolderComic != null) {
                Text(
                    text = if (!nextFolderComic.isCloudOnly) {
                        "Próximo da pasta (já baixado): ${nextFolderComic.title}"
                    } else {
                        "Próximo volume da pasta: ${nextFolderComic.title}"
                    },
                    style = MaterialTheme.typography.bodySmall,
                    color = Color(0xFFD0D8EA),
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis
                )

                if (!nextFolderComic.isCloudOnly) {
                    Button(
                        onClick = { onOpenNextFolderComic(nextFolderComic) },
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(48.dp)
                            .testTag("reader_open_next_folder_comic_button")
                    ) {
                        Icon(
                            imageVector = Icons.Default.PlayArrow,
                            contentDescription = null,
                            modifier = Modifier.size(18.dp)
                        )
                        Spacer(Modifier.width(8.dp))
                        Text(
                            text = "Abrir Próximo: ${nextFolderComic.title}",
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                } else {
                    if (ready.isNextFolderComicDownloading) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(vertical = 4.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(10.dp)
                        ) {
                            CircularProgressIndicator(
                                modifier = Modifier.size(18.dp),
                                strokeWidth = 2.dp,
                                color = MaterialTheme.colorScheme.primary
                            )
                            Text(
                                text = "Baixando próximo volume em 2º plano…",
                                style = MaterialTheme.typography.labelLarge,
                                color = Color.White,
                                modifier = Modifier.weight(1f)
                            )
                        }
                    } else {
                        Button(
                            onClick = { onDownloadNextFolderComic(nextFolderComic) },
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(48.dp)
                                .testTag("reader_download_next_folder_comic_button")
                        ) {
                            Icon(
                                imageVector = Icons.Default.CloudDownload,
                                contentDescription = null,
                                modifier = Modifier.size(18.dp)
                            )
                            Spacer(Modifier.width(8.dp))
                            Text(
                                text = "Baixar Próximo Volume",
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                    }

                    OutlinedButton(
                        onClick = { onOpenNextFolderComic(nextFolderComic) },
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(48.dp)
                            .testTag("reader_stream_next_folder_comic_button")
                    ) {
                        Icon(
                            imageVector = Icons.Default.PlayArrow,
                            contentDescription = null,
                            tint = Color.White,
                            modifier = Modifier.size(18.dp)
                        )
                        Spacer(Modifier.width(8.dp))
                        Text(
                            text = "Ler Próximo Online",
                            color = Color.White,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                }
            } else if (nextStep != null) {
                Button(
                    onClick = { onOpenNextTrailStep(nextStep) },
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(48.dp)
                        .testTag("reader_next_trail_step_button")
                ) {
                    Icon(
                        imageVector = if (nextStep.linkedComicId != null) Icons.Default.PlayArrow else Icons.Default.Route,
                        contentDescription = null,
                        modifier = Modifier.size(18.dp)
                    )
                    Spacer(Modifier.width(8.dp))
                    Text(
                        text = "Próximo na Trilha: ${nextStep.issueTitle}",
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
            } else {
                val nextSearchQuery = ready.comic?.let { comic ->
                    val nextVol = comic.volumeNumber?.plus(1)
                    if (nextVol != null) "${comic.seriesName} $nextVol" else comic.seriesName
                } ?: ready.title
                Button(
                    onClick = { onSearchNextVolume(nextSearchQuery) },
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(48.dp)
                        .testTag("reader_search_next_volume_button")
                ) {
                    Icon(Icons.Default.Explore, contentDescription = null, modifier = Modifier.size(18.dp))
                    Spacer(Modifier.width(8.dp))
                    Text("Buscar Próximo Volume", maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
            }

            if (!ready.isOnlineStream && ready.comic != null) {
                val sizeMb = String.format("%.1f MB", ready.comic.fileSizeBytes / (1024.0 * 1024.0))
                OutlinedButton(
                    onClick = { confirmDelete = true },
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("reader_delete_finished_comic_button")
                ) {
                    Icon(
                        imageVector = Icons.Default.DeleteOutline,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.error,
                        modifier = Modifier.size(18.dp)
                    )
                    Spacer(Modifier.width(8.dp))
                    Text(
                        text = "Apagar HQ Lida (Liberar $sizeMb)",
                        color = Color(0xFFFFB4AB)
                    )
                }
            }
        }
    }
}
