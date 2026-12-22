package io.github.rsgarrido.sazanami.online.albumartworksearch

import io.github.rsgarrido.sazanami.data.AlbumArtworkIdentity
import io.github.rsgarrido.sazanami.online.MonotonicOnlineClock
import io.github.rsgarrido.sazanami.online.OnlineAuthorizationTicket
import io.github.rsgarrido.sazanami.online.OnlineClock
import io.github.rsgarrido.sazanami.online.OnlineFeature
import io.github.rsgarrido.sazanami.online.OnlineOperation
import io.github.rsgarrido.sazanami.online.OnlineOperationManager
import io.github.rsgarrido.sazanami.online.OnlineOperationResult
import io.github.rsgarrido.sazanami.online.OnlineTemporaryDataHolder
import io.github.rsgarrido.sazanami.online.albumartwork.OnlineAlbumArtworkCandidate
import io.github.rsgarrido.sazanami.online.albumartwork.OnlineAlbumArtworkDiscoverer
import io.github.rsgarrido.sazanami.online.albumartwork.OnlineAlbumArtworkDiscovery
import io.github.rsgarrido.sazanami.online.albumartwork.OnlineAlbumArtworkPreview
import io.github.rsgarrido.sazanami.online.albumartwork.OnlineAlbumArtworkPreviews
import io.github.rsgarrido.sazanami.online.albumartwork.OnlineAlbumArtworkSource
import io.github.rsgarrido.sazanami.online.albumartwork.origin
import io.github.rsgarrido.sazanami.online.catalog.MusicBrainzId
import io.github.rsgarrido.sazanami.online.catalog.OnlineCatalogFailure
import io.github.rsgarrido.sazanami.online.catalog.OnlineCatalogFailureReason
import io.github.rsgarrido.sazanami.online.catalog.OnlineCatalogRequest
import io.github.rsgarrido.sazanami.online.catalog.OnlineCatalogResult
import io.github.rsgarrido.sazanami.online.coverart.CoverArtDownload
import io.github.rsgarrido.sazanami.online.coverart.CoverArtDownloadResult
import io.github.rsgarrido.sazanami.online.coverart.CoverArtImageId
import io.github.rsgarrido.sazanami.online.coverart.CoverArtSize
import io.github.rsgarrido.sazanami.online.musicbrainz.MusicBrainzReleaseCandidate
import io.github.rsgarrido.sazanami.online.musicbrainz.MusicBrainzReleaseSearchPage
import io.github.rsgarrido.sazanami.online.musicbrainz.MusicBrainzReleaseSearchQuery
import io.github.rsgarrido.sazanami.online.musicbrainz.MusicBrainzRequests
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch

/**
 * One online album artwork session at a time, for one library album. Every step follows an
 * explicit user action and runs in its own operation the manager starts for
 * [OnlineFeature.ALBUM_ARTWORK], so consent, revocation and cancellation apply to each:
 *
 * 1. [open] shows the album with its own title and artist as the suggested text. Nothing is sent.
 * 2. [search] sends the text the user confirmed and shows the matching releases. None is
 *    selected, even when there is only one, and no broader search follows.
 * 3. [selectRelease] lists the artwork of the one release the user chose. No image is downloaded.
 * 4. [selectArtwork] downloads and verifies the one image the user chose, and holds it.
 *
 * Each step supersedes everything that followed it. A result arriving for a superseded,
 * cancelled or ended step, or after its authorization ended, is discarded, and results whose
 * authorization ended are dropped for good (re-enabling access never revives them).
 *
 * At most one verified file is held at a time. The session deletes it when another image or
 * release is selected, on a new search, when the session or its owner ends, on revocation, when
 * temporary data is cleared, and after [previewLifetimeMillis], unless [claimPreview] handed it
 * over first. Nothing is assigned, embedded or saved here.
 */
