package io.github.rsgarrido.sazanami.ui.player.modern

import android.net.Uri
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.consumeWindowInsets
import androidx.compose.foundation.layout.displayCutout
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.requiredSize
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.systemBarsIgnoringVisibility
import androidx.compose.foundation.layout.union
import androidx.compose.foundation.layout.width
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.layout.boundsInRoot
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import io.github.rsgarrido.sazanami.R
import io.github.rsgarrido.sazanami.data.Song
import io.github.rsgarrido.sazanami.player.RepeatMode
import io.github.rsgarrido.sazanami.player.audioquality.AudioQualityInfo
import io.github.rsgarrido.sazanami.player.customization.DefaultPlayerSection
import io.github.rsgarrido.sazanami.ui.state.LocalPlaybackPlayPauseIntent
import io.github.rsgarrido.sazanami.testing.EnglishComposeTestActivity
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test

class DefaultPlayerPresentationTest {
    @get:Rule val compose = createAndroidComposeRule<EnglishComposeTestActivity>()

    @Test
    @OptIn(ExperimentalLayoutApi::class)
    fun legacySlotSpacingAndRegionsSurviveEveryPresetAndArrangement() {
        val preset = mutableStateOf(ModernAppearancePreset.DEFAULT)
        val arrangement = mutableStateOf(DefaultPlayerArrangement.Vertical)
        val bounds = mutableMapOf<DefaultPlayerSection, Rect>()
        var host = Rect.Zero
        lateinit var layout: DefaultPlayerLayout
        val density = Density(0.25f)
        compose.setContent {
            CompositionLocalProvider(LocalDensity provides density) {
                val appearance = preset.value.appearance()
                val width = if (arrangement.value == DefaultPlayerArrangement.Vertical) 412.dp else 1200.dp
                val height = if (arrangement.value == DefaultPlayerArrangement.Vertical) 850.dp else 720.dp
                layout = resolveDefaultPlayerLayout(width, height, appearance = appearance,
                    preferredLandscapeLayout = if (arrangement.value == DefaultPlayerArrangement.WideWaveform)
                        ModernLandscapeLayout.WIDE_WAVEFORM else ModernLandscapeLayout.BALANCED)
                Box(Modifier.requiredSize(width, height)
                    .consumeWindowInsets(WindowInsets.systemBarsIgnoringVisibility.union(WindowInsets.displayCutout))
                    .onGloballyPositioned { host = it.boundsInRoot() }) {
                    @Composable fun slot(section: DefaultPlayerSection, modifier: Modifier) {
                        Box(modifier.onGloballyPositioned { bounds[section] = it.boundsInRoot() })
                    }
                    DefaultPlayerPresentation(
                        appearance = appearance,
                        layout = layout,
                        artwork = { slot(DefaultPlayerSection.ARTWORK, Modifier.size(layout.artworkSize)) },
                        metadata = { slot(DefaultPlayerSection.METADATA, Modifier.fillMaxWidth().height(80.dp)) },
                        utilityActions = { slot(DefaultPlayerSection.UTILITY_ACTIONS, Modifier.fillMaxWidth().height(42.dp)) },
                        progress = { slot(DefaultPlayerSection.PROGRESS, Modifier.fillMaxWidth().height(68.dp)) },
                        controls = { slot(DefaultPlayerSection.PLAYBACK_CONTROLS,
                            Modifier.fillMaxWidth().height(appearance.controls.size.primarySizeDp.dp)) }
                    )
                }
            }
        }
        fun pixels(dp: Int) = with(density) { dp.dp.toPx() }
        for (recipe in ModernAppearancePreset.entries) {
            for (target in DefaultPlayerArrangement.entries) {
                compose.runOnIdle { preset.value = recipe; arrangement.value = target }
                compose.runOnIdle {
                    assertEquals(target, layout.arrangement)
                    assertEquals(DefaultPlayerSection.entries.toSet(), bounds.keys)
                    val art = bounds.getValue(DefaultPlayerSection.ARTWORK)
                    val metadata = bounds.getValue(DefaultPlayerSection.METADATA)
                    val actions = bounds.getValue(DefaultPlayerSection.UTILITY_ACTIONS)
                    val progress = bounds.getValue(DefaultPlayerSection.PROGRESS)
                    val controls = bounds.getValue(DefaultPlayerSection.PLAYBACK_CONTROLS)
                    assertEquals(metadata.bottom, actions.top, 1f)
                    assertEquals(with(density) { layout.artworkSize.toPx() }, art.width, 1f)
                    assertTrue(bounds.values.all { it.left >= host.left - 1f && it.right <= host.right + 1f })
                    when (target) {
                        DefaultPlayerArrangement.Vertical -> {
                            assertEquals(host.top + pixels(12), art.top, 1f)
                            assertEquals(art.bottom + pixels(24), metadata.top, 1f)
                            assertEquals(host.left + pixels(16), metadata.left, 1f)
                            assertEquals(progress.bottom + pixels(18), controls.top, 1f)
                            assertTrue(progress.top >= actions.bottom + pixels(16) - 1f)
                        }
                        DefaultPlayerArrangement.Balanced -> {
                            assertEquals(art.right + with(density) { layout.regionGap.toPx() }, metadata.left, 1f)
                            assertEquals(metadata.left, progress.left, 1f)
                            assertEquals(progress.bottom + pixels(18), controls.top, 1f)
                            assertTrue(progress.top > actions.bottom)
                        }
                        DefaultPlayerArrangement.WideWaveform -> {
                            assertEquals(art.right + with(density) { layout.regionGap.toPx() }, metadata.left, 1f)
                            assertEquals(host.left + pixels(16), progress.left, 1f)
                            assertEquals(host.right - pixels(16), progress.right, 1f)
                            assertTrue(progress.top > art.bottom && progress.top > controls.bottom)
                        }
                    }
                }
            }
        }
    }

