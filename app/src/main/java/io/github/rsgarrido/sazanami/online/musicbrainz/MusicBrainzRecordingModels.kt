package io.github.rsgarrido.sazanami.online.musicbrainz

import io.github.rsgarrido.sazanami.online.catalog.MusicBrainzId
import java.util.Locale

/**
 * A recording search: the track title, its credited artist and, if known, the title of an album it
 * is on, as the user reviewed them. Each is searched as a phrase in its own field, never as
 * MusicBrainz query syntax. There is deliberately no place for a duration, file name or path.
 */
class MusicBrainzRecordingSearchQuery(
    val title: String,
    val artist: String,
    val album: String? = null,
    val limit: Int = MusicBrainzRequests.DEFAULT_SEARCH_LIMIT
) {
    /** Never includes the search text. */
    override fun toString(): String = "MusicBrainzRecordingSearchQuery(album=${!album.isNullOrBlank()}, limit=$limit)"

    companion object {
        /**
         * The starting point for a search from the values a file itself holds, which the user may
         * edit. Not from the library's: where a file has no title or album, the library shows ones
         * made of its file and folder names, and those are never suggested for sending. Of several
         * artists only the first is suggested, as a credit joins them in words the file does not say.
         */
        fun fromEmbedded(
            title: String?,
            artists: List<String>,
            album: String?,
            limit: Int = MusicBrainzRequests.DEFAULT_SEARCH_LIMIT
        ) = MusicBrainzRecordingSearchQuery(
            title = title?.trim().orEmpty().takeUnless(MusicBrainzRecordingText::isUnknownTitle).orEmpty(),
            artist = artists.firstOrNull { it.isNotBlank() }?.trim().orEmpty()
                .takeUnless(MusicBrainzReleaseText::isLibraryArtistFallback).orEmpty(),
            album = album?.trim()?.takeUnless { it.isEmpty() || MusicBrainzReleaseText.isLibraryTitleFallback(it) },
            limit = limit
        )
    }
}

internal object MusicBrainzRecordingText {
    private val unknownTitles = setOf("unknown title", "<unknown>", "<unknown title>", "[unknown]", "[unknown title]")

    /** Unmistakable placeholders for a missing track title, never sent even if entered. */
    fun isUnknownTitle(text: String): Boolean = text.trim().lowercase(Locale.ROOT) in unknownTitles
}

/** An artist credit as printed: the names as credited there, with the words that join them. */
class MusicBrainzArtistCredit internal constructor(
    /** The complete credit, e.g. "A feat. B". */
    val text: String,
    /** Each name as credited, without the words between them. */
    val names: List<String>
) {
    override fun toString(): String = "MusicBrainzArtistCredit(${names.size})"
}

/**
 * One recording: a particular performance or mix, which may be a track of many releases. Null means
 * MusicBrainz did not state it.
 */
class MusicBrainzRecording internal constructor(
    val id: MusicBrainzId,
    val title: String,
    val credit: MusicBrainzArtistCredit?,
    val lengthMillis: Long?,
    /** MusicBrainz's comment telling it apart from similar ones, e.g. where it was recorded live. */
    val disambiguation: String?,
    val isVideo: Boolean?,
    /** Partial date of the earliest release with it; not that of any chosen release. */
    val firstReleaseDate: String?
) {
    /** Never includes titles, names or identifiers. */
    override fun toString(): String = "MusicBrainzRecording(length=$lengthMillis)"
}

/** What a recording search says about one release a recording is on: evidence only, never a choice. */
class MusicBrainzRecordingRelease internal constructor(
    val id: MusicBrainzId,
    val title: String,
    val date: String?,
    val country: String?,
    val status: String?,
    val group: MusicBrainzReleaseGroup?
) {
    override fun toString(): String = "MusicBrainzRecordingRelease($group)"
}

/** One recording search result. Nothing is selected automatically, however high its [score]. */
class MusicBrainzRecordingCandidate internal constructor(
    val recording: MusicBrainzRecording,
    /** At most [MusicBrainzRecordingParser.MAX_LISTED_RELEASES] of the releases it is on, as the search describes them. */
    val releases: List<MusicBrainzRecordingRelease>,
    /** MusicBrainz's relevance score, 0-100. A ranking hint only, never a selection. */
    val score: Int?
) {
    override fun toString(): String = "MusicBrainzRecordingCandidate(score=$score, releases=${releases.size})"
}

