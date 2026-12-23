package io.github.rsgarrido.sazanami.ui.library

import android.net.Uri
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
import coil.compose.AsyncImage
import io.github.rsgarrido.sazanami.R
import io.github.rsgarrido.sazanami.data.AlbumArtworkManagedSide
import io.github.rsgarrido.sazanami.data.AlbumArtworkManagementSnapshot
import io.github.rsgarrido.sazanami.data.AlbumArtworkSide
import kotlinx.coroutines.CancellationException

internal const val AlbumBackCoverCardTag = "album_back_cover_card"
internal const val AlbumBackCoverChooseTag = "album_back_cover_choose"

/**
 * Embedding a back cover from the album metadata editor. It is not one of the editor's planned
 * changes: choosing an image opens its own review ([LocalAlbumArtworkEmbeddingDialogHost]), which
 * writes on its own confirmation and neither applies nor drops anything entered in the editor.
 *
 * What it wrote reaches the editor's owner with the writes themselves, not through this card. Shows
 * nothing where embedding is not composed.
 */
@Composable
internal fun AlbumBackCoverEmbeddingCard(
    albumKey: String,
    modifier: Modifier = Modifier
) {
    val embedding = LocalDeviceArtworkEmbedding.current?.embedding ?: return
    val ui = LocalAlbumArtworkUi.current
    // Kept while the picker is open; the album is compared with it when an image is returned.
    var pendingOwner by rememberSaveable { mutableStateOf<String?>(null) }
    var message by rememberSaveable { mutableStateOf<Int?>(null) }
    // Kept until the album was read, which starts over when the screen is recreated behind the picker.
    var picked by rememberSaveable { mutableStateOf<Uri?>(null) }
    val read = produceState<ReadManagement?>(null, albumKey, ui.revision) {
        value = ReadManagement(
            try {
                ui.readManagement?.invoke(albumKey)
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                null
            }
        )
    }.value
    val snapshot = read?.snapshot
    val picker = rememberLauncherForActivityResult(ActivityResultContracts.PickVisualMedia()) { uri ->
        if (uri == null) pendingOwner = null else picked = uri
    }
    LaunchedEffect(picked, read) {
        val uri = picked ?: return@LaunchedEffect
        if (read == null) return@LaunchedEffect
        val owner = pendingOwner
        picked = null
        pendingOwner = null
        val album = snapshot?.identity?.takeIf { it.ownerKey == owner }
        message = when {
            album == null -> R.string.album_artwork_pick_stale
            embedding.open(album, AlbumArtworkSide.BACK, uri) -> null
            else -> R.string.online_album_artwork_embed_problem_busy
        }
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

/** What was read about the album; its [snapshot] is null when it is no longer in the library. */
private class ReadManagement(val snapshot: AlbumArtworkManagementSnapshot?)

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
