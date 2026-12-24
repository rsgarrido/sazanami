package io.github.rsgarrido.sazanami.ui.library

import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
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
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Image
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.outlined.Info
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.Saver
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.paneTitle
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import coil.compose.AsyncImage
import io.github.rsgarrido.sazanami.R
import io.github.rsgarrido.sazanami.data.AlbumArtworkActionOutcome
import io.github.rsgarrido.sazanami.data.AlbumArtworkManagedSide
import io.github.rsgarrido.sazanami.data.AlbumArtworkManagementSnapshot
import io.github.rsgarrido.sazanami.data.AlbumArtworkOccupant
import io.github.rsgarrido.sazanami.data.AlbumArtworkOrigin
import io.github.rsgarrido.sazanami.data.AlbumArtworkSide
import io.github.rsgarrido.sazanami.data.AlbumArtworkTarget
import io.github.rsgarrido.sazanami.ui.AppShellIcons
import io.github.rsgarrido.sazanami.ui.lyrics.OnlineLyricsSearchLayout
import io.github.rsgarrido.sazanami.ui.lyrics.onlineLyricsSearchLayout
import kotlinx.coroutines.launch

internal const val AlbumArtworkManagementTag = "album_artwork_management"
internal const val AlbumArtworkManagementStatusTag = "album_artwork_management_status"
internal const val AlbumArtworkPreviewTag = "album_artwork_preview"
internal const val AlbumArtworkPreviewSaveTag = "album_artwork_preview_save"
internal const val AlbumArtworkPreviewEmbedTag = "album_artwork_preview_embed"
internal const val AlbumArtworkRemoveConfirmationTag = "album_artwork_remove_confirmation"
internal const val AlbumArtworkReplaceOccupantTag = "album_artwork_replace_occupant"
internal const val AlbumArtworkReplaceOccupantConfirmTag = "album_artwork_replace_occupant_confirm"

internal fun albumArtworkSideCardTag(side: AlbumArtworkSide) = "album_artwork_side_${side.name.lowercase()}"
internal fun albumArtworkChooseTag(side: AlbumArtworkSide) = "album_artwork_choose_${side.name.lowercase()}"
internal fun albumArtworkRemoveTag(side: AlbumArtworkSide) = "album_artwork_remove_${side.name.lowercase()}"
internal fun albumArtworkFindOnlineTag(side: AlbumArtworkSide) = "album_artwork_find_online_${side.name.lowercase()}"
internal fun albumArtworkInfoButtonTag(side: AlbumArtworkSide) = "album_artwork_info_button_${side.name.lowercase()}"
internal fun albumArtworkSourceTag(side: AlbumArtworkSide) = "album_artwork_source_${side.name.lowercase()}"

/** The label of where a side's artwork comes from; app-managed artwork is never called a file's. */
internal fun albumArtworkSourceLabel(origin: AlbumArtworkOrigin?): Int = when (origin) {
    AlbumArtworkOrigin.APP_MANAGED -> R.string.album_artwork_source_managed
    AlbumArtworkOrigin.EMBEDDED -> R.string.album_artwork_source_embedded
    AlbumArtworkOrigin.FOLDER -> R.string.album_artwork_source_folder
    null -> R.string.album_artwork_source_none
}

/** What one side's management action is doing; at most one at a time per side. */
internal enum class AlbumArtworkSideActivity { SAVING, REMOVING }

/**
 * Album artwork management for one album, from its page: choose, preview, replace and remove the
 * app-managed front and back artwork independently. The picker result is used only for the side
 * and album it was requested for. Saving, replacing and removing never write to music files or
 * folder images; embedding a chosen image in music files is a separate choice, which only opens
 * its own review ([LocalAlbumArtworkEmbeddingDialogHost]) and changes nothing that is saved.
 *
 * Stateful host: reads the album's sides from [LocalAlbumArtworkUi] (again after every album
 * artwork change and every completed action) and owns the photo picker and confirmations. Online
 * search is offered only where [rememberOnlineAlbumArtworkSearchAction] allows it, and is shown on
 * top of this dialog.
 */
