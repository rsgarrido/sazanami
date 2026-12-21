package io.github.rsgarrido.sazanami.online.coverart

import io.github.rsgarrido.sazanami.online.catalog.MusicBrainzId

/**
 * The Cover Art Archive's number for one image. Opaque: only values that pass [parse] exist, so
 * one can be placed in a request path, and nothing is read from it. [toString] omits the value.
 */
class CoverArtImageId private constructor(val value: String) {
    override fun equals(other: Any?): Boolean = other is CoverArtImageId && other.value == value

    override fun hashCode(): Int = value.hashCode()

    override fun toString(): String = "CoverArtImageId"

    companion object {
        private val PATTERN = Regex("^[1-9][0-9]{0,18}$")

        fun parse(text: String?): CoverArtImageId? = text?.takeIf(PATTERN::matches)?.let(::CoverArtImageId)
    }
}

/** The documented thumbnail sizes. Originals, of unlimited size and any format, are not offered. */
enum class CoverArtSize(val pixels: Int) {
    SMALL(250),
    MEDIUM(500),
    LARGE(1_200)
}

/**
 * One image listed for [release], as the Cover Art Archive describes it. Null and empty mean it
 * was not stated; nothing is derived from other fields. The listing says nothing about copyright
 * or permitted use, and neither does any property here.
 */
class CoverArtImage internal constructor(
    val release: MusicBrainzId,
    val id: CoverArtImageId,
    /** As stated, e.g. "Front", "Back", "Booklet" or "Spine"; an image can have several. */
    val types: List<String>,
    /** Whether this is the one image shown as the release's front, not whether it has that type. */
    val isFront: Boolean?,
    val isBack: Boolean?,
    /**
     * Whether the MusicBrainz community accepted the edit that added the image; false while it is
     * pending. A review of the catalog entry only, never a permission to use the image.
     */
    val isCommunityApproved: Boolean?,
    /** The editors' free-text remark about the image, exactly as stated. Untrusted text. */
    val comment: String?,
    /** Sizes the listing names. Other sizes are not requested. */
    val availableSizes: Set<CoverArtSize>
) {
    /** Never includes identifiers or the comment. */
    override fun toString(): String =
        "CoverArtImage($types, front=$isFront, back=$isBack, approved=$isCommunityApproved, sizes=$availableSizes)"
}

/** The artwork listed for one release, in the archive's order. Nothing is selected or downloaded. */
class CoverArtListing internal constructor(
    val release: MusicBrainzId,
    val images: List<CoverArtImage>,
    /** Records that were present but malformed or duplicated, and therefore left out. */
    val skippedRecords: Int,
    /** True if more images were listed than are accepted; the rest were ignored. */
    val truncated: Boolean
) {
    override fun toString(): String = "CoverArtListing(${images.size}, skipped=$skippedRecords, truncated=$truncated)"
}
