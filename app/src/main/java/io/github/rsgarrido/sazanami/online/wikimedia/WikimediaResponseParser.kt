package io.github.rsgarrido.sazanami.online.wikimedia

import io.github.rsgarrido.sazanami.online.OnlineBodyReader
import io.github.rsgarrido.sazanami.online.OnlineContentType
import io.github.rsgarrido.sazanami.online.catalog.InvalidJsonRecord
import io.github.rsgarrido.sazanami.online.catalog.OnlineCatalogJson
import io.github.rsgarrido.sazanami.online.catalog.OnlineCatalogResponseException
import io.github.rsgarrido.sazanami.online.catalog.jsonRecordOrNull
import io.github.rsgarrido.sazanami.online.catalog.optionalArray
import io.github.rsgarrido.sazanami.online.catalog.optionalBoolean
import io.github.rsgarrido.sazanami.online.catalog.optionalInt
import io.github.rsgarrido.sazanami.online.catalog.optionalLong
import io.github.rsgarrido.sazanami.online.catalog.optionalObject
import io.github.rsgarrido.sazanami.online.catalog.optionalText
import java.io.InputStream
import java.util.Locale
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive

/**
 * A Wikimedia Action API answer: the data asked for, or an API error, which MediaWiki reports
 * with HTTP 200 and an error object (for example "ratelimited" or "no-such-entity").
 */
sealed class WikimediaApiResponse<out T> {
    class Data<T> internal constructor(val value: T) : WikimediaApiResponse<T>() {
        override fun toString(): String = "Data($value)"
    }

    /** [code] is MediaWiki's error code, restricted to its documented form; the message is never kept. */
    class Error internal constructor(val code: String) : WikimediaApiResponse<Nothing>() {
        override fun toString(): String = "Error($code)"
    }
}

/** Statement values of one property, preferred statements first; deprecated ones are excluded. */
class WikidataClaimValues internal constructor(
    val values: List<String>,
    val skippedStatements: Int,
    val truncated: Boolean
) {
    override fun toString(): String = "WikidataClaimValues(${values.size}, skipped=$skippedStatements, truncated=$truncated)"
}

/**
 * Parses Wikidata claims (formatversion=2) and Commons image information. The body is untrusted:
 * UTF-8 JSON of the documented shape, with bounded counts and field lengths. Unknown fields are
 * ignored; malformed statements and pages are skipped, never repaired. HTML in description
 * fields is reduced to plain text by [WikimediaMarkup] and never kept.
 */
object WikimediaResponseParser {
    const val MAX_STATEMENTS = 50
    const val MAX_STATEMENT_VALUE_LENGTH = 512
    const val MAX_PAGES = WikimediaRequests.MAX_FILES_PER_REQUEST
    const val MAX_TITLE_LENGTH = 512
    const val MAX_MEDIA_DIMENSION = 100_000
    const val MAX_LICENSE_NAME_LENGTH = 128
    const val MAX_CREDIT_LENGTH = 512
    const val MAX_USAGE_TERMS_LENGTH = 256
    const val MAX_RESTRICTIONS = 10

    /** Extended metadata values are HTML of any length; longer ones are not read at all. */
    private const val MAX_METADATA_SOURCE_LENGTH = 16 * 1_024
    private val ERROR_CODE = Regex("^[a-z0-9_-]{1,64}$")
    private val MEDIA_TYPE = Regex("^[a-z0-9.+-]{1,32}/[a-z0-9.+-]{1,64}$")
    private val LICENSE_CODE = Regex("^[a-z0-9.+_-]{1,64}$")
    private val RESTRICTION = Regex("^[a-z0-9-]{1,32}$")
    private val RANKS = mapOf("preferred" to 0, "normal" to 1, "deprecated" to 2)
    private const val UNKNOWN_ERROR = "unknown"

    fun parseClaims(
        body: ByteArray,
        contentType: OnlineContentType?,
        property: WikidataEntityProperty
    ): WikimediaApiResponse<WikidataClaimValues> {
        val root = root(body, contentType)
        apiError(root)?.let { return it }
        // formatversion=2 sends an object; an item without statements may also come as [].
        val statements = when (val claims = root["claims"]) {
            is JsonObject -> claims[property.id]
            is JsonArray -> if (claims.isEmpty()) null else throw OnlineCatalogResponseException("Unexpected claims")
            else -> throw OnlineCatalogResponseException("Missing claims")
        }
        val all = jsonRecordOrNull { statements.optionalArray() }
            ?: if (statements == null) JsonArray(emptyList()) else throw OnlineCatalogResponseException("Unexpected statements")
        val inspected = all.take(MAX_STATEMENTS)
        var skipped = 0
        val ranked = mutableListOf<Pair<Int, String>>()
        inspected.forEach { element ->
            when (val statement = jsonRecordOrNull { statement(element, property) }) {
                null -> skipped++
                Statement.NoValue -> Unit
                is Statement.Value -> if (statement.rank != RANKS.getValue("deprecated")) {
                    ranked += statement.rank to statement.value
                }
            }
        }
        // A stable sort keeps the item's own order within each rank.
        val values = ranked.sortedBy { it.first }.map { it.second }.distinct()
        return WikimediaApiResponse.Data(WikidataClaimValues(values, skipped, all.size > MAX_STATEMENTS))
    }

