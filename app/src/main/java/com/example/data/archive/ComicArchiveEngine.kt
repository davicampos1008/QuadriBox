package com.example.data.archive

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.pdf.PdfRenderer
import android.os.ParcelFileDescriptor
import android.util.LruCache
import com.github.junrar.Archive
import com.github.junrar.rarfile.FileHeader
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.security.MessageDigest
import java.util.UUID
import java.util.zip.ZipFile

enum class DetectedArchiveFormat {
    ZIP_CBZ,
    RAR4_CBR,
    PDF,
    MOBI,
    EPUB,
    RAR5_UNSUPPORTED,
    UNKNOWN
}

data class IndexedComicArchive(
    val format: DetectedArchiveFormat,
    val pageEntries: List<String>,
    val extractedCbrDir: File? = null
)

class ComicArchiveException(message: String) : Exception(message)

class ComicArchiveEngine(private val context: Context) {

    private val imageExtensions = setOf("jpg", "jpeg", "png", "webp", "bmp", "gif")

    private val bitmapCache: LruCache<String, Bitmap> by lazy {
        val maxMemoryKb = (Runtime.getRuntime().maxMemory() / 1024L).toInt()
        val cacheSizeKb = (maxMemoryKb / 5).coerceIn(16 * 1024, 96 * 1024)
        object : LruCache<String, Bitmap>(cacheSizeKb) {
            override fun sizeOf(key: String, bitmap: Bitmap): Int = bitmap.byteCount / 1024
        }
    }

    private val archiveIndexCache = object : LruCache<String, IndexedComicArchive>(12) {}

    val comicsDir: File
        get() = File(context.filesDir, "comics").apply { mkdirs() }

    val coversDir: File
        get() = File(context.filesDir, "covers").apply { mkdirs() }

    val unpackStagingDir: File
        get() = File(context.cacheDir, "unpack_staging").apply { mkdirs() }

    val onlineStreamCacheDir: File
        get() = File(context.cacheDir, "online_stream_cache").apply { mkdirs() }

    private val cbrCacheRoot: File
        get() = File(context.cacheDir, "cbr_pages").apply { mkdirs() }

    private val pdfRenderLock = Any()
    private val zipSessionLock = Any()

    // Persistent open handles for the active offline comic so flipping pages never re-opens ZIP/PDF headers
    private var openZipPath: String? = null
    private var openZipFile: ZipFile? = null

    private var openPdfPath: String? = null
    private var openPdfDescriptor: ParcelFileDescriptor? = null
    private var openPdfRenderer: PdfRenderer? = null

    fun closeActiveSession() {
        synchronized(zipSessionLock) {
            runCatching { openZipFile?.close() }
            openZipFile = null
            openZipPath = null
        }
        synchronized(pdfRenderLock) {
            runCatching { openPdfRenderer?.close() }
            runCatching { openPdfDescriptor?.close() }
            openPdfRenderer = null
            openPdfDescriptor = null
            openPdfPath = null
        }
    }

    fun clearOnlineStreamCache() {
        val streamRootPath = runCatching { onlineStreamCacheDir.canonicalPath }.getOrNull()
        if (streamRootPath != null) {
            synchronized(zipSessionLock) {
                if (openZipPath?.startsWith(streamRootPath) == true) {
                    runCatching { openZipFile?.close() }
                    openZipFile = null
                    openZipPath = null
                }
            }
            synchronized(pdfRenderLock) {
                if (openPdfPath?.startsWith(streamRootPath) == true) {
                    runCatching { openPdfRenderer?.close() }
                    runCatching { openPdfDescriptor?.close() }
                    openPdfRenderer = null
                    openPdfDescriptor = null
                    openPdfPath = null
                }
            }
        }
        runCatching {
            onlineStreamCacheDir.listFiles()?.forEach { child ->
                child.deleteRecursively()
            }
        }
    }

    /**
     * Synchronous zero-latency memory cache lookup used by Compose pages to render
     * already-decoded/prefetched offline pages on the very first frame without any spinner.
     */
    fun getCachedPageBitmap(file: File, pageIndex: Int, targetWidthPx: Int): Bitmap? {
        val exactKey = buildCacheKey(file, pageIndex, targetWidthPx)
        return bitmapCache.get(exactKey)?.takeIf { !it.isRecycled }
    }

