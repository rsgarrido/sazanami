package io.github.rsgarrido.sazanami.player

import android.app.PendingIntent
import android.media.AudioDeviceCallback
import android.media.AudioDeviceInfo
import android.media.AudioManager
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.util.Log
import androidx.annotation.OptIn
import android.content.Intent
import androidx.media3.common.AudioAttributes
import androidx.media3.common.C
import androidx.media3.common.DeviceInfo
import androidx.media3.common.Format
import androidx.media3.common.MediaItem
import androidx.media3.common.MediaMetadata
import androidx.media3.common.Player
import androidx.media3.common.PlaybackException
import androidx.media3.common.Timeline
import androidx.media3.common.util.UnstableApi
import androidx.media3.extractor.DefaultExtractorsFactory
import androidx.media3.extractor.ts.AdtsExtractor
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.DecoderReuseEvaluation
import androidx.media3.exoplayer.analytics.AnalyticsListener
import androidx.media3.session.CommandButton
import androidx.media3.session.LibraryResult
import androidx.media3.session.SessionError
import androidx.media3.session.MediaConstants
import androidx.media3.session.MediaLibraryService
import androidx.media3.session.MediaSession
import androidx.media3.session.SessionCommand
import androidx.media3.session.SessionResult
import io.github.rsgarrido.sazanami.MainActivity
import io.github.rsgarrido.sazanami.R
import io.github.rsgarrido.sazanami.localization.AppLocalePresentationRefresh
import io.github.rsgarrido.sazanami.localization.appLanguageContext
import io.github.rsgarrido.sazanami.data.UNKNOWN_ARTIST_IDENTITY
import io.github.rsgarrido.sazanami.data.LibraryCacheRepository
import io.github.rsgarrido.sazanami.data.ListeningEventRepository
import io.github.rsgarrido.sazanami.data.ListeningNativeTrackResolver
import io.github.rsgarrido.sazanami.data.PlaybackQueueRepository
import io.github.rsgarrido.sazanami.data.Song
import io.github.rsgarrido.sazanami.data.local.DatabaseProvider
import io.github.rsgarrido.sazanami.data.membershipKey
import io.github.rsgarrido.sazanami.data.preferences.AppPreferencesRepository
import io.github.rsgarrido.sazanami.localonly.LocalMediaItemPolicy
import io.github.rsgarrido.sazanami.localonly.localOnlyMediaSourceFactory
import io.github.rsgarrido.sazanami.localonly.localOnlySessionBitmapLoader
import io.github.rsgarrido.sazanami.performance.PerformanceTraceNames
import io.github.rsgarrido.sazanami.performance.tracePerformance
import io.github.rsgarrido.sazanami.player.audio.AdvancedAudioRuntimeBridge
import io.github.rsgarrido.sazanami.player.audio.AudioOffloadPreference
import io.github.rsgarrido.sazanami.player.audio.AudioRouteCategory
import io.github.rsgarrido.sazanami.player.audio.mapAudioRoute
import io.github.rsgarrido.sazanami.player.audio.mapAudioSourceFormat
import io.github.rsgarrido.sazanami.player.audio.withAudioOffloadPreference
import io.github.rsgarrido.sazanami.player.equalizer.AudioProcessingPolicy
import io.github.rsgarrido.sazanami.player.equalizer.CrossfadeOffloadPolicy
import io.github.rsgarrido.sazanami.player.equalizer.EqualizerAudioProcessor
import io.github.rsgarrido.sazanami.player.equalizer.EqualizerDspRuntime
import io.github.rsgarrido.sazanami.player.equalizer.EqualizerRenderersFactory
import io.github.rsgarrido.sazanami.player.equalizer.EqualizerRuntimeBridge
import io.github.rsgarrido.sazanami.player.equalizer.activeAutomaticHeadroomEnabled
import io.github.rsgarrido.sazanami.player.equalizer.toDspConfiguration
import io.github.rsgarrido.sazanami.player.equalizer.limiter.LimiterConfiguration
import io.github.rsgarrido.sazanami.player.spectrum.SpectrumAnalyzerRuntime
import io.github.rsgarrido.sazanami.player.spectrum.SpectrumAnalyzerRuntimeBridge
import io.github.rsgarrido.sazanami.player.usb.UsbAudioController
import io.github.rsgarrido.sazanami.widget.NowPlayingWidgetPublisher
import io.github.rsgarrido.sazanami.widget.WIDGET_POLICY_CONTROLLER_HINT
import io.github.rsgarrido.sazanami.widget.WidgetPolicyCommand
import com.google.common.collect.ImmutableList
import com.google.common.util.concurrent.Futures
import com.google.common.util.concurrent.ListenableFuture
import com.google.common.util.concurrent.SettableFuture
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.filter
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

@OptIn(UnstableApi::class)
class PlaybackService : MediaLibraryService() {

    private var mediaSession: MediaLibrarySession? = null
    private val normalControllerCommands=mutableMapOf<MediaSession.ControllerInfo,Pair<androidx.media3.session.SessionCommands,Player.Commands>>()
    private var usbAudioController: UsbAudioController? = null
    private lateinit var physicalPlayers: DualPlayerPlaybackCoordinator
    private lateinit var fragmentedMp4ExtractorsFactory: FragmentedMp4SeekExtractorsFactory
    private val player: ExoPlayer
        get() = physicalPlayers.logicalPhysicalPlayer
    private lateinit var sessionPlayer: ExperimentalUsbPlaybackPlayer
    private lateinit var normalSessionPlayer: SmoothPlaybackPlayer
    private var lastAudioRuntime: PlaybackAudioRuntimePreferences?=null
    private var directFocusRequest: android.media.AudioFocusRequest?=null
    private var shutdownJob: Job?=null
    private val previousDirectTeardown=DirectPlaybackTeardown.latest
    private lateinit var playerStateStorage: PlayerStateStorage
    private lateinit var listeningAdapter: PlaybackServiceListeningAdapter
    private lateinit var directListeningBinding: DirectPlaybackListeningBinding
    private lateinit var playbackQueueCoordinator: PlaybackQueueCoordinator
    private var nowPlayingWidgetPublisher: NowPlayingWidgetPublisher? = null
    private val playbackPolicyMutex = Mutex()
    private var playbackQueueRestorationComplete = false
    private var playbackQueueRestorationJob: Job? = null
    private val serviceScope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val spectrumAnalyzerRuntime = SpectrumAnalyzerRuntime()
    private lateinit var appPreferencesRepository: AppPreferencesRepository
    private lateinit var androidAutoCatalogRepository: AndroidAutoCatalogRepository
    @Volatile
    private var androidAutoCatalogSnapshot: AndroidAutoCatalogSnapshot = AndroidAutoCatalogSnapshot.EMPTY
    private var servicePlaybackContextSongs: List<Song> = emptyList()
    private var artworkJob: Job? = null
    private val autoSubscriptions = java.util.concurrent.ConcurrentHashMap.newKeySet<String>()
    private val autoShell by lazy { buildBrowseTree(AndroidAutoCatalogSnapshot.EMPTY) }
    private lateinit var audioManager: AudioManager
    private var isRemotePlayback = false
    private var activeServiceBinding: ActiveServiceBinding? = null
    private val checkpointHandler = Handler(Looper.getMainLooper())
    private val checkpointRunnable = object : Runnable {
        override fun run() {
            saveServicePlaybackState()
            if (::sessionPlayer.isInitialized && sessionPlayer.isPlaying) {
                checkpointHandler.postDelayed(
                    this,
                    PlaybackStateCheckpointPolicy.DEFAULT_INTERVAL_MILLIS
                )
            }
        }
    }
    private val activePlayerIntegration = object : ActivePlayerIntegration {
        override fun unbind(pipeline: PhysicalPlayerPipeline) {
            unbindActivePipeline(pipeline)
        }

        override fun bind(
            pipeline: PhysicalPlayerPipeline,
            transition: AuthoritativeRoleTransition?
        ) {
            bindActivePipeline(pipeline, transition)
        }

        override fun onCrossfadeIncomingAudible(incomingMediaItem: MediaItem) {
            listeningAdapter.onCrossfadeIncomingAudible(incomingMediaItem)
        }

        override fun onCrossfadeLogicalHandoff(incomingMediaItem: MediaItem) {
            listeningAdapter.onCrossfadeLogicalHandoff(incomingMediaItem)
        }

        override fun onCrossfadeCompleted(outgoingMediaItem: MediaItem?) {
            listeningAdapter.onCrossfadeCompleted(outgoingMediaItem)
        }

        override fun onCrossfadeCancelled(
            outgoingMediaItem: MediaItem?,
            incomingMediaItem: MediaItem,
            survivingMediaItem: MediaItem?
        ) {
            listeningAdapter.onCrossfadeCancelled(
                outgoingItem = outgoingMediaItem,
                incomingItem = incomingMediaItem,
                survivingItem = survivingMediaItem
            )
        }
    }

