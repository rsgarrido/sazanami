package io.github.rsgarrido.sazanami.ui.player.modern

import android.R as AndroidR
import androidx.compose.ui.res.stringResource
import io.github.rsgarrido.sazanami.R
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.painter.Painter
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import coil.request.ImageRequest
import coil.size.Precision
import io.github.rsgarrido.sazanami.data.Song
import io.github.rsgarrido.sazanami.ui.player.RetainedArtworkImage
import io.github.rsgarrido.sazanami.ui.player.artworkViewerClick

internal enum class ModernArtworkRenderingPolicy {
    Slide,
    DepthScale,
    CoverFlow,
    StackReveal
}

internal fun modernArtworkRenderingPolicy(
    style: ModernArtworkTransitionStyle
): ModernArtworkRenderingPolicy = when (style) {
    ModernArtworkTransitionStyle.SLIDE -> ModernArtworkRenderingPolicy.Slide
    ModernArtworkTransitionStyle.DEPTH_SCALE -> ModernArtworkRenderingPolicy.DepthScale
    ModernArtworkTransitionStyle.COVER_FLOW -> ModernArtworkRenderingPolicy.CoverFlow
    ModernArtworkTransitionStyle.STACK_REVEAL -> ModernArtworkRenderingPolicy.StackReveal
}

@Composable
internal fun ModernPlayerArtwork(
    carouselSongs: ModernCarouselSongs,
    carouselState: ModernArtworkCarouselState,
    artworkSize: Dp,
    transitionStyle: ModernArtworkTransitionStyle,
    style: ModernPlayerStyle,
    appearance: ModernArtworkAppearance = ModernArtworkAppearance(),
    modifier: Modifier = Modifier,
    gesturesEnabled: Boolean = true,
    renderArtwork: Boolean = true,
    onViewArtwork: ((Song) -> Unit)? = null,
    decoratePages: Boolean = true,
    artworkRequestSizePx: Int? = null,
    immersiveHeight: Dp? = null,
    immersiveTrackDetailsInset: Dp = 0.dp
) {
    val carouselItems = carouselSongs.items()

    Box(
        modifier = modifier
            .size(artworkSize, immersiveHeight ?: artworkSize)
            .onSizeChanged { size ->
                carouselState.updateArtworkWidth(size.width)
            }
            .then(rememberModernArtworkHorizontalDragModifier(carouselState, carouselSongs.current.id, gesturesEnabled)),
        contentAlignment = Alignment.Center
    ) {
        if (renderArtwork) {
            ModernPlayerArtworkPages(
                carouselItems = carouselItems,
                carouselState = carouselState,
                transitionStyle = transitionStyle,
                style = style,
                appearance = appearance,
                artworkSize = artworkSize,
                decoratePages = decoratePages,
                artworkRequestSizePx = artworkRequestSizePx,
                onViewArtwork = onViewArtwork,
                immersiveHeight = immersiveHeight,
                immersiveTrackDetailsInset = immersiveTrackDetailsInset
            )
        }
    }
}

