package io.github.rsgarrido.sazanami.online.albumartworkassignment

import io.github.rsgarrido.sazanami.data.AlbumArtworkChange
import io.github.rsgarrido.sazanami.data.AlbumArtworkChangeOutcome
import io.github.rsgarrido.sazanami.data.AlbumArtworkCompatibility
import io.github.rsgarrido.sazanami.data.AlbumArtworkFileAssetStore
import io.github.rsgarrido.sazanami.data.AlbumArtworkIdentity
import io.github.rsgarrido.sazanami.data.AlbumArtworkReplacements
import io.github.rsgarrido.sazanami.data.AlbumArtworkRepository
import io.github.rsgarrido.sazanami.data.AlbumArtworkSide
import io.github.rsgarrido.sazanami.data.SavedAlbumArtworkProvenance
import io.github.rsgarrido.sazanami.data.visual.VisualAssetReplacementCoordinator
import io.github.rsgarrido.sazanami.online.OnlineFeature
import io.github.rsgarrido.sazanami.online.OnlineOperation
import io.github.rsgarrido.sazanami.online.OnlineOperationManager
import io.github.rsgarrido.sazanami.online.OnlineOperationResult
import io.github.rsgarrido.sazanami.online.OnlineOperationScope
import io.github.rsgarrido.sazanami.online.OnlineTemporaryDataHolder
import io.github.rsgarrido.sazanami.online.albumartwork.OnlineAlbumArtworkFeatureAvailability
import io.github.rsgarrido.sazanami.online.albumartwork.OnlineAlbumArtworkOrigin
import io.github.rsgarrido.sazanami.online.albumartwork.OnlineAlbumArtworkPreview
import io.github.rsgarrido.sazanami.online.albumartwork.origin
import io.github.rsgarrido.sazanami.online.albumartworksearch.OnlineAlbumArtworkSearchController
import io.github.rsgarrido.sazanami.online.images.OnlineImageInspection
import io.github.rsgarrido.sazanami.online.images.OnlineImageInspector
import io.github.rsgarrido.sazanami.online.images.OnlineImageProblem
import java.io.IOException
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** The stored form of what is known about a verified preview. */
internal object OnlineAlbumArtworkProvenance {
    /** Null if any of it is not acceptable: an image is never saved with partial provenance. */
    fun of(preview: OnlineAlbumArtworkPreview): SavedAlbumArtworkProvenance? {
        val candidate = preview.candidate
        return try {
            SavedAlbumArtworkProvenance(
                sourceId = candidate.origin.sourceId,
                musicBrainzReleaseId = candidate.release.value,
                imageId = candidate.id.value,
                reportedTypes = candidate.types,
                communityApproved = candidate.image.isCommunityApproved == true,
                comment = candidate.comment,
                requestedSizePixels = preview.requestedSize.pixels,
                retrievedMediaType = preview.image.format.mediaType,
                retrievedWidth = preview.image.width,
                retrievedHeight = preview.image.height,
                acquiredAtEpochMillis = preview.acquiredAtEpochMillis
            ).takeIf { it.isSynthetic == candidate.origin.isSynthetic }
        } catch (_: IllegalArgumentException) {
            null
        }
    }
}

/**
 * Saves the verified preview an online album artwork session holds as app-managed front or back
 * artwork of the session's album. Not composed into any screen yet; nothing starts on its own, and
 * nothing is ever requested or downloaded here.
 *
 * 1. [review] reads what saving would replace and returns it with everything the user has to
 *    accept. This is where the replacement baseline is taken. Nothing is claimed or changed.
 * 2. [confirm], the explicit decision to save, takes that review, once. Whatever it showed must
 *    still be so: the baseline is never read again to make a stale decision fit.
 * 3. The change runs inside an album artwork operation through [AlbumArtworkChange], like a manual
 *    one: with its replacement generations, asset lease and guarded commit. Only when the reviewed
 *    artwork and album are found unchanged is the preview claimed from the session; its bytes are
 *    then checked against what was verified, decoded, and stored as the usual bounded variants.
 * 4. In the write transaction, just before the write, the restore epoch, the reviewed artwork, the
 *    replacement generation, the library album, the authorization and cancellation are checked again.
 *
 * Before the commit, any failure, cancellation or revocation leaves the previous artwork as it was
 * and deletes the new asset only. After it, the artwork is saved and reported so, whatever happens
 * next; only then is replaced artwork deleted. A claimed preview is released however this ends, and
 * an outcome is reported only after that cleanup. The library shows saved artwork through its usual
 * observation of the stored assignments.
 *
 * Authorization is the one the preview was downloaded under: once that has ended, neither the
 * preview nor a review of it can be saved, even if access is allowed again. It is only ever read
 * momentarily, never held while anything is decoded, stored or written.
 */
