package io.github.rsgarrido.sazanami.online.metadataworkflow

import io.github.rsgarrido.sazanami.data.ReviewedMetadataField
import io.github.rsgarrido.sazanami.data.resolveLibraryAlbums
import io.github.rsgarrido.sazanami.online.metadata.OnlineMetadataFixtures.credit
import io.github.rsgarrido.sazanami.online.metadata.OnlineMetadataFixtures.recordings
import io.github.rsgarrido.sazanami.online.metadata.OnlineMetadataFixtures.release
import io.github.rsgarrido.sazanami.online.metadata.OnlineMetadataFixtures.releaseId
import io.github.rsgarrido.sazanami.online.metadata.OnlineMetadataFixtures.track
import io.github.rsgarrido.sazanami.online.metadata.OnlineMetadataFixtures.trackId
import io.github.rsgarrido.sazanami.online.metadata.OnlineMetadataSelectionShortcut
import io.github.rsgarrido.sazanami.online.metadatabatch.OnlineMetadataBatchAcknowledgement
import io.github.rsgarrido.sazanami.online.metadatabatch.OnlineMetadataBatchOutcome
import io.github.rsgarrido.sazanami.online.metadatabatch.OnlineMetadataBatchProblem
import io.github.rsgarrido.sazanami.online.metadatabatch.OnlineMetadataBatchState
import io.github.rsgarrido.sazanami.online.metadatabatch.batchSource
import io.github.rsgarrido.sazanami.online.metadatabatch.stated
import io.github.rsgarrido.sazanami.online.metadatabatch.statedTrack
import io.github.rsgarrido.sazanami.online.metadataplanning.OnlineMetadataPlanStatus
import io.github.rsgarrido.sazanami.online.metadataplanning.OnlinePlanFileStatus
import io.github.rsgarrido.sazanami.online.metadataplanning.OnlineTrackMatchStatus
import io.github.rsgarrido.sazanami.online.metadatasearch.OnlineMetadataStep
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

/** What the user does in one search for several songs, from opening it to confirming what was selected. */
class OnlineMetadataBatchWorkflowTest {
    @get:Rule val temporary = TemporaryFolder()

    private val source = batchSource()
    private val title = ReviewedMetadataField.TITLE

    /** Release 1 has one clear track, one song in two places, and one of another length. Nothing on it is like song 4. */
    private fun scriptUnclearRelease() {
        source.lookup = {
            stated(
                statedTrack(1), track(3, recording = 3, title = "Song 3", credit = credit("Artist"), lengthMillis = 480_000L),
                statedTrack(5, title = "Song 2"), statedTrack(6, title = "Song 2")
            )
        }
    }

    // --- Albums and releases --------------------------------------------------------------------------------

    @Test fun eachAlbumIsSearchedForOnlyWhenAskedAndKeepsItsOwnRelease() = batchWorkflowTest(temporary.root, source) {
        shelve(files.song(1), files.song(2), files.song(11, folder = "Two"), files.song(12, folder = "Two"))
        open(1, 2, 11, 12)
        assertEquals(listOf(2, 2), state.discovery.groups.map { it.files.size })
        assertTrue("Opening sends nothing", source.calls.isEmpty())

        search(0)
        assertEquals(listOf("albums 0"), source.calls.toList())
        assertNull("No release is chosen for the user", group(0).selectedRelease)
        assertSame("The other album is not searched for along with it", OnlineMetadataStep.Idle, group(1).releases)

        choose(0, release = 2)
        assertEquals(releaseId(2), group(0).selectedRelease?.release?.id)
        assertNull(group(1).selectedRelease)
        search(1)
        choose(1, release = 1)
        assertEquals("Neither changes the other", listOf(releaseId(2), releaseId(1)), state.discovery.groups.map { it.selectedRelease?.release?.id })

        act { clearRelease(group(0).id) }
        assertNull(group(0).selectedRelease)
        assertTrue("What was found stays to choose from", group(0).releases is OnlineMetadataStep.Done)
        assertEquals(releaseId(1), group(1).selectedRelease?.release?.id)
    }

