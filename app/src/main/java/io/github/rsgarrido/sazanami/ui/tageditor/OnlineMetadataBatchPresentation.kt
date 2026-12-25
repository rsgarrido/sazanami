package io.github.rsgarrido.sazanami.ui.tageditor

import androidx.annotation.StringRes
import io.github.rsgarrido.sazanami.R
import io.github.rsgarrido.sazanami.data.BatchPostWriteStageStatus
import io.github.rsgarrido.sazanami.data.MetadataWritePhase
import io.github.rsgarrido.sazanami.online.OnlineMetadataBatchOpening
import io.github.rsgarrido.sazanami.online.metadata.OnlineMetadataSelectionShortcut
import io.github.rsgarrido.sazanami.online.metadatabatch.OnlineMetadataBatchAcknowledgement
import io.github.rsgarrido.sazanami.online.metadatabatch.OnlineMetadataBatchOutcome
import io.github.rsgarrido.sazanami.online.metadatabatch.OnlineMetadataBatchProblem
import io.github.rsgarrido.sazanami.online.metadatabatch.OnlineMetadataBatchProgress
import io.github.rsgarrido.sazanami.online.metadatabatch.OnlineMetadataBatchReport
import io.github.rsgarrido.sazanami.online.metadatabatch.OnlineMetadataBatchSong
import io.github.rsgarrido.sazanami.online.metadatabatch.OnlineMetadataBatchState
import io.github.rsgarrido.sazanami.online.metadatabatch.OnlineMetadataBatchStop
import io.github.rsgarrido.sazanami.online.metadataplanning.OnlineAlbumMatching
import io.github.rsgarrido.sazanami.online.metadataplanning.OnlineFileMatch
import io.github.rsgarrido.sazanami.online.metadataplanning.OnlineMatchSignal
import io.github.rsgarrido.sazanami.online.metadataplanning.OnlineMetadataPlan
import io.github.rsgarrido.sazanami.online.metadataplanning.OnlineMetadataPlanStatus
import io.github.rsgarrido.sazanami.online.metadataplanning.OnlineMetadataPlanWarning
import io.github.rsgarrido.sazanami.online.metadataplanning.OnlinePlanFileStatus
import io.github.rsgarrido.sazanami.online.metadataplanning.OnlinePlanGroup
import io.github.rsgarrido.sazanami.online.metadataplanning.OnlineTrackAmbiguity
import io.github.rsgarrido.sazanami.online.metadataplanning.OnlineTrackMatchStatus
import io.github.rsgarrido.sazanami.online.metadatasearch.OnlineMetadataStep
import io.github.rsgarrido.sazanami.online.metadataworkflow.OnlineMetadataBatchDecision
import io.github.rsgarrido.sazanami.online.metadataworkflow.OnlineMetadataBatchView
import io.github.rsgarrido.sazanami.online.metadataworkflow.OnlineMetadataBatchWorkflowState
import io.github.rsgarrido.sazanami.online.metadataworkflow.OnlineMetadataHandover
import io.github.rsgarrido.sazanami.ui.library.ArtistPictureMessage

/*
 * How the online metadata search for several songs is put into words, and where its back gesture leads.
 * As for a single song, every message is a fixed, localized resource, and nothing here chooses anything.
 */

private fun text(@StringRes res: Int, error: Boolean = false) = ArtistPictureMessage.text(res, error)

/** Why no search was opened; null when there is something to see instead. */
@StringRes
internal fun openingProblemRes(opening: OnlineMetadataBatchOpening): Int? = when (opening) {
    OnlineMetadataBatchOpening.OPENED, OnlineMetadataBatchOpening.SHOWS_BATCH -> null
    OnlineMetadataBatchOpening.UNSAVED_CHANGES -> R.string.online_metadata_batch_unsaved
    OnlineMetadataBatchOpening.TOO_MANY_SONGS -> R.string.online_metadata_batch_too_many
    OnlineMetadataBatchOpening.UNAVAILABLE -> R.string.online_metadata_batch_open_failed
}

/** Whether little of a list would be left beside a header and a bar of full height, as on a phone held sideways. */
internal fun isShortWindow(heightDp: Float, fontScale: Float): Boolean = heightDp < 480f * fontScale.coerceAtLeast(1f)

