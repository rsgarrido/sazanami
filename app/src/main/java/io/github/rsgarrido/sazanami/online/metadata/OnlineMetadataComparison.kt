package io.github.rsgarrido.sazanami.online.metadata

import io.github.rsgarrido.sazanami.data.BatchMetadataTargetId
import io.github.rsgarrido.sazanami.data.ReviewedEmbeddedMetadata
import io.github.rsgarrido.sazanami.data.ReviewedMetadataField
import io.github.rsgarrido.sazanami.online.catalog.MusicBrainzId
import io.github.rsgarrido.sazanami.online.musicbrainz.MusicBrainzRelease
import io.github.rsgarrido.sazanami.online.musicbrainz.MusicBrainzReleaseTracks
import io.github.rsgarrido.sazanami.online.musicbrainz.MusicBrainzTrackKind
import io.github.rsgarrido.sazanami.online.musicbrainz.MusicBrainzTrackOccurrence

/** What a proposed value is, for its label. One field may have proposals of different meanings. */
enum class OnlineMetadataValueKind {
    TRACK_TITLE,
    /** The credit of the track on this release, in its own wording. */
    TRACK_ARTIST,
    RELEASE_TITLE,
    RELEASE_ARTIST,
    /** The numeric place on the medium, never the printed number. */
    TRACK_POSITION,
    MEDIUM_TRACK_COUNT,
    MEDIUM_POSITION,
    MEDIUM_COUNT,
    /** When the chosen edition was released. */
    RELEASE_DATE,
    /** When the album was first released in any edition; offered beside [RELEASE_DATE], never instead of it. */
    ORIGINAL_RELEASE_DATE,
    /** A release label, for the publisher field, which not everyone uses for it. */
    RELEASE_LABEL
}

enum class OnlineMetadataProposalStatus {
    /** The file holds no value for the field. */
    ADDS,
    /** The file holds something else, be it only another spelling. */
    CHANGES,
    /** The file holds exactly this value, and only it. */
    UNCHANGED,
    /** Cannot be stored exactly as it is, and is not altered to fit; see [OnlineMetadataProposal.problem]. */
    UNREPRESENTABLE
}

enum class OnlineMetadataProblem {
    /** The file's format has no editor for the field. */
    FIELD_NOT_SUPPORTED,
    /** The editor would read the ";" in it as the end of one of several values. */
    CONTAINS_VALUE_SEPARATOR,
    /** It begins or ends with white space, which would not survive. */
    SURROUNDING_WHITE_SPACE,
    /** The file's tag has no place for a date of this precision. */
    DATE_PRECISION
}

/** One value the provider states for one field, beside everything the file holds there. */
class OnlineMetadataProposal internal constructor(
    val field: ReviewedMetadataField,
    val kind: OnlineMetadataValueKind,
    /** Exactly as the provider states it. */
    val value: String,
    /** Every value this would replace, not only the first. */
    val current: List<String>,
    val status: OnlineMetadataProposalStatus,
    val problem: OnlineMetadataProblem?,
    private val decidesGrouping: Boolean
) {
    val isSelectable: Boolean
        get() = status == OnlineMetadataProposalStatus.ADDS || status == OnlineMetadataProposalStatus.CHANGES

    val replacesSeveralValues: Boolean
        get() = isSelectable && current.size > 1

    /** Changing it for this track alone may separate it from the rest of its album, or join it to another. */
    val mayRegroupAlbum: Boolean
        get() = isSelectable && decidesGrouping

    /** Never includes a value. */
    override fun toString(): String = "OnlineMetadataProposal($kind, $status)"
}

class OnlineMetadataFieldComparison internal constructor(
    val field: ReviewedMetadataField,
    /** Every value the file itself holds, in its order; never one of the library. */
    val current: List<String>,
    /** Alternatives for the one field. Empty when the provider states none, which proposes nothing. */
    val proposals: List<OnlineMetadataProposal>
) {
    override fun toString(): String = "OnlineMetadataFieldComparison($field, ${current.size}, $proposals)"
}

