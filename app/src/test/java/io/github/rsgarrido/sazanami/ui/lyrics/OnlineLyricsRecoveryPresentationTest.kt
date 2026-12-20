package io.github.rsgarrido.sazanami.ui.lyrics

import io.github.rsgarrido.sazanami.data.EmbeddedLyricsRecoveryProblem
import io.github.rsgarrido.sazanami.data.EmbeddedLyricsRecoveryState
import io.github.rsgarrido.sazanami.online.lyricsearch.OnlineLyricsRecoveryOutcome
import io.github.rsgarrido.sazanami.online.lyricsearch.exportable
import io.github.rsgarrido.sazanami.online.lyricsearch.restorable
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** Successful, unresolved and failed recovery are never described alike. */
class OnlineLyricsRecoveryPresentationTest {
    private val outcomes = listOf(
        OnlineLyricsRecoveryOutcome.Restored,
        OnlineLyricsRecoveryOutcome.AlreadyResolved(writeCompleted = false),
        OnlineLyricsRecoveryOutcome.AlreadyResolved(writeCompleted = true),
        OnlineLyricsRecoveryOutcome.RestoreFailed,
        OnlineLyricsRecoveryOutcome.Exported,
        OnlineLyricsRecoveryOutcome.ExportFailed,
        OnlineLyricsRecoveryOutcome.Discarded,
        OnlineLyricsRecoveryOutcome.DiscardFailed
    ) + EmbeddedLyricsRecoveryProblem.entries.map { OnlineLyricsRecoveryOutcome.NotRestored(it) }

    @Test fun everyOutcomeHasItsOwnMessage() {
        val messages = outcomes.map(::recoveryOutcomeMessage)
        assertEquals(messages.size, messages.toSet().size)
    }

    @Test fun onlyCompletedOutcomesAreShownAsSuccess() {
        assertFalse(recoveryOutcomeIsProblem(OnlineLyricsRecoveryOutcome.Restored))
        assertFalse(recoveryOutcomeIsProblem(OnlineLyricsRecoveryOutcome.AlreadyResolved(true)))
        assertTrue(recoveryOutcomeIsProblem(OnlineLyricsRecoveryOutcome.RestoreFailed))
        EmbeddedLyricsRecoveryProblem.entries.forEach { assertTrue(recoveryOutcomeIsProblem(OnlineLyricsRecoveryOutcome.NotRestored(it))) }
    }

    @Test fun onlyAnInterruptedOrUnconfirmedWriteIsRestorableAndADamagedCopyIsNotExported() {
        assertEquals(
            setOf(EmbeddedLyricsRecoveryState.INTERRUPTED, EmbeddedLyricsRecoveryState.UNCONFIRMED),
            EmbeddedLyricsRecoveryState.entries.filter { it.restorable() }.toSet()
        )
        assertEquals(setOf(EmbeddedLyricsRecoveryState.BACKUP_DAMAGED), EmbeddedLyricsRecoveryState.entries.filterNot { it.exportable() }.toSet())
        val messages = EmbeddedLyricsRecoveryState.entries.map(::recoveryStateMessage)
        assertEquals(messages.size, messages.toSet().size)
    }
}
