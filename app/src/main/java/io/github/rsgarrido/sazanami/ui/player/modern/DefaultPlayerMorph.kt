package io.github.rsgarrido.sazanami.ui.player.modern

import io.github.rsgarrido.sazanami.ui.state.playbackPlayPauseShowsPause

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.absoluteOffset
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.height
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Pause
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.AbsoluteAlignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.RoundRect
import androidx.compose.ui.res.stringResource
import io.github.rsgarrido.sazanami.R
import io.github.rsgarrido.sazanami.data.Song
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.RectangleShape
import androidx.compose.foundation.shape.GenericShape
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.drawscope.clipPath
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.lerp
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.layout.layout
import kotlin.math.roundToInt

data class DefaultPlayerMorphVisualState(
    val isReady: Boolean,
    val backgroundAlpha: Float,
    val metadataAlpha: Float,
    val controlsAlpha: Float,
    val expensiveContentActive: Boolean,
    /** The expanded slots draw and expose the persistent elements when they own the endpoint. */
    val expandedOwnsPersistentContent: Boolean = false
)

@Composable
internal fun DefaultPlayerMorph(
    progress: Float,
    geometry: DefaultPlayerMorphGeometry?,
    carouselPresentation: ModernArtworkCarouselPresentation,
    artworkTransitionStyle: ModernArtworkTransitionStyle,
    isPlaying: Boolean,
    onPlayPauseClick: () -> Unit,
    style: ModernPlayerStyle,
    appearance: ModernPlayerAppearance,
    artworkPalette: ModernArtworkPalette,
    expandedArtworkRequestSizePx: Int?,
    modifier: Modifier = Modifier,
    onOpenArtistClick: (() -> Unit)? = null,
    metadataGestureModifier: Modifier = Modifier,
    artworkGestureModifier: Modifier = Modifier,
    onViewArtwork: ((Song) -> Unit)? = null,
    persistentContentPadding: PaddingValues? = null,
    // Opt-in hosts can retain the settled expanded surface until matching geometry is ready.
    showExpandedWhileMeasuring: Boolean = false,
    keepExpandedScrollEndpoint: Boolean = false,
    immersiveLayout: DefaultPlayerLayout? = null,
    expandedContent: @Composable (DefaultPlayerMorphVisualState) -> Unit
) {
    val safeProgress = progress.coerceIn(0f, 1f)
    val ready = geometry != null
    // Accessibility scroll-to-item requires the real action to be a descendant of the scroll
    // container. A floating sibling cannot scroll an offscreen destination into view.
    val immersive = immersiveLayout?.immersiveArtworkHeight != null
    val expandedEndpoint = (keepExpandedScrollEndpoint || immersive) && safeProgress == 1f
    val expandedFallback = !ready && (expandedEndpoint || showExpandedWhileMeasuring && safeProgress > 0f)
    val visualState = DefaultPlayerMorphVisualState(
        isReady = ready,
        backgroundAlpha = if (ready) {
            morphProgressWindow(
                safeProgress,
                DefaultPlayerMorphSpec.BackgroundRevealStart,
                DefaultPlayerMorphSpec.BackgroundRevealEnd
            )
        } else if (expandedFallback) 1f else 0f,
        metadataAlpha = if (ready) {
            morphProgressWindow(
                safeProgress,
                DefaultPlayerMorphSpec.MetadataRevealStart,
                DefaultPlayerMorphSpec.MetadataRevealEnd
            )
        } else if (expandedFallback) 1f else 0f,
        controlsAlpha = if (ready) {
            morphProgressWindow(
                safeProgress,
                DefaultPlayerMorphSpec.ControlsRevealStart,
                DefaultPlayerMorphSpec.ControlsRevealEnd
            )
        } else if (expandedFallback) 1f else 0f,
        expensiveContentActive = expandedFallback || ready && shouldRunDefaultExpandedWork(safeProgress),
        expandedOwnsPersistentContent = expandedFallback || expandedEndpoint
    )

    Box(modifier = modifier.fillMaxSize()) {
        Box(
            modifier = Modifier
                .fillMaxSize()
                .graphicsLayer { alpha = if (ready || expandedFallback) 1f else 0f }
                .drawWithContent {
                    if (expandedFallback) {
                        drawContent()
                        return@drawWithContent
                    }
                    val surface = geometry?.surface ?: return@drawWithContent
                    val radius = interpolateMorphCornerRadius(
                        collapsedRadius = 18.dp.toPx(),
                        expandedRadius = 0f,
                        progress = safeProgress
                    )
                    val clipPath = Path().apply {
                        addRoundRect(
                            RoundRect(
                                rect = surface,
                                cornerRadius = CornerRadius(radius, radius)
                            )
                        )
                    }
                    clipPath(clipPath) {
                        this@drawWithContent.drawContent()
                    }
                }
        ) {
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .background(
                        lerpColor(
                            MaterialTheme.colorScheme.surfaceContainerHighest,
                            style.backgroundColor,
                            if (expandedFallback) 1f else safeProgress
                        )
                    )
            )
            expandedContent(visualState)
        }

        if (geometry != null && !expandedEndpoint) {
            // Clip floating elements to the scroll viewport while they travel.
            // The clip changes neither the logical host origin nor endpoint rectangle coordinates.
            val floatingArtwork: @Composable () -> Unit = {
                val artworkAlpha = defaultMorphSourceAlpha(geometry.artworkHasDestination, safeProgress)
                if (artworkAlpha > 0f) DefaultMorphArtwork(
                    carouselPresentation = carouselPresentation,
                    transitionStyle = artworkTransitionStyle,
                    bounds = geometry.artwork,
                    progress = if (geometry.artworkHasDestination) safeProgress else 0f,
                    style = style,
                    appearance = appearance.artwork,
                    expandedArtworkRequestSizePx = expandedArtworkRequestSizePx,
                    gestureModifier = if (geometry.artworkHasDestination) artworkGestureModifier else Modifier,
                    onViewArtwork = onViewArtwork.takeIf { geometry.artworkHasDestination },
                    contentAlpha = artworkAlpha,
                    sourceOnly = !geometry.artworkHasDestination,
                    immersive = immersive && geometry.artworkHasDestination,
                    trackDetailsFraction = immersiveLayout?.let { layout ->
                        val height = layout.immersiveArtworkHeight?.value ?: 0f
                        if (height > 0f) layout.immersiveTrackDetailsInset.value / height else 0f
                    } ?: 0f
                )
            }
            if (immersive) {
                Box(Modifier.fillMaxSize().clipFloatingContent(immersiveLayout?.immersiveArtworkViewportPadding),
                    contentAlignment = AbsoluteAlignment.TopLeft) { floatingArtwork() }
            }
            Box(
                Modifier.fillMaxSize().clipFloatingContent(persistentContentPadding),
                contentAlignment = AbsoluteAlignment.TopLeft
            ) {
                if (!immersive) floatingArtwork()
                val metadataHasDestination = geometry.metadataVisibility.hasDestination
                val metadataAlpha = defaultMorphSourceAlpha(metadataHasDestination, safeProgress)
                if (metadataAlpha > 0f) DefaultMorphTitleArtist(
                    carouselPresentation = carouselPresentation,
                    transitionStyle = artworkTransitionStyle,
                    bounds = geometry.text,
                    progress = if (metadataHasDestination) safeProgress else 0f,
                    style = style,
                    layoutAppearance = appearance.layout,
                    metadataAppearance = appearance.metadata,
                    onOpenArtistClick = onOpenArtistClick.takeIf { metadataHasDestination },
                    gestureModifier = if (metadataHasDestination) metadataGestureModifier else Modifier,
                    visibility = if (metadataHasDestination) geometry.metadataVisibility else DefaultMorphMetadataVisibility(),
                    contentAlpha = metadataAlpha,
                    sourceOnly = !metadataHasDestination
                )
                DefaultMorphPlayPause(
                    isPlaying = isPlaying,
                    bounds = geometry.playPause,
                    progress = safeProgress,
                    onClick = onPlayPauseClick,
                    style = style,
                    appearance = appearance.controls,
                    artworkPalette = artworkPalette
                )
            }
        }
        if (ready || expandedFallback) {
            DefaultPlayerImmersiveStatusScrim(appearance, immersiveLayout?.immersiveStatusBarInset ?: 0.dp,
                if (expandedFallback) 1f else morphProgressWindow(safeProgress, .82f, 1f),
                modifier = Modifier.drawWithContent {
                    val surface = geometry?.surface
                    if (expandedFallback || surface == null) drawContent() else {
                        clipRect(surface.left, surface.top, surface.right, surface.bottom) {
                            this@drawWithContent.drawContent()
                        }
                    }
                })
        }
    }
}

