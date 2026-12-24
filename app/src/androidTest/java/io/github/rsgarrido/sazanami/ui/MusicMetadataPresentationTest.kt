package io.github.rsgarrido.sazanami.ui

import android.app.Activity
import android.app.PendingIntent
import android.content.Intent
import android.net.Uri
import androidx.activity.ComponentActivity
import androidx.activity.compose.LocalActivityResultRegistryOwner
import androidx.activity.result.ActivityResult
import androidx.activity.result.ActivityResultRegistry
import androidx.activity.result.ActivityResultRegistryOwner
import androidx.activity.result.IntentSenderRequest
import androidx.activity.result.contract.ActivityResultContract
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SnackbarHostState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertHeightIsAtLeast
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.StateRestorationTester
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextReplacement
import androidx.compose.ui.unit.dp
import androidx.core.app.ActivityOptionsCompat
import io.github.rsgarrido.sazanami.R
import io.github.rsgarrido.sazanami.data.AudioFileBaseline
import io.github.rsgarrido.sazanami.data.AudioFileRevision
import io.github.rsgarrido.sazanami.data.BatchArtworkReference
import io.github.rsgarrido.sazanami.data.BatchEditIntent
import io.github.rsgarrido.sazanami.data.BatchArtworkValue
import io.github.rsgarrido.sazanami.data.BatchMetadataEditorState
import io.github.rsgarrido.sazanami.data.BatchMetadataExecutionResult
import io.github.rsgarrido.sazanami.data.BatchMetadataField
import io.github.rsgarrido.sazanami.data.BatchMetadataOperationState
import io.github.rsgarrido.sazanami.data.BatchMetadataPlan
import io.github.rsgarrido.sazanami.data.BatchMetadataProgress
import io.github.rsgarrido.sazanami.data.BatchPostWriteStageResult
import io.github.rsgarrido.sazanami.data.BatchPostWriteStageStatus
import io.github.rsgarrido.sazanami.data.BatchTargetResult
import io.github.rsgarrido.sazanami.data.BatchTargetStatus
import io.github.rsgarrido.sazanami.data.BatchTerminalOutcome
import io.github.rsgarrido.sazanami.data.EditableSongTags
import io.github.rsgarrido.sazanami.data.ReviewedSongTags
import io.github.rsgarrido.sazanami.data.Song
import io.github.rsgarrido.sazanami.data.TagEditorOutcome
import io.github.rsgarrido.sazanami.data.TagEditorResult
import io.github.rsgarrido.sazanami.data.membershipKey
import io.github.rsgarrido.sazanami.ui.tageditor.AppliedMetadataCardTag
import io.github.rsgarrido.sazanami.ui.tageditor.BatchMetadataActions
import io.github.rsgarrido.sazanami.ui.tageditor.BatchMetadataEditorContext
import io.github.rsgarrido.sazanami.ui.tageditor.BatchMetadataEditorController
import io.github.rsgarrido.sazanami.ui.tageditor.RetainEditorDrafts
import io.github.rsgarrido.sazanami.ui.tageditor.SongTagEditorController
import io.github.rsgarrido.sazanami.ui.tageditor.SongTagEditorEffects
import io.github.rsgarrido.sazanami.ui.tageditor.TagEditorCancelTag
import io.github.rsgarrido.sazanami.ui.tageditor.TagEditorDoneTag
import io.github.rsgarrido.sazanami.ui.tageditor.TagEditorSaveTag
import io.github.rsgarrido.sazanami.ui.tageditor.rememberEditorArtworkPicker
import kotlin.coroutines.CoroutineContext
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Runnable
import kotlinx.coroutines.SupervisorJob
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test

class MusicMetadataPresentationTest {
    @get:Rule
    val composeRule = createAndroidComposeRule<ComponentActivity>()