    fun detectArchiveFormat(file: File): DetectedArchiveFormat {
        if (!file.exists() || file.length() < 4L) return DetectedArchiveFormat.UNKNOWN
        val header = ByteArray(16)
        val read = FileInputStream(file).use { it.read(header) }
        if (read < 4) return DetectedArchiveFormat.UNKNOWN

        // PDF signature: %PDF- (allow optional UTF-8 BOM or leading whitespace within first 16 bytes)
        for (offset in 0..(read - 5).coerceAtLeast(0)) {
            if (offset + 4 < read &&
                header[offset] == 0x25.toByte() &&     // '%'
                header[offset + 1] == 0x50.toByte() && // 'P'
                header[offset + 2] == 0x44.toByte() && // 'D'
                header[offset + 3] == 0x46.toByte() && // 'F'
                header[offset + 4] == 0x2D.toByte()    // '-'
            ) {
                return DetectedArchiveFormat.PDF
            }
        }

        // ZIP signature: PK\x03\x04 or PK\x05\x06 or PK\x07\x08 (also check if it is an EPUB)
        if (header[0] == 0x50.toByte() && header[1] == 0x4B.toByte()) {
            return if (MobiEpubParser.isEpubArchive(file)) {
                DetectedArchiveFormat.EPUB
            } else {
                DetectedArchiveFormat.ZIP_CBZ
            }
        }
        // RAR signature: Rar!\x1a\x07
        if (read >= 7 &&
            header[0] == 0x52.toByte() &&
            header[1] == 0x61.toByte() &&
            header[2] == 0x72.toByte() &&
            header[3] == 0x21.toByte() &&
            header[4] == 0x1A.toByte() &&
            header[5] == 0x07.toByte()
        ) {
            return if (read >= 8 && header[6] == 0x01.toByte() && header[7] == 0x00.toByte()) {
                DetectedArchiveFormat.RAR5_UNSUPPORTED
            } else {
                DetectedArchiveFormat.RAR4_CBR
            }
        }
        // MOBI / PRC / AZW PalmDB signature at offset 60
        if (MobiEpubParser.isMobiHeader(file)) {
            return DetectedArchiveFormat.MOBI
        }
        return DetectedArchiveFormat.UNKNOWN
    }

