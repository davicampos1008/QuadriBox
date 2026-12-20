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
        ),
        ComicRepositorySource(
            id = "mec_livros",
            name = "MEC Livros (Gov.br)",
            domain = "livros.mec.gov.br",
            baseUrl = "https://livros.mec.gov.br/",
            searchUrlTemplate = "https://livros.mec.gov.br/?s={query}",
            category = "Oficial PT-BR",
            description = "Plataforma gratuita do Ministério da Educação com empréstimo de 14 dias (Vingadores, X-Men, Miles Morales)."
        ),
        ComicRepositorySource(
            id = "biblioteca_quintana",
            name = "Biblioteca Virtual de Quintana",
            domain = "quintana.sp.gov.br",
            baseUrl = "https://www.quintana.sp.gov.br/",
            searchUrlTemplate = "https://www.quintana.sp.gov.br/?s={query}",
            category = "Acervo Educativo PT-BR",
            description = "Acervo educativo aberto online com edições clássicas de Batman, Homem-Aranha, Liga da Justiça e Turma da Mônica."
        ),
        ComicRepositorySource(
            id = "comikey_brasil",
            name = "Comikey Brasil",
            domain = "comikey.com",
            baseUrl = "https://comikey.com/",
            searchUrlTemplate = "https://comikey.com/comics/?q={query}",
            category = "Oficial PT-BR",
            description = "Mangás e manhwas licenciados em português com parte do catálogo gratuita."
        ),
        ComicRepositorySource(
            id = "comixology",
            name = "ComiXology (Amazon / Kindle)",
            domain = "amazon.com",
            baseUrl = "https://www.amazon.com/kindle-dbs/comics-store/free",
            searchUrlTemplate = "https://www.amazon.com/s?k={query}&i=comics-manga",
            category = "Marvel / DC / Dark Horse",
            description = "Milhares de edições gratuitas e prévias da Marvel, DC e Dark Horse."
        ),
        ComicRepositorySource(
            id = "marvel_unlimited",
            name = "Marvel Unlimited",
            domain = "marvel.com",
            baseUrl = "https://www.marvel.com/comics/unlimited",
            searchUrlTemplate = "https://www.marvel.com/search?limit=20&query={query}&offset=0&content_type=comics",
            category = "Oficial Marvel",
            description = "Seleção rotativa gratuita de primeiras edições e arcos selecionados da Marvel."
        ),
        ComicRepositorySource(
            id = "dc_universe_infinite",
            name = "DC Universe Infinite",
            domain = "dcuniverseinfinite.com",
            baseUrl = "https://www.dcuniverseinfinite.com/",
            searchUrlTemplate = "https://www.dc.com/search?keyword={query}",
            category = "Oficial DC Comics",
            description = "Catálogo oficial da DC Comics com edições inaugurais gratuitas."
        ),
        ComicRepositorySource(
            id = "readcomiconline",
            name = "ReadComicOnline",
            domain = "readcomiconline.li",
            baseUrl = "https://readcomiconline.li/",
            searchUrlTemplate = "https://readcomiconline.li/Search/Comic?keyword={query}",
            category = "HQs Marvel / DC",
            description = "Grande acervo de quadrinhos da Marvel, DC e editoras independentes direto no navegador do app."
        ),
        ComicRepositorySource(
            id = "gibiverso",
            name = "Gibiverso",
            domain = "gibiverso.com",
            baseUrl = "https://gibiverso.com/",
            searchUrlTemplate = "https://gibiverso.com/?s={query}",
            category = "HQs & Mangás PT-BR",
            description = "Leitura gratuita de primeiros capítulos de séries da DC, Marvel e mangás em português."
        ),
        ComicRepositorySource(
            id = "manga_livre",
            name = "Manga Livre",
            domain = "mangalivre.to",
            baseUrl = "https://mangalivre.to/",
            searchUrlTemplate = "https://mangalivre.to/?s={query}&post_type=wp-manga",
            category = "Mangás & Manhwas PT-BR",
            description = "Mangás, manhwas e manhuas traduzidos para português organizados por gênero."
        ),
        ComicRepositorySource(
            id = "mangatoon",
            name = "MangaToon",
            domain = "mangatoon.mobi",
            baseUrl = "https://mangatoon.mobi/pt",
            searchUrlTemplate = "https://mangatoon.mobi/pt/search?word={query}",
            category = "Manhwas PT-BR",
            description = "Manhwas e quadrinhos coreanos em português com passes gratuitos."
        ),
        ComicRepositorySource(
            id = "batoto",
            name = "BATO.TO",
            domain = "bato.to",
            baseUrl = "https://bato.to/",
            searchUrlTemplate = "https://bato.to/search?word={query}",
            category = "Mangás & Manhwas",
            description = "Acervo multilíngue de mangás e manhwas com filtros avançados e suporte mobile."
        ),
        ComicRepositorySource(
            id = "mangafox",
            name = "MangaFox",
            domain = "fanfox.net",
            baseUrl = "https://fanfox.net/",
            searchUrlTemplate = "https://fanfox.net/search?title={query}",
            category = "Mangás Online",
            description = "Catálogo gratuito de mangás focado em ação e romance compatível com celular."
        ),
        ComicRepositorySource(
            id = "mangapark",
            name = "MangaPark",
            domain = "mangapark.io",
            baseUrl = "https://mangapark.io/",
            searchUrlTemplate = "https://mangapark.io/search?word={query}",
            category = "Mangás Online",
            description = "Grande variedade de séries e capítulos de mangás gratuitos para leitura contínua."
        ),
        ComicRepositorySource(
            id = "mangakakalot",
            name = "Manga Kakalot",
            domain = "mangakakalot.gg",
            baseUrl = "https://mangakakalot.gg/",
            searchUrlTemplate = "https://mangakakalot.gg/search/story/{query}",
            category = "Mangás Online",
            description = "Interface leve e organizada com carregamento rápido de páginas de mangás."
        ),
        ComicRepositorySource(
            id = "mangareader",
            name = "MangaReader",
            domain = "mangareader.to",
            baseUrl = "https://mangareader.to/",
            searchUrlTemplate = "https://mangareader.to/search?keyword={query}",
            category = "Mangás Online",
            description = "Leitor gratuito de mangás sem anúncios intrusivos com múltiplos idiomas."
        ),
        ComicRepositorySource(
            id = "otakusmash",
            name = "Otakusmash",
            domain = "otakusmash.com",
            baseUrl = "https://www.otakusmash.com/",
            searchUrlTemplate = "https://www.otakusmash.com/?s={query}",
            category = "Mangás Online",
            description = "Acervo gratuito de mangás clássicos e modernos para leitura rápida."
        ),
        ComicRepositorySource(
            id = "mangdoom",
            name = "Mangdoom",
            domain = "mangadoom.co",
            baseUrl = "https://www.mangadoom.co/",
            searchUrlTemplate = "https://www.mangadoom.co/search?q={query}",
            category = "Mangás Online",
            description = "Banco leve de mangás atualizado diariamente para leitura direta no app."
        ),
        ComicRepositorySource(
            id = "social_comics",
            name = "Social Comics",
            domain = "socialcomics.com.br",
            baseUrl = "https://www.socialcomics.com.br/",
            searchUrlTemplate = "https://www.socialcomics.com.br/",
            category = "Nacional & Editoras PT-BR",
            description = "Plataforma brasileira que reúne HQs ocidentais e quadrinhos nacionais."
        ),
        ComicRepositorySource(
            id = "funktoon",
            name = "Funktoon",
            domain = "funktoon.com",
            baseUrl = "https://funktoon.com/",
            searchUrlTemplate = "https://funktoon.com/explore?q={query}",
            category = "Nacional & Indie PT-BR",
            description = "Plataforma brasileira focada em webcomics, mangás e quadrinhos nacionais independentes."
        ),
        ComicRepositorySource(
            id = "fliptru",
            name = "Fliptru",
            domain = "fliptru.com.br",
            baseUrl = "https://fliptru.com.br/",
            searchUrlTemplate = "https://fliptru.com.br/search?q={query}",
            category = "Nacional & Indie PT-BR",
            description = "Comunidade brasileira aberta para ler quadrinhos e mangás de autores independentes."
        )
    )

    /**
     * Dedicated repositories for adult (+18) comics, parodies, manhwas, magazines, and doujinshi.
     * Shown inside Explore only when the user unlocks the +18 section.
     */
    val adultAndHentaiSources: List<ComicRepositorySource> = listOf(
        ComicRepositorySource(
            id = "mangadex_adult",
            name = "MangaDex +18 (Completas PT-BR/EN)",
            domain = "mangadex.org",
            baseUrl = "https://mangadex.org/titles?content=erotica,pornographic&status=completed",
            searchUrlTemplate = "https://mangadex.org/search?q={query}&content=erotica,pornographic&status=completed",
            category = "Mangás & Manhwas +18",
            description = "Catálogo erótico e adulto com filtro de histórias completas, PT-BR, Yaoi/Yuri e salvamento em .CBZ.",
            supportsDirectArchive = true
        ),
        ComicRepositorySource(
            id = "archive_adult",
            name = "Internet Archive +18 & Underground",
            domain = "archive.org",
            baseUrl = "https://archive.org/details/undergroundcomix",
            searchUrlTemplate = "https://archive.org/search?query={query}+erotica",
            category = "HQs +18 (.CBZ/.PDF)",
            description = "Quadrinhos underground, paródias e edições completas para leitura online ou download direto.",
            supportsDirectArchive = true
        ),
        ComicRepositorySource(
            id = "archive_magazines_adult",
            name = "Archive — Revistas Ilustradas & Glamour",
            domain = "archive.org",
            baseUrl = "https://archive.org/details/magazine_rack?query=glamour+pinup",
            searchUrlTemplate = "https://archive.org/search?query={query}+magazine+pinup+OR+glamour",
            category = "Revistas / Ilustradas",
            description = "Acervo histórico aberto de revistas adultas, pin-ups e edições ilustradas completas em PDF/CBZ.",
            supportsDirectArchive = true
        ),
        ComicRepositorySource(
            id = "8muses",
            name = "8muses (HQs & Paródias Animadas +18)",
            domain = "comics.8muses.com",
            baseUrl = "https://comics.8muses.com/",
            searchUrlTemplate = "https://comics.8muses.com/search?q={query}",
            category = "HQs & Paródias +18",
            description = "Quadrinhos ocidentais coloridos, paródias de desenhos animados e séries adultas organizadas.",
            supportsDirectArchive = false
        ),
        ComicRepositorySource(
            id = "toomics_ptbr",
            name = "Toomics Brasil (Manhwas +18)",
            domain = "toomics.com",
            baseUrl = "https://toomics.com/por",
            searchUrlTemplate = "https://toomics.com/por/webtoon/search?search={query}",
            category = "Manhwas PT-BR +18",
            description = "Plataforma oficial de manhwas e webtoons adultos coloridos traduzidos para português.",
            supportsDirectArchive = false
        ),
        ComicRepositorySource(
            id = "lezhin_mature",
            name = "Lezhin Comics (Manhwas / BL / GL)",
            domain = "lezhinus.com",
            baseUrl = "https://www.lezhinus.com/en",
            searchUrlTemplate = "https://www.lezhinus.com/en/search?q={query}",
            category = "Manhwas / Yaoi / Yuri",
            description = "Catálogo oficial de manhwas adultos com filtros de histórias completas, Hétero, BL (Gay) e GL (Lésbico).",
            supportsDirectArchive = false
        ),
        ComicRepositorySource(
            id = "batoto_mature",
            name = "BATO.TO (+18 Multilíngue)",
            domain = "bato.to",
            baseUrl = "https://bato.to/v3x-search?genres=adult,smut&orig_status=completed",
            searchUrlTemplate = "https://bato.to/search?word={query}",
            category = "Mangás & Manhwas PT-BR",
            description = "Filtros avançados por idioma (PT-BR), status completo, hétero, yaoi, yuri e webtoons coloridos.",
            supportsDirectArchive = false
        ),
        ComicRepositorySource(
            id = "tapas_mature",
            name = "Tapas Mature (Webcomics +18)",
            domain = "tapas.io",
            baseUrl = "https://tapas.io/comics?b=MATURE",
            searchUrlTemplate = "https://tapas.io/search?q={query}",
            category = "Webcomics & Indie +18",
            description = "Quadrinhos independentes e webcomics com temática adulta, romance, BL e GL.",
            supportsDirectArchive = false
        ),
        ComicRepositorySource(
            id = "globalcomix_mature",
            name = "GlobalComix +18 (HQs Ocidentais)",
            domain = "globalcomix.com",
            baseUrl = "https://globalcomix.com/comics?audience=18plus",
            searchUrlTemplate = "https://globalcomix.com/search?q={query}",
            category = "HQs Ocidentais +18",
            description = "Quadrinhos ocidentais e graphic novels para maiores de 18 anos com leitura direta no app.",
            supportsDirectArchive = false
        ),
        ComicRepositorySource(
            id = "nhentai",
            name = "nHentai (Doujinshi / Paródias)",
            domain = "nhentai.net",
            baseUrl = "https://nhentai.net/",
            searchUrlTemplate = "https://nhentai.net/search/?q={query}",
            category = "Doujinshi & Paródias",
            description = "Acervo de doujinshis e paródias com filtros por idioma (portuguese), tags e histórias completas.",
            supportsDirectArchive = true
        ),
        ComicRepositorySource(
            id = "ehentai",
            name = "E-Hentai (Western / Paródias / Mangás)",
            domain = "e-hentai.org",
            baseUrl = "https://e-hentai.org/",
            searchUrlTemplate = "https://e-hentai.org/?f_search={query}",
            category = "Acervo Global +18",
            description = "Banco aberto com seções dedicadas para Western Comics, Paródias Animadas, Mangás e Revistas.",
            supportsDirectArchive = false
        ),
        ComicRepositorySource(
            id = "hitomi",
            name = "Hitomi.la (Doujinshi / Western / CG)",
            domain = "hitomi.la",
            baseUrl = "https://hitomi.la/",
            searchUrlTemplate = "https://hitomi.la/search.html?{query}",
            category = "Doujinshi & HQs +18",
            description = "Galerias rápidas de mangás adultos, quadrinhos ocidentais e paródias por idioma e categoria.",
            supportsDirectArchive = false
        ),
        ComicRepositorySource(
            id = "hentairead",
            name = "HentaiRead",
            domain = "hentairead.com",
            baseUrl = "https://hentairead.com/",
            searchUrlTemplate = "https://hentairead.com/?s={query}",
            category = "Mangás +18",
            description = "Mangás hentai traduzidos e completos para leitura contínua dentro do aplicativo.",
            supportsDirectArchive = false
        ),
        ComicRepositorySource(
            id = "tsumino",
            name = "Tsumino",
            domain = "tsumino.com",
            baseUrl = "https://www.tsumino.com/",
            searchUrlTemplate = "https://www.tsumino.com/#?Text={query}",
            category = "Catálogo Hentai",
            description = "Catálogo organizado por tags, idiomas e séries completas para leitura direta.",
            supportsDirectArchive = false
        ),
        ComicRepositorySource(
            id = "mangahere_adult",
            name = "MangaHere (+18)",
            domain = "mangahere.cc",
            baseUrl = "https://www.mangahere.cc/",
            searchUrlTemplate = "https://www.mangahere.cc/search?title={query}",
            category = "Mangás & Seção +18",
            description = "Catálogo gratuito de mangás com seção adulta (+18) acessível apenas com o modo adulto liberado.",
            supportsDirectArchive = false
        )
    )

    val officialAndOpenSources: List<ComicRepositorySource>
        get() = (downloadableSites + onlineReadingSources).distinctBy { it.id }

    fun buildCombinedGoogleSearchUrl(query: String, sources: List<ComicRepositorySource>): String {
        return sources.firstOrNull()?.buildDirectSearchUrl(query)
            ?: "https://archive.org/search?query=${Uri.encode(query.trim())}"
    }
}
