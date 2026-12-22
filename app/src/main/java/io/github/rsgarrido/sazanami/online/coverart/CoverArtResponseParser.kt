package io.github.rsgarrido.sazanami.online.coverart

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
import io.github.rsgarrido.sazanami.online.catalog.optionalPrimitive
import io.github.rsgarrido.sazanami.online.catalog.optionalText
import io.github.rsgarrido.sazanami.online.musicbrainz.MusicBrainzProvider
import java.io.InputStream
import java.net.URI
import java.net.URISyntaxException
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject

/**
 * Parses the artwork listing of one release. The body is untrusted: it must be UTF-8 JSON of the
 * documented shape and name the release that was asked for; the number of images and the length
 * of every field are bounded. A record without a valid image id, or with a field of the wrong
 * type, is left out, never repaired. URLs in it are neither kept nor followed.
 */
object CoverArtResponseParser {
    const val MAX_IMAGES = 200
    const val MAX_TYPES = 20
    const val MAX_TEXT_FIELD_LENGTH = 1_024
    const val MAX_TYPE_LENGTH = 64

    private const val RELEASE_PAGE_PATH = "/release/"

    /** The keys a listing names each size by; the second is the deprecated name of the same size. */
    private val SIZE_KEYS = mapOf(
        CoverArtSize.SMALL to listOf("250", "small"),
        CoverArtSize.MEDIUM to listOf("500", "large"),
        CoverArtSize.LARGE to listOf("1200")
    )

    fun parseListing(body: ByteArray, contentType: OnlineContentType?, expected: MusicBrainzId): CoverArtListing {
        val root = OnlineCatalogJson.parse(body, contentType) as? JsonObject
            ?: throw OnlineCatalogResponseException("Expected an object")
        val release = releaseId(jsonRecordOrNull { root["release"].optionalText(MAX_TEXT_FIELD_LENGTH) })
        if (release != expected) throw OnlineCatalogResponseException("Unexpected or missing release")
        val records = jsonRecordOrNull { root["images"].optionalArray() }
            ?: throw OnlineCatalogResponseException("Missing images")
        val inspected = records.take(MAX_IMAGES)
        val images = inspected.mapNotNull { jsonRecordOrNull { image(it, expected) } }
        if (inspected.isNotEmpty() && images.isEmpty()) throw OnlineCatalogResponseException("No valid image record")
        val unique = images.distinctBy { it.id }
        return CoverArtListing(
            release = expected,
            images = unique,
            skippedRecords = inspected.size - unique.size,
            truncated = records.size > MAX_IMAGES
        )
    }

    private fun image(element: JsonElement, release: MusicBrainzId): CoverArtImage {
        val fields = element as? JsonObject ?: throw InvalidJsonRecord
        val thumbnails = fields["thumbnails"].optionalObject()
        return CoverArtImage(
            release = release,
            // Sent as a string or as a number.
            id = CoverArtImageId.parse(fields["id"].optionalPrimitive()?.content) ?: throw InvalidJsonRecord,
            types = fields["types"].optionalArray().orEmpty().mapNotNull { it.optionalText(MAX_TYPE_LENGTH) }.take(MAX_TYPES),
            isFront = fields["front"].optionalBoolean(),
            isBack = fields["back"].optionalBoolean(),
            isCommunityApproved = fields["approved"].optionalBoolean(),
            comment = fields["comment"].optionalText(MAX_TEXT_FIELD_LENGTH),
            availableSizes = SIZE_KEYS.filterValues { keys ->
                keys.any { thumbnails?.get(it).optionalText(MAX_TEXT_FIELD_LENGTH) != null }
            }.keys.toSet()
        )
    }

    /** From the MusicBrainz page address that identifies the release; the address is not visited. */
    private fun releaseId(address: String?): MusicBrainzId? {
        val uri = try {
            URI(address ?: return null)
        } catch (_: URISyntaxException) {
            return null
        }
        val isReleasePage = uri.scheme?.lowercase() in setOf("http", "https") &&
            uri.rawAuthority == MusicBrainzProvider.HOST && uri.rawQuery == null && uri.rawFragment == null &&
            uri.rawPath.startsWith(RELEASE_PAGE_PATH)
        return if (isReleasePage) MusicBrainzId.parse(uri.rawPath.removePrefix(RELEASE_PAGE_PATH)) else null
    }
}

/** Reads a listing on the transport's I/O thread. */
internal class CoverArtListingReader(private val expected: MusicBrainzId) : OnlineBodyReader<CoverArtListing> {
    override fun read(body: InputStream, contentType: OnlineContentType): CoverArtListing =
        CoverArtResponseParser.parseListing(body.readBytes(), contentType, expected)
}
