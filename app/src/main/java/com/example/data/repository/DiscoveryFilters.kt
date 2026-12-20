package com.example.data.repository

/**
 * Structured categories and sub-filters for Discover searches (general and +18)
 * with language, theme/genre, and completed-stories-only filtering.
 */
enum class DiscoverGeneralCategory(
    val labelPt: String,
    val defaultQuery: String,
    val originalLanguages: List<String> = emptyList(),
    val archiveClause: String? = null,
    val includedTagNames: List<String> = emptyList()
) {
    ALL(
        labelPt = "Todos",
        defaultQuery = "superhero adventure"
    ),
    SUPERHERO(
        labelPt = "Super-Heróis",
        defaultQuery = "superhero comic",
        archiveClause = "(subject:superhero OR subject:comics OR collection:digitalcomicmuseum OR collection:goldenagecomics)"
    ),
    MANGA(
        labelPt = "Mangás",
        defaultQuery = "",
        originalLanguages = listOf("ja")
    ),
    MANHWA_WEBTOON(
        labelPt = "Manhwas / Webtoons",
        defaultQuery = "",
        originalLanguages = listOf("ko", "zh", "zh-hk"),
        includedTagNames = listOf("Long Strip")
    ),
    ANIMATED_HUMOR(
        labelPt = "Animações / Humor",
        defaultQuery = "cartoon comedy comic",
        includedTagNames = listOf("Comedy")
    ),
    BRAZILIAN(
        labelPt = "HQs Nacionais",
        defaultQuery = "quadrinhos brasil",
        originalLanguages = listOf("pt-br")
    ),
    SCIFI_FANTASY(
        labelPt = "Ficção / Fantasia",
        defaultQuery = "science fiction fantasy comic",
        includedTagNames = listOf("Sci-Fi")
    ),
    HORROR_ACTION(
        labelPt = "Terror / Ação",
        defaultQuery = "horror action comic",
        includedTagNames = listOf("Action")
    )
}

enum class AdultCategory(
    val labelPt: String,
    val subtitlePt: String,
    val archiveKeywords: String,
    val archiveClause: String,
    val webSearchKeywords: String,
    val originalLanguages: List<String> = emptyList(),
    val includedTagNames: List<String> = emptyList()
) {
    ALL(
        labelPt = "Todos +18",
        subtitlePt = "Todos os formatos adultos completos",
        archiveKeywords = "",
        archiveClause = "(subject:erotica OR subject:hentai OR subject:\"adult comics\" OR collection:undergroundcomix OR collection:erotica)",
        webSearchKeywords = ""
    ),
    COMICS_HQ(
        labelPt = "HQs / Quadrinhos +18",
        subtitlePt = "Histórias em quadrinhos ocidentais e coloridas +18",
        archiveKeywords = "adult comic erotica",
        archiveClause = "(subject:\"adult comics\" OR collection:undergroundcomix OR subject:comics AND subject:erotica)",
        webSearchKeywords = "adult comic complete",
        originalLanguages = listOf("en", "pt-br", "fr", "es"),
        includedTagNames = listOf("Full Color")
    ),
    ANIMATED_PARODY(
        labelPt = "Animadas / Paródias",
        subtitlePt = "Estilo Simpsons, Futurama, desenhos e paródias",
        archiveKeywords = "cartoon parody animation comic",
        archiveClause = "(subject:cartoon OR subject:parody OR subject:satire OR collection:undergroundcomix)",
        webSearchKeywords = "cartoon parody simpsons futurama",
        includedTagNames = listOf("Comedy")
    ),
    MANGA_DOUJIN(
        labelPt = "Mangás / Doujinshi",
        subtitlePt = "Mangás adultos japoneses e doujinshis",
        archiveKeywords = "hentai doujinshi manga",
        archiveClause = "(subject:hentai OR subject:doujinshi OR subject:manga)",
        webSearchKeywords = "doujinshi manga",
        originalLanguages = listOf("ja"),
        includedTagNames = listOf("Doujinshi")
    ),
    MANHWA_WEBTOON(
        labelPt = "Manhwas / Webtoons",
        subtitlePt = "Manhwas coreanos coloridos verticais +18",
        archiveKeywords = "manhwa webtoon adult",
        archiveClause = "(subject:manhwa OR subject:webtoon OR subject:erotica)",
        webSearchKeywords = "manhwa webtoon",
        originalLanguages = listOf("ko", "zh", "zh-hk"),
        includedTagNames = listOf("Long Strip", "Full Color")
    ),
    BRAZILIAN_HUMOR(
        labelPt = "Nacionais / Humor +18",
        subtitlePt = "Estilo Tufos, Família Sacana e HQs em PT-BR",
        archiveKeywords = "quadrinhos humor erotico portugues",
        archiveClause = "(language:por OR language:Portuguese OR subject:humor OR collection:undergroundcomix)",
        webSearchKeywords = "quadrinhos eroticos portugues familia sacana tufos"
    ),
    MAGAZINES_ILLUSTRATED(
        labelPt = "Revistas / Ilustradas",
        subtitlePt = "Revistas adultas, glamour e edições ilustradas",
        archiveKeywords = "adult magazine glamour pinup",
        archiveClause = "(subject:\"men's magazines\" OR subject:glamour OR subject:pinup OR subject:erotica OR collection:magazines)",
        webSearchKeywords = "adult magazine pinup"
    )
}

