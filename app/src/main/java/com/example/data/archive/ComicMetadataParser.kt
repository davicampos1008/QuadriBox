package com.example.data.archive

data class ParsedComicInfo(
    val title: String,
    val seriesName: String,
    val volumeNumber: Int?
)

object ComicMetadataParser {
    private val bracketNoiseRegex = Regex("""[\[(]([^\])]*?(scan|digital|cbr|cbz|pdf|mobi|epub|azw3|hq|br|pt-br|hd|web|rip|empire|minutemen|zone)[^\])]*?)[\])]""", RegexOption.IGNORE_CASE)
    private val hashNumberRegex = Regex("""(?i)\s*[#＃]\s*0*(\d{1,5})(?:\s*(?:de|of|/)\s*\d{1,5})?\b.*$""")
    private val volumeExplicitRegex = Regex("""(?i)[\s\-–_:,\[]*\b(?:vol(?:ume)?\.?|v\.?|cap(?:[íi]tulo)?\.?|ed(?:i[çc][ãa]o)?\.?|n[º°o]\.?|num(?:ero)?\.?|tomo|tome|book|issue|parte|pt\.?)\s*#?\s*0*(\d{1,5})\b.*$""")
    private val trailingRangeOrNumberRegex = Regex("""^(.*?)[\s\-–_:]+#?0*(\d{1,4})(?:\s*(?:de|of|/|-)\s*\d{1,4})?(?:\s*\(\d{4}\))?$""")
    private val yearRegex = Regex("""\s*\(\d{4}\)\s*""")
    private val multiSpaceRegex = Regex("""\s+""")
    private val genericFolderNames = setOf(
        "avulsos", "google drive", "meu drive", "pasta do drive",
        "pasta compartilhada", "link do drive", "links online", "dispositivo"
    )
    private val preservedNumberTitles = setOf("mob psycho 100", "20th century boys", "300", "100 bullets")
    private val naturalTokenRegex = Regex("""(\d+|\D+)""")

    private data class FranchiseRule(
        val canonicalName: String,
        val regex: Regex
    )

