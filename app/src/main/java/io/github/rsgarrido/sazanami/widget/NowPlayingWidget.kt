package io.github.rsgarrido.sazanami.widget

import android.appwidget.AppWidgetManager
import android.content.Context
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.produceState
import androidx.compose.ui.unit.DpSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.datastore.preferences.core.Preferences
import androidx.glance.ColorFilter
import androidx.glance.GlanceId
import androidx.glance.GlanceModifier
import androidx.glance.Image
import androidx.glance.ImageProvider
import androidx.glance.LocalSize
import androidx.glance.LocalContext
import androidx.glance.currentState
import androidx.glance.appwidget.GlanceAppWidget
import androidx.glance.appwidget.GlanceAppWidgetManager
import androidx.glance.appwidget.SizeMode
import androidx.glance.appwidget.action.actionRunCallback
import androidx.glance.appwidget.cornerRadius
import androidx.glance.appwidget.provideContent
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
import androidx.glance.action.clickable
import androidx.glance.state.GlanceStateDefinition
import androidx.glance.text.FontWeight
import androidx.glance.text.Text
import androidx.glance.text.TextStyle
import io.github.rsgarrido.sazanami.R
import io.github.rsgarrido.sazanami.data.preferences.AppPreferencesRepository
import io.github.rsgarrido.sazanami.data.visual.WidgetArtworkCache
import io.github.rsgarrido.sazanami.localization.appLanguageContext
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlin.math.roundToInt

internal enum class NowPlayingWidgetLayout { COMPACT, STANDARD }

internal enum class CompactPlayerGeometry { TIGHT, LEGACY, ROOMY }

internal fun compactPlayerGeometryFor(size: DpSize, renderer: WidgetAppearanceRenderer): CompactPlayerGeometry =
    when {
        size.width < COMPACT_SIZE.width || size.height < COMPACT_SIZE.height -> CompactPlayerGeometry.TIGHT
        size.width >= ROOMY_COMPACT_SIZE.width &&
            (renderer == WidgetAppearanceRenderer.SAZANAMI_DEFAULT ||
                renderer == WidgetAppearanceRenderer.SYSTEM_DYNAMIC) -> CompactPlayerGeometry.ROOMY
        else -> CompactPlayerGeometry.LEGACY
    }

internal data class WidgetMetadataLinePolicy(
    val titleMaxLines: Int,
    val artistMaxLines: Int
)

internal fun nowPlayingWidgetLayoutFor(heightDp: Float): NowPlayingWidgetLayout =
    if (heightDp >= STANDARD_MIN_HEIGHT_DP) NowPlayingWidgetLayout.STANDARD
    else NowPlayingWidgetLayout.COMPACT

internal fun widgetMetadataLinePolicyFor(
    layout: NowPlayingWidgetLayout
): WidgetMetadataLinePolicy = when (layout) {
    NowPlayingWidgetLayout.COMPACT -> WidgetMetadataLinePolicy(
        titleMaxLines = 1,
        artistMaxLines = 1
    )
    NowPlayingWidgetLayout.STANDARD -> WidgetMetadataLinePolicy(
        titleMaxLines = 2,
        artistMaxLines = 1
    )
}

internal fun widgetContentPaddingDpFor(
    renderer: WidgetAppearanceRenderer,
    layout: NowPlayingWidgetLayout
): Int = when {
    layout == NowPlayingWidgetLayout.COMPACT -> 8
    renderer == WidgetAppearanceRenderer.POCKET_CASSETTE ||
        renderer == WidgetAppearanceRenderer.CLASSIC_WHEEL ||
        renderer == WidgetAppearanceRenderer.RETRO_RACK ||
        renderer == WidgetAppearanceRenderer.POCKET_FLIP -> 3
    else -> 8
}

internal fun expandedArtworkEdgeDpFor(
    widgetHeightDp: Float,
    widgetWidthDp: Float,
    reservedVerticalSpaceDp: Int,
    minimumEdgeDp: Int,
    maximumWidthFraction: Float = 0.52f
): Int {
    val heightDrivenEdgeDp = (widgetHeightDp - reservedVerticalSpaceDp).roundToInt()
    val widthBoundEdgeDp = (widgetWidthDp * maximumWidthFraction).roundToInt()
    return minOf(heightDrivenEdgeDp, widthBoundEdgeDp).coerceAtLeast(minimumEdgeDp)
}

