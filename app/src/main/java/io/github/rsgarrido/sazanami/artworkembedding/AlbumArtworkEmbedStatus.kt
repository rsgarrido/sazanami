package io.github.rsgarrido.sazanami.artworkembedding

import io.github.rsgarrido.sazanami.data.Song

/** The user's decision to embed an image in an album's music files. Separate from saving it in the app. */
internal sealed class AlbumArtworkEmbedStatus {
    data object Idle : AlbumArtworkEmbedStatus()

    /** Reading the album's files. */
    data object Reviewing : AlbumArtworkEmbedStatus()

    /** Asking which tracks of exactly [review] to change. What was [accepted] counts for this review only. */
    class Confirming(
        val review: AlbumArtworkEmbeddingReview,
        /** The keys of the chosen tracks. */
        val chosen: Set<String>,
        val accepted: Set<AlbumArtworkEmbeddingAcknowledgement> = emptySet()
    ) : AlbumArtworkEmbedStatus() {
        val required: Set<AlbumArtworkEmbeddingAcknowledgement> = review.required(chosen)
        val canConfirm: Boolean get() = chosen.isNotEmpty() && accepted.containsAll(required)

        /**
         * The same decision with other tracks [chosen]. Accepting that their covers are replaced
         * was about the earlier choice, so it is asked for again when the choice grows.
         */
        fun choosing(chosen: Set<String>): Confirming {
            val valid = chosen intersect review.choosable
            val kept = if (review.replacing(valid - this.chosen) > 0) {
                accepted - setOf(
                    AlbumArtworkEmbeddingAcknowledgement.REPLACES_EMBEDDED_FRONT,
                    AlbumArtworkEmbeddingAcknowledgement.REPLACES_EMBEDDED_BACK
                )
            } else {
                accepted
            }
            return Confirming(review, valid, kept)
        }

        /** The same decision with [acknowledgement] [accepted], or no longer. */
        fun accepting(acknowledgement: AlbumArtworkEmbeddingAcknowledgement, accepted: Boolean): Confirming = Confirming(
            review, chosen, if (accepted) this.accepted + acknowledgement else this.accepted - acknowledgement
        )

        /** Confirmed, once [canConfirm]: the chosen files, and no others, are asked for as request [id]. */
        fun awaitingAccess(id: Long): AwaitingAccess =
            AwaitingAccess(AlbumArtworkFileAccess(id, review.tracks.filter { it.key in chosen }.map { it.song }), this)
    }

    /** Confirmed; Android is asking the user to let the app change these files. Nothing is written yet. */
    class AwaitingAccess internal constructor(
        val access: AlbumArtworkFileAccess,
        internal val confirmed: Confirming
    ) : AlbumArtworkEmbedStatus()

    /** Files are being changed one by one. When [stopping], the current one is still settled first. */
    data class Embedding(val done: Int, val total: Int, val stopping: Boolean = false) : AlbumArtworkEmbedStatus()

    /** At least one file was processed; each has its own result. */
    class Finished(val outcome: AlbumArtworkEmbeddingOutcome.Finished) : AlbumArtworkEmbedStatus()

    /** No music file was changed. */
    data class NotEmbedded(val problem: AlbumArtworkEmbeddingProblem) : AlbumArtworkEmbedStatus()

    companion object {
        /** How an embedding that was [confirmed] ended; asked again when something was still to be accepted. */
        fun of(outcome: AlbumArtworkEmbeddingOutcome, confirmed: Confirming): AlbumArtworkEmbedStatus = when (outcome) {
            is AlbumArtworkEmbeddingOutcome.Finished -> Finished(outcome)
            is AlbumArtworkEmbeddingOutcome.AcknowledgementRequired -> confirmed
            is AlbumArtworkEmbeddingOutcome.NotEmbedded -> NotEmbedded(outcome.problem)
        }

        /** How a review is presented. Every file that can be changed is suggested; the user decides which are. */
        fun of(outcome: AlbumArtworkEmbeddingReviewOutcome): AlbumArtworkEmbedStatus = when (outcome) {
            is AlbumArtworkEmbeddingReviewOutcome.Ready -> Confirming(outcome.review, outcome.review.choosable)
            is AlbumArtworkEmbeddingReviewOutcome.NotReviewed -> NotEmbedded(outcome.problem)
        }
    }
}

/**
 * What became of an album's music files when the search closed, by itself or not, before the user
 * could see it. Local results only: no image, review or authorization is kept with them. Held in
 * memory until the user dismisses it, and never recorded.
 */
internal class AlbumArtworkClosedEmbedding(
    val albumTitle: String,
    val albumArtist: String,
    /** [AlbumArtworkEmbedStatus.Finished] or [AlbumArtworkEmbedStatus.NotEmbedded]. */
    val status: AlbumArtworkEmbedStatus
)

/** The files a confirmed embedding needs write access to; [id] identifies the request for its answer. */
internal class AlbumArtworkFileAccess internal constructor(val id: Long, val songs: List<Song>)
