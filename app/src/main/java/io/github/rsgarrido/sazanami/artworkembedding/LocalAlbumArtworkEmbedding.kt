package io.github.rsgarrido.sazanami.artworkembedding

import android.content.Context
import android.net.Uri
import io.github.rsgarrido.sazanami.data.AlbumArtworkIdentity
import io.github.rsgarrido.sazanami.data.AlbumArtworkSide
import io.github.rsgarrido.sazanami.data.AlbumArtworkTracks
import io.github.rsgarrido.sazanami.data.FrontArtworkFiles
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** The image the user chose. */
internal sealed interface LocalAlbumArtworkImageStatus {
    data object Loading : LocalAlbumArtworkImageStatus
    class Ready(val image: LocalAlbumArtworkImage) : LocalAlbumArtworkImageStatus

    /** It cannot be embedded, and no music file was touched. */
    data class Refused(val problem: LocalAlbumArtworkImageProblem) : LocalAlbumArtworkImageStatus
}

/** Everything the interface shows while an image from the device is embedded in an album's files. */
internal data class LocalAlbumArtworkEmbeddingState(
    val album: AlbumArtworkIdentity,
    val side: AlbumArtworkSide,
    val image: LocalAlbumArtworkImageStatus = LocalAlbumArtworkImageStatus.Loading,
    val embed: AlbumArtworkEmbedStatus = AlbumArtworkEmbedStatus.Idle
) {
    /** Music files are being changed, which can be stopped but not left. */
    val isEmbedding: Boolean get() = embed is AlbumArtworkEmbedStatus.Embedding

    /** The same image can be reviewed again, against the album as it is now. */
    val canReviewAgain: Boolean
        get() = image is LocalAlbumArtworkImageStatus.Ready && embed is AlbumArtworkEmbedStatus.NotEmbedded
}

/**
 * Embedding an image from the user's device in the music files of one album, as the user goes
 * through it. Owned by the music ViewModel, in every build: it needs no online feature, consent or
 * connection. Reviewing the files, writing them and reporting on them is the shared
 * [AlbumArtworkEmbedder]'s, as for online images; this only keeps the steps in order:
 *
 * - [open] reads and verifies the image and shows what embedding it would change. Choosing an image
 *   never changes a music file.
 * - A decision belongs to one review: [confirm] ends in a request for access to exactly the chosen
 *   files, and only [onFileAccess] starts writing.
 * - Artwork saved in the app is neither read nor changed, and keeps its precedence.
 * - The image is held in memory only until [close]. While files are being changed the interface can
 *   only [stop]; the results then stay until they are closed.
 *
 * The embedder is never called while [lock] is held.
 */
