package io.github.rsgarrido.sazanami.ui.settings

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.OpenInNew
import androidx.compose.material.icons.filled.DeleteSweep
import androidx.compose.material.icons.filled.NetworkCheck
import androidx.compose.material.icons.filled.Public
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import io.github.rsgarrido.sazanami.R
import io.github.rsgarrido.sazanami.online.OnlineConsentLoadStatus
import io.github.rsgarrido.sazanami.online.OnlineFeature
import io.github.rsgarrido.sazanami.ui.AppShellIcons
import io.github.rsgarrido.sazanami.ui.readableContentWidth

/** The Settings entry that opens the online features page. */
@Composable
internal fun OnlineFeaturesSettingsSection(onOpen: () -> Unit, modifier: Modifier = Modifier) {
    val context = LocalContext.current
    val controller = remember(context.applicationContext) {
        OnlineSettingsController.shared(context.applicationContext)
    }
    val state by controller.state.collectAsStateWithLifecycle()
    OnlineFeaturesSettingsSectionContent(state, onOpen, modifier)
}

@Composable
internal fun OnlineFeaturesSettingsSectionContent(
    state: OnlineSettingsUiState,
    onOpen: () -> Unit,
    modifier: Modifier = Modifier
) {
    SettingsSection(
        title = stringResource(R.string.online_settings_section),
        description = stringResource(R.string.online_settings_section_description),
        icon = Icons.Filled.Public,
        modifier = modifier
    ) {
        SettingsRow(
            title = stringResource(R.string.online_settings_title),
            summary = stringResource(
                when {
                    state.revocationNotSaved -> R.string.online_settings_entry_not_saved
                    state.onlineEnabled -> R.string.online_settings_entry_on
                    state.disclosureRenewalRequired -> R.string.online_settings_entry_review
                    else -> R.string.online_settings_entry_off
                }
            ),
            icon = Icons.Filled.Public,
            onClick = onOpen,
            emphasizeSummary = state.onlineEnabled || state.revocationNotSaved || state.disclosureRenewalRequired,
            navigationContentDescription = stringResource(R.string.online_settings_open)
        )
    }
}

@Composable
internal fun OnlineFeaturesSettingsScreen(onBack: () -> Unit, modifier: Modifier = Modifier) {
    val context = LocalContext.current
    val controller = remember(context.applicationContext) {
        OnlineSettingsController.shared(context.applicationContext)
    }
    val state by controller.state.collectAsStateWithLifecycle()
    LaunchedEffect(controller) { controller.onScreenShown() }
    OnlineFeaturesSettingsContent(
        state = state,
        onBack = onBack,
        onEnable = { version -> controller.enable(version) },
        onDisable = controller::disable,
        onUnmeteredOnlyChanged = controller::setUnmeteredOnly,
        onFeatureChanged = controller::setFeatureEnabled,
        onClearTemporaryData = controller::clearTemporaryData,
        modifier = modifier
    )
}

/**
 * Stateless online settings. The switches show the effective authorization from [state] and never
 * keep their own consent: enabling only opens the disclosure, and only accepting it calls
 * [onEnable] with the version that was shown.
 */