// --- Navigation -----------------------------------------------------------------------------------------

/** What the back gesture does: one step at a time, and never silently away from anything the user selected. */
internal enum class OnlineMetadataBatchBack {
    /** The batch has not begun, and is given up. */
    STOP_WAITING,

    /** The batch goes on without the interface. */
    HIDE,
    TO_SONGS,
    STAY,
    DISMISS_REVIEW,

    /** One step back in the search for one song. */
    IN_LOOKUP,
    CLOSE_TRACKS,
    TO_GROUPS,
    TO_MATCHES,
    TO_RELEASES,
    CLOSE
}

internal fun onlineMetadataBatchBack(
    view: OnlineMetadataBatchView,
    /** The album that is shown, if one is. */
    group: OnlinePlanGroup?,
    isChoosingTrack: Boolean,
    /** Whether the list of albums is a screen of its own that [group] was opened from. */
    isFromGroups: Boolean
): OnlineMetadataBatchBack {
    val session = view.session
    return when {
        view.batch is OnlineMetadataBatchState.AwaitingAccess -> OnlineMetadataBatchBack.STOP_WAITING
        view.batch is OnlineMetadataBatchState.Running -> OnlineMetadataBatchBack.HIDE
        session == null -> OnlineMetadataBatchBack.CLOSE
        view.batch is OnlineMetadataBatchState.Ended -> OnlineMetadataBatchBack.TO_SONGS
        session.decision is OnlineMetadataBatchDecision.Reviewing -> OnlineMetadataBatchBack.STAY
        session.decision is OnlineMetadataBatchDecision.Confirming -> OnlineMetadataBatchBack.DISMISS_REVIEW
        session.lookup != null -> OnlineMetadataBatchBack.IN_LOOKUP
        isChoosingTrack -> OnlineMetadataBatchBack.CLOSE_TRACKS
        group == null -> OnlineMetadataBatchBack.CLOSE
        // What was found and selected in it stays.
        isFromGroups -> OnlineMetadataBatchBack.TO_GROUPS
        group.plan !is OnlineMetadataPlanStatus.None -> OnlineMetadataBatchBack.TO_MATCHES
        group.selectedRelease != null -> OnlineMetadataBatchBack.TO_RELEASES
        else -> OnlineMetadataBatchBack.CLOSE
    }
}

/**
 * Whether leaving the plan of [group], or closing everything where that is null, would lose a decision
 * of the user: a song they included, a value they selected or, [withMatches], a track they chose.
 */
internal fun losesDecisions(state: OnlineMetadataBatchWorkflowState, group: Long?, withMatches: Boolean = true): Boolean {
    val losesSelection = state.selection.songs.any { song ->
        (group == null || song.plan.groupId == group) && song.key !in state.written &&
            (song.isIncluded || song.comparison.selected.isNotEmpty())
    }
    return losesSelection || withMatches && state.discovery.groups.any { candidate ->
        (group == null || candidate.id == group) && candidate.foundMatching?.files.orEmpty()
            .any { it.mapping?.isChosen == true && it.target.referenceKey !in state.written }
    }
}

/**
 * Whether closing the interface now would lose a decision of the user. A confirmed batch goes on, or
 * was seen, but the search it came from ends: what was decided for albums it has no song of is lost.
 */
internal fun closingLosesDecisions(view: OnlineMetadataBatchView): Boolean {
    val state = view.session ?: return false
    return when (view.batch) {
        OnlineMetadataBatchState.Idle -> losesDecisions(state, group = null)
        // Only the batch is given up, and the search stays.
        is OnlineMetadataBatchState.AwaitingAccess -> false
        is OnlineMetadataBatchState.Running, is OnlineMetadataBatchState.Ended ->
            state.discovery.groups.any { group -> group.files.none { it.key in state.batched } && losesDecisions(state, group.id) }
    }
}

// --- Albums ---------------------------------------------------------------------------------------------

/** How far the songs of one album are, for the list of albums. */
internal enum class OnlineMetadataGroupProgress(@get:StringRes val labelRes: Int) {
    READING(R.string.online_metadata_batch_group_reading),

    /** No release was chosen for it, or none was found. */
    UNRESOLVED(R.string.online_metadata_batch_group_unresolved),

    /** Songs are without a track, or were not compared yet. */
    INCOMPLETE(R.string.online_metadata_batch_group_incomplete),

