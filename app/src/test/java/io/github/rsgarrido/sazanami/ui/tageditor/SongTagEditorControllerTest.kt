package io.github.rsgarrido.sazanami.ui.tageditor

import android.net.Uri
import io.github.rsgarrido.sazanami.data.AlbumArtworkFixtures
import io.github.rsgarrido.sazanami.data.AudioFileBaseline
import io.github.rsgarrido.sazanami.data.AudioFileRevision
import io.github.rsgarrido.sazanami.data.EditableSongTags
import io.github.rsgarrido.sazanami.data.ReviewedSongTags
import io.github.rsgarrido.sazanami.data.Song
import io.github.rsgarrido.sazanami.data.TagEditorOutcome
import io.github.rsgarrido.sazanami.data.TagEditorResult
import kotlin.coroutines.CoroutineContext
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Runnable
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test
import org.mockito.Mockito.mock

/** Background work that runs only when the test says so. */
internal class HeldWork : CoroutineDispatcher() {
    private val waiting = ArrayDeque<Runnable>()
    override fun dispatch(context: CoroutineContext, block: Runnable) {
        waiting += block
    }
    fun run() {
        while (waiting.isNotEmpty()) waiting.removeFirst().run()
    }
}

/** The single editor as the ViewModel owns it: no screen is involved, as none has to exist. */
class SongTagEditorControllerTest {
    private val song = AlbumArtworkFixtures.song(1, "Music/Album")
    private val other = AlbumArtworkFixtures.song(2, "Music/Album")
    private val tags = EditableSongTags("Title", "Artist", "Album", "1", "2001")
    private val baseline = AudioFileBaseline(AudioFileRevision(10L, 20L, 30L), "reviewed", picturesDigest = "pictures")
    private val background = HeldWork()

    private class Write(val song: Song, val tags: EditableSongTags, val artwork: Uri?, val reviewed: ReviewedSongTags)

    private val writes = mutableListOf<Write>()
    private val published = mutableListOf<TagEditorOutcome>()
    private var reads = 0
    private var fileTags = tags
    private var fileBaseline = baseline
    private var result = TagEditorResult(TagEditorOutcome.SAVED)

