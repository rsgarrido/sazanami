package io.github.rsgarrido.sazanami.ui.player.modern

import androidx.compose.foundation.background
import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.requiredSize
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.QueueMusic
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.remember
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.res.stringResource
import io.github.rsgarrido.sazanami.R
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import io.github.rsgarrido.sazanami.data.Song
import io.github.rsgarrido.sazanami.data.membershipKey
import io.github.rsgarrido.sazanami.player.RepeatMode
import io.github.rsgarrido.sazanami.player.customization.DefaultPlayerElement
import io.github.rsgarrido.sazanami.player.audioquality.AudioQualityRepository
import io.github.rsgarrido.sazanami.player.waveform.WaveformData
import io.github.rsgarrido.sazanami.player.waveform.WaveformRepository
import io.github.rsgarrido.sazanami.ui.player.PlayerMorphState
import io.github.rsgarrido.sazanami.ui.player.PlayerPresentation
import io.github.rsgarrido.sazanami.ui.player.PlayerLyricsTransitionState

@Composable
internal fun ModernExpandedPlayer(
    currentSong: Song?,
    previousPreviewSong: Song? = null,
    nextPreviewSong: Song? = null,
    artworkTransitionStyle: ModernArtworkTransitionStyle = ModernArtworkTransitionStyle.SLIDE,
    appearance: ModernPlayerAppearance = ModernPlayerAppearance.Default,
    waveformData: WaveformData? = null,
    artworkPalette: ModernArtworkPalette? = null,
    isPlaying: Boolean,
    isShuffleEnabled: Boolean,
    repeatMode: RepeatMode,
    currentPosition: Int,
    duration: Int,
    isCurrentSongFavorite: Boolean,
    onPlayPauseClick: () -> Unit,
    onPreviousClick: () -> Unit,
    onNextClick: () -> Unit,
    onSeekChange: (Int) -> Unit,
    onShuffleClick: () -> Unit,
    onRepeatClick: () -> Unit,
    onCollapseClick: () -> Unit,
    onOpenAlbumClick: (() -> Unit)? = null,
    onOpenArtistClick: (() -> Unit)? = null,
    onTrackInfoClick: (() -> Unit)? = null,
    onViewArtwork: ((Song) -> Unit)? = null,
    playerMorphState: PlayerMorphState,
    lyricsTransitionState: PlayerLyricsTransitionState,
    onOpenUpNextClick: () -> Unit,
    onToggleFavoriteClick: (Song) -> Unit,
    onOpenMoreClick: (() -> Unit)? = null,
    modifier: Modifier = Modifier,
    style: ModernPlayerStyle = ModernPlayerDefaults.style(),
    albumArtSize: Dp = ModernPlayerDefaults.MaximumArtworkSize,
    defaultPlayerLayout: DefaultPlayerLayout? = null,
    expandedMeasurements: DefaultPlayerMorphBounds.ExpandedMeasurements? = null,
    defaultMorphVisualState: DefaultPlayerMorphVisualState? = null,
    defaultMorphDragRangePx: Float? = null,
    carouselPresentation: ModernArtworkCarouselPresentation? = null,
    lyricsContent: @Composable () -> Unit = {},
    runtimePlan: DefaultPlayerRuntimePlan? = null,
    expandedArtworkRequestSizePx: Int? = null,
    verticalScrollState: ScrollState = rememberScrollState(),
    hostOwnsVerticalDrag: Boolean = false
) {
    if (currentSong == null) {
        return
    }

    val context = LocalContext.current
    val rememberedArtworkPalette = if (artworkPalette == null) {
        rememberModernArtworkPalette(currentSong, style.accentColor)
    } else {
        null
    }
    val resolvedArtworkPalette = artworkPalette ?: requireNotNull(rememberedArtworkPalette)
    val audioQualityRepository = remember(context) { AudioQualityRepository(context) }
    val ownedCarouselPresentation =
        if (carouselPresentation == null) {
            rememberModernArtworkCarouselPresentation(
                currentSong = currentSong,
                previousPreviewSong = previousPreviewSong,
                nextPreviewSong = nextPreviewSong,
                onPreviousClick = onPreviousClick,
                onNextClick = onNextClick
            )
        } else {
            null
        }
    val activeCarouselPresentation =
        carouselPresentation ?: requireNotNull(ownedCarouselPresentation)
    val carouselState = activeCarouselPresentation.state
    val displayedCarouselSongs = activeCarouselPresentation.songs

    var containerHeightPx by remember { mutableFloatStateOf(1f) }
    val dragProgress = 1f - playerMorphState.progress
    val expandedOwnsPersistentContent = defaultMorphVisualState == null ||
        defaultMorphVisualState.expandedOwnsPersistentContent
    val morphOwnsPersistentContent = defaultMorphVisualState?.isReady == true && !expandedOwnsPersistentContent
    val expandedVisible = expandedOwnsPersistentContent || morphOwnsPersistentContent
    val plannedEndpointHidden = runtimePlan != null && !expandedVisible
    val expandedControlsInteractive = !plannedEndpointHidden &&
        (defaultMorphVisualState == null || playerMorphState.settledPresentation == PlayerPresentation.Expanded)
    val unclippedDestinations = usesDefaultPlayerVerticalScroll(appearance, defaultPlayerLayout, runtimePlan)
    // The lyrics overlay transforms the entire expanded layer. Measurements taken under that
    // transform would be transformed again by the floating owner. Reattach the publisher when
    // the layer is neutral. A stationary lyrics panel does not hold up configuration application.
    fun canPublishDestinations(): Boolean = runtimePlan == null ||
        (!lyricsTransitionState.lyricsOwnsInput && !lyricsTransitionState.isDragging)
    val destinationPublisher = expandedMeasurements.takeIf { canPublishDestinations() }

    BoxWithConstraints(
        modifier = modifier
            .fillMaxSize()
            .background(
                Color.Black.copy(
                    alpha = if (defaultMorphVisualState == null) {
                        0.24f * (1f - dragProgress)
                    } else {
                        0f
                    }
                )
            )
            .onSizeChanged { size ->
                containerHeightPx = size.height.toFloat().coerceAtLeast(1f)
            }
    ) {
        val foregroundAlbumArtSize = defaultPlayerLayout?.artworkSize
            ?: verticalDefaultArtworkSize(maxWidth, maxHeight, appearance, albumArtSize)

        Box(
            modifier = Modifier
                .fillMaxSize()
                .graphicsLayer {
                    if (defaultMorphVisualState == null) {
                        translationY = dragProgress * containerHeightPx * 0.46f
                        val contentScale = 1f - dragProgress * 0.04f
                        scaleX = contentScale
                        scaleY = contentScale
                        alpha = 1f - dragProgress * 0.1f
                        shape = RoundedCornerShape(28.dp * dragProgress)
                        clip = dragProgress > 0f
                    }
                }
                .background(
                    if (defaultMorphVisualState == null) {
                        style.backgroundColor
                    } else {
                        Color.Transparent
                    }
                )
                .then(
                    if (hostOwnsVerticalDrag) Modifier else rememberModernPlayerVerticalDragModifier(
                        playerMorphState, lyricsTransitionState,
                        containerHeightPx, defaultMorphDragRangePx
                    )
                )
        ) {
            if (defaultMorphVisualState == null ||
                defaultMorphVisualState.expensiveContentActive
            ) {
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .graphicsLayer {
                            alpha = defaultMorphVisualState?.backgroundAlpha ?: 1f
                        }
                ) {
                    ModernPlayerBackground(
                        currentSong = currentSong,
                        style = style,
                        playerAppearance = appearance,
                        artworkPalette = resolvedArtworkPalette,
                        statusBarInset = if (defaultPlayerLayout?.immersiveArtworkHeight != null) 0.dp
                            else defaultPlayerLayout?.safePadding?.calculateTopPadding() ?: 0.dp
                    )
                }
            }

            // Layout slots share the existing callbacks, carousel and visual-ownership policies.
            val artwork: @Composable () -> Unit = {
                ModernPlayerArtwork(
                    carouselSongs = displayedCarouselSongs,
                    carouselState = carouselState,
                    artworkSize = foregroundAlbumArtSize,
                    transitionStyle = artworkTransitionStyle,
                    style = style,
                    appearance = appearance.artwork,
                    modifier = Modifier
                        .onGloballyPositioned { coordinates ->
                            if (canPublishDestinations()) destinationPublisher?.artwork(
                                coordinates.defaultPlayerDestinationBounds(unclippedDestinations))
                        }
                        .hiddenFromDefaultMorph(morphOwnsPersistentContent),
                    gesturesEnabled = !lyricsTransitionState.lyricsInteractive &&
                        (runtimePlan == null || expandedOwnsPersistentContent),
                    renderArtwork = expandedOwnsPersistentContent,
                    decoratePages = defaultMorphVisualState == null,
                    artworkRequestSizePx = expandedArtworkRequestSizePx,
                    immersiveHeight = defaultPlayerLayout?.immersiveArtworkHeight,
                    immersiveTrackDetailsInset = defaultPlayerLayout?.immersiveTrackDetailsInset ?: 0.dp,
                    onViewArtwork = modernArtworkClickCallback(
                        onViewArtwork, displayedCarouselSongs.current, currentSong,
                        playerMorphState, lyricsTransitionState, carouselState,
                        hasVisibleOwner = expandedOwnsPersistentContent
                    )
                )
            }
            val verticalUtilityHeight = defaultPlayerLayout?.verticalUtilityHeight
            val displayedTrackIsCurrent = displayedCarouselSongs.current.membershipKey() == currentSong.membershipKey()
            val qualityMatchesVisibleTrack = displayedTrackIsCurrent && carouselState.isIdle
            val trackInfoAction = onTrackInfoClick.takeIf {
                canUseModernTrackAction(
                    playerMorphState, lyricsTransitionState,
                    carouselAllowsAction = if (verticalUtilityHeight != null) carouselState.isIdle else carouselState.offsetX == 0f,
                    hasExpandedContent = expandedOwnsPersistentContent || defaultMorphVisualState?.metadataAlpha == 1f,
                    isCurrentTrackDisplayed = displayedTrackIsCurrent
                )
            }
            val metadata: @Composable () -> Unit = {
                ModernPlayerMetadataCarousel(
                    carouselSongs = displayedCarouselSongs,
                    carouselState = carouselState,
                    audioQualityRepository = audioQualityRepository,
                    transitionStyle = artworkTransitionStyle,
                    style = style,
                    layoutAppearance = appearance.layout,
                    unclippedDestinationBounds = unclippedDestinations,
                    measurementIdentity = destinationPublisher?.identity,
                    runtimePlan = runtimePlan,
                    metadataAppearance = appearance.metadata,
                    modifier = Modifier.fillMaxWidth(),
                    onPersistentContentBoundsChanged = { bounds ->
                        if (canPublishDestinations()) destinationPublisher?.metadata(bounds)
                    },
                    hidePersistentContent = morphOwnsPersistentContent,
                    onOpenAlbumClick = onOpenAlbumClick.takeUnless { plannedEndpointHidden },
                    onTrackInfoClick = trackInfoAction,
                    onOpenArtistClick = modernArtistClickCallback(
                        onClick = onOpenArtistClick,
                        playerMorphState = playerMorphState,
                        lyricsTransitionState = lyricsTransitionState,
                        carouselOffsetX = carouselState.offsetX,
                        hasVisibleContent = expandedOwnsPersistentContent,
                        isCurrentTrackDisplayed = displayedCarouselSongs.current.membershipKey() ==
                                currentSong.membershipKey()
                    ),
                    expandedContentAlpha =
                        defaultMorphVisualState?.metadataAlpha ?: 1f,
                    loadExpandedMetadata = defaultMorphVisualState?.expensiveContentActive ?: true,
                    verticalQualityVisible = qualityMatchesVisibleTrack.takeIf { verticalUtilityHeight != null }
                )
            }
            val actions: @Composable () -> Unit = {
                val modifier = Modifier.fillMaxWidth().suppressDefaultMorphSemantics(!expandedControlsInteractive)
                val moreEnabled = canUseModernTrackAction(
                    playerMorphState, lyricsTransitionState, carouselAllowsAction = carouselState.isIdle,
                    hasExpandedContent = expandedVisible, isCurrentTrackDisplayed = displayedTrackIsCurrent
                )
                val moreAlpha = modernMoreVisualAlpha(playerMorphState.progress, lyricsTransitionState, expandedVisible)
                if (verticalUtilityHeight != null) {
                    DefaultPlayerVerticalUtilityRow(
                        verticalUtilityHeight, style, onOpenMoreClick, onOpenUpNextClick,
                        modifier, moreEnabled, moreAlpha, expandedControlsInteractive
                    )
                } else {
                    ModernPlayerUtilityActions(
                        onOpenMoreClick, onOpenUpNextClick, style.contentColor, modifier,
                        moreEnabled = moreEnabled, queueEnabled = expandedControlsInteractive, moreAlpha = moreAlpha
                    )
                }
            }
            val seekbar: @Composable () -> Unit = {
                ModernPlayerSeekBar(
                    currentPosition = currentPosition,
                    duration = duration,
                    onSeekChange = if (expandedControlsInteractive) onSeekChange else ({}),
                    appearance = appearance.seekbar,
                    waveformSeed = "${currentSong.id}|${currentSong.filePath}|${currentSong.title}",
                    waveformData = waveformData,
                    artworkPalette = resolvedArtworkPalette,
                    style = style,
                    showElapsedTime = runtimePlan?.isVisible(DefaultPlayerElement.ELAPSED_TIME) ?: true,
                    showTotalTime = runtimePlan?.isVisible(DefaultPlayerElement.TOTAL_TIME) ?: true,
                    modifier = Modifier
                        .graphicsLayer {
                            alpha = defaultMorphVisualState?.metadataAlpha ?: 1f
                        }
                        .suppressDefaultMorphSemantics(!expandedControlsInteractive)
                )
            }
            val controls: @Composable () -> Unit = {
                ModernPlayerControls(
                    isPlaying = isPlaying,
                    isShuffleEnabled = isShuffleEnabled,
                    repeatMode = repeatMode,
                    onPlayPauseClick = onPlayPauseClick,
                    onPreviousClick = activeCarouselPresentation.onPreviousButtonClick,
                    onNextClick = activeCarouselPresentation.onNextButtonClick,
                    onShuffleClick = onShuffleClick,
                    onRepeatClick = onRepeatClick,
                    style = style,
                    appearance = appearance.controls,
                    artworkPalette = resolvedArtworkPalette,
                    modifier = Modifier.suppressDefaultMorphSemantics(!expandedControlsInteractive),
                    primaryControlModifier = Modifier
                        .onGloballyPositioned { coordinates ->
                            if (canPublishDestinations()) destinationPublisher?.playPause(
                                coordinates.defaultPlayerDestinationBounds(unclippedDestinations))
                        }
                        .hiddenFromDefaultMorph(morphOwnsPersistentContent),
                    expandedControlsAlpha =
                        defaultMorphVisualState?.controlsAlpha ?: 1f,
                    showPrimaryControl = runtimePlan == null || expandedOwnsPersistentContent,
                    controlsEnabled = expandedControlsInteractive
                )
            }

            DefaultPlayerPresentation(
                appearance = appearance,
                layout = defaultPlayerLayout,
                scrollState = verticalScrollState,
                runtimePlan = runtimePlan,
                modifier = Modifier
                    .graphicsLayer {
                        if (defaultMorphVisualState == null) {
                            alpha = 1f - dragProgress * 0.18f
                            translationY = dragProgress * 14.dp.toPx()
                        }
                    },
                artwork = artwork,
                metadata = metadata,
                utilityActions = actions,
                progress = seekbar,
                controls = controls,
                afterUtilityActions = lyricsContent
            )
            if (defaultMorphVisualState == null) {
                DefaultPlayerImmersiveStatusScrim(appearance, defaultPlayerLayout?.immersiveStatusBarInset ?: 0.dp)
            }
        }
    }
}

