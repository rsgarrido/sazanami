package io.github.rsgarrido.sazanami.online

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.ByteArrayInputStream
import java.io.File
import java.io.IOException
import java.io.InputStream
import java.util.UUID

class OnlineDownloadStagingTest {
    @get:Rule val folder = TemporaryFolder()

    private val clock = FakeOnlineClock()
    private val valid = mutableSetOf<OnlineAuthorizationTicket>()
    private val issuer = Any()
    private val jpeg = OnlineContentType("image/jpeg", null)

    private fun ticket(feature: OnlineFeature = OnlineFeature.ALBUM_ARTWORK) =
        OnlineAuthorizationTicket(feature, issuer, 0L, 0L).also { valid += it }

    private val cacheDir: File get() = folder.root
    private val root: File get() = File(cacheDir, OnlineDownloadStaging.DIRECTORY_NAME)

    private fun staging(maxFile: Long = 1_000L, maxTotal: Long = 2_000L, maxAge: Long = 60_000L) =
        OnlineDownloadStaging(root, { it in valid }, clock, maxFile, maxTotal, maxAge)

    private fun OnlineDownloadStaging.stage(
        bytes: ByteArray,
        ticket: OnlineAuthorizationTicket = ticket(),
        limit: Long = maxFileBytes
    ): OnlineStagedFile {
        val reservation = reserve(ticket, limit) ?: throw AssertionError("No room")
        return reservation.use { it.reader.read(ByteArrayInputStream(bytes), jpeg) }
    }

    private fun stagingFiles(): List<File> = root.listFiles().orEmpty().filter { it.isFile }

    @Test fun stagesIntoUniquePrivateFilesItNamesItself() {
        val staging = staging()
        val first = staging.stage(byteArrayOf(1, 2, 3))
        val second = staging.stage(byteArrayOf(4, 5))

        assertNotEquals(first.file, second.file)
        listOf(first, second).forEach { staged ->
            assertEquals(root.canonicalFile, staged.file.canonicalFile.parentFile)
            assertTrue(staged.file.name.matches(Regex("^[0-9a-f-]{36}\\.stage$")))
            assertTrue(staged.isAvailable)
            assertEquals("image/jpeg", staged.mediaType)
        }
        assertArrayEquals(byteArrayOf(1, 2, 3), first.file.readBytes())
        assertEquals(5L, staging.stagedBytes)
        assertEquals(2, staging.stagedCount)
    }

    @Test fun reservationsEnforceFileAndTotalLimits() {
        val staging = staging(maxFile = 1_000L, maxTotal = 1_500L)
        val ticket = ticket()
        assertNull("Above the per-file limit", staging.reserve(ticket, 1_001L))
        assertNull(staging.reserve(ticket, 0L))

        val held = staging.reserve(ticket, 1_000L)!!
        assertNull("Reserved space counts against the total", staging.reserve(ticket, 600L))
        held.close()
        held.close() // Idempotent: must not free the space twice.

        val staged = staging.stage(ByteArray(900), limit = 1_000L)
        assertNull("Stored bytes count against the total", staging.reserve(ticket, 601L))
        val fits = staging.reserve(ticket, 600L)
        assertTrue(fits != null)
        fits!!.close()
        staged.release()
        assertEquals(0L, staging.stagedBytes)
    }

    @Test fun oversizedBodiesLeaveNoFiles() {
        val staging = staging()
        try {
            staging.stage(ByteArray(101), limit = 100L)
            fail("Expected the limit to be enforced")
        } catch (_: IOException) {
            // Expected.
        }
        assertTrue(stagingFiles().isEmpty())
        assertEquals(0, staging.stagedCount)
    }

