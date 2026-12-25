package io.github.rsgarrido.sazanami.ui.tageditor

import io.github.rsgarrido.sazanami.R
import io.github.rsgarrido.sazanami.data.BatchPostWriteStageStatus
import io.github.rsgarrido.sazanami.data.MetadataWritePhase
import io.github.rsgarrido.sazanami.data.MetadataWriteTimings
import io.github.rsgarrido.sazanami.data.ReviewedMetadataField
import io.github.rsgarrido.sazanami.data.toBatchMetadataTargetId
import io.github.rsgarrido.sazanami.online.OnlineMetadataBatchOpening
import io.github.rsgarrido.sazanami.online.metadata.OnlineMetadataFixtures
import io.github.rsgarrido.sazanami.online.metadata.OnlineMetadataFixtures.credit
import io.github.rsgarrido.sazanami.online.metadata.OnlineMetadataFixtures.track
import io.github.rsgarrido.sazanami.online.metadata.OnlineMetadataFixtures.trackId
import io.github.rsgarrido.sazanami.online.metadata.OnlineMetadataSelectionShortcut
import io.github.rsgarrido.sazanami.online.metadatabatch.OnlineMetadataBatchAccess
import io.github.rsgarrido.sazanami.online.metadatabatch.OnlineMetadataBatchAcknowledgement
import io.github.rsgarrido.sazanami.online.metadatabatch.OnlineMetadataBatchFile
import io.github.rsgarrido.sazanami.online.metadatabatch.OnlineMetadataBatchOutcome
import io.github.rsgarrido.sazanami.online.metadatabatch.OnlineMetadataBatchProblem
import io.github.rsgarrido.sazanami.online.metadatabatch.OnlineMetadataBatchProgress
import io.github.rsgarrido.sazanami.online.metadatabatch.OnlineMetadataBatchPublication
import io.github.rsgarrido.sazanami.online.metadatabatch.OnlineMetadataBatchReport
import io.github.rsgarrido.sazanami.online.metadatabatch.OnlineMetadataBatchState
import io.github.rsgarrido.sazanami.online.metadatabatch.OnlineMetadataBatchStop
import io.github.rsgarrido.sazanami.online.metadatabatch.batchSource
import io.github.rsgarrido.sazanami.online.metadatabatch.stated
import io.github.rsgarrido.sazanami.online.metadatabatch.statedTrack
import io.github.rsgarrido.sazanami.online.metadataplanning.OnlineMetadataPlanStatus
import io.github.rsgarrido.sazanami.online.metadataplanning.OnlinePlanFile
import io.github.rsgarrido.sazanami.online.metadataplanning.OnlinePlanFileStatus
import io.github.rsgarrido.sazanami.online.metadataplanning.OnlinePlanGroup
import io.github.rsgarrido.sazanami.online.metadatasearch.OnlineMetadataStep
import io.github.rsgarrido.sazanami.online.metadataworkflow.OnlineMetadataBatchDecision
import io.github.rsgarrido.sazanami.online.metadataworkflow.OnlineMetadataBatchView
import io.github.rsgarrido.sazanami.online.metadataworkflow.batchWorkflowTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

/** The wording, the states and the back steps of the search for several songs, without composing anything. */
class OnlineMetadataBatchPresentationTest {
    @get:Rule val temporary = TemporaryFolder()

    private val song = OnlineMetadataFixtures.song()
    private val done = BatchPostWriteStageStatus.SUCCESS

    private fun report(
        vararg outcomes: OnlineMetadataBatchOutcome,
        stop: OnlineMetadataBatchStop? = null,
        publication: OnlineMetadataBatchPublication = OnlineMetadataBatchPublication(done, done)
    ) = OnlineMetadataBatchReport(
        "batch-1", outcomes.map { OnlineMetadataBatchFile(song, it) }, stop, publication, MetadataWriteTimings(0, 0, 0L, 0L, 0L)
    )