internal fun modernMoreVisualAlpha(
    progress: Float,
    lyricsTransitionState: PlayerLyricsTransitionState,
    hasExpandedContent: Boolean
): Float = if (hasExpandedContent && !lyricsTransitionState.isDragging && !lyricsTransitionState.lyricsOwnsInput) {
    defaultMorphControlsReveal(progress)
} else 0f

internal fun canUseModernTrackAction(
    playerMorphState: PlayerMorphState,
    lyricsTransitionState: PlayerLyricsTransitionState,
    carouselAllowsAction: Boolean,
    hasExpandedContent: Boolean,
    isCurrentTrackDisplayed: Boolean
): Boolean = hasExpandedContent && isCurrentTrackDisplayed && carouselAllowsAction &&
        playerMorphState.targetPresentation == PlayerPresentation.Expanded &&
        playerMorphState.settledPresentation == PlayerPresentation.Expanded &&
        playerMorphState.progress == 1f && !playerMorphState.isDragging &&
        !playerMorphState.isAnimating && !lyricsTransitionState.isDragging &&
        !lyricsTransitionState.lyricsOwnsInput

internal const val ModernMoreIconTag = "modern_more_icon"

@Composable
internal fun ModernMoreButton(
    onClick: () -> Unit,
    enabled: Boolean = true,
    tint: Color = Color.Unspecified,
    modifier: Modifier = Modifier,
    visualAlpha: Float = if (enabled) 1f else 0f,
    slotHeight: Dp = LegacyUtilityRowHeight
) {
    // Keep Queue Hub's existing 42 dp row geometry while giving More a 48 dp touch target.
    // Keep the same slot through both the horizontal carousel and the vertical presentation.
    Box(
        modifier = modifier.size(width = 48.dp, height = slotHeight),
        contentAlignment = Alignment.Center
    ) {
        if (visualAlpha > 0f) {
            val glyph: @Composable (String?) -> Unit = { description ->
                Icon(
                    imageVector = Icons.Filled.MoreVert,
                    contentDescription = description,
                    tint = tint,
                    modifier = Modifier.testTag(ModernMoreIconTag).graphicsLayer { alpha = visualAlpha }
                )
            }
            if (enabled && visualAlpha == 1f) {
                IconButton(onClick = onClick, modifier = Modifier.requiredSize(48.dp)) {
                    glyph(stringResource(R.string.player_more_actions))
                }
            } else {
                glyph(null)
            }
        }
    }
}

@Composable
internal fun ModernQueueHubButton(
    onClick: () -> Unit,
    enabled: Boolean = true,
    tint: Color = Color.Unspecified,
    modifier: Modifier = Modifier,
    size: Dp = LegacyUtilityRowHeight
) {
    IconButton(
        onClick = onClick,
        enabled = enabled,
        modifier = modifier.size(size)
    ) {
        Icon(
            imageVector = Icons.AutoMirrored.Filled.QueueMusic,
            contentDescription = stringResource(R.string.player_open_queues),
            tint = tint
        )
    }
}

internal fun selectNearbyWaveformSongs(
    currentSong: Song,
    nextSong: Song?,
    previousSong: Song?
): List<Song> {
    return listOfNotNull(nextSong, previousSong)
        .asSequence()
        .filterNot { song ->
            song.id == currentSong.id && song.filePath == currentSong.filePath
        }
        .distinctBy { song -> song.id to song.filePath }
        .take(WaveformRepository.MAX_PREFETCH_COUNT)
        .toList()
}
