package io.github.rsgarrido.sazanami.online

import android.net.Uri
import io.github.rsgarrido.sazanami.data.EmbeddedLyricsRecoveryItem
import io.github.rsgarrido.sazanami.data.EmbeddedLyricsRecoveryResult
import io.github.rsgarrido.sazanami.data.EmbeddedLyricsRecoveryState
import io.github.rsgarrido.sazanami.data.EmbeddedLyricsTargetIdentity
import io.github.rsgarrido.sazanami.data.Song
import io.github.rsgarrido.sazanami.online.lyricsearch.OnlineLyricsDisplayedSource
import io.github.rsgarrido.sazanami.online.lyricsearch.OnlineLyricsFileRecovering
import io.github.rsgarrido.sazanami.online.lyricsearch.OnlineLyricsFileRecoveryController
import io.github.rsgarrido.sazanami.online.lyricsearch.OnlineLyricsFileWriteStatus
import io.github.rsgarrido.sazanami.online.lyricsearch.OnlineLyricsFileWritten
import io.github.rsgarrido.sazanami.online.lyricsearch.OnlineLyricsOverrideRemoval
import java.util.concurrent.atomic.AtomicInteger
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.mockito.Mockito.doReturn
import org.mockito.Mockito.mock

/**
 * What the host does with a settled write, independently of any search session: recovery is
 * offered at once for a write that could not be restored, and the library refreshed after a
 * verified change. No session, dialog or network is involved.
 */
class OnlineLyricsFileWriteFollowUpTest {
    private val item = EmbeddedLyricsRecoveryItem(
        id = "journal-1",
        targetPath = "/storage/emulated/0/Music/synthetic.mp3",
        identity = EmbeddedLyricsTargetIdentity("content://media/external/audio/media/7", "track-7", "synthetic.mp3"),
        state = EmbeddedLyricsRecoveryState.INTERRUPTED,
        createdAtMillis = 1
    )

    /** The journals found on disk: none until the write fails to restore. */
    private class CountingRecovering : OnlineLyricsFileRecovering {
        @Volatile var items: List<EmbeddedLyricsRecoveryItem> = emptyList()
        val checks = AtomicInteger()

        override suspend fun pending(): List<EmbeddedLyricsRecoveryItem> {
            checks.incrementAndGet()
            return items
        }

        override suspend fun restore(item: EmbeddedLyricsRecoveryItem) = EmbeddedLyricsRecoveryResult.Restored
        override suspend fun export(item: EmbeddedLyricsRecoveryItem, destination: Uri) = true
        override suspend fun discard(item: EmbeddedLyricsRecoveryItem) = true
    }

    private fun song(): Song {
        val uri = mock(Uri::class.java).also { doReturn("content://media/external/audio/media/7").`when`(it).toString() }
        return Song(7L, "Tide", "Sazanami Test Ensemble", "Shoreline", 1, 215_000L, uri, "", "", null,
            volumeName = "external", relativePath = "Music/", displayName = "synthetic.mp3", fileSizeBytes = 100)
    }

    private val written = OnlineLyricsFileWriteStatus.Written(
        OnlineLyricsFileWritten(true, false, OnlineLyricsDisplayedSource.EMBEDDED, OnlineLyricsOverrideRemoval.NotApplicable)
    )

    private fun followUpTest(block: suspend (CountingRecovering, OnlineLyricsFileRecoveryController, MutableList<Song>) -> Unit) = runBlocking {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        try {
            val recovering = CountingRecovering()
            val recovery = OnlineLyricsFileRecoveryController(scope, recovering)
            block(recovering, recovery, mutableListOf())
        } finally {
            scope.cancel()
        }
    }

    @Test fun aWriteThatCouldNotBeRestoredIsOfferedForRecoveryAtOnce() = followUpTest { recovering, recovery, refreshed ->
        val followUp = OnlineLyricsSearchHost.fileWriteFollowUp(recovery) { refreshed += it }
        recovering.items = listOf(item)

        followUp.onFileWriteSettled(song(), OnlineLyricsFileWriteStatus.RecoveryFailed)

        // The recovery dialog is composed independently of the search dialog: it shows this item.
        assertEquals(item, withTimeout(5_000) { recovery.state.first { it.current != null } }.current)
        assertTrue("Nothing to refresh: the file may be damaged", refreshed.isEmpty())
    }

    @Test fun aVerifiedChangeRefreshesTheLibraryForThatSong() = followUpTest { recovering, recovery, refreshed ->
        val followUp = OnlineLyricsSearchHost.fileWriteFollowUp(recovery) { refreshed += it }
        val song = song()

        followUp.onFileWriteSettled(song, written)

        assertEquals(listOf(song.id), refreshed.map { it.id })
        assertEquals("No recovery check is needed", 0, recovering.checks.get())
    }

    @Test fun aRestoredOriginalNeedsNeitherRecoveryNorARefresh() = followUpTest { recovering, recovery, refreshed ->
        val followUp = OnlineLyricsSearchHost.fileWriteFollowUp(recovery) { refreshed += it }

        followUp.onFileWriteSettled(song(), OnlineLyricsFileWriteStatus.Restored(verificationFailed = true))

        assertTrue(refreshed.isEmpty())
        assertEquals(0, recovering.checks.get())
    }

    @Test fun withoutRecoveryComposedAFailedRestorationIsStillSafe() = followUpTest { _, _, refreshed ->
        val followUp = OnlineLyricsSearchHost.fileWriteFollowUp(recovery = null) { refreshed += it }
        followUp.onFileWriteSettled(song(), OnlineLyricsFileWriteStatus.RecoveryFailed)
        assertTrue(refreshed.isEmpty())
    }
}