    private fun progress(phase: MetadataWritePhase, isStopping: Boolean = false) =
        OnlineMetadataBatchProgress(2, emptyMap(), song, phase, isStopping)

    // --- Albums and tracks ---------------------------------------------------------------------------------------

    @Test fun eachAlbumSaysHowFarItIsByItself() = batchWorkflowTest(temporary.root) {
        val file = OnlinePlanFile(song.toBatchMetadataTargetId(null), OnlinePlanFileStatus.READING)
        val opening = OnlinePlanGroup(
            1L, "Album", listOf(file), null, OnlineMetadataStep.Idle, null, OnlineMetadataStep.Idle, OnlineMetadataPlanStatus.None
        )
        assertEquals(OnlineMetadataGroupProgress.READING, groupProgress(opening, emptySet()))
        assertTrue(groupIsBusy(opening))

        shelve(files.song(1), files.song(2), files.song(11, folder = "Two"))
        open(1, 2, 11)
        fun progress(written: Set<String> = emptySet()) = state.discovery.groups.map { groupProgress(it, written) }
        assertEquals(List(2) { OnlineMetadataGroupProgress.UNRESOLVED }, progress())
        assertEquals(R.string.online_metadata_batch_idle, groupMessage(group(), emptySet())?.res)
        search()
        assertEquals("Found is not chosen", OnlineMetadataGroupProgress.UNRESOLVED, progress().first())
        assertEquals(R.plurals.online_metadata_releases_found to 2, groupMessage(group(), emptySet())?.let { it.plural to it.quantity })
        choose()
        assertEquals(listOf(OnlineMetadataGroupProgress.INCOMPLETE, OnlineMetadataGroupProgress.UNRESOLVED), progress())
        assertEquals(R.string.online_metadata_batch_all_matched, groupMessage(group(), emptySet())?.res)
        act { unassign(group().id, key(2)) }
        assertEquals(R.plurals.online_metadata_batch_without_track to 1, groupMessage(group(), emptySet())?.let { it.plural to it.quantity })
        compare()
        assertEquals("A song is without a track", OnlineMetadataGroupProgress.INCOMPLETE, progress().first())
        act { assign(group().id, key(2), trackId(2)) }
        compare()
        assertEquals(listOf(OnlineMetadataGroupProgress.READY, OnlineMetadataGroupProgress.UNRESOLVED), progress())
        assertEquals("One is written, the other can be decided on", OnlineMetadataGroupProgress.READY, progress(keys(1)).first())
        assertEquals(OnlineMetadataGroupProgress.WRITTEN, progress(keys(1, 2)).first())
        assertEquals(R.string.online_metadata_batch_nothing_left, groupMessage(group(), keys(1, 2))?.res)
        assertEquals(listOf(true, true, true, false, false), OnlineMetadataGroupProgress.entries.map { it.isOpen })
    }

    @Test fun suggestedUnclearConflictingAndUnmatchedTracksAreToldApart() {
        val source = batchSource()
        source.lookup = {
            stated(
                statedTrack(1), track(3, recording = 3, title = "Song 3", credit = credit("Artist"), lengthMillis = 480_000L),
                statedTrack(5, title = "Song 2"), statedTrack(6, title = "Song 2")
            )
        }
        batchWorkflowTest(temporary.root, source) {
            shelve(files.song(1), files.song(2), files.song(3), files.song(4))
            open(1, 2, 3, 4)
            search()
            choose()
            fun states() = matching().files.map(::trackState)
            assertEquals(
                listOf(
                    OnlineMetadataTrackState.SUGGESTED, OnlineMetadataTrackState.AMBIGUOUS, OnlineMetadataTrackState.CONFLICT,
                    OnlineMetadataTrackState.UNMATCHED
                ), states()
            )
            assertEquals("All but the clear one need the user", listOf(false, true, true, true), states().map { it.needsAttention })
            act { confirmSuggestions(group().id) }
            act { assign(group().id, key(3), trackId(3)) }
            assertEquals(OnlineMetadataTrackState.CONFIRMED, states()[0])
            assertEquals("Never like one nothing speaks against", OnlineMetadataTrackState.CONFIRMED_DESPITE_CONFLICT, states()[2])
            act { unassign(group().id, key(1)) }
            assertEquals(OnlineMetadataTrackState.CLEARED, states()[0])
        }
        assertEquals(
            "Each in words of its own", OnlineMetadataTrackState.entries.size, OnlineMetadataTrackState.entries.map { it.labelRes }.toSet().size
        )
    }

