package io.github.rsgarrido.sazanami.data

import android.content.Context
import android.media.MediaScannerConnection
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withTimeoutOrNull
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.util.concurrent.atomic.AtomicInteger
import kotlin.coroutines.resume

/**
 * One empty file for each batch under way, named by its id, so that no batch can overwrite or clear
 * the mark of another. What an earlier process left is told whichever editor it was of: which files
 * it had written is as uncertain, and none of it is ever begun again.
 *
 * The directory lives in [Context.getNoBackupFilesDir], which Android excludes from cloud backup and
 * device transfer: a mark says something of this installation's writes only.
 */
internal class FileBatchInterruptionStore(context: Context) : BatchInterruptionStore {
    private val directory = File(context.applicationContext.noBackupFilesDir, DIRECTORY_NAME)

    /**
     * Where earlier versions kept their one mark. It is told and cleared as before, and never set again.
     * The backup rules exclude it, which also keeps it from being restored from a backup they made.
     */
    private val earlier = context.applicationContext.getSharedPreferences(EARLIER_PREFERENCES, Context.MODE_PRIVATE)

    override fun interruptedOperationId(): String? =
        directory.list()?.minOrNull() ?: earlier.getString(EARLIER_KEY, null)

    override fun markActive(operationId: String) {
        if (!directory.isDirectory && !directory.mkdirs()) throw IOException("Cannot create the batch directory")
        // Synced before any write can begin so process death cannot hide an interrupted batch.
        FileOutputStream(File(directory, operationId)).use { it.fd.sync() }
    }

    override fun clear(operationId: String) {
        File(directory, operationId).delete()
        if (earlier.getString(EARLIER_KEY, null) == operationId) earlier.edit().remove(EARLIER_KEY).apply()
    }

    companion object {
        const val DIRECTORY_NAME = "batch_interruptions"
        const val EARLIER_PREFERENCES = "batch_metadata_recovery"
        const val EARLIER_KEY = "active_operation_id"
    }
}

internal suspend fun scanBatchMetadataFiles(context: Context, songs: List<Song>): BatchPostWriteStageResult =
    scanMusicFiles(context, songs.map(Song::filePath))

/** Has MediaStore read the files at [paths] again, and waits for its answers. */
internal suspend fun scanMusicFiles(
    context: Context,
    paths: List<String>,
    timeoutMs: Long = DEFAULT_BATCH_SCAN_TIMEOUT_MS
): BatchPostWriteStageResult {
    if (paths.isEmpty()) return BatchPostWriteStageResult.NotRequired
    val completed = withTimeoutOrNull(timeoutMs) {
        suspendCancellableCoroutine { continuation ->
            val remaining = AtomicInteger(paths.size)
            MediaScannerConnection.scanFile(
                context.applicationContext,
                paths.toTypedArray(),
                null
            ) { _, _ ->
                if (remaining.decrementAndGet() == 0 && continuation.isActive) {
                    continuation.resume(Unit)
                }
            }
        }
    }
    return if (completed != null) {
        BatchPostWriteStageResult.Success
    } else {
        BatchPostWriteStageResult(
            BatchPostWriteStageStatus.TIMED_OUT,
            "MediaStore did not confirm every scan within ${timeoutMs / 1_000} seconds. " +
                "The metadata writes remain verified."
        )
    }
}

internal const val DEFAULT_BATCH_SCAN_TIMEOUT_MS = 15_000L
internal const val DEFAULT_BATCH_REFRESH_TIMEOUT_MS = 30_000L
