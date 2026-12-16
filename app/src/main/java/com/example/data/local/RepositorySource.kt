package com.example.data.local

import android.net.Uri

enum class SaveDestination(val labelPt: String, val shortLabel: String) {
    ANDROID_LOCAL("Pasta Automática no Android", "Android"),
    ANDROID_SAF_FOLDER("Pasta Escolhida (Meus Arquivos)", "Pasta Android"),
    GOOGLE_DRIVE("Google Drive (Pasta Inteligente)", "Drive"),
    BOTH_ANDROID_AND_DRIVE("Android + Google Drive", "Ambos");

    companion object {
        fun fromString(value: String?): SaveDestination =
            entries.firstOrNull { it.name == value } ?: ANDROID_LOCAL
    }
}

data class ComicRepositorySource(
    val id: String,
    val name: String,
    val domain: String,
    val baseUrl: String,
    val category: String,
    val description: String,
    val searchUrlTemplate: String? = null,
    val supportsDirectArchive: Boolean = false,
    val isCustom: Boolean = false
) {
    /**
     * Builds a direct in-app HTTPS search URL inside this repository (never bouncing to Google).
     */
    fun buildDirectSearchUrl(query: String): String {
        val clean = query.trim()
        if (clean.isBlank()) return baseUrl
        val encoded = Uri.encode(clean)
        return searchUrlTemplate?.replace("{query}", encoded) ?: baseUrl
    }

    /**
     * Kept for legacy callers; delegates directly to the repository's own search page.
     */
    fun buildGoogleSiteSearchUrl(query: String): String = buildDirectSearchUrl(query)
}

object BuiltInRepositories {
    val officialAndOpenSources: List<ComicRepositorySource> = listOf(
        ComicRepositorySource(
            id = "mangadex",
            name = "MangaDex PT-BR",
            domain = "mangadex.org",
            baseUrl = "https://mangadex.org/",
            searchUrlTemplate = "https://mangadex.org/search?q={query}",
            category = "Leitor Direto (PT-BR)",
            description = "Catálogo aberto com pré-visualização, leitura direta no app e download em CBZ (PT-BR e EN).",
            supportsDirectArchive = true
        ),
        ComicRepositorySource(
            id = "internet_archive",
            name = "Internet Archive Comics",
            domain = "archive.org",
            baseUrl = "https://archive.org/details/comics",
            searchUrlTemplate = "https://archive.org/search?query={query}+comics",
            category = "Acervo Aberto (.CBZ/.CBR)",
            description = "Milhares de HQs abertas com leitura instantânea e download direto em CBR e CBZ.",
            supportsDirectArchive = true
        ),
        ComicRepositorySource(
            id = "digital_comic_museum",
            name = "Digital Comic Museum",
            domain = "digitalcomicmuseum.com",
            baseUrl = "https://digitalcomicmuseum.com/",
            searchUrlTemplate = "https://digitalcomicmuseum.com/index.php?dlid=0&search={query}",
            category = "Era de Ouro (.CBR/.CBZ)",
            description = "Acervo gratuito e legal de quadrinhos clássicos da Era de Ouro em alta resolução.",
            supportsDirectArchive = true
        ),
        ComicRepositorySource(
            id = "comic_book_plus",
            name = "Comic Book Plus",
            domain = "comicbookplus.com",
            baseUrl = "https://comicbookplus.com/",
            searchUrlTemplate = "https://comicbookplus.com/?q={query}",
            category = "Domínio Público",
            description = "Mais de 40 mil quadrinhos, tiras e revistas em domínio público para ler e baixar.",
            supportsDirectArchive = true
        ),
        ComicRepositorySource(
            id = "digital_comics",
            name = "Digital Comics",
            domain = "digitalcomics.com.br",
            baseUrl = "https://digitalcomics.com.br/",
            searchUrlTemplate = "https://digitalcomics.com.br/?s={query}",
            category = "Oficial PT-BR",
            description = "Plataforma brasileira com plano gratuito de HQs, mangás e quadrinhos digitais."
        ),
        ComicRepositorySource(
            id = "zinnes",
            name = "Zinnes",
            domain = "zinnes.com.br",
            baseUrl = "https://www.zinnes.com.br/",
            searchUrlTemplate = "https://www.zinnes.com.br/?s={query}",
            category = "Nacional & Indie",
            description = "Plataforma brasileira focada em obras autorais, revistas e quadrinhos independentes."
        ),
        ComicRepositorySource(
            id = "webtoon",
            name = "WEBTOON",
            domain = "webtoons.com",
            baseUrl = "https://www.webtoons.com/en/",
            searchUrlTemplate = "https://www.webtoons.com/en/search?keyword={query}",
            category = "Webcomics",
            description = "Quadrinhos verticais gratuitos otimizados para celular com títulos em português."
        ),
        ComicRepositorySource(
            id = "tapas",
            name = "Tapas",
            domain = "tapas.io",
            baseUrl = "https://tapas.io/comics",
            searchUrlTemplate = "https://tapas.io/search?q={query}",
            category = "Webcomics & Indie",
            description = "Histórias independentes e séries em quadrinhos com opções gratuitas."
        ),
        ComicRepositorySource(
            id = "globalcomix",
            name = "GlobalComix",
            domain = "globalcomix.com",
            baseUrl = "https://globalcomix.com/comics",
            searchUrlTemplate = "https://globalcomix.com/search?q={query}",
            category = "HQs & Editoras Indie",
            description = "Catálogo internacional com edições gratuitas de editoras e autores independentes."
        ),
        ComicRepositorySource(
            id = "mangaplus",
            name = "MANGA Plus",
            domain = "mangaplus.shueisha.co.jp",
            baseUrl = "https://mangaplus.shueisha.co.jp/updates",
            searchUrlTemplate = "https://mangaplus.shueisha.co.jp/search_result?keyword={query}",
            category = "Oficial PT-BR / EN",
            description = "Plataforma oficial da Shueisha com capítulos gratuitos em português e inglês."
        )
    )

    fun buildCombinedGoogleSearchUrl(query: String, sources: List<ComicRepositorySource>): String {
        return sources.firstOrNull()?.buildDirectSearchUrl(query)
            ?: "https://archive.org/search?query=${Uri.encode(query.trim())}"
    }
}
