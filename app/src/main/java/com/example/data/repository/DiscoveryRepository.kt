package com.example.data.repository

import com.example.data.archive.ComicMetadataParser
import com.example.data.remote.GoogleDriveApi
import com.example.data.remote.InternetArchiveApi
import com.example.data.remote.JikanApi
import com.example.data.remote.MangaDexApi
import com.example.data.remote.NetworkModule
import com.example.data.remote.OpenLibraryApi
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.withContext
import java.net.URLEncoder

data class OnlineChapterItem(
    val chapterId: String,
    val seriesTitle: String,
    val volumeNumber: String?,
    val chapterNumber: String?,
    val chapterTitle: String,
    val language: String,
    val pageCount: Int
) {
    val displayLabel: String
        get() {
            val ch = chapterNumber?.takeIf { it.isNotBlank() }?.let { "Cap. $it" } ?: "Edição"
            val vol = volumeNumber?.takeIf { it.isNotBlank() }?.let { "Vol. $it • " } ?: ""
            val titleSuffix = chapterTitle.takeIf { it.isNotBlank() }?.let { " — $it" } ?: ""
            return "$vol$ch$titleSuffix"
        }

    val languageBadge: String
        get() = when (language.lowercase()) {
            "pt-br", "pt" -> "PT-BR"
            "en" -> "EN"
            else -> language.uppercase()
        }
}

data class ComicDownloadOption(
    val label: String,
    val format: String, // CBZ, CBR, PDF
    val fileName: String,
    val downloadUrl: String,
    val fileSizeBytes: Long
)

data class OnlineDownloadableComic(
    val id: String,
    val title: String,
    val author: String,
    val year: String,
    val description: String,
    val coverUrl: String,
    val downloadUrl: String,
    val fileName: String,
    val format: String, // CBZ, CBR, PDF, CAPÍTULOS, ONLINE
    val fileSizeBytes: Long,
    val source: String = "Internet Archive",
    val mangaDexMangaId: String? = null,
    val languageTag: String = "",
    val hasDirectArchiveDownload: Boolean = true,
    val downloadOptions: List<ComicDownloadOption> = emptyList(),
    val webViewerUrl: String? = null,
    val includeAdultChapters: Boolean = false,
    val isCompletedStory: Boolean = false
)

data class CoverCandidate(
    val id: String,
    val title: String,
    val subtitle: String,
    val imageUrl: String,
    val source: String
)

data class NextVolumeResult(
    val id: String,
    val title: String,
    val volumeNumber: Int?,
    val subtitle: String,
    val coverUrl: String?,
    val totalKnownVolumes: Int?,
    val source: String,
    val downloadableComic: OnlineDownloadableComic? = null
)

data class CatalogComicItem(
    val id: String,
    val title: String,
    val author: String,
    val coverUrl: String?,
    val volumesCount: Int?,
    val yearOrStatus: String,
    val synopsis: String,
    val source: String
)

