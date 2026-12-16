package com.example.data.archive

import com.github.junrar.Archive
import com.github.junrar.rarfile.FileHeader
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.io.FileOutputStream
import java.util.UUID
import java.util.zip.ZipFile

data class UnpackedComicCandidate(
    val file: File,
    val originalName: String,
    val subfolderSeries: String?,
    val format: String
)

/**
 * Built-in archive unpacker ("Descompactador") for compressed comic bundles (.ZIP / .RAR).
 * Detects whether a .ZIP/.RAR contains direct comic pages (images) OR nested comic/ebook files
 * (.CBR, .CBZ, .PDF, .MOBI, .EPUB, or even nested .ZIP/.RAR) across subfolders, and safely
 * extracts every inner file with strict Zip-Slip path confinement.
 */
object ComicUnpacker {

    private val innerComicExtensions = setOf("cbz", "cbr", "pdf", "mobi", "prc", "azw", "azw3", "epub")
    private val imageExtensions = setOf("jpg", "jpeg", "png", "webp", "bmp", "gif")

    /**
     * Checks if a ZIP or RAR file is a compressed folder/bundle of nested comic files
     * rather than a single comic made directly of page images.
     */
    fun isCompressedComicBundle(file: File, detectedFormat: DetectedArchiveFormat): Boolean {
        return when (detectedFormat) {
            DetectedArchiveFormat.ZIP_CBZ -> runCatching {
                var comicCount = 0
                var imageCount = 0
                ZipFile(file).use { zip ->
                    val entries = zip.entries()
                    while (entries.hasMoreElements()) {
                        val entry = entries.nextElement()
                        if (entry.isDirectory) continue
                        val norm = entry.name.replace('\\', '/')
                        if (norm.contains("__MACOSX/")) continue
                        val ext = norm.substringAfterLast('.', "").lowercase()
                        when {
                            ext in innerComicExtensions || ext == "zip" || ext == "rar" -> comicCount++
                            ext in imageExtensions -> imageCount++
                        }
                    }
                }
                comicCount > 0 && (imageCount == 0 || comicCount >= 1)
            }.getOrDefault(false)

            DetectedArchiveFormat.RAR4_CBR -> runCatching {
                var comicCount = 0
                Archive(file).use { archive ->
                    if (archive.isEncrypted) return@use
                    var header: FileHeader? = archive.nextFileHeader()
                    while (header != null) {
                        val norm = header.fileName.replace('\\', '/')
                        if (!header.isDirectory && !norm.contains("__MACOSX/")) {
                            val ext = norm.substringAfterLast('.', "").lowercase()
                            if (ext in innerComicExtensions || ext == "zip" || ext == "rar") {
                                comicCount++
                            }
                        }
                        header = archive.nextFileHeader()
                    }
                }
                comicCount > 0
            }.getOrDefault(false)

            else -> false
        }
    }

