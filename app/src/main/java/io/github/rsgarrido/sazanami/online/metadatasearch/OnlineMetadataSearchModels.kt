package io.github.rsgarrido.sazanami.online.metadatasearch

import io.github.rsgarrido.sazanami.data.BatchMetadataTargetId
import io.github.rsgarrido.sazanami.data.ReviewedEmbeddedMetadata
import io.github.rsgarrido.sazanami.online.OnlineAuthorizationTicket
import io.github.rsgarrido.sazanami.online.catalog.MusicBrainzId
import io.github.rsgarrido.sazanami.online.catalog.OnlineCatalogFailure
import io.github.rsgarrido.sazanami.online.catalog.OnlineCatalogQueryProblem
import io.github.rsgarrido.sazanami.online.metadata.OnlineMetadataComparison
import io.github.rsgarrido.sazanami.online.metadata.OnlineMetadataOrigin
import io.github.rsgarrido.sazanami.online.metadata.OnlineRecordingMatch
import io.github.rsgarrido.sazanami.online.metadata.OnlineReleaseMatch
import io.github.rsgarrido.sazanami.online.metadata.OnlineTrackMatch
import io.github.rsgarrido.sazanami.online.musicbrainz.MusicBrainzRecordingSearchQuery
import io.github.rsgarrido.sazanami.online.musicbrainz.MusicBrainzReleaseTracks

/** The local track one session is about, as it was when the session was opened. */
class OnlineMetadataSearchTarget internal constructor(
    val sessionId: Long,
    /** Without a baseline until the file was read ([OnlineLocalTrackStatus.Ready]). */
    val track: BatchMetadataTargetId
) {
    override fun toString(): String = "OnlineMetadataSearchTarget($sessionId)"
}

/** Reading what the file itself holds, which precedes everything else. */
sealed class OnlineLocalTrackStatus {
    data object None : OnlineLocalTrackStatus()

    data object Reading : OnlineLocalTrackStatus()

    class Ready internal constructor(
        val metadata: ReviewedEmbeddedMetadata,
        /** The file's own values as the starting text, which the user reviews and may edit. Nothing was sent. */
        val suggested: MusicBrainzRecordingSearchQuery
    ) : OnlineLocalTrackStatus()

    data object Missing : OnlineLocalTrackStatus()

    /** What the file holds is not known, so there is nothing to compare with and no search is offered. */
    data object Unreadable : OnlineLocalTrackStatus()
}

/** Why an answer was not used although it arrived intact. Nothing takes its place. */
enum class OnlineMetadataMismatch {
    /** The provider answered with another release than the chosen one, e.g. because it was merged. */
    DIFFERENT_RELEASE,
    /** The chosen release does not have the chosen recording as a track. */
    RECORDING_NOT_ON_RELEASE
}

/** One request that followed one explicit action. */
sealed class OnlineMetadataStep<out T> {
    data object Idle : OnlineMetadataStep<Nothing>()

    data object Running : OnlineMetadataStep<Nothing>()

    class Done<out T> internal constructor(val value: T) : OnlineMetadataStep<T>() {
        override fun toString(): String = "Done($value)"
    }

    /** The provider no longer has what was chosen. */
    data object NotFound : OnlineMetadataStep<Nothing>()

    class Rejected internal constructor(val mismatch: OnlineMetadataMismatch) : OnlineMetadataStep<Nothing>()

    data object Cancelled : OnlineMetadataStep<Nothing>()

    /** Refused locally; nothing was sent. */
    class InvalidQuery internal constructor(val problem: OnlineCatalogQueryProblem) : OnlineMetadataStep<Nothing>()

    data object NotAuthorized : OnlineMetadataStep<Nothing>()

    /** [failure] is null when something unexpected went wrong locally. */
    class Failed internal constructor(val failure: OnlineCatalogFailure?) : OnlineMetadataStep<Nothing>()
}

/** A list the user may ask to continue; it never continues by itself. */
class OnlineMetadataResults<T> internal constructor(
    /** In the provider's order. May be empty, and a single one still needs to be selected. */
    val matches: List<T>,
    /** How many there are in total, when stated. */
    val totalCount: Int?,
    /** Where another page would start; null when there is none that would be requested. */
    internal val nextOffset: Int?,
    /** Records that were malformed or repeated and left out. */
    val skippedRecords: Int,
    /** The request for another page, if there was one. What it brought is part of [matches]. */
    val more: OnlineMetadataStep<Nothing> = OnlineMetadataStep.Idle
) {
    val hasMore: Boolean
        get() = nextOffset != null

    override fun toString(): String = "OnlineMetadataResults(${matches.size}, total=$totalCount, more=$more)"
}

class OnlineReleaseTracks internal constructor(
    /** At least one, each a place of the chosen recording. A single one still needs to be selected. */
    val matches: List<OnlineTrackMatch>,
    /** The provider did not list every track, so the recording may be on the release elsewhere as well. */
    val mayBeIncomplete: Boolean
) {
    override fun toString(): String = "OnlineReleaseTracks(${matches.size})"
}

sealed class OnlineMetadataComparisonStatus {
    data object None : OnlineMetadataComparisonStatus()

    data object Comparing : OnlineMetadataComparisonStatus()

    /** Nothing in it is selected until the user selects it, and nothing is written. */
    class Ready internal constructor(val comparison: OnlineMetadataComparison) : OnlineMetadataComparisonStatus()

    /** The file is not the one the session was opened with; the session has to be opened again. */
    data object FileChanged : OnlineMetadataComparisonStatus()
}

/**
 * The place on a release the user found for one song by itself, to be taken over by a plan for
 * several. It proposes and selects no value, and is worth nothing once its authorization has ended or
 * the file is no longer the one that was read.
 */
class OnlineMetadataFinding internal constructor(
    /** The exact file the place was chosen for, with its baseline. */
    val target: BatchMetadataTargetId,
    val release: OnlineReleaseMatch,
    val track: MusicBrainzId,
    internal val tracks: MusicBrainzReleaseTracks,
    internal val ticket: OnlineAuthorizationTicket
) {
    override fun toString(): String = "OnlineMetadataFinding($track)"
}

/** Each step belongs to the selections above it, and is discarded together with them. */
data class OnlineMetadataSearchState(
    val origin: OnlineMetadataOrigin,
    val target: OnlineMetadataSearchTarget? = null,
    val local: OnlineLocalTrackStatus = OnlineLocalTrackStatus.None,
    val recordings: OnlineMetadataStep<OnlineMetadataResults<OnlineRecordingMatch>> = OnlineMetadataStep.Idle,
    val selectedRecording: OnlineRecordingMatch? = null,
    val releases: OnlineMetadataStep<OnlineMetadataResults<OnlineReleaseMatch>> = OnlineMetadataStep.Idle,
    val selectedRelease: OnlineReleaseMatch? = null,
    val tracks: OnlineMetadataStep<OnlineReleaseTracks> = OnlineMetadataStep.Idle,
    val selectedTrack: OnlineTrackMatch? = null,
    val comparison: OnlineMetadataComparisonStatus = OnlineMetadataComparisonStatus.None
)
