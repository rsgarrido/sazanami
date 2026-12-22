package io.github.rsgarrido.sazanami.data.backup

import io.github.rsgarrido.sazanami.data.AlbumArtworkAssetLeases
import io.github.rsgarrido.sazanami.data.AlbumArtworkAssignment
import io.github.rsgarrido.sazanami.data.AlbumArtworkIdentity
import io.github.rsgarrido.sazanami.data.AlbumArtworkSide
import io.github.rsgarrido.sazanami.data.local.AlbumArtworkAssignmentEntity
import io.github.rsgarrido.sazanami.data.toEntity
import io.github.rsgarrido.sazanami.data.visual.VisualAssetStore
import io.github.rsgarrido.sazanami.data.visualAssetOwnerType
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext

/** Album artwork files as a restore writes and releases them. */
internal interface AlbumArtworkRestoreAssets {
    fun newReference(side: AlbumArtworkSide, ownerKey: String): String

    /** Validates and publishes both variants under [reference]; throws if they cannot be. */
    fun restore(side: AlbumArtworkSide, ownerKey: String, reference: String, thumbnail: ByteArray, display: ByteArray)

    /** Deletes exactly one asset; a missing asset is not an error. */
    fun delete(side: AlbumArtworkSide, ownerKey: String, reference: String)
}

internal class VisualStoreAlbumArtworkRestoreAssets(private val store: VisualAssetStore) : AlbumArtworkRestoreAssets {
    override fun newReference(side: AlbumArtworkSide, ownerKey: String): String =
        VisualAssetStore.newReference(side.visualAssetOwnerType, ownerKey)

    override fun restore(side: AlbumArtworkSide, ownerKey: String, reference: String, thumbnail: ByteArray, display: ByteArray) {
        store.restoreVariants(side.visualAssetOwnerType, ownerKey, thumbnail, display, reference)
    }

    override fun delete(side: AlbumArtworkSide, ownerKey: String, reference: String) {
        store.delete(side.visualAssetOwnerType, ownerKey, reference)
    }
}

/** How a backup's album artwork was (or will be) restored, for the user. */
data class AlbumArtworkRestoreCounts(
    /** Sides restored for albums in the library now. */
    val restored: Int = 0,
    /**
     * Sides kept dormant: their album is not in the library now, cannot be told apart, is not
     * compatible with the album now in its folders, or the library was not known at the restore.
     */
    val dormant: Int = 0,
    /** Sides not restored because their image or album identity was missing, damaged or could not be saved. */
    val unreadable: Int = 0,
    /** Sides not restored because several entries of the backup claim the same album side. */
    val unmatched: Int = 0,
    /**
     * Sides not restored because they claim an online source but their provenance is incomplete,
     * invalid or not supported by this version; never restored as manual artwork instead.
     */
    val unreadableProvenance: Int = 0,
    /** Synthetic sides of a debug build, which this build does not restore. */
    val synthetic: Int = 0,
    /**
     * Sides already in the app that were kept because the backup is from an earlier version that
     * cannot contain album artwork.
     */
    val keptFromBeforeRestore: Int = 0
)

/**
 * A restore's album artwork, staged before its database transaction: the assets are written
 * under fresh references (each leased until the transaction's outcome is known) and [rows] are
 * the assignments the transaction writes in place of every current one.
 */
internal class StagedAlbumArtwork(
    val rows: List<AlbumArtworkAssignmentEntity>,
    val counts: AlbumArtworkRestoreCounts,
    private val imported: List<ImportedAsset>,
    private val assets: AlbumArtworkRestoreAssets,
    private val leases: AlbumArtworkAssetLeases
) {
    internal data class ImportedAsset(val side: AlbumArtworkSide, val ownerKey: String, val reference: String)

    val references: Set<String> get() = imported.mapTo(hashSetOf(), ImportedAsset::reference)

    /** After the transaction committed: the rows now protect the assets. */
    fun releaseLeases() {
        imported.forEach { leases.release(it.reference) }
    }

    /**
     * After a failed or cancelled restore: deletes exactly the assets this restore imported that
     * no stored row refers to ([storedReferences], read after the failure; null when it could not
     * be read, in which case nothing is deleted and maintenance collects them later). Never
     * touches any other asset. Not interrupted by cancellation.
     */
    suspend fun discardUncommitted(storedReferences: suspend () -> Set<String>?) {
        withContext(NonCancellable) {
            try {
                val stored = runCatching { storedReferences() }.getOrNull() ?: return@withContext
                imported.filterNot { it.reference in stored }.forEach { asset ->
                    runCatching { assets.delete(asset.side, asset.ownerKey, asset.reference) }
                }
            } finally {
                releaseLeases()
            }
        }
    }
}

