package com.example

import android.content.Context
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.example.data.local.ComicEntity
import com.example.data.local.QuadriBoxDatabase
import com.example.data.local.ReaderPreferences
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class ExampleRobolectricTest {

  @Test
  fun `read string from context`() {
    val context = ApplicationProvider.getApplicationContext<Context>()
    val appName = context.getString(R.string.app_name)
    assertTrue("Expected non-blank app_name", appName.isNotBlank())
    assertEquals("QuadriBox", appName)
  }

  @Test
  fun `offline comic remembers last read page`() = runTest {
    val context = ApplicationProvider.getApplicationContext<Context>()
    val db = Room.inMemoryDatabaseBuilder(context, QuadriBoxDatabase::class.java)
      .allowMainThreadQueries()
      .build()
    try {
      val comicId = db.comicDao().insertComic(
        ComicEntity(
          title = "Guerras Secretas #1",
          seriesName = "Guerras Secretas",
          format = "CBZ",
          filePath = "/tmp/secret_wars_1.cbz",
          totalPages = 32,
          currentPage = 0
        )
      )
      db.comicDao().updateReadingProgress(
        comicId = comicId,
        currentPage = 17,
        totalPages = 32,
        isCompleted = false,
        lastReadAt = 123456789L
      )
      val reloaded = db.comicDao().getComicById(comicId)
      assertEquals(17, reloaded?.currentPage)
    } finally {
      db.close()
    }
  }

  @Test
  fun `online stream remembers last read page in DataStore`() = runTest {
    val context = ApplicationProvider.getApplicationContext<Context>()
    val prefs = ReaderPreferences(context)
    val key = "https://archive.org/download/demo_comic/demo.cbz"
    prefs.saveOnlineStreamPage(key, 24)
    assertEquals(24, prefs.getOnlineStreamPage(key))
  }
}
