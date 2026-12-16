package io.github.rsgarrido.sazanami.ui.tageditor

import android.app.Activity
import android.media.MediaScannerConnection
import android.net.Uri
import android.os.Build
import android.provider.MediaStore
import android.util.Log
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.IntentSenderRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.material3.SnackbarDuration
import androidx.compose.material3.SnackbarHostState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalResources
import io.github.rsgarrido.sazanami.R
import io.github.rsgarrido.sazanami.data.EditableSongTags
import io.github.rsgarrido.sazanami.data.Song
import io.github.rsgarrido.sazanami.data.TagEditorResult
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

data class TagEditorActions(
    val saveTags: (Song, EditableSongTags, Uri?) -> Unit
)

private data class PendingTagSave(
    val song: Song,
    val editedTags: EditableSongTags,
    val artworkUri: Uri?
)

@Composable
fun rememberTagEditorActions(
    snackbarHostState: SnackbarHostState,
    onGetTagEditingIssue: (Song) -> TagEditorResult?,
    onWriteTagsAndArtwork: suspend (Song, EditableSongTags, Uri?) -> TagEditorResult,
    onTagsSaved: (Song, EditableSongTags) -> Unit,
    onSavingChanged: (Boolean) -> Unit,
    onCloseEditor: () -> Unit
): TagEditorActions {
    val context = LocalContext.current
    val resources = LocalResources.current
    val coroutineScope = rememberCoroutineScope()

    var pendingTagSave by remember {
        mutableStateOf<PendingTagSave?>(null)
    }

    fun showMessage(message: String) {
        coroutineScope.launch {
            snackbarHostState.showSnackbar(
                message = message,
                duration = SnackbarDuration.Short,
                withDismissAction = true
            )
        }
    }

    fun scanEditedSongFile(
        song: Song,
        editedTags: EditableSongTags,
        successMessage: String
    ) {
        MediaScannerConnection.scanFile(
            context.applicationContext,
            arrayOf(song.filePath),
            null
        ) { _, _ ->
            coroutineScope.launch {
                delay(500)

                onTagsSaved(song, editedTags)
                onCloseEditor()
                onSavingChanged(false)

                snackbarHostState.showSnackbar(
                    message = successMessage,
                    duration = SnackbarDuration.Short,
                    withDismissAction = true
                )
            }
        }
    }

    fun writeTagsAfterPermission(
        song: Song,
        editedTags: EditableSongTags,
        artworkUri: Uri?
    ) {
        coroutineScope.launch {
            onSavingChanged(true)

            val result = withContext(Dispatchers.IO) {
                onWriteTagsAndArtwork(song, editedTags, artworkUri)
            }

            if (result.wasSuccessful) {
                scanEditedSongFile(
                    song = song,
                    editedTags = editedTags,
                    successMessage = result.localizedMessage(resources)
                )
            } else {
                onSavingChanged(false)
                showMessage(result.localizedMessage(resources))
            }
        }
    }

    val writeRequestLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.StartIntentSenderForResult()
    ) { result ->
        val pendingSave = pendingTagSave
        pendingTagSave = null

        if (pendingSave == null) {
            onSavingChanged(false)
            return@rememberLauncherForActivityResult
        }

        if (result.resultCode == Activity.RESULT_OK) {
            writeTagsAfterPermission(
                song = pendingSave.song,
                editedTags = pendingSave.editedTags,
                artworkUri = pendingSave.artworkUri
            )
        } else {
            onSavingChanged(false)
            showMessage(resources.getString(R.string.metadata_write_permission_denied))
        }
    }

    return TagEditorActions(
        saveTags = { song, editedTags, artworkUri ->
            val editingIssue = onGetTagEditingIssue(song)

            if (editingIssue != null) {
                showMessage(editingIssue.localizedMessage(resources))
                return@TagEditorActions
            }

            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                try {
                    onSavingChanged(true)

                    pendingTagSave = PendingTagSave(
                        song = song,
                        editedTags = editedTags,
                        artworkUri = artworkUri
                    )

                    val pendingIntent = MediaStore.createWriteRequest(
                        context.contentResolver,
                        listOf(song.uri)
                    )

                    writeRequestLauncher.launch(
                        IntentSenderRequest.Builder(
                            pendingIntent.intentSender
                        ).build()
                    )
                } catch (exception: Exception) {
                    Log.w("TagEditor", "Could not request write permission", exception)
                    pendingTagSave = null
                    onSavingChanged(false)

                    showMessage(resources.getString(R.string.metadata_write_permission_request_failed))
                }
            } else {
                writeTagsAfterPermission(
                    song = song,
                    editedTags = editedTags,
                    artworkUri = artworkUri
                )
            }
        }
    )
}
