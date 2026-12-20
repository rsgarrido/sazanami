package io.github.rsgarrido.sazanami.ui.lyrics

import android.app.Activity
import android.os.Build
import android.provider.MediaStore
import android.util.Log
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.IntentSenderRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.outlined.HelpOutline
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.ExpandLess
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.outlined.SaveAs
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material.icons.outlined.Info
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilterChip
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
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.MutableState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.collapse
import androidx.compose.ui.semantics.expand
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.paneTitle
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import io.github.rsgarrido.sazanami.R
import io.github.rsgarrido.sazanami.data.Song
import io.github.rsgarrido.sazanami.lyrics.LyricCueContent
import io.github.rsgarrido.sazanami.lyrics.LyricsDocument
import io.github.rsgarrido.sazanami.online.OnlineLyricsSearchHost
import io.github.rsgarrido.sazanami.online.OnlineLyricsSearchVisibility
import io.github.rsgarrido.sazanami.online.lyrics.OnlineLyricsAssessment
import io.github.rsgarrido.sazanami.online.lyrics.OnlineLyricsFormat
import io.github.rsgarrido.sazanami.online.lyrics.OnlineLyricsMatchLevel
import io.github.rsgarrido.sazanami.online.lyrics.OnlineLyricsPreparation
import io.github.rsgarrido.sazanami.online.lyricsearch.OnlineLyricsCandidateRef
import io.github.rsgarrido.sazanami.online.lyricsearch.OnlineLyricsExistingLyrics
import io.github.rsgarrido.sazanami.online.lyricsearch.OnlineLyricsFileWriteConfirmation
import io.github.rsgarrido.sazanami.online.lyricsearch.OnlineLyricsFileWriteProblem
import io.github.rsgarrido.sazanami.online.lyricsearch.OnlineLyricsFileWriteStatus
import io.github.rsgarrido.sazanami.online.lyricsearch.OnlineLyricsFileWriteSupport
import io.github.rsgarrido.sazanami.online.lyricsearch.OnlineLyricsOverrideRemoval
import io.github.rsgarrido.sazanami.online.lyricsearch.OnlineLyricsOverrideRemovalOffer
import io.github.rsgarrido.sazanami.online.lyricsearch.OnlineLyricsQuery
import io.github.rsgarrido.sazanami.online.lyricsearch.OnlineLyricsResult
import io.github.rsgarrido.sazanami.online.lyricsearch.OnlineLyricsSaveConfirmation
import io.github.rsgarrido.sazanami.online.lyricsearch.OnlineLyricsSaveOutcome
import io.github.rsgarrido.sazanami.online.lyricsearch.OnlineLyricsSaveStatus
import io.github.rsgarrido.sazanami.online.lyricsearch.OnlineLyricsSearchStatus
import io.github.rsgarrido.sazanami.online.lyricsearch.OnlineLyricsSelection
import io.github.rsgarrido.sazanami.online.lyricsearch.OnlineLyricsSessionState
import io.github.rsgarrido.sazanami.online.lyricsearch.OnlineLyricsSessionTarget
import java.util.Locale

internal const val OnlineLyricsSearchTag = "online_lyrics_search"
internal const val OnlineLyricsResultsTag = "online_lyrics_results"
internal const val OnlineLyricsPreviewTag = "online_lyrics_preview"
internal const val OnlineLyricsPreviewLinesTag = "online_lyrics_preview_lines"
internal const val OnlineLyricsStatusTag = "online_lyrics_status"
internal const val OnlineLyricsSaveStatusTag = "online_lyrics_save_status"
internal const val OnlineLyricsTitleFieldTag = "online_lyrics_title_field"
internal const val OnlineLyricsArtistFieldTag = "online_lyrics_artist_field"
internal const val OnlineLyricsAlbumFieldTag = "online_lyrics_album_field"
internal const val OnlineLyricsSearchFormTag = "online_lyrics_search_form"
internal const val OnlineLyricsSearchSummaryTag = "online_lyrics_search_summary"
internal const val OnlineLyricsSyntheticNoticeTag = "online_lyrics_synthetic_notice"
internal const val OnlineLyricsWriteToFileTag = "online_lyrics_write_to_file"
internal const val OnlineLyricsFileWriteStatusTag = "online_lyrics_file_write_status"
internal fun onlineLyricsResultTag(recordId: String) = "online_lyrics_result_$recordId"

/** Supplied by the music route; null where online lyrics are not composed. */
internal val LocalOnlineLyricsSearch = staticCompositionLocalOf<OnlineLyricsSearchHost?> { null }

/**
 * The action that opens online lyrics search for [song], or null where it is not offered: the
 * feature is unavailable in this build, or online access or the lyrics category is not
 * authorized. Opening sends nothing; the user searches explicitly.
 */
@Composable
internal fun rememberOnlineLyricsSearchAction(song: Song): (() -> Unit)? {
    val host = LocalOnlineLyricsSearch.current ?: return null
    if (host.source == null) return null
    val available by host.entryAvailable.collectAsStateWithLifecycle()
    val current by rememberUpdatedState(song)
    val action = remember(host) { { host.open(current); Unit } }
    return action.takeIf { available }
}

/**
 * The library song-menu action that opens online lyrics search bound to the chosen song, or null
 * where it is not offered (same conditions as [rememberOnlineLyricsSearchAction]). Opening sends
 * nothing and touches neither playback nor the queue.
 */
