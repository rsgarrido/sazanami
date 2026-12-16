package io.github.rsgarrido.sazanami.ui.settings

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import io.github.rsgarrido.sazanami.R
import io.github.rsgarrido.sazanami.BuildConfig
import io.github.rsgarrido.sazanami.data.preferences.AppPreferencesRepository
import io.github.rsgarrido.sazanami.player.IntegratedDirectPlaybackBridge
import io.github.rsgarrido.sazanami.player.IntegratedDirectPhase
import io.github.rsgarrido.sazanami.player.IntegratedDirectPlaybackState
import io.github.rsgarrido.sazanami.player.DirectOutputSwitch
import io.github.rsgarrido.sazanami.player.UsbActivationRestoration
import io.github.rsgarrido.sazanami.player.usb.UsbTelemetryCaptureOutcome
import io.github.rsgarrido.sazanami.player.usb.integratedCandidate
import io.github.rsgarrido.sazanami.player.usb.UsbAudioDiagnosticBridge
import io.github.rsgarrido.sazanami.player.usb.UsbAudioDiagnosticState
import io.github.rsgarrido.sazanami.player.usb.UsbAudioDiagnosticReport
import io.github.rsgarrido.sazanami.player.usb.UsbTransportTelemetryBridge
import kotlinx.coroutines.launch
import io.github.rsgarrido.sazanami.player.usb.UsbAudioDiagnosticStatus
import io.github.rsgarrido.sazanami.player.usb.UsbClockDiagnosticPhase
import io.github.rsgarrido.sazanami.player.usb.UsbFsProbeStatus
import io.github.rsgarrido.sazanami.player.usb.UsbForcedPhase
import io.github.rsgarrido.sazanami.player.usb.UsbKernelBindingRecovery
import io.github.rsgarrido.sazanami.player.usb.UsbFrameworkEnumerationRecovery
import io.github.rsgarrido.sazanami.player.usb.UsbConfigurationPhase
import io.github.rsgarrido.sazanami.player.usb.UsbConfigurationRestorationStatus
import io.github.rsgarrido.sazanami.player.usb.UsbSilentPhase
import io.github.rsgarrido.sazanami.player.usb.UsbPcmDiagnosticMode
import io.github.rsgarrido.sazanami.player.usb.pcmHashHex
import io.github.rsgarrido.sazanami.player.usb.usbHex
import io.github.rsgarrido.sazanami.player.bitperfect.flac.FlacVerificationController
import io.github.rsgarrido.sazanami.player.bitperfect.flac.FlacVerificationReport

