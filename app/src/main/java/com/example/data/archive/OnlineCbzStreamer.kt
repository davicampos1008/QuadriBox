package com.example.data.archive

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.util.LruCache
import com.example.data.remote.NetworkModule
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.Request
import java.io.ByteArrayOutputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.zip.Inflater

data class RemoteZipPageEntry(
    val name: String,
    val compressionMethod: Int,
    val compressedSize: Long,
    val uncompressedSize: Long,
    val localHeaderOffset: Long
)

sealed interface OnlineStreamIndex {
    val totalPages: Int

    data class RangeZip(
        val url: String,
        val authHeader: String?,
        val entries: List<RemoteZipPageEntry>
    ) : OnlineStreamIndex {
        override val totalPages: Int get() = entries.size
    }

    data class ArchivePageUrls(
        val pageUrls: List<String>
    ) : OnlineStreamIndex {
        override val totalPages: Int get() = pageUrls.size
    }
}

/**
 * Streams comic pages directly over HTTPS without downloading the entire CBR/CBZ file to storage:
 * 1. For CBZ (ZIP) URLs on servers supporting HTTP Range (Archive.org, Google Drive API, CDNs):
 *    reads only the ZIP Central Directory tail (~64 KB) and fetches each page's exact byte range on demand.
 * 2. For Internet Archive items where Range ZIP isn't applicable (e.g. CBR):
 *    streams individual JPEG pages via Archive.org's per-page image endpoint.
 */
class OnlineCbzStreamer {

    private val imageExtensions = setOf("jpg", "jpeg", "png", "webp", "bmp", "gif")

    private val streamCache: LruCache<String, Bitmap> by lazy {
        val maxMemKb = (Runtime.getRuntime().maxMemory() / 1024L).toInt()
        val cacheKb = (maxMemKb / 10).coerceIn(6 * 1024, 32 * 1024)
        object : LruCache<String, Bitmap>(cacheKb) {
            override fun sizeOf(key: String, value: Bitmap): Int = value.byteCount / 1024
        }
    }

    suspend fun openOnlineStream(
        archiveUrl: String,
        archiveIdentifier: String? = null,
        authHeader: String? = null,
        directPageUrls: List<String>? = null,
        refreshAuthHeader: (suspend () -> String?)? = null
    ): OnlineStreamIndex = withContext(Dispatchers.IO) {
        if (!directPageUrls.isNullOrEmpty()) {
            val safeUrls = directPageUrls.filter { NetworkModule.isSafeHttpsUrl(it) }
            if (safeUrls.isNotEmpty()) {
                return@withContext OnlineStreamIndex.ArchivePageUrls(safeUrls)
            }
        }

        val normalizedUrl = normalizeDirectDownloadUrl(archiveUrl, authHeader)
        if (!NetworkModule.isSafeHttpsUrl(normalizedUrl)) {
            throw ComicArchiveException("Streaming bloqueado por segurança: apenas URLs HTTPS são permitidas.")
        }

        val resolvedArchiveId = archiveIdentifier?.takeIf { it.isNotBlank() }
            ?: extractArchiveIdentifierFromUrl(normalizedUrl)

        val lowerClean = normalizedUrl.substringBefore('?').lowercase()
        val likelyZipCbz = !lowerClean.endsWith(".cbr") &&
            !lowerClean.endsWith(".rar") &&
            !lowerClean.endsWith(".pdf") &&
            !lowerClean.endsWith(".mobi") &&
            !lowerClean.endsWith(".epub")

        if (likelyZipCbz) {
            val rangeZip = runCatching {
                indexRemoteZipWithFallback(normalizedUrl, authHeader, refreshAuthHeader)
            }.getOrNull()
            if (rangeZip != null && rangeZip.entries.isNotEmpty()) {
                return@withContext rangeZip
            }
        }

        // Fallback: Internet Archive per-page JPEG streaming (works even for CBR/PDF/JP2 items!)
        if (!resolvedArchiveId.isNullOrBlank()) {
            val meta = runCatching {
                NetworkModule.internetArchiveApi.getItemMetadata(resolvedArchiveId)
            }.getOrNull()
            val estimatedCount = probeArchivePageCount(resolvedArchiveId, meta?.files?.size ?: 0)
            if (estimatedCount > 0) {
                val urls = (0 until estimatedCount).map { idx ->
                    "https://archive.org/download/$resolvedArchiveId/page/n${idx}_w1200.jpg"
                }
                return@withContext OnlineStreamIndex.ArchivePageUrls(urls)
            }
        }

        throw ComicArchiveException(
            "Leitura por Range indisponível; usando cache temporário de streaming."
        )
    }

