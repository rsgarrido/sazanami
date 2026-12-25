package io.github.rsgarrido.sazanami.ui.tageditor

import android.app.Activity
import android.content.Context
import android.util.Log
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.IntentSenderRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.VerticalDivider
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.listSaver
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.paneTitle
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import io.github.rsgarrido.sazanami.R
import io.github.rsgarrido.sazanami.data.Song
import io.github.rsgarrido.sazanami.online.OnlineMetadataOpening
import io.github.rsgarrido.sazanami.online.OnlineMetadataSearchHost
import io.github.rsgarrido.sazanami.online.catalog.MusicBrainzId
import io.github.rsgarrido.sazanami.online.metadata.OnlineDurationEvidence
import io.github.rsgarrido.sazanami.online.metadata.OnlineMetadataComparison
import io.github.rsgarrido.sazanami.online.metadata.OnlineMetadataFieldComparison
import io.github.rsgarrido.sazanami.online.metadata.OnlineMetadataProposal
import io.github.rsgarrido.sazanami.online.metadata.OnlineMetadataSelectionShortcut
import io.github.rsgarrido.sazanami.online.metadata.OnlineMetadataVariant
import io.github.rsgarrido.sazanami.online.metadata.OnlineRecordingMatch
import io.github.rsgarrido.sazanami.online.metadata.OnlineReleaseMatch
import io.github.rsgarrido.sazanami.online.metadata.OnlineTrackMatch
import io.github.rsgarrido.sazanami.online.metadataapplication.OnlineMetadataAcknowledgement
import io.github.rsgarrido.sazanami.online.metadataapplication.OnlineMetadataApplicationReview
import io.github.rsgarrido.sazanami.online.metadataapplication.messageRes
import io.github.rsgarrido.sazanami.online.metadatasearch.OnlineLocalTrackStatus
import io.github.rsgarrido.sazanami.online.metadatasearch.OnlineMetadataComparisonStatus
import io.github.rsgarrido.sazanami.online.metadatasearch.OnlineMetadataResults
import io.github.rsgarrido.sazanami.online.metadatasearch.OnlineMetadataStep
import io.github.rsgarrido.sazanami.online.metadataworkflow.OnlineMetadataClosedWrite
import io.github.rsgarrido.sazanami.online.metadataworkflow.OnlineMetadataWorkflowState
import io.github.rsgarrido.sazanami.online.metadataworkflow.OnlineMetadataWriteStatus
import io.github.rsgarrido.sazanami.online.musicbrainz.MusicBrainzTrackOccurrence
import io.github.rsgarrido.sazanami.ui.library.ArtistPictureMessage
import io.github.rsgarrido.sazanami.ui.library.ArtworkCheckboxRow
import io.github.rsgarrido.sazanami.ui.library.ArtworkNote
import io.github.rsgarrido.sazanami.ui.library.ArtworkStatusMessage
import io.github.rsgarrido.sazanami.ui.library.BackButton
import io.github.rsgarrido.sazanami.ui.library.DevelopmentNotice
import io.github.rsgarrido.sazanami.ui.library.ReleaseSummary
import io.github.rsgarrido.sazanami.ui.library.detailPaneNoticeRes
import io.github.rsgarrido.sazanami.ui.lyrics.OnlineLyricsSearchLayout
import io.github.rsgarrido.sazanami.ui.lyrics.formatLyricsDuration
import io.github.rsgarrido.sazanami.ui.lyrics.onlineLyricsSearchLayout
import io.github.rsgarrido.sazanami.ui.player.findActivity
import java.util.UUID

internal const val OnlineMetadataEntryTag = "online_metadata_entry"
internal const val OnlineMetadataUnsavedTag = "online_metadata_unsaved"
internal const val OnlineMetadataUnsavedDiscardTag = "online_metadata_unsaved_discard"
internal const val OnlineMetadataSearchTag = "online_metadata_search"
internal const val OnlineMetadataTitleFieldTag = "online_metadata_title_field"
internal const val OnlineMetadataArtistFieldTag = "online_metadata_artist_field"
internal const val OnlineMetadataAlbumFieldTag = "online_metadata_album_field"
internal const val OnlineMetadataSearchButtonTag = "online_metadata_search_button"
internal const val OnlineMetadataCloseTag = "online_metadata_close"
internal const val OnlineMetadataRecordingsTag = "online_metadata_recordings"
internal const val OnlineMetadataDetailTag = "online_metadata_detail"
internal const val OnlineMetadataStatusTag = "online_metadata_status"
internal const val OnlineMetadataMoreTag = "online_metadata_more"
internal const val OnlineMetadataSyntheticNoticeTag = "online_metadata_synthetic_notice"
internal const val OnlineMetadataSelectedCountTag = "online_metadata_selected_count"
internal const val OnlineMetadataReviewButtonTag = "online_metadata_review_button"
internal const val OnlineMetadataWriteStatusTag = "online_metadata_write_status"
internal const val OnlineMetadataReviewTag = "online_metadata_review"
internal const val OnlineMetadataConfirmTag = "online_metadata_confirm"
internal const val OnlineMetadataStopTag = "online_metadata_stop"
internal const val OnlineMetadataUseTrackTag = "online_metadata_use_track"
internal const val ClosedOnlineMetadataWriteTag = "closed_online_metadata_write"
internal const val ClosedOnlineMetadataWriteDoneTag = "closed_online_metadata_write_done"
internal fun onlineMetadataRecordingTag(index: Int) = "online_metadata_recording_$index"
internal fun onlineMetadataReleaseTag(index: Int) = "online_metadata_release_$index"
internal fun onlineMetadataTrackTag(index: Int) = "online_metadata_track_$index"
internal fun onlineMetadataProposalTag(proposal: OnlineMetadataProposal, index: Int) =
    "online_metadata_proposal_${proposal.field.name.lowercase()}_$index"
internal fun onlineMetadataShortcutTag(shortcut: OnlineMetadataSelectionShortcut) =
    "online_metadata_select_${shortcut.name.lowercase()}"
internal fun onlineMetadataAcceptTag(acknowledgement: OnlineMetadataAcknowledgement) =
    "online_metadata_accept_${acknowledgement.name.lowercase()}"

/** Supplied by the music route; null where online metadata is not composed. */
internal val LocalOnlineMetadataSearch = staticCompositionLocalOf<OnlineMetadataSearchHost?> { null }

// --- Entry point ------------------------------------------------------------------------------------------

