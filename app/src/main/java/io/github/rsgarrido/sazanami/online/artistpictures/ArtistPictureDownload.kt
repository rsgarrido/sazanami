package io.github.rsgarrido.sazanami.online.artistpictures

import io.github.rsgarrido.sazanami.online.OnlineFeature
import io.github.rsgarrido.sazanami.online.OnlineOperationScope
import io.github.rsgarrido.sazanami.online.OnlineStagedFile
import io.github.rsgarrido.sazanami.online.catalog.OnlineCatalogFailure
import io.github.rsgarrido.sazanami.online.catalog.OnlineCatalogResult
import io.github.rsgarrido.sazanami.online.wikimedia.WikimediaProvider
import kotlin.math.abs
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * A verified thumbnail in staging, awaiting import. The staged file belongs to the operation
 * that downloaded it until that operation completes; then it belongs to the caller, who must
 * import it (which releases it) or [release] it.
 */
class ArtistPictureDownload internal constructor(
    internal val staged: OnlineStagedFile,
    val image: ArtistPictureImageFacts,
    /** The option's provenance with its retrieval and the provider's transformations. */
    val provenance: ArtistPictureProvenance
) {
    val isAvailable: Boolean get() = staged.isAvailable

    fun release() = staged.release()

    override fun toString(): String = "ArtistPictureDownload($image)"
}

sealed class ArtistPictureDownloadResult {
    class Downloaded internal constructor(val download: ArtistPictureDownload) : ArtistPictureDownloadResult() {
        override fun toString(): String = "Downloaded($download)"
    }

    /** The provider answered, but not with an acceptable image. Nothing was kept. */
    class Rejected internal constructor(val problem: ArtistPictureImageProblem) : ArtistPictureDownloadResult() {
        override fun toString(): String = "Rejected($problem)"
    }

    /** The thumbnail no longer exists. */
    data object NotFound : ArtistPictureDownloadResult()

    class Failed internal constructor(val failure: OnlineCatalogFailure) : ArtistPictureDownloadResult() {
        override fun toString(): String = "Failed($failure)"
    }
}

/**
 * Downloads the chosen option's standard-width thumbnail into staging and verifies what arrived:
 * at most [WikimediaProvider.MAX_THUMBNAIL_BYTES], a JPEG, PNG or WebP image matching its declared
 * type, with safe dimensions that match the thumbnail the file description announced. Anything
 * else is released immediately and reported, never kept.
 */
internal object ArtistPictureDownloader {
    /** Rendered sizes may differ from the announced ones by rounding. */
    private const val DIMENSION_TOLERANCE = 1

    suspend fun download(
        source: OnlineArtistPictureSource,
        operation: OnlineOperationScope,
        option: ArtistPictureOption,
        nowEpochMillis: () -> Long = System::currentTimeMillis,
        ioDispatcher: CoroutineDispatcher = Dispatchers.IO
    ): ArtistPictureDownloadResult {
        require(operation.feature == OnlineFeature.ARTIST_PICTURES) { "Not an artist pictures operation" }
        require(option.provenance.sourceId == source.sourceId) { "Option from another source" }
        val staged = when (val result = source.downloadThumbnail(operation, option.thumbnail)) {
            is OnlineCatalogResult.Found -> result.value
            OnlineCatalogResult.NotFound -> return ArtistPictureDownloadResult.NotFound
            is OnlineCatalogResult.Failed -> return ArtistPictureDownloadResult.Failed(result.failure)
        }
        try {
            val inspection = withContext(ioDispatcher) {
                ArtistPictureImageInspector.inspect(staged.file, staged.mediaType, WikimediaProvider.MAX_THUMBNAIL_BYTES)
            }
            val facts = when (inspection) {
                is ArtistPictureImageInspection.Invalid -> {
                    staged.release()
                    return ArtistPictureDownloadResult.Rejected(inspection.problem)
                }
                is ArtistPictureImageInspection.Valid -> inspection.facts
            }
            val thumbnail = option.thumbnail
            if (abs(facts.width - thumbnail.width) > DIMENSION_TOLERANCE || abs(facts.height - thumbnail.height) > DIMENSION_TOLERANCE) {
                staged.release()
                return ArtistPictureDownloadResult.Rejected(ArtistPictureImageProblem.DIMENSIONS_MISMATCH)
            }
            operation.ensureAuthorized()
            val retrieval = ArtistPictureRetrieval(
                retrievedAtEpochMillis = nowEpochMillis(),
                providerId = WikimediaProvider.ID,
                requestedWidth = ArtistPictureDiscoverer.THUMBNAIL_WIDTH.pixels,
                image = facts
            )
            val provenance = option.provenance.retrieved(retrieval, providerTransformations(option.provenance.original, facts))
            return ArtistPictureDownloadResult.Downloaded(ArtistPictureDownload(staged, facts, provenance))
        } catch (failure: Throwable) {
            staged.release()
            throw failure
        }
    }

    internal fun providerTransformations(
        original: ArtistPictureOriginal,
        received: ArtistPictureImageFacts
    ): List<ArtistPictureTransformation> = buildList {
        val originalWidth = original.width
        val originalHeight = original.height
        // Unknown original dimensions count as scaled: a rendered thumbnail is assumed changed.
        if (originalWidth == null || originalHeight == null || received.width < originalWidth || received.height < originalHeight) {
            add(ArtistPictureTransformation.SCALED_BY_PROVIDER)
        }
        if (original.mediaType != received.format.mediaType) add(ArtistPictureTransformation.CONVERTED_BY_PROVIDER)
    }
}