    /**
     * Safely unpacks all nested comic/ebook files (.CBR, .CBZ, .PDF, .MOBI, .EPUB) from a .ZIP or .RAR
     * bundle (recursively up to 2 nested archive levels) into [stagingRoot].
     */
    suspend fun unpackBundle(
        archiveFile: File,
        detectedFormat: DetectedArchiveFormat,
        stagingRoot: File,
        parentSeriesHint: String? = null,
        maxRecursionDepth: Int = 2,
        onProgress: (extractedSoFar: Int, currentEntryName: String) -> Unit = { _, _ -> }
    ): List<UnpackedComicCandidate> = withContext(Dispatchers.IO) {
        val workDir = File(stagingRoot, "unpack_${UUID.randomUUID().toString().take(8)}").apply { mkdirs() }
        val canonicalWorkRoot = workDir.canonicalPath + File.separator
        val results = mutableListOf<UnpackedComicCandidate>()

        fun resolveSeriesHint(entryPath: String): String? {
            val parts = entryPath.replace('\\', '/').split('/').filter { it.isNotBlank() }
            return if (parts.size >= 2) {
                parts[parts.size - 2].takeIf { !it.equals("__MACOSX", ignoreCase = true) }
            } else {
                parentSeriesHint
            }
        }

        when (detectedFormat) {
            DetectedArchiveFormat.ZIP_CBZ -> {
                ZipFile(archiveFile).use { zip ->
                    val entryList = zip.entries().toList()
                        .filter { !it.isDirectory && !it.name.replace('\\', '/').contains("__MACOSX/") }
                        .sortedWith { a, b -> NaturalOrderComparator.compare(a.name, b.name) }

                    for (entry in entryList) {
                        val normPath = entry.name.replace('\\', '/')
                        val leafName = normPath.substringAfterLast('/')
                        val ext = leafName.substringAfterLast('.', "").lowercase()
                        if (ext !in innerComicExtensions && ext != "zip" && ext != "rar") continue

                        val safeOutFile = File(workDir, "${UUID.randomUUID().toString().take(6)}_${SmartFolderMatcher.sanitizeFolderName(leafName)}")
                        if (!safeOutFile.canonicalPath.startsWith(canonicalWorkRoot)) {
                            throw SecurityException("Caminho inválido detectado ao descompactar ZIP.")
                        }
                        zip.getInputStream(entry).use { input ->
                            FileOutputStream(safeOutFile).use { output ->
                                input.copyTo(output, bufferSize = 32 * 1024)
                            }
                        }

                        val seriesHint = resolveSeriesHint(normPath)
                        if ((ext == "zip" || ext == "rar") && maxRecursionDepth > 0) {
                            val nestedFormat = if (ext == "zip") DetectedArchiveFormat.ZIP_CBZ else DetectedArchiveFormat.RAR4_CBR
                            if (isCompressedComicBundle(safeOutFile, nestedFormat)) {
                                val nested = unpackBundle(
                                    archiveFile = safeOutFile,
                                    detectedFormat = nestedFormat,
                                    stagingRoot = workDir,
                                    parentSeriesHint = seriesHint,
                                    maxRecursionDepth = maxRecursionDepth - 1,
                                    onProgress = onProgress
                                )
                                results.addAll(nested)
                                safeOutFile.delete()
                                continue
                            }
                        }

                        val fmt = ComicMetadataParser.extractFormatFromNameOrMime(leafName) ?: ext.uppercase()
                        results.add(
                            UnpackedComicCandidate(
                                file = safeOutFile,
                                originalName = leafName,
                                subfolderSeries = seriesHint,
                                format = fmt
                            )
                        )
                        onProgress(results.size, leafName)
                    }
                }
            }

            DetectedArchiveFormat.RAR4_CBR -> {
                Archive(archiveFile).use { archive ->
                    if (archive.isEncrypted) {
                        throw ComicArchiveException("Este arquivo RAR está protegido por senha e não pode ser descompactado.")
                    }
                    val headers = mutableListOf<FileHeader>()
                    var header: FileHeader? = archive.nextFileHeader()
                    while (header != null) {
                        if (!header.isDirectory && !header.fileName.replace('\\', '/').contains("__MACOSX/")) {
                            headers.add(header)
                        }
                        header = archive.nextFileHeader()
                    }
                    headers.sortWith { a, b -> NaturalOrderComparator.compare(a.fileName, b.fileName) }

                    for (fileHeader in headers) {
                        val normPath = fileHeader.fileName.replace('\\', '/')
                        val leafName = normPath.substringAfterLast('/')
                        val ext = leafName.substringAfterLast('.', "").lowercase()
                        if (ext !in innerComicExtensions && ext != "zip" && ext != "rar") continue

                        val safeOutFile = File(workDir, "${UUID.randomUUID().toString().take(6)}_${SmartFolderMatcher.sanitizeFolderName(leafName)}")
                        if (!safeOutFile.canonicalPath.startsWith(canonicalWorkRoot)) {
                            throw SecurityException("Caminho inválido detectado ao descompactar RAR.")
                        }
                        FileOutputStream(safeOutFile).use { output ->
                            archive.extractFile(fileHeader, output)
                        }

                        val seriesHint = resolveSeriesHint(normPath)
                        if ((ext == "zip" || ext == "rar") && maxRecursionDepth > 0) {
                            val nestedFormat = if (ext == "zip") DetectedArchiveFormat.ZIP_CBZ else DetectedArchiveFormat.RAR4_CBR
                            if (isCompressedComicBundle(safeOutFile, nestedFormat)) {
                                val nested = unpackBundle(
                                    archiveFile = safeOutFile,
                                    detectedFormat = nestedFormat,
                                    stagingRoot = workDir,
                                    parentSeriesHint = seriesHint,
                                    maxRecursionDepth = maxRecursionDepth - 1,
                                    onProgress = onProgress
                                )
                                results.addAll(nested)
                                safeOutFile.delete()
                                continue
                            }
                        }

                        val fmt = ComicMetadataParser.extractFormatFromNameOrMime(leafName) ?: ext.uppercase()
                        results.add(
                            UnpackedComicCandidate(
                                file = safeOutFile,
                                originalName = leafName,
                                subfolderSeries = seriesHint,
                                format = fmt
                            )
                        )
                        onProgress(results.size, leafName)
                    }
                }
            }

            else -> Unit
        }
        results
    }
}