/**
 * Opens the search for the song in [editor]. Nothing is shown where the feature does not exist in
 * this build, or online access or the metadata category is not authorized. Opening sends nothing.
 *
 * What was entered and not saved is never overwritten or mixed with what is found: the user saves it,
 * or discards it here on purpose, first.
 */
@Composable
internal fun OnlineMetadataSearchEntry(editor: SongTagEditorController, enabled: Boolean) {
    val host = LocalOnlineMetadataSearch.current ?: return
    if (host.source == null) return
    val available by host.entryAvailable.collectAsStateWithLifecycle()
    if (!available) return
    var askAboutChanges by rememberSaveable { mutableStateOf(false) }
    var hasFailed by remember { mutableStateOf(false) }
    val open = {
        val opening = editor.state?.song?.let(host::open)
        askAboutChanges = opening == OnlineMetadataOpening.UNSAVED_CHANGES
        hasFailed = opening == OnlineMetadataOpening.UNAVAILABLE
    }
    Column(Modifier.fillMaxWidth().padding(top = 16.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
        OutlinedButton(onClick = open, enabled = enabled, modifier = Modifier.heightIn(min = 48.dp).testTag(OnlineMetadataEntryTag)) {
            Text(stringResource(R.string.online_metadata_find))
        }
        if (hasFailed) {
            Text(
                stringResource(R.string.online_metadata_open_failed),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.error,
                modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite }
            )
        }
    }
    if (askAboutChanges) {
        OnlineMetadataUnsavedChangesDialog(
            onKeepEditing = { askAboutChanges = false },
            onDiscard = {
                editor.reload()
                open()
            }
        )
    }
}

@Composable
internal fun OnlineMetadataUnsavedChangesDialog(onKeepEditing: () -> Unit, onDiscard: () -> Unit) {
    AlertDialog(
        onDismissRequest = onKeepEditing,
        modifier = Modifier.testTag(OnlineMetadataUnsavedTag),
        title = { Text(stringResource(R.string.online_metadata_unsaved_title)) },
        text = { Text(stringResource(R.string.online_metadata_unsaved_body), Modifier.verticalScroll(rememberScrollState())) },
        confirmButton = {
            TextButton(onClick = onDiscard, modifier = Modifier.testTag(OnlineMetadataUnsavedDiscardTag)) {
                Text(stringResource(R.string.online_metadata_unsaved_discard))
            }
        },
        dismissButton = { TextButton(onClick = onKeepEditing) { Text(stringResource(R.string.metadata_keep_editing)) } }
    )
}

// --- Dialog -----------------------------------------------------------------------------------------------

/** What the interface can ask for; every action is checked again by the workflow, the session and the applier. */
internal class OnlineMetadataSearchActions(
    val onClose: () -> Unit,
    val onSearch: (title: String, artist: String, album: String?) -> Unit,
    val onCancelSearch: () -> Unit,
    val onMoreRecordings: () -> Unit,
    val onSelectRecording: (MusicBrainzId) -> Unit,
    val onBackToRecordings: () -> Unit,
    val onCancelReleases: () -> Unit,
    val onMoreReleases: () -> Unit,
    val onSelectRelease: (MusicBrainzId) -> Unit,
    val onBackToReleases: () -> Unit,
    val onCancelTracks: () -> Unit,
    val onSelectTrack: (MusicBrainzId) -> Unit,
    val onBackToTracks: () -> Unit,
    val onSetSelected: (OnlineMetadataProposal, Boolean) -> Unit,
    val onSelectFields: (OnlineMetadataSelectionShortcut) -> Unit,
    val onReview: () -> Unit,
    val onAcknowledge: (OnlineMetadataApplicationReview, OnlineMetadataAcknowledgement, Boolean) -> Unit,
    val onConfirm: (OnlineMetadataApplicationReview) -> Unit,
    val onDismissReview: (OnlineMetadataApplicationReview) -> Unit,
    val onCancelWrite: () -> Unit,
    val onBackToComparison: () -> Unit
)

/**
 * Shows the search while the host has it open, and asks the system for access to the file of a
 * confirmed change. Composed at one fixed place, so that an answer reaches the screen that replaced
 * the one that asked, and only ever for its own request.
 *
 * When the screen goes away for good the search ends, and whatever became of the file is told by
 * [ClosedOnlineMetadataWriteHost]; a configuration change ends nothing.
 */
@Composable
internal fun OnlineMetadataSearchDialogHost(writeRequest: (Context, Song) -> IntentSenderRequest = ::mediaStoreWriteRequest) {
    val host = LocalOnlineMetadataSearch.current ?: return
    val source = host.source ?: return
    val context = LocalContext.current
    DisposableEffect(host, context) {
        onDispose { if (context.findActivity()?.isChangingConfigurations != true) host.leave() }
    }
    val state by host.state.collectAsStateWithLifecycle()

    var requested by rememberSaveable { mutableStateOf<String?>(null) }
    val accessLauncher = rememberLauncherForActivityResult(ActivityResultContracts.StartIntentSenderForResult()) { result ->
        val request = requested
        requested = null
        if (request != null) host.onAccessResult(request, granted = result.resultCode == Activity.RESULT_OK)
    }
    val awaiting = (state?.write as? OnlineMetadataWriteStatus.AwaitingAccess)?.request
    LaunchedEffect(awaiting) {
        val request = awaiting ?: return@LaunchedEffect
        val song = host.takeAccessRequest(request) ?: return@LaunchedEffect
        try {
            val intent = writeRequest(context, song)
            requested = request
            accessLauncher.launch(intent)
        } catch (exception: Exception) {
            Log.w("OnlineMetadata", "Could not request write permission", exception)
            requested = null
            host.onAccessRequestFailed(request)
        }
    }

    val actions = remember(host) {
        OnlineMetadataSearchActions(
            onClose = host::requestClose,
            onSearch = host::search,
            onCancelSearch = host::cancelSearch,
            onMoreRecordings = host::loadMoreRecordings,
            onSelectRecording = host::selectRecording,
            onBackToRecordings = host::clearRecording,
            onCancelReleases = host::cancelReleases,
            onMoreReleases = host::loadMoreReleases,
            onSelectRelease = host::selectRelease,
            onBackToReleases = host::clearRelease,
            onCancelTracks = host::cancelTracks,
            onSelectTrack = host::selectTrack,
            onBackToTracks = host::clearTrack,
            onSetSelected = host::setSelected,
            onSelectFields = host::selectFields,
            onReview = host::review,
            onAcknowledge = host::acknowledge,
            onConfirm = host::confirm,
            onDismissReview = host::dismissReview,
            onCancelWrite = host::cancelWrite,
            onBackToComparison = host::goBack
        )
    }
    state?.let { OnlineMetadataSearchDialog(it, source.developmentNoticeRes, actions) }
}

