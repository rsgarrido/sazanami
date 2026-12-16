package io.github.rsgarrido.sazanami.ui.equalizer

import androidx.compose.runtime.Composable
import androidx.compose.ui.platform.LocalConfiguration
import java.util.Locale
import kotlin.math.abs

@Composable
internal fun equalizerUiLocale(): Locale = LocalConfiguration.current.locales[0] ?: Locale.ROOT

internal fun formatEqualizerDb(
    valueDb: Double,
    includePlus: Boolean = true,
    locale: Locale = Locale.ROOT
): String {
    val normalized = if (abs(valueDb) < 0.05) 0.0 else valueDb
    val prefix = if (includePlus && normalized > 0.0) "+" else ""
    return String.format(
        locale,
        "%s%.1f dB",
        prefix,
        normalized
    )
}

internal fun formatEqualizerFrequency(
    frequencyHz: Double,
    locale: Locale = Locale.ROOT
): String = if (frequencyHz >= 1_000.0) {
    val kilohertz = frequencyHz / 1_000.0
    if (kilohertz % 1.0 == 0.0) {
        "${kilohertz.toInt()} kHz"
    } else {
        String.format(locale, "%.1f kHz", kilohertz)
    }
} else {
    "${frequencyHz.toInt()} Hz"
}
