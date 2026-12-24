package io.github.rsgarrido.sazanami.ui.recovery

import io.github.rsgarrido.sazanami.data.EmbeddedLyricsRecoveryProblem
import io.github.rsgarrido.sazanami.data.EmbeddedLyricsRecoveryState
import io.github.rsgarrido.sazanami.data.JournaledWriteOperation
import io.github.rsgarrido.sazanami.recovery.FileWriteRecoveryOutcome
import io.github.rsgarrido.sazanami.recovery.exportable
import io.github.rsgarrido.sazanami.recovery.restorable
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** Successful, unresolved and failed recovery are never described alike. */
class FileWriteRecoveryPresentationTest {
    private val outcomes = listOf(
        FileWriteRecoveryOutcome.Restored,
        FileWriteRecoveryOutcome.AlreadyResolved(writeCompleted = false),
        FileWriteRecoveryOutcome.AlreadyResolved(writeCompleted = true),
        FileWriteRecoveryOutcome.RestoreFailed,
        FileWriteRecoveryOutcome.Exported,
        FileWriteRecoveryOutcome.ExportFailed,
        FileWriteRecoveryOutcome.Discarded,
        FileWriteRecoveryOutcome.DiscardFailed
    ) + EmbeddedLyricsRecoveryProblem.entries.map { FileWriteRecoveryOutcome.NotRestored(it) }

    @Test fun everyOutcomeHasItsOwnMessage() {
        val messages = outcomes.map { recoveryOutcomeMessage(it) }
        assertEquals(messages.size, messages.toSet().size)
    }

    @Test fun onlyCompletedOutcomesAreShownAsSuccess() {
        assertFalse(recoveryOutcomeIsProblem(FileWriteRecoveryOutcome.Restored))
        assertFalse(recoveryOutcomeIsProblem(FileWriteRecoveryOutcome.AlreadyResolved(true)))
        assertTrue(recoveryOutcomeIsProblem(FileWriteRecoveryOutcome.RestoreFailed))
        EmbeddedLyricsRecoveryProblem.entries.forEach { assertTrue(recoveryOutcomeIsProblem(FileWriteRecoveryOutcome.NotRestored(it))) }
    }

    @Test fun onlyAnInterruptedOrUnconfirmedWriteIsRestorableAndADamagedCopyIsNotExported() {
        assertEquals(
            setOf(EmbeddedLyricsRecoveryState.INTERRUPTED, EmbeddedLyricsRecoveryState.UNCONFIRMED),
            EmbeddedLyricsRecoveryState.entries.filter { it.restorable() }.toSet()
        )
        assertEquals(setOf(EmbeddedLyricsRecoveryState.BACKUP_DAMAGED), EmbeddedLyricsRecoveryState.entries.filterNot { it.exportable() }.toSet())
        val messages = EmbeddedLyricsRecoveryState.entries.map { recoveryStateMessage(it) }
        assertEquals(messages.size, messages.toSet().size)
    }

    @Test fun anInterruptedArtworkWriteIsNeverDescribedAsALyricsWrite() {
        val lyrics = JournaledWriteOperation.LYRICS
        val artwork = JournaledWriteOperation.ARTWORK
        assertNotEquals(recoveryTitle(lyrics), recoveryTitle(artwork))
        assertNotEquals(recoveryRestoreDetail(lyrics), recoveryRestoreDetail(artwork))
        assertNotEquals(
            recoveryStateMessage(EmbeddedLyricsRecoveryState.INTERRUPTED, lyrics),
            recoveryStateMessage(EmbeddedLyricsRecoveryState.INTERRUPTED, artwork)
        )
        val completed = FileWriteRecoveryOutcome.AlreadyResolved(writeCompleted = true)
        assertNotEquals(recoveryOutcomeMessage(completed, lyrics), recoveryOutcomeMessage(completed, artwork))
        // Messages that name no kind of write are shared, and stay distinct from each other.
        val artworkMessages = outcomes.map { recoveryOutcomeMessage(it, artwork) }
        assertEquals(artworkMessages.size, artworkMessages.toSet().size)
        val artworkStates = EmbeddedLyricsRecoveryState.entries.map { recoveryStateMessage(it, artwork) }
        assertEquals(artworkStates.size, artworkStates.toSet().size)
        assertEquals(
            recoveryOutcomeMessage(FileWriteRecoveryOutcome.Restored, lyrics),
            recoveryOutcomeMessage(FileWriteRecoveryOutcome.Restored, artwork)
        )
    }

    @Test fun eachKindOfInterruptedWriteHasItsOwnWording() {
        val kinds = JournaledWriteOperation.entries
        val completed = FileWriteRecoveryOutcome.AlreadyResolved(writeCompleted = true)
        assertEquals(kinds.size, kinds.map(::recoveryTitle).toSet().size)
        assertEquals(kinds.size, kinds.map(::recoveryRestoreDetail).toSet().size)
        assertEquals(kinds.size, kinds.map { recoveryStateMessage(EmbeddedLyricsRecoveryState.INTERRUPTED, it) }.toSet().size)
        assertEquals(kinds.size, kinds.map { recoveryOutcomeMessage(completed, it) }.toSet().size)
        kinds.forEach { kind ->
            val messages = outcomes.map { recoveryOutcomeMessage(it, kind) }
            assertEquals(kind.name, messages.size, messages.toSet().size)
        }
    }
}