internal class LocalAlbumArtworkEmbedding(
    private val embedder: AlbumArtworkEmbedder,
    private val images: LocalAlbumArtworkImages,
    private val scope: CoroutineScope,
    private val ioDispatcher: CoroutineDispatcher = Dispatchers.IO
) {
    private val lock = Any()
    private val _state = MutableStateFlow<LocalAlbumArtworkEmbeddingState?>(null)

    /** Null while nothing is open. Changed only while [lock] is held. */
    val state: StateFlow<LocalAlbumArtworkEmbeddingState?> = _state.asStateFlow()

    /** Identifies the current image, review or embedding: an answer to an earlier one is dropped. Guarded by [lock]. */
    private var decision = 0L

    /**
     * Starts with the image at [source] as the cover for [side] of [album]. False while files are
     * still being changed for an earlier one.
     */
    fun open(album: AlbumArtworkIdentity, side: AlbumArtworkSide, source: Uri): Boolean {
        val current = synchronized(lock) {
            if (_state.value?.isEmbedding == true) return false
            _state.value = LocalAlbumArtworkEmbeddingState(album, side)
            ++decision
        }
        embedder.cancel()
        scope.launch {
            val loaded = withContext(ioDispatcher) { images.load(source) }
            synchronized(lock) {
                if (current != decision) return@launch
                _state.value = LocalAlbumArtworkEmbeddingState(
                    album, side,
                    image = when (loaded) {
                        is LocalAlbumArtworkImageLoad.Loaded -> LocalAlbumArtworkImageStatus.Ready(loaded.image)
                        is LocalAlbumArtworkImageLoad.Refused -> LocalAlbumArtworkImageStatus.Refused(loaded.problem)
                    }
                )
            }
            review()
        }
        return true
    }

    /** Reads which of the album's files could take the image, then asks for the decision. */
    fun review() {
        val (opened, image, current) = synchronized(lock) {
            val opened = _state.value ?: return
            val ready = opened.image as? LocalAlbumArtworkImageStatus.Ready ?: return
            if (opened.embed !is AlbumArtworkEmbedStatus.Idle && !opened.canReviewAgain) return
            _state.value = opened.copy(embed = AlbumArtworkEmbedStatus.Reviewing)
            Triple(opened, ready.image, ++decision)
        }
        // Asked for here, so that reviews supersede each other in the order they were asked for.
        val request = embedder.beginReview()
        scope.launch {
            val outcome = if (request == null) {
                AlbumArtworkEmbeddingReviewOutcome.NotReviewed(AlbumArtworkEmbeddingProblem.IN_PROGRESS)
            } else {
                embedder.review(request, LocalImageSource(image), opened.album, opened.side)
            }
            val answered = synchronized(lock) {
                (current == decision).also { if (it) publishLocked(AlbumArtworkEmbedStatus.of(outcome)) }
            }
            if (!answered) (outcome as? AlbumArtworkEmbeddingReviewOutcome.Ready)?.let { embedder.dismiss(it.review) }
        }
    }

    /** Sets which tracks of [review] are chosen; see [AlbumArtworkEmbedStatus.Confirming.choosing]. */
    fun chooseTracks(review: AlbumArtworkEmbeddingReview, chosen: Set<String>): Unit = synchronized(lock) {
        confirmingLocked(review)?.let { publishLocked(it.choosing(chosen)) }
    }

    /** Records that the user [accepted] (or no longer accepts) [acknowledgement] for [review]. */
    fun acknowledge(
        review: AlbumArtworkEmbeddingReview,
        acknowledgement: AlbumArtworkEmbeddingAcknowledgement,
        accepted: Boolean
    ): Unit = synchronized(lock) {
        confirmingLocked(review)?.let { publishLocked(it.accepting(acknowledgement, accepted)) }
    }

    /**
     * The user's decision to change the chosen files of [review], once, if it is the one on
     * screen and everything it requires was accepted. Nothing is written yet: the caller makes
     * sure the app may write the returned files and answers with [onFileAccess]. Null if ignored.
     */
    fun confirm(review: AlbumArtworkEmbeddingReview): AlbumArtworkFileAccess? = synchronized(lock) {
        val confirming = confirmingLocked(review)?.takeIf { it.canConfirm } ?: return@synchronized null
        val awaiting = confirming.awaitingAccess(++decision)
        publishLocked(awaiting)
        awaiting.access
    }

    /** Whether access to the files of the request [id] was [granted]. Any other request's answer is ignored. */
    fun onFileAccess(id: Long, granted: Boolean) {
        val confirmed = synchronized(lock) {
            val waiting = (_state.value?.embed as? AlbumArtworkEmbedStatus.AwaitingAccess)?.takeIf { it.access.id == id } ?: return
            publishLocked(
                if (granted) AlbumArtworkEmbedStatus.Embedding(done = 0, total = waiting.confirmed.chosen.size)
                else AlbumArtworkEmbedStatus.NotEmbedded(AlbumArtworkEmbeddingProblem.ACCESS_DENIED)
            )
            waiting.confirmed
        }
        if (!granted) {
            embedder.dismiss(confirmed.review)
            return
        }
        val embedding = embedder.confirm(confirmed.review, confirmed.chosen, confirmed.accepted) { done ->
            synchronized(lock) {
                val running = _state.value?.embed as? AlbumArtworkEmbedStatus.Embedding
                if (id == decision && running != null) publishLocked(running.copy(done = done))
            }
        }
        scope.launch {
            val outcome = embedding.await()
            synchronized(lock) { if (id == decision) publishLocked(AlbumArtworkEmbedStatus.of(outcome, confirmed)) }
        }
    }

    /** Stops before the next file. The one being written is settled, and the results are then shown. */
    fun stop() {
        synchronized(lock) {
            val running = _state.value?.embed as? AlbumArtworkEmbedStatus.Embedding ?: return
            publishLocked(running.copy(stopping = true))
        }
        embedder.cancel()
    }

    /** Declines, or has seen the results: drops the image. Ignored while files are being changed. */
    fun close() {
        synchronized(lock) {
            if (_state.value?.isEmbedding == true) return
            decision++
            _state.value = null
        }
        embedder.cancel()
    }

    private fun confirmingLocked(review: AlbumArtworkEmbeddingReview): AlbumArtworkEmbedStatus.Confirming? =
        (_state.value?.embed as? AlbumArtworkEmbedStatus.Confirming)?.takeIf { it.review === review }

    private fun publishLocked(embed: AlbumArtworkEmbedStatus) {
        _state.value = _state.value?.copy(embed = embed)
    }

    companion object {
        /** [tracks], [files] and [afterWrites] are the same as for online images; see [AlbumArtworkEmbedder]. */
        fun forApplication(
            context: Context,
            scope: CoroutineScope,
            tracks: (String) -> AlbumArtworkTracks?,
            files: FrontArtworkFiles,
            afterWrites: suspend (AlbumArtworkFileChanges) -> Boolean
        ) = LocalAlbumArtworkEmbedding(
            // Same owner (the ViewModel's job), off the main thread.
            embedder = AlbumArtworkEmbedder(files, tracks, afterWrites, CoroutineScope(scope.coroutineContext + Dispatchers.Default)),
            images = LocalAlbumArtworkImages.forApplication(context),
            scope = scope
        )
    }
}

