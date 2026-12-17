package io.github.rsgarrido.sazanami.ui

import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.absolutePadding
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.navigationBarsIgnoringVisibility
import androidx.compose.foundation.layout.displayCutout
import androidx.compose.foundation.layout.union
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.compositionLocalOf
import io.github.rsgarrido.sazanami.ui.player.pockethorizon.*
import io.github.rsgarrido.sazanami.ui.state.PlaybackUiState
import io.github.rsgarrido.sazanami.ui.state.LibraryUiState
import io.github.rsgarrido.sazanami.ui.player.isDedicatedLandscape
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.Dp
import io.github.rsgarrido.sazanami.controller.PlaybackQueueHubUiState
import io.github.rsgarrido.sazanami.data.PlayerTheme
import io.github.rsgarrido.sazanami.data.Song
import io.github.rsgarrido.sazanami.ui.library.LibrarySortState
import io.github.rsgarrido.sazanami.ui.library.LibrarySortOption
import io.github.rsgarrido.sazanami.ui.library.LibrarySortDirection
import io.github.rsgarrido.sazanami.lyrics.LyricsPlaybackUiState
import io.github.rsgarrido.sazanami.player.RepeatMode
import io.github.rsgarrido.sazanami.ui.player.PlayerEndpointBounds
import io.github.rsgarrido.sazanami.ui.player.PlayerLyricsTransitionState
import io.github.rsgarrido.sazanami.ui.player.PlayerMorphState
import io.github.rsgarrido.sazanami.ui.player.PlayerPresentation
import io.github.rsgarrido.sazanami.ui.player.PlayerPresentationIdentity
import io.github.rsgarrido.sazanami.ui.player.ResolvedPlayerPresentation
import io.github.rsgarrido.sazanami.ui.player.pocketadvance.PocketAdvanceNavigationState
import io.github.rsgarrido.sazanami.ui.player.pocketadvance.PocketAdvanceNavigationLifecycleEffect
import io.github.rsgarrido.sazanami.ui.player.pocketadvance.rememberPocketAdvanceNavigationState
import io.github.rsgarrido.sazanami.ui.player.classicwheel.ClassicWheelMenuState
import io.github.rsgarrido.sazanami.ui.player.classicwheel.ClassicWheelMiniVisualOwner
import io.github.rsgarrido.sazanami.ui.player.classicwheel.ClassicWheelMorphBounds
import io.github.rsgarrido.sazanami.ui.player.classicwheel.classicWheelMiniVisualOwner
import io.github.rsgarrido.sazanami.ui.player.classicwheel.classicWheelMorphTravelDistance
import io.github.rsgarrido.sazanami.ui.player.classicwheel.ownsNowPlayingMorphContent
import io.github.rsgarrido.sazanami.ui.player.classicwheel.resolveClassicWheelMiniChromeGeometry
import io.github.rsgarrido.sazanami.ui.player.classicwheel.resolveClassicWheelMorphGeometry
import io.github.rsgarrido.sazanami.ui.player.classicwheel.resolveClassicWheelSharedGeometry
import io.github.rsgarrido.sazanami.ui.player.mini.DefaultMiniPlayerMorphCallbacks
import io.github.rsgarrido.sazanami.ui.player.modern.DefaultMorphMetadataOwner
import io.github.rsgarrido.sazanami.ui.player.modern.DefaultPlayerLayout
import io.github.rsgarrido.sazanami.ui.player.modern.DefaultPlayerMorphBounds
import io.github.rsgarrido.sazanami.ui.player.modern.LiveDefaultPlayerConfiguration
import io.github.rsgarrido.sazanami.ui.player.modern.shouldShowExpandedWhileMeasuring
import io.github.rsgarrido.sazanami.ui.player.PlayerMorphHost
import io.github.rsgarrido.sazanami.ui.player.modern.ModernArtworkTransitionStyle
import io.github.rsgarrido.sazanami.ui.player.modern.ModernPlayerAppearance
import io.github.rsgarrido.sazanami.ui.player.modern.defaultMorphMetadataOwner
import io.github.rsgarrido.sazanami.ui.player.modern.defaultMorphTravelDistance
import io.github.rsgarrido.sazanami.ui.player.modern.resolveDefaultPlayerMorphGeometry
import io.github.rsgarrido.sazanami.ui.player.playerEndpointInput
import io.github.rsgarrido.sazanami.ui.player.pocketcassette.PocketCassetteMorphBounds
import io.github.rsgarrido.sazanami.ui.player.pocketcassette.pocketCassetteMorphTravelDistance
import io.github.rsgarrido.sazanami.ui.player.pocketcassette.resolvePocketCassetteMorphGeometry
import io.github.rsgarrido.sazanami.ui.player.pocketcassette.resolvePocketCassetteSharedGeometry
import io.github.rsgarrido.sazanami.ui.player.pocketdisc.PocketDiscMorphBounds
import io.github.rsgarrido.sazanami.ui.player.pocketadvance.PocketAdvancePlayerMorphBounds
import io.github.rsgarrido.sazanami.ui.player.pocketadvance.pocketAdvanceMorphVisualState
import io.github.rsgarrido.sazanami.ui.player.pocketdisc.pocketDiscMorphTravelDistance
import io.github.rsgarrido.sazanami.ui.player.pocketdisc.resolvePocketDiscMorphGeometry
import io.github.rsgarrido.sazanami.ui.player.pocketdisc.resolvePocketDiscSharedGeometry
import io.github.rsgarrido.sazanami.ui.player.pocketflip.PocketFlipMorphBounds
import io.github.rsgarrido.sazanami.ui.player.pocketflip.pocketFlipMorphTravelDistance
import io.github.rsgarrido.sazanami.ui.player.pocketflip.resolvePocketFlipMorphGeometry
import io.github.rsgarrido.sazanami.ui.player.pocketflip.resolvePocketFlipSharedGeometry
import io.github.rsgarrido.sazanami.ui.player.retrorack.RetroRackMorphBounds
import io.github.rsgarrido.sazanami.ui.player.retrorack.resolveRetroRackMorphGeometry
import io.github.rsgarrido.sazanami.ui.player.retrorack.retroRackMorphOwnsVisuals
import io.github.rsgarrido.sazanami.ui.player.retrorack.retroRackMorphTravelDistance
import io.github.rsgarrido.sazanami.ui.state.PlaybackProgress
import io.github.rsgarrido.sazanami.ui.state.PlaybackProgressUiState
import kotlinx.coroutines.flow.StateFlow

