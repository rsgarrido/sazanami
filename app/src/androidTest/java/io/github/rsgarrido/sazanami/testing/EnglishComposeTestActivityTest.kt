package io.github.rsgarrido.sazanami.testing

import android.content.Context
import androidx.test.core.app.ActivityScenario
import androidx.test.core.app.ApplicationProvider
import io.github.rsgarrido.sazanami.R
import io.github.rsgarrido.sazanami.localization.AppLanguages
import java.text.NumberFormat
import java.util.Locale
import org.junit.Assert.assertEquals
import org.junit.Test

class EnglishComposeTestActivityTest {
    @Test
    fun activityKeepsUsEnglishAcrossRecreationWithoutChangingAppOrProcessLocale() {
        val app = ApplicationProvider.getApplicationContext<Context>()
        val appLocales = app.resources.configuration.locales
        val appOverride = AppLanguages.currentLocaleTags(app)
        val processLocale = Locale.getDefault()

        ActivityScenario.launch(EnglishComposeTestActivity::class.java).use { scenario ->
            fun assertFixtureLocale() {
                scenario.onActivity { activity ->
                    val locale = activity.resources.configuration.locales[0]
                    assertEquals(Locale.US, locale)
                    assertEquals("Open queues", activity.getString(R.string.player_open_queues))
                    assertEquals("1,234", NumberFormat.getIntegerInstance(locale).format(1234))
                    assertEquals(appLocales, app.resources.configuration.locales)
                    assertEquals(appOverride, AppLanguages.currentLocaleTags(app))
                    assertEquals(processLocale, Locale.getDefault())
                }
            }

            assertFixtureLocale()
            scenario.recreate()
            assertFixtureLocale()
        }

        assertEquals(appLocales, app.resources.configuration.locales)
        assertEquals(appOverride, AppLanguages.currentLocaleTags(app))
        assertEquals(processLocale, Locale.getDefault())
    }
}
