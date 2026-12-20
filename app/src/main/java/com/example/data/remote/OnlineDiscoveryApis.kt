package com.example.data.remote

import com.squareup.moshi.Json
import retrofit2.http.GET
import retrofit2.http.Header
import retrofit2.http.Path
import retrofit2.http.Query

// --- Internet Archive API (Public Domain / Open Access CBZ & CBR) ---

interface InternetArchiveApi {
    @GET("advancedsearch.php")
    suspend fun searchComics(
        @Query("q") query: String,
        @Query("fl[]") fields: List<String> = listOf("identifier", "title", "creator", "year", "description", "downloads"),
        @Query("sort[]") sort: String = "downloads desc",
        @Query("rows") rows: Int = 18,
        @Query("page") page: Int = 1,
        @Query("output") output: String = "json"
    ): ArchiveSearchResponse

    @GET("metadata/{identifier}")
    suspend fun getItemMetadata(
        @Path("identifier") identifier: String
    ): ArchiveMetadataResponse
}

data class ArchiveSearchResponse(
    val response: ArchiveSearchBody? = null
)

data class ArchiveSearchBody(
    val docs: List<ArchiveDoc> = emptyList()
)

data class ArchiveDoc(
    val identifier: String? = null,
    val title: String? = null,
    val creator: Any? = null,
    val year: String? = null,
    val description: Any? = null,
    val downloads: Long? = null
) {
    val creatorText: String
        get() = when (creator) {
            is String -> creator
            is List<*> -> creator.filterIsInstance<String>().joinToString(", ")
            else -> ""
        }

    val descriptionText: String
        get() = when (description) {
            is String -> description
            is List<*> -> description.filterIsInstance<String>().firstOrNull().orEmpty()
            else -> ""
        }
}

data class ArchiveMetadataResponse(
    val files: List<ArchiveFileEntry> = emptyList(),
    @Json(name = "is_dark") val isDark: Boolean? = null,
    val metadata: Map<String, Any?>? = null
) {
    val isAccessRestricted: Boolean
        get() {
            if (isDark == true) return true
            val meta = metadata ?: return false
            val restrictedFlag = meta["access-restricted-item"]?.toString()?.equals("true", ignoreCase = true) == true
            if (restrictedFlag) return true

            val collections = when (val col = meta["collection"]) {
                is String -> listOf(col)
                is List<*> -> col.filterIsInstance<String>()
                else -> emptyList()
            }
            return collections.any { c ->
                val lower = c.lowercase()
                lower == "inlibrary" ||
                    lower == "printdisabled" ||
                    lower == "internetarchivebooks" ||
                    lower.contains("lending")
            }
        }
}

data class ArchiveFileEntry(
    val name: String? = null,
    val format: String? = null,
    val size: String? = null,
    val private: String? = null
) {
    val isPrivateFile: Boolean
        get() = private.equals("true", ignoreCase = true)
}

// --- Open Library API (Western Comics / Graphic Novels Covers & Volumes) ---

interface OpenLibraryApi {
    @GET("search.json")
    suspend fun searchWorks(
        @Query("q") query: String,
        @Query("limit") limit: Int = 15,
        @Query("fields") fields: String = "key,title,author_name,first_publish_year,cover_i,publisher,edition_count"
    ): OpenLibrarySearchResponse
}

data class OpenLibrarySearchResponse(
    val docs: List<OpenLibraryDoc> = emptyList()
)

data class OpenLibraryDoc(
    val key: String? = null,
    val title: String? = null,
    @Json(name = "author_name") val authorName: List<String>? = null,
    @Json(name = "first_publish_year") val firstPublishYear: Int? = null,
    @Json(name = "cover_i") val coverId: Long? = null,
    val publisher: List<String>? = null,
    @Json(name = "edition_count") val editionCount: Int? = null
)

// --- Jikan v4 API (Manga & Graphic Novel High-Res Covers & Volume Counts) ---

interface JikanApi {
    @GET("manga")
    suspend fun searchManga(
        @Query("q") query: String,
        @Query("limit") limit: Int = 12,
        @Query("sfw") sfw: Boolean = true
    ): JikanSearchResponse
}

data class JikanSearchResponse(
    val data: List<JikanMangaDto> = emptyList()
)

data class JikanMangaDto(
    @Json(name = "mal_id") val malId: Long = 0L,
    val title: String? = null,
    @Json(name = "title_english") val titleEnglish: String? = null,
    val volumes: Int? = null,
    val chapters: Int? = null,
    val status: String? = null,
    val score: Double? = null,
    val synopsis: String? = null,
    val images: JikanImagesDto? = null,
    val authors: List<JikanAuthorDto> = emptyList()
)

data class JikanImagesDto(
    val jpg: JikanImageSetDto? = null
)

data class JikanImageSetDto(
    @Json(name = "image_url") val imageUrl: String? = null,
    @Json(name = "large_image_url") val largeImageUrl: String? = null
)

data class JikanAuthorDto(
    val name: String? = null
)

// --- Google Drive REST API v3 ---