/**
 * The metadata of one place of one recording on one release, beside what one local file holds. It
 * applies to nothing else: [target] identifies the track, and its baseline the exact file that was
 * read. Whoever writes a selection must have that file confirmed first, as for every other edit.
 *
 * Immutable, and nothing in it is selected to begin with.
 */
class OnlineMetadataComparison internal constructor(
    val origin: OnlineMetadataOrigin,
    val target: BatchMetadataTargetId,
    val recording: MusicBrainzId,
    val release: MusicBrainzId,
    val occurrence: MusicBrainzTrackOccurrence,
    val duration: OnlineDurationEvidence,
    val fields: List<OnlineMetadataFieldComparison>,
    private val selection: Map<ReviewedMetadataField, OnlineMetadataProposal> = emptyMap()
) {
    init {
        requireNotNull(target.baseline) { "A comparison is of a file that was read" }
    }

    /** At most one for each field. */
    val selected: List<OnlineMetadataProposal>
        get() = fields.mapNotNull { selection[it.field] }

    /** The selected changes that decide which album the library puts the track in, for a warning before they are made. */
    val regroupingChanges: List<OnlineMetadataProposal>
        get() = selected.filter { it.mayRegroupAlbum }

    fun isSelected(proposal: OnlineMetadataProposal): Boolean = selection[proposal.field] === proposal

    /**
     * This comparison with [proposal] selected, in place of any other one for its field, or no
     * longer selected. Null when it is not one of this comparison's, or changes nothing.
     */
    internal fun withSelection(proposal: OnlineMetadataProposal, select: Boolean): OnlineMetadataComparison? {
        val own = fields.any { field -> field.proposals.any { it === proposal } }
        if (!own || !proposal.isSelectable) return null
        val changed = when {
            select -> selection + (proposal.field to proposal)
            isSelected(proposal) -> selection - proposal.field
            else -> selection
        }
        return OnlineMetadataComparison(origin, target, recording, release, occurrence, duration, fields, changed)
    }

    override fun toString(): String = "OnlineMetadataComparison(${fields.size} fields, ${selection.size} selected)"
}

/** Compares values only: it reads no file, sends nothing and writes nothing. */
internal object OnlineMetadataComparer {
    /** What separates the values of a field with several in the editors. */
    private const val VALUE_SEPARATOR = ';'
    private val SEVERAL_VALUES = setOf(ReviewedMetadataField.ARTIST, ReviewedMetadataField.ALBUM_ARTIST)

    /** How the library tells albums, and the discs of one, apart. */
    private val GROUPING = setOf(
        ReviewedMetadataField.ALBUM, ReviewedMetadataField.ALBUM_ARTIST,
        ReviewedMetadataField.DISC_NUMBER, ReviewedMetadataField.DISC_TOTAL
    )

    /** Entries MusicBrainz uses to say that there is none, or that it is not known. */
    private val STATED_ABSENCE = setOf("[unknown]", "[no artist]", "[no label]")

    fun compare(
        origin: OnlineMetadataOrigin,
        target: BatchMetadataTargetId,
        reviewed: ReviewedEmbeddedMetadata,
        tracks: MusicBrainzReleaseTracks,
        match: OnlineTrackMatch
    ): OnlineMetadataComparison {
        require(target.baseline == reviewed.baseline) { "Not the file that was read" }
        val stated = statedValues(tracks.release, match.occurrence)
        return OnlineMetadataComparison(
            origin = origin,
            target = target,
            recording = match.occurrence.track.recording.id,
            release = tracks.release.id,
            occurrence = match.occurrence,
            duration = match.duration,
            fields = ReviewedMetadataField.entries.map { field ->
                OnlineMetadataFieldComparison(
                    field = field,
                    current = reviewed.valuesOf(field),
                    proposals = stated[field].orEmpty()
                        .filterNot { (_, value) -> value.isBlank() || value in STATED_ABSENCE }
                        .map { (kind, value) -> proposal(reviewed, field, kind, value) }
                )
            }
        )
    }