    @Test
    fun singleEditorReadsOnceKeepsItsDraftAndSavesItWithTheSelectedArtwork() {
        val fixture = Fixture(listOf(song(1), song(2)))
        val target = fixture.songs.first()
        val artwork = Uri.parse("content://artwork/selected")
        composeRule.setContent { fixture.Content() }
        composeRule.runOnIdle {
            fixture.single.open(target)
            fixture.single.chooseArtwork(artwork)
        }
        composeRule.onNodeWithText(text(R.string.metadata_edit_tags)).assertExists()
        composeRule.onNodeWithText(text(R.string.online_metadata_find)).assertDoesNotExist()
        field(R.string.metadata_title).performScrollTo().performTextReplacement("Edited title")
        composeRule.runOnIdle {
            assertTrue(fixture.single.state!!.hasUnsavedChanges)
            fixture.currentSongId.value = null
            fixture.showPresentation.value = false
        }
        composeRule.runOnIdle { fixture.showPresentation.value = true }
        composeRule.onNodeWithText("Edited title").assertExists()
        composeRule.runOnIdle { assertEquals(1, fixture.tagReads) }
        composeRule.onNodeWithText(text(R.string.metadata_save)).performScrollTo().performClick()
        composeRule.runOnIdle {
            val saved = fixture.saves.single()
            assertSame(target, saved.song)
            assertEquals("Edited title", saved.tags.title)
            assertSame(artwork, saved.artwork)
            assertNull(fixture.single.state)
        }
    }

    @Test
    fun singleCancelAndDiscardAskBeforeUnsavedChangesAreLost() {
        val fixture = Fixture(listOf(song(1), song(2)))
        val target = fixture.songs.first()
        composeRule.setContent { fixture.Content() }
        composeRule.runOnIdle { fixture.single.open(target) }
        composeRule.onNodeWithText(text(R.string.metadata_cancel)).performScrollTo().performClick()
        composeRule.runOnIdle {
            assertNull(fixture.single.state)
            fixture.single.open(target)
        }
        field(R.string.metadata_title).performScrollTo().performTextReplacement("Unsaved title")
        composeRule.onNodeWithText(text(R.string.metadata_cancel)).performScrollTo().performClick()
        composeRule.onNodeWithText(text(R.string.metadata_discard_confirm_title)).assertExists()
        composeRule.onNodeWithText(text(R.string.metadata_keep_editing)).performClick()
        composeRule.onNodeWithText("Unsaved title").assertExists()
        composeRule.onNodeWithText(text(R.string.metadata_cancel)).performScrollTo().performClick()
        composeRule.onNodeWithText(text(R.string.metadata_discard)).performClick()
        composeRule.runOnIdle {
            assertNull(fixture.single.state)
            assertTrue(fixture.saves.isEmpty())
        }
    }

    @Test
    fun aChangedFileIsExplainedAndNotSavedUntilItIsReloaded() {
        val fixture = Fixture(listOf(song(1), song(2)))
        fixture.saveResult = TagEditorResult(TagEditorOutcome.FILE_CHANGED)
        composeRule.setContent { fixture.Content() }
        composeRule.runOnIdle { fixture.single.open(fixture.songs.first()) }
        field(R.string.metadata_title).performScrollTo().performTextReplacement("Edited title")
        composeRule.onNodeWithText(text(R.string.metadata_save)).performScrollTo().performClick()
        composeRule.onNodeWithText(text(R.string.metadata_file_changed_reload_body)).performScrollTo().assertExists()
        composeRule.onNodeWithText("Edited title").assertExists()
        composeRule.onNodeWithText(text(R.string.metadata_save)).performScrollTo().assertIsNotEnabled()
        composeRule.onNodeWithText(text(R.string.metadata_reload)).performScrollTo().performClick()
        composeRule.onNodeWithText(text(R.string.metadata_file_changed_reload_body)).assertDoesNotExist()
        composeRule.onNodeWithText("Edited title").assertDoesNotExist()
        composeRule.runOnIdle {
            assertEquals(2, fixture.tagReads)
            assertEquals(1, fixture.saves.size)
        }
    }

