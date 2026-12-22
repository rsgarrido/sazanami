package io.github.rsgarrido.sazanami.ui.library

import android.app.Activity
import android.os.Build
import android.provider.MediaStore
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.IntentSenderRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.annotation.StringRes
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.aspectRatio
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
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CircularProgressIndicator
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
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.paneTitle
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import io.github.rsgarrido.sazanami.R
import io.github.rsgarrido.sazanami.data.AlbumArtworkIdentity
import io.github.rsgarrido.sazanami.data.AlbumArtworkOccupant
import io.github.rsgarrido.sazanami.data.AlbumArtworkSide
import io.github.rsgarrido.sazanami.online.OnlineAlbumArtworkSearchHost
import io.github.rsgarrido.sazanami.online.albumartwork.OnlineAlbumArtworkCandidate
import io.github.rsgarrido.sazanami.online.albumartworkassignment.OnlineAlbumArtworkAcknowledgement
import io.github.rsgarrido.sazanami.online.albumartworkassignment.OnlineAlbumArtworkReview
import io.github.rsgarrido.sazanami.online.albumartworkassignment.isReportedAs
import io.github.rsgarrido.sazanami.online.albumartworkembedding.OnlineAlbumArtworkEmbeddingAcknowledgement
import io.github.rsgarrido.sazanami.online.albumartworkembedding.OnlineAlbumArtworkEmbeddingOutcome
import io.github.rsgarrido.sazanami.online.albumartworkembedding.OnlineAlbumArtworkEmbeddingReview
import io.github.rsgarrido.sazanami.online.albumartworkembedding.OnlineAlbumArtworkEmbeddingTrack
import io.github.rsgarrido.sazanami.online.albumartworkembedding.OnlineAlbumArtworkTrackObstacle
import io.github.rsgarrido.sazanami.online.albumartworksearch.OnlineAlbumArtworkPreviewStatus
import io.github.rsgarrido.sazanami.online.albumartworksearch.OnlineAlbumArtworkSelection
import io.github.rsgarrido.sazanami.online.albumartworksearch.OnlineReleaseArtworkStatus
import io.github.rsgarrido.sazanami.online.albumartworksearch.OnlineReleaseSearchStatus
import io.github.rsgarrido.sazanami.online.albumartworkworkflow.OnlineAlbumArtworkClosedEmbedding
import io.github.rsgarrido.sazanami.online.albumartworkworkflow.OnlineAlbumArtworkEmbedStatus
import io.github.rsgarrido.sazanami.online.albumartworkworkflow.OnlineAlbumArtworkFileAccess
import io.github.rsgarrido.sazanami.online.albumartworkworkflow.OnlineAlbumArtworkImageStatus
import io.github.rsgarrido.sazanami.online.albumartworkworkflow.OnlineAlbumArtworkSaveStatus
import io.github.rsgarrido.sazanami.online.albumartworkworkflow.OnlineAlbumArtworkWorkflowState
import io.github.rsgarrido.sazanami.online.catalog.MusicBrainzId
import io.github.rsgarrido.sazanami.online.coverart.CoverArtImageId
import io.github.rsgarrido.sazanami.online.musicbrainz.MusicBrainzRelease
import io.github.rsgarrido.sazanami.ui.lyrics.OnlineLyricsSearchLayout
import io.github.rsgarrido.sazanami.ui.lyrics.onlineLyricsSearchLayout
import io.github.rsgarrido.sazanami.ui.player.findActivity

internal const val OnlineAlbumArtworkSearchTag = "online_album_artwork_search"
internal const val OnlineAlbumArtworkTitleFieldTag = "online_album_artwork_title_field"
internal const val OnlineAlbumArtworkArtistFieldTag = "online_album_artwork_artist_field"
internal const val OnlineAlbumArtworkSearchButtonTag = "online_album_artwork_search_button"
internal const val OnlineAlbumArtworkReleasesTag = "online_album_artwork_releases"
internal const val OnlineAlbumArtworkArtworkTag = "online_album_artwork_artwork"
internal const val OnlineAlbumArtworkPreviewPaneTag = "online_album_artwork_preview_pane"
internal const val OnlineAlbumArtworkPreviewImageTag = "online_album_artwork_preview_image"
internal const val OnlineAlbumArtworkStatusTag = "online_album_artwork_status"
internal const val OnlineAlbumArtworkSaveStatusTag = "online_album_artwork_save_status"
internal const val OnlineAlbumArtworkSaveTag = "online_album_artwork_save"
internal const val OnlineAlbumArtworkDownloadAgainTag = "online_album_artwork_download_again"
internal const val OnlineAlbumArtworkSyntheticNoticeTag = "online_album_artwork_synthetic_notice"
internal const val OnlineAlbumArtworkReviewTag = "online_album_artwork_review"
internal const val OnlineAlbumArtworkConfirmTag = "online_album_artwork_confirm"
internal const val OnlineAlbumArtworkEmbedTag = "online_album_artwork_embed"
internal const val OnlineAlbumArtworkEmbedStatusTag = "online_album_artwork_embed_status"
internal const val OnlineAlbumArtworkEmbedStopTag = "online_album_artwork_embed_stop"
internal const val OnlineAlbumArtworkEmbedReviewTag = "online_album_artwork_embed_review"
internal const val OnlineAlbumArtworkEmbedListTag = "online_album_artwork_embed_list"
internal const val OnlineAlbumArtworkEmbedAllTag = "online_album_artwork_embed_all"
internal const val OnlineAlbumArtworkEmbedConfirmTag = "online_album_artwork_embed_confirm"
internal const val ClosedAlbumArtworkEmbeddingTag = "closed_album_artwork_embedding"
internal const val ClosedAlbumArtworkEmbeddingDoneTag = "closed_album_artwork_embedding_done"
internal fun onlineAlbumArtworkEmbedTrackTag(index: Int) = "online_album_artwork_embed_track_$index"
internal fun onlineAlbumArtworkEmbedAcceptTag(acknowledgement: OnlineAlbumArtworkEmbeddingAcknowledgement) =
    "online_album_artwork_embed_accept_${acknowledgement.name.lowercase()}"
