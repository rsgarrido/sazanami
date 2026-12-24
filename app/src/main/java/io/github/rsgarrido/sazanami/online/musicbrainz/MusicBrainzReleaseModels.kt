package io.github.rsgarrido.sazanami.online.musicbrainz

import io.github.rsgarrido.sazanami.online.catalog.MusicBrainzId
import java.util.Locale

/**
 * A release search: the album title and, if known, its credited artist, as the user confirmed
 * them. Each is searched as a phrase in its own field, never as MusicBrainz query syntax. Without
 * an [artist] (a compilation, or an unknown one) only the title is searched.
 */
class MusicBrainzReleaseSearchQuery(
    val title: String,
    val artist: String? = null,
    val limit: Int = MusicBrainzRequests.DEFAULT_SEARCH_LIMIT
) {
    /** Never includes the search text. */
    override fun toString(): String = "MusicBrainzReleaseSearchQuery(artist=${!artist.isNullOrBlank()}, limit=$limit)"

    companion object {
        /**
         * The starting point for a search from the library's own album title and artist text. Text
         * the library shows because it knows nothing better ("Unknown Album", "Unknown Artist",
         * "Various Artists") is left out, so the user sees an empty field and can fill it in.
         */
        fun fromLibrary(
            title: String?,
            artist: String?,
            limit: Int = MusicBrainzRequests.DEFAULT_SEARCH_LIMIT
        ) = MusicBrainzReleaseSearchQuery(
            title = title?.trim().orEmpty().takeUnless(MusicBrainzReleaseText::isLibraryTitleFallback).orEmpty(),
            artist = artist?.trim()?.takeUnless { it.isEmpty() || MusicBrainzReleaseText.isLibraryArtistFallback(it) },
            limit = limit
        )
    }
}

/** Placeholder texts that stand for missing metadata in the library and in Android's media index. */
internal object MusicBrainzReleaseText {
    private val unknownTitles = setOf("unknown album", "<unknown>", "<unknown album>", "[unknown]", "[unknown album]")
    private val unknownArtists = setOf("unknown artist", "<unknown>", "<unknown artist>", "[unknown]", "[unknown artist]")
    private val whitespace = Regex("\\s+")

    /** Unmistakable placeholders, never sent even if entered. */
    fun isUnknownTitle(text: String): Boolean = normalized(text) in unknownTitles

    fun isUnknownArtist(text: String): Boolean = normalized(text) in unknownArtists

    /** Also texts that may be real when a user enters them, but mean nothing coming from the library. */
    fun isLibraryTitleFallback(text: String): Boolean = isUnknownTitle(text) || normalized(text) == "unknown"

    fun isLibraryArtistFallback(text: String): Boolean =
        isUnknownArtist(text) || normalized(text) in setOf("unknown", "various artists")

    private fun normalized(text: String) = text.trim().replace(whitespace, " ").lowercase(Locale.ROOT)
}

/**
 * One release: a specific edition of an album, not the album in general (that is its release
 * group). Every detail is as MusicBrainz states it; null or an empty list means MusicBrainz did
 * not state it, and nothing is filled in from other details or editions.
 */
class MusicBrainzRelease internal constructor(
    val id: MusicBrainzId,
    /** The album this is an edition of. Identifies related editions, never a source of artwork. */
    val releaseGroupId: MusicBrainzId?,
    val title: String,
    /** The complete credit as printed, e.g. "A feat. B"; null if any part of it is missing. */
    val artistCredit: String?,
    /** Partial date: "YYYY", "YYYY-MM" or "YYYY-MM-DD". */
    val date: String?,
    /** ISO 3166-1 style code (MusicBrainz also uses codes such as "XW" for worldwide). */
    val country: String?,
    /** As MusicBrainz names it, e.g. "Official" or "Bootleg". */
    val status: String?,
    /** MusicBrainz's comment distinguishing this release from similar ones. */
    val disambiguation: String?,
    /** At most [MusicBrainzReleaseParser.MAX_LABELS], in MusicBrainz's order. */
    val labels: List<MusicBrainzReleaseLabel>,
    val barcode: String?,
    /** At most [MusicBrainzReleaseParser.MAX_MEDIA], in MusicBrainz's order. */
    val media: List<MusicBrainzMedium>,
    /** Number of discs or other media, including any beyond [media]. */
    val mediaCount: Int?,
    /** Tracks on all media, as stated or, when every medium states its own, their sum. */
    val trackCount: Int?,
    /** Null when the response did not describe artwork, which does not mean there is none. */
    val artwork: MusicBrainzArtworkIndicators?,
    /** What all editions of the album share; null when the response said nothing about it. */
    val group: MusicBrainzReleaseGroup? = null
) {
    /** Never includes titles, names or identifiers. */
    override fun toString(): String = "MusicBrainzRelease(media=$mediaCount, tracks=$trackCount)"
}

