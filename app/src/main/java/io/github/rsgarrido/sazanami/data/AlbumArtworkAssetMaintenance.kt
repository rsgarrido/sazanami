package io.github.rsgarrido.sazanami.data

import android.util.Log
import io.github.rsgarrido.sazanami.data.visual.VisualAssetOwnerType
import java.io.File
import java.util.concurrent.atomic.AtomicBoolean
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

/**
 * Album artwork asset references that a writer is creating and has not yet committed (or
 * released): an import of a new side, or a backup restore staging its assets. Shared by every
 * writer in this process. Orphan maintenance never deletes a leased reference.
 *
 * A writer leases its reference before it creates any file for it, and releases it only after
 * its database commit (when the row protects the asset) or after deleting the asset.
 */
object AlbumArtworkAssetLeases {
    private val leased = mutableMapOf<String, Int>()

    @Synchronized
    fun acquire(reference: String) {
        leased[reference] = (leased[reference] ?: 0) + 1
    }

    @Synchronized
    fun release(reference: String) {
        val count = leased[reference] ?: return
        if (count <= 1) leased.remove(reference) else leased[reference] = count - 1
    }

    @Synchronized
    fun isLeased(reference: String): Boolean = reference in leased
}

/** What one maintenance pass did. */
data class AlbumArtworkMaintenanceReport(
    val deleted: Int,
    /** Unreferenced assets left in place because they are too recent or currently leased. */
    val deferred: Int,
    /** Deletions that failed; they are tried again by a later pass. */
    val failed: Int
) {
    companion object {
        val NOTHING = AlbumArtworkMaintenanceReport(0, 0, 0)
    }
}

/**
 * Conservative cleanup of app-managed album artwork assets that no stored assignment refers to,
 * for example the asset of a replacement whose deletion failed, or what an interrupted import or
 * restore left behind.
 *
 * Only the two album artwork namespaces (`album-front`, `album-back`) of the app's private visual
 * asset store are examined, and only entries this app names itself: published asset directories
 * (`album-<side>-<owner key>-<digits>.image`) and interrupted staging directories
 * (`.album-<side>-<owner key>-<digits>.image-<digits>.tmp`) under a valid owner key. Anything
 * else (artist pictures, playlist artwork, unknown files, the user's music files, embedded
 * pictures or folder images) is never examined, let alone deleted.
 *
 * An entry is deleted only when all of these hold:
 * - it is older than [minimumAgeMillis] (no import or restore takes that long);
 * - its reference is not leased ([AlbumArtworkAssetLeases]): checked before the stored
 *   references are read, so a writer that committed and released has its row read;
 * - no stored assignment refers to it, active or dormant, of any side or identity version,
 *   including rows whose descriptor or provenance cannot be read.
 *
 * A failed deletion is counted and left for a later pass. Run it off the main thread and outside
 * startup's critical path; passes never overlap.
 */
class AlbumArtworkAssetMaintenance(
    private val visualAssetRoot: File,
    /** Every asset reference any stored album artwork row names; throws if it cannot be read. */
    private val storedReferences: suspend () -> Set<String>,
    private val leases: AlbumArtworkAssetLeases = AlbumArtworkAssetLeases,
    private val now: () -> Long = System::currentTimeMillis,
    private val minimumAgeMillis: Long = DEFAULT_MINIMUM_AGE_MILLIS,
    private val deleteDirectory: (File) -> Boolean = { it.deleteRecursively() },
    private val warn: (String, Throwable?) -> Unit = { message, failure -> Log.w(LOG_TAG, message, failure) }
) {
    suspend fun run(): AlbumArtworkMaintenanceReport = passes.withLock {
        val candidates = AlbumArtworkSide.entries.flatMap { side -> candidatesOf(side.visualAssetOwnerType) }
        if (candidates.isEmpty()) return@withLock AlbumArtworkMaintenanceReport.NOTHING
        var deferred = 0
        // Leases first, then the stored references (see the class documentation for why).
        val unleased = candidates.filter { candidate ->
            val leased = leases.isLeased(candidate.reference)
            if (leased) deferred++
            !leased
        }
        val stored = try {
            storedReferences()
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (failure: Exception) {
            warn("Album artwork maintenance skipped: assignments could not be read", failure)
            return@withLock AlbumArtworkMaintenanceReport(0, candidates.size, 0)
        }
        var deleted = 0
        var failed = 0
        unleased.forEach { candidate ->
            currentCoroutineContext().ensureActive()
            if (candidate.reference in stored) return@forEach
            if (leases.isLeased(candidate.reference)) {
                deferred++
                return@forEach
            }
            if (runCatching { deleteDirectory(candidate.directory) }.getOrDefault(false) && !candidate.directory.exists()) {
                deleted++
                candidate.directory.parentFile
                    ?.takeIf { it.isDirectory && it.list().isNullOrEmpty() }
                    ?.delete()
            } else {
                failed++
                warn("An unassigned album artwork asset could not be deleted; it will be tried again", null)
            }
        }
        AlbumArtworkMaintenanceReport(deleted, deferred, failed)
    }

    private data class Candidate(val directory: File, val reference: String)

    /** Unreferenced-looking entries of one namespace old enough to consider; nothing else is listed. */
    private fun candidatesOf(ownerType: VisualAssetOwnerType): List<Candidate> {
        val namespace = File(visualAssetRoot, ownerType.cacheNamespace)
        val owners = namespace.listFiles()?.filter { it.isDirectory && AlbumArtworkIdentities.isOwnerKey(it.name) }.orEmpty()
        val cutoff = now() - minimumAgeMillis
        return owners.flatMap { owner ->
            owner.listFiles().orEmpty().mapNotNull { entry ->
                if (!entry.isDirectory) return@mapNotNull null
                val reference = referenceOf(ownerType, owner.name, entry.name) ?: return@mapNotNull null
                if (newestModification(entry) > cutoff) return@mapNotNull null
                Candidate(entry, reference)
            }
        }
    }

    private fun newestModification(directory: File): Long =
        maxOf(directory.lastModified(), directory.listFiles().orEmpty().maxOfOrNull(File::lastModified) ?: 0L)

    companion object {
        private const val LOG_TAG = "AlbumArtworkMaintenance"
        const val DEFAULT_MINIMUM_AGE_MILLIS = 6L * 60L * 60L * 1000L

        /** How long after the library starts the process's maintenance pass runs. */
        const val PROCESS_PASS_DELAY_MILLIS = 2L * 60L * 1000L
        private val passes = Mutex()
        private val processPassClaimed = AtomicBoolean(false)

        /** True exactly once per process: the scheduled pass runs at most once per launch. */
        fun claimProcessPass(): Boolean = processPassClaimed.compareAndSet(false, true)

        /**
         * The asset reference an entry named [name] in [ownerKey]'s directory of [ownerType] stands
         * for: itself for a published asset, the reference being staged for an interrupted staging
         * directory; null for any name this app does not create there.
         */
        internal fun referenceOf(ownerType: VisualAssetOwnerType, ownerKey: String, name: String): String? {
            val published = Regex.escape("${ownerType.cacheNamespace}-$ownerKey-") + "[0-9]+\\.image"
            if (Regex(published).matches(name)) return name
            val staging = Regex("\\.(" + published + ")-[0-9]+\\.tmp")
            return staging.matchEntire(name)?.groupValues?.get(1)
        }
    }
}
