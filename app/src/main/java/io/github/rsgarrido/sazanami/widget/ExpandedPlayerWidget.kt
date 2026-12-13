package io.github.rsgarrido.sazanami.widget

import androidx.compose.runtime.Composable
import androidx.compose.ui.unit.DpSize
import androidx.compose.ui.unit.dp
import androidx.glance.GlanceModifier
import androidx.glance.LocalContext
import androidx.glance.LocalSize
import androidx.glance.appwidget.GlanceAppWidgetReceiver
import androidx.glance.appwidget.SizeMode
import androidx.glance.appwidget.cornerRadius
import androidx.glance.background
import androidx.glance.layout.Alignment
import androidx.glance.layout.Column
import androidx.glance.layout.Row
import androidx.glance.layout.Spacer
import androidx.glance.layout.fillMaxHeight
import androidx.glance.layout.fillMaxSize
import androidx.glance.layout.fillMaxWidth
import androidx.glance.layout.height
import androidx.glance.layout.padding
import androidx.glance.layout.size
import androidx.glance.layout.width

internal enum class ExpandedPlayerLayout(
    width: Int,
    height: Int,
    val artworkDp: Int,
    val controls: PlayerWidgetControlLayout = PlayerWidgetControlLayout.INLINE,
    val style: PlayerWidgetSizeStyle = PlayerWidgetSizeStyle.COMPACT,
    val hasRoomForAlbum: Boolean = false
) {
    SMALL(160, 104, 0, PlayerWidgetControlLayout.TRANSPORT),
    NARROW(208, 160, 36, PlayerWidgetControlLayout.TWO_ROWS),
    COMPACT(248, 124, 52),
    REGULAR(272, 144, 68, style = PlayerWidgetSizeStyle.COMFORTABLE),
    TALL(272, 176, 80, style = PlayerWidgetSizeStyle.COMFORTABLE, hasRoomForAlbum = true),
    ROOMY(352, 184, 96, style = PlayerWidgetSizeStyle.ROOMY, hasRoomForAlbum = true);

    val size = DpSize(width.dp, height.dp)
    val horizontalInsetDp get() = if (this == COMPACT) 4 else 8

    fun titleLines(fontScale: Float): Int =
        if (style != PlayerWidgetSizeStyle.COMPACT && fontScale < 1.4f) 2 else 1
}

internal fun expandedPlayerShowsAlbum(
    layout: ExpandedPlayerLayout,
    fontScale: Float,
    showAlbum: Boolean
): Boolean = layout.hasRoomForAlbum && fontScale < 1.3f && showAlbum

class ExpandedPlayerWidget : PlaybackGlanceWidget(PlaybackWidgetProvider.EXPANDED_PLAYER) {
    override val sizeMode: SizeMode = SizeMode.Responsive(ExpandedPlayerLayout.entries.map { it.size }.toSet())

    @Composable
    internal override fun Content(
        snapshot: NowPlayingWidgetSnapshot,
        appearance: NowPlayingWidgetAppearance,
        showAlbum: Boolean
    ) {
        val size = LocalSize.current
        val layout = ExpandedPlayerLayout.entries.firstOrNull { it.size == size } ?: ExpandedPlayerLayout.SMALL
        val fontScale = LocalContext.current.resources.configuration.fontScale
        val modifier = GlanceModifier.fillMaxSize()
            .background(appearance.background.asGlanceColorProvider())
            .cornerRadius(appearance.widgetCornerRadiusDp.dp)
            .padding(horizontal = layout.horizontalInsetDp.dp, vertical = 6.dp)

        if (!snapshot.hasMedia) {
            PlayerWidgetEmpty(appearance, modifier, compact = layout == ExpandedPlayerLayout.SMALL)
            return
        }

        Column(modifier) {
            Row(
                GlanceModifier.fillMaxWidth().defaultWeight(),
                verticalAlignment = Alignment.CenterVertically
            ) {
                if (layout.artworkDp > 0) {
                    Artwork(
                        snapshot,
                        GlanceModifier.size(layout.artworkDp.dp),
                        appearance,
                        artworkPlayerContentScale,
                        seamless = true
                    )
                    Spacer(GlanceModifier.width(8.dp))
                }
                PlayerWidgetMetadata(
                    snapshot = snapshot,
                    appearance = appearance,
                    style = layout.style,
                    titleLines = layout.titleLines(fontScale),
                    showArtist = layout.style != PlayerWidgetSizeStyle.COMPACT || fontScale < 1.5f,
                    showAlbum = expandedPlayerShowsAlbum(layout, fontScale, showAlbum),
                    modifier = GlanceModifier.defaultWeight().fillMaxHeight()
                )
            }
            Spacer(GlanceModifier.height(4.dp))
            if (appearance.isRetro && layout.hasRoomForAlbum) {
                Spacer(GlanceModifier.fillMaxWidth().height(1.dp)
                    .background(appearance.panelOutline.asGlanceColorProvider()))
            }
            PlayerWidgetControls(snapshot, appearance, layout.controls, layout.style)
        }
    }
}

class ExpandedPlayerWidgetReceiver : GlanceAppWidgetReceiver() {
    override val glanceAppWidget = ExpandedPlayerWidget()
}
