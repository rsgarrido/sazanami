package io.github.rsgarrido.sazanami.widget

import android.appwidget.AppWidgetManager
import android.content.Intent
import android.content.Context
import android.content.res.Configuration
import android.view.View
import android.view.ViewGroup
import androidx.appcompat.app.AppCompatDelegate
import io.github.rsgarrido.sazanami.localization.AppLocalePresentationRefresh
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.compose.foundation.clickable
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.glance.appwidget.GlanceAppWidgetManager
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import io.github.rsgarrido.sazanami.data.preferences.AppPreferencesRepository
import io.github.rsgarrido.sazanami.R
import io.github.rsgarrido.sazanami.ui.SystemBarIconAppearanceEffect
import io.github.rsgarrido.sazanami.ui.SystemBarSurface
import io.github.rsgarrido.sazanami.ui.shouldUseDarkSystemBarIcons
import io.github.rsgarrido.sazanami.ui.theme.SazanamiTheme
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

class NowPlayingWidgetConfigurationActivity : ComponentActivity() {
    // Direct delegate integration preserves ComponentActivity and its Compose/state owners.
    private val appLocaleDelegate by lazy { AppCompatDelegate.create(this, null) }

    override fun attachBaseContext(newBase: Context) {
        super.attachBaseContext(appLocaleDelegate.attachBaseContext2(newBase))
    }

    override fun setTheme(resId: Int) {
        super.setTheme(resId)
        appLocaleDelegate.setTheme(resId)
    }

    override fun onPostCreate(savedInstanceState: Bundle?) {
        super.onPostCreate(savedInstanceState)
        appLocaleDelegate.onPostCreate(savedInstanceState)
    }

    override fun onStart() {
        super.onStart()
        appLocaleDelegate.onStart()
    }

    override fun onPostResume() {
        super.onPostResume()
        appLocaleDelegate.onPostResume()
    }

    override fun onStop() {
        super.onStop()
        appLocaleDelegate.onStop()
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        appLocaleDelegate.onSaveInstanceState(outState)
    }

    override fun onConfigurationChanged(newConfig: Configuration) {
        super.onConfigurationChanged(newConfig)
        appLocaleDelegate.onConfigurationChanged(newConfig)
        AppLocalePresentationRefresh.request(this)
    }

    override fun onTitleChanged(title: CharSequence?, color: Int) {
        super.onTitleChanged(title, color)
        appLocaleDelegate.setTitle(title)
    }

    override fun setContentView(layoutResID: Int) {
        initializeViewTreeOwners()
        appLocaleDelegate.setContentView(layoutResID)
    }

    override fun setContentView(view: View) {
        initializeViewTreeOwners()
        appLocaleDelegate.setContentView(view)
    }

    override fun setContentView(view: View, params: ViewGroup.LayoutParams) {
        initializeViewTreeOwners()
        appLocaleDelegate.setContentView(view, params)
    }

