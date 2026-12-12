package io.github.rsgarrido.sazanami.ui

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.rememberScrollState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.zIndex
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.unit.dp
import io.github.rsgarrido.sazanami.R
import io.github.rsgarrido.sazanami.data.PlayerTheme
import io.github.rsgarrido.sazanami.data.Song
import io.github.rsgarrido.sazanami.ui.library.LibrarySortState
import io.github.rsgarrido.sazanami.ui.library.LibrarySortOption
import io.github.rsgarrido.sazanami.ui.library.LibrarySortDirection
import io.github.rsgarrido.sazanami.data.membershipKey
import io.github.rsgarrido.sazanami.player.RepeatMode
import io.github.rsgarrido.sazanami.ui.player.ExpandedPlayerThemeHost
import io.github.rsgarrido.sazanami.ui.player.PlayerLyricsTransitionState
import io.github.rsgarrido.sazanami.ui.player.PlayerLyricsGestureRegion
import io.github.rsgarrido.sazanami.ui.player.PlayerMorphState
import io.github.rsgarrido.sazanami.ui.player.PlayerPresentation
import io.github.rsgarrido.sazanami.ui.player.isDedicatedLandscape
import io.github.rsgarrido.sazanami.ui.player.PlayerEndpointBounds
import io.github.rsgarrido.sazanami.ui.player.PlayerPresentationIdentity
import io.github.rsgarrido.sazanami.ui.player.ResolvedPlayerPresentation
import io.github.rsgarrido.sazanami.ui.player.WarmCurrentSongWaveform
import io.github.rsgarrido.sazanami.ui.player.shouldLoadExpandedPlayerWaveform
import io.github.rsgarrido.sazanami.ui.player.modern.DefaultPlayerLayout
import io.github.rsgarrido.sazanami.ui.player.modern.DefaultPlayerMorphBounds
import io.github.rsgarrido.sazanami.ui.player.modern.defaultMorphTravelDistance
import io.github.rsgarrido.sazanami.ui.player.modern.rememberDefaultPlayerScrollBoundaryDrag
import io.github.rsgarrido.sazanami.ui.player.modern.rememberModernPlayerVerticalDragModifier
import io.github.rsgarrido.sazanami.ui.player.classicwheel.ClassicWheelMorphBounds
import io.github.rsgarrido.sazanami.ui.player.pocketadvance.PocketAdvanceNavigationState
import io.github.rsgarrido.sazanami.ui.player.pocketadvance.rememberPocketAdvanceNavigationState
import io.github.rsgarrido.sazanami.ui.player.classicwheel.ClassicWheelMenuState
import io.github.rsgarrido.sazanami.ui.player.retrorack.RetroRackMorphBounds
import io.github.rsgarrido.sazanami.ui.player.pocketflip.PocketFlipMorphBounds
import io.github.rsgarrido.sazanami.ui.player.pocketcassette.PocketCassetteMorphBounds
import io.github.rsgarrido.sazanami.ui.player.pocketdisc.PocketDiscMorphBounds
import io.github.rsgarrido.sazanami.ui.player.pocketadvance.PocketAdvancePlayerMorphBounds
import io.github.rsgarrido.sazanami.ui.player.lyricsVisualAlpha
import io.github.rsgarrido.sazanami.ui.player.playerVisualAlpha
import io.github.rsgarrido.sazanami.ui.player.PlayerSystemBarVisibilityEffect
import io.github.rsgarrido.sazanami.ui.player.modern.ModernArtworkTransitionStyle
import io.github.rsgarrido.sazanami.ui.player.modern.ModernPlayerAppearance
import io.github.rsgarrido.sazanami.ui.player.modern.LiveDefaultPlayerConfiguration
import io.github.rsgarrido.sazanami.controller.PlaybackQueueHubUiState
import io.github.rsgarrido.sazanami.ui.state.PlaybackProgress
import io.github.rsgarrido.sazanami.ui.state.PlaybackProgressUiState
import io.github.rsgarrido.sazanami.lyrics.LyricsPlaybackUiState
import io.github.rsgarrido.sazanami.ui.lyrics.LyricsScreen
import io.github.rsgarrido.sazanami.ui.player.pocketadvance.LocalPocketAdvancePalette
import io.github.rsgarrido.sazanami.ui.player.pocketadvance.PocketAdvanceOverlayTheme
import io.github.rsgarrido.sazanami.ui.player.pocketadvance.pocketAdvanceLyricsColors
import kotlinx.coroutines.flow.StateFlow

