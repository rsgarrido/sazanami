package io.github.rsgarrido.sazanami.ui.library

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
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.OpenInNew
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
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
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.ImageBitmap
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
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import io.github.rsgarrido.sazanami.R
import io.github.rsgarrido.sazanami.data.ArtistIdentity
import io.github.rsgarrido.sazanami.online.OnlineArtistPictureSearchHost
import io.github.rsgarrido.sazanami.online.artistpictureassignment.ArtistPictureReplacementConfirmation
import io.github.rsgarrido.sazanami.online.artistpictures.ArtistPictureOption
import io.github.rsgarrido.sazanami.online.artistpicturesearch.ArtistPictureAttribution
import io.github.rsgarrido.sazanami.online.artistpicturesearch.ArtistPictureInspection
import io.github.rsgarrido.sazanami.online.artistpicturesearch.ArtistPicturePreviewStatus
import io.github.rsgarrido.sazanami.online.artistpicturesearch.ArtistPictureSaveStatus
import io.github.rsgarrido.sazanami.online.artistpicturesearch.ArtistPictureSearchState
import io.github.rsgarrido.sazanami.online.artistpicturesearch.ArtistPicturesStatus
import io.github.rsgarrido.sazanami.online.artistpicturesearch.ArtistSearchStatus
import io.github.rsgarrido.sazanami.online.catalog.MusicBrainzId
import io.github.rsgarrido.sazanami.online.musicbrainz.MusicBrainzArtistCandidate
import io.github.rsgarrido.sazanami.online.wikimedia.CommonsFileName
import io.github.rsgarrido.sazanami.ui.lyrics.OnlineLyricsSearchLayout
import io.github.rsgarrido.sazanami.ui.lyrics.onlineLyricsSearchLayout
import io.github.rsgarrido.sazanami.ui.settings.openSettingsUrl

internal const val OnlineArtistPictureSearchTag = "online_artist_picture_search"
internal const val OnlineArtistPictureFieldTag = "online_artist_picture_field"
internal const val OnlineArtistPictureStatusTag = "online_artist_picture_status"
internal const val OnlineArtistPictureArtistsTag = "online_artist_picture_artists"
internal const val OnlineArtistPicturePicturesTag = "online_artist_picture_pictures"
internal const val OnlineArtistPictureInspectionTag = "online_artist_picture_inspection"
internal const val OnlineArtistPictureSaveTag = "online_artist_picture_save"
internal const val OnlineArtistPictureSaveStatusTag = "online_artist_picture_save_status"
internal const val OnlineArtistPictureSyntheticNoticeTag = "online_artist_picture_synthetic_notice"
internal fun onlineArtistPictureArtistTag(index: Int) = "online_artist_picture_artist_$index"
internal fun onlineArtistPictureOptionTag(index: Int) = "online_artist_picture_option_$index"

/** Supplied by the music route; null where online artist pictures are not composed. */
internal val LocalOnlineArtistPictureSearch = staticCompositionLocalOf<OnlineArtistPictureSearchHost?> { null }

/**
 * The action that opens online picture search for the artist, or null where it is not offered:
 * the feature does not exist in this build, online access or the artist pictures category is not
 * authorized, or the artist cannot have a picture of its own. Opening sends nothing.
 */
@Composable
internal fun rememberOnlineArtistPictureSearchAction(identity: ArtistIdentity, displayName: String): (() -> Unit)? {
    val host = LocalOnlineArtistPictureSearch.current ?: return null
    if (host.source == null || !identity.supportsCustomPicture) return null
    val available by host.entryAvailable.collectAsStateWithLifecycle()
    val currentIdentity by rememberUpdatedState(identity)
    val currentName by rememberUpdatedState(displayName)
    val action = remember(host) { { host.open(currentIdentity, currentName); Unit } }
    return action.takeIf { available }
}

/** What the interface can ask for; every action is checked again by the session. */
internal class OnlineArtistPictureSearchActions(
    val onClose: () -> Unit,
    val onSearch: (String) -> Unit,
    val onCancelSearch: () -> Unit,
    val onSelectArtist: (MusicBrainzId) -> Unit,
    val onBackToArtists: () -> Unit,
    val onInspect: (CommonsFileName) -> Unit,
    val onBackToPictures: () -> Unit,
    val onSave: () -> Unit,
    val onConfirmReplacement: (ArtistPictureReplacementConfirmation) -> Unit,
    val onDismissReplacement: () -> Unit,
    /** Opens an attribution link in the user's browser; only on an explicit tap. */
    val onOpenLink: (String) -> Unit
)

