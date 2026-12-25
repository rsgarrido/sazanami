package io.github.rsgarrido.sazanami.online.metadataplanning

import io.github.rsgarrido.sazanami.data.BatchMetadataTargetId
import io.github.rsgarrido.sazanami.online.catalog.MusicBrainzId
import io.github.rsgarrido.sazanami.online.metadata.OnlineMetadataOrigin
import io.github.rsgarrido.sazanami.online.metadata.OnlineReleaseMatch
import io.github.rsgarrido.sazanami.online.metadatasearch.OnlineMetadataResults
import io.github.rsgarrido.sazanami.online.metadatasearch.OnlineMetadataStep
import io.github.rsgarrido.sazanami.online.musicbrainz.MusicBrainzRelease
import io.github.rsgarrido.sazanami.online.musicbrainz.MusicBrainzReleaseSearchQuery
import io.github.rsgarrido.sazanami.online.musicbrainz.MusicBrainzTrackOccurrence

enum class OnlinePlanOpening {
    OPENED,
    NOTHING_SELECTED,

    /** More than [OnlineMetadataPlanController.MAX_FILES]. Nothing is left out unasked. */
    TOO_MANY_FILES,

    /** Whoever the sessions belong to has ended. */
    ENDED
}

enum class OnlinePlanFileStatus {
    /** What the file holds is being read. */
    READING,
    READY,
    MISSING,

    /** What it holds is not known, so nothing can be matched or compared. */
    UNREADABLE,

    /** No longer the file that was read. It stays out of the session, which has to be opened again for it. */
    CHANGED
}

/** One local file of a session. It is never replaced by another one, whatever the library shows in its place. */
class OnlinePlanFile internal constructor(
    /** Without a baseline until the file was read. */
    val target: BatchMetadataTargetId,
    val status: OnlinePlanFileStatus
) {
    /** Identifies the file within its session. */
    val key: String
        get() = target.referenceKey

    override fun toString(): String = "OnlinePlanFile($status)"
}

/** The place on the release one file is taken for, which allows nothing to be written. */
class OnlineTrackMapping internal constructor(
    val evidence: OnlineTrackEvidence,
    /** Whether the user chose it; otherwise it is only suggested. */
    val isChosen: Boolean
) {
    val occurrence: MusicBrainzTrackOccurrence
        get() = evidence.occurrence

    /** The one place, not the recording, which the release may have in several. */
    val track: MusicBrainzId
        get() = occurrence.track.id

    override fun toString(): String = "OnlineTrackMapping($occurrence, chosen=$isChosen)"
}

/** One file with what was found for it, and what became of that. */
class OnlineFileMatch internal constructor(
    val target: BatchMetadataTargetId,
    val assessment: OnlineTrackAssessment,
    /** Null where nothing is suggested, or the user took the suggestion back. */
    val mapping: OnlineTrackMapping?
) {
    override fun toString(): String = "OnlineFileMatch($assessment, $mapping)"
}

/** The files of a group beside the tracks of the release chosen for it. */
class OnlineAlbumMatching internal constructor(
    val release: MusicBrainzRelease,
    /** Every place on the release, in its order, for the user to choose from. */
    val places: List<MusicBrainzTrackOccurrence>,
    /** Those that could be read and are still what was, in album order. */
    val files: List<OnlineFileMatch>,
    /** The provider did not list every track. */
    val mayBeIncomplete: Boolean
) {
    /** The places no file is mapped to, such as those of songs the album is missing here. */
    val freePlaces: List<MusicBrainzTrackOccurrence>
        get() {
            val taken = files.mapNotNullTo(HashSet()) { it.mapping?.track }
            return places.filter { it.track.id !in taken }
        }

    override fun toString(): String = "OnlineAlbumMatching(${files.size} files, ${places.size} places)"
}

/** What came of asking to map a file to a place. */
enum class OnlineTrackAssignment {
    ASSIGNED,

    /** Another file has it, if only as a suggestion. It has to be taken from that one first, and never is unasked. */
    PLACE_TAKEN,

    /** There is no such file or place, or there no longer is. */
    NOT_AVAILABLE
}

sealed class OnlineMetadataPlanStatus {
    data object None : OnlineMetadataPlanStatus()

    /** The mapped files are read again, and compared. Nothing is sent for it. */
    data object Preparing : OnlineMetadataPlanStatus()

    class Ready internal constructor(val plan: OnlineMetadataPlan) : OnlineMetadataPlanStatus()
}

/**
 * Files that may be of one release, with everything found and chosen for them. Several albums are
 * several groups, which share nothing: each has its own search, its own chosen release and its own
 * mappings.
 */
class OnlinePlanGroup internal constructor(
    val id: Long,
    /** What the library calls the album, for a heading. It may be a folder's name, and is never sent. */
    val libraryTitle: String,
    /** In album order. */
    val files: List<OnlinePlanFile>,
    /** The files' own values as the starting text, which the user reviews and may edit; null until they were read. */
    val suggested: MusicBrainzReleaseSearchQuery?,
    /** Each step belongs to the choices above it, and is discarded together with them. */
    val releases: OnlineMetadataStep<OnlineMetadataResults<OnlineReleaseMatch>>,
    val selectedRelease: OnlineReleaseMatch?,
    val matching: OnlineMetadataStep<OnlineAlbumMatching>,
    val plan: OnlineMetadataPlanStatus,
    /** One song the user looked up by itself, on another release than the rest of its album. */
    val isLookedUpAlone: Boolean = false
) {
    /**
     * The readable files no release is found for here: all of them until one was chosen and matched.
     * Each can still be looked up by itself, in a session of its own for that one song, if and when
     * the user asks for it.
     */
    val withoutPlace: List<OnlinePlanFile>
        get() {
            val mapped = (matching as? OnlineMetadataStep.Done)?.value?.files.orEmpty()
                .mapNotNullTo(HashSet()) { file -> file.target.referenceKey.takeIf { file.mapping != null } }
            return files.filter { it.status == OnlinePlanFileStatus.READY && it.key !in mapped }
        }

    override fun toString(): String = "OnlinePlanGroup($id, ${files.size} files)"
}

data class OnlineMetadataPlanState(
    val origin: OnlineMetadataOrigin,
    /** Null while no session is open. */
    val sessionId: Long? = null,
    val groups: List<OnlinePlanGroup> = emptyList()
)
