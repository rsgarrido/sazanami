package io.github.rsgarrido.sazanami.online.metadatasearch

import io.github.rsgarrido.sazanami.data.EmbeddedMetadataReview
import io.github.rsgarrido.sazanami.data.EmbeddedMetadataReviewer
import io.github.rsgarrido.sazanami.data.ReviewedEmbeddedMetadata
import io.github.rsgarrido.sazanami.data.ReviewedMetadataField
import io.github.rsgarrido.sazanami.data.Song
import io.github.rsgarrido.sazanami.data.agreesWith
import io.github.rsgarrido.sazanami.data.toBatchMetadataTargetId
import io.github.rsgarrido.sazanami.online.OnlineAuthorizationTicket
import io.github.rsgarrido.sazanami.online.OnlineFeature
import io.github.rsgarrido.sazanami.online.OnlineOperation
import io.github.rsgarrido.sazanami.online.OnlineOperationManager
import io.github.rsgarrido.sazanami.online.OnlineOperationResult
import io.github.rsgarrido.sazanami.online.OnlineOperationScope
import io.github.rsgarrido.sazanami.online.OnlineTemporaryDataHolder
import io.github.rsgarrido.sazanami.online.catalog.MusicBrainzId
import io.github.rsgarrido.sazanami.online.catalog.OnlineCatalogFailureReason
import io.github.rsgarrido.sazanami.online.catalog.OnlineCatalogRequest
import io.github.rsgarrido.sazanami.online.catalog.OnlineCatalogResult
import io.github.rsgarrido.sazanami.online.metadata.OnlineDurationEvidence
import io.github.rsgarrido.sazanami.online.metadata.OnlineMetadataComparer
import io.github.rsgarrido.sazanami.online.metadata.OnlineMetadataComparison
import io.github.rsgarrido.sazanami.online.metadata.OnlineMetadataProposal
import io.github.rsgarrido.sazanami.online.metadata.OnlineMetadataSelectionShortcut
import io.github.rsgarrido.sazanami.online.metadata.OnlineMetadataSource
import io.github.rsgarrido.sazanami.online.metadata.OnlineRecordingMatch
import io.github.rsgarrido.sazanami.online.metadata.OnlineReleaseMatch
import io.github.rsgarrido.sazanami.online.metadata.OnlineTrackMatch
import io.github.rsgarrido.sazanami.online.metadata.origin
import io.github.rsgarrido.sazanami.online.musicbrainz.MusicBrainzRecordingSearchPage
import io.github.rsgarrido.sazanami.online.musicbrainz.MusicBrainzRecordingSearchQuery
import io.github.rsgarrido.sazanami.online.musicbrainz.MusicBrainzReleaseBrowsePage
import io.github.rsgarrido.sazanami.online.musicbrainz.MusicBrainzReleaseTracks
import io.github.rsgarrido.sazanami.online.musicbrainz.MusicBrainzReleaseTracksLookup
import io.github.rsgarrido.sazanami.online.musicbrainz.MusicBrainzRequests
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * One online metadata session at a time, for one local track. Every request follows an explicit
 * user action and runs in its own operation the manager starts for [OnlineFeature.METADATA]:
 *
 * 1. [open] reads what the file itself holds, and suggests it as the text to search. Nothing is sent.
 * 2. [search] sends the text the user reviewed and shows the matching recordings.
 * 3. [selectRecording] lists the releases the chosen recording is on.
 * 4. [selectRelease] looks up the tracks of the chosen release, and shows where the recording is on it.
 * 5. [selectTrack] compares the chosen track with the file, which is read again for it.
 *
 * Nothing is ever selected for the user, however few candidates there are, and more of a list is
 * requested only with [loadMoreRecordings] and [loadMoreReleases]. Each step supersedes everything
 * that followed it: a result arriving for a superseded, cancelled or ended step, or after its
 * authorization ended, is discarded, and re-enabling access never revives any.
 *
 * This only reads the file. It has no way to write one, and whoever makes the selected changes has
 * to confirm the comparison's baseline first.
 */
