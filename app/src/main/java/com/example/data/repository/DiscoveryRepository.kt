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

data class OnlineDownloadableComic(
    val id: String,
    val title: String,
    val author: String,
    val year: String,
    val description: String,
    val coverUrl: String,
    val downloadUrl: String,
    val fileName: String,
    val format: String, // CBZ, CBR, CAPÍTULOS, ONLINE
    val fileSizeBytes: Long,
    val source: String = "Internet Archive",
    val mangaDexMangaId: String? = null,
    val languageTag: String = "",
    val hasDirectArchiveDownload: Boolean = true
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

    /**
     * Searches multiple live open comic repositories in parallel (MangaDex PT-BR/EN,
     * Internet Archive Comics, Golden Age & Digital Comic Museum) returning comics with
     * cover previews ready to open & read or download directly inside QuadriBox.
     */
    suspend fun searchDownloadableComics(rawQuery: String): List<OnlineDownloadableComic> =
        withContext(Dispatchers.IO) {
            val clean = rawQuery.trim().replace("\"", "")
            val translatedEn = translateCommonPtQueryToEn(clean)

            coroutineScope {
                val mangaDexJob = async {
                    searchMangaDexComics(clean, translatedEn)
                }
                val archivePrimaryJob = async {
                    searchInternetArchiveComics(clean, collectionHint = null, sourceLabel = "Internet Archive", maxItems = 10)
                }
                val archiveGoldenAgeJob = async {
                    val q = if (translatedEn.isNotBlank() && !translatedEn.equals(clean, ignoreCase = true)) {
                        translatedEn
                    } else clean
                    searchInternetArchiveComics(
                        cleanQuery = q,
                        collectionHint = "(collection:digitalcomicmuseum OR collection:goldenagecomics OR collection:comics_inbox)",
                        sourceLabel = "Acervo Era de Ouro",
                        maxItems = 8
                    )
                }

                val mangaDexItems = mangaDexJob.await()
                val archivePrimary = archivePrimaryJob.await()
                val archiveGolden = archiveGoldenAgeJob.await()

                // Interleave so user immediately sees both PT-BR/EN readable series and direct CBZ/CBR issues!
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
        englishFallback: String
    ): List<OnlineDownloadableComic> {
        val primary = runCatching {
            if (cleanQuery.isBlank()) {
                mangaDexApi.searchManga(
                    title = null,
                    limit = 10,
                    orderFollowed = "desc"
                ).data
            } else {
                mangaDexApi.searchManga(title = cleanQuery, limit = 12).data
            }
        }.getOrDefault(emptyList())

        val secondary = if (primary.size < 4 && englishFallback.isNotBlank() && !englishFallback.equals(cleanQuery, ignoreCase = true)) {
            runCatching {
                mangaDexApi.searchManga(title = englishFallback, limit = 8).data
            }.getOrDefault(emptyList())
        } else emptyList()

        return (primary + secondary).distinctBy { it.id }.mapNotNull { dto ->
            val attrs = dto.attributes ?: return@mapNotNull null
            val title = attrs.title["pt-br"]
                ?: attrs.title["pt"]
                ?: attrs.title["en"]
                ?: attrs.title.values.firstOrNull()
                ?: return@mapNotNull null

            val coverRel = dto.relationships.firstOrNull { it.type == "cover_art" }
            val coverFile = coverRel?.attributes?.get("fileName") as? String
            val coverUrl = if (!coverFile.isNullOrBlank()) {
                "https://uploads.mangadex.org/covers/${dto.id}/$coverFile.512.jpg"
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

            OnlineDownloadableComic(
                id = "md_${dto.id}",
                title = title,
                author = authorName?.takeIf { it.isNotBlank() } ?: "MangaDex",
                year = attrs.year?.toString().orEmpty(),
                description = desc.replace(Regex("""\[.*?]\(.*?\)"""), "").take(260),
                coverUrl = coverUrl,
                downloadUrl = "https://api.mangadex.org/manga/${dto.id}",
                fileName = "${title.take(48)}.cbz",
                format = "CAPÍTULOS",
                fileSizeBytes = 0L,
                source = "MangaDex",
                mangaDexMangaId = dto.id,
                languageTag = langTag,
                hasDirectArchiveDownload = false
            )
        }
    }

    suspend fun fetchMangaDexChapters(
        mangaId: String,
        seriesTitle: String
    ): List<OnlineChapterItem> = withContext(Dispatchers.IO) {
        val raw = runCatching {
            mangaDexApi.getMangaChapters(mangaId = mangaId, limit = 50).data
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

    suspend fun resolveMangaDexChapterPageUrls(chapterId: String): List<String> = withContext(Dispatchers.IO) {
        val resp = mangaDexApi.getChapterAtHome(chapterId)
        val baseUrl = resp.baseUrl?.trimEnd('/') ?: return@withContext emptyList()
        val chapter = resp.chapter ?: return@withContext emptyList()
        val hash = chapter.hash?.takeIf { it.isNotBlank() } ?: return@withContext emptyList()

        // Prefer dataSaver for fast mobile loading; fallback to full data
        val useSaver = chapter.dataSaver.isNotEmpty()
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
        maxItems: Int
    ): List<OnlineDownloadableComic> {
        val scopeClause = collectionHint
            ?: "(collection:comics OR collection:comic_books OR collection:goldenagecomics OR collection:digitalcomicmuseum OR subject:comics OR subject:\"comic books\" OR subject:\"graphic novels\" OR format:\"Comic Book ZIP\" OR format:\"Comic Book RAR\")"

        val luceneQuery = if (cleanQuery.isBlank()) {
            "mediatype:texts AND $scopeClause AND (format:\"Comic Book ZIP\" OR format:\"Single Page Processed JP2 ZIP\" OR format:\"Comic Book RAR\")"
        } else {
            "($cleanQuery) AND mediatype:texts AND $scopeClause"
        }

        val docs = runCatching {
            archiveApi.searchComics(query = luceneQuery, rows = maxItems + 4).response?.docs.orEmpty()
        }.getOrDefault(emptyList())

        return coroutineScope {
            docs.take(maxItems).mapNotNull { doc ->
                val identifier = doc.identifier ?: return@mapNotNull null
                async {
                    resolveArchiveComicFile(
                        identifier = identifier,
                        title = doc.title ?: identifier,
                        author = doc.creatorText,
                        year = doc.year.orEmpty(),
                        description = doc.descriptionText,
                        sourceLabel = sourceLabel
                    )
                }
            }.awaitAll().filterNotNull()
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
        val comicFile = metadata.files.firstOrNull { entry ->
            val name = entry.name?.lowercase().orEmpty()
            name.endsWith(".cbz") || name.endsWith(".cbr")
        } ?: metadata.files.firstOrNull { entry ->
            val name = entry.name?.lowercase().orEmpty()
            name.endsWith(".pdf") && !name.contains("_text.pdf")
        }

        if (comicFile != null && !comicFile.name.isNullOrBlank()) {
            val fileName = comicFile.name
            val encodedName = URLEncoder.encode(fileName, "UTF-8").replace("+", "%20")
            val downloadUrl = "https://archive.org/download/$identifier/$encodedName"
            if (!NetworkModule.isSafeHttpsUrl(downloadUrl)) return null

            val lowerName = fileName.lowercase()
            val format = when {
                lowerName.endsWith(".cbr") -> "CBR"
                lowerName.endsWith(".pdf") -> "PDF"
                else -> "CBZ"
            }
            val sizeBytes = comicFile.size?.toLongOrNull() ?: 0L

            return OnlineDownloadableComic(
                id = identifier,
                title = title,
                author = author.ifBlank { sourceLabel },
                year = year,
                description = description.take(260),
                coverUrl = "https://archive.org/services/img/$identifier",
                downloadUrl = downloadUrl,
                fileName = fileName,
                format = format,
                fileSizeBytes = sizeBytes,
                source = sourceLabel,
                hasDirectArchiveDownload = true
            )
        }

        // Fallback: if Archive.org item has Single Page Processed JP2 ZIP (readable page-by-page online!)
        val hasJp2Pages = metadata.files.any { entry ->
            entry.name?.lowercase()?.endsWith("_jp2.zip") == true ||
                entry.format?.contains("JP2", ignoreCase = true) == true
        }
        if (hasJp2Pages) {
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
                hasDirectArchiveDownload = false
            )
        }
        return null
    }

    /**
     * Searches Open Library and Jikan for rich graphic novel & manga metadata and covers.
     */
    suspend fun searchCatalog(query: String): List<CatalogComicItem> = withContext(Dispatchers.IO) {
        val clean = query.trim()
        if (clean.isBlank()) return@withContext emptyList()

        coroutineScope {
            val jikanDeferred = async {
                runCatching {
                    jikanApi.searchManga(clean, limit = 8).data.mapNotNull { dto ->
                        val title = dto.titleEnglish?.takeIf { it.isNotBlank() } ?: dto.title ?: return@mapNotNull null
                        CatalogComicItem(
                            id = "mal_${dto.malId}",
                            title = title,
                            author = dto.authors.mapNotNull { it.name }.joinToString(", ").ifBlank { "Mangá / HQ" },
                            coverUrl = dto.images?.jpg?.largeImageUrl ?: dto.images?.jpg?.imageUrl,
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
                    openLibraryApi.searchWorks("$clean comic", limit = 10).docs.mapNotNull { doc ->
                        val title = doc.title ?: return@mapNotNull null
                        val coverUrl = doc.coverId?.let { "https://covers.openlibrary.org/b/id/$it-L.jpg" }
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
     * Finds high-res cover image candidates across Jikan, Open Library, and Internet Archive.
     */
    suspend fun findCoversForComic(title: String, seriesName: String): List<CoverCandidate> =
        withContext(Dispatchers.IO) {
            val query = seriesName.ifBlank { title }.trim()
            if (query.isBlank()) return@withContext emptyList()

            coroutineScope {
                val jikanJob = async {
                    runCatching {
                        jikanApi.searchManga(query, limit = 6).data.mapNotNull { dto ->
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
                        openLibraryApi.searchWorks(query, limit = 10).docs.mapNotNull { doc ->
                            val cid = doc.coverId ?: return@mapNotNull null
                            val url = "https://covers.openlibrary.org/b/id/$cid-L.jpg"
                            CoverCandidate(
                                id = "ol_$cid",
                                title = doc.title.orEmpty(),
                                subtitle = listOfNotNull(
                                    doc.authorName?.firstOrNull(),
                                    doc.firstPublishYear?.toString()
                                ).joinToString(" • ").ifBlank { "Open Library" },
                                imageUrl = url,
                                source = "Open Library"
                            )
                        }
                    }.getOrDefault(emptyList())
                }

                val archiveJob = async {
                    runCatching {
                        val docs = archiveApi.searchComics(
                            query = "($query) AND mediatype:texts AND (collection:comics OR subject:comics)",
                            rows = 6
                        ).response?.docs.orEmpty()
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

                (openLibJob.await() + jikanJob.await() + archiveJob.await())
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
            "capitao america" to "captain america",
            "capitão américa" to "captain america",
            "quarteto fantastico" to "fantastic four",
            "quarteto fantástico" to "fantastic four",
            "vingadores" to "avengers",
            "guerras secretas" to "secret wars",
            "guerra civil" to "civil war",
            "mulher-maravilha" to "wonder woman",
            "mulher maravilha" to "wonder woman",
            "liga da justiça" to "justice league",
            "liga da justica" to "justice league",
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
