package io.github.rsgarrido.sazanami.ui.tageditor

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import io.github.rsgarrido.sazanami.data.BatchArtworkReference
import io.github.rsgarrido.sazanami.data.BatchArtworkValue
import io.github.rsgarrido.sazanami.data.BatchEditIntent
import io.github.rsgarrido.sazanami.data.BatchMetadataEditorState
import io.github.rsgarrido.sazanami.data.BatchMetadataField
import io.github.rsgarrido.sazanami.data.BatchMetadataPlan
import io.github.rsgarrido.sazanami.data.BatchMetadataTargetId
import io.github.rsgarrido.sazanami.data.EmbeddedLyricsFileDigests
import io.github.rsgarrido.sazanami.data.OwnAudioFileWrite
import io.github.rsgarrido.sazanami.data.ReviewedSongTags
import io.github.rsgarrido.sazanami.data.Song
import io.github.rsgarrido.sazanami.data.deriveReviewedBatchMetadataEditorState
import io.github.rsgarrido.sazanami.data.displayText
import io.github.rsgarrido.sazanami.data.followingOwnWrites
import io.github.rsgarrido.sazanami.data.membershipKey
import io.github.rsgarrido.sazanami.data.withChangesOf
import java.security.MessageDigest
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * Owns the album and batch metadata editor, and choosing the tracks for it, for as long as the
 * ViewModel lives; applying its plan belongs to the batch operation. Used on the main thread only.
 *
 * Every track is bound to the file its values were read from. That changes only when the tracks are
 * read again because the user asked for it, or for a file this editor's own back cover embedding
 * verifiably wrote ([followOwnWrites]).
 */