internal fun onlineAlbumArtworkReleaseTag(index: Int) = "online_album_artwork_release_$index"
internal fun onlineAlbumArtworkCandidateTag(index: Int) = "online_album_artwork_candidate_$index"
internal fun onlineAlbumArtworkAcceptTag(acknowledgement: OnlineAlbumArtworkAcknowledgement) =
    "online_album_artwork_accept_${acknowledgement.name.lowercase()}"

/** Supplied by the music route; null where online album artwork is not composed. */
internal val LocalOnlineAlbumArtworkSearch = staticCompositionLocalOf<OnlineAlbumArtworkSearchHost?> { null }

/**
 * The action that opens online artwork search for one side of an album, or null where it is not
 * offered: the feature does not exist in this build, or online access or the album artwork
 * category is not authorized. Opening sends nothing.
 */
@Composable
internal fun rememberOnlineAlbumArtworkSearchAction(): ((AlbumArtworkIdentity, AlbumArtworkSide) -> Unit)? {
    val host = LocalOnlineAlbumArtworkSearch.current ?: return null
    if (host.source == null) return null
    val available by host.entryAvailable.collectAsStateWithLifecycle()
    val action = remember(host) { { album: AlbumArtworkIdentity, side: AlbumArtworkSide -> host.open(album, side); Unit } }
    return action.takeIf { available }
}

/** What the interface can ask for; every action is checked again by the session, the assigner and the embedder. */
internal class OnlineAlbumArtworkSearchActions(
    val onClose: () -> Unit,
    val onSearch: (title: String, artist: String?) -> Unit,
    val onCancelSearch: () -> Unit,
    val onSelectRelease: (MusicBrainzId) -> Unit,
    val onBackToReleases: () -> Unit,
    val onSelectArtwork: (CoverArtImageId) -> Unit,
    val onBackToArtwork: () -> Unit,
    val onReview: () -> Unit,
    val onAcknowledge: (OnlineAlbumArtworkReview, OnlineAlbumArtworkAcknowledgement, Boolean) -> Unit,
    val onConfirm: (OnlineAlbumArtworkReview) -> Unit,
    val onDismissReview: (OnlineAlbumArtworkReview) -> Unit,
    val onReviewEmbedding: () -> Unit = {},
    val onChooseTracks: (OnlineAlbumArtworkEmbeddingReview, Set<String>) -> Unit = { _, _ -> },
    val onAcknowledgeEmbedding: (OnlineAlbumArtworkEmbeddingReview, OnlineAlbumArtworkEmbeddingAcknowledgement, Boolean) -> Unit =
        { _, _, _ -> },
    val onConfirmEmbedding: (OnlineAlbumArtworkEmbeddingReview) -> Unit = {},
    val onCancelEmbedding: () -> Unit = {},
    val onDismissEmbedding: (OnlineAlbumArtworkEmbeddingReview) -> Unit = {}
)

private const val NO_FILE_ACCESS_REQUEST = -1L

/**
 * Makes sure the app may write the files a confirmed embedding needs, and reports the answer to
 * [host]. Android asks the user for all of them at once, naming the files; before Android 11 the
 * app's storage access covers them, as for tag edits. Registered while the search is hidden too,
 * so that an answer delivered after recreation is still received; the host ignores any answer
 * that is no longer awaited.
 */
@Composable
private fun rememberMusicFileAccessRequest(host: OnlineAlbumArtworkSearchHost): (OnlineAlbumArtworkFileAccess) -> Unit {
    val context = LocalContext.current
    var requested by rememberSaveable { mutableLongStateOf(NO_FILE_ACCESS_REQUEST) }
    val launcher = rememberLauncherForActivityResult(ActivityResultContracts.StartIntentSenderForResult()) { result ->
        val id = requested
        requested = NO_FILE_ACCESS_REQUEST
        if (id != NO_FILE_ACCESS_REQUEST) host.onFileAccess(id, result.resultCode == Activity.RESULT_OK)
    }
    return { access ->
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            try {
                val request = MediaStore.createWriteRequest(context.contentResolver, access.songs.map { it.uri }.distinct())
                requested = access.id
                launcher.launch(IntentSenderRequest.Builder(request.intentSender).build())
            } catch (_: Exception) {
                requested = NO_FILE_ACCESS_REQUEST
                host.onFileAccess(access.id, granted = false)
            }
        } else {
            host.onFileAccess(access.id, granted = true)
        }
    }
}

/**
 * Shows the search while the host has it open for the album with [ownerKey]. Composed by artwork
 * management after its own dialog, so that it is above it, also when both are recreated.
 *
 * Leaving artwork management ends the search with its downloads and its preview; a configuration
 * change does not.
 */
@Composable
internal fun OnlineAlbumArtworkSearchDialogHost(ownerKey: String?, albumTitle: String, albumArtist: String) {
    val host = LocalOnlineAlbumArtworkSearch.current ?: return
    val source = host.source ?: return
    val context = LocalContext.current
    DisposableEffect(host, context) {
        onDispose { if (context.findActivity()?.isChangingConfigurations != true) host.close() }
    }
    val requestFileAccess = rememberMusicFileAccessRequest(host)
    val currentRequestFileAccess by rememberUpdatedState(requestFileAccess)
    val open by host.state.collectAsStateWithLifecycle()
    val state = open?.takeIf { it.target.album.ownerKey == ownerKey } ?: return
    val actions = remember(host) {
        OnlineAlbumArtworkSearchActions(
            onClose = host::close,
            onSearch = host::search,
            onCancelSearch = host::cancelSearch,
            onSelectRelease = host::selectRelease,
            onBackToReleases = host::clearRelease,
            onSelectArtwork = host::selectArtwork,
            onBackToArtwork = host::clearArtwork,
            onReview = host::review,
            onAcknowledge = host::acknowledge,
            onConfirm = host::confirm,
            onDismissReview = host::dismissReview,
            onReviewEmbedding = host::reviewEmbedding,
            onChooseTracks = host::chooseTracks,
            onAcknowledgeEmbedding = host::acknowledgeEmbedding,
            onConfirmEmbedding = { review -> host.confirmEmbedding(review)?.let { currentRequestFileAccess(it) } },
            onCancelEmbedding = host::cancelEmbedding,
            onDismissEmbedding = host::dismissEmbedding
        )
    }
    OnlineAlbumArtworkSearchDialog(state, albumTitle, albumArtist, source.developmentNoticeRes, actions)
}

