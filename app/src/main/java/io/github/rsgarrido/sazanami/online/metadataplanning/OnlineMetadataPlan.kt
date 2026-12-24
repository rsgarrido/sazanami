package io.github.rsgarrido.sazanami.online.metadataplanning

import io.github.rsgarrido.sazanami.data.BatchMetadataTargetId
import io.github.rsgarrido.sazanami.data.LeadingTag
import io.github.rsgarrido.sazanami.data.ReviewedEmbeddedMetadata
import io.github.rsgarrido.sazanami.data.ReviewedMetadataField
import io.github.rsgarrido.sazanami.online.lyrics.OnlineLyricsText
import io.github.rsgarrido.sazanami.online.metadata.OnlineMetadataComparer
import io.github.rsgarrido.sazanami.online.metadata.OnlineMetadataComparison
import io.github.rsgarrido.sazanami.online.metadata.OnlineMetadataFieldComparison
import io.github.rsgarrido.sazanami.online.metadata.OnlineMetadataOrigin
import io.github.rsgarrido.sazanami.online.metadata.OnlineMetadataProposal
import io.github.rsgarrido.sazanami.online.metadata.OnlineMetadataProposalStatus
import io.github.rsgarrido.sazanami.online.metadata.OnlineTrackMatch
import io.github.rsgarrido.sazanami.online.musicbrainz.MusicBrainzRelease
import io.github.rsgarrido.sazanami.online.musicbrainz.MusicBrainzReleaseSearchQuery
import io.github.rsgarrido.sazanami.online.musicbrainz.MusicBrainzReleaseTracks

/** What the user should know of a file's entry before deciding on it. None of it keeps them from deciding. */
enum class OnlineMetadataPlanWarning {
    /** The place is only suggested; the user has not chosen it. */
    MATCH_ONLY_SUGGESTED,

    /** Something about the file and its place differs as it may for the same track; see [OnlineTrackEvidence.doubtful]. */
    MATCH_DOUBTFUL,

    /** Something says that the file is another track than the chosen one; see [OnlineTrackEvidence.conflicting]. */
    MATCH_CONTRADICTED,

    /** The place is a video or data track. */
    MAY_NOT_BE_AUDIO,

    /** A field holds several values, all of which one value would replace. */
    REPLACES_SEVERAL_VALUES,

    /** The file would keep another value beside a proposed one, under another name or in an older tag. */
    VALUES_REMAIN,

    /** An older tag in the file stays, and not all of it could be read. */
    LEADING_TAG_UNREADABLE,

    /** Some proposal decides which album the library puts the track in. */
    MAY_REGROUP_ALBUM,

    /** Some proposal decides which artist the library lists the track under. */
    MAY_REGROUP_ARTIST
}

/** What is planned for one file: nothing, unless it has a [mapping] and was still the file that was read. */
class OnlineMetadataPlanEntry internal constructor(
    /** The exact file; with the baseline of what [comparison] was made with, if there is one. */
    val target: BatchMetadataTargetId,
    val fileStatus: OnlinePlanFileStatus,
    /** Null for a file that could not be matched because it was not read, or is no longer what was. */
    val assessment: OnlineTrackAssessment?,
    val mapping: OnlineTrackMapping?,
    /** Everything the file holds beside everything proposed, with nothing selected. */
    val comparison: OnlineMetadataComparison?
) {
    init {
        require(comparison == null || (mapping != null && fileStatus == OnlinePlanFileStatus.READY)) { "Only a mapped file is compared" }
        require(comparison == null || comparison.occurrence.track.id == mapping?.track) { "Compared with another track" }
    }

    /** What could be written if the user selects it. A field may have several alternatives. */
    val eligible: List<OnlineMetadataProposal> = proposals().filter { it.isSelectable }

    /** What the release states but the file cannot take as it is, each with its [OnlineMetadataProposal.problem]. */
    val unsupported: List<OnlineMetadataProposal> = proposals().filter { it.status == OnlineMetadataProposalStatus.UNREPRESENTABLE }

    /** The fields the file holds a value for that nothing here would replace: the same, or nothing usable is stated. */
    val retained: List<OnlineMetadataFieldComparison> = comparison?.fields.orEmpty()
        .filter { field -> field.stored.values.isNotEmpty() && field.proposals.none { it.isSelectable } }

    val warnings: Set<OnlineMetadataPlanWarning> =
        if (comparison == null || mapping == null) emptySet() else warningsOf(mapping, comparison.leadingTag, eligible)

    private fun proposals(): List<OnlineMetadataProposal> = comparison?.fields.orEmpty().flatMap { it.proposals }

    /** Never includes a path or a value. */
    override fun toString(): String = "OnlineMetadataPlanEntry($fileStatus, $mapping, ${eligible.size} eligible, $warnings)"
}

