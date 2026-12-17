package io.github.rsgarrido.sazanami.ui.player.modern

import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import io.github.rsgarrido.sazanami.data.PlayerTheme
import io.github.rsgarrido.sazanami.ui.player.PlayerBoundsMeasurement
import io.github.rsgarrido.sazanami.ui.player.PlayerEndpointBounds
import io.github.rsgarrido.sazanami.ui.player.PlayerMorphLayoutFrame
import kotlin.math.abs

private const val BoundsEpsilonPx = 0.5f
internal const val DefaultMorphMinimumDragRangePx = 48f

internal object DefaultPlayerMorphSpec {
    const val BackgroundRevealStart = 0.08f
    const val BackgroundRevealEnd = 0.62f
    const val MetadataRevealStart = 0.30f
    const val MetadataRevealEnd = 0.75f
    const val ControlsRevealStart = 0.50f
    const val ControlsRevealEnd = 0.92f
    const val EndpointHandoffStart = 0.94f
    const val EndpointHandoffEnd = 1f
    const val ExpensiveContentThreshold = 0.30f
}

enum class DefaultMorphEndpointActivity {
    Mini,
    Transition,
    Expanded
}

enum class DefaultMorphMetadataOwner {
    Mini,
    Morph
}

@Stable
class DefaultPlayerMorphBounds internal constructor(
    private val currentLayoutFrame: () -> PlayerMorphLayoutFrame? = { null }
) {
    // Measurements stay in root coordinates. Only complete endpoint snapshots are converted to
    // PlayerMorphHost coordinates, once, before interpolation. A null frame supports standalone
    // root-aligned callers that do not use PlayerMorphHost.
    private enum class Element {
        MiniSurface, MiniArtwork, MiniText, MiniPlayPause,
        ExpandedArtwork, ExpandedText, ExpandedPlayPause
    }

    private data class Measurement(
        val bounds: Rect?,
        val frame: PlayerMorphLayoutFrame?,
        val isValidUpdate: Boolean
    )

    private data class Endpoints(
        val mini: DefaultPlayerMorphGeometry,
        val expanded: DefaultPlayerMorphGeometry,
        val measurements: Map<Element, Measurement>,
        val frame: PlayerMorphLayoutFrame?,
        val surfaceInRoot: Rect,
        val structure: DefaultPlayerMorphStructure
    ) {
        fun interpolate(progress: Float) = DefaultPlayerMorphGeometry(
            surface = interpolateMorphRect(mini.surface, expanded.surface, progress),
            artwork = interpolateMorphRect(mini.artwork, expanded.artwork, progress),
            text = interpolateMorphRect(mini.text, expanded.text, progress),
            playPause = interpolateMorphRect(mini.playPause, expanded.playPause, progress),
            artworkHasDestination = structure.artworkVisible,
            metadataVisibility = structure.metadata,
            carouselFallbackWidthPx = if (structure.artworkVisible) null else expanded.surface.width
        )
    }

    private var measurements by mutableStateOf<Map<Element, Measurement>>(emptyMap())
    // This is a cache of complete measurements, not animation state. Holding the previous local
    // endpoints avoids flashes while a new layout is being measured, even if progress reverses.
    private var lastCompleteEndpoints: Endpoints? = null

    var structure by mutableStateOf(DefaultPlayerMorphStructure.Legacy)
        private set
    // An opaque callback lease prevents A -> B -> A from accepting callbacks from the first A.
    // Host viewport generations remain owned exclusively by PlayerEndpointBounds.
    private var expandedLease by mutableStateOf(Any())
    private var expandedPublisher: ExpandedMeasurements? = null

    /**
     * Call before reading geometry/capturing publishers. A future layout adapter must also include
     * this value in PlayerMorphHost.layoutBoundary so unmoved endpoints receive a positioning pass.
     * Responsive frame changes alone deliberately retain the legacy compatible-snapshot fallback.
     */
    fun configure(value: DefaultPlayerMorphStructure) {
        if (structure == value) return
        structure = value
        clearExpanded()
    }

    /** Capture during composition; late callbacks cannot stamp a different structural revision. */
    fun expandedMeasurements(): ExpandedMeasurements {
        val lease = expandedLease
        val frame = currentLayoutFrame()
        val identity = lease to frame
        expandedPublisher?.takeIf { it.identity == identity }?.let { return it }
        fun publish(element: Element, bounds: Rect) {
            if (lease === expandedLease && frame == currentLayoutFrame()) update(element, bounds)
        }
        return ExpandedMeasurements(
            identity,
            { publish(Element.ExpandedArtwork, it) },
            { publish(Element.ExpandedText, it) },
            { publish(Element.ExpandedPlayPause, it) }
        ).also { expandedPublisher = it }
    }

    class ExpandedMeasurements internal constructor(
        /** Structural lifetime plus the existing host frame; also keys cached metadata anchors. */
        val identity: Any,
        private val publishArtwork: (Rect) -> Unit,
        private val publishMetadata: (Rect) -> Unit,
        private val publishPlayPause: (Rect) -> Unit
    ) {
        fun artwork(bounds: Rect) = publishArtwork(bounds)
        fun metadata(bounds: Rect) = publishMetadata(bounds)
        fun playPause(bounds: Rect) = publishPlayPause(bounds)
    }

    val miniSurface: Rect? get() = measurements[Element.MiniSurface]?.bounds
    val miniArtwork: Rect? get() = measurements[Element.MiniArtwork]?.bounds
    val miniText: Rect? get() = measurements[Element.MiniText]?.bounds
    val miniPlayPause: Rect? get() = measurements[Element.MiniPlayPause]?.bounds
    val expandedArtwork: Rect? get() = measurements[Element.ExpandedArtwork]?.bounds.takeIf { structure.artworkVisible }
    val expandedText: Rect? get() = measurements[Element.ExpandedText]?.bounds.takeIf { structure.metadata.hasDestination }
    val expandedPlayPause: Rect? get() = measurements[Element.ExpandedPlayPause]?.bounds

    val artworkDestination: DefaultMorphDestination get() = destination(Element.ExpandedArtwork)
    val metadataDestination: DefaultMorphDestination get() = destination(Element.ExpandedText)
    val playPauseDestination: DefaultMorphDestination get() = destination(Element.ExpandedPlayPause)

    private fun expected(element: Element): Boolean = when (element) {
        Element.ExpandedArtwork -> structure.artworkVisible
        Element.ExpandedText -> structure.metadata.hasDestination
        else -> true // Source endpoints, surface and play/pause remain mandatory.
    }

    private fun destination(element: Element): DefaultMorphDestination {
        if (!expected(element)) return DefaultMorphDestination.Absent
        val measurement = measurements[element]
        return if (measurement?.isValidUpdate == true && measurement.frame == currentLayoutFrame() &&
            measurement.bounds.isValidMorphRect()) DefaultMorphDestination.Measured(measurement.bounds!!)
        else DefaultMorphDestination.Pending
    }

    val hasRequiredElements: Boolean get() = Element.entries.filter(::expected).all {
        val measurement = measurements[it]
        measurement?.isValidUpdate == true && measurement.bounds.isValidMorphRect() &&
            measurement.frame == currentLayoutFrame()
    }

    fun updateMiniSurface(bounds: Rect) {
        update(Element.MiniSurface, bounds)
    }

    fun updateMiniArtwork(bounds: Rect) {
        update(Element.MiniArtwork, bounds)
    }

    fun updateMiniText(bounds: Rect) {
        update(Element.MiniText, bounds)
    }

    fun updateMiniPlayPause(bounds: Rect) {
        update(Element.MiniPlayPause, bounds)
    }

    // Legacy fixed-layout entry points. Configurable renderers must capture expandedMeasurements()
    // instead, so callbacks retain their originating structural revision.
    fun updateExpandedArtwork(bounds: Rect) {
        update(Element.ExpandedArtwork, bounds)
    }

    fun updateExpandedText(bounds: Rect) {
        update(Element.ExpandedText, bounds)
    }

    fun updateExpandedPlayPause(bounds: Rect) {
        update(Element.ExpandedPlayPause, bounds)
    }

    fun clearExpanded() {
        expandedLease = Any()
        expandedPublisher = null
        measurements = measurements - setOf(
            Element.ExpandedArtwork, Element.ExpandedText, Element.ExpandedPlayPause
        )
        lastCompleteEndpoints = null
    }

    private fun update(element: Element, bounds: Rect) {
        if (!expected(element)) return
        val previous = measurements[element]
        val next = Measurement(
            replaceMeaningfully(previous?.bounds, bounds), currentLayoutFrame(),
            isValidUpdate = bounds.isValidMorphRect()
        )
        if (next != previous) measurements = measurements + (element to next)
    }

    internal fun resolveGeometry(
        progress: Float,
        endpointBounds: PlayerEndpointBounds
    ): DefaultPlayerMorphGeometry? {
        completeEndpoints(endpointBounds)?.let { lastCompleteEndpoints = it }
        return lastCompleteEndpoints?.takeIf { it.structure == structure }?.interpolate(progress)
    }

    internal fun travelDistance(endpointBounds: PlayerEndpointBounds): Float {
        val frame = currentLayoutFrame()
        val expandedSurface = (endpointBounds.expanded as? PlayerBoundsMeasurement.Measured)?.bounds
        val mini = measurements[Element.MiniSurface]
        // Source surfaces are available before the expanded placeholders are first composed.
        if (mini?.frame == frame && mini?.isValidUpdate == true && mini.bounds.isValidMorphRect() &&
            expandedSurface.isValidMorphRect() &&
            (frame == null || expandedSurface == frame.boundsInRoot) &&
            endpointBounds.mini is PlayerBoundsMeasurement.Measured
        ) {
            return abs(mini!!.bounds!!.top - expandedSurface!!.top)
                .coerceAtLeast(DefaultMorphMinimumDragRangePx)
        }
        return lastCompleteEndpoints?.takeIf { it.structure == structure }?.let {
            abs(it.mini.surface.top - it.expanded.surface.top)
                .coerceAtLeast(DefaultMorphMinimumDragRangePx)
        } ?: DefaultMorphMinimumDragRangePx
    }

    private fun completeEndpoints(endpointBounds: PlayerEndpointBounds): Endpoints? {
        val frame = currentLayoutFrame()
        val expandedSurface = (endpointBounds.expanded as? PlayerBoundsMeasurement.Measured)?.bounds
        lastCompleteEndpoints?.let { cached ->
            if (cached.structure == structure && cached.measurements === measurements && cached.frame == frame &&
                cached.surfaceInRoot == expandedSurface
            ) return cached
        }
        if (endpointBounds.mini !is PlayerBoundsMeasurement.Measured ||
            !expandedSurface.isValidMorphRect() ||
            (frame != null && expandedSurface != frame.boundsInRoot) ||
            Element.entries.filter(::expected).any { element ->
                val measurement = measurements[element]
                measurement == null || !measurement.isValidUpdate || measurement.frame != frame ||
                    !measurement.bounds.isValidMorphRect()
            }
        ) return null

        val origin = frame?.originInRoot ?: Offset.Zero
        fun Rect.inHost(): Rect = translate(-origin.x, -origin.y)
        return Endpoints(
            mini = DefaultPlayerMorphGeometry(
                miniSurface!!.inHost(), miniArtwork!!.inHost(), miniText!!.inHost(),
                miniPlayPause!!.inHost()
            ),
            expanded = DefaultPlayerMorphGeometry(
                expandedSurface!!.inHost(), (expandedArtwork ?: miniArtwork!!).inHost(),
                (expandedText ?: miniText!!).inHost(),
                expandedPlayPause!!.inHost()
            ),
            measurements = measurements,
            frame = frame,
            surfaceInRoot = expandedSurface,
            structure = structure
        )
    }
}

