package io.github.rsgarrido.sazanami.ui.lyrics

import io.github.rsgarrido.sazanami.ui.state.playbackPlayPauseShowsPause
import io.github.rsgarrido.sazanami.ui.state.LocalPlaybackStatus

import androidx.compose.animation.animateColorAsState
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.animateScrollBy
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.scrollBy
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.MyLocation
import androidx.compose.material.icons.filled.Pause
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.contentColorFor
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.key
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.blur
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.semantics.text
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.nestedscroll.NestedScrollConnection
import androidx.compose.ui.input.nestedscroll.NestedScrollSource
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.positionChange
import coil.compose.AsyncImage
import io.github.rsgarrido.sazanami.R
import io.github.rsgarrido.sazanami.data.Song
import io.github.rsgarrido.sazanami.lyrics.LyricCueContent
import io.github.rsgarrido.sazanami.lyrics.KaraokeLineState
import io.github.rsgarrido.sazanami.lyrics.KaraokeResolver
import io.github.rsgarrido.sazanami.lyrics.LyricAnchorGeometry
import io.github.rsgarrido.sazanami.lyrics.LyricsAutoFollowController
import io.github.rsgarrido.sazanami.lyrics.LyricsCandidate
import io.github.rsgarrido.sazanami.lyrics.LyricsDocument
import io.github.rsgarrido.sazanami.lyrics.LyricsPlaybackUiState
import io.github.rsgarrido.sazanami.lyrics.LyricsScrollRequest
import io.github.rsgarrido.sazanami.lyrics.LyricsUnavailableReason
import io.github.rsgarrido.sazanami.lyrics.LyricsSourceIssue
import io.github.rsgarrido.sazanami.lyrics.StaticLyricLine
import io.github.rsgarrido.sazanami.lyrics.generateLyricsNameCandidates
import io.github.rsgarrido.sazanami.lyrics.calculateLyricAnchorScrollDelta
import io.github.rsgarrido.sazanami.lyrics.toLyricsIdentity
import io.github.rsgarrido.sazanami.ui.player.PlayerLyricsTransitionState
import io.github.rsgarrido.sazanami.ui.readableContentWidth
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import kotlinx.coroutines.flow.StateFlow
import kotlin.math.abs

const val LyricsScreenTag = "lyrics_screen"
const val LyricsListTag = "lyrics_list"
const val LyricsReturnTag = "lyrics_return_to_current"
const val LyricsBackTag = "lyrics_back"
const val LyricsPlayPauseTag = "lyrics_play_pause"
const val LyricsHeaderTag = "lyrics_header"
const val LyricsActionsTag = "lyrics_actions"
internal const val LyricsSyntheticLabelTag = "lyrics_synthetic_label"
internal const val LyricsHeaderDragTag = "lyrics_header_drag"

