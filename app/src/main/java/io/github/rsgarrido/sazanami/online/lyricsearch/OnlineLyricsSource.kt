package io.github.rsgarrido.sazanami.online.lyricsearch

import androidx.annotation.StringRes
import io.github.rsgarrido.sazanami.online.OnlineOperationScope
import io.github.rsgarrido.sazanami.online.lyrics.LrclibClient
import io.github.rsgarrido.sazanami.online.lyrics.LrclibLookupQuery
import io.github.rsgarrido.sazanami.online.lyrics.LrclibProvider
import io.github.rsgarrido.sazanami.online.lyrics.LrclibSearchQuery
import io.github.rsgarrido.sazanami.online.lyrics.OnlineLyricsLookupResult
import io.github.rsgarrido.sazanami.online.lyrics.OnlineLyricsSearchResult
import io.github.rsgarrido.sazanami.online.lyrics.OnlineLyricsTrack

/**
 * Where a search session's provider answers come from. Every call runs inside an operation the
 * [io.github.rsgarrido.sazanami.online.OnlineOperationManager] started for the lyrics feature, so
 * the lyrics authorization, cancellation and revocation apply to every source alike.
 *
 * Production has exactly one source, [LrclibLyricsSource]. A debug build may also supply a
 * synthetic source (see [OnlineLyricsFeatureAvailability]); it never exists in release builds.
 */
internal interface OnlineLyricsSource {
    /** The provider id saved lyrics cite; see [OnlineLyricsOrigin]. */
    val providerId: String

    /** Proper name shown as-is in every locale. */
    val displayName: String

    /** True only for a debug-build source that returns made-up results without any request. */
    val isSynthetic: Boolean

    /** Shown wherever results appear when non-null; identifies synthetic results. */
    @get:StringRes
    val developmentNoticeRes: Int?

    /**
     * [target] is the session's local track, available to a synthetic source so its made-up
     * records can resemble it. A real provider receives only what [query] holds.
     */
    suspend fun lookup(operation: OnlineOperationScope, query: LrclibLookupQuery, target: OnlineLyricsTrack): OnlineLyricsLookupResult

    suspend fun search(operation: OnlineOperationScope, query: LrclibSearchQuery, target: OnlineLyricsTrack): OnlineLyricsSearchResult
}

/** LRCLIB, through its client: one throttled, authorized request per call, never retried. */
internal object LrclibLyricsSource : OnlineLyricsSource {
    override val providerId: String = LrclibProvider.ID
    override val displayName: String = LrclibProvider.DISPLAY_NAME
    override val isSynthetic: Boolean = false
    override val developmentNoticeRes: Int? = null

    // The target is never sent: LRCLIB requests are built from the query alone.
    override suspend fun lookup(operation: OnlineOperationScope, query: LrclibLookupQuery, target: OnlineLyricsTrack): OnlineLyricsLookupResult =
        LrclibClient.lookup(operation, query)

    override suspend fun search(operation: OnlineOperationScope, query: LrclibSearchQuery, target: OnlineLyricsTrack): OnlineLyricsSearchResult =
        LrclibClient.search(operation, query)
}

/**
 * The single, fail-closed decision on whether online lyrics search exists in this build. Nothing
 * else may offer the lyrics category, compose a search session or show an entry point: consent can
 * authorize the feature only where this says it is available, never make it available.
 */
internal sealed class OnlineLyricsFeatureAvailability {
    data object Unavailable : OnlineLyricsFeatureAvailability()

    class Available internal constructor(val source: OnlineLyricsSource) : OnlineLyricsFeatureAvailability() {
        override fun toString(): String = "Available(${source.providerId})"
    }

    val sourceOrNull: OnlineLyricsSource?
        get() = (this as? Available)?.source

    companion object {
        /**
         * Public-release checkpoint: LRCLIB's API terms, content rights, persistence and embedding
         * permissions and privacy statement are unresolved, so the real provider is not offered in
         * any build. Set to true only once they are resolved; [OnlineLyricsDevelopment] can then be
         * removed together with the debug synthetic source.
         */
        internal const val PROVIDER_APPROVED_FOR_RELEASE = false

        /** This build's availability: release builds get none; debug builds get synthetic results only. */
        val current: OnlineLyricsFeatureAvailability by lazy { decide(PROVIDER_APPROVED_FOR_RELEASE, OnlineLyricsDevelopment.source) }

        /**
         * Only a source that declares itself synthetic is accepted from the build-type hook, so a
         * development hook can never route requests to a real provider.
         */
        internal fun decide(providerApproved: Boolean, development: OnlineLyricsSource?): OnlineLyricsFeatureAvailability = when {
            providerApproved -> Available(LrclibLyricsSource)
            development != null && development.isSynthetic &&
                development.providerId == OnlineLyricsOrigin.SYNTHETIC_PROVIDER_ID -> Available(development)
            else -> Unavailable
        }
    }
}
