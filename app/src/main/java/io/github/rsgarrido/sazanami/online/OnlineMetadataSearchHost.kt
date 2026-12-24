package io.github.rsgarrido.sazanami.online

import android.content.Context
import io.github.rsgarrido.sazanami.controller.MetadataEdits
import io.github.rsgarrido.sazanami.data.ReviewedTextWriteResult
import io.github.rsgarrido.sazanami.data.Song
import io.github.rsgarrido.sazanami.data.membershipKey
import io.github.rsgarrido.sazanami.online.catalog.MusicBrainzId
import io.github.rsgarrido.sazanami.online.metadata.OnlineMetadataFeatureAvailability
import io.github.rsgarrido.sazanami.online.metadata.OnlineMetadataProposal
import io.github.rsgarrido.sazanami.online.metadata.OnlineMetadataSelectionShortcut
import io.github.rsgarrido.sazanami.online.metadata.OnlineMetadataSource
import io.github.rsgarrido.sazanami.online.metadataapplication.OnlineMetadataAcknowledgement
import io.github.rsgarrido.sazanami.online.metadataapplication.OnlineMetadataApplicationReview
import io.github.rsgarrido.sazanami.online.metadataapplication.OnlineMetadataApplier
import io.github.rsgarrido.sazanami.online.metadatasearch.OnlineMetadataSearchController
import io.github.rsgarrido.sazanami.online.metadataworkflow.OnlineMetadataClosedWrite
import io.github.rsgarrido.sazanami.online.metadataworkflow.OnlineMetadataClosedWrites
import io.github.rsgarrido.sazanami.online.metadataworkflow.OnlineMetadataWorkflow
import io.github.rsgarrido.sazanami.online.metadataworkflow.OnlineMetadataWorkflowState
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.Job
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.emitAll
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** What came of the wish to look for a song's metadata. */
internal enum class OnlineMetadataOpening {
    OPENED,

    /** The editor has changes that are not saved, or is saving. They are neither overwritten nor mixed with proposals. */
    UNSAVED_CHANGES,

    /** The feature does not exist or is not authorized, or the library no longer has the song. */
    UNAVAILABLE
}

/**
 * The composition point for online metadata, owned by the music ViewModel and bounded by its scope.
 * It exists in every build, but holds nothing and starts nothing unless
 * [OnlineMetadataFeatureAvailability] allows the feature:
 *
 * - Reading [entryAvailable] creates the consent policy (local storage only) the first time the song
 *   editor observes it; the operation manager, the session and the applier are created only when the
 *   user explicitly opens a search. Opening one reads the song's file and sends nothing.
 * - It is not opened over manual changes in the editor; see [OnlineMetadataOpening.UNSAVED_CHANGES].
 * - Closing ends the session: its steps are cancelled and its results, selections and review
 *   discarded, as is a write not yet past its commit boundary.
 * - It closes by itself when the metadata authorization ends (settings, backup restore), and when
 *   the library no longer has the song. Turning access on again brings nothing back.
 * - What became of a music file is told in any case; see [closedWrites].
 *
 * Every action is delegated: nothing here adds a separate authorization or write path.
 */
