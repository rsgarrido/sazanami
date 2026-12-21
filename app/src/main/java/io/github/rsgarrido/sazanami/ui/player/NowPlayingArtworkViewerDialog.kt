package io.github.rsgarrido.sazanami.ui.player

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import android.net.Uri
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SegmentedButton
import androidx.compose.material3.SegmentedButtonDefaults
import androidx.compose.material3.SingleChoiceSegmentedButtonRow
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.util.VelocityTracker
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.paneTitle
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.compose.ui.window.DialogWindowProvider
import coil.compose.AsyncImage
import coil.request.ImageRequest
import coil.size.Scale
import io.github.rsgarrido.sazanami.R
import io.github.rsgarrido.sazanami.data.AlbumArtworkSide
import kotlinx.coroutines.launch

internal const val ArtworkViewerDialogTag = "now_playing_artwork_viewer"
internal const val ArtworkViewerBackdropTag = "artwork_viewer_backdrop"
internal const val ArtworkViewerImageTag = "artwork_viewer_image"
internal const val ArtworkViewerInputTag = "artwork_viewer_input"
internal const val ArtworkViewerSideSelectorTag = "artwork_viewer_side_selector"
internal const val ArtworkViewerMissingTag = "artwork_viewer_missing"

/** What one side of the artwork viewer shows. */
internal sealed interface ArtworkViewerSideContent {
    /** Still being resolved (for example, a back cover read from the album's files). */
    data object Loading : ArtworkViewerSideContent

    data class Available(val uri: Uri) : ArtworkViewerSideContent

    /** The album has no artwork for this side. */
    data object Missing : ArtworkViewerSideContent

    companion object {
        fun of(uri: Uri?): ArtworkViewerSideContent = uri?.let(::Available) ?: Missing
    }
}

/**
 * The Now Playing artwork viewer. Without [back] it is exactly the single-image viewer; with it,
 * the artwork can be flipped over and a Front/Back selector is added below it, Front selected,
 * and [back] shows when chosen (including when the album has no back cover, which is then said so).
 */
@Composable
internal fun NowPlayingArtworkViewerDialog(
    request: NowPlayingArtworkViewerRequest,
    onDismiss: () -> Unit,
    motionPolicy: ArtworkViewerMotionPolicy? = null,
    flipState: ArtworkViewerFlipState? = null,
    useLightStatusIcons: Boolean = false,
    imageContent: @Composable (ImageRequest, Modifier, String, (ArtworkViewerLoadStatus) -> Unit) -> Unit = { model, modifier, description, onStatus ->
        ArtworkViewerCoilImage(model, modifier, description, onStatus)
    },
    back: ArtworkViewerSideContent? = null
) {
    ArtworkViewerDialog(
        opening = request,
        front = ArtworkViewerSideContent.Available(request.artworkUri),
        back = back,
        frontDescription = stringResource(R.string.player_album_art_for, request.song.title),
        backDescription = stringResource(R.string.artwork_viewer_back_cover_for, request.song.title),
        onDismiss = onDismiss,
        motionPolicy = motionPolicy,
        flipState = flipState,
        useLightStatusIcons = useLightStatusIcons,
        imageContent = imageContent
    )
}

