package io.github.rsgarrido.sazanami.online

import android.content.Context
import io.github.rsgarrido.sazanami.data.ArtistIdentity
import io.github.rsgarrido.sazanami.data.ArtistPictureRepository
import io.github.rsgarrido.sazanami.data.local.DatabaseProvider
import io.github.rsgarrido.sazanami.online.artistpictureassignment.ArtistPictureReplacementConfirmation
import io.github.rsgarrido.sazanami.online.artistpictureassignment.OnlineArtistPictureAssigner
import io.github.rsgarrido.sazanami.online.artistpictureassignment.RepositoryArtistPictureAssignments
import io.github.rsgarrido.sazanami.online.artistpictures.OnlineArtistPictureSource
import io.github.rsgarrido.sazanami.online.artistpictures.OnlineArtistPicturesFeatureAvailability
import io.github.rsgarrido.sazanami.online.artistpictures.VisualAssetArtistPictureStore
import io.github.rsgarrido.sazanami.online.artistpicturesearch.AndroidArtistPicturePreviewDecoder
import io.github.rsgarrido.sazanami.online.artistpicturesearch.ArtistPictureSearchState
import io.github.rsgarrido.sazanami.online.artistpicturesearch.OnlineArtistPictureSearchController
import io.github.rsgarrido.sazanami.online.catalog.MusicBrainzId
import io.github.rsgarrido.sazanami.online.wikimedia.CommonsFileName
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.Job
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

/**
 * The composition point for online artist pictures, owned by the music ViewModel and bounded by
 * its scope. It exists in every build, but holds nothing and starts nothing unless
 * [OnlineArtistPicturesFeatureAvailability] allows the feature:
 *
 * - Reading [entryAvailable] creates the consent policy (local storage only) the first time an
 *   artist screen observes it; the operation manager, the session controller and the assigner
 *   are created only when the user explicitly opens a search. Opening a search sends nothing.
 * - Closing the interface ends its session: its steps are cancelled and their results, previews
 *   and confirmations discarded, as is a save not yet past its commit boundary. Reopening, for the
 *   same or another artist, starts a new session.
 * - Losing the artist pictures authorization (settings, backup restore) closes the interface.
 * - A saved picture is the artist's picture from then on, offline, whatever happens to online
 *   access afterwards; the library shows it as soon as its assignment is written.
 *
 * Authorization, staleness and assignment are the controller's and the assigner's: every action
 * is delegated, and nothing here adds a separate authorization or persistence path.
 */
internal class OnlineArtistPictureSearchHost(
    availability: OnlineArtistPicturesFeatureAvailability,
    private val policy: () -> OnlineAccessPolicy,
    private val createController: (OnlineArtistPictureSource) -> OnlineArtistPictureSearchController,
    private val scope: CoroutineScope
) {
    /** The source results come from, or null when online artist pictures do not exist in this build. */
    val source: OnlineArtistPictureSource? = availability.sourceOrNull

    private val lock = Any()
    // Guarded by [lock].
    private var accessWatch: Job? = null

    private val controller = MutableStateFlow<OnlineArtistPictureSearchController?>(null)
    private val _visible = MutableStateFlow(false)

    /** Whether the search interface is shown. */
    val visible: StateFlow<Boolean> = _visible.asStateFlow()

    @OptIn(ExperimentalCoroutinesApi::class)
    val session: StateFlow<ArtistPictureSearchState> = controller
        .flatMapLatest { it?.state ?: flowOf(ArtistPictureSearchState()) }
        .stateIn(scope, SharingStarted.Eagerly, ArtistPictureSearchState())

    /**
     * True while entry points may be offered: the feature exists in this build, and online access
     * and the artist pictures category are both authorized. Display only; every action is rechecked.
     */
    val entryAvailable: StateFlow<Boolean> = if (source == null) {
        MutableStateFlow(false).asStateFlow()
    } else {
        flow { emitAll(policy().access.map { it.isAuthorized(OnlineFeature.ARTIST_PICTURES) }) }
            .distinctUntilChanged()
            .stateIn(scope, SharingStarted.WhileSubscribed(STOP_TIMEOUT_MILLIS), false)
    }

    /**
     * Opens the interface with a new session for [identity], named [displayName] in the library.
     * Ignored unless the feature is available and authorized and the artist can have a picture of
     * its own. Never sends a request.
     */
    fun open(identity: ArtistIdentity, displayName: String): Boolean {
        val source = source ?: return false
        if (!identity.supportsCustomPicture) return false
        val access = policy()
        if (!access.isAuthorized(OnlineFeature.ARTIST_PICTURES)) return false
        val current = synchronized(lock) {
            if (accessWatch == null) {
                accessWatch = scope.launch {
                    access.access.collect { state -> if (!state.isAuthorized(OnlineFeature.ARTIST_PICTURES)) close() }
                }
            }
            controller.value ?: createController(source).also { controller.value = it }
        }
        if (!current.open(identity, displayName)) return false
        _visible.value = true
        return true
    }

    /** Ends the session and hides the interface. */
    fun close() {
        controller.value?.close()
        _visible.value = false
    }

    fun search(text: String) {
        if (!_visible.value) return
        controller.value?.search(text)
    }

    fun cancelSearch() {
        controller.value?.cancelSearch()
    }

    fun selectArtist(artist: MusicBrainzId) {
        if (!_visible.value) return
        controller.value?.selectArtist(artist)
    }

    fun clearArtist() {
        controller.value?.clearArtist()
    }

    fun inspect(file: CommonsFileName) {
        if (!_visible.value) return
        controller.value?.inspect(file)
    }

    fun clearInspection() {
        controller.value?.clearInspection()
    }

    fun save() {
        if (!_visible.value) return
        controller.value?.save()
    }

    fun confirmReplacement(confirmation: ArtistPictureReplacementConfirmation) {
        if (!_visible.value) return
        controller.value?.confirmReplacement(confirmation)
    }

    fun dismissReplacement() {
        controller.value?.dismissReplacement()
    }

    companion object {
        private const val STOP_TIMEOUT_MILLIS = 5_000L

        /**
         * [folderArtwork] identifies the artist's folder artwork (or returns null when it has
         * none): it is what a replacement confirmation shows and what the assignment's commit
         * rechecks. It may read file metadata, so the assigner runs off the main thread.
         */
        fun forApplication(
            context: Context,
            scope: CoroutineScope,
            folderArtwork: (artistKey: String) -> String?,
            availability: OnlineArtistPicturesFeatureAvailability = OnlineArtistPicturesFeatureAvailability.current
        ): OnlineArtistPictureSearchHost {
            val appContext = context.applicationContext
            return OnlineArtistPictureSearchHost(
                availability = availability,
                policy = { OnlineAccessPolicy.getInstance(appContext) },
                createController = { source ->
                    // The one place this feature obtains the operation manager: an explicit open.
                    val manager = OnlineOperationManager.getInstance(appContext)
                    OnlineArtistPictureSearchController(
                        manager = manager,
                        source = source,
                        assigner = OnlineArtistPictureAssigner(
                            manager = manager,
                            source = source,
                            assignments = RepositoryArtistPictureAssignments(
                                ArtistPictureRepository(DatabaseProvider.getDatabase(appContext))
                            ),
                            assets = VisualAssetArtistPictureStore(appContext),
                            folderArtwork = folderArtwork,
                            // Same owner (the ViewModel's job), off the main thread.
                            scope = CoroutineScope(scope.coroutineContext + Dispatchers.Default)
                        ),
                        previews = AndroidArtistPicturePreviewDecoder,
                        scope = scope
                    )
                },
                scope = scope
            )
        }
    }
}
