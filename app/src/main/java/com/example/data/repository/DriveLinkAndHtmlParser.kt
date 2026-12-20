package com.example.data.repository

import com.example.data.archive.ComicMetadataParser

enum class DriveParsedItemKind {
    FOLDER,
    FILE,
    LINK_DOC,
    LINK_SHEET,
    LINK_TEXT_FILE,
    UNKNOWN_DRIVE_ID
}

data class DriveFolderRef(
    val id: String,
    val resourceKey: String? = null
)

data class DriveFileRef(
    val id: String,
    val resourceKey: String? = null
)

data class ParsedDrivePageItem(
    val id: String,
    val name: String,
    val kind: DriveParsedItemKind,
    val mimeType: String? = null,
    val format: String? = null,
    val sizeBytes: Long = 0L,
    val resourceKey: String? = null
)

data class ParsedDrivePageResult(
    val folderTitle: String? = null,
    val items: List<ParsedDrivePageItem> = emptyList(),
    val usedStructuredJson: Boolean = false
)

data class ExtractedLinksBundle(
    val driveFolders: List<DriveFolderRef> = emptyList(),
    val driveFiles: List<DriveFileRef> = emptyList(),
    val driveOpenIds: List<DriveFolderRef> = emptyList(),
    val googleDocIds: List<String> = emptyList(),
    val googleSheetIds: List<String> = emptyList(),
    val directComicUrls: List<String> = emptyList()
) {
    val isEmpty: Boolean
        get() = driveFolders.isEmpty() &&
            driveFiles.isEmpty() &&
            driveOpenIds.isEmpty() &&
            googleDocIds.isEmpty() &&
            googleSheetIds.isEmpty() &&
            directComicUrls.isEmpty()
}

/**
 * Multi-format parser for Google Drive public folder HTML (`_DRIVE_ivd` JSON, `AF_initDataCallback`,
 * `embeddedfolderview` flip-entries, `data-id` fallback) and pasted/embedded link collections.
 * Pure Kotlin (no Android framework dependencies) so it works identically on Android and JVM unit tests.
 */
object DriveLinkAndHtmlParser {

    val DRIVE_ID_REGEX = Regex("""^[a-zA-Z0-9_-]{12,80}$""")
    private val resourceKeyParamRegex = Regex("""[?&]resourcekey=([a-zA-Z0-9_-]{4,64})""", RegexOption.IGNORE_CASE)
    private val htmlTagRegex = Regex("""<[^>]+>""")
    private val titleTagRegex = Regex("""<title>(.*?)</title>""", setOf(RegexOption.IGNORE_CASE, RegexOption.DOT_MATCHES_ALL))
    private val ogTitleRegex = Regex("""<meta[^>]+property=["']og:title["'][^>]+content=["']([^"']+)["']""", RegexOption.IGNORE_CASE)
    private val ogTitleReversedRegex = Regex("""<meta[^>]+content=["']([^"']+)["'][^>]+property=["']og:title["']""", RegexOption.IGNORE_CASE)

    private val nonComicExtensions = setOf(
        "jpg", "jpeg", "png", "gif", "webp", "bmp", "svg", "ico", "heic", "tiff",
        "mp4", "mkv", "avi", "mov", "wmv", "webm", "flv", "m4v",
        "mp3", "wav", "flac", "aac", "ogg", "m4a",
        "exe", "msi", "apk", "aab", "dmg", "iso", "bat", "sh", "dll", "so",
        "doc", "docx", "xls", "xlsx", "ppt", "pptx", "odt", "ods", "odp",
        "ini", "nfo", "sfv", "par2", "torrent", "json", "xml", "yaml", "yml", "db", "sqlite"
    )

    private val linkTextExtensions = setOf("txt", "url", "webloc", "html", "htm", "md", "csv")

    private val urlScanRegex = Regex("""https?://[^\s"'<>\]\)]+""", RegexOption.IGNORE_CASE)

    fun extractDriveFolderRef(input: String): DriveFolderRef? {
        val cleaned = normalizeEscapedUrlText(input).trim()
        val folderPatterns = listOf(
            Regex("""drive\.google\.com/(?:drive/)?(?:u/\d+/)?(?:mobile/)?folders/([a-zA-Z0-9_-]{12,80})""", RegexOption.IGNORE_CASE),
            Regex("""drive\.google\.com/(?:embedded)?folderview\?[^"'\s<>]*?\bid=([a-zA-Z0-9_-]{12,80})""", RegexOption.IGNORE_CASE)
        )
        for (regex in folderPatterns) {
            val match = regex.find(cleaned)
            if (match != null) {
                val id = match.groupValues[1]
                val rk = extractResourceKeyNear(cleaned, match.range.first)
                return DriveFolderRef(id = id, resourceKey = rk)
            }
        }
        return null
    }

    fun extractDriveFileRef(input: String): DriveFileRef? {
        val cleaned = normalizeEscapedUrlText(input).trim()
        val filePatterns = listOf(
            Regex("""(?:drive|docs)\.google\.com/file/d/([a-zA-Z0-9_-]{12,80})""", RegexOption.IGNORE_CASE),
            Regex("""drive\.usercontent\.google\.com/download\?[^"'\s<>]*?\bid=([a-zA-Z0-9_-]{12,80})""", RegexOption.IGNORE_CASE),
            Regex("""drive\.google\.com/uc\?[^"'\s<>]*?\bid=([a-zA-Z0-9_-]{12,80})""", RegexOption.IGNORE_CASE)
        )
        for (regex in filePatterns) {
            val match = regex.find(cleaned)
            if (match != null) {
                val id = match.groupValues[1]
                val rk = extractResourceKeyNear(cleaned, match.range.first)
                return DriveFileRef(id = id, resourceKey = rk)
            }
        }
        return null
    }

    fun extractDriveOpenRef(input: String): DriveFolderRef? {
        val cleaned = normalizeEscapedUrlText(input).trim()
        val match = Regex("""drive\.google\.com/open\?[^"'\s<>]*?\bid=([a-zA-Z0-9_-]{12,80})""", RegexOption.IGNORE_CASE).find(cleaned)
            ?: return null
        val id = match.groupValues[1]
        val rk = extractResourceKeyNear(cleaned, match.range.first)
        return DriveFolderRef(id = id, resourceKey = rk)
    }