    private val franchiseRules: List<FranchiseRule> = listOf(
        FranchiseRule("Batman", Regex("""\b(batman|cavaleiro das trevas|dark knight|detective comics|batgirl|batwoman|batfamilia|bat-familia|gotham)\b""")),
        FranchiseRule("Homem-Aranha", Regex("""\b(homem[\s\-]*aranha|spider[\s\-]*man|spiderman|teia do aranha|aranhaverso|spider[\s\-]*verse|miles morales)\b""")),
        FranchiseRule("Vingadores", Regex("""\b(vingadores|avengers)\b""")),
        FranchiseRule("X-Men", Regex("""\b(x[\s\-]*men|novos mutantes|new mutants|x[\s\-]*force|x[\s\-]*factor|dinastia x|potencias de x|house of x)\b""")),
        FranchiseRule("Superman", Regex("""\b(superman|super[\s\-]*homem|homem de aco|man of steel|action comics)\b""")),
        FranchiseRule("Liga da Justiça", Regex("""\b(liga da justica|justice league|sociedade da justica|jla)\b""")),
        FranchiseRule("Wolverine", Regex("""\b(wolverine|velho logan|old man logan|arma x)\b""")),
        FranchiseRule("Deadpool", Regex("""\b(deadpool)\b""")),
        FranchiseRule("Demolidor", Regex("""\b(demolidor|daredevil)\b""")),
        FranchiseRule("Quarteto Fantástico", Regex("""\b(quarteto fantastico|fantastic four)\b""")),
        FranchiseRule("Capitão América", Regex("""\b(capitao america|captain america)\b""")),
        FranchiseRule("Homem de Ferro", Regex("""\b(homem de ferro|iron man)\b""")),
        FranchiseRule("Thor", Regex("""\b(thor)\b""")),
        FranchiseRule("Hulk", Regex("""\b(hulk)\b""")),
        FranchiseRule("Flash", Regex("""\b(the flash|flash)\b""")),
        FranchiseRule("Lanterna Verde", Regex("""\b(lanterna verde|green lantern)\b""")),
        FranchiseRule("Mulher-Maravilha", Regex("""\b(mulher[\s\-]*maravilha|wonder woman)\b""")),
        FranchiseRule("Aquaman", Regex("""\b(aquaman)\b""")),
        FranchiseRule("Arqueiro Verde", Regex("""\b(arqueiro verde|green arrow)\b""")),
        FranchiseRule("Asa Noturna", Regex("""\b(asa noturna|nightwing)\b""")),
        FranchiseRule("Coringa", Regex("""\b(coringa|joker)\b""")),
        FranchiseRule("Arlequina", Regex("""\b(arlequina|harley quinn)\b""")),
        FranchiseRule("Jovens Titãs", Regex("""\b(jovens titas|novos titas|teen titans)\b""")),
        FranchiseRule("Constantine", Regex("""\b(constantine|hellblazer)\b""")),
        FranchiseRule("Sandman", Regex("""\b(sandman)\b""")),
        FranchiseRule("Watchmen", Regex("""\b(watchmen)\b""")),
        FranchiseRule("Invencível", Regex("""\b(invencivel|invincible)\b""")),
        FranchiseRule("The Walking Dead", Regex("""\b(walking dead|mortos[\s\-]*vivos)\b""")),
        FranchiseRule("Spawn", Regex("""\b(spawn)\b""")),
        FranchiseRule("Hellboy", Regex("""\b(hellboy)\b""")),
        FranchiseRule("Justiceiro", Regex("""\b(justiceiro|punisher)\b""")),
        FranchiseRule("Venom", Regex("""\b(venom|carnificina|carnage)\b""")),
        FranchiseRule("Doutor Estranho", Regex("""\b(doutor estranho|dr\.?\s*estranho|doctor strange)\b""")),
        FranchiseRule("Pantera Negra", Regex("""\b(pantera negra|black panther)\b""")),
        FranchiseRule("Guardiões da Galáxia", Regex("""\b(guardioes da galaxia|guardians of the galaxy)\b""")),
        FranchiseRule("Motoqueiro Fantasma", Regex("""\b(motoqueiro fantasma|ghost rider)\b""")),
        FranchiseRule("Star Wars", Regex("""\b(star wars|guerra nas estrelas|darth vader)\b""")),
        FranchiseRule("Conan", Regex("""\b(conan)\b""")),
        FranchiseRule("Tex", Regex("""\b(tex|tex willer)\b""")),
        FranchiseRule("Zagor", Regex("""\b(zagor)\b""")),
        FranchiseRule("Dylan Dog", Regex("""\b(dylan dog)\b""")),
        FranchiseRule("Turma da Mônica", Regex("""\b(turma da monica|monica jovem|chico bento|cebolinha|cascao|magali)\b""")),
        FranchiseRule("One Piece", Regex("""\b(one piece)\b""")),
        FranchiseRule("Naruto", Regex("""\b(naruto|boruto)\b""")),
        FranchiseRule("Dragon Ball", Regex("""\b(dragon ball)\b""")),
        FranchiseRule("Berserk", Regex("""\b(berserk)\b""")),
        FranchiseRule("Bleach", Regex("""\b(bleach)\b""")),
        FranchiseRule("Attack on Titan", Regex("""\b(attack on titan|ataque dos titas|shingeki no kyojin)\b""")),
        FranchiseRule("Jujutsu Kaisen", Regex("""\b(jujutsu kaisen)\b""")),
        FranchiseRule("Demon Slayer", Regex("""\b(demon slayer|kimetsu no yaiba)\b""")),
        FranchiseRule("Chainsaw Man", Regex("""\b(chainsaw man)\b""")),
        FranchiseRule("Death Note", Regex("""\b(death note)\b""")),
        FranchiseRule("Fullmetal Alchemist", Regex("""\b(fullmetal alchemist)\b""")),
        FranchiseRule("Hunter x Hunter", Regex("""\b(hunter x hunter)\b""")),
        FranchiseRule("My Hero Academia", Regex("""\b(my hero academia|boku no hero)\b""")),
        FranchiseRule("Tartarugas Ninja", Regex("""\b(tartarugas ninja|tmnt|teenage mutant ninja turtles)\b""")),
        FranchiseRule("Transformers", Regex("""\b(transformers)\b""")),
        FranchiseRule("Power Rangers", Regex("""\b(power rangers)\b""")),
        FranchiseRule("Juiz Dredd", Regex("""\b(juiz dredd|judge dredd)\b""")),
        FranchiseRule("Alien", Regex("""\b(alien|aliens)\b""")),
        FranchiseRule("Predador", Regex("""\b(predador|predator)\b"""))
    )

    val SUPPORTED_COMIC_EXTENSIONS = setOf(
        "cbz", "cbr", "pdf", "mobi", "prc", "azw", "azw3", "epub", "zip", "rar"
    )

    val COMPRESSED_BUNDLE_EXTENSIONS = setOf("zip", "rar")

    private fun normalizeAsciiLower(text: String): String {
        val decomposed = java.text.Normalizer.normalize(text, java.text.Normalizer.Form.NFD)
        return decomposed
            .replace(Regex("""\p{InCombiningDiacriticalMarks}+"""), "")
            .lowercase()
            .trim()
    }