internal class OnlineMetadataSearchHost(
    availability: OnlineMetadataFeatureAvailability,
    private val policy: () -> OnlineAccessPolicy,
    private val createWorkflow: (OnlineMetadataSource) -> OnlineMetadataWorkflow,
    /** The current library songs. */
    private val library: () -> List<Song>,
    /** Emits whenever [library] may have changed, and once when first observed. */
    private val libraryChanges: Flow<*>,
    /** Whether the song editor has something entered that is not saved, or is saving. */
    private val hasUnsavedEdits: () -> Boolean,
    private val closedWrites: OnlineMetadataClosedWrites,
    private val scope: CoroutineScope,
    private val libraryDispatcher: CoroutineDispatcher = Dispatchers.Default
) {
    /** The source results come from, or null when online metadata does not exist in this build. */
    val source: OnlineMetadataSource? = availability.sourceOrNull

    private val lock = Any()
    // Guarded by [lock].
    private var watch: Job? = null
    /** Identifies the open session; whatever watches an earlier one can no longer close anything. */
    private var openSession: Any? = null

    private val workflow = MutableStateFlow<OnlineMetadataWorkflow?>(null)

    /** What the interface shows; null while it is closed. */
    @OptIn(ExperimentalCoroutinesApi::class)
    val state: StateFlow<OnlineMetadataWorkflowState?> = workflow
        .flatMapLatest { it?.state ?: flowOf(null) }
        .stateIn(scope, SharingStarted.Eagerly, null)

    /** Outcomes a search that ended left behind, whichever interface it belonged to; oldest first. */
    val unseenWrites: StateFlow<List<OnlineMetadataClosedWrite>> = closedWrites.unseen

    /**
     * True while the entry point may be offered: the feature exists in this build, and online access
     * and the metadata category are both authorized. Display only; every action is rechecked.
     */
    val entryAvailable: StateFlow<Boolean> = if (source == null) {
        MutableStateFlow(false).asStateFlow()
    } else {
        flow { emitAll(policy().access.map { it.isAuthorized(OnlineFeature.METADATA) }) }
            .distinctUntilChanged()
            .stateIn(scope, SharingStarted.WhileSubscribed(STOP_TIMEOUT_MILLIS), false)
    }

    /** Opens the interface with a new session for [song], as the library has it now. Never sends a request. */
    fun open(song: Song): OnlineMetadataOpening {
        val source = source ?: return OnlineMetadataOpening.UNAVAILABLE
        val access = policy()
        if (!access.isAuthorized(OnlineFeature.METADATA)) return OnlineMetadataOpening.UNAVAILABLE
        if (hasUnsavedEdits()) return OnlineMetadataOpening.UNSAVED_CHANGES
        val current = currentSong(song) ?: return OnlineMetadataOpening.UNAVAILABLE
        return synchronized(lock) {
            close()
            val opened = workflow.value ?: createWorkflow(source).also { workflow.value = it }
            if (!opened.open(current)) return OnlineMetadataOpening.UNAVAILABLE
            val session = Any()
            openSession = session
            watch = scope.launch(start = CoroutineStart.LAZY) { closeWhenGone(access, current, session) }
            watch?.start()
            OnlineMetadataOpening.OPENED
        }
    }

    /** As the user asks for it: not while a file is being written, whose outcome they are about to see. */
    fun requestClose() {
        if (workflow.value?.state?.value?.canClose != false) close()
    }

    /** Ends the session and hides the interface. */
    fun close(): Unit = end(byUser = true)

    /** The screen is gone without the user closing it: whatever they have not seen is kept for them. */
    fun leave(): Unit = end(byUser = false)

    private fun end(byUser: Boolean): Unit = synchronized(lock) {
        openSession = null
        workflow.value?.close(byUser)
        watch?.cancel()
        watch = null
    }

    /** Ends the session once its authorization, or its song in the library, is gone. */
    private suspend fun closeWhenGone(access: OnlineAccessPolicy, song: Song, session: Any): Unit = coroutineScope {
        launch {
            libraryChanges.collect {
                // Writing a song changes it in the library, and it stays the same song.
                if (withContext(libraryDispatcher) { currentSong(song) } == null) endSession(session)
            }
        }
        access.access.first { !it.isAuthorized(OnlineFeature.METADATA) }
        endSession(session)
    }

    private fun endSession(session: Any): Unit = synchronized(lock) { if (openSession === session) end(byUser = false) }

    private fun currentSong(song: Song): Song? {
        val key = song.membershipKey()
        return library().firstOrNull { it.id == song.id && it.membershipKey() == key }
    }

    fun search(title: String, artist: String, album: String?) {
        workflow.value?.search(title, artist, album)
    }

    fun loadMoreRecordings() {
        workflow.value?.loadMoreRecordings()
    }

    fun cancelSearch() {
        workflow.value?.cancelSearch()
    }

    fun selectRecording(recording: MusicBrainzId) {
        workflow.value?.selectRecording(recording)
    }

    fun clearRecording() {
        workflow.value?.clearRecording()
    }

    fun loadMoreReleases() {
        workflow.value?.loadMoreReleases()
    }

    fun cancelReleases() {
        workflow.value?.cancelReleases()
    }

    fun selectRelease(release: MusicBrainzId) {
        workflow.value?.selectRelease(release)
    }

    fun clearRelease() {
        workflow.value?.clearRelease()
    }

    fun cancelTracks() {
        workflow.value?.cancelTracks()
    }

    fun selectTrack(track: MusicBrainzId) {
        workflow.value?.selectTrack(track)
    }

    fun clearTrack() {
        workflow.value?.clearTrack()
    }

    fun setSelected(proposal: OnlineMetadataProposal, selected: Boolean) {
        workflow.value?.setSelected(proposal, selected)
    }

    fun selectFields(shortcut: OnlineMetadataSelectionShortcut) {
        workflow.value?.selectFields(shortcut)
    }

    fun review() {
        workflow.value?.review()
    }

    fun acknowledge(review: OnlineMetadataApplicationReview, acknowledgement: OnlineMetadataAcknowledgement, accepted: Boolean) {
        workflow.value?.acknowledge(review, acknowledgement, accepted)
    }

    fun dismissReview(review: OnlineMetadataApplicationReview) {
        workflow.value?.dismiss(review)
    }

    fun confirm(review: OnlineMetadataApplicationReview) {
        workflow.value?.confirm(review)
    }

    /** See [OnlineMetadataWorkflow.takeAccessRequest]: an answer on its own starts nothing. */
    fun takeAccessRequest(request: String): Song? = workflow.value?.takeAccessRequest(request)

    fun onAccessResult(request: String, granted: Boolean) {
        workflow.value?.onAccessResult(request, granted)
    }

    fun onAccessRequestFailed(request: String) {
        workflow.value?.onAccessRequestFailed(request)
    }

    fun cancelWrite() {
        workflow.value?.cancelWrite()
    }

    fun goBack() {
        workflow.value?.goBack()
    }

    fun onWriteSeen(write: OnlineMetadataClosedWrite) = closedWrites.onSeen(write)

    companion object {
        private const val STOP_TIMEOUT_MILLIS = 5_000L

        /**
         * Writes with the metadata editors' own [edits]. [library] and [libraryChanges] are the music
         * library's own; [onWriteEnded] is told what became of every confirmed write, null for one that never began.
         */
        fun forApplication(
            context: Context,
            scope: CoroutineScope,
            edits: MetadataEdits,
            library: () -> List<Song>,
            libraryChanges: Flow<*>,
            hasUnsavedEdits: () -> Boolean,
            onWriteEnded: (Song, ReviewedTextWriteResult?) -> Unit,
            availability: OnlineMetadataFeatureAvailability = OnlineMetadataFeatureAvailability.current
        ): OnlineMetadataSearchHost {
            val appContext = context.applicationContext
            val closedWrites = OnlineMetadataClosedWrites.shared
            return OnlineMetadataSearchHost(
                availability = availability,
                policy = { OnlineAccessPolicy.getInstance(appContext) },
                createWorkflow = { source ->
                    // The one place this feature obtains the operation manager: an explicit open.
                    val manager = OnlineOperationManager.getInstance(appContext)
                    val session = OnlineMetadataSearchController(manager, source, scope)
                    OnlineMetadataWorkflow(
                        session = session,
                        applier = OnlineMetadataApplier.forEdits(
                            edits = edits,
                            manager = manager,
                            discovery = session,
                            availability = availability,
                            library = library,
                            // Same owner (the ViewModel's job), off the main thread.
                            scope = CoroutineScope(scope.coroutineContext + Dispatchers.Default)
                        ),
                        scope = scope,
                        outliving = edits.songSaves.scope,
                        closedWrites = closedWrites,
                        onWriteEnded = onWriteEnded
                    )
                },
                library = library,
                libraryChanges = libraryChanges,
                hasUnsavedEdits = hasUnsavedEdits,
                closedWrites = closedWrites,
                scope = scope
            )
        }
    }
}