    fun extractResourceKey(url: String): String? {
        val cleaned = normalizeEscapedUrlText(url)
        return resourceKeyParamRegex.find(cleaned)?.groupValues?.get(1)
    }

    /**
     * Extracts a Google Drive file ID from any Drive URL variant:
     * API v3 (`googleapis.com/drive/v3/files/<id>`), `drive.usercontent.google.com/download?id=<id>`,
     * `drive.google.com/file/d/<id>`, `drive.google.com/uc?id=<id>`, or `drive.google.com/open?id=<id>`.
     */
    fun extractAnyDriveFileId(url: String): String? {
        val cleaned = normalizeEscapedUrlText(url).trim()
        val apiMatch = Regex("""googleapis\.com/drive/v3/files/([a-zA-Z0-9_-]{12,80})""", RegexOption.IGNORE_CASE).find(cleaned)
        if (apiMatch != null) return apiMatch.groupValues[1]
        return extractDriveFileRef(cleaned)?.id ?: extractDriveOpenRef(cleaned)?.id
    }

    /**
     * Parses Google Drive's large-file virus-scan HTML confirmation page (`<form id="download-form" action="...">`,
     * `<a id="uc-download-link" href="...">`, or inline `confirm=`/`uuid=` tokens) and builds the direct
     * confirmed HTTPS download URL. Returns null if the HTML is a login/error page.
     */
    fun extractDriveVirusScanConfirmUrl(html: String, fallbackFileId: String): String? {
        if (html.isBlank()) return null
        val formMatch = Regex(
            """<form\b[^>]*id=["']download-form["'][^>]*action=["']([^"']+)["'][^>]*>(.*?)</form>""",
            setOf(RegexOption.IGNORE_CASE, RegexOption.DOT_MATCHES_ALL)
        ).find(html) ?: Regex(
            """<form\b[^>]*action=["']([^"']*(?:drive\.usercontent\.google\.com/download|drive\.google\.com/uc)[^"']*)["'][^>]*>(.*?)</form>""",
            setOf(RegexOption.IGNORE_CASE, RegexOption.DOT_MATCHES_ALL)
        ).find(html)

        if (formMatch != null) {
            val actionUrl = normalizeEscapedUrlText(formMatch.groupValues[1]).trim()
            val resolvedAction = if (actionUrl.startsWith("/")) "https://drive.google.com$actionUrl" else actionUrl
            val formBody = formMatch.groupValues[2]
            val params = linkedMapOf<String, String>()
            val inputRegex = Regex("""<input\b[^>]*>""", RegexOption.IGNORE_CASE)
            val nameAttrRegex = Regex("""\bname=["']([^"']+)["']""", RegexOption.IGNORE_CASE)
            val valueAttrRegex = Regex("""\bvalue=["']([^"']*)["']""", RegexOption.IGNORE_CASE)
            inputRegex.findAll(formBody).forEach { tag ->
                val name = nameAttrRegex.find(tag.value)?.groupValues?.get(1)?.trim()
                val value = valueAttrRegex.find(tag.value)?.groupValues?.get(1)?.let { normalizeEscapedUrlText(it) }
                if (!name.isNullOrBlank() && value != null) {
                    params[name] = value
                }
            }
            if (params.isNotEmpty() && resolvedAction.startsWith("https://", ignoreCase = true)) {
                val baseAction = resolvedAction.substringBefore('?')
                val query = params.entries.joinToString("&") { (k, v) ->
                    "${java.net.URLEncoder.encode(k, "UTF-8")}=${java.net.URLEncoder.encode(v, "UTF-8")}"
                }
                return "$baseAction?$query"
            }
        }

        // Classic Google Drive large-file confirmation anchor: <a id="uc-download-link" href="/uc?export=download&amp;confirm=...&amp;id=...">
        val ucLinkHref = Regex(
            """<a\b[^>]*\bid=["']uc-download-link["'][^>]*\bhref=["']([^"']+)["']""",
            RegexOption.IGNORE_CASE
        ).find(html)?.groupValues?.get(1)
            ?: Regex(
                """<a\b[^>]*\bhref=["']([^"']+)["'][^>]*\bid=["']uc-download-link["']""",
                RegexOption.IGNORE_CASE
            ).find(html)?.groupValues?.get(1)
            ?: Regex(
                """href=["']((?:https://drive(?:\.usercontent)?\.google\.com)?/(?:uc|download)\?[^"']*\bconfirm=[^"']+)["']""",
                RegexOption.IGNORE_CASE
            ).find(html)?.groupValues?.get(1)

        if (!ucLinkHref.isNullOrBlank()) {
            val normalizedHref = normalizeEscapedUrlText(ucLinkHref).trim()
            val fullUrl = if (normalizedHref.startsWith("/")) "https://drive.google.com$normalizedHref" else normalizedHref
            if (fullUrl.startsWith("https://", ignoreCase = true)) {
                return fullUrl
            }
        }

        val uuid = Regex("""name=["']uuid["'][^>]*value=["']([^"']+)["']""", RegexOption.IGNORE_CASE)
            .find(html)?.groupValues?.get(1)
        val confirm = Regex("""name=["']confirm["'][^>]*value=["']([^"']+)["']""", RegexOption.IGNORE_CASE)
            .find(html)?.groupValues?.get(1)
            ?: Regex("""[?&]confirm=([a-zA-Z0-9_-]+)""", RegexOption.IGNORE_CASE).find(html)?.groupValues?.get(1)
        val rk = extractResourceKey(html)

        if (!uuid.isNullOrBlank() || !confirm.isNullOrBlank()) {
            val effectiveConfirm = confirm?.takeIf { it.isNotBlank() } ?: "t"
            return buildString {
                append("https://drive.usercontent.google.com/download?id=")
                append(fallbackFileId)
                append("&export=download&confirm=")
                append(java.net.URLEncoder.encode(effectiveConfirm, "UTF-8"))
                if (!uuid.isNullOrBlank()) {
                    append("&uuid=")
                    append(java.net.URLEncoder.encode(uuid, "UTF-8"))
                }
                if (!rk.isNullOrBlank()) {
                    append("&resourcekey=")
                    append(java.net.URLEncoder.encode(rk, "UTF-8"))
                }
            }
        }
        return null
    }

