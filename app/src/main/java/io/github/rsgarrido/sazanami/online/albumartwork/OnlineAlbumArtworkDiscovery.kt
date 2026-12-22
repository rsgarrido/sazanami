package io.github.rsgarrido.sazanami.online.albumartwork

import io.github.rsgarrido.sazanami.online.OnlineOperationScope
import io.github.rsgarrido.sazanami.online.catalog.MusicBrainzId
import io.github.rsgarrido.sazanami.online.catalog.OnlineCatalogFailure
import io.github.rsgarrido.sazanami.online.catalog.OnlineCatalogFailureReason
import io.github.rsgarrido.sazanami.online.catalog.OnlineCatalogResult
import io.github.rsgarrido.sazanami.online.coverart.CoverArtImage
import io.github.rsgarrido.sazanami.online.coverart.CoverArtImageId
import io.github.rsgarrido.sazanami.online.coverart.CoverArtSize
import io.github.rsgarrido.sazanami.online.musicbrainz.MusicBrainzRelease
import io.github.rsgarrido.sazanami.online.musicbrainz.MusicBrainzReleaseLookup

/** Which side of the album an image is stated to show. A description only: it selects nothing. */
enum class OnlineAlbumArtworkKind {
    FRONT,
    BACK,

    /** One image stated to be both, such as an unfolded sleeve; it is neither side on its own. */
    FRONT_AND_BACK,

    /** Stated to be something else only, such as a booklet or the medium. */
    OTHER,

    /** Nothing is stated about what the image shows. */
    UNKNOWN;

    companion object {
        internal const val FRONT_TYPE = "Front"
        internal const val BACK_TYPE = "Back"

        /** From the stated types and the archive's own front and back flags; nothing is guessed. */
        internal fun of(image: CoverArtImage): OnlineAlbumArtworkKind {
            val front = FRONT_TYPE in image.types || image.isFront == true
            val back = BACK_TYPE in image.types || image.isBack == true
            return when {
                front && back -> FRONT_AND_BACK
                front -> FRONT
                back -> BACK
                image.types.isNotEmpty() -> OTHER
                else -> UNKNOWN
            }
        }
    }
}

/**
 * One image the user may choose to preview: listed for the chosen release, accepted by the
 * MusicBrainz community, and available at a supported thumbnail size.
 *
 * Community acceptance is a review of the catalog entry only. It says nothing about copyright or
 * whether the image may be stored, embedded or shared, and neither does any property here.
 */
class OnlineAlbumArtworkCandidate internal constructor(
    internal val image: CoverArtImage,
    val origin: OnlineAlbumArtworkOrigin
) {
    init {
        require(image.isCommunityApproved == true) { "Only approved images are offered" }
        require(image.availableSizes.isNotEmpty()) { "Only images with a supported thumbnail are offered" }
    }

    val release: MusicBrainzId get() = image.release
    val id: CoverArtImageId get() = image.id

    /** Every type as stated, in order; [kind] does not replace them. Empty when none is stated. */
    val types: List<String> get() = image.types
    val kind: OnlineAlbumArtworkKind = OnlineAlbumArtworkKind.of(image)

    /** The image shows more than one thing, e.g. a front cover together with its spine. */
    val hasMultipleTypes: Boolean get() = types.distinct().size > 1

    /** The one image the archive shows as the release's front or back; null when not stated. */
    val isMainFront: Boolean? get() = image.isFront
    val isMainBack: Boolean? get() = image.isBack

    /** Untrusted text by the catalog's editors; null when none is stated. */
    val comment: String? get() = image.comment

    /** The advertised sizes, largest first. There is always one, and never the original. */
    val sizes: List<CoverArtSize> = image.availableSizes.sortedByDescending(CoverArtSize::pixels)
    val largestSize: CoverArtSize get() = sizes.first()

    /** Never includes identifiers or the comment. */
    override fun toString(): String = "OnlineAlbumArtworkCandidate($kind, $types, sizes=$sizes, synthetic=${origin.isSynthetic})"
}

/** Why a listed image is not offered. */
enum class OnlineAlbumArtworkWithholding {
    /** The edit that added it is still under review by the MusicBrainz community. */
    APPROVAL_PENDING,

    /** The listing does not say whether it was accepted, which is not taken for a yes. */
    APPROVAL_UNKNOWN,

    /** No supported thumbnail is advertised; the original is never requested instead. */
    NO_SUPPORTED_SIZE
}

enum class OnlineAlbumArtworkUnavailability {
    RELEASE_NOT_FOUND,

    /** The catalog answered with another release, which is not used in place of the chosen one. */
    RELEASE_REPLACED,

    /** The artwork was taken down. The archive is not asked for it. */
    ARTWORK_WITHDRAWN,

    /** Nothing is listed for this release. Other editions may have artwork; none is looked up. */
    NO_ARTWORK,

    /** Images are listed, but none may be offered; see [OnlineAlbumArtworkDiscovery.Unavailable.withheld]. */
    NOTHING_OFFERED
}

