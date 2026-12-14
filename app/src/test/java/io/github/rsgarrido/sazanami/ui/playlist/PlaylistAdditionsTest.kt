package io.github.rsgarrido.sazanami.ui.playlist

import android.net.Uri
import io.github.rsgarrido.sazanami.data.PlaylistAdditionResult
import io.github.rsgarrido.sazanami.data.PlaylistDestinationAddition
import io.github.rsgarrido.sazanami.data.Song
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.yield
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.mockito.Mockito.mock

class PlaylistAdditionsTest {
    @Test
    fun pendingSubmissionCapturesInputsAndPublishesFeedbackOnlyAfterCommit() = runBlocking {
        val source = PlaylistAdditionSource.BulkPicker
        val song = song()
        val ids = mutableListOf(1L, 2L)
        val songs = mutableListOf(song)
        val pending = CompletableDeferred<PlaylistAdditionResult>()
        val calls = mutableListOf<Pair<List<Long>, List<Song>>>()
        val additions = PlaylistAdditions(this) { _, capturedIds, capturedSongs ->
            calls += capturedIds to capturedSongs
            pending.await()
        }

        additions.submit(source, ids, songs)
        ids.clear()
        songs.clear()
        additions.submit(source, listOf(99L), listOf(song))
        yield()
        assertTrue(additions.isSubmitting)
        assertEquals(listOf(listOf(1L, 2L) to listOf(song)), calls)
        assertNull(additions.resultFor(source))
        assertNull(additions.nextFeedback)

        val committed = PlaylistAdditionResult.Committed(
            listOf(PlaylistDestinationAddition(1L, "Road", 1, 0), PlaylistDestinationAddition(2L, "Home", 0, 1))
        )
        pending.complete(committed)
        yield()
        assertFalse(additions.isSubmitting)
        assertEquals(committed, additions.resultFor(source))
        assertEquals(setOf(1L), committed.changedPlaylistIds)
        val feedback = requireNotNull(additions.nextFeedback)
        additions.clearResult(source)
        assertEquals(committed, feedback.result)
        additions.acknowledgeFeedback(feedback)
        assertNull(additions.nextFeedback)
    }

    @Test
    fun unavailableAndFailedOutcomesCanBeRetriedWithoutSuccessFeedback() = runBlocking {
        val source = PlaylistAdditionSource.Detail(1)
        val input = listOf(song())
        val outcomes = listOf(PlaylistAdditionResult.Unavailable(setOf(1L)), PlaylistAdditionResult.Failed).iterator()
        val additions = PlaylistAdditions(this) { _, _, _ -> outcomes.next() }
        additions.submit(source, listOf(1L), input)
        yield()
        assertEquals(PlaylistAdditionResult.Unavailable(setOf(1L)), additions.resultFor(source))
        assertNull(additions.resultFor(PlaylistAdditionSource.SinglePicker))
        assertNull(additions.nextFeedback)
        additions.submit(source, listOf(1L), input)
        yield()
        assertEquals(PlaylistAdditionResult.Failed, additions.resultFor(source))
        assertFalse(additions.isSubmitting)
        assertNull(additions.nextFeedback)
    }

    private fun song() = Song(
        1L, "Title", "Artist", "Album", 1, 120_000, mock(Uri::class.java), "", "", null
    )
}
