package io.github.rsgarrido.sazanami.online.albumartwork

import io.github.rsgarrido.sazanami.online.OnlineOperationScope
import io.github.rsgarrido.sazanami.online.OnlineStagedFile
import io.github.rsgarrido.sazanami.online.artistpictures.ArtistPictureFixtures.jpeg
import io.github.rsgarrido.sazanami.online.catalog.MusicBrainzId
import io.github.rsgarrido.sazanami.online.catalog.OnlineCatalogResult
import io.github.rsgarrido.sazanami.online.coverart.CoverArtFixtures
import io.github.rsgarrido.sazanami.online.coverart.CoverArtImage
import io.github.rsgarrido.sazanami.online.coverart.CoverArtImageId
import io.github.rsgarrido.sazanami.online.coverart.CoverArtListing
import io.github.rsgarrido.sazanami.online.coverart.CoverArtSize
import io.github.rsgarrido.sazanami.online.musicbrainz.MusicBrainzArtworkIndicators
import io.github.rsgarrido.sazanami.online.musicbrainz.MusicBrainzRelease
import io.github.rsgarrido.sazanami.online.musicbrainz.MusicBrainzReleaseCandidate
import io.github.rsgarrido.sazanami.online.musicbrainz.MusicBrainzReleaseLookup
import io.github.rsgarrido.sazanami.online.musicbrainz.MusicBrainzReleaseSearchPage
import io.github.rsgarrido.sazanami.online.musicbrainz.MusicBrainzReleaseSearchQuery
import java.util.concurrent.CopyOnWriteArrayList

/** Synthetic releases and listed images for JVM tests. No real records or files. */
internal object OnlineAlbumArtworkFixtures {
    val RELEASE: MusicBrainzId = CoverArtFixtures.RELEASE_ID
    val OTHER_RELEASE: MusicBrainzId = MusicBrainzId.parse(CoverArtFixtures.OTHER_RELEASE)!!

    fun imageId(number: Int): CoverArtImageId = CoverArtImageId.parse(number.toString())!!

    /** Only what MusicBrainz always states, unless given. */
    fun release(
        id: MusicBrainzId = RELEASE,
        title: String = "Synthetic Tides",
        date: String? = null,
        artwork: MusicBrainzArtworkIndicators? = null
    ) = MusicBrainzRelease(
        id = id, releaseGroupId = null, title = title, artistCredit = null, date = date, country = null, status = null,
        disambiguation = null, labels = emptyList(), barcode = null, media = emptyList(), mediaCount = null, trackCount = null,
        artwork = artwork
    )

    fun indicators(hasArtwork: Boolean? = true, isDarkened: Boolean? = false) =
        MusicBrainzArtworkIndicators(hasArtwork, hasFront = null, hasBack = null, imageCount = null, isDarkened = isDarkened)

    fun page(vararg releases: MusicBrainzRelease, skipped: Int = 0, truncated: Boolean = false) = OnlineCatalogResult.Found(
        MusicBrainzReleaseSearchPage(releases.map { MusicBrainzReleaseCandidate(it, 100) }, releases.size, skipped, truncated)
    )

    fun image(
        number: Int = 1,
        types: List<String> = listOf("Front"),
        front: Boolean? = null,
        back: Boolean? = null,
        approved: Boolean? = true,
        comment: String? = null,
        sizes: Set<CoverArtSize> = CoverArtSize.entries.toSet(),
        release: MusicBrainzId = RELEASE
    ) = CoverArtImage(release, imageId(number), types, front, back, approved, comment, sizes)

    fun listing(vararg images: CoverArtImage, release: MusicBrainzId = RELEASE, skipped: Int = 0, truncated: Boolean = false) =
        OnlineCatalogResult.Found(CoverArtListing(release, images.toList(), skipped, truncated))
}

/** A scripted source that records every call; each answer can be replaced per test. */
internal class FakeOnlineAlbumArtworkSource(
    override val sourceId: String = MusicBrainzCoverArtSource.SOURCE_ID,
    override val isSynthetic: Boolean = false
) : OnlineAlbumArtworkSource {
    val calls = CopyOnWriteArrayList<String>()
    val queries = CopyOnWriteArrayList<MusicBrainzReleaseSearchQuery>()
    val lookedUp = CopyOnWriteArrayList<MusicBrainzId>()
    val listed = CopyOnWriteArrayList<MusicBrainzId>()
    val staged = CopyOnWriteArrayList<Pair<CoverArtImageId, CoverArtSize>>()

    @Volatile var search: suspend (MusicBrainzReleaseSearchQuery) -> OnlineCatalogResult<MusicBrainzReleaseSearchPage> =
        { OnlineAlbumArtworkFixtures.page() }

    @Volatile var lookup: suspend (MusicBrainzId) -> OnlineCatalogResult<MusicBrainzReleaseLookup> =
        { OnlineCatalogResult.Found(MusicBrainzReleaseLookup.Matched(OnlineAlbumArtworkFixtures.release(it))) }

    @Volatile var listing: suspend (MusicBrainzId) -> OnlineCatalogResult<CoverArtListing> = { OnlineCatalogResult.NotFound }

    /** By default an acceptable JPEG of the requested size. */
    @Volatile var stage: suspend (OnlineOperationScope, CoverArtImage, CoverArtSize) -> OnlineCatalogResult<OnlineStagedFile> =
        { operation, _, size -> OnlineCatalogResult.Found(operation.stageLocal(jpeg(size.pixels, size.pixels), "image/jpeg")!!) }

    override suspend fun searchReleases(operation: OnlineOperationScope, query: MusicBrainzReleaseSearchQuery):
        OnlineCatalogResult<MusicBrainzReleaseSearchPage> {
        calls += "search"
        queries += query
        return search(query)
    }

    override suspend fun lookupRelease(operation: OnlineOperationScope, release: MusicBrainzId):
        OnlineCatalogResult<MusicBrainzReleaseLookup> {
        calls += "lookup"
        lookedUp += release
        return lookup(release)
    }

    override suspend fun listArtwork(operation: OnlineOperationScope, release: MusicBrainzId): OnlineCatalogResult<CoverArtListing> {
        calls += "listing"
        listed += release
        return listing(release)
    }

    override suspend fun stageImage(operation: OnlineOperationScope, image: CoverArtImage, size: CoverArtSize):
        OnlineCatalogResult<OnlineStagedFile> {
        calls += "stage"
        staged += image.id to size
        return stage(operation, image, size)
    }
}
