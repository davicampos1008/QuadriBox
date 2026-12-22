package com.example

import com.example.data.archive.ComicMetadataParser
import com.example.data.archive.NaturalOrderComparator
import com.example.data.archive.SmartFolderMatcher
import com.example.data.local.BuiltInRepositories
import com.example.data.local.ComicEntity
import com.example.data.local.LastSectionSnapshot
import com.example.data.local.LastSectionSnapshotStore
import com.example.data.local.LibraryViewMode
import com.example.data.local.ReaderPreferences
import com.example.data.local.ReadingTrailDao
import com.example.data.local.ReadingTrailEntity
import com.example.data.local.ReadingTrailStepEntity
import com.example.data.local.ReadingTrailWithSteps
import com.example.data.local.SnapshotComicItem
import com.example.data.remote.ApkAssetCandidate
import com.example.data.remote.AppUpdateChecker
import com.example.data.remote.NetworkModule
import com.example.data.remote.ReleaseCandidate
import com.example.data.repository.AdultCategory
import com.example.data.repository.CuratedReadingTrails
import com.example.data.repository.DiscoverLanguageFilter
import com.example.data.repository.DiscoverSearchFilters
import com.example.data.repository.DiscoverThemeFilter
import com.example.data.repository.DiscoveryRepository
import com.example.data.repository.DownloadHistoryManager
import com.example.data.repository.DownloadRecordStatus
import com.example.data.repository.DownloadRetryKind
import com.example.data.repository.DriveLinkAndHtmlParser
import com.example.data.repository.DriveParsedItemKind
import com.example.data.repository.TrailDiscoveryRepository
import com.example.data.repository.UserComicSearchIndex
import com.example.ui.components.isLikelyBrokenDriveArchiveThumb
import com.example.ui.viewmodel.ComicFolderGroup
import com.example.ui.viewmodel.LibraryFilter
import com.example.ui.viewmodel.LibrarySort
import com.example.ui.viewmodel.LibraryViewModel
import com.example.util.CrashGuard
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flowOf
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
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

    @Test
    fun collectionFolderOrganizer_mergesLanguageTaggedAndSymbolVolumesAndPreservesTitleNumbers() {
        val items = listOf(
            // Language-tagged series from user screenshot
            1L to "Thunderbolts 040 INGLÊS",
            2L to "Thunderbolts 039 INGLÊS",
            3L to "Thunderbolts 038 INGLÊS",
            4L to "Thunderbolts 037 INGLÊS",
            // Symbol-wrapped volumes starting from 0 (*, #, @, glued #)
            5L to "Thunderbolts *000*",
            6L to "Thunderbolts #001",
            7L to "Thunderbolts @002",
            8L to "Thunderbolts#003",
            // Fixed number in title ("2099") must STAY while varying volume (#01/#02) is removed
            9L to "Homem-Aranha 2099 #02",
            10L to "Homem-Aranha 2099 #01",
            // Fixed leading number ("100") must STAY while *01* / @02 are removed
            11L to "100 Balas @02",
            12L to "100 Balas *01*",
            // Fixed middle number ("4") must STAY while 01 / 02 are removed
            13L to "Os 4 Fantásticos 02",
            14L to "Os 4 Fantásticos 01",
            // Middle varying number removed cleanly
            15L to "Guerra Civil 02 Especial",
            16L to "Guerra Civil 01 Especial",
            // Varying subtitles after issue number still group into one folder
            17L to "Batman #02 - O Retorno",
            18L to "Batman #01 - Ano Um"
        )

        val assignments = ComicMetadataParser.resolveCollectionFolderAssignments(items)

        // All Thunderbolts variants merge into 1 clean folder "Thunderbolts" sorted 0, 1, 2, 3, 37, 38, 39, 40
        val thunderboltsIds = (1L..8L).toList()
        thunderboltsIds.forEach { id ->
            assertEquals("Thunderbolts", assignments[id]?.folderName)
        }
        val sortedThunderboltsVols = thunderboltsIds
            .map { assignments[it]!!.volumeNumber!! }
            .sorted()
        assertEquals(listOf(0, 1, 2, 3, 37, 38, 39, 40), sortedThunderboltsVols)

        // Homem-Aranha 2099 keeps "2099" and strips #01/#02
        assertEquals("Homem-Aranha 2099", assignments[9L]?.folderName)
        assertEquals(2, assignments[9L]?.volumeNumber)
        assertEquals("Homem-Aranha 2099", assignments[10L]?.folderName)
        assertEquals(1, assignments[10L]?.volumeNumber)

        // 100 Balas keeps "100" and strips *01*/@02
        assertEquals("100 Balas", assignments[11L]?.folderName)
        assertEquals(2, assignments[11L]?.volumeNumber)
        assertEquals("100 Balas", assignments[12L]?.folderName)
        assertEquals(1, assignments[12L]?.volumeNumber)

        // Os 4 Fantásticos keeps "4" and strips 01/02
        assertEquals("Os 4 Fantásticos", assignments[13L]?.folderName)
        assertEquals(2, assignments[13L]?.volumeNumber)
        assertEquals("Os 4 Fantásticos", assignments[14L]?.folderName)
        assertEquals(1, assignments[14L]?.volumeNumber)

        // Guerra Civil Especial strips only varying middle number 01/02
        assertEquals("Guerra Civil Especial", assignments[15L]?.folderName)
        assertEquals(2, assignments[15L]?.volumeNumber)
        assertEquals("Guerra Civil Especial", assignments[16L]?.folderName)
        assertEquals(1, assignments[16L]?.volumeNumber)

        // Batman with varying subtitles merges into "Batman" with volumes 1, 2
        assertEquals("Batman", assignments[17L]?.folderName)
        assertEquals(2, assignments[17L]?.volumeNumber)
        assertEquals("Batman", assignments[18L]?.folderName)
        assertEquals(1, assignments[18L]?.volumeNumber)
    }

    @Test
    fun franchiseFolderBuilder_preservesExactFolderNamesAndDeduplicatesOnlyCaseDuplicates() {
        val c1 = ComicEntity(id = 1L, title = "Saga Cósmica: Parte 1", seriesName = "Saga Cósmica: Parte 1", format = "CBZ", filePath = "")
        val c2 = ComicEntity(id = 2L, title = "SAGA CÓSMICA: Parte 2", seriesName = "SAGA CÓSMICA: Parte 2", format = "CBZ", filePath = "")
        val c3 = ComicEntity(id = 3L, title = "Cable 01", seriesName = "Cable", format = "CBZ", filePath = "")
        val c4 = ComicEntity(id = 4L, title = "Cable 02", seriesName = "CABLE", format = "CBZ", filePath = "")
        val subfolders = listOf(
            ComicFolderGroup("Saga Cósmica: Parte 1", listOf(c1), c1, 1, 0, 1, 0, 0f),
            ComicFolderGroup("SAGA CÓSMICA: Parte 2", listOf(c2), c2, 1, 0, 1, 0, 0f),
            ComicFolderGroup("Cable", listOf(c3), c3, 1, 0, 1, 0, 0f),
            ComicFolderGroup("CABLE", listOf(c4), c4, 1, 0, 1, 0, 0f)
        )

        val folders = LibraryViewModel.buildFranchiseFolders(subfolders, LibrarySort.TITLE)
        // Distinct folder names stay separate (no prefix/franchise division), while case duplicates ("Cable"/"CABLE") merge cleanly
        assertEquals(3, folders.size)
        assertEquals(
            folders.map { it.franchiseName.lowercase() }.distinct().size,
            folders.size
        )
        val cableFolder = folders.first { it.franchiseName.equals("Cable", ignoreCase = true) }
        assertEquals(2, cableFolder.totalCount)
    }

    @Test
    fun volumeOnlyDetection_andFolderDisplayTitleFormatting_workAsExpected() {
        assertTrue(ComicMetadataParser.isVolumeOrNumberOnlyTitle("01"))
        assertTrue(ComicMetadataParser.isVolumeOrNumberOnlyTitle("#02"))
        assertTrue(ComicMetadataParser.isVolumeOrNumberOnlyTitle("Vol. 03"))
        assertTrue(ComicMetadataParser.isVolumeOrNumberOnlyTitle("Edição 04"))
        assertTrue(ComicMetadataParser.isVolumeOrNumberOnlyTitle("005 (Scan BR)"))
        assertFalse(ComicMetadataParser.isVolumeOrNumberOnlyTitle("Batman #01"))
        assertFalse(ComicMetadataParser.isVolumeOrNumberOnlyTitle("01 - A Queda"))
        assertFalse(ComicMetadataParser.isVolumeOrNumberOnlyTitle("Watchmen"))

        assertEquals("Cable 01", ComicMetadataParser.formatDisplayTitleForFolder("Cable", "01"))
        assertEquals("Batman - Ano Um #02", ComicMetadataParser.formatDisplayTitleForFolder("Batman - Ano Um", "#02"))
        assertEquals("Thunderbolts Vol. 03", ComicMetadataParser.formatDisplayTitleForFolder("Thunderbolts", "Vol. 03"))
        assertEquals("Batman - Silêncio #01", ComicMetadataParser.formatDisplayTitleForFolder("Batman", "Batman - Silêncio #01"))
        assertEquals("01 - A Saga da Fênix", ComicMetadataParser.formatDisplayTitleForFolder("X-Men", "01 - A Saga da Fênix"))
        assertEquals("Cable 01", ComicMetadataParser.formatDisplayTitleForFolder("Cable", "Cable 01"))
        assertEquals("01", ComicMetadataParser.formatDisplayTitleForFolder("Avulsos", "01"))

        assertEquals("Cable", ComicMetadataParser.extractContainingFolderName("HQs / Marvel / Cable"))
        assertEquals("Batman - Ano Um", ComicMetadataParser.extractContainingFolderName("Batman - Ano Um"))
        assertEquals(1, ComicMetadataParser.parseFilename("01.cbr").volumeNumber)
        assertEquals(2, ComicMetadataParser.parseFilename("#02.cbz").volumeNumber)
        assertEquals(3, ComicMetadataParser.parseFilename("Vol 03.pdf").volumeNumber)
    }

    @Test
    fun crashGuard_formatsSummaryAndDeviceStackTraceCleanly() {
        val root = IllegalArgumentException("Key \"franchise_saga\" was already used.")
        val wrapped = RuntimeException("Compose layout failure", root)
        val (summary, details) = CrashGuard.buildCrashSummaryAndDetails(
            threadName = "main",
            throwable = wrapped,
            appVersionName = "1.5",
            appVersionCode = 105,
            deviceLabel = "TabletTest (Android 14 / SDK 34)"
        )
        assertTrue(summary.contains("IllegalArgumentException"))
        assertTrue(summary.contains("Key \"franchise_saga\" was already used."))
        assertTrue(details.contains("QuadriBox v1.5 (Build 105)"))
        assertTrue(details.contains("TabletTest (Android 14 / SDK 34)"))
    }

    @Test
    fun updateChecker_alwaysPicksHighestVersionAcrossMultipleReleasesAndApks() {
        val candidates = listOf(
            ReleaseCandidate(
                versionCode = 104,
                versionName = "1.4",
                publishedAtIso = "2026-12-17T10:00:00Z",
                htmlUrl = "https://github.com/davicampos1008/QuadriBox/releases/tag/v1.4",
                directApkUrl = "https://github.com/davicampos1008/QuadriBox/releases/download/v1.4/QuadriBox-1.4.apk"
            ),
            ReleaseCandidate(
                versionCode = 108,
                versionName = "1.8",
                publishedAtIso = "2026-12-19T08:00:00Z",
                htmlUrl = "https://github.com/davicampos1008/QuadriBox/releases/tag/v1.8",
                directApkUrl = "https://github.com/davicampos1008/QuadriBox/releases/download/v1.8/QuadriBox-1.8.apk"
            ),
            ReleaseCandidate(
                versionCode = 106,
                versionName = "1.6",
                publishedAtIso = "2026-12-18T12:00:00Z",
                htmlUrl = "https://github.com/davicampos1008/QuadriBox/releases/tag/latest-apk",
                directApkUrl = "https://github.com/davicampos1008/QuadriBox/releases/download/latest-apk/QuadriBox-Android.apk"
            )
        )
        val winner = AppUpdateChecker.pickLatestReleaseCandidate(candidates)!!
        assertEquals(108, winner.versionCode)
        assertEquals("1.8", winner.versionName)
        assertTrue(AppUpdateChecker.isCandidateNewerThanInstalled(winner, 106, "1.6"))

        // Semantic version fallback even when release notes lack numeric versionCode
        val tagOnlyNewer = ReleaseCandidate(
            versionCode = 0,
            versionName = "2.0.0",
            publishedAtIso = "2026-12-19T09:00:00Z",
            htmlUrl = "https://github.com/davicampos1008/QuadriBox/releases/tag/v2.0.0"
        )
        val bestOverall = AppUpdateChecker.pickLatestReleaseCandidate(candidates + tagOnlyNewer)!!
        assertEquals("2.0.0", bestOverall.versionName)
        assertTrue(AppUpdateChecker.isCandidateNewerThanInstalled(bestOverall, 108, "1.8"))

        // Multi-APK asset selection skips debug builds and chooses highest release APK
        val bestApk = AppUpdateChecker.pickBestApkAssetUrl(
            listOf(
                ApkAssetCandidate("app-debug-2.0.apk", "https://github.com/davicampos1008/QuadriBox/releases/download/v1.8/app-debug-2.0.apk"),
                ApkAssetCandidate("QuadriBox-v1.5.apk", "https://github.com/davicampos1008/QuadriBox/releases/download/v1.8/QuadriBox-v1.5.apk"),
                ApkAssetCandidate("QuadriBox-v1.8-universal.apk", "https://github.com/davicampos1008/QuadriBox/releases/download/v1.8/QuadriBox-v1.8-universal.apk")
            )
        )
        assertEquals(
            "https://github.com/davicampos1008/QuadriBox/releases/download/v1.8/QuadriBox-v1.8-universal.apk",
            bestApk
        )
    }

    @Test
    fun franchiseDetection_usesFirstAppearingHeroOrTeamName() {
        assertEquals("Cable", ComicMetadataParser.detectKnownFranchise("Cable & Deadpool #01"))
        assertEquals("Deadpool", ComicMetadataParser.detectKnownFranchise("Deadpool & Cable #01"))
        assertEquals("Vingadores", ComicMetadataParser.detectKnownFranchise("Vingadores vs X-Men #01"))
    }

    @Test
    fun builtInRepositories_separateDownloadableSitesAndAdultSection() {
        assertTrue(BuiltInRepositories.downloadableSites.isNotEmpty())
        assertTrue(BuiltInRepositories.downloadableSites.all { it.supportsDirectArchive })
        assertTrue(BuiltInRepositories.onlineReadingSources.size >= 8)
        assertTrue(BuiltInRepositories.adultAndHentaiSources.isNotEmpty())
        val standardIds = BuiltInRepositories.officialAndOpenSources.map { it.id }.toSet()
        assertFalse(BuiltInRepositories.adultAndHentaiSources.any { it.id in standardIds && it.id.contains("adult") })
        assertFalse("nhentai" in standardIds)
    }

    @Test
    fun hiddenFolderPasswordHash_saltsAndVerifiesCorrectly() {
        val hash1 = ReaderPreferences.createSaltedPasswordHash("segredo123")
        val hash2 = ReaderPreferences.createSaltedPasswordHash("segredo123")
        assertNotEquals(hash1, hash2)
        assertTrue(ReaderPreferences.verifyPasswordHash("segredo123", hash1))
        assertTrue(ReaderPreferences.verifyPasswordHash("  segredo123  ", hash1))
        assertFalse(ReaderPreferences.verifyPasswordHash("errada", hash1))
        assertFalse(ReaderPreferences.verifyPasswordHash("segredo123", "malformed_hash"))
    }

    @Test
    fun trailDiscovery_prioritizesOfflineCopyOverCloudCopyInUserRepo() {
        val fakeDao = object : ReadingTrailDao {
            override fun observeAllTrailsWithSteps(): Flow<List<ReadingTrailWithSteps>> = flowOf(emptyList())
            override fun observeTrailById(trailId: Long): Flow<ReadingTrailWithSteps?> = flowOf(null)
            override suspend fun insertTrail(trail: ReadingTrailEntity): Long = 0L
            override suspend fun insertSteps(steps: List<ReadingTrailStepEntity>) {}
            override suspend fun updateStepReadStatus(stepId: Long, isRead: Boolean) {}
            override suspend fun linkComicToStep(stepId: Long, comicId: Long?) {}
            override suspend fun touchTrail(trailId: Long, timestamp: Long) {}
            override suspend fun deleteTrailById(trailId: Long) {}
            override suspend fun findStepByLinkedComicId(comicId: Long): ReadingTrailStepEntity? = null
            override suspend fun findNextStepInTrail(trailId: Long, afterOrder: Int): ReadingTrailStepEntity? = null
        }
        val repo = TrailDiscoveryRepository(
            trailDao = fakeDao,
            discoveryRepository = DiscoveryRepository()
        )
        val cloudCopy = ComicEntity(
            id = 10L,
            title = "Guerras Secretas #01",
            seriesName = "Guerras Secretas",
            volumeNumber = 1,
            format = "CBZ",
            filePath = "",
            isDownloaded = false,
            remoteUrl = "https://drive.google.com/file/d/abc/view"
        )
        val offlineCopy = ComicEntity(
            id = 20L,
            title = "Guerras Secretas #01",
            seriesName = "Guerras Secretas",
            volumeNumber = 1,
            format = "CBZ",
            filePath = "/data/user/0/app/guerras_01.cbz",
            isDownloaded = true
        )

        val matched = repo.findMatchingUserComic(
            issueTitle = "Guerras Secretas #1",
            userComics = listOf(cloudCopy, offlineCopy),
            campaignHint = "Guerras Secretas Marvel"
        )
        assertEquals(20L, matched?.id)
    }

    @Test
    fun driveLinkParser_extractsAllFolderFileOpenAndDocVariantsWithResourceKeys() {
        val mixedText = """
            Pasta principal: https://drive.google.com/drive/u/0/folders/1AbCdEfGhIjKlMnOpQrSt?resourcekey=0-RkAbC123&usp=sharing
            Pasta mobile: https://drive.google.com/drive/mobile/folders/1ZyXwVuTsRqPoNmLkJiHg
            FolderView: https://drive.google.com/folderview?id=1MnOpQrStUvWxYz123456&usp=sharing
            Open link: https://drive.google.com/open?id=1OpenIdAbCdEfGhIjKlMnO
            Arquivo: https://drive.google.com/file/d/1FileIdAbCdEfGhIjKlMnO/view?usp=sharing
            Lista de links: https://docs.google.com/document/d/1DocIdAbCdEfGhIjKlMnOp/edit
            Direct HQ: https://example.com/hqs/Batman_01.cbz
        """.trimIndent()

        val bundle = DriveLinkAndHtmlParser.extractLinksFromText(mixedText)
        assertEquals(3, bundle.driveFolders.size)
        assertEquals("1AbCdEfGhIjKlMnOpQrSt", bundle.driveFolders[0].id)
        assertEquals("0-RkAbC123", bundle.driveFolders[0].resourceKey)
        assertEquals(1, bundle.driveOpenIds.size)
        assertEquals("1OpenIdAbCdEfGhIjKlMnO", bundle.driveOpenIds[0].id)
        assertEquals(1, bundle.driveFiles.size)
        assertEquals("1FileIdAbCdEfGhIjKlMnO", bundle.driveFiles[0].id)
        assertEquals(1, bundle.googleDocIds.size)
        assertEquals(1, bundle.directComicUrls.size)
    }

    @Test
    fun driveHtmlParser_decodesDriveIvdJsonWithFoldersFilesShortcutsAndLinkDocs() {
        val rawJson = """
            [[
              ["1SubFolderId12345678",["1RootFolderId1234567"],"Cable","application/vnd.google-apps.folder",null,null,null,null,null,null,null,null,null,0],
              ["1ComicFileId12345678",["1RootFolderId1234567"],"01.cbr","application/x-cbr",null,null,null,null,null,null,null,null,null,15400000],
              ["1NoExtFileId12345678",["1RootFolderId1234567"],"02","application/octet-stream",null,null,null,null,null,null,null,null,null,12000000],
              ["1ShortcutEntryId1234",["1RootFolderId1234567"],"Atalho Vingadores","application/vnd.google-apps.shortcut",null,null,null,null,null,null,null,null,null,0,["1TargetFolderId12345","application/vnd.google-apps.folder"]],
              ["1LinksDocId123456789",["1RootFolderId1234567"],"Links Extras","application/vnd.google-apps.document",null,null,null,null,null,null,null,null,null,0]
            ]]
        """.trimIndent()
        val escaped = rawJson
            .replace("\"", "\\x22")
            .replace("[", "\\x5b")
            .replace("]", "\\x5d")
            .replace("/", "\\x2f")
        val html = """
            <html><head><title>Minha Coleção - Google Drive</title></head>
            <body><script>window['_DRIVE_ivd'] = '$escaped';</script></body></html>
        """.trimIndent()

        val parsed = DriveLinkAndHtmlParser.parseDriveFolderPageHtml(html, "1RootFolderId1234567")
        assertTrue(parsed.usedStructuredJson)
        assertEquals("Minha Coleção", parsed.folderTitle)
        assertEquals(5, parsed.items.size)

        val folder = parsed.items.first { it.id == "1SubFolderId12345678" }
        assertEquals(DriveParsedItemKind.FOLDER, folder.kind)
        assertEquals("Cable", folder.name)

        val comicCbr = parsed.items.first { it.id == "1ComicFileId12345678" }
        assertEquals(DriveParsedItemKind.FILE, comicCbr.kind)
        assertEquals("CBR", comicCbr.format)

        val comicNoExt = parsed.items.first { it.id == "1NoExtFileId12345678" }
        assertEquals(DriveParsedItemKind.FILE, comicNoExt.kind)

        val shortcutFolder = parsed.items.first { it.id == "1TargetFolderId12345" }
        assertEquals(DriveParsedItemKind.FOLDER, shortcutFolder.kind)
        assertEquals("Atalho Vingadores", shortcutFolder.name)

        val linkDoc = parsed.items.first { it.id == "1LinksDocId123456789" }
        assertEquals(DriveParsedItemKind.LINK_DOC, linkDoc.kind)
    }

    @Test
    fun driveHtmlParser_parsesEmbeddedFolderViewWithOpenLinksNoExtensionFilesAndDocs() {
        val html = """
            <html><head><title>HQs Marvel - Google Drive</title></head><body>
              <div id="entry-1FolderSubId12345678" class="flip-entry">
                <a href="https://drive.google.com/drive/u/0/folders/1FolderSubId12345678?resourcekey=0-Rk99&amp;usp=drive_web">
                  <div class="flip-entry-title">X-Men</div>
                </a>
              </div>
              <div class="flip-entry" id="entry-1FileNoExtId12345678">
                <a href="https://drive.google.com/file/d/1FileNoExtId12345678/view?usp=drive_web">
                  <img src="https://ssl.gstatic.com/docs/doclist/images/icon_10_pdf_list.png" />
                  <div class="flip-entry-title">01</div>
                </a>
              </div>
              <div class="flip-entry" id="entry-1ShortcutOpen1234567">
                <a href="https://drive.google.com/open?id=1ShortcutOpen1234567">
                  <div class="flip-entry-title">Link Pasta DC</div>
                </a>
              </div>
              <div class="flip-entry" id="entry-1LinksTxtFile1234567">
                <a href="https://drive.google.com/file/d/1LinksTxtFile1234567/view">
                  <div class="flip-entry-title">links_hqs.txt</div>
                </a>
              </div>
            </body></html>
        """.trimIndent()

        val parsed = DriveLinkAndHtmlParser.parseEmbeddedFolderViewHtml(html, "1RootFolderId1234567")
        assertEquals("HQs Marvel", parsed.folderTitle)
        assertEquals(4, parsed.items.size)

        val subFolder = parsed.items.first { it.id == "1FolderSubId12345678" }
        assertEquals(DriveParsedItemKind.FOLDER, subFolder.kind)
        assertEquals("0-Rk99", subFolder.resourceKey)

        val pdfNoExt = parsed.items.first { it.id == "1FileNoExtId12345678" }
        assertEquals(DriveParsedItemKind.FILE, pdfNoExt.kind)
        assertEquals("PDF", pdfNoExt.format)

        val openShortcut = parsed.items.first { it.id == "1ShortcutOpen1234567" }
        assertEquals(DriveParsedItemKind.UNKNOWN_DRIVE_ID, openShortcut.kind)

        val txtLinks = parsed.items.first { it.id == "1LinksTxtFile1234567" }
        assertEquals(DriveParsedItemKind.LINK_TEXT_FILE, txtLinks.kind)
    }

    @Test
    fun nestedFolderPathSegments_preservesAllHierarchyLevelsAndStripsVirtualRoots() {
        assertEquals(
            listOf("Marvel", "Individual", "Homem-Aranha"),
            ComicMetadataParser.extractFolderPathSegments("Marvel / Individual / Homem-Aranha")
        )
        assertEquals(
            listOf("Marvel", "Individual", "Cable"),
            ComicMetadataParser.extractFolderPathSegments("Compartilhados comigo / Marvel / Individual / Cable")
        )
        assertEquals(
            listOf("DC", "Batman", "Clássicos"),
            ComicMetadataParser.extractFolderPathSegments("Meu Drive / DC / Batman / Clássicos")
        )
        assertEquals(
            listOf("Watchmen"),
            ComicMetadataParser.extractFolderPathSegments("Pasta do Drive", fallbackSeries = "Watchmen")
        )
    }

    @Test
    fun folderTreeBuilder_preservesArbitraryNestedDriveHierarchyAndSortsIssues() {
        val spidey2 = ComicEntity(
            id = 1L,
            title = "Homem-Aranha 02",
            seriesName = "Homem-Aranha",
            volumeNumber = 2,
            format = "CBZ",
            filePath = "",
            folderPath = "Marvel / Individual / Homem-Aranha"
        )
        val spidey1 = ComicEntity(
            id = 2L,
            title = "Homem-Aranha 01",
            seriesName = "Homem-Aranha",
            volumeNumber = 1,
            format = "CBZ",
            filePath = "",
            folderPath = "marvel / individual / homem-aranha"
        )
        val civilWar = ComicEntity(
            id = 3L,
            title = "Guerra Civil #01",
            seriesName = "Guerra Civil",
            volumeNumber = 1,
            format = "CBR",
            filePath = "",
            folderPath = "Marvel / Grandes Eventos / Guerra Civil"
        )
        val marvelSpecial = ComicEntity(
            id = 4L,
            title = "Marvel Especial #01",
            seriesName = "Marvel",
            volumeNumber = 1,
            format = "PDF",
            filePath = "",
            folderPath = "Marvel"
        )

        val roots = LibraryViewModel.buildFolderTree(
            comics = listOf(spidey2, spidey1, civilWar, marvelSpecial),
            sort = LibrarySort.TITLE
        )

        assertEquals(1, roots.size)
        val marvel = roots.first()
        assertEquals("Marvel", marvel.name)
        assertEquals(4, marvel.totalCount)
        assertEquals(1, marvel.directComics.size)
        assertEquals(2, marvel.subfolders.size)

        val individual = marvel.subfolders.first { it.name == "Individual" }
        assertEquals(listOf("Marvel", "Individual"), individual.pathSegments)
        assertEquals(1, individual.subfolders.size)

        val spideyFolder = individual.subfolders.first()
        assertEquals("Homem-Aranha", spideyFolder.name)
        assertEquals(listOf("Marvel", "Individual", "Homem-Aranha"), spideyFolder.pathSegments)
        assertEquals(listOf(2L, 1L), spideyFolder.directComics.map { it.id })

        val resolved = LibraryViewModel.resolveFolderNodeByPath(roots, listOf("marvel", "INDIVIDUAL", "homem-aranha"))
        assertEquals(spideyFolder.fullPathKey, resolved?.fullPathKey)
    }

    @Test
    fun driveDownloadHelpers_extractFileIdsAndVirusScanConfirmUrlCorrectly() {
        assertEquals(
            "1AbCdEfGhIjKlMnOpQrStUv",
            DriveLinkAndHtmlParser.extractAnyDriveFileId(
                "https://www.googleapis.com/drive/v3/files/1AbCdEfGhIjKlMnOpQrStUv?alt=media&supportsAllDrives=true"
            )
        )
        assertEquals(
            "1ZyXwVuTsRqPoNmLkJiHgFe",
            DriveLinkAndHtmlParser.extractAnyDriveFileId(
                "https://drive.usercontent.google.com/download?id=1ZyXwVuTsRqPoNmLkJiHgFe&export=download&confirm=t"
            )
        )
        assertEquals(
            "1FileIdAbCdEfGhIjKlMnOp",
            DriveLinkAndHtmlParser.extractAnyDriveFileId(
                "https://drive.google.com/file/d/1FileIdAbCdEfGhIjKlMnOp/view?usp=sharing"
            )
        )

        val virusWarningHtml = """
            <html><body>
              <form id="download-form" action="https://drive.usercontent.google.com/download" method="get">
                <input type="hidden" name="id" value="1LargeCbrId1234567890" />
                <input type="hidden" name="export" value="download" />
                <input type="hidden" name="confirm" value="t" />
                <input type="hidden" name="uuid" value="abcd-1234-efgh" />
                <input type="submit" value="Download anyway" />
              </form>
            </body></html>
        """.trimIndent()
        val confirmUrl = DriveLinkAndHtmlParser.extractDriveVirusScanConfirmUrl(
            html = virusWarningHtml,
            fallbackFileId = "1LargeCbrId1234567890"
        )
        assertTrue(confirmUrl != null && confirmUrl.startsWith("https://drive.usercontent.google.com/download?"))
        assertTrue(confirmUrl!!.contains("id=1LargeCbrId1234567890"))
        assertTrue(confirmUrl.contains("confirm=t"))
        assertTrue(confirmUrl.contains("uuid=abcd-1234-efgh"))

        val loginHtml = "<html><head><title>Sign in - Google Accounts</title></head><body><form action=\"https://accounts.google.com/ServiceLogin\"></form></body></html>"
        assertNull(
            DriveLinkAndHtmlParser.extractDriveVirusScanConfirmUrl(
                html = loginHtml,
                fallbackFileId = "1LargeCbrId1234567890"
            )
        )

        val streamer = com.example.data.archive.OnlineCbzStreamer()
        val normalizedApi = streamer.normalizeDirectDownloadUrl(
            rawUrl = "https://www.googleapis.com/drive/v3/files/1AbCdEfGhIjKlMnOpQrStUv?alt=media",
            authHeader = "Bearer fake_token"
        )
        assertTrue(normalizedApi.contains("supportsAllDrives=true"))

        val normalizedShare = streamer.normalizeDirectDownloadUrl(
            rawUrl = "https://drive.google.com/file/d/1AbCdEfGhIjKlMnOpQrStUv/view?resourcekey=0-Rk99&usp=sharing",
            authHeader = null
        )
        assertTrue(normalizedShare.contains("drive.usercontent.google.com/download"))
        assertTrue(normalizedShare.contains("resourcekey=0-Rk99"))
    }

    @Test
    fun savedSessionFolderPath_andFastFolderTreeAggregates_workCorrectly() {
        val path = listOf("Marvel", "Individual", "Homem-Aranha")
        val serialized = ReaderPreferences.serializeFolderPath(path)
        assertEquals(path, ReaderPreferences.deserializeFolderPath(serialized))
        assertEquals(emptyList<String>(), ReaderPreferences.deserializeFolderPath(""))

        val olderComic = ComicEntity(
            id = 101L,
            title = "Batman 01",
            seriesName = "Batman",
            volumeNumber = 1,
            format = "CBZ",
            filePath = "",
            folderPath = "DC / Batman",
            addedAt = 1_000L
        )
        val newerComic = ComicEntity(
            id = 202L,
            title = "Homem-Aranha 01",
            seriesName = "Homem-Aranha",
            volumeNumber = 1,
            format = "CBZ",
            filePath = "",
            folderPath = "Marvel / Individual / Homem-Aranha",
            addedAt = 5_000L,
            lastReadAt = 9_000L
        )

        val sortedRoots = LibraryViewModel.buildFolderTree(
            comics = listOf(olderComic, newerComic),
            sort = LibrarySort.RECENT
        )
        assertEquals(2, sortedRoots.size)
        // Folders are always organized alphabetically (DC before Marvel) while preserving latestTimestamp metadata
        assertEquals("DC", sortedRoots[0].name)
        assertEquals(1_000L, sortedRoots[0].latestTimestamp)
        assertEquals(listOf(101L), sortedRoots[0].allComicIds)
        assertEquals("Marvel", sortedRoots[1].name)
        assertEquals(9_000L, sortedRoots[1].latestTimestamp)
        assertEquals(listOf(202L), sortedRoots[1].allComicIds)
    }

    @Test
    fun lastSectionSnapshotStore_gzipRoundTrip_andInitialUiStateRestore() {
        val visibleComic = ComicEntity(
            id = 55L,
            title = "Homem-Aranha 01",
            seriesName = "Homem-Aranha",
            volumeNumber = 1,
            format = "CBZ",
            filePath = "/tmp/spidey01.cbz",
            isDownloaded = true,
            isHidden = false,
            folderPath = "Marvel / Individual / Homem-Aranha",
            addedAt = 10_000L,
            lastReadAt = 20_000L,
            currentPage = 4,
            totalPages = 22
        )
        val snapshot = LastSectionSnapshot(
            version = LastSectionSnapshot.SNAPSHOT_VERSION,
            savedAtMs = 99_999L,
            lastActiveTabRoute = "library",
            darkTheme = false,
            libraryFilter = LibraryFilter.OFFLINE.name,
            librarySort = LibrarySort.TITLE.name,
            groupBySeries = true,
            viewMode = LibraryViewMode.LIST.name,
            folderPath = listOf("Marvel", "Individual"),
            hasHiddenPassword = true,
            continueReadingComicId = 55L,
            comics = listOf(SnapshotComicItem.fromComicEntity(visibleComic))
        )

        val compressed = LastSectionSnapshotStore.serializeSnapshotToBytes(snapshot)
        assertTrue(compressed.isNotEmpty())

        val restored = LastSectionSnapshotStore.deserializeSnapshotFromBytes(compressed)
        assertEquals(snapshot.libraryFilter, restored?.libraryFilter)
        assertEquals(snapshot.folderPath, restored?.folderPath)
        assertEquals(1, restored?.comics?.size)
        assertNull(LastSectionSnapshotStore.deserializeSnapshotFromBytes(byteArrayOf(1, 2, 3, 4)))

        val initialState = LibraryViewModel.buildInitialUiState(restored)
        assertTrue(initialState.isLibraryLoaded)
        assertEquals(LibraryFilter.OFFLINE, initialState.filter)
        assertEquals(LibrarySort.TITLE, initialState.sort)
        assertEquals(LibraryViewMode.LIST, initialState.viewMode)
        assertEquals(listOf("Marvel", "Individual"), initialState.currentFolderPath)
        assertEquals("Individual", initialState.activeFolderNode?.name)
        assertEquals(55L, initialState.continueReadingComic?.id)
        assertTrue(initialState.hiddenComics.isEmpty())
    }

    @Test
    fun hiddenComicsTree_preservesFullFolderHierarchy() {
        val hiddenA = ComicEntity(
            id = 11L,
            title = "Homem-Aranha #01",
            seriesName = "Homem-Aranha",
            volumeNumber = 1,
            format = "CBZ",
            filePath = "",
            isHidden = true,
            folderPath = "Marvel / Individual / Homem-Aranha"
        )
        val hiddenB = ComicEntity(
            id = 12L,
            title = "X-Men #01",
            seriesName = "X-Men",
            volumeNumber = 1,
            format = "CBR",
            filePath = "",
            isHidden = true,
            folderPath = "Marvel / Equipes / X-Men"
        )

        val hiddenRoots = LibraryViewModel.buildFolderTree(
            comics = listOf(hiddenA, hiddenB),
            sort = LibrarySort.TITLE
        )
        assertEquals(1, hiddenRoots.size)
        val marvelHidden = hiddenRoots.first()
        assertEquals("Marvel", marvelHidden.name)
        assertEquals(listOf(12L, 11L), marvelHidden.allComicIds)
        assertEquals(2, marvelHidden.subfolders.size)

        val deepNode = LibraryViewModel.resolveFolderNodeByPath(
            roots = hiddenRoots,
            path = listOf("Marvel", "Individual", "Homem-Aranha")
        )
        assertEquals("Homem-Aranha", deepNode?.name)
        assertEquals(listOf(11L), deepNode?.allComicIds)
    }

    @Test
    fun builtInRepositories_includesAllRequestedPlatformsAndGatesAdultMangaHere() {
        val publicSources = BuiltInRepositories.officialAndOpenSources
        val publicIds = publicSources.map { it.id }.toSet()
        val expectedPublicIds = setOf(
            "internet_archive",
            "digital_comic_museum",
            "mec_livros",
            "biblioteca_quintana",
            "digital_comics",
            "comikey_brasil",
            "webtoon",
            "tapas",
            "globalcomix",
            "comixology",
            "marvel_unlimited",
            "dc_universe_infinite",
            "readcomiconline",
            "gibiverso",
            "manga_livre",
            "mangatoon",
            "mangaplus",
            "batoto",
            "mangafox",
            "mangapark",
            "mangakakalot",
            "mangareader",
            "otakusmash",
            "mangdoom",
            "social_comics",
            "funktoon",
            "fliptru"
        )
        assertTrue(publicIds.containsAll(expectedPublicIds))
        assertFalse("mangahere_adult" in publicIds)

        val adultIds = BuiltInRepositories.adultAndHentaiSources.map { it.id }.toSet()
        assertTrue("mangahere_adult" in adultIds)

        (publicSources + BuiltInRepositories.adultAndHentaiSources).forEach { source ->
            assertTrue("Unsafe URL in ${source.id}", NetworkModule.isSafeHttpsUrl(source.baseUrl))
        }
    }

    @Test
    fun driveHtmlParser_mergesDriveIvdAndAfInitDataCallbackWithoutTruncation() {
        val html = """
            <html><head><title>Colecao Completa - Google Drive</title><script>
            window['_DRIVE_ivd'] = '[[["1FolderA1234567890123",["1RootFolderId1234567"],"Pasta Alfa","application/vnd.google-apps.folder"],["1FileIvd123456789012",["1RootFolderId1234567"],"Batman 01.cbz","application/x-cbz"]]]';
            AF_initDataCallback({key: 'ds:0', data: [[[["1FileAf1234567890123",["1RootFolderId1234567"],"Superman 02.cbr","application/x-cbr"]]]]});
            </script></head><body></body></html>
        """.trimIndent()
        val parsed = DriveLinkAndHtmlParser.parseDriveFolderPageHtml(html, "1RootFolderId1234567")
        assertTrue(parsed.items.any { it.id == "1FolderA1234567890123" && it.kind == DriveParsedItemKind.FOLDER })
        assertTrue(parsed.items.any { it.id == "1FileIvd123456789012" && it.kind == DriveParsedItemKind.FILE })
        assertTrue(parsed.items.any { it.id == "1FileAf1234567890123" && it.kind == DriveParsedItemKind.FILE })
    }

    @Test
    fun curatedReadingTrails_resolvesPortugueseAndEnglishSagasAndProvidesCompleteCatalog() {
        assertTrue(CuratedReadingTrails.all.size >= 15)
        CuratedReadingTrails.all.forEach { trail ->
            assertTrue("Trail ${trail.title} should have steps", trail.steps.size >= 4)
            assertTrue("Trail ${trail.title} should have summary", trail.summary.isNotBlank())
        }

        assertEquals("Guerras Secretas (2015)", CuratedReadingTrails.findCuratedTrail("Guerras Secretas Marvel")?.title)
        assertEquals("Guerras Secretas (2015)", CuratedReadingTrails.findCuratedTrail("Secret Wars")?.title)
        assertEquals("Guerra Civil", CuratedReadingTrails.findCuratedTrail("Civil War")?.title)
        assertEquals("Ponto de Ignição (Flashpoint)", CuratedReadingTrails.findCuratedTrail("Flashpoint DC")?.title)
        assertEquals("Sandman (Neil Gaiman)", CuratedReadingTrails.findCuratedTrail("sandman")?.title)
        assertNull(CuratedReadingTrails.findCuratedTrail("Uma Saga Inventada Que Nao Existe 9999"))
    }

    @Test
    fun userComicSearchIndex_matchesTrailStepsFastAndCountsOwnedIssues() {
        val ownedOffline = ComicEntity(
            id = 101L,
            title = "Guerra Civil #1",
            seriesName = "Guerra Civil",
            volumeNumber = 1,
            format = "CBZ",
            filePath = "/storage/guerra_civil_1.cbz",
            isDownloaded = true,
            folderPath = "Marvel / Eventos / Guerra Civil"
        )
        val ownedCloud = ComicEntity(
            id = 102L,
            title = "Guerra Civil #2",
            seriesName = "Guerra Civil",
            volumeNumber = 2,
            format = "CBR",
            filePath = "",
            isDownloaded = false,
            remoteUrl = "https://example.com/gc2.cbr",
            folderPath = "Marvel / Eventos / Guerra Civil"
        )
        val unrelated = ComicEntity(
            id = 103L,
            title = "Turma da Mônica #10",
            seriesName = "Turma da Mônica",
            volumeNumber = 10,
            format = "PDF",
            filePath = "",
            isDownloaded = false,
            folderPath = "Nacionais / Turma da Mônica"
        )

        val index = UserComicSearchIndex(listOf(ownedCloud, ownedOffline, unrelated))
        val civilWar = CuratedReadingTrails.findCuratedTrail("Guerra Civil")!!

        assertEquals(101L, index.findMatch("Guerra Civil #1", civilWar.title)?.id)
        assertEquals(102L, index.findMatch("Guerra Civil #2", civilWar.title)?.id)
        assertTrue(index.countMatchingSteps(civilWar) >= 2)
    }

    @Test
    fun trailDiscoveryRepository_buildsAutoShelfTrailsSortedAndExcludesHidden() {
        val dummyDao = object : ReadingTrailDao {
            override fun observeAllTrailsWithSteps(): Flow<List<ReadingTrailWithSteps>> = flowOf(emptyList())
            override fun observeTrailById(trailId: Long): Flow<ReadingTrailWithSteps?> = flowOf(null)
            override suspend fun insertTrail(trail: ReadingTrailEntity): Long = 1L
            override suspend fun insertSteps(steps: List<ReadingTrailStepEntity>) = Unit
            override suspend fun updateStepReadStatus(stepId: Long, isRead: Boolean) = Unit
            override suspend fun linkComicToStep(stepId: Long, comicId: Long?) = Unit
            override suspend fun touchTrail(trailId: Long, timestamp: Long) = Unit
            override suspend fun deleteTrailById(trailId: Long) = Unit
            override suspend fun findStepByLinkedComicId(comicId: Long): ReadingTrailStepEntity? = null
            override suspend fun findNextStepInTrail(trailId: Long, afterOrder: Int): ReadingTrailStepEntity? = null
        }
        val repo = TrailDiscoveryRepository(dummyDao, DiscoveryRepository())

        val comics = listOf(
            ComicEntity(id = 1L, title = "X-Men #03", seriesName = "X-Men", volumeNumber = 3, format = "CBZ", filePath = "", folderPath = "Marvel / X-Men"),
            ComicEntity(id = 2L, title = "X-Men #01", seriesName = "X-Men", volumeNumber = 1, format = "CBZ", filePath = "", folderPath = "Marvel / X-Men"),
            ComicEntity(id = 3L, title = "X-Men #02", seriesName = "X-Men", volumeNumber = 2, format = "CBZ", filePath = "", folderPath = "Marvel / X-Men"),
            ComicEntity(id = 4L, title = "Solo Único #01", seriesName = "Solo Único", volumeNumber = 1, format = "PDF", filePath = "", folderPath = "Solo Único"),
            ComicEntity(id = 5L, title = "Oculto #01", seriesName = "Segredo", volumeNumber = 1, format = "CBZ", filePath = "", folderPath = "Segredo", isHidden = true),
            ComicEntity(id = 6L, title = "Oculto #02", seriesName = "Segredo", volumeNumber = 2, format = "CBZ", filePath = "", folderPath = "Segredo", isHidden = true)
        )

        val shelfTrails = repo.buildAutoShelfTrails(comics)
        assertEquals(1, shelfTrails.size)
        val xmen = shelfTrails.first()
        assertEquals("X-Men", xmen.title)
        assertEquals(listOf(2L, 3L, 1L), xmen.steps.map { it.matchedOfflineComicId })
    }

    @Test
    fun largeLibrary_6000ComicsAnd1400Folders_buildsFastAndCapsCompactSnapshot() {
        val publishers = listOf("Marvel", "DC", "Image", "Dark Horse", "Vertigo")
        val comics = (1..6000).map { idx ->
            val pub = publishers[idx % publishers.size]
            val seriesIdx = idx % 1400
            val issueNum = (idx / 1400) + 1
            ComicEntity(
                id = idx.toLong(),
                title = "Serie $seriesIdx #$issueNum",
                seriesName = "Serie $seriesIdx",
                volumeNumber = issueNum,
                format = "CBZ",
                filePath = if (idx <= 25) "/tmp/offline_$idx.cbz" else "",
                isDownloaded = idx <= 25,
                folderPath = "HQs / $pub / Grupo ${seriesIdx % 40} / Serie $seriesIdx",
                addedAt = idx.toLong()
            )
        }

        val startTreeMs = System.currentTimeMillis()
        val roots = LibraryViewModel.buildFolderTree(comics, LibrarySort.RECENT)
        val treeElapsedMs = System.currentTimeMillis() - startTreeMs

        assertEquals(1, roots.size)
        val hqsRoot = roots.first()
        assertEquals(6000, hqsRoot.totalCount)
        assertEquals(25, hqsRoot.offlineCount)
        assertEquals(5975, hqsRoot.cloudCount)
        assertFalse(hqsRoot.isFullySelectedIn(setOf(1L, 2L)))
        assertTrue("Folder tree for 6,000 comics took too long: ${treeElapsedMs}ms", treeElapsedMs < 2500L)

        val compact = LastSectionSnapshotStore.selectCompactSnapshotComics(
            allComics = comics,
            prioritizedComics = listOf(comics.first(), comics.last()),
            continueReadingComic = comics[10]
        )
        assertEquals(LastSectionSnapshot.MAX_SNAPSHOT_COMICS, compact.size)
        assertTrue(compact.any { it.id == 11L })
        assertTrue(compact.count { it.isDownloaded } == 25)

        val startIndexMs = System.currentTimeMillis()
        val searchIndex = UserComicSearchIndex(comics)
        CuratedReadingTrails.all.forEach { trail -> searchIndex.countMatchingSteps(trail) }
        val indexElapsedMs = System.currentTimeMillis() - startIndexMs
        assertTrue("Curated trail matching over 6,000 comics took too long: ${indexElapsedMs}ms", indexElapsedMs < 2000L)
    }

    @Test
    fun driveVirusScanAndErrorClassification_handlesUcLinkAndNeverMasks403With404() {
        val ucHtml = """
            <html><body>
            <a id="uc-download-link" class="goog-inline-block" href="/uc?export=download&amp;confirm=9iAA&amp;id=1AbCdEfGhIjKlMnOpQr">Download anyway</a>
            </body></html>
        """.trimIndent()
        val confirmUrl = DriveLinkAndHtmlParser.extractDriveVirusScanConfirmUrl(ucHtml, "1AbCdEfGhIjKlMnOpQr")
        assertEquals(
            "https://drive.google.com/uc?export=download&confirm=9iAA&id=1AbCdEfGhIjKlMnOpQr",
            confirmUrl
        )

        // Private file failed Auth API with 403 and public fallback returned 404 -> MUST report 403 permission guidance!
        val authMaskedMsg = DriveLinkAndHtmlParser.classifyDriveDownloadError(
            authHttpCode = 403,
            publicHttpCode = 404,
            preferDriveAuth = true,
            hadDriveToken = true,
            accountEmail = "leitor@gmail.com"
        )
        assertTrue(authMaskedMsg.contains("403"))
        assertTrue(authMaskedMsg.contains("leitor@gmail.com"))

        // Private file with NO Drive token on second device -> MUST tell user to connect Drive, NOT false 404!
        val missingTokenMsg = DriveLinkAndHtmlParser.classifyDriveDownloadError(
            authHttpCode = null,
            publicHttpCode = 404,
            preferDriveAuth = true,
            hadDriveToken = false,
            accountEmail = "leitor@gmail.com"
        )
        assertTrue(missingTokenMsg.contains("Conecte sua conta Google Drive"))
        assertFalse(missingTokenMsg.contains("HTTP 404"))

        // Genuine deleted file (404 on BOTH authenticated API with valid token AND public endpoint) -> report 404
        val true404Msg = DriveLinkAndHtmlParser.classifyDriveDownloadError(
            authHttpCode = 404,
            publicHttpCode = 404,
            preferDriveAuth = true,
            hadDriveToken = true,
            accountEmail = null
        )
        assertTrue(true404Msg.contains("HTTP 404"))
    }

    @Test
    fun hiddenPrivacyRules_isolateContinueReadingSnapshotsAndPrivateDownloadLabels() {
        val publicOlder = ComicEntity(
            id = 10L,
            title = "Batman #01",
            seriesName = "Batman",
            format = "CBZ",
            filePath = "/tmp/batman1.cbz",
            isDownloaded = true,
            isHidden = false,
            currentPage = 8,
            totalPages = 24,
            lastReadAt = 1_000L,
            isCompleted = false
        )
        val publicCompletedNewer = ComicEntity(
            id = 11L,
            title = "Batman #02",
            seriesName = "Batman",
            format = "CBZ",
            filePath = "/tmp/batman2.cbz",
            isDownloaded = true,
            isHidden = false,
            currentPage = 23,
            totalPages = 24,
            lastReadAt = 2_000L,
            isCompleted = true
        )
        val hiddenNewest = ComicEntity(
            id = 20L,
            title = "Segredo #01",
            seriesName = "Segredo",
            format = "CBZ",
            filePath = "/tmp/segredo1.cbz",
            isDownloaded = true,
            isHidden = true,
            currentPage = 12,
            totalPages = 30,
            lastReadAt = 9_999L,
            isCompleted = false
        )
        val hiddenOlder = ComicEntity(
            id = 21L,
            title = "Segredo #02",
            seriesName = "Segredo",
            format = "CBZ",
            filePath = "/tmp/segredo2.cbz",
            isDownloaded = true,
            isHidden = true,
            currentPage = 29,
            totalPages = 30,
            lastReadAt = 5_000L,
            isCompleted = true
        )

        // Public continue-reading MUST ignore hiddenNewest even though its timestamp is highest
        val publicContinue = LibraryViewModel.selectPublicContinueReadingComic(
            visibleComics = listOf(publicOlder, publicCompletedNewer, hiddenNewest)
        )
        assertEquals(publicOlder.id, publicContinue?.id)

        // If publicOlder is also hidden, public continue-reading falls back to latest read non-hidden comic
        val publicContinueAfterHide = LibraryViewModel.selectPublicContinueReadingComic(
            visibleComics = listOf(publicOlder.copy(isHidden = true), publicCompletedNewer, hiddenNewest)
        )
        assertEquals(publicCompletedNewer.id, publicContinueAfterHide?.id)

        // Hidden vault continue-reading ONLY selects from hidden comics
        val hiddenContinue = LibraryViewModel.selectHiddenContinueReadingComic(
            hiddenComics = listOf(publicOlder, hiddenOlder, hiddenNewest)
        )
        assertEquals(hiddenNewest.id, hiddenContinue?.id)

        // Offline snapshot MUST NEVER include any hidden comic even if passed in prioritized/continueReading
        val snapItems = LastSectionSnapshotStore.selectCompactSnapshotComics(
            allComics = listOf(publicOlder, publicCompletedNewer, hiddenNewest, hiddenOlder),
            prioritizedComics = listOf(hiddenNewest, publicOlder),
            continueReadingComic = hiddenNewest
        )
        assertEquals(2, snapItems.size)
        assertTrue(snapItems.none { it.id == hiddenNewest.id || it.id == hiddenOlder.id })

        // Private background download task MUST NOT expose comic title in its label
        val privateTask = com.example.data.service.BackgroundImportTask.DownloadOrUnpackCloudComic(
            comicId = hiddenNewest.id,
            comicTitle = hiddenNewest.title,
            openWhenReady = false,
            isPrivate = true
        )
        assertFalse(privateTask.label.contains("Segredo"))
    }

    @Test
    fun downloadHistoryManager_tracksStatesSupportsRetryAndPurgesHiddenComicsImmediately() {
        DownloadHistoryManager.clearAllForTest()

        // Track active -> completed public comic
        DownloadHistoryManager.recordInProgress(
            id = "cloud_dl_501",
            title = "Batman #01",
            sourceLabel = "Google Drive",
            progress = 0.45f,
            statusText = "Baixando 45%",
            comicId = 501L,
            retryKind = DownloadRetryKind.CLOUD_COMIC
        )
        assertEquals(1, DownloadHistoryManager.records.value.size)
        assertEquals(DownloadRecordStatus.IN_PROGRESS, DownloadHistoryManager.records.value.first().status)

        DownloadHistoryManager.recordCompleted(
            id = "cloud_dl_501",
            title = "Batman #01",
            sourceLabel = "Google Drive",
            detail = "Salvo offline",
            comicId = 501L
        )
        assertEquals(DownloadRecordStatus.COMPLETED, DownloadHistoryManager.records.value.first().status)

        // Track failed comic with retry support
        DownloadHistoryManager.recordFailed(
            id = "direct_999",
            title = "Sandman #01",
            sourceLabel = "Link Direto",
            errorMessage = "Timeout",
            comicId = 502L,
            retryKind = DownloadRetryKind.DIRECT_URL,
            retryUrl = "https://example.com/sandman01.cbz"
        )
        val failed = DownloadHistoryManager.records.value.first { it.id == "direct_999" }
        assertEquals(DownloadRecordStatus.FAILED, failed.status)
        assertTrue(failed.canRetry)

        // Private hidden comic MUST NEVER be recorded in DownloadHistoryManager
        DownloadHistoryManager.recordInProgress(
            id = "cloud_dl_777",
            title = "HQ Oculta Secreta",
            sourceLabel = "Google Drive",
            progress = 0.5f,
            statusText = "Baixando",
            comicId = 777L,
            isPrivate = true
        )
        assertTrue(DownloadHistoryManager.records.value.none { it.comicId == 777L })

        // Locking comic 501 into hidden vault MUST immediately purge all traces from Downloads
        DownloadHistoryManager.purgeHiddenComics(hiddenComicIds = setOf(501L))
        assertTrue(DownloadHistoryManager.records.value.none { it.comicId == 501L })
        assertEquals(1, DownloadHistoryManager.records.value.size)
        assertEquals("direct_999", DownloadHistoryManager.records.value.first().id)

        DownloadHistoryManager.clearAllForTest()
    }

    @Test
    fun discoverFiltersAndLosslessEconomyMode_buildRichAdultQueriesAndDownscaleOnlyCovers() {
        val parodyFilters = DiscoverSearchFilters(
            adultCategory = AdultCategory.ANIMATED_PARODY,
            language = DiscoverLanguageFilter.PT_BR,
            theme = DiscoverThemeFilter.COMEDY_PARODY,
            onlyCompletedStories = true,
            lowBandwidthMode = true
        )
        val webQuery = parodyFilters.buildWebSearchQuery("", isAdultMode = true)
        assertTrue(webQuery.contains("simpsons"))
        assertTrue(webQuery.contains("futurama"))
        assertTrue(webQuery.contains("portuguese"))
        assertTrue(webQuery.contains("complete"))

        val brHumorFilters = DiscoverSearchFilters(
            adultCategory = AdultCategory.BRAZILIAN_HUMOR,
            language = DiscoverLanguageFilter.PT_BR,
            theme = DiscoverThemeFilter.LESBIAN_YURI,
            onlyCompletedStories = true
        )
        val brQuery = brHumorFilters.buildWebSearchQuery("", isAdultMode = true)
        assertTrue(brQuery.contains("tufos"))
        assertTrue(brQuery.contains("lesbian"))
        assertTrue(brQuery.contains("complete"))

        val repo = DiscoveryRepository()
        val ecoCover = repo.buildMangaDexCoverUrl("manga-1", "cover.jpg", lowBandwidthCovers = true)
        val stdCover = repo.buildMangaDexCoverUrl("manga-1", "cover.jpg", lowBandwidthCovers = false)
        assertTrue(ecoCover.endsWith(".256.jpg"))
        assertTrue(stdCover.endsWith(".512.jpg"))
        assertTrue(BuiltInRepositories.adultAndHentaiSources.size >= 12)
    }

    @Test
    fun optimisticHideAndDeleteOverrides_removeAndFlipComicsImmediately() {
        val c1 = ComicEntity(id = 1L, title = "Batman #01", seriesName = "Batman", format = "CBZ", filePath = "", isHidden = false)
        val c2 = ComicEntity(id = 2L, title = "Sandman #01", seriesName = "Sandman", format = "CBZ", filePath = "", isHidden = false)
        val c3 = ComicEntity(id = 3L, title = "Secreta #01", seriesName = "Secreta", format = "CBZ", filePath = "", isHidden = true)

        val result = LibraryViewModel.applyOptimisticOverrides(
            rawComics = listOf(c1, c2, c3),
            deletedIds = setOf(1L),
            hiddenOverrides = mapOf(2L to true, 3L to false)
        )

        assertEquals(2, result.size)
        assertTrue(result.none { it.id == 1L })
        assertTrue(result.first { it.id == 2L }.isHidden)
        assertFalse(result.first { it.id == 3L }.isHidden)
    }

    @Test
    fun adultFilters_neverLeakIntoGeneralDiscoverQueries() {
        val filtersWithAdultSelections = DiscoverSearchFilters(
            adultCategory = AdultCategory.BRAZILIAN_HUMOR,
            language = DiscoverLanguageFilter.PT_BR,
            theme = DiscoverThemeFilter.LESBIAN_YURI,
            onlyCompletedStories = true
        )
        val generalQuery = filtersWithAdultSelections.buildWebSearchQuery("Batman", isAdultMode = false)
        assertFalse(generalQuery.contains("lesbian", ignoreCase = true))
        assertFalse(generalQuery.contains("yuri", ignoreCase = true))
        assertFalse(generalQuery.contains("tufos", ignoreCase = true))
        assertTrue(generalQuery.contains("Batman"))
        assertTrue(generalQuery.contains("portugues"))

        val adultQuery = filtersWithAdultSelections.buildWebSearchQuery("", isAdultMode = true)
        assertTrue(adultQuery.contains("lesbian", ignoreCase = true))
        assertTrue(adultQuery.contains("tufos", ignoreCase = true))
    }

    @Test
    fun hiddenVaultGuard_neverRevealsLockedComicOnStaleCloudSync() {
        val guard = com.example.data.local.HiddenVaultGuard
        // Locally locked item MUST stay hidden even if Firestore sends stale hidden=false or null
        assertTrue(guard.resolveMergedHiddenState(lockedLocally = true, explicitlyUnhiddenRecently = false, localIsHidden = false, cloudHidden = false))
        assertTrue(guard.resolveMergedHiddenState(lockedLocally = true, explicitlyUnhiddenRecently = false, localIsHidden = true, cloudHidden = null))
        // Pre-existing hidden Room row MUST stay hidden when stale cloud says false/null
        assertTrue(guard.resolveMergedHiddenState(lockedLocally = false, explicitlyUnhiddenRecently = false, localIsHidden = true, cloudHidden = false))
        assertTrue(guard.resolveMergedHiddenState(lockedLocally = false, explicitlyUnhiddenRecently = false, localIsHidden = true, cloudHidden = null))
        // Explicit user unhide from inside the vault MUST unhide even if stale cloud still says true
        assertFalse(guard.resolveMergedHiddenState(lockedLocally = false, explicitlyUnhiddenRecently = true, localIsHidden = true, cloudHidden = true))
        // Cross-device lock (cloudHidden=true) locks a previously visible local comic
        assertTrue(guard.resolveMergedHiddenState(lockedLocally = false, explicitlyUnhiddenRecently = false, localIsHidden = false, cloudHidden = true))
        // Normal visible comic stays visible
        assertFalse(guard.resolveMergedHiddenState(lockedLocally = false, explicitlyUnhiddenRecently = false, localIsHidden = false, cloudHidden = false))
    }

    @Test
    fun folderTree_alwaysSortsRootAndSubfoldersAlphabeticallyWithAccentsAndNumbers() {
        val comics = listOf(
            ComicEntity(id = 1L, title = "Zagor #01", seriesName = "Zagor", format = "CBZ", filePath = "", folderPath = "Zagor", addedAt = 9_000L),
            ComicEntity(id = 2L, title = "Águia #01", seriesName = "Águia", format = "CBZ", filePath = "", folderPath = "Águia", addedAt = 1_000L),
            ComicEntity(id = 3L, title = "Batman #01", seriesName = "Batman", format = "CBZ", filePath = "", folderPath = "Batman", addedAt = 2_000L),
            ComicEntity(id = 4L, title = "Saga 10 #01", seriesName = "Saga 10", format = "CBZ", filePath = "", folderPath = "Marvel / Saga 10", addedAt = 8_000L),
            ComicEntity(id = 5L, title = "Saga 2 #01", seriesName = "Saga 2", format = "CBZ", filePath = "", folderPath = "Marvel / Saga 2", addedAt = 3_000L),
            ComicEntity(id = 6L, title = "Épico #01", seriesName = "Épico", format = "CBZ", filePath = "", folderPath = "Marvel / Épico", addedAt = 4_000L)
        )

        val roots = LibraryViewModel.buildFolderTree(comics, LibrarySort.RECENT)
        assertEquals(listOf("Águia", "Batman", "Marvel", "Zagor"), roots.map { it.name })

        val marvelSubs = roots.first { it.name == "Marvel" }.subfolders
        assertEquals(listOf("Épico", "Saga 2", "Saga 10"), marvelSubs.map { it.name })
    }

    @Test
    fun homeSearch_matchesAccentsPunctuationAndFallsBackToSimilarTitles() {
        val catalog = listOf(
            ComicEntity(id = 1L, title = "Invencível #01", seriesName = "Invencível", format = "CBZ", filePath = "", folderPath = "Image / Invencível"),
            ComicEntity(id = 2L, title = "Homem-Aranha #12", seriesName = "Homem-Aranha", format = "CBZ", filePath = "", folderPath = "Marvel / Homem-Aranha"),
            ComicEntity(id = 3L, title = "Batman: Ano Um", seriesName = "Batman", format = "CBZ", filePath = "", folderPath = "DC / Batman"),
            ComicEntity(id = 4L, title = "Sandman #01", seriesName = "Sandman", format = "CBZ", filePath = "", folderPath = "Vertigo / Sandman")
        )

        // Accent-insensitive exact match
        val (accentRes, accentSimilar) = LibraryViewModel.searchComicsWithFuzzyFallback(catalog, "invencivel")
        assertFalse(accentSimilar)
        assertEquals(listOf(1L), accentRes.map { it.id })

        // Punctuation-insensitive exact match
        val (punctRes, punctSimilar) = LibraryViewModel.searchComicsWithFuzzyFallback(catalog, "homem aranha")
        assertFalse(punctSimilar)
        assertEquals(listOf(2L), punctRes.map { it.id })

        // Typo triggers similar-title fallback instead of empty screen
        val (typoRes, typoSimilar) = LibraryViewModel.searchComicsWithFuzzyFallback(catalog, "batmam")
        assertTrue(typoSimilar)
        assertEquals(3L, typoRes.firstOrNull()?.id)
    }

    @Test
    fun nextComicInSameFolder_returnsImmediateNextVolumeAndIsolatesHiddenVault() {
        val v1 = ComicEntity(id = 1L, title = "Batman #01", seriesName = "Batman", volumeNumber = 1, format = "CBZ", filePath = "/tmp/b1.cbz", isDownloaded = true, folderPath = "DC / Batman")
        val v2 = ComicEntity(id = 2L, title = "Batman #02", seriesName = "Batman", volumeNumber = 2, format = "CBZ", filePath = "", isDownloaded = false, folderPath = "dc / batman")
        val v3 = ComicEntity(id = 3L, title = "Batman #03", seriesName = "Batman", volumeNumber = 3, format = "CBZ", filePath = "", isDownloaded = false, folderPath = "DC / Batman")
        val hiddenV2 = ComicEntity(id = 99L, title = "Batman #02 Secret", seriesName = "Batman", volumeNumber = 2, format = "CBZ", filePath = "", isDownloaded = false, folderPath = "DC / Batman", isHidden = true)
        val otherFolder = ComicEntity(id = 4L, title = "Superman #01", seriesName = "Superman", volumeNumber = 1, format = "CBZ", filePath = "", isDownloaded = false, folderPath = "DC / Superman")

        val catalog = listOf(v3, otherFolder, hiddenV2, v1, v2)
        assertEquals(2L, com.example.data.repository.ComicRepository.findNextComicInSameFolder(v1, catalog)?.id)
        assertEquals(3L, com.example.data.repository.ComicRepository.findNextComicInSameFolder(v2, catalog)?.id)
        assertNull(com.example.data.repository.ComicRepository.findNextComicInSameFolder(v3, catalog))
        // Hidden comic never suggests public volumes and vice versa
        assertNull(com.example.data.repository.ComicRepository.findNextComicInSameFolder(hiddenV2, catalog))
    }
}