@Composable
internal fun ModernPlayerArtworkPages(
    carouselItems: List<ModernCarouselItem>,
    carouselState: ModernArtworkCarouselState,
    transitionStyle: ModernArtworkTransitionStyle,
    style: ModernPlayerStyle,
    artworkSize: Dp,
    decoratePages: Boolean,
    appearance: ModernArtworkAppearance = ModernArtworkAppearance(),
    fitFrameProgress: Float = 1f,
    artworkRequestSizePx: Int? = null,
    modifier: Modifier = Modifier,
    onViewArtwork: ((Song) -> Unit)? = null,
    immersiveHeight: Dp? = null,
    immersiveTrackDetailsInset: Dp = 0.dp
) {
    val separateViewerRegion = immersiveHeight != null && immersiveTrackDetailsInset > 0.dp
    val viewerSong = if (separateViewerRegion && onViewArtwork != null && carouselState.isIdle &&
        fitFrameProgress == 1f) {
        carouselItems.firstOrNull { it.isCurrent }?.song?.takeIf { it.displayArtworkUri != null }
    } else null
    Box(
        modifier = modifier.fillMaxSize().then(if (immersiveHeight != null) Modifier.clipToBounds() else Modifier),
        contentAlignment = Alignment.Center
    ) {
        carouselItems.forEach { item ->
            key(item.song.id) {
                val pageModifier = Modifier.graphicsLayer {
                    val gestureOffset = normalizedModernCarouselOffset(
                        offsetX = carouselState.offsetX,
                        artworkWidthPx = carouselState.artworkWidthPx
                    )
                    val transform = modernArtworkPageTransform(
                        style = transitionStyle,
                        gestureOffset = gestureOffset,
                        restingOffset = item.restingOffsetMultiplier,
                        isCurrent = item.isCurrent
                    )
                    translationX = modernArtworkTranslationPx(
                        translationMultiplier = transform.translationMultiplier,
                        artworkWidthPx = carouselState.artworkWidthPx
                    )
                    scaleX = transform.scale
                    scaleY = transform.scale
                    alpha = transform.alpha
                    rotationY = transform.rotationY
                    if (transform.rotationY != 0f) {
                        cameraDistance = COVER_FLOW_CAMERA_DISTANCE_MULTIPLIER * density
                    }
                }.artworkViewerClick(item.song, onViewArtwork.takeIf {
                    !separateViewerRegion && item.isCurrent && carouselState.isIdle && fitFrameProgress == 1f
                })
                val contentDescription = if (item.isCurrent && viewerSong == null) {
                    stringResource(R.string.player_album_art_for, item.song.title)
                } else {
                    null
                }
                if (decoratePages && immersiveHeight == null) {
                    ModernPlayerArtworkCard(
                        song = item.song,
                        artworkSize = artworkSize,
                        style = style,
                        appearance = appearance,
                        fitFrameProgress = fitFrameProgress,
                        artworkRequestSizePx = artworkRequestSizePx,
                        contentDescription = contentDescription,
                        elevation = if (item.isCurrent) {
                            appearance.shadow.elevationDp.dp
                        } else {
                            (appearance.shadow.elevationDp * 0.55f).dp
                        },
                        modifier = pageModifier
                    )
                } else {
                    val pageElevation = appearance.shadow.elevationDp *
                        fitFrameProgress.coerceIn(0f, 1f) *
                        (if (item.isCurrent) 1f else 0.55f)
                    ModernPlayerArtworkSurface(
                        song = item.song,
                        contentDescription = contentDescription,
                        artworkSize = artworkSize,
                        style = style,
                        appearance = appearance,
                        fitFrameProgress = fitFrameProgress,
                        requestSizePx = artworkRequestSizePx,
                        elevation = pageElevation.dp,
                        modifier = pageModifier,
                        immersiveHeight = immersiveHeight,
                        immersiveTrackDetailsInset = immersiveTrackDetailsInset
                    )
                }
            }
        }
        if (viewerSong != null) {
            val label = stringResource(R.string.player_album_art_for, viewerSong.title)
            Box(Modifier.align(Alignment.TopCenter).fillMaxWidth()
                .height((requireNotNull(immersiveHeight) - immersiveTrackDetailsInset).coerceAtLeast(0.dp))
                .artworkViewerClick(viewerSong, onViewArtwork).semantics { contentDescription = label })
        }
    }
}

