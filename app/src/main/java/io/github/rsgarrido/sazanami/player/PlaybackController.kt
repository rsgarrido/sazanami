package io.github.rsgarrido.sazanami.player

import android.content.Context
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import androidx.media3.common.Player
import io.github.rsgarrido.sazanami.data.Song
import io.github.rsgarrido.sazanami.data.membershipKey
import io.github.rsgarrido.sazanami.data.knownDiscNumber
import io.github.rsgarrido.sazanami.data.SongReferenceResolution
import io.github.rsgarrido.sazanami.data.SongReferenceResolver
import io.github.rsgarrido.sazanami.data.toSongReference
import io.github.rsgarrido.sazanami.player.replaygain.ReplayGainMode
import io.github.rsgarrido.sazanami.player.replaygain.ReplayGainRepository
import io.github.rsgarrido.sazanami.player.replaygain.replayGainVolumeMultiplier
import io.github.rsgarrido.sazanami.player.replaygain.selectReplayGainDb
import io.github.rsgarrido.sazanami.player.audio.AdvancedAudioRuntimeBridge
import io.github.rsgarrido.sazanami.player.audio.AudioOutputUiState
import io.github.rsgarrido.sazanami.performance.PerformanceTraceNames
import io.github.rsgarrido.sazanami.performance.tracePerformance
import io.github.rsgarrido.sazanami.ui.state.PlaybackProgressUiState
import io.github.rsgarrido.sazanami.ui.state.PlaybackUiState
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import java.util.Locale
import kotlin.random.Random

private data class PendingExternalPlaybackSelection(
    val selectedSongId: Long,
    val playbackContext: List<Song>
)