    /**
     * Image information for [requested] files. Pages are matched back to the requested names,
     * also through the API's title normalization; any other page is skipped.
     */
    fun parseImageInfo(
        body: ByteArray,
        contentType: OnlineContentType?,
        requested: List<CommonsFileName>,
        width: WikimediaThumbnailWidth
    ): WikimediaApiResponse<CommonsImageInfoPage> {
        val root = root(body, contentType)
        apiError(root)?.let { return it }
        val query = jsonRecordOrNull { root["query"].optionalObject() }
            ?: throw OnlineCatalogResponseException("Missing query")
        val pages = jsonRecordOrNull { query["pages"].optionalArray() }
            ?: throw OnlineCatalogResponseException("Missing pages")
        val byTitle = requested.distinct().associateBy { it.pageTitle }
        val normalizedFrom = normalizations(query["normalized"])

        val found = LinkedHashMap<CommonsFileName, CommonsImageInfo>()
        val missing = LinkedHashSet<CommonsFileName>()
        var skipped = maxOf(0, pages.size - MAX_PAGES)
        pages.take(MAX_PAGES).forEach { element ->
            val outcome = jsonRecordOrNull {
                val page = element as? JsonObject ?: throw InvalidJsonRecord
                val title = page["title"].optionalText(MAX_TITLE_LENGTH) ?: throw InvalidJsonRecord
                val file = byTitle[title] ?: normalizedFrom[title]?.let(byTitle::get) ?: throw InvalidJsonRecord
                file to page
            }
            if (outcome == null) {
                skipped++
                return@forEach
            }
            val (file, page) = outcome
            if (file in found || file in missing) {
                skipped++
                return@forEach
            }
            val absent = jsonRecordOrNull {
                page["missing"].optionalBoolean() == true || page["invalid"].optionalBoolean() == true
            }
            when {
                absent == null -> skipped++
                absent -> missing += file
                else -> {
                    val image = jsonRecordOrNull { image(file, page, width) }
                    if (image == null) {
                        skipped++
                    } else {
                        found[file] = image
                    }
                }
            }
        }
        val ordered = requested.distinct().mapNotNull(found::get)
        return WikimediaApiResponse.Data(CommonsImageInfoPage(ordered, missing.toList(), skipped))
    }

    private sealed class Statement {
        data object NoValue : Statement()
        class Value(val rank: Int, val value: String) : Statement()
    }

    private fun root(body: ByteArray, contentType: OnlineContentType?): JsonObject =
        OnlineCatalogJson.parse(body, contentType) as? JsonObject
            ?: throw OnlineCatalogResponseException("Expected an object")

    private fun apiError(root: JsonObject): WikimediaApiResponse.Error? {
        val error = root["error"] ?: return null
        val code = jsonRecordOrNull { error.optionalObject()?.get("code").optionalText(MAX_TITLE_LENGTH) }
        return WikimediaApiResponse.Error(code?.takeIf(ERROR_CODE::matches) ?: UNKNOWN_ERROR)
    }

    private fun statement(element: JsonElement, property: WikidataEntityProperty): Statement {
        val fields = element as? JsonObject ?: throw InvalidJsonRecord
        val rank = RANKS[fields["rank"].optionalText(MAX_TITLE_LENGTH)] ?: throw InvalidJsonRecord
        val snak = fields["mainsnak"].optionalObject() ?: throw InvalidJsonRecord
        if (snak["property"].optionalText(MAX_TITLE_LENGTH) != property.id) throw InvalidJsonRecord
        val datatype = snak["datatype"].optionalText(MAX_TITLE_LENGTH)
        if (datatype != null && datatype != property.datatype) throw InvalidJsonRecord
        // "somevalue" (unknown) and "novalue" statements state that there is no usable value.
        if (snak["snaktype"].optionalText(MAX_TITLE_LENGTH) != "value") return Statement.NoValue
        val value = snak["datavalue"].optionalObject() ?: throw InvalidJsonRecord
        if (value["type"].optionalText(MAX_TITLE_LENGTH) != "string") throw InvalidJsonRecord
        val text = value["value"].optionalText(MAX_STATEMENT_VALUE_LENGTH) ?: throw InvalidJsonRecord
        return Statement.Value(rank, text)
    }

