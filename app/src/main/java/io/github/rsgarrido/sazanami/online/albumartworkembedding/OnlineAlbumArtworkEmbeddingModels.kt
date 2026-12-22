package io.github.rsgarrido.sazanami.online.albumartworkembedding

import io.github.rsgarrido.sazanami.data.AlbumArtworkIdentity
import io.github.rsgarrido.sazanami.data.AlbumArtworkSide
import io.github.rsgarrido.sazanami.data.AudioFileRevision
import io.github.rsgarrido.sazanami.data.FrontArtworkEmbedResult
import io.github.rsgarrido.sazanami.data.Song
import io.github.rsgarrido.sazanami.data.membershipKey
import io.github.rsgarrido.sazanami.online.OnlineAuthorizationTicket
import io.github.rsgarrido.sazanami.online.albumartwork.OnlineAlbumArtworkPreview
import io.github.rsgarrido.sazanami.online.albumartworkassignment.isReportedAs

/** Something about changing the chosen music files that the user must explicitly accept first. */
internal enum class OnlineAlbumArtworkEmbeddingAcknowledgement {
    /** At least one chosen file has an embedded front cover, which is replaced. */
    REPLACES_EMBEDDED_FRONT,

    /** At least one chosen file has a typed embedded back cover, which is replaced. */
    REPLACES_EMBEDDED_BACK,

    /** The image is not reported to show the side it is embedded as (or nothing is reported). */
    SIDE_NOT_REPORTED,

    /** Made-up test artwork becomes part of the files, where nothing identifies it as such afterwards. */
    SYNTHETIC_BECOMES_PART_OF_FILES
}

/** Why a track of the album cannot be chosen. Its file is not touched. */
internal enum class OnlineAlbumArtworkTrackObstacle {
    UNSUPPORTED_FORMAT,
    MISSING,
    UNREADABLE,
    RECOVERY_PENDING,

    /** For a back cover: without a usable embedded front cover, it could be shown as the front. */
    NO_FRONT_COVER,

    /** An embedded picture cannot be read; or, for a back cover, the front cover is not told apart from others. */
    AMBIGUOUS_FRONT_COVER
}

/** One track of the reviewed album, with its file exactly as it was then. */
internal class OnlineAlbumArtworkEmbeddingTrack internal constructor(
    val song: Song,
    /** The file's state when reviewed; null when the track cannot be chosen. */
    internal val revision: AudioFileRevision?,
    val hasFrontCover: Boolean,
    val obstacle: OnlineAlbumArtworkTrackObstacle?,
    /** Known only when reviewed for a back cover. */
    val hasBackCover: Boolean = false
) {
    val key: String = song.membershipKey()

    /** The file's extension, for display. */
    val format: String get() = song.filePath.substringAfterLast('.', "").uppercase(java.util.Locale.ROOT)

    val canBeChosen: Boolean get() = obstacle == null && revision != null

    /** Whether [current] is the same library track, in the same file. */
    internal fun isStill(current: Song): Boolean = current.membershipKey() == key &&
        current.filePath == song.filePath && current.uri.toString() == song.uri.toString()
}

/**
 * One proposed change to an album's music files, as the user is asked to decide on it: this image
 * as the embedded front or back cover ([side]) of whichever of these tracks the user chooses.
 * Nothing in it can be changed, and it is what [OnlineAlbumArtworkEmbedder.confirm] takes.
 */
internal class OnlineAlbumArtworkEmbeddingReview internal constructor(
    /** The library album as it was when reviewed. */
    val album: AlbumArtworkIdentity,
    /** What the image becomes in the files, whatever it is reported to show. */
    val side: AlbumArtworkSide,
    val preview: OnlineAlbumArtworkPreview,
    /** Every track the album had, in album order. */
    val tracks: List<OnlineAlbumArtworkEmbeddingTrack>
) {
    val isSynthetic: Boolean get() = preview.origin.isSynthetic

    /** The tracks whose files can be changed. */
    val choosable: Set<String> = tracks.filter { it.canBeChosen }.mapTo(LinkedHashSet()) { it.key }

    internal val ticket: OnlineAuthorizationTicket get() = preview.ticket

    /** What has to be accepted for changing the files of [chosen] tracks. */
    fun required(chosen: Set<String>): Set<OnlineAlbumArtworkEmbeddingAcknowledgement> = buildSet {
        if (replacing(chosen) > 0) {
            add(
                when (side) {
                    AlbumArtworkSide.FRONT -> OnlineAlbumArtworkEmbeddingAcknowledgement.REPLACES_EMBEDDED_FRONT
                    AlbumArtworkSide.BACK -> OnlineAlbumArtworkEmbeddingAcknowledgement.REPLACES_EMBEDDED_BACK
                }
            )
        }
        if (!preview.candidate.isReportedAs(side)) add(OnlineAlbumArtworkEmbeddingAcknowledgement.SIDE_NOT_REPORTED)
        if (isSynthetic) add(OnlineAlbumArtworkEmbeddingAcknowledgement.SYNTHETIC_BECOMES_PART_OF_FILES)
    }

    /** How many of the [chosen] tracks have an embedded cover for [side], which would be replaced. */
    fun replacing(chosen: Set<String>): Int = tracks.count { track ->
        track.key in chosen && when (side) {
            AlbumArtworkSide.FRONT -> track.hasFrontCover
            AlbumArtworkSide.BACK -> track.hasBackCover
        }
    }

    override fun toString(): String = "OnlineAlbumArtworkEmbeddingReview($preview, ${choosable.size} of ${tracks.size} tracks)"
}