@Composable
internal fun MusicScreenOverlays(
    playerMorphState: PlayerMorphState,
    isLyricsVisible: Boolean,
    lyricsTransitionState: PlayerLyricsTransitionState,
    currentSong: Song?,
    previousPreviewSong: Song?,
    nextPreviewSong: Song?,
    songs: List<Song>,
    onSongClick: (Song, List<Song>) -> Unit,
    onOpenCurrentAlbumClick: (Song) -> Unit,
    onOpenCurrentArtistClick: (Song) -> Unit,
    onTrackInfoClick: (Song) -> Unit,
    onViewArtwork: (Song) -> Unit,
    isArtworkViewerVisible: Boolean,
    isPlaying: Boolean,
    isShuffleEnabled: Boolean,
    repeatMode: RepeatMode,
    playbackProgressUiState: StateFlow<PlaybackProgressUiState>,
    favoriteMembershipKeys: Set<String>,
    isExpandedUpNextSheetVisible: Boolean,
    isQueueHubVisible: Boolean,
    isNowPlayingMorePresented: Boolean,
    playbackQueueHubUiState: PlaybackQueueHubUiState,
    queuedSongs: List<Song>,
    upcomingSongs: List<Song>,
    isCreatePlaylistDialogVisible: Boolean,
    hasPendingPlaylistAdd: Boolean,
    onPlayPauseClick: () -> Unit,
    onPreviousClick: () -> Unit,
    onNextClick: () -> Unit,
    onSeekChange: (Int) -> Unit,
    lyricsPlaybackUiState: LyricsPlaybackUiState,
    onSuspendLyricsAutoFollow: () -> Unit,
    onReturnLyricsToCurrentLine: () -> Unit,
    onRescanLyrics: () -> Unit,
    onOpenLyricsSettings: () -> Unit,
    onShuffleClick: () -> Unit,
    onRepeatClick: () -> Unit,
    onCollapseExpandedPlayer: () -> Unit,
    onShowQueueHub: () -> Unit,
    onShowExpandedMore: () -> Unit,
    onToggleFavoriteClick: (Song) -> Unit,
    hasPendingBulkPlaylistAdd: Boolean,
    isSleepTimerDialogVisible: Boolean,
    playerPresentation: ResolvedPlayerPresentation,
    selectedModernArtworkTransitionStyle: ModernArtworkTransitionStyle,
    selectedModernPlayerAppearance: ModernPlayerAppearance,
    playerEndpointBounds: PlayerEndpointBounds,
    defaultMorphBounds: DefaultPlayerMorphBounds,
    classicMorphBounds: ClassicWheelMorphBounds,
    classicWheelMenuState: ClassicWheelMenuState,
    retroRackMorphBounds: RetroRackMorphBounds,
    pocketFlipMorphBounds: PocketFlipMorphBounds,
    pocketCassetteMorphBounds: PocketCassetteMorphBounds,
    pocketDiscMorphBounds: PocketDiscMorphBounds,
    defaultPlayerLayout: DefaultPlayerLayout? = null,
    pocketAdvanceMorphBounds: PocketAdvancePlayerMorphBounds? = null,
    playerPresentationInputEnabled: Boolean = true,
    pocketAdvanceNavigationState: PocketAdvanceNavigationState = rememberPocketAdvanceNavigationState(),
    isLibraryReady: Boolean = true,
    artistSortState: LibrarySortState = LibrarySortState(LibrarySortOption.NAME, LibrarySortDirection.ASCENDING),
    albumSortState: LibrarySortState = LibrarySortState(LibrarySortOption.TITLE, LibrarySortDirection.ASCENDING),
    liveDefault: LiveDefaultPlayerConfiguration? = null,
    defaultWindowAllowed: Boolean = true
) {
    val isPlayerExpanded = playerMorphState.shouldComposeExpanded
    val setSystemBarSurface = LocalSystemBarSurfaceSetter.current
    val barPolicy = playerSystemBarPolicy(
        presentation = playerPresentation.identity,
        isExpanded = isPlayerExpanded,
        settledExpanded = playerMorphState.settledPresentation == PlayerPresentation.Expanded,
        hasSong = currentSong != null,
        isLyricsVisible = isLyricsVisible,
        lyricsComposed = lyricsTransitionState.lyricsComposed,
        appliedDefaultAppearance = liveDefault?.applied?.appearance,
        defaultWindowAllowed = defaultWindowAllowed,
        playerDrawsBehindStatusBar = (liveDefault?.layout?.safePadding?.calculateTopPadding() ?: 0.dp) > 0.dp,
        immersiveArtworkUnderStatusBar = (liveDefault?.layout?.immersiveStatusBarInset ?: 0.dp) > 0.dp
    )
    SideEffect { setSystemBarSurface(barPolicy.surface) }
    DisposableEffect(setSystemBarSurface) {
        onDispose { setSystemBarSurface(SystemBarSurface.SHELL) }
    }
    val lyricsGestureRegion = remember(playerPresentation.identity) {
        PlayerLyricsGestureRegion()
    }
    val shouldWarmCurrentWaveform = shouldLoadExpandedPlayerWaveform(
        presentation = playerPresentation.identity,
        modernSeekbarStyle = (liveDefault?.applied?.appearance ?: selectedModernPlayerAppearance).seekbar.style
    )
    WarmCurrentSongWaveform(
        currentSong = currentSong,
        shouldWarm = shouldWarmCurrentWaveform
    )

    PlayerSystemBarVisibilityEffect(barPolicy.visibility)

    val premeasureDedicatedPlayer = playerPresentation.identity.isDedicatedLandscape
    if ((isPlayerExpanded || premeasureDedicatedPlayer) && currentSong != null) {
        val activeQueueCard = playbackQueueHubUiState.queues.firstOrNull { queue -> queue.isActive }
        val activeQueueSongs = playbackQueueHubUiState.activeEntries
            .mapNotNull { entry -> entry.song }
            .ifEmpty { listOfNotNull(currentSong) + queuedSongs + upcomingSongs }
        val activeQueueName = activeQueueCard?.name
            ?.takeIf { name -> name.isNotBlank() }
            ?: stringResource(R.string.queue_current_fallback)
        val fallbackActiveQueueCount = activeQueueSongs.size.coerceAtLeast(1)
        val activeQueuePosition = activeQueueCard?.currentPosition ?: 1
        val activeQueueCount = activeQueueCard?.entryCount
            ?.takeIf { count -> count > 0 }
            ?: fallbackActiveQueueCount

        val playerInputBlocked = shouldBlockExpandedPlayerInput(
            lyricsOwnsInput = false,
            isNowPlayingMorePresented = isNowPlayingMorePresented,
            isArtworkViewerVisible = isArtworkViewerVisible
        ) || (isPlayerExpanded && !playerPresentationInputEnabled)
        val expandedInputBlocked = playerInputBlocked || lyricsTransitionState.lyricsOwnsInput
        val defaultScrollState = if (liveDefault != null) rememberScrollState() else null
        val isDefaultPlayer = playerPresentation.identity == PlayerPresentationIdentity.Existing(PlayerTheme.DEFAULT)
        val defaultVerticalDrag = when {
            liveDefault?.usesVerticalScroll == true && defaultScrollState != null ->
                rememberDefaultPlayerScrollBoundaryDrag(
                    defaultScrollState, playerMorphState, lyricsTransitionState,
                    inputEnabled = !playerInputBlocked
                ) { defaultMorphTravelDistance(playerEndpointBounds, defaultMorphBounds) }
            isDefaultPlayer -> rememberModernPlayerVerticalDragModifier(
                playerMorphState, lyricsTransitionState,
                defaultMorphDragRangePx = defaultMorphTravelDistance(playerEndpointBounds, defaultMorphBounds),
                inputEnabled = !playerInputBlocked
            )
            else -> Modifier
        }
        Box(
            modifier = Modifier
                .fillMaxSize()
                // Alpha/disabled clickable nodes alone still participate in pointer hit testing.
                // Keep the warm, measured endpoint behind the real app and mini while collapsed.
                .zIndex(if (premeasureDedicatedPlayer && !isPlayerExpanded) -1f else 0f)
                .then(defaultVerticalDrag)
                .graphicsLayer {
                    val progress = lyricsTransitionState.progress
                    translationY = -56.dp.toPx() * progress
                    val scale = 1f - 0.025f * progress
                    scaleX = scale
                    scaleY = scale
                    alpha = playerVisualAlpha(progress)
                }
                .clickable(
                    interactionSource = remember { MutableInteractionSource() },
                    indication = null,
                    enabled = isPlayerExpanded,
                    onClick = {}
                )
                .blockPlayerInput(expandedInputBlocked)
        ) {
            PlaybackProgress(playbackProgressUiState) { progress ->
                ExpandedPlayerThemeHost(
                    playerPresentation = playerPresentation,
                    modernArtworkTransitionStyle = selectedModernArtworkTransitionStyle,
                    modernPlayerAppearance = selectedModernPlayerAppearance,
                    defaultPlayerLayout = defaultPlayerLayout,
                    liveDefault = liveDefault,
                    defaultPlayerScrollState = defaultScrollState,
                    hostOwnsDefaultVerticalDrag = isDefaultPlayer,
                    isVisualizerWorkAllowed = shouldAllowExpandedPlayerVisualizerWork(
                        isLyricsVisible = isLyricsVisible,
                        isExpandedUpNextSheetVisible = isExpandedUpNextSheetVisible,
                        isQueueHubVisible = isQueueHubVisible,
                        isNowPlayingMorePresented = isNowPlayingMorePresented,
                        isArtworkViewerVisible = isArtworkViewerVisible,
                        isSleepTimerDialogVisible = isSleepTimerDialogVisible,
                        isCreatePlaylistDialogVisible = isCreatePlaylistDialogVisible,
                        hasPendingPlaylistAdd = hasPendingPlaylistAdd,
                        hasPendingBulkPlaylistAdd = hasPendingBulkPlaylistAdd
                    ),
                    currentSong = currentSong,
                    previousPreviewSong = previousPreviewSong,
                    nextPreviewSong = nextPreviewSong,
                    isPlaying = isPlaying,
                    isShuffleEnabled = isShuffleEnabled,
                    repeatMode = repeatMode,
                    currentPosition = progress.currentPosition,
                    duration = progress.duration,
                    isCurrentSongFavorite = currentSong.membershipKey() in favoriteMembershipKeys,
                    onPlayPauseClick = onPlayPauseClick,
                    onPreviousClick = onPreviousClick,
                    onNextClick = onNextClick,
                    onSeekChange = onSeekChange,
                    onShuffleClick = onShuffleClick,
                    onRepeatClick = onRepeatClick,
                    onCollapseClick = onCollapseExpandedPlayer,
                    playerMorphState = playerMorphState,
                    lyricsTransitionState = lyricsTransitionState,
                    lyricsGestureRegion = lyricsGestureRegion,
                    onOpenQueueHubClick = onShowQueueHub,
                    onOpenMoreClick = onShowExpandedMore,
                    onToggleFavoriteClick = onToggleFavoriteClick,
                    songs = songs,
                    upcomingSongs = upcomingSongs,
                    activeQueueSongs = activeQueueSongs,
                    activeQueueName = activeQueueName,
                    activeQueuePosition = activeQueuePosition,
                    activeQueueCount = activeQueueCount,
                    onSongClick = onSongClick,
                    onOpenCurrentAlbumClick = onOpenCurrentAlbumClick,
                    onOpenCurrentArtistClick = onOpenCurrentArtistClick,
                    onTrackInfoClick = onTrackInfoClick,
                    onViewArtwork = onViewArtwork,
                    endpointBounds = playerEndpointBounds,
                    defaultMorphBounds = defaultMorphBounds,
                    classicMorphBounds = classicMorphBounds,
                    classicWheelMenuState = classicWheelMenuState,
                    retroRackMorphBounds = retroRackMorphBounds,
                    pocketFlipMorphBounds = pocketFlipMorphBounds,
                    pocketCassetteMorphBounds = pocketCassetteMorphBounds,
                    pocketDiscMorphBounds = pocketDiscMorphBounds,
                    pocketAdvanceNavigationState = pocketAdvanceNavigationState,
                    isLibraryReady = isLibraryReady,
                    artistSortState = artistSortState,
                    albumSortState = albumSortState,
                    // A pointer fence alone cannot stop a timer that started before an overlay opened.
                    songsRepeatAllowed = !expandedInputBlocked && !isExpandedUpNextSheetVisible &&
                        !isQueueHubVisible && !isSleepTimerDialogVisible && !isCreatePlaylistDialogVisible &&
                        !hasPendingPlaylistAdd && !hasPendingBulkPlaylistAdd,
                    pocketAdvanceMorphBounds = pocketAdvanceMorphBounds
                )
            }
        }
    }

    if (isPlayerExpanded && lyricsTransitionState.lyricsComposed && currentSong != null) {
        val advance = playerPresentation.identity == PlayerPresentationIdentity.PocketAdvance
        val lyricsColors = pocketAdvanceLyricsColors(LocalPocketAdvancePalette.current, advance)
        PocketAdvanceOverlayTheme(active = advance, inverse = true) {
            LyricsScreen(
                colors = lyricsColors,
                state = lyricsPlaybackUiState,
                isPlaying = isPlaying,
                transitionState = lyricsTransitionState,
                closeGestureRegion = lyricsGestureRegion,
                interactive = lyricsTransitionState.lyricsInteractive,
                onBack = lyricsTransitionState::returnToExpanded,
                onPlayPause = onPlayPauseClick,
                onSeek = onSeekChange,
                onSuspendAutoFollow = onSuspendLyricsAutoFollow,
                onReturnToCurrentLine = onReturnLyricsToCurrentLine,
                onRescan = onRescanLyrics,
                onOpenSettings = onOpenLyricsSettings,
                modifier = Modifier.graphicsLayer {
                    val progress = lyricsTransitionState.progress
                    alpha = lyricsVisualAlpha(progress)
                    translationY = (1f - progress) * 88.dp.toPx()
                }
            )
        }
    }
}