class MusicBrainzRecordingSearchPage internal constructor(
    /** In MusicBrainz's order. */
    val candidates: List<MusicBrainzRecordingCandidate>,
    /** How many recordings MusicBrainz reports matching in total, when stated. */
    val totalCount: Int?,
    /** Where the next page starts; null when there is none that would be requested. */
    val nextOffset: Int?,
    /** Records that were present but malformed or duplicated, and therefore left out. */
    val skippedRecords: Int
) {
    override fun toString(): String =
        "MusicBrainzRecordingSearchPage(${candidates.size}, total=$totalCount, next=$nextOffset, skipped=$skippedRecords)"
}

/** Some of the releases a recording is on. A page may well be shorter than was asked for. */
class MusicBrainzReleaseBrowsePage internal constructor(
    /** Individual releases in MusicBrainz's order; editions of one album are never merged. */
    val releases: List<MusicBrainzRelease>,
    val totalCount: Int,
    /** Where the next page starts, counted from the records that really arrived; null when there is none. */
    val nextOffset: Int?,
    val skippedRecords: Int
) {
    override fun toString(): String =
        "MusicBrainzReleaseBrowsePage(${releases.size}, total=$totalCount, next=$nextOffset, skipped=$skippedRecords)"
}

/** Where on its medium a track is: only a [REGULAR] one is among those the medium counts. */
enum class MusicBrainzTrackKind { REGULAR, PREGAP, DATA }

/** One track of one medium: a recording as this release presents it. */
class MusicBrainzTrack internal constructor(
    val id: MusicBrainzId,
    val kind: MusicBrainzTrackKind,
    /** As printed, e.g. "A1"; may not be a number at all. */
    val number: String?,
    /** Its numeric place on the medium. */
    val position: Int?,
    /** As on this release, which may differ from the recording's; null if it was not stated. */
    val title: String?,
    /** As on this release; null if it was not stated completely. */
    val credit: MusicBrainzArtistCredit?,
    val lengthMillis: Long?,
    val recording: MusicBrainzRecording
) {
    override fun toString(): String = "MusicBrainzTrack($kind, position=$position)"
}

class MusicBrainzTrackMedium internal constructor(
    val position: Int,
    /** A title of its own, e.g. of one disc in a box. */
    val title: String?,
    val format: String?,
    /** As stated by MusicBrainz, never counted here. */
    val trackCount: Int?,
    val tracks: List<MusicBrainzTrack>,
    /** False when fewer tracks arrived than the medium has, so others may exist that are not listed. */
    val listsEveryTrack: Boolean
) {
    override fun toString(): String = "MusicBrainzTrackMedium($position, tracks=${tracks.size}/$trackCount)"
}

/** One place a recording is found on a release. A recording may have several. */
class MusicBrainzTrackOccurrence internal constructor(val medium: MusicBrainzTrackMedium, val track: MusicBrainzTrack) {
    override fun toString(): String = "MusicBrainzTrackOccurrence(${medium.position}, ${track.position})"
}

class MusicBrainzReleaseTracks internal constructor(
    val release: MusicBrainzRelease,
    /** Every medium of the release, in MusicBrainz's order. */
    val media: List<MusicBrainzTrackMedium>
) {
    /**
     * Every track that is exactly [recording], in order. Another recording is never taken for it,
     * whatever its title: an empty result means this release does not (or no longer) have it.
     */
    fun occurrencesOf(recording: MusicBrainzId): List<MusicBrainzTrackOccurrence> = media.flatMap { medium ->
        medium.tracks.filter { it.recording.id == recording }.map { MusicBrainzTrackOccurrence(medium, it) }
    }

    override fun toString(): String = "MusicBrainzReleaseTracks(${media.size})"
}

/** The answer to looking up the tracks of one release identifier; see [MusicBrainzReleaseLookup]. */
sealed class MusicBrainzReleaseTracksLookup {
    class Matched internal constructor(val tracks: MusicBrainzReleaseTracks) : MusicBrainzReleaseTracksLookup() {
        override fun toString(): String = "Matched($tracks)"
    }

    /** MusicBrainz answered with another release, whose details are withheld and never adopted. */
    class DifferentRelease internal constructor(val reportedId: MusicBrainzId) : MusicBrainzReleaseTracksLookup() {
        override fun toString(): String = "DifferentRelease"
    }
}
