package io.github.rsgarrido.sazanami.data

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.async
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withTimeoutOrNull

/** The library of an open interface, as its screens show it. */
internal interface ShownLibrary {
    /** False from the moment the interface is closed for good; recreating a screen does not close it. */
    val isOpen: Boolean

    /**
     * Reads the library again, with the artwork of [songs] in any case, and shows it. Returns once it
     * did, throws if it could not, and is cancelled if the interface closes first.
     */
    suspend fun refresh(songs: List<Song>)

    /**
     * The files at [paths] were written or restored, and [refresh] was tried since. Writes outlive the
     * interface that began them, so an editor of this one may still show what a file held before.
     */
    fun onFilesSettled(paths: List<String>)

    /** Offers a write that could not be settled for recovery. */
    fun offerRecovery()
}

/**
 * Brings what the app knows of its music in line with files its own writes changed and settled. It
 * belongs to the process and not to the editor, the screen or the ViewModel a write was started from:
 * whichever interface is open once a write settled shows it, and without one the stored library, which
 * playback and the next interface start from, is brought up to date instead. Each write is published
 * once, and never written again because of it.
 *
 * If the process ends first, nothing here is made up for: an interrupted write is for its journal
 * ([EmbeddedLyricsRecovery]), and a completed one for the library's scan at the next start.
 *
 * [scope] is confined to the main thread, and so is everything but [publishFile], [refreshAfterScan]
 * and [offerRecovery].
 */