internal fun shouldBlockExpandedPlayerInput(
    lyricsOwnsInput: Boolean,
    isNowPlayingMorePresented: Boolean,
    isArtworkViewerVisible: Boolean
): Boolean = lyricsOwnsInput || isNowPlayingMorePresented || isArtworkViewerVisible

// Preserve the existing work gate here with player presentation, independently of modal rendering.
internal fun shouldAllowExpandedPlayerVisualizerWork(
    isLyricsVisible: Boolean,
    isExpandedUpNextSheetVisible: Boolean,
    isQueueHubVisible: Boolean,
    isNowPlayingMorePresented: Boolean,
    isArtworkViewerVisible: Boolean,
    isSleepTimerDialogVisible: Boolean,
    isCreatePlaylistDialogVisible: Boolean,
    hasPendingPlaylistAdd: Boolean,
    hasPendingBulkPlaylistAdd: Boolean
): Boolean = !isLyricsVisible &&
        !isExpandedUpNextSheetVisible &&
        !isQueueHubVisible &&
        !isNowPlayingMorePresented &&
        !isArtworkViewerVisible &&
        !isSleepTimerDialogVisible &&
        !isCreatePlaylistDialogVisible &&
        !hasPendingPlaylistAdd &&
        !hasPendingBulkPlaylistAdd

