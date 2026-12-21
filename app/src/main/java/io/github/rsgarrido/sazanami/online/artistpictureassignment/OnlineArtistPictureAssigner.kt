package io.github.rsgarrido.sazanami.online.artistpictureassignment

import io.github.rsgarrido.sazanami.data.ArtistIdentity
import io.github.rsgarrido.sazanami.data.ArtistPictureAssignment
import io.github.rsgarrido.sazanami.data.ArtistPictureBaseline
import io.github.rsgarrido.sazanami.data.ArtistPictureReplacementState
import io.github.rsgarrido.sazanami.data.ArtistPictureReplacements
import io.github.rsgarrido.sazanami.data.ArtistPictureRepository
import io.github.rsgarrido.sazanami.data.ArtistPictureWriteResult
import io.github.rsgarrido.sazanami.data.SavedArtistPictureLicenseFamily
import io.github.rsgarrido.sazanami.data.SavedArtistPictureProvenance
import io.github.rsgarrido.sazanami.data.SavedArtistPictureTransformation
import io.github.rsgarrido.sazanami.data.visual.VisualAssetReplacementCoordinator
import io.github.rsgarrido.sazanami.online.OnlineAuthorizationTicket
import io.github.rsgarrido.sazanami.online.OnlineFeature
import io.github.rsgarrido.sazanami.online.OnlineOperation
import io.github.rsgarrido.sazanami.online.OnlineOperationManager
import io.github.rsgarrido.sazanami.online.OnlineOperationResult
import io.github.rsgarrido.sazanami.online.OnlineOperationScope
import io.github.rsgarrido.sazanami.online.OnlineTemporaryDataHolder
import io.github.rsgarrido.sazanami.online.artistpictures.ArtistPictureAssetStore
import io.github.rsgarrido.sazanami.online.artistpictures.ArtistPictureDownloadResult
import io.github.rsgarrido.sazanami.online.artistpictures.ArtistPictureDownloader
import io.github.rsgarrido.sazanami.online.artistpictures.ArtistPictureImageProblem
import io.github.rsgarrido.sazanami.online.artistpictures.ArtistPictureImporter
import io.github.rsgarrido.sazanami.online.artistpictures.ArtistPictureLicenseFamily
import io.github.rsgarrido.sazanami.online.artistpictures.ArtistPictureOption
import io.github.rsgarrido.sazanami.online.artistpictures.ArtistPictureProvenance
import io.github.rsgarrido.sazanami.online.artistpictures.ArtistPictureTransformation
import io.github.rsgarrido.sazanami.online.artistpictures.ImportedArtistPicture
import io.github.rsgarrido.sazanami.online.artistpictures.OnlineArtistPictureSource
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
import kotlinx.coroutines.job
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

/** What an artist currently shows, which an assigned online picture would take the place of. */
enum class ExistingArtistPicture {
    /** A picture the user chose from their files. Its app-owned copy is deleted when replaced. */
    MANUAL_PICTURE,

    /** A picture saved earlier from an online source. Its app-owned copy is deleted when replaced. */
    ONLINE_PICTURE,

    /**
     * Artwork found in the artist's music folder. It is the user's file and is never modified or
     * deleted; an assigned picture is simply shown in its place.
     */
    FOLDER_ARTWORK
}

/** Why an online picture was not assigned. */
enum class ArtistPictureAssignmentProblem {
    /** Unknown Artist has no picture of its own. */
    UNSUPPORTED_ARTIST,

    /** The option was not produced by this assigner's source. */
    OPTION_FROM_ANOTHER_SOURCE,

    /** Another assignment is still running; it was not interrupted. */
    ASSIGNMENT_IN_PROGRESS,

    /** Not the confirmation currently pending: dismissed, superseded or already used. */
    STALE_CONFIRMATION,

    /** What the confirmation showed (the artist's picture or folder artwork) has changed. */
    EXISTING_PICTURE_CHANGED,

    /** Another change or removal of this artist's picture was made meanwhile, and stands. */
    REPLACED_CONCURRENTLY,

    /** A backup was restored meanwhile. */
    BACKUP_RESTORED,

    /** Online artist pictures are not, or no longer, authorized. */
    NOT_AUTHORIZED,