internal class OnlineAlbumArtworkSearchController(
    private val manager: OnlineOperationManager,
    private val source: OnlineAlbumArtworkSource,
    private val scope: CoroutineScope,
    private val ioDispatcher: CoroutineDispatcher = Dispatchers.IO,
    private val clock: OnlineClock = MonotonicOnlineClock,
    private val searchLimit: Int = MusicBrainzRequests.DEFAULT_SEARCH_LIMIT,
    private val previewLifetimeMillis: Long = PREVIEW_LIFETIME_MILLIS,
    /** The date a preview is recorded as acquired; [clock] only measures time. */
    private val wallClock: () -> Long = System::currentTimeMillis
) {
    private val lock = Any()
    private val owner: Job? = scope.coroutineContext[Job]
    private val _state = MutableStateFlow(emptyState())

    val state: StateFlow<OnlineAlbumArtworkSearchState> = _state.asStateFlow()

    /** Valid only while the authorization they were produced under is, like all that follows them. */
    private class HeldReleases(val ticket: OnlineAuthorizationTicket, val candidates: List<MusicBrainzReleaseCandidate>)

    private class PreviewStep(
        val operation: OnlineOperation<CoverArtDownloadResult>,
        val candidate: OnlineAlbumArtworkCandidate,
        val delivery: Delivery
    )

    private class HeldPreview(val preview: OnlineAlbumArtworkPreview, val expiresAt: Long) {
        var expiry: Job? = null
    }

    /**
     * Owns a verified download between the end of its operation, which hands the file over, and
     * the session taking it. A step that is superseded, or whose owner ends, in between closes
     * this, so the file is deleted even if nobody is left to receive the result.
     */
    private class Delivery {
        private var download: CoverArtDownload? = null
        private var closed = false

        @Synchronized
        fun offer(arrived: CoverArtDownload) {
            if (closed) arrived.release() else download = arrived
        }

        @Synchronized
        fun take(): CoverArtDownload? = download.also { download = null }

        @Synchronized
        fun close() {
            closed = true
            download?.release()
            download = null
        }
    }

    // Guarded by [lock].
    private var nextSessionId = 0L
    private var sessionOpen = false
    private var activeSearch: OnlineOperation<OnlineCatalogResult<MusicBrainzReleaseSearchPage>>? = null
    private var releases: HeldReleases? = null
    private var activeDiscovery: OnlineOperation<OnlineAlbumArtworkDiscovery>? = null
    private var artwork: List<OnlineAlbumArtworkCandidate> = emptyList()
    private var activePreview: PreviewStep? = null
    private var preview: HeldPreview? = null

    private val holder = object : OnlineTemporaryDataHolder {
        // Everything else follows from held releases.
        override fun hasTemporaryData(): Boolean = synchronized(lock) { activeSearch != null || releases != null }

        override fun clearTemporaryData(): Unit = synchronized(lock) { if (hasTemporaryData()) discardSearchLocked() }

        override fun pruneTemporaryData(): Unit = synchronized(lock) { discardIfRevokedLocked() }
    }

    private val registration = manager.registerTemporaryDataHolder(holder)

    init {
        require(previewLifetimeMillis > 0L)
        // The owner's end cancels every operation started with it; this releases the rest.
        owner?.invokeOnCompletion {
            registration.dispose()
            close()
        }
    }

    // --- Session ---------------------------------------------------------------------------------

    /**
     * Starts a new session for [album], ending any earlier one with everything it held. Reads
     * nothing and sends nothing.
     */
    fun open(album: AlbumArtworkIdentity): Boolean = synchronized(lock) {
        if (owner?.isActive == false) return false
        discardSearchLocked()
        sessionOpen = true
        val descriptor = album.descriptor
        val suggested = MusicBrainzReleaseSearchQuery.fromLibrary(descriptor.displayTitle, descriptor.displayArtist, searchLimit)
        _state.value = emptyState().copy(target = OnlineAlbumArtworkSearchTarget(++nextSessionId, album, suggested))
        true
    }

    /** Ends the session: cancels its steps and deletes the preview it holds. */
    fun close(): Unit = synchronized(lock) {
        discardSearchLocked()
        sessionOpen = false
        _state.value = emptyState()
    }

    // --- Release search ----------------------------------------------------------------------------

    /**
     * Explicitly searches releases for exactly [title] and, unless blank, [artist], superseding
     * any earlier search with all that followed it. Invalid text sends nothing.
     */
    fun search(title: String, artist: String?) {
        val started = synchronized(lock) {
            if (!sessionOpen || owner?.isActive == false) return
            discardSearchLocked()
            val query = MusicBrainzReleaseSearchQuery(title.trim(), artist?.trim()?.takeUnless(String::isEmpty), searchLimit)
            val built = MusicBrainzRequests.searchReleases(OnlineFeature.ALBUM_ARTWORK, query)
            if (built is OnlineCatalogRequest.Invalid) {
                publishLocked { it.copy(search = OnlineReleaseSearchStatus.InvalidQuery(built.problem)) }
                return
            }
            val operation = manager.start(OnlineFeature.ALBUM_ARTWORK, owner = owner) { source.searchReleases(this, query) }
            activeSearch = operation
            publishLocked { it.copy(search = OnlineReleaseSearchStatus.Searching) }
            operation
        }
        scope.launch { finishSearch(started, started.await()) }
    }

    /** Cancels the active search; an answer arriving later is discarded. */
    fun cancelSearch(): Unit = synchronized(lock) {
        val operation = activeSearch ?: return@synchronized
        activeSearch = null
        operation.cancel()
        publishLocked { it.copy(search = OnlineReleaseSearchStatus.Cancelled) }
    }

    private fun finishSearch(
        operation: OnlineOperation<OnlineCatalogResult<MusicBrainzReleaseSearchPage>>,
        result: OnlineOperationResult<OnlineCatalogResult<MusicBrainzReleaseSearchPage>>
    ): Unit = synchronized(lock) {
        // Superseded, cancelled, or its session ended: the answer is dropped.
        if (activeSearch !== operation) return@synchronized
        activeSearch = null
        val status: OnlineReleaseSearchStatus = outcome(
            operation, result,
            notAuthorized = OnlineReleaseSearchStatus.NotAuthorized,
            cancelled = OnlineReleaseSearchStatus.Cancelled,
            failed = OnlineReleaseSearchStatus::Failed
        ) { ticket, answer ->
            when (answer) {
                is OnlineCatalogResult.Found -> {
                    val page = answer.value
                    if (page.candidates.isEmpty()) {
                        OnlineReleaseSearchStatus.NoResults(page.skippedRecords)
                    } else {
                        releases = HeldReleases(ticket, page.candidates)
                        OnlineReleaseSearchStatus.Results(page.candidates, page.totalCount, page.truncated, page.skippedRecords)
                    }
                }
                OnlineCatalogResult.NotFound -> OnlineReleaseSearchStatus.NoResults(skippedRecords = 0)
                is OnlineCatalogResult.Failed ->
                    if (answer.failure.endedAuthorization) OnlineReleaseSearchStatus.NotAuthorized
                    else OnlineReleaseSearchStatus.Failed(answer.failure)
            }
        }
        publishLocked { it.copy(search = status) }
    }

    // --- Release selection -------------------------------------------------------------------------

    /**
     * Lists the artwork of [release], which must be one of the current results. Supersedes the
     * artwork and preview of any release selected before. Returns whether it started.
     */
    fun selectRelease(release: MusicBrainzId): Boolean {
        val started = synchronized(lock) {
            val held = authorizedReleasesLocked() ?: return false
            val candidate = held.candidates.firstOrNull { it.release.id == release } ?: return false
            discardReleaseLocked()
            val operation = manager.start(OnlineFeature.ALBUM_ARTWORK, owner = owner) {
                OnlineAlbumArtworkDiscoverer.discover(source, this, release)
            }
            activeDiscovery = operation
            publishLocked { it.copy(selectedRelease = candidate, artwork = OnlineReleaseArtworkStatus.Loading) }
            operation
        }
        scope.launch { finishDiscovery(started, started.await()) }
        return true
    }

    /** Returns to the releases; the selected one's lookup, artwork and preview are discarded. */
    fun clearRelease(): Unit = synchronized(lock) { discardReleaseLocked() }

    private fun finishDiscovery(
        operation: OnlineOperation<OnlineAlbumArtworkDiscovery>,
        result: OnlineOperationResult<OnlineAlbumArtworkDiscovery>
    ): Unit = synchronized(lock) {
        if (activeDiscovery !== operation) return@synchronized
        activeDiscovery = null
        val status: OnlineReleaseArtworkStatus = outcome(
            operation, result,
            notAuthorized = OnlineReleaseArtworkStatus.NotAuthorized,
            cancelled = OnlineReleaseArtworkStatus.Cancelled,
            failed = OnlineReleaseArtworkStatus::Failed
        ) { _, discovery ->
            when (discovery) {
                is OnlineAlbumArtworkDiscovery.Found -> {
                    artwork = discovery.candidates
                    OnlineReleaseArtworkStatus.Found(discovery)
                }
                is OnlineAlbumArtworkDiscovery.Unavailable -> OnlineReleaseArtworkStatus.Unavailable(discovery)
                is OnlineAlbumArtworkDiscovery.Failed ->
                    if (discovery.failure.endedAuthorization) OnlineReleaseArtworkStatus.NotAuthorized
                    else OnlineReleaseArtworkStatus.Failed(discovery.failure)
            }
        }
        publishLocked { it.copy(artwork = status) }
    }

    // --- Artwork selection and preview -------------------------------------------------------------

    /**
     * Downloads and verifies [image], one of the selected release's candidates, at [size] or, when
     * null, at the largest size advertised for it. A size that is not advertised is refused. The
     * preview held before is deleted first. Returns whether it started.
     */
    fun selectArtwork(image: CoverArtImageId, size: CoverArtSize? = null): Boolean {
        val started = synchronized(lock) {
            authorizedReleasesLocked() ?: return false
            val candidate = artwork.firstOrNull { it.id == image } ?: return false
            val requested = size ?: candidate.largestSize
            if (requested !in candidate.sizes) return false
            discardPreviewLocked()
            val delivery = Delivery()
            val operation = manager.start(OnlineFeature.ALBUM_ARTWORK, owner = owner) {
                OnlineAlbumArtworkPreviews.acquire(source, this, candidate, requested, ioDispatcher)
                    .also { if (it is CoverArtDownloadResult.Downloaded) delivery.offer(it.download) }
            }
            val step = PreviewStep(operation, candidate, delivery)
            activePreview = step
            publishLocked {
                it.copy(selection = OnlineAlbumArtworkSelection(candidate, requested, OnlineAlbumArtworkPreviewStatus.Loading))
            }
            step
        }
        scope.launch { finishPreview(started, started.operation.await()) }
        return true
    }

    /** Returns to the candidates; the preview or its download is discarded. */
    fun clearArtwork(): Unit = synchronized(lock) { discardPreviewLocked() }

    /**
     * The album [shown] was found for, while the session holds that preview and could hand it
     * over; null otherwise. Nothing changes hands.
     */
    fun albumOf(shown: OnlineAlbumArtworkPreview): AlbumArtworkIdentity? = synchronized(lock) {
        if (usablePreviewLocked(shown) == null) null else _state.value.target?.album
    }

    /**
     * Hands over [shown], the preview the session currently holds, for a use of exactly these
     * bytes without another download. On true the caller owns it and must release it: ending or
     * continuing the session no longer affects it. On false (it was replaced, has expired, or is
     * no longer authorized) nothing changes hands, and [shown] must not be used.
     */
    fun claimPreview(shown: OnlineAlbumArtworkPreview): Boolean = synchronized(lock) {
        val held = usablePreviewLocked(shown) ?: return false
        held.expiry?.cancel()
        preview = null
        publishPreviewLocked(OnlineAlbumArtworkPreviewStatus.Claimed)
        true
    }

    /** The held preview if it is [shown], still authorized, not expired and still on disk. */
    private fun usablePreviewLocked(shown: OnlineAlbumArtworkPreview): HeldPreview? {
        val held = preview?.takeIf { it.preview === shown } ?: return null
        authorizedReleasesLocked() ?: return null
        if (clock.nowMillis() >= held.expiresAt || !held.preview.isAvailable) {
            expireLocked(held)
            return null
        }
        return held
    }

    private fun finishPreview(step: PreviewStep, result: OnlineOperationResult<CoverArtDownloadResult>): Unit =
        synchronized(lock) {
            // Whoever superseded the step has closed its delivery.
            if (activePreview !== step) return@synchronized
            activePreview = null
            val status: OnlineAlbumArtworkPreviewStatus = outcome(
                step.operation, result,
                notAuthorized = OnlineAlbumArtworkPreviewStatus.NotAuthorized,
                cancelled = OnlineAlbumArtworkPreviewStatus.Cancelled,
                failed = OnlineAlbumArtworkPreviewStatus::Failed
            ) { _, answer ->
                when (answer) {
                    is CoverArtDownloadResult.Downloaded -> holdPreviewLocked(step)
                    is CoverArtDownloadResult.Rejected -> OnlineAlbumArtworkPreviewStatus.Rejected(answer.problem)
                    CoverArtDownloadResult.NotFound -> OnlineAlbumArtworkPreviewStatus.NotFound
                    is CoverArtDownloadResult.Failed ->
                        if (answer.failure.endedAuthorization) OnlineAlbumArtworkPreviewStatus.NotAuthorized
                        else OnlineAlbumArtworkPreviewStatus.Failed(answer.failure)
                }
            }
            step.delivery.close()
            publishPreviewLocked(status)
        }

    private fun holdPreviewLocked(step: PreviewStep): OnlineAlbumArtworkPreviewStatus {
        val download = step.delivery.take()
        if (download == null || !download.isAvailable) {
            download?.release()
            return OnlineAlbumArtworkPreviewStatus.Expired
        }
        val held = HeldPreview(
            OnlineAlbumArtworkPreview(download, step.candidate, wallClock()),
            clock.nowMillis() + previewLifetimeMillis
        )
        preview = held
        held.expiry = scope.launch {
            clock.delayUntil(held.expiresAt)
            synchronized(lock) { if (preview === held) expireLocked(held) }
        }
        return OnlineAlbumArtworkPreviewStatus.Ready(held.preview)
    }

    // --- Superseding, expiry and revocation ----------------------------------------------------------

    /** Drops the search and everything after it. */
    private fun discardSearchLocked() {
        activeSearch?.cancel()
        activeSearch = null
        releases = null
        discardReleaseLocked()
        publishLocked { it.copy(search = OnlineReleaseSearchStatus.Idle) }
    }

    /** Drops the selected release's lookup and everything after it. */
    private fun discardReleaseLocked() {
        activeDiscovery?.cancel()
        activeDiscovery = null
        artwork = emptyList()
        discardPreviewLocked()
        publishLocked { it.copy(selectedRelease = null, artwork = OnlineReleaseArtworkStatus.None) }
    }

    /** Drops the selected image: cancels its download, or deletes the file it left. */
    private fun discardPreviewLocked() {
        activePreview?.let { step ->
            step.operation.cancel()
            step.delivery.close()
        }
        activePreview = null
        releasePreviewLocked()
        publishLocked { it.copy(selection = null) }
    }

    private fun releasePreviewLocked() {
        val held = preview ?: return
        preview = null
        held.expiry?.cancel()
        held.preview.release()
    }

    private fun expireLocked(held: HeldPreview) {
        if (preview !== held) return
        releasePreviewLocked()
        publishPreviewLocked(OnlineAlbumArtworkPreviewStatus.Expired)
    }

    /** The current results, unless their authorization has ended; then everything is discarded. */
    private fun authorizedReleasesLocked(): HeldReleases? {
        discardIfRevokedLocked()
        return releases
    }

    /**
     * Results whose authorization ended are discarded for good; re-enabling never revives them.
     * A revocation ends every ticket issued before it, so when the releases' ticket is still
     * valid, so are those of the artwork and preview obtained after them.
     */
    private fun discardIfRevokedLocked() {
        val held = releases ?: return
        if (manager.ticketIsValid(held.ticket)) return
        discardSearchLocked()
        publishLocked { it.copy(search = OnlineReleaseSearchStatus.NotAuthorized) }
    }

    private val OnlineCatalogFailure.endedAuthorization: Boolean
        get() = reason == OnlineCatalogFailureReason.NOT_AUTHORIZED || reason == OnlineCatalogFailureReason.AUTHORIZATION_REVOKED

    /** A completed step counts only while its authorization is still valid. */
    private inline fun <T, S> outcome(
        operation: OnlineOperation<T>,
        result: OnlineOperationResult<T>,
        notAuthorized: S,
        cancelled: S,
        failed: (OnlineCatalogFailure?) -> S,
        completed: (OnlineAuthorizationTicket, T) -> S
    ): S = when (result) {
        is OnlineOperationResult.Completed -> {
            val ticket = operation.ticket
            if (ticket == null || !manager.ticketIsValid(ticket)) notAuthorized else completed(ticket, result.value)
        }
        OnlineOperationResult.NotAuthorized -> notAuthorized
        OnlineOperationResult.Cancelled -> cancelled
        is OnlineOperationResult.Failed -> failed(null)
    }

    private fun publishPreviewLocked(status: OnlineAlbumArtworkPreviewStatus) =
        publishLocked { it.copy(selection = it.selection?.with(status)) }

    private inline fun publishLocked(transform: (OnlineAlbumArtworkSearchState) -> OnlineAlbumArtworkSearchState) {
        _state.value = transform(_state.value)
    }

    private fun emptyState() = OnlineAlbumArtworkSearchState(source.origin)

    companion object {
        /** How long a verified preview is held without being claimed. */
        const val PREVIEW_LIFETIME_MILLIS = 30L * 60L * 1000L
    }
}