    /**
     * Classifies a failed Google Drive download across both authenticated API and public download attempts
     * so a public 404 for a private/shared file never masks an actionable 401/403 permission error.
     */
    fun classifyDriveDownloadError(
        authHttpCode: Int?,
        publicHttpCode: Int?,
        preferDriveAuth: Boolean,
        hadDriveToken: Boolean,
        accountEmail: String?
    ): String {
        val accountHint = accountEmail?.takeIf { it.isNotBlank() }?.let { " ($it)" }.orEmpty()
        if (authHttpCode == 401 || authHttpCode == 403) {
            return "Sem permissão no Google Drive (HTTP $authHttpCode). Abra a aba Drive e conecte sua conta$accountHint neste aparelho para liberar o download."
        }
        if (preferDriveAuth && !hadDriveToken && (publicHttpCode == 401 || publicHttpCode == 403 || publicHttpCode == 404)) {
            return "Conecte sua conta Google Drive$accountHint na aba Drive para baixar este arquivo privado ou compartilhado com você."
        }
        if (authHttpCode == 429 || publicHttpCode == 429) {
            return "Limite temporário do Google Drive atingido (HTTP 429). Aguarde alguns instantes e tente novamente."
        }
        if (publicHttpCode == 401 || publicHttpCode == 403) {
            return "Acesso restrito no Google Drive (HTTP $publicHttpCode). Abra a aba Drive e conecte sua conta$accountHint ou libere o link como público."
        }
        if (authHttpCode == 404 && (publicHttpCode == null || publicHttpCode == 404)) {
            return "Arquivo não encontrado no Google Drive (HTTP 404). Verifique se foi movido, excluído ou se o acesso foi revogado."
        }
        if (publicHttpCode == 404 && !hadDriveToken) {
            return "Arquivo privado ou removido no Google Drive (HTTP 404). Se for de uma pasta compartilhada, conecte sua conta na aba Drive."
        }
        val code = authHttpCode ?: publicHttpCode ?: 500
        return when (code) {
            404 -> "Arquivo não encontrado no Google Drive (HTTP 404). Verifique se foi movido ou excluído no Drive."
            else -> "Erro ao baixar do Google Drive (HTTP $code). Tente novamente em instantes."
        }
    }

    fun extractAllUrls(rawText: String): List<String> {
        val normalized = normalizeEscapedUrlText(rawText)
        return urlScanRegex.findAll(normalized)
            .map { it.value.trimEnd('.', ',', ';', ')', ']', '>', '"', '\'') }
            .filter { it.isNotBlank() }
            .distinct()
            .toList()
    }

    fun extractLinksFromText(rawText: String): ExtractedLinksBundle {
        val normalized = normalizeEscapedUrlText(rawText)
        val folders = linkedMapOf<String, DriveFolderRef>()
        val files = linkedMapOf<String, DriveFileRef>()
        val openIds = linkedMapOf<String, DriveFolderRef>()
        val docIds = linkedSetOf<String>()
        val sheetIds = linkedSetOf<String>()
        val directComics = linkedSetOf<String>()

        val urls = extractAllUrls(normalized)
        for (url in urls) {
            val lower = url.lowercase()
            when {
                lower.contains("drive.google.com") || lower.contains("drive.usercontent.google.com") || lower.contains("docs.google.com") -> {
                    val folder = extractDriveFolderRef(url)
                    if (folder != null) {
                        folders.putIfAbsent(folder.id, folder)
                        continue
                    }
                    val file = extractDriveFileRef(url)
                    if (file != null) {
                        files.putIfAbsent(file.id, file)
                        continue
                    }
                    val open = extractDriveOpenRef(url)
                    if (open != null) {
                        openIds.putIfAbsent(open.id, open)
                        continue
                    }
                    val docMatch = Regex("""docs\.google\.com/document/d/([a-zA-Z0-9_-]{12,80})""", RegexOption.IGNORE_CASE).find(url)
                    if (docMatch != null) {
                        docIds.add(docMatch.groupValues[1])
                        continue
                    }
                    val sheetMatch = Regex("""docs\.google\.com/spreadsheets/d/([a-zA-Z0-9_-]{12,80})""", RegexOption.IGNORE_CASE).find(url)
                    if (sheetMatch != null) {
                        sheetIds.add(sheetMatch.groupValues[1])
                        continue
                    }
                }
                lower.startsWith("https://") -> {
                    val pathWithoutQuery = url.substringBefore('?').substringBefore('#')
                    val fmt = ComicMetadataParser.extractFormatFromNameOrMime(pathWithoutQuery)
                    if (fmt != null) {
                        directComics.add(url)
                    }
                }
            }
        }

        // Also catch raw /folders/ or /file/d/ snippets even without scheme
        Regex("""/folders/([a-zA-Z0-9_-]{12,80})""", RegexOption.IGNORE_CASE).findAll(normalized).forEach { m ->
            val id = m.groupValues[1]
            if (id !in folders) {
                folders[id] = DriveFolderRef(id, extractResourceKeyNear(normalized, m.range.first))
            }
        }
        Regex("""/file/d/([a-zA-Z0-9_-]{12,80})""", RegexOption.IGNORE_CASE).findAll(normalized).forEach { m ->
            val id = m.groupValues[1]
            if (id !in files && id !in folders) {
                files[id] = DriveFileRef(id, extractResourceKeyNear(normalized, m.range.first))
            }
        }

        return ExtractedLinksBundle(
            driveFolders = folders.values.toList(),
            driveFiles = files.values.toList(),
            driveOpenIds = openIds.values.filter { it.id !in folders && it.id !in files },
            googleDocIds = docIds.toList(),
            googleSheetIds = sheetIds.toList(),
            directComicUrls = directComics.toList()
        )
    }

