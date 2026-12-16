package com.example.data.archive

data class ParsedComicInfo(
    val title: String,
    val seriesName: String,
    val volumeNumber: Int?
)

object ComicMetadataParser {
    private val bracketNoiseRegex = Regex("""[\[(]([^\])]*?(scan|digital|cbr|cbz|pdf|mobi|epub|azw3|hq|br|pt-br|hd|web|rip|empire|minutemen|zone)[^\])]*?)[\])]""", RegexOption.IGNORE_CASE)
    private val volumeExplicitRegex = Regex("""(?i)\b(?:vol(?:ume)?\.?|v\.?|cap(?:[íi]tulo)?\.?|ed(?:i[çc][ãa]o)?\.?|tome|book|issue|#)\s*0*(\d{1,4})\b""")
    private val trailingNumberRegex = Regex("""^(.*?)[\s\-–_]+0*(\d{1,4})(?:\s*(?:\(\d{4}\))?)?$""")
    private val yearRegex = Regex("""\s*\(\d{4}\)\s*""")
    private val multiSpaceRegex = Regex("""\s+""")

    val SUPPORTED_COMIC_EXTENSIONS = setOf(
        "cbz", "cbr", "pdf", "mobi", "prc", "azw", "azw3", "epub", "zip", "rar"
    )

    val COMPRESSED_BUNDLE_EXTENSIONS = setOf("zip", "rar")

    fun extractFormatFromNameOrMime(fileName: String, mimeType: String? = null): String? {
        val lowerName = fileName.lowercase().trim()
        val ext = lowerName.substringAfterLast('.', "")
        if (ext in SUPPORTED_COMIC_EXTENSIONS) {
            return when (ext) {
                "prc", "azw", "azw3" -> "MOBI"
                else -> ext.uppercase()
            }
        }
        // Also handle names where extension appears before trailing Drive suffixes
        val regexExt = Regex("""\.(cbz|cbr|pdf|mobi|prc|azw3?|epub|zip|rar)\b""", RegexOption.IGNORE_CASE)
            .find(lowerName)?.groupValues?.get(1)?.lowercase()
        if (regexExt != null) {
            return when (regexExt) {
                "prc", "azw", "azw3" -> "MOBI"
                else -> regexExt.uppercase()
            }
        }
        val lowerMime = mimeType.orEmpty().lowercase()
        return when {
            lowerMime.contains("comicbook+zip") || lowerMime.contains("x-cbz") -> "CBZ"
            lowerMime.contains("comicbook-rar") || lowerMime.contains("x-cbr") -> "CBR"
            lowerMime.contains("application/pdf") -> "PDF"
            lowerMime.contains("mobipocket") || lowerMime.contains("mobi") || lowerMime.contains("amazon.ebook") -> "MOBI"
            lowerMime.contains("epub") -> "EPUB"
            lowerMime == "application/zip" || lowerMime == "application/x-zip-compressed" -> "ZIP"
            lowerMime.contains("rar") -> "RAR"
            else -> null
        }
    }

    fun isCompressedBundleName(fileName: String, mimeType: String? = null): Boolean {
        val fmt = extractFormatFromNameOrMime(fileName, mimeType) ?: return false
        return fmt == "ZIP" || fmt == "RAR"
    }

    fun parseFilename(rawFileName: String): ParsedComicInfo {
        val withoutExt = rawFileName
            .substringAfterLast('/')
            .substringAfterLast('\\')
            .replace(Regex("""(?i)\.(cbz|cbr|pdf|mobi|prc|azw3?|epub|zip|rar)$"""), "")

        val normalized = withoutExt
            .replace('_', ' ')
            .replace('.', ' ')
            .let { bracketNoiseRegex.replace(it, " ") }
            .replace(multiSpaceRegex, " ")
            .trim()
            .ifBlank { "Quadrinho Sem Título" }

        // Check explicit volume/issue marker first
        val explicitMatch = volumeExplicitRegex.find(normalized)
        if (explicitMatch != null) {
            val volNum = explicitMatch.groupValues[1].toIntOrNull()
            val beforeMarker = normalized.substring(0, explicitMatch.range.first)
                .trim(' ', '-', '–', ':', ',')
            val cleanSeries = yearRegex.replace(beforeMarker, " ")
                .replace(multiSpaceRegex, " ")
                .trim()
                .ifBlank { normalized }
            return ParsedComicInfo(
                title = normalized,
                seriesName = cleanSeries,
                volumeNumber = volNum
            )
        }

        // Check trailing issue number (e.g., "Watchmen 01" or "Sandman - 04 (1992)")
        val trailingMatch = trailingNumberRegex.find(normalized)
        if (trailingMatch != null) {
            val possibleSeries = trailingMatch.groupValues[1].trim(' ', '-', '–', ':')
            val volNum = trailingMatch.groupValues[2].toIntOrNull()
            // Avoid mistaking a 4-digit year like 1986 or 2024 as a volume number
            if (possibleSeries.length >= 2 && volNum != null && volNum < 1900) {
                return ParsedComicInfo(
                    title = normalized,
                    seriesName = yearRegex.replace(possibleSeries, " ").trim().ifBlank { normalized },
                    volumeNumber = volNum
                )
            }
        }

        val cleanTitle = yearRegex.replace(normalized, " ").replace(multiSpaceRegex, " ").trim()
        return ParsedComicInfo(
            title = normalized,
            seriesName = cleanTitle.ifBlank { normalized },
            volumeNumber = null
        )
    }

    fun formatFileSize(bytes: Long): String {
        if (bytes <= 0L) return "0 KB"
        val kb = bytes / 1024.0
        val mb = kb / 1024.0
        return when {
            mb >= 1024.0 -> String.format("%.2f GB", mb / 1024.0)
            mb >= 1.0 -> String.format("%.1f MB", mb)
            else -> String.format("%.0f KB", kb.coerceAtLeast(1.0))
        }
    }
}