    /** Every song was compared with its track, and its values can be selected. */
    READY(R.string.online_metadata_batch_group_ready),

    /** Every song was written. */
    WRITTEN(R.string.online_metadata_batch_group_written);

    /** Something is left to do before all of its songs can be decided on. */
    val isOpen: Boolean get() = this != READY && this != WRITTEN
}

internal val OnlinePlanGroup.foundMatching: OnlineAlbumMatching?
    get() = (matching as? OnlineMetadataStep.Done)?.value

internal val OnlinePlanGroup.readyPlan: OnlineMetadataPlan?
    get() = (plan as? OnlineMetadataPlanStatus.Ready)?.plan

internal fun groupProgress(group: OnlinePlanGroup, written: Set<String>): OnlineMetadataGroupProgress = when {
    group.files.any { it.status == OnlinePlanFileStatus.READING } -> OnlineMetadataGroupProgress.READING
    group.files.all { it.key in written } -> OnlineMetadataGroupProgress.WRITTEN
    group.foundMatching == null -> OnlineMetadataGroupProgress.UNRESOLVED
    group.readyPlan?.entries?.all { it.comparison != null || it.target.referenceKey in written } == true -> OnlineMetadataGroupProgress.READY
    else -> OnlineMetadataGroupProgress.INCOMPLETE
}

/** The status line of whichever step the songs of an album are at; those that were [written] are done with. */
internal fun groupMessage(group: OnlinePlanGroup, written: Set<String>): ArtistPictureMessage? = when {
    group.files.any { it.status == OnlinePlanFileStatus.READING } -> text(R.string.online_metadata_batch_reading)
    group.files.none { it.status == OnlinePlanFileStatus.READY && it.key !in written } ->
        if (group.files.any { it.key in written }) text(R.string.online_metadata_batch_nothing_left)
        else text(R.string.online_metadata_batch_none_readable, error = true)
    group.plan is OnlineMetadataPlanStatus.Preparing -> text(R.string.online_metadata_batch_comparing)
    group.readyPlan != null -> text(R.string.online_metadata_batch_compare_hint)
    group.selectedRelease != null -> matchingMessage(group)
    else -> when (val step = group.releases) {
        OnlineMetadataStep.Idle -> text(R.string.online_metadata_batch_idle)
        OnlineMetadataStep.Running -> text(R.string.online_metadata_batch_searching)
        is OnlineMetadataStep.Done ->
            if (step.value.matches.isEmpty()) text(R.string.online_metadata_batch_no_releases)
            else ArtistPictureMessage.count(R.plurals.online_metadata_releases_found, step.value.matches.size)
        OnlineMetadataStep.Cancelled -> text(R.string.online_artist_picture_cancelled)
        else -> stepProblem(step, notFound = R.string.online_metadata_batch_no_releases, textMissing = R.string.online_metadata_batch_query_missing)
    }
}

private fun matchingMessage(group: OnlinePlanGroup): ArtistPictureMessage? = when (val step = group.matching) {
    OnlineMetadataStep.Idle -> null
    OnlineMetadataStep.Running -> text(R.string.online_metadata_tracks_loading)
    is OnlineMetadataStep.Done -> {
        val open = step.value.files.count { it.mapping == null }
        if (open == 0) text(R.string.online_metadata_batch_all_matched)
        else ArtistPictureMessage.count(R.plurals.online_metadata_batch_without_track, open)
    }
    else -> stepProblem(step, notFound = R.string.online_metadata_release_gone)
}

internal fun groupIsBusy(group: OnlinePlanGroup): Boolean = group.files.any { it.status == OnlinePlanFileStatus.READING } ||
    group.releases is OnlineMetadataStep.Running || group.matching is OnlineMetadataStep.Running ||
    group.plan is OnlineMetadataPlanStatus.Preparing

// --- Matching songs with tracks ---------------------------------------------------------------------------

/** How one song stands to the tracks of the chosen release. */
internal enum class OnlineMetadataTrackState(@get:StringRes val labelRes: Int, val needsAttention: Boolean) {
    /** Enough agrees to suggest exactly this track. */
    SUGGESTED(R.string.online_metadata_batch_track_suggested, false),
    CONFIRMED(R.string.online_metadata_batch_track_confirmed, false),

