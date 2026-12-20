package io.github.rsgarrido.sazanami.online.lyricsearch

import android.content.Context
import android.media.MediaScannerConnection
import android.net.Uri
import android.provider.MediaStore
import io.github.rsgarrido.sazanami.data.EmbeddedLyricsRecovery
import io.github.rsgarrido.sazanami.data.EmbeddedLyricsRecoveryItem
import io.github.rsgarrido.sazanami.data.EmbeddedLyricsRecoveryProblem
import io.github.rsgarrido.sazanami.data.EmbeddedLyricsRecoveryResult
import io.github.rsgarrido.sazanami.data.EmbeddedLyricsRecoveryState
import io.github.rsgarrido.sazanami.data.EmbeddedLyricsTargetIdentity
import io.github.rsgarrido.sazanami.lyrics.LocalLyricsRepository
import io.github.rsgarrido.sazanami.lyrics.LyricsInvalidation
import java.io.File
import java.io.FileInputStream
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

/** Where embedded lyrics writes keep their private work, journals and recovery copies. */
internal fun embeddedLyricsWorkRoot(context: Context): File = EmbeddedLyricsRecovery.workRoot(context.noBackupFilesDir)

/** What happened to the user's last recovery action. */
sealed class OnlineLyricsRecoveryOutcome {
    /** The original was written back and verified; the kept copy was removed. */
    data object Restored : OnlineLyricsRecoveryOutcome()

    /** Nothing needed restoring: the file was the original, or the completed write. */
    data class AlreadyResolved(val writeCompleted: Boolean) : OnlineLyricsRecoveryOutcome()

    /** Nothing was written to the music file; the kept copy remains. */
    data class NotRestored(val problem: EmbeddedLyricsRecoveryProblem) : OnlineLyricsRecoveryOutcome()

    /** Restoring was attempted and could not be verified; the file may be damaged; the copy remains. */
    data object RestoreFailed : OnlineLyricsRecoveryOutcome()

    data object Exported : OnlineLyricsRecoveryOutcome()

    /** The copy could not be exported (the destination may hold partial output); the copy remains. */
    data object ExportFailed : OnlineLyricsRecoveryOutcome()

    data object Discarded : OnlineLyricsRecoveryOutcome()

    data object DiscardFailed : OnlineLyricsRecoveryOutcome()
}

data class OnlineLyricsRecoveryState(
    /** Unresolved interrupted writes, oldest first. */
    val items: List<EmbeddedLyricsRecoveryItem> = emptyList(),
    val busy: Boolean = false,
    val outcome: OnlineLyricsRecoveryOutcome? = null,
    /** Items the user chose to deal with later; shown again after the next app start. */
    val postponed: Set<String> = emptySet()
) {
    /** The item to show now, if any. */
    val current: EmbeddedLyricsRecoveryItem? get() = items.firstOrNull { it.id !in postponed }
}

/** Platform access for recovery; every call blocks or suspends off the main thread. */
internal interface OnlineLyricsFileRecovering {
    suspend fun pending(): List<EmbeddedLyricsRecoveryItem>

    /**
     * Restores [item]'s original once the platform granted write access to its content URI.
     * The target is resolved through MediaStore again and must still be the recorded file.
     */
    suspend fun restore(item: EmbeddedLyricsRecoveryItem): EmbeddedLyricsRecoveryResult

    /** Copies the kept original to [destination], a document the user just created. */
    suspend fun export(item: EmbeddedLyricsRecoveryItem, destination: Uri): Boolean

    suspend fun discard(item: EmbeddedLyricsRecoveryItem): Boolean
}

/**
 * Lets the user resolve writes [io.github.rsgarrido.sazanami.data.EmbeddedLyricsFileWriter]
 * could not finish. Checks run at app start and after a write ends unresolved; each action is
 * explicit, and none silently overwrites a file that changed after the interrupted write.
 */
