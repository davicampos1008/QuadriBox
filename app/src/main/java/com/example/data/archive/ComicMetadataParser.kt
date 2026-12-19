package com.example.data.archive

data class ParsedComicInfo(
    val title: String,
    val seriesName: String,
    val volumeNumber: Int?
)

data class FolderAssignment(
    val folderName: String,
    val volumeNumber: Int?
)

object ComicMetadataParser {
    private val bracketNoiseRegex = Regex(
        """(?iu)[\[(]([^\])]*?(scan|scans|digital|cbr|cbz|pdf|mobi|epub|azw3|hq|hqs|br|pt-br|ptbr|ingl[eê]s|english|eng|portugu[eê]s|traduzido|espanhol|raw|hd|web|rip|empire|minutemen|zone|completo|completa|remastered)[^\])]*?)[\])]"""
    )
    private val standaloneNoiseTagRegex = Regex(
        """(?iu)(?:^|[\s\-–_:|/,(\[])\b(?:ingl[eê]s|english|eng|pt[\-\s]?br|ptbr|portugu[eê]s|traduzido|tradu[cç][aã]o|espanhol|spanish|scan|scans|digital|web[\-\s]?rip|hd|hq|hqs|cbr|cbz|pdf|completo|completa|remastered|raw)\b(?=[\s\-–_:|/,)\]]|$)"""
    )
    private val hashOrSymbolNumberRegex = Regex("""(?iu)\s*[#＃*@]+\s*0*(\d{1,5})[*#＃@]*(?:\s*(?:de|of|/)\s*\d{1,5})?\b.*$""")
    private val volumeExplicitRegex = Regex("""(?iu)[\s\-–_:,\[]*\b(?:vol(?:ume)?\.?|v\.?|cap(?:[íi]tulo)?\.?|ed(?:i[çc][ãa]o)?\.?|n[º°o]\.?|num(?:ero)?\.?|tomo|tome|book|issue|parte|pt\.?)\s*[#＃*@]?\s*0*(\d{1,5})[*#＃@]?\b.*$""")
    private val trailingRangeOrNumberRegex = Regex("""^(.*?)[\s\-–_:]+[#＃*@]*0*(\d{1,4})[*#＃@]*(?:\s*(?:de|of|/|-)\s*\d{1,4})?(?:\s*\(\d{4}\))?$""")
    private val yearRegex = Regex("""\s*\(\d{4}\)\s*""")
    private val multiSpaceRegex = Regex("""\s+""")
    private val decorativeSymbolRegex = Regex("""[*#＃@~•·|№]""")
    private val genericFolderNames = setOf(
        "avulsos", "google drive", "meu drive", "pasta do drive",
        "pasta compartilhada", "link do drive", "links online", "dispositivo"
    )
    private val issueKeywordTokens = setOf(
        "vol", "volume", "v", "cap", "capitulo", "ed", "edicao",
        "n", "no", "num", "numero", "tomo", "tome", "book", "issue",
        "parte", "pt", "ch", "chapter", "ep", "episodio"
    )
    private val titleCaseSmallWords = setOf(
        "de", "da", "do", "dos", "das", "e", "o", "a", "os", "as", "em", "no", "na",
        "of", "the", "and", "in", "on", "to", "for", "of", "vs", "x"
    )
    private val preservedNumberTitles = setOf("mob psycho 100", "20th century boys", "300", "100 bullets", "100 balas")
    private val naturalTokenRegex = Regex("""(\d+|\D+)""")

    private val numberTokenRegex = Regex(
        """(?iu)^([#＃*@~•(\[\-–—+°º№]*)(?:(?:vol(?:ume)?|v|cap(?:[íi]tulo)?|ed(?:i[çc][ãa]o)?|n[º°o]?|num(?:ero)?|tomo|tome|book|issue|parte|pt)\.?\s*[#＃*@\-–—:]?\s*)?(\d{1,5})(?:(?:\s*(?:de|of|/|-)\s*\d{1,5}))?([#＃*@~•)\]\-–—°º.,:;!?]*)$"""
    )
    private val volumeOnlyRegex = Regex(
        """(?iu)^[\s#＃*@~•·(\[\-–—+°º№]*(?:(?:vol(?:ume)?|v|cap(?:[íi]tulo)?|ch(?:apter)?|ed(?:i[çc][ãa]o)?|n[º°o]?|num(?:ero)?|tomo|tome|book|livro|issue|parte|pt|ep(?:is[óo]dio)?)\.?\s*[#＃*@\-–—:°º№]*\s*)?\d{1,5}(?:[.,]\d{1,2})?(?:\s*(?:a|ao|de|of|/|-|–|—)\s*\d{1,5}(?:[.,]\d{1,2})?)?[\s#＃*@~•·)\]\-–—°º№.,:;!?]*$"""
    )
    private val pureVolumeNumberExtractRegex = Regex(
        """(?iu)^[\s#＃*@~•·(\[\-–—+°º№]*(?:(?:vol(?:ume)?|v|cap(?:[íi]tulo)?|ch(?:apter)?|ed(?:i[çc][ãa]o)?|n[º°o]?|num(?:ero)?|tomo|tome|book|livro|issue|parte|pt|ep(?:is[óo]dio)?)\.?\s*[#＃*@\-–—:°º№]*\s*)?0*(\d{1,5})(?:[.,]\d{1,2})?(?:\s*(?:a|ao|de|of|/|-|–|—)\s*\d{1,5}(?:[.,]\d{1,2})?)?[\s#＃*@~•·)\]\-–—°º№.,:;!?]*$"""
    )
    private val pureSymbolTokenRegex = Regex("""^[\s*#＃@~•·|\-–—_:/\\.,;!?+=\[\]()°º№]+$""")

