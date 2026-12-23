package io.github.rsgarrido.sazanami.recovery

import android.content.Context
import io.github.rsgarrido.sazanami.data.ArtworkMetadataFileWriter
import io.github.rsgarrido.sazanami.data.EmbeddedArtworkFixtures
import io.github.rsgarrido.sazanami.data.EmbeddedLyricsFileWriter
import io.github.rsgarrido.sazanami.data.EmbeddedLyricsInspection
import io.github.rsgarrido.sazanami.data.EmbeddedLyricsRecovery
import io.github.rsgarrido.sazanami.data.EmbeddedLyricsRecoveryState
import io.github.rsgarrido.sazanami.data.EmbeddedLyricsTargetIdentity
import io.github.rsgarrido.sazanami.data.EmbeddedLyricsWriteGuard
import io.github.rsgarrido.sazanami.data.EmbeddedLyricsWriteHooks
import io.github.rsgarrido.sazanami.data.FrontArtworkChange
import io.github.rsgarrido.sazanami.data.FrontArtworkImageData
import io.github.rsgarrido.sazanami.data.JournaledWriteOperation
import io.github.rsgarrido.sazanami.data.LyricsAudioFixtures
import io.github.rsgarrido.sazanami.data.MetadataFileWriteLocks
import io.github.rsgarrido.sazanami.data.MetadataTagIO
import io.github.rsgarrido.sazanami.data.MetadataTextEdit
import io.github.rsgarrido.sazanami.data.PlaybackFileUsage
import io.github.rsgarrido.sazanami.data.write
import io.github.rsgarrido.sazanami.data.writeText
import io.github.rsgarrido.sazanami.lyrics.FileEmbeddedLyricsReader
import io.github.rsgarrido.sazanami.lyrics.LocalLyricsRepository
import io.github.rsgarrido.sazanami.lyrics.LyricsIndexResult
import io.github.rsgarrido.sazanami.lyrics.LyricsIndexSummary
import io.github.rsgarrido.sazanami.lyrics.LyricsInvalidation
import io.github.rsgarrido.sazanami.lyrics.LyricsLookupResult
import io.github.rsgarrido.sazanami.lyrics.LyricsRoot
import io.github.rsgarrido.sazanami.lyrics.SongLyricsIdentity
import java.io.File
import java.util.concurrent.CopyOnWriteArrayList
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.runBlocking
import org.jaudiotagger.tag.FieldKey
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.mockito.Mockito.mock

/**
 * The app-start recovery check on real journals (generated fixtures in a temporary folder): a
 * write whose process died after the last byte is resolved quietly, but still published to
 * MediaStore and to lyrics readers, as the dead process would have done.
 */
class AndroidFileWriteRecoveringTest {
    @get:Rule val temporary = TemporaryFolder()

    private class SimulatedProcessDeath : Error()

    private class RecordingRepository : LocalLyricsRepository {
        val invalidated = CopyOnWriteArrayList<LyricsInvalidation>()
        override val roots: StateFlow<List<LyricsRoot>> = MutableStateFlow(emptyList())
        override suspend fun invalidate(change: LyricsInvalidation) {
            invalidated += change
        }
        override suspend fun loadCachedIndexSummary(): LyricsIndexSummary? = null
        override suspend fun addRoot(root: LyricsRoot): LyricsIndexResult = error("Not used")
        override suspend fun removeRoot(rootUri: String): LyricsIndexResult = error("Not used")
        override suspend fun refreshIndex(): LyricsIndexResult = error("Not used")
        override suspend fun findLyrics(song: SongLyricsIdentity): LyricsLookupResult = error("Not used")
    }

    private val identity = EmbeddedLyricsTargetIdentity("content://media/external/audio/media/7", "track-7", "synthetic.mp3")

    private fun writeAndDie(work: File, file: File, hooks: EmbeddedLyricsWriteHooks) {
        val writer = EmbeddedLyricsFileWriter(work, MetadataFileWriteLocks(), FileEmbeddedLyricsReader(), hooks, PlaybackFileUsage())
        val revision = (writer.inspect(file, false) as EmbeddedLyricsInspection.Writable).revision
        val allow = object : EmbeddedLyricsWriteGuard {
            override fun isCurrent() = true
            override fun beginCommit() = true
        }
        assertThrows(SimulatedProcessDeath::class.java) { writer.write(file, "Synthetic words", false, revision, allow, identity) }
    }