@Composable
internal fun OnlineMetadataSearchDialog(state: OnlineMetadataWorkflowState, developmentNoticeRes: Int?, actions: OnlineMetadataSearchActions) {
    val configuration = LocalConfiguration.current
    val layout = onlineLyricsSearchLayout(
        configuration.screenWidthDp.toFloat(),
        configuration.screenHeightDp.toFloat(),
        LocalDensity.current.fontScale
    )
    Dialog(
        onDismissRequest = {
            when (onlineMetadataBack(state)) {
                OnlineMetadataBack.STAY -> Unit
                OnlineMetadataBack.STOP_WAITING -> actions.onCancelWrite()
                OnlineMetadataBack.TO_COMPARISON -> actions.onBackToComparison()
                OnlineMetadataBack.TO_TRACKS -> actions.onBackToTracks()
                OnlineMetadataBack.TO_RELEASES -> actions.onBackToReleases()
                OnlineMetadataBack.TO_RECORDINGS -> actions.onBackToRecordings()
                OnlineMetadataBack.CLOSE -> actions.onClose()
            }
        },
        properties = DialogProperties(dismissOnClickOutside = false, usePlatformDefaultWidth = false, decorFitsSystemWindows = false)
    ) {
        SearchSurface(layout) { OnlineMetadataSearchContent(state, layout, developmentNoticeRes, actions) }
    }
    (state.write as? OnlineMetadataWriteStatus.Confirming)?.let { OnlineMetadataReviewDialog(state, it, developmentNoticeRes, actions) }
}

/** The bounds of a metadata search, of one song or of several. */
@Composable
internal fun SearchSurface(layout: OnlineLyricsSearchLayout, tag: String = OnlineMetadataSearchTag, content: @Composable () -> Unit) {
    val title = stringResource(R.string.online_metadata_find)
    Box(Modifier.fillMaxSize().windowInsetsPadding(WindowInsets.safeDrawing), contentAlignment = Alignment.Center) {
        val surfaceModifier = when (layout) {
            OnlineLyricsSearchLayout.COMPACT -> Modifier.fillMaxSize()
            OnlineLyricsSearchLayout.MEDIUM -> Modifier.widthIn(max = 640.dp).fillMaxWidth().fillMaxHeight().padding(vertical = 16.dp)
            OnlineLyricsSearchLayout.EXPANDED -> Modifier.widthIn(max = 1080.dp).fillMaxWidth(0.94f).fillMaxHeight(0.92f)
        }
        Surface(
            modifier = surfaceModifier.testTag(tag).semantics { paneTitle = title },
            shape = if (layout == OnlineLyricsSearchLayout.COMPACT) RoundedCornerShape(0.dp) else RoundedCornerShape(28.dp),
            color = MaterialTheme.colorScheme.surface,
            tonalElevation = 2.dp
        ) { content() }
    }
}

/** Tells the texts entered in this process from those a screen of an earlier one saved. */
internal val processName = UUID.randomUUID().toString()

/** The search form as the user left it, for the one session it was entered in. */
private data class QueryDraft(val session: String = "", val title: String = "", val artist: String = "", val album: String = "") {
    companion object {
        val Saver = listSaver<QueryDraft, String>(
            save = { listOf(it.session, it.title, it.artist, it.album) },
            restore = { QueryDraft(it[0], it[1], it[2], it[3]) }
        )
    }
}

/**
 * Using the found track as one song's place in a plan for several. Its values are selected and written
 * there, so the search shows them without a selection or a review of its own.
 */
internal class OnlineMetadataTrackUse(val message: ArtistPictureMessage?, val isRunning: Boolean, val onUse: () -> Unit)

/** Stateless but for the text in the form: everything shown comes from [state], and every action goes through [actions]. */
@Composable
internal fun OnlineMetadataSearchContent(
    state: OnlineMetadataWorkflowState,
    layout: OnlineLyricsSearchLayout,
    developmentNoticeRes: Int?,
    actions: OnlineMetadataSearchActions,
    /** Null where what is found is written from here. */
    trackUse: OnlineMetadataTrackUse? = null
) {
    // Held here so the text survives while the form leaves composition on small layouts.
    val session = "$processName/${state.session.target?.sessionId}"
    var entered by rememberSaveable(stateSaver = QueryDraft.Saver) { mutableStateOf(QueryDraft()) }
    val suggested = (state.session.local as? OnlineLocalTrackStatus.Ready)?.suggested
    val query = entered.takeIf { it.session == session }
        ?: QueryDraft(session, suggested?.title.orEmpty(), suggested?.artist.orEmpty(), suggested?.album.orEmpty())
    Column(Modifier.fillMaxSize()) {
        SearchHeader(
            state.song,
            state.canClose,
            if (trackUse == null) R.string.online_metadata_close else R.string.online_metadata_batch_back_to_songs,
            actions.onClose
        )
        HorizontalDivider()
        val recordings: @Composable (Modifier) -> Unit = { modifier ->
            RecordingsPane(state, query, { entered = it }, developmentNoticeRes, actions, modifier)
        }
        // Side by side, the recordings pane already shows the development notice.
        val detail: @Composable (Boolean, Modifier) -> Unit = { showBack, modifier ->
            DetailPane(state, layout, detailPaneNoticeRes(developmentNoticeRes, layout), showBack, actions, trackUse, modifier)
        }
        val hasDetail = state.session.selectedRecording != null || state.write.isUnderWay
        when {
            layout == OnlineLyricsSearchLayout.EXPANDED -> Row(Modifier.fillMaxSize()) {
                recordings(Modifier.weight(0.42f).fillMaxHeight())
                VerticalDivider()
                Box(Modifier.weight(0.58f).fillMaxHeight()) {
                    if (hasDetail) {
                        detail(false, Modifier.fillMaxSize())
                    } else {
                        Text(
                            stringResource(R.string.online_metadata_choose_recording_hint),
                            style = MaterialTheme.typography.bodyLarge,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.align(Alignment.Center).padding(32.dp)
                        )
                    }
                }
            }
            hasDetail -> detail(true, Modifier.fillMaxSize())
            else -> recordings(Modifier.fillMaxSize())
        }
    }
}