    @Test
    fun metadataWrittenOnlineIsShownAsSavedAndTheEditorIsOnlyClosed() {
        val fixture = Fixture(listOf(song(1), song(2)))
        val target = fixture.songs.first()
        val restoration = StateRestorationTester(composeRule)
        restoration.setContent { fixture.Content() }
        composeRule.runOnIdle { fixture.single.open(target) }
        composeRule.onNodeWithTag(AppliedMetadataCardTag).assertDoesNotExist()
        composeRule.onNodeWithTag(TagEditorCancelTag).performScrollTo().assertIsDisplayed()
        composeRule.runOnIdle { fixture.single.follow(target.copy(title = "Found online"), isAppliedOnline = true) }

        fun assertShownAsSaved() {
            composeRule.onNodeWithTag(AppliedMetadataCardTag).performScrollTo().assertIsDisplayed()
                .assert(SemanticsMatcher.expectValue(SemanticsProperties.LiveRegion, LiveRegionMode.Polite))
            composeRule.onNodeWithText(text(R.string.metadata_applied_body)).assertExists()
            composeRule.onNodeWithTag(TagEditorDoneTag).performScrollTo().assertIsEnabled().assertHeightIsAtLeast(48.dp)
            composeRule.onNodeWithTag(TagEditorCancelTag).assertDoesNotExist()
            composeRule.onNodeWithTag(TagEditorSaveTag).assertDoesNotExist()
        }
        assertShownAsSaved()
        restoration.emulateSavedInstanceStateRestore()
        assertShownAsSaved()

        field(R.string.metadata_title).performScrollTo().performTextReplacement("Edited title")
        composeRule.onNodeWithTag(AppliedMetadataCardTag).assertDoesNotExist()
        composeRule.onNodeWithTag(TagEditorDoneTag).assertDoesNotExist()
        composeRule.onNodeWithTag(TagEditorCancelTag).performScrollTo().assertIsEnabled()
        composeRule.onNodeWithTag(TagEditorSaveTag).assertIsEnabled()

        field(R.string.metadata_title).performScrollTo().performTextReplacement("Found online")
        assertShownAsSaved()
        composeRule.onNodeWithTag(TagEditorDoneTag).performScrollTo().performClick()
        composeRule.runOnIdle {
            assertNull(fixture.single.state)
            assertTrue("Closing writes nothing", fixture.saves.isEmpty())
        }
    }

    // --- Recreation ---------------------------------------------------------------------------------------

    @Test
    fun anAnswerForARequestOfThePreviousScreenIsTakenOnceAndWritesOnce() {
        val fixture = Fixture(listOf(song(1), song(2)), asksForAccess = true)
        val restoration = StateRestorationTester(composeRule)
        restoration.setContent { fixture.Content() }
        composeRule.runOnIdle { fixture.single.open(fixture.songs.first()) }
        field(R.string.metadata_title).performScrollTo().performTextReplacement("Edited title")
        composeRule.onNodeWithText(text(R.string.metadata_save)).performScrollTo().performClick()
        composeRule.waitForIdle()

        restoration.emulateSavedInstanceStateRestore()
        composeRule.onNodeWithText("Edited title").assertExists()
        composeRule.runOnIdle {
            val request = fixture.registry.requests.single()
            assertTrue(fixture.saves.isEmpty())
            fixture.registry.dispatchResult(request.code, ActivityResult(Activity.RESULT_OK, null))
            fixture.registry.dispatchResult(request.code, ActivityResult(Activity.RESULT_OK, null))
        }
        composeRule.runOnIdle {
            assertEquals("Edited title", fixture.saves.single().tags.title)
            assertNull(fixture.single.state)
        }
        restoration.emulateSavedInstanceStateRestore()
        composeRule.runOnIdle {
            assertEquals(1, fixture.registry.requests.size)
            assertEquals(1, fixture.saves.size)
        }
    }

