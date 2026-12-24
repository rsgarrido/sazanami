package io.github.rsgarrido.sazanami.online.metadatabatch

import android.net.Uri
import io.github.rsgarrido.sazanami.data.BatchArtworkPreparer
import io.github.rsgarrido.sazanami.data.BatchMetadataExecutionResult
import io.github.rsgarrido.sazanami.data.BatchMetadataOperationController
import io.github.rsgarrido.sazanami.data.BatchMetadataOperationState
import io.github.rsgarrido.sazanami.data.BatchMetadataPlan
import io.github.rsgarrido.sazanami.data.BatchPlanExecutor
import io.github.rsgarrido.sazanami.data.BatchPostWriteStageResult
import io.github.rsgarrido.sazanami.data.BatchSuccessfulTargetRefresher
import io.github.rsgarrido.sazanami.data.BatchSuccessfulTargetScanner
import io.github.rsgarrido.sazanami.data.BatchTargetResult
import io.github.rsgarrido.sazanami.data.BatchTargetStatus
import io.github.rsgarrido.sazanami.data.PreparedBatchArtwork
import io.github.rsgarrido.sazanami.data.toBatchMetadataTargetId
import io.github.rsgarrido.sazanami.online.metadatabatch.OnlineMetadataBatchOutcome.NOT_PROCESSED
import io.github.rsgarrido.sazanami.online.metadatabatch.OnlineMetadataBatchOutcome.WRITTEN
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.atomic.AtomicInteger
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.mockito.Mockito.mock

/**
 * The batches of the metadata editor and of metadata found online in one process, with one slot and one
 * place for marks: at no time is there more than one of them, and neither touches the mark of the other.
 */
class OnlineMetadataBatchExclusionTest {
    @get:Rule val temporary = TemporaryFolder()

    private val refused = OnlineMetadataBatchConfirmation.Refused(OnlineMetadataBatchProblem.IN_PROGRESS)

    /** The metadata editor's batches. What they write is of no concern here, so that is scripted. */
    private class Editor(private val fixture: OnlineMetadataBatchFixture) {
        /** Called when no batch of the editor was found to be under way, right before one begins. */
        @Volatile var beforeBatch: () -> Unit = {}
        @Volatile var whilePreparing: suspend () -> Unit = {}
        @Volatile var whileWriting: suspend () -> Unit = {}
        @Volatile var whileScanning: suspend () -> Unit = {}
        private val ids = AtomicInteger()
        val operations = BatchMetadataOperationController(
            scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined),
            artworkPreparer = BatchArtworkPreparer {
                whilePreparing()
                PreparedBatchArtwork(byteArrayOf(1), "image/jpeg", 1, 1, "hash")
            },
            executor = BatchPlanExecutor { plan, songs, _, _, _ ->
                whileWriting()
                val results = plan.selectedTargets.map { BatchTargetResult(it, BatchTargetStatus.SUCCESS, resolvedSong = songs.single()) }
                BatchMetadataExecutionResult(plan, results, wasCancelled = false)
            },
            scanner = BatchSuccessfulTargetScanner {
                whileScanning()
                BatchPostWriteStageResult.Success
            },
            refresher = BatchSuccessfulTargetRefresher { BatchPostWriteStageResult.Success },
            interruptionStore = fixture.marks,
            slot = fixture.slot,
            idFactory = {
                beforeBatch()
                "editor-${ids.incrementAndGet()}"
            }
        )

        val state: BatchMetadataOperationState? get() = operations.state.value

        /** A batch for song 1. */
        fun begin(artwork: Uri? = null, asksForAccess: Boolean = false): Boolean {
            val song = fixture.songOf(1)
            val plan = BatchMetadataPlan(listOf(song.toBatchMetadataTargetId(null)), emptyMap(), artworkChange = null)
            return operations.begin(plan, listOf(song), artwork, asksForAccess)
        }