@Composable
internal fun OnlineAlbumArtworkSearchDialog(
    state: OnlineAlbumArtworkWorkflowState,
    albumTitle: String,
    albumArtist: String,
    developmentNoticeRes: Int?,
    actions: OnlineAlbumArtworkSearchActions
) {
    val configuration = LocalConfiguration.current
    val layout = onlineLyricsSearchLayout(
        configuration.screenWidthDp.toFloat(),
        configuration.screenHeightDp.toFloat(),
        LocalDensity.current.fontScale
    )
    Dialog(
        onDismissRequest = {
            when (onlineAlbumArtworkBack(state)) {
                OnlineAlbumArtworkBack.STAY -> Unit
                OnlineAlbumArtworkBack.TO_ARTWORK -> actions.onBackToArtwork()
                OnlineAlbumArtworkBack.TO_RELEASES -> actions.onBackToReleases()
                OnlineAlbumArtworkBack.CLOSE -> actions.onClose()
            }
        },
        properties = DialogProperties(usePlatformDefaultWidth = false, decorFitsSystemWindows = false)
    ) {
        SearchSurface(layout) {
            OnlineAlbumArtworkSearchContent(state, albumTitle, albumArtist, layout, developmentNoticeRes, actions)
        }
    }
    (state.save as? OnlineAlbumArtworkSaveStatus.Confirming)?.let { confirming ->
        OnlineAlbumArtworkReviewDialog(confirming, albumTitle, albumArtist, actions)
    }
    (state.embed as? OnlineAlbumArtworkEmbedStatus.Confirming)?.let { confirming ->
        OnlineAlbumArtworkEmbeddingDialog(confirming, albumTitle, albumArtist, actions)
    }
}

@Composable
private fun SearchSurface(layout: OnlineLyricsSearchLayout, content: @Composable () -> Unit) {
    val title = stringResource(R.string.online_album_artwork_title)
    Box(Modifier.fillMaxSize().windowInsetsPadding(WindowInsets.safeDrawing), contentAlignment = Alignment.Center) {
        val surfaceModifier = when (layout) {
            OnlineLyricsSearchLayout.COMPACT -> Modifier.fillMaxSize()
            OnlineLyricsSearchLayout.MEDIUM -> Modifier.widthIn(max = 640.dp).fillMaxWidth().fillMaxHeight().padding(vertical = 16.dp)
            OnlineLyricsSearchLayout.EXPANDED -> Modifier.widthIn(max = 1080.dp).fillMaxWidth(0.94f).fillMaxHeight(0.92f)
        }
        Surface(
            modifier = surfaceModifier.testTag(OnlineAlbumArtworkSearchTag).semantics { paneTitle = title },
            shape = if (layout == OnlineLyricsSearchLayout.COMPACT) RoundedCornerShape(0.dp) else RoundedCornerShape(28.dp),
            color = MaterialTheme.colorScheme.surface,
            tonalElevation = 2.dp
        ) { content() }
    }
}

/** Stateless: everything shown comes from [state], and every action goes through [actions]. */
@Composable
internal fun OnlineAlbumArtworkSearchContent(
    state: OnlineAlbumArtworkWorkflowState,
    albumTitle: String,
    albumArtist: String,
    layout: OnlineLyricsSearchLayout,
    developmentNoticeRes: Int?,
    actions: OnlineAlbumArtworkSearchActions
) {
    val suggested = state.target.suggested
    // Held here so the text survives while the release list leaves composition on small layouts.
    var title by rememberSaveable(state.target.sessionId) { mutableStateOf(suggested.title) }
    var artist by rememberSaveable(state.target.sessionId) { mutableStateOf(suggested.artist.orEmpty()) }
    Column(Modifier.fillMaxSize()) {
        // While music files are being changed the screen stays, to show what became of each; see Stop.
        SearchHeader(state.side, albumTitle, albumArtist, canClose = !state.isEmbedding, actions.onClose)
        HorizontalDivider()
        val releases: @Composable (Modifier) -> Unit = { modifier ->
            ReleasesPane(state, title, { title = it }, artist, { artist = it }, developmentNoticeRes, actions, modifier)
        }
        // Side by side, the releases pane already shows the development notice; the detail pane
        // shows it only when it is the one pane on screen.
        val detailNoticeRes = detailPaneNoticeRes(developmentNoticeRes, layout)
        val detail: @Composable (Boolean, Modifier) -> Unit = { showBack, modifier ->
            val selection = state.session.selection
            if (selection != null) {
                PreviewPane(state, selection, detailNoticeRes, actions, modifier)
            } else {
                ArtworkPane(state, detailNoticeRes, showBack, actions, modifier)
            }
        }
        when {
            layout == OnlineLyricsSearchLayout.EXPANDED -> Row(Modifier.fillMaxSize()) {
                releases(Modifier.weight(0.42f).fillMaxHeight())
                VerticalDivider()
                Box(Modifier.weight(0.58f).fillMaxHeight()) {
                    if (state.session.selectedRelease != null) {
                        detail(false, Modifier.fillMaxSize())
                    } else {
                        Text(
                            stringResource(R.string.online_album_artwork_choose_release_hint),
                            style = MaterialTheme.typography.bodyLarge,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.align(Alignment.Center).padding(32.dp)
                        )
                    }
                }
            }
            state.session.selectedRelease != null -> detail(true, Modifier.fillMaxSize())
            else -> releases(Modifier.fillMaxSize())
        }
    }
}

