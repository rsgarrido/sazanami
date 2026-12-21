package io.github.rsgarrido.sazanami.ui.player

import android.content.Context
import android.database.ContentObserver
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import android.view.accessibility.AccessibilityManager
import androidx.compose.animation.core.AnimationSpec
import androidx.compose.animation.core.animate
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.IntSize
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.roundToInt
import kotlin.math.sign
import kotlinx.coroutines.Job

/** A whole flip: the other side, facing the viewer. */
internal const val ArtworkViewerFlipHalfTurn = 180f

/** Edge-on: past this angle the other side faces the viewer. */
internal const val ArtworkViewerFlipEdgeOn = 90f

/** A release this fast (degrees per second) decides by its direction instead of its angle. */
internal const val ArtworkViewerFlipFlingVelocity = 540f

/** A fling completes a flip only once it has visibly started, so a flick is never accidental. */
internal const val ArtworkViewerFlipFlingMinimum = 20f

internal enum class ArtworkViewerLoadStatus { LOADING, READY, ERROR }

/** The loading state of one opening (or one side of one opening), identified by reference. */
internal class ArtworkViewerImageState(private val request: Any) {
    var status by mutableStateOf(ArtworkViewerLoadStatus.LOADING)
        private set
    var intrinsicSize by mutableStateOf(IntSize.Zero)
        private set
    fun update(source: Any, next: ArtworkViewerLoadStatus) {
        if (source === request) status = next
    }
    fun resolvedSize(source: Any, size: IntSize) {
        if (source === request) intrinsicSize = size
    }
}

/**
 * One face of the artwork as drawn at a flip [rotation]: the current side up to edge-on, then
 * the other side, turned by what remains of the half turn. A face is therefore never drawn past
 * edge-on ([rotationY] stays within ±90°), so neither side ever appears mirrored.
 */
internal data class ArtworkViewerFace(val showsOtherSide: Boolean, val rotationY: Float)

internal fun artworkViewerFace(rotation: Float): ArtworkViewerFace =
    if (abs(rotation) <= ArtworkViewerFlipEdgeOn) {
        ArtworkViewerFace(showsOtherSide = false, rotationY = rotation)
    } else {
        ArtworkViewerFace(showsOtherSide = true, rotationY = rotation - sign(rotation) * ArtworkViewerFlipHalfTurn)
    }

/**
 * Where a released flip settles: 0 (the current side, flat) or ±180 (the other side, flat).
 * It completes once turned past edge-on, or when flung onward after visibly starting; a fling
 * back toward the current side abandons it, whatever its angle.
 */
internal fun artworkViewerFlipTarget(rotation: Float, velocityDegreesPerSecond: Float): Float {
    if (rotation == 0f) return 0f
    val direction = sign(rotation)
    val fling = abs(velocityDegreesPerSecond) >= ArtworkViewerFlipFlingVelocity
    val completes = when {
        fling && sign(velocityDegreesPerSecond) != direction -> false
        fling -> abs(rotation) >= ArtworkViewerFlipFlingMinimum
        else -> abs(rotation) > ArtworkViewerFlipEdgeOn
    }
    return if (completes) direction * ArtworkViewerFlipHalfTurn else 0f
}

/**
 * The flip of one viewer opening, relative to its current side: [rotation] 0 shows the current
 * side flat and ±180 the other side flat. A horizontal drag across the painted artwork's width
 * turns it by a half turn, so it follows the finger; one gesture turns at most one half turn.
 * Pure state: the viewer drives settling and decides which side is current.
 */
internal class ArtworkViewerFlipState {
    var rotation by mutableFloatStateOf(0f)
        private set
    var dragging by mutableStateOf(false)
        private set

    /** The settling animation in progress, if any; a new gesture or request cancels it. */
    internal var settling: Job? = null

    /** Starts a gesture from the angle shown, even part-way through settling. */
    fun begin() {
        dragging = true
    }

    fun dragBy(deltaX: Float, width: Int) {
        if (!dragging || width <= 0) return
        rotation = (rotation + deltaX / width * ArtworkViewerFlipHalfTurn)
            .coerceIn(-ArtworkViewerFlipHalfTurn, ArtworkViewerFlipHalfTurn)
    }

    /** Ends a gesture; returns where it settles ([artworkViewerFlipTarget]), or null if none was in progress. */
    fun release(velocityX: Float, width: Int): Float? {
        if (!dragging) return null
        dragging = false
        val velocity = if (width > 0) velocityX / width * ArtworkViewerFlipHalfTurn else 0f
        return artworkViewerFlipTarget(rotation, velocity)
    }

    /** Abandons a gesture: it always settles back on the current side. */
    fun cancel(): Float {
        dragging = false
        return 0f
    }