    @Test
    fun visualLeavesUseExplicitStateAndDispatchOnlyTheirProvidedCallbacks() {
        val calls = mutableListOf<String>()
        val enabled = mutableStateOf(true)
        val song = Song(1, "Title", "Artist", "Album", 1, 180_000,
            Uri.parse("content://preview/1"), "/preview/1.flac", "/preview", null)
        compose.setContent {
            MaterialTheme {
                CompositionLocalProvider(LocalPlaybackPlayPauseIntent provides true) {
                    Column(Modifier.width(380.dp)) {
                        ModernPlayerMetadataContent(
                            song, AudioQualityInfo("FLAC", 16, 44_100, 830),
                            ModernPlayerDefaults.style(), ModernLayoutAppearance(),
                            onOpenArtistClick = { calls += "artist" },
                            onOpenAlbumClick = { calls += "album" },
                            onTrackInfoClick = { calls += "quality" }
                        )
                        ModernPlayerControlsContent(
                            isPlaying = false, isShuffleEnabled = false, repeatMode = RepeatMode.OFF,
                            onPlayPauseClick = { calls += "play" }, onPreviousClick = { calls += "previous" },
                            onNextClick = { calls += "next" }, onShuffleClick = { calls += "shuffle" },
                            onRepeatClick = { calls += "repeat" }, style = ModernPlayerDefaults.style(),
                            controlsEnabled = enabled.value, modifier = Modifier.testTag("explicit-controls")
                        )
                        ModernPlayerUtilityActions({ calls += "more" }, { calls += "queue" },
                            ModernPlayerDefaults.style().contentColor)
                        // The live adapter must still honor the surrounding optimistic intent.
                        ModernPlayerControls(
                            isPlaying = false, isShuffleEnabled = false, repeatMode = RepeatMode.OFF,
                            onPlayPauseClick = {}, onPreviousClick = {}, onNextClick = {},
                            onShuffleClick = {}, onRepeatClick = {}, style = ModernPlayerDefaults.style(),
                            modifier = Modifier.testTag("live-controls")
                        )
                    }
                }
            }
        }
        val descriptions = listOf(R.string.player_play, R.string.player_previous_song, R.string.player_next_song,
            R.string.player_shuffle_off, R.string.player_repeat_off)
        fun controls(description: Int) = compose.onNode(hasContentDescription(text(description)) and
            hasAnyAncestor(hasTestTag("explicit-controls")))
        descriptions.forEach { controls(it).performClick() }
        compose.onNode(hasContentDescription(text(R.string.player_pause)) and
            hasAnyAncestor(hasTestTag("live-controls"))).assertExists()
        compose.onNode(hasText("Artist") and hasClickAction()).performClick()
        compose.onNode(hasText("Album") and hasClickAction()).performClick()
        compose.onNodeWithText("16 bit  44.1 kHz  830 kbps  FLAC").performClick()
        compose.onNodeWithContentDescription(text(R.string.player_more_actions)).performClick()
        compose.onNodeWithContentDescription(text(R.string.player_open_queues)).performClick()
        val expected = listOf("play", "previous", "next", "shuffle", "repeat", "artist", "album", "quality", "more", "queue")
        compose.runOnIdle { assertEquals(expected, calls); enabled.value = false }
        descriptions.forEach { controls(it).performClick() }
        compose.runOnIdle { assertEquals(expected, calls) }
    }

    private fun text(id: Int) = compose.activity.getString(id)
}