/** The user's own image, chosen by them for its side. No one can withdraw it, and nobody else uses it. */
private class LocalImageSource(private val image: LocalAlbumArtworkImage) : AlbumArtworkEmbeddingSource {
    override val mediaType: String get() = image.mediaType
    override val width: Int get() = image.width
    override val height: Int get() = image.height
    override val isSynthetic: Boolean get() = false
    override val isAuthorized: Boolean get() = true
    override val isAvailable: Boolean get() = true

    override fun isReportedAs(side: AlbumArtworkSide): Boolean = true

    override fun start(owner: Job?, work: suspend (isAuthorized: () -> Boolean) -> Unit): AlbumArtworkEmbeddingRun = LocalRun(work)

    override fun claim(): AlbumArtworkEmbeddingClaim = AlbumArtworkEmbeddingClaim.Claimed(image.artwork())
}

/**
 * Runs apart from the owner's job, so that a file being written when the owner ends is still
 * settled and accounted for. The embedder ends the work before its next file then.
 */
private class LocalRun(work: suspend (isAuthorized: () -> Boolean) -> Unit) : AlbumArtworkEmbeddingRun {
    /** Stands if the work is cancelled, even before it began. */
    @Volatile private var problem: AlbumArtworkEmbeddingProblem? = AlbumArtworkEmbeddingProblem.CANCELLED

    private val job = CoroutineScope(Dispatchers.Default).launch {
        problem = try {
            work { true }
            null
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Throwable) {
            AlbumArtworkEmbeddingProblem.FAILED
        }
    }

    override fun cancel(): Unit = job.cancel()

    override suspend fun await(): AlbumArtworkEmbeddingProblem? {
        job.join()
        return problem
    }
}
