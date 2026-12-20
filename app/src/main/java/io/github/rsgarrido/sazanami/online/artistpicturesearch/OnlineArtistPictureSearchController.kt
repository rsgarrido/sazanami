package io.github.rsgarrido.sazanami.online.artistpicturesearch

import io.github.rsgarrido.sazanami.data.ArtistIdentity
import io.github.rsgarrido.sazanami.online.OnlineAuthorizationTicket
import io.github.rsgarrido.sazanami.online.OnlineFeature
import io.github.rsgarrido.sazanami.online.OnlineOperation
import io.github.rsgarrido.sazanami.online.OnlineOperationManager
import io.github.rsgarrido.sazanami.online.OnlineOperationResult
import io.github.rsgarrido.sazanami.online.OnlineOperationScope
import io.github.rsgarrido.sazanami.online.OnlineTemporaryDataHolder
import io.github.rsgarrido.sazanami.online.artistpictureassignment.ArtistPictureAssignmentOutcome
import io.github.rsgarrido.sazanami.online.artistpictureassignment.ArtistPictureReplacementConfirmation
import io.github.rsgarrido.sazanami.online.artistpictureassignment.OnlineArtistPictureAssigner
import io.github.rsgarrido.sazanami.online.artistpictures.ArtistPictureDiscoverer
import io.github.rsgarrido.sazanami.online.artistpictures.ArtistPictureDiscovery
import io.github.rsgarrido.sazanami.online.artistpictures.ArtistPictureDownloadResult
import io.github.rsgarrido.sazanami.online.artistpictures.ArtistPictureDownloader
import io.github.rsgarrido.sazanami.online.artistpictures.ArtistPictureImageProblem
import io.github.rsgarrido.sazanami.online.artistpictures.ArtistPictureOption
import io.github.rsgarrido.sazanami.online.artistpictures.ArtistPictureUnavailability
import io.github.rsgarrido.sazanami.online.artistpictures.OnlineArtistPictureSource
import io.github.rsgarrido.sazanami.online.catalog.MusicBrainzId
import io.github.rsgarrido.sazanami.online.catalog.OnlineCatalogRequest
import io.github.rsgarrido.sazanami.online.catalog.OnlineCatalogResult
import io.github.rsgarrido.sazanami.online.musicbrainz.MusicBrainzArtistCandidate
import io.github.rsgarrido.sazanami.online.musicbrainz.MusicBrainzArtistSearchPage
import io.github.rsgarrido.sazanami.online.musicbrainz.MusicBrainzArtistSearchQuery
import io.github.rsgarrido.sazanami.online.musicbrainz.MusicBrainzRequests
import io.github.rsgarrido.sazanami.online.wikimedia.CommonsFileName
import java.io.File
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** Decodes a verified, staged picture into a bounded in-memory preview, or null if it cannot. */
internal fun interface ArtistPicturePreviewDecoder {
    fun decode(file: File, maxDimension: Int): ArtistPicturePreview?
}

/**
 * One online artist picture session at a time, for one library artist. Every step follows an
 * explicit user action and runs in its own operation the manager starts for
 * [OnlineFeature.ARTIST_PICTURES], so consent, revocation and cancellation apply to each:
 *
 * 1. [open] shows the artist with its local name as the suggested search text. Nothing is sent.
 * 2. [search] sends the text the user confirmed and shows text-only artist candidates. No picture
 *    is looked up for any of them and none is selected, even when there is only one.
 * 3. [selectArtist] looks up pictures for the one artist the user chose.
 * 4. [inspect] downloads and verifies the one picture the user chose, for a preview decoded in
 *    memory; the downloaded file itself is released at once.
 * 5. [save] hands the inspected option to [OnlineArtistPictureAssigner], which asks for
 *    confirmation before replacing an existing picture or folder artwork and assigns it through
 *    its guarded commit. [confirmReplacement] continues with exactly that confirmation.
 *
 * Each step supersedes everything that followed it. A result arriving for a superseded,
 * cancelled or ended step, or after its authorization ended, is discarded, and results whose
 * authorization ended are dropped for good (re-enabling access never revives them). A save past
 * the assigner's commit boundary is never undone.
 */
