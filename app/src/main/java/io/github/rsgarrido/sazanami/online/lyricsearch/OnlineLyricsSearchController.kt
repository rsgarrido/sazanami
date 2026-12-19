package io.github.rsgarrido.sazanami.online.lyricsearch

import io.github.rsgarrido.sazanami.data.Song
import io.github.rsgarrido.sazanami.data.local.LyricsOverrideEntity
import io.github.rsgarrido.sazanami.lyrics.LocalLyricsRepository
import io.github.rsgarrido.sazanami.lyrics.LyricsCommitResult
import io.github.rsgarrido.sazanami.lyrics.LyricsDraftState
import io.github.rsgarrido.sazanami.lyrics.LyricsEditError
import io.github.rsgarrido.sazanami.lyrics.LyricsInvalidation
import io.github.rsgarrido.sazanami.lyrics.LyricsLookupResult
import io.github.rsgarrido.sazanami.lyrics.LyricsSource
import io.github.rsgarrido.sazanami.lyrics.SongLyricsIdentity
import io.github.rsgarrido.sazanami.lyrics.SourcedLyrics
import io.github.rsgarrido.sazanami.lyrics.toLyricsIdentity
import io.github.rsgarrido.sazanami.online.OnlineAuthorizationTicket
import io.github.rsgarrido.sazanami.online.OnlineFeature
import io.github.rsgarrido.sazanami.online.OnlineOperation
import io.github.rsgarrido.sazanami.online.OnlineOperationManager
import io.github.rsgarrido.sazanami.online.OnlineOperationResult
import io.github.rsgarrido.sazanami.online.OnlineOperationScope
import io.github.rsgarrido.sazanami.online.OnlineTemporaryDataHolder
import io.github.rsgarrido.sazanami.online.lyrics.LrclibQueryProblem
import io.github.rsgarrido.sazanami.online.lyrics.LrclibRequestResult
import io.github.rsgarrido.sazanami.online.lyrics.LrclibRequests
import io.github.rsgarrido.sazanami.online.lyrics.OnlineLyricsCandidate
import io.github.rsgarrido.sazanami.online.lyrics.OnlineLyricsDocumentPreparer
import io.github.rsgarrido.sazanami.online.lyrics.OnlineLyricsFailure
import io.github.rsgarrido.sazanami.online.lyrics.OnlineLyricsFailureReason
import io.github.rsgarrido.sazanami.online.lyrics.OnlineLyricsFormat
import io.github.rsgarrido.sazanami.online.lyrics.OnlineLyricsLookupResult
import io.github.rsgarrido.sazanami.online.lyrics.OnlineLyricsMatcher
import io.github.rsgarrido.sazanami.online.lyrics.OnlineLyricsPreparation
import io.github.rsgarrido.sazanami.online.lyrics.OnlineLyricsPreparationProblem
import io.github.rsgarrido.sazanami.online.lyrics.OnlineLyricsSearchResult
import io.github.rsgarrido.sazanami.online.lyrics.OnlineLyricsTrack
import io.github.rsgarrido.sazanami.online.lyrics.PreparedOnlineLyrics
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.job
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

/**
 * One online lyrics search session at a time, for a fixed target track, from explicit search to
 * an explicit offline save. Composed only by
 * [io.github.rsgarrido.sazanami.online.OnlineLyricsSearchHost], with its owner's (the ViewModel's)
 * scope, which bounds every operation it starts; provider answers come from [source].
 *
 * Nothing here starts on its own: opening a session, enabling online access, changing the
 * playing track or restoring UI state never sends a request. Each [search] sends at most one
 * provider request, through the operation manager under the lyrics feature's authorization and
 * the shared throttle and transport, and never retries.
 *
 * Stale results: every search, selection and confirmation is bound by identity to the session
 * and search that produced it. A newer search, closing or retargeting the session, clearing
 * temporary data, or losing authorization discards everything older; a late completion of
 * superseded work is dropped, so a result for one track never appears for another and a
 * revoked result never returns when authorization does.
 *
 * Saving is separate from searching and previewing, and always explicit: it reuses the
 * app-managed lyrics override store (see [OnlineLyricsPersistence]), and needs a confirmation
 * when lyrics exist (or cannot be shown not to). The session's state, the confirmation and the
 * search's authorization are rechecked inside the store's write transaction, immediately before
 * the write; that check is the commit boundary. Cancellation before it writes nothing and is
 * reported as such; after it, the save is reported as saved. Saved lyrics are never removed
 * because online access is later disabled or temporary data is cleared.
 */