@Composable
internal fun AlbumArtworkManagementDialog(
    album: LibraryAlbumGroup,
    onDismiss: () -> Unit,
    onViewSide: (AlbumArtworkSide) -> Unit
) {
    val ui = LocalAlbumArtworkUi.current
    val scope = rememberCoroutineScope()
    var reloads by remember { mutableIntStateOf(0) }
    val loaded = produceState<AlbumArtworkManagementLoad>(AlbumArtworkManagementLoad.Loading, album.key, ui.revision, reloads) {
        val read = ui.readManagement
        value = if (read == null) AlbumArtworkManagementLoad.Unavailable else {
            runCatchingNonCancellation { read(album.key) }
                ?.let(AlbumArtworkManagementLoad::Ready)
                ?: AlbumArtworkManagementLoad.Unavailable
        }
    }.value
    val snapshot = (loaded as? AlbumArtworkManagementLoad.Ready)?.snapshot
    val activity = remember { mutableStateMapOf<AlbumArtworkSide, AlbumArtworkSideActivity>() }
    var message by rememberSaveable { mutableStateOf<Int?>(null) }
    var pendingPick by rememberSaveable(stateSaver = AlbumArtworkPickRequest.StateSaver) { mutableStateOf<AlbumArtworkPickRequest?>(null) }
    var preview by rememberSaveable(stateSaver = AlbumArtworkPreviewSaver) { mutableStateOf<AlbumArtworkPickResult.Chosen?>(null) }
    var confirmingRemoval by rememberSaveable { mutableStateOf<AlbumArtworkSide?>(null) }
    var showingInfo by rememberSaveable { mutableStateOf<AlbumArtworkSide?>(null) }
    val openOnlineSearch = rememberOnlineAlbumArtworkSearchAction()
    val embedding = LocalDeviceArtworkEmbedding.current?.embedding
    var confirmingReplacement by rememberSaveable(stateSaver = AlbumArtworkReplacementConfirmation.StateSaver) {
        mutableStateOf<AlbumArtworkReplacementConfirmation?>(null)
    }

    val picker = rememberLauncherForActivityResult(ActivityResultContracts.PickVisualMedia()) { uri ->
        // A result can arrive before the album is read again (after the app was recreated while
        // the picker was open): it is then previewed, and checked against the album on saving.
        val current = snapshot?.target ?: pendingPick?.target?.takeIf { loaded == AlbumArtworkManagementLoad.Loading }
        val result = resolveAlbumArtworkPick(pendingPick, uri, current)
        pendingPick = null
        when (result) {
            AlbumArtworkPickResult.Cancelled -> Unit
            AlbumArtworkPickResult.Stale -> message = R.string.album_artwork_pick_stale
            is AlbumArtworkPickResult.Chosen -> preview = result
        }
    }

    fun finish(side: AlbumArtworkSide, removing: Boolean): (AlbumArtworkActionOutcome) -> Unit = { outcome ->
        scope.launch {
            activity.remove(side)
            message = albumArtworkOutcomeMessage(outcome, side, removing)
            reloads++
        }
    }

    fun save(chosen: AlbumArtworkPickResult.Chosen, confirmedOccupant: AlbumArtworkOccupant?) {
        val side = chosen.request.side
        activity[side] = AlbumArtworkSideActivity.SAVING
        message = null
        ui.onChange(chosen.request.target, side, chosen.uri, confirmedOccupant, finish(side, removing = false))
    }

    val actions = AlbumArtworkManagementActions(
        onChoose = { side ->
            val target = snapshot?.target
            if (target != null && side !in activity) {
                message = null
                pendingPick = AlbumArtworkPickRequest(target, side)
                picker.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly))
            }
        },
        onRemove = { side -> if (side !in activity) confirmingRemoval = side },
        onView = onViewSide,
        onClose = onDismiss,
        onFindOnline = openOnlineSearch?.let { open ->
            { side: AlbumArtworkSide ->
                val identity = snapshot?.identity
                if (identity != null && side !in activity) {
                    message = null
                    open(identity, side)
                }
            }
        },
        onShowInfo = { side -> showingInfo = side }
    )

    val configuration = LocalConfiguration.current
    val layout = onlineLyricsSearchLayout(
        configuration.screenWidthDp.toFloat(),
        configuration.screenHeightDp.toFloat(),
        LocalDensity.current.fontScale
    )
    val albumTitle = album.localizedTitle(LocalResources.current)
    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(usePlatformDefaultWidth = false, decorFitsSystemWindows = false)
    ) {
        AlbumArtworkManagementSurface(layout) {
            AlbumArtworkManagementContent(
                albumTitle = albumTitle,
                loaded = loaded,
                activity = activity,
                message = message,
                sideBySide = layout != OnlineLyricsSearchLayout.COMPACT,
                actions = actions
            )
        }
    }

    OnlineAlbumArtworkSearchDialogHost(
        ownerKey = snapshot?.target?.ownerKey,
        albumTitle = albumTitle,
        albumArtist = album.artistText
    )

    showingInfo?.let { side ->
        snapshot?.side(side)?.takeIf { it.isFromOnlineSource }?.let { managed ->
            AlbumArtworkInfoDialog(managed, onDismiss = { showingInfo = null })
        }
    }

    preview?.let { chosen ->
        AlbumArtworkPreviewDialog(
            side = chosen.request.side,
            uri = chosen.uri,
            onSave = {
                preview = null
                // The album may have changed while the preview was open: never save it elsewhere.
                // (The controller checks again when it commits.)
                when (val result = resolveAlbumArtworkPick(chosen.request, chosen.uri, snapshot?.target)) {
                    is AlbumArtworkPickResult.Chosen -> {
                        // Another album's saved artwork in this place is never replaced silently.
                        val confirmation = albumArtworkReplacementConfirmationFor(result, snapshot)
                        if (confirmation != null) confirmingReplacement = confirmation else save(result, confirmedOccupant = null)
                    }
                    else -> message = R.string.album_artwork_pick_stale
                }
            },
            onEmbed = embedding?.let { device ->
                {
                    preview = null
                    val identity = snapshot?.identity
                    val result = resolveAlbumArtworkPick(chosen.request, chosen.uri, snapshot?.target)
                    message = when {
                        result !is AlbumArtworkPickResult.Chosen || identity == null -> R.string.album_artwork_pick_stale
                        device.open(identity, result.request.side, result.uri) -> null
                        else -> R.string.online_album_artwork_embed_problem_busy
                    }
                }
            },
            onCancel = { preview = null }
        )
    }

    confirmingReplacement?.let { confirmation ->
        AlbumArtworkReplaceOccupantDialog(
            occupant = confirmation.occupant,
            onConfirm = {
                confirmingReplacement = null
                when (val result = resolveAlbumArtworkPick(confirmation.chosen.request, confirmation.chosen.uri, snapshot?.target)) {
                    // Authorizes exactly the artwork shown; the controller refuses any other.
                    is AlbumArtworkPickResult.Chosen -> save(result, confirmation.occupant)
                    else -> message = R.string.album_artwork_pick_stale
                }
            },
            // Nothing was imported or written: the other album's artwork stays as it is.
            onCancel = { confirmingReplacement = null }
        )
    }

    confirmingRemoval?.let { side ->
        val managedSide = snapshot?.side(side)
        AlbumArtworkRemoveDialog(
            side = side,
            underlying = managedSide?.underlying?.origin,
            onConfirm = {
                confirmingRemoval = null
                val target = snapshot?.target
                if (target == null) {
                    message = R.string.album_artwork_album_changed
                } else {
                    activity[side] = AlbumArtworkSideActivity.REMOVING
                    message = null
                    ui.onRemove(target, side, finish(side, removing = true))
                }
            },
            onCancel = { confirmingRemoval = null }
        )
    }

    LocalAlbumArtworkEmbeddingDialogHost()
}

