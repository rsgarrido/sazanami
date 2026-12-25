package io.github.rsgarrido.sazanami.ui.tageditor

import android.app.Activity
import android.content.Context
import android.util.Log
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.IntentSenderRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.VerticalDivider
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.SaveableStateHolder
import androidx.compose.runtime.saveable.listSaver
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.saveable.rememberSaveableStateHolder
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import io.github.rsgarrido.sazanami.R
import io.github.rsgarrido.sazanami.data.Song
import io.github.rsgarrido.sazanami.online.OnlineMetadataBatchHost
import io.github.rsgarrido.sazanami.online.OnlineMetadataBatchOpening
import io.github.rsgarrido.sazanami.online.metadata.OnlineMetadataSelectionShortcut
import io.github.rsgarrido.sazanami.online.metadatabatch.OnlineMetadataBatchSong
import io.github.rsgarrido.sazanami.online.metadatabatch.OnlineMetadataBatchState
import io.github.rsgarrido.sazanami.online.metadataplanning.OnlineFileMatch
import io.github.rsgarrido.sazanami.online.metadataplanning.OnlineMetadataPlanStatus
import io.github.rsgarrido.sazanami.online.metadataplanning.OnlinePlanGroup
import io.github.rsgarrido.sazanami.online.metadataworkflow.OnlineMetadataBatchDecision
import io.github.rsgarrido.sazanami.online.metadataworkflow.OnlineMetadataBatchView
import io.github.rsgarrido.sazanami.online.metadataworkflow.OnlineMetadataBatchWorkflow
import io.github.rsgarrido.sazanami.online.metadataworkflow.OnlineMetadataBatchWorkflowState
import io.github.rsgarrido.sazanami.online.metadataworkflow.OnlineMetadataHandover
import io.github.rsgarrido.sazanami.online.metadataworkflow.OnlineMetadataSongLookup
import io.github.rsgarrido.sazanami.online.metadataworkflow.OnlineMetadataWorkflowState
import io.github.rsgarrido.sazanami.online.metadataworkflow.isUnderWay
import io.github.rsgarrido.sazanami.ui.library.ArtworkNote
import io.github.rsgarrido.sazanami.ui.library.ArtworkStatusMessage
import io.github.rsgarrido.sazanami.ui.library.DevelopmentNotice
import io.github.rsgarrido.sazanami.ui.lyrics.OnlineLyricsSearchLayout
import io.github.rsgarrido.sazanami.ui.lyrics.onlineLyricsSearchLayout
import io.github.rsgarrido.sazanami.ui.player.findActivity
import kotlinx.coroutines.launch

internal const val OnlineMetadataBatchTag = "online_metadata_batch"
internal const val OnlineMetadataBatchCloseTag = "online_metadata_batch_close"
internal const val OnlineMetadataBatchGroupsTag = "online_metadata_batch_groups"
internal const val OnlineMetadataBatchSyntheticTag = "online_metadata_batch_synthetic"
internal const val OnlineMetadataBatchReviewButtonTag = "online_metadata_batch_review_button"
internal const val OnlineMetadataBatchCompareButtonTag = "online_metadata_batch_compare_button"
internal const val OnlineMetadataBatchCountTag = "online_metadata_batch_count"
internal const val OnlineMetadataBatchDecisionTag = "online_metadata_batch_decision"
internal const val OnlineMetadataBatchDiscardTag = "online_metadata_batch_discard"
internal const val OnlineMetadataBatchBannerTag = "online_metadata_batch_banner"
internal const val OnlineMetadataBatchBannerShowTag = "online_metadata_batch_banner_show"
internal const val OnlineMetadataBatchBannerStopTag = "online_metadata_batch_banner_stop"
internal fun onlineMetadataBatchGroupTag(index: Int) = "online_metadata_batch_group_$index"
internal fun onlineMetadataBatchShortcutTag(scope: String, shortcut: OnlineMetadataSelectionShortcut) =
    "online_metadata_batch_${scope}_${shortcut.name.lowercase()}"
internal fun onlineMetadataBatchIncludeTag(scope: String, included: Boolean) =
    "online_metadata_batch_${scope}_${if (included) "include" else "exclude"}"

/** Supplied by the music route; null where online metadata is not composed. */
internal val LocalOnlineMetadataBatch = staticCompositionLocalOf<OnlineMetadataBatchHost?> { null }

// --- Entry points -----------------------------------------------------------------------------------------

