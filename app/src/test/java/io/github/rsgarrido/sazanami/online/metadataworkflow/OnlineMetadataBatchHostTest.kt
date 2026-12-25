package io.github.rsgarrido.sazanami.online.metadataworkflow

import io.github.rsgarrido.sazanami.data.Song
import io.github.rsgarrido.sazanami.online.OnlineFeature
import io.github.rsgarrido.sazanami.online.OnlineMetadataBatchHost
import io.github.rsgarrido.sazanami.online.OnlineMetadataBatchOpening
import io.github.rsgarrido.sazanami.online.metadata.OnlineMetadataFeatureAvailability
import io.github.rsgarrido.sazanami.online.metadata.OnlineMetadataFixtures
import io.github.rsgarrido.sazanami.online.metadatabatch.OnlineMetadataBatchOutcome
import io.github.rsgarrido.sazanami.online.metadatabatch.OnlineMetadataBatchState
import io.github.rsgarrido.sazanami.online.metadatabatch.OnlineMetadataBatchStop
import io.github.rsgarrido.sazanami.online.metadatabatch.batchSource
import io.github.rsgarrido.sazanami.online.metadataplanning.OnlineMetadataPlanController
import io.github.rsgarrido.sazanami.online.metadataplanning.OnlinePlanFileStatus
import io.github.rsgarrido.sazanami.online.onlineClientTest
import java.io.File
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flowOf
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

/**
 * When a search for several songs is offered, opened and closed, and how the batch of the process is
 * shown, answered for and stopped from it, whatever becomes of the screen, the ViewModel or online access.
 */
class OnlineMetadataBatchHostTest {
    @get:Rule val temporary = TemporaryFolder()

    private val source = batchSource()
    private val written = OnlineMetadataBatchOutcome.WRITTEN
    private val notProcessed = OnlineMetadataBatchOutcome.NOT_PROCESSED

    private fun hostTest(
        accessGroupSize: Int = 500,
        needsAccess: (Song) -> Boolean = { false },
        block: suspend OnlineMetadataBatchWorkflowFixture.() -> Unit
    ) = batchWorkflowTest(temporary.root, source, accessGroupSize, needsAccess, block = block)

    /** Songs 1 to [count] with their titles selected and reviewed; nothing is confirmed. */
    private suspend fun OnlineMetadataBatchWorkflowFixture.reviewed(count: Int) = run {
        val numbers = IntArray(count) { it + 1 }
        shelve(*Array(count) { files.song(it + 1) })
        plan(*numbers)
        selectTitles(*numbers)
        review()
    }

    // --- Entry points ------------------------------------------------------------------------------------------

    @Test fun whereTheFeatureIsUnavailableNothingIsOfferedOrCreated() = onlineClientTest(temporary.root) { _ ->
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        try {
            val host = OnlineMetadataBatchHost(
                // What the release and benchmark builds decide.
                availability = OnlineMetadataFeatureAvailability.decide(false, null),
                policy = { error("The policy is never needed") },
                createWorkflow = { error("Nothing is ever created") },
                batches = OnlineMetadataBatches(),
                library = { error("The library is never read") },
                libraryChanges = flowOf(Unit),
                hasUnsavedEdits = { error("The editors are never asked") },
                scope = scope
            )
            assertNull(host.source)
            assertFalse(host.entryAvailable.value)
            assertEquals(OnlineMetadataBatchOpening.UNAVAILABLE, host.openAlbum("album"))
            assertEquals(OnlineMetadataBatchOpening.UNAVAILABLE, host.openSongs(listOf(OnlineMetadataFixtures.song())))
            host.act { error("There is no search to act on") }
            host.show()
            host.stopBatch()
            host.retryLibraryRefresh()
            assertNull(host.takeAccessRequest("batch-1", 0))
            delay(50)
            assertNull(host.view.value)
            assertNull(host.background.value)
        } finally {
            scope.cancel()
        }
    }

    @Test fun offeringItCreatesNothingAndOpeningItSendsNothing() = hostTest {
        shelve(files.song(1), files.song(2))
        assertSame(source, host.source)
        assertTrue(host.entryAvailable.first { it })
        assertEquals(0, created.get())
        assertNull("The process has no applier before that either", batches.applier)
        open(1, 2)
        open(1)
        assertEquals("Once", 1, created.get())
        assertSame(files.applier, batches.applier)
        delay(50)
        assertTrue(source.calls.isEmpty())
    }

    @Test fun theEntryPointsFollowTheAuthorizationOfExactlyWhatTheyDo() = hostTest {
        shelve(files.song(1))
        assertTrue(host.entryAvailable.first { it })
        files.env.policy.setFeatureEnabled(OnlineFeature.METADATA, false)
        assertFalse(host.entryAvailable.first { !it })
        assertEquals(OnlineMetadataBatchOpening.UNAVAILABLE, host.openSongs(files.library))
        assertEquals(0, created.get())
    }