/** Always on screen, so it is clear for which album and which side an image is being chosen. */
@Composable
private fun SearchHeader(side: AlbumArtworkSide, albumTitle: String, albumArtist: String, canClose: Boolean, onClose: () -> Unit) {
    Row(
        Modifier.fillMaxWidth().padding(start = 20.dp, end = 8.dp, top = 8.dp, bottom = 8.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Column(Modifier.weight(1f)) {
            Text(
                stringResource(R.string.online_album_artwork_title),
                style = MaterialTheme.typography.titleLarge,
                modifier = Modifier.semantics { heading() }
            )
            Text(
                stringResource(if (side == AlbumArtworkSide.FRONT) R.string.online_album_artwork_for_front else R.string.online_album_artwork_for_back) +
                    " " + stringResource(R.string.album_artwork_occupant_album_by, albumTitle, albumArtist),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis
            )
        }
        IconButton(onClick = onClose, enabled = canClose) {
            Icon(Icons.Filled.Close, contentDescription = stringResource(R.string.online_album_artwork_close))
        }
    }
}

@Composable
private fun DevelopmentNotice(noticeRes: Int) {
    Surface(
        color = MaterialTheme.colorScheme.errorContainer,
        contentColor = MaterialTheme.colorScheme.onErrorContainer,
        shape = RoundedCornerShape(12.dp),
        modifier = Modifier.fillMaxWidth().testTag(OnlineAlbumArtworkSyntheticNoticeTag)
    ) {
        Row(Modifier.padding(12.dp), verticalAlignment = Alignment.CenterVertically) {
            Icon(Icons.Filled.Warning, contentDescription = null)
            Spacer(Modifier.width(10.dp))
            Text(stringResource(noticeRes), style = MaterialTheme.typography.bodyMedium)
        }
    }
}

@Composable
private fun messageText(message: ArtistPictureMessage): String =
    if (message.plural != 0) pluralStringResource(message.plural, message.quantity, message.quantity) else stringResource(message.res)

@Composable
private fun StatusMessage(message: ArtistPictureMessage?, busy: Boolean = false, tag: String = OnlineAlbumArtworkStatusTag) {
    if (message == null) return
    Row(
        Modifier.fillMaxWidth().testTag(tag).semantics { liveRegion = LiveRegionMode.Polite },
        verticalAlignment = Alignment.CenterVertically
    ) {
        if (busy) {
            CircularProgressIndicator(Modifier.size(20.dp), strokeWidth = 2.dp)
            Spacer(Modifier.width(12.dp))
        }
        Text(
            messageText(message),
            style = MaterialTheme.typography.bodyMedium,
            color = if (message.error) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant
        )
    }
}

@Composable
private fun Note(text: String) {
    Text(text, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
}

@Composable
private fun BackButton(@StringRes labelRes: Int, enabled: Boolean, onClick: () -> Unit) {
    TextButton(onClick = onClick, enabled = enabled) {
        Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = null, modifier = Modifier.size(18.dp))
        Spacer(Modifier.width(8.dp))
        Text(stringResource(labelRes))
    }
}

// --- Releases ----------------------------------------------------------------------------------------

@Composable
private fun ReleasesPane(
    state: OnlineAlbumArtworkWorkflowState,
    title: String,
    onTitleChange: (String) -> Unit,
    artist: String,
    onArtistChange: (String) -> Unit,
    developmentNoticeRes: Int?,
    actions: OnlineAlbumArtworkSearchActions,
    modifier: Modifier
) {
    val keyboard = LocalSoftwareKeyboardController.current
    val search = state.session.search
    val searching = search is OnlineReleaseSearchStatus.Searching
    val canSearch = title.isNotBlank() && !searching && !state.isBusy
    val submit = {
        if (canSearch) {
            keyboard?.hide()
            actions.onSearch(title, artist.takeIf(String::isNotBlank))
        }
    }
    val candidates = (search as? OnlineReleaseSearchStatus.Results)?.candidates.orEmpty()
    LazyColumn(
        modifier = modifier.testTag(OnlineAlbumArtworkReleasesTag),
        contentPadding = PaddingValues(start = 20.dp, end = 20.dp, top = 12.dp, bottom = 24.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        if (developmentNoticeRes != null) item(key = "notice") { DevelopmentNotice(developmentNoticeRes) }
        item(key = "form") {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedTextField(
                    value = title,
                    onValueChange = onTitleChange,
                    label = { Text(stringResource(R.string.online_album_artwork_field_title)) },
                    singleLine = true,
                    enabled = !searching && !state.isBusy,
                    keyboardOptions = KeyboardOptions(imeAction = ImeAction.Next),
                    modifier = Modifier.fillMaxWidth().testTag(OnlineAlbumArtworkTitleFieldTag)
                )
                OutlinedTextField(
                    value = artist,
                    onValueChange = onArtistChange,
                    label = { Text(stringResource(R.string.online_album_artwork_field_artist)) },
                    singleLine = true,
                    enabled = !searching && !state.isBusy,
                    keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
                    keyboardActions = KeyboardActions(onSearch = { submit() }),
                    modifier = Modifier.fillMaxWidth().testTag(OnlineAlbumArtworkArtistFieldTag)
                )
                if (searching) {
                    OutlinedButton(onClick = actions.onCancelSearch) {
                        Text(stringResource(R.string.online_artist_picture_cancel_search))
                    }
                } else {
                    Button(onClick = submit, enabled = canSearch, modifier = Modifier.testTag(OnlineAlbumArtworkSearchButtonTag)) {
                        Text(stringResource(R.string.online_artist_picture_search_action))
                    }
                }
            }
        }
        item(key = "status") {
            Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                StatusMessage(releaseSearchMessage(search), busy = searching)
                releaseSearchNotes(search).forEach { note -> Note(stringResource(note)) }
            }
        }
        itemsIndexed(candidates, key = { _, candidate -> candidate.release.id.value }) { index, candidate ->
            val selected = state.session.selectedRelease?.release?.id == candidate.release.id
            Surface(
                shape = RoundedCornerShape(16.dp),
                color = if (selected) MaterialTheme.colorScheme.secondaryContainer else MaterialTheme.colorScheme.surfaceContainerLow,
                modifier = Modifier.fillMaxWidth()
                    .testTag(onlineAlbumArtworkReleaseTag(index))
                    .selectable(selected = selected, enabled = !state.isBusy, role = Role.Button) {
                        actions.onSelectRelease(candidate.release.id)
                    }
            ) {
                ReleaseSummary(candidate.release, Modifier.padding(horizontal = 16.dp, vertical = 12.dp).heightIn(min = 24.dp))
            }
        }
        if (candidates.isNotEmpty() && !state.session.origin.isSynthetic) {
            item(key = "attribution") { Note(stringResource(R.string.online_album_artwork_release_attribution)) }
        }
    }
}

