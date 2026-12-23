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
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.DialogProperties
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import io.github.rsgarrido.sazanami.R
import io.github.rsgarrido.sazanami.artworkembedding.AlbumArtworkEmbedStatus
import io.github.rsgarrido.sazanami.artworkembedding.AlbumArtworkEmbeddingAcknowledgement
import io.github.rsgarrido.sazanami.artworkembedding.AlbumArtworkEmbeddingOutcome
import io.github.rsgarrido.sazanami.artworkembedding.AlbumArtworkEmbeddingReview
import io.github.rsgarrido.sazanami.artworkembedding.AlbumArtworkEmbeddingTrack
import io.github.rsgarrido.sazanami.artworkembedding.AlbumArtworkFileAccess
import io.github.rsgarrido.sazanami.artworkembedding.AlbumArtworkTrackObstacle
import io.github.rsgarrido.sazanami.artworkembedding.LocalAlbumArtworkEmbedding
import io.github.rsgarrido.sazanami.artworkembedding.LocalAlbumArtworkEmbeddingState
import io.github.rsgarrido.sazanami.artworkembedding.LocalAlbumArtworkImage
import io.github.rsgarrido.sazanami.artworkembedding.LocalAlbumArtworkImageStatus
import io.github.rsgarrido.sazanami.data.AlbumArtworkSide

// Embedding album artwork in music files as shown: the review, its progress and its results, shared by
// images found online and images from the device. Nothing here is online.

internal const val AlbumArtworkEmbedStatusTag = "online_album_artwork_embed_status"
internal const val AlbumArtworkEmbedStopTag = "online_album_artwork_embed_stop"
internal const val AlbumArtworkEmbedReviewTag = "online_album_artwork_embed_review"
internal const val AlbumArtworkEmbedListTag = "online_album_artwork_embed_list"
internal const val AlbumArtworkEmbedAllTag = "online_album_artwork_embed_all"
internal const val AlbumArtworkEmbedConfirmTag = "online_album_artwork_embed_confirm"
internal const val LocalAlbumArtworkEmbeddingTag = "local_album_artwork_embedding"
internal const val LocalAlbumArtworkEmbeddingPictureTag = "local_album_artwork_embedding_picture"
internal const val LocalAlbumArtworkEmbeddingCloseTag = "local_album_artwork_embedding_close"
internal const val LocalAlbumArtworkEmbeddingRetryTag = "local_album_artwork_embedding_retry"
internal fun albumArtworkEmbedTrackTag(index: Int) = "online_album_artwork_embed_track_$index"
internal fun albumArtworkEmbedAcceptTag(acknowledgement: AlbumArtworkEmbeddingAcknowledgement) =
    "online_album_artwork_embed_accept_${acknowledgement.name.lowercase()}"

/** What the user can decide about one embedding review; everything is checked again where it is carried out. */
internal class AlbumArtworkEmbeddingActions(
    val onChooseTracks: (AlbumArtworkEmbeddingReview, Set<String>) -> Unit,
    val onAcknowledge: (AlbumArtworkEmbeddingReview, AlbumArtworkEmbeddingAcknowledgement, Boolean) -> Unit,
    val onConfirm: (AlbumArtworkEmbeddingReview) -> Unit,
    val onDismiss: (AlbumArtworkEmbeddingReview) -> Unit
)

private const val NO_FILE_ACCESS_REQUEST = -1L

/**
 * Makes sure the app may write the files a confirmed embedding needs, and reports the answer with
 * [onAnswer]. Android asks the user for all of them at once, naming the files; before Android 11
 * the app's storage access covers them, as for tag edits. Compose it also while nothing is shown,
 * so that an answer delivered after recreation is still received; an answer that is no longer
 * awaited is ignored by its receiver.
 */
@Composable
internal fun rememberMusicFileAccessRequest(onAnswer: (id: Long, granted: Boolean) -> Unit): (AlbumArtworkFileAccess) -> Unit {
    val context = LocalContext.current
    val currentOnAnswer by rememberUpdatedState(onAnswer)
    var requested by rememberSaveable { mutableLongStateOf(NO_FILE_ACCESS_REQUEST) }
    val launcher = rememberLauncherForActivityResult(ActivityResultContracts.StartIntentSenderForResult()) { result ->
        val id = requested
        requested = NO_FILE_ACCESS_REQUEST
        if (id != NO_FILE_ACCESS_REQUEST) currentOnAnswer(id, result.resultCode == Activity.RESULT_OK)
    }
    return { access ->
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            try {
                val request = MediaStore.createWriteRequest(context.contentResolver, access.songs.map { it.uri }.distinct())
                requested = access.id
                launcher.launch(IntentSenderRequest.Builder(request.intentSender).build())
            } catch (_: Exception) {
                requested = NO_FILE_ACCESS_REQUEST
                currentOnAnswer(access.id, false)
            }
        } else {
            currentOnAnswer(access.id, true)
        }
    }
}