@Composable
private fun Modifier.clipFloatingContent(padding: PaddingValues?): Modifier {
    if (padding == null) return this
    val density = LocalDensity.current
    val direction = LocalLayoutDirection.current
    val bounds = remember(padding, density, direction) {
        with(density) {
            val left = padding.calculateLeftPadding(direction).toPx()
            val top = padding.calculateTopPadding().toPx()
            val right = padding.calculateRightPadding(direction).toPx()
            val bottom = padding.calculateBottomPadding().toPx()
            GenericShape { size, _ ->
                addRect(Rect(left, top, maxOf(left, size.width - right), maxOf(top, size.height - bottom)))
            }
        }
    }
    return graphicsLayer {
        shape = bounds
        clip = true
    }
}

@Composable
private fun DefaultMorphArtwork(
    carouselPresentation: ModernArtworkCarouselPresentation,
    transitionStyle: ModernArtworkTransitionStyle,
    bounds: androidx.compose.ui.geometry.Rect,
    progress: Float,
    style: ModernPlayerStyle,
    appearance: ModernArtworkAppearance,
    expandedArtworkRequestSizePx: Int?,
    gestureModifier: Modifier,
    onViewArtwork: ((Song) -> Unit)?,
    contentAlpha: Float = 1f,
    sourceOnly: Boolean = false,
    immersive: Boolean = false,
    trackDetailsFraction: Float = 0f
) {
    val density = LocalDensity.current
    val clippingPolicy = modernArtworkTransitionClippingPolicy()
    Box(
        modifier = Modifier
            .placeInHostBounds(bounds)
            .then(gestureModifier)
            .suppressDefaultMorphSemantics(sourceOnly && contentAlpha < 1f)
            .graphicsLayer {
                alpha = contentAlpha
                clip = clippingPolicy.clipTransitionViewportToRestingBounds
            }
    ) {
        ModernPlayerArtworkPages(
            carouselItems = carouselPresentation.songs.items(),
            carouselState = carouselPresentation.state,
            transitionStyle = transitionStyle,
            style = style,
            artworkSize = with(density) {
                bounds.width.coerceAtLeast(1f).toDp()
            },
            decoratePages = false,
            appearance = appearance,
            fitFrameProgress = progress,
            artworkRequestSizePx = expandedArtworkRequestSizePx,
            onViewArtwork = onViewArtwork.takeIf { progress == 1f },
            immersiveHeight = if (immersive) with(density) { bounds.height.coerceAtLeast(1f).toDp() } else null,
            immersiveTrackDetailsInset = if (immersive) with(density) { bounds.height.toDp() * trackDetailsFraction } else 0.dp
        )
    }
}

