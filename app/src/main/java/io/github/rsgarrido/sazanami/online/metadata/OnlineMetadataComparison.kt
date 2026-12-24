package io.github.rsgarrido.sazanami.online.metadata

import io.github.rsgarrido.sazanami.data.BatchMetadataTargetId
import io.github.rsgarrido.sazanami.data.LeadingTag
import io.github.rsgarrido.sazanami.data.ReviewedEmbeddedMetadata
import io.github.rsgarrido.sazanami.data.ReviewedMetadataField
import io.github.rsgarrido.sazanami.data.StoredFieldProblem
import io.github.rsgarrido.sazanami.data.StoredMetadataField
import io.github.rsgarrido.sazanami.data.StoredMetadataValue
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
    /** Cannot be stored exactly as it is, or not without losing something unseen, and is not altered to fit; see [OnlineMetadataProposal.problem]. */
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
    DATE_PRECISION,
    /** The file's tag has no place for this value, such as a number that is too large for it. */
    VALUE_NOT_STORABLE,
    /** Not everything the file holds for the field could be read, so what would be replaced is not known. */
    EXISTING_VALUES_UNREADABLE,
    /** The file keeps a number and its total together, in a way that an edit of one would lose of the other. */
    LOSES_PAIRED_VALUE
}

/** Selects for several fields at once what could be selected one by one. Never decides between alternatives. */
enum class OnlineMetadataSelectionShortcut {
    /** Every field with one proposal that differs from the file. */
    ALL_AVAILABLE,

    /** Of these, the ones the file is known to hold nothing for: not under another name or in an older tag either. */
    MISSING,

    /** Nothing, as to begin with. */
    NONE
}

/** One value the provider states for one field, beside everything the file holds there. */
class OnlineMetadataProposal internal constructor(
    val field: ReviewedMetadataField,
    val kind: OnlineMetadataValueKind,
    /** Exactly as the provider states it. */
    val value: String,
    /** Everything the file holds for the field: each copy, where it is, and whether this would replace it. */
    val stored: StoredMetadataField,
    val status: OnlineMetadataProposalStatus,
    val problem: OnlineMetadataProblem?,
    private val decidesGrouping: Boolean
) {
    /** Every different value this would replace, not only the first. */
    val current: List<String>
        get() = stored.replaced

    /** What stays in the file beside this value, under another name or in an older tag. */
    val remaining: List<StoredMetadataValue>
        get() = stored.values.filterNot { it.isReplaced }

    val isSelectable: Boolean
        get() = status == OnlineMetadataProposalStatus.ADDS || status == OnlineMetadataProposalStatus.CHANGES

    /** Different ones, or repeated ones; one value that a file has in each of its representations is one. */
    val replacesSeveralValues: Boolean
        get() = isSelectable && (current.size > 1 ||
            stored.values.filter { it.isReplaced }.groupBy { it.place }.any { (_, values) -> values.size > 1 })

    /** Changing it for this track alone may separate it from the rest of its album, or join it to another. */
    val mayRegroupAlbum: Boolean
        get() = isSelectable && decidesGrouping

    /** The library lists tracks by their artist, so changing it moves this one to another. */
    val mayRegroupArtist: Boolean
        // Qualified: in an accessor, `field` alone is the backing field.
        get() = isSelectable && this.field == ReviewedMetadataField.ARTIST

    /** Never includes a value. */
    override fun toString(): String = "OnlineMetadataProposal($kind, $status)"
}

