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
import androidx.glance.layout.ContentScale
import androidx.glance.layout.Row
import androidx.glance.layout.Spacer
import androidx.glance.layout.fillMaxHeight
import androidx.glance.layout.fillMaxSize
import androidx.glance.layout.fillMaxWidth
import androidx.glance.layout.height
import androidx.glance.layout.padding
import androidx.glance.layout.width

internal enum class ArtworkPlayerLayout(
    width: Int,
    height: Int,
    val controls: PlayerWidgetControlLayout = PlayerWidgetControlLayout.INLINE,
    val style: PlayerWidgetSizeStyle = PlayerWidgetSizeStyle.COMPACT,
    val titleLines: Int = 1
) {
    SMALL(160, 112, PlayerWidgetControlLayout.TRANSPORT),
    NARROW(208, 208, PlayerWidgetControlLayout.TWO_ROWS),
    SHORT(272, 176),
    STACKED(272, 300, style = PlayerWidgetSizeStyle.COMFORTABLE, titleLines = 2),
    WIDE(456, 192, style = PlayerWidgetSizeStyle.COMFORTABLE, titleLines = 2),
    // Same width as WIDE so a taller host always has a closer fitting stacked alternative.
    STACKED_WIDE(456, 304, style = PlayerWidgetSizeStyle.ROOMY),
    STACKED_ROOMY(336, 340, style = PlayerWidgetSizeStyle.ROOMY, titleLines = 2);

    val size = DpSize(width.dp, height.dp)
    val hasPolicyControls get() = controls != PlayerWidgetControlLayout.TRANSPORT
    val hasInlinePolicyControls get() = controls == PlayerWidgetControlLayout.INLINE
}

internal fun artworkPlayerLayoutFor(size: DpSize): ArtworkPlayerLayout =
    ArtworkPlayerLayout.entries.lastOrNull { size.width >= it.size.width && size.height >= it.size.height }
        ?: ArtworkPlayerLayout.SMALL

internal val artworkPlayerContentScale = ContentScale.Fit

internal fun artworkPlayerTitleLines(layout: ArtworkPlayerLayout, fontScale: Float): Int =
    if (fontScale < 1.4f) layout.titleLines else 1

class ArtworkPlayerWidget : PlaybackGlanceWidget(PlaybackWidgetProvider.ARTWORK_PLAYER) {
    override val sizeMode: SizeMode = SizeMode.Responsive(ArtworkPlayerLayout.entries.map { it.size }.toSet())

    @Composable
    internal override fun Content(
        snapshot: NowPlayingWidgetSnapshot,
        appearance: NowPlayingWidgetAppearance,
        showAlbum: Boolean
    ) {
        val layout = artworkPlayerLayoutFor(LocalSize.current)
        val modifier = GlanceModifier.fillMaxSize()
            .background(appearance.background.asGlanceColorProvider())
            .cornerRadius(appearance.widgetCornerRadiusDp.dp)
            .padding(8.dp)
        if (!snapshot.hasMedia) {
            PlayerWidgetEmpty(appearance, modifier, compact = layout == ArtworkPlayerLayout.SMALL)
        } else if (layout == ArtworkPlayerLayout.WIDE) {
            Row(modifier, verticalAlignment = Alignment.CenterVertically) {
                Artwork(snapshot, GlanceModifier.defaultWeight().fillMaxHeight(), appearance, artworkPlayerContentScale, seamless = true)
                Spacer(GlanceModifier.width(8.dp))
                Column(GlanceModifier.width(256.dp)) {
                    ArtworkPlayerMetadata(snapshot, appearance, layout, GlanceModifier.fillMaxWidth())
                    Spacer(GlanceModifier.height(6.dp))
                    PlayerWidgetControls(snapshot, appearance, layout.controls, layout.style)
                }
            }
        } else {
            Column(modifier) {
                val metadata = GlanceModifier.fillMaxWidth()
                if (layout != ArtworkPlayerLayout.SMALL) {
                    Artwork(snapshot, GlanceModifier.defaultWeight().fillMaxWidth(), appearance, artworkPlayerContentScale, seamless = true)
                    Spacer(GlanceModifier.height(4.dp))
                }
                ArtworkPlayerMetadata(
                    snapshot, appearance, layout,
                    if (layout == ArtworkPlayerLayout.SMALL) metadata.defaultWeight() else metadata
                )
                PlayerWidgetControls(snapshot, appearance, layout.controls, layout.style)
            }
        }
    }
}

class ArtworkPlayerWidgetReceiver : GlanceAppWidgetReceiver() {
    override val glanceAppWidget = ArtworkPlayerWidget()
}

@Composable
private fun ArtworkPlayerMetadata(
    snapshot: NowPlayingWidgetSnapshot,
    appearance: NowPlayingWidgetAppearance,
    layout: ArtworkPlayerLayout,
    modifier: GlanceModifier
) {
    val fontScale = LocalContext.current.resources.configuration.fontScale
    PlayerWidgetMetadata(
        snapshot = snapshot,
        appearance = appearance,
        style = layout.style,
        titleLines = artworkPlayerTitleLines(layout, fontScale),
        showArtist = layout != ArtworkPlayerLayout.SMALL || fontScale < 1.4f,
        showAlbum = false,
        modifier = modifier
    )
}