// --- Shared pieces ------------------------------------------------------------------------------------

@Composable
private fun messageText(message: ArtistPictureMessage): String =
    if (message.plural != 0) pluralStringResource(message.plural, message.quantity, message.quantity) else stringResource(message.res)

@Composable
internal fun ArtworkStatusMessage(message: ArtistPictureMessage?, tag: String, busy: Boolean = false) {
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
internal fun ArtworkNote(text: String) {
    Text(text, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
}

/** The same for a message of the presentation rules, which may be a count. */
@Composable
internal fun ArtworkNote(message: ArtistPictureMessage) {
    ArtworkNote(messageText(message))
}

@Composable
internal fun ArtworkCheckboxRow(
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

/** What is happening to the album's music files and, once finished, what became of each. */
@Composable
internal fun AlbumArtworkEmbedStatusView(
    embed: AlbumArtworkEmbedStatus,
    nameAll: Boolean = false,
    message: ArtistPictureMessage? = albumArtworkEmbedMessage(embed),
    busy: Boolean = albumArtworkEmbedIsBusy(embed)
) {
    val progress = albumArtworkEmbedProgress(embed)
    if (progress != null) {
        Row(
            Modifier.fillMaxWidth().testTag(AlbumArtworkEmbedStatusTag).semantics { liveRegion = LiveRegionMode.Polite },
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
        ArtworkStatusMessage(message, tag = AlbumArtworkEmbedStatusTag, busy = busy)
    }
    (embed as? AlbumArtworkEmbedStatus.Finished)?.let { EmbedResults(it.outcome, nameAll) }
}

@Composable
private fun EmbedResults(outcome: AlbumArtworkEmbeddingOutcome.Finished, nameAll: Boolean) {
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        albumArtworkEmbedResultLines(outcome, nameAll).forEach { line ->
            Column {
                Text(
                    stringResource(line.res, line.count),
                    style = MaterialTheme.typography.bodyMedium,
                    color = if (line.error) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurface
                )
                line.titles.forEach { ArtworkNote(it) }
            }
        }
        if (!outcome.libraryRefreshed) ArtworkNote(stringResource(R.string.online_album_artwork_embed_library_pending))
    }
}

// --- Review -------------------------------------------------------------------------------------------

/**
 * The explicit decision to change music files: which ones, what is replaced in them, and what has
 * to be accepted first. Nothing is written until it is confirmed. For an image from the device,
 * [local] is that image, shown here because it was not shown (as it is embedded) before.
 */
@Composable
internal fun AlbumArtworkEmbeddingDialog(
    confirming: AlbumArtworkEmbedStatus.Confirming,
    albumTitle: String,
    albumArtist: String,
    actions: AlbumArtworkEmbeddingActions,
    local: LocalAlbumArtworkImage? = null
) {
    val review = confirming.review
    val chosen = confirming.chosen
    val replacing = review.replacing(chosen)
    val front = review.side == AlbumArtworkSide.FRONT
    AlertDialog(
        onDismissRequest = { actions.onDismiss(review) },
        modifier = Modifier.testTag(AlbumArtworkEmbedReviewTag),
        title = {
            Text(
                stringResource(
                    if (front) R.string.online_album_artwork_embed_title else R.string.online_album_artwork_embed_title_back
                )
            )
        },
        text = {
            LazyColumn(Modifier.testTag(AlbumArtworkEmbedListTag), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                item(key = "summary") {
                    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Text(
                            stringResource(
                                R.string.online_album_artwork_review_album,
                                stringResource(R.string.album_artwork_occupant_album_by, albumTitle, albumArtist)
                            )
                        )
                        local?.let { LocalArtworkPicture(it, front) }
                        Text(
                            stringResource(
                                if (front) R.string.online_album_artwork_embed_body else R.string.online_album_artwork_embed_body_back,
                                albumArtworkFormatName(review.source.mediaType),
                                review.source.width,
                                review.source.height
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
                        if (review.tracks.any { it.obstacle == AlbumArtworkTrackObstacle.NO_FRONT_COVER }) {
                            Text(stringResource(R.string.online_album_artwork_embed_needs_front))
                        }
                        ArtworkNote(
                            stringResource(
                                if (front) R.string.online_album_artwork_embed_formats else R.string.online_album_artwork_embed_formats_back
                            )
                        )
                        ArtworkNote(stringResource(R.string.online_album_artwork_embed_one_by_one))
                        if (local != null) ArtworkNote(stringResource(R.string.album_artwork_embed_local_exact))
                        ArtworkNote(
                            stringResource(
                                if (front) R.string.online_album_artwork_embed_saved_note
                                else R.string.online_album_artwork_embed_saved_note_back
                            )
                        )
                    }
                }
                val required = AlbumArtworkEmbeddingAcknowledgement.entries.filter { it in confirming.required }
                if (required.isNotEmpty()) {
                    item(key = "confirm_each") {
                        Text(stringResource(R.string.online_album_artwork_embed_confirm_each), style = MaterialTheme.typography.titleSmall)
                    }
                }
                items(required, key = { "accept_${it.name}" }) { acknowledgement ->
                    ArtworkCheckboxRow(
                        checked = acknowledgement in confirming.accepted,
                        onCheckedChange = { actions.onAcknowledge(review, acknowledgement, it) },
                        modifier = Modifier.testTag(albumArtworkEmbedAcceptTag(acknowledgement))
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
                        ArtworkCheckboxRow(
                            checked = chosen.size == review.choosable.size,
                            onCheckedChange = { all -> actions.onChooseTracks(review, if (all) review.choosable else emptySet()) },
                            modifier = Modifier.testTag(AlbumArtworkEmbedAllTag)
                        ) { Text(stringResource(R.string.online_album_artwork_embed_all_tracks)) }
                    }
                }
                itemsIndexed(review.tracks, key = { _, track -> "track_${track.key}" }) { index, track ->
                    ArtworkCheckboxRow(
                        checked = track.key in chosen,
                        onCheckedChange = { actions.onChooseTracks(review, if (it) chosen + track.key else chosen - track.key) },
                        modifier = Modifier.testTag(albumArtworkEmbedTrackTag(index)),
                        enabled = track.canBeChosen
                    ) { EmbeddingTrackLabel(track, review.side) }
                }
            }
        },
        confirmButton = {
            TextButton(
                onClick = { actions.onConfirm(review) },
                enabled = confirming.canConfirm,
                modifier = Modifier.testTag(AlbumArtworkEmbedConfirmTag)
            ) { Text(pluralStringResource(R.plurals.online_album_artwork_embed_confirm, chosen.size, chosen.size)) }
        },
        dismissButton = {
            TextButton(onClick = { actions.onDismiss(review) }) { Text(stringResource(R.string.album_artwork_cancel)) }
        }
    )
}

@Composable
private fun EmbeddingTrackLabel(track: AlbumArtworkEmbeddingTrack, side: AlbumArtworkSide) {
    Column {
        Text(track.song.title)
        ArtworkNote(stringResource(albumArtworkEmbeddingTrackRes(track, side), track.format.ifEmpty { "?" }))
    }
}

// --- Images from the device ----------------------------------------------------------------------------

/** The very image that is embedded, whole and the right way up. */
@Composable
private fun LocalArtworkPicture(image: LocalAlbumArtworkImage, front: Boolean) {
    val side = stringResource(if (front) R.string.album_artwork_side_front_title else R.string.album_artwork_side_back_title)
    Image(
        bitmap = image.picture,
        contentDescription = stringResource(
            R.string.album_artwork_action_for_side, stringResource(R.string.album_artwork_preview_description), side
        ),
        contentScale = ContentScale.Fit,
        modifier = Modifier.fillMaxWidth().heightIn(max = 220.dp).testTag(LocalAlbumArtworkEmbeddingPictureTag)
    )
}

/**
 * Embedding an image from the device, for the screens that offer it: [LocalAlbumArtworkEmbedding]
 * with the request for access to music files, which is registered once, where this is created.
 * Offered in every build, whatever is decided about online features.
 */
@Stable
internal class DeviceArtworkEmbeddingUi(
    val embedding: LocalAlbumArtworkEmbedding,
    private val requestFileAccess: (AlbumArtworkFileAccess) -> Unit
) {
    /** How many screens currently show the embedding on top of themselves. */
    internal var presenters by mutableIntStateOf(0)

    internal val actions = AlbumArtworkEmbeddingActions(
        onChooseTracks = embedding::chooseTracks,
        onAcknowledge = embedding::acknowledge,
        onConfirm = { review -> embedding.confirm(review)?.let(requestFileAccess) },
        onDismiss = { embedding.close() }
    )
}

/** Supplied by the music route; null where embedding is not composed, and then not offered. */
internal val LocalDeviceArtworkEmbedding = staticCompositionLocalOf<DeviceArtworkEmbeddingUi?> { null }

@Composable
internal fun rememberDeviceArtworkEmbeddingUi(embedding: LocalAlbumArtworkEmbedding): DeviceArtworkEmbeddingUi {
    val requestFileAccess by rememberUpdatedState(rememberMusicFileAccessRequest(embedding::onFileAccess))
    return remember(embedding) { DeviceArtworkEmbeddingUi(embedding) { requestFileAccess(it) } }
}

/**
 * Shows the embedding a screen has opened. Composed by that screen after its own dialogs, so that
 * it is above them, also when all are recreated.
 */
@Composable
internal fun LocalAlbumArtworkEmbeddingDialogHost() {
    val ui = LocalDeviceArtworkEmbedding.current ?: return
    DisposableEffect(ui) {
        ui.presenters++
        onDispose { ui.presenters-- }
    }
    LocalAlbumArtworkEmbeddingDialog(ui)
}

/**
 * Shows the embedding when the screen that opened it is no longer there, such as after the screen
 * was recreated: files may still be changing, and their results are shown nowhere else.
 */
@Composable
internal fun RemainingLocalAlbumArtworkEmbeddingHost() {
    val ui = LocalDeviceArtworkEmbedding.current ?: return
    if (ui.presenters == 0) LocalAlbumArtworkEmbeddingDialog(ui)
}

@Composable
private fun LocalAlbumArtworkEmbeddingDialog(ui: DeviceArtworkEmbeddingUi) {
    val state by ui.embedding.state.collectAsStateWithLifecycle()
    state?.let {
        LocalAlbumArtworkEmbeddingDialog(
            state = it,
            actions = ui.actions,
            onRetry = ui.embedding::review,
            onStop = ui.embedding::stop,
            onClose = ui.embedding::close
        )
    }
}

/**
 * Stateless: checking the image and the files, the decision, the progress and the result of every
 * file. Nothing outside it closes it, and nothing at all while files are being changed.
 */
@Composable
internal fun LocalAlbumArtworkEmbeddingDialog(
    state: LocalAlbumArtworkEmbeddingState,
    actions: AlbumArtworkEmbeddingActions,
    onRetry: () -> Unit,
    onStop: () -> Unit,
    onClose: () -> Unit
) {
    val album = state.album.descriptor
    val image = (state.image as? LocalAlbumArtworkImageStatus.Ready)?.image
    val embed = state.embed
    if (embed is AlbumArtworkEmbedStatus.Confirming) {
        AlbumArtworkEmbeddingDialog(embed, album.displayTitle, album.displayArtist, actions, local = image)
        return
    }
    val front = state.side == AlbumArtworkSide.FRONT
    AlertDialog(
        onDismissRequest = { if (!state.isEmbedding) onClose() },
        properties = DialogProperties(dismissOnClickOutside = false),
        modifier = Modifier.testTag(LocalAlbumArtworkEmbeddingTag),
        title = {
            Text(stringResource(if (front) R.string.album_artwork_embed_local_title_front else R.string.album_artwork_embed_local_title_back))
        },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Text(
                    stringResource(
                        R.string.online_album_artwork_review_album,
                        stringResource(R.string.album_artwork_occupant_album_by, album.displayTitle, album.displayArtist)
                    )
                )
                AlbumArtworkEmbedStatusView(
                    embed,
                    nameAll = true,
                    message = localAlbumArtworkEmbedMessage(state),
                    busy = localAlbumArtworkEmbedIsBusy(state)
                )
            }
        },
        confirmButton = {
            when {
                embed is AlbumArtworkEmbedStatus.Embedding -> TextButton(
                    onClick = onStop,
                    enabled = !embed.stopping,
                    modifier = Modifier.testTag(AlbumArtworkEmbedStopTag)
                ) { Text(stringResource(R.string.online_album_artwork_embed_stop)) }
                state.canReviewAgain -> TextButton(onClick = onRetry, modifier = Modifier.testTag(LocalAlbumArtworkEmbeddingRetryTag)) {
                    Text(stringResource(R.string.album_artwork_embed_local_retry))
                }
                embed is AlbumArtworkEmbedStatus.Finished -> CloseButton(R.string.online_artist_picture_done, onClose)
                state.image is LocalAlbumArtworkImageStatus.Refused -> CloseButton(R.string.album_artwork_embed_local_close, onClose)
                else -> CloseButton(R.string.album_artwork_cancel, onClose)
            }
        },
        dismissButton = if (state.canReviewAgain) {
            { CloseButton(R.string.album_artwork_embed_local_close, onClose) }
        } else {
            null
        }
    )
}

@Composable
private fun CloseButton(@StringRes label: Int, onClose: () -> Unit) {
    TextButton(onClick = onClose, modifier = Modifier.testTag(LocalAlbumArtworkEmbeddingCloseTag)) { Text(stringResource(label)) }
}