interface GoogleDriveApi {
    @GET("drive/v3/files")
    suspend fun listComicFiles(
        @Header("Authorization") authorization: String,
        @Query("q") query: String,
        @Query("fields") fields: String = "nextPageToken,files(id,name,mimeType,size,modifiedTime,thumbnailLink,parents,resourceKey,shortcutDetails(targetId,targetMimeType,targetResourceKey))",
        @Query("orderBy") orderBy: String? = null,
        @Query("pageSize") pageSize: Int = 1000,
        @Query("pageToken") pageToken: String? = null,
        @Query("supportsAllDrives") supportsAllDrives: Boolean = true,
        @Query("includeItemsFromAllDrives") includeItemsFromAllDrives: Boolean = true,
        @Header("X-Goog-Drive-Resource-Keys") resourceKeys: String? = null
    ): DriveFilesResponse

    @GET("drive/v3/files")
    suspend fun listFolders(
        @Header("Authorization") authorization: String,
        @Query("q") query: String,
        @Query("fields") fields: String = "nextPageToken,files(id,name,mimeType,size,parents,resourceKey,shortcutDetails(targetId,targetMimeType,targetResourceKey))",
        @Query("orderBy") orderBy: String? = "name",
        @Query("pageSize") pageSize: Int = 1000,
        @Query("pageToken") pageToken: String? = null,
        @Query("supportsAllDrives") supportsAllDrives: Boolean = true,
        @Query("includeItemsFromAllDrives") includeItemsFromAllDrives: Boolean = true,
        @Header("X-Goog-Drive-Resource-Keys") resourceKeys: String? = null
    ): DriveFilesResponse

    @GET("drive/v3/files/{fileId}")
    suspend fun getFileMetadata(
        @Header("Authorization") authorization: String,
        @Path("fileId") fileId: String,
        @Query("fields") fields: String = "id,name,mimeType,size,modifiedTime,thumbnailLink,parents,resourceKey,shortcutDetails(targetId,targetMimeType,targetResourceKey)",
        @Query("supportsAllDrives") supportsAllDrives: Boolean = true,
        @Header("X-Goog-Drive-Resource-Keys") resourceKeys: String? = null
    ): DriveFileDto

    @retrofit2.http.POST("drive/v3/files")
    suspend fun createFolder(
        @Header("Authorization") authorization: String,
        @retrofit2.http.Body body: DriveCreateFolderRequest,
        @Query("supportsAllDrives") supportsAllDrives: Boolean = true
    ): DriveFileDto

    @GET("drive/v3/about")
    suspend fun getAboutUser(
        @Header("Authorization") authorization: String,
        @Query("fields") fields: String = "user(emailAddress,displayName)"
    ): DriveAboutResponse
}

data class DriveAboutResponse(
    val user: DriveUserDto? = null
)

data class DriveUserDto(
    val emailAddress: String? = null,
    val displayName: String? = null
)

data class DriveCreateFolderRequest(
    val name: String,
    val mimeType: String = "application/vnd.google-apps.folder",
    val parents: List<String>? = null
)

data class DriveFilesResponse(
    val files: List<DriveFileDto> = emptyList(),
    val nextPageToken: String? = null
)

data class DriveShortcutDetailsDto(
    val targetId: String? = null,
    val targetMimeType: String? = null,
    val targetResourceKey: String? = null
)

data class DriveFileDto(
    val id: String = "",
    val name: String = "",
    val mimeType: String? = null,
    val size: String? = null,
    val modifiedTime: String? = null,
    val thumbnailLink: String? = null,
    val parents: List<String>? = null,
    val resourceKey: String? = null,
    val shortcutDetails: DriveShortcutDetailsDto? = null
) {
    val sizeBytes: Long
        get() = size?.toLongOrNull() ?: 0L

    val isFolder: Boolean
        get() = mimeType.equals("application/vnd.google-apps.folder", ignoreCase = true)

    val isShortcut: Boolean
        get() = mimeType.equals("application/vnd.google-apps.shortcut", ignoreCase = true)

    val resolvedTargetId: String
        get() = shortcutDetails?.targetId?.takeIf { it.isNotBlank() } ?: id

    val resolvedMimeType: String?
        get() = if (isShortcut) shortcutDetails?.targetMimeType ?: mimeType else mimeType

    val isFolderOrFolderShortcut: Boolean
        get() = isFolder || (isShortcut && shortcutDetails?.targetMimeType.equals("application/vnd.google-apps.folder", ignoreCase = true))
}

// --- Wikipedia MediaWiki API (PT-BR & EN for live Comic Campaign / Storyline Reading Orders) ---

interface WikipediaApi {
    @GET("api.php")
    suspend fun searchArticles(
        @Query("action") action: String = "query",
        @Query("list") list: String = "search",
        @Query("srsearch") search: String,
        @Query("srlimit") limit: Int = 5,
        @Query("format") format: String = "json"
    ): WikiSearchResponse

