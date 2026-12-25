package io.github.rsgarrido.sazanami.ui.tageditor

import android.app.Activity
import android.net.Uri
import android.os.Build
import android.provider.MediaStore
import android.util.Log
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.IntentSenderRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalResources
import io.github.rsgarrido.sazanami.R
import io.github.rsgarrido.sazanami.data.BatchArtworkValue
import io.github.rsgarrido.sazanami.data.BatchEditIntent
import io.github.rsgarrido.sazanami.data.BatchMetadataOperationState
import io.github.rsgarrido.sazanami.data.BatchMetadataPlan
import io.github.rsgarrido.sazanami.data.Song

data class BatchMetadataActions(
    val apply: (BatchMetadataPlan) -> Unit,
    val cancel: () -> Unit,
    val retryFailed: () -> Unit,
    val continueUnprocessed: () -> Unit,
    val retryRefresh: () -> Unit,
    val closeResults: () -> Unit
)

@Composable
fun rememberBatchMetadataActions(
    state: BatchMetadataOperationState?,
    songs: List<Song>,
    /** Like the other ways to start something, returns whether it was started. */
    onBegin: (BatchMetadataPlan, List<Song>, Uri?, Boolean) -> Boolean,
    onConsumePermissionRequest: (String, Int) -> List<Uri>?,
    onPermissionResult: (String, Int, Boolean, String?) -> Unit,
    onCancel: () -> Unit,
    onRetryFailed: (List<Song>) -> Boolean,
    onContinueUnprocessed: (List<Song>) -> Boolean,
    onRetryRefresh: () -> Boolean,
    onDismiss: () -> Unit,
    /** Nothing was started, as another batch of changes to music files is under way. */
    onNotStarted: () -> Unit
): BatchMetadataActions {
    val context = LocalContext.current
    val resources = LocalResources.current
    // Kept with the request when the screen is recreated: an answer counts for that request alone.
    var launchedOperationId by rememberSaveable { mutableStateOf<String?>(null) }
    var launchedBatchIndex by rememberSaveable { mutableIntStateOf(0) }

    val writeRequestLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.StartIntentSenderForResult()
    ) { activityResult ->
        val operationId = launchedOperationId
        launchedOperationId = null
        if (operationId != null) {
            onPermissionResult(
                operationId,
                launchedBatchIndex,
                activityResult.resultCode == Activity.RESULT_OK,
                if (activityResult.resultCode == Activity.RESULT_OK) null
                else resources.getString(R.string.metadata_write_permission_denied)
            )
        }
    }

    val awaiting = state as? BatchMetadataOperationState.AwaitingPermission
    LaunchedEffect(awaiting?.operationId, awaiting?.batchIndex, awaiting?.requestLaunched) {
        if (awaiting == null || awaiting.requestLaunched) return@LaunchedEffect
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.R) {
            onPermissionResult(
                awaiting.operationId,
                awaiting.batchIndex,
                false,
                resources.getString(R.string.metadata_bulk_permission_version)
            )
            return@LaunchedEffect
        }
        val uris = onConsumePermissionRequest(awaiting.operationId, awaiting.batchIndex)
            ?: return@LaunchedEffect
        try {
            val request = MediaStore.createWriteRequest(context.contentResolver, uris)
            launchedOperationId = awaiting.operationId
            launchedBatchIndex = awaiting.batchIndex
            writeRequestLauncher.launch(
                IntentSenderRequest.Builder(request.intentSender).build()
            )
        } catch (exception: Exception) {
            Log.w("BatchMetadata", "Could not request write permission", exception)
            launchedOperationId = null
            onPermissionResult(
                awaiting.operationId,
                awaiting.batchIndex,
                false,
                resources.getString(R.string.metadata_write_permission_request_failed)
            )
        }
    }

    return BatchMetadataActions(
        apply = { plan ->
            val started = onBegin(
                plan,
                songs.toList(),
                plan.replacementArtworkUri(),
                Build.VERSION.SDK_INT >= Build.VERSION_CODES.R
            )
            if (!started) onNotStarted()
        },
        cancel = onCancel,
        retryFailed = { if (!onRetryFailed(songs.toList())) onNotStarted() },
        continueUnprocessed = { if (!onContinueUnprocessed(songs.toList())) onNotStarted() },
        retryRefresh = { if (!onRetryRefresh()) onNotStarted() },
        closeResults = onDismiss
    )
}

private fun BatchMetadataPlan.replacementArtworkUri(): Uri? {
    val set = artworkChange?.intent as? BatchEditIntent.Set ?: return null
    val present = set.value as? BatchArtworkValue.Present ?: return null
    return Uri.parse(present.artwork.previewUri)
}