    CANCELLED,

    /** The picture no longer exists at its source. */
    PICTURE_NOT_FOUND,

    /** What the source delivered is not an acceptable picture; see [ArtistPictureAssignmentOutcome.NotAssigned.imageProblem]. */
    PICTURE_REJECTED,

    DOWNLOAD_FAILED,

    /** The picture could not be stored or its provenance could not be recorded. */
    STORAGE_FAILED
}

/**
 * Asks the user to confirm replacing what [target] currently shows with [option]. It authorizes
 * one assignment of exactly this option, while the artist's picture, its folder artwork and the
 * authorization it was issued under all remain as they were.
 */
class ArtistPictureReplacementConfirmation internal constructor(
    val target: ArtistIdentity,
    val option: ArtistPictureOption,
    val existing: Set<ExistingArtistPicture>,
    internal val ticket: OnlineAuthorizationTicket,
    internal val baseline: ArtistPictureBaseline,
    internal val folderArtwork: String?
) {
    override fun toString(): String = "ArtistPictureReplacementConfirmation($existing)"
}

sealed class ArtistPictureAssignmentOutcome {
    /** Saved: the picture is the artist's, with its provenance, and stays available offline. */
    class Assigned internal constructor(
        val artistKey: String,
        val assetReference: String,
        val provenance: SavedArtistPictureProvenance
    ) : ArtistPictureAssignmentOutcome() {
        override fun toString(): String = "Assigned($provenance)"
    }

    /** Nothing was requested or changed; the user must confirm the replacement first. */
    class ConfirmationRequired internal constructor(
        val confirmation: ArtistPictureReplacementConfirmation
    ) : ArtistPictureAssignmentOutcome() {
        override fun toString(): String = "ConfirmationRequired($confirmation)"
    }

    /** Nothing was assigned, and nothing that was stored for it remains. */
    class NotAssigned internal constructor(
        val problem: ArtistPictureAssignmentProblem,
        val imageProblem: ArtistPictureImageProblem? = null
    ) : ArtistPictureAssignmentOutcome() {
        override fun toString(): String = "NotAssigned($problem${imageProblem?.let { ", $it" }.orEmpty()})"
    }
}

/** The assignments an online picture is committed to; [RepositoryArtistPictureAssignments] in production. */
internal interface ArtistPictureAssignments {
    suspend fun read(artistKey: String): ArtistPictureReplacementState

    /**
     * Writes [assignment] in one transaction only if the row and the restore epoch still match
     * [baseline] and [guard], evaluated inside that transaction just before the write, is true.
     */
    suspend fun commit(
        assignment: ArtistPictureAssignment,
        baseline: ArtistPictureBaseline,
        guard: () -> Boolean
    ): ArtistPictureWriteResult
}

internal class RepositoryArtistPictureAssignments(private val repository: ArtistPictureRepository) : ArtistPictureAssignments {
    override suspend fun read(artistKey: String): ArtistPictureReplacementState = repository.readForReplacement(artistKey)

    override suspend fun commit(
        assignment: ArtistPictureAssignment,
        baseline: ArtistPictureBaseline,
        guard: () -> Boolean
    ): ArtistPictureWriteResult = repository.replaceIfUnchanged(assignment, baseline, guard)
}