    /**
     * Detects a well-known comic/manga franchise (e.g. "Batman", "Vingadores", "Homem-Aranha")
     * so multiple distinct titles/arcs under the same universe group together in a parent folder.
     * Returns null if no built-in franchise rule matches.
     */
    fun detectKnownFranchise(rawTitle: String, fallbackSeries: String = ""): String? {
        val combined = normalizeAsciiLower("$rawTitle $fallbackSeries")
        if (combined.isBlank()) return null
        return franchiseRules.firstOrNull { it.regex.containsMatchIn(combined) }?.canonicalName
    }

    /**
     * Extracts a shared root prefix before `:` or ` - ` (e.g. "Saga do Infinito: Parte A" -> "Saga do Infinito")
     * so unknown/custom universes with 2+ distinct titles also group automatically into a parent folder.
     */
    fun extractDynamicPrefix(cleanSeriesTitle: String): String? {
        val trimmed = cleanSeriesTitle.trim()
        val separators = listOf(":", " - ", " – ", " — ")
        for (sep in separators) {
            val idx = trimmed.indexOf(sep)
            if (idx >= 3) {
                val prefix = trimmed.substring(0, idx).trim(' ', '-', '–', ':')
                if (prefix.length >= 3 && prefix.lowercase() !in genericFolderNames) {
                    return prefix
                }
            }
        }
        return null
    }

    /**
     * Resolves a numeric issue/volume number from an explicit volumeNumber OR inline `#12` / trailing `05`
     * so comics inside any subfolder always sort strictly from first (#1) to last (#N).
     */
    fun extractSortableIssueNumber(title: String, volumeNumber: Int?): Int {
        if (volumeNumber != null && volumeNumber >= 0) return volumeNumber
        val parsed = parseFilename(title)
        if (parsed.volumeNumber != null && parsed.volumeNumber >= 0) return parsed.volumeNumber
        val anyHash = Regex("""[#＃]\s*0*(\d{1,5})""").find(title)?.groupValues?.get(1)?.toIntOrNull()
        if (anyHash != null) return anyHash
        val anyNum = Regex("""\b0*(\d{1,4})\b""").findAll(title)
            .mapNotNull { it.groupValues[1].toIntOrNull() }
            .firstOrNull { it < 1900 }
        return anyNum ?: Int.MAX_VALUE
    }

    /**
     * Natural alphanumeric comparator so "Edição 2" always comes before "Edição 10".
     */
    fun naturalCompare(a: String, b: String): Int {
        val tokensA = naturalTokenRegex.findAll(normalizeAsciiLower(a)).map { it.value }.toList()
        val tokensB = naturalTokenRegex.findAll(normalizeAsciiLower(b)).map { it.value }.toList()
        val limit = minOf(tokensA.size, tokensB.size)
        for (i in 0 until limit) {
            val ta = tokensA[i]
            val tb = tokensB[i]
            val na = ta.toLongOrNull()
            val nb = tb.toLongOrNull()
            val cmp = if (na != null && nb != null) na.compareTo(nb) else ta.compareTo(tb)
            if (cmp != 0) return cmp
        }
        return tokensA.size.compareTo(tokensB.size)
    }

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

    /**
     * Computes the clean subfolder/series name for any comic by removing issue numbers and `#number` suffixes
     * (e.g. "Batman #01", "Batman #02", "Batman 03", "Batman - 04 (2020)" -> all resolve to "Batman").
     */
    fun extractCleanFolderName(rawTitle: String, fallbackSeries: String = ""): String {
        val candidate = rawTitle.trim().ifBlank { fallbackSeries.trim() }
        if (candidate.isBlank()) return "Avulsos"

        val stripped = stripIssueNumberAndNoise(candidate)
        if (stripped.isNotBlank() && stripped.lowercase() !in genericFolderNames) {
            return stripped
        }

        val fallbackStripped = stripIssueNumberAndNoise(fallbackSeries.trim())
        if (fallbackStripped.isNotBlank() && fallbackStripped.lowercase() !in genericFolderNames) {
            return fallbackStripped
        }

        return candidate.ifBlank { "Avulsos" }
    }

    /**
     * Builds the canonical hierarchical folder path saved in Room and Firebase Firestore
     * (e.g. "Batman / Batman: Ano Um" or "Batman").
     */
    fun buildHierarchicalFolderPath(rawTitle: String, fallbackSeries: String = ""): String {
        val cleanSeries = extractCleanFolderName(rawTitle, fallbackSeries)
        val franchise = detectKnownFranchise(rawTitle, cleanSeries)
        return if (franchise != null && !franchise.equals(cleanSeries, ignoreCase = true)) {
            "$franchise / $cleanSeries"
        } else {
            cleanSeries
        }
    }