    /** All authoritative service callbacks are identity-gated to one physical role. */
    private inner class ActiveServiceBinding(
        val pipeline: PhysicalPlayerPipeline
    ) {
        private var released = false

        private fun isAuthoritative(): Boolean =
            !released &&
                    (!::directListeningBinding.isInitialized || !directListeningBinding.isActive) &&
                    ::physicalPlayers.isInitialized &&
                    physicalPlayers.isActive(pipeline.player)

        private val playerListener = object : Player.Listener {
            override fun onMediaItemTransition(mediaItem: MediaItem?, reason: Int) {
                if (!isAuthoritative()) return
                pipeline.spectrumPcmObserver?.onDiscontinuity()
                saveServicePlaybackState()
                AdvancedAudioRuntimeBridge.updateSourceFormat(null)
                val mappedReason = when (reason) {
                    Player.MEDIA_ITEM_TRANSITION_REASON_REPEAT ->
                        ListeningMediaTransitionReason.REPEAT
                    Player.MEDIA_ITEM_TRANSITION_REASON_AUTO ->
                        ListeningMediaTransitionReason.AUTOMATIC
                    Player.MEDIA_ITEM_TRANSITION_REASON_SEEK ->
                        ListeningMediaTransitionReason.SEEK
                    Player.MEDIA_ITEM_TRANSITION_REASON_PLAYLIST_CHANGED ->
                        ListeningMediaTransitionReason.PLAYLIST_CHANGED
                    else -> return
                }
                listeningAdapter.onMediaItemTransition(
                    mediaItem,
                    mappedReason,
                    pipeline.player.isPlaying
                )
            }

            override fun onTimelineChanged(timeline: Timeline, reason: Int) {
                if (isAuthoritative()) saveServicePlaybackState()
            }

            override fun onIsPlayingChanged(isPlaying: Boolean) {
                if (!isAuthoritative()) return
                pipeline.spectrumPcmObserver?.setPlaybackActive(isPlaying)
                checkpointHandler.removeCallbacks(checkpointRunnable)
                if (isPlaying) {
                    checkpointHandler.postDelayed(
                        checkpointRunnable,
                        PlaybackStateCheckpointPolicy.DEFAULT_INTERVAL_MILLIS
                    )
                } else {
                    saveServicePlaybackState()
                }
                listeningAdapter.onIsPlayingChanged(
                    pipeline.player.currentMediaItem,
                    isPlaying
                )
            }

            override fun onPositionDiscontinuity(
                oldPosition: Player.PositionInfo,
                newPosition: Player.PositionInfo,
                reason: Int
            ) {
                if (!isAuthoritative()) return
                pipeline.spectrumPcmObserver?.onDiscontinuity()
                if (reason == Player.DISCONTINUITY_REASON_SEEK) {
                    saveServicePlaybackState()
                }
                val isWithinSameItem =
                    oldPosition.mediaItemIndex == newPosition.mediaItemIndex
                val isSeek = reason == Player.DISCONTINUITY_REASON_SEEK ||
                        reason == Player.DISCONTINUITY_REASON_SEEK_ADJUSTMENT
                if (isWithinSameItem && isSeek) {
                    listeningAdapter.onPositionDiscontinuity(
                        pipeline.player.currentMediaItem
                    )
                }
            }

            override fun onRepeatModeChanged(repeatMode: Int) {
                if (isAuthoritative()) saveServicePlaybackState()
            }

            override fun onPlaybackStateChanged(playbackState: Int) {
                if (!isAuthoritative()) return
                when (playbackState) {
                    Player.STATE_ENDED -> {
                        pipeline.spectrumPcmObserver?.setPlaybackActive(false)
                        listeningAdapter.onNaturalEnd(pipeline.player.currentMediaItem)
                    }
                    Player.STATE_IDLE -> {
                        pipeline.spectrumPcmObserver?.setPlaybackActive(false)
                        listeningAdapter.onStopped()
                    }
                }
            }

            override fun onPlayerError(error: PlaybackException) {
                if (isAuthoritative()) listeningAdapter.onError()
            }

            override fun onDeviceInfoChanged(deviceInfo: DeviceInfo) {
                if (!isAuthoritative()) return
                isRemotePlayback =
                    deviceInfo.playbackType == DeviceInfo.PLAYBACK_TYPE_REMOTE
                publishAudioRoute()
            }
        }

        private val analyticsListener = object : AnalyticsListener {
            override fun onAudioInputFormatChanged(
                eventTime: AnalyticsListener.EventTime,
                format: Format,
                decoderReuseEvaluation: DecoderReuseEvaluation?
            ) {
                if (!isAuthoritative()) return
                tracePerformance(PerformanceTraceNames.AUDIO_INPUT_FORMAT_CHANGED) {
                    AdvancedAudioRuntimeBridge.updateSourceFormat(
                        mapAudioSourceFormat(format)
                    )
                }
            }

            override fun onAudioSessionIdChanged(
                eventTime: AnalyticsListener.EventTime,
                audioSessionId: Int
            ) {
                if (isAuthoritative()) {
                    AdvancedAudioRuntimeBridge.updateAudioSessionId(
                        audioSessionId.takeIf { it > 0 }
                    )
                }
            }
        }

        private val offloadListener = object : ExoPlayer.AudioOffloadListener {
            override fun onOffloadedPlayback(isOffloadedPlayback: Boolean) {
                if (!isAuthoritative()) return
                pipeline.spectrumPcmObserver?.setPcmAvailable(!isOffloadedPlayback)
                tracePerformance(PerformanceTraceNames.AUDIO_OFFLOAD_STATE_CHANGED) {
                    AdvancedAudioRuntimeBridge.updateOffloadPlayback(
                        isOffloadedPlayback
                    )
                }
            }

            override fun onSleepingForOffloadChanged(isSleepingForOffload: Boolean) {
                if (!isAuthoritative()) return
                tracePerformance(PerformanceTraceNames.AUDIO_OFFLOAD_SLEEPING_CHANGED) {
                    AdvancedAudioRuntimeBridge.updateSleepingForOffload(
                        isSleepingForOffload
                    )
                }
            }
        }

        fun attach() {
            pipeline.player.addListener(playerListener)
            pipeline.player.addAnalyticsListener(analyticsListener)
            pipeline.player.addAudioOffloadListener(offloadListener)
        }

        fun release() {
            if (released) return
            released = true
            pipeline.player.removeListener(playerListener)
            pipeline.player.removeAnalyticsListener(analyticsListener)
            pipeline.player.removeAudioOffloadListener(offloadListener)
        }
    }

    private val audioDeviceCallback = object : AudioDeviceCallback() {
        override fun onAudioDevicesAdded(addedDevices: Array<out AudioDeviceInfo>?) {
            publishAudioRoute()
        }

        override fun onAudioDevicesRemoved(removedDevices: Array<out AudioDeviceInfo>?) {
            publishAudioRoute()
        }
    }

