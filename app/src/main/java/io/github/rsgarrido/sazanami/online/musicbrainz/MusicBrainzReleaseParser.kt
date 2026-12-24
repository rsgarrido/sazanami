package io.github.rsgarrido.sazanami.online.musicbrainz

import io.github.rsgarrido.sazanami.online.OnlineBodyReader
import io.github.rsgarrido.sazanami.online.OnlineContentType
import io.github.rsgarrido.sazanami.online.catalog.InvalidJsonRecord
import io.github.rsgarrido.sazanami.online.catalog.MusicBrainzId
import io.github.rsgarrido.sazanami.online.catalog.OnlineCatalogJson
import io.github.rsgarrido.sazanami.online.catalog.OnlineCatalogResponseException
import io.github.rsgarrido.sazanami.online.catalog.jsonRecordOrNull
import io.github.rsgarrido.sazanami.online.catalog.optionalArray
import io.github.rsgarrido.sazanami.online.catalog.optionalBoolean
import io.github.rsgarrido.sazanami.online.catalog.optionalObject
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
    const val MAX_SECONDARY_TYPES = 20

    private const val MAX_TEXT = MusicBrainzResponseParser.MAX_TEXT_FIELD_LENGTH
    private const val MAX_SHORT = MusicBrainzResponseParser.MAX_SHORT_FIELD_LENGTH

    fun parseSearch(body: ByteArray, contentType: OnlineContentType?): MusicBrainzReleaseSearchPage {
        val root = root(body, contentType)
        val releases = jsonRecordOrNull { root["releases"].optionalArray() }
            ?: throw OnlineCatalogResponseException("Missing releases")
        val inspected = releases.take(MAX_SEARCH_RECORDS)
        val unique = candidates(inspected)
        return MusicBrainzReleaseSearchPage(
            candidates = unique,
            totalCount = jsonRecordOrNull { MusicBrainzResponseParser.count(root["count"]) },
            skippedRecords = inspected.size - unique.size,
            truncated = releases.size > MAX_SEARCH_RECORDS
        )
    }

    /** The page of at most [limit] releases that was asked for from [offset] on, by the rules of [MusicBrainzPages]. */
    fun parseSearchPage(body: ByteArray, contentType: OnlineContentType?, offset: Int, limit: Int): MusicBrainzReleaseSearchPage {
        val root = root(body, contentType)
        val records = MusicBrainzPages.records(root, "releases", limit)
        MusicBrainzPages.requireOffset(root["offset"], offset, required = false)
        val total = MusicBrainzPages.count(root["count"])
        val unique = candidates(records)
        return MusicBrainzReleaseSearchPage(
            candidates = unique,
            totalCount = total,
            skippedRecords = records.size - unique.size,
            truncated = false,
            nextOffset = total?.let { MusicBrainzPages.nextOffset(offset, records.size, it) }
        )
    }

    /** Every valid release once, in order. */
    private fun candidates(records: List<JsonElement>): List<MusicBrainzReleaseCandidate> {
        val candidates = records.mapNotNull { element ->
            jsonRecordOrNull {
                val fields = element as? JsonObject ?: throw InvalidJsonRecord
                MusicBrainzReleaseCandidate(release(fields), MusicBrainzResponseParser.score(fields["score"]))
            }
        }
        if (records.isNotEmpty() && candidates.isEmpty()) {
            throw OnlineCatalogResponseException("No valid release record")
        }
        return candidates.distinctBy { it.release.id }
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

    internal fun root(body: ByteArray, contentType: OnlineContentType?): JsonObject =
        OnlineCatalogJson.parse(body, contentType) as? JsonObject
            ?: throw OnlineCatalogResponseException("Expected an object")

    internal fun release(fields: JsonObject): MusicBrainzRelease {
        val media = fields["media"].optionalArray()?.map(::medium)?.takeUnless { it.isEmpty() }
        val group = fields["release-group"].optionalObject()
        return MusicBrainzRelease(
            id = MusicBrainzId.parse(fields["id"].optionalText(MAX_SHORT)) ?: throw InvalidJsonRecord,
            releaseGroupId = MusicBrainzId.parse(group?.get("id").optionalText(MAX_SHORT)),
            title = fields["title"].optionalText(MAX_TEXT) ?: throw InvalidJsonRecord,
            artistCredit = MusicBrainzCreditParser.credit(fields["artist-credit"])?.text,
            date = MusicBrainzResponseParser.date(fields["date"]),
            country = fields["country"].optionalText(MAX_SHORT)?.takeIf(MusicBrainzResponseParser.COUNTRY::matches),
            status = fields["status"].optionalText(MAX_SHORT),
            disambiguation = fields["disambiguation"].optionalText(MAX_TEXT),
            labels = fields["label-info"].optionalArray().orEmpty().mapNotNull(::label).take(MAX_LABELS),
            barcode = fields["barcode"].optionalText(MAX_SHORT),
            media = media.orEmpty().take(MAX_MEDIA),
            mediaCount = media?.size,
            trackCount = MusicBrainzResponseParser.count(fields["track-count"]) ?: media?.let(::totalTracks),
            artwork = fields["cover-art-archive"].optionalObject()?.let(::artwork),
            group = jsonRecordOrNull { group?.let(::groupDetails) }
        )
    }

    /** What the release group says about every edition; null when it says nothing. */
    internal fun groupDetails(fields: JsonObject): MusicBrainzReleaseGroup? {
        val details = MusicBrainzReleaseGroup(
            primaryType = fields["primary-type"].optionalText(MAX_SHORT),
            secondaryTypes = fields["secondary-types"].optionalArray().orEmpty()
                .mapNotNull { it.optionalText(MAX_SHORT) }.distinct().take(MAX_SECONDARY_TYPES),
            firstReleaseDate = MusicBrainzResponseParser.date(fields["first-release-date"])
        )
        return details.takeUnless { it.primaryType == null && it.secondaryTypes.isEmpty() && it.firstReleaseDate == null }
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

/** Reads one page of a release search that may be continued, on the transport's I/O thread. */
internal class MusicBrainzReleaseSearchPageReader(
    private val offset: Int,
    private val limit: Int
) : OnlineBodyReader<MusicBrainzReleaseSearchPage> {
    override fun read(body: InputStream, contentType: OnlineContentType): MusicBrainzReleaseSearchPage =
        MusicBrainzReleaseParser.parseSearchPage(body.readBytes(), contentType, offset, limit)
}

/** Reads a release lookup response on the transport's I/O thread. */
internal class MusicBrainzReleaseLookupReader(private val expected: MusicBrainzId) : OnlineBodyReader<MusicBrainzReleaseLookup> {
    override fun read(body: InputStream, contentType: OnlineContentType): MusicBrainzReleaseLookup =
        MusicBrainzReleaseParser.parseLookup(body.readBytes(), contentType, expected)
}
