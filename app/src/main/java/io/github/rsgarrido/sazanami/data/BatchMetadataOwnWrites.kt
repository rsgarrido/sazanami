package io.github.rsgarrido.sazanami.data

/** A change this app itself made to a track's file, verified: from the state it was decided for to the one it left. */
internal class OwnAudioFileWrite(
    /** [Song.membershipKey] of the track. */
    val referenceKey: String,
    /** The file as it was reviewed for that change. */
    val from: AudioFileBaseline,
    /** As reported by the completed write itself ([JournaledFileCommit.commit]), never read again afterwards. */
    val to: AudioFileBaseline
)

/**
 * This editor after [writes] the user made from within it, apart from its own fields. Applying a plan
 * refuses files that changed since the editor read them; files changed only by [writes] are still the
 * ones it read. What the user entered, what the editor read and any other track stay as they are, and
 * a file that had changed before one of [writes], or changes after it, is refused as before.
 */
internal fun BatchMetadataEditorState.followingOwnWrites(writes: List<OwnAudioFileWrite>): BatchMetadataEditorState {
    val byTrack = writes.associateBy(OwnAudioFileWrite::referenceKey)
    var changed = false
    val followed = targets.map { target ->
        val write = byTrack[target.id.referenceKey]
            ?.takeIf { write -> target.id.baseline?.agreesWith(write.from) == true }
            ?: return@map target
        changed = true
        target.copy(id = target.id.settledAs(write.to))
    }
    return if (changed) copy(targets = followed) else this
}
