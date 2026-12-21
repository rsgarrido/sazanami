package io.github.rsgarrido.sazanami.ui.playlist

import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.spring
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.scrollBy
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.DragHandle
import androidx.compose.material3.Icon
import androidx.compose.material3.ListItem
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import coil.compose.AsyncImage
import io.github.rsgarrido.sazanami.R
import io.github.rsgarrido.sazanami.data.PlaylistOrderChange
import io.github.rsgarrido.sazanami.data.PlaylistSong
import io.github.rsgarrido.sazanami.ui.AppShellAccent
import io.github.rsgarrido.sazanami.ui.AppShellTypography
import io.github.rsgarrido.sazanami.ui.library.LibraryFastScrollOptions
import io.github.rsgarrido.sazanami.ui.library.LibraryFastScrollRailWidth
import io.github.rsgarrido.sazanami.ui.library.LibraryFastScrollViewport
import kotlinx.coroutines.flow.collectLatest
import kotlin.math.abs
import kotlin.math.roundToInt
import kotlin.math.sign

private class PlaylistDrag(
    val rows: List<PlaylistSong>,
    val startIndex: Int,
    val rowHeight: Int,
    val grabOffset: Float,
    initialY: Float
) {
    val row: PlaylistSong = rows[startIndex]
    val originalOrder = rows.map(PlaylistSong::playlistSongId)
    val order = PlaylistDragOrder(originalOrder, startIndex)
    var pointerY by mutableFloatStateOf(initialY)
    var targetIndex by mutableIntStateOf(startIndex)
}