/** Rectangles in logical PlayerMorphHost pixels; render without another root-origin offset. */
data class DefaultPlayerMorphGeometry(
    val surface: Rect,
    val artwork: Rect,
    val text: Rect,
    val playPause: Rect,
    // Source-only rectangles equal the actual mini rectangle; never a fabricated destination.
    val artworkHasDestination: Boolean = true,
    val metadataVisibility: DefaultMorphMetadataVisibility = DefaultMorphMetadataVisibility(),
    val carouselFallbackWidthPx: Float? = null
)

fun interpolateMorphRect(
    start: Rect,
    end: Rect,
    progress: Float
): Rect {
    val fraction = progress.coerceIn(0f, 1f)
    return Rect(
        left = lerpMorphValue(start.left, end.left, fraction),
        top = lerpMorphValue(start.top, end.top, fraction),
        right = lerpMorphValue(start.right, end.right, fraction),
        bottom = lerpMorphValue(start.bottom, end.bottom, fraction)
    )
}

fun interpolateMorphCornerRadius(
    collapsedRadius: Float,
    expandedRadius: Float,
    progress: Float
): Float = lerpMorphValue(
    collapsedRadius.coerceAtLeast(0f),
    expandedRadius.coerceAtLeast(0f),
    progress.coerceIn(0f, 1f)
)

