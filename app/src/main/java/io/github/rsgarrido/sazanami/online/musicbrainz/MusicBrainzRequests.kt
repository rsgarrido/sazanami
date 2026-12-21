package io.github.rsgarrido.sazanami.online.musicbrainz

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
 * local files or the device.
 */
object MusicBrainzRequests {
    const val MAX_SEARCH_TEXT_LENGTH = 200
    const val MIN_SEARCH_LIMIT = 1
    const val MAX_SEARCH_LIMIT = 25
    const val DEFAULT_SEARCH_LIMIT = 10

    internal const val QUERY = "query"
    internal const val LIMIT = "limit"
    internal const val FORMAT = "fmt"
    internal const val INCLUDE = "inc"
    internal const val FORMAT_JSON = "json"
    internal const val URL_RELATIONSHIPS = "url-rels"

    /** Characters with a meaning in the Lucene query syntax MusicBrainz search uses. */
    private const val SYNTAX_CHARACTERS = "+-&|!(){}[]^\"~*?:\\/"
    /** Lucene's operators are only operators in uppercase. */
    private val OPERATORS = setOf("AND", "OR", "NOT")
    private val WHITESPACE = Regex("\\s+")

    fun searchArtists(feature: OnlineFeature, query: MusicBrainzArtistSearchQuery): OnlineCatalogRequest {
        val text = query.text.trim()
        val problem = when {
            text.isEmpty() -> OnlineCatalogQueryProblem.MISSING_SEARCH_TEXT
            !OnlineCatalogText.isWellFormed(text) -> OnlineCatalogQueryProblem.INVALID_CHARACTERS
            OnlineCatalogText.codePointCount(text) > MAX_SEARCH_TEXT_LENGTH -> OnlineCatalogQueryProblem.TEXT_TOO_LONG
            query.limit !in MIN_SEARCH_LIMIT..MAX_SEARCH_LIMIT -> OnlineCatalogQueryProblem.INVALID_LIMIT
            else -> null
        }
        if (problem != null) return OnlineCatalogRequest.Invalid(problem)
        return OnlineCatalogRequest.Valid(
            request(
                feature = feature,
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
    fun lookupArtist(feature: OnlineFeature, artist: MusicBrainzId): OnlineCatalogRequest =
        OnlineCatalogRequest.Valid(
            request(
                feature = feature,
                path = "${MusicBrainzProvider.ARTIST_PATH}/${artist.value}",
                parameters = listOf(INCLUDE to URL_RELATIONSHIPS, FORMAT to FORMAT_JSON),
                maxResponseBytes = MusicBrainzProvider.MAX_LOOKUP_RESPONSE_BYTES
            )
        )

    /**
     * Plain search terms: every syntax character is escaped and uppercase operator words are
     * lowercased (search is case-insensitive), so "AC/DC" or "Earth, Wind & Fire" are searched
     * as written and "NOT" in a name is just a word.
     */
    internal fun searchTerms(text: String): String {
        val escaped = buildString {
            text.replace(WHITESPACE, " ").forEach { c ->
                if (c in SYNTAX_CHARACTERS) append('\\')
                append(c)
            }
        }
        return escaped.split(' ').joinToString(" ") { word ->
            if (word in OPERATORS) word.lowercase(Locale.ROOT) else word
        }
    }

    private fun request(
        feature: OnlineFeature,
        path: String,
        parameters: List<Pair<String, String>>,
        maxResponseBytes: Long
    ) = OnlineHttpRequest(
        feature = feature,
        url = "${MusicBrainzProvider.BASE_URL}$path?${OnlineCatalogText.query(parameters)}",
        endpointPolicy = MusicBrainzProvider.descriptor.endpointPolicy,
        acceptedContentTypes = setOf(MusicBrainzProvider.JSON),
        maxResponseBytes = maxResponseBytes
    )
}
