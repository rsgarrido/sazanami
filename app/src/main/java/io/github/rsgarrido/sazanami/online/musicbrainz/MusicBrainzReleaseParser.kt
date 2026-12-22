package io.github.rsgarrido.sazanami.online.musicbrainz

import io.github.rsgarrido.sazanami.online.OnlineBodyReader
import io.github.rsgarrido.sazanami.online.OnlineContentType
import io.github.rsgarrido.sazanami.online.catalog.InvalidJsonRecord
import io.github.rsgarrido.sazanami.online.catalog.MusicBrainzId
import io.github.rsgarrido.sazanami.online.catalog.OnlineCatalogJson
import io.github.rsgarrido.sazanami.online.catalog.OnlineCatalogResponseException
import io.github.rsgarrido.sazanami.online.catalog.OnlineCatalogText
import io.github.rsgarrido.sazanami.online.catalog.jsonRecordOrNull
import io.github.rsgarrido.sazanami.online.catalog.optionalArray
import io.github.rsgarrido.sazanami.online.catalog.optionalBoolean
import io.github.rsgarrido.sazanami.online.catalog.optionalObject
import io.github.rsgarrido.sazanami.online.catalog.optionalPrimitive
import io.github.rsgarrido.sazanami.online.catalog.optionalText
import java.io.InputStream
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject

/**
 * Parses MusicBrainz release JSON under the rules of [MusicBrainzResponseParser]: parsing only,
 * bounded, a record without a valid id and title or with a field of the wrong type is rejected,
 * and details without the documented form are unknown.
 */
object MusicBrainzReleaseParser {
    const val MAX_SEARCH_RECORDS = MusicBrainzRequests.MAX_SEARCH_LIMIT
    const val MAX_MEDIA = 100
    const val MAX_LABELS = 10

    private const val MAX_TEXT = MusicBrainzResponseParser.MAX_TEXT_FIELD_LENGTH
    private const val MAX_SHORT = MusicBrainzResponseParser.MAX_SHORT_FIELD_LENGTH

    fun parseSearch(body: ByteArray, contentType: OnlineContentType?): MusicBrainzReleaseSearchPage {
        val root = root(body, contentType)
        val releases = jsonRecordOrNull { root["releases"].optionalArray() }
            ?: throw OnlineCatalogResponseException("Missing releases")
        val inspected = releases.take(MAX_SEARCH_RECORDS)
        val candidates = inspected.mapNotNull { element ->
            jsonRecordOrNull {
                val fields = element as? JsonObject ?: throw InvalidJsonRecord
                MusicBrainzReleaseCandidate(release(fields), MusicBrainzResponseParser.score(fields["score"]))
            }
        }
        if (inspected.isNotEmpty() && candidates.isEmpty()) {
            throw OnlineCatalogResponseException("No valid release record")
        }
        val unique = candidates.distinctBy { it.release.id }
        return MusicBrainzReleaseSearchPage(
            candidates = unique,
            totalCount = jsonRecordOrNull { MusicBrainzResponseParser.count(root["count"]) },
            skippedRecords = inspected.size - unique.size,
            truncated = releases.size > MAX_SEARCH_RECORDS
        )
    }

    /** Only a record of [expected] itself is returned with its details. */
    fun parseLookup(body: ByteArray, contentType: OnlineContentType?, expected: MusicBrainzId): MusicBrainzReleaseLookup {
        val root = root(body, contentType)
        val release = jsonRecordOrNull { release(root) }
            ?: throw OnlineCatalogResponseException("Invalid release record")
        return if (release.id == expected) {
            MusicBrainzReleaseLookup.Matched(release)
        } else {
            MusicBrainzReleaseLookup.DifferentRelease(release.id)
        }
    }

    private fun root(body: ByteArray, contentType: OnlineContentType?): JsonObject =
        OnlineCatalogJson.parse(body, contentType) as? JsonObject
            ?: throw OnlineCatalogResponseException("Expected an object")