/** Presentation only. Receivers, connection ownership, parsing and commands live in player/usb. */
@Composable
internal fun UsbAudioDiagnosticsSection() {
    val state by UsbAudioDiagnosticBridge.state.collectAsStateWithLifecycle()
    val telemetry by UsbTransportTelemetryBridge.state.collectAsStateWithLifecycle()
    val output by IntegratedDirectPlaybackBridge.state.collectAsStateWithLifecycle()
    val latest by IntegratedDirectPlaybackBridge.latestAttempt.collectAsStateWithLifecycle()
    val context = LocalContext.current
    val diagnosticsTitle = stringResource(R.string.usb_diagnostics_title)
    val preferences = remember(context.applicationContext) { AppPreferencesRepository.getInstance(context.applicationContext) }
    val preferenceState by preferences.state.collectAsStateWithLifecycle()
    val scope = rememberCoroutineScope()
    var advanced by remember { mutableStateOf(false) }
    var legacy by remember { mutableStateOf(false) }
    var capturing by remember { mutableStateOf(false) }
    var message by remember { mutableStateOf<Int?>(null) }
    val report = remember(state, telemetry) { UsbAudioDiagnosticReport.format(state, includeRaw = false, includeLegacy = false) }
    val status = usbDirectDiagnosticStatus(state, output, preferenceState.experimentalUsbDirectEnabled)
    HorizontalDivider(modifier = Modifier.padding(vertical = 8.dp))
    Column(modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text(stringResource(R.string.usb_diagnostics_current_title), style = MaterialTheme.typography.titleMedium)
        Text(stringResource(status), modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite })
        state.selectedDevice?.let { selected ->
            Text(stringResource(R.string.usb_diagnostics_device, selected.product ?: stringResource(R.string.usb_diagnostics_unnamed)))
            Text(stringResource(if (selected.hasPermission) R.string.usb_diagnostics_permission_granted else R.string.usb_diagnostics_permission_missing))
        }
        Text(stringResource(R.string.usb_diagnostics_supported_formats), style = MaterialTheme.typography.bodySmall)
        Text(stringResource(R.string.usb_diagnostics_summary_note), style = MaterialTheme.typography.bodySmall)
        if (latest != null || telemetry.snapshot != null) {
            Text(stringResource(R.string.usb_diagnostics_retained), style = MaterialTheme.typography.bodySmall)
        }
        OutlinedButton(onClick = { advanced = !advanced }, modifier = Modifier.fillMaxWidth()) {
            Text(stringResource(if (advanced) R.string.usb_diagnostics_hide_details else R.string.usb_diagnostics_advanced))
        }
        if (advanced) {
            OutlinedButton(onClick = {
                capturing = true
                scope.launch {
                    try { message = usbTelemetryCaptureMessage(UsbTransportTelemetryBridge.captureResult().outcome) }
                    finally { capturing = false }
                }
            }, enabled = !capturing, modifier = Modifier.fillMaxWidth()) {
                Text(stringResource(R.string.usb_diagnostics_capture_live))
            }
            OutlinedButton(onClick = {
                capturing = true
                scope.launch {
                    try {
                        UsbTransportTelemetryBridge.capture()
                        val copied = runCatching {
                            val clipboard = context.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
                            if (clipboard == null) false else {
                                clipboard.setPrimaryClip(ClipData.newPlainText(diagnosticsTitle,
                                    UsbAudioDiagnosticReport.format(UsbAudioDiagnosticBridge.state.value, includeLegacy = false)))
                                true
                            }
                        }.getOrDefault(false)
                        message = if (copied) R.string.usb_diagnostics_copied else R.string.usb_diagnostics_copy_failed
                    } finally { capturing = false }
                }
            }, enabled = !capturing, modifier = Modifier.fillMaxWidth()) {
                Text(stringResource(R.string.usb_diagnostics_copy))
            }
            message?.let { Text(stringResource(it), modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite }) }
            IntegratedDirectPlaybackSection()
            Text(stringResource(R.string.usb_diagnostics_report_preview), style = MaterialTheme.typography.labelMedium)
            Text(report, style = MaterialTheme.typography.bodySmall, fontFamily = FontFamily.Monospace)
            if (BuildConfig.DEBUG) {
                OutlinedButton(onClick = { legacy = !legacy }, modifier = Modifier.fillMaxWidth()) {
                    Text(stringResource(if (legacy) R.string.usb_diagnostics_legacy_hide else R.string.usb_diagnostics_legacy_show))
                }
                if (legacy) {
                    Text(stringResource(R.string.usb_diagnostics_legacy), style = MaterialTheme.typography.titleMedium)
                    LegacyUsbAudioDiagnosticsSection()
                }
            }
        }
    }
}

