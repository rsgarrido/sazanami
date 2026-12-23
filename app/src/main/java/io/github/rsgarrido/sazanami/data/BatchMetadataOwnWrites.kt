package io.github.rsgarrido.sazanami.data

/** A change this app itself made to a track's file, verified: from the state it was decided for to the one it left. */
internal class OwnAudioFileWrite(
    /** [Song.membershipKey] of the track. */
    val referenceKey: String,
    val from: AudioFileRevision,
    val to: AudioFileRevision
)

/**
 * This editor after [writes] the user made from within it, apart from its own fields. Applying a plan
 * refuses files that changed since the editor opened; files changed only by [writes] are still the
 * ones it was opened for. What the user entered, what the editor read and any other track stay as
 * they are, and a file that had changed before one of [writes], or changes after it, is refused as before.
 */
internal fun BatchMetadataEditorState.followingOwnWrites(writes: List<OwnAudioFileWrite>): BatchMetadataEditorState {
    val byTrack = writes.associateBy(OwnAudioFileWrite::referenceKey)
    var changed = false
    val followed = targets.map { target ->
        val write = byTrack[target.id.referenceKey]?.takeIf { target.id.isIn(it.from) } ?: return@map target
        changed = true
        target.copy(
            id = target.id.copy(
                // Zero means that nothing was known, which is not the write's to change.
                fileSizeBytes = if (target.id.fileSizeBytes > 0L) write.to.sizeBytes else target.id.fileSizeBytes,
                dateModifiedEpochSeconds =
                    if (target.id.dateModifiedEpochSeconds > 0L) write.to.modifiedMillis / 1_000L else target.id.dateModifiedEpochSeconds
            )
        )
    }
    return if (changed) copy(targets = followed) else this
}

/** Whether nothing this target knows about its file contradicts [revision]; the same comparison as when applying. */
private fun BatchMetadataTargetId.isIn(revision: AudioFileRevision): Boolean =
    (fileSizeBytes <= 0L || fileSizeBytes == revision.sizeBytes) &&
        (dateModifiedEpochSeconds <= 0L || dateModifiedEpochSeconds == revision.modifiedMillis / 1_000L)
