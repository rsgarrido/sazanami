package io.github.rsgarrido.sazanami.ui.tageditor

import io.github.rsgarrido.sazanami.data.AlbumArtworkFixtures
import io.github.rsgarrido.sazanami.data.AudioFileBaseline
import io.github.rsgarrido.sazanami.data.AudioFileRevision
import io.github.rsgarrido.sazanami.data.BatchArtworkReference
import io.github.rsgarrido.sazanami.data.BatchArtworkValue
import io.github.rsgarrido.sazanami.data.BatchEditIntent
import io.github.rsgarrido.sazanami.data.BatchMetadataField
import io.github.rsgarrido.sazanami.data.EditableSongTags
import io.github.rsgarrido.sazanami.data.OwnAudioFileWrite
import io.github.rsgarrido.sazanami.data.ReviewedSongTags
import io.github.rsgarrido.sazanami.data.Song
import io.github.rsgarrido.sazanami.data.membershipKey
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** The album and batch editor as the ViewModel owns it, whatever happens to the screen showing it. */
class BatchMetadataEditorControllerTest {
    private val songs = (1L..3L).map { AlbumArtworkFixtures.song(it, "Music/Album") }
    private val album = BatchMetadataEditorContext.Album("album", "Album", null)
    private val background = HeldWork()

    /** What the files hold now, by song id. */
    private val files = songs.associate { it.id to baseline(it.id) }.toMutableMap()
    private val albums = songs.associate { it.id to "Album" }.toMutableMap()
    private var failsToRead = false
    private val readable = mutableSetOf<String>()

    private fun baseline(modified: Long) = AudioFileBaseline(AudioFileRevision(100L, modified), "digest-$modified")

    private fun read(song: Song): ReviewedSongTags {
        if (failsToRead) error("Synthetic")
        return ReviewedSongTags(
            EditableSongTags(song.title, song.artist, albums.getValue(song.id), "1", "2001"), files.getValue(song.id)
        )
    }

    private fun controller() = BatchMetadataEditorController(
        CoroutineScope(SupervisorJob() + Dispatchers.Unconfined), ::read, readable::contains, background
    )

    private fun opened(selected: List<Song> = songs) = controller().also {
        assertTrue(it.prepare(selected, album))
        background.run()
        it.update(it.editor!!.set(BatchMetadataField.ALBUM, "Unsaved").clear(BatchMetadataField.COMMENT))
    }

    private val BatchMetadataEditorController.baselines get() = editor!!.targets.map { it.id.baseline }

    @Test fun theSelectionStaysWhileTracksAreReadAndEndsWithTheEditor() {
        val batch = controller()
        batch.startSelecting()
        val keys = songs.take(2).map(Song::membershipKey).toSet()
        batch.select(keys)
        assertTrue(batch.prepare(songs.take(2), BatchMetadataEditorContext.SongSelection))
        assertFalse("Only once", batch.prepare(songs, album))
        batch.stopSelecting()
        batch.select(emptySet())
        assertTrue(batch.isSelecting && batch.isPreparing)
        assertEquals(keys, batch.selectedKeys)
        background.run()
        assertFalse(batch.isSelecting || batch.isPreparing)
        assertEquals(listOf(files[1L], files[2L]), batch.baselines)
    }

    @Test fun tracksThatCannotBeReadLeaveTheSelectionOpen() {
        val batch = controller()
        batch.startSelecting()
        failsToRead = true
        batch.prepare(songs, album)
        background.run()
        assertTrue(batch.hasPreparationFailed && batch.isSelecting && !batch.isPreparing)
        assertNull(batch.editor)
        batch.onPreparationFailureShown()
        assertFalse(batch.hasPreparationFailed)
    }

    @Test fun ownWritesAdvanceOnlyTheirFilesEvenIfTheScreenStillHoldsTheOldState() {
        val batch = opened()
        val shown = batch.editor!!
        val written = AudioFileBaseline(AudioFileRevision(150L, 9_000L), contentSha256 = "written")
        val from = files.getValue(1L)
        batch.followOwnWrites(
            listOf(
                OwnAudioFileWrite(songs[0].membershipKey(), from, written),
                // The third file was not the reviewed one any more when it was written.
                OwnAudioFileWrite(songs[2].membershipKey(), AudioFileBaseline(AudioFileRevision(1L, 1L)), written)
            )
        )
        val expected = listOf(AudioFileBaseline(written.revision, "digest-1", "written"), files[2L], files[3L])
        assertEquals(expected, batch.baselines)
        // A keystroke handled with the state composed before the write.
        batch.update(shown.set(BatchMetadataField.GENRE, "Ambient"))
        assertEquals(expected, batch.baselines)
        val changes = batch.editor!!.plan().fieldChanges
        assertEquals(setOf(BatchMetadataField.ALBUM, BatchMetadataField.COMMENT, BatchMetadataField.GENRE), changes.keys)
    }