/** Everything stated that tells this edition from another one. */
@Composable
private fun ReleaseSummary(release: MusicBrainzRelease, modifier: Modifier = Modifier, isHeading: Boolean = false) {
    val details = remember(release) { releaseEditionDetails(release) }
    val locale = LocalConfiguration.current.locales[0]
    Column(modifier, verticalArrangement = Arrangement.spacedBy(2.dp)) {
        Text(
            release.title,
            style = MaterialTheme.typography.titleMedium,
            fontWeight = if (isHeading) FontWeight.SemiBold else null,
            modifier = if (isHeading) Modifier.semantics { heading() } else Modifier
        )
        details.artist?.let { Text(it, style = MaterialTheme.typography.bodyMedium) }
        val issued = listOfNotNull(
            details.date,
            details.country?.let { code -> releaseAreaRes(code)?.let { stringResource(it) } ?: releaseCountryName(code, locale) },
            details.status?.let { status -> releaseStatusRes(status)?.let { stringResource(it) } ?: status }
        )
        if (issued.isNotEmpty()) Note(issued.joinToString(" · "))
        details.edition?.let { Note(stringResource(R.string.online_album_artwork_release_edition, it)) }
        val contents = listOfNotNull(
            details.mediaCount?.let { pluralStringResource(R.plurals.online_album_artwork_release_media, it, it) }
        ) + details.media.map { group ->
            if (group.count == 1) group.format
            else stringResource(R.string.online_album_artwork_release_media_count, group.count, group.format)
        } + listOfNotNull(
            details.trackCount?.let { pluralStringResource(R.plurals.online_album_artwork_release_tracks, it, it) }
        )
        if (contents.isNotEmpty()) Note(contents.joinToString(" · "))
        if (details.labels.isNotEmpty()) {
            Note(stringResource(R.string.online_album_artwork_release_label, details.labels.joinToString(", ")))
        }
        details.barcode?.let { Note(stringResource(R.string.online_album_artwork_release_barcode, it)) }
        if (details.isBare) Note(stringResource(R.string.online_album_artwork_release_no_details))
    }
}

// --- Artwork of the chosen release ---------------------------------------------------------------------

@Composable
private fun ArtworkPane(
    state: OnlineAlbumArtworkWorkflowState,
    developmentNoticeRes: Int?,
    showBack: Boolean,
    actions: OnlineAlbumArtworkSearchActions,
    modifier: Modifier
) {
    val release = state.session.selectedRelease?.release ?: return
    val artwork = state.session.artwork
    val discovery = (artwork as? OnlineReleaseArtworkStatus.Found)?.discovery
    val candidates = discovery?.candidates.orEmpty()
    LazyColumn(
        modifier = modifier.testTag(OnlineAlbumArtworkArtworkTag),
        contentPadding = PaddingValues(start = 20.dp, end = 20.dp, top = 12.dp, bottom = 24.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        if (showBack) {
            item(key = "back") {
                BackButton(R.string.online_album_artwork_back_to_releases, enabled = !state.isBusy, actions.onBackToReleases)
            }
        }
        if (developmentNoticeRes != null) item(key = "notice") { DevelopmentNotice(developmentNoticeRes) }
        item(key = "release") { ReleaseSummary(discovery?.release ?: release, isHeading = true) }
        item(key = "status") {
            Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                StatusMessage(releaseArtworkMessage(artwork), busy = artwork is OnlineReleaseArtworkStatus.Loading)
                if (candidates.isNotEmpty()) {
                    Note(stringResource(R.string.online_album_artwork_choose_artwork_hint))
                    Note(stringResource(R.string.online_album_artwork_approval_note))
                }
                withheldArtworkNotes(artwork).forEach { Note(messageText(it)) }
                if (discovery?.truncated == true) Note(stringResource(R.string.online_album_artwork_artwork_truncated))
                if ((discovery?.skippedRecords ?: 0) > 0) Note(stringResource(R.string.online_album_artwork_artwork_skipped))
            }
        }
        if (releaseArtworkCanRetry(artwork)) {
            item(key = "retry") {
                OutlinedButton(onClick = { actions.onSelectRelease(release.id) }) {
                    Text(stringResource(R.string.online_artist_picture_preview_retry))
                }
            }
        }
        itemsIndexed(candidates, key = { _, candidate -> candidate.id.value }) { index, candidate ->
            CandidateRow(
                candidate = candidate,
                side = state.side,
                index = index,
                count = candidates.size,
                onClick = { actions.onSelectArtwork(candidate.id) },
                modifier = Modifier.testTag(onlineAlbumArtworkCandidateTag(index))
            )
        }
    }
}

/**
 * One offered image, described in text: it is not loaded until the user chooses it, because every
 * download goes through an explicit, authorized operation.
 */
@Composable
private fun CandidateRow(
    candidate: OnlineAlbumArtworkCandidate,
    side: AlbumArtworkSide,
    index: Int,
    count: Int,
    onClick: () -> Unit,
    modifier: Modifier
) {
    Surface(
        shape = RoundedCornerShape(16.dp),
        color = MaterialTheme.colorScheme.surfaceContainerLow,
        modifier = modifier.fillMaxWidth().selectable(selected = false, role = Role.Button, onClick = onClick)
    ) {
        Column(Modifier.padding(horizontal = 16.dp, vertical = 12.dp), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text(stringResource(R.string.online_album_artwork_candidate, index + 1, count), style = MaterialTheme.typography.titleSmall)
            CandidateDescription(candidate, side)
            Note(stringResource(R.string.online_album_artwork_candidate_size, candidate.largestSize.pixels))
        }
    }
}