@Composable
private fun DefaultMorphTitleArtist(
    carouselPresentation: ModernArtworkCarouselPresentation,
    transitionStyle: ModernArtworkTransitionStyle,
    bounds: androidx.compose.ui.geometry.Rect,
    progress: Float,
    style: ModernPlayerStyle,
    layoutAppearance: ModernLayoutAppearance,
    metadataAppearance: ModernMetadataAppearance,
    onOpenArtistClick: (() -> Unit)?,
    gestureModifier: Modifier,
    visibility: DefaultMorphMetadataVisibility = DefaultMorphMetadataVisibility(),
    contentAlpha: Float = 1f,
    sourceOnly: Boolean = false
) {
    val useCenteredAlignment =
        layoutAppearance.metadataAlignment == ModernMetadataAlignment.CENTER && progress >= 0.72f
    val titleLines = if (progress < 0.55f) 1 else DefaultPlayerTitleLineCount
    val typography = MaterialTheme.typography
    val expandedText = resolveModernMetadataTextStyles(typography, metadataAppearance)
    val titleStyle = lerp(
        typography.titleMedium,
        expandedText.title,
        progress
    )
    val artistStyle = lerp(
        typography.bodySmall,
        expandedText.artist,
        progress
    )
    Box(
        modifier = Modifier.placeInHostBounds(bounds)
            .then(if (contentAlpha != 1f) Modifier.graphicsLayer { alpha = contentAlpha } else Modifier)
            .suppressDefaultMorphSemantics(sourceOnly && contentAlpha < 1f),
        contentAlignment = if (useCenteredAlignment) Alignment.TopCenter else Alignment.TopStart
    ) {
        carouselPresentation.songs.items().forEach { item ->
            key(item.song.id) {
                Column(
                    modifier = Modifier
                        .fillMaxSize()
                        .graphicsLayer {
                            val gestureOffset = normalizedModernCarouselOffset(
                                offsetX = carouselPresentation.state.offsetX,
                                artworkWidthPx =
                                    carouselPresentation.state.artworkWidthPx
                            )
                            val transform = modernMetadataPageTransform(
                                style = transitionStyle,
                                gestureOffset = gestureOffset,
                                restingOffset = item.restingOffsetMultiplier,
                                isCurrent = item.isCurrent
                            )
                            translationX =
                                transform.translationMultiplier * bounds.width
                            scaleX = transform.scale
                            scaleY = transform.scale
                            alpha = transform.alpha
                            rotationY = transform.rotationY
                            transformOrigin =
                                androidx.compose.ui.graphics.TransformOrigin.Center
                            if (transform.rotationY != 0f) {
                                cameraDistance =
                                    COVER_FLOW_METADATA_CAMERA_DISTANCE_MULTIPLIER *
                                        density
                            }
                        }
                        .suppressDefaultMorphSemantics(!item.isCurrent)
                        .then(if (item.isCurrent) gestureModifier else Modifier),
                    horizontalAlignment = if (useCenteredAlignment) {
                        Alignment.CenterHorizontally
                    } else {
                        Alignment.Start
                    }
                ) {
                    val titleAlpha = defaultMorphSourceAlpha(visibility.title, progress)
                    val artistAlpha = defaultMorphSourceAlpha(visibility.artist, progress)
                    if (titleAlpha > 0f) Text(
                text = item.song.title.ifBlank { stringResource(R.string.player_unknown_title) },
                        style = titleStyle,
                        color = lerpColor(
                            MaterialTheme.colorScheme.onSurface,
                            style.contentColor,
                            progress
                        ),
                        maxLines = titleLines,
                        textAlign = if (useCenteredAlignment) TextAlign.Center else TextAlign.Start,
                        modifier = Modifier.fillMaxWidth()
                            .fadeMetadataChild(titleAlpha)
                            .suppressDefaultMorphSemantics(!visibility.title && progress > 0f)
                    )
                    if (titleAlpha > 0f && artistAlpha > 0f) Spacer(
                        modifier = Modifier.height(
                            (metadataAppearance.spacing.titleArtistGapDp * progress * minOf(titleAlpha, artistAlpha)).dp
                        )
                    )
                    if (artistAlpha > 0f) Text(
                text = item.song.artist.ifBlank { stringResource(R.string.player_unknown_artist) },
                        style = artistStyle,
                        color = lerpColor(
                            MaterialTheme.colorScheme.onSurfaceVariant,
                            metadataAppearance.secondaryEmphasis.resolveColor(style.secondaryContentColor, style.contentColor),
                            progress
                        ),
                        maxLines = 1,
                        textAlign = if (useCenteredAlignment) TextAlign.Center else TextAlign.Start,
                        modifier = Modifier
                            .fadeMetadataChild(artistAlpha)
                            .suppressDefaultMorphSemantics(!visibility.artist && progress > 0f)
                            .artistNavigationClick(
                            onOpenArtistClick.takeIf {
                                visibility.artist && item.isCurrent && progress == 1f &&
                                        carouselPresentation.state.offsetX == 0f
                            }
                        )
                    )
                }
            }
        }
    }
}

