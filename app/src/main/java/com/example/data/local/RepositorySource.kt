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
    val supportsDirectArchive: Boolean = false,
    val isCustom: Boolean = false
) {
    /**
     * Builds a safe HTTPS Google search URL scoped to this repository's domain.
     */
    fun buildGoogleSiteSearchUrl(query: String): String {
        val encoded = Uri.encode("${query.trim()} site:$domain")
        return "https://www.google.com/search?q=$encoded"
    }
}

object BuiltInRepositories {
    val officialAndOpenSources: List<ComicRepositorySource> = listOf(
        ComicRepositorySource(
            id = "digital_comics",
            name = "Digital Comics",
            domain = "digitalcomics.com.br",
            baseUrl = "https://digitalcomics.com.br/",
            category = "Oficial PT-BR",
            description = "Plataforma brasileira com plano gratuito de HQs, mangás e quadrinhos digitais."
        ),
        ComicRepositorySource(
            id = "zinnes",
            name = "Zinnes",
            domain = "zinnes.com.br",
            baseUrl = "https://www.zinnes.com.br/",
            category = "Nacional & Indie",
            description = "Plataforma brasileira focada em obras autorais, revistas e quadrinhos independentes."
        ),
        ComicRepositorySource(
            id = "webtoon",
            name = "WEBTOON",
            domain = "webtoons.com",
            baseUrl = "https://www.webtoons.com/",
            category = "Webcomics",
            description = "Quadrinhos verticais gratuitos otimizados para celular com títulos em português."
        ),
        ComicRepositorySource(
            id = "tapas",
            name = "Tapas",
            domain = "tapas.io",
            baseUrl = "https://tapas.io/",
            category = "Webcomics & Indie",
            description = "Histórias independentes e séries em quadrinhos com opções gratuitas."
        ),
        ComicRepositorySource(
            id = "internet_archive",
            name = "Internet Archive",
            domain = "archive.org",
            baseUrl = "https://archive.org/details/comics",
            category = "Acervo Aberto (.CBZ/.CBR)",
            description = "Acervo público com download direto e seguro de arquivos CBR e CBZ.",
            supportsDirectArchive = true
        )
    )

    /**
     * Builds a combined Google search URL across all provided repository domains.
     */
    fun buildCombinedGoogleSearchUrl(query: String, sources: List<ComicRepositorySource>): String {
        val domains = sources.map { it.domain.trim() }.filter { it.isNotBlank() }.distinct()
        val siteClause = if (domains.isNotEmpty()) {
            domains.joinToString(" OR ") { "site:$it" }.let { "($it)" }
        } else {
            ""
        }
        val fullQuery = listOf(query.trim(), siteClause).filter { it.isNotBlank() }.joinToString(" ")
        return "https://www.google.com/search?q=${Uri.encode(fullQuery)}"
    }
}
