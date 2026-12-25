package io.github.rsgarrido.sazanami.online.musicbrainz

import io.github.rsgarrido.sazanami.online.OnlineEndpointPolicy
import io.github.rsgarrido.sazanami.online.OnlineFeature
import io.github.rsgarrido.sazanami.online.OnlineHttpRequest
import io.github.rsgarrido.sazanami.online.catalog.MusicBrainzId
import io.github.rsgarrido.sazanami.online.catalog.OnlineCatalogQueryProblem
import io.github.rsgarrido.sazanami.online.catalog.OnlineCatalogRequest
import io.github.rsgarrido.sazanami.online.catalog.OnlineCatalogText
import java.util.Locale

/**
 * Builds MusicBrainz requests. Scheme, host and path are fixed; identifiers are validated types;
 * search text is trimmed, validated and turned into plain search terms, so it can neither change
 * the endpoint nor use the query syntax. Only documented parameters are sent, and nothing about
 * local files or the device. Each request is built only for the features its data belongs to.
 */
object MusicBrainzRequests {
    const val MAX_SEARCH_TEXT_LENGTH = 200
    const val MIN_SEARCH_LIMIT = 1
    const val MAX_SEARCH_LIMIT = 25
    const val DEFAULT_SEARCH_LIMIT = 10

    /** Pages are never asked for beyond this many records: nobody chooses among more. */
    const val MAX_PAGE_OFFSET = 500

    internal const val QUERY = "query"
    internal const val LIMIT = "limit"
    internal const val OFFSET = "offset"
    internal const val FORMAT = "fmt"
    internal const val INCLUDE = "inc"
    internal const val FORMAT_JSON = "json"
    internal const val URL_RELATIONSHIPS = "url-rels"
    /** Space-separated (MusicBrainz documents '+', the same character in a query). No recordings. */
    internal const val RELEASE_DETAILS = "artist-credits labels media release-groups"
    internal const val RELEASE_TRACKS = "recordings $RELEASE_DETAILS"
    internal const val RELEASE_FIELD = "release"
    internal const val ARTIST_FIELD = "artist"
    internal const val RECORDING_FIELD = "recording"
    /** The parameter naming the recording whose releases are browsed. */
    internal const val RECORDING = "recording"

    /** Characters with a meaning in the Lucene query syntax MusicBrainz search uses. */
    private const val SYNTAX_CHARACTERS = "+-&|!(){}[]^\"~*?:\\/"
    /** Lucene's operators are only operators in uppercase. */
    private val OPERATORS = setOf("AND", "OR", "NOT")
    private val WHITESPACE = Regex("\\s+")

    fun searchArtists(feature: OnlineFeature, query: MusicBrainzArtistSearchQuery): OnlineCatalogRequest {
        requireArtistFeature(feature)
        val text = query.text.trim()
        val problem = textProblem(text) ?: limitProblem(query.limit)
        if (problem != null) return OnlineCatalogRequest.Invalid(problem)
        return OnlineCatalogRequest.Valid(
            request(
                feature = feature,
                endpointPolicy = MusicBrainzProvider.artistEndpoints,
                path = MusicBrainzProvider.ARTIST_PATH,
                parameters = listOf(
                    QUERY to searchTerms(text),
                    LIMIT to query.limit.toString(),
                    FORMAT to FORMAT_JSON
                ),
                maxResponseBytes = MusicBrainzProvider.MAX_SEARCH_RESPONSE_BYTES
            )
        )
    }

    /** The artist's own record with its URL relationships, where Wikidata links are found. */
    fun lookupArtist(feature: OnlineFeature, artist: MusicBrainzId): OnlineCatalogRequest {
        requireArtistFeature(feature)
        return OnlineCatalogRequest.Valid(
            request(
                feature = feature,
                endpointPolicy = MusicBrainzProvider.artistEndpoints,
                path = "${MusicBrainzProvider.ARTIST_PATH}/${artist.value}",
                parameters = listOf(INCLUDE to URL_RELATIONSHIPS, FORMAT to FORMAT_JSON),
                maxResponseBytes = MusicBrainzProvider.MAX_LOOKUP_RESPONSE_BYTES
            )
        )
    }