    @Test
    fun aDeniedRequestOfThePreviousScreenKeepsTheDraft() {
        val fixture = Fixture(listOf(song(1), song(2)), asksForAccess = true)
        val restoration = StateRestorationTester(composeRule)
        restoration.setContent { fixture.Content() }
        composeRule.runOnIdle { fixture.single.open(fixture.songs.first()) }
        field(R.string.metadata_title).performScrollTo().performTextReplacement("Edited title")
        composeRule.onNodeWithText(text(R.string.metadata_save)).performScrollTo().performClick()
        composeRule.waitForIdle()
        restoration.emulateSavedInstanceStateRestore()
        composeRule.runOnIdle {
            fixture.registry.dispatchResult(fixture.registry.requests.single().code, ActivityResult(Activity.RESULT_CANCELED, null))
        }
        composeRule.onNodeWithText("Edited title").assertExists()
        composeRule.runOnIdle {
            assertTrue(fixture.saves.isEmpty())
            assertFalse(fixture.single.state!!.isSaving)
        }
    }

    @Test
    fun anImagePickedForThePreviousScreenReachesTheSameEditor() {
        val fixture = Fixture(listOf(song(1), song(2)))
        val restoration = StateRestorationTester(composeRule)
        restoration.setContent { fixture.Content() }
        composeRule.runOnIdle { fixture.single.open(fixture.songs.first()) }
        composeRule.onNodeWithText(text(R.string.metadata_change_artwork)).performClick()
        composeRule.waitForIdle()
        restoration.emulateSavedInstanceStateRestore()
        val artwork = Uri.parse("content://artwork/late-result")
        composeRule.runOnIdle {
            val request = fixture.registry.requests.single()
            assertTrue(request.contract is ActivityResultContracts.GetContent)
            assertEquals("image/*", request.input)
            fixture.registry.dispatchResult(request.code, artwork)
        }
        composeRule.onNodeWithText(text(R.string.metadata_new_artwork_selected)).assertExists()
        composeRule.runOnIdle { assertEquals(artwork, fixture.single.state!!.artworkUri) }
    }

    @Test
    fun draftsComeBackInANewProcessWithoutTheirSaveOrImage() {
        val before = Fixture(listOf(song(1), song(2)), asksForAccess = true)
        val after = Fixture(before.songs, asksForAccess = true)
        val processes = ArrayDeque(listOf(before, after))
        val restoration = StateRestorationTester(composeRule)
        // The same saved state, then with editors that know nothing of it.
        restoration.setContent { remember { processes.removeFirst() }.Retained() }
        composeRule.runOnIdle {
            before.single.open(before.songs.first())
            before.single.edit(before.single.state!!.draft!!.copy(title = "Edited title"))
            before.single.chooseArtwork(Uri.parse("content://artwork/lost"))
            before.single.save()
        }
        restoration.emulateSavedInstanceStateRestore()
        composeRule.runOnIdle {
            val state = after.single.state!!
            assertEquals("Edited title", state.draft!!.title)
            assertEquals(before.single.state!!.reviewed, state.reviewed)
            assertNull(state.save)
            assertNull(state.artworkUri)
            assertTrue(state.isArtworkChoiceLost)
            assertTrue(before.saves.isEmpty() && after.saves.isEmpty())
        }
    }

    // --- Batches -------------------------------------------------------------------------------------------

    @Test
    fun batchEditorUpdatesOwnerStateUsesOpenDocumentAndAppliesTheExistingAction() {
        val fixture = Fixture(listOf(song(1), song(2)))
        composeRule.setContent { fixture.Content() }
        val initial = composeRule.runOnIdle { fixture.openBatch(albumContext) }
        composeRule.onNodeWithText(text(R.string.metadata_edit_album_metadata)).assertExists()
        field(R.string.metadata_album).performScrollTo().performTextReplacement("Changed album")
        composeRule.onNodeWithText(text(R.string.metadata_choose_replacement)).performScrollTo().performClick()
        val artwork = Uri.parse("content://artwork/batch")
        composeRule.runOnIdle {
            val request = fixture.registry.requests.single()
            assertTrue(request.contract is ActivityResultContracts.OpenDocument)
            assertEquals(listOf("image/*"), (request.input as Array<*>).toList())
            fixture.registry.dispatchResult(request.code, artwork)
        }
        composeRule.onNodeWithText(text(R.string.metadata_review_apply)).performScrollTo().performClick()
        composeRule.onNodeWithText(text(R.string.metadata_apply)).performClick()
        composeRule.onNodeWithText(text(R.string.metadata_preparing_batch)).assertExists()
        composeRule.runOnIdle {
            val expected = initial.set(BatchMetadataField.ALBUM, "Changed album")
                .replaceArtwork(BatchArtworkReference(artwork.toString(), artwork.toString())).plan()
            assertEquals(expected, fixture.applied.single())
            assertEquals(expected, (fixture.execution.value as BatchMetadataOperationState.Preparing).plan)
            assertEquals(BatchEditIntent.Set(BatchArtworkValue.Present(
                BatchArtworkReference(artwork.toString(), artwork.toString())
            )), fixture.batch.editor?.artwork?.intent)
        }
    }