/**
 * The enlarged artwork viewer shared by Now Playing and album pages: the whole image, fitted
 * without cropping, over a dark scrim, with the same motion and system bar behavior.
 *
 * [opening] identifies one opening (referential identity), so reopening starts fresh. When [back]
 * is not null, the artwork can be turned over like an album sleeve: a horizontal drag rotates it
 * in perspective under the finger, and a committed gesture (past edge-on, or flung onward)
 * settles flat on the other side while anything less settles back. The Front/Back selector
 * switches sides without dragging, and is the only way while touch exploration is on. With
 * reduced motion, sides change at once. Each side has its own loading state, and a side the album
 * does not have is shown as missing rather than hidden or imitated.
 *
 * Both sides are composed once per opening (the hidden one undrawn and outside the semantics
 * tree), so a gesture never loads or decodes an image; only the shown side shows progress.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun ArtworkViewerDialog(
    opening: Any,
    front: ArtworkViewerSideContent,
    back: ArtworkViewerSideContent?,
    frontDescription: String,
    backDescription: String,
    onDismiss: () -> Unit,
    initialSide: AlbumArtworkSide = AlbumArtworkSide.FRONT,
    motionPolicy: ArtworkViewerMotionPolicy? = null,
    flipState: ArtworkViewerFlipState? = null,
    useLightStatusIcons: Boolean = false,
    /** Called with the side shown once it is settled (after a flip or a selection). */
    onSideChange: (AlbumArtworkSide) -> Unit = {},
    imageContent: @Composable (ImageRequest, Modifier, String, (ArtworkViewerLoadStatus) -> Unit) -> Unit = { model, modifier, description, onStatus ->
        ArtworkViewerCoilImage(model, modifier, description, onStatus)
    }
) {
    val showsSides = back != null
    var selectedSide by remember(opening) { mutableStateOf(if (showsSides) initialSide else AlbumArtworkSide.FRONT) }
    val motion = motionPolicy ?: rememberArtworkViewerMotionPolicy()
    // Each side of each opening has its own loading state: a late result of the other side,
    // or of the content a side showed before, never applies.
    val frontToken = remember(opening, front) { Any() }
    val frontImage = remember(frontToken) { ArtworkViewerImageState(frontToken) }
    val backToken = remember(opening, back) { Any() }
    val backImage = remember(backToken) { ArtworkViewerImageState(backToken) }
    // Entrance, closing, flip and system bars belong to the opening, whichever side is shown.
    val request = opening
    val flip = flipState ?: remember(request) { ArtworkViewerFlipState() }
    val entrance = remember(request) { Animatable(0f) }
    var closing by remember(request) { mutableStateOf(false) }
    val latestDismiss = rememberUpdatedState(onDismiss)
    val latestSideChange = rememberUpdatedState(onSideChange)
    // Read when a gesture ends, which can be long after the gesture handler was installed.
    val latestMotion = rememberUpdatedState(motion)
    val scope = rememberCoroutineScope()
    val close = { closing = true }
    val flipEnabled = showsSides && motion.flipGestureEnabled && !closing
    LaunchedEffect(request, closing, motion.animationsEnabled) {
        entrance.animateTo(if (closing) 0f else 1f, tween(if (motion.animationsEnabled) 160 else 0))
        if (closing) latestDismiss.value()
    }
    fun showSide(side: AlbumArtworkSide) {
        if (side == selectedSide) return
        selectedSide = side
        latestSideChange.value(side)
    }
    // Turns to [target]; arriving on the other side makes it the current side, flat as shown.
    fun settleTo(target: Float) {
        flip.settling?.cancel()
        flip.settling = scope.launch {
            val spec = if (latestMotion.value.flipAnimates) {
                spring<Float>(dampingRatio = Spring.DampingRatioNoBouncy, stiffness = Spring.StiffnessMediumLow)
            } else null
            flip.settle(target, spec)
            if (target != 0f) {
                showSide(selectedSide.opposite)
                flip.completeFlip()
            }
        }
    }
    val requestSide: (AlbumArtworkSide) -> Unit = { side ->
        if (!closing) {
            when {
                // Already there, perhaps part-way through a turn: settle back flat.
                side == selectedSide -> if (flip.rotation != 0f || flip.settling?.isActive == true) settleTo(0f)
                latestMotion.value.flipAnimates -> settleTo(flip.otherSideTarget())
                else -> {
                    flip.reset()
                    showSide(side)
                }
            }
        }
    }
    LaunchedEffect(flipEnabled) { if (!flipEnabled && !closing) flip.reset() }
    // Recomposes only when the shown side changes; the angle itself is read while drawing.
    val showsOtherSide by remember(flip, motion.flipAnimates) {
        derivedStateOf { motion.flipAnimates && artworkViewerFace(flip.rotation).showsOtherSide }
    }
    val shownSide = if (showsSides && showsOtherSide) selectedSide.opposite else selectedSide
    // Decoded pixels follow the screen, never the frame: the frame settles only after the
    // dialog window receives its insets, and sizing requests from it requested every side twice.
    val configuration = LocalConfiguration.current
    val screenDensity = LocalDensity.current.density
    val decodeSize = remember(configuration.screenWidthDp, configuration.screenHeightDp, screenDensity) {
        artworkViewerScreenDecodeSize(configuration.screenWidthDp, configuration.screenHeightDp, screenDensity)
    }
    val pane = stringResource(R.string.player_artwork_viewer)
    val sourceBars = rememberPlayerSystemBarPresentation(request)
    // The viewer draws a dark scrim over a possibly light Default Player. It still inherits visibility.
    val playerBars = if (useLightStatusIcons) sourceBars?.copy(lightStatusBars = false) else sourceBars

    Dialog(onDismissRequest = close, properties = DialogProperties(
        usePlatformDefaultWidth = false, decorFitsSystemWindows = false
    )) {
        // The Compose scrim owns dimming so its open/close fade has one source.
        val window = (LocalView.current.parent as? DialogWindowProvider)?.window
        PreserveDialogSystemBarsEffect(window, playerBars)
        DisposableEffect(window) {
            val original = window?.attributes?.dimAmount
            window?.setDimAmount(0f)
            onDispose { if (original != null) window?.setDimAmount(original) }
        }
        Box(Modifier.fillMaxSize().semantics { paneTitle = pane }.testTag(ArtworkViewerDialogTag)) {
            Box(Modifier.matchParentSize()
                .background(Color.Black.copy(alpha = 0.76f * entrance.value))
                .testTag(ArtworkViewerBackdropTag)
                .pointerInput(request) { detectTapGestures { close() } })
            BoxWithConstraints(Modifier.fillMaxSize().windowInsetsPadding(WindowInsets.safeDrawing).padding(16.dp)) {
                val density = LocalDensity.current
                // The side selector sits in the space below the centered artwork; only larger
                // text needs more, so the artwork keeps its size at the default font scale.
                val selectorReserve = if (showsSides) {
                    (ArtworkViewerSelectorHeight * density.fontScale.coerceAtLeast(1f) + 8.dp - 56.dp).coerceAtLeast(0.dp) * 2
                } else 0.dp
                val width = minOf((maxWidth - 32.dp).coerceAtLeast(1.dp), 840.dp)
                val height = minOf((maxHeight - 112.dp - selectorReserve).coerceAtLeast(1.dp), 840.dp)
                val bounds = with(density) { IntSize(width.roundToPx(), height.roundToPx()) }
                val currentImage = if (selectedSide == AlbumArtworkSide.BACK && back != null) backImage else frontImage
                // A half turn per painted width, so the artwork follows the finger.
                val flipWidth = artworkViewerPaintedBounds(bounds, currentImage.intrinsicSize).width
                // Input is on the untransformed frame; the faces alone receive perspective.
                Box(Modifier.align(Alignment.Center).size(width, height).testTag(ArtworkViewerInputTag)
                    .pointerInput(request) { detectTapGestures { /* Artwork taps stay inside the modal. */ } }
                    .pointerInput(request, flipEnabled, flipWidth) {
                        if (!flipEnabled) return@pointerInput
                        val velocity = VelocityTracker()
                        try {
                            detectHorizontalDragGestures(
                                onDragStart = {
                                    velocity.resetTracking()
                                    flip.settling?.cancel()
                                    flip.begin()
                                },
                                onDragEnd = { flip.release(velocity.calculateVelocity().x, flipWidth)?.let(::settleTo) },
                                onDragCancel = { if (flip.dragging) settleTo(flip.cancel()) },
                                onHorizontalDrag = { change, amount ->
                                    change.consume()
                                    velocity.addPosition(change.uptimeMillis, change.position)
                                    flip.dragBy(amount, flipWidth)
                                }
                            )
                        } finally {
                            // Restarted (new bounds or policy) or removed mid-gesture: abandoned.
                            if (flip.dragging) settleTo(flip.cancel())
                        }
                    }, contentAlignment = Alignment.Center) {
                    val faces = if (showsSides) AlbumArtworkSide.entries else listOf(AlbumArtworkSide.FRONT)
                    faces.forEach { side ->
                        val isBack = side == AlbumArtworkSide.BACK
                        val content = if (isBack) requireNotNull(back) else front
                        val shown = side == shownSide
                        key(side) {
                            ArtworkViewerSideFace(
                                side = side,
                                content = content,
                                image = if (isBack) backImage else frontImage,
                                token = if (isBack) backToken else frontToken,
                                description = if (isBack) backDescription else frontDescription,
                                shown = shown,
                                decodeSize = decodeSize,
                                imageContent = imageContent,
                                modifier = Modifier.fillMaxSize()
                                    .then(if (shown) Modifier else Modifier.clearAndSetSemantics { })
                                    .graphicsLayer {
                                        alpha = when {
                                            !shown -> 0f
                                            motion.animationsEnabled -> entrance.value
                                            else -> 1f
                                        }
                                        val scale = if (motion.animationsEnabled) 0.94f + 0.06f * entrance.value else 1f
                                        scaleX = scale
                                        scaleY = scale
                                        rotationY = if (shown && motion.flipAnimates) artworkViewerFace(flip.rotation).rotationY else 0f
                                        cameraDistance = artworkViewerCameraDistance(bounds, this.density)
                                    }
                            )
                        }
                    }
                }
                IconButton(onClick = close, modifier = Modifier.align(Alignment.TopEnd).size(48.dp)) {
                    Icon(Icons.Filled.Close, stringResource(R.string.common_close), tint = Color.White)
                }
                if (showsSides) {
                    ArtworkViewerSideSelector(
                        selected = selectedSide,
                        onSelect = requestSide,
                        modifier = Modifier.align(Alignment.BottomCenter)
                    )
                }
            }
        }
    }
}

