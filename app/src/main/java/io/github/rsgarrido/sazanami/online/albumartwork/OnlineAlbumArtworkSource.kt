package io.github.rsgarrido.sazanami.online.albumartwork

import androidx.annotation.StringRes
import io.github.rsgarrido.sazanami.online.OnlineFeature
import io.github.rsgarrido.sazanami.online.OnlineOperationScope
import io.github.rsgarrido.sazanami.online.OnlineStagedFile
import io.github.rsgarrido.sazanami.online.catalog.MusicBrainzId
import io.github.rsgarrido.sazanami.online.catalog.OnlineCatalogResult
import io.github.rsgarrido.sazanami.online.coverart.CoverArtArchiveClient
import io.github.rsgarrido.sazanami.online.coverart.CoverArtImage
import io.github.rsgarrido.sazanami.online.coverart.CoverArtListing
import io.github.rsgarrido.sazanami.online.coverart.CoverArtSize
import io.github.rsgarrido.sazanami.online.musicbrainz.MusicBrainzClient
import io.github.rsgarrido.sazanami.online.musicbrainz.MusicBrainzReleaseLookup
import io.github.rsgarrido.sazanami.online.musicbrainz.MusicBrainzReleaseSearchPage
import io.github.rsgarrido.sazanami.online.musicbrainz.MusicBrainzReleaseSearchQuery

/**
 * Where online album artwork discovery gets its answers. The steps are deliberately separate so
 * that each one follows an explicit user decision:
 *
 * 1. [searchReleases] returns text-only candidates, each a specific edition; no artwork is looked
 *    up for any of them, and none is selected.
 * 2. [lookupRelease] and [listArtwork] run for the one release the user chose
 *    ([OnlineAlbumArtworkDiscoverer]). Listing describes images and downloads none.
 * 3. [stageImage] stages the one image the user picked, at one advertised thumbnail size. Its
 *    bytes are unverified: only [OnlineAlbumArtworkPreviews] calls it, and verifies them.
 *
 * Every call runs inside an operation the operation manager started for
 * [OnlineFeature.ALBUM_ARTWORK], so authorization, cancellation and revocation apply alike.
 * Production has exactly one source, [MusicBrainzCoverArtSource]; a debug build may supply a
 * synthetic one (see [OnlineAlbumArtworkFeatureAvailability]).
 */
internal interface OnlineAlbumArtworkSource {
    val sourceId: String

    /** True only for a debug-build source that returns made-up results without any request. */
    val isSynthetic: Boolean

    /** To be shown wherever its results appear when non-null; identifies synthetic results. */
    @get:StringRes
    val developmentNoticeRes: Int?
        get() = null

    suspend fun searchReleases(
        operation: OnlineOperationScope,
        query: MusicBrainzReleaseSearchQuery
    ): OnlineCatalogResult<MusicBrainzReleaseSearchPage>

    suspend fun lookupRelease(
        operation: OnlineOperationScope,
        release: MusicBrainzId
    ): OnlineCatalogResult<MusicBrainzReleaseLookup>

    /** The artwork of exactly [release], never of its release group or another edition. */
    suspend fun listArtwork(
        operation: OnlineOperationScope,
        release: MusicBrainzId
    ): OnlineCatalogResult<CoverArtListing>

    /**
     * Stages [image] at [size] in the operation's download staging. The file is deleted if the
     * operation fails, is cancelled or loses authorization.
     */
    suspend fun stageImage(
        operation: OnlineOperationScope,
        image: CoverArtImage,
        size: CoverArtSize
    ): OnlineCatalogResult<OnlineStagedFile>
}

/**
 * Which source a result came from. Carried by everything derived from it, so a synthetic image
 * can still be told from a real one after it has left its session.
 */
data class OnlineAlbumArtworkOrigin(val sourceId: String, val isSynthetic: Boolean)

internal val OnlineAlbumArtworkSource.origin: OnlineAlbumArtworkOrigin
    get() = OnlineAlbumArtworkOrigin(sourceId, isSynthetic)