/** The stored form of a downloaded picture's provenance; fails if anything required is missing. */
internal object ArtistPictureProvenanceStorage {
    fun saved(provenance: ArtistPictureProvenance): SavedArtistPictureProvenance {
        val retrieval = checkNotNull(provenance.retrieval) { "The picture was not downloaded" }
        val license = provenance.license
        return SavedArtistPictureProvenance(
            sourceId = provenance.sourceId,
            musicBrainzArtistId = provenance.musicBrainzArtist.value,
            wikidataEntityId = provenance.wikidataEntity.value,
            commonsFileName = provenance.commonsFile.value,
            sourcePageUrl = provenance.descriptionPageUrl,
            licenseFamily = when (license.family) {
                ArtistPictureLicenseFamily.CC0 -> SavedArtistPictureLicenseFamily.CC0
                ArtistPictureLicenseFamily.PUBLIC_DOMAIN -> SavedArtistPictureLicenseFamily.PUBLIC_DOMAIN
                ArtistPictureLicenseFamily.CC_BY -> SavedArtistPictureLicenseFamily.CC_BY
                ArtistPictureLicenseFamily.CC_BY_SA -> SavedArtistPictureLicenseFamily.CC_BY_SA
            },
            licenseVersion = license.version,
            licenseJurisdiction = license.jurisdiction,
            author = provenance.author,
            credit = provenance.credit,
            usageTerms = provenance.usageTerms,
            attributionRequired = provenance.attributionRequired,
            restrictions = provenance.restrictions.sorted(),
            originalMediaType = provenance.original.mediaType,
            originalWidth = provenance.original.width,
            originalHeight = provenance.original.height,
            originalSizeBytes = provenance.original.sizeBytes,
            retrievalProviderId = retrieval.providerId,
            retrievedAtEpochMillis = retrieval.retrievedAtEpochMillis,
            requestedWidth = retrieval.requestedWidth,
            retrievedMediaType = retrieval.image.format.mediaType,
            retrievedWidth = retrieval.image.width,
            retrievedHeight = retrieval.image.height,
            retrievedSizeBytes = retrieval.image.sizeBytes,
            retrievedSha256 = retrieval.image.sha256,
            transformations = provenance.transformations.map { transformation ->
                when (transformation) {
                    ArtistPictureTransformation.SCALED_BY_PROVIDER -> SavedArtistPictureTransformation.SCALED_BY_PROVIDER
                    ArtistPictureTransformation.CONVERTED_BY_PROVIDER -> SavedArtistPictureTransformation.CONVERTED_BY_PROVIDER
                    ArtistPictureTransformation.SCALED_BY_APP -> SavedArtistPictureTransformation.SCALED_BY_APP
                    ArtistPictureTransformation.REENCODED_BY_APP -> SavedArtistPictureTransformation.REENCODED_BY_APP
                }
            }
        )
    }
}

/**
 * Assigns one online picture, explicitly chosen by the user, to one artist. Not composed into
 * any screen yet; nothing here starts on its own.
 *
 * 1. [assign] reads the artist's current picture and folder artwork locally. If either exists,
 *    the outcome asks for confirmation and nothing is requested; [confirm] continues with exactly
 *    that confirmation, only while what it showed is unchanged and the authorization it was
 *    issued under is still valid (a revocation makes it stale even if access is granted again).
 * 2. The picture is downloaded, verified and imported inside an artist pictures operation, so
 *    consent, revocation and cancellation apply as for every online request.
 * 3. The commit boundary is the assignment's write transaction: immediately before the write it
 *    rechecks that the operation and the confirmation's authorization are valid, that this is
 *    still the newest replacement of the artist's picture (shared with the manual picker through
 *    [ArtistPictureReplacements]), that the folder artwork is unchanged, and that neither the
 *    assignment nor the backup restore epoch changed since they were read. The asset reference
 *    and its validated provenance are written together.
 *
 * Before the commit boundary, any failure, cancellation, revocation or stale state deletes the
 * newly imported asset, and only that one. After it, the picture is saved: the replaced app-owned
 * picture (manual or online) is deleted, folder artwork is never touched, and the saved picture
 * stays available offline even if online access is disabled the next moment.
 */
