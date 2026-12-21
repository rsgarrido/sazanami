package io.github.rsgarrido.sazanami.data

import io.github.rsgarrido.sazanami.data.visual.VisualAssetReplacementCoordinator

/**
 * A picture the user chose from their files, from import to committed assignment, with the same
 * commit safeguards as an online picture:
 *
 * - [replacements]: a later change or removal of the artist's picture (manual or online)
 *   supersedes this one, checked inside the write transaction.
 * - The restore epoch and assignment baseline, read before the (slow) import: a backup restore
 *   that runs meanwhile replaces the library's pictures, and a pick started before it must not
 *   overwrite what it restored. Restored pictures are written outside the restore's own
 *   transaction, so the baseline also refuses a commit after the restore wrote this artist's row.
 *
 * A manual picture carries no provenance, so replacing an online picture clears its attribution
 * together with its asset. Exactly one asset is deleted afterwards: the replaced one when
 * written, otherwise the one this change imported. A restored or concurrently chosen picture
 * is never deleted here.
 */
internal object ManualArtistPictureChange {
    suspend fun apply(
        repository: ArtistPictureRepository,
        replacements: VisualAssetReplacementCoordinator,
        identity: ArtistIdentity,
        /** From [VisualAssetReplacementCoordinator.begin], taken when the user made the choice. */
        generation: Long,
        /** Imports the chosen file as a new app-owned asset and returns its reference. */
        importAsset: suspend () -> String,
        deleteAsset: suspend (reference: String) -> Unit,
        now: () -> Long = System::currentTimeMillis
    ): ArtistPictureWriteResult {
        require(identity.supportsCustomPicture) { "Unknown Artist cannot have a custom picture." }
        val baseline = repository.readForReplacement(identity.key).baseline
        val imported = importAsset()
        val written = try {
            repository.replaceIfUnchanged(
                ArtistPictureAssignment(
                    artistKey = identity.key,
                    normalizedArtistName = identity.normalizedName,
                    assetReference = imported,
                    updatedAt = now()
                ),
                baseline
            ) { replacements.isCurrent(identity.key, generation) }
        } catch (failure: Throwable) {
            deleteAsset(imported)
            throw failure
        }
        val unused = when (written) {
            is ArtistPictureWriteResult.Written -> written.previous?.assetReference?.takeIf { it != imported }
            // Superseded, changed meanwhile or restored over: only this change's own asset goes.
            ArtistPictureWriteResult.Refused,
            is ArtistPictureWriteResult.Changed,
            ArtistPictureWriteResult.Restored -> imported
        }
        unused?.let { deleteAsset(it) }
        return written
    }
}