internal class OnlineLyricsFileRecoveryController(
    private val scope: CoroutineScope,
    private val recovering: OnlineLyricsFileRecovering
) {
    private val mutex = Mutex()
    private val _state = MutableStateFlow(OnlineLyricsRecoveryState())
    val state: StateFlow<OnlineLyricsRecoveryState> = _state.asStateFlow()

    /** Looks for unresolved writes again; those that need nothing are resolved quietly. */
    fun refresh() {
        scope.launch { mutex.withLock { reload() } }
    }

    /** Restores [id]'s original; [granted] is the platform's answer to the write request. */
    fun restore(id: String, granted: Boolean) = act(id) { item ->
        if (!granted) return@act OnlineLyricsRecoveryOutcome.NotRestored(EmbeddedLyricsRecoveryProblem.PERMISSION_DENIED)
        when (val result = recovering.restore(item)) {
            EmbeddedLyricsRecoveryResult.Restored -> OnlineLyricsRecoveryOutcome.Restored
            is EmbeddedLyricsRecoveryResult.Resolved -> OnlineLyricsRecoveryOutcome.AlreadyResolved(result.writeCompleted)
            is EmbeddedLyricsRecoveryResult.NotRestored -> OnlineLyricsRecoveryOutcome.NotRestored(result.problem)
            EmbeddedLyricsRecoveryResult.Failed -> OnlineLyricsRecoveryOutcome.RestoreFailed
        }
    }

    /** Exports [id]'s kept original to [destination]; null when the user cancelled the picker. */
    fun export(id: String, destination: Uri?) {
        if (destination == null) return
        act(id) { item ->
            if (recovering.export(item, destination)) OnlineLyricsRecoveryOutcome.Exported else OnlineLyricsRecoveryOutcome.ExportFailed
        }
    }

    /** Removes [id]'s kept copies after the user confirmed it. */
    fun discard(id: String) = act(id) { item ->
        if (recovering.discard(item)) OnlineLyricsRecoveryOutcome.Discarded else OnlineLyricsRecoveryOutcome.DiscardFailed
    }

    /** Hides [id] until the next app start; nothing is removed. */
    fun postpone(id: String) {
        _state.update { it.copy(postponed = it.postponed + id, outcome = null) }
    }

    fun dismissOutcome() {
        _state.update { it.copy(outcome = null) }
    }

    private fun act(id: String, action: suspend (EmbeddedLyricsRecoveryItem) -> OnlineLyricsRecoveryOutcome) {
        scope.launch {
            mutex.withLock {
                val item = _state.value.items.firstOrNull { it.id == id } ?: return@withLock
                _state.update { it.copy(busy = true, outcome = null) }
                val outcome = try {
                    action(item)
                } catch (cancelled: CancellationException) {
                    _state.update { it.copy(busy = false) }
                    throw cancelled
                } catch (_: Exception) {
                    OnlineLyricsRecoveryOutcome.NotRestored(EmbeddedLyricsRecoveryProblem.UNAVAILABLE)
                }
                reload()
                _state.update { it.copy(busy = false, outcome = outcome) }
            }
        }
    }

    private suspend fun reload() {
        val items = try {
            recovering.pending()
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            _state.value.items
        }
        _state.update { state -> state.copy(items = items, postponed = state.postponed.filterTo(HashSet()) { id -> items.any { it.id == id } }) }
    }
}

/**
 * Uses [EmbeddedLyricsRecovery] on the shared work directory. Identity: the journal's content URI
 * must still resolve in MediaStore to the journal's file path before anything is restored.
 */