/** Confirmed and not yet seen through: nothing else is shown beside it. */
private val OnlineMetadataWriteStatus.isUnderWay: Boolean
    get() = this is OnlineMetadataWriteStatus.AwaitingAccess || this is OnlineMetadataWriteStatus.Writing || this is OnlineMetadataWriteStatus.Ended

/** Always on screen, so it is clear which song is being changed. */
@Composable
private fun SearchHeader(song: Song, canClose: Boolean, closeRes: Int, onClose: () -> Unit) {
    Row(
        Modifier.fillMaxWidth().padding(start = 20.dp, end = 8.dp, top = 8.dp, bottom = 8.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Column(Modifier.weight(1f)) {
            Text(
                stringResource(R.string.online_metadata_find),
                style = MaterialTheme.typography.titleLarge,
                modifier = Modifier.semantics { heading() }
            )
            Text(
                stringResource(R.string.online_metadata_for) + " " + songName(song),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis
            )
        }
        // While the file is being written the screen stays, to show what became of it; see Stop.
        IconButton(onClick = onClose, enabled = canClose, modifier = Modifier.testTag(OnlineMetadataCloseTag)) {
            Icon(Icons.Filled.Close, contentDescription = stringResource(closeRes))
        }
    }
}

/** As the library shows it, which is how the user knows it. */
@Composable
internal fun songName(song: Song): String = stringResource(
    R.string.album_artwork_occupant_album_by,
    song.title.ifBlank { stringResource(R.string.metadata_unknown_title) },
    song.artist.ifBlank { stringResource(R.string.metadata_unknown_artist) }
)

// --- Recordings --------------------------------------------------------------------------------------------

@Composable
private fun RecordingsPane(
    state: OnlineMetadataWorkflowState,
    query: QueryDraft,
    onQueryChange: (QueryDraft) -> Unit,
    developmentNoticeRes: Int?,
    actions: OnlineMetadataSearchActions,
    modifier: Modifier
) {
    val keyboard = LocalSoftwareKeyboardController.current
    val step = state.session.recordings
    val searching = step is OnlineMetadataStep.Running
    val canEdit = state.session.local is OnlineLocalTrackStatus.Ready && state.canBrowse && !searching
    val canSearch = canEdit && query.title.isNotBlank() && query.artist.isNotBlank()
    val submit = {
        if (canSearch) {
            keyboard?.hide()
            actions.onSearch(query.title, query.artist, query.album.takeIf(String::isNotBlank))
        }
    }
    val results = (step as? OnlineMetadataStep.Done)?.value
    LazyColumn(
        modifier = modifier.testTag(OnlineMetadataRecordingsTag),
        contentPadding = PanePadding,
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        if (developmentNoticeRes != null) {
            item(key = "notice") { DevelopmentNotice(developmentNoticeRes, OnlineMetadataSyntheticNoticeTag) }
        }
        item(key = "form") {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                QueryField(R.string.online_metadata_query_title, query.title, canEdit, OnlineMetadataTitleFieldTag) {
                    onQueryChange(query.copy(title = it))
                }
                QueryField(R.string.online_metadata_query_artist, query.artist, canEdit, OnlineMetadataArtistFieldTag) {
                    onQueryChange(query.copy(artist = it))
                }
                QueryField(R.string.online_metadata_query_album, query.album, canEdit, OnlineMetadataAlbumFieldTag, onSubmit = submit) {
                    onQueryChange(query.copy(album = it))
                }
                if (searching) {
                    OutlinedButton(onClick = actions.onCancelSearch) { Text(stringResource(R.string.online_artist_picture_cancel_search)) }
                } else {
                    Button(onClick = submit, enabled = canSearch, modifier = Modifier.testTag(OnlineMetadataSearchButtonTag)) {
                        Text(stringResource(R.string.online_artist_picture_search_action))
                    }
                }
            }
        }
        item(key = "status") {
            Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                ArtworkStatusMessage(
                    recordingsMessage(state.session),
                    OnlineMetadataStatusTag,
                    busy = searching || state.session.local is OnlineLocalTrackStatus.Reading
                )
                // Its results are gone, so there is no comparison left to say it beside.
                if (state.session.selectedRecording == null) {
                    ArtworkStatusMessage(writeMessage(state.write), OnlineMetadataWriteStatusTag)
                }
                results?.let { ResultNotes(it) }
            }
        }
        itemsIndexed(results?.matches.orEmpty(), key = { _, match -> match.candidate.recording.id.value }) { index, match ->
            val id = match.candidate.recording.id
            ChoiceCard(
                selected = state.session.selectedRecording?.candidate?.recording?.id == id,
                enabled = state.canBrowse,
                onClick = { actions.onSelectRecording(id) },
                modifier = Modifier.testTag(onlineMetadataRecordingTag(index))
            ) { RecordingSummary(match) }
        }
        results?.let { more(it, state.canBrowse, actions.onMoreRecordings, actions.onCancelSearch) }
        if (results?.matches.orEmpty().isNotEmpty() && !state.session.origin.isSynthetic) {
            item(key = "attribution") { ArtworkNote(stringResource(R.string.online_metadata_attribution)) }
        }
    }
}

internal val PanePadding = PaddingValues(start = 20.dp, end = 20.dp, top = 12.dp, bottom = 24.dp)

@Composable
internal fun QueryField(label: Int, value: String, enabled: Boolean, tag: String, onSubmit: (() -> Unit)? = null, onChange: (String) -> Unit) {
    OutlinedTextField(
        value = value,
        onValueChange = onChange,
        label = { Text(stringResource(label)) },
        singleLine = true,
        enabled = enabled,
        keyboardOptions = KeyboardOptions(imeAction = if (onSubmit == null) ImeAction.Next else ImeAction.Search),
        keyboardActions = if (onSubmit == null) KeyboardActions.Default else KeyboardActions(onSearch = { onSubmit() }),
        modifier = Modifier.fillMaxWidth().testTag(tag)
    )
}