@Composable
internal fun OnlineFeaturesSettingsContent(
    state: OnlineSettingsUiState,
    onBack: () -> Unit,
    onEnable: (disclosureVersion: Int) -> Unit,
    onDisable: () -> Unit,
    onUnmeteredOnlyChanged: (Boolean) -> Unit,
    modifier: Modifier = Modifier,
    onFeatureChanged: (OnlineFeature, Boolean) -> Unit = { _, _ -> },
    onClearTemporaryData: () -> Unit = {}
) {
    BackHandler(onBack = onBack)
    var requestedDisclosure by rememberSaveable { mutableStateOf<Int?>(null) }
    // A category's own disclosure: to accept before turning it on, or to read again once it is on.
    var requestedFeatureDisclosure by rememberSaveable { mutableStateOf<String?>(null) }
    val featureDisclosure = state.features.firstOrNull { it.setting.feature.storageId == requestedFeatureDisclosure }
        ?.takeIf { state.onlineEnabled && it.setting.disclosure != null }
    if (featureDisclosure != null) {
        val disclosure = checkNotNull(featureDisclosure.setting.disclosure)
        OnlineFeatureDisclosureDialog(
            disclosure = disclosure,
            developmentNoticeRes = featureDisclosure.setting.developmentNoticeRes,
            // Accepting is offered only while the category is off and can be turned on.
            onAccept = if (!featureDisclosure.enabled && !featureDisclosure.saving) {
                {
                    requestedFeatureDisclosure = null
                    onFeatureChanged(featureDisclosure.setting.feature, true)
                }
            } else null,
            onDismiss = { requestedFeatureDisclosure = null }
        )
    }
    // A disclosure that is no longer current, or no longer needed, is never accepted.
    val disclosure = requestedDisclosure?.takeIf {
        it == state.disclosureVersion && !state.onlineEnabled && OnlineDisclosureContent.pointsFor(it) != null
    }
    if (disclosure != null) {
        OnlineDisclosureDialog(
            version = disclosure,
            acceptEnabled = state.canChangeMaster,
            onAccept = {
                requestedDisclosure = null
                onEnable(disclosure)
            },
            onDismiss = { requestedDisclosure = null }
        )
    }

    Column(
        modifier
            .fillMaxSize()
            .background(MaterialTheme.colorScheme.background)
            .readableContentWidth()
            .verticalScroll(rememberScrollState())
    ) {
        SettingsSubpageHeader(stringResource(R.string.online_settings_title), onBack)

        SettingsSection(
            title = stringResource(R.string.online_settings_access_section),
            description = stringResource(R.string.online_settings_section_description),
            icon = Icons.Filled.Public
        ) {
            val masterLabel = stringResource(R.string.online_settings_master)
            SettingsRow(
                title = masterLabel,
                summary = stringResource(masterSummary(state)),
                summaryMaxLines = Int.MAX_VALUE,
                icon = Icons.Filled.Public,
                emphasizeSummary = state.onlineEnabled,
                trailingContent = {
                    Switch(
                        checked = state.onlineEnabled,
                        enabled = state.canChangeMaster,
                        onCheckedChange = { requested ->
                            if (requested) requestedDisclosure = state.disclosureVersion else onDisable()
                        },
                        modifier = Modifier.semantics { contentDescription = masterLabel }
                    )
                }
            )
            if (state.loadStatus == OnlineConsentLoadStatus.FAILED) {
                OnlineStatusText(R.string.online_settings_load_failed, error = true)
            }
            if (state.disclosureRenewalRequired) {
                OnlineStatusText(R.string.online_settings_disclosure_changed)
            }
            if (state.failure == OnlineSettingsFailure.ENABLE_FAILED) {
                OnlineStatusText(R.string.online_settings_enable_failed, error = true)
            }
            if (state.revocationNotSaved) {
                OnlineStatusText(R.string.online_settings_disable_not_saved, error = true)
                TextButton(
                    onClick = onDisable,
                    enabled = state.masterChange == null,
                    modifier = Modifier.padding(horizontal = 8.dp)
                ) {
                    Text(stringResource(R.string.online_settings_retry_save))
                }
            }
            if (state.features.isEmpty()) {
                SettingsFooterNote(stringResource(R.string.online_settings_no_features))
            }
        }

        if (state.onlineEnabled && state.features.isNotEmpty()) {
            SettingsSectionSpacer()
            SettingsSection(
                title = stringResource(R.string.online_settings_features_section),
                icon = AppShellIcons.Search
            ) {
                state.features.forEachIndexed { index, item ->
                    if (index > 0) SettingsDivider()
                    val label = stringResource(item.setting.titleRes)
                    SettingsRow(
                        title = label,
                        summary = stringResource(item.setting.summaryRes),
                        summaryMaxLines = Int.MAX_VALUE,
                        icon = AppShellIcons.Search,
                        trailingContent = {
                            Switch(
                                checked = item.enabled,
                                enabled = !item.saving || item.enabled,
                                onCheckedChange = { requested ->
                                    // Turning on needs the category's disclosure first; turning off never waits.
                                    if (requested && item.setting.disclosure != null) {
                                        requestedFeatureDisclosure = item.setting.feature.storageId
                                    } else {
                                        onFeatureChanged(item.setting.feature, requested)
                                    }
                                },
                                modifier = Modifier.semantics { contentDescription = label }
                            )
                        }
                    )
                    item.setting.developmentNoticeRes?.let { notice -> OnlineStatusText(notice) }
                    if (item.renewalRequired) OnlineStatusText(R.string.online_settings_feature_disclosure_changed)
                    if (item.setting.disclosure != null) {
                        TextButton(
                            onClick = { requestedFeatureDisclosure = item.setting.feature.storageId },
                            modifier = Modifier.padding(horizontal = 8.dp)
                        ) {
                            Text(stringResource(R.string.online_settings_feature_privacy, label))
                        }
                    }
                }
                if (state.failure == OnlineSettingsFailure.FEATURE_NOT_SAVED) {
                    OnlineStatusText(R.string.online_settings_save_failed, error = true)
                }
            }
        }

        if (state.onlineEnabled) {
            SettingsSectionSpacer()
            SettingsSection(
                title = stringResource(R.string.online_settings_network_section),
                icon = Icons.Filled.NetworkCheck
            ) {
                val unmeteredLabel = stringResource(R.string.online_settings_unmetered_only)
                SettingsRow(
                    title = unmeteredLabel,
                    summary = stringResource(R.string.online_settings_unmetered_only_summary),
                    summaryMaxLines = Int.MAX_VALUE,
                    icon = Icons.Filled.NetworkCheck,
                    trailingContent = {
                        Switch(
                            checked = state.unmeteredOnly,
                            enabled = !state.savingUnmetered,
                            onCheckedChange = onUnmeteredOnlyChanged,
                            modifier = Modifier.semantics { contentDescription = unmeteredLabel }
                        )
                    }
                )
                if (state.failure == OnlineSettingsFailure.NETWORK_NOT_SAVED) {
                    OnlineStatusText(R.string.online_settings_save_failed, error = true)
                }
            }
        }

        if (state.showTemporaryData) {
            SettingsSectionSpacer()
            SettingsSection(
                title = stringResource(R.string.online_settings_temporary_section),
                icon = Icons.Filled.DeleteSweep
            ) {
                if (state.hasTemporaryData || state.clearingTemporaryData ||
                    state.temporaryDataResult == OnlineTemporaryDataResult.FAILED
                ) {
                    SettingsRow(
                        title = stringResource(R.string.online_settings_temporary_title),
                        summary = stringResource(R.string.online_settings_temporary_summary),
                        summaryMaxLines = Int.MAX_VALUE,
                        icon = Icons.Filled.DeleteSweep,
                        trailingContent = {
                            TextButton(
                                onClick = onClearTemporaryData,
                                enabled = !state.clearingTemporaryData
                            ) {
                                Text(
                                    stringResource(
                                        if (state.clearingTemporaryData) {
                                            R.string.online_settings_temporary_clearing
                                        } else {
                                            R.string.online_settings_temporary_clear
                                        }
                                    )
                                )
                            }
                        }
                    )
                }
                when (state.temporaryDataResult) {
                    OnlineTemporaryDataResult.CLEARED -> OnlineStatusText(R.string.online_settings_temporary_cleared)
                    OnlineTemporaryDataResult.FAILED ->
                        OnlineStatusText(R.string.online_settings_temporary_failed, error = true)
                    null -> Unit
                }
            }
        }

        Spacer(Modifier.height(32.dp))
    }
}

