package io.github.rsgarrido.sazanami.online.coverart

import io.github.rsgarrido.sazanami.online.OnlineOperationScope
import io.github.rsgarrido.sazanami.online.OnlineStagedFile
import io.github.rsgarrido.sazanami.online.catalog.OnlineCatalogFailure
import io.github.rsgarrido.sazanami.online.catalog.OnlineCatalogResult
import io.github.rsgarrido.sazanami.online.images.OnlineImageFacts
import io.github.rsgarrido.sazanami.online.images.OnlineImageInspection
import io.github.rsgarrido.sazanami.online.images.OnlineImageInspector
import io.github.rsgarrido.sazanami.online.images.OnlineImageProblem
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * A verified image in staging. The staged file belongs to the operation that downloaded it until
 * that operation completes; then it belongs to the caller, who must [release] it.
 */
class CoverArtDownload internal constructor(
    internal val staged: OnlineStagedFile,
    /** The listed image this is a rendering of. */
    val source: CoverArtImage,
    val requestedSize: CoverArtSize,
    /** What actually arrived. */
    val image: OnlineImageFacts
) {
    val isAvailable: Boolean get() = staged.isAvailable

    fun release() = staged.release()

    override fun toString(): String = "CoverArtDownload($requestedSize, $image)"
}

sealed class CoverArtDownloadResult {
    class Downloaded internal constructor(val download: CoverArtDownload) : CoverArtDownloadResult() {
        override fun toString(): String = "Downloaded($download)"
    }

    /** The archive answered, but not with an acceptable image. Nothing was kept. */
    class Rejected internal constructor(val problem: OnlineImageProblem) : CoverArtDownloadResult() {
        override fun toString(): String = "Rejected($problem)"
    }

    /** The image no longer exists. */
    data object NotFound : CoverArtDownloadResult()

    class Failed internal constructor(val failure: OnlineCatalogFailure) : CoverArtDownloadResult() {
        override fun toString(): String = "Failed($failure)"
    }
}

/**
 * Downloads one listed image into staging and verifies its bytes with [OnlineImageInspector].
 * Anything unacceptable is deleted immediately and reported. Nothing is decoded, imported or
 * assigned here.
 *
 * `stageImage` is where the bytes come from: the archive, unless a debug build's synthetic source
 * stages its own. Whatever it is, what it staged passes the same verification.
 */
internal object CoverArtDownloader {
    suspend fun download(
        operation: OnlineOperationScope,
        image: CoverArtImage,
        size: CoverArtSize,
        ioDispatcher: CoroutineDispatcher = Dispatchers.IO,
        stageImage: suspend (OnlineOperationScope, CoverArtImage, CoverArtSize) -> OnlineCatalogResult<OnlineStagedFile> =
            CoverArtArchiveClient::stageImage
    ): CoverArtDownloadResult {
        val staged = when (val result = stageImage(operation, image, size)) {
            is OnlineCatalogResult.Found -> result.value
            OnlineCatalogResult.NotFound -> return CoverArtDownloadResult.NotFound
            is OnlineCatalogResult.Failed -> return CoverArtDownloadResult.Failed(result.failure)
        }
        try {
            val inspection = withContext(ioDispatcher) {
                OnlineImageInspector.inspect(staged.file, staged.mediaType, CoverArtArchiveProvider.MAX_IMAGE_BYTES)
            }
            return when (inspection) {
                is OnlineImageInspection.Invalid -> {
                    staged.release()
                    CoverArtDownloadResult.Rejected(inspection.problem)
                }
                is OnlineImageInspection.Valid -> {
                    operation.ensureAuthorized()
                    CoverArtDownloadResult.Downloaded(CoverArtDownload(staged, image, size, inspection.facts))
                }
            }
        } catch (failure: Throwable) {
            staged.release()
            throw failure
        }
    }
}