    private fun controller(
        asksForAccess: Boolean = false,
        issue: TagEditorResult? = null,
        scope: CoroutineScope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined),
        saves: SongTagSaves = SongTagSaves(scope)
    ) = SongTagEditorController(
        scope = scope,
        read = { reads++; ReviewedSongTags(fileTags, fileBaseline) to issue },
        write = { song, edited, artwork, reviewed -> writes += Write(song, edited, artwork, reviewed); result },
        publish = { _, _, settled -> published += settled.outcome },
        asksForAccess = asksForAccess,
        saves = saves,
        ioDispatcher = background,
        newId = object { var next = 0; fun id() = "id-${++next}" }::id
    )

    private fun SongTagEditorController.openAndEdit() {
        assertTrue(open(song))
        background.run()
        edit(tags.copy(title = "Edited"))
    }

    private val SongTagEditorController.told get() = notices.map { it.result.outcome }

    @Test fun theFileIsReadOnceAndEditsAreMeasuredAgainstWhatWasRead() {
        val editor = controller()
        assertTrue(editor.open(song))
        assertNull("Still reading", editor.state!!.reviewed)
        editor.edit(tags.copy(title = "Too early"))
        editor.save()
        background.run()
        assertEquals(tags, editor.state!!.draft)
        assertFalse(editor.state!!.hasUnsavedChanges)

        val image = mock(Uri::class.java)
        editor.edit(tags.copy(title = "Edited"))
        editor.chooseArtwork(image)
        editor.setAdvancedExpanded(true)
        // What a recreated screen finds is this same state; nothing is read again for it.
        assertEquals("Edited", editor.state!!.draft!!.title)
        assertSame(image, editor.state!!.artworkUri)
        assertTrue(editor.state!!.isAdvancedExpanded)
        assertEquals(1, reads)

        editor.save()
        background.run()
        val write = writes.single()
        assertEquals(tags.copy(title = "Edited"), write.tags)
        assertSame(image, write.artwork)
        assertEquals(ReviewedSongTags(tags, baseline), write.reviewed)
    }

    @Test fun aSaveIsWrittenOnceHoweverOftenItIsAskedFor() {
        val editor = controller()
        editor.openAndEdit()
        repeat(3) { editor.save() }
        assertTrue(editor.state!!.save is SongTagSave.Writing)
        editor.edit(tags.copy(title = "Too late"))
        editor.requestClose()
        editor.discard()
        editor.reload()
        assertFalse(editor.open(other))
        assertEquals("Edited", editor.state!!.draft!!.title)
        background.run()
        editor.save()
        background.run()
        assertEquals(1, writes.size)
        assertNull("Saved, so it closed", editor.state)
        assertEquals(listOf(TagEditorOutcome.SAVED), published)
        assertEquals(listOf(TagEditorOutcome.SAVED), editor.told)
    }

    @Test fun aResultStaysUntilItWasShown() {
        val editor = controller()
        editor.openAndEdit()
        editor.save()
        background.run()
        val notice = editor.notices.single()
        editor.onNoticeShown("another")
        assertEquals(listOf(notice), editor.notices)
        editor.onNoticeShown(notice.id)
        assertTrue(editor.notices.isEmpty())
    }

    @Test fun aSaveOutlivesItsEditorAndTheNextOneTellsItsResult() {
        val saves = SongTagSaves(CoroutineScope(SupervisorJob() + Dispatchers.Unconfined))
        val closed = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
        val editor = controller(scope = closed, saves = saves)
        editor.openAndEdit()
        editor.save()
        closed.cancel()
        val next = controller(saves = saves)
        background.run()
        assertEquals(1, writes.size)
        assertEquals(listOf(TagEditorOutcome.SAVED), published)
        assertEquals(listOf(TagEditorOutcome.SAVED), next.told)
        next.onNoticeShown(next.notices.single().id)
        assertTrue("Told once", controller(saves = saves).notices.isEmpty())
    }

    @Test fun aSaveThatStillWaitsForAccessEndsWithItsEditor() {
        val saves = SongTagSaves(CoroutineScope(SupervisorJob() + Dispatchers.Unconfined))
        val closed = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
        val editor = controller(asksForAccess = true, scope = closed, saves = saves)
        editor.openAndEdit()
        editor.save()
        val request = editor.state!!.save!!.id
        editor.takeAccessRequest(request)
        closed.cancel()
        val next = controller(asksForAccess = true, saves = saves)
        next.onAccessResult(request, granted = true)
        background.run()
        assertTrue(writes.isEmpty() && published.isEmpty() && next.notices.isEmpty())
        assertNull(next.state)
    }

    @Test fun accessIsAskedForOnceAndAnsweredOnce() {
        val editor = controller(asksForAccess = true)
        editor.openAndEdit()
        editor.save()
        editor.save()
        val request = editor.state!!.save!!.id
        editor.onAccessResult(request, granted = true)
        assertTrue("Nothing was asked yet", writes.isEmpty() && editor.state!!.save is SongTagSave.AwaitingAccess)

        assertSame(song, editor.takeAccessRequest(request))
        assertNull("The screen that replaced the first one does not ask again", editor.takeAccessRequest(request))
        editor.onAccessResult("another request", granted = true)
        background.run()
        assertTrue(writes.isEmpty())

        editor.onAccessResult(request, granted = true)
        editor.onAccessResult(request, granted = true)
        background.run()
        editor.onAccessResult(request, granted = true)
        background.run()
        assertEquals(1, writes.size)
        assertEquals(listOf(TagEditorOutcome.SAVED), editor.told)
    }

    @Test fun deniedOrFailedRequestsWriteNothingAndKeepWhatWasEntered() {
        val editor = controller(asksForAccess = true)
        editor.openAndEdit()
        editor.save()
        val denied = editor.state!!.save!!.id
        editor.takeAccessRequest(denied)
        editor.onAccessResult(denied, granted = false)
        editor.onAccessResult(denied, granted = true)
        assertFalse(editor.state!!.isSaving)

        editor.save()
        val failed = editor.state!!.save!!.id
        editor.takeAccessRequest(failed)
        editor.onAccessRequestFailed(failed)
        background.run()
        assertTrue(writes.isEmpty() && published.isEmpty())
        assertEquals("Edited", editor.state!!.draft!!.title)
        assertEquals(listOf(TagEditorOutcome.PERMISSION_DENIED, TagEditorOutcome.PERMISSION_REQUEST_FAILED), editor.told)
    }

    @Test fun aRequestWhoseAnswerNeverCameCanBeGivenUp() {
        val editor = controller(asksForAccess = true)
        editor.openAndEdit()
        editor.save()
        val lost = editor.state!!.save!!.id
        editor.takeAccessRequest(lost)
        editor.requestClose()
        assertFalse(editor.state!!.isSaving)
        editor.onAccessResult(lost, granted = true)
        background.run()
        assertTrue(writes.isEmpty())
        assertNotNull(editor.state)
    }

    @Test fun aChangedFileIsNotWrittenAgainUntilItWasReloaded() {
        val editor = controller()
        editor.openAndEdit()
        result = TagEditorResult(TagEditorOutcome.FILE_CHANGED)
        editor.save()
        background.run()
        assertTrue(editor.state!!.isStale)
        assertEquals("What was entered stays in view", "Edited", editor.state!!.draft!!.title)
        assertEquals("The reviewed file is not silently exchanged", baseline, editor.state!!.reviewed!!.baseline)
        editor.save()
        background.run()
        assertEquals(1, writes.size)

        fileTags = tags.copy(artist = "Changed elsewhere")
        editor.reload()
        background.run()
        assertFalse(editor.state!!.isStale)
        assertEquals(fileTags, editor.state!!.draft)
        assertFalse(editor.state!!.hasUnsavedChanges)
    }

    @Test fun onlyARestorationOfItsOwnMovesTheReviewedFileOn() {
        val editor = controller()
        editor.openAndEdit()
        val restored = AudioFileBaseline(AudioFileRevision(10L, 99L), contentSha256 = "original")
        result = TagEditorResult(TagEditorOutcome.ARTWORK_RESTORED, settled = restored)
        editor.save()
        background.run()
        val expected = AudioFileBaseline(AudioFileRevision(10L, 99L), "reviewed", "original")
        assertEquals(expected, editor.state!!.reviewed!!.baseline)

        for (failure in listOf(TagEditorOutcome.ARTWORK_IN_USE, TagEditorOutcome.WRITE_FAILED, TagEditorOutcome.ARTWORK_RECOVERY_REQUIRED)) {
            result = TagEditorResult(failure)
            editor.save()
            background.run()
            assertEquals(failure.name, expected, editor.state!!.reviewed!!.baseline)
            assertEquals("Edited", editor.state!!.draft!!.title)
        }
        assertEquals("The library hears of every settled result", 4, published.size)
    }

    @Test fun closingAsksOnlyWhenSomethingWouldBeLost() {
        val editor = controller()
        editor.open(song)
        background.run()
        editor.requestClose()
        assertNull(editor.state)

        editor.openAndEdit()
        assertFalse("Unsaved changes are not replaced", editor.open(other))
        editor.requestClose()
        assertTrue(editor.state!!.isDiscardConfirmationVisible)
        editor.keepEditing()
        assertEquals("Edited", editor.state!!.draft!!.title)
        editor.requestClose()
        editor.discard()
        assertNull(editor.state)
        assertTrue(writes.isEmpty())
    }

    @Test fun aTrackThatCannotBeEditedIsNotSaved() {
        val editor = controller(issue = TagEditorResult(TagEditorOutcome.UNSUPPORTED_FORMAT, "wma"))
        editor.openAndEdit()
        editor.save()
        background.run()
        assertTrue(writes.isEmpty())
    }

    // --- After the process ended ------------------------------------------------------------------------

    private fun SavedSongTagDraft.throughSavedState() =
        SavedEditorDrafts.decoded(SavedEditorDrafts(song = this).encoded()!!)!!.song!!

    @Test fun aDraftComesBackForTheFileItWasEnteredForWithoutItsImageOrItsSave() {
        val before = controller(asksForAccess = true)
        before.openAndEdit()
        before.chooseArtwork(mock(Uri::class.java))
        before.save()
        before.takeAccessRequest(before.state!!.save!!.id)
        val saved = before.saved()!!.throughSavedState()

        reads = 0
        val after = controller(asksForAccess = true)
        after.restore(saved, listOf(other, song))
        val state = after.state!!
        assertSame(song, state.song)
        assertEquals("Edited", state.draft!!.title)
        assertEquals("The file reviewed then, not the one there now", ReviewedSongTags(tags, baseline), state.reviewed)
        assertNull(state.artworkUri)
        assertTrue(state.isArtworkChoiceLost)
        assertNull("The request is not made again", state.save)
        background.run()
        assertTrue(writes.isEmpty() && reads == 0)
        after.chooseArtwork(mock(Uri::class.java))
        assertFalse(after.state!!.isArtworkChoiceLost)
    }

    @Test fun anEditorFollowsAWriteOfItsFileThatItDidNotMake() {
        val editor = controller()
        editor.follow(song)
        assertNull("Nothing is opened by it", editor.state)
        editor.open(song)
        background.run()
        editor.setAdvancedExpanded(true)
        fileTags = tags.copy(title = "Found online")
        editor.follow(other)
        background.run()
        assertEquals("Another track's file", 1, reads)
        val written = song.copy(title = "Found online")
        editor.follow(written)
        background.run()
        assertEquals(2, reads)
        assertSame(written, editor.state!!.song)
        assertEquals("Found online", editor.state!!.draft!!.title)
        assertFalse("Nothing is left to save", editor.state!!.hasUnsavedChanges)
        assertTrue(editor.state!!.isAdvancedExpanded)
        assertTrue(writes.isEmpty())
    }

    @Test fun whatWasEnteredIsNeitherReplacedNorSavedOverAnotherWrite() {
        val editor = controller()
        editor.openAndEdit()
        editor.follow(song)
        background.run()
        assertEquals("Edited", editor.state!!.draft!!.title)
        assertTrue(editor.state!!.isStale)
        editor.save()
        background.run()
        assertTrue(writes.isEmpty())

        val saving = controller()
        saving.openAndEdit()
        saving.save()
        saving.follow(song)
        assertFalse("The save compares the file itself", saving.state!!.isStale)
        background.run()
        assertEquals(1, writes.size)
    }

    // --- After metadata found online was written -----------------------------------------------------------

    /** What another write leaves in the file. */
    private fun writeElsewhere(title: String) {
        fileTags = tags.copy(title = title)
        fileBaseline = baseline.copy(revision = AudioFileRevision(11L, 21L, 31L), metadataDigest = title)
    }

    private fun SongTagEditorController.openAndApplyOnline() {
        assertTrue(open(song))
        background.run()
        writeElsewhere("Found online")
        follow(song, isAppliedOnline = true)
        background.run()
    }

    @Test fun writtenMetadataIsShownAsSavedUntilSomethingIsEntered() {
        val editor = controller()
        assertTrue(editor.open(song))
        background.run()
        assertFalse("Reading a file is no success", editor.state!!.showsAppliedMetadata)
        writeElsewhere("Found online")
        editor.follow(song, isAppliedOnline = true)
        assertFalse("Not before what was written is shown", editor.state!!.showsAppliedMetadata)
        background.run()
        assertTrue(editor.state!!.showsAppliedMetadata)
        assertEquals("Found online", editor.state!!.draft!!.title)
        editor.setAdvancedExpanded(true)
        assertTrue(editor.state!!.showsAppliedMetadata)

        editor.edit(fileTags.copy(title = "Edited"))
        assertFalse(editor.state!!.showsAppliedMetadata)
        editor.edit(fileTags)
        assertTrue("Taken back", editor.state!!.showsAppliedMetadata)
        editor.chooseArtwork(mock(Uri::class.java))
        assertFalse(editor.state!!.showsAppliedMetadata)
        editor.requestClose()
        assertTrue("A change is still asked about", editor.state!!.isDiscardConfirmationVisible)
    }

    @Test fun closingAfterwardsNeitherUndoesNorRepeatsTheWrite() {
        val editor = controller()
        editor.openAndApplyOnline()
        assertNull("Nothing to keep for another process", editor.saved())
        editor.requestClose()
        background.run()
        assertNull(editor.state)
        assertTrue(writes.isEmpty() && published.isEmpty() && editor.told.isEmpty())
        assertTrue(editor.open(song))
        background.run()
        assertFalse("Another visit", editor.state!!.showsAppliedMetadata)
        assertEquals("Found online", editor.state!!.draft!!.title)
    }

    @Test fun changesAfterwardsAreSavedAgainstWhatWasWritten() {
        val editor = controller()
        editor.openAndApplyOnline()
        editor.edit(fileTags.copy(album = "Edited album"))
        editor.save()
        assertFalse(editor.state!!.showsAppliedMetadata)
        background.run()
        assertEquals(ReviewedSongTags(fileTags, fileBaseline), writes.single().reviewed)
        assertEquals("Found online", writes.single().tags.title)
        assertNull(editor.state)
    }

    @Test fun onlyASuccessfulWriteIsShownAsSaved() {
        val restored = controller()
        restored.openAndApplyOnline()
        // The next one had to be restored.
        restored.follow(song)
        background.run()
        assertFalse(restored.state!!.showsAppliedMetadata)

        val refused = controller()
        refused.openAndApplyOnline()
        val shown = reads
        refused.forgetApplied(other)
        assertTrue("Another track's", refused.state!!.showsAppliedMetadata)
        refused.forgetApplied(song)
        assertFalse("An earlier success is not the result of this one", refused.state!!.showsAppliedMetadata)
        assertEquals("The file is as it was", shown, reads)

        val unreadable = controller(issue = TagEditorResult(TagEditorOutcome.UNSUPPORTED_FORMAT))
        unreadable.openAndApplyOnline()
        assertFalse(unreadable.state!!.showsAppliedMetadata)
    }

    @Test fun aDraftBesideAnOnlineWriteIsOutdatedAndNothingIsClaimed() {
        val editor = controller()
        editor.openAndEdit()
        writeElsewhere("Found online")
        editor.follow(song, isAppliedOnline = true)
        background.run()
        assertEquals("Edited", editor.state!!.draft!!.title)
        assertTrue(editor.state!!.isStale)
        editor.edit(tags)
        assertFalse("What is shown is still not what the file holds", editor.state!!.showsAppliedMetadata)
        editor.reload()
        background.run()
        assertEquals("Found online", editor.state!!.draft!!.title)
        assertFalse(editor.state!!.showsAppliedMetadata)
    }

    // --- After writes an earlier interface began ------------------------------------------------------------

    @Test fun anEditorOpenedDuringAWriteShowsWhatItLeft() {
        val editor = controller()
        editor.open(song)
        background.run()
        editor.setAdvancedExpanded(true)
        writeElsewhere("Written meanwhile")
        editor.followSettled(listOf(other.filePath), listOf(song, other))
        background.run()
        assertEquals("Another file", 1, reads)
        val written = song.copy(title = "Written meanwhile")
        editor.followSettled(listOf(other.filePath, song.filePath), listOf(other, written))
        background.run()
        val shown = editor.state!!
        assertEquals("Read once for it", 2, reads)
        assertSame(written, shown.song)
        assertEquals("Written meanwhile", shown.draft!!.title)
        assertEquals(fileBaseline, shown.reviewed!!.baseline)
        assertTrue(shown.isAdvancedExpanded)
        assertFalse(shown.hasUnsavedChanges || shown.isStale || shown.showsAppliedMetadata)

        editor.followSettled(listOf(song.filePath), listOf(other, written))
        background.run()
        assertSame("It shows that already", shown, editor.state)
    }

    @Test fun whatWasReadDuringAWriteIsReadAgain() {
        val editor = controller()
        editor.open(song)
        writeElsewhere("Written meanwhile")
        val first = editor.state!!.id
        editor.followSettled(listOf(song.filePath), emptyList())
        assertFalse(first == editor.state!!.id)
        background.run()
        assertEquals("Written meanwhile", editor.state!!.draft!!.title)
        editor.requestClose()
        editor.followSettled(listOf(song.filePath), listOf(song))
        background.run()
        assertNull("Nothing is opened by it", editor.state)
    }

    @Test fun aSettledWriteNeverReplacesOrMisjudgesWhatWasEntered() {
        val editor = controller()
        editor.openAndEdit()
        // Its own file, as it was read: nothing to say about it.
        editor.followSettled(listOf(song.filePath), listOf(song))
        background.run()
        assertFalse(editor.state!!.isStale)
        writeElsewhere("Written meanwhile")
        editor.followSettled(listOf(song.filePath), listOf(song))
        // Entered while the file is read.
        editor.edit(tags.copy(title = "Edited further"))
        background.run()
        assertEquals("Edited further", editor.state!!.draft!!.title)
        assertTrue(editor.state!!.isStale)
        editor.save()
        background.run()
        assertTrue(writes.isEmpty())
    }

    @Test fun anAppliedResultOutlastsTheNewsOfItsOwnWrite() {
        val editor = controller()
        editor.open(song)
        background.run()
        writeElsewhere("Found online")
        // As they arrive: first the library's news, then the search's.
        editor.followSettled(listOf(song.filePath), listOf(song))
        editor.follow(song, isAppliedOnline = true)
        background.run()
        assertTrue(editor.state!!.showsAppliedMetadata)
        editor.followSettled(listOf(song.filePath), listOf(song))
        background.run()
        assertTrue(editor.state!!.showsAppliedMetadata)
    }

    @Test fun aWriteThatWasRunningOrDoneIsNeverKept() {
        val editor = controller()
        assertNull(editor.saved())
        editor.open(song)
        background.run()
        assertNull("Nothing was entered", editor.saved())
        editor.edit(tags.copy(title = "Edited"))
        val earlier = editor.saved()!!
        editor.save()
        assertNull("Being written", editor.saved())
        background.run()
        assertNull("Written", editor.saved())
        editor.restore(earlier, listOf(song))
        assertNull("An editor that was used does not go back", editor.state)
    }

    @Test fun aDraftOfATrackThatIsGoneIsReported() {
        val before = controller()
        before.openAndEdit()
        val after = controller()
        after.restore(before.saved()!!, listOf(other))
        assertNull(after.state)
        assertEquals(listOf(TagEditorOutcome.FILE_MISSING), after.told)
    }
}
