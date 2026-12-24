package io.github.rsgarrido.sazanami.online.metadataworkflow

import io.github.rsgarrido.sazanami.data.ReviewedTextWriteResult
import io.github.rsgarrido.sazanami.data.Song
import io.github.rsgarrido.sazanami.online.metadata.OnlineMetadataComparison
import io.github.rsgarrido.sazanami.online.metadataapplication.OnlineMetadataAcknowledgement
import io.github.rsgarrido.sazanami.online.metadataapplication.OnlineMetadataApplicationOutcome
import io.github.rsgarrido.sazanami.online.metadataapplication.OnlineMetadataApplicationProblem
import io.github.rsgarrido.sazanami.online.metadataapplication.OnlineMetadataApplicationReview
import io.github.rsgarrido.sazanami.online.metadatasearch.OnlineMetadataComparisonStatus
import io.github.rsgarrido.sazanami.online.metadatasearch.OnlineMetadataSearchState
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update

/** From the wish to write what is selected to what became of the file. */
internal sealed interface OnlineMetadataWriteStatus {
    data object Idle : OnlineMetadataWriteStatus

    /** What is selected in [comparison] is being checked against the library. */
    class Reviewing(val comparison: OnlineMetadataComparison) : OnlineMetadataWriteStatus

    /** The user reads the review and decides. Nothing was written, and nothing is unless they confirm. */
    class Confirming(
        val review: OnlineMetadataApplicationReview,
        val accepted: Set<OnlineMetadataAcknowledgement> = emptySet()
    ) : OnlineMetadataWriteStatus {
        val canConfirm: Boolean get() = accepted.containsAll(review.required)
    }

    data class NotReviewed(val problem: OnlineMetadataApplicationProblem) : OnlineMetadataWriteStatus

    /** Confirmed; the system is, or is about to be, asked for access. [request] identifies its answer. */
    class AwaitingAccess(val review: OnlineMetadataApplicationReview, val request: String, internal val id: Long) :
        OnlineMetadataWriteStatus

    /** When [stopping], a write past its commit boundary is still settled first. */
    class Writing(val review: OnlineMetadataApplicationReview, val stopping: Boolean = false) : OnlineMetadataWriteStatus

    /** Stays until the user has seen it. Nothing is tried again by itself. */
    class Ended(val review: OnlineMetadataApplicationReview, val outcome: OnlineMetadataApplicationOutcome) :
        OnlineMetadataWriteStatus {
        /** Whether the comparison may still be of the file as it is, so that the user can go back to it. */
        val canGoBack: Boolean
            get() = when (outcome) {
                is OnlineMetadataApplicationOutcome.AcknowledgementRequired -> true
                is OnlineMetadataApplicationOutcome.NotApplied ->
                    outcome.problem != OnlineMetadataApplicationProblem.NOT_AUTHORIZED &&
                        outcome.problem != OnlineMetadataApplicationProblem.SOURCE_NOT_AVAILABLE &&
                        outcome.problem != OnlineMetadataApplicationProblem.TRACK_CHANGED
                is OnlineMetadataApplicationOutcome.Finished -> outcome.result !in FILE_IS_ANOTHER
            }

        private companion object {
            val FILE_IS_ANOTHER = setOf(
                ReviewedTextWriteResult.WRITTEN, ReviewedTextWriteResult.RESTORED, ReviewedTextWriteResult.MISSING,
                ReviewedTextWriteResult.FILE_CHANGED, ReviewedTextWriteResult.RECOVERY_PENDING, ReviewedTextWriteResult.RECOVERY_REQUIRED
            )
        }
    }
}

/** An open search for the metadata of [song], with everything the user decided in it. In memory only. */
internal data class OnlineMetadataWorkflowState(
    /** As the library had it when the search was opened. */
    val song: Song,
    val session: OnlineMetadataSearchState,
    val write: OnlineMetadataWriteStatus = OnlineMetadataWriteStatus.Idle
) {
    val comparison: OnlineMetadataComparison?
        get() = (session.comparison as? OnlineMetadataComparisonStatus.Ready)?.comparison

    /** Whether results and selections can be changed: not once a decision is being made or carried out. */
    val canBrowse: Boolean
        get() = write is OnlineMetadataWriteStatus.Idle || write is OnlineMetadataWriteStatus.NotReviewed

    val canReview: Boolean
        get() = canBrowse && comparison?.selected?.isNotEmpty() == true

    /** The user stays for the outcome of a write; they can ask to stop it instead. */
    val canClose: Boolean
        get() = write !is OnlineMetadataWriteStatus.Writing

    /** Never includes a title or a value. */
    override fun toString(): String = "OnlineMetadataWorkflowState(${session.target}, $write)"
}

/** What became of one confirmed change whose search ended before the user could see it. */
internal class OnlineMetadataClosedWrite(
    /** The song as it was called when the change was confirmed. */
    val songTitle: String,
    val isSynthetic: Boolean,
    val outcome: OnlineMetadataApplicationOutcome
) {
    override fun toString(): String = "OnlineMetadataClosedWrite($outcome)"
}

/**
 * The outcomes nobody has seen yet. They belong to the process and not to a search, a screen or its
 * ViewModel, so the next interface tells them. They are local results: neither online access nor the
 * search they came from is needed for them. Nothing is kept beyond the process.
 */
internal class OnlineMetadataClosedWrites {
    private val _unseen = MutableStateFlow<List<OnlineMetadataClosedWrite>>(emptyList())

    /** Oldest first; each stays until [onSeen]. */
    val unseen: StateFlow<List<OnlineMetadataClosedWrite>> = _unseen.asStateFlow()

    fun tell(write: OnlineMetadataClosedWrite) = _unseen.update { it + write }

    fun onSeen(write: OnlineMetadataClosedWrite) = _unseen.update { all -> all.filterNot { it === write } }

    companion object {
        val shared = OnlineMetadataClosedWrites()
    }
}
