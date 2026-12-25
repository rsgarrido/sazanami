package io.github.rsgarrido.sazanami.online

import android.content.Context
import io.github.rsgarrido.sazanami.controller.MetadataEdits
import io.github.rsgarrido.sazanami.data.Song
import io.github.rsgarrido.sazanami.data.membershipKey
import io.github.rsgarrido.sazanami.data.resolveLibraryAlbums
import io.github.rsgarrido.sazanami.online.metadata.OnlineMetadataFeatureAvailability
import io.github.rsgarrido.sazanami.online.metadata.OnlineMetadataSource
import io.github.rsgarrido.sazanami.online.metadatabatch.OnlineMetadataBatchApplier
import io.github.rsgarrido.sazanami.online.metadatabatch.OnlineMetadataBatchSelector
import io.github.rsgarrido.sazanami.online.metadatabatch.OnlineMetadataBatchState
import io.github.rsgarrido.sazanami.online.metadataplanning.OnlineMetadataPlanController
import io.github.rsgarrido.sazanami.online.metadataplanning.OnlinePlanOpening
import io.github.rsgarrido.sazanami.online.metadatasearch.OnlineMetadataSearchController
import io.github.rsgarrido.sazanami.online.metadataworkflow.OnlineMetadataBatchView
import io.github.rsgarrido.sazanami.online.metadataworkflow.OnlineMetadataBatchWorkflow
import io.github.rsgarrido.sazanami.online.metadataworkflow.OnlineMetadataBatches
import io.github.rsgarrido.sazanami.online.metadataworkflow.isUnderWay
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
import kotlinx.coroutines.flow.combine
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

/** What came of the wish to look for the metadata of an album or of several songs. */
internal enum class OnlineMetadataBatchOpening {
    OPENED,

    /** Confirmed changes are still being written. They are shown instead, and nothing was opened. */
    SHOWS_BATCH,

    /** A metadata editor has something entered that is not saved, or is saving. Nothing of it is touched. */
    UNSAVED_CHANGES,
    TOO_MANY_SONGS,

    /** The feature does not exist or is not authorized, or the library no longer has any of the songs. */
    UNAVAILABLE
}

/**
 * The composition point for the metadata of an album or of several selected songs, owned by the music
 * ViewModel and bounded by its scope, like [OnlineMetadataSearchHost] for a single one. It exists in
 * every build, but holds nothing and starts nothing unless [OnlineMetadataFeatureAvailability] allows
 * the feature:
 *
 * - Reading [entryAvailable] creates the consent policy (local storage only) the first time an entry
 *   point observes it; everything else is created only when the user explicitly opens a search, which
 *   reads the songs' files and sends nothing.
 * - The search closes by itself when the metadata authorization ends (settings, backup restore), with
 *   everything found, selected and reviewed in it. Turning access on again brings nothing back.
 * - A confirmed batch belongs to the process ([OnlineMetadataBatches]). It goes on when the search is
 *   closed, is then told of by [background], and can be shown and stopped again from there. What became
 *   of it stays until the user has seen it, whatever happened to the search or to online access.
 *
 * Every action is delegated: nothing here adds a separate authorization or write path.
 */