    /**
     * Parses the full Google Drive public folder page (`https://drive.google.com/drive/folders/<ID>`).
     * Extracts `_DRIVE_ivd` JSON (complete list including shortcuts, MIME types, sizes, resource keys)
     * and falls back to `AF_initDataCallback` and DOM `data-id` attributes if needed.
     */
    fun parseDriveFolderPageHtml(html: String, parentFolderId: String): ParsedDrivePageResult {
        if (html.isBlank()) return ParsedDrivePageResult()

        val folderTitle = extractFolderTitleFromHtml(html)
        val mergedById = linkedMapOf<String, ParsedDrivePageItem>()
        var usedJson = false

        // 1. Primary: window['_DRIVE_ivd'] escaped JSON payload (linear O(N) scan — safe for multi-MB folders)
        val rawIvd = extractJsAssignedStringLiteral(html, "_DRIVE_ivd")
        if (!rawIvd.isNullOrBlank()) {
            val unescaped = unescapeJsStringLiteral(rawIvd)
            val parsedJson = parseLenientJson(unescaped)
            if (parsedJson != null) {
                val extracted = extractDriveItemsFromJsonTree(parsedJson, parentFolderId)
                if (extracted.isNotEmpty()) {
                    usedJson = true
                    extracted.forEach { item -> mergedById.putIfAbsent(item.id, item) }
                }
            }
        }

        // 2. Secondary: ALWAYS merge AF_initDataCallback data arrays because _DRIVE_ivd SSR can truncate large folders
        extractAfInitDataArrays(html).forEach { rawArr ->
            val tree = parseLenientJson(rawArr)
            if (tree != null) {
                extractDriveItemsFromJsonTree(tree, parentFolderId).forEach { item ->
                    mergedById.putIfAbsent(item.id, item)
                }
            }
        }

        // 3. Tertiary: DOM data-id nodes (mobile/lite Drive view)
        if (mergedById.isEmpty()) {
            val dataIdRegex = Regex(
                """data-id=["']([a-zA-Z0-9_-]{12,80})["'][^>]*?(?:data-tooltip=["']([^"']+)["']|aria-label=["']([^"']+)["'])""",
                RegexOption.IGNORE_CASE
            )
            dataIdRegex.findAll(html).forEach { match ->
                val id = match.groupValues[1]
                if (id == parentFolderId) return@forEach
                val rawLabel = cleanHtmlText(match.groupValues[2].ifBlank { match.groupValues[3] })
                if (rawLabel.isBlank()) return@forEach
                val item = classifyDomItem(id = id, title = rawLabel, href = null, iconHint = rawLabel)
                if (item != null) mergedById.putIfAbsent(item.id, item)
            }
        }

        return ParsedDrivePageResult(
            folderTitle = folderTitle,
            items = mergedById.values.toList(),
            usedStructuredJson = usedJson
        )
    }

    /**
     * Parses `https://drive.google.com/embeddedfolderview?id=<ID>#list` HTML.
     * Supports flip-entry blocks (including icons, shortcuts, resource keys, and truncated titles)
     * plus all Drive anchor variants (`/drive/folders/`, `/drive/u/0/folders/`, `/folderview?id=`,
     * `/open?id=`, `/file/d/`, `docs.google.com/document/d/`, `docs.google.com/spreadsheets/d/`).
     */
    fun parseEmbeddedFolderViewHtml(html: String, parentFolderId: String): ParsedDrivePageResult {
        if (html.isBlank()) return ParsedDrivePageResult()

        val folderTitle = extractFolderTitleFromHtml(html)
        val mergedById = linkedMapOf<String, ParsedDrivePageItem>()

        // 1. Parse each flip-entry block independently (matches id="entry-..." regardless of attribute order)
        val entryStarts = Regex("""<div\b[^>]*\bid=["']entry-([a-zA-Z0-9_-]{12,80})["'][^>]*>""", RegexOption.IGNORE_CASE)
            .findAll(html)
            .toList()

        for (idx in entryStarts.indices) {
            val start = entryStarts[idx]
            val entryId = start.groupValues[1]
            if (entryId == parentFolderId) continue
            val blockStart = start.range.first
            val blockEnd = if (idx + 1 < entryStarts.size) {
                entryStarts[idx + 1].range.first
            } else {
                minOf(html.length, blockStart + 4000)
            }
            val block = html.substring(blockStart, blockEnd)

            val titleMatch = Regex("""class=["'][^"']*flip-entry-title[^"']*["'][^>]*>(.*?)</div>""", setOf(RegexOption.IGNORE_CASE, RegexOption.DOT_MATCHES_ALL))
                .find(block)
            val title = titleMatch?.groupValues?.get(1)?.let { cleanHtmlText(htmlTagRegex.replace(it, " ")) }.orEmpty()

            val hrefMatch = Regex("""href=["']([^"']+)["']""", RegexOption.IGNORE_CASE).find(block)
            val rawHref = hrefMatch?.groupValues?.get(1)?.let { normalizeEscapedUrlText(it) }
            val href = rawHref?.let {
                if (it.startsWith("/")) "https://drive.google.com$it" else it
            }

            val imgSrcs = Regex("""<img[^>]+src=["']([^"']+)["']""", RegexOption.IGNORE_CASE)
                .findAll(block)
                .map { it.groupValues[1] }
                .joinToString(" ")

            val resolvedId = href?.let {
                extractDriveFolderRef(it)?.id
                    ?: extractDriveFileRef(it)?.id
                    ?: extractDriveOpenRef(it)?.id
                    ?: Regex("""docs\.google\.com/(?:document|spreadsheets)/d/([a-zA-Z0-9_-]{12,80})""", RegexOption.IGNORE_CASE).find(it)?.groupValues?.get(1)
            } ?: entryId

            if (resolvedId == parentFolderId) continue
            val rk = href?.let { extractResourceKey(it) }
            val item = classifyDomItem(
                id = resolvedId,
                title = title,
                href = href,
                iconHint = imgSrcs,
                resourceKey = rk
            )
            if (item != null) {
                mergedById.putIfAbsent(item.id, item)
            }
        }

        // 2. Also scan all <a> tags across the HTML (both full Drive/Docs URLs and relative Drive paths)
        val anchorRegex = Regex(
            """<a\b[^>]*href=["']((?:https?://(?:drive|docs)\.google\.com)?/(?:drive/|folders/|file/d/|folderview|embeddedfolderview|open\?|document/d/|spreadsheets/d/)[^"']*)["'][^>]*>(.*?)</a>""",
            setOf(RegexOption.IGNORE_CASE, RegexOption.DOT_MATCHES_ALL)
        )
        anchorRegex.findAll(html).forEach { match ->
            val rawAnchorHref = normalizeEscapedUrlText(match.groupValues[1])
            val href = if (rawAnchorHref.startsWith("/")) "https://drive.google.com$rawAnchorHref" else rawAnchorHref
            val innerHtml = match.groupValues[2]
            val title = cleanHtmlText(htmlTagRegex.replace(innerHtml, " "))
            val iconHint = Regex("""<img[^>]+src=["']([^"']+)["']""", RegexOption.IGNORE_CASE)
                .findAll(innerHtml).map { it.groupValues[1] }.joinToString(" ")

            val folderRef = extractDriveFolderRef(href)
            if (folderRef != null && folderRef.id != parentFolderId) {
                mergedById.putIfAbsent(
                    folderRef.id,
                    ParsedDrivePageItem(
                        id = folderRef.id,
                        name = title,
                        kind = DriveParsedItemKind.FOLDER,
                        mimeType = "application/vnd.google-apps.folder",
                        resourceKey = folderRef.resourceKey
                    )
                )
                return@forEach
            }

            val fileRef = extractDriveFileRef(href)
            if (fileRef != null && fileRef.id != parentFolderId) {
                val item = classifyDomItem(fileRef.id, title, href, iconHint, fileRef.resourceKey)
                if (item != null) mergedById.putIfAbsent(item.id, item)
                return@forEach
            }

            val openRef = extractDriveOpenRef(href)
            if (openRef != null && openRef.id != parentFolderId) {
                val item = classifyDomItem(openRef.id, title, href, iconHint, openRef.resourceKey)
                if (item != null) mergedById.putIfAbsent(item.id, item)
                return@forEach
            }

            val docMatch = Regex("""docs\.google\.com/document/d/([a-zA-Z0-9_-]{12,80})""", RegexOption.IGNORE_CASE).find(href)
            if (docMatch != null) {
                val docId = docMatch.groupValues[1]
                mergedById.putIfAbsent(
                    docId,
                    ParsedDrivePageItem(id = docId, name = title.ifBlank { "Documento de Links" }, kind = DriveParsedItemKind.LINK_DOC)
                )
                return@forEach
            }

            val sheetMatch = Regex("""docs\.google\.com/spreadsheets/d/([a-zA-Z0-9_-]{12,80})""", RegexOption.IGNORE_CASE).find(href)
            if (sheetMatch != null) {
                val sheetId = sheetMatch.groupValues[1]
                mergedById.putIfAbsent(
                    sheetId,
                    ParsedDrivePageItem(id = sheetId, name = title.ifBlank { "Planilha de Links" }, kind = DriveParsedItemKind.LINK_SHEET)
                )
            }
        }

        return ParsedDrivePageResult(
            folderTitle = folderTitle,
            items = mergedById.values.toList(),
            usedStructuredJson = false
        )
    }

