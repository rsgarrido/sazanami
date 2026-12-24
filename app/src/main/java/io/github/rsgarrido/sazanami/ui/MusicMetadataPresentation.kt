package io.github.rsgarrido.sazanami.ui

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import io.github.rsgarrido.sazanami.R
import io.github.rsgarrido.sazanami.ui.tageditor.localizedMessage
import io.github.rsgarrido.sazanami.data.BatchMetadataOperationState
import io.github.rsgarrido.sazanami.data.Song
import io.github.rsgarrido.sazanami.ui.tageditor.BatchMetadataActions
import io.github.rsgarrido.sazanami.ui.tageditor.BatchMetadataEditorContext
import io.github.rsgarrido.sazanami.ui.tageditor.BatchMetadataEditorController
import io.github.rsgarrido.sazanami.ui.tageditor.BatchMetadataEditorScreen
import io.github.rsgarrido.sazanami.ui.tageditor.BatchMetadataExecutionScreen
import io.github.rsgarrido.sazanami.ui.tageditor.BatchSongSelectionScreen
import io.github.rsgarrido.sazanami.ui.tageditor.DiscardTagChangesDialog
import io.github.rsgarrido.sazanami.ui.tageditor.OnlineMetadataSearchEntry
import io.github.rsgarrido.sazanami.ui.tageditor.SongTagEditorController
import io.github.rsgarrido.sazanami.ui.tageditor.TagEditorScreen

/** Editor presentation only. What is edited belongs to the editors' owners; picker registration stays screen-owned. */
@Composable
internal fun MusicMetadataPresentation(
    songTagEditor: SongTagEditorController,
    batchEditor: BatchMetadataEditorController,
    batchExecutionState: BatchMetadataOperationState?,
    currentSongId: Long?,
    batchMetadataActions: BatchMetadataActions,
    onChooseTagArtwork: () -> Unit,
    onChooseBatchArtwork: () -> Unit,
    onReviewChangedBatchFiles: () -> Unit,
    onCloseBatchResults: () -> Unit
) {
    val screenModifier = Modifier
        .fillMaxSize()
        .statusBarsPadding()
        .navigationBarsPadding()
    val batchEditorState = batchEditor.editor
    val tagEditorState = songTagEditor.state
    if (batchExecutionState != null) {
        BatchMetadataExecutionScreen(
            state = batchExecutionState,
            onCancel = batchMetadataActions.cancel,
            onRetryFailed = batchMetadataActions.retryFailed,
            onContinueUnprocessed = batchMetadataActions.continueUnprocessed,
            onRetryRefresh = batchMetadataActions.retryRefresh,
            onDone = onCloseBatchResults,
            isReviewing = batchEditor.isPreparing,
            onReviewChanged = onReviewChangedBatchFiles,
            modifier = screenModifier
        )
    } else if (batchEditorState != null) {
        BatchMetadataEditorScreen(
            state = batchEditorState,
            context = batchEditor.context,
            onStateChanged = batchEditor::update,
            onChooseArtwork = onChooseBatchArtwork,
            onApply = batchMetadataActions.apply,
            onBack = batchEditor::close,
            needsReview = batchEditor.needsReview,
            isArtworkChoiceLost = batchEditor.isArtworkChoiceLost,
            isReloading = batchEditor.isPreparing,
            onReload = batchEditor::reload,
            modifier = screenModifier
        )
    } else if (tagEditorState != null) {
        val reviewed = tagEditorState.reviewed
        val draft = tagEditorState.draft
        if (reviewed == null || draft == null) {
            ReadingTags(screenModifier)
        } else {
            TagEditorScreen(
                song = tagEditorState.song,
                initialTags = reviewed.tags,
                currentTags = draft,
                onTagsChanged = songTagEditor::edit,
                isAdvancedMetadataExpanded = tagEditorState.isAdvancedExpanded,
                onAdvancedMetadataExpandedChanged = songTagEditor::setAdvancedExpanded,
                isSaving = tagEditorState.isSaving,
                unsupportedMessage = tagEditorState.issue?.localizedMessage(LocalResources.current),
                isCurrentSong = currentSongId == tagEditorState.song.id,
                selectedArtworkUri = tagEditorState.artworkUri,
                onChangeArtworkClick = onChooseTagArtwork,
                onBackClick = songTagEditor::requestClose,
                onSaveClick = songTagEditor::save,
                isStale = tagEditorState.isStale,
                isArtworkChoiceLost = tagEditorState.isArtworkChoiceLost,
                onReloadClick = songTagEditor::reload,
                showsAppliedMetadata = tagEditorState.showsAppliedMetadata,
                fieldSources = { enabled -> OnlineMetadataSearchEntry(songTagEditor, enabled) },
                modifier = screenModifier
            )
        }
    }
}

@Composable
private fun ReadingTags(modifier: Modifier) {
    val description = stringResource(R.string.metadata_reading)
    Box(modifier, contentAlignment = Alignment.Center) {
        CircularProgressIndicator(Modifier.semantics { contentDescription = description })
    }
}

/** Invoke separately at the existing dialog position, after bottom chrome and before player overlays. */
@Composable
internal fun MusicMetadataDialogs(
    songTagEditor: SongTagEditorController,
    batchEditor: BatchMetadataEditorController,
    songs: List<Song>
) {
    if (batchEditor.isSelecting) {
        BatchSongSelectionScreen(
            songs = songs,
            selectedKeys = batchEditor.selectedKeys,
            onSelectionChanged = batchEditor::select,
            isPreparing = batchEditor.isPreparing,
            onDismiss = batchEditor::stopSelecting,
            onContinue = { batchEditor.prepare(it, BatchMetadataEditorContext.SongSelection) }
        )
    }
    if (songTagEditor.state?.isDiscardConfirmationVisible == true) {
        DiscardTagChangesDialog(
            onDismiss = songTagEditor::keepEditing,
            onConfirmDiscardClick = songTagEditor::discard
        )
    }
}
