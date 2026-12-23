package io.github.rsgarrido.sazanami.ui.tageditor

import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContract
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.Saver
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import io.github.rsgarrido.sazanami.data.Song

/** What an earlier process kept, until the library is there to open it again. */
private class RetainedDrafts(var waiting: SavedEditorDrafts?)

/**
 * Keeps what was entered in the metadata editors in the activity's saved state. The editors outlive
 * a recreated activity by themselves; this is for a process that ended, and opens them once, as they
 * were, when [songs] are known. Neither a write nor a request for access is ever part of it.
 */
@Composable
internal fun RetainEditorDrafts(
    songTagEditor: SongTagEditorController,
    batchEditor: BatchMetadataEditorController,
    /** Whether a batch operation exists: what became of its files is no longer the editor's to say. */
    hasBatchOperation: () -> Boolean,
    songs: List<Song>
) {
    val retained = rememberSaveable(
        saver = Saver<RetainedDrafts, String>(
            save = { retained ->
                val current = SavedEditorDrafts(
                    song = songTagEditor.saved(),
                    batch = if (hasBatchOperation()) null else batchEditor.saved()
                )
                current.encoded() ?: retained.waiting?.encoded()
            },
            restore = { RetainedDrafts(SavedEditorDrafts.decoded(it)) }
        )
    ) { RetainedDrafts(null) }
    LaunchedEffect(songs.isEmpty()) {
        if (songs.isEmpty()) return@LaunchedEffect
        val drafts = retained.waiting ?: return@LaunchedEffect
        retained.waiting = null
        drafts.song?.let { songTagEditor.restore(it, songs) }
        if (!hasBatchOperation()) drafts.batch?.let { batchEditor.restore(it, songs) }
    }
}

/**
 * Asks for an image for the editor of [owner], which is null while none can take one. The answer goes
 * to that same editor even if the screen, or the process, was replaced behind the picker; if another
 * editor is open by then, it is dropped.
 */
@Composable
internal fun <I> rememberEditorArtworkPicker(
    contract: ActivityResultContract<I, Uri?>,
    input: I,
    owner: String?,
    onPicked: (Uri) -> Unit
): () -> Unit {
    var askedBy by rememberSaveable { mutableStateOf<String?>(null) }
    var picked by rememberSaveable { mutableStateOf<Uri?>(null) }
    val currentOnPicked by rememberUpdatedState(onPicked)
    val launcher = rememberLauncherForActivityResult(contract) { uri ->
        if (uri == null) askedBy = null else picked = uri
    }
    LaunchedEffect(picked, owner) {
        val uri = picked ?: return@LaunchedEffect
        if (owner == null) return@LaunchedEffect
        if (owner == askedBy) currentOnPicked(uri)
        picked = null
        askedBy = null
    }
    return {
        if (owner != null) {
            askedBy = owner
            launcher.launch(input)
        }
    }
}
