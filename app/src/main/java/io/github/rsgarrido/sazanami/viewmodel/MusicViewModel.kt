package io.github.rsgarrido.sazanami.viewmodel

import io.github.rsgarrido.sazanami.data.PocketHorizonAppearance
import io.github.rsgarrido.sazanami.data.PocketHorizonConsoleFinish
import io.github.rsgarrido.sazanami.data.PocketHorizonLcdPalette
import io.github.rsgarrido.sazanami.data.PocketHorizonWaveTreatment
import android.app.Application
import android.net.Uri
import android.os.Build
import android.util.Log
import androidx.compose.ui.graphics.Color
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import io.github.rsgarrido.sazanami.controller.LibraryController
import io.github.rsgarrido.sazanami.controller.MetadataEdits
import io.github.rsgarrido.sazanami.controller.LibrarySelectionController
import io.github.rsgarrido.sazanami.controller.SongRatingUiController
import io.github.rsgarrido.sazanami.controller.ListeningAnalyticsController
import io.github.rsgarrido.sazanami.controller.SleepTimerController
import io.github.rsgarrido.sazanami.controller.PlaybackQueueUiController
import io.github.rsgarrido.sazanami.controller.RoomPlaybackQueueUiOperations
import io.github.rsgarrido.sazanami.controller.DefaultSpotifyListeningHistoryImportOperations
import io.github.rsgarrido.sazanami.controller.ListeningHistoryImportFile
import io.github.rsgarrido.sazanami.controller.SpotifyListeningHistoryImportController
import io.github.rsgarrido.sazanami.controller.DefaultListeningHistoryReconciliationOperations
import io.github.rsgarrido.sazanami.controller.ListeningHistoryReconciliationController
import io.github.rsgarrido.sazanami.controller.LinkedHistoricalReconciliation
import io.github.rsgarrido.sazanami.controller.ReconciliationAlbumKey
import io.github.rsgarrido.sazanami.controller.ReconciliationBrowseMode
import io.github.rsgarrido.sazanami.controller.ReconciliationReviewTab
import io.github.rsgarrido.sazanami.controller.ReconciliationReviewFilter
import io.github.rsgarrido.sazanami.controller.ReconciliationSortOption
import io.github.rsgarrido.sazanami.data.ArtistFolderArtworkToken
import io.github.rsgarrido.sazanami.data.LocalReconciliationTarget
import io.github.rsgarrido.sazanami.data.ListeningHistoryAutomaticReconciler
import io.github.rsgarrido.sazanami.data.Song
import io.github.rsgarrido.sazanami.data.ResolvedAlbumArtworkSides
import io.github.rsgarrido.sazanami.data.AlbumArtworkActionOutcome
import io.github.rsgarrido.sazanami.data.AlbumArtworkManagementSnapshot
import io.github.rsgarrido.sazanami.data.AlbumArtworkOccupant
import io.github.rsgarrido.sazanami.data.AlbumArtworkSide
import io.github.rsgarrido.sazanami.data.AlbumArtworkTarget
import io.github.rsgarrido.sazanami.data.ArtistIdentity
import io.github.rsgarrido.sazanami.data.Playlist
import io.github.rsgarrido.sazanami.data.PlaylistOrderChange
import io.github.rsgarrido.sazanami.data.PlaylistAdditionResult
import io.github.rsgarrido.sazanami.data.PlaylistFolder
import io.github.rsgarrido.sazanami.data.PlaylistPickerSort
import io.github.rsgarrido.sazanami.data.PlaylistSong
import io.github.rsgarrido.sazanami.data.PlaybackQueueRepository
import io.github.rsgarrido.sazanami.data.ReviewedTextWriteResult
import io.github.rsgarrido.sazanami.data.ShownLibrary
import io.github.rsgarrido.sazanami.data.BatchMetadataPlan
import io.github.rsgarrido.sazanami.data.membershipKey
import io.github.rsgarrido.sazanami.data.PlayerTheme
import io.github.rsgarrido.sazanami.data.TabletLandscapeTheme
import io.github.rsgarrido.sazanami.data.PocketAdvanceConsoleFinish
import io.github.rsgarrido.sazanami.data.PocketAdvanceLcdPalette
import io.github.rsgarrido.sazanami.data.PocketAdvanceControlsFinish
import io.github.rsgarrido.sazanami.data.AnalyticsRangePreset
import io.github.rsgarrido.sazanami.data.AnalyticsRangeSelection
import io.github.rsgarrido.sazanami.data.AnalyticsZoneIdProvider
import io.github.rsgarrido.sazanami.data.ListeningAnalyticsRangeResolver
import io.github.rsgarrido.sazanami.data.ListeningStatsRepository
import io.github.rsgarrido.sazanami.data.SongRatingRepository
import io.github.rsgarrido.sazanami.data.SmartPlaylistDefinition
import io.github.rsgarrido.sazanami.data.SmartPlaylistDraft
import io.github.rsgarrido.sazanami.data.SmartPlaylistResolution
import io.github.rsgarrido.sazanami.data.SmartPlaylistTemplate
import io.github.rsgarrido.sazanami.controller.SmartPlaylistUiData
import io.github.rsgarrido.sazanami.data.ListeningTrendMetric
import io.github.rsgarrido.sazanami.data.ListeningRankingCategory
import io.github.rsgarrido.sazanami.data.ListeningImportRepository
import io.github.rsgarrido.sazanami.data.preferences.AppPreferencesRepository
import io.github.rsgarrido.sazanami.data.preferences.AppAppearance
import io.github.rsgarrido.sazanami.data.home.HomePin
import io.github.rsgarrido.sazanami.data.backup.AppBackup
import io.github.rsgarrido.sazanami.data.backup.BackupExportResult
import io.github.rsgarrido.sazanami.data.backup.BackupRepository
import io.github.rsgarrido.sazanami.data.backup.BackupRestoreCompletion
import io.github.rsgarrido.sazanami.data.backup.BackupRestoreSummary
import io.github.rsgarrido.sazanami.data.backup.BACKUP_RESTORE_LOG_TAG
import io.github.rsgarrido.sazanami.online.OnlineAlbumArtworkSearchHost
import io.github.rsgarrido.sazanami.online.OnlineMetadataBatchHost
import io.github.rsgarrido.sazanami.online.OnlineMetadataSearchHost
import io.github.rsgarrido.sazanami.online.OnlineArtistPictureSearchHost
import io.github.rsgarrido.sazanami.online.OnlineLyricsSearchHost
import io.github.rsgarrido.sazanami.recovery.AndroidFileWriteRecovering
import io.github.rsgarrido.sazanami.recovery.FileWriteRecoveryController
import io.github.rsgarrido.sazanami.artworkembedding.AlbumArtworkFileChanges
import io.github.rsgarrido.sazanami.artworkembedding.LocalAlbumArtworkEmbedding
import io.github.rsgarrido.sazanami.online.OnlineRestoreReset
import io.github.rsgarrido.sazanami.online.OnlineRestoreResetOutcome
import io.github.rsgarrido.sazanami.data.local.AppDatabase
import io.github.rsgarrido.sazanami.data.local.DatabaseProvider
import io.github.rsgarrido.sazanami.data.importing.spotify.SpotifyExtendedStreamingParser
import io.github.rsgarrido.sazanami.data.importing.spotify.SpotifyImportSourceProfileService
import io.github.rsgarrido.sazanami.data.importing.spotify.SpotifyListeningHistoryImportExecutor
import io.github.rsgarrido.sazanami.data.importing.spotify.SpotifyListeningHistoryImportPreviewer
import io.github.rsgarrido.sazanami.BuildConfig
import io.github.rsgarrido.sazanami.ui.tageditor.BatchMetadataEditorController
import io.github.rsgarrido.sazanami.ui.tageditor.SongTagEditorController
import io.github.rsgarrido.sazanami.lyrics.LocalLyricsServices
import io.github.rsgarrido.sazanami.lyrics.LyricsPlaybackController
import io.github.rsgarrido.sazanami.lyrics.toLyricsIdentity
import io.github.rsgarrido.sazanami.lyrics.LyricsPositionSource
import io.github.rsgarrido.sazanami.data.playlistfile.M3uExportResult
import io.github.rsgarrido.sazanami.data.playlistfile.PlaylistImportResult
import io.github.rsgarrido.sazanami.data.playlistfile.PreparedPlaylistExport
import io.github.rsgarrido.sazanami.player.PlaybackController
import io.github.rsgarrido.sazanami.player.audio.AudioOffloadPreference
import io.github.rsgarrido.sazanami.player.equalizer.EqualizerMode
import io.github.rsgarrido.sazanami.player.equalizer.EqualizerRuntimeState
import io.github.rsgarrido.sazanami.player.equalizer.parametric.ParametricFilter
import io.github.rsgarrido.sazanami.player.replaygain.ReplayGainMode
import io.github.rsgarrido.sazanami.player.PlaybackShuffleMode
import io.github.rsgarrido.sazanami.ui.equalizer.EqualizerUiController
import io.github.rsgarrido.sazanami.ui.equalizer.EqualizerImportPreviewState
import io.github.rsgarrido.sazanami.ui.player.theme.PlayerThemeTokenField
import io.github.rsgarrido.sazanami.ui.player.theme.PlayerThemeTokenOverrides
import io.github.rsgarrido.sazanami.ui.player.theme.PlayerThemeTokens
import io.github.rsgarrido.sazanami.ui.player.theme.customizationOptions
import io.github.rsgarrido.sazanami.ui.player.modern.ModernArtworkTransitionStyle
import io.github.rsgarrido.sazanami.ui.player.modern.ModernLandscapeLayout
import io.github.rsgarrido.sazanami.ui.player.modern.DefaultPlayerPresetEditorCommit
import io.github.rsgarrido.sazanami.ui.settings.DefaultPlayerPresetManagementAction
import io.github.rsgarrido.sazanami.ui.settings.applyManagementAction
import kotlinx.coroutines.async
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.withContext
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.filter
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.collectLatest
import java.time.Clock
import java.time.LocalDate
import java.time.ZoneId
import io.github.rsgarrido.sazanami.ui.state.LibraryAppearanceUiState
import io.github.rsgarrido.sazanami.ui.playlist.PlaylistPickerRequests
import io.github.rsgarrido.sazanami.ui.playlist.PlaylistAdditionSource
import io.github.rsgarrido.sazanami.ui.playlist.PlaylistAdditions
import io.github.rsgarrido.sazanami.ui.state.LibraryCategoryAppearance
import io.github.rsgarrido.sazanami.ui.state.PlayerAppearanceUiState
import io.github.rsgarrido.sazanami.data.preferences.AppFont
import io.github.rsgarrido.sazanami.ui.state.category
import io.github.rsgarrido.sazanami.ui.state.LibrarySelectionEntity
import io.github.rsgarrido.sazanami.ui.library.LibraryViewCategory
import io.github.rsgarrido.sazanami.ui.library.LibraryViewOption
import io.github.rsgarrido.sazanami.ui.library.SongRatingFilter
import io.github.rsgarrido.sazanami.ui.library.viewCategory
import io.github.rsgarrido.sazanami.ui.home.HomeCustomizationUiState
import io.github.rsgarrido.sazanami.ui.player.theme.applyOverrides
import io.github.rsgarrido.sazanami.ui.player.theme.defaultTokens
import kotlin.coroutines.resume