    /** The user chose it although something says that it is another track. */
    CONFIRMED_DESPITE_CONFLICT(R.string.online_metadata_batch_track_confirmed_conflict, true),
    AMBIGUOUS(R.string.online_metadata_batch_track_ambiguous, true),
    CONFLICT(R.string.online_metadata_batch_track_conflict, true),
    UNMATCHED(R.string.online_metadata_batch_track_unmatched, true),

    /** The user took the suggestion back. */
    CLEARED(R.string.online_metadata_batch_track_cleared, true)
}

internal fun trackState(match: OnlineFileMatch): OnlineMetadataTrackState {
    val mapping = match.mapping
    return when {
        mapping == null -> when (match.assessment.status) {
            OnlineTrackMatchStatus.STRONG -> OnlineMetadataTrackState.CLEARED
            OnlineTrackMatchStatus.AMBIGUOUS -> OnlineMetadataTrackState.AMBIGUOUS
            OnlineTrackMatchStatus.CONFLICT -> OnlineMetadataTrackState.CONFLICT
            OnlineTrackMatchStatus.UNMATCHED -> OnlineMetadataTrackState.UNMATCHED
        }
        !mapping.isChosen -> OnlineMetadataTrackState.SUGGESTED
        mapping.evidence.conflicting.isNotEmpty() || mapping.evidence.mayNotBeAudio -> OnlineMetadataTrackState.CONFIRMED_DESPITE_CONFLICT
        else -> OnlineMetadataTrackState.CONFIRMED
    }
}

@StringRes
internal fun ambiguityRes(ambiguity: OnlineTrackAmbiguity): Int = when (ambiguity) {
    OnlineTrackAmbiguity.SEVERAL_PLACES -> R.string.online_metadata_batch_several_places
    OnlineTrackAmbiguity.SEVERAL_FILES -> R.string.online_metadata_batch_several_files
    OnlineTrackAmbiguity.TOO_LITTLE_EVIDENCE -> R.string.online_metadata_batch_little_evidence
}

@StringRes
internal fun signalRes(signal: OnlineMatchSignal): Int = when (signal) {
    OnlineMatchSignal.TITLE -> R.string.online_metadata_batch_signal_title
    OnlineMatchSignal.ARTIST -> R.string.online_metadata_batch_signal_artist
    OnlineMatchSignal.PLACE -> R.string.online_metadata_batch_signal_place
    OnlineMatchSignal.DURATION -> R.string.online_metadata_batch_signal_length
}

/** Why nothing is matched or planned for a file; null for one that is still the file that was read. */
@StringRes
internal fun fileProblemRes(status: OnlinePlanFileStatus, isWritten: Boolean): Int? = when {
    isWritten -> R.string.online_metadata_batch_file_written
    else -> when (status) {
        OnlinePlanFileStatus.READING, OnlinePlanFileStatus.READY -> null
        OnlinePlanFileStatus.MISSING -> R.string.online_metadata_batch_file_missing
        OnlinePlanFileStatus.UNREADABLE -> R.string.online_metadata_batch_file_unreadable
        OnlinePlanFileStatus.CHANGED -> R.string.online_metadata_batch_file_changed
    }
}

/** What came of using the track that was looked up for one song. */
internal fun handoverMessage(handover: OnlineMetadataHandover): ArtistPictureMessage? = when (handover) {
    OnlineMetadataHandover.NONE -> null
    OnlineMetadataHandover.RUNNING -> text(R.string.online_metadata_batch_handover_running)
    OnlineMetadataHandover.PLACE_TAKEN -> text(R.string.online_metadata_batch_handover_taken, error = true)
    OnlineMetadataHandover.NOT_AVAILABLE -> text(R.string.online_metadata_batch_handover_gone, error = true)
}

// --- Selecting --------------------------------------------------------------------------------------------

/** The fields of one song in which something can be selected. */
internal val OnlineMetadataBatchSong.availableFields: Int
    get() = comparison.fields.count { field -> field.proposals.any { it.isSelectable } }

/** What would become of one song as things are. That takes both, including it and selecting something. */
internal enum class OnlineMetadataSongDecision {
    NOTHING_AVAILABLE,
    NOTHING_SELECTED,

    /** Included, but there is nothing to write yet. */
    ONLY_INCLUDED,

