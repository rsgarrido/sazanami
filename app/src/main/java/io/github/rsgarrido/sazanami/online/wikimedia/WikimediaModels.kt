package io.github.rsgarrido.sazanami.online.wikimedia

import io.github.rsgarrido.sazanami.online.OnlineEndpointRejectedException
import io.github.rsgarrido.sazanami.online.catalog.OnlineCatalogText
import io.github.rsgarrido.sazanami.online.catalog.WikidataEntityId
import java.net.URI
import java.net.URISyntaxException
import java.util.Locale

/** The Wikidata properties used, with the datatype their statements must have. */
enum class WikidataEntityProperty(val id: String, internal val datatype: String) {
    /** "image": a Commons file name. */
    IMAGE("P18", "commonsMedia"),

    /** "MusicBrainz artist ID": lets a caller confirm that an item links back to the artist. */
    MUSICBRAINZ_ARTIST_ID("P434", "external-id")
}

/**
 * The standard thumbnail widths Wikimedia serves (Common thumbnail sizes). Other widths are
 * rounded up by the API or rejected when requested directly, so no other width is ever asked
 * for. Larger standard steps exist but exceed what an artist picture is stored at.
 */
enum class WikimediaThumbnailWidth(val pixels: Int) {
    W120(120),
    W250(250),
    W330(330),
    W500(500),
    W960(960),
    W1280(1280)
}

/**
 * A Commons file name without the "File:" namespace, as Wikidata's P18 stores it, normalized the
 * way MediaWiki does (underscores as spaces, single spaces, first letter uppercase). Only names
 * that MediaWiki could hold and that name a still image are accepted, so the value can be sent
 * as a title without further checks.
 */
class CommonsFileName private constructor(val value: String) {
    /** The page title on Commons. */
    val pageTitle: String get() = "$NAMESPACE$value"

    override fun equals(other: Any?): Boolean = other is CommonsFileName && other.value == value

    override fun hashCode(): Int = value.hashCode()

    override fun toString(): String = "CommonsFileName"

    companion object {
        internal const val NAMESPACE = "File:"
        /** MediaWiki titles are limited to 255 bytes; the namespace takes 5 of them. */
        private const val MAX_UTF8_BYTES = 240
        /** Never valid in titles, plus the separators MediaWiki forbids in file names. */
        private const val FORBIDDEN = "#<>[]|{}:/\\"
        private val EXTENSIONS = setOf("jpg", "jpeg", "png", "webp", "gif", "tif", "tiff", "svg")
        private val SPACES = Regex("[ _]+")

        fun parse(text: String?): CommonsFileName? {
            val collapsed = text?.replace(SPACES, " ")?.trim() ?: return null
            if (collapsed.isEmpty() || !OnlineCatalogText.isWellFormed(collapsed)) return null
            if (collapsed.any { it in FORBIDDEN } || collapsed.startsWith(".")) return null
            if (collapsed.toByteArray(Charsets.UTF_8).size > MAX_UTF8_BYTES) return null
            val extension = collapsed.substringAfterLast('.', missingDelimiterValue = "").lowercase(Locale.ROOT)
            if (extension !in EXTENSIONS || collapsed.length == extension.length + 1) return null
            val first = collapsed.codePointAt(0)
            val normalized = String(Character.toChars(Character.toUpperCase(first))) +
                collapsed.substring(Character.charCount(first))
            return CommonsFileName(normalized)
        }

        /** From a Commons page title, which must be in the File namespace. */
        internal fun fromPageTitle(title: String?): CommonsFileName? {
            if (title == null || !title.startsWith(NAMESPACE)) return null
            return parse(title.removePrefix(NAMESPACE))
        }
    }
}

/** The image files a Wikidata item states, preferred statements first. */
class WikidataImageFiles internal constructor(
    val entity: WikidataEntityId,
    val files: List<CommonsFileName>,
    /** Statements that were malformed or named no acceptable file, and therefore left out. */
    val skippedStatements: Int,
    /** True if more statements arrived than are accepted; the rest were ignored. */
    val truncated: Boolean
) {
    override fun toString(): String = "WikidataImageFiles(${files.size}, skipped=$skippedStatements, truncated=$truncated)"
}

/** A rendered thumbnail on upload.wikimedia.org; [url] has passed the provider's endpoint policy. */
class CommonsThumbnail internal constructor(
    val url: String,
    val width: Int,
    val height: Int
) {
    override fun toString(): String = "CommonsThumbnail(${width}x$height)"
}

/**
 * Licensing and credit as the file's Commons description states them, reduced to bounded plain
 * text (the source fields contain HTML, which is never kept or rendered). Absent or unreadable
 * fields are null: deciding whether a file is acceptable is the caller's concern, and missing
 * information must count against it.
 */
class CommonsImageMetadata internal constructor(
    /** E.g. "CC BY-SA 4.0" or "Public domain". */
    val licenseShortName: String?,
    /** HTTPS link to the license text, for the user's browser only. */
    val licenseUrl: String?,
    /** Machine-readable license code, e.g. "cc-by-sa-4.0" or "pd". */
    val licenseCode: String?,
    /** The creator to credit (not the uploader). */
    val artist: String?,
    val credit: String?,
    val usageTerms: String?,
    val attributionRequired: Boolean?,
    val copyrighted: Boolean?,
    /** Non-copyright restrictions such as "personality" or "trademarked". */
    val restrictions: Set<String>
) {
    override fun toString(): String = "CommonsImageMetadata(license=$licenseCode, restrictions=$restrictions)"
}