internal sealed interface AlbumArtworkManagementLoad {
    data object Loading : AlbumArtworkManagementLoad
    data class Ready(val snapshot: AlbumArtworkManagementSnapshot) : AlbumArtworkManagementLoad
    data object Unavailable : AlbumArtworkManagementLoad
}

internal class AlbumArtworkManagementActions(
    val onChoose: (AlbumArtworkSide) -> Unit,
    val onRemove: (AlbumArtworkSide) -> Unit,
    val onView: (AlbumArtworkSide) -> Unit,
    val onClose: () -> Unit,
    /** Opens online artwork search for a side; null where it is not offered. */
    val onFindOnline: ((AlbumArtworkSide) -> Unit)? = null,
    /** Shows where a side's artwork saved from an online source came from. */
    val onShowInfo: (AlbumArtworkSide) -> Unit = {}
)

/** Keeps a chosen image's preview open across configuration changes and process recreation. */
private val AlbumArtworkPreviewSaver = Saver<AlbumArtworkPickResult.Chosen?, List<String>>(
    save = { chosen ->
        chosen?.let {
            listOf(it.request.target.albumKey, it.request.target.ownerKey, it.request.side.name, it.uri.toString())
        } ?: emptyList()
    },
    restore = { saved ->
        val side = AlbumArtworkSide.entries.firstOrNull { it.name == saved.getOrNull(2) }
        if (saved.size != 4 || side == null) null else AlbumArtworkPickResult.Chosen(
            AlbumArtworkPickRequest(AlbumArtworkTarget(saved[0], saved[1]), side),
            Uri.parse(saved[3])
        )
    }
)