@Composable
fun LyricsScreen(
    state: LyricsPlaybackUiState,
    isPlaying: Boolean,
    transitionState: PlayerLyricsTransitionState,
    interactive: Boolean,
    onBack: () -> Unit,
    onPlayPause: () -> Unit,
    onSeek: (Int) -> Unit,
    onSuspendAutoFollow: () -> Unit,
    onReturnToCurrentLine: () -> Unit,
    onRescan: () -> Unit,
    onOpenSettings: () -> Unit,
    modifier: Modifier = Modifier,
    colors: LyricsColors? = null
) {
    val song = state.songOrNull() ?: return
    var surfaceHeightPx by remember { mutableIntStateOf(1) }
    // Null unless online lyrics exist in this build and are authorized; opening sends nothing.
    val onSearchOnline = rememberOnlineLyricsSearchAction(song)

    Box(
        modifier = modifier
            .fillMaxSize()
            .onSizeChanged { surfaceHeightPx = it.height.coerceAtLeast(1) }
            .pointerInput(Unit) {
                awaitPointerEventScope {
                    while (true) {
                        // A full-size pointer node keeps lower siblings out of the hit path.
                        // Observe at Final so child controls retain ownership of their events.
                        awaitPointerEvent(PointerEventPass.Final)
                    }
                }
            }
            .background(colors?.background ?: MaterialTheme.colorScheme.surface)
            .testTag(LyricsScreenTag)
    ) {
        LyricsArtworkBackground(song, colors)

        Column(modifier = Modifier.fillMaxSize().windowInsetsPadding(
            WindowInsets.safeDrawing.only(WindowInsetsSides.Horizontal)
        )) {
            LyricsHeader(
                song = song,
                isPlaying = isPlaying,
                transitionState = transitionState,
                surfaceHeightPx = surfaceHeightPx,
                interactive = interactive,
                onBack = onBack,
                onPlayPause = onPlayPause,
                onEditLyrics = LocalLyricsEditor.current?.let { editor -> { editor.open(song, when (state) {
                    is LyricsPlaybackUiState.Synced -> state.sourcedLyrics
                    is LyricsPlaybackUiState.Unsynced -> state.sourcedLyrics
                    else -> null
                }) } },
                hasLyrics = state is LyricsPlaybackUiState.Synced || state is LyricsPlaybackUiState.Unsynced,
                onSearchOnline = onSearchOnline,
                colors = colors,
                modifier = Modifier
                    .fillMaxWidth()
                    .windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.Top))
            )

            // Outside the lyrics, so it stays in view and never takes part in following them.
            if (state.showsSyntheticLyrics()) SyntheticLyricsLabel(colors)

            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .weight(1f)
                    .readableContentWidth()
            ) {
                when (state) {
                    is LyricsPlaybackUiState.Loading -> LyricsLoading(colors)
                    is LyricsPlaybackUiState.Synced -> key(state.song.toLyricsIdentity(), state.lyrics,
                        state.sourcedLyrics?.source?.stableId, state.sourcedLyrics?.revision) {
                        SyncedLyricsList(
                            state = state,
                            onSeek = onSeek,
                            onSuspendAutoFollow = onSuspendAutoFollow,
                            onReturnToCurrentLine = onReturnToCurrentLine,
                            interactive = interactive,
                            colors = colors
                        )
                    }
                    is LyricsPlaybackUiState.Unsynced -> UnsyncedLyricsList(state.lyrics, colors)
                    is LyricsPlaybackUiState.Unavailable -> LyricsUnavailable(
                        song = state.song,
                        reason = state.reason,
                        onRescan = onRescan,
                        onOpenSettings = onOpenSettings,
                        onSearchOnline = onSearchOnline,
                        colors = colors
                    )
                    LyricsPlaybackUiState.Hidden -> Unit
                }
            }
        }
    }
}

/** Whether the lyrics shown are made-up ones saved from a debug build's synthetic source. */
internal fun LyricsPlaybackUiState.showsSyntheticLyrics(): Boolean = when (this) {
    is LyricsPlaybackUiState.Synced -> sourcedLyrics?.isSynthetic == true
    is LyricsPlaybackUiState.Unsynced -> sourcedLyrics?.isSynthetic == true
    else -> false
}

@Composable
private fun SyntheticLyricsLabel(colors: LyricsColors?) {
    Text(
        text = stringResource(R.string.lyrics_synthetic_label),
        color = colors?.foreground ?: Color.White,
        style = MaterialTheme.typography.labelLarge,
        modifier = Modifier
            .readableContentWidth()
            .fillMaxWidth()
            .padding(horizontal = 28.dp, vertical = 8.dp)
            .testTag(LyricsSyntheticLabelTag)
    )
}