@Composable
private fun ModernPlayerArtworkCard(
    song: Song,
    artworkSize: Dp,
    style: ModernPlayerStyle,
    appearance: ModernArtworkAppearance,
    fitFrameProgress: Float,
    artworkRequestSizePx: Int?,
    contentDescription: String?,
    elevation: Dp,
    modifier: Modifier = Modifier
) {
    val shape = RoundedCornerShape(modernArtworkMorphCornerRadiusDp(appearance, fitFrameProgress, artworkSize.value).dp)
    Card(
        modifier = Modifier
            .size(artworkSize)
            .then(modifier)
            .artworkBorder(appearance, style.contentColor, style.accentColor, shape, fitFrameProgress),
        shape = shape,
        elevation = CardDefaults.cardElevation(defaultElevation = elevation),
        colors = CardDefaults.cardColors(
            containerColor = style.artworkContainerColor
        )
    ) {
        ModernPlayerFramedAlbumImage(
            currentSong = song,
            contentDescription = contentDescription,
            artworkSize = artworkSize,
            appearance = appearance,
            fitFrameProgress = fitFrameProgress,
            requestSizePx = artworkRequestSizePx,
            modifier = Modifier.fillMaxSize()
        )
    }
}

/** The morph page's visual surface, reusable at rest without a carousel or gesture owner. */
@Composable
internal fun ModernPlayerArtworkSurface(
    song: Song,
    contentDescription: String?,
    artworkSize: Dp,
    style: ModernPlayerStyle,
    appearance: ModernArtworkAppearance,
    elevation: Dp,
    modifier: Modifier = Modifier,
    fitFrameProgress: Float = 1f,
    requestSizePx: Int? = null,
    immersiveHeight: Dp? = null,
    immersiveTrackDetailsInset: Dp = 0.dp
) {
    val clippingPolicy = modernArtworkTransitionClippingPolicy()
    if (immersiveHeight != null) {
        val progress = fitFrameProgress.coerceIn(0f, 1f)
        val shape = RoundedCornerShape(modernImmersiveArtworkCornerRadiusDp(progress).dp)
        val strength = rememberUpdatedState(progress)
        val fit = rememberUpdatedState(appearance.fit)
        val fade = rememberUpdatedState(appearance.immersiveFade)
        val inset = rememberUpdatedState(with(LocalDensity.current) { immersiveTrackDetailsInset.toPx() })
        val decorate = remember {
            { painter: Painter ->
                ImmersiveArtworkPainter(painter, { fit.value }, { fade.value }, { strength.value }, { inset.value })
            }
        }
        Box(
            modifier.size(artworkSize, immersiveHeight).clip(shape)
                .background(style.artworkContainerColor.copy(alpha = style.artworkContainerColor.alpha * (1f - progress)))
        ) {
            ModernPlayerAlbumImage(song, contentDescription, Modifier.fillMaxSize(),
                contentScale = ContentScale.FillBounds, requestSizePx = requestSizePx, decoratePainter = decorate)
        }
        return
    }
    val pageShape = RoundedCornerShape(
        modernArtworkMorphCornerRadiusDp(appearance, fitFrameProgress, artworkSize.value).dp
    )
    Box(
        modifier = modifier
            .size(artworkSize)
            .shadow(elevation, pageShape, clip = false)
            .background(style.artworkContainerColor, pageShape)
            .graphicsLayer {
                shape = pageShape
                clip = clippingPolicy.clipArtworkCardToShape
            }
            .artworkBorder(appearance, style.contentColor, style.accentColor, pageShape, fitFrameProgress)
    ) {
        ModernPlayerFramedAlbumImage(
            currentSong = song,
            contentDescription = contentDescription,
            artworkSize = artworkSize,
            appearance = appearance,
            fitFrameProgress = fitFrameProgress,
            requestSizePx = requestSizePx,
            modifier = Modifier.fillMaxSize()
        )
    }
}

internal data class ModernArtworkFitLayout(
    val contentScale: ContentScale,
    val frameInsetFraction: Float
)

internal data class ModernArtworkTransitionClippingPolicy(
    val clipTransitionViewportToRestingBounds: Boolean,
    val clipArtworkCardToShape: Boolean
)

internal fun modernArtworkTransitionClippingPolicy() =
    MODERN_ARTWORK_TRANSITION_CLIPPING_POLICY

internal fun modernArtworkTranslationPx(
    translationMultiplier: Float,
    artworkWidthPx: Float
): Float = translationMultiplier * artworkWidthPx.coerceAtLeast(0f)