internal fun widgetPlayPauseDescriptionResource(isPlaying: Boolean): Int =
    if (isPlaying) R.string.widget_pause else R.string.widget_play

internal fun widgetPlayPauseIconResource(isPlaying: Boolean): Int =
    if (isPlaying) R.drawable.ic_widget_pause else R.drawable.ic_widget_play

internal fun widgetEmptyArtworkEdgeDp(layout: NowPlayingWidgetLayout): Int =
    if (layout == NowPlayingWidgetLayout.STANDARD) 64 else 40

abstract class PlaybackGlanceWidget internal constructor(
    private val provider: PlaybackWidgetProvider
) : GlanceAppWidget() {
    final override val stateDefinition: GlanceStateDefinition<Preferences> = WidgetPresentationState

    override suspend fun provideGlance(context: Context, id: GlanceId) {
        val appWidgetManager = GlanceAppWidgetManager(context)
        val appWidgetId = appWidgetManager.getAppWidgetId(id)
        val store = NowPlayingWidgetSnapshotStore(context)
        val widgetPreferences = NowPlayingWidgetPreferences(context)
        val appPreferences = AppPreferencesRepository.getInstance(context)
        appPreferences.awaitLoadedState()
        provideContent {
            // Reading the revision makes service publications observable to an existing session.
            currentState<Preferences>()[NOW_PLAYING_PRESENTATION_REVISION]
            val currentAppPreferences by appPreferences.state.collectAsState()
            val snapshot = NowPlayingWidgetLiveState.snapshot ?: store.readCold()
            val appearance = resolveWidgetAppearance(
                mode = provider.compatibleAppearance(widgetPreferences.load(appWidgetId, provider)),
                preferences = currentAppPreferences
            )
            // Resolve inside the revision-observing composition so existing Glance sessions also
            // obtain the latest official app locale. Snapshots remain raw media metadata.
            CompositionLocalProvider(LocalContext provides LocalContext.current.appLanguageContext()) {
                val artworkUri = widgetHostArtworkUri(context.packageName, snapshot.artworkUri)
                val tier = provider.artworkTier
                val presentation = if (tier != null && artworkUri != null) {
                    // Re-key the state as well as its coroutine so a new item cannot briefly
                    // render the completed image from the previous artwork URI.
                    val prepared by key(artworkUri, tier) {
                        produceState<String?>(null, snapshot.mediaIdentity) {
                            val result = WidgetArtworkCache.prepare(context, artworkUri, tier)
                            val current = NowPlayingWidgetLiveState.snapshot
                            if (current == null || current.artworkUri == snapshot.artworkUri) {
                                value = result?.toString()
                            }
                        }
                    }
                    snapshot.copy(artworkUri = prepared)
                } else {
                    snapshot
                }
                Content(
                    presentation, appearance,
                    showAlbum = provider.supportsAlbum && widgetPreferences.showAlbum(appWidgetId, provider)
                )
            }
        }
    }

    @Composable
    internal abstract fun Content(
        snapshot: NowPlayingWidgetSnapshot,
        appearance: NowPlayingWidgetAppearance,
        showAlbum: Boolean
    )

    final override suspend fun onDelete(context: Context, glanceId: GlanceId) {
        val appWidgetId = GlanceAppWidgetManager(context).getAppWidgetId(glanceId)
        withContext(Dispatchers.IO) {
            if (AppWidgetManager.getInstance(context).getAppWidgetInfo(appWidgetId) == null) {
                NowPlayingWidgetPreferences(context).delete(appWidgetId)
            }
        }
    }
}

class NowPlayingWidget : PlaybackGlanceWidget(PlaybackWidgetProvider.NOW_PLAYING) {
    override val sizeMode: SizeMode = SizeMode.Responsive(
        setOf(TIGHT_COMPACT_SIZE, COMPACT_SIZE, STANDARD_SIZE, ROOMY_COMPACT_SIZE, ROOMY_STANDARD_SIZE)
    )

    @Composable
    internal override fun Content(
        snapshot: NowPlayingWidgetSnapshot,
        appearance: NowPlayingWidgetAppearance,
        showAlbum: Boolean
    ) {
        NowPlayingWidgetContent(snapshot, appearance)
    }
}

class NowPlayingWidgetReceiver : PlaybackWidgetReceiver(PlaybackWidgetProvider.NOW_PLAYING) {
    override val glanceAppWidget: GlanceAppWidget = NowPlayingWidget()
}