/**
 * Prepares player presentation before PlayerMorphHost. The host supplies only endpoint bounds and
 * BoxScope to the returned slot; screen policy and destination actions stay with MusicScreen.
 * Bounds/menu remembers and endpoint effects run at the unconditional host-content position.
 */
@Composable
internal fun prepareMusicPlayerPresentation(
    songs: List<Song>,
    currentSong: Song?,
    previousPreviewSong: Song?,
    nextPreviewSong: Song?,
    isPlaying: Boolean,
    isShuffleEnabled: Boolean,
    repeatMode: RepeatMode,
    playbackProgressUiState: StateFlow<PlaybackProgressUiState>,
    lyricsPlaybackUiState: LyricsPlaybackUiState,
    onSongClick: (Song, List<Song>) -> Unit,
    onPlayPauseClick: () -> Unit,
    onPreviousClick: () -> Unit,
    onNextClick: () -> Unit,
    onSeekChange: (Int) -> Unit,
    onSuspendLyricsAutoFollow: () -> Unit,
    onReturnLyricsToCurrentLine: () -> Unit,
    onRescanLyrics: () -> Unit,
    onShuffleClick: () -> Unit,
    onRepeatClick: () -> Unit,
    queuedSongs: List<Song>,
    upcomingSongs: List<Song>,
    playbackQueueHubUiState: PlaybackQueueHubUiState,
    favoriteMembershipKeys: Set<String>,
    onToggleFavoriteClick: (Song) -> Unit,
    isSleepTimerActive: Boolean,
    sleepTimerDisplayText: String,
    playerPresentation: ResolvedPlayerPresentation,
    selectedModernArtworkTransitionStyle: ModernArtworkTransitionStyle,
    selectedModernPlayerAppearance: ModernPlayerAppearance,
    playerMorphState: PlayerMorphState,
    lyricsTransitionState: PlayerLyricsTransitionState,
    isLyricsVisible: Boolean,
    isExpandedUpNextSheetVisible: Boolean,
    isQueueHubVisible: Boolean,
    isNowPlayingMorePresented: Boolean,
    isCreatePlaylistDialogVisible: Boolean,
    hasPendingPlaylistAdd: Boolean,
    hasPendingBulkPlaylistAdd: Boolean,
    isSleepTimerDialogVisible: Boolean,
    isArtworkViewerVisible: Boolean,
    shouldShowBottomMiniPlayer: Boolean,
    shouldShowMetadataEditor: Boolean,
    shouldComposePlayerOverlays: Boolean,
    targetBottomContentPadding: Dp,
    bodyPresentation: @Composable (Dp) -> Unit,
    metadataEditorContent: @Composable () -> Unit,
    metadataDialogContent: @Composable () -> Unit,
    transientOverlayContent: @Composable () -> Unit,
    bottomNavigationContent: @Composable BoxScope.() -> Unit,
    onOpenMiniUpNext: () -> Unit,
    onShowQueueHub: () -> Unit,
    onOpenSleepTimer: () -> Unit,
    onOpenLyricsSettings: () -> Unit,
    onShowExpandedMore: () -> Unit,
    onOpenCurrentAlbumClick: (Song) -> Unit,
    onOpenCurrentArtistClick: (Song) -> Unit,
    onTrackInfoClick: (Song) -> Unit,
    onViewArtwork: (Song) -> Unit,
    shellLayout: MusicShellLayout = MusicShellLayout(),
    defaultPlayerLayout: DefaultPlayerLayout? = null,
    playerPresentationEpoch: Long = 0L,
    playerPresentationInputEnabled: Boolean = true,
    pocketAdvanceNavigationState: PocketAdvanceNavigationState = rememberPocketAdvanceNavigationState(),
    isLibraryReady: Boolean = true,
    artistSortState: LibrarySortState = LibrarySortState(LibrarySortOption.NAME, LibrarySortDirection.ASCENDING),
    albumSortState: LibrarySortState = LibrarySortState(LibrarySortOption.TITLE, LibrarySortDirection.ASCENDING),
    playbackState: PlaybackUiState? = null,
    libraryState: LibraryUiState? = null,
    songSortState: LibrarySortState = LibrarySortState(LibrarySortOption.TITLE, LibrarySortDirection.ASCENDING),
    pocketHorizonNavigationState: PocketHorizonNavigationState = rememberPocketHorizonNavigationState(),
    liveDefault: LiveDefaultPlayerConfiguration? = null,
    defaultWindowAllowed: Boolean = true,
    dismissActivePlayerOverlay: (() -> Unit)? = null,
): @Composable BoxScope.(PlayerEndpointBounds) -> Unit {
    PocketAdvanceNavigationLifecycleEffect(pocketAdvanceNavigationState, playerMorphState, playerPresentation.identity)
    PocketHorizonNavigationLifecycleEffect(pocketHorizonNavigationState, playerMorphState,
        playerPresentation.identity == PlayerPresentationIdentity.PocketHorizon)
    // Existing choreography stays theme-local. Both endpoints below receive this same resolution.
    val selectedPlayerTheme = when (val identity = playerPresentation.identity) {
        is PlayerPresentationIdentity.Existing -> identity.theme
        PlayerPresentationIdentity.PocketAdvance, PlayerPresentationIdentity.PocketHorizon -> null
    }
    return { playerEndpointBounds ->
        val horizon = if (playerPresentation.identity == PlayerPresentationIdentity.PocketHorizon) {
            val lifetime = remember(playerEndpointBounds, playerPresentationEpoch) { mutableStateOf(true) }
            DisposableEffect(lifetime) { onDispose { lifetime.value = false } }
            val measure = lyricsTransitionState.progress == 0f && !lyricsTransitionState.isDragging
            val mini = rememberPocketHorizonEndpointMeasurements(playerEndpointBounds, currentSong, measure)
            val expanded = rememberPocketHorizonEndpointMeasurements(playerEndpointBounds, currentSong, measure)
            PocketHorizonRuntime(playerEndpointBounds, LocalPocketHorizonStyle.current, mini, expanded, pocketHorizonNavigationState, playerMorphState,
                playbackState ?: PlaybackUiState(isConnected = true, currentSong = currentSong, isPlaying = isPlaying,
                    isShuffleEnabled = isShuffleEnabled, repeatMode = repeatMode),
                libraryState ?: LibraryUiState(songs = songs, hasPublishedInitialLibraryState = isLibraryReady,
                    isRefreshing = !isLibraryReady), playbackProgressUiState, songSortState, albumSortState, artistSortState,
                hostInputAllowed = playerPresentationInputEnabled && !isLyricsVisible && !lyricsTransitionState.lyricsOwnsInput &&
                    !isQueueHubVisible && !isExpandedUpNextSheetVisible && !isNowPlayingMorePresented &&
                    !isArtworkViewerVisible && !isSleepTimerDialogVisible && !isCreatePlaylistDialogVisible &&
                    !hasPendingPlaylistAdd && !hasPendingBulkPlaylistAdd, lifetime = lifetime)
        } else null
        CompositionLocalProvider(LocalPocketHorizonRuntime provides horizon) {
        val defaultMorphBounds = rememberMusicPlayerDefaultMorphBounds(playerEndpointBounds)
        // Configure before even the mini ownership check reads geometry. The host has the
        // same structure in its layoutBoundary and keeps its endpoint owner.
        liveDefault?.let { defaultMorphBounds.configure(it.structure) }
        val classicMorphBounds = rememberMusicPlayerClassicMorphBounds(playerPresentationEpoch)
        val classicWheelMenuState = rememberMusicPlayerClassicWheelMenuState(
            selectedPlayerTheme,
            playerMorphState,
            playerPresentationEpoch
        )
        val retroRackMorphBounds = rememberMusicPlayerRetroRackMorphBounds(playerPresentationEpoch)
        val pocketFlipMorphBounds = rememberMusicPlayerPocketFlipMorphBounds(playerPresentationEpoch)
        val pocketCassetteMorphBounds = rememberMusicPlayerPocketCassetteMorphBounds(playerPresentationEpoch)
        val pocketDiscMorphBounds = rememberMusicPlayerPocketDiscMorphBounds(playerPresentationEpoch)
        val currentIdentity = rememberUpdatedState(playerPresentation.identity)
        val pocketAdvanceMorphBounds = remember(playerEndpointBounds, playerPresentationEpoch) {
            PocketAdvancePlayerMorphBounds(
                currentLayoutFrame = { playerEndpointBounds.layoutFrame },
                currentIdentity = { currentIdentity.value },
                canMeasure = {
                    lyricsTransitionState.progress == 0f && !lyricsTransitionState.isDragging
                }
            )
        }
        DisposableEffect(pocketAdvanceMorphBounds) {
            onDispose { pocketAdvanceMorphBounds.clear() }
        }
        val pocketAdvanceGeometry = pocketAdvanceMorphBounds.resolveGeometry(
            playerMorphState.progress, playerEndpointBounds
        )
        val pocketAdvanceMorphOwnsVisuals =
            playerPresentation.identity == PlayerPresentationIdentity.PocketAdvance &&
                pocketAdvanceMorphVisualState(playerMorphState.progress, pocketAdvanceGeometry != null).hideMiniVisuals
        val pocketAdvanceMiniMorphCallbacks = remember(
            playerMorphState, playerEndpointBounds, pocketAdvanceMorphBounds
        ) {
            DefaultMiniPlayerMorphCallbacks(
                onDragStart = {
                    playerMorphState.beginDragWithRange(pocketAdvanceMorphBounds.travelDistance(playerEndpointBounds))
                },
                onDragBy = playerMorphState::dragBy,
                onDragEnd = playerMorphState::endDrag,
                onDragCancel = playerMorphState::cancelDrag
            )
        }
        val defaultMorphGeometry = resolveDefaultPlayerMorphGeometry(
            progress = playerMorphState.progress,
            endpointBounds = playerEndpointBounds,
            elementBounds = defaultMorphBounds
        )
        val defaultMorphOwnsVisuals =
            selectedPlayerTheme == PlayerTheme.DEFAULT &&
                    defaultMorphMetadataOwner(
                        isMorphActive = !playerMorphState.isCollapsedAndIdle,
                        geometryReady = defaultMorphGeometry != null ||
                            (shouldComposePlayerOverlays && currentSong != null &&
                                shouldShowExpandedWhileMeasuring(liveDefault, playerMorphState))
                    ) == DefaultMorphMetadataOwner.Morph
        val classicWheelShellGeometry = resolveClassicWheelMorphGeometry(
            playerMorphState.progress,
            playerEndpointBounds,
            classicMorphBounds
        )
        val classicWheelSharedGeometry = resolveClassicWheelSharedGeometry(
            playerMorphState.progress,
            classicMorphBounds
        )
        val classicWheelMiniChromeGeometry = resolveClassicWheelMiniChromeGeometry(
            classicMorphBounds
        )
        val classicWheelMorphOwnsVisuals =
            selectedPlayerTheme == PlayerTheme.CLASSIC_WHEEL &&
                    classicWheelMiniVisualOwner(
                        progress = playerMorphState.progress,
                        shellGeometryReady = classicWheelShellGeometry != null,
                        sharedGeometryReady = classicWheelSharedGeometry != null,
                        miniChromeGeometryReady = classicWheelMiniChromeGeometry != null,
                        ownsNowPlayingContent = classicWheelMenuState.currentScreen
                            .ownsNowPlayingMorphContent()
                    ) == ClassicWheelMiniVisualOwner.TRANSITION
        val retroRackMorphOwnsVisuals = selectedPlayerTheme == PlayerTheme.RETRO_RACK &&
                retroRackMorphOwnsVisuals(
                    progress = playerMorphState.progress,
                    geometryReady = resolveRetroRackMorphGeometry(
                        playerMorphState.progress,
                        playerEndpointBounds
                    ) != null
                )
        val pocketFlipMorphOwnsVisuals =
            selectedPlayerTheme == PlayerTheme.POCKET_FLIP &&
                    !playerMorphState.isCollapsedAndIdle &&
                    resolvePocketFlipMorphGeometry(
                        playerMorphState.progress,
                        playerEndpointBounds
                    ) != null &&
                    resolvePocketFlipSharedGeometry(
                        playerMorphState.progress,
                        pocketFlipMorphBounds
                    ) != null
        val pocketCassetteMorphOwnsVisuals =
            selectedPlayerTheme == PlayerTheme.POCKET_CASSETTE &&
                    !playerMorphState.isCollapsedAndIdle &&
                    resolvePocketCassetteMorphGeometry(
                        playerMorphState.progress,
                        playerEndpointBounds
                    ) != null &&
                    resolvePocketCassetteSharedGeometry(
                        playerMorphState.progress,
                        pocketCassetteMorphBounds
                    ) != null
        val pocketDiscMorphOwnsVisuals =
            selectedPlayerTheme == PlayerTheme.POCKET_DISC &&
                    !playerMorphState.isCollapsedAndIdle &&
                    resolvePocketDiscMorphGeometry(
                        playerMorphState.progress,
                        playerEndpointBounds
                    ) != null &&
                    resolvePocketDiscSharedGeometry(
                        playerMorphState.progress,
                        pocketDiscMorphBounds
                    ) != null
        val classicMiniMorphCallbacks = remember(
            playerMorphState,
            playerEndpointBounds,
            classicMorphBounds
        ) {
            DefaultMiniPlayerMorphCallbacks(
                onDragStart = {
                    playerMorphState.beginDragWithRange(
                        classicWheelMorphTravelDistance(
                            playerEndpointBounds,
                            classicMorphBounds
                        )
                    )
                },
                onDragBy = playerMorphState::dragBy,
                onDragEnd = playerMorphState::endDrag,
                onDragCancel = playerMorphState::cancelDrag
            )
        }
        val retroRackMiniMorphCallbacks = remember(playerMorphState, playerEndpointBounds) {
            DefaultMiniPlayerMorphCallbacks(
                onDragStart = { playerMorphState.beginDragWithRange(retroRackMorphTravelDistance(playerEndpointBounds)) },
                onDragBy = playerMorphState::dragBy,
                onDragEnd = playerMorphState::endDrag,
                onDragCancel = playerMorphState::cancelDrag
            )
        }
        val pocketFlipMiniMorphCallbacks = remember(playerMorphState, playerEndpointBounds) {
            DefaultMiniPlayerMorphCallbacks(
                onDragStart = {
                    playerMorphState.beginDragWithRange(
                        pocketFlipMorphTravelDistance(playerEndpointBounds)
                    )
                },
                onDragBy = playerMorphState::dragBy,
                onDragEnd = playerMorphState::endDrag,
                onDragCancel = playerMorphState::cancelDrag
            )
        }
        val pocketCassetteMiniMorphCallbacks = remember(playerMorphState, playerEndpointBounds) {
            DefaultMiniPlayerMorphCallbacks(
                onDragStart = {
                    playerMorphState.beginDragWithRange(
                        pocketCassetteMorphTravelDistance(playerEndpointBounds)
                    )
                },
                onDragBy = playerMorphState::dragBy,
                onDragEnd = playerMorphState::endDrag,
                onDragCancel = playerMorphState::cancelDrag
            )
        }
        val pocketDiscMiniMorphCallbacks = remember(playerMorphState, playerEndpointBounds) {
            DefaultMiniPlayerMorphCallbacks(
                onDragStart = {
                    playerMorphState.beginDragWithRange(
                        pocketDiscMorphTravelDistance(playerEndpointBounds)
                    )
                },
                onDragBy = playerMorphState::dragBy,
                onDragEnd = playerMorphState::endDrag,
                onDragCancel = playerMorphState::cancelDrag
            )
        }
        val defaultMiniMorphCallbacks = remember(
            playerMorphState,
            playerEndpointBounds
        ) {
            DefaultMiniPlayerMorphCallbacks(
                onDragStart = {
                    playerMorphState.beginDragWithRange(
                        progressRangePx = defaultMorphTravelDistance(
                            playerEndpointBounds, defaultMorphBounds
                        )
                    )
                },
                onDragBy = playerMorphState::dragBy,
                onDragEnd = playerMorphState::endDrag,
                onDragCancel = playerMorphState::cancelDrag
            )
        }
        LaunchedEffect(shouldShowBottomMiniPlayer) {
            if (!shouldShowBottomMiniPlayer) {
                playerEndpointBounds.markMiniStale()
            }
        }
        LaunchedEffect(selectedPlayerTheme) {
            playerEndpointBounds.markMiniStale()
            defaultMorphBounds.clearExpanded()
        }
        val bottomContentPadding by animateDpAsState(
            targetValue = targetBottomContentPadding,
            animationSpec = tween(220),
            label = "libraryChromeBottomPadding"
        )

        // Always use the same pane/slot, across breakpoints and while chrome yields to the player.
        // Only destination content is inset. The player overlays below still fill the logical host.
        val suspendBrowsingBack = shouldComposePlayerOverlays &&
            (playerMorphState.shouldConsumeBack || dismissActivePlayerOverlay != null)
        Box(Modifier.fillMaxSize().musicContentPane(shellLayout)) {
            if (shouldShowMetadataEditor) {
                metadataEditorContent()
            } else {
                CompositionLocalProvider(LocalPlayerPresentationOwnsBack provides suspendBrowsingBack) {
                    bodyPresentation(bottomContentPadding)
                }
            }
        }

        Box(
            modifier = Modifier.align(Alignment.BottomCenter).then(
                if (shellLayout.usesRail) {
                    Modifier.fillMaxWidth().absolutePadding(
                        left = shellLayout.contentLeft,
                        right = shellLayout.contentRight,
                        bottom = shellLayout.insets.bottom + shellLayout.miniPlayerBottomGap
                    )
                } else if (playerPresentation.identity.isDedicatedLandscape) {
                    // Dedicated landscape players can fit below the rail breakpoint. Keep its mini anchor fixed
                    // while immersive bars hide/show, just as the rail already does.
                    @OptIn(ExperimentalLayoutApi::class)
                    val stableNavigationBars = WindowInsets.navigationBarsIgnoringVisibility
                    val stableInsets = if (playerPresentation.identity == PlayerPresentationIdentity.PocketHorizon)
                        stableNavigationBars.union(WindowInsets.displayCutout) else stableNavigationBars
                    Modifier.windowInsetsPadding(stableInsets).padding(bottom = AppBottomNavigationHeight)
                } else {
                    Modifier.navigationBarsPadding().padding(bottom = AppBottomNavigationHeight)
                }
            ),
            contentAlignment = Alignment.BottomCenter
        ) {
            AnimatedVisibility(
                visible = shouldShowBottomMiniPlayer,
                enter = slideInVertically(tween(220)) { height -> height } +
                    fadeIn(tween(160)),
                exit = slideOutVertically(tween(200)) { height -> height } +
                    fadeOut(tween(140)),
                modifier = Modifier.widthIn(max = shellLayout.miniPlayerMaxWidth).fillMaxWidth()
            ) {
                PlaybackProgress(playbackProgressUiState) { progress ->
                    MiniPlayerSection(
                        currentSong = currentSong,
                        isPlaying = isPlaying,
                        isShuffleEnabled = isShuffleEnabled,
                        repeatMode = repeatMode,
                        currentPosition = progress.currentPosition,
                        duration = progress.duration,
                        playerPresentation = playerPresentation,
                        playerMorphState = playerMorphState,
                        favoriteMembershipKeys = favoriteMembershipKeys,
                        onPlayPauseClick = onPlayPauseClick,
                        onPreviousClick = onPreviousClick,
                        onNextClick = onNextClick,
                        onSeekChange = onSeekChange,
                        onShuffleClick = onShuffleClick,
                        onRepeatClick = onRepeatClick,
                        onExpandClick = {
                            playerMorphState.expand()
                        },
                        onOpenUpNextClick = onOpenMiniUpNext,
                        onOpenQueueHubClick = onShowQueueHub,
                        onToggleFavoriteClick = onToggleFavoriteClick,
                        isSleepTimerActive = isSleepTimerActive,
                        sleepTimerDisplayText = sleepTimerDisplayText,
                        onSleepTimerClick = onOpenSleepTimer,
                        onMiniPlayerBoundsChanged = playerEndpointBounds::updateMini,
                        defaultMorphBounds = defaultMorphBounds,
                        classicMorphBounds = classicMorphBounds,
                        retroRackMorphBounds = retroRackMorphBounds,
                        pocketFlipMorphBounds = pocketFlipMorphBounds,
                        pocketCassetteMorphBounds = pocketCassetteMorphBounds,
                        pocketDiscMorphBounds = pocketDiscMorphBounds,
                        pocketAdvanceMorphBounds = pocketAdvanceMorphBounds,
                        defaultMorphCallbacks = when (selectedPlayerTheme) {
                            PlayerTheme.DEFAULT -> defaultMiniMorphCallbacks
                            PlayerTheme.CLASSIC_WHEEL -> classicMiniMorphCallbacks
                            PlayerTheme.RETRO_RACK -> retroRackMiniMorphCallbacks
                            PlayerTheme.POCKET_FLIP -> pocketFlipMiniMorphCallbacks
                            PlayerTheme.POCKET_CASSETTE -> pocketCassetteMiniMorphCallbacks
                            PlayerTheme.POCKET_DISC -> pocketDiscMiniMorphCallbacks
                            null -> pocketAdvanceMiniMorphCallbacks
                        },
                        morphOwnsVisuals = defaultMorphOwnsVisuals ||
                                classicWheelMorphOwnsVisuals ||
                                retroRackMorphOwnsVisuals ||
                                pocketFlipMorphOwnsVisuals ||
                                pocketCassetteMorphOwnsVisuals ||
                                pocketDiscMorphOwnsVisuals || pocketAdvanceMorphOwnsVisuals,
                        modifier = Modifier.playerEndpointInput(
                            playerPresentationInputEnabled &&
                                (playerMorphState.isCollapsedAndIdle ||
                                    (playerPresentation.identity.isDedicatedLandscape && playerMorphState.isDragging))
                        )
                    )
                }
            }
        }

        bottomNavigationContent()

        // Register above the browsing pane and below the player's own modal and theme content.
        PlayerPresentationBackHandler(
            morphState = playerMorphState,
            lyricsState = lyricsTransitionState,
            isLyricsVisible = isLyricsVisible,
            dismissOverlay = dismissActivePlayerOverlay,
            enabled = shouldComposePlayerOverlays && !shouldShowMetadataEditor
        )
        metadataDialogContent()

        if (shouldComposePlayerOverlays) {
            MusicScreenOverlays(
                playerMorphState = playerMorphState,
                isLyricsVisible = isLyricsVisible,
                lyricsTransitionState = lyricsTransitionState,
                currentSong = currentSong,
                previousPreviewSong = previousPreviewSong,
                nextPreviewSong = nextPreviewSong,
                isPlaying = isPlaying,
                isShuffleEnabled = isShuffleEnabled,
                repeatMode = repeatMode,
                playbackProgressUiState = playbackProgressUiState,
                favoriteMembershipKeys = favoriteMembershipKeys,
                isExpandedUpNextSheetVisible = isExpandedUpNextSheetVisible,
                isQueueHubVisible = isQueueHubVisible,
                isNowPlayingMorePresented = isNowPlayingMorePresented,
                playbackQueueHubUiState = playbackQueueHubUiState,
                queuedSongs = queuedSongs,
                upcomingSongs = upcomingSongs,
                isCreatePlaylistDialogVisible = isCreatePlaylistDialogVisible,
                hasPendingPlaylistAdd = hasPendingPlaylistAdd,
                hasPendingBulkPlaylistAdd = hasPendingBulkPlaylistAdd,
                onPlayPauseClick = onPlayPauseClick,
                onPreviousClick = onPreviousClick,
                onNextClick = onNextClick,
                onSeekChange = onSeekChange,
                lyricsPlaybackUiState = lyricsPlaybackUiState,
                onSuspendLyricsAutoFollow = onSuspendLyricsAutoFollow,
                onReturnLyricsToCurrentLine = onReturnLyricsToCurrentLine,
                onRescanLyrics = onRescanLyrics,
                onOpenLyricsSettings = onOpenLyricsSettings,
                onShuffleClick = onShuffleClick,
                onRepeatClick = onRepeatClick,
                onCollapseExpandedPlayer = {
                    dismissExpandedPlayerPresentation(
                        resetLyricsPresentation = lyricsTransitionState::snapToExpanded,
                        collapsePlayer = playerMorphState::collapse
                    )
                },
                onShowQueueHub = onShowQueueHub,
                onShowExpandedMore = onShowExpandedMore,
                onToggleFavoriteClick = onToggleFavoriteClick,
                isSleepTimerDialogVisible = isSleepTimerDialogVisible,
                playerPresentation = playerPresentation,
                selectedModernArtworkTransitionStyle = selectedModernArtworkTransitionStyle,
                selectedModernPlayerAppearance = selectedModernPlayerAppearance,
                playerEndpointBounds = playerEndpointBounds,
                defaultMorphBounds = defaultMorphBounds,
                defaultPlayerLayout = defaultPlayerLayout,
                liveDefault = liveDefault,
                defaultWindowAllowed = defaultWindowAllowed,
                classicMorphBounds = classicMorphBounds,
                classicWheelMenuState = classicWheelMenuState,
                pocketAdvanceNavigationState = pocketAdvanceNavigationState,
                isLibraryReady = isLibraryReady,
                artistSortState = artistSortState,
                albumSortState = albumSortState,
                retroRackMorphBounds = retroRackMorphBounds,
                pocketFlipMorphBounds = pocketFlipMorphBounds,
                pocketCassetteMorphBounds = pocketCassetteMorphBounds,
                pocketDiscMorphBounds = pocketDiscMorphBounds,
                pocketAdvanceMorphBounds = pocketAdvanceMorphBounds,
                playerPresentationInputEnabled = playerPresentationInputEnabled,
                songs = songs,
                onSongClick = onSongClick,
                onOpenCurrentAlbumClick = onOpenCurrentAlbumClick,
                onOpenCurrentArtistClick = onOpenCurrentArtistClick,
                onTrackInfoClick = onTrackInfoClick,
                onViewArtwork = onViewArtwork,
                isArtworkViewerVisible = isArtworkViewerVisible
            )
            transientOverlayContent()
        }
        }
    }
}