    private data class FranchiseRule(
        val canonicalName: String,
        val regex: Regex
    )

    private val franchiseRules: List<FranchiseRule> = listOf(
        FranchiseRule("Batman", Regex("""\b(batman|cavaleiro das trevas|dark knight|detective comics|batgirl|batwoman|batfamilia|bat-familia|gotham)\b""")),
        FranchiseRule("Homem-Aranha", Regex("""\b(homem[\s\-]*aranha|spider[\s\-]*man|spiderman|teia do aranha|aranhaverso|spider[\s\-]*verse|miles morales)\b""")),
        FranchiseRule("Vingadores", Regex("""\b(vingadores|avengers)\b""")),
        FranchiseRule("X-Men", Regex("""\b(x[\s\-]*men|novos mutantes|new mutants|x[\s\-]*force|x[\s\-]*factor|dinastia x|potencias de x|house of x)\b""")),
        FranchiseRule("Cable", Regex("""\b(cable)\b""")),
        FranchiseRule("Thunderbolts", Regex("""\b(thunderbolts?)\b""")),
        FranchiseRule("Superman", Regex("""\b(superman|super[\s\-]*homem|homem de aco|man of steel|action comics)\b""")),
        FranchiseRule("Supergirl", Regex("""\b(supergirl)\b""")),
        FranchiseRule("Liga da Justiça", Regex("""\b(liga da justica|justice league|sociedade da justica|jla)\b""")),
        FranchiseRule("Wolverine", Regex("""\b(wolverine|velho logan|old man logan|arma x)\b""")),
        FranchiseRule("Deadpool", Regex("""\b(deadpool)\b""")),
        FranchiseRule("Demolidor", Regex("""\b(demolidor|daredevil)\b""")),
        FranchiseRule("Quarteto Fantástico", Regex("""\b(quarteto fantastico|fantastic four)\b""")),
        FranchiseRule("Capitão América", Regex("""\b(capitao america|captain america)\b""")),
        FranchiseRule("Homem de Ferro", Regex("""\b(homem de ferro|iron man)\b""")),
        FranchiseRule("Thor", Regex("""\b(thor)\b""")),
        FranchiseRule("Hulk", Regex("""\b(hulk)\b""")),
        FranchiseRule("Flash", Regex("""\b(the flash|flash(?!\s*gordon))\b""")),
        FranchiseRule("Lanterna Verde", Regex("""\b(lanterna verde|green lantern)\b""")),
        FranchiseRule("Mulher-Maravilha", Regex("""\b(mulher[\s\-]*maravilha|wonder woman)\b""")),
        FranchiseRule("Aquaman", Regex("""\b(aquaman)\b""")),
        FranchiseRule("Shazam", Regex("""\b(shazam)\b""")),
        FranchiseRule("Arqueiro Verde", Regex("""\b(arqueiro verde|green arrow)\b""")),
        FranchiseRule("Asa Noturna", Regex("""\b(asa noturna|nightwing)\b""")),
        FranchiseRule("Coringa", Regex("""\b(coringa|joker)\b""")),
        FranchiseRule("Arlequina", Regex("""\b(arlequina|harley quinn)\b""")),
        FranchiseRule("Jovens Titãs", Regex("""\b(jovens titas|novos titas|teen titans)\b""")),
        FranchiseRule("Constantine", Regex("""\b(constantine|hellblazer)\b""")),
        FranchiseRule("Cavaleiro da Lua", Regex("""\b(cavaleiro da lua|moon knight)\b""")),
        FranchiseRule("Surfista Prateado", Regex("""\b(surfista prateado|silver surfer)\b""")),
        FranchiseRule("Capitã Marvel", Regex("""\b(capita marvel|captain marvel|ms\.?\s*marvel)\b""")),
        FranchiseRule("Viúva Negra", Regex("""\b(viuva negra|black widow)\b""")),
        FranchiseRule("Gavião Arqueiro", Regex("""\b(gaviao arqueiro|hawkeye)\b""")),
        FranchiseRule("Homem-Formiga", Regex("""\b(homem[\s\-]*formiga|ant[\s\-]*man)\b""")),
        FranchiseRule("Defensores", Regex("""\b(defensores|defenders)\b""")),
        FranchiseRule("Eternos", Regex("""\b(eternos|eternals)\b""")),
        FranchiseRule("Inumanos", Regex("""\b(inumanos|inhumans)\b""")),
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

    private data class TitleToken(
        val displayText: String,
        val normalizedKey: String,
        val isNumber: Boolean,
        val numericValue: Int? = null,
        val hadExplicitIssueMarker: Boolean = false
    )

    private data class TokenizedTitle(
        val id: Long,
        val rawTitle: String,
        val tokens: List<TitleToken>,
        val skeletonKey: String
    )

    private fun normalizeAsciiLower(text: String): String {
        val decomposed = java.text.Normalizer.normalize(text, java.text.Normalizer.Form.NFD)
        return decomposed
            .replace(Regex("""\p{InCombiningDiacriticalMarks}+"""), "")
            .lowercase()
            .trim()
    }

    private fun normalizeFolderLookupKey(text: String): String {
        return normalizeAsciiLower(text)
            .replace(Regex("""[^a-z0-9]+"""), " ")
            .replace(multiSpaceRegex, " ")
            .trim()
    }

    private fun preprocessForTokenizing(raw: String): String {
        val withoutExt = raw
            .substringAfterLast('/')
            .substringAfterLast('\\')
            .replace(Regex("""(?i)\.(cbz|cbr|pdf|mobi|prc|azw3?|epub|zip|rar)$"""), "")

        return withoutExt
            .replace('_', ' ')
            .replace(Regex("""(?<=[\p{L}])([#＃*@]+)(?=\d)"""), " $1")
            .replace(Regex("""(?<=\d)([#＃*@]+)(?=[\p{L}])"""), "$1 ")
            .let { bracketNoiseRegex.replace(it, " ") }
            .let { yearRegex.replace(it, " ") }
            .let { standaloneNoiseTagRegex.replace(it, " ") }
            .replace(Regex("""\s*\(\s*\)\s*|\s*\[\s*]\s*"""), " ")
            .replace(multiSpaceRegex, " ")
            .trim(' ', '-', '–', '—', ':', ',', '.', '*', '#', '＃', '@', '/', '|')
    }

    private fun tokenizeTitle(id: Long, rawTitle: String): TokenizedTitle {
        val cleaned = preprocessForTokenizing(rawTitle)
        val rawParts = cleaned.split(multiSpaceRegex).filter { it.isNotBlank() }
        val result = mutableListOf<TitleToken>()

        var i = 0
        while (i < rawParts.size) {
            val part = rawParts[i]
            if (pureSymbolTokenRegex.matches(part)) {
                i++
                continue
            }

            // Check if this token is a standalone issue keyword ("Vol.", "Cap.", "Ed.", "Nº") followed by a number
            val plainWordNorm = normalizeAsciiLower(part.trim('.', ':', '-', '*', '#', '＃', '@', 'º', '°'))
            if (plainWordNorm in issueKeywordTokens && i + 1 < rawParts.size) {
                val nextMatch = numberTokenRegex.matchEntire(rawParts[i + 1])
                if (nextMatch != null) {
                    val digits = nextMatch.groupValues[2]
                    val numVal = digits.toIntOrNull()
                    if (numVal != null) {
                        result.add(
                            TitleToken(
                                displayText = digits,
                                normalizedKey = "<N>",
                                isNumber = true,
                                numericValue = numVal,
                                hadExplicitIssueMarker = true
                            )
                        )
                        i += 2
                        continue
                    }
                }
            }

            val numMatch = numberTokenRegex.matchEntire(part)
            if (numMatch != null) {
                val prefixSym = numMatch.groupValues[1]
                val digits = numMatch.groupValues[2]
                val suffixSym = numMatch.groupValues[3]
                val numVal = digits.toIntOrNull()
                if (numVal != null) {
                    val hadSymbol = prefixSym.any { it in "#＃*@([°º№" } ||
                        suffixSym.any { it in "#＃*@)]°º" } ||
                        part.length > digits.length + prefixSym.length + suffixSym.length
                    result.add(
                        TitleToken(
                            displayText = digits,
                            normalizedKey = "<N>",
                            isNumber = true,
                            numericValue = numVal,
                            hadExplicitIssueMarker = hadSymbol
                        )
                    )
                    i++
                    continue
                }
            }

            // Regular word token: strip attached *, #, @, etc. while keeping internal hyphens (Homem-Aranha, X-Men)
            val displayWord = decorativeSymbolRegex.replace(part, "")
                .trim(' ', '(', ')', '[', ']', ',', ';', '/', '\\', '-', '–', '—', ':')
            val normWord = normalizeAsciiLower(displayWord)
                .replace(Regex("""[^a-z0-9\-]"""), "")
                .trim('-')
            if (displayWord.isNotBlank() && normWord.isNotBlank()) {
                result.add(
                    TitleToken(
                        displayText = displayWord,
                        normalizedKey = normWord,
                        isNumber = false
                    )
                )
            }
            i++
        }

        val skeletonKey = result.joinToString("|") { if (it.isNumber) "<N>" else it.normalizedKey }
        return TokenizedTitle(
            id = id,
            rawTitle = rawTitle,
            tokens = result,
            skeletonKey = skeletonKey
        )
    }

    /**
     * Analyzes the ENTIRE comic collection to group similar titles into clean folders by detecting
     * which number positions alternate across volumes vs. which numbers are fixed parts of the title:
     * - "Thunderbolts 037 INGLÊS", "Thunderbolts 038 INGLÊS", "Thunderbolts 040 INGLÊS" -> Folder "Thunderbolts", volumes 37, 38, 40
     * - "Homem-Aranha 2099 #01", "Homem-Aranha 2099 #02" -> Folder "Homem-Aranha 2099" (2099 stays, #01 and #02 removed!), volumes 1, 2
     * - "100 Balas *01*", "100 Balas @02" -> Folder "100 Balas" (100 stays, *01* and @02 removed!), volumes 1, 2
     * - "Guerra Civil 01 Especial", "Guerra Civil 02 Especial" -> Folder "Guerra Civil Especial", volumes 1, 2
     */
    fun resolveCollectionFolderAssignments(items: List<Pair<Long, String>>): Map<Long, FolderAssignment> {
        if (items.isEmpty()) return emptyMap()

        val tokenized = items.map { (id, rawTitle) -> tokenizeTitle(id, rawTitle) }
        val bySkeleton = tokenized.groupBy { it.skeletonKey }

        val preliminary = HashMap<Long, FolderAssignment>(items.size)
        val establishedFolderDisplayByKey = HashMap<String, String>()
        val singletons = mutableListOf<TokenizedTitle>()

        // Pass 1: Multi-item skeleton groups -> drop ONLY numeric slots whose values actually vary across volumes!
        for ((skeleton, group) in bySkeleton) {
            if (skeleton.isBlank() || group.size < 2) {
                singletons.addAll(group)
                continue
            }

            val tokenCount = group.first().tokens.size
            val varyingSlotIndices = mutableSetOf<Int>()
            for (idx in 0 until tokenCount) {
                if (!group.first().tokens[idx].isNumber) continue
                val distinctNums = group.mapNotNull { it.tokens.getOrNull(idx)?.numericValue }.toSet()
                if (distinctNums.size >= 2) {
                    varyingSlotIndices.add(idx)
                }
            }

            // Pick a representative display name (preferring mixed-case over ALL CAPS)
            val candidateDisplayNames = group.map { item ->
                item.tokens
                    .filterIndexed { idx, _ -> idx !in varyingSlotIndices }
                    .joinToString(" ") { it.displayText }
                    .let { finalizeDisplayFolderName(it) }
            }.filter { it.isNotBlank() }

            val chosenDisplay = pickBestDisplayName(candidateDisplayNames)
                .ifBlank { extractCleanFolderName(group.first().rawTitle) }
            val lookupKey = normalizeFolderLookupKey(chosenDisplay)
            val canonicalDisplay = establishedFolderDisplayByKey.getOrPut(lookupKey) { chosenDisplay }

            // Use the rightmost varying slot as the primary ascending issue/volume number (handles e.g. Vol 1..N)
            val primaryVolSlot = varyingSlotIndices.maxOrNull()
            for (item in group) {
                val vol = primaryVolSlot?.let { item.tokens.getOrNull(it)?.numericValue }
                    ?: extractFallbackIssueNumber(item)
                preliminary[item.id] = FolderAssignment(
                    folderName = canonicalDisplay,
                    volumeNumber = vol
                )
            }
        }

        // Pass 2: Match singletons into existing multi-item folders OR group singletons sharing a clean prefix before an issue number
        // (e.g., "Batman #01 - Ano Um" + "Batman #02 - O Retorno", or "Thunderbolts" alongside "Thunderbolts 001..040")
        val unresolvedSingles = mutableListOf<TokenizedTitle>()
        for (item in singletons) {
            val fullText = item.tokens.joinToString(" ") { it.displayText }
            val fullKey = normalizeFolderLookupKey(fullText)
            val cleanText = extractCleanFolderName(item.rawTitle)
            val cleanKey = normalizeFolderLookupKey(cleanText)

            val matchedExisting = establishedFolderDisplayByKey[fullKey]
                ?: establishedFolderDisplayByKey[cleanKey]
                ?: findPrefixMatchInEstablished(item, establishedFolderDisplayByKey)

            if (matchedExisting != null) {
                preliminary[item.id] = FolderAssignment(
                    folderName = matchedExisting,
                    volumeNumber = extractFallbackIssueNumber(item)
                )
            } else {
                unresolvedSingles.add(item)
            }
        }

        // Check if 2+ remaining singletons share the same clean prefix before an explicit/numeric issue token
        // (handles varying episode subtitles like "Spawn #01 - Origens" and "Spawn #02 - Maldição")
        val prefixCandidates = HashMap<String, MutableList<Pair<TokenizedTitle, Int?>>>()
        for (item in unresolvedSingles) {
            val (prefix, issueNum) = extractPrefixBeforeIssueToken(item)
            val prefixKey = normalizeFolderLookupKey(prefix)
            if (prefixKey.length >= 2 && prefixKey !in genericFolderNames) {
                prefixCandidates.getOrPut(prefixKey) { mutableListOf() }.add(item to issueNum)
            }
        }

        val mergedByPrefixIds = HashSet<Long>()
        for ((prefixKey, entries) in prefixCandidates) {
            if (entries.size < 2) continue
            val distinctNums = entries.mapNotNull { it.second }.toSet()
            if (distinctNums.size < 2) continue

            val displayCandidates = entries.map { (item, _) ->
                finalizeDisplayFolderName(extractPrefixBeforeIssueToken(item).first)
            }.filter { it.isNotBlank() }
            val canonicalDisplay = establishedFolderDisplayByKey.getOrPut(prefixKey) {
                pickBestDisplayName(displayCandidates)
            }
            for ((item, issueNum) in entries) {
                preliminary[item.id] = FolderAssignment(
                    folderName = canonicalDisplay,
                    volumeNumber = issueNum ?: extractFallbackIssueNumber(item)
                )
                mergedByPrefixIds.add(item.id)
            }
        }

        // Pass 3: Truly standalone single comics
        for (item in unresolvedSingles) {
            if (item.id in mergedByPrefixIds) continue
            val cleaned = finalizeDisplayFolderName(extractCleanFolderName(item.rawTitle))
                .ifBlank { "Avulsos" }
            val key = normalizeFolderLookupKey(cleaned)
            val canonical = establishedFolderDisplayByKey.getOrPut(key) { cleaned }
            preliminary[item.id] = FolderAssignment(
                folderName = canonical,
                volumeNumber = extractFallbackIssueNumber(item)
            )
        }

        return preliminary
    }

    private fun findPrefixMatchInEstablished(
        item: TokenizedTitle,
        established: Map<String, String>
    ): String? {
        val (prefix, _) = extractPrefixBeforeIssueToken(item)
        if (prefix.isBlank()) return null
        val key = normalizeFolderLookupKey(prefix)
        return established[key]
    }

    private fun extractPrefixBeforeIssueToken(item: TokenizedTitle): Pair<String, Int?> {
        // First prefer an explicit issue marker (#01, *02*, @03, Vol. 04)
        val explicitIdx = item.tokens.indexOfFirst { it.isNumber && it.hadExplicitIssueMarker }
        if (explicitIdx >= 1) {
            val prefix = item.tokens.subList(0, explicitIdx).joinToString(" ") { it.displayText }
            return prefix to item.tokens[explicitIdx].numericValue
        }
        // Otherwise look for a non-year number (< 1900) after at least 1 word token
        val numIdx = item.tokens.indexOfLast { tok ->
            tok.isNumber && (tok.numericValue ?: Int.MAX_VALUE) < 1900
        }
        if (numIdx >= 1) {
            val prefix = item.tokens.subList(0, numIdx).joinToString(" ") { it.displayText }
            return prefix to item.tokens[numIdx].numericValue
        }
        return "" to null
    }

    private fun extractFallbackIssueNumber(item: TokenizedTitle): Int? {
        val explicit = item.tokens.lastOrNull { it.isNumber && it.hadExplicitIssueMarker }?.numericValue
        if (explicit != null) return explicit
        val nonYear = item.tokens.lastOrNull { it.isNumber && (it.numericValue ?: Int.MAX_VALUE) < 1900 }?.numericValue
        if (nonYear != null) return nonYear
        return parseFilename(item.rawTitle).volumeNumber
    }

    private fun finalizeDisplayFolderName(raw: String): String {
        val cleaned = decorativeSymbolRegex.replace(raw, " ")
            .replace(multiSpaceRegex, " ")
            .trim(' ', '-', '–', '—', ':', ',', '.', '/', '|', '(', ')', '[', ']')
        if (cleaned.isBlank()) return ""
        val hasLower = cleaned.any { it.isLowerCase() }
        val hasUpper = cleaned.any { it.isUpperCase() }
        // Convert screaming ALL CAPS (e.g., "THUNDERBOLTS") to crisp Title Case
        if (hasUpper && !hasLower && cleaned.length > 3) {
            return cleaned.split(' ').mapIndexed { idx, word ->
                val lower = word.lowercase()
                if (idx > 0 && lower in titleCaseSmallWords) {
                    lower
                } else {
                    lower.replaceFirstChar { ch -> ch.titlecase() }
                }
            }.joinToString(" ")
        }
        return cleaned
    }

    private fun pickBestDisplayName(candidates: List<String>): String {
        if (candidates.isEmpty()) return ""
        return candidates.firstOrNull { name ->
            name.any { it.isUpperCase() } && name.any { it.isLowerCase() }
        } ?: candidates.first()
    }

    /**
     * Detects a well-known comic/manga franchise (e.g. "Cable", "Thunderbolts", "Vingadores", "X-Men").
     * When multiple names appear in the same title (e.g. "Cable & Deadpool" or "Vingadores vs X-Men"),
     * always picks the FIRST franchise name appearing in the title!
     */
    fun detectKnownFranchise(rawTitle: String, fallbackSeries: String = ""): String? {
        val normTitle = normalizeAsciiLower(rawTitle)
        if (normTitle.isNotBlank()) {
            val earliestInTitle = franchiseRules
                .mapNotNull { rule ->
                    rule.regex.find(normTitle)?.let { match -> Triple(match.range.first, -match.value.length, rule.canonicalName) }
                }
                .minWithOrNull(compareBy<Triple<Int, Int, String>> { it.first }.thenBy { it.second })
            if (earliestInTitle != null) return earliestInTitle.third
        }
        val normFallback = normalizeAsciiLower(fallbackSeries)
        if (normFallback.isNotBlank()) {
            val earliestInFallback = franchiseRules
                .mapNotNull { rule ->
                    rule.regex.find(normFallback)?.let { match -> Triple(match.range.first, -match.value.length, rule.canonicalName) }
                }
                .minWithOrNull(compareBy<Triple<Int, Int, String>> { it.first }.thenBy { it.second })
            if (earliestInFallback != null) return earliestInFallback.third
        }
        return null
    }

    /**
     * Extracts a shared root prefix before `:`, ` - `, ` & `, ` vs `, etc.
     * (e.g. "Saga do Infinito: Parte A" -> "Saga do Infinito", "Cable & Deadpool" -> "Cable")
     * so multiple crossovers/arcs always group under the FIRST appearing name.
     */
    fun extractDynamicPrefix(cleanSeriesTitle: String): String? {
        val trimmed = cleanSeriesTitle.trim()
        if (trimmed.isBlank()) return null
        val separatorRegex = Regex("""(?iu)(?::|\s+-\s+|\s+–\s+|\s+—\s+|\s+&\s+|\s+vs\.?\s+|\s+/\s+|\s+\+\s+|\s+\()""")
        val firstMatch = separatorRegex.find(trimmed)
        if (firstMatch != null && firstMatch.range.first >= 3) {
            val prefix = trimmed.substring(0, firstMatch.range.first)
                .trim(' ', '-', '–', '—', ':', '&', '+', '/')
            val normPrefix = prefix.lowercase()
            if (prefix.length >= 3 && normPrefix !in genericFolderNames && !normPrefix.startsWith("o ") && !normPrefix.startsWith("a ")) {
                return prefix
            } else if (prefix.length >= 4 && normPrefix !in genericFolderNames) {
                return prefix
            }
        }
        return null
    }

    /**
     * Resolves a numeric issue/volume number from an explicit volumeNumber OR inline `#12` / `*05*` / `000`
     * so comics inside any subfolder always sort strictly from first (#0 / #1) to last (#N).
     */
    fun extractSortableIssueNumber(title: String, volumeNumber: Int?): Int {
        if (volumeNumber != null && volumeNumber >= 0) return volumeNumber
        val parsed = parseFilename(title)
        if (parsed.volumeNumber != null && parsed.volumeNumber >= 0) return parsed.volumeNumber
        val anySymbolNum = Regex("""[#＃*@]\s*0*(\d{1,5})""").find(title)?.groupValues?.get(1)?.toIntOrNull()
        if (anySymbolNum != null) return anySymbolNum
        val cleaned = preprocessForTokenizing(title)
        val anyNum = Regex("""\b0*(\d{1,4})\b""").findAll(cleaned)
            .mapNotNull { it.groupValues[1].toIntOrNull() }
            .lastOrNull { it < 1900 }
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
     * Computes the clean subfolder/series name for a single comic by removing issue numbers,
     * language/scan noise tags ("INGLÊS", "PT-BR"), and attached symbols (*, #, @).
     */
    fun extractCleanFolderName(rawTitle: String, fallbackSeries: String = ""): String {
        val candidate = rawTitle.trim().ifBlank { fallbackSeries.trim() }
        if (candidate.isBlank()) return "Avulsos"

        val stripped = stripIssueNumberAndNoise(candidate)
        if (stripped.isNotBlank() && stripped.lowercase() !in genericFolderNames) {
            return finalizeDisplayFolderName(stripped).ifBlank { stripped }
        }

        val fallbackStripped = stripIssueNumberAndNoise(fallbackSeries.trim())
        if (fallbackStripped.isNotBlank() && fallbackStripped.lowercase() !in genericFolderNames) {
            return finalizeDisplayFolderName(fallbackStripped).ifBlank { fallbackStripped }
        }

        return finalizeDisplayFolderName(candidate).ifBlank { "Avulsos" }
    }

    /**
     * Returns true when [rawTitle] consists solely of a volume/issue number
     * (e.g. "01", "#02", "Vol. 03", "Edição 04", "005 (Scan BR)", "01-02").
     * Returns false when the title contains real descriptive words (e.g. "Batman #01", "01 - A Queda").
     */
    fun isVolumeOrNumberOnlyTitle(rawTitle: String): Boolean {
        val withoutExt = rawTitle
            .substringAfterLast('/')
            .substringAfterLast('\\')
            .replace(Regex("""(?i)\.(cbz|cbr|pdf|mobi|prc|azw3?|epub|zip|rar)$"""), "")
            .replace('_', ' ')
            .let { bracketNoiseRegex.replace(it, " ") }
            .let { standaloneNoiseTagRegex.replace(it, " ") }
            .replace(multiSpaceRegex, " ")
            .trim()
        if (withoutExt.isBlank()) return false
        return volumeOnlyRegex.matches(withoutExt)
    }

    /**
     * Renames a comic inside its containing [folderName] to "<folderName> <title>" ONLY when
     * the existing title is purely a volume/issue number (e.g. "01" -> "Cable 01", "Vol. 02" -> "Cable Vol. 02").
     * When the title already has non-numeric words, it is returned unchanged.
     */
    fun formatDisplayTitleForFolder(folderName: String, rawTitle: String): String {
        val cleanTitle = rawTitle
            .substringAfterLast('/')
            .substringAfterLast('\\')
            .replace(Regex("""(?i)\.(cbz|cbr|pdf|mobi|prc|azw3?|epub|zip|rar)$"""), "")
            .replace('_', ' ')
            .replace(multiSpaceRegex, " ")
            .trim()
            .ifBlank { return rawTitle.trim() }

        val cleanFolder = folderName.trim()
        if (cleanFolder.isBlank() ||
            cleanFolder.lowercase() in genericFolderNames ||
            cleanFolder.equals("Downloads dos Sites", ignoreCase = true)
        ) {
            return cleanTitle
        }
        if (!isVolumeOrNumberOnlyTitle(cleanTitle)) {
            return cleanTitle
        }
        if (cleanTitle.equals(cleanFolder, ignoreCase = true) ||
            cleanTitle.startsWith("$cleanFolder ", ignoreCase = true)
        ) {
            return cleanTitle
        }
        return "$cleanFolder $cleanTitle"
    }

    /**
     * Extracts ALL meaningful nested folder path segments from [folderPath]
     * (e.g. "Marvel / Individual / Homem-Aranha" -> ["Marvel", "Individual", "Homem-Aranha"],
     * stripping virtual Drive root labels like "Compartilhados comigo" or "Meu Drive").
     */
    fun extractFolderPathSegments(folderPath: String, fallbackSeries: String = ""): List<String> {
        val rawSegments = folderPath
            .replace('\\', '/')
            .split('/')
            .map { it.trim() }
            .filter { it.isNotBlank() }

        val meaningfulFromPath = rawSegments.filter { seg ->
            seg.lowercase() !in genericFolderNames &&
                !seg.equals("compartilhados comigo", ignoreCase = true)
        }
        if (meaningfulFromPath.isNotEmpty()) {
            return meaningfulFromPath
        }

        val fallbackSegments = fallbackSeries
            .replace('\\', '/')
            .split('/')
            .map { it.trim() }
            .filter { seg ->
                seg.isNotBlank() &&
                    seg.lowercase() !in genericFolderNames &&
                    !seg.equals("compartilhados comigo", ignoreCase = true)
            }
        if (fallbackSegments.isNotEmpty()) {
            return fallbackSegments
        }

        val leafAny = rawSegments.lastOrNull()
            ?: fallbackSeries.trim().takeIf { it.isNotBlank() }
            ?: "Avulsos"
        return listOf(leafAny)
    }

    /**
     * Extracts the immediate containing folder name from [folderPath]
     * (e.g. "HQs / Marvel / Cable" -> "Cable", "Batman - Ano Um" -> "Batman - Ano Um"),
     * without franchise or title-based re-division.
     */
    fun extractContainingFolderName(folderPath: String, fallbackSeries: String = ""): String {
        return extractFolderPathSegments(folderPath, fallbackSeries).lastOrNull() ?: "Avulsos"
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
        val normalized = preprocessForTokenizing(input)
        if (normalized.isBlank()) return ""

        if (normalized.lowercase() in preservedNumberTitles) {
            return normalized
        }

        // 1. Strip `#number`, `*number*`, `@number` (e.g. "Batman #01", "X-Men *02*", "Homem-Aranha @12")
        val afterSymbol = hashOrSymbolNumberRegex.replace(normalized, "").trim(' ', '-', '–', '—', ':', ',', '.', '*', '#', '@')
        if (afterSymbol.length >= 2 && afterSymbol != normalized) {
            return stripTrailingNumberLoop(afterSymbol)
        }

        // 2. Strip explicit volume/issue markers (e.g. "Invencível Vol. 02", "Naruto Cap. 15", "X-Men Nº 4")
        val afterExplicit = volumeExplicitRegex.replace(normalized, "").trim(' ', '-', '–', '—', ':', ',', '.', '*', '#', '@')
        if (afterExplicit.length >= 2 && afterExplicit != normalized) {
            return stripTrailingNumberLoop(afterExplicit)
        }

        // 3. Strip trailing issue numbers (e.g. "Thunderbolts 040", "Watchmen 01", "Sandman - 04")
        return stripTrailingNumberLoop(normalized)
    }

    private fun stripTrailingNumberLoop(input: String): String {
        var current = decorativeSymbolRegex.replace(input, " ")
            .replace(multiSpaceRegex, " ")
            .trim(' ', '-', '–', '—', ':', ',', '.')
        repeat(2) {
            if (current.lowercase() in preservedNumberTitles) return current
            val match = trailingRangeOrNumberRegex.find(current) ?: return current
            val prefix = match.groupValues[1].trim(' ', '-', '–', '—', ':', ',', '.')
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

        val cleanedForNum = preprocessForTokenizing(normalized)

        // Check `#number`, `*number*`, `@number` first
        val symbolMatch = hashOrSymbolNumberRegex.find(cleanedForNum)
        if (symbolMatch != null) {
            val volNum = symbolMatch.groupValues[1].toIntOrNull()
            val cleanSeries = extractCleanFolderName(normalized)
            return ParsedComicInfo(
                title = normalized,
                seriesName = cleanSeries,
                volumeNumber = volNum
            )
        }

        // Check explicit volume/issue marker (Vol., v., Cap., Ed., Nº, Issue)
        val explicitMatch = volumeExplicitRegex.find(cleanedForNum)
        if (explicitMatch != null) {
            val volNum = explicitMatch.groupValues[1].toIntOrNull()
            val cleanSeries = extractCleanFolderName(normalized)
            return ParsedComicInfo(
                title = normalized,
                seriesName = cleanSeries,
                volumeNumber = volNum
            )
        }

        // Check trailing issue number after stripping language/scan tags (e.g. "Thunderbolts 040 INGLÊS" -> 40)
        val trailingMatch = trailingRangeOrNumberRegex.find(cleanedForNum)
        if (trailingMatch != null) {
            val possibleSeries = trailingMatch.groupValues[1].trim(' ', '-', '–', ':')
            val volNum = trailingMatch.groupValues[2].toIntOrNull()
            if (possibleSeries.length >= 2 && volNum != null && volNum < 1900 &&
                cleanedForNum.lowercase() !in preservedNumberTitles
            ) {
                return ParsedComicInfo(
                    title = normalized,
                    seriesName = extractCleanFolderName(possibleSeries),
                    volumeNumber = volNum
                )
            }
        }

        val pureNumMatch = pureVolumeNumberExtractRegex.find(cleanedForNum)
        if (pureNumMatch != null) {
            val volNum = pureNumMatch.groupValues[1].toIntOrNull()
            return ParsedComicInfo(
                title = normalized,
                seriesName = normalized,
                volumeNumber = volNum
            )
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