internal class SettledWritePublisher(
    private val scope: CoroutineScope,
    /** Has the system read the files at these paths again. */
    private val scanFiles: suspend (List<String>) -> BatchPostWriteStageResult,
    private val readTags: suspend (List<Song>) -> List<Pair<Song, EditableSongTags>>,
    private val invalidateLyrics: suspend (Song) -> Unit,
    /** Lets favourites, playlists and history find songs, as the library knew them, under their new tags. */
    private val updateReferences: suspend (List<Pair<Song, EditableSongTags>>) -> Unit,
    /** Brings the stored library in line with the files at these paths, when no interface does. */
    private val refreshStored: suspend (List<String>) -> Unit,
    private val refreshTimeoutMs: Long = DEFAULT_BATCH_REFRESH_TIMEOUT_MS,
    private val scanSettleMs: Long = SCAN_SETTLE_MS
) {
    @Volatile private var shown: ShownLibrary? = null

    /** One at a time: the library drops a refresh in progress for a new one. */
    private val refreshing = Mutex()

    fun attach(library: ShownLibrary) {
        shown = library
    }

    /** False when another interface was opened since, which then stays the one shown. */
    fun detach(library: ShownLibrary): Boolean {
        if (shown !== library) return false
        shown = null
        return true
    }

    /**
     * After the single-track editor's save of [editedTags] ended with [result]. Returns once the file was
     * scanned: the library follows by itself, and the editor does not stay open for it.
     */
    suspend fun publishSave(song: Song, editedTags: EditableSongTags, result: TagEditorResult) {
        when {
            result.wasSuccessful -> outliving {
                scanFiles(listOf(song.filePath))
                // MediaStore answers before its rows can be read everywhere.
                delay(scanSettleMs)
                scope.launch { publishEdited(listOf(song)) { listOf(song to editedTags) } }
                Unit
            }
            // The original bytes are back, but with a new modification time: read it again.
            result.outcome == TagEditorOutcome.ARTWORK_RESTORED -> publishFile(song.filePath)
            // Never published as an updated track: rescanned only once its recovery is settled.
            result.outcome == TagEditorOutcome.ARTWORK_RECOVERY_REQUIRED -> offerRecovery()
        }
    }

    /**
     * After several files were written, or restored: the [settled] ones. [first] runs before anything
     * is published. True once the library is in line with them, whether or not the caller still waits.
     */
    suspend fun publishWrites(settled: List<Song>, needsRecovery: Boolean, first: () -> Unit = {}): Boolean = outliving {
        first()
        if (needsRecovery) offerRecovery()
        if (settled.isEmpty()) return@outliving true
        val scanned = scan(settled)
        val refreshed = refresh(settled)
        scanned.status == BatchPostWriteStageStatus.SUCCESS && refreshed.status == BatchPostWriteStageStatus.SUCCESS
    }

    suspend fun scan(songs: List<Song>): BatchPostWriteStageResult = scanFiles(songs.map(Song::filePath))

    /** After [songs]' files were scanned: reads what they hold now, and brings everything in line with it. */
    suspend fun refresh(songs: List<Song>): BatchPostWriteStageResult = outliving {
        val changed = songs.distinctBy(Song::membershipKey)
        publishEdited(changed) { readTags(changed) }
    }

    /** After the write to the file at [path] was settled in any other way, such as by recovering it. */
    fun publishFile(path: String) {
        scope.launch {
            scanFiles(listOf(path))
            refreshLibrary(emptyList(), listOf(path))
        }
    }

    /** After the file at [path] changed in nothing the library refers to it by, and its scan was asked for. */
    fun refreshAfterScan(path: String) {
        scope.launch { refreshLibrary(emptyList(), listOf(path)) }
    }

    /** With no interface open nothing is lost: each looks for unresolved writes when it opens. */
    fun offerRecovery() {
        openLibrary()?.offerRecovery()
    }

    /** Runs [block] to its end even if the caller, such as an editor that is closed, does not wait for it. */
    private suspend fun <T> outliving(block: suspend () -> T): T = scope.async { block() }.await()

    private suspend fun publishEdited(
        songs: List<Song>,
        edited: suspend () -> List<Pair<Song, EditableSongTags>>
    ): BatchPostWriteStageResult {
        val paths = songs.map(Song::filePath)
        try {
            // A same-size edit can share MediaStore's one-second time, so this never relies on the refresh.
            songs.forEach { invalidateLyrics(it) }
            updateReferences(edited())
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (exception: Exception) {
            tellSettled(paths)
            return failed(exception.message ?: "Updated metadata could not be reread for library refresh.")
        }
        return refreshLibrary(songs, paths)
    }

    private suspend fun refreshLibrary(songs: List<Song>, paths: List<String>): BatchPostWriteStageResult {
        val result = withTimeoutOrNull(refreshTimeoutMs) {
            refreshing.withLock { refreshCurrent(songs, paths) }
        } ?: BatchPostWriteStageResult(
            BatchPostWriteStageStatus.TIMED_OUT,
            "The library refresh did not finish within ${refreshTimeoutMs / 1_000} seconds. " +
                "Metadata writes remain verified."
        )
        tellSettled(paths)
        return result
    }

    /** Whether or not the library could follow, and whichever interface is open by now: the files are what they are. */
    private fun tellSettled(paths: List<String>) {
        openLibrary()?.onFilesSettled(paths)
    }

    /**
     * Refreshes the library that is shown, or the stored one. One that is opened after this looked
     * reads the scanned files by itself.
     */
    private suspend fun refreshCurrent(songs: List<Song>, paths: List<String>): BatchPostWriteStageResult {
        while (true) {
            val library = openLibrary()
            try {
                if (library == null) refreshStored(paths) else library.refresh(songs)
                return BatchPostWriteStageResult.Success
            } catch (cancelled: CancellationException) {
                currentCoroutineContext().ensureActive()
                // Closed before it was done: whatever is there now takes its place.
                if (library != null && !library.isOpen) continue
                return failed(cancelled.message ?: "The library refresh was interrupted.")
            } catch (exception: Exception) {
                return failed(exception.message ?: "The library refresh failed.")
            }
        }
    }

    private fun openLibrary(): ShownLibrary? = shown?.takeIf(ShownLibrary::isOpen)

    private fun failed(message: String) = BatchPostWriteStageResult(BatchPostWriteStageStatus.FAILED, message)

    private companion object {
        const val SCAN_SETTLE_MS = 500L
    }
}
