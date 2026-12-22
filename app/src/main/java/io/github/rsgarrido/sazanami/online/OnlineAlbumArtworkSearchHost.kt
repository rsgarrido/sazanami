package io.github.rsgarrido.sazanami.online

import android.content.Context
import io.github.rsgarrido.sazanami.data.AlbumArtworkCompatibility
import io.github.rsgarrido.sazanami.data.AlbumArtworkIdentity
import io.github.rsgarrido.sazanami.data.AlbumArtworkRepository
import io.github.rsgarrido.sazanami.data.AlbumArtworkSide
import io.github.rsgarrido.sazanami.data.VisualAlbumArtworkAssetStore
import io.github.rsgarrido.sazanami.data.local.DatabaseProvider
import io.github.rsgarrido.sazanami.data.visual.VisualAssetStore
import io.github.rsgarrido.sazanami.online.albumartwork.OnlineAlbumArtworkFeatureAvailability
import io.github.rsgarrido.sazanami.online.albumartwork.OnlineAlbumArtworkSource
import io.github.rsgarrido.sazanami.online.albumartworkassignment.OnlineAlbumArtworkAcknowledgement
import io.github.rsgarrido.sazanami.online.albumartworkassignment.OnlineAlbumArtworkAssigner
import io.github.rsgarrido.sazanami.online.albumartworkassignment.OnlineAlbumArtworkReview
import io.github.rsgarrido.sazanami.online.albumartworksearch.OnlineAlbumArtworkSearchController
import io.github.rsgarrido.sazanami.online.albumartworkworkflow.AndroidOnlineAlbumArtworkImageDecoder
import io.github.rsgarrido.sazanami.online.albumartworkworkflow.OnlineAlbumArtworkWorkflow
import io.github.rsgarrido.sazanami.online.albumartworkworkflow.OnlineAlbumArtworkWorkflowState
import io.github.rsgarrido.sazanami.online.catalog.MusicBrainzId
import io.github.rsgarrido.sazanami.online.coverart.CoverArtImageId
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

/**
 * The composition point for online album artwork, owned by the music ViewModel and bounded by its
 * scope. It exists in every build, but holds nothing and starts nothing unless
 * [OnlineAlbumArtworkFeatureAvailability] allows the feature:
 *
 * - Reading [entryAvailable] creates the consent policy (local storage only) the first time
 *   artwork management observes it; the operation manager, the session and the assigner are
 *   created only when the user explicitly opens a search. Opening a search sends nothing.
 * - Closing the interface ends its session: its steps are cancelled and its results, preview and
 *   review discarded, as is a save not yet past its commit boundary.
 * - It closes by itself when the album artwork authorization ends (settings, backup restore), and
 *   when the library no longer has the album it was opened for.
 * - Saved artwork is the album's artwork from then on, offline, whatever happens to online access
 *   afterwards; the library shows it through its usual observation of the stored assignments.
 *
 * Every action is delegated: nothing here adds a separate authorization or persistence path.
 */
