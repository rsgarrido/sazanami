package io.github.rsgarrido.sazanami.online.musicbrainz

import io.github.rsgarrido.sazanami.online.OnlineBodyReader
import io.github.rsgarrido.sazanami.online.OnlineContentType
import io.github.rsgarrido.sazanami.online.catalog.InvalidJsonRecord
import io.github.rsgarrido.sazanami.online.catalog.MusicBrainzId
import io.github.rsgarrido.sazanami.online.catalog.OnlineCatalogJson
import io.github.rsgarrido.sazanami.online.catalog.OnlineCatalogResponseException
import io.github.rsgarrido.sazanami.online.catalog.WikidataEntityId
import io.github.rsgarrido.sazanami.online.catalog.jsonRecordOrNull
import io.github.rsgarrido.sazanami.online.catalog.optionalArray
import io.github.rsgarrido.sazanami.online.catalog.optionalBoolean
import io.github.rsgarrido.sazanami.online.catalog.optionalObject
import io.github.rsgarrido.sazanami.online.catalog.optionalPrimitive
import io.github.rsgarrido.sazanami.online.catalog.optionalText
import io.github.rsgarrido.sazanami.online.wikimedia.WikimediaUrls
import java.io.InputStream
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject

/**
 * Parses MusicBrainz artist JSON. Parsing only: no ranking, selection or persistence. The body is
 * untrusted: it must be UTF-8 JSON of the documented shape, the record count and every field's
 * length are bounded, and unknown fields are ignored.
 *
 * A record is rejected, never repaired, if its id or name is missing or invalid, or if a present
 * field has the wrong type, is too long or holds control characters. Dates and country codes
 * that do not have the documented form are treated as unknown. Exceptions thrown here are
 * unchecked, so the transport reports them as a malformed response.
 */
object MusicBrainzResponseParser {
    const val MAX_SEARCH_RECORDS = MusicBrainzRequests.MAX_SEARCH_LIMIT
    const val MAX_TEXT_FIELD_LENGTH = 1_024
    const val MAX_SHORT_FIELD_LENGTH = 64
    /** Relationships inspected for Wikidata links; prolific artists have hundreds of URLs. */
    const val MAX_RELATIONS = 2_000
    const val MAX_WIKIDATA_LINKS = 5

    private const val WIKIDATA_RELATION = "wikidata"
    private const val URL_TARGET = "url"
    private val PARTIAL_DATE = Regex("^[0-9]{4}(-[0-9]{2}(-[0-9]{2})?)?$")
    internal val COUNTRY = Regex("^[A-Z]{2}$")

    fun parseSearch(body: ByteArray, contentType: OnlineContentType?): MusicBrainzArtistSearchPage {
        val root = OnlineCatalogJson.parse(body, contentType) as? JsonObject
            ?: throw OnlineCatalogResponseException("Expected an object")
        val artists = jsonRecordOrNull { root["artists"].optionalArray() }
            ?: throw OnlineCatalogResponseException("Missing artists")
        val inspected = artists.take(MAX_SEARCH_RECORDS)
        val candidates = inspected.mapNotNull { jsonRecordOrNull { candidate(it) } }
        if (inspected.isNotEmpty() && candidates.isEmpty()) {
            throw OnlineCatalogResponseException("No valid artist record")
        }
        val unique = candidates.distinctBy { it.id }
        return MusicBrainzArtistSearchPage(
            candidates = unique,
            totalCount = jsonRecordOrNull { count(root["count"]) },
            skippedRecords = inspected.size - unique.size,
            truncated = artists.size > MAX_SEARCH_RECORDS
        )
    }

