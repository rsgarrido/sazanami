package io.github.rsgarrido.sazanami.ui.lyrics

import android.app.Activity
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.provider.MediaStore
import android.util.Log
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.IntentSenderRequest
import androidx.activity.result.contract.ActivityResultContract
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import io.github.rsgarrido.sazanami.R
import io.github.rsgarrido.sazanami.data.EmbeddedLyricsRecoveryItem
import io.github.rsgarrido.sazanami.data.EmbeddedLyricsRecoveryProblem
import io.github.rsgarrido.sazanami.data.EmbeddedLyricsRecoveryState
import io.github.rsgarrido.sazanami.online.lyricsearch.OnlineLyricsFileRecoveryController
import io.github.rsgarrido.sazanami.online.lyricsearch.OnlineLyricsRecoveryOutcome
import io.github.rsgarrido.sazanami.online.lyricsearch.OnlineLyricsRecoveryState
import io.github.rsgarrido.sazanami.online.lyricsearch.exportMimeType
import io.github.rsgarrido.sazanami.online.lyricsearch.exportName
import io.github.rsgarrido.sazanami.online.lyricsearch.exportable
import io.github.rsgarrido.sazanami.online.lyricsearch.restorable

internal const val OnlineLyricsRecoveryTag = "online_lyrics_recovery"
internal const val OnlineLyricsRecoveryRestoreTag = "online_lyrics_recovery_restore"
internal const val OnlineLyricsRecoveryExportTag = "online_lyrics_recovery_export"
internal const val OnlineLyricsRecoveryDiscardTag = "online_lyrics_recovery_discard"
internal const val OnlineLyricsRecoveryOutcomeTag = "online_lyrics_recovery_outcome"

private data class RecoveryExportRequest(val name: String, val mimeType: String)

private class CreateRecoveryDocument : ActivityResultContract<RecoveryExportRequest, Uri?>() {
    override fun createIntent(context: Context, input: RecoveryExportRequest): Intent =
        ActivityResultContracts.CreateDocument(input.mimeType).createIntent(context, input.name)

    override fun parseResult(resultCode: Int, intent: Intent?): Uri? =
        ActivityResultContracts.CreateDocument("application/octet-stream").parseResult(resultCode, intent)
}

/**
 * Offers resolving an interrupted embedded lyrics write: restore (after a new system write
 * permission for exactly that file), export the kept copy through the system's document picker,
 * postpone, or discard after confirmation. Registered globally, so it appears at app start.
 */
@Composable
internal fun OnlineLyricsRecoveryHost(controller: OnlineLyricsFileRecoveryController) {
    val state by controller.state.collectAsStateWithLifecycle()
    val context = LocalContext.current
    // Saved, so a result delivered after recreation still reaches the item it was requested for.
    var pendingRestore by rememberSaveable { mutableStateOf<String?>(null) }
    var pendingExport by rememberSaveable { mutableStateOf<String?>(null) }
    val restoreLauncher = rememberLauncherForActivityResult(ActivityResultContracts.StartIntentSenderForResult()) { result ->
        val id = pendingRestore
        pendingRestore = null
        if (id != null) controller.restore(id, granted = result.resultCode == Activity.RESULT_OK)
    }
    val exportLauncher = rememberLauncherForActivityResult(CreateRecoveryDocument()) { uri ->
        val id = pendingExport
        pendingExport = null
        if (id != null) controller.export(id, uri)
    }
    OnlineLyricsRecoveryDialog(
        state = state,
        onRestore = { item ->
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                try {
                    val request = MediaStore.createWriteRequest(context.contentResolver, listOf(Uri.parse(item.identity.contentUri)))
                    pendingRestore = item.id
                    restoreLauncher.launch(IntentSenderRequest.Builder(request.intentSender).build())
                } catch (exception: Exception) {
                    Log.w("OnlineLyrics", "Could not request write permission for recovery", exception)
                    pendingRestore = null
                    controller.restore(item.id, granted = false)
                }
            } else {
                // Before Android 11 the app's storage access covers the file, as for tag edits.
                controller.restore(item.id, granted = true)
            }
        },
        onExport = { item ->
            pendingExport = item.id
            try {
                exportLauncher.launch(RecoveryExportRequest(item.exportName(), item.exportMimeType()))
            } catch (exception: Exception) {
                Log.w("OnlineLyrics", "Could not open the document picker", exception)
                pendingExport = null
            }
        },
        onPostpone = { item -> controller.postpone(item.id) },
        onDiscard = { item -> controller.discard(item.id) },
        onDismissOutcome = controller::dismissOutcome
    )
}

