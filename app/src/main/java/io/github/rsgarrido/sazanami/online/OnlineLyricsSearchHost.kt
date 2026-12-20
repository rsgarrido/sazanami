package io.github.rsgarrido.sazanami.online

import android.content.Context
import io.github.rsgarrido.sazanami.data.PlaybackFileUsage
import io.github.rsgarrido.sazanami.data.Song
import io.github.rsgarrido.sazanami.lyrics.LocalLyricsRepository
import io.github.rsgarrido.sazanami.lyrics.LyricsOverrideStore
import io.github.rsgarrido.sazanami.online.lyrics.OnlineLyricsFormat
import io.github.rsgarrido.sazanami.online.lyricsearch.OnlineLyricsFeatureAvailability
import io.github.rsgarrido.sazanami.online.lyricsearch.OnlineLyricsCandidateRef
import io.github.rsgarrido.sazanami.online.lyricsearch.AndroidOnlineLyricsFileRecovering
import io.github.rsgarrido.sazanami.online.lyricsearch.AndroidOnlineLyricsFileWriting
import io.github.rsgarrido.sazanami.online.lyricsearch.OnlineLyricsFileRecoveryController
import io.github.rsgarrido.sazanami.online.lyricsearch.OnlineLyricsEditorHandoff
import io.github.rsgarrido.sazanami.online.lyricsearch.OnlineLyricsFileWriteAuthorization
import io.github.rsgarrido.sazanami.online.lyricsearch.OnlineLyricsFileWriteConfirmation
import io.github.rsgarrido.sazanami.online.lyricsearch.OnlineLyricsFileWriteFollowUp
import io.github.rsgarrido.sazanami.online.lyricsearch.OnlineLyricsFileWriteStatus
import io.github.rsgarrido.sazanami.online.lyricsearch.OnlineLyricsOverrideRemovalOffer
import io.github.rsgarrido.sazanami.online.lyricsearch.OnlineLyricsQuery
import io.github.rsgarrido.sazanami.online.lyricsearch.OnlineLyricsSaveConfirmation
import io.github.rsgarrido.sazanami.online.lyricsearch.OnlineLyricsSearchController
import io.github.rsgarrido.sazanami.online.lyricsearch.OnlineLyricsSelectionResult
import io.github.rsgarrido.sazanami.online.lyricsearch.OnlineLyricsSessionState
import io.github.rsgarrido.sazanami.online.lyricsearch.OnlineLyricsSource
import io.github.rsgarrido.sazanami.online.lyricsearch.OverrideStoreOnlineLyricsPersistence
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.emitAll
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

/** Whether the search interface is shown, independently of the session it shows. */
internal enum class OnlineLyricsSearchVisibility {
    HIDDEN,
    OPEN,

    /** The playing song changed while the interface was open; its session was ended. */
    SONG_CHANGED
}

/**
 * The composition point for online lyrics search, owned by the music ViewModel and bounded by its
 * scope. It exists in every build, but holds nothing and starts nothing unless
 * [OnlineLyricsFeatureAvailability] allows the feature:
 *
 * - Reading [entryAvailable] creates the consent policy (local storage only) the first time the
 *   lyrics interface observes it; the operation manager and the search controller are created only
 *   when the user explicitly opens a search. Opening a search sends nothing.
 * - Closing the interface ends its session: an active search is cancelled and its results,
 *   previews and confirmations are discarded. Reopening starts a new session.
 * - A change of the playing song ends the session ([OnlineLyricsSearchVisibility.SONG_CHANGED]);
 *   losing the lyrics authorization (settings, backup restore) closes the interface.
 * - A write to a music file that passed its commit boundary is not undone by any of these: it
 *   finishes, and is followed up ([fileWriteFollowUp]) even if its session is no longer shown.
 *
 * Authorization, staleness and persistence are the controller's: every action is delegated to it,
 * and nothing here adds a separate authorization or persistence path.
 */