/** Something to choose. Being the only one, or the first one, never chooses it. */
@Composable
internal fun ChoiceCard(selected: Boolean, enabled: Boolean, onClick: () -> Unit, modifier: Modifier, content: @Composable ColumnScope.() -> Unit) {
    Surface(
        shape = RoundedCornerShape(16.dp),
        color = if (selected) MaterialTheme.colorScheme.secondaryContainer else MaterialTheme.colorScheme.surfaceContainerLow,
        modifier = modifier.fillMaxWidth().selectable(selected = selected, enabled = enabled, role = Role.Button, onClick = onClick)
    ) {
        Column(
            Modifier.padding(horizontal = 16.dp, vertical = 12.dp).heightIn(min = 24.dp),
            verticalArrangement = Arrangement.spacedBy(2.dp),
            content = content
        )
    }
}

@Composable
private fun RecordingSummary(match: OnlineRecordingMatch) {
    val recording = match.candidate.recording
    Text(recording.title, style = MaterialTheme.typography.titleMedium)
    Text(recording.credit?.text ?: stringResource(R.string.online_metadata_no_artist), style = MaterialTheme.typography.bodyMedium)
    recording.disambiguation?.let { ArtworkNote(it) }
    if (recording.isVideo == true) ArtworkNote(stringResource(R.string.online_metadata_video))
    ArtworkNote(durationText(match.duration))
    recording.firstReleaseDate?.let { ArtworkNote(stringResource(R.string.online_metadata_first_released, it)) }
    VariantNote(match.variants)
    val releases = match.candidate.releases.map { it.title }.distinct().take(MAX_NAMED_RELEASES)
    if (releases.isNotEmpty()) ArtworkNote(stringResource(R.string.online_metadata_listed_on, releases.joinToString(", ")))
}

/** The search describes many more; choosing the recording lists them all. */
private const val MAX_NAMED_RELEASES = 3

@Composable
internal fun VariantNote(variants: Set<OnlineMetadataVariant>) {
    if (variants.isNotEmpty()) ArtworkNote(variants.map { stringResource(variantRes(it)) }.joinToString(" · "))
}

@Composable
private fun durationText(duration: OnlineDurationEvidence): String {
    val locale = LocalConfiguration.current.locales[0]
    return stringResource(
        durationRes(duration),
        duration.statedMillis?.let { formatLyricsDuration(it, locale) }.orEmpty(),
        duration.localMillis?.let { formatLyricsDuration(it, locale) }.orEmpty()
    )
}

@Composable
internal fun ResultNotes(results: OnlineMetadataResults<*>) {
    results.totalCount?.takeIf { it > results.matches.size && results.matches.isNotEmpty() }?.let {
        ArtworkNote(stringResource(R.string.online_metadata_shown_of_total, results.matches.size, it))
    }
    if (results.skippedRecords > 0) ArtworkNote(stringResource(R.string.online_artist_picture_skipped))
}

/** Continues a list, only when the user asks for it. */
internal fun LazyListScope.more(results: OnlineMetadataResults<*>, enabled: Boolean, onMore: () -> Unit, onCancel: () -> Unit) {
    val loading = results.more is OnlineMetadataStep.Running
    if (!results.hasMore && moreMessage(results.more) == null) return
    item(key = "more") {
        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            ArtworkStatusMessage(moreMessage(results.more), OnlineMetadataMoreTag + "_status", busy = loading)
            if (loading) {
                OutlinedButton(onClick = onCancel) { Text(stringResource(R.string.album_artwork_cancel)) }
            } else if (results.hasMore) {
                OutlinedButton(onClick = onMore, enabled = enabled, modifier = Modifier.testTag(OnlineMetadataMoreTag)) {
                    Text(stringResource(R.string.online_metadata_show_more))
                }
            }
        }
    }
}

// --- Releases, tracks and the comparison ---------------------------------------------------------------------

@Composable
private fun DetailPane(
    state: OnlineMetadataWorkflowState,
    layout: OnlineLyricsSearchLayout,
    developmentNoticeRes: Int?,
    showBack: Boolean,
    actions: OnlineMetadataSearchActions,
    trackUse: OnlineMetadataTrackUse?,
    modifier: Modifier
) {
    val session = state.session
    val recording = session.selectedRecording
    val release = session.selectedRelease
    val track = session.selectedTrack
    LazyColumn(
        modifier = modifier.testTag(OnlineMetadataDetailTag),
        contentPadding = PanePadding,
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        if (developmentNoticeRes != null) {
            item(key = "notice") { DevelopmentNotice(developmentNoticeRes, OnlineMetadataSyntheticNoticeTag) }
        }
        when {
            state.write.isUnderWay -> written(state, actions)
            recording == null -> Unit
            release == null -> releases(state, recording, showBack, actions)
            track == null -> tracks(state, release, actions)
            else -> comparison(state, release, track, layout, actions, trackUse)
        }
    }
}

internal fun LazyListScope.back(label: Int, enabled: Boolean, onClick: () -> Unit) =
    item(key = "back") { BackButton(label, enabled, onClick) }

/** Asking for the same again, or giving up a request that is on its way. */
internal fun LazyListScope.stepButton(step: OnlineMetadataStep<*>, onCancel: () -> Unit, onRetry: () -> Unit) {
    when {
        step is OnlineMetadataStep.Running -> item(key = "cancel") {
            OutlinedButton(onClick = onCancel) { Text(stringResource(R.string.album_artwork_cancel)) }
        }
        stepCanRetry(step) -> item(key = "retry") {
            OutlinedButton(onClick = onRetry) { Text(stringResource(R.string.online_artist_picture_preview_retry)) }
        }
    }
}

private fun LazyListScope.releases(
    state: OnlineMetadataWorkflowState,
    recording: OnlineRecordingMatch,
    showBack: Boolean,
    actions: OnlineMetadataSearchActions
) {
    val step = state.session.releases
    val results = (step as? OnlineMetadataStep.Done)?.value
    if (showBack) back(R.string.online_metadata_back_to_recordings, state.canBrowse, actions.onBackToRecordings)
    item(key = "recording") { Column(verticalArrangement = Arrangement.spacedBy(2.dp)) { RecordingSummary(recording) } }
    item(key = "status") {
        Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
            ArtworkStatusMessage(releasesMessage(state.session), OnlineMetadataStatusTag, busy = step is OnlineMetadataStep.Running)
            if (results?.matches.orEmpty().isNotEmpty()) ArtworkNote(stringResource(R.string.online_metadata_choose_release_hint))
            results?.let { ResultNotes(it) }
        }
    }
    stepButton(step, actions.onCancelReleases) { actions.onSelectRecording(recording.candidate.recording.id) }
    itemsIndexed(results?.matches.orEmpty(), key = { _, match -> match.release.id.value }) { index, match ->
        ChoiceCard(
            selected = false,
            enabled = state.canBrowse,
            onClick = { actions.onSelectRelease(match.release.id) },
            modifier = Modifier.testTag(onlineMetadataReleaseTag(index))
        ) {
            ReleaseSummary(match.release)
            VariantNote(match.variants)
        }
    }
    results?.let { more(it, state.canBrowse, actions.onMoreReleases, actions.onCancelReleases) }
}