private suspend fun <T> runCatchingNonCancellation(block: suspend () -> T): T? = try {
    block()
} catch (cancelled: kotlinx.coroutines.CancellationException) {
    throw cancelled
} catch (_: Exception) {
    null
}

@Composable
private fun AlbumArtworkManagementSurface(layout: OnlineLyricsSearchLayout, content: @Composable () -> Unit) {
    val title = stringResource(R.string.album_artwork_manage_title)
    Box(Modifier.fillMaxSize().windowInsetsPadding(WindowInsets.safeDrawing), contentAlignment = Alignment.Center) {
        val surfaceModifier = when (layout) {
            OnlineLyricsSearchLayout.COMPACT -> Modifier.fillMaxSize()
            OnlineLyricsSearchLayout.MEDIUM -> Modifier.widthIn(max = 720.dp).fillMaxWidth().fillMaxHeight().padding(vertical = 16.dp)
            OnlineLyricsSearchLayout.EXPANDED -> Modifier.widthIn(max = 960.dp).fillMaxWidth(0.9f).fillMaxHeight(0.9f)
        }
        Surface(
            modifier = surfaceModifier.testTag(AlbumArtworkManagementTag).semantics { paneTitle = title },
            shape = if (layout == OnlineLyricsSearchLayout.COMPACT) RoundedCornerShape(0.dp) else RoundedCornerShape(28.dp),
            color = MaterialTheme.colorScheme.surface,
            tonalElevation = 2.dp
        ) { content() }
    }
}

