package io.github.rsgarrido.sazanami.online.metadataapplication

import io.github.rsgarrido.sazanami.data.AudioFileBaseline
import io.github.rsgarrido.sazanami.data.BatchMetadataTargetId
import io.github.rsgarrido.sazanami.data.ReviewedTextWriteResult
import io.github.rsgarrido.sazanami.data.Song
import io.github.rsgarrido.sazanami.online.OnlineAuthorizationTicket
import io.github.rsgarrido.sazanami.online.metadata.OnlineMetadataComparison
import io.github.rsgarrido.sazanami.online.metadata.OnlineMetadataOrigin
import io.github.rsgarrido.sazanami.online.metadata.OnlineMetadataProposal

/** What the user has to accept on its own, besides confirming the changes. */
internal enum class OnlineMetadataAcknowledgement {
    /** The library may list the track in another album or under another artist than the rest of its album. */
    REGROUPS_TRACK,

    /** At least one change removes several values the file holds. */
    REPLACES_SEVERAL_VALUES,

    /**
     * The values are fictional test data, they are written into the actual music file, and this app
     * cannot reliably identify or remove them there afterwards. Debug builds only.
     */
    WRITES_SYNTHETIC_DATA
}

/**
 * The exact changes the user is asked to confirm for one music file: the [comparison] as it was when
 * they asked for them, with what was selected in it then. Selecting anything else makes another
 * comparison, and this review is then no longer current. Immutable, held in memory only, and used up
 * by being confirmed.
 */
internal class OnlineMetadataApplicationReview(
    val comparison: OnlineMetadataComparison,
    /** The library's track as it was found for the review. */
    val song: Song,
    /** The authorization the compared results came under. Another one does not renew the review. */
    val ticket: OnlineAuthorizationTicket
) {
    val target: BatchMetadataTargetId get() = comparison.target
    val origin: OnlineMetadataOrigin get() = comparison.origin

    /** The file that was read for the comparison. No other one is written. */
    val baseline: AudioFileBaseline = requireNotNull(target.baseline)

    /** One for each selected field, with what the file holds there and what would stay beside it. */
    val changes: List<OnlineMetadataProposal> = comparison.selected

    val required: Set<OnlineMetadataAcknowledgement> = buildSet {
        if (comparison.regroupingChanges.isNotEmpty() || comparison.artistChanges.isNotEmpty()) {
            add(OnlineMetadataAcknowledgement.REGROUPS_TRACK)
        }
        if (changes.any { it.replacesSeveralValues }) add(OnlineMetadataAcknowledgement.REPLACES_SEVERAL_VALUES)
        if (origin.isSynthetic) add(OnlineMetadataAcknowledgement.WRITES_SYNTHETIC_DATA)
    }

    /** Never includes a value. */
    override fun toString(): String = "OnlineMetadataApplicationReview(${changes.size} changes)"
}

/** Why nothing was reviewed, or nothing was written. */
internal enum class OnlineMetadataApplicationProblem {
    /** Online metadata was turned off since the results were found. Turning it on again does not bring them back. */
    NOT_AUTHORIZED,

    /** This build does not write values of this source into music files. */
    SOURCE_NOT_AVAILABLE,

    /** The selection, the result or the session changed since, or the review was used already. */
    STALE_REVIEW,
    NOTHING_SELECTED,

    /** The library no longer has the track as it was reviewed, or its file was replaced or changed. */
    TRACK_CHANGED,

    /** A confirmed change is still under way. */
    IN_PROGRESS,

    /** The user did not let the app change the file. */
    PERMISSION_DECLINED,

    /** The system could not be asked for access to the file. */
    PERMISSION_REQUEST_FAILED,
    CANCELLED,
    FAILED
}

internal sealed interface OnlineMetadataReviewOutcome {
    class Ready(val review: OnlineMetadataApplicationReview) : OnlineMetadataReviewOutcome

    data class NotReviewed(val problem: OnlineMetadataApplicationProblem) : OnlineMetadataReviewOutcome
}

internal sealed interface OnlineMetadataApplicationOutcome {
    /** Nothing was started, and the review is still open. */
    data class AcknowledgementRequired(val missing: Set<OnlineMetadataAcknowledgement>) : OnlineMetadataApplicationOutcome

    /** The music file was not touched. */
    data class NotApplied(val problem: OnlineMetadataApplicationProblem) : OnlineMetadataApplicationOutcome

    /**
     * What became of the file, also when the change was cancelled or online access turned off
     * meanwhile: a write past its commit boundary is always settled. [result] is never
     * [ReviewedTextWriteResult.CANCELLED].
     */
    data class Finished(
        val result: ReviewedTextWriteResult,
        /** False if the library could not be brought in line with a changed file yet. */
        val libraryRefreshed: Boolean
    ) : OnlineMetadataApplicationOutcome
}

/** The file a confirmed change needs write access to; [id] identifies the request for its answer. */
internal class OnlineMetadataFileAccess(val id: Long, val song: Song)

/** Where the one confirmed change is. A review that still waits for its confirmation is not part of it. */
internal sealed interface OnlineMetadataApplicationState {
    data object Idle : OnlineMetadataApplicationState

    /** Confirmed; the system is, or is about to be, asked for access to the file. Nothing is written. */
    class AwaitingAccess(val access: OnlineMetadataFileAccess) : OnlineMetadataApplicationState

    /** When [stopping], a write past its commit boundary is still settled first. */
    data class Applying(val stopping: Boolean = false) : OnlineMetadataApplicationState

    /** Stays until [OnlineMetadataApplier.dismissOutcome] or the next confirmation. */
    class Ended(val outcome: OnlineMetadataApplicationOutcome) : OnlineMetadataApplicationState
}
