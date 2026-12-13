package io.github.rsgarrido.sazanami.widget

import androidx.compose.runtime.Composable
import androidx.compose.ui.unit.DpSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.glance.ColorFilter
import androidx.glance.GlanceModifier
import androidx.glance.Image
import androidx.glance.ImageProvider
import androidx.glance.LocalContext
import androidx.glance.LocalSize
import androidx.glance.action.clickable
import androidx.glance.appwidget.GlanceAppWidgetReceiver
import androidx.glance.appwidget.SizeMode
import androidx.glance.appwidget.action.actionRunCallback
import androidx.glance.appwidget.cornerRadius
import androidx.glance.background
import androidx.glance.layout.Alignment
import androidx.glance.layout.Box
import androidx.glance.layout.Column
import androidx.glance.layout.ContentScale
import androidx.glance.layout.Row
import androidx.glance.layout.Spacer
import androidx.glance.layout.fillMaxHeight
import androidx.glance.layout.fillMaxSize
import androidx.glance.layout.fillMaxWidth
import androidx.glance.layout.height
import androidx.glance.layout.padding
import androidx.glance.layout.size
import androidx.glance.layout.width
import androidx.glance.text.FontWeight
import androidx.glance.text.Text
import androidx.glance.text.TextStyle
import io.github.rsgarrido.sazanami.R
import io.github.rsgarrido.sazanami.player.RepeatMode
import io.github.rsgarrido.sazanami.ui.theme.SazanamiSurface

internal enum class ArtworkPlayerLayout(width: Int, height: Int) {
    SMALL(160, 112),
    NARROW(208, 208),
    SHORT(272, 176),
    STACKED(272, 300),
    WIDE(456, 192);

    val size = DpSize(width.dp, height.dp)
    val hasPolicyControls get() = this != SMALL
    val hasInlinePolicyControls get() = hasPolicyControls && this != NARROW
}

internal fun artworkPlayerLayoutFor(size: DpSize): ArtworkPlayerLayout =
    ArtworkPlayerLayout.entries.lastOrNull { size.width >= it.size.width && size.height >= it.size.height }
        ?: ArtworkPlayerLayout.SMALL

internal val artworkPlayerContentScale = ContentScale.Fit

internal fun artworkPlayerTitleLines(layout: ArtworkPlayerLayout, fontScale: Float): Int =
    if ((layout == ArtworkPlayerLayout.STACKED || layout == ArtworkPlayerLayout.WIDE) && fontScale < 1.4f) {
        2
    } else {
        1
    }

class ArtworkPlayerWidget : PlaybackGlanceWidget(PlaybackWidgetProvider.ARTWORK_PLAYER) {
    override val sizeMode: SizeMode = SizeMode.Responsive(ArtworkPlayerLayout.entries.map { it.size }.toSet())

