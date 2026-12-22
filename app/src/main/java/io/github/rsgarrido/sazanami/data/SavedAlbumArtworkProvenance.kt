package io.github.rsgarrido.sazanami.data

import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

/**
 * Where one side of an album's app-managed artwork came from when it was saved from an online
 * source: which image of which release it is, what the source said about it, and what was
 * downloaded. Stored with the side's assignment and carried by backups; manual artwork has none.
 *
 * It describes the image only. The album side it is assigned to belongs to the assignment and is
 * never derived from, or checked against, [reportedTypes]. Nothing here states a license, a
 * permission or an author, and none may be inferred: not from [communityApproved], and not from
 * anything that is absent.
 *
 * Every instance is valid: construction (including [copy]) rejects malformed or unbounded values.
 * Stored rows and backups are read through the same checks ([SavedAlbumArtworkProvenanceFormat]).
 * This is local data only: nothing here is an address, is fetched, or grants online access.
 * [toString] omits identifiers and the comment.
 */
data class SavedAlbumArtworkProvenance(
    /** The provider: [SOURCE_MUSICBRAINZ_COVER_ART], or [SOURCE_SYNTHETIC] in debug builds. */
    val sourceId: String,
    /** The exact release (edition) the image is listed for, never its release group. */
    val musicBrainzReleaseId: String,
    /** The Cover Art Archive's number for the image; opaque. */
    val imageId: String,
    /** Every type as reported, in order, e.g. "Front" and "Spine"; empty when none was. */
    val reportedTypes: List<String>,
    /**
     * Whether the MusicBrainz community was reported to have accepted the image's catalog entry.
     * A review of that entry only, never a permission to use the image.
     */
    val communityApproved: Boolean,
    /** The catalog editors' remark, exactly as reported; null when there was none. Untrusted text. */
    val comment: String?,
    /** The thumbnail size that was requested, one of [REQUESTED_SIZES]. */
    val requestedSizePixels: Int,
    /** What was downloaded, read from its bytes; the stored variants are scaled and re-encoded from it. */
    val retrievedMediaType: String,
    val retrievedWidth: Int,
    val retrievedHeight: Int,
    val acquiredAtEpochMillis: Long
) {
    init {
        validate()?.let { problem -> throw IllegalArgumentException("Invalid album artwork provenance: $problem") }
    }

    /** True when the image comes from a debug build's made-up results, never a real provider. */
    val isSynthetic: Boolean get() = sourceId == SOURCE_SYNTHETIC

    /**
     * What a link to the image's catalog entry may be built from. Null for a synthetic image: it
     * has no entry, so no link can be made for it. Links must use this, never the raw identifiers.
     */
    val catalogReference: AlbumArtworkCatalogReference?
        get() = if (isSynthetic) null else AlbumArtworkCatalogReference(musicBrainzReleaseId, imageId)

    override fun toString(): String =
        "SavedAlbumArtworkProvenance($sourceId, $reportedTypes, $retrievedMediaType ${retrievedWidth}x$retrievedHeight)"

    /** The first problem found, as a short description without any stored value; null if valid. */
    private fun validate(): String? = when {
        sourceId !in SOURCE_IDS -> "unknown source"
        !MUSICBRAINZ_ID.matches(musicBrainzReleaseId) -> "MusicBrainz release"
        // Made-up releases have their own range, so neither kind can be relabeled as the other.
        isSynthetic != musicBrainzReleaseId.startsWith(SYNTHETIC_RELEASE_PREFIX) -> "release of another source"
        !IMAGE_ID.matches(imageId) -> "image"
        reportedTypes.size > MAX_TYPES || !reportedTypes.all { isText(it, MAX_TYPE_LENGTH) } -> "types"
        comment != null && !isText(comment, MAX_COMMENT_LENGTH) -> "comment"
        requestedSizePixels !in REQUESTED_SIZES -> "requested size"
        retrievedMediaType !in RETRIEVED_MEDIA_TYPES -> "retrieved media type"
        retrievedWidth !in 1..MAX_RETRIEVED_DIMENSION || retrievedHeight !in 1..MAX_RETRIEVED_DIMENSION ||
            retrievedWidth.toLong() * retrievedHeight > MAX_RETRIEVED_PIXELS -> "retrieved dimensions"
        acquiredAtEpochMillis <= 0L -> "acquisition time"
        else -> null
    }

    companion object {
        const val SOURCE_MUSICBRAINZ_COVER_ART = "musicbrainz_cover_art"
        const val SOURCE_SYNTHETIC = "synthetic"

        // The bounds of what the source's listing and image checks accept.
        const val MAX_TYPES = 20
        const val MAX_TYPE_LENGTH = 64
        const val MAX_COMMENT_LENGTH = 1_024
        const val MAX_RETRIEVED_DIMENSION = 8_192
        const val MAX_RETRIEVED_PIXELS = 24_000_000L
        val REQUESTED_SIZES: Set<Int> = setOf(250, 500, 1_200)
        val RETRIEVED_MEDIA_TYPES: Set<String> = setOf("image/jpeg", "image/png", "image/webp")

        /** The range debug builds take made-up release identifiers from; no real release is in it. */
        private const val SYNTHETIC_RELEASE_PREFIX = "00000000-0000-4000-"
        private val SOURCE_IDS = setOf(SOURCE_MUSICBRAINZ_COVER_ART, SOURCE_SYNTHETIC)
        private val MUSICBRAINZ_ID = Regex("^[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}$")
        private val IMAGE_ID = Regex("^[1-9][0-9]{0,18}$")

        /** Nonblank, at most [maxLength] UTF-16 units, without control characters or unpaired surrogates. */
        private fun isText(value: String, maxLength: Int): Boolean =
            value.isNotBlank() && value.length <= maxLength && value.none { it.isISOControl() } &&
                Charsets.UTF_8.newEncoder().canEncode(value)
    }
}

