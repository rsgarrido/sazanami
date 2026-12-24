package io.github.rsgarrido.sazanami.recovery

import android.net.Uri
import io.github.rsgarrido.sazanami.data.EmbeddedLyricsRecoveryItem
import io.github.rsgarrido.sazanami.data.EmbeddedLyricsRecoveryProblem
import io.github.rsgarrido.sazanami.data.EmbeddedLyricsRecoveryResult
import io.github.rsgarrido.sazanami.data.EmbeddedLyricsRecoveryState
import io.github.rsgarrido.sazanami.data.EmbeddedLyricsTargetIdentity
import io.github.rsgarrido.sazanami.data.JournaledWriteOperation
import java.util.concurrent.atomic.AtomicInteger
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** Recovery outcomes are reported as they happened, and nothing is restored without permission. */
class FileWriteRecoveryControllerTest {
    private val item = EmbeddedLyricsRecoveryItem(
        id = "journal-1",
        targetPath = "/storage/emulated/0/Music/synthetic.mp3",
        identity = EmbeddedLyricsTargetIdentity("content://media/external/audio/media/7", "track-7", "synthetic.mp3"),
        state = EmbeddedLyricsRecoveryState.INTERRUPTED,
        createdAtMillis = 1
    )

    private class FakeRecovering(var items: List<EmbeddedLyricsRecoveryItem>) : FileWriteRecovering {
        var restoreResult: EmbeddedLyricsRecoveryResult = EmbeddedLyricsRecoveryResult.Restored
        val restores = AtomicInteger()
        val discards = AtomicInteger()

        override suspend fun pending() = items

        override suspend fun restore(item: EmbeddedLyricsRecoveryItem): EmbeddedLyricsRecoveryResult {
            restores.incrementAndGet()
            if (restoreResult == EmbeddedLyricsRecoveryResult.Restored) items = emptyList()
            return restoreResult
        }

        override suspend fun export(item: EmbeddedLyricsRecoveryItem, destination: Uri) = true

        override suspend fun discard(item: EmbeddedLyricsRecoveryItem): Boolean {
            discards.incrementAndGet()
            items = emptyList()
            return true
        }
    }

    private fun recoveryTest(block: suspend (FileWriteRecoveryController, FakeRecovering) -> Unit) = runBlocking {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        try {
            val fake = FakeRecovering(listOf(item))
            val controller = FileWriteRecoveryController(scope, fake)
            controller.refresh()
            withTimeout(5_000) { controller.state.first { it.current == item } }
            block(controller, fake)
        } finally {
            scope.cancel()
        }
    }

    private suspend fun FileWriteRecoveryController.outcome(): FileWriteRecoveryOutcome =
        withTimeout(5_000) { state.first { !it.busy && it.outcome != null }.outcome!! }

    @Test fun anAuthorizedRestoreIsReportedAndTheItemResolved() = recoveryTest { controller, fake ->
        controller.restore(item.id, granted = true)
        assertEquals(FileWriteRecoveryOutcome.Restored, controller.outcome())
        assertEquals(1, fake.restores.get())
        assertNull(controller.state.value.current)
    }

    @Test fun withoutPermissionNothingIsRestoredAndTheItemRemains() = recoveryTest { controller, fake ->
        controller.restore(item.id, granted = false)
        assertEquals(FileWriteRecoveryOutcome.NotRestored(EmbeddedLyricsRecoveryProblem.PERMISSION_DENIED), controller.outcome())
        assertEquals(0, fake.restores.get())
        assertEquals(item, controller.state.value.current)
    }

    @Test fun refusedAndFailedRestoresAreReportedDistinctlyAndKeepTheItem() = recoveryTest { controller, fake ->
        fake.restoreResult = EmbeddedLyricsRecoveryResult.NotRestored(EmbeddedLyricsRecoveryProblem.CHANGED)
        controller.restore(item.id, granted = true)
        assertEquals(FileWriteRecoveryOutcome.NotRestored(EmbeddedLyricsRecoveryProblem.CHANGED), controller.outcome())
        assertEquals(item, controller.state.value.current)

        controller.dismissOutcome()
        fake.restoreResult = EmbeddedLyricsRecoveryResult.Failed
        controller.restore(item.id, granted = true)
        assertEquals(FileWriteRecoveryOutcome.RestoreFailed, controller.outcome())
        assertEquals(item, controller.state.value.current)
    }

    @Test fun postponingHidesTheItemWithoutRemovingIt() = recoveryTest { controller, fake ->
        controller.postpone(item.id)
        assertNull(controller.state.value.current)
        assertEquals(listOf(item), controller.state.value.items)
        assertEquals(0, fake.discards.get())
    }

    @Test fun discardingIsReportedAndRemovesTheItem() = recoveryTest { controller, fake ->
        controller.discard(item.id)
        assertEquals(FileWriteRecoveryOutcome.Discarded, controller.outcome())
        assertEquals(1, fake.discards.get())
        assertTrue(controller.state.value.items.isEmpty())
    }

    @Test fun anOutcomeRemembersWhichKindOfWriteItBelongedTo() =
        listOf(JournaledWriteOperation.ARTWORK, JournaledWriteOperation.METADATA).forEach(::assertOutcomeKeeps)

    private fun assertOutcomeKeeps(operation: JournaledWriteOperation) = runBlocking {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        try {
            val artwork = item.copy(id = "journal-other", operation = operation)
            val fake = FakeRecovering(listOf(artwork))
            val controller = FileWriteRecoveryController(scope, fake)
            controller.refresh()
            withTimeout(5_000) { controller.state.first { it.current == artwork } }

            controller.restore(artwork.id, granted = true)

            assertEquals(FileWriteRecoveryOutcome.Restored, controller.outcome())
            // The item is gone, but the outcome is still described as that kind of write's.
            assertNull(controller.state.value.current)
            assertEquals(operation, controller.state.value.outcomeOperation)
        } finally {
            scope.cancel()
        }
    }

    @Test fun aCancelledExportPickerDoesNothing() = recoveryTest { controller, _ ->
        controller.export(item.id, destination = null)
        assertNull(controller.state.value.outcome)
        assertEquals(item, controller.state.value.current)
    }
}
