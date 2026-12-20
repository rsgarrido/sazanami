package io.github.rsgarrido.sazanami.online.artistpicturesearch

import io.github.rsgarrido.sazanami.data.SavedArtistPictureLicenseFamily
import io.github.rsgarrido.sazanami.data.SavedArtistPictureProvenance
import io.github.rsgarrido.sazanami.data.SavedArtistPictureTransformation
import io.github.rsgarrido.sazanami.online.artistpictures.ArtistPictureLicense
import io.github.rsgarrido.sazanami.online.artistpictures.ArtistPictureLicenseFamily
import io.github.rsgarrido.sazanami.online.artistpictures.ArtistPictureOption
import io.github.rsgarrido.sazanami.online.artistpictures.ArtistPictureTransformation
import io.github.rsgarrido.sazanami.online.artistpictures.OnlineArtistPicturesFeatureAvailability

/** How the stored picture differs from the original file, for the attribution's modification notice. */
enum class ArtistPictureModification { SCALED_BY_PROVIDER, CONVERTED_BY_PROVIDER, SCALED_BY_APP, REENCODED_BY_APP }

/**
 * What the interface shows to credit one online picture: before saving (from the option the user
 * inspects) and afterwards (from the provenance stored with it). Every value comes from the
 * validated provenance; nothing is fetched to build it.
 *
 * Links are for the user's browser, opened only on request. A synthetic (debug build) picture
 * has none: its file name and source page are invented and describe no real Commons file, so it
 * is never presented as Wikimedia content.
 */
class ArtistPictureAttribution internal constructor(
    /** E.g. "CC BY-SA 4.0", "CC0 1.0" or "Public domain"; a proper name, shown as-is. */
    val licenseName: String,
    val publicDomain: Boolean,
    /** The license deed on creativecommons.org; null for public domain and synthetic pictures. */
    val licenseUrl: String?,
    /** The file's Commons description page; null for synthetic pictures. */
    val sourceUrl: String?,
    val fileName: String,
    val author: String?,
    val credit: String?,
    val attributionRequired: Boolean,
    /** Non-copyright restrictions as stated, e.g. "personality". */
    val restrictions: List<String>,
    /** Known changes, in order. Before saving, only the provider's are known. */
    val modifications: List<ArtistPictureModification>,
    /** When the stored picture was downloaded; null before saving. */
    val retrievedAtEpochMillis: Long?,
    val isSynthetic: Boolean
) {
    override fun toString(): String = "ArtistPictureAttribution($licenseName, synthetic=$isSynthetic)"

    companion object {
        /** For a picture the user is inspecting before saving it. */
        fun of(option: ArtistPictureOption): ArtistPictureAttribution {
            val provenance = option.provenance
            val synthetic = provenance.sourceId == OnlineArtistPicturesFeatureAvailability.SYNTHETIC_SOURCE_ID
            return ArtistPictureAttribution(
                licenseName = provenance.license.shortName,
                publicDomain = provenance.license.family == ArtistPictureLicenseFamily.PUBLIC_DOMAIN,
                licenseUrl = provenance.license.deedUrl.takeUnless { synthetic },
                sourceUrl = provenance.descriptionPageUrl.takeUnless { synthetic },
                fileName = provenance.commonsFile.value,
                author = provenance.author,
                credit = provenance.credit,
                attributionRequired = provenance.attributionRequired,
                restrictions = provenance.restrictions.sorted(),
                modifications = provenance.transformations.map { it.asModification() },
                retrievedAtEpochMillis = provenance.retrieval?.retrievedAtEpochMillis,
                isSynthetic = synthetic
            )
        }

        /** For a saved picture, from its stored provenance (already validated when it was read). */
        fun of(saved: SavedArtistPictureProvenance): ArtistPictureAttribution {
            val license = ArtistPictureLicense(saved.licenseFamily.asLicenseFamily(), saved.licenseVersion, saved.licenseJurisdiction)
            val synthetic = saved.isSynthetic
            return ArtistPictureAttribution(
                licenseName = license.shortName,
                publicDomain = saved.licenseFamily == SavedArtistPictureLicenseFamily.PUBLIC_DOMAIN,
                licenseUrl = license.deedUrl.takeUnless { synthetic },
                sourceUrl = saved.sourcePageUrl.takeUnless { synthetic },
                fileName = saved.commonsFileName,
                author = saved.author,
                credit = saved.credit,
                attributionRequired = saved.attributionRequired,
                restrictions = saved.restrictions,
                modifications = saved.transformations.map { it.asModification() },
                retrievedAtEpochMillis = saved.retrievedAtEpochMillis,
                isSynthetic = synthetic
            )
        }

        private fun SavedArtistPictureLicenseFamily.asLicenseFamily() = when (this) {
            SavedArtistPictureLicenseFamily.CC0 -> ArtistPictureLicenseFamily.CC0
            SavedArtistPictureLicenseFamily.PUBLIC_DOMAIN -> ArtistPictureLicenseFamily.PUBLIC_DOMAIN
            SavedArtistPictureLicenseFamily.CC_BY -> ArtistPictureLicenseFamily.CC_BY
            SavedArtistPictureLicenseFamily.CC_BY_SA -> ArtistPictureLicenseFamily.CC_BY_SA
        }

        private fun ArtistPictureTransformation.asModification() = when (this) {
            ArtistPictureTransformation.SCALED_BY_PROVIDER -> ArtistPictureModification.SCALED_BY_PROVIDER
            ArtistPictureTransformation.CONVERTED_BY_PROVIDER -> ArtistPictureModification.CONVERTED_BY_PROVIDER
            ArtistPictureTransformation.SCALED_BY_APP -> ArtistPictureModification.SCALED_BY_APP
            ArtistPictureTransformation.REENCODED_BY_APP -> ArtistPictureModification.REENCODED_BY_APP
        }

        private fun SavedArtistPictureTransformation.asModification() = when (this) {
            SavedArtistPictureTransformation.SCALED_BY_PROVIDER -> ArtistPictureModification.SCALED_BY_PROVIDER
            SavedArtistPictureTransformation.CONVERTED_BY_PROVIDER -> ArtistPictureModification.CONVERTED_BY_PROVIDER
            SavedArtistPictureTransformation.SCALED_BY_APP -> ArtistPictureModification.SCALED_BY_APP
            SavedArtistPictureTransformation.REENCODED_BY_APP -> ArtistPictureModification.REENCODED_BY_APP
        }
    }
}