private fun LazyListScope.tracks(state: OnlineMetadataWorkflowState, release: OnlineReleaseMatch, actions: OnlineMetadataSearchActions) {
    val step = state.session.tracks
    val found = (step as? OnlineMetadataStep.Done)?.value
    back(R.string.online_album_artwork_back_to_releases, state.canBrowse, actions.onBackToReleases)
    item(key = "release") { ReleaseSummary(release.release, isHeading = true) }
    item(key = "status") {
        Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
            ArtworkStatusMessage(tracksMessage(state.session), OnlineMetadataStatusTag, busy = step is OnlineMetadataStep.Running)
            if (found != null) ArtworkNote(stringResource(R.string.online_metadata_choose_track_hint))
            if (found?.mayBeIncomplete == true) ArtworkNote(stringResource(R.string.online_metadata_tracks_incomplete))
        }
    }
    stepButton(step, actions.onCancelTracks) { actions.onSelectRelease(release.release.id) }
    itemsIndexed(found?.matches.orEmpty(), key = { _, match -> match.occurrence.track.id.value }) { index, match ->
        ChoiceCard(
            selected = false,
            enabled = state.canBrowse,
            onClick = { actions.onSelectTrack(match.occurrence.track.id) },
            modifier = Modifier.testTag(onlineMetadataTrackTag(index))
        ) { TrackSummary(match) }
    }
}

@Composable
private fun TrackSummary(match: OnlineTrackMatch) {
    val track = match.occurrence.track
    Text(trackPlaceText(match.occurrence), style = MaterialTheme.typography.titleMedium)
    // Only as this release has it: what it does not state is not filled in from the recording.
    track.title?.let { Text(it, style = MaterialTheme.typography.bodyMedium) }
    ArtworkNote(track.credit?.text ?: stringResource(R.string.online_metadata_no_artist))
    ArtworkNote(durationText(match.duration))
}

@Composable
internal fun trackPlaceText(occurrence: MusicBrainzTrackOccurrence): String {
    val place = trackPlace(occurrence)
    val medium = occurrence.medium
    return listOfNotNull(
        place.position?.let { stringResource(R.string.online_metadata_track_place, place.medium, it) }
            ?: stringResource(R.string.online_metadata_track_disc, place.medium),
        place.kindRes?.let { stringResource(it) },
        medium.title?.takeIf(String::isNotBlank),
        medium.format?.takeIf(String::isNotBlank),
        place.printed?.let { stringResource(R.string.online_metadata_track_printed, it) }
    ).joinToString(" · ")
}

private fun LazyListScope.comparison(
    state: OnlineMetadataWorkflowState,
    release: OnlineReleaseMatch,
    track: OnlineTrackMatch,
    layout: OnlineLyricsSearchLayout,
    actions: OnlineMetadataSearchActions,
    trackUse: OnlineMetadataTrackUse?
) {
    val status = state.session.comparison
    val comparison = (status as? OnlineMetadataComparisonStatus.Ready)?.comparison
    back(R.string.online_metadata_back_to_tracks, state.canBrowse, actions.onBackToTracks)
    item(key = "release") {
        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            ReleaseSummary(release.release, isHeading = true)
            TrackSummary(track)
        }
    }
    item(key = "status") {
        val message = if (trackUse != null && comparison != null) {
            ArtistPictureMessage.text(R.string.online_metadata_batch_lookup_hint)
        } else {
            comparisonMessage(status)
        }
        ArtworkStatusMessage(message, OnlineMetadataStatusTag, busy = status is OnlineMetadataComparisonStatus.Comparing)
    }
    if (comparison == null) return
    if (trackUse != null) {
        item(key = "use") {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                ArtworkStatusMessage(trackUse.message, OnlineMetadataWriteStatusTag, busy = trackUse.isRunning)
                Button(onClick = trackUse.onUse, enabled = !trackUse.isRunning, modifier = Modifier.testTag(OnlineMetadataUseTrackTag)) {
                    Text(stringResource(R.string.online_metadata_batch_use_track))
                }
            }
        }
    }
    leadingTagRes(comparison.leadingTag)?.let { res -> item(key = "leading_tag") { ArtworkNote(stringResource(res)) } }
    if (trackUse == null) item(key = "shortcuts") { SelectionShortcuts(comparison, state.canBrowse, actions) }
    items(comparison.fields, key = { it.field.name }) { field ->
        FieldCard(
            field, comparison, state.canBrowse,
            isWide = layout != OnlineLyricsSearchLayout.COMPACT,
            onSetSelected = actions.onSetSelected.takeIf { trackUse == null }
        )
    }
    if (trackUse == null) item(key = "review") { ReviewFooter(state, comparison, actions) }
}

