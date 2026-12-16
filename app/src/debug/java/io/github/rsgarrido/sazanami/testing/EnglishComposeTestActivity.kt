package io.github.rsgarrido.sazanami.testing

import android.content.Context
import android.content.res.Configuration
import androidx.activity.ComponentActivity
import java.util.Locale

/** Host for instrumentation tests that assert the exact English UI and US number formatting. */
class EnglishComposeTestActivity : ComponentActivity() {
    override fun attachBaseContext(newBase: Context) {
        // Only override this activity's resources, including before Compose or a dialog is created.
        applyOverrideConfiguration(Configuration().apply { setLocale(Locale.US) })
        super.attachBaseContext(newBase)
    }
}
