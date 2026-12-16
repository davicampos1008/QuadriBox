package com.example.data.archive

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Typeface
import android.text.Layout
import android.text.StaticLayout
import android.text.TextPaint
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.io.RandomAccessFile
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.zip.ZipFile

/**
 * Pure-Kotlin reader for .MOBI / .PRC / .AZW and .EPUB files.
 * - For comic/manga MOBIs and EPUBs, extracts embedded high-res JPEG/PNG/GIF/WEBP page images.
 * - For text-based MOBIs (PalmDOC LZ77) and EPUBs (XHTML), extracts clean text and paginates
 *   into crisp, high-contrast rendered pages compatible with QuadriBox's comic reader.
 */
object MobiEpubParser {

    private val imageExtensions = setOf("jpg", "jpeg", "png", "webp", "bmp", "gif")
    private val htmlTagRegex = Regex("""<[^>]+>""")
    private val scriptStyleRegex = Regex("""<(script|style)[^>]*>.*?</\1>""", setOf(RegexOption.IGNORE_CASE, RegexOption.DOT_MATCHES_ALL))
    private val blockBreakRegex = Regex("""</?(p|div|br|h[1-6]|li|tr|blockquote)[^>]*>""", RegexOption.IGNORE_CASE)
    private val multiBlankLineRegex = Regex("""\n{3,}""")

    fun isMobiHeader(file: File): Boolean {
        if (!file.exists() || file.length() < 68L) return false
        return runCatching {
            val header = ByteArray(68)
            FileInputStream(file).use { input ->
                if (input.read(header) < 68) return@runCatching false
            }
            val magic = String(header, 60, 8, Charsets.US_ASCII)
            magic == "BOOKMOBI" || magic == "TEXtREAd"
        }.getOrDefault(false)
    }

    fun isEpubArchive(file: File): Boolean {
        if (!file.exists() || file.length() < 30L) return false
        return runCatching {
            ZipFile(file).use { zip ->
                val mimeEntry = zip.getEntry("mimetype")
                if (mimeEntry != null) {
                    val mime = zip.getInputStream(mimeEntry).bufferedReader().use { it.readText().trim() }
                    if (mime.equals("application/epub+zip", ignoreCase = true)) return@use true
                }
                zip.getEntry("META-INF/container.xml") != null
            }
        }.getOrDefault(false)
    }