    private fun recovering(work: File, repository: LocalLyricsRepository, rescanned: MutableList<String>) =
        AndroidFileWriteRecovering(
            context = mock(Context::class.java),
            repository = repository,
            recovery = EmbeddedLyricsRecovery(work, MetadataFileWriteLocks(), playback = PlaybackFileUsage()),
            io = Dispatchers.IO,
            rescan = { rescanned += it }
        )

    @Test fun aWriteCompletedBeforeTheProcessDiedIsRescannedAtTheNextStart() = runBlocking {
        val music = temporary.newFolder("music")
        val work = temporary.newFolder("work")
        val file = LyricsAudioFixtures.mp3(music)
        writeAndDie(work, file, object : EmbeddedLyricsWriteHooks {
            override fun afterCommit(original: File) = throw SimulatedProcessDeath()
        })
        val repository = RecordingRepository()
        val rescanned = mutableListOf<String>()

        val pending = recovering(work, repository, rescanned).pending()

        assertTrue("Nothing to ask the user", pending.isEmpty())
        assertEquals(listOf(file.absolutePath), rescanned)
        assertEquals(listOf("track-7"), repository.invalidated.map { it.trackKey })
    }

    @Test fun aWriteThatNeverStartedNeedsNoRescan() = runBlocking {
        val music = temporary.newFolder("music")
        val work = temporary.newFolder("work")
        val file = LyricsAudioFixtures.mp3(music)
        writeAndDie(work, file, object : EmbeddedLyricsWriteHooks {
            override fun afterJournal(original: File) = throw SimulatedProcessDeath()
        })
        val repository = RecordingRepository()
        val rescanned = mutableListOf<String>()

        assertTrue(recovering(work, repository, rescanned).pending().isEmpty())

        assertTrue(rescanned.isEmpty())
        assertTrue(repository.invalidated.isEmpty())
    }

    @Test fun aCompleteWriteThatWasNeverSyncedIsOfferedInsteadOfPublished() = runBlocking {
        val music = temporary.newFolder("music")
        val work = temporary.newFolder("work")
        val file = LyricsAudioFixtures.mp3(music)
        // Every byte of the new file was written, but the process died before syncing it.
        writeAndDie(work, file, object : EmbeddedLyricsWriteHooks {
            override fun beforeSync(original: File) = throw SimulatedProcessDeath()
        })
        val repository = RecordingRepository()
        val rescanned = mutableListOf<String>()

        val pending = recovering(work, repository, rescanned).pending()

        assertEquals(listOf(EmbeddedLyricsRecoveryState.UNCONFIRMED), pending.map { it.state })
        assertTrue("Not published as a completed write", rescanned.isEmpty())
        assertTrue(repository.invalidated.isEmpty())
    }
    // --- Artwork-changing metadata edits, with no online feature involved -----------------------

    private fun artworkWriteAndDie(work: File, file: File, hooks: EmbeddedLyricsWriteHooks) {
        val writer = ArtworkMetadataFileWriter(work, hooks, PlaybackFileUsage())
        assertThrows(SimulatedProcessDeath::class.java) {
            writer.write(file, identity, emptyMap(),
                FrontArtworkChange.Replace(FrontArtworkImageData(EmbeddedArtworkFixtures.REPLACEMENT, "image/jpeg", 1, 1))) { true }
        }
    }

    private fun artworkRecovering(work: File, repository: LocalLyricsRepository, rescanned: MutableList<String>, settled: MutableList<String>) =
        AndroidFileWriteRecovering(
            context = mock(Context::class.java),
            repository = repository,
            recovery = EmbeddedLyricsRecovery(work, MetadataFileWriteLocks(), playback = PlaybackFileUsage()),
            io = Dispatchers.IO,
            rescan = { rescanned += it },
            metadataFileSettled = { settled += it }
        )

