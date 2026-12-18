package io.github.rsgarrido.sazanami.ui.settings

import io.github.rsgarrido.sazanami.R
import io.github.rsgarrido.sazanami.online.OnlineConsentLoadStatus
import io.github.rsgarrido.sazanami.online.OnlineFeature
import io.github.rsgarrido.sazanami.online.OnlineOperationActivity
import io.github.rsgarrido.sazanami.online.OnlineOperationManager
import io.github.rsgarrido.sazanami.online.peekOnlineOperationActivity
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class OnlineDiagnosticsTest {
    private val idle = OnlineOperationActivity(pending = 0, active = 0)
    private val loadedOff = OnlineSettingsUiState(loadStatus = OnlineConsentLoadStatus.LOADED)

    private fun status(settings: OnlineSettingsUiState) = onlineDiagnosticsState(settings, idle, false).status

    @Test fun statusFollowsTheEffectiveSettingsState() {
        assertEquals(OnlineDiagnosticsStatus.LOADING, status(OnlineSettingsUiState()))
        assertEquals(OnlineDiagnosticsStatus.OFF, status(loadedOff))
        assertEquals(OnlineDiagnosticsStatus.ON, status(loadedOff.copy(onlineEnabled = true)))
        assertEquals(OnlineDiagnosticsStatus.REVIEW_REQUIRED, status(loadedOff.copy(disclosureRenewalRequired = true)))
        assertEquals(OnlineDiagnosticsStatus.OFF_NOT_SAVED, status(loadedOff.copy(revocationNotSaved = true)))
        assertEquals(
            OnlineDiagnosticsStatus.LOAD_FAILED,
            status(OnlineSettingsUiState(loadStatus = OnlineConsentLoadStatus.FAILED))
        )
        assertEquals(
            "An unsaved revocation outranks every other status",
            OnlineDiagnosticsStatus.OFF_NOT_SAVED,
            status(loadedOff.copy(revocationNotSaved = true, disclosureRenewalRequired = true))
        )
    }

    @Test fun countsComeFromAvailableFeaturesAndActivity() {
        val lyrics = OnlineFeatureSetting(OnlineFeature.LYRICS, R.string.online_settings_title, R.string.online_settings_title)
        val pictures = lyrics.copy(feature = OnlineFeature.ARTIST_PICTURES)
        val state = onlineDiagnosticsState(
            loadedOff.copy(
                onlineEnabled = true,
                unmeteredOnly = true,
                features = listOf(
                    OnlineFeatureSettingState(lyrics, enabled = true, saving = false),
                    OnlineFeatureSettingState(pictures, enabled = false, saving = false)
                )
            ),
            OnlineOperationActivity(pending = 2, active = 1),
            hasTemporaryData = true
        )
        assertEquals(
            OnlineDiagnosticsState(OnlineDiagnosticsStatus.ON, true, 1, 2, 2, 1, true),
            state
        )
        assertEquals(
            listOf(
                "Online access: on",
                "Online network: unmetered only",
                "Online features on / available: 1 / 2",
                "Online operations queued / active: 2 / 1",
                "Online temporary data: present"
            ),
            formatOnlineDiagnostics(state)
        )
    }

    @Test fun diagnosticsHoldOnlyStatesAndCounts() {
        // Nothing that could carry a query, transmitted metadata, a URL or an identifier.
        val allowed: Set<Class<*>?> = setOf(Int::class.javaPrimitiveType, Boolean::class.javaPrimitiveType, OnlineDiagnosticsStatus::class.java)
        OnlineDiagnosticsState::class.java.declaredFields
            .filterNot { java.lang.reflect.Modifier.isStatic(it.modifiers) }
            .forEach { field -> assertTrue("${field.name}: ${field.type}", field.type in allowed) }

        val text = formatOnlineDiagnostics(
            onlineDiagnosticsState(loadedOff, idle, hasTemporaryData = false)
        ).joinToString("\n")
        listOf("http", "://", "@", "q=").forEach { assertFalse("$it in $text", text.contains(it)) }
    }

    @Test fun peekingActivityNeverCreatesOnlineInfrastructure() {
        // No operation manager exists in this process, so nothing is queued or running; the peek
        // must not create one (and with it the transport or staging) just to answer.
        assertNull(OnlineOperationManager.peekInstance())
        assertEquals(OnlineOperationActivity(0, 0), peekOnlineOperationActivity())
        assertNull(OnlineOperationManager.peekInstance())
    }
}