    private val libraryCallback = object : MediaLibrarySession.Callback {
        override fun onPlaybackResumption(
            mediaSession: MediaSession,
            controller: MediaSession.ControllerInfo,
            isForPlayback: Boolean
        ): ListenableFuture<MediaSession.MediaItemsWithStartPosition> = serviceFuture {
            Log.d(
                "PlaybackResumption",
                "requested forPlayback=$isForPlayback controller=${controller.packageName}"
            )
            // The service owns cold restoration. Waiting for that same coordinator also ensures
            // an external controller's live timeline wins over the saved Room snapshot.
            playbackQueueRestorationJob?.join()
            val count = sessionPlayer.mediaItemCount
            if (count == 0) {
                Log.d("PlaybackResumption", "no resumable active queue")
                MediaSession.MediaItemsWithStartPosition(emptyList(), C.INDEX_UNSET, C.TIME_UNSET)
            } else {
                val currentIndex = sessionPlayer.currentMediaItemIndex.coerceIn(0, count - 1)
                val positionMs = sessionPlayer.currentPosition.coerceAtLeast(0L)
                val items = if (isForPlayback) {
                    (0 until count).map(sessionPlayer::getMediaItemAt)
                } else {
                    listOf(sessionPlayer.getMediaItemAt(currentIndex))
                }
                Log.d(
                    "PlaybackResumption",
                    "resolved forPlayback=$isForPlayback queueSize=$count " +
                        "currentIndex=$currentIndex positionMs=$positionMs"
                )
                MediaSession.MediaItemsWithStartPosition(
                    items,
                    if (isForPlayback) currentIndex else 0,
                    positionMs
                )
            }
        }

        override fun onConnect(
            session: MediaSession,
            controller: MediaSession.ControllerInfo
        ): MediaSession.ConnectionResult {
            val result = super.onConnect(session, controller)
            if (!result.isAccepted) return result
            val commands = result.availableSessionCommands.buildUpon()
                .add(AUTO_TOGGLE_SHUFFLE_COMMAND)
                .add(AUTO_TOGGLE_REPEAT_ALL_COMMAND)
                .apply {
                    if (isWidgetPolicyController(controller)) {
                        WidgetPolicyCommand.entries.forEach { add(it.sessionCommand) }
                    }
                }
                .build()
            val isMediaNotificationController = session.isMediaNotificationController(controller)
            val isAutoCompanionController = session.isAutoCompanionController(controller)
            val playerCommands = AndroidAutoControllerCommandPolicy.playerCommands(
                availableCommands = result.availablePlayerCommands,
                isMediaNotificationController = isMediaNotificationController
            )
            AndroidAutoDiagnostics.log(
                "connect controller=${controller.diagnosticIdentity()} " +
                        "notification=$isMediaNotificationController auto=$isAutoCompanionController " +
                        "timeline=${playerCommands.contains(Player.COMMAND_GET_TIMELINE)}"
            )
            normalControllerCommands[controller]=commands to playerCommands
            return MediaSession.ConnectionResult.accept(
                if(IntegratedDirectPlaybackBridge.directSelected) commands.buildUpon().remove(AUTO_TOGGLE_SHUFFLE_COMMAND).remove(AUTO_TOGGLE_REPEAT_ALL_COMMAND).build() else commands,
                if(IntegratedDirectPlaybackBridge.directSelected) directControllerCommands(controller,playerCommands) else playerCommands
            )
        }

        override fun onDisconnected(session: MediaSession, controller: MediaSession.ControllerInfo) {
            normalControllerCommands.remove(controller)
            super.onDisconnected(session, controller)
        }

        @Suppress("DEPRECATION")
        override fun onPlayerCommandRequest(
            session: MediaSession,
            controller: MediaSession.ControllerInfo,
            playerCommand: Int
        ): Int {
            val result = super.onPlayerCommandRequest(session, controller, playerCommand)
            val isInternalSazanamiController =
                controller.packageName == packageName &&
                    controller.connectionHints.getBoolean(
                        SAZANAMI_INTERNAL_CONTROLLER_HINT,
                        false
                    )
            if (IntegratedDirectPlaybackBridge.directSelected && !allowsDirectCommand(playerCommand,isInternalSazanamiController))
                return SessionError.ERROR_NOT_SUPPORTED
            if (
                playerCommand == Player.COMMAND_SET_SHUFFLE_MODE &&
                result == SessionResult.RESULT_SUCCESS &&
                !isInternalSazanamiController
            ) {
                sessionPlayer.markNextShuffleModeCommandExternal()
            }
            return result
        }

        override fun onGetLibraryRoot(
            session: MediaLibrarySession,
            browser: MediaSession.ControllerInfo,
            params: LibraryParams?
        ): ListenableFuture<LibraryResult<MediaItem>> {
            val started = SystemClock.elapsedRealtime()
            val result = LibraryResult.ofItem(autoShell.toMediaItem(), params)
            AndroidAutoDiagnostics.log("root elapsedMs=${SystemClock.elapsedRealtime() - started}")
            return Futures.immediateFuture(result)
        }

        override fun onGetItem(
            session: MediaLibrarySession,
            browser: MediaSession.ControllerInfo,
            mediaId: String
        ): ListenableFuture<LibraryResult<MediaItem>> = serviceBackgroundFuture {
            val item = autoShell.findNode(mediaId)
                ?: buildBrowseTree(loadAndroidAutoCatalog()).findNode(mediaId)
            if (item != null) {
                LibraryResult.ofItem(item.withPreparedArtwork().toMediaItem(), null)
            } else {
                LibraryResult.ofError(SessionError.ERROR_BAD_VALUE)
            }
        }

        override fun onGetChildren(
            session: MediaLibrarySession,
            browser: MediaSession.ControllerInfo,
            parentId: String,
            page: Int,
            pageSize: Int,
            params: LibraryParams?
        ): ListenableFuture<LibraryResult<ImmutableList<MediaItem>>> = serviceBackgroundFuture {
            if (page < 0 || pageSize <= 0) return@serviceBackgroundFuture LibraryResult.ofError(SessionError.ERROR_BAD_VALUE)
            val started = SystemClock.elapsedRealtime()
            val children = (if (parentId == ROOT_ID) autoShell else buildBrowseTree(loadAndroidAutoCatalog()))
                .findNode(parentId)
                ?.children
                .orEmpty()
            val fromIndex = (page.toLong() * pageSize).coerceAtMost(children.size.toLong()).toInt()
            val toIndex = (fromIndex.toLong() + pageSize).coerceAtMost(children.size.toLong()).toInt()
            val items = children.subList(fromIndex, toIndex).map { it.withPreparedArtwork().toMediaItem() }
            AndroidAutoDiagnostics.log("children parent=$parentId elapsedMs=${SystemClock.elapsedRealtime() - started} count=${items.size}")
            LibraryResult.ofItemList(
                items,
                params
            )
        }

        override fun onSubscribe(
            session: MediaLibrarySession,
            browser: MediaSession.ControllerInfo,
            parentId: String,
            params: LibraryParams?
        ): ListenableFuture<LibraryResult<Void>> {
            autoSubscriptions.add(parentId)
            // Preserve Media3's parent validation and initial modern-browser notification.
            return super.onSubscribe(session, browser, parentId, params)
        }

        override fun onSearch(
            session: MediaLibrarySession,
            browser: MediaSession.ControllerInfo,
            query: String,
            params: LibraryParams?
        ): ListenableFuture<LibraryResult<Void>> = serviceBackgroundFuture {
            val catalog = loadAndroidAutoCatalog()
            val resultCount = AndroidAutoSearchResolver.searchSongs(query, catalog).size
            session.notifySearchResultChanged(browser, query, resultCount, params)
            LibraryResult.ofVoid(params)
        }

        override fun onGetSearchResult(
            session: MediaLibrarySession,
            browser: MediaSession.ControllerInfo,
            query: String,
            page: Int,
            pageSize: Int,
            params: LibraryParams?
        ): ListenableFuture<LibraryResult<ImmutableList<MediaItem>>> = serviceBackgroundFuture {
            if (page < 0 || pageSize <= 0) return@serviceBackgroundFuture LibraryResult.ofError(SessionError.ERROR_BAD_VALUE)
            val results = AndroidAutoSearchResolver.searchSongs(
                query = query,
                catalog = loadAndroidAutoCatalog()
            )
            val fromIndex = (page.toLong() * pageSize).coerceAtMost(results.size.toLong()).toInt()
            val toIndex = (fromIndex.toLong() + pageSize).coerceAtMost(results.size.toLong()).toInt()
            LibraryResult.ofItemList(
                results.subList(fromIndex, toIndex).map { song ->
                    val searchSong = if (song.displayArtworkUri != null) {
                        song
                    } else {
                        song.copy(albumArtUri = androidAutoCatalogRepository.artworkUriFor(song))
                    }
                    searchSong.toAndroidAutoSearchMediaItem(query)
                },
                params
            )
        }

        override fun onCustomCommand(
            session: MediaSession,
            controller: MediaSession.ControllerInfo,
            customCommand: SessionCommand,
            args: Bundle
        ): ListenableFuture<SessionResult> {
            val widgetCommand = WidgetPolicyCommand.entries.firstOrNull { it.action == customCommand.customAction }
            if (widgetCommand != null) {
                if (!isWidgetPolicyController(controller)) {
                    return Futures.immediateFuture(SessionResult(SessionError.ERROR_PERMISSION_DENIED))
                }
                return serviceFuture {
                    val applied = playbackPolicyMutex.withLock { applyWidgetPolicyCommand(widgetCommand) }
                    SessionResult(if (applied) SessionResult.RESULT_SUCCESS else SessionError.ERROR_NOT_SUPPORTED)
                }
            }
            if (IntegratedDirectPlaybackBridge.directSelected) return Futures.immediateFuture(SessionResult(SessionError.ERROR_NOT_SUPPORTED))
            return when (customCommand.customAction) {
                AUTO_TOGGLE_SHUFFLE_ACTION, AUTO_TOGGLE_REPEAT_ALL_ACTION -> serviceFuture {
                    playbackPolicyMutex.withLock {
                        if (sessionPlayer.isDirectSelected || sessionPlayer.directState.switching != null) {
                            return@withLock SessionResult(SessionError.ERROR_NOT_SUPPORTED)
                        }
                        if (customCommand.customAction == AUTO_TOGGLE_SHUFFLE_ACTION) toggleSessionShuffle()
                        else toggleAndroidAutoRepeatAll()
                        SessionResult(SessionResult.RESULT_SUCCESS)
                    }
                }
                else -> super.onCustomCommand(session, controller, customCommand, args)
            }
        }

        override fun onAddMediaItems(
            mediaSession: MediaSession,
            controller: MediaSession.ControllerInfo,
            mediaItems: List<MediaItem>
        ): ListenableFuture<List<MediaItem>> {
            rejectNonLocalMediaItems<List<MediaItem>>(controller, mediaItems)?.let { return it }
            // Re-validates the final items, including anything introduced by ID or search resolution.
            return LocalMediaItemPolicy.requireLocalResolved(resolveAddedMediaItems(controller, mediaItems))
        }

        private fun resolveAddedMediaItems(
            controller: MediaSession.ControllerInfo,
            mediaItems: List<MediaItem>
        ): ListenableFuture<List<MediaItem>> {
            if (mediaItems.all { it.localConfiguration != null }) return Futures.immediateFuture(mediaItems)
            val traceId = AndroidAutoDiagnostics.nextVoiceRequestId()
            AndroidAutoDiagnostics.voice(
                "voice[$traceId] path=onAddMediaItems controller=${controller.diagnosticIdentity()} " +
                        "items=${mediaItems.joinToString(" | ") { it.rawVoiceMetadataSummary() }}"
            )
            return serviceBackgroundFuture {
                val catalog = loadAndroidAutoCatalog()
                mediaItems.flatMap { item ->
                    if (item.localConfiguration != null) return@flatMap listOf(item)
                    val browse = resolveBrowseSelection(item.mediaId, catalog)
                    val songId = item.mediaId.substringAfterLast(':').toLongOrNull()
                    val selected = browse ?: songId?.let {
                        AndroidAutoSearchResolver.resolveSongSelection(it, catalog)
                    }
                    if (selected != null) return@flatMap listOf(selected.selectedSong.toPlayableMediaItem())
                    if (item.mediaId.isNotBlank() && item.requestMetadata.searchQuery == null) {
                        throw IllegalArgumentException("Unknown media ID")
                    }
                    AndroidAutoSearchResolver.resolvePlayback(item.toAndroidAutoSearchRequest(), catalog)
                        ?.songs?.map { it.toPlayableMediaItem() }
                        ?: throw IllegalArgumentException("No matching media found")
                }
            }
        }

        override fun onSetMediaItems(
            mediaSession: MediaSession,
            controller: MediaSession.ControllerInfo,
            mediaItems: List<MediaItem>,
            startIndex: Int,
            startPositionMs: Long
        ): ListenableFuture<MediaSession.MediaItemsWithStartPosition> {
            if(IntegratedDirectPlaybackBridge.directSelected && !(controller.packageName==packageName && controller.connectionHints.getBoolean(SAZANAMI_INTERNAL_CONTROLLER_HINT,false)))
                return Futures.immediateFailedFuture(IllegalStateException("DIRECT_EXTERNAL_PLAYBACK_UNSUPPORTED"))
            rejectNonLocalMediaItems<MediaSession.MediaItemsWithStartPosition>(controller, mediaItems)
                ?.let { return it }
            return LocalMediaItemPolicy.requireLocalResolvedWithStartPosition(
                resolveSetMediaItems(mediaSession, controller, mediaItems, startIndex, startPositionMs)
            )
        }

        private fun resolveSetMediaItems(
            mediaSession: MediaSession,
            controller: MediaSession.ControllerInfo,
            mediaItems: List<MediaItem>,
            startIndex: Int,
            startPositionMs: Long
        ): ListenableFuture<MediaSession.MediaItemsWithStartPosition> {
            if (mediaItems.all { it.localConfiguration != null }) {
                return super.onSetMediaItems(
                    mediaSession,
                    controller,
                    mediaItems,
                    startIndex,
                    startPositionMs
                )
            }
            val traceId = AndroidAutoDiagnostics.nextVoiceRequestId()
            AndroidAutoDiagnostics.voice(
                "voice[$traceId] path=onSetMediaItems controller=${controller.diagnosticIdentity()} " +
                        "requestedStartIndex=$startIndex requestedStartPositionMs=$startPositionMs " +
                        "items=${mediaItems.joinToString(" | ") { it.rawVoiceMetadataSummary() }}"
            )
            return serviceFuture {
                resolveAndroidAutoMediaItems(
                    mediaItems = mediaItems,
                    startIndex = startIndex,
                    startPositionMs = startPositionMs,
                    traceId = traceId
                )
            }
        }

    }