@Composable
private fun NowPlayingWidgetContent(
    snapshot: NowPlayingWidgetSnapshot,
    appearance: NowPlayingWidgetAppearance
) {
    val size = LocalSize.current
    val layout = nowPlayingWidgetLayoutFor(size.height.value)
    val rendererLayout = widgetRendererLayoutFor(appearance.renderer, layout)
    val geometry = compactPlayerGeometryFor(size, appearance.renderer)
    val isTight = geometry == CompactPlayerGeometry.TIGHT
    val roomy = geometry == CompactPlayerGeometry.ROOMY
    val contentPaddingDp = if (snapshot.hasMedia) {
        widgetContentPaddingDpFor(appearance.renderer, layout)
    } else {
        8
    }
    val verticalPaddingDp = when {
        isTight -> 2
        rendererLayout == WidgetRendererLayout.NEUTRAL_COMPACT -> 4
        else -> contentPaddingDp
    }
    Box(
        modifier = GlanceModifier
            .fillMaxSize()
            .background(appearance.background.asGlanceColorProvider())
            .cornerRadius(appearance.widgetCornerRadiusDp.dp)
            .padding(horizontal = if (isTight) 8.dp else contentPaddingDp.dp, vertical = verticalPaddingDp.dp),
        contentAlignment = Alignment.Center
    ) {
        if (!snapshot.hasMedia) {
            EmptyWidgetContent(layout, appearance, tight = isTight)
        } else if (isTight) {
            CompactWidgetContent(snapshot, appearance, buttonDp = 36, showArtwork = false)
        } else {
            when (rendererLayout) {
                WidgetRendererLayout.NEUTRAL_COMPACT ->
                    CompactWidgetContent(snapshot, appearance, buttonDp = if (roomy) 48 else 32)
                WidgetRendererLayout.NEUTRAL_STANDARD ->
                    StandardWidgetContent(snapshot, appearance, buttonDp = if (roomy) 48 else 38)
                WidgetRendererLayout.RETRO_RACK_COMPACT ->
                    RetroRackCompactWidgetContent(snapshot, appearance)
                WidgetRendererLayout.RETRO_RACK_STANDARD ->
                    RetroRackStandardWidgetContent(snapshot, appearance)
                WidgetRendererLayout.POCKET_CASSETTE_COMPACT ->
                    PocketCassetteCompactWidgetContent(snapshot, appearance)
                WidgetRendererLayout.POCKET_CASSETTE_STANDARD ->
                    PocketCassetteStandardWidgetContent(snapshot, appearance)
                WidgetRendererLayout.CLASSIC_WHEEL_COMPACT ->
                    ClassicWheelCompactWidgetContent(snapshot, appearance)
                WidgetRendererLayout.CLASSIC_WHEEL_STANDARD ->
                    ClassicWheelStandardWidgetContent(snapshot, appearance)
                WidgetRendererLayout.POCKET_FLIP_COMPACT ->
                    PocketFlipCompactWidgetContent(snapshot, appearance)
                WidgetRendererLayout.POCKET_FLIP_STANDARD ->
                    PocketFlipStandardWidgetContent(snapshot, appearance)
                WidgetRendererLayout.POCKET_DISC_COMPACT ->
                    PocketDiscCompactWidgetContent(snapshot, appearance)
                WidgetRendererLayout.POCKET_DISC_STANDARD ->
                    PocketDiscStandardWidgetContent(snapshot, appearance)
            }
        }
    }
}

@Composable
private fun CompactWidgetContent(
    snapshot: NowPlayingWidgetSnapshot,
    appearance: NowPlayingWidgetAppearance,
    buttonDp: Int,
    showArtwork: Boolean = true
) {
    Row(
        modifier = GlanceModifier.fillMaxSize(),
        verticalAlignment = Alignment.CenterVertically
    ) {
        if (showArtwork) {
            Artwork(snapshot, 44, appearance)
            Spacer(GlanceModifier.width(8.dp))
        }
        Metadata(
            snapshot,
            GlanceModifier.defaultWeight(),
            appearance,
            NowPlayingWidgetLayout.COMPACT
        )
        Spacer(GlanceModifier.width(4.dp))
        TransportControls(snapshot, buttonDp, appearance)
    }
}