@Composable
internal fun rememberLibraryLyricsSearchAction(): ((Song) -> Unit)? {
    val host = LocalOnlineLyricsSearch.current ?: return null
    if (host.source == null) return null
    val available by host.entryAvailable.collectAsStateWithLifecycle()
    val action = remember(host) { { song: Song -> host.openFromLibrary(song); Unit } }
    return action.takeIf { available }
}

/** What the search interface can ask for; every action is checked again by the session. */
internal class OnlineLyricsSearchActions(
    val onClose: () -> Unit,
    val onSearch: (OnlineLyricsQuery) -> Unit,
    val onCancelSearch: () -> Unit,
    val onSelect: (OnlineLyricsCandidateRef, OnlineLyricsFormat) -> Unit,
    val onBackToResults: () -> Unit,
    val onSave: () -> Unit,
    val onConfirmSave: (OnlineLyricsSaveConfirmation) -> Unit,
    val onDismissConfirmation: () -> Unit,
    val onReviewCurrent: () -> Unit,
    /** Null when the lyrics editor is not available. */
    val onOpenInEditor: (() -> Unit)?,
    /** Null when there is no current song to search for, or search is no longer offered. */
    val onSearchCurrentSong: (() -> Unit)?,
    /** Inspects the music file and asks for confirmation; writes nothing by itself. */
    val onWriteToFile: () -> Unit = {},
    /** Confirmed: requests the platform's permission for this confirmation's write only. */
    val onConfirmFileWrite: (OnlineLyricsFileWriteConfirmation) -> Unit = {},
    val onDismissFileWrite: () -> Unit = {},
    /** Separately approved removal of the app-managed override the write made redundant. */
    val onRemoveOverride: (OnlineLyricsOverrideRemovalOffer) -> Unit = {}
)

private const val NO_AUTHORIZATION = -1L

/** Shows the search interface while the host has it open. */
@Composable
internal fun OnlineLyricsSearchDialogHost(currentSong: Song?) {
    val host = LocalOnlineLyricsSearch.current ?: return
    // Before the feature check: a kept copy is offered even where online lyrics are now unavailable.
    host.recovery?.let { OnlineLyricsRecoveryHost(it) }
    val source = host.source ?: return
    val visibility by host.visibility.collectAsStateWithLifecycle()
    val context = LocalContext.current
    // Registered even while hidden, so a result delivered after recreation is still received.
    // Only the authorization it was requested for is ever reported; the controller ignores
    // the result of any request that is no longer the pending one.
    var pendingAuthorization by rememberSaveable { mutableStateOf(NO_AUTHORIZATION) }
    val writeRequestLauncher = rememberLauncherForActivityResult(ActivityResultContracts.StartIntentSenderForResult()) { result ->
        val authorization = pendingAuthorization
        pendingAuthorization = NO_AUTHORIZATION
        if (authorization != NO_AUTHORIZATION) {
            host.onFileWritePermissionResult(authorization, result.resultCode == Activity.RESULT_OK)
        }
    }
    if (visibility == OnlineLyricsSearchVisibility.HIDDEN) return
    val state by host.session.collectAsStateWithLifecycle()
    // A write refused because one is pending is offered for recovery now. A write that ended
    // unresolved is offered by the host itself, even if this dialog was closed meanwhile.
    val fileWrite = state.fileWrite
    val needsRecovery = (fileWrite as? OnlineLyricsFileWriteStatus.NotWritten)?.problem == OnlineLyricsFileWriteProblem.RECOVERY_PENDING
    LaunchedEffect(fileWrite) { if (needsRecovery) host.recovery?.refresh() }
    val entryAvailable by host.entryAvailable.collectAsStateWithLifecycle()
    val editor = LocalLyricsEditor.current
    val actions = OnlineLyricsSearchActions(
        onClose = host::close,
        onSearch = host::search,
        onCancelSearch = host::cancelSearch,
        onSelect = { ref, format -> host.select(ref, format) },
        onBackToResults = host::clearSelection,
        onSave = host::requestSave,
        onConfirmSave = host::confirmSave,
        onDismissConfirmation = host::dismissConfirmation,
        onReviewCurrent = host::refreshExisting,
        onOpenInEditor = editor?.let { lyricsEditor ->
            {
                // Validated and taken from the session only now; the editor owns it from here.
                if (!lyricsEditor.state.value.visible) {
                    host.takeEditorHandoff()?.let { handoff ->
                        lyricsEditor.openWithImport(handoff.song, handoff.current, handoff.bytes)
                    }
                }
            }
        },
        onSearchCurrentSong = currentSong?.takeIf { entryAvailable }?.let { song -> { host.open(song); Unit } },
        onWriteToFile = host::requestFileWrite,
        onConfirmFileWrite = { confirmation ->
            host.confirmFileWrite(confirmation)?.let { authorization ->
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                    try {
                        val request = MediaStore.createWriteRequest(context.contentResolver, listOf(authorization.song.uri))
                        pendingAuthorization = authorization.id
                        writeRequestLauncher.launch(IntentSenderRequest.Builder(request.intentSender).build())
                    } catch (exception: Exception) {
                        Log.w("OnlineLyrics", "Could not request write permission", exception)
                        pendingAuthorization = NO_AUTHORIZATION
                        host.onFileWritePermissionResult(authorization.id, granted = false)
                    }
                } else {
                    // Before Android 11 the app's storage access covers the file, as for tag edits.
                    host.onFileWritePermissionResult(authorization.id, granted = true)
                }
            }
        },
        onDismissFileWrite = host::dismissFileWriteConfirmation,
        onRemoveOverride = host::removeRedundantOverride
    )
    OnlineLyricsSearchDialog(
        state = state,
        visibility = visibility,
        providerName = source.displayName,
        developmentNoticeRes = source.developmentNoticeRes,
        actions = actions
    )
}

