package io.github.rsgarrido.sazanami.ui.tageditor

import android.app.Activity
import android.content.Context
import android.os.Build
import android.provider.MediaStore
import android.util.Log
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.IntentSenderRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.material3.SnackbarDuration
import androidx.compose.material3.SnackbarHostState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalResources
import io.github.rsgarrido.sazanami.data.Song

/**
 * What only a screen can do for [editor]: ask the system for access to the file of a save, and show
 * what became of it. The save itself and its result belong to [editor], whether or not a screen is
 * there. Composed at one fixed place, so that an answer reaches the screen that replaced the one
 * that asked.
 */
@Composable
internal fun SongTagEditorEffects(
    editor: SongTagEditorController,
    snackbarHostState: SnackbarHostState,
    writeRequest: (Context, Song) -> IntentSenderRequest = ::mediaStoreWriteRequest
) {
    val context = LocalContext.current
    val resources = LocalResources.current
    // Outlives this screen with the request, so that an answer is only ever taken for its own save.
    var requestedSave by rememberSaveable { mutableStateOf<String?>(null) }
    val accessLauncher = rememberLauncherForActivityResult(ActivityResultContracts.StartIntentSenderForResult()) { result ->
        val save = requestedSave
        requestedSave = null
        if (save != null) editor.onAccessResult(save, granted = result.resultCode == Activity.RESULT_OK)
    }

    val awaiting = editor.state?.save as? SongTagSave.AwaitingAccess
    LaunchedEffect(awaiting?.id) {
        val save = awaiting?.id ?: return@LaunchedEffect
        val song = editor.takeAccessRequest(save) ?: return@LaunchedEffect
        try {
            val request = writeRequest(context, song)
            requestedSave = save
            accessLauncher.launch(request)
        } catch (exception: Exception) {
            Log.w("TagEditor", "Could not request write permission", exception)
            requestedSave = null
            editor.onAccessRequestFailed(save)
        }
    }

    val notice = editor.notices.firstOrNull()
    LaunchedEffect(notice?.id) {
        if (notice == null) return@LaunchedEffect
        snackbarHostState.showSnackbar(
            message = notice.result.localizedMessage(resources),
            duration = SnackbarDuration.Short,
            withDismissAction = true
        )
        // Only now: a screen that goes away meanwhile leaves it to the next one.
        editor.onNoticeShown(notice.id)
    }
}

/** Fails where the system has no such request; it is not asked for there. */
internal fun mediaStoreWriteRequest(context: Context, song: Song): IntentSenderRequest = mediaStoreWriteRequest(context, listOf(song))

/** One request for exactly the files of [songs], which the user allows or declines together. */
internal fun mediaStoreWriteRequest(context: Context, songs: List<Song>): IntentSenderRequest {
    if (Build.VERSION.SDK_INT < Build.VERSION_CODES.R) throw UnsupportedOperationException("No write requests")
    val request = MediaStore.createWriteRequest(context.contentResolver, songs.map { it.uri })
    return IntentSenderRequest.Builder(request.intentSender).build()
}