/** What is reported about an image, and whether that includes the side it is being chosen for. */
@Composable
private fun CandidateDescription(candidate: OnlineAlbumArtworkCandidate, side: AlbumArtworkSide) {
    Text(albumArtworkTypesText(candidate.types), style = MaterialTheme.typography.bodyMedium)
    if (candidate.isMainFront == true) Note(stringResource(R.string.online_album_artwork_main_front))
    if (candidate.isMainBack == true) Note(stringResource(R.string.online_album_artwork_main_back))
    candidate.comment?.let { Note(stringResource(R.string.album_artwork_info_comment, it)) }
    if (!candidate.isReportedAs(side)) {
        Note(
            stringResource(
                if (side == AlbumArtworkSide.FRONT) R.string.online_album_artwork_not_reported_front
                else R.string.online_album_artwork_not_reported_back
            )
        )
    }
}

// --- Preview -------------------------------------------------------------------------------------------

@Composable
private fun PreviewPane(
    state: OnlineAlbumArtworkWorkflowState,
    selection: OnlineAlbumArtworkSelection,
    developmentNoticeRes: Int?,
    actions: OnlineAlbumArtworkSearchActions,
    modifier: Modifier
) {
    val save = state.save
    val saved = save is OnlineAlbumArtworkSaveStatus.Saved
    val types = albumArtworkTypesText(selection.candidate.types)
    Column(
        modifier
            .verticalScroll(rememberScrollState())
            .padding(start = 20.dp, end = 20.dp, top = 12.dp, bottom = 24.dp)
            .testTag(OnlineAlbumArtworkPreviewPaneTag),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        if (!saved) BackButton(R.string.online_album_artwork_back_to_artwork, enabled = !state.isBusy, actions.onBackToArtwork)
        if (developmentNoticeRes != null) DevelopmentNotice(developmentNoticeRes)
        (state.image as? OnlineAlbumArtworkImageStatus.Shown)?.image?.let { image ->
            val aspect = image.width.toFloat() / image.height.coerceAtLeast(1)
            Box(Modifier.fillMaxWidth(), contentAlignment = Alignment.Center) {
                Image(
                    bitmap = image.bitmap,
                    contentDescription = stringResource(R.string.online_album_artwork_preview_description, types),
                    // The whole image in its own shape: a wide sleeve or a narrow spine is never cropped.
                    contentScale = ContentScale.Fit,
                    modifier = Modifier
                        .widthIn(max = PREVIEW_MAX_SIZE * aspect.coerceIn(MIN_PREVIEW_ASPECT, 1f))
                        .fillMaxWidth()
                        .aspectRatio(aspect)
                        .testTag(OnlineAlbumArtworkPreviewImageTag)
                )
            }
        }
        StatusMessage(albumArtworkPreviewMessage(state), busy = albumArtworkPreviewIsBusy(state))
        Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
            CandidateDescription(selection.candidate, state.side)
            (selection.preview as? OnlineAlbumArtworkPreviewStatus.Ready)?.preview?.image?.let { facts ->
                Note(
                    stringResource(
                        R.string.album_artwork_info_downloaded,
                        albumArtworkFormatName(facts.format.mediaType),
                        facts.width,
                        facts.height
                    )
                )
            }
        }
        StatusMessage(
            albumArtworkSaveMessage(save),
            busy = state.isSaving || save is OnlineAlbumArtworkSaveStatus.Reviewing,
            tag = OnlineAlbumArtworkSaveStatusTag
        )
        EmbedStatus(state.embed)
        PreviewButtons(state, selection, actions)
        if (state.canReviewEmbedding) Note(stringResource(R.string.online_album_artwork_embed_action_note))
    }
}