    override fun addContentView(view: View, params: ViewGroup.LayoutParams) {
        initializeViewTreeOwners()
        appLocaleDelegate.addContentView(view, params)
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        appLocaleDelegate.installViewFactory()
        appLocaleDelegate.onCreate(savedInstanceState)
        super.onCreate(savedInstanceState)
        AppLocalePresentationRefresh.request(this)
        setResult(RESULT_CANCELED)

        val glanceManager = GlanceAppWidgetManager(this)
        val glanceId = glanceManager.getGlanceIdBy(intent)
        if (glanceId == null) {
            finish()
            return
        }
        val appWidgetId = glanceManager.getAppWidgetId(glanceId)
        val provider = PlaybackWidgetProvider.forComponent(
            this,
            AppWidgetManager.getInstance(this).getAppWidgetInfo(appWidgetId)?.provider
        )
        if (provider == null) {
            finish()
            return
        }
        val preferences = NowPlayingWidgetPreferences(this)
        val appPreferencesRepository = AppPreferencesRepository.getInstance(this)
        setResult(
            RESULT_CANCELED,
            widgetConfigurationResultIntent(appWidgetId)
        )

        setContent {
            val appPreferences by appPreferencesRepository.state.collectAsStateWithLifecycle()
            val systemIsDark = isSystemInDarkTheme()
            val shellIsDark = appPreferences.appAppearance.isDark(systemIsDark)
            SystemBarIconAppearanceEffect(
                window = window,
                darkIcons = shouldUseDarkSystemBarIcons(shellIsDark, SystemBarSurface.SHELL)
            )
            SazanamiTheme(darkTheme = shellIsDark) {
                var isSaving by remember { mutableStateOf(false) }
                var saveFailed by remember { mutableStateOf(false) }
                BackHandler(enabled = isSaving) {}
                WidgetConfigurationScreen(
                    initialMode = provider.compatibleAppearance(preferences.load(appWidgetId, provider)),
                    provider = provider,
                    initialShowAlbum = !provider.supportsAlbum || preferences.showAlbum(appWidgetId, provider),
                    isSaving = isSaving,
                    saveFailed = saveFailed,
                    onCancel = ::finish,
                    onSave = { mode, showAlbum ->
                        if (!isSaving) {
                            isSaving = true
                            saveFailed = false
                            lifecycleScope.launch {
                                var previous: StoredWidgetConfiguration? = null
                                val updated = saveAndRefreshWidgetAppearance(
                                    appWidgetId = appWidgetId,
                                    mode = mode,
                                    persist = { targetId, targetMode ->
                                        withContext(Dispatchers.IO) {
                                            previous = preferences.storedConfiguration(targetId)
                                            preferences.save(targetId, targetMode, showAlbum, provider)
                                        }
                                    },
                                    refresh = { targetId ->
                                        check(targetId == appWidgetId)
                                        invalidateNowPlayingWidgetPresentation(
                                            this@NowPlayingWidgetConfigurationActivity,
                                            glanceId,
                                            provider
                                        )
                                    },
                                    rollback = {
                                        withContext(Dispatchers.IO) {
                                            previous?.let {
                                                preferences.restoreConfiguration(appWidgetId, it, mode, showAlbum)
                                            }
                                        }
                                    }
                                )
                                if (updated) {
                                    setResult(
                                        RESULT_OK,
                                        widgetConfigurationResultIntent(appWidgetId)
                                    )
                                    finish()
                                } else {
                                    isSaving = false
                                    saveFailed = true
                                }
                            }
                        }
                    }
                )
            }
        }
    }

    override fun onDestroy() {
        super.onDestroy()
        appLocaleDelegate.onDestroy()
    }
}

internal fun widgetConfigurationResultIntent(appWidgetId: Int): Intent =
    Intent().putExtra(AppWidgetManager.EXTRA_APPWIDGET_ID, appWidgetId)