    /** The response must describe [expected]: an answer about another artist is malformed. */
    fun parseLookup(body: ByteArray, contentType: OnlineContentType?, expected: MusicBrainzId): MusicBrainzArtistDetails {
        val root = OnlineCatalogJson.parse(body, contentType) as? JsonObject
            ?: throw OnlineCatalogResponseException("Expected an object")
        val details = jsonRecordOrNull {
            val id = MusicBrainzId.parse(root["id"].optionalText(MAX_SHORT_FIELD_LENGTH)) ?: throw InvalidJsonRecord
            val relations = root["relations"].optionalArray().orEmpty()
            val inspected = relations.take(MAX_RELATIONS)
            MusicBrainzArtistDetails(
                id = id,
                name = root["name"].optionalText(MAX_TEXT_FIELD_LENGTH) ?: throw InvalidJsonRecord,
                disambiguation = root["disambiguation"].optionalText(MAX_TEXT_FIELD_LENGTH),
                type = root["type"].optionalText(MAX_SHORT_FIELD_LENGTH),
                wikidataEntities = inspected
                    .mapNotNull { relation -> jsonRecordOrNull { wikidataLink(relation) } }
                    .distinct()
                    .take(MAX_WIKIDATA_LINKS),
                relationsTruncated = relations.size > MAX_RELATIONS
            )
        } ?: throw OnlineCatalogResponseException("Invalid artist record")
        if (details.id != expected) throw OnlineCatalogResponseException("Unexpected artist")
        return details
    }

    private fun candidate(element: JsonElement): MusicBrainzArtistCandidate {
        val fields = element as? JsonObject ?: throw InvalidJsonRecord
        val lifeSpan = fields["life-span"].optionalObject()
        val endDate = date(lifeSpan?.get("end"))
        return MusicBrainzArtistCandidate(
            id = MusicBrainzId.parse(fields["id"].optionalText(MAX_SHORT_FIELD_LENGTH)) ?: throw InvalidJsonRecord,
            name = fields["name"].optionalText(MAX_TEXT_FIELD_LENGTH) ?: throw InvalidJsonRecord,
            sortName = fields["sort-name"].optionalText(MAX_TEXT_FIELD_LENGTH),
            disambiguation = fields["disambiguation"].optionalText(MAX_TEXT_FIELD_LENGTH),
            type = fields["type"].optionalText(MAX_SHORT_FIELD_LENGTH),
            country = fields["country"].optionalText(MAX_SHORT_FIELD_LENGTH)?.takeIf(COUNTRY::matches),
            area = fields["area"].optionalObject()?.get("name").optionalText(MAX_TEXT_FIELD_LENGTH),
            beginDate = date(lifeSpan?.get("begin")),
            endDate = endDate,
            ended = lifeSpan?.get("ended").optionalBoolean() ?: (endDate != null),
            score = score(fields["score"])
        )
    }

    internal fun date(element: JsonElement?): String? =
        element.optionalText(MAX_SHORT_FIELD_LENGTH)?.takeIf(PARTIAL_DATE::matches)

    /** An integer 0–100; older responses sent it as a numeric string. Anything else is unknown. */
    internal fun score(element: JsonElement?): Int? =
        element.optionalPrimitive()?.content?.toIntOrNull()?.takeIf { it in 0..100 }

    internal fun count(element: JsonElement?): Int? =
        element.optionalPrimitive()?.takeUnless { it.isString }?.content?.toIntOrNull()?.takeIf { it >= 0 }

    /** Null for any relationship that is not a current Wikidata URL link. */
    private fun wikidataLink(element: JsonElement): WikidataEntityId? {
        val fields = element as? JsonObject ?: throw InvalidJsonRecord
        if (fields["type"].optionalText(MAX_SHORT_FIELD_LENGTH) != WIKIDATA_RELATION) return null
        val target = fields["target-type"].optionalText(MAX_SHORT_FIELD_LENGTH)
        if (target != null && target != URL_TARGET) return null
        if (fields["ended"].optionalBoolean() == true) return null
        val resource = fields["url"].optionalObject()?.get("resource").optionalText(MAX_TEXT_FIELD_LENGTH)
        return WikimediaUrls.wikidataEntity(resource)
    }
}

/** Reads an artist search response on the transport's I/O thread. */
internal object MusicBrainzSearchReader : OnlineBodyReader<MusicBrainzArtistSearchPage> {
    override fun read(body: InputStream, contentType: OnlineContentType): MusicBrainzArtistSearchPage =
        MusicBrainzResponseParser.parseSearch(body.readBytes(), contentType)
}

/** Reads an artist lookup response on the transport's I/O thread. */
internal class MusicBrainzLookupReader(private val expected: MusicBrainzId) : OnlineBodyReader<MusicBrainzArtistDetails> {
    override fun read(body: InputStream, contentType: OnlineContentType): MusicBrainzArtistDetails =
        MusicBrainzResponseParser.parseLookup(body.readBytes(), contentType, expected)
}
