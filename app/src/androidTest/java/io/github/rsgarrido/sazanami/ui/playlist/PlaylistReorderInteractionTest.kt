package io.github.rsgarrido.sazanami.ui.playlist

import android.net.Uri
import androidx.activity.ComponentActivity
import androidx.compose.foundation.layout.size
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performScrollToIndex
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.unit.dp
import androidx.room.Room
import androidx.test.platform.app.InstrumentationRegistry
import io.github.rsgarrido.sazanami.data.PlaylistOrderChange
import io.github.rsgarrido.sazanami.data.PlaylistOrderResult
import io.github.rsgarrido.sazanami.data.PlaylistSong
import io.github.rsgarrido.sazanami.data.PlaylistsRepository
import io.github.rsgarrido.sazanami.data.Song
import io.github.rsgarrido.sazanami.data.local.AppDatabase
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test

class PlaylistReorderInteractionTest {
    @get:Rule
    val compose = createAndroidComposeRule<ComponentActivity>()

    @Test
    fun edgeHoldMovesAcrossMultipleViewportsAndTheSavedOrderCanBeReopenedAndReversed() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val database = Room.inMemoryDatabaseBuilder(context, AppDatabase::class.java).build()
        try {
            val repository = PlaylistsRepository(database.playlistDao())
            val playlistId = runBlocking {
                val id = requireNotNull(repository.createPlaylistReturningId("Drag fixture"))
                repository.addSongsToPlaylist(id, (1L..18L).map(::song))
                id
            }
            val initialRows = runBlocking { repository.getPlaylistSongs(playlistId) }
            val initialIds = initialRows.map(PlaylistSong::playlistSongId)
            val fixture = Fixture(initialRows)
            show(fixture)

            drag(initialIds.first(), destinationY = listHeight() - 2f, holdMillis = 3_200L)
            val moved = compose.runOnIdle { fixture.commits.single() }
            assertEquals(initialIds.drop(1) + initialIds.first(), moved.reorderedIds)
            handle(initialIds.first()).assertIsDisplayed()
            assertEquals(PlaylistOrderResult.Changed, runBlocking { repository.reorderPlaylistSongs(playlistId, moved) })

            compose.runOnIdle { fixture.editing.value = false }
            compose.waitForIdle()
            val reopened = runBlocking { repository.getPlaylistSongs(playlistId) }
            assertEquals(moved.reorderedIds, reopened.map(PlaylistSong::playlistSongId))
            compose.runOnIdle {
                fixture.rows.value = reopened
                fixture.editing.value = true
            }
            list().performScrollToIndex(initialRows.lastIndex)
            drag(initialIds.first(), destinationY = 2f, holdMillis = 3_200L)
            val reversed = compose.runOnIdle {
                assertEquals(2, fixture.commits.size)
                fixture.commits.last()
            }
            assertEquals(moved.reorderedIds, reversed.expectedIds)
            assertEquals(initialIds, reversed.reorderedIds)
            handle(initialIds.first()).assertIsDisplayed()
            assertEquals(PlaylistOrderResult.Changed, runBlocking { repository.reorderPlaylistSongs(playlistId, reversed) })
            assertEquals(initialIds, runBlocking { repository.getPlaylistSongs(playlistId).map(PlaylistSong::playlistSongId) })
        } finally {
            database.close()
        }
    }

    @Test
    fun cancelledDragLeavesOrderIntactAndConsecutiveDropsUseTheNewOccurrencePositions() {
        val rows = (1L..10L).map { id ->
            PlaylistSong(id, 1L, "duplicate", (id - 1).toInt(), "Same title", "Same artist", "Album", 120_000L)
        }
        val fixture = Fixture(rows)
        show(fixture)

        val beyondCenter = 16f * compose.activity.resources.displayMetrics.density
        val neighborBefore = handleY(3L)
        drag(2L, destinationY = neighborBefore + beyondCenter, holdMillis = 240L, cancelDrag = true) {
            assertTrue("The neighboring row should move before release", handleY(3L) < neighborBefore)
            compose.runOnIdle { assertTrue(fixture.commits.isEmpty()) }
        }
        compose.runOnIdle {
            assertTrue(fixture.commits.isEmpty())
            assertEquals(rows, fixture.rows.value)
        }
        assertTrue(handleY(2L) < handleY(3L))

        drag(2L, destinationY = handleY(3L) + beyondCenter)
        assertTrue(handleY(2L) > handleY(3L))
        val afterFirst = listOf(1L, 3L, 2L) + (4L..10L).toList()
        assertEquals(afterFirst, compose.runOnIdle { fixture.commits.single().reorderedIds })

        drag(2L, destinationY = handleY(1L) - beyondCenter)
        compose.runOnIdle {
            assertEquals(2, fixture.commits.size)
            assertEquals(afterFirst, fixture.commits.last().expectedIds)
            assertEquals(listOf(2L, 1L, 3L) + (4L..10L).toList(), fixture.commits.last().reorderedIds)
        }
        // The keyed list can keep occurrence 1 as its viewport anchor when 2 moves above it.
        list().performScrollToIndex(0)
        assertTrue(handleY(2L) < handleY(1L))
    }

    @Test
    fun fastScrollNavigatesWithoutSavingAndIsUnavailableDuringTrackDrags() {
        val rows = (1L..30L).map { id ->
            PlaylistSong(id, 1L, "track:$id", (id - 1).toInt(), "Track $id", "Artist", "Album", 120_000L)
        }
        val fixture = Fixture(rows)
        show(fixture)

        val insetPx = 24f * compose.activity.resources.displayMetrics.density
        fun fastScrollToEnd(towardStart: Boolean = false) {
            compose.mainClock.autoAdvance = false
            try {
                compose.revealPlaylistScrollThumb(list(), towardStart)
                val viewport = list().fetchSemanticsNode().boundsInRoot
                compose.dragPlaylistScrollThumb(viewport.bottom - insetPx - 1f)
                handle(30L).assertIsDisplayed()
                compose.runOnIdle { assertTrue(fixture.commits.isEmpty()) }
            } finally {
                compose.mainClock.autoAdvance = true
            }
        }

        fastScrollToEnd()
        drag(30L, destinationY = 2f, holdMillis = 240L, cancelDrag = true) {
            compose.playlistScrollThumb().assertDoesNotExist()
        }
        compose.runOnIdle {
            assertEquals(rows, fixture.rows.value)
            assertTrue(fixture.commits.isEmpty())
        }
        fastScrollToEnd(towardStart = true)

        drag(30L, destinationY = 2f) {
            compose.playlistScrollThumb().assertDoesNotExist()
            // The 30-row traversal was still progressing with two rows above the viewport
            // at 4.6 seconds on the Tab S9. Release as soon as the top is actually reached.
            holdUntilFirst(30L, timeoutMillis = 6_000L)
            compose.playlistScrollThumb().assertDoesNotExist()
            compose.runOnIdle { assertTrue(fixture.commits.isEmpty()) }
        }
        compose.runOnIdle {
            val originalOrder = rows.map(PlaylistSong::playlistSongId)
            assertEquals(originalOrder, fixture.commits.single().expectedIds)
            assertEquals(listOf(30L) + originalOrder.dropLast(1), fixture.commits.single().reorderedIds)
        }
        compose.mainClock.autoAdvance = false
        try {
            compose.revealPlaylistScrollThumb(list())
            compose.runOnIdle { assertEquals(1, fixture.commits.size) }
        } finally {
            compose.mainClock.autoAdvance = true
        }
    }

    private fun holdUntilFirst(id: Long, timeoutMillis: Long) {
        val config = list().fetchSemanticsNode().config
        val indexForKey = config[SemanticsProperties.IndexForKey]
        val scrollOffset = config[SemanticsProperties.VerticalScrollAxisRange].value
        fun position() = compose.runOnIdle { indexForKey(id) to scrollOffset() }
        val startedAt = compose.mainClock.currentTime
        var current = position()
        val startOffset = current.second
        var lastScrollAt = startedAt
        while ((current.first != 0 || current.second != 0f) &&
            compose.mainClock.currentTime - startedAt < timeoutMillis
        ) {
            // Let Android process the lazy-list layout between test-clock frames.
            compose.mainClock.advanceTimeByFrame()
            val next = position()
            if (next.second != current.second) lastScrollAt = compose.mainClock.currentTime
            current = next
        }
        val scrollDetails = "viewport $startOffset to ${current.second}, last scroll at ${lastScrollAt - startedAt} ms"
        assertEquals("The edge hold should place occurrence $id first before release ($scrollDetails)", 0, current.first)
        assertEquals("The edge hold should reach the start of the list ($scrollDetails)", 0f, current.second, 0f)
    }

    private fun show(fixture: Fixture) {
        compose.setContent {
            MaterialTheme {
                if (fixture.editing.value) {
                    PlaylistReorderSongList(
                        playlistSongRows = fixture.rows.value,
                        onOrderCommitted = fixture::applyOrder,
                        bottomContentPadding = 24.dp,
                        modifier = Modifier.size(width = 300.dp, height = 420.dp)
                    )
                }
            }
        }
    }

    private fun drag(
        id: Long,
        destinationY: Float,
        holdMillis: Long = 0,
        cancelDrag: Boolean = false,
        beforeRelease: () -> Unit = {}
    ) {
        val origin = handleCenterInList(id)
        compose.mainClock.autoAdvance = false
        try {
            list().performTouchInput {
                down(origin)
                moveTo(Offset(origin.x, destinationY))
            }
            compose.mainClock.advanceTimeByFrame()
            if (holdMillis > 0) compose.mainClock.advanceTimeBy(holdMillis)
            beforeRelease()
            list().performTouchInput { if (cancelDrag) cancel() else up() }
        } finally {
            compose.mainClock.autoAdvance = true
        }
        compose.waitForIdle()
    }

    private fun list() = compose.onNodeWithTag("playlist_reorder_list")
    private fun listHeight() = list().fetchSemanticsNode().boundsInRoot.height
    private fun handle(id: Long) =
        compose.onNodeWithTag("playlist_reorder_handle_$id", useUnmergedTree = true)

    // Touch input takes list-local pixels. Both bounds are measured in root pixels.
    private fun handleCenterInList(id: Long) =
        handle(id).fetchSemanticsNode().boundsInRoot.center - list().fetchSemanticsNode().boundsInRoot.topLeft

    private fun handleY(id: Long) = handleCenterInList(id).y

    private fun song(id: Long) = Song(
        id, "Track $id", "Artist", "Album", 1, 120_000L, Uri.parse("content://media/external/audio/media/$id"),
        "", "", null, volumeName = "external"
    )

    private class Fixture(initialRows: List<PlaylistSong>) {
        val rows = mutableStateOf(initialRows)
        val editing = mutableStateOf(true)
        val commits = mutableListOf<PlaylistOrderChange>()

        fun applyOrder(change: PlaylistOrderChange) {
            commits += change
            val byId = rows.value.associateBy(PlaylistSong::playlistSongId)
            rows.value = change.reorderedIds.mapIndexed { index, id -> byId.getValue(id).copy(position = index) }
        }
    }
}