    @Test
    fun explicitBatchChangesAndTheConfirmationSurviveRecreation() {
        val fixture = Fixture(listOf(song(1), song(2)))
        val restoration = StateRestorationTester(composeRule)
        restoration.setContent { fixture.Content() }
        composeRule.runOnIdle { fixture.openBatch(albumContext) }
        field(R.string.metadata_album).performScrollTo().performTextReplacement("Changed album")
        composeRule.onNodeWithText(text(R.string.metadata_review_apply)).performScrollTo().performClick()
        restoration.emulateSavedInstanceStateRestore()
        composeRule.onNodeWithText(text(R.string.metadata_apply)).performClick()
        composeRule.runOnIdle {
            assertEquals(1, fixture.applied.size)
            assertEquals(setOf(BatchMetadataField.ALBUM), fixture.applied.single().fieldChanges.keys)
            assertEquals("Nothing was read again", 2, fixture.tagReads)
        }
    }

    @Test
    fun executionHasPriorityAndSwitchingPresentationPreservesTheEditors() {
        val fixture = Fixture(listOf(song(1), song(2)))
        val artwork = Uri.parse("content://artwork/pending")
        composeRule.setContent { fixture.Content() }
        val editedBatch = composeRule.runOnIdle {
            fixture.single.open(fixture.songs.first())
            fixture.single.chooseArtwork(artwork)
            fixture.openBatch(albumContext)
            fixture.batch.update(fixture.batch.editor!!.set(BatchMetadataField.ALBUM, "Pending album"))
            fixture.batch.editor!!.also {
                fixture.execution.value = BatchMetadataOperationState.Running("operation", it.plan(), BatchMetadataProgress(0, 2, null))
            }
        }
        composeRule.onNodeWithText(text(R.string.metadata_updating)).assertExists()
        composeRule.onNodeWithText(text(R.string.metadata_edit_tags)).assertDoesNotExist()
        composeRule.onNodeWithText(text(R.string.metadata_edit_album_metadata)).assertDoesNotExist()
        composeRule.onNodeWithText(text(R.string.metadata_cancel)).performScrollTo().performClick()
        composeRule.runOnIdle {
            assertEquals(listOf("cancel"), fixture.batchCalls)
            fixture.execution.value = null
        }
        composeRule.onNodeWithText(text(R.string.metadata_edit_album_metadata)).assertExists()
        composeRule.onNodeWithText(text(R.string.metadata_edit_tags)).assertDoesNotExist()
        composeRule.runOnIdle { fixture.showPresentation.value = false }
        composeRule.runOnIdle {
            assertSame(editedBatch, fixture.batch.editor)
            assertSame(albumContext, fixture.batch.context)
            fixture.showPresentation.value = true
        }
        composeRule.onNodeWithText(text(R.string.metadata_edit_album_metadata)).assertExists()
        composeRule.runOnIdle { fixture.batch.close() }
        composeRule.onNodeWithText(text(R.string.metadata_edit_tags)).assertExists()
        composeRule.runOnIdle { assertSame(artwork, fixture.single.state!!.artworkUri) }
    }

