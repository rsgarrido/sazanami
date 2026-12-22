package io.github.rsgarrido.sazanami.data

/** Made-up provenance of saved online album artwork; no real records. */
internal object SavedAlbumArtworkProvenanceFixtures {
    const val RELEASE = "11111111-2222-4333-8444-555555555555"
    const val IMAGE = "10000000001"

    fun provenance(
        types: List<String> = listOf("Front", "Spine"),
        comment: String? = "Made-up scan, \"first\" pressing",
        imageId: String = IMAGE
    ) = SavedAlbumArtworkProvenance(
        sourceId = SavedAlbumArtworkProvenance.SOURCE_MUSICBRAINZ_COVER_ART,
        musicBrainzReleaseId = RELEASE,
        imageId = imageId,
        reportedTypes = types,
        communityApproved = true,
        comment = comment,
        requestedSizePixels = 1_200,
        retrievedMediaType = "image/jpeg",
        retrievedWidth = 1_200,
        retrievedHeight = 1_190,
        acquiredAtEpochMillis = 1_700_000_000_000L
    )

    /** As a debug build's made-up source would record it. */
    fun synthetic() = provenance(comment = null).copy(
        sourceId = SavedAlbumArtworkProvenance.SOURCE_SYNTHETIC,
        musicBrainzReleaseId = "00000000-0000-4000-9000-000000000001",
        imageId = "9000000000000001001",
        retrievedMediaType = "image/png"
    )
}
