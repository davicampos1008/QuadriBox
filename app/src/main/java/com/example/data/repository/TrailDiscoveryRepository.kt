package com.example.data.repository

import com.example.data.archive.ComicMetadataParser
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
import kotlinx.coroutines.withTimeoutOrNull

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

    val curatedTrails: List<DiscoveredReadingTrail>
        get() = CuratedReadingTrails.all

    /**
     * Automatically builds ready-to-follow chronological trails from the user's own Drive/offline folders
     * that have 2 or more comics, sorted from issue #1 to N. Runs locally in milliseconds (works offline).
     */
    fun buildAutoShelfTrails(userComics: List<ComicEntity>): List<DiscoveredReadingTrail> {
        if (userComics.isEmpty()) return emptyList()
        val visible = userComics.filter { !it.isHidden }
        if (visible.isEmpty()) return emptyList()

        val grouped = visible.groupBy { comic ->
            val segs = ComicMetadataParser.extractFolderPathSegments(comic.folderPath, comic.seriesName)
            segs.lastOrNull()?.takeIf { it.isNotBlank() }
                ?: comic.seriesName.trim().ifBlank { ComicMetadataParser.extractCleanFolderName(comic.title, "") }
        }

        return grouped.entries
            .filter { (folder, list) -> folder.isNotBlank() && list.size >= 2 }
            .sortedWith(
                compareByDescending<Map.Entry<String, List<ComicEntity>>> { entry ->
                    entry.value.maxOfOrNull { it.lastReadAt ?: 0L } ?: 0L
                }.thenByDescending { it.value.size }
            )
            .take(12)
            .map { (folderName, list) ->
                val ordered = list.sortedWith(
                    compareBy<ComicEntity> { ComicMetadataParser.extractSortableIssueNumber(it.title, it.volumeNumber) }
                        .thenComparator { a, b -> ComicMetadataParser.naturalCompare(a.title, b.title) }
                )
                val totalInFolder = ordered.size
                val offlineCount = ordered.count { !it.isCloudOnly }
                val readCount = ordered.count { it.isCompleted }
                val capped = ordered.take(40)
                val steps = capped.mapIndexed { idx, comic ->
                    val phase = when {
                        idx == 0 -> "1. Início"
                        idx == capped.lastIndex -> "4. Conclusão"
                        else -> "2. Sequência"
                    }
                    DiscoveredTrailStep(
                        orderIndex = idx,
                        phaseLabel = phase,
                        issueTitle = comic.title,
                        notes = if (comic.isCloudOnly) {
                            "Disponível no seu Drive (${comic.sourceLabel})"
                        } else {
                            "Baixada offline na sua estante"
                        },
                        year = "",
                        coverUrl = comic.coverPath ?: comic.thumbnailUrl,
                        searchQuery = comic.title,
                        matchedOfflineComicId = comic.id
                    )
                }
                val cover = ordered.firstOrNull { !it.coverPath.isNullOrBlank() }?.coverPath
                    ?: ordered.firstOrNull { !it.thumbnailUrl.isNullOrBlank() }?.thumbnailUrl
                val publisher = detectUniverseOrPublisher(folderName)
                val summary = buildString {
                    append("Trilha automática da sua pasta \"$folderName\" com $totalInFolder HQ(s)")
                    if (offlineCount > 0) append(" ($offlineCount offline)")
                    if (readCount > 0) append(" • $readCount já concluída(s)")
                    append(".")
                }
                DiscoveredReadingTrail(
                    title = folderName,
                    universeOrPublisher = if (publisher == "Trilha de Leitura") "Sua Estante / Drive" else publisher,
                    summary = summary,
                    coverUrl = cover,
                    sourceQuery = folderName,
                    steps = steps
                )
            }
    }

    /**
     * Searches curated sagas, the user's own Drive/offline repository, AND live online APIs
     * (Wikipedia PT-BR + EN, Open Library, Jikan, Internet Archive — each capped at 7s timeout)
     * so every search completes fast and reliably even on slow connections or offline.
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
            val comicIndex = UserComicSearchIndex(offlineComics)
            val curatedMatch = CuratedReadingTrails.findCuratedTrail(cleanQuery)

            // 0. ALWAYS inspect user's own repository FIRST (downloaded offline + Drive/cloud-cataloged)
            val ownedCampaignComics = findMatchingCampaignComicsInUserRepo(
                rawQuery = cleanQuery,
                englishQuery = englishQuery,
                userComics = offlineComics
            )

            // Fast path: if we already have a curated chronological roadmap, match it against user shelf
            // immediately and optionally enrich with a short-timeout cover/archive fetch without ever stalling!
            if (curatedMatch != null) {
                val matchedCuratedSteps = curatedMatch.steps.map { step ->
                    val matched = comicIndex.findMatch(step.issueTitle, curatedMatch.title)
                    step.copy(matchedOfflineComicId = matched?.id)
                }
                val alreadyMatchedIds = matchedCuratedSteps.mapNotNull { it.matchedOfflineComicId }.toSet()
                val extraOwnedSteps = ownedCampaignComics
                    .filter { it.id !in alreadyMatchedIds }
                    .take(16)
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
                val finalSteps = (extraOwnedSteps + matchedCuratedSteps)
                    .mapIndexed { idx, s -> s.copy(orderIndex = idx) }
                val firstOwnedCover = ownedCampaignComics.firstOrNull { !it.coverPath.isNullOrBlank() }?.coverPath
                    ?: ownedCampaignComics.firstOrNull { !it.thumbnailUrl.isNullOrBlank() }?.thumbnailUrl

                return@runCatching curatedMatch.copy(
                    coverUrl = curatedMatch.coverUrl ?: firstOwnedCover,
                    sourceQuery = cleanQuery,
                    steps = finalSteps
                )
            }

            coroutineScope {
                val ptWikiJob = async { withTimeoutOrNull(7_000L) { fetchWikiOverviewAndIssues(ptWikiApi, "$cleanQuery quadrinhos HQ") } }
                val enWikiJob = async { withTimeoutOrNull(7_000L) { fetchWikiOverviewAndIssues(enWikiApi, "$englishQuery comics storyline") } }
                val openLibJob = async { withTimeoutOrNull(7_000L) { fetchOpenLibraryCampaignVolumes(englishQuery, cleanQuery) }.orEmpty() }
                val archiveJob = async {
                    withTimeoutOrNull(7_000L) {
                        runCatching {
                            discoveryRepository.searchDownloadableComics(englishQuery).take(4)
                        }.getOrDefault(emptyList())
                    }.orEmpty()
                }
                val jikanJob = async {
                    withTimeoutOrNull(6_000L) {
                        runCatching {
                            NetworkModule.jikanApi.searchManga(englishQuery, limit = 3).data.firstOrNull()
                        }.getOrNull()
                    }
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
                    ?: ownedCampaignComics.firstOrNull { !it.coverPath.isNullOrBlank() }?.coverPath
                    ?: ownedCampaignComics.firstOrNull { !it.thumbnailUrl.isNullOrBlank() }?.thumbnailUrl

                val combinedRawSteps = mutableListOf<DiscoveredTrailStep>()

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

                // Deduplicate online roadmap steps and resolve each against user's repository FIRST (via fast index)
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
                        val matchedComic = comicIndex.findMatch(step.issueTitle, resolvedTitle)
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
                    throw IllegalStateException("Não encontramos edições nem na sua estante nem online para \"$cleanQuery\". Tente escolher uma das trilhas prontas abaixo ou inclua a editora (ex: \"Guerras Secretas Marvel\").")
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
        return UserComicSearchIndex(userComics).findMatch(issueTitle, campaignHint)
    }

    fun buildComicSearchIndex(userComics: List<ComicEntity>): UserComicSearchIndex =
        UserComicSearchIndex(userComics)
}

/**
 * Pre-normalized inverted-token search index over the user's comic library so matching all curated
 * and saved trail steps against 6,000+ comics runs in < 5ms instead of O(N×M) similarity scans.
 */