internal object AlbumArtworkRestore {
    /**
     * Plans [backup]'s album artwork against [library] ([AlbumArtworkBackup.plan]) and writes the
     * assets of every side to restore. Called before the restore's database transaction. A side
     * whose image cannot be written is counted as unreadable and left out. If this is cancelled or
     * fails, every asset it wrote is deleted before the failure is rethrown.
     */
    suspend fun prepare(
        backup: AppBackup,
        library: Collection<AlbumArtworkIdentity>,
        assets: AlbumArtworkRestoreAssets,
        now: () -> Long = System::currentTimeMillis,
        leases: AlbumArtworkAssetLeases = AlbumArtworkAssetLeases,
        restoresSynthetic: Boolean = SyntheticArtworkPolicy.RESTORES_SYNTHETIC
    ): StagedAlbumArtwork {
        val payloads = backup.visualAssetPayloads
            .filter { AlbumArtworkBackup.isAlbumArtworkEntry(it.metadata) }
            .associateBy(BackupVisualAssetPayload::metadata)
        val plan = AlbumArtworkBackup.plan(backup.visualAssets, { it in payloads }, library, restoresSynthetic)
        val imported = mutableListOf<StagedAlbumArtwork.ImportedAsset>()
        val rows = mutableListOf<AlbumArtworkAssignmentEntity>()
        var unreadable = plan.rejected(AlbumArtworkBackup.Rejection.INVALID) + plan.rejected(AlbumArtworkBackup.Rejection.MISSING_IMAGE)
        var restored = 0
        var dormant = 0
        try {
            plan.decisions.forEach { decision ->
                currentCoroutineContext().ensureActive()
                val (entry, ownerKey, descriptor) = when (decision) {
                    is AlbumArtworkBackup.Decision.Apply -> Triple(decision.entry, decision.target.ownerKey, decision.target.descriptor)
                    is AlbumArtworkBackup.Decision.KeepDormant -> Triple(decision.entry, decision.entry.ownerKey, decision.entry.descriptor)
                    is AlbumArtworkBackup.Decision.Reject -> return@forEach
                }
                val payload = payloads.getValue(entry.metadata)
                val reference = assets.newReference(entry.side, ownerKey)
                leases.acquire(reference)
                val asset = StagedAlbumArtwork.ImportedAsset(entry.side, ownerKey, reference)
                // Recorded before writing: whatever a failed write leaves behind is deleted too.
                imported += asset
                val written = try {
                    assets.restore(entry.side, ownerKey, reference, payload.thumbnailBytes, payload.displayBytes)
                    true
                } catch (cancelled: CancellationException) {
                    throw cancelled
                } catch (failure: Exception) {
                    runCatching { assets.delete(entry.side, ownerKey, reference) }
                    imported -= asset
                    leases.release(reference)
                    false
                }
                if (!written) {
                    unreadable++
                    return@forEach
                }
                rows += AlbumArtworkAssignment(
                    albumKey = ownerKey,
                    side = entry.side,
                    assetReference = reference,
                    updatedAt = now(),
                    descriptor = descriptor,
                    provenance = entry.provenance
                ).toEntity()
                if (decision is AlbumArtworkBackup.Decision.Apply) restored++ else dormant++
            }
            check(rows.distinctBy { it.albumKey to it.side }.size == rows.size) { "One row per album side" }
        } catch (failure: Throwable) {
            withContext(NonCancellable) {
                imported.forEach { asset ->
                    runCatching { assets.delete(asset.side, asset.ownerKey, asset.reference) }
                    leases.release(asset.reference)
                }
            }
            throw failure
        }
        return StagedAlbumArtwork(
            rows = rows,
            counts = AlbumArtworkRestoreCounts(
                restored = restored,
                dormant = dormant,
                unreadable = unreadable,
                unmatched = plan.rejected(AlbumArtworkBackup.Rejection.CONFLICT),
                unreadableProvenance = plan.rejected(AlbumArtworkBackup.Rejection.UNREADABLE_PROVENANCE),
                synthetic = plan.rejected(AlbumArtworkBackup.Rejection.SYNTHETIC)
            ),
            imported = imported.toList(),
            assets = assets,
            leases = leases
        )
    }

    /**
     * After the restore's transaction committed: deletes the assets of [replaced] (the rows it
     * removed) that the restored rows do not use. A row of a side this version does not know is
     * left with its asset. A failed deletion leaves an unassigned asset for maintenance.
     */
    suspend fun releaseReplaced(
        replaced: List<AlbumArtworkAssignmentEntity>,
        restoredReferences: Set<String>,
        assets: AlbumArtworkRestoreAssets
    ): Int = withContext(NonCancellable) {
        var failed = 0
        replaced.forEach { row ->
            val side = AlbumArtworkSide.entries.firstOrNull { it.name == row.side } ?: return@forEach
            if (row.assetReference in restoredReferences) return@forEach
            if (runCatching { assets.delete(side, row.albumKey, row.assetReference) }.isFailure) failed++
        }
        failed
    }
}