/**
 * Opens the search for the album with the given key. Null, so that nothing is offered, where the feature
 * does not exist in this build, or online access or the metadata category is not authorized.
 */
@Composable
internal fun rememberFindAlbumMetadataAction(): ((String) -> Unit)? {
    val begin = rememberOpening(onOpened = {}) ?: return null
    return { key -> begin { openAlbum(key) } }
}

/** The same for exactly the given songs. [onOpened] when there is something else to see than them now. */
@Composable
internal fun rememberFindSongsMetadataAction(onOpened: () -> Unit): ((List<Song>) -> Unit)? {
    val begin = rememberOpening(onOpened) ?: return null
    return { songs -> begin { openSongs(songs) } }
}

/** Opening reads the songs' files and sends nothing. Why nothing was opened is told at once. */
@Composable
private fun rememberOpening(
    onOpened: () -> Unit
): ((suspend OnlineMetadataBatchHost.() -> OnlineMetadataBatchOpening) -> Unit)? {
    val host = LocalOnlineMetadataBatch.current ?: return null
    if (host.source == null) return null
    val available by host.entryAvailable.collectAsStateWithLifecycle()
    val scope = rememberCoroutineScope()
    val context = LocalContext.current
    if (!available) return null
    return { opening ->
        scope.launch {
            val problem = openingProblemRes(host.opening())
            if (problem == null) onOpened() else Toast.makeText(context, problem, Toast.LENGTH_LONG).show()
        }
    }
}

// --- While its own screen is closed -------------------------------------------------------------------------

/** Whether changes to music files go on, or ended, without the interface that shows them. */
@Composable
internal fun isOnlineMetadataBatchInBackground(): Boolean {
    val host = LocalOnlineMetadataBatch.current ?: return false
    if (host.source == null) return false
    val batch by host.background.collectAsStateWithLifecycle()
    return batch != null
}