    /** The settled rotation that shows the other side, continuing in the direction already turned. */
    fun otherSideTarget(): Float = if (rotation < 0f) -ArtworkViewerFlipHalfTurn else ArtworkViewerFlipHalfTurn

    /** Turns to [target] with [spec], or at once without one (reduced motion). */
    suspend fun settle(target: Float, spec: AnimationSpec<Float>?) {
        if (spec == null || rotation == target) {
            rotation = target
            return
        }
        animate(rotation, target, animationSpec = spec) { value, _ -> rotation = value }
    }

    /** The other side, now flat, becomes the current side: drawn identically at rotation 0. */
    fun completeFlip() {
        rotation = 0f
    }

    fun reset() {
        settling?.cancel()
        settling = null
        dragging = false
        rotation = 0f
    }
}

/** Bound decoded pixels without changing the requested bounds' aspect ratio. */
internal fun artworkViewerDecodeSize(bounds: IntSize): IntSize {
    val width = bounds.width.coerceAtLeast(1)
    val height = bounds.height.coerceAtLeast(1)
    val factor = minOf(1f, 2048f / max(width, height))
    return IntSize((width * factor).roundToInt().coerceAtLeast(1), (height * factor).roundToInt().coerceAtLeast(1))
}

/**
 * The decode bounds of one viewer opening: the screen ([widthDp] × [heightDp] at [density]),
 * which always contains the artwork frame, bounded like [artworkViewerDecodeSize]. It depends only
 * on the configuration, so it is the same for the whole opening (and both sides) while the
 * dialog's insets and layout settle, and changes only with a real configuration change.
 */
internal fun artworkViewerScreenDecodeSize(widthDp: Int, heightDp: Int, density: Float): IntSize =
    artworkViewerDecodeSize(IntSize((widthDp * density).roundToInt(), (heightDp * density).roundToInt()))

/**
 * The camera distance for flipping an artwork frame of [bounds] pixels at [density]. Compose
 * measures it in pixels divided by the display's dpi (the platform default is 8): the camera is
 * placed four frame sizes away, so a half turn has a visible but moderate perspective (the near
 * edge grows by about 15% when edge-on), and never closer than the platform default.
 */
internal fun artworkViewerCameraDistance(bounds: IntSize, density: Float): Float {
    val dpi = density.coerceAtLeast(0.1f) * 160f
    return (max(bounds.width, bounds.height).coerceAtLeast(1) * 4f / dpi).coerceAtLeast(8f)
}

/** The painted Fit image within the frame, excluding its empty letterboxing; the frame if unknown. */
internal fun artworkViewerPaintedBounds(frame: IntSize, intrinsic: IntSize): IntSize {
    if (intrinsic.width <= 0 || intrinsic.height <= 0) return frame
    val scale = minOf(frame.width.toFloat() / intrinsic.width, frame.height.toFloat() / intrinsic.height)
    return IntSize((intrinsic.width * scale).roundToInt().coerceAtLeast(1),
        (intrinsic.height * scale).roundToInt().coerceAtLeast(1))
}

internal data class ArtworkViewerMotionPolicy(val animationsEnabled: Boolean, val touchExploration: Boolean) {
    /** Whether the artwork can be flipped by dragging: not while touch exploration owns gestures. */
    val flipGestureEnabled get() = !touchExploration

    /** Whether the flip is shown turning; otherwise (reduced motion) sides change at once. */
    val flipAnimates get() = animationsEnabled && !touchExploration
}

@Composable
internal fun rememberArtworkViewerMotionPolicy(): ArtworkViewerMotionPolicy {
    val context = LocalContext.current
    val resolver = context.contentResolver
    val manager = remember(context) { context.getSystemService(Context.ACCESSIBILITY_SERVICE) as? AccessibilityManager }
    fun animationsEnabled() = runCatching {
        Settings.Global.getFloat(resolver, Settings.Global.ANIMATOR_DURATION_SCALE, 1f) > 0f
    }.getOrDefault(true)
    var animations by remember(resolver) { mutableStateOf(animationsEnabled()) }
    var exploration by remember(manager) { mutableStateOf(manager?.isTouchExplorationEnabled == true) }
    DisposableEffect(resolver, manager) {
        val observer = object : ContentObserver(Handler(Looper.getMainLooper())) {
            override fun onChange(selfChange: Boolean) { animations = animationsEnabled() }
        }
        val listener = AccessibilityManager.TouchExplorationStateChangeListener { exploration = it }
        resolver.registerContentObserver(Settings.Global.getUriFor(Settings.Global.ANIMATOR_DURATION_SCALE), false, observer)
        manager?.addTouchExplorationStateChangeListener(listener)
        onDispose {
            resolver.unregisterContentObserver(observer)
            manager?.removeTouchExplorationStateChangeListener(listener)
        }
    }
    return ArtworkViewerMotionPolicy(animations, exploration)
}
