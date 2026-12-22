package io.github.rsgarrido.sazanami.data

import android.net.Uri
import io.github.rsgarrido.sazanami.data.visual.ImportedVisualAsset
import io.github.rsgarrido.sazanami.data.visual.VisualAssetIdentity
import io.github.rsgarrido.sazanami.data.visual.VisualAssetOwnerType
import io.github.rsgarrido.sazanami.data.visual.VisualAssetReplacementCoordinator
import io.github.rsgarrido.sazanami.data.visual.VisualAssetStore
import java.io.File
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext

/** The visual asset namespace of each side: front and back assets never share a directory. */
val AlbumArtworkSide.visualAssetOwnerType: VisualAssetOwnerType
    get() = when (this) {
        AlbumArtworkSide.FRONT -> VisualAssetOwnerType.ALBUM_FRONT_ARTWORK
        AlbumArtworkSide.BACK -> VisualAssetOwnerType.ALBUM_BACK_ARTWORK
    }

/** The visual asset of [this] assignment, for its thumbnail and display variants. */
fun AlbumArtworkAssignment.visualAssetIdentity(): VisualAssetIdentity =
    VisualAssetIdentity(side.visualAssetOwnerType, albumKey, assetReference)

/** Album artwork files: what a change needs to name and release them. */
interface AlbumArtworkAssetStore {
    /** A new, unused reference for an asset of [albumKey]'s [side]. */
    fun newReference(albumKey: String, side: AlbumArtworkSide): String

    /** Deletes exactly one asset of one side; a missing asset is not an error. */
    fun delete(albumKey: String, side: AlbumArtworkSide, reference: String)
}

/** An [AlbumArtworkAssetStore] that can also store an image file the app already holds. */
interface AlbumArtworkFileAssetStore : AlbumArtworkAssetStore {
    /**
     * Decodes [source], which is only read, and publishes its bounded variants as [reference].
     * Fails, leaving nothing behind, if it cannot be decoded or stored. Blocking.
     */
    fun importFile(albumKey: String, side: AlbumArtworkSide, source: File, reference: String): ImportedVisualAsset
}

/**
 * Album artwork in the [VisualAssetStore]: the same bounded thumbnail and display variants as
 * every other app-managed image, and no retained original. The chosen image is only read; the
 * music files, their embedded artwork and any folder image are never modified.
 */
class VisualAlbumArtworkAssetStore(private val store: VisualAssetStore) : AlbumArtworkFileAssetStore {
    override fun newReference(albumKey: String, side: AlbumArtworkSide): String =
        VisualAssetStore.newReference(side.visualAssetOwnerType, albumKey)

    fun import(albumKey: String, side: AlbumArtworkSide, source: Uri, reference: String): ImportedVisualAsset =
        store.import(side.visualAssetOwnerType, albumKey, source, reference)

    override fun importFile(albumKey: String, side: AlbumArtworkSide, source: File, reference: String): ImportedVisualAsset =
        store.importFile(side.visualAssetOwnerType, albumKey, source, reference)

    override fun delete(albumKey: String, side: AlbumArtworkSide, reference: String) {
        store.delete(side.visualAssetOwnerType, albumKey, reference)
    }
}

/** How a change of one album side ended. A cancelled change throws instead; see [AlbumArtworkChange.replace]. */
sealed interface AlbumArtworkChangeOutcome {
    /** Committed. [replaced] was the side's previous assignment; its asset has been released. */
    data class Assigned(
        val assignment: AlbumArtworkAssignment,
        val replaced: AlbumArtworkAssignment?
    ) : AlbumArtworkChangeOutcome

    /** A later change or removal of the same side superseded this one, and stands. */
    data object Superseded : AlbumArtworkChangeOutcome

    /** Another writer changed the side since this change read it; that change stands. */
    data class ChangedConcurrently(val current: AlbumArtworkAssignment?) : AlbumArtworkChangeOutcome

    /** A backup was restored since this change read the side. */
    data object BackupRestored : AlbumArtworkChangeOutcome

    /** The caller's own commit guard refused (e.g. an authorization that is no longer valid). */
    data object Refused : AlbumArtworkChangeOutcome

    /**
     * The side's row is saved artwork of a different album ([occupant], as observed now), and this
     * change had no confirmation for exactly that row: nothing was imported or written.
     */
    data class ConfirmationRequired(val occupant: AlbumArtworkOccupant) : AlbumArtworkChangeOutcome
}

/**
 * Changes and removals of one side of an album's artwork, with the commit safeguards of artist
 * pictures:
 *
 * - Replacement generations ([AlbumArtworkReplacements], one per album side): a later change or
 *   removal of the same side supersedes this one; the other side is never affected.
 * - The side's baseline and the restore epoch are read before the (slow) import and checked in
 *   the write transaction, so a concurrent writer or a backup restore always wins.
 * - The new asset's reference is chosen before the import starts, so whatever the import leaves
 *   behind can be deleted on failure or cancellation, even if the import completed just before.
 *
 * - Saved artwork of a different album occupying the side's row (see [AlbumArtworkOccupant]) is
 *   never replaced silently: only with a confirmation of exactly that row under the same restore
 *   epoch, checked before the import and held by the baseline until the commit.
 *
 * Exactly one asset is released per change: the replaced one after a commit, otherwise the one
 * this change imported. Nothing of the other side, and no other dormant assignment, is touched.
 */