@Composable
private fun WidgetConfigurationScreen(
    initialMode: WidgetAppearanceMode,
    provider: PlaybackWidgetProvider,
    initialShowAlbum: Boolean,
    isSaving: Boolean,
    saveFailed: Boolean,
    onCancel: () -> Unit,
    onSave: (WidgetAppearanceMode, Boolean?) -> Unit
) {
    var selectedMode by remember(initialMode) { mutableStateOf(initialMode) }
    var showAlbum by remember(initialShowAlbum) { mutableStateOf(initialShowAlbum) }
    val albumSwitchLabel = stringResource(R.string.widget_show_album)
    Surface(
        modifier = Modifier.fillMaxSize(),
        color = MaterialTheme.colorScheme.background
    ) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .verticalScroll(rememberScrollState())
                .padding(24.dp)
        ) {
            Text(
                text = stringResource(R.string.widget_configure_appearance_for, stringResource(provider.label)),
                style = MaterialTheme.typography.headlineSmall
            )
            Spacer(Modifier.height(8.dp))
            Text(
                text = stringResource(R.string.widget_configure_description),
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                style = MaterialTheme.typography.bodyMedium
            )
            Spacer(Modifier.height(20.dp))

            provider.appearanceModes.forEach { mode ->
                WidgetAppearanceOption(
                    mode = mode,
                    selected = mode == selectedMode,
                    enabled = !isSaving,
                    onSelect = { selectedMode = mode }
                )
            }

            if (provider.supportsAlbum) {
                Spacer(Modifier.height(12.dp))
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        text = albumSwitchLabel,
                        modifier = Modifier.weight(1f),
                        style = MaterialTheme.typography.bodyMedium
                    )
                    Switch(
                        checked = showAlbum,
                        onCheckedChange = { showAlbum = it },
                        enabled = !isSaving,
                        modifier = Modifier.semantics {
                            contentDescription = albumSwitchLabel
                        }
                    )
                }
            }

            if (saveFailed) {
                Text(
                    text = stringResource(R.string.widget_configure_save_failed),
                    color = MaterialTheme.colorScheme.error,
                    style = MaterialTheme.typography.bodyMedium,
                    modifier = Modifier.padding(top = 12.dp)
                )
            }

            Spacer(Modifier.height(20.dp))
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.End,
                verticalAlignment = Alignment.CenterVertically
            ) {
                TextButton(onClick = onCancel, enabled = !isSaving) {
                    Text(stringResource(R.string.widget_configure_cancel))
                }
                Spacer(Modifier.width(8.dp))
                Button(
                    onClick = { onSave(selectedMode, showAlbum.takeIf { provider.supportsAlbum }) },
                    enabled = !isSaving
                ) {
                    Text(stringResource(R.string.widget_configure_save))
                }
            }
        }
    }
}

@Composable
private fun WidgetAppearanceOption(
    mode: WidgetAppearanceMode,
    selected: Boolean,
    enabled: Boolean,
    onSelect: () -> Unit
) {
    val title = when (mode) {
        WidgetAppearanceMode.FOLLOW_PLAYER_THEME -> R.string.widget_appearance_follow
        WidgetAppearanceMode.SAZANAMI_DEFAULT -> R.string.widget_appearance_default
        WidgetAppearanceMode.SYSTEM_DYNAMIC -> R.string.widget_appearance_system_dynamic
        WidgetAppearanceMode.RETRO_RACK -> R.string.widget_appearance_retro_rack
        WidgetAppearanceMode.POCKET_CASSETTE -> R.string.widget_appearance_pocket_cassette
        WidgetAppearanceMode.CLASSIC_WHEEL -> R.string.widget_appearance_classic_wheel
        WidgetAppearanceMode.POCKET_FLIP -> R.string.widget_appearance_pocket_flip
        WidgetAppearanceMode.POCKET_DISC -> R.string.widget_appearance_pocket_disc
    }
    val description = when (mode) {
        WidgetAppearanceMode.FOLLOW_PLAYER_THEME -> R.string.widget_appearance_follow_description
        WidgetAppearanceMode.SAZANAMI_DEFAULT -> R.string.widget_appearance_default_description
        WidgetAppearanceMode.SYSTEM_DYNAMIC -> R.string.widget_appearance_system_dynamic_description
        WidgetAppearanceMode.RETRO_RACK -> R.string.widget_appearance_retro_rack_description
        WidgetAppearanceMode.POCKET_CASSETTE ->
            R.string.widget_appearance_pocket_cassette_description
        WidgetAppearanceMode.CLASSIC_WHEEL ->
            R.string.widget_appearance_classic_wheel_description
        WidgetAppearanceMode.POCKET_FLIP ->
            R.string.widget_appearance_pocket_flip_description
        WidgetAppearanceMode.POCKET_DISC ->
            R.string.widget_appearance_pocket_disc_description
    }
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(enabled = enabled, onClick = onSelect)
            .padding(vertical = 10.dp),
        verticalAlignment = Alignment.Top
    ) {
        RadioButton(
            selected = selected,
            onClick = onSelect,
            enabled = enabled
        )
        Spacer(Modifier.width(12.dp))
        Column(Modifier.weight(1f)) {
            Text(
                text = stringResource(title),
                style = MaterialTheme.typography.titleMedium
            )
            Text(
                text = stringResource(description),
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                style = MaterialTheme.typography.bodySmall
            )
        }
    }
}