internal fun usbDirectDiagnosticStatus(state: UsbAudioDiagnosticState, output: IntegratedDirectPlaybackState,
    experimentalEnabled: Boolean): Int {
    val failure = output.error ?: output.activation?.failure
    return when {
        output.switching == DirectOutputSwitch.TO_ANDROID -> R.string.usb_settings_returning
        output.switching == DirectOutputSwitch.TO_USB -> R.string.usb_settings_activating
        output.activation?.restoration == UsbActivationRestoration.BLOCKED ||
            (output.phase == IntegratedDirectPhase.ERROR && !output.cleanupSafe) -> R.string.usb_settings_cleanup_failed
        !experimentalEnabled -> R.string.usb_diagnostics_output_disabled
        failure?.contains("UNSUPPORTED") == true || failure == "DIRECT_USB_INCOMPATIBLE" -> R.string.usb_diagnostics_output_unsupported
        failure?.contains("DEVICE_UNAVAILABLE") == true -> R.string.usb_diagnostics_output_disconnected
        output.phase == IntegratedDirectPhase.ERROR || failure != null -> R.string.usb_diagnostics_output_failed
        output.enabled && output.busy -> R.string.usb_diagnostics_output_active
        state.devices.none { it.hasAudioInterface } -> R.string.usb_diagnostics_no_device
        state.selectedDevice?.hasPermission == false -> R.string.usb_settings_permission_required
        state.descriptors != null && state.integratedCandidate() == null -> R.string.usb_diagnostics_output_unsupported
        else -> R.string.usb_diagnostics_output_idle
    }
}

internal fun usbTelemetryCaptureMessage(outcome: UsbTelemetryCaptureOutcome): Int = when (outcome) {
    UsbTelemetryCaptureOutcome.CAPTURED -> R.string.usb_diagnostics_capture_success
    UsbTelemetryCaptureOutcome.HISTORICAL -> R.string.usb_diagnostics_capture_historical
    UsbTelemetryCaptureOutcome.UNAVAILABLE -> R.string.usb_diagnostics_capture_unavailable
    UsbTelemetryCaptureOutcome.FAILED -> R.string.usb_diagnostics_capture_failed
}