internal class BatchMetadataEditorController(
    private val scope: CoroutineScope,
    /** Blocking. */
    private val read: (Song) -> ReviewedSongTags,
    /** Whether an image chosen in an earlier process can still be read. */
    private val canReadArtwork: (String) -> Boolean = { false },
    private val ioDispatcher: CoroutineDispatcher = Dispatchers.IO
) {
    /** Tracks are being chosen for the editor. */
    var isSelecting by mutableStateOf(false)
        private set

    /** [Song.membershipKey] of each chosen track. */
    var selectedKeys by mutableStateOf<Set<String>>(emptySet())
        private set

    /** The chosen tracks are being read. */
    var isPreparing by mutableStateOf(false)
        private set
    var hasPreparationFailed by mutableStateOf(false)
        private set

    var editor by mutableStateOf<BatchMetadataEditorState?>(null)
        private set
    var context by mutableStateOf<BatchMetadataEditorContext>(BatchMetadataEditorContext.SongSelection)
        private set

    /** Files changed while the app was not running: nothing is applied until they were read again and reviewed. */
    var needsReview by mutableStateOf(false)
        private set

    /** An image had been chosen and access to it is gone: it has to be chosen again. */
    var isArtworkChoiceLost by mutableStateOf(false)
        private set

    /** The tracks an image can be chosen for right now, if any. */
    val artworkOwner: String?
        get() = editor?.takeIf { !isPreparing }?.targets?.map { it.id.referenceKey }?.hashCode()?.toString()

    private var songs: List<Song> = emptyList()
    private var preparing: Job? = null
    private var wasUsed = false

    fun startSelecting() {
        if (isPreparing) return
        selectedKeys = emptySet()
        isSelecting = true
    }

    fun select(keys: Set<String>) {
        if (!isPreparing) selectedKeys = keys
    }

    fun stopSelecting() {
        if (isPreparing) return
        isSelecting = false
        selectedKeys = emptySet()
    }

    /**
     * Reads [songs] and opens the editor for them, with the [changes] of an earlier plan if they are
     * to be reviewed again. False if there is nothing to open or tracks are already being read.
     * [onOpened] runs when the editor opens.
     */
    fun prepare(
        songs: List<Song>,
        context: BatchMetadataEditorContext,
        changes: BatchMetadataPlan? = null,
        onOpened: () -> Unit = {}
    ): Boolean = open(songs, context, { onOpened() }) { read -> if (changes == null) read else read.withChangesOf(changes) }

    private fun open(
        songs: List<Song>,
        context: BatchMetadataEditorContext,
        onOpened: (BatchMetadataEditorState) -> Unit,
        enter: (BatchMetadataEditorState) -> BatchMetadataEditorState
    ): Boolean {
        if (isPreparing) return false
        wasUsed = true
        if (songs.isEmpty()) {
            hasPreparationFailed = true
            return false
        }
        isPreparing = true
        preparing = scope.launch {
            val prepared = try {
                enter(withContext(ioDispatcher) { deriveReviewedBatchMetadataEditorState(songs, read) })
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                isPreparing = false
                hasPreparationFailed = true
                return@launch
            }
            this@BatchMetadataEditorController.songs = songs
            this@BatchMetadataEditorController.context = context
            needsReview = false
            isArtworkChoiceLost = false
            editor = prepared
            isPreparing = false
            onOpened(prepared)
            stopSelecting()
        }
        return true
    }

    fun onPreparationFailureShown() {
        hasPreparationFailed = false
    }

    /** Takes over the changes entered in [changed]; which files they are for is never the screen's to say. */
    fun update(changed: BatchMetadataEditorState) {
        editor = editor?.copy(fields = changed.fields, artwork = changed.artwork)
    }

    fun chooseArtwork(reference: BatchArtworkReference) {
        editor = editor?.replaceArtwork(reference)
        isArtworkChoiceLost = false
    }

    /** What an embedding started from this editor wrote; see [followingOwnWrites]. */
    fun followOwnWrites(writes: List<OwnAudioFileWrite>) {
        editor = editor?.followingOwnWrites(writes)
    }

    /** Reads the open editor's tracks again as the user asked for, keeping the entered changes for review. */
    fun reload() {
        if (editor == null) return
        // With the changes as they are by then: they can still be entered while the files are read.
        open(songs, context, onOpened = {}) { read -> editor?.let { read.withChangesOf(it.plan()) } ?: read }
    }

    /** Closes the editor; tracks that are being read for it are not opened any more. */
    fun close() {
        preparing?.cancel()
        isPreparing = false
        editor = null
        context = BatchMetadataEditorContext.SongSelection
        songs = emptyList()
        needsReview = false
        isArtworkChoiceLost = false
    }

    /** What to keep in case the process ends, or null; the caller leaves out a plan that is being applied. */
    fun saved(): SavedBatchDraft? {
        val plan = editor?.plan()?.takeIf { it.changeCount > 0 } ?: return null
        val album = context as? BatchMetadataEditorContext.Album
        val artwork = plan.artworkChange?.intent
        val chosen = if (artwork is BatchEditIntent.Set) artwork.value as? BatchArtworkValue.Present else null
        return SavedBatchDraft(
            songKeys = plan.selectedTargets.map { it.referenceKey },
            baselines = baselinesDigest(plan.selectedTargets),
            album = album?.let { SavedAlbumContext(it.albumKey, it.title, it.artworkUri) },
            changes = plan.fieldChanges.mapNotNull { (field, change) ->
                when (val intent = change.intent) {
                    BatchEditIntent.Untouched -> null
                    BatchEditIntent.Clear -> SavedFieldChange(field.name, null)
                    is BatchEditIntent.Set -> SavedFieldChange(field.name, intent.value.displayText())
                }
            },
            artworkUri = chosen?.artwork?.previewUri,
            clearsArtwork = artwork == BatchEditIntent.Clear,
            needsReview = needsReview
        )
    }

    /**
     * Opens what an earlier process had [saved] for the tracks still in [library]. Its files are read
     * again to show them; if they are not exactly the ones reviewed then, that has to be reviewed first.
     */
    fun restore(saved: SavedBatchDraft, library: List<Song>) {
        if (wasUsed) return
        val byKey = library.associateBy(Song::membershipKey)
        val songs = saved.songKeys.mapNotNull(byKey::get)
        val context = saved.album?.let { BatchMetadataEditorContext.Album(it.key, it.title, it.artworkUri) }
            ?: BatchMetadataEditorContext.SongSelection
        val artwork = saved.artworkUri?.takeIf(canReadArtwork)
        val onOpened = { opened: BatchMetadataEditorState ->
            needsReview = saved.needsReview || baselinesDigest(opened.targets.map { it.id }) != saved.baselines
            isArtworkChoiceLost = saved.artworkUri != null && artwork == null
        }
        open(songs, context, onOpened) { read ->
            val withFields = saved.changes.fold(read) { state, change ->
                val field = BatchMetadataField.entries.firstOrNull { it.name == change.field }
                when {
                    field == null -> state
                    change.value == null -> state.clear(field)
                    else -> state.set(field, change.value)
                }
            }
            when {
                saved.clearsArtwork -> withFields.clearArtwork()
                artwork != null -> withFields.replaceArtwork(BatchArtworkReference(artwork, artwork))
                else -> withFields
            }
        }
    }
}

/** One digest over which files [targets] were read from, and in which state. */
internal fun baselinesDigest(targets: List<BatchMetadataTargetId>): String {
    val digest = MessageDigest.getInstance("SHA-256")
    targets.sortedBy { it.referenceKey }.forEach { target ->
        val baseline = target.baseline
        listOf(
            target.referenceKey, baseline?.revision?.sizeBytes.toString(), baseline?.revision?.modifiedMillis.toString(),
            baseline?.metadataDigest.toString(), baseline?.picturesDigest.toString()
        ).forEach { value -> digest.update("${value.length}:$value".toByteArray()) }
    }
    return EmbeddedLyricsFileDigests.hex(digest.digest())
}