    override fun onCreate() {
        val serviceStarted = SystemClock.elapsedRealtime()
        super.onCreate()
        SpectrumAnalyzerRuntimeBridge.attach(spectrumAnalyzerRuntime)
        appPreferencesRepository = AppPreferencesRepository.getInstance(this)
        usbAudioController = UsbAudioController(this).also { it.start() }
        val audioAttributes = AudioAttributes.Builder()
            .setUsage(C.USAGE_MEDIA)
            .setContentType(C.AUDIO_CONTENT_TYPE_MUSIC)
            .build()
        fragmentedMp4ExtractorsFactory = FragmentedMp4SeekExtractorsFactory(
            this,
            DefaultExtractorsFactory().setAdtsExtractorFlags(
                AdtsExtractor.FLAG_ENABLE_CONSTANT_BITRATE_SEEKING
            )
        )

        physicalPlayers = createNormalCoordinator(audioAttributes)
        normalSessionPlayer = SmoothPlaybackPlayer(
            initialPhysicalPlayer = player,
            onBaselineVolumeChanged = physicalPlayers::updateActiveBaseline,
            onLogicalCommand = { event ->
                physicalPlayers.onLogicalCommand(event)
            },
            onExternalShuffleModeRequested = { enabled ->
                serviceFuture {
                    playbackPolicyMutex.withLock {
                        if (!sessionPlayer.isDirectSelected && sessionPlayer.directState.switching == null) {
                            setExternalSongShuffleEnabled(enabled)
                        }
                        Unit
                    }
                }
            }
        )
        sessionPlayer=ExperimentalUsbPlaybackPlayer(normalSessionPlayer,serviceScope,requireNotNull(usbAudioController),
            releaseNormal={
                playbackQueueRestorationJob?.cancel() // no cold prepare may compete with a selected direct route
                playbackQueueRestorationJob?.join()
                checkpointHandler.removeCallbacks(checkpointRunnable)
                physicalPlayers.releaseForDirect()
            },recreateNormal={
                physicalPlayers=createNormalCoordinator(audioAttributes)
                physicalPlayers.attachLogicalPlayer(normalSessionPlayer,activePlayerIntegration)
                bindActivePipeline(physicalPlayers.active,transition=null)
                lastAudioRuntime?.let { runtime -> physicalPlayers.updateCrossfadeConfiguration(runtime.crossfade);applyAudioProcessingPolicy(runtime,runtime.crossfade.enabled) }
                physicalPlayers.logicalPhysicalPlayer
            },acquireFocus=::acquireDirectFocus,releaseFocus=::releaseDirectFocus,
            predecessorReleased={ previousDirectTeardown==null || previousDirectTeardown.safe==true },
            selection=io.github.rsgarrido.sazanami.player.usb.UsbOutputSelectionCallbacks(
                experimentalOptIn={ appPreferencesRepository.isExperimentalUsbDirectAllowed }) { usbAudioController })
        IntegratedDirectPlaybackBridge.attach(sessionPlayer)
        serviceScope.launch {
            appPreferencesRepository.experimentalUsbDirectAccess.collect {
                usbAudioController?.experimentalAccessChanged()
                // The existing transition joins native work and restores Android paused.
                sessionPlayer.usbSelectionChanged()
            }
        }
        serviceScope.launch {
            io.github.rsgarrido.sazanami.player.usb.UsbAudioDiagnosticBridge.state.collect {
                sessionPlayer.usbSelectionChanged()
            }
        }
        physicalPlayers.attachLogicalPlayer(
            player = normalSessionPlayer,
            integration = activePlayerIntegration
        )
        audioManager = getSystemService(AudioManager::class.java)
        playerStateStorage = PlayerStateStorage(this)
        sessionPlayer.setLogicalShuffleModeEnabled(
            playerStateStorage.getShuffleMode().isEnabled
        )
        val database = DatabaseProvider.getDatabase(this)
        val catalogStarted = SystemClock.elapsedRealtime()
        androidAutoCatalogRepository = AndroidAutoCatalogRepository(
            context = this,
            database = database,
            preferencesRepository = appPreferencesRepository
        )
        AndroidAutoDiagnostics.log("catalogInit elapsedMs=${SystemClock.elapsedRealtime() - catalogStarted}")
        listeningAdapter = PlaybackServiceListeningAdapter(
            trackResolver = ListeningNativeTrackResolver(database),
            eventRepository = ListeningEventRepository(database.listeningEventDao())
        )
        directListeningBinding = DirectPlaybackListeningBinding(listeningAdapter)
        sessionPlayer.attachDirectListeningObserver(directListeningBinding)
        playbackQueueCoordinator = PlaybackQueueCoordinator(
            persistence = PlaybackQueueRepository(database).asPlaybackQueuePersistence(),
            trackAccess = RoomPlaybackQueueTrackAccess(
                database = database,
                // Cold queue restoration only needs cached tracks, not the browse catalog's
                // playlists, artwork preparation, or progressive metadata work.
                catalogSongs = {
                    val liveSongs = PlaybackLibraryBridge.songs
                    if (liveSongs.isNotEmpty()) liveSongs else withContext(Dispatchers.IO) {
                        LibraryCacheRepository(database.cachedSongDao()).getAllCachedSongs()
                    }
                }
            ),
            runtime = Media3PlaybackQueueRuntime(
                player = sessionPlayer,
                isLogicalShuffleEnabled = {
                    PlaybackLibraryBridge.currentShuffleEnabled()
                        ?: playerStateStorage.getShuffleMode().isEnabled
                },
                logicalBaseSongs = {
                    (if(sessionPlayer.isDirectSelected) servicePlaybackContextSongs else PlaybackLibraryBridge.currentPlaybackContextSongs())
                        .ifEmpty { servicePlaybackContextSongs }
                },
                beforeTimelineReplacement = {
                    PlaybackLibraryBridge.preparePersistentQueueSwitch()
                },
                onBaseSongsRestored = { songs, shuffleEnabled ->
                    servicePlaybackContextSongs = songs
                    // Direct uses Room checkpoints. Output restoration keeps the original Android preferences.
                    if(!sessionPlayer.isDirectSelected && sessionPlayer.directState.switching==null) playerStateStorage.saveServicePlaybackContext(
                        playbackContextSongIds = songs.map(Song::id),
                        shuffleMode = if (shuffleEnabled) {
                            PlaybackShuffleMode.SONGS
                        } else {
                            PlaybackShuffleMode.OFF
                        }
                    )
                    sessionPlayer.setLogicalShuffleModeEnabled(shuffleEnabled)
                    updateAndroidAutoMediaButtonPreferences(
                        shuffleEnabled = shuffleEnabled,
                        repeatMode = PlaybackLibraryBridge.currentRepeatMode()
                            ?: playerStateStorage.getRepeatMode()
                    )
                },
                queuedReferenceKeys = {
                    val byId=PlaybackLibraryBridge.songs.associateBy(Song::id)
                    playerStateStorage.getQueueSongIds().mapNotNull { byId[it]?.membershipKey() }
                }
            ),
            generatedQueueName = { number -> appLanguageContext().getString(R.string.queue_generated_name, number) },
            onActiveQueueChanged = PlaybackQueueRuntimeBridge::updateActiveQueueId
        )
        PlaybackQueueRuntimeBridge.register(playbackQueueCoordinator)
        PlaybackQueueRuntimeBridge.registerContextRequest(playbackQueueCoordinator) { songs,items,index,position,playing,baseIds,shuffle,repeat ->
            serviceScope.launch {
                val accepted=try { playbackQueueCoordinator.replacePlaybackContext(songs,items,index,position,playing,baseIds,shuffle,repeat) }
                    catch(cancelled: CancellationException) { throw cancelled }
                    catch(_: Exception) { false }
                if(!accepted)
                    sessionPlayer.rejectDirectCommand("Track selection")
            }
        }
        sessionPlayer.attachQueueOutputObserver(playbackQueueCoordinator)
        sessionPlayer.addListener(object : Player.Listener {
            override fun onIsPlayingChanged(isPlaying: Boolean) {
                if(!sessionPlayer.isDirectSelected) return
                checkpointHandler.removeCallbacks(checkpointRunnable)
                if(isPlaying) checkpointHandler.postDelayed(checkpointRunnable,PlaybackStateCheckpointPolicy.DEFAULT_INTERVAL_MILLIS)
                else saveServicePlaybackState()
            }
            override fun onMediaItemTransition(mediaItem: MediaItem?,reason: Int) {
                if(sessionPlayer.isDirectSelected) saveServicePlaybackState()
            }
        })
        playbackQueueRestorationJob = serviceScope.launch {
            try {
                if(previousDirectTeardown!=null && !previousDirectTeardown.awaitSafe()) return@launch
                sessionPlayer.predecessorCleanupCompleted()
                playbackQueueCoordinator.initialize()
                playbackQueueRestorationComplete = true
                nowPlayingWidgetPublisher?.onQueueRestorationCompleted()
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (error: Exception) {
                // A temporarily unavailable cached queue must not take down the browse service.
                AndroidAutoDiagnostics.log("queue restore unavailable type=${error.javaClass.simpleName}")
            }
        }
        bindActivePipeline(physicalPlayers.active, transition = null)
        audioManager.registerAudioDeviceCallback(audioDeviceCallback, checkpointHandler)
        applyAudioOffloadPreference(AudioOffloadPreference.DISABLED)
        AdvancedAudioRuntimeBridge.onPlayerConnected(AudioOffloadPreference.DISABLED)
        isRemotePlayback = player.deviceInfo.playbackType == DeviceInfo.PLAYBACK_TYPE_REMOTE
        publishAudioRoute()
        observePlaybackAudioPreferences()
        observeEqualizerPreferences()
        observeEqualizerRuntimeState()
        observeSmoothPlaybackPreference()

        val sessionActivity = PendingIntent.getActivity(
            this,
            0,
            Intent(this, MainActivity::class.java).apply {
                flags = Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP
            },
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        )

        val sessionStarted = SystemClock.elapsedRealtime()
        mediaSession = MediaLibrarySession.Builder(this, sessionPlayer, libraryCallback)
            .setSessionActivity(sessionActivity)
            // Notification, lock screen and Auto artwork: local URIs only.
            .setBitmapLoader(localOnlySessionBitmapLoader(this))
            .setMediaButtonPreferences(
                buildAndroidAutoMediaButtonPreferences(
                    shuffleEnabled = playerStateStorage.getShuffleMode().isEnabled,
                    repeatMode = playerStateStorage.getRepeatMode()
                )
            )
            .build()
        serviceScope.launch {
            var wasDirect = false
            IntegratedDirectPlaybackBridge.state
                .map { it.enabled to it.switching }
                .distinctUntilChanged()
                .collect { (enabled, _) ->
                    if (enabled != wasDirect) {
                        updateDirectControllerCommands(enabled)
                        if (enabled) mediaSession?.setMediaButtonPreferences(emptyList())
                        else updateAndroidAutoMediaButtonPreferences(
                            PlaybackLibraryBridge.currentShuffleEnabled() ?: playerStateStorage.getShuffleMode().isEnabled,
                            PlaybackLibraryBridge.currentRepeatMode() ?: playerStateStorage.getRepeatMode()
                        )
                    }
                    wasDirect = enabled
                    nowPlayingWidgetPublisher?.requestUpdate()
                }
        }
        nowPlayingWidgetPublisher = NowPlayingWidgetPublisher(
            context = this,
            player = sessionPlayer,
            scope = serviceScope,
            restorationComplete = playbackQueueRestorationComplete,
            canApplyPolicy = ::canApplyWidgetPolicy
        ).also(NowPlayingWidgetPublisher::attach)
        AndroidAutoDiagnostics.log("session elapsedMs=${SystemClock.elapsedRealtime() - sessionStarted}")
        sessionPlayer.addListener(AndroidAutoPlayerDiagnostics(sessionPlayer))
        sessionPlayer.addListener(object : Player.Listener {
            override fun onMediaItemTransition(mediaItem: MediaItem?, reason: Int) = refreshAutoArtwork()
            override fun onMediaMetadataChanged(mediaMetadata: MediaMetadata) = refreshAutoArtwork()
        })
        observeAndroidAutoCatalog()
        serviceScope.launch {
            AppLocalePresentationRefresh.changes.collectLatest {
                refreshLocalePresentation()
            }
        }
        PlaybackLibraryBridge.registerPlaybackPolicyListener { shuffleEnabled, repeatMode ->
            serviceScope.launch {
                sessionPlayer.setLogicalShuffleModeEnabled(shuffleEnabled)
                updateAndroidAutoMediaButtonPreferences(shuffleEnabled, repeatMode)
            }
        }
        AndroidAutoDiagnostics.log("service elapsedMs=${SystemClock.elapsedRealtime() - serviceStarted}")
    }

    override fun onGetSession(controllerInfo: MediaSession.ControllerInfo): MediaLibrarySession? {
        return mediaSession
    }

    override fun onDestroy() {
        val teardownLease=if(IntegratedDirectPlaybackBridge.directSelected) DirectPlaybackTeardown.begin() else null
        sessionPlayer.stopDirect()
        val awaitDirectListeningTerminal = directListeningBinding.isActive
        saveServicePlaybackState()
        IntegratedDirectPlaybackBridge.detach(sessionPlayer)
        checkpointHandler.removeCallbacks(checkpointRunnable)
        saveServicePlaybackState()
        activeServiceBinding?.release()
        activeServiceBinding = null
        if (!awaitDirectListeningTerminal) listeningAdapter.closeGracefully()
        audioManager.unregisterAudioDeviceCallback(audioDeviceCallback)
        PlaybackLibraryBridge.unregisterPlaybackPolicyListener()
        PlaybackQueueRuntimeBridge.unregister(playbackQueueCoordinator)
        androidAutoCatalogRepository.close()
        nowPlayingWidgetPublisher?.close()
        nowPlayingWidgetPublisher = null
        mediaSession?.release()
        mediaSession = null
        shutdownJob=serviceScope.launch(start=CoroutineStart.UNDISPATCHED) {
          withContext(NonCancellable) {
            var safe=false
            try {
                safe=sessionPlayer.shutdown()
            } catch(error: Exception) {
                safe=false
                AndroidAutoDiagnostics.log("Direct teardown unresolved type=${error.javaClass.simpleName}")
            } finally {
                try {
                    try { usbAudioController?.close() } finally { usbAudioController?.awaitIdle() }
                    usbAudioController=null
                } catch(error: Exception) {
                    safe=false
                    AndroidAutoDiagnostics.log("USB owner teardown unresolved type=${error.javaClass.simpleName}")
                }
                // Publish only the final joined outcome, even if the playback/service waiter was cancelled.
                teardownLease?.complete(safe)
                sessionPlayer.detachDirectListeningObserver()
                if (awaitDirectListeningTerminal) listeningAdapter.closeGracefully()
            }
            releaseDirectFocus()
            sessionPlayer.releaseTransitionResources()
            physicalPlayers.release()
            EqualizerRuntimeBridge.release()
            SpectrumAnalyzerRuntimeBridge.detach(spectrumAnalyzerRuntime)
            spectrumAnalyzerRuntime.close()
            AdvancedAudioRuntimeBridge.disconnect()
            serviceScope.cancel()
          }
        }
        super.onDestroy()
    }

    private fun createNormalCoordinator(audioAttributes: AudioAttributes): DualPlayerPlaybackCoordinator {
        val activePipeline = createPhysicalPlayerPipeline(
            role = PhysicalPlayerRole.ACTIVE,
            audioAttributes = audioAttributes
        )
        val standbyPipeline = try {
            createPhysicalPlayerPipeline(
                role = PhysicalPlayerRole.STANDBY,
                audioAttributes = audioAttributes
            )
        } catch (error: RuntimeException) {
            activePipeline.release()
            throw error
        }
        val coordinator = DualPlayerPlaybackCoordinator(
            initialActive = activePipeline,
            initialStandby = standbyPipeline,
            standbyBaselinePreparer = StandbyBaselinePreparer { mediaItem, result ->
                PlaybackLibraryBridge.prepareReplayGainBaseline(
                    mediaId = mediaItem.mediaId,
                    onPrepared = result
                )
            },
            crossfadeScheduler = HandlerCrossfadeScheduler(
                Handler(activePipeline.player.applicationLooper)
            ),
            initialCrossfadeConfiguration = CrossfadeRuntimeConfiguration.DISABLED
        )
        coordinator.start(serviceScope)
        return coordinator
    }
    private fun directControllerCommands(controller: MediaSession.ControllerInfo,base: Player.Commands): Player.Commands {
        val internal=controller.packageName==packageName && controller.connectionHints.getBoolean(SAZANAMI_INTERNAL_CONTROLLER_HINT,false)
        val builder=Player.Commands.Builder()
        for(i in 0 until base.size()) { val command=base.get(i);if(allowsDirectCommand(command,internal)) builder.add(command) }
        return builder.build()
    }
    private fun updateDirectControllerCommands(enabled: Boolean) {
        val session=mediaSession ?: return
        session.connectedControllers.forEach { controller -> normalControllerCommands[controller]?.let { (commands,playerCommands) ->
            session.setAvailableCommands(controller,
                if(enabled) commands.buildUpon().remove(AUTO_TOGGLE_SHUFFLE_COMMAND).remove(AUTO_TOGGLE_REPEAT_ALL_COMMAND).build() else commands,
                if(enabled) directControllerCommands(controller,playerCommands) else playerCommands)
        } }
    }

    private fun acquireDirectFocus(): Boolean {
        releaseDirectFocus()
        val request=android.media.AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN)
            .setAudioAttributes(android.media.AudioAttributes.Builder().setUsage(android.media.AudioAttributes.USAGE_MEDIA).setContentType(android.media.AudioAttributes.CONTENT_TYPE_MUSIC).build())
            .setWillPauseWhenDucked(true)
            .setOnAudioFocusChangeListener({ change -> if(change!=AudioManager.AUDIOFOCUS_GAIN) sessionPlayer.stopDirect() },checkpointHandler).build()
        directFocusRequest=request
        val granted=audioManager.requestAudioFocus(request)==AudioManager.AUDIOFOCUS_REQUEST_GRANTED
        if(!granted) releaseDirectFocus()
        return granted
    }
    private fun releaseDirectFocus() { directFocusRequest?.let(audioManager::abandonAudioFocusRequest);directFocusRequest=null }

