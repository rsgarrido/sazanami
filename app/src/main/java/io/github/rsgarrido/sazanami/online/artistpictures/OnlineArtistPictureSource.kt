package io.github.rsgarrido.sazanami.online.artistpictures

import androidx.annotation.StringRes
import io.github.rsgarrido.sazanami.online.OnlineFeature
import io.github.rsgarrido.sazanami.online.OnlineOperationScope
import io.github.rsgarrido.sazanami.online.OnlineStagedFile
import io.github.rsgarrido.sazanami.online.catalog.MusicBrainzId
import io.github.rsgarrido.sazanami.online.catalog.OnlineCatalogResult
import io.github.rsgarrido.sazanami.online.catalog.WikidataEntityId
import io.github.rsgarrido.sazanami.online.musicbrainz.MusicBrainzArtistDetails
import io.github.rsgarrido.sazanami.online.musicbrainz.MusicBrainzArtistSearchPage
import io.github.rsgarrido.sazanami.online.musicbrainz.MusicBrainzArtistSearchQuery
import io.github.rsgarrido.sazanami.online.musicbrainz.MusicBrainzClient
import io.github.rsgarrido.sazanami.online.wikimedia.CommonsFileName
import io.github.rsgarrido.sazanami.online.wikimedia.CommonsImageInfoPage
import io.github.rsgarrido.sazanami.online.wikimedia.CommonsThumbnail
import io.github.rsgarrido.sazanami.online.wikimedia.WikidataImageFiles
import io.github.rsgarrido.sazanami.online.wikimedia.WikimediaClient
import io.github.rsgarrido.sazanami.online.wikimedia.WikimediaThumbnailWidth

/**
 * Where online artist picture discovery gets its answers. The steps are deliberately separate so
 * that each one follows an explicit user decision:
 *
 * 1. [searchArtists] returns text-only candidates (names and disambiguation); no picture is looked
 *    up for any of them, and none is selected.
 * 2. [artistDetails] and [imageFiles] run for the one artist the user chose.
 * 3. [imageInfo] describes that artist's files: license, credit and a thumbnail address, and
 *    [musicBrainzArtists] confirms that the Wikidata item links back to the chosen artist.
 * 4. [downloadThumbnail] stages the one picture the user picked, for verification and import.
 *
 * Every call runs inside an operation the operation manager started for
 * [OnlineFeature.ARTIST_PICTURES], so authorization, cancellation and revocation apply alike.
 * Production has exactly one source, [MusicBrainzWikimediaArtistPictureSource]; a debug build may
 * supply a synthetic one (see [OnlineArtistPicturesFeatureAvailability]).
 */
internal interface OnlineArtistPictureSource {
    /** Identifies the source in a future picture's provenance. */
    val sourceId: String

    /** True only for a debug-build source that returns made-up results without any request. */
    val isSynthetic: Boolean

    /** Shown wherever its results appear when non-null; identifies synthetic results. */
    @get:StringRes
    val developmentNoticeRes: Int?
        get() = null

    suspend fun searchArtists(
        operation: OnlineOperationScope,
        query: MusicBrainzArtistSearchQuery
    ): OnlineCatalogResult<MusicBrainzArtistSearchPage>

    suspend fun artistDetails(
        operation: OnlineOperationScope,
        artist: MusicBrainzId
    ): OnlineCatalogResult<MusicBrainzArtistDetails>

    suspend fun imageFiles(
        operation: OnlineOperationScope,
        entity: WikidataEntityId
    ): OnlineCatalogResult<WikidataImageFiles>

    suspend fun imageInfo(
        operation: OnlineOperationScope,
        files: List<CommonsFileName>,
        width: WikimediaThumbnailWidth
    ): OnlineCatalogResult<CommonsImageInfoPage>

    /** The MusicBrainz artists the item states (P434); empty when it states none. */
    suspend fun musicBrainzArtists(
        operation: OnlineOperationScope,
        entity: WikidataEntityId
    ): OnlineCatalogResult<List<MusicBrainzId>>

    /**
     * Stages [thumbnail] in the operation's download staging. The file is deleted if the
     * operation fails, is cancelled or loses authorization; its bytes are not yet verified.
     */
    suspend fun downloadThumbnail(
        operation: OnlineOperationScope,
        thumbnail: CommonsThumbnail
    ): OnlineCatalogResult<OnlineStagedFile>
}

