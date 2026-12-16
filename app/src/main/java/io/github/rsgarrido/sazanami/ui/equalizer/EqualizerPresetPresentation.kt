package io.github.rsgarrido.sazanami.ui.equalizer

import android.content.res.Resources
import androidx.annotation.StringRes
import androidx.compose.runtime.Composable
import androidx.compose.ui.res.stringResource
import io.github.rsgarrido.sazanami.R
import io.github.rsgarrido.sazanami.player.equalizer.EqualizerPresetMatch

@Composable
internal fun EqualizerPresetMatch.localizedLabel(): String =
    builtInId?.let { stringResource(it.labelRes) } ?: name

@get:StringRes
internal val EqualizerScreenState.settingsSummaryRes: Int
    get() = when {
        !editablePreferences.enabled -> R.string.eq_settings_summary_off
        editablePreferences.limiterEnabled -> R.string.eq_settings_summary_limiter
        else -> R.string.eq_settings_summary
    }

internal fun EqualizerScreenState.localizedSettingsSummary(resources: Resources): String {
    val label = settingsSummaryRes
    if (label == R.string.eq_settings_summary_off) return resources.getString(label)

    val mode = resources.getString(editablePreferences.mode.labelRes)
    val preset = presetMatch.builtInId?.let { resources.getString(it.labelRes) } ?: presetMatch.name
    return resources.getString(label, mode, preset)
}