/** Selecting several fields at once. Nothing is selected before one of these is pressed, and each is offered only while it changes something. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun SelectionShortcuts(comparison: OnlineMetadataComparison, enabled: Boolean, actions: OnlineMetadataSearchActions) {
    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            OnlineMetadataSelectionShortcut.entries.forEach { shortcut ->
                val changesSomething = remember(comparison, shortcut) { comparison.withShortcut(shortcut) != null }
                OutlinedButton(
                    onClick = { actions.onSelectFields(shortcut) },
                    enabled = enabled && changesSomething,
                    modifier = Modifier.heightIn(min = 48.dp).testTag(onlineMetadataShortcutTag(shortcut))
                ) { Text(stringResource(shortcutRes(shortcut))) }
            }
        }
        // Beside what changes several at once, where a screen reader tells how many that were.
        val count = comparison.selected.size
        Text(
            pluralStringResource(R.plurals.online_metadata_selected, count, count),
            style = MaterialTheme.typography.titleSmall,
            modifier = Modifier.testTag(OnlineMetadataSelectedCountTag).semantics { liveRegion = LiveRegionMode.Polite }
        )
        if (remember(comparison) { comparison.leavesChoicesToTheUser }) {
            ArtworkNote(stringResource(R.string.online_metadata_select_left_to_user))
        }
    }
}

/** What the file holds in one field beside what the source states, each value with a choice of its own. */
@Composable
internal fun FieldCard(
    field: OnlineMetadataFieldComparison,
    comparison: OnlineMetadataComparison,
    enabled: Boolean,
    isWide: Boolean,
    /** Null where nothing can be selected. */
    onSetSelected: ((OnlineMetadataProposal, Boolean) -> Unit)?
) {
    Surface(shape = RoundedCornerShape(16.dp), color = MaterialTheme.colorScheme.surfaceContainerLow, modifier = Modifier.fillMaxWidth()) {
        Column(Modifier.padding(horizontal = 16.dp, vertical = 12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(
                stringResource(fieldRes(field.field)),
                style = MaterialTheme.typography.titleMedium,
                modifier = Modifier.semantics { heading() }
            )
            if (isWide) {
                Row(horizontalArrangement = Arrangement.spacedBy(16.dp)) {
                    CurrentValues(field, Modifier.weight(1f))
                    ProposedValues(field, comparison, enabled, onSetSelected, Modifier.weight(1f))
                }
            } else {
                CurrentValues(field, Modifier.fillMaxWidth())
                ProposedValues(field, comparison, enabled, onSetSelected, Modifier.fillMaxWidth())
            }
        }
    }
}

/** Only what the file itself holds, never what the library shows in place of a missing value. */
@Composable
private fun CurrentValues(field: OnlineMetadataFieldComparison, modifier: Modifier) {
    Column(modifier, verticalArrangement = Arrangement.spacedBy(2.dp)) {
        Text(stringResource(R.string.online_metadata_current), style = MaterialTheme.typography.labelLarge)
        val current = replacedLines(field.stored)
        if (current.isEmpty()) ArtworkNote(stringResource(R.string.online_metadata_current_none))
        current.forEach { Text(valueText(it), style = MaterialTheme.typography.bodyMedium) }
        if (field.proposals.any { it.replacesSeveralValues }) ArtworkNote(stringResource(R.string.online_metadata_several_values))
        RemainingValues(remainingLines(field.stored))
    }
}

@Composable
private fun RemainingValues(lines: List<StoredValueLine>) {
    lines.forEach { ArtworkNote(stringResource(R.string.online_metadata_value_stays, it.text, placesText(it.places))) }
}

@Composable
private fun valueText(line: StoredValueLine): String =
    if (line.places.isEmpty()) line.text else stringResource(R.string.online_metadata_value_in_place, line.text, placesText(line.places))

@Composable
private fun placesText(places: List<Int>): String = places.map { stringResource(it) }.joinToString(", ")

@Composable
private fun ProposedValues(
    field: OnlineMetadataFieldComparison,
    comparison: OnlineMetadataComparison,
    enabled: Boolean,
    onSetSelected: ((OnlineMetadataProposal, Boolean) -> Unit)?,
    modifier: Modifier
) {
    Column(modifier, verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Text(stringResource(R.string.online_metadata_proposed), style = MaterialTheme.typography.labelLarge)
        if (field.proposals.isEmpty()) ArtworkNote(stringResource(R.string.online_metadata_proposed_none))
        if (onSetSelected != null && field.proposals.count { it.isSelectable } > 1) ArtworkNote(stringResource(R.string.online_metadata_proposed_one_of))
        field.proposals.forEachIndexed { index, proposal ->
            val tag = Modifier.testTag(onlineMetadataProposalTag(proposal, index))
            if (proposal.isSelectable && onSetSelected != null) {
                val description = stringResource(
                    R.string.online_metadata_proposal_description,
                    stringResource(fieldRes(proposal.field)),
                    stringResource(kindRes(proposal.kind) ?: R.string.online_metadata_proposed),
                    proposal.value,
                    stringResource(proposalStatusRes(proposal))
                )
                ArtworkCheckboxRow(
                    checked = comparison.isSelected(proposal),
                    onCheckedChange = { onSetSelected(proposal, it) },
                    enabled = enabled,
                    // Heard on its own, a value would not say which field it is for.
                    modifier = tag.semantics { contentDescription = description }
                ) { ProposedValue(proposal) }
            } else {
                // Nothing to choose: it is in the file already, or cannot be stored there.
                Box(tag.semantics(mergeDescendants = true) {}) { ProposedValue(proposal) }
            }
        }
        val selected = comparison.selected.firstOrNull { it.field == field.field }
        if (selected?.mayRegroupAlbum == true) ArtworkNote(stringResource(R.string.online_metadata_note_album))
        if (selected?.mayRegroupArtist == true) ArtworkNote(stringResource(R.string.online_metadata_note_artist))
    }
}

@Composable
private fun ProposedValue(proposal: OnlineMetadataProposal) {
    Column {
        Text(proposal.value, style = MaterialTheme.typography.bodyMedium)
        kindRes(proposal.kind)?.let { ArtworkNote(stringResource(it)) }
        ArtworkNote(stringResource(proposalStatusRes(proposal)))
    }
}

@Composable
private fun ReviewFooter(state: OnlineMetadataWorkflowState, comparison: OnlineMetadataComparison, actions: OnlineMetadataSearchActions) {
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        val count = comparison.selected.size
        Text(
            pluralStringResource(R.plurals.online_metadata_selected, count, count),
            style = MaterialTheme.typography.titleSmall
        )
        ArtworkStatusMessage(writeMessage(state.write), OnlineMetadataWriteStatusTag, busy = writeIsBusy(state.write))
        Button(onClick = actions.onReview, enabled = state.canReview, modifier = Modifier.testTag(OnlineMetadataReviewButtonTag)) {
            Text(stringResource(R.string.online_metadata_review_action))
        }
    }
}

// --- Review and outcome ----------------------------------------------------------------------------------------

/**
 * The explicit decision to write exactly the reviewed values into the reviewed file. Whatever goes
 * beyond replacing one value has to be accepted point by point, and nothing is accepted beforehand.
 */