enum class DiscoverLanguageFilter(
    val labelPt: String,
    val mangaDexTranslatedLanguages: List<String>,
    val archiveLanguageClause: String?,
    val webKeyword: String
) {
    ALL(
        labelPt = "Todos Idiomas",
        mangaDexTranslatedLanguages = emptyList(),
        archiveLanguageClause = null,
        webKeyword = ""
    ),
    PT_BR(
        labelPt = "Português (PT-BR)",
        mangaDexTranslatedLanguages = listOf("pt-br", "pt"),
        archiveLanguageClause = "(language:por OR language:Portuguese OR title:portugues OR title:brasil)",
        webKeyword = "portuguese"
    ),
    EN(
        labelPt = "Inglês (EN)",
        mangaDexTranslatedLanguages = listOf("en"),
        archiveLanguageClause = "(language:eng OR language:English)",
        webKeyword = "english"
    ),
    OTHER(
        labelPt = "Outros Idiomas",
        mangaDexTranslatedLanguages = listOf("es", "es-la", "fr", "it", "ja", "ko"),
        archiveLanguageClause = "(language:spa OR language:fre OR language:jpn OR language:ita)",
        webKeyword = ""
    )
}

enum class DiscoverThemeFilter(
    val labelPt: String,
    val includedTagNames: List<String> = emptyList(),
    val excludedTagNames: List<String> = emptyList(),
    val keywordHint: String = ""
) {
    ALL(labelPt = "Todos Temas"),
    HETERO(
        labelPt = "Hétero",
        excludedTagNames = listOf("Boys' Love", "Girls' Love"),
        keywordHint = "romance"
    ),
    GAY_YAOI(
        labelPt = "Gay / Yaoi",
        includedTagNames = listOf("Boys' Love"),
        keywordHint = "gay yaoi"
    ),
    LESBIAN_YURI(
        labelPt = "Lésbico / Yuri",
        includedTagNames = listOf("Girls' Love"),
        keywordHint = "lesbian yuri"
    ),
    INTERRACIAL(
        labelPt = "Interracial",
        keywordHint = "interracial"
    ),
    COMEDY_PARODY(
        labelPt = "Comédia / Paródia",
        includedTagNames = listOf("Comedy"),
        keywordHint = "parody comedy"
    ),
    ROMANCE(
        labelPt = "Romance",
        includedTagNames = listOf("Romance"),
        keywordHint = "romance"
    ),
    HAREM(
        labelPt = "Harém",
        includedTagNames = listOf("Harem"),
        keywordHint = "harem"
    ),
    FANTASY_ACTION(
        labelPt = "Fantasia / Ação",
        includedTagNames = listOf("Fantasy"),
        keywordHint = "fantasy"
    )
}

data class DiscoverSearchFilters(
    val generalCategory: DiscoverGeneralCategory = DiscoverGeneralCategory.ALL,
    val adultCategory: AdultCategory = AdultCategory.ALL,
    val language: DiscoverLanguageFilter = DiscoverLanguageFilter.ALL,
    val theme: DiscoverThemeFilter = DiscoverThemeFilter.ALL,
    val onlyCompletedStories: Boolean = true,
    val lowBandwidthMode: Boolean = false
) {
    /**
     * Composes a rich keyword query for in-app website searches combining the user's text
     * with the active category, language, theme, and completed-story preference.
     */
    fun buildWebSearchQuery(rawQuery: String, isAdultMode: Boolean): String {
        val parts = mutableListOf<String>()
        val clean = rawQuery.trim()
        if (clean.isNotBlank()) parts.add(clean)
        if (isAdultMode) {
            if (clean.isBlank() && adultCategory.webSearchKeywords.isNotBlank()) {
                parts.add(adultCategory.webSearchKeywords)
            }
            if (theme.keywordHint.isNotBlank() && !clean.contains(theme.keywordHint, ignoreCase = true)) {
                parts.add(theme.keywordHint)
            }
            if (language.webKeyword.isNotBlank() && !clean.contains(language.webKeyword, ignoreCase = true)) {
                parts.add(language.webKeyword)
            }
            if (onlyCompletedStories && !clean.contains("complete", ignoreCase = true)) {
                parts.add("complete")
            }
        } else {
            if (clean.isBlank() && generalCategory.defaultQuery.isNotBlank()) {
                parts.add(generalCategory.defaultQuery)
            }
            if (theme.keywordHint.isNotBlank() && !clean.contains(theme.keywordHint, ignoreCase = true)) {
                parts.add(theme.keywordHint)
            }
            if (language == DiscoverLanguageFilter.PT_BR && !clean.contains("pt", ignoreCase = true)) {
                parts.add("portugues")
            }
        }
        return parts.joinToString(" ").trim()
    }
}
