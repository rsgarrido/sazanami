package io.github.rsgarrido.sazanami.widget

import android.content.ComponentName
import android.content.Context
import androidx.glance.appwidget.GlanceAppWidgetReceiver

internal enum class PlaybackWidgetProvider(
    val receiver: Class<out GlanceAppWidgetReceiver>,
    val appearanceModes: List<WidgetAppearanceMode>
) {
    NOW_PLAYING(NowPlayingWidgetReceiver::class.java, WidgetAppearanceMode.entries),
    ARTWORK_PLAYER(
        ArtworkPlayerWidgetReceiver::class.java,
        listOf(
            WidgetAppearanceMode.FOLLOW_PLAYER_THEME,
            WidgetAppearanceMode.SAZANAMI_DEFAULT,
            WidgetAppearanceMode.SYSTEM_DYNAMIC
        )
    );

    fun component(context: Context) = ComponentName(context, receiver)

    fun createWidget(): PlaybackGlanceWidget = when (this) {
        NOW_PLAYING -> NowPlayingWidget()
        ARTWORK_PLAYER -> ArtworkPlayerWidget()
    }

    fun compatibleAppearance(mode: WidgetAppearanceMode): WidgetAppearanceMode =
        mode.takeIf { it in appearanceModes } ?: WidgetAppearanceMode.FOLLOW_PLAYER_THEME

    fun renderAppearance(mode: WidgetAppearanceMode): WidgetAppearanceMode {
        val compatible = compatibleAppearance(mode)
        // Default is currently the only in-app player theme with an Artwork Player treatment.
        return if (this == ARTWORK_PLAYER && compatible == WidgetAppearanceMode.FOLLOW_PLAYER_THEME) {
            WidgetAppearanceMode.SAZANAMI_DEFAULT
        } else {
            compatible
        }
    }

    companion object {
        fun forComponent(context: Context, component: ComponentName?): PlaybackWidgetProvider? =
            entries.firstOrNull { it.component(context) == component }
    }
}
