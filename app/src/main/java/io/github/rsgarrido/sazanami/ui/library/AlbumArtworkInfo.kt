package io.github.rsgarrido.sazanami.ui.library

import androidx.annotation.StringRes
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.OpenInNew
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import io.github.rsgarrido.sazanami.R
import io.github.rsgarrido.sazanami.data.AlbumArtworkManagedSide
import io.github.rsgarrido.sazanami.data.AlbumArtworkOrigin
import io.github.rsgarrido.sazanami.data.AlbumArtworkSide
import io.github.rsgarrido.sazanami.data.SavedAlbumArtworkProvenance
import io.github.rsgarrido.sazanami.ui.settings.SettingsLinks
import io.github.rsgarrido.sazanami.ui.settings.openSettingsUrl
import java.text.DateFormat
import java.util.Date

internal const val AlbumArtworkInfoTag = "album_artwork_info"

/**
 * The label of where [side]'s artwork comes from. Artwork saved from an online source, synthetic
 * or real, is never presented as an image the user chose from their files, even when what was
 * recorded about it cannot be read.
 */
@StringRes
internal fun albumArtworkSideSourceLabel(side: AlbumArtworkManagedSide): Int = when {
    side.shown?.origin != AlbumArtworkOrigin.APP_MANAGED -> albumArtworkSourceLabel(side.shown?.origin)
    side.provenance?.isSynthetic == true -> R.string.album_artwork_source_synthetic
    side.isFromOnlineSource -> R.string.album_artwork_source_online
    else -> albumArtworkSourceLabel(AlbumArtworkOrigin.APP_MANAGED)
}

/** The name of an image type as the Cover Art Archive reports it, or null for one not known here. */
@StringRes
internal fun albumArtworkTypeRes(type: String): Int? = when (type) {
    "Front" -> R.string.album_artwork_type_front
    "Back" -> R.string.album_artwork_type_back
    "Booklet" -> R.string.album_artwork_type_booklet
    "Medium" -> R.string.album_artwork_type_medium
    "Tray" -> R.string.album_artwork_type_tray
    "Obi" -> R.string.album_artwork_type_obi
    "Spine" -> R.string.album_artwork_type_spine
    "Track" -> R.string.album_artwork_type_track
    "Liner" -> R.string.album_artwork_type_liner
    "Sticker" -> R.string.album_artwork_type_sticker
    "Poster" -> R.string.album_artwork_type_poster
    "Watermark" -> R.string.album_artwork_type_watermark
    "Raw/Unedited" -> R.string.album_artwork_type_raw
    "Matrix/Runout" -> R.string.album_artwork_type_matrix
    "Top" -> R.string.album_artwork_type_top
    "Bottom" -> R.string.album_artwork_type_bottom
    "Panel" -> R.string.album_artwork_type_panel
    "Other" -> R.string.album_artwork_type_other
    else -> null
}

/** Every reported type, in the order given; says so when none was reported. */
@Composable
internal fun albumArtworkTypesText(types: List<String>): String {
    if (types.isEmpty()) return stringResource(R.string.album_artwork_info_types_none)
    val names = types.map { type -> albumArtworkTypeRes(type)?.let { stringResource(it) } ?: type }
    return stringResource(R.string.album_artwork_info_types, names.joinToString(", "))
}

/** "JPEG" for `image/jpeg`: the format's own name, the same in every language. */
internal fun albumArtworkFormatName(mediaType: String): String = when (mediaType) {
    "image/jpeg" -> "JPEG"
    "image/png" -> "PNG"
    "image/webp" -> "WebP"
    else -> mediaType
}

/**
 * Artwork info: what was recorded when the image was saved from an online source. Everything
 * comes from local storage, so it works offline and with online features turned off. It never
 * states an author or a license, because none is known, and says that the community's acceptance
 * is not a permission. Synthetic artwork is marked as such and has no links.
 */
@Composable
internal fun AlbumArtworkInfoDialog(managed: AlbumArtworkManagedSide, onDismiss: () -> Unit) {
    val context = LocalContext.current
    AlbumArtworkInfoDialog(
        side = managed.side,
        provenance = managed.provenance,
        onOpenLink = { url -> openSettingsUrl(context, url) },
        onDismiss = onDismiss
    )
}

/** [provenance] is null when what was recorded cannot be read. */
@Composable
internal fun AlbumArtworkInfoDialog(
    side: AlbumArtworkSide,
    provenance: SavedAlbumArtworkProvenance?,
    onOpenLink: (String) -> Unit,
    onDismiss: () -> Unit
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        modifier = Modifier.testTag(AlbumArtworkInfoTag),
        title = { Text(stringResource(R.string.album_artwork_info)) },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                if (provenance == null) {
                    Text(stringResource(R.string.album_artwork_info_unreadable), color = MaterialTheme.colorScheme.error)
                } else {
                    AlbumArtworkInfoContent(side, provenance, onOpenLink)
                }
            }
        },
        confirmButton = { TextButton(onClick = onDismiss) { Text(stringResource(R.string.common_close)) } }
    )
}

@Composable
private fun AlbumArtworkInfoContent(side: AlbumArtworkSide, provenance: SavedAlbumArtworkProvenance, onOpenLink: (String) -> Unit) {
    val note: @Composable (String) -> Unit = {
        Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
    if (provenance.isSynthetic) {
        Text(stringResource(R.string.album_artwork_info_synthetic), color = MaterialTheme.colorScheme.error)
    } else {
        Text(stringResource(R.string.album_artwork_info_online))
    }
    val sideName = stringResource(
        if (side == AlbumArtworkSide.FRONT) R.string.album_artwork_side_front_title else R.string.album_artwork_side_back_title
    )
    Text(stringResource(R.string.album_artwork_info_saved_as, sideName))
    Text(albumArtworkTypesText(provenance.reportedTypes))
    provenance.comment?.let { Text(stringResource(R.string.album_artwork_info_comment, it)) }
    Text(
        stringResource(
            R.string.album_artwork_info_downloaded,
            albumArtworkFormatName(provenance.retrievedMediaType),
            provenance.retrievedWidth,
            provenance.retrievedHeight
        )
    )
    val locale = LocalConfiguration.current.locales[0]
    val acquired = DateFormat.getDateInstance(DateFormat.MEDIUM, locale).format(Date(provenance.acquiredAtEpochMillis))
    Text(stringResource(R.string.album_artwork_info_acquired, acquired))
    note(stringResource(R.string.album_artwork_info_copy_note))
    // A made-up image was accepted by nobody.
    if (provenance.communityApproved && !provenance.isSynthetic) note(stringResource(R.string.album_artwork_info_approved))
    note(stringResource(R.string.album_artwork_info_rights))
    note(stringResource(R.string.album_artwork_info_release, provenance.musicBrainzReleaseId))
    note(stringResource(R.string.album_artwork_info_image, provenance.imageId))
    provenance.catalogReference?.let { reference ->
        InfoLink(R.string.album_artwork_info_open_release) { onOpenLink(SettingsLinks.albumArtworkRelease(reference)) }
        InfoLink(R.string.album_artwork_info_open_artwork) { onOpenLink(SettingsLinks.albumArtworkReleaseImages(reference)) }
    }
}

@Composable
private fun InfoLink(@StringRes labelRes: Int, onClick: () -> Unit) {
    TextButton(onClick = onClick) {
        Text(stringResource(labelRes), modifier = Modifier.weight(1f, fill = false))
        Spacer(Modifier.width(6.dp))
        Icon(Icons.AutoMirrored.Filled.OpenInNew, contentDescription = null, modifier = Modifier.size(18.dp))
    }
}
