package io.github.rsgarrido.sazanami.ui

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.material3.SnackbarHostState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.compose.ui.Modifier
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import io.github.rsgarrido.sazanami.player.IntegratedDirectPlaybackBridge
import io.github.rsgarrido.sazanami.player.IntegratedDirectPhase
import io.github.rsgarrido.sazanami.ui.state.DirectSeekGestureEnvironment
import io.github.rsgarrido.sazanami.R
import io.github.rsgarrido.sazanami.ui.state.LocalDirectSeekGestureEnvironment
import io.github.rsgarrido.sazanami.ui.state.DirectScrubAuthority
import io.github.rsgarrido.sazanami.ui.state.LocalDirectSeekPreview
import io.github.rsgarrido.sazanami.ui.state.LocalPlaybackPlayPauseIntent
import io.github.rsgarrido.sazanami.ui.state.LocalPlaybackStatus
import io.github.rsgarrido.sazanami.ui.state.resolve
import androidx.compose.ui.platform.LocalResources
import io.github.rsgarrido.sazanami.viewmodel.MusicViewModel
import io.github.rsgarrido.sazanami.ui.settings.DefaultPlayerPresetSettings
import io.github.rsgarrido.sazanami.ui.settings.LocalDefaultPlayerPresetSettings
import io.github.rsgarrido.sazanami.ui.state.committedDefaultPlayerConfiguration
import io.github.rsgarrido.sazanami.ui.state.displayText
import io.github.rsgarrido.sazanami.ui.playlist.rememberPlaylistExportActions
import io.github.rsgarrido.sazanami.ui.playlist.rememberPlaylistImportActions
import io.github.rsgarrido.sazanami.ui.playlist.playlistAdditionMessage
import io.github.rsgarrido.sazanami.ui.playlist.LocalPlaylistAdditions
import io.github.rsgarrido.sazanami.ui.lyrics.LocalOnlineLyricsSearch
import io.github.rsgarrido.sazanami.ui.recovery.FileWriteRecoveryHost
import io.github.rsgarrido.sazanami.ui.lyrics.OnlineLyricsSearchDialogHost
import io.github.rsgarrido.sazanami.ui.settings.rememberBackupExportActions
import io.github.rsgarrido.sazanami.ui.settings.rememberBackupRestoreActions
import io.github.rsgarrido.sazanami.ui.settings.SpotifyImportUiActions
import io.github.rsgarrido.sazanami.ui.settings.ListeningHistoryReconciliationUiActions
import io.github.rsgarrido.sazanami.ui.equalizer.EqualizerUiActions
import io.github.rsgarrido.sazanami.ui.equalizer.rememberEqualizerProfilePlatformActions
import io.github.rsgarrido.sazanami.mediaaccess.MediaAccessState
import io.github.rsgarrido.sazanami.mediaaccess.FolderArtworkAccessState
import io.github.rsgarrido.sazanami.data.home.HomePin
import io.github.rsgarrido.sazanami.data.preferences.AppFont
import io.github.rsgarrido.sazanami.data.Song
import io.github.rsgarrido.sazanami.data.membershipKey
import io.github.rsgarrido.sazanami.data.buildGenreDisplayNames
import io.github.rsgarrido.sazanami.data.ArtistIdentity
import io.github.rsgarrido.sazanami.ui.home.HomePinReplacementDialog
import io.github.rsgarrido.sazanami.ui.home.HomePinUiEnvironment
import io.github.rsgarrido.sazanami.ui.home.LocalHomePinUi
import io.github.rsgarrido.sazanami.ui.home.rememberResolvedHomePins
import io.github.rsgarrido.sazanami.ui.library.AlbumArtworkUiEnvironment
import io.github.rsgarrido.sazanami.ui.library.ArtistPictureUiEnvironment
import io.github.rsgarrido.sazanami.ui.library.LocalAlbumArtworkUi
import io.github.rsgarrido.sazanami.ui.library.LocalDeviceArtworkEmbedding
import io.github.rsgarrido.sazanami.ui.library.RemainingLocalAlbumArtworkEmbeddingHost
import io.github.rsgarrido.sazanami.ui.library.rememberDeviceArtworkEmbeddingUi
import io.github.rsgarrido.sazanami.ui.library.LocalArtistPictureUi
import io.github.rsgarrido.sazanami.ui.library.ClosedAlbumArtworkEmbeddingHost
import io.github.rsgarrido.sazanami.ui.library.LocalOnlineAlbumArtworkSearch
import io.github.rsgarrido.sazanami.ui.library.LocalOnlineArtistPictureSearch
import io.github.rsgarrido.sazanami.ui.library.OnlineArtistPictureSearchDialogHost
import io.github.rsgarrido.sazanami.ui.tageditor.ClosedOnlineMetadataWriteHost
import io.github.rsgarrido.sazanami.ui.tageditor.LocalOnlineMetadataBatch
import io.github.rsgarrido.sazanami.ui.tageditor.LocalOnlineMetadataSearch
import io.github.rsgarrido.sazanami.ui.tageditor.OnlineMetadataBatchDialogHost
import io.github.rsgarrido.sazanami.ui.library.OnboardingFolderSelectionScreen
import io.github.rsgarrido.sazanami.ui.library.AddToAnotherQueueDialog
import io.github.rsgarrido.sazanami.ui.library.LibraryQueueUiEnvironment
import io.github.rsgarrido.sazanami.ui.library.LocalLibraryQueueUi
import io.github.rsgarrido.sazanami.ui.library.LibrarySelectionUiEnvironment
import io.github.rsgarrido.sazanami.ui.library.LocalLibrarySelectionUi
import io.github.rsgarrido.sazanami.ui.library.buildLibraryAlbumGroups
import io.github.rsgarrido.sazanami.ui.state.LibrarySelectionEntity
import io.github.rsgarrido.sazanami.ui.ratings.LocalSongRatingUi
import io.github.rsgarrido.sazanami.ui.ratings.SongRatingDialog
import io.github.rsgarrido.sazanami.ui.ratings.SongRatingUiEnvironment
import io.github.rsgarrido.sazanami.ui.playlist.LocalSmartPlaylistUi
import io.github.rsgarrido.sazanami.ui.playlist.SmartPlaylistUiEnvironment
import io.github.rsgarrido.sazanami.widget.WidgetPlayerLaunch
import kotlinx.coroutines.launch
import kotlinx.coroutines.CancellationException