    @Test
    fun refusedFilesAreOfferedForReview() {
        val fixture = Fixture(listOf(song(1), song(2)))
        composeRule.setContent { fixture.Content() }
        composeRule.runOnIdle {
            val plan = fixture.openBatch().plan()
            fixture.execution.value = completed(plan, BatchTargetStatus.SUCCESS, BatchTargetStatus.IDENTITY_MISMATCH)
        }
        composeRule.onNodeWithText(text(R.string.metadata_batch_changed_detail)).performScrollTo().assertExists()
        composeRule.onNodeWithText(text(R.string.metadata_retry_failed)).assertDoesNotExist()
        composeRule.onNodeWithText(text(R.string.metadata_review_changed)).performScrollTo().performClick()
        composeRule.runOnIdle { assertEquals(listOf("review"), fixture.batchCalls) }
    }

    @Test
    fun completedBatchDelegatesRetryContinueRefreshAndScreenCoordinatedClose() {
        val fixture = Fixture(listOf(song(1), song(2)))
        composeRule.setContent { fixture.Content() }
        composeRule.runOnIdle {
            fixture.execution.value = completed(
                fixture.openBatch().plan(), BatchTargetStatus.WRITE_FAILED, BatchTargetStatus.NOT_PROCESSED
            )
        }
        composeRule.onNodeWithText(text(R.string.metadata_retry_failed)).performScrollTo().performClick()
        composeRule.onNodeWithText(text(R.string.metadata_continue_unprocessed)).performScrollTo().performClick()
        composeRule.onNodeWithText(text(R.string.metadata_retry_refresh)).performScrollTo().performClick()
        composeRule.onNodeWithText(text(R.string.metadata_done)).performScrollTo().performClick()
        composeRule.runOnIdle {
            assertEquals(listOf("retry", "continue", "refresh", "close"), fixture.batchCalls)
            assertEquals(1, fixture.resultCloseRequests)
            assertNull(fixture.execution.value)
            assertNull(fixture.batch.editor)
            assertSame(BatchMetadataEditorContext.SongSelection, fixture.batch.context)
        }
    }

    @Test
    fun batchCancelAndDiscardCloseTheEditor() {
        val fixture = Fixture(listOf(song(1), song(2)))
        composeRule.setContent { fixture.Content() }
        composeRule.runOnIdle { fixture.openBatch() }
        composeRule.onNodeWithText(text(R.string.metadata_cancel)).performScrollTo().performClick()
        composeRule.runOnIdle {
            assertNull(fixture.batch.editor)
            fixture.batch.update(fixture.openBatch().set(BatchMetadataField.ALBUM, "Changed"))
        }
        composeRule.onNodeWithText(text(R.string.metadata_discard_changes)).performScrollTo().performClick()
        composeRule.onNodeWithText(text(R.string.metadata_keep_editing)).performClick()
        composeRule.runOnIdle { assertEquals(1, fixture.batch.editor?.plan()?.changeCount) }
        composeRule.onNodeWithText(text(R.string.metadata_discard_changes)).performScrollTo().performClick()
        composeRule.onNodeWithText(text(R.string.metadata_discard)).performClick()
        composeRule.runOnIdle { assertNull(fixture.batch.editor) }
    }

    @Test
    fun batchSelectionSurvivesRecreationAndBlocksCloseDuringPreparation() {
        val fixture = Fixture(listOf(song(1), song(2)))
        val restoration = StateRestorationTester(composeRule)
        restoration.setContent { fixture.Content() }
        composeRule.runOnIdle { fixture.batch.startSelecting() }
        fixture.songs.forEach { composeRule.onNodeWithText(it.title).performClick() }
        restoration.emulateSavedInstanceStateRestore()
        composeRule.runOnIdle { fixture.background.isHeld = true }
        composeRule.onNodeWithText(text(R.string.metadata_continue_count, 2)).performClick()
        composeRule.onNodeWithContentDescription(text(R.string.metadata_back)).assertIsNotEnabled()
        composeRule.runOnIdle {
            assertTrue(fixture.batch.isPreparing && fixture.batch.isSelecting)
            fixture.background.release()
        }
        composeRule.runOnIdle {
            assertFalse(fixture.batch.isSelecting)
            assertEquals(fixture.songs.map(Song::membershipKey), fixture.batch.editor!!.targets.map { it.id.referenceKey })
        }
    }