/** Stateless: everything shown comes from the parameters, and every action goes through [actions]. */
@Composable
internal fun AlbumArtworkManagementContent(
    albumTitle: String,
    loaded: AlbumArtworkManagementLoad,
    activity: Map<AlbumArtworkSide, AlbumArtworkSideActivity>,
    message: Int?,
    sideBySide: Boolean,
    actions: AlbumArtworkManagementActions
) {
    Column(Modifier.fillMaxSize()) {
        Row(
            Modifier.fillMaxWidth().padding(start = 20.dp, end = 8.dp, top = 8.dp, bottom = 8.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Column(Modifier.weight(1f)) {
                Text(
                    stringResource(R.string.album_artwork_manage_title),
                    style = MaterialTheme.typography.titleLarge,
                    modifier = Modifier.semantics { heading() }
                )
                Text(
                    albumTitle,
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
            IconButton(onClick = actions.onClose) {
                Icon(Icons.Filled.Close, contentDescription = stringResource(R.string.album_artwork_manage_close))
            }
        }
        HorizontalDivider()
        Column(
            Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(20.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp)
        ) {
            Text(
                stringResource(R.string.album_artwork_manage_notice),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
            message?.let { res ->
                Text(
                    stringResource(res),
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.primary,
                    modifier = Modifier.testTag(AlbumArtworkManagementStatusTag).semantics { liveRegion = LiveRegionMode.Polite }
                )
            }
            when (loaded) {
                AlbumArtworkManagementLoad.Loading -> Row(verticalAlignment = Alignment.CenterVertically) {
                    CircularProgressIndicator(Modifier.size(20.dp), strokeWidth = 2.dp)
                    Spacer(Modifier.width(12.dp))
                    Text(stringResource(R.string.album_artwork_loading), style = MaterialTheme.typography.bodyMedium)
                }
                AlbumArtworkManagementLoad.Unavailable -> Text(
                    stringResource(R.string.album_artwork_unavailable),
                    style = MaterialTheme.typography.bodyLarge,
                    modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite }
                )
                is AlbumArtworkManagementLoad.Ready -> {
                    val card: @Composable (AlbumArtworkSide, Modifier) -> Unit = { side, modifier ->
                        AlbumArtworkSideCard(albumTitle, loaded.snapshot.side(side), activity[side], actions, modifier)
                    }
                    if (sideBySide) {
                        Row(horizontalArrangement = Arrangement.spacedBy(16.dp)) {
                            AlbumArtworkSide.entries.forEach { side -> card(side, Modifier.weight(1f)) }
                        }
                    } else {
                        AlbumArtworkSide.entries.forEach { side -> card(side, Modifier.fillMaxWidth()) }
                    }
                }
            }
        }
    }
}

@Composable
private fun AlbumArtworkSideCard(
    albumTitle: String,
    state: AlbumArtworkManagedSide,
    activity: AlbumArtworkSideActivity?,
    actions: AlbumArtworkManagementActions,
    modifier: Modifier
) {
    val side = state.side
    val isFront = side == AlbumArtworkSide.FRONT
    val shownUri = state.shown?.uri
    Surface(
        modifier = modifier.testTag(albumArtworkSideCardTag(side)),
        shape = RoundedCornerShape(20.dp),
        color = MaterialTheme.colorScheme.surfaceContainerLow
    ) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Text(
                stringResource(if (isFront) R.string.album_artwork_side_front_title else R.string.album_artwork_side_back_title),
                style = MaterialTheme.typography.titleMedium,
                modifier = Modifier.semantics { heading() }
            )
            val viewLabel = stringResource(if (isFront) R.string.album_artwork_view_front else R.string.album_artwork_view_back)
            Box(
                Modifier.widthIn(max = 320.dp).fillMaxWidth().align(Alignment.CenterHorizontally).aspectRatio(1f)
                    .clip(RoundedCornerShape(16.dp))
                    .background(MaterialTheme.colorScheme.surfaceContainerHighest)
                    .clickable(onClickLabel = viewLabel, role = Role.Button) { actions.onView(side) },
                contentAlignment = Alignment.Center
            ) {
                Icon(
                    AppShellIcons.AlbumStack,
                    contentDescription = null,
                    modifier = Modifier.size(48.dp),
                    tint = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.62f)
                )
                if (shownUri != null) {
                    AsyncImage(
                        model = shownUri,
                        contentDescription = if (isFront) {
                            stringResource(R.string.library_album_art_for, albumTitle)
                        } else {
                            stringResource(R.string.artwork_viewer_back_cover_for, albumTitle)
                        },
                        // The whole image, uncropped, as the viewer shows it.
                        contentScale = ContentScale.Fit,
                        modifier = Modifier.fillMaxSize()
                    )
                } else {
                    Text(
                        stringResource(if (isFront) R.string.artwork_viewer_no_front_cover else R.string.artwork_viewer_no_back_cover),
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.align(Alignment.BottomCenter).padding(12.dp)
                    )
                }
            }
            Text(
                stringResource(R.string.album_artwork_source_label, stringResource(albumArtworkSideSourceLabel(state))),
                style = MaterialTheme.typography.bodyMedium,
                modifier = Modifier.testTag(albumArtworkSourceTag(side))
            )
            if (state.isCarriedOver) {
                Text(
                    stringResource(R.string.album_artwork_carried_over),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
            if (state.isSyntheticHidden) {
                Text(
                    stringResource(R.string.album_artwork_synthetic_hidden),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.error
                )
            }
            if (state.isManagedArtworkUnreadable) {
                Text(
                    stringResource(R.string.album_artwork_managed_unreadable),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.error
                )
            }
            if (state.hasManagedArtwork) {
                val underlying = state.underlying?.origin
                Text(
                    if (underlying != null) {
                        stringResource(R.string.album_artwork_reveals, stringResource(albumArtworkSourceLabel(underlying)))
                    } else {
                        stringResource(if (isFront) R.string.album_artwork_reveals_none_front else R.string.album_artwork_reveals_none_back)
                    },
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
            if (activity != null) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite }
                ) {
                    CircularProgressIndicator(Modifier.size(20.dp), strokeWidth = 2.dp)
                    Spacer(Modifier.width(12.dp))
                    Text(
                        stringResource(if (activity == AlbumArtworkSideActivity.SAVING) R.string.album_artwork_saving else R.string.album_artwork_removing),
                        style = MaterialTheme.typography.bodyMedium
                    )
                }
            }
            // Wraps under large text instead of squeezing the labels.
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                FilledTonalButton(
                    onClick = { actions.onChoose(side) },
                    enabled = activity == null,
                    modifier = Modifier.heightIn(min = 48.dp).testTag(albumArtworkChooseTag(side))
                ) {
                    Icon(Icons.Filled.Image, contentDescription = null, modifier = Modifier.size(18.dp))
                    Spacer(Modifier.width(8.dp))
                    Text(stringResource(if (state.hasManagedArtwork) R.string.album_artwork_replace else R.string.album_artwork_choose))
                }
                // The same on both sides, so each says aloud which side it is for.
                val sideName = stringResource(if (isFront) R.string.album_artwork_side_front_title else R.string.album_artwork_side_back_title)
                actions.onFindOnline?.let { findOnline ->
                    val label = stringResource(R.string.album_artwork_find_online)
                    val description = stringResource(R.string.album_artwork_action_for_side, label, sideName)
                    OutlinedButton(
                        onClick = { findOnline(side) },
                        enabled = activity == null,
                        modifier = Modifier.heightIn(min = 48.dp).testTag(albumArtworkFindOnlineTag(side))
                            .semantics { contentDescription = description }
                    ) {
                        Icon(Icons.Filled.Search, contentDescription = null, modifier = Modifier.size(18.dp))
                        Spacer(Modifier.width(8.dp))
                        Text(label)
                    }
                }
                if (state.isFromOnlineSource) {
                    val label = stringResource(R.string.album_artwork_info)
                    val description = stringResource(R.string.album_artwork_action_for_side, label, sideName)
                    TextButton(
                        onClick = { actions.onShowInfo(side) },
                        modifier = Modifier.heightIn(min = 48.dp).testTag(albumArtworkInfoButtonTag(side))
                            .semantics { contentDescription = description }
                    ) {
                        Icon(Icons.Outlined.Info, contentDescription = null, modifier = Modifier.size(18.dp))
                        Spacer(Modifier.width(8.dp))
                        Text(label)
                    }
                }
                if (state.hasManagedArtwork) {
                    OutlinedButton(
                        onClick = { actions.onRemove(side) },
                        enabled = activity == null,
                        colors = ButtonDefaults.outlinedButtonColors(contentColor = MaterialTheme.colorScheme.error),
                        modifier = Modifier.heightIn(min = 48.dp).testTag(albumArtworkRemoveTag(side))
                    ) {
                        Icon(Icons.Filled.Delete, contentDescription = null, modifier = Modifier.size(18.dp))
                        Spacer(Modifier.width(8.dp))
                        Text(stringResource(if (isFront) R.string.album_artwork_remove_front else R.string.album_artwork_remove_back))
                    }
                }
            }
        }
    }
}

