package io.github.rsgarrido.sazanami.data

import java.net.URI
import java.net.URISyntaxException
import java.util.Locale

/** The license families a saved online artist picture may have, as its provenance records them. */
enum class SavedArtistPictureLicenseFamily(val requiresAttribution: Boolean) {
    CC0(requiresAttribution = false),
    PUBLIC_DOMAIN(requiresAttribution = false),
    CC_BY(requiresAttribution = true),
    CC_BY_SA(requiresAttribution = true)
}

/** Changes between the original file and the stored picture, in the order they were applied. */
enum class SavedArtistPictureTransformation {
    SCALED_BY_PROVIDER,
    CONVERTED_BY_PROVIDER,
    SCALED_BY_APP,
    REENCODED_BY_APP
}

/**
 * The provenance of an artist picture saved from an online source, as it is stored with the
 * picture's assignment and carried by backups: what the picture is, who must be credited, under
 * which license, where it is described, how it was obtained and how it was changed.
 *
 * Every instance is valid: construction (including [copy]) rejects values that are malformed,
 * unbounded, or that would drop required attribution, e.g. an attribution license without an
 * author. Stored rows and restored backups are read through the same checks, so a picture is
 * never presented as online without complete attribution.
 *
 * This is local data only. Addresses are for the user's browser and are never fetched; nothing
 * here grants, implies or needs online access. [toString] omits identifiers and credits.
 */