    private fun release(fields: JsonObject): MusicBrainzRelease {
        val media = fields["media"].optionalArray()?.map(::medium)?.takeUnless { it.isEmpty() }
        val group = fields["release-group"].optionalObject()
        return MusicBrainzRelease(
            id = MusicBrainzId.parse(fields["id"].optionalText(MAX_SHORT)) ?: throw InvalidJsonRecord,
            releaseGroupId = MusicBrainzId.parse(group?.get("id").optionalText(MAX_SHORT)),
            title = fields["title"].optionalText(MAX_TEXT) ?: throw InvalidJsonRecord,
            artistCredit = artistCredit(fields["artist-credit"]),
            date = MusicBrainzResponseParser.date(fields["date"]),
            country = fields["country"].optionalText(MAX_SHORT)?.takeIf(MusicBrainzResponseParser.COUNTRY::matches),
            status = fields["status"].optionalText(MAX_SHORT),
            disambiguation = fields["disambiguation"].optionalText(MAX_TEXT),
            labels = fields["label-info"].optionalArray().orEmpty().mapNotNull(::label).take(MAX_LABELS),
            barcode = fields["barcode"].optionalText(MAX_SHORT),
            media = media.orEmpty().take(MAX_MEDIA),
            mediaCount = media?.size,
            trackCount = MusicBrainzResponseParser.count(fields["track-count"]) ?: media?.let(::totalTracks),
            artwork = fields["cover-art-archive"].optionalObject()?.let(::artwork)
        )
    }

    /** Null unless every medium states its track count: a partial sum would be a wrong total. */
    private fun totalTracks(media: List<MusicBrainzMedium>): Int? {
        val counts = media.mapNotNull { it.trackCount?.toLong() }
        return counts.takeIf { it.size == media.size }?.sum()?.takeIf { it <= Int.MAX_VALUE }?.toInt()
    }

    /**
     * "disc-count" is deliberately not read: it counts the known disc IDs (pressings) of one
     * medium, not discs.
     */
    private fun medium(element: JsonElement): MusicBrainzMedium {
        val fields = element as? JsonObject ?: throw InvalidJsonRecord
        return MusicBrainzMedium(
            position = MusicBrainzResponseParser.count(fields["position"]),
            format = fields["format"].optionalText(MAX_SHORT),
            trackCount = MusicBrainzResponseParser.count(fields["track-count"])
        )
    }

    private fun label(element: JsonElement): MusicBrainzReleaseLabel? {
        val fields = element as? JsonObject ?: throw InvalidJsonRecord
        val name = fields["label"].optionalObject()?.get("name").optionalText(MAX_TEXT)
        val catalogNumber = fields["catalog-number"].optionalText(MAX_TEXT)
        return if (name == null && catalogNumber == null) null else MusicBrainzReleaseLabel(name, catalogNumber)
    }

    /** Names with their join phrases. Null rather than partial if a name is missing or it is too long. */
    private fun artistCredit(element: JsonElement?): String? {
        val credits = element.optionalArray() ?: return null
        val credit = StringBuilder()
        for (entry in credits) {
            val fields = entry as? JsonObject ?: throw InvalidJsonRecord
            val name = fields["name"].optionalText(MAX_TEXT)
                ?: fields["artist"].optionalObject()?.get("name").optionalText(MAX_TEXT)
                ?: return null
            credit.append(name).append(joinPhrase(fields["joinphrase"]))
            if (credit.length > MAX_TEXT) return null
        }
        return credit.toString().takeUnless { it.isBlank() }
    }

    /** Unlike other text, a join phrase that is only a space matters. */
    private fun joinPhrase(element: JsonElement?): String {
        val value = element.optionalPrimitive() ?: return ""
        if (!value.isString || value.content.length > MAX_TEXT || !OnlineCatalogText.isWellFormed(value.content)) {
            throw InvalidJsonRecord
        }
        return value.content
    }

    private fun artwork(fields: JsonObject) = MusicBrainzArtworkIndicators(
        hasArtwork = fields["artwork"].optionalBoolean(),
        hasFront = fields["front"].optionalBoolean(),
        hasBack = fields["back"].optionalBoolean(),
        imageCount = MusicBrainzResponseParser.count(fields["count"]),
        isDarkened = fields["darkened"].optionalBoolean()
    )
}

/** Reads a release search response on the transport's I/O thread. */
internal object MusicBrainzReleaseSearchReader : OnlineBodyReader<MusicBrainzReleaseSearchPage> {
    override fun read(body: InputStream, contentType: OnlineContentType): MusicBrainzReleaseSearchPage =
        MusicBrainzReleaseParser.parseSearch(body.readBytes(), contentType)
}

/** Reads a release lookup response on the transport's I/O thread. */
internal class MusicBrainzReleaseLookupReader(private val expected: MusicBrainzId) : OnlineBodyReader<MusicBrainzReleaseLookup> {
    override fun read(body: InputStream, contentType: OnlineContentType): MusicBrainzReleaseLookup =
        MusicBrainzReleaseParser.parseLookup(body.readBytes(), contentType, expected)
}
