package io.github.rsgarrido.sazanami.data

/**
 * What a batch of metadata writes holds for as long as it is under way, so that the process has only
 * one of them, whichever editor it was started from. It is taken in one step, before anything of the
 * batch is marked, asked for or shown, and whoever finds it taken starts nothing. A batch keeps it
 * while it waits for access, settles its last file after it was stopped, and has the library follow.
 *
 * Writes to a single file neither need nor mind it. What protects a file is its lock, its journal and
 * the revision that was reviewed, in a batch as well.
 */
internal class BatchMetadataSlot {
    private var holder: String? = null

    @get:Synchronized
    val isTaken: Boolean get() = holder != null

    /** Takes it for the batch [operationId]. False, and nothing changes, while any batch has it. */
    @Synchronized
    fun take(operationId: String): Boolean {
        if (holder != null) return false
        holder = operationId
        return true
    }

    /** Gives it back, if it is the batch [operationId] that has it. */
    @Synchronized
    fun release(operationId: String) {
        if (holder == operationId) holder = null
    }
}