private fun masterSummary(state: OnlineSettingsUiState): Int = when {
    state.loadStatus == OnlineConsentLoadStatus.LOADING -> R.string.online_settings_loading
    state.masterChange == OnlineMasterChange.ENABLING -> R.string.online_settings_turning_on
    state.masterChange == OnlineMasterChange.DISABLING -> R.string.online_settings_turning_off
    state.onlineEnabled -> R.string.online_settings_master_on
    else -> R.string.online_settings_master_off
}

@Composable
private fun OnlineDisclosureDialog(
    version: Int,
    acceptEnabled: Boolean,
    onAccept: () -> Unit,
    onDismiss: () -> Unit
) {
    val points = OnlineDisclosureContent.pointsFor(version) ?: return
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.online_disclosure_title)) },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState())) {
                Text(
                    text = stringResource(R.string.online_disclosure_intro),
                    style = MaterialTheme.typography.bodyMedium
                )
                points.forEach { point ->
                    Row(Modifier.fillMaxWidth().padding(top = 10.dp)) {
                        Text(
                            text = "\u2022",
                            style = MaterialTheme.typography.bodyMedium,
                            modifier = Modifier.clearAndSetSemantics {}
                        )
                        Spacer(Modifier.width(8.dp))
                        Text(text = stringResource(point), style = MaterialTheme.typography.bodyMedium)
                    }
                }
            }
        },
        confirmButton = {
            TextButton(onClick = onAccept, enabled = acceptEnabled) {
                Text(stringResource(R.string.online_disclosure_accept))
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text(stringResource(R.string.online_disclosure_decline))
            }
        }
    )
}