private val AlbumArtworkSide.opposite: AlbumArtworkSide
    get() = if (this == AlbumArtworkSide.FRONT) AlbumArtworkSide.BACK else AlbumArtworkSide.FRONT

/**
 * One side of the artwork, as the flip turns it. Its image is requested once per content and
 * kept while hidden; progress, errors and a missing side are composed only while [shown].
 */
@Composable
private fun ArtworkViewerSideFace(
    side: AlbumArtworkSide,
    content: ArtworkViewerSideContent,
    image: ArtworkViewerImageState,
    token: Any,
    description: String,
    shown: Boolean,
    decodeSize: IntSize,
    imageContent: @Composable (ImageRequest, Modifier, String, (ArtworkViewerLoadStatus) -> Unit) -> Unit,
    modifier: Modifier
) {
    val context = LocalContext.current
    val artworkUri = (content as? ArtworkViewerSideContent.Available)?.uri
    val model = remember(context, token, artworkUri, decodeSize) {
        artworkUri?.let { uri ->
            ImageRequest.Builder(context).data(uri)
                .size(decodeSize.width, decodeSize.height).scale(Scale.FIT).crossfade(false)
                .listener(onSuccess = { _, result ->
                    image.resolvedSize(token, IntSize(result.drawable.intrinsicWidth, result.drawable.intrinsicHeight))
                }).build()
        }
    }
    Box(modifier, contentAlignment = Alignment.Center) {
        when (content) {
            is ArtworkViewerSideContent.Available -> key(token) {
                imageContent(requireNotNull(model), Modifier.fillMaxSize().testTag(ArtworkViewerImageTag), description) {
                    image.update(token, it)
                }
                if (shown && image.status == ArtworkViewerLoadStatus.LOADING) {
                    ArtworkViewerLoading()
                } else if (shown && image.status == ArtworkViewerLoadStatus.ERROR) {
                    Text(stringResource(R.string.player_artwork_unavailable), color = Color.White,
                        style = MaterialTheme.typography.bodyLarge,
                        modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite })
                }
            }
            ArtworkViewerSideContent.Loading -> if (shown) ArtworkViewerLoading()
            ArtworkViewerSideContent.Missing -> if (shown) Text(
                stringResource(
                    if (side == AlbumArtworkSide.BACK) R.string.artwork_viewer_no_back_cover
                    else R.string.artwork_viewer_no_front_cover
                ),
                color = Color.White,
                style = MaterialTheme.typography.bodyLarge,
                textAlign = TextAlign.Center,
                modifier = Modifier.padding(24.dp).testTag(ArtworkViewerMissingTag)
                    .semantics { liveRegion = LiveRegionMode.Polite }
            )
        }
    }
}