internal object AlbumArtworkChange {
    /**
     * Imports a new asset for [side] of [target] with [importAsset] (which must publish it under
     * the given reference) and assigns it.
     *
     * Returns an outcome only for a change that reached its commit boundary. Once committed, the
     * outcome is [AlbumArtworkChangeOutcome.Assigned] even if the caller was cancelled meanwhile.
     * A change cancelled before its commit throws [CancellationException] after its imported asset
     * has been deleted; any other failure is rethrown after the same cleanup.
     *
     * [generation] comes from [AlbumArtworkReplacements.coordinator]'s `begin` for this side's
     * [AlbumArtworkReplacements.key], taken when the user made the choice. [guard] is evaluated in
     * the write transaction, immediately before the write.
     *
     * [supersede] lists rows of the same side under other owner keys that apply (or would apply)
     * to [target] by rebinding, such as the row of the album before it moved: they are removed in
     * the same transaction and their assets released after the commit, so that an older dormant
     * assignment can never reappear once this one is removed. See [AlbumArtworkRepository.replaceIfUnchanged].
     *
     * [occupies] tells whether the side's current row (always [target]'s own owner key) is saved
     * artwork of a different album. Such a row is replaced only if [confirmedOccupant] names
     * exactly it, observed under the current restore epoch; otherwise the outcome is
     * [AlbumArtworkChangeOutcome.ConfirmationRequired] (or [AlbumArtworkChangeOutcome.BackupRestored]
     * when a backup was restored since the confirmation), before anything is imported. The
     * baseline read here then refuses the commit if that row changes or a backup is restored.
     *
     * [reviewedBaseline] is what the user saw when deciding, for a change that is reviewed before
     * it is confirmed. It takes the place of the baseline read here: a side that changed, or a
     * backup restored, since the review ends the change before anything is imported
     * ([AlbumArtworkChangeOutcome.ChangedConcurrently], [AlbumArtworkChangeOutcome.BackupRestored]),
     * and the commit is held to the review as well.
     */
    suspend fun replace(
        repository: AlbumArtworkRepository,
        assets: AlbumArtworkAssetStore,
        replacements: VisualAssetReplacementCoordinator,
        target: AlbumArtworkIdentity,
        side: AlbumArtworkSide,
        generation: Long,
        importAsset: suspend (reference: String) -> Unit,
        provenance: SavedAlbumArtworkProvenance? = null,
        guard: () -> Boolean = { true },
        supersede: Collection<AlbumArtworkAssignment> = emptyList(),
        occupies: (AlbumArtworkAssignment) -> Boolean = { false },
        confirmedOccupant: AlbumArtworkOccupant? = null,
        reviewedBaseline: AlbumArtworkBaseline? = null,
        now: () -> Long = System::currentTimeMillis,
        ioDispatcher: CoroutineDispatcher = Dispatchers.IO
    ): AlbumArtworkChangeOutcome {
        val albumKey = target.ownerKey
        require(reviewedBaseline == null || (reviewedBaseline.albumKey == albumKey && reviewedBaseline.side == side)) {
            "The reviewed baseline belongs to another album side"
        }
        val replacementKey = AlbumArtworkReplacements.key(albumKey, side)
        val job = currentCoroutineContext()[Job]
        val state = repository.readForReplacement(albumKey, side)
        val baseline = reviewedBaseline ?: state.baseline
        if (state.baseline.restoreEpoch != baseline.restoreEpoch) return AlbumArtworkChangeOutcome.BackupRestored
        if (state.baseline != baseline) return AlbumArtworkChangeOutcome.ChangedConcurrently(state.current)
        state.current?.takeIf(occupies)?.let { occupying ->
            val observed = AlbumArtworkOccupant.of(occupying, baseline.restoreEpoch)
            when {
                confirmedOccupant == null -> return AlbumArtworkChangeOutcome.ConfirmationRequired(observed)
                // Given before a restore: whatever it saw may no longer be what is there.
                confirmedOccupant.restoreEpoch != baseline.restoreEpoch -> return AlbumArtworkChangeOutcome.BackupRestored
                // Another row took its place since: that one was never confirmed.
                !confirmedOccupant.isExactly(occupying) -> return AlbumArtworkChangeOutcome.ConfirmationRequired(observed)
            }
        }
        val reference = assets.newReference(albumKey, side)
        // Cleanup deletes this reference: it must never name the asset currently assigned.
        check(reference != baseline.assetReference) { "The new asset reference is already assigned" }
        var committed: AlbumArtworkChangeOutcome.Assigned? = null
        // Until it is committed (and its row protects it) or deleted, orphan maintenance skips it.
        AlbumArtworkAssetLeases.acquire(reference)
        try {
            importAsset(reference)
            currentCoroutineContext().ensureActive()
            val assignment = AlbumArtworkAssignment(
                albumKey = albumKey,
                side = side,
                assetReference = reference,
                updatedAt = now(),
                descriptor = target.descriptor,
                provenance = provenance
            )
            // Past this point the outcome is decided here, whatever happens to the caller.
            val outcome = withContext(NonCancellable) {
                val written = repository.replaceIfUnchanged(assignment, baseline, guard = {
                    job?.isActive != false && replacements.isCurrent(replacementKey, generation) && guard()
                }, supersede = supersede)
                when (written) {
                    is AlbumArtworkWriteResult.Written -> {
                        val assigned = AlbumArtworkChangeOutcome.Assigned(assignment, written.previous)
                        committed = assigned
                        // Only after the commit: the replaced asset of this side is no longer assigned.
                        written.previous?.assetReference?.takeIf { it != reference }?.let { previous ->
                            deleteQuietly(assets, albumKey, side, previous, ioDispatcher)
                        }
                        written.superseded.forEach { row ->
                            deleteQuietly(assets, row.albumKey, row.side, row.assetReference, ioDispatcher)
                        }
                        assigned
                    }
                    AlbumArtworkWriteResult.Refused -> when {
                        job?.isActive == false -> null
                        !replacements.isCurrent(replacementKey, generation) -> AlbumArtworkChangeOutcome.Superseded
                        else -> AlbumArtworkChangeOutcome.Refused
                    }
                    is AlbumArtworkWriteResult.Changed -> AlbumArtworkChangeOutcome.ChangedConcurrently(written.current)
                    AlbumArtworkWriteResult.Restored -> AlbumArtworkChangeOutcome.BackupRestored
                }
            }
            return outcome ?: throw CancellationException("The album artwork change was cancelled before its commit")
        } finally {
            try {
                if (committed == null) deleteQuietly(assets, albumKey, side, reference, ioDispatcher)
            } finally {
                AlbumArtworkAssetLeases.release(reference)
            }
        }
    }