@Composable
private fun StandardWidgetContent(
    snapshot: NowPlayingWidgetSnapshot,
    appearance: NowPlayingWidgetAppearance,
    buttonDp: Int
) {
    Row(
        modifier = GlanceModifier.fillMaxSize(),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Artwork(snapshot, 88, appearance)
        Spacer(GlanceModifier.width(12.dp))
        Column(GlanceModifier.defaultWeight().fillMaxHeight()) {
            Metadata(
                snapshot,
                GlanceModifier.fillMaxWidth().defaultWeight(),
                appearance,
                NowPlayingWidgetLayout.STANDARD
            )
            TransportControls(snapshot, buttonDp, appearance)
        }
    }
}

@Composable
private fun EmptyWidgetContent(
    layout: NowPlayingWidgetLayout,
    appearance: NowPlayingWidgetAppearance,
    tight: Boolean
) {
    val context = LocalContext.current
    Row(
        modifier = GlanceModifier
            .fillMaxSize()
            .clickable(openWidgetNowPlaying(context)),
        verticalAlignment = Alignment.CenterVertically
    ) {
        if (!tight) {
            Image(
                provider = ImageProvider(R.drawable.ic_widget_artwork_placeholder),
                contentDescription = null,
                modifier = GlanceModifier.size(widgetEmptyArtworkEdgeDp(layout).dp),
                colorFilter = ColorFilter.tint(appearance.secondaryText.asGlanceColorProvider())
            )
            Spacer(GlanceModifier.width(10.dp))
        }
        Column(GlanceModifier.defaultWeight()) {
            Text(
                text = context.getString(R.string.widget_nothing_playing),
                style = TextStyle(
                    color = appearance.primaryText.asGlanceColorProvider(),
                    fontSize = 15.sp,
                    fontWeight = FontWeight.Medium
                ),
                maxLines = 1
            )
            if (!tight) {
                Text(
                    text = context.getString(R.string.widget_open_sazanami),
                    style = TextStyle(
                        color = appearance.secondaryText.asGlanceColorProvider(),
                        fontSize = 12.sp
                    ),
                    maxLines = 1
                )
            }
        }
    }
}

@Composable
internal fun Artwork(
    snapshot: NowPlayingWidgetSnapshot,
    edgeDp: Int,
    appearance: NowPlayingWidgetAppearance,
    contentScale: ContentScale = ContentScale.Crop
) {
    Artwork(snapshot, GlanceModifier.size(edgeDp.dp), appearance, contentScale)
}

@Composable
internal fun Artwork(
    snapshot: NowPlayingWidgetSnapshot,
    modifier: GlanceModifier,
    appearance: NowPlayingWidgetAppearance,
    contentScale: ContentScale,
    seamless: Boolean = false
) {
    val context = LocalContext.current
    val artworkUri = widgetHostArtworkUri(context.packageName, snapshot.artworkUri)
    val presentation = widgetArtworkPresentation(artworkUri != null)
    val framedArt = if (seamless && presentation == WidgetArtworkPresentation.ARTWORK) {
        modifier
    } else {
        modifier.background(appearance.artworkSurface.asGlanceColorProvider())
    }
    val artworkRadiusDp = if (seamless && appearance.isRetro) {
        appearance.artworkCornerRadiusDp.coerceAtMost(8)
    } else {
        appearance.artworkCornerRadiusDp
    }
    Image(
        provider = when (presentation) {
            WidgetArtworkPresentation.ARTWORK ->
                androidx.glance.appwidget.ImageProvider(checkNotNull(artworkUri))
            WidgetArtworkPresentation.PLACEHOLDER ->
                ImageProvider(R.drawable.ic_widget_artwork_placeholder)
        },
        contentDescription = context.getString(R.string.widget_open_player_artwork),
        modifier = framedArt
            .cornerRadius(artworkRadiusDp.dp)
            .clickable(openWidgetNowPlaying(context)),
        contentScale = contentScale,
        colorFilter = if (presentation == WidgetArtworkPresentation.PLACEHOLDER) {
            ColorFilter.tint(appearance.artworkPlaceholderTint.asGlanceColorProvider())
        } else {
            null
        }
    )
}

