package io.github.rsgarrido.sazanami.ui.equalizer

import io.github.rsgarrido.sazanami.R
import io.github.rsgarrido.sazanami.player.equalizer.EqualizerBuiltInPresetId
import io.github.rsgarrido.sazanami.player.equalizer.EqualizerPreferencesState
import io.github.rsgarrido.sazanami.player.equalizer.GraphicEqualizerPresets
import io.github.rsgarrido.sazanami.player.equalizer.applyPreset
import java.util.Locale
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class EqualizerScreenStateTest {
    @Test
    fun brazilianPortugueseDisplaysEditableDecimalsAndStillAcceptsDotInput() {
        val locale = Locale.forLanguageTag("pt-BR")
        assertEquals("+1,5 dB", formatEqualizerDb(1.5, locale = locale))
        assertEquals("1,5 kHz", formatEqualizerFrequency(1500.0, locale))
        val value = formatEditable(1.25, 2, locale)
        assertEquals("1,25", value)
        assertEquals(1.25, parseInRange(value, 0.1, 20.0)!!, 0.0)
        assertEquals(1.25, parseInRange("1.25", 0.1, 20.0)!!, 0.0)
        assertEquals(1.5, parseEqualizerValue("1,5", -12.0, 12.0)!!, 0.0)
    }

    @Test
    fun settingsSummaryUsesOffPresetAndCustomTruthfully() {
        val off = EqualizerScreenState(
            editablePreferences = EqualizerPreferencesState()
        )
        val bass = EqualizerPreferencesState(enabled = true)
            .applyPreset(
                GraphicEqualizerPresets.builtIns[1]
            )
        val custom = bass.withBandGainDb(0, 3.0)

        assertEquals(R.string.eq_settings_summary_off, off.settingsSummaryRes)
        val bassState = EqualizerScreenState(editablePreferences = bass, presetMatch = presetMatchFor(bass))
        val customState = EqualizerScreenState(editablePreferences = custom, presetMatch = presetMatchFor(custom))
        assertEquals(R.string.eq_settings_summary, bassState.settingsSummaryRes)
        assertEquals(EqualizerBuiltInPresetId.BASS_LIFT, bassState.presetMatch.builtInId)
        assertEquals(R.string.eq_settings_summary, customState.settingsSummaryRes)
        assertEquals(EqualizerBuiltInPresetId.CUSTOM, customState.presetMatch.builtInId)
        assertEquals(R.string.eq_settings_summary_limiter,
            customState.copy(editablePreferences = custom.copy(limiterEnabled = true)).settingsSummaryRes)
    }

    @Test
    fun comparisonRequiresEnabledNonFlatCurve() {
        val offActive = EqualizerPreferencesState()
            .withBandGainDb(0, 4.0)
        val onFlat = EqualizerPreferencesState(enabled = true)
        val onActive = offActive.withEnabled(true)

        assertFalse(
            EqualizerScreenState(
                editablePreferences = offActive
            ).comparisonAvailable
        )
        assertFalse(
            EqualizerScreenState(
                editablePreferences = onFlat
            ).comparisonAvailable
        )
        assertTrue(
            EqualizerScreenState(
                editablePreferences = onActive
            ).comparisonAvailable
        )
    }

    @Test
    fun limiterMakesExactComparisonUnavailableUntilDisabled() {
        val active = EqualizerPreferencesState(
            enabled = true,
            limiterEnabled = true
        ).withBandGainDb(0, 4.0)

        assertFalse(
            EqualizerScreenState(
                editablePreferences = active
            ).comparisonAvailable
        )
        assertTrue(
            EqualizerScreenState(
                editablePreferences =
                    active.withLimiterEnabled(false)
            ).comparisonAvailable
        )
    }
}