/** Stateless: shows [state]'s current item, or the last outcome once nothing is left to resolve. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun OnlineLyricsRecoveryDialog(
    state: OnlineLyricsRecoveryState,
    onRestore: (EmbeddedLyricsRecoveryItem) -> Unit,
    onExport: (EmbeddedLyricsRecoveryItem) -> Unit,
    onPostpone: (EmbeddedLyricsRecoveryItem) -> Unit,
    onDiscard: (EmbeddedLyricsRecoveryItem) -> Unit,
    onDismissOutcome: () -> Unit
) {
    val item = state.current
    val outcome = state.outcome
    var confirmingDiscard by rememberSaveable { mutableStateOf<String?>(null) }
    var confirmingRestore by rememberSaveable { mutableStateOf<String?>(null) }
    if (item == null) {
        if (outcome == null) return
        AlertDialog(
            modifier = Modifier.testTag(OnlineLyricsRecoveryTag),
            onDismissRequest = onDismissOutcome,
            title = { Text(stringResource(R.string.online_lyrics_recovery_title)) },
            text = { OutcomeText(outcome) },
            confirmButton = { TextButton(onClick = onDismissOutcome) { Text(stringResource(R.string.online_lyrics_recovery_close)) } }
        )
        return
    }
    if (confirmingRestore == item.id) {
        AlertDialog(
            onDismissRequest = { confirmingRestore = null },
            title = { Text(stringResource(R.string.online_lyrics_recovery_restore_title)) },
            text = { Text(stringResource(R.string.online_lyrics_recovery_restore_detail)) },
            confirmButton = {
                TextButton(onClick = { confirmingRestore = null; onRestore(item) }) {
                    Text(stringResource(R.string.online_lyrics_recovery_restore))
                }
            },
            dismissButton = { TextButton(onClick = { confirmingRestore = null }) { Text(stringResource(R.string.online_lyrics_cancel)) } }
        )
        return
    }
    if (confirmingDiscard == item.id) {
        AlertDialog(
            onDismissRequest = { confirmingDiscard = null },
            title = { Text(stringResource(R.string.online_lyrics_recovery_discard_title)) },
            text = { Text(stringResource(R.string.online_lyrics_recovery_discard_detail)) },
            confirmButton = {
                TextButton(onClick = { confirmingDiscard = null; onDiscard(item) }) {
                    Text(stringResource(R.string.online_lyrics_recovery_discard))
                }
            },
            dismissButton = { TextButton(onClick = { confirmingDiscard = null }) { Text(stringResource(R.string.online_lyrics_cancel)) } }
        )
        return
    }
    AlertDialog(
        modifier = Modifier.testTag(OnlineLyricsRecoveryTag),
        // Never dismissed by accident: the user chooses an action, or Later.
        onDismissRequest = {},
        title = { Text(stringResource(R.string.online_lyrics_recovery_title)) },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                val name = item.identity.displayName.ifBlank { item.targetPath.substringAfterLast('/') }
                if (name.isNotBlank()) {
                    Text(stringResource(R.string.online_lyrics_recovery_file, name), style = MaterialTheme.typography.titleSmall)
                }
                Text(stringResource(recoveryStateMessage(item.state)))
                if (state.busy) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(12.dp),
                        modifier = Modifier.semantics(mergeDescendants = true) { liveRegion = LiveRegionMode.Polite }
                    ) {
                        CircularProgressIndicator(Modifier.size(20.dp), strokeWidth = 2.dp)
                        Text(stringResource(R.string.online_lyrics_recovery_working))
                    }
                } else if (outcome != null) {
                    OutcomeText(outcome)
                }
            }
        },
        confirmButton = {
            // Wraps on narrow screens and at large text, so every action stays reachable.
            FlowRow(horizontalArrangement = Arrangement.End) {
                TextButton(onClick = { onPostpone(item) }, enabled = !state.busy) {
                    Text(stringResource(R.string.online_lyrics_recovery_later))
                }
                TextButton(
                    onClick = { confirmingDiscard = item.id },
                    enabled = !state.busy,
                    modifier = Modifier.testTag(OnlineLyricsRecoveryDiscardTag)
                ) { Text(stringResource(R.string.online_lyrics_recovery_discard)) }
                if (item.state.exportable()) {
                    TextButton(
                        onClick = { onExport(item) },
                        enabled = !state.busy,
                        modifier = Modifier.testTag(OnlineLyricsRecoveryExportTag)
                    ) { Text(stringResource(R.string.online_lyrics_recovery_export)) }
                }
                if (item.state.restorable()) {
                    TextButton(
                        onClick = { confirmingRestore = item.id },
                        enabled = !state.busy,
                        modifier = Modifier.testTag(OnlineLyricsRecoveryRestoreTag)
                    ) { Text(stringResource(R.string.online_lyrics_recovery_restore)) }
                }
            }
        }
    )
}

@Composable
private fun OutcomeText(outcome: OnlineLyricsRecoveryOutcome) {
    Text(
        stringResource(recoveryOutcomeMessage(outcome)),
        modifier = Modifier.testTag(OnlineLyricsRecoveryOutcomeTag).semantics { liveRegion = LiveRegionMode.Polite },
        color = if (recoveryOutcomeIsProblem(outcome)) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurface
    )
}

internal fun recoveryStateMessage(state: EmbeddedLyricsRecoveryState): Int = when (state) {
    EmbeddedLyricsRecoveryState.INTERRUPTED -> R.string.online_lyrics_recovery_interrupted
    EmbeddedLyricsRecoveryState.CHANGED -> R.string.online_lyrics_recovery_changed
    EmbeddedLyricsRecoveryState.UNAVAILABLE -> R.string.online_lyrics_recovery_unavailable
    EmbeddedLyricsRecoveryState.BACKUP_DAMAGED -> R.string.online_lyrics_recovery_damaged
    // Not described as incomplete or damaged: only its saving could not be confirmed.
    EmbeddedLyricsRecoveryState.UNCONFIRMED -> R.string.online_lyrics_recovery_unconfirmed
}

internal fun recoveryOutcomeMessage(outcome: OnlineLyricsRecoveryOutcome): Int = when (outcome) {
    OnlineLyricsRecoveryOutcome.Restored -> R.string.online_lyrics_recovery_restored
    is OnlineLyricsRecoveryOutcome.AlreadyResolved ->
        if (outcome.writeCompleted) R.string.online_lyrics_recovery_already_written else R.string.online_lyrics_recovery_already_original
    is OnlineLyricsRecoveryOutcome.NotRestored -> when (outcome.problem) {
        EmbeddedLyricsRecoveryProblem.NOT_FOUND -> R.string.online_lyrics_recovery_not_found
        EmbeddedLyricsRecoveryProblem.TARGET_UNVERIFIED -> R.string.online_lyrics_recovery_not_restored_unverified
        EmbeddedLyricsRecoveryProblem.CHANGED -> R.string.online_lyrics_recovery_not_restored_changed
        EmbeddedLyricsRecoveryProblem.UNAVAILABLE -> R.string.online_lyrics_recovery_not_restored_unavailable
        EmbeddedLyricsRecoveryProblem.BACKUP_DAMAGED -> R.string.online_lyrics_recovery_not_restored_damaged
        EmbeddedLyricsRecoveryProblem.IN_PROGRESS -> R.string.online_lyrics_recovery_not_restored_busy
        EmbeddedLyricsRecoveryProblem.PERMISSION_DENIED -> R.string.online_lyrics_recovery_not_restored_permission
        EmbeddedLyricsRecoveryProblem.PLAYBACK_CONFLICT -> R.string.online_lyrics_recovery_not_restored_in_use
        EmbeddedLyricsRecoveryProblem.NOT_RECORDED -> R.string.online_lyrics_recovery_not_restored_not_recorded
    }
    OnlineLyricsRecoveryOutcome.RestoreFailed -> R.string.online_lyrics_recovery_restore_failed
    OnlineLyricsRecoveryOutcome.Exported -> R.string.online_lyrics_recovery_exported
    OnlineLyricsRecoveryOutcome.ExportFailed -> R.string.online_lyrics_recovery_export_failed
    OnlineLyricsRecoveryOutcome.Discarded -> R.string.online_lyrics_recovery_discarded
    OnlineLyricsRecoveryOutcome.DiscardFailed -> R.string.online_lyrics_recovery_discard_failed
}

internal fun recoveryOutcomeIsProblem(outcome: OnlineLyricsRecoveryOutcome): Boolean = when (outcome) {
    OnlineLyricsRecoveryOutcome.Restored, is OnlineLyricsRecoveryOutcome.AlreadyResolved,
    OnlineLyricsRecoveryOutcome.Exported, OnlineLyricsRecoveryOutcome.Discarded -> false
    else -> true
}
