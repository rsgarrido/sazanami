package io.github.rsgarrido.sazanami.ui.player.modern

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.Dp
import io.github.rsgarrido.sazanami.data.PlayerTheme
import io.github.rsgarrido.sazanami.data.Song
import io.github.rsgarrido.sazanami.ui.player.PlayerMorphState
import io.github.rsgarrido.sazanami.ui.player.PlayerPresentation
import io.github.rsgarrido.sazanami.ui.player.PlayerPresentationIdentity
import io.github.rsgarrido.sazanami.ui.state.LocalDirectSeekGestureEnvironment

/** One revision for the screen, shared foreground, resource policy and both morph endpoints. */
internal data class LiveDefaultPlayerConfiguration(
    val applied: DefaultPlayerConfigurationSnapshot,
    val layout: DefaultPlayerLayout,
    val carousel: ModernArtworkCarouselPresentation?,
    val artworkPalette: ModernArtworkPalette? = null
) {
    val plan = DefaultPlayerRuntimePlan.from(applied, layout.arrangement)
    val usesVerticalScroll = usesDefaultPlayerVerticalScroll(applied.appearance, layout, plan)
    val structure = DefaultPlayerMorphStructure.from(applied)
    val layoutBoundary = layout to structure
}

/** Retain the coordinator across collapse. The carousel still follows the expanded content lifetime. */
@Composable
internal fun rememberLiveDefaultPlayerConfiguration(
    identity: PlayerPresentationIdentity,
    committed: DefaultPlayerConfigurationSnapshot,
    morph: PlayerMorphState,
    width: Dp,
    height: Dp,
    preferredLandscapeLayout: ModernLandscapeLayout,
    insets: DefaultPlayerInsets,
    currentSong: Song?,
    previousSong: Song?,
    nextSong: Song?,
    onPreviousClick: () -> Unit,
    onNextClick: () -> Unit,
    composePlayerOverlays: Boolean
): LiveDefaultPlayerConfiguration? {
    if (identity != PlayerPresentationIdentity.Existing(PlayerTheme.DEFAULT)) return null
    val carousel = if (composePlayerOverlays && morph.shouldComposeExpanded && currentSong != null) {
        rememberModernArtworkCarouselPresentation(currentSong, previousSong, nextSong, onPreviousClick, onNextClick)
    } else null
    val seekEnvironment = LocalDirectSeekGestureEnvironment.current
    val applied = rememberAppliedDefaultPlayerConfiguration(
        committed, morph,
        seekActive = { carousel != null && seekEnvironment?.hasActiveDirectSeek == true },
        carouselIdle = { carousel?.state?.isIdle != false }
    )
    val artwork = applied.appearance.artwork
    val needsAspect = carousel != null && artwork.fit == ModernArtworkFit.SHOW_FULL &&
        artwork.immersiveTrackDetailsPlacement == ModernImmersiveTrackDetailsPlacement.OVER_FADE &&
        remember(applied) { DefaultPlayerRuntimePlan.from(applied, DefaultPlayerArrangement.Vertical).trackDetailsFollowArtwork }
    var palette: ModernArtworkPalette? = null
    val fittedArtworkAspect = if (needsAspect) {
        val accent = ModernPlayerDefaults.style().accentColor
        val context = LocalContext.current.applicationContext
        val artworkKey = currentSong?.let(::modernArtworkPaletteCacheKey)
        val load = rememberModernArtworkPaletteLoadState(currentSong, accent)
        palette = load.displayedPalette
        val resolved = !load.isLoading && load.request != null &&
            load.request.artworkKey == artworkKey
        val aspect = load.displayedPalette.artworkAspect
        // Seed the first morph frame from a cached decode. Uncached results wait for a
        // stable endpoint and must belong to the current track before replacing geometry.
        var stableAspect by remember(context) {
            val cached = artworkKey?.let {
                ModernArtworkPaletteRepository.shared(context).cachedOrFailedPalette(it, accent)?.artworkAspect
            }
            mutableStateOf(cached)
        }
        val artworkSettled = carousel?.let {
            it.state.isIdle && modernArtworkPaletteCacheKey(it.songs.current) == artworkKey
        } == true
        val safe = defaultPlayerStructuralActivity(morph.progress, morph.targetPresentation,
            morph.settledPresentation, morph.isDragging, morph.isAnimating, artworkSettled,
            seekEnvironment?.hasActiveDirectSeek == true).canApply
        LaunchedEffect(aspect, safe, resolved) {
            if (safe && resolved) stableAspect = aspect
        }
        stableAspect
    } else null
    val fontScale = LocalDensity.current.fontScale
    val pillHeight = modernAudioQualityPillHeight()
    val layout = remember(width, height, insets, fontScale, applied, preferredLandscapeLayout, fittedArtworkAspect, pillHeight) {
        resolveDefaultPlayerLayout(width, height, insets, fontScale, applied.appearance,
            preferredLandscapeLayout = preferredLandscapeLayout, layoutConfiguration = applied.layout,
            fittedArtworkAspect = fittedArtworkAspect, verticalPillHeight = pillHeight)
    }
    return remember(applied, layout, carousel, palette) { LiveDefaultPlayerConfiguration(applied, layout, carousel, palette) }
}

/** Keep both endpoint owners in agreement during the opt-in pending-measurement handoff. */
internal fun shouldShowExpandedWhileMeasuring(
    liveDefault: LiveDefaultPlayerConfiguration?,
    morph: PlayerMorphState
): Boolean = liveDefault != null && morph.progress > 0f &&
    morph.settledPresentation == PlayerPresentation.Expanded