// Browsing handlers may be registered after the player host when a detail screen enters composition.
internal val LocalPlayerPresentationOwnsBack = compositionLocalOf { false }

@Composable
internal fun PlayerPresentationBackHandler(
    morphState: PlayerMorphState,
    lyricsState: PlayerLyricsTransitionState,
    isLyricsVisible: Boolean,
    dismissOverlay: (() -> Unit)? = null,
    enabled: Boolean = true,
) {
    BackHandler(
        enabled = enabled &&
            (dismissOverlay != null || isLyricsVisible || lyricsState.lyricsOwnsInput || morphState.shouldConsumeBack)
    ) {
        when {
            dismissOverlay != null -> dismissOverlay()
            isLyricsVisible || lyricsState.lyricsOwnsInput -> lyricsState.returnToExpanded()
            morphState.targetPresentation == PlayerPresentation.Expanded || morphState.isDragging ->
                dismissExpandedPlayerPresentation(lyricsState::snapToExpanded, morphState::collapse)
            // A collapse already in flight still owns Back until the browsing pane is exposed.
        }
    }
}

/** Layout revisions reposition existing endpoints. Presentation changes own the lifetime epoch. */
@Composable
internal fun MusicScreenPlayerHost(
    morphState: PlayerMorphState,
    modifier: Modifier,
    presentationEpoch: Long,
    shellLayout: MusicShellLayout,
    liveDefault: LiveDefaultPlayerConfiguration?,
    content: @Composable BoxScope.(PlayerEndpointBounds) -> Unit
) {
    PlayerMorphHost(
        morphState = morphState,
        modifier = modifier,
        measurementIdentity = presentationEpoch,
        layoutBoundary = shellLayout to liveDefault?.layoutBoundary,
        content = content
    )
}

