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

    /**
     * Sites verified to provide real downloadable comic/manga archive files (.CBZ, .CBR, .PDF, .EPUB, .ZIP).
     * Downloads intercepted while browsing these sites are saved automatically inside `Downloads dos Sites / <Site>`.
     */
    val downloadableSites: List<ComicRepositorySource> = listOf(
        ComicRepositorySource(
            id = "internet_archive",
            name = "Internet Archive Comics",
            domain = "archive.org",
            baseUrl = "https://archive.org/details/comics",
            searchUrlTemplate = "https://archive.org/search?query={query}+comics",
            category = "Download .CBZ/.CBR/.PDF",
            description = "Milhares de HQs em domínio público e acervos abertos com download direto em CBZ, CBR e PDF.",
            supportsDirectArchive = true
        ),
        ComicRepositorySource(
            id = "digital_comic_museum",
            name = "Digital Comic Museum",
            domain = "digitalcomicmuseum.com",
            baseUrl = "https://digitalcomicmuseum.com/",
            searchUrlTemplate = "https://digitalcomicmuseum.com/index.php?dlid=0&search={query}",
            category = "Download .CBR/.CBZ",
            description = "Acervo gratuito de quadrinhos clássicos da Era de Ouro para baixar direto em alta resolução.",
            supportsDirectArchive = true
        ),
        ComicRepositorySource(
            id = "comic_book_plus",
            name = "Comic Book Plus",
            domain = "comicbookplus.com",
            baseUrl = "https://comicbookplus.com/",
            searchUrlTemplate = "https://comicbookplus.com/?q={query}",
            category = "Download .CBZ/.CBR",
            description = "Mais de 40 mil revistas e tiras em domínio público com download direto de arquivos.",
            supportsDirectArchive = true
        ),
        ComicRepositorySource(
            id = "getcomics",
            name = "GetComics",
            domain = "getcomics.org",
            baseUrl = "https://getcomics.org/",
            searchUrlTemplate = "https://getcomics.org/?s={query}",
            category = "Download .CBR/.CBZ",
            description = "Catálogo de HQs com links diretos para baixar arquivos .CBR, .CBZ e pacotes completos.",
            supportsDirectArchive = true
        ),
        ComicRepositorySource(
            id = "mangadex_dl",
            name = "MangaDex PT-BR (.CBZ)",
            domain = "mangadex.org",
            baseUrl = "https://mangadex.org/",
            searchUrlTemplate = "https://mangadex.org/search?q={query}",
            category = "Capítulos & .CBZ",
            description = "Mangás em PT-BR e EN com montagem automática e salvamento direto em arquivo .CBZ.",
            supportsDirectArchive = true
        ),
        ComicRepositorySource(
            id = "gutenberg_comics",
            name = "Project Gutenberg HQs",
            domain = "gutenberg.org",
            baseUrl = "https://www.gutenberg.org/ebooks/subject/11339",
            searchUrlTemplate = "https://www.gutenberg.org/ebooks/search/?query={query}",
            category = "Download .EPUB/.PDF",
            description = "Livros ilustrados, tiras e quadrinhos históricos gratuitos com download direto em EPUB e PDF.",
            supportsDirectArchive = true
        ),
        ComicRepositorySource(
            id = "wikimedia_comics",
            name = "Wikimedia Commons HQs",
            domain = "commons.wikimedia.org",
            baseUrl = "https://commons.wikimedia.org/wiki/Category:Comics",
            searchUrlTemplate = "https://commons.wikimedia.org/w/index.php?search={query}+comics",
            category = "Download .PDF/.DJVU",
            description = "Acervo livre internacional de quadrinhos e scans históricos para baixar em PDF.",
            supportsDirectArchive = true
        )
    )

    /**
     * Curated online platforms designed to read comics, manga, and webtoons smoothly inside QuadriBox.
     */
    val onlineReadingSources: List<ComicRepositorySource> = listOf(
        ComicRepositorySource(
            id = "mangadex",
            name = "MangaDex Leitor PT-BR",
            domain = "mangadex.org",
            baseUrl = "https://mangadex.org/titles",
            searchUrlTemplate = "https://mangadex.org/search?q={query}",
            category = "Leitura Online PT-BR",
            description = "Leia milhares de mangás e manhwas em português e inglês direto no leitor do app.",
            supportsDirectArchive = true
        ),
        ComicRepositorySource(
            id = "mangaplus",
            name = "MANGA Plus (Shueisha)",
            domain = "mangaplus.shueisha.co.jp",
            baseUrl = "https://mangaplus.shueisha.co.jp/updates",
            searchUrlTemplate = "https://mangaplus.shueisha.co.jp/search_result?keyword={query}",
            category = "Oficial PT-BR / EN",
            description = "Plataforma oficial da Shueisha com capítulos gratuitos em português e inglês."
        ),
        ComicRepositorySource(
            id = "webtoon",
            name = "WEBTOON",
            domain = "webtoons.com",
            baseUrl = "https://www.webtoons.com/en/",
            searchUrlTemplate = "https://www.webtoons.com/en/search?keyword={query}",
            category = "Webcomics Verticais",
            description = "Quadrinhos verticais gratuitos otimizados para leitura contínua no celular."
        ),
        ComicRepositorySource(
            id = "tapas",
            name = "Tapas",
            domain = "tapas.io",
            baseUrl = "https://tapas.io/comics",
            searchUrlTemplate = "https://tapas.io/search?q={query}",
            category = "Webcomics & Indie",
            description = "Séries em quadrinhos e novels independentes com capítulos gratuitos."
        ),
        ComicRepositorySource(
            id = "globalcomix",
            name = "GlobalComix",
            domain = "globalcomix.com",
            baseUrl = "https://globalcomix.com/comics",
            searchUrlTemplate = "https://globalcomix.com/search?q={query}",
            category = "Editoras & Indie",
            description = "Catálogo internacional com leitura gratuita de edições de editoras e autores independentes."
        ),
        ComicRepositorySource(
            id = "digital_comics",
            name = "Digital Comics BR",
            domain = "digitalcomics.com.br",
            baseUrl = "https://digitalcomics.com.br/",
            searchUrlTemplate = "https://digitalcomics.com.br/?s={query}",
            category = "Oficial PT-BR",
            description = "Plataforma brasileira com acervo gratuito de HQs, mangás e quadrinhos digitais."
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
            id = "comicfury",
            name = "ComicFury",
            domain = "comicfury.com",
            baseUrl = "https://comicfury.com/",
            searchUrlTemplate = "https://comicfury.com/search.php?q={query}",
            category = "Webcomics Gratuitas",
            description = "Milhares de webcomics completas para ler capítulo por capítulo direto no aplicativo."
        ),
        ComicRepositorySource(
            id = "hiveworks",
            name = "Hiveworks Comics",
            domain = "hiveworkscomics.com",
            baseUrl = "https://hiveworkscomics.com/",
            searchUrlTemplate = "https://hiveworkscomics.com/",
            category = "Webcomics Selecionadas",
            description = "Coletivo editorial de webcomics ilustradas de alta qualidade totalmente gratuitas."
        ),
        ComicRepositorySource(
            id = "spiderforest",
            name = "SpiderForest",
            domain = "spiderforest.com",
            baseUrl = "https://www.spiderforest.com/",
            searchUrlTemplate = "https://www.spiderforest.com/",
            category = "Coletivo Indie",
            description = "Coletivo de quadrinhos digitais independentes com leitura livre online."
        ),
        ComicRepositorySource(
            id = "internet_archive_reader",
            name = "Internet Archive Reader",
            domain = "archive.org",
            baseUrl = "https://archive.org/details/comics",
            searchUrlTemplate = "https://archive.org/search?query={query}+comics",
            category = "Leitor Aberto",
            description = "Abra e folheie quadrinhos históricos diretamente no leitor online do aplicativo.",
            supportsDirectArchive = true
        )
    )

    /**
     * Dedicated repositories for adult (+18) comics, doujinshi, and hentai manga.
     * Shown inside Explore only when the user unlocks the +18 section.
     */
    val adultAndHentaiSources: List<ComicRepositorySource> = listOf(
        ComicRepositorySource(
            id = "mangadex_adult",
            name = "MangaDex +18 (Ecchi / Hentai)",
            domain = "mangadex.org",
            baseUrl = "https://mangadex.org/titles?content=erotica,pornographic",
            searchUrlTemplate = "https://mangadex.org/search?q={query}&content=erotica,pornographic",
            category = "Mangás +18",
            description = "Catálogo erótico e adulto com capítulos para ler online ou salvar em .CBZ.",
            supportsDirectArchive = true
        ),
        ComicRepositorySource(
            id = "archive_adult",
            name = "Internet Archive +18 & Underground",
            domain = "archive.org",
            baseUrl = "https://archive.org/details/undergroundcomix",
            searchUrlTemplate = "https://archive.org/search?query={query}+erotica",
            category = "HQs +18 (.CBZ/.PDF)",
            description = "Quadrinhos underground e adultos abertos para leitura online ou download direto.",
            supportsDirectArchive = true
        ),
        ComicRepositorySource(
            id = "nhentai",
            name = "nHentai",
            domain = "nhentai.net",
            baseUrl = "https://nhentai.net/",
            searchUrlTemplate = "https://nhentai.net/search/?q={query}",
            category = "Doujinshi & Hentai",
            description = "Acervo de doujinshis e hentai em múltiplos idiomas (inclusive português) no app.",
            supportsDirectArchive = true
        ),
        ComicRepositorySource(
            id = "hentairead",
            name = "HentaiRead",
            domain = "hentairead.com",
            baseUrl = "https://hentairead.com/",
            searchUrlTemplate = "https://hentairead.com/?s={query}",
            category = "Leitura Online +18",
            description = "Mangás hentai traduzidos para leitura contínua dentro do aplicativo."
        ),
        ComicRepositorySource(
            id = "tsumino",
            name = "Tsumino",
            domain = "tsumino.com",
            baseUrl = "https://www.tsumino.com/",
            searchUrlTemplate = "https://www.tsumino.com/#?Text={query}",
            category = "Catálogo Hentai",
            description = "Catálogo organizado por tags e séries para leitura direta de doujinshis."
        ),
        ComicRepositorySource(
            id = "hitomi",
            name = "Hitomi.la",
            domain = "hitomi.la",
            baseUrl = "https://hitomi.la/",
            searchUrlTemplate = "https://hitomi.la/search.html?{query}",
            category = "Doujinshi & HQs +18",
            description = "Leitor rápido de galerias hentai, mangás adultos e artist CGs."
        ),
        ComicRepositorySource(
            id = "ehentai",
            name = "E-Hentai",
            domain = "e-hentai.org",
            baseUrl = "https://e-hentai.org/",
            searchUrlTemplate = "https://e-hentai.org/?f_search={query}",
            category = "Acervo Global +18",
            description = "Maior banco aberto de galerias doujinshi, mangás adultos e western comics +18."
        ),
        ComicRepositorySource(
            id = "8muses",
            name = "8muses (HQs +18)",
            domain = "comics.8muses.com",
            baseUrl = "https://comics.8muses.com/",
            searchUrlTemplate = "https://comics.8muses.com/search?q={query}",
            category = "HQs Ocidentais +18",
            description = "Quadrinhos ocidentais e tiras adultas ilustradas para leitura direta no app."
        )
    )

    val officialAndOpenSources: List<ComicRepositorySource>
        get() = (downloadableSites + onlineReadingSources).distinctBy { it.id }

    fun buildCombinedGoogleSearchUrl(query: String, sources: List<ComicRepositorySource>): String {
        return sources.firstOrNull()?.buildDirectSearchUrl(query)
            ?: "https://archive.org/search?query=${Uri.encode(query.trim())}"
    }
}
