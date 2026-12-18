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
