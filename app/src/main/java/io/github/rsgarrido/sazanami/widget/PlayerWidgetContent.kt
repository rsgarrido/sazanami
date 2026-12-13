package io.github.rsgarrido.sazanami.widget

import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.glance.ColorFilter
import androidx.glance.GlanceModifier
import androidx.glance.Image
import androidx.glance.ImageProvider
import androidx.glance.LocalContext
import androidx.glance.action.Action
import androidx.glance.action.clickable
import androidx.glance.appwidget.action.actionRunCallback
import androidx.glance.appwidget.cornerRadius
import androidx.glance.background
import androidx.glance.layout.Alignment
import androidx.glance.layout.Box
import androidx.glance.layout.Column
import androidx.glance.layout.Row
import androidx.glance.layout.Spacer
import androidx.glance.layout.fillMaxWidth
import androidx.glance.layout.height
import androidx.glance.layout.padding
import androidx.glance.layout.size
import androidx.glance.text.FontFamily
import androidx.glance.text.FontWeight
import androidx.glance.text.Text
import androidx.glance.text.TextStyle
import io.github.rsgarrido.sazanami.R
import io.github.rsgarrido.sazanami.player.RepeatMode
import io.github.rsgarrido.sazanami.ui.theme.SazanamiSurface

internal enum class PlayerWidgetControlLayout { TRANSPORT, TWO_ROWS, INLINE }

internal enum class PlayerWidgetSizeStyle(
    val titleSp: Int,
    val secondarySp: Int,
    val touchDp: Int,
    val iconDp: Int
) {
    COMPACT(14, 12, 48, 24),
    COMFORTABLE(16, 13, 48, 26),
    ROOMY(18, 14, 52, 28)
}

internal val NowPlayingWidgetAppearance.isRetro: Boolean
    get() = renderer != WidgetAppearanceRenderer.SAZANAMI_DEFAULT &&
        renderer != WidgetAppearanceRenderer.SYSTEM_DYNAMIC

internal fun readableWidgetForeground(
    foreground: WidgetColorToken,
    background: WidgetColorToken,
    minimumContrast: Float
): WidgetColorToken {
    if (foreground !is WidgetColorToken.Fixed || background !is WidgetColorToken.Fixed) return foreground
    return WidgetColorToken.Fixed(
        readableColor(foreground.day, background.day, minimumContrast),
        readableColor(foreground.night, background.night, minimumContrast)
    )
}

private fun readableColor(foreground: Color, background: Color, minimumContrast: Float): Color {
    val surfaceLuminance = background.luminance() + 0.05f
    val foregroundLuminance = foreground.luminance() + 0.05f
    val contrast = maxOf(foregroundLuminance, surfaceLuminance) / minOf(foregroundLuminance, surfaceLuminance)
    if (contrast >= minimumContrast) return foreground
    return if (surfaceLuminance / 0.05f >= 1.05f / surfaceLuminance) Color.Black else Color.White
}