    private fun observePlaybackAudioPreferences() {
        serviceScope.launch {
            combine(
                appPreferencesRepository.state
                    .filter { preferences -> preferences.isLoaded },
                EqualizerRuntimeBridge.state,
                SpectrumAnalyzerRuntimeBridge.hasActiveConsumers
            ) { preferences, equalizerState, spectrumConsumerActive ->
                PlaybackAudioRuntimePreferences(
                    userOffloadPreference = preferences.audioOffloadPreference,
                    requirements = AudioProcessingRequirements(
                        equalizerEffectivelyActive =
                            equalizerState.effectivelyActive &&
                                    !equalizerState.limiterEffectivelyActive,
                        limiterEffectivelyActive =
                            equalizerState.limiterRequestedEnabled ||
                                    equalizerState.limiterEffectivelyActive,
                        comparisonSessionActive =
                            equalizerState.comparisonSessionActive,
                        spectrumConsumerActive = spectrumConsumerActive
                    ),
                    crossfade = CrossfadeRuntimeConfiguration(
                        enabled = preferences.crossfadeEnabled,
                        durationMillis = preferences.crossfadeDurationMs.toLong(),
                        preserveAlbumTransitions =
                            preferences.preserveAlbumTransitions
                    ).normalized()
                )
            }
                .distinctUntilChanged()
                .collectLatest { runtime ->
                    lastAudioRuntime=runtime
                    CrossfadeTrace.log(
                        "PREFERENCES enabled=${runtime.crossfade.enabled} " +
                                "durationMs=${runtime.crossfade.durationMillis} " +
                                "preserveAlbumTransitions=" +
                                runtime.crossfade.preserveAlbumTransitions
                    )
                    if (runtime.crossfade.enabled) {
                        // Decode both pipelines before overlap can become eligible.
                        applyAudioProcessingPolicy(runtime, crossfadeEnabled = true)
                        physicalPlayers.updateCrossfadeConfiguration(runtime.crossfade)
                    } else {
                        // Collapse an active overlap before restoring normal offload policy.
                        physicalPlayers.updateCrossfadeConfiguration(runtime.crossfade)
                        applyAudioProcessingPolicy(runtime, crossfadeEnabled = false)
                    }
                }
        }
    }

    private fun observeSmoothPlaybackPreference() {
        serviceScope.launch {
            appPreferencesRepository.state
                .filter { preferences -> preferences.isLoaded }
                .map { preferences -> preferences.smoothPlayPauseEnabled }
                .distinctUntilChanged()
                .collectLatest(sessionPlayer::setSmoothPlaybackEnabled)
        }
    }

    private fun observeEqualizerRuntimeState() {
        serviceScope.launch {
            EqualizerRuntimeBridge.state
                .collectLatest(
                    AdvancedAudioRuntimeBridge::updateEqualizerRuntimeState
                )
        }
    }

    private fun observeEqualizerPreferences() {
        serviceScope.launch {
            appPreferencesRepository.state
                .filter { preferences -> preferences.isLoaded }
                .map { preferences ->
                    preferences.equalizerPreferences
                }
                .distinctUntilChanged()
                .collectLatest { equalizerPreferences ->
                    EqualizerRuntimeBridge.requestConfiguration(
                        configuration =
                            equalizerPreferences
                                .toDspConfiguration(),
                        automaticHeadroomEnabled =
                            equalizerPreferences
                                .activeAutomaticHeadroomEnabled,
                        mode = equalizerPreferences.mode,
                        limiterConfiguration =
                            LimiterConfiguration(
                                enabled =
                                    equalizerPreferences
                                        .limiterEnabled,
                                ceilingDbfs =
                                    equalizerPreferences
                                        .limiterCeilingDbfs
                            )
                    )
                }
        }
    }

    private fun applyAudioOffloadPreference(
        preference: AudioOffloadPreference
    ) {
        applyAudioProcessingPolicy(
            userPreference = preference,
            equalizerEffectivelyActive = false,
            limiterEffectivelyActive = false,
            comparisonSessionActive = false,
            spectrumConsumerActive = false,
            crossfadeEnabled = false
        )
    }

    private fun applyAudioProcessingPolicy(
        runtime: PlaybackAudioRuntimePreferences,
        crossfadeEnabled: Boolean
    ) {
        applyAudioProcessingPolicy(
            userPreference = runtime.userOffloadPreference,
            equalizerEffectivelyActive =
                runtime.requirements.equalizerEffectivelyActive,
            limiterEffectivelyActive =
                runtime.requirements.limiterEffectivelyActive,
            comparisonSessionActive =
                runtime.requirements.comparisonSessionActive,
            spectrumConsumerActive =
                runtime.requirements.spectrumConsumerActive,
            crossfadeEnabled = crossfadeEnabled
        )
    }

    private fun applyAudioProcessingPolicy(
        userPreference: AudioOffloadPreference,
        equalizerEffectivelyActive: Boolean,
        limiterEffectivelyActive: Boolean,
        comparisonSessionActive: Boolean,
        spectrumConsumerActive: Boolean,
        crossfadeEnabled: Boolean
    ) {
        tracePerformance(PerformanceTraceNames.AUDIO_OFFLOAD_PREFERENCE_APPLIED) {
            val decision = AudioProcessingPolicy.evaluate(
                userOffloadPreference = userPreference,
                equalizerEffectivelyActive =
                    equalizerEffectivelyActive,
                limiterEffectivelyActive =
                    limiterEffectivelyActive,
                comparisonSessionActive =
                    comparisonSessionActive,
                spectrumConsumerActive =
                    spectrumConsumerActive
            )
            val effectiveOffloadPreference = CrossfadeOffloadPolicy.effectivePreference(
                normalPreference = decision.effectiveOffloadPreference,
                crossfadeEnabled = crossfadeEnabled
            )
            CrossfadeTrace.log(
                "OFFLOAD crossfadeEnabled=$crossfadeEnabled " +
                        "spectrumConsumerActive=$spectrumConsumerActive " +
                        "effectivePreference=" +
                        effectiveOffloadPreference
            )
            physicalPlayers.forEachPipeline { pipeline ->
                val updatedParameters = pipeline.player.trackSelectionParameters
                    .withAudioOffloadPreference(
                        effectiveOffloadPreference
                    )
                if (pipeline.player.trackSelectionParameters != updatedParameters) {
                    pipeline.player.trackSelectionParameters = updatedParameters
                }
            }
            AdvancedAudioRuntimeBridge.updateOffloadPreference(
                effectiveOffloadPreference
            )
        }
    }

    private data class AudioProcessingRequirements(
        val equalizerEffectivelyActive: Boolean,
        val limiterEffectivelyActive: Boolean,
        val comparisonSessionActive: Boolean,
        val spectrumConsumerActive: Boolean
    )

    private data class PlaybackAudioRuntimePreferences(
        val userOffloadPreference: AudioOffloadPreference,
        val requirements: AudioProcessingRequirements,
        val crossfade: CrossfadeRuntimeConfiguration
    )