        suspend fun awaitEnd() = fixture.env.eventually { state is BatchMetadataOperationState.Complete }
    }

    @Test fun theEditorBeginsNothingWhileAnOnlineBatchIsUnderWay() = batchTest(temporary.root, needsAccess = { true }) {
        val editor = Editor(this)
        val begun = CopyOnWriteArrayList<Boolean>()
        fun attempt() {
            begun += editor.begin()
        }
        plan(song(1), song(2))
        selectTitles(1, 2)
        val id = confirm(review())
        attempt()
        applier.takeAccessRequest(id, 0)
        attempt()
        beforeCommit = { attempt() }
        afterCommit = {
            attempt()
            applier.stop()
            attempt()
        }
        whileScanning = {
            attempt()
            BatchPostWriteStageResult.Success
        }
        whileRefreshing = { attempt() }
        applier.onAccessResult(id, 0, granted = true)

        val report = report()
        assertEquals(mapOf(1 to WRITTEN, 2 to NOT_PROCESSED), outcomes(report))
        assertFalse(report.publication.isIncomplete)
        assertEquals("Twice for access, then prepared, written, stopped, scanned and refreshed", List(7) { false }, begun.toList())
        assertNull("Nothing is shown of it", editor.state)
        assertEquals(listOf("mark $id", "clear $id"), marks.log.toList())
        assertTrue("As soon as the other one ended", editor.begin())
        editor.awaitEnd()
    }

    @Test fun noOnlineBatchBeginsWhileOneOfTheEditorIsUnderWay() = batchTest(temporary.root) {
        val editor = Editor(this)
        plan(song(1))
        selectTitles(1)
        val review = review()
        val prepared = CompletableDeferred<Unit>()
        val written = CompletableDeferred<Unit>()
        val scanned = CompletableDeferred<Unit>()
        editor.whilePreparing = { prepared.await() }
        editor.whileWriting = { written.await() }
        editor.whileScanning = { scanned.await() }

        fun assertRefused(state: Class<out BatchMetadataOperationState>) {
            assertEquals(state, editor.state?.javaClass)
            assertEquals(refused, applier.confirm(review, review.required))
            assertTrue("It can still be confirmed later", applier.isCurrent(review))
            assertSame(OnlineMetadataBatchState.Idle, applier.state.value)
            assertEquals("editor-1", marks.active)
        }

        assertTrue(editor.begin(mock(Uri::class.java), asksForAccess = true))
        assertRefused(BatchMetadataOperationState.Preparing::class.java)
        prepared.complete(Unit)
        env.eventually { editor.state is BatchMetadataOperationState.AwaitingPermission }
        assertRefused(BatchMetadataOperationState.AwaitingPermission::class.java)
        assertNotNull(editor.operations.consumePermissionRequest("editor-1", 0))
        assertRefused(BatchMetadataOperationState.AwaitingPermission::class.java)
        editor.operations.onPermissionResult("editor-1", 0, granted = true)
        assertRefused(BatchMetadataOperationState.Running::class.java)
        editor.operations.cancel()
        assertTrue((editor.state as BatchMetadataOperationState.Running).cancellationRequested)
        assertRefused(BatchMetadataOperationState.Running::class.java)
        written.complete(Unit)
        env.eventually { editor.state is BatchMetadataOperationState.PostProcessing }
        assertRefused(BatchMetadataOperationState.PostProcessing::class.java)
        scanned.complete(Unit)
        editor.awaitEnd()
        assertUntouched(1)

        confirm(review)
        assertEquals(mapOf(1 to WRITTEN), outcomes(report()))
        assertEquals(listOf("mark editor-1", "clear editor-1", "mark batch-1", "clear batch-1"), marks.log.toList())
    }

    /** Both look first, and then begin: the one that comes second by then has to leave it. */
    @Test fun aStartBetweenTheOthersCheckAndItsBeginningWins() = batchTest(temporary.root) {
        val editor = Editor(this)
        plan(song(1))
        selectTitles(1)
        val review = review()
        val written = CompletableDeferred<Unit>()
        editor.whileWriting = { written.await() }
        beforeBatch = { assertTrue(editor.begin()) }
        assertEquals(refused, applier.confirm(review, review.required))
        assertTrue(applier.isCurrent(review))
        assertSame(OnlineMetadataBatchState.Idle, applier.state.value)
        assertEquals("editor-1", marks.active)
        beforeBatch = {}
        written.complete(Unit)
        editor.awaitEnd()
        editor.operations.dismiss()

        val followed = CompletableDeferred<Unit>()
        whileScanning = {
            followed.await()
            BatchPostWriteStageResult.Success
        }
        editor.beforeBatch = { confirm(review) }
        assertFalse(editor.begin())
        assertNull(editor.state)
        followed.complete(Unit)
        assertEquals(mapOf(1 to WRITTEN), outcomes(report()))
        assertTrue("Only the first one of the editor was marked", marks.log.none { it == "mark editor-2" })
    }

    @Test fun aLibraryRefreshIsRetriedOnlyBetweenBatchesAndKeepsOthersFromBeginning() = batchTest(temporary.root) {
        val editor = Editor(this)
        plan(song(1))
        selectTitles(1)
        whileRefreshing = { error("Synthetic") }
        val failed = apply()
        assertTrue(failed.publication.isIncomplete)

        val written = CompletableDeferred<Unit>()
        editor.whileWriting = { written.await() }
        assertTrue(editor.begin())
        assertFalse(applier.retryLibraryRefresh())
        assertEquals("To be retried later", OnlineMetadataBatchState.Ended(failed), applier.state.value)
        written.complete(Unit)
        editor.awaitEnd()

        val followed = CompletableDeferred<Unit>()
        whileRefreshing = { followed.await() }
        assertTrue(applier.retryLibraryRefresh())
        assertFalse(editor.begin())
        followed.complete(Unit)
        assertFalse(report().publication.isIncomplete)
        assertEquals("No file was written for it", 1, commits.get())
        assertTrue(editor.begin())
        editor.awaitEnd()
    }

    @Test fun aBatchThatIsGivenUpWithItsInterfaceLeavesRoomForTheOther() = batchTest(temporary.root, needsAccess = { true }) {
        val editor = Editor(this)
        plan(song(1))
        selectTitles(1)
        assertTrue(editor.begin(asksForAccess = true))
        editor.operations.cancelBeforeWriting()
        confirm(review())
        assertFalse(editor.begin())
        screen.cancel()
        env.eventually { applier.state.value is OnlineMetadataBatchState.Ended }
        assertTrue(editor.begin())
        editor.awaitEnd()
        assertUntouched(1)
    }
}
