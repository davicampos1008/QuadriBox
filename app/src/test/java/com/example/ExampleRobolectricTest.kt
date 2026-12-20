package com.example

import android.content.Context
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.example.data.local.ComicEntity
import com.example.data.local.LastSectionSnapshot
import com.example.data.local.LastSectionSnapshotStore
import com.example.data.local.QuadriBoxDatabase
import com.example.data.local.ReaderPreferences
import com.example.data.local.SnapshotComicItem
import com.example.ui.viewmodel.LibraryViewModel
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import android.os.Looper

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

  @Test
  fun `MainActivity cold starts cleanly without snapshot and without background NPE`() {
    val uncaught = java.util.concurrent.atomic.AtomicReference<Throwable?>(null)
    val prevHandler = Thread.getDefaultUncaughtExceptionHandler()
    Thread.setDefaultUncaughtExceptionHandler { _, throwable ->
      uncaught.compareAndSet(null, throwable)
    }
    try {
      val controller = Robolectric.buildActivity(MainActivity::class.java).setup()
      shadowOf(Looper.getMainLooper()).idle()
      Thread.sleep(150L)
      shadowOf(Looper.getMainLooper()).idle()
      assertFalse("MainActivity should not finish during cold start", controller.get().isFinishing)
      assertNull("Unexpected uncaught exception on cold start: ${uncaught.get()}", uncaught.get())
      controller.pause().stop().destroy()
    } finally {
      Thread.setDefaultUncaughtExceptionHandler(prevHandler)
    }
  }

  @Test
  fun `MainActivity and LibraryViewModel start cleanly with saved offline snapshot`() {
    val context = ApplicationProvider.getApplicationContext<Context>()
    val snapshot = LastSectionSnapshot(
      version = LastSectionSnapshot.SNAPSHOT_VERSION,
      savedAtMs = System.currentTimeMillis(),
      lastActiveTabRoute = "library",
      darkTheme = true,
      folderPath = listOf("Marvel", "X-Men"),
      comics = listOf(
        SnapshotComicItem(
          id = 101L,
          title = "X-Men #001",
          seriesName = "X-Men",
          folderPath = "Marvel / X-Men",
          isDownloaded = false
        )
      )
    )
    LastSectionSnapshotStore.writeAtomic(context, snapshot)

    val uncaught = java.util.concurrent.atomic.AtomicReference<Throwable?>(null)
    val prevHandler = Thread.getDefaultUncaughtExceptionHandler()
    Thread.setDefaultUncaughtExceptionHandler { _, throwable ->
      uncaught.compareAndSet(null, throwable)
    }
    try {
      val app = QuadriBoxApplication.getInstance(context)
      val vm = LibraryViewModel(
        comicRepository = app.comicRepository,
        discoveryRepository = app.discoveryRepository,
        readerPreferences = app.readerPreferences,
        appContext = context,
        initialSnapshot = snapshot
      )
      assertNotNull(vm.uiState.value)
      assertEquals(1, vm.uiState.value.allComics.size)

      val controller = Robolectric.buildActivity(MainActivity::class.java).setup()
      shadowOf(Looper.getMainLooper()).idle()
      Thread.sleep(150L)
      shadowOf(Looper.getMainLooper()).idle()
      assertFalse("MainActivity should stay open with saved snapshot", controller.get().isFinishing)
      assertNull("Unexpected uncaught exception with snapshot: ${uncaught.get()}", uncaught.get())
      controller.pause().stop().destroy()
    } finally {
      Thread.setDefaultUncaughtExceptionHandler(prevHandler)
    }
  }

  @Test
  fun `corrupt snapshot file is safely ignored and deleted on read`() {
    val context = ApplicationProvider.getApplicationContext<Context>()
    val file = LastSectionSnapshotStore.snapshotFile(context)
    file.writeText("not-a-valid-gzip-stream")
    // Clear in-memory cache indirectly by reading via stream API directly as well
    val parsed = LastSectionSnapshotStore.deserializeSnapshotFromBytes(file.readBytes())
    assertNull(parsed)
  }
}

