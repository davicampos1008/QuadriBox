package com.example.data.repository

import com.example.data.archive.SmartFolderMatcher
import com.example.data.local.ComicEntity
import com.example.data.local.ReadingTrailDao
import com.example.data.local.ReadingTrailEntity
import com.example.data.local.ReadingTrailStepEntity
import com.example.data.local.ReadingTrailWithSteps
import com.example.data.remote.NetworkModule
import com.example.data.remote.OpenLibraryApi
import com.example.data.remote.WikipediaApi
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.withContext

data class DiscoveredTrailStep(
    val orderIndex: Int,
    val phaseLabel: String,
    val issueTitle: String,
    val notes: String,
    val year: String,
    val coverUrl: String?,
    val searchQuery: String,
    val archiveDownloadUrl: String? = null,
    val archiveIdentifier: String? = null,
    val matchedOfflineComicId: Long? = null
)

data class DiscoveredReadingTrail(
    val title: String,
    val universeOrPublisher: String,
    val summary: String,
    val coverUrl: String?,
    val sourceQuery: String,
    val steps: List<DiscoveredTrailStep>
)

class TrailDiscoveryRepository(
    private val trailDao: ReadingTrailDao,
    private val discoveryRepository: DiscoveryRepository,
    private val ptWikiApi: WikipediaApi = NetworkModule.ptWikipediaApi,
    private val enWikiApi: WikipediaApi = NetworkModule.enWikipediaApi,
    private val openLibraryApi: OpenLibraryApi = NetworkModule.openLibraryApi
) {
    val savedTrailsFlow: Flow<List<ReadingTrailWithSteps>> = trailDao.observeAllTrailsWithSteps()

    /**
     * Searches the internet live (Wikipedia PT-BR + EN, Open Library, Jikan, Internet Archive)
     * to assemble a complete chronological reading trail for any comic campaign or saga.
     */
    suspend fun searchCampaignTrailOnline(
        rawQuery: String,
        offlineComics: List<ComicEntity>
    ): Result<DiscoveredReadingTrail> = withContext(Dispatchers.IO) {
        val cleanQuery = rawQuery.trim()
        if (cleanQuery.isBlank()) {
            return@withContext Result.failure(IllegalArgumentException("Digite o nome de uma saga ou campanha."))
        }

        runCatching {
            val englishQuery = translateCommonPortugueseSagaQuery(cleanQuery)
            val publisherHint = detectUniverseOrPublisher(cleanQuery)

            coroutineScope {
                val ptWikiJob = async { fetchWikiOverviewAndIssues(ptWikiApi, "$cleanQuery quadrinhos HQ") }
                val enWikiJob = async { fetchWikiOverviewAndIssues(enWikiApi, "$englishQuery comics storyline") }
                val openLibJob = async { fetchOpenLibraryCampaignVolumes(englishQuery, cleanQuery) }
                val archiveJob = async {
                    runCatching {
                        discoveryRepository.searchDownloadableComics(englishQuery).take(4)
                    }.getOrDefault(emptyList())
                }
                val jikanJob = async {
                    runCatching {
                        NetworkModule.jikanApi.searchManga(englishQuery, limit = 3).data.firstOrNull()
                    }.getOrNull()
                }

                val ptWiki = ptWikiJob.await()
                val enWiki = enWikiJob.await()
                val olSteps = openLibJob.await()
                val archiveMatches = archiveJob.await()
                val mangaMatch = jikanJob.await()

                val resolvedTitle = ptWiki?.title?.takeIf { isRelevantTitle(it, cleanQuery, englishQuery) }
                    ?: enWiki?.title?.takeIf { isRelevantTitle(it, cleanQuery, englishQuery) }
                    ?: cleanQuery.replaceFirstChar { it.uppercase() }

                val summary = ptWiki?.summary?.takeIf { it.isNotBlank() }
                    ?: enWiki?.summary?.takeIf { it.isNotBlank() }
                    ?: mangaMatch?.synopsis?.take(360)
                    ?: "Linha de leitura montada priorizando seu repositório local/Drive e complementada online para \"$resolvedTitle\"."

                val coverUrl = ptWiki?.coverUrl
                    ?: enWiki?.coverUrl
                    ?: olSteps.firstOrNull { !it.coverUrl.isNullOrBlank() }?.coverUrl
                    ?: mangaMatch?.images?.jpg?.largeImageUrl
                    ?: archiveMatches.firstOrNull()?.coverUrl

                val combinedRawSteps = mutableListOf<DiscoveredTrailStep>()

                // 0. ALWAYS inspect user's own repository FIRST (downloaded offline + Drive/cloud-cataloged)
                val ownedCampaignComics = findMatchingCampaignComicsInUserRepo(
                    rawQuery = cleanQuery,
                    englishQuery = englishQuery,
                    userComics = offlineComics
                )

                // 1. Add extracted storyline reading order issues from Wikipedia
                enWiki?.extractedSteps.orEmpty().forEach { combinedRawSteps.add(it) }
                ptWiki?.extractedSteps.orEmpty().forEach { combinedRawSteps.add(it) }

                // 2. Add chronological collected volumes / tie-ins from Open Library
                combinedRawSteps.addAll(olSteps)

                // 3. Add any directly downloadable open-access CBZ/CBR issues from Internet Archive
                archiveMatches.forEach { comic ->
                    combinedRawSteps.add(
                        DiscoveredTrailStep(
                            orderIndex = 0,
                            phaseLabel = "Acervo Aberto (.${comic.format})",
                            issueTitle = comic.title,
                            notes = "Disponível para leitura online ou download direto",
                            year = comic.year,
                            coverUrl = comic.coverUrl,
                            searchQuery = comic.title,
                            archiveDownloadUrl = comic.downloadUrl,
                            archiveIdentifier = comic.id
                        )
                    )
                }

                // 4. If it's a manga saga and few comic issues were found, populate sequential volumes from Jikan
                if (combinedRawSteps.size < 4 && mangaMatch != null) {
                    val mangaTitle = mangaMatch.titleEnglish?.takeIf { it.isNotBlank() }
                        ?: mangaMatch.title.orEmpty()
                    val volCount = (mangaMatch.volumes ?: 8).coerceIn(3, 18)
                    val mCover = mangaMatch.images?.jpg?.largeImageUrl
                    for (v in 1..volCount) {
                        val phase = when {
                            v == 1 -> "1. Início"
                            v == volCount -> "4. Conclusão"
                            else -> "2. Principal"
                        }
                        combinedRawSteps.add(
                            DiscoveredTrailStep(
                                orderIndex = v,
                                phaseLabel = phase,
                                issueTitle = "$mangaTitle Vol. $v",
                                notes = "Volume sequencial da saga",
                                year = "",
                                coverUrl = mCover,
                                searchQuery = "$mangaTitle Vol $v"
                            )
                        )
                    }
                }

                // Deduplicate online roadmap steps and resolve each against user's repository FIRST
                val mappedOnlineSteps = combinedRawSteps
                    .filter { it.issueTitle.length >= 3 }
                    .distinctBy { SmartFolderMatcher.normalizeForComparison(it.issueTitle) + "_" + extractFirstNumber(it.issueTitle) }
                    .sortedWith(
                        compareBy<DiscoveredTrailStep> { phaseSortWeight(it.phaseLabel) }
                            .thenBy { it.year.toIntOrNull() ?: 9999 }
                            .thenBy { extractFirstNumber(it.issueTitle) ?: Int.MAX_VALUE }
                    )
                    .take(28)
                    .map { step ->
                        val matchedComic = findMatchingUserComic(step.issueTitle, offlineComics, resolvedTitle)
                        step.copy(matchedOfflineComicId = matchedComic?.id)
                    }

                // Include any user-owned campaign issues not already matched by an online step so the user's repo always leads
                val alreadyMatchedIds = mappedOnlineSteps.mapNotNull { it.matchedOfflineComicId }.toSet()
                val extraOwnedSteps = ownedCampaignComics
                    .filter { it.id !in alreadyMatchedIds }
                    .take(20)
                    .map { owned ->
                        DiscoveredTrailStep(
                            orderIndex = 0,
                            phaseLabel = if (owned.isCloudOnly) "0. No seu Drive" else "0. Na sua Estante",
                            issueTitle = owned.title,
                            notes = if (owned.isCloudOnly) {
                                "Encontrado no seu repositório (${owned.sourceLabel})"
                            } else {
                                "Disponível offline na sua estante"
                            },
                            year = "",
                            coverUrl = owned.coverPath ?: owned.thumbnailUrl,
                            searchQuery = owned.title,
                            matchedOfflineComicId = owned.id
                        )
                    }

                val deduped = (extraOwnedSteps + mappedOnlineSteps)
                    .take(32)
                    .mapIndexed { index, step -> step.copy(orderIndex = index) }

                if (deduped.isEmpty()) {
                    throw IllegalStateException("Não encontramos edições nem na sua estante nem online para \"$cleanQuery\". Tente incluir a editora (ex: \"Guerras Secretas Marvel\").")
                }

                DiscoveredReadingTrail(
                    title = resolvedTitle,
                    universeOrPublisher = publisherHint,
                    summary = summary.take(420),
                    coverUrl = coverUrl,
                    sourceQuery = cleanQuery,
                    steps = deduped
                )
            }
        }
    }

    suspend fun saveTrailOffline(discovered: DiscoveredReadingTrail): Long {
        val trailEntity = ReadingTrailEntity(
            title = discovered.title,
            universeOrPublisher = discovered.universeOrPublisher,
            summary = discovered.summary,
            coverUrl = discovered.coverUrl,
            sourceQuery = discovered.sourceQuery
        )
        val stepEntities = discovered.steps.mapIndexed { idx, step ->
            ReadingTrailStepEntity(
                trailId = 0L,
                orderIndex = idx,
                phaseLabel = step.phaseLabel,
                issueTitle = step.issueTitle,
                notes = step.notes,
                year = step.year,
                coverUrl = step.coverUrl,
                searchQuery = step.searchQuery,
                archiveDownloadUrl = step.archiveDownloadUrl,
                archiveIdentifier = step.archiveIdentifier,
                isRead = false,
                linkedComicId = step.matchedOfflineComicId
            )
        }
        return trailDao.saveTrailWithSteps(trailEntity, stepEntities)
    }

    suspend fun toggleStepRead(trailId: Long, stepId: Long, newIsRead: Boolean) {
        trailDao.updateStepReadStatus(stepId, newIsRead)
        trailDao.touchTrail(trailId)
    }

    suspend fun linkOfflineComicToStep(trailId: Long, stepId: Long, comicId: Long?) {
        trailDao.linkComicToStep(stepId, comicId)
        trailDao.touchTrail(trailId)
    }

    suspend fun deleteTrail(trailId: Long) {
        trailDao.deleteTrailById(trailId)
    }

    suspend fun findNextStepForComic(comicId: Long): ReadingTrailStepEntity? {
        val currentStep = trailDao.findStepByLinkedComicId(comicId) ?: return null
        return trailDao.findNextStepInTrail(currentStep.trailId, currentStep.orderIndex)
    }

    suspend fun markLinkedComicAsRead(comicId: Long) {
        val currentStep = trailDao.findStepByLinkedComicId(comicId) ?: return
        if (!currentStep.isRead) {
            trailDao.updateStepReadStatus(currentStep.id, true)
            trailDao.touchTrail(currentStep.trailId)
        }
    }

    // --- Live Parsing Helpers ---

    private data class WikiCampaignResult(
        val title: String,
        val summary: String,
        val coverUrl: String?,
        val extractedSteps: List<DiscoveredTrailStep>
    )

    private suspend fun fetchWikiOverviewAndIssues(
        api: WikipediaApi,
        searchQuery: String
    ): WikiCampaignResult? {
        val hits = runCatching { api.searchArticles(search = searchQuery, limit = 4).query?.search.orEmpty() }
            .getOrDefault(emptyList())
        val bestHit = hits.firstOrNull() ?: return null

        val detail = runCatching {
            api.getArticleExtract(pageId = bestHit.pageid).query?.pages?.firstOrNull()
        }.getOrNull()

        val wikitext = runCatching {
            api.getArticleWikitext(pageId = bestHit.pageid).parse?.wikitext
        }.getOrNull().orEmpty()

        val extractedSteps = parseReadingOrderFromWikitext(wikitext, bestHit.title)
        val safeCover = detail?.thumbnail?.source?.takeIf { NetworkModule.isSafeHttpsUrl(it) }

        return WikiCampaignResult(
            title = detail?.title?.takeIf { it.isNotBlank() } ?: bestHit.title,
            summary = detail?.extract.orEmpty().trim(),
            coverUrl = safeCover,
            extractedSteps = extractedSteps
        )
    }

    private fun parseReadingOrderFromWikitext(wikitext: String, articleTitle: String): List<DiscoveredTrailStep> {
        if (wikitext.isBlank()) return emptyList()
        val steps = mutableListOf<DiscoveredTrailStep>()
        var currentPhase = "2. Principal"
        var inReadingSection = false

        val headingRegex = Regex("""^={2,4}\s*([^=]+?)\s*={2,4}$""")
        // Matches comic issue entries in Wikipedia lists/tables like: ''Secret Wars'' #1–9 or [[Avengers (comics)|Avengers]] #1-6
        val issuePattern = Regex("""(?:\[\[([^|\]]+\|)?([^\]]+)\]\]|''([^']{3,65})'')\s*(?:(?:vol\.?\s*\d+\s*)?(?:#|n[º°]\.?|issues?\s*)(\d+(?:[–\-]\d+)?))""", RegexOption.IGNORE_CASE)
        val bulletTitlePattern = Regex("""^\*+\s*(?:\[\[([^|\]]+\|)?([^\]]+)\]\]|''([^']{3,70})'')""")

        for (rawLine in wikitext.lines()) {
            val line = rawLine.trim()
            val headingMatch = headingRegex.find(line)
            if (headingMatch != null) {
                val h = headingMatch.groupValues[1].lowercase()
                inReadingSection = listOf(
                    "titles", "issues", "tie-in", "collected", "editions", "reading",
                    "checklist", "series", "publications", "edições", "títulos",
                    "publicação", "encadernados", "cronologia", "prólogo", "prelúdio",
                    "epílogo", "consequências", "prelude", "aftermath", "main", "battleworld"
                ).any { h.contains(it) }

                currentPhase = when {
                    h.contains("prelude") || h.contains("road to") || h.contains("prolog") || h.contains("prólogo") || h.contains("prelúdio") || h.contains("build") -> "1. Prólogo"
                    h.contains("aftermath") || h.contains("epilog") || h.contains("epílogo") || h.contains("consequ") -> "4. Epílogo"
                    h.contains("tie-in") || h.contains("battleworld") || h.contains("warzone") || h.contains("paralel") || h.contains("spin-off") || h.contains("related") -> "3. Tie-in"
                    else -> "2. Principal"
                }
                continue
            }

            if (!inReadingSection && !line.startsWith("*") && !line.startsWith("|")) continue

            val issueMatch = issuePattern.find(line)
            if (issueMatch != null) {
                val rawName = (issueMatch.groupValues[2].ifBlank { issueMatch.groupValues[3] })
                    .replace("''", "")
                    .replace(Regex("""\s*\([^)]*comics[^)]*\)""", RegexOption.IGNORE_CASE), "")
                    .trim()
                val issueNums = issueMatch.groupValues[4].trim()
                if (rawName.length in 3..70 && !isNoiseWikiTerm(rawName)) {
                    val fullTitle = "$rawName #$issueNums"
                    steps.add(
                        DiscoveredTrailStep(
                            orderIndex = steps.size,
                            phaseLabel = currentPhase,
                            issueTitle = fullTitle,
                            notes = "Edição oficial da linha $articleTitle",
                            year = extractYear(line),
                            coverUrl = null,
                            searchQuery = "$fullTitle $articleTitle"
                        )
                    )
                }
            } else if (inReadingSection && line.startsWith("*")) {
                val bulletMatch = bulletTitlePattern.find(line)
                if (bulletMatch != null) {
                    val rawName = (bulletMatch.groupValues[2].ifBlank { bulletMatch.groupValues[3] })
                        .replace("''", "")
                        .replace(Regex("""\s*\([^)]*comics[^)]*\)""", RegexOption.IGNORE_CASE), "")
                        .trim()
                    if (rawName.length in 4..75 && !isNoiseWikiTerm(rawName)) {
                        steps.add(
                            DiscoveredTrailStep(
                                orderIndex = steps.size,
                                phaseLabel = currentPhase,
                                issueTitle = rawName,
                                notes = "Volume / arco relacionado na campanha",
                                year = extractYear(line),
                                coverUrl = null,
                                searchQuery = "$rawName HQ"
                            )
                        )
                    }
                }
            }
            if (steps.size >= 24) break
        }
        return steps
    }

    private suspend fun fetchOpenLibraryCampaignVolumes(
        englishQuery: String,
        originalQuery: String
    ): List<DiscoveredTrailStep> {
        val docs = runCatching {
            val primary = openLibraryApi.searchWorks("$englishQuery comic", limit = 14).docs
            if (primary.size >= 4) primary else primary + openLibraryApi.searchWorks(originalQuery, limit = 8).docs
        }.getOrDefault(emptyList())

        return docs.mapNotNull { doc ->
            val title = doc.title?.trim() ?: return@mapNotNull null
            if (title.length < 3) return@mapNotNull null
            val lower = title.lowercase()
            val phase = when {
                lower.contains("road to") || lower.contains("prelude") || lower.contains("prelúdio") || lower.contains("prolog") -> "1. Prólogo"
                lower.contains("aftermath") || lower.contains("epilog") -> "4. Epílogo"
                lower.contains("tie-in") || lower.contains("battleworld") || lower.contains("warzone") || lower.contains("companion") || lower.contains("front line") -> "3. Tie-in"
                else -> "2. Principal"
            }
            val coverUrl = doc.coverId?.let { "https://covers.openlibrary.org/b/id/$it-L.jpg" }
            val noteParts = listOfNotNull(
                doc.authorName?.firstOrNull(),
                doc.publisher?.firstOrNull()
            ).joinToString(" • ")

            DiscoveredTrailStep(
                orderIndex = 0,
                phaseLabel = phase,
                issueTitle = title,
                notes = noteParts.ifBlank { "Edição / encadernado catalogado" },
                year = doc.firstPublishYear?.toString().orEmpty(),
                coverUrl = coverUrl,
                searchQuery = title
            )
        }
    }

    private fun translateCommonPortugueseSagaQuery(ptQuery: String): String {
        val lower = ptQuery.lowercase()
        val mappings = listOf(
            "guerras secretas" to "Secret Wars Marvel",
            "guerra secreta" to "Secret War Marvel",
            "guerra civil" to "Civil War Marvel",
            "desafio infinito" to "Infinity Gauntlet Marvel",
            "guerra infinita" to "Infinity War Marvel",
            "crise nas infinitas terras" to "Crisis on Infinite Earths DC",
            "crise infinita" to "Infinite Crisis DC",
            "crise final" to "Final Crisis DC",
            "ponto de ignicao" to "Flashpoint DC",
            "ponto de ignição" to "Flashpoint DC",
            "noite mais densa" to "Blackest Night DC",
            "dinastia m" to "House of M Marvel",
            "planeta hulk" to "Planet Hulk Marvel",
            "hulk contra o mundo" to "World War Hulk Marvel",
            "era de ultron" to "Age of Ultron Marvel",
            "invasao secreta" to "Secret Invasion Marvel",
            "invasão secreta" to "Secret Invasion Marvel",
            "reino do amanha" to "Kingdom Come DC",
            "reino do amanhã" to "Kingdom Come DC",
            "piada mortal" to "Batman The Killing Joke",
            "cavaleiro das trevas" to "The Dark Knight Returns Batman",
            "ano um" to "Batman Year One",
            "queda do morcego" to "Batman Knightfall",
            "morte do superman" to "Death of Superman",
            "invencivel" to "Invincible comic",
            "invencível" to "Invincible comic",
            "vingadores vs x-men" to "Avengers vs X-Men",
            "aniquilacao" to "Annihilation Marvel",
            "aniquilação" to "Annihilation Marvel"
        )
        for ((pt, en) in mappings) {
            if (lower.contains(pt)) return en
        }
        return ptQuery
    }

    private fun detectUniverseOrPublisher(query: String): String {
        val lower = query.lowercase()
        return when {
            lower.contains("marvel") || lower.contains("guerras secretas") || lower.contains("secret wars") ||
                lower.contains("guerra civil") || lower.contains("vingadores") || lower.contains("x-men") ||
                lower.contains("hulk") || lower.contains("desafio infinito") || lower.contains("dinastia m") -> "Marvel Comics"
            lower.contains("dc") || lower.contains("batman") || lower.contains("superman") ||
                lower.contains("crise") || lower.contains("flashpoint") || lower.contains("ponto de igni") ||
                lower.contains("noite mais densa") || lower.contains("reino do amanh") -> "DC Comics"
            lower.contains("sandman") || lower.contains("vertigo") || lower.contains("watchmen") -> "DC / Vertigo"
            lower.contains("invenc") || lower.contains("walking dead") || lower.contains("spawn") -> "Image Comics"
            else -> "Trilha de Leitura"
        }
    }

    private fun phaseSortWeight(phase: String): Int = when {
        phase.startsWith("1.") -> 1
        phase.startsWith("2.") -> 2
        phase.startsWith("3.") -> 3
        phase.startsWith("4.") -> 4
        else -> 5
    }

    private fun extractFirstNumber(text: String): Int? =
        Regex("""(?:#|vol\.?\s*|v\.?\s*)(\d{1,4})""", RegexOption.IGNORE_CASE)
            .find(text)?.groupValues?.get(1)?.toIntOrNull()

    private fun extractYear(text: String): String =
        Regex("""\b(19[4-9]\d|20[0-2]\d)\b""").find(text)?.groupValues?.get(1).orEmpty()

    private fun isRelevantTitle(title: String, q1: String, q2: String): Boolean {
        val normTitle = SmartFolderMatcher.normalizeForComparison(title)
        val tokens = (SmartFolderMatcher.normalizeForComparison(q1) + " " + SmartFolderMatcher.normalizeForComparison(q2))
            .split(" ")
            .filter { it.length >= 3 }
        return tokens.any { normTitle.contains(it) }
    }

    private fun isNoiseWikiTerm(name: String): Boolean {
        val lower = name.lowercase()
        return lower.startsWith("file:") || lower.startsWith("image:") ||
            lower.startsWith("category:") || lower.startsWith("categoria:") ||
            lower.contains("isbn") || lower.contains("wikipedia") ||
            lower == "marvel comics" || lower == "dc comics"
    }

    fun findMatchingCampaignComicsInUserRepo(
        rawQuery: String,
        englishQuery: String,
        userComics: List<ComicEntity>
    ): List<ComicEntity> {
        if (userComics.isEmpty()) return emptyList()
        val ignoreTokens = setOf("marvel", "comics", "vertigo", "image", "hq", "hqs", "manga", "storyline", "trilha")
        val qTokens = (SmartFolderMatcher.normalizeForComparison(rawQuery) + " " +
            SmartFolderMatcher.normalizeForComparison(englishQuery))
            .split(" ")
            .filter { it.length >= 3 && it !in ignoreTokens }
            .distinct()
        if (qTokens.isEmpty()) return emptyList()

        return userComics
            .filter { comic ->
                val haystack = SmartFolderMatcher.normalizeForComparison(
                    "${comic.title} ${comic.seriesName} ${comic.folderPath}"
                )
                val matchCount = qTokens.count { haystack.contains(it) }
                val simSeries = SmartFolderMatcher.similarityScore(
                    SmartFolderMatcher.normalizeForComparison(rawQuery),
                    SmartFolderMatcher.normalizeForComparison(comic.seriesName)
                )
                matchCount >= minOf(2, qTokens.size) || simSeries >= 0.72
            }
            .sortedWith(
                compareBy<ComicEntity> { it.isCloudOnly }
                    .thenBy { com.example.data.archive.ComicMetadataParser.extractSortableIssueNumber(it.title, it.volumeNumber) }
                    .thenComparator { a, b -> com.example.data.archive.ComicMetadataParser.naturalCompare(a.title, b.title) }
            )
    }

    fun findMatchingUserComic(
        issueTitle: String,
        userComics: List<ComicEntity>,
        campaignHint: String = ""
    ): ComicEntity? {
        if (userComics.isEmpty() || issueTitle.isBlank()) return null
        val normTarget = SmartFolderMatcher.normalizeForComparison(issueTitle)
        if (normTarget.isBlank()) return null
        val targetVol = extractFirstNumber(issueTitle)
        val normHint = SmartFolderMatcher.normalizeForComparison(campaignHint)

        // Prioritize offline downloaded copies first, then cloud/Drive items already in user's repo
        val ordered = userComics.sortedBy { it.isCloudOnly }
        return ordered.firstOrNull { comic ->
            val normTitle = SmartFolderMatcher.normalizeForComparison(comic.title)
            val normSeries = SmartFolderMatcher.normalizeForComparison(comic.seriesName)
            val comicVol = comic.volumeNumber
                ?: com.example.data.archive.ComicMetadataParser.extractSortableIssueNumber(comic.title, null)
                    .takeIf { it != Int.MAX_VALUE }

            val simTitle = SmartFolderMatcher.similarityScore(normTarget, normTitle)
            val simSeries = SmartFolderMatcher.similarityScore(normTarget, normSeries)
            val simHint = if (normHint.isNotBlank()) SmartFolderMatcher.similarityScore(normHint, normSeries) else 0.0
            val containedExact = normTitle.length >= 6 &&
                (normTarget.contains(normTitle) || normTitle.contains(normTarget)) &&
                (targetVol == null || comicVol == null || targetVol == comicVol)

            when {
                simTitle >= 0.72 -> true
                containedExact -> true
                targetVol != null && comicVol == targetVol && (simSeries >= 0.68 || simHint >= 0.72) -> true
                else -> false
            }
        }
    }
}