/** Shows the search interface while the host has it open. */
@Composable
internal fun OnlineArtistPictureSearchDialogHost() {
    val host = LocalOnlineArtistPictureSearch.current ?: return
    val source = host.source ?: return
    val visible by host.visible.collectAsStateWithLifecycle()
    if (!visible) return
    val state by host.session.collectAsStateWithLifecycle()
    val context = LocalContext.current
    val actions = remember(host, context) {
        OnlineArtistPictureSearchActions(
            onClose = host::close,
            onSearch = host::search,
            onCancelSearch = host::cancelSearch,
            onSelectArtist = host::selectArtist,
            onBackToArtists = host::clearArtist,
            onInspect = host::inspect,
            onBackToPictures = host::clearInspection,
            onSave = host::save,
            onConfirmReplacement = host::confirmReplacement,
            onDismissReplacement = host::dismissReplacement,
            onOpenLink = { url -> openSettingsUrl(context, url) }
        )
    }
    OnlineArtistPictureSearchDialog(state, source.developmentNoticeRes, actions)
}

@Composable
internal fun OnlineArtistPictureSearchDialog(
    state: ArtistPictureSearchState,
    developmentNoticeRes: Int?,
    actions: OnlineArtistPictureSearchActions
) {
    val configuration = LocalConfiguration.current
    val layout = onlineLyricsSearchLayout(
        configuration.screenWidthDp.toFloat(),
        configuration.screenHeightDp.toFloat(),
        LocalDensity.current.fontScale
    )
    val saving = state.save is ArtistPictureSaveStatus.Saving
    Dialog(
        // Back steps out of a preview, then out of the chosen artist, then closes the session.
        // A save in progress is never interrupted by back; closing explicitly cancels it.
        onDismissRequest = {
            when {
                state.inspection != null && !saving -> actions.onBackToPictures()
                state.inspection != null -> Unit
                state.selectedArtist != null -> actions.onBackToArtists()
                else -> actions.onClose()
            }
        },
        properties = DialogProperties(usePlatformDefaultWidth = false, decorFitsSystemWindows = false)
    ) {
        ArtistPictureSearchSurface(layout) {
            OnlineArtistPictureSearchContent(state, layout, developmentNoticeRes, actions)
        }
    }
    (state.save as? ArtistPictureSaveStatus.Confirming)?.let { confirming ->
        ReplacementDialog(confirming.confirmation, actions)
    }
}

@Composable
private fun ArtistPictureSearchSurface(layout: OnlineLyricsSearchLayout, content: @Composable () -> Unit) {
    val title = stringResource(R.string.online_artist_picture_title)
    Box(Modifier.fillMaxSize().windowInsetsPadding(WindowInsets.safeDrawing), contentAlignment = Alignment.Center) {
        val surfaceModifier = when (layout) {
            OnlineLyricsSearchLayout.COMPACT -> Modifier.fillMaxSize()
            OnlineLyricsSearchLayout.MEDIUM -> Modifier.widthIn(max = 640.dp).fillMaxWidth().fillMaxHeight().padding(vertical = 16.dp)
            OnlineLyricsSearchLayout.EXPANDED -> Modifier.widthIn(max = 1080.dp).fillMaxWidth(0.94f).fillMaxHeight(0.92f)
        }
        Surface(
            modifier = surfaceModifier.testTag(OnlineArtistPictureSearchTag).semantics { paneTitle = title },
            shape = if (layout == OnlineLyricsSearchLayout.COMPACT) RoundedCornerShape(0.dp) else RoundedCornerShape(28.dp),
            color = MaterialTheme.colorScheme.surface,
            tonalElevation = 2.dp
        ) { content() }
    }
}

