package io.github.rsgarrido.sazanami.online

import android.content.Context
import java.io.File
import java.io.FileOutputStream
import java.io.IOException

/** Revocations recorded durably but possibly not yet reflected in stored consent. */
internal data class OnlineRevocationMarks(
    val master: Boolean = false,
    val features: Set<OnlineFeature> = emptySet()
)

/**
 * Fail-closed record of revocations, written before stored consent is changed. A mark can only
 * deny access: it never grants anything, its absence never grants anything, and it is removed only
 * after stored consent no longer needs it (the revocation was saved) or after an explicit,
 * successfully saved re-enable. If stored consent cannot be updated, the mark still keeps access
 * revoked after a restart.
 *
 * Every method may throw [IOException]; callers treat a failed read as "everything revoked".
 */
internal interface OnlineRevocationJournal {
    fun read(): OnlineRevocationMarks

    fun recordMaster()

    fun recordFeatures(features: Set<OnlineFeature>)

    fun clearMaster()

    fun clearFeature(feature: OnlineFeature)

    /** Removes every mark, including marks this version does not recognize. */
    fun clearAll()

    /**
     * No durable marks: recording always fails, so a revocation whose consent write fails is
     * reported as not saved. Never use it for the application's policy.
     */
    object Unavailable : OnlineRevocationJournal {
        override fun read() = OnlineRevocationMarks()
        override fun recordMaster() = throw IOException("No revocation journal")
        override fun recordFeatures(features: Set<OnlineFeature>) = throw IOException("No revocation journal")
        override fun clearMaster() = Unit
        override fun clearFeature(feature: OnlineFeature) = Unit
        override fun clearAll() = Unit
    }
}

/**
 * One empty file per revoked scope inside [directory]. Creating or deleting a small file needs
 * far less than rewriting the consent store, so it usually still succeeds when that write fails.
 * Each mark is synced to disk before it is considered recorded.
 *
 * The directory lives in [Context.getNoBackupFilesDir], which Android excludes from cloud backup
 * and device transfer; a restored mark could in any case only deny access.
 */
internal class FileOnlineRevocationJournal(private val directory: File) : OnlineRevocationJournal {

    override fun read(): OnlineRevocationMarks {
        if (!directory.exists()) return OnlineRevocationMarks()
        val names = directory.list() ?: throw IOException("Cannot read online revocation marks")
        return OnlineRevocationMarks(
            master = MASTER in names,
            features = OnlineFeature.entries.filterTo(linkedSetOf()) { featureName(it) in names }
        )
    }

    override fun recordMaster() = record(MASTER)

    override fun recordFeatures(features: Set<OnlineFeature>) = features.forEach { record(featureName(it)) }

    override fun clearMaster() = delete(File(directory, MASTER))

    override fun clearFeature(feature: OnlineFeature) = delete(File(directory, featureName(feature)))

    override fun clearAll() {
        if (!directory.exists()) return
        val marks = directory.listFiles() ?: throw IOException("Cannot read online revocation marks")
        marks.filter { it.name == MASTER || it.name.startsWith(FEATURE_PREFIX) }.forEach(::delete)
    }

    private fun record(name: String) {
        if (!directory.isDirectory && !directory.mkdirs()) throw IOException("Cannot create the revocation directory")
        FileOutputStream(File(directory, name)).use { output ->
            output.write(MARK_CONTENT)
            output.fd.sync()
        }
    }

    private fun delete(file: File) {
        if (!file.delete() && file.exists()) throw IOException("Cannot remove an online revocation mark")
    }

    companion object {
        const val DIRECTORY_NAME = "online_revocations"
        private const val MASTER = "master"
        private const val FEATURE_PREFIX = "feature_"
        private const val MARK_CONTENT = 1

        private fun featureName(feature: OnlineFeature) = FEATURE_PREFIX + feature.storageId

        fun directory(context: Context, name: String = DIRECTORY_NAME): File =
            File(context.applicationContext.noBackupFilesDir, name)
    }
}
