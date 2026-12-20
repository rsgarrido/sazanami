package io.github.rsgarrido.sazanami.ui.lyrics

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
import io.github.rsgarrido.sazanami.online.lyricsearch.OnlineLyricsRecoveryOutcome
import io.github.rsgarrido.sazanami.online.lyricsearch.OnlineLyricsRecoveryState
import io.github.rsgarrido.sazanami.testing.EnglishComposeTestActivity
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/** The recovery dialog offers only what each state allows, and nothing happens without a tap. */
@RunWith(AndroidJUnit4::class)
class OnlineLyricsRecoveryDialogTest {
    @get:Rule val compose = createAndroidComposeRule<EnglishComposeTestActivity>()

    private val actions = mutableListOf<String>()
    private val state = mutableStateOf(OnlineLyricsRecoveryState())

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
            OnlineLyricsRecoveryDialog(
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
        state.value = OnlineLyricsRecoveryState(items = listOf(item(EmbeddedLyricsRecoveryState.INTERRUPTED)))
        show()
        inDialog(R.string.online_lyrics_recovery_interrupted).assertExists()
        compose.onNode(hasText(compose.activity.getString(R.string.online_lyrics_recovery_file, "01 Tide.mp3"))).assertExists()
        compose.onNodeWithTag(OnlineLyricsRecoveryExportTag).assertExists()
        compose.runOnIdle { assertTrue("Nothing happens without a tap", actions.isEmpty()) }

        // Restoring needs its own confirmation before any permission is requested.
        compose.onNodeWithTag(OnlineLyricsRecoveryRestoreTag).performClick()
        inDialog(R.string.online_lyrics_recovery_restore_detail).assertExists()
        compose.runOnIdle { assertTrue(actions.isEmpty()) }
        inDialog(R.string.online_lyrics_recovery_restore).performClick()
        compose.runOnIdle { assertEquals(listOf("restore:journal-1"), actions) }
    }

    @Test fun cancellingTheRestoreConfirmationDoesNothing() {
        state.value = OnlineLyricsRecoveryState(items = listOf(item(EmbeddedLyricsRecoveryState.INTERRUPTED)))
        show()
        compose.onNodeWithTag(OnlineLyricsRecoveryRestoreTag).performClick()
        inDialog(R.string.online_lyrics_cancel).performClick()
        compose.onNodeWithTag(OnlineLyricsRecoveryRestoreTag).assertExists()
        compose.runOnIdle { assertTrue(actions.isEmpty()) }
    }

    @Test fun aRestoreRefusedForPlaybackIsExplained() {
        state.value = OnlineLyricsRecoveryState(
            items = listOf(item(EmbeddedLyricsRecoveryState.INTERRUPTED)),
            outcome = OnlineLyricsRecoveryOutcome.NotRestored(EmbeddedLyricsRecoveryProblem.PLAYBACK_CONFLICT)
        )
        show()
        compose.onNodeWithTag(OnlineLyricsRecoveryOutcomeTag).assertTextContains(text(R.string.online_lyrics_recovery_not_restored_in_use))
    }

    @Test fun aChangedFileIsNeverOfferedForRestoreButCanBeExported() {
        state.value = OnlineLyricsRecoveryState(items = listOf(item(EmbeddedLyricsRecoveryState.CHANGED)))
        show()
        inDialog(R.string.online_lyrics_recovery_changed).assertExists()
        compose.onNodeWithTag(OnlineLyricsRecoveryRestoreTag).assertDoesNotExist()
        compose.onNodeWithTag(OnlineLyricsRecoveryExportTag).performClick()
        compose.runOnIdle { assertEquals(listOf("export:journal-1"), actions) }
    }

    @Test fun aDamagedCopyOffersNeitherRestoreNorExport() {
        state.value = OnlineLyricsRecoveryState(items = listOf(item(EmbeddedLyricsRecoveryState.BACKUP_DAMAGED)))
        show()
        inDialog(R.string.online_lyrics_recovery_damaged).assertExists()
        compose.onNodeWithTag(OnlineLyricsRecoveryRestoreTag).assertDoesNotExist()
        compose.onNodeWithTag(OnlineLyricsRecoveryExportTag).assertDoesNotExist()
    }

    @Test fun discardingNeedsItsOwnConfirmation() {
        state.value = OnlineLyricsRecoveryState(items = listOf(item(EmbeddedLyricsRecoveryState.INTERRUPTED)))
        show()
        compose.onNodeWithTag(OnlineLyricsRecoveryDiscardTag).performClick()
        inDialog(R.string.online_lyrics_recovery_discard_detail).assertExists()
        compose.runOnIdle { assertTrue(actions.isEmpty()) }
        inDialog(R.string.online_lyrics_recovery_discard).performClick()
        compose.runOnIdle { assertEquals(listOf("discard:journal-1"), actions) }
    }

    @Test fun actionsAreDisabledWhileWorkingAndOutcomesAreDistinct() {
        state.value = OnlineLyricsRecoveryState(items = listOf(item(EmbeddedLyricsRecoveryState.INTERRUPTED)), busy = true)
        show()
        inDialog(R.string.online_lyrics_recovery_working).assertExists()
        compose.onNodeWithTag(OnlineLyricsRecoveryRestoreTag).assertIsNotEnabled()

        state.value = OnlineLyricsRecoveryState(
            items = listOf(item(EmbeddedLyricsRecoveryState.INTERRUPTED)),
            outcome = OnlineLyricsRecoveryOutcome.NotRestored(EmbeddedLyricsRecoveryProblem.PERMISSION_DENIED)
        )
        compose.onNodeWithTag(OnlineLyricsRecoveryOutcomeTag).assertTextContains(text(R.string.online_lyrics_recovery_not_restored_permission))
        compose.onNodeWithTag(OnlineLyricsRecoveryRestoreTag).assertIsEnabled()

        state.value = OnlineLyricsRecoveryState(outcome = OnlineLyricsRecoveryOutcome.Restored)
        compose.onNodeWithTag(OnlineLyricsRecoveryOutcomeTag).assertTextContains(text(R.string.online_lyrics_recovery_restored))
        inDialog(R.string.online_lyrics_recovery_close).performClick()
        compose.runOnIdle { assertEquals(listOf("dismiss"), actions) }
    }

    @Test fun laterPostponesWithoutRemovingAnything() {
        state.value = OnlineLyricsRecoveryState(items = listOf(item(EmbeddedLyricsRecoveryState.UNAVAILABLE)))
        show()
        inDialog(R.string.online_lyrics_recovery_later).performClick()
        compose.runOnIdle { assertEquals(listOf("later:journal-1"), actions) }
    }
}