    fun normalizeDirectDownloadUrl(rawUrl: String, authHeader: String?): String {
        val trimmed = rawUrl.trim()
        val rk = Regex("""[?&]resourcekey=([a-zA-Z0-9_-]{4,64})""", RegexOption.IGNORE_CASE)
            .find(trimmed)?.groupValues?.get(1)
        val rkParam = rk?.let { "&resourcekey=$it" }.orEmpty()

        if (authHeader.isNullOrBlank()) {
            val apiDriveMatch = Regex("""googleapis\.com/drive/v3/files/([a-zA-Z0-9_-]{12,80})""").find(trimmed)
            if (apiDriveMatch != null) {
                return "https://drive.usercontent.google.com/download?id=${apiDriveMatch.groupValues[1]}&export=download&confirm=t$rkParam"
            }
            val viewDriveMatch = Regex("""drive\.google\.com/(?:file/d/|open\?id=|uc\?(?:[^#]*&)id=)([a-zA-Z0-9_-]{12,80})""").find(trimmed)
            if (viewDriveMatch != null) {
                return "https://drive.usercontent.google.com/download?id=${viewDriveMatch.groupValues[1]}&export=download&confirm=t$rkParam"
            }
        } else {
            val apiDriveMatch = Regex("""googleapis\.com/drive/v3/files/([a-zA-Z0-9_-]{12,80})""").find(trimmed)
            if (apiDriveMatch != null && !trimmed.contains("supportsAllDrives=", ignoreCase = true)) {
                val sep = if (trimmed.contains('?')) '&' else '?'
                return "${trimmed}${sep}supportsAllDrives=true"
            }
        }
        return trimmed
    }

    fun extractArchiveIdentifierFromUrl(url: String): String? {
        val match = Regex("""https://archive\.org/(?:download|details)/([^/?#]+)""", RegexOption.IGNORE_CASE).find(url)
        return match?.groupValues?.get(1)?.takeIf { it.isNotBlank() }
    }

    suspend fun loadOnlinePageBitmap(
        index: OnlineStreamIndex,
        pageIndex: Int,
        targetWidthPx: Int = 1320
    ): Bitmap? = withContext(Dispatchers.IO) {
        val cacheKey = "${index.hashCode()}|$pageIndex|$targetWidthPx"
        streamCache.get(cacheKey)?.takeIf { !it.isRecycled }?.let { return@withContext it }

        val bytes: ByteArray = when (index) {
            is OnlineStreamIndex.RangeZip -> {
                val entry = index.entries.getOrNull(pageIndex) ?: return@withContext null
                fetchZipEntryBytes(index.url, index.authHeader, entry) ?: return@withContext null
            }

            is OnlineStreamIndex.ArchivePageUrls -> {
                val pageUrl = index.pageUrls.getOrNull(pageIndex) ?: return@withContext null
                fetchRawUrlBytes(pageUrl, null) ?: return@withContext null
            }
        }

        val bitmap = decodeDownsampledBytes(bytes, targetWidthPx)
        if (bitmap != null) {
            streamCache.put(cacheKey, bitmap)
        }
        bitmap
    }