    suspend fun indexArchive(file: File): IndexedComicArchive = withContext(Dispatchers.IO) {
        if (!file.exists()) {
            throw ComicArchiveException("Arquivo offline não encontrado no dispositivo.")
        }
        val indexCacheKey = "${file.absolutePath}|${file.lastModified()}|${file.length()}"
        archiveIndexCache.get(indexCacheKey)?.let { cached ->
            val dirOk = cached.extractedCbrDir == null || cached.extractedCbrDir.exists()
            if (dirOk && cached.pageEntries.isNotEmpty()) {
                return@withContext cached
            }
        }

        val indexed = when (val detected = detectArchiveFormat(file)) {
            DetectedArchiveFormat.ZIP_CBZ -> {
                val pages = mutableListOf<String>()
                synchronized(zipSessionLock) {
                    val zip = getOrOpenZipLocked(file)
                    val entries = zip.entries()
                    while (entries.hasMoreElements()) {
                        val entry = entries.nextElement()
                        if (!entry.isDirectory && isSupportedImageEntry(entry.name)) {
                            pages.add(entry.name)
                        }
                    }
                }
                if (pages.isEmpty()) {
                    throw ComicArchiveException("Nenhuma página de imagem encontrada neste arquivo CBZ.")
                }
                pages.sortWith(NaturalOrderComparator)
                IndexedComicArchive(format = detected, pageEntries = pages)
            }

            DetectedArchiveFormat.RAR4_CBR -> {
                val extractDir = getOrExtractCbrDir(file)
                val pages = extractDir.listFiles()
                    ?.filter { it.isFile && isSupportedImageEntry(it.name) }
                    ?.map { it.name }
                    ?.sortedWith(NaturalOrderComparator)
                    ?: emptyList()
                if (pages.isEmpty()) {
                    throw ComicArchiveException("Nenhuma página de imagem encontrada neste arquivo CBR.")
                }
                IndexedComicArchive(
                    format = detected,
                    pageEntries = pages,
                    extractedCbrDir = extractDir
                )
            }

            DetectedArchiveFormat.PDF -> {
                val pageCount = synchronized(pdfRenderLock) {
                    try {
                        getOrOpenPdfRendererLocked(file).pageCount
                    } catch (sec: SecurityException) {
                        throw ComicArchiveException("Este PDF está protegido por senha e não pôde ser aberto.")
                    } catch (_: Throwable) {
                        throw ComicArchiveException("Não foi possível ler este arquivo PDF. Ele pode estar corrompido.")
                    }
                }
                if (pageCount <= 0) {
                    throw ComicArchiveException("Nenhuma página encontrada neste arquivo PDF.")
                }
                IndexedComicArchive(
                    format = detected,
                    pageEntries = List(pageCount) { idx -> idx.toString() }
                )
            }

            DetectedArchiveFormat.MOBI -> {
                val targetDir = File(cbrCacheRoot, "mobi_${sha256Short(file.absolutePath)}")
                val pages = MobiEpubParser.extractMobiToDir(file, targetDir)
                IndexedComicArchive(
                    format = detected,
                    pageEntries = pages,
                    extractedCbrDir = targetDir
                )
            }

            DetectedArchiveFormat.EPUB -> {
                val targetDir = File(cbrCacheRoot, "epub_${sha256Short(file.absolutePath)}")
                val pages = MobiEpubParser.extractEpubToDir(file, targetDir)
                IndexedComicArchive(
                    format = detected,
                    pageEntries = pages,
                    extractedCbrDir = targetDir
                )
            }

            DetectedArchiveFormat.RAR5_UNSUPPORTED -> {
                throw ComicArchiveException(
                    "Este arquivo CBR/RAR usa compressão RAR5. Converta para CBZ, CBR (RAR4), PDF ou MOBI para leitura."
                )
            }

            DetectedArchiveFormat.UNKNOWN -> {
                throw ComicArchiveException(
                    "Formato inválido. Escolha um arquivo .CBZ, .CBR, .PDF, .MOBI, .EPUB, .ZIP ou .RAR válido."
                )
            }
        }
        archiveIndexCache.put(indexCacheKey, indexed)
        indexed
    }

    suspend fun extractCoverImage(file: File): Pair<String?, Int> = withContext(Dispatchers.IO) {
        val detected = detectArchiveFormat(file)
        if (detected == DetectedArchiveFormat.RAR4_CBR) {
            val targetDir = File(cbrCacheRoot, sha256Short(file.absolutePath))
            val marker = File(targetDir, ".extracted_ok")
            if (!marker.exists()) {
                // Fast cover-only extraction for freshly downloaded CBRs so downloads finish in < 200ms
                val fastResult = runCatching { extractFirstCbrCoverOnly(file) }.getOrNull()
                if (fastResult != null) return@withContext fastResult
            }
        }
        val indexed = indexArchive(file)
        if (indexed.pageEntries.isEmpty()) return@withContext Pair(null, 0)

        var decodedBitmap: Bitmap? = null
        for (entry in indexed.pageEntries.take(5)) {
            val candidate = decodePageBitmapInternal(file, indexed, entry, targetWidthPx = 540)
            if (candidate != null && candidate.width >= 32 && candidate.height >= 32) {
                decodedBitmap = candidate
                break
            } else {
                candidate?.recycle()
            }
        }
        val bitmap = decodedBitmap ?: return@withContext Pair(null, indexed.pageEntries.size)

        val coverFile = File(coversDir, "cover_${UUID.randomUUID()}.jpg")
        FileOutputStream(coverFile).use { out ->
            bitmap.compress(Bitmap.CompressFormat.JPEG, 86, out)
        }
        bitmap.recycle()
        Pair(coverFile.absolutePath, indexed.pageEntries.size)
    }

