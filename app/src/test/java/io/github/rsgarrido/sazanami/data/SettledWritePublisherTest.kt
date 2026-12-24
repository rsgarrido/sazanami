package io.github.rsgarrido.sazanami.data

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.cancel
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** What becomes of settled writes when the interface they were started from is closed, with the process alive. */
class SettledWritePublisherTest {
    private val songs = listOf(AlbumArtworkFixtures.song(1, "Music/Album"), AlbumArtworkFixtures.song(2, "Music/Album"))
    private val paths = songs.map(Song::filePath)
    private val tags = EditableSongTags("Title", "Artist", "Album", "1", "2001")

    private val scanned = mutableListOf<List<String>>()
    private val referenced = mutableListOf<List<Song>>()
    private val lyrics = mutableListOf<Song>()
    private val stored = mutableListOf<List<String>>()
    private var whileScanning: suspend () -> Unit = {}

    private fun publisher(timeoutMs: Long = 30_000L) = SettledWritePublisher(
        scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined),
        scanFiles = { scanned += it; whileScanning(); BatchPostWriteStageResult.Success },
        readTags = { read -> read.map { it to tags } },
        invalidateLyrics = { lyrics += it },
        updateReferences = { edited -> referenced += edited.map { it.first } },
        refreshStored = { stored += it },
        refreshTimeoutMs = timeoutMs,
        scanSettleMs = 0L
    )

    private class Library(private val whileRefreshing: suspend () -> Unit = {}) : ShownLibrary {
        private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
        val asked = mutableListOf<List<Song>>()
        val shown = mutableListOf<List<Song>>()
        val settled = mutableListOf<List<String>>()
        var recoveries = 0
        override val isOpen get() = scope.isActive

        override suspend fun refresh(songs: List<Song>) = scope.async {
            asked += songs
            whileRefreshing()
            shown += songs
            Unit
        }.await()

        override fun onFilesSettled(paths: List<String>) {
            settled += paths
        }

        override fun offerRecovery() {
            recoveries++
        }

        fun close() = scope.cancel()
    }

    @Test fun anOpenInterfaceShowsAWriteOnce() = runBlocking {
        val publisher = publisher()
        val library = Library().also(publisher::attach)
        assertTrue(publisher.publishWrites(songs, needsRecovery = false))
        assertEquals(listOf(songs), library.shown)
        assertEquals(listOf(paths), scanned)
        assertEquals(listOf(songs), referenced)
        assertEquals(songs, lyrics)
        assertTrue("The library stores what it read by itself", stored.isEmpty())
    }

    @Test fun aWriteIsPublishedThoughWhatStartedItWasClosedMeanwhile() {
        val publisher = publisher()
        val library = Library().also(publisher::attach)
        val scan = CompletableDeferred<Unit>()
        whileScanning = { scan.await() }
        val editor = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
        editor.launch { publisher.publishWrites(songs, needsRecovery = false) }
        editor.cancel()
        library.close()
        assertTrue(publisher.detach(library))
        assertTrue(referenced.isEmpty() && stored.isEmpty())

        scan.complete(Unit)
        assertEquals(listOf(songs), referenced)
        assertEquals("Playback and the next interface find it", listOf(paths), stored)
        assertEquals(1, scanned.size)
        assertTrue(library.asked.isEmpty())
    }

    @Test fun anInterfaceClosedDuringItsRefreshLeavesItToTheNextOne() {
        val publisher = publisher()
        val closing = Library { CompletableDeferred<Unit>().await() }.also(publisher::attach)
        val results = mutableListOf<BatchPostWriteStageResult>()
        CoroutineScope(Dispatchers.Unconfined).launch { results += publisher.refresh(songs) }
        assertEquals(1, closing.asked.size)
        val next = Library().also(publisher::attach)
        closing.close()

        assertEquals(listOf(songs), next.shown)
        assertEquals(listOf(BatchPostWriteStageResult.Success), results)
        assertEquals("References are updated once, however often the library is asked", listOf(songs), referenced)
        assertTrue(stored.isEmpty())
        assertFalse("The next one stays attached", publisher.detach(closing))
    }

    @Test fun anInterfaceClosedDuringItsRefreshWithNoneAfterItLeavesItToTheStoredLibrary() {
        val publisher = publisher()
        val closing = Library { CompletableDeferred<Unit>().await() }.also(publisher::attach)
        CoroutineScope(Dispatchers.Unconfined).launch { publisher.refresh(songs) }
        closing.close()
        assertEquals(listOf(paths), stored)
        assertEquals(1, referenced.size)
    }

    @Test fun aFailedOrEndlessRefreshIsReportedAndNotRepeated() = runBlocking {
        val publisher = publisher(timeoutMs = 50L)
        val failing = Library { error("Synthetic") }.also(publisher::attach)
        assertEquals(BatchPostWriteStageStatus.FAILED, publisher.refresh(songs).status)
        assertEquals(1, failing.asked.size)
        val endless = Library { CompletableDeferred<Unit>().await() }.also(publisher::attach)
        assertEquals(BatchPostWriteStageStatus.TIMED_OUT, publisher.refresh(songs).status)
        assertEquals(1, endless.asked.size)
        assertTrue(stored.isEmpty())
        // And it does not hold up the next one.
        Library().also(publisher::attach)
        assertEquals(BatchPostWriteStageStatus.SUCCESS, publisher.refresh(songs).status)
    }

    @Test fun onlyASavedTrackIsPublishedAsEdited() = runBlocking {
        val publisher = publisher()
        val library = Library().also(publisher::attach)
        publisher.publishSave(songs[0], tags, TagEditorResult(TagEditorOutcome.WRITE_FAILED))
        assertTrue(scanned.isEmpty())

        publisher.publishSave(songs[0], tags, TagEditorResult(TagEditorOutcome.ARTWORK_RECOVERY_REQUIRED))
        assertEquals(1, library.recoveries)
        assertTrue("Not before its recovery is settled", scanned.isEmpty())

        publisher.publishSave(songs[0], tags, TagEditorResult(TagEditorOutcome.ARTWORK_RESTORED))
        assertEquals(listOf(listOf(paths[0])), scanned)
        assertEquals("Read again, with no reference changed", listOf(emptyList<Song>()), library.shown)
        assertTrue(referenced.isEmpty())

        publisher.publishSave(songs[0], tags, TagEditorResult(TagEditorOutcome.SAVED))
        assertEquals(listOf(listOf(songs[0])), referenced)
        assertEquals(listOf(emptyList<Song>(), listOf(songs[0])), library.shown)
    }

    @Test fun aSaveDoesNotWaitForTheLibrary() = runBlocking {
        val publisher = publisher()
        val library = Library { CompletableDeferred<Unit>().await() }.also(publisher::attach)
        publisher.publishSave(songs[0], tags, TagEditorResult(TagEditorOutcome.SAVED))
        assertEquals(1, library.asked.size)
        library.close()
    }

    @Test fun anUnresolvedWriteIsOfferedForRecoveryAndNeverPublished() = runBlocking {
        val publisher = publisher()
        assertTrue("Nobody to offer it to is no failure", publisher.publishWrites(emptyList(), needsRecovery = true))
        val library = Library().also(publisher::attach)
        assertTrue(publisher.publishWrites(emptyList(), needsRecovery = true))
        assertEquals(1, library.recoveries)
        assertTrue(scanned.isEmpty() && referenced.isEmpty() && stored.isEmpty() && library.asked.isEmpty())
    }

    @Test fun theInterfaceThatIsOpenOnceAWriteSettledIsToldOfItsFile() = runBlocking {
        val publisher = publisher()
        val starting = Library().also(publisher::attach)
        val scan = CompletableDeferred<Unit>()
        whileScanning = { scan.await() }
        val writing = async(Dispatchers.Unconfined) { publisher.publishWrites(songs, needsRecovery = false) }
        starting.close()
        publisher.detach(starting)
        val next = Library().also(publisher::attach)
        assertTrue("Not before the library was read again", next.settled.isEmpty())
        scan.complete(Unit)
        assertTrue(writing.await())
        assertEquals(listOf(paths), next.settled)
        assertTrue(starting.settled.isEmpty())

        // Recovered files and written lyrics as well.
        publisher.publishFile(paths[0])
        publisher.refreshAfterScan(paths[1])
        assertEquals(listOf(paths, listOf(paths[0]), listOf(paths[1])), next.settled)
    }

    @Test fun aFileIsSettledWhetherOrNotTheLibraryCouldFollow() = runBlocking {
        val publisher = publisher(timeoutMs = 50L)
        val failing = Library { error("Synthetic") }.also(publisher::attach)
        assertEquals(BatchPostWriteStageStatus.FAILED, publisher.refresh(songs).status)
        assertEquals(listOf(paths), failing.settled)
        publisher.publishWrites(emptyList(), needsRecovery = true)
        assertEquals("One left for recovery is not settled", listOf(paths), failing.settled)
    }

    @Test fun onlyTheRefreshedSongsAreExchangedInWhatPlaybackHolds() {
        val refreshed = songs[1].copy(title = "Edited title")
        val absent = AlbumArtworkFixtures.song(3, "Music/Album")
        assertEquals(listOf(songs[0], refreshed), songs.withRefreshed(listOf(refreshed, absent)))
    }
}