class PlaybackController(
    context: Context,
    private val coroutineScope: CoroutineScope
) {
    private val musicPlayer = MusicPlayer(context)
    private val playerStateStorage = PlayerStateStorage(context)
    private val playbackQueueManager = PlaybackQueueManager()
    private val playbackNavigationHistory = PlaybackNavigationHistory()
    private val upcomingPlaylistBuilder = UpcomingPlaylistBuilder()
    private val checkpointPolicy = PlaybackStateCheckpointPolicy()
    private val replayGainRepository = ReplayGainRepository()
    private val restoredShuffleMode = playerStateStorage.getShuffleMode()
    private var librarySongs: List<Song> = emptyList()
    private var playbackContextSongs: List<Song> = emptyList()
    private var pendingExternalPlaybackSelection: PendingExternalPlaybackSelection? = null
    private var pendingPersistentQueueSwitch = false
    private var adoptedPersistentQueueEntryId: String? = null
    private var directQueueUiSignature: Pair<List<String>?,String?>?=null
    private var replayGainMode: ReplayGainMode = ReplayGainMode.OFF
    private var replayGainRequestId = 0
    private val _uiState = MutableStateFlow(
        PlaybackUiState.Disconnected.copy(
            isShuffleEnabled = restoredShuffleMode.isEnabled,
            repeatMode = playerStateStorage.getRepeatMode()
        )
    )
    val uiState: StateFlow<PlaybackUiState> = _uiState.asStateFlow()
    private val _activeQueueTimelineRevision = MutableStateFlow(0L)
    internal val activeQueueTimelineRevision: StateFlow<Long> =
        _activeQueueTimelineRevision.asStateFlow()

    private val _progressState = MutableStateFlow(PlaybackProgressUiState.Empty)
    val progressState: StateFlow<PlaybackProgressUiState> = _progressState.asStateFlow()

    private val _audioOutputState = MutableStateFlow(AudioOutputUiState())
    val audioOutputState: StateFlow<AudioOutputUiState> = _audioOutputState.asStateFlow()
    private var advancedAudioRuntimeCollectionJob: Job? = null
    private var advancedAudioRuntimeCollectionStartCount = 0

    private val playbackQueue: MutableList<Song>
        get() = playbackQueueManager.playbackQueue
    private var currentSong: Song?
        get() = _uiState.value.currentSong
        set(value) {
            _uiState.update { state -> state.copy(currentSong = value) }
            publishDerivedPlaybackState()
        }
    private var isPlaying: Boolean
        get() = _uiState.value.isPlaying
        set(value) = _uiState.update { state -> state.copy(isPlaying = value) }
    private var shuffleMode: PlaybackShuffleMode = restoredShuffleMode
        set(value) {
            field = value
            _uiState.update { state -> state.copy(isShuffleEnabled = value.isEnabled) }
            PlaybackLibraryBridge.notifyPlaybackPolicyChanged(value.isEnabled, repeatMode)
        }
    private var useServiceQueueOnStartup = false
    private val isShuffleEnabled: Boolean
        get() = shuffleMode.isEnabled
    private var repeatMode: RepeatMode
        get() = _uiState.value.repeatMode
        set(value) {
            _uiState.update { state -> state.copy(repeatMode = value) }
            PlaybackLibraryBridge.notifyPlaybackPolicyChanged(shuffleMode.isEnabled, value)
        }
    private var upcomingSongsValue: List<Song> = emptyList()
    private var upcomingSongs: List<Song>
        get() = upcomingSongsValue
        set(value) {
            upcomingSongsValue = value.toList()
            publishDerivedPlaybackState()
        }
    private var currentPosition: Int
        get() = _progressState.value.currentPosition
        set(value) = _progressState.update { state -> state.copy(currentPosition = value) }
    private var duration: Int
        get() = _progressState.value.duration
        set(value) = _progressState.update { state -> state.copy(duration = value) }
    private var isPlayerConnected: Boolean
        get() = _uiState.value.isConnected
        set(value) = _uiState.update { state -> state.copy(isConnected = value) }

    private fun publishDerivedPlaybackState() {
        if(IntegratedDirectPlaybackBridge.directSelected) {
            projectDirectPlayback(IntegratedDirectPlaybackBridge.state.value)
            return
        }
        _uiState.update { state ->
            val queuedSongs = playbackQueue.toList()
            val queuedSongCount = playbackQueueManager.getQueuedSongCountExcludingCurrent(
                currentSongId = state.currentSong?.id
            )
            state.copy(
                queuedSongs = queuedSongs,
                previousHistoryCount = playbackNavigationHistory.getPreviousSongIds().size,
                forwardHistoryCount = playbackNavigationHistory.getNextSongIds().size,
                previousPreviewSong = playbackNavigationHistory.peekPreviousSong(),
                nextPreviewSong = playbackNavigationHistory.peekNextSong()
                    ?: queuedSongs.firstOrNull()
                    ?: upcomingSongsValue.firstOrNull(),
                // The UI's "coming up" list excludes items already represented by the queue.
                // Keep that computation out of progress updates.
                upcomingSongs = upcomingSongsValue.drop(queuedSongCount)
            )
        }
    }

    private val progressHandler = Handler(Looper.getMainLooper())

    private val progressRunnable = object : Runnable {
        override fun run() {
            val direct=IntegratedDirectPlaybackBridge.state.value
            if(direct.enabled) {
                projectDirectPlayback(direct)
                if(currentSong!=null) progressHandler.postDelayed(this,500)
                return
            }
            if (currentSong != null) {
                val updatedPosition = musicPlayer.getCurrentPosition()

                currentPosition = updatedPosition
                duration = musicPlayer.getDuration()

                val nowMillis = SystemClock.elapsedRealtime()
                if (checkpointPolicy.shouldCheckpoint(isPlaying, nowMillis)) {
                    savePlayerState()
                }

                progressHandler.postDelayed(this, 500)
            }
        }
    }

    init {
        coroutineScope.launch {
            PlaybackQueueRuntimeBridge.revisions.collect {
                val direct=IntegratedDirectPlaybackBridge.state.value
                if(direct.enabled && direct.switching==null) {
                    projectDirectPlayback(direct)
                    if(pendingPersistentQueueSwitch && PlaybackQueueRuntimeBridge.getActiveQueueSnapshot()!=null)
                        adoptPersistentQueueSwitch(expectTimelineCallback=false)
                } else if(!direct.enabled) {
                    _activeQueueTimelineRevision.update { it+1L }
                }
            }
        }
        coroutineScope.launch {
            var wasDirect = false
            IntegratedDirectPlaybackBridge.state.collect { direct ->
                if (direct.enabled) {
                    projectDirectPlayback(direct)
                } else {
                    _uiState.update { directPlaybackUiState(it, direct, librarySongs) }
                    _progressState.update { it.copy(isDirect = false, isSeeking = false) }
                    if (wasDirect) {
                        // Adopt the restored session, never restore a stored item over a live backend.
                        pendingPersistentQueueSwitch=false
                        adoptLivePlayerState()
                    }
                }
                wasDirect = direct.enabled
            }
        }
        PlaybackLibraryBridge.register(this)
        startAdvancedAudioRuntimeCollection()
    }

    private fun projectDirectPlayback(direct: IntegratedDirectPlaybackState) {
        _uiState.update { directPlaybackUiState(it, direct, librarySongs) }
        _progressState.value = directPlaybackProgress(direct)
        val snapshot=PlaybackQueueRuntimeBridge.getActiveQueueSnapshot()
        val signature=snapshot?.entries?.map { it.entryId } to snapshot?.currentEntryId
        if(signature!=directQueueUiSignature) {
            directQueueUiSignature=signature
            _activeQueueTimelineRevision.update { it+1L }
        }
    }

    private fun startAdvancedAudioRuntimeCollection() {
        if (advancedAudioRuntimeCollectionJob != null) return
        advancedAudioRuntimeCollectionStartCount += 1
        advancedAudioRuntimeCollectionJob = coroutineScope.launch(
            start = CoroutineStart.UNDISPATCHED
        ) {
            AdvancedAudioRuntimeBridge.state.collect { runtime ->
                _audioOutputState.update { current ->
                    current.copy(
                        sourceFormat = runtime.sourceFormat,
                        routeInfo = runtime.routeInfo,
                        offloadState = runtime.offloadState,
                        equalizerRuntimeState =
                            runtime.equalizerRuntimeState,
                        audioSessionId = runtime.audioSessionId,
                        isPlayerConnected = runtime.isPlayerConnected
                    )
                }
            }
        }
    }

    fun connect() {
        tracePerformance(PerformanceTraceNames.PLAYBACK_CONNECT) {
            musicPlayer.connect {
                isPlayerConnected = true

                if (librarySongs.isNotEmpty()) {
                    restoreOrAdoptPlayerState()
                }
            }
        }

        musicPlayer.onSongCompleted = {
            if (IntegratedDirectPlaybackBridge.directSelected) { isPlaying=false;currentPosition=duration } else handleSongCompleted()
        }

        musicPlayer.onPlaybackStateChanged = { playerIsPlaying ->
            // MediaController can mask intent asynchronously; native evidence owns Direct truth.
            if (!IntegratedDirectPlaybackBridge.directSelected) {
                val wasPlaying = isPlaying
                isPlaying = playerIsPlaying
                if (wasPlaying && !playerIsPlaying) {
                    savePlayerState()
                }
            }
        }

        musicPlayer.onCurrentSongChanged = { songId ->
            handleServiceSongChanged(songId)
        }

        musicPlayer.onTimelineChanged = {
            reconcileLogicalStateWithActiveQueue()
            _activeQueueTimelineRevision.update { revision -> revision + 1L }
        }
    }

    fun setReplayGainMode(mode: ReplayGainMode) {
        replayGainMode = mode
        _audioOutputState.update { state -> state.copy(replayGainMode = mode) }
        applyReplayGainForCurrentSong()
    }

    fun setLibrarySongs(songs: List<Song>) {
        librarySongs = songs

        if (isPlayerConnected) {
            restoreOrAdoptPlayerState()
        }
    }

    fun handleLibrarySongsChanged(updatedSongs: List<Song>) {
        librarySongs = updatedSongs
        val previousCurrentSong = currentSong
        val refreshedCurrentSong = previousCurrentSong?.let { song ->
            replacementSong(song, updatedSongs)
        }

        if (previousCurrentSong != null && refreshedCurrentSong == null) {
            musicPlayer.stop()
            musicPlayer.setVolume(1f)
            currentSong = null
            isPlaying = false
            currentPosition = 0
            duration = 0
            upcomingSongs = emptyList()
        } else if (refreshedCurrentSong != null) {
            currentSong = refreshedCurrentSong
        }

        tracePerformance(PerformanceTraceNames.PLAYBACK_QUEUE_REPLACEMENT) {
            playbackQueueManager.replaceQueue(
                replaceSongReferences(playbackQueue.toList(), updatedSongs)
            )
        }
        publishDerivedPlaybackState()
        playbackNavigationHistory.replacePreviousSongs(
            replaceSongReferences(playbackNavigationHistory.getPreviousSongs(), updatedSongs)
        )
        playbackNavigationHistory.replaceNextSongs(
            replaceSongReferences(playbackNavigationHistory.getNextSongs(), updatedSongs)
        )
        playbackContextSongs = replaceSongReferences(playbackContextSongs, updatedSongs)
        upcomingSongs = replaceSongReferences(upcomingSongs, updatedSongs)

        if (playbackContextSongs.isEmpty()) {
            playbackContextSongs = librarySongs
        }

        if (currentSong != null) {
            if (currentSong != previousCurrentSong) {
                tracePerformance(PerformanceTraceNames.PLAYBACK_METADATA_REPLACEMENT) {
                    musicPlayer.updateCurrentSongMetadata(requireNotNull(currentSong))
                }
            }
            syncServicePlaylistKeepingCurrent()
        }

        savePlayerState()
    }

    fun playSongsFromContext(
        playbackContext: List<Song>,
        shuffleMode: PlaybackShuffleMode
    ) {
        if (playbackContext.isEmpty()) {
            return
        }

        this.shuffleMode = shuffleMode
        playbackNavigationHistory.clearAll()

        val songToPlay = if (shuffleMode.usesDynamicSongShuffle && playbackContext.size > 1) {
            playbackContext[Random.nextInt(playbackContext.size)]
        } else {
            playbackContext.first()
        }

        playSelectedSong(
            song = songToPlay,
            playbackContext = playbackContext,
            addCurrentToHistory = false,
            clearForwardHistory = false,
            preserveSpecializedShuffleMode = true
        )
    }

    internal fun prepareExternalPlaybackSelection(
        song: Song,
        playbackContext: List<Song>
    ) {
        // MediaSession.Callback.onSetMediaItems is a resolver callback. The session applies the
        // returned playlist after the callback completes, so only stage logical controller state
        // here and never call MusicPlayer.setMediaItems/prepare/play from this path.
        if (
            shuffleMode == PlaybackShuffleMode.ALBUMS ||
            shuffleMode == PlaybackShuffleMode.ALBUMS_AND_SONGS
        ) {
            shuffleMode = PlaybackShuffleMode.OFF
        }
        pendingExternalPlaybackSelection = PendingExternalPlaybackSelection(
            selectedSongId = song.id,
            playbackContext = playbackContext.ifEmpty { listOf(song) }
        )
    }

    fun playSelectedSong(
        song: Song,
        playbackContext: List<Song>? = null,
        addCurrentToHistory: Boolean = true,
        clearForwardHistory: Boolean = true,
        preserveSpecializedShuffleMode: Boolean = false
    ) {
        if (IntegratedDirectPlaybackBridge.directSelected && !IntegratedDirectPlaybackBridge.canReplaceTimeline()) {
            IntegratedDirectPlaybackBridge.reject("Track replacement");return
        }
        val previousSong = currentSong

        if (playbackContext != null) {
            if (
                !preserveSpecializedShuffleMode &&
                (
                        shuffleMode == PlaybackShuffleMode.ALBUMS ||
                                shuffleMode == PlaybackShuffleMode.ALBUMS_AND_SONGS
                        )
            ) {
                shuffleMode = PlaybackShuffleMode.OFF
            }
            playbackNavigationHistory.clearAll()
        } else {
            if (addCurrentToHistory && previousSong != null && previousSong.id != song.id) {
                playbackNavigationHistory.addPreviousSong(previousSong)
            }

            if (clearForwardHistory) {
                playbackNavigationHistory.clearForwardHistory()
            }
        }

        playbackContextSongs = playbackContext ?: getPlaybackSourceSongs()

        startSongPlayback(
            song = song,
            playlist = buildPlaybackPlaylist(song),
            newPlaybackContextBaseSongs = playbackContext
        )
    }

    fun togglePlayPause() {
        if (IntegratedDirectPlaybackBridge.directSelected) { IntegratedDirectPlaybackBridge.togglePlayPause();return }
        if (musicPlayer.isPlayWhenReady()) {
            musicPlayer.pause()
            isPlaying = false
            savePlayerState()
        } else {
            musicPlayer.resume()
            isPlaying = true
        }
    }

    fun pausePlayback() {
        if (IntegratedDirectPlaybackBridge.directSelected) { IntegratedDirectPlaybackBridge.pause();return }
        musicPlayer.pause()
        isPlaying = false
        savePlayerState()
    }

    fun skipToPrevious() {
        if (IntegratedDirectPlaybackBridge.directSelected) { IntegratedDirectPlaybackBridge.previous();return }
        if (hasAuthoritativeActiveQueueTimeline()) {
            musicPlayer.skipToPrevious()
            return
        }
        if (musicPlayer.getCurrentPosition() > PREVIOUS_RESTART_THRESHOLD_MS) {
            seekTo(0)
            return
        }

        playPreviousSong()
    }

    fun skipToNext() {
        if (IntegratedDirectPlaybackBridge.directSelected) { IntegratedDirectPlaybackBridge.next();return }
        if (hasAuthoritativeActiveQueueTimeline()) {
            musicPlayer.skipToNext()
            return
        }
        playNextSong()
    }

    fun seekTo(position: Int) {
        if (IntegratedDirectPlaybackBridge.directSelected) { IntegratedDirectPlaybackBridge.seek(position.toLong());return }
        musicPlayer.seekTo(position)
        currentPosition = position
        savePlayerState()
    }

    fun getCurrentPositionForLyrics(): Long =
        musicPlayer.getCurrentPosition().coerceAtLeast(0).toLong()

    fun captureLyricsPosition(target: io.github.rsgarrido.sazanami.lyrics.SongLyricsIdentity): io.github.rsgarrido.sazanami.lyrics.LyricsPositionSnapshot {
        // Direct exposes a numeric libraryId, not qualified evidence for the confirmed native
        // source. Do not stamp it using a UI-selected item or an unconfirmed seek projection.
        val direct = IntegratedDirectPlaybackBridge.state.value
        if (direct.enabled || direct.switching != null) return io.github.rsgarrido.sazanami.lyrics.LyricsPositionSnapshot(
            target.trackKey, 0L, ready = false, direct = true, confirmed = false)
        return musicPlayer.captureLyricsPosition(target)
    }

    fun getActiveQueueId(): String? = PlaybackQueueRuntimeBridge.getActiveQueueId()

    suspend fun beginBackupRestore() {
        PlaybackQueueRuntimeBridge.beginBackupRestore()
    }

    suspend fun finishBackupRestore(databaseCommitted: Boolean) {
        PlaybackQueueRuntimeBridge.finishBackupRestore(databaseCommitted)
        if (databaseCommitted) {
            progressHandler.removeCallbacks(progressRunnable)
            pendingExternalPlaybackSelection = null
            pendingPersistentQueueSwitch = false
            adoptedPersistentQueueEntryId = null
            playbackQueueManager.replaceQueue(emptyList())
            playbackNavigationHistory.clearAll()
            playbackContextSongs = emptyList()
            upcomingSongs = emptyList()
            currentSong = null
            isPlaying = false
            currentPosition = 0
            duration = 0
            shuffleMode = PlaybackShuffleMode.OFF
            repeatMode = RepeatMode.OFF
            playerStateStorage.clearForBackupRestore()
        } else {
            adoptLivePlayerState()
        }
    }

    internal fun activeQueueEntryIds(): List<String> =
        PlaybackQueueRuntimeBridge.getActiveQueueSnapshot()
            ?.entries
            ?.map(LivePlaybackQueueItem::entryId)
            .orEmpty()

    internal fun activeQueueCurrentEntryId(): String? =
        PlaybackQueueRuntimeBridge.getActiveQueueSnapshot()?.currentEntryId

    private fun hasAuthoritativeActiveQueueTimeline(): Boolean =
        PlaybackQueueRuntimeBridge.getActiveQueueId() != null &&
            PlaybackQueueRuntimeBridge.getActiveQueueSnapshot()?.entries?.isNotEmpty() == true

    internal fun playbackContextSongsForPersistence(): List<Song> =
        playbackContextSongs.toList()

    suspend fun saveActiveQueue(): String? = PlaybackQueueRuntimeBridge.saveActiveQueue()

    suspend fun createQueueFromCurrent(): String? =
        PlaybackQueueRuntimeBridge.createQueueFromCurrent()

    suspend fun switchActiveQueue(queueId: String): Boolean {
        val switched = PlaybackQueueRuntimeBridge.switchActiveQueue(queueId)
        if (switched && pendingPersistentQueueSwitch) {
            adoptPersistentQueueSwitch(expectTimelineCallback = true)
        }
        return switched
    }

    suspend fun playInNewQueue(displayName: String, songs: List<Song>): String? {
        val queueId = PlaybackQueueRuntimeBridge.createAndActivateQueue(displayName, songs)
        if (queueId != null && pendingPersistentQueueSwitch) {
            adoptPersistentQueueSwitch(expectTimelineCallback = true)
        }
        return queueId
    }

    suspend fun createInactiveQueue(songs: List<Song>): String? =
        PlaybackQueueRuntimeBridge.createInactiveQueue(songs)

    suspend fun addToInactiveQueue(queueId: String, songs: List<Song>): Boolean =
        PlaybackQueueRuntimeBridge.appendToInactiveQueue(queueId, songs)

    suspend fun removeQueueEntry(queueId: String, entryId: String): Boolean {
        val removed = PlaybackQueueRuntimeBridge.removeQueueEntry(queueId, entryId)
        if (removed && queueId == getActiveQueueId()) {
            reconcileLogicalStateWithActiveQueue()
        }
        return removed
    }

    internal suspend fun removeQueueEntryForUndo(
        queueId: String,
        entryId: String
    ): PlaybackQueueEntryRemoval? {
        val removal = PlaybackQueueRuntimeBridge.removeQueueEntryForUndo(queueId, entryId)
        if (removal?.wasActive == true) {
            reconcileLogicalStateWithActiveQueue()
        }
        return removal
    }

    internal suspend fun undoRemoveQueueEntry(removal: PlaybackQueueEntryRemoval): Boolean {
        val restored = PlaybackQueueRuntimeBridge.undoRemoveQueueEntry(removal)
        if (restored && removal.wasActive) {
            reconcileLogicalStateWithActiveQueue()
        }
        return restored
    }

    suspend fun playQueueEntry(queueId: String, entryId: String): Boolean =
        PlaybackQueueRuntimeBridge.playQueueEntry(queueId, entryId)

    suspend fun reorderQueueEntry(
        queueId: String,
        entryId: String,
        toPlaybackOrder: Int
    ): Boolean = PlaybackQueueRuntimeBridge.reorderQueueEntry(
        queueId,
        entryId,
        toPlaybackOrder
    )

    internal fun preparePersistentQueueSwitch() {
        pendingExternalPlaybackSelection = null
        pendingPersistentQueueSwitch = true
        adoptedPersistentQueueEntryId = null
    }

    fun toggleShuffle() {
        if (IntegratedDirectPlaybackBridge.directSelected) {
            IntegratedDirectPlaybackBridge.shuffle(IntegratedDirectPlaybackBridge.state.value.queueShuffle!=true);return
        }
        setSongShuffleEnabled(shuffleMode == PlaybackShuffleMode.OFF)
    }

    fun setSongShuffleEnabled(enabled: Boolean) {
        if(IntegratedDirectPlaybackBridge.directSelected) { IntegratedDirectPlaybackBridge.shuffle(enabled);return }
        val target = if (enabled) PlaybackShuffleMode.SONGS else PlaybackShuffleMode.OFF
        if (shuffleMode == target) return
        val previousMode = shuffleMode
        reconcileLogicalStateWithActiveQueue()
        shuffleMode = target
        playbackNavigationHistory.clearAll()
        val preservesSpecializedArtistShuffle =
            previousMode == PlaybackShuffleMode.ALBUMS ||
                previousMode == PlaybackShuffleMode.ALBUMS_AND_SONGS
        val appliedStableOrder = !preservesSpecializedArtistShuffle &&
            applyStableSongShuffleOrder(enabled)
        if (appliedStableOrder) {
            musicPlayer.synchronizeNavigationPolicy(
                shuffleEnabled = enabled,
                repeatMode = repeatMode,
                origin = ControllerSynchronizationOrigin.EXTERNAL
            )
        } else {
            syncServicePlaylistKeepingCurrent(preserveExistingShuffleOrder = false)
        }
        savePlayerState()
        persistActiveQueueStructure()
    }

    private fun applyStableSongShuffleOrder(enabled: Boolean): Boolean {
        val snapshot = PlaybackQueueRuntimeBridge.getActiveQueueSnapshot() ?: return false
        val currentEntryId = snapshot.currentEntryId ?: return false
        val timelineEntryIds = snapshot.entries.map(LivePlaybackQueueItem::entryId)
        if (
            timelineEntryIds.size != snapshot.baseEntryIds.size ||
            timelineEntryIds.toSet() != snapshot.baseEntryIds.toSet()
        ) {
            return false
        }
        val live = musicPlayer.adoptLiveSession(librarySongs) ?: return false
        if (live.playlist.size != timelineEntryIds.size) return false

        val queuedEntryIds = queuedEntryIdsForShuffle(snapshot)
        val targetEntryIds = buildSongShufflePlaybackOrder(
            baseEntryIds = snapshot.baseEntryIds,
            currentEntryId = currentEntryId,
            queuedEntryIds = queuedEntryIds,
            shuffleEnabled = enabled
        ) ?: return false
        val songByEntryId = timelineEntryIds.zip(live.playlist).toMap()
        val targetSongs = targetEntryIds.map { entryId ->
            songByEntryId[entryId] ?: return false
        }

        if (!musicPlayer.reorderTimelineKeepingCurrent(targetEntryIds)) return false

        val currentTargetIndex = targetEntryIds.indexOf(currentEntryId)
        playbackNavigationHistory.replacePreviousSongs(targetSongs.take(currentTargetIndex))
        upcomingSongs = targetSongs.drop(currentTargetIndex + 1)
        return true
    }

    private fun queuedEntryIdsForShuffle(
        snapshot: LivePlaybackQueueSnapshot
    ): List<String> {
        if (playbackQueue.isEmpty()) return emptyList()
        val currentIndex = snapshot.entries.indexOfFirst { item ->
            item.entryId == snapshot.currentEntryId
        }
        if (currentIndex < 0) return emptyList()

        val unmatchedUpcoming = snapshot.entries.drop(currentIndex + 1).toMutableList()
        return buildList {
            playbackQueue.forEach { queuedSong ->
                val matchIndex = unmatchedUpcoming.indexOfFirst { item ->
                    item.evidence.referenceKey == queuedSong.membershipKey()
                }
                if (matchIndex >= 0) {
                    add(unmatchedUpcoming.removeAt(matchIndex).entryId)
                }
            }
        }
    }

    fun cycleRepeatMode() {
        if (IntegratedDirectPlaybackBridge.directSelected) {
            val repeat = IntegratedDirectPlaybackBridge.state.value.queueRepeat
            val next = repeat?.let { RepeatMode.fromMedia3(it).next() } ?: RepeatMode.OFF
            IntegratedDirectPlaybackBridge.repeat(next.toMedia3())
            return
        }
        val mode = repeatMode.next()
        repeatMode = mode
        musicPlayer.synchronizeNavigationPolicy(
            shuffleEnabled = shuffleMode.usesDynamicSongShuffle,
            repeatMode = repeatMode,
            origin = ControllerSynchronizationOrigin.EXTERNAL
        )
        savePlayerState()
    }

    internal fun adoptServiceSongShuffleMode(mode: PlaybackShuffleMode) {
        if (shuffleMode == mode) return
        shuffleMode = mode
        playbackNavigationHistory.clearForwardHistory()
        reconcileLogicalStateWithActiveQueue()
        publishDerivedPlaybackState()
    }

    internal fun adoptServiceRepeatMode(mode: RepeatMode) {
        _uiState.update { it.copy(repeatMode = mode) }
    }

    fun addSongToQueue(song: Song) {
        if(enqueueDirect(listOf(song),false)) return
        playbackQueueManager.addSongToQueue(song)
        syncServicePlaylistKeepingCurrent()
        savePlayerState()
        persistActiveQueueStructure()
    }

    fun addSongToPlayNext(song: Song) {
        if(enqueueDirect(listOf(song),true)) return
        playbackQueueManager.addSongToPlayNext(song)
        syncServicePlaylistKeepingCurrent()
        savePlayerState()
        persistActiveQueueStructure()
    }

    fun removeSongFromQueue(index: Int) {
        if(IntegratedDirectPlaybackBridge.directSelected) { IntegratedDirectPlaybackBridge.reject("Use Queue Hub occurrence editing");return }
        if (playbackQueueManager.removeSongFromQueue(index)) {
            syncServicePlaylistKeepingCurrent()
            savePlayerState()
            persistActiveQueueStructure()
        }
    }

    fun moveQueuedSongUp(index: Int) {
        if(IntegratedDirectPlaybackBridge.directSelected) { IntegratedDirectPlaybackBridge.reject("Use Queue Hub occurrence editing");return }
        if (playbackQueueManager.moveQueuedSongUp(index)) {
            syncServicePlaylistKeepingCurrent()
            savePlayerState()
            persistActiveQueueStructure()
        }
    }

    fun moveQueuedSongDown(index: Int) {
        if(IntegratedDirectPlaybackBridge.directSelected) { IntegratedDirectPlaybackBridge.reject("Use Queue Hub occurrence editing");return }
        if (playbackQueueManager.moveQueuedSongDown(index)) {
            syncServicePlaylistKeepingCurrent()
            savePlayerState()
            persistActiveQueueStructure()
        }
    }

    fun clearQueue() {
        if(IntegratedDirectPlaybackBridge.directSelected) { IntegratedDirectPlaybackBridge.reject("Use Queue Hub occurrence editing");return }
        if (playbackQueueManager.clearQueue()) {
            syncServicePlaylistKeepingCurrent()
            savePlayerState()
            persistActiveQueueStructure()
        }
    }

    fun addSongsToPlayNext(songs: List<Song>) {
        if(enqueueDirect(songs,true)) return
        if (playbackQueueManager.addSongsToPlayNext(songs)) {
            syncServicePlaylistKeepingCurrent()
            savePlayerState()
            persistActiveQueueStructure()
        }
    }

    fun addSongsToQueue(songs: List<Song>) {
        if(enqueueDirect(songs,false)) return
        if (playbackQueueManager.addSongsToQueue(songs)) {
            syncServicePlaylistKeepingCurrent()
            savePlayerState()
            persistActiveQueueStructure()
        }
    }

    fun removeFirstMatchingSongsFromQueue(songs: List<Song>) {
        if(IntegratedDirectPlaybackBridge.directSelected) { IntegratedDirectPlaybackBridge.reject("Use Queue Hub occurrence editing");return }
        if (playbackQueueManager.removeFirstMatchingSongsFromQueue(songs)) {
            syncServicePlaylistKeepingCurrent()
            savePlayerState()
            persistActiveQueueStructure()
        }
    }

    private fun enqueueDirect(songs: List<Song>,playNext: Boolean): Boolean {
        if(!IntegratedDirectPlaybackBridge.directSelected) return false
        coroutineScope.launch { PlaybackQueueRuntimeBridge.enqueueSongs(songs,playNext) }
        return true
    }

    fun removeLastMatchingSongsFromQueue(songs: List<Song>) {
        if(IntegratedDirectPlaybackBridge.directSelected) { IntegratedDirectPlaybackBridge.reject("Use Queue Hub occurrence editing");return }
        if (playbackQueueManager.removeLastMatchingSongsFromQueue(songs)) {
            syncServicePlaylistKeepingCurrent()
            savePlayerState()
            persistActiveQueueStructure()
        }
    }

    fun removeLastMatchingSongFromQueue(song: Song) {
        if(IntegratedDirectPlaybackBridge.directSelected) { IntegratedDirectPlaybackBridge.reject("Use Queue Hub occurrence editing");return }
        if (playbackQueueManager.removeLastMatchingSongFromQueue(song)) {
            syncServicePlaylistKeepingCurrent()
            savePlayerState()
            persistActiveQueueStructure()
        }
    }

    fun removeFirstMatchingSongFromQueue(song: Song) {
        if(IntegratedDirectPlaybackBridge.directSelected) { IntegratedDirectPlaybackBridge.reject("Use Queue Hub occurrence editing");return }
        if (playbackQueueManager.removeFirstMatchingSongFromQueue(song)) {
            syncServicePlaylistKeepingCurrent()
            savePlayerState()
            persistActiveQueueStructure()
        }
    }

    fun savePlayerState() {
        // Direct queues checkpoint through the service; keep the pre-Direct Android preferences.
        if (IntegratedDirectPlaybackBridge.directSelected) return
        playerStateStorage.saveState(
            currentSongId = currentSong?.id,
            currentPosition = musicPlayer.getCurrentPosition(),
            shuffleMode = shuffleMode,
            repeatMode = repeatMode,
            previousSongIds = playbackNavigationHistory.getPreviousSongIds(),
            nextSongIds = playbackNavigationHistory.getNextSongIds(),
            queueSongIds = playbackQueueManager.getQueuedSongIds(),
            playbackContextSongIds = playbackContextSongs.map { song -> song.id }
        )
        checkpointPolicy.recordCheckpoint(SystemClock.elapsedRealtime())
    }

    fun release() {
        advancedAudioRuntimeCollectionJob?.cancel()
        advancedAudioRuntimeCollectionJob = null
        savePlayerState()
        progressHandler.removeCallbacks(progressRunnable)
        musicPlayer.release()
        upcomingSongsValue = emptyList()
        _progressState.value = PlaybackProgressUiState.Empty
        _audioOutputState.value = AudioOutputUiState()
        _uiState.value = PlaybackUiState.Disconnected.copy(
            isShuffleEnabled = isShuffleEnabled,
            repeatMode = repeatMode
        )
        PlaybackLibraryBridge.unregister(this)
    }

    internal fun useServiceQueueForWidgetLaunch() {
        if (currentSong == null) useServiceQueueOnStartup = true
    }

    private fun restoreOrAdoptPlayerState() {
        val direct = IntegratedDirectPlaybackBridge.state.value
        if (direct.enabled) {
            projectDirectPlayback(direct)
            return
        }
        // Android Auto, Assistant, notifications, or Bluetooth may have started the service before
        // the phone UI exists. In that case the live Media3 session is authoritative; restoring the
        // persisted snapshot over it would rebuild the active decoder and briefly interrupt audio.
        if (adoptLivePlayerState()) {
            useServiceQueueOnStartup = false
            return
        }
        if (useServiceQueueOnStartup) return

        musicPlayer.setShuffleEnabled(shuffleMode.usesDynamicSongShuffle)
        musicPlayer.setRepeatMode(repeatMode)
        restorePlayerState()
    }

    private fun adoptLivePlayerState(): Boolean {
        val live = musicPlayer.adoptLiveSession(librarySongs) ?: return false
        val songsById = librarySongs.associateBy(Song::id)

        currentSong = live.currentSong
        currentPosition = live.currentPosition
        duration = live.duration
        isPlaying = live.isPlaying

        shuffleMode = playerStateStorage.getShuffleMode()
        repeatMode = live.repeatMode

        val persistedContext = playerStateStorage.getPlaybackContextSongIds()
            .mapNotNull(songsById::get)
        playbackContextSongs = persistedContext
            .takeIf { context ->
                context.any { song -> song.id == live.currentSong.id }
            }
            ?: live.playlist

        playbackQueueManager.replaceQueue(
            playerStateStorage.getQueueSongIds().mapNotNull(songsById::get)
        )
        playbackNavigationHistory.replacePreviousSongs(
            playerStateStorage.getPreviousSongIds().mapNotNull(songsById::get)
        )
        playbackNavigationHistory.replaceNextSongs(
            playerStateStorage.getNextSongIds().mapNotNull(songsById::get)
        )
        upcomingSongs = live.upcomingSongs

        applyReplayGainForCurrentSong()
        startProgressUpdates()
        return true
    }

    private fun restorePlayerState() {
        val savedSongId = playerStateStorage.getCurrentSongId() ?: return

        val restoredSong = librarySongs.firstOrNull { song ->
            song.id == savedSongId
        }
        if (restoredSong == null) {
            val songsById = librarySongs.associateBy { song -> song.id }
            playbackQueueManager.replaceQueue(
                playerStateStorage.getQueueSongIds().mapNotNull(songsById::get)
            )
            playbackNavigationHistory.replacePreviousSongs(
                playerStateStorage.getPreviousSongIds().mapNotNull(songsById::get)
            )
            playbackNavigationHistory.replaceNextSongs(
                playerStateStorage.getNextSongIds().mapNotNull(songsById::get)
            )
            playbackContextSongs = playerStateStorage.getPlaybackContextSongIds()
                .mapNotNull(songsById::get)
                .ifEmpty { librarySongs }
            savePlayerState()
            return
        }

        currentSong = restoredSong
        duration = restoredSong.duration.coerceIn(0L, Int.MAX_VALUE.toLong()).toInt()
        currentPosition = playerStateStorage.getCurrentPosition().coerceIn(0, duration)
        isPlaying = false

        shuffleMode = playerStateStorage.getShuffleMode()
        repeatMode = playerStateStorage.getRepeatMode()

        val restoredPlaybackContextSongs = playerStateStorage
            .getPlaybackContextSongIds()
            .mapNotNull { savedId ->
                librarySongs.firstOrNull { song -> song.id == savedId }
            }

        playbackContextSongs = if (restoredPlaybackContextSongs.isNotEmpty()) {
            restoredPlaybackContextSongs
        } else {
            librarySongs
        }

        playbackQueueManager.replaceQueue(
            playerStateStorage.getQueueSongIds().mapNotNull { savedId ->
                librarySongs.firstOrNull { song -> song.id == savedId }
            }
        )

        playbackNavigationHistory.replacePreviousSongs(
            playerStateStorage.getPreviousSongIds().mapNotNull { savedId ->
                librarySongs.firstOrNull { song -> song.id == savedId }
            }
        )

        playbackNavigationHistory.replaceNextSongs(
            playerStateStorage.getNextSongIds().mapNotNull { savedId ->
                librarySongs.firstOrNull { song -> song.id == savedId }
            }
        )

        musicPlayer.playSong(
            song = restoredSong,
            shouldStart = false,
            startPosition = currentPosition,
            playlist = buildPlaybackPlaylist(restoredSong)
        )

        musicPlayer.setShuffleEnabled(shuffleMode.usesDynamicSongShuffle)
        musicPlayer.setRepeatMode(repeatMode)
        applyReplayGainForCurrentSong()

        startProgressUpdates()
    }

    private fun playNextSong() {
        val playbackSourceSongs = getPlaybackSourceSongs()

        if (playbackSourceSongs.isEmpty()) {
            return
        }

        val nextHistorySong = playbackNavigationHistory.popNextSong()

        if (nextHistorySong != null) {
            playNavigationSong(
                song = nextHistorySong,
                orderedUpcomingSongs = upcomingSongs.removeFirstMatching(nextHistorySong),
                addCurrentToHistory = true,
                clearForwardHistory = false
            )
            return
        }

        if (playNextQueuedSong()) {
            return
        }

        val nextUpcomingSong = upcomingSongs.firstOrNull()

        if (nextUpcomingSong != null) {
            playNavigationSong(
                song = nextUpcomingSong,
                orderedUpcomingSongs = upcomingSongs.drop(1),
                addCurrentToHistory = true,
                clearForwardHistory = true
            )
            return
        }

        if (repeatMode != RepeatMode.ALL) {
            return
        }

        val repeatedUpcomingSongs = refreshUpcomingSongs(
            startSong = currentSong ?: return,
            preserveExistingShuffleOrder = false
        )

        val repeatedNextSong = repeatedUpcomingSongs.firstOrNull()

        if (repeatedNextSong == null) {
            currentSong?.let { song ->
                playNavigationSong(
                    song = song,
                    orderedUpcomingSongs = emptyList(),
                    addCurrentToHistory = false,
                    clearForwardHistory = false
                )
            }
            return
        }

        playNavigationSong(
            song = repeatedNextSong,
            orderedUpcomingSongs = repeatedUpcomingSongs.drop(1),
            addCurrentToHistory = true,
            clearForwardHistory = true
        )
    }

    private fun playPreviousSong() {
        val departedSong = currentSong ?: return
        val previousSong = playbackNavigationHistory
            .popPreviousSongAndPushCurrent(departedSong)
            ?: return

        playNavigationSong(
            song = previousSong,
            orderedUpcomingSongs = listOf(departedSong) + upcomingSongs,
            addCurrentToHistory = false,
            clearForwardHistory = false
        )
    }

    private fun playNextQueuedSong(): Boolean {
        val nextQueuedSong = playbackQueueManager.removeNextQueuedSong()
            ?: return false

        playNavigationSong(
            song = nextQueuedSong,
            orderedUpcomingSongs = upcomingSongs.removeFirstMatching(nextQueuedSong),
            addCurrentToHistory = true,
            clearForwardHistory = true
        )

        savePlayerState()

        return true
    }

    private fun handleSongCompleted() {
        if (IntegratedDirectPlaybackBridge.directSelected) return
        val playbackSourceSongs = getPlaybackSourceSongs()

        when (repeatMode) {
            RepeatMode.ONE -> {
                currentSong?.let { song ->
                    playNavigationSong(
                        song = song,
                        orderedUpcomingSongs = upcomingSongs,
                        addCurrentToHistory = false,
                        clearForwardHistory = false
                    )
                }
            }

            RepeatMode.ALL -> {
                playNextSong()
            }

            RepeatMode.OFF -> {
                if (isShuffleEnabled) {
                    playNextSong()
                    return
                }

                val currentIndex = playbackSourceSongs.indexOfFirst { song ->
                    song.id == currentSong?.id
                }

                if (currentIndex == playbackSourceSongs.lastIndex) {
                    isPlaying = false
                    currentPosition = duration
                    savePlayerState()
                } else {
                    playNextSong()
                }
            }
        }
    }

    private fun handleServiceSongChanged(songId: Long?) {
        val direct = IntegratedDirectPlaybackBridge.state.value
        if (direct.enabled) {
            projectDirectPlayback(direct)
            return
        }
        adoptedPersistentQueueEntryId?.let { adoptedEntryId ->
            adoptedPersistentQueueEntryId = null
            if (musicPlayer.currentItemInstanceId() == adoptedEntryId) return
        }
        if (pendingPersistentQueueSwitch) {
            adoptPersistentQueueSwitch(expectTimelineCallback = false)
            return
        }
        if (useServiceQueueOnStartup) {
            if (adoptLivePlayerState()) useServiceQueueOnStartup = false
            return
        }

        if (hasAuthoritativeActiveQueueTimeline()) {
            val live = musicPlayer.adoptLiveSession(librarySongs) ?: return
            currentSong = live.currentSong
            currentPosition = live.currentPosition
            duration = live.duration
            isPlaying = live.isPlaying
            repeatMode = live.repeatMode
            synchronizeNavigationHistoryWithLiveTimeline(live)
            reconcileLogicalStateWithActiveQueue(live)
            applyReplayGainForCurrentSong()
            startProgressUpdates()
            savePlayerState()
            persistActiveQueueStructure()
            return
        }

        val newSong = librarySongs.firstOrNull { song ->
            song.id == songId
        } ?: return

        val pendingExternal = pendingExternalPlaybackSelection
            ?.takeIf { pending -> pending.selectedSongId == newSong.id }
        if (pendingExternal != null) {
            pendingExternalPlaybackSelection = null
            playbackNavigationHistory.clearAll()
            playbackQueueManager.replaceQueue(emptyList())
            playbackContextSongs = pendingExternal.playbackContext

            val live = musicPlayer.adoptLiveSession(librarySongs)
            currentSong = newSong
            currentPosition = live?.currentPosition ?: musicPlayer.getCurrentPosition()
            duration = live?.duration ?: newSong.duration
                .coerceIn(0L, Int.MAX_VALUE.toLong())
                .toInt()
            isPlaying = live?.isPlaying ?: musicPlayer.isPlaying()
            upcomingSongs = live?.upcomingSongs ?: pendingExternal.playbackContext
                .dropWhile { song -> song.id != newSong.id }
                .drop(1)

            musicPlayer.synchronizeNavigationPolicy(
                shuffleEnabled = shuffleMode.usesDynamicSongShuffle,
                repeatMode = repeatMode,
                origin = ControllerSynchronizationOrigin.EXTERNAL
            )
            applyReplayGainForCurrentSong()
            startProgressUpdates()
            savePlayerState()
            return
        }

        if (currentSong?.id == newSong.id) {
            musicPlayer.synchronizeNavigationPolicy(
                shuffleEnabled = shuffleMode.usesDynamicSongShuffle,
                repeatMode = repeatMode,
                origin =
                    ControllerSynchronizationOrigin.CROSSFADE_HANDOFF_INTERNAL
            )
            applyReplayGainForCurrentSong()
            return
        }

        currentSong?.let { previousSong ->
            playbackNavigationHistory.addPreviousSong(previousSong)
            playbackNavigationHistory.clearForwardHistory()
        }

        currentSong = newSong
        currentPosition = musicPlayer.getCurrentPosition()
        duration = newSong.duration.toInt()
        isPlaying = musicPlayer.isPlaying()

        if (playbackQueue.firstOrNull()?.id == newSong.id) {
            playbackQueue.removeAt(0)
        }

        syncServicePlaylistKeepingCurrent(
            playlistSynchronizationOrigin =
                ControllerSynchronizationOrigin.CROSSFADE_HANDOFF_INTERNAL
        )
        applyReplayGainForCurrentSong()

        startProgressUpdates()
        savePlayerState()
    }

    private fun persistActiveQueueStructure() {
        coroutineScope.launch {
            PlaybackQueueRuntimeBridge.saveActiveQueue()
        }
    }

    private fun adoptPersistentQueueSwitch(expectTimelineCallback: Boolean) {
        pendingPersistentQueueSwitch = false
        if(IntegratedDirectPlaybackBridge.directSelected) {
            val snapshot=PlaybackQueueRuntimeBridge.getActiveQueueSnapshot() ?: return
            val songs=librarySongs.associateBy { it.id }
            val timelineSongs=snapshot.entries.mapNotNull { it.evidence.reference.mediaStoreId?.let(songs::get) }
            if(timelineSongs.size==snapshot.entries.size)
                playbackContextSongs=baseOrderedActiveQueueSongs(timelineSongs,snapshot.entries.map { it.entryId },snapshot.baseEntryIds)
            projectDirectPlayback(IntegratedDirectPlaybackBridge.state.value)
            return
        }
        val live = musicPlayer.adoptLiveSession(librarySongs) ?: return
        adoptedPersistentQueueEntryId = musicPlayer.currentItemInstanceId()
            .takeIf { expectTimelineCallback }
        val songsById = librarySongs.associateBy(Song::id)
        currentSong = live.currentSong
        currentPosition = live.currentPosition
        duration = live.duration
        isPlaying = live.isPlaying
        shuffleMode = playerStateStorage.getShuffleMode()
        repeatMode = live.repeatMode
        playbackContextSongs = playerStateStorage.getPlaybackContextSongIds()
            .mapNotNull(songsById::get)
            .ifEmpty { live.playlist }
        synchronizeNavigationHistoryWithLiveTimeline(live)
        playbackQueueManager.replaceQueue(emptyList())
        upcomingSongs = live.upcomingSongs
        applyReplayGainForCurrentSong()
        startProgressUpdates()
        savePlayerState()
    }

    private fun synchronizeNavigationHistoryWithLiveTimeline(live: LivePlaybackSnapshot) {
        playbackNavigationHistory.replacePreviousSongs(
            live.playlist.take(live.currentPlaylistIndex)
        )
        playbackNavigationHistory.replaceNextSongs(live.upcomingSongs.asReversed())
    }

    private fun reconcileLogicalStateWithActiveQueue(
        suppliedLive: LivePlaybackSnapshot? = null
    ) {
        if (!hasAuthoritativeActiveQueueTimeline()) return
        val snapshot = PlaybackQueueRuntimeBridge.getActiveQueueSnapshot() ?: return
        val snapshotEntryIds = snapshot.entries.map(LivePlaybackQueueItem::entryId)
        val controllerEntryIds = musicPlayer.currentTimelineEntryIds() ?: return
        if (!activeQueueTimelinesMatch(controllerEntryIds, snapshotEntryIds)) return
        val live = suppliedLive ?: musicPlayer.adoptLiveSession(librarySongs) ?: return
        playbackContextSongs = baseOrderedActiveQueueSongs(
            timelineSongs = live.playlist,
            timelineEntryIds = snapshotEntryIds,
            baseEntryIds = snapshot.baseEntryIds
        )
        playbackQueueManager.replaceQueue(emptyList())
        upcomingSongs = live.upcomingSongs
    }

    private fun startProgressUpdates() {
        progressHandler.removeCallbacks(progressRunnable)
        progressHandler.post(progressRunnable)
    }

    private fun buildPlaybackPlaylist(startSong: Song): List<Song> {
        val refreshedUpcomingSongs = refreshUpcomingSongs(
            startSong = startSong,
            preserveExistingShuffleOrder = false
        )

        return listOf(startSong) + refreshedUpcomingSongs
    }

    private fun playNavigationSong(
        song: Song,
        orderedUpcomingSongs: List<Song>,
        addCurrentToHistory: Boolean,
        clearForwardHistory: Boolean
    ) {
        val previousSong = currentSong

        if (addCurrentToHistory && previousSong != null && previousSong.id != song.id) {
            playbackNavigationHistory.addPreviousSong(previousSong)
        }

        if (clearForwardHistory) {
            playbackNavigationHistory.clearForwardHistory()
        }

        upcomingSongs = orderedUpcomingSongs

        startSongPlayback(
            song = song,
            playlist = listOf(song) + orderedUpcomingSongs
        )
    }

    private fun startSongPlayback(
        song: Song,
        playlist: List<Song>,
        newPlaybackContextBaseSongs: List<Song>? = null
    ) {
        // Direct publishes its own selected source and position; dispatch is not native readiness.
        if(!IntegratedDirectPlaybackBridge.directSelected) {
            currentSong = song
            isPlaying = true
            currentPosition = 0
            duration = song.duration.toInt()
        }

        musicPlayer.playSong(
            song = song,
            playlist = playlist,
            canonicalBaseSongs = newPlaybackContextBaseSongs
        )

        musicPlayer.setShuffleEnabled(shuffleMode.usesDynamicSongShuffle)
        musicPlayer.setRepeatMode(repeatMode)
        applyReplayGainForCurrentSong()

        startProgressUpdates()
        savePlayerState()
    }

    private fun List<Song>.removeFirstMatching(song: Song): List<Song> {
        val matchingIndex = indexOfFirst { candidate ->
            candidate.id == song.id
        }

        if (matchingIndex == -1) {
            return this
        }

        return take(matchingIndex) + drop(matchingIndex + 1)
    }

    private fun refreshUpcomingSongs(
        startSong: Song,
        preserveExistingShuffleOrder: Boolean
    ): List<Song> {
        val selectionShuffleMode=if(IntegratedDirectPlaybackBridge.directSelected) {
            if(IntegratedDirectPlaybackBridge.state.value.queueShuffle==true) PlaybackShuffleMode.SONGS else PlaybackShuffleMode.OFF
        } else shuffleMode
        val refreshedUpcomingSongs = upcomingPlaylistBuilder.buildUpcomingPlaylistAfterCurrent(
            startSong = startSong,
            playbackSourceSongs = getPlaybackSourceSongs(),
            queuedSongsAfterCurrent = playbackQueueManager.getQueuedSongsAfterCurrent(
                currentSongId = startSong.id
            ),
            currentUpcomingSongs = upcomingSongs,
            shuffleMode = selectionShuffleMode,
            repeatMode = repeatMode,
            preserveExistingShuffleOrder = preserveExistingShuffleOrder
        )

        upcomingSongs = refreshedUpcomingSongs

        return refreshedUpcomingSongs
    }

    private fun syncServicePlaylistKeepingCurrent(
        preserveExistingShuffleOrder: Boolean = true,
        playlistSynchronizationOrigin: ControllerSynchronizationOrigin =
            ControllerSynchronizationOrigin.EXTERNAL
    ) {
        publishDerivedPlaybackState()
        val song = currentSong ?: return

        val refreshedUpcomingSongs = refreshUpcomingSongs(
            startSong = song,
            preserveExistingShuffleOrder = preserveExistingShuffleOrder
        )

        musicPlayer.updateUpcomingPlaylist(
            upcomingSongs = refreshedUpcomingSongs,
            origin = playlistSynchronizationOrigin
        )

        musicPlayer.synchronizeNavigationPolicy(
            shuffleEnabled = shuffleMode.usesDynamicSongShuffle,
            repeatMode = repeatMode,
            origin = playlistSynchronizationOrigin
        )
    }

    private fun applyReplayGainForCurrentSong() {
        if (IntegratedDirectPlaybackBridge.directSelected) { replayGainRequestId+=1;return }
        val song = currentSong
        val requestedMode = replayGainMode

        replayGainRequestId += 1
        val requestId = replayGainRequestId

        if (song == null || requestedMode == ReplayGainMode.OFF) {
            musicPlayer.setVolume(1f)
            _audioOutputState.update { state ->
                state.copy(replayGainDb = null, appliedVolumeMultiplier = 1f)
            }
            return
        }

        val requestedIsAlbumPlaybackContext = isAlbumPlaybackContextForSong(song)

        musicPlayer.setVolume(1f)
        _audioOutputState.update { state ->
            state.copy(replayGainDb = null, appliedVolumeMultiplier = 1f)
        }

        coroutineScope.launch {
            val replayGainInfo = replayGainRepository.getReplayGainInfo(song)

            val volumeMultiplier = replayGainVolumeMultiplier(
                replayGainInfo = replayGainInfo,
                replayGainMode = requestedMode,
                isAlbumPlaybackContext = requestedIsAlbumPlaybackContext
            )
            val gainDb = selectReplayGainDb(
                replayGainInfo = replayGainInfo,
                replayGainMode = requestedMode,
                isAlbumPlaybackContext = requestedIsAlbumPlaybackContext
            )

            val isStillCurrentRequest = replayGainRequestId == requestId
            val isStillSameSong = currentSong?.id == song.id
            val isStillSameMode = replayGainMode == requestedMode
            val isStillSamePlaybackContext =
                isAlbumPlaybackContextForSong(song) == requestedIsAlbumPlaybackContext

            if (
                isStillCurrentRequest &&
                isStillSameSong &&
                isStillSameMode &&
                isStillSamePlaybackContext
            ) {
                musicPlayer.setVolume(volumeMultiplier)
                _audioOutputState.update { state ->
                    state.copy(
                        replayGainDb = gainDb,
                        appliedVolumeMultiplier = volumeMultiplier
                    )
                }
            }
        }
    }

    /** Prepares a target-scoped baseline without changing the current logical player's volume. */
    internal fun prepareReplayGainBaseline(
        songId: Long,
        onPrepared: (Float) -> Unit
    ): Boolean {
        val song = sequenceOf(
            playbackContextSongs,
            playbackQueue.toList(),
            upcomingSongsValue,
            librarySongs
        ).flatten().firstOrNull { candidate -> candidate.id == songId }
            ?: return false
        val requestedMode = replayGainMode
        val requestedIsAlbumPlaybackContext = isAlbumPlaybackContextForSong(song)
        if (requestedMode == ReplayGainMode.OFF) {
            onPrepared(1f)
            return true
        }

        coroutineScope.launch {
            val replayGainInfo = runCatching {
                replayGainRepository.getReplayGainInfo(song)
            }.getOrNull() ?: return@launch
            val volumeMultiplier = replayGainVolumeMultiplier(
                replayGainInfo = replayGainInfo,
                replayGainMode = requestedMode,
                isAlbumPlaybackContext = requestedIsAlbumPlaybackContext
            )
            if (
                replayGainMode == requestedMode &&
                isAlbumPlaybackContextForSong(song) ==
                requestedIsAlbumPlaybackContext
            ) {
                onPrepared(volumeMultiplier)
            }
        }
        return true
    }

    private fun isAlbumPlaybackContextForSong(song: Song): Boolean {
        if (playbackContextSongs.size <= 1) return false
        if (playbackContextSongs.none { contextSong -> contextSong.id == song.id }) return false

        val currentAlbumTitle = song.album.ifBlank { "Unknown Album" }
        if (playbackContextSongs.any { contextSong ->
                !contextSong.album.ifBlank { "Unknown Album" }
                    .equals(currentAlbumTitle, ignoreCase = true)
            }
        ) {
            return false
        }

        val folderGroups = playbackContextSongs.groupBy(Song::folderPath)
        if (folderGroups.size == 1) return true

        val normalizedParents = folderGroups.keys
            .map { path ->
                path.trim()
                    .replace('\\', '/')
                    .trimEnd('/')
                    .substringBeforeLast('/', missingDelimiterValue = "")
                    .lowercase(Locale.ROOT)
            }
            .distinct()
        if (normalizedParents.size != 1 || normalizedParents.single().isBlank()) return false

        val folderDiscNumbers = folderGroups.values.map { folderSongs ->
            folderSongs.mapNotNull(Song::knownDiscNumber).distinct().singleOrNull()
        }
        if (folderDiscNumbers.any { it == null }) return false
        if (folderDiscNumbers.filterNotNull().distinct().size != folderGroups.size) return false

        val artistEvidence = folderGroups.values.mapNotNull(::albumPlaybackArtistEvidence).distinct()
        return artistEvidence.size <= 1
    }

    private fun albumPlaybackArtistEvidence(songs: List<Song>): String? {
        val albumArtists = songs.map { it.albumArtist.trim() }
            .filter { it.isNotBlank() && !it.equals("Unknown Artist", ignoreCase = true) }
            .distinctBy { it.lowercase(Locale.ROOT) }
        if (albumArtists.size == 1) return albumArtists.single().lowercase(Locale.ROOT)

        val trackArtists = songs.map { it.artist.trim() }
            .filter { it.isNotBlank() && !it.equals("Unknown Artist", ignoreCase = true) }
            .distinctBy { it.lowercase(Locale.ROOT) }
        return trackArtists.singleOrNull()?.lowercase(Locale.ROOT)
    }

    private fun getPlaybackSourceSongs(): List<Song> {
        return if (playbackContextSongs.isNotEmpty()) {
            playbackContextSongs
        } else {
            librarySongs
        }
    }

    companion object {
        private const val PREVIOUS_RESTART_THRESHOLD_MS = 3_000
    }
}

