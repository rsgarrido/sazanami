package io.github.rsgarrido.sazanami.online.metadata

import androidx.annotation.StringRes
import io.github.rsgarrido.sazanami.online.OnlineFeature
import io.github.rsgarrido.sazanami.online.OnlineOperationScope
import io.github.rsgarrido.sazanami.online.catalog.MusicBrainzId
import io.github.rsgarrido.sazanami.online.catalog.OnlineCatalogResult
import io.github.rsgarrido.sazanami.online.musicbrainz.MusicBrainzClient
import io.github.rsgarrido.sazanami.online.musicbrainz.MusicBrainzRecordingSearchPage
import io.github.rsgarrido.sazanami.online.musicbrainz.MusicBrainzRecordingSearchQuery
import io.github.rsgarrido.sazanami.online.musicbrainz.MusicBrainzReleaseBrowsePage
import io.github.rsgarrido.sazanami.online.musicbrainz.MusicBrainzReleaseSearchPage
import io.github.rsgarrido.sazanami.online.musicbrainz.MusicBrainzReleaseSearchQuery
import io.github.rsgarrido.sazanami.online.musicbrainz.MusicBrainzReleaseTracksLookup

/**
 * Where online metadata discovery gets its answers. Each call is one request that follows one
 * explicit user decision, inside an operation the operation manager started for
 * [OnlineFeature.METADATA], so authorization, cancellation and revocation apply alike. Another
 * page is another call. Nothing but the parameters is ever sent.
 *
 * Production has exactly one source, [MusicBrainzMetadataSource]; a debug build may supply a
 * synthetic one (see [OnlineMetadataFeatureAvailability]).
 */
internal interface OnlineMetadataSource {
    val sourceId: String

    /** True only for a debug-build source that returns made-up results without any request. */
    val isSynthetic: Boolean

    /** To be shown wherever its results appear when non-null; identifies synthetic results. */
    @get:StringRes
    val developmentNoticeRes: Int?
        get() = null

    /** Recordings matching the text the user reviewed, from record [offset] on. */
    suspend fun findRecordings(
        operation: OnlineOperationScope,
        query: MusicBrainzRecordingSearchQuery,
        offset: Int
    ): OnlineCatalogResult<MusicBrainzRecordingSearchPage>

    /** Releases matching the album title and artist the user reviewed, from record [offset] on. */
    suspend fun findReleases(
        operation: OnlineOperationScope,
        query: MusicBrainzReleaseSearchQuery,
        offset: Int
    ): OnlineCatalogResult<MusicBrainzReleaseSearchPage>

    /** Releases of the one [recording] the user chose, from record [offset] on. */
    suspend fun releasesOf(
        operation: OnlineOperationScope,
        recording: MusicBrainzId,
        offset: Int
    ): OnlineCatalogResult<MusicBrainzReleaseBrowsePage>

    /** The one [release] the user chose, with all of its tracks. */
    suspend fun tracksOf(
        operation: OnlineOperationScope,
        release: MusicBrainzId
    ): OnlineCatalogResult<MusicBrainzReleaseTracksLookup>
}

/** Which source a result came from, so that a synthetic value can always be told from a real one. */
data class OnlineMetadataOrigin(val sourceId: String, val isSynthetic: Boolean)

internal val OnlineMetadataSource.origin: OnlineMetadataOrigin
    get() = OnlineMetadataOrigin(sourceId, isSynthetic)

internal object MusicBrainzMetadataSource : OnlineMetadataSource {
    const val SOURCE_ID = "musicbrainz"

    override val sourceId: String = SOURCE_ID
    override val isSynthetic: Boolean = false

    override suspend fun findRecordings(
        operation: OnlineOperationScope,
        query: MusicBrainzRecordingSearchQuery,
        offset: Int
    ): OnlineCatalogResult<MusicBrainzRecordingSearchPage> {
        requireMetadata(operation)
        return MusicBrainzClient.searchRecordings(operation, query, offset)
    }

    override suspend fun findReleases(
        operation: OnlineOperationScope,
        query: MusicBrainzReleaseSearchQuery,
        offset: Int
    ): OnlineCatalogResult<MusicBrainzReleaseSearchPage> {
        requireMetadata(operation)
        return MusicBrainzClient.searchReleases(operation, query, offset)
    }

    override suspend fun releasesOf(
        operation: OnlineOperationScope,
        recording: MusicBrainzId,
        offset: Int
    ): OnlineCatalogResult<MusicBrainzReleaseBrowsePage> {
        requireMetadata(operation)
        return MusicBrainzClient.browseReleases(operation, recording, offset)
    }

    override suspend fun tracksOf(
        operation: OnlineOperationScope,
        release: MusicBrainzId
    ): OnlineCatalogResult<MusicBrainzReleaseTracksLookup> {
        requireMetadata(operation)
        return MusicBrainzClient.lookupReleaseTracks(operation, release)
    }
}

internal fun requireMetadata(operation: OnlineOperationScope) =
    require(operation.feature == OnlineFeature.METADATA) { "Not a metadata operation" }

/**
 * The single, fail-closed decision on whether online metadata exists in this build, as for the
 * other online features: consent can authorize the feature only where this says it is available.
 *
 * Every entry point (the settings category and the song editor's action, through the host that
 * composes the feature) reads this before consent. While the real provider is not approved, only
 * debug builds have a source, and it is synthetic; no other build lists or offers anything.
 */
internal sealed class OnlineMetadataFeatureAvailability {
    data object Unavailable : OnlineMetadataFeatureAvailability()

    class Available internal constructor(val source: OnlineMetadataSource) : OnlineMetadataFeatureAvailability() {
        override fun toString(): String = "Available(${source.sourceId})"
    }

    val sourceOrNull: OnlineMetadataSource?
        get() = (this as? Available)?.source

    companion object {
        /** The id a synthetic development source must declare. */
        const val SYNTHETIC_SOURCE_ID = "synthetic"

        /**
         * Public-release checkpoint: the release, recording, track, label and release group fields of
         * MusicBrainz are not reviewed against its published terms, and its real answers to these
         * requests have never been validated. Set to true only once both are done.
         */
        internal const val PROVIDER_APPROVED_FOR_RELEASE = false

        /** This build's availability: release builds get none; debug builds get synthetic results only. */
        val current: OnlineMetadataFeatureAvailability by lazy {
            decide(PROVIDER_APPROVED_FOR_RELEASE, OnlineMetadataDevelopment.source)
        }

        /**
         * Only a source that declares itself synthetic is accepted from the build-type hook, so a
         * development hook can never route requests to a real provider.
         */
        internal fun decide(
            providerApproved: Boolean,
            development: OnlineMetadataSource?
        ): OnlineMetadataFeatureAvailability = when {
            providerApproved -> Available(MusicBrainzMetadataSource)
            development != null && development.isSynthetic &&
                development.sourceId == SYNTHETIC_SOURCE_ID -> Available(development)
            else -> Unavailable
        }
    }
}
