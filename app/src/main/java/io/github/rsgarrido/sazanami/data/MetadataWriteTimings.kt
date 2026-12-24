package io.github.rsgarrido.sazanami.data

import android.util.Log
import io.github.rsgarrido.sazanami.BuildConfig

/** What a change of music files is busy with, which is also what its time is counted by. */
internal enum class MetadataWritePhase {
    /** Finding and reading a file, and editing and verifying a private copy of it. The file itself is not changed. */
    PREPARING,

    /** Writing one file, and verifying or restoring it. It is settled before anything else happens. */
    COMMITTING,

    /** Having the system and the library read the changed files again. */
    PUBLISHING
}

/** How long each phase took for [files], of which [settled] were written or restored. Never says which files. */
internal data class MetadataWriteTimings(
    val files: Int,
    val settled: Int,
    val preparingMillis: Long,
    val committingMillis: Long,
    val publishingMillis: Long
) {
    override fun toString(): String =
        "files=$files settled=$settled preparingMs=$preparingMillis committingMs=$committingMillis publishingMs=$publishingMillis"
}

/** Adds up the time spent in each phase, of which there is one at a time. */
internal class MetadataWriteClock(private val nanoTime: () -> Long = System::nanoTime) {
    private val spent = LongArray(MetadataWritePhase.entries.size)
    private var phase: MetadataWritePhase? = null
    private var since = 0L

    /** Ends the phase before, if any; null begins none. */
    @Synchronized
    fun enter(next: MetadataWritePhase?) {
        val now = nanoTime()
        phase?.let { spent[it.ordinal] += now - since }
        phase = next
        since = now
    }

    /** Of the phases that ended. */
    @Synchronized
    fun timings(files: Int, settled: Int): MetadataWriteTimings {
        fun millis(phase: MetadataWritePhase) = spent[phase.ordinal] / 1_000_000L
        return MetadataWriteTimings(
            files, settled, millis(MetadataWritePhase.PREPARING), millis(MetadataWritePhase.COMMITTING), millis(MetadataWritePhase.PUBLISHING)
        )
    }
}

/** In debug builds, beside the library's own durations and as they are: numbers only, and nothing of the files. */
internal fun logMetadataWriteTimings(timings: MetadataWriteTimings) {
    if (BuildConfig.DEBUG) Log.d("LibraryTiming", "metadata-write $timings")
}