internal class OnlineArtistPictureSearchController(
    private val manager: OnlineOperationManager,
    private val source: OnlineArtistPictureSource,
    private val assigner: OnlineArtistPictureAssigner,
    private val previews: ArtistPicturePreviewDecoder,
    private val scope: CoroutineScope,
    private val ioDispatcher: CoroutineDispatcher = Dispatchers.IO,
    private val searchLimit: Int = MusicBrainzRequests.DEFAULT_SEARCH_LIMIT
) {
    private val lock = Any()
    private val owner: Job? = scope.coroutineContext[Job]
    private val _state = MutableStateFlow(ArtistPictureSearchState())

    val state: StateFlow<ArtistPictureSearchState> = _state.asStateFlow()

    private class ActiveStep<T>(val sessionId: Long, val operation: OnlineOperation<T>)

    /** Artist results, valid only while the authorization they were produced under is. */
    private class HeldArtists(val sessionId: Long, val ticket: OnlineAuthorizationTicket, val candidates: List<MusicBrainzArtistCandidate>)

    private class HeldPictures(val sessionId: Long, val ticket: OnlineAuthorizationTicket, val options: List<ArtistPictureOption>)

    private class HeldPreview(val sessionId: Long, val ticket: OnlineAuthorizationTicket, val option: ArtistPictureOption)

    private class SaveAttempt(val sessionId: Long, val outcome: Deferred<ArtistPictureAssignmentOutcome>)

    private sealed class PreviewAnswer {
        class Ready(val preview: ArtistPicturePreview) : PreviewAnswer()
        class Rejected(val problem: ArtistPictureImageProblem?) : PreviewAnswer()
        data object NotFound : PreviewAnswer()
        class Failed(val result: OnlineCatalogResult.Failed) : PreviewAnswer()
    }

    // Guarded by [lock].
    private var nextId = 0L
    private var session: ArtistPictureSearchTarget? = null
    private var activeSearch: ActiveStep<OnlineCatalogResult<MusicBrainzArtistSearchPage>>? = null
    private var artists: HeldArtists? = null
    private var activeDiscovery: ActiveStep<OnlineCatalogResult<ArtistPictureDiscovery>>? = null
    private var pictures: HeldPictures? = null
    private var activePreview: ActiveStep<PreviewAnswer>? = null
    private var preview: HeldPreview? = null
    private var save: SaveAttempt? = null

    private val holder = object : OnlineTemporaryDataHolder {
        override fun hasTemporaryData(): Boolean = synchronized(lock) {
            activeSearch != null || artists != null || activeDiscovery != null || pictures != null ||
                activePreview != null || preview != null
        }

        override fun clearTemporaryData(): Unit = synchronized(lock) {
            if (!hasTemporaryData()) return@synchronized
            discardSearchLocked()
            publishLocked { it.copy(search = ArtistSearchStatus.Idle) }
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
                _state.value = ArtistPictureSearchState()
            }
        }
    }

    // --- Session -------------------------------------------------------------------------------

    /**
     * Starts a new session for [identity], ending any earlier one with everything it held. Reads
     * nothing and sends nothing. Ignored for an artist that cannot have a picture of its own.
     */
    fun open(identity: ArtistIdentity, displayName: String): Boolean = synchronized(lock) {
        if (owner?.isActive == false || !identity.supportsCustomPicture) return false
        endSessionLocked()
        val target = ArtistPictureSearchTarget(++nextId, identity, displayName)
        session = target
        _state.value = ArtistPictureSearchState(target = target)
        true
    }

    /** Ends the session: cancels its steps and any save not yet past its commit boundary. */
    fun close(): Unit = synchronized(lock) {
        endSessionLocked()
        _state.value = ArtistPictureSearchState()
    }

    // --- Artist search ---------------------------------------------------------------------------

    /**
     * Explicitly searches MusicBrainz for [text], superseding any earlier search together with
     * the artist, pictures, preview and save that followed it. Invalid text sends nothing.
     */
    fun search(text: String) {
        val started = synchronized(lock) {
            val target = session ?: return
            if (owner?.isActive == false) return
            discardSearchLocked()
            val query = MusicBrainzArtistSearchQuery(text.trim(), searchLimit)
            val built = MusicBrainzRequests.searchArtists(OnlineFeature.ARTIST_PICTURES, query)
            if (built is OnlineCatalogRequest.Invalid) {
                publishLocked { it.copy(search = ArtistSearchStatus.InvalidQuery(built.problem)) }
                return
            }
            val requestId = ++nextId
            val operation = manager.start(OnlineFeature.ARTIST_PICTURES, owner = owner) { source.searchArtists(this, query) }
            val step = ActiveStep(target.sessionId, operation)
            activeSearch = step
            publishLocked { it.copy(search = ArtistSearchStatus.Searching(requestId)) }
            Triple(step, requestId, operation)
        }
        val (step, requestId, operation) = started
        scope.launch { finishSearch(step, requestId, operation.await()) }
    }

    /** Cancels the active search; an answer arriving later is discarded. */
    fun cancelSearch(): Unit = synchronized(lock) {
        val step = activeSearch ?: return@synchronized
        activeSearch = null
        step.operation.cancel()
        publishLocked { it.copy(search = ArtistSearchStatus.Cancelled) }
    }

    private fun finishSearch(
        step: ActiveStep<OnlineCatalogResult<MusicBrainzArtistSearchPage>>,
        requestId: Long,
        result: OnlineOperationResult<OnlineCatalogResult<MusicBrainzArtistSearchPage>>
    ): Unit = synchronized(lock) {
        // Superseded, cancelled, or its session ended: the answer is dropped.
        if (activeSearch !== step) return@synchronized
        activeSearch = null
        val ticket = step.operation.ticket
        val status = when (result) {
            is OnlineOperationResult.Completed -> if (ticket == null || !manager.ticketIsValid(ticket)) {
                ArtistSearchStatus.NotAuthorized
            } else when (val answer = result.value) {
                is OnlineCatalogResult.Found -> {
                    val page = answer.value
                    if (page.candidates.isEmpty()) {
                        ArtistSearchStatus.NoResults(requestId, page.skippedRecords)
                    } else {
                        artists = HeldArtists(step.sessionId, ticket, page.candidates)
                        ArtistSearchStatus.Results(requestId, page.candidates, page.truncated, page.skippedRecords)
                    }
                }
                OnlineCatalogResult.NotFound -> ArtistSearchStatus.NoResults(requestId, skippedRecords = 0)
                is OnlineCatalogResult.Failed ->
                    ArtistPictureSearchFailure.of(answer.failure)?.let(ArtistSearchStatus::Failed) ?: ArtistSearchStatus.NotAuthorized
            }
            OnlineOperationResult.NotAuthorized -> ArtistSearchStatus.NotAuthorized
            OnlineOperationResult.Cancelled -> ArtistSearchStatus.Cancelled
            is OnlineOperationResult.Failed -> ArtistSearchStatus.Failed(ArtistPictureSearchFailure.INTERNAL)
        }
        publishLocked { it.copy(search = status) }
    }

    // --- Artist selection ------------------------------------------------------------------------

    /**
     * Looks up pictures for [artist], which must be one of the current results. Supersedes the
     * pictures, preview and save of any artist selected before. Returns whether it started.
     */
    fun selectArtist(artist: MusicBrainzId): Boolean {
        val started = synchronized(lock) {
            val held = artists ?: return false
            if (held.sessionId != session?.sessionId) return false
            if (!manager.ticketIsValid(held.ticket)) {
                discardIfRevokedLocked()
                return false
            }
            val candidate = held.candidates.firstOrNull { it.id == artist } ?: return false
            discardArtistLocked()
            val operation = manager.start(OnlineFeature.ARTIST_PICTURES, owner = owner) {
                ArtistPictureDiscoverer.discover(source, this, candidate.id)
            }
            val step = ActiveStep(held.sessionId, operation)
            activeDiscovery = step
            publishLocked { it.copy(selectedArtist = candidate, pictures = ArtistPicturesStatus.Loading) }
            step
        }
        scope.launch { finishDiscovery(started, started.operation.await()) }
        return true
    }

    /** Returns to the artist results; the selected artist's lookup and pictures are discarded. */
    fun clearArtist(): Unit = synchronized(lock) {
        discardArtistLocked()
        publishLocked { it.copy(selectedArtist = null) }
    }

    private fun finishDiscovery(
        step: ActiveStep<OnlineCatalogResult<ArtistPictureDiscovery>>,
        result: OnlineOperationResult<OnlineCatalogResult<ArtistPictureDiscovery>>
    ): Unit = synchronized(lock) {
        if (activeDiscovery !== step) return@synchronized
        activeDiscovery = null
        val ticket = step.operation.ticket
        val status = when (result) {
            is OnlineOperationResult.Completed -> if (ticket == null || !manager.ticketIsValid(ticket)) {
                ArtistPicturesStatus.NotAuthorized
            } else when (val answer = result.value) {
                is OnlineCatalogResult.Found -> {
                    val discovery = answer.value
                    val unavailability = discovery.unavailability
                    if (discovery.options.isEmpty() || unavailability != null) {
                        ArtistPicturesStatus.Unavailable(
                            unavailability ?: ArtistPictureUnavailability.NO_ELIGIBLE_IMAGE,
                            discovery.rejected.size
                        )
                    } else {
                        pictures = HeldPictures(step.sessionId, ticket, discovery.options)
                        ArtistPicturesStatus.Found(discovery.options, discovery.rejected.size, discovery.truncated)
                    }
                }
                OnlineCatalogResult.NotFound -> ArtistPicturesStatus.Unavailable(
                    ArtistPictureUnavailability.ARTIST_NOT_FOUND, 0
                )
                is OnlineCatalogResult.Failed ->
                    ArtistPictureSearchFailure.of(answer.failure)?.let(ArtistPicturesStatus::Failed) ?: ArtistPicturesStatus.NotAuthorized
            }
            OnlineOperationResult.NotAuthorized -> ArtistPicturesStatus.NotAuthorized
            OnlineOperationResult.Cancelled -> ArtistPicturesStatus.Cancelled
            is OnlineOperationResult.Failed -> ArtistPicturesStatus.Failed(ArtistPictureSearchFailure.INTERNAL)
        }
        publishLocked { it.copy(pictures = status) }
    }

    // --- Picture inspection ----------------------------------------------------------------------

    /**
     * Downloads and verifies [file], one of the selected artist's pictures, for a preview. The
     * downloaded file is released as soon as the preview is decoded; nothing is saved.
     */
    fun inspect(file: CommonsFileName): Boolean {
        val started = synchronized(lock) {
            val held = pictures ?: return false
            if (held.sessionId != session?.sessionId) return false
            if (!manager.ticketIsValid(held.ticket)) {
                discardIfRevokedLocked()
                return false
            }
            val option = held.options.firstOrNull { it.file == file } ?: return false
            // A save in progress keeps its picture, and its outcome is still reported. A pending
            // confirmation was for the picture inspected before, so it is withdrawn.
            if (save != null) return false
            dismissPendingConfirmationLocked()
            discardPreviewLocked()
            val operation = manager.start(OnlineFeature.ARTIST_PICTURES, owner = owner) { loadPreview(this, option) }
            val step = ActiveStep(held.sessionId, operation)
            activePreview = step
            publishLocked {
                it.copy(
                    inspection = ArtistPictureInspection(option, ArtistPicturePreviewStatus.Loading),
                    save = ArtistPictureSaveStatus.Idle
                )
            }
            step to option
        }
        val (step, option) = started
        scope.launch { finishPreview(step, option, step.operation.await()) }
        return true
    }

    /** Returns to the picture choices; the preview and any unconfirmed replacement are dropped. */
    fun clearInspection(): Unit = synchronized(lock) {
        if (save != null) return@synchronized
        dismissPendingConfirmationLocked()
        discardPreviewLocked()
        publishLocked { it.copy(inspection = null, save = ArtistPictureSaveStatus.Idle) }
    }

    private fun dismissPendingConfirmationLocked() {
        (_state.value.save as? ArtistPictureSaveStatus.Confirming)?.let { assigner.dismiss(it.confirmation) }
    }

    private suspend fun loadPreview(operation: OnlineOperationScope, option: ArtistPictureOption): PreviewAnswer =
        when (val result = ArtistPictureDownloader.download(source, operation, option, ioDispatcher = ioDispatcher)) {
            is ArtistPictureDownloadResult.Downloaded -> {
                val download = result.download
                try {
                    val decoded = withContext(ioDispatcher) { previews.decode(download.staged.file, PREVIEW_MAX_DIMENSION) }
                    operation.ensureAuthorized()
                    if (decoded == null) PreviewAnswer.Rejected(null) else PreviewAnswer.Ready(decoded)
                } finally {
                    // Only the preview is kept, in memory; saving downloads and verifies again.
                    download.release()
                }
            }
            is ArtistPictureDownloadResult.Rejected -> PreviewAnswer.Rejected(result.problem)
            ArtistPictureDownloadResult.NotFound -> PreviewAnswer.NotFound
            is ArtistPictureDownloadResult.Failed -> PreviewAnswer.Failed(OnlineCatalogResult.Failed(result.failure))
        }

    private fun finishPreview(step: ActiveStep<PreviewAnswer>, option: ArtistPictureOption, result: OnlineOperationResult<PreviewAnswer>) =
        synchronized(lock) {
            if (activePreview !== step) return@synchronized
            activePreview = null
            val ticket = step.operation.ticket
            val status = when (result) {
                is OnlineOperationResult.Completed -> if (ticket == null || !manager.ticketIsValid(ticket)) {
                    ArtistPicturePreviewStatus.NotAuthorized
                } else when (val answer = result.value) {
                    is PreviewAnswer.Ready -> {
                        preview = HeldPreview(step.sessionId, ticket, option)
                        ArtistPicturePreviewStatus.Ready(answer.preview)
                    }
                    is PreviewAnswer.Rejected -> ArtistPicturePreviewStatus.Rejected(answer.problem)
                    PreviewAnswer.NotFound -> ArtistPicturePreviewStatus.NotFound
                    is PreviewAnswer.Failed -> ArtistPictureSearchFailure.of(answer.result.failure)
                        ?.let(ArtistPicturePreviewStatus::Failed) ?: ArtistPicturePreviewStatus.NotAuthorized
                }
                OnlineOperationResult.NotAuthorized -> ArtistPicturePreviewStatus.NotAuthorized
                OnlineOperationResult.Cancelled -> ArtistPicturePreviewStatus.Cancelled
                is OnlineOperationResult.Failed -> ArtistPicturePreviewStatus.Failed(ArtistPictureSearchFailure.INTERNAL)
            }
            publishLocked { it.copy(inspection = ArtistPictureInspection(option, status)) }
        }

    // --- Saving ----------------------------------------------------------------------------------

    /**
     * Saves the inspected picture as the target artist's picture. Only after the user chose it
     * and its preview is shown; the assigner asks for confirmation first if the artist already
     * has a picture or folder artwork, before anything is downloaded.
     */
    fun save(): Boolean {
        val attempt = synchronized(lock) {
            val target = session ?: return false
            val held = preview ?: return false
            if (held.sessionId != target.sessionId || save != null || !_state.value.canSave) return false
            if (!manager.ticketIsValid(held.ticket)) {
                discardIfRevokedLocked()
                return false
            }
            startSaveLocked(target, assigner.assign(target.identity, held.option))
        }
        scope.launch { finishSave(attempt, attempt.outcome.await()) }
        return true
    }

    /** Continues with exactly the confirmation the user accepted. */
    fun confirmReplacement(confirmation: ArtistPictureReplacementConfirmation): Boolean {
        val attempt = synchronized(lock) {
            val target = session ?: return false
            val pending = (_state.value.save as? ArtistPictureSaveStatus.Confirming)?.confirmation
            if (pending !== confirmation || save != null || confirmation.target.key != target.identity.key) return false
            startSaveLocked(target, assigner.confirm(confirmation))
        }
        scope.launch { finishSave(attempt, attempt.outcome.await()) }
        return true
    }

    /** Declines the replacement; nothing was requested or changed for it. */
    fun dismissReplacement(): Unit = synchronized(lock) {
        val pending = (_state.value.save as? ArtistPictureSaveStatus.Confirming)?.confirmation ?: return@synchronized
        assigner.dismiss(pending)
        publishLocked { it.copy(save = ArtistPictureSaveStatus.Idle) }
    }

    private fun startSaveLocked(target: ArtistPictureSearchTarget, outcome: Deferred<ArtistPictureAssignmentOutcome>): SaveAttempt {
        val attempt = SaveAttempt(target.sessionId, outcome)
        save = attempt
        publishLocked { it.copy(save = ArtistPictureSaveStatus.Saving) }
        return attempt
    }

    private fun finishSave(attempt: SaveAttempt, outcome: ArtistPictureAssignmentOutcome): Unit = synchronized(lock) {
        // A save of an ended session is not shown; one that was assigned stays assigned.
        if (save !== attempt) return@synchronized
        save = null
        val status = when (outcome) {
            is ArtistPictureAssignmentOutcome.Assigned -> ArtistPictureSaveStatus.Saved
            is ArtistPictureAssignmentOutcome.ConfirmationRequired -> ArtistPictureSaveStatus.Confirming(outcome.confirmation)
            is ArtistPictureAssignmentOutcome.NotAssigned -> ArtistPictureSaveStatus.NotSaved(outcome.problem, outcome.imageProblem)
        }
        publishLocked { it.copy(save = status) }
    }

    // --- Superseding and revocation --------------------------------------------------------------

    private fun endSessionLocked() {
        discardSearchLocked()
        session = null
    }

    /** Drops the search and everything after it. */
    private fun discardSearchLocked() {
        activeSearch?.operation?.cancel()
        activeSearch = null
        artists = null
        discardArtistLocked()
        publishLocked { it.copy(search = ArtistSearchStatus.Idle, selectedArtist = null) }
    }

    /** Drops the selected artist's lookup and everything after it. */
    private fun discardArtistLocked() {
        activeDiscovery?.operation?.cancel()
        activeDiscovery = null
        pictures = null
        discardPreviewLocked()
        cancelSaveLocked()
        publishLocked { it.copy(pictures = ArtistPicturesStatus.None, inspection = null, save = ArtistPictureSaveStatus.Idle) }
    }

    private fun discardPreviewLocked() {
        activePreview?.operation?.cancel()
        activePreview = null
        preview = null
    }

    /** A pending confirmation is withdrawn, and a save not past its commit boundary cancelled. */
    private fun cancelSaveLocked() {
        assigner.cancel()
        save = null
    }

    /** Results whose authorization ended are discarded for good; re-enabling never revives them. */
    private fun discardIfRevokedLocked() {
        val artistsRevoked = artists?.let { !manager.ticketIsValid(it.ticket) } == true
        val picturesRevoked = pictures?.let { !manager.ticketIsValid(it.ticket) } == true
        val previewRevoked = preview?.let { !manager.ticketIsValid(it.ticket) } == true
        when {
            artistsRevoked -> {
                discardSearchLocked()
                publishLocked { it.copy(search = ArtistSearchStatus.NotAuthorized) }
            }
            picturesRevoked -> {
                discardArtistLocked()
                publishLocked { it.copy(pictures = ArtistPicturesStatus.NotAuthorized) }
            }
            previewRevoked -> {
                val option = preview?.option
                discardPreviewLocked()
                cancelSaveLocked()
                publishLocked {
                    it.copy(
                        inspection = option?.let { o -> ArtistPictureInspection(o, ArtistPicturePreviewStatus.NotAuthorized) },
                        save = ArtistPictureSaveStatus.Idle
                    )
                }
            }
        }
    }

    private inline fun publishLocked(transform: (ArtistPictureSearchState) -> ArtistPictureSearchState) {
        _state.value = transform(_state.value)
    }

    companion object {
        /** Previews are decoded no larger than this, whatever the downloaded size. */
        const val PREVIEW_MAX_DIMENSION = 1_024
    }
}
