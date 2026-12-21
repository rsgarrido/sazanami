package io.github.rsgarrido.sazanami.online.artistpictures

import io.github.rsgarrido.sazanami.online.catalog.MusicBrainzId
import io.github.rsgarrido.sazanami.online.catalog.WikidataEntityId
import io.github.rsgarrido.sazanami.online.wikimedia.CommonsFileName
import io.github.rsgarrido.sazanami.online.wikimedia.CommonsImageInfo
import io.github.rsgarrido.sazanami.online.wikimedia.CommonsThumbnail
import io.github.rsgarrido.sazanami.online.wikimedia.WikimediaUrls

/**
 * Changes made to a picture between the original file on Commons and what Sazanami stores,
 * recorded because Creative Commons attribution must indicate whether a work was modified.
 */
enum class ArtistPictureTransformation {
    /** Commons rendered a smaller thumbnail of the original. */
    SCALED_BY_PROVIDER,

    /** Commons rendered the thumbnail in another format than the original (e.g. TIFF to JPEG). */
    CONVERTED_BY_PROVIDER,

    /** Sazanami stored variants smaller than the downloaded thumbnail. */
    SCALED_BY_APP,

    /** Sazanami re-encoded the image as WebP, which also removes embedded metadata. */
    REENCODED_BY_APP
}

/** The original file on Commons, as its description stated it. */
class ArtistPictureOriginal internal constructor(
    val mediaType: String?,
    val width: Int?,
    val height: Int?,
    val sizeBytes: Long?
) {
    override fun toString(): String = "ArtistPictureOriginal($mediaType, ${width}x$height)"
}

/** When and how the picture was obtained; null until it has been downloaded. */
class ArtistPictureRetrieval internal constructor(
    /** Wall-clock time of the download, in epoch milliseconds. */
    val retrievedAtEpochMillis: Long,
    /** The provider that served the file, e.g. "wikimedia". */
    val providerId: String,
    /** The rendered thumbnail width that was requested. */
    val requestedWidth: Int,
    /** The format, size and dimensions of the bytes actually received. */
    val image: ArtistPictureImageFacts
) {
    override fun toString(): String = "ArtistPictureRetrieval($providerId, $image)"
}

/**
 * Everything needed to credit, verify and trace an online artist picture: who made it, under
 * which license, where it is described, how it was found and when it was obtained, and what was
 * changed. Text values are bounded plain text from the file description; addresses are HTTPS and
 * for the user's browser only.
 */
class ArtistPictureProvenance internal constructor(
    /** The discovery source, e.g. "musicbrainz_wikimedia" (or "synthetic" in debug builds). */
    val sourceId: String,
    /** The MusicBrainz artist the user chose. */
    val musicBrainzArtist: MusicBrainzId,
    /** The Wikidata item that MusicBrainz links that artist to. */
    val wikidataEntity: WikidataEntityId,
    val commonsFile: CommonsFileName,
    /** The file's description page on Commons: the source reference for attribution. */
    val descriptionPageUrl: String,
    val license: ArtistPictureLicense,
    /** The creator to credit, as the description names them. */
    val author: String?,
    val credit: String?,
    val usageTerms: String?,
    /** True when the license or the description requires crediting the author. */
    val attributionRequired: Boolean,
    /** Non-copyright restrictions such as "personality" or "trademarked", kept as stated. */
    val restrictions: Set<String>,
    val original: ArtistPictureOriginal,
    val retrieval: ArtistPictureRetrieval?,
    /** In the order they were applied. */
    val transformations: List<ArtistPictureTransformation>
) {
    internal fun retrieved(retrieval: ArtistPictureRetrieval, transformations: List<ArtistPictureTransformation>) =
        copy(retrieval = retrieval, transformations = (this.transformations + transformations).distinct())

    internal fun transformed(transformations: List<ArtistPictureTransformation>) =
        copy(transformations = (this.transformations + transformations).distinct())

    private fun copy(
        retrieval: ArtistPictureRetrieval? = this.retrieval,
        transformations: List<ArtistPictureTransformation> = this.transformations
    ) = ArtistPictureProvenance(
        sourceId, musicBrainzArtist, wikidataEntity, commonsFile, descriptionPageUrl, license, author, credit,
        usageTerms, attributionRequired, restrictions, original, retrieval, transformations
    )

    override fun toString(): String =
        "ArtistPictureProvenance($sourceId, ${license.shortName}, restrictions=$restrictions, retrieved=${retrieval != null}, " +
            "transformations=$transformations)"
}