/** Stateless: everything shown comes from [state], and every action goes through [actions]. */
@Composable
internal fun OnlineArtistPictureSearchContent(
    state: ArtistPictureSearchState,
    layout: OnlineLyricsSearchLayout,
    developmentNoticeRes: Int?,
    actions: OnlineArtistPictureSearchActions
) {
    val target = state.target ?: return
    // Held here so the text survives while the artist list leaves composition on small layouts.
    var query by rememberSaveable(target.sessionId) { mutableStateOf(target.displayName) }
    Column(Modifier.fillMaxSize()) {
        Header(onClose = actions.onClose)
        HorizontalDivider()
        val artists: @Composable (Modifier) -> Unit = { modifier ->
            ArtistsPane(state, query, { query = it }, developmentNoticeRes, actions, modifier)
        }
        val detail: @Composable (Boolean, Modifier) -> Unit = { showBack, modifier ->
            val inspection = state.inspection
            // Side by side, the artists pane already shows the full development notice; the
            // detail pane shows it only when it is the one pane on screen.
            val detailNoticeRes = detailPaneNoticeRes(developmentNoticeRes, layout)
            if (inspection != null) {
                InspectionPane(state, inspection, detailNoticeRes, showBack = true, actions, modifier)
            } else {
                PicturesPane(state, detailNoticeRes, showBack, actions, modifier)
            }
        }
        when {
            layout == OnlineLyricsSearchLayout.EXPANDED -> Row(Modifier.fillMaxSize()) {
                artists(Modifier.weight(0.42f).fillMaxHeight())
                VerticalDivider()
                Box(Modifier.weight(0.58f).fillMaxHeight()) {
                    if (state.selectedArtist != null) {
                        detail(false, Modifier.fillMaxSize())
                    } else {
                        Text(
                            stringResource(R.string.online_artist_picture_choose_artist_hint),
                            style = MaterialTheme.typography.bodyLarge,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.align(Alignment.Center).padding(32.dp)
                        )
                    }
                }
            }
            state.selectedArtist != null -> detail(true, Modifier.fillMaxSize())
            else -> artists(Modifier.fillMaxSize())
        }
    }
}

