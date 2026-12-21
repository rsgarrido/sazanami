package io.github.rsgarrido.sazanami.ui.player

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.snap
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectDragGestures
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
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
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
 * a Front/Back selector is added below the artwork, Front selected, and [back] shows when chosen
 * (including when the album has no back cover, which is then said so).
 */
@Composable
internal fun NowPlayingArtworkViewerDialog(
    request: NowPlayingArtworkViewerRequest,
    onDismiss: () -> Unit,
    motionPolicy: ArtworkViewerMotionPolicy? = null,
    tiltState: ArtworkViewerTiltState? = null,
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
        tiltState = tiltState,
        useLightStatusIcons = useLightStatusIcons,
        imageContent = imageContent
    )
}

/**
 * The enlarged artwork viewer shared by Now Playing and album pages: the whole image, fitted
 * without cropping, over a dark scrim, with the same tilt, motion and system bar behavior.
 *
 * [opening] identifies one opening (referential identity), so reopening starts fresh. When [back]
 * is not null, both sides can be chosen explicitly, each with its own loading state; a side the
 * album does not have is shown as missing rather than hidden.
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
    tiltState: ArtworkViewerTiltState? = null,
    useLightStatusIcons: Boolean = false,
    imageContent: @Composable (ImageRequest, Modifier, String, (ArtworkViewerLoadStatus) -> Unit) -> Unit = { model, modifier, description, onStatus ->
        ArtworkViewerCoilImage(model, modifier, description, onStatus)
    }
) {
    val showsSides = back != null
    var selectedSide by remember(opening) { mutableStateOf(if (showsSides) initialSide else AlbumArtworkSide.FRONT) }
    val content = if (selectedSide == AlbumArtworkSide.BACK && back != null) back else front
    val description = if (selectedSide == AlbumArtworkSide.BACK && back != null) backDescription else frontDescription
    // Each side of each opening has its own loading state: a late result of the other side never applies.
    val sideOpening = remember(opening, selectedSide, content) { Any() }
    val motion = motionPolicy ?: rememberArtworkViewerMotionPolicy()
    val image = remember(sideOpening) { ArtworkViewerImageState(sideOpening) }
    // Entrance, closing, tilt and system bars belong to the opening, whichever side is shown.
    val request = opening
    val tilt = tiltState ?: remember(request) { ArtworkViewerTiltState() }
    val entrance = remember(request) { Animatable(0f) }
    var closing by remember(request) { mutableStateOf(false) }
    val latestDismiss = rememberUpdatedState(onDismiss)
    val close = { closing = true }
    val tiltEnabled = motion.tiltEnabled && content is ArtworkViewerSideContent.Available &&
        image.status == ArtworkViewerLoadStatus.READY && !closing
    LaunchedEffect(request, closing, motion.animationsEnabled) {
        entrance.animateTo(if (closing) 0f else 1f, tween(if (motion.animationsEnabled) 160 else 0))
        if (closing) latestDismiss.value()
    }
    LaunchedEffect(tiltEnabled) { if (!tiltEnabled) tilt.reset() }
    val tiltSpec = if (tilt.dragging || !motion.animationsEnabled) snap<Float>() else
        spring<Float>(dampingRatio = Spring.DampingRatioNoBouncy, stiffness = Spring.StiffnessMediumLow)
    val rotationX by animateFloatAsState(if (tiltEnabled) tilt.rotationX else 0f, tiltSpec, label = "artworkTiltX")
    val rotationY by animateFloatAsState(if (tiltEnabled) tilt.rotationY else 0f, tiltSpec, label = "artworkTiltY")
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
                val decodeSize = artworkViewerDecodeSize(bounds)
                val tiltBounds = artworkViewerTiltBounds(bounds, image.intrinsicSize)
                val context = LocalContext.current
                val artworkUri = (content as? ArtworkViewerSideContent.Available)?.uri
                val model = remember(context, sideOpening, artworkUri, decodeSize) {
                    artworkUri?.let { uri ->
                        ImageRequest.Builder(context).data(uri)
                            .size(decodeSize.width, decodeSize.height).scale(Scale.FIT).crossfade(false)
                            .listener(onSuccess = { _, result ->
                                image.resolvedSize(sideOpening, IntSize(result.drawable.intrinsicWidth, result.drawable.intrinsicHeight))
                            }).build()
                    }
                }
                // Input is on the untransformed frame; the inner artwork alone receives perspective.
                Box(Modifier.align(Alignment.Center).size(width, height).testTag(ArtworkViewerInputTag)
                    .pointerInput(request) { detectTapGestures { /* Artwork taps stay inside the modal. */ } }
                    .pointerInput(request, tiltEnabled, tiltBounds) {
                        if (!tiltEnabled) return@pointerInput
                        detectDragGestures(
                            onDragStart = { tilt.begin(rotationX, rotationY) },
                            onDrag = { change, delta -> change.consume(); tilt.dragBy(delta, tiltBounds) },
                            onDragEnd = tilt::reset,
                            onDragCancel = tilt::reset
                        )
                    }, contentAlignment = Alignment.Center) {
                    val visual = Modifier.fillMaxSize().testTag(ArtworkViewerImageTag).graphicsLayer {
                        alpha = if (motion.animationsEnabled) entrance.value else 1f
                        val scale = if (motion.animationsEnabled) 0.94f + 0.06f * entrance.value else 1f
                        scaleX = scale
                        scaleY = scale
                        this.rotationX = if (motion.tiltEnabled) rotationX.coerceIn(-ArtworkViewerTiltLimit, ArtworkViewerTiltLimit) else 0f
                        this.rotationY = if (motion.tiltEnabled) rotationY.coerceIn(-ArtworkViewerTiltLimit, ArtworkViewerTiltLimit) else 0f
                        cameraDistance = artworkViewerCameraDistance(bounds)
                    }
                    when (content) {
                        is ArtworkViewerSideContent.Available -> key(sideOpening) {
                            imageContent(requireNotNull(model), visual, description) {
                                image.update(sideOpening, it)
                            }
                            if (image.status == ArtworkViewerLoadStatus.LOADING) {
                                ArtworkViewerLoading()
                            } else if (image.status == ArtworkViewerLoadStatus.ERROR) {
                                Text(stringResource(R.string.player_artwork_unavailable), color = Color.White,
                                    style = MaterialTheme.typography.bodyLarge,
                                    modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite })
                            }
                        }
                        ArtworkViewerSideContent.Loading -> ArtworkViewerLoading()
                        ArtworkViewerSideContent.Missing -> Text(
                            stringResource(
                                if (selectedSide == AlbumArtworkSide.BACK) R.string.artwork_viewer_no_back_cover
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
                IconButton(onClick = close, modifier = Modifier.align(Alignment.TopEnd).size(48.dp)) {
                    Icon(Icons.Filled.Close, stringResource(R.string.common_close), tint = Color.White)
                }
                if (showsSides) {
                    ArtworkViewerSideSelector(
                        selected = selectedSide,
                        onSelect = { side -> if (!closing) selectedSide = side },
                        modifier = Modifier.align(Alignment.BottomCenter)
                    )
                }
            }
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
