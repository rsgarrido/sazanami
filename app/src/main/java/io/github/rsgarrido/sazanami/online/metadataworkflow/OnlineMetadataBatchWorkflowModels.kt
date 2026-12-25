package io.github.rsgarrido.sazanami.online.metadataworkflow

import io.github.rsgarrido.sazanami.data.Song
import io.github.rsgarrido.sazanami.online.metadatabatch.OnlineMetadataBatchAcknowledgement
import io.github.rsgarrido.sazanami.online.metadatabatch.OnlineMetadataBatchProblem
import io.github.rsgarrido.sazanami.online.metadatabatch.OnlineMetadataBatchReview
import io.github.rsgarrido.sazanami.online.metadatabatch.OnlineMetadataBatchSelection
import io.github.rsgarrido.sazanami.online.metadatabatch.OnlineMetadataBatchState
import io.github.rsgarrido.sazanami.online.metadataplanning.OnlineMetadataPlanState
import io.github.rsgarrido.sazanami.online.metadatasearch.OnlineMetadataSearchState

/** From the wish to write everything that is selected to the user's decision on it. */
internal sealed interface OnlineMetadataBatchDecision {
    data object None : OnlineMetadataBatchDecision

    /** [selection] is being checked against the library. */
    class Reviewing(val selection: OnlineMetadataBatchSelection) : OnlineMetadataBatchDecision

    /** The user reads the review and decides. Nothing was written, no access was asked for, and neither happens unless they confirm. */
    class Confirming(
        val review: OnlineMetadataBatchReview,
        val accepted: Set<OnlineMetadataBatchAcknowledgement> = emptySet(),
        /** Why a confirmation started nothing although the review still holds. */
        val problem: OnlineMetadataBatchProblem? = null
    ) : OnlineMetadataBatchDecision {
        val canConfirm: Boolean get() = accepted.containsAll(review.required)
    }

    /** [files] are the reason, by key, where it is one of single files. */
    class NotReviewed(val problem: OnlineMetadataBatchProblem, val files: Set<String> = emptySet()) : OnlineMetadataBatchDecision
}

/** What came of the wish to use the track found for one song in the plan. */
internal enum class OnlineMetadataHandover {
    NONE,
    RUNNING,

    /** Another song of the album has that place on the release. It is not taken from it. */
    PLACE_TAKEN,

    /** The file, or the search, is no longer what the track was chosen for. */
    NOT_AVAILABLE
}

/** The search for [song] alone, one of the session's, which proposes nothing until its track is used in the plan. */
internal class OnlineMetadataSongLookup(
    val song: Song,
    val session: OnlineMetadataSearchState,
    val handover: OnlineMetadataHandover
)

/** An open search for several songs, with everything the user decided in it. In memory only. */
internal data class OnlineMetadataBatchWorkflowState(
    val discovery: OnlineMetadataPlanState,
    val selection: OnlineMetadataBatchSelection,
    /** The songs it was opened for as the library had them then, by key. */
    val songs: Map<String, Song> = emptyMap(),
    /** The files, by key, that a batch confirmed in this search has written. They are not offered again. */
    val written: Set<String> = emptySet(),
    /** The files, by key, of the batch that was confirmed last in this search, whatever became of them. */
    val batched: Set<String> = emptySet(),
    /** Shown in place of everything else while it is open. */
    val lookup: OnlineMetadataSongLookup? = null,
    val decision: OnlineMetadataBatchDecision = OnlineMetadataBatchDecision.None
) {
    /** Whether results, matches and selections can be changed: not while they are decided on. */
    val canEdit: Boolean
        get() = decision is OnlineMetadataBatchDecision.None || decision is OnlineMetadataBatchDecision.NotReviewed

    val canReview: Boolean
        get() = canEdit && selection.written.isNotEmpty()

    /** Never includes a title or a value. */
    override fun toString(): String = "OnlineMetadataBatchWorkflowState(${discovery.groups}, $selection)"
}

/**
 * What the interface shows: the batch of this process as long as there is one or its outcome was not
 * dismissed, and otherwise [session]. Both may be there, as other songs can follow a batch.
 */
internal data class OnlineMetadataBatchView(
    val batch: OnlineMetadataBatchState,
    /** Null when the search was closed, or its authorization ended, before what became of the batch was seen. */
    val session: OnlineMetadataBatchWorkflowState?
)