@Composable
internal fun rememberMusicPlayerDefaultMorphBounds(
    endpointBounds: PlayerEndpointBounds? = null
): DefaultPlayerMorphBounds = remember(endpointBounds) {
    DefaultPlayerMorphBounds { endpointBounds?.layoutFrame }
}

@Composable
internal fun rememberMusicPlayerClassicMorphBounds(lifetime: Long = 0L): ClassicWheelMorphBounds =
    remember(lifetime) { ClassicWheelMorphBounds() }

@Composable
internal fun rememberMusicPlayerRetroRackMorphBounds(lifetime: Long = 0L): RetroRackMorphBounds =
    remember(lifetime) { RetroRackMorphBounds() }

@Composable
internal fun rememberMusicPlayerPocketFlipMorphBounds(lifetime: Long = 0L): PocketFlipMorphBounds =
    remember(lifetime) { PocketFlipMorphBounds() }

@Composable
internal fun rememberMusicPlayerPocketCassetteMorphBounds(lifetime: Long = 0L): PocketCassetteMorphBounds =
    remember(lifetime) { PocketCassetteMorphBounds() }

@Composable
internal fun rememberMusicPlayerPocketDiscMorphBounds(lifetime: Long = 0L): PocketDiscMorphBounds =
    remember(lifetime) { PocketDiscMorphBounds() }

@Composable
internal fun rememberMusicPlayerClassicWheelMenuState(
    selectedPlayerTheme: PlayerTheme?,
    playerMorphState: PlayerMorphState,
    lifetime: Long = 0L
): ClassicWheelMenuState = remember(selectedPlayerTheme, playerMorphState.shouldComposeExpanded, lifetime) {
    ClassicWheelMenuState()
}