/** What to warn of before any of [proposals] is written to a file that is taken for the place of [mapping]. */
internal fun warningsOf(
    mapping: OnlineTrackMapping,
    leadingTag: LeadingTag,
    proposals: List<OnlineMetadataProposal>
): Set<OnlineMetadataPlanWarning> = buildSet {
    val evidence = mapping.evidence
    if (!mapping.isChosen) add(OnlineMetadataPlanWarning.MATCH_ONLY_SUGGESTED)
    if (evidence.doubtful.isNotEmpty()) add(OnlineMetadataPlanWarning.MATCH_DOUBTFUL)
    if (evidence.conflicting.isNotEmpty()) add(OnlineMetadataPlanWarning.MATCH_CONTRADICTED)
    if (evidence.mayNotBeAudio) add(OnlineMetadataPlanWarning.MAY_NOT_BE_AUDIO)
    if (proposals.any { it.replacesSeveralValues }) add(OnlineMetadataPlanWarning.REPLACES_SEVERAL_VALUES)
    if (proposals.any { it.remaining.isNotEmpty() }) add(OnlineMetadataPlanWarning.VALUES_REMAIN)
    if (leadingTag == LeadingTag.NOT_ALL_READABLE) add(OnlineMetadataPlanWarning.LEADING_TAG_UNREADABLE)
    if (proposals.any { it.mayRegroupAlbum }) add(OnlineMetadataPlanWarning.MAY_REGROUP_ALBUM)
    if (proposals.any { it.mayRegroupArtist }) add(OnlineMetadataPlanWarning.MAY_REGROUP_ARTIST)
}

/**
 * What the one release chosen for a group of files proposes for each of them. Immutable and to be
 * read only: nothing in it is selected or confirmed, and it has no way to write. Whoever acts on it
 * has to have the user confirm it, and every file confirmed as the one that was read.
 */
class OnlineMetadataPlan internal constructor(
    val origin: OnlineMetadataOrigin,
    /** The session and the group of it this was made in. */
    val sessionId: Long,
    val groupId: Long,
    /** The exact edition the user chose. */
    val release: MusicBrainzRelease,
    /** Every file of the group once, in album order, also those nothing is planned for. */
    val entries: List<OnlineMetadataPlanEntry>,
    /** The provider did not list every track, so a file without a place may be on the release all the same. */
    val mayBeIncomplete: Boolean,
    /** Whether [entries] are all files of the library's album. */
    val coversAlbum: Boolean,
    /** How many places on the release no file is mapped to, such as those of songs the library does not have. */
    val unfilledPlaces: Int = 0
) {
    /** At most one for each file, and none two of the same place on the release. */
    val comparisons: List<OnlineMetadataComparison>
        get() = entries.mapNotNull { it.comparison }

    /**
     * Something proposed decides which album the library puts a track in, and part of the album has
     * no proposal: changing only the others may divide it.
     */
    val mayDivideAlbum: Boolean
        get() = entries.any { OnlineMetadataPlanWarning.MAY_REGROUP_ALBUM in it.warnings } &&
            (!coversAlbum || entries.any { it.comparison == null })

    override fun toString(): String = "OnlineMetadataPlan($groupId, ${entries.size} entries, ${comparisons.size} compared)"
}

/** Puts plans together from what was read and chosen. It reads no file, sends nothing and writes nothing. */
internal object OnlineMetadataPlanner {
    /** [target] has to be the file [metadata] was read from. */
    fun compare(
        origin: OnlineMetadataOrigin,
        target: BatchMetadataTargetId,
        metadata: ReviewedEmbeddedMetadata,
        tracks: MusicBrainzReleaseTracks,
        mapping: OnlineTrackMapping
    ): OnlineMetadataComparison = with(mapping.evidence) {
        OnlineMetadataComparer.compare(origin, target, metadata, tracks, OnlineTrackMatch(occurrence, duration))
    }

    /**
     * The starting point for finding the release of files that hold [read], which the user may edit.
     * Only what those that say anything agree on, from the files themselves: the library makes up
     * titles from folder names. An album artist is not guessed from one of several track artists.
     */
    fun suggestedQuery(read: List<ReviewedEmbeddedMetadata>, limit: Int): MusicBrainzReleaseSearchQuery {
        fun held(field: ReviewedMetadataField) = read.mapNotNull { metadata ->
            // Of several names only the first, as a credit joins them in words the file does not say.
            metadata.storedIn(field).primary.firstOrNull { it.isNotBlank() }?.trim()
        }
        fun List<String>.agreed() = distinctBy(OnlineLyricsText::identity).singleOrNull()
        return MusicBrainzReleaseSearchQuery.fromLibrary(
            title = held(ReviewedMetadataField.ALBUM).agreed(),
            artist = held(ReviewedMetadataField.ALBUM_ARTIST).ifEmpty { held(ReviewedMetadataField.ARTIST) }.agreed(),
            limit = limit
        )
    }
}