fun morphProgressWindow(
    progress: Float,
    start: Float,
    end: Float
): Float {
    val safeStart = start.coerceIn(0f, 1f)
    val safeEnd = end.coerceIn(safeStart, 1f)
    if (safeEnd <= safeStart) {
        return if (progress >= safeEnd) 1f else 0f
    }
    return ((progress.coerceIn(0f, 1f) - safeStart) / (safeEnd - safeStart))
        .coerceIn(0f, 1f)
}

internal fun defaultMorphControlsReveal(progress: Float): Float = morphProgressWindow(
    progress, DefaultPlayerMorphSpec.ControlsRevealStart, DefaultPlayerMorphSpec.ControlsRevealEnd
)

fun morphProgressFromDrag(
    startProgress: Float,
    deltaY: Float,
    dragRangePx: Float
): Float {
    val safeRange = dragRangePx.coerceAtLeast(DefaultMorphMinimumDragRangePx)
    return (startProgress - deltaY / safeRange).coerceIn(0f, 1f)
}

fun defaultMorphEndpointActivity(progress: Float): DefaultMorphEndpointActivity =
    when (progress.coerceIn(0f, 1f)) {
        0f -> DefaultMorphEndpointActivity.Mini
        1f -> DefaultMorphEndpointActivity.Expanded
        else -> DefaultMorphEndpointActivity.Transition
    }