    private fun classifyDomItem(
        id: String,
        title: String,
        href: String?,
        iconHint: String,
        resourceKey: String? = null
    ): ParsedDrivePageItem? {
        val lowerHref = href.orEmpty().lowercase()
        val lowerIcon = iconHint.lowercase()
        val lowerTitle = title.lowercase()

        if (lowerHref.contains("/folders/") || lowerHref.contains("folderview")) {
            return ParsedDrivePageItem(
                id = id,
                name = title,
                kind = DriveParsedItemKind.FOLDER,
                mimeType = "application/vnd.google-apps.folder",
                resourceKey = resourceKey
            )
        }

        if (lowerHref.contains("docs.google.com/document/d/") || lowerIcon.contains("document_list") || lowerIcon.contains("icon_11_document")) {
            return ParsedDrivePageItem(
                id = id,
                name = title.ifBlank { "Documento de Links" },
                kind = DriveParsedItemKind.LINK_DOC,
                resourceKey = resourceKey
            )
        }

        if (lowerHref.contains("docs.google.com/spreadsheets/d/") || lowerIcon.contains("spreadsheet")) {
            return ParsedDrivePageItem(
                id = id,
                name = title.ifBlank { "Planilha de Links" },
                kind = DriveParsedItemKind.LINK_SHEET,
                resourceKey = resourceKey
            )
        }

        val ext = lowerTitle.substringAfterLast('.', "").takeIf { lowerTitle.contains('.') && it.length in 2..6 }
        if (ext != null && ext in linkTextExtensions) {
            return ParsedDrivePageItem(
                id = id,
                name = title,
                kind = DriveParsedItemKind.LINK_TEXT_FILE,
                resourceKey = resourceKey
            )
        }

        val explicitFormat = ComicMetadataParser.extractFormatFromNameOrMime(title)
        if (explicitFormat != null) {
            return ParsedDrivePageItem(
                id = id,
                name = title,
                kind = DriveParsedItemKind.FILE,
                format = explicitFormat,
                resourceKey = resourceKey
            )
        }

        if (lowerIcon.contains("folder") || lowerTitle.contains("pasta compartilhada")) {
            return ParsedDrivePageItem(
                id = id,
                name = title,
                kind = DriveParsedItemKind.FOLDER,
                mimeType = "application/vnd.google-apps.folder",
                resourceKey = resourceKey
            )
        }

        if (lowerIcon.contains("pdf")) {
            return ParsedDrivePageItem(
                id = id,
                name = title.ifBlank { "Quadrinho_$id.pdf" },
                kind = DriveParsedItemKind.FILE,
                mimeType = "application/pdf",
                format = "PDF",
                resourceKey = resourceKey
            )
        }

        // Skip obvious non-comic files (images, videos, audio, installers, office docs)
        if (ext != null && ext in nonComicExtensions) {
            return null
        }
        if (lowerIcon.contains("image_list") || lowerIcon.contains("video_list") || lowerIcon.contains("audio_list")) {
            return null
        }

        // `open?id=` links without a comic extension might be a folder shortcut OR a renamed comic file
        if (lowerHref.contains("/open?")) {
            return ParsedDrivePageItem(
                id = id,
                name = title,
                kind = DriveParsedItemKind.UNKNOWN_DRIVE_ID,
                resourceKey = resourceKey
            )
        }

        // `file/d/` entries whose title was renamed without extension (e.g. "01") or truncated ("...")
        if (lowerHref.contains("/file/d/") || lowerIcon.contains("archive") || lowerIcon.contains("generic")) {
            val inferredFormat = when {
                lowerIcon.contains("archive") || lowerIcon.contains("zip") -> "CBZ"
                else -> "CBZ"
            }
            return ParsedDrivePageItem(
                id = id,
                name = title.ifBlank { "Quadrinho_$id.$inferredFormat" },
                kind = DriveParsedItemKind.FILE,
                format = inferredFormat,
                resourceKey = resourceKey
            )
        }

        // Unknown DOM node with no href (e.g. mobile data-id)
        return ParsedDrivePageItem(
            id = id,
            name = title,
            kind = DriveParsedItemKind.UNKNOWN_DRIVE_ID,
            resourceKey = resourceKey
        )
    }

