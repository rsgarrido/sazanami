package io.github.rsgarrido.sazanami.ui.library

import android.net.Uri
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.State
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.key
import androidx.compose.runtime.produceState
import androidx.compose.runtime.saveable.Saver
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.res.stringResource
import io.github.rsgarrido.sazanami.R
import io.github.rsgarrido.sazanami.data.AlbumArtworkActionOutcome
import io.github.rsgarrido.sazanami.data.AlbumArtworkManagementSnapshot
import io.github.rsgarrido.sazanami.data.AlbumArtworkOccupant
import io.github.rsgarrido.sazanami.data.AlbumArtworkSide
import io.github.rsgarrido.sazanami.data.AlbumArtworkTarget
import io.github.rsgarrido.sazanami.data.ResolvedAlbumArtworkSides
import io.github.rsgarrido.sazanami.data.Song
import io.github.rsgarrido.sazanami.ui.player.ArtworkViewerDialog
import io.github.rsgarrido.sazanami.ui.player.ArtworkViewerSideContent
import kotlinx.coroutines.CancellationException

/**
 * Album artwork for album pages and the Now Playing viewer: resolving both sides, and managing
 * app-managed artwork. The defaults resolve nothing and manage nothing (previews and tests).
 */
@Immutable
data class AlbumArtworkUiEnvironment(
    /** Changes with every stored album artwork change, so resolved sides are read again. */
    val revision: Int = 0,
    val resolveForSong: (suspend (Song) -> ResolvedAlbumArtworkSides?)? = null,
    val resolveForAlbum: (suspend (String) -> ResolvedAlbumArtworkSides?)? = null,
    val readManagement: (suspend (String) -> AlbumArtworkManagementSnapshot?)? = null,
    /** Saves an image for a side; the occupant is the user's confirmation to replace another album's artwork. */
    val onChange: (AlbumArtworkTarget, AlbumArtworkSide, Uri, AlbumArtworkOccupant?, (AlbumArtworkActionOutcome) -> Unit) -> Unit =
        { _, _, _, _, onComplete -> onComplete(AlbumArtworkActionOutcome.FAILED) },
    val onRemove: (AlbumArtworkTarget, AlbumArtworkSide, (AlbumArtworkActionOutcome) -> Unit) -> Unit =
        { _, _, onComplete -> onComplete(AlbumArtworkActionOutcome.FAILED) }
) {
    val canManage: Boolean get() = readManagement != null
}

val LocalAlbumArtworkUi = compositionLocalOf { AlbumArtworkUiEnvironment() }

/** One request to the system photo picker: the album side the chosen image is for. */
internal data class AlbumArtworkPickRequest(val target: AlbumArtworkTarget, val side: AlbumArtworkSide) {
    companion object {
        /** Survives configuration changes and process recreation while the picker is open. */
        val StateSaver: Saver<AlbumArtworkPickRequest?, List<String>> = Saver(
            save = { request -> request?.let { listOf(it.target.albumKey, it.target.ownerKey, it.side.name) } ?: emptyList() },
            restore = { saved ->
                if (saved.size != 3) null else {
                    val side = AlbumArtworkSide.entries.firstOrNull { it.name == saved[2] }
                    side?.let { AlbumArtworkPickRequest(AlbumArtworkTarget(saved[0], saved[1]), it) }
                }
            }
        )
    }
}

/** What a photo picker result means for album artwork management. */
internal sealed interface AlbumArtworkPickResult {
    /** The picker was closed without a choice: nothing changes. */
    data object Cancelled : AlbumArtworkPickResult

    /** The result no longer belongs to the album being managed: nothing changes. */
    data object Stale : AlbumArtworkPickResult

    /** An image for [request]'s side, to preview before it is saved. */
    data class Chosen(val request: AlbumArtworkPickRequest, val uri: Uri) : AlbumArtworkPickResult
}

/**
 * Interprets a photo picker result against the pick that was awaited ([pending]) and the album as
 * it is now ([current], null while it is unknown or no longer in the library). A result is used
 * only for the album side it was requested for, and only while that album is still the same one
 * (the same artwork owner key); anything else is stale and ignored.
 */
