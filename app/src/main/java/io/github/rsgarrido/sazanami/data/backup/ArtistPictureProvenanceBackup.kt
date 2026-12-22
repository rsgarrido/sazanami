package io.github.rsgarrido.sazanami.data.backup

import io.github.rsgarrido.sazanami.data.SavedArtistPictureProvenance
import io.github.rsgarrido.sazanami.data.artistIdentity
import io.github.rsgarrido.sazanami.data.visual.VisualAssetOwnerType
import kotlinx.serialization.Serializable

/**
 * The provenance of an artist picture saved from an online source, as backup schema 20 carries
 * it next to the picture's [BackupVisualAsset]. A manual picture has none.
 *
 * Every field is optional when reading, so a damaged record still decodes: it is then rejected
 * by [ArtistPictureProvenanceBackup.toSaved], and the picture is not restored at all rather than
 * restored as if it were manual. Restoring it makes no request and grants no online consent.
 */
@Serializable
data class BackupArtistPictureProvenance(
    val sourceId: String? = null,
    val musicBrainzArtistId: String? = null,
    val wikidataEntityId: String? = null,
    val commonsFileName: String? = null,
    val sourcePageUrl: String? = null,
    val licenseFamily: String? = null,
    val licenseVersion: String? = null,
    val licenseJurisdiction: String? = null,
    val author: String? = null,
    val credit: String? = null,
    val usageTerms: String? = null,
    val attributionRequired: Boolean? = null,
    val restrictions: List<String>? = null,
    val originalMediaType: String? = null,
    val originalWidth: Int? = null,
    val originalHeight: Int? = null,
    val originalSizeBytes: Long? = null,
    val retrievalProviderId: String? = null,
    val retrievedAtEpochMillis: Long? = null,
    val requestedWidth: Int? = null,
    val retrievedMediaType: String? = null,
    val retrievedWidth: Int? = null,
    val retrievedHeight: Int? = null,
    val retrievedSizeBytes: Long? = null,
    val retrievedSha256: String? = null,
    val transformations: List<String>? = null
)

internal object ArtistPictureProvenanceBackup {
    /** Asset references as the visual asset store names them. */
    private val SAFE_REFERENCE = Regex("^[A-Za-z0-9_.-]{1,255}$")

    fun fromSaved(saved: SavedArtistPictureProvenance) = BackupArtistPictureProvenance(
        sourceId = saved.sourceId,
        musicBrainzArtistId = saved.musicBrainzArtistId,
        wikidataEntityId = saved.wikidataEntityId,
        commonsFileName = saved.commonsFileName,
        sourcePageUrl = saved.sourcePageUrl,
        licenseFamily = saved.licenseFamily.name,
        licenseVersion = saved.licenseVersion,
        licenseJurisdiction = saved.licenseJurisdiction,
        author = saved.author,
        credit = saved.credit,
        usageTerms = saved.usageTerms,
        attributionRequired = saved.attributionRequired,
        restrictions = saved.restrictions,
        originalMediaType = saved.originalMediaType,
        originalWidth = saved.originalWidth,
        originalHeight = saved.originalHeight,
        originalSizeBytes = saved.originalSizeBytes,
        retrievalProviderId = saved.retrievalProviderId,
        retrievedAtEpochMillis = saved.retrievedAtEpochMillis,
        requestedWidth = saved.requestedWidth,
        retrievedMediaType = saved.retrievedMediaType,
        retrievedWidth = saved.retrievedWidth,
        retrievedHeight = saved.retrievedHeight,
        retrievedSizeBytes = saved.retrievedSizeBytes,
        retrievedSha256 = saved.retrievedSha256,
        transformations = saved.transformations.map { it.name }
    )

    /** What a restore does with an artist picture, going by its recorded provenance. */
    sealed interface Screening {
        /** It records none: a manual picture. */
        data object Manual : Screening

        /** An online picture with its complete provenance. */
        data class Online(val provenance: SavedArtistPictureProvenance) : Screening

        /** Not restored: it claims an online source, but its provenance is incomplete or invalid. */
        data object Unreadable : Screening

        /** Not restored: it is a debug build's synthetic picture, and this build restores none. */
        data object Synthetic : Screening
    }

    /** The one check of a picture's provenance, for restoring it and for announcing what will be restored. */
    fun screen(recorded: BackupArtistPictureProvenance?, restoresSynthetic: Boolean): Screening {
        if (recorded == null) return Screening.Manual
        val provenance = toSaved(recorded) ?: return Screening.Unreadable
        return if (provenance.isSynthetic && !restoresSynthetic) Screening.Synthetic else Screening.Online(provenance)
    }

    /** The validated provenance, or null if anything is missing, unknown or invalid. */
    fun toSaved(backup: BackupArtistPictureProvenance): SavedArtistPictureProvenance? = runCatching {
        SavedArtistPictureProvenance(
            sourceId = backup.sourceId!!,
            musicBrainzArtistId = backup.musicBrainzArtistId!!,
            wikidataEntityId = backup.wikidataEntityId!!,
            commonsFileName = backup.commonsFileName!!,
            sourcePageUrl = backup.sourcePageUrl!!,
            licenseFamily = SavedArtistPictureProvenance.licenseFamilyOrNull(backup.licenseFamily)!!,
            licenseVersion = backup.licenseVersion,
            licenseJurisdiction = backup.licenseJurisdiction,
            author = backup.author,
            credit = backup.credit,
            usageTerms = backup.usageTerms,
            attributionRequired = backup.attributionRequired!!,
            restrictions = backup.restrictions!!,
            originalMediaType = backup.originalMediaType,
            originalWidth = backup.originalWidth,
            originalHeight = backup.originalHeight,
            originalSizeBytes = backup.originalSizeBytes,
            retrievalProviderId = backup.retrievalProviderId!!,
            retrievedAtEpochMillis = backup.retrievedAtEpochMillis!!,
            requestedWidth = backup.requestedWidth!!,
            retrievedMediaType = backup.retrievedMediaType!!,
            retrievedWidth = backup.retrievedWidth!!,
            retrievedHeight = backup.retrievedHeight!!,
            retrievedSizeBytes = backup.retrievedSizeBytes!!,
            retrievedSha256 = backup.retrievedSha256!!,
            transformations = SavedArtistPictureProvenance.decodeTransformations(backup.transformations!!.joinToString(","))!!
        )
    }.getOrNull()

    /**
     * Structural checks for a backup's visual asset list: provenance only on artist pictures, and
     * only for an owner key that is the artist's own identity, with a well-formed asset
     * reference. A backup that breaks them was not written by Sazanami and is rejected whole.
     * Whether a picture's provenance itself is complete is decided per picture at restore
     * ([screen]); an incomplete one keeps that picture out of the restore.
     */
    fun validateStructure(assets: List<BackupVisualAsset>) {
        assets.forEach { asset ->
            if (asset.artistPictureProvenance == null) return@forEach
            require(asset.ownerType == VisualAssetOwnerType.ARTIST_IMAGE.name) {
                "Backup provenance is only valid for artist pictures."
            }
            require(SAFE_REFERENCE.matches(asset.assetReference)) { "Invalid artist picture reference in backup." }
            val name = asset.normalizedArtistName
            require(!name.isNullOrBlank()) { "Backup artist picture has no artist." }
            val identity = artistIdentity(name)
            require(identity.supportsCustomPicture && identity.key == asset.ownerKey) {
                "Backup artist picture does not match its artist."
            }
        }
    }
}
