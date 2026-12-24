package io.github.rsgarrido.sazanami.artworkembedding

import io.github.rsgarrido.sazanami.data.AlbumArtworkIdentity
import io.github.rsgarrido.sazanami.data.AlbumArtworkSide
import io.github.rsgarrido.sazanami.data.AudioFileBaseline
import io.github.rsgarrido.sazanami.data.FrontArtworkEmbedResult
import io.github.rsgarrido.sazanami.data.FrontArtworkImageData
import io.github.rsgarrido.sazanami.data.OwnAudioFileWrite
import io.github.rsgarrido.sazanami.data.Song
import io.github.rsgarrido.sazanami.data.membershipKey
import kotlinx.coroutines.Job

// Embedding one image in the music files of one album, wherever the image comes from: the user's
// device or an online search. Nothing here knows, or depends on, online access.

/**
 * The image a review is about, held by whoever obtained it. It decides whether the image may (still)
 * be used, and hands over its verified bytes once; everything about the files is [AlbumArtworkEmbedder]'s.
 */
internal interface AlbumArtworkEmbeddingSource {
    val mediaType: String
    val width: Int
    val height: Int

    /** Made-up test artwork, which has to be accepted as such. */
    val isSynthetic: Boolean

    /** Whether using the image is (still) allowed. Quick, thread-safe, and false for good once it is. */
    val isAuthorized: Boolean

    /** Whether the image is still held. */
    val isAvailable: Boolean

    /** Whether the image is known to show [side], as reported by its source or chosen by the user. */
    fun isReportedAs(side: AlbumArtworkSide): Boolean

    /**
     * Runs [work], passing it whether it is still allowed; blocking parts are moved off the calling
     * thread by [work] itself. Work of an ending [owner] is asked to stop, never abandoned.
     */
    fun start(owner: Job?, work: suspend (isAuthorized: () -> Boolean) -> Unit): AlbumArtworkEmbeddingRun

    /** Uses the image up: exactly the bytes that were verified and shown, or why there are none. Blocking. */
    fun claim(): AlbumArtworkEmbeddingClaim
}

/** Work started for one confirmed embedding. */
internal interface AlbumArtworkEmbeddingRun {
    fun cancel()

    /** Why the work did not complete, or null when it did. Returns only once it no longer runs. */
    suspend fun await(): AlbumArtworkEmbeddingProblem?
}

internal sealed interface AlbumArtworkEmbeddingClaim {
    class Claimed(val artwork: FrontArtworkImageData) : AlbumArtworkEmbeddingClaim
    class Refused(val problem: AlbumArtworkEmbeddingProblem) : AlbumArtworkEmbeddingClaim
}

/** Something about changing the chosen music files that the user must explicitly accept first. */
internal enum class AlbumArtworkEmbeddingAcknowledgement {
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
internal enum class AlbumArtworkTrackObstacle {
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
internal class AlbumArtworkEmbeddingTrack internal constructor(
    val song: Song,
    /** The file when reviewed; null when the track cannot be chosen. */
    internal val baseline: AudioFileBaseline?,
    val hasFrontCover: Boolean,
    val obstacle: AlbumArtworkTrackObstacle?,
    /** Known only when reviewed for a back cover. */
    val hasBackCover: Boolean = false
) {
    val key: String = song.membershipKey()

    /** The file's extension, for display. */
    val format: String get() = song.filePath.substringAfterLast('.', "").uppercase(java.util.Locale.ROOT)

    val canBeChosen: Boolean get() = obstacle == null && baseline != null

    /** Whether [current] is the same library track, in the same file. */
    internal fun isStill(current: Song): Boolean = current.membershipKey() == key &&
        current.filePath == song.filePath && current.uri.toString() == song.uri.toString()
}

/**
 * One proposed change to an album's music files, as the user is asked to decide on it: this image
 * as the embedded front or back cover ([side]) of whichever of these tracks the user chooses.
 * Nothing in it can be changed, and it is what [AlbumArtworkEmbedder.confirm] takes.
 */
internal class AlbumArtworkEmbeddingReview internal constructor(
    /** The library album as it was when reviewed. */
    val album: AlbumArtworkIdentity,
    /** What the image becomes in the files, whatever it is reported to show. */
    val side: AlbumArtworkSide,
    val source: AlbumArtworkEmbeddingSource,
    /** Every track the album had, in album order. */
    val tracks: List<AlbumArtworkEmbeddingTrack>
) {
    val isSynthetic: Boolean get() = source.isSynthetic

    /** The tracks whose files can be changed. */
    val choosable: Set<String> = tracks.filter { it.canBeChosen }.mapTo(LinkedHashSet()) { it.key }

    /** What has to be accepted for changing the files of [chosen] tracks. */
    fun required(chosen: Set<String>): Set<AlbumArtworkEmbeddingAcknowledgement> = buildSet {
        if (replacing(chosen) > 0) {
            add(
                when (side) {
                    AlbumArtworkSide.FRONT -> AlbumArtworkEmbeddingAcknowledgement.REPLACES_EMBEDDED_FRONT
                    AlbumArtworkSide.BACK -> AlbumArtworkEmbeddingAcknowledgement.REPLACES_EMBEDDED_BACK
                }
            )
        }
        if (!source.isReportedAs(side)) add(AlbumArtworkEmbeddingAcknowledgement.SIDE_NOT_REPORTED)
        if (isSynthetic) add(AlbumArtworkEmbeddingAcknowledgement.SYNTHETIC_BECOMES_PART_OF_FILES)
    }

    /** How many of the [chosen] tracks have an embedded cover for [side], which would be replaced. */
    fun replacing(chosen: Set<String>): Int = tracks.count { track ->
        track.key in chosen && when (side) {
            AlbumArtworkSide.FRONT -> track.hasFrontCover
            AlbumArtworkSide.BACK -> track.hasBackCover
        }
    }

    override fun toString(): String = "AlbumArtworkEmbeddingReview($side, ${choosable.size} of ${tracks.size} tracks)"
}

/** Why nothing was embedded, or why the remaining tracks were not processed. */
internal enum class AlbumArtworkEmbeddingProblem {
    /** This build does not embed images from this source. Synthetic images: debug builds only. */
    SOURCE_NOT_AVAILABLE,

