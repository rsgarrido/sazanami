package io.github.rsgarrido.sazanami.ui.settings

import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import io.github.rsgarrido.sazanami.R
import io.github.rsgarrido.sazanami.online.OnlineConsentLoadStatus
import io.github.rsgarrido.sazanami.online.OnlineOperationActivity
import io.github.rsgarrido.sazanami.online.OnlineTemporaryData
import io.github.rsgarrido.sazanami.online.OperationManagerTemporaryData
import io.github.rsgarrido.sazanami.online.peekOnlineOperationActivity

internal enum class OnlineDiagnosticsStatus { LOADING, LOAD_FAILED, OFF, ON, REVIEW_REQUIRED, OFF_NOT_SAVED }

/**
 * Online status for Diagnostics. Only states and counts: never search terms, transmitted
 * metadata, URLs, hosts, network details or identifiers. Built from the shared settings state
 * and from peeks that never create the operation manager, transport or download staging.
 */
internal data class OnlineDiagnosticsState(
    val status: OnlineDiagnosticsStatus,
    val unmeteredOnly: Boolean,
    val enabledFeatureCount: Int,
    val availableFeatureCount: Int,
    val pendingOperations: Int,
    val activeOperations: Int,
    val hasTemporaryData: Boolean
)

internal fun onlineDiagnosticsState(
    settings: OnlineSettingsUiState,
    activity: OnlineOperationActivity,
    hasTemporaryData: Boolean
) = OnlineDiagnosticsState(
    status = when {
        settings.loadStatus == OnlineConsentLoadStatus.LOADING -> OnlineDiagnosticsStatus.LOADING
        settings.revocationNotSaved -> OnlineDiagnosticsStatus.OFF_NOT_SAVED
        settings.onlineEnabled -> OnlineDiagnosticsStatus.ON
        settings.loadStatus == OnlineConsentLoadStatus.FAILED -> OnlineDiagnosticsStatus.LOAD_FAILED
        settings.disclosureRenewalRequired -> OnlineDiagnosticsStatus.REVIEW_REQUIRED
        else -> OnlineDiagnosticsStatus.OFF
    },
    unmeteredOnly = settings.unmeteredOnly,
    enabledFeatureCount = settings.features.count { it.enabled },
    availableFeatureCount = settings.features.size,
    pendingOperations = activity.pending,
    activeOperations = activity.active,
    hasTemporaryData = hasTemporaryData
)

/** Lines for the copied (English) diagnostics summary. */
internal fun formatOnlineDiagnostics(state: OnlineDiagnosticsState): List<String> = listOf(
    "Online access: ${state.status.name.lowercase()}",
    "Online network: ${if (state.unmeteredOnly) "unmetered only" else "any"}",
    "Online features on / available: ${state.enabledFeatureCount} / ${state.availableFeatureCount}",
    "Online operations queued / active: ${state.pendingOperations} / ${state.activeOperations}",
    "Online temporary data: ${if (state.hasTemporaryData) "present" else "none"}"
)

/**
 * Current online diagnostics, refreshed with [refreshKey]. Reads the shared online settings
 * state (local storage only) and never starts online infrastructure.
 */
@Composable
internal fun rememberOnlineDiagnosticsState(
    refreshKey: Any,
    temporaryData: OnlineTemporaryData = remember { OperationManagerTemporaryData() }
): OnlineDiagnosticsState {
    val context = LocalContext.current
    val controller = remember(context.applicationContext) {
        OnlineSettingsController.shared(context.applicationContext)
    }
    val settings by controller.state.collectAsStateWithLifecycle()
    return remember(settings, refreshKey) {
        onlineDiagnosticsState(
            settings = settings,
            activity = peekOnlineOperationActivity(),
            hasTemporaryData = runCatching { temporaryData.hasData() }.getOrDefault(false)
        )
    }
}

@Composable
internal fun onlineDiagnosticsStatusText(status: OnlineDiagnosticsStatus): String = stringResource(
    when (status) {
        OnlineDiagnosticsStatus.LOADING -> R.string.online_settings_loading
        OnlineDiagnosticsStatus.LOAD_FAILED -> R.string.online_settings_load_failed
        OnlineDiagnosticsStatus.OFF -> R.string.online_settings_entry_off
        OnlineDiagnosticsStatus.ON -> R.string.online_settings_entry_on
        OnlineDiagnosticsStatus.REVIEW_REQUIRED -> R.string.online_settings_entry_review
        OnlineDiagnosticsStatus.OFF_NOT_SAVED -> R.string.online_settings_entry_not_saved
    }
)