    private fun extractDriveItemsFromJsonTree(
        root: Any?,
        parentFolderId: String
    ): List<ParsedDrivePageItem> {
        val result = linkedMapOf<String, ParsedDrivePageItem>()

        fun visit(node: Any?, depth: Int) {
            if (node == null || depth > 16) return
            if (node !is List<*>) return

            // Check if this list represents a Drive file/folder tuple: [id, [parentId], name, mimeType, ...]
            val candidateId = node.getOrNull(0) as? String
            val candidateName = node.getOrNull(2) as? String
            val candidateMime = node.getOrNull(3) as? String

            if (
                candidateId != null &&
                candidateId != parentFolderId &&
                DRIVE_ID_REGEX.matches(candidateId) &&
                !candidateName.isNullOrBlank() &&
                !candidateMime.isNullOrBlank() &&
                candidateMime.contains('/')
            ) {
                val parsed = buildItemFromDriveJsonTuple(
                    id = candidateId,
                    name = candidateName.trim(),
                    mimeType = candidateMime.trim(),
                    tuple = node,
                    parentFolderId = parentFolderId
                )
                if (parsed != null) {
                    result.putIfAbsent(parsed.id, parsed)
                }
                return
            }

            for (child in node) {
                if (child is List<*>) {
                    visit(child, depth + 1)
                }
            }
        }

        visit(root, 0)
        return result.values.toList()
    }

    private fun buildItemFromDriveJsonTuple(
        id: String,
        name: String,
        mimeType: String,
        tuple: List<*>,
        parentFolderId: String
    ): ParsedDrivePageItem? {
        val lowerMime = mimeType.lowercase()
        val sizeBytes = extractSizeBytes(tuple)
        val resourceKey = extractResourceKeyFromTuple(tuple)

        // 1. Folder
        if (lowerMime == "application/vnd.google-apps.folder") {
            return ParsedDrivePageItem(
                id = id,
                name = name,
                kind = DriveParsedItemKind.FOLDER,
                mimeType = mimeType,
                resourceKey = resourceKey
            )
        }

        // 2. Shortcut (points to another Drive folder or file!)
        if (lowerMime == "application/vnd.google-apps.shortcut") {
            val (targetId, targetMime, targetRk) = extractShortcutTargetFromTuple(tuple, id, parentFolderId)
            val resolvedId = targetId ?: id
            val resolvedMime = targetMime?.lowercase().orEmpty()
            val resolvedRk = targetRk ?: resourceKey

            return when {
                resolvedMime == "application/vnd.google-apps.folder" -> ParsedDrivePageItem(
                    id = resolvedId,
                    name = name,
                    kind = DriveParsedItemKind.FOLDER,
                    mimeType = "application/vnd.google-apps.folder",
                    resourceKey = resolvedRk
                )
                resolvedMime == "application/vnd.google-apps.document" -> ParsedDrivePageItem(
                    id = resolvedId,
                    name = name,
                    kind = DriveParsedItemKind.LINK_DOC,
                    mimeType = resolvedMime,
                    resourceKey = resolvedRk
                )
                resolvedMime == "application/vnd.google-apps.spreadsheet" -> ParsedDrivePageItem(
                    id = resolvedId,
                    name = name,
                    kind = DriveParsedItemKind.LINK_SHEET,
                    mimeType = resolvedMime,
                    resourceKey = resolvedRk
                )
                else -> {
                    val fmt = ComicMetadataParser.extractFormatFromNameOrMime(name, resolvedMime)
                    if (fmt != null) {
                        ParsedDrivePageItem(
                            id = resolvedId,
                            name = name,
                            kind = DriveParsedItemKind.FILE,
                            mimeType = resolvedMime.ifBlank { mimeType },
                            format = fmt,
                            sizeBytes = sizeBytes,
                            resourceKey = resolvedRk
                        )
                    } else if (targetId != null) {
                        // Target MIME wasn't present in tuple; probe as folder first, then file
                        ParsedDrivePageItem(
                            id = resolvedId,
                            name = name,
                            kind = DriveParsedItemKind.UNKNOWN_DRIVE_ID,
                            mimeType = resolvedMime.ifBlank { null },
                            resourceKey = resolvedRk
                        )
                    } else {
                        null
                    }
                }
            }
        }

        // 3. Google Docs / Sheets (often contain curated lists of Drive folder & HQ links!)
        if (lowerMime == "application/vnd.google-apps.document") {
            return ParsedDrivePageItem(
                id = id,
                name = name,
                kind = DriveParsedItemKind.LINK_DOC,
                mimeType = mimeType,
                resourceKey = resourceKey
            )
        }
        if (lowerMime == "application/vnd.google-apps.spreadsheet") {
            return ParsedDrivePageItem(
                id = id,
                name = name,
                kind = DriveParsedItemKind.LINK_SHEET,
                mimeType = mimeType,
                resourceKey = resourceKey
            )
        }

        // 4. Plain text / .url / .html link files (capped at 512 KB when fetched)
        val ext = name.lowercase().substringAfterLast('.', "").takeIf { name.contains('.') && it.length in 2..6 }
        if ((ext != null && ext in linkTextExtensions) || lowerMime == "text/plain" || lowerMime == "text/html") {
            if (sizeBytes <= 512L * 1024L) {
                return ParsedDrivePageItem(
                    id = id,
                    name = name,
                    kind = DriveParsedItemKind.LINK_TEXT_FILE,
                    mimeType = mimeType,
                    sizeBytes = sizeBytes,
                    resourceKey = resourceKey
                )
            }
            return null
        }

        // 5. Direct supported comic/ebook/archive format (by filename OR MIME type)
        val detectedFmt = ComicMetadataParser.extractFormatFromNameOrMime(name, mimeType)
            ?: if (lowerMime == "application/x-zip") "ZIP" else null
        if (detectedFmt != null) {
            return ParsedDrivePageItem(
                id = id,
                name = name,
                kind = DriveParsedItemKind.FILE,
                mimeType = mimeType,
                format = detectedFmt,
                sizeBytes = sizeBytes,
                resourceKey = resourceKey
            )
        }

        // 6. Generic binary (`application/octet-stream`) files renamed without extension (e.g. "01", "Vol 02")
        if (lowerMime == "application/octet-stream" || lowerMime == "binary/octet-stream") {
            if (ext == null || ext !in nonComicExtensions) {
                return ParsedDrivePageItem(
                    id = id,
                    name = name,
                    kind = DriveParsedItemKind.FILE,
                    mimeType = mimeType,
                    format = "CBZ",
                    sizeBytes = sizeBytes,
                    resourceKey = resourceKey
                )
            }
        }

        return null
    }

