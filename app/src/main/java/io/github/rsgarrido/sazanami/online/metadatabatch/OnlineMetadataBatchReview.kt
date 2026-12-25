package io.github.rsgarrido.sazanami.online.metadatabatch

import io.github.rsgarrido.sazanami.data.BatchMetadataTargetId
import io.github.rsgarrido.sazanami.data.ReviewedMetadataField
import io.github.rsgarrido.sazanami.data.Song
import io.github.rsgarrido.sazanami.data.normalizedAlbumTitle
import io.github.rsgarrido.sazanami.online.OnlineAuthorizationTicket
import io.github.rsgarrido.sazanami.online.metadata.OnlineMetadataComparison
import io.github.rsgarrido.sazanami.online.metadata.OnlineMetadataFieldComparison
import io.github.rsgarrido.sazanami.online.metadata.OnlineMetadataOrigin
import io.github.rsgarrido.sazanami.online.metadata.OnlineMetadataProposal
import io.github.rsgarrido.sazanami.online.metadata.OnlineMetadataProposalStatus
import io.github.rsgarrido.sazanami.online.metadataplanning.OnlineMetadataPlan
import io.github.rsgarrido.sazanami.online.metadataplanning.OnlineMetadataPlanWarning
import io.github.rsgarrido.sazanami.online.metadataplanning.OnlineTrackMapping
import io.github.rsgarrido.sazanami.online.metadataplanning.warningsOf
import io.github.rsgarrido.sazanami.online.musicbrainz.MusicBrainzRelease

/** What the user has to accept on its own, besides confirming the changes. */
internal enum class OnlineMetadataBatchAcknowledgement {
    /** A file gets the values of a track although something says that it is another one, or not music at all. */
    CONTRADICTED_MATCHES,

    /** Several files get the values of one and the same track, as each was matched without regard to the other. */
    REPEATS_TRACKS,

    /** Only part of an album gets values that decide which album a track is in. */
    DIVIDES_ALBUM,

    /** The library may list a track in another album or under another artist than before. */
    REGROUPS_TRACKS,

    /** At least one change removes several values a file holds. */
    REPLACES_SEVERAL_VALUES,

    /**
     * The values are fictional test data, they are written into the actual music files, and this app
     * cannot reliably identify or remove them there afterwards. Debug builds only.
     */
    WRITES_SYNTHETIC_DATA
}

/** The exact changes to one music file: the place it is taken for, and what is replaced and kept. */
internal class OnlineMetadataBatchItem(
    internal val selected: OnlineMetadataBatchSong,
    /** The library's track as it was found for the review. */
    val song: Song,
    /** Whether the system has to be asked for access to the file. */
    val needsAccess: Boolean
) {
    val key: String get() = selected.key
    val comparison: OnlineMetadataComparison get() = selected.comparison

    /** With the baseline of the file that was read. No other one is written. */
    val target: BatchMetadataTargetId get() = comparison.target

    /** The release the user chose, the place on it, and what speaks for and against that. */
    val release: MusicBrainzRelease get() = selected.plan.release
    val mapping: OnlineTrackMapping = requireNotNull(selected.entry.mapping)

    /** One for each selected field, each with what the file holds there and what would stay beside it. */
    val changes: List<OnlineMetadataProposal> = comparison.selected

    /** The fields the file holds something for that nothing is selected for. They stay as they are. */
    val retained: List<OnlineMetadataFieldComparison> = changes.mapTo(HashSet()) { it.field }.let { changed ->
        comparison.fields.filter { it.stored.values.isNotEmpty() && it.field !in changed }
    }

    /** As in the plan, but only of what is selected. */
    val warnings: Set<OnlineMetadataPlanWarning> = warningsOf(mapping, comparison.leadingTag, changes)

    /** Never includes a path or a value. */
    override fun toString(): String = "OnlineMetadataBatchItem($mapping, ${changes.size} changes, $warnings)"
}

/** What is written to the files of one group, which the library has as one album or part of one. */
internal class OnlineMetadataBatchAlbum(val plan: OnlineMetadataPlan, val items: List<OnlineMetadataBatchItem>) {
    /** How many files of the group nothing is written to. */
    val leftOut: Int = plan.entries.size - items.size

    /** The album does not get all of the release: songs are missing here or left out, or the release is not fully known. */
    val isIncomplete: Boolean = leftOut > 0 || !plan.coversAlbum || plan.mayBeIncomplete || plan.unfilledPlaces > 0

    /**
     * Something written decides which album a track is in, and the album's files are not known to agree
     * on it afterwards. Values files hold already count as well as those they are given.
     */
    val mayBeDivided: Boolean = mayDivide()

    private fun mayDivide(): Boolean {
        val decisive = items.flatMapTo(HashSet()) { item -> item.comparison.regroupingChanges.map { it.field } }
        if (decisive.isEmpty()) return false
        if (!plan.coversAlbum) return true
        val written = items.associate { it.key to it.comparison }
        val files = plan.entries.map { written[it.target.referenceKey] ?: it.comparison ?: return true }
        // Discs have different numbers, so these are only known to agree where each is the release's own.
        val ofDiscs = decisive.filter { it == ReviewedMetadataField.DISC_NUMBER || it == ReviewedMetadataField.DISC_TOTAL }
        if (files.any { file -> ofDiscs.any { !file.agreesWithRelease(it) } }) return true
        return files.mapTo(HashSet()) { it.albumAfterwards() ?: return true }.size > 1
    }

    private fun OnlineMetadataComparison.agreesWithRelease(field: ReviewedMetadataField): Boolean =
        selected.any { it.field == field } ||
            fields.first { it.field == field }.proposals.singleOrNull()?.status == OnlineMetadataProposalStatus.UNCHANGED