    private fun stripIssueNumberAndNoise(input: String): String {
        if (input.isBlank()) return ""
        val withoutExt = input
            .substringAfterLast('/')
            .substringAfterLast('\\')
            .replace(Regex("""(?i)\.(cbz|cbr|pdf|mobi|prc|azw3?|epub|zip|rar)$"""), "")

        val normalized = withoutExt
            .replace('_', ' ')
            .let { bracketNoiseRegex.replace(it, " ") }
            .let { yearRegex.replace(it, " ") }
            .replace(multiSpaceRegex, " ")
            .trim(' ', '-', '–', ':', ',', '.')

        if (normalized.lowercase() in preservedNumberTitles) {
            return normalized
        }

        // 1. Strip `#number` or `＃number` (e.g. "Batman #01", "Homem-Aranha #12 - Saga")
        val afterHash = hashNumberRegex.replace(normalized, "").trim(' ', '-', '–', ':', ',', '.')
        if (afterHash.length >= 2 && afterHash != normalized) {
            return stripTrailingNumberLoop(afterHash)
        }

        // 2. Strip explicit volume/issue markers (e.g. "Invencível Vol. 02", "Naruto Cap. 15", "X-Men Nº 4")
        val afterExplicit = volumeExplicitRegex.replace(normalized, "").trim(' ', '-', '–', ':', ',', '.')
        if (afterExplicit.length >= 2 && afterExplicit != normalized) {
            return stripTrailingNumberLoop(afterExplicit)
        }

        // 3. Strip trailing issue numbers (e.g. "Watchmen 01", "Sandman - 04", "One Piece 104")
        return stripTrailingNumberLoop(normalized)
    }

    private fun stripTrailingNumberLoop(input: String): String {
        var current = input.trim(' ', '-', '–', ':', ',', '.')
        repeat(2) {
            if (current.lowercase() in preservedNumberTitles) return current
            val match = trailingRangeOrNumberRegex.find(current) ?: return current
            val prefix = match.groupValues[1].trim(' ', '-', '–', ':', ',', '.')
            val num = match.groupValues[2].toIntOrNull()
            if (prefix.length >= 2 && num != null && num < 1900) {
                current = prefix
            } else {
                return current
            }
        }
        return current
    }

    fun parseFilename(rawFileName: String): ParsedComicInfo {
        val withoutExt = rawFileName
            .substringAfterLast('/')
            .substringAfterLast('\\')
            .replace(Regex("""(?i)\.(cbz|cbr|pdf|mobi|prc|azw3?|epub|zip|rar)$"""), "")

        val normalized = withoutExt
            .replace('_', ' ')
            .replace(Regex("""(?<=\p{L})\.(?=\p{L})"""), " ")
            .let { bracketNoiseRegex.replace(it, " ") }
            .replace(multiSpaceRegex, " ")
            .trim()
            .ifBlank { "Quadrinho Sem Título" }

        // Check `#number` first (e.g., "Batman #01", "Homem-Aranha #12")
        val hashMatch = hashNumberRegex.find(normalized)
        if (hashMatch != null) {
            val volNum = hashMatch.groupValues[1].toIntOrNull()
            val cleanSeries = extractCleanFolderName(normalized)
            return ParsedComicInfo(
                title = normalized,
                seriesName = cleanSeries,
                volumeNumber = volNum
            )
        }

        // Check explicit volume/issue marker (Vol., v., Cap., Ed., Nº, Issue)
        val explicitMatch = volumeExplicitRegex.find(normalized)
        if (explicitMatch != null) {
            val volNum = explicitMatch.groupValues[1].toIntOrNull()
            val cleanSeries = extractCleanFolderName(normalized)
            return ParsedComicInfo(
                title = normalized,
                seriesName = cleanSeries,
                volumeNumber = volNum
            )
        }

        // Check trailing issue number (e.g., "Watchmen 01" or "Sandman - 04 (1992)")
        val trailingMatch = trailingRangeOrNumberRegex.find(normalized)
        if (trailingMatch != null) {
            val possibleSeries = trailingMatch.groupValues[1].trim(' ', '-', '–', ':')
            val volNum = trailingMatch.groupValues[2].toIntOrNull()
            // Avoid mistaking a 4-digit year like 1986 or 2024 as a volume number
            if (possibleSeries.length >= 2 && volNum != null && volNum < 1900 &&
                normalized.lowercase() !in preservedNumberTitles
            ) {
                return ParsedComicInfo(
                    title = normalized,
                    seriesName = extractCleanFolderName(possibleSeries),
                    volumeNumber = volNum
                )
            }
        }

        val cleanTitle = extractCleanFolderName(normalized)
        return ParsedComicInfo(
            title = normalized,
            seriesName = cleanTitle,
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