    private fun extractFirstCbrCoverOnly(cbrFile: File): Pair<String?, Int> {
        val imageHeaders = mutableListOf<Pair<String, FileHeader>>()
        Archive(cbrFile).use { archive ->
            if (archive.isEncrypted) {
                throw ComicArchiveException("Arquivos CBR protegidos por senha não são suportados.")
            }
            var header: FileHeader? = archive.nextFileHeader()
            while (header != null) {
                val rawName = header.fileName.replace('\\', '/')
                if (!header.isDirectory && isSupportedImageEntry(rawName)) {
                    imageHeaders.add(rawName to header)
                }
                header = archive.nextFileHeader()
            }
            if (imageHeaders.isEmpty()) return Pair(null, 0)
            imageHeaders.sortWith { a, b -> NaturalOrderComparator.compare(a.first, b.first) }

            var decodedBitmap: Bitmap? = null
            for ((_, fh) in imageHeaders.take(3)) {
                val baos = java.io.ByteArrayOutputStream()
                runCatching { archive.extractFile(fh, baos) }
                val bytes = baos.toByteArray()
                if (bytes.isEmpty()) continue
                val boundsOpts = BitmapFactory.Options().apply { inJustDecodeBounds = true }
                BitmapFactory.decodeByteArray(bytes, 0, bytes.size, boundsOpts)
                val sampleSize = computeInSampleSize(boundsOpts.outWidth, boundsOpts.outHeight, 540)
                val decodeOpts = BitmapFactory.Options().apply {
                    inSampleSize = sampleSize
                    inPreferredConfig = Bitmap.Config.RGB_565
                }
                val candidate = BitmapFactory.decodeByteArray(bytes, 0, bytes.size, decodeOpts)
                if (candidate != null && candidate.width >= 32 && candidate.height >= 32) {
                    decodedBitmap = candidate
                    break
                } else {
                    candidate?.recycle()
                }
            }
            val bitmap = decodedBitmap ?: return Pair(null, imageHeaders.size)
            val coverFile = File(coversDir, "cover_${UUID.randomUUID()}.jpg")
            FileOutputStream(coverFile).use { out ->
                bitmap.compress(Bitmap.CompressFormat.JPEG, 86, out)
            }
            bitmap.recycle()
            return Pair(coverFile.absolutePath, imageHeaders.size)
        }
    }

    suspend fun loadPageBitmap(
        file: File,
        indexed: IndexedComicArchive,
        pageIndex: Int,
        targetWidthPx: Int = 1600
    ): Bitmap? {
        val entryName = indexed.pageEntries.getOrNull(pageIndex) ?: return null
        val cacheKey = buildCacheKey(file, pageIndex, targetWidthPx)
        bitmapCache.get(cacheKey)?.takeIf { !it.isRecycled }?.let { return it }

        return withContext(Dispatchers.IO) {
            bitmapCache.get(cacheKey)?.takeIf { !it.isRecycled }?.let { return@withContext it }
            val decoded = decodePageBitmapInternal(file, indexed, entryName, targetWidthPx)
            if (decoded != null) {
                bitmapCache.put(cacheKey, decoded)
            }
            decoded
        }
    }

    suspend fun loadThumbnailBitmap(
        file: File,
        indexed: IndexedComicArchive,
        pageIndex: Int
    ): Bitmap? = loadPageBitmap(file, indexed, pageIndex, targetWidthPx = 220)

    fun clearCbrCacheFor(file: File) {
        val hash = sha256Short(file.absolutePath)
        listOf(
            File(cbrCacheRoot, hash),
            File(cbrCacheRoot, "mobi_$hash"),
            File(cbrCacheRoot, "epub_$hash")
        ).forEach { dir ->
            if (dir.exists()) dir.deleteRecursively()
        }
    }

    fun getCbrCacheSizeBytes(): Long {
        if (!cbrCacheRoot.exists()) return 0L
        return cbrCacheRoot.walkTopDown().filter { it.isFile }.sumOf { it.length() }
    }

    fun clearAllCbrCache(): Long {
        val freed = getCbrCacheSizeBytes()
        if (cbrCacheRoot.exists()) {
            cbrCacheRoot.listFiles()?.forEach { it.deleteRecursively() }
        }
        clearMemoryCache()
        return freed
    }