/** The public catalog entry of a real image: identifiers only, not an address. */
data class AlbumArtworkCatalogReference(val musicBrainzReleaseId: String, val imageId: String) {
    override fun toString(): String = "AlbumArtworkCatalogReference"
}

/** Provenance as it is stored and backed up: always all three values together. */
data class AlbumArtworkProvenanceRecord(
    val sourceId: String,
    val formatVersion: Int,
    val payload: String
)

/**
 * The one stored format of [SavedAlbumArtworkProvenance], for database rows and backups alike: the
 * source, a format version, and a JSON payload defined by that version.
 */
object SavedAlbumArtworkProvenanceFormat {
    const val VERSION = 1

    /** More than any valid payload, so nothing larger is parsed. */
    const val MAX_PAYLOAD_LENGTH = 16_384

    // Strict: every field must be present, and an unknown one means a payload this version does
    // not fully understand, which is refused rather than read without it.
    private val json = Json

    fun encode(provenance: SavedAlbumArtworkProvenance) = AlbumArtworkProvenanceRecord(
        sourceId = provenance.sourceId,
        formatVersion = VERSION,
        payload = json.encodeToString(
            PayloadV1.serializer(),
            PayloadV1(
                synthetic = provenance.isSynthetic,
                releaseId = provenance.musicBrainzReleaseId,
                imageId = provenance.imageId,
                types = provenance.reportedTypes,
                communityApproved = provenance.communityApproved,
                comment = provenance.comment,
                requestedSize = provenance.requestedSizePixels,
                mediaType = provenance.retrievedMediaType,
                width = provenance.retrievedWidth,
                height = provenance.retrievedHeight,
                acquiredAt = provenance.acquiredAtEpochMillis
            )
        )
    )

    /**
     * The validated provenance, or null when any part is missing, malformed, or of a source or
     * version this app does not know. Callers must treat null as unreadable, never as manual.
     */
    fun decode(sourceId: String?, formatVersion: Int?, payload: String?): SavedAlbumArtworkProvenance? {
        if (sourceId == null || formatVersion != VERSION || payload == null || payload.length > MAX_PAYLOAD_LENGTH) return null
        return runCatching {
            val read = json.decodeFromString(PayloadV1.serializer(), payload)
            SavedAlbumArtworkProvenance(
                sourceId = sourceId,
                musicBrainzReleaseId = read.releaseId,
                imageId = read.imageId,
                reportedTypes = read.types,
                communityApproved = read.communityApproved,
                comment = read.comment,
                requestedSizePixels = read.requestedSize,
                retrievedMediaType = read.mediaType,
                retrievedWidth = read.width,
                retrievedHeight = read.height,
                acquiredAtEpochMillis = read.acquiredAt
            ).takeIf { it.isSynthetic == read.synthetic }
        }.getOrNull()
    }

    /** No defaults: a missing field is an error, including a comment that is not even null. */
    @Serializable
    private data class PayloadV1(
        /** Repeats what the source says, so a synthetic image stays marked by its payload alone. */
        val synthetic: Boolean,
        val releaseId: String,
        val imageId: String,
        val types: List<String>,
        val communityApproved: Boolean,
        val comment: String?,
        val requestedSize: Int,
        val mediaType: String,
        val width: Int,
        val height: Int,
        val acquiredAt: Long
    )
}
