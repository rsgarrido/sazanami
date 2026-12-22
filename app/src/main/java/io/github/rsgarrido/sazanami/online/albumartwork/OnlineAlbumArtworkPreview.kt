package io.github.rsgarrido.sazanami.online.albumartwork

import io.github.rsgarrido.sazanami.online.OnlineAuthorizationTicket
import io.github.rsgarrido.sazanami.online.OnlineOperationScope
import io.github.rsgarrido.sazanami.online.catalog.OnlineCatalogFailures
import io.github.rsgarrido.sazanami.online.coverart.CoverArtDownload
import io.github.rsgarrido.sazanami.online.coverart.CoverArtDownloadResult
import io.github.rsgarrido.sazanami.online.coverart.CoverArtDownloader
import io.github.rsgarrido.sazanami.online.coverart.CoverArtSize
import io.github.rsgarrido.sazanami.online.images.OnlineImageFacts
import java.io.File
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers

/**
 * The verified bytes of one image, in temporary staging. It has exactly one owner, who must
 * [release] it: first the session that downloaded it, then whoever claims it from the session
 * (see `OnlineAlbumArtworkSearchController.claimPreview`) to use these same bytes without
 * downloading them again.
 *
 * Whoever owns it, the file is deleted when its authorization ends, when temporary online data is
 * cleared, or once it is too old, so an owner copies it before relying on it: check [isAvailable]
 * and compare what was copied with [image]'s hash.
 */
class OnlineAlbumArtworkPreview internal constructor(
    private val download: CoverArtDownload,
    /** What was chosen, with its release, types, comment and origin. */
    val candidate: OnlineAlbumArtworkCandidate,
    /** When its bytes were downloaded and verified, by the device's clock. */
    val acquiredAtEpochMillis: Long
) {
    val origin: OnlineAlbumArtworkOrigin get() = candidate.origin
    val requestedSize: CoverArtSize get() = download.requestedSize

    /** What actually arrived, read from the bytes. */
    val image: OnlineImageFacts get() = download.image
    val isAvailable: Boolean get() = download.isAvailable

    /** Local and temporary. Displaying it reads this file, never an online address. */
    internal val file: File get() = download.staged.file

    /** The authorization it was downloaded under. Whatever is done with it ends with this one. */
    internal val ticket: OnlineAuthorizationTicket get() = download.staged.ticket

    internal fun release() = download.release()

    override fun toString(): String = "OnlineAlbumArtworkPreview($requestedSize, $image, synthetic=${origin.isSynthetic})"
}

/** The only way to an image's bytes: one explicitly chosen candidate, one advertised size. */
internal object OnlineAlbumArtworkPreviews {
    /**
     * Downloads [candidate] at [size] and verifies it with the shared image checks, whichever
     * source it is from. Nothing else is tried if it fails: no other size, and never the original.
     */
    suspend fun acquire(
        source: OnlineAlbumArtworkSource,
        operation: OnlineOperationScope,
        candidate: OnlineAlbumArtworkCandidate,
        size: CoverArtSize,
        ioDispatcher: CoroutineDispatcher = Dispatchers.IO
    ): CoverArtDownloadResult {
        requireAlbumArtwork(operation)
        require(candidate.origin == source.origin) { "Candidate from another source" }
        if (size !in candidate.sizes) return CoverArtDownloadResult.Failed(OnlineCatalogFailures.invalidRequest().failure)
        return CoverArtDownloader.download(operation, candidate.image, size, ioDispatcher, source::stageImage)
    }
}