    /**
     * Silently extracts a cover Bitmap directly from pages 1..[maxPagesToTry] of a remote CBZ/ZIP
     * archive using HTTP Range requests (never downloading the entire archive).
     */
    suspend fun extractRemoteCoverBitmap(
        archiveUrl: String,
        authHeader: String? = null,
        maxPagesToTry: Int = 5,
        targetWidthPx: Int = 460,
        refreshAuthHeader: (suspend () -> String?)? = null
    ): Bitmap? = withContext(Dispatchers.IO) {
        if (!NetworkModule.isSafeHttpsUrl(archiveUrl)) return@withContext null
        val rangeZip = runCatching {
            indexRemoteZipWithFallback(archiveUrl, authHeader, refreshAuthHeader)
        }.getOrNull() ?: return@withContext null
        val candidates = rangeZip.entries.take(maxPagesToTry.coerceIn(1, 5))
        for (entry in candidates) {
            val bytes = runCatching {
                fetchZipEntryBytes(rangeZip.url, rangeZip.authHeader, entry)
            }.getOrNull() ?: continue
            val bitmap = decodeDownsampledBytes(bytes, targetWidthPx)
            if (bitmap != null && bitmap.width >= 32 && bitmap.height >= 32) {
                return@withContext bitmap
            }
            bitmap?.recycle()
        }
        null
    }

    fun clearCache() {
        streamCache.evictAll()
    }

    private suspend fun indexRemoteZipWithFallback(
        url: String,
        authHeader: String?,
        refreshAuthHeader: (suspend () -> String?)?
    ): OnlineStreamIndex.RangeZip? {
        val (firstZip, statusCode) = indexRemoteZipViaRangeWithStatus(url, authHeader)
        if (firstZip != null) return firstZip

        if ((statusCode == 401 || statusCode == 403) && refreshAuthHeader != null) {
            val refreshed = runCatching { refreshAuthHeader() }.getOrNull()?.takeIf { it.isNotBlank() }
            if (refreshed != null && refreshed != authHeader) {
                val retryUrl = normalizeDirectDownloadUrl(url, refreshed)
                val (retryZip, _) = indexRemoteZipViaRangeWithStatus(retryUrl, refreshed)
                if (retryZip != null) return retryZip
            }
        }

        val publicFallback = normalizeDirectDownloadUrl(url, null)
        if (publicFallback != url && NetworkModule.isSafeHttpsUrl(publicFallback)) {
            val (pubZip, _) = indexRemoteZipViaRangeWithStatus(publicFallback, null)
            if (pubZip != null) return pubZip
        }
        return null
    }

    private fun indexRemoteZipViaRange(url: String, authHeader: String?): OnlineStreamIndex.RangeZip? =
        indexRemoteZipViaRangeWithStatus(url, authHeader).first

    private fun indexRemoteZipViaRangeWithStatus(
        url: String,
        authHeader: String?
    ): Pair<OnlineStreamIndex.RangeZip?, Int> {
        // 1. Determine total content length via HEAD or tiny 1-byte Range request
        val probeReq = Request.Builder()
            .url(url)
            .header("Range", "bytes=0-1")
            .apply { if (!authHeader.isNullOrBlank()) header("Authorization", authHeader) }
            .build()

        val probeResult: Pair<Long, Int> = NetworkModule.okHttpClient.newCall(probeReq).execute().use { resp ->
            val contentType = resp.header("Content-Type").orEmpty().lowercase()
            if (contentType.contains("text/html")) return null to 403
            if (resp.code != 206) return null to resp.code
            val contentRange = resp.header("Content-Range") ?: return null to resp.code
            // Format: bytes 0-1/12345678
            val len = contentRange.substringAfter('/', "").toLongOrNull() ?: return null to resp.code
            len to resp.code
        }
        val totalLength = probeResult.first

        if (totalLength < 22L) return null to 200

        // 2. Fetch last 65 KB to locate ZIP End of Central Directory (EOCD)
        val tailSize = minOf(totalLength, 65_557L)
        val tailStart = totalLength - tailSize
        val tailBytes = fetchByteRange(url, authHeader, tailStart, totalLength - 1) ?: return null to 403

        val eocdPos = findEocdOffset(tailBytes)
        if (eocdPos < 0) return null to 200

        val eocdBuf = ByteBuffer.wrap(tailBytes, eocdPos, tailBytes.size - eocdPos)
            .order(ByteOrder.LITTLE_ENDIAN)
        val cdSize = eocdBuf.getInt(12).toLong() and 0xFFFFFFFFL
        val cdOffset = eocdBuf.getInt(16).toLong() and 0xFFFFFFFFL
        if (cdSize <= 0L || cdSize > 16L * 1024L * 1024L || cdOffset + cdSize > totalLength) return null to 200

        // 3. Fetch Central Directory (reuse tailBytes if already inside tail, else fetch exact range)
        val cdBytes = if (cdOffset >= tailStart) {
            val relStart = (cdOffset - tailStart).toInt()
            tailBytes.copyOfRange(relStart, (relStart + cdSize.toInt()).coerceAtMost(tailBytes.size))
        } else {
            fetchByteRange(url, authHeader, cdOffset, cdOffset + cdSize - 1) ?: return null to 403
        }

        val entries = parseCentralDirectory(cdBytes)
            .filter { isSupportedImageEntry(it.name) && it.compressedSize > 0L && it.compressedSize < 25L * 1024L * 1024L }
            .sortedWith { a, b -> NaturalOrderComparator.compare(a.name, b.name) }

        return if (entries.isNotEmpty()) {
            OnlineStreamIndex.RangeZip(url = url, authHeader = authHeader, entries = entries) to 200
        } else null to 200
    }

