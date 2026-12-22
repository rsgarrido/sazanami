package io.github.rsgarrido.sazanami.ui.recovery

import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertTextContains
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isDialog
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.test.ext.junit.runners.AndroidJUnit4
import io.github.rsgarrido.sazanami.R
import io.github.rsgarrido.sazanami.data.EmbeddedLyricsRecoveryItem
import io.github.rsgarrido.sazanami.data.EmbeddedLyricsRecoveryProblem
import io.github.rsgarrido.sazanami.data.EmbeddedLyricsRecoveryState
import io.github.rsgarrido.sazanami.data.EmbeddedLyricsTargetIdentity
import io.github.rsgarrido.sazanami.data.JournaledWriteOperation
import io.github.rsgarrido.sazanami.recovery.FileWriteRecoveryOutcome
import io.github.rsgarrido.sazanami.recovery.FileWriteRecoveryState
import io.github.rsgarrido.sazanami.testing.EnglishComposeTestActivity
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/** The recovery dialog offers only what each state allows, and nothing happens without a tap. */
@RunWith(AndroidJUnit4::class)
class FileWriteRecoveryDialogTest {
    @get:Rule val compose = createAndroidComposeRule<EnglishComposeTestActivity>()

    private val actions = mutableListOf<String>()
    private val state = mutableStateOf(FileWriteRecoveryState())

    private fun text(id: Int) = compose.activity.getString(id)

    private fun inDialog(id: Int) = compose.onNode(hasText(text(id)) and hasAnyAncestor(isDialog()))

    private fun item(state: EmbeddedLyricsRecoveryState) = EmbeddedLyricsRecoveryItem(
        id = "journal-1",
        targetPath = "/storage/emulated/0/Music/01 Tide.mp3",
        identity = EmbeddedLyricsTargetIdentity("content://media/external/audio/media/7", "track-7", "01 Tide.mp3"),
        state = state,
        createdAtMillis = 1
    )

    private fun show() {
        compose.setContent {
            FileWriteRecoveryDialog(
                state = state.value,
                onRestore = { actions += "restore:${it.id}" },
                onExport = { actions += "export:${it.id}" },
                onPostpone = { actions += "later:${it.id}" },
                onDiscard = { actions += "discard:${it.id}" },
                onDismissOutcome = { actions += "dismiss" }
            )
        }
    }

    @Test fun anInterruptedWriteOffersRestoreExportLaterAndDiscard() {
        state.value = FileWriteRecoveryState(items = listOf(item(EmbeddedLyricsRecoveryState.INTERRUPTED)))
        show()
        inDialog(R.string.online_lyrics_recovery_interrupted).assertExists()
        compose.onNode(hasText(compose.activity.getString(R.string.online_lyrics_recovery_file, "01 Tide.mp3"))).assertExists()
        compose.onNodeWithTag(FileWriteRecoveryExportTag).assertExists()
        compose.runOnIdle { assertTrue("Nothing happens without a tap", actions.isEmpty()) }

        // Restoring needs its own confirmation before any permission is requested.
        compose.onNodeWithTag(FileWriteRecoveryRestoreTag).performClick()
        inDialog(R.string.online_lyrics_recovery_restore_detail).assertExists()
        compose.runOnIdle { assertTrue(actions.isEmpty()) }
        inDialog(R.string.online_lyrics_recovery_restore).performClick()
        compose.runOnIdle { assertEquals(listOf("restore:journal-1"), actions) }
    }

    @Test fun anInterruptedArtworkWriteIsDescribedAsSuch() {
        val artwork = item(EmbeddedLyricsRecoveryState.INTERRUPTED).copy(operation = JournaledWriteOperation.ARTWORK)
        state.value = FileWriteRecoveryState(items = listOf(artwork))
        show()
        inDialog(R.string.file_recovery_artwork_title).assertExists()
        inDialog(R.string.file_recovery_artwork_interrupted).assertExists()
        inDialog(R.string.online_lyrics_recovery_title).assertDoesNotExist()

        compose.onNodeWithTag(FileWriteRecoveryRestoreTag).performClick()
        inDialog(R.string.file_recovery_artwork_restore_detail).assertExists()
        inDialog(R.string.online_lyrics_recovery_restore).performClick()
        compose.runOnIdle { assertEquals(listOf("restore:journal-1"), actions) }

        // Once resolved, the outcome keeps the artwork wording.
        state.value = FileWriteRecoveryState(
            outcome = FileWriteRecoveryOutcome.AlreadyResolved(writeCompleted = true),
            outcomeOperation = JournaledWriteOperation.ARTWORK
        )
        inDialog(R.string.file_recovery_artwork_title).assertExists()
        compose.onNodeWithTag(FileWriteRecoveryOutcomeTag).assertTextContains(text(R.string.file_recovery_artwork_already_written))
    }