    /** Only what the provider states of this release and this track of it; nothing is filled in from the recording. */
    private fun statedValues(
        release: MusicBrainzRelease,
        occurrence: MusicBrainzTrackOccurrence
    ): Map<ReviewedMetadataField, List<Pair<OnlineMetadataValueKind, String>>> {
        val track = occurrence.track
        val medium = occurrence.medium
        // Pre-gap and data tracks have a place, but not among the tracks the medium counts.
        val isCounted = track.kind == MusicBrainzTrackKind.REGULAR
        val position = track.position?.takeIf { isCounted && it > 0 }
        val total = medium.trackCount?.takeIf { isCounted && it > 0 && (track.position ?: 0) <= it }
        val disc = medium.position.takeIf { it > 0 }
        val discs = release.mediaCount?.takeIf { it > 0 && medium.position in 1..it }

        fun one(kind: OnlineMetadataValueKind, value: Any?) = listOfNotNull(value?.let { kind to it.toString() })
        return mapOf(
            ReviewedMetadataField.TITLE to one(OnlineMetadataValueKind.TRACK_TITLE, track.title),
            ReviewedMetadataField.ARTIST to one(OnlineMetadataValueKind.TRACK_ARTIST, track.credit?.text),
            ReviewedMetadataField.ALBUM to one(OnlineMetadataValueKind.RELEASE_TITLE, release.title),
            ReviewedMetadataField.ALBUM_ARTIST to one(OnlineMetadataValueKind.RELEASE_ARTIST, release.artistCredit),
            ReviewedMetadataField.TRACK_NUMBER to one(OnlineMetadataValueKind.TRACK_POSITION, position),
            ReviewedMetadataField.TRACK_TOTAL to one(OnlineMetadataValueKind.MEDIUM_TRACK_COUNT, total),
            ReviewedMetadataField.DISC_NUMBER to one(OnlineMetadataValueKind.MEDIUM_POSITION, disc),
            ReviewedMetadataField.DISC_TOTAL to one(OnlineMetadataValueKind.MEDIUM_COUNT, discs),
            ReviewedMetadataField.DATE to one(OnlineMetadataValueKind.RELEASE_DATE, release.date) +
                one(OnlineMetadataValueKind.ORIGINAL_RELEASE_DATE, release.group?.firstReleaseDate),
            // The field holds one value, so several labels are alternatives and are never joined.
            ReviewedMetadataField.PUBLISHER to release.labels.mapNotNull { it.name }.distinct()
                .map { OnlineMetadataValueKind.RELEASE_LABEL to it }
        )
    }

    private fun proposal(
        reviewed: ReviewedEmbeddedMetadata,
        field: ReviewedMetadataField,
        kind: OnlineMetadataValueKind,
        value: String
    ): OnlineMetadataProposal {
        val current = reviewed.valuesOf(field)
        val problem = if (current == listOf(value)) null else problem(reviewed, field, value)
        return OnlineMetadataProposal(
            field = field,
            kind = kind,
            value = value,
            current = current,
            status = when {
                problem != null -> OnlineMetadataProposalStatus.UNREPRESENTABLE
                current.isEmpty() -> OnlineMetadataProposalStatus.ADDS
                // Exactly: another case, punctuation or number of digits is a change the user should see.
                current == listOf(value) -> OnlineMetadataProposalStatus.UNCHANGED
                else -> OnlineMetadataProposalStatus.CHANGES
            },
            problem = problem,
            // Without an album artist, the library takes the track artist for it.
            decidesGrouping = field in GROUPING || (field == ReviewedMetadataField.ARTIST &&
                reviewed.valuesOf(ReviewedMetadataField.ALBUM_ARTIST).isEmpty())
        )
    }

    private fun problem(reviewed: ReviewedEmbeddedMetadata, field: ReviewedMetadataField, value: String): OnlineMetadataProblem? = when {
        !reviewed.supports(field) -> OnlineMetadataProblem.FIELD_NOT_SUPPORTED
        value != value.trim() -> OnlineMetadataProblem.SURROUNDING_WHITE_SPACE
        field in SEVERAL_VALUES && VALUE_SEPARATOR in value -> OnlineMetadataProblem.CONTAINS_VALUE_SEPARATOR
        field == ReviewedMetadataField.DATE && !reviewed.canHoldDate(value) -> OnlineMetadataProblem.DATE_PRECISION
        else -> null
    }
}