    @Test fun interruptedDownloadsDeleteTheirPartialFile() {
        val staging = staging()
        val failing = object : InputStream() {
            private var served = 0
            override fun read(): Int = throw UnsupportedOperationException()
            override fun read(b: ByteArray, off: Int, len: Int): Int {
                if (served > 0) throw IOException("Connection reset")
                served = 10
                return 10.coerceAtMost(len)
            }
        }
        val reservation = staging.reserve(ticket(), 1_000L)!!
        try {
            reservation.use { it.reader.read(failing, jpeg) }
            fail("Expected the read failure to propagate")
        } catch (_: IOException) {
            // Expected.
        }
        assertTrue(stagingFiles().isEmpty())
        // The reservation was freed.
        assertTrue(staging.reserve(ticket(), 1_000L)?.also { it.close() } != null)
    }

    @Test fun releaseDeletesAndDiscardReleases() {
        val staging = staging()
        val staged = staging.stage(byteArrayOf(1))
        staged.release()
        assertFalse(staged.isAvailable)
        staged.release() // Idempotent.
        assertEquals(0L, staging.stagedBytes)

        val reservation = staging.reserve(ticket(), 100L)!!
        val discarded = reservation.use { it.reader.read(ByteArrayInputStream(byteArrayOf(2)), jpeg) }
        reservation.reader.discard(discarded)
        assertFalse(discarded.isAvailable)
        assertEquals(0, staging.stagedCount)
    }

    @Test fun cleanupRemovesAbandonedAndUnauthorizedFilesOnly() {
        val staging = staging(maxAge = 60_000L)
        val old = staging.stage(byteArrayOf(1))
        clock.advance(30_000L)
        val revokedTicket = ticket()
        val revoked = staging.stage(byteArrayOf(2), revokedTicket)
        val kept = staging.stage(byteArrayOf(3))
        valid -= revokedTicket
        clock.advance(30_000L)

        staging.cleanup()
        assertFalse("Abandoned (expired)", old.isAvailable)
        assertFalse("Authorization ended", revoked.isAvailable)
        assertTrue("Still legitimately needed", kept.isAvailable)
        assertEquals(1L, staging.stagedBytes)
    }

    @Test fun clearingByFeatureLeavesOtherFeatures() {
        val staging = staging()
        val artwork = staging.stage(byteArrayOf(1), ticket(OnlineFeature.ALBUM_ARTWORK))
        val pictures = staging.stage(byteArrayOf(2), ticket(OnlineFeature.ARTIST_PICTURES))
        staging.clear(OnlineFeature.ALBUM_ARTWORK)
        assertFalse(artwork.isAvailable)
        assertTrue(pictures.isAvailable)
    }

    @Test fun leftoversFromEarlierProcessesAreRemovedButUnrelatedContentIsKept() {
        root.mkdirs()
        val orphanComplete = File(root, "${UUID.randomUUID()}.stage").apply { writeText("x") }
        val orphanPartial = File(root, "${UUID.randomUUID()}.part").apply { writeText("x") }
        val foreignInRoot = File(root, "notes.txt").apply { writeText("keep") }
        val lookalikeDirectory = File(root, "${UUID.randomUUID()}.stage").apply { mkdirs() }
        val artworkCache = File(cacheDir, "artwork_cache/${UUID.randomUUID()}.stage").apply {
            parentFile!!.mkdirs()
            writeText("artwork")
        }
        val library = File(folder.newFolder("files"), "visual_assets/cover.jpg").apply {
            parentFile!!.mkdirs()
            writeText("library")
        }

        val staging = staging()
        assertFalse(orphanComplete.exists())
        assertFalse(orphanPartial.exists())

        staging.stage(byteArrayOf(1))
        staging.clearAll()
        assertTrue(stagingFiles().all { it == foreignInRoot })
        assertTrue(foreignInRoot.exists())
        assertTrue(lookalikeDirectory.isDirectory)
        assertEquals("artwork", artworkCache.readText())
        assertEquals("library", library.readText())
    }

    @Test fun stagedFilesNeverRevealTheirLocationInDiagnostics() {
        val staged = staging().stage(byteArrayOf(1, 2))
        assertFalse(staged.toString().contains(staged.file.name))
    }
}