/** A category's provider disclosure. Without [onAccept] it is shown for reading only. */
@Composable
private fun OnlineFeatureDisclosureDialog(
    disclosure: OnlineFeatureDisclosure,
    developmentNoticeRes: Int?,
    onAccept: (() -> Unit)?,
    onDismiss: () -> Unit
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(disclosure.titleRes)) },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState())) {
                developmentNoticeRes?.let { notice ->
                    Text(
                        text = stringResource(notice),
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.error,
                        modifier = Modifier.padding(bottom = 6.dp)
                    )
                }
                disclosure.points.forEachIndexed { index, point ->
                    Row(Modifier.fillMaxWidth().padding(top = if (index == 0) 0.dp else 10.dp)) {
                        Text(
                            text = "\u2022",
                            style = MaterialTheme.typography.bodyMedium,
                            modifier = Modifier.clearAndSetSemantics {}
                        )
                        Spacer(Modifier.width(8.dp))
                        Text(text = stringResource(point), style = MaterialTheme.typography.bodyMedium)
                    }
                }
                disclosure.privacyPolicies.forEach { policy ->
                    val context = LocalContext.current
                    // Opened in the user's browser only on request; nothing is fetched by the app.
                    TextButton(
                        onClick = { openSettingsUrl(context, policy.url) },
                        modifier = Modifier.padding(top = 6.dp)
                    ) {
                        Text(stringResource(policy.labelRes))
                        Spacer(Modifier.width(6.dp))
                        Icon(Icons.AutoMirrored.Filled.OpenInNew, contentDescription = null, modifier = Modifier.size(18.dp))
                    }
                }
            }
        },
        confirmButton = {
            if (onAccept != null) {
                TextButton(onClick = onAccept) { Text(stringResource(R.string.online_disclosure_accept)) }
            } else {
                TextButton(onClick = onDismiss) { Text(stringResource(R.string.common_close)) }
            }
        },
        dismissButton = if (onAccept != null) {
            { TextButton(onClick = onDismiss) { Text(stringResource(R.string.online_disclosure_decline)) } }
        } else null
    )
}

@Composable
private fun OnlineStatusText(text: Int, error: Boolean = false) {
    Text(
        text = stringResource(text),
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 18.dp, vertical = 8.dp)
            .semantics { liveRegion = LiveRegionMode.Polite },
        color = if (error) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant,
        style = MaterialTheme.typography.bodySmall
    )
}