@Composable
private fun DefaultMorphPlayPause(
    isPlaying: Boolean,
    bounds: androidx.compose.ui.geometry.Rect,
    progress: Float,
    onClick: () -> Unit,
    style: ModernPlayerStyle,
    appearance: ModernControlAppearance,
    artworkPalette: ModernArtworkPalette
) {
    val expandedSurfaceAlpha = morphProgressWindow(progress, 0.20f, 0.72f)
    val shape = modernPrimaryControlMorphShape(appearance.style, progress)
    val accentColor by animateColorAsState(
        targetValue = resolveModernControlAccentColor(appearance, artworkPalette, style),
        animationSpec = tween(ModernPlayerDefaults.BackgroundTransitionDurationMillis),
        label = "defaultMorphControlAccent"
    )
    val decoratedModifier = when (appearance.style) {
        ModernControlStyle.MINIMAL -> Modifier
        ModernControlStyle.GLASS -> Modifier
            .shadow(
                elevation = (14f * expandedSurfaceAlpha).dp,
                shape = shape
            )
            .background(
                brush = Brush.verticalGradient(
                    listOf(
                        style.primaryControlSurfaceTopColor.copy(
                            alpha = style.primaryControlSurfaceTopColor.alpha *
                                    expandedSurfaceAlpha
                        ),
                        style.primaryControlSurfaceBottomColor.copy(
                            alpha = style.primaryControlSurfaceBottomColor.alpha *
                                    expandedSurfaceAlpha
                        )
                    )
                ),
                shape = shape
            )
            .border(
                width = expandedSurfaceAlpha.dp,
                color = style.primaryControlSurfaceBorderColor.copy(
                    alpha = style.primaryControlSurfaceBorderColor.alpha *
                            expandedSurfaceAlpha
                ),
                shape = shape
            )
        ModernControlStyle.TONAL -> Modifier
            .shadow((8f * expandedSurfaceAlpha).dp, shape)
            .background(
                accentColor.copy(alpha = 0.88f * expandedSurfaceAlpha),
                shape
            )
        ModernControlStyle.OUTLINE -> Modifier.border(
            width = (1.5f * expandedSurfaceAlpha).dp,
            color = accentColor.copy(alpha = 0.9f * expandedSurfaceAlpha),
            shape = shape
        )
        ModernControlStyle.KEYCAPS, ModernControlStyle.CAPSULE ->
            modernAdditionalPrimaryControlSurface(appearance.style, style, accentColor, expandedSurfaceAlpha, shape)
    }
    val legacyIcon = appearance.emphasis == ModernPlayPauseEmphasis.STANDARD &&
        appearance.distribution == ModernControlDistribution.STANDARD && !appearance.style.hasAdditionalSurface
    val destinationIconDp = if (legacyIcon) 50f else with(LocalDensity.current) {
        appearance.primaryIconSizeDp(minOf(bounds.width, bounds.height).toDp().value)
    }
    Box(
        modifier = Modifier
            .placeInHostBounds(bounds)
            .then(decoratedModifier),
        contentAlignment = Alignment.Center
    ) {
        IconButton(
            onClick = onClick,
            modifier = Modifier.fillMaxSize()
        ) {
            Icon(
                imageVector = if (playbackPlayPauseShowsPause(isPlaying)) Icons.Filled.Pause else Icons.Filled.PlayArrow,
                contentDescription = stringResource(if (playbackPlayPauseShowsPause(isPlaying)) R.string.player_pause else R.string.player_play),
                tint = lerpColor(
                    MaterialTheme.colorScheme.onSurface,
                    appearance.style.primaryIconColor(style, accentColor),
                    progress
                ),
                modifier = Modifier.size((24f + (destinationIconDp - 24f) * progress).dp)
            )
        }
    }
}