    @Test fun anArtworkWriteCompletedBeforeTheProcessDiedIsPublishedToTheLibraryAtTheNextStart() = runBlocking {
        val music = temporary.newFolder("music")
        val work = temporary.newFolder("work")
        val file = LyricsAudioFixtures.mp3(music)
        artworkWriteAndDie(work, file, object : EmbeddedLyricsWriteHooks {
            override fun afterCommit(original: File) = throw SimulatedProcessDeath()
        })
        val repository = RecordingRepository()
        val rescanned = mutableListOf<String>()
        val settled = mutableListOf<String>()

        val pending = artworkRecovering(work, repository, rescanned, settled).pending()

        assertTrue("Nothing to ask the user", pending.isEmpty())
        // Published as an artwork change (rescan, library and artwork refresh), not as lyrics.
        assertEquals(listOf(file.absolutePath), settled)
        assertTrue(rescanned.isEmpty())
        assertTrue(repository.invalidated.isEmpty())
    }

    @Test fun anInterruptedArtworkWriteIsOfferedAsSuchAndNotPublishedUntilSettled() = runBlocking {
        val music = temporary.newFolder("music")
        val work = temporary.newFolder("work")
        val file = LyricsAudioFixtures.mp3(music)
        // Every byte of the new file was written, but the process died before syncing it.
        artworkWriteAndDie(work, file, object : EmbeddedLyricsWriteHooks {
            override fun beforeSync(original: File) = throw SimulatedProcessDeath()
        })
        val repository = RecordingRepository()
        val rescanned = mutableListOf<String>()
        val settled = mutableListOf<String>()
        val recovering = artworkRecovering(work, repository, rescanned, settled)

        val item = recovering.pending().single()

        assertEquals(JournaledWriteOperation.ARTWORK, item.operation)
        assertEquals(EmbeddedLyricsRecoveryState.UNCONFIRMED, item.state)
        assertTrue("An unresolved file is never published as updated", settled.isEmpty() && rescanned.isEmpty())

        // Keeping the file as it is settles it: only then is it published.
        assertTrue(recovering.discard(item))
        assertEquals(listOf(file.absolutePath), settled)
        assertTrue(rescanned.isEmpty())
    }

    // --- Text-only metadata edits ---------------------------------------------------------------

    private fun textWriteAndDie(work: File, file: File, hooks: EmbeddedLyricsWriteHooks) {
        val writer = ArtworkMetadataFileWriter(work, hooks, PlaybackFileUsage())
        assertThrows(SimulatedProcessDeath::class.java) {
            writer.writeText(file, identity, mapOf(FieldKey.TITLE to MetadataTextEdit(listOf("Edited title")))) { true }
        }
    }

    private fun title(file: File) = MetadataTagIO.readTag(file)!!.getFirst(FieldKey.TITLE)

    @Test fun aTextWriteCompletedBeforeTheProcessDiedIsPublishedToTheLibraryAtTheNextStart() = runBlocking {
        val work = temporary.newFolder("work")
        val file = LyricsAudioFixtures.mp3(temporary.newFolder("music"))
        textWriteAndDie(work, file, object : EmbeddedLyricsWriteHooks {
            override fun afterCommit(original: File) = throw SimulatedProcessDeath()
        })
        val repository = RecordingRepository()
        val rescanned = mutableListOf<String>()
        val settled = mutableListOf<String>()

        assertTrue(artworkRecovering(work, repository, rescanned, settled).pending().isEmpty())

        assertEquals("Edited title", title(file))
        assertEquals(listOf(file.absolutePath), settled)
        assertTrue("Not published as lyrics", rescanned.isEmpty() && repository.invalidated.isEmpty())
    }

    @Test fun anInterruptedTextWriteIsOfferedAsAMetadataEditAndNotPublishedUntilSettled() = runBlocking {
        val work = temporary.newFolder("work")
        val file = LyricsAudioFixtures.mp3(temporary.newFolder("music"))
        textWriteAndDie(work, file, object : EmbeddedLyricsWriteHooks {
            override fun beforeSync(original: File) = throw SimulatedProcessDeath()
        })
        val settled = mutableListOf<String>()
        val recovering = artworkRecovering(work, RecordingRepository(), mutableListOf(), settled)

        val item = recovering.pending().single()

        assertEquals(JournaledWriteOperation.METADATA, item.operation)
        assertEquals(EmbeddedLyricsRecoveryState.UNCONFIRMED, item.state)
        assertTrue("An unresolved file is never published as updated", settled.isEmpty())
        assertTrue(recovering.discard(item))
        assertEquals(listOf(file.absolutePath), settled)
    }
}