internal fun modernArtworkMorphCornerRadiusDp(
    appearance: ModernArtworkAppearance,
    transitionProgress: Float,
    artworkSizeDp: Float = Float.POSITIVE_INFINITY
): Float = interpolateMorphCornerRadius(
    collapsedRadius = 10f,
    expandedRadius = modernArtworkExpandedCornerRadiusDp(appearance, artworkSizeDp),
    progress = transitionProgress
)

internal fun modernImmersiveArtworkCornerRadiusDp(progress: Float): Float =
    interpolateMorphCornerRadius(collapsedRadius = 10f, expandedRadius = 0f, progress = progress)

internal fun modernArtworkExpandedCornerRadiusDp(appearance: ModernArtworkAppearance, artworkSizeDp: Float): Float {
    val baseline = appearance.shape.cornerRadiusDp.toFloat()
    val size = artworkSizeDp.coerceAtLeast(0f)
    return when (appearance.cornerRounding) {
        ModernArtworkCornerRounding.STANDARD -> baseline // Preserve the existing RoundedCornerShape behavior.
        ModernArtworkCornerRounding.SLIGHT -> minOf(baseline * 0.60f, size * 0.40f)
        ModernArtworkCornerRounding.GENEROUS ->
            minOf(baseline * 1.40f, maxOf(size * 0.40f, minOf(baseline, size * 0.50f)))
    }
}

internal fun modernArtworkBorderColor(
    appearance: ModernArtworkAppearance, foreground: Color, accent: Color, progress: Float
): Color? {
    if (appearance.borderThickness == ModernArtworkBorderThickness.OFF || progress <= 0f) return null
    val color = when (appearance.borderColorMode) {
        ModernArtworkBorderColorMode.ADAPTIVE -> foreground.copy(alpha = .70f)
        ModernArtworkBorderColorMode.ACCENT -> accent
        ModernArtworkBorderColorMode.CUSTOM -> Color(
            normalizeModernOpaqueColor(appearance.borderColorArgb, DEFAULT_MODERN_ARTWORK_BORDER_COLOR_ARGB).toInt()
        )
    }
    return color.copy(alpha = color.alpha * progress.coerceIn(0f, 1f))
}

private fun Modifier.artworkBorder(
    appearance: ModernArtworkAppearance, foreground: Color, accent: Color, shape: Shape, progress: Float
): Modifier {
    val color = modernArtworkBorderColor(appearance, foreground, accent, progress) ?: return this
    return border(appearance.borderThickness.widthDp.dp, color, shape)
}

internal fun modernArtworkFitLayout(fit: ModernArtworkFit): ModernArtworkFitLayout =
    when (fit) {
        ModernArtworkFit.CROP -> ModernArtworkFitLayout(
            contentScale = ContentScale.Crop,
            frameInsetFraction = 0f
        )
        ModernArtworkFit.SHOW_FULL -> ModernArtworkFitLayout(
            contentScale = ContentScale.Fit,
            frameInsetFraction = 0.055f
        )
    }

internal fun modernArtworkFrameInsetDp(
    fit: ModernArtworkFit,
    artworkSizeDp: Float,
    transitionProgress: Float = 1f
): Float = (
        artworkSizeDp.coerceAtLeast(0f) *
                modernArtworkFitLayout(fit).frameInsetFraction *
                transitionProgress.coerceIn(0f, 1f)
        ).coerceIn(0f, MAX_CONTAINED_ARTWORK_INSET_DP)

internal data class ModernArtworkRequestPolicy(
    val targetSizePx: Int?,
    val exactSize: Boolean,
    val sourceMemoryCachePlaceholderKey: String?,
    val expandedMemoryCacheKey: String?
)