/** Historical experiments remain explicitly invoked, developer-only, and collapsed by default. */
@Composable
private fun LegacyUsbAudioDiagnosticsSection() {
    val state by UsbAudioDiagnosticBridge.state.collectAsStateWithLifecycle()
    val telemetry by UsbTransportTelemetryBridge.state.collectAsStateWithLifecycle()
    val context = LocalContext.current
    val diagnosticsTitle = stringResource(R.string.usb_diagnostics_title)
    val verificationScope = rememberCoroutineScope()
    val flacController = remember(context.applicationContext, verificationScope) {
        FlacVerificationController(context.applicationContext.contentResolver, verificationScope)
    }
    DisposableEffect(flacController) { onDispose { flacController.close() } }
    val flacState by flacController.state.collectAsStateWithLifecycle()
    var copied by remember(state, flacState) { mutableStateOf(false) }
    var capturing by remember { mutableStateOf(false) }
    var captureMessage by remember { mutableStateOf<Int?>(null) }
    val flacReport = if (BuildConfig.DEBUG) FlacVerificationReport.format(flacState.result, flacState.running) else ""
    val parsedReport = remember(state, flacReport, telemetry) { UsbAudioDiagnosticReport.format(state, includeRaw = false) + flacReport }
    HorizontalDivider(modifier = Modifier.padding(vertical = 8.dp))
    Column(
        modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        if (BuildConfig.DEBUG) {
            FlacVerificationDiagnosticsSection(flacController, flacState)
            UsbFlacPlaybackDiagnosticsSection(state)
            UsbFullFlacDiagnosticsSection(state)
        }
        Text(diagnosticsTitle, style = MaterialTheme.typography.titleMedium)
        Text(stringResource(R.string.usb_diagnostics_note), style = MaterialTheme.typography.bodySmall)
        OutlinedButton(onClick = {
            capturing = true
            verificationScope.launch {
                try { captureMessage = usbTelemetryCaptureMessage(UsbTransportTelemetryBridge.captureResult().outcome) }
                finally { capturing = false }
            }
        }, enabled = state.serviceAvailable && !capturing, modifier = Modifier.fillMaxWidth()) {
            Text(stringResource(R.string.usb_diagnostics_capture_live))
        }
        captureMessage?.let { Text(stringResource(it), modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite }) }
        if (!state.serviceAvailable) {
            Text(stringResource(R.string.usb_diagnostics_service_unavailable))
        }
        OutlinedButton(onClick = UsbAudioDiagnosticBridge::refresh,
            enabled = state.serviceAvailable && !state.diagnosticOperationRunning) {
            Text(stringResource(R.string.usb_diagnostics_refresh))
        }
        state.devices.forEach { device ->
            val selected = device.identity == state.selectedIdentity
            OutlinedButton(
                onClick = { UsbAudioDiagnosticBridge.select(device.identity) },
                enabled = state.serviceAvailable && !selected && !state.diagnosticOperationRunning,
                modifier = Modifier.fillMaxWidth()
            ) {
                Text("${device.product ?: stringResource(R.string.usb_diagnostics_unnamed)} " +
                    "[${usbHex(device.identity.vendorId, 4)}:${usbHex(device.identity.productId, 4)}] " +
                    "#${device.identity.deviceId}" + (if (selected) " ✓" else ""))
            }
        }
        state.selectedDevice?.takeIf { !it.hasPermission }?.let { selected ->
            OutlinedButton(
                onClick = { UsbAudioDiagnosticBridge.requestPermission(selected.identity) },
                enabled = state.serviceAvailable && state.status != UsbAudioDiagnosticStatus.REQUESTING_PERMISSION &&
                    !state.diagnosticOperationRunning
            ) { Text(stringResource(R.string.usb_diagnostics_permission)) }
        }
        state.selectedDevice?.let { selected ->
            OutlinedButton(
                onClick = { UsbAudioDiagnosticBridge.queryClockCapabilities(selected.identity) },
                enabled = state.serviceAvailable && selected.hasPermission && state.descriptors != null &&
                    !state.diagnosticOperationRunning,
                modifier = Modifier.fillMaxWidth()
            ) {
                Text(stringResource(if (state.clockDiagnostics?.phase == UsbClockDiagnosticPhase.QUERYING)
                    R.string.usb_diagnostics_querying_clock else R.string.usb_diagnostics_query_clock))
            }
            if (BuildConfig.DEBUG) {
                OutlinedButton(
                    onClick = { UsbAudioDiagnosticBridge.testAudioControlClaim(selected.identity) },
                    enabled = state.serviceAvailable && selected.hasPermission && state.descriptors != null &&
                        !state.diagnosticOperationRunning,
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Text(stringResource(if (state.clockDiagnostics?.phase == UsbClockDiagnosticPhase.QUERYING &&
                        state.clockDiagnostics?.claimExperiment != null) R.string.usb_diagnostics_testing_claim
                        else R.string.usb_diagnostics_test_claim))
                }
                Text(stringResource(R.string.usb_diagnostics_claim_note), style = MaterialTheme.typography.bodySmall)
                OutlinedButton(
                    onClick = { UsbAudioDiagnosticBridge.inspectKernelOwnership(selected.identity) },
                    enabled = state.serviceAvailable && selected.hasPermission && state.descriptors != null && !state.diagnosticOperationRunning,
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Text(stringResource(if (state.usbFsDiagnostics?.status == UsbFsProbeStatus.QUERYING)
                        R.string.usb_diagnostics_inspecting_kernel else R.string.usb_diagnostics_inspect_kernel))
                }
                Text(stringResource(R.string.usb_diagnostics_kernel_note), style = MaterialTheme.typography.bodySmall)
                Text(stringResource(R.string.usb_diagnostics_force_note), style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.error)
                // Known manual evidence is visible without asking for another forced run.
                Text(stringResource(R.string.usb_diagnostics_manual_ka15_note), style = MaterialTheme.typography.bodySmall)
                OutlinedButton(
                    onClick = { UsbAudioDiagnosticBridge.forceOwnAudioControl(selected.identity) },
                    enabled = state.serviceAvailable && selected.hasPermission && state.descriptors != null &&
                        !state.diagnosticOperationRunning && state.usbFsDiagnostics?.let {
                            it.generation == state.generation && it.status == UsbFsProbeStatus.RECORDED && it.plan.audioControl != null
                        } == true,
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Text(stringResource(if (state.forcedExperiment?.phase == UsbForcedPhase.QUERYING)
                        R.string.usb_diagnostics_forcing else R.string.usb_diagnostics_force))
                }
                Text(stringResource(R.string.usb_diagnostics_configure_note), style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.error)
                OutlinedButton(
                    onClick = { UsbAudioDiagnosticBridge.configurePcm16(selected.identity) },
                    enabled = state.serviceAvailable && selected.hasPermission && state.descriptors != null && !state.diagnosticOperationRunning,
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Text(stringResource(if (state.configurationExperiment?.phase == UsbConfigurationPhase.QUERYING)
                        R.string.usb_diagnostics_configuring else R.string.usb_diagnostics_configure))
                }
            }
            if (BuildConfig.DEBUG) {
                Text(stringResource(R.string.usb_diagnostics_silent_note), style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.error)
                OutlinedButton(onClick = { UsbAudioDiagnosticBridge.streamSilentPcm16(selected.identity) },
                    enabled = state.serviceAvailable && selected.hasPermission && state.descriptors != null && !state.diagnosticOperationRunning,
                    modifier = Modifier.fillMaxWidth()) {
                    Text(stringResource(if (state.silentExperiment?.phase?.let { it != UsbSilentPhase.FINISHED } == true)
                        R.string.usb_diagnostics_silent_running else R.string.usb_diagnostics_silent))
                }
                Text(stringResource(R.string.usb_diagnostics_reference_note), style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.error)
                OutlinedButton(onClick = { UsbAudioDiagnosticBridge.playReferencePcm16(selected.identity) },
                    enabled = state.serviceAvailable && selected.hasPermission && state.descriptors != null && !state.diagnosticOperationRunning,
                    modifier = Modifier.fillMaxWidth()) {
                    Text(stringResource(if (state.referenceExperiment?.phase?.let { it != UsbSilentPhase.FINISHED } == true)
                        R.string.usb_diagnostics_reference_running else R.string.usb_diagnostics_reference))
                }
            }
        }
        listOfNotNull(state.silentExperiment, state.referenceExperiment)
            .filter { it.generation == state.generation && it.phase == UsbSilentPhase.FINISHED }.forEach { result ->
            val reference = result.mode == UsbPcmDiagnosticMode.REFERENCE
            Text(stringResource(if (reference) R.string.usb_diagnostics_reference_result else R.string.usb_diagnostics_silent_result,
                result.status.name), style = MaterialTheme.typography.titleSmall)
            Text(stringResource(if (reference) R.string.usb_diagnostics_reference_target else R.string.usb_diagnostics_silent_target),
                style = MaterialTheme.typography.bodySmall)
            if (reference) {
                Text(stringResource(R.string.usb_diagnostics_reference_preflight,
                    result.preflight?.passed?.toString() ?: "—", result.preflight?.exceptionType ?: "—"),
                    style = MaterialTheme.typography.bodySmall)
                Text(stringResource(R.string.usb_diagnostics_reference_manual), style = MaterialTheme.typography.bodySmall)
                result.transport?.let { native ->
                    Text(stringResource(R.string.usb_diagnostics_reference_content,
                        native.count("silenceFramesGenerated").toString(), native.count("leftToneFramesGenerated").toString(),
                        native.count("rightToneFramesGenerated").toString(), native.count("peakAbsoluteSample").toString()),
                        style = MaterialTheme.typography.bodySmall)
                    Text(stringResource(R.string.usb_diagnostics_reference_hashes,
                        native.counters["sourcePcmHash"]?.let(::pcmHashHex) ?: "—",
                        native.counters["submittedPcmHash"]?.let(::pcmHashHex) ?: "—", native.sourceVerified.toString()),
                        style = MaterialTheme.typography.bodySmall)
                }
            }
            val config = result.configuration
            Text(stringResource(R.string.usb_diagnostics_silent_configuration,
                config?.acClaim?.returned?.toString() ?: "—", config?.asClaim?.returned?.toString() ?: "—",
                config?.targetStatus?.name ?: "—", config?.restorationStatus?.name ?: "—"), style = MaterialTheme.typography.bodySmall)
            result.resolution.plan?.let { plan ->
                Text(stringResource(R.string.usb_diagnostics_silent_endpoints, usbHex(plan.data.address), usbHex(plan.feedback.address),
                    result.timing?.dataIntervalUs?.toString() ?: "—", result.timing?.feedbackIntervalUs?.toString() ?: "—",
                    result.timing?.capacity?.toString() ?: "—"), style = MaterialTheme.typography.bodySmall)
            }
            result.transport?.let { native ->
                Text(stringResource(R.string.usb_diagnostics_silent_transport, native.state, native.stopReason,
                    (native.count("durationUs") / 1000).toString(), native.count("feedbackPacketsValid").toString(),
                    native.count("feedbackPacketsInvalid").toString()), style = MaterialTheme.typography.bodySmall)
                Text(stringResource(R.string.usb_diagnostics_silent_counts, native.count("outUrbsSubmitted").toString(),
                    native.count("outUrbsCompleted").toString(), native.count("outPacketsSubmitted").toString(), native.count("outPacketsCompleted").toString(),
                    native.count("framesSubmitted").toString(), native.count("framesCompleted").toString(), native.count("outPacketErrors").toString(),
                    native.count("outUrbErrors").toString()), style = MaterialTheme.typography.bodySmall)
                Text(stringResource(R.string.usb_diagnostics_silent_integrity, if (native.valid) "VALID" else "COMPROMISED",
                    native.integrityReasons.joinToString().ifEmpty { native.exceptionType ?: "—" }), color = MaterialTheme.colorScheme.error)
                Text(stringResource(R.string.usb_diagnostics_silent_shutdown, native.count("outOutstandingAtStop").toString(),
                    native.count("feedbackOutstandingAtStop").toString(), native.count("discardedUrbs").toString(),
                    native.count("outstandingUrbsFinal").toString(), native.workerStopped.toString(), result.nativeMemoryReleased.toString()),
                    style = MaterialTheme.typography.bodySmall)
            }
            Text(stringResource(R.string.usb_diagnostics_silent_close_disposal,
                result.connectionCloseDisposedUrbs?.toString() ?: "—", result.outstandingAfterConnectionClose?.toString() ?: "—"),
                style = MaterialTheme.typography.bodySmall)
            Text(stringResource(R.string.usb_diagnostics_silent_releases, config?.asRelease?.returned?.toString() ?: "—",
                config?.acRelease?.returned?.toString() ?: "—"), style = MaterialTheme.typography.bodySmall)
            Text(stringResource(R.string.usb_diagnostics_kernel_result, result.kernelRecovery.name))
            Text(stringResource(R.string.usb_diagnostics_framework_result, result.frameworkRecovery.name))
            Text(stringResource(R.string.usb_diagnostics_functional_not_verified), color = MaterialTheme.colorScheme.error)
        }
        state.configurationExperiment?.takeIf { it.generation == state.generation && it.phase == UsbConfigurationPhase.FINISHED }?.let { result ->
            Text(stringResource(R.string.usb_diagnostics_configuration_result, result.targetStatus.name),
                style = MaterialTheme.typography.titleSmall)
            result.originalAlternate?.let { query ->
                Text(stringResource(R.string.usb_diagnostics_alternate_probe,
                    query.alternate?.toString() ?: "—", query.descriptorValidation.name,
                    (query.authoritative && result.accessFailure == null).toString()),
                    style = MaterialTheme.typography.bodySmall)
            }
            listOf(R.string.usb_diagnostics_idle_alternate to result.idleMutation,
                R.string.usb_diagnostics_target_alternate to result.targetMutation,
                R.string.usb_diagnostics_restored_alternate to result.restorationMutation).forEach { (label, evidence) ->
                Text(stringResource(label, evidence.mutation?.request?.alternate?.toString() ?: "—",
                    evidence.mutation?.status?.name ?: "—", evidence.corroboration.name),
                    style = MaterialTheme.typography.bodySmall)
            }
            val restorationComplete = result.restorationStatus in setOf(UsbConfigurationRestorationStatus.RESTORED, UsbConfigurationRestorationStatus.NOT_NEEDED)
            Text(stringResource(R.string.usb_diagnostics_restoration_result, result.restorationStatus.name),
                color = if (restorationComplete) MaterialTheme.colorScheme.onSurface else MaterialTheme.colorScheme.error)
            Text(stringResource(R.string.usb_diagnostics_kernel_result, result.kernelRecovery.name))
            Text(stringResource(R.string.usb_diagnostics_framework_result, result.frameworkRecovery.name))
            Text(stringResource(R.string.usb_diagnostics_functional_not_verified), color = MaterialTheme.colorScheme.error)
            Text(stringResource(R.string.usb_diagnostics_configuration_reconnect),
                style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.error)
        }
        state.forcedExperiment?.takeIf {
            it.generation == state.generation && it.phase == UsbForcedPhase.FINISHED
        }?.let { result ->
            val kernelText = stringResource(when (result.kernelRecovery) {
                UsbKernelBindingRecovery.RESTORED -> R.string.usb_diagnostics_bindings_restored
                UsbKernelBindingRecovery.NOT_RESTORED -> R.string.usb_diagnostics_bindings_not_restored
                UsbKernelBindingRecovery.INDETERMINATE -> R.string.diagnostics_unknown
            })
            val frameworkText = stringResource(when (result.frameworkRecovery) {
                UsbFrameworkEnumerationRecovery.CANDIDATE_PRESENT -> R.string.usb_diagnostics_candidate_present
                UsbFrameworkEnumerationRecovery.CANDIDATE_MISSING -> R.string.usb_diagnostics_candidate_missing
                UsbFrameworkEnumerationRecovery.AMBIGUOUS -> R.string.usb_diagnostics_candidate_ambiguous
                UsbFrameworkEnumerationRecovery.INDETERMINATE -> R.string.diagnostics_unknown
            })
            Text(stringResource(R.string.usb_diagnostics_kernel_result, kernelText))
            Text(stringResource(R.string.usb_diagnostics_framework_result, frameworkText))
            Text(stringResource(R.string.usb_diagnostics_functional_not_verified),
                style = MaterialTheme.typography.titleSmall, color = MaterialTheme.colorScheme.error)
            if (result.claimReturned == true) {
                Text(stringResource(R.string.usb_diagnostics_post_force_warning),
                    style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.error)
            }
        }
        if (state.forcedExperiment == null || state.forcedExperiment?.generation != state.generation ||
            state.forcedExperiment?.phase == UsbForcedPhase.QUERYING) {
            Text(stringResource(R.string.usb_diagnostics_functional_not_verified),
                style = MaterialTheme.typography.titleSmall, color = MaterialTheme.colorScheme.error)
        }
        OutlinedButton(
            onClick = {
                capturing = true
                verificationScope.launch {
                    try {
                        UsbTransportTelemetryBridge.capture()
                        val clipboard = context.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
                        clipboard?.setPrimaryClip(ClipData.newPlainText(diagnosticsTitle,
                            UsbAudioDiagnosticReport.format(UsbAudioDiagnosticBridge.state.value) + flacReport))
                        copied = clipboard != null
                    } finally { capturing = false }
                }
            },
            enabled = !capturing,
            modifier = Modifier.fillMaxWidth()
        ) { Text(stringResource(R.string.usb_diagnostics_copy)) }
        if (copied) Text(stringResource(R.string.usb_diagnostics_copied), color = MaterialTheme.colorScheme.primary)
        Text(stringResource(R.string.usb_diagnostics_report_preview), style = MaterialTheme.typography.labelMedium)
        Text(parsedReport, style = MaterialTheme.typography.bodySmall, fontFamily = FontFamily.Monospace)
    }
}
