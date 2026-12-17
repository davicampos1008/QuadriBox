package com.example

import com.example.data.archive.ComicMetadataParser
import org.junit.Assert.*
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
}