    /** Normalized title to the title as requested. */
    private fun normalizations(element: JsonElement?): Map<String, String> {
        val entries = jsonRecordOrNull { element.optionalArray() } ?: return emptyMap()
        return entries.take(MAX_PAGES * 2).mapNotNull { entry ->
            jsonRecordOrNull {
                val fields = entry.optionalObject() ?: throw InvalidJsonRecord
                val from = fields["from"].optionalText(MAX_TITLE_LENGTH) ?: throw InvalidJsonRecord
                val to = fields["to"].optionalText(MAX_TITLE_LENGTH) ?: throw InvalidJsonRecord
                to to from
            }
        }.toMap()
    }

    private fun image(file: CommonsFileName, page: JsonObject, width: WikimediaThumbnailWidth): CommonsImageInfo {
        val info = page["imageinfo"].optionalArray()?.firstOrNull().optionalObject() ?: throw InvalidJsonRecord
        val description = WikimediaUrls.commonsDescriptionPage(info["descriptionurl"].optionalText(MAX_TITLE_LENGTH * 4))
            ?: throw InvalidJsonRecord
        return CommonsImageInfo(
            file = file,
            descriptionPageUrl = description,
            mediaType = info["mime"].optionalText(MAX_TITLE_LENGTH)?.lowercase(Locale.ROOT)?.takeIf(MEDIA_TYPE::matches),
            width = info["width"].optionalInt(1..MAX_MEDIA_DIMENSION),
            height = info["height"].optionalInt(1..MAX_MEDIA_DIMENSION),
            sizeBytes = info["size"].optionalLong(0L..Long.MAX_VALUE),
            thumbnail = jsonRecordOrNull { thumbnail(info, width) },
            metadata = metadata(info["extmetadata"])
        )
    }

    /** Null unless the URL is acceptable and its size is no wider than asked for. */
    private fun thumbnail(info: JsonObject, width: WikimediaThumbnailWidth): CommonsThumbnail? {
        val url = WikimediaUrls.thumbnail(info["thumburl"].optionalText(MAX_TITLE_LENGTH * 4)) ?: return null
        val thumbWidth = info["thumbwidth"].optionalInt(1..width.pixels) ?: return null
        val thumbHeight = info["thumbheight"].optionalInt(1..MAX_MEDIA_DIMENSION) ?: return null
        return CommonsThumbnail(url, thumbWidth, thumbHeight)
    }

    /** Never fails: an unreadable field is simply unknown. */
    private fun metadata(element: JsonElement?): CommonsImageMetadata {
        val fields = jsonRecordOrNull { element.optionalObject() }
        fun value(name: String): String? = jsonRecordOrNull {
            val entry = fields?.get(name).optionalObject()?.get("value") as? JsonPrimitive
            entry?.takeIf { it.isString }?.content?.takeIf { it.length <= MAX_METADATA_SOURCE_LENGTH }
        }
        return CommonsImageMetadata(
            licenseShortName = WikimediaMarkup.plainText(value("LicenseShortName"), MAX_LICENSE_NAME_LENGTH),
            licenseUrl = WikimediaUrls.licenseLink(value("LicenseUrl")),
            licenseCode = value("License")?.trim()?.lowercase(Locale.ROOT)?.takeIf(LICENSE_CODE::matches),
            artist = WikimediaMarkup.plainText(value("Artist"), MAX_CREDIT_LENGTH),
            credit = WikimediaMarkup.plainText(value("Credit"), MAX_CREDIT_LENGTH),
            usageTerms = WikimediaMarkup.plainText(value("UsageTerms"), MAX_USAGE_TERMS_LENGTH),
            attributionRequired = flag(value("AttributionRequired")),
            copyrighted = flag(value("Copyrighted")),
            restrictions = value("Restrictions").orEmpty()
                .split('|')
                .map { it.trim().lowercase(Locale.ROOT) }
                .filter(RESTRICTION::matches)
                .distinct()
                .take(MAX_RESTRICTIONS)
                .toSet()
        )
    }

    private fun flag(text: String?): Boolean? = when (text?.trim()?.lowercase(Locale.ROOT)) {
        "true" -> true
        "false" -> false
        else -> null
    }
}

/** Reads a wbgetclaims response on the transport's I/O thread. */
internal class WikidataClaimsReader(
    private val property: WikidataEntityProperty
) : OnlineBodyReader<WikimediaApiResponse<WikidataClaimValues>> {
    override fun read(body: InputStream, contentType: OnlineContentType): WikimediaApiResponse<WikidataClaimValues> =
        WikimediaResponseParser.parseClaims(body.readBytes(), contentType, property)
}

/** Reads an image information response on the transport's I/O thread. */
internal class CommonsImageInfoReader(
    private val requested: List<CommonsFileName>,
    private val width: WikimediaThumbnailWidth
) : OnlineBodyReader<WikimediaApiResponse<CommonsImageInfoPage>> {
    override fun read(body: InputStream, contentType: OnlineContentType): WikimediaApiResponse<CommonsImageInfoPage> =
        WikimediaResponseParser.parseImageInfo(body.readBytes(), contentType, requested, width)
}
