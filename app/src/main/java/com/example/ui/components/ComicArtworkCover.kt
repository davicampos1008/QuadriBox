package com.example.ui.components

import android.graphics.Bitmap
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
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
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import coil.compose.AsyncImage
import coil.request.ImageRequest
import coil.size.Precision
import coil.size.Size
import com.example.data.archive.ComicMetadataParser
import com.example.data.local.ComicEntity
import java.io.File
import kotlin.math.abs

private data class ComicPosterPalette(
    val topColor: Color,
    val bottomColor: Color,
    val accentColor: Color,
    val badgeBg: Color,
    val badgeText: Color
)

/**
 * Guarantees that EVERY comic across the entire app ALWAYS displays a crisp, readable cover
 * with zero main-thread disk I/O and downsampled RGB_565 bitmaps for smooth 60fps scrolling:
 * 1. Local extracted/cached cover file (`coverPath`), decoded asynchronously by Coil.
 * 2. Remote `thumbnailUrl`, with real `onError` / `onSuccess` state tracking.
 * 3. Instant lightweight franchise-themed poster underneath while loading, offline,
 *    or if any remote image fails — NEVER a blank grey box!
 */
@Composable
fun ComicArtworkCover(
    title: String,
    seriesName: String = "",
    volumeNumber: Int? = null,
    format: String = "",
    coverPath: String? = null,
    thumbnailUrl: String? = null,
    contentDescription: String?,
    compact: Boolean = false,
    modifier: Modifier = Modifier
) {
    val context = LocalContext.current
    val localCoverFile = remember(coverPath) {
        coverPath?.trim()?.takeIf { it.isNotBlank() }?.let { File(it) }
    }
    val validRemoteUrl = remember(thumbnailUrl, format) {
        thumbnailUrl?.trim()?.takeIf { url ->
            url.startsWith("https://", ignoreCase = true) &&
                !isLikelyBrokenDriveArchiveThumb(url, format)
        }
    }

    var localFailed by remember(localCoverFile) { mutableStateOf(false) }
    var remoteFailed by remember(validRemoteUrl) { mutableStateOf(false) }

    val activeModel: Any? = when {
        localCoverFile != null && !localFailed -> localCoverFile
        validRemoteUrl != null && !remoteFailed -> validRemoteUrl
        else -> null
    }
    var imageLoaded by remember(activeModel) { mutableStateOf(false) }

    val imageRequest = remember(context, activeModel, compact) {
        activeModel?.let { model ->
            val targetSize = if (compact) Size(140, 210) else Size(320, 480)
            ImageRequest.Builder(context)
                .data(model)
                .size(targetSize)
                .precision(Precision.INEXACT)
                .bitmapConfig(Bitmap.Config.RGB_565)
                .crossfade(false)
                .build()
        }
    }

    Box(modifier = modifier.fillMaxSize()) {
        if (!imageLoaded || imageRequest == null) {
            StylizedComicPosterFallback(
                title = title,
                seriesName = seriesName,
                volumeNumber = volumeNumber,
                format = format,
                compact = compact
            )
        }

        if (imageRequest != null) {
            AsyncImage(
                model = imageRequest,
                contentDescription = contentDescription,
                contentScale = ContentScale.Crop,
                onSuccess = { imageLoaded = true },
                onError = {
                    imageLoaded = false
                    if (activeModel === localCoverFile) {
                        localFailed = true
                    } else {
                        remoteFailed = true
                    }
                },
                modifier = Modifier.fillMaxSize()
            )
        }
    }
}

@Composable
fun ComicArtworkCover(
    comic: ComicEntity,
    contentDescription: String?,
    compact: Boolean = false,
    modifier: Modifier = Modifier
) {
    ComicArtworkCover(
        title = comic.title,
        seriesName = comic.seriesName,
        volumeNumber = comic.volumeNumber,
        format = comic.format,
        coverPath = comic.coverPath,
        thumbnailUrl = comic.thumbnailUrl,
        contentDescription = contentDescription,
        compact = compact,
        modifier = modifier
    )
}

/**
 * Decodes large pre-bundled hero drawables asynchronously via Coil at RGB_565 and bounded
 * dimensions so low-RAM tablets never allocate 30+ MB uncompressed ARGB_8888 bitmaps on the UI thread.
 */
@Composable
fun DownsampledDrawableBanner(
    @androidx.annotation.DrawableRes drawableResId: Int,
    contentDescription: String?,
    modifier: Modifier = Modifier
) {
    val context = LocalContext.current
    val request = remember(context, drawableResId) {
        ImageRequest.Builder(context)
            .data(drawableResId)
            .size(Size(1280, 720))
            .precision(Precision.INEXACT)
            .bitmapConfig(Bitmap.Config.RGB_565)
            .crossfade(false)
            .build()
    }
    AsyncImage(
        model = request,
        contentDescription = contentDescription,
        contentScale = ContentScale.Crop,
        modifier = modifier
    )
}