/** Why nothing was embedded, or why the remaining tracks were not processed. */
internal enum class OnlineAlbumArtworkEmbeddingProblem {
    /** This build does not embed images from this source. Synthetic images: debug builds only. */
    SOURCE_NOT_AVAILABLE,

    /** Online album artwork is not, or no longer, authorized. */
    NOT_AUTHORIZED,

    /** The preview has expired, was replaced or deleted, or was already used. */
    PREVIEW_UNAVAILABLE,

    /** The preview's file is no longer the image that was verified. */
    PREVIEW_ALTERED,

    /** Only JPEG and PNG images are embedded; none is ever converted. */
    IMAGE_FORMAT_UNSUPPORTED,

    /** The album no longer has exactly the reviewed tracks. */
    ALBUM_CHANGED,

    /** No track that can be changed was chosen. */
    NO_TRACKS_CHOSEN,

    /** The system's request for write access to the files was declined, or could not be made. */
    ACCESS_DENIED,

    /** Not the current review: superseded, dismissed, cleared or already used. */
    STALE_REVIEW,

    /** Files are still being changed; that was not interrupted. */
    IN_PROGRESS,
    CANCELLED,

    /** Something unexpected went wrong locally. */
    FAILED
}

internal sealed class OnlineAlbumArtworkEmbeddingReviewOutcome {
    /** No file has been changed: the user decides next. */
    class Ready internal constructor(val review: OnlineAlbumArtworkEmbeddingReview) : OnlineAlbumArtworkEmbeddingReviewOutcome() {
        override fun toString(): String = "Ready($review)"
    }

    class NotReviewed internal constructor(val problem: OnlineAlbumArtworkEmbeddingProblem) :
        OnlineAlbumArtworkEmbeddingReviewOutcome() {
        override fun toString(): String = "NotReviewed($problem)"
    }
}

/** What became of one chosen track; [FrontArtworkEmbedResult.CANCELLED] also when it was never started. */
internal class OnlineAlbumArtworkTrackResult internal constructor(
    val track: OnlineAlbumArtworkEmbeddingTrack,
    val result: FrontArtworkEmbedResult
) {
    override fun toString(): String = result.name
}

internal sealed class OnlineAlbumArtworkEmbeddingOutcome {
    /**
     * At least one track was processed. Each file stands on its own: those already written stay
     * written, whatever became of the others.
     */
    class Finished internal constructor(
        /** One for every chosen track, in album order. */
        val results: List<OnlineAlbumArtworkTrackResult>,
        /** Why the remaining tracks were not processed; null when all were. */
        val endedBy: OnlineAlbumArtworkEmbeddingProblem?,
        /** The library read the changed files again; false when that is still to happen. */
        val libraryRefreshed: Boolean
    ) : OnlineAlbumArtworkEmbeddingOutcome() {
        fun count(result: FrontArtworkEmbedResult): Int = results.count { it.result == result }

        override fun toString(): String = "Finished($results, endedBy=$endedBy)"
    }

    /** Nothing was started: [missing] still has to be accepted. The review can still be confirmed. */
    class AcknowledgementRequired internal constructor(
        val missing: Set<OnlineAlbumArtworkEmbeddingAcknowledgement>
    ) : OnlineAlbumArtworkEmbeddingOutcome() {
        override fun toString(): String = "AcknowledgementRequired($missing)"
    }

    /** No music file was changed. */
    class NotEmbedded internal constructor(val problem: OnlineAlbumArtworkEmbeddingProblem) : OnlineAlbumArtworkEmbeddingOutcome() {
        override fun toString(): String = "NotEmbedded($problem)"
    }
}

/** The files a finished embedding changed or left for recovery. */
internal class OnlineAlbumArtworkFileChanges(
    /** Written, or restored after a failed write: verified, and to be read again by the library. */
    val settled: List<Song>,
    /** At least one file has an unresolved write, which is offered for recovery. */
    val needsRecovery: Boolean
)
