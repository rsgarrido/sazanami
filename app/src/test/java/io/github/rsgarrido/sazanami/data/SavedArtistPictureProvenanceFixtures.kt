package io.github.rsgarrido.sazanami.data

/** Made-up provenance of a saved online artist picture; no real records. */
internal object SavedArtistPictureProvenanceFixtures {
    const val SHA256 = "0123456789abcdef0123456789abcdef0123456789abcdef0123456789abcdef"

    fun provenance(
        licenseFamily: SavedArtistPictureLicenseFamily = SavedArtistPictureLicenseFamily.CC_BY_SA,
        licenseVersion: String? = "4.0",
        author: String? = "Synthetic Photographer",
        attributionRequired: Boolean = true,
        restrictions: List<String> = listOf("personality"),
        transformations: List<SavedArtistPictureTransformation> = listOf(
            SavedArtistPictureTransformation.SCALED_BY_PROVIDER,
            SavedArtistPictureTransformation.REENCODED_BY_APP
        )
    ) = SavedArtistPictureProvenance(
        sourceId = SavedArtistPictureProvenance.SOURCE_MUSICBRAINZ_WIKIMEDIA,
        musicBrainzArtistId = "0b30a7c9-3d47-4f5a-a6c6-5b5c0c0e7b88",
        wikidataEntityId = "Q42",
        commonsFileName = "Synthetic portrait.jpg",
        sourcePageUrl = "https://" + "commons.wikimedia.org/wiki/File:Synthetic_portrait.jpg",
        licenseFamily = licenseFamily,
        licenseVersion = licenseVersion,
        licenseJurisdiction = null,
        author = author,
        credit = "Own work",
        usageTerms = "Creative Commons Attribution-Share Alike 4.0",
        attributionRequired = attributionRequired,
        restrictions = restrictions,
        originalMediaType = "image/jpeg",
        originalWidth = 4000,
        originalHeight = 3000,
        originalSizeBytes = 2_456_789L,
        retrievalProviderId = SavedArtistPictureProvenance.RETRIEVAL_PROVIDER_WIKIMEDIA,
        retrievedAtEpochMillis = 1_700_000_000_000L,
        requestedWidth = 1280,
        retrievedMediaType = "image/jpeg",
        retrievedWidth = 1280,
        retrievedHeight = 960,
        retrievedSizeBytes = 123_456L,
        retrievedSha256 = SHA256,
        transformations = transformations
    )
}