internal val ArtworkViewerSelectorHeight = 48.dp

@Composable
private fun ArtworkViewerLoading() {
    val loading = stringResource(R.string.player_artwork_loading)
    CircularProgressIndicator(Modifier.size(36.dp).semantics { contentDescription = loading }, color = Color.White)
}

/** Front and Back, always both offered: a side the album lacks is shown as missing, not hidden. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun ArtworkViewerSideSelector(
    selected: AlbumArtworkSide,
    onSelect: (AlbumArtworkSide) -> Unit,
    modifier: Modifier = Modifier
) {
    val sides = AlbumArtworkSide.entries
    val colors = SegmentedButtonDefaults.colors(
        activeContainerColor = Color.White.copy(alpha = 0.26f),
        activeContentColor = Color.White,
        activeBorderColor = Color.White.copy(alpha = 0.72f),
        inactiveContainerColor = Color.Black.copy(alpha = 0.42f),
        inactiveContentColor = Color.White.copy(alpha = 0.88f),
        inactiveBorderColor = Color.White.copy(alpha = 0.48f)
    )
    SingleChoiceSegmentedButtonRow(modifier.widthIn(max = 360.dp).testTag(ArtworkViewerSideSelectorTag)) {
        sides.forEachIndexed { index, side ->
            SegmentedButton(
                selected = selected == side,
                onClick = { onSelect(side) },
                shape = SegmentedButtonDefaults.itemShape(index = index, count = sides.size),
                colors = colors,
                modifier = Modifier.weight(1f).heightIn(min = ArtworkViewerSelectorHeight)
                    .testTag(artworkViewerSideTag(side)),
                label = {
                    Text(stringResource(
                        if (side == AlbumArtworkSide.FRONT) R.string.artwork_viewer_side_front else R.string.artwork_viewer_side_back
                    ))
                }
            )
        }
    }
}

internal fun artworkViewerSideTag(side: AlbumArtworkSide): String = "artwork_viewer_side_${side.name.lowercase()}"

@Composable
private fun ArtworkViewerCoilImage(
    model: ImageRequest,
    modifier: Modifier,
    description: String,
    onStatus: (ArtworkViewerLoadStatus) -> Unit
) {
    // No retained painter, crossfade, or another song's memory-cache placeholder.
    AsyncImage(model = model, modifier = modifier, contentScale = ContentScale.Fit,
        contentDescription = description,
        onLoading = { onStatus(ArtworkViewerLoadStatus.LOADING) },
        onSuccess = { onStatus(ArtworkViewerLoadStatus.READY) },
        onError = { onStatus(ArtworkViewerLoadStatus.ERROR) })
}
