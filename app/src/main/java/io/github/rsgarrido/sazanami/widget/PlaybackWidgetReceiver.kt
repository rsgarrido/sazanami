package io.github.rsgarrido.sazanami.widget

import android.appwidget.AppWidgetManager
import android.content.Context
import android.os.Bundle
import androidx.glance.appwidget.GlanceAppWidgetReceiver

abstract class PlaybackWidgetReceiver internal constructor(
    private val provider: PlaybackWidgetProvider
) : GlanceAppWidgetReceiver() {
    final override fun onRestored(context: Context, oldWidgetIds: IntArray, newWidgetIds: IntArray) {
        super.onRestored(context, oldWidgetIds, newWidgetIds)
        val manager = AppWidgetManager.getInstance(context)
        val component = provider.component(context)
        val restored = NowPlayingWidgetPreferences(context).remapRestoredWidgets(
            provider = provider,
            oldIds = oldWidgetIds,
            newIds = newWidgetIds,
            ownsRestoredId = { manager.getAppWidgetInfo(it)?.provider == component },
            isBound = { manager.getAppWidgetInfo(it) != null }
        )
        if (!restored) return
        for (id in newWidgetIds) {
            if (!manager.getAppWidgetOptions(id).getBoolean(AppWidgetManager.OPTION_APPWIDGET_RESTORE_COMPLETED)) {
                manager.updateAppWidgetOptions(id, Bundle().apply {
                    putBoolean(AppWidgetManager.OPTION_APPWIDGET_RESTORE_COMPLETED, true)
                })
            }
        }
        // AppWidgetProvider dispatches onUpdate next. Glance owns that render and option changes.
    }
}
