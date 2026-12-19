package io.github.rsgarrido.sazanami.online.lyricsearch

import android.net.Uri
import io.github.rsgarrido.sazanami.data.EmbeddedLyricsRecoveryItem
import io.github.rsgarrido.sazanami.data.EmbeddedLyricsRecoveryProblem
import io.github.rsgarrido.sazanami.data.EmbeddedLyricsRecoveryResult
import io.github.rsgarrido.sazanami.data.EmbeddedLyricsRecoveryState
import io.github.rsgarrido.sazanami.data.EmbeddedLyricsTargetIdentity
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
class OnlineLyricsFileRecoveryControllerTest {
    private val item = EmbeddedLyricsRecoveryItem(
        id = "journal-1",
        targetPath = "/storage/emulated/0/Music/synthetic.mp3",
        identity = EmbeddedLyricsTargetIdentity("content://media/external/audio/media/7", "track-7", "synthetic.mp3"),
        state = EmbeddedLyricsRecoveryState.INTERRUPTED,
        createdAtMillis = 1
    )

    private class FakeRecovering(var items: List<EmbeddedLyricsRecoveryItem>) : OnlineLyricsFileRecovering {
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

    private fun recoveryTest(block: suspend (OnlineLyricsFileRecoveryController, FakeRecovering) -> Unit) = runBlocking {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        try {
            val fake = FakeRecovering(listOf(item))
            val controller = OnlineLyricsFileRecoveryController(scope, fake)
            controller.refresh()
            withTimeout(5_000) { controller.state.first { it.current == item } }
            block(controller, fake)
        } finally {
            scope.cancel()
        }
    }

    private suspend fun OnlineLyricsFileRecoveryController.outcome(): OnlineLyricsRecoveryOutcome =
        withTimeout(5_000) { state.first { !it.busy && it.outcome != null }.outcome!! }

    @Test fun anAuthorizedRestoreIsReportedAndTheItemResolved() = recoveryTest { controller, fake ->
        controller.restore(item.id, granted = true)
        assertEquals(OnlineLyricsRecoveryOutcome.Restored, controller.outcome())
        assertEquals(1, fake.restores.get())
        assertNull(controller.state.value.current)
    }

    @Test fun withoutPermissionNothingIsRestoredAndTheItemRemains() = recoveryTest { controller, fake ->
        controller.restore(item.id, granted = false)
        assertEquals(OnlineLyricsRecoveryOutcome.NotRestored(EmbeddedLyricsRecoveryProblem.PERMISSION_DENIED), controller.outcome())
        assertEquals(0, fake.restores.get())
        assertEquals(item, controller.state.value.current)
    }

    @Test fun refusedAndFailedRestoresAreReportedDistinctlyAndKeepTheItem() = recoveryTest { controller, fake ->
        fake.restoreResult = EmbeddedLyricsRecoveryResult.NotRestored(EmbeddedLyricsRecoveryProblem.CHANGED)
        controller.restore(item.id, granted = true)
        assertEquals(OnlineLyricsRecoveryOutcome.NotRestored(EmbeddedLyricsRecoveryProblem.CHANGED), controller.outcome())
        assertEquals(item, controller.state.value.current)

        controller.dismissOutcome()
        fake.restoreResult = EmbeddedLyricsRecoveryResult.Failed
        controller.restore(item.id, granted = true)
        assertEquals(OnlineLyricsRecoveryOutcome.RestoreFailed, controller.outcome())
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
        assertEquals(OnlineLyricsRecoveryOutcome.Discarded, controller.outcome())
        assertEquals(1, fake.discards.get())
        assertTrue(controller.state.value.items.isEmpty())
    }

    @Test fun aCancelledExportPickerDoesNothing() = recoveryTest { controller, _ ->
        controller.export(item.id, destination = null)
        assertNull(controller.state.value.outcome)
        assertEquals(item, controller.state.value.current)
    }
}
