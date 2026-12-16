package com.example.data.archive

import java.text.Normalizer
import kotlin.math.max
import kotlin.math.min

data class FolderMatchResult(
    val folderName: String,
    val matchedExisting: Boolean
)

/**
 * Matches comic series names against existing folder names using accent-insensitive
 * normalization, token overlap, and Levenshtein similarity so volumes of the same series
 * land inside an existing similarly-named folder instead of creating duplicates.
 */
object SmartFolderMatcher {

    private val noiseWords = setOf(
        "vol", "volume", "hq", "hqs", "comic", "comics", "manga", "mangas",
        "scan", "scans", "colecao", "serie", "edicao", "capitulo", "cap", "pt", "br", "cbz", "cbr"
    )

    private val invalidFilenameChars = Regex("""[\\/:*?"<>|\u0000-\u001F]""")
    private val multiSpace = Regex("""\s+""")

    fun sanitizeFolderName(rawSeries: String): String {
        val cleaned = invalidFilenameChars.replace(rawSeries, " ")
            .replace("..", " ")
            .replace(multiSpace, " ")
            .trim(' ', '.', '-', '_')
        return cleaned.take(64).ifBlank { "Colecao Geral" }
    }

    fun normalizeForComparison(input: String): String {
        val decomposed = Normalizer.normalize(input.lowercase(), Normalizer.Form.NFD)
        val noAccents = decomposed.replace(Regex("""\p{InCombiningDiacriticalMarks}+"""), "")
        val alnum = noAccents.replace(Regex("""[^a-z0-9\s]"""), " ")
        val tokens = alnum.split(multiSpace)
            .filter { it.isNotBlank() && it !in noiseWords && !it.all(Char::isDigit) }
        return if (tokens.isNotEmpty()) tokens.joinToString(" ") else alnum.replace(multiSpace, " ").trim()
    }

    /**
     * Returns the best matching existing folder name if similarity >= 0.72,
     * otherwise returns a sanitized new folder name for the series.
     */
    fun resolveFolder(
        seriesName: String,
        existingFolderNames: Collection<String>
    ): FolderMatchResult {
        val sanitizedTarget = sanitizeFolderName(seriesName)
        val normTarget = normalizeForComparison(sanitizedTarget)
        if (normTarget.isBlank() || existingFolderNames.isEmpty()) {
            return FolderMatchResult(folderName = sanitizedTarget, matchedExisting = false)
        }

        var bestName: String? = null
        var bestScore = 0.0

        for (candidate in existingFolderNames) {
            val normCand = normalizeForComparison(candidate)
            if (normCand.isBlank()) continue
            val score = similarityScore(normTarget, normCand)
            if (score > bestScore) {
                bestScore = score
                bestName = candidate
            }
        }

        return if (bestName != null && bestScore >= 0.72) {
            FolderMatchResult(folderName = bestName, matchedExisting = true)
        } else {
            FolderMatchResult(folderName = sanitizedTarget, matchedExisting = false)
        }
    }

    fun similarityScore(a: String, b: String): Double {
        if (a == b) return 1.0
        if (a.isBlank() || b.isBlank()) return 0.0

        // Strong containment check (e.g., "batman" inside "batman colecao")
        if (a.length >= 4 && b.length >= 4 && (a.contains(b) || b.contains(a))) {
            val ratio = min(a.length, b.length).toDouble() / max(a.length, b.length).toDouble()
            if (ratio >= 0.55) return 0.85 + (0.14 * ratio)
        }

        // Token Jaccard similarity
        val tokensA = a.split(' ').filter { it.isNotBlank() }.toSet()
        val tokensB = b.split(' ').filter { it.isNotBlank() }.toSet()
        val jaccard = if (tokensA.isNotEmpty() && tokensB.isNotEmpty()) {
            tokensA.intersect(tokensB).size.toDouble() / tokensA.union(tokensB).size.toDouble()
        } else 0.0

        // Normalized Levenshtein similarity
        val levDist = levenshtein(a, b)
        val maxLen = max(a.length, b.length).coerceAtLeast(1)
        val levSim = 1.0 - (levDist.toDouble() / maxLen.toDouble())

        return max(jaccard, levSim)
    }

    private fun levenshtein(a: String, b: String): Int {
        val dp = IntArray(b.length + 1) { it }
        for (i in 1..a.length) {
            var prevDiag = dp[0]
            dp[0] = i
            for (j in 1..b.length) {
                val temp = dp[j]
                val cost = if (a[i - 1] == b[j - 1]) 0 else 1
                dp[j] = min(min(dp[j] + 1, dp[j - 1] + 1), prevDiag + cost)
                prevDiag = temp
            }
        }
        return dp[b.length]
    }
}