internal class OnlineMetadataSearchController(
    private val manager: OnlineOperationManager,
    private val source: OnlineMetadataSource,
    private val scope: CoroutineScope,
    private val ioDispatcher: CoroutineDispatcher = Dispatchers.IO,
    private val searchLimit: Int = MusicBrainzRequests.DEFAULT_SEARCH_LIMIT,
    /** Blocking; run on [ioDispatcher]. */
    private val reviewTrack: (Song) -> EmbeddedMetadataReview = EmbeddedMetadataReviewer::review
) {
    private val lock = Any()
    private val owner: Job? = scope.coroutineContext[Job]
    private val _state = MutableStateFlow(OnlineMetadataSearchState(source.origin))

    val state: StateFlow<OnlineMetadataSearchState> = _state.asStateFlow()

    /** The open session; the results that follow from it are in the state. */
    private class Session(val song: Song) {
        var reviewed: ReviewedEmbeddedMetadata? = null
        val localMillis: Long? get() = song.duration.takeIf { it > 0L }
    }

    /** What the recordings were found for, valid only while the authorization they came under is, like all that follows them. */
    private class HeldSearch(val ticket: OnlineAuthorizationTicket, val query: MusicBrainzRecordingSearchQuery)

    private enum class Step { RECORDINGS, RELEASES, TRACKS }

    /** [publish] shows how the request goes: running, cancelled, or what came of it. */
    private class ActiveStep<T>(
        val operation: OnlineOperation<OnlineCatalogResult<T>>,
        val publish: (OnlineMetadataStep<T>, OnlineAuthorizationTicket?) -> Unit
    ) {
        fun cancel() {
            operation.cancel()
            publish(OnlineMetadataStep.Cancelled, null)
        }
    }

    // Guarded by [lock].
    private var nextSessionId = 0L
    private var session: Session? = null
    private val active = mutableMapOf<Step, ActiveStep<*>>()
    private var held: HeldSearch? = null
    private var releaseTracks: MusicBrainzReleaseTracks? = null
    /** Identifies the comparison that is being made; another one supersedes it. */
    private var comparing: Any? = null

    private val holder = object : OnlineTemporaryDataHolder {
        // Everything else follows from held recordings.
        override fun hasTemporaryData(): Boolean = synchronized(lock) { active.isNotEmpty() || held != null }

        override fun clearTemporaryData(): Unit = synchronized(lock) { if (hasTemporaryData()) discardSearchLocked() }

        override fun pruneTemporaryData() {
            synchronized(lock) { discardIfRevokedLocked() }
        }
    }

    private val registration = manager.registerTemporaryDataHolder(holder)

    init {
        // The owner's end cancels every operation started with it; this releases the rest.
        owner?.invokeOnCompletion {
            registration.dispose()
            close()
        }
    }

    // --- Session ---------------------------------------------------------------------------------

    /** Starts a new session for [song], ending any earlier one with everything it found. Sends nothing. */
    fun open(song: Song): Boolean {
        val opened = synchronized(lock) {
            if (owner?.isActive == false) return false
            discardSearchLocked()
            _state.value = OnlineMetadataSearchState(
                origin = source.origin,
                target = OnlineMetadataSearchTarget(++nextSessionId, song.toBatchMetadataTargetId(baseline = null)),
                local = OnlineLocalTrackStatus.Reading
            )
            Session(song).also { session = it }
        }
        scope.launch {
            val review = readTrack(song)
            synchronized(lock) { if (session === opened) finishOpeningLocked(opened, review) }
        }
        return true
    }

    /** Ends the session and cancels its steps. */
    fun close(): Unit = synchronized(lock) {
        discardSearchLocked()
        session = null
        _state.value = OnlineMetadataSearchState(source.origin)
    }

    private fun finishOpeningLocked(opened: Session, review: EmbeddedMetadataReview) {
        val status = when (review) {
            is EmbeddedMetadataReview.Read -> {
                opened.reviewed = review.metadata
                OnlineLocalTrackStatus.Ready(review.metadata, suggestedQuery(review.metadata))
            }
            EmbeddedMetadataReview.Missing -> OnlineLocalTrackStatus.Missing
            EmbeddedMetadataReview.Unreadable -> OnlineLocalTrackStatus.Unreadable
        }
        publishLocked { state ->
            val track = opened.song.toBatchMetadataTargetId(opened.reviewed?.baseline)
            state.copy(local = status, target = state.target?.let { OnlineMetadataSearchTarget(it.sessionId, track) })
        }
    }

    private suspend fun readTrack(song: Song): EmbeddedMetadataReview = try {
        withContext(ioDispatcher) { reviewTrack(song) }
    } catch (cancelled: CancellationException) {
        throw cancelled
    } catch (_: Exception) {
        EmbeddedMetadataReview.Unreadable
    }

    // --- Recordings ------------------------------------------------------------------------------

    /**
     * Explicitly searches recordings for exactly [title], [artist] and, unless blank, [album],
     * superseding any earlier search with all that followed it. Invalid text sends nothing, and
     * nothing is searched for a file that could not be read. Returns whether a request was started.
     */
    fun search(title: String, artist: String, album: String?): Boolean = synchronized(lock) {
        if (session?.reviewed == null || owner?.isActive == false) return false
        discardSearchLocked()
        val query = MusicBrainzRecordingSearchQuery(title.trim(), artist.trim(), album?.trim()?.takeUnless(String::isEmpty), searchLimit)
        val built = MusicBrainzRequests.searchRecordings(OnlineFeature.METADATA, query)
        if (built is OnlineCatalogRequest.Invalid) {
            publishLocked { it.copy(recordings = OnlineMetadataStep.InvalidQuery(built.problem)) }
            return false
        }
        requestRecordingsLocked(query, offset = 0) { step, ticket ->
            if (step is OnlineMetadataStep.Done) held = ticket?.let { HeldSearch(it, query) }
            publishLocked { it.copy(recordings = step) }
        }
        true
    }

    /** Requests the next page of the same search, if there is one and none is on its way. */
    fun loadMoreRecordings(): Boolean = synchronized(lock) {
        val search = authorizedSearchLocked() ?: return false
        val shown = (_state.value.recordings as? OnlineMetadataStep.Done)?.value ?: return false
        val offset = shown.nextOffset ?: return false
        if (Step.RECORDINGS in active) return false
        requestRecordingsLocked(search.query, offset) { step, _ ->
            publishLocked { it.copy(recordings = OnlineMetadataStep.Done(shown.continuedWith(step) { match -> match.candidate.recording.id })) }
        }
        true
    }

    /** Cancels the search, or the request for more of it; what was found before stays. */
    fun cancelSearch() = cancel(Step.RECORDINGS)

    private fun requestRecordingsLocked(
        query: MusicBrainzRecordingSearchQuery,
        offset: Int,
        publish: (OnlineMetadataStep<OnlineMetadataResults<OnlineRecordingMatch>>, OnlineAuthorizationTicket?) -> Unit
    ) {
        val localMillis = session?.localMillis
        startLocked(Step.RECORDINGS, { source.findRecordings(this, query, offset) }) { step: OnlineMetadataStep<MusicBrainzRecordingSearchPage>, ticket ->
            publish(
                step.map { page ->
                    val matches = page.candidates.map {
                        OnlineRecordingMatch(it, OnlineDurationEvidence(localMillis, it.recording.lengthMillis))
                    }
                    OnlineMetadataResults(matches, page.totalCount, page.nextOffset, page.skippedRecords)
                },
                ticket
            )
        }
    }

    // --- Releases ----------------------------------------------------------------------------------

    /**
     * Lists the releases of [recording], which must be one of the current results. Supersedes all
     * that followed any recording selected before. Returns whether it started.
     */
    fun selectRecording(recording: MusicBrainzId): Boolean = synchronized(lock) {
        authorizedSearchLocked() ?: return false
        val shown = (_state.value.recordings as? OnlineMetadataStep.Done)?.value ?: return false
        val match = shown.matches.firstOrNull { it.candidate.recording.id == recording } ?: return false
        discardRecordingLocked()
        publishLocked { it.copy(selectedRecording = match) }
        requestReleasesLocked(recording, offset = 0) { step -> publishLocked { it.copy(releases = step) } }
        true
    }

    /** Requests the next page of the chosen recording's releases, if there is one and none is on its way. */
    fun loadMoreReleases(): Boolean = synchronized(lock) {
        authorizedSearchLocked() ?: return false
        val recording = _state.value.selectedRecording?.candidate?.recording?.id ?: return false
        val shown = (_state.value.releases as? OnlineMetadataStep.Done)?.value ?: return false
        val offset = shown.nextOffset ?: return false
        if (Step.RELEASES in active) return false
        requestReleasesLocked(recording, offset) { step ->
            publishLocked { it.copy(releases = OnlineMetadataStep.Done(shown.continuedWith(step) { match -> match.release.id })) }
        }
        true
    }

    fun cancelReleases() = cancel(Step.RELEASES)

    /** Returns to the recordings; the selected one's releases and all that followed are discarded. */
    fun clearRecording(): Unit = synchronized(lock) { discardRecordingLocked() }

    private fun requestReleasesLocked(
        recording: MusicBrainzId,
        offset: Int,
        publish: (OnlineMetadataStep<OnlineMetadataResults<OnlineReleaseMatch>>) -> Unit
    ) = startLocked(Step.RELEASES, { source.releasesOf(this, recording, offset) }) { step: OnlineMetadataStep<MusicBrainzReleaseBrowsePage>, _ ->
        publish(step.map { OnlineMetadataResults(it.releases.map(::OnlineReleaseMatch), it.totalCount, it.nextOffset, it.skippedRecords) })
    }

    // --- Tracks ------------------------------------------------------------------------------------

    /**
     * Looks up the tracks of [release], one of the current results, and shows every place the
     * chosen recording has on it. Another release or recording in its place is reported, not used.
     */
    fun selectRelease(release: MusicBrainzId): Boolean = synchronized(lock) {
        authorizedSearchLocked() ?: return false
        val recording = _state.value.selectedRecording?.candidate?.recording?.id ?: return false
        val shown = (_state.value.releases as? OnlineMetadataStep.Done)?.value ?: return false
        val match = shown.matches.firstOrNull { it.release.id == release } ?: return false
        discardReleaseLocked()
        publishLocked { it.copy(selectedRelease = match) }
        startLocked(Step.TRACKS, { source.tracksOf(this, release) }) { step: OnlineMetadataStep<MusicBrainzReleaseTracksLookup>, _ ->
            val tracks = if (step is OnlineMetadataStep.Done) placesOfLocked(step.value, release, recording) else step.withoutValue()
            publishLocked { it.copy(tracks = tracks) }
        }
        true
    }

    fun cancelTracks() = cancel(Step.TRACKS)

    /** Returns to the releases; the selected one's tracks and the comparison are discarded. */
    fun clearRelease(): Unit = synchronized(lock) { discardReleaseLocked() }

    private fun placesOfLocked(
        lookup: MusicBrainzReleaseTracksLookup,
        release: MusicBrainzId,
        recording: MusicBrainzId
    ): OnlineMetadataStep<OnlineReleaseTracks> {
        val found = (lookup as? MusicBrainzReleaseTracksLookup.Matched)?.tracks?.takeIf { it.release.id == release }
            ?: return OnlineMetadataStep.Rejected(OnlineMetadataMismatch.DIFFERENT_RELEASE)
        val places = found.occurrencesOf(recording)
        if (places.isEmpty()) return OnlineMetadataStep.Rejected(OnlineMetadataMismatch.RECORDING_NOT_ON_RELEASE)
        releaseTracks = found
        val localMillis = session?.localMillis
        return OnlineMetadataStep.Done(
            OnlineReleaseTracks(
                matches = places.map { place ->
                    val stated = place.track.lengthMillis ?: place.track.recording.lengthMillis
                    OnlineTrackMatch(place, OnlineDurationEvidence(localMillis, stated))
                },
                mayBeIncomplete = found.media.any { !it.listsEveryTrack }
            )
        )
    }

    // --- Comparison ----------------------------------------------------------------------------------

    /**
     * Compares [track], one of the shown places of the chosen recording, with the file. The file is
     * read again: if it is no longer the one the session was opened with, the lengths and values
     * the user has judged the candidates by were another file's, and nothing is compared.
     */
    fun selectTrack(track: MusicBrainzId): Boolean {
        val request = Any()
        val (current, match, tracks) = synchronized(lock) {
            authorizedSearchLocked() ?: return false
            if (owner?.isActive == false) return false
            val opened = session ?: return false
            val found = releaseTracks ?: return false
            val shown = (_state.value.tracks as? OnlineMetadataStep.Done)?.value ?: return false
            val chosen = shown.matches.firstOrNull { it.occurrence.track.id == track } ?: return false
            comparing = request
            publishLocked { it.copy(selectedTrack = chosen, comparison = OnlineMetadataComparisonStatus.Comparing) }
            Triple(opened, chosen, found)
        }
        scope.launch {
            val review = readTrack(current.song)
            synchronized(lock) {
                if (comparing !== request) return@synchronized
                // Clears the request as well if the authorization of what it compares has ended.
                authorizedSearchLocked() ?: return@synchronized
                comparing = null
                val status = compareLocked(current, (review as? EmbeddedMetadataReview.Read)?.metadata, match, tracks)
                publishLocked { it.copy(comparison = status) }
            }
        }
        return true
    }

    /** Returns to the tracks; the comparison is discarded. */
    fun clearTrack(): Unit = synchronized(lock) { discardTrackLocked() }

    /**
     * Marks [proposal], one of the shown comparison's, as wanted or not. Selecting one deselects
     * any other for the same field. Nothing is written. Returns whether that is now so.
     */
    fun setSelected(proposal: OnlineMetadataProposal, selected: Boolean): Boolean = synchronized(lock) {
        authorizedSearchLocked() ?: return false
        val shown = (_state.value.comparison as? OnlineMetadataComparisonStatus.Ready)?.comparison ?: return false
        val changed = shown.withSelection(proposal, selected) ?: return false
        publishLocked { it.copy(comparison = OnlineMetadataComparisonStatus.Ready(changed)) }
        true
    }

    /**
     * Applies [shortcut] to the shown comparison, by the same rules as [setSelected]. Nothing is
     * written. Returns whether that changed the selection.
     */
    fun selectFields(shortcut: OnlineMetadataSelectionShortcut): Boolean = synchronized(lock) {
        authorizedSearchLocked() ?: return false
        val shown = (_state.value.comparison as? OnlineMetadataComparisonStatus.Ready)?.comparison ?: return false
        val changed = shown.withShortcut(shortcut) ?: return false
        publishLocked { it.copy(comparison = OnlineMetadataComparisonStatus.Ready(changed)) }
        true
    }

    /**
     * The authorization [comparison] was made under, while it is exactly the one shown; null once
     * anything it follows from ended: its session, a choice, a selection in it, or that authorization.
     * Whoever acts on a comparison asks this again before every step.
     */
    fun authorizationOf(comparison: OnlineMetadataComparison): OnlineAuthorizationTicket? = synchronized(lock) {
        val search = authorizedSearchLocked() ?: return null
        val shown = (_state.value.comparison as? OnlineMetadataComparisonStatus.Ready)?.comparison
        search.ticket.takeIf { shown === comparison && owner?.isActive != false }
    }

    private fun compareLocked(
        current: Session,
        reviewed: ReviewedEmbeddedMetadata?,
        match: OnlineTrackMatch,
        tracks: MusicBrainzReleaseTracks
    ): OnlineMetadataComparisonStatus {
        val opened = current.reviewed
        if (reviewed == null || opened == null || !reviewed.baseline.agreesWith(opened.baseline)) {
            return OnlineMetadataComparisonStatus.FileChanged
        }
        val target = current.song.toBatchMetadataTargetId(reviewed.baseline)
        return OnlineMetadataComparisonStatus.Ready(OnlineMetadataComparer.compare(source.origin, target, reviewed, tracks, match))
    }

    // --- Requests ----------------------------------------------------------------------------------

    /** The only place a request is started: one operation, for the one [step] it belongs to. */
    private fun <T> startLocked(
        step: Step,
        request: suspend OnlineOperationScope.() -> OnlineCatalogResult<T>,
        publish: (OnlineMetadataStep<T>, OnlineAuthorizationTicket?) -> Unit
    ) {
        active.remove(step)?.operation?.cancel()
        val operation = manager.start(OnlineFeature.METADATA, owner = owner, block = request)
        val started = ActiveStep(operation, publish)
        active[step] = started
        publish(OnlineMetadataStep.Running, null)
        scope.launch { finish(step, started, operation.await()) }
    }

    private fun <T> finish(step: Step, started: ActiveStep<T>, result: OnlineOperationResult<OnlineCatalogResult<T>>): Unit =
        synchronized(lock) {
            // Superseded, cancelled, or its session ended: the answer is dropped.
            if (active[step] !== started) return@synchronized
            val ticket = started.operation.ticket
            val outcome = outcome(ticket, result)
            // What the request belongs to may have lost its authorization with it.
            if (outcome == OnlineMetadataStep.NotAuthorized && discardIfRevokedLocked()) return@synchronized
            active.remove(step)
            started.publish(outcome, ticket)
        }

    /** A completed request counts only while its authorization is still valid. */
    private fun <T> outcome(
        ticket: OnlineAuthorizationTicket?,
        result: OnlineOperationResult<OnlineCatalogResult<T>>
    ): OnlineMetadataStep<T> = when (result) {
        is OnlineOperationResult.Completed -> if (ticket == null || !manager.ticketIsValid(ticket)) {
            OnlineMetadataStep.NotAuthorized
        } else {
            when (val answer = result.value) {
                is OnlineCatalogResult.Found -> OnlineMetadataStep.Done(answer.value)
                OnlineCatalogResult.NotFound -> OnlineMetadataStep.NotFound
                is OnlineCatalogResult.Failed -> when (answer.failure.reason) {
                    OnlineCatalogFailureReason.NOT_AUTHORIZED,
                    OnlineCatalogFailureReason.AUTHORIZATION_REVOKED -> OnlineMetadataStep.NotAuthorized
                    else -> OnlineMetadataStep.Failed(answer.failure)
                }
            }
        }
        OnlineOperationResult.NotAuthorized -> OnlineMetadataStep.NotAuthorized
        OnlineOperationResult.Cancelled -> OnlineMetadataStep.Cancelled
        is OnlineOperationResult.Failed -> OnlineMetadataStep.Failed(null)
    }

    private fun cancel(step: Step): Unit = synchronized(lock) { active.remove(step)?.cancel() ?: Unit }

    // --- Superseding and revocation --------------------------------------------------------------------

    /** Drops the search and everything after it. */
    private fun discardSearchLocked() {
        active.remove(Step.RECORDINGS)?.operation?.cancel()
        held = null
        discardRecordingLocked()
        publishLocked { it.copy(recordings = OnlineMetadataStep.Idle) }
    }

    private fun discardRecordingLocked() {
        active.remove(Step.RELEASES)?.operation?.cancel()
        discardReleaseLocked()
        publishLocked { it.copy(selectedRecording = null, releases = OnlineMetadataStep.Idle) }
    }

    private fun discardReleaseLocked() {
        active.remove(Step.TRACKS)?.operation?.cancel()
        releaseTracks = null
        discardTrackLocked()
        publishLocked { it.copy(selectedRelease = null, tracks = OnlineMetadataStep.Idle) }
    }

    private fun discardTrackLocked() {
        comparing = null
        publishLocked { it.copy(selectedTrack = null, comparison = OnlineMetadataComparisonStatus.None) }
    }

    /** The current search, unless its authorization has ended; then everything is discarded. */
    private fun authorizedSearchLocked(): HeldSearch? {
        discardIfRevokedLocked()
        return held
    }

    /**
     * Results whose authorization ended are discarded for good; re-enabling never revives them. A
     * revocation ends every ticket issued before it, so when the recordings' ticket is still
     * valid, so are those of all that followed. Returns whether they were discarded.
     */
    private fun discardIfRevokedLocked(): Boolean {
        val search = held ?: return false
        if (manager.ticketIsValid(search.ticket)) return false
        discardSearchLocked()
        publishLocked { it.copy(recordings = OnlineMetadataStep.NotAuthorized) }
        return true
    }

    private inline fun publishLocked(transform: (OnlineMetadataSearchState) -> OnlineMetadataSearchState) {
        _state.value = transform(_state.value)
    }

    private fun suggestedQuery(reviewed: ReviewedEmbeddedMetadata) = MusicBrainzRecordingSearchQuery.fromEmbedded(
        title = reviewed.storedIn(ReviewedMetadataField.TITLE).primary.firstOrNull(),
        // Not those of a second representation, which may spell the same artist in another way.
        artists = reviewed.storedIn(ReviewedMetadataField.ARTIST).primary,
        album = reviewed.storedIn(ReviewedMetadataField.ALBUM).primary.firstOrNull(),
        limit = searchLimit
    )
}