    /**
     * Extracts MOBI pages into [targetDir]:
     * - Returns either extracted image file names (comic MOBI) or `"text_page_00001.txt"` markers.
     */
    fun extractMobiToDir(mobiFile: File, targetDir: File): List<String> {
        val marker = File(targetDir, ".mobi_ok")
        if (marker.exists()) {
            val existing = targetDir.listFiles()
                ?.filter { it.isFile && !it.name.startsWith(".") }
                ?.map { it.name }
                ?.sortedWith(NaturalOrderComparator)
                .orEmpty()
            if (existing.isNotEmpty()) return existing
        }
        if (targetDir.exists()) targetDir.deleteRecursively()
        targetDir.mkdirs()

        RandomAccessFile(mobiFile, "r").use { raf ->
            if (raf.length() < 78L) {
                throw ComicArchiveException("Arquivo MOBI incompleto ou corrompido.")
            }
            raf.seek(76)
            val numRecords = raf.readUnsignedShort()
            if (numRecords <= 0 || numRecords > 65000) {
                throw ComicArchiveException("Estrutura PalmDB inválida neste arquivo MOBI.")
            }

            val offsets = LongArray(numRecords)
            for (i in 0 until numRecords) {
                offsets[i] = raf.readInt().toLong() and 0xFFFFFFFFL
                raf.skipBytes(4) // attributes + uniqueID
            }

            fun readRecord(index: Int): ByteArray {
                val start = offsets[index]
                val end = if (index + 1 < numRecords) offsets[index + 1] else raf.length()
                val size = (end - start).coerceIn(0L, 16L * 1024L * 1024L).toInt()
                if (size <= 0) return ByteArray(0)
                val buf = ByteArray(size)
                raf.seek(start)
                raf.readFully(buf)
                return buf
            }

            val record0 = readRecord(0)
            if (record0.size < 16) {
                throw ComicArchiveException("Cabeçalho PalmDOC inválido no arquivo MOBI.")
            }

            val bb = ByteBuffer.wrap(record0).order(ByteOrder.BIG_ENDIAN)
            val compression = bb.getShort(0).toInt() and 0xFFFF
            val textRecordCount = bb.getShort(8).toInt() and 0xFFFF
            val encryptionType = bb.getShort(12).toInt() and 0xFFFF

            if (encryptionType != 0) {
                throw ComicArchiveException("Este arquivo MOBI/AZW possui proteção DRM e não pode ser aberto.")
            }

            // 1. Scan for embedded comic/manga images in PDB records (common in Kindle Comic MOBIs)
            val imageFiles = mutableListOf<String>()
            var imgIdx = 0
            val imageStartRecord = (textRecordCount + 1).coerceIn(1, numRecords)
            for (recIdx in imageStartRecord until numRecords) {
                val bytes = readRecord(recIdx)
                val ext = detectImageBytesExtension(bytes) ?: continue
                // Skip tiny decorative icons/spacers if we're checking comic pages, keep real pages (>= 3 KB)
                if (bytes.size < 3072 && numRecords > 12) continue
                imgIdx++
                val fileName = String.format("page_%05d.%s", imgIdx, ext)
                FileOutputStream(File(targetDir, fileName)).use { it.write(bytes) }
                imageFiles.add(fileName)
            }

            // If we found multiple images (comic/manga MOBI), use them directly!
            if (imageFiles.size >= 3) {
                marker.writeText("images")
                return imageFiles
            }

            // 2. Otherwise extract PalmDOC text (uncompressed=1 or PalmDOC LZ77=2)
            val textOutput = ByteArrayOutputStream()
            val maxTextRec = textRecordCount.coerceIn(1, (numRecords - 1).coerceAtLeast(1))
            for (recIdx in 1..maxTextRec) {
                if (recIdx >= numRecords) break
                val rec = readRecord(recIdx)
                if (rec.isEmpty()) continue
                when (compression) {
                    1 -> textOutput.write(rec)
                    2 -> textOutput.write(decompressPalmDocLz77(rec))
                    else -> {
                        // HUFF/CDIC or other compression: if we had any images at all, fall back to them
                        if (imageFiles.isNotEmpty()) {
                            marker.writeText("images")
                            return imageFiles
                        }
                        throw ComicArchiveException("Este MOBI usa compressão HUFF/CDIC avançada sem imagens de HQ.")
                    }
                }
            }

            val rawHtml = runCatching {
                String(textOutput.toByteArray(), Charsets.UTF_8)
            }.getOrDefault("")
            val cleanText = htmlToReadableText(rawHtml)
            if (cleanText.isBlank()) {
                if (imageFiles.isNotEmpty()) {
                    marker.writeText("images")
                    return imageFiles
                }
                throw ComicArchiveException("Não foi possível extrair páginas legíveis deste arquivo MOBI.")
            }

            val pages = paginateText(cleanText)
            val textFiles = mutableListOf<String>()
            pages.forEachIndexed { idx, pageText ->
                val fileName = String.format("text_%05d.txt", idx + 1)
                File(targetDir, fileName).writeText(pageText, Charsets.UTF_8)
                textFiles.add(fileName)
            }
            marker.writeText("text")
            return textFiles
        }
    }

