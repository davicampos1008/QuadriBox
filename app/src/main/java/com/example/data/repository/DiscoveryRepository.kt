package com.example.data.repository

import com.example.data.archive.ComicMetadataParser
import com.example.data.remote.GoogleDriveApi
import com.example.data.remote.InternetArchiveApi
import com.example.data.remote.JikanApi
import com.example.data.remote.NetworkModule
import com.example.data.remote.OpenLibraryApi
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.withContext
import java.net.URLEncoder

data class OnlineDownloadableComic(
    val id: String,
    val title: String,
    val author: String,
    val year: String,
    val description: String,
    val coverUrl: String,
    val downloadUrl: String,
    val fileName: String,
    val format: String, // CBZ or CBR
    val fileSizeBytes: Long,
    val source: String = "Internet Archive"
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
    val googleDriveApi: GoogleDriveApi = NetworkModule.googleDriveApi
) {

    /**
     * Searches Internet Archive for legal public-domain/open-access comics with real CBZ/CBR downloads.
     */
    suspend fun searchDownloadableComics(rawQuery: String): List<OnlineDownloadableComic> =
        withContext(Dispatchers.IO) {
            val clean = rawQuery.trim().replace("\"", "")
            val luceneQuery = if (clean.isBlank()) {
                "mediatype:texts AND (collection:comics OR subject:\"comic books\") AND (format:\"Comic Book ZIP\" OR format:\"Single Page Processed JP2 ZIP\" OR format:\"Comic Book RAR\")"
            } else {
                "($clean) AND mediatype:texts AND (collection:comics OR subject:comics OR subject:\"comic books\" OR format:\"Comic Book ZIP\" OR format:\"Comic Book RAR\")"
            }

            val docs = runCatching {
                archiveApi.searchComics(query = luceneQuery, rows = 14).response?.docs.orEmpty()
            }.getOrDefault(emptyList())

            coroutineScope {
                docs.take(10).mapNotNull { doc ->
                    val identifier = doc.identifier ?: return@mapNotNull null
                    async {
                        resolveArchiveComicFile(
                            identifier = identifier,
                            title = doc.title ?: identifier,
                            author = doc.creatorText,
                            year = doc.year.orEmpty(),
                            description = doc.descriptionText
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
        description: String
    ): OnlineDownloadableComic? {
        val metadata = runCatching { archiveApi.getItemMetadata(identifier) }.getOrNull() ?: return null
        val comicFile = metadata.files.firstOrNull { entry ->
            val name = entry.name?.lowercase().orEmpty()
            name.endsWith(".cbz") || name.endsWith(".cbr")
        } ?: return null

        val fileName = comicFile.name ?: return null
        val encodedName = URLEncoder.encode(fileName, "UTF-8").replace("+", "%20")
        val downloadUrl = "https://archive.org/download/$identifier/$encodedName"
        if (!NetworkModule.isSafeHttpsUrl(downloadUrl)) return null

        val format = if (fileName.lowercase().endsWith(".cbr")) "CBR" else "CBZ"
        val sizeBytes = comicFile.size?.toLongOrNull() ?: 0L

        return OnlineDownloadableComic(
            id = identifier,
            title = title,
            author = author.ifBlank { "Acervo Aberto" },
            year = year,
            description = description.take(260),
            coverUrl = "https://archive.org/services/img/$identifier",
            downloadUrl = downloadUrl,
            fileName = fileName,
            format = format,
            fileSizeBytes = sizeBytes
        )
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
                            subtitle = "${comic.format} • ${ComicMetadataParser.formatFileSize(comic.fileSizeBytes)} • Disponível para download",
                            coverUrl = comic.coverUrl,
                            totalKnownVolumes = null,
                            source = "Internet Archive",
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

                // Prioritize directly downloadable next volumes first
                (archiveJob.await() + jikanJob.await() + openLibJob.await())
                    .distinctBy { "${it.source}_${it.title.lowercase()}" }
            }
        }
}