    @Test fun anAlbumIsOpenedWithAllOfItsSongsAndSelectedSongsWithoutTheOthers() = batchWorkflowTest(temporary.root, source) {
        shelve(files.song(1), files.song(2), files.song(3), files.song(11, folder = "Two"))
        openAlbum(resolveLibraryAlbums(files.library).single { it.songs.size == 3 }.key)
        assertEquals(keys(1, 2, 3), group().files.map { it.key }.toSet())
        assertEquals(1, state.discovery.groups.size)
        open(1, 3)
        assertEquals("Another opening starts over", keys(1, 3), group().files.map { it.key }.toSet())
    }

    // --- Matching ------------------------------------------------------------------------------------------------

    @Test fun acceptingTheSuggestionsConfirmsNothingUnclear() = batchWorkflowTest(temporary.root, source) {
        scriptUnclearRelease()
        shelve(files.song(1), files.song(2), files.song(3), files.song(4))
        open(1, 2, 3, 4)
        search()
        choose()
        assertEquals(
            listOf(
                OnlineTrackMatchStatus.STRONG, OnlineTrackMatchStatus.AMBIGUOUS, OnlineTrackMatchStatus.CONFLICT, OnlineTrackMatchStatus.UNMATCHED
            ),
            matching().files.map { it.assessment.status }
        )
        act { confirmSuggestions(group().id) }
        assertEquals(mapOf(1 to trackId(1), 2 to null, 3 to null, 4 to null), places())
        assertTrue(matching().files.first().mapping!!.isChosen)

        // Each of the others only by the user's own choice.
        act { assign(group().id, key(3), trackId(3)) }
        assertEquals(trackId(3), places()[3])
        assertTrue("What speaks against it is still told", matching().files[2].mapping!!.evidence.conflicting.isNotEmpty())
        act { unassign(group().id, key(3)) }
        assertNull(places()[3])
    }

    @Test fun aTakenTrackIsGivenToAnotherSongOnlyWhenTheUserSaysSoForBoth() = batchWorkflowTest(temporary.root, source) {
        shelve(files.song(1), files.song(2))
        open(1, 2)
        search()
        choose()
        val matched = mapOf(1 to trackId(1), 2 to trackId(2))
        act { assign(group().id, key(2), trackId(1)) }
        assertEquals("It is not simply taken", matched, places())
        act { assignInPlaceOf(group().id, occupant = key(2), file = key(1), track = trackId(1)) }
        assertEquals("Song 2 is not the one that has it", matched, places())
        act { assignInPlaceOf(group().id, occupant = key(1), file = "no such file", track = trackId(1)) }
        assertEquals("Nobody would get it", matched, places())
        act { assignInPlaceOf(group().id, occupant = key(1), file = key(2), track = trackId(1)) }
        assertEquals(mapOf(1 to null, 2 to trackId(1)), places())
    }

    // --- One song alone ---------------------------------------------------------------------------------------------