@Composable
internal fun OnlineLyricsSearchDialog(
    state: OnlineLyricsSessionState,
    visibility: OnlineLyricsSearchVisibility,
    providerName: String,
    developmentNoticeRes: Int?,
    actions: OnlineLyricsSearchActions
) {
    val configuration = LocalConfiguration.current
    val layout = onlineLyricsSearchLayout(
        configuration.screenWidthDp.toFloat(),
        configuration.screenHeightDp.toFloat(),
        LocalDensity.current.fontScale
    )
    val showsPreviewAlone = layout != OnlineLyricsSearchLayout.EXPANDED && state.selection != null
    Dialog(
        // Back first leaves a preview shown on its own, then closes (ending the session).
        onDismissRequest = { if (showsPreviewAlone) actions.onBackToResults() else actions.onClose() },
        properties = DialogProperties(usePlatformDefaultWidth = false, decorFitsSystemWindows = false)
    ) {
        OnlineLyricsSearchSurface(layout) {
            OnlineLyricsSearchContent(state, visibility, layout, providerName, developmentNoticeRes, actions)
        }
    }
}

@Composable
private fun OnlineLyricsSearchSurface(layout: OnlineLyricsSearchLayout, content: @Composable () -> Unit) {
    val title = stringResource(R.string.online_lyrics_search_title)
    Box(
        Modifier.fillMaxSize().windowInsetsPadding(WindowInsets.safeDrawing),
        contentAlignment = Alignment.Center
    ) {
        val surfaceModifier = when (layout) {
            OnlineLyricsSearchLayout.COMPACT -> Modifier.fillMaxSize()
            OnlineLyricsSearchLayout.MEDIUM -> Modifier.widthIn(max = 640.dp).fillMaxWidth().fillMaxHeight().padding(vertical = 16.dp)
            OnlineLyricsSearchLayout.EXPANDED -> Modifier.widthIn(max = 1080.dp).fillMaxWidth(0.94f).fillMaxHeight(0.92f)
        }
        Surface(
            modifier = surfaceModifier.testTag(OnlineLyricsSearchTag).semantics { paneTitle = title },
            shape = if (layout == OnlineLyricsSearchLayout.COMPACT) RoundedCornerShape(0.dp) else RoundedCornerShape(28.dp),
            color = MaterialTheme.colorScheme.surface,
            tonalElevation = 2.dp
        ) {
            content()
        }
    }
}

/** Stateless: everything shown comes from [state], and every action goes through [actions]. */
@Composable
internal fun OnlineLyricsSearchContent(
    state: OnlineLyricsSessionState,
    visibility: OnlineLyricsSearchVisibility,
    layout: OnlineLyricsSearchLayout,
    providerName: String,
    developmentNoticeRes: Int?,
    actions: OnlineLyricsSearchActions
) {
    Column(Modifier.fillMaxSize()) {
        SearchHeader(onClose = actions.onClose)
        HorizontalDivider()
        val target = state.target
        if (visibility == OnlineLyricsSearchVisibility.SONG_CHANGED || target == null) {
            SongChangedPane(actions)
            return@Column
        }
        val selection = state.selection
        // Held here, not in the results pane: on smaller layouts that pane leaves composition while
        // a preview is shown, and returning must find the query exactly as the user left it.
        val form = rememberSearchFormState(target, state.search)
        when {
            layout == OnlineLyricsSearchLayout.EXPANDED -> Row(Modifier.fillMaxSize()) {
                ResultsPane(state, form, providerName, developmentNoticeRes, actions, Modifier.weight(0.44f).fillMaxHeight())
                VerticalDivider()
                Box(Modifier.weight(0.56f).fillMaxHeight()) {
                    if (selection != null) {
                        PreviewPane(state, selection, providerName, developmentNoticeRes, showBack = false, actions)
                    } else {
                        Text(
                            stringResource(R.string.online_lyrics_select_hint),
                            style = MaterialTheme.typography.bodyLarge,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.align(Alignment.Center).padding(32.dp)
                        )
                    }
                }
            }
            selection != null -> PreviewPane(state, selection, providerName, developmentNoticeRes, showBack = true, actions)
            else -> ResultsPane(state, form, providerName, developmentNoticeRes, actions, Modifier.fillMaxSize())
        }
    }
}

@Composable
private fun SearchHeader(onClose: () -> Unit) {
    Row(
        Modifier.fillMaxWidth().padding(start = 20.dp, end = 8.dp, top = 8.dp, bottom = 8.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text(
            stringResource(R.string.online_lyrics_search_title),
            style = MaterialTheme.typography.titleLarge,
            modifier = Modifier.weight(1f).semantics { heading() }
        )
        IconButton(onClick = onClose) {
            Icon(Icons.Filled.Close, contentDescription = stringResource(R.string.online_lyrics_close))
        }
    }
}

@Composable
private fun SongChangedPane(actions: OnlineLyricsSearchActions) {
    Column(
        Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(24.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp)
    ) {
        Text(
            stringResource(R.string.online_lyrics_song_changed),
            style = MaterialTheme.typography.bodyLarge,
            modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite }
        )
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            actions.onSearchCurrentSong?.let { search ->
                Button(onClick = search) { Text(stringResource(R.string.online_lyrics_search_current_song)) }
            }
            TextButton(onClick = actions.onClose) { Text(stringResource(R.string.common_close)) }
        }
    }
}

