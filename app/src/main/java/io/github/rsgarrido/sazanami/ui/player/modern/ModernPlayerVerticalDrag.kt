package io.github.rsgarrido.sazanami.ui.player.modern

import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.awaitVerticalPointerSlopOrCancellation
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.PointerType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.positionChange
import androidx.compose.ui.input.pointer.util.VelocityTracker
import androidx.compose.ui.input.pointer.util.addPointerInputChange
import androidx.compose.ui.unit.Velocity
import io.github.rsgarrido.sazanami.ui.player.PlayerLyricsTransitionState
import io.github.rsgarrido.sazanami.ui.player.PlayerMorphState
import io.github.rsgarrido.sazanami.ui.player.PlayerPresentation
import io.github.rsgarrido.sazanami.ui.state.LocalDirectSeekGestureEnvironment
import kotlin.math.abs
import kotlin.math.sign

/** Acquire in Main so artwork and seek controls can claim input before the player. */
@Composable
internal fun rememberModernPlayerVerticalDragModifier(
    playerMorphState: PlayerMorphState,
    lyricsTransitionState: PlayerLyricsTransitionState,
    containerHeightPx: Float? = null,
    defaultMorphDragRangePx: Float? = null,
    inputEnabled: Boolean = true
): Modifier {
    if (!inputEnabled) return Modifier
    val heightPx by rememberUpdatedState(containerHeightPx)
    val rangePx by rememberUpdatedState(defaultMorphDragRangePx)
    val seek = LocalDirectSeekGestureEnvironment.current
    return Modifier.pointerInput(playerMorphState, lyricsTransitionState, seek) {
        awaitEachGesture {
            val initialDown = awaitFirstDown(requireUnconsumed = false, pass = PointerEventPass.Initial)
            fun canCapture() = !playerMorphState.isDragging && playerMorphState.progress > 0f &&
                !lyricsTransitionState.lyricsOwnsInput && !lyricsTransitionState.isDragging &&
                seek?.hasActiveDirectSeek != true
            if (initialDown.isConsumed || !canCapture()) return@awaitEachGesture

            // A stroke that starts during snap-back belongs to the morph even if it settles at slop.
            val startedExpanded = playerMorphState.isSettledExpandedForLyrics()
            // Finish the down's Main pass before awaiting motion: clickables can consume that press.
            val down = awaitFirstDown(requireUnconsumed = false, pass = PointerEventPass.Main)
            var overSlop = 0f
            val start = awaitVerticalPointerSlopOrCancellation(down.id, down.type) { change, amount ->
                if (change.id == down.id && currentEvent.changes.count { it.pressed } == 1 && canCapture()) {
                    overSlop = amount
                    change.consume()
                }
            } ?: return@awaitEachGesture

            val upward = overSlop < 0f || (overSlop == 0f && start.position.y < down.position.y)
            val openingLyrics = upward && startedExpanded && playerMorphState.isSettledExpandedForLyrics()
            val height = heightPx ?: size.height.toFloat()
            val range = rangePx
            if (range != null) playerMorphState.beginDragWithRange(range)
            else playerMorphState.beginDrag(height)
            // Hold the expanded endpoint while lyrics owns the deltas, as in the scrollable host.
            if (openingLyrics) lyricsTransitionState.beginOpeningDrag()

            val tracker = VelocityTracker().apply {
                addPointerInputChange(down)
                addPointerInputChange(start)
            }
            fun move(deltaY: Float) {
                if (openingLyrics) lyricsTransitionState.dragOpeningBy(deltaY, height)
                else playerMorphState.dragBy(deltaY)
            }
            var released = false
            try {
                move(overSlop)
                while (true) {
                    // The stationary host receives captured events ahead of the lyrics input fence.
                    val event = awaitPointerEvent(PointerEventPass.Initial)
                    val change = event.changes.firstOrNull { it.id == down.id } ?: break
                    if (change.isConsumed || event.changes.any { it.id != down.id && it.pressed }) break
                    tracker.addPointerInputChange(change)
                    if (!change.pressed) {
                        val maxVelocity = viewConfiguration.maximumFlingVelocity
                        val velocityY = tracker.calculateVelocity(Velocity(maxVelocity, maxVelocity)).y
                        if (openingLyrics) {
                            playerMorphState.snapTo(PlayerPresentation.Expanded)
                            lyricsTransitionState.settleOpening(velocityY)
                        } else {
                            playerMorphState.endDrag(velocityY)
                        }
                        change.consume()
                        released = true
                        break
                    }
                    move(change.positionChange().y)
                    change.consume()
                }
            } finally {
                if (!released) {
                    playerMorphState.cancelDrag()
                    if (openingLyrics) lyricsTransitionState.returnToExpanded()
                }
            }
        }
    }
}