@Composable
private fun Header(onClose: () -> Unit) {
    Row(
        Modifier.fillMaxWidth().padding(start = 20.dp, end = 8.dp, top = 8.dp, bottom = 8.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text(
            stringResource(R.string.online_artist_picture_title),
            style = MaterialTheme.typography.titleLarge,
            modifier = Modifier.weight(1f).semantics { heading() }
        )
        IconButton(onClick = onClose) {
            Icon(Icons.Filled.Close, contentDescription = stringResource(R.string.online_artist_picture_close))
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
        modifier = Modifier.fillMaxWidth().testTag(OnlineArtistPictureSyntheticNoticeTag)
    ) {
        Row(Modifier.padding(12.dp), verticalAlignment = Alignment.CenterVertically) {
            Icon(Icons.Filled.Warning, contentDescription = null)
            Spacer(Modifier.width(10.dp))
            Text(stringResource(noticeRes), style = MaterialTheme.typography.bodyMedium)
        }
    }
}

@Composable
private fun StatusLine(message: ArtistPictureMessage?, busy: Boolean = false, tag: String = OnlineArtistPictureStatusTag) {
    if (message == null) return
    val text = if (message.plural != 0) {
        pluralStringResource(message.plural, message.quantity, message.quantity)
    } else {
        stringResource(message.res)
    }
    Row(
        Modifier.fillMaxWidth().testTag(tag).semantics { liveRegion = LiveRegionMode.Polite },
        verticalAlignment = Alignment.CenterVertically
    ) {
        if (busy) {
            CircularProgressIndicator(Modifier.size(20.dp), strokeWidth = 2.dp)
            Spacer(Modifier.width(12.dp))
        }
        Text(
            text,
            style = MaterialTheme.typography.bodyMedium,
            color = if (message.error) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant
        )
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun ArtistsPane(
    state: ArtistPictureSearchState,
    query: String,
    onQueryChange: (String) -> Unit,
    developmentNoticeRes: Int?,
    actions: OnlineArtistPictureSearchActions,
    modifier: Modifier
) {
    val target = state.target ?: return
    val keyboard = LocalSoftwareKeyboardController.current
    val search = state.search
    val searching = search is ArtistSearchStatus.Searching
    val submit = {
        if (query.isNotBlank() && !searching) {
            keyboard?.hide()
            actions.onSearch(query)
        }
    }
    val candidates = (search as? ArtistSearchStatus.Results)?.candidates.orEmpty()
    LazyColumn(
        modifier = modifier.testTag(OnlineArtistPictureArtistsTag),
        contentPadding = PaddingValues(start = 20.dp, end = 20.dp, top = 12.dp, bottom = 24.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        if (developmentNoticeRes != null) item(key = "notice") { SyntheticNotice(developmentNoticeRes) }
        item(key = "target") {
            Column {
                Text(
                    stringResource(R.string.online_artist_picture_for_artist),
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                Text(target.displayName, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
            }
        }
        item(key = "form") {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedTextField(
                    value = query,
                    onValueChange = onQueryChange,
                    label = { Text(stringResource(R.string.online_artist_picture_field_name)) },
                    singleLine = true,
                    enabled = !searching,
                    keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
                    keyboardActions = KeyboardActions(onSearch = { submit() }),
                    modifier = Modifier.fillMaxWidth().testTag(OnlineArtistPictureFieldTag)
                )
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    if (searching) {
                        OutlinedButton(onClick = actions.onCancelSearch) {
                            Text(stringResource(R.string.online_artist_picture_cancel_search))
                        }
                    } else {
                        Button(onClick = submit, enabled = query.isNotBlank()) {
                            Text(stringResource(R.string.online_artist_picture_search_action))
                        }
                    }
                }
            }
        }
        item(key = "status") {
            Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                StatusLine(artistSearchMessage(search), busy = searching)
                artistSearchNotes(search).forEach { note ->
                    Text(stringResource(note), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
        }
        itemsIndexed(candidates, key = { _, candidate -> candidate.id.value }) { index, candidate ->
            ArtistRow(
                candidate = candidate,
                selected = state.selectedArtist?.id == candidate.id,
                onClick = { actions.onSelectArtist(candidate.id) },
                modifier = Modifier.testTag(onlineArtistPictureArtistTag(index))
            )
        }
        if (candidates.isNotEmpty()) {
            item(key = "attribution") {
                Text(
                    stringResource(R.string.online_artist_picture_artist_attribution),
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        }
    }
}

@Composable
private fun ArtistRow(candidate: MusicBrainzArtistCandidate, selected: Boolean, onClick: () -> Unit, modifier: Modifier) {
    val locale = LocalConfiguration.current.locales[0]
    val details = remember(candidate, locale) { artistCandidateDetails(candidate, locale) }
    val lifeSpan = when (val span = details.lifeSpan) {
        is ArtistLifeSpan.Between -> stringResource(R.string.online_artist_picture_life_span, span.begin, span.end)
        is ArtistLifeSpan.Since -> stringResource(R.string.online_artist_picture_life_since, span.begin)
        is ArtistLifeSpan.Until -> stringResource(R.string.online_artist_picture_life_until, span.end)
        ArtistLifeSpan.Ended -> stringResource(R.string.online_artist_picture_life_ended)
        null -> null
    }
    val facts = listOfNotNull(details.typeRes?.let { stringResource(it) }, details.place, lifeSpan).joinToString(" · ")
    Surface(
        shape = RoundedCornerShape(16.dp),
        color = if (selected) MaterialTheme.colorScheme.secondaryContainer else MaterialTheme.colorScheme.surfaceContainerLow,
        modifier = modifier.fillMaxWidth().selectable(selected = selected, role = Role.Button, onClick = onClick)
    ) {
        Column(Modifier.padding(horizontal = 16.dp, vertical = 12.dp).heightIn(min = 24.dp), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text(candidate.name, style = MaterialTheme.typography.titleMedium)
            details.disambiguation?.let {
                Text(it, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            if (facts.isNotEmpty()) {
                Text(facts, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
    }
}

@Composable
private fun BackRow(@androidx.annotation.StringRes labelRes: Int, onClick: () -> Unit, enabled: Boolean = true) {
    TextButton(onClick = onClick, enabled = enabled) {
        Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = null, modifier = Modifier.size(18.dp))
        Spacer(Modifier.width(8.dp))
        Text(stringResource(labelRes))
    }
}

@Composable
private fun PicturesPane(
    state: ArtistPictureSearchState,
    developmentNoticeRes: Int?,
    showBack: Boolean,
    actions: OnlineArtistPictureSearchActions,
    modifier: Modifier
) {
    val artist = state.selectedArtist ?: return
    val pictures = state.pictures
    val options = (pictures as? ArtistPicturesStatus.Found)?.options.orEmpty()
    LazyColumn(
        modifier = modifier.testTag(OnlineArtistPicturePicturesTag),
        contentPadding = PaddingValues(start = 20.dp, end = 20.dp, top = 12.dp, bottom = 24.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        if (showBack) item(key = "back") { BackRow(R.string.online_artist_picture_back_to_artists, actions.onBackToArtists) }
        if (developmentNoticeRes != null) item(key = "notice") { SyntheticNotice(developmentNoticeRes) }
        item(key = "artist") {
            Column {
                Text(artist.name, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold,
                    modifier = Modifier.semantics { heading() })
                artist.disambiguation?.takeIf(String::isNotBlank)?.let {
                    Text(it, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
        }
        item(key = "status") {
            Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                StatusLine(picturesMessage(pictures), busy = pictures is ArtistPicturesStatus.Loading)
                val rejected = when (pictures) {
                    is ArtistPicturesStatus.Found -> pictures.rejectedCount
                    else -> 0
                }
                if (rejected > 0) {
                    Text(pluralStringResource(R.plurals.online_artist_picture_pictures_rejected, rejected, rejected),
                        style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
                if ((pictures as? ArtistPicturesStatus.Found)?.truncated == true) {
                    Text(stringResource(R.string.online_artist_picture_pictures_truncated),
                        style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
        }
        itemsIndexed(options, key = { _, option -> option.file.value }) { index, option ->
            PictureOptionRow(
                option = option,
                index = index,
                count = options.size,
                onClick = { actions.onInspect(option.file) },
                modifier = Modifier.testTag(onlineArtistPictureOptionTag(index))
            )
        }
    }
}

/**
 * One offered picture, described in text: its thumbnail is not loaded until the user chooses it,
 * because every download goes through an explicit, authorized operation.
 */
@Composable
private fun PictureOptionRow(option: ArtistPictureOption, index: Int, count: Int, onClick: () -> Unit, modifier: Modifier) {
    val attribution = remember(option) { ArtistPictureAttribution.of(option) }
    val original = option.provenance.original
    Surface(
        shape = RoundedCornerShape(16.dp),
        color = MaterialTheme.colorScheme.surfaceContainerLow,
        modifier = modifier.fillMaxWidth().selectable(selected = false, role = Role.Button, onClick = onClick)
    ) {
        Column(Modifier.padding(horizontal = 16.dp, vertical = 12.dp), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text(stringResource(R.string.online_artist_picture_candidate, index + 1, count), style = MaterialTheme.typography.titleSmall)
            Text(attribution.fileName, style = MaterialTheme.typography.bodyMedium, maxLines = 2)
            Text(
                listOfNotNull(
                    licenseLabel(attribution),
                    attribution.author,
                    if (original.width != null && original.height != null) {
                        stringResource(R.string.online_artist_picture_candidate_size, original.width, original.height)
                    } else null
                ).joinToString(" · "),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
    }
}

@Composable
internal fun licenseLabel(attribution: ArtistPictureAttribution): String =
    if (attribution.publicDomain) stringResource(R.string.online_artist_picture_public_domain) else attribution.licenseName

@Composable
private fun InspectionPane(
    state: ArtistPictureSearchState,
    inspection: ArtistPictureInspection,
    developmentNoticeRes: Int?,
    showBack: Boolean,
    actions: OnlineArtistPictureSearchActions,
    modifier: Modifier
) {
    val save = state.save
    val saving = save is ArtistPictureSaveStatus.Saving
    val attribution = remember(inspection.option) { ArtistPictureAttribution.of(inspection.option) }
    Column(
        modifier
            .verticalScroll(rememberScrollState())
            .padding(start = 20.dp, end = 20.dp, top = 12.dp, bottom = 24.dp)
            .testTag(OnlineArtistPictureInspectionTag),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        if (showBack && save != ArtistPictureSaveStatus.Saved) {
            BackRow(R.string.online_artist_picture_back_to_pictures, actions.onBackToPictures, enabled = !saving)
        }
        if (developmentNoticeRes != null) SyntheticNotice(developmentNoticeRes)
        val preview = inspection.preview
        Box(Modifier.fillMaxWidth(), contentAlignment = Alignment.Center) {
            val ready = preview as? ArtistPicturePreviewStatus.Ready
            val bitmap = ready?.preview?.image as? ImageBitmap
            if (ready != null && bitmap != null) {
                Image(
                    bitmap = bitmap,
                    contentDescription = stringResource(R.string.online_artist_picture_preview_description),
                    contentScale = ContentScale.Fit,
                    modifier = Modifier
                        .widthIn(max = 420.dp)
                        .fillMaxWidth()
                        .aspectRatio(ready.preview.width.toFloat() / ready.preview.height.coerceAtLeast(1))
                )
            }
        }
        StatusLine(previewMessage(preview), busy = preview is ArtistPicturePreviewStatus.Loading)
        if (previewCanRetry(preview)) {
            OutlinedButton(onClick = { actions.onInspect(inspection.option.file) }) {
                Text(stringResource(R.string.online_artist_picture_preview_retry))
            }
        }
        ArtistPictureCredits(attribution, beforeSaving = true, onOpenLink = actions.onOpenLink)
        StatusLine(saveMessage(save), busy = saving, tag = OnlineArtistPictureSaveStatusTag)
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            if (save == ArtistPictureSaveStatus.Saved) {
                Button(onClick = actions.onClose) { Text(stringResource(R.string.online_artist_picture_done)) }
            } else {
                Button(
                    onClick = actions.onSave,
                    enabled = state.canSave,
                    modifier = Modifier.testTag(OnlineArtistPictureSaveTag)
                ) { Text(stringResource(R.string.online_artist_picture_save)) }
            }
        }
    }
}

/**
 * The credits of one online picture: author, credit line, license, required attribution,
 * restrictions, changes, and the file it came from. Links open the user's browser only on a tap,
 * and a synthetic picture has none and says it is not real.
 */
@Composable
internal fun ArtistPictureCredits(attribution: ArtistPictureAttribution, beforeSaving: Boolean, onOpenLink: (String) -> Unit) {
    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Text(
            stringResource(R.string.online_artist_picture_credits),
            style = MaterialTheme.typography.titleSmall,
            modifier = Modifier.semantics { heading() }
        )
        if (attribution.isSynthetic) {
            Text(
                stringResource(R.string.online_artist_picture_synthetic_picture),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.error
            )
        }
        val body: @Composable (String) -> Unit = { Text(it, style = MaterialTheme.typography.bodyMedium) }
        body(
            attribution.author?.let { stringResource(R.string.online_artist_picture_author, it) }
                ?: stringResource(R.string.online_artist_picture_author_unknown)
        )
        attribution.credit?.takeIf { it != attribution.author }?.let { body(stringResource(R.string.online_artist_picture_credit, it)) }
        body(stringResource(R.string.online_artist_picture_license, licenseLabel(attribution)))
        if (attribution.attributionRequired) body(stringResource(R.string.online_artist_picture_attribution_required))
        if (attribution.restrictions.isNotEmpty()) {
            val names = attribution.restrictions.map { code -> restrictionRes(code)?.let { stringResource(it) } ?: code }
            body(stringResource(R.string.online_artist_picture_restrictions, names.joinToString(", ")))
        }
        if (attribution.modifications.isNotEmpty()) {
            val changes = attribution.modifications.map { stringResource(modificationRes(it)) }
            body(stringResource(R.string.online_artist_picture_changes, changes.joinToString(", ")))
        }
        if (beforeSaving) {
            Text(
                stringResource(R.string.online_artist_picture_saved_copy_note),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
        body(stringResource(R.string.online_artist_picture_file, attribution.fileName))
        attribution.sourceUrl?.let { url -> LinkButton(R.string.online_artist_picture_open_source) { onOpenLink(url) } }
        attribution.licenseUrl?.let { url -> LinkButton(R.string.online_artist_picture_open_license) { onOpenLink(url) } }
    }
}

@Composable
private fun LinkButton(@androidx.annotation.StringRes labelRes: Int, onClick: () -> Unit) {
    TextButton(onClick = onClick) {
        Text(stringResource(labelRes))
        Spacer(Modifier.width(6.dp))
        Icon(Icons.AutoMirrored.Filled.OpenInNew, contentDescription = null, modifier = Modifier.size(18.dp))
    }
}

@Composable
private fun ReplacementDialog(confirmation: ArtistPictureReplacementConfirmation, actions: OnlineArtistPictureSearchActions) {
    AlertDialog(
        onDismissRequest = actions.onDismissReplacement,
        title = { Text(stringResource(R.string.online_artist_picture_replace_title)) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.verticalScroll(rememberScrollState())) {
                replacementLines(confirmation.existing).forEach { line -> Text(stringResource(line)) }
            }
        },
        confirmButton = {
            TextButton(onClick = { actions.onConfirmReplacement(confirmation) }) {
                Text(stringResource(R.string.online_artist_picture_replace))
            }
        },
        dismissButton = {
            TextButton(onClick = actions.onDismissReplacement) { Text(stringResource(R.string.online_artist_picture_cancel)) }
        }
    )
}