private inline fun <T, R> OnlineMetadataStep<T>.map(transform: (T) -> R): OnlineMetadataStep<R> = when (this) {
    is OnlineMetadataStep.Done -> OnlineMetadataStep.Done(transform(value))
    else -> withoutValue()
}

/** A step that is not done says nothing about what it would have brought. */
private fun OnlineMetadataStep<*>.withoutValue(): OnlineMetadataStep<Nothing> = when (this) {
    is OnlineMetadataStep.Done -> OnlineMetadataStep.Idle
    OnlineMetadataStep.Idle -> OnlineMetadataStep.Idle
    OnlineMetadataStep.Running -> OnlineMetadataStep.Running
    OnlineMetadataStep.NotFound -> OnlineMetadataStep.NotFound
    is OnlineMetadataStep.Rejected -> this
    OnlineMetadataStep.Cancelled -> OnlineMetadataStep.Cancelled
    is OnlineMetadataStep.InvalidQuery -> this
    OnlineMetadataStep.NotAuthorized -> OnlineMetadataStep.NotAuthorized
    is OnlineMetadataStep.Failed -> this
}

/** These results with the page [step] brought, or, while there is none, with how its request goes. */
private fun <T> OnlineMetadataResults<T>.continuedWith(
    step: OnlineMetadataStep<OnlineMetadataResults<T>>,
    id: (T) -> MusicBrainzId
): OnlineMetadataResults<T> {
    if (step !is OnlineMetadataStep.Done) {
        return OnlineMetadataResults(matches, totalCount, nextOffset, skippedRecords, more = step.withoutValue())
    }
    val page = step.value
    // The provider's list may have changed between the two requests, so it may repeat some.
    val all = (matches + page.matches).distinctBy(id)
    val repeated = matches.size + page.matches.size - all.size
    return OnlineMetadataResults(all, page.totalCount ?: totalCount, page.nextOffset, skippedRecords + page.skippedRecords + repeated)
}