/** MusicBrainz for releases, the Cover Art Archive for their artwork. */
internal object MusicBrainzCoverArtSource : OnlineAlbumArtworkSource {
    const val SOURCE_ID = "musicbrainz_cover_art"

    override val sourceId: String = SOURCE_ID
    override val isSynthetic: Boolean = false

    override suspend fun searchReleases(
        operation: OnlineOperationScope,
        query: MusicBrainzReleaseSearchQuery
    ): OnlineCatalogResult<MusicBrainzReleaseSearchPage> {
        requireAlbumArtwork(operation)
        return MusicBrainzClient.searchReleases(operation, query)
    }

    override suspend fun lookupRelease(
        operation: OnlineOperationScope,
        release: MusicBrainzId
    ): OnlineCatalogResult<MusicBrainzReleaseLookup> {
        requireAlbumArtwork(operation)
        return MusicBrainzClient.lookupRelease(operation, release)
    }

    override suspend fun listArtwork(
        operation: OnlineOperationScope,
        release: MusicBrainzId
    ): OnlineCatalogResult<CoverArtListing> {
        requireAlbumArtwork(operation)
        return CoverArtArchiveClient.listArtwork(operation, release)
    }

    override suspend fun stageImage(
        operation: OnlineOperationScope,
        image: CoverArtImage,
        size: CoverArtSize
    ): OnlineCatalogResult<OnlineStagedFile> {
        requireAlbumArtwork(operation)
        return CoverArtArchiveClient.stageImage(operation, image, size)
    }
}

internal fun requireAlbumArtwork(operation: OnlineOperationScope) =
    require(operation.feature == OnlineFeature.ALBUM_ARTWORK) { "Not an album artwork operation" }

/**
 * The single, fail-closed decision on whether online album artwork exists in this build. Nothing
 * else may offer the category, compose a discovery session or show an entry point: consent can
 * authorize the feature only where this says it is available, never make it available.
 *
 * The settings catalog and the search host (`OnlineAlbumArtworkSearchHost`) read it. While the real
 * providers are not approved, only debug builds have a source, and it is synthetic.
 */
internal sealed class OnlineAlbumArtworkFeatureAvailability {
    data object Unavailable : OnlineAlbumArtworkFeatureAvailability()

    class Available internal constructor(val source: OnlineAlbumArtworkSource) : OnlineAlbumArtworkFeatureAvailability() {
        override fun toString(): String = "Available(${source.sourceId})"
    }

    val sourceOrNull: OnlineAlbumArtworkSource?
        get() = (this as? Available)?.source

    companion object {
        /** The id a synthetic development source must declare. */
        const val SYNTHETIC_SOURCE_ID = "synthetic"

        /**
         * Public-release checkpoint: the open points listed for the Cover Art Archive provider
         * (rights to the images above all) and the review of the MusicBrainz release fields are
         * unresolved, so the real providers are not offered in any build. Set to true only once
         * those reviews are complete.
         */
        internal const val PROVIDER_APPROVED_FOR_RELEASE = false

        /** This build's availability: release builds get none; debug builds get synthetic results only. */
        val current: OnlineAlbumArtworkFeatureAvailability by lazy {
            decide(PROVIDER_APPROVED_FOR_RELEASE, OnlineAlbumArtworkDevelopment.source)
        }

        /**
         * Only a source that declares itself synthetic is accepted from the build-type hook, so a
         * development hook can never route requests to a real provider.
         */
        internal fun decide(
            providerApproved: Boolean,
            development: OnlineAlbumArtworkSource?
        ): OnlineAlbumArtworkFeatureAvailability = when {
            providerApproved -> Available(MusicBrainzCoverArtSource)
            development != null && development.isSynthetic &&
                development.sourceId == SYNTHETIC_SOURCE_ID -> Available(development)
            else -> Unavailable
        }
    }
}