internal class OnlineMetadataBatchHost(
    availability: OnlineMetadataFeatureAvailability,
    private val policy: () -> OnlineAccessPolicy,
    private val createWorkflow: (OnlineMetadataSource) -> OnlineMetadataBatchWorkflow,
    private val batches: OnlineMetadataBatches,
    /** The current library songs. */
    private val library: () -> List<Song>,
    /** Emits whenever [library] may have changed, and once when first observed. */
    private val libraryChanges: Flow<*>,
    /** Whether a metadata editor has something entered that is not saved, or is saving. */
    private val hasUnsavedEdits: () -> Boolean,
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

    private val workflow = MutableStateFlow<OnlineMetadataBatchWorkflow?>(null)
    private val isShown = MutableStateFlow(false)

    /** What the interface shows; null while it is closed. */
    @OptIn(ExperimentalCoroutinesApi::class)
    val view: StateFlow<OnlineMetadataBatchView?> =
        combine(isShown, batches.state, workflow.flatMapLatest { it?.state ?: flowOf(null) }) { shown, batch, session ->
            OnlineMetadataBatchView(batch, session).takeIf { shown && (session != null || batch != OnlineMetadataBatchState.Idle) }
        }.stateIn(scope, SharingStarted.Eagerly, null)

    /** The batch, or what became of it, while no interface shows it; null otherwise. */
    val background: StateFlow<OnlineMetadataBatchState?> =
        combine(isShown, batches.state) { shown, batch -> batch.takeIf { !shown && it != OnlineMetadataBatchState.Idle } }
            .stateIn(scope, SharingStarted.Eagerly, null)

    /**
     * True while the entry points may be offered: the feature exists in this build, and online access
     * and the metadata category are both authorized. Display only; every action is rechecked.
     */
    val entryAvailable: StateFlow<Boolean> = if (source == null) {
        MutableStateFlow(false).asStateFlow()
    } else {
        flow { emitAll(policy().access.map { it.isAuthorized(OnlineFeature.METADATA) }) }
            .distinctUntilChanged()
            .stateIn(scope, SharingStarted.WhileSubscribed(STOP_TIMEOUT_MILLIS), false)
    }

    // --- Opening ----------------------------------------------------------------------------------

    /** Opens a new search for all songs of the library's album [key]. Never sends a request. */
    suspend fun openAlbum(key: String): OnlineMetadataBatchOpening = begin { songs ->
        val album = resolveLibraryAlbums(songs).firstOrNull { it.key == key } ?: return@begin null
        return@begin { workflow -> workflow.openAlbum(album) }
    }

    /** Likewise for exactly those of [selection] the library still has, each album of them by itself. */
    suspend fun openSongs(selection: List<Song>): OnlineMetadataBatchOpening = begin { songs ->
        val keys = selection.mapTo(HashSet()) { it.membershipKey() }
        val current = songs.filter { it.membershipKey() in keys }
        if (current.isEmpty()) return@begin null
        val albums = resolveLibraryAlbums(songs)
        return@begin { workflow -> workflow.openSongs(current, albums) }
    }

    /** [prepare] runs off the caller's thread, and returns null where the library has nothing to open. */
    private suspend fun begin(
        prepare: (List<Song>) -> ((OnlineMetadataBatchWorkflow) -> OnlinePlanOpening)?
    ): OnlineMetadataBatchOpening {
        val source = source ?: return OnlineMetadataBatchOpening.UNAVAILABLE
        val access = policy()
        if (!access.isAuthorized(OnlineFeature.METADATA)) return OnlineMetadataBatchOpening.UNAVAILABLE
        if (batches.current.isUnderWay) {
            show()
            return OnlineMetadataBatchOpening.SHOWS_BATCH
        }
        if (hasUnsavedEdits()) return OnlineMetadataBatchOpening.UNSAVED_CHANGES
        val songs = library()
        val openIn = withContext(libraryDispatcher) { prepare(songs) } ?: return OnlineMetadataBatchOpening.UNAVAILABLE
        return synchronized(lock) {
            endLocked()
            val opened = workflow.value ?: createWorkflow(source).also { workflow.value = it }
            when (openIn(opened)) {
                OnlinePlanOpening.OPENED -> {
                    val session = Any()
                    openSession = session
                    watch = scope.launch(start = CoroutineStart.LAZY) { follow(access, opened, session) }
                    isShown.value = true
                    watch?.start()
                    OnlineMetadataBatchOpening.OPENED
                }
                OnlinePlanOpening.TOO_MANY_FILES -> OnlineMetadataBatchOpening.TOO_MANY_SONGS
                OnlinePlanOpening.NOTHING_SELECTED, OnlinePlanOpening.ENDED -> OnlineMetadataBatchOpening.UNAVAILABLE
            }
        }
    }

    /** Tells the open session of every change of the library, and ends it once its authorization is gone. */
    private suspend fun follow(access: OnlineAccessPolicy, opened: OnlineMetadataBatchWorkflow, session: Any): Unit = coroutineScope {
        launch { libraryChanges.collect { opened.onLibraryChanged(library()) } }
        access.access.first { !it.isAuthorized(OnlineFeature.METADATA) }
        endSession(session)
    }

    // --- Closing ----------------------------------------------------------------------------------

    /**
     * As the user asks for it. A batch that is being written goes on and is told of by [background]. One
     * that still waits for access is given up, which is shown; and what became of one was seen by then.
     */
    fun requestClose() {
        when (batches.current) {
            is OnlineMetadataBatchState.AwaitingAccess -> stopBatch()
            is OnlineMetadataBatchState.Ended -> {
                batches.applier?.dismissOutcome()
                close()
            }
            OnlineMetadataBatchState.Idle, is OnlineMetadataBatchState.Running -> close()
        }
    }

    /** Ends the search and hides the interface. */
    fun close(): Unit = synchronized(lock) {
        endLocked()
        isShown.value = false
    }

    /** The screen is gone without the user closing it. Nobody is left to answer for a batch that has not begun. */
    fun leave() {
        if (batches.current is OnlineMetadataBatchState.AwaitingAccess) stopBatch()
        close()
    }

    private fun endSession(session: Any): Unit = synchronized(lock) {
        if (openSession !== session) return
        endLocked()
        // What became of a batch is still to be seen.
        if (batches.current == OnlineMetadataBatchState.Idle) isShown.value = false
    }

    private fun endLocked() {
        openSession = null
        workflow.value?.close()
        watch?.cancel()
        watch = null
    }

    // --- Searching, selecting and confirming ---------------------------------------------------------

    /** Passes what the user does on to the open search, which checks it like everything else. */
    fun act(action: OnlineMetadataBatchWorkflow.() -> Unit) {
        workflow.value?.action()
    }

    // --- The batch ------------------------------------------------------------------------------------

    /** Shows the batch, or what became of it, again. */
    fun show() {
        isShown.value = true
    }

    fun stopBatch() {
        batches.applier?.stop()
    }

    /** The user has seen what became of the batch, and goes on with the search if it is still open. */
    fun backToSongs() {
        batches.applier?.dismissOutcome()
        if (workflow.value?.state?.value == null && batches.current == OnlineMetadataBatchState.Idle) close()
    }

    /** Has the library follow what was written once more. Writes nothing. */
    fun retryLibraryRefresh() {
        batches.applier?.retryLibraryRefresh()
    }

    /** See [OnlineMetadataBatchApplier.takeAccessRequest]: an answer on its own starts nothing. */
    fun takeAccessRequest(id: String, group: Int): List<Song>? = batches.applier?.takeAccessRequest(id, group)

    fun onAccessResult(id: String, group: Int, granted: Boolean) {
        batches.applier?.onAccessResult(id, group, granted)
    }

    companion object {
        private const val STOP_TIMEOUT_MILLIS = 5_000L

        /** Writes with the metadata editors' own [edits]. [library] and [libraryChanges] are the music library's own. */
        fun forApplication(
            context: Context,
            scope: CoroutineScope,
            edits: MetadataEdits,
            library: () -> List<Song>,
            libraryChanges: Flow<*>,
            hasUnsavedEdits: () -> Boolean,
            availability: OnlineMetadataFeatureAvailability = OnlineMetadataFeatureAvailability.current
        ): OnlineMetadataBatchHost {
            val appContext = context.applicationContext
            val batches = OnlineMetadataBatches.shared
            return OnlineMetadataBatchHost(
                availability = availability,
                policy = { OnlineAccessPolicy.getInstance(appContext) },
                createWorkflow = { source ->
                    // The one place this feature obtains the operation manager: an explicit open.
                    val manager = OnlineOperationManager.getInstance(appContext)
                    val discovery = OnlineMetadataPlanController(manager, source, scope)
                    OnlineMetadataBatchWorkflow(
                        discovery = discovery,
                        selector = OnlineMetadataBatchSelector(discovery, library, scope),
                        single = OnlineMetadataSearchController(manager, source, scope),
                        applier = batches.obtain { OnlineMetadataBatchApplier.forEdits(edits, manager, availability) },
                        scope = scope
                    )
                },
                batches = batches,
                library = library,
                libraryChanges = libraryChanges,
                hasUnsavedEdits = hasUnsavedEdits,
                scope = scope
            )
        }
    }
}