    /**
     * Searches releases by title and, unless [MusicBrainzReleaseSearchQuery.artist] is blank, by
     * credited artist; both must match. Exactly what was asked is sent, once: a query is never
     * relaxed, and one that contains a library placeholder is refused rather than sent without it.
     *
     * [offset] asks for one page of a list that can be continued, the first one at 0; without it only
     * the best matches are asked for.
     */
    fun searchReleases(
        feature: OnlineFeature,
        query: MusicBrainzReleaseSearchQuery,
        offset: Int? = null
    ): OnlineCatalogRequest {
        requireReleaseSearchFeature(feature)
        val title = query.title.trim()
        val artist = query.artist?.trim()?.takeUnless { it.isEmpty() }
        val problem = textProblem(title)
            ?: artist?.let(::textProblem)
            ?: OnlineCatalogQueryProblem.MISSING_SEARCH_TEXT.takeIf {
                MusicBrainzReleaseText.isUnknownTitle(title) ||
                    (artist != null && MusicBrainzReleaseText.isUnknownArtist(artist))
            }
            ?: limitProblem(query.limit)
            ?: offset?.let(::offsetProblem)
        if (problem != null) return OnlineCatalogRequest.Invalid(problem)
        return OnlineCatalogRequest.Valid(
            request(
                feature = feature,
                endpointPolicy = if (feature in MusicBrainzProvider.RELEASE_FEATURES) {
                    MusicBrainzProvider.releaseEndpoints
                } else {
                    MusicBrainzProvider.releaseListEndpoints
                },
                path = MusicBrainzProvider.RELEASE_PATH,
                parameters = listOfNotNull(
                    QUERY to releaseQuery(title, artist),
                    LIMIT to query.limit.toString(),
                    offset?.let { OFFSET to it.toString() },
                    FORMAT to FORMAT_JSON
                ),
                maxResponseBytes = MusicBrainzProvider.MAX_SEARCH_RESPONSE_BYTES
            )
        )
    }

    /** One release the user chose, with what tells it apart from other editions. */
    fun lookupRelease(feature: OnlineFeature, release: MusicBrainzId): OnlineCatalogRequest {
        requireReleaseFeature(feature)
        return OnlineCatalogRequest.Valid(
            request(
                feature = feature,
                endpointPolicy = MusicBrainzProvider.releaseEndpoints,
                path = "${MusicBrainzProvider.RELEASE_PATH}/${release.value}",
                parameters = listOf(INCLUDE to RELEASE_DETAILS, FORMAT to FORMAT_JSON),
                maxResponseBytes = MusicBrainzProvider.MAX_LOOKUP_RESPONSE_BYTES
            )
        )
    }

    /**
     * Searches recordings by title, credited artist and, unless blank, the title of a release they
     * are on; all must match. As with releases, exactly what was asked is sent, and a placeholder
     * is refused. The track's duration is never part of it. [offset] continues an earlier search.
     */
    fun searchRecordings(
        feature: OnlineFeature,
        query: MusicBrainzRecordingSearchQuery,
        offset: Int = 0
    ): OnlineCatalogRequest {
        requireMetadataFeature(feature)
        val title = query.title.trim()
        val artist = query.artist.trim()
        val album = query.album?.trim()?.takeUnless { it.isEmpty() }
        val problem = textProblem(title)
            ?: textProblem(artist)
            ?: album?.let(::textProblem)
            ?: OnlineCatalogQueryProblem.MISSING_SEARCH_TEXT.takeIf {
                MusicBrainzRecordingText.isUnknownTitle(title) || MusicBrainzReleaseText.isUnknownArtist(artist) ||
                    (album != null && MusicBrainzReleaseText.isUnknownTitle(album))
            }
            ?: limitProblem(query.limit)
            ?: offsetProblem(offset)
        if (problem != null) return OnlineCatalogRequest.Invalid(problem)
        return OnlineCatalogRequest.Valid(
            request(
                feature = feature,
                endpointPolicy = MusicBrainzProvider.recordingSearchEndpoints,
                path = MusicBrainzProvider.RECORDING_PATH,
                parameters = listOf(
                    QUERY to recordingQuery(title, artist, album),
                    LIMIT to query.limit.toString(),
                    OFFSET to offset.toString(),
                    FORMAT to FORMAT_JSON
                ),
                maxResponseBytes = MusicBrainzProvider.MAX_RECORDING_SEARCH_RESPONSE_BYTES
            )
        )
    }

    /** One page of the releases that [recording], which the user chose, is on. */
    fun browseReleases(
        feature: OnlineFeature,
        recording: MusicBrainzId,
        offset: Int = 0,
        limit: Int = MAX_SEARCH_LIMIT
    ): OnlineCatalogRequest {
        requireMetadataFeature(feature)
        (limitProblem(limit) ?: offsetProblem(offset))?.let { return OnlineCatalogRequest.Invalid(it) }
        return OnlineCatalogRequest.Valid(
            request(
                feature = feature,
                endpointPolicy = MusicBrainzProvider.releaseListEndpoints,
                path = MusicBrainzProvider.RELEASE_PATH,
                parameters = listOf(
                    RECORDING to recording.value,
                    INCLUDE to RELEASE_DETAILS,
                    LIMIT to limit.toString(),
                    OFFSET to offset.toString(),
                    FORMAT to FORMAT_JSON
                ),
                maxResponseBytes = MusicBrainzProvider.MAX_LOOKUP_RESPONSE_BYTES
            )
        )
    }