    /** Something is selected, but not written unless the song is included. */
    ONLY_SELECTED,
    WRITTEN
}

internal fun songDecision(song: OnlineMetadataBatchSong): OnlineMetadataSongDecision = when {
    song.isWritten -> OnlineMetadataSongDecision.WRITTEN
    song.comparison.selected.isNotEmpty() -> OnlineMetadataSongDecision.ONLY_SELECTED
    song.availableFields == 0 -> OnlineMetadataSongDecision.NOTHING_AVAILABLE
    song.isIncluded -> OnlineMetadataSongDecision.ONLY_INCLUDED
    else -> OnlineMetadataSongDecision.NOTHING_SELECTED
}

/** What a shortcut for all of [songs] would still change; nothing is offered that does nothing. */
internal fun usefulShortcuts(songs: List<OnlineMetadataBatchSong>): Set<OnlineMetadataSelectionShortcut> =
    OnlineMetadataSelectionShortcut.entries.filterTo(HashSet()) { shortcut -> songs.any { it.comparison.withShortcut(shortcut) != null } }

/** What to know about the match of a song; null for what depends on what is selected, which the review tells. */
@StringRes
internal fun matchWarningRes(warning: OnlineMetadataPlanWarning): Int? = when (warning) {
    OnlineMetadataPlanWarning.MATCH_ONLY_SUGGESTED -> R.string.online_metadata_batch_warn_suggested
    OnlineMetadataPlanWarning.MATCH_DOUBTFUL -> R.string.online_metadata_batch_warn_doubtful
    OnlineMetadataPlanWarning.MATCH_CONTRADICTED -> R.string.online_metadata_batch_warn_contradicted
    OnlineMetadataPlanWarning.MAY_NOT_BE_AUDIO -> R.string.online_metadata_batch_warn_not_audio
    OnlineMetadataPlanWarning.REPLACES_SEVERAL_VALUES, OnlineMetadataPlanWarning.VALUES_REMAIN,
    OnlineMetadataPlanWarning.LEADING_TAG_UNREADABLE, OnlineMetadataPlanWarning.MAY_REGROUP_ALBUM,
    OnlineMetadataPlanWarning.MAY_REGROUP_ARTIST -> null
}

// --- Review -----------------------------------------------------------------------------------------------

@StringRes
internal fun acknowledgementRes(acknowledgement: OnlineMetadataBatchAcknowledgement): Int = when (acknowledgement) {
    OnlineMetadataBatchAcknowledgement.CONTRADICTED_MATCHES -> R.string.online_metadata_batch_accept_contradicted
    OnlineMetadataBatchAcknowledgement.REPEATS_TRACKS -> R.string.online_metadata_batch_accept_repeats
    OnlineMetadataBatchAcknowledgement.DIVIDES_ALBUM -> R.string.online_metadata_batch_accept_divides
    OnlineMetadataBatchAcknowledgement.REGROUPS_TRACKS -> R.string.online_metadata_batch_accept_regroups
    OnlineMetadataBatchAcknowledgement.REPLACES_SEVERAL_VALUES -> R.string.online_metadata_batch_accept_several
    OnlineMetadataBatchAcknowledgement.WRITES_SYNTHETIC_DATA -> R.string.online_metadata_batch_accept_synthetic
}

@StringRes
internal fun problemRes(problem: OnlineMetadataBatchProblem): Int = when (problem) {
    OnlineMetadataBatchProblem.NOT_AUTHORIZED -> R.string.online_metadata_batch_problem_not_authorized
    OnlineMetadataBatchProblem.SOURCE_NOT_AVAILABLE -> R.string.online_metadata_batch_problem_source
    OnlineMetadataBatchProblem.STALE_REVIEW -> R.string.online_metadata_batch_problem_stale
    OnlineMetadataBatchProblem.NOTHING_SELECTED -> R.string.online_metadata_batch_problem_nothing_selected
    OnlineMetadataBatchProblem.TRACKS_CHANGED -> R.string.online_metadata_batch_problem_changed
    OnlineMetadataBatchProblem.IN_PROGRESS -> R.string.online_metadata_batch_problem_busy
}

