package io.github.rsgarrido.sazanami.widget

import android.appwidget.AppWidgetManager
import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.longPreferencesKey
import androidx.glance.GlanceId
import androidx.glance.appwidget.GlanceAppWidgetManager
import androidx.glance.appwidget.state.updateAppWidgetState
import androidx.glance.state.GlanceStateDefinition
import java.io.File
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * Glance sessions observe this per-instance revision. Presentation data remains application state
 * in [NowPlayingWidgetSnapshotStore]; the revision only invalidates the RemoteViews composition.
 */
internal val NOW_PLAYING_PRESENTATION_REVISION = longPreferencesKey("presentation_revision")

internal object WidgetPresentationState : GlanceStateDefinition<Preferences> {
    override fun getLocation(context: Context, fileKey: String): File =
        File(context.noBackupFilesDir, "widget_presentation/$fileKey.preferences_pb")

    override suspend fun getDataStore(context: Context, fileKey: String): DataStore<Preferences> {
        // Earlier releases stored this rebuildable revision in the default Glance directory.
        withContext(Dispatchers.IO) {
            File(context.filesDir, "datastore/$fileKey.preferences_pb").delete()
        }
        return PreferenceDataStoreFactory.create { getLocation(context, fileKey) }
    }
}

/** Invalidates and renders one widget without waking unrelated widget instances. */
internal suspend fun invalidateNowPlayingWidgetPresentation(
    context: Context,
    glanceId: GlanceId,
    provider: PlaybackWidgetProvider
) {
    invalidateNowPlayingWidgetPresentation(
        context = context.applicationContext,
        glanceId = glanceId,
        widget = provider.createWidget()
    )
}

internal suspend fun invalidateNowPlayingWidgetPresentations(context: Context) {
    val appContext = context.applicationContext
    val glanceManager = GlanceAppWidgetManager(appContext)
    val widgetManager = AppWidgetManager.getInstance(appContext)
    var failure: Exception? = null
    for (provider in PlaybackWidgetProvider.entries) {
        val widget = provider.createWidget()
        val component = provider.component(appContext)
        for (appWidgetId in widgetManager.getAppWidgetIds(component)) {
            try {
                val glanceId = glanceManager.getGlanceIdBy(appWidgetId)
                invalidateNowPlayingWidgetPresentation(appContext, glanceId, widget)
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (error: Exception) {
                // A removed widget should not prevent the remaining instances from updating.
                if (widgetManager.getAppWidgetInfo(appWidgetId)?.provider == component && failure == null) {
                    failure = error
                }
            }
        }
    }
    failure?.let { throw it }
}

private suspend fun invalidateNowPlayingWidgetPresentation(
    context: Context,
    glanceId: GlanceId,
    widget: PlaybackGlanceWidget
) {
    updateAppWidgetState(context, WidgetPresentationState, glanceId) { preferences ->
        preferences.toMutablePreferences().apply {
            this[NOW_PLAYING_PRESENTATION_REVISION] = nextWidgetPresentationRevision(
                preferences[NOW_PLAYING_PRESENTATION_REVISION]
            )
        }
    }
    widget.update(context, glanceId)
}

internal fun nextWidgetPresentationRevision(current: Long?): Long =
    if (current == Long.MAX_VALUE) 0L else (current ?: 0L) + 1L