    fun clearMemoryCache() {
        bitmapCache.evictAll()
        archiveIndexCache.evictAll()
        closeActiveSession()
    }

    private fun buildCacheKey(file: File, pageIndex: Int, targetWidthPx: Int): String =
        "${file.absolutePath}|$pageIndex|$targetWidthPx"

    private fun getOrOpenZipLocked(file: File): ZipFile {
        val path = file.absolutePath
        val existing = openZipFile
        if (existing != null && openZipPath == path) {
            return existing
        }
        runCatching { existing?.close() }
        val opened = ZipFile(file)
        openZipFile = opened
        openZipPath = path
        return opened
    }

    private fun getOrOpenPdfRendererLocked(file: File): PdfRenderer {
        val path = file.absolutePath
        val existingRenderer = openPdfRenderer
        if (existingRenderer != null && openPdfPath == path) {
            return existingRenderer
        }
        runCatching { existingRenderer?.close() }
        runCatching { openPdfDescriptor?.close() }
        openPdfRenderer = null
        openPdfDescriptor = null
        openPdfPath = null

        val pfd = ParcelFileDescriptor.open(file, ParcelFileDescriptor.MODE_READ_ONLY)
        return try {
            val renderer = PdfRenderer(pfd)
            openPdfDescriptor = pfd
            openPdfRenderer = renderer
            openPdfPath = path
            renderer
        } catch (t: Throwable) {
            runCatching { pfd.close() }
            throw t
        }
    }

    private fun getOrExtractCbrDir(cbrFile: File): File {
        val targetDir = File(cbrCacheRoot, sha256Short(cbrFile.absolutePath))
        val marker = File(targetDir, ".extracted_ok")
        if (marker.exists() && (targetDir.listFiles()?.size ?: 0) > 1) {
            return targetDir
        }
        if (targetDir.exists()) targetDir.deleteRecursively()
        targetDir.mkdirs()

        val canonicalRoot = targetDir.canonicalPath + File.separator
        val extractedNames = mutableListOf<Pair<String, FileHeader>>()

        Archive(cbrFile).use { archive ->
            if (archive.isEncrypted) {
                throw ComicArchiveException("Arquivos CBR protegidos por senha não são suportados.")
            }
            var header: FileHeader? = archive.nextFileHeader()
            while (header != null) {
                val rawName = header.fileName.replace('\\', '/')
                if (!header.isDirectory && isSupportedImageEntry(rawName)) {
                    extractedNames.add(rawName to header)
                }
                header = archive.nextFileHeader()
            }

            extractedNames.sortWith { a, b -> NaturalOrderComparator.compare(a.first, b.first) }

            extractedNames.forEachIndexed { index, (rawName, fileHeader) ->
                val ext = rawName.substringAfterLast('.', "jpg").lowercase()
                    .filter { it.isLetterOrDigit() }
                    .ifBlank { "jpg" }
                val safeFileName = String.format("page_%05d.%s", index + 1, ext)
                val destFile = File(targetDir, safeFileName)
                // Enforce strict path confinement (Zip-Slip / traversal defense)
                if (!destFile.canonicalPath.startsWith(canonicalRoot)) {
                    throw SecurityException("Tentativa de caminho inválido no arquivo CBR.")
                }
                FileOutputStream(destFile).use { output ->
                    archive.extractFile(fileHeader, output)
                }
            }
        }
        marker.writeText("ok")
        return targetDir
    }