class MusicViewModel(
    application: Application
) : AndroidViewModel(application) {

    private val appContext = application.applicationContext

    private val appDatabase: AppDatabase = DatabaseProvider.getDatabase(appContext)
    private val historyAutomaticReconciler = ListeningHistoryAutomaticReconciler(appDatabase)
    private var refreshOpenHistoryReconciliation: () -> Unit = {}

    private val appPreferencesRepository = AppPreferencesRepository.getInstance(appContext)
    internal val playlistPickerRequests = PlaylistPickerRequests()
    internal val playlistPickerSort = appPreferencesRepository.state.map { it.playlistPickerSort }
        .stateIn(viewModelScope, SharingStarted.Eagerly, PlaylistPickerSort.RECENTLY_MODIFIED)
    private val defaultPlayerPresets = appPreferencesRepository.defaultPlayerPresets
    internal val defaultPlayerPresetAuthority = DefaultPlayerPresetAuthority(defaultPlayerPresets, viewModelScope)
    /** The metadata writes, which outlive this ViewModel; it lends them its library to show their results in. */
    private val metadataEdits = MetadataEdits.shared(appContext)
    private val listeningImportRepository = ListeningImportRepository(appDatabase)
    private val spotifyImportSourceProfiles = SpotifyImportSourceProfileService(listeningImportRepository)
    private val spotifyImportParser = SpotifyExtendedStreamingParser()
    private val spotifyImportController = SpotifyListeningHistoryImportController(
        operations = DefaultSpotifyListeningHistoryImportOperations(
            repository = listeningImportRepository,
            previewer = SpotifyListeningHistoryImportPreviewer(
                repository = listeningImportRepository,
                sourceProfiles = spotifyImportSourceProfiles,
                parser = spotifyImportParser
            ),
            executor = SpotifyListeningHistoryImportExecutor(
                repository = listeningImportRepository,
                sourceProfiles = spotifyImportSourceProfiles,
                parser = spotifyImportParser,
                createdAppVersion = BuildConfig.VERSION_NAME
            ),
            reconcilePublishedHistory = {
                val result = historyAutomaticReconciler.reconcile(
                    libraryController.uiState.value.songs
                )
                if (result.newlyLinked > 0) {
                    refreshOpenHistoryReconciliation()
                }
            }
        ),
        scope = viewModelScope
    )
    val spotifyImportUiState = spotifyImportController.state

    val listeningHistoryReconciliationUiState
        get() = listeningHistoryReconciliationController.state

    fun enterListeningHistoryReconciliation() = listeningHistoryReconciliationController.enter()
    fun retryListeningHistoryReconciliation() = listeningHistoryReconciliationController.retry()
    fun selectReconciliationTab(tab: ReconciliationReviewTab) =
        listeningHistoryReconciliationController.selectTab(tab)
    fun selectReconciliationBrowseMode(mode: ReconciliationBrowseMode) =
        listeningHistoryReconciliationController.selectBrowseMode(mode)
    fun updateReconciliationBrowseQuery(query: String) =
        listeningHistoryReconciliationController.updateBrowseQuery(query)
    fun selectReconciliationSort(option: ReconciliationSortOption) =
        listeningHistoryReconciliationController.selectSort(option)
    fun selectReconciliationReviewFilter(filter: ReconciliationReviewFilter) =
        listeningHistoryReconciliationController.selectReviewFilter(filter)
    fun toggleReconciliationItem(sourceId: Long) =
        listeningHistoryReconciliationController.toggleExpanded(sourceId)
    fun toggleReconciliationAlbum(key: ReconciliationAlbumKey) =
        listeningHistoryReconciliationController.toggleAlbum(key)
    fun toggleReconciliationArtist(key: String) =
        listeningHistoryReconciliationController.toggleArtist(key)
    fun toggleReconciliationSelection(sourceId: Long) =
        listeningHistoryReconciliationController.toggleSelected(sourceId)
    fun selectReconciliationItems(sourceIds: List<Long>) =
        listeningHistoryReconciliationController.selectReviewItems(sourceIds)
    fun clearReconciliationSelection() = listeningHistoryReconciliationController.clearSelection()
    fun requestLinkSelectedReconciliations() =
        listeningHistoryReconciliationController.requestLinkSelected()
    fun skipReconciliationItem(sourceId: Long) =
        listeningHistoryReconciliationController.skip(sourceId)
    fun chooseReconciliationTarget(sourceIds: List<Long>, target: LocalReconciliationTarget) =
        listeningHistoryReconciliationController.chooseTarget(sourceIds, target)
    fun openReconciliationSearch(sourceIds: List<Long>) =
        listeningHistoryReconciliationController.openSearch(sourceIds)
    fun updateReconciliationSearch(query: String) =
        listeningHistoryReconciliationController.updateSearchQuery(query)
    fun closeReconciliationSearch() = listeningHistoryReconciliationController.closeSearch()
    fun requestReconciliationUnlink(item: LinkedHistoricalReconciliation) =
        listeningHistoryReconciliationController.requestUnlink(item)
    fun cancelReconciliationConfirmation() =
        listeningHistoryReconciliationController.cancelConfirmation()
    fun confirmReconciliationChange() = listeningHistoryReconciliationController.confirm()
    fun clearReconciliationMessage() = listeningHistoryReconciliationController.clearMessage()

    fun enterSpotifyImport() = spotifyImportController.enterWorkflow()
    fun selectSpotifyImportFiles(files: List<ListeningHistoryImportFile>) =
        spotifyImportController.selectFiles(files)
    fun analyzeSpotifyImport() = spotifyImportController.analyze()
    fun cancelSpotifyImportAnalysis() = spotifyImportController.cancelAnalysis()
    fun executeSpotifyImport() = spotifyImportController.importHistory()
    fun cancelSpotifyImport() = spotifyImportController.cancelImport()
    fun retrySpotifyImport() = spotifyImportController.retry()
    fun changeSpotifyImportFiles() = spotifyImportController.returnToSelectedFiles()
    fun cleanStaleSpotifyImport() = spotifyImportController.cleanStaleImport()
    fun resetSpotifyImport() = spotifyImportController.reset()
    private val listeningAnalyticsController = ListeningAnalyticsController(
        repository = ListeningStatsRepository(appDatabase),
        rangeResolver = ListeningAnalyticsRangeResolver(
            clock = Clock.systemUTC(),
            zoneIdProvider = AnalyticsZoneIdProvider(ZoneId::systemDefault)
        ),
        scope = viewModelScope
    )
    val listeningAnalyticsUiState = listeningAnalyticsController.state

    private val songRatingUiController = SongRatingUiController(
        repository = SongRatingRepository(appDatabase),
        scope = viewModelScope
    )
    val songRatingUiState = songRatingUiController.state

    fun openSongRating(song: Song) = songRatingUiController.open(song)
    fun closeSongRating() = songRatingUiController.close()
    fun selectSongRating(value: Int) = songRatingUiController.selectRating(value)
    fun saveSongRating() = songRatingUiController.save()
    fun clearSongRating() = songRatingUiController.clear()
    fun setSongRatingDirect(song: Song, value: Int?) =
        songRatingUiController.setDirectRating(song, value)
    fun selectSongRatingFilter(filter: SongRatingFilter) =
        libraryController.selectSongRatingFilter(filter)

    fun setListeningAnalyticsActive(active: Boolean) {
        listeningAnalyticsController.setActive(active)
    }

    fun selectListeningAnalyticsPreset(preset: AnalyticsRangePreset) {
        listeningAnalyticsController.selectRange(AnalyticsRangeSelection.Preset(preset))
    }

    fun selectListeningAnalyticsCustomRange(startDate: LocalDate, endDateInclusive: LocalDate) {
        listeningAnalyticsController.selectRange(
            AnalyticsRangeSelection.Custom(startDate, endDateInclusive)
        )
    }

    fun retryListeningAnalytics() {
        listeningAnalyticsController.retry()
    }

    fun selectListeningAnalyticsTrendMetric(metric: ListeningTrendMetric) {
        listeningAnalyticsController.selectTrendMetric(metric)
    }

    fun selectListeningAnalyticsRankingCategory(category: ListeningRankingCategory) {
        listeningAnalyticsController.selectRankingCategory(category)
    }

    val playerAppearanceUiState = appPreferencesRepository.state.map { preferences ->
        val selectedTheme = preferences.selectedPlayerTheme
        val overrides = preferences.playerThemeTokenOverrides[selectedTheme]
            ?: PlayerThemeTokenOverrides()
        PlayerAppearanceUiState(
            selectedTheme = selectedTheme,
            tabletLandscapeTheme = preferences.tabletLandscapeTheme,
            pocketAdvanceAppearance = preferences.pocketAdvanceAppearance,
            pocketHorizonAppearance = preferences.pocketHorizonAppearance,
            themeTokens = selectedTheme.defaultTokens().applyOverrides(overrides),
            modernArtworkTransitionStyle = preferences.modernArtworkTransitionStyle,
            legacyModernPlayerAppearance = preferences.modernPlayerAppearance,
            modernLandscapeLayout = preferences.modernLandscapeLayout,
            replayGainMode = preferences.replayGainMode,
            isLoaded = preferences.isLoaded
        )
    }.stateIn(viewModelScope, SharingStarted.Eagerly, PlayerAppearanceUiState())

    val libraryAppearanceUiState = appPreferencesRepository.state.map { preferences ->
        LibraryAppearanceUiState(
            songs = LibraryCategoryAppearance(
                preferences.songsViewMode,
                preferences.songsGridColumnCount
            ),
            albums = LibraryCategoryAppearance(
                preferences.albumsViewMode,
                preferences.albumsGridColumnCount
            ),
            artists = LibraryCategoryAppearance(
                preferences.artistsViewMode,
                preferences.artistsGridColumnCount
            ),
            playlists = LibraryCategoryAppearance(
                preferences.playlistPresentation?.viewMode ?: preferences.playlistsViewMode,
                preferences.playlistPresentation?.gridColumnCount ?: preferences.playlistsGridColumnCount,
                preferences.playlistPresentation,
                preferences.rememberedPlaylistGrid
            ),
            isLoaded = preferences.isLoaded
        )
    }.stateIn(viewModelScope, SharingStarted.Eagerly, LibraryAppearanceUiState())

    val homeCustomizationUiState = appPreferencesRepository.state.map { preferences ->
        HomeCustomizationUiState(
            pins = preferences.homePins,
            showRecentlyAddedOnHome = preferences.showRecentlyAddedOnHome,
            isLoaded = preferences.isLoaded
        )
    }.stateIn(viewModelScope, SharingStarted.Eagerly, HomeCustomizationUiState())

    val showNotCountedPlays = appPreferencesRepository.state
        .map { preferences -> preferences.showNotCountedPlays }
        .stateIn(viewModelScope, SharingStarted.Eagerly, false)

    val audioOffloadPreference = appPreferencesRepository.state
        .map { preferences -> preferences.audioOffloadPreference }
        .stateIn(
            viewModelScope,
            SharingStarted.Eagerly,
            AudioOffloadPreference.DISABLED
        )

    val appFont = appPreferencesRepository.state
        .map { preferences -> preferences.appFont }
        .stateIn(viewModelScope, SharingStarted.Eagerly, AppFont.SAZANAMI)

    val appAppearance = appPreferencesRepository.state
        .map { preferences -> preferences.appAppearance }
        .stateIn(viewModelScope, SharingStarted.Eagerly, AppAppearance.DARK)

    val smoothPlayPauseEnabled = appPreferencesRepository.state
        .map { preferences -> preferences.smoothPlayPauseEnabled }
        .stateIn(viewModelScope, SharingStarted.Eagerly, true)

    val crossfadeEnabled = appPreferencesRepository.state
        .map { preferences -> preferences.crossfadeEnabled }
        .stateIn(viewModelScope, SharingStarted.Eagerly, false)

    val crossfadeDurationMs = appPreferencesRepository.state
        .map { preferences -> preferences.crossfadeDurationMs }
        .stateIn(viewModelScope, SharingStarted.Eagerly, 5_000)

    val preserveAlbumTransitions = appPreferencesRepository.state
        .map { preferences -> preferences.preserveAlbumTransitions }
        .stateIn(viewModelScope, SharingStarted.Eagerly, true)

    fun selectPlayerTheme(playerTheme: PlayerTheme) {
        viewModelScope.launch { appPreferencesRepository.setSelectedPlayerTheme(playerTheme) }
    }

    fun selectTabletLandscapeTheme(theme: TabletLandscapeTheme) {
        viewModelScope.launch { appPreferencesRepository.setTabletLandscapeTheme(theme) }
    }

    fun selectPocketAdvanceConsoleFinish(finish: PocketAdvanceConsoleFinish) {
        viewModelScope.launch { appPreferencesRepository.setPocketAdvanceConsoleFinish(finish) }
    }

    fun selectPocketAdvanceLcdPalette(palette: PocketAdvanceLcdPalette) {
        viewModelScope.launch { appPreferencesRepository.setPocketAdvanceLcdPalette(palette) }
    }

    fun selectPocketAdvanceControlsFinish(finish: PocketAdvanceControlsFinish) {
        viewModelScope.launch { appPreferencesRepository.setPocketAdvanceControlsFinish(finish) }
    }

    fun resetPocketAdvanceAppearance() {
        viewModelScope.launch { appPreferencesRepository.resetPocketAdvanceAppearance() }
    }

    fun selectPocketHorizonConsoleFinish(finish: PocketHorizonConsoleFinish) {
        viewModelScope.launch { appPreferencesRepository.setPocketHorizonConsoleFinish(finish) }
    }

    fun selectPocketHorizonLcdPalette(palette: PocketHorizonLcdPalette) {
        viewModelScope.launch { appPreferencesRepository.setPocketHorizonLcdPalette(palette) }
    }

    fun selectPocketHorizonWaveTreatment(finish: PocketHorizonWaveTreatment) {
        viewModelScope.launch { appPreferencesRepository.setPocketHorizonWaveTreatment(finish) }
    }

    fun resetPocketHorizonAppearance() {
        viewModelScope.launch { appPreferencesRepository.resetPocketHorizonAppearance() }
    }

    fun selectAppFont(appFont: AppFont) {
        viewModelScope.launch { appPreferencesRepository.setAppFont(appFont) }
    }

    fun selectAppAppearance(appearance: AppAppearance) {
        viewModelScope.launch { appPreferencesRepository.setAppAppearance(appearance) }
    }

    fun selectModernArtworkTransitionStyle(style: ModernArtworkTransitionStyle) {
        viewModelScope.launch {
            appPreferencesRepository.setModernArtworkTransitionStyle(style)
        }
    }

    fun selectModernLandscapeLayout(layout: ModernLandscapeLayout) {
        viewModelScope.launch { appPreferencesRepository.setModernLandscapeLayout(layout) }
    }

    internal suspend fun changeDefaultPlayerPreset(action: DefaultPlayerPresetManagementAction, replacementEpoch: Long) =
        defaultPlayerPresets.applyManagementAction(action, replacementEpoch)

    internal suspend fun commitDefaultPlayerPresetEditor(request: DefaultPlayerPresetEditorCommit) =
        defaultPlayerPresets.commitEditor(request)

    fun updatePlayerThemeTokenOverride(
        playerTheme: PlayerTheme,
        field: PlayerThemeTokenField,
        color: Color
    ) {
        if (playerTheme.customizationOptions().none { option -> option.field == field }) {
            return
        }

        val currentOverrides = appPreferencesRepository.state.value
            .playerThemeTokenOverrides[playerTheme] ?: PlayerThemeTokenOverrides()
        val updatedOverrides = when (field) {
            PlayerThemeTokenField.SHELL -> currentOverrides.copy(shellColor = color)
            PlayerThemeTokenField.ACCENT -> currentOverrides.copy(accentColor = color)
            PlayerThemeTokenField.DISPLAY_BACKGROUND -> {
                currentOverrides.copy(displayBackgroundColor = color)
            }

            PlayerThemeTokenField.DISPLAY_TEXT -> currentOverrides.copy(displayTextColor = color)
            PlayerThemeTokenField.SECONDARY_ACCENT -> {
                currentOverrides.copy(secondaryAccentColor = color)
            }
        }

        viewModelScope.launch {
            appPreferencesRepository.setThemeTokenOverrides(playerTheme, updatedOverrides)
        }
    }

    fun resetPlayerThemeTokenOverrides(playerTheme: PlayerTheme) {
        viewModelScope.launch { appPreferencesRepository.clearThemeTokenOverrides(playerTheme) }
    }

    fun getPlayerThemeTokenOverrides(playerTheme: PlayerTheme): PlayerThemeTokenOverrides {
        return if (playerTheme.customizationOptions().isEmpty()) {
            PlayerThemeTokenOverrides()
        } else {
            appPreferencesRepository.state.value.playerThemeTokenOverrides[playerTheme]
                ?: PlayerThemeTokenOverrides()
        }
    }

    fun selectReplayGainMode(replayGainMode: ReplayGainMode) {
        viewModelScope.launch { appPreferencesRepository.setReplayGainMode(replayGainMode) }
    }

    fun selectAudioOffloadPreference(preference: AudioOffloadPreference) {
        viewModelScope.launch {
            appPreferencesRepository.setAudioOffloadPreference(preference)
        }
    }

    fun setSmoothPlayPauseEnabled(enabled: Boolean) {
        viewModelScope.launch {
            appPreferencesRepository.setSmoothPlayPauseEnabled(enabled)
        }
    }

    fun setCrossfadeEnabled(enabled: Boolean) {
        viewModelScope.launch {
            appPreferencesRepository.setCrossfadeEnabled(enabled)
        }
    }

    fun setCrossfadeDurationMs(durationMs: Int) {
        viewModelScope.launch {
            appPreferencesRepository.setCrossfadeDurationMs(durationMs)
        }
    }

    fun setPreserveAlbumTransitions(enabled: Boolean) {
        viewModelScope.launch {
            appPreferencesRepository.setPreserveAlbumTransitions(enabled)
        }
    }

    fun selectLibraryViewOption(category: LibraryViewCategory, option: LibraryViewOption) {
        val current = libraryAppearanceUiState.value.category(category)
        viewModelScope.launch {
            if (category == LibraryViewCategory.PLAYLISTS) {
                appPreferencesRepository.setPlaylistPresentation(option)
            } else {
                appPreferencesRepository.setLibraryView(
                    category = category,
                    mode = option.viewMode,
                    gridColumnCount = option.gridColumnCount ?: current.gridColumnCount
                )
            }
        }
    }

    internal fun selectPlaylistPickerSort(sort: PlaylistPickerSort) {
        viewModelScope.launch { appPreferencesRepository.setPlaylistPickerSort(sort) }
    }

    fun addHomePin(pin: HomePin) {
        viewModelScope.launch { appPreferencesRepository.addHomePin(pin) }
    }

    fun replaceHomePin(index: Int, pin: HomePin) {
        viewModelScope.launch { appPreferencesRepository.replaceHomePin(index, pin) }
    }

    fun removeHomePin(pinId: String) {
        viewModelScope.launch { appPreferencesRepository.removeHomePin(pinId) }
    }

    fun moveHomePin(pinId: String, offset: Int) {
        viewModelScope.launch { appPreferencesRepository.moveHomePin(pinId, offset) }
    }

    fun setShowRecentlyAddedOnHome(show: Boolean) {
        viewModelScope.launch { appPreferencesRepository.setShowRecentlyAddedOnHome(show) }
    }

    fun setShowNotCountedPlays(show: Boolean) {
        viewModelScope.launch { appPreferencesRepository.setShowNotCountedPlays(show) }
    }

    /**
     * Front and back artwork of a library album (by grouping key), for album and Now Playing
     * artwork viewers; see [LibraryController.resolveAlbumArtwork].
     */
    internal suspend fun resolveAlbumArtwork(albumKey: String): ResolvedAlbumArtworkSides? =
        libraryController.resolveAlbumArtwork(albumKey)

    /** Front and back artwork of the library album that [song] belongs to. */
    internal suspend fun resolveAlbumArtworkFor(song: Song): ResolvedAlbumArtworkSides? =
        libraryController.resolveAlbumArtworkFor(song)

    /** Album artwork management; see [LibraryController.readAlbumArtworkManagement]. */
    internal suspend fun readAlbumArtworkManagement(albumKey: String): AlbumArtworkManagementSnapshot? =
        libraryController.readAlbumArtworkManagement(albumKey)

    /**
     * Saves app-managed artwork for one album side; music files are never modified. Another
     * album's saved artwork in the side's place is replaced only with [confirmedOccupant].
     */
    internal fun changeAlbumArtwork(
        target: AlbumArtworkTarget,
        side: AlbumArtworkSide,
        source: Uri,
        confirmedOccupant: AlbumArtworkOccupant?,
        onComplete: (AlbumArtworkActionOutcome) -> Unit
    ) = libraryController.changeAlbumArtwork(target, side, source, confirmedOccupant, onComplete)

    /** Removes the app-managed artwork of one album side, revealing its file-derived artwork. */
    internal fun removeAlbumArtwork(
        target: AlbumArtworkTarget,
        side: AlbumArtworkSide,
        onComplete: (AlbumArtworkActionOutcome) -> Unit
    ) = libraryController.removeAlbumArtwork(target, side, onComplete)

    /**
     * The single-track metadata editor, with its save and result. Metadata editors read the
     * file-derived artwork ([Song.albumArtUri]), never app-managed artwork.
     */
    internal val songTagEditor = SongTagEditorController(
        scope = viewModelScope,
        read = metadataEdits::readSong,
        write = metadataEdits::writeSong,
        publish = metadataEdits.publisher::publishSave,
        saves = metadataEdits.songSaves,
        asksForAccess = Build.VERSION.SDK_INT >= Build.VERSION_CODES.R
    )

    /** The album and batch metadata editor; [batchMetadataOperationState] is what applies its plan. */
    internal val batchMetadataEditor = BatchMetadataEditorController(
        scope = viewModelScope,
        read = metadataEdits.repository::readForEditing,
        canReadArtwork = { uri ->
            appContext.contentResolver.persistedUriPermissions.any { it.isReadPermission && it.uri.toString() == uri }
        }
    )

    fun beginBatchMetadata(
        plan: BatchMetadataPlan,
        songs: List<Song>,
        artworkUri: Uri?,
        requiresWritePermission: Boolean
    ) = metadataEdits.batchOperations.begin(
        plan,
        songs,
        artworkUri,
        requiresWritePermission
    )

    fun consumeBatchPermissionRequest(operationId: String, batchIndex: Int): List<Uri>? =
        metadataEdits.batchOperations.consumePermissionRequest(operationId, batchIndex)

    fun reportBatchPermissionResult(
        operationId: String,
        batchIndex: Int,
        granted: Boolean,
        reason: String? = null
    ) = metadataEdits.batchOperations.onPermissionResult(
        operationId,
        batchIndex,
        granted,
        reason
    )

    fun cancelBatchMetadata() = metadataEdits.batchOperations.cancel()

    fun retryFailedBatchMetadata(songs: List<Song>) =
        metadataEdits.batchOperations.retryFailed(songs)

    fun continueUnprocessedBatchMetadata(songs: List<Song>) =
        metadataEdits.batchOperations.continueUnprocessed(songs)

    fun retryBatchMetadataRefresh() = metadataEdits.batchOperations.retryPostWrite()

    fun dismissBatchMetadataOperation() = metadataEdits.batchOperations.dismiss()
    private val playbackController = PlaybackController(
        context = appContext,
        coroutineScope = viewModelScope
    )
    private val lyricsRepository = LocalLyricsServices.shared(appContext).repository
    private val lyricsPlaybackController = LyricsPlaybackController(
        repository = lyricsRepository,
        playbackState = playbackController.uiState,
        positionSource = LyricsPositionSource(
            playbackController::getCurrentPositionForLyrics
        ),
        scope = viewModelScope,
        authoritativeProgress = playbackController.progressState
    )
    val lyricsPlaybackUiState = lyricsPlaybackController.uiState

    private val sleepTimerController = SleepTimerController(
        coroutineScope = viewModelScope,
        onTimerFinished = {
            playbackController.pausePlayback()
        }
    )

    private val _mediaAccessFailures = MutableSharedFlow<Unit>(extraBufferCapacity = 1)
    val mediaAccessFailures = _mediaAccessFailures.asSharedFlow()

    private val libraryController = LibraryController(
        context = appContext,
        appDatabase = appDatabase,
        playbackController = playbackController,
        coroutineScope = viewModelScope,
        onMediaAccessFailure = {
            _mediaAccessFailures.tryEmit(Unit)
        },
        onLibraryPublished = { songs ->
            LocalLyricsServices.shared(appContext).overrides.updateLibrary(songs)
            lyricsRepository.invalidate()
            val result = historyAutomaticReconciler.reconcile(songs)
            if (result.newlyLinked > 0) {
                refreshOpenHistoryReconciliation()
            }
        }
    )

    /** Shows what [metadataEdits] wrote, whichever ViewModel it was started from. */
    private val shownLibrary = object : ShownLibrary {
        override val isOpen: Boolean get() = viewModelScope.isActive

        override suspend fun refresh(songs: List<Song>) = viewModelScope.async {
            // A library that is still loading reads the folder selection first, which must not be cut short.
            libraryController.uiState.first { it.hasPublishedInitialLibraryState }
            suspendCancellableCoroutine<Result<Unit>> { continuation ->
                libraryController.refreshEditedSongs(songs) { result ->
                    if (continuation.isActive) continuation.resume(result)
                }
            }.getOrThrow()
        }.await()

        override fun onFilesSettled(paths: List<String>) =
            songTagEditor.followSettled(paths, libraryController.uiState.value.songs)

        override fun offerRecovery() = fileWriteRecovery.refresh()
    }

    private val librarySelectionController = LibrarySelectionController()
    internal val playlistAdditions = PlaylistAdditions(viewModelScope) { source, playlistIds, targetSongs ->
        val originalSelection = playlistPickerRequests.bulkLibrarySelection
        libraryController.addSongsToPlaylists(playlistIds, targetSongs).also { result ->
            if (source == PlaylistAdditionSource.BulkPicker && result is PlaylistAdditionResult.Committed &&
                originalSelection != null && librarySelectionController.uiState.value == originalSelection
            ) {
                librarySelectionController.clear()
            }
        }
    }
    val lyricsEditor = io.github.rsgarrido.sazanami.lyrics.LyricsEditorController(
        storage = LocalLyricsServices.shared(appContext).overrides,
        repository = lyricsRepository,
        position = io.github.rsgarrido.sazanami.lyrics.LyricsPositionCapture(playbackController::captureLyricsPosition),
        scope = viewModelScope,
        playback = playbackController.uiState,
        playPause = playbackController::togglePlayPause,
        seek = ::seekTo,
        progress = playbackController.progressState
    )

    /**
     * Online lyrics search, composed here so its session survives configuration changes and ends
     * with this ViewModel. Creating it initializes nothing online; see [OnlineLyricsSearchHost].
     */
    /**
     * Recovery of journaled writes (embedded lyrics and metadata edits) that
     * ended unresolved. Local only: owned here, outside every online feature, composed once at the
     * app root, and checked at every app start.
     */
    internal val fileWriteRecovery = FileWriteRecoveryController(
        viewModelScope,
        AndroidFileWriteRecovering(appContext, lyricsRepository, metadataFileSettled = metadataEdits.publisher::publishFile)
    ).also { it.refresh() }

    internal val onlineLyricsSearch = OnlineLyricsSearchHost.forApplication(
        context = appContext,
        scope = viewModelScope,
        repository = lyricsRepository,
        overrides = LocalLyricsServices.shared(appContext).overrides,
        currentTrackKey = playbackController.uiState.map { it.currentSong?.toLyricsIdentity()?.trackKey },
        // After a verified lyrics write (MediaStore already rescanned the file): the library's
        // protected refresh, as after any change to a music file. Only the lyrics changed, so no
        // title, artist or album reference is rewritten; publishing the refreshed library
        // reconciles favorites, playlists and history through their usual path. Like the write itself,
        // it does not depend on this ViewModel.
        refreshLibrary = { song -> metadataEdits.publisher.refreshAfterScan(song.filePath) },
        recovery = fileWriteRecovery
    )

    /**
     * Online artist pictures, composed here like [onlineLyricsSearch]: its session survives
     * configuration changes and ends with this ViewModel, and creating it initializes nothing
     * online; see [OnlineArtistPictureSearchHost]. A saved picture is an ordinary artist picture
     * assignment, so the library shows it through its usual observation of assignments.
     */
    internal val onlineArtistPictureSearch = OnlineArtistPictureSearchHost.forApplication(
        context = appContext,
        scope = viewModelScope,
        // The folder artwork the library currently shows for the artist, with its live metadata.
        folderArtwork = { artistKey ->
            ArtistFolderArtworkToken.read(appContext, libraryController.uiState.value.localArtistArtwork[artistKey])
        }
    )

    /**
     * Online album artwork, composed here like [onlineArtistPictureSearch]; see
     * [OnlineAlbumArtworkSearchHost]. Saved artwork is an ordinary album artwork assignment, so the
     * library publishes it through its usual observation of assignments, and playback goes on.
     * Embedding it in music files is separate, and goes through the tag editor's own writes.
     */
    internal val onlineAlbumArtworkSearch = OnlineAlbumArtworkSearchHost.forApplication(
        context = appContext,
        scope = viewModelScope,
        library = libraryController::albumArtworkLibrary,
        libraryChanges = libraryController.uiState.map { it.songs }.distinctUntilChanged { old, new -> old === new },
        tracks = libraryController::albumArtworkTracks,
        files = metadataEdits.repository.frontArtworkFiles(),
        afterWrites = ::publishEmbeddedArtwork
    )

    /**
     * Online metadata for the song in the single-track editor, composed here like
     * [onlineAlbumArtworkSearch]; see [OnlineMetadataSearchHost]. What the user confirms is written and
     * published by [metadataEdits], as a save of the editor is, and the editor then reads the file
     * again from the song the library has by then.
     */
    internal val onlineMetadataSearch = OnlineMetadataSearchHost.forApplication(
        context = appContext,
        scope = viewModelScope,
        edits = metadataEdits,
        library = { libraryController.uiState.value.songs },
        libraryChanges = libraryController.uiState.map { it.songs }.distinctUntilChanged { old, new -> old === new },
        hasUnsavedEdits = { songTagEditor.state?.let { it.isSaving || it.hasUnsavedChanges } == true },
        onWriteEnded = { song, result ->
            val key = song.membershipKey()
            val current = libraryController.uiState.value.songs.firstOrNull { it.membershipKey() == key } ?: song
            when (result) {
                ReviewedTextWriteResult.WRITTEN -> songTagEditor.follow(current, isAppliedOnline = true)
                ReviewedTextWriteResult.RESTORED -> songTagEditor.follow(current)
                else -> songTagEditor.forgetApplied(current)
            }
        }
    )

    /** The same for all songs of an album, or for several selected ones; see [OnlineMetadataBatchHost]. */
    internal val onlineMetadataBatch = OnlineMetadataBatchHost.forApplication(
        context = appContext,
        scope = viewModelScope,
        edits = metadataEdits,
        library = { libraryController.uiState.value.songs },
        libraryChanges = libraryController.uiState.map { it.songs }.distinctUntilChanged { old, new -> old === new },
        hasUnsavedEdits = {
            songTagEditor.state?.let { it.isSaving || it.hasUnsavedChanges } == true || batchMetadataEditor.editor != null
        }
    )

    /**
     * Embedding an image from the device in music files, from artwork management and the album
     * metadata editor. The same writes, checks and library refresh as for an online image, in
     * every build and whatever is decided about online features.
     */
    internal val localAlbumArtworkEmbedding = LocalAlbumArtworkEmbedding.forApplication(
        context = appContext,
        scope = viewModelScope,
        tracks = libraryController::albumArtworkTracks,
        files = metadataEdits.repository.frontArtworkFiles(),
        afterWrites = { changes ->
            // First: the editor this was started from must not take its own writes for someone else's.
            metadataEdits.publisher.publishWrites(changes.settled, changes.needsRecovery) {
                batchMetadataEditor.followOwnWrites(changes.ownWrites)
            }
        }
    )

    /**
     * After music files were given a new front or back cover, or restored: MediaStore scans them, then the
     * library reads them again with their artwork, as after a batch edit. A file left for recovery
     * is not published; it is offered for recovery at once and rescanned when that is settled.
     */
    private suspend fun publishEmbeddedArtwork(changes: AlbumArtworkFileChanges): Boolean =
        metadataEdits.publisher.publishWrites(changes.settled, changes.needsRecovery)

    val librarySelectionUiState = librarySelectionController.uiState

    private val playbackQueueUiController = PlaybackQueueUiController(
        operations = RoomPlaybackQueueUiOperations(
            repository = PlaybackQueueRepository(appDatabase),
            playbackController = playbackController,
            database = appDatabase,
            catalogSongs = { libraryController.uiState.value.songs }
        ),
        scope = viewModelScope
    )
    internal val playbackQueueHubUiState = playbackQueueUiController.state

    internal fun selectPlaybackQueue(queueId: String) =
        playbackQueueUiController.selectQueue(queueId)

    internal fun switchSelectedPlaybackQueue() =
        playbackQueueUiController.switchSelectedQueue()

    internal fun createPlaybackQueueFromCurrent() =
        playbackQueueUiController.createQueueFromCurrent()

    internal fun renamePlaybackQueue(queueId: String, name: String) =
        playbackQueueUiController.renameQueue(queueId, name)

    internal fun deletePlaybackQueue(queueId: String) =
        playbackQueueUiController.deleteQueue(queueId)

    internal fun clearPlaybackQueueMessage() = playbackQueueUiController.clearMessage()

    internal fun playInNewQueue(displayName: String, songs: List<Song>) =
        playbackQueueUiController.playInNewQueue(displayName, songs)

    internal fun createInactiveQueue(
        songs: List<Song>,
        onComplete: (String?) -> Unit = {}
    ) = playbackQueueUiController.createInactiveQueue(songs, onComplete)

    internal fun addToInactiveQueue(
        queueId: String,
        songs: List<Song>,
        onComplete: (Boolean) -> Unit = {}
    ) = playbackQueueUiController.addToInactiveQueue(queueId, songs, onComplete)

    internal fun removePlaybackQueueEntry(queueId: String, entryId: String) =
        playbackQueueUiController.removeEntry(queueId, entryId)

    internal fun playPlaybackQueueEntry(queueId: String, entryId: String) =
        playbackQueueUiController.playEntry(queueId, entryId)

    internal fun undoPlaybackQueueEntryRemoval() =
        playbackQueueUiController.undoLastRemoval()

    internal fun clearPlaybackQueueEntryRemovalUndo() =
        playbackQueueUiController.clearRemovalUndo()

    internal fun reorderPlaybackQueueEntry(
        queueId: String,
        entryId: String,
        toPlaybackOrder: Int
    ) = playbackQueueUiController.reorderEntry(queueId, entryId, toPlaybackOrder)

    val batchMetadataOperationState = metadataEdits.batchOperations.state

    private val listeningHistoryReconciliationController =
        ListeningHistoryReconciliationController(
            operations = DefaultListeningHistoryReconciliationOperations(
                database = appDatabase,
                currentSongs = { libraryController.uiState.value.songs }
            ),
            scope = viewModelScope
        )

    init {
        refreshOpenHistoryReconciliation =
            listeningHistoryReconciliationController::onExternalReconciliationMutation
    }

    val libraryUiState = libraryController.uiState

    /**
     * Changes with every stored album artwork or music file change; see [LibraryController.albumArtworkRevision].
     * Declared after [libraryController], whose construction it depends on.
     */
    internal val albumArtworkRevision: StateFlow<Int> = libraryController.albumArtworkRevision
    val playbackUiState = playbackController.uiState
    val playbackProgressUiState = playbackController.progressState
    val audioOutputUiState = playbackController.audioOutputState
    val sleepTimerUiState = sleepTimerController.uiState
    private val equalizerRuntimeState = audioOutputUiState
        .map { state -> state.equalizerRuntimeState }
        .stateIn(
            viewModelScope,
            SharingStarted.Eagerly,
            EqualizerRuntimeState()
        )
    private val equalizerUiController = EqualizerUiController(
        preferencesRepository = appPreferencesRepository,
        runtimeState = equalizerRuntimeState,
        scope = viewModelScope
    )
    internal val equalizerScreenState = equalizerUiController.state

    private val backupRepository = libraryController.createBackupRepository()
    // Created now, but touches online consent only after a restore has changed the library.
    private val onlineRestoreReset = OnlineRestoreReset.forApplication(appContext)

    init {
        viewModelScope.launch {
            appPreferencesRepository.state
                .filter { preferences -> preferences.isLoaded }
                .map { preferences -> preferences.replayGainMode }
                .distinctUntilChanged()
                .collectLatest(playbackController::setReplayGainMode)
        }
        playbackController.connect()
        metadataEdits.attach(shownLibrary)
        libraryController.loadSavedUserData()
    }

    internal fun useServiceQueueForWidgetLaunch() {
        playbackController.useServiceQueueForWidgetLaunch()
    }

    fun startSleepTimer(minutes: Int) {
        sleepTimerController.startTimer(minutes)
    }

    fun cancelSleepTimer() {
        sleepTimerController.cancelTimer()
    }

    fun setEqualizerEnabled(enabled: Boolean) {
        equalizerUiController.setEnabled(enabled)
    }

    fun setEqualizerMode(mode: EqualizerMode) {
        equalizerUiController.setMode(mode)
    }

    fun previewEqualizerBandGain(
        index: Int,
        gainDb: Double
    ) {
        equalizerUiController.previewBandGain(index, gainDb)
    }

    fun commitEqualizerBandGain(
        index: Int,
        gainDb: Double
    ) {
        equalizerUiController.commitBandGain(index, gainDb)
    }

    fun cancelEqualizerBandGainPreview(
        index: Int,
        gainDb: Double
    ) {
        equalizerUiController.cancelBandGainPreview(
            index,
            gainDb
        )
    }

    fun previewEqualizerPreamp(preampDb: Double) {
        equalizerUiController.previewPreamp(preampDb)
    }

    fun commitEqualizerPreamp(preampDb: Double) {
        equalizerUiController.commitPreamp(preampDb)
    }

    fun cancelEqualizerPreampPreview(preampDb: Double) {
        equalizerUiController.cancelPreampPreview(preampDb)
    }

    fun setEqualizerAutomaticHeadroomEnabled(
        enabled: Boolean
    ) {
        equalizerUiController
            .setAutomaticHeadroomEnabled(enabled)
    }

    fun setLimiterEnabled(enabled: Boolean) {
        equalizerUiController.setLimiterEnabled(enabled)
    }

    fun previewLimiterCeiling(ceilingDbfs: Double) {
        equalizerUiController.previewLimiterCeiling(ceilingDbfs)
    }

    fun commitLimiterCeiling(ceilingDbfs: Double) {
        equalizerUiController.commitLimiterCeiling(ceilingDbfs)
    }

    fun cancelLimiterCeilingPreview(ceilingDbfs: Double) {
        equalizerUiController
            .cancelLimiterCeilingPreview(ceilingDbfs)
    }

    fun resetLimiterMeters() {
        equalizerUiController.resetLimiterMeters()
    }

    fun applyBuiltInEqualizerPreset(index: Int) {
        equalizerUiController.applyBuiltInPreset(index)
    }

    fun applyUserEqualizerPreset(presetId: String) {
        equalizerUiController.applyUserPreset(presetId)
    }

    fun saveUserEqualizerPreset(name: String) {
        equalizerUiController.saveUserPreset(name)
    }

    fun renameUserEqualizerPreset(
        presetId: String,
        name: String
    ) {
        equalizerUiController.renameUserPreset(presetId, name)
    }

    fun deleteUserEqualizerPreset(presetId: String) {
        equalizerUiController.deleteUserPreset(presetId)
    }

    fun selectParametricFilter(filterId: String?) {
        equalizerUiController.selectParametricFilter(filterId)
    }

    fun addParametricFilter() {
        equalizerUiController.addParametricFilter()
    }

    fun previewParametricFilter(filter: ParametricFilter) {
        equalizerUiController.previewParametricFilter(filter)
    }

    fun commitParametricFilter(filter: ParametricFilter) {
        equalizerUiController.commitParametricFilter(filter)
    }

    fun cancelParametricFilterPreview(
        filter: ParametricFilter
    ) {
        equalizerUiController
            .cancelParametricFilterPreview(filter)
    }

    fun moveParametricFilter(
        filterId: String,
        destinationIndex: Int
    ) {
        equalizerUiController.moveParametricFilter(
            filterId,
            destinationIndex
        )
    }

    fun deleteParametricFilter(filterId: String) {
        equalizerUiController.deleteParametricFilter(filterId)
    }

    fun applyParametricFlatPreset() {
        equalizerUiController.applyParametricFlatPreset()
    }

    fun applyParametricUserPreset(presetId: String) {
        equalizerUiController.applyParametricUserPreset(presetId)
    }

    fun saveParametricUserPreset(name: String) {
        equalizerUiController.saveParametricUserPreset(name)
    }

    fun renameParametricUserPreset(
        presetId: String,
        name: String
    ) {
        equalizerUiController.renameParametricUserPreset(
            presetId,
            name
        )
    }

    fun deleteParametricUserPreset(presetId: String) {
        equalizerUiController.deleteParametricUserPreset(presetId)
    }

    fun resetEqualizerToFlat() {
        equalizerUiController.resetToFlat()
    }

    fun setEqualizerComparisonBypassed(bypassed: Boolean) {
        equalizerUiController.setComparisonBypassed(bypassed)
    }

    fun closeEqualizerScreen() {
        equalizerUiController.closeScreen()
    }

    internal fun openEqualizerImportPreview(
        text: String,
        sourceName: String?
    ) {
        equalizerUiController.openImportPreview(text, sourceName)
    }

    internal fun dismissEqualizerImportPreview() {
        equalizerUiController.dismissImportPreview()
    }

    internal fun updateEqualizerImportPreview(
        transform: (EqualizerImportPreviewState) ->
        EqualizerImportPreviewState
    ) {
        equalizerUiController.updateImportPreview(transform)
    }

    internal fun replaceWithImportedEqualizerProfile() {
        equalizerUiController.replaceWithImportedProfile()
    }

    internal fun saveImportedEqualizerProfile(apply: Boolean) {
        equalizerUiController.saveImportedProfile(apply)
    }

    fun loadSongs() {
        libraryController.loadSongs()
    }

    fun retryLibraryStartup() {
        libraryController.retryLibraryStartup()
    }

    fun onMediaAccessGranted() {
        if (libraryController.setMediaAccessGranted(true)) {
            libraryController.loadSongs()
        }
    }

    fun onMediaAccessRevoked() {
        libraryController.setMediaAccessGranted(false)
    }

    fun refreshArtwork() {
        libraryController.refreshArtwork()
    }

    fun setFolderArtworkTreeUri(uri: Uri?) {
        libraryController.setFolderArtworkTreeUri(uri)
    }

    fun refreshFolderArtwork() {
        libraryController.refreshFolderArtwork()
    }

    fun scanLibrary() {
        libraryController.scanLibrary()
    }

    fun savePlayerState() {
        playbackController.savePlayerState()
    }

    fun playSelectedSong(
        song: Song,
        playbackContext: List<Song>
    ) {
        playbackController.playSelectedSong(
            song = song,
            playbackContext = playbackContext
        )
    }

    fun playSongsFromContext(
        playbackContext: List<Song>,
        shuffleMode: PlaybackShuffleMode
    ) {
        playbackController.playSongsFromContext(
            playbackContext = playbackContext,
            shuffleMode = shuffleMode
        )
    }

    fun togglePlayPause() {
        playbackController.togglePlayPause()
    }

    fun skipToPrevious() {
        playbackController.skipToPrevious()
    }

    fun skipToNext() {
        playbackController.skipToNext()
    }

    fun seekTo(position: Int) {
        playbackController.seekTo(position)
        lyricsPlaybackController.onSeek(position.toLong())
    }

    fun setLyricsVisible(visible: Boolean) {
        lyricsPlaybackController.setVisible(visible)
    }

    fun suspendLyricsAutoFollow() {
        lyricsPlaybackController.suspendAutoFollow()
    }

    fun returnLyricsToCurrentLine() {
        lyricsPlaybackController.returnToCurrentLine()
    }

    fun rescanLyrics() {
        lyricsPlaybackController.rescan()
    }

    fun toggleShuffle() {
        playbackController.toggleShuffle()
    }

    fun cycleRepeatMode() {
        playbackController.cycleRepeatMode()
    }

    fun addSongToQueue(song: Song) {
        playbackController.addSongToQueue(song)
    }

    fun addSongToPlayNext(song: Song) {
        playbackController.addSongToPlayNext(song)
    }

    fun removeFirstMatchingSongFromQueue(song: Song) {
        playbackController.removeFirstMatchingSongFromQueue(song)
    }

    fun removeLastMatchingSongFromQueue(song: Song) {
        playbackController.removeLastMatchingSongFromQueue(song)
    }

    fun removeSongFromQueue(index: Int) {
        playbackController.removeSongFromQueue(index)
    }

    fun moveQueuedSongUp(index: Int) {
        playbackController.moveQueuedSongUp(index)
    }

    fun moveQueuedSongDown(index: Int) {
        playbackController.moveQueuedSongDown(index)
    }

    fun clearQueue() {
        playbackController.clearQueue()
    }

    fun addSongsToPlayNext(songs: List<Song>) {
        playbackController.addSongsToPlayNext(songs)
    }

    fun addSongsToQueue(songs: List<Song>) {
        playbackController.addSongsToQueue(songs)
    }

    fun removeFirstMatchingSongsFromQueue(songs: List<Song>) {
        playbackController.removeFirstMatchingSongsFromQueue(songs)
    }

    fun removeLastMatchingSongsFromQueue(songs: List<Song>) {
        playbackController.removeLastMatchingSongsFromQueue(songs)
    }

    fun toggleLibraryFolder(folderPath: String) {
        libraryController.toggleLibraryFolder(folderPath)
    }

    fun selectAllLibraryFolders() {
        libraryController.selectAllLibraryFolders()
    }

    fun clearSelectedLibraryFolders() {
        libraryController.clearSelectedLibraryFolders()
    }

    fun toggleInitialLibraryFolder(folderPath: String) {
        libraryController.toggleInitialLibraryFolder(folderPath)
    }

    fun clearInitialLibraryFolders() {
        libraryController.clearInitialLibraryFolders()
    }

    fun confirmInitialLibraryFolderSelection() {
        libraryController.confirmInitialLibraryFolderSelection()
    }

    fun toggleFavorite(song: Song) {
        libraryController.toggleFavorite(song)
    }

    fun applyFavoriteBatch(songs: List<Song>) = libraryController.applyFavoriteBatch(songs)

    fun enterLibrarySelection(entity: LibrarySelectionEntity, key: String) =
        librarySelectionController.enter(entity, key)

    fun toggleLibrarySelection(entity: LibrarySelectionEntity, key: String) =
        librarySelectionController.toggle(entity, key)

    fun selectDisplayedLibraryItems(entity: LibrarySelectionEntity, keys: Collection<String>) =
        librarySelectionController.selectDisplayed(entity, keys)

    fun reconcileLibrarySelection(entity: LibrarySelectionEntity, validKeys: Set<String>) =
        librarySelectionController.reconcile(entity, validKeys)

    fun clearLibrarySelection() = librarySelectionController.clear()

    fun createPlaylist(playlistName: String, folderId: Long? = null) {
        libraryController.createPlaylist(playlistName, folderId)
    }

    fun previewSmartPlaylist(
        draft: SmartPlaylistDraft,
        onComplete: (Result<SmartPlaylistResolution>) -> Unit
    ) = libraryController.previewSmartPlaylist(draft, onComplete)

    fun createSmartPlaylist(
        name: String,
        draft: SmartPlaylistDraft,
        folderId: Long?,
        template: SmartPlaylistTemplate?,
        onComplete: (Result<SmartPlaylistDefinition>) -> Unit
    ) = libraryController.createSmartPlaylist(name, draft, folderId, template, onComplete)

    fun updateSmartPlaylist(
        playlistId: Long,
        draft: SmartPlaylistDraft,
        onComplete: (Result<SmartPlaylistDefinition>) -> Unit
    ) = libraryController.updateSmartPlaylist(playlistId, draft, onComplete)

    fun loadSmartPlaylistData(
        playlistId: Long,
        onComplete: (Result<SmartPlaylistUiData>) -> Unit
    ) = libraryController.loadSmartPlaylistData(playlistId, onComplete)

    fun refreshGeneratedPlaylist(
        playlistId: Long,
        onComplete: (Result<SmartPlaylistResolution>) -> Unit
    ) = libraryController.refreshGeneratedPlaylist(playlistId, onComplete)

    fun resolveSmartPlaylist(
        playlistId: Long,
        onComplete: (Result<SmartPlaylistResolution>) -> Unit
    ) = libraryController.resolveSmartPlaylist(playlistId, onComplete)

    fun createPlaylistWithSongs(
        playlistName: String,
        initialSongs: List<Song>,
        folderId: Long? = null,
        onComplete: (Result<Playlist>) -> Unit = {}
    ) {
        libraryController.createPlaylistWithSongs(playlistName, initialSongs, folderId, onComplete)
    }

    fun createPlaylistFolder(name: String) {
        libraryController.createPlaylistFolder(name)
    }

    fun renamePlaylistFolder(folder: PlaylistFolder, newName: String) {
        libraryController.renamePlaylistFolder(folder, newName)
    }

    fun deletePlaylistFolder(folder: PlaylistFolder) {
        libraryController.deletePlaylistFolder(folder)
    }

    fun movePlaylistToFolder(playlist: Playlist, folderId: Long?) {
        libraryController.movePlaylistToFolder(playlist, folderId)
    }

    fun renamePlaylist(
        playlist: Playlist,
        newName: String
    ) {
        libraryController.renamePlaylist(
            playlist = playlist,
            newName = newName
        )
    }

    fun deletePlaylist(playlist: Playlist) {
        libraryController.deletePlaylist(playlist)
    }

    fun changePlaylistArtwork(
        playlist: Playlist,
        source: Uri,
        onComplete: (Result<Unit>) -> Unit = {}
    ) {
        libraryController.changePlaylistArtwork(playlist, source, onComplete)
    }

    fun resetPlaylistArtwork(
        playlist: Playlist,
        onComplete: (Result<Unit>) -> Unit = {}
    ) {
        libraryController.resetPlaylistArtwork(playlist, onComplete)
    }

    fun changeArtistPicture(
        identity: ArtistIdentity,
        source: Uri,
        onComplete: (Result<Unit>) -> Unit = {}
    ) = libraryController.changeArtistPicture(identity, source, onComplete)

    fun removeArtistPicture(
        identity: ArtistIdentity,
        onComplete: (Result<Unit>) -> Unit = {}
    ) = libraryController.removeArtistPicture(identity, onComplete)

    fun loadSelectedPlaylist(playlist: Playlist) {
        libraryController.loadSelectedPlaylist(playlist)
    }

    fun clearSelectedPlaylist() {
        libraryController.clearSelectedPlaylist()
    }

    fun preparePlaylistExport(
        playlist: Playlist,
        onPrepared: (Result<PreparedPlaylistExport>) -> Unit
    ) {
        libraryController.preparePlaylistExport(
            playlist = playlist,
            onPrepared = onPrepared
        )
    }

    fun exportM3uPlaylist(
        uri: Uri,
        songs: List<Song>,
        onExported: (Result<M3uExportResult>) -> Unit
    ) {
        libraryController.exportM3uPlaylist(
            uri = uri,
            songs = songs,
            onExported = onExported
        )
    }

    fun importM3uPlaylist(
        uri: Uri,
        onImported: (Result<PlaylistImportResult>) -> Unit
    ) {
        libraryController.importM3uPlaylist(
            uri = uri,
            onImported = onImported
        )
    }

    fun exportBackup(
        uri: Uri,
        onExported: (Result<BackupExportResult>) -> Unit
    ) {
        viewModelScope.launch {
            onExported(
                runCatching {
                    backupRepository.writeBackupToUri(uri)
                }
            )
        }
    }

    fun readBackupFromUri(
        uri: Uri,
        onRead: (Result<AppBackup>) -> Unit
    ) {
        viewModelScope.launch {
            onRead(
                runCatching {
                    backupRepository.readBackupFromUri(uri)
                }
            )
        }
    }

    fun summarizeBackupRestore(backup: AppBackup): BackupRestoreSummary {
        return backupRepository.summarizeRestore(backup)
    }

    fun restoreBackup(
        backup: AppBackup,
        onRestored: (BackupRestoreCompletion) -> Unit
    ) {
        viewModelScope.launch {
            var databaseCommitted = false
            val result = runCatching {
                playbackController.beginBackupRestore()
                var boundaryFinished = false
                var restoreFailure: Throwable? = null
                try {
                    // Read on the library's own thread; null (nothing matched, all kept dormant)
                    // when it is not known or cannot be read.
                    val albumArtworkLibrary = try {
                        libraryController.albumArtworkLibraryForRestore()
                    } catch (cancelled: CancellationException) {
                        throw cancelled
                    } catch (failure: Exception) {
                        Log.w(BACKUP_RESTORE_LOG_TAG, "Library unavailable for album artwork matching", failure)
                        null
                    }
                    val restoreResult = backupRepository.restoreBackup(
                        backup = backup,
                        albumArtworkLibrary = { albumArtworkLibrary }
                    ) {
                        databaseCommitted = true
                    }
                    // Restart observation if an earlier storage read failed. The restored catalog is already committed.
                    defaultPlayerPresetAuthority.retry()
                    playbackController.finishBackupRestore(databaseCommitted = true)
                    boundaryFinished = true
                    libraryController.refreshAfterBackupRestore()
                    restoreResult
                } catch (failure: Throwable) {
                    restoreFailure = failure
                    throw failure
                } finally {
                    if (!boundaryFinished) {
                        withContext(NonCancellable) {
                            try {
                                playbackController.finishBackupRestore(databaseCommitted)
                            } catch (cleanupFailure: Throwable) {
                                val originalFailure = restoreFailure
                                if (originalFailure == null) throw cleanupFailure
                                originalFailure.addSuppressed(cleanupFailure)
                            }
                        }
                    }
                }
            }
            result.exceptionOrNull()?.let { failure ->
                Log.e(BACKUP_RESTORE_LOG_TAG, "Backup restore failed", failure)
            }
            if (databaseCommitted) {
                lyricsRepository.invalidate()
            }
            // Any restore that changed the library, including one that failed or was cancelled
            // after its database commit, withdraws online consent. Nothing changed otherwise.
            // Restored lyrics replace whatever an open lyrics search compared or would save against.
            if (databaseCommitted) onlineLyricsSearch.close()
            // Restored artist pictures replace whatever an open picture search would replace.
            if (databaseCommitted) onlineArtistPictureSearch.close()
            // Restored album artwork replaces whatever an open artwork search reviewed.
            if (databaseCommitted) onlineAlbumArtworkSearch.close()
            // A restore withdraws the consent an open metadata search was made under.
            if (databaseCommitted) onlineMetadataSearch.leave()
            if (databaseCommitted) onlineMetadataBatch.leave()
            val onlineReset = if (databaseCommitted) onlineRestoreReset.reset() else null
            if (onlineReset == OnlineRestoreResetOutcome.NOT_SAVED) {
                Log.w(BACKUP_RESTORE_LOG_TAG, "Online features were turned off, but that could not be saved")
            }
            onRestored(
                BackupRestoreCompletion(
                    result = result,
                    onlineAccessResetNotSaved = onlineReset == OnlineRestoreResetOutcome.NOT_SAVED
                )
            )
        }
    }

    fun removePlaylistSong(playlistSong: PlaylistSong) {
        libraryController.removePlaylistSong(playlistSong)
    }

    fun reorderPlaylistSongs(
        playlistId: Long,
        change: PlaylistOrderChange,
        onFailure: (Int) -> Unit
    ) {
        libraryController.reorderPlaylistSongs(
            playlistId = playlistId,
            change = change,
            onFailure = onFailure
        )
    }

    fun preparePlaylistQueueSongs(
        playlist: Playlist,
        onPrepared: (Result<List<Song>>) -> Unit
    ) {
        libraryController.preparePlaylistQueueSongs(
            playlist = playlist,
            onPrepared = onPrepared
        )
    }

    override fun onCleared() {
        metadataEdits.detach(shownLibrary)
        listeningAnalyticsController.release()
        equalizerUiController.release()
        playbackController.release()
        sleepTimerController.release()
        super.onCleared()
    }
}