internal class OnlineLyricsSearchHost(
    availability: OnlineLyricsFeatureAvailability,
    private val policy: () -> OnlineAccessPolicy,
    private val createController: (OnlineLyricsSource) -> OnlineLyricsSearchController,
    currentTrackKey: Flow<String?>,
    private val scope: CoroutineScope,
    /**
     * Resolves embedded lyrics writes that ended unresolved (for example when the process died
     * while writing). Independent of online access: a kept copy is offered even if the feature
     * is later turned off. Null where file writing is not composed.
     */
    val recovery: OnlineLyricsFileRecoveryController? = null,
    /** Which files playback sources hold; a held target is never written. */
    private val playbackUsage: PlaybackFileUsage = PlaybackFileUsage.shared
) {
    /** The source results come from, or null when online lyrics do not exist in this build. */
    val source: OnlineLyricsSource? = availability.sourceOrNull

    private val lock = Any()
    // Guarded by [lock].
    private var accessWatch: Job? = null
    private var trackKey: String? = null
    // Whether the open session was started from the library for an explicitly chosen song.
    private var libraryBound = false

    private val controller = MutableStateFlow<OnlineLyricsSearchController?>(null)
    private val _handledTrackKey = MutableStateFlow<String?>(null)

    /** The loaded track key whose change has been fully handled; lets tests synchronize with it. */
    internal val handledTrackKey: StateFlow<String?> = _handledTrackKey.asStateFlow()
    private val _visibility = MutableStateFlow(OnlineLyricsSearchVisibility.HIDDEN)

    val visibility: StateFlow<OnlineLyricsSearchVisibility> = _visibility.asStateFlow()

    @OptIn(ExperimentalCoroutinesApi::class)
    val session: StateFlow<OnlineLyricsSessionState> = controller
        .flatMapLatest { it?.state ?: flowOf(OnlineLyricsSessionState()) }
        .stateIn(scope, SharingStarted.Eagerly, OnlineLyricsSessionState())

    /**
     * True while entry points may be offered: the feature exists in this build, and online access
     * and the lyrics category are both authorized. Display only; every action is rechecked.
     */
    val entryAvailable: StateFlow<Boolean> = if (source == null) {
        MutableStateFlow(false).asStateFlow()
    } else {
        flow { emitAll(policy().access.map { it.isAuthorized(OnlineFeature.LYRICS) }) }
            .distinctUntilChanged()
            .stateIn(scope, SharingStarted.WhileSubscribed(STOP_TIMEOUT_MILLIS), false)
    }

    init {
        if (source != null) {
            scope.launch { currentTrackKey.distinctUntilChanged().collect(::onCurrentTrackChanged) }
        }
        // The later lifecycle point at which an interrupted commit is detected: every app start.
        recovery?.refresh()
    }

    /**
     * Opens the interface for [song], the loaded track (Now Playing), with a new session that
     * follows playback: it ends when the loaded track changes, and writing to the file is not
     * offered. Ignored unless the feature is available and authorized. Reads local lyrics only;
     * never sends a request.
     */
    fun open(song: Song): Boolean = open(song, fromLibrary = false)

    /**
     * Opens the interface for [song], chosen in the library, with a new session bound to that
     * song: playback changes neither retarget nor end it, and nothing about playback, the queue
     * or shuffle is touched. Writing to the file is offered while no playback source holds it.
     */
    fun openFromLibrary(song: Song): Boolean = open(song, fromLibrary = true)

    private fun open(song: Song, fromLibrary: Boolean): Boolean {
        val source = source ?: return false
        val access = policy()
        if (!access.isAuthorized(OnlineFeature.LYRICS)) return false
        val current = synchronized(lock) {
            if (accessWatch == null) {
                accessWatch = scope.launch {
                    access.access.collect { state -> if (!state.isAuthorized(OnlineFeature.LYRICS)) close() }
                }
            }
            controller.value ?: createController(source).also { controller.value = it }
        }
        // A new session each time the interface opens: nothing from an earlier one is shown.
        current.close()
        synchronized(lock) { libraryBound = fromLibrary }
        current.open(song, playbackBound = !fromLibrary)
        _visibility.value = OnlineLyricsSearchVisibility.OPEN
        return true
    }

    /** Cancels the session's search and discards everything it held. */
    fun close() {
        controller.value?.close()
        _visibility.value = OnlineLyricsSearchVisibility.HIDDEN
    }

    fun search(query: OnlineLyricsQuery) {
        if (_visibility.value != OnlineLyricsSearchVisibility.OPEN) return
        controller.value?.search(query)
    }

    fun cancelSearch() {
        controller.value?.cancelSearch()
    }

    fun select(ref: OnlineLyricsCandidateRef, format: OnlineLyricsFormat): OnlineLyricsSelectionResult =
        controller.value?.select(ref, format) ?: OnlineLyricsSelectionResult.STALE_REFERENCE

    fun clearSelection() {
        controller.value?.clearSelection()
    }

    /** The outcome is published in [session]; duplicate requests are refused there. */
    fun requestSave() {
        controller.value?.requestSave()
    }

    fun confirmSave(confirmation: OnlineLyricsSaveConfirmation) {
        controller.value?.confirmSave(confirmation)
    }

    fun dismissConfirmation() {
        controller.value?.dismissConfirmation()
    }

    fun refreshExisting() {
        controller.value?.refreshExisting()
    }

    /** Inspects the target's music file and asks for confirmation; writes nothing yet. */
    fun requestFileWrite() {
        if (_visibility.value != OnlineLyricsSearchVisibility.OPEN) return
        val current = controller.value ?: return
        current.requestFileWrite(targetInUse = isInUse(current))
    }

    /** The authorization to request the platform's write permission with, or null if stale. */
    fun confirmFileWrite(confirmation: OnlineLyricsFileWriteConfirmation): OnlineLyricsFileWriteAuthorization? =
        controller.value?.confirmFileWrite(confirmation)

    /** Reports the permission answer for [authorizationId]; the player is checked again first. */
    fun onFileWritePermissionResult(authorizationId: Long, granted: Boolean) {
        val current = controller.value ?: return
        current.onFileWritePermissionResult(authorizationId, granted, targetInUse = isInUse(current))
    }

    /**
     * Whether the session's target is the loaded track, or any playback source holds its file
     * (a paused, preloaded or crossfade-standby period, or USB Direct input). Checked when a write
     * is requested and when permission is answered; the writer checks again and fences the file
     * immediately before modifying it.
     */
    private fun isInUse(current: OnlineLyricsSearchController): Boolean {
        val target = current.state.value.target ?: return true
        val loaded = synchronized(lock) { trackKey }
        if (loaded != null && loaded == target.trackKey) return true
        // URI names only: no file system access on the main thread. The writer checks again with
        // the file's canonical path, off the main thread, before fencing it.
        return playbackUsage.isHeld(PlaybackFileUsage.keys(target.song.uri.toString()))
    }

    fun dismissFileWriteConfirmation() {
        controller.value?.dismissFileWriteConfirmation()
    }

    fun removeRedundantOverride(offer: OnlineLyricsOverrideRemovalOffer) {
        controller.value?.removeRedundantOverride(offer)
    }

    /**
     * Takes the current selection for the lyrics editor and closes the interface, or returns null
     * (leaving it open) if the selection cannot be handed over.
     */
    fun takeEditorHandoff(): OnlineLyricsEditorHandoff? {
        val handoff = controller.value?.editorHandoff() ?: return null
        close()
        return handoff
    }

    private fun onCurrentTrackChanged(key: String?) {
        try {
            handleTrackChange(key)
        } finally {
            _handledTrackKey.value = key
        }
    }

    private fun handleTrackChange(key: String?) {
        val (previous, bound) = synchronized(lock) { trackKey.also { trackKey = key } to libraryBound }
        if (previous == key) return
        // A library session keeps its explicitly chosen target while unrelated playback continues.
        if (bound) return
        val target = controller.value?.state?.value?.target
        if (_visibility.value == OnlineLyricsSearchVisibility.OPEN && target != null && target.trackKey != key) {
            controller.value?.close()
            _visibility.value = OnlineLyricsSearchVisibility.SONG_CHANGED
        }
    }

    companion object {
        private const val STOP_TIMEOUT_MILLIS = 5_000L

        /**
         * What follows a settled write, whichever session (if any) is shown when it settles: a
         * verified change refreshes the in-app library through [refreshLibrary] (MediaStore was
         * already asked to rescan the file), and a write that could not be restored is offered
         * for recovery at once through [recovery], whose dialog does not depend on the search.
         */
        internal fun fileWriteFollowUp(
            recovery: OnlineLyricsFileRecoveryController?,
            refreshLibrary: (Song) -> Unit
        ): OnlineLyricsFileWriteFollowUp = OnlineLyricsFileWriteFollowUp { song, outcome ->
            when (outcome) {
                is OnlineLyricsFileWriteStatus.Written -> refreshLibrary(song)
                OnlineLyricsFileWriteStatus.RecoveryFailed -> recovery?.refresh()
                // The original is back, verified; nothing is pending and nothing changed.
                else -> Unit
            }
        }

        /**
         * [refreshLibrary] is the library's established refresh, run after a verified write to a
         * music file so the library shows the file as it now is (size, modification time).
         */
        fun forApplication(
            context: Context,
            scope: CoroutineScope,
            repository: LocalLyricsRepository,
            overrides: LyricsOverrideStore,
            currentTrackKey: Flow<String?>,
            availability: OnlineLyricsFeatureAvailability = OnlineLyricsFeatureAvailability.current,
            refreshLibrary: (Song) -> Unit = {}
        ): OnlineLyricsSearchHost {
            val appContext = context.applicationContext
            val recovery = OnlineLyricsFileRecoveryController(scope, AndroidOnlineLyricsFileRecovering(appContext, repository))
            val followUp = fileWriteFollowUp(recovery, refreshLibrary)
            return OnlineLyricsSearchHost(
                availability = availability,
                policy = { OnlineAccessPolicy.getInstance(appContext) },
                createController = { source ->
                    // The one place a feature obtains the operation manager: an explicit search.
                    OnlineLyricsSearchController(
                        manager = OnlineOperationManager.getInstance(appContext),
                        repository = repository,
                        persistence = OverrideStoreOnlineLyricsPersistence(overrides),
                        scope = scope,
                        source = source,
                        fileWriting = AndroidOnlineLyricsFileWriting(appContext, overrides),
                        fileWriteFollowUp = followUp
                    )
                },
                currentTrackKey = currentTrackKey,
                scope = scope,
                recovery = recovery
            )
        }
    }
}