    private fun bindActivePipeline(
        pipeline: PhysicalPlayerPipeline,
        transition: AuthoritativeRoleTransition?
    ) {
        check(physicalPlayers.isActive(pipeline.player))
        activeServiceBinding?.release()
        if (transition?.affectsListeningHistory == true) {
            listeningAdapter.onMediaItemTransition(
                transition.incomingMediaItem,
                ListeningMediaTransitionReason.AUTOMATIC,
                isPlaying = pipeline.player.isPlaying
            )
        }
        AdvancedAudioRuntimeBridge.updateSourceFormat(null)
        AdvancedAudioRuntimeBridge.updateAudioSessionId(null)
        AdvancedAudioRuntimeBridge.updateOffloadPlayback(false)
        AdvancedAudioRuntimeBridge.updateSleepingForOffload(false)
        activeServiceBinding = ActiveServiceBinding(pipeline).also { it.attach() }
        pipeline.spectrumPcmObserver?.setSourceActive(true)
        pipeline.spectrumPcmObserver?.setPcmAvailable(true)
        pipeline.spectrumPcmObserver?.setPlaybackActive(pipeline.player.isPlaying)
        isRemotePlayback =
            pipeline.player.deviceInfo.playbackType == DeviceInfo.PLAYBACK_TYPE_REMOTE
        publishAudioRoute()
        saveServicePlaybackState()
    }

    private fun unbindActivePipeline(pipeline: PhysicalPlayerPipeline) {
        val binding = activeServiceBinding ?: return
        if (binding.pipeline !== pipeline) return
        binding.release()
        activeServiceBinding = null
        pipeline.spectrumPcmObserver?.setPlaybackActive(false)
        pipeline.spectrumPcmObserver?.setSourceActive(false)
        checkpointHandler.removeCallbacks(checkpointRunnable)
    }

    private fun publishAudioRoute() {
        val route = if (isRemotePlayback) {
            mapAudioRoute(deviceType = null, isLocalPlayback = false)
        } else {
            mapAudioRoute(
                deviceType = resolveLocalMediaRouteType(),
                isLocalPlayback = true
            )
        }
        if (AdvancedAudioRuntimeBridge.state.value.routeInfo != route) {
            tracePerformance(PerformanceTraceNames.AUDIO_ROUTE_CHANGED) {
                AdvancedAudioRuntimeBridge.updateRouteInfo(route)
            }
        }
    }

    private fun resolveLocalMediaRouteType(): Int? {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            val attributes = android.media.AudioAttributes.Builder()
                .setUsage(android.media.AudioAttributes.USAGE_MEDIA)
                .setContentType(android.media.AudioAttributes.CONTENT_TYPE_MUSIC)
                .build()
            return audioManager.getAudioDevicesForAttributes(attributes)
                .firstOrNull()
                ?.type
        }