internal fun isLikelyBrokenDriveArchiveThumb(url: String, format: String): Boolean {
    val lowerUrl = url.lowercase()
    val lowerFmt = format.lowercase()
    return lowerUrl.contains("drive.google.com/thumbnail") &&
        lowerFmt in setOf("cbz", "cbr", "zip", "rar", "mobi", "epub")
}

@Composable
private fun StylizedComicPosterFallback(
    title: String,
    seriesName: String,
    volumeNumber: Int?,
    format: String,
    compact: Boolean
) {
    val cleanSeries = remember(title, seriesName) {
        seriesName.trim().takeIf { it.isNotBlank() }
            ?: ComicMetadataParser.extractCleanFolderName(title, seriesName)
    }
    val franchise = remember(cleanSeries) {
        ComicMetadataParser.detectKnownFranchise(cleanSeries, cleanSeries) ?: cleanSeries
    }
    val issueNum = remember(title, volumeNumber) {
        volumeNumber ?: ComicMetadataParser.extractSortableIssueNumber(title, null)
            .takeIf { it != Int.MAX_VALUE }
    }
    val palette = remember(franchise) { resolvePosterPalette(franchise) }

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(
                Brush.linearGradient(
                    colors = listOf(palette.topColor, palette.bottomColor)
                )
            )
            .drawBehind {
                // Fast 2-primitive comic accent (replaces expensive 60+ halftone circle loop)
                drawCircle(
                    color = palette.accentColor.copy(alpha = 0.20f),
                    radius = size.width * 0.44f,
                    center = Offset(size.width * 0.80f, size.height * 0.22f)
                )
                drawLine(
                    color = palette.accentColor.copy(alpha = 0.14f),
                    start = Offset(size.width * 0.65f, 0f),
                    end = Offset(size.width * 0.12f, size.height),
                    strokeWidth = size.width * 0.08f
                )
            }
    ) {
        // Inner comic border frame
        Box(
            modifier = Modifier
                .fillMaxSize()
                .padding(if (compact) 4.dp else 7.dp)
                .border(
                    width = if (compact) 1.dp else 1.5.dp,
                    color = Color.White.copy(alpha = 0.22f),
                    shape = RoundedCornerShape(if (compact) 6.dp else 10.dp)
                )
        )

        if (compact) {
            // Compact mode for small thumbnails (Continue Reading, Drive recents, Trail steps, folder strips)
            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(6.dp),
                verticalArrangement = Arrangement.Center,
                horizontalAlignment = Alignment.CenterHorizontally
            ) {
                val monogram = franchise
                    .split(" ", "-")
                    .filter { it.isNotBlank() }
                    .take(2)
                    .joinToString("") { it.first().uppercase() }
                    .ifBlank { "HQ" }
                Surface(
                    shape = RoundedCornerShape(6.dp),
                    color = palette.badgeBg
                ) {
                    Text(
                        text = if (issueNum != null) "#$issueNum" else monogram,
                        style = MaterialTheme.typography.labelSmall,
                        fontWeight = FontWeight.Black,
                        color = palette.badgeText,
                        maxLines = 1,
                        modifier = Modifier.padding(horizontal = 5.dp, vertical = 2.dp)
                    )
                }
                Spacer(modifier = Modifier.height(3.dp))
                Text(
                    text = cleanSeries,
                    style = MaterialTheme.typography.labelSmall,
                    fontWeight = FontWeight.Bold,
                    color = Color.White,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis
                )
            }
        } else {
            // Full poster mode for comic cards & folder cards
            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(horizontal = 12.dp, vertical = 14.dp),
                verticalArrangement = Arrangement.Center
            ) {
                Spacer(modifier = Modifier.height(18.dp))

                // Franchise / Issue classic corner masthead
                Surface(
                    shape = RoundedCornerShape(6.dp),
                    color = palette.badgeBg
                ) {
                    val masthead = when {
                        issueNum != null -> "${franchise.uppercase()}  #$issueNum"
                        format.isNotBlank() -> "${franchise.uppercase()} • ${format.uppercase()}"
                        else -> franchise.uppercase()
                    }
                    Text(
                        text = masthead,
                        style = MaterialTheme.typography.labelSmall,
                        fontWeight = FontWeight.Black,
                        color = palette.badgeText,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.padding(horizontal = 7.dp, vertical = 3.dp)
                    )
                }

                Spacer(modifier = Modifier.height(8.dp))

                // Bold Comic Title Typography
                Text(
                    text = cleanSeries,
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.ExtraBold,
                    color = Color.White,
                    maxLines = 3,
                    overflow = TextOverflow.Ellipsis
                )

                if (!title.equals(cleanSeries, ignoreCase = true)) {
                    Spacer(modifier = Modifier.height(4.dp))
                    Text(
                        text = title,
                        style = MaterialTheme.typography.labelSmall,
                        color = Color.White.copy(alpha = 0.80f),
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis
                    )
                }

                Spacer(modifier = Modifier.weight(1f))
            }
        }
    }
}