/** A picture the user may choose: eligible, with its thumbnail address and full provenance. */
class ArtistPictureOption internal constructor(
    val thumbnail: CommonsThumbnail,
    val provenance: ArtistPictureProvenance
) {
    val file: CommonsFileName get() = provenance.commonsFile

    override fun toString(): String = "ArtistPictureOption($thumbnail, $provenance)"
}

/** Why a picture of the chosen artist is not offered. */
enum class ArtistPictureRejection {
    /** Commons has no such file. */
    FILE_MISSING,

    /** The file is not a still image Sazanami can store. */
    UNSUPPORTED_MEDIA,

    /** Commons rendered no usable thumbnail. */
    NO_THUMBNAIL,

    /** The file has no valid description page to refer to. */
    SOURCE_MISSING,

    LICENSE_MISSING,
    LICENSE_UNRECOGNIZED,
    LICENSE_NOT_PERMITTED,
    LICENSE_CONFLICTING,
    LICENSE_VERSION_MISSING,
    LICENSE_ATTRIBUTION_CONTRADICTED,

    /** The license requires credit but the description names no author. */
    AUTHOR_MISSING
}

class RejectedArtistPicture internal constructor(
    val file: CommonsFileName,
    val reason: ArtistPictureRejection
) {
    override fun toString(): String = "RejectedArtistPicture($reason)"
}

/** Decides whether one described Commons file may be offered, and with which provenance. */
internal object ArtistPictureEligibility {
    private val STILL_IMAGE_TYPES = setOf(
        "image/jpeg", "image/png", "image/webp", "image/gif", "image/tiff", "image/svg+xml"
    )

    sealed class Decision {
        class Eligible(val option: ArtistPictureOption) : Decision()
        class Ineligible(val reason: ArtistPictureRejection) : Decision()
    }

    fun evaluate(
        sourceId: String,
        artist: MusicBrainzId,
        entity: WikidataEntityId,
        info: CommonsImageInfo
    ): Decision {
        if (info.mediaType == null || info.mediaType !in STILL_IMAGE_TYPES) return ineligible(ArtistPictureRejection.UNSUPPORTED_MEDIA)
        val thumbnail = info.thumbnail ?: return ineligible(ArtistPictureRejection.NO_THUMBNAIL)
        val descriptionPage = WikimediaUrls.commonsDescriptionPage(info.descriptionPageUrl)
            ?: return ineligible(ArtistPictureRejection.SOURCE_MISSING)
        val metadata = info.metadata
        val license = when (val decision = ArtistPictureLicensing.classify(metadata)) {
            is ArtistPictureLicenseDecision.Accepted -> decision.license
            is ArtistPictureLicenseDecision.Rejected -> return ineligible(decision.problem.asRejection())
        }
        val attributionRequired = license.family.requiresAttribution || metadata.attributionRequired == true
        if (attributionRequired && metadata.artist == null) return ineligible(ArtistPictureRejection.AUTHOR_MISSING)
        val provenance = ArtistPictureProvenance(
            sourceId = sourceId,
            musicBrainzArtist = artist,
            wikidataEntity = entity,
            commonsFile = info.file,
            descriptionPageUrl = descriptionPage,
            license = license,
            author = metadata.artist,
            credit = metadata.credit,
            usageTerms = metadata.usageTerms,
            attributionRequired = attributionRequired,
            restrictions = metadata.restrictions,
            original = ArtistPictureOriginal(info.mediaType, info.width, info.height, info.sizeBytes),
            retrieval = null,
            transformations = emptyList()
        )
        return Decision.Eligible(ArtistPictureOption(thumbnail, provenance))
    }

    private fun ineligible(reason: ArtistPictureRejection) = Decision.Ineligible(reason)

    private fun ArtistPictureLicenseProblem.asRejection() = when (this) {
        ArtistPictureLicenseProblem.MISSING -> ArtistPictureRejection.LICENSE_MISSING
        ArtistPictureLicenseProblem.UNRECOGNIZED -> ArtistPictureRejection.LICENSE_UNRECOGNIZED
        ArtistPictureLicenseProblem.NOT_PERMITTED -> ArtistPictureRejection.LICENSE_NOT_PERMITTED
        ArtistPictureLicenseProblem.CONFLICTING -> ArtistPictureRejection.LICENSE_CONFLICTING
        ArtistPictureLicenseProblem.VERSION_MISSING -> ArtistPictureRejection.LICENSE_VERSION_MISSING
        ArtistPictureLicenseProblem.ATTRIBUTION_CONTRADICTED -> ArtistPictureRejection.LICENSE_ATTRIBUTION_CONTRADICTED
    }
}