fun defaultMorphMetadataOwner(
    isMorphActive: Boolean,
    geometryReady: Boolean
): DefaultMorphMetadataOwner =
    if (isMorphActive && geometryReady) {
        DefaultMorphMetadataOwner.Morph
    } else {
        DefaultMorphMetadataOwner.Mini
    }

fun shouldUseDefaultMorph(playerTheme: PlayerTheme): Boolean =
    playerTheme == PlayerTheme.DEFAULT

fun shouldRunDefaultExpandedWork(progress: Float): Boolean =
    progress.coerceIn(0f, 1f) >= DefaultPlayerMorphSpec.ExpensiveContentThreshold

fun defaultMorphTravelDistance(
    endpointBounds: PlayerEndpointBounds,
    elementBounds: DefaultPlayerMorphBounds
): Float = elementBounds.travelDistance(endpointBounds)

fun resolveDefaultPlayerMorphGeometry(
    progress: Float,
    endpointBounds: PlayerEndpointBounds,
    elementBounds: DefaultPlayerMorphBounds
): DefaultPlayerMorphGeometry? = elementBounds.resolveGeometry(progress, endpointBounds)

internal fun Rect?.isValidMorphRect(): Boolean =
    this != null &&
            left.isFinite() &&
            top.isFinite() &&
            right.isFinite() &&
            bottom.isFinite() &&
            width.isFinite() && height.isFinite() &&
            width > 0f &&
            height > 0f

private fun replaceMeaningfully(previous: Rect?, next: Rect): Rect? {
    if (!next.isValidMorphRect()) return previous
    if (previous == null ||
        abs(previous.left - next.left) >= BoundsEpsilonPx ||
        abs(previous.top - next.top) >= BoundsEpsilonPx ||
        abs(previous.right - next.right) >= BoundsEpsilonPx ||
        abs(previous.bottom - next.bottom) >= BoundsEpsilonPx
    ) {
        return next
    }
    return previous
}

private fun lerpMorphValue(start: Float, end: Float, fraction: Float): Float =
    start + (end - start) * fraction
