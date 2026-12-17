package com.example

import com.example.data.archive.ComicMetadataParser
import com.example.data.archive.NaturalOrderComparator
import com.example.data.archive.SmartFolderMatcher
import com.example.data.local.ComicEntity
import com.example.data.remote.AppUpdateChecker
import com.example.data.remote.NetworkModule
import com.example.ui.components.isLikelyBrokenDriveArchiveThumb
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ExampleUnitTest {
    @Test
    fun addition_isCorrect() {
        assertEquals(4, 2 + 2)
    }

    @Test
    fun folderGrouping_stripsNumbersAndHashNumbers() {
        assertEquals("Batman", ComicMetadataParser.extractCleanFolderName("Batman #01"))
        assertEquals("Batman", ComicMetadataParser.extractCleanFolderName("Batman #02"))
        assertEquals("Batman", ComicMetadataParser.extractCleanFolderName("Batman 03"))
        assertEquals("Batman", ComicMetadataParser.extractCleanFolderName("Batman - 04 (2021)"))
        assertEquals("Homem-Aranha", ComicMetadataParser.extractCleanFolderName("Homem-Aranha Nº 12.cbz"))
        assertEquals("Invencível", ComicMetadataParser.extractCleanFolderName("Invencível Vol. 05.cbr"))
        assertEquals("20th Century Boys", ComicMetadataParser.extractCleanFolderName("20th Century Boys #01"))
    }

    @Test
    fun parseFilename_extractsIssueNumberAndCleanSeries() {
        val parsed1 = ComicMetadataParser.parseFilename("Sandman #01.cbz")
        assertEquals("Sandman", parsed1.seriesName)
        assertEquals(1, parsed1.volumeNumber)

        val parsed2 = ComicMetadataParser.parseFilename("Sandman #02.cbz")
        assertEquals("Sandman", parsed2.seriesName)
        assertEquals(2, parsed2.volumeNumber)

        val parsed3 = ComicMetadataParser.parseFilename("Sandman 03.cbr")
        assertEquals("Sandman", parsed3.seriesName)
        assertEquals(3, parsed3.volumeNumber)
    }

    @Test
    fun franchiseDetection_groupsDistinctTitlesIntoSameUniverse() {
        assertEquals("Batman", ComicMetadataParser.detectKnownFranchise("Batman: Ano Um #01"))
        assertEquals("Batman", ComicMetadataParser.detectKnownFranchise("Batman - Silêncio #02"))
        assertEquals("Batman", ComicMetadataParser.detectKnownFranchise("O Cavaleiro das Trevas #01"))
        assertEquals("Homem-Aranha", ComicMetadataParser.detectKnownFranchise("O Espetacular Homem-Aranha #10"))
        assertEquals("Homem-Aranha", ComicMetadataParser.detectKnownFranchise("Ultimate Spider-Man #01"))
        assertEquals("Vingadores", ComicMetadataParser.detectKnownFranchise("Novos Vingadores #04"))
        assertEquals("Vingadores", ComicMetadataParser.detectKnownFranchise("Vingadores: Guerra Infinita #01"))
        assertEquals("Batman / Batman: Ano Um", ComicMetadataParser.buildHierarchicalFolderPath("Batman: Ano Um #01"))
    }

    @Test
    fun dynamicPrefixExtraction_detectsCustomUniversePrefixes() {
        assertEquals("Saga Cósmica", ComicMetadataParser.extractDynamicPrefix("Saga Cósmica: Parte A"))
        assertEquals("Crônicas do Sul", ComicMetadataParser.extractDynamicPrefix("Crônicas do Sul - Origem"))
        assertNull(ComicMetadataParser.extractDynamicPrefix("Watchmen"))
    }

    @Test
    fun naturalSorting_ordersIssuesStrictlyFromFirstToLast() {
        val titles = listOf(
            "Batman #10",
            "Batman #2",
            "Batman #1",
            "Batman #11",
            "Batman #3"
        )
        val sorted = titles.sortedWith { a, b ->
            val numCmp = ComicMetadataParser.extractSortableIssueNumber(a, null)
                .compareTo(ComicMetadataParser.extractSortableIssueNumber(b, null))
            if (numCmp != 0) numCmp else ComicMetadataParser.naturalCompare(a, b)
        }
        assertEquals(
            listOf("Batman #1", "Batman #2", "Batman #3", "Batman #10", "Batman #11"),
            sorted
        )
    }

    @Test
    fun naturalOrderComparator_ordersArchivePagesNumerically() {
        val pages = listOf("page_10.jpg", "page_2.jpg", "page_001.jpg", "page_100.jpg", "page_3.jpg")
        val sorted = pages.sortedWith(NaturalOrderComparator)
        assertEquals(
            listOf("page_001.jpg", "page_2.jpg", "page_3.jpg", "page_10.jpg", "page_100.jpg"),
            sorted
        )
    }

    @Test
    fun smartFolderMatcher_matchesSimilarExistingFoldersWithoutDuplicates() {
        val existing = listOf("Batman - Coleção", "Homem-Aranha", "Sandman")
        val match = SmartFolderMatcher.resolveFolder("Batman", existing)
        assertTrue(match.matchedExisting)
        assertEquals("Batman - Coleção", match.folderName)

        val fresh = SmartFolderMatcher.resolveFolder("Invencível: Edição Definitiva", existing)
        assertFalse(fresh.matchedExisting)
        assertEquals("Invencível Edição Definitiva", fresh.folderName)
    }

    @Test
    fun coverFilter_rejectsBrokenDriveArchiveThumbnailsButAllowsRealCoversAndPdfs() {
        assertTrue(
            isLikelyBrokenDriveArchiveThumb(
                "https://drive.google.com/thumbnail?id=abc123&sz=w400",
                "CBZ"
            )
        )
        assertTrue(
            isLikelyBrokenDriveArchiveThumb(
                "https://drive.google.com/thumbnail?id=abc123&sz=w400",
                "CBR"
            )
        )
        assertFalse(
            isLikelyBrokenDriveArchiveThumb(
                "https://drive.google.com/thumbnail?id=abc123&sz=w400",
                "PDF"
            )
        )
        assertFalse(
            isLikelyBrokenDriveArchiveThumb(
                "https://covers.openlibrary.org/b/id/12345-L.jpg",
                "CBZ"
            )
        )
    }

    @Test
    fun networkSecurity_validatesSafeHttpsUrls() {
        assertTrue(NetworkModule.isSafeHttpsUrl("https://covers.openlibrary.org/b/id/1234-L.jpg"))
        assertTrue(NetworkModule.isSafeHttpsUrl("https://uploads.mangadex.org/covers/abc/file.jpg"))
        assertFalse(NetworkModule.isSafeHttpsUrl("http://insecure.example.com/file.cbz"))
        assertFalse(NetworkModule.isSafeHttpsUrl("file:///etc/passwd"))
        assertFalse(NetworkModule.isSafeHttpsUrl("https://127.0.0.1/secret"))
        assertFalse(NetworkModule.isSafeHttpsUrl("https://localhost/secret"))
    }

    @Test
    fun githubRepoSanitizer_extractsOwnerAndRepoCleanly() {
        assertEquals("usuario/QuadriBox", AppUpdateChecker.sanitizeRepoSlug("https://github.com/usuario/QuadriBox/releases"))
        assertEquals("usuario/QuadriBox", AppUpdateChecker.sanitizeRepoSlug("usuario/QuadriBox"))
        assertEquals("", AppUpdateChecker.sanitizeRepoSlug("invalid repo with spaces"))
    }

    @Test
    fun comicEntity_computesCloudStateProgressAndBookmarks() {
        val cloudComic = ComicEntity(
            id = 1L,
            title = "Vingadores #01",
            seriesName = "Vingadores",
            format = "CBZ",
            filePath = "",
            isDownloaded = false,
            remoteUrl = "https://example.com/vingadores1.cbz",
            totalPages = 24,
            currentPage = 11,
            bookmarkedPagesCsv = "2,5,11"
        )
        assertTrue(cloudComic.isCloudOnly)
        assertEquals(setOf(2, 5, 11), cloudComic.bookmarkedPages)
        assertTrue(cloudComic.progressFraction in 0.45f..0.55f)
    }

    @Test
    fun formatDetection_recognizesAllSupportedComicFormatsAndBundles() {
        assertEquals("CBZ", ComicMetadataParser.extractFormatFromNameOrMime("Batman #01.cbz"))
        assertEquals("CBR", ComicMetadataParser.extractFormatFromNameOrMime("X-Men 05.CBR"))
        assertEquals("PDF", ComicMetadataParser.extractFormatFromNameOrMime("Watchmen.pdf"))
        assertEquals("MOBI", ComicMetadataParser.extractFormatFromNameOrMime("Sandman.azw3"))
        assertEquals("EPUB", ComicMetadataParser.extractFormatFromNameOrMime("Manga.epub"))
        assertTrue(ComicMetadataParser.isCompressedBundleName("Colecao_Batman.zip"))
        assertTrue(ComicMetadataParser.isCompressedBundleName("Pack_Vingadores.rar"))
        assertFalse(ComicMetadataParser.isCompressedBundleName("Batman #01.cbz"))
    }
}