    /** For an online image: online album artwork is not, or no longer, authorized. */
    NOT_AUTHORIZED,

    /** For an online image: the preview has expired, was replaced or deleted, or was already used. */
    PREVIEW_UNAVAILABLE,

    /** For an online image: the preview's file is no longer the image that was verified. */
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

internal sealed class AlbumArtworkEmbeddingReviewOutcome {
    /** No file has been changed: the user decides next. */
    class Ready internal constructor(val review: AlbumArtworkEmbeddingReview) : AlbumArtworkEmbeddingReviewOutcome() {
        override fun toString(): String = "Ready($review)"
    }

    class NotReviewed internal constructor(val problem: AlbumArtworkEmbeddingProblem) : AlbumArtworkEmbeddingReviewOutcome() {
        override fun toString(): String = "NotReviewed($problem)"
    }
}

/** What became of one chosen track; [FrontArtworkEmbedResult.CANCELLED] also when it was never started. */
internal class AlbumArtworkTrackResult internal constructor(
    val track: AlbumArtworkEmbeddingTrack,
    val result: FrontArtworkEmbedResult,
    /** The file as this embedding itself wrote and verified it; null whenever it did not. */
    val leftAs: AudioFileBaseline? = null
) {
    override fun toString(): String = result.name
}

/** The files that were written, each from its reviewed state to the one the write left and verified. */
internal fun List<AlbumArtworkTrackResult>.ownWrites(): List<OwnAudioFileWrite> = mapNotNull { result ->
    val from = result.track.baseline ?: return@mapNotNull null
    result.leftAs?.let { OwnAudioFileWrite(result.track.key, from, it) }
}

internal sealed class AlbumArtworkEmbeddingOutcome {
    /**
     * At least one track was processed. Each file stands on its own: those already written stay
     * written, whatever became of the others.
     */
    class Finished internal constructor(
        /** One for every chosen track, in album order. */
        val results: List<AlbumArtworkTrackResult>,
        /** Why the remaining tracks were not processed; null when all were. */
        val endedBy: AlbumArtworkEmbeddingProblem?,
        /** The library read the changed files again; false when that is still to happen. */
        val libraryRefreshed: Boolean
    ) : AlbumArtworkEmbeddingOutcome() {
        fun count(result: FrontArtworkEmbedResult): Int = results.count { it.result == result }

        override fun toString(): String = "Finished($results, endedBy=$endedBy)"
    }

    /** Nothing was started: [missing] still has to be accepted. The review can still be confirmed. */
    class AcknowledgementRequired internal constructor(
        val missing: Set<AlbumArtworkEmbeddingAcknowledgement>
    ) : AlbumArtworkEmbeddingOutcome() {
        override fun toString(): String = "AcknowledgementRequired($missing)"
    }

    /** No music file was changed. */
    class NotEmbedded internal constructor(val problem: AlbumArtworkEmbeddingProblem) : AlbumArtworkEmbeddingOutcome() {
        override fun toString(): String = "NotEmbedded($problem)"
    }
}

/** The files a finished embedding changed or left for recovery. */
internal class AlbumArtworkFileChanges(
    /** Written, or restored after a failed write: verified, and to be read again by the library. */
    val settled: List<Song>,
    /** At least one file has an unresolved write, which is offered for recovery. */
    val needsRecovery: Boolean,
    /** What an editor this was started from needs to recognize the files it wrote; see [followingOwnWrites]. */
    val ownWrites: List<OwnAudioFileWrite> = emptyList()
)