@Composable
private fun Modifier.lyricsHeaderCloseGesture(
    transitionState: PlayerLyricsTransitionState,
    interactive: Boolean,
    surfaceHeightPx: Int
): Modifier {
    val canStart by rememberUpdatedState(interactive)
    val height by rememberUpdatedState(surfaceHeightPx)
    // The transition disables new input partway through a drag. Keep the pointer node
    // attached so the gesture that crossed that gate still receives release or cancellation.
    return pointerInput(transitionState) {
        awaitEachGesture {
            val down = awaitFirstDown()
            if (!canStart || transitionState.isDragging) return@awaitEachGesture
            val dragHeight = height.toFloat()
            val slop = viewConfiguration.touchSlop
            var totalDelta = Offset.Zero
            var ownsGesture = false
            var released = false
            try {
                while (true) {
                    val change = awaitPointerEvent().changes.firstOrNull { it.id == down.id } ?: break
                    if (change.isConsumed) break
                    if (!change.pressed) {
                        released = true
                        break
                    }
                    val delta = change.positionChange()
                    if (ownsGesture) {
                        if (!transitionState.isDragging) break
                        transitionState.dragClosingBy(delta.y, dragHeight)
                    } else {
                        if (!canStart || transitionState.isDragging) break
                        totalDelta += delta
                        if (maxOf(abs(totalDelta.x), abs(totalDelta.y)) <= slop) continue
                        if (totalDelta.y <= abs(totalDelta.x)) break
                        ownsGesture = true
                        transitionState.beginClosingDrag()
                        transitionState.dragClosingBy(totalDelta.y - slop, dragHeight)
                    }
                    change.consume()
                }
            } finally {
                if (ownsGesture && transitionState.isDragging) {
                    if (released) transitionState.settleClosing(0f) else transitionState.cancelClosingDrag()
                }
            }
        }
    }
}

@Composable
private fun LyricsArtworkBackground(song: Song, colors: LyricsColors?) {
    val scrim = colors?.background ?: Color.Black
    AsyncImage(
        model = song.displayArtworkUri,
        contentDescription = null,
        contentScale = ContentScale.Crop,
        modifier = Modifier
            .fillMaxSize()
            .blur(44.dp)
    )
    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(
                Brush.verticalGradient(
                    listOf(
                        scrim.copy(alpha = colors?.backdropTopAlpha ?: 0.78f),
                        scrim.copy(alpha = colors?.backdropMiddleAlpha ?: 0.64f),
                        scrim.copy(alpha = colors?.backdropBottomAlpha ?: 0.88f)
                    )
                )
            )
    )
}

