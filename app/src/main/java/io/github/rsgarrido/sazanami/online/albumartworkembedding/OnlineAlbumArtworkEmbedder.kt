package io.github.rsgarrido.sazanami.online.albumartworkembedding

import io.github.rsgarrido.sazanami.BuildConfig
import io.github.rsgarrido.sazanami.artworkembedding.AlbumArtworkEmbedder
import io.github.rsgarrido.sazanami.artworkembedding.AlbumArtworkEmbeddingAcknowledgement
import io.github.rsgarrido.sazanami.artworkembedding.AlbumArtworkEmbeddingClaim
import io.github.rsgarrido.sazanami.artworkembedding.AlbumArtworkEmbeddingOutcome
import io.github.rsgarrido.sazanami.artworkembedding.AlbumArtworkEmbeddingProblem
import io.github.rsgarrido.sazanami.artworkembedding.AlbumArtworkEmbeddingReview
import io.github.rsgarrido.sazanami.artworkembedding.AlbumArtworkEmbeddingReviewOutcome
import io.github.rsgarrido.sazanami.artworkembedding.AlbumArtworkEmbeddingRun
import io.github.rsgarrido.sazanami.artworkembedding.AlbumArtworkEmbeddingSource
import io.github.rsgarrido.sazanami.artworkembedding.AlbumArtworkFileChanges
import io.github.rsgarrido.sazanami.data.AlbumArtworkSide
import io.github.rsgarrido.sazanami.data.AlbumArtworkTracks
import io.github.rsgarrido.sazanami.data.FrontArtworkFiles
import io.github.rsgarrido.sazanami.data.FrontArtworkImageData
import io.github.rsgarrido.sazanami.online.OnlineFeature
import io.github.rsgarrido.sazanami.online.OnlineOperationManager
import io.github.rsgarrido.sazanami.online.OnlineOperationResult
import io.github.rsgarrido.sazanami.online.OnlineTemporaryDataHolder
import io.github.rsgarrido.sazanami.online.albumartwork.OnlineAlbumArtworkFeatureAvailability
import io.github.rsgarrido.sazanami.online.albumartwork.OnlineAlbumArtworkOrigin
import io.github.rsgarrido.sazanami.online.albumartwork.OnlineAlbumArtworkPreview
import io.github.rsgarrido.sazanami.online.albumartwork.origin
import io.github.rsgarrido.sazanami.online.albumartworkassignment.isReportedAs
import io.github.rsgarrido.sazanami.online.albumartworksearch.OnlineAlbumArtworkSearchController
import io.github.rsgarrido.sazanami.online.images.OnlineImageFormat
import io.github.rsgarrido.sazanami.online.images.OnlineImageInspection
import io.github.rsgarrido.sazanami.online.images.OnlineImageInspector
import java.io.IOException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job

/**
 * Embeds the verified preview an online album artwork session holds as the front or back cover of
 * the music files of the session's album. Reviewing, writing and reporting are the shared
 * [AlbumArtworkEmbedder]'s; what is added here is what an online image needs:
 *
 * - Only a preview the session holds, from the source this build offers, can be reviewed. Nothing
 *   is ever requested or downloaded.
 * - The files are changed inside an album artwork operation, so that a revocation ends it.
 * - The preview is claimed from the session. Its bytes are read once and checked against what was
 *   verified; exactly those bytes are embedded. The staged file is released before any music file
 *   is touched.
 */
internal class OnlineAlbumArtworkEmbedder(
    private val manager: OnlineOperationManager,
    private val session: OnlineAlbumArtworkSearchController,
    availability: OnlineAlbumArtworkFeatureAvailability,
    files: FrontArtworkFiles,
    /** The current library album with an owner key; called off the main thread, quick while unchanged. */
    tracks: (String) -> AlbumArtworkTracks?,
    /** Brings the library in line with changed files. True once it has; must not depend on the interface. */
    afterWrites: suspend (AlbumArtworkFileChanges) -> Boolean,
    scope: CoroutineScope,
    /** Made-up artwork may become part of music files in debug builds only. */
    allowsSynthetic: Boolean = BuildConfig.DEBUG,
    ioDispatcher: CoroutineDispatcher = Dispatchers.IO
) {
    /** The only source whose images may be embedded in this build; null when there is none. */
    private val origin: OnlineAlbumArtworkOrigin? =
        availability.sourceOrNull?.origin?.takeIf { allowsSynthetic || !it.isSynthetic }
    private val embedder = AlbumArtworkEmbedder(files, tracks, afterWrites, scope, ioDispatcher)

    private val holder = object : OnlineTemporaryDataHolder {
        override fun hasTemporaryData(): Boolean = embedder.holdsImage()

        override fun clearTemporaryData(): Unit = cancel()

        // The manager itself cancels a running operation whose authorization ended.
        override fun pruneTemporaryData(): Unit = embedder.prune()
    }

    private val registration = manager.registerTemporaryDataHolder(holder)

    init {
        scope.coroutineContext[Job]?.invokeOnCompletion { registration.dispose() }
    }

    /**
     * Prepares embedding [preview], which the session must be holding, as the cover for [side] in
     * the files of the album the session is for. Supersedes any earlier review. Reads local files only.
     */
    suspend fun review(
        preview: OnlineAlbumArtworkPreview,
        side: AlbumArtworkSide
    ): AlbumArtworkEmbeddingReviewOutcome {
        val request = embedder.beginReview() ?: return notReviewed(AlbumArtworkEmbeddingProblem.IN_PROGRESS)
        if (origin == null || preview.origin != origin) {
            return notReviewed(AlbumArtworkEmbeddingProblem.SOURCE_NOT_AVAILABLE)
        }
        val chosenFor = session.albumOf(preview) ?: return notReviewed(
            if (manager.ticketIsValid(preview.ticket)) AlbumArtworkEmbeddingProblem.PREVIEW_UNAVAILABLE
            else AlbumArtworkEmbeddingProblem.NOT_AUTHORIZED
        )
        if (preview.image.format !in EMBEDDABLE) return notReviewed(AlbumArtworkEmbeddingProblem.IMAGE_FORMAT_UNSUPPORTED)
        return embedder.review(request, OnlineAlbumArtworkPreviewSource(preview, session, manager), chosenFor, side)
    }

    /** See [AlbumArtworkEmbedder.confirm]. */
    fun confirm(
        review: AlbumArtworkEmbeddingReview,
        chosen: Set<String>,
        acknowledged: Set<AlbumArtworkEmbeddingAcknowledgement> = emptySet(),
        onProgress: (Int) -> Unit = {}
    ): Deferred<AlbumArtworkEmbeddingOutcome> = embedder.confirm(review, chosen, acknowledged, onProgress)

    /** Declines [review]. The session keeps its preview. */
    fun dismiss(review: AlbumArtworkEmbeddingReview): Unit = embedder.dismiss(review)

    /** Drops any review and stops before the next file. The outcome is reported once the current one has settled. */
    fun cancel(): Unit = embedder.cancel()

    private fun notReviewed(problem: AlbumArtworkEmbeddingProblem) =
        AlbumArtworkEmbeddingReviewOutcome.NotReviewed(problem)

    internal companion object {
        /** What every supported container holds as is. Never extended by converting an image. */
        val EMBEDDABLE = setOf(OnlineImageFormat.JPEG, OnlineImageFormat.PNG)
    }
}