internal class OnlineAlbumArtworkSearchHost(
    availability: OnlineAlbumArtworkFeatureAvailability,
    private val policy: () -> OnlineAccessPolicy,
    private val createWorkflow: (OnlineAlbumArtworkSource) -> OnlineAlbumArtworkWorkflow,
    /** The identities of all current library albums; called off the main thread. */
    private val library: () -> Collection<AlbumArtworkIdentity>,
    /** Emits whenever [library] may have changed, and once when first observed. */
    private val libraryChanges: Flow<*>,
    private val scope: CoroutineScope,
    private val libraryDispatcher: CoroutineDispatcher = Dispatchers.Default
) {
    /** The source results come from, or null when online album artwork does not exist in this build. */
    val source: OnlineAlbumArtworkSource? = availability.sourceOrNull

    private val lock = Any()
    // Guarded by [lock].
    private var watch: Job? = null
    /** Identifies the open session; whatever watches an earlier one can no longer close anything. */
    private var openSession: Any? = null

    private val workflow = MutableStateFlow<OnlineAlbumArtworkWorkflow?>(null)

    /** What the interface shows; null while it is closed. */
    @OptIn(ExperimentalCoroutinesApi::class)
    val state: StateFlow<OnlineAlbumArtworkWorkflowState?> = workflow
        .flatMapLatest { it?.state ?: flowOf(null) }
        .stateIn(scope, SharingStarted.Eagerly, null)

    /**
     * True while entry points may be offered: the feature exists in this build, and online access
     * and the album artwork category are both authorized. Display only; every action is rechecked.
     */
    val entryAvailable: StateFlow<Boolean> = if (source == null) {
        MutableStateFlow(false).asStateFlow()
    } else {
        flow { emitAll(policy().access.map { it.isAuthorized(OnlineFeature.ALBUM_ARTWORK) }) }
            .distinctUntilChanged()
            .stateIn(scope, SharingStarted.WhileSubscribed(STOP_TIMEOUT_MILLIS), false)
    }

    /**
     * Opens the interface with a new session for [side] of [album]. Ignored unless the feature is
     * available and authorized. Never sends a request.
     */
    fun open(album: AlbumArtworkIdentity, side: AlbumArtworkSide): Boolean {
        val source = source ?: return false
        val access = policy()
        if (!access.isAuthorized(OnlineFeature.ALBUM_ARTWORK)) return false
        return synchronized(lock) {
            close()
            val current = workflow.value ?: createWorkflow(source).also { workflow.value = it }
            if (!current.open(album, side)) return false
            val session = Any()
            openSession = session
            watch = scope.launch(start = CoroutineStart.LAZY) { closeWhenGone(access, album, session) }
            watch?.start()
            true
        }
    }

    /** Ends the session and hides the interface. */
    fun close(): Unit = synchronized(lock) {
        openSession = null
        workflow.value?.close()
        watch?.cancel()
        watch = null
    }

    /** Ends the session once its authorization, or its album in the library, is gone. */
    private suspend fun closeWhenGone(access: OnlineAccessPolicy, album: AlbumArtworkIdentity, session: Any): Unit =
        coroutineScope {
            launch {
                libraryChanges.collect {
                    if (!withContext(libraryDispatcher) { isInLibrary(album) }) endSession(session)
                }
            }
            access.access.first { !it.isAuthorized(OnlineFeature.ALBUM_ARTWORK) }
            endSession(session)
        }

    private fun endSession(session: Any): Unit = synchronized(lock) { if (openSession === session) close() }

    /** The same rule the assigner applies before it saves. */
    private fun isInLibrary(album: AlbumArtworkIdentity): Boolean =
        library().any { it.ownerKey == album.ownerKey && AlbumArtworkCompatibility.isCompatible(album.descriptor, it) }

    fun search(title: String, artist: String?) {
        workflow.value?.search(title, artist)
    }

    fun cancelSearch() {
        workflow.value?.cancelSearch()
    }

    fun selectRelease(release: MusicBrainzId) {
        workflow.value?.selectRelease(release)
    }

    fun clearRelease() {
        workflow.value?.clearRelease()
    }

    fun selectArtwork(image: CoverArtImageId) {
        workflow.value?.selectArtwork(image)
    }

    fun clearArtwork() {
        workflow.value?.clearArtwork()
    }

    fun review() {
        workflow.value?.review()
    }

    fun acknowledge(review: OnlineAlbumArtworkReview, acknowledgement: OnlineAlbumArtworkAcknowledgement, accepted: Boolean) {
        workflow.value?.acknowledge(review, acknowledgement, accepted)
    }

    fun confirm(review: OnlineAlbumArtworkReview) {
        workflow.value?.confirm(review)
    }

    fun dismissReview(review: OnlineAlbumArtworkReview) {
        workflow.value?.dismiss(review)
    }

    companion object {
        private const val STOP_TIMEOUT_MILLIS = 5_000L

        /** [library] and [libraryChanges] are the music library's own; see the constructor. */
        fun forApplication(
            context: Context,
            scope: CoroutineScope,
            library: () -> Collection<AlbumArtworkIdentity>,
            libraryChanges: Flow<*>,
            availability: OnlineAlbumArtworkFeatureAvailability = OnlineAlbumArtworkFeatureAvailability.current
        ): OnlineAlbumArtworkSearchHost {
            val appContext = context.applicationContext
            return OnlineAlbumArtworkSearchHost(
                availability = availability,
                policy = { OnlineAccessPolicy.getInstance(appContext) },
                createWorkflow = { source ->
                    // The one place this feature obtains the operation manager: an explicit open.
                    val manager = OnlineOperationManager.getInstance(appContext)
                    val session = OnlineAlbumArtworkSearchController(manager, source, scope)
                    OnlineAlbumArtworkWorkflow(
                        session = session,
                        assigner = OnlineAlbumArtworkAssigner(
                            manager = manager,
                            session = session,
                            availability = availability,
                            repository = AlbumArtworkRepository(DatabaseProvider.getDatabase(appContext)),
                            assets = VisualAlbumArtworkAssetStore(VisualAssetStore(appContext)),
                            library = library,
                            // Same owner (the ViewModel's job), off the main thread.
                            scope = CoroutineScope(scope.coroutineContext + Dispatchers.Default)
                        ),
                        decoder = AndroidOnlineAlbumArtworkImageDecoder,
                        scope = scope
                    )
                },
                library = library,
                libraryChanges = libraryChanges,
                scope = scope
            )
        }
    }
}
