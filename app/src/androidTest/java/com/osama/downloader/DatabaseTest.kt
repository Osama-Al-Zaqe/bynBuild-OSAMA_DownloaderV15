package com.osama.downloader

import androidx.room.Room
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith

/** تُشغَّل على هاتف أو محاكي: gradle connectedDebugAndroidTest */
@RunWith(AndroidJUnit4::class)
class DatabaseTest {
    private val db = Room.inMemoryDatabaseBuilder(InstrumentationRegistry.getInstrumentation().targetContext, AppDb::class.java).build()

    private fun task(url: String) = DownloadEntity(
        url = url, mediaUrl = url, title = "t", channel = "", description = "", thumbnail = "",
        playlist = "", hls = false, ext = "mp4", quality = "q", resumable = true
    )

    @Test fun queuePauseRestoreAndDuplicates() = runBlocking {
        val dao = db.downloads()
        val first = dao.add(task("https://a.com/1.mp4"))
        val second = dao.add(task("https://a.com/2.mp4"))
        assertEquals(-1L, dao.add(task("https://a.com/1.mp4")))
        dao.setQueue(QueueEntity(first, 1, 1))
        dao.setQueue(QueueEntity(second, 2, 2))
        assertEquals(listOf(second, first), dao.queued().map { it.id })
        dao.setStatus(second, St.PAUSED)
        assertEquals(listOf(first), dao.queued().map { it.id })
        dao.setStatus(first, St.RUNNING)
        dao.requeueRunning()
        assertEquals(St.QUEUED, dao.status(first))
    }
}