/** The verified preview a session holds, usable for as long as the authorization it was obtained under. */
internal class OnlineAlbumArtworkPreviewSource(
    val preview: OnlineAlbumArtworkPreview,
    private val session: OnlineAlbumArtworkSearchController,
    private val manager: OnlineOperationManager
) : AlbumArtworkEmbeddingSource {
    override val mediaType: String get() = preview.image.format.mediaType
    override val width: Int get() = preview.image.width
    override val height: Int get() = preview.image.height
    override val isSynthetic: Boolean get() = preview.origin.isSynthetic
    override val isAuthorized: Boolean get() = manager.ticketIsValid(preview.ticket)
    override val isAvailable: Boolean get() = preview.isAvailable

    override fun isReportedAs(side: AlbumArtworkSide): Boolean = preview.candidate.isReportedAs(side)

    override fun start(owner: Job?, work: suspend (isAuthorized: () -> Boolean) -> Unit): AlbumArtworkEmbeddingRun {
        val operation = manager.start(OnlineFeature.ALBUM_ARTWORK, owner = owner) {
            val running = this
            work { running.isAuthorized }
        }
        return object : AlbumArtworkEmbeddingRun {
            override fun cancel(): Unit = operation.cancel()

            override suspend fun await(): AlbumArtworkEmbeddingProblem? = when (operation.await()) {
                is OnlineOperationResult.Completed -> null
                OnlineOperationResult.NotAuthorized -> AlbumArtworkEmbeddingProblem.NOT_AUTHORIZED
                OnlineOperationResult.Cancelled -> AlbumArtworkEmbeddingProblem.CANCELLED
                is OnlineOperationResult.Failed -> AlbumArtworkEmbeddingProblem.FAILED
            }
        }
    }

    /** Once claimed the preview is used up, whatever is found, and its file released at once. */
    override fun claim(): AlbumArtworkEmbeddingClaim {
        if (!session.claimPreview(preview)) return refused(AlbumArtworkEmbeddingProblem.PREVIEW_UNAVAILABLE)
        try {
            val bytes = try {
                if (preview.file.length() != preview.image.sizeBytes) {
                    return refused(
                        if (preview.file.isFile) AlbumArtworkEmbeddingProblem.PREVIEW_ALTERED
                        else AlbumArtworkEmbeddingProblem.PREVIEW_UNAVAILABLE
                    )
                }
                preview.file.readBytes()
            } catch (_: IOException) {
                return refused(AlbumArtworkEmbeddingProblem.PREVIEW_UNAVAILABLE)
            }
            // Asked of the very bytes that are embedded, not of the file they came from.
            val found = OnlineImageInspector.inspect(bytes, preview.image.format.mediaType, preview.image.sizeBytes)
            val facts = (found as? OnlineImageInspection.Valid)?.facts
            if (facts == null || facts.sha256 != preview.image.sha256) return refused(AlbumArtworkEmbeddingProblem.PREVIEW_ALTERED)
            if (facts.format !in OnlineAlbumArtworkEmbedder.EMBEDDABLE) {
                return refused(AlbumArtworkEmbeddingProblem.IMAGE_FORMAT_UNSUPPORTED)
            }
            return AlbumArtworkEmbeddingClaim.Claimed(
                FrontArtworkImageData(bytes, facts.format.mediaType, facts.width, facts.height)
            )
        } finally {
            preview.release()
        }
    }

    private fun refused(problem: AlbumArtworkEmbeddingProblem) = AlbumArtworkEmbeddingClaim.Refused(problem)
}