    @Test fun aSongFoundByItselfJoinsThePlanWithNothingSelectedOrWritten() = batchWorkflowTest(temporary.root, source) {
        source.lookup = { id ->
            if (id == releaseId(2)) stated(statedTrack(11), statedTrack(13), release = release(2)) else stated(statedTrack(1), statedTrack(2))
        }
        source.search = { _, _ -> recordings(13) }
        shelve(files.song(1), files.song(2), files.song(3))
        plan(1, 2, 3)
        selectTitles(1)
        val before = source.calls.size
        val planned = song(1)

        act { lookUp(key(3)) }
        assertEquals("Song 3 only", key(3), state.lookup?.session?.target?.track?.referenceKey)
        assertEquals("Looking is the user's own step", before, source.calls.size)
        lookUp(3, recording = 13, release = 2)
        assertEquals("Not used unless the user says so", 1, state.discovery.groups.size)
        act { useFinding() }
        until { it.lookup == null && it.discovery.groups.size == 2 }
        until { it.discovery.groups[1].plan is OnlineMetadataPlanStatus.Ready }

        assertTrue(group(1).isLookedUpAlone)
        assertEquals(releaseId(2), group(1).selectedRelease?.release?.id)
        assertEquals(mapOf(3 to trackId(13)), places(1))
        assertTrue("Found is not selected", song(3).comparison.selected.isEmpty() && !song(3).isIncluded)
        assertSame("What was decided for the others stays", planned.comparison, song(1).comparison)
        assertTrue(song(1).isIncluded)
        assertEquals("Its place on their release is not asked for any more", keys(1, 2), group(0).files.map { it.key }.toSet())
        files.assertUntouched(1, 2, 3)

        // From here on it is one of the batch.
        selectTitles(3)
        confirm(review())
        assertEquals(mapOf(1 to OnlineMetadataBatchOutcome.WRITTEN, 3 to OnlineMetadataBatchOutcome.WRITTEN), files.outcomes(report()))
        assertEquals("One publication for both", listOf(listOf(1, 3)), files.refreshed.toList())
    }

    @Test fun aSongFoundOnTheAlbumsOwnReleaseGetsAFreePlaceThereAndNoTakenOne() = batchWorkflowTest(temporary.root, source) {
        source.search = { _, _ -> recordings(1, 4) }
        shelve(files.song(1), files.song(2), files.song(7))
        open(1, 2, 7)
        search()
        choose()
        lookUp(7, recording = 1, release = 1)
        act { useFinding() }
        until { it.lookup?.handover == OnlineMetadataHandover.PLACE_TAKEN }
        assertEquals("Song 1 keeps it", mapOf(1 to trackId(1), 2 to trackId(2), 7 to null), places())

        act { clearRecording() }
        assertEquals("Said until the user goes on", OnlineMetadataHandover.NONE, state.lookup?.handover)
        lookUp(7, recording = 4, release = 1)
        act { useFinding() }
        until { it.lookup == null }
        assertEquals(1, state.discovery.groups.size)
        assertEquals(mapOf(1 to trackId(1), 2 to trackId(2), 7 to trackId(4)), places())
    }

    @Test fun twoSongsFoundByThemselvesToBeTheSameTrackAreNotWrittenWithoutBeingToldOf() = batchWorkflowTest(temporary.root, source) {
        source.lookup = { stated(statedTrack(11), statedTrack(13), release = release(2)) }
        source.search = { _, _ -> recordings(13) }
        shelve(files.song(1), files.song(2), files.song(3))
        open(1, 2, 3)
        listOf(2, 3).forEach { number ->
            lookUp(number, recording = 13, release = 2)
            act { useFinding() }
            until { state -> state.lookup == null && state.selection.songs.any { it.key == key(number) } }
        }
        assertEquals("Each in a plan of its own", 3, state.discovery.groups.size)
        selectTitles(2, 3)
        val both = review()
        assertEquals(keys(2, 3), both.sharingTrack)
        assertTrue(OnlineMetadataBatchAcknowledgement.REPEATS_TRACKS in both.required)
        act { (both.required - OnlineMetadataBatchAcknowledgement.REPEATS_TRACKS).forEach { acknowledge(both, it, true) } }
        assertFalse("Not without this one", confirming.canConfirm)
        act { confirm(both) }
        assertSame(OnlineMetadataBatchState.Idle, batches.current)

        act { dismiss(both) }
        act { setIncluded(keys(3), false) }
        assertFalse("One of them alone", OnlineMetadataBatchAcknowledgement.REPEATS_TRACKS in review().required)
        files.assertUntouched(1, 2, 3)
    }