/** One Commons file's information. Nothing here has been downloaded. */
class CommonsImageInfo internal constructor(
    val file: CommonsFileName,
    /**
     * The file's description page on Commons (HTTPS, for the user's browser only). The parser
     * never yields null; a record without a valid page is never offered as a picture.
     */
    val descriptionPageUrl: String?,
    val mediaType: String?,
    val width: Int?,
    val height: Int?,
    val sizeBytes: Long?,
    /** Null when Commons rendered no acceptable thumbnail. */
    val thumbnail: CommonsThumbnail?,
    val metadata: CommonsImageMetadata
) {
    override fun toString(): String = "CommonsImageInfo($mediaType, ${width}x$height, $thumbnail, $metadata)"
}

class CommonsImageInfoPage internal constructor(
    /** In the order the files were requested. */
    val images: List<CommonsImageInfo>,
    /** Requested files Commons does not have. */
    val missing: List<CommonsFileName>,
    /** Pages that were malformed or not requested, and therefore left out. */
    val skippedPages: Int
) {
    override fun toString(): String = "CommonsImageInfoPage(${images.size}, missing=${missing.size}, skipped=$skippedPages)"
}

/** Strict validation of the web addresses Wikimedia and MusicBrainz responses contain. */
internal object WikimediaUrls {
    private const val HTTPS = "https"
    private const val MAX_URL_LENGTH = 2_048
    private val ENTITY_PATH = Regex("^/wiki/(Q[1-9][0-9]{0,11})$")
    private const val FILE_PAGE_PREFIX = "/wiki/File:"
    private const val CREATIVE_COMMONS_HOST = "creativecommons.org"

    /** A Wikidata item URL as MusicBrainz relationships hold it: https://www.wikidata.org/wiki/Q… */
    fun wikidataEntity(text: String?): WikidataEntityId? {
        val uri = plainHttps(text) ?: return null
        if (uri.host != WikimediaProvider.WIKIDATA_HOST || uri.rawQuery != null) return null
        val match = ENTITY_PATH.matchEntire(uri.rawPath.orEmpty()) ?: return null
        return WikidataEntityId.parse(match.groupValues[1])
    }

    /** A file description page on Commons. */
    fun commonsDescriptionPage(text: String?): String? {
        val uri = plainHttps(text) ?: return null
        if (uri.host != WikimediaProvider.COMMONS_HOST || uri.rawQuery != null) return null
        val path = uri.rawPath.orEmpty()
        if (!path.startsWith(FILE_PAGE_PREFIX) || path.length == FILE_PAGE_PREFIX.length) return null
        return text
    }

    /**
     * The Commons description page of [file] (title with underscores, percent-encoded), the
     * canonical source reference for a file. Built from the provider's host, never fetched.
     */
    fun filePage(file: CommonsFileName): String =
        URI(HTTPS, WikimediaProvider.COMMONS_HOST, "/wiki/" + file.pageTitle.replace(' ', '_'), null).toASCIIString()

    /**
     * An address on the upload host for a Commons media [path], or null unless the provider's
     * endpoint policy accepts it. Used for development-build synthetic previews, which are never
     * requested.
     */
    fun mediaAddress(path: String): String? {
        val address = try {
            URI(HTTPS, WikimediaProvider.UPLOAD_HOST, path, null).toASCIIString()
        } catch (_: URISyntaxException) {
            return null
        }
        return thumbnail(address)
    }

    /** A thumbnail URL the provider's endpoint policy accepts, on the upload host only. */
    fun thumbnail(text: String?): String? {
        if (text == null || text.length > MAX_URL_LENGTH) return null
        val endpoint = try {
            WikimediaProvider.descriptor.endpointPolicy.validate(text)
        } catch (_: OnlineEndpointRejectedException) {
            return null
        }
        return text.takeIf { endpoint.host == WikimediaProvider.UPLOAD_HOST }
    }

    /**
     * A license link for the user's browser: HTTPS only. Creative Commons links still recorded
     * with "http" are upgraded, as that site serves the same pages over HTTPS.
     */
    fun licenseLink(text: String?): String? {
        if (text == null || text.length > MAX_URL_LENGTH) return null
        val uri = try {
            URI(text.trim())
        } catch (_: URISyntaxException) {
            return null
        }
        val host = uri.host?.lowercase(Locale.ROOT) ?: return null
        if (!uri.isAbsolute || uri.isOpaque || uri.rawUserInfo != null || uri.port != -1 || uri.rawFragment != null) return null
        return when (uri.scheme?.lowercase(Locale.ROOT)) {
            HTTPS -> uri.toString()
            "http" -> if (host == CREATIVE_COMMONS_HOST || host.endsWith(".$CREATIVE_COMMONS_HOST")) {
                try {
                    URI(HTTPS, uri.rawAuthority, uri.path, uri.query, null).toASCIIString()
                } catch (_: URISyntaxException) {
                    null
                }
            } else {
                null
            }
            else -> null
        }
    }

    private fun plainHttps(text: String?): URI? {
        if (text == null || text.length > MAX_URL_LENGTH) return null
        val uri = try {
            URI(text)
        } catch (_: URISyntaxException) {
            return null
        }
        if (uri.scheme != HTTPS || uri.isOpaque || uri.rawUserInfo != null || uri.port != -1 || uri.rawFragment != null) return null
        return uri
    }
}