    /** The title and artist the library tells the album by; null when they are not certain. */
    private fun OnlineMetadataComparison.albumAfterwards(): Pair<String, String>? {
        val album = valueAfterwards(ReviewedMetadataField.ALBUM) ?: return null
        val albumArtist = valueAfterwards(ReviewedMetadataField.ALBUM_ARTIST) ?: return null
        // Without an album artist, the library takes the track artist for it.
        val artist = albumArtist.ifBlank { valueAfterwards(ReviewedMetadataField.ARTIST) ?: return null }
        return normalizedAlbumTitle(album) to artist.trim().lowercase()
    }

    /** The one value of [field], blank when there is none, and null when there are several or not all could be read. */
    private fun OnlineMetadataComparison.valueAfterwards(field: ReviewedMetadataField): String? {
        selected.firstOrNull { it.field == field }?.let { return it.value }
        val stored = fields.first { it.field == field }.stored
        return if (stored.problem == null && stored.replaced.size <= 1) stored.replaced.firstOrNull().orEmpty() else null
    }

    override fun toString(): String = "OnlineMetadataBatchAlbum(${items.size} of ${plan.entries.size}, divided=$mayBeDivided)"
}

/**
 * The exact changes the user is asked to confirm: [selection] as it was when they asked for them, and
 * the library's track of each file. Selecting anything else, another place or release for a file, and
 * a planned file that changed all make another selection, and this review is then no longer current.
 * Immutable, held in memory only, and used up by being confirmed.
 */
internal class OnlineMetadataBatchReview(
    internal val selection: OnlineMetadataBatchSelection,
    /** Every file that is written, once, in the order they are written in. */
    val items: List<OnlineMetadataBatchItem>,
    /** The authorization the results came under, by group. Another one does not renew the review. */
    internal val tickets: Map<Long, OnlineAuthorizationTicket>,
    internal val selector: OnlineMetadataBatchSelector
) {
    val origin: OnlineMetadataOrigin get() = selection.origin
    val sessionId: Long = requireNotNull(selection.sessionId)
    val albums: List<OnlineMetadataBatchAlbum> = items.groupBy { it.selected.plan }.map { (plan, items) -> OnlineMetadataBatchAlbum(plan, items) }

    /**
     * The files, by key, that are taken for the same place on the same release as another one here. No
     * plan has two of them, but plans of songs that were looked up alone, or of two albums, may.
     */
    val sharingTrack: Set<String> = items.groupBy { it.release.id to it.mapping.track }.values
        .filter { it.size > 1 }.flatMapTo(HashSet()) { same -> same.map { it.key } }

    val required: Set<OnlineMetadataBatchAcknowledgement> = buildSet {
        val warnings = items.flatMapTo(HashSet()) { it.warnings }
        if (OnlineMetadataPlanWarning.MATCH_CONTRADICTED in warnings || OnlineMetadataPlanWarning.MAY_NOT_BE_AUDIO in warnings) {
            add(OnlineMetadataBatchAcknowledgement.CONTRADICTED_MATCHES)
        }
        if (sharingTrack.isNotEmpty()) add(OnlineMetadataBatchAcknowledgement.REPEATS_TRACKS)
        if (albums.any { it.mayBeDivided }) add(OnlineMetadataBatchAcknowledgement.DIVIDES_ALBUM)
        if (OnlineMetadataPlanWarning.MAY_REGROUP_ALBUM in warnings || OnlineMetadataPlanWarning.MAY_REGROUP_ARTIST in warnings) {
            add(OnlineMetadataBatchAcknowledgement.REGROUPS_TRACKS)
        }
        if (OnlineMetadataPlanWarning.REPLACES_SEVERAL_VALUES in warnings) add(OnlineMetadataBatchAcknowledgement.REPLACES_SEVERAL_VALUES)
        if (origin.isSynthetic) add(OnlineMetadataBatchAcknowledgement.WRITES_SYNTHETIC_DATA)
    }

    override fun toString(): String = "OnlineMetadataBatchReview(${items.size} files, $required)"
}

/** Why nothing was reviewed, or nothing was started. */
internal enum class OnlineMetadataBatchProblem {
    /** Online metadata was turned off since the results were found. Turning it on again does not bring them back. */
    NOT_AUTHORIZED,

    /** This build does not write values of this source into music files. */
    SOURCE_NOT_AVAILABLE,

    /** What is selected, a plan or the session changed since, or the review was used already. */
    STALE_REVIEW,

    /** No song that is included has a field selected. */
    NOTHING_SELECTED,

    /** The library no longer has some of the tracks as they were planned, or their files changed. */
    TRACKS_CHANGED,

    /** A batch is still under way, be it this one or one of the metadata editor. */
    IN_PROGRESS
}

internal sealed interface OnlineMetadataBatchReviewOutcome {
    class Ready(val review: OnlineMetadataBatchReview) : OnlineMetadataBatchReviewOutcome

    /** With the [files] that are the reason, by key. None of them is left out unasked. */
    class NotReviewed(val problem: OnlineMetadataBatchProblem, val files: Set<String> = emptySet()) : OnlineMetadataBatchReviewOutcome {
        override fun toString(): String = "NotReviewed($problem, ${files.size} files)"
    }
}

/** What came of confirming a review. What becomes of an accepted one is told by [OnlineMetadataBatchApplier.state]. */
internal sealed interface OnlineMetadataBatchConfirmation {
    data class Accepted(val id: String) : OnlineMetadataBatchConfirmation

    /** Nothing was started, and the review is still open. */
    data class AcknowledgementRequired(val missing: Set<OnlineMetadataBatchAcknowledgement>) : OnlineMetadataBatchConfirmation

    /** Nothing was started. */
    data class Refused(val problem: OnlineMetadataBatchProblem) : OnlineMetadataBatchConfirmation
}