    @Test
    fun emptyPresentationAndEditorStatesMatchExistingBottomNavigationSuppression() {
        val fixture = Fixture(listOf(song(1), song(2)))
        composeRule.setContent { fixture.Content() }
        composeRule.onNodeWithText(text(R.string.metadata_edit_tags)).assertDoesNotExist()
        composeRule.onNodeWithText(text(R.string.metadata_edit_metadata)).assertDoesNotExist()
        composeRule.runOnIdle {
            assertTrue(fixture.bottomNavigationVisible())
            fixture.single.open(fixture.songs.first())
            assertFalse(fixture.bottomNavigationVisible())
            fixture.single.requestClose()
            fixture.openBatch()
            assertFalse(fixture.bottomNavigationVisible())
            fixture.batch.close()
            fixture.execution.value = BatchMetadataOperationState.Interrupted("operation")
            assertFalse(fixture.bottomNavigationVisible())
            fixture.execution.value = null
            fixture.batch.startSelecting()
            assertTrue(fixture.bottomNavigationVisible())
        }
    }

    private val albumContext = BatchMetadataEditorContext.Album("/music", "Album", null)

    private fun completed(plan: BatchMetadataPlan, first: BatchTargetStatus, second: BatchTargetStatus) =
        BatchMetadataOperationState.Complete(
            "operation", plan,
            BatchMetadataExecutionResult(plan, listOf(
                BatchTargetResult(plan.selectedTargets[0], first),
                BatchTargetResult(plan.selectedTargets[1], second)
            ), wasCancelled = false),
            BatchPostWriteStageResult.Success,
            BatchPostWriteStageResult(BatchPostWriteStageStatus.TIMED_OUT),
            BatchTerminalOutcome.PARTIAL_SUCCESS
        )

    private fun field(label: Int) = composeRule.onNode(hasSetTextAction() and hasText(text(label)))
    private fun text(resource: Int, vararg args: Any) = composeRule.activity.getString(resource, *args)

    private data class SavedTags(val song: Song, val tags: EditableSongTags, val artwork: Uri?)
    private data class PickerRequest(val code: Int, val contract: ActivityResultContract<*, *>, val input: Any?)

    private class RecordingRegistry : ActivityResultRegistry() {
        val requests = mutableListOf<PickerRequest>()
        override fun <I, O> onLaunch(
            requestCode: Int,
            contract: ActivityResultContract<I, O>,
            input: I,
            options: ActivityOptionsCompat?
        ) {
            requests += PickerRequest(requestCode, contract, input)
        }
    }

    /** Runs background work at once, on the main thread, unless it is held. */
    private class HoldableWork : CoroutineDispatcher() {
        var isHeld = false
        private val waiting = ArrayDeque<Runnable>()
        override fun dispatch(context: CoroutineContext, block: Runnable) {
            if (isHeld) waiting += block else block.run()
        }
        fun release() {
            isHeld = false
            while (waiting.isNotEmpty()) waiting.removeFirst().run()
        }
    }

    /** The editors as the ViewModel owns them, beside a screen that may be replaced. */
    private class Fixture(val songs: List<Song>, asksForAccess: Boolean = false) {
        val registry = RecordingRegistry()
        val background = HoldableWork()
        val execution = mutableStateOf<BatchMetadataOperationState?>(null)
        val showPresentation = mutableStateOf(true)
        val currentSongId = mutableStateOf<Long?>(songs.first().id)
        val saves = mutableListOf<SavedTags>()
        val applied = mutableListOf<BatchMetadataPlan>()
        val batchCalls = mutableListOf<String>()
        var tagReads = 0
        var resultCloseRequests = 0
        var saveResult = TagEditorResult(TagEditorOutcome.SAVED)

