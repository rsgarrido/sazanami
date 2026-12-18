package io.github.rsgarrido.sazanami.online

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import java.io.ByteArrayInputStream
import java.io.File

/** Staging on the real app-private storage: confined to its own cache directory. Nothing connects. */
@RunWith(AndroidJUnit4::class)
class OnlineDownloadStagingInstrumentedTest {
    private val context get() = ApplicationProvider.getApplicationContext<Context>()
    private val ticket = OnlineAuthorizationTicket(OnlineFeature.ALBUM_ARTWORK, Any(), 0L, 0L)
    private val created = mutableListOf<File>()

    @After fun cleanUp() {
        created.forEach { it.deleteRecursively() }
        File(context.cacheDir, OnlineDownloadStaging.DIRECTORY_NAME).deleteRecursively()
    }

    @Test fun stagingLivesInItsOwnCacheDirectoryAndClearingKeepsOtherContent() {
        val cacheNeighbor = File(context.cacheDir, "online_staging_neighbor_${System.nanoTime()}.jpg")
            .apply { writeText("cache") }.also(created::add)
        val filesNeighbor = File(context.filesDir, "online_staging_neighbor_${System.nanoTime()}.jpg")
            .apply { writeText("library") }.also(created::add)

        val staging = OnlineDownloadStaging.create(context) { it === ticket }
        assertEquals(File(context.cacheDir, OnlineDownloadStaging.DIRECTORY_NAME).canonicalFile, staging.root.canonicalFile)
        assertFalse(staging.root.canonicalPath.startsWith(context.filesDir.canonicalPath))

        val staged = staging.reserve(ticket, 1_024L)!!.use {
            it.reader.read(ByteArrayInputStream(byteArrayOf(1, 2, 3)), OnlineContentType("image/jpeg", null))
        }
        assertTrue(staged.isAvailable)
        assertEquals(staging.root.canonicalFile, staged.file.canonicalFile.parentFile)

        staging.clearAll()
        assertFalse(staged.isAvailable)
        assertEquals("cache", cacheNeighbor.readText())
        assertEquals("library", filesNeighbor.readText())
    }
}