class OnlineMetadataFieldComparison internal constructor(
    val field: ReviewedMetadataField,
    /** Everything the file itself holds; never a value of the library. */
    val stored: StoredMetadataField,
    /** Alternatives for the one field. Empty when the provider states none, which proposes nothing. */
    val proposals: List<OnlineMetadataProposal>
) {
    /** Every different value an edit would replace, in the file's order. */
    val current: List<String>
        get() = stored.replaced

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
    /** What is known of a tag in the file that stays whatever is selected. */
    val leadingTag: LeadingTag = LeadingTag.NONE,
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

    /** Likewise for the artist the library lists the track under. */
    val artistChanges: List<OnlineMetadataProposal>
        get() = selected.filter { it.mayRegroupArtist }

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
        return copy(changed)
    }

    /**
     * This comparison with [shortcut] applied, or null when that changes nothing. What is selected
     * already stays selected, as the user may have chosen it among alternatives; only
     * [OnlineMetadataSelectionShortcut.NONE] takes anything back. A field with alternatives, of
     * whatever status, is left for the user, and so is half of a number and total that would
     * contradict the half the file keeps.
     */
    internal fun withShortcut(shortcut: OnlineMetadataSelectionShortcut): OnlineMetadataComparison? {
        if (shortcut == OnlineMetadataSelectionShortcut.NONE) return if (selection.isEmpty()) null else copy(emptyMap())
        val offered = fields
            .filter { it.field !in selection && (shortcut == OnlineMetadataSelectionShortcut.ALL_AVAILABLE || isMissing(it)) }
            .mapNotNull { field -> field.proposals.singleOrNull()?.takeIf { it.isSelectable } }
        var added = offered
        do {
            val before = added
            val chosen = selection.keys + before.map { it.field }
            added = before.filter { fitsItsPair(it, chosen) }
        } while (added.size != before.size)
        // One at a time, by the rule for each.
        return added.fold(this) { changed, proposal -> changed.withSelection(proposal, true) ?: changed }.takeIf { it !== this }
    }

    /** Whether something can be selected that no shortcut selects. */
    internal val leavesChoicesToTheUser: Boolean
        get() {
            val all = (withShortcut(OnlineMetadataSelectionShortcut.ALL_AVAILABLE) ?: this).selection
            return fields.any { compared -> compared.field !in all && compared.proposals.any { it.isSelectable } }
        }

    private fun isMissing(field: OnlineMetadataFieldComparison): Boolean =
        field.stored.values.isEmpty() && field.stored.problem == null && leadingTag != LeadingTag.NOT_ALL_READABLE

    /** Whether [proposal] goes with the other half of its number and total once [selected] fields are changed. */
    private fun fitsItsPair(proposal: OnlineMetadataProposal, selected: Set<ReviewedMetadataField>): Boolean {
        val pair = PAIRS.firstOrNull { proposal.field == it.first || proposal.field == it.second } ?: return true
        val isNumber = proposal.field == pair.first
        val otherField = if (isNumber) pair.second else pair.first
        // Both halves are then of the same release.
        if (otherField in selected) return true
        val other = fields.firstOrNull { it.field == otherField } ?: return true
        if (other.stored.problem != null) return false
        val held = other.stored.values.map { it.text.toIntOrNull() }.distinct()
        if (held.isEmpty()) return true
        val kept = held.singleOrNull() ?: return false
        val stated = other.proposals.singleOrNull()?.value?.toIntOrNull()
        if (stated != null) return kept == stated
        val value = proposal.value.toIntOrNull() ?: return false
        return if (isNumber) value <= kept else kept <= value
    }

    private fun copy(selection: Map<ReviewedMetadataField, OnlineMetadataProposal>) =
        OnlineMetadataComparison(origin, target, recording, release, occurrence, duration, fields, leadingTag, selection)

    override fun toString(): String = "OnlineMetadataComparison(${fields.size} fields, ${selection.size} selected)"

    private companion object {
        /** Numbers with their totals, which describe one place together. */
        val PAIRS = listOf(
            ReviewedMetadataField.TRACK_NUMBER to ReviewedMetadataField.TRACK_TOTAL,
            ReviewedMetadataField.DISC_NUMBER to ReviewedMetadataField.DISC_TOTAL
        )
    }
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
                    stored = reviewed.storedIn(field),
                    proposals = stated[field].orEmpty()
                        .filterNot { (_, value) -> value.isBlank() || value in STATED_ABSENCE }
                        .map { (kind, value) -> proposal(reviewed, field, kind, value) }
                )
            },
            leadingTag = reviewed.leadingTag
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
        val stored = reviewed.storedIn(field)
        val current = stored.replaced
        // Where not everything could be read, the rest may well be something else.
        val isHeld = current == listOf(value) && stored.problem != StoredFieldProblem.NOT_ALL_READABLE
        val problem = if (isHeld) null else problem(reviewed, field, value)
        return OnlineMetadataProposal(
            field = field,
            kind = kind,
            value = value,
            stored = stored,
            status = when {
                problem != null -> OnlineMetadataProposalStatus.UNREPRESENTABLE
                current.isEmpty() -> OnlineMetadataProposalStatus.ADDS
                // Exactly: another case, punctuation or number of digits is a change the user should see.
                isHeld -> OnlineMetadataProposalStatus.UNCHANGED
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
        reviewed.storedIn(field).problem == StoredFieldProblem.NOT_ALL_READABLE -> OnlineMetadataProblem.EXISTING_VALUES_UNREADABLE
        value != value.trim() -> OnlineMetadataProblem.SURROUNDING_WHITE_SPACE
        field in SEVERAL_VALUES && VALUE_SEPARATOR in value -> OnlineMetadataProblem.CONTAINS_VALUE_SEPARATOR
        field == ReviewedMetadataField.DATE && !reviewed.canHoldDate(value) -> OnlineMetadataProblem.DATE_PRECISION
        !reviewed.canHold(field, value) -> OnlineMetadataProblem.VALUE_NOT_STORABLE
        reviewed.storedIn(field).problem == StoredFieldProblem.LOSES_PAIRED_VALUE -> OnlineMetadataProblem.LOSES_PAIRED_VALUE
        else -> null
    }
}