    private fun decodePageBitmapInternal(
        file: File,
        indexed: IndexedComicArchive,
        entryName: String,
        targetWidthPx: Int
    ): Bitmap? {
        return try {
            when (indexed.format) {
                DetectedArchiveFormat.ZIP_CBZ -> {
                    // Single-pass extraction from persistent open ZipFile (avoids re-parsing ZIP & double DEFLATE decompression)
                    val entryBytes = synchronized(zipSessionLock) {
                        val zip = getOrOpenZipLocked(file)
                        val entry = zip.getEntry(entryName) ?: return null
                        zip.getInputStream(entry).use { it.readBytes() }
                    }
                    if (entryBytes.isEmpty()) return null
                    val boundsOpts = BitmapFactory.Options().apply { inJustDecodeBounds = true }
                    BitmapFactory.decodeByteArray(entryBytes, 0, entryBytes.size, boundsOpts)
                    val sampleSize = computeInSampleSize(boundsOpts.outWidth, boundsOpts.outHeight, targetWidthPx)

                    val decodeOpts = BitmapFactory.Options().apply {
                        inSampleSize = sampleSize
                        inPreferredConfig = Bitmap.Config.RGB_565
                    }
                    BitmapFactory.decodeByteArray(entryBytes, 0, entryBytes.size, decodeOpts)
                }

                DetectedArchiveFormat.RAR4_CBR -> {
                    val dir = indexed.extractedCbrDir ?: return null
                    val pageFile = File(dir, entryName)
                    if (!pageFile.canonicalPath.startsWith(dir.canonicalPath + File.separator)) {
                        return null
                    }
                    if (!pageFile.exists()) return null

                    val boundsOpts = BitmapFactory.Options().apply { inJustDecodeBounds = true }
                    BitmapFactory.decodeFile(pageFile.absolutePath, boundsOpts)
                    val sampleSize = computeInSampleSize(boundsOpts.outWidth, boundsOpts.outHeight, targetWidthPx)

                    val decodeOpts = BitmapFactory.Options().apply {
                        inSampleSize = sampleSize
                        inPreferredConfig = Bitmap.Config.RGB_565
                    }
                    BitmapFactory.decodeFile(pageFile.absolutePath, decodeOpts)
                }

                DetectedArchiveFormat.PDF -> {
                    val pageIdx = entryName.toIntOrNull() ?: return null
                    renderPdfPage(file, pageIdx, targetWidthPx)
                }

                DetectedArchiveFormat.MOBI, DetectedArchiveFormat.EPUB -> {
                    val dir = indexed.extractedCbrDir ?: return null
                    MobiEpubParser.decodeExtractedEntry(dir, entryName, targetWidthPx)
                }

                else -> null
            }
        } catch (_: Throwable) {
            null
        }
    }

    private fun renderPdfPage(file: File, pageIndex: Int, targetWidthPx: Int): Bitmap? {
        return synchronized(pdfRenderLock) {
            val renderer = getOrOpenPdfRendererLocked(file)
            if (pageIndex !in 0 until renderer.pageCount) return@synchronized null
            renderer.openPage(pageIndex).use { page ->
                val srcWidth = page.width.coerceAtLeast(1)
                val srcHeight = page.height.coerceAtLeast(1)
                val desiredWidth = targetWidthPx.coerceIn(180, 2000)
                val scale = desiredWidth.toFloat() / srcWidth.toFloat()
                val bmpWidth = (srcWidth * scale).toInt().coerceAtLeast(1)
                val bmpHeight = (srcHeight * scale).toInt().coerceIn(1, 3800)

                val bitmap = Bitmap.createBitmap(bmpWidth, bmpHeight, Bitmap.Config.ARGB_8888)
                val canvas = Canvas(bitmap)
                canvas.drawColor(Color.WHITE)
                page.render(bitmap, null, null, PdfRenderer.Page.RENDER_MODE_FOR_DISPLAY)
                bitmap
            }
        }
    }

    private fun computeInSampleSize(width: Int, height: Int, targetWidth: Int): Int {
        if (width <= 0 || height <= 0 || targetWidth <= 0) return 1
        var inSampleSize = 1
        while (width / (inSampleSize * 2) >= targetWidth) {
            inSampleSize *= 2
        }
        return inSampleSize.coerceAtLeast(1)
    }

    private fun isSupportedImageEntry(name: String): Boolean {
        val normalized = name.replace('\\', '/')
        if (normalized.contains("__MACOSX/") || normalized.substringAfterLast('/').startsWith(".")) {
            return false
        }
        val ext = normalized.substringAfterLast('.', "").lowercase()
        return ext in imageExtensions
    }

    private fun sha256Short(input: String): String {
        val digest = MessageDigest.getInstance("SHA-256").digest(input.toByteArray())
        return digest.take(10).joinToString("") { "%02x".format(it) }
    }
}