internal class OnlineArtistPictureAssigner(
    private val manager: OnlineOperationManager,
    private val source: OnlineArtistPictureSource,
    private val assignments: ArtistPictureAssignments,
    private val assets: ArtistPictureAssetStore,
    /** An identity (e.g. location and revision) of the artist's folder artwork, or null; must be quick. */
    private val folderArtwork: (artistKey: String) -> String?,
    private val scope: CoroutineScope,
    private val replacements: VisualAssetReplacementCoordinator = ArtistPictureReplacements.coordinator,
    private val clock: () -> Long = System::currentTimeMillis,
    private val ioDispatcher: CoroutineDispatcher = Dispatchers.IO
) {
    private val lock = Any()
    private val commitMutex = Mutex()
    private val owner: Job? = scope.coroutineContext[Job]
    private var pending: ArtistPictureReplacementConfirmation? = null
    private var active: Attempt? = null

    private class Attempt(
        val target: ArtistIdentity,
        val option: ArtistPictureOption,
        val ticket: OnlineAuthorizationTicket
    ) {
        val outcome = CompletableDeferred<ArtistPictureAssignmentOutcome>()
        var job: Job? = null
        var operation: OnlineOperation<ArtistPictureAssignmentOutcome>? = null
        @Volatile var cancelled = false

        /** Set at the commit boundary; from then on the assignment is reported as saved. */
        @Volatile var assigned: ArtistPictureAssignmentOutcome.Assigned? = null
    }

    private val holder = object : OnlineTemporaryDataHolder {
        override fun hasTemporaryData(): Boolean = synchronized(lock) { pending != null || active != null }

        override fun clearTemporaryData(): Unit = synchronized(lock) {
            pending = null
            active?.let(::cancelLocked)
        }

        override fun pruneTemporaryData(): Unit = synchronized(lock) {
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
     * Assigns [option], which the user explicitly selected, to [target]. Any earlier pending
     * confirmation becomes stale. Reads local state only until the replacement is confirmed or
     * known to replace nothing.
     */
    fun assign(target: ArtistIdentity, option: ArtistPictureOption): Deferred<ArtistPictureAssignmentOutcome> = synchronized(lock) {
        if (!target.supportsCustomPicture) return@synchronized finished(ArtistPictureAssignmentProblem.UNSUPPORTED_ARTIST)
        if (option.provenance.sourceId != source.sourceId) return@synchronized finished(ArtistPictureAssignmentProblem.OPTION_FROM_ANOTHER_SOURCE)
        if (active != null) return@synchronized finished(ArtistPictureAssignmentProblem.ASSIGNMENT_IN_PROGRESS)
        pending = null
        val ticket = manager.authorize(OnlineFeature.ARTIST_PICTURES)
            ?: return@synchronized finished(ArtistPictureAssignmentProblem.NOT_AUTHORIZED)
        startLocked(Attempt(target, option, ticket)) { attempt -> checkAndAssign(attempt, confirmed = null) }
    }

    /** Continues after the user confirmed [confirmation]. Each confirmation is used at most once. */
    fun confirm(confirmation: ArtistPictureReplacementConfirmation): Deferred<ArtistPictureAssignmentOutcome> = synchronized(lock) {
        if (pending !== confirmation) return@synchronized finished(ArtistPictureAssignmentProblem.STALE_CONFIRMATION)
        if (active != null) return@synchronized finished(ArtistPictureAssignmentProblem.ASSIGNMENT_IN_PROGRESS)
        pending = null
        if (!manager.ticketIsValid(confirmation.ticket)) return@synchronized finished(ArtistPictureAssignmentProblem.NOT_AUTHORIZED)
        startLocked(Attempt(confirmation.target, confirmation.option, confirmation.ticket)) { attempt ->
            checkAndAssign(attempt, confirmed = confirmation)
        }
    }

    /** Declines [confirmation]; nothing was requested or changed for it. */
    fun dismiss(confirmation: ArtistPictureReplacementConfirmation): Unit = synchronized(lock) {
        if (pending === confirmation) pending = null
    }

    /**
     * Drops a pending confirmation and cancels an assignment that has not reached its commit
     * boundary; its imported asset is deleted. A committed assignment is never undone. The
     * cancelled assignment's outcome is reported only after it has stopped: as assigned if it had
     * already committed, otherwise once its imported asset has been deleted.
     */
    fun cancel(): Unit = synchronized(lock) {
        pending = null
        active?.let(::cancelLocked)
    }

    private fun cancelLocked(attempt: Attempt) {
        attempt.cancelled = true
        attempt.operation?.cancel()
        attempt.job?.cancel()
    }

    private fun startLocked(
        attempt: Attempt,
        body: suspend (Attempt) -> ArtistPictureAssignmentOutcome
    ): Deferred<ArtistPictureAssignmentOutcome> {
        active = attempt
        val job = scope.launch(start = CoroutineStart.LAZY) {
            val outcome = try {
                body(attempt)
            } catch (cancelled: CancellationException) {
                complete(attempt, cancelledOutcome(attempt))
                throw cancelled
            } catch (_: Exception) {
                attempt.assigned ?: notAssigned(ArtistPictureAssignmentProblem.STORAGE_FAILED)
            }
            complete(attempt, outcome)
        }
        attempt.job = job
        // Also covers a job that never ran because the owner had already ended.
        job.invokeOnCompletion { complete(attempt, cancelledOutcome(attempt)) }
        job.start()
        return attempt.outcome
    }

    private suspend fun checkAndAssign(
        attempt: Attempt,
        confirmed: ArtistPictureReplacementConfirmation?
    ): ArtistPictureAssignmentOutcome {
        val key = attempt.target.key
        val state = assignments.read(key)
        val folder = folderArtwork(key)
        if (confirmed == null) {
            val existing = existingOf(state, folder)
            if (existing.isNotEmpty()) {
                return synchronized(lock) {
                    if (active !== attempt || attempt.cancelled) return cancelledOutcome(attempt)
                    val issued = ArtistPictureReplacementConfirmation(
                        attempt.target, attempt.option, existing, attempt.ticket, state.baseline, folder
                    )
                    pending = issued
                    // Nothing more runs for this attempt; the confirmation may be used at once.
                    active = null
                    ArtistPictureAssignmentOutcome.ConfirmationRequired(issued)
                }
            }
        } else {
            if (state.baseline.restoreEpoch != confirmed.baseline.restoreEpoch) {
                return notAssigned(ArtistPictureAssignmentProblem.BACKUP_RESTORED)
            }
            if (state.baseline != confirmed.baseline || folder != confirmed.folderArtwork) {
                return notAssigned(ArtistPictureAssignmentProblem.EXISTING_PICTURE_CHANGED)
            }
        }
        return download(attempt, state.baseline, folder)
    }

    private fun existingOf(state: ArtistPictureReplacementState, folder: String?): Set<ExistingArtistPicture> = buildSet {
        state.current?.let { add(if (it.isFromOnlineSource) ExistingArtistPicture.ONLINE_PICTURE else ExistingArtistPicture.MANUAL_PICTURE) }
        if (folder != null) add(ExistingArtistPicture.FOLDER_ARTWORK)
    }

    private suspend fun download(
        attempt: Attempt,
        baseline: ArtistPictureBaseline,
        folder: String?
    ): ArtistPictureAssignmentOutcome {
        val key = attempt.target.key
        // From here this is the newest replacement of the artist's picture; any later one wins.
        val generation = replacements.begin(key)
        val operation = manager.start(OnlineFeature.ARTIST_PICTURES, owner = owner) {
            downloadImportAndCommit(this, attempt, baseline, folder, generation)
        }
        synchronized(lock) {
            attempt.operation = operation
            if (attempt.cancelled) operation.cancel()
        }
        val result = try {
            operation.await()
        } catch (cancelled: CancellationException) {
            // Cancelling the attempt cancels its operation, but the outcome is reported only once
            // that operation has ended: by then a commit it made is recorded in [Attempt.assigned],
            // and an asset it imported before its commit boundary has already been deleted.
            operation.cancel()
            withContext(NonCancellable) { operation.await() }
            throw cancelled
        }
        attempt.assigned?.let { return it }
        return when (result) {
            is OnlineOperationResult.Completed -> result.value
            OnlineOperationResult.NotAuthorized -> notAssigned(ArtistPictureAssignmentProblem.NOT_AUTHORIZED)
            OnlineOperationResult.Cancelled -> notAssigned(ArtistPictureAssignmentProblem.CANCELLED)
            is OnlineOperationResult.Failed -> notAssigned(ArtistPictureAssignmentProblem.STORAGE_FAILED)
        }
    }

    private suspend fun downloadImportAndCommit(
        operation: OnlineOperationScope,
        attempt: Attempt,
        baseline: ArtistPictureBaseline,
        folder: String?,
        generation: Long
    ): ArtistPictureAssignmentOutcome {
        val download = when (val result = ArtistPictureDownloader.download(source, operation, attempt.option, clock, ioDispatcher)) {
            is ArtistPictureDownloadResult.Downloaded -> result.download
            is ArtistPictureDownloadResult.Rejected ->
                return ArtistPictureAssignmentOutcome.NotAssigned(ArtistPictureAssignmentProblem.PICTURE_REJECTED, result.problem)
            ArtistPictureDownloadResult.NotFound -> return notAssigned(ArtistPictureAssignmentProblem.PICTURE_NOT_FOUND)
            is ArtistPictureDownloadResult.Failed -> return notAssigned(ArtistPictureAssignmentProblem.DOWNLOAD_FAILED)
        }
        val imported = ArtistPictureImporter.import(operation, download, attempt.target.key, assets, ioDispatcher)
        return commit(operation, attempt, imported, baseline, folder, generation)
    }

    private suspend fun commit(
        operation: OnlineOperationScope,
        attempt: Attempt,
        imported: ImportedArtistPicture,
        baseline: ArtistPictureBaseline,
        folder: String?,
        generation: Long
    ): ArtistPictureAssignmentOutcome {
        val key = attempt.target.key
        val reference = imported.asset.reference
        val job = currentCoroutineContext().job
        try {
            val provenance = ArtistPictureProvenanceStorage.saved(imported.provenance)
            val assignment = ArtistPictureAssignment(
                artistKey = key,
                normalizedArtistName = attempt.target.normalizedName,
                assetReference = reference,
                updatedAt = clock(),
                provenance = provenance
            )
            fun isCurrent(): Boolean = job.isActive && !attempt.cancelled && operation.isAuthorized &&
                manager.ticketIsValid(attempt.ticket) && replacements.isCurrent(key, generation) && folderArtwork(key) == folder
            // Past this point the outcome is decided here, whatever happens to the caller.
            return withContext(NonCancellable) {
                val written = commitMutex.withLock {
                    assignments.commit(assignment, baseline) {
                        synchronized(lock) { active === attempt && isCurrent() }
                    }
                }
                when (written) {
                    is ArtistPictureWriteResult.Written -> {
                        val assigned = ArtistPictureAssignmentOutcome.Assigned(key, reference, provenance)
                        attempt.assigned = assigned
                        // The replaced picture is app-owned and no longer assigned to anyone.
                        written.previous?.assetReference?.takeIf { it != reference }?.let { deleteAsset(key, it) }
                        assigned
                    }
                    ArtistPictureWriteResult.Refused -> notAssigned(
                        when {
                            !operation.isAuthorized || !manager.ticketIsValid(attempt.ticket) -> ArtistPictureAssignmentProblem.NOT_AUTHORIZED
                            !replacements.isCurrent(key, generation) -> ArtistPictureAssignmentProblem.REPLACED_CONCURRENTLY
                            folderArtwork(key) != folder -> ArtistPictureAssignmentProblem.EXISTING_PICTURE_CHANGED
                            else -> ArtistPictureAssignmentProblem.CANCELLED
                        }
                    )
                    is ArtistPictureWriteResult.Changed -> notAssigned(ArtistPictureAssignmentProblem.REPLACED_CONCURRENTLY)
                    ArtistPictureWriteResult.Restored -> notAssigned(ArtistPictureAssignmentProblem.BACKUP_RESTORED)
                }
            }
        } finally {
            if (attempt.assigned == null) deleteAsset(key, reference)
        }
    }

    private suspend fun deleteAsset(key: String, reference: String) {
        withContext(NonCancellable + ioDispatcher) {
            runCatching { assets.delete(key, reference) }
        }
    }

    private fun cancelledOutcome(attempt: Attempt): ArtistPictureAssignmentOutcome =
        attempt.assigned ?: notAssigned(
            if (manager.ticketIsValid(attempt.ticket)) ArtistPictureAssignmentProblem.CANCELLED else ArtistPictureAssignmentProblem.NOT_AUTHORIZED
        )

    /** Reports [attempt]'s outcome once; later reports are ignored. */
    private fun complete(attempt: Attempt, outcome: ArtistPictureAssignmentOutcome): Unit = synchronized(lock) {
        attempt.outcome.complete(attempt.assigned ?: outcome)
        if (active === attempt) active = null
    }

    private fun notAssigned(problem: ArtistPictureAssignmentProblem) = ArtistPictureAssignmentOutcome.NotAssigned(problem)

    private fun finished(problem: ArtistPictureAssignmentProblem): Deferred<ArtistPictureAssignmentOutcome> =
        CompletableDeferred<ArtistPictureAssignmentOutcome>(notAssigned(problem))
}