/** Tells of that batch, and leads back to it. It can be stopped from here as well. */
@Composable
internal fun OnlineMetadataBatchBanner(modifier: Modifier = Modifier) {
    val host = LocalOnlineMetadataBatch.current ?: return
    val batch by host.background.collectAsStateWithLifecycle()
    batch?.let { OnlineMetadataBatchBannerContent(it, onShow = host::show, onStop = host::stopBatch, modifier) }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun OnlineMetadataBatchBannerContent(
    batch: OnlineMetadataBatchState,
    onShow: () -> Unit,
    onStop: () -> Unit,
    modifier: Modifier = Modifier
) {
    val text = when (batch) {
        OnlineMetadataBatchState.Idle -> return
        is OnlineMetadataBatchState.AwaitingAccess -> stringResource(R.string.online_metadata_batch_awaiting)
        is OnlineMetadataBatchState.Running -> stringResource(
            R.string.online_metadata_batch_banner_running, batch.progress.completed, batch.progress.total
        )
        is OnlineMetadataBatchState.Ended -> stringResource(resultTitleRes(batch.report))
    }
    Surface(
        color = MaterialTheme.colorScheme.secondaryContainer,
        contentColor = MaterialTheme.colorScheme.onSecondaryContainer,
        modifier = Modifier.fillMaxWidth().testTag(OnlineMetadataBatchBannerTag)
    ) {
        FlowRow(
            modifier.padding(horizontal = 16.dp, vertical = 4.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            itemVerticalAlignment = Alignment.CenterVertically
        ) {
            Text(
                text,
                style = MaterialTheme.typography.bodyMedium,
                // Its end is news; every single file on the way there is not.
                modifier = if (batch is OnlineMetadataBatchState.Ended) Modifier.semantics { liveRegion = LiveRegionMode.Polite } else Modifier
            )
            TextButton(onClick = onShow, modifier = Modifier.testTag(OnlineMetadataBatchBannerShowTag)) {
                Text(stringResource(R.string.online_metadata_batch_banner_show))
            }
            if (batch !is OnlineMetadataBatchState.Ended) {
                TextButton(
                    onClick = onStop,
                    enabled = (batch as? OnlineMetadataBatchState.Running)?.progress?.isStopping != true,
                    modifier = Modifier.testTag(OnlineMetadataBatchBannerStopTag)
                ) { Text(stringResource(R.string.online_metadata_stop)) }
            }
        }
    }
}

// --- Dialog -----------------------------------------------------------------------------------------------

/** What the interface can ask for. Whatever is done within the search, it checks again itself. */
internal class OnlineMetadataBatchActions(
    val onClose: () -> Unit,
    val onStop: () -> Unit,
    val onBackToSongs: () -> Unit,
    val onRetryRefresh: () -> Unit,
    val act: (OnlineMetadataBatchWorkflow.() -> Unit) -> Unit
)

/**
 * Shows the search, or its batch, while the host has it open, and asks the system for access to the
 * files of a confirmed batch, one group at a time. Composed at one fixed place, so that an answer reaches
 * the screen that replaced the one that asked, and only ever for the batch and group it was asked for.
 *
 * When the screen goes away for good the search ends and a batch that was not allowed to begin is given
 * up. A configuration change ends nothing, and a batch that is being written goes on in any case.
 */
@Composable
internal fun OnlineMetadataBatchDialogHost(writeRequest: (Context, List<Song>) -> IntentSenderRequest = ::mediaStoreWriteRequest) {
    val host = LocalOnlineMetadataBatch.current ?: return
    val source = host.source ?: return
    val context = LocalContext.current
    DisposableEffect(host, context) {
        onDispose { if (context.findActivity()?.isChangingConfigurations != true) host.leave() }
    }
    val view by host.view.collectAsStateWithLifecycle()

    var requestedBatch by rememberSaveable { mutableStateOf<String?>(null) }
    var requestedGroup by rememberSaveable { mutableIntStateOf(0) }
    val accessLauncher = rememberLauncherForActivityResult(ActivityResultContracts.StartIntentSenderForResult()) { result ->
        val batch = requestedBatch
        requestedBatch = null
        if (batch != null) host.onAccessResult(batch, requestedGroup, granted = result.resultCode == Activity.RESULT_OK)
    }
    val awaiting = (view?.batch as? OnlineMetadataBatchState.AwaitingAccess)?.access
    LaunchedEffect(awaiting?.id, awaiting?.group) {
        val access = awaiting ?: return@LaunchedEffect
        // Null when a screen before this one has asked already; its answer comes to this one.
        val songs = host.takeAccessRequest(access.id, access.group) ?: return@LaunchedEffect
        try {
            val intent = writeRequest(context, songs)
            requestedBatch = access.id
            requestedGroup = access.group
            accessLauncher.launch(intent)
        } catch (exception: Exception) {
            Log.w("OnlineMetadata", "Could not request write permission", exception)
            requestedBatch = null
            host.onAccessResult(access.id, access.group, granted = false)
        }
    }

    val actions = remember(host) {
        OnlineMetadataBatchActions(
            onClose = host::requestClose,
            onStop = host::stopBatch,
            onBackToSongs = host::backToSongs,
            onRetryRefresh = host::retryLibraryRefresh,
            act = host::act
        )
    }
    view?.let { OnlineMetadataBatchDialog(it, source.developmentNoticeRes, actions) }
}

/** The search form of one album as the user left it. */
internal data class BatchQuery(val title: String, val artist: String)

/** Where the user is in one search and what they typed there. Nothing of it applies to another search. */
internal data class BatchPosition(
    val session: String = "",
    val group: Long? = null,
    /** The song a track is being chosen for. */
    val choosing: String? = null,
    val expanded: Set<String> = emptySet(),
    val queries: Map<Long, BatchQuery> = emptyMap()
) {
    companion object {
        val Saver = listSaver<BatchPosition, Any>(
            save = { position ->
                listOf(
                    position.session,
                    ArrayList(listOfNotNull(position.group)),
                    ArrayList(listOfNotNull(position.choosing)),
                    ArrayList(position.expanded),
                    ArrayList(position.queries.keys),
                    ArrayList(position.queries.values.flatMap { listOf(it.title, it.artist) })
                )
            },
            restore = { saved ->
                val texts = (saved[5] as List<*>).map { it as String }.chunked(2) { BatchQuery(it[0], it[1]) }
                BatchPosition(
                    session = saved[0] as String,
                    group = (saved[1] as List<*>).firstOrNull() as Long?,
                    choosing = (saved[2] as List<*>).firstOrNull() as String?,
                    expanded = (saved[3] as List<*>).mapTo(LinkedHashSet()) { it as String },
                    queries = (saved[4] as List<*>).map { it as Long }.zip(texts).toMap()
                )
            }
        )
    }
}

/** What the panes of an open search share. */
internal class BatchPanes(
    val state: OnlineMetadataBatchWorkflowState,
    val layout: OnlineLyricsSearchLayout,
    val developmentNoticeRes: Int?,
    /** There is little height, so that what is always on screen says less, and the lists say it instead. */
    val isShort: Boolean,
    val position: BatchPosition,
    /** Goes elsewhere, or keeps what was typed. */
    val move: ((BatchPosition) -> BatchPosition) -> Unit,
    /** Does what would lose decisions only once the user agreed to that. */
    val ifNothingIsLost: (loses: Boolean, action: () -> Unit) -> Unit,
    val act: (OnlineMetadataBatchWorkflow.() -> Unit) -> Unit
) {
    val groups: List<OnlinePlanGroup> get() = state.discovery.groups

    /** What can still be decided on: not what was written already. */
    val songs: List<OnlineMetadataBatchSong> = state.selection.songs.filter { it.key !in state.written }

    /** A single album needs no list to choose it from. */
    val group: OnlinePlanGroup? = groups.firstOrNull { it.id == position.group } ?: groups.singleOrNull()

    val isBesideGroups: Boolean = groups.size > 1 && layout == OnlineLyricsSearchLayout.EXPANDED
    val isFromGroups: Boolean = groups.size > 1 && !isBesideGroups && group != null
    val isWide: Boolean = layout != OnlineLyricsSearchLayout.COMPACT

    /** The song a track is chosen for, if that is still open. */
    val choosing: OnlineFileMatch? = group?.takeIf { it.plan is OnlineMetadataPlanStatus.None }
        ?.foundMatching?.files?.firstOrNull { it.target.referenceKey == position.choosing }

    fun backToMatches(group: OnlinePlanGroup) =
        ifNothingIsLost(losesDecisions(state, group.id, withMatches = false)) { act { discardPlan(group.id) } }

    fun backToReleases(group: OnlinePlanGroup) = ifNothingIsLost(losesDecisions(state, group.id)) { act { clearRelease(group.id) } }
}

@Composable
internal fun OnlineMetadataBatchDialog(view: OnlineMetadataBatchView, developmentNoticeRes: Int?, actions: OnlineMetadataBatchActions) {
    val configuration = LocalConfiguration.current
    val layout = onlineLyricsSearchLayout(
        configuration.screenWidthDp.toFloat(),
        configuration.screenHeightDp.toFloat(),
        LocalDensity.current.fontScale
    )
    val isShort = isShortWindow(configuration.screenHeightDp.toFloat(), LocalDensity.current.fontScale)
    val session = view.session
    val name = "$processName/${session?.discovery?.sessionId}"
    var stored by rememberSaveable(stateSaver = BatchPosition.Saver) { mutableStateOf(BatchPosition()) }
    // Asked anew once a batch has ended: what became of it is to be seen first.
    var asking by remember(view.batch.isUnderWay) { mutableStateOf<(() -> Unit)?>(null) }
    val panes = if (session == null) null else {
        BatchPanes(
            state = session,
            layout = layout,
            developmentNoticeRes = developmentNoticeRes,
            isShort = isShort,
            position = stored.takeIf { position -> position.session == name } ?: BatchPosition(name),
            move = { change -> stored = change(stored.takeIf { position -> position.session == name } ?: BatchPosition(name)) },
            ifNothingIsLost = { loses, action -> if (loses) asking = action else action() },
            act = actions.act
        )
    }
    val close: () -> Unit = { if (closingLosesDecisions(view)) asking = actions.onClose else actions.onClose() }
    Dialog(
        onDismissRequest = {
            val group = panes?.group
            when (onlineMetadataBatchBack(view, group, panes?.choosing != null, panes?.isFromGroups == true)) {
                OnlineMetadataBatchBack.STAY -> Unit
                OnlineMetadataBatchBack.STOP_WAITING, OnlineMetadataBatchBack.HIDE, OnlineMetadataBatchBack.CLOSE -> close()
                OnlineMetadataBatchBack.TO_SONGS -> actions.onBackToSongs()
                OnlineMetadataBatchBack.DISMISS_REVIEW ->
                    (session?.decision as? OnlineMetadataBatchDecision.Confirming)?.let { actions.act { dismiss(it.review) } }
                OnlineMetadataBatchBack.IN_LOOKUP -> session?.lookup?.let { goBackInLookup(it, actions.act) }
                OnlineMetadataBatchBack.CLOSE_TRACKS -> panes?.move?.invoke { it.copy(choosing = null) }
                OnlineMetadataBatchBack.TO_GROUPS -> panes?.move?.invoke { it.copy(group = null) }
                OnlineMetadataBatchBack.TO_MATCHES -> if (panes != null && group != null) panes.backToMatches(group)
                OnlineMetadataBatchBack.TO_RELEASES -> if (panes != null && group != null) panes.backToReleases(group)
            }
        },
        properties = DialogProperties(dismissOnClickOutside = false, usePlatformDefaultWidth = false, decorFitsSystemWindows = false)
    ) {
        SearchSurface(layout, OnlineMetadataBatchTag) { OnlineMetadataBatchContent(view, panes, developmentNoticeRes, isShort, actions, close) }
    }
    asking?.let { action ->
        BatchDiscardDialog(
            isBesideBatch = view.batch != OnlineMetadataBatchState.Idle,
            onKeep = { asking = null },
            onDiscard = {
                asking = null
                action()
            }
        )
    }
}

@Composable
private fun BatchDiscardDialog(
    /** Files are being written, or were: only what was decided for other albums is discarded. */
    isBesideBatch: Boolean,
    onKeep: () -> Unit,
    onDiscard: () -> Unit
) {
    val body = if (isBesideBatch) R.string.online_metadata_batch_discard_others_body else R.string.online_metadata_batch_discard_body
    AlertDialog(
        onDismissRequest = onKeep,
        title = { Text(stringResource(R.string.online_metadata_batch_discard_title)) },
        text = { Text(stringResource(body), Modifier.verticalScroll(rememberScrollState())) },
        confirmButton = {
            TextButton(onClick = onDiscard, modifier = Modifier.testTag(OnlineMetadataBatchDiscardTag)) {
                Text(stringResource(R.string.online_metadata_batch_discard))
            }
        },
        dismissButton = { TextButton(onClick = onKeep) { Text(stringResource(R.string.online_metadata_batch_keep)) } }
    )
}

/** The batch before anything else, then the search for one song, then the decision, and otherwise the albums. */
@Composable
internal fun OnlineMetadataBatchContent(
    view: OnlineMetadataBatchView,
    panes: BatchPanes?,
    developmentNoticeRes: Int?,
    isShort: Boolean,
    actions: OnlineMetadataBatchActions,
    onClose: () -> Unit
) {
    // Keeps the place in every list while another pane is shown.
    val places = rememberSaveableStateHolder()
    val lookup = panes?.state?.lookup
    if (panes != null && lookup != null && view.batch == OnlineMetadataBatchState.Idle) {
        OnlineMetadataSearchContent(
            OnlineMetadataWorkflowState(lookup.song, lookup.session),
            panes.layout,
            developmentNoticeRes,
            lookupActions(actions.act),
            OnlineMetadataTrackUse(
                handoverMessage(lookup.handover),
                isRunning = lookup.handover == OnlineMetadataHandover.RUNNING,
                onUse = { actions.act { useFinding() } }
            )
        )
        return
    }
    Column(Modifier.fillMaxSize()) {
        BatchHeader(view, isSynthetic = developmentNoticeRes != null, isShort, onClose)
        HorizontalDivider()
        val confirming = panes?.state?.decision as? OnlineMetadataBatchDecision.Confirming
        when {
            view.batch != OnlineMetadataBatchState.Idle -> BatchRunPane(view, developmentNoticeRes, actions, onClose, Modifier.weight(1f))
            panes == null -> Unit
            confirming != null -> BatchReviewPane(panes, confirming, Modifier.weight(1f))
            else -> {
                Box(Modifier.weight(1f)) { BatchSongs(panes, places) }
                HorizontalDivider()
                BatchBar(panes)
            }
        }
    }
}

/** Always on screen, so it is clear what is being changed, and that nothing of it is real where it is not. */
@Composable
private fun BatchHeader(view: OnlineMetadataBatchView, isSynthetic: Boolean, isShort: Boolean, onClose: () -> Unit) {
    val groups = view.session?.discovery?.groups.orEmpty()
    val isRunning = view.batch is OnlineMetadataBatchState.Running
    Row(
        Modifier.fillMaxWidth().padding(start = 20.dp, end = 8.dp, top = if (isShort) 0.dp else 8.dp, bottom = if (isShort) 0.dp else 8.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Column(Modifier.weight(1f)) {
            Text(
                stringResource(R.string.online_metadata_find),
                style = if (isShort) MaterialTheme.typography.titleMedium else MaterialTheme.typography.titleLarge,
                maxLines = if (isShort) 1 else Int.MAX_VALUE,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.semantics { heading() }
            )
            if (groups.isNotEmpty() && !isShort) {
                val songs = groups.sumOf { it.files.size }
                val count = pluralStringResource(R.plurals.song_count, songs, songs)
                val albums = groups.singleOrNull()?.let { groupName(it) }
                    ?: pluralStringResource(R.plurals.online_metadata_batch_albums, groups.size, groups.size)
                Text(
                    "$albums · $count",
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis
                )
            }
            if (isSynthetic) {
                Text(
                    stringResource(R.string.online_metadata_batch_synthetic),
                    style = MaterialTheme.typography.labelLarge,
                    color = MaterialTheme.colorScheme.error,
                    modifier = Modifier.testTag(OnlineMetadataBatchSyntheticTag)
                )
            }
        }
        IconButton(onClick = onClose, modifier = Modifier.testTag(OnlineMetadataBatchCloseTag)) {
            Icon(
                Icons.Filled.Close,
                contentDescription = stringResource(if (isRunning) R.string.online_metadata_batch_hide else R.string.online_metadata_close)
            )
        }
    }
}

/** As the library calls it, which is how the user knows it. */
@Composable
internal fun groupName(group: OnlinePlanGroup): String = group.libraryTitle.ifBlank { stringResource(R.string.metadata_unknown_album) }

// --- Albums -------------------------------------------------------------------------------------------------

/** The albums and the one that is being worked on: side by side where there is room, and otherwise one after the other. */
@Composable
private fun BatchSongs(panes: BatchPanes, places: SaveableStateHolder) {
    val group = panes.group
    val page: @Composable (Modifier) -> Unit = { modifier ->
        if (group != null) {
            places.SaveableStateProvider("${panes.position.session}/${group.id}/${batchPage(panes, group)}") {
                BatchGroupPane(panes, group, modifier)
            }
        }
    }
    val groups: @Composable (Modifier) -> Unit = { modifier ->
        places.SaveableStateProvider("${panes.position.session}/groups") { BatchGroupsPane(panes, modifier) }
    }
    when {
        panes.isBesideGroups -> Row(Modifier.fillMaxSize()) {
            groups(Modifier.weight(0.38f).fillMaxHeight())
            VerticalDivider()
            Box(Modifier.weight(0.62f).fillMaxHeight()) {
                if (group != null) {
                    page(Modifier.fillMaxSize())
                } else {
                    Text(
                        stringResource(R.string.online_metadata_batch_choose_album),
                        style = MaterialTheme.typography.bodyLarge,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.align(Alignment.Center).padding(32.dp)
                    )
                }
            }
        }
        group != null -> page(Modifier.fillMaxSize())
        else -> groups(Modifier.fillMaxSize())
    }
}

/** Every album by itself, with how far it is. Opening one searches nothing, neither for it nor for the others. */
@Composable
private fun BatchGroupsPane(panes: BatchPanes, modifier: Modifier) {
    val state = panes.state
    LazyColumn(
        modifier = modifier.testTag(OnlineMetadataBatchGroupsTag),
        contentPadding = PanePadding,
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        if (panes.developmentNoticeRes != null) {
            item(key = "notice") { DevelopmentNotice(panes.developmentNoticeRes, OnlineMetadataSyntheticNoticeTag) }
        }
        item(key = "hint") {
            val open = panes.groups.count { groupProgress(it, state.written).isOpen }
            Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Text(stringResource(R.string.online_metadata_batch_groups_hint), style = MaterialTheme.typography.bodyMedium)
                if (open > 0) ArtworkNote(pluralStringResource(R.plurals.online_metadata_batch_groups_open, open, open))
            }
        }
        itemsIndexed(panes.groups, key = { _, group -> group.id }) { index, group ->
            ChoiceCard(
                selected = panes.isBesideGroups && panes.group === group,
                enabled = true,
                onClick = { panes.move { it.copy(group = group.id, choosing = null) } },
                modifier = Modifier.testTag(onlineMetadataBatchGroupTag(index))
            ) { GroupSummary(state, group) }
        }
        val songs = panes.songs
        if (songs.isNotEmpty()) {
            item(key = "shortcuts") {
                BatchShortcuts(
                    pluralStringResource(R.plurals.online_metadata_batch_scope_all, songs.size, songs.size),
                    "all", songs, state.canEdit, panes.act
                )
            }
        }
    }
}

@Composable
private fun GroupSummary(state: OnlineMetadataBatchWorkflowState, group: OnlinePlanGroup) {
    val progress = groupProgress(group, state.written)
    Text(groupName(group), style = MaterialTheme.typography.titleMedium)
    Text(
        stringResource(progress.labelRes),
        style = MaterialTheme.typography.labelLarge,
        color = if (progress.isOpen) MaterialTheme.colorScheme.tertiary else MaterialTheme.colorScheme.primary
    )
    ArtworkNote(pluralStringResource(R.plurals.song_count, group.files.size, group.files.size))
    if (group.isLookedUpAlone) ArtworkNote(stringResource(R.string.online_metadata_batch_looked_up))
    group.selectedRelease?.let { ArtworkNote(stringResource(R.string.online_metadata_batch_group_release, it.release.title)) }
    val written = state.selection.written.filter { it.plan.groupId == group.id }
    if (written.isNotEmpty()) ArtworkNote(changesText(written))
}

/** What is selected, as "2 songs · 5 changes". */
@Composable
internal fun changesText(songs: List<OnlineMetadataBatchSong>): String {
    val changes = songs.sumOf { it.comparison.selected.size }
    return pluralStringResource(R.plurals.song_count, songs.size, songs.size) + " · " +
        pluralStringResource(R.plurals.online_metadata_batch_changes, changes, changes)
}

/**
 * Decisions for all of [songs] at once, under the [title] that says which these are. Including songs and
 * selecting values are apart, as neither follows from the other, and each is offered only while it
 * changes something.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun BatchShortcuts(
    title: String,
    /** Tells the buttons of the different places apart. */
    scope: String,
    songs: List<OnlineMetadataBatchSong>,
    enabled: Boolean,
    act: (OnlineMetadataBatchWorkflow.() -> Unit) -> Unit
) {
    val files = remember(songs) { songs.mapTo(HashSet()) { it.key } }
    val useful = remember(songs) { usefulShortcuts(songs) }
    val included = songs.count { it.isIncluded }
    Surface(shape = MaterialTheme.shapes.large, color = MaterialTheme.colorScheme.surfaceContainer, modifier = Modifier.fillMaxWidth()) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(title, style = MaterialTheme.typography.titleSmall, modifier = Modifier.semantics { heading() })
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                listOf(true, false).forEach { include ->
                    val changesSomething = if (include) included < songs.size else included > 0
                    OutlinedButton(
                        onClick = { act { setIncluded(files, include) } },
                        enabled = enabled && changesSomething,
                        modifier = Modifier.heightIn(min = 48.dp).testTag(onlineMetadataBatchIncludeTag(scope, include))
                    ) {
                        val label = if (include) R.string.online_metadata_batch_include_all else R.string.online_metadata_batch_include_none
                        Text(stringResource(label))
                    }
                }
            }
            FieldShortcuts(scope, files, useful, enabled, act)
            Text(
                pluralStringResource(R.plurals.online_metadata_batch_included, songs.size, included, songs.size),
                style = MaterialTheme.typography.bodyMedium
            )
            ArtworkNote(stringResource(R.string.online_metadata_batch_both_needed))
            if (remember(songs) { songs.any { it.leavesChoicesToTheUser } }) {
                ArtworkNote(stringResource(R.string.online_metadata_select_left_to_user))
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun FieldShortcuts(
    scope: String,
    files: Set<String>,
    useful: Set<OnlineMetadataSelectionShortcut>,
    enabled: Boolean,
    act: (OnlineMetadataBatchWorkflow.() -> Unit) -> Unit
) {
    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        OnlineMetadataSelectionShortcut.entries.forEach { shortcut ->
            OutlinedButton(
                onClick = { act { selectFields(files, shortcut) } },
                enabled = enabled && shortcut in useful,
                modifier = Modifier.heightIn(min = 48.dp).testTag(onlineMetadataBatchShortcutTag(scope, shortcut))
            ) { Text(stringResource(shortcutRes(shortcut))) }
        }
    }
}

/** What is selected in all albums, and the next step. Always on screen, however long the lists are. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun BatchBar(panes: BatchPanes) {
    val state = panes.state
    val written = state.selection.written
    // The matches of the shown album are what is being decided, and comparing them comes before any review.
    val matched = panes.group?.takeIf { it.plan is OnlineMetadataPlanStatus.None && panes.choosing == null }
        ?.foundMatching?.files?.count { it.mapping != null && it.target.referenceKey !in state.written }
    Column(Modifier.fillMaxWidth().padding(horizontal = 20.dp, vertical = 8.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
        val message = decisionMessage(state)
        if (message != null) {
            Column(Modifier.heightIn(max = 120.dp).verticalScroll(rememberScrollState())) {
                ArtworkStatusMessage(message, OnlineMetadataBatchDecisionTag, busy = state.decision is OnlineMetadataBatchDecision.Reviewing)
                val affected = (state.decision as? OnlineMetadataBatchDecision.NotReviewed)?.files.orEmpty()
                    .mapNotNull { state.songs[it]?.title?.takeIf(String::isNotBlank) }.sorted()
                if (affected.isNotEmpty()) {
                    ArtworkNote(stringResource(R.string.online_metadata_batch_affected, affected.take(MAX_NAMED_SONGS).joinToString(", ")))
                }
            }
        }
        FlowRow(
            Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(12.dp),
            itemVerticalAlignment = Alignment.CenterVertically
        ) {
            Text(
                if (written.isEmpty()) stringResource(R.string.online_metadata_batch_nothing_selected) else changesText(written),
                style = MaterialTheme.typography.titleSmall,
                modifier = Modifier.testTag(OnlineMetadataBatchCountTag).semantics { liveRegion = LiveRegionMode.Polite }
            )
            if (matched != null) {
                Button(
                    onClick = { panes.group?.let { group -> panes.act { preparePlan(group.id) } } },
                    enabled = state.canEdit && matched > 0,
                    modifier = Modifier.testTag(OnlineMetadataBatchCompareButtonTag)
                ) { Text(pluralStringResource(R.plurals.online_metadata_batch_compare, matched, matched)) }
            }
            val reviewTag = Modifier.testTag(OnlineMetadataBatchReviewButtonTag)
            val label: @Composable () -> Unit = { Text(stringResource(R.string.online_metadata_review_action)) }
            when {
                matched == null ->
                    Button(onClick = { panes.act { review() } }, enabled = state.canReview, modifier = reviewTag) { label() }
                written.isNotEmpty() ->
                    OutlinedButton(onClick = { panes.act { review() } }, enabled = state.canReview, modifier = reviewTag) { label() }
            }
        }
    }
}

private const val MAX_NAMED_SONGS = 3

// --- One song by itself ----------------------------------------------------------------------------------------

/** The search for a single song, as far as it goes without writing: that is left to the plan. */
private fun lookupActions(act: (OnlineMetadataBatchWorkflow.() -> Unit) -> Unit) = OnlineMetadataSearchActions(
    onClose = { act { closeLookup() } },
    onSearch = { title, artist, album -> act { searchSong(title, artist, album) } },
    onCancelSearch = { act { cancelSongSearch() } },
    onMoreRecordings = { act { loadMoreRecordings() } },
    onSelectRecording = { act { selectRecording(it) } },
    onBackToRecordings = { act { clearRecording() } },
    onCancelReleases = { act { cancelReleasesOfRecording() } },
    onMoreReleases = { act { loadMoreReleasesOfRecording() } },
    onSelectRelease = { act { selectReleaseOfRecording(it) } },
    onBackToReleases = { act { clearReleaseOfRecording() } },
    onCancelTracks = { act { cancelTracksOfRecording() } },
    onSelectTrack = { act { selectTrack(it) } },
    onBackToTracks = { act { clearTrack() } },
    onSetSelected = { _, _ -> },
    onSelectFields = {},
    onReview = {},
    onAcknowledge = { _, _, _ -> },
    onConfirm = {},
    onDismissReview = {},
    onCancelWrite = {},
    onBackToComparison = {}
)

private fun goBackInLookup(lookup: OnlineMetadataSongLookup, act: (OnlineMetadataBatchWorkflow.() -> Unit) -> Unit) {
    when (onlineMetadataBack(OnlineMetadataWorkflowState(lookup.song, lookup.session))) {
        OnlineMetadataBack.TO_TRACKS -> act { clearTrack() }
        OnlineMetadataBack.TO_RELEASES -> act { clearReleaseOfRecording() }
        OnlineMetadataBack.TO_RECORDINGS -> act { clearRecording() }
        OnlineMetadataBack.CLOSE -> act { closeLookup() }
        // Only a write of its own would lead there, and there is none.
        OnlineMetadataBack.STAY, OnlineMetadataBack.STOP_WAITING, OnlineMetadataBack.TO_COMPARISON -> Unit
    }
}