    private fun extractShortcutTargetFromTuple(
        tuple: List<*>,
        ownId: String,
        parentFolderId: String
    ): Triple<String?, String?, String?> {
        var targetId: String? = null
        var targetMime: String? = null
        var targetRk: String? = null

        fun inspectSubList(list: List<*>, depth: Int) {
            if (depth > 4) return
            var localId: String? = null
            var localMime: String? = null
            var localRk: String? = null
            for (el in list) {
                when (el) {
                    is String -> {
                        val s = el.trim()
                        if (localId == null && s != ownId && s != parentFolderId && DRIVE_ID_REGEX.matches(s) && !s.startsWith("0-")) {
                            localId = s
                        } else if (localMime == null && s.contains('/') && !s.startsWith("http") && s != "application/vnd.google-apps.shortcut") {
                            localMime = s
                        } else if (localRk == null && s.startsWith("0-") && s.length in 6..40) {
                            localRk = s
                        }
                    }
                    is List<*> -> inspectSubList(el, depth + 1)
                }
            }
            if (localId != null && (targetId == null || (localMime != null && targetMime == null))) {
                targetId = localId
                if (localMime != null) targetMime = localMime
                if (localRk != null) targetRk = localRk
            }
        }

        // Skip index 0 (own id), 1 (parents), 2 (name), 3 (mimeType)
        for (i in 4 until tuple.size) {
            val el = tuple[i]
            if (el is List<*>) {
                inspectSubList(el, 0)
            }
        }
        return Triple(targetId, targetMime, targetRk)
    }

    private fun extractSizeBytes(tuple: List<*>): Long {
        val candidate = tuple.getOrNull(13) ?: return 0L
        return when (candidate) {
            is Number -> candidate.toLong().coerceAtLeast(0L)
            is String -> candidate.toLongOrNull()?.coerceAtLeast(0L) ?: 0L
            else -> 0L
        }
    }

    private fun extractResourceKeyFromTuple(tuple: List<*>): String? {
        for (i in 4 until tuple.size) {
            val s = tuple[i] as? String ?: continue
            if (s.startsWith("0-") && s.length in 6..40 && s.all { it.isLetterOrDigit() || it == '-' || it == '_' }) {
                return s
            }
        }
        return null
    }

    fun extractJsAssignedStringLiteral(html: String, windowKey: String): String? {
        val markers = listOf("window['$windowKey']", "window[\"$windowKey\"]")
        for (marker in markers) {
            val idx = html.indexOf(marker)
            if (idx < 0) continue
            var pos = idx + marker.length
            while (pos < html.length && html[pos].isWhitespace()) pos++
            if (pos >= html.length || html[pos] != '=') continue
            pos++
            while (pos < html.length && html[pos].isWhitespace()) pos++
            if (pos >= html.length) continue
            val quote = html[pos]
            if (quote != '\'' && quote != '"') continue
            pos++
            val start = pos
            while (pos < html.length) {
                val c = html[pos]
                if (c == '\\') {
                    pos += 2
                    continue
                }
                if (c == quote) {
                    return html.substring(start, pos)
                }
                pos++
            }
        }
        return null
    }

    private fun extractAfInitDataArrays(html: String): List<String> {
        val results = mutableListOf<String>()
        var searchFrom = 0
        while (searchFrom < html.length && results.size < 12) {
            val afIdx = html.indexOf("AF_initDataCallback", searchFrom)
            if (afIdx < 0) break
            val dataIdx = html.indexOf("data:", afIdx)
            if (dataIdx < 0 || dataIdx - afIdx > 400) {
                searchFrom = afIdx + 19
                continue
            }
            var pos = dataIdx + 5
            while (pos < html.length && html[pos].isWhitespace()) pos++
            if (html.startsWith("function()", pos)) {
                val retIdx = html.indexOf("return", pos)
                if (retIdx in pos..(pos + 40)) {
                    pos = retIdx + 6
                    while (pos < html.length && html[pos].isWhitespace()) pos++
                }
            }
            if (pos >= html.length || html[pos] != '[') {
                searchFrom = dataIdx + 5
                continue
            }
            val arrStart = pos
            var depth = 0
            var inString = false
            var quoteChar = '"'
            while (pos < html.length && pos - arrStart < 2_500_000) {
                val c = html[pos]
                if (inString) {
                    if (c == '\\') {
                        pos += 2
                        continue
                    }
                    if (c == quoteChar) inString = false
                } else {
                    when (c) {
                        '"', '\'' -> { inString = true; quoteChar = c }
                        '[' -> depth++
                        ']' -> {
                            depth--
                            if (depth == 0) {
                                results.add(html.substring(arrStart, pos + 1))
                                pos++
                                break
                            }
                        }
                    }
                }
                pos++
            }
            searchFrom = pos.coerceAtLeast(arrStart + 1)
        }
        return results
    }

    fun extractFolderTitleFromHtml(html: String): String? {
        val raw = ogTitleRegex.find(html)?.groupValues?.get(1)
            ?: ogTitleReversedRegex.find(html)?.groupValues?.get(1)
            ?: titleTagRegex.find(html)?.groupValues?.get(1)
            ?: return null
        return cleanHtmlText(htmlTagRegex.replace(raw, " "))
            .removeSuffix(" - Google Drive")
            .removeSuffix(" - Google Docs")
            .trim()
            .takeIf { it.isNotBlank() && !it.equals("Google Drive", ignoreCase = true) }
    }