    @Test fun leavingTheSearchForOneSongChangesNothing() = batchWorkflowTest(temporary.root, source) {
        shelve(files.song(1), files.song(2))
        plan(1, 2)
        selectTitles(1)
        val selection = state.selection
        lookUp(2, recording = 2, release = 1)
        act { closeLookup() }
        assertNull(state.lookup)
        assertSame(selection, state.selection)
        act { useFinding() }
        assertSame("There is nothing left to use", selection, state.selection)
    }

    // --- Selecting ----------------------------------------------------------------------------------------------------

    @Test fun nothingIsSelectedUntilTheUserDoesAndEveryShortcutKeepsToItsSongs() = batchWorkflowTest(temporary.root, source) {
        shelve(files.song(1), files.song(2), files.song(11, folder = "Two"), files.song(12, folder = "Two"))
        plan(1, 2, 11, 12)
        assertTrue(state.selection.songs.none { it.isIncluded || it.comparison.selected.isNotEmpty() })
        assertFalse(state.canReview)
        fun selected() = state.selection.songs.associate { it.entry.target.mediaStoreId.toInt() to it.comparison.selected.size }

        // One song.
        act { selectFields(keys(1), OnlineMetadataSelectionShortcut.MISSING) }
        assertTrue(song(1).comparison.selected.isNotEmpty())
        assertTrue("Only what the file has nothing for", song(1).comparison.selected.none { it.field == title })
        assertEquals(setOf(0), (selected() - 1).values.toSet())
        assertFalse("Selected, but the song is not included", state.canReview)

        // One album.
        act { selectFields(keys(11, 12), OnlineMetadataSelectionShortcut.ALL_AVAILABLE) }
        assertTrue(listOf(11, 12).all { number -> song(number).comparison.selected.any { it.field == title } })
        assertEquals(0, selected()[2])
        assertTrue(
            "One of several dates is the user's own choice",
            listOf(11, 12).all { number -> song(number).comparison.selected.none { it.field == ReviewedMetadataField.DATE } }
        )

        // Everything.
        act { setIncluded(keys(1, 2, 11, 12), true) }
        assertEquals("A song with nothing selected is not written", setOf(key(1), key(11), key(12)), state.selection.written.map { it.key }.toSet())
        assertTrue(state.canReview)
        act { selectFields(keys(1, 2, 11, 12), OnlineMetadataSelectionShortcut.NONE) }
        assertEquals(setOf(0), selected().values.toSet())
        assertFalse(state.canReview)
    }

    // --- Review ---------------------------------------------------------------------------------------------------------

    @Test fun aReviewIsConfirmedOnlyWithEverythingItAsksForAndHoldsTheSelectionMeanwhile() = batchWorkflowTest(
        temporary.root, source, needsAccess = { true }
    ) {
        shelve(files.song(1), files.song(2))
        plan(1, 2)
        act {
            selectFields(keys(1), OnlineMetadataSelectionShortcut.ALL_AVAILABLE)
            setIncluded(keys(1), true)
        }
        val review = review()
        assertTrue(OnlineMetadataBatchAcknowledgement.DIVIDES_ALBUM in review.required)
        assertFalse(confirming.canConfirm)
        act { confirm(review) }
        assertSame("Not without them", OnlineMetadataBatchState.Idle, batches.current)
        act { setIncluded(keys(2), true) }
        assertSame("Nothing changes while the user decides", review.selection, state.selection)

        act { dismiss(review) }
        assertSame(OnlineMetadataBatchDecision.None, state.decision)
        assertSame("Declining keeps what is selected", review.selection, state.selection)
        act { acknowledge(review, OnlineMetadataBatchAcknowledgement.DIVIDES_ALBUM, true) }
        act { confirm(review) }
        assertSame("A declined review is not confirmed", OnlineMetadataBatchState.Idle, batches.current)

        val again = review()
        again.required.forEach { act { acknowledge(again, it, true) } }
        assertTrue(confirming.canConfirm)
        act { acknowledge(again, again.required.first(), false) }
        assertFalse("It can be taken back", confirming.canConfirm)
        assertSame("Nobody was asked for access so far", OnlineMetadataBatchState.Idle, batches.current)
        confirm(again)
        assertTrue(batches.current is OnlineMetadataBatchState.AwaitingAccess)
        files.assertUntouched(1, 2)
    }