// Keep the combined group continuous when only one destination child survives. Its fading
// sibling's occupied height and gap approach zero before it leaves composition at progress 1.
// The ordinary two-child path adds no modifiers and retains its original measurements.
private fun Modifier.fadeMetadataChild(fraction: Float): Modifier =
    if (fraction == 1f) this else graphicsLayer { alpha = fraction; clip = true }
        .layout { measurable, constraints ->
            val child = measurable.measure(constraints)
            layout(child.width, (child.height * fraction).roundToInt()) { child.place(0, 0) }
        }

internal fun Modifier.hiddenFromDefaultMorph(hidden: Boolean): Modifier =
    if (!hidden) {
        this
    } else {
        graphicsLayer { alpha = 0f }
            .clearAndSetSemantics { }
    }

internal fun Modifier.suppressDefaultMorphSemantics(suppress: Boolean): Modifier =
    if (suppress) clearAndSetSemantics { } else this

@Composable
private fun Modifier.placeInHostBounds(
    bounds: androidx.compose.ui.geometry.Rect
): Modifier {
    val density = LocalDensity.current
    return with(density) {
        this@placeInHostBounds
            .absoluteOffset {
                IntOffset(
                    x = bounds.left.roundToInt(),
                    y = bounds.top.roundToInt()
                )
            }
            .size(
                width = bounds.width.coerceAtLeast(1f).toDp(),
                height = bounds.height.coerceAtLeast(1f).toDp()
            )
    }
}

private fun lerpColor(start: Color, end: Color, progress: Float): Color =
    Color(
        red = start.red + (end.red - start.red) * progress,
        green = start.green + (end.green - start.green) * progress,
        blue = start.blue + (end.blue - start.blue) * progress,
        alpha = start.alpha + (end.alpha - start.alpha) * progress
    )