@Composable
internal fun OnlineMetadataReviewDialog(
    state: OnlineMetadataWorkflowState,
    confirming: OnlineMetadataWriteStatus.Confirming,
    developmentNoticeRes: Int?,
    actions: OnlineMetadataSearchActions
) {
    val review = confirming.review
    AlertDialog(
        onDismissRequest = { actions.onDismissReview(review) },
        properties = DialogProperties(dismissOnClickOutside = false),
        modifier = Modifier.testTag(OnlineMetadataReviewTag),
        title = { Text(stringResource(R.string.online_metadata_review_title)) },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                if (developmentNoticeRes != null) DevelopmentNotice(developmentNoticeRes, OnlineMetadataSyntheticNoticeTag)
                Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    Text(stringResource(R.string.online_metadata_review_song, songName(review.song)))
                    ArtworkNote(stringResource(R.string.online_metadata_review_file, review.song.filePath))
                }
                state.session.selectedRelease?.let { release ->
                    Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                        Text(stringResource(R.string.online_metadata_review_release), style = MaterialTheme.typography.titleSmall)
                        ReleaseSummary(release.release)
                        ArtworkNote(trackPlaceText(review.comparison.occurrence))
                    }
                }
                Text(stringResource(R.string.online_metadata_review_body))
                review.changes.forEach { ReviewedChange(it) }
                leadingTagRes(review.comparison.leadingTag)?.let { ArtworkNote(stringResource(it)) }
                if (review.comparison.regroupingChanges.isNotEmpty()) ArtworkNote(stringResource(R.string.online_metadata_note_album))
                if (review.comparison.artistChanges.isNotEmpty()) ArtworkNote(stringResource(R.string.online_metadata_note_artist))
                if (review.required.isNotEmpty()) {
                    Text(stringResource(R.string.online_metadata_review_confirm_each), style = MaterialTheme.typography.titleSmall)
                }
                OnlineMetadataAcknowledgement.entries.filter { it in review.required }.forEach { acknowledgement ->
                    ArtworkCheckboxRow(
                        checked = acknowledgement in confirming.accepted,
                        onCheckedChange = { actions.onAcknowledge(review, acknowledgement, it) },
                        modifier = Modifier.testTag(onlineMetadataAcceptTag(acknowledgement))
                    ) { Text(stringResource(acknowledgement.messageRes)) }
                }
            }
        },
        confirmButton = {
            TextButton(
                onClick = { actions.onConfirm(review) },
                enabled = confirming.canConfirm,
                modifier = Modifier.testTag(OnlineMetadataConfirmTag)
            ) { Text(stringResource(R.string.online_metadata_confirm)) }
        },
        dismissButton = {
            TextButton(onClick = { actions.onDismissReview(review) }) { Text(stringResource(R.string.album_artwork_cancel)) }
        }
    )
}

@Composable
internal fun ReviewedChange(change: OnlineMetadataProposal) {
    Column(Modifier.semantics(mergeDescendants = true) {}, verticalArrangement = Arrangement.spacedBy(2.dp)) {
        Text(stringResource(fieldRes(change.field)), style = MaterialTheme.typography.titleSmall)
        val current = replacedLines(change.stored)
        if (current.isEmpty()) ArtworkNote(stringResource(R.string.online_metadata_review_now, stringResource(R.string.online_metadata_current_none)))
        current.forEach { ArtworkNote(stringResource(R.string.online_metadata_review_now, valueText(it))) }
        Text(stringResource(R.string.online_metadata_review_new, change.value), style = MaterialTheme.typography.bodyMedium)
        kindRes(change.kind)?.let { ArtworkNote(stringResource(it)) }
        if (change.replacesSeveralValues) ArtworkNote(stringResource(R.string.online_metadata_review_several))
        RemainingValues(remainingLines(change.stored))
    }
}

/** From the confirmation to what became of the file. */
@OptIn(ExperimentalLayoutApi::class)
private fun LazyListScope.written(state: OnlineMetadataWorkflowState, actions: OnlineMetadataSearchActions) {
    val write = state.write
    item(key = "write") {
        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            ArtworkStatusMessage(writeMessage(write), OnlineMetadataWriteStatusTag, busy = writeIsBusy(write))
            if (write is OnlineMetadataWriteStatus.Ended) outcomeNotes(write.outcome).forEach { ArtworkNote(stringResource(it)) }
        }
    }
    item(key = "write_actions") {
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            when (write) {
                is OnlineMetadataWriteStatus.AwaitingAccess, is OnlineMetadataWriteStatus.Writing -> OutlinedButton(
                    onClick = actions.onCancelWrite,
                    enabled = (write as? OnlineMetadataWriteStatus.Writing)?.stopping != true,
                    modifier = Modifier.testTag(OnlineMetadataStopTag)
                ) { Text(stringResource(R.string.online_metadata_stop)) }
                is OnlineMetadataWriteStatus.Ended -> {
                    Button(onClick = actions.onClose) { Text(stringResource(R.string.online_artist_picture_done)) }
                    if (write.canGoBack) {
                        OutlinedButton(onClick = actions.onBackToComparison) { Text(stringResource(R.string.online_metadata_back_to_comparison)) }
                    }
                }
                else -> Unit
            }
        }
    }
}

/**
 * Tells what became of a confirmed change whose search was gone first, such as when online access was
 * turned off or the app was closed meanwhile. Composed once at the app root: it needs neither the
 * search nor online access. One at a time, and each until the user has seen it.
 */
@Composable
internal fun ClosedOnlineMetadataWriteHost() {
    val host = LocalOnlineMetadataSearch.current ?: return
    val unseen by host.unseenWrites.collectAsStateWithLifecycle()
    unseen.firstOrNull()?.let { ClosedOnlineMetadataWriteDialog(it, onDone = { host.onWriteSeen(it) }) }
}

@Composable
internal fun ClosedOnlineMetadataWriteDialog(closed: OnlineMetadataClosedWrite, onDone: () -> Unit) {
    AlertDialog(
        onDismissRequest = onDone,
        properties = DialogProperties(dismissOnClickOutside = false),
        modifier = Modifier.testTag(ClosedOnlineMetadataWriteTag),
        title = { Text(stringResource(R.string.online_metadata_closed_title)) },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Text(
                    stringResource(
                        R.string.online_metadata_review_song,
                        closed.songTitle.ifBlank { stringResource(R.string.metadata_unknown_title) }
                    )
                )
                ArtworkStatusMessage(outcomeMessage(closed.outcome), OnlineMetadataWriteStatusTag)
                outcomeNotes(closed.outcome).filter { it != R.string.online_metadata_written_note }.forEach { ArtworkNote(stringResource(it)) }
                if (closed.isSynthetic) ArtworkNote(stringResource(R.string.online_metadata_closed_synthetic))
            }
        },
        confirmButton = {
            TextButton(onClick = onDone, modifier = Modifier.testTag(ClosedOnlineMetadataWriteDoneTag)) {
                Text(stringResource(R.string.online_artist_picture_done))
            }
        }
    )
}