@Composable
internal fun PlaylistReorderSongList(
    playlistSongRows: List<PlaylistSong>,
    onOrderCommitted: (PlaylistOrderChange) -> Unit,
    bottomContentPadding: Dp,
    modifier: Modifier = Modifier
) {
    val persistedRows = remember(playlistSongRows) {
        playlistSongRows.sortedWith(compareBy(PlaylistSong::position, PlaylistSong::playlistSongId))
    }
    val latestRows by rememberUpdatedState(persistedRows)
    val latestCommit by rememberUpdatedState(onOrderCommitted)
    val listState = rememberLazyListState()
    var activeDrag by remember { mutableStateOf<PlaylistDrag?>(null) }
    val haptics = LocalHapticFeedback.current
    val density = LocalDensity.current
    val hysteresis = with(density) { 6.dp.toPx() }
    val edgeSize = with(density) { 72.dp.toPx() }
    val maxScrollSpeed = with(density) { 720.dp.toPx() }
    val bottomPaddingPx = with(density) { bottomContentPadding.toPx() }
    val viewport = remember { arrayOfNulls<LayoutCoordinates>(1) }
    val handles = remember { mutableMapOf<Long, LayoutCoordinates>() }

    fun moveAcrossRows(drag: PlaylistDrag, direction: Int) {
        val layout = listState.layoutInfo
        val targetIndex = drag.order.crossVisibleItems(
            drag.targetIndex, direction, drag.pointerY - drag.grabOffset + drag.rowHeight / 2f,
            layout.viewportStartOffset, layout.visibleItemsInfo, hysteresis
        )
        if (targetIndex == drag.targetIndex) return
        val first = layout.visibleItemsInfo.firstOrNull { it.index == listState.firstVisibleItemIndex }
        drag.targetIndex = targetIndex

        // Keep the viewport in place when LazyColumn would anchor it to the moving occurrence.
        if (targetIndex == 0 && !listState.canScrollBackward) {
            listState.requestScrollToItem(0)
        } else if (first != null && first.key == drag.row.playlistSongId) {
            val stationary = layout.visibleItemsInfo.firstOrNull { it.index > first.index }
            val stationaryId = stationary?.key as? Long
            if (stationary != null && stationaryId != null) {
                val index = drag.order.indexOf(stationaryId, targetIndex)
                if (index >= 0) listState.requestScrollToItem(index, -stationary.offset)
            }
        }
    }

    fun edgeVelocity(drag: PlaylistDrag): Float {
        val bottom = (listState.layoutInfo.viewportSize.height - bottomPaddingPx).coerceAtLeast(1f)
        val zone = minOf(edgeSize, bottom / 3f)
        val y = drag.pointerY
        val proximity = when {
            y < zone && listState.canScrollBackward -> (y - zone) / zone
            y > bottom - zone && listState.canScrollForward -> (y - (bottom - zone)) / zone
            else -> 0f
        }
        return proximity.coerceIn(-1f, 1f) * maxScrollSpeed
    }

    val drag = activeDrag
    LaunchedEffect(drag, edgeSize, maxScrollSpeed, bottomPaddingPx) {
        if (drag == null) return@LaunchedEffect
        snapshotFlow { edgeVelocity(drag) != 0f }.collectLatest { nearEdge ->
            if (!nearEdge) return@collectLatest
            var previousFrame = withFrameNanos { it }
            while (activeDrag === drag) {
                val frame = withFrameNanos { it }
                if (activeDrag !== drag) break
                val seconds = (frame - previousFrame).coerceAtMost(32_000_000L) / 1_000_000_000f
                previousFrame = frame
                val velocity = edgeVelocity(drag)
                if (velocity == 0f) break
                val distance = velocity.sign * (abs(velocity) * seconds).coerceAtLeast(1f)
                val consumed = listState.scrollBy(distance)
                if (activeDrag !== drag || consumed == 0f) break
                moveAcrossRows(drag, consumed.sign.toInt())
            }
        }
    }

    Column(modifier.fillMaxSize()) {
        Text(
            text = stringResource(R.string.playlist_reorder_instruction),
            modifier = Modifier.padding(horizontal = 16.dp, vertical = 10.dp),
            style = AppShellTypography.SongSubtitle,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
        // The sibling rail can follow edge scrolling without accepting touches during a track drag.
        LibraryFastScrollViewport(
            state = listState,
            enabled = true,
            canInteract = { activeDrag == null },
            modifier = Modifier.weight(1f).fillMaxWidth(),
            options = LibraryFastScrollOptions(bottomContentPadding, stringResource(R.string.playlist_fast_scroll))
        ) {
            Box(
                Modifier.fillMaxSize().clipToBounds()
                    .onGloballyPositioned { viewport[0] = it }
                    .pointerInput(hysteresis, edgeSize, haptics) {
                        awaitEachGesture {
                            val down = awaitFirstDown(pass = PointerEventPass.Initial)
                            val bounds = viewport[0]?.takeIf { it.isAttached } ?: return@awaitEachGesture
                            val id = handles.entries.firstOrNull { (_, handle) ->
                                handle.isAttached && bounds.localBoundingBoxOf(handle, clipBounds = true).contains(down.position)
                            }?.key ?: return@awaitEachGesture
                            down.consume()

                            var gesture: PlaylistDrag? = null
                            var completed = false
                            try {
                                while (true) {
                                    val change = awaitPointerEvent(PointerEventPass.Initial).changes
                                        .firstOrNull { it.id == down.id } ?: break
                                    if (change.isConsumed || (!change.pressed && gesture == null)) break
                                    change.consume()
                                    val y = change.position.y
                                    val currentDrag = gesture
                                    if (currentDrag == null) {
                                        if (abs(y - down.position.y) < viewConfiguration.touchSlop) continue
                                        val currentRows = latestRows
                                        val from = currentRows.indexOfFirst { it.playlistSongId == id }
                                        val layout = listState.layoutInfo
                                        val item = layout.visibleItemsInfo.firstOrNull { it.key == id } ?: break
                                        if (from < 0) break
                                        val rowTop = item.offset - layout.viewportStartOffset
                                        val newDrag = PlaylistDrag(
                                            currentRows, from, item.size,
                                            (down.position.y - rowTop).coerceIn(0f, item.size.toFloat()), y
                                        )
                                        gesture = newDrag
                                        activeDrag = newDrag
                                        haptics.performHapticFeedback(HapticFeedbackType.LongPress)
                                        moveAcrossRows(newDrag, (y - down.position.y).sign.toInt())
                                    } else {
                                        val direction = (y - currentDrag.pointerY).sign.toInt()
                                        currentDrag.pointerY = y
                                        if (direction != 0) moveAcrossRows(currentDrag, direction)
                                    }
                                    if (!change.pressed) {
                                        completed = true
                                        break
                                    }
                                }
                            } finally {
                                val finished = gesture
                                if (finished != null) {
                                    activeDrag = null
                                    if (completed && finished.targetIndex != finished.startIndex) {
                                        latestCommit(
                                            PlaylistOrderChange(finished.originalOrder, finished.order.occurrenceOrder(finished.targetIndex))
                                        )
                                    }
                                }
                            }
                        }
                    }
            ) {
                val rows = drag?.rows ?: persistedRows
                val target = drag?.targetIndex ?: 0
                LazyColumn(
                    state = listState,
                    modifier = Modifier.fillMaxSize().testTag("playlist_reorder_list"),
                    userScrollEnabled = drag == null,
                    contentPadding = PaddingValues(end = LibraryFastScrollRailWidth, bottom = bottomContentPadding)
                ) {
                    items(
                        count = rows.size,
                        key = { index -> rows[drag?.order?.sourceIndex(index, target) ?: index].playlistSongId }
                    ) { index ->
                        val row = rows[drag?.order?.sourceIndex(index, target) ?: index]
                        if (drag != null && row.playlistSongId == drag.row.playlistSongId) {
                            Spacer(Modifier.fillMaxWidth().height(with(density) { drag.rowHeight.toDp() }))
                        } else {
                            val id = row.playlistSongId
                            DisposableEffect(id) {
                                onDispose { handles.remove(id) }
                            }
                            val name = row.resolvedSong?.title?.takeIf { it.isNotBlank() }
                                ?: row.title.ifBlank { stringResource(R.string.playlist_unknown_title) }
                            val upLabel = stringResource(R.string.queue_move_up, name)
                            val downLabel = stringResource(R.string.queue_move_down, name)
                            val actions = if (drag != null) emptyList() else buildList {
                                fun move(by: Int): Boolean {
                                    if (activeDrag != null) return false
                                    val ids = latestRows.map(PlaylistSong::playlistSongId)
                                    val from = ids.indexOf(id)
                                    val to = from + by
                                    if (from < 0 || to !in ids.indices) return false
                                    latestCommit(PlaylistOrderChange(ids, PlaylistDragOrder(ids, from).occurrenceOrder(to)))
                                    return true
                                }
                                if (index > 0) add(CustomAccessibilityAction(upLabel) { move(-1) })
                                if (index < rows.lastIndex) add(CustomAccessibilityAction(downLabel) { move(1) })
                            }
                            PlaylistReorderRow(
                                row = row,
                                modifier = Modifier.animateItem(
                                    placementSpec = spring(
                                        dampingRatio = Spring.DampingRatioNoBouncy,
                                        stiffness = Spring.StiffnessMediumLow
                                    )
                                ),
                                handleModifier = Modifier.testTag("playlist_reorder_handle_$id")
                                    .onGloballyPositioned { handles[id] = it }
                                    .semantics { customActions = actions }
                            )
                        }
                    }
                }
                if (drag != null) {
                    PlaylistReorderRow(
                        row = drag.row,
                        modifier = Modifier
                            .offset {
                                val maxTop = (listState.layoutInfo.viewportSize.height - bottomPaddingPx - drag.rowHeight)
                                    .coerceAtLeast(0f)
                                IntOffset(0, (drag.pointerY - drag.grabOffset).coerceIn(0f, maxTop).roundToInt())
                            }
                            .padding(end = LibraryFastScrollRailWidth)
                            .graphicsLayer { shadowElevation = 12.dp.toPx() }
                            .clearAndSetSemantics {},
                        lifted = true
                    )
                }
            }
        }
    }
}

@Composable
private fun PlaylistReorderRow(
    row: PlaylistSong,
    modifier: Modifier,
    handleModifier: Modifier = Modifier,
    lifted: Boolean = false
) {
    val song = row.resolvedSong
    ListItem(
        leadingContent = {
            AsyncImage(
                model = song?.displayArtworkUri,
                contentDescription = null,
                modifier = Modifier.size(52.dp).clip(RoundedCornerShape(8.dp)),
                contentScale = ContentScale.Crop,
                error = painterResource(android.R.drawable.ic_media_play),
                placeholder = painterResource(android.R.drawable.ic_media_play)
            )
        },
        headlineContent = {
            Text(
                text = song?.title?.ifBlank { stringResource(R.string.playlist_unknown_title) }
                    ?: row.title.ifBlank { stringResource(R.string.playlist_unknown_title) },
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
        },
        supportingContent = {
            Text(
                text = song?.artist?.ifBlank { stringResource(R.string.playlist_unknown_artist) }
                    ?: row.artist.ifBlank { stringResource(R.string.playlist_unavailable_song) },
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
        },
        trailingContent = {
            Box(handleModifier.size(48.dp), contentAlignment = Alignment.Center) {
                Icon(
                    imageVector = Icons.Filled.DragHandle,
                    contentDescription = stringResource(R.string.playlist_drag_to_reorder),
                    tint = if (lifted) AppShellAccent else MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.size(26.dp)
                )
            }
        },
        modifier = modifier
    )
}
