package io.github.rsgarrido.sazanami.localization

import androidx.annotation.StringRes
import io.github.rsgarrido.sazanami.R
import java.util.IllformedLocaleException
import java.util.Locale

/** Identity and locale tags never depend on localized display text. */
enum class AppLanguage(val localeTag: String?, @get:StringRes val labelRes: Int) {
    SYSTEM(null, R.string.app_language_system),
    ENGLISH("en", R.string.app_language_english),
    SPANISH("es", R.string.app_language_spanish),
    BRAZILIAN_PORTUGUESE("pt-BR", R.string.app_language_brazilian_portuguese);

    /** A fallback display of SYSTEM must not make an unknown explicit override a no-op. */
    fun matchesLocaleTags(localeTags: String): Boolean =
        if (this == SYSTEM) localeTags.isBlank() else fromLocaleTags(localeTags) == this

    companion object {
        fun fromLocaleTags(localeTags: String): AppLanguage {
            val primaryTag = localeTags.substringBefore(',').trim()
            if (primaryTag.isEmpty()) return SYSTEM

            val locale = try {
                Locale.Builder().setLanguageTag(primaryTag).build()
            } catch (_: IllformedLocaleException) {
                return SYSTEM
            }
            return when (locale.language) {
                "en" -> ENGLISH
                "es" -> SPANISH
                "pt" -> if (locale.country == "BR" && (locale.script.isEmpty() || locale.script == "Latn")) {
                    BRAZILIAN_PORTUGUESE
                } else {
                    SYSTEM
                }
                else -> SYSTEM
            }
        }
    }
}
