package io.github.rsgarrido.sazanami.online.metadatabatch

import io.github.rsgarrido.sazanami.data.BatchPostWriteStageStatus
import io.github.rsgarrido.sazanami.data.MetadataWritePhase
import io.github.rsgarrido.sazanami.data.MetadataWriteTimings
import io.github.rsgarrido.sazanami.data.Song

/** What became of one confirmed file. Each has exactly one, which later events do not change. */
internal enum class OnlineMetadataBatchOutcome {
    /** Everything confirmed for it was written and verified in the file itself. */
    WRITTEN,

    /** The file already held exactly these values; it was not touched. */
    UNCHANGED,

    /** It is being played, or prepared to be. Not modified. */
    IN_USE,

    /** The user or the system did not allow it to be changed. Not modified. */
    PERMISSION_DENIED,

    /** It is no longer the file, or not for the values, that were reviewed. Not modified. */
    STALE,

    /** The library or the storage no longer has it. */
    MISSING,

    /** It cannot be written without risking something else in it, or cannot hold a value. Not modified. */
    UNSUPPORTED,

    /** Writing failed; the original bytes were written back and verified. */
    RESTORED,

    /** The change could not be prepared. Not modified. */
    FAILED,

    /** A write to it could not be settled, be it this one or one before, and is kept for recovery. */
    RECOVERY_REQUIRED,

    /** The batch ended before its turn, or before it was written. Not modified. */
    NOT_PROCESSED
}

/** Why a batch ended with files left that it did not process. */
internal enum class OnlineMetadataBatchStop {
    /** The user stopped it, or closed the app's interface before it had begun. */
    CANCELLED,

    /** Online metadata was turned off, or its results were withdrawn otherwise. */
    NOT_AUTHORIZED,

    /** Something that was confirmed changed before it had begun. */
    STALE_REVIEW,

    /** A file could neither be written nor restored. Nothing more is written until that is looked into. */
    RECOVERY_REQUIRED,

    /** Something failed that no file explains. */
    FAILED
}

/** Files the system has to be asked for access to in one request: exactly these, all of them confirmed. */
internal class OnlineMetadataBatchAccess(
    /** The batch, and which of its [groups] this is. An answer has to name both. */
    val id: String,
    val group: Int,
    val groups: Int,
    val songs: List<Song>
) {
    override fun toString(): String = "OnlineMetadataBatchAccess(${group + 1} of $groups, ${songs.size} files)"
}

/** How far a batch is. Every file counts once as soon as its outcome is known. */
internal class OnlineMetadataBatchProgress(
    val total: Int,
    val outcomes: Map<OnlineMetadataBatchOutcome, Int>,
    /** The file that is prepared or written; null between files and once the library is brought in line. */
    val current: Song?,
    val phase: MetadataWritePhase,
    /** No other file is begun any more; the current one is still settled. */
    val isStopping: Boolean
) {
    val completed: Int = outcomes.values.sum()

    /** Never includes a path or a title. */
    override fun toString(): String = "OnlineMetadataBatchProgress($completed of $total, $phase, stopping=$isStopping)"
}

/** How the library followed what was written, which says nothing against any file's outcome. */
internal data class OnlineMetadataBatchPublication(
    /** Whether the system read the files again. */
    val scan: BatchPostWriteStageStatus,
    /** Whether the library, and all that refers to its songs, was brought in line with them. */
    val refresh: BatchPostWriteStageStatus
) {
    val isIncomplete: Boolean get() = listOf(scan, refresh).any { it !in DONE }

    companion object {
        private val DONE = setOf(BatchPostWriteStageStatus.SUCCESS, BatchPostWriteStageStatus.NOT_REQUIRED)

        /** No file was changed. */
        val NOT_REQUIRED = OnlineMetadataBatchPublication(BatchPostWriteStageStatus.NOT_REQUIRED, BatchPostWriteStageStatus.NOT_REQUIRED)
    }
}

internal class OnlineMetadataBatchFile(val song: Song, val outcome: OnlineMetadataBatchOutcome) {
    /** Written, or written back: the library has to read it again. */
    val isSettled: Boolean
        get() = outcome == OnlineMetadataBatchOutcome.WRITTEN || outcome == OnlineMetadataBatchOutcome.RESTORED

    override fun toString(): String = "OnlineMetadataBatchFile($outcome)"
}

/** What became of a confirmed batch. Holds nothing of what was proposed, and nothing of the interface it came from. */
internal class OnlineMetadataBatchReport(
    val id: String,
    /** Every confirmed file once, in the order of the review. */
    val files: List<OnlineMetadataBatchFile>,
    /** Null when every file was processed, whatever became of it. */
    val stop: OnlineMetadataBatchStop?,
    val publication: OnlineMetadataBatchPublication,
    val timings: MetadataWriteTimings
) {
    val outcomes: Map<OnlineMetadataBatchOutcome, Int> = files.groupingBy { it.outcome }.eachCount()

    /** What the library has to follow. */
    val settled: List<Song> get() = files.filter { it.isSettled }.map { it.song }

    fun published(publication: OnlineMetadataBatchPublication) = OnlineMetadataBatchReport(id, files, stop, publication, timings)

    override fun toString(): String = "OnlineMetadataBatchReport($outcomes, stop=$stop, $publication)"
}

/** The one batch of this process, and what became of the last. */
internal sealed interface OnlineMetadataBatchState {
    data object Idle : OnlineMetadataBatchState

    /** A confirmed batch that has changed nothing yet. [wasRequested] once a screen took the request to the system. */
    data class AwaitingAccess(val access: OnlineMetadataBatchAccess, val wasRequested: Boolean) : OnlineMetadataBatchState

    data class Running(val id: String, val progress: OnlineMetadataBatchProgress) : OnlineMetadataBatchState

    /** [isRefreshing] while the library is asked to follow once more. No file is written for that. */
    data class Ended(val report: OnlineMetadataBatchReport, val isRefreshing: Boolean = false) : OnlineMetadataBatchState
}