    @Test fun openingIsRefusedWithoutTouchingAnythingElse() = hostTest {
        shelve(files.song(1))
        hasUnsavedEdits = true
        assertEquals("The editor's text comes first", OnlineMetadataBatchOpening.UNSAVED_CHANGES, host.openSongs(files.library))
        hasUnsavedEdits = false
        assertEquals(OnlineMetadataBatchOpening.UNAVAILABLE, host.openAlbum("no such album"))
        assertEquals(OnlineMetadataBatchOpening.UNAVAILABLE, host.openSongs(emptyList()))
        assertEquals("Not in the library any more", OnlineMetadataBatchOpening.UNAVAILABLE, host.openSongs(listOf(files.song(2))))
        assertEquals("None of it made anything", 0, created.get())

        files.library = List(OnlineMetadataPlanController.MAX_FILES + 1) { files.song(it + 1, File(files.music, "$it.flac")) }
        assertEquals("None is left out unasked", OnlineMetadataBatchOpening.TOO_MANY_SONGS, host.openSongs(files.library))
        delay(50)
        assertNull(view)
    }

    // --- Access to the files ----------------------------------------------------------------------------------------

    @Test fun eachGroupIsAskedForOnceHoweverOftenTheScreenIsMade() = hostTest(accessGroupSize = 2, needsAccess = { true }) {
        val review = reviewed(3)
        assertSame("Reviewing asks for nothing", OnlineMetadataBatchState.Idle, batches.current)
        confirm(review)
        val id = access.id
        assertEquals(0 to 2, access.group to access.groups)
        assertEquals(listOf(1L, 2L), host.takeAccessRequest(id, 0)?.map { it.id })
        // A rotated screen finds the request taken, and only the answer to it counts.
        assertNull(host.takeAccessRequest(id, 0))
        untilShown { (it?.batch as? OnlineMetadataBatchState.AwaitingAccess)?.wasRequested == true }
        host.onAccessResult("batch-0", 0, granted = true)
        host.onAccessResult(id, 1, granted = true)
        assertEquals(0, access.group)
        host.onAccessResult(id, 0, granted = true)
        host.onAccessResult(id, 0, granted = true)
        assertEquals("The second answer is not one to the next request", 1, access.group)
        assertEquals("One batch, asked for in parts", id, access.id)
        files.assertUntouched(1, 2, 3)
        assertEquals(listOf(3), answer(granted = false))
        assertEquals(mapOf(1 to written, 2 to written, 3 to OnlineMetadataBatchOutcome.PERMISSION_DENIED), files.outcomes(report()))
    }

    @Test fun closingBeforeAccessWasGrantedGivesTheBatchUpAndSaysSo() = hostTest(needsAccess = { true }) {
        confirm(reviewed(2))
        host.takeAccessRequest(access.id, 0)
        val id = access.id
        host.requestClose()
        untilShown { it?.batch is OnlineMetadataBatchState.Ended }
        assertEquals(OnlineMetadataBatchStop.CANCELLED, report().stop)
        host.onAccessResult(id, 0, granted = true)
        delay(50)
        files.assertUntouched(1, 2)
        assertNotNull("The search is still there to go on with", view?.session)
        host.requestClose()
        untilShown { it == null }
        assertSame("Seen", OnlineMetadataBatchState.Idle, batches.current)
    }

    @Test fun aScreenThatIsGoneForGoodGivesUpWhatHasNotBegun() = hostTest(needsAccess = { true }) {
        confirm(reviewed(1))
        host.leave()
        assertEquals(mapOf(1 to notProcessed), files.outcomes(report()))
        files.assertUntouched(1)
    }

    // --- Without the screen ----------------------------------------------------------------------------------------------

    @Test fun aBatchGoesOnInTheBackgroundWhereItCanBeShownAndStopped() = hostTest {
        val review = reviewed(3)
        val left = CompletableDeferred<Unit>()
        val stopped = CompletableDeferred<Unit>()
        files.afterCommit = {
            if (files.numberOf(it) == 1) {
                left.complete(Unit)
                files.waitFor { stopped.isCompleted }
            }
        }
        confirm(review)
        left.await()
        assertNull("It is shown, so nothing else has to tell of it", host.background.value)
        host.requestClose()
        untilShown { it == null }
        files.env.eventually { host.background.value is OnlineMetadataBatchState.Running }
        assertNull("The search ended with the screen", current)

        assertEquals("What is under way comes first", OnlineMetadataBatchOpening.SHOWS_BATCH, host.openSongs(files.library))
        untilShown { it?.batch is OnlineMetadataBatchState.Running && it.session == null }
        files.env.eventually { host.background.value == null }
        host.close()
        files.env.eventually { host.background.value != null }
        host.stopBatch()
        stopped.complete(Unit)

        val report = report()
        assertEquals("The file in progress is settled", mapOf(1 to written, 2 to notProcessed, 3 to notProcessed), files.outcomes(report))
        assertEquals(OnlineMetadataBatchStop.CANCELLED, report.stop)
        files.env.eventually { host.background.value is OnlineMetadataBatchState.Ended }
        host.show()
        untilShown { (it?.batch as? OnlineMetadataBatchState.Ended)?.report === report }
        host.backToSongs()
        untilShown { it == null }
        assertSame("There is no search to go back to, and nothing left to tell", OnlineMetadataBatchState.Idle, batches.current)
        files.env.eventually { host.background.value == null }
    }