private fun resolvePosterPalette(franchise: String): ComicPosterPalette {
    val key = franchise.lowercase()
    return when {
        key.contains("batman") || key.contains("cavaleiro") || key.contains("gotham") -> ComicPosterPalette(
            topColor = Color(0xFF1A2238),
            bottomColor = Color(0xFF0A0D16),
            accentColor = Color(0xFFF5B700),
            badgeBg = Color(0xFFF5B700),
            badgeText = Color(0xFF10131C)
        )
        key.contains("aranha") || key.contains("spider") -> ComicPosterPalette(
            topColor = Color(0xFFB91C1C),
            bottomColor = Color(0xFF1E3A8A),
            accentColor = Color(0xFFFCA5A5),
            badgeBg = Color(0xFFEF4444),
            badgeText = Color.White
        )
        key.contains("vingadores") || key.contains("avengers") || key.contains("capitao") -> ComicPosterPalette(
            topColor = Color(0xFF1D4ED8),
            bottomColor = Color(0xFF7F1D1D),
            accentColor = Color(0xFF93C5FD),
            badgeBg = Color(0xFFDC2626),
            badgeText = Color.White
        )
        key.contains("x-men") || key.contains("wolverine") || key.contains("mutante") -> ComicPosterPalette(
            topColor = Color(0xFF0F2942),
            bottomColor = Color(0xFF78350F),
            accentColor = Color(0xFFFACC15),
            badgeBg = Color(0xFFFACC15),
            badgeText = Color(0xFF111827)
        )
        key.contains("hulk") || key.contains("lanterna") || key.contains("arqueiro") -> ComicPosterPalette(
            topColor = Color(0xFF14532D),
            bottomColor = Color(0xFF2E1065),
            accentColor = Color(0xFF4ADE80),
            badgeBg = Color(0xFF22C55E),
            badgeText = Color(0xFF052E16)
        )
        key.contains("superman") || key.contains("liga") || key.contains("quarteto") -> ComicPosterPalette(
            topColor = Color(0xFF1E40AF),
            bottomColor = Color(0xFF991B1B),
            accentColor = Color(0xFFFDE047),
            badgeBg = Color(0xFFFACC15),
            badgeText = Color(0xFF1E293B)
        )
        key.contains("sandman") || key.contains("constantine") || key.contains("watchmen") -> ComicPosterPalette(
            topColor = Color(0xFF3B0764),
            bottomColor = Color(0xFF0F172A),
            accentColor = Color(0xFFC084FC),
            badgeBg = Color(0xFFA855F7),
            badgeText = Color.White
        )
        key.contains("flash") || key.contains("demolidor") || key.contains("deadpool") || key.contains("homem de ferro") -> ComicPosterPalette(
            topColor = Color(0xFF991B1B),
            bottomColor = Color(0xFF1C1917),
            accentColor = Color(0xFFF59E0B),
            badgeBg = Color(0xFFF59E0B),
            badgeText = Color(0xFF18181B)
        )
        else -> {
            val presets = listOf(
                ComicPosterPalette(Color(0xFF1E293B), Color(0xFF7C2D12), Color(0xFFFB923C), Color(0xFFEA580C), Color.White),
                ComicPosterPalette(Color(0xFF0F766E), Color(0xFF1E1B4B), Color(0xFF5EEAD4), Color(0xFF14B8A6), Color(0xFF042F2E)),
                ComicPosterPalette(Color(0xFF4C1D95), Color(0xFF831843), Color(0xFFF472B6), Color(0xFFEC4899), Color.White),
                ComicPosterPalette(Color(0xFF1E3A8A), Color(0xFF0F172A), Color(0xFF38BDF8), Color(0xFF0284C7), Color.White),
                ComicPosterPalette(Color(0xFF713F12), Color(0xFF1C1917), Color(0xFFFBBF24), Color(0xFFF59E0B), Color(0xFF1C1917))
            )
            presets[(franchise.hashCode() and 0x7fffffff) % presets.size]
        }
    }
}