    /** One release the user chose, with every track on it. */
    fun lookupReleaseTracks(feature: OnlineFeature, release: MusicBrainzId): OnlineCatalogRequest {
        requireMetadataFeature(feature)
        return OnlineCatalogRequest.Valid(
            request(
                feature = feature,
                endpointPolicy = MusicBrainzProvider.releaseTracksEndpoints,
                path = "${MusicBrainzProvider.RELEASE_PATH}/${release.value}",
                parameters = listOf(INCLUDE to RELEASE_TRACKS, FORMAT to FORMAT_JSON),
                maxResponseBytes = MusicBrainzProvider.MAX_TRACKS_RESPONSE_BYTES
            )
        )
    }

    internal fun releaseQuery(title: String, artist: String?): String =
        phrases(RELEASE_FIELD to title, ARTIST_FIELD to artist)

    internal fun recordingQuery(title: String, artist: String, album: String?): String =
        phrases(RECORDING_FIELD to title, ARTIST_FIELD to artist, RELEASE_FIELD to album)

    /** Each value is one quoted phrase of its own field, so it cannot name fields or operators. */
    private fun phrases(vararg fields: Pair<String, String?>): String =
        fields.mapNotNull { (field, text) -> text?.let { "$field:\"${escaped(it)}\"" } }.joinToString(" AND ")

    /**
     * Plain search terms: every syntax character is escaped and uppercase operator words are
     * lowercased (search is case-insensitive), so "AC/DC" or "Earth, Wind & Fire" are searched
     * as written and "NOT" in a name is just a word.
     */
    internal fun searchTerms(text: String): String {
        return escaped(text).split(' ').joinToString(" ") { word ->
            if (word in OPERATORS) word.lowercase(Locale.ROOT) else word
        }
    }

    private fun escaped(text: String): String = buildString {
        text.replace(WHITESPACE, " ").forEach { c ->
            if (c in SYNTAX_CHARACTERS) append('\\')
            append(c)
        }
    }

    private fun textProblem(text: String): OnlineCatalogQueryProblem? = when {
        text.isEmpty() -> OnlineCatalogQueryProblem.MISSING_SEARCH_TEXT
        !OnlineCatalogText.isWellFormed(text) -> OnlineCatalogQueryProblem.INVALID_CHARACTERS
        OnlineCatalogText.codePointCount(text) > MAX_SEARCH_TEXT_LENGTH -> OnlineCatalogQueryProblem.TEXT_TOO_LONG
        else -> null
    }

    private fun limitProblem(limit: Int): OnlineCatalogQueryProblem? =
        OnlineCatalogQueryProblem.INVALID_LIMIT.takeIf { limit !in MIN_SEARCH_LIMIT..MAX_SEARCH_LIMIT }

    private fun offsetProblem(offset: Int): OnlineCatalogQueryProblem? =
        OnlineCatalogQueryProblem.INVALID_LIMIT.takeIf { offset !in 0..MAX_PAGE_OFFSET }

    private fun requireArtistFeature(feature: OnlineFeature) =
        require(feature in MusicBrainzProvider.ARTIST_FEATURES) { "Not a feature that looks up artists" }

    private fun requireReleaseFeature(feature: OnlineFeature) =
        require(feature in MusicBrainzProvider.RELEASE_FEATURES) { "Not a feature that looks up releases" }

    private fun requireReleaseSearchFeature(feature: OnlineFeature) =
        require(feature in MusicBrainzProvider.RELEASE_SEARCH_FEATURES) { "Not a feature that searches releases" }

    private fun requireMetadataFeature(feature: OnlineFeature) =
        require(feature in MusicBrainzProvider.METADATA_FEATURES) { "Not a feature that looks up metadata" }

    private fun request(
        feature: OnlineFeature,
        endpointPolicy: OnlineEndpointPolicy,
        path: String,
        parameters: List<Pair<String, String>>,
        maxResponseBytes: Long
    ) = OnlineHttpRequest(
        feature = feature,
        url = "${MusicBrainzProvider.BASE_URL}$path?${OnlineCatalogText.query(parameters)}",
        endpointPolicy = endpointPolicy,
        acceptedContentTypes = setOf(MusicBrainzProvider.JSON),
        maxResponseBytes = maxResponseBytes
    )
}