    /**
     * Removes [side] of [albumKey] and then exactly the asset that was removed, even if another
     * writer replaced it meanwhile. Supersedes any change of the same side still in progress; the
     * other side is untouched. Not interrupted by cancellation once started. Returns what was
     * removed, or null if the side had no assignment.
     */
    suspend fun remove(
        repository: AlbumArtworkRepository,
        assets: AlbumArtworkAssetStore,
        replacements: VisualAssetReplacementCoordinator,
        albumKey: String,
        side: AlbumArtworkSide,
        ioDispatcher: CoroutineDispatcher = Dispatchers.IO
    ): AlbumArtworkAssignment? {
        replacements.invalidate(AlbumArtworkReplacements.key(albumKey, side))
        return withContext(NonCancellable) {
            val removed = repository.remove(albumKey, side)
            removed?.let { deleteQuietly(assets, albumKey, side, it.assetReference, ioDispatcher) }
            removed
        }
    }

    /**
     * Removes the app-managed artwork that applies to [side] of the library album [albumKey]: its
     * own row and every row of [supersede] (rows of moved albums bound to exactly this album, see
     * [AlbumArtworkRepository.removeApplied]), then exactly the assets of the rows removed.
     * Supersedes any change of the same side still in progress; the other side and every
     * unrelated or ambiguous row are untouched. Not interrupted by cancellation once started.
     */
    suspend fun removeApplied(
        repository: AlbumArtworkRepository,
        assets: AlbumArtworkAssetStore,
        replacements: VisualAssetReplacementCoordinator,
        albumKey: String,
        side: AlbumArtworkSide,
        supersede: Collection<AlbumArtworkAssignment>,
        restoreEpoch: String,
        // Before [guard], so existing callers keep passing the guard as a trailing lambda.
        ownApplies: (AlbumArtworkAssignment) -> Boolean = { true },
        guard: () -> Boolean = { true },
        ioDispatcher: CoroutineDispatcher = Dispatchers.IO
    ): AlbumArtworkRemovalResult {
        replacements.invalidate(AlbumArtworkReplacements.key(albumKey, side))
        return withContext(NonCancellable) {
            val result = repository.removeApplied(albumKey, side, supersede, restoreEpoch, ownApplies, guard)
            if (result is AlbumArtworkRemovalResult.Removed) {
                result.removed.forEach { row ->
                    deleteQuietly(assets, row.albumKey, row.side, row.assetReference, ioDispatcher)
                }
            }
            result
        }
    }

    /**
     * Deletes one asset without letting a failure or cancellation change the outcome; an asset
     * left behind by a failed deletion is unassigned and can be collected by later maintenance.
     */
    private suspend fun deleteQuietly(
        assets: AlbumArtworkAssetStore,
        albumKey: String,
        side: AlbumArtworkSide,
        reference: String,
        ioDispatcher: CoroutineDispatcher
    ) {
        withContext(NonCancellable) {
            withContext(ioDispatcher) {
                runCatching { assets.delete(albumKey, side, reference) }
            }
        }
    }
}