@Composable
private fun SyntheticNotice(noticeRes: Int?) {
    if (noticeRes == null) return
    Surface(
        color = MaterialTheme.colorScheme.errorContainer,
        contentColor = MaterialTheme.colorScheme.onErrorContainer,
        shape = RoundedCornerShape(12.dp),
        modifier = Modifier.fillMaxWidth().testTag(OnlineLyricsSyntheticNoticeTag)
    ) {
        Row(Modifier.padding(12.dp), verticalAlignment = Alignment.CenterVertically) {
            Icon(Icons.Filled.Warning, contentDescription = null)
            Spacer(Modifier.width(10.dp))
            Text(stringResource(noticeRes), style = MaterialTheme.typography.bodyMedium)
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun ResultsPane(
    state: OnlineLyricsSessionState,
    form: SearchFormState,
    providerName: String,
    developmentNoticeRes: Int?,
    actions: OnlineLyricsSearchActions,
    modifier: Modifier
) {
    val target = state.target ?: return
    val keyboard = LocalSoftwareKeyboardController.current
    var title by form.title
    var artist by form.artist
    var album by form.album
    var editing by form.editing
    val fields = OnlineLyricsSearchFields(title, artist, album)
    val search = state.search
    val searching = search is OnlineLyricsSearchStatus.Searching
    val submit = {
        if (fields.canSearch && !searching) {
            keyboard?.hide()
            actions.onSearch(fields.query())
        }
    }
    val resultsStatus = search as? OnlineLyricsSearchStatus.Results
    val results = resultsStatus?.results.orEmpty()
    val collapsible = searchFormCollapsible(search)
    val collapsed = collapsible && !editing
    LazyColumn(
        modifier = modifier.testTag(OnlineLyricsResultsTag),
        contentPadding = PaddingValues(start = 20.dp, end = 20.dp, top = 12.dp, bottom = 24.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        if (developmentNoticeRes != null) item(key = "notice") { SyntheticNotice(developmentNoticeRes) }
        item(key = "target") {
            Column {
                Text(stringResource(R.string.online_lyrics_for_song), style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant)
                Text(target.song.title.ifBlank { target.song.displayName }, style = MaterialTheme.typography.titleMedium,
                    maxLines = 2, overflow = TextOverflow.Ellipsis)
                if (target.song.artist.isNotBlank()) {
                    Text(target.song.artist, style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 2, overflow = TextOverflow.Ellipsis)
                }
            }
        }
        if (collapsed && resultsStatus != null) item(key = "summary") {
            SearchSummary(querySummary(resultsStatus.request.query)) { editing = true }
        } else item(key = "fields") {
            Column(
                verticalArrangement = Arrangement.spacedBy(8.dp),
                modifier = Modifier.testTag(OnlineLyricsSearchFormTag)
            ) {
                SearchField(title, { title = it }, R.string.online_lyrics_field_title, OnlineLyricsTitleFieldTag, !searching,
                    ImeAction.Next, submit)
                SearchField(artist, { artist = it }, R.string.online_lyrics_field_artist, OnlineLyricsArtistFieldTag, !searching,
                    ImeAction.Next, submit)
                SearchField(album, { album = it }, R.string.online_lyrics_field_album, OnlineLyricsAlbumFieldTag, !searching,
                    ImeAction.Search, submit)
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    if (searching) {
                        OutlinedButton(onClick = actions.onCancelSearch) { Text(stringResource(R.string.online_lyrics_cancel_search)) }
                    } else {
                        Button(onClick = submit, enabled = fields.canSearch) {
                            Icon(Icons.Filled.Search, contentDescription = null)
                            Spacer(Modifier.width(6.dp))
                            Text(stringResource(R.string.online_lyrics_search_action))
                        }
                        if (offersBroaderSearch(search) && fields.canSearch) {
                            TextButton(onClick = { keyboard?.hide(); actions.onSearch(fields.broaderQuery()) }) {
                                Text(stringResource(R.string.online_lyrics_broader_search))
                            }
                        }
                        if (collapsible) {
                            val shown = stringResource(R.string.online_lyrics_search_details_shown)
                            TextButton(
                                onClick = { editing = false },
                                modifier = Modifier.semantics {
                                    stateDescription = shown
                                    collapse { editing = false; true }
                                }
                            ) {
                                Icon(Icons.Filled.ExpandLess, contentDescription = null)
                                Spacer(Modifier.width(6.dp))
                                Text(stringResource(R.string.online_lyrics_hide_search))
                            }
                        }
                    }
                }
            }
        }
        item(key = "status") { SearchStatus(search, providerName) }
        items(results, key = { it.ref.recordId }) { result ->
            ResultRow(result, selected = state.selection?.ref == result.ref) {
                actions.onSelect(result.ref, suggestedFormat(result.assessment))
            }
        }
        item(key = "attribution") {
            Text(
                stringResource(R.string.online_lyrics_attribution, providerName),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
    }
}

/** The editable query of one session, and whether its form is reopened over a set of results. */
private class SearchFormState(
    val title: MutableState<String>,
    val artist: MutableState<String>,
    val album: MutableState<String>,
    val editing: MutableState<Boolean>
)

@Composable
private fun rememberSearchFormState(target: OnlineLyricsSessionTarget, search: OnlineLyricsSearchStatus): SearchFormState {
    // Per session: a new session starts again from the song's own tags.
    val title = rememberSaveable(target.sessionId) { mutableStateOf(target.suggestedParameters.title.orEmpty()) }
    val artist = rememberSaveable(target.sessionId) { mutableStateOf(target.suggestedParameters.artist.orEmpty()) }
    val album = rememberSaveable(target.sessionId) { mutableStateOf(target.suggestedParameters.album.orEmpty()) }
    // Each new set of results starts with the form collapsed to a summary; reopening it to edit
    // keeps the typed values and sends nothing until Search is pressed again.
    val resultsId = (search as? OnlineLyricsSearchStatus.Results)?.request?.id
    val editing = rememberSaveable(target.sessionId, resultsId) { mutableStateOf(false) }
    return SearchFormState(title, artist, album, editing)
}

/** The submitted query in one line, standing in for the form once results are shown. */
@Composable
private fun SearchSummary(values: List<String>, onEdit: () -> Unit) {
    val hidden = stringResource(R.string.online_lyrics_search_details_hidden)
    Surface(
        shape = RoundedCornerShape(16.dp),
        color = MaterialTheme.colorScheme.surfaceContainerHigh,
        modifier = Modifier.fillMaxWidth().testTag(OnlineLyricsSearchSummaryTag)
    ) {
        Row(Modifier.padding(start = 16.dp, end = 4.dp, top = 8.dp, bottom = 8.dp), verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text(stringResource(R.string.online_lyrics_searched_for), style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant)
                Text(values.joinToString(" \u00b7 "), style = MaterialTheme.typography.bodyLarge,
                    maxLines = 2, overflow = TextOverflow.Ellipsis)
            }
            TextButton(
                onClick = onEdit,
                modifier = Modifier.semantics {
                    stateDescription = hidden
                    expand { onEdit(); true }
                }
            ) {
                Icon(Icons.Filled.Edit, contentDescription = null)
                Spacer(Modifier.width(6.dp))
                Text(stringResource(R.string.online_lyrics_edit_search))
            }
        }
    }
}

@Composable
private fun SearchField(
    value: String,
    onValueChange: (String) -> Unit,
    labelRes: Int,
    tag: String,
    enabled: Boolean,
    imeAction: ImeAction,
    onSearch: () -> Unit
) {
    OutlinedTextField(
        value = value,
        onValueChange = onValueChange,
        label = { Text(stringResource(labelRes)) },
        singleLine = true,
        enabled = enabled,
        keyboardOptions = KeyboardOptions(imeAction = imeAction),
        keyboardActions = KeyboardActions(onSearch = { onSearch() }),
        modifier = Modifier.fillMaxWidth().testTag(tag)
    )
}

@Composable
private fun SearchStatus(search: OnlineLyricsSearchStatus, providerName: String) {
    val message = searchStatusMessage(search, providerName) ?: return
    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            if (search is OnlineLyricsSearchStatus.Searching) {
                CircularProgressIndicator(Modifier.size(20.dp), strokeWidth = 2.dp)
                Spacer(Modifier.width(10.dp))
            }
            Text(
                text = message.text(),
                style = MaterialTheme.typography.bodyMedium,
                color = if (message.error) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.testTag(OnlineLyricsStatusTag).semantics { liveRegion = LiveRegionMode.Polite }
            )
        }
        resultsCaveat(search)?.let { caveat ->
            Text(stringResource(caveat), style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}

@Composable
private fun OnlineLyricsMessage.text(): String =
    if (plural != 0) pluralStringResource(plural, quantity, *args.toTypedArray())
    else stringResource(res, *args.toTypedArray())

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun ResultRow(result: OnlineLyricsResult, selected: Boolean, onSelect: () -> Unit) {
    val assessment = result.assessment
    val candidate = assessment.candidate
    val locale = currentLocale()
    Surface(
        shape = RoundedCornerShape(16.dp),
        color = if (selected) MaterialTheme.colorScheme.secondaryContainer else MaterialTheme.colorScheme.surfaceContainerLow,
        modifier = Modifier
            .fillMaxWidth()
            .testTag(onlineLyricsResultTag(candidate.recordId))
            .selectable(selected = selected, role = Role.Button, onClick = onSelect)
    ) {
        Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Text(candidate.trackName, style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold,
                maxLines = 2, overflow = TextOverflow.Ellipsis)
            Text(
                listOfNotNull(candidate.artistName, candidate.albumName?.takeIf(String::isNotBlank)).joinToString(" \u00b7 "),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis
            )
            FlowRow(horizontalArrangement = Arrangement.spacedBy(12.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                MatchLabel(assessment.level)
                Text(availabilityLabels(assessment).map { stringResource(it) }.joinToString(" \u00b7 "),
                    style = MaterialTheme.typography.labelLarge)
                DurationText(assessment, locale)
            }
            // Discrepancies only where the match is in doubt: a likely match needs no caveats.
            if (assessment.level != OnlineLyricsMatchLevel.LIKELY) {
                discrepancyNotes(assessment, limit = 2).forEach { NoteText(it) }
            }
        }
    }
}

@Composable
private fun MatchLabel(level: OnlineLyricsMatchLevel) {
    // Icon and words, never color alone.
    val (icon, color) = when (level) {
        OnlineLyricsMatchLevel.LIKELY -> Icons.Filled.CheckCircle to MaterialTheme.colorScheme.primary
        OnlineLyricsMatchLevel.POSSIBLE -> Icons.AutoMirrored.Outlined.HelpOutline to MaterialTheme.colorScheme.tertiary
        OnlineLyricsMatchLevel.INSUFFICIENT_INFORMATION -> Icons.Outlined.Info to MaterialTheme.colorScheme.onSurfaceVariant
        OnlineLyricsMatchLevel.UNLIKELY -> Icons.Filled.Warning to MaterialTheme.colorScheme.error
    }
    LabelWithIcon(icon, stringResource(matchLevelLabel(level)), color)
}

@Composable
private fun LabelWithIcon(icon: ImageVector, text: String, color: Color) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        Icon(icon, contentDescription = null, tint = color, modifier = Modifier.size(16.dp))
        Spacer(Modifier.width(4.dp))
        Text(text, style = MaterialTheme.typography.labelLarge, color = color)
    }
}

@Composable
private fun DurationText(assessment: OnlineLyricsAssessment, locale: Locale) {
    val millis = assessment.candidate.durationMillis?.takeIf { it > 0L } ?: return
    val duration = formatLyricsDuration(millis, locale)
    val difference = durationDifference(assessment)
    if (difference == null) {
        Text(duration, style = MaterialTheme.typography.labelLarge)
    } else {
        Text(
            stringResource(R.string.online_lyrics_duration_with_difference, duration,
                pluralStringResource(difference.first, difference.second, difference.second)),
            style = MaterialTheme.typography.labelLarge,
            color = MaterialTheme.colorScheme.error
        )
    }
}

@Composable
private fun NoteText(note: OnlineLyricsNoteText) {
    val text = if (note.versions.isEmpty()) {
        stringResource(note.res)
    } else {
        stringResource(R.string.online_lyrics_note_version_named, stringResource(note.res),
            note.versions.map { stringResource(it) }.joinToString(", "))
    }
    Text(text, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
}

@Composable
private fun currentLocale(): Locale = LocalConfiguration.current.locales[0] ?: Locale.getDefault()

private enum class PreviewSide { ONLINE, CURRENT }

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun PreviewPane(
    state: OnlineLyricsSessionState,
    selection: OnlineLyricsSelection,
    providerName: String,
    developmentNoticeRes: Int?,
    showBack: Boolean,
    actions: OnlineLyricsSearchActions
) {
    val assessment = selection.assessment
    val candidate = assessment.candidate
    val existing = state.existing
    var chosenSide by rememberSaveable(selection.id) { mutableStateOf(PreviewSide.ONLINE) }
    val current = existing as? OnlineLyricsExistingLyrics.Present
    // Nothing to compare with: always the online preview.
    val side = if (current == null) PreviewSide.ONLINE else chosenSide
    val save = state.save
    val fileWrite = state.fileWrite
    val writing = fileWriteBusy(fileWrite)
    val busy = save is OnlineLyricsSaveStatus.Checking || save == OnlineLyricsSaveStatus.Saving || writing
    val saved = save is OnlineLyricsSaveOutcome.Saved
    (save as? OnlineLyricsSaveOutcome.ConfirmationRequired)?.let { required ->
        ReplaceConfirmation(required.confirmation, actions)
    }
    (fileWrite as? OnlineLyricsFileWriteStatus.ConfirmationRequired)?.let { required ->
        FileWriteConfirmation(required.confirmation, actions)
    }
    Column(Modifier.fillMaxSize().testTag(OnlineLyricsPreviewTag)) {
        Column(
            Modifier.fillMaxWidth().heightIn(max = 320.dp).verticalScroll(rememberScrollState())
                .padding(start = if (showBack) 4.dp else 20.dp, end = 20.dp, top = 8.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                if (showBack) {
                    IconButton(onClick = actions.onBackToResults) {
                        Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = stringResource(R.string.online_lyrics_back_to_results))
                    }
                }
                Column(Modifier.weight(1f)) {
                    Text(candidate.trackName, style = MaterialTheme.typography.titleMedium,
                        modifier = Modifier.semantics { heading() })
                    Text(listOfNotNull(candidate.artistName, candidate.albumName?.takeIf(String::isNotBlank)).joinToString(" \u00b7 "),
                        style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
            Column(Modifier.padding(start = if (showBack) 16.dp else 0.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                FlowRow(horizontalArrangement = Arrangement.spacedBy(12.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    MatchLabel(assessment.level)
                    DurationText(assessment, currentLocale())
                }
                discrepancyNotes(assessment).forEach { NoteText(it) }
                SyntheticNotice(developmentNoticeRes)
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    // Only the formats this record offers; choosing one never applies or saves it.
                    OnlineLyricsFormat.entries.filter { it in assessment.offeredFormats }.forEach { format ->
                        FilterChip(
                            selected = selection.format == format && side == PreviewSide.ONLINE,
                            onClick = {
                                chosenSide = PreviewSide.ONLINE
                                if (selection.format != format) actions.onSelect(selection.ref, format)
                            },
                            enabled = !busy,
                            label = { Text(stringResource(formatLabel(format))) }
                        )
                    }
                    if (current != null) {
                        FilterChip(
                            selected = side == PreviewSide.CURRENT,
                            onClick = { chosenSide = PreviewSide.CURRENT },
                            label = { Text(stringResource(R.string.online_lyrics_compare_current)) }
                        )
                    }
                }
            }
        }
        HorizontalDivider(Modifier.padding(top = 8.dp))
        Box(Modifier.weight(1f).fillMaxWidth()) {
            if (side == PreviewSide.CURRENT && current != null) {
                Column(Modifier.fillMaxSize()) {
                    Text(currentSourceLabel(current).text(), style = MaterialTheme.typography.labelLarge,
                        color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(horizontal = 20.dp, vertical = 8.dp))
                    LyricsLines(current.lyrics.document, Modifier.weight(1f))
                }
            } else {
                when (val preparation = selection.preparation) {
                    null -> Row(Modifier.align(Alignment.Center), verticalAlignment = Alignment.CenterVertically) {
                        CircularProgressIndicator(Modifier.size(20.dp), strokeWidth = 2.dp)
                        Spacer(Modifier.width(10.dp))
                        Text(stringResource(R.string.online_lyrics_preparing))
                    }
                    is OnlineLyricsPreparation.Rejected -> Text(
                        stringResource(preparationProblemMessage(preparation.problem)),
                        style = MaterialTheme.typography.bodyLarge,
                        modifier = Modifier.align(Alignment.Center).padding(24.dp)
                            .semantics { liveRegion = LiveRegionMode.Polite }
                    )
                    is OnlineLyricsPreparation.Ready -> LyricsLines(preparation.lyrics.document, Modifier.fillMaxSize())
                }
            }
        }
        HorizontalDivider()
        // Bounded, so with large text the actions scroll instead of hiding the preview.
        BoxWithConstraints(Modifier.fillMaxWidth()) {
            Column(
                Modifier.fillMaxWidth().heightIn(max = maxOf(maxHeight * 0.5f, 160.dp)).verticalScroll(rememberScrollState())
                    .padding(horizontal = 20.dp, vertical = 10.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                ExistingNote(existing)
                SaveStatus(save, save is OnlineLyricsSaveStatus.Checking || save == OnlineLyricsSaveStatus.Saving, actions) {
                    chosenSide = PreviewSide.CURRENT
                }
                FileWriteStatus(fileWrite, actions)
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    actions.onOpenInEditor?.let { open ->
                        OutlinedButton(onClick = open, enabled = selection.isSaveable && !busy) {
                            Text(stringResource(R.string.online_lyrics_open_in_editor))
                        }
                    }
                    Button(onClick = actions.onSave, enabled = selection.isSaveable && !busy && !saved) {
                        Text(stringResource(if (saved) R.string.online_lyrics_saved_short else R.string.online_lyrics_save_offline))
                    }
                }
                WriteToFileAction(state.fileWriteSupport, selection, busy, actions)
                Text(stringResource(R.string.online_lyrics_attribution, providerName), style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
    }
}

/**
 * The secondary "Write to music file" action. Omitted when file writing is unavailable or the
 * selection can never be written (instrumental, unavailable or invalid); shown disabled, with
 * the reason, for a file type that can't receive lyrics or a file playback is using.
 */
@Composable
private fun WriteToFileAction(
    support: OnlineLyricsFileWriteSupport,
    selection: OnlineLyricsSelection,
    busy: Boolean,
    actions: OnlineLyricsSearchActions
) {
    if (support == OnlineLyricsFileWriteSupport.UNAVAILABLE || selection.preparation is OnlineLyricsPreparation.Rejected) return
    val supported = support == OnlineLyricsFileWriteSupport.SUPPORTED
    Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
        TextButton(
            onClick = actions.onWriteToFile,
            enabled = supported && selection.isSaveable && !busy,
            modifier = Modifier.heightIn(min = 48.dp).testTag(OnlineLyricsWriteToFileTag)
        ) {
            Icon(Icons.Outlined.SaveAs, contentDescription = null, modifier = Modifier.size(18.dp))
            Spacer(Modifier.width(8.dp))
            Text(stringResource(R.string.online_lyrics_write_to_file))
        }
        if (!supported) {
            val reason = if (support == OnlineLyricsFileWriteSupport.IN_USE) R.string.online_lyrics_write_in_use
            else R.string.online_lyrics_write_unsupported_format
            Text(stringResource(reason), style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(horizontal = 12.dp))
        }
    }
}

@Composable
private fun FileWriteStatus(status: OnlineLyricsFileWriteStatus, actions: OnlineLyricsSearchActions) {
    val modifier = Modifier.testTag(OnlineLyricsFileWriteStatusTag).semantics { liveRegion = LiveRegionMode.Polite }
    fileWriteProgressMessage(status)?.let { progress ->
        Row(verticalAlignment = Alignment.CenterVertically) {
            CircularProgressIndicator(Modifier.size(18.dp), strokeWidth = 2.dp)
            Spacer(Modifier.width(10.dp))
            Text(stringResource(progress), style = MaterialTheme.typography.bodyMedium, modifier = modifier)
        }
        return
    }
    val messages = fileWriteOutcomeMessages(status)
    if (messages.isEmpty()) return
    // One announcement: the outcome and which lyrics are shown are read together.
    Column(
        Modifier.testTag(OnlineLyricsFileWriteStatusTag).semantics(mergeDescendants = true) { liveRegion = LiveRegionMode.Polite },
        verticalArrangement = Arrangement.spacedBy(4.dp)
    ) {
        messages.forEach { message ->
            Text(
                message.text(),
                style = MaterialTheme.typography.bodyMedium,
                color = if (message.error) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.primary
            )
        }
    }
    val offered = ((status as? OnlineLyricsFileWriteStatus.Written)?.written?.removal as? OnlineLyricsOverrideRemoval.Offered)?.offer
    if (offered != null) {
        var confirming by rememberSaveable(offered.toString()) { mutableStateOf(false) }
        OutlinedButton(onClick = { confirming = true }) {
            Text(stringResource(R.string.online_lyrics_remove_override))
        }
        if (confirming) {
            AlertDialog(
                onDismissRequest = { confirming = false },
                title = { Text(stringResource(R.string.online_lyrics_remove_override_title)) },
                text = { Text(stringResource(R.string.online_lyrics_remove_override_detail)) },
                confirmButton = {
                    TextButton(onClick = { confirming = false; actions.onRemoveOverride(offered) }) {
                        Text(stringResource(R.string.online_lyrics_remove))
                    }
                },
                dismissButton = {
                    TextButton(onClick = { confirming = false }) { Text(stringResource(R.string.online_lyrics_cancel)) }
                }
            )
        }
    }
}

@Composable
private fun FileWriteConfirmation(confirmation: OnlineLyricsFileWriteConfirmation, actions: OnlineLyricsSearchActions) {
    val song = confirmation.song
    val fileName = song.displayName.ifBlank { song.filePath.substringAfterLast('/') }
    AlertDialog(
        onDismissRequest = actions.onDismissFileWrite,
        title = { Text(stringResource(R.string.online_lyrics_write_confirm_title)) },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(stringResource(R.string.online_lyrics_write_confirm_detail, song.title, fileName))
                Text(stringResource(
                    if (confirmation.replacesEmbedded) R.string.online_lyrics_write_confirm_replace else R.string.online_lyrics_write_confirm_add
                ))
                if (confirmation.appManagedShown) Text(stringResource(R.string.online_lyrics_write_confirm_app_managed))
                if (confirmation.synthetic) {
                    Text(stringResource(R.string.online_lyrics_write_confirm_synthetic), color = MaterialTheme.colorScheme.error)
                }
            }
        },
        confirmButton = {
            // Bound to this confirmation only: its file revision, selection, document and session.
            TextButton(onClick = { actions.onConfirmFileWrite(confirmation) }) {
                Text(stringResource(R.string.online_lyrics_write_confirm))
            }
        },
        dismissButton = {
            TextButton(onClick = actions.onDismissFileWrite) { Text(stringResource(R.string.online_lyrics_cancel)) }
        }
    )
}

@Composable
private fun ExistingNote(existing: OnlineLyricsExistingLyrics) {
    val note = when (existing) {
        is OnlineLyricsExistingLyrics.Absent -> R.string.online_lyrics_existing_none
        is OnlineLyricsExistingLyrics.Indeterminate, OnlineLyricsExistingLyrics.Unreadable -> R.string.online_lyrics_existing_unknown
        else -> return
    }
    Text(stringResource(note), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
}

@Composable
private fun SaveStatus(save: OnlineLyricsSaveStatus, busy: Boolean, actions: OnlineLyricsSearchActions, onShowCurrent: () -> Unit) {
    val modifier = Modifier.testTag(OnlineLyricsSaveStatusTag).semantics { liveRegion = LiveRegionMode.Polite }
    if (busy) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            CircularProgressIndicator(Modifier.size(18.dp), strokeWidth = 2.dp)
            Spacer(Modifier.width(10.dp))
            Text(stringResource(R.string.online_lyrics_saving), style = MaterialTheme.typography.bodyMedium, modifier = modifier)
        }
        return
    }
    val outcome = save as? OnlineLyricsSaveOutcome ?: return
    val message = saveOutcomeMessage(outcome) ?: return
    Text(
        message.text(),
        style = MaterialTheme.typography.bodyMedium,
        color = if (message.error) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.primary,
        modifier = modifier
    )
    if (saveNeedsReview(outcome)) {
        TextButton(onClick = { actions.onReviewCurrent(); onShowCurrent() }) {
            Text(stringResource(R.string.online_lyrics_review_current))
        }
    }
}

@Composable
private fun ReplaceConfirmation(confirmation: OnlineLyricsSaveConfirmation, actions: OnlineLyricsSearchActions) {
    val replacing = confirmation.existing is OnlineLyricsExistingLyrics.Present
    AlertDialog(
        onDismissRequest = actions.onDismissConfirmation,
        title = {
            Text(stringResource(if (replacing) R.string.online_lyrics_replace_title else R.string.online_lyrics_unconfirmed_title))
        },
        text = {
            Text(stringResource(if (replacing) R.string.online_lyrics_replace_detail else R.string.online_lyrics_unconfirmed_detail))
        },
        confirmButton = {
            // Bound to this confirmation only: its selection, document, session and local lyrics.
            TextButton(onClick = { actions.onConfirmSave(confirmation) }) {
                Text(stringResource(if (replacing) R.string.online_lyrics_replace else R.string.online_lyrics_save_offline))
            }
        },
        dismissButton = {
            TextButton(onClick = actions.onDismissConfirmation) { Text(stringResource(R.string.online_lyrics_cancel)) }
        }
    )
}

private data class PreviewLine(val time: String?, val text: String)

/** A lazily measured list, so long documents never lay out every line at once. */
@Composable
private fun LyricsLines(document: LyricsDocument, modifier: Modifier) {
    val locale = currentLocale()
    val lines = remember(document, locale) {
        when (document) {
            is LyricsDocument.Synced -> document.cues.map { cue ->
                PreviewLine(formatCueTime(cue.timestampMs, locale), (cue.content as? LyricCueContent.Text)?.text ?: "\u266a")
            }
            is LyricsDocument.Unsynced -> document.lines.map { PreviewLine(null, it.text) }
        }
    }
    LazyColumn(
        modifier = modifier.testTag(OnlineLyricsPreviewLinesTag),
        contentPadding = PaddingValues(horizontal = 20.dp, vertical = 12.dp),
        verticalArrangement = Arrangement.spacedBy(6.dp)
    ) {
        items(lines.size) { index ->
            val line = lines[index]
            Row {
                line.time?.let { time ->
                    Text(time, style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.width(56.dp).padding(top = 2.dp).clearAndSetSemantics {})
                }
                Text(line.text, style = MaterialTheme.typography.bodyLarge)
            }
        }
    }
}

private fun formatCueTime(millis: Long, locale: Locale): String {
    val total = millis / 1000L
    return String.format(locale, "%d:%02d", total / 60L, total % 60L)
}