/**
 * Shows the chosen image, uncropped, before anything is done with it, and offers what can be: saving
 * it in the app, or embedding it in music files ([onEmbed], null where that is not offered).
 */
@Composable
internal fun AlbumArtworkPreviewDialog(
    side: AlbumArtworkSide,
    uri: Uri,
    onSave: () -> Unit,
    onEmbed: (() -> Unit)?,
    onCancel: () -> Unit
) {
    var unreadable by remember(uri) { mutableStateOf(false) }
    AlertDialog(
        onDismissRequest = onCancel,
        modifier = Modifier.testTag(AlbumArtworkPreviewTag),
        title = {
            Text(stringResource(if (side == AlbumArtworkSide.FRONT) R.string.album_artwork_preview_title_front else R.string.album_artwork_preview_title_back))
        },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Box(
                    // Small enough for the choices below it to be seen as well.
                    Modifier.align(Alignment.CenterHorizontally).widthIn(max = 200.dp).fillMaxWidth().aspectRatio(1f)
                        .clip(RoundedCornerShape(16.dp))
                        .background(MaterialTheme.colorScheme.surfaceContainerHighest),
                    contentAlignment = Alignment.Center
                ) {
                    AsyncImage(
                        model = uri,
                        contentDescription = stringResource(R.string.album_artwork_preview_description),
                        contentScale = ContentScale.Fit,
                        onError = { unreadable = true },
                        onSuccess = { unreadable = false },
                        modifier = Modifier.fillMaxSize()
                    )
                }
                if (unreadable) {
                    Text(
                        stringResource(R.string.album_artwork_preview_unreadable),
                        color = MaterialTheme.colorScheme.error,
                        modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite }
                    )
                }
                // Each choice says what it changes right where it is made.
                Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    FilledTonalButton(
                        onClick = onSave,
                        enabled = !unreadable,
                        modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp).testTag(AlbumArtworkPreviewSaveTag)
                    ) { Text(stringResource(R.string.album_artwork_save_in_app)) }
                    ArtworkNote(stringResource(R.string.album_artwork_preview_body))
                }
                if (onEmbed != null) {
                    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        OutlinedButton(
                            onClick = onEmbed,
                            enabled = !unreadable,
                            modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp).testTag(AlbumArtworkPreviewEmbedTag)
                        ) { Text(stringResource(R.string.online_album_artwork_embed_action)) }
                        ArtworkNote(stringResource(R.string.album_artwork_preview_embed_note))
                    }
                }
            }
        },
        confirmButton = {
            TextButton(onClick = onCancel) { Text(stringResource(R.string.album_artwork_cancel)) }
        }
    )
}