internal fun activeQueueTimelinesMatch(
    controllerEntryIds: List<String>,
    serviceEntryIds: List<String>
): Boolean = controllerEntryIds.isNotEmpty() && controllerEntryIds == serviceEntryIds

internal fun baseOrderedActiveQueueSongs(
    timelineSongs: List<Song>,
    timelineEntryIds: List<String>,
    baseEntryIds: List<String>
): List<Song> {
    if (
        timelineSongs.size != timelineEntryIds.size ||
        timelineEntryIds.toSet().size != timelineEntryIds.size
    ) {
        return timelineSongs
    }

    val songsByEntryId = timelineEntryIds.zip(timelineSongs).toMap()
    val normalizedBaseIds = buildList {
        addAll(baseEntryIds.filter(songsByEntryId::containsKey).distinct())
        addAll(timelineEntryIds.filterNot { entryId -> entryId in this })
    }
    return normalizedBaseIds.mapNotNull(songsByEntryId::get)
        .takeIf { songs -> songs.size == timelineSongs.size }
        ?: timelineSongs
}

internal fun replacementSong(song: Song, updatedSongs: List<Song>): Song? {
    updatedSongs.firstOrNull { candidate ->
        candidate.id == song.id &&
                (song.volumeName.isBlank() || candidate.volumeName == song.volumeName)
    }?.let { return it }
    return when (val resolution = SongReferenceResolver.resolve(song.toSongReference(), updatedSongs)) {
        is SongReferenceResolution.Resolved -> resolution.song
        else -> null
    }
}

internal fun replaceSongReferences(
    songs: List<Song>,
    updatedSongs: List<Song>
): List<Song> {
    return songs.mapNotNull { song -> replacementSong(song, updatedSongs) }
}