    private fun fetchZipEntryBytes(
        url: String,
        authHeader: String?,
        entry: RemoteZipPageEntry
    ): ByteArray? {
        // Local file header is 30 bytes + filename + extra field; grab generous 256-byte header padding
        val endByte = entry.localHeaderOffset + 30L + entry.name.toByteArray(Charsets.UTF_8).size + 512L + entry.compressedSize
        val chunk = fetchByteRange(url, authHeader, entry.localHeaderOffset, endByte) ?: return null
        if (chunk.size < 30) return null

        val buf = ByteBuffer.wrap(chunk).order(ByteOrder.LITTLE_ENDIAN)
        if (buf.getInt(0) != 0x04034B50) return null
        val nameLen = buf.getShort(26).toInt() and 0xFFFF
        val extraLen = buf.getShort(28).toInt() and 0xFFFF
        val dataStart = 30 + nameLen + extraLen
        val compSize = entry.compressedSize.toInt()

        val actualChunk = if (dataStart + compSize > chunk.size) {
            // Re-fetch exact data slice if extra field was unusually large
            val exactStart = entry.localHeaderOffset + dataStart
            fetchByteRange(url, authHeader, exactStart, exactStart + compSize - 1) ?: return null
        } else {
            chunk.copyOfRange(dataStart, dataStart + compSize)
        }

        return when (entry.compressionMethod) {
            0 -> actualChunk // STORED
            8 -> inflateRawDeflate(actualChunk) // DEFLATED
            else -> null
        }
    }

    private fun inflateRawDeflate(compressed: ByteArray): ByteArray? {
        val inflater = Inflater(true)
        return try {
            inflater.setInput(compressed)
            val output = ByteArrayOutputStream(compressed.size * 2)
            val buffer = ByteArray(16 * 1024)
            while (!inflater.finished()) {
                val count = inflater.inflate(buffer)
                if (count == 0) {
                    if (inflater.needsInput() || inflater.needsDictionary()) break
                } else {
                    output.write(buffer, 0, count)
                }
            }
            output.toByteArray()
        } catch (_: Throwable) {
            null
        } finally {
            inflater.end()
        }
    }

    private fun findEocdOffset(bytes: ByteArray): Int {
        // EOCD signature: 0x06054b50 -> 50 4B 05 06
        for (i in (bytes.size - 22) downTo 0) {
            if (bytes[i] == 0x50.toByte() &&
                bytes[i + 1] == 0x4B.toByte() &&
                bytes[i + 2] == 0x05.toByte() &&
                bytes[i + 3] == 0x06.toByte()
            ) {
                return i
            }
        }
        return -1
    }

