package io.github.rsgarrido.sazanami.online.musicbrainz

import io.github.rsgarrido.sazanami.online.catalog.MusicBrainzId
import io.github.rsgarrido.sazanami.online.catalog.WikidataEntityId

/**
 * An artist search. [text] is the artist name or text the user confirmed; it is searched as
 * plain terms (never as MusicBrainz query syntax) across names, aliases and sort names.
 */
class MusicBrainzArtistSearchQuery(
    val text: String,
    val limit: Int = MusicBrainzRequests.DEFAULT_SEARCH_LIMIT
) {
    /** Never includes the search text. */
    override fun toString(): String = "MusicBrainzArtistSearchQuery(limit=$limit)"
}

/**
 * One artist search result, text only: nothing here refers to a picture, and nothing is selected
 * automatically. Everything that tells same-named artists apart is kept as MusicBrainz sent it,
 * above all [disambiguation].
 */
class MusicBrainzArtistCandidate internal constructor(
    val id: MusicBrainzId,
    val name: String,
    val sortName: String?,
    /** MusicBrainz's comment distinguishing this artist from others with the same name. */
    val disambiguation: String?,
    /** As MusicBrainz names it, e.g. "Person" or "Group". */
    val type: String?,
    /** ISO 3166-1 style code (MusicBrainz also uses codes such as "XW"). */
    val country: String?,
    val area: String?,
    /** Partial dates: "YYYY", "YYYY-MM" or "YYYY-MM-DD". */
    val beginDate: String?,
    val endDate: String?,
    val ended: Boolean,
    /** MusicBrainz's relevance score, 0–100. A ranking hint only, never a selection. */
    val score: Int?
) {
    /** Never includes names or identifiers. */
    override fun toString(): String = "MusicBrainzArtistCandidate(score=$score)"
}

class MusicBrainzArtistSearchPage internal constructor(
    val candidates: List<MusicBrainzArtistCandidate>,
    /** How many artists MusicBrainz reports matching in total, when stated. */
    val totalCount: Int?,
    /** Records that were present but malformed or duplicated, and therefore left out. */
    val skippedRecords: Int,
    /** True if more records arrived than are accepted; the rest were ignored. */
    val truncated: Boolean
) {
    override fun toString(): String =
        "MusicBrainzArtistSearchPage(${candidates.size}, total=$totalCount, skipped=$skippedRecords, truncated=$truncated)"
}

/** The artist the user chose, with the Wikidata items MusicBrainz links it to. */
class MusicBrainzArtistDetails internal constructor(
    val id: MusicBrainzId,
    val name: String,
    val disambiguation: String?,
    val type: String?,
    /** Current (not ended) Wikidata links, in MusicBrainz's order, without duplicates. */
    val wikidataEntities: List<WikidataEntityId>,
    /** True if more relationships arrived than are inspected; the rest were ignored. */
    val relationsTruncated: Boolean
) {
    override fun toString(): String =
        "MusicBrainzArtistDetails(wikidata=${wikidataEntities.size}, truncated=$relationsTruncated)"
}