    /**
     * Extracts EPUB pages into [targetDir]:
     * - If image-heavy (manga/comic EPUB), extracts ordered images.
     * - Otherwise extracts XHTML chapters, cleans HTML, and paginates into readable text pages.
     */
    fun extractEpubToDir(epubFile: File, targetDir: File): List<String> {
        val marker = File(targetDir, ".epub_ok")
        if (marker.exists()) {
            val existing = targetDir.listFiles()
                ?.filter { it.isFile && !it.name.startsWith(".") }
                ?.map { it.name }
                ?.sortedWith(NaturalOrderComparator)
                .orEmpty()
            if (existing.isNotEmpty()) return existing
        }
        if (targetDir.exists()) targetDir.deleteRecursively()
        targetDir.mkdirs()

        ZipFile(epubFile).use { zip ->
            val imageEntries = mutableListOf<String>()
            val htmlEntries = mutableListOf<String>()
            val entries = zip.entries()
            while (entries.hasMoreElements()) {
                val entry = entries.nextElement()
                if (entry.isDirectory) continue
                val norm = entry.name.replace('\\', '/')
                if (norm.contains("__MACOSX/")) continue
                val ext = norm.substringAfterLast('.', "").lowercase()
                when {
                    ext in imageExtensions -> imageEntries.add(entry.name)
                    ext == "xhtml" || ext == "html" || ext == "htm" -> htmlEntries.add(entry.name)
                }
            }

            imageEntries.sortWith(NaturalOrderComparator)
            htmlEntries.sortWith(NaturalOrderComparator)

            // Comic/Manga EPUBs typically have many images (>= 5) and minimal text
            val substantialImages = imageEntries.filter { name ->
                val e = zip.getEntry(name)
                e != null && e.size >= 8_000L
            }

            val combinedTextBuilder = StringBuilder()
            if (substantialImages.size < 6 || htmlEntries.isNotEmpty()) {
                htmlEntries.take(250).forEach { htmlName ->
                    val entry = zip.getEntry(htmlName) ?: return@forEach
                    val html = zip.getInputStream(entry).bufferedReader(Charsets.UTF_8).use { it.readText() }
                    val clean = htmlToReadableText(html)
                    if (clean.length > 20) {
                        combinedTextBuilder.append(clean).append("\n\n")
                    }
                }
            }

            val extractedText = combinedTextBuilder.toString().trim()
            val preferImages = substantialImages.size >= 4 && (extractedText.length < substantialImages.size * 180)

            if (preferImages) {
                val result = mutableListOf<String>()
                substantialImages.forEachIndexed { idx, imgName ->
                    val entry = zip.getEntry(imgName) ?: return@forEachIndexed
                    val ext = imgName.substringAfterLast('.', "jpg").lowercase().filter { it.isLetterOrDigit() }.ifBlank { "jpg" }
                    val outName = String.format("page_%05d.%s", idx + 1, ext)
                    zip.getInputStream(entry).use { input ->
                        FileOutputStream(File(targetDir, outName)).use { output ->
                            input.copyTo(output)
                        }
                    }
                    result.add(outName)
                }
                if (result.isNotEmpty()) {
                    marker.writeText("images")
                    return result
                }
            }

            if (extractedText.isNotBlank()) {
                val pages = paginateText(extractedText)
                val result = mutableListOf<String>()
                pages.forEachIndexed { idx, pageText ->
                    val outName = String.format("text_%05d.txt", idx + 1)
                    File(targetDir, outName).writeText(pageText, Charsets.UTF_8)
                    result.add(outName)
                }
                marker.writeText("text")
                return result
            }

            // Fallback: extract any images even if fewer than 4
            if (imageEntries.isNotEmpty()) {
                val result = mutableListOf<String>()
                imageEntries.forEachIndexed { idx, imgName ->
                    val entry = zip.getEntry(imgName) ?: return@forEachIndexed
                    val ext = imgName.substringAfterLast('.', "jpg").lowercase().filter { it.isLetterOrDigit() }.ifBlank { "jpg" }
                    val outName = String.format("page_%05d.%s", idx + 1, ext)
                    zip.getInputStream(entry).use { input ->
                        FileOutputStream(File(targetDir, outName)).use { output ->
                            input.copyTo(output)
                        }
                    }
                    result.add(outName)
                }
                marker.writeText("images")
                return result
            }

            throw ComicArchiveException("Nenhuma página de imagem ou texto encontrada neste arquivo EPUB.")
        }
    }

    /**
     * Decodes either an extracted image file or renders a crisp book page from an extracted `.txt` file.
     */
    fun decodeExtractedEntry(dir: File, entryName: String, targetWidthPx: Int): Bitmap? {
        val file = File(dir, entryName)
        if (!file.canonicalPath.startsWith(dir.canonicalPath + File.separator) || !file.exists()) {
            return null
        }
        if (entryName.endsWith(".txt", ignoreCase = true)) {
            val text = runCatching { file.readText(Charsets.UTF_8) }.getOrNull().orEmpty()
            return renderTextPageBitmap(text, targetWidthPx)
        }
        val boundsOpts = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeFile(file.absolutePath, boundsOpts)
        var inSampleSize = 1
        while (boundsOpts.outWidth > 0 && boundsOpts.outWidth / (inSampleSize * 2) >= targetWidthPx) {
            inSampleSize *= 2
        }
        val decodeOpts = BitmapFactory.Options().apply {
            this.inSampleSize = inSampleSize.coerceAtLeast(1)
            inPreferredConfig = Bitmap.Config.RGB_565
        }
        return BitmapFactory.decodeFile(file.absolutePath, decodeOpts)
    }

    private fun renderTextPageBitmap(pageText: String, targetWidthPx: Int): Bitmap {
        val width = targetWidthPx.coerceIn(320, 1440)
        val height = (width * 1.48f).toInt().coerceIn(480, 2200)
        val bitmap = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bitmap)
        // Warm paper background that looks great in Original, Sepia, and Night tint modes
        canvas.drawColor(Color.parseColor("#FAF7F0"))