    @Test fun reviewingAgainReadsTheFilesAndKeepsOnlyExplicitChanges() {
        val batch = opened()
        val plan = batch.editor!!.replaceArtwork(BatchArtworkReference("image", "image")).plan()
        files[2L] = baseline(77L)
        albums[2L] = "Changed elsewhere"
        var opens = 0
        assertTrue(batch.prepare(songs.drop(1).take(1), batch.context, plan) { opens++ })
        assertEquals("The results stay until the files were read", 0, opens)
        background.run()
        assertEquals(1, opens)
        assertEquals(listOf(files[2L]), batch.baselines)
        assertEquals(plan.fieldChanges.mapValues { it.value.intent }, batch.editor!!.plan().fieldChanges.mapValues { it.value.intent })
        assertEquals(plan.artworkChange!!.intent, batch.editor!!.plan().artworkChange!!.intent)
        assertEquals(album, batch.context)
    }

    @Test fun whatIsEnteredWhileFilesAreReadAgainIsKept() {
        val batch = opened()
        batch.reload()
        batch.update(batch.editor!!.set(BatchMetadataField.GENRE, "Ambient"))
        background.run()
        assertEquals(
            setOf(BatchMetadataField.ALBUM, BatchMetadataField.COMMENT, BatchMetadataField.GENRE),
            batch.editor!!.plan().fieldChanges.keys
        )
    }

    @Test fun anEditorClosedWhileFilesAreReadAgainStaysClosed() {
        val batch = opened()
        batch.reload()
        batch.close()
        background.run()
        assertNull(batch.editor)
        assertFalse(batch.isPreparing)
        assertTrue("Another one can be opened", batch.prepare(songs, album))
    }

    @Test fun nothingIsOpenedForTracksThatAreGone() {
        val batch = opened()
        val before = batch.editor
        assertFalse(batch.prepare(emptyList(), album))
        assertTrue(batch.hasPreparationFailed)
        assertEquals(before, batch.editor)
    }

    // --- After the process ended ------------------------------------------------------------------------

    private fun BatchMetadataEditorController.savedState() =
        SavedEditorDrafts.decoded(SavedEditorDrafts(batch = saved()).encoded()!!)!!.batch!!

    private fun restored(saved: SavedBatchDraft, library: List<Song> = songs) = controller().also {
        it.restore(saved, library)
        background.run()
    }

    @Test fun explicitChangesComeBackForTheSameFiles() {
        val saved = opened().savedState()
        val batch = restored(saved)
        assertFalse(batch.needsReview)
        assertEquals(album, batch.context)
        val changes = batch.editor!!.plan().fieldChanges
        assertEquals(setOf(BatchMetadataField.ALBUM, BatchMetadataField.COMMENT), changes.keys)
        assertEquals(BatchEditIntent.Clear, changes.getValue(BatchMetadataField.COMMENT).intent)
    }

    @Test fun filesThatChangedOrAreGoneHaveToBeReviewedFirst() {
        val saved = opened().savedState()
        assertTrue("A track is gone", restored(saved, songs.drop(1)).needsReview)
        files[2L] = baseline(77L)
        val batch = restored(saved)
        assertTrue(batch.needsReview)
        assertTrue("It stays so if the process ends again", batch.savedState().needsReview)
        batch.reload()
        background.run()
        assertFalse(batch.needsReview)
        assertEquals("Unsaved", (batch.savedState().changes.first { it.field == "ALBUM" }).value)
    }

    @Test fun anImageIsUsedAgainOnlyWhileItCanBeRead() {
        val before = opened()
        before.chooseArtwork(BatchArtworkReference("content://image", "content://image"))
        val saved = before.savedState()

        val lost = restored(saved)
        assertTrue(lost.isArtworkChoiceLost)
        assertNull(lost.editor!!.plan().artworkChange)
        lost.chooseArtwork(BatchArtworkReference("content://other", "content://other"))
        assertFalse(lost.isArtworkChoiceLost)

        readable += "content://image"
        val kept = restored(saved)
        assertFalse(kept.isArtworkChoiceLost)
        assertEquals(
            BatchEditIntent.Set(BatchArtworkValue.Present(BatchArtworkReference("content://image", "content://image"))),
            kept.editor!!.plan().artworkChange!!.intent
        )
    }

    @Test fun anEditorThatWasUsedDoesNotGoBack() {
        val batch = opened()
        val saved = batch.savedState()
        batch.close()
        assertNull(batch.saved())
        batch.restore(saved, songs)
        background.run()
        assertNull(batch.editor)
    }

    @Test fun savedStateIsBoundedAndSurvivesNonsense() {
        assertNull(SavedEditorDrafts().encoded())
        assertNull(SavedEditorDrafts.decoded("not a draft"))
        val batch = opened()
        assertNotNull(SavedEditorDrafts(batch = batch.saved()).encoded())
        batch.update(batch.editor!!.set(BatchMetadataField.COMMENT, "x".repeat(SavedEditorDrafts.MAXIMUM_LENGTH)))
        assertNull(SavedEditorDrafts(batch = batch.saved()).encoded())
    }
}
