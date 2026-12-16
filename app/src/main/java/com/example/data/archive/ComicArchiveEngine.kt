package com.example.data.archive

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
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
        val cacheSizeKb = (maxMemoryKb / 8).coerceIn(8 * 1024, 48 * 1024)
        object : LruCache<String, Bitmap>(cacheSizeKb) {
            override fun sizeOf(key: String, bitmap: Bitmap): Int = bitmap.byteCount / 1024
        }
    }

    val comicsDir: File
        get() = File(context.filesDir, "comics").apply { mkdirs() }

    val coversDir: File
        get() = File(context.filesDir, "covers").apply { mkdirs() }

    private val cbrCacheRoot: File
        get() = File(context.cacheDir, "cbr_pages").apply { mkdirs() }

    fun detectArchiveFormat(file: File): DetectedArchiveFormat {
        if (!file.exists() || file.length() < 4L) return DetectedArchiveFormat.UNKNOWN
        val header = ByteArray(8)
        val read = FileInputStream(file).use { it.read(header) }
        if (read < 4) return DetectedArchiveFormat.UNKNOWN

        // ZIP signature: PK\x03\x04 or PK\x05\x06 or PK\x07\x08
        if (header[0] == 0x50.toByte() && header[1] == 0x4B.toByte()) {
            return DetectedArchiveFormat.ZIP_CBZ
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
        return DetectedArchiveFormat.UNKNOWN
    }

    suspend fun indexArchive(file: File): IndexedComicArchive = withContext(Dispatchers.IO) {
        if (!file.exists()) {
            throw ComicArchiveException("Arquivo offline não encontrado no dispositivo.")
        }
        when (val detected = detectArchiveFormat(file)) {
            DetectedArchiveFormat.ZIP_CBZ -> {
                val pages = mutableListOf<String>()
                ZipFile(file).use { zip ->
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

            DetectedArchiveFormat.RAR5_UNSUPPORTED -> {
                throw ComicArchiveException(
                    "Este arquivo CBR usa compressão RAR5. Converta para CBZ ou RAR4 para leitura offline."
                )
            }

            DetectedArchiveFormat.UNKNOWN -> {
                throw ComicArchiveException(
                    "Formato inválido. Escolha um arquivo .CBZ (ZIP) ou .CBR (RAR) válido."
                )
            }
        }
    }

    suspend fun extractCoverImage(file: File): Pair<String?, Int> = withContext(Dispatchers.IO) {
        val indexed = indexArchive(file)
        val firstEntry = indexed.pageEntries.firstOrNull() ?: return@withContext Pair(null, 0)
        val bitmap = decodePageBitmapInternal(file, indexed, firstEntry, targetWidthPx = 540)
            ?: return@withContext Pair(null, indexed.pageEntries.size)

        val coverFile = File(coversDir, "cover_${UUID.randomUUID()}.jpg")
        FileOutputStream(coverFile).use { out ->
            bitmap.compress(Bitmap.CompressFormat.JPEG, 86, out)
        }
        bitmap.recycle()
        Pair(coverFile.absolutePath, indexed.pageEntries.size)
    }

    suspend fun loadPageBitmap(
        file: File,
        indexed: IndexedComicArchive,
        pageIndex: Int,
        targetWidthPx: Int = 1440
    ): Bitmap? = withContext(Dispatchers.IO) {
        val entryName = indexed.pageEntries.getOrNull(pageIndex) ?: return@withContext null
        val cacheKey = "${file.absolutePath}|$pageIndex|$targetWidthPx"
        bitmapCache.get(cacheKey)?.takeIf { !it.isRecycled }?.let { return@withContext it }

        val decoded = decodePageBitmapInternal(file, indexed, entryName, targetWidthPx)
        if (decoded != null) {
            bitmapCache.put(cacheKey, decoded)
        }
        decoded
    }

    suspend fun loadThumbnailBitmap(
        file: File,
        indexed: IndexedComicArchive,
        pageIndex: Int
    ): Bitmap? = loadPageBitmap(file, indexed, pageIndex, targetWidthPx = 220)

    fun clearCbrCacheFor(file: File) {
        val keyDir = File(cbrCacheRoot, sha256Short(file.absolutePath))
        if (keyDir.exists()) {
            keyDir.deleteRecursively()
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
                    ZipFile(file).use { zip ->
                        val entry = zip.getEntry(entryName) ?: return null
                        val boundsOpts = BitmapFactory.Options().apply { inJustDecodeBounds = true }
                        zip.getInputStream(entry).use { BitmapFactory.decodeStream(it, null, boundsOpts) }
                        val sampleSize = computeInSampleSize(boundsOpts.outWidth, boundsOpts.outHeight, targetWidthPx)

                        val decodeOpts = BitmapFactory.Options().apply {
                            inSampleSize = sampleSize
                            inPreferredConfig = Bitmap.Config.RGB_565
                        }
                        zip.getInputStream(entry).use { BitmapFactory.decodeStream(it, null, decodeOpts) }
                    }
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

                else -> null
            }
        } catch (_: Throwable) {
            null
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