/** Confirms removing the app-managed artwork of one side and says what the album shows instead. */
@Composable
private fun AlbumArtworkRemoveDialog(
    side: AlbumArtworkSide,
    underlying: AlbumArtworkOrigin?,
    onConfirm: () -> Unit,
    onCancel: () -> Unit
) {
    val isFront = side == AlbumArtworkSide.FRONT
    AlertDialog(
        onDismissRequest = onCancel,
        modifier = Modifier.testTag(AlbumArtworkRemoveConfirmationTag),
        title = {
            Text(stringResource(if (isFront) R.string.album_artwork_remove_title_front else R.string.album_artwork_remove_title_back))
        },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(stringResource(R.string.album_artwork_remove_body))
                Text(
                    if (underlying != null) {
                        stringResource(R.string.album_artwork_reveals, stringResource(albumArtworkSourceLabel(underlying)))
                    } else {
                        stringResource(if (isFront) R.string.album_artwork_reveals_none_front else R.string.album_artwork_reveals_none_back)
                    },
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        },
        confirmButton = {
            TextButton(
                onClick = onConfirm,
                colors = ButtonDefaults.textButtonColors(contentColor = MaterialTheme.colorScheme.error)
            ) { Text(stringResource(R.string.album_artwork_remove_confirm)) }
        },
        dismissButton = {
            TextButton(onClick = onCancel) { Text(stringResource(R.string.album_artwork_cancel)) }
        }
    )
}

/** The album [occupant] was saved for, or null when that is not recorded. */
@Composable
internal fun albumArtworkOccupantName(occupant: AlbumArtworkOccupant): String? = occupant.previousTitle?.let { title ->
    occupant.previousArtist?.let { artist -> stringResource(R.string.album_artwork_occupant_album_by, title, artist) }
        ?: stringResource(R.string.album_artwork_occupant_album, title)
}

/**
 * Confirms permanently replacing saved artwork of a different album, which occupies this side's
 * place without applying to this album. Says which side, and which album when it is recorded.
 */
@Composable
internal fun AlbumArtworkReplaceOccupantDialog(
    occupant: AlbumArtworkOccupant,
    onConfirm: () -> Unit,
    onCancel: () -> Unit
) {
    val isFront = occupant.side == AlbumArtworkSide.FRONT
    val previousAlbum = albumArtworkOccupantName(occupant)
    AlertDialog(
        onDismissRequest = onCancel,
        modifier = Modifier.testTag(AlbumArtworkReplaceOccupantTag),
        title = {
            Text(stringResource(if (isFront) R.string.album_artwork_occupied_title_front else R.string.album_artwork_occupied_title_back))
        },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(
                    when {
                        previousAlbum == null -> stringResource(
                            if (isFront) R.string.album_artwork_occupied_body_front else R.string.album_artwork_occupied_body_back
                        )
                        isFront -> stringResource(R.string.album_artwork_occupied_body_front_named, previousAlbum)
                        else -> stringResource(R.string.album_artwork_occupied_body_back_named, previousAlbum)
                    }
                )
                Text(stringResource(R.string.album_artwork_occupied_consequence), color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        },
        confirmButton = {
            TextButton(
                onClick = onConfirm,
                colors = ButtonDefaults.textButtonColors(contentColor = MaterialTheme.colorScheme.error),
                modifier = Modifier.testTag(AlbumArtworkReplaceOccupantConfirmTag)
            ) { Text(stringResource(R.string.album_artwork_occupied_confirm)) }
        },
        dismissButton = {
            TextButton(onClick = onCancel) { Text(stringResource(R.string.album_artwork_cancel)) }
        }
    )
}