class DiscoveryRepository(
    private val archiveApi: InternetArchiveApi = NetworkModule.internetArchiveApi,
    private val openLibraryApi: OpenLibraryApi = NetworkModule.openLibraryApi,
    private val jikanApi: JikanApi = NetworkModule.jikanApi,
    private val mangaDexApi: MangaDexApi = NetworkModule.mangaDexApi,
    val googleDriveApi: GoogleDriveApi = NetworkModule.googleDriveApi
) {

    private val mangaDexTagIdCache = java.util.concurrent.ConcurrentHashMap<String, String>()
    @Volatile
    private var mangaDexTagsLoaded = false

    private suspend fun resolveMangaDexTagIds(tagNames: List<String>): List<String> {
        if (tagNames.isEmpty()) return emptyList()
        if (!mangaDexTagsLoaded) {
            runCatching {
                val tags = mangaDexApi.getTags().data
                for (t in tags) {
                    val enName = t.attributes?.name?.get("en")?.trim()?.lowercase()
                    if (!enName.isNullOrBlank() && t.id.isNotBlank()) {
                        mangaDexTagIdCache[enName] = t.id
                    }
                }
                mangaDexTagsLoaded = true
            }
        }
        return tagNames.mapNotNull { name ->
            mangaDexTagIdCache[name.trim().lowercase()]
        }.distinct()
    }

    /**
     * Searches multiple live open comic repositories in parallel (MangaDex PT-BR/EN,
     * Internet Archive Public Comics, Golden Age / Digital Comic Museum / Indie Comics)
     * honoring category, language, theme, completed-stories-only, and lossless economy mode.
     */
    suspend fun searchDownloadableComics(
        rawQuery: String,
        filters: DiscoverSearchFilters = DiscoverSearchFilters(onlyCompletedStories = false)
    ): List<OnlineDownloadableComic> =
        withContext(Dispatchers.IO) {
            val clean = sanitizeSearchQuery(rawQuery)
            val baseSeriesQuery = extractBaseSeriesQuery(clean)
            val effectiveArchiveQuery = buildString {
                if (clean.isNotBlank()) append(clean)
                else if (filters.generalCategory.defaultQuery.isNotBlank()) append(filters.generalCategory.defaultQuery)
                if (filters.theme.keywordHint.isNotBlank() && !clean.contains(filters.theme.keywordHint, ignoreCase = true)) {
                    if (isNotEmpty()) append(' ')
                    append(filters.theme.keywordHint)
                }
            }.trim()
            val translatedEn = translateCommonPtQueryToEn(baseSeriesQuery.ifBlank { effectiveArchiveQuery })
            val lowBandwidth = filters.lowBandwidthMode

            val includedTagIds = resolveMangaDexTagIds(
                filters.generalCategory.includedTagNames + filters.theme.includedTagNames
            ).takeIf { it.isNotEmpty() }
            val excludedTagIds = resolveMangaDexTagIds(filters.theme.excludedTagNames)
                .takeIf { it.isNotEmpty() }

            coroutineScope {
                val mangaDexJob = async {
                    searchMangaDexComics(
                        cleanQuery = clean,
                        baseSeriesQuery = baseSeriesQuery,
                        englishFallback = translatedEn,
                        filters = filters,
                        includedTagIds = includedTagIds,
                        excludedTagIds = excludedTagIds
                    )
                }
                val archivePrimaryJob = async {
                    val primaryLimit = if (lowBandwidth) 5 else 12
                    val exact = searchInternetArchiveComics(
                        cleanQuery = effectiveArchiveQuery,
                        collectionHint = filters.generalCategory.archiveClause,
                        languageClause = filters.language.archiveLanguageClause,
                        onlyCompletedStories = filters.onlyCompletedStories,
                        sourceLabel = "Internet Archive",
                        maxItems = primaryLimit
                    )
                    if (!lowBandwidth && exact.size < 4 && baseSeriesQuery.isNotBlank() && !baseSeriesQuery.equals(effectiveArchiveQuery, ignoreCase = true)) {
                        val relaxed = searchInternetArchiveComics(
                            cleanQuery = baseSeriesQuery,
                            collectionHint = filters.generalCategory.archiveClause,
                            languageClause = filters.language.archiveLanguageClause,
                            onlyCompletedStories = filters.onlyCompletedStories,
                            sourceLabel = "Internet Archive",
                            maxItems = 8
                        )
                        (exact + relaxed).distinctBy { it.id }
                    } else {
                        exact
                    }
                }
                val archiveGoldenAgeJob = async {
                    if (lowBandwidth) return@async emptyList()
                    val q = when {
                        translatedEn.isNotBlank() && !translatedEn.equals(clean, ignoreCase = true) -> translatedEn
                        baseSeriesQuery.isNotBlank() -> baseSeriesQuery
                        else -> effectiveArchiveQuery
                    }
                    searchInternetArchiveComics(
                        cleanQuery = q,
                        collectionHint = "(collection:digitalcomicmuseum OR collection:goldenagecomics OR collection:comics_inbox OR collection:undergroundcomix OR collection:indie_comics)",
                        languageClause = filters.language.archiveLanguageClause,
                        onlyCompletedStories = filters.onlyCompletedStories,
                        sourceLabel = "Acervo Era de Ouro",
                        maxItems = 8
                    )
                }

                val mangaDexItems = mangaDexJob.await()
                val archivePrimary = archivePrimaryJob.await()
                val archiveGolden = archiveGoldenAgeJob.await()

                val combined = mutableListOf<OnlineDownloadableComic>()
                val maxLen = maxOf(mangaDexItems.size, archivePrimary.size, archiveGolden.size)
                for (i in 0 until maxLen) {
                    mangaDexItems.getOrNull(i)?.let { combined.add(it) }
                    archivePrimary.getOrNull(i)?.let { combined.add(it) }
                    archiveGolden.getOrNull(i)?.let { combined.add(it) }
                }

                combined.distinctBy { it.id }
            }
        }

    private suspend fun searchMangaDexComics(
        cleanQuery: String,
        baseSeriesQuery: String,
        englishFallback: String,
        filters: DiscoverSearchFilters,
        includedTagIds: List<String>?,
        excludedTagIds: List<String>?
    ): List<OnlineDownloadableComic> {
        val primaryQuery = baseSeriesQuery.ifBlank { cleanQuery }
        val statusList = if (filters.onlyCompletedStories) listOf("completed") else null
        val origLangs = filters.generalCategory.originalLanguages.takeIf { it.isNotEmpty() }
        val transLangs = filters.language.mangaDexTranslatedLanguages.takeIf { it.isNotEmpty() }
        val limit = if (filters.lowBandwidthMode) 6 else 12

        val primary = runCatching {
            mangaDexApi.searchManga(
                title = primaryQuery.takeIf { it.isNotBlank() },
                limit = limit,
                status = statusList,
                originalLanguage = origLangs,
                availableTranslatedLanguage = transLangs,
                includedTags = includedTagIds,
                excludedTags = excludedTagIds,
                orderFollowed = if (primaryQuery.isBlank()) "desc" else null
            ).data
        }.getOrDefault(emptyList())

        val secondary = if (!filters.lowBandwidthMode && primary.size < 4 && englishFallback.isNotBlank() && !englishFallback.equals(primaryQuery, ignoreCase = true)) {
            runCatching {
                mangaDexApi.searchManga(
                    title = englishFallback,
                    limit = 8,
                    status = statusList,
                    originalLanguage = origLangs,
                    availableTranslatedLanguage = transLangs,
                    includedTags = includedTagIds,
                    excludedTags = excludedTagIds
                ).data
            }.getOrDefault(emptyList())
        } else emptyList()

        return mapMangaDexListToComics(
            dtos = (primary + secondary).distinctBy { it.id },
            sourceLabel = "MangaDex",
            includeAdultChapters = false,
            lowBandwidthCovers = filters.lowBandwidthMode
        )
    }

    /**
     * Searches adult (+18) comics, animated parodies, manga/doujinshi, manhwas, magazines,
     * and Brazilian humor comics across MangaDex (+18) and Internet Archive with nested
     * language, theme (Hetero, Gay/Yaoi, Lesbian/Yuri, Interracial, etc.), completed-only,
     * and lossless economy mode support.
     */
    suspend fun searchAdultComics(
        rawQuery: String,
        filters: DiscoverSearchFilters = DiscoverSearchFilters(onlyCompletedStories = true)
    ): List<OnlineDownloadableComic> =
        withContext(Dispatchers.IO) {
            val clean = sanitizeSearchQuery(rawQuery)
            val baseQuery = extractBaseSeriesQuery(clean)
            val lowBandwidth = filters.lowBandwidthMode
            val adultCat = filters.adultCategory

            val includedTagIds = resolveMangaDexTagIds(
                adultCat.includedTagNames + filters.theme.includedTagNames
            ).takeIf { it.isNotEmpty() }
            val excludedTagIds = resolveMangaDexTagIds(filters.theme.excludedTagNames)
                .takeIf { it.isNotEmpty() }

            val statusList = if (filters.onlyCompletedStories) listOf("completed") else null
            val origLangs = adultCat.originalLanguages.takeIf { it.isNotEmpty() }
            val transLangs = when {
                filters.language.mangaDexTranslatedLanguages.isNotEmpty() -> filters.language.mangaDexTranslatedLanguages
                adultCat == AdultCategory.BRAZILIAN_HUMOR -> listOf("pt-br", "pt")
                else -> null
            }
            val mdLimit = if (lowBandwidth) 7 else 16
            val archiveLimit = if (lowBandwidth) 5 else 10

            val archiveQuery = buildString {
                if (clean.isNotBlank()) append(clean)
                else if (adultCat.archiveKeywords.isNotBlank()) append(adultCat.archiveKeywords)
                if (filters.theme.keywordHint.isNotBlank() && !clean.contains(filters.theme.keywordHint, ignoreCase = true)) {
                    if (isNotEmpty()) append(' ')
                    append(filters.theme.keywordHint)
                }
            }.trim()

            coroutineScope {
                val mangaDexAdultJob = async {
                    val q = baseQuery.ifBlank { clean }
                    val primaryDtos = runCatching {
                        mangaDexApi.searchManga(
                            title = q.takeIf { it.isNotBlank() },
                            limit = mdLimit,
                            contentRating = listOf("erotica", "pornographic"),
                            status = statusList,
                            originalLanguage = origLangs,
                            availableTranslatedLanguage = transLangs,
                            includedTags = includedTagIds,
                            excludedTags = excludedTagIds,
                            orderFollowed = if (q.isBlank()) "desc" else null
                        ).data
                    }.getOrDefault(emptyList())

                    // Relax only originalLanguage if strict combination returned 0 items (keeping completed/language/theme filters!)
                    val finalDtos = if (primaryDtos.isEmpty() && !lowBandwidth && origLangs != null) {
                        runCatching {
                            mangaDexApi.searchManga(
                                title = q.takeIf { it.isNotBlank() },
                                limit = mdLimit,
                                contentRating = listOf("erotica", "pornographic"),
                                status = statusList,
                                availableTranslatedLanguage = transLangs,
                                includedTags = includedTagIds,
                                excludedTags = excludedTagIds,
                                orderFollowed = if (q.isBlank()) "desc" else null
                            ).data
                        }.getOrDefault(emptyList())
                    } else {
                        primaryDtos
                    }

                    mapMangaDexListToComics(
                        dtos = finalDtos,
                        sourceLabel = "MangaDex +18",
                        includeAdultChapters = true,
                        lowBandwidthCovers = lowBandwidth
                    )
                }

                val archiveAdultJob = async {
                    searchInternetArchiveComics(
                        cleanQuery = archiveQuery,
                        collectionHint = adultCat.archiveClause,
                        languageClause = filters.language.archiveLanguageClause,
                        onlyCompletedStories = filters.onlyCompletedStories,
                        sourceLabel = "Archive +18",
                        maxItems = archiveLimit
                    )
                }

                val mdItems = mangaDexAdultJob.await()
                val archiveItems = archiveAdultJob.await()
                val combined = mutableListOf<OnlineDownloadableComic>()
                val maxLen = maxOf(mdItems.size, archiveItems.size)
                for (i in 0 until maxLen) {
                    mdItems.getOrNull(i)?.let { combined.add(it) }
                    archiveItems.getOrNull(i)?.let { combined.add(it) }
                }
                combined.distinctBy { it.id }
            }
        }

    internal fun buildMangaDexCoverUrl(
        mangaId: String,
        coverFile: String,
        lowBandwidthCovers: Boolean
    ): String {
        val sizeSuffix = if (lowBandwidthCovers) "256" else "512"
        return "https://uploads.mangadex.org/covers/$mangaId/$coverFile.$sizeSuffix.jpg"
    }

    private fun mapMangaDexListToComics(
        dtos: List<com.example.data.remote.MangaDexMangaDto>,
        sourceLabel: String,
        includeAdultChapters: Boolean,
        lowBandwidthCovers: Boolean = false
    ): List<OnlineDownloadableComic> {
        return dtos.mapNotNull { dto ->
            val attrs = dto.attributes ?: return@mapNotNull null
            val title = attrs.title["pt-br"]
                ?: attrs.title["pt"]
                ?: attrs.title["en"]
                ?: attrs.title.values.firstOrNull()
                ?: return@mapNotNull null

            val coverRel = dto.relationships.firstOrNull { it.type == "cover_art" }
            val coverFile = coverRel?.attributes?.get("fileName") as? String
            val coverUrl = if (!coverFile.isNullOrBlank()) {
                buildMangaDexCoverUrl(dto.id, coverFile, lowBandwidthCovers)
            } else ""

            val authorName = dto.relationships
                .firstOrNull { it.type == "author" }
                ?.attributes?.get("name") as? String

            val desc = attrs.description["pt-br"]
                ?: attrs.description["pt"]
                ?: attrs.description["en"]
                ?: attrs.description.values.firstOrNull().orEmpty()

            val hasPtBr = attrs.availableTranslatedLanguages.any {
                it.equals("pt-br", ignoreCase = true) || it.equals("pt", ignoreCase = true)
            }
            val langTag = if (hasPtBr) "PT-BR" else "EN"
            val isCompleted = attrs.status.equals("completed", ignoreCase = true)

            OnlineDownloadableComic(
                id = "md_${dto.id}",
                title = title,
                author = authorName?.takeIf { it.isNotBlank() } ?: sourceLabel,
                year = attrs.year?.toString().orEmpty(),
                description = desc.replace(Regex("""\[.*?]\(.*?\)"""), "").take(260),
                coverUrl = coverUrl,
                downloadUrl = "https://api.mangadex.org/manga/${dto.id}",
                fileName = "${title.take(48)}.cbz",
                format = "CAPÍTULOS",
                fileSizeBytes = 0L,
                source = sourceLabel,
                mangaDexMangaId = dto.id,
                languageTag = langTag,
                hasDirectArchiveDownload = false,
                webViewerUrl = "https://mangadex.org/title/${dto.id}",
                includeAdultChapters = includeAdultChapters,
                isCompletedStory = isCompleted
            )
        }
    }

    suspend fun fetchMangaDexChapters(
        mangaId: String,
        seriesTitle: String,
        includeAdult: Boolean = false
    ): List<OnlineChapterItem> = withContext(Dispatchers.IO) {
        val ratings = if (includeAdult) {
            listOf("safe", "suggestive", "erotica", "pornographic")
        } else {
            listOf("safe", "suggestive")
        }
        val raw = runCatching {
            mangaDexApi.getMangaChapters(
                mangaId = mangaId,
                contentRating = ratings,
                limit = 50
            ).data
        }.getOrDefault(emptyList())

        val mapped = raw.mapNotNull { ch ->
            val attrs = ch.attributes ?: return@mapNotNull null
            if (!attrs.externalUrl.isNullOrBlank() || attrs.pages <= 0) return@mapNotNull null
            OnlineChapterItem(
                chapterId = ch.id,
                seriesTitle = seriesTitle,
                volumeNumber = attrs.volume,
                chapterNumber = attrs.chapter,
                chapterTitle = attrs.title.orEmpty().trim(),
                language = attrs.translatedLanguage ?: "en",
                pageCount = attrs.pages
            )
        }

        // Prioritize PT-BR chapters first, then EN, sorted by chapter number
        val ptChapters = mapped.filter {
            it.language.equals("pt-br", ignoreCase = true) || it.language.equals("pt", ignoreCase = true)
        }
        val enChapters = mapped.filter { it.language.equals("en", ignoreCase = true) }
        val preferred = if (ptChapters.isNotEmpty()) ptChapters + enChapters else mapped
        preferred.distinctBy { "${it.language}_${it.chapterNumber ?: it.chapterId}" }
    }

    suspend fun resolveMangaDexChapterPageUrls(
        chapterId: String,
        preferDataSaver: Boolean = true
    ): List<String> = withContext(Dispatchers.IO) {
        val resp = mangaDexApi.getChapterAtHome(chapterId)
        val baseUrl = resp.baseUrl?.trimEnd('/') ?: return@withContext emptyList()
        val chapter = resp.chapter ?: return@withContext emptyList()
        val hash = chapter.hash?.takeIf { it.isNotBlank() } ?: return@withContext emptyList()

        val useSaver = if (preferDataSaver) {
            chapter.dataSaver.isNotEmpty()
        } else {
            chapter.data.isEmpty() && chapter.dataSaver.isNotEmpty()
        }
        val files = if (useSaver) chapter.dataSaver else chapter.data
        val qualityPath = if (useSaver) "data-saver" else "data"

        files.mapNotNull { file ->
            val url = "$baseUrl/$qualityPath/$hash/$file"
            url.takeIf { NetworkModule.isSafeHttpsUrl(it) }
        }
    }

    private suspend fun searchInternetArchiveComics(
        cleanQuery: String,
        collectionHint: String?,
        sourceLabel: String,
        maxItems: Int,
        languageClause: String? = null,
        onlyCompletedStories: Boolean = false
    ): List<OnlineDownloadableComic> {
        val scopeClause = collectionHint
            ?: "(collection:comics OR collection:comic_books OR collection:goldenagecomics OR collection:digitalcomicmuseum OR collection:comics_inbox OR subject:comics OR subject:\"comic books\" OR subject:\"graphic novels\" OR format:\"Comic Book ZIP\" OR format:\"Comic Book RAR\")"

        // Strictly exclude Controlled Digital Lending / restricted items that return HTTP 401 on direct download
        val openAccessClause = "NOT access-restricted-item:true AND NOT collection:inlibrary AND NOT collection:printdisabled"
        val completedClause = if (onlyCompletedStories) {
            " AND NOT title:preview AND NOT title:sample AND NOT title:teaser"
        } else ""
        val langPart = languageClause?.takeIf { it.isNotBlank() }?.let { " AND $it" }.orEmpty()

        val luceneQuery = if (cleanQuery.isBlank()) {
            "mediatype:texts AND $scopeClause AND $openAccessClause$completedClause$langPart AND (format:\"Comic Book ZIP\" OR format:\"Single Page Processed JP2 ZIP\" OR format:\"Comic Book RAR\")"
        } else {
            "($cleanQuery) AND mediatype:texts AND $scopeClause AND $openAccessClause$completedClause$langPart"
        }

        val docs = runCatching {
            archiveApi.searchComics(query = luceneQuery, rows = maxItems + 6).response?.docs.orEmpty()
        }.getOrDefault(emptyList())

        return coroutineScope {
            docs.take(maxItems + 3).mapNotNull { doc ->
                val identifier = doc.identifier ?: return@mapNotNull null
                async {
                    resolveArchiveComicFile(
                        identifier = identifier,
                        title = doc.title ?: identifier,
                        author = doc.creatorText,
                        year = doc.year.orEmpty(),
                        description = doc.descriptionText,
                        sourceLabel = sourceLabel
                    )?.copy(isCompletedStory = true)
                }
            }.awaitAll().filterNotNull().take(maxItems)
        }
    }

    private suspend fun resolveArchiveComicFile(
        identifier: String,
        title: String,
        author: String,
        year: String,
        description: String,
        sourceLabel: String
    ): OnlineDownloadableComic? {
        val metadata = runCatching { archiveApi.getItemMetadata(identifier) }.getOrNull() ?: return null
        // Never surface borrowing-locked or dark items that fail with HTTP 401
        if (metadata.isAccessRestricted) return null

        val publicFiles = metadata.files.filter { !it.isPrivateFile }
        val downloadOptions = mutableListOf<ComicDownloadOption>()

        val cbzFiles = publicFiles.filter { it.name?.lowercase()?.endsWith(".cbz") == true }
        val cbrFiles = publicFiles.filter { it.name?.lowercase()?.endsWith(".cbr") == true }
        val pdfFiles = publicFiles.filter { entry ->
            val lower = entry.name?.lowercase().orEmpty()
            lower.endsWith(".pdf") &&
                !lower.contains("_text.pdf") &&
                !lower.contains("_encrypted.pdf") &&
                !lower.contains("_lcp.pdf")
        }

        fun addOption(entry: com.example.data.remote.ArchiveFileEntry, format: String) {
            val rawName = entry.name?.takeIf { it.isNotBlank() } ?: return
            val downloadUrl = buildArchiveDownloadUrl(identifier, rawName) ?: return
            val sizeBytes = entry.size?.toLongOrNull() ?: 0L
            val shortName = rawName.substringAfterLast('/')
            downloadOptions.add(
                ComicDownloadOption(
                    label = shortName,
                    format = format,
                    fileName = shortName,
                    downloadUrl = downloadUrl,
                    fileSizeBytes = sizeBytes
                )
            )
        }

        cbzFiles.take(10).forEach { addOption(it, "CBZ") }
        cbrFiles.take(8).forEach { addOption(it, "CBR") }
        pdfFiles.take(6).forEach { addOption(it, "PDF") }

        val webPageUrl = "https://archive.org/details/$identifier"

        if (downloadOptions.isNotEmpty()) {
            val primary = downloadOptions.first()
            return OnlineDownloadableComic(
                id = identifier,
                title = title,
                author = author.ifBlank { sourceLabel },
                year = year,
                description = description.take(260),
                coverUrl = "https://archive.org/services/img/$identifier",
                downloadUrl = primary.downloadUrl,
                fileName = primary.fileName,
                format = primary.format,
                fileSizeBytes = primary.fileSizeBytes,
                source = sourceLabel,
                hasDirectArchiveDownload = true,
                downloadOptions = downloadOptions,
                webViewerUrl = webPageUrl
            )
        }

        // Fallback: if Archive.org item has public Single Page Processed JP2 ZIP (readable page-by-page online!)
        val hasPublicJp2Pages = publicFiles.any { entry ->
            entry.name?.lowercase()?.endsWith("_jp2.zip") == true ||
                entry.format?.contains("JP2", ignoreCase = true) == true
        }
        if (hasPublicJp2Pages) {
            return OnlineDownloadableComic(
                id = identifier,
                title = title,
                author = author.ifBlank { sourceLabel },
                year = year,
                description = description.take(260),
                coverUrl = "https://archive.org/services/img/$identifier",
                downloadUrl = "https://archive.org/download/$identifier/page/n0_w1200.jpg",
                fileName = "${title.take(48)}.cbz",
                format = "ONLINE",
                fileSizeBytes = 0L,
                source = sourceLabel,
                hasDirectArchiveDownload = false,
                downloadOptions = emptyList(),
                webViewerUrl = webPageUrl
            )
        }
        return null
    }

    private fun buildArchiveDownloadUrl(identifier: String, rawFileName: String): String? {
        val encodedPath = rawFileName
            .split('/')
            .filter { it.isNotBlank() }
            .joinToString("/") { segment ->
                URLEncoder.encode(segment, "UTF-8").replace("+", "%20")
            }
        val url = "https://archive.org/download/$identifier/$encodedPath"
        return url.takeIf { NetworkModule.isSafeHttpsUrl(it) }
    }

    private fun sanitizeSearchQuery(raw: String): String {
        return raw.trim()
            .replace(Regex("""["\\{}\[\]^~*?!()]"""), " ")
            .replace(Regex("""\s+"""), " ")
            .trim()
    }

    private fun extractBaseSeriesQuery(cleanQuery: String): String {
        return cleanQuery
            .replace(Regex("""#\s*\d+"""), " ")
            .replace(Regex("""(?i)\b(?:vol(?:ume)?\.?|v\.?|cap(?:[íi]tulo)?\.?|ed(?:i[çc][ãa]o)?\.?|issue|n[º°]?\.?)\s*\d+\b"""), " ")
            .replace(Regex("""\s+"""), " ")
            .trim()
    }

    /**
     * Searches Open Library and Jikan for rich graphic novel & manga metadata and covers.
     */
    suspend fun searchCatalog(
        query: String,
        lowBandwidthMode: Boolean = false
    ): List<CatalogComicItem> = withContext(Dispatchers.IO) {
        val clean = query.trim()
        if (clean.isBlank()) return@withContext emptyList()
        val jikanLimit = if (lowBandwidthMode) 5 else 8
        val openLibLimit = if (lowBandwidthMode) 6 else 10
        val openLibCoverSize = if (lowBandwidthMode) "M" else "L"

        coroutineScope {
            val jikanDeferred = async {
                runCatching {
                    jikanApi.searchManga(clean, limit = jikanLimit).data.mapNotNull { dto ->
                        val title = dto.titleEnglish?.takeIf { it.isNotBlank() } ?: dto.title ?: return@mapNotNull null
                        CatalogComicItem(
                            id = "mal_${dto.malId}",
                            title = title,
                            author = dto.authors.mapNotNull { it.name }.joinToString(", ").ifBlank { "Mangá / HQ" },
                            coverUrl = if (lowBandwidthMode) {
                                dto.images?.jpg?.imageUrl ?: dto.images?.jpg?.largeImageUrl
                            } else {
                                dto.images?.jpg?.largeImageUrl ?: dto.images?.jpg?.imageUrl
                            },
                            volumesCount = dto.volumes,
                            yearOrStatus = dto.status ?: "",
                            synopsis = dto.synopsis.orEmpty().take(260),
                            source = "MyAnimeList"
                        )
                    }
                }.getOrDefault(emptyList())
            }

            val openLibDeferred = async {
                runCatching {
                    openLibraryApi.searchWorks("$clean comic", limit = openLibLimit).docs.mapNotNull { doc ->
                        val title = doc.title ?: return@mapNotNull null
                        val coverUrl = doc.coverId?.let { "https://covers.openlibrary.org/b/id/$it-$openLibCoverSize.jpg" }
                        CatalogComicItem(
                            id = "ol_${doc.key ?: title.hashCode()}",
                            title = title,
                            author = doc.authorName?.joinToString(", ").orEmpty().ifBlank { "Quadrinhos" },
                            coverUrl = coverUrl,
                            volumesCount = doc.editionCount,
                            yearOrStatus = doc.firstPublishYear?.toString().orEmpty(),
                            synopsis = doc.publisher?.take(2)?.joinToString(" • ").orEmpty(),
                            source = "Open Library"
                        )
                    }
                }.getOrDefault(emptyList())
            }

            (jikanDeferred.await() + openLibDeferred.await())
                .distinctBy { it.title.lowercase().trim() }
        }
    }

    /**
     * Finds high-res cover image candidates across Open Library, MangaDex, Jikan, and Internet Archive,
     * translating common PT-BR hero/franchise titles to English so Brazilian comics reliably get real covers.
     */
    suspend fun findCoversForComic(title: String, seriesName: String): List<CoverCandidate> =
        withContext(Dispatchers.IO) {
            val cleanBase = ComicMetadataParser.extractCleanFolderName(title, seriesName).trim()
            val query = cleanBase.ifBlank { seriesName.ifBlank { title }.trim() }
            if (query.isBlank()) return@withContext emptyList()
            val translatedQuery = translateCommonPtQueryToEn(query).ifBlank { query }
            val franchiseHint = ComicMetadataParser.detectKnownFranchise(title, query)
                ?.let { translateCommonPtQueryToEn(it) }

            coroutineScope {
                val mangaDexJob = async {
                    runCatching {
                        val primary = mangaDexApi.searchManga(title = translatedQuery, limit = 6).data
                        val extra = if (primary.isEmpty() && !translatedQuery.equals(query, ignoreCase = true)) {
                            mangaDexApi.searchManga(title = query, limit = 4).data
                        } else emptyList()
                        (primary + extra).distinctBy { it.id }.mapNotNull { dto ->
                            val coverRel = dto.relationships.firstOrNull { it.type == "cover_art" }
                            val coverFile = coverRel?.attributes?.get("fileName") as? String ?: return@mapNotNull null
                            val url = "https://uploads.mangadex.org/covers/${dto.id}/$coverFile.512.jpg"
                            if (!NetworkModule.isSafeHttpsUrl(url)) return@mapNotNull null
                            val attrs = dto.attributes
                            val bestTitle = attrs?.title?.get("pt-br")
                                ?: attrs?.title?.get("en")
                                ?: attrs?.title?.values?.firstOrNull()
                                ?: query
                            CoverCandidate(
                                id = "md_${dto.id}",
                                title = bestTitle,
                                subtitle = attrs?.year?.toString() ?: "MangaDex",
                                imageUrl = url,
                                source = "MangaDex"
                            )
                        }
                    }.getOrDefault(emptyList())
                }

                val jikanJob = async {
                    runCatching {
                        jikanApi.searchManga(translatedQuery, limit = 6).data.mapNotNull { dto ->
                            val url = dto.images?.jpg?.largeImageUrl ?: dto.images?.jpg?.imageUrl
                            if (url.isNullOrBlank() || !NetworkModule.isSafeHttpsUrl(url)) return@mapNotNull null
                            CoverCandidate(
                                id = "jikan_${dto.malId}",
                                title = dto.titleEnglish?.takeIf { it.isNotBlank() } ?: dto.title.orEmpty(),
                                subtitle = dto.volumes?.let { "$it volumes" } ?: (dto.status ?: "MyAnimeList"),
                                imageUrl = url,
                                source = "MyAnimeList"
                            )
                        }
                    }.getOrDefault(emptyList())
                }

                val openLibJob = async {
                    runCatching {
                        val docsComic = openLibraryApi.searchWorks("$translatedQuery comic", limit = 10).docs
                        val docsPlain = if (docsComic.count { it.coverId != null } < 2) {
                            openLibraryApi.searchWorks(translatedQuery, limit = 10).docs
                        } else emptyList()
                        val combined = docsComic + docsPlain
                        val docsFallback = if (combined.none { it.coverId != null } && !franchiseHint.isNullOrBlank()) {
                            openLibraryApi.searchWorks("$franchiseHint comic", limit = 8).docs
                        } else emptyList()

                        val vol1Regex = Regex("""(?i)(?:\b(?:vol(?:ume)?\.?|book|tomo|tome|issue)\s*0*1\b|#\s*0*1\b|\b0*1\s*$)""")
                        val normalizedSeries = translatedQuery.lowercase().trim()

                        (combined + docsFallback)
                            .distinctBy { it.coverId }
                            .mapNotNull { doc ->
                                val cid = doc.coverId ?: return@mapNotNull null
                                val docTitle = doc.title.orEmpty()
                                val docLower = docTitle.lowercase()
                                val score = when {
                                    docLower.contains(normalizedSeries) && vol1Regex.containsMatchIn(docTitle) -> 3
                                    docLower == normalizedSeries -> 2
                                    docLower.contains(normalizedSeries) -> 1
                                    else -> 0
                                }
                                score to CoverCandidate(
                                    id = "ol_$cid",
                                    title = docTitle,
                                    subtitle = listOfNotNull(
                                        doc.authorName?.firstOrNull(),
                                        doc.firstPublishYear?.toString()
                                    ).joinToString(" • ").ifBlank { "Open Library" },
                                    imageUrl = "https://covers.openlibrary.org/b/id/$cid-L.jpg",
                                    source = "Open Library"
                                )
                            }
                            .sortedByDescending { it.first }
                            .map { it.second }
                    }.getOrDefault(emptyList())
                }

                val archiveJob = async {
                    runCatching {
                        val cleanTerm = sanitizeSearchQuery(translatedQuery)
                        val primaryDocs = archiveApi.searchComics(
                            query = "($cleanTerm) AND mediatype:texts AND (collection:comics OR subject:comics)",
                            rows = 6
                        ).response?.docs.orEmpty()
                        val docs = if (primaryDocs.isNotEmpty()) {
                            primaryDocs
                        } else {
                            archiveApi.searchComics(
                                query = "title:($cleanTerm) AND mediatype:texts",
                                rows = 5
                            ).response?.docs.orEmpty()
                        }
                        docs.mapNotNull { doc ->
                            val id = doc.identifier ?: return@mapNotNull null
                            CoverCandidate(
                                id = "ia_$id",
                                title = doc.title ?: id,
                                subtitle = doc.year ?: "Internet Archive",
                                imageUrl = "https://archive.org/services/img/$id",
                                source = "Archive.org"
                            )
                        }
                    }.getOrDefault(emptyList())
                }

                (openLibJob.await() + mangaDexJob.await() + jikanJob.await() + archiveJob.await())
                    .distinctBy { it.imageUrl }
            }
        }

    /**
     * Searches internet catalogs and Internet Archive for next volumes of a series.
     */
    suspend fun findNextVolumes(seriesName: String, currentVolume: Int?): List<NextVolumeResult> =
        withContext(Dispatchers.IO) {
            val cleanSeries = seriesName.trim()
            if (cleanSeries.isBlank()) return@withContext emptyList()
            val nextVol = (currentVolume ?: 1) + 1

            coroutineScope {
                val archiveJob = async {
                    val primary = searchDownloadableComics("$cleanSeries $nextVol")
                    val fallback = if (primary.isEmpty()) searchDownloadableComics(cleanSeries) else emptyList()
                    (primary + fallback).distinctBy { it.id }.take(5).map { comic ->
                        val parsed = ComicMetadataParser.parseFilename(comic.fileName)
                        NextVolumeResult(
                            id = "ia_${comic.id}",
                            title = comic.title,
                            volumeNumber = parsed.volumeNumber ?: nextVol,
                            subtitle = "${comic.format} • ${comic.source}",
                            coverUrl = comic.coverUrl,
                            totalKnownVolumes = null,
                            source = comic.source,
                            downloadableComic = comic
                        )
                    }
                }

                val openLibJob = async {
                    runCatching {
                        openLibraryApi.searchWorks("$cleanSeries $nextVol", limit = 6).docs.mapNotNull { doc ->
                            val title = doc.title ?: return@mapNotNull null
                            val parsed = ComicMetadataParser.parseFilename(title)
                            NextVolumeResult(
                                id = "ol_${doc.key ?: title.hashCode()}",
                                title = title,
                                volumeNumber = parsed.volumeNumber ?: nextVol,
                                subtitle = listOfNotNull(
                                    doc.publisher?.firstOrNull(),
                                    doc.firstPublishYear?.toString()
                                ).joinToString(" • ").ifBlank { "Catálogo Open Library" },
                                coverUrl = doc.coverId?.let { "https://covers.openlibrary.org/b/id/$it-L.jpg" },
                                totalKnownVolumes = doc.editionCount,
                                source = "Open Library",
                                downloadableComic = null
                            )
                        }
                    }.getOrDefault(emptyList())
                }

                val jikanJob = async {
                    runCatching {
                        jikanApi.searchManga(cleanSeries, limit = 4).data.mapNotNull { dto ->
                            val title = dto.titleEnglish?.takeIf { it.isNotBlank() } ?: dto.title ?: return@mapNotNull null
                            val totalVols = dto.volumes
                            val statusText = when {
                                totalVols != null && currentVolume != null && totalVols > currentVolume ->
                                    "Vol. $nextVol até Vol. $totalVols publicados"
                                totalVols != null -> "$totalVols volumes publicados"
                                else -> dto.status ?: "Em publicação"
                            }
                            NextVolumeResult(
                                id = "mal_${dto.malId}",
                                title = "$title — Vol. $nextVol",
                                volumeNumber = nextVol,
                                subtitle = statusText,
                                coverUrl = dto.images?.jpg?.largeImageUrl ?: dto.images?.jpg?.imageUrl,
                                totalKnownVolumes = totalVols,
                                source = "MyAnimeList",
                                downloadableComic = null
                            )
                        }
                    }.getOrDefault(emptyList())
                }

                (archiveJob.await() + jikanJob.await() + openLibJob.await())
                    .distinctBy { "${it.source}_${it.title.lowercase()}" }
            }
        }

    private fun translateCommonPtQueryToEn(query: String): String {
        val lower = query.lowercase()
        val map = listOf(
            "homem-aranha" to "spider-man",
            "homem aranha" to "spider-man",
            "homem de ferro" to "iron man",
            "homem-formiga" to "ant-man",
            "homem formiga" to "ant-man",
            "capitao america" to "captain america",
            "capitão américa" to "captain america",
            "quarteto fantastico" to "fantastic four",
            "quarteto fantástico" to "fantastic four",
            "os 4 fantasticos" to "fantastic four",
            "os 4 fantásticos" to "fantastic four",
            "vingadores" to "avengers",
            "guerras secretas" to "secret wars",
            "guerra civil" to "civil war",
            "mulher-maravilha" to "wonder woman",
            "mulher maravilha" to "wonder woman",
            "liga da justiça" to "justice league",
            "liga da justica" to "justice league",
            "demolidor" to "daredevil",
            "justiceiro" to "punisher",
            "doutor estranho" to "doctor strange",
            "pantera negra" to "black panther",
            "lanterna verde" to "green lantern",
            "arqueiro verde" to "green arrow",
            "asa noturna" to "nightwing",
            "coringa" to "joker",
            "arlequina" to "harley quinn",
            "jovens titãs" to "teen titans",
            "jovens titas" to "teen titans",
            "invencível" to "invincible",
            "invencivel" to "invincible",
            "guardiões da galáxia" to "guardians of the galaxy",
            "guardioes da galaxia" to "guardians of the galaxy",
            "motoqueiro fantasma" to "ghost rider",
            "cavaleiro da lua" to "moon knight",
            "cavaleiro das trevas" to "dark knight",
            "velho logan" to "old man logan",
            "surfista prateado" to "silver surfer",
            "viúva negra" to "black widow",
            "viuva negra" to "black widow",
            "gavião arqueiro" to "hawkeye",
            "gaviao arqueiro" to "hawkeye",
            "feiticeira escarlate" to "scarlet witch",
            "esquadrão suicida" to "suicide squad",
            "esquadrao suicida" to "suicide squad",
            "100 balas" to "100 bullets",
            "tartarugas ninja" to "teenage mutant ninja turtles",
            "juiz dredd" to "judge dredd",
            "super-herois" to "superhero",
            "super-heróis" to "superhero",
            "ficção científica" to "science fiction",
            "ficcao cientifica" to "science fiction",
            "terror" to "horror",
            "aventura" to "adventure",
            "faroeste" to "western",
            "detetive" to "detective"
        )
        var out = lower
        for ((pt, en) in map) {
            if (out.contains(pt)) out = out.replace(pt, en)
        }
        return out.trim()
    }
}