        val outputs = audioManager.getDevices(AudioManager.GET_DEVICES_OUTPUTS)
        if (outputs.size == 1) return outputs.single().type
        val hasBuiltInSpeaker = outputs.any { device ->
            mapAudioRoute(device.type, isLocalPlayback = true).category ==
                    AudioRouteCategory.BUILT_IN_SPEAKER
        }
        val hasExternalRoute = outputs.any { device ->
            val category = mapAudioRoute(device.type, isLocalPlayback = true).category
            category != AudioRouteCategory.BUILT_IN_SPEAKER &&
                    category != AudioRouteCategory.UNKNOWN
        }
        return if (hasBuiltInSpeaker && !hasExternalRoute) {
            AudioDeviceInfo.TYPE_BUILTIN_SPEAKER
        } else {
            null
        }
    }

    private fun saveServicePlaybackState() {
        if (IntegratedDirectPlaybackBridge.directSelected) {
            if(::playbackQueueCoordinator.isInitialized) serviceScope.launch {
                playbackQueueCoordinator.persistActiveQueueSnapshot()
            }
            return
        }
        if (
            !::physicalPlayers.isInitialized ||
            !::playerStateStorage.isInitialized
        ) {
            return
        }
        val songId = player.currentMediaItem?.mediaId?.toLongOrNull() ?: return
        val repeatMode = when (player.repeatMode) {
            Player.REPEAT_MODE_ALL -> RepeatMode.ALL
            Player.REPEAT_MODE_ONE -> RepeatMode.ONE
            else -> RepeatMode.OFF
        }
        playerStateStorage.saveServicePlaybackState(
            currentSongId = songId,
            currentPosition = player.currentPosition
                .coerceIn(0L, Int.MAX_VALUE.toLong())
                .toInt(),
            repeatMode = repeatMode
        )
        if (::playbackQueueCoordinator.isInitialized) {
            serviceScope.launch {
                playbackQueueCoordinator.persistActiveQueueSnapshot()
            }
        }
    }

    private fun createPhysicalPlayerPipeline(
        role: PhysicalPlayerRole,
        audioAttributes: AudioAttributes
    ): PhysicalPlayerPipeline {
        val runtime: EqualizerDspRuntime =
            EqualizerRuntimeBridge.createRuntime()
        val pcmObserver = spectrumAnalyzerRuntime.createPcmObserver()
        pcmObserver.setSourceActive(role == PhysicalPlayerRole.ACTIVE)
        val processor = EqualizerAudioProcessor(
            runtimeBridge = runtime,
            pcmObserver = pcmObserver
        )
        val renderersFactory = EqualizerRenderersFactory(
            context = this,
            equalizerAudioProcessor = processor
        )
        return try {
            val physicalPlayer = ExoPlayer.Builder(this, renderersFactory)
                .setMediaSourceFactory(
                    localOnlyMediaSourceFactory(this, fragmentedMp4ExtractorsFactory)
                )
                .setAudioAttributes(
                    audioAttributes,
                    role.managesAudioFocus
                )
                .setHandleAudioBecomingNoisy(
                    role.handlesAudioBecomingNoisy
                )
                // Native playlist progression is the default. The coordinator guards EOS
                // only for an intended crossfade, never for a sequential album boundary.
                .setPauseAtEndOfMediaItems(false)
                .build()
            if (role == PhysicalPlayerRole.STANDBY) {
                physicalPlayer.volume = 0f
                physicalPlayer.playWhenReady = false
            }
            PhysicalPlayerPipeline(
                initialRole = role,
                player = physicalPlayer,
                equalizerRuntime = runtime,
                equalizerAudioProcessor = processor,
                audioAttributes = audioAttributes,
                spectrumPcmObserver = pcmObserver
            )
        } catch (error: RuntimeException) {
            pcmObserver.close()
            EqualizerRuntimeBridge.releaseRuntime(runtime)
            throw error
        }
    }

    private suspend fun loadAndroidAutoCatalog(): AndroidAutoCatalogSnapshot {
        val snapshot = androidAutoCatalogRepository.loadSnapshot()
        androidAutoCatalogSnapshot = snapshot
        return snapshot
    }

    private fun buildBrowseTree(catalog: AndroidAutoCatalogSnapshot): AutoBrowseNode {
        val started = SystemClock.elapsedRealtime()
        return tracePerformance("CDP.Auto.browseIndex") {
            catalog.browseTree(appLanguageContext().getString(R.string.app_name))
        }.also {
            AndroidAutoDiagnostics.log("browseIndex elapsedMs=${SystemClock.elapsedRealtime() - started} songs=${catalog.songs.size}")
        }
    }

    private fun observeAndroidAutoCatalog() {
        serviceScope.launch {
            try {
                kotlinx.coroutines.withContext(Dispatchers.IO) { androidAutoCatalogRepository.startObserving() }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (error: Exception) {
                AndroidAutoDiagnostics.log("catalog observer unavailable type=${error.javaClass.simpleName}")
            }
            var announcedSnapshot = AndroidAutoCatalogSnapshot.EMPTY
            combine(
                androidAutoCatalogRepository.changes,
                PlaybackLibraryBridge.catalogPublication,
                appPreferencesRepository.state.filter { it.isLoaded }
                    .map { it.folderSelectionMode to it.selectedLibraryFolders }
                    .distinctUntilChanged()
            ) { revision, publication, selection -> Triple(revision, publication, selection) }
                .collectLatest {
                    // Coalesce a burst of Room/phone publications; this is not a periodic refresh.
                    delay(150)
                    try {
                        val previous = announcedSnapshot
                        val snapshot = loadAndroidAutoCatalog()
                        announcedSnapshot = snapshot
                        refreshAutoArtwork()
                        if (previous != snapshot && autoSubscriptions.isNotEmpty()) {
                            val oldTree = kotlinx.coroutines.withContext(Dispatchers.Default) { buildBrowseTree(previous) }
                            val newTree = kotlinx.coroutines.withContext(Dispatchers.Default) { buildBrowseTree(snapshot) }
                            autoSubscriptions.forEach { parentId ->
                                val children = newTree.findNode(parentId)?.children.orEmpty()
                                if (oldTree.findNode(parentId)?.children != children) {
                                    mediaSession?.notifyChildrenChanged(parentId, children.size, null)
                                }
                            }
                        }
                    } catch (cancelled: CancellationException) {
                        throw cancelled
                    } catch (error: Exception) {
                        AndroidAutoDiagnostics.log("catalog unavailable type=${error.javaClass.simpleName}")
                    }
                }
        }.invokeOnCompletion { androidAutoCatalogRepository.close() }
    }

    private suspend fun AutoBrowseNode.withPreparedArtwork(): AutoBrowseNode {
        if (artworkUri != null) return this
        val candidate = song ?: children.firstNotNullOfOrNull { it.song } ?: return this
        return copy(artworkUri = androidAutoCatalogRepository.artworkUriFor(candidate))
    }

    private fun refreshAutoArtwork() {
        artworkJob?.cancel()
        val item = sessionPlayer.currentMediaItem ?: return
        artworkJob = serviceScope.launch {
            try {
                val song = androidAutoCatalogSnapshot.songs.firstOrNull {
                    it.id.toString() == item.mediaId && it.uri == item.localConfiguration?.uri
                }
                val artwork = if (song != null) androidAutoCatalogRepository.artworkUriFor(song)
                    else androidAutoCatalogRepository.externallyReadableArtwork(item.mediaMetadata.artworkUri)
                if (sessionPlayer.currentMediaItem == item) sessionPlayer.updateArtwork(item, artwork)
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (error: Exception) {
                AndroidAutoDiagnostics.log("artwork unavailable type=${error.javaClass.simpleName}")
            }
        }
    }

    private fun AutoBrowseNode.toMediaItem(): MediaItem {
        // The browse tree keeps stable IDs and media data; app-owned presentation is
        // resolved in the service's current locale, including after a locale refresh.
        val presentationContext = appLanguageContext()
        val presentationTitle = when (id) {
            PLAYLISTS_ID -> presentationContext.getString(R.string.auto_browse_playlists)
            ALBUMS_ID -> presentationContext.getString(R.string.auto_browse_albums)
            ARTISTS_ID -> presentationContext.getString(R.string.auto_browse_artists)
            SONGS_ID -> presentationContext.getString(R.string.auto_browse_songs)
            "artist:${UNKNOWN_ARTIST_IDENTITY.key}" -> presentationContext.getString(R.string.auto_unknown_artist)
            else -> when {
                id.startsWith("album:") && children.firstOrNull()?.song?.album.isNullOrBlank() ->
                    presentationContext.getString(R.string.auto_unknown_album)
                song != null && song.title.isBlank() -> presentationContext.getString(R.string.auto_unknown_title)
                else -> title
            }
        }
        val presentationSubtitle = when {
            subtitleFallback == AutoBrowseSubtitleFallback.VARIOUS_ARTISTS ->
                presentationContext.getString(R.string.auto_various_artists)
            id.startsWith("playlist:") || id.startsWith("artist:") ->
                presentationContext.resources.getQuantityString(R.plurals.auto_browse_song_count, children.size, children.size)
            song != null && song.artist.isBlank() -> presentationContext.getString(R.string.auto_unknown_artist)
            else -> subtitle
        }
        val extras = Bundle().apply {
            browsableChildrenStyle?.let { style ->
                putInt(
                    MediaConstants.EXTRAS_KEY_CONTENT_STYLE_BROWSABLE,
                    style.toMedia3ContentStyle()
                )
            }
            playableChildrenStyle?.let { style ->
                putInt(
                    MediaConstants.EXTRAS_KEY_CONTENT_STYLE_PLAYABLE,
                    style.toMedia3ContentStyle()
                )
            }
        }
        val metadataBuilder = MediaMetadata.Builder()
            .setTitle(presentationTitle)
            .setArtist(presentationSubtitle)
            .setIsBrowsable(isBrowsable)
            .setIsPlayable(isPlayable)
            .setArtworkUri(artworkUri)
        if (!extras.isEmpty) metadataBuilder.setExtras(extras)

        return MediaItem.Builder()
            .setMediaId(id)
            .setMediaMetadata(metadataBuilder.build())
            .build()
    }

    private fun AutoBrowseContentStyle.toMedia3ContentStyle(): Int = when (this) {
        AutoBrowseContentStyle.LIST -> MediaConstants.EXTRAS_VALUE_CONTENT_STYLE_LIST_ITEM
        AutoBrowseContentStyle.GRID -> MediaConstants.EXTRAS_VALUE_CONTENT_STYLE_GRID_ITEM
    }

    private fun Song.toAndroidAutoSearchMediaItem(query: String): MediaItem {
        val presentationContext = appLanguageContext()
        return MediaItem.Builder()
            .setMediaId("song:search:$id")
            .setRequestMetadata(
                MediaItem.RequestMetadata.Builder()
                    .setSearchQuery(query)
                    .build()
            )
            .setMediaMetadata(
                MediaMetadata.Builder()
                    .setTitle(title.ifBlank { presentationContext.getString(R.string.auto_unknown_title) })
                    .setArtist(artist.ifBlank { presentationContext.getString(R.string.auto_unknown_artist) })
                    .setAlbumTitle(album)
                    .setArtworkUri(displayArtworkUri)
                    .setIsBrowsable(false)
                    .setIsPlayable(true)
                    .build()
            )
            .build()
    }

    private suspend fun resolveAndroidAutoMediaItems(
        mediaItems: List<MediaItem>,
        startIndex: Int,
        startPositionMs: Long,
        traceId: Int
    ): MediaSession.MediaItemsWithStartPosition {
        val resolutionStartedAt = SystemClock.elapsedRealtime()
        val catalog = loadAndroidAutoCatalog()
        if (mediaItems.isEmpty()) {
            throw IllegalArgumentException("No media items were supplied for the external request")
        }
        if (catalog.songs.isEmpty()) {
            throw IllegalStateException("No playable media is available for the external request")
        }

        val selectedIndex = startIndex.takeIf { it in mediaItems.indices } ?: 0
        val requestedItem = mediaItems[selectedIndex]
        val preferredSongId = requestedItem.mediaId.substringAfterLast(':').toLongOrNull()
        val searchRequest = requestedItem.toAndroidAutoSearchRequest()
        val hasSearchRequest = !searchRequest.query.isNullOrBlank() ||
                !searchRequest.title.isNullOrBlank() ||
                !searchRequest.artist.isNullOrBlank() ||
                !searchRequest.album.isNullOrBlank() ||
                !searchRequest.playlist.isNullOrBlank() ||
                !searchRequest.genre.isNullOrBlank()
        if (hasSearchRequest) {
            AndroidAutoDiagnostics.voice(
                "voice[$traceId] parsed ${searchRequest.diagnosticSummary()}"
            )
        }

        val match = when {
            hasSearchRequest && preferredSongId != null -> {
                val query = searchRequest.query
                val clickedSongIsInResults = query.isNullOrBlank() ||
                        AndroidAutoSearchResolver.searchSongs(query, catalog).any { song ->
                            song.id == preferredSongId
                        }
                if (clickedSongIsInResults) {
                    AndroidAutoSearchResolver.resolveSongSelection(preferredSongId, catalog)
                } else {
                    null
                }
            }
            else -> null
        } ?: if (hasSearchRequest) {
            AndroidAutoSearchResolver.resolvePlayback(
                request = searchRequest,
                catalog = catalog,
                preferredSongId = preferredSongId ?: playerStateStorage.getCurrentSongId()
            )
        } else {
            resolveBrowseSelection(
                requestedMediaId = requestedItem.mediaId,
                catalog = catalog
            ) ?: preferredSongId?.let { songId ->
                AndroidAutoSearchResolver.resolveSongSelection(songId, catalog)
            }
        } ?: if (!hasSearchRequest && requestedItem.mediaId.isBlank()) {
            AndroidAutoSearchResolver.resolvePlayback(
                request = AndroidAutoSearchRequest(),
                catalog = catalog,
                preferredSongId = playerStateStorage.getCurrentSongId()
            )
        } else {
            null
        }

        if (match == null) {
            if (hasSearchRequest) {
                val elapsedMs = SystemClock.elapsedRealtime() - resolutionStartedAt
                AndroidAutoDiagnostics.voice(
                    "voice[$traceId] selected=none elapsedMs=$elapsedMs; rejecting request"
                )
                throw IllegalArgumentException("No matching media found for voice search request")
            }
            throw IllegalArgumentException("No playable media found for external request")
        }

        servicePlaybackContextSongs = match.songs
        val selectedSong = match.selectedSong

        // Stage phone-side logical state without touching the player. Media3 applies the resolved
        // playlist, then calls prepare/play for legacy playFromSearch requests after this callback
        // completes. Mutating the player here would process the same Gemini request twice.
        PlaybackLibraryBridge.prepareExternalPlaybackSelection(
            song = selectedSong,
            playbackContext = match.songs
        )
        val bridgeShuffleEnabled = PlaybackLibraryBridge.currentShuffleEnabled()
        val logicalShuffleMode = if (
            bridgeShuffleEnabled ?: playerStateStorage.getShuffleMode().isEnabled
        ) {
            PlaybackShuffleMode.SONGS
        } else {
            PlaybackShuffleMode.OFF
        }
        playerStateStorage.saveServicePlaybackContext(
            playbackContextSongIds = match.songs.map(Song::id),
            shuffleMode = logicalShuffleMode
        )

        val orderedSongs = if (logicalShuffleMode.isEnabled) {
            buildList {
                add(selectedSong)
                addAll(match.songs.filterIndexed { index, _ -> index != match.startIndex }.shuffled())
            }
        } else {
            match.songs
        }
        val resolvedIndex = if (logicalShuffleMode.isEnabled) 0 else match.startIndex
        if (hasSearchRequest) {
            AndroidAutoDiagnostics.voice(
                        "voice[$traceId] selected=${selectedSong.id}:${selectedSong.title}:${selectedSong.artist} " +
                        "in ${SystemClock.elapsedRealtime() - resolutionStartedAt}ms " +
                        "using repository catalog (${orderedSongs.size} items)"
            )
        }
        return MediaSession.MediaItemsWithStartPosition(
            orderedSongs.map { song -> song.toPlayableMediaItem() },
            resolvedIndex,
            startPositionMs
        )
    }

    private fun resolveBrowseSelection(
        requestedMediaId: String,
        catalog: AndroidAutoCatalogSnapshot
    ): AndroidAutoPlaybackMatch? {
        val tree = buildBrowseTree(catalog)
        val selectedNode = tree.findNode(requestedMediaId) ?: return null
        val selectedSong = selectedNode.song ?: return null
        val contextNodes = tree.findParent(requestedMediaId)?.children.orEmpty()
            .filter { it.song != null }
        val contextSongs = contextNodes.mapNotNull(AutoBrowseNode::song)
            .ifEmpty { listOf(selectedSong) }
        val selectedIndex = contextNodes.indexOfFirst { it.id == requestedMediaId }
            .coerceAtLeast(0)
        return AndroidAutoPlaybackMatch(contextSongs, selectedIndex)
    }

    private fun isWidgetPolicyController(controller: MediaSession.ControllerInfo): Boolean =
        controller.uid == applicationInfo.uid && controller.packageName == packageName &&
            controller.connectionHints.getBoolean(WIDGET_POLICY_CONTROLLER_HINT)

    private fun canApplyWidgetPolicy(command: Int): Boolean {
        val item = sessionPlayer.currentMediaItem ?: return false
        val shuffle = command == Player.COMMAND_SET_SHUFFLE_MODE
        return playbackQueueCoordinator.acceptsWidgetPlaybackPolicy(shuffle) &&
            sessionPlayer.directState.switching == null &&
            (!shuffle || item.listeningEvidence() != null) &&
            (!sessionPlayer.isDirectSelected || sessionPlayer.canReplaceDirectTimeline()) &&
            sessionPlayer.isCommandAvailable(command)
    }

    private suspend fun applyWidgetPolicyCommand(command: WidgetPolicyCommand): Boolean {
        if (!canApplyWidgetPolicy(command.playerCommand)) return false
        if (sessionPlayer.isDirectSelected) {
            return when (command) {
                WidgetPolicyCommand.TOGGLE_SHUFFLE -> playbackQueueCoordinator.changeDirectShuffle { enabled ->
                    if (canApplyWidgetPolicy(command.playerCommand)) !enabled else null
                }
                WidgetPolicyCommand.CYCLE_REPEAT -> playbackQueueCoordinator.changeDirectRepeat {
                    if (canApplyWidgetPolicy(command.playerCommand)) {
                        RepeatMode.fromMedia3(sessionPlayer.repeatMode).next().toMedia3()
                    } else {
                        null
                    }
                }
            }
        }

        return when (command) {
            WidgetPolicyCommand.TOGGLE_SHUFFLE ->
                setExternalSongShuffleEnabled(!sessionPlayer.shuffleModeEnabled, preserveQueue = true)
            WidgetPolicyCommand.CYCLE_REPEAT -> {
                setExternalRepeatMode(RepeatMode.fromMedia3(sessionPlayer.repeatMode).next())
                true
            }
        }
    }

    private suspend fun toggleSessionShuffle() {
        setExternalSongShuffleEnabled(!sessionPlayer.shuffleModeEnabled)
    }

    private suspend fun setExternalSongShuffleEnabled(
        enabled: Boolean,
        preserveQueue: Boolean = false
    ): Boolean {
        if (sessionPlayer.shuffleModeEnabled == enabled) {
            publishExternalShuffleState(enabled)
            return true
        }
        if (preserveQueue) {
            // The app's legacy fallback can rebuild upcoming items. A widget only reorders
            // occurrences already in the active service queue.
            if (!applyServiceOnlySongShuffle(enabled, preserveQueue = true)) return false
            publishExternalShuffleState(enabled)
            return true
        }
        val usedController = routeExternalSongShuffleRequest(
            enabled = enabled,
            controllerSetter = PlaybackLibraryBridge::setSongShuffleEnabled,
            serviceOnlySetter = { applyServiceOnlySongShuffle(it) }
        )
        if (usedController) {
            playbackQueueCoordinator.persistActiveQueueSnapshot()
        }
        publishExternalShuffleState(enabled)
        return true
    }

    private suspend fun applyServiceOnlySongShuffle(
        enabled: Boolean,
        preserveQueue: Boolean = false
    ): Boolean {
        val activeQueueId = playbackQueueCoordinator.getActiveQueueId()
        val snapshot = playbackQueueCoordinator.captureActiveQueueSnapshot()
        val mode = if (enabled) PlaybackShuffleMode.SONGS else PlaybackShuffleMode.OFF
        if (snapshot == null) {
            if (preserveQueue) return false
            playerStateStorage.saveServiceShuffleMode(mode)
            return true
        }

        val currentEntryId = checkNotNull(snapshot.currentEntryId) {
            "Cannot change shuffle without a current queue occurrence"
        }
        val queuedSongIds = playerStateStorage.getQueueSongIds()
        val queuedReferenceKeys = if (queuedSongIds.isEmpty()) {
            emptyList()
        } else {
            val catalog = androidAutoCatalogSnapshot.takeIf { it.songs.isNotEmpty() }
                ?: loadAndroidAutoCatalog()
            val songsById = catalog.songs.associateBy(Song::id)
            queuedSongIds.mapNotNull { songsById[it]?.membershipKey() }
        }
        if (preserveQueue && queuedReferenceKeys.size != queuedSongIds.size) return false
        // Catalog I/O can suspend while another input changes the queue or output.
        if (!canApplyWidgetPolicy(Player.COMMAND_SET_SHUFFLE_MODE) || sessionPlayer.isDirectSelected ||
            playbackQueueCoordinator.getActiveQueueId() != activeQueueId ||
            sessionPlayer.currentMediaItem?.listeningEvidence()?.itemInstanceId != currentEntryId
        ) {
            if (preserveQueue) return false
            error("Cannot apply shuffle to a changed or unavailable playback queue")
        }
        val queuedEntryIds = matchQueuedEntryIdsForShuffle(
            timelineEntryReferences = snapshot.entries.map { item ->
                item.entryId to item.evidence.referenceKey
            },
            currentEntryId = currentEntryId,
            queuedReferenceKeys = queuedReferenceKeys
        )
        if (preserveQueue && queuedEntryIds.size != queuedReferenceKeys.size) return false
        val targetEntryIds = checkNotNull(
            buildSongShufflePlaybackOrder(
                baseEntryIds = snapshot.baseEntryIds,
                currentEntryId = currentEntryId,
                queuedEntryIds = queuedEntryIds,
                shuffleEnabled = enabled
            )
        ) {
            "Cannot build a stable external shuffle order"
        }
        val previousMode = playerStateStorage.getShuffleMode()
        playerStateStorage.saveServiceShuffleMode(mode)
        sessionPlayer.setLogicalShuffleModeEnabled(enabled)
        if (!applyServiceOnlyPlaybackOrder(targetEntryIds, currentEntryId)) {
            playerStateStorage.saveServiceShuffleMode(previousMode)
            sessionPlayer.setLogicalShuffleModeEnabled(previousMode.isEnabled)
            if (preserveQueue) return false
            error("External shuffle did not produce the requested stable timeline order")
        }

        if (preserveQueue) PlaybackLibraryBridge.adoptServiceSongShuffleMode(mode)
        playbackQueueCoordinator.persistActiveQueueSnapshot()
        return true
    }

    private fun applyServiceOnlyPlaybackOrder(
        targetEntryIds: List<String>,
        currentEntryId: String
    ): Boolean {
        val currentItems = (0 until sessionPlayer.mediaItemCount).map { index ->
            sessionPlayer.getMediaItemAt(index)
        }
        val currentEntryIds = currentItems.map { item ->
            item.listeningEvidence()?.itemInstanceId ?: return false
        }
        if (
            sessionPlayer.currentMediaItem?.listeningEvidence()?.itemInstanceId != currentEntryId
        ) {
            return false
        }
        val itemsByEntryId = currentItems.associateBy { item ->
            item.listeningEvidence()?.itemInstanceId ?: return false
        }
        val replacements = planCurrentPreservingTimelineReplacements(
            currentOrder = currentEntryIds,
            targetOrder = targetEntryIds,
            currentEntryId = currentEntryId
        ) ?: return false
        val resolved = replacements.map { replacement ->
            replacement to replacement.replacementEntryIds.map { entryId ->
                itemsByEntryId[entryId] ?: return false
            }
        }

        resolved.forEach { (replacement, items) ->
            sessionPlayer.replaceMediaItems(
                replacement.fromIndex,
                replacement.toIndex,
                items
            )
        }

        val appliedEntryIds = (0 until sessionPlayer.mediaItemCount).map { index ->
            sessionPlayer.getMediaItemAt(index).listeningEvidence()?.itemInstanceId
                ?: return false
        }
        return appliedEntryIds == targetEntryIds &&
            sessionPlayer.currentMediaItem?.listeningEvidence()?.itemInstanceId == currentEntryId
    }

    private fun publishExternalShuffleState(enabled: Boolean) {
        sessionPlayer.setLogicalShuffleModeEnabled(enabled)
        updateAndroidAutoMediaButtonPreferences(
            shuffleEnabled = enabled,
            repeatMode = PlaybackLibraryBridge.currentRepeatMode()
                ?: playerStateStorage.getRepeatMode()
        )
    }

    private fun toggleAndroidAutoRepeatAll() {
        val current = RepeatMode.fromMedia3(sessionPlayer.repeatMode)
        setExternalRepeatMode(if (current == RepeatMode.ALL) RepeatMode.OFF else RepeatMode.ALL)
    }

    private fun setExternalRepeatMode(mode: RepeatMode) {
        // The authoritative player's repeat listener persists the accepted policy.
        sessionPlayer.repeatMode = mode.toMedia3()
        PlaybackLibraryBridge.adoptServiceRepeatMode(mode)
        updateAndroidAutoMediaButtonPreferences(
            shuffleEnabled = PlaybackLibraryBridge.currentShuffleEnabled()
                ?: playerStateStorage.getShuffleMode().isEnabled,
            repeatMode = mode
        )
    }

    private fun buildAndroidAutoMediaButtonPreferences(
        shuffleEnabled: Boolean,
        repeatMode: RepeatMode
    ): List<CommandButton> = listOf(
        CommandButton.Builder(
            if (shuffleEnabled) CommandButton.ICON_SHUFFLE_ON else CommandButton.ICON_SHUFFLE_OFF
        )
            .setDisplayName(appLanguageContext().getString(if (shuffleEnabled) R.string.auto_shuffle_on else R.string.auto_shuffle))
            .setSessionCommand(AUTO_TOGGLE_SHUFFLE_COMMAND)
            .setSlots(CommandButton.SLOT_BACK_SECONDARY, CommandButton.SLOT_OVERFLOW)
            .build(),
        CommandButton.Builder(
            if (repeatMode == RepeatMode.ALL) {
                CommandButton.ICON_REPEAT_ALL
            } else {
                CommandButton.ICON_REPEAT_OFF
            }
        )
            .setDisplayName(appLanguageContext().getString(if (repeatMode == RepeatMode.ALL) R.string.auto_repeat_all_on else R.string.auto_repeat_all))
            .setSessionCommand(AUTO_TOGGLE_REPEAT_ALL_COMMAND)
            .setSlots(CommandButton.SLOT_FORWARD_SECONDARY, CommandButton.SLOT_OVERFLOW)
            .build()
    )

    private fun updateAndroidAutoMediaButtonPreferences(
        shuffleEnabled: Boolean,
        repeatMode: RepeatMode
    ) {
        mediaSession?.setMediaButtonPreferences(
            if(IntegratedDirectPlaybackBridge.directSelected) emptyList() else buildAndroidAutoMediaButtonPreferences(shuffleEnabled, repeatMode)
        )
    }

    private suspend fun refreshLocalePresentation() {
        // Only re-publish presentation. Never prepare/replace media, restart the service, or
        // apply shuffle/repeat here. A host that caches item titles may still need to reconnect.
        updateAndroidAutoMediaButtonPreferences(
            shuffleEnabled = PlaybackLibraryBridge.currentShuffleEnabled()
                ?: playerStateStorage.getShuffleMode().isEnabled,
            repeatMode = PlaybackLibraryBridge.currentRepeatMode()
                ?: playerStateStorage.getRepeatMode()
        )
        if (autoSubscriptions.isNotEmpty()) {
            val tree = withContext(Dispatchers.Default) { buildBrowseTree(androidAutoCatalogSnapshot) }
            autoSubscriptions.forEach { parentId ->
                mediaSession?.notifyChildrenChanged(parentId, tree.findNode(parentId)?.children?.size ?: 0, null)
            }
        }
    }

    /**
     * Controller-supplied items must be local before any resolution runs. Rejection is
     * all-or-nothing so a mixed request never partially changes the queue or shifts indices.
     */
    private fun <T> rejectNonLocalMediaItems(
        controller: MediaSession.ControllerInfo,
        mediaItems: List<MediaItem>
    ): ListenableFuture<T>? {
        val rejection = LocalMediaItemPolicy.firstRejection(mediaItems) ?: return null
        Log.w(LOCAL_ONLY_LOG_TAG, "Rejected media request from ${controller.packageName}: ${rejection.message}")
        return Futures.immediateFailedFuture(rejection)
    }

    private fun <T> serviceFuture(block: suspend () -> T): ListenableFuture<T> {
        val future = SettableFuture.create<T>()
        serviceScope.launch {
            try {
                future.set(block())
            } catch (error: Throwable) {
                future.setException(error)
            }
        }
        return future
    }

    /** Avoids legacy MediaBrowser root requests deadlocking the service main thread on I/O. */
    private fun <T> serviceBackgroundFuture(block: suspend () -> T): ListenableFuture<T> {
        val future = SettableFuture.create<T>()
        serviceScope.launch(Dispatchers.IO) {
            try {
                future.set(block())
            } catch (error: Throwable) {
                future.setException(error)
            }
        }
        return future
    }

}

private fun MediaSession.ControllerInfo.diagnosticIdentity(): String =
    "$packageName:uid=$uid:controllerVersion=$controllerVersion"

private const val LOCAL_ONLY_LOG_TAG = "LocalOnlyPlayback"
private const val AUTO_TOGGLE_SHUFFLE_ACTION =
    "io.github.rsgarrido.sazanami.action.AUTO_TOGGLE_SHUFFLE"
private const val AUTO_TOGGLE_REPEAT_ALL_ACTION =
    "io.github.rsgarrido.sazanami.action.AUTO_TOGGLE_REPEAT_ALL"
private val AUTO_TOGGLE_SHUFFLE_COMMAND = SessionCommand(AUTO_TOGGLE_SHUFFLE_ACTION, Bundle.EMPTY)
private val AUTO_TOGGLE_REPEAT_ALL_COMMAND = SessionCommand(AUTO_TOGGLE_REPEAT_ALL_ACTION, Bundle.EMPTY)