class UserComicSearchIndex(userComics: List<ComicEntity>) {
    private data class IndexedComic(
        val comic: ComicEntity,
        val normTitle: String,
        val normSeries: String,
        val normHaystack: String,
        val comicVol: Int?
    )

    private val entries: List<IndexedComic> = userComics
        .sortedBy { it.isCloudOnly }
        .map { comic ->
            val normTitle = SmartFolderMatcher.normalizeForComparison(comic.title)
            val normSeries = SmartFolderMatcher.normalizeForComparison(comic.seriesName)
            val normFolder = SmartFolderMatcher.normalizeForComparison(comic.folderPath)
            val vol = comic.volumeNumber
                ?: ComicMetadataParser.extractSortableIssueNumber(comic.title, null)
                    .takeIf { it != Int.MAX_VALUE }
            IndexedComic(
                comic = comic,
                normTitle = normTitle,
                normSeries = normSeries,
                normHaystack = "$normTitle $normSeries $normFolder",
                comicVol = vol
            )
        }

    // Token -> list of indexed comics containing that distinctive token (length >= 4)
    private val tokenIndex: Map<String, List<IndexedComic>> = HashMap<String, MutableList<IndexedComic>>(entries.size.coerceAtLeast(16)).also { map ->
        for (item in entries) {
            val seen = HashSet<String>(8)
            for (token in item.normHaystack.split(' ')) {
                if (token.length >= 4 && token !in TRAIL_STOP_WORDS && seen.add(token)) {
                    map.getOrPut(token) { ArrayList(4) }.add(item)
                }
            }
        }
    }