@Composable
private fun Metadata(
    snapshot: NowPlayingWidgetSnapshot,
    modifier: GlanceModifier,
    appearance: NowPlayingWidgetAppearance,
    layout: NowPlayingWidgetLayout
) {
    val linePolicy = widgetMetadataLinePolicyFor(layout)
    val context = LocalContext.current
    Column(
        modifier = modifier.clickable(openWidgetNowPlaying(context)),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text(
            text = snapshot.localizedTitle(context),
            style = TextStyle(
                color = appearance.metadataPrimaryText.asGlanceColorProvider(),
                fontSize = 14.sp,
                fontWeight = FontWeight.Medium
            ),
            maxLines = linePolicy.titleMaxLines
        )
        if (layout == NowPlayingWidgetLayout.STANDARD) {
            Spacer(GlanceModifier.height(2.dp))
        }
        Text(
            text = snapshot.localizedArtist(context),
            style = TextStyle(
                color = appearance.metadataSecondaryText.asGlanceColorProvider(),
                fontSize = 12.sp
            ),
            maxLines = linePolicy.artistMaxLines
        )
    }
}

@Composable
internal fun TransportControls(
    snapshot: NowPlayingWidgetSnapshot,
    edgeDp: Int,
    appearance: NowPlayingWidgetAppearance,
    itemSpacingDp: Int = 0
) {
    val context = LocalContext.current
    Row(verticalAlignment = Alignment.CenterVertically) {
        TransportButton(
            icon = R.drawable.ic_widget_previous,
            description = context.getString(R.string.widget_previous),
            enabled = snapshot.canPrevious,
            edgeDp = edgeDp,
            enabledColor = appearance.controlForeground,
            disabledColor = appearance.disabled,
            surfaceColor = appearance.controlSurface,
            cornerRadiusDp = appearance.controlCornerRadiusDp,
            action = actionRunCallback<PreviousWidgetAction>()
        )
        if (itemSpacingDp > 0) {
            Spacer(GlanceModifier.width(itemSpacingDp.dp))
        }
        TransportButton(
            icon = widgetPlayPauseIconResource(snapshot.isPlaying),
            description = context.getString(widgetPlayPauseDescriptionResource(snapshot.isPlaying)),
            enabled = snapshot.canPlayPause,
            edgeDp = edgeDp,
            enabledColor = appearance.accent,
            disabledColor = appearance.disabled,
            surfaceColor = appearance.controlSurface,
            cornerRadiusDp = appearance.controlCornerRadiusDp,
            action = actionRunCallback<PlayPauseWidgetAction>()
        )
        if (itemSpacingDp > 0) {
            Spacer(GlanceModifier.width(itemSpacingDp.dp))
        }
        TransportButton(
            icon = R.drawable.ic_widget_next,
            description = context.getString(R.string.widget_next),
            enabled = snapshot.canNext,
            edgeDp = edgeDp,
            enabledColor = appearance.controlForeground,
            disabledColor = appearance.disabled,
            surfaceColor = appearance.controlSurface,
            cornerRadiusDp = appearance.controlCornerRadiusDp,
            action = actionRunCallback<NextWidgetAction>()
        )
    }
}

@Composable
internal fun TransportButton(
    icon: Int,
    description: String,
    enabled: Boolean,
    edgeDp: Int,
    enabledColor: WidgetColorToken,
    disabledColor: WidgetColorToken,
    surfaceColor: WidgetColorToken?,
    cornerRadiusDp: Int,
    action: androidx.glance.action.Action,
    iconPaddingDp: Int = 5
) {
    val surfaceModifier = if (surfaceColor == null) {
        GlanceModifier.size(edgeDp.dp)
    } else {
        GlanceModifier
            .size(edgeDp.dp)
            .background(surfaceColor.asGlanceColorProvider())
            .cornerRadius(cornerRadiusDp.dp)
    }
    val modifier = surfaceModifier
        .padding(iconPaddingDp.dp)
        .let { base -> if (enabled) base.clickable(action) else base }
    Image(
        provider = ImageProvider(icon),
        contentDescription = description,
        modifier = modifier,
        colorFilter = ColorFilter.tint(
            if (enabled) enabledColor.asGlanceColorProvider()
            else disabledColor.asGlanceColorProvider()
        )
    )
}

private const val STANDARD_MIN_HEIGHT_DP = 96f
private val TIGHT_COMPACT_SIZE = DpSize(180.dp, 40.dp)
private val COMPACT_SIZE = DpSize(250.dp, 56.dp)
private val ROOMY_COMPACT_SIZE = DpSize(280.dp, 56.dp)
private val ROOMY_STANDARD_SIZE = DpSize(280.dp, 120.dp)
private val STANDARD_SIZE = DpSize(250.dp, 120.dp)