internal class OnlineLyricsSearchController(
    private val manager: OnlineOperationManager,
    private val repository: LocalLyricsRepository,
    private val persistence: OnlineLyricsPersistence,
    private val scope: CoroutineScope,
    private val worker: CoroutineDispatcher = Dispatchers.Default,
    private val preparer: () -> OnlineLyricsDocumentPreparer = ::OnlineLyricsDocumentPreparer,
    private val source: OnlineLyricsSource = LrclibLyricsSource
) {
    private val lock = Any()
    private val commitMutex = Mutex()
    private val owner: Job? = scope.coroutineContext[Job]
    private val _state = MutableStateFlow(OnlineLyricsSessionState())

    val state: StateFlow<OnlineLyricsSessionState> = _state.asStateFlow()

    private class ActiveSearch(
        val session: OnlineLyricsSessionTarget,
        val request: OnlineLyricsSearchRequest,
        val operation: OnlineOperation<ProviderAnswer>
    )

    private class HeldResults(
        val session: OnlineLyricsSessionTarget,
        val request: OnlineLyricsSearchRequest,
        val ticket: OnlineAuthorizationTicket,
        val byRef: Map<OnlineLyricsCandidateRef, OnlineLyricsResult>
    )

    private class HeldSelection(
        val id: Long,
        val results: HeldResults,
        val result: OnlineLyricsResult,
        val format: OnlineLyricsFormat
    ) {
        // Guarded by the controller's lock.
        var preparation: OnlineLyricsPreparation? = null

        fun snapshot() = OnlineLyricsSelection(id, result.ref, format, result.assessment, preparation)
    }

    private class SaveAttempt(
        val session: OnlineLyricsSessionTarget,
        val selection: HeldSelection,
        val lyrics: PreparedOnlineLyrics
    ) {
        val outcome = CompletableDeferred<OnlineLyricsSaveOutcome>()

        // Guarded by the controller's lock.
        var job: Job? = null
        var cancelled = false
        /** Past the commit boundary: no longer cancellable. */
        var committing = false
    }

    private sealed class ProviderAnswer {
        class Lookup(val result: OnlineLyricsLookupResult) : ProviderAnswer()
        class Search(val result: OnlineLyricsSearchResult) : ProviderAnswer()
    }

    // Guarded by [lock].
    private var nextId = 0L
    private var session: OnlineLyricsSessionTarget? = null
    private var active: ActiveSearch? = null
    private var results: HeldResults? = null
    private var selection: HeldSelection? = null
    private var confirmation: OnlineLyricsSaveConfirmation? = null
    private var save: SaveAttempt? = null
    private var preparationJob: Job? = null
    private var existingJob: Job? = null
    private var existingReads = 0L
    private var existingPublished = 0L

    private val holder = object : OnlineTemporaryDataHolder {
        override fun hasTemporaryData(): Boolean = synchronized(lock) {
            active != null || results != null || selection != null || confirmation != null
        }

        override fun clearTemporaryData(): Unit = synchronized(lock) {
            if (active == null && results == null && selection == null && confirmation == null) return@synchronized
            val cancelled = discardResultsLocked(OnlineLyricsSaveProblem.CANCELLED)
            publishLocked { it.copy(search = OnlineLyricsSearchStatus.Idle, selection = null, save = saveStatusLocked(cancelled)) }
        }

        override fun pruneTemporaryData(): Unit = synchronized(lock) { discardIfRevokedLocked() }
    }

    private val registration = manager.registerTemporaryDataHolder(holder)

    init {
        // The owner's end cancels every operation started with it; this releases the rest.
        owner?.invokeOnCompletion {
            registration.dispose()
            synchronized(lock) {
                endSessionLocked()
                _state.value = OnlineLyricsSessionState()
            }
        }
    }

    // --- Session -------------------------------------------------------------------------------

    /**
     * Opens a session for [song], replacing a session for another track. Reopening the same
     * track keeps the session as it is. Reads local lyrics only; never sends a request.
     */
    fun open(song: Song): Unit = synchronized(lock) {
        if (owner?.isActive == false) return@synchronized
        val identity = song.toLyricsIdentity()
        if (session?.trackKey == identity.trackKey) return@synchronized
        endSessionLocked()
        val target = OnlineLyricsSessionTarget(
            sessionId = ++nextId,
            song = song,
            identity = identity,
            track = OnlineLyricsTrack.from(song),
            suggestedParameters = OnlineLyricsSearchParameters.from(song)
        )
        session = target
        _state.value = OnlineLyricsSessionState(target = target, existing = OnlineLyricsExistingLyrics.Loading)
        loadExistingLocked(target, fresh = false)
    }

    /** Ends the session: cancels its search and any save not yet past the commit boundary. */
    fun close(): Unit = synchronized(lock) {
        endSessionLocked()
        _state.value = OnlineLyricsSessionState()
    }

    /** Rereads the target's local lyrics, e.g. after they were edited elsewhere. */
    fun refreshExisting(): Unit = synchronized(lock) {
        val target = session ?: return@synchronized
        loadExistingLocked(target, fresh = true)
    }

    // --- Search --------------------------------------------------------------------------------

    /**
     * Explicitly sends [query] for the current session, superseding any earlier search together
     * with its results, selection and pending confirmation. An invalid query is reported locally
     * and sends nothing.
     */
    fun search(query: OnlineLyricsQuery) {
        val started = synchronized(lock) {
            val target = session ?: return
            if (owner?.isActive == false) return
            val cancelled = discardResultsLocked(OnlineLyricsSaveProblem.CANCELLED)
            val request = OnlineLyricsSearchRequest(++nextId, target.sessionId, query)
            val problem = validationProblem(query)
            if (problem != null) {
                publishLocked {
                    it.copy(
                        search = OnlineLyricsSearchStatus.InvalidRequest(request, problem),
                        selection = null,
                        save = saveStatusLocked(cancelled)
                    )
                }
                return
            }
            val operation = manager.start(OnlineFeature.LYRICS, owner = owner) { answer(this, query, target.track) }
            val search = ActiveSearch(target, request, operation)
            active = search
            publishLocked {
                it.copy(search = OnlineLyricsSearchStatus.Searching(request), selection = null, save = saveStatusLocked(cancelled))
            }
            search
        }
        scope.launch { finishSearch(started, started.operation.await()) }
    }

    /** Cancels the active search; a response arriving later is discarded. */
    fun cancelSearch(): Unit = synchronized(lock) {
        val search = active ?: return@synchronized
        active = null
        search.operation.cancel()
        publishLocked { it.copy(search = OnlineLyricsSearchStatus.Cancelled(search.request)) }
    }

    private suspend fun answer(operation: OnlineOperationScope, query: OnlineLyricsQuery, track: OnlineLyricsTrack): ProviderAnswer =
        when (query) {
            is OnlineLyricsQuery.Lookup -> ProviderAnswer.Lookup(source.lookup(operation, query.query, track))
            is OnlineLyricsQuery.Search -> ProviderAnswer.Search(source.search(operation, query.query, track))
        }

    private fun validationProblem(query: OnlineLyricsQuery): LrclibQueryProblem? {
        val built = when (query) {
            is OnlineLyricsQuery.Lookup -> LrclibRequests.lookup(query.query)
            is OnlineLyricsQuery.Search -> LrclibRequests.search(query.query)
        }
        return (built as? LrclibRequestResult.Invalid)?.problem
    }

    private fun finishSearch(search: ActiveSearch, result: OnlineOperationResult<ProviderAnswer>): Unit = synchronized(lock) {
        // Superseded, cancelled, or its session ended: the result is dropped.
        if (active !== search) return@synchronized
        active = null
        val request = search.request
        val ticket = search.operation.ticket
        val status = when (result) {
            is OnlineOperationResult.Completed ->
                if (ticket == null || !manager.ticketIsValid(ticket)) {
                    OnlineLyricsSearchStatus.NotAuthorized(request)
                } else {
                    statusLocked(search, ticket, result.value)
                }
            OnlineOperationResult.NotAuthorized -> OnlineLyricsSearchStatus.NotAuthorized(request)
            OnlineOperationResult.Cancelled -> OnlineLyricsSearchStatus.Cancelled(request)
            is OnlineOperationResult.Failed -> OnlineLyricsSearchStatus.Failed(request, failure = null)
        }
        publishLocked { it.copy(search = status) }
    }

    private fun statusLocked(
        search: ActiveSearch,
        ticket: OnlineAuthorizationTicket,
        answer: ProviderAnswer
    ): OnlineLyricsSearchStatus {
        val request = search.request
        var skipped = 0
        var truncated = false
        val candidates: List<OnlineLyricsCandidate> = when (answer) {
            is ProviderAnswer.Lookup -> when (val lookup = answer.result) {
                is OnlineLyricsLookupResult.Found -> listOf(lookup.candidate)
                OnlineLyricsLookupResult.NotFound -> emptyList()
                is OnlineLyricsLookupResult.Failed -> return failureStatus(request, lookup.failure)
            }
            is ProviderAnswer.Search -> when (val found = answer.result) {
                is OnlineLyricsSearchResult.Results -> {
                    skipped = found.skippedRecords
                    truncated = found.truncated
                    found.candidates
                }
                is OnlineLyricsSearchResult.Failed -> return failureStatus(request, found.failure)
            }
        }
        if (candidates.isEmpty()) return OnlineLyricsSearchStatus.NoResults(request, skipped, truncated)
        val ranking = OnlineLyricsMatcher.rank(search.session.track, candidates)
        val entries = ranking.assessments.map { assessment ->
            val candidate = assessment.candidate
            OnlineLyricsResult(OnlineLyricsCandidateRef(request.id, candidate.providerId, candidate.recordId), assessment)
        }
        results = HeldResults(search.session, request, ticket, entries.associateBy { it.ref })
        return OnlineLyricsSearchStatus.Results(request, entries, ranking.duplicatesRemoved, skipped, truncated)
    }

    private fun failureStatus(request: OnlineLyricsSearchRequest, failure: OnlineLyricsFailure): OnlineLyricsSearchStatus =
        when (failure.reason) {
            OnlineLyricsFailureReason.NOT_AUTHORIZED,
            OnlineLyricsFailureReason.AUTHORIZATION_REVOKED -> OnlineLyricsSearchStatus.NotAuthorized(request)
            else -> OnlineLyricsSearchStatus.Failed(request, failure)
        }

    // --- Selection and preview -----------------------------------------------------------------

    /**
     * Explicitly selects one candidate of the current search and one of its formats, and
     * prepares that document for preview. No other format is substituted, nothing is sent, and
     * nothing is saved or applied.
     */
    fun select(ref: OnlineLyricsCandidateRef, format: OnlineLyricsFormat): OnlineLyricsSelectionResult = synchronized(lock) {
        val held = results
        if (held == null || held.session !== session || held.request.id != ref.searchId) {
            return@synchronized OnlineLyricsSelectionResult.STALE_REFERENCE
        }
        if (!manager.ticketIsValid(held.ticket)) {
            discardIfRevokedLocked()
            return@synchronized OnlineLyricsSelectionResult.NOT_AUTHORIZED
        }
        // The held candidate, never content carried by the reference.
        val result = held.byRef[ref] ?: return@synchronized OnlineLyricsSelectionResult.STALE_REFERENCE
        val cancelledSave = dropSelectionLocked(OnlineLyricsSaveProblem.CANCELLED)
        val selected = HeldSelection(++nextId, held, result, format)
        selection = selected
        publishLocked { it.copy(selection = selected.snapshot(), save = saveStatusLocked(cancelledSave)) }
        preparationJob = scope.launch(worker) {
            val prepared = try {
                preparer().prepare(result.assessment.candidate, format)
            } catch (cancellation: CancellationException) {
                throw cancellation
            } catch (_: Exception) {
                // The preparer reports every expected problem itself; anything else is unusable text.
                OnlineLyricsPreparation.Rejected(OnlineLyricsPreparationProblem.INVALID_CHARACTERS)
            }
            synchronized(lock) {
                if (selection !== selected) return@synchronized
                selected.preparation = prepared
                publishLocked { it.copy(selection = selected.snapshot()) }
            }
        }
        OnlineLyricsSelectionResult.SELECTED
    }

    /**
     * The current selection's validated document for the lyrics editor, or null if there is none
     * to hand over: no session, nothing selected, a rejected or unprepared format, or results
     * whose authorization ended (they are discarded). Because importing into the editor creates
     * a persistent draft, this is checked like a save, and a superseded, cleared or revoked
     * selection can never start it. Sends nothing and writes nothing itself.
     */
    fun editorHandoff(): OnlineLyricsEditorHandoff? = synchronized(lock) {
        val target = session ?: return@synchronized null
        val selected = selection ?: return@synchronized null
        val ready = selected.preparation as? OnlineLyricsPreparation.Ready ?: return@synchronized null
        if (selected.results.session !== target) return@synchronized null
        if (!manager.ticketIsValid(selected.results.ticket)) {
            discardIfRevokedLocked()
            return@synchronized null
        }
        val current = (_state.value.existing as? OnlineLyricsExistingLyrics.Present)?.lyrics
        OnlineLyricsEditorHandoff(target.song, current, ready.lyrics.provenance, ready.lyrics.source.serializeUnchanged())
    }

    /** Drops the selection, its preview, a pending confirmation and a save not yet committed. */
    fun clearSelection(): Unit = synchronized(lock) {
        if (selection == null) return@synchronized
        val cancelled = dropSelectionLocked(OnlineLyricsSaveProblem.CANCELLED)
        publishLocked { it.copy(selection = null, save = saveStatusLocked(cancelled)) }
    }

    // --- Saving --------------------------------------------------------------------------------

    /**
     * Explicitly saves the selected, validated document for the session's target. Rereads the
     * target's local lyrics first: if they changed since they were shown, nothing is saved; if
     * any exist, or their absence cannot be shown, the outcome asks for confirmation instead.
     */
    fun requestSave(): Deferred<OnlineLyricsSaveOutcome> = synchronized(lock) {
        val target = session ?: return@synchronized finished(OnlineLyricsSaveProblem.NO_SESSION)
        if (save != null) return@synchronized finished(OnlineLyricsSaveProblem.SAVE_IN_PROGRESS)
        val selected = selection ?: return@synchronized rejectLocked(OnlineLyricsSaveProblem.NO_SELECTION)
        val ready = selected.preparation as? OnlineLyricsPreparation.Ready
            ?: return@synchronized rejectLocked(OnlineLyricsSaveProblem.NOT_SAVEABLE)
        if (!manager.ticketIsValid(selected.results.ticket)) {
            discardIfRevokedLocked()
            return@synchronized finished(OnlineLyricsSaveProblem.NOT_AUTHORIZED)
        }
        confirmation = null
        val shown = _state.value.existing.localBaseline
        startSaveLocked(target, selected, ready.lyrics) { attempt -> verifyAndCommit(attempt, expected = shown, confirmed = false) }
    }

    /**
     * Saves after the user confirmed [confirmation]. It authorizes one save of the same
     * selection for the same target, and only while the local lyrics are still those it showed.
     */
    fun confirmSave(confirmation: OnlineLyricsSaveConfirmation): Deferred<OnlineLyricsSaveOutcome> = synchronized(lock) {
        val target = session ?: return@synchronized finished(OnlineLyricsSaveProblem.NO_SESSION)
        if (save != null) return@synchronized finished(OnlineLyricsSaveProblem.SAVE_IN_PROGRESS)
        val selected = selection
        val ready = selected?.preparation as? OnlineLyricsPreparation.Ready
        // Not published: a newer confirmation may be showing.
        if (this.confirmation !== confirmation || confirmation.sessionId != target.sessionId ||
            selected == null || selected.id != confirmation.selectionId || ready == null ||
            ready.lyrics.provenance != confirmation.provenance ||
            ready.lyrics.source.revision != confirmation.documentRevision
        ) {
            return@synchronized finished(OnlineLyricsSaveProblem.STALE_CONFIRMATION)
        }
        if (!manager.ticketIsValid(selected.results.ticket)) {
            discardIfRevokedLocked()
            return@synchronized finished(OnlineLyricsSaveProblem.NOT_AUTHORIZED)
        }
        this.confirmation = null
        startSaveLocked(target, selected, ready.lyrics) { attempt ->
            verifyAndCommit(attempt, expected = confirmation.baseline, confirmed = true)
        }
    }

    fun dismissConfirmation(): Unit = synchronized(lock) {
        if (confirmation == null) return@synchronized
        confirmation = null
        publishLocked { it.copy(save = OnlineLyricsSaveStatus.Idle) }
    }

    private fun startSaveLocked(
        target: OnlineLyricsSessionTarget,
        selected: HeldSelection,
        lyrics: PreparedOnlineLyrics,
        body: suspend (SaveAttempt) -> Unit
    ): Deferred<OnlineLyricsSaveOutcome> {
        val attempt = SaveAttempt(target, selected, lyrics)
        save = attempt
        publishLocked { it.copy(save = OnlineLyricsSaveStatus.Checking) }
        val job = scope.launch(start = CoroutineStart.LAZY) {
            try {
                body(attempt)
            } catch (cancelled: CancellationException) {
                complete(attempt, OnlineLyricsSaveOutcome.NotSaved(OnlineLyricsSaveProblem.CANCELLED))
                throw cancelled
            } catch (_: Exception) {
                complete(attempt, OnlineLyricsSaveOutcome.NotSaved(OnlineLyricsSaveProblem.STORAGE_REJECTED, LyricsEditError.STORAGE))
            }
        }
        attempt.job = job
        // Also covers a job that never ran because the owner had already ended.
        job.invokeOnCompletion { complete(attempt, OnlineLyricsSaveOutcome.NotSaved(OnlineLyricsSaveProblem.CANCELLED)) }
        job.start()
        return attempt.outcome
    }

    private suspend fun verifyAndCommit(attempt: SaveAttempt, expected: OnlineLyricsLocalBaseline?, confirmed: Boolean) {
        val target = attempt.session
        val existing = readExisting(target, fresh = true)
        val baseline = existing.localBaseline
        val proceed = synchronized(lock) {
            if (!isCurrentLocked(attempt)) return complete(attempt, notSaved(OnlineLyricsSaveProblem.CANCELLED))
            val problem = when {
                baseline == null -> OnlineLyricsSaveProblem.LOCAL_LYRICS_UNREADABLE
                expected != null && baseline != expected -> OnlineLyricsSaveProblem.LOCAL_LYRICS_CHANGED
                baseline.overrideCount > 1 -> OnlineLyricsSaveProblem.TARGET_AMBIGUOUS
                target.identity.reference == null -> OnlineLyricsSaveProblem.TARGET_MISSING
                else -> null
            }
            if (problem != null) return complete(attempt, notSaved(problem))
            if (!confirmed && existing !is OnlineLyricsExistingLyrics.Absent) {
                val issued = OnlineLyricsSaveConfirmation(
                    id = ++nextId,
                    sessionId = target.sessionId,
                    selectionId = attempt.selection.id,
                    provenance = attempt.lyrics.provenance,
                    documentRevision = attempt.lyrics.source.revision,
                    existing = existing,
                    baseline = checkNotNull(baseline)
                )
                confirmation = issued
                return complete(attempt, OnlineLyricsSaveOutcome.ConfirmationRequired(issued))
            }
            publishLocked { it.copy(save = OnlineLyricsSaveStatus.Saving) }
            checkNotNull(baseline)
        }
        commit(attempt, proceed)
    }

    private suspend fun commit(attempt: SaveAttempt, baseline: OnlineLyricsLocalBaseline) {
        val job = currentCoroutineContext().job
        val lyrics = attempt.lyrics
        val identity = attempt.session.identity
        val draft = LyricsDraftState(
            epoch = baseline.epoch,
            originId = OnlineLyricsOrigin.originId(lyrics.provenance),
            originRevision = lyrics.source.revision,
            overrideId = baseline.overrideId,
            overrideRevision = baseline.overrideRevision,
            baselineChecksum = lyrics.source.revision
        )
        // Past this point the outcome is reported here, whatever happens to the caller.
        withContext(NonCancellable) {
            val result = commitMutex.withLock {
                persistence.commit(identity, lyrics.source, draft) {
                    synchronized(lock) {
                        val current = job.isActive && isCurrentLocked(attempt)
                        if (current) attempt.committing = true
                        current
                    }
                }
            }
            val outcome = when (result) {
                null -> notSaved(
                    if (manager.ticketIsValid(attempt.selection.results.ticket)) {
                        OnlineLyricsSaveProblem.CANCELLED
                    } else {
                        OnlineLyricsSaveProblem.NOT_AUTHORIZED
                    }
                )
                is LyricsCommitResult.Failed -> OnlineLyricsSaveOutcome.NotSaved(problemFor(result.reason), result.reason)
                is LyricsCommitResult.Saved -> {
                    invalidateLyrics(identity)
                    OnlineLyricsSaveOutcome.Saved(saved(identity, attempt, result.row))
                }
            }
            complete(attempt, outcome)
            if (outcome is OnlineLyricsSaveOutcome.Saved) {
                synchronized(lock) { if (session === attempt.session) loadExistingLocked(attempt.session, fresh = false) }
            }
        }
    }

    /** Playback and other readers refresh through the existing invalidation; nothing is sent. */
    private suspend fun invalidateLyrics(identity: SongLyricsIdentity) {
        try {
            repository.invalidate(LyricsInvalidation(identity.trackKey))
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Exception) {
        }
    }

    private fun saved(identity: SongLyricsIdentity, attempt: SaveAttempt, row: LyricsOverrideEntity) = OnlineLyricsSavedLyrics(
        trackKey = identity.trackKey,
        overrideId = row.id,
        overrideRevision = row.revision,
        provenance = attempt.lyrics.provenance,
        documentRevision = row.checksum
    )

    private fun problemFor(reason: LyricsEditError): OnlineLyricsSaveProblem = when (reason) {
        LyricsEditError.TARGET_MISSING -> OnlineLyricsSaveProblem.TARGET_MISSING
        LyricsEditError.TARGET_AMBIGUOUS -> OnlineLyricsSaveProblem.TARGET_AMBIGUOUS
        LyricsEditError.REVISION_CONFLICT,
        LyricsEditError.RESTORE_CONFLICT -> OnlineLyricsSaveProblem.LOCAL_LYRICS_CHANGED
        else -> OnlineLyricsSaveProblem.STORAGE_REJECTED
    }

    /** Whether [attempt] may still write: nothing it depends on has changed. */
    private fun isCurrentLocked(attempt: SaveAttempt): Boolean =
        save === attempt && !attempt.cancelled && session === attempt.session &&
            selection === attempt.selection && manager.ticketIsValid(attempt.selection.results.ticket)

    /** Reports [attempt]'s outcome once; later reports are ignored. */
    private fun complete(attempt: SaveAttempt, outcome: OnlineLyricsSaveOutcome): Unit = synchronized(lock) {
        if (!attempt.outcome.complete(outcome)) return@synchronized
        if (save === attempt) save = null
        val visible = session === attempt.session &&
            (outcome is OnlineLyricsSaveOutcome.Saved || selection === attempt.selection)
        if (visible) publishLocked { it.copy(save = outcome) }
    }

    private fun notSaved(problem: OnlineLyricsSaveProblem) = OnlineLyricsSaveOutcome.NotSaved(problem)

    private fun finished(problem: OnlineLyricsSaveProblem): Deferred<OnlineLyricsSaveOutcome> =
        CompletableDeferred<OnlineLyricsSaveOutcome>(notSaved(problem))

    private fun rejectLocked(problem: OnlineLyricsSaveProblem): Deferred<OnlineLyricsSaveOutcome> {
        val outcome = notSaved(problem)
        publishLocked { it.copy(save = outcome) }
        return CompletableDeferred<OnlineLyricsSaveOutcome>(outcome)
    }

    // --- Existing local lyrics -----------------------------------------------------------------

    private fun loadExistingLocked(target: OnlineLyricsSessionTarget, fresh: Boolean) {
        existingJob?.cancel()
        existingJob = scope.launch { readExisting(target, fresh) }
    }

    /**
     * Reads the target's lyrics as the app resolves them, with the override rows and restore
     * epoch a save is checked against, and publishes them unless a later read already has.
     * [fresh] evicts cached results first, so a change on disk is seen.
     */
    private suspend fun readExisting(target: OnlineLyricsSessionTarget, fresh: Boolean): OnlineLyricsExistingLyrics {
        val read = synchronized(lock) { ++existingReads }
        val identity = target.identity
        val existing = try {
            if (fresh) repository.invalidate(LyricsInvalidation(identity.trackKey))
            val epoch = persistence.epoch()
            val rows = persistence.associated(identity)
            classify(repository.findLyrics(identity), rows, epoch)
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            OnlineLyricsExistingLyrics.Unreadable
        }
        synchronized(lock) {
            if (session === target && read > existingPublished) {
                existingPublished = read
                publishLocked { it.copy(existing = existing) }
            }
        }
        return existing
    }

    private fun classify(result: LyricsLookupResult, rows: List<LyricsOverrideEntity>, epoch: String): OnlineLyricsExistingLyrics {
        val row = rows.singleOrNull()
        val found = (result as? LyricsLookupResult.Found)?.lyrics
        val baseline = OnlineLyricsLocalBaseline(
            epoch = epoch,
            overrideId = row?.id,
            overrideRevision = row?.revision,
            overrideCount = rows.size,
            sourceId = found?.source?.stableId.orEmpty(),
            sourceRevision = found?.revision.orEmpty(),
            unresolved = if (found == null) result else null
        )
        return when {
            rows.size > 1 -> OnlineLyricsExistingLyrics.Indeterminate(result, rows.size, baseline)
            found != null -> OnlineLyricsExistingLyrics.Present(found, baseline, savedOrigin(found, row))
            rows.isEmpty() && (result == LyricsLookupResult.NotFound || result == LyricsLookupResult.NoRootsConfigured) ->
                OnlineLyricsExistingLyrics.Absent(result, baseline)
            else -> OnlineLyricsExistingLyrics.Indeterminate(result, rows.size, baseline)
        }
    }

    /** Stored provenance of the override being shown, if it came from an online provider. */
    private fun savedOrigin(found: SourcedLyrics, row: LyricsOverrideEntity?): OnlineLyricsSavedOrigin? {
        val shown = found.source as? LyricsSource.LocalOverride ?: return null
        if (row == null || row.id != shown.id) return null
        return OnlineLyricsOrigin.of(row)
    }

    // --- Invalidation --------------------------------------------------------------------------

    private fun endSessionLocked() {
        discardResultsLocked(OnlineLyricsSaveProblem.CANCELLED)
        existingJob?.cancel()
        existingJob = null
        session = null
    }

    /** Cancels the active search and drops results; returns the outcome of a cancelled save. */
    private fun discardResultsLocked(problem: OnlineLyricsSaveProblem): OnlineLyricsSaveOutcome? {
        active?.operation?.cancel()
        active = null
        results = null
        return dropSelectionLocked(problem)
    }

    private fun dropSelectionLocked(problem: OnlineLyricsSaveProblem): OnlineLyricsSaveOutcome? {
        selection = null
        preparationJob?.cancel()
        preparationJob = null
        confirmation = null
        return cancelPendingSaveLocked(problem)
    }

    /** A save past the commit boundary is left to finish and report itself. */
    private fun cancelPendingSaveLocked(problem: OnlineLyricsSaveProblem): OnlineLyricsSaveOutcome? {
        val attempt = save ?: return null
        if (attempt.committing) return null
        attempt.cancelled = true
        save = null
        val outcome = notSaved(problem)
        attempt.outcome.complete(outcome)
        attempt.job?.cancel()
        return outcome
    }

    private fun saveStatusLocked(cancelled: OnlineLyricsSaveOutcome?): OnlineLyricsSaveStatus = when {
        save != null -> OnlineLyricsSaveStatus.Saving
        cancelled != null -> cancelled
        else -> OnlineLyricsSaveStatus.Idle
    }

    /** Results whose authorization ended are discarded for good; re-enabling never revives them. */
    private fun discardIfRevokedLocked() {
        val held = results ?: return
        if (manager.ticketIsValid(held.ticket)) return
        results = null
        val cancelled = dropSelectionLocked(OnlineLyricsSaveProblem.NOT_AUTHORIZED)
        publishLocked {
            it.copy(
                search = OnlineLyricsSearchStatus.NotAuthorized(held.request),
                selection = null,
                save = saveStatusLocked(cancelled)
            )
        }
    }

    private inline fun publishLocked(transform: (OnlineLyricsSessionState) -> OnlineLyricsSessionState) {
        _state.value = transform(_state.value)
    }
}