internal fun modernArtworkRequestPolicy(
    expandedTargetSizePx: Int?,
    artworkIdentity: String? = null
): ModernArtworkRequestPolicy {
    val target = expandedTargetSizePx?.takeIf { it > 0 }
    return ModernArtworkRequestPolicy(
        targetSizePx = target,
        exactSize = target != null,
        sourceMemoryCachePlaceholderKey = artworkIdentity
            ?.takeIf { target != null && it.isNotBlank() },
        expandedMemoryCacheKey = artworkIdentity
            ?.takeIf { target != null && it.isNotBlank() }
            ?.let { identity ->
                modernExpandedArtworkMemoryCacheKey(
                    artworkIdentity = identity,
                    targetSizePx = requireNotNull(target)
                )
            }
    )
}

@Composable
internal fun ModernPlayerFramedAlbumImage(
    currentSong: Song,
    contentDescription: String?,
    artworkSize: Dp,
    appearance: ModernArtworkAppearance,
    modifier: Modifier = Modifier,
    fitFrameProgress: Float = 1f,
    requestSizePx: Int? = null
) {
    val fitLayout = modernArtworkFitLayout(appearance.fit)
    val inset = modernArtworkFrameInsetDp(
        fit = appearance.fit,
        artworkSizeDp = artworkSize.value,
        transitionProgress = fitFrameProgress
    ).dp
    val outerRadius = modernArtworkMorphCornerRadiusDp(
        appearance = appearance,
        transitionProgress = fitFrameProgress,
        artworkSizeDp = artworkSize.value
    )
    val innerRadius = (outerRadius - inset.value).coerceAtLeast(0f).dp
    Box(
        modifier = modifier,
        contentAlignment = Alignment.Center
    ) {
        ModernPlayerAlbumImage(
            currentSong = currentSong,
            contentDescription = contentDescription,
            modifier = Modifier
                .fillMaxSize()
                .padding(inset)
                .clip(RoundedCornerShape(innerRadius)),
            contentScale = fitLayout.contentScale,
            requestSizePx = requestSizePx
        )
    }
}

@Composable
internal fun ModernPlayerAlbumImage(
    currentSong: Song,
    contentDescription: String?,
    modifier: Modifier = Modifier,
    contentScale: ContentScale = ContentScale.Crop,
    transitionDurationMillis: Int = ModernPlayerDefaults.SongTransitionDurationMillis,
    requestSizePx: Int? = null,
    decoratePainter: ((Painter) -> Painter)? = null
) {
    val context = LocalContext.current
    val artworkIdentity = currentSong.displayArtworkUri?.toString()?.takeIf(String::isNotBlank)
    val requestPolicy = modernArtworkRequestPolicy(
        expandedTargetSizePx = requestSizePx,
        artworkIdentity = artworkIdentity
    )
    val request = remember(currentSong.displayArtworkUri, requestPolicy) {
        ImageRequest.Builder(context)
            .data(currentSong.displayArtworkUri)
            .crossfade(transitionDurationMillis)
            .placeholder(AndroidR.drawable.ic_media_play)
            .error(AndroidR.drawable.ic_media_play)
            .apply {
                requestPolicy.targetSizePx?.let { targetSize ->
                    size(targetSize)
                    if (requestPolicy.exactSize) {
                        precision(Precision.EXACT)
                    }
                }
                requestPolicy.sourceMemoryCachePlaceholderKey?.let { key ->
                    placeholderMemoryCacheKey(key)
                }
                requestPolicy.expandedMemoryCacheKey?.let { key ->
                    memoryCacheKey(key)
                }
            }
            .build()
    }

    RetainedArtworkImage(
        model = request,
        artworkIdentity = artworkIdentity,
        requestKey = requestPolicy,
        contentDescription = contentDescription,
        modifier = modifier,
        contentScale = contentScale,
        decoratePainter = decoratePainter
    )
}

private const val MAX_CONTAINED_ARTWORK_INSET_DP = 16f

private val MODERN_ARTWORK_TRANSITION_CLIPPING_POLICY =
    ModernArtworkTransitionClippingPolicy(
        clipTransitionViewportToRestingBounds = false,
        clipArtworkCardToShape = true
    )