    fun unescapeJsStringLiteral(input: String): String {
        val sb = StringBuilder(input.length)
        var i = 0
        while (i < input.length) {
            val ch = input[i]
            if (ch == '\\' && i + 1 < input.length) {
                when (val next = input[i + 1]) {
                    'x' -> {
                        if (i + 3 < input.length) {
                            val code = input.substring(i + 2, i + 4).toIntOrNull(16)
                            if (code != null) {
                                sb.append(code.toChar())
                                i += 4
                                continue
                            }
                        }
                        sb.append(ch)
                        i++
                    }
                    'u' -> {
                        if (i + 5 < input.length) {
                            val code = input.substring(i + 2, i + 6).toIntOrNull(16)
                            if (code != null) {
                                sb.append(code.toChar())
                                i += 6
                                continue
                            }
                        }
                        sb.append(ch)
                        i++
                    }
                    'n' -> { sb.append('\n'); i += 2 }
                    'r' -> { sb.append('\r'); i += 2 }
                    't' -> { sb.append('\t'); i += 2 }
                    '\\' -> { sb.append('\\'); i += 2 }
                    '\'' -> { sb.append('\''); i += 2 }
                    '"' -> { sb.append('"'); i += 2 }
                    '/' -> { sb.append('/'); i += 2 }
                    else -> { sb.append(next); i += 2 }
                }
            } else {
                sb.append(ch)
                i++
            }
        }
        return sb.toString()
    }

    /**
     * Pure-Kotlin lenient JSON parser that safely handles Google Drive's `_DRIVE_ivd` arrays
     * (including sparse/empty array holes like `[, , "foo"]`) without Android `org.json` dependencies.
     */
    fun parseLenientJson(raw: String): Any? {
        val len = raw.length
        var pos = 0

        fun skipWs() {
            while (pos < len && raw[pos].isWhitespace()) pos++
        }

        fun parseString(): String {
            val quote = raw[pos++]
            val sb = StringBuilder()
            while (pos < len) {
                val c = raw[pos++]
                if (c == quote) return sb.toString()
                if (c == '\\' && pos < len) {
                    when (val esc = raw[pos++]) {
                        '"', '\'', '\\', '/' -> sb.append(esc)
                        'b' -> sb.append('\b')
                        'f' -> sb.append('\u000C')
                        'n' -> sb.append('\n')
                        'r' -> sb.append('\r')
                        't' -> sb.append('\t')
                        'u' -> {
                            if (pos + 4 <= len) {
                                val code = raw.substring(pos, pos + 4).toIntOrNull(16)
                                if (code != null) {
                                    sb.append(code.toChar())
                                    pos += 4
                                }
                            }
                        }
                        'x' -> {
                            if (pos + 2 <= len) {
                                val code = raw.substring(pos, pos + 2).toIntOrNull(16)
                                if (code != null) {
                                    sb.append(code.toChar())
                                    pos += 2
                                }
                            }
                        }
                        else -> sb.append(esc)
                    }
                } else {
                    sb.append(c)
                }
            }
            return sb.toString()
        }

        fun parseValue(depth: Int): Any? {
            if (depth > 32) return null
            skipWs()
            if (pos >= len) return null
            return when (raw[pos]) {
                '[' -> {
                    pos++
                    val list = mutableListOf<Any?>()
                    skipWs()
                    if (pos < len && raw[pos] == ']') {
                        pos++
                        return list
                    }
                    while (pos < len) {
                        skipWs()
                        if (pos < len && raw[pos] == ',') {
                            list.add(null)
                            pos++
                            continue
                        }
                        if (pos < len && raw[pos] == ']') {
                            pos++
                            break
                        }
                        list.add(parseValue(depth + 1))
                        skipWs()
                        if (pos < len && raw[pos] == ',') {
                            pos++
                        } else if (pos < len && raw[pos] == ']') {
                            pos++
                            break
                        } else {
                            break
                        }
                    }
                    list
                }
                '{' -> {
                    pos++
                    val map = linkedMapOf<String, Any?>()
                    skipWs()
                    if (pos < len && raw[pos] == '}') {
                        pos++
                        return map
                    }
                    while (pos < len) {
                        skipWs()
                        if (pos >= len || raw[pos] == '}') {
                            if (pos < len) pos++
                            break
                        }
                        val key = if (raw[pos] == '"' || raw[pos] == '\'') {
                            parseString()
                        } else {
                            val start = pos
                            while (pos < len && raw[pos] != ':' && !raw[pos].isWhitespace()) pos++
                            raw.substring(start, pos)
                        }
                        skipWs()
                        if (pos < len && raw[pos] == ':') pos++
                        map[key] = parseValue(depth + 1)
                        skipWs()
                        if (pos < len && raw[pos] == ',') {
                            pos++
                        } else if (pos < len && raw[pos] == '}') {
                            pos++
                            break
                        } else {
                            break
                        }
                    }
                    map
                }
                '"', '\'' -> parseString()
                't' -> if (raw.startsWith("true", pos)) { pos += 4; true } else null
                'f' -> if (raw.startsWith("false", pos)) { pos += 5; false } else null
                'n' -> if (raw.startsWith("null", pos)) { pos += 4; null } else null
                else -> {
                    val start = pos
                    while (pos < len && raw[pos] !in ",]} \t\r\n") pos++
                    val token = raw.substring(start, pos)
                    token.toLongOrNull() ?: token.toDoubleOrNull() ?: token
                }
            }
        }

        return runCatching { parseValue(0) }.getOrNull()
    }

    private fun extractResourceKeyNear(text: String, matchStart: Int): String? {
        val windowEnd = minOf(text.length, matchStart + 260)
        val slice = text.substring(matchStart, windowEnd).substringBefore(' ').substringBefore('"').substringBefore('\'')
        return resourceKeyParamRegex.find(slice)?.groupValues?.get(1)
    }

    fun normalizeEscapedUrlText(raw: String): String {
        return raw
            .replace("&amp;", "&")
            .replace("\\u0026", "&")
            .replace("\\x26", "&")
            .replace("\\u003d", "=")
            .replace("\\x3d", "=")
            .replace("\\/", "/")
    }

    fun cleanHtmlText(raw: String): String {
        return raw
            .replace("&amp;", "&")
            .replace("&quot;", "\"")
            .replace("&#39;", "'")
            .replace("&apos;", "'")
            .replace("&lt;", "<")
            .replace("&gt;", ">")
            .replace("&nbsp;", " ")
            .replace(Regex("""\s+"""), " ")
            .trim()
    }
}
