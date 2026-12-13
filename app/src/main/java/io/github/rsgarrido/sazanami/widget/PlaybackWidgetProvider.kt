package io.github.rsgarrido.sazanami.widget

import android.content.ComponentName
import android.content.Context
import androidx.annotation.StringRes
import androidx.glance.appwidget.GlanceAppWidgetReceiver
import io.github.rsgarrido.sazanami.R
import io.github.rsgarrido.sazanami.data.visual.WidgetArtworkTier

internal enum class PlaybackWidgetProvider(
    val receiver: Class<out GlanceAppWidgetReceiver>,
    @StringRes val label: Int,
    val supportsAlbum: Boolean = false,
    val artworkTier: WidgetArtworkTier? = null
) {
    NOW_PLAYING(NowPlayingWidgetReceiver::class.java, R.string.widget_name),
    ARTWORK_PLAYER(
        ArtworkPlayerWidgetReceiver::class.java, R.string.widget_artwork_player_name,
        artworkTier = WidgetArtworkTier.ARTWORK
    ),
    EXPANDED_PLAYER(
        ExpandedPlayerWidgetReceiver::class.java, R.string.widget_expanded_player_name,
        supportsAlbum = true, artworkTier = WidgetArtworkTier.EXPANDED
    );

    val appearanceModes: List<WidgetAppearanceMode> get() = WidgetAppearanceMode.entries

    fun component(context: Context) = ComponentName(context, receiver)

    fun createWidget(): PlaybackGlanceWidget = when (this) {
        NOW_PLAYING -> NowPlayingWidget()
        ARTWORK_PLAYER -> ArtworkPlayerWidget()
        EXPANDED_PLAYER -> ExpandedPlayerWidget()
    }

    fun compatibleAppearance(mode: WidgetAppearanceMode): WidgetAppearanceMode =
        mode.takeIf { it in appearanceModes } ?: WidgetAppearanceMode.FOLLOW_PLAYER_THEME

    companion object {
        fun forComponent(context: Context, component: ComponentName?): PlaybackWidgetProvider? =
            entries.firstOrNull { it.component(context) == component }
    }
}