internal fun decisionMessage(state: OnlineMetadataBatchWorkflowState): ArtistPictureMessage? = when (val decision = state.decision) {
    OnlineMetadataBatchDecision.None -> null
    is OnlineMetadataBatchDecision.Reviewing -> text(R.string.online_metadata_batch_reviewing)
    is OnlineMetadataBatchDecision.Confirming -> decision.problem?.let { text(problemRes(it), error = true) }
    is OnlineMetadataBatchDecision.NotReviewed -> text(problemRes(decision.problem), error = true)
}

// --- The batch ----------------------------------------------------------------------------------------------

internal fun progressMessage(progress: OnlineMetadataBatchProgress): ArtistPictureMessage = when {
    progress.phase == MetadataWritePhase.PUBLISHING -> text(R.string.online_metadata_batch_publishing)
    progress.isStopping -> text(R.string.online_metadata_batch_stopping)
    progress.phase == MetadataWritePhase.COMMITTING -> text(R.string.online_metadata_batch_committing)
    else -> text(R.string.online_metadata_batch_preparing)
}

@StringRes
internal fun batchOutcomeRes(outcome: OnlineMetadataBatchOutcome): Int = when (outcome) {
    OnlineMetadataBatchOutcome.WRITTEN -> R.string.online_metadata_batch_outcome_written
    OnlineMetadataBatchOutcome.UNCHANGED -> R.string.online_metadata_batch_outcome_unchanged
    OnlineMetadataBatchOutcome.IN_USE -> R.string.online_metadata_batch_outcome_in_use
    OnlineMetadataBatchOutcome.PERMISSION_DENIED -> R.string.online_metadata_batch_outcome_denied
    OnlineMetadataBatchOutcome.STALE -> R.string.online_metadata_batch_outcome_stale
    OnlineMetadataBatchOutcome.MISSING -> R.string.online_metadata_batch_outcome_missing
    OnlineMetadataBatchOutcome.UNSUPPORTED -> R.string.online_metadata_batch_outcome_unsupported
    OnlineMetadataBatchOutcome.RESTORED -> R.string.online_metadata_batch_outcome_restored
    OnlineMetadataBatchOutcome.FAILED -> R.string.online_metadata_batch_outcome_failed
    OnlineMetadataBatchOutcome.RECOVERY_REQUIRED -> R.string.online_metadata_batch_outcome_recovery
    OnlineMetadataBatchOutcome.NOT_PROCESSED -> R.string.online_metadata_batch_outcome_not_processed
}

/** Neither written as confirmed nor holding exactly that already. */
internal val OnlineMetadataBatchOutcome.isProblem: Boolean
    get() = this != OnlineMetadataBatchOutcome.WRITTEN && this != OnlineMetadataBatchOutcome.UNCHANGED

/** Why files are left that were not processed; null when every file has had its turn. */
@StringRes
internal fun stopRes(stop: OnlineMetadataBatchStop?): Int? = when (stop) {
    null -> null
    OnlineMetadataBatchStop.CANCELLED -> R.string.online_metadata_batch_stop_cancelled
    OnlineMetadataBatchStop.NOT_AUTHORIZED -> R.string.online_metadata_batch_stop_not_authorized
    OnlineMetadataBatchStop.STALE_REVIEW -> R.string.online_metadata_batch_stop_stale
    OnlineMetadataBatchStop.RECOVERY_REQUIRED -> R.string.online_metadata_batch_stop_recovery
    OnlineMetadataBatchStop.FAILED -> R.string.online_metadata_batch_stop_failed
}

/** How the library followed, told apart from what became of the files; null when there was nothing to follow. */
@StringRes
internal fun publicationRes(report: OnlineMetadataBatchReport): Int? = when {
    report.publication.isIncomplete -> R.string.online_metadata_batch_library_pending
    report.publication.refresh == BatchPostWriteStageStatus.NOT_REQUIRED -> null
    else -> R.string.online_metadata_batch_library_done
}

/** The heading of the results: that all went well is only said where it did. */
@StringRes
internal fun resultTitleRes(report: OnlineMetadataBatchReport): Int = when {
    report.files.none { it.outcome.isProblem } -> R.string.online_metadata_batch_result_done
    report.outcomes[OnlineMetadataBatchOutcome.WRITTEN] == null -> R.string.online_metadata_batch_result_nothing
    else -> R.string.online_metadata_batch_result_partly
}