    @Composable
    internal override fun Content(snapshot: NowPlayingWidgetSnapshot, appearance: NowPlayingWidgetAppearance) {
        val layout = artworkPlayerLayoutFor(LocalSize.current)
        val modifier = GlanceModifier.fillMaxSize()
            .background(appearance.background.asGlanceColorProvider())
            .cornerRadius(appearance.widgetCornerRadiusDp.dp)
            .padding(8.dp)
        if (!snapshot.hasMedia) {
            ArtworkPlayerEmpty(appearance, modifier, layout)
        } else if (layout == ArtworkPlayerLayout.WIDE) {
            Row(modifier, verticalAlignment = Alignment.CenterVertically) {
                Artwork(snapshot, GlanceModifier.defaultWeight().fillMaxHeight(), appearance, artworkPlayerContentScale)
                Spacer(GlanceModifier.width(8.dp))
                Column(GlanceModifier.width(256.dp), verticalAlignment = Alignment.CenterVertically) {
                    ArtworkPlayerMetadata(snapshot, appearance, layout, GlanceModifier.fillMaxWidth())
                    Spacer(GlanceModifier.height(8.dp))
                    ArtworkPlayerControls(snapshot, appearance, layout)
                }
            }
        } else {
            Column(modifier, verticalAlignment = Alignment.CenterVertically) {
                if (layout != ArtworkPlayerLayout.SMALL) {
                    Artwork(snapshot, GlanceModifier.defaultWeight().fillMaxWidth(), appearance, artworkPlayerContentScale)
                    Spacer(GlanceModifier.height(4.dp))
                }
                ArtworkPlayerMetadata(
                    snapshot, appearance, layout,
                    if (layout == ArtworkPlayerLayout.SMALL) {
                        GlanceModifier.fillMaxWidth().defaultWeight()
                    } else {
                        GlanceModifier.fillMaxWidth()
                    }
                )
                ArtworkPlayerControls(snapshot, appearance, layout)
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
    val context = LocalContext.current
    val fontScale = context.resources.configuration.fontScale
    Column(
        modifier
            .background(appearance.metadataSurface.asGlanceColorProvider())
            .clickable(openWidgetNowPlaying(context))
            .padding(horizontal = 4.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text(
            text = snapshot.localizedTitle(context),
            style = TextStyle(
                color = appearance.metadataPrimaryText.asGlanceColorProvider(),
                fontSize = 14.sp,
                fontWeight = FontWeight.Medium
            ),
            maxLines = artworkPlayerTitleLines(layout, fontScale)
        )
        if (layout != ArtworkPlayerLayout.SMALL || fontScale < 1.4f) {
            Text(
                text = snapshot.localizedArtist(context),
                style = TextStyle(color = appearance.metadataSecondaryText.asGlanceColorProvider(), fontSize = 12.sp),
                maxLines = 1
            )
        }
    }
}

@Composable
private fun ArtworkPlayerEmpty(
    appearance: NowPlayingWidgetAppearance,
    modifier: GlanceModifier,
    layout: ArtworkPlayerLayout
) {
    val context = LocalContext.current
    Box(modifier.clickable(openWidgetNowPlaying(context)), contentAlignment = Alignment.Center) {
        Column(
            modifier = GlanceModifier.background(appearance.metadataSurface.asGlanceColorProvider())
                .cornerRadius(appearance.panelCornerRadiusDp.dp)
                .padding(8.dp),
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            Image(
                provider = ImageProvider(R.drawable.ic_widget_artwork_placeholder),
                contentDescription = null,
                modifier = GlanceModifier.size(if (layout == ArtworkPlayerLayout.SMALL) 32.dp else 48.dp),
                colorFilter = ColorFilter.tint(appearance.metadataSecondaryText.asGlanceColorProvider())
            )
            Spacer(GlanceModifier.height(4.dp))
            Text(
                text = context.getString(R.string.widget_nothing_playing),
                style = TextStyle(color = appearance.metadataPrimaryText.asGlanceColorProvider(), fontSize = 14.sp),
                maxLines = if (layout == ArtworkPlayerLayout.SMALL) 1 else 2
            )
        }
    }
}

internal fun widgetShuffleIcon(enabled: Boolean): Int =
    if (enabled) R.drawable.ic_widget_shuffle_on else R.drawable.ic_widget_shuffle

internal fun widgetShuffleDescription(enabled: Boolean): Int =
    if (enabled) R.string.widget_shuffle_on_action else R.string.widget_shuffle_off_action

internal fun widgetRepeatIcon(mode: RepeatMode): Int = when (mode) {
    RepeatMode.OFF -> R.drawable.ic_widget_repeat
    RepeatMode.ALL -> R.drawable.ic_widget_repeat_all
    RepeatMode.ONE -> R.drawable.ic_widget_repeat_one
}

internal fun widgetRepeatDescription(mode: RepeatMode): Int = when (mode) {
    RepeatMode.OFF -> R.string.widget_repeat_off_action
    RepeatMode.ALL -> R.string.widget_repeat_all_action
    RepeatMode.ONE -> R.string.widget_repeat_one_action
}

@Composable
internal fun ArtworkPlayerControls(
    snapshot: NowPlayingWidgetSnapshot,
    appearance: NowPlayingWidgetAppearance,
    layout: ArtworkPlayerLayout
) {
    val context = LocalContext.current
    val primaryForeground = if (appearance.renderer == WidgetAppearanceRenderer.SYSTEM_DYNAMIC) {
        WidgetColorToken.SystemOnAccent
    } else {
        WidgetColorToken.Fixed(SazanamiSurface)
    }
    val rowModifier = GlanceModifier.fillMaxWidth()
        .background(appearance.metadataSurface.asGlanceColorProvider())
    Column {
        Row(rowModifier, verticalAlignment = Alignment.CenterVertically) {
            if (layout.hasInlinePolicyControls) {
                ShuffleButton(snapshot, appearance)
                Spacer(GlanceModifier.defaultWeight())
            }
            ArtworkPlayerButton(
                R.drawable.ic_widget_previous, context.getString(R.string.widget_previous),
                snapshot.canPrevious, appearance, actionRunCallback<PreviousWidgetAction>()
            )
            Spacer(GlanceModifier.defaultWeight())
            ArtworkPlayerButton(
                widgetPlayPauseIconResource(snapshot.isPlaying),
                context.getString(widgetPlayPauseDescriptionResource(snapshot.isPlaying)),
                snapshot.canPlayPause, appearance, actionRunCallback<PlayPauseWidgetAction>(),
                foreground = primaryForeground,
                surface = if (snapshot.canPlayPause) appearance.accent else appearance.artworkSurface
            )
            Spacer(GlanceModifier.defaultWeight())
            ArtworkPlayerButton(
                R.drawable.ic_widget_next, context.getString(R.string.widget_next),
                snapshot.canNext, appearance, actionRunCallback<NextWidgetAction>()
            )
            if (layout.hasInlinePolicyControls) {
                Spacer(GlanceModifier.defaultWeight())
                RepeatButton(snapshot, appearance)
            }
        }
        if (layout == ArtworkPlayerLayout.NARROW) {
            Row(rowModifier, verticalAlignment = Alignment.CenterVertically) {
                Spacer(GlanceModifier.defaultWeight())
                ShuffleButton(snapshot, appearance)
                Spacer(GlanceModifier.defaultWeight())
                RepeatButton(snapshot, appearance)
                Spacer(GlanceModifier.defaultWeight())
            }
        }
    }
}

@Composable
private fun ShuffleButton(snapshot: NowPlayingWidgetSnapshot, appearance: NowPlayingWidgetAppearance) {
    val context = LocalContext.current
    val description = if (snapshot.canShuffle) widgetShuffleDescription(snapshot.shuffleEnabled)
        else R.string.widget_shuffle_unavailable
    ArtworkPlayerButton(
        widgetShuffleIcon(snapshot.shuffleEnabled), context.getString(description),
        snapshot.canShuffle, appearance, actionRunCallback<ShuffleWidgetAction>(),
        foreground = if (snapshot.shuffleEnabled) appearance.accent else appearance.controlForeground
    )
}

@Composable
private fun RepeatButton(snapshot: NowPlayingWidgetSnapshot, appearance: NowPlayingWidgetAppearance) {
    val context = LocalContext.current
    val description = if (snapshot.canRepeat) widgetRepeatDescription(snapshot.repeatMode)
        else R.string.widget_repeat_unavailable
    ArtworkPlayerButton(
        widgetRepeatIcon(snapshot.repeatMode), context.getString(description),
        snapshot.canRepeat, appearance, actionRunCallback<RepeatWidgetAction>(),
        foreground = if (snapshot.repeatMode == RepeatMode.OFF) appearance.controlForeground else appearance.accent
    )
}

@Composable
private fun ArtworkPlayerButton(
    icon: Int,
    description: String,
    enabled: Boolean,
    appearance: NowPlayingWidgetAppearance,
    action: androidx.glance.action.Action,
    foreground: WidgetColorToken = appearance.controlForeground,
    surface: WidgetColorToken? = null
) {
    TransportButton(
        icon, description, enabled, 48, foreground, appearance.disabled, surface,
        cornerRadiusDp = 24, action = action, iconPaddingDp = 12
    )
}