internal class OnlineAlbumArtworkAssigner(
    private val manager: OnlineOperationManager,
    private val session: OnlineAlbumArtworkSearchController,
    availability: OnlineAlbumArtworkFeatureAvailability,
    private val repository: AlbumArtworkRepository,
    private val assets: AlbumArtworkFileAssetStore,
    /**
     * The identities of all current library albums. Called off the main thread, also inside the
     * write transaction: it must be quick while the library has not changed, and lock nothing.
     */
    private val library: () -> Collection<AlbumArtworkIdentity>,
    private val scope: CoroutineScope,
    private val replacements: VisualAssetReplacementCoordinator = AlbumArtworkReplacements.coordinator,
    private val clock: () -> Long = System::currentTimeMillis,
    private val ioDispatcher: CoroutineDispatcher = Dispatchers.IO
) {
    /** The only source whose images may be saved in this build; null when there is none. */
    private val origin: OnlineAlbumArtworkOrigin? = availability.sourceOrNull?.origin
    private val lock = Any()
    private val owner: Job? = scope.coroutineContext[Job]

    // Guarded by [lock].
    private var reviewRequests = 0L
    private var pending: OnlineAlbumArtworkReview? = null
    private var active: Attempt? = null

    private class Attempt(val review: OnlineAlbumArtworkReview, val generation: Long) {
        val outcome = CompletableDeferred<OnlineAlbumArtworkSaveOutcome>()
        var operation: OnlineOperation<OnlineAlbumArtworkSaveOutcome>? = null
        @Volatile var cancelled = false

        /** The preview now belongs to this attempt, which must release it. */
        @Volatile var claimed = false

        /** What a failure at this point means. */
        @Volatile var failure = OnlineAlbumArtworkAssignmentProblem.STORAGE_FAILED

        /** Set as soon as the change is known to be committed; it is the outcome from then on. */
        @Volatile var saved: OnlineAlbumArtworkSaveOutcome.Saved? = null
    }

    private val holder = object : OnlineTemporaryDataHolder {
        override fun hasTemporaryData(): Boolean =
            synchronized(lock) { active != null || pending?.preview?.isAvailable == true }

        override fun clearTemporaryData(): Unit = cancel()

        override fun pruneTemporaryData(): Unit = synchronized(lock) {
            // The manager itself cancels a running operation whose authorization ended.
            if (pending?.let { manager.ticketIsValid(it.ticket) } == false) pending = null
        }
    }

    private val registration = manager.registerTemporaryDataHolder(holder)

    init {
        owner?.invokeOnCompletion {
            registration.dispose()
            synchronized(lock) { pending = null }
        }
    }

    /**
     * Prepares saving [preview], which the session must be holding, as [side] of the album the
     * session is for. Supersedes any earlier review. Reads local state only.
     */
    suspend fun review(preview: OnlineAlbumArtworkPreview, side: AlbumArtworkSide): OnlineAlbumArtworkReviewOutcome {
        val request = synchronized(lock) {
            if (active != null) return notReviewed(OnlineAlbumArtworkAssignmentProblem.SAVE_IN_PROGRESS)
            pending = null
            ++reviewRequests
        }
        if (origin == null || preview.origin != origin) {
            return notReviewed(OnlineAlbumArtworkAssignmentProblem.SOURCE_NOT_AVAILABLE)
        }
        val chosenFor = session.albumOf(preview) ?: return notReviewed(
            if (manager.ticketIsValid(preview.ticket)) OnlineAlbumArtworkAssignmentProblem.PREVIEW_UNAVAILABLE
            else OnlineAlbumArtworkAssignmentProblem.NOT_AUTHORIZED
        )
        val provenance = OnlineAlbumArtworkProvenance.of(preview)
            ?: return notReviewed(OnlineAlbumArtworkAssignmentProblem.PROVENANCE_UNUSABLE)
        val prepared = try {
            withContext(ioDispatcher) { prepare(chosenFor, side, preview, provenance) }
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            return notReviewed(OnlineAlbumArtworkAssignmentProblem.STORAGE_FAILED)
        }
        if (prepared == null) return notReviewed(OnlineAlbumArtworkAssignmentProblem.ALBUM_CHANGED)
        return synchronized(lock) {
            when {
                !manager.ticketIsValid(prepared.ticket) -> notReviewed(OnlineAlbumArtworkAssignmentProblem.NOT_AUTHORIZED)
                // A later review, or a cancellation, came first.
                request != reviewRequests || owner?.isActive == false ->
                    notReviewed(OnlineAlbumArtworkAssignmentProblem.STALE_REVIEW)
                else -> {
                    pending = prepared
                    OnlineAlbumArtworkReviewOutcome.Ready(prepared)
                }
            }
        }
    }

    /** Null when the library no longer has the album, or has another one in its place. */
    private suspend fun prepare(
        chosenFor: AlbumArtworkIdentity,
        side: AlbumArtworkSide,
        preview: OnlineAlbumArtworkPreview,
        provenance: SavedAlbumArtworkProvenance
    ): OnlineAlbumArtworkReview? {
        val albums = library()
        val album = albums.firstOrNull { it.ownerKey == chosenFor.ownerKey } ?: return null
        if (!AlbumArtworkCompatibility.isCompatible(chosenFor.descriptor, album)) return null
        return OnlineAlbumArtworkReview(album, side, preview, provenance, repository.readForReview(album.ownerKey, side), albums)
    }

    /**
     * Saves [review] as the user explicitly decided, having accepted [acknowledged]. If that lacks
     * anything the review requires, nothing starts and the review remains open. Otherwise the
     * review is used up, whatever the outcome.
     */
    fun confirm(
        review: OnlineAlbumArtworkReview,
        acknowledged: Set<OnlineAlbumArtworkAcknowledgement> = emptySet()
    ): Deferred<OnlineAlbumArtworkSaveOutcome> = synchronized(lock) {
        // A second tap on the same decision ends here: the first one goes on undisturbed.
        if (active != null) return@synchronized finished(OnlineAlbumArtworkAssignmentProblem.SAVE_IN_PROGRESS)
        if (!manager.ticketIsValid(review.ticket)) {
            if (pending === review) pending = null
            return@synchronized finished(OnlineAlbumArtworkAssignmentProblem.NOT_AUTHORIZED)
        }
        if (pending !== review) return@synchronized finished(OnlineAlbumArtworkAssignmentProblem.STALE_REVIEW)
        val missing = review.required - acknowledged
        if (missing.isNotEmpty()) {
            return@synchronized CompletableDeferred(OnlineAlbumArtworkSaveOutcome.AcknowledgementRequired(review, missing))
        }
        pending = null
        // Taken now, in the order the user decided: it supersedes any earlier change of this side
        // still in progress, manual or online, and any later one supersedes it.
        val generation = replacements.begin(AlbumArtworkReplacements.key(review.album.ownerKey, review.side))
        val attempt = Attempt(review, generation)
        active = attempt
        scope.launch { complete(attempt, runSave(attempt)) }
            // Also covers an attempt that never ran because the owner had already ended.
            .invokeOnCompletion { complete(attempt, notSaved(ended(attempt) ?: OnlineAlbumArtworkAssignmentProblem.CANCELLED)) }
        attempt.outcome
    }

    /** Declines [review]. The session keeps its preview. */
    fun dismiss(review: OnlineAlbumArtworkReview): Unit = synchronized(lock) {
        if (pending === review) pending = null
    }

    /**
     * Drops any review and cancels a save that has not been committed. Its outcome is reported once
     * it has stopped and cleaned up: as saved if it had been committed after all.
     */
    fun cancel(): Unit = synchronized(lock) {
        reviewRequests++
        pending = null
        active?.let { attempt ->
            attempt.cancelled = true
            attempt.operation?.cancel()
        }
    }

    private suspend fun runSave(attempt: Attempt): OnlineAlbumArtworkSaveOutcome {
        val operation = manager.start(OnlineFeature.ALBUM_ARTWORK, owner = owner) { save(this, attempt) }
        synchronized(lock) {
            attempt.operation = operation
            if (attempt.cancelled) operation.cancel()
        }
        val result = try {
            operation.await()
        } catch (_: CancellationException) {
            // The owner is ending. Its operation is stopped too, but what became of it is known,
            // and its cleanup done, only once it has ended.
            operation.cancel()
            withContext(NonCancellable) { operation.await() }
        }
        // A commit stands even when the operation was cancelled or revoked just after it.
        attempt.saved?.let { return it }
        return when (result) {
            is OnlineOperationResult.Completed -> result.value
            OnlineOperationResult.NotAuthorized -> notSaved(OnlineAlbumArtworkAssignmentProblem.NOT_AUTHORIZED)
            OnlineOperationResult.Cancelled -> notSaved(ended(attempt) ?: OnlineAlbumArtworkAssignmentProblem.CANCELLED)
            is OnlineOperationResult.Failed -> notSaved(ended(attempt) ?: attempt.failure)
        }
    }

    private suspend fun save(operation: OnlineOperationScope, attempt: Attempt): OnlineAlbumArtworkSaveOutcome {
        val review = attempt.review
        var refusedFor: OnlineAlbumArtworkAssignmentProblem? = null
        try {
            val change = AlbumArtworkChange.replace(
                repository = repository,
                assets = assets,
                replacements = replacements,
                target = review.album,
                side = review.side,
                generation = attempt.generation,
                importAsset = { reference -> importPreview(operation, attempt, reference) },
                provenance = review.provenance,
                guard = {
                    refusedFor = refusal(operation, attempt)
                    refusedFor == null
                },
                supersede = review.plan.superseded,
                occupies = { own -> !AlbumArtworkCompatibility.appliesTo(own, review.album) },
                // Accepting it was required for the review to be confirmed.
                confirmedOccupant = review.occupant,
                reviewedBaseline = review.baseline,
                now = clock,
                ioDispatcher = ioDispatcher
            )
            return when (change) {
                is AlbumArtworkChangeOutcome.Assigned ->
                    OnlineAlbumArtworkSaveOutcome.Saved(change.assignment).also { attempt.saved = it }
                AlbumArtworkChangeOutcome.Superseded -> notSaved(OnlineAlbumArtworkAssignmentProblem.REPLACED_CONCURRENTLY)
                is AlbumArtworkChangeOutcome.ChangedConcurrently,
                is AlbumArtworkChangeOutcome.ConfirmationRequired ->
                    notSaved(OnlineAlbumArtworkAssignmentProblem.EXISTING_ARTWORK_CHANGED)
                AlbumArtworkChangeOutcome.BackupRestored -> notSaved(OnlineAlbumArtworkAssignmentProblem.BACKUP_RESTORED)
                AlbumArtworkChangeOutcome.Refused -> notSaved(refusedFor ?: OnlineAlbumArtworkAssignmentProblem.CANCELLED)
            }
        } finally {
            if (attempt.claimed) {
                // Nested, so that a cancelled operation neither skips the release nor is resumed
                // by it with an exception in place of the outcome.
                withContext(NonCancellable) { withContext(ioDispatcher) { review.preview.release() } }
            }
        }
    }

    /**
     * Claims the reviewed preview and stores it under [reference]. Called only once the reviewed
     * artwork was found unchanged; until then a refused save leaves the preview with the session,
     * so that the user can review it again. Whatever is stored is deleted by the change if this
     * fails or the change is not committed. A store in progress is never interrupted: cancellation
     * is noticed, and its cleanup done, after it.
     */
    private suspend fun importPreview(operation: OnlineOperationScope, attempt: Attempt, reference: String) {
        val review = attempt.review
        val preview = review.preview
        refusal(operation, attempt)?.let { fail(attempt, it) }
        if (!session.claimPreview(preview)) fail(attempt, OnlineAlbumArtworkAssignmentProblem.PREVIEW_UNAVAILABLE)
        attempt.claimed = true
        withContext(ioDispatcher) {
            when (val found = OnlineImageInspector.inspect(preview.file, preview.image.format.mediaType, preview.image.sizeBytes)) {
                is OnlineImageInspection.Valid ->
                    if (found.facts.sha256 != preview.image.sha256) fail(attempt, OnlineAlbumArtworkAssignmentProblem.PREVIEW_ALTERED)
                is OnlineImageInspection.Invalid -> fail(
                    attempt,
                    if (found.problem == OnlineImageProblem.UNREADABLE) OnlineAlbumArtworkAssignmentProblem.PREVIEW_UNAVAILABLE
                    else OnlineAlbumArtworkAssignmentProblem.PREVIEW_ALTERED
                )
            }
            operation.ensureAuthorized()
            attempt.failure = OnlineAlbumArtworkAssignmentProblem.IMAGE_NOT_IMPORTED
            assets.importFile(review.album.ownerKey, review.side, preview.file, reference)
            attempt.failure = OnlineAlbumArtworkAssignmentProblem.STORAGE_FAILED
        }
        operation.ensureAuthorized()
    }

    /**
     * Why [attempt] may not go on, or null. The library comes first: it is the only part that may
     * take a moment, and no lock is held for it.
     */
    private fun refusal(operation: OnlineOperationScope, attempt: Attempt): OnlineAlbumArtworkAssignmentProblem? {
        val review = attempt.review
        if (!review.matches(library())) return OnlineAlbumArtworkAssignmentProblem.ALBUM_CHANGED
        if (!replacements.isCurrent(AlbumArtworkReplacements.key(review.album.ownerKey, review.side), attempt.generation)) {
            return OnlineAlbumArtworkAssignmentProblem.REPLACED_CONCURRENTLY
        }
        return if (operation.isAuthorized) ended(attempt) else OnlineAlbumArtworkAssignmentProblem.NOT_AUTHORIZED
    }

    /** Whether, and how, [attempt] was ended from outside: that explains any failure that follows. */
    private fun ended(attempt: Attempt): OnlineAlbumArtworkAssignmentProblem? = when {
        !manager.ticketIsValid(attempt.review.ticket) -> OnlineAlbumArtworkAssignmentProblem.NOT_AUTHORIZED
        // The owner's end counts at once, not only when its operation has been told.
        attempt.cancelled || owner?.isActive == false -> OnlineAlbumArtworkAssignmentProblem.CANCELLED
        else -> null
    }

    /** Ends the change before its commit; [runSave] reports [problem]. */
    private fun fail(attempt: Attempt, problem: OnlineAlbumArtworkAssignmentProblem): Nothing {
        attempt.failure = problem
        throw IOException("The online album artwork was not saved: $problem")
    }

    /** Reports [attempt]'s outcome once; later reports are ignored. */
    private fun complete(attempt: Attempt, outcome: OnlineAlbumArtworkSaveOutcome): Unit = synchronized(lock) {
        if (active === attempt) active = null
        attempt.outcome.complete(attempt.saved ?: outcome)
    }

    private fun notReviewed(problem: OnlineAlbumArtworkAssignmentProblem) = OnlineAlbumArtworkReviewOutcome.NotReviewed(problem)

    private fun notSaved(problem: OnlineAlbumArtworkAssignmentProblem) = OnlineAlbumArtworkSaveOutcome.NotSaved(problem)

    private fun finished(problem: OnlineAlbumArtworkAssignmentProblem): Deferred<OnlineAlbumArtworkSaveOutcome> =
        CompletableDeferred(notSaved(problem))
}