        private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
        private val read = { song: Song ->
            tagReads++
            ReviewedSongTags(tags(song), AudioFileBaseline(AudioFileRevision(100L, song.id)))
        }
        val single = SongTagEditorController(
            scope,
            read = { read(it) to null },
            write = { song, edited, uri, _ -> saves += SavedTags(song, edited, uri); saveResult },
            publish = { _, _, _ -> },
            asksForAccess = asksForAccess,
            ioDispatcher = background
        )
        val batch = BatchMetadataEditorController(scope, read, ioDispatcher = background)

        fun openBatch(
            context: BatchMetadataEditorContext = BatchMetadataEditorContext.SongSelection
        ): BatchMetadataEditorState {
            assertTrue(batch.prepare(songs, context))
            return batch.editor!!
        }

        fun bottomNavigationVisible() = shouldShowPrimaryBottomNavigation(
            isPlayerExpanded = false, isFolderScreenVisible = false, isDiagnosticsScreenVisible = false,
            isEqualizerScreenVisible = false, isStatisticsScreenVisible = false,
            isListeningHistoryImportVisible = false, isListeningHistoryReconciliationVisible = false,
            isSettingsScreenVisible = false,
            isTagEditorVisible = single.state != null || batch.editor != null || execution.value != null
        )

        @Composable
        fun Retained() = RetainEditorDrafts(single, batch, { execution.value != null }, songs)

        @Composable
        fun Content() {
            val owner = remember {
                object : ActivityResultRegistryOwner {
                    override val activityResultRegistry: ActivityResultRegistry = registry
                }
            }
            CompositionLocalProvider(LocalActivityResultRegistryOwner provides owner) {
                // Registration remains above the conditional presenter, just as it does in MusicScreen.
                SongTagEditorEffects(single, remember { SnackbarHostState() }) { context, _ ->
                    val intent = PendingIntent.getActivity(
                        context, 0, Intent(context, ComponentActivity::class.java), PendingIntent.FLAG_IMMUTABLE
                    )
                    IntentSenderRequest.Builder(intent.intentSender).build()
                }
                val chooseTagArtwork = rememberEditorArtworkPicker(
                    ActivityResultContracts.GetContent(), "image/*", single.state?.artworkOwner, single::chooseArtwork
                )
                val chooseBatchArtwork = rememberEditorArtworkPicker(
                    ActivityResultContracts.OpenDocument(), arrayOf("image/*"), batch.artworkOwner
                ) { batch.chooseArtwork(BatchArtworkReference(it.toString(), it.toString())) }
                val batchActions = BatchMetadataActions(
                    apply = {
                        applied += it
                        execution.value = BatchMetadataOperationState.Preparing("operation", it)
                    },
                    cancel = { batchCalls += "cancel" },
                    retryFailed = { batchCalls += "retry" },
                    continueUnprocessed = { batchCalls += "continue" },
                    retryRefresh = { batchCalls += "refresh" },
                    closeResults = { batchCalls += "close" }
                )
                MaterialTheme {
                    if (showPresentation.value) {
                        MusicMetadataPresentation(
                            songTagEditor = single, batchEditor = batch,
                            batchExecutionState = execution.value, currentSongId = currentSongId.value,
                            batchMetadataActions = batchActions,
                            onChooseTagArtwork = chooseTagArtwork,
                            onChooseBatchArtwork = chooseBatchArtwork,
                            onReviewChangedBatchFiles = { batchCalls += "review" },
                            onCloseBatchResults = {
                                resultCloseRequests++
                                batchActions.closeResults()
                                execution.value = null
                                batch.close()
                            }
                        )
                    }
                    MusicMetadataDialogs(songTagEditor = single, batchEditor = batch, songs = songs)
                }
            }
        }
    }

    private fun song(id: Long) = Song(
        id, "Track $id", "Artist", "Album", 1, 120_000L,
        Uri.parse("content://media/external/audio/media/$id"), "/music/$id.flac", "/music", null,
        volumeName = "external"
    )

    companion object {
        private fun tags(song: Song) = EditableSongTags(song.title, song.artist, song.album, "1", "2026")
    }
}
