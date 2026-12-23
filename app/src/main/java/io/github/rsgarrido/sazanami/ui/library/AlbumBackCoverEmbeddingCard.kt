package io.github.rsgarrido.sazanami.ui.library

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import coil.compose.AsyncImage
import io.github.rsgarrido.sazanami.R
import io.github.rsgarrido.sazanami.artworkembedding.AlbumArtworkEmbedStatus
import io.github.rsgarrido.sazanami.data.AlbumArtworkManagedSide
import io.github.rsgarrido.sazanami.data.AlbumArtworkManagementSnapshot
import io.github.rsgarrido.sazanami.data.AlbumArtworkSide
import io.github.rsgarrido.sazanami.data.OwnAudioFileWrite
import kotlinx.coroutines.CancellationException

internal const val AlbumBackCoverCardTag = "album_back_cover_card"
internal const val AlbumBackCoverChooseTag = "album_back_cover_choose"

/**
 * Embedding a back cover from the album metadata editor. It is not one of the editor's planned
 * changes: choosing an image opens its own review ([LocalAlbumArtworkEmbeddingDialogHost]), which
 * writes on its own confirmation and neither applies nor drops anything entered in the editor.
 *
 * [onFilesWritten] receives the files it wrote, so that the editor still recognizes them. Shows
 * nothing where embedding is not composed.
 */
@Composable
internal fun AlbumBackCoverEmbeddingCard(
    albumKey: String,
    onFilesWritten: (List<OwnAudioFileWrite>) -> Unit,
    modifier: Modifier = Modifier
) {
    val embedding = LocalDeviceArtworkEmbedding.current?.embedding ?: return
    val ui = LocalAlbumArtworkUi.current
    // Kept while the picker is open; the album is compared with it when an image is returned.
    var pendingOwner by rememberSaveable { mutableStateOf<String?>(null) }
    var message by rememberSaveable { mutableStateOf<Int?>(null) }
    val snapshot = produceState<AlbumArtworkManagementSnapshot?>(null, albumKey, ui.revision) {
        value = try {
            ui.readManagement?.invoke(albumKey)
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            null
        }
    }.value
    val picker = rememberLauncherForActivityResult(ActivityResultContracts.PickVisualMedia()) { uri ->
        val owner = pendingOwner
        pendingOwner = null
        if (uri == null) return@rememberLauncherForActivityResult
        val album = snapshot?.identity?.takeIf { it.ownerKey == owner }
        message = when {
            album == null -> R.string.album_artwork_pick_stale
            embedding.open(album, AlbumArtworkSide.BACK, uri) -> null
            else -> R.string.online_album_artwork_embed_problem_busy
        }
    }

    val state by embedding.state.collectAsStateWithLifecycle()
    val currentOnFilesWritten by rememberUpdatedState(onFilesWritten)
    val finished = (state?.embed as? AlbumArtworkEmbedStatus.Finished)?.outcome
    LaunchedEffect(finished) {
        finished?.ownWrites()?.takeIf { it.isNotEmpty() }?.let { currentOnFilesWritten(it) }
    }

    AlbumBackCoverContent(
        back = snapshot?.back,
        canChoose = snapshot?.identity != null,
        message = message,
        onChoose = {
            message = null
            pendingOwner = snapshot?.identity?.ownerKey
            picker.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly))
        },
        modifier = modifier
    )
    LocalAlbumArtworkEmbeddingDialogHost()
}

/** Stateless; [back] is null until the album was read, or when it no longer is in the library. */
@Composable
internal fun AlbumBackCoverContent(
    back: AlbumArtworkManagedSide?,
    canChoose: Boolean,
    message: Int?,
    onChoose: () -> Unit,
    modifier: Modifier = Modifier
) {
    Card(
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerLow),
        modifier = modifier.fillMaxWidth().testTag(AlbumBackCoverCardTag)
    ) {
        Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(
                stringResource(R.string.album_back_cover_embed_title),
                style = MaterialTheme.typography.titleSmall,
                modifier = Modifier.semantics { heading() }
            )
            back?.shown?.uri?.let { uri ->
                AsyncImage(
                    model = uri,
                    contentDescription = stringResource(R.string.album_artwork_side_back_title),
                    contentScale = ContentScale.Fit,
                    modifier = Modifier.size(88.dp)
                )
            }
            if (back != null) {
                Text(
                    stringResource(R.string.album_artwork_source_label, stringResource(albumArtworkSideSourceLabel(back))),
                    style = MaterialTheme.typography.bodyMedium
                )
                if (back.hasManagedArtwork) ArtworkNote(stringResource(R.string.album_back_cover_embed_precedence))
            }
            Text(stringResource(R.string.album_back_cover_embed_body), style = MaterialTheme.typography.bodyMedium)
            ArtworkNote(stringResource(R.string.album_back_cover_embed_separate))
            message?.let {
                Text(
                    stringResource(it),
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.error,
                    modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite }
                )
            }
            OutlinedButton(
                onClick = onChoose,
                enabled = canChoose,
                modifier = Modifier.heightIn(min = 48.dp).testTag(AlbumBackCoverChooseTag)
            ) { Text(stringResource(R.string.album_back_cover_embed_choose)) }
        }
    }
}