/** What is happening to the album's music files and, once finished, what became of each. */
@Composable
private fun EmbedStatus(embed: OnlineAlbumArtworkEmbedStatus, nameAll: Boolean = false) {
    val progress = albumArtworkEmbedProgress(embed)
    if (progress != null) {
        Row(
            Modifier.fillMaxWidth().testTag(OnlineAlbumArtworkEmbedStatusTag).semantics { liveRegion = LiveRegionMode.Polite },
            verticalAlignment = Alignment.CenterVertically
        ) {
            CircularProgressIndicator(Modifier.size(20.dp), strokeWidth = 2.dp)
            Spacer(Modifier.width(12.dp))
            Text(
                pluralStringResource(R.plurals.online_album_artwork_embed_progress, progress.total, progress.done, progress.total),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
    } else {
        StatusMessage(albumArtworkEmbedMessage(embed), busy = albumArtworkEmbedIsBusy(embed), tag = OnlineAlbumArtworkEmbedStatusTag)
    }
    (embed as? OnlineAlbumArtworkEmbedStatus.Finished)?.let { EmbedResults(it.outcome, nameAll) }
}

@Composable
private fun EmbedResults(outcome: OnlineAlbumArtworkEmbeddingOutcome.Finished, nameAll: Boolean) {
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        albumArtworkEmbedResultLines(outcome, nameAll).forEach { line ->
            Column {
                Text(
                    stringResource(line.res, line.count),
                    style = MaterialTheme.typography.bodyMedium,
                    color = if (line.error) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurface
                )
                line.titles.forEach { Note(it) }
            }
        }
        if (!outcome.libraryRefreshed) Note(stringResource(R.string.online_album_artwork_embed_library_pending))
    }
}

/**
 * Shows what became of music files when the search ended before it could, such as when online
 * access was turned off meanwhile. Composed once at the app root: it needs neither the search nor
 * online access, and wherever the user is by then, a file may need attention.
 */
@Composable
internal fun ClosedAlbumArtworkEmbeddingHost() {
    val host = LocalOnlineAlbumArtworkSearch.current ?: return
    val closed by host.closedEmbedding.collectAsStateWithLifecycle()
    closed?.let { ClosedAlbumArtworkEmbeddingDialog(it, onDone = { host.dismissClosedEmbedding(it) }) }
}

/** Every track by name, under its result. Closes only on purpose: the results are not kept anywhere else. */
@Composable
internal fun ClosedAlbumArtworkEmbeddingDialog(closed: OnlineAlbumArtworkClosedEmbedding, onDone: () -> Unit) {
    AlertDialog(
        onDismissRequest = onDone,
        properties = DialogProperties(dismissOnClickOutside = false),
        modifier = Modifier.testTag(ClosedAlbumArtworkEmbeddingTag),
        title = { Text(stringResource(R.string.online_album_artwork_embed_closed_title)) },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Text(
                    stringResource(
                        R.string.online_album_artwork_review_album,
                        stringResource(R.string.album_artwork_occupant_album_by, closed.albumTitle, closed.albumArtist)
                    )
                )
                EmbedStatus(closed.status, nameAll = true)
            }
        },
        confirmButton = {
            TextButton(onClick = onDone, modifier = Modifier.testTag(ClosedAlbumArtworkEmbeddingDoneTag)) {
                Text(stringResource(R.string.online_artist_picture_done))
            }
        }
    )
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun PreviewButtons(
    state: OnlineAlbumArtworkWorkflowState,
    selection: OnlineAlbumArtworkSelection,
    actions: OnlineAlbumArtworkSearchActions
) {
    // Wraps under large text instead of squeezing the labels.
    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        if (state.save is OnlineAlbumArtworkSaveStatus.Saved || state.embed is OnlineAlbumArtworkEmbedStatus.Finished) {
            Button(onClick = actions.onClose) { Text(stringResource(R.string.online_artist_picture_done)) }
        } else if (state.embed is OnlineAlbumArtworkEmbedStatus.Embedding) {
            OutlinedButton(
                onClick = actions.onCancelEmbedding,
                enabled = !state.embed.stopping,
                modifier = Modifier.testTag(OnlineAlbumArtworkEmbedStopTag)
            ) { Text(stringResource(R.string.online_album_artwork_embed_stop)) }
        } else {
            Button(
                onClick = actions.onReview,
                enabled = state.canReview,
                modifier = Modifier.testTag(OnlineAlbumArtworkSaveTag)
            ) {
                Text(
                    stringResource(
                        if (state.side == AlbumArtworkSide.FRONT) R.string.online_album_artwork_save_front
                        else R.string.online_album_artwork_save_back
                    )
                )
            }
            OutlinedButton(
                onClick = actions.onReviewEmbedding,
                enabled = state.canReviewEmbedding,
                modifier = Modifier.testTag(OnlineAlbumArtworkEmbedTag)
            ) { Text(stringResource(R.string.online_album_artwork_embed_action)) }
        }
        if (state.canDownloadAgain) {
            OutlinedButton(
                onClick = { actions.onSelectArtwork(selection.candidate.id) },
                modifier = Modifier.testTag(OnlineAlbumArtworkDownloadAgainTag)
            ) { Text(stringResource(R.string.online_album_artwork_download_again)) }
        }
    }
}

private val PREVIEW_MAX_SIZE = 420.dp

/** Keeps a very narrow image, such as a spine alone, wide enough to be recognized. */
private const val MIN_PREVIEW_ASPECT = 0.12f

// --- Review -------------------------------------------------------------------------------------------

/**
 * The explicit decision to save exactly the reviewed image as the reviewed side. Whatever saving
 * would delete, and an image not reported as that side, has to be accepted point by point.
 */
@Composable
internal fun OnlineAlbumArtworkReviewDialog(
    confirming: OnlineAlbumArtworkSaveStatus.Confirming,
    albumTitle: String,
    albumArtist: String,
    actions: OnlineAlbumArtworkSearchActions
) {
    val review = confirming.review
    val front = review.side == AlbumArtworkSide.FRONT
    AlertDialog(
        onDismissRequest = { actions.onDismissReview(review) },
        modifier = Modifier.testTag(OnlineAlbumArtworkReviewTag),
        title = {
            Text(stringResource(if (front) R.string.online_album_artwork_review_title_front else R.string.online_album_artwork_review_title_back))
        },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(
                    stringResource(
                        R.string.online_album_artwork_review_album,
                        stringResource(R.string.album_artwork_occupant_album_by, albumTitle, albumArtist)
                    )
                )
                Text(stringResource(R.string.album_artwork_preview_body))
                review.occupant?.let { Text(occupantText(it)) }
                if (review.required.isNotEmpty()) {
                    Text(
                        stringResource(R.string.online_album_artwork_review_confirm_each),
                        style = MaterialTheme.typography.titleSmall
                    )
                }
                OnlineAlbumArtworkAcknowledgement.entries.filter { it in review.required }.forEach { acknowledgement ->
                    val accepted = acknowledgement in confirming.accepted
                    CheckboxRow(
                        checked = accepted,
                        onCheckedChange = { actions.onAcknowledge(review, acknowledgement, it) },
                        modifier = Modifier.testTag(onlineAlbumArtworkAcceptTag(acknowledgement))
                    ) { Text(stringResource(albumArtworkAcknowledgementRes(acknowledgement, review.side))) }
                }
            }
        },
        confirmButton = {
            TextButton(
                onClick = { actions.onConfirm(review) },
                enabled = confirming.canConfirm,
                modifier = Modifier.testTag(OnlineAlbumArtworkConfirmTag)
            ) { Text(stringResource(R.string.album_artwork_save)) }
        },
        dismissButton = {
            TextButton(onClick = { actions.onDismissReview(review) }) { Text(stringResource(R.string.album_artwork_cancel)) }
        }
    )
}

@Composable
private fun CheckboxRow(
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    label: @Composable () -> Unit
) {
    Row(
        verticalAlignment = Alignment.CenterVertically,
        modifier = modifier.fillMaxWidth().heightIn(min = 48.dp)
            .toggleable(value = checked, enabled = enabled, role = Role.Checkbox, onValueChange = onCheckedChange)
    ) {
        Checkbox(checked = checked, onCheckedChange = null, enabled = enabled)
        Spacer(Modifier.width(12.dp))
        label()
    }
}

/**
 * The explicit decision to change music files: which ones, what is replaced in them, and what has
 * to be accepted first. Nothing is written until it is confirmed.
 */