internal fun resolveAlbumArtworkPick(
    pending: AlbumArtworkPickRequest?,
    uri: Uri?,
    current: AlbumArtworkTarget?
): AlbumArtworkPickResult = when {
    uri == null -> AlbumArtworkPickResult.Cancelled
    pending == null || current == null || current.ownerKey != pending.target.ownerKey -> AlbumArtworkPickResult.Stale
    else -> AlbumArtworkPickResult.Chosen(pending, uri)
}

/**
 * A chosen image waiting for the user's decision to replace another album's saved artwork
 * ([occupant]) in the same place. Survives configuration changes and process recreation.
 */
internal data class AlbumArtworkReplacementConfirmation(
    val chosen: AlbumArtworkPickResult.Chosen,
    val occupant: AlbumArtworkOccupant
) {
    companion object {
        val StateSaver: Saver<AlbumArtworkReplacementConfirmation?, List<String>> = Saver(
            save = { confirmation ->
                confirmation?.let { (chosen, occupant) ->
                    listOf(
                        chosen.request.target.albumKey, chosen.request.target.ownerKey, chosen.request.side.name,
                        chosen.uri.toString(), occupant.albumKey, occupant.side.name, occupant.assetReference,
                        occupant.updatedAt.toString(), occupant.restoreEpoch,
                        occupant.previousTitle.orEmpty(), occupant.previousArtist.orEmpty()
                    )
                } ?: emptyList()
            },
            restore = { saved -> restore(saved) }
        )

        /** Null for anything but a complete, well-formed record: a lost decision is asked again. */
        internal fun restore(saved: List<String>): AlbumArtworkReplacementConfirmation? {
            if (saved.size != 11) return null
            val side = AlbumArtworkSide.entries.firstOrNull { it.name == saved[2] } ?: return null
            val occupantSide = AlbumArtworkSide.entries.firstOrNull { it.name == saved[5] } ?: return null
            val updatedAt = saved[7].toLongOrNull() ?: return null
            if (occupantSide != side || saved[4] != saved[1] || saved[6].isBlank()) return null
            return AlbumArtworkReplacementConfirmation(
                AlbumArtworkPickResult.Chosen(
                    AlbumArtworkPickRequest(AlbumArtworkTarget(saved[0], saved[1]), side),
                    Uri.parse(saved[3])
                ),
                AlbumArtworkOccupant(
                    albumKey = saved[4],
                    side = occupantSide,
                    assetReference = saved[6],
                    updatedAt = updatedAt,
                    restoreEpoch = saved[8],
                    previousTitle = saved[9].ifEmpty { null },
                    previousArtist = saved[10].ifEmpty { null }
                )
            )
        }
    }
}

/**
 * What saving [chosen] needs now: the occupant of its side in [snapshot] (another album's saved
 * artwork, which saving would delete) to be confirmed first, or nothing (null).
 */
internal fun albumArtworkReplacementConfirmationFor(
    chosen: AlbumArtworkPickResult.Chosen,
    snapshot: AlbumArtworkManagementSnapshot?
): AlbumArtworkReplacementConfirmation? =
    snapshot?.takeIf { it.target.ownerKey == chosen.request.target.ownerKey }
        ?.side(chosen.request.side)?.occupant
        ?.takeIf { it.albumKey == chosen.request.target.ownerKey && it.side == chosen.request.side }
        ?.let { AlbumArtworkReplacementConfirmation(chosen, it) }

/** The message for the outcome of a save ([removing] false) or removal of [side]. */
internal fun albumArtworkOutcomeMessage(
    outcome: AlbumArtworkActionOutcome,
    side: AlbumArtworkSide,
    removing: Boolean
): Int = when (outcome) {
    AlbumArtworkActionOutcome.SAVED ->
        if (side == AlbumArtworkSide.FRONT) R.string.album_artwork_saved_front else R.string.album_artwork_saved_back
    AlbumArtworkActionOutcome.REMOVED ->
        if (side == AlbumArtworkSide.FRONT) R.string.album_artwork_removed_front else R.string.album_artwork_removed_back
    AlbumArtworkActionOutcome.NOTHING_TO_REMOVE -> R.string.album_artwork_nothing_to_remove
    AlbumArtworkActionOutcome.ALBUM_CHANGED -> R.string.album_artwork_album_changed
    AlbumArtworkActionOutcome.SUPERSEDED -> R.string.album_artwork_superseded
    AlbumArtworkActionOutcome.CHANGED_CONCURRENTLY -> R.string.album_artwork_changed_elsewhere
    AlbumArtworkActionOutcome.BACKUP_RESTORED -> R.string.album_artwork_backup_restored
    AlbumArtworkActionOutcome.CONFIRMATION_REQUIRED -> R.string.album_artwork_occupied_unconfirmed
    AlbumArtworkActionOutcome.FAILED -> if (removing) R.string.album_artwork_remove_failed else R.string.album_artwork_save_failed
}