@Composable
internal fun PlayerWidgetMetadata(
    snapshot: NowPlayingWidgetSnapshot,
    appearance: NowPlayingWidgetAppearance,
    style: PlayerWidgetSizeStyle,
    titleLines: Int,
    showArtist: Boolean,
    showAlbum: Boolean,
    modifier: GlanceModifier
) {
    val context = LocalContext.current
    val panel = appearance.metadataSurface
    val displayFont = when (appearance.renderer) {
        WidgetAppearanceRenderer.RETRO_RACK,
        WidgetAppearanceRenderer.POCKET_FLIP,
        WidgetAppearanceRenderer.POCKET_DISC -> FontFamily.Monospace
        else -> null
    }
    val secondary = TextStyle(
        color = readableWidgetForeground(appearance.metadataSecondaryText, panel, 4.5f).asGlanceColorProvider(),
        fontSize = style.secondarySp.sp,
        fontFamily = displayFont
    )
    Column(
        modifier.background(panel.asGlanceColorProvider())
            .cornerRadius(appearance.panelCornerRadiusDp.dp)
            .clickable(openWidgetNowPlaying(context))
            .padding(horizontal = 4.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text(
            text = snapshot.localizedTitle(context),
            style = TextStyle(
                color = readableWidgetForeground(appearance.metadataPrimaryText, panel, 4.5f).asGlanceColorProvider(),
                fontSize = style.titleSp.sp,
                fontWeight = if (appearance.isRetro) FontWeight.Bold else FontWeight.Medium,
                fontFamily = displayFont
            ),
            maxLines = titleLines
        )
        if (showArtist) Text(text = snapshot.localizedArtist(context), style = secondary, maxLines = 1)
        if (showAlbum && snapshot.album.isNotBlank()) Text(text = snapshot.album, style = secondary, maxLines = 1)
    }
}

@Composable
internal fun PlayerWidgetEmpty(
    appearance: NowPlayingWidgetAppearance,
    modifier: GlanceModifier,
    compact: Boolean
) {
    val context = LocalContext.current
    val panel = appearance.metadataSurface
    val foreground = readableWidgetForeground(appearance.metadataPrimaryText, panel, 4.5f)
    Box(modifier.clickable(openWidgetNowPlaying(context)), contentAlignment = Alignment.Center) {
        Column(
            modifier = GlanceModifier.background(panel.asGlanceColorProvider())
                .cornerRadius(appearance.panelCornerRadiusDp.dp)
                .padding(8.dp),
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            Image(
                provider = ImageProvider(R.drawable.ic_widget_artwork_placeholder),
                contentDescription = null,
                modifier = GlanceModifier.size(if (compact) 32.dp else 48.dp),
                colorFilter = ColorFilter.tint(foreground.asGlanceColorProvider())
            )
            Spacer(GlanceModifier.height(4.dp))
            Text(
                text = context.getString(R.string.widget_nothing_playing),
                style = TextStyle(color = foreground.asGlanceColorProvider(), fontSize = 14.sp),
                maxLines = if (compact) 1 else 2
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
internal fun PlayerWidgetControls(
    snapshot: NowPlayingWidgetSnapshot,
    appearance: NowPlayingWidgetAppearance,
    controls: PlayerWidgetControlLayout,
    style: PlayerWidgetSizeStyle
) {
    val context = LocalContext.current
    val primaryForeground = if (appearance.renderer == WidgetAppearanceRenderer.SYSTEM_DYNAMIC) {
        WidgetColorToken.SystemOnAccent
    } else {
        readableWidgetForeground(WidgetColorToken.Fixed(SazanamiSurface), appearance.accent, 3f)
    }
    val rowModifier = GlanceModifier.fillMaxWidth()
        .background(appearance.metadataSurface.asGlanceColorProvider())
    Column {
        Row(rowModifier, verticalAlignment = Alignment.CenterVertically) {
            if (controls == PlayerWidgetControlLayout.INLINE) {
                ShuffleButton(snapshot, appearance, style)
                Spacer(GlanceModifier.defaultWeight())
            }
            PlayerWidgetButton(
                R.drawable.ic_widget_previous, context.getString(R.string.widget_previous),
                snapshot.canPrevious, appearance, style, actionRunCallback<PreviousWidgetAction>()
            )
            Spacer(GlanceModifier.defaultWeight())
            PlayerWidgetButton(
                widgetPlayPauseIconResource(snapshot.isPlaying),
                context.getString(widgetPlayPauseDescriptionResource(snapshot.isPlaying)),
                snapshot.canPlayPause, appearance, style, actionRunCallback<PlayPauseWidgetAction>(),
                foreground = primaryForeground,
                surface = if (snapshot.canPlayPause) appearance.accent else appearance.artworkSurface,
                primary = true
            )
            Spacer(GlanceModifier.defaultWeight())
            PlayerWidgetButton(
                R.drawable.ic_widget_next, context.getString(R.string.widget_next),
                snapshot.canNext, appearance, style, actionRunCallback<NextWidgetAction>()
            )
            if (controls == PlayerWidgetControlLayout.INLINE) {
                Spacer(GlanceModifier.defaultWeight())
                RepeatButton(snapshot, appearance, style)
            }
        }
        if (controls == PlayerWidgetControlLayout.TWO_ROWS) {
            Row(rowModifier, verticalAlignment = Alignment.CenterVertically) {
                Spacer(GlanceModifier.defaultWeight())
                ShuffleButton(snapshot, appearance, style)
                Spacer(GlanceModifier.defaultWeight())
                RepeatButton(snapshot, appearance, style)
                Spacer(GlanceModifier.defaultWeight())
            }
        }
    }
}

@Composable
private fun ShuffleButton(
    snapshot: NowPlayingWidgetSnapshot,
    appearance: NowPlayingWidgetAppearance,
    style: PlayerWidgetSizeStyle
) {
    val context = LocalContext.current
    val description = if (snapshot.canShuffle) widgetShuffleDescription(snapshot.shuffleEnabled)
        else R.string.widget_shuffle_unavailable
    PlayerWidgetButton(
        widgetShuffleIcon(snapshot.shuffleEnabled), context.getString(description),
        snapshot.canShuffle, appearance, style, actionRunCallback<ShuffleWidgetAction>(),
        foreground = if (snapshot.shuffleEnabled) appearance.accent else appearance.controlForeground
    )
}

@Composable
private fun RepeatButton(
    snapshot: NowPlayingWidgetSnapshot,
    appearance: NowPlayingWidgetAppearance,
    style: PlayerWidgetSizeStyle
) {
    val context = LocalContext.current
    val description = if (snapshot.canRepeat) widgetRepeatDescription(snapshot.repeatMode)
        else R.string.widget_repeat_unavailable
    PlayerWidgetButton(
        widgetRepeatIcon(snapshot.repeatMode), context.getString(description),
        snapshot.canRepeat, appearance, style, actionRunCallback<RepeatWidgetAction>(),
        foreground = if (snapshot.repeatMode == RepeatMode.OFF) appearance.controlForeground else appearance.accent
    )
}

@Composable
private fun PlayerWidgetButton(
    icon: Int,
    description: String,
    enabled: Boolean,
    appearance: NowPlayingWidgetAppearance,
    style: PlayerWidgetSizeStyle,
    action: Action,
    foreground: WidgetColorToken = appearance.controlForeground,
    surface: WidgetColorToken? = appearance.controlSurface,
    primary: Boolean = false
) {
    val iconDp = style.iconDp + if (primary) 4 else 0
    TransportButton(
        icon = icon,
        description = description,
        enabled = enabled,
        edgeDp = style.touchDp,
        enabledColor = readableWidgetForeground(foreground, surface ?: appearance.metadataSurface, 3f),
        disabledColor = appearance.disabled,
        surfaceColor = surface,
        cornerRadiusDp = if (appearance.isRetro) appearance.controlCornerRadiusDp else style.touchDp / 2,
        action = action,
        iconPaddingDp = (style.touchDp - iconDp) / 2
    )
}
