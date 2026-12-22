package io.github.rsgarrido.sazanami.online.albumartworksearch

import io.github.rsgarrido.sazanami.data.AlbumArtworkIdentity
import io.github.rsgarrido.sazanami.online.albumartwork.OnlineAlbumArtworkCandidate
import io.github.rsgarrido.sazanami.online.albumartwork.OnlineAlbumArtworkDiscovery
import io.github.rsgarrido.sazanami.online.albumartwork.OnlineAlbumArtworkOrigin
import io.github.rsgarrido.sazanami.online.albumartwork.OnlineAlbumArtworkPreview
import io.github.rsgarrido.sazanami.online.catalog.OnlineCatalogFailure
import io.github.rsgarrido.sazanami.online.catalog.OnlineCatalogQueryProblem
import io.github.rsgarrido.sazanami.online.coverart.CoverArtSize
import io.github.rsgarrido.sazanami.online.images.OnlineImageProblem
import io.github.rsgarrido.sazanami.online.musicbrainz.MusicBrainzReleaseCandidate
import io.github.rsgarrido.sazanami.online.musicbrainz.MusicBrainzReleaseSearchQuery

/** The library album one session finds artwork for. Nothing about it is changed by the session. */
class OnlineAlbumArtworkSearchTarget internal constructor(
    val sessionId: Long,
    val album: AlbumArtworkIdentity,
    /**
     * The album's own title and artist as the starting text, which the user may edit. Text that
     * only stands for missing metadata is left out.
     */
    val suggested: MusicBrainzReleaseSearchQuery
) {
    override fun toString(): String = "OnlineAlbumArtworkSearchTarget($sessionId)"
}

/** The release search: text-only editions, never selected or looked up automatically. */
sealed class OnlineReleaseSearchStatus {
    /** Nothing sent yet. */
    data object Idle : OnlineReleaseSearchStatus()

    data object Searching : OnlineReleaseSearchStatus()

    class Results internal constructor(
        /** At least one, each an individual release. A single one still needs to be selected. */
        val candidates: List<MusicBrainzReleaseCandidate>,
        /** How many releases match in total, when stated; more than are listed if the search is broad. */
        val totalCount: Int?,
        /** More records arrived than are accepted. */
        val truncated: Boolean,
        /** Records that were malformed or duplicated and left out. */
        val skippedRecords: Int
    ) : OnlineReleaseSearchStatus() {
        override fun toString(): String = "Results(${candidates.size})"
    }

    /** No broader search follows by itself. */
    class NoResults internal constructor(val skippedRecords: Int) : OnlineReleaseSearchStatus()

    data object Cancelled : OnlineReleaseSearchStatus()

    /** Refused locally; nothing was sent. */
    class InvalidQuery internal constructor(val problem: OnlineCatalogQueryProblem) : OnlineReleaseSearchStatus()

    data object NotAuthorized : OnlineReleaseSearchStatus()

    /** [failure] is null when something unexpected went wrong locally. */
    class Failed internal constructor(val failure: OnlineCatalogFailure?) : OnlineReleaseSearchStatus()
}

/** The artwork of the one release the user selected. */
sealed class OnlineReleaseArtworkStatus {
    data object None : OnlineReleaseArtworkStatus()

    data object Loading : OnlineReleaseArtworkStatus()

    class Found internal constructor(val discovery: OnlineAlbumArtworkDiscovery.Found) : OnlineReleaseArtworkStatus()

    class Unavailable internal constructor(val discovery: OnlineAlbumArtworkDiscovery.Unavailable) : OnlineReleaseArtworkStatus()

    data object Cancelled : OnlineReleaseArtworkStatus()

    data object NotAuthorized : OnlineReleaseArtworkStatus()

    /** [failure] is null when something unexpected went wrong locally. */
    class Failed internal constructor(val failure: OnlineCatalogFailure?) : OnlineReleaseArtworkStatus()
}

sealed class OnlineAlbumArtworkPreviewStatus {
    data object Loading : OnlineAlbumArtworkPreviewStatus()

    /** Verified and held by the session, which releases it unless it is claimed. */
    class Ready internal constructor(val preview: OnlineAlbumArtworkPreview) : OnlineAlbumArtworkPreviewStatus()

    /** Handed over with `claimPreview`; the session no longer owns or releases it. */
    data object Claimed : OnlineAlbumArtworkPreviewStatus()

    /** What arrived is not an acceptable image. Nothing was kept. */
    class Rejected internal constructor(val problem: OnlineImageProblem) : OnlineAlbumArtworkPreviewStatus()

    /** The image is listed but no longer exists. */
    data object NotFound : OnlineAlbumArtworkPreviewStatus()

    /** The temporary file is gone: held for too long, or removed by the system. */
    data object Expired : OnlineAlbumArtworkPreviewStatus()

    data object Cancelled : OnlineAlbumArtworkPreviewStatus()

    data object NotAuthorized : OnlineAlbumArtworkPreviewStatus()

    /** [failure] is null when something unexpected went wrong locally. */
    class Failed internal constructor(val failure: OnlineCatalogFailure?) : OnlineAlbumArtworkPreviewStatus()
}

/** The one image the user explicitly chose, at the one size that was requested for it. */
class OnlineAlbumArtworkSelection internal constructor(
    val candidate: OnlineAlbumArtworkCandidate,
    val size: CoverArtSize,
    val preview: OnlineAlbumArtworkPreviewStatus
) {
    internal fun with(preview: OnlineAlbumArtworkPreviewStatus) = OnlineAlbumArtworkSelection(candidate, size, preview)

    override fun toString(): String = "OnlineAlbumArtworkSelection($size, ${preview::class.java.simpleName})"
}

/** Everything one session shows. Each new session starts empty again. */
data class OnlineAlbumArtworkSearchState(
    /** Where all of the session's results come from, including whether they are synthetic. */
    val origin: OnlineAlbumArtworkOrigin,
    val target: OnlineAlbumArtworkSearchTarget? = null,
    val search: OnlineReleaseSearchStatus = OnlineReleaseSearchStatus.Idle,
    /** The edition the user selected from [search]'s results; never chosen automatically. */
    val selectedRelease: MusicBrainzReleaseCandidate? = null,
    val artwork: OnlineReleaseArtworkStatus = OnlineReleaseArtworkStatus.None,
    /** The image the user selected from [artwork]; never chosen automatically. */
    val selection: OnlineAlbumArtworkSelection? = null
)