    @Test fun whatBecameOfABatchOutlivesTheViewModelThatStartedIt() = hostTest {
        val review = reviewed(2)
        files.afterCommit = {
            if (files.numberOf(it) == 1) {
                files.screen.cancel()
                files.shown.isOpen = false
            }
        }
        confirm(review)
        val report = files.report()
        assertEquals(mapOf(1 to written, 2 to written), files.outcomes(report))

        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        try {
            val next = hostOf(scope)
            files.env.eventually { next.background.value is OnlineMetadataBatchState.Ended }
            assertNull("It is told of, and does not open by itself", next.view.value)
            next.show()
            files.env.eventually { next.view.value != null }
            assertSame(report, (next.view.value!!.batch as OnlineMetadataBatchState.Ended).report)
            assertNull(next.view.value!!.session)
            next.requestClose()
            files.env.eventually { next.view.value == null && next.background.value == null }
        } finally {
            scope.cancel()
        }
        assertEquals("Nothing was written for it", 2, files.commits.get())
    }

    // --- Online access ends ---------------------------------------------------------------------------------------------------

    @Test fun revocationEndsTheSearchAndTurningItOnAgainBringsNothingBack() = hostTest {
        val review = reviewed(2)
        files.setAccess(false)
        untilShown { it == null }
        assertNull(current)
        files.setAccess(true)
        assertTrue(host.entryAvailable.first { it })
        confirm(review)
        delay(50)
        assertNull(view)
        assertSame(OnlineMetadataBatchState.Idle, batches.current)
        files.assertUntouched(1, 2)
    }

    @Test fun revocationDuringABatchSettlesTheFileInProgressAndLeavesOnlyTheOutcomes() = hostTest {
        val review = reviewed(3)
        files.afterCommit = { if (files.numberOf(it) == 1) files.setAccess(false) }
        confirm(review)
        val report = files.report()
        assertEquals(mapOf(1 to written, 2 to notProcessed, 3 to notProcessed), files.outcomes(report))
        assertEquals(OnlineMetadataBatchStop.NOT_AUTHORIZED, report.stop)
        files.assertUntouched(2, 3)
        untilShown { it?.session == null && it?.batch is OnlineMetadataBatchState.Ended }
        assertNull("No proposal, match or selection is kept", current)
        assertTrue(files.discovery.state.value.groups.isEmpty())

        files.setAccess(true)
        delay(50)
        assertNull(current)
        assertSame("The outcomes stay until they were seen", report, (view!!.batch as OnlineMetadataBatchState.Ended).report)
        host.backToSongs()
        untilShown { it == null }
    }

    // --- The library ---------------------------------------------------------------------------------------------------------------

    @Test fun libraryChangesReachTheOpenSearchAndOnlyTheSongsTheyConcern() = hostTest {
        shelve(files.song(1), files.song(2), files.song(3))
        plan(1, 2, 3)
        selectTitles(1, 2)
        val kept = song(2)
        retitle(1)
        until { state -> state.discovery.groups.single().files.map { it.status }.first() == OnlinePlanFileStatus.CHANGED }
        assertEquals(keys(2), state.selection.written.map { it.key }.toSet())
        assertSame(kept.comparison, song(2).comparison)
        files.library = files.library.filter { it.id != 3L }
        libraryChanges.value++
        until { state -> state.discovery.groups.single().files.last().status == OnlinePlanFileStatus.MISSING }
        assertSame(kept.comparison, song(2).comparison)
    }

    @Test fun aLibraryThatCouldNotFollowIsToldApartAndRetriedWithoutWriting() = hostTest {
        val review = reviewed(2)
        files.whileRefreshing = { error("Synthetic") }
        confirm(review)
        val report = report()
        assertEquals("The files were written all the same", mapOf(1 to written, 2 to written), files.outcomes(report))
        assertTrue(report.publication.isIncomplete)
        assertEquals("They are done with in the open search", keys(1, 2), state.written)

        files.whileRefreshing = {}
        host.retryLibraryRefresh()
        files.env.eventually { (batches.current as? OnlineMetadataBatchState.Ended)?.report?.publication?.isIncomplete == false }
        assertEquals(files.outcomes(report), files.outcomes(files.report()))
        assertEquals("No file was written again", 2, files.commits.get())
        assertEquals(List(2) { listOf(1, 2) }, files.refreshed.toList())
    }
}