    @Test fun anInterruptedTagChangeIsDescribedAsSuch() {
        val metadata = item(EmbeddedLyricsRecoveryState.INTERRUPTED).copy(operation = JournaledWriteOperation.METADATA)
        state.value = FileWriteRecoveryState(items = listOf(metadata))
        show()
        inDialog(R.string.file_recovery_metadata_title).assertExists()
        inDialog(R.string.file_recovery_metadata_interrupted).assertExists()

        compose.onNodeWithTag(FileWriteRecoveryRestoreTag).performClick()
        inDialog(R.string.file_recovery_metadata_restore_detail).assertExists()
        inDialog(R.string.online_lyrics_recovery_restore).performClick()
        compose.runOnIdle { assertEquals(listOf("restore:journal-1"), actions) }

        state.value = FileWriteRecoveryState(
            outcome = FileWriteRecoveryOutcome.AlreadyResolved(writeCompleted = true),
            outcomeOperation = JournaledWriteOperation.METADATA
        )
        compose.onNodeWithTag(FileWriteRecoveryOutcomeTag).assertTextContains(text(R.string.file_recovery_metadata_already_written))
    }

    @Test fun cancellingTheRestoreConfirmationDoesNothing() {
        state.value = FileWriteRecoveryState(items = listOf(item(EmbeddedLyricsRecoveryState.INTERRUPTED)))
        show()
        compose.onNodeWithTag(FileWriteRecoveryRestoreTag).performClick()
        inDialog(R.string.online_lyrics_cancel).performClick()
        compose.onNodeWithTag(FileWriteRecoveryRestoreTag).assertExists()
        compose.runOnIdle { assertTrue(actions.isEmpty()) }
    }

    @Test fun aRestoreRefusedForPlaybackIsExplained() {
        state.value = FileWriteRecoveryState(
            items = listOf(item(EmbeddedLyricsRecoveryState.INTERRUPTED)),
            outcome = FileWriteRecoveryOutcome.NotRestored(EmbeddedLyricsRecoveryProblem.PLAYBACK_CONFLICT)
        )
        show()
        compose.onNodeWithTag(FileWriteRecoveryOutcomeTag).assertTextContains(text(R.string.online_lyrics_recovery_not_restored_in_use))
    }

    @Test fun aChangedFileIsNeverOfferedForRestoreButCanBeExported() {
        state.value = FileWriteRecoveryState(items = listOf(item(EmbeddedLyricsRecoveryState.CHANGED)))
        show()
        inDialog(R.string.online_lyrics_recovery_changed).assertExists()
        compose.onNodeWithTag(FileWriteRecoveryRestoreTag).assertDoesNotExist()
        compose.onNodeWithTag(FileWriteRecoveryExportTag).performClick()
        compose.runOnIdle { assertEquals(listOf("export:journal-1"), actions) }
    }

    @Test fun aDamagedCopyOffersNeitherRestoreNorExport() {
        state.value = FileWriteRecoveryState(items = listOf(item(EmbeddedLyricsRecoveryState.BACKUP_DAMAGED)))
        show()
        inDialog(R.string.online_lyrics_recovery_damaged).assertExists()
        compose.onNodeWithTag(FileWriteRecoveryRestoreTag).assertDoesNotExist()
        compose.onNodeWithTag(FileWriteRecoveryExportTag).assertDoesNotExist()
    }

    @Test fun discardingNeedsItsOwnConfirmation() {
        state.value = FileWriteRecoveryState(items = listOf(item(EmbeddedLyricsRecoveryState.INTERRUPTED)))
        show()
        compose.onNodeWithTag(FileWriteRecoveryDiscardTag).performClick()
        inDialog(R.string.online_lyrics_recovery_discard_detail).assertExists()
        compose.runOnIdle { assertTrue(actions.isEmpty()) }
        inDialog(R.string.online_lyrics_recovery_discard).performClick()
        compose.runOnIdle { assertEquals(listOf("discard:journal-1"), actions) }
    }

    @Test fun actionsAreDisabledWhileWorkingAndOutcomesAreDistinct() {
        state.value = FileWriteRecoveryState(items = listOf(item(EmbeddedLyricsRecoveryState.INTERRUPTED)), busy = true)
        show()
        inDialog(R.string.online_lyrics_recovery_working).assertExists()
        compose.onNodeWithTag(FileWriteRecoveryRestoreTag).assertIsNotEnabled()

        state.value = FileWriteRecoveryState(
            items = listOf(item(EmbeddedLyricsRecoveryState.INTERRUPTED)),
            outcome = FileWriteRecoveryOutcome.NotRestored(EmbeddedLyricsRecoveryProblem.PERMISSION_DENIED)
        )
        compose.onNodeWithTag(FileWriteRecoveryOutcomeTag).assertTextContains(text(R.string.online_lyrics_recovery_not_restored_permission))
        compose.onNodeWithTag(FileWriteRecoveryRestoreTag).assertIsEnabled()

        state.value = FileWriteRecoveryState(outcome = FileWriteRecoveryOutcome.Restored)
        compose.onNodeWithTag(FileWriteRecoveryOutcomeTag).assertTextContains(text(R.string.online_lyrics_recovery_restored))
        inDialog(R.string.online_lyrics_recovery_close).performClick()
        compose.runOnIdle { assertEquals(listOf("dismiss"), actions) }
    }

    @Test fun laterPostponesWithoutRemovingAnything() {
        state.value = FileWriteRecoveryState(items = listOf(item(EmbeddedLyricsRecoveryState.UNAVAILABLE)))
        show()
        inDialog(R.string.online_lyrics_recovery_later).performClick()
        compose.runOnIdle { assertEquals(listOf("later:journal-1"), actions) }
    }
}