/** MusicBrainz for artists, Wikidata for their image statement, Commons for the files. */
internal object MusicBrainzWikimediaArtistPictureSource : OnlineArtistPictureSource {
    const val SOURCE_ID = "musicbrainz_wikimedia"

    override val sourceId: String = SOURCE_ID
    override val isSynthetic: Boolean = false

    override suspend fun searchArtists(
        operation: OnlineOperationScope,
        query: MusicBrainzArtistSearchQuery
    ): OnlineCatalogResult<MusicBrainzArtistSearchPage> {
        requireArtistPictures(operation)
        return MusicBrainzClient.searchArtists(operation, query)
    }

    override suspend fun artistDetails(
        operation: OnlineOperationScope,
        artist: MusicBrainzId
    ): OnlineCatalogResult<MusicBrainzArtistDetails> {
        requireArtistPictures(operation)
        return MusicBrainzClient.lookupArtist(operation, artist)
    }

    override suspend fun imageFiles(
        operation: OnlineOperationScope,
        entity: WikidataEntityId
    ): OnlineCatalogResult<WikidataImageFiles> {
        requireArtistPictures(operation)
        return WikimediaClient.imageFiles(operation, entity)
    }

    override suspend fun imageInfo(
        operation: OnlineOperationScope,
        files: List<CommonsFileName>,
        width: WikimediaThumbnailWidth
    ): OnlineCatalogResult<CommonsImageInfoPage> {
        requireArtistPictures(operation)
        return WikimediaClient.imageInfo(operation, files, width)
    }

    override suspend fun musicBrainzArtists(
        operation: OnlineOperationScope,
        entity: WikidataEntityId
    ): OnlineCatalogResult<List<MusicBrainzId>> {
        requireArtistPictures(operation)
        return WikimediaClient.musicBrainzArtists(operation, entity)
    }

    override suspend fun downloadThumbnail(
        operation: OnlineOperationScope,
        thumbnail: CommonsThumbnail
    ): OnlineCatalogResult<OnlineStagedFile> {
        requireArtistPictures(operation)
        return WikimediaClient.thumbnail(operation, thumbnail)
    }

    private fun requireArtistPictures(operation: OnlineOperationScope) =
        require(operation.feature == OnlineFeature.ARTIST_PICTURES) { "Not an artist pictures operation" }
}

/**
 * The single, fail-closed decision on whether online artist pictures exist in this build. Nothing
 * else may offer the category, compose a discovery session or show an entry point: consent can
 * authorize the feature only where this says it is available, never make it available.
 */
internal sealed class OnlineArtistPicturesFeatureAvailability {
    data object Unavailable : OnlineArtistPicturesFeatureAvailability()

    class Available internal constructor(val source: OnlineArtistPictureSource) : OnlineArtistPicturesFeatureAvailability() {
        override fun toString(): String = "Available(${source.sourceId})"
    }

    val sourceOrNull: OnlineArtistPictureSource?
        get() = (this as? Available)?.source

    companion object {
        /** The id a synthetic development source must declare. */
        const val SYNTHETIC_SOURCE_ID = "synthetic"

        /**
         * Public-release checkpoint: discovery, the license policy, verified downloads, the
         * visual asset import, provenance storage, guarded picture assignment, attribution
         * display and the user interface exist, but the providers' terms, attribution wording and
         * the complete flow have not been reviewed against real records, so the real providers
         * are not offered in any build. Set to true only once that review is complete.
         */
        internal const val PROVIDER_APPROVED_FOR_RELEASE = false

        /** This build's availability: release builds get none; debug builds get synthetic results only. */
        val current: OnlineArtistPicturesFeatureAvailability by lazy {
            decide(PROVIDER_APPROVED_FOR_RELEASE, OnlineArtistPicturesDevelopment.source)
        }

        /**
         * Only a source that declares itself synthetic is accepted from the build-type hook, so a
         * development hook can never route requests to a real provider.
         */
        internal fun decide(
            providerApproved: Boolean,
            development: OnlineArtistPictureSource?
        ): OnlineArtistPicturesFeatureAvailability = when {
            providerApproved -> Available(MusicBrainzWikimediaArtistPictureSource)
            development != null && development.isSynthetic &&
                development.sourceId == SYNTHETIC_SOURCE_ID -> Available(development)
            else -> Unavailable
        }
    }
}