    private fun parseCentralDirectory(cdBytes: ByteArray): List<RemoteZipPageEntry> {
        val entries = mutableListOf<RemoteZipPageEntry>()
        val buf = ByteBuffer.wrap(cdBytes).order(ByteOrder.LITTLE_ENDIAN)
        var pos = 0
        while (pos + 46 <= cdBytes.size) {
            if (buf.getInt(pos) != 0x02014B50) break
            val method = buf.getShort(pos + 10).toInt() and 0xFFFF
            val compSize = buf.getInt(pos + 20).toLong() and 0xFFFFFFFFL
            val uncompSize = buf.getInt(pos + 24).toLong() and 0xFFFFFFFFL
            val nameLen = buf.getShort(pos + 28).toInt() and 0xFFFF
            val extraLen = buf.getShort(pos + 30).toInt() and 0xFFFF
            val commentLen = buf.getShort(pos + 32).toInt() and 0xFFFF
            val localOffset = buf.getInt(pos + 42).toLong() and 0xFFFFFFFFL

            if (pos + 46 + nameLen > cdBytes.size) break
            val name = String(cdBytes, pos + 46, nameLen, Charsets.UTF_8)
            entries.add(
                RemoteZipPageEntry(
                    name = name,
                    compressionMethod = method,
                    compressedSize = compSize,
                    uncompressedSize = uncompSize,
                    localHeaderOffset = localOffset
                )
            )
            pos += 46 + nameLen + extraLen + commentLen
        }
        return entries
    }

    private fun probeArchivePageCount(identifier: String, fallbackHint: Int): Int {
        // Verify page 0 responds with an image
        val firstUrl = "https://archive.org/download/$identifier/page/n0_w800.jpg"
        val ok = runCatching {
            val req = Request.Builder().url(firstUrl).head().build()
            NetworkModule.okHttpClient.newCall(req).execute().use { it.isSuccessful }
        }.getOrDefault(false)
        if (!ok) return 0
        // Binary search up to 240 pages via lightweight HEAD requests to determine page count fast
        var low = 1
        var high = maxOf(fallbackHint, 48).coerceAtMost(240)
        while (low < high) {
            val mid = (low + high + 1) / 2
            val exists = runCatching {
                val req = Request.Builder()
                    .url("https://archive.org/download/$identifier/page/n${mid}_w800.jpg")
                    .head()
                    .build()
                NetworkModule.okHttpClient.newCall(req).execute().use { it.isSuccessful }
            }.getOrDefault(false)
            if (exists) low = mid else high = mid - 1
        }
        return low + 1
    }

    private fun fetchByteRange(url: String, authHeader: String?, start: Long, end: Long): ByteArray? {
        val req = Request.Builder()
            .url(url)
            .header("Range", "bytes=$start-$end")
            .apply { if (!authHeader.isNullOrBlank()) header("Authorization", authHeader) }
            .build()
        return NetworkModule.okHttpClient.newCall(req).execute().use { resp ->
            if (!resp.isSuccessful) return null
            resp.body?.bytes()
        }
    }

    private fun fetchRawUrlBytes(url: String, authHeader: String?): ByteArray? {
        if (!NetworkModule.isSafeHttpsUrl(url)) return null
        val req = Request.Builder()
            .url(url)
            .apply { if (!authHeader.isNullOrBlank()) header("Authorization", authHeader) }
            .build()
        return NetworkModule.okHttpClient.newCall(req).execute().use { resp ->
            if (!resp.isSuccessful) return null
            resp.body?.bytes()
        }
    }

    private fun decodeDownsampledBytes(bytes: ByteArray, targetWidthPx: Int): Bitmap? {
        return try {
            val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            BitmapFactory.decodeByteArray(bytes, 0, bytes.size, bounds)
            var sample = 1
            if (bounds.outWidth > 0 && targetWidthPx > 0) {
                while (bounds.outWidth / (sample * 2) >= targetWidthPx) {
                    sample *= 2
                }
            }
            val opts = BitmapFactory.Options().apply {
                inSampleSize = sample.coerceAtLeast(1)
                inPreferredConfig = Bitmap.Config.RGB_565
            }
            BitmapFactory.decodeByteArray(bytes, 0, bytes.size, opts)
        } catch (_: Throwable) {
            null
        }
    }

    private fun isSupportedImageEntry(name: String): Boolean {
        val normalized = name.replace('\\', '/')
        if (normalized.endsWith("/") || normalized.contains("__MACOSX/") || normalized.substringAfterLast('/').startsWith(".")) {
            return false
        }
        val ext = normalized.substringAfterLast('.', "").lowercase()
        return ext in imageExtensions
    }
}