    @Test fun aReviewIsWithdrawnWithTheFilesItIsOf() = batchWorkflowTest(temporary.root, source) {
        shelve(files.song(1), files.song(2))
        plan(1, 2)
        selectTitles(1, 2)
        val review = review()
        retitle(2)
        val decision = until { it.decision is OnlineMetadataBatchDecision.NotReviewed }.decision
        assertEquals(OnlineMetadataBatchProblem.STALE_REVIEW, (decision as OnlineMetadataBatchDecision.NotReviewed).problem)
        confirm(review)
        assertSame(OnlineMetadataBatchState.Idle, batches.current)
        assertEquals(OnlinePlanFileStatus.CHANGED, group().files.single { it.key == key(2) }.status)
        assertTrue("Only the file concerned", song(1).isWritten)
    }

    @Test fun aLocalBatchInTheWayLeavesTheReviewToBeConfirmedLater() = batchWorkflowTest(temporary.root, source) {
        shelve(files.song(1))
        plan(1)
        selectTitles(1)
        val review = review()
        // As the metadata editor's own batches hold it.
        assertTrue(files.slot.take("editor"))
        confirm(review)
        assertEquals(OnlineMetadataBatchProblem.IN_PROGRESS, confirming.problem)
        assertSame(review, confirming.review)
        assertSame(OnlineMetadataBatchState.Idle, batches.current)
        files.assertUntouched(1)
        files.slot.release("editor")
        confirm(review)
        assertEquals(mapOf(1 to OnlineMetadataBatchOutcome.WRITTEN), files.outcomes(report()))
    }

    // --- After a batch --------------------------------------------------------------------------------------------------------

    @Test fun writtenSongsAreDoneWithAndTheOthersStayToBeDecidedOn() = batchWorkflowTest(
        temporary.root, source, needsAccess = { it.id == 2L }
    ) {
        shelve(files.song(1), files.song(2), files.song(3))
        plan(1, 2, 3)
        selectTitles(1, 2, 3)
        act { setIncluded(keys(3), false) }
        val undecided = song(3)
        // The library reads what was written again, as in the app.
        files.whileRefreshing = { retitle(1) }
        files.beforeCommit = { act { setIncluded(keys(3), true) } }
        confirm(review())
        assertEquals("Only what needs it", listOf(2), answer(granted = false))
        assertEquals(mapOf(1 to OnlineMetadataBatchOutcome.WRITTEN, 2 to OnlineMetadataBatchOutcome.PERMISSION_DENIED), files.outcomes(report()))

        assertEquals(keys(1), state.written)
        assertEquals("Whatever became of them", keys(1, 2), state.batched)
        until { state -> state.discovery.groups.single().files.first().status == OnlinePlanFileStatus.CHANGED }
        assertSame("Its own writes are no reason to give up the others", undecided.comparison, song(3).comparison)
        assertFalse("Nothing could be decided meanwhile", song(3).isIncluded)
        assertTrue("What was not written can be tried again", song(2).isWritten)
        assertTrue(state.canEdit)

        files.beforeCommit = {}
        host.backToSongs()
        act { setIncluded(keys(2), false) }
        act { setIncluded(keys(3), true) }
        confirm(review())
        assertEquals(mapOf(3 to OnlineMetadataBatchOutcome.WRITTEN), files.outcomes(report()))
        assertEquals("Of both batches", keys(1, 3), state.written)
        assertEquals("Of the last one", keys(3), state.batched)
        open(2, 3)
        assertTrue("Another search is about the files as they are now", state.written.isEmpty() && state.batched.isEmpty())
    }
}
