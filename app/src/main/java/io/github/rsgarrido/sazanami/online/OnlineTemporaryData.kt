package io.github.rsgarrido.sazanami.online

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * Disposable online data: cached search results and staged downloads the user has not saved.
 * Persistent assets (accepted lyrics, artwork, artist pictures, metadata) are never part of it.
 */
internal interface OnlineTemporaryData {
    /** Never initializes online infrastructure just to answer. */
    fun hasData(): Boolean

    /** Returns false if some temporary data could not be removed. */
    suspend fun clear(): Boolean
}

/**
 * Disposable online results held outside the operation manager, such as a search session's
 * in-memory candidates and previews. A registered holder is cleared together with the rest of
 * the temporary data, and pruned whenever authorization changes. Content the user has saved is
 * never held here.
 *
 * Called from any thread, never while the manager holds a lock; implementations must be
 * thread-safe, quick, and must not call back into the manager's registration.
 */
internal interface OnlineTemporaryDataHolder {
    fun hasTemporaryData(): Boolean

    /** Discards everything held and cancels the work that would produce more. */
    fun clearTemporaryData()

    /** Discards whatever was obtained under authorization that has since ended. */
    fun pruneTemporaryData()
}

/** Reads the operation manager only if it already exists; otherwise nothing has been held. */
internal class OperationManagerTemporaryData(
    private val manager: () -> OnlineOperationManager? = OnlineOperationManager::peekInstance
) : OnlineTemporaryData {
    override fun hasData(): Boolean = manager()?.hasTemporaryData == true

    override suspend fun clear(): Boolean {
        val current = manager() ?: return true
        return withContext(Dispatchers.IO) { current.clearTemporaryData() }
    }
}

/** Queued and running operations. Never creates the operation manager: none means nothing ran. */
internal fun peekOnlineOperationActivity(): OnlineOperationActivity =
    OnlineOperationManager.peekInstance()?.activity?.value ?: OnlineOperationActivity(pending = 0, active = 0)
