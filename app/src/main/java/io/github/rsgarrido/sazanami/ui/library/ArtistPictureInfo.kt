package io.github.rsgarrido.sazanami.ui.library

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Image
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.outlined.Info
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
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
import io.github.rsgarrido.sazanami.data.ArtistIdentity
import io.github.rsgarrido.sazanami.data.ArtistPictureAssignment
import io.github.rsgarrido.sazanami.online.artistpicturesearch.ArtistPictureAttribution
import io.github.rsgarrido.sazanami.ui.settings.openSettingsUrl
import java.text.DateFormat
import java.util.Date

internal const val ArtistPictureInfoTag = "artist_picture_info"
internal const val ArtistPictureMenuTag = "artist_picture_menu"

/**
 * Where the picture an artist shows comes from. Manual, folder and online pictures are always
 * told apart, and a picture whose online provenance cannot be read says so: it is never presented
 * as one the user chose from their files.
 */
internal sealed class ArtistPictureOrigin {
    data object Manual : ArtistPictureOrigin()
    data object FolderArtwork : ArtistPictureOrigin()
    data class Online(val attribution: ArtistPictureAttribution) : ArtistPictureOrigin()
    data object OnlineUnreadable : ArtistPictureOrigin()
    data object None : ArtistPictureOrigin()

    companion object {
        /**
         * Same precedence as the picture shown: the assignment, then folder artwork. A synthetic
         * picture that this build does not display is still reported, so it can be removed.
         */
        fun of(assignment: ArtistPictureAssignment?, hasFolderArtwork: Boolean): ArtistPictureOrigin {
            if (assignment != null) {
                val provenance = assignment.provenance
                return when {
                    assignment.hasUnreadableProvenance -> OnlineUnreadable
                    provenance != null -> Online(ArtistPictureAttribution.of(provenance))
                    else -> Manual
                }
            }
            return if (hasFolderArtwork) FolderArtwork else None
        }
    }
}

/** Whether Picture info has anything to say for [identity]: it has a picture of its own or folder artwork. */
@Composable
internal fun hasArtistPictureInfo(identity: ArtistIdentity): Boolean {
    val ui = LocalArtistPictureUi.current
    return identity.key in ui.assignments || identity.key in ui.localArtwork
}

/** Picture info: where the artist's picture comes from and, for an online picture, its credits. */
@Composable
internal fun ArtistPictureInfoDialog(identity: ArtistIdentity, onDismiss: () -> Unit) {
    val ui = LocalArtistPictureUi.current
    val origin = ArtistPictureOrigin.of(ui.assignments[identity.key], identity.key in ui.localArtwork)
    val context = LocalContext.current
    AlertDialog(
        onDismissRequest = onDismiss,
        modifier = Modifier.testTag(ArtistPictureInfoTag),
        title = { Text(stringResource(R.string.artist_picture_info_title)) },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                when (origin) {
                    ArtistPictureOrigin.Manual -> Text(stringResource(R.string.artist_picture_info_manual))
                    ArtistPictureOrigin.FolderArtwork -> Text(stringResource(R.string.artist_picture_info_folder))
                    ArtistPictureOrigin.None -> Text(stringResource(R.string.artist_picture_info_none))
                    ArtistPictureOrigin.OnlineUnreadable -> Text(
                        stringResource(R.string.artist_picture_info_unreadable),
                        color = MaterialTheme.colorScheme.error
                    )
                    is ArtistPictureOrigin.Online -> {
                        val attribution = origin.attribution
                        Text(stringResource(if (attribution.isSynthetic) R.string.artist_picture_info_synthetic else R.string.artist_picture_info_online))
                        if (attribution.isSynthetic && !ui.presentsSynthetic) {
                            Text(stringResource(R.string.artist_picture_info_synthetic_hidden))
                        }
                        ArtistPictureCredits(attribution, beforeSaving = false, onOpenLink = { openSettingsUrl(context, it) })
                        attribution.retrievedAtEpochMillis?.let { millis ->
                            val locale = LocalConfiguration.current.locales[0]
                            val date = DateFormat.getDateInstance(DateFormat.MEDIUM, locale).format(Date(millis))
                            Text(
                                stringResource(R.string.artist_picture_info_retrieved, date),
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                    }
                }
            }
        },
        confirmButton = { TextButton(onClick = onDismiss) { Text(stringResource(R.string.common_close)) } }
    )
}

/**
 * The menu the artist page's picture opens: choose from files, find online (only where offered),
 * Picture info, and remove. Each entry acts only when tapped; finding online sends nothing until
 * the user searches.
 */
@Composable
internal fun ArtistPictureMenu(
    expanded: Boolean,
    identity: ArtistIdentity,
    displayName: String,
    onDismiss: () -> Unit,
    onShowInfo: () -> Unit
) {
    val ui = LocalArtistPictureUi.current
    val findOnline = rememberOnlineArtistPictureSearchAction(identity, displayName)
    val hasCustomPicture = identity.key in ui.assignments
    val hasInfo = hasArtistPictureInfo(identity)
    DropdownMenu(expanded = expanded, onDismissRequest = onDismiss, modifier = Modifier.testTag(ArtistPictureMenuTag)) {
        if (identity.supportsCustomPicture) {
            DropdownMenuItem(
                text = {
                    Text(stringResource(if (hasCustomPicture) R.string.library_artist_picture_change else R.string.library_artist_picture_set))
                },
                leadingIcon = { Icon(Icons.Filled.Image, contentDescription = null) },
                onClick = { onDismiss(); ui.onChoosePicture(identity) }
            )
        }
        findOnline?.let { open ->
            DropdownMenuItem(
                text = { Text(stringResource(R.string.artist_picture_find_online)) },
                leadingIcon = { Icon(Icons.Filled.Search, contentDescription = null) },
                onClick = { onDismiss(); open() }
            )
        }
        if (hasInfo) {
            DropdownMenuItem(
                text = { Text(stringResource(R.string.artist_picture_info)) },
                leadingIcon = { Icon(Icons.Outlined.Info, contentDescription = null) },
                onClick = { onDismiss(); onShowInfo() }
            )
        }
        if (identity.supportsCustomPicture && hasCustomPicture) {
            DropdownMenuItem(
                text = { Text(stringResource(R.string.library_artist_picture_remove), color = MaterialTheme.colorScheme.error) },
                leadingIcon = { Icon(Icons.Filled.Delete, contentDescription = null, tint = MaterialTheme.colorScheme.error) },
                onClick = { onDismiss(); ui.onRemovePicture(identity) }
            )
        }
    }
}