    @Test fun filesThatFellOutSayWhy() {
        assertNull(fileProblemRes(OnlinePlanFileStatus.READY, isWritten = false))
        assertEquals(R.string.online_metadata_batch_file_changed, fileProblemRes(OnlinePlanFileStatus.CHANGED, isWritten = false))
        assertEquals(
            "Changed by this very search", R.string.online_metadata_batch_file_written,
            fileProblemRes(OnlinePlanFileStatus.CHANGED, isWritten = true)
        )
        assertEquals(R.string.online_metadata_batch_file_missing, fileProblemRes(OnlinePlanFileStatus.MISSING, isWritten = false))
        assertEquals(R.string.online_metadata_batch_file_unreadable, fileProblemRes(OnlinePlanFileStatus.UNREADABLE, isWritten = false))
    }

    // --- Decisions --------------------------------------------------------------------------------------------------

    @Test fun whatBecomesOfASongTakesBothDecisionsAndShortcutsAreOfferedOnlyWhereTheyDoSomething() = batchWorkflowTest(temporary.root) {
        shelve(files.song(1), files.song(2))
        plan(1, 2)
        assertEquals(OnlineMetadataSongDecision.NOTHING_SELECTED, songDecision(song(1)))
        assertEquals(
            "Nothing to clear yet", setOf(OnlineMetadataSelectionShortcut.ALL_AVAILABLE, OnlineMetadataSelectionShortcut.MISSING),
            usefulShortcuts(state.selection.songs)
        )
        assertFalse("Nothing was decided", losesDecisions(state, null))

        act { setIncluded(keys(1), true) }
        assertEquals(OnlineMetadataSongDecision.ONLY_INCLUDED, songDecision(song(1)))
        act { setSelected(key(2), proposal(2, ReviewedMetadataField.TITLE), true) }
        assertEquals(OnlineMetadataSongDecision.ONLY_SELECTED, songDecision(song(2)))
        selectTitles(1)
        assertEquals(OnlineMetadataSongDecision.WRITTEN, songDecision(song(1)))
        assertTrue(OnlineMetadataSelectionShortcut.NONE in usefulShortcuts(state.selection.songs))

        assertTrue(losesDecisions(state, group().id))
        assertFalse("Of another album", losesDecisions(state, group().id + 100))
        assertFalse("What was written is not lost", losesDecisions(state.copy(written = keys(1, 2)), null))
        assertTrue(losesDecisions(state.copy(written = keys(1)), null))
    }

    @Test fun aTrackTheUserChoseIsADecisionAndASuggestionIsNone() = batchWorkflowTest(temporary.root) {
        shelve(files.song(1), files.song(2))
        open(1, 2)
        search()
        choose()
        assertFalse(losesDecisions(state, null))
        act { assign(group().id, key(1), trackId(1)) }
        assertTrue(losesDecisions(state, null))
        assertFalse("Going back to the matches keeps them", losesDecisions(state, group().id, withMatches = false))
    }

