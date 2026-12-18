package io.github.rsgarrido.sazanami.online

import android.content.Context
import android.net.ConnectivityManager
import android.net.NetworkCapabilities

/** A snapshot of the active network. Null means the platform could not tell. */
data class OnlineNetworkState(
    val connected: Boolean?,
    val unmetered: Boolean?
) {
    companion object {
        val UNKNOWN = OnlineNetworkState(connected = null, unmetered = null)
    }
}

/** Injectable so the unmetered-only rule is testable without a real network. */
fun interface OnlineNetworkConditions {
    fun current(): OnlineNetworkState
}

/**
 * Decides whether a request may start on the current network. Fails closed: with unmetered-only
 * enabled, a metered *or unknown* network is refused.
 */
internal object OnlineNetworkGate {
    fun refusal(state: OnlineNetworkState, unmeteredOnly: Boolean): OnlineFailureReason? = when {
        state.connected == false -> OnlineFailureReason.OFFLINE
        unmeteredOnly && state.unmetered != true -> OnlineFailureReason.NETWORK_RESTRICTED
        else -> null
    }
}

/** Reads the default network's capabilities. Requires ACCESS_NETWORK_STATE. */
class AndroidOnlineNetworkConditions(context: Context) : OnlineNetworkConditions {
    private val connectivity = context.applicationContext.getSystemService(ConnectivityManager::class.java)

    override fun current(): OnlineNetworkState = try {
        val manager = connectivity ?: return OnlineNetworkState.UNKNOWN
        val network = manager.activeNetwork
            ?: return OnlineNetworkState(connected = false, unmetered = false)
        val capabilities = manager.getNetworkCapabilities(network) ?: return OnlineNetworkState.UNKNOWN
        OnlineNetworkState(
            connected = capabilities.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET),
            unmetered = capabilities.hasCapability(NetworkCapabilities.NET_CAPABILITY_NOT_METERED)
        )
    } catch (_: RuntimeException) {
        // SecurityException or a platform failure: report unknown, which unmetered-only refuses.
        OnlineNetworkState.UNKNOWN
    }
}