@Composable
internal fun OnlineAlbumArtworkEmbeddingDialog(
    confirming: OnlineAlbumArtworkEmbedStatus.Confirming,
    albumTitle: String,
    albumArtist: String,
    actions: OnlineAlbumArtworkSearchActions
) {
    val review = confirming.review
    val chosen = confirming.chosen
    val replacing = review.replacing(chosen)
    val front = review.side == AlbumArtworkSide.FRONT
    AlertDialog(
        onDismissRequest = { actions.onDismissEmbedding(review) },
        modifier = Modifier.testTag(OnlineAlbumArtworkEmbedReviewTag),
        title = {
            Text(
                stringResource(
                    if (front) R.string.online_album_artwork_embed_title else R.string.online_album_artwork_embed_title_back
                )
            )
        },
        text = {
            LazyColumn(Modifier.testTag(OnlineAlbumArtworkEmbedListTag), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                item(key = "summary") {
                    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Text(
                            stringResource(
                                R.string.online_album_artwork_review_album,
                                stringResource(R.string.album_artwork_occupant_album_by, albumTitle, albumArtist)
                            )
                        )
                        val image = review.preview.image
                        Text(
                            stringResource(
                                if (front) R.string.online_album_artwork_embed_body else R.string.online_album_artwork_embed_body_back,
                                albumArtworkFormatName(image.format.mediaType),
                                image.width,
                                image.height
                            )
                        )
                        Text(
                            pluralStringResource(
                                R.plurals.online_album_artwork_embed_chosen, review.tracks.size, chosen.size, review.tracks.size
                            ),
                            style = MaterialTheme.typography.titleSmall
                        )
                        Text(
                            if (replacing > 0) {
                                pluralStringResource(
                                    if (front) R.plurals.online_album_artwork_embed_replacing
                                    else R.plurals.online_album_artwork_embed_replacing_back,
                                    replacing,
                                    replacing
                                )
                            } else {
                                stringResource(
                                    if (front) R.string.online_album_artwork_embed_replacing_none
                                    else R.string.online_album_artwork_embed_replacing_none_back
                                )
                            }
                        )
                        if (review.tracks.any { it.obstacle == OnlineAlbumArtworkTrackObstacle.NO_FRONT_COVER }) {
                            Text(stringResource(R.string.online_album_artwork_embed_needs_front))
                        }
                        Note(
                            stringResource(
                                if (front) R.string.online_album_artwork_embed_formats else R.string.online_album_artwork_embed_formats_back
                            )
                        )
                        Note(stringResource(R.string.online_album_artwork_embed_one_by_one))
                        Note(
                            stringResource(
                                if (front) R.string.online_album_artwork_embed_saved_note
                                else R.string.online_album_artwork_embed_saved_note_back
                            )
                        )
                    }
                }
                val required = OnlineAlbumArtworkEmbeddingAcknowledgement.entries.filter { it in confirming.required }
                if (required.isNotEmpty()) {
                    item(key = "confirm_each") {
                        Text(stringResource(R.string.online_album_artwork_embed_confirm_each), style = MaterialTheme.typography.titleSmall)
                    }
                }
                items(required, key = { "accept_${it.name}" }) { acknowledgement ->
                    CheckboxRow(
                        checked = acknowledgement in confirming.accepted,
                        onCheckedChange = { actions.onAcknowledgeEmbedding(review, acknowledgement, it) },
                        modifier = Modifier.testTag(onlineAlbumArtworkEmbedAcceptTag(acknowledgement))
                    ) { Text(stringResource(albumArtworkEmbeddingAcknowledgementRes(acknowledgement, review.side))) }
                }
                item(key = "tracks") {
                    Text(
                        stringResource(R.string.online_album_artwork_embed_tracks),
                        style = MaterialTheme.typography.titleSmall,
                        modifier = Modifier.semantics { heading() }
                    )
                }
                if (review.choosable.size > 1) {
                    item(key = "all") {
                        CheckboxRow(
                            checked = chosen.size == review.choosable.size,
                            onCheckedChange = { all -> actions.onChooseTracks(review, if (all) review.choosable else emptySet()) },
                            modifier = Modifier.testTag(OnlineAlbumArtworkEmbedAllTag)
                        ) { Text(stringResource(R.string.online_album_artwork_embed_all_tracks)) }
                    }
                }
                itemsIndexed(review.tracks, key = { _, track -> "track_${track.key}" }) { index, track ->
                    CheckboxRow(
                        checked = track.key in chosen,
                        onCheckedChange = { actions.onChooseTracks(review, if (it) chosen + track.key else chosen - track.key) },
                        modifier = Modifier.testTag(onlineAlbumArtworkEmbedTrackTag(index)),
                        enabled = track.canBeChosen
                    ) { EmbeddingTrackLabel(track, review.side) }
                }
            }
        },
        confirmButton = {
            TextButton(
                onClick = { actions.onConfirmEmbedding(review) },
                enabled = confirming.canConfirm,
                modifier = Modifier.testTag(OnlineAlbumArtworkEmbedConfirmTag)
            ) { Text(pluralStringResource(R.plurals.online_album_artwork_embed_confirm, chosen.size, chosen.size)) }
        },
        dismissButton = {
            TextButton(onClick = { actions.onDismissEmbedding(review) }) { Text(stringResource(R.string.album_artwork_cancel)) }
        }
    )
}

@Composable
private fun EmbeddingTrackLabel(track: OnlineAlbumArtworkEmbeddingTrack, side: AlbumArtworkSide) {
    Column {
        Text(track.song.title)
        Note(stringResource(albumArtworkEmbeddingTrackRes(track, side), track.format.ifEmpty { "?" }))
    }
}

/** Which other album's artwork is kept in this place, when that is recorded. */
@Composable
private fun occupantText(occupant: AlbumArtworkOccupant): String {
    val front = occupant.side == AlbumArtworkSide.FRONT
    val previousAlbum = albumArtworkOccupantName(occupant)
        ?: return stringResource(if (front) R.string.album_artwork_occupied_body_front else R.string.album_artwork_occupied_body_back)
    return stringResource(
        if (front) R.string.album_artwork_occupied_body_front_named else R.string.album_artwork_occupied_body_back_named,
        previousAlbum
    )
}