    @Test fun closingBesideABatchLosesOnlyWhatWasDecidedForOtherAlbums() = batchWorkflowTest(temporary.root) {
        shelve(files.song(1), files.song(2), files.song(11, folder = "Two"))
        plan(1, 2, 11)
        selectTitles(1)
        act { setSelected(key(2), proposal(2, ReviewedMetadataField.TITLE), true) }
        fun loses(batch: OnlineMetadataBatchState) = closingLosesDecisions(OnlineMetadataBatchView(batch, state))
        val awaiting = OnlineMetadataBatchState.AwaitingAccess(OnlineMetadataBatchAccess("batch-1", 0, 1, listOf(song)), wasRequested = true)
        val running = OnlineMetadataBatchState.Running("batch-1", progress(MetadataWritePhase.COMMITTING))
        assertTrue("Nothing is confirmed yet", loses(OnlineMetadataBatchState.Idle))

        confirm(review())
        val ended = OnlineMetadataBatchState.Ended(report())
        assertEquals(keys(1), state.batched)
        assertFalse("What the batch left out of its album was left out on purpose", loses(running) || loses(ended))
        act { setIncluded(keys(11), true) }
        assertTrue("The other album was not part of it", loses(running) && loses(ended))
        assertFalse("Giving up the batch keeps the search", loses(awaiting))
        assertFalse("There is no search any more", closingLosesDecisions(OnlineMetadataBatchView(ended, null)))
    }

    // --- Back ------------------------------------------------------------------------------------------------------------

    @Test fun backGoesOneStepAndNeverPastABatchOrAReview() = batchWorkflowTest(temporary.root) {
        shelve(files.song(1), files.song(2))
        plan(1, 2)
        selectTitles(1)
        fun back(
            batch: OnlineMetadataBatchState = OnlineMetadataBatchState.Idle,
            decision: OnlineMetadataBatchDecision = OnlineMetadataBatchDecision.None,
            hasSession: Boolean = true,
            isChoosingTrack: Boolean = false,
            isFromGroups: Boolean = false,
            showsAlbum: Boolean = true
        ) = onlineMetadataBatchBack(
            OnlineMetadataBatchView(batch, state.copy(decision = decision).takeIf { hasSession }),
            if (showsAlbum) group() else null, isChoosingTrack, isFromGroups
        )

        val awaiting = OnlineMetadataBatchState.AwaitingAccess(OnlineMetadataBatchAccess("batch-1", 0, 1, listOf(song)), wasRequested = true)
        val running = OnlineMetadataBatchState.Running("batch-1", progress(MetadataWritePhase.COMMITTING))
        val ended = OnlineMetadataBatchState.Ended(report(OnlineMetadataBatchOutcome.WRITTEN))
        assertEquals(OnlineMetadataBatchBack.STOP_WAITING, back(awaiting))
        assertEquals("It goes on", OnlineMetadataBatchBack.HIDE, back(running))
        assertEquals(OnlineMetadataBatchBack.HIDE, back(running, hasSession = false))
        assertEquals(OnlineMetadataBatchBack.TO_SONGS, back(ended))
        assertEquals("The search ended meanwhile", OnlineMetadataBatchBack.CLOSE, back(ended, hasSession = false))
        assertEquals(OnlineMetadataBatchBack.STAY, back(decision = OnlineMetadataBatchDecision.Reviewing(state.selection)))
        assertEquals(OnlineMetadataBatchBack.CLOSE_TRACKS, back(isChoosingTrack = true))
        assertEquals(OnlineMetadataBatchBack.TO_GROUPS, back(isFromGroups = true))
        assertEquals(OnlineMetadataBatchBack.CLOSE, back(showsAlbum = false))
        assertEquals(OnlineMetadataBatchBack.TO_MATCHES, back())
        val review = review()
        assertEquals(
            OnlineMetadataBatchBack.DISMISS_REVIEW, back(decision = OnlineMetadataBatchDecision.Confirming(review), isChoosingTrack = true)
        )
        act { dismiss(review) }
        act { discardPlan(group().id) }
        assertEquals(OnlineMetadataBatchBack.TO_RELEASES, back())
        act { clearRelease(group().id) }
        assertEquals(OnlineMetadataBatchBack.CLOSE, back())
        act { lookUp(key(1)) }
        assertEquals(OnlineMetadataBatchBack.IN_LOOKUP, back(isChoosingTrack = true))
    }