@Composable
private fun LyricsHeader(
    song: Song,
    isPlaying: Boolean,
    transitionState: PlayerLyricsTransitionState,
    surfaceHeightPx: Int,
    interactive: Boolean,
    onBack: () -> Unit,
    onPlayPause: () -> Unit,
    onEditLyrics: (() -> Unit)?,
    hasLyrics: Boolean,
    onSearchOnline: (() -> Unit)?,
    colors: LyricsColors?,
    modifier: Modifier = Modifier
) {
    val playbackStateDescription = LocalPlaybackStatus.current
        ?: stringResource(if (isPlaying) R.string.lyrics_playing else R.string.lyrics_paused)
    Row(
        modifier = modifier
            .testTag(LyricsHeaderTag)
            .background(
                Brush.verticalGradient(
                    listOf((colors?.background ?: Color.Black).copy(alpha = colors?.headerScrimAlpha ?: 0.58f), Color.Transparent)
                )
            )
            .padding(horizontal = 8.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        IconButton(
            onClick = onBack,
            enabled = interactive,
            modifier = Modifier.testTag(LyricsBackTag)
        ) {
            Icon(
                Icons.AutoMirrored.Filled.ArrowBack,
                contentDescription = stringResource(R.string.lyrics_close),
                tint = (colors?.foreground ?: Color.White)
            )
        }

        Row(
            modifier = Modifier.weight(1f)
                .testTag(LyricsHeaderDragTag)
                .lyricsHeaderCloseGesture(transitionState, interactive, surfaceHeightPx),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Surface(
                shape = RoundedCornerShape(8.dp),
                color = (colors?.foreground ?: Color.White).copy(alpha = 0.1f),
                modifier = Modifier.size(46.dp)
            ) {
                AsyncImage(
                    model = song.displayArtworkUri,
                    contentDescription = stringResource(R.string.lyrics_album_artwork),
                    contentScale = ContentScale.Crop
                )
            }

            Column(Modifier.weight(1f).padding(horizontal = 12.dp)) {
                Text(
                    text = song.title.ifBlank { song.displayName },
                    color = (colors?.foreground ?: Color.White),
                    style = MaterialTheme.typography.titleMedium,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                Text(
                    text = song.artist.ifBlank { stringResource(R.string.lyrics_unknown_artist) },
                    color = (colors?.foreground ?: Color.White).copy(alpha = colors?.secondaryTextAlpha ?: 0.7f),
                    style = MaterialTheme.typography.bodyMedium,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
        }

        IconButton(
            onClick = onPlayPause,
            enabled = interactive,
            modifier = Modifier
                .testTag(LyricsPlayPauseTag)
                .semantics {
                    stateDescription = playbackStateDescription
                }
        ) {
            Icon(
                imageVector = if (playbackPlayPauseShowsPause(isPlaying)) Icons.Default.Pause else Icons.Default.PlayArrow,
                contentDescription = stringResource(if (playbackPlayPauseShowsPause(isPlaying)) R.string.lyrics_pause else R.string.lyrics_play),
                tint = (colors?.foreground ?: Color.White)
            )
        }
        if (onEditLyrics != null || onSearchOnline != null) {
            var menuOpen by remember { mutableStateOf(false) }
            Box {
                IconButton(onClick = { menuOpen = true }, enabled = interactive, modifier = Modifier.testTag(LyricsActionsTag)) {
                    Icon(Icons.Default.MoreVert, stringResource(R.string.lyrics_editor_actions), tint = colors?.foreground ?: Color.White)
                }
                DropdownMenu(expanded = menuOpen, onDismissRequest = { menuOpen = false }) {
                    if (onEditLyrics != null) {
                        DropdownMenuItem(text = { Text(stringResource(if (hasLyrics) R.string.lyrics_editor_edit else R.string.lyrics_editor_create)) },
                            onClick = { menuOpen = false; onEditLyrics() })
                    }
                    if (onSearchOnline != null) {
                        DropdownMenuItem(text = { Text(stringResource(R.string.online_lyrics_search_entry)) },
                            onClick = { menuOpen = false; onSearchOnline() })
                    }
                }
            }
        }
    }
}

@Composable
private fun androidx.compose.foundation.layout.BoxScope.BoxScopeSyncedReturnAction(
    visible: Boolean,
    onClick: () -> Unit,
    colors: LyricsColors?
) {
    if (!visible) return
    val container = (colors?.returnContainer ?: MaterialTheme.colorScheme.primaryContainer).copy(alpha = 0.94f)
    Surface(
        shape = RoundedCornerShape(24.dp),
        color = container,
        contentColor = colors?.returnContent ?: contentColorFor(container),
        shadowElevation = 6.dp,
        modifier = Modifier
            .align(Alignment.BottomCenter)
            .navigationBarsPadding()
            .padding(bottom = 22.dp)
            .testTag(LyricsReturnTag)
            .clickable(onClick = onClick)
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 16.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Icon(Icons.Default.MyLocation, contentDescription = null)
            Spacer(Modifier.width(8.dp))
            Text(stringResource(R.string.lyrics_return_to_current), fontWeight = FontWeight.Medium)
        }
    }
}

@Composable
private fun SyncedLyricsList(
    state: LyricsPlaybackUiState.Synced,
    onSeek: (Int) -> Unit,
    onSuspendAutoFollow: () -> Unit,
    onReturnToCurrentLine: () -> Unit,
    interactive: Boolean,
    colors: LyricsColors?
) {
    val groups = remember(state.lyrics) { state.lyrics.toDisplayGroups() }
    val groupIndices = remember(groups) { groups.mapIndexed { index, group -> group.timestampMs to index }.toMap() }
    val displayedActiveTimestamp = state.activeGroup?.timestampMs
    val activeIndex = displayedActiveTimestamp?.let { groupIndices[it] }
    val listState = rememberLazyListState()
    val followController = remember { LyricsAutoFollowController() }
    var handledFollowRequest by remember { mutableLongStateOf(state.followRequestId) }
    var viewportHeight by remember { mutableIntStateOf(0) }
    val density = LocalDensity.current
    val anchorTolerancePx = with(density) { 6.dp.toPx() }
    val topPadding = with(density) {
        (viewportHeight * 0.42f).toDp().coerceAtLeast(34.dp)
    }
    val bottomPadding = with(density) {
        (viewportHeight * 0.55f).toDp().coerceAtLeast(180.dp)
    }
    val currentSuspendCallback by rememberUpdatedState(onSuspendAutoFollow)
    val nestedScrollConnection = remember {
        object : NestedScrollConnection {
            override fun onPreScroll(available: Offset, source: NestedScrollSource): Offset {
                if (source == NestedScrollSource.UserInput && available.y != 0f) {
                    followController.onUserScroll()
                    currentSuspendCallback()
                }
                return Offset.Zero
            }
        }
    }

    val anchorRevision = remember(viewportHeight, groups) {
        viewportHeight to groups.map { it.timestampMs }
    }
    LaunchedEffect(activeIndex, state.autoFollowEnabled, state.followRequestId, anchorRevision) {
        val explicitReturn = handledFollowRequest != state.followRequestId
        handledFollowRequest = state.followRequestId
        if (!state.autoFollowEnabled) {
            followController.onUserScroll()
            return@LaunchedEffect
        }
        val request = if (explicitReturn || !followController.isEnabled)
            followController.returnToCurrent(activeIndex)
        else followController.onActiveItemChanged(activeIndex, anchorRevision)
        request?.let {
            listState.anchorItem(it, anchorTolerancePx)
        }
    }

    Box(modifier = Modifier.fillMaxSize()) {
        LazyColumn(
            state = listState,
            contentPadding = PaddingValues(top = topPadding, bottom = bottomPadding),
            verticalArrangement = Arrangement.spacedBy(22.dp),
            modifier = Modifier
                .fillMaxSize()
                .nestedScroll(nestedScrollConnection)
                .onSizeChanged { viewportHeight = it.height }
                .testTag(LyricsListTag)
            ,
            userScrollEnabled = interactive
        ) {
            itemsIndexed(
                items = groups,
                key = { _, group -> "${group.timestampMs}:${group.firstCueIndex}" }
            ) { index, group ->
                val isActive = index == activeIndex
                val isPast = displayedActiveTimestamp != null &&
                        group.timestampMs < displayedActiveTimestamp
                SyncedLyricRow(
                    colors = colors,
                    group = group,
                    isActive = isActive,
                    isPast = isPast,
                    karaoke = if (isActive) state.karaoke else null,
                    enabled = interactive,
                    onClick = remember(group.timestampMs, onSeek, onReturnToCurrentLine) { {
                        onSeek(group.timestampMs.coerceAtMost(Int.MAX_VALUE.toLong()).toInt())
                        onReturnToCurrentLine()
                    } }
                )
            }
        }

        BoxScopeSyncedReturnAction(
            colors = colors,
            visible = !state.autoFollowEnabled,
            onClick = onReturnToCurrentLine
        )
    }
}

@Composable
private fun SyncedLyricRow(
    group: LyricsDisplayGroup,
    isActive: Boolean,
    isPast: Boolean,
    karaoke: StateFlow<List<KaraokeLineState>>?,
    enabled: Boolean,
    onClick: () -> Unit,
    colors: LyricsColors?
) {
    val currentLyricDescription = stringResource(R.string.lyrics_current_lyric)
    val seekDescription = stringResource(R.string.lyrics_seek_to_lyric)
    val lyricActionDescription = stringResource(R.string.lyrics_line_seek_description,
        group.lines.joinToString(" ") { it.text })
    val foreground = colors?.foreground ?: Color.White
    val accent = colors?.foreground ?: MaterialTheme.colorScheme.primary
    val wordStyles = remember(foreground, accent) { KaraokeTextStyles(
        // Constant font metrics prevent word transitions from changing wrapping or row height.
        upcoming = SpanStyle(color = foreground.copy(alpha = 0.62f), fontWeight = FontWeight.SemiBold, textDecoration = TextDecoration.None),
        completed = SpanStyle(color = foreground.copy(alpha = 0.88f), fontWeight = FontWeight.SemiBold, textDecoration = TextDecoration.None),
        active = SpanStyle(color = accent, fontWeight = FontWeight.SemiBold, textDecoration = TextDecoration.Underline)
    ) }
    val wordProgress = if (karaoke != null) karaoke.collectAsStateWithLifecycle().value else emptyList()
    val displayedText = remember(group, wordProgress, wordStyles) { buildKaraokeText(group.lines, wordProgress, wordStyles) }
    val color by animateColorAsState(
        targetValue = when {
            isActive -> (colors?.foreground ?: Color.White)
            isPast -> (colors?.foreground ?: Color.White).copy(alpha = colors?.pastLineAlpha ?: 0.58f)
            else -> (colors?.foreground ?: Color.White).copy(alpha = colors?.upcomingLineAlpha ?: 0.38f)
        },
        label = stringResource(R.string.lyrics_emphasis)
    )
    Text(
        text = displayedText,
        color = color,
        fontSize = if (isActive) 24.sp else 20.sp,
        lineHeight = if (isActive) 32.sp else 29.sp,
        fontWeight = if (isActive) FontWeight.SemiBold else FontWeight.Normal,
        modifier = Modifier
            .fillMaxWidth()
            .clickable(
                enabled = enabled,
                interactionSource = remember { MutableInteractionSource() },
                indication = null,
                onClick = onClick
            )
            .semantics {
                // Keep accessibility text stable across styling-only word updates. No live region
                // or per-word nodes; the rendered AnnotatedString remains available to text layout.
                text = AnnotatedString(group.text)
                role = Role.Button
                selected = isActive
                if (isActive) stateDescription = currentLyricDescription
                contentDescription = lyricActionDescription
                onClick(label = seekDescription) {
                    onClick()
                    true
                }
            }
            .padding(horizontal = 28.dp, vertical = 4.dp)
    )
}

@Composable
private fun UnsyncedLyricsList(document: LyricsDocument.Unsynced, colors: LyricsColors?) {
    Column(modifier = Modifier.fillMaxSize().windowInsetsPadding(
        WindowInsets.safeDrawing.only(WindowInsetsSides.Bottom)
    )) {
        Text(
            text = stringResource(R.string.lyrics_unsynced),
            color = (colors?.foreground ?: Color.White).copy(alpha = colors?.secondaryTextAlpha ?: 0.62f),
            style = MaterialTheme.typography.labelLarge,
            modifier = Modifier.padding(horizontal = 28.dp, vertical = 10.dp)
        )
        LazyColumn(
            contentPadding = PaddingValues(horizontal = 28.dp, vertical = 18.dp),
            verticalArrangement = Arrangement.spacedBy(18.dp),
            modifier = Modifier
                .fillMaxSize()
                .testTag(LyricsListTag)
        ) {
            itemsIndexed(
                items = document.lines,
                key = { index, _ -> index }
            ) { _, line: StaticLyricLine ->
                Text(
                    text = line.text.ifEmpty { " " },
                    color = (colors?.foreground ?: Color.White).copy(alpha = colors?.secondaryTextAlpha ?: 0.78f),
                    fontSize = 20.sp,
                    lineHeight = 29.sp
                )
            }
        }
    }
}

@Composable
private fun LyricsLoading(colors: LyricsColors?) {
    Box(
        modifier = Modifier
            .fillMaxSize()
            .testTag("lyrics_loading"),
        contentAlignment = Alignment.Center
    ) {
        Column(horizontalAlignment = Alignment.CenterHorizontally) {
            CircularProgressIndicator(color = (colors?.foreground ?: Color.White))
            Spacer(Modifier.height(14.dp))
            Text(stringResource(R.string.lyrics_loading), color = (colors?.foreground ?: Color.White).copy(alpha = colors?.secondaryTextAlpha ?: 0.76f))
        }
    }
}

@Composable
@OptIn(ExperimentalLayoutApi::class)
private fun LyricsUnavailable(
    song: Song,
    reason: LyricsUnavailableReason,
    onRescan: () -> Unit,
    onOpenSettings: () -> Unit,
    onSearchOnline: (() -> Unit)?,
    colors: LyricsColors?
) {
    val content = unavailableContent(song, reason)
    Box(
        modifier = Modifier
            .fillMaxSize()
            .windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.Bottom))
            .padding(30.dp)
            .testTag("lyrics_unavailable"),
        contentAlignment = Alignment.Center
    ) {
        Column(
            modifier = Modifier.verticalScroll(rememberScrollState()),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Text(
                text = stringResource(content.titleRes),
                color = (colors?.foreground ?: Color.White),
                style = MaterialTheme.typography.headlineSmall,
                fontWeight = FontWeight.SemiBold
            )
            Text(
                text = content.detailArg?.let { stringResource(content.detailRes, it) }
                    ?: stringResource(content.detailRes),
                color = (colors?.foreground ?: Color.White).copy(alpha = colors?.secondaryTextAlpha ?: 0.7f),
                style = MaterialTheme.typography.bodyLarge
            )
            content.candidates.forEach { candidate ->
                Text(
                    text = if (candidate.relativeDirectory.isBlank()) candidate.displayName
                        else stringResource(R.string.lyrics_candidate_path,
                            candidate.displayName, candidate.relativeDirectory),
                    color = (colors?.foreground ?: Color.White).copy(alpha = colors?.secondaryTextAlpha ?: 0.62f),
                    style = MaterialTheme.typography.bodySmall,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis
                )
            }
            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(10.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                if (content.canRescan) {
                    Button(onClick = onRescan) {
                        Icon(Icons.Default.Refresh, contentDescription = null)
                        Spacer(Modifier.width(6.dp))
                        Text(stringResource(R.string.lyrics_rescan))
                    }
                }
                Button(onClick = onOpenSettings) {
                    Icon(Icons.Default.Settings, contentDescription = null)
                    Spacer(Modifier.width(6.dp))
                    Text(stringResource(R.string.lyrics_settings))
                }
                if (onSearchOnline != null) {
                    Button(onClick = onSearchOnline) {
                        Icon(Icons.Default.Search, contentDescription = null)
                        Spacer(Modifier.width(6.dp))
                        Text(stringResource(R.string.online_lyrics_search_entry))
                    }
                }
            }
        }
    }
}

private data class LyricsDisplayGroup(
    val timestampMs: Long,
    val firstCueIndex: Int,
    val lines: List<KaraokeTextLine>
) {
    val text = lines.joinToString("\n") { it.text }
}

private fun LyricsDocument.Synced.toDisplayGroups(): List<LyricsDisplayGroup> =
    cues.withIndex()
        .groupBy { it.value.timestampMs }
        .mapNotNull { (timestamp, indexedCues) ->
            val lines = indexedCues.mapNotNull { indexed ->
                (indexed.value.content as? LyricCueContent.Text)?.text?.let {
                    KaraokeTextLine(indexed.index, it, KaraokeResolver.prepare(indexed.value))
                }
            }
            lines.takeIf { it.isNotEmpty() }?.let {
                LyricsDisplayGroup(timestamp, indexedCues.first().index, it)
            }
        }

private suspend fun androidx.compose.foundation.lazy.LazyListState.anchorItem(
    request: LyricsScrollRequest,
    tolerancePx: Float
) {
    if (request.itemIndex < 0) return
    if (layoutInfo.visibleItemsInfo.none { it.index == request.itemIndex }) {
        scrollToItem(request.itemIndex)
        withFrameNanos { }
    }

    repeat(MAX_ANCHOR_CORRECTION_PASSES) { pass ->
        val currentLayout = layoutInfo
        val item = currentLayout.visibleItemsInfo
            .firstOrNull { it.index == request.itemIndex }
            ?: return
        val correction = calculateLyricAnchorScrollDelta(
            geometry = LyricAnchorGeometry(
                viewportStartPx = currentLayout.viewportStartOffset,
                viewportEndPx = currentLayout.viewportEndOffset,
                itemOffsetPx = item.offset,
                itemSizePx = item.size
            ),
            tolerancePx = tolerancePx
        )
        if (correction == 0f) return

        if (request.animate && pass == 0) {
            animateScrollBy(correction)
        } else {
            scrollBy(correction)
        }
        withFrameNanos { }
    }
}

private const val MAX_ANCHOR_CORRECTION_PASSES = 3

private data class UnavailableContent(
    val titleRes: Int,
    val detailRes: Int,
    val canRescan: Boolean,
    val detailArg: String? = null,
    val candidates: List<LyricsCandidate> = emptyList()
)

private fun unavailableContent(
    song: Song,
    reason: LyricsUnavailableReason
): UnavailableContent = when (reason) {
    is LyricsUnavailableReason.SourcesUnavailable -> {
        val kinds = reason.issues.map { it.kind }.toSet()
        val detail = when {
            LyricsSourceIssue.Kind.AMBIGUOUS in kinds -> R.string.lyrics_sources_ambiguous
            LyricsSourceIssue.Kind.PERMISSION_DENIED in kinds -> R.string.lyrics_sources_permission
            LyricsSourceIssue.Kind.INPUT_LIMIT in kinds -> R.string.lyrics_sources_too_large
            kinds.any { it in setOf(LyricsSourceIssue.Kind.READ_FAILURE, LyricsSourceIssue.Kind.METADATA_FAILURE,
                LyricsSourceIssue.Kind.LOOKUP_FAILURE, LyricsSourceIssue.Kind.SCAN_FAILURE) } -> R.string.lyrics_sources_read_error
            LyricsSourceIssue.Kind.INVALID_LYRICS in kinds -> R.string.lyrics_sources_invalid
            LyricsSourceIssue.Kind.UNSUPPORTED_ACCESS in kinds -> R.string.lyrics_sources_access
            LyricsSourceIssue.Kind.UNSUPPORTED_TIMING in kinds -> R.string.lyrics_sources_timing
            LyricsSourceIssue.Kind.UNSUPPORTED_FORMAT in kinds -> R.string.lyrics_sources_format
            else -> R.string.lyrics_sources_missing
        }
        UnavailableContent(R.string.lyrics_sources_unavailable, detail, canRescan = true,
            candidates = reason.issues.flatMap { it.externalCandidates }.take(5))
    }
    LyricsUnavailableReason.NoRootsConfigured -> UnavailableContent(
        titleRes = R.string.lyrics_no_folder,
        detailRes = R.string.lyrics_no_folder_detail,
        canRescan = false
    )
    LyricsUnavailableReason.NotFound -> UnavailableContent(
        titleRes = R.string.lyrics_not_found,
        detailRes = R.string.lyrics_tried_names,
        detailArg = generateLyricsNameCandidates(song.toLyricsIdentity())
            .take(4).joinToString("\n") { "${it.displayStem}.lrc" },
        canRescan = true
    )
    is LyricsUnavailableReason.Ambiguous -> UnavailableContent(
        titleRes = R.string.lyrics_multiple_matches,
        detailRes = R.string.lyrics_multiple_matches_detail,
        canRescan = true,
        candidates = reason.candidates.take(5)
    )
    is LyricsUnavailableReason.PermissionLost -> UnavailableContent(
        titleRes = R.string.lyrics_folder_access_unavailable,
        detailRes = R.string.lyrics_folder_access_detail,
        canRescan = true
    )
    is LyricsUnavailableReason.RootScanError -> UnavailableContent(
        titleRes = R.string.lyrics_folder_scan_failed,
        detailRes = R.string.lyrics_folder_scan_detail,
        canRescan = true
    )
    is LyricsUnavailableReason.StaleFile -> UnavailableContent(
        titleRes = R.string.lyrics_file_moved,
        detailRes = R.string.lyrics_file_moved_detail,
        canRescan = true
    )
    is LyricsUnavailableReason.ReadError -> UnavailableContent(
        titleRes = R.string.lyrics_file_read_failed,
        detailRes = R.string.lyrics_file_read_detail,
        canRescan = true
    )
    is LyricsUnavailableReason.InvalidLyrics -> UnavailableContent(
        titleRes = R.string.lyrics_file_invalid,
        detailRes = R.string.lyrics_file_invalid_detail,
        detailArg = reason.documentUri.substringAfterLast('/'),
        canRescan = true
    )
}

private fun LyricsPlaybackUiState.songOrNull(): Song? = when (this) {
    LyricsPlaybackUiState.Hidden -> null
    is LyricsPlaybackUiState.Loading -> song
    is LyricsPlaybackUiState.Synced -> song
    is LyricsPlaybackUiState.Unsynced -> song
    is LyricsPlaybackUiState.Unavailable -> song
}

internal fun shouldCloseLyricsFromHeader(
    dragDistancePx: Float,
    velocityY: Float
): Boolean = dragDistancePx >= 180f || velocityY >= 1_200f