internal fun shouldUseImmersivePlayerSystemBars(
    presentation: PlayerPresentationIdentity,
    isPlayerExpanded: Boolean,
    isLyricsVisible: Boolean
): Boolean = when (presentation) {
    is PlayerPresentationIdentity.Existing -> shouldUseImmersivePlayerSystemBars(
        presentation.theme, isPlayerExpanded, isLyricsVisible
    )
    // Dedicated landscape players keep visibility-independent inset measurements while the existing controller hides bars.
    PlayerPresentationIdentity.PocketAdvance, PlayerPresentationIdentity.PocketHorizon -> isPlayerExpanded && !isLyricsVisible
}

internal fun shouldUseImmersivePlayerSystemBars(
    theme: PlayerTheme,
    isPlayerExpanded: Boolean,
    isLyricsVisible: Boolean
): Boolean = isPlayerExpanded && !isLyricsVisible && when (theme) {
    PlayerTheme.CLASSIC_WHEEL,
    PlayerTheme.RETRO_RACK,
    PlayerTheme.POCKET_FLIP,
    PlayerTheme.POCKET_CASSETTE,
    PlayerTheme.POCKET_DISC -> true
    PlayerTheme.DEFAULT -> false
}

internal fun Modifier.blockPlayerInput(blocked: Boolean): Modifier =
    if (!blocked) {
        this
    } else {
        this.then(
            Modifier
                .clearAndSetSemantics { }
                .pointerInput(Unit) {
                    awaitPointerEventScope {
                        while (true) {
                            awaitPointerEvent(PointerEventPass.Initial)
                                .changes
                                .forEach { it.consume() }
                        }
                    }
                }
        )
    }