    @GET("api.php")
    suspend fun getArticleExtract(
        @Query("action") action: String = "query",
        @Query("prop") prop: String = "extracts|pageimages",
        @Query("exintro") exintro: Int = 1,
        @Query("explaintext") explaintext: Int = 1,
        @Query("pithumbsize") thumbSize: Int = 500,
        @Query("pageids") pageId: Long,
        @Query("format") format: String = "json",
        @Query("formatversion") formatVersion: Int = 2
    ): WikiExtractResponse

    @GET("api.php")
    suspend fun getArticleWikitext(
        @Query("action") action: String = "parse",
        @Query("pageid") pageId: Long,
        @Query("prop") prop: String = "wikitext",
        @Query("format") format: String = "json",
        @Query("formatversion") formatVersion: Int = 2
    ): WikiParseResponse
}

data class WikiSearchResponse(
    val query: WikiSearchQuery? = null
)

data class WikiSearchQuery(
    val search: List<WikiSearchHit> = emptyList()
)

data class WikiSearchHit(
    val pageid: Long = 0L,
    val title: String = "",
    val snippet: String = ""
)

data class WikiExtractResponse(
    val query: WikiExtractQuery? = null
)

data class WikiExtractQuery(
    val pages: List<WikiPageDetail> = emptyList()
)

data class WikiPageDetail(
    val pageid: Long = 0L,
    val title: String = "",
    val extract: String? = null,
    val thumbnail: WikiThumbnail? = null
)

data class WikiThumbnail(
    val source: String? = null
)

data class WikiParseResponse(
    val parse: WikiParseBody? = null
)

data class WikiParseBody(
    val title: String = "",
    val wikitext: String? = null
)

// --- MangaDex Open API v5 (Direct Cover Previews & Readable PT-BR/EN Chapters In-App) ---

interface MangaDexApi {
    @GET("manga")
    suspend fun searchManga(
        @Query("title") title: String? = null,
        @Query("limit") limit: Int = 12,
        @Query("includes[]") includes: List<String> = listOf("cover_art", "author"),
        @Query("contentRating[]") contentRating: List<String> = listOf("safe", "suggestive"),
        @Query("status[]") status: List<String>? = null,
        @Query("originalLanguage[]") originalLanguage: List<String>? = null,
        @Query("availableTranslatedLanguage[]") availableTranslatedLanguage: List<String>? = null,
        @Query("includedTags[]") includedTags: List<String>? = null,
        @Query("excludedTags[]") excludedTags: List<String>? = null,
        @Query("hasAvailableChapters") hasAvailableChapters: String = "true",
        @Query("order[followedCount]") orderFollowed: String? = null
    ): MangaDexListResponse

    @GET("manga/tag")
    suspend fun getTags(): MangaDexTagListResponse

    @GET("manga/{mangaId}/feed")
    suspend fun getMangaChapters(
        @Path("mangaId") mangaId: String,
        @Query("translatedLanguage[]") languages: List<String> = listOf("pt-br", "pt", "en"),
        @Query("order[volume]") orderVolume: String = "asc",
        @Query("order[chapter]") orderChapter: String = "asc",
        @Query("contentRating[]") contentRating: List<String> = listOf("safe", "suggestive"),
        @Query("limit") limit: Int = 40
    ): MangaDexChapterFeedResponse

    @GET("at-home/server/{chapterId}")
    suspend fun getChapterAtHome(
        @Path("chapterId") chapterId: String
    ): MangaDexAtHomeResponse
}

data class MangaDexTagListResponse(
    val data: List<MangaDexTagDto> = emptyList()
)

data class MangaDexTagDto(
    val id: String = "",
    val attributes: MangaDexTagAttributes? = null
)

data class MangaDexTagAttributes(
    val name: Map<String, String> = emptyMap(),
    val group: String? = null
)

data class MangaDexListResponse(
    val data: List<MangaDexMangaDto> = emptyList()
)

data class MangaDexMangaDto(
    val id: String = "",
    val attributes: MangaDexMangaAttributes? = null,
    val relationships: List<MangaDexRelationship> = emptyList()
)

data class MangaDexMangaAttributes(
    val title: Map<String, String> = emptyMap(),
    val description: Map<String, String> = emptyMap(),
    val year: Int? = null,
    val status: String? = null,
    val originalLanguage: String? = null,
    val availableTranslatedLanguages: List<String> = emptyList()
)

data class MangaDexRelationship(
    val id: String = "",
    val type: String = "",
    val attributes: Map<String, Any>? = null
)

data class MangaDexChapterFeedResponse(
    val data: List<MangaDexChapterDto> = emptyList()
)

data class MangaDexChapterDto(
    val id: String = "",
    val attributes: MangaDexChapterAttributes? = null
)

data class MangaDexChapterAttributes(
    val volume: String? = null,
    val chapter: String? = null,
    val title: String? = null,
    val translatedLanguage: String? = null,
    val pages: Int = 0,
    val externalUrl: String? = null
)

data class MangaDexAtHomeResponse(
    val baseUrl: String? = null,
    val chapter: MangaDexAtHomeChapter? = null
)

data class MangaDexAtHomeChapter(
    val hash: String? = null,
    val data: List<String> = emptyList(),
    val dataSaver: List<String> = emptyList()
)

