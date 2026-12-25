package io.github.rsgarrido.sazanami.online.metadataapplication

import io.github.rsgarrido.sazanami.data.BatchMetadataTargetId
import io.github.rsgarrido.sazanami.data.BatchTargetResolution
import io.github.rsgarrido.sazanami.data.EmbeddedLyricsWriteGuard
import io.github.rsgarrido.sazanami.data.LibraryBatchTargetResolver
import io.github.rsgarrido.sazanami.data.ReviewedTextFiles
import io.github.rsgarrido.sazanami.data.ReviewedTextWriteResult
import io.github.rsgarrido.sazanami.data.Song
import io.github.rsgarrido.sazanami.online.metadata.OnlineMetadataComparison
import io.github.rsgarrido.sazanami.online.metadata.OnlineMetadataFeatureAvailability
import io.github.rsgarrido.sazanami.online.metadata.OnlineMetadataOrigin
import io.github.rsgarrido.sazanami.online.metadata.origin

/** How writing what is selected for one music file ended. */
internal sealed interface OnlineMetadataFileWrite {
    /** Whoever asked for it ended it before the file was written, and knows why. */
    data object Ended : OnlineMetadataFileWrite

    /** The library no longer has the track as it was reviewed, or its file is another or [isMissing]. Nothing was written. */
    data class TrackChanged(val isMissing: Boolean) : OnlineMetadataFileWrite

    /** What became of the file of [song]. [result] is never [ReviewedTextWriteResult.CANCELLED]. */
    class Finished(val song: Song, val result: ReviewedTextWriteResult) : OnlineMetadataFileWrite
}

/**
 * The one way online values get into a music file, for a single song and for each file of a batch
 * alike: only values of the source this build may write, only into the track and the file they were
 * reviewed for, and only through [ReviewedTextFiles], the metadata editors' journaled commit.
 *
 * Whether the user confirmed the change, and whether that still holds, is for whoever asks for a write.
 */
internal class OnlineMetadataFileWrites(
    availability: OnlineMetadataFeatureAvailability,
    private val files: ReviewedTextFiles,
    allowsSynthetic: Boolean
) {
    /** The only source whose values may be written in this build; null when there is none. */
    private val origin: OnlineMetadataOrigin? =
        availability.sourceOrNull?.origin?.takeIf { allowsSynthetic || !it.isSynthetic }
    private val tracks = LibraryBatchTargetResolver()

    fun isAllowed(origin: OnlineMetadataOrigin): Boolean = this.origin != null && origin == this.origin

    /** Finds [target] in [library], if both the track and its file are still as they were reviewed. Looks at the file. */
    fun currentTrack(target: BatchMetadataTargetId, library: List<Song>): BatchTargetResolution = tracks.resolve(target, library)

    /**
     * Writes exactly what is selected in [comparison]. Blocking. [mayGoOn] is asked before the write,
     * while it is prepared and once more at its commit boundary, after the track was looked for again;
     * from there on, which [onCommit] is told of, the write is settled whatever happens.
     */
    fun write(
        comparison: OnlineMetadataComparison,
        /** The current library. */
        library: () -> List<Song>,
        mayGoOn: () -> Boolean,
        onCommit: () -> Unit = {}
    ): OnlineMetadataFileWrite {
        if (!mayGoOn() || !isAllowed(comparison.origin)) return OnlineMetadataFileWrite.Ended
        var change: OnlineMetadataFileWrite.TrackChanged? = null
        fun track(): Song? {
            when (val found = currentTrack(comparison.target, library())) {
                is BatchTargetResolution.Resolved -> return found.song
                is BatchTargetResolution.Missing -> change = OnlineMetadataFileWrite.TrackChanged(isMissing = true)
                is BatchTargetResolution.Mismatch -> change = OnlineMetadataFileWrite.TrackChanged(isMissing = false)
            }
            return null
        }
        val song = track() ?: return change ?: OnlineMetadataFileWrite.Ended
        val guard = object : EmbeddedLyricsWriteGuard {
            override fun isCurrent(): Boolean = mayGoOn()

            // The authorization last: nothing is asked between it and the write.
            override fun beginCommit(): Boolean {
                if (track() == null || !mayGoOn()) return false
                onCommit()
                return true
            }
        }
        val result = files.write(
            song, comparison.selected.associate { it.field to it.value }, requireNotNull(comparison.target.baseline), guard
        )
        return if (result == ReviewedTextWriteResult.CANCELLED) change ?: OnlineMetadataFileWrite.Ended
        else OnlineMetadataFileWrite.Finished(song, result)
    }
}