/** The album a release is an edition of, as far as MusicBrainz describes it. */
class MusicBrainzReleaseGroup internal constructor(
    /** As MusicBrainz names it, e.g. "Album", "Single" or "EP". */
    val primaryType: String?,
    /** As MusicBrainz names them, e.g. "Live", "Compilation" or "Remix". At most [MusicBrainzReleaseParser.MAX_SECONDARY_TYPES]. */
    val secondaryTypes: List<String>,
    /** The date of its earliest edition; partial like [MusicBrainzRelease.date], and not that of any chosen edition. */
    val firstReleaseDate: String?
) {
    override fun toString(): String = "MusicBrainzReleaseGroup($primaryType, $secondaryTypes)"
}

class MusicBrainzReleaseLabel internal constructor(val name: String?, val catalogNumber: String?) {
    override fun toString(): String = "MusicBrainzReleaseLabel"
}

class MusicBrainzMedium internal constructor(
    val position: Int?,
    /** As MusicBrainz names it, e.g. "CD" or "12" Vinyl". */
    val format: String?,
    val trackCount: Int?
) {
    override fun toString(): String = "MusicBrainzMedium($position, $format, tracks=$trackCount)"
}

/** What MusicBrainz says about a release's artwork. Indicators only: they locate no image. */
class MusicBrainzArtworkIndicators internal constructor(
    val hasArtwork: Boolean?,
    val hasFront: Boolean?,
    val hasBack: Boolean?,
    val imageCount: Int?,
    /** The artwork was taken down and is not to be offered. */
    val isDarkened: Boolean?
) {
    override fun toString(): String =
        "MusicBrainzArtworkIndicators(any=$hasArtwork, front=$hasFront, back=$hasBack, count=$imageCount, darkened=$isDarkened)"
}

/** One release search result. Nothing is selected automatically, however high its [score]. */
class MusicBrainzReleaseCandidate internal constructor(
    val release: MusicBrainzRelease,
    /** MusicBrainz's relevance score, 0–100. A ranking hint only, never a selection. */
    val score: Int?
) {
    override fun toString(): String = "MusicBrainzReleaseCandidate(score=$score)"
}

class MusicBrainzReleaseSearchPage internal constructor(
    /** Individual releases in MusicBrainz's order; editions of one album are never merged. */
    val candidates: List<MusicBrainzReleaseCandidate>,
    /** How many releases MusicBrainz reports matching in total, when stated. */
    val totalCount: Int?,
    /** Records that were present but malformed or duplicated, and therefore left out. */
    val skippedRecords: Int,
    /** True if more records arrived than are accepted; the rest were ignored. */
    val truncated: Boolean,
    /** Where the next page starts; null when there is none that would be requested, or no pages were asked for. */
    val nextOffset: Int? = null
) {
    override fun toString(): String =
        "MusicBrainzReleaseSearchPage(${candidates.size}, total=$totalCount, next=$nextOffset, skipped=$skippedRecords, truncated=$truncated)"
}

/** The answer to looking up one release identifier. */
sealed class MusicBrainzReleaseLookup {
    /** The release that was asked for. */
    class Matched internal constructor(val release: MusicBrainzRelease) : MusicBrainzReleaseLookup() {
        override fun toString(): String = "Matched($release)"
    }

    /**
     * MusicBrainz answered with a different release. It does so for identifiers merged into
     * another release, but the response does not say so, and a merge cannot be told from a wrong
     * answer. The other release's details are therefore withheld: using it needs a new choice by
     * the user and a lookup of [reportedId] that matches.
     */
    class DifferentRelease internal constructor(val reportedId: MusicBrainzId) : MusicBrainzReleaseLookup() {
        override fun toString(): String = "DifferentRelease"
    }
}