private fun PlayerMorphState.isSettledExpandedForLyrics(): Boolean =
    progress == 1f && targetPresentation == PlayerPresentation.Expanded &&
        settledPresentation == PlayerPresentation.Expanded && !isDragging && !isAnimating

/**
 * Settle ownership at touch slop, before the scrollable's Main-pass detector. A drag that can
 * scroll stays with the scrollable even if it later reaches an edge. Keep this modifier on the
 * stationary expanded host, ahead of the lyrics input fence, for the lifetime of a captured drag.
 */
@Composable
internal fun rememberDefaultPlayerScrollBoundaryDrag(
    scrollState: ScrollState,
    player: PlayerMorphState,
    lyrics: PlayerLyricsTransitionState,
    inputEnabled: Boolean,
    morphRangePx: () -> Float
): Modifier {
    if (!inputEnabled) return Modifier
    val range by rememberUpdatedState(morphRangePx)
    val seek = LocalDirectSeekGestureEnvironment.current
    return Modifier.pointerInput(scrollState, player, lyrics, seek) {
        awaitEachGesture {
            val down = awaitFirstDown(requireUnconsumed = false, pass = PointerEventPass.Initial)
            if (down.isConsumed || lyrics.lyricsOwnsInput || lyrics.isDragging ||
                player.progress <= 0f || scrollState.isScrollInProgress) return@awaitEachGesture

            val tracker = VelocityTracker().apply { addPointerInputChange(down) }
            var travel = Offset.Zero
            val slop = viewConfiguration.touchSlop
            while (true) {
                val event = awaitPointerEvent(PointerEventPass.Initial)
                val change = event.changes.firstOrNull { it.id == down.id } ?: return@awaitEachGesture
                if (!change.pressed || change.isConsumed || event.changes.count { it.pressed } != 1 ||
                    lyrics.lyricsOwnsInput || lyrics.isDragging ||
                    seek?.hasActiveDirectSeek == true) return@awaitEachGesture
                travel += change.positionChange()
                tracker.addPointerInputChange(change)
                if (maxOf(abs(travel.x), abs(travel.y)) < slop) {
                    awaitPointerEvent(PointerEventPass.Final)
                    if (change.isConsumed) return@awaitEachGesture
                    continue
                }
                val touchScroll = down.type != PointerType.Mouse
                if (scrollState.isScrollInProgress || !defaultPlayerDragAtScrollBoundary(
                        travel, touchScroll && scrollState.canScrollBackward,
                        touchScroll && scrollState.canScrollForward
                    )) return@awaitEachGesture

                change.consume()
                val openingLyrics = travel.y < 0f && player.progress >= 1f
                player.beginDragWithRange(range())
                if (openingLyrics) lyrics.beginOpeningDrag()
                val height = size.height.toFloat()
                fun move(deltaY: Float) {
                    if (openingLyrics) lyrics.dragOpeningBy(deltaY, height) else player.dragBy(deltaY)
                }
                var released = false
                try {
                    move(travel.y - sign(travel.y) * slop)
                    while (true) {
                        val dragEvent = awaitPointerEvent(PointerEventPass.Initial)
                        val pointer = dragEvent.changes.firstOrNull { it.id == down.id } ?: break
                        if (pointer.isConsumed || dragEvent.changes.count { it.pressed } > 1) break
                        tracker.addPointerInputChange(pointer)
                        if (!pointer.pressed) {
                            val maxVelocity = viewConfiguration.maximumFlingVelocity
                            val velocityY = tracker.calculateVelocity(Velocity(maxVelocity, maxVelocity)).y
                            if (openingLyrics) {
                                player.snapTo(PlayerPresentation.Expanded)
                                lyrics.settleOpening(velocityY)
                            } else {
                                player.endDrag(velocityY)
                            }
                            pointer.consume()
                            released = true
                            break
                        }
                        move(pointer.positionChange().y)
                        pointer.consume()
                    }
                } finally {
                    if (!released) {
                        player.cancelDrag()
                        if (openingLyrics) lyrics.returnToExpanded()
                    }
                }
                break
            }
        }
    }
}

/** Pointer displacement and ScrollState use opposite directions. */
internal fun defaultPlayerDragAtScrollBoundary(
    travel: Offset,
    canScrollBackward: Boolean,
    canScrollForward: Boolean
): Boolean {
    if (abs(travel.y) <= abs(travel.x)) return false
    return if (travel.y > 0f) !canScrollBackward else !canScrollForward
}