/** Resolves an album's sides with [resolve], or null on failure (never hiding a cancellation). */
internal suspend fun <K> resolveAlbumArtworkSides(
    resolve: (suspend (K) -> ResolvedAlbumArtworkSides?)?,
    key: K
): ResolvedAlbumArtworkSides? {
    if (resolve == null) return null
    return try {
        resolve(key)
    } catch (cancelled: CancellationException) {
        throw cancelled
    } catch (_: Exception) {
        null
    }
}

/**
 * The back cover of the album that [song] belongs to, for the Now Playing viewer: loading at
 * first, then available or missing. Read again when album artwork changes. Null when this
 * environment cannot resolve sides (the viewer then shows the front artwork only).
 */
@Composable
internal fun rememberNowPlayingBackArtwork(opening: Any, song: Song): State<ArtworkViewerSideContent>? {
    val ui = LocalAlbumArtworkUi.current
    val resolve = ui.resolveForSong ?: return null
    return produceState<ArtworkViewerSideContent>(ArtworkViewerSideContent.Loading, opening, ui.revision) {
        value = ArtworkViewerSideContent.of(resolveAlbumArtworkSides(resolve, song)?.back?.uri)
    }
}

/** One opening of an album's artwork viewer; referential identity isolates every opening. */
internal class AlbumArtworkViewerOpening(val initialSide: AlbumArtworkSide = AlbumArtworkSide.FRONT)

/**
 * Both sides of an album in the shared artwork viewer. The front the page shows appears at once;
 * both sides are then resolved on their own chains (and again after any album artwork change),
 * and a side the album lacks is shown as missing.
 */
@Composable
internal fun AlbumArtworkViewer(
    album: LibraryAlbumGroup,
    opening: AlbumArtworkViewerOpening,
    onDismiss: () -> Unit,
    onSideChange: (AlbumArtworkSide) -> Unit = {}
) {
    val ui = LocalAlbumArtworkUi.current
    val resources = LocalResources.current
    val shownFront = album.songs.firstOrNull()?.displayArtworkUri
    val resolved = produceState<ResolvedAlbumArtworkSides?>(null, opening, album.key, ui.revision) {
        value = resolveAlbumArtworkSides(ui.resolveForAlbum, album.key)
    }.value
    // Without a resolver nothing more can be known: the front shown, and no back cover.
    val settled = resolved != null || ui.resolveForAlbum == null
    val front = when {
        resolved != null -> ArtworkViewerSideContent.of(resolved.front?.uri)
        shownFront != null -> ArtworkViewerSideContent.Available(shownFront)
        settled -> ArtworkViewerSideContent.Missing
        else -> ArtworkViewerSideContent.Loading
    }
    val back = when {
        resolved != null -> ArtworkViewerSideContent.of(resolved.back?.uri)
        settled -> ArtworkViewerSideContent.Missing
        else -> ArtworkViewerSideContent.Loading
    }
    val title = album.localizedTitle(resources)
    key(opening) {
        ArtworkViewerDialog(
            opening = opening,
            front = front,
            back = back,
            frontDescription = stringResource(R.string.library_album_art_for, title),
            backDescription = stringResource(R.string.artwork_viewer_back_cover_for, title),
            onDismiss = onDismiss,
            initialSide = opening.initialSide,
            onSideChange = onSideChange,
            // The viewer always draws its dark scrim over the page: light status icons.
            useLightStatusIcons = true
        )
    }
}