data class SavedArtistPictureProvenance(
    /** The discovery source: [SOURCE_MUSICBRAINZ_WIKIMEDIA], or [SOURCE_SYNTHETIC] in debug builds. */
    val sourceId: String,
    val musicBrainzArtistId: String,
    val wikidataEntityId: String,
    /** The Commons file name, without the "File:" namespace. */
    val commonsFileName: String,
    /** The file's Commons description page: the source reference for attribution. */
    val sourcePageUrl: String,
    val licenseFamily: SavedArtistPictureLicenseFamily,
    val licenseVersion: String?,
    val licenseJurisdiction: String?,
    val author: String?,
    val credit: String?,
    val usageTerms: String?,
    val attributionRequired: Boolean,
    /** Non-copyright restrictions such as "personality", sorted. */
    val restrictions: List<String>,
    val originalMediaType: String?,
    val originalWidth: Int?,
    val originalHeight: Int?,
    val originalSizeBytes: Long?,
    /** The provider that served the stored bytes, e.g. "wikimedia". */
    val retrievalProviderId: String,
    val retrievedAtEpochMillis: Long,
    val requestedWidth: Int,
    val retrievedMediaType: String,
    val retrievedWidth: Int,
    val retrievedHeight: Int,
    val retrievedSizeBytes: Long,
    /** Lowercase hexadecimal SHA-256 of the downloaded bytes. */
    val retrievedSha256: String,
    val transformations: List<SavedArtistPictureTransformation>
) {
    init {
        validate()?.let { problem -> throw IllegalArgumentException("Invalid artist picture provenance: $problem") }
    }

    /** True when the picture comes from a debug build's made-up results, never a real provider. */
    val isSynthetic: Boolean get() = sourceId == SOURCE_SYNTHETIC

    override fun toString(): String =
        "SavedArtistPictureProvenance($sourceId, $licenseFamily $licenseVersion, attributionRequired=$attributionRequired, " +
            "transformations=$transformations)"

    /** The first problem found, as a short description without any stored value; null if valid. */
    private fun validate(): String? = when {
        sourceId !in SOURCE_IDS -> "unknown source"
        !MUSICBRAINZ_ID.matches(musicBrainzArtistId) -> "MusicBrainz artist"
        !WIKIDATA_ID.matches(wikidataEntityId) -> "Wikidata item"
        !isCommonsFileName(commonsFileName) -> "Commons file"
        !isCommonsDescriptionPage(sourcePageUrl) -> "source page"
        !isLicenseValid() -> "license"
        licenseFamily.requiresAttribution && !attributionRequired -> "attribution contradicted"
        attributionRequired && author == null -> "author missing"
        !isText(author, MAX_CREDIT_LENGTH) || !isText(credit, MAX_CREDIT_LENGTH) || !isText(usageTerms, MAX_USAGE_TERMS_LENGTH) -> "credit text"
        restrictions.size > MAX_RESTRICTIONS || restrictions != restrictions.distinct().sorted() ||
            !restrictions.all(RESTRICTION::matches) -> "restrictions"
        originalMediaType != null && !MEDIA_TYPE.matches(originalMediaType) -> "original media type"
        originalWidth != null && originalWidth !in 1..MAX_ORIGINAL_DIMENSION -> "original width"
        originalHeight != null && originalHeight !in 1..MAX_ORIGINAL_DIMENSION -> "original height"
        originalSizeBytes != null && originalSizeBytes < 0L -> "original size"
        retrievalProviderId !in RETRIEVAL_PROVIDER_IDS -> "retrieval provider"
        retrievedAtEpochMillis <= 0L -> "retrieval time"
        requestedWidth !in 1..MAX_RETRIEVED_DIMENSION -> "requested width"
        retrievedMediaType !in RETRIEVED_MEDIA_TYPES -> "retrieved media type"
        retrievedWidth !in 1..MAX_RETRIEVED_DIMENSION || retrievedHeight !in 1..MAX_RETRIEVED_DIMENSION -> "retrieved dimensions"
        retrievedSizeBytes !in 1L..MAX_RETRIEVED_BYTES -> "retrieved size"
        !SHA256.matches(retrievedSha256) -> "retrieved digest"
        transformations != transformations.distinct() -> "transformations repeated"
        // Every stored picture is re-encoded; recording that is part of the attribution.
        SavedArtistPictureTransformation.REENCODED_BY_APP !in transformations -> "modification not recorded"
        else -> null
    }

    private fun isLicenseValid(): Boolean = when (licenseFamily) {
        SavedArtistPictureLicenseFamily.CC0 -> licenseVersion == "1.0" && licenseJurisdiction == null
        SavedArtistPictureLicenseFamily.PUBLIC_DOMAIN -> licenseVersion == null && licenseJurisdiction == null
        SavedArtistPictureLicenseFamily.CC_BY, SavedArtistPictureLicenseFamily.CC_BY_SA ->
            licenseVersion in CREATIVE_COMMONS_VERSIONS &&
                (licenseJurisdiction == null || (JURISDICTION.matches(licenseJurisdiction) && licenseVersion in PORTED_VERSIONS))
    }

    companion object {
        const val SOURCE_MUSICBRAINZ_WIKIMEDIA = "musicbrainz_wikimedia"
        const val SOURCE_SYNTHETIC = "synthetic"
        const val RETRIEVAL_PROVIDER_WIKIMEDIA = "wikimedia"

        const val MAX_CREDIT_LENGTH = 512
        const val MAX_USAGE_TERMS_LENGTH = 256
        const val MAX_RESTRICTIONS = 10

        private val SOURCE_IDS = setOf(SOURCE_MUSICBRAINZ_WIKIMEDIA, SOURCE_SYNTHETIC)
        private val RETRIEVAL_PROVIDER_IDS = setOf(RETRIEVAL_PROVIDER_WIKIMEDIA)
        private val RETRIEVED_MEDIA_TYPES = setOf("image/jpeg", "image/png", "image/webp")
        private val CREATIVE_COMMONS_VERSIONS = setOf("1.0", "2.0", "2.5", "3.0", "4.0")
        private val PORTED_VERSIONS = setOf("1.0", "2.0", "2.5", "3.0")
        private val MUSICBRAINZ_ID = Regex("^[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}$")
        private val WIKIDATA_ID = Regex("^Q[1-9][0-9]{0,11}$")
        private val JURISDICTION = Regex("^[a-z]{2}$")
        private val RESTRICTION = Regex("^[a-z0-9-]{1,32}$")
        private val MEDIA_TYPE = Regex("^[a-z0-9.+-]{1,32}/[a-z0-9.+-]{1,64}$")
        private val SHA256 = Regex("^[0-9a-f]{64}$")
        private const val MAX_ORIGINAL_DIMENSION = 100_000
        private const val MAX_RETRIEVED_DIMENSION = 8_192
        private const val MAX_RETRIEVED_BYTES = 8L * 1024L * 1024L

        private const val COMMONS_HOST = "commons.wikimedia.org"
        private const val FILE_PAGE_PREFIX = "/wiki/File:"
        private const val MAX_URL_LENGTH = 2_048
        private const val MAX_FILE_NAME_UTF8_BYTES = 240
        private const val FORBIDDEN_FILE_NAME_CHARACTERS = "#<>[]|{}:/\\"
        private val FILE_EXTENSIONS = setOf("jpg", "jpeg", "png", "webp", "gif", "tif", "tiff", "svg")

        /** Restrictions as stored in a single column: sorted, separated by '|'. */
        fun encodeRestrictions(restrictions: List<String>): String = restrictions.joinToString("|")

        fun decodeRestrictions(text: String): List<String> = if (text.isEmpty()) emptyList() else text.split('|')

        /** Transformations as stored in a single column: in order, separated by ','. */
        fun encodeTransformations(transformations: List<SavedArtistPictureTransformation>): String =
            transformations.joinToString(",") { it.name }

        /** Null when any name is unknown: an unreadable modification record is never shortened. */
        fun decodeTransformations(text: String): List<SavedArtistPictureTransformation>? =
            if (text.isEmpty()) emptyList() else text.split(',').map { name ->
                SavedArtistPictureTransformation.entries.firstOrNull { it.name == name } ?: return null
            }

        fun licenseFamilyOrNull(name: String?): SavedArtistPictureLicenseFamily? =
            SavedArtistPictureLicenseFamily.entries.firstOrNull { it.name == name }

        private fun isCommonsFileName(name: String): Boolean {
            if (name.isEmpty() || name != name.trim() || !isWellFormed(name)) return false
            if (name.any { it in FORBIDDEN_FILE_NAME_CHARACTERS } || name.startsWith(".")) return false
            if (name.toByteArray(Charsets.UTF_8).size > MAX_FILE_NAME_UTF8_BYTES) return false
            val extension = name.substringAfterLast('.', missingDelimiterValue = "").lowercase(Locale.ROOT)
            return extension in FILE_EXTENSIONS && name.length > extension.length + 1
        }

        private fun isCommonsDescriptionPage(url: String): Boolean {
            if (url.length > MAX_URL_LENGTH) return false
            val uri = try {
                URI(url)
            } catch (_: URISyntaxException) {
                return false
            }
            if (uri.scheme != "https" || uri.host != COMMONS_HOST || uri.isOpaque) return false
            if (uri.rawUserInfo != null || uri.port != -1 || uri.rawQuery != null || uri.rawFragment != null) return false
            val path = uri.rawPath.orEmpty()
            return path.startsWith(FILE_PAGE_PREFIX) && path.length > FILE_PAGE_PREFIX.length
        }

        /** Null, or nonblank trimmed plain text of at most [maxLength] code points without hidden characters. */
        private fun isText(value: String?, maxLength: Int): Boolean {
            if (value == null) return true
            if (value.isBlank() || value != value.trim() || !isWellFormed(value)) return false
            return value.codePointCount(0, value.length) <= maxLength
        }

        /** No control characters, bidirectional overrides or unpaired surrogates. */
        private fun isWellFormed(value: String): Boolean {
            var i = 0
            while (i < value.length) {
                val c = value[i]
                when {
                    Character.isISOControl(c) -> return false
                    c.code in 0x202A..0x202E || c.code in 0x2066..0x2069 || c.code == 0xFEFF -> return false
                    Character.isHighSurrogate(c) -> {
                        if (i + 1 >= value.length || !Character.isLowSurrogate(value[i + 1])) return false
                        i++
                    }
                    Character.isLowSurrogate(c) -> return false
                }
                i++
            }
            return true
        }
    }
}