internal class AndroidOnlineLyricsFileRecovering(
    private val context: Context,
    private val repository: LocalLyricsRepository,
    private val recovery: EmbeddedLyricsRecovery = EmbeddedLyricsRecovery(embeddedLyricsWorkRoot(context)),
    private val io: CoroutineDispatcher = Dispatchers.IO,
    /** Asks MediaStore to rescan a file this app changed; fire and forget. */
    private val rescan: (String) -> Unit = { path -> MediaScannerConnection.scanFile(context.applicationContext, arrayOf(path), null, null) }
) : OnlineLyricsFileRecovering {
    override suspend fun pending(): List<EmbeddedLyricsRecoveryItem> = withContext(io) {
        val completed = mutableListOf<Pair<String, EmbeddedLyricsTargetIdentity>>()
        val items = recovery.pending { path, identity -> completed += path to identity }
        // A write whose process died after the last byte but before its rescan: MediaStore (and
        // so the library) still describes the old file. Resolved quietly, but published as after a write.
        completed.forEach { (path, identity) -> published(path, identity.trackKey) }
        items
    }

    override suspend fun restore(item: EmbeddedLyricsRecoveryItem): EmbeddedLyricsRecoveryResult = withContext(io) {
        val result = recovery.restore(item.id, verifiedTarget(item))
        if (result == EmbeddedLyricsRecoveryResult.Restored || result == EmbeddedLyricsRecoveryResult.Failed) {
            // The file changed (or may have): rescan it and refresh lyrics readers, as after a write.
            published(item.targetPath, item.identity.trackKey)
        }
        result
    }

    /** Rescans [path] and refreshes lyrics readers for [trackKey] (when recorded); best effort. */
    private suspend fun published(path: String, trackKey: String) {
        try {
            rescan(path)
        } catch (_: Exception) {
        }
        if (trackKey.isNotEmpty()) {
            try {
                repository.invalidate(LyricsInvalidation(trackKey))
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
            }
        }
    }

    override suspend fun export(item: EmbeddedLyricsRecoveryItem, destination: Uri): Boolean = withContext(io) {
        val backup = recovery.backup(item.id) ?: return@withContext false
        try {
            // Only the document the user just created is written; it is never deleted on failure.
            context.contentResolver.openOutputStream(destination, "wt")?.use { output ->
                FileInputStream(backup).use { it.copyTo(output) }
                true
            } ?: false
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            false
        }
    }

    override suspend fun discard(item: EmbeddedLyricsRecoveryItem): Boolean = withContext(io) { recovery.discard(item.id) }

    /** The journal's file, only if MediaStore still maps its content URI to that very path. */
    private fun verifiedTarget(item: EmbeddedLyricsRecoveryItem): File? {
        if (item.identity.contentUri.isBlank() || item.targetPath.isBlank()) return null
        return try {
            @Suppress("DEPRECATION")
            val column = MediaStore.MediaColumns.DATA
            context.contentResolver.query(Uri.parse(item.identity.contentUri), arrayOf(column), null, null, null)?.use { cursor ->
                if (cursor.moveToFirst()) cursor.getString(0) else null
            }?.takeIf { it == item.targetPath }?.let(::File)
        } catch (_: Exception) {
            null
        }
    }
}

/** The kept copy's file name suggested for export, keeping the original's extension. */
internal fun EmbeddedLyricsRecoveryItem.exportName(): String {
    val name = identity.displayName.ifBlank { File(targetPath).name }.ifBlank { "recovered" }
    val dot = name.lastIndexOf('.')
    return if (dot > 0) name.substring(0, dot) + " (original)" + name.substring(dot) else "$name (original)"
}

/** The MIME type for exporting the kept copy. */
internal fun EmbeddedLyricsRecoveryItem.exportMimeType(): String =
    when (File(targetPath).extension.lowercase(java.util.Locale.ROOT)) {
        "mp3" -> "audio/mpeg"
        "flac" -> "audio/flac"
        "m4a" -> "audio/mp4"
        "mp4" -> "audio/mp4"
        else -> "application/octet-stream"
    }

/**
 * Whether restoring is offered for [state]: only when every byte is explained by the interrupted
 * write, including a file that reads as a copy whose saving was never confirmed.
 */
internal fun EmbeddedLyricsRecoveryState.restorable(): Boolean =
    this == EmbeddedLyricsRecoveryState.INTERRUPTED || this == EmbeddedLyricsRecoveryState.UNCONFIRMED

/** Whether exporting is offered for [state]: whenever the kept copy itself is intact. */
internal fun EmbeddedLyricsRecoveryState.exportable(): Boolean = this != EmbeddedLyricsRecoveryState.BACKUP_DAMAGED