/** The artwork of the one release the user chose. Nothing has been selected or downloaded. */
sealed class OnlineAlbumArtworkDiscovery {
    class Found internal constructor(
        /** The chosen release, as it was looked up. */
        val release: MusicBrainzRelease,
        /** At least one, in the archive's order. */
        val candidates: List<OnlineAlbumArtworkCandidate>,
        /** How many listed images are not offered, by reason. */
        val withheld: Map<OnlineAlbumArtworkWithholding, Int>,
        /** Listed records that were malformed or duplicated, and therefore left out. */
        val skippedRecords: Int,
        /** More images are listed than were considered. */
        val truncated: Boolean
    ) : OnlineAlbumArtworkDiscovery() {
        override fun toString(): String = "Found(${candidates.size}, withheld=$withheld)"
    }

    class Unavailable internal constructor(
        val reason: OnlineAlbumArtworkUnavailability,
        /** Null when the chosen release itself was not found or was replaced. */
        val release: MusicBrainzRelease? = null,
        val withheld: Map<OnlineAlbumArtworkWithholding, Int> = emptyMap()
    ) : OnlineAlbumArtworkDiscovery() {
        override fun toString(): String = "Unavailable($reason, withheld=$withheld)"
    }

    class Failed internal constructor(val failure: OnlineCatalogFailure) : OnlineAlbumArtworkDiscovery() {
        override fun toString(): String = "Failed($failure)"
    }
}

/**
 * Looks up the chosen release and lists its artwork: at most two requests, neither retried nor
 * followed by one for another release, a release group or an image.
 */
internal object OnlineAlbumArtworkDiscoverer {
    suspend fun discover(
        source: OnlineAlbumArtworkSource,
        operation: OnlineOperationScope,
        chosen: MusicBrainzId
    ): OnlineAlbumArtworkDiscovery {
        requireAlbumArtwork(operation)
        val release = when (val answer = source.lookupRelease(operation, chosen)) {
            is OnlineCatalogResult.Found -> when (val lookup = answer.value) {
                is MusicBrainzReleaseLookup.Matched -> lookup.release
                is MusicBrainzReleaseLookup.DifferentRelease -> return replaced()
            }
            OnlineCatalogResult.NotFound ->
                return OnlineAlbumArtworkDiscovery.Unavailable(OnlineAlbumArtworkUnavailability.RELEASE_NOT_FOUND)
            is OnlineCatalogResult.Failed -> return OnlineAlbumArtworkDiscovery.Failed(answer.failure)
        }
        if (release.id != chosen) return replaced()
        // MusicBrainz already says there is nothing to ask the archive for.
        if (release.artwork?.isDarkened == true) return unavailable(OnlineAlbumArtworkUnavailability.ARTWORK_WITHDRAWN, release)
        if (release.artwork?.hasArtwork == false) return unavailable(OnlineAlbumArtworkUnavailability.NO_ARTWORK, release)

        operation.ensureAuthorized()
        val listing = when (val answer = source.listArtwork(operation, chosen)) {
            is OnlineCatalogResult.Found -> answer.value
            OnlineCatalogResult.NotFound -> return unavailable(OnlineAlbumArtworkUnavailability.NO_ARTWORK, release)
            is OnlineCatalogResult.Failed -> return OnlineAlbumArtworkDiscovery.Failed(answer.failure)
        }
        if (listing.release != chosen || listing.images.any { it.release != chosen }) {
            return OnlineAlbumArtworkDiscovery.Failed(OnlineCatalogFailure(OnlineCatalogFailureReason.MALFORMED_RESPONSE))
        }
        if (listing.images.isEmpty()) return unavailable(OnlineAlbumArtworkUnavailability.NO_ARTWORK, release)

        val withheld = listing.images.mapNotNull(::withholding).groupingBy { it }.eachCount()
        val candidates = listing.images.filter { withholding(it) == null }.map { OnlineAlbumArtworkCandidate(it, source.origin) }
        return if (candidates.isEmpty()) {
            unavailable(OnlineAlbumArtworkUnavailability.NOTHING_OFFERED, release, withheld)
        } else {
            OnlineAlbumArtworkDiscovery.Found(release, candidates, withheld, listing.skippedRecords, listing.truncated)
        }
    }

    /** Null for an image that may be offered. Only an explicit acceptance counts as one. */
    internal fun withholding(image: CoverArtImage): OnlineAlbumArtworkWithholding? = when {
        image.isCommunityApproved == false -> OnlineAlbumArtworkWithholding.APPROVAL_PENDING
        image.isCommunityApproved == null -> OnlineAlbumArtworkWithholding.APPROVAL_UNKNOWN
        image.availableSizes.isEmpty() -> OnlineAlbumArtworkWithholding.NO_SUPPORTED_SIZE
        else -> null
    }

    private fun replaced() = OnlineAlbumArtworkDiscovery.Unavailable(OnlineAlbumArtworkUnavailability.RELEASE_REPLACED)

    private fun unavailable(
        reason: OnlineAlbumArtworkUnavailability,
        release: MusicBrainzRelease,
        withheld: Map<OnlineAlbumArtworkWithholding, Int> = emptyMap()
    ) = OnlineAlbumArtworkDiscovery.Unavailable(reason, release, withheld)
}