    // --- The batch and what became of it --------------------------------------------------------------------------------------

    @Test fun aWrittenFileIsToldApartFromALibraryThatDidNotFollow() {
        val pending = OnlineMetadataBatchPublication(done, BatchPostWriteStageStatus.FAILED)
        val unpublished = report(OnlineMetadataBatchOutcome.WRITTEN, OnlineMetadataBatchOutcome.UNCHANGED, publication = pending)
        assertEquals("The files are as confirmed", R.string.online_metadata_batch_result_done, resultTitleRes(unpublished))
        assertEquals(R.string.online_metadata_batch_library_pending, publicationRes(unpublished))
        assertEquals(R.string.online_metadata_batch_library_done, publicationRes(report(OnlineMetadataBatchOutcome.WRITTEN)))
        val refused = report(OnlineMetadataBatchOutcome.STALE, publication = OnlineMetadataBatchPublication.NOT_REQUIRED)
        assertNull("Nothing changed for it to follow", publicationRes(refused))
        assertEquals(R.string.online_metadata_batch_result_nothing, resultTitleRes(refused))
        assertEquals(
            R.string.online_metadata_batch_result_partly,
            resultTitleRes(report(OnlineMetadataBatchOutcome.WRITTEN, OnlineMetadataBatchOutcome.NOT_PROCESSED))
        )
    }

    @Test fun everyOutcomeReasonAndRequestHasWordsOfItsOwn() {
        fun assertDistinct(resources: List<Int>) = assertEquals(resources.size, resources.toSet().size)
        assertDistinct(OnlineMetadataBatchOutcome.entries.map(::batchOutcomeRes))
        assertDistinct(OnlineMetadataBatchStop.entries.map { stopRes(it)!! })
        assertDistinct(OnlineMetadataBatchProblem.entries.map(::problemRes))
        assertDistinct(OnlineMetadataBatchAcknowledgement.entries.map(::acknowledgementRes))
        assertNull("Every file had its turn", stopRes(null))
        assertEquals(
            setOf(OnlineMetadataBatchOutcome.WRITTEN, OnlineMetadataBatchOutcome.UNCHANGED),
            OnlineMetadataBatchOutcome.entries.filterNot { it.isProblem }.toSet()
        )
        assertEquals(
            setOf(OnlineMetadataBatchOpening.OPENED, OnlineMetadataBatchOpening.SHOWS_BATCH),
            OnlineMetadataBatchOpening.entries.filter { openingProblemRes(it) == null }.toSet()
        )
    }

    @Test fun stoppingIsToldUntilTheLibraryIsBroughtInLine() {
        assertEquals(R.string.online_metadata_batch_preparing, progressMessage(progress(MetadataWritePhase.PREPARING)).res)
        assertEquals(R.string.online_metadata_batch_committing, progressMessage(progress(MetadataWritePhase.COMMITTING)).res)
        assertEquals(R.string.online_metadata_batch_stopping, progressMessage(progress(MetadataWritePhase.COMMITTING, isStopping = true)).res)
        assertEquals(R.string.online_metadata_batch_publishing, progressMessage(progress(MetadataWritePhase.PUBLISHING, isStopping = true)).res)
    }

    @Test fun aWindowIsShortForTheTextItHasToHold() {
        assertTrue("A phone held sideways", isShortWindow(400f, 1f))
        assertFalse(isShortWindow(800f, 1f))
        assertTrue("The same window with text of twice the size", isShortWindow(800f, 2f))
        assertFalse("Smaller text gains nothing", isShortWindow(480f, 0.8f))
    }
}