        val marginX = (width * 0.08f).toInt()
        val marginY = (height * 0.06f).toInt()
        val textPaint = TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.parseColor("#1D1F24")
            textSize = (width * 0.036f).coerceIn(14f, 44f)
            typeface = Typeface.SERIF
        }
        val availWidth = (width - marginX * 2).coerceAtLeast(100)
        val layout = StaticLayout.Builder
            .obtain(pageText, 0, pageText.length, textPaint, availWidth)
            .setAlignment(Layout.Alignment.ALIGN_NORMAL)
            .setLineSpacing(0f, 1.38f)
            .setIncludePad(true)
            .build()

        canvas.save()
        canvas.translate(marginX.toFloat(), marginY.toFloat())
        canvas.clipRect(0, 0, availWidth, height - marginY * 2)
        layout.draw(canvas)
        canvas.restore()
        return bitmap
    }

    private fun decompressPalmDocLz77(input: ByteArray): ByteArray {
        val out = ByteArrayOutputStream(input.size * 2)
        var i = 0
        while (i < input.size) {
            val c = input[i].toInt() and 0xFF
            i++
            when {
                c == 0 -> out.write(0)
                c in 1..8 -> {
                    val count = minOf(c, input.size - i)
                    out.write(input, i, count)
                    i += count
                }
                c in 0x09..0x7F -> out.write(c)
                c >= 0xC0 -> {
                    out.write(' '.code)
                    out.write(c xor 0x80)
                }
                else -> {
                    // 0x80..0xBF: 2-byte length-distance pair
                    if (i >= input.size) break
                    val next = input[i].toInt() and 0xFF
                    i++
                    val pair = ((c shl 8) or next)
                    val distance = (pair shr 3) and 0x07FF
                    val length = (pair and 0x07) + 3
                    val currentBytes = out.toByteArray()
                    val startPos = currentBytes.size - distance
                    if (distance > 0 && startPos >= 0) {
                        for (k in 0 until length) {
                            val idx = startPos + (k % distance)
                            if (idx in currentBytes.indices) {
                                out.write(currentBytes[idx].toInt() and 0xFF)
                            }
                        }
                    }
                }
            }
        }
        return out.toByteArray()
    }

    private fun detectImageBytesExtension(bytes: ByteArray): String? {
        if (bytes.size < 12) return null
        // JPEG: FF D8 FF
        if ((bytes[0].toInt() and 0xFF) == 0xFF &&
            (bytes[1].toInt() and 0xFF) == 0xD8 &&
            (bytes[2].toInt() and 0xFF) == 0xFF
        ) return "jpg"
        // PNG: 89 50 4E 47
        if ((bytes[0].toInt() and 0xFF) == 0x89 &&
            bytes[1] == 0x50.toByte() &&
            bytes[2] == 0x4E.toByte() &&
            bytes[3] == 0x47.toByte()
        ) return "png"
        // GIF: GIF87a / GIF89a
        if (bytes[0] == 0x47.toByte() && bytes[1] == 0x49.toByte() && bytes[2] == 0x46.toByte()) {
            return "gif"
        }
        // WEBP: RIFF....WEBP
        if (bytes[0] == 0x52.toByte() && bytes[1] == 0x49.toByte() &&
            bytes[2] == 0x46.toByte() && bytes[3] == 0x46.toByte() &&
            bytes[8] == 0x57.toByte() && bytes[9] == 0x45.toByte() &&
            bytes[10] == 0x42.toByte() && bytes[11] == 0x50.toByte()
        ) return "webp"
        return null
    }

    private fun htmlToReadableText(html: String): String {
        val noScripts = scriptStyleRegex.replace(html, " ")
        val withBreaks = blockBreakRegex.replace(noScripts, "\n")
        val stripped = htmlTagRegex.replace(withBreaks, "")
            .replace("&nbsp;", " ")
            .replace("&amp;", "&")
            .replace("&quot;", "\"")
            .replace("&#39;", "'")
            .replace("&lt;", "<")
            .replace("&gt;", ">")
            .replace("&mdash;", "—")
            .replace("&ndash;", "–")
            .replace("\r\n", "\n")
            .replace("\r", "\n")
        val cleanedLines = stripped.lines().map { it.trim() }
        return multiBlankLineRegex.replace(cleanedLines.joinToString("\n"), "\n\n").trim()
    }

    private fun paginateText(text: String, charsPerPage: Int = 1150): List<String> {
        val pages = mutableListOf<String>()
        var cursor = 0
        while (cursor < text.length) {
            val end = (cursor + charsPerPage).coerceAtMost(text.length)
            var splitAt = end
            if (end < text.length) {
                val paraBreak = text.lastIndexOf("\n\n", end)
                val lineBreak = text.lastIndexOf('\n', end)
                val spaceBreak = text.lastIndexOf(' ', end)
                splitAt = when {
                    paraBreak > cursor + charsPerPage / 2 -> paraBreak + 2
                    lineBreak > cursor + charsPerPage / 2 -> lineBreak + 1
                    spaceBreak > cursor + charsPerPage / 2 -> spaceBreak + 1
                    else -> end
                }
            }
            val chunk = text.substring(cursor, splitAt).trim()
            if (chunk.isNotEmpty()) pages.add(chunk)
            cursor = splitAt.coerceAtLeast(cursor + 1)
        }
        return pages.ifEmpty { listOf(text) }
    }
}