    private val firstNumberRegex = Regex("""(?:#|vol\.?\s*|v\.?\s*)(\d{1,4})""", RegexOption.IGNORE_CASE)

    private fun candidatesFor(normTarget: String, normHint: String): List<IndexedComic> {
        if (entries.size <= 120) return entries
        val queryTokens = buildList {
            for (t in normTarget.split(' ')) {
                if (t.length >= 4 && t !in TRAIL_STOP_WORDS) add(t)
            }
            for (t in normHint.split(' ')) {
                if (t.length >= 4 && t !in TRAIL_STOP_WORDS) add(t)
            }
        }.distinct()
        if (queryTokens.isEmpty()) return emptyList()

        val seenIds = HashSet<Long>(32)
        val result = ArrayList<IndexedComic>(32)
        // Pick rarest matching tokens first so candidate list stays tiny even in 6,000+ comic libraries
        val buckets = queryTokens.mapNotNull { tokenIndex[it] }.sortedBy { it.size }
        if (buckets.isEmpty()) return emptyList()

        for (bucket in buckets) {
            for (item in bucket) {
                if (seenIds.add(item.comic.id)) {
                    result.add(item)
                    if (result.size >= 160) return result
                }
            }
        }
        return result
    }

    fun findMatch(issueTitle: String, campaignHint: String = ""): ComicEntity? {
        if (entries.isEmpty() || issueTitle.isBlank()) return null
        val normTarget = SmartFolderMatcher.normalizeForComparison(issueTitle)
        if (normTarget.isBlank()) return null
        val targetVol = firstNumberRegex.find(issueTitle)?.groupValues?.get(1)?.toIntOrNull()
        val normHint = SmartFolderMatcher.normalizeForComparison(campaignHint)
        val pool = candidatesFor(normTarget, normHint)
        if (pool.isEmpty()) return null

        for (item in pool) {
            val volumeCompatible = targetVol == null || item.comicVol == null || targetVol == item.comicVol
            if (!volumeCompatible) continue

            // Fast cheap substring check first before Levenshtein/Jaccard similarity
            val containedExact = item.normTitle.length >= 6 &&
                (normTarget.contains(item.normTitle) || item.normTitle.contains(normTarget))
            if (containedExact) return item.comic

            if (targetVol != null && item.comicVol == targetVol) {
                if (normHint.length >= 4 && item.normHaystack.contains(normHint)) return item.comic
                if (SmartFolderMatcher.similarityScore(normTarget, item.normSeries) >= 0.68) return item.comic
                if (normHint.isNotBlank() && SmartFolderMatcher.similarityScore(normHint, item.normSeries) >= 0.72) return item.comic
            }

            if (SmartFolderMatcher.similarityScore(normTarget, item.normTitle) >= 0.72) {
                return item.comic
            }
        }
        return null
    }

    /**
     * Quickly counts how many steps of a trail match comics already in the user's shelf/Drive.
     */
    fun countMatchingSteps(trail: DiscoveredReadingTrail): Int {
        if (entries.isEmpty()) return 0
        // O(1) pre-filter via token inverted index
        val titleTokens = SmartFolderMatcher.normalizeForComparison(trail.title)
            .split(" ")
            .filter { it.length >= 4 && it !in TRAIL_STOP_WORDS }
        val hasCandidateInLibrary = titleTokens.isEmpty() || titleTokens.any { token ->
            tokenIndex.containsKey(token)
        }
        if (!hasCandidateInLibrary) return 0

        var count = 0
        for (step in trail.steps) {
            if (findMatch(step.issueTitle, trail.title) != null) {
                count++
            }
        }
        return count
    }

    companion object {
        private val TRAIL_STOP_WORDS = setOf(
            "marvel", "comics", "vertigo", "image", "saga", "classica", "definitiva", "trilha",
            "edicao", "volume", "parte", "livro", "capitulo", "guerra", "crise"
        )
    }
}
