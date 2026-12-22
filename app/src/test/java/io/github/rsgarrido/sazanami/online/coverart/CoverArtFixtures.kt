package io.github.rsgarrido.sazanami.online.coverart

import io.github.rsgarrido.sazanami.online.catalog.MusicBrainzId

/** Synthetic Cover Art Archive listings in the documented JSON shape. No real records or images. */
internal object CoverArtFixtures {
    const val RELEASE = "11111111-2222-4333-8444-555555555555"
    const val OTHER_RELEASE = "22222222-3333-4444-8555-666666666666"
    const val IMAGE = "10000000001"
    const val OTHER_IMAGE = "10000000002"

    val RELEASE_ID: MusicBrainzId = MusicBrainzId.parse(RELEASE)!!
    val IMAGE_ID: CoverArtImageId = CoverArtImageId.parse(IMAGE)!!

    /** Where archive.org is documented to store what the archive redirects to. */
    const val ITEM = "https://archive.org/download/mbid-$RELEASE"
    const val STORED_LISTING = "$ITEM/index.json"

    /** The name shown in the API documentation. */
    fun storedImage(pixels: Int = 1200, image: String = IMAGE) = "$ITEM/mbid-$RELEASE-$image-$pixels.jpg"

    /** The older name of the same thumbnail. */
    fun olderStoredImage(pixels: Int = 1200, image: String = IMAGE) = "$ITEM/mbid-$RELEASE-${image}_thumb$pixels.jpg"

    fun thumbnails(vararg keys: String): String =
        keys.joinToString(",", "{", "}") { "\"$it\":\"http://coverartarchive.org/release/$RELEASE/$IMAGE-$it.jpg\"" }

    /** The parts are raw JSON, so tests can leave them out (null) or break them. */
    fun image(
        id: String? = "\"$IMAGE\"",
        types: String? = "[\"Front\"]",
        front: String? = "true",
        back: String? = "false",
        approved: String? = "true",
        comment: String? = "\"\"",
        thumbnails: String? = thumbnails("250", "500", "1200", "small", "large")
    ): String = listOfNotNull(
        id?.let { "\"id\":$it" },
        types?.let { "\"types\":$it" },
        front?.let { "\"front\":$it" },
        back?.let { "\"back\":$it" },
        approved?.let { "\"approved\":$it" },
        thumbnails?.let { "\"thumbnails\":$it" },
        comment?.let { "\"comment\":$it" },
        "\"image\":\"http://example.invalid/never-followed.jpg\"",
        "\"edit\":1"
    ).joinToString(",", "{", "}")

    fun listing(vararg images: String, release: String? = "\"https://musicbrainz.org/release/$RELEASE\""): String =
        listOfNotNull(release?.let { "\"release\":$it" }, "\"images\":[${images.joinToString(",")}]").joinToString(",", "{", "}")

    fun listedImage(sizes: Set<CoverArtSize> = CoverArtSize.entries.toSet()) = CoverArtImage(
        release = RELEASE_ID,
        id = IMAGE_ID,
        types = listOf("Front"),
        isFront = true,
        isBack = false,
        isCommunityApproved = true,
        comment = null,
        availableSizes = sizes
    )
}