@Composable
internal fun MusicRoute(
    musicViewModel: MusicViewModel,
    mediaAccessState: MediaAccessState,
    onRequestAudioAccess: () -> Unit,
    onRequestArtworkAccess: () -> Unit,
    onOpenAppSettings: () -> Unit,
    folderArtworkAccessState: FolderArtworkAccessState,
    onChooseFolderArtwork: () -> Unit,
    onSkipFolderArtwork: () -> Unit,
    onClearFolderArtwork: () -> Unit,
    snackbarHostState: SnackbarHostState,
    modifier: Modifier = Modifier,
    widgetPlayerLaunch: WidgetPlayerLaunch? = null,
    onWidgetPlayerLaunchHandled: (WidgetPlayerLaunch) -> Unit = {}
) {
    val resources = LocalResources.current
    val playbackUiState by musicViewModel.playbackUiState.collectAsStateWithLifecycle()
    val playbackStatus = playbackUiState.playbackStatus?.resolve()
    val playbackQueueHubUiState by
        musicViewModel.playbackQueueHubUiState.collectAsStateWithLifecycle()
    val libraryUiState by musicViewModel.libraryUiState.collectAsStateWithLifecycle()
    val librarySelectionUiState by
        musicViewModel.librarySelectionUiState.collectAsStateWithLifecycle()
    val sleepTimerUiState by musicViewModel.sleepTimerUiState.collectAsStateWithLifecycle()
    val playerAppearanceUiState by
    musicViewModel.playerAppearanceUiState.collectAsStateWithLifecycle()
    val defaultPlayerPresetStorage by musicViewModel.defaultPlayerPresetAuthority.storage.collectAsStateWithLifecycle()
    val appFont by musicViewModel.appFont.collectAsStateWithLifecycle()
    val appAppearance by musicViewModel.appAppearance.collectAsStateWithLifecycle()
    val libraryAppearanceUiState by
    musicViewModel.libraryAppearanceUiState.collectAsStateWithLifecycle()
    val playlistPickerSort by musicViewModel.playlistPickerSort.collectAsStateWithLifecycle()
    val audioOffloadPreference by
    musicViewModel.audioOffloadPreference.collectAsStateWithLifecycle()
    val smoothPlayPauseEnabled by
    musicViewModel.smoothPlayPauseEnabled.collectAsStateWithLifecycle()
    val crossfadeEnabled by
    musicViewModel.crossfadeEnabled.collectAsStateWithLifecycle()
    val crossfadeDurationMs by
    musicViewModel.crossfadeDurationMs.collectAsStateWithLifecycle()
    val preserveAlbumTransitions by
    musicViewModel.preserveAlbumTransitions.collectAsStateWithLifecycle()
    val audioOutputUiState by
    musicViewModel.audioOutputUiState.collectAsStateWithLifecycle()
    val equalizerScreenState by
    musicViewModel.equalizerScreenState
        .collectAsStateWithLifecycle()
    val lyricsPlaybackUiState by
    musicViewModel.lyricsPlaybackUiState.collectAsStateWithLifecycle()
    val listeningAnalyticsUiState by
    musicViewModel.listeningAnalyticsUiState.collectAsStateWithLifecycle()
    val showNotCountedPlays by
        musicViewModel.showNotCountedPlays.collectAsStateWithLifecycle()
    val songRatingUiState by
    musicViewModel.songRatingUiState.collectAsStateWithLifecycle()
    val spotifyImportUiState by
    musicViewModel.spotifyImportUiState.collectAsStateWithLifecycle()
    val reconciliationUiState by
    musicViewModel.listeningHistoryReconciliationUiState.collectAsStateWithLifecycle()
    val homeCustomizationUiState by
    musicViewModel.homeCustomizationUiState.collectAsStateWithLifecycle()
    val batchMetadataOperationState by
    musicViewModel.batchMetadataOperationState.collectAsStateWithLifecycle()
    // Normal and tablet-landscape selections arrive together in the loaded appearance snapshot.
    if (!playerAppearanceUiState.isLoaded || !libraryAppearanceUiState.isLoaded ||
        !homeCustomizationUiState.isLoaded
    ) return
    val routeScope = rememberCoroutineScope()
    var seekPreview by remember { mutableStateOf<Int?>(null) }
    fun scrubAuthority(): DirectScrubAuthority {
        val direct=IntegratedDirectPlaybackBridge.state.value
        return DirectScrubAuthority(direct.enabled,direct.generation,direct.pendingSeekSerial,
            direct.seekCapable && direct.busy && direct.phase!=IntegratedDirectPhase.STOPPING)
    }
    val seekGestures=remember { DirectSeekGestureEnvironment(::scrubAuthority) {seekPreview=it} }
    LaunchedEffect(seekGestures) {
        IntegratedDirectPlaybackBridge.state.collect {
            seekGestures.observe()
        }
    }
    // Global cancellation only. Each actual seek control owns completion; pointer-up never commits a Slider.
    val liveSeekObserverModifier = Modifier.pointerInput(seekGestures) {
        awaitEachGesture {
            awaitFirstDown(requireUnconsumed=false,pass=PointerEventPass.Initial)
            seekGestures.pointerSequence()
            try {
                var pressed: Boolean
                do {
                    val event=awaitPointerEvent(PointerEventPass.Final)
                    if(event.changes.count { it.pressed }>1) seekGestures.cancel()
                    pressed=event.changes.any { it.pressed }
                } while(pressed)
            } catch(cancelled: CancellationException) {seekGestures.cancel();throw cancelled}
        }
    }

    val startupStage = resolveLibraryStartupStage(
        hasAudioAccess = mediaAccessState.hasAudioAccess,
        library = libraryUiState
    )
    if (startupStage == LibraryStartupStage.FOLDER_SELECTION) {
        OnboardingFolderSelectionScreen(
            libraryFolders = libraryUiState.folders,
            folderSelectionMode = libraryUiState.folderSelectionMode,
            selectedLibraryFolders = libraryUiState.selectedFolders,
            excludedLibraryFolders = libraryUiState.excludedFolders,
            onFolderToggle = musicViewModel::toggleInitialLibraryFolder,
            onClearSelectionClick = musicViewModel::clearInitialLibraryFolders,
            folderArtworkTreeUri = folderArtworkAccessState.treeUri,
            onChooseFolderArtwork = onChooseFolderArtwork,
            isDiscoveryLoading = !libraryUiState.initialFolderDiscoveryCompleted,
            isSaving = libraryUiState.initialFolderDiscoveryCompleted && libraryUiState.isLoading,
            onContinueClick = {
                confirmInitialFolderOnboarding(
                    folderArtworkOnboardingComplete =
                        folderArtworkAccessState.onboardingComplete,
                    onSkipFolderArtwork = onSkipFolderArtwork,
                    onConfirmLibraryFolders =
                        musicViewModel::confirmInitialLibraryFolderSelection
                )
            },
            modifier = modifier
        )
        return
    }
    if (startupStage != LibraryStartupStage.COMPLETE) {
        LibraryStartupScreen(
            stage = startupStage,
            mediaAccessState = mediaAccessState,
            onRequestAudioAccess = onRequestAudioAccess,
            onOpenAppSettings = onOpenAppSettings,
            onRetry = musicViewModel::retryLibraryStartup,
            modifier = modifier
        )
        return
    }

    var pendingHomePin by remember { mutableStateOf<HomePin?>(null) }
    var pendingAnotherQueueSongs by remember { mutableStateOf<List<Song>?>(null) }
    var pendingAnotherQueueFromSelection by remember { mutableStateOf(false) }
    var pendingArtistPicture by remember { mutableStateOf<ArtistIdentity?>(null) }
    val albumArtworkRevision by musicViewModel.albumArtworkRevision.collectAsStateWithLifecycle()
    // Remembered, so routine recompositions of the route do not recompose every reader.
    val albumArtworkUiEnvironment = remember(musicViewModel, albumArtworkRevision) {
        AlbumArtworkUiEnvironment(
            revision = albumArtworkRevision,
            resolveForSong = musicViewModel::resolveAlbumArtworkFor,
            resolveForAlbum = musicViewModel::resolveAlbumArtwork,
            readManagement = musicViewModel::readAlbumArtworkManagement,
            onChange = musicViewModel::changeAlbumArtwork,
            onRemove = musicViewModel::removeAlbumArtwork
        )
    }
    val deviceArtworkEmbeddingUi = rememberDeviceArtworkEmbeddingUi(musicViewModel.localAlbumArtworkEmbedding)
    var quickRateMode by remember { mutableStateOf(false) }

    LaunchedEffect(libraryUiState.songs, librarySelectionUiState.entity) {
        when (librarySelectionUiState.entity) {
            LibrarySelectionEntity.SONG -> musicViewModel.reconcileLibrarySelection(
                LibrarySelectionEntity.SONG,
                libraryUiState.songs.mapTo(mutableSetOf(), Song::membershipKey)
            )
            LibrarySelectionEntity.ALBUM -> musicViewModel.reconcileLibrarySelection(
                LibrarySelectionEntity.ALBUM,
                buildLibraryAlbumGroups(libraryUiState.songs)
                    .mapTo(mutableSetOf()) { it.key }
            )
            else -> Unit
        }
    }
    val artistPicturePicker = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.PickVisualMedia()
    ) { uri ->
        val identity = pendingArtistPicture
        pendingArtistPicture = null
        if (uri != null && identity != null) {
            musicViewModel.changeArtistPicture(identity, uri) { result ->
                result.onFailure {
                    routeScope.launch {
                        snackbarHostState.showSnackbar(
                            resources.getString(R.string.library_artist_picture_set_failed)
                        )
                    }
                }
            }
        }
    }
    val resolvedHomePins = rememberResolvedHomePins(
        pins = homeCustomizationUiState.pins,
        songs = libraryUiState.songs,
        playlists = libraryUiState.playlists
    )
    val homePinUiEnvironment = HomePinUiEnvironment(
        pins = resolvedHomePins,
        showRecentlyAddedOnHome = homeCustomizationUiState.showRecentlyAddedOnHome,
        resolveString = resources::getString,
        onPinRequested = { pin ->
            if (homeCustomizationUiState.pins.size < HomePin.MAX_COUNT) {
                musicViewModel.addHomePin(pin)
            } else {
                pendingHomePin = pin
            }
        },
        onUnpinRequested = musicViewModel::removeHomePin,
        onMovePinRequested = musicViewModel::moveHomePin,
        onShowRecentlyAddedChanged = musicViewModel::setShowRecentlyAddedOnHome
    )
    val playlistExportActions = rememberPlaylistExportActions(
        snackbarHostState = snackbarHostState,
        onPrepareExport = musicViewModel::preparePlaylistExport,
        onExport = musicViewModel::exportM3uPlaylist
    )
    val playlistImportActions = rememberPlaylistImportActions(
        snackbarHostState = snackbarHostState,
        onImport = musicViewModel::importM3uPlaylist
    )
    val backupExportActions = rememberBackupExportActions(
        snackbarHostState = snackbarHostState,
        onExport = musicViewModel::exportBackup
    )
    val backupRestoreActions = rememberBackupRestoreActions(
        snackbarHostState = snackbarHostState,
        onRead = musicViewModel::readBackupFromUri,
        onSummarize = musicViewModel::summarizeBackupRestore,
        onRestore = musicViewModel::restoreBackup
    )
    val equalizerProfileActions =
        rememberEqualizerProfilePlatformActions(
            snackbarHostState = snackbarHostState,
            currentState = equalizerScreenState
                .durablePreferences.parametricState,
            currentName = equalizerScreenState.presetLabel,
            onImportText =
                musicViewModel::openEqualizerImportPreview
        )

    fun preparePlaylistSongs(
        playlist: io.github.rsgarrido.sazanami.data.Playlist,
        onPrepared: (List<Song>) -> Unit
    ) {
        musicViewModel.preparePlaylistQueueSongs(playlist) { result ->
            result.onSuccess(onPrepared).onFailure {
                routeScope.launch {
                    snackbarHostState.showSnackbar(resources.getString(R.string.playlist_load_tracks_failed))
                }
            }
        }
    }

    val songsForGenrePicker = libraryUiState.songs
    val smartPlaylistGenreNames = remember(songsForGenrePicker) {
        lazy(LazyThreadSafetyMode.NONE) { buildGenreDisplayNames(songsForGenrePicker) }
    }

    CompositionLocalProvider(
        LocalPlaylistAdditions provides musicViewModel.playlistAdditions,
        LocalOnlineLyricsSearch provides musicViewModel.onlineLyricsSearch,
        LocalOnlineArtistPictureSearch provides musicViewModel.onlineArtistPictureSearch,
        LocalOnlineAlbumArtworkSearch provides musicViewModel.onlineAlbumArtworkSearch,
        LocalOnlineMetadataSearch provides musicViewModel.onlineMetadataSearch,
        LocalOnlineMetadataBatch provides musicViewModel.onlineMetadataBatch,
        LocalDefaultPlayerPresetSettings provides DefaultPlayerPresetSettings(
            storage = defaultPlayerPresetStorage,
            onOperation = musicViewModel::changeDefaultPlayerPreset,
            onEditorCommit = musicViewModel::commitDefaultPlayerPresetEditor,
            onRetry = musicViewModel.defaultPlayerPresetAuthority::retry
        ),
        LocalSongRatingUi provides SongRatingUiEnvironment(
            state = songRatingUiState,
            filter = libraryUiState.songRatingFilter,
            onOpen = musicViewModel::openSongRating,
            onClose = musicViewModel::closeSongRating,
            onSelectRating = musicViewModel::selectSongRating,
            onSave = musicViewModel::saveSongRating,
            onClear = musicViewModel::clearSongRating,
            onFilterSelected = musicViewModel::selectSongRatingFilter,
            quickRateMode = quickRateMode,
            onQuickRateModeChanged = { enabled ->
                quickRateMode = enabled
                if (enabled) musicViewModel.clearLibrarySelection()
            },
            onSetDirectRating = musicViewModel::setSongRatingDirect
        ),
        LocalSmartPlaylistUi provides SmartPlaylistUiEnvironment(
            availableGenres = { smartPlaylistGenreNames.value },
            onPreview = musicViewModel::previewSmartPlaylist,
            onCreate = musicViewModel::createSmartPlaylist,
            onUpdate = musicViewModel::updateSmartPlaylist,
            onLoad = musicViewModel::loadSmartPlaylistData,
            onRefresh = musicViewModel::refreshGeneratedPlaylist,
            onResolve = musicViewModel::resolveSmartPlaylist
        ),
        LocalHomePinUi provides homePinUiEnvironment,
        LocalAlbumArtworkUi provides albumArtworkUiEnvironment,
        LocalDeviceArtworkEmbedding provides deviceArtworkEmbeddingUi,
        LocalArtistPictureUi provides ArtistPictureUiEnvironment(
            assignments = libraryUiState.artistPictureAssignments,
            localArtwork = libraryUiState.localArtistArtwork,
            onChoosePicture = { identity ->
                pendingArtistPicture = identity
                artistPicturePicker.launch(
                    PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly)
                )
            },
            onRemovePicture = { identity ->
                musicViewModel.removeArtistPicture(identity) { result ->
                    result.onFailure {
                        routeScope.launch {
                            snackbarHostState.showSnackbar(
                                resources.getString(R.string.library_artist_picture_remove_failed)
                            )
                        }
                    }
                }
            }
        ),
        LocalFolderArtworkUi provides FolderArtworkUiEnvironment(
            state = folderArtworkAccessState,
            onChooseFolder = onChooseFolderArtwork,
            onClearFolder = onClearFolderArtwork
        ),
        LocalLibraryQueueUi provides LibraryQueueUiEnvironment(
            onPlayInNewQueue = { name, selectedSongs ->
                musicViewModel.playInNewQueue(name, selectedSongs)
            },
            onAddToAnotherQueue = { selectedSongs ->
                pendingAnotherQueueFromSelection = false
                pendingAnotherQueueSongs = selectedSongs
            },
            onPlayPlaylistNext = { playlist ->
                preparePlaylistSongs(playlist) { selectedSongs ->
                    musicViewModel.addSongsToPlayNext(selectedSongs)
                }
            },
            onPlayPlaylistInNewQueue = { playlist ->
                preparePlaylistSongs(playlist) { selectedSongs ->
                    musicViewModel.playInNewQueue(playlist.name, selectedSongs)
                }
            },
            onAddPlaylistToAnotherQueue = { playlist ->
                preparePlaylistSongs(playlist) { selectedSongs ->
                    pendingAnotherQueueSongs = selectedSongs
                }
            }
        ),
        LocalLibrarySelectionUi provides LibrarySelectionUiEnvironment(
            state = librarySelectionUiState,
            allSongs = libraryUiState.songs,
            favoriteMembershipKeys = libraryUiState.favoriteMembershipKeys,
            onEnter = { entity, key ->
                quickRateMode = false
                musicViewModel.enterLibrarySelection(entity, key)
            },
            onToggle = musicViewModel::toggleLibrarySelection,
            onSelectDisplayed = musicViewModel::selectDisplayedLibraryItems,
            onClear = musicViewModel::clearLibrarySelection,
            onPlayNext = musicViewModel::addSongsToPlayNext,
            onAddToQueue = musicViewModel::addSongsToQueue,
            onAddToAnotherQueue = { selectedSongs ->
                pendingAnotherQueueFromSelection = true
                pendingAnotherQueueSongs = selectedSongs
            },
            onPlayInNewQueue = musicViewModel::playInNewQueue,
            onApplyFavoriteBatch = musicViewModel::applyFavoriteBatch
        )
    ) {
        CompositionLocalProvider(LocalDirectSeekPreview provides seekPreview,LocalDirectSeekGestureEnvironment provides seekGestures,
            LocalPlaybackPlayPauseIntent provides playbackUiState.playPauseIntent,
            LocalPlaybackStatus provides playbackStatus) {
        MusicScreen(
            playbackState = playbackUiState,
            libraryState = libraryUiState,
            songs = libraryUiState.songs,
            recentlyPlayedSongs = libraryUiState.recentlyPlayedSongs,
            recentlyAddedLibrarySongs = libraryUiState.recentlyAddedSongs,
            mostPlayedSongs = libraryUiState.mostPlayedSongs,
            mediaAccessState = mediaAccessState,
            isLibraryLoading = libraryUiState.isLoading,
            isLibraryRefreshing = libraryUiState.isRefreshing,
            lastLibraryRefreshSummary = libraryUiState.lastRefreshSummary,
            libraryErrorMessage = libraryUiState.errorMessage,
            onRequestAudioAccess = onRequestAudioAccess,
            onRequestArtworkAccess = onRequestArtworkAccess,
            onOpenAppSettings = onOpenAppSettings,
            currentSong = playbackUiState.currentSong,
            widgetPlayerLaunch = widgetPlayerLaunch,
            onWidgetPlayerLaunchHandled = onWidgetPlayerLaunchHandled,
            isPlayerConnected = playbackUiState.isConnected,
            previousHistoryCount = playbackUiState.previousHistoryCount,
            forwardHistoryCount = playbackUiState.forwardHistoryCount,
            previousPreviewSong = playbackUiState.previousPreviewSong,
            nextPreviewSong = playbackUiState.nextPreviewSong,
            isPlaying = playbackUiState.isPlaying,
            isShuffleEnabled = playbackUiState.isShuffleEnabled,
            repeatMode = playbackUiState.repeatMode,
            playbackProgressUiState = musicViewModel.playbackProgressUiState,
            lyricsPlaybackUiState = lyricsPlaybackUiState,
            queuedSongs = playbackUiState.queuedSongs,
            upcomingSongs = playbackUiState.upcomingSongs,
            playbackQueueHubUiState = playbackQueueHubUiState,
            onPlaybackQueueSelected = musicViewModel::selectPlaybackQueue,
            onSwitchSelectedPlaybackQueue = { musicViewModel.switchSelectedPlaybackQueue() },
            onCreatePlaybackQueueFromCurrent = {
                musicViewModel.createPlaybackQueueFromCurrent()
            },
            onRenamePlaybackQueue = { queueId, name ->
                musicViewModel.renamePlaybackQueue(queueId, name)
            },
            onDeletePlaybackQueue = { queueId ->
                musicViewModel.deletePlaybackQueue(queueId)
            },
            onRemovePlaybackQueueEntry = { queueId, entryId ->
                musicViewModel.removePlaybackQueueEntry(queueId, entryId)
            },
            onPlayPlaybackQueueEntry = { queueId, entryId ->
                musicViewModel.playPlaybackQueueEntry(queueId, entryId)
            },
            onUndoPlaybackQueueEntryRemoval = {
                musicViewModel.undoPlaybackQueueEntryRemoval()
            },
            onClearPlaybackQueueEntryRemovalUndo = {
                musicViewModel.clearPlaybackQueueEntryRemovalUndo()
            },
            onReorderPlaybackQueueEntry = { queueId, entryId, toPlaybackOrder ->
                musicViewModel.reorderPlaybackQueueEntry(queueId, entryId, toPlaybackOrder)
            },
            onClearPlaybackQueueMessage = musicViewModel::clearPlaybackQueueMessage,
            snackbarHostState = snackbarHostState,
            modifier = modifier,
            liveSeekObserverModifier = liveSeekObserverModifier,
            libraryFolders = libraryUiState.folders,
            folderSelectionMode = libraryUiState.folderSelectionMode,
            selectedLibraryFolders = libraryUiState.selectedFolders,
            excludedLibraryFolders = libraryUiState.excludedFolders,
            favoriteMembershipKeys = libraryUiState.favoriteMembershipKeys,
            unresolvedFavoriteCount = libraryUiState.unresolvedFavoriteCount,
            unresolvedPlaylistRowCount = libraryUiState.unresolvedPlaylistRowCount,
            unresolvedListeningHistoryCount = libraryUiState.unresolvedListeningHistoryCount,
            playlists = libraryUiState.playlists,
            playlistFolders = libraryUiState.playlistFolders,
            selectedPlaylistStateId = libraryUiState.selectedPlaylistId,
            selectedPlaylistName = libraryUiState.selectedPlaylistName,
            selectedPlaylistSongs = libraryUiState.selectedPlaylistSongs,
            isSelectedPlaylistLoading = libraryUiState.isSelectedPlaylistLoading,
            onSongClick = { song, playbackContext ->
                musicViewModel.playSelectedSong(
                    song = song,
                    playbackContext = playbackContext
                )
            },
            onPlaySongsClick = { playbackContext, shuffleMode ->
                musicViewModel.playSongsFromContext(
                    playbackContext = playbackContext,
                    shuffleMode = shuffleMode
                )
            },
            onPlayPauseClick = {
                musicViewModel.togglePlayPause()
            },
            onPreviousClick = {
                musicViewModel.skipToPrevious()
            },
            onNextClick = {
                musicViewModel.skipToNext()
            },
            onSeekChange = musicViewModel::seekTo,
            onLyricsVisibilityChanged = musicViewModel::setLyricsVisible,
            onSuspendLyricsAutoFollow = musicViewModel::suspendLyricsAutoFollow,
            onReturnLyricsToCurrentLine = musicViewModel::returnLyricsToCurrentLine,
            onRescanLyrics = musicViewModel::rescanLyrics,
            onShuffleClick = {
                musicViewModel.toggleShuffle()
            },
            onRepeatClick = {
                musicViewModel.cycleRepeatMode()
            },
            onAddToQueueClick = { song ->
                musicViewModel.addSongToQueue(song)
            },
            onPlayNextClick = { song ->
                musicViewModel.addSongToPlayNext(song)
            },
            onUndoPlayNextClick = { song ->
                musicViewModel.removeFirstMatchingSongFromQueue(song)
            },
            onRemoveFromQueueClick = { index ->
                musicViewModel.removeSongFromQueue(index)
            },
            onMoveQueueItemUpClick = { index ->
                musicViewModel.moveQueuedSongUp(index)
            },
            onMoveQueueItemDownClick = { index ->
                musicViewModel.moveQueuedSongDown(index)
            },
            onClearQueueClick = {
                musicViewModel.clearQueue()
            },
            onUndoAddToQueueClick = { song ->
                musicViewModel.removeLastMatchingSongFromQueue(song)
            },
            onPlayNextSongsClick = { songs ->
                musicViewModel.addSongsToPlayNext(songs)
            },
            onAddSongsToQueueClick = { songs ->
                musicViewModel.addSongsToQueue(songs)
            },
            onUndoPlayNextSongsClick = { songs ->
                musicViewModel.removeFirstMatchingSongsFromQueue(songs)
            },
            onUndoAddSongsToQueueClick = { songs ->
                musicViewModel.removeLastMatchingSongsFromQueue(songs)
            },
            onScanLibraryClick = musicViewModel::scanLibrary,
            onLibraryFolderToggle = { folderPath ->
                musicViewModel.toggleLibraryFolder(folderPath)
            },
            onSelectAllLibraryFolders = {
                musicViewModel.selectAllLibraryFolders()
            },
            onClearSelectedLibraryFolders = {
                musicViewModel.clearSelectedLibraryFolders()
            },
            onToggleFavoriteClick = { song ->
                musicViewModel.toggleFavorite(song)
            },
            onCreatePlaylistClick = { playlistName, folderId ->
                musicViewModel.createPlaylist(playlistName, folderId)
            },
            playlistPickerRequests = musicViewModel.playlistPickerRequests,
            playlistPickerSort = playlistPickerSort,
            onPlaylistPickerSortSelected = musicViewModel::selectPlaylistPickerSort,
            onCreatePlaylistWithSongsClick = { playlistName, initialSongs, folderId ->
                musicViewModel.createPlaylistWithSongs(
                    playlistName = playlistName,
                    initialSongs = initialSongs,
                    folderId = folderId
                ) { result ->
                    result.onSuccess { musicViewModel.clearLibrarySelection() }
                    routeScope.launch {
                        snackbarHostState.showSnackbar(
                            result.fold(
                                onSuccess = { playlist -> playlistAdditionMessage(resources, playlist.name, initialSongs) },
                                onFailure = {
                                    resources.getString(
                                        if (folderId == null) R.string.playlist_picker_create_failed
                                        else R.string.playlist_picker_folder_create_failed
                                    )
                                }
                            )
                        )
                    }
                }
            },
            onCreatePlaylistFolderClick = musicViewModel::createPlaylistFolder,
            onRenamePlaylistFolderClick = musicViewModel::renamePlaylistFolder,
            onDeletePlaylistFolderClick = musicViewModel::deletePlaylistFolder,
            onMovePlaylistToFolderClick = musicViewModel::movePlaylistToFolder,
            onRenamePlaylistClick = { playlist, newName ->
                musicViewModel.renamePlaylist(
                    playlist = playlist,
                    newName = newName
                )
            },
            onDeletePlaylistClick = { playlist ->
                musicViewModel.deletePlaylist(playlist)
            },
            onExportPlaylistClick = playlistExportActions.exportPlaylist,
            onPreparePlaylistQueueSongs = musicViewModel::preparePlaylistQueueSongs,
            onImportPlaylistClick = playlistImportActions.importPlaylist,
            onChangePlaylistArtwork = { playlist, uri ->
                musicViewModel.changePlaylistArtwork(playlist, uri) { result ->
                    routeScope.launch {
                        snackbarHostState.showSnackbar(
                            resources.getString(
                                if (result.isSuccess) R.string.playlist_artwork_updated
                                else R.string.playlist_artwork_update_failed
                            )
                        )
                    }
                }
            },
            onResetPlaylistArtwork = { playlist ->
                musicViewModel.resetPlaylistArtwork(playlist) { result ->
                    routeScope.launch {
                        snackbarHostState.showSnackbar(
                            resources.getString(
                                if (result.isSuccess) R.string.playlist_artwork_automatic_restored
                                else R.string.playlist_artwork_reset_failed
                            )
                        )
                    }
                }
            },
            onExportBackupClick = backupExportActions.exportBackup,
            onRestoreBackupClick = backupRestoreActions.restoreBackup,
            onPlaylistSelected = { playlist ->
                musicViewModel.loadSelectedPlaylist(playlist)
            },
            onPlaylistCleared = musicViewModel::clearSelectedPlaylist,
            onRemovePlaylistSongClick = { playlistSong ->
                musicViewModel.removePlaylistSong(playlistSong)
            },
            onReorderPlaylistSongs = { id, change ->
                musicViewModel.reorderPlaylistSongs(id, change) { message ->
                    routeScope.launch { snackbarHostState.showSnackbar(resources.getString(message)) }
                }
            },
            isSleepTimerActive = sleepTimerUiState.isActive,
            sleepTimerDisplayText = sleepTimerUiState.displayText(resources),
            onStartSleepTimerClick = { minutes ->
                musicViewModel.startSleepTimer(minutes)
            },
            onCancelSleepTimerClick = {
                musicViewModel.cancelSleepTimer()
            },
            selectedPlayerTheme = playerAppearanceUiState.selectedTheme,
            selectedAppFont = appFont,
            onAppFontSelected = musicViewModel::selectAppFont,
            selectedAppAppearance = appAppearance,
            onAppAppearanceSelected = musicViewModel::selectAppAppearance,
            selectedPlayerThemeTokens = playerAppearanceUiState.themeTokens,
            onPlayerThemeSelected = { playerTheme ->
                musicViewModel.selectPlayerTheme(playerTheme)
            },
            selectedTabletLandscapeTheme = playerAppearanceUiState.tabletLandscapeTheme,
            onTabletLandscapeThemeSelected = musicViewModel::selectTabletLandscapeTheme,
            pocketAdvanceAppearance = playerAppearanceUiState.pocketAdvanceAppearance,
            pocketHorizonAppearance = playerAppearanceUiState.pocketHorizonAppearance,
            onPocketAdvanceConsoleFinishSelected = musicViewModel::selectPocketAdvanceConsoleFinish,
            onPocketHorizonConsoleFinishSelected = musicViewModel::selectPocketHorizonConsoleFinish,
            onPocketAdvanceLcdPaletteSelected = musicViewModel::selectPocketAdvanceLcdPalette,
            onPocketHorizonLcdPaletteSelected = musicViewModel::selectPocketHorizonLcdPalette,
            onPocketAdvanceControlsFinishSelected = musicViewModel::selectPocketAdvanceControlsFinish,
            onPocketHorizonWaveTreatmentSelected = musicViewModel::selectPocketHorizonWaveTreatment,
            onResetPocketAdvanceAppearance = musicViewModel::resetPocketAdvanceAppearance,
            onResetPocketHorizonAppearance = musicViewModel::resetPocketHorizonAppearance,
            onUpdatePlayerThemeTokenOverride = musicViewModel::updatePlayerThemeTokenOverride,
            onResetPlayerThemeTokenOverrides = musicViewModel::resetPlayerThemeTokenOverrides,
            selectedModernArtworkTransitionStyle =
                playerAppearanceUiState.modernArtworkTransitionStyle,
            onModernArtworkTransitionStyleSelected =
                musicViewModel::selectModernArtworkTransitionStyle,
            selectedModernPlayerAppearance = playerAppearanceUiState.legacyModernPlayerAppearance,
            committedDefaultPlayerConfiguration = defaultPlayerPresetStorage.committedDefaultPlayerConfiguration(
                playerAppearanceUiState.legacyModernPlayerAppearance
            ),
            selectedModernLandscapeLayout = playerAppearanceUiState.modernLandscapeLayout,
            onModernLandscapeLayoutSelected = musicViewModel::selectModernLandscapeLayout,
            selectedReplayGainMode = playerAppearanceUiState.replayGainMode,
            onReplayGainModeSelected = { replayGainMode ->
                musicViewModel.selectReplayGainMode(replayGainMode)
            },
            selectedAudioOffloadPreference = audioOffloadPreference,
            onAudioOffloadPreferenceSelected = musicViewModel::selectAudioOffloadPreference,
            smoothPlayPauseEnabled = smoothPlayPauseEnabled,
            onSmoothPlayPauseEnabledChanged =
                musicViewModel::setSmoothPlayPauseEnabled,
            crossfadeEnabled = crossfadeEnabled,
            onCrossfadeEnabledChanged = musicViewModel::setCrossfadeEnabled,
            crossfadeDurationMs = crossfadeDurationMs,
            onCrossfadeDurationMsChanged = musicViewModel::setCrossfadeDurationMs,
            preserveAlbumTransitions = preserveAlbumTransitions,
            onPreserveAlbumTransitionsChanged =
                musicViewModel::setPreserveAlbumTransitions,
            audioOutputUiState = audioOutputUiState,
            equalizerScreenState = equalizerScreenState,
            equalizerActions = EqualizerUiActions(
                onBack = musicViewModel::closeEqualizerScreen,
                onEnabledChanged =
                    musicViewModel::setEqualizerEnabled,
                onModeChanged =
                    musicViewModel::setEqualizerMode,
                onPreviewBandGain =
                    musicViewModel::previewEqualizerBandGain,
                onCommitBandGain =
                    musicViewModel::commitEqualizerBandGain,
                onCancelBandGainPreview =
                    musicViewModel::cancelEqualizerBandGainPreview,
                onPreviewPreamp =
                    musicViewModel::previewEqualizerPreamp,
                onCommitPreamp =
                    musicViewModel::commitEqualizerPreamp,
                onCancelPreampPreview =
                    musicViewModel::cancelEqualizerPreampPreview,
                onAutomaticHeadroomChanged =
                    musicViewModel::
                    setEqualizerAutomaticHeadroomEnabled,
                onLimiterEnabledChanged =
                    musicViewModel::setLimiterEnabled,
                onPreviewLimiterCeiling =
                    musicViewModel::previewLimiterCeiling,
                onCommitLimiterCeiling =
                    musicViewModel::commitLimiterCeiling,
                onCancelLimiterCeilingPreview =
                    musicViewModel::
                    cancelLimiterCeilingPreview,
                onResetLimiterMeters =
                    musicViewModel::resetLimiterMeters,
                onApplyBuiltInPreset =
                    musicViewModel::applyBuiltInEqualizerPreset,
                onApplyUserPreset =
                    musicViewModel::applyUserEqualizerPreset,
                onSaveUserPreset =
                    musicViewModel::saveUserEqualizerPreset,
                onRenameUserPreset =
                    musicViewModel::renameUserEqualizerPreset,
                onDeleteUserPreset =
                    musicViewModel::deleteUserEqualizerPreset,
                onSelectParametricFilter =
                    musicViewModel::selectParametricFilter,
                onAddParametricFilter =
                    musicViewModel::addParametricFilter,
                onPreviewParametricFilter =
                    musicViewModel::previewParametricFilter,
                onCommitParametricFilter =
                    musicViewModel::commitParametricFilter,
                onCancelParametricFilterPreview =
                    musicViewModel::cancelParametricFilterPreview,
                onMoveParametricFilter =
                    musicViewModel::moveParametricFilter,
                onDeleteParametricFilter =
                    musicViewModel::deleteParametricFilter,
                onApplyParametricFlatPreset =
                    musicViewModel::applyParametricFlatPreset,
                onApplyParametricUserPreset =
                    musicViewModel::applyParametricUserPreset,
                onSaveParametricUserPreset =
                    musicViewModel::saveParametricUserPreset,
                onRenameParametricUserPreset =
                    musicViewModel::renameParametricUserPreset,
                onDeleteParametricUserPreset =
                    musicViewModel::deleteParametricUserPreset,
                onImportFromFile =
                    equalizerProfileActions.importFromFile,
                onPasteEqText =
                    equalizerProfileActions.pasteEqText,
                onExportCurrentEqText =
                    equalizerProfileActions.exportCurrentText,
                onCopyCurrentEqText =
                    equalizerProfileActions.copyCurrentText,
                onExportCurrentNative =
                    equalizerProfileActions.exportCurrentNative,
                onExportParametricPresetText =
                    equalizerProfileActions.exportPresetText,
                onExportParametricPresetNative =
                    equalizerProfileActions.exportPresetNative,
                onDismissImportPreview =
                    musicViewModel::dismissEqualizerImportPreview,
                onUpdateImportPreview =
                    musicViewModel::updateEqualizerImportPreview,
                onReplaceWithImportedProfile =
                    musicViewModel::
                    replaceWithImportedEqualizerProfile,
                onSaveImportedProfile =
                    musicViewModel::saveImportedEqualizerProfile,
                onResetToFlat =
                    musicViewModel::resetEqualizerToFlat,
                onComparisonBypassedChanged =
                    musicViewModel::
                    setEqualizerComparisonBypassed
            ),
            songTagEditor = musicViewModel.songTagEditor,
            batchMetadataEditor = musicViewModel.batchMetadataEditor,
            batchMetadataOperationState = batchMetadataOperationState,
            onBeginBatchMetadata = musicViewModel::beginBatchMetadata,
            onConsumeBatchPermissionRequest =
                musicViewModel::consumeBatchPermissionRequest,
            onBatchPermissionResult = musicViewModel::reportBatchPermissionResult,
            onCancelBatchMetadata = musicViewModel::cancelBatchMetadata,
            onRetryFailedBatchMetadata = musicViewModel::retryFailedBatchMetadata,
            onContinueUnprocessedBatchMetadata =
                musicViewModel::continueUnprocessedBatchMetadata,
            onRetryBatchMetadataRefresh = musicViewModel::retryBatchMetadataRefresh,
            onDismissBatchMetadata = musicViewModel::dismissBatchMetadataOperation,
            libraryAppearanceUiState = libraryAppearanceUiState,
            onLibraryViewOptionSelected = musicViewModel::selectLibraryViewOption,
            listeningAnalyticsUiState = listeningAnalyticsUiState,
            showNotCountedPlays = showNotCountedPlays,
            onShowNotCountedPlaysChanged = musicViewModel::setShowNotCountedPlays,
            onListeningAnalyticsActiveChanged = musicViewModel::setListeningAnalyticsActive,
            onListeningAnalyticsPresetSelected = musicViewModel::selectListeningAnalyticsPreset,
            onListeningAnalyticsCustomRangeSelected =
                musicViewModel::selectListeningAnalyticsCustomRange,
            onRetryListeningAnalytics = musicViewModel::retryListeningAnalytics,
            onListeningAnalyticsTrendMetricSelected =
                musicViewModel::selectListeningAnalyticsTrendMetric,
            onListeningAnalyticsRankingCategorySelected =
                musicViewModel::selectListeningAnalyticsRankingCategory,
            spotifyImportUiState = spotifyImportUiState,
            reconciliationUiState = reconciliationUiState,
            reconciliationActions = ListeningHistoryReconciliationUiActions(
                onEnter = musicViewModel::enterListeningHistoryReconciliation,
                onBack = {},
                onRetry = musicViewModel::retryListeningHistoryReconciliation,
                onTabSelected = musicViewModel::selectReconciliationTab,
                onBrowseModeSelected = musicViewModel::selectReconciliationBrowseMode,
                onBrowseQueryChanged = musicViewModel::updateReconciliationBrowseQuery,
                onSortSelected = musicViewModel::selectReconciliationSort,
                onReviewFilterSelected = musicViewModel::selectReconciliationReviewFilter,
                onToggleExpanded = musicViewModel::toggleReconciliationItem,
                onToggleAlbum = musicViewModel::toggleReconciliationAlbum,
                onToggleArtist = musicViewModel::toggleReconciliationArtist,
                onToggleSelected = musicViewModel::toggleReconciliationSelection,
                onSelectItems = musicViewModel::selectReconciliationItems,
                onClearSelection = musicViewModel::clearReconciliationSelection,
                onLinkSelectedRequested = musicViewModel::requestLinkSelectedReconciliations,
                onSkip = musicViewModel::skipReconciliationItem,
                onCandidateSelected = musicViewModel::chooseReconciliationTarget,
                onSearchRequested = musicViewModel::openReconciliationSearch,
                onSearchQueryChanged = musicViewModel::updateReconciliationSearch,
                onSearchDismissed = musicViewModel::closeReconciliationSearch,
                onUnlinkRequested = musicViewModel::requestReconciliationUnlink,
                onConfirmationCancelled = musicViewModel::cancelReconciliationConfirmation,
                onConfirmed = musicViewModel::confirmReconciliationChange,
                onMessageDismissed = musicViewModel::clearReconciliationMessage
            ),
            spotifyImportActions = SpotifyImportUiActions(
                onEnter = musicViewModel::enterSpotifyImport,
                onFilesSelected = musicViewModel::selectSpotifyImportFiles,
                onAnalyze = musicViewModel::analyzeSpotifyImport,
                onCancelAnalysis = musicViewModel::cancelSpotifyImportAnalysis,
                onImport = musicViewModel::executeSpotifyImport,
                onCancelImport = musicViewModel::cancelSpotifyImport,
                onRetry = musicViewModel::retrySpotifyImport,
                onChangeFiles = musicViewModel::changeSpotifyImportFiles,
                onCleanStaleImport = musicViewModel::cleanStaleSpotifyImport,
                onImportMore = musicViewModel::resetSpotifyImport,
                onDone = musicViewModel::resetSpotifyImport,
                onBack = {}
            )
        )
        }
        songRatingUiState.dialog?.let { dialog ->
            SongRatingDialog(
                state = dialog,
                onDismiss = musicViewModel::closeSongRating,
                onRatingSelected = musicViewModel::selectSongRating,
                onSave = musicViewModel::saveSongRating,
                onClear = musicViewModel::clearSongRating
            )
        }
        pendingAnotherQueueSongs?.let { selectedSongs ->
            AddToAnotherQueueDialog(
                queues = playbackQueueHubUiState.queues,
                activeQueueId = playbackQueueHubUiState.activeQueueId,
                onQueueSelected = { queueId ->
                    val clearSelectionOnSuccess = pendingAnotherQueueFromSelection
                    musicViewModel.addToInactiveQueue(queueId, selectedSongs) { added ->
                        if (added) {
                            if (clearSelectionOnSuccess) {
                                musicViewModel.clearLibrarySelection()
                            }
                            pendingAnotherQueueFromSelection = false
                            pendingAnotherQueueSongs = null
                        } else {
                            routeScope.launch {
                                snackbarHostState.showSnackbar(
                                    resources.getString(R.string.queue_message_add_failed)
                                )
                                musicViewModel.clearPlaybackQueueMessage()
                            }
                        }
                    }
                },
                onCreateNewQueue = {
                    val clearSelectionOnSuccess = pendingAnotherQueueFromSelection
                    musicViewModel.createInactiveQueue(selectedSongs) { createdQueueId ->
                        if (createdQueueId != null) {
                            if (clearSelectionOnSuccess) {
                                musicViewModel.clearLibrarySelection()
                            }
                            pendingAnotherQueueFromSelection = false
                            pendingAnotherQueueSongs = null
                        } else {
                            routeScope.launch {
                                snackbarHostState.showSnackbar(
                                    resources.getString(R.string.queue_message_create_failed)
                                )
                                musicViewModel.clearPlaybackQueueMessage()
                            }
                        }
                    }
                },
                isCreatingQueue = playbackQueueHubUiState.isCreating,
                onDismiss = {
                    pendingAnotherQueueFromSelection = false
                    pendingAnotherQueueSongs = null
                }
            )
        }
        pendingHomePin?.let { pin ->
            HomePinReplacementDialog(
                currentPins = resolvedHomePins,
                pendingPin = pin,
                onReplace = { index ->
                    musicViewModel.replaceHomePin(index, pin)
                    pendingHomePin = null
                },
                onDismiss = { pendingHomePin = null }
            )
        }
        // Interrupted journaled writes (lyrics or artwork): always composed, once, independently
        // of every online feature, so a kept copy is offered at app start.
        FileWriteRecoveryHost(musicViewModel.fileWriteRecovery)
        // Shown only while the user has explicitly opened it from the lyrics screen.
        OnlineLyricsSearchDialogHost(currentSong = playbackUiState.currentSong)
        OnlineArtistPictureSearchDialogHost()
        // What became of music files when online access ended first; nothing otherwise.
        ClosedAlbumArtworkEmbeddingHost()
        // Likewise for a song's metadata, also when it was written from an interface that is gone.
        ClosedOnlineMetadataWriteHost()
        // Shown only while the user has explicitly opened it for an album or selected songs.
        OnlineMetadataBatchDialogHost()
        // An embedding from the device whose screen is gone; nothing while that screen shows it.
        RemainingLocalAlbumArtworkEmbeddingHost()
    }
}
