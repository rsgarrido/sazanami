package io.github.rsgarrido.sazanami.ui

import androidx.activity.compose.BackHandler
import io.github.rsgarrido.sazanami.ui.player.pockethorizon.*
import io.github.rsgarrido.sazanami.data.PocketHorizonAppearance
import io.github.rsgarrido.sazanami.data.PocketHorizonConsoleFinish
import io.github.rsgarrido.sazanami.data.PocketHorizonLcdPalette
import io.github.rsgarrido.sazanami.data.PocketHorizonWaveTreatment
import android.net.Uri
import android.util.Log
import android.view.KeyEvent
import androidx.test.platform.app.InstrumentationRegistry
import io.github.rsgarrido.sazanami.ui.state.LocalDirectSeekPreview
import io.github.rsgarrido.sazanami.ui.lyrics.LyricsBackTag
import io.github.rsgarrido.sazanami.ui.lyrics.LyricsHeaderDragTag
import io.github.rsgarrido.sazanami.ui.lyrics.LyricsListTag
import io.github.rsgarrido.sazanami.ui.lyrics.LyricsPlayPauseTag
import io.github.rsgarrido.sazanami.ui.lyrics.LyricsScreenTag
import io.github.rsgarrido.sazanami.ui.player.PlayerSurfaceState
import androidx.activity.ComponentActivity
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.consumeWindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.requiredSize
import androidx.compose.foundation.layout.systemBars
import androidx.compose.foundation.layout.systemBarsIgnoringVisibility
import androidx.compose.foundation.layout.displayCutout
import androidx.compose.foundation.layout.union
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.material3.Text
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.remember
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.State
import androidx.compose.runtime.currentComposer
import androidx.compose.runtime.tooling.CompositionData
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toPixelMap
import androidx.compose.ui.layout.boundsInRoot
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalViewConfiguration
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.semantics.SemanticsNode
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsNotDisplayed
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertIsOff
import androidx.compose.ui.test.assertIsOn
import androidx.compose.ui.test.ComposeTimeoutException
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertTextContains
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.onAllNodesWithContentDescription
import androidx.compose.ui.test.performScrollToIndex
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performScrollToNode
import androidx.compose.ui.test.performTextReplacement
import androidx.compose.ui.test.click
import androidx.compose.ui.test.hasScrollAction
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.isDialog
import androidx.compose.ui.test.isEnabled
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.SemanticsNodeInteraction
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.junit4.StateRestorationTester
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performKeyInput
import androidx.compose.ui.test.pressKey
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.swipe
import androidx.compose.ui.test.swipeLeft
import androidx.compose.ui.test.swipeRight
import androidx.compose.ui.test.swipeUp
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.DpSize
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import io.github.rsgarrido.sazanami.R
import io.github.rsgarrido.sazanami.controller.PlaybackQueueHubUiState
import io.github.rsgarrido.sazanami.data.FolderSelectionMode
import io.github.rsgarrido.sazanami.data.PlayerTheme
import io.github.rsgarrido.sazanami.data.TabletLandscapeTheme
import io.github.rsgarrido.sazanami.ui.settings.TabletLandscapeThemeSettings
import io.github.rsgarrido.sazanami.ui.settings.DefaultPlayerPresetManagementAction
import io.github.rsgarrido.sazanami.ui.settings.DefaultPlayerPresetSettings
import io.github.rsgarrido.sazanami.ui.settings.LocalDefaultPlayerPresetSettings
import io.github.rsgarrido.sazanami.ui.settings.SettingsScreen
import io.github.rsgarrido.sazanami.ui.settings.applyManagementAction
import io.github.rsgarrido.sazanami.ui.settings.editor.DefaultPlayerEditorCategory
import io.github.rsgarrido.sazanami.ui.settings.editor.LocalDefaultPlayerEditorInitialArrangement
import io.github.rsgarrido.sazanami.data.PocketAdvanceAppearance
import io.github.rsgarrido.sazanami.data.PocketAdvanceConsoleFinish
import io.github.rsgarrido.sazanami.data.PocketAdvanceLcdPalette
import io.github.rsgarrido.sazanami.data.PocketAdvanceControlsFinish
import io.github.rsgarrido.sazanami.data.preferences.AppPreferencesRepository
import io.github.rsgarrido.sazanami.data.preferences.DefaultPlayerPresetStorage
import io.github.rsgarrido.sazanami.data.preferences.DefaultPlayerPresetWriteResult
import io.github.rsgarrido.sazanami.data.preferences.decodeAppPreferences
import androidx.datastore.preferences.core.mutablePreferencesOf
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStoreFile
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import io.github.rsgarrido.sazanami.data.Song
import io.github.rsgarrido.sazanami.data.stableUiKey
import io.github.rsgarrido.sazanami.ui.library.LibraryAlbumGroup
import io.github.rsgarrido.sazanami.ui.library.sortedLibraryAlbumGroups
import io.github.rsgarrido.sazanami.ui.library.LibraryArtistGroup
import io.github.rsgarrido.sazanami.ui.library.LibrarySortDirection
import io.github.rsgarrido.sazanami.ui.library.LibrarySortOption
import io.github.rsgarrido.sazanami.ui.library.LibrarySortState
import io.github.rsgarrido.sazanami.ui.library.sortedLibraryArtistGroups
import io.github.rsgarrido.sazanami.lyrics.LyricsDocument
import io.github.rsgarrido.sazanami.lyrics.LyricsPlaybackUiState
import io.github.rsgarrido.sazanami.lyrics.LyricsUnavailableReason
import io.github.rsgarrido.sazanami.lyrics.StaticLyricLine
import io.github.rsgarrido.sazanami.player.RepeatMode
import io.github.rsgarrido.sazanami.player.audio.AudioOffloadPreference
import io.github.rsgarrido.sazanami.player.replaygain.ReplayGainMode
import io.github.rsgarrido.sazanami.player.customization.DefaultPlayerLayoutRequest
import io.github.rsgarrido.sazanami.player.customization.DefaultPlayerSection
import io.github.rsgarrido.sazanami.player.customization.normalizeDefaultPlayerLayout
import io.github.rsgarrido.sazanami.ui.player.ArtworkViewerEntryTag
import io.github.rsgarrido.sazanami.ui.player.PlayerEndpointBounds
import io.github.rsgarrido.sazanami.ui.player.PlayerBoundsMeasurement
import io.github.rsgarrido.sazanami.ui.player.PlayerLyricsTransitionState
import io.github.rsgarrido.sazanami.ui.player.PlayerMorphHost
import io.github.rsgarrido.sazanami.ui.player.PlayerMorphState
import io.github.rsgarrido.sazanami.ui.player.PlayerMorphLayoutFrame
import io.github.rsgarrido.sazanami.ui.player.PlayerPresentation
import io.github.rsgarrido.sazanami.ui.player.PlayerDeviceKind
import io.github.rsgarrido.sazanami.ui.player.PlayerPresentationIdentity
import io.github.rsgarrido.sazanami.ui.player.ResolvedPlayerPresentation
import io.github.rsgarrido.sazanami.ui.player.SystemBarPresentation
import io.github.rsgarrido.sazanami.ui.player.readSystemBarPresentation
import io.github.rsgarrido.sazanami.ui.player.TabletLandscapePlayerCandidate
import io.github.rsgarrido.sazanami.ui.player.TabletLandscapePlayerContext
import io.github.rsgarrido.sazanami.ui.player.resolvePlayerPresentation
import io.github.rsgarrido.sazanami.ui.player.tabletLandscapePlayerCandidate
import io.github.rsgarrido.sazanami.ui.player.PlayerPresentationViewport
import io.github.rsgarrido.sazanami.ui.player.rememberPlayerPresentationBoundary
import io.github.rsgarrido.sazanami.ui.player.pocketadvance.PocketAdvanceBrowserPage
import io.github.rsgarrido.sazanami.ui.player.pocketadvance.PocketAdvanceNavigationState
import io.github.rsgarrido.sazanami.ui.player.pocketadvance.PocketAdvanceLcdMode
import io.github.rsgarrido.sazanami.ui.player.pocketadvance.PocketAdvanceRootEntry
import io.github.rsgarrido.sazanami.ui.player.theme.PlayerThemeTokenOverrides
import io.github.rsgarrido.sazanami.ui.player.theme.applyOverrides
import io.github.rsgarrido.sazanami.ui.player.pocketadvance.PocketAdvanceDefaultPalette
import io.github.rsgarrido.sazanami.ui.player.pocketadvance.PocketAdvancePalette
import io.github.rsgarrido.sazanami.ui.player.pocketadvance.LocalPocketAdvancePalette
import io.github.rsgarrido.sazanami.ui.player.pocketadvance.rememberPocketAdvanceNavigationState
import io.github.rsgarrido.sazanami.ui.player.pocketadvance.PocketAdvancePlayerMorphBounds
import io.github.rsgarrido.sazanami.ui.player.pocketadvance.PocketAdvanceMorphGeometry
import io.github.rsgarrido.sazanami.ui.player.classicwheel.ClassicWheelMenuScreen
import io.github.rsgarrido.sazanami.ui.player.classicwheel.ClassicWheelMenuState
import io.github.rsgarrido.sazanami.ui.player.modern.DefaultPlayerMorphBounds
import io.github.rsgarrido.sazanami.ui.player.modern.DefaultPlayerMorphGeometry
import io.github.rsgarrido.sazanami.ui.player.modern.ModernMetadataAppearance
import io.github.rsgarrido.sazanami.ui.player.modern.ModernMetadataSize
import io.github.rsgarrido.sazanami.ui.player.modern.ModernMetadataSpacing
import io.github.rsgarrido.sazanami.ui.player.modern.ModernSecondaryMetadataEmphasis
import io.github.rsgarrido.sazanami.ui.player.modern.ModernTitleWeight
import io.github.rsgarrido.sazanami.ui.player.modern.DefaultPlayerArrangement
import io.github.rsgarrido.sazanami.ui.player.modern.DefaultPlayerLayout
import io.github.rsgarrido.sazanami.ui.player.modern.DefaultPlayerConfigurationSnapshot
import io.github.rsgarrido.sazanami.ui.player.modern.DefaultMorphDestination
import io.github.rsgarrido.sazanami.ui.player.modern.LiveDefaultPlayerConfiguration
import io.github.rsgarrido.sazanami.ui.player.modern.ModernBackgroundStyle
import io.github.rsgarrido.sazanami.ui.player.modern.rememberLiveDefaultPlayerConfiguration
import io.github.rsgarrido.sazanami.ui.player.modern.DefaultPlayerInsets
import io.github.rsgarrido.sazanami.ui.player.modern.DefaultPlayerPreview
import io.github.rsgarrido.sazanami.ui.player.modern.DefaultPlayerPreviewData
import io.github.rsgarrido.sazanami.ui.settings.editor.DefaultPlayerEditorPreviewArrangement
import io.github.rsgarrido.sazanami.ui.settings.editor.DefaultPlayerEditorDraft
import io.github.rsgarrido.sazanami.ui.settings.editor.DefaultPlayerEditorSession
import io.github.rsgarrido.sazanami.ui.settings.editor.EditorPreviewCanvas
import io.github.rsgarrido.sazanami.ui.settings.editor.editorPreviewInsets
import io.github.rsgarrido.sazanami.ui.settings.editor.rememberEditorSample
import io.github.rsgarrido.sazanami.ui.settings.editor.rememberProfile
import io.github.rsgarrido.sazanami.ui.player.modern.ModernArtworkBorderColorMode
import io.github.rsgarrido.sazanami.ui.player.modern.ModernArtworkBorderThickness
import io.github.rsgarrido.sazanami.ui.player.modern.ModernArtworkCornerRounding
import io.github.rsgarrido.sazanami.ui.player.modern.ModernArtworkPresentation
import io.github.rsgarrido.sazanami.ui.player.modern.ModernImmersiveArtworkCoverage
import io.github.rsgarrido.sazanami.ui.player.modern.ModernImmersiveArtworkFade
import io.github.rsgarrido.sazanami.ui.player.modern.ModernImmersiveTrackDetailsPlacement
import io.github.rsgarrido.sazanami.ui.player.modern.ModernArtworkTransitionStyle
import io.github.rsgarrido.sazanami.ui.player.modern.ModernArtworkSize
import io.github.rsgarrido.sazanami.ui.player.modern.ModernMoreIconTag
import io.github.rsgarrido.sazanami.ui.player.modern.DefaultPlayerMetadataPillTag
import io.github.rsgarrido.sazanami.ui.player.modern.DefaultPlayerUtilityRowTag
import io.github.rsgarrido.sazanami.ui.player.modern.ModernCarouselSongs
import io.github.rsgarrido.sazanami.ui.player.modern.ModernGradientDirection
import io.github.rsgarrido.sazanami.ui.player.modern.ModernPlayerAppearance
import io.github.rsgarrido.sazanami.ui.player.modern.ModernAppearancePreset
import io.github.rsgarrido.sazanami.ui.player.modern.ModernControlSize
import io.github.rsgarrido.sazanami.ui.player.modern.ModernControlAppearance
import io.github.rsgarrido.sazanami.ui.player.modern.ModernControlDistribution
import io.github.rsgarrido.sazanami.ui.player.modern.ModernControlStyle
import io.github.rsgarrido.sazanami.ui.player.modern.ModernDurationDisplay
import io.github.rsgarrido.sazanami.ui.player.modern.ModernPlayPauseEmphasis
import io.github.rsgarrido.sazanami.ui.player.modern.ModernSeekbarAppearance
import io.github.rsgarrido.sazanami.ui.player.modern.ModernTimingPlacement
import io.github.rsgarrido.sazanami.ui.player.modern.ModernTimingSize
import io.github.rsgarrido.sazanami.ui.player.modern.ModernLayoutDensity
import io.github.rsgarrido.sazanami.ui.player.modern.ModernMetadataAlignment
import io.github.rsgarrido.sazanami.ui.player.modern.MODERN_ARTWORK_SWIPE_DISTANCE_THRESHOLD_FRACTION
import io.github.rsgarrido.sazanami.ui.player.modern.ModernLandscapeLayout
import io.github.rsgarrido.sazanami.ui.player.modern.ModernSeekbarStyle
import io.github.rsgarrido.sazanami.ui.player.modern.ModernWaveformDensity
import io.github.rsgarrido.sazanami.ui.player.modern.ModernArtworkCarouselState
import io.github.rsgarrido.sazanami.ui.player.modern.ModernWaveformSize
import io.github.rsgarrido.sazanami.ui.player.modern.resolveDefaultPlayerLayout
import io.github.rsgarrido.sazanami.ui.player.rememberPlayerLyricsTransitionState
import io.github.rsgarrido.sazanami.ui.player.rememberPlayerMorphState
import io.github.rsgarrido.sazanami.ui.player.theme.defaultTokens
import io.github.rsgarrido.sazanami.ui.state.PlaybackProgressUiState
import io.github.rsgarrido.sazanami.ui.state.committedDefaultPlayerConfiguration
import io.github.rsgarrido.sazanami.ui.state.DirectSeekGestureEnvironment
import io.github.rsgarrido.sazanami.ui.state.DirectScrubAuthority
import io.github.rsgarrido.sazanami.ui.state.LocalDirectSeekGestureEnvironment
import io.github.rsgarrido.sazanami.ui.theme.SazanamiTheme
import io.github.rsgarrido.sazanami.ui.navigation.MainDestination
import io.github.rsgarrido.sazanami.player.customization.DefaultPlayerBuiltInPreset
import io.github.rsgarrido.sazanami.player.customization.DefaultPlayerPresetIdentity.BuiltIn
import io.github.rsgarrido.sazanami.player.customization.DefaultPlayerPresetIdentity.User
import io.github.rsgarrido.sazanami.ui.player.modern.DefaultPlayerPresetState
import io.github.rsgarrido.sazanami.ui.player.modern.configurationSnapshot
import io.github.rsgarrido.sazanami.viewmodel.DefaultPlayerPresetAuthority
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNotSame
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test

class MusicPlayerPresentationTest {
    @get:Rule
    val composeRule = createAndroidComposeRule<ComponentActivity>()

    @Test
    fun pocketAdvanceRealMiniTapMorphReversalAndControlsKeepPrimaryAccents() {
        val fixture = advanceFixture()
        composeRule.setContent {
            SazanamiTheme {
                val accent = rememberAppShellAccent(fixture.theme.value, fixture.theme.value.defaultTokens())
                CompositionLocalProvider(LocalAppShellAccent provides accent) { fixture.Content() }
            }
        }
        val initial = awaitAdvanceSnapshot(fixture)
        val controller = fixture.morph
        val endpoints = fixture.endpoints
        composeRule.onNodeWithTag("pocketAdvanceMiniPlay").performTouchInput { click() }
        composeRule.runOnIdle { assertEquals(listOf("play-pause"), fixture.calls) }
        composeRule.mainClock.autoAdvance = false
        try {
            composeRule.onNodeWithTag("pocketAdvanceMini").performTouchInput { click() }
            composeRule.mainClock.advanceTimeBy(120)
            val opening = composeRule.runOnIdle {
                assertTrue(controller.progress > 0f && controller.progress < 1f)
                assertFalse(controller.isDragging)
                assertEquals(PlayerPresentationIdentity.PocketAdvance, fixture.resolvedIdentity)
                controller.progress
            }
            val shell = composeRule.onNodeWithTag("pocketAdvanceMorphShell", useUnmergedTree = true)
                .fetchSemanticsNode().boundsInRoot
            assertTrue(shell.width > initial.mini.shell.width)
            assertTrue(shell.width < initial.expanded.shell.width)
            val movingTrack = composeRule.onNodeWithTag("pocketAdvanceMorphProgress", useUnmergedTree = true)
                .fetchSemanticsNode().boundsInRoot
            assertRectNear(io.github.rsgarrido.sazanami.ui.player.pocketadvance.interpolatePocketAdvanceRect(
                initial.mini.progressTrack, initial.expanded.progressTrack, opening)
                .translate(initial.frame.originInRoot), movingTrack)
            composeRule.runOnIdle { controller.collapse() }
            composeRule.mainClock.advanceTimeBy(64)
            composeRule.runOnIdle {
                assertTrue(controller.progress < opening)
                controller.expand()
            }
            composeRule.mainClock.advanceTimeBy(400)
        } finally {
            composeRule.mainClock.autoAdvance = true
        }
        val expanded = awaitAdvanceSnapshot(fixture)
        val art = composeRule.onNodeWithTag("pocketAdvanceMorphArtwork", useUnmergedTree = true).fetchSemanticsNode().boundsInRoot
        assertRectNear(expanded.expanded.artwork.translate(expanded.frame.originInRoot), art)
        val track = composeRule.onNodeWithTag("pocketAdvanceMorphProgress", useUnmergedTree = true).fetchSemanticsNode()
        assertRectNear(expanded.expanded.progressTrack.translate(expanded.frame.originInRoot), track.boundsInRoot)
        assertFalse(track.config.contains(SemanticsActions.SetProgress))
        assertTrue(composeRule.onNodeWithTag("pocketAdvanceSeek", useUnmergedTree = true).fetchSemanticsNode().config.contains(SemanticsActions.SetProgress))
        composeRule.onNodeWithTag("pocketAdvanceMorphPlay").performTouchInput { click() }
        composeRule.onNodeWithContentDescription(text(R.string.player_more_actions)).performClick()
        composeRule.runOnIdle {
            assertEquals(listOf("play-pause", "play-pause", "more"), fixture.calls)
            assertSame(controller, fixture.morph)
            assertSame(endpoints, fixture.endpoints)
            assertEquals(PlayerTheme.CLASSIC_WHEEL, fixture.theme.value)
            assertEquals(resolveAppShellAccent(PlayerTheme.CLASSIC_WHEEL, PlayerTheme.CLASSIC_WHEEL.defaultTokens()),
                fixture.observedShellAccent)
            assertEquals(1f, controller.progress, 0f)
        }
        collapseAdvanceThroughHeader()
        composeRule.onNodeWithTag("pocketAdvanceMini").assertIsDisplayed()
        composeRule.runOnIdle { assertTrue(controller.isCollapsedAndIdle) }
    }

    @Test
    fun pocketAdvanceBrowserRetainsAnchorsAndExclusivelyOwnsLcdAndConfirmInput() {
        val fixture = advanceFixture()
        composeRule.setContent { fixture.Content() }
        awaitAdvanceSnapshot(fixture)
        advanceControl("pocketAdvanceMini")
        val before = awaitAdvanceSnapshot(fixture)
        val navigation = fixture.advanceNavigation
        advanceControl("pocketAdvanceStart")
        advanceControl("pocketAdvanceDown")
        advanceControl("pocketAdvanceDown")
        advanceControl("pocketAdvanceDown")
        composeRule.onNodeWithTag("pocketAdvanceRootAlbums").assertIsSelected().assertIsEnabled()
        val browsing = awaitAdvanceSnapshot(fixture)
        assertSame(before.owner, browsing.owner)
        assertEquals(before.expanded, browsing.expanded)
        assertEquals(before.mini, browsing.mini)
        composeRule.onNodeWithTag("pocketAdvanceSeek").assertDoesNotExist()
        composeRule.onNodeWithTag("pocketAdvanceArtist").assertDoesNotExist()
        composeRule.onNodeWithTag("pocketAdvanceAlbum").assertDoesNotExist()
        composeRule.onAllNodesWithContentDescription(text(R.string.player_play)).assertCountEquals(0)
        composeRule.onAllNodes(SemanticsMatcher.keyIsDefined(SemanticsActions.SetProgress)).assertCountEquals(0)
        // A real tap at the shared A owner's rectangle opens the selected catalogue,
        // never the invisible play/pause target above it.
        val primary = before.expanded.playPause.translate(before.frame.originInRoot)
        composeRule.onRoot().performTouchInput { click(primary.center) }
        composeRule.onNodeWithTag("pocketAdvanceAlbumCatalogue", useUnmergedTree = true).assertExists()
        composeRule.runOnIdle { assertTrue(fixture.songSelections.isEmpty()) }
        advanceControl("pocketAdvanceBack")
        composeRule.onNodeWithTag("pocketAdvanceBrowser", useUnmergedTree = true).performTouchInput {
            down(center); moveBy(Offset(0f, -48f)); up()
        }
        composeRule.runOnIdle {
            assertSame(navigation, fixture.advanceNavigation)
            assertEquals(PocketAdvanceLcdMode.MusicBrowser, navigation.lcdMode)
            assertEquals(1f, fixture.morph.progress, 0f)
            assertFalse(fixture.morph.isDragging)
            assertFalse(fixture.lyrics.lyricsComposed)
            assertTrue(fixture.calls.isEmpty()); assertTrue(fixture.seeks.isEmpty())
        }
        // Taps at old metadata/seek coordinates must not invoke the hidden destinations.
        listOf(before.expanded.artist, before.expanded.progressTrack).forEach { rect ->
            composeRule.onRoot().performTouchInput { click(rect.translate(before.frame.originInRoot).center) }
            if (composeRule.runOnIdle { navigation.lcdMode == PocketAdvanceLcdMode.NowPlaying }) {
                advanceControl("pocketAdvanceStart")
            }
        }
        composeRule.runOnIdle {
            assertTrue(fixture.openedArtists.isEmpty()); assertTrue(fixture.openedAlbums.isEmpty())
            assertTrue(fixture.calls.isEmpty()); assertTrue(fixture.seeks.isEmpty())
        }
        // Touch activation uses the actual row rather than the previous hardware selection.
        composeRule.onNodeWithTag("pocketAdvanceRootNowPlaying").performScrollTo().performTouchInput { click() }
        composeRule.runOnIdle { assertEquals(PocketAdvanceLcdMode.NowPlaying, navigation.lcdMode) }
        advanceControl("pocketAdvanceStart")
        advanceControl("pocketAdvancePlay")
        composeRule.runOnIdle {
            assertEquals(PocketAdvanceLcdMode.NowPlaying, navigation.lcdMode)
            assertTrue(fixture.calls.isEmpty()); assertTrue(fixture.seeks.isEmpty())
        }
        advanceControl("pocketAdvanceMorphPlay")
        composeRule.runOnIdle { assertEquals(listOf("play-pause"), fixture.calls) }
    }

    @Test
    @OptIn(ExperimentalTestApi::class)
    fun pocketAdvanceBrowserPaintsSelectionWithoutTheSharedNowPlayingLayer() {
        val fixture = advanceFixture()
        composeRule.setContent { fixture.Content() }
        awaitAdvanceSnapshot(fixture)
        advanceControl("pocketAdvanceMini")
        advanceControl("pocketAdvanceStart")
        advanceControl("pocketAdvanceDown")
        advanceControl("pocketAdvanceDown")
        val row = composeRule.onNodeWithTag("pocketAdvanceRootArtists")
        row.assertIsSelected()
        val pixels = row.captureToImage().toPixelMap()
        // The row edge is outside its text and rounded corners. Shared artwork must not cover it.
        val pixel = pixels[1, pixels.height / 2]
        assertEquals(PocketAdvanceDefaultPalette.Ink.red, pixel.red, 0.04f)
        assertEquals(PocketAdvanceDefaultPalette.Ink.green, pixel.green, 0.04f)
        assertEquals(PocketAdvanceDefaultPalette.Ink.blue, pixel.blue, 0.04f)
    }

    @Test
    @OptIn(ExperimentalTestApi::class)
    fun pocketAdvanceAppearanceRecolorsMiniHardwareAndNowPlayingWithoutReplacingGeometry() {
        val fixture = advanceFixture()
        composeRule.setContent { fixture.Content() }
        val mini = awaitAdvanceSnapshot(fixture)
        val controller = fixture.morph
        val originalMini = mini.mini.shell.translate(mini.frame.originInRoot)
        assertAdvancePalettePixel("pocketAdvanceMini", PocketAdvanceDefaultPalette.Shell,
            Offset(originalMini.center.x, originalMini.top + originalMini.height * .06f))
        val custom = PocketAdvanceAppearance(PocketAdvanceConsoleFinish.OCEAN_BLUE,
            PocketAdvanceLcdPalette.WARM_AMBER, PocketAdvanceControlsFinish.LIGHT_GRAY)
        val colors = PocketAdvancePalette.from(custom)
        composeRule.runOnIdle { fixture.advanceAppearance.value = custom }
        val recoloredMini = awaitAdvanceSnapshot(fixture)
        assertSame(mini.owner, recoloredMini.owner)
        assertEquals(mini.mini, recoloredMini.mini); assertEquals(mini.expanded, recoloredMini.expanded)
        assertAdvancePalettePixel("pocketAdvanceMini", colors.Shell,
            Offset(originalMini.center.x, originalMini.top + originalMini.height * .06f))
        advanceControl("pocketAdvanceMini")
        val expanded = awaitAdvanceSnapshot(fixture)
        composeRule.runOnIdle {
            assertEquals(PlayerPresentation.Expanded, controller.targetPresentation)
            assertEquals(1f, controller.progress, 0f)
            assertFalse(controller.isAnimating); assertFalse(controller.isDragging)
        }
        assertAdvancePaletteFraction("pocketAdvanceDpad", colors.Button, .5f, .5f)
        val buttonMiddle = androidx.compose.ui.graphics.lerp(colors.ButtonHighlight, colors.Button, .5f)
        assertAdvancePaletteFraction("pocketAdvanceMorphPlay", buttonMiddle, .28f, .5f)
        assertAdvancePaletteFraction("pocketAdvanceBack", buttonMiddle, .28f, .5f)
        assertAdvancePaletteFraction("pocketAdvanceStartFace", buttonMiddle, .15f, .5f)
        assertAdvancePaletteFraction("pocketAdvanceDisplay", colors.Screen, .94f, .5f)
        assertAdvanceTextColor("pocketAdvanceMorphTitle", colors.Ink)
        val shellTop = androidx.compose.ui.graphics.lerp(colors.Shell, colors.ShellHighlight, .48f)
        assertAdvancePaletteFraction("pocketAdvanceMorphShell",
            androidx.compose.ui.graphics.lerp(shellTop, colors.Shell, .12f), .5f, .06f)
        val epoch = fixture.presentationEpoch
        composeRule.runOnIdle { fixture.advanceAppearance.value = PocketAdvanceAppearance.Default }
        val reset = awaitAdvanceSnapshot(fixture)
        assertSame(expanded.owner, reset.owner)
        assertEquals(expanded.expanded, reset.expanded); assertEquals(expanded.mini, reset.mini)
        assertAdvancePaletteFraction("pocketAdvanceDpad", PocketAdvanceDefaultPalette.Button, .5f, .5f)
        assertAdvancePaletteFraction("pocketAdvanceDisplay", PocketAdvanceDefaultPalette.Screen, .94f, .5f)
        assertAdvanceTextColor("pocketAdvanceMorphTitle", PocketAdvanceDefaultPalette.Ink)
        composeRule.runOnIdle {
            assertSame(controller, fixture.morph); assertEquals(epoch, fixture.presentationEpoch)
            assertEquals(PlayerPresentation.Expanded, controller.targetPresentation)
            assertEquals(1f, controller.progress, 0f)
            assertTrue(fixture.calls.isEmpty()); assertTrue(fixture.seeks.isEmpty()); assertTrue(fixture.songSelections.isEmpty())
        }
    }

    @Test
    @OptIn(ExperimentalTestApi::class)
    fun pocketAdvanceAppearanceRecolorsSongsArtistsAndAlbumRecordsWhileRetainingTheirLocations() {
        val fixture = advanceFixture()
        val supplied = advanceAlbumLibrary(4, 25)
        fixture.librarySongs.value = supplied
        composeRule.setContent { fixture.Content() }
        awaitAdvanceSnapshot(fixture)
        advanceControl("pocketAdvanceMini")
        val original = awaitAdvanceSnapshot(fixture)
        val controller = fixture.morph
        val epoch = fixture.presentationEpoch
        openAdvanceSongs()
        repeat(10) { advanceControl("pocketAdvanceDown") }
        val song = supplied[10]
        val songsViewport = composeRule.runOnIdle {
            fixture.advanceNavigation.songsListState.firstVisibleItemIndex to fixture.advanceNavigation.songsListState.firstVisibleItemScrollOffset
        }
        composeRule.runOnIdle { fixture.advanceAppearance.value = PocketAdvanceAppearance(lcdPalette = PocketAdvanceLcdPalette.WARM_AMBER) }
        assertAdvanceSelectedRowColor(advanceSongTag(song), PocketAdvancePalette.from(fixture.advanceAppearance.value).Ink)
        composeRule.runOnIdle {
            assertEquals(song.stableUiKey(), fixture.advanceNavigation.selectedSongKey)
            assertEquals(songsViewport, fixture.advanceNavigation.songsListState.firstVisibleItemIndex to fixture.advanceNavigation.songsListState.firstVisibleItemScrollOffset)
        }
        advanceControl("pocketAdvanceBack")
        composeRule.onNodeWithTag("pocketAdvanceRootArtists").performScrollTo().performClick()
        advanceControl("pocketAdvanceDown")
        val artist = advanceArtistGroups(supplied)[1]
        composeRule.runOnIdle { fixture.advanceAppearance.value = fixture.advanceAppearance.value.copy(lcdPalette = PocketAdvanceLcdPalette.CLASSIC_GREEN) }
        val green = PocketAdvancePalette.from(fixture.advanceAppearance.value)
        assertAdvanceSelectedRowColor(advanceArtistTag(artist), green.Ink)
        advanceControl("pocketAdvanceNext")
        advanceControl("pocketAdvanceDown")
        val artistSong = artist.songs[1]
        composeRule.runOnIdle { fixture.advanceAppearance.value = fixture.advanceAppearance.value.copy(consoleFinish = PocketAdvanceConsoleFinish.GRAPHITE) }
        assertAdvanceSelectedRowColor(advanceArtistSongTag(artistSong), green.Ink)
        advanceControl("pocketAdvanceBack"); advanceControl("pocketAdvanceBack")
        composeRule.onNodeWithTag("pocketAdvanceRootAlbums").performScrollTo().performClick()
        advanceControl("pocketAdvanceDown")
        val album = advanceAlbumGroups(supplied)[1]
        composeRule.runOnIdle { fixture.advanceAppearance.value = fixture.advanceAppearance.value.copy(lcdPalette = PocketAdvanceLcdPalette.WARM_AMBER) }
        assertAdvanceSelectedRowColor(albumRowTag(album), PocketAdvancePalette.from(fixture.advanceAppearance.value).Ink)
        composeRule.onNodeWithTag(albumArtTag(album), useUnmergedTree = true).assertIsDisplayed()
        advanceControl("pocketAdvanceNext")
        repeat(10) { advanceControl("pocketAdvanceDown") }
        val track = album.songs[10]
        val viewport = composeRule.runOnIdle {
            fixture.advanceNavigation.albumTracksListState.firstVisibleItemIndex to fixture.advanceNavigation.albumTracksListState.firstVisibleItemScrollOffset
        }
        composeRule.runOnIdle { fixture.advanceAppearance.value = PocketAdvanceAppearance(PocketAdvanceConsoleFinish.BERRY,
            PocketAdvanceLcdPalette.CLASSIC_GREEN, PocketAdvanceControlsFinish.LIGHT_GRAY) }
        assertAdvanceSelectedRowColor(albumTrackTag(track), PocketAdvancePalette.from(fixture.advanceAppearance.value).Ink)
        val recolored = awaitAdvanceSnapshot(fixture)
        assertSame(original.owner, recolored.owner); assertEquals(original.expanded, recolored.expanded); assertEquals(original.mini, recolored.mini)
        advanceControl("pocketAdvanceStart"); advanceControl("pocketAdvanceStart")
        composeRule.runOnIdle {
            assertSame(controller, fixture.morph); assertEquals(epoch, fixture.presentationEpoch)
            assertEquals(PocketAdvanceBrowserPage.AlbumRecord(album.key), fixture.advanceNavigation.browserPage)
            assertEquals(track.stableUiKey(), fixture.advanceNavigation.selectedAlbumTrackKey)
            assertEquals(artistSong.stableUiKey(), fixture.advanceNavigation.selectedArtistSongKey)
            assertEquals(song.stableUiKey(), fixture.advanceNavigation.selectedSongKey)
            assertEquals(viewport, fixture.advanceNavigation.albumTracksListState.firstVisibleItemIndex to fixture.advanceNavigation.albumTracksListState.firstVisibleItemScrollOffset)
            assertTrue(fixture.calls.isEmpty()); assertTrue(fixture.seeks.isEmpty()); assertTrue(fixture.songSelections.isEmpty())
        }
    }

    @Test
    fun pocketAdvanceAppearanceUpdatesDoNotCancelHeldInputOrAnActivePlayerDrag() {
        val fixture = advanceFixture()
        val supplied = advanceLibrarySongs(30)
        fixture.librarySongs.value = supplied
        composeRule.setContent { fixture.Content() }
        awaitAdvanceSnapshot(fixture)
        advanceControl("pocketAdvanceMini")
        openAdvanceSongs()
        val controller = fixture.morph
        val epoch = fixture.presentationEpoch
        composeRule.mainClock.autoAdvance = false
        try {
            beginAdvanceHold("pocketAdvanceDown")
            composeRule.mainClock.advanceTimeBy(200)
            composeRule.runOnIdle { fixture.advanceAppearance.value = PocketAdvanceAppearance(PocketAdvanceConsoleFinish.FOREST_GREEN,
                PocketAdvanceLcdPalette.CLASSIC_GREEN, PocketAdvanceControlsFinish.DEEP_NAVY) }
            composeRule.mainClock.advanceTimeBy(200)
            assertAdvanceSongIndex(fixture, supplied, 2)
            composeRule.mainClock.advanceTimeBy(110)
            assertAdvanceSongIndex(fixture, supplied, 3)
            composeRule.onRoot().performTouchInput { up() }
            composeRule.mainClock.advanceTimeBy(600)
            assertAdvanceSongIndex(fixture, supplied, 3)
            composeRule.runOnIdle { controller.beginDragWithRange(500f); controller.dragBy(100f) }
            composeRule.mainClock.advanceTimeByFrame()
            val progress = composeRule.runOnIdle { assertTrue(controller.isDragging); controller.progress }
            composeRule.runOnIdle { fixture.advanceAppearance.value = PocketAdvanceAppearance.Default }
            composeRule.mainClock.advanceTimeByFrame()
            composeRule.runOnIdle {
                assertSame(controller, fixture.morph); assertTrue(controller.isDragging)
                assertEquals(progress, controller.progress, 0f); assertEquals(epoch, fixture.presentationEpoch)
                assertEquals(supplied[3].stableUiKey(), fixture.advanceNavigation.selectedSongKey)
                assertTrue(fixture.calls.isEmpty()); assertTrue(fixture.seeks.isEmpty()); assertTrue(fixture.songSelections.isEmpty())
                controller.cancelDrag()
            }
            composeRule.mainClock.advanceTimeBy(600)
        } finally { composeRule.mainClock.autoAdvance = true }
    }

    @Test
    fun pocketAdvanceAppearanceDoesNotRestartAlbumOpeningOrLeakAcrossPortraitFallback() {
        val fixture = advanceFixture()
        val supplied = advanceAlbumLibrary(3, 20)
        fixture.librarySongs.value = supplied
        val custom = PocketAdvanceAppearance(PocketAdvanceConsoleFinish.OCEAN_BLUE,
            PocketAdvanceLcdPalette.CLASSIC_GREEN, PocketAdvanceControlsFinish.DEEP_NAVY)
        fixture.advanceAppearance.value = custom
        composeRule.setContent { fixture.Content() }
        awaitAdvanceSnapshot(fixture)
        advanceControl("pocketAdvanceMini")
        val controller = fixture.morph
        composeRule.runOnIdle { fixture.primaryTokenOverrides.value = PlayerThemeTokenOverrides(
            shellColor = Color.Red, displayBackgroundColor = Color.Blue, displayTextColor = Color.Yellow) }
        assertAdvancePaletteFraction("pocketAdvanceDisplay", PocketAdvancePalette.from(custom).Screen, .94f, .5f)
        openAdvanceAlbums()
        val album = advanceAlbumGroups(supplied).first()
        val tag = albumArtTag(album)
        val catalogue = composeRule.onNodeWithTag(tag, useUnmergedTree = true).fetchSemanticsNode().boundsInRoot
        val epoch = fixture.presentationEpoch
        composeRule.mainClock.autoAdvance = false
        try {
            advanceControl("pocketAdvanceNext")
            composeRule.mainClock.advanceTimeByFrame(); composeRule.mainClock.advanceTimeBy(80)
            val middle = composeRule.onNodeWithTag(tag, useUnmergedTree = true).fetchSemanticsNode().boundsInRoot
            composeRule.runOnIdle { fixture.advanceAppearance.value = custom.copy(lcdPalette = PocketAdvanceLcdPalette.WARM_AMBER) }
            composeRule.mainClock.advanceTimeByFrame(); composeRule.mainClock.advanceTimeBy(80)
            val later = composeRule.onNodeWithTag(tag, useUnmergedTree = true).fetchSemanticsNode().boundsInRoot
            assertTrue(catalogue.width > middle.width && middle.width > later.width)
            composeRule.mainClock.advanceTimeBy(160)
            composeRule.onAllNodesWithTag(tag, useUnmergedTree = true).assertCountEquals(1)
            composeRule.runOnIdle {
                assertSame(controller, fixture.morph); assertEquals(epoch, fixture.presentationEpoch)
                assertEquals(PocketAdvanceBrowserPage.AlbumRecord(album.key), fixture.advanceNavigation.browserPage)
                fixture.viewport.value = DpSize(720.dp, 1180.dp)
            }
            composeRule.mainClock.advanceTimeBy(600)
            composeRule.runOnIdle {
                assertEquals(PlayerPresentationIdentity.Existing(PlayerTheme.CLASSIC_WHEEL), fixture.resolvedIdentity)
                assertEquals(PlayerTheme.CLASSIC_WHEEL, fixture.theme.value)
                assertEquals(Color.Red, fixture.primaryTokenOverrides.value.shellColor)
                assertEquals(Color.Blue, fixture.primaryTokenOverrides.value.displayBackgroundColor)
                assertEquals(custom.copy(lcdPalette = PocketAdvanceLcdPalette.WARM_AMBER), fixture.advanceAppearance.value)
                fixture.theme.value = PlayerTheme.POCKET_CASSETTE
                fixture.viewport.value = DpSize(1200.dp, 720.dp)
            }
            composeRule.mainClock.advanceTimeBy(600)
            composeRule.runOnIdle {
                assertEquals(PlayerPresentationIdentity.PocketAdvance, fixture.resolvedIdentity)
                assertEquals(PocketAdvanceConsoleFinish.OCEAN_BLUE, fixture.advanceAppearance.value.consoleFinish)
                assertSame(controller, fixture.morph); assertEquals(1f, controller.progress, 0f)
                assertTrue(fixture.calls.isEmpty()); assertTrue(fixture.seeks.isEmpty()); assertTrue(fixture.songSelections.isEmpty())
            }
        } finally { composeRule.mainClock.autoAdvance = true }
        advanceControl("pocketAdvanceStart")
        composeRule.onNodeWithTag(albumTrackTag(album.songs.first()), useUnmergedTree = true).assertIsSelected()
        assertAdvanceSelectedRowColor(albumTrackTag(album.songs.first()), PocketAdvancePalette.from(fixture.advanceAppearance.value).Ink)
    }

    @Test
    fun pocketAdvanceBrowserHeaderCollapseKeepsMorphGeometryAndRestoresSelectionOnStart() {
        val fixture = advanceFixture()
        composeRule.setContent { fixture.Content() }
        awaitAdvanceSnapshot(fixture)
        advanceControl("pocketAdvanceMini")
        val expanded = awaitAdvanceSnapshot(fixture)
        val controller = fixture.morph
        advanceControl("pocketAdvanceStart")
        advanceControl("pocketAdvanceUp")
        val header = composeRule.onNodeWithTag("pocketAdvanceHeader", useUnmergedTree = true).fetchSemanticsNode().boundsInRoot
        composeRule.onRoot().performTouchInput { down(header.center); moveBy(Offset(0f, 48f)) }
        composeRule.onNodeWithTag("pocketAdvanceBrowser", useUnmergedTree = true).assertDoesNotExist()
        val progress = composeRule.runOnIdle {
            assertTrue(controller.isDragging)
            controller.progress
        }
        val moving = composeRule.onNodeWithTag("pocketAdvanceMorphProgress", useUnmergedTree = true)
            .fetchSemanticsNode().boundsInRoot
        assertRectNear(io.github.rsgarrido.sazanami.ui.player.pocketadvance.interpolatePocketAdvanceRect(
            expanded.mini.progressTrack, expanded.expanded.progressTrack, progress)
            .translate(expanded.frame.originInRoot), moving)
        composeRule.onRoot().performTouchInput { moveBy(Offset(0f, 72f)); up() }
        composeRule.runOnIdle {
            assertTrue(controller.isCollapsedAndIdle)
            assertEquals(PocketAdvanceLcdMode.NowPlaying, fixture.advanceNavigation.lcdMode)
            assertEquals(PocketAdvanceRootEntry.Albums, fixture.advanceNavigation.selectedRootEntry)
        }
        advanceControl("pocketAdvanceMini")
        composeRule.onNodeWithTag("pocketAdvanceBrowser", useUnmergedTree = true).assertDoesNotExist()
        val reopened = awaitAdvanceSnapshot(fixture)
        assertSame(expanded.owner, reopened.owner)
        assertEquals(expanded.expanded, reopened.expanded)
        advanceControl("pocketAdvanceStart")
        composeRule.onNodeWithTag("pocketAdvanceRootAlbums").assertIsSelected()
        composeRule.runOnIdle {
            assertSame(controller, fixture.morph)
            assertTrue(fixture.calls.isEmpty()); assertTrue(fixture.seeks.isEmpty())
        }
    }

    @Test
    fun pocketAdvanceBrowserReturnsOnlyAfterCancelledOrReversedCollapseSettles() {
        val fixture = advanceFixture()
        composeRule.setContent { fixture.Content() }
        awaitAdvanceSnapshot(fixture)
        advanceControl("pocketAdvanceMini")
        advanceControl("pocketAdvanceStart")
        advanceControl("pocketAdvanceUp")
        for (cancelGesture in listOf(true, false)) {
            val header = composeRule.onNodeWithTag("pocketAdvanceHeader", useUnmergedTree = true).fetchSemanticsNode().boundsInRoot
            composeRule.onRoot().performTouchInput { down(header.center); moveBy(Offset(0f, 48f)) }
            composeRule.onNodeWithTag("pocketAdvanceBrowser", useUnmergedTree = true).assertDoesNotExist()
            composeRule.runOnIdle { assertTrue(fixture.morph.isDragging) }
            composeRule.onRoot().performTouchInput {
                if (cancelGesture) cancel() else { moveTo(header.center - Offset(0f, 24f)); up() }
            }
            composeRule.onNodeWithTag("pocketAdvanceRootAlbums").assertIsDisplayed().assertIsSelected()
            composeRule.runOnIdle {
                assertEquals(1f, fixture.morph.progress, 0f)
                assertFalse(fixture.morph.isDragging)
                assertFalse(fixture.morph.isAnimating)
                assertEquals(PocketAdvanceLcdMode.MusicBrowser, fixture.advanceNavigation.lcdMode)
                assertTrue(fixture.calls.isEmpty()); assertTrue(fixture.seeks.isEmpty())
            }
        }
    }

    @Test
    fun pocketAdvanceBrowserLocationSurvivesTrackChangeFallbackAndSavedStateRecreation() {
        val fixture = advanceFixture()
        val restoration = StateRestorationTester(composeRule)
        restoration.setContent { fixture.Content() }
        awaitAdvanceSnapshot(fixture)
        advanceControl("pocketAdvanceMini")
        advanceControl("pocketAdvanceStart")
        advanceControl("pocketAdvanceDown")
        advanceControl("pocketAdvanceDown")
        val navigation = fixture.advanceNavigation
        composeRule.runOnIdle { fixture.current.value = fixture.songs.first() }
        composeRule.runOnIdle {
            assertSame(navigation, fixture.advanceNavigation)
            assertEquals(PocketAdvanceLcdMode.MusicBrowser, navigation.lcdMode)
            fixture.viewport.value = DpSize(720.dp, 1180.dp)
        }
        composeRule.runOnIdle {
            assertEquals(PlayerPresentationIdentity.Existing(PlayerTheme.CLASSIC_WHEEL), fixture.resolvedIdentity)
            assertEquals(PocketAdvanceLcdMode.NowPlaying, navigation.lcdMode)
            assertEquals(PocketAdvanceRootEntry.Artists, navigation.selectedRootEntry)
            fixture.viewport.value = DpSize(1200.dp, 720.dp)
        }
        awaitAdvanceSnapshot(fixture)
        composeRule.onNodeWithTag("pocketAdvanceBrowser", useUnmergedTree = true).assertDoesNotExist()
        advanceControl("pocketAdvanceStart")
        composeRule.onNodeWithTag("pocketAdvanceRootArtists").assertIsSelected()
        restoration.emulateSavedInstanceStateRestore()
        awaitAdvanceSnapshot(fixture)
        composeRule.onNodeWithTag("pocketAdvanceBrowser", useUnmergedTree = true).assertDoesNotExist()
        composeRule.runOnIdle {
            assertNotSame(navigation, fixture.advanceNavigation)
            assertEquals(PocketAdvanceLcdMode.NowPlaying, fixture.advanceNavigation.lcdMode)
            assertEquals(PocketAdvanceRootEntry.Artists, fixture.advanceNavigation.selectedRootEntry)
            assertEquals(PlayerTheme.CLASSIC_WHEEL, fixture.theme.value)
            assertTrue(fixture.calls.isEmpty()); assertTrue(fixture.seeks.isEmpty())
        }
        advanceControl("pocketAdvanceStart")
        composeRule.onNodeWithTag("pocketAdvanceRootArtists").assertIsSelected()
    }

    @Test
    fun pocketAdvanceAlbumCataloguePreviewsSelectionAndFollowsTheMainAlbumSort() {
        val fixture = advanceFixture()
        val supplied = advanceAlbumLibrary(4, 4).filter { it.album != "Record 01" || it.trackNumber == 1 }.reversed()
        val groups = advanceAlbumGroups(supplied)
        fixture.librarySongs.value = supplied
        composeRule.setContent { fixture.Content() }
        awaitAdvanceSnapshot(fixture)
        advanceControl("pocketAdvanceMini")
        openAdvanceAlbums()
        composeRule.onNodeWithTag(albumRowTag(groups.first()), useUnmergedTree = true).assertIsSelected()
        composeRule.onNodeWithTag(albumArtTag(groups.first()), useUnmergedTree = true).assertIsDisplayed()
        advanceControl("pocketAdvanceUp")
        composeRule.onNodeWithTag(albumRowTag(groups.last()), useUnmergedTree = true).assertIsSelected()
        composeRule.onNodeWithTag(albumArtTag(groups.last()), useUnmergedTree = true).assertIsDisplayed()
        composeRule.onNodeWithTag(albumArtTag(groups.first()), useUnmergedTree = true).assertDoesNotExist()
        advanceControl("pocketAdvanceDown")
        advanceControl("pocketAdvanceDown")
        val selected = groups[1]
        composeRule.runOnIdle {
            assertEquals(selected.key, fixture.advanceNavigation.selectedAlbumKey)
            fixture.albumSortState.value = LibrarySortState(LibrarySortOption.SONG_COUNT, LibrarySortDirection.DESCENDING)
        }
        val sorted = advanceAlbumGroups(supplied, fixture.albumSortState.value)
        composeRule.onNodeWithTag(albumRowTag(selected), useUnmergedTree = true).assertIsSelected()
        composeRule.onNodeWithTag(albumArtTag(selected), useUnmergedTree = true).assertIsDisplayed()
        composeRule.runOnIdle {
            assertEquals(0, fixture.advanceNavigation.selectedAlbumIndex(sorted.map { it.key }))
            assertTrue(fixture.songSelections.isEmpty()); assertTrue(fixture.calls.isEmpty()); assertTrue(fixture.seeks.isEmpty())
        }
        val position = composeRule.onNodeWithTag("pocketAdvanceAlbumIndex", useUnmergedTree = true)
            .fetchSemanticsNode().config[SemanticsProperties.Text].single().text
        assertEquals(composeRule.activity.getString(R.string.pocket_advance_archive_position, 1, groups.size), position)
        advanceControl("pocketAdvancePrevious")
        composeRule.onNodeWithTag("pocketAdvanceRootAlbums").assertIsSelected()
    }

    @Test
    fun pocketAdvanceAlbumRecordPlaysTheCompleteMultiDiscContextExactlyOnce() {
        val fixture = advanceFixture()
        val supplied = advanceAlbumLibrary(2, 6, multiDisc = true).reversed()
        val group = advanceAlbumGroups(supplied).first()
        assertEquals(listOf(1L, 2L, 3L, 4L, 5L, 6L), group.songs.map { it.id })
        fixture.librarySongs.value = supplied
        composeRule.setContent { fixture.Content() }
        awaitAdvanceSnapshot(fixture)
        advanceControl("pocketAdvanceMini")
        openAdvanceAlbums()
        advanceControl("pocketAdvancePlay")
        composeRule.onNodeWithTag("pocketAdvanceAlbumRecord", useUnmergedTree = true).assertExists()
        composeRule.runOnIdle {
            assertEquals(PocketAdvanceBrowserPage.AlbumRecord(group.key), fixture.advanceNavigation.browserPage)
            assertEquals(group.songs.size, fixture.advanceNavigation.albumTracksListState.layoutInfo.totalItemsCount)
            assertTrue(fixture.songSelections.isEmpty())
        }
        repeat(3) { advanceControl("pocketAdvanceDown") }
        val selected = group.songs[3]
        composeRule.onNodeWithTag(albumTrackTag(selected), useUnmergedTree = true).assertIsSelected()
        val row = composeRule.onNodeWithTag(albumTrackTag(selected)).fetchSemanticsNode()
        assertTrue(row.config[SemanticsProperties.Text].any { it.text.contains(composeRule.activity.getString(R.string.library_album_disc, 2)) })
        val confirm = composeRule.onNodeWithTag("pocketAdvancePlay").fetchSemanticsNode().config[SemanticsActions.OnClick].action!!
        composeRule.runOnIdle { assertTrue(confirm()); assertTrue(confirm()) }
        composeRule.runOnIdle {
            assertEquals(listOf(selected to group.songs), fixture.songSelections)
            assertEquals(PocketAdvanceLcdMode.NowPlaying, fixture.advanceNavigation.lcdMode)
            assertEquals(PocketAdvanceBrowserPage.AlbumRecord(group.key), fixture.advanceNavigation.browserPage)
        }
        advanceControl("pocketAdvanceStart")
        composeRule.onNodeWithTag(albumTrackTag(selected), useUnmergedTree = true).assertIsSelected()
        advanceControl("pocketAdvanceNext")
        composeRule.runOnIdle { assertEquals(listOf(selected to group.songs, selected to group.songs), fixture.songSelections) }
        advanceControl("pocketAdvanceStart")
        advanceControl("pocketAdvanceBack")
        composeRule.onNodeWithTag(albumRowTag(group), useUnmergedTree = true).assertIsSelected()
        advanceControl("pocketAdvanceNext")
        composeRule.onNodeWithTag(albumTrackTag(selected), useUnmergedTree = true).assertIsSelected()
        composeRule.runOnIdle { assertTrue(fixture.calls.isEmpty()); assertTrue(fixture.seeks.isEmpty()) }
    }

    @Test
    fun pocketAdvanceAlbumRootRowsAndPreviewUseDirectTouchIdentity() {
        val fixture = advanceFixture()
        val supplied = advanceAlbumLibrary(30, 20)
        val groups = advanceAlbumGroups(supplied)
        fixture.librarySongs.value = supplied
        composeRule.setContent { fixture.Content() }
        awaitAdvanceSnapshot(fixture)
        advanceControl("pocketAdvanceMini")
        advanceControl("pocketAdvanceStart")
        composeRule.onNodeWithTag("pocketAdvanceRootAlbums").performScrollTo().performTouchInput { click() }
        composeRule.onNodeWithTag("pocketAdvanceAlbumCatalogue", useUnmergedTree = true).performScrollToIndex(20)
        val group = groups[21]
        composeRule.onNodeWithTag(albumRowTag(group), useUnmergedTree = true).performTouchInput { click() }
        composeRule.runOnIdle {
            assertEquals(PocketAdvanceBrowserPage.AlbumRecord(group.key), fixture.advanceNavigation.browserPage)
            assertEquals(group.key, fixture.advanceNavigation.selectedAlbumKey)
            assertTrue(fixture.songSelections.isEmpty())
        }
        composeRule.onNodeWithTag("pocketAdvanceAlbumRecord", useUnmergedTree = true).performScrollToIndex(10)
        composeRule.onNodeWithTag(albumTrackTag(group.songs[11]), useUnmergedTree = true).performTouchInput { click() }
        composeRule.runOnIdle { assertEquals(listOf(group.songs[11] to group.songs), fixture.songSelections) }
        advanceControl("pocketAdvanceStart")
        advanceControl("pocketAdvanceBack")
        composeRule.onNodeWithTag(albumArtTag(group), useUnmergedTree = true).performTouchInput { click() }
        composeRule.runOnIdle {
            assertEquals(PocketAdvanceBrowserPage.AlbumRecord(group.key), fixture.advanceNavigation.browserPage)
            assertEquals(1, fixture.songSelections.size)
            assertEquals(group.songs[11].stableUiKey(), fixture.advanceNavigation.selectedAlbumTrackKey)
            assertTrue(fixture.calls.isEmpty()); assertTrue(fixture.seeks.isEmpty())
        }
    }

    @Test
    fun pocketAdvanceAlbumViewportsSurviveStartBackCollapseAndRecreation() {
        val fixture = advanceFixture()
        val supplied = advanceAlbumLibrary(35, 30)
        val groups = advanceAlbumGroups(supplied)
        fixture.librarySongs.value = supplied
        val restoration = StateRestorationTester(composeRule)
        restoration.setContent { fixture.Content() }
        awaitAdvanceSnapshot(fixture)
        advanceControl("pocketAdvanceMini")
        val original = awaitAdvanceSnapshot(fixture)
        openAdvanceAlbums()
        val navigation = fixture.advanceNavigation
        composeRule.onNodeWithTag("pocketAdvanceAlbumCatalogue", useUnmergedTree = true).performScrollToIndex(15)
        val catalogueViewport = composeRule.runOnIdle { navigation.albumsListState.firstVisibleItemIndex to navigation.albumsListState.firstVisibleItemScrollOffset }
        val group = groups[16]
        composeRule.onNodeWithTag(albumRowTag(group), useUnmergedTree = true).performTouchInput { click() }
        repeat(12) { advanceControl("pocketAdvanceDown") }
        composeRule.onNodeWithTag("pocketAdvanceAlbumRecord", useUnmergedTree = true).performScrollToIndex(10)
        val beforeTouch = composeRule.runOnIdle { navigation.albumTracksListState.firstVisibleItemIndex to navigation.albumTracksListState.firstVisibleItemScrollOffset }
        composeRule.onNodeWithTag("pocketAdvanceAlbumRecord", useUnmergedTree = true).performTouchInput {
            down(Offset(centerX, height * .8f)); moveTo(Offset(centerX, height * .25f)); up()
        }
        composeRule.runOnIdle {
            assertTrue(beforeTouch != (navigation.albumTracksListState.firstVisibleItemIndex to navigation.albumTracksListState.firstVisibleItemScrollOffset))
            assertEquals(group.songs[12].stableUiKey(), navigation.selectedAlbumTrackKey)
            assertFalse(fixture.lyrics.lyricsComposed); assertFalse(fixture.morph.isDragging)
        }
        val trackViewport = composeRule.runOnIdle { navigation.albumTracksListState.firstVisibleItemIndex to navigation.albumTracksListState.firstVisibleItemScrollOffset }
        advanceControl("pocketAdvanceStart")
        advanceControl("pocketAdvanceStart")
        composeRule.runOnIdle { assertEquals(trackViewport, navigation.albumTracksListState.firstVisibleItemIndex to navigation.albumTracksListState.firstVisibleItemScrollOffset) }
        advanceControl("pocketAdvanceBack")
        composeRule.runOnIdle { assertEquals(catalogueViewport, navigation.albumsListState.firstVisibleItemIndex to navigation.albumsListState.firstVisibleItemScrollOffset) }
        advanceControl("pocketAdvanceNext")
        collapseAdvanceThroughHeader()
        composeRule.runOnIdle { assertTrue(fixture.morph.isCollapsedAndIdle); assertEquals(PocketAdvanceLcdMode.NowPlaying, navigation.lcdMode) }
        advanceControl("pocketAdvanceMini")
        val reopened = awaitAdvanceSnapshot(fixture)
        assertSame(original.owner, reopened.owner); assertEquals(original.expanded, reopened.expanded)
        advanceControl("pocketAdvanceStart")
        composeRule.runOnIdle {
            assertEquals(PocketAdvanceBrowserPage.AlbumRecord(group.key), navigation.browserPage)
            assertEquals(trackViewport, navigation.albumTracksListState.firstVisibleItemIndex to navigation.albumTracksListState.firstVisibleItemScrollOffset)
            fixture.current.value = fixture.songs.first().copy(title = "External track change")
        }
        restoration.emulateSavedInstanceStateRestore()
        awaitAdvanceSnapshot(fixture)
        composeRule.runOnIdle {
            assertEquals(PocketAdvanceLcdMode.NowPlaying, fixture.advanceNavigation.lcdMode)
            assertEquals(PocketAdvanceBrowserPage.AlbumRecord(group.key), fixture.advanceNavigation.browserPage)
        }
        advanceControl("pocketAdvanceStart")
        composeRule.runOnIdle {
            assertEquals(group.songs[12].stableUiKey(), fixture.advanceNavigation.selectedAlbumTrackKey)
            assertEquals(trackViewport, fixture.advanceNavigation.albumTracksListState.firstVisibleItemIndex to fixture.advanceNavigation.albumTracksListState.firstVisibleItemScrollOffset)
            assertTrue(fixture.songSelections.isEmpty()); assertTrue(fixture.calls.isEmpty()); assertTrue(fixture.seeks.isEmpty())
        }
    }

    @Test
    fun pocketAdvanceAlbumRecordReconcilesMetadataReadinessTracksAndAlbumRemoval() {
        val fixture = advanceFixture()
        val supplied = advanceAlbumLibrary(3, 6)
        val group = advanceAlbumGroups(supplied)[1]
        fixture.librarySongs.value = supplied
        composeRule.setContent { fixture.Content() }
        awaitAdvanceSnapshot(fixture)
        advanceControl("pocketAdvanceMini")
        openAdvanceAlbums()
        advanceControl("pocketAdvanceDown")
        advanceControl("pocketAdvanceNext")
        advanceControl("pocketAdvanceDown")
        val selected = group.songs[1]
        val updated = supplied.map { if (it.folderPath == group.key) it.copy(album = "Revised album", title = "Revised " + it.title,
            albumArtUri = Uri.parse("https://invalid.example/remote-cover"), trackNumber = if (it.id == selected.id) 99 else it.trackNumber) else it }
        composeRule.runOnIdle { fixture.librarySongs.value = updated }
        val currentGroup = advanceAlbumGroups(updated).single { it.key == group.key }
        composeRule.onNodeWithTag("pocketAdvanceAlbumRecord", useUnmergedTree = true).performScrollToIndex(5)
        composeRule.onNodeWithTag(albumTrackTag(selected), useUnmergedTree = true).assertIsSelected()
        composeRule.onNodeWithTag(albumArtTag(group), useUnmergedTree = true).assertIsDisplayed()
        composeRule.runOnIdle { fixture.libraryReady.value = false; fixture.librarySongs.value = emptyList() }
        composeRule.onNodeWithTag("pocketAdvanceAlbumRecordEmpty", useUnmergedTree = true).assertExists()
        composeRule.onNodeWithTag("pocketAdvancePlay").assertIsNotEnabled()
        composeRule.onNodeWithTag("pocketAdvanceNext").assertIsNotEnabled()
        advanceControl("pocketAdvancePlay")
        composeRule.runOnIdle {
            assertEquals(PocketAdvanceBrowserPage.AlbumRecord(group.key), fixture.advanceNavigation.browserPage)
            assertEquals(selected.stableUiKey(), fixture.advanceNavigation.selectedAlbumTrackKey)
            assertTrue(fixture.songSelections.isEmpty())
            fixture.librarySongs.value = updated; fixture.libraryReady.value = true
        }
        advanceControl("pocketAdvanceNext")
        val currentTrack = currentGroup.songs.single { it.stableUiKey() == selected.stableUiKey() }
        composeRule.runOnIdle { assertEquals(listOf(currentTrack to currentGroup.songs), fixture.songSelections) }
        advanceControl("pocketAdvanceStart")
        val removedTrack = updated.filterNot { it.stableUiKey() == selected.stableUiKey() }
        composeRule.runOnIdle { fixture.librarySongs.value = removedTrack }
        val remainingGroup = advanceAlbumGroups(removedTrack).single { it.key == group.key }
        composeRule.runOnIdle { assertEquals(remainingGroup.songs.last().stableUiKey(), fixture.advanceNavigation.selectedAlbumTrackKey) }
        val withoutAlbum = removedTrack.filterNot { it.folderPath == group.key }
        composeRule.runOnIdle { fixture.libraryReady.value = false; fixture.librarySongs.value = withoutAlbum }
        composeRule.onNodeWithTag("pocketAdvanceAlbumRecordEmpty", useUnmergedTree = true).assertExists()
        composeRule.runOnIdle { fixture.libraryReady.value = true }
        composeRule.onNodeWithTag("pocketAdvanceAlbumCatalogue", useUnmergedTree = true).assertExists()
        composeRule.runOnIdle {
            assertEquals(PocketAdvanceBrowserPage.AlbumCatalogue, fixture.advanceNavigation.browserPage)
            assertEquals(null, fixture.advanceNavigation.retainedAlbumKey)
            assertEquals(null, fixture.advanceNavigation.selectedAlbumTrackKey)
            assertEquals(advanceAlbumGroups(withoutAlbum).last().key, fixture.advanceNavigation.selectedAlbumKey)
            fixture.librarySongs.value = emptyList()
        }
        composeRule.onNodeWithTag("pocketAdvanceAlbumCatalogueEmpty", useUnmergedTree = true).assertExists()
        composeRule.onNodeWithTag("pocketAdvancePlay").assertIsNotEnabled()
        composeRule.runOnIdle {
            assertEquals(null, fixture.advanceNavigation.selectedAlbumKey)
            assertEquals(1, fixture.songSelections.size)
            assertTrue(fixture.calls.isEmpty()); assertTrue(fixture.seeks.isEmpty())
        }
    }

    @Test
    fun pocketAdvanceAlbumArtworkMovesContinuouslyAndConfirmationWorksDuringOpening() {
        val fixture = advanceFixture()
        val supplied = advanceAlbumLibrary(3, 8)
        val group = advanceAlbumGroups(supplied).first()
        fixture.librarySongs.value = supplied
        composeRule.setContent { fixture.Content() }
        awaitAdvanceSnapshot(fixture)
        advanceControl("pocketAdvanceMini")
        openAdvanceAlbums()
        val tag = albumArtTag(group)
        val catalogue = composeRule.onNodeWithTag(tag, useUnmergedTree = true).fetchSemanticsNode().boundsInRoot
        val archive = composeRule.onNodeWithTag("pocketAdvanceAlbumArchive", useUnmergedTree = true).fetchSemanticsNode().boundsInRoot
        composeRule.mainClock.autoAdvance = false
        try {
            advanceControl("pocketAdvancePlay")
            composeRule.mainClock.advanceTimeByFrame()
            composeRule.mainClock.advanceTimeBy(80)
            val middle = composeRule.onNodeWithTag(tag, useUnmergedTree = true).fetchSemanticsNode().boundsInRoot
            composeRule.onAllNodesWithTag(tag, useUnmergedTree = true).assertCountEquals(1)
            composeRule.mainClock.advanceTimeBy(240)
            val record = composeRule.onNodeWithTag(tag, useUnmergedTree = true).fetchSemanticsNode().boundsInRoot
            assertTrue(catalogue.width > middle.width && middle.width > record.width)
            assertTrue(record.top < catalogue.top)
            listOf(catalogue, middle, record).forEach { rect ->
                assertTrue(rect.left >= archive.left && rect.right <= archive.right && rect.top >= archive.top && rect.bottom <= archive.bottom)
            }
            advanceControl("pocketAdvanceBack")
            composeRule.mainClock.advanceTimeByFrame()
            composeRule.mainClock.advanceTimeBy(80)
            val closing = composeRule.onNodeWithTag(tag, useUnmergedTree = true).fetchSemanticsNode().boundsInRoot
            assertTrue(closing.width > record.width && closing.width < catalogue.width)
            // Reversing the short LCD transition keeps one cover and cannot dispatch playback.
            advanceControl("pocketAdvancePlay")
            composeRule.mainClock.advanceTimeByFrame()
            composeRule.mainClock.advanceTimeBy(80)
            composeRule.onAllNodesWithTag(tag, useUnmergedTree = true).assertCountEquals(1)
            composeRule.runOnIdle { assertTrue(fixture.songSelections.isEmpty()) }
            // The animation is decorative: an explicit accessible confirmation remains usable now.
            val confirm = composeRule.onNodeWithTag("pocketAdvancePlay").fetchSemanticsNode().config[SemanticsActions.OnClick].action!!
            composeRule.runOnIdle { assertTrue(confirm()); assertTrue(confirm()) }
            composeRule.mainClock.advanceTimeBy(600)
            composeRule.runOnIdle {
                assertEquals(listOf(group.songs.first() to group.songs), fixture.songSelections)
                assertEquals(PocketAdvanceLcdMode.NowPlaying, fixture.advanceNavigation.lcdMode)
                assertTrue(fixture.calls.isEmpty()); assertTrue(fixture.seeks.isEmpty())
            }
            composeRule.onNodeWithTag("pocketAdvanceAlbumArchive", useUnmergedTree = true).assertDoesNotExist()
        } finally { composeRule.mainClock.autoAdvance = true }
    }

    @Test
    fun pocketAdvanceAlbumHoldsKeepPreviewCurrentAndCancelAtPageAndOverlayBoundaries() {
        val fixture = advanceFixture()
        val supplied = advanceAlbumLibrary(8, 8)
        val groups = advanceAlbumGroups(supplied)
        fixture.librarySongs.value = supplied
        composeRule.setContent { fixture.Content() }
        awaitAdvanceSnapshot(fixture)
        advanceControl("pocketAdvanceMini")
        openAdvanceAlbums()
        composeRule.mainClock.autoAdvance = false
        try {
            beginAdvanceHold("pocketAdvanceDown")
            composeRule.runOnIdle { assertEquals(groups[1].key, fixture.advanceNavigation.selectedAlbumKey) }
            composeRule.mainClock.advanceTimeBy(400)
            composeRule.onNodeWithTag(albumArtTag(groups[2]), useUnmergedTree = true).assertIsDisplayed()
            composeRule.runOnIdle { fixture.queueVisible.value = true }
            composeRule.mainClock.advanceTimeBy(1_000)
            composeRule.runOnIdle { assertEquals(groups[2].key, fixture.advanceNavigation.selectedAlbumKey); fixture.queueVisible.value = false }
            composeRule.mainClock.advanceTimeBy(600)
            composeRule.runOnIdle { assertEquals(groups[2].key, fixture.advanceNavigation.selectedAlbumKey) }
            composeRule.onRoot().performTouchInput { up() }
            composeRule.mainClock.advanceTimeByFrame()
            beginAdvanceHold("pocketAdvanceDown")
            val upTarget = composeRule.onNodeWithTag("pocketAdvanceUp", useUnmergedTree = true).fetchSemanticsNode().boundsInRoot
            composeRule.onRoot().performTouchInput { down(pointerId = 1, position = upTarget.center) }
            composeRule.mainClock.advanceTimeBy(600)
            composeRule.runOnIdle { assertEquals(groups[3].key, fixture.advanceNavigation.selectedAlbumKey) }
            composeRule.onRoot().performTouchInput { up(pointerId = 0); up(pointerId = 1) }
            composeRule.mainClock.advanceTimeByFrame()
            beginAdvanceHold("pocketAdvanceDown")
            composeRule.mainClock.advanceTimeBy(400)
            val selected = groups[5]
            composeRule.runOnIdle {
                assertEquals(selected.key, fixture.advanceNavigation.selectedAlbumKey)
                fixture.advanceNavigation.openAlbum(selected.key, 5)
            }
            composeRule.mainClock.advanceTimeBy(1_000)
            composeRule.runOnIdle { assertEquals(selected.songs.first().stableUiKey(), fixture.advanceNavigation.selectedAlbumTrackKey) }
            composeRule.onRoot().performTouchInput { up() }
            composeRule.mainClock.advanceTimeByFrame()
            composeRule.runOnIdle { fixture.advanceNavigation.selectAlbumTrack(selected.songs[6].stableUiKey(), 6) }
            beginAdvanceHold("pocketAdvanceDown")
            composeRule.mainClock.advanceTimeBy(1_200)
            composeRule.runOnIdle { assertEquals(selected.songs.last().stableUiKey(), fixture.advanceNavigation.selectedAlbumTrackKey) }
            composeRule.onRoot().performTouchInput { up() }
            composeRule.mainClock.advanceTimeByFrame()
            advanceControl("pocketAdvanceDown")
            composeRule.mainClock.advanceTimeByFrame()
            composeRule.runOnIdle { assertEquals(selected.songs.first().stableUiKey(), fixture.advanceNavigation.selectedAlbumTrackKey) }
            beginAdvanceHold("pocketAdvanceDown")
            composeRule.mainClock.advanceTimeBy(400)
            composeRule.runOnIdle { fixture.advanceNavigation.back() }
            composeRule.mainClock.advanceTimeBy(1_000)
            composeRule.runOnIdle {
                assertEquals(PocketAdvanceBrowserPage.AlbumCatalogue, fixture.advanceNavigation.browserPage)
                assertEquals(selected.key, fixture.advanceNavigation.selectedAlbumKey)
                assertEquals(selected.songs[2].stableUiKey(), fixture.advanceNavigation.selectedAlbumTrackKey)
                assertTrue(fixture.songSelections.isEmpty()); assertTrue(fixture.calls.isEmpty()); assertTrue(fixture.seeks.isEmpty())
            }
            composeRule.onRoot().performTouchInput { up() }
        } finally { composeRule.mainClock.autoAdvance = true }
    }

    @Test
    fun pocketAdvanceAlbumCatalogueAndTracksRevealAdjacentRowsWithoutPageJumps() {
        val fixture = advanceFixture()
        val supplied = advanceAlbumLibrary(40, 35)
        val groups = advanceAlbumGroups(supplied)
        fixture.librarySongs.value = supplied
        composeRule.setContent { fixture.Content() }
        awaitAdvanceSnapshot(fixture)
        advanceControl("pocketAdvanceMini")
        openAdvanceAlbums()
        val navigation = fixture.advanceNavigation
        assertAdvanceBrowseEdgeReveal("pocketAdvanceAlbumCatalogue", navigation.albumsListState,
            rowTag = { albumRowTag(groups[it]) }, select = { navigation.albumsCursor.select(groups[it].key, it) })
        val group = groups[requireNotNull(navigation.selectedAlbumIndex(groups.map { it.key }))]
        advanceControl("pocketAdvanceNext")
        assertAdvanceBrowseEdgeReveal("pocketAdvanceAlbumRecord", navigation.albumTracksListState,
            rowTag = { albumTrackTag(group.songs[it]) }, select = { navigation.selectAlbumTrack(group.songs[it].stableUiKey(), it) })
        composeRule.runOnIdle {
            assertEquals(group.songs.size, navigation.albumTracksListState.layoutInfo.totalItemsCount)
            assertTrue(fixture.songSelections.isEmpty()); assertFalse(fixture.lyrics.lyricsComposed); assertFalse(fixture.morph.isDragging)
        }
    }

    @Test
    fun pocketAdvanceAlbumArchiveYieldsToCancelledReversedCollapseAndPortraitFallback() {
        val fixture = advanceFixture()
        val supplied = advanceAlbumLibrary(3, 30)
        val group = advanceAlbumGroups(supplied)[1]
        fixture.librarySongs.value = supplied
        composeRule.setContent { fixture.Content() }
        awaitAdvanceSnapshot(fixture)
        advanceControl("pocketAdvanceMini")
        val original = awaitAdvanceSnapshot(fixture)
        openAdvanceAlbums()
        advanceControl("pocketAdvanceDown")
        advanceControl("pocketAdvanceNext")
        repeat(12) { advanceControl("pocketAdvanceDown") }
        val browsing = awaitAdvanceSnapshot(fixture)
        assertSame(original.owner, browsing.owner); assertEquals(original.expanded, browsing.expanded); assertEquals(original.mini, browsing.mini)
        val viewport = composeRule.runOnIdle { fixture.advanceNavigation.albumTracksListState.firstVisibleItemIndex to fixture.advanceNavigation.albumTracksListState.firstVisibleItemScrollOffset }
        for (cancelled in listOf(true, false)) {
            val header = composeRule.onNodeWithTag("pocketAdvanceHeader", useUnmergedTree = true).fetchSemanticsNode().boundsInRoot
            composeRule.onRoot().performTouchInput { down(header.center); moveBy(Offset(0f, 48f)) }
            composeRule.onNodeWithTag("pocketAdvanceAlbumArchive", useUnmergedTree = true).assertDoesNotExist()
            composeRule.runOnIdle { assertTrue(fixture.morph.isDragging) }
            composeRule.onRoot().performTouchInput { if (cancelled) cancel() else { moveTo(header.center - Offset(0f, 24f)); up() } }
            composeRule.onNodeWithTag("pocketAdvanceAlbumRecord", useUnmergedTree = true).assertExists()
            composeRule.runOnIdle {
                assertEquals(1f, fixture.morph.progress, 0f)
                assertEquals(group.songs[12].stableUiKey(), fixture.advanceNavigation.selectedAlbumTrackKey)
                assertEquals(viewport, fixture.advanceNavigation.albumTracksListState.firstVisibleItemIndex to fixture.advanceNavigation.albumTracksListState.firstVisibleItemScrollOffset)
            }
        }
        composeRule.runOnIdle { fixture.viewport.value = DpSize(720.dp, 1180.dp) }
        composeRule.runOnIdle {
            assertEquals(PlayerPresentationIdentity.Existing(PlayerTheme.CLASSIC_WHEEL), fixture.resolvedIdentity)
            assertEquals(PocketAdvanceLcdMode.NowPlaying, fixture.advanceNavigation.lcdMode)
            fixture.viewport.value = DpSize(1200.dp, 720.dp)
        }
        awaitAdvanceSnapshot(fixture)
        advanceControl("pocketAdvanceStart")
        composeRule.onNodeWithTag("pocketAdvanceAlbumRecord", useUnmergedTree = true).assertExists()
        composeRule.runOnIdle {
            assertEquals(group.songs[12].stableUiKey(), fixture.advanceNavigation.selectedAlbumTrackKey)
            assertEquals(viewport, fixture.advanceNavigation.albumTracksListState.firstVisibleItemIndex to fixture.advanceNavigation.albumTracksListState.firstVisibleItemScrollOffset)
            assertTrue(fixture.songSelections.isEmpty()); assertTrue(fixture.calls.isEmpty()); assertTrue(fixture.seeks.isEmpty())
        }
    }

    @Test
    fun pocketAdvanceArtistsHardwareOpensTheCanonicalGroupAndPlaysItsCompleteOrderedContext() {
        val fixture = advanceFixture()
        val supplied = advanceArtistLibrary(3, 5).reversed()
        val groups = advanceArtistGroups(supplied)
        fixture.librarySongs.value = supplied
        composeRule.setContent { fixture.Content() }
        awaitAdvanceSnapshot(fixture)
        advanceControl("pocketAdvanceMini")
        openAdvanceArtists()
        composeRule.onNodeWithTag(advanceArtistTag(groups.first()), useUnmergedTree = true).assertIsSelected()
        advanceControl("pocketAdvanceUp")
        composeRule.onNodeWithTag(advanceArtistTag(groups.last()), useUnmergedTree = true).assertIsSelected()
        advanceControl("pocketAdvanceDown")
        advanceControl("pocketAdvanceDown")
        val group = groups[1]
        assertEquals(listOf(6L, 7L, 8L, 9L, 10L), group.songs.map { it.id })
        advanceControl("pocketAdvancePlay")
        composeRule.runOnIdle {
            assertEquals(PocketAdvanceBrowserPage.ArtistSongs(group.key), fixture.advanceNavigation.browserPage)
            assertTrue(fixture.songSelections.isEmpty())
        }
        composeRule.onNodeWithTag(advanceArtistSongTag(group.songs.first()), useUnmergedTree = true).assertIsSelected()
        advanceControl("pocketAdvanceUp")
        composeRule.onNodeWithTag(advanceArtistSongTag(group.songs.last()), useUnmergedTree = true).assertIsSelected()
        advanceControl("pocketAdvanceDown")
        advanceControl("pocketAdvanceDown")
        advanceControl("pocketAdvancePlay")
        composeRule.runOnIdle {
            assertEquals(listOf(group.songs[1] to group.songs), fixture.songSelections)
            assertEquals(PocketAdvanceLcdMode.NowPlaying, fixture.advanceNavigation.lcdMode)
        }
        advanceControl("pocketAdvanceStart")
        composeRule.onNodeWithTag(advanceArtistSongTag(group.songs[1]), useUnmergedTree = true).assertIsSelected()
        advanceControl("pocketAdvanceNext")
        composeRule.runOnIdle { assertEquals(listOf(group.songs[1] to group.songs, group.songs[1] to group.songs), fixture.songSelections) }
        advanceControl("pocketAdvanceStart")
        advanceControl("pocketAdvanceBack")
        composeRule.onNodeWithTag(advanceArtistTag(group), useUnmergedTree = true).assertIsSelected()
        advanceControl("pocketAdvancePrevious")
        composeRule.onNodeWithTag("pocketAdvanceRootArtists").assertIsSelected()
        advanceControl("pocketAdvanceNext")
        advanceControl("pocketAdvanceNext")
        composeRule.runOnIdle {
            assertEquals(PocketAdvanceBrowserPage.ArtistSongs(group.key), fixture.advanceNavigation.browserPage)
            assertEquals(2, fixture.songSelections.size)
            assertTrue(fixture.calls.isEmpty()); assertTrue(fixture.seeks.isEmpty())
        }
    }

    @Test
    fun pocketAdvanceArtistsFollowTheCurrentLibrarySortWithoutLosingCanonicalSelection() {
        val fixture = advanceFixture()
        val supplied = advanceArtistLibrary(3, 4).filter { song ->
            song.artist != "Artist 01" || song.trackNumber == 1
        }.filter { song -> song.artist != "Artist 03" || song.trackNumber <= 2 }.reversed()
        val countDescending = LibrarySortState(LibrarySortOption.SONG_COUNT, LibrarySortDirection.DESCENDING)
        val groups = advanceArtistGroups(supplied, countDescending)
        assertEquals(listOf("Artist 02", "Artist 03", "Artist 01"), groups.map { it.name })
        fixture.librarySongs.value = supplied
        fixture.artistSortState.value = countDescending
        composeRule.setContent { fixture.Content() }
        awaitAdvanceSnapshot(fixture)
        advanceControl("pocketAdvanceMini")
        openAdvanceArtists()
        val selected = groups.first()
        composeRule.onNodeWithTag(advanceArtistTag(selected), useUnmergedTree = true).assertIsSelected()
        composeRule.runOnIdle {
            fixture.artistSortState.value = LibrarySortState(LibrarySortOption.NAME, LibrarySortDirection.ASCENDING)
        }
        composeRule.onNodeWithTag(advanceArtistTag(selected), useUnmergedTree = true).assertIsSelected()
        composeRule.runOnIdle {
            assertEquals(1, fixture.advanceNavigation.selectedArtistIndex(advanceArtistGroups(supplied).map { it.key }))
        }
        advanceControl("pocketAdvancePlay")
        composeRule.runOnIdle {
            assertEquals(PocketAdvanceBrowserPage.ArtistSongs(selected.key), fixture.advanceNavigation.browserPage)
            assertTrue(fixture.songSelections.isEmpty())
        }
        advanceControl("pocketAdvancePlay")
        composeRule.runOnIdle {
            assertEquals(listOf(selected.songs.first() to selected.songs), fixture.songSelections)
            assertTrue(fixture.calls.isEmpty()); assertTrue(fixture.seeks.isEmpty())
        }
    }

    @Test
    fun pocketAdvanceArtistAndSongTouchTargetsActivateTheirOwnRowsExactlyOnce() {
        val fixture = advanceFixture()
        val supplied = advanceArtistLibrary(3, 5).reversed()
        val groups = advanceArtistGroups(supplied)
        fixture.librarySongs.value = supplied
        composeRule.setContent { fixture.Content() }
        awaitAdvanceSnapshot(fixture)
        advanceControl("pocketAdvanceMini")
        advanceControl("pocketAdvanceStart")
        composeRule.onNodeWithTag("pocketAdvanceBrowser", useUnmergedTree = true).performScrollToIndex(2)
        composeRule.onNodeWithTag("pocketAdvanceRootArtists", useUnmergedTree = true).performTouchInput { click() }
        composeRule.onNodeWithTag("pocketAdvanceArtists", useUnmergedTree = true).assertExists()
        composeRule.runOnIdle { assertEquals(PocketAdvanceRootEntry.Artists, fixture.advanceNavigation.selectedRootEntry) }
        // The touched group differs from the hardware highlight; its own identity must win.
        val group = groups[2]
        composeRule.onNodeWithTag(advanceArtistTag(group), useUnmergedTree = true).performScrollTo().performTouchInput { click() }
        composeRule.runOnIdle {
            assertEquals(group.key, fixture.advanceNavigation.selectedArtistKey)
            assertEquals(PocketAdvanceBrowserPage.ArtistSongs(group.key), fixture.advanceNavigation.browserPage)
            assertTrue(fixture.songSelections.isEmpty())
        }
        composeRule.onNodeWithTag("pocketAdvanceArtistSongs", useUnmergedTree = true).performScrollToIndex(3)
        composeRule.onNodeWithTag(advanceArtistSongTag(group.songs[3]), useUnmergedTree = true).performTouchInput { click() }
        composeRule.runOnIdle {
            assertEquals(listOf(group.songs[3] to group.songs), fixture.songSelections)
            assertEquals(group.songs[3].stableUiKey(), fixture.advanceNavigation.selectedArtistSongKey)
            assertEquals(PocketAdvanceLcdMode.NowPlaying, fixture.advanceNavigation.lcdMode)
            assertTrue(fixture.calls.isEmpty()); assertTrue(fixture.seeks.isEmpty())
        }
        advanceControl("pocketAdvanceStart")
        composeRule.onNodeWithTag(advanceArtistSongTag(group.songs[3]), useUnmergedTree = true).assertIsSelected()
    }

    @Test
    fun pocketAdvanceArtistsKeepSeparateTouchViewportsThroughBackStartAndSavedState() {
        val fixture = advanceFixture()
        val supplied = advanceArtistLibrary(40, 35).reversed()
        val groups = advanceArtistGroups(supplied)
        fixture.librarySongs.value = supplied
        val restoration = StateRestorationTester(composeRule)
        restoration.setContent { fixture.Content() }
        awaitAdvanceSnapshot(fixture)
        advanceControl("pocketAdvanceMini")
        openAdvanceArtists()
        val navigation = fixture.advanceNavigation
        val artistsState = navigation.artistsListState
        composeRule.onNodeWithTag("pocketAdvanceArtists", useUnmergedTree = true).performScrollToIndex(10)
        val beforeTouch = composeRule.runOnIdle { artistsState.firstVisibleItemIndex to artistsState.firstVisibleItemScrollOffset }
        composeRule.onNodeWithTag("pocketAdvanceArtists", useUnmergedTree = true).performTouchInput {
            down(Offset(centerX, height * .8f)); moveTo(Offset(centerX, height * .25f)); up()
        }
        composeRule.runOnIdle {
            assertTrue(beforeTouch != (artistsState.firstVisibleItemIndex to artistsState.firstVisibleItemScrollOffset))
            assertEquals(groups.first().key, navigation.selectedArtistKey)
            assertFalse(fixture.lyrics.lyricsComposed); assertFalse(fixture.morph.isDragging)
        }
        composeRule.onNodeWithTag("pocketAdvanceArtists", useUnmergedTree = true).performScrollToIndex(20)
        val artistsViewport = composeRule.runOnIdle { artistsState.firstVisibleItemIndex to artistsState.firstVisibleItemScrollOffset }
        val group = groups[21]
        composeRule.onNodeWithTag(advanceArtistTag(group), useUnmergedTree = true).performTouchInput { click() }
        repeat(12) { advanceControl("pocketAdvanceDown") }
        val tracksState = navigation.artistSongsListState
        composeRule.onNodeWithTag("pocketAdvanceArtistSongs", useUnmergedTree = true).performScrollToIndex(10)
        val tracksBeforeTouch = composeRule.runOnIdle { tracksState.firstVisibleItemIndex to tracksState.firstVisibleItemScrollOffset }
        composeRule.onNodeWithTag("pocketAdvanceArtistSongs", useUnmergedTree = true).performTouchInput {
            down(Offset(centerX, height * .8f)); moveTo(Offset(centerX, height * .25f)); up()
        }
        composeRule.runOnIdle {
            assertTrue(tracksBeforeTouch != (tracksState.firstVisibleItemIndex to tracksState.firstVisibleItemScrollOffset))
            assertEquals(group.songs[12].stableUiKey(), navigation.selectedArtistSongKey)
            assertFalse(fixture.lyrics.lyricsComposed); assertFalse(fixture.morph.isDragging)
            assertEquals(1f, fixture.morph.progress, 0f)
        }
        composeRule.onNodeWithTag("pocketAdvanceArtistSongs", useUnmergedTree = true).performScrollToIndex(20)
        val tracksViewport = composeRule.runOnIdle { tracksState.firstVisibleItemIndex to tracksState.firstVisibleItemScrollOffset }
        advanceControl("pocketAdvancePlay")
        composeRule.runOnIdle { assertEquals(listOf(group.songs[12] to group.songs), fixture.songSelections) }
        advanceControl("pocketAdvanceStart")
        composeRule.runOnIdle {
            assertEquals(group.songs[12].stableUiKey(), navigation.selectedArtistSongKey)
            assertEquals(tracksViewport, tracksState.firstVisibleItemIndex to tracksState.firstVisibleItemScrollOffset)
        }
        advanceControl("pocketAdvanceBack")
        composeRule.onNodeWithTag(advanceArtistTag(group), useUnmergedTree = true).assertIsSelected()
        composeRule.runOnIdle {
            assertEquals(artistsViewport, artistsState.firstVisibleItemIndex to artistsState.firstVisibleItemScrollOffset)
        }
        advanceControl("pocketAdvanceNext")
        composeRule.runOnIdle {
            assertSame(tracksState, navigation.artistSongsListState)
            assertEquals(tracksViewport, tracksState.firstVisibleItemIndex to tracksState.firstVisibleItemScrollOffset)
            fixture.current.value = fixture.songs.first().copy(title = "Changed outside the console")
        }
        restoration.emulateSavedInstanceStateRestore()
        awaitAdvanceSnapshot(fixture)
        composeRule.runOnIdle {
            assertNotSame(navigation, fixture.advanceNavigation)
            assertEquals(PocketAdvanceLcdMode.NowPlaying, fixture.advanceNavigation.lcdMode)
            assertEquals(PocketAdvanceBrowserPage.ArtistSongs(group.key), fixture.advanceNavigation.browserPage)
            assertEquals(group.songs[12].stableUiKey(), fixture.advanceNavigation.selectedArtistSongKey)
        }
        advanceControl("pocketAdvanceStart")
        composeRule.onNodeWithTag("pocketAdvanceArtistSongs", useUnmergedTree = true).assertExists()
        composeRule.runOnIdle {
            assertEquals(tracksViewport, fixture.advanceNavigation.artistSongsListState.firstVisibleItemIndex to
                fixture.advanceNavigation.artistSongsListState.firstVisibleItemScrollOffset)
        }
        advanceControl("pocketAdvanceBack")
        composeRule.runOnIdle {
            assertEquals(artistsViewport, fixture.advanceNavigation.artistsListState.firstVisibleItemIndex to
                fixture.advanceNavigation.artistsListState.firstVisibleItemScrollOffset)
            assertEquals(group.key, fixture.advanceNavigation.selectedArtistKey)
            assertFalse(fixture.lyrics.lyricsComposed); assertFalse(fixture.morph.isDragging)
            assertEquals(1, fixture.songSelections.size)
            assertTrue(fixture.calls.isEmpty()); assertTrue(fixture.seeks.isEmpty())
        }
    }

    @Test
    fun pocketAdvanceArtistsAndArtistSongsRevealAdjacentRowsAtBothViewportEdges() {
        val fixture = advanceFixture()
        val supplied = advanceArtistLibrary(30, 30)
        val groups = advanceArtistGroups(supplied)
        fixture.librarySongs.value = supplied
        composeRule.setContent { fixture.Content() }
        awaitAdvanceSnapshot(fixture)
        advanceControl("pocketAdvanceMini")
        openAdvanceArtists()
        val navigation = fixture.advanceNavigation
        assertAdvanceBrowseEdgeReveal(
            "pocketAdvanceArtists", navigation.artistsListState,
            rowTag = { index -> advanceArtistTag(groups[index]) },
            select = { index ->
                navigation.openArtist(groups[index].key, index)
                navigation.back()
            }
        )
        val group = groups[2]
        composeRule.runOnIdle { navigation.openArtist(group.key, 2) }
        composeRule.onNodeWithTag("pocketAdvanceArtistSongs", useUnmergedTree = true).assertExists()
        assertAdvanceBrowseEdgeReveal(
            "pocketAdvanceArtistSongs", navigation.artistSongsListState,
            rowTag = { index -> advanceArtistSongTag(group.songs[index]) },
            select = { index -> navigation.selectArtistSong(group.songs[index].stableUiKey(), index) }
        )
        composeRule.runOnIdle {
            assertFalse(fixture.lyrics.lyricsComposed); assertFalse(fixture.morph.isDragging)
            assertEquals(1f, fixture.morph.progress, 0f)
            assertTrue(fixture.songSelections.isEmpty()); assertTrue(fixture.calls.isEmpty()); assertTrue(fixture.seeks.isEmpty())
        }
    }

    @Test
    fun pocketAdvanceArtistSongsReconcileCanonicalIdentityReadinessAndConfirmedRemoval() {
        val fixture = advanceFixture()
        val supplied = advanceArtistLibrary(3, 4)
        val group = advanceArtistGroups(supplied)[1]
        fixture.librarySongs.value = supplied
        composeRule.setContent { fixture.Content() }
        awaitAdvanceSnapshot(fixture)
        advanceControl("pocketAdvanceMini")
        openAdvanceArtists()
        advanceControl("pocketAdvanceDown")
        advanceControl("pocketAdvanceNext")
        advanceControl("pocketAdvanceDown")
        val selected = group.songs[1]
        val updated = supplied.reversed().map {
            if (it in group.songs) it.copy(artist = "  ARTIST 02  ", title = "Updated " + it.title,
                trackNumber = if (it.id == selected.id) 99 else it.trackNumber) else it
        }
        val updatedGroup = advanceArtistGroups(updated).single { it.key == group.key }
        composeRule.runOnIdle { fixture.librarySongs.value = updated }
        composeRule.onNodeWithTag(advanceArtistSongTag(selected), useUnmergedTree = true).assertIsSelected()
        composeRule.runOnIdle {
            fixture.libraryReady.value = false
            fixture.librarySongs.value = emptyList()
        }
        composeRule.onNodeWithTag("pocketAdvanceArtistSongsEmpty", useUnmergedTree = true).assertExists()
        composeRule.onNodeWithTag("pocketAdvancePlay").assertIsNotEnabled()
        composeRule.onNodeWithTag("pocketAdvanceNext").assertIsNotEnabled()
        advanceControl("pocketAdvancePlay")
        advanceControl("pocketAdvanceNext")
        composeRule.runOnIdle {
            assertEquals(PocketAdvanceBrowserPage.ArtistSongs(group.key), fixture.advanceNavigation.browserPage)
            assertEquals(selected.stableUiKey(), fixture.advanceNavigation.selectedArtistSongKey)
            assertTrue(fixture.songSelections.isEmpty())
            fixture.librarySongs.value = updated
            fixture.libraryReady.value = true
        }
        composeRule.onNodeWithTag(advanceArtistSongTag(selected), useUnmergedTree = true).assertIsSelected()
        advanceControl("pocketAdvanceNext")
        val currentSelected = updatedGroup.songs.single { it.stableUiKey() == selected.stableUiKey() }
        composeRule.runOnIdle { assertEquals(listOf(currentSelected to updatedGroup.songs), fixture.songSelections) }
        advanceControl("pocketAdvanceStart")
        val remaining = updated.filterNot { it.stableUiKey() == selected.stableUiKey() }
        val remainingGroup = advanceArtistGroups(remaining).single { it.key == group.key }
        val neighbor = remainingGroup.songs.last()
        composeRule.runOnIdle { fixture.librarySongs.value = remaining }
        composeRule.onNodeWithTag(advanceArtistSongTag(neighbor), useUnmergedTree = true).assertIsSelected()
        advanceControl("pocketAdvancePlay")
        composeRule.runOnIdle { assertEquals(listOf(currentSelected to updatedGroup.songs, neighbor to remainingGroup.songs), fixture.songSelections) }
        advanceControl("pocketAdvanceStart")
        val withoutArtist = remaining.filterNot { it in remainingGroup.songs }
        composeRule.runOnIdle {
            fixture.libraryReady.value = false
            fixture.librarySongs.value = withoutArtist
        }
        composeRule.onNodeWithTag("pocketAdvanceArtistSongsEmpty", useUnmergedTree = true).assertExists()
        composeRule.runOnIdle {
            assertEquals(PocketAdvanceBrowserPage.ArtistSongs(group.key), fixture.advanceNavigation.browserPage)
            assertEquals(neighbor.stableUiKey(), fixture.advanceNavigation.selectedArtistSongKey)
            fixture.libraryReady.value = true
        }
        composeRule.onNodeWithTag("pocketAdvanceArtists", useUnmergedTree = true).assertExists()
        composeRule.runOnIdle {
            assertEquals(PocketAdvanceBrowserPage.Artists, fixture.advanceNavigation.browserPage)
            assertEquals(null, fixture.advanceNavigation.selectedArtistSongKey)
            assertEquals(advanceArtistGroups(withoutArtist).last().key, fixture.advanceNavigation.selectedArtistKey)
            assertEquals(2, fixture.songSelections.size)
            assertTrue(fixture.calls.isEmpty()); assertTrue(fixture.seeks.isEmpty())
        }
    }

    @Test
    fun pocketAdvanceArtistSongsPreserveMorphAnchorsThroughCollapseReversalAndPortraitFallback() {
        val fixture = advanceFixture()
        val supplied = advanceArtistLibrary(3, 30)
        val group = advanceArtistGroups(supplied)[1]
        fixture.librarySongs.value = supplied
        composeRule.setContent { fixture.Content() }
        awaitAdvanceSnapshot(fixture)
        advanceControl("pocketAdvanceMini")
        val initial = awaitAdvanceSnapshot(fixture)
        openAdvanceArtists()
        advanceControl("pocketAdvanceDown")
        advanceControl("pocketAdvanceNext")
        repeat(14) { advanceControl("pocketAdvanceDown") }
        composeRule.onNodeWithTag("pocketAdvanceArtistSongs", useUnmergedTree = true).performScrollToIndex(10)
        val navigation = fixture.advanceNavigation
        val viewport = composeRule.runOnIdle {
            navigation.artistSongsListState.firstVisibleItemIndex to navigation.artistSongsListState.firstVisibleItemScrollOffset
        }
        val browsing = awaitAdvanceSnapshot(fixture)
        assertSame(initial.owner, browsing.owner)
        assertEquals(initial.expanded, browsing.expanded); assertEquals(initial.mini, browsing.mini)
        composeRule.onNodeWithTag("pocketAdvanceSeek").assertDoesNotExist()
        for (cancelGesture in listOf(true, false)) {
            val header = composeRule.onNodeWithTag("pocketAdvanceHeader", useUnmergedTree = true).fetchSemanticsNode().boundsInRoot
            composeRule.onRoot().performTouchInput { down(header.center); moveBy(Offset(0f, 48f)) }
            composeRule.onNodeWithTag("pocketAdvanceArtistSongs", useUnmergedTree = true).assertDoesNotExist()
            composeRule.runOnIdle { assertTrue(fixture.morph.isDragging) }
            composeRule.onRoot().performTouchInput {
                if (cancelGesture) cancel() else { moveTo(header.center - Offset(0f, 24f)); up() }
            }
            composeRule.onNodeWithTag("pocketAdvanceArtistSongs", useUnmergedTree = true).assertExists()
            composeRule.runOnIdle {
                assertEquals(1f, fixture.morph.progress, 0f)
                assertEquals(group.songs[14].stableUiKey(), navigation.selectedArtistSongKey)
                assertEquals(viewport, navigation.artistSongsListState.firstVisibleItemIndex to navigation.artistSongsListState.firstVisibleItemScrollOffset)
            }
        }
        collapseAdvanceThroughHeader()
        composeRule.runOnIdle {
            assertTrue(fixture.morph.isCollapsedAndIdle)
            assertEquals(PocketAdvanceLcdMode.NowPlaying, navigation.lcdMode)
        }
        advanceControl("pocketAdvanceMini")
        composeRule.onNodeWithTag("pocketAdvanceArtistSongs", useUnmergedTree = true).assertDoesNotExist()
        advanceControl("pocketAdvanceStart")
        composeRule.runOnIdle {
            assertEquals(PocketAdvanceBrowserPage.ArtistSongs(group.key), navigation.browserPage)
            assertEquals(viewport, navigation.artistSongsListState.firstVisibleItemIndex to navigation.artistSongsListState.firstVisibleItemScrollOffset)
            fixture.viewport.value = DpSize(720.dp, 1180.dp)
        }
        composeRule.runOnIdle {
            assertEquals(PlayerPresentationIdentity.Existing(PlayerTheme.CLASSIC_WHEEL), fixture.resolvedIdentity)
            assertEquals(PocketAdvanceLcdMode.NowPlaying, navigation.lcdMode)
            fixture.viewport.value = DpSize(1200.dp, 720.dp)
        }
        awaitAdvanceSnapshot(fixture)
        advanceControl("pocketAdvanceStart")
        composeRule.onNodeWithTag("pocketAdvanceArtistSongs", useUnmergedTree = true).assertExists()
        composeRule.runOnIdle {
            assertEquals(group.songs[14].stableUiKey(), navigation.selectedArtistSongKey)
            assertEquals(viewport, navigation.artistSongsListState.firstVisibleItemIndex to navigation.artistSongsListState.firstVisibleItemScrollOffset)
            assertFalse(fixture.lyrics.lyricsComposed)
            assertTrue(fixture.songSelections.isEmpty()); assertTrue(fixture.calls.isEmpty()); assertTrue(fixture.seeks.isEmpty())
        }
    }

    @Test
    fun pocketAdvanceArtistHoldsStopWhenAnotherRepeatablePageTakesOwnership() {
        val fixture = advanceFixture()
        val supplied = advanceArtistLibrary(30, 30)
        val groups = advanceArtistGroups(supplied)
        fixture.librarySongs.value = supplied
        composeRule.setContent { fixture.Content() }
        awaitAdvanceSnapshot(fixture)
        advanceControl("pocketAdvanceMini")
        openAdvanceArtists()
        composeRule.mainClock.autoAdvance = false
        try {
            beginAdvanceHold("pocketAdvanceDown")
            composeRule.runOnIdle { assertEquals(groups[1].key, fixture.advanceNavigation.selectedArtistKey) }
            composeRule.mainClock.advanceTimeBy(400)
            val group = groups[2]
            composeRule.runOnIdle {
                assertEquals(group.key, fixture.advanceNavigation.selectedArtistKey)
                fixture.advanceNavigation.openArtist(group.key, 2)
            }
            composeRule.mainClock.advanceTimeBy(1_000)
            composeRule.runOnIdle {
                assertEquals(PocketAdvanceBrowserPage.ArtistSongs(group.key), fixture.advanceNavigation.browserPage)
                assertEquals(group.songs.first().stableUiKey(), fixture.advanceNavigation.selectedArtistSongKey)
            }
            composeRule.onRoot().performTouchInput { up() }
            composeRule.mainClock.advanceTimeByFrame()
            beginAdvanceHold("pocketAdvanceDown")
            composeRule.mainClock.advanceTimeBy(400)
            composeRule.runOnIdle {
                assertEquals(group.songs[2].stableUiKey(), fixture.advanceNavigation.selectedArtistSongKey)
                fixture.advanceNavigation.back()
            }
            composeRule.mainClock.advanceTimeBy(1_000)
            composeRule.runOnIdle {
                assertEquals(PocketAdvanceBrowserPage.Artists, fixture.advanceNavigation.browserPage)
                assertEquals(group.key, fixture.advanceNavigation.selectedArtistKey)
                assertEquals(group.songs[2].stableUiKey(), fixture.advanceNavigation.selectedArtistSongKey)
                assertFalse(fixture.lyrics.lyricsComposed); assertFalse(fixture.morph.isDragging)
                assertTrue(fixture.songSelections.isEmpty()); assertTrue(fixture.calls.isEmpty()); assertTrue(fixture.seeks.isEmpty())
            }
            composeRule.onRoot().performTouchInput { up() }
            composeRule.mainClock.advanceTimeByFrame()
            composeRule.runOnIdle {
                assertEquals(group.key, fixture.advanceNavigation.selectedArtistKey)
                assertEquals(group.songs[2].stableUiKey(), fixture.advanceNavigation.selectedArtistSongKey)
            }
        } finally {
            composeRule.mainClock.autoAdvance = true
        }
    }

    @Test
    fun pocketAdvanceSongsAAndRightDispatchExactlyOnceWithTheSuppliedLibraryOrder() {
        val fixture = advanceFixture()
        val supplied = listOf(fixture.songs[2], fixture.songs[0], fixture.songs[1])
        fixture.librarySongs.value = supplied
        composeRule.setContent { fixture.Content() }
        awaitAdvanceSnapshot(fixture)
        advanceControl("pocketAdvanceMini")
        advanceControl("pocketAdvanceBack")
        advanceControl("pocketAdvanceDown")
        advanceControl("pocketAdvanceNext")
        composeRule.onNodeWithTag(advanceSongTag(supplied.first()), useUnmergedTree = true).assertIsSelected()
        advanceControl("pocketAdvanceDown")
        composeRule.onNodeWithTag(advanceSongTag(supplied[1]), useUnmergedTree = true).assertIsSelected()
        advanceControl("pocketAdvancePlay")
        composeRule.runOnIdle {
            assertEquals(listOf(supplied[1] to supplied), fixture.songSelections)
            assertEquals(PocketAdvanceLcdMode.NowPlaying, fixture.advanceNavigation.lcdMode)
        }
        advanceControl("pocketAdvanceStart")
        composeRule.onNodeWithTag(advanceSongTag(supplied[1]), useUnmergedTree = true).assertIsSelected()
        advanceControl("pocketAdvanceNext")
        composeRule.runOnIdle { assertEquals(listOf(supplied[1] to supplied, supplied[1] to supplied), fixture.songSelections) }
        advanceControl("pocketAdvanceStart")
        advanceControl("pocketAdvancePrevious")
        composeRule.onNodeWithTag("pocketAdvanceRootSongs").assertIsSelected()
        composeRule.runOnIdle {
            assertEquals(PocketAdvanceBrowserPage.Root, fixture.advanceNavigation.browserPage)
            assertTrue(fixture.calls.isEmpty()); assertTrue(fixture.seeks.isEmpty())
        }
    }

    @Test
    fun pocketAdvanceLongSongsTouchScrollAndSpecificRowTapRestoreTheExactViewport() {
        val fixture = advanceFixture()
        val supplied = advanceLibrarySongs(80)
        fixture.librarySongs.value = supplied
        composeRule.setContent { fixture.Content() }
        awaitAdvanceSnapshot(fixture)
        advanceControl("pocketAdvanceMini")
        openAdvanceSongs()
        val navigation = fixture.advanceNavigation
        val listState = navigation.songsListState
        composeRule.onNodeWithTag("pocketAdvanceSongs", useUnmergedTree = true).performScrollToIndex(30)
        val beforeGesture = composeRule.runOnIdle { listState.firstVisibleItemIndex to listState.firstVisibleItemScrollOffset }
        composeRule.onNodeWithTag("pocketAdvanceSongs", useUnmergedTree = true).performTouchInput {
            down(Offset(centerX, height * .8f)); moveTo(Offset(centerX, height * .25f)); up()
        }
        composeRule.runOnIdle {
            assertTrue("A real vertical gesture must scroll the song list",
                beforeGesture != (listState.firstVisibleItemIndex to listState.firstVisibleItemScrollOffset))
            assertEquals(supplied.first().stableUiKey(), navigation.selectedSongKey)
            assertFalse(fixture.lyrics.lyricsComposed)
            assertFalse(fixture.morph.isDragging)
            assertEquals(1f, fixture.morph.progress, 0f)
            assertTrue(fixture.songSelections.isEmpty())
        }
        composeRule.onNodeWithTag("pocketAdvanceSongs", useUnmergedTree = true).performScrollToIndex(45)
        val viewport = composeRule.runOnIdle { listState.firstVisibleItemIndex to listState.firstVisibleItemScrollOffset }
        composeRule.onNodeWithTag(advanceSongTag(supplied[46]), useUnmergedTree = true).performTouchInput { click() }
        composeRule.runOnIdle {
            assertEquals(listOf(supplied[46] to supplied), fixture.songSelections)
            assertEquals(PocketAdvanceLcdMode.NowPlaying, navigation.lcdMode)
            assertEquals(supplied[46].stableUiKey(), navigation.selectedSongKey)
        }
        advanceControl("pocketAdvanceStart")
        composeRule.onNodeWithTag(advanceSongTag(supplied[46]), useUnmergedTree = true).assertIsSelected()
        composeRule.runOnIdle {
            assertSame(listState, navigation.songsListState)
            assertEquals(viewport, listState.firstVisibleItemIndex to listState.firstVisibleItemScrollOffset)
        }
        advanceControl("pocketAdvanceBack")
        composeRule.onNodeWithTag("pocketAdvanceRootSongs").assertIsSelected()
        advanceControl("pocketAdvanceNext")
        composeRule.onNodeWithTag(advanceSongTag(supplied[46]), useUnmergedTree = true).assertIsSelected()
        composeRule.runOnIdle {
            assertEquals(viewport, listState.firstVisibleItemIndex to listState.firstVisibleItemScrollOffset)
            assertTrue(fixture.calls.isEmpty()); assertTrue(fixture.seeks.isEmpty())
            assertEquals(1, fixture.songSelections.size)
        }
    }

    @Test
    fun pocketAdvanceSongsReconcilesCurrentIdentityAndDefersDeletionDuringTransientEmptyData() {
        val fixture = advanceFixture()
        composeRule.setContent { fixture.Content() }
        awaitAdvanceSnapshot(fixture)
        advanceControl("pocketAdvanceMini")
        openAdvanceSongs()
        advanceControl("pocketAdvanceDown")
        val selected = fixture.songs[1]
        val reordered = listOf(fixture.songs[2], fixture.songs[0], selected)
        composeRule.runOnIdle { fixture.librarySongs.value = reordered }
        composeRule.onNodeWithTag(advanceSongTag(selected), useUnmergedTree = true).assertIsSelected()
        advanceControl("pocketAdvanceNext")
        composeRule.runOnIdle { assertEquals(listOf(selected to reordered), fixture.songSelections) }
        advanceControl("pocketAdvanceStart")
        val remaining = reordered.filterNot { it.stableUiKey() == selected.stableUiKey() }
        composeRule.runOnIdle { fixture.librarySongs.value = remaining }
        val neighbor = remaining.last()
        composeRule.onNodeWithTag(advanceSongTag(neighbor), useUnmergedTree = true).assertIsSelected()
        advanceControl("pocketAdvancePlay")
        composeRule.runOnIdle { assertEquals(listOf(selected to reordered, neighbor to remaining), fixture.songSelections) }
        advanceControl("pocketAdvanceStart")
        composeRule.runOnIdle {
            fixture.libraryReady.value = false
            fixture.librarySongs.value = emptyList()
        }
        composeRule.onNodeWithTag("pocketAdvancePlay").assertIsNotEnabled()
        composeRule.onNodeWithTag("pocketAdvanceNext").assertIsNotEnabled()
        composeRule.runOnIdle {
            assertEquals(PocketAdvanceBrowserPage.Songs, fixture.advanceNavigation.browserPage)
            assertEquals(neighbor.stableUiKey(), fixture.advanceNavigation.selectedSongKey)
            assertEquals(2, fixture.songSelections.size)
        }
        val refreshed = remaining.reversed().map { if (it.stableUiKey() == neighbor.stableUiKey()) it.copy(title = "Updated title") else it }
        composeRule.runOnIdle { fixture.librarySongs.value = refreshed; fixture.libraryReady.value = true }
        composeRule.onNodeWithTag(advanceSongTag(neighbor), useUnmergedTree = true).assertIsSelected()
        advanceControl("pocketAdvanceNext")
        composeRule.runOnIdle {
            assertEquals(refreshed.first { it.stableUiKey() == neighbor.stableUiKey() } to refreshed, fixture.songSelections.last())
            assertEquals(3, fixture.songSelections.size)
        }
        advanceControl("pocketAdvanceStart")
        composeRule.runOnIdle { fixture.librarySongs.value = emptyList() }
        composeRule.onNodeWithTag("pocketAdvanceSongsEmpty", useUnmergedTree = true).assertExists()
        composeRule.onNodeWithTag("pocketAdvancePlay").assertIsNotEnabled()
        composeRule.onNodeWithTag("pocketAdvanceNext").assertIsNotEnabled()
        composeRule.runOnIdle {
            assertEquals(null, fixture.advanceNavigation.selectedSongKey)
            assertEquals(3, fixture.songSelections.size)
            assertTrue(fixture.calls.isEmpty()); assertTrue(fixture.seeks.isEmpty())
        }
    }

    @Test
    fun pocketAdvanceSongsCollapseCancellationAndReversalRetainViewportAndMorphAnchors() {
        val fixture = advanceFixture()
        val supplied = advanceLibrarySongs(60)
        fixture.librarySongs.value = supplied
        composeRule.setContent { fixture.Content() }
        awaitAdvanceSnapshot(fixture)
        advanceControl("pocketAdvanceMini")
        val initial = awaitAdvanceSnapshot(fixture)
        openAdvanceSongs()
        repeat(14) { advanceControl("pocketAdvanceDown") }
        composeRule.onNodeWithTag(advanceSongTag(supplied[14]), useUnmergedTree = true).assertIsSelected()
        val browsing = awaitAdvanceSnapshot(fixture)
        assertSame(initial.owner, browsing.owner)
        assertEquals(initial.expanded, browsing.expanded)
        val navigation = fixture.advanceNavigation
        val viewport = composeRule.runOnIdle {
            navigation.songsListState.firstVisibleItemIndex to navigation.songsListState.firstVisibleItemScrollOffset
        }
        for (cancelGesture in listOf(true, false)) {
            val header = composeRule.onNodeWithTag("pocketAdvanceHeader", useUnmergedTree = true).fetchSemanticsNode().boundsInRoot
            composeRule.onRoot().performTouchInput { down(header.center); moveBy(Offset(0f, 48f)) }
            composeRule.onNodeWithTag("pocketAdvanceSongs", useUnmergedTree = true).assertDoesNotExist()
            composeRule.runOnIdle { assertTrue(fixture.morph.isDragging) }
            composeRule.onRoot().performTouchInput {
                if (cancelGesture) cancel() else { moveTo(header.center - Offset(0f, 24f)); up() }
            }
            composeRule.onNodeWithTag(advanceSongTag(supplied[14]), useUnmergedTree = true).assertIsSelected()
            composeRule.runOnIdle {
                assertEquals(1f, fixture.morph.progress, 0f)
                assertFalse(fixture.morph.isDragging)
                assertFalse(fixture.morph.isAnimating)
                assertEquals(viewport, navigation.songsListState.firstVisibleItemIndex to navigation.songsListState.firstVisibleItemScrollOffset)
            }
        }
        val header = composeRule.onNodeWithTag("pocketAdvanceHeader", useUnmergedTree = true).fetchSemanticsNode().boundsInRoot
        composeRule.onRoot().performTouchInput { down(header.center); moveBy(Offset(0f, 48f)) }
        composeRule.onNodeWithTag("pocketAdvanceSongs", useUnmergedTree = true).assertDoesNotExist()
        composeRule.onRoot().performTouchInput { moveBy(Offset(0f, 72f)); up() }
        composeRule.runOnIdle {
            assertTrue(fixture.morph.isCollapsedAndIdle)
            assertEquals(PocketAdvanceLcdMode.NowPlaying, navigation.lcdMode)
            assertEquals(PocketAdvanceBrowserPage.Songs, navigation.browserPage)
        }
        advanceControl("pocketAdvanceMini")
        composeRule.onNodeWithTag("pocketAdvanceSongs", useUnmergedTree = true).assertDoesNotExist()
        val reopened = awaitAdvanceSnapshot(fixture)
        assertSame(initial.owner, reopened.owner)
        assertEquals(initial.expanded, reopened.expanded)
        advanceControl("pocketAdvanceStart")
        composeRule.onNodeWithTag(advanceSongTag(supplied[14]), useUnmergedTree = true).assertIsSelected()
        composeRule.runOnIdle {
            assertEquals(viewport, navigation.songsListState.firstVisibleItemIndex to navigation.songsListState.firstVisibleItemScrollOffset)
            assertTrue(fixture.songSelections.isEmpty())
            assertTrue(fixture.calls.isEmpty()); assertTrue(fixture.seeks.isEmpty())
        }
    }

    @Test
    fun pocketAdvanceSongsSavedLocationAndViewportSurviveExternalTrackChangeAndRecreation() {
        val fixture = advanceFixture()
        val supplied = advanceLibrarySongs(40)
        fixture.librarySongs.value = supplied
        val restoration = StateRestorationTester(composeRule)
        restoration.setContent { fixture.Content() }
        awaitAdvanceSnapshot(fixture)
        advanceControl("pocketAdvanceMini")
        openAdvanceSongs()
        repeat(12) { advanceControl("pocketAdvanceDown") }
        composeRule.onNodeWithTag("pocketAdvanceSongs", useUnmergedTree = true).performScrollToIndex(10)
        val navigation = fixture.advanceNavigation
        val viewport = composeRule.runOnIdle {
            fixture.current.value = fixture.songs.first().copy(title = "External track change")
            navigation.songsListState.firstVisibleItemIndex to navigation.songsListState.firstVisibleItemScrollOffset
        }
        composeRule.runOnIdle {
            assertSame(navigation, fixture.advanceNavigation)
            assertEquals(PocketAdvanceLcdMode.MusicBrowser, navigation.lcdMode)
            assertEquals(supplied[12].stableUiKey(), navigation.selectedSongKey)
            assertEquals(viewport, navigation.songsListState.firstVisibleItemIndex to navigation.songsListState.firstVisibleItemScrollOffset)
        }
        restoration.emulateSavedInstanceStateRestore()
        awaitAdvanceSnapshot(fixture)
        composeRule.onNodeWithTag("pocketAdvanceSongs", useUnmergedTree = true).assertDoesNotExist()
        composeRule.runOnIdle {
            assertNotSame(navigation, fixture.advanceNavigation)
            assertEquals(PocketAdvanceLcdMode.NowPlaying, fixture.advanceNavigation.lcdMode)
            assertEquals(PocketAdvanceBrowserPage.Songs, fixture.advanceNavigation.browserPage)
            assertEquals(supplied[12].stableUiKey(), fixture.advanceNavigation.selectedSongKey)
        }
        advanceControl("pocketAdvanceStart")
        composeRule.onNodeWithTag(advanceSongTag(supplied[12]), useUnmergedTree = true).assertIsSelected()
        composeRule.runOnIdle {
            assertEquals(viewport, fixture.advanceNavigation.songsListState.firstVisibleItemIndex to fixture.advanceNavigation.songsListState.firstVisibleItemScrollOffset)
            assertTrue(fixture.songSelections.isEmpty())
            assertTrue(fixture.calls.isEmpty()); assertTrue(fixture.seeks.isEmpty())
        }
    }

    @Test
    fun pocketAdvanceSongsAuthoritativeEmptyCannotRestoreAnOldDetachedViewportKey() {
        val fixture = advanceFixture()
        val supplied = advanceLibrarySongs(80)
        fixture.librarySongs.value = supplied
        val restoration = StateRestorationTester(composeRule)
        restoration.setContent { fixture.Content() }
        awaitAdvanceSnapshot(fixture)
        advanceControl("pocketAdvanceMini")
        openAdvanceSongs()
        composeRule.onNodeWithTag("pocketAdvanceSongs", useUnmergedTree = true).performScrollToIndex(30)
        composeRule.runOnIdle {
            assertEquals(30, fixture.advanceNavigation.songsListState.firstVisibleItemIndex)
            fixture.librarySongs.value = emptyList()
        }
        composeRule.onNodeWithTag("pocketAdvanceSongsEmpty", useUnmergedTree = true).assertExists()
        composeRule.runOnIdle { assertEquals(null, fixture.advanceNavigation.selectedSongKey) }
        restoration.emulateSavedInstanceStateRestore()
        awaitAdvanceSnapshot(fixture)
        composeRule.runOnIdle {
            assertEquals(PocketAdvanceLcdMode.NowPlaying, fixture.advanceNavigation.lcdMode)
            fixture.librarySongs.value = supplied
        }
        advanceControl("pocketAdvanceStart")
        composeRule.onNodeWithTag(advanceSongTag(supplied.first()), useUnmergedTree = true).assertIsSelected()
        composeRule.runOnIdle {
            assertEquals(0, fixture.advanceNavigation.songsListState.firstVisibleItemIndex)
            assertEquals(0, fixture.advanceNavigation.songsListState.firstVisibleItemScrollOffset)
            assertEquals(supplied.first().stableUiKey(), fixture.advanceNavigation.selectedSongKey)
            assertTrue(fixture.songSelections.isEmpty())
            assertTrue(fixture.calls.isEmpty()); assertTrue(fixture.seeks.isEmpty())
        }
    }

    @Test
    fun pocketAdvanceSongsPointerTapMovesOnceAndHoldRepeatsOnlyAfterItsDelay() {
        val fixture = advanceFixture()
        val supplied = advanceLibrarySongs(40)
        fixture.librarySongs.value = supplied
        composeRule.setContent { fixture.Content() }
        awaitAdvanceSnapshot(fixture)
        advanceControl("pocketAdvanceMini")
        openAdvanceSongs()
        advanceControl("pocketAdvanceDown")
        assertAdvanceSongIndex(fixture, supplied, 1)
        composeRule.mainClock.autoAdvance = false
        try {
            beginAdvanceHold("pocketAdvanceDown")
            assertAdvanceSongIndex(fixture, supplied, 2)
            composeRule.mainClock.advanceTimeBy(320)
            assertAdvanceSongIndex(fixture, supplied, 2)
            composeRule.mainClock.advanceTimeBy(80)
            assertAdvanceSongIndex(fixture, supplied, 3)
            composeRule.mainClock.advanceTimeBy(112)
            assertAdvanceSongIndex(fixture, supplied, 4)
            composeRule.mainClock.advanceTimeBy(112)
            assertAdvanceSongIndex(fixture, supplied, 5)
            composeRule.onRoot().performTouchInput { up() }
            composeRule.mainClock.advanceTimeBy(600)
            // Release must neither repeat nor produce clickable's second activation.
            assertAdvanceSongIndex(fixture, supplied, 5)
        } finally {
            composeRule.mainClock.autoAdvance = true
        }
    }

    @Test
    fun pocketAdvanceSongsHoldStopsOnReleaseCancellationAndPermanentPointerExit() {
        val fixture = advanceFixture()
        val supplied = advanceLibrarySongs(40)
        fixture.librarySongs.value = supplied
        composeRule.setContent { fixture.Content() }
        awaitAdvanceSnapshot(fixture)
        advanceControl("pocketAdvanceMini")
        openAdvanceSongs()
        composeRule.mainClock.autoAdvance = false
        try {
            for (ending in listOf("release", "cancel", "exit")) {
                composeRule.runOnIdle { fixture.advanceNavigation.selectSong(supplied.first().stableUiKey(), 0) }
                val target = beginAdvanceHold("pocketAdvanceDown")
                composeRule.mainClock.advanceTimeBy(400)
                assertAdvanceSongIndex(fixture, supplied, 2)
                composeRule.onRoot().performTouchInput {
                    when (ending) {
                        "release" -> up()
                        "cancel" -> cancel()
                        else -> moveTo(Offset(target.right + target.width, target.center.y))
                    }
                }
                composeRule.mainClock.advanceTimeBy(600)
                assertAdvanceSongIndex(fixture, supplied, 2)
                if (ending == "exit") {
                    composeRule.onRoot().performTouchInput { moveTo(target.center) }
                    composeRule.mainClock.advanceTimeBy(600)
                    assertAdvanceSongIndex(fixture, supplied, 2)
                    composeRule.onRoot().performTouchInput { up() }
                    composeRule.mainClock.advanceTimeByFrame()
                    assertAdvanceSongIndex(fixture, supplied, 2)
                }
            }
        } finally {
            composeRule.mainClock.autoAdvance = true
        }
    }

    @Test
    fun pocketAdvanceSongsRepeatClampsAtBothEndsWhileSeparateTapsStillWrap() {
        val fixture = advanceFixture()
        val supplied = advanceLibrarySongs(5)
        fixture.librarySongs.value = supplied
        composeRule.setContent { fixture.Content() }
        awaitAdvanceSnapshot(fixture)
        advanceControl("pocketAdvanceMini")
        openAdvanceSongs()
        composeRule.mainClock.autoAdvance = false
        try {
            composeRule.runOnIdle { fixture.advanceNavigation.selectSong(supplied[3].stableUiKey(), 3) }
            beginAdvanceHold("pocketAdvanceDown")
            assertAdvanceSongIndex(fixture, supplied, 4)
            composeRule.mainClock.advanceTimeBy(2_000)
            assertAdvanceSongIndex(fixture, supplied, 4)
            composeRule.onRoot().performTouchInput { up() }
            composeRule.mainClock.advanceTimeByFrame()
            advanceControl("pocketAdvanceDown")
            composeRule.mainClock.advanceTimeByFrame()
            assertAdvanceSongIndex(fixture, supplied, 0)
            composeRule.runOnIdle { fixture.advanceNavigation.selectSong(supplied[1].stableUiKey(), 1) }
            beginAdvanceHold("pocketAdvanceUp")
            assertAdvanceSongIndex(fixture, supplied, 0)
            composeRule.mainClock.advanceTimeBy(2_000)
            assertAdvanceSongIndex(fixture, supplied, 0)
            composeRule.onRoot().performTouchInput { up() }
            composeRule.mainClock.advanceTimeByFrame()
            advanceControl("pocketAdvanceUp")
            composeRule.mainClock.advanceTimeByFrame()
            assertAdvanceSongIndex(fixture, supplied, 4)
        } finally {
            composeRule.mainClock.autoAdvance = true
        }
    }

    @Test
    fun pocketAdvanceSongsHeldDirectionStopsWhenPageModeOrCompositionChanges() {
        val fixture = advanceFixture()
        val supplied = advanceLibrarySongs(40)
        val composed = mutableStateOf(true)
        fixture.librarySongs.value = supplied
        composeRule.setContent {
            if (composed.value) fixture.Content() else Box(Modifier.fillMaxSize().testTag("disposed-player"))
        }
        awaitAdvanceSnapshot(fixture)
        advanceControl("pocketAdvanceMini")
        openAdvanceSongs()
        val navigation = fixture.advanceNavigation
        composeRule.mainClock.autoAdvance = false
        try {
            beginAdvanceHold("pocketAdvanceDown")
            composeRule.runOnIdle { navigation.back() }
            composeRule.mainClock.advanceTimeBy(1_000)
            composeRule.runOnIdle {
                assertEquals(PocketAdvanceBrowserPage.Root, navigation.browserPage)
                assertEquals(supplied[1].stableUiKey(), navigation.selectedSongKey)
            }
            composeRule.onRoot().performTouchInput { up() }
            composeRule.runOnIdle { navigation.confirmSelection() }
            composeRule.mainClock.advanceTimeByFrame()
            beginAdvanceHold("pocketAdvanceDown")
            composeRule.runOnIdle { navigation.showNowPlaying() }
            composeRule.mainClock.advanceTimeBy(1_000)
            composeRule.runOnIdle {
                assertEquals(PocketAdvanceLcdMode.NowPlaying, navigation.lcdMode)
                assertEquals(supplied[2].stableUiKey(), navigation.selectedSongKey)
            }
            composeRule.onRoot().performTouchInput { up() }
            composeRule.runOnIdle { navigation.openBrowser() }
            composeRule.mainClock.advanceTimeByFrame()
            beginAdvanceHold("pocketAdvanceDown")
            composeRule.runOnIdle { composed.value = false }
            composeRule.mainClock.advanceTimeBy(1_000)
            composeRule.onNodeWithTag("disposed-player").assertExists()
            composeRule.runOnIdle {
                assertEquals(supplied[3].stableUiKey(), navigation.selectedSongKey)
                assertTrue(fixture.songSelections.isEmpty())
                assertTrue(fixture.calls.isEmpty()); assertTrue(fixture.seeks.isEmpty())
            }
            composeRule.onRoot().performTouchInput { up() }
        } finally {
            composeRule.mainClock.autoAdvance = true
        }
    }

    @Test
    fun pocketAdvanceRootAndNowPlayingDirectionHoldsRemainSingleOrdinaryClicks() {
        val fixture = advanceFixture()
        fixture.librarySongs.value = advanceLibrarySongs(20)
        composeRule.setContent { fixture.Content() }
        awaitAdvanceSnapshot(fixture)
        advanceControl("pocketAdvanceMini")
        advanceControl("pocketAdvanceStart")
        composeRule.mainClock.autoAdvance = false
        try {
            beginAdvanceHold("pocketAdvanceDown")
            composeRule.mainClock.advanceTimeBy(1_000)
            composeRule.runOnIdle {
                assertEquals(PocketAdvanceRootEntry.NowPlaying, fixture.advanceNavigation.selectedRootEntry)
            }
            composeRule.onRoot().performTouchInput { up() }
            composeRule.mainClock.advanceTimeByFrame()
            composeRule.runOnIdle { assertEquals(PocketAdvanceRootEntry.Songs, fixture.advanceNavigation.selectedRootEntry) }
            composeRule.runOnIdle { fixture.advanceNavigation.showNowPlaying() }
            composeRule.mainClock.advanceTimeByFrame()
            for (tag in listOf("pocketAdvanceUp", "pocketAdvanceDown")) {
                val before = composeRule.runOnIdle { fixture.calls.toList() }
                beginAdvanceHold(tag)
                composeRule.mainClock.advanceTimeBy(1_000)
                composeRule.runOnIdle { assertEquals(before, fixture.calls) }
                composeRule.onRoot().performTouchInput { up() }
                composeRule.mainClock.advanceTimeByFrame()
            }
            composeRule.runOnIdle {
                assertEquals(listOf("shuffle", "repeat"), fixture.calls)
                assertTrue(fixture.songSelections.isEmpty()); assertTrue(fixture.seeks.isEmpty())
            }
        } finally {
            composeRule.mainClock.autoAdvance = true
        }
    }

    @Test
    fun pocketAdvanceSongsHeldConfirmAndBackControlsNeverRepeat() {
        val fixture = advanceFixture()
        val supplied = advanceLibrarySongs(20)
        fixture.librarySongs.value = supplied
        composeRule.setContent { fixture.Content() }
        awaitAdvanceSnapshot(fixture)
        advanceControl("pocketAdvanceMini")
        openAdvanceSongs()
        composeRule.mainClock.autoAdvance = false
        try {
            for (tag in listOf("pocketAdvancePlay", "pocketAdvanceNext", "pocketAdvancePrevious", "pocketAdvanceBack", "pocketAdvanceStart")) {
                val before = composeRule.runOnIdle { fixture.songSelections.size }
                beginAdvanceHold(tag)
                composeRule.mainClock.advanceTimeBy(1_000)
                composeRule.runOnIdle {
                    assertEquals(PocketAdvanceLcdMode.MusicBrowser, fixture.advanceNavigation.lcdMode)
                    assertEquals(PocketAdvanceBrowserPage.Songs, fixture.advanceNavigation.browserPage)
                    assertEquals(before, fixture.songSelections.size)
                    assertEquals(supplied.first().stableUiKey(), fixture.advanceNavigation.selectedSongKey)
                }
                composeRule.onRoot().performTouchInput { up() }
                composeRule.mainClock.advanceTimeByFrame()
                composeRule.runOnIdle {
                    assertEquals(before + if (tag == "pocketAdvancePlay" || tag == "pocketAdvanceNext") 1 else 0,
                        fixture.songSelections.size)
                    if (fixture.advanceNavigation.lcdMode == PocketAdvanceLcdMode.NowPlaying) fixture.advanceNavigation.openBrowser()
                    if (fixture.advanceNavigation.browserPage == PocketAdvanceBrowserPage.Root) fixture.advanceNavigation.confirmSelection()
                }
                composeRule.mainClock.advanceTimeByFrame()
            }
            composeRule.runOnIdle {
                assertEquals(listOf(supplied.first() to supplied, supplied.first() to supplied), fixture.songSelections)
                assertTrue(fixture.calls.isEmpty()); assertTrue(fixture.seeks.isEmpty())
            }
        } finally {
            composeRule.mainClock.autoAdvance = true
        }
    }

    @Test
    fun pocketAdvanceSongsConcurrentDirectionsCannotStartIndependentRepeatLoops() {
        val fixture = advanceFixture()
        val supplied = advanceLibrarySongs(40)
        fixture.librarySongs.value = supplied
        composeRule.setContent { fixture.Content() }
        awaitAdvanceSnapshot(fixture)
        advanceControl("pocketAdvanceMini")
        openAdvanceSongs()
        composeRule.mainClock.autoAdvance = false
        try {
            beginAdvanceHold("pocketAdvanceDown")
            assertAdvanceSongIndex(fixture, supplied, 1)
            val upTarget = composeRule.onNodeWithTag("pocketAdvanceUp", useUnmergedTree = true).fetchSemanticsNode().boundsInRoot
            composeRule.onRoot().performTouchInput { down(pointerId = 1, position = upTarget.center) }
            composeRule.mainClock.advanceTimeByFrame()
            assertAdvanceSongIndex(fixture, supplied, 1)
            composeRule.mainClock.advanceTimeBy(600)
            assertAdvanceSongIndex(fixture, supplied, 1)
            // The second pointer must not inherit ownership when the original owner is lifted.
            composeRule.onRoot().performTouchInput { up(pointerId = 0) }
            composeRule.mainClock.advanceTimeBy(1_000)
            assertAdvanceSongIndex(fixture, supplied, 1)
            composeRule.onRoot().performTouchInput { up(pointerId = 1) }
            composeRule.mainClock.advanceTimeByFrame()
            beginAdvanceHold("pocketAdvanceDown")
            composeRule.mainClock.advanceTimeBy(400)
            assertAdvanceSongIndex(fixture, supplied, 3)
            composeRule.onRoot().performTouchInput { up() }
        } finally {
            composeRule.mainClock.autoAdvance = true
        }
    }

    @Test
    fun pocketAdvanceSongsOverlayFenceCancelsAHoldUntilAFreshPointerDown() {
        val fixture = advanceFixture()
        val supplied = advanceLibrarySongs(40)
        fixture.librarySongs.value = supplied
        composeRule.setContent { fixture.Content() }
        awaitAdvanceSnapshot(fixture)
        advanceControl("pocketAdvanceMini")
        openAdvanceSongs()
        composeRule.mainClock.autoAdvance = false
        try {
            beginAdvanceHold("pocketAdvanceDown")
            assertAdvanceSongIndex(fixture, supplied, 1)
            composeRule.runOnIdle { fixture.queueVisible.value = true }
            composeRule.mainClock.advanceTimeBy(1_000)
            assertAdvanceSongIndex(fixture, supplied, 1)
            composeRule.runOnIdle { fixture.queueVisible.value = false }
            composeRule.mainClock.advanceTimeBy(1_000)
            assertAdvanceSongIndex(fixture, supplied, 1)
            composeRule.onRoot().performTouchInput { up() }
            composeRule.mainClock.advanceTimeByFrame()
            assertAdvanceSongIndex(fixture, supplied, 1)
            beginAdvanceHold("pocketAdvanceDown")
            composeRule.mainClock.advanceTimeBy(400)
            assertAdvanceSongIndex(fixture, supplied, 3)
            composeRule.onRoot().performTouchInput { up() }
        } finally {
            composeRule.mainClock.autoAdvance = true
        }
    }

    @Test
    fun pocketAdvanceSongsHeldDirectionYieldsToHeaderReversalAndCompleteCollapse() {
        val fixture = advanceFixture()
        val supplied = advanceLibrarySongs(40)
        fixture.librarySongs.value = supplied
        composeRule.setContent { fixture.Content() }
        awaitAdvanceSnapshot(fixture)
        advanceControl("pocketAdvanceMini")
        val initial = awaitAdvanceSnapshot(fixture)
        openAdvanceSongs()
        composeRule.mainClock.autoAdvance = false
        try {
            beginAdvanceHold("pocketAdvanceDown")
            val header = composeRule.onNodeWithTag("pocketAdvanceHeader", useUnmergedTree = true).fetchSemanticsNode().boundsInRoot
            composeRule.onRoot().performTouchInput {
                down(pointerId = 1, position = header.center)
                moveTo(pointerId = 1, position = header.center + Offset(0f, 48f))
            }
            composeRule.mainClock.advanceTimeByFrame()
            composeRule.runOnIdle { assertTrue(fixture.morph.isDragging) }
            composeRule.onNodeWithTag("pocketAdvanceSongs", useUnmergedTree = true).assertDoesNotExist()
            composeRule.mainClock.advanceTimeBy(1_000)
            composeRule.runOnIdle { assertEquals(supplied[1].stableUiKey(), fixture.advanceNavigation.selectedSongKey) }
            composeRule.onRoot().performTouchInput {
                up(pointerId = 0)
                moveTo(pointerId = 1, position = header.center - Offset(0f, 24f))
                up(pointerId = 1)
            }
            composeRule.mainClock.advanceTimeBy(600)
            assertAdvanceSongIndex(fixture, supplied, 1)
            composeRule.runOnIdle { assertEquals(1f, fixture.morph.progress, 0f) }
            beginAdvanceHold("pocketAdvanceDown")
            collapseAdvanceThroughHeader()
            composeRule.mainClock.advanceTimeBy(1_000)
            composeRule.runOnIdle {
                assertTrue(fixture.morph.isCollapsedAndIdle)
                assertEquals(PocketAdvanceLcdMode.NowPlaying, fixture.advanceNavigation.lcdMode)
                assertEquals(supplied[2].stableUiKey(), fixture.advanceNavigation.selectedSongKey)
            }
            composeRule.onRoot().performTouchInput { up() }
        } finally {
            composeRule.mainClock.autoAdvance = true
        }
        advanceControl("pocketAdvanceMini")
        val reopened = awaitAdvanceSnapshot(fixture)
        assertSame(initial.owner, reopened.owner)
        assertEquals(initial.expanded, reopened.expanded)
        advanceControl("pocketAdvanceStart")
        assertAdvanceSongIndex(fixture, supplied, 2)
        composeRule.runOnIdle { assertFalse(fixture.lyrics.lyricsComposed) }
    }

    @Test
    fun pocketAdvanceSongsAdjacentEdgeNavigationRevealsOnlyTheMissingRowPixels() {
        val fixture = advanceFixture()
        val supplied = advanceLibrarySongs(80)
        fixture.librarySongs.value = supplied
        composeRule.setContent { fixture.Content() }
        awaitAdvanceSnapshot(fixture)
        advanceControl("pocketAdvanceMini")
        openAdvanceSongs()
        val navigation = fixture.advanceNavigation
        val listState = navigation.songsListState
        composeRule.onNodeWithTag("pocketAdvanceSongs", useUnmergedTree = true).performScrollToIndex(20)
        composeRule.runOnIdle { navigation.selectSong(supplied[20].stableUiKey(), 20) }
        val unchanged = composeRule.runOnIdle { listState.firstVisibleItemIndex to listState.firstVisibleItemScrollOffset }
        advanceControl("pocketAdvanceDown")
        composeRule.runOnIdle {
            assertEquals("A fully visible adjacent row must not move the viewport", unchanged,
                listState.firstVisibleItemIndex to listState.firstVisibleItemScrollOffset)
        }
        val bottom = composeRule.runOnIdle {
            val info = listState.layoutInfo
            info.visibleItemsInfo.last { it.offset >= info.viewportStartOffset && it.offset + it.size <= info.viewportEndOffset }.index
        }
        composeRule.runOnIdle { navigation.selectSong(supplied[bottom].stableUiKey(), bottom) }
        var selected = bottom
        for ((tag, step) in listOf("pocketAdvanceDown" to 1, "pocketAdvanceUp" to -1)) {
            if (step < 0) {
                selected = composeRule.runOnIdle {
                    val info = listState.layoutInfo
                    info.visibleItemsInfo.first { it.offset >= info.viewportStartOffset }.index
                }
                composeRule.runOnIdle { navigation.selectSong(supplied[selected].stableUiKey(), selected) }
            }
            repeat(4) {
                val before = composeRule.runOnIdle {
                    val info = listState.layoutInfo
                    val stride = info.visibleItemsInfo.first().size + info.mainAxisItemSpacing
                    val nextIndex = selected + step
                    val anchor = info.visibleItemsInfo.firstOrNull { it.index == nextIndex }
                        ?: if (step > 0) info.visibleItemsInfo.last() else info.visibleItemsInfo.first()
                    val start = anchor.offset + (nextIndex - anchor.index) * stride
                    val required = when {
                        start < info.viewportStartOffset -> start - info.viewportStartOffset
                        start + anchor.size > info.viewportEndOffset -> start + anchor.size - info.viewportEndOffset
                        else -> 0
                    }
                    Triple(listState.firstVisibleItemIndex * stride + listState.firstVisibleItemScrollOffset, stride, required)
                }
                advanceControl(tag)
                selected += step
                composeRule.onNodeWithTag(advanceSongTag(supplied[selected]), useUnmergedTree = true).assertIsSelected().assertIsDisplayed()
                composeRule.runOnIdle {
                    val info = listState.layoutInfo
                    val after = listState.firstVisibleItemIndex * before.second + listState.firstVisibleItemScrollOffset
                    val displacement = after - before.first
                    assertEquals("Reveal only the row pixels outside the viewport", before.third.toFloat(), displacement.toFloat(), 1f)
                    assertTrue("An adjacent edge reveal must move in the selection direction: $displacement", displacement * step > 0)
                    assertTrue("An adjacent move must never jump a page: $displacement, stride=" + before.second,
                        displacement in (-before.second - 1)..(before.second + 1))
                    val row = info.visibleItemsInfo.single { it.index == selected }
                    assertTrue("The entire selected row must be visible", row.offset >= info.viewportStartOffset &&
                        row.offset + row.size <= info.viewportEndOffset)
                }
            }
        }
        composeRule.runOnIdle {
            assertFalse(fixture.lyrics.lyricsComposed); assertFalse(fixture.morph.isDragging)
            assertTrue(fixture.songSelections.isEmpty()); assertTrue(fixture.calls.isEmpty()); assertTrue(fixture.seeks.isEmpty())
        }
    }

    @Test
    fun pocketAdvanceCapturedMiniDragSurvivesHiddenSourceAndCancelRestoresCollapsed() {
        val fixture = advanceFixture()
        composeRule.setContent { fixture.Content() }
        awaitAdvanceSnapshot(fixture)
        val source = composeRule.onNodeWithTag("pocketAdvanceMini").fetchSemanticsNode().boundsInRoot
        composeRule.onRoot().performTouchInput {
            down(source.center)
            moveTo(source.center - Offset(0f, 48f))
        }
        val before = composeRule.runOnIdle {
            assertTrue(fixture.morph.isDragging)
            assertTrue(fixture.morph.progress > 0f)
            fixture.morph.progress
        }
        // Separate event batches force recomposition/input ownership to change during capture.
        composeRule.onRoot().performTouchInput { moveBy(Offset(0f, -24f)) }
        composeRule.runOnIdle {
            assertTrue(fixture.morph.isDragging)
            assertTrue(fixture.morph.progress > before)
        }
        composeRule.onRoot().performTouchInput { cancel() }
        composeRule.runOnIdle {
            assertTrue(fixture.morph.isCollapsedAndIdle)
            assertTrue(fixture.calls.isEmpty())
            assertTrue(fixture.seeks.isEmpty())
        }
    }

    @Test
    fun pocketAdvanceRealDragExpandsAndCollapseCaptureSurvivesItsRevealWindow() {
        val fixture = advanceFixture()
        composeRule.setContent { fixture.Content() }
        awaitAdvanceSnapshot(fixture)
        val source = composeRule.onNodeWithTag("pocketAdvanceMini").fetchSemanticsNode().boundsInRoot
        composeRule.onRoot().performTouchInput {
            down(source.center)
            moveTo(source.center - Offset(0f, 48f))
        }
        composeRule.runOnIdle { assertTrue(fixture.morph.isDragging) }
        composeRule.onRoot().performTouchInput { moveBy(Offset(0f, -48f)); up() }
        composeRule.runOnIdle { assertEquals(1f, fixture.morph.progress, 0f) }

        val artwork = composeRule.onNodeWithTag("pocketAdvanceMorphArtwork", useUnmergedTree = true).fetchSemanticsNode().boundsInRoot
        composeRule.onRoot().performTouchInput {
            down(artwork.center)
            moveTo(artwork.center + Offset(0f, 48f))
        }
        composeRule.runOnIdle { assertTrue(fixture.morph.isDragging) }
        composeRule.onRoot().performTouchInput { moveBy(Offset(0f, 72f)) }
        composeRule.runOnIdle {
            assertTrue(fixture.morph.progress < 0.68f)
            assertTrue("The captured collapse must survive hiding its gesture reveal", fixture.morph.isDragging)
        }
        composeRule.onRoot().performTouchInput { up() }
        composeRule.runOnIdle {
            assertTrue(fixture.morph.isCollapsedAndIdle)
            assertTrue(fixture.calls.isEmpty())
            assertTrue(fixture.seeks.isEmpty())
        }
    }

    @Test
    fun pocketAdvanceResizeAndPortraitFallbackSettleOnePairAndResetLyrics() {
        val fixture = advanceFixture()
        composeRule.setContent { fixture.Content() }
        val source = awaitAdvanceSnapshot(fixture)
        val controller = fixture.morph
        val outgoingEndpoints = fixture.endpoints
        composeRule.runOnIdle {
            controller.beginDragWithRange(500f)
            controller.dragBy(-200f)
        }
        composeRule.runOnIdle {
            assertTrue(controller.isDragging)
            fixture.viewport.value = DpSize(1180.dp, 740.dp)
        }
        val resized = awaitAdvanceSnapshot(fixture)
        composeRule.runOnIdle {
            assertTrue(controller.isCollapsedAndIdle)
            assertSame(controller, fixture.morph)
            assertNotSame(outgoingEndpoints, fixture.endpoints)
            assertNotSame(source.owner, resized.owner)
            assertEquals(1L, fixture.presentationEpoch)
            controller.expand()
        }
        composeRule.runOnIdle { fixture.lyrics.openLyrics() }
        composeRule.runOnIdle {
            assertTrue(fixture.lyrics.lyricsComposed)
            fixture.viewport.value = DpSize(720.dp, 1180.dp)
        }
        composeRule.runOnIdle {
            assertEquals(PlayerPresentationIdentity.Existing(PlayerTheme.CLASSIC_WHEEL), fixture.resolvedIdentity)
            assertEquals(PlayerPresentation.Expanded, controller.settledPresentation)
            assertEquals(1f, controller.progress, 0f)
            assertFalse(controller.isDragging)
            assertEquals(0f, fixture.lyrics.progress, 0f)
            assertFalse(fixture.lyricsVisible.value)
            assertEquals(PlayerTheme.CLASSIC_WHEEL, fixture.theme.value)
            fixture.viewport.value = DpSize(1200.dp, 720.dp)
        }
        awaitAdvanceSnapshot(fixture)
        composeRule.runOnIdle {
            assertEquals(PlayerPresentationIdentity.PocketAdvance, fixture.resolvedIdentity)
            assertEquals(1f, controller.progress, 0f)
            fixture.tabletLandscapeTheme.value = TabletLandscapeTheme.NORMAL_PLAYER
        }
        composeRule.runOnIdle {
            assertEquals(PlayerPresentationIdentity.Existing(PlayerTheme.CLASSIC_WHEEL), fixture.resolvedIdentity)
            assertEquals(1f, controller.progress, 0f)
            assertEquals(PlayerTheme.CLASSIC_WHEEL, fixture.theme.value)
            assertTrue(fixture.calls.isEmpty())
            assertTrue(fixture.seeks.isEmpty())
        }
    }

    @Test
    fun productionLandscapeSelectionKeepsNormalThemeIndependentAcrossCollapsedAndExpandedFallbacks() {
        val fixture = advanceFixture().apply { tabletLandscapeTheme.value = TabletLandscapeTheme.NORMAL_PLAYER }
        composeRule.setContent { fixture.Content() }
        composeRule.runOnIdle {
            assertEquals(PlayerPresentationIdentity.Existing(PlayerTheme.CLASSIC_WHEEL), fixture.resolvedIdentity)
            assertTrue(fixture.morph.isCollapsedAndIdle)
            fixture.tabletLandscapeTheme.value = TabletLandscapeTheme.POCKET_ADVANCE
        }
        awaitAdvanceSnapshot(fixture)
        val controller = fixture.morph
        val song = fixture.current.value
        val playbackPosition = fixture.progress.value
        composeRule.runOnIdle { assertTrue(controller.isCollapsedAndIdle) }
        advanceControl("pocketAdvanceMini")
        val beforePrimaryChange = awaitAdvanceSnapshot(fixture)
        val epoch = fixture.presentationEpoch
        composeRule.runOnIdle { fixture.theme.value = PlayerTheme.POCKET_CASSETTE }
        val afterPrimaryChange = awaitAdvanceSnapshot(fixture)
        composeRule.runOnIdle {
            assertEquals(PlayerPresentationIdentity.PocketAdvance, fixture.resolvedIdentity)
            assertSame(beforePrimaryChange.owner, afterPrimaryChange.owner)
            assertEquals(epoch, fixture.presentationEpoch)
            fixture.viewport.value = DpSize(720.dp, 1180.dp)
        }
        composeRule.runOnIdle {
            assertEquals(PlayerPresentationIdentity.Existing(PlayerTheme.POCKET_CASSETTE), fixture.resolvedIdentity)
            assertEquals(TabletLandscapeTheme.POCKET_ADVANCE, fixture.tabletLandscapeTheme.value)
            assertSame(controller, fixture.morph)
            assertEquals(PlayerPresentation.Expanded, controller.settledPresentation)
            fixture.viewport.value = DpSize(1200.dp, 720.dp)
        }
        awaitAdvanceSnapshot(fixture)
        composeRule.runOnIdle { fixture.tabletLandscapeTheme.value = TabletLandscapeTheme.NORMAL_PLAYER }
        composeRule.runOnIdle {
            assertEquals(PlayerPresentationIdentity.Existing(PlayerTheme.POCKET_CASSETTE), fixture.resolvedIdentity)
            assertSame(controller, fixture.morph)
            assertEquals(1f, controller.progress, 0f)
            fixture.tabletLandscapeTheme.value = TabletLandscapeTheme.POCKET_ADVANCE
        }
        awaitAdvanceSnapshot(fixture)
        collapseAdvanceThroughHeader()
        composeRule.runOnIdle {
            assertTrue(controller.isCollapsedAndIdle)
            fixture.tabletLandscapeTheme.value = TabletLandscapeTheme.NORMAL_PLAYER
        }
        composeRule.runOnIdle {
            assertEquals(PlayerPresentationIdentity.Existing(PlayerTheme.POCKET_CASSETTE), fixture.resolvedIdentity)
            assertTrue(controller.isCollapsedAndIdle)
            fixture.tabletLandscapeTheme.value = TabletLandscapeTheme.POCKET_ADVANCE
        }
        awaitAdvanceSnapshot(fixture)
        composeRule.runOnIdle {
            assertTrue(controller.isCollapsedAndIdle)
            assertSame(controller, fixture.morph)
            assertEquals(PlayerTheme.POCKET_CASSETTE, fixture.theme.value)
            assertEquals(song, fixture.current.value)
            assertEquals(playbackPosition, fixture.progress.value)
            assertTrue(fixture.calls.isEmpty()); assertTrue(fixture.seeks.isEmpty()); assertTrue(fixture.songSelections.isEmpty())
        }
    }

    @Test
    fun loadedLandscapeSelectionStartsWithPortraitFallbackAndSurvivesActivityRestoration() {
        val loaded = decodeAppPreferences(mutablePreferencesOf(
            stringPreferencesKey("selected_player_theme") to PlayerTheme.POCKET_CASSETTE.id,
            stringPreferencesKey("tablet_landscape_theme") to TabletLandscapeTheme.POCKET_ADVANCE.id
        ))
        assertTrue(loaded.isLoaded)
        val fixture = advanceFixture().apply {
            theme.value = loaded.selectedPlayerTheme
            tabletLandscapeTheme.value = loaded.tabletLandscapeTheme
            viewport.value = DpSize(720.dp, 1180.dp)
        }
        val restoration = StateRestorationTester(composeRule)
        restoration.setContent { fixture.Content() }
        composeRule.onNodeWithTag("pocketAdvanceExpanded", useUnmergedTree = true).assertDoesNotExist()
        composeRule.runOnIdle {
            assertEquals(PlayerPresentationIdentity.Existing(PlayerTheme.POCKET_CASSETTE), fixture.resolvedIdentity)
            assertTrue(fixture.morph.isCollapsedAndIdle)
            fixture.morph.expand()
        }
        composeRule.runOnIdle { assertEquals(PlayerPresentation.Expanded, fixture.morph.settledPresentation) }
        val outgoing = fixture.morph
        restoration.emulateSavedInstanceStateRestore()
        composeRule.runOnIdle {
            assertNotSame(outgoing, fixture.morph)
            assertEquals(PlayerPresentationIdentity.Existing(PlayerTheme.POCKET_CASSETTE), fixture.resolvedIdentity)
            assertEquals(PlayerPresentation.Expanded, fixture.morph.settledPresentation)
            assertEquals(TabletLandscapeTheme.POCKET_ADVANCE, fixture.tabletLandscapeTheme.value)
            fixture.viewport.value = DpSize(1200.dp, 720.dp)
        }
        awaitAdvanceSnapshot(fixture)
        composeRule.runOnIdle {
            assertEquals(PlayerPresentationIdentity.PocketAdvance, fixture.resolvedIdentity)
            assertEquals(PlayerTheme.POCKET_CASSETTE, fixture.theme.value)
            assertEquals(1f, fixture.morph.progress, 0f)
            assertEquals(PocketAdvanceLcdMode.NowPlaying, fixture.advanceNavigation.lcdMode)
            assertTrue(fixture.calls.isEmpty()); assertTrue(fixture.seeks.isEmpty()); assertTrue(fixture.songSelections.isEmpty())
        }
    }

    @Test
    fun pocketAdvanceRecreationRestoresSettledExpandedWithFreshGeometry() {
        val fixture = advanceFixture()
        val restoration = StateRestorationTester(composeRule)
        restoration.setContent { fixture.Content() }
        val first = awaitAdvanceSnapshot(fixture)
        composeRule.onNodeWithTag("pocketAdvanceMini").performTouchInput { click() }
        composeRule.runOnIdle { assertEquals(1f, fixture.morph.progress, 0f) }
        val oldController = fixture.morph
        restoration.emulateSavedInstanceStateRestore()
        val restored = awaitAdvanceSnapshot(fixture)
        composeRule.runOnIdle {
            assertNotSame(oldController, fixture.morph)
            assertNotSame(first.owner, restored.owner)
            assertEquals(PlayerPresentationIdentity.PocketAdvance, fixture.resolvedIdentity)
            assertEquals(PlayerPresentation.Expanded, fixture.morph.settledPresentation)
            assertEquals(1f, fixture.morph.progress, 0f)
            assertTrue(fixture.calls.isEmpty())
        }
        composeRule.onNodeWithTag("pocketAdvanceMorphPlay").performTouchInput { click() }
        composeRule.runOnIdle { assertEquals(listOf("play-pause"), fixture.calls) }
    }

    @Test
    fun pocketAdvanceSharedVisualsRouteArtworkArtistAlbumAndLyricsWithoutStealingCollapse() {
        val fixture = advanceFixture()
        composeRule.setContent { fixture.Content() }
        awaitAdvanceSnapshot(fixture)
        composeRule.onNodeWithTag("pocketAdvanceMini").performTouchInput { click() }
        // The interactive viewer entry remains accessible in the merged tree; the passive
        // morph image below is queried unmerged only to inject touch at its exact bounds.
        assertTrue(composeRule.onNodeWithTag(ArtworkViewerEntryTag).fetchSemanticsNode()
            .config.contains(SemanticsActions.OnClick))
        composeRule.onNodeWithTag("pocketAdvanceMorphArtwork", useUnmergedTree = true).performTouchInput { click() }
        composeRule.onNodeWithTag("pocketAdvanceArtist").performTouchInput { click() }
        composeRule.onNodeWithTag("pocketAdvanceAlbum").performTouchInput { click() }
        composeRule.runOnIdle {
            assertEquals(listOf(fixture.current.value), fixture.artworks)
            assertEquals(listOf(fixture.current.value), fixture.openedArtists)
            assertEquals(listOf(fixture.current.value), fixture.openedAlbums)
            assertFalse(fixture.lyrics.lyricsComposed)
        }
        // Swiping on the same clickable artwork must cancel its click and open shared lyrics.
        composeRule.onNodeWithTag("pocketAdvanceMorphArtwork", useUnmergedTree = true).performTouchInput {
            down(center); moveBy(Offset(0f, -48f)); up()
        }
        composeRule.runOnIdle {
            assertTrue(fixture.lyrics.lyricsComposed)
            assertEquals(1f, fixture.lyrics.progress, 0f)
            assertEquals(1, fixture.artworks.size)
            assertEquals(1f, fixture.morph.progress, 0f)
            fixture.lyrics.snapToExpanded()
        }
        composeRule.onNodeWithTag("pocketAdvanceMorphArtwork", useUnmergedTree = true).performTouchInput {
            down(center); moveBy(Offset(0f, 48f))
        }
        composeRule.runOnIdle { assertTrue(fixture.morph.isDragging) }
        composeRule.onRoot().performTouchInput { cancel() }
        composeRule.runOnIdle {
            assertFalse(fixture.lyrics.lyricsComposed)
            assertEquals(1, fixture.artworks.size)
            assertTrue(fixture.calls.isEmpty())
        }
    }

    @Test
    fun pocketAdvanceBelowRailBreakpointKeepsTheMiniAnchorThroughImmersion() {
        val belowRailViewport = DpSize(800.dp, 640.dp)
        val fixture = advanceFixture().apply {
            viewport.value = belowRailViewport
            // tabletFixture fixes Rail independently of viewport. This synthetic host consumes
            // system insets, so resolve its actual 800dp usable width with zero local insets.
            shellLayout.value = resolveMusicShellLayout(
                belowRailViewport.width, belowRailViewport.height, fontScale = fontScale.value)
        }
        composeRule.setContent { fixture.Content() }
        val collapsed = awaitAdvanceSnapshot(fixture)
        composeRule.runOnIdle {
            assertFalse(
                "Expected bottom navigation for viewport=${fixture.viewport.value}, shell=${fixture.shellLayout.value}",
                fixture.shellLayout.value.usesRail)
            assertEquals(PlayerPresentationIdentity.PocketAdvance, fixture.resolvedIdentity)
        }
        composeRule.onNodeWithTag("pocketAdvanceMini").performTouchInput { click() }
        val expanded = awaitAdvanceSnapshot(fixture)
        assertEquals("Expansion must retain every compact mini anchor", collapsed.mini, expanded.mini)
        collapseAdvanceThroughHeader()
        val returned = awaitAdvanceSnapshot(fixture)
        assertEquals("Collapse must return to the same compact mini anchors", collapsed.mini, returned.mini)
        composeRule.runOnIdle {
            assertTrue(fixture.morph.isCollapsedAndIdle)
            assertEquals(PlayerTheme.CLASSIC_WHEEL, fixture.theme.value)
        }
    }

    @Test
    fun pocketAdvanceLyricsRejectsCancelledHorizontalAndSeekGestures() {
        val fixture = advanceFixture()
        // No commit on cancellation is the Direct seek contract; normal seeking publishes on down/move.
        val environment = DirectSeekGestureEnvironment({ DirectScrubAuthority(true, 1, 0, true) }, {})
        composeRule.setContent {
            CompositionLocalProvider(LocalDirectSeekGestureEnvironment provides environment) { fixture.Content() }
        }
        awaitAdvanceSnapshot(fixture)
        composeRule.onNodeWithTag("pocketAdvanceMini").performTouchInput { click() }
        composeRule.onNodeWithTag("pocketAdvanceDisplayDrag", useUnmergedTree = true).performTouchInput {
            down(center); moveBy(Offset(48f, -8f)); up()
        }
        composeRule.onNodeWithTag("pocketAdvanceDisplayDrag", useUnmergedTree = true).performTouchInput {
            down(center); moveBy(Offset(0f, -48f)); cancel()
        }
        composeRule.onNodeWithTag("pocketAdvanceSeek", useUnmergedTree = true).performTouchInput {
            down(center); moveBy(Offset(0f, -48f)); cancel()
        }
        composeRule.runOnIdle {
            assertFalse(fixture.lyrics.lyricsComposed)
            assertEquals(1f, fixture.morph.progress, 0f)
            assertFalse(fixture.morph.isDragging)
            assertTrue("Cancelled Direct seek must not commit; actual seeks=${fixture.seeks}", fixture.seeks.isEmpty())
            assertTrue("Rejected gestures must not invoke player actions; actual calls=${fixture.calls}", fixture.calls.isEmpty())
        }
        composeRule.onNodeWithTag("pocketAdvanceSeek", useUnmergedTree = true).performTouchInput { click(center) }
        composeRule.runOnIdle {
            assertEquals("The next seek tap must commit exactly once; actual seeks=${fixture.seeks}", 1, fixture.seeks.size)
            assertTrue("A midpoint tap must seek near 90 seconds; actual seeks=${fixture.seeks}", fixture.seeks.single() in 85_000..95_000)
            assertFalse(fixture.lyrics.lyricsComposed)
            assertEquals(1f, fixture.morph.progress, 0f)
            assertFalse(fixture.morph.isDragging)
            assertTrue("Seeking must not invoke other player actions; actual calls=${fixture.calls}", fixture.calls.isEmpty())
        }
    }

    @Test
    fun eachBoundsRememberSurvivesRecompositionAndEveryThemeChange() {
        val probe = LifetimeProbe()
        composeRule.setContent { probe.Content() }
        val initial = composeRule.runOnIdle { probe.bounds.toList() }
        val measured = Rect(0f, 400f, 300f, 480f)
        composeRule.runOnIdle {
            probe.default.updateMiniSurface(measured)
            probe.tick.value++
        }
        for (theme in PlayerTheme.entries) {
            composeRule.runOnIdle { probe.theme.value = theme }
            composeRule.runOnIdle {
                initial.zip(probe.bounds).forEach { (before, after) -> assertSame(before, after) }
                assertEquals(measured, probe.default.miniSurface)
            }
        }
    }

    @Test
    fun classicMenuResetsOnThemeAndExpandedCompositionWhileBoundsStayIndependent() {
        val probe = LifetimeProbe()
        composeRule.setContent { probe.Content() }
        val initialBounds = composeRule.runOnIdle { probe.bounds.toList() }
        val firstMenu = composeRule.runOnIdle { probe.menu }
        composeRule.runOnIdle {
            probe.menu.openMainMenu()
            probe.tick.value++
        }
        composeRule.runOnIdle {
            assertSame(firstMenu, probe.menu)
            assertEquals(ClassicWheelMenuScreen.MainMenu, probe.menu.currentScreen)
            probe.theme.value = PlayerTheme.DEFAULT
        }
        val themedMenu = composeRule.runOnIdle {
            assertNotSame(firstMenu, probe.menu)
            assertEquals(ClassicWheelMenuScreen.NowPlaying, probe.menu.currentScreen)
            probe.menu
        }
        composeRule.runOnIdle { probe.morph.snapTo(PlayerPresentation.Expanded) }
        val expandedMenu = composeRule.runOnIdle {
            assertNotSame(themedMenu, probe.menu)
            probe.menu.openMainMenu()
            probe.menu
        }
        composeRule.runOnIdle { probe.tick.value++ }
        composeRule.runOnIdle {
            assertSame(expandedMenu, probe.menu)
            probe.morph.snapTo(PlayerPresentation.Collapsed)
        }
        composeRule.runOnIdle {
            assertNotSame(expandedMenu, probe.menu)
            initialBounds.zip(probe.bounds).forEach { (before, after) -> assertSame(before, after) }
        }
    }

    @Test
    fun suppliedMorphLyricsAndEndpointOwnersSurviveTrackThemeAndEditorChanges() {
        val fixture = mount()
        val morph = fixture.morph
        val lyrics = fixture.lyrics
        val endpoints = fixture.endpoints
        composeRule.runOnIdle {
            fixture.current.value = fixture.songs.last()
            fixture.theme.value = PlayerTheme.POCKET_DISC
            fixture.metadataVisible.value = true
            fixture.lyrics.beginOpeningDrag()
            fixture.lyrics.dragOpeningBy(-100f, 400f)
        }
        composeRule.runOnIdle {
            assertSame(morph, fixture.morph)
            assertSame(lyrics, fixture.lyrics)
            assertSame(endpoints, fixture.endpoints)
            assertEquals(0.25f, fixture.lyrics.progress, 0f)
            fixture.metadataVisible.value = false
            fixture.theme.value = PlayerTheme.CLASSIC_WHEEL
        }
        composeRule.runOnIdle {
            assertSame(morph, fixture.morph)
            assertSame(lyrics, fixture.lyrics)
            assertSame(endpoints, fixture.endpoints)
            assertEquals(0.25f, fixture.lyrics.progress, 0f)
        }
    }

    @Test
    fun preparedSlotsStaySeparateInTheirExistingCompositionOrderAndUseFinalPadding() {
        val fixture = mount()
        composeRule.runOnIdle {
            assertEquals(37.dp, fixture.receivedPadding)
            fixture.padding.value = 91.dp
        }
        composeRule.runOnIdle { assertEquals(91.dp, fixture.receivedPadding) }
        val tags = tags(composeRule.onRoot(useUnmergedTree = true).fetchSemanticsNode())
        assertTrue(tags.indexOf("body") < tags.indexOf("navigation"))
        assertTrue(tags.indexOf("navigation") < tags.indexOf("metadata-dialog"))
        assertTrue(tags.indexOf("metadata-dialog") < tags.indexOf("transient"))
        composeRule.runOnIdle {
            fixture.metadataVisible.value = true
            fixture.overlaysVisible.value = false
        }
        composeRule.onNodeWithTag("body").assertDoesNotExist()
        composeRule.onNodeWithTag("editor").assertExists()
        composeRule.onNodeWithTag("metadata-dialog").assertExists()
        composeRule.onNodeWithTag("transient").assertDoesNotExist()
    }

    @Test
    fun miniVisibilityAndEveryThemeUseTheSuppliedCurrentSongWithoutResettingTheOwner() {
        val fixture = mount()
        val owner = fixture.morph
        composeRule.runOnIdle { fixture.miniVisible.value = true }
        for (theme in PlayerTheme.entries) {
            composeRule.runOnIdle { fixture.theme.value = theme }
            mini(fixture).assertExists()
            composeRule.runOnIdle { assertSame(owner, fixture.morph) }
        }
        composeRule.runOnIdle { fixture.miniVisible.value = false }
        mini(fixture).assertDoesNotExist()
        composeRule.onNodeWithTag("body").assertExists()
        composeRule.runOnIdle { fixture.navigationVisible.value = false }
        composeRule.onNodeWithTag("navigation").assertDoesNotExist()
    }

    @Test
    fun backDismissesOneLayerAtATimeWithoutDispatchingPlayback() {
        val fixture = Fixture(PlayerPresentation.Expanded).apply {
            observeShellBack = true
            provideLyricsForCurrentSong = true
            lyricsVisible.value = true
            queueVisible.value = true
            queuedSongs.value = listOf(songs[0], songs[2])
            progress.value = PlaybackProgressUiState(currentPosition = 43_000, duration = 180_000)
            playing.value = true
            shuffle.value = true
            repeat.value = RepeatMode.ALL
        }
        val originalQueue = fixture.queuedSongs.value
        val originalProgress = fixture.progress.value
        composeRule.setContent { fixture.Content() }
        fun back() = composeRule.runOnIdle { composeRule.activity.onBackPressedDispatcher.onBackPressed() }

        back()
        composeRule.runOnIdle {
            assertFalse(fixture.queueVisible.value)
            assertTrue(fixture.lyricsVisible.value)
            assertEquals(PlayerPresentation.Expanded, fixture.morph.settledPresentation)
        }
        back()
        composeRule.runOnIdle {
            assertFalse(fixture.lyricsVisible.value)
            assertEquals(PlayerPresentation.Expanded, fixture.morph.settledPresentation)
        }
        composeRule.runOnIdle {
            // A second press while collapse has been requested still belongs to the player.
            composeRule.activity.onBackPressedDispatcher.onBackPressed()
            composeRule.activity.onBackPressedDispatcher.onBackPressed()
        }
        composeRule.runOnIdle {
            assertTrue(fixture.morph.isCollapsedAndIdle)
            assertEquals(0, fixture.shellBacks)
            assertSame(fixture.songs[1], fixture.current.value)
            assertSame(originalQueue, fixture.queuedSongs.value)
            assertEquals(originalProgress, fixture.progress.value)
            assertTrue(fixture.playing.value)
            assertTrue(fixture.shuffle.value)
            assertEquals(RepeatMode.ALL, fixture.repeat.value)
            assertTrue(fixture.calls.isEmpty())
            assertTrue(fixture.seeks.isEmpty())
            assertTrue(fixture.songSelections.isEmpty())
            assertTrue(fixture.openedAlbums.isEmpty())
            assertTrue(fixture.openedArtists.isEmpty())
        }
        back()
        composeRule.runOnIdle { assertEquals(1, fixture.shellBacks) }
    }

    @Test fun liveLyricsHeaderDragSurvivesTheInputGateAndLeavesListAndControlsIndependent() {
        val portrait = DpSize(412.dp, 900.dp)
        val tablet = DpSize(1200.dp, 720.dp)
        val fixture = liveDefaultFixture().apply {
            viewport.value = portrait
            viewportDensity = .5f
            shellLayout.value = MusicShellLayout()
            provideLyricsForCurrentSong = true
            observeShellBack = true
        }
        var touchSlop = 0f
        composeRule.setContent {
            val slop = LocalViewConfiguration.current.touchSlop
            SideEffect { touchSlop = slop }
            fixture.Content()
        }

        val root = composeRule.onRoot()
        val screen = composeRule.onNodeWithTag(LyricsScreenTag)
        val header = composeRule.onNodeWithTag(LyricsHeaderDragTag)
        val list = composeRule.onNodeWithTag(LyricsListTag)
        fun awaitLyrics() {
            composeRule.waitUntil(5_000) {
                fixture.lyrics.settledSurface == PlayerSurfaceState.LYRICS &&
                    fixture.lyrics.progress == 1f && !fixture.lyrics.isDragging
            }
            screen.assertIsDisplayed()
        }
        fun awaitNowPlaying() {
            composeRule.waitUntil(5_000) {
                fixture.lyrics.settledSurface == PlayerSurfaceState.EXPANDED && fixture.lyrics.progress == 0f
            }
            screen.assertDoesNotExist()
            awaitExpandedSnapshot(fixture, requireLiveArtwork = true)
            composeRule.runOnIdle {
                assertEquals(PlayerPresentation.Expanded, fixture.morph.settledPresentation)
                assertEquals(0, fixture.shellBacks)
            }
        }

        for (viewport in listOf(portrait, tablet)) {
            composeRule.runOnIdle {
                fixture.viewport.value = viewport
                fixture.lyricsStateForSong = { song ->
                    if (viewport == tablet) {
                        LyricsPlaybackUiState.Unsynced(song,
                            LyricsDocument.Unsynced(List(50) { index -> StaticLyricLine("Lyric line $index") }))
                    } else {
                        LyricsPlaybackUiState.Unavailable(song, LyricsUnavailableReason.NotFound)
                    }
                }
            }
            awaitExpandedSnapshot(fixture, requireLiveArtwork = true)
            composeRule.runOnIdle { fixture.lyrics.openLyrics() }
            awaitLyrics()

            if (viewport == tablet) {
                val listHeight = list.fetchSemanticsNode().boundsInRoot.height
                fun scrollPosition() = list.fetchSemanticsNode().config[SemanticsProperties.VerticalScrollAxisRange].value()
                assertEquals(0f, scrollPosition(), 0f)
                list.performTouchInput {
                    down(center)
                    moveBy(Offset(0f, listHeight * .40f), delayMillis = 250)
                    up()
                }
                awaitLyrics()
                assertEquals(0f, scrollPosition(), 0f)
                list.performTouchInput {
                    down(center)
                    moveBy(Offset(0f, -listHeight * .40f), delayMillis = 250)
                    up()
                }
                assertTrue(scrollPosition() > 0f)
                awaitLyrics()
            }

            fun dragPastDismissThreshold() {
                val surfaceHeight = screen.fetchSemanticsNode().boundsInRoot.height
                val start = header.fetchSemanticsNode().boundsInRoot.center - root.fetchSemanticsNode().positionInRoot
                root.performTouchInput {
                    down(start)
                    moveBy(Offset(0f, touchSlop + surfaceHeight * .12f), delayMillis = 160)
                }
                composeRule.runOnIdle {
                    assertTrue(fixture.lyrics.isDragging)
                    assertFalse(fixture.lyrics.lyricsInteractive)
                    assertTrue(fixture.lyrics.progress > PlayerLyricsTransitionState.CLOSE_THRESHOLD)
                }
                root.performTouchInput { moveBy(Offset(0f, surfaceHeight * .12f), delayMillis = 160) }
                composeRule.runOnIdle {
                    assertTrue(fixture.lyrics.isDragging)
                    assertTrue(fixture.lyrics.progress <= PlayerLyricsTransitionState.CLOSE_THRESHOLD)
                }
            }

            dragPastDismissThreshold()
            root.performTouchInput { cancel() }
            awaitLyrics()
            dragPastDismissThreshold()
            root.performTouchInput { up() }
            awaitNowPlaying()
            composeRule.runOnIdle {
                assertTrue(fixture.calls.isEmpty())
                assertTrue(fixture.seeks.isEmpty())
                fixture.lyrics.openLyrics()
            }
            awaitLyrics()
            composeRule.onNodeWithTag(LyricsPlayPauseTag).performTouchInput { click() }
            composeRule.runOnIdle { composeRule.activity.onBackPressedDispatcher.onBackPressed() }
            awaitNowPlaying()
            composeRule.runOnIdle {
                assertEquals(listOf("play-pause"), fixture.calls)
                assertTrue(fixture.seeks.isEmpty())
                fixture.calls.clear()
            }
        }
    }

    @Test
    fun miniControlsQueueAndTimerReachTheSuppliedEntryCallbacks() {
        val fixture = mount()
        composeRule.runOnIdle {
            fixture.miniVisible.value = true
            fixture.timerActive.value = true
        }
        composeRule.onNodeWithContentDescription(text(R.string.player_play)).performClick()
        composeRule.onNodeWithContentDescription(text(R.string.player_open_queues)).performClick()
        composeRule.onNode(hasText("Timer fixture") and hasClickAction()).performClick()
        composeRule.runOnIdle { assertEquals(listOf("play-pause", "queue", "sleep"), fixture.calls) }
        mini(fixture).performClick()
        composeRule.runOnIdle { assertEquals(PlayerPresentation.Expanded, fixture.morph.targetPresentation) }
    }

    @Test
    fun oneResolvedPairDrivesMiniMorphAndExpandedWhilePrimarySelectionStaysSeparate() {
        // An existing complete pair exercises nomination without adding unfinished landscape UI.
        val fixture = Fixture(PlayerPresentation.Collapsed).apply {
            viewport.value = DpSize(1200.dp, 800.dp)
            deviceKind.value = PlayerDeviceKind.TABLET
            nominatedTheme.value = PlayerTheme.RETRO_RACK
            miniVisible.value = true
        }
        composeRule.setContent {
            SazanamiTheme {
                // Same appearance boundary as MusicScreen; the nominated player receives its own tokens.
                val accent = rememberAppShellAccent(fixture.theme.value, fixture.theme.value.defaultTokens())
                CompositionLocalProvider(LocalAppShellAccent provides accent) { fixture.Content() }
            }
        }
        val owner = fixture.morph
        val endpoints = fixture.endpoints
        composeRule.runOnIdle {
            assertEquals(resolveAppShellAccent(PlayerTheme.DEFAULT, PlayerTheme.DEFAULT.defaultTokens()),
                fixture.observedShellAccent)
        }
        composeRule.onNodeWithText(fixture.current.value!!.title.uppercase()).assertIsDisplayed()
        composeRule.mainClock.autoAdvance = false
        try {
            mini(fixture).performClick()
            composeRule.mainClock.advanceTimeBy(120)
            val beforePrimaryChange = composeRule.runOnIdle {
                assertTrue(owner.progress > 0f && owner.progress < 1f)
                assertEquals(PlayerTheme.DEFAULT, fixture.theme.value)
                owner.progress
            }
            composeRule.runOnIdle {
                // Changing global appearance during a morph must not reselect the nominated pair.
                fixture.theme.value = PlayerTheme.CLASSIC_WHEEL
            }
            composeRule.mainClock.advanceTimeByFrame()
            composeRule.runOnIdle {
                assertSame(owner, fixture.morph)
                assertSame(endpoints, fixture.endpoints)
                assertTrue(owner.progress >= beforePrimaryChange && owner.progress < 1f)
                assertEquals(PlayerPresentation.Expanded, owner.targetPresentation)
            }
            mini(fixture).assertDoesNotExist() // Its composed source has yielded input to the morph.
        } finally {
            composeRule.mainClock.autoAdvance = true
        }
        composeRule.onNodeWithText(text(R.string.player_rack_main_deck)).assertIsDisplayed()
        composeRule.onNodeWithContentDescription(text(R.string.player_more_actions)).performClick()
        composeRule.runOnIdle {
            assertEquals(PlayerTheme.CLASSIC_WHEEL, fixture.theme.value)
            assertEquals(PlayerPresentation.Expanded, owner.settledPresentation)
            assertSame(owner, fixture.morph)
            assertSame(endpoints, fixture.endpoints)
            assertEquals(listOf("more"), fixture.calls)
        }
        composeRule.onNodeWithText(text(R.string.player_rack_main_deck)).assertIsDisplayed()
        composeRule.runOnIdle {
            assertEquals(resolveAppShellAccent(PlayerTheme.CLASSIC_WHEEL, PlayerTheme.CLASSIC_WHEEL.defaultTokens()),
                fixture.observedShellAccent)
        }
        composeRule.onNodeWithContentDescription(text(R.string.player_collapse)).performClick()
        composeRule.onNodeWithText(fixture.current.value!!.title.uppercase()).assertIsDisplayed()
        composeRule.runOnIdle {
            assertSame(owner, fixture.morph)
            assertSame(endpoints, fixture.endpoints)
            assertTrue(owner.isCollapsedAndIdle)
            assertEquals(listOf("more"), fixture.calls)
        }
    }

    @Test
    fun miniVerticalDragExpandsTheSuppliedMorphStateThroughTheExistingProtocol() {
        val fixture = mount()
        composeRule.runOnIdle { fixture.miniVisible.value = true }
        mini(fixture).performTouchInput {
            swipe(center, center - Offset(0f, 300f), durationMillis = 200)
        }
        composeRule.runOnIdle {
            assertEquals(PlayerPresentation.Expanded, fixture.morph.targetPresentation)
            assertFalse(fixture.morph.isDragging)
        }
    }

    @Test
    fun expandedDefaultEntriesAndTrackReplacementKeepLiveSongTargets() {
        val fixture = mountExpandedDefault()
        val artistLabel = text(R.string.library_search_go_artist)
        val albumLabel = text(R.string.player_open_current_album)
        val artistAction = SemanticsMatcher("Current artist navigation action") {
            it.config.getOrNull(SemanticsActions.OnClick)?.label == artistLabel
        }
        val albumAction = SemanticsMatcher("Current album navigation action") {
            it.config.getOrNull(SemanticsActions.OnClick)?.label == albumLabel
        }
        composeRule.onNodeWithContentDescription(text(R.string.player_open_queues)).assertIsDisplayed().performClick()
        composeRule.onNodeWithContentDescription(text(R.string.player_more_actions)).assertIsDisplayed().performClick()
        composeRule.onNode(hasText(fixture.current.value!!.artist) and artistAction).assertIsDisplayed().performClick()
        composeRule.onNode(hasText(fixture.current.value!!.album) and albumAction).assertIsDisplayed().performClick()
        composeRule.onNodeWithTag(ArtworkViewerEntryTag).assertIsDisplayed().performClick()
        composeRule.runOnIdle {
            assertEquals(listOf("queue", "more"), fixture.calls)
            assertSame(fixture.current.value, fixture.openedArtists.single())
            assertSame(fixture.current.value, fixture.openedAlbums.single())
            assertSame(fixture.current.value, fixture.artworks.single())
            fixture.current.value = fixture.songs.last()
            fixture.previous.value = fixture.songs[1]
            fixture.next.value = null
        }
        awaitExpandedSnapshot(fixture, requireLiveArtwork = true)
        composeRule.onNodeWithContentDescription(text(R.string.player_open_queues)).assertIsDisplayed().performClick()
        composeRule.onNodeWithContentDescription(text(R.string.player_more_actions)).assertIsDisplayed().performClick()
        composeRule.onNode(hasText(fixture.current.value!!.artist) and artistAction).assertIsDisplayed().performClick()
        composeRule.onNode(hasText(fixture.current.value!!.album) and albumAction).assertIsDisplayed().performClick()
        composeRule.onNodeWithTag(ArtworkViewerEntryTag).assertIsDisplayed().performClick()
        composeRule.runOnIdle {
            assertEquals(listOf("queue", "more", "queue", "more"), fixture.calls)
            assertEquals(2, fixture.openedArtists.size)
            assertEquals(2, fixture.openedAlbums.size)
            assertEquals(2, fixture.artworks.size)
            assertSame(fixture.current.value, fixture.openedArtists.last())
            assertSame(fixture.current.value, fixture.openedAlbums.last())
            assertSame(fixture.current.value, fixture.artworks.last())
        }
    }

    @Test
    fun defaultCarouselUsesThePreviousAndNextInputsAndTheirTransportCallbacks() {
        val fixture = mountExpandedDefault()
        val artwork = composeRule.onNodeWithTag(ArtworkViewerEntryTag).assertIsDisplayed()
        artwork.performClick()
        composeRule.runOnIdle { assertSame(fixture.current.value, fixture.artworks.single()) }
        artwork.performTouchInput { swipeLeft(durationMillis = 350) }
        composeRule.runOnIdle {
            assertEquals(listOf("next"), fixture.calls)
            fixture.current.value = fixture.next.value
            fixture.previous.value = fixture.songs[1]
            fixture.next.value = null
        }
        awaitExpandedSnapshot(fixture, requireLiveArtwork = true)
        composeRule.onNodeWithTag(ArtworkViewerEntryTag).assertIsDisplayed().performClick()
        composeRule.runOnIdle {
            assertSame(fixture.songs.last(), fixture.current.value)
            assertEquals(2, fixture.artworks.size)
            assertSame(fixture.current.value, fixture.artworks.last())
        }
        composeRule.onNodeWithTag(ArtworkViewerEntryTag).performTouchInput { swipeRight(durationMillis = 350) }
        composeRule.runOnIdle { assertEquals(listOf("next", "previous"), fixture.calls) }
    }

    @Test
    fun liveDefaultMoreStaysPlacedThroughReversalCancellationAndConsecutiveTrackTransitions() {
        val fixture = liveDefaultFixture { song ->
            val name = if (song.id == 3L) "utility-row.unknown" else "utility-row.flac"
            song.copy(displayName = name, filePath = "/fixture/$name",
                uri = Uri.parse("content://fixture/utility/${song.id}"), dateModifiedEpochSeconds = 8173L)
        }.apply {
            viewport.value = DpSize(412.dp, 900.dp)
            // Keep portrait geometry on landscape tablets and leave room for a real partial drag.
            viewportDensity = 0.5f
            playerInsets.value = editorPreviewInsets
            shellLayout.value = MusicShellLayout()
        }
        composeRule.setContent { fixture.Content() }
        val initial = awaitExpandedSnapshot(fixture, requireLiveArtwork = true)
        assertEquals(initial.description, DefaultPlayerArrangement.Vertical, initial.arrangement)
        val glyph = composeRule.onNodeWithTag(ModernMoreIconTag, useUnmergedTree = true)
        val more = composeRule.onNodeWithContentDescription(text(R.string.player_more_actions))
        val queue = composeRule.onNodeWithContentDescription(text(R.string.player_open_queues))
        val queueBounds = queue.assertIsDisplayed().fetchSemanticsNode().boundsInRoot
        val moreBounds = glyph.assertIsDisplayed().fetchSemanticsNode().boundsInRoot
        assertTrue(queueBounds.right < moreBounds.left)
        val artwork = initial.expanded.artwork
        val pill = composeRule.onNodeWithTag(DefaultPlayerMetadataPillTag, useUnmergedTree = true)
        composeRule.waitUntil(5_000) {
            composeRule.onAllNodesWithTag(DefaultPlayerMetadataPillTag, useUnmergedTree = true)
                .fetchSemanticsNodes().size == 1
        }
        val pillBounds = pill.assertIsDisplayed().fetchSemanticsNode().boundsInRoot
        val root = composeRule.onRoot()
        val artworkCenter = artwork.center - root.fetchSemanticsNode().positionInRoot
        val carousel = composeRule.runOnIdle { requireNotNull(fixture.liveDefault?.carousel).state }
        val swipeThreshold = composeRule.runOnIdle {
            carousel.artworkWidthPx * MODERN_ARTWORK_SWIPE_DISTANCE_THRESHOLD_FRACTION
        }
        val originalSong = composeRule.runOnIdle { fixture.current.value }
        fun assertVisibleWithoutClick() {
            assertRectNear(moreBounds, glyph.assertIsDisplayed().fetchSemanticsNode().boundsInRoot)
            assertRectNear(queueBounds, queue.assertIsDisplayed().fetchSemanticsNode().boundsInRoot)
            more.assertDoesNotExist()
        }
        root.performTouchInput {
            down(artworkCenter)
            moveBy(Offset(swipeThreshold, 0f), delayMillis = 160)
        }
        val reverseBy = composeRule.runOnIdle {
            assertTrue("The first drag must move the artwork", carousel.offsetX > 0f)
            // Touch slop is consumed on the first leg. Reverse from the actual artwork offset so
            // cancelling this partial drag exercises spring-back instead of requesting the next track.
            -swipeThreshold / 2f - carousel.offsetX
        }
        assertVisibleWithoutClick()
        pill.assertDoesNotExist()
        root.performTouchInput { moveBy(Offset(reverseBy, 0f), delayMillis = 180) }
        composeRule.runOnIdle {
            val offset = carousel.offsetX
            assertTrue("Reversed offset $offset must be negative and within the ${swipeThreshold}px swipe threshold",
                offset < 0f && offset > -swipeThreshold)
        }
        assertVisibleWithoutClick()
        pill.assertDoesNotExist()
        root.performTouchInput { cancel() }
        composeRule.waitUntil(5_000) { composeRule.runOnIdle { carousel.isIdle } }
        composeRule.runOnIdle {
            assertTrue("A cancelled partial drag must not dispatch track navigation", fixture.calls.isEmpty())
            assertEquals(originalSong, fixture.current.value)
        }
        more.assertIsDisplayed().performClick()
        queue.assertIsDisplayed().performClick()
        assertRectNear(pillBounds, pill.assertIsDisplayed().fetchSemanticsNode().boundsInRoot)
        pill.assert(hasClickAction()).performClick()
        composeRule.runOnIdle {
            assertEquals(listOf("more", "queue"), fixture.calls)
            assertEquals(listOf(fixture.current.value), fixture.trackInfo)
            fixture.calls.clear()
        }

        composeRule.mainClock.autoAdvance = false
        try {
            // Confirm each qualifying swipe in the same UI turn so timeout cannot replace the
            // transition while this test steps through the player animation frame by frame.
            for ((index, sign) in listOf(2 to -1f, 1 to 1f)) {
                composeRule.runOnIdle {
                    carousel.startDrag()
                    carousel.dragBy(sign * carousel.artworkWidthPx * .45f)
                    carousel.settle(0f, requireNotNull(fixture.current.value).id)
                    fixture.current.value = fixture.songs[index]
                    fixture.previous.value = fixture.songs[index - 1]
                    fixture.next.value = fixture.songs.getOrNull(index + 1)
                }
                composeRule.mainClock.advanceTimeBy(80)
                assertVisibleWithoutClick()
                pill.assertDoesNotExist()
                composeRule.mainClock.advanceTimeBy(350)
                assertRectNear(moreBounds, glyph.assertIsDisplayed().fetchSemanticsNode().boundsInRoot)
                more.assertIsDisplayed()
                if (index == 2) pill.assertDoesNotExist()
            }
        } finally {
            composeRule.mainClock.autoAdvance = true
        }
        composeRule.waitUntil(5_000) {
            composeRule.onAllNodesWithTag(DefaultPlayerMetadataPillTag, useUnmergedTree = true)
                .fetchSemanticsNodes().size == 1
        }
        pill.assert(hasClickAction())
        more.performClick()
        composeRule.runOnIdle {
            assertEquals(listOf("next", "previous", "more"), fixture.calls)
            fixture.morph.beginDrag(1_000f)
            fixture.morph.dragBy(60f)
        }
        assertVisibleWithoutClick()
        composeRule.runOnIdle { fixture.morph.cancelDrag() }
        more.assertIsDisplayed()
        assertRectNear(moreBounds, glyph.assertIsDisplayed().fetchSemanticsNode().boundsInRoot)
    }

    @Test
    fun liveDefaultMoreFollowsVerticalMorphAndWaitsForSettledInput() {
        val fixture = liveDefaultFixture().apply { provideLyricsForCurrentSong = true }
        composeRule.setContent { fixture.Content() }
        awaitExpandedSnapshot(fixture, requireLiveArtwork = true)
        val glyph = composeRule.onNodeWithTag(ModernMoreIconTag, useUnmergedTree = true)
        val more = composeRule.onNodeWithContentDescription(text(R.string.player_more_actions))
        val expanded = glyph.assertIsDisplayed().fetchSemanticsNode().boundsInRoot

        fun setDragProgress(progress: Float) {
            composeRule.runOnIdle { fixture.morph.updateProgressFromDrag(progress) }
            composeRule.runOnIdle { assertEquals(progress, fixture.morph.progress, .001f) }
        }

        fun assertVisualOnly() {
            assertRectNear(expanded, glyph.assertIsDisplayed().fetchSemanticsNode().boundsInRoot)
            more.assertDoesNotExist()
        }

        composeRule.runOnIdle { fixture.morph.beginDragWithRange(1_000f) }
        assertVisualOnly()
        setDragProgress(.80f)
        assertVisualOnly()
        setDragProgress(.40f)
        glyph.assertDoesNotExist()
        setDragProgress(.80f)
        assertVisualOnly()
        composeRule.runOnIdle { fixture.morph.cancelDrag() }
        more.assertIsDisplayed()
        assertRectNear(expanded, glyph.fetchSemanticsNode().boundsInRoot)

        composeRule.runOnIdle { fixture.morph.collapse() }
        composeRule.runOnIdle { assertTrue(fixture.morph.isCollapsedAndIdle) }
        glyph.assertDoesNotExist()
        more.assertDoesNotExist()
        composeRule.runOnIdle { fixture.morph.beginDragWithRange(1_000f) }
        setDragProgress(.80f)
        assertVisualOnly()
        setDragProgress(1f)
        assertVisualOnly()
        composeRule.runOnIdle { fixture.morph.expand() }
        more.assertIsDisplayed()

        composeRule.runOnIdle { fixture.lyrics.openLyrics() }
        composeRule.onNodeWithTag(LyricsScreenTag).assertIsDisplayed()
        glyph.assertDoesNotExist()
        more.assertDoesNotExist()
        composeRule.runOnIdle { fixture.lyrics.returnToExpanded() }
        more.assertIsDisplayed().performClick()
        composeRule.runOnIdle { assertEquals(listOf("more"), fixture.calls) }
    }

    @Test fun liveDefaultExpandsTheLargeArtworkFrameAndKeepsItsTransportAnchorsAcrossTracks() {
        val fixture = liveDefaultFixture { song ->
            when (song.id) {
                1L -> song.copy(title = "Long track title with several words ".repeat(5).trim())
                3L -> song.copy(artist = "", album = "", albumArtUri = null,
                    displayName = "sizing-fixture.unknown", uri = Uri.parse("content://fixture/title-gap/3"))
                else -> song.copy(displayName = "sizing-fixture.flac", uri = Uri.parse("content://fixture/title-gap/2"))
            }
        }.apply {
            viewport.value = DpSize(412.dp, 790.dp)
            playerInsets.value = DefaultPlayerInsets(top = 24.dp, bottom = 24.dp)
        }
        composeRule.setContent { fixture.Content() }
        awaitExpandedSnapshot(fixture, requireLiveArtwork = true)
        val base = composeRule.runOnIdle { requireNotNull(fixture.liveDefault).applied }
        val pill = composeRule.onNodeWithTag(DefaultPlayerMetadataPillTag, useUnmergedTree = true)
        val large = listOf(false, true).map { showPill ->
            val (standard, large) = listOf(ModernArtworkSize.STANDARD, ModernArtworkSize.LARGE).map { size ->
                val requested = base.copy(appearance = base.appearance.copy(
                    artwork = base.appearance.artwork.copy(size = size),
                    layout = base.appearance.layout.copy(showAudioQualityBadge = showPill)
                ))
                composeRule.runOnIdle { fixture.committedDefault.value = requested }
                awaitLiveApplied(fixture, requested)
                val expanded = awaitExpandedSnapshot(fixture, requireLiveArtwork = true)
                if (showPill) {
                    composeRule.waitUntil(5_000) {
                        composeRule.onAllNodesWithTag(DefaultPlayerMetadataPillTag, useUnmergedTree = true)
                            .fetchSemanticsNodes().size == 1
                    }
                    pill.assertIsDisplayed()
                } else pill.assertDoesNotExist()
                val artwork = composeRule.onNodeWithTag(ArtworkViewerEntryTag).fetchSemanticsNode()
                val title = renderedDefaultMetadataNode(requireNotNull(fixture.current.value).title).fetchSemanticsNode()
                val renderedGap = title.boundsInRoot.top - artwork.boundsInRoot.bottom
                val minimum = with(artwork.layoutInfo.density) { 32.dp.roundToPx().toFloat() }
                assertTrue("$size with pill=$showPill: rendered title gap $renderedGap px", renderedGap >= minimum - 1f)
                expanded
            }
            assertTrue(large.expanded.artwork.width > standard.expanded.artwork.width)
            assertEquals(large.expanded.artwork.width, large.expanded.artwork.height, 1f)
            assertInside(large.frame.boundsInRoot, large.expanded.artwork)
            large
        }.last()

        fun transportBounds() = listOf(R.string.player_shuffle_off, R.string.player_repeat_off, R.string.player_play)
            .map { composeRule.onNodeWithContentDescription(text(it)).assertIsDisplayed().fetchSemanticsNode().boundsInRoot }
        val controls = transportBounds()
        val waveform = placedProgressBounds()
        for (song in listOf(fixture.songs[0], fixture.songs[2])) {
            composeRule.runOnIdle {
                fixture.current.value = song
                fixture.previous.value = null
                fixture.next.value = null
            }
            renderedDefaultMetadataNode(song.title).assertExists()
            val current = awaitExpandedSnapshot(fixture, requireLiveArtwork = song.albumArtUri != null)
            assertRectNear(large.expanded.artwork, current.expanded.artwork)
            assertRectNear(waveform, placedProgressBounds())
            controls.zip(transportBounds()).forEach { (expected, actual) -> assertRectNear(expected, actual) }
            if (song.id == 3L) pill.assertDoesNotExist()
        }
    }

    @Test fun liveLargeReclaimsTheUtilityGapWhenTheWaveformFollowsTransport() {
        val fixture = liveDefaultFixture { song ->
            val available = song.id == 2L
            song.copy(
                title = if (available) song.title else "A longer title that fills both lines of the track metadata ".repeat(3),
                displayName = if (available) "reclaim-height.flac" else "reclaim-height.unknown",
                uri = Uri.parse("content://fixture/reclaim-height/${song.id}")
            )
        }.apply {
            viewport.value = DpSize(412.dp, 848.dp)
            playerInsets.value = editorPreviewInsets
            previous.value = null
            next.value = null
        }
        val order = listOf(DefaultPlayerSection.ARTWORK, DefaultPlayerSection.METADATA, DefaultPlayerSection.UTILITY_ACTIONS,
            DefaultPlayerSection.PLAYBACK_CONTROLS, DefaultPlayerSection.PROGRESS)
        val request = DefaultPlayerLayoutRequest().let { request ->
            request.copy(sections = order.map { section -> request.sections.single { it.sectionId == section.id } })
        }
        val base = fixture.appearance.value
        val standard = DefaultPlayerConfigurationSnapshot(base.copy(
            artwork = base.artwork.copy(size = ModernArtworkSize.STANDARD),
            controls = base.controls.copy(size = ModernControlSize.LARGE),
            seekbar = base.seekbar.copy(style = ModernSeekbarStyle.WAVEFORM_PREVIEW, waveformSize = ModernWaveformSize.TALL),
            layout = base.layout.copy(metadataAlignment = ModernMetadataAlignment.CENTER, showAudioQualityBadge = true)
        ), normalizeDefaultPlayerLayout(request).configuration)
        fixture.committedDefault.value = standard
        composeRule.setContent { fixture.Content() }

        val artwork = composeRule.onNodeWithTag(ArtworkViewerEntryTag)
        val pill = composeRule.onNodeWithTag(DefaultPlayerMetadataPillTag, useUnmergedTree = true)
        val queue = composeRule.onNodeWithContentDescription(text(R.string.player_open_queues))
        val more = composeRule.onNodeWithContentDescription(text(R.string.player_more_actions))
        val play = composeRule.onNodeWithContentDescription(text(R.string.player_play))
        fun waitForPill() {
            composeRule.waitUntil(5_000) {
                composeRule.onAllNodesWithTag(DefaultPlayerMetadataPillTag, useUnmergedTree = true)
                    .fetchSemanticsNodes().size == 1
            }
        }
        fun controls() = listOf(queue, more, play).map { it.assertIsDisplayed().fetchSemanticsNode().boundsInRoot } +
            placedProgressBounds()
        fun titleBounds() = renderedDefaultMetadataNode(requireNotNull(fixture.current.value).title)
            .fetchSemanticsNode().boundsInRoot

        awaitExpandedSnapshot(fixture, requireLiveArtwork = true)
        waitForPill()
        val density = artwork.fetchSemanticsNode().layoutInfo.density
        fun pixels(dp: Dp) = with(density) { dp.roundToPx().toFloat() }
        val artworkBefore = artwork.fetchSemanticsNode().boundsInRoot
        val titleBefore = titleBounds()
        val pillBefore = pill.assertIsDisplayed().fetchSemanticsNode().boundsInRoot
        val (queueBefore, moreBefore, playBefore, progressBefore) = controls()
        assertEquals(pixels(18.dp), playBefore.top - maxOf(queueBefore.bottom, moreBefore.bottom), 1f)
        assertTrue(queueBefore.top - pillBefore.bottom > 0f)

        val large = standard.copy(appearance = standard.appearance.copy(
            artwork = standard.appearance.artwork.copy(size = ModernArtworkSize.LARGE)
        ))
        composeRule.runOnIdle { fixture.committedDefault.value = large }
        awaitLiveApplied(fixture, large)
        awaitExpandedSnapshot(fixture, requireLiveArtwork = true)
        waitForPill()
        val artworkAfter = artwork.fetchSemanticsNode().boundsInRoot
        val titleAfter = titleBounds()
        val pillAfter = pill.assertIsDisplayed().fetchSemanticsNode().boundsInRoot
        val largeControls = controls()
        val (queueAfter, moreAfter, playAfter, progressAfter) = largeControls
        assertTrue(artworkAfter.height > artworkBefore.height + pixels(20.dp))
        assertEquals(pixels(32.dp), titleBefore.top - artworkBefore.bottom, 1f)
        assertEquals(pixels(32.dp), titleAfter.top - artworkAfter.bottom, 1f)
        assertEquals(titleAfter.top - titleBefore.top, pillAfter.top - pillBefore.top, 1f)
        assertEquals(queueBefore.top - pillBefore.bottom, queueAfter.top - pillAfter.bottom, 1f)
        for (target in listOf(queueAfter, moreAfter)) {
            assertEquals(pixels(48.dp), target.height, 1f)
            assertTrue(target.top >= pillAfter.bottom)
        }
        assertEquals(pixels(8.dp), playAfter.top - maxOf(queueAfter.bottom, moreAfter.bottom), 1f)
        assertEquals(progressBefore.top - playBefore.bottom, progressAfter.top - playAfter.bottom, 1f)
        assertTrue(progressAfter.top >= playAfter.bottom)

        composeRule.runOnIdle { fixture.current.value = fixture.songs.last() }
        awaitExpandedSnapshot(fixture, requireLiveArtwork = true)
        renderedDefaultMetadataNode(requireNotNull(fixture.current.value).title).assertIsDisplayed()
        pill.assertDoesNotExist()
        largeControls.zip(controls()).forEach { (expected, actual) -> assertRectNear(expected, actual) }

        composeRule.runOnIdle { fixture.viewport.value = DpSize(412.dp, 560.dp) }
        awaitExpandedSnapshot(fixture, requireLiveArtwork = true)
        composeRule.runOnIdle {
            val constrained = requireNotNull(fixture.liveDefault).layout
            assertTrue(constrained.scrollVertical)
            assertEquals(0.dp, constrained.utilityControlsGapReduction)
        }
        play.performScrollTo().assertIsDisplayed()
        composeRule.onNode(SemanticsMatcher.keyIsDefined(SemanticsActions.SetProgress), useUnmergedTree = true)
            .performScrollTo().assertIsDisplayed()
    }

    @Test fun liveDefaultKeepsDownstreamBoundsAcrossNeighborAndTitleChanges() {
        val fixture = liveDefaultFixture { song ->
            if (song.id == 2L) song else song.copy(
                title = "Track ${song.id} has a long title that wraps into the second line ".repeat(3).trim()
            )
        }.apply {
            val base = appearance.value
            appearance.value = base.copy(
                layout = base.layout.copy(density = ModernLayoutDensity.COMPACT, showAudioQualityBadge = false),
                seekbar = base.seekbar.copy(style = ModernSeekbarStyle.WAVEFORM_PREVIEW)
            )
            progress.value = PlaybackProgressUiState(currentPosition = 20_000, duration = 180_000)
        }
        val (longPrevious, shortCurrent, longNext) = fixture.songs
        val shortPrevious = longPrevious.copy(id = 4L, title = "Short previous")
        val shortNext = longNext.copy(id = 5L, title = "Short next")
        composeRule.setContent { fixture.Content() }

        val titleArtistGapPx = with(Density(0.25f)) {
            fixture.appearance.value.metadata.spacing.titleArtistGapDp.dp.roundToPx().toFloat()
        }
        fun assertNaturalTitleSpacing(song: Song, titleLines: Int) {
            val title = renderedDefaultMetadataNode(song.title)
            val layout = metadataTextLayout(title)
            assertEquals(titleLines, layout.lineCount)
            val titleBottom = title.fetchSemanticsNode().boundsInRoot.top + layout.getLineBottom(titleLines - 1)
            val artistTop = renderedDefaultMetadataNode(song.artist).fetchSemanticsNode().boundsInRoot.top
            assertEquals("Artist spacing after a $titleLines-line title", titleArtistGapPx, artistTop - titleBottom, 1f)
        }

        fun downstreamBounds(): Map<String, Rect> {
            fun actionBounds(label: Int) = composeRule.onNodeWithContentDescription(text(label))
                .assertIsDisplayed().fetchSemanticsNode().boundsInRoot
            fun timeBounds(position: Int) = composeRule.onNodeWithText(formatDuration(position), useUnmergedTree = true)
                .assertIsDisplayed().fetchSemanticsNode().boundsInRoot
            return mapOf(
                "utility actions" to actionBounds(R.string.player_open_queues),
                "waveform seek control" to placedProgressBounds(),
                "elapsed time" to timeBounds(20_000),
                "total time" to timeBounds(180_000),
                "play/pause" to actionBounds(R.string.player_play),
                "previous" to actionBounds(R.string.player_previous_song),
                "next" to actionBounds(R.string.player_next_song)
            )
        }

        val layouts = listOf(
            Triple(DpSize(412.dp, 940.dp), ModernLandscapeLayout.BALANCED, DefaultPlayerArrangement.Vertical),
            Triple(DpSize(1200.dp, 720.dp), ModernLandscapeLayout.BALANCED, DefaultPlayerArrangement.Balanced),
            Triple(DpSize(1200.dp, 720.dp), ModernLandscapeLayout.WIDE_WAVEFORM, DefaultPlayerArrangement.WideWaveform)
        )
        for ((viewport, preference, arrangement) in layouts) {
            composeRule.runOnIdle {
                fixture.viewport.value = viewport
                fixture.landscapeLayout.value = preference
                fixture.current.value = shortCurrent
                fixture.previous.value = longPrevious
                fixture.next.value = longNext
                fixture.shuffle.value = false
            }
            val expanded = awaitExpandedSnapshot(fixture, requireLiveArtwork = true)
            assertEquals(arrangement, expanded.arrangement)
            composeRule.runOnIdle { assertFalse(requireNotNull(fixture.liveDefault).usesVerticalScroll) }
            assertNaturalTitleSpacing(shortCurrent, titleLines = 1)
            val baseline = downstreamBounds()
            baseline.values.forEach { assertInside(expanded.frame.boundsInRoot, it) }

            fun assertStable(current: Song, previous: Song, next: Song, titleLines: Int) {
                val rendered = awaitExpandedSnapshot(fixture, requireLiveArtwork = true)
                assertRectNear(expanded.expanded.artwork, rendered.expanded.artwork)
                assertRectNear(expanded.expanded.text, rendered.expanded.text)
                composeRule.runOnIdle {
                    assertEquals(ModernCarouselSongs(current, previous, next), fixture.liveDefault?.carousel?.songs)
                }
                assertNaturalTitleSpacing(current, titleLines)
                for ((name, bounds) in downstreamBounds()) {
                    val before = baseline.getValue(name)
                    assertEquals("$arrangement $name top", before.top, bounds.top, 1f)
                    assertEquals("$arrangement $name height", before.height, bounds.height, 1f)
                }
            }

            // Simulate the UI projection of a shuffle reorder while keeping the current song.
            composeRule.runOnIdle {
                fixture.shuffle.value = true
                fixture.previous.value = shortPrevious
                fixture.next.value = shortNext
            }
            assertStable(shortCurrent, shortPrevious, shortNext, titleLines = 1)

            composeRule.runOnIdle { fixture.current.value = longNext }
            assertStable(longNext, shortPrevious, shortNext, titleLines = 2)
            composeRule.runOnIdle { fixture.current.value = shortCurrent }
            assertStable(shortCurrent, shortPrevious, shortNext, titleLines = 1)

            composeRule.runOnIdle {
                fixture.shuffle.value = false
                fixture.previous.value = longPrevious
                fixture.next.value = longNext
            }
            assertStable(shortCurrent, longPrevious, longNext, titleLines = 1)
        }
    }

    @Test
    fun defaultMorphAnchorsFollowAnInsetHostWithoutReplacingPresentationOwners() {
        val fixture = Fixture(PlayerPresentation.Expanded).apply { miniVisible.value = true }
        composeRule.setContent { fixture.Content() }
        val morph = fixture.morph
        val lyrics = fixture.lyrics
        val endpoints = fixture.endpoints

        fun assertAnchorsInsideHost() {
            val host = composeRule.onNodeWithTag("player-host").fetchSemanticsNode().boundsInRoot
            val artwork = composeRule.onNodeWithTag(ArtworkViewerEntryTag)
                .fetchSemanticsNode().boundsInRoot
            val artist = composeRule.onNode(hasText(fixture.current.value!!.artist) and hasClickAction())
                .fetchSemanticsNode().boundsInRoot
            val playPause = composeRule.onNodeWithContentDescription(text(R.string.player_play))
                .fetchSemanticsNode().boundsInRoot
            assertEquals(host.center.x, artwork.center.x, 1f)
            assertEquals(host.left + fixture.contentPaddingPx, artist.left, 1f)
            assertEquals(host.center.x, playPause.center.x, 1f)
            composeRule.runOnIdle {
                assertSame(morph, fixture.morph)
                assertSame(lyrics, fixture.lyrics)
                assertSame(endpoints, fixture.endpoints)
                assertEquals(1f, fixture.morph.progress, 0f)
                assertEquals(PlayerPresentation.Expanded, fixture.morph.settledPresentation)
                assertTrue(fixture.calls.isEmpty())
            }
        }

        assertAnchorsInsideHost()
        composeRule.runOnIdle {
            fixture.hostStartInset.value = 32.dp
            fixture.hostTopInset.value = 24.dp
            fixture.hostEndInset.value = 16.dp
        }
        assertAnchorsInsideHost()
        composeRule.runOnIdle {
            fixture.hostStartInset.value = 16.dp
            fixture.hostTopInset.value = 12.dp
            fixture.hostEndInset.value = 8.dp
        }
        assertAnchorsInsideHost()
    }

    @Test
    fun railMiniAndContentStayBesideChromeAndSourceDoesNotMoveWhenPlayerExpands() {
        val fixture = Fixture(PlayerPresentation.Collapsed).apply {
            miniVisible.value = true
            adaptiveNavigation.value = true
            shellLayout.value = MusicShellLayout(MusicNavigationMode.Rail,
                MusicShellInsets(left = 12.dp, top = 24.dp, right = 16.dp, bottom = 24.dp))
        }
        composeRule.setContent { fixture.Content() }
        val host = composeRule.onNodeWithTag("player-host").fetchSemanticsNode().boundsInRoot
        val pane = composeRule.onNodeWithTag("body-pane").fetchSemanticsNode().boundsInRoot
        val source = composeRule.runOnIdle { (fixture.endpoints.mini as PlayerBoundsMeasurement.Measured).bounds }
        val generation = composeRule.runOnIdle { fixture.endpoints.layoutFrame!!.generation }
        val home = composeRule.onNodeWithContentDescription(text(R.string.navigation_home))
            .fetchSemanticsNode().boundsInRoot
        val pixelsPerDp = fixture.contentPaddingPx / 16f
        assertEquals(host.left + 110f * pixelsPerDp, pane.left, 1f)
        assertEquals(host.right - 16f * pixelsPerDp, pane.right, 1f)
        assertTrue(home.right < pane.left)
        assertTrue(source.left >= pane.left)
        assertTrue(source.right <= pane.right)
        assertTrue(source.width <= 840f * pixelsPerDp + 1f)
        assertTrue(source.bottom <= host.bottom - 32f * pixelsPerDp + 1f)

        mini(fixture).performClick()
        composeRule.onNodeWithContentDescription(text(R.string.navigation_home)).assertDoesNotExist()
        val artwork = composeRule.onNodeWithTag(ArtworkViewerEntryTag).fetchSemanticsNode().boundsInRoot
        val playPause = composeRule.onNodeWithContentDescription(text(R.string.player_play))
            .fetchSemanticsNode().boundsInRoot
        assertEquals(host.center.x, artwork.center.x, 1f)
        assertEquals(host.center.x, playPause.center.x, 1f)
        composeRule.runOnIdle {
            assertEquals(generation, fixture.endpoints.layoutFrame!!.generation)
            assertEquals(source, (fixture.endpoints.mini as PlayerBoundsMeasurement.Measured).bounds)
            assertEquals(1f, fixture.morph.progress, 0f)
            assertTrue(fixture.calls.isEmpty())
            fixture.morph.collapse()
        }
        mini(fixture).assertExists()
        composeRule.onNodeWithContentDescription(text(R.string.navigation_home)).assertExists()
        composeRule.runOnIdle {
            assertEquals(source, (fixture.endpoints.mini as PlayerBoundsMeasurement.Measured).bounds)
        }
    }

    @Test
    fun shellSwitchesWhileExpandedKeepFullHostAlignmentAndPresentationOwners() {
        val fixture = Fixture(PlayerPresentation.Expanded).apply { miniVisible.value = true }
        composeRule.setContent { fixture.Content() }
        val morph = fixture.morph
        val lyrics = fixture.lyrics
        val endpoints = fixture.endpoints
        for (layout in listOf(
            MusicShellLayout(MusicNavigationMode.Rail),
            MusicShellLayout(),
            MusicShellLayout(MusicNavigationMode.Rail, MusicShellInsets(right = 16.dp, bottom = 24.dp))
        )) {
            val generation = composeRule.runOnIdle { fixture.endpoints.layoutFrame!!.generation }
            composeRule.runOnIdle { fixture.shellLayout.value = layout }
            val host = composeRule.onNodeWithTag("player-host").fetchSemanticsNode().boundsInRoot
            val artwork = composeRule.onNodeWithTag(ArtworkViewerEntryTag).fetchSemanticsNode().boundsInRoot
            assertEquals(host.center.x, artwork.center.x, 1f)
            composeRule.runOnIdle {
                assertSame(morph, fixture.morph)
                assertSame(lyrics, fixture.lyrics)
                assertSame(endpoints, fixture.endpoints)
                assertTrue(fixture.endpoints.layoutFrame!!.generation > generation)
                assertTrue(fixture.endpoints.mini is PlayerBoundsMeasurement.Measured)
                assertEquals(1f, fixture.morph.progress, 0f)
                assertTrue(fixture.calls.isEmpty())
            }
        }
    }

    @Test
    fun shellBoundaryDuringMiniDragKeepsProgressInputOwnershipAndReleaseTarget() {
        val fixture = Fixture(PlayerPresentation.Collapsed).apply {
            miniVisible.value = true
            adaptiveNavigation.value = true
        }
        composeRule.setContent { fixture.Content() }
        composeRule.runOnIdle { fixture.morph.beginDragWithRange(500f) }
        composeRule.runOnIdle { fixture.morph.dragBy(-180f) }
        val progress = composeRule.runOnIdle { fixture.morph.progress }
        composeRule.runOnIdle {
            fixture.shellLayout.value = MusicShellLayout(MusicNavigationMode.Rail)
            fixture.hostEndInset.value = 24.dp
        }
        mini(fixture).assertDoesNotExist() // The composed source yields semantics/input to the morph.
        composeRule.onNodeWithContentDescription(text(R.string.navigation_home)).assertDoesNotExist()
        composeRule.runOnIdle {
            assertEquals(progress, fixture.morph.progress, 0f)
            assertTrue(fixture.morph.isDragging)
            assertTrue(fixture.endpoints.mini is PlayerBoundsMeasurement.Measured)
            assertTrue(fixture.calls.isEmpty())
            fixture.morph.endDrag(0f)
        }
        composeRule.runOnIdle {
            assertEquals(PlayerPresentation.Expanded, fixture.morph.settledPresentation)
            assertEquals(1f, fixture.morph.progress, 0f)
            assertTrue(fixture.calls.isEmpty())
        }
    }

    @Test
    fun balancedDestinationsStayInTheFullInsetHostWithArtworkLeftAndControlsRight() {
        val fixture = tabletFixture().apply {
            observeDefaultMorphGeometry = true
            hostStartInset.value = 32.dp
            hostTopInset.value = 24.dp
            hostEndInset.value = 16.dp
        }
        composeRule.setContent { fixture.Content() }
        val snapshot = assertExpandedGeometry(fixture)
        val host = snapshot.expanded.surface
        val play = composeRule.onNodeWithContentDescription(text(R.string.player_play))
            .fetchSemanticsNode().boundsInRoot
        assertTrue("Exercise a translated host; ${snapshot.description}", host.left > 0f && host.top > 0f)
        assertTrue("Play/pause must be right of host center; ${snapshot.description}", play.center.x > host.center.x)
        assertTrue("Play/pause must be below metadata; ${snapshot.description}", play.top > snapshot.expanded.text.bottom)
        composeRule.runOnIdle {
            assertEquals(DefaultPlayerArrangement.Balanced, fixture.resolvedPlayerLayout!!.arrangement)
            assertEquals(host, (fixture.endpoints.expanded as PlayerBoundsMeasurement.Measured).bounds)
            assertTrue(fixture.endpoints.mini is PlayerBoundsMeasurement.Measured)
            assertEquals(1f, fixture.morph.progress, 0f)
            assertTrue(fixture.calls.isEmpty())
            assertTrue(fixture.seeks.isEmpty())
        }
    }

    @Test
    fun sameSizeAppearanceArrangementSwitchKeepsOwnersAndRefreshesMeasuredAnchors() {
        val fixture = tabletFixture().apply { viewport.value = DpSize(1200.dp, 450.dp) }
        composeRule.setContent { fixture.Content() }
        val morph = fixture.morph
        val lyrics = fixture.lyrics
        val endpoints = fixture.endpoints
        val host = composeRule.onNodeWithTag("player-host").fetchSemanticsNode().boundsInRoot
        val generation = composeRule.runOnIdle {
            assertEquals(DefaultPlayerArrangement.Balanced, fixture.resolvedPlayerLayout!!.arrangement)
            endpoints.layoutFrame!!.generation
        }
        composeRule.runOnIdle { fixture.appearance.value = tallerPlayerAppearance() }
        composeRule.runOnIdle {
            assertEquals(DefaultPlayerArrangement.Vertical, fixture.resolvedPlayerLayout!!.arrangement)
            assertSame(morph, fixture.morph)
            assertSame(lyrics, fixture.lyrics)
            assertSame(endpoints, fixture.endpoints)
            assertTrue(endpoints.layoutFrame!!.generation > generation)
            assertTrue(endpoints.mini is PlayerBoundsMeasurement.Measured)
            assertEquals(1f, morph.progress, 0f)
            assertEquals(PlayerPresentation.Expanded, morph.settledPresentation)
            assertTrue(fixture.calls.isEmpty())
            assertTrue(fixture.seeks.isEmpty())
        }
        assertEquals(host, composeRule.onNodeWithTag("player-host").fetchSemanticsNode().boundsInRoot)
        composeRule.runOnIdle { fixture.appearance.value = ModernPlayerAppearance.Default }
        val artwork = composeRule.onNodeWithTag(ArtworkViewerEntryTag).fetchSemanticsNode().boundsInRoot
        val play = composeRule.onNodeWithContentDescription(text(R.string.player_play))
            .fetchSemanticsNode().boundsInRoot
        assertTrue(artwork.center.x < host.center.x)
        assertTrue(play.center.x > host.center.x)
        composeRule.runOnIdle {
            assertEquals(DefaultPlayerArrangement.Balanced, fixture.resolvedPlayerLayout!!.arrangement)
            assertSame(morph, fixture.morph)
            assertTrue(fixture.calls.isEmpty())
        }
    }

    @Test
    fun arrangementSwitchDuringDragKeepsProgressAndAllowsReversalWithoutTransportCommands() {
        val fixture = tabletFixture(PlayerPresentation.Collapsed).apply {
            viewport.value = DpSize(1200.dp, 450.dp)
        }
        composeRule.setContent { fixture.Content() }
        val morph = fixture.morph
        val lyrics = fixture.lyrics
        val endpoints = fixture.endpoints
        composeRule.runOnIdle {
            morph.beginDragWithRange(500f)
            morph.dragBy(-220f)
        }
        val progress = composeRule.runOnIdle { morph.progress }
        val generation = composeRule.runOnIdle { endpoints.layoutFrame!!.generation }
        composeRule.runOnIdle { fixture.appearance.value = tallerPlayerAppearance() }
        mini(fixture).assertDoesNotExist()
        composeRule.onNodeWithContentDescription(text(R.string.navigation_home)).assertDoesNotExist()
        composeRule.runOnIdle {
            assertEquals(DefaultPlayerArrangement.Vertical, fixture.resolvedPlayerLayout!!.arrangement)
            assertSame(morph, fixture.morph)
            assertSame(lyrics, fixture.lyrics)
            assertSame(endpoints, fixture.endpoints)
            assertEquals(progress, morph.progress, 0f)
            assertTrue(morph.isDragging)
            assertTrue(endpoints.layoutFrame!!.generation > generation)
            assertTrue(endpoints.mini is PlayerBoundsMeasurement.Measured)
            // Reverse the existing captured drag, rather than starting a new controller.
            morph.dragBy(160f)
        }
        composeRule.runOnIdle {
            assertTrue(morph.progress < progress)
            morph.endDrag(0f)
        }
        mini(fixture).assertExists()
        composeRule.runOnIdle {
            assertEquals(PlayerPresentation.Collapsed, morph.settledPresentation)
            assertEquals(0f, morph.progress, 0f)
            assertTrue(fixture.calls.isEmpty())
            assertTrue(fixture.seeks.isEmpty())
        }
        mini(fixture).performClick()
        composeRule.runOnIdle {
            assertEquals(PlayerPresentation.Expanded, morph.settledPresentation)
            assertEquals(1f, morph.progress, 0f)
            assertSame(morph, fixture.morph)
            assertTrue(fixture.calls.isEmpty())
        }
    }

    @Test
    fun balancedLongMetadataAndLargeControlsRemainContainedAndUseExistingActionSinks() {
        val fixture = tabletFixture().apply {
            observeDefaultMorphGeometry = true
            viewport.value = DpSize(1200.dp, 760.dp)
            fontScale.value = 1.25f
            appearance.value = tallerPlayerAppearance()
            current.value = songs[1].copy(
                title = "A long title that wraps while retaining the existing metadata renderer ".repeat(3),
                artist = "An unusually long artist name with several collaborators ".repeat(3),
                album = "An unusually long album name with edition information ".repeat(3)
            )
        }
        composeRule.setContent { fixture.Content() }
        val snapshot = assertExpandedGeometry(fixture)
        val host = snapshot.expanded.surface
        for (description in listOf(R.string.player_play, R.string.player_previous_song,
            R.string.player_next_song, R.string.player_shuffle_off, R.string.player_repeat_off,
            R.string.player_open_queues, R.string.player_more_actions)) {
            assertInside(host, composeRule.onNodeWithContentDescription(text(description))
                .fetchSemanticsNode().boundsInRoot)
        }
        val seek = composeRule.onNode(SemanticsMatcher.keyIsDefined(SemanticsActions.SetProgress))
        assertInside(host, seek.fetchSemanticsNode().boundsInRoot)
        seek.performSemanticsAction(SemanticsActions.SetProgress) { it(90_000f) }
        for (description in listOf(R.string.player_play, R.string.player_open_queues,
            R.string.player_more_actions, R.string.player_shuffle_off, R.string.player_repeat_off,
            R.string.player_next_song)) {
            composeRule.onNodeWithContentDescription(text(description)).performClick()
        }
        composeRule.runOnIdle {
            assertEquals(DefaultPlayerArrangement.Balanced, fixture.resolvedPlayerLayout!!.arrangement)
            assertEquals(listOf(90_000), fixture.seeks)
            assertEquals(listOf("play-pause", "queue", "more", "shuffle", "repeat", "next"), fixture.calls)
        }
    }

    @Test
    fun sharedPresentationRetainsSingleMorphOwnersAndCompleteDestinationsAcrossRecipes() {
        val fixture = tabletFixture().apply { observeDefaultMorphGeometry = true }
        composeRule.setContent { fixture.Content() }
        assertExpandedGeometry(fixture)
        val morph = fixture.morph
        val lyrics = fixture.lyrics
        val endpoints = fixture.endpoints
        val carousel = rememberedCarouselState(fixture.playerComposition)
        val originalSong = fixture.current.value
        for (preset in ModernAppearancePreset.entries) {
            for (landscape in ModernLandscapeLayout.entries) {
                composeRule.runOnIdle {
                    fixture.appearance.value = preset.appearance()
                    fixture.landscapeLayout.value = landscape
                }
                assertExpandedGeometry(fixture, if (landscape == ModernLandscapeLayout.WIDE_WAVEFORM)
                    DefaultPlayerArrangement.WideWaveform else DefaultPlayerArrangement.Balanced)
                composeRule.onAllNodesWithTag(ArtworkViewerEntryTag).assertCountEquals(1)
                composeRule.onAllNodesWithContentDescription(text(R.string.player_play)).assertCountEquals(1)
                composeRule.onAllNodes(hasText(originalSong!!.title)).assertCountEquals(1)
                composeRule.runOnIdle {
                    assertSame(morph, fixture.morph)
                    assertSame(lyrics, fixture.lyrics)
                    assertSame(endpoints, fixture.endpoints)
                    assertSame(carousel, rememberedCarouselState(fixture.playerComposition))
                    assertSame(originalSong, fixture.current.value)
                    assertEquals(1f, morph.progress, 0f)
                    assertTrue(fixture.calls.isEmpty())
                    assertTrue(fixture.seeks.isEmpty())
                }
            }
        }
    }

    @Test
    fun balancedCarouselKeepsArtworkAndMetadataOnTheSameCurrentTrack() {
        val fixture = tabletFixture()
        composeRule.setContent { fixture.Content() }
        composeRule.onNodeWithTag(ArtworkViewerEntryTag).performTouchInput {
            swipeLeft(durationMillis = 350)
        }
        composeRule.runOnIdle {
            assertEquals(listOf("next"), fixture.calls)
            fixture.current.value = fixture.songs.last()
            fixture.previous.value = fixture.songs[1]
            fixture.next.value = null
        }
        composeRule.onNode(hasText(fixture.current.value!!.artist) and hasClickAction()).performClick()
        composeRule.onNodeWithTag(ArtworkViewerEntryTag).performClick()
        composeRule.runOnIdle {
            assertSame(fixture.current.value, fixture.openedArtists.single())
            assertSame(fixture.current.value, fixture.artworks.single())
        }
        composeRule.onNodeWithTag(ArtworkViewerEntryTag).performTouchInput {
            swipeRight(durationMillis = 350)
        }
        composeRule.runOnIdle {
            assertEquals(listOf("next", "previous"), fixture.calls)
            assertTrue(fixture.seeks.isEmpty())
        }
    }

    @Test
    fun shortVerticalFallbackScrollsPersistentMorphContentWithoutShrinkingItOrDispatchingPlayback() {
        val fixture = tabletFixture().apply { viewport.value = DpSize(1200.dp, 380.dp) }
        composeRule.setContent { fixture.Content() }
        val artworkBefore = composeRule.onNodeWithTag(ArtworkViewerEntryTag).fetchSemanticsNode()
        val artworkWidth = artworkBefore.size.width
        val artworkTop = artworkBefore.positionInRoot.y
        composeRule.runOnIdle {
            assertEquals(DefaultPlayerArrangement.Vertical, fixture.resolvedPlayerLayout!!.arrangement)
            assertTrue(fixture.resolvedPlayerLayout!!.scrollVertical)
            assertTrue(fixture.calls.isEmpty())
            assertTrue(fixture.seeks.isEmpty())
        }

        // Use the real scroll state's accessibility action: it isolates scroll geometry from the
        // artwork's carousel and the player's vertical collapse/lyrics gesture recognizers.
        composeRule.onNode(hasScrollAction()).performSemanticsAction(SemanticsActions.ScrollBy) {
            it(0f, 10_000f)
        }
        val artworkAfter = composeRule.onNodeWithTag(ArtworkViewerEntryTag).fetchSemanticsNode()
        assertEquals(artworkWidth, artworkAfter.size.width)
        assertTrue("Artwork must follow scroll instead of retaining its old morph position",
            artworkAfter.positionInRoot.y < artworkTop)
        val host = composeRule.onNodeWithTag("player-host").fetchSemanticsNode().boundsInRoot
        val play = composeRule.onNodeWithContentDescription(text(R.string.player_play))
        val seek = composeRule.onNode(SemanticsMatcher.keyIsDefined(SemanticsActions.SetProgress))
        assertInside(host, play.fetchSemanticsNode().boundsInRoot)
        assertInside(host, seek.fetchSemanticsNode().boundsInRoot)
        composeRule.runOnIdle {
            assertTrue("Scrolling must not issue transport callbacks", fixture.calls.isEmpty())
            assertTrue("Scrolling must not issue a seek", fixture.seeks.isEmpty())
            assertEquals(1f, fixture.morph.progress, 0f)
        }
        play.performClick()
        seek.performSemanticsAction(SemanticsActions.SetProgress) { it(60_000f) }
        composeRule.runOnIdle {
            assertEquals(listOf("play-pause"), fixture.calls)
            assertEquals(listOf(60_000), fixture.seeks)
        }
    }

    @Test
    @OptIn(ExperimentalTestApi::class)
    fun wideWaveformUsesLowerFullHostProgressAndEveryExistingSeekbarStyle() {
        val fixture = tabletFixture().apply {
            observeDefaultMorphGeometry = true
            hostStartInset.value = 32.dp
            hostTopInset.value = 24.dp
            hostEndInset.value = 16.dp
            playerInsets.value = DefaultPlayerInsets(16.dp, 20.dp, 12.dp, 24.dp)
            progress.value = PlaybackProgressUiState(currentPosition = 60_000, duration = 180_000)
        }
        composeRule.setContent { fixture.Content() }
        val balanced = assertExpandedGeometry(fixture)
        val balancedProgress = placedProgressBounds()
        composeRule.runOnIdle { fixture.landscapeLayout.value = ModernLandscapeLayout.WIDE_WAVEFORM }
        for (style in ModernSeekbarStyle.entries) {
            composeRule.runOnIdle {
                fixture.appearance.value = fixture.appearance.value.copy(seekbar =
                    fixture.appearance.value.seekbar.copy(style = style, waveformDensity = ModernWaveformDensity.SPARSE))
            }
            val snapshot = assertExpandedGeometry(fixture, DefaultPlayerArrangement.WideWaveform)
            val progress = placedProgressBounds()
            val description = "style=$style progress=$progress; ${snapshot.description}"
            assertInside(snapshot.expanded.surface, progress)
            val host = snapshot.expanded.surface
            val density = snapshot.frame.density
            val foreground = Rect(host.left + 32f * density, host.top + 32f * density,
                host.right - 28f * density, host.bottom - 36f * density)
            assertInside(foreground, snapshot.expanded.artwork)
            assertInside(foreground, snapshot.expanded.text)
            assertInside(foreground, snapshot.expanded.playPause)
            assertInside(foreground, progress)
            assertEquals("Lower progress fills usable foreground; $description", foreground.left, progress.left, 1f)
            assertEquals("Lower progress fills usable foreground; $description", foreground.right, progress.right, 1f)
            assertTrue(description, progress.top > snapshot.expanded.artwork.bottom)
            assertTrue(description, progress.top > snapshot.expanded.playPause.bottom)
            assertTrue(description, progress.top > snapshot.expanded.text.bottom)
            assertTrue(description, progress.left < snapshot.expanded.artwork.right)
            assertTrue(description, progress.right > snapshot.expanded.text.left)
            assertTrue(description, progress.width > balancedProgress.width)
            assertTrue(description, progress.width > snapshot.expanded.text.width)
            assertTrue(description, snapshot.frame.generation > balanced.frame.generation)
            for (time in listOf(formatDuration(60_000), formatDuration(180_000))) {
                val label = composeRule.onNodeWithText(time, useUnmergedTree = true)
                    .fetchSemanticsNode().layoutInfo.coordinates.boundsInRoot()
                assertInside(snapshot.expanded.surface, label)
                assertTrue("Time must follow the track: label=$label; $description", label.top >= progress.bottom)
            }
            val seek = composeRule.onNode(SemanticsMatcher.keyIsDefined(SemanticsActions.SetProgress), useUnmergedTree = true)
            assertEquals(60_000f, seek.fetchSemanticsNode().config[SemanticsProperties.ProgressBarRangeInfo].current, 0f)
            seek.performSemanticsAction(SemanticsActions.SetProgress) { it(90_000f) }
            seek.performSemanticsAction(SemanticsActions.RequestFocus) { it() }
            seek.performKeyInput { pressKey(Key.DirectionRight) }
        }
        composeRule.runOnIdle {
            assertEquals(ModernSeekbarStyle.entries.size * 2, fixture.seeks.size)
            fixture.seeks.chunked(2).forEach { requests ->
                assertEquals(90_000, requests[0])
                assertTrue("Right-arrow seeking must advance from 60 seconds: $requests", requests[1] > 60_000)
            }
            assertEquals(60_000, fixture.progress.value.currentPosition)
            assertTrue(fixture.calls.isEmpty())
        }
    }

    @Test
    fun widePreferenceSwitchAndFallbackKeepCurrentSnapshotOwnersAndPosition() {
        val fixture = tabletFixture().apply { observeDefaultMorphGeometry = true }
        composeRule.setContent { fixture.Content() }
        val initial = assertExpandedGeometry(fixture)
        val morph = fixture.morph
        val lyrics = fixture.lyrics
        val endpoints = fixture.endpoints
        val song = fixture.current.value
        val progress = fixture.progress.value
        val carousel = rememberedCarouselState(fixture.playerComposition)
        composeRule.runOnIdle { fixture.landscapeLayout.value = ModernLandscapeLayout.WIDE_WAVEFORM }
        val wide = assertExpandedGeometry(fixture, DefaultPlayerArrangement.WideWaveform)
        assertTrue(wide.frame.generation > initial.frame.generation)
        composeRule.runOnIdle { fixture.viewport.value = DpSize(1200.dp, 440.dp) }
        assertExpandedGeometry(fixture) // Insufficient room below the upper row: Balanced fallback.
        composeRule.runOnIdle { fixture.viewport.value = DpSize(412.dp, 850.dp) }
        composeRule.runOnIdle {
            assertEquals(DefaultPlayerArrangement.Vertical, fixture.resolvedPlayerLayout!!.arrangement)
            assertEquals(ModernLandscapeLayout.WIDE_WAVEFORM, fixture.landscapeLayout.value)
        }
        val portraitGeneration = composeRule.runOnIdle { fixture.endpoints.layoutFrame!!.generation }
        composeRule.runOnIdle { fixture.landscapeLayout.value = ModernLandscapeLayout.BALANCED }
        composeRule.runOnIdle { assertEquals(portraitGeneration, fixture.endpoints.layoutFrame!!.generation) }
        composeRule.runOnIdle { fixture.landscapeLayout.value = ModernLandscapeLayout.WIDE_WAVEFORM }
        composeRule.runOnIdle { assertEquals(portraitGeneration, fixture.endpoints.layoutFrame!!.generation) }
        composeRule.runOnIdle { fixture.viewport.value = DpSize(1200.dp, 720.dp) }
        assertExpandedGeometry(fixture, DefaultPlayerArrangement.WideWaveform)
        composeRule.runOnIdle {
            assertSame(morph, fixture.morph)
            assertSame(lyrics, fixture.lyrics)
            assertSame(endpoints, fixture.endpoints)
            assertSame(carousel, rememberedCarouselState(fixture.playerComposition))
            assertSame(song, fixture.current.value)
            assertEquals(progress, fixture.progress.value)
            assertEquals(1f, morph.progress, 0f)
            assertTrue(fixture.calls.isEmpty())
            assertTrue(fixture.seeks.isEmpty())
        }
        // Even while lyrics owns the presentation, changing arrangement must not close it.
        composeRule.runOnIdle { fixture.lyrics.openLyrics() }
        composeRule.runOnIdle { fixture.landscapeLayout.value = ModernLandscapeLayout.BALANCED }
        composeRule.runOnIdle { assertTrue(fixture.lyricsVisible.value) }
        composeRule.runOnIdle { fixture.lyrics.snapToExpanded() }
        assertExpandedGeometry(fixture)
    }

    @Test
    fun wideSwitchDuringMorphKeepsDragReversalAndTheNextExpansion() {
        val fixture = tabletFixture(PlayerPresentation.Collapsed)
        composeRule.setContent { fixture.Content() }
        val morph = fixture.morph
        composeRule.runOnIdle { morph.beginDragWithRange(500f); morph.dragBy(-220f) }
        val progress = composeRule.runOnIdle { morph.progress }
        val generation = composeRule.runOnIdle { fixture.endpoints.layoutFrame!!.generation }
        composeRule.runOnIdle { fixture.landscapeLayout.value = ModernLandscapeLayout.WIDE_WAVEFORM }
        mini(fixture).assertDoesNotExist()
        composeRule.runOnIdle {
            assertEquals(DefaultPlayerArrangement.WideWaveform, fixture.resolvedPlayerLayout!!.arrangement)
            assertEquals(progress, morph.progress, 0f)
            assertTrue(morph.isDragging)
            assertTrue(fixture.endpoints.layoutFrame!!.generation > generation)
            morph.dragBy(160f)
        }
        composeRule.runOnIdle { morph.endDrag(0f) }
        mini(fixture).performClick()
        composeRule.runOnIdle {
            assertSame(morph, fixture.morph)
            assertEquals(PlayerPresentation.Expanded, morph.settledPresentation)
            assertEquals(1f, morph.progress, 0f)
            assertTrue(fixture.calls.isEmpty())
            assertTrue(fixture.seeks.isEmpty())
        }
    }

    @Test
    fun wideLongMetadataLargeControlsAndTallTracksRetainActionsAndTrackTargets() {
        // The long artist must exist in the library as well as the current-song presentation;
        // production intentionally offers no artist navigation for an absent library artist.
        val fixture = tabletFixture(transformSong = { song ->
            if (song.id == 2L) song.copy(title = "Long title with several words ".repeat(8),
                artist = "Artist and collaborators ".repeat(6), album = "Album edition ".repeat(6))
            else song
        }).apply {
            observeDefaultMorphGeometry = true
            landscapeLayout.value = ModernLandscapeLayout.WIDE_WAVEFORM
            viewport.value = DpSize(1200.dp, 760.dp)
            fontScale.value = 1.25f
            appearance.value = tallerPlayerAppearance()
        }
        composeRule.setContent { fixture.Content() }
        for (size in ModernWaveformSize.entries) {
            composeRule.runOnIdle { fixture.appearance.value = fixture.appearance.value.copy(
                seekbar = fixture.appearance.value.seekbar.copy(style = ModernSeekbarStyle.WAVEFORM_PEAKS,
                    waveformSize = size, waveformDensity = ModernWaveformDensity.SPARSE)) }
            val snapshot = assertExpandedGeometry(fixture, DefaultPlayerArrangement.WideWaveform)
            val seek = placedProgressBounds()
            assertInside(snapshot.expanded.surface, seek)
            assertTrue(snapshot.description, seek.top > snapshot.expanded.artwork.bottom)
            for (description in listOf(R.string.player_play, R.string.player_previous_song,
                R.string.player_next_song, R.string.player_shuffle_off, R.string.player_repeat_off,
                R.string.player_open_queues, R.string.player_more_actions)) {
                val bounds = composeRule.onNodeWithContentDescription(text(description)).fetchSemanticsNode().boundsInRoot
                assertInside(snapshot.expanded.surface, bounds)
                assertTrue("Upper control overlaps progress: $bounds seek=$seek; ${snapshot.description}", bounds.bottom < seek.top)
            }
        }
        // A merged host can contain this text and a no-op click. Require the intended action,
        // independently of the actual metadata geometry checked above.
        val artistLabel = text(R.string.library_search_go_artist)
        val albumLabel = text(R.string.player_open_current_album)
        composeRule.onNode(hasText(fixture.current.value!!.artist) and
            SemanticsMatcher("Current artist navigation action") {
                it.config.getOrNull(SemanticsActions.OnClick)?.label == artistLabel
            }).performClick()
        composeRule.onNode(hasText(fixture.current.value!!.album) and
            SemanticsMatcher("Current album navigation action") {
                it.config.getOrNull(SemanticsActions.OnClick)?.label == albumLabel
            }).performClick()
        composeRule.onNodeWithTag(ArtworkViewerEntryTag).performClick()
        for (description in listOf(R.string.player_play, R.string.player_open_queues, R.string.player_more_actions,
            R.string.player_shuffle_off, R.string.player_repeat_off, R.string.player_next_song)) {
            composeRule.onNodeWithContentDescription(text(description)).performClick()
        }
        composeRule.runOnIdle {
            assertEquals(listOf("play-pause", "queue", "more", "shuffle", "repeat", "next"), fixture.calls)
            assertEquals("Artist navigation must dispatch exactly once", 1, fixture.openedArtists.size)
            assertSame(fixture.current.value, fixture.openedArtists.single())
            assertEquals("Album navigation must dispatch exactly once", 1, fixture.openedAlbums.size)
            assertSame(fixture.current.value, fixture.openedAlbums.single())
            assertEquals("Artwork navigation must dispatch exactly once", 1, fixture.artworks.size)
            assertSame(fixture.current.value, fixture.artworks.single())
            fixture.current.value = fixture.songs.last()
            fixture.previous.value = fixture.songs[1]
            fixture.next.value = null
        }
        assertExpandedGeometry(fixture, DefaultPlayerArrangement.WideWaveform)
        composeRule.onNodeWithTag(ArtworkViewerEntryTag).performTouchInput { swipeRight(durationMillis = 350) }
        composeRule.runOnIdle {
            assertEquals("previous", fixture.calls.last())
            assertEquals(7, fixture.calls.size)
            assertTrue(fixture.seeks.isEmpty())
        }
    }

    @Test
    fun wideSeekDisposalCancelsDirectScrubAndTheNextGestureCommitsOnce() {
        val fixture = tabletFixture().apply { landscapeLayout.value = ModernLandscapeLayout.WIDE_WAVEFORM }
        val environment = DirectSeekGestureEnvironment({ DirectScrubAuthority(true, 1, 0, true) }, {})
        composeRule.setContent {
            CompositionLocalProvider(LocalDirectSeekGestureEnvironment provides environment) { fixture.Content() }
        }
        fun seek() = composeRule.onNode(SemanticsMatcher.keyIsDefined(SemanticsActions.SetProgress), useUnmergedTree = true)
        seek().performTouchInput { down(center); moveTo(Offset(width * 0.8f, centerY)) }
        composeRule.runOnIdle {
            assertTrue(fixture.seeks.isEmpty())
            fixture.landscapeLayout.value = ModernLandscapeLayout.BALANCED
        }
        seek().performTouchInput { up() }
        composeRule.runOnIdle { assertTrue(fixture.seeks.isEmpty()) }
        seek().performTouchInput { click(center) }
        composeRule.runOnIdle {
            assertEquals(1, fixture.seeks.size)
            assertTrue(fixture.seeks.single() in 60_000..120_000)
            assertTrue(fixture.calls.isEmpty())
        }
    }

    @OptIn(ExperimentalTestApi::class)
    private fun assertAdvancePalettePixel(tag: String, expected: Color, pointInRoot: Offset) {
        val node = composeRule.onNodeWithTag(tag, useUnmergedTree = true)
        val bounds = node.fetchSemanticsNode().boundsInRoot
        val pixels = node.captureToImage().toPixelMap()
        val x = (pointInRoot.x - bounds.left).toInt().coerceIn(0, pixels.width - 1)
        val y = (pointInRoot.y - bounds.top).toInt().coerceIn(0, pixels.height - 1)
        val actual = pixels[x, y]
        assertEquals("Red in $tag", expected.red, actual.red, .06f)
        assertEquals("Green in $tag", expected.green, actual.green, .06f)
        assertEquals("Blue in $tag", expected.blue, actual.blue, .06f)
    }

    private fun assertAdvanceSelectedRowColor(tag: String, expected: Color) {
        val bounds = composeRule.onNodeWithTag(tag, useUnmergedTree = true).fetchSemanticsNode().boundsInRoot
        assertAdvancePalettePixel(tag, expected, Offset(bounds.left + 1f, bounds.center.y))
    }

    private fun assertAdvancePaletteFraction(tag: String, expected: Color, x: Float, y: Float) {
        val bounds = composeRule.onNodeWithTag(tag, useUnmergedTree = true).fetchSemanticsNode().boundsInRoot
        assertAdvancePalettePixel(tag, expected, Offset(bounds.left + bounds.width * x, bounds.top + bounds.height * y))
    }

    private fun assertAdvanceTextColor(tag: String, expected: Color) {
        // At the fixture's 0.25 density, glyphs may contain only antialiased pixels. Assert the
        // actual displayed Text's current paint color exactly, independently of glyph coverage.
        val layouts = mutableListOf<TextLayoutResult>()
        composeRule.onNodeWithTag(tag, useUnmergedTree = true).assertIsDisplayed()
            .performSemanticsAction(SemanticsActions.GetTextLayoutResult) { getLayout ->
                assertTrue("Expected a current text layout in $tag", getLayout(layouts))
            }
        assertEquals("Expected one text layout in $tag", 1, layouts.size)
        assertEquals("Expected the current text color in $tag", expected, layouts.single().layoutInput.style.color)
    }

    private data class AdvanceSnapshot(
        val owner: PocketAdvancePlayerMorphBounds,
        val frame: PlayerMorphLayoutFrame,
        val mini: PocketAdvanceMorphGeometry,
        val expanded: PocketAdvanceMorphGeometry
    )

    private fun assertAdvanceBrowseEdgeReveal(
        listTag: String,
        listState: LazyListState,
        rowTag: (Int) -> String,
        select: (Int) -> Unit
    ) {
        composeRule.onNodeWithTag(listTag, useUnmergedTree = true).performScrollToIndex(10)
        composeRule.runOnIdle { select(10) }
        val unchanged = composeRule.runOnIdle { listState.firstVisibleItemIndex to listState.firstVisibleItemScrollOffset }
        advanceControl("pocketAdvanceDown")
        composeRule.onNodeWithTag(rowTag(11), useUnmergedTree = true).assertIsSelected().assertIsDisplayed()
        composeRule.runOnIdle {
            assertEquals("A fully visible adjacent row must not move $listTag", unchanged,
                listState.firstVisibleItemIndex to listState.firstVisibleItemScrollOffset)
        }
        val bottom = composeRule.runOnIdle {
            val info = listState.layoutInfo
            info.visibleItemsInfo.last { it.offset >= info.viewportStartOffset && it.offset + it.size <= info.viewportEndOffset }.index
        }
        composeRule.runOnIdle { select(bottom) }
        var selected = bottom
        for ((tag, step) in listOf("pocketAdvanceDown" to 1, "pocketAdvanceUp" to -1)) {
            if (step < 0) {
                selected = composeRule.runOnIdle {
                    val info = listState.layoutInfo
                    info.visibleItemsInfo.first { it.offset >= info.viewportStartOffset }.index
                }
                composeRule.runOnIdle { select(selected) }
            }
            repeat(4) {
                val before = composeRule.runOnIdle {
                    val info = listState.layoutInfo
                    val stride = info.visibleItemsInfo.first().size + info.mainAxisItemSpacing
                    val nextIndex = selected + step
                    val anchor = info.visibleItemsInfo.firstOrNull { it.index == nextIndex }
                        ?: if (step > 0) info.visibleItemsInfo.last() else info.visibleItemsInfo.first()
                    val start = anchor.offset + (nextIndex - anchor.index) * stride
                    val required = when {
                        start < info.viewportStartOffset -> start - info.viewportStartOffset
                        start + anchor.size > info.viewportEndOffset -> start + anchor.size - info.viewportEndOffset
                        else -> 0
                    }
                    Triple(listState.firstVisibleItemIndex * stride + listState.firstVisibleItemScrollOffset, stride, required)
                }
                advanceControl(tag)
                selected += step
                composeRule.onNodeWithTag(rowTag(selected), useUnmergedTree = true).assertIsSelected().assertIsDisplayed()
                composeRule.runOnIdle {
                    val info = listState.layoutInfo
                    val after = listState.firstVisibleItemIndex * before.second + listState.firstVisibleItemScrollOffset
                    val displacement = after - before.first
                    assertEquals("Reveal only row pixels outside $listTag", before.third.toFloat(), displacement.toFloat(), 1f)
                    assertTrue("An edge reveal must move in the selection direction", displacement * step > 0)
                    assertTrue("An adjacent move must never jump a page", displacement in (-before.second - 1)..(before.second + 1))
                    val row = info.visibleItemsInfo.single { it.index == selected }
                    assertTrue("The whole selected row must be visible in $listTag", row.offset >= info.viewportStartOffset &&
                        row.offset + row.size <= info.viewportEndOffset)
                }
            }
        }
    }

    private fun advanceAlbumGroups(songs: List<Song>,
        sort: LibrarySortState = LibrarySortState(LibrarySortOption.TITLE, LibrarySortDirection.ASCENDING)) =
        sortedLibraryAlbumGroups(songs, sort)

    private fun advanceAlbumLibrary(albumCount: Int, tracksPerAlbum: Int, multiDisc: Boolean = false): List<Song> =
        (1..albumCount).flatMap { album -> (1..tracksPerAlbum).map { track ->
            val id = ((album - 1) * tracksPerAlbum + track).toLong()
            val disc = if (multiDisc && album == 1 && track > (tracksPerAlbum + 1) / 2) 2 else 1
            val folder = "/music/archive/record-$album" + if (multiDisc && album == 1) "/disc-$disc" else ""
            Song(id, "Archive track $id", "Performer $album", "Record " + album.toString().padStart(2, '0'),
                if (disc == 2) track - (tracksPerAlbum + 1) / 2 else track, 180_000L,
                Uri.parse("content://media/external/audio/media/$id"), "$folder/$id.flac", folder, null,
                albumArtist = "Archive Artist $album", volumeName = "external_primary", discNumber = disc)
        } }

    private fun albumRowTag(album: LibraryAlbumGroup) = "pocketAdvanceAlbumRow:" + album.key
    private fun albumArtTag(album: LibraryAlbumGroup) = "pocketAdvanceAlbumArtwork:" + album.key
    private fun albumTrackTag(song: Song) = "pocketAdvanceAlbumTrack:" + song.stableUiKey()
    private fun openAdvanceAlbums() {
        advanceControl("pocketAdvanceStart")
        repeat(3) { advanceControl("pocketAdvanceDown") }
        advanceControl("pocketAdvanceNext")
    }

    private fun advanceArtistGroups(
        songs: List<Song>,
        sortState: LibrarySortState = LibrarySortState(LibrarySortOption.NAME, LibrarySortDirection.ASCENDING)
    ): List<LibraryArtistGroup> = sortedLibraryArtistGroups(songs, sortState)

    private fun advanceArtistTag(group: LibraryArtistGroup): String = "pocketAdvanceArtistRow:" + group.key
    private fun advanceArtistSongTag(song: Song): String = "pocketAdvanceArtistSong:" + song.stableUiKey()

    private fun advanceArtistLibrary(artistCount: Int, songsPerArtist: Int): List<Song> =
        (1..artistCount).flatMap { artistIndex ->
            (1..songsPerArtist).map { track ->
                val id = ((artistIndex - 1) * songsPerArtist + track).toLong()
                Song(id, "Track " + (songsPerArtist - track).toString().padStart(2, '0'),
                    "Artist " + artistIndex.toString().padStart(2, '0'), "Album", track, 180_000L,
                    Uri.parse("content://media/external/audio/media/$id"), "/music/session3d/$id.mp3", "/music/session3d", null)
            }
        }

    private fun openAdvanceArtists() {
        advanceControl("pocketAdvanceStart")
        advanceControl("pocketAdvanceDown")
        advanceControl("pocketAdvanceDown")
        advanceControl("pocketAdvanceNext")
        composeRule.onNodeWithTag("pocketAdvanceArtists", useUnmergedTree = true).assertExists()
    }

    private fun beginAdvanceHold(tag: String): Rect {
        // The clock may have been paused immediately after a click changed Root to Songs.
        // Install that page's pointer handler before down; a later frame cannot replay the event.
        composeRule.mainClock.advanceTimeByFrame()
        composeRule.waitForIdle()
        val target = composeRule.onNodeWithTag(tag, useUnmergedTree = true).fetchSemanticsNode().boundsInRoot
        composeRule.onRoot().performTouchInput { down(target.center) }
        // Establish the repeat coroutine's first frame before advancing its delay.
        composeRule.mainClock.advanceTimeByFrame()
        return target
    }

    private fun assertAdvanceSongIndex(fixture: Fixture, songs: List<Song>, index: Int) {
        composeRule.runOnIdle {
            assertEquals(PocketAdvanceBrowserPage.Songs, fixture.advanceNavigation.browserPage)
            assertEquals(songs[index].stableUiKey(), fixture.advanceNavigation.selectedSongKey)
            assertEquals(index, fixture.advanceNavigation.selectedSongIndex(songs.map(Song::stableUiKey)))
            assertTrue(fixture.songSelections.isEmpty())
            assertTrue(fixture.calls.isEmpty()); assertTrue(fixture.seeks.isEmpty())
        }
    }

    private fun advanceSongTag(song: Song): String = "pocketAdvanceSong:${song.stableUiKey()}"

    private fun advanceLibrarySongs(count: Int): List<Song> = (1..count).map { index ->
        Song(index.toLong(), "Song ${count - index}", "Artist $index", "Album", index, 180_000L,
            Uri.parse("content://media/external/audio/media/$index"), "/music/session3c/$index.mp3", "/music/session3c", null)
    }

    private fun openAdvanceSongs() {
        advanceControl("pocketAdvanceStart")
        advanceControl("pocketAdvanceDown")
        advanceControl("pocketAdvanceNext")
    }

    private fun advanceControl(tag: String) {
        composeRule.onNodeWithTag(tag).performTouchInput { click() }
    }

    private fun collapseAdvanceThroughHeader() {
        val action = composeRule.onNodeWithTag("pocketAdvanceHeader", useUnmergedTree = true).fetchSemanticsNode()
            .config[SemanticsActions.CustomActions].single { it.label == text(R.string.player_collapse) }
        composeRule.runOnIdle { assertTrue(action.action()) }
    }

    private fun advanceFixture() = tabletFixture(PlayerPresentation.Collapsed).apply {
        theme.value = PlayerTheme.CLASSIC_WHEEL
        deviceKind.value = PlayerDeviceKind.TABLET
        tabletLandscapeTheme.value = TabletLandscapeTheme.POCKET_ADVANCE
        observeAdvanceMorphGeometry = true
    }

    private fun awaitAdvanceSnapshot(fixture: Fixture): AdvanceSnapshot {
        var snapshot: AdvanceSnapshot? = null
        var readiness = "No Pocket Advance geometry observed"
        try {
            composeRule.waitUntil(timeoutMillis = 5_000) {
                snapshot = composeRule.runOnIdle {
                    val owners = mutableSetOf<PocketAdvancePlayerMorphBounds>()
                    fun collect(data: CompositionData) {
                        data.compositionGroups.forEach { group ->
                            owners.addAll(group.data.filterIsInstance<PocketAdvancePlayerMorphBounds>())
                            collect(group)
                        }
                    }
                    fixture.playerComposition?.let(::collect)
                    readiness = "owners=${owners.size}; identity=${fixture.resolvedIdentity}; " +
                        "viewport=${fixture.viewport.value}; lyricsProgress=${fixture.lyrics.progress}"
                    val owner = owners.singleOrNull() ?: return@runOnIdle null
                    val cached = owner.morphField("lastCompleteEndpoints")
                    val frame = fixture.endpoints.layoutFrame
                    val map = (owner.morphField("measurements\$delegate") as State<*>).value as Map<*, *>
                    val epoch = owner.morphField("identityEpoch")
                    // Inspect the real required element set; never fabricate or promote anchors here.
                    val unresolved = owner.javaClass.declaredClasses.single { it.simpleName == "Element" }
                        .enumConstants.mapNotNull { element ->
                            val measurement = map[element] ?: return@mapNotNull "$element: missing"
                            val rect = measurement.morphField("bounds") as Rect
                            val issues = buildList {
                                if (!listOf(rect.left, rect.top, rect.right, rect.bottom).all { it.isFinite() } ||
                                    rect.width <= 0f || rect.height <= 0f) add("invalid bounds=$rect")
                                if (measurement.morphField("frame") != frame) add("stale frame=${measurement.morphField("frame")}")
                                if (measurement.morphField("identityEpoch") != epoch) add("stale epoch=${measurement.morphField("identityEpoch")}")
                            }
                            if (issues.isEmpty()) null else "$element: ${issues.joinToString()}"
                        }
                    val currentMap = cached != null && cached.morphField("measurements") === map
                    readiness += "; frame=$frame; epoch=$epoch; " +
                        "cachedFrame=${cached?.morphField("frame")}; currentMeasurements=$currentMap; " +
                        "mini=${fixture.endpoints.mini}; expanded=${fixture.endpoints.expanded}; " +
                        "unresolved=${unresolved.joinToString()}"
                    // Preserve the original readiness contract and five-second limit.
                    if (cached == null || frame == null || cached.morphField("frame") != frame || !currentMap ||
                        fixture.endpoints.mini !is PlayerBoundsMeasurement.Measured ||
                        fixture.resolvedIdentity != PlayerPresentationIdentity.PocketAdvance) null
                    else AdvanceSnapshot(owner, frame,
                        cached.morphField("mini") as PocketAdvanceMorphGeometry,
                        cached.morphField("expanded") as PocketAdvanceMorphGeometry)
                }
                snapshot != null
            }
        } catch (timeout: androidx.compose.ui.test.ComposeTimeoutException) {
            throw AssertionError("No current complete Pocket Advance snapshot: $readiness", timeout)
        }
        return requireNotNull(snapshot)
    }

    private fun assertRectNear(expected: Rect, actual: Rect) {
        assertEquals(expected.left, actual.left, 1f)
        assertEquals(expected.top, actual.top, 1f)
        assertEquals(expected.width, actual.width, 1f)
        assertEquals(expected.height, actual.height, 1f)
    }

    private fun placedProgressBounds(): Rect {
        val node = composeRule.onNode(SemanticsMatcher.keyIsDefined(SemanticsActions.SetProgress),
            useUnmergedTree = true).fetchSemanticsNode()
        assertTrue("Measure the actual Slider, not a merged text container",
            node.config.getOrNull(SemanticsProperties.ProgressBarRangeInfo) != null)
        val host = composeRule.onNodeWithTag("player-host").fetchSemanticsNode()
        assertTrue("Slider must have its own layout", node.layoutInfo !== host.layoutInfo)
        return composeRule.runOnIdle { node.layoutInfo.coordinates.boundsInRoot() }
    }

    private fun rememberedCarouselState(data: CompositionData?): ModernArtworkCarouselState {
        val owners = mutableSetOf<ModernArtworkCarouselState>()
        fun collect(data: CompositionData) {
            data.compositionGroups.forEach { group ->
                owners.addAll(group.data.filterIsInstance<ModernArtworkCarouselState>())
                collect(group)
            }
        }
        data?.let(::collect)
        return owners.single()
    }

    private data class ExpandedGeometrySnapshot(
        val frame: PlayerMorphLayoutFrame,
        val arrangement: DefaultPlayerArrangement,
        val expanded: DefaultPlayerMorphGeometry
    ) {
        val description: String get() =
            "arrangement=$arrangement; generation=${frame.generation}; origin=${frame.originInRoot}; " +
                "expandedRoot=$expanded; gapPx=${expanded.text.left - expanded.artwork.right}"
    }

    private fun awaitExpandedSnapshot(fixture: Fixture,
        requireLiveArtwork: Boolean = false): ExpandedGeometrySnapshot {
        var captured: ExpandedGeometrySnapshot? = null
        var readiness = "No geometry observed"
        var liveArtworkCount = 0
        try {
            composeRule.waitUntil(timeoutMillis = 5_000) {
                captured = composeRule.runOnIdle {
                    val frame = fixture.endpoints.layoutFrame
                    val layout = fixture.resolvedPlayerLayout
                    val owners = rememberedDefaultMorphBounds(fixture.playerComposition)
                    val owner = owners.singleOrNull()
                    // No production API exposes the promoted snapshot. Keep only the read-only
                    // inspection needed to reject an old frame or measurements updated since promotion.
                    val measurements = owner?.let { (it.morphField("measurements\$delegate") as State<*>).value }
                    val cached = owner?.morphField("lastCompleteEndpoints")
                    val cachedFrame = cached?.morphField("frame") as? PlayerMorphLayoutFrame
                    val expanded = cached?.morphField("expanded") as? DefaultPlayerMorphGeometry
                    val sameMeasurements = cached != null && cached.morphField("measurements") === measurements
                    val expandedSurface = (fixture.endpoints.expanded as? PlayerBoundsMeasurement.Measured)?.bounds
                    val expectedBoundary: Any = if (fixture.useLiveDefaultConfiguration) {
                        fixture.shellLayout.value to fixture.liveDefault?.layoutBoundary
                    } else if (fixture.adaptiveDefaultLayout.value) {
                        Pair(fixture.shellLayout.value, layout)
                    } else fixture.shellLayout.value
                    val boundaryMatches = frame != null && frame.layoutBoundary == expectedBoundary
                    // Production promotes only complete, valid seven-element snapshots from one
                    // frame. Matching both frame and immutable map identity verifies that contract
                    // still holds, without resolving geometry or changing the cache in the test.
                    val current = frame != null && cachedFrame == frame && sameMeasurements &&
                        boundaryMatches && fixture.endpoints.mini is PlayerBoundsMeasurement.Measured &&
                        expandedSurface == frame.boundsInRoot && cached?.morphField("surfaceInRoot") == expandedSurface
                    val settled = fixture.morph.progress == 1f &&
                        fixture.morph.targetPresentation == PlayerPresentation.Expanded &&
                        fixture.morph.settledPresentation == PlayerPresentation.Expanded &&
                        !fixture.morph.isDragging && !fixture.morph.isAnimating
                    readiness = "arrangement=${layout?.arrangement}; owners=${owners.size}; " +
                        "frameGeneration=${frame?.generation}; snapshotGeneration=${cachedFrame?.generation}; " +
                        "boundaryMatches=$boundaryMatches; boundary=${frame?.layoutBoundary}; expectedBoundary=$expectedBoundary; " +
                        "currentMeasurements=$sameMeasurements; currentSnapshot=$current; settled=$settled; " +
                        "progress=${fixture.morph.progress}; mini=${fixture.endpoints.mini}; expandedSurface=$expandedSurface"
                    if (!current || !settled || expanded == null ||
                        fixture.adaptiveDefaultLayout.value && layout == null) {
                        null
                    } else {
                        // The promoted geometry is host-local. Convert it exactly once so every
                        // comparison below, including normal semantics bounds, uses root pixels.
                        val origin = frame.originInRoot
                        ExpandedGeometrySnapshot(frame, layout?.arrangement ?: DefaultPlayerArrangement.Vertical, expanded.copy(
                            surface = expanded.surface.translate(origin),
                            artwork = expanded.artwork.translate(origin),
                            text = expanded.text.translate(origin),
                            playPause = expanded.playPause.translate(origin)
                        ))
                    }
                }
                captured != null && (!requireLiveArtwork || run {
                    // Only the current, settled shared artwork exposes this live entry action.
                    // Expanded measurement placeholders never expose it.
                    val artworkNodes = composeRule.onAllNodesWithTag(ArtworkViewerEntryTag).fetchSemanticsNodes()
                    liveArtworkCount = artworkNodes.size
                    artworkNodes.singleOrNull()?.config?.getOrNull(SemanticsActions.OnClick) != null
                })
            }
        } catch (timeout: androidx.compose.ui.test.ComposeTimeoutException) {
            throw AssertionError("No settled current complete morph snapshot: $readiness; " +
                "liveArtworkRequired=$requireLiveArtwork; liveArtworkCount=$liveArtworkCount", timeout)
        }
        return requireNotNull(captured)
    }

    private fun assertExpandedGeometry(fixture: Fixture,
        expectedArrangement: DefaultPlayerArrangement = DefaultPlayerArrangement.Balanced): ExpandedGeometrySnapshot {
        val snapshot = awaitExpandedSnapshot(fixture)
        val expanded = snapshot.expanded
        val host = composeRule.onNodeWithTag("player-host").fetchSemanticsNode().boundsInRoot
        assertEquals(snapshot.description, expectedArrangement, snapshot.arrangement)
        assertEquals("Expanded surface must fill the actual host; ${snapshot.description}", host, expanded.surface)
        assertInside(host, expanded.artwork)
        assertInside(host, expanded.text)
        assertInside(host, expanded.playPause)
        assertTrue("Expanded artwork must end strictly before metadata; ${snapshot.description}",
            expanded.artwork.right < expanded.text.left)
        // Retain containment coverage for the rendered artwork and play/pause visuals as well.
        val renderedArtwork = composeRule.onNodeWithTag(ArtworkViewerEntryTag).fetchSemanticsNode().boundsInRoot
        assertInside(host, renderedArtwork)
        assertTrue("Rendered artwork must end strictly before metadata; artwork=$renderedArtwork; renderedGapPx=${expanded.text.left - renderedArtwork.right}; ${snapshot.description}",
            renderedArtwork.right < expanded.text.left)
        assertInside(host, composeRule.onNodeWithContentDescription(text(R.string.player_play))
            .fetchSemanticsNode().boundsInRoot)
        // Text can be aggregated into a full-host merged node. Verify its information/action
        // independently; its semantics rectangle is not the measured metadata destination.
        composeRule.onNode(hasText(fixture.current.value!!.title)).assertExists()
        composeRule.onNode(hasText(fixture.current.value!!.artist) and hasClickAction()).assertExists()
        return snapshot
    }

    private fun rememberedDefaultMorphBounds(data: CompositionData?): Set<DefaultPlayerMorphBounds> {
        val owners = mutableSetOf<DefaultPlayerMorphBounds>()
        fun collect(data: CompositionData) {
            data.compositionGroups.forEach { group ->
                owners.addAll(group.data.filterIsInstance<DefaultPlayerMorphBounds>())
                collect(group)
            }
        }
        data?.let(::collect)
        return owners
    }

    private fun Any.morphField(name: String): Any? =
        javaClass.getDeclaredField(name).apply { isAccessible = true }.get(this)

    @Test fun settingsSelectionActivatesHorizonAndSwitchesBothDedicatedPairsWithoutChangingPlayback() {
        val fixture = horizonFixture().apply {
            tabletLandscapeTheme.value = TabletLandscapeTheme.NORMAL_PLAYER
            theme.value = PlayerTheme.CLASSIC_WHEEL
            primaryTokenOverrides.value = PlayerThemeTokenOverrides(shellColor = Color.Red, accentColor = Color.Green)
            observeAdvanceMorphGeometry = true
        }
        val showSettings = mutableStateOf(true)
        composeRule.setContent {
            Box(Modifier.fillMaxSize()) {
                fixture.Content()
                if (showSettings.value) {
                    MaterialTheme {
                        Column(Modifier.align(Alignment.TopStart)) {
                            TabletLandscapeThemeSettings(fixture.tabletLandscapeTheme.value) { selected ->
                                fixture.tabletLandscapeTheme.value = selected
                                showSettings.value = false
                            }
                        }
                    }
                }
            }
        }
        fun select(theme: TabletLandscapeTheme) {
            composeRule.runOnIdle { showSettings.value = true }
            composeRule.onNodeWithTag("tabletLandscapeThemeSetting").performClick()
            composeRule.onNodeWithTag("tabletLandscapeThemeOption" + theme.name).performClick()
        }
        composeRule.runOnIdle {
            assertEquals(PlayerPresentationIdentity.Existing(PlayerTheme.CLASSIC_WHEEL), fixture.resolvedIdentity)
        }
        val controller = fixture.morph
        val song = fixture.current.value
        val progress = fixture.progress.value
        select(TabletLandscapeTheme.POCKET_HORIZON)
        val first = awaitHorizon(fixture)
        composeRule.onNodeWithTag("pocketHorizonMiniExpand").assertIsDisplayed().performClick()
        composeRule.onNodeWithTag("pocketHorizonPlayPause").assertIsDisplayed()
        composeRule.runOnIdle { assertEquals(PlayerPresentation.Expanded, controller.settledPresentation) }
        select(TabletLandscapeTheme.POCKET_ADVANCE)
        awaitAdvanceSnapshot(fixture)
        composeRule.runOnIdle {
            assertEquals(PlayerPresentationIdentity.PocketAdvance, fixture.resolvedIdentity)
            assertEquals(PlayerPresentation.Expanded, controller.settledPresentation)
            assertNull(first.mini.geometry())
            assertNull(first.expanded.geometry())
        }
        select(TabletLandscapeTheme.POCKET_HORIZON)
        val returned = awaitHorizon(fixture)
        composeRule.runOnIdle {
            assertNotSame(first.mini, returned.mini)
            assertNotSame(first.expanded, returned.expanded)
        }
        select(TabletLandscapeTheme.NORMAL_PLAYER)
        composeRule.runOnIdle {
            assertEquals(PlayerPresentationIdentity.Existing(PlayerTheme.CLASSIC_WHEEL), fixture.resolvedIdentity)
            assertEquals(PlayerPresentation.Expanded, controller.settledPresentation)
            assertNull(returned.expanded.geometry())
        }
        select(TabletLandscapeTheme.POCKET_HORIZON)
        awaitHorizon(fixture)
        composeRule.runOnIdle { controller.collapse() }
        composeRule.onNodeWithTag("pocketHorizonMiniExpand").assertIsDisplayed()
        select(TabletLandscapeTheme.NORMAL_PLAYER)
        composeRule.runOnIdle {
            assertEquals(PlayerPresentationIdentity.Existing(PlayerTheme.CLASSIC_WHEEL), fixture.resolvedIdentity)
            assertTrue(controller.isCollapsedAndIdle)
            assertSame(controller, fixture.morph)
            assertEquals(song, fixture.current.value)
            assertEquals(progress, fixture.progress.value)
            assertEquals(Color.Red, fixture.primaryTokenOverrides.value.shellColor)
            assertEquals(Color.Green, fixture.primaryTokenOverrides.value.accentColor)
            assertTrue(fixture.calls.isEmpty()); assertTrue(fixture.seeks.isEmpty()); assertTrue(fixture.songSelections.isEmpty())
            assertNull(returned.mini.geometry())
        }
    }

    @Test fun restoredHorizonPreferenceReturnsFromPortraitAndPhoneFallbackWithFreshMeasurements() {
        val loaded = decodeAppPreferences(mutablePreferencesOf(
            stringPreferencesKey("selected_player_theme") to PlayerTheme.POCKET_CASSETTE.id,
            stringPreferencesKey("tablet_landscape_theme") to "pocket_horizon"
        ))
        val fixture = horizonFixture(PlayerPresentation.Expanded).apply {
            tabletLandscapeTheme.value = loaded.tabletLandscapeTheme
            theme.value = loaded.selectedPlayerTheme
            viewport.value = DpSize(900.dp, 1200.dp)
        }
        val restoration = StateRestorationTester(composeRule)
        restoration.setContent { fixture.Content() }
        composeRule.runOnIdle {
            assertEquals(PlayerPresentationIdentity.Existing(PlayerTheme.POCKET_CASSETTE), fixture.resolvedIdentity)
            assertEquals(PlayerPresentation.Expanded, fixture.morph.settledPresentation)
            fixture.viewport.value = DpSize(1600.dp, 900.dp)
        }
        val old = awaitHorizon(fixture)
        composeRule.onNodeWithTag("pocketHorizonCategorySongs").performClick()
        restoration.emulateSavedInstanceStateRestore()
        val recreated = awaitHorizon(fixture)
        composeRule.runOnIdle {
            assertNotSame(old.mini, recreated.mini)
            assertNull(old.mini.geometry())
            assertEquals(PocketHorizonCategory.Songs, fixture.horizonNavigation.category)
            assertEquals(PlayerPresentation.Expanded, fixture.morph.settledPresentation)
            fixture.deviceKind.value = PlayerDeviceKind.PHONE
        }
        composeRule.runOnIdle {
            assertEquals(PlayerPresentationIdentity.Existing(PlayerTheme.POCKET_CASSETTE), fixture.resolvedIdentity)
            assertEquals(TabletLandscapeTheme.POCKET_HORIZON, fixture.tabletLandscapeTheme.value)
            assertEquals(PocketHorizonCategory.NowPlaying, fixture.horizonNavigation.category)
            assertNull(recreated.expanded.geometry())
            fixture.deviceKind.value = PlayerDeviceKind.TABLET
        }
        awaitHorizon(fixture)
        // A window that fits ordinary text must fall back when Horizon's large-text budget cannot fit.
        composeRule.runOnIdle { fixture.viewport.value = DpSize(1000.dp, 650.dp) }
        val smaller = awaitHorizon(fixture)
        composeRule.runOnIdle { fixture.fontScale.value = 2f }
        composeRule.runOnIdle {
            assertEquals(PlayerPresentationIdentity.Existing(PlayerTheme.POCKET_CASSETTE), fixture.resolvedIdentity)
            assertNull(smaller.mini.geometry())
            assertEquals(TabletLandscapeTheme.POCKET_HORIZON, fixture.tabletLandscapeTheme.value)
            fixture.fontScale.value = 1f
        }
        awaitHorizon(fixture)
        composeRule.runOnIdle {
            assertTrue(fixture.calls.isEmpty()); assertTrue(fixture.seeks.isEmpty()); assertTrue(fixture.songSelections.isEmpty())
        }
    }

    @Test fun horizonRuntimeDispatchesMatchedEndpointsAndCanonicalPlaybackThroughTheProductionSlot() {
        val fixture = horizonFixture()
        composeRule.setContent { fixture.Content() }
        awaitHorizon(fixture)
        composeRule.onNodeWithTag("pocketHorizonMiniPlayPause").performClick()
        composeRule.onNodeWithTag("pocketHorizonMiniExpand").performClick()
        composeRule.runOnIdle { assertEquals(PlayerPresentation.Expanded, fixture.morph.settledPresentation) }
        composeRule.onNodeWithTag("horizonL").performClick()
        composeRule.onNodeWithTag("horizonR").performClick()
        composeRule.onNodeWithTag("pocketHorizonPlayPause").performClick()
        composeRule.onNodeWithTag("pocketHorizonCategorySongs").performClick()
        composeRule.onNodeWithTag("pocketHorizonSong:" + fixture.songs.first().stableUiKey()).performClick()
        composeRule.runOnIdle {
            assertEquals(listOf("play-pause", "previous", "next", "play-pause"), fixture.calls)
            assertEquals(fixture.songs.first(), fixture.songSelections.single().first)
            assertEquals(fixture.songs, fixture.songSelections.single().second)
            assertEquals(fixture.songs[1], fixture.current.value)
            assertEquals(PocketHorizonCategory.NowPlaying, fixture.horizonNavigation.category)
        }
    }

    @Test fun horizonAppearanceUpdatesKeepGeometryNavigationAndActiveInputLifetimes() {
        // Observe Coil's supported loading boundary, not compiler/tooling remember-slot contents.
        val originalLoader = coil.Coil.imageLoader(composeRule.activity)
        val startedLoads = java.util.concurrent.atomic.AtomicInteger()
        val completedLoads = java.util.concurrent.atomic.AtomicInteger()
        val cancelledLoads = java.util.concurrent.atomic.AtomicInteger()
        val requestedSizes = java.util.concurrent.CopyOnWriteArrayList<coil.size.Size>()
        val loader = coil.ImageLoader.Builder(composeRule.activity)
            .eventListenerFactory {
                object : coil.EventListener {
                    override fun onStart(request: coil.request.ImageRequest) { startedLoads.incrementAndGet() }
                    override fun onSuccess(request: coil.request.ImageRequest, result: coil.request.SuccessResult) { completedLoads.incrementAndGet() }
                    override fun onCancel(request: coil.request.ImageRequest) { cancelledLoads.incrementAndGet() }
                }
            }
            .components {
                add(object : coil.intercept.Interceptor {
                    override suspend fun intercept(chain: coil.intercept.Interceptor.Chain): coil.request.ImageResult {
                        requestedSizes += chain.size
                        // A deterministic test drawable avoids external providers, decoding and IO.
                        return coil.request.SuccessResult(android.graphics.drawable.ColorDrawable(android.graphics.Color.BLUE),
                            chain.request, coil.decode.DataSource.MEMORY)
                    }
                })
            }.build()
        coil.Coil.setImageLoader(loader)
        try {
            val fixture = horizonFixture()
            composeRule.setContent { fixture.Content() }
            val compact = awaitHorizon(fixture)
            composeRule.waitUntil(5_000) {
                requestedSizes.contains(coil.size.Size(128, 128)) && requestedSizes.contains(coil.size.Size(1024, 1024)) &&
                    completedLoads.get() == startedLoads.get()
            }
            val originalLoadCount = startedLoads.get()
            assertTrue("The real compact and expanded artwork requests must reach Coil", originalLoadCount >= 2)
            val custom = PocketHorizonAppearance(PocketHorizonConsoleFinish.SILVER,
                PocketHorizonLcdPalette.WARM_AMBER, PocketHorizonWaveTreatment.OFF)
            composeRule.runOnIdle { fixture.horizonAppearance.value = custom }
            val recolored = awaitHorizon(fixture)
            assertSame(compact.mini, recolored.mini); assertSame(compact.expanded, recolored.expanded)
            val colors = PocketHorizonStyle.from(custom)
            val expectedBackground = androidx.compose.ui.graphics.lerp(colors.displayTop, colors.displayBottom, .5f)
            composeRule.waitUntil(5_000) {
                // Above the padded content, the real compact endpoint paints only its LCD gradient.
                val pixels = composeRule.onNodeWithTag("pocketHorizonMiniDisplay", useUnmergedTree = true)
                    .captureToImage().toPixelMap()
                val actual = pixels[pixels.width / 2, 1]
                kotlin.math.abs(expectedBackground.red - actual.red) < .03f &&
                    kotlin.math.abs(expectedBackground.green - actual.green) < .03f &&
                    kotlin.math.abs(expectedBackground.blue - actual.blue) < .03f
            }
            assertEquals("A cosmetic update must not enqueue artwork again", originalLoadCount, startedLoads.get())
            assertEquals(originalLoadCount, completedLoads.get())
            assertEquals(0, cancelledLoads.get())
            composeRule.onNodeWithTag("pocketHorizonMiniExpand").performClick()
            val expanded = awaitHorizon(fixture)
            composeRule.onNodeWithTag("pocketHorizonSeek").performTouchInput { down(center); moveBy(Offset(12f, 0f)) }
            composeRule.runOnIdle { fixture.horizonAppearance.value = custom.copy(lcdPalette = PocketHorizonLcdPalette.EMERALD_TEAL) }
            composeRule.onNodeWithTag("pocketHorizonSeek").performTouchInput { up() }
            composeRule.runOnIdle { assertTrue(fixture.seeks.isNotEmpty()); assertTrue(fixture.calls.isEmpty()) }
            composeRule.onNodeWithTag("pocketHorizonCategorySongs").performClick()
            // Browsing also composes a hidden, disabled Now Playing measurement tree. The overlay
            // merges the active analog's semantics; select its input-owning node explicitly.
            val activeAnalog = hasTestTag("horizonAnalog") and isEnabled()
            composeRule.onAllNodes(activeAnalog, useUnmergedTree = true).assertCountEquals(1)
            val analog = composeRule.onNode(activeAnalog, useUnmergedTree = true).assertIsDisplayed()
            analog.performTouchInput { down(center); moveTo(Offset(center.x, height - 1f)) }
            composeRule.runOnIdle { fixture.horizonAppearance.value = custom.copy(consoleFinish = PocketHorizonConsoleFinish.DEEP_BURGUNDY) }
            composeRule.onAllNodes(activeAnalog, useUnmergedTree = true).assertCountEquals(1)
            analog.assertIsEnabled().performTouchInput { up() }
            composeRule.runOnIdle { assertEquals(PocketHorizonCategory.Songs, fixture.horizonNavigation.category) }
            composeRule.mainClock.autoAdvance = false
            try {
                composeRule.runOnIdle { fixture.morph.beginDragWithRange(200f); fixture.morph.updateProgressFromDrag(.6f) }
                composeRule.mainClock.advanceTimeByFrame()
                val before = awaitHorizon(fixture)
                composeRule.runOnIdle { fixture.horizonAppearance.value = custom }
                composeRule.mainClock.advanceTimeByFrame()
                val after = awaitHorizon(fixture)
                composeRule.runOnIdle {
                    assertSame(before.mini, after.mini); assertSame(before.expanded, after.expanded)
                    assertEquals(before.pair, after.pair)
                    assertTrue(fixture.morph.isDragging); assertEquals(.6f, fixture.morph.progress, .001f)
                    assertEquals(PocketHorizonCategory.Songs, fixture.horizonNavigation.category)
                    assertTrue(fixture.calls.isEmpty()); assertTrue(fixture.songSelections.isEmpty())
                    fixture.morph.cancelDrag()
                }
            } finally { composeRule.mainClock.autoAdvance = true }
            val final = awaitHorizon(fixture)
            assertSame(expanded.mini, final.mini)
            assertSame(expanded.expanded, final.expanded)
        } finally {
            composeRule.mainClock.autoAdvance = true
            coil.Coil.setImageLoader(originalLoader)
            loader.shutdown()
        }
    }

    @Test fun horizonAppearanceKeepsDetailOwnersAndPrimaryFallbackIndependent() {
        val fixture = horizonFixture(PlayerPresentation.Expanded)
        composeRule.setContent { fixture.Content() }
        val originalSong = fixture.current.value
        awaitHorizon(fixture)
        val custom = PocketHorizonAppearance(PocketHorizonConsoleFinish.MIDNIGHT_BLUE,
            PocketHorizonLcdPalette.WARM_AMBER, PocketHorizonWaveTreatment.SUBTLE)
        composeRule.runOnIdle { fixture.horizonNavigation.openAlbum("/music") }
        val album = awaitHorizon(fixture)
        composeRule.runOnIdle { fixture.horizonAppearance.value = custom }
        val changed = awaitHorizon(fixture)
        composeRule.runOnIdle {
            assertSame(album.mini, changed.mini); assertSame(album.expanded, changed.expanded)
            assertEquals("/music", fixture.horizonNavigation.albumKey)
            fixture.horizonNavigation.openArtist(io.github.rsgarrido.sazanami.data.artistIdentity(fixture.songs.first().artist).key)
        }
        val artistKey = composeRule.runOnIdle { fixture.horizonNavigation.artistKey }
        val artist = awaitHorizon(fixture)
        composeRule.runOnIdle { fixture.horizonAppearance.value = PocketHorizonAppearance.Default }
        val reset = awaitHorizon(fixture)
        composeRule.runOnIdle {
            assertSame(artist.mini, reset.mini); assertSame(artist.expanded, reset.expanded)
            assertEquals(artistKey, fixture.horizonNavigation.artistKey)
            fixture.viewport.value = DpSize(900.dp, 1200.dp)
        }
        composeRule.runOnIdle {
            assertEquals(PlayerPresentationIdentity.Existing(PlayerTheme.DEFAULT), fixture.resolvedIdentity)
            fixture.horizonAppearance.value = custom
        }
        composeRule.runOnIdle {
            assertEquals(PlayerPresentationIdentity.Existing(PlayerTheme.DEFAULT), fixture.resolvedIdentity)
            assertEquals(originalSong, fixture.current.value)
            assertTrue(fixture.calls.isEmpty()); assertTrue(fixture.seeks.isEmpty()); assertTrue(fixture.songSelections.isEmpty())
            fixture.viewport.value = DpSize(1200.dp, 900.dp)
        }
        awaitHorizon(fixture)
        composeRule.onNodeWithTag("pocketHorizonPlayPause").assertIsDisplayed()
    }

    @OptIn(ExperimentalTestApi::class)
    @Test fun horizonAppearanceDoesNotCancelARequestedMeasuredFocusReveal() {
        val fixture = horizonFixture(PlayerPresentation.Expanded)
        composeRule.setContent { fixture.Content() }
        awaitHorizon(fixture)
        composeRule.onNodeWithTag("pocketHorizonCategorySongs").performClick()
        val before = awaitHorizon(fixture)
        composeRule.mainClock.autoAdvance = false
        try {
            composeRule.onNodeWithTag("horizonDown").performClick()
            composeRule.runOnIdle {
                fixture.horizonAppearance.value = PocketHorizonAppearance(PocketHorizonConsoleFinish.SILVER,
                    PocketHorizonLcdPalette.EMERALD_TEAL, PocketHorizonWaveTreatment.OFF)
            }
            val expected = fixture.songs[1].stableUiKey()
            composeRule.waitUntil(5_000) {
                composeRule.mainClock.advanceTimeByFrame()
                composeRule.runOnIdle { fixture.horizonNavigation.focusedKey(PocketHorizonList.Songs) == expected } &&
                    composeRule.onNodeWithTag("pocketHorizonSong:$expected", useUnmergedTree = true)
                        .fetchSemanticsNode().config.getOrNull(SemanticsProperties.Selected) == true
            }
            fun actual(tag: String): Rect {
                val c = composeRule.onNodeWithTag(tag, useUnmergedTree = true).fetchSemanticsNode().layoutInfo.coordinates
                return Rect(c.localToRoot(Offset.Zero), androidx.compose.ui.geometry.Size(c.size.width.toFloat(), c.size.height.toFloat()))
            }
            val row = actual("pocketHorizonSong:$expected")
            val viewport = actual("pocketHorizonLibraryList")
            assertTrue(row.top >= viewport.top - 1f && row.bottom <= viewport.bottom + 1f)
            val after = awaitHorizon(fixture)
            assertSame(before.mini, after.mini); assertSame(before.expanded, after.expanded)
            composeRule.runOnIdle { assertTrue(fixture.calls.isEmpty()); assertTrue(fixture.songSelections.isEmpty()) }
        } finally { composeRule.mainClock.autoAdvance = true }
    }

    @Test fun horizonMovingMetadataHasOneSharedTextOwnerAcrossReversalAndTrackReplacement() {
        val fixture = horizonFixture(PlayerPresentation.Expanded)
        composeRule.setContent { fixture.Content() }
        val original = awaitHorizon(fixture)
        composeRule.mainClock.autoAdvance = false
        try {
            composeRule.runOnIdle { fixture.morph.beginDragWithRange(200f) }
            for (progress in listOf(.75f, .4f, .65f)) {
                composeRule.runOnIdle { fixture.morph.updateProgressFromDrag(progress) }
                composeRule.mainClock.advanceTimeByFrame()
                composeRule.onAllNodesWithTag("pocketHorizonMorphTitle", useUnmergedTree = true).assertCountEquals(1)
                composeRule.onAllNodesWithTag("pocketHorizonMorphArtist", useUnmergedTree = true).assertCountEquals(1)
                composeRule.onNodeWithTag("pocketHorizonMorphMiniTitle", useUnmergedTree = true).assertDoesNotExist()
            }
            val replacement = fixture.songs.first().copy(title = "Replacement title", artist = "Replacement artist")
            composeRule.runOnIdle { fixture.current.value = replacement }
            composeRule.mainClock.advanceTimeByFrame()
            val incoming = awaitHorizon(fixture)
            composeRule.runOnIdle {
                assertNotSame(original.mini, incoming.mini)
                assertNotSame(original.expanded, incoming.expanded)
                assertNull(original.mini.geometry())
                assertNull(original.expanded.geometry())
                assertTrue(fixture.morph.isDragging)
                assertEquals(.65f, fixture.morph.progress, .001f)
            }
            // Placement publishes a valid replacement pair after the composition that temporarily
            // used the stable endpoint. With the clock paused, measurement readiness does not run
            // the next composition that gives the shared renderer ownership again.
            fun movingTextIsCurrent(tag: String, text: String): Boolean = composeRule
                .onAllNodesWithTag(tag, useUnmergedTree = true).fetchSemanticsNodes().singleOrNull()
                ?.config?.getOrNull(SemanticsProperties.Text)?.any { it.text == text } == true
            composeRule.waitUntil(timeoutMillis = 5_000) {
                // Yield to Android placement/drawing as well as driving Compose recomposition.
                composeRule.mainClock.advanceTimeByFrame()
                movingTextIsCurrent("pocketHorizonMorphTitle", replacement.title) &&
                    movingTextIsCurrent("pocketHorizonMorphArtist", replacement.artist)
            }
            composeRule.onAllNodesWithTag("pocketHorizonMorphTitle", useUnmergedTree = true).assertCountEquals(1)
            composeRule.onAllNodesWithTag("pocketHorizonMorphArtist", useUnmergedTree = true).assertCountEquals(1)
            composeRule.onNodeWithTag("pocketHorizonMorphTitle", useUnmergedTree = true)
                .assertTextContains(replacement.title)
            composeRule.onNodeWithTag("pocketHorizonMorphArtist", useUnmergedTree = true)
                .assertTextContains(replacement.artist)
            composeRule.onNodeWithTag("pocketHorizonMorphMiniTitle", useUnmergedTree = true).assertDoesNotExist()
            composeRule.runOnIdle {
                assertTrue(fixture.morph.isDragging)
                assertEquals(.65f, fixture.morph.progress, .001f)
                assertTrue(fixture.calls.isEmpty())
                fixture.morph.cancelDrag()
            }
        } finally { composeRule.mainClock.autoAdvance = true }
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("pocketHorizonMorphTitle", useUnmergedTree = true).assertDoesNotExist()
    }

    @Test fun horizonPremeasurementSurvivesBrowsingAndReversalUntilAnAuthoritativeCollapse() {
        val fixture = horizonFixture(PlayerPresentation.Expanded)
        composeRule.setContent { fixture.Content() }
        val before = awaitHorizon(fixture)
        composeRule.onNodeWithTag("pocketHorizonCategorySongs").performClick()
        val browsing = awaitHorizon(fixture)
        assertEquals(before.pair.expanded.artwork, browsing.pair.expanded.artwork)
        composeRule.mainClock.autoAdvance = false
        composeRule.runOnIdle { fixture.morph.beginDragWithRange(200f); fixture.morph.updateProgressFromDrag(.45f) }
        composeRule.mainClock.advanceTimeByFrame()
        val during = awaitHorizon(fixture)
        assertEquals(browsing.pair, during.pair) // Animated visuals never feed back into anchors.
        val p = composeRule.runOnIdle { fixture.morph.progress }
        val origin = during.pair.frame.originInRoot
        val expected = during.pair.interpolate(p).artwork.translate(origin.x, origin.y)
        val artwork = composeRule.onNodeWithTag("pocketHorizonMorphArtwork", useUnmergedTree = true)
            .fetchSemanticsNode().boundsInRoot
        assertEquals(expected.left, artwork.left, 1f)
        assertEquals(expected.top, artwork.top, 1f)
        composeRule.runOnIdle {
            assertEquals(PocketHorizonCategory.Songs, fixture.horizonNavigation.category)
            fixture.morph.cancelDrag()
        }
        composeRule.mainClock.advanceTimeBy(400)
        composeRule.mainClock.autoAdvance = true
        composeRule.runOnIdle {
            assertEquals(PlayerPresentation.Expanded, fixture.morph.settledPresentation)
            assertEquals(PocketHorizonCategory.Songs, fixture.horizonNavigation.category)
            fixture.morph.collapse()
        }
        composeRule.runOnIdle { assertEquals(PocketHorizonCategory.NowPlaying, fixture.horizonNavigation.category) }
        awaitHorizon(fixture)
        composeRule.onNodeWithTag("pocketHorizonMiniExpand").performClick()
        composeRule.runOnIdle { assertEquals(PocketHorizonCategory.NowPlaying, fixture.horizonNavigation.category) }
    }

    @Test fun horizonDedicatedGesturesExpandAndCollapseWithoutPlaybackOrSeekCommands() {
        val fixture = horizonFixture()
        composeRule.setContent { fixture.Content() }
        awaitHorizon(fixture)
        composeRule.onNodeWithTag("pocketHorizonMiniExpand").performTouchInput {
            swipe(center, center + Offset(0f, -180f), 350)
        }
        composeRule.runOnIdle { assertEquals(PlayerPresentation.Expanded, fixture.morph.settledPresentation) }
        awaitHorizon(fixture)
        composeRule.onNodeWithTag("pocketHorizonCollapseRegion", useUnmergedTree = true).performTouchInput {
            swipe(center, center + Offset(0f, 180f), 350)
        }
        composeRule.runOnIdle {
            assertEquals(PlayerPresentation.Collapsed, fixture.morph.settledPresentation)
            assertTrue(fixture.calls.isEmpty()); assertTrue(fixture.seeks.isEmpty())
        }
    }

    @Test fun horizonSeekAndListScrollingHaveNoMorphOwnershipAndOverlayRetiresLateInput() {
        val fixture = horizonFixture(PlayerPresentation.Expanded)
        fixture.librarySongs.value = (1L..80L).map { id -> fixture.songs.first().copy(id = id,
            title = "Track " + id.toString().padStart(3, '0'),
            uri = Uri.parse("content://media/external/audio/media/$id"), filePath = "/music/$id.mp3") }
        composeRule.setContent { fixture.Content() }
        awaitHorizon(fixture)
        composeRule.onNodeWithTag("pocketHorizonSeek").performSemanticsAction(SemanticsActions.SetProgress) { it(70_000f) }
        val stale = composeRule.onNodeWithTag("pocketHorizonPlayPause").fetchSemanticsNode()
            .config[SemanticsActions.OnClick].action!!
        composeRule.onNodeWithTag("pocketHorizonCategorySongs").performClick()
        composeRule.onNodeWithTag("pocketHorizonCategorySongs").assertIsSelected()
        // The expanded overlay surface merges descendant semantics. Its accessible owner retains
        // the lazy scroll action, while the list's own test tag is in the unmerged tree.
        composeRule.onNode(SemanticsMatcher.keyIsDefined(SemanticsActions.ScrollToIndex)).assertIsDisplayed()
        composeRule.onAllNodesWithTag("pocketHorizonLibraryList", useUnmergedTree = true).assertCountEquals(1)
        val libraryList = composeRule.onNodeWithTag("pocketHorizonLibraryList", useUnmergedTree = true).assertIsDisplayed()
        assertTrue(libraryList.fetchSemanticsNode().config.contains(SemanticsActions.ScrollToIndex))
        assertTrue(libraryList.fetchSemanticsNode().config.contains(SemanticsActions.ScrollBy))
        libraryList.performScrollToIndex(40)
        libraryList.performTouchInput { swipeUp() }
        composeRule.runOnIdle {
            assertEquals(PlayerPresentation.Expanded, fixture.morph.settledPresentation)
            assertEquals(PlayerPresentation.Expanded, fixture.morph.targetPresentation)
            assertFalse(fixture.morph.isDragging)
            assertFalse(fixture.morph.isAnimating)
            assertEquals(1f, fixture.morph.progress, 0f)
            assertTrue(fixture.horizonNavigation.anchor(PocketHorizonList.Songs).index >= 40)
            assertTrue(fixture.songSelections.isEmpty())
            assertEquals(listOf(70_000), fixture.seeks)
            fixture.queueVisible.value = true
        }
        composeRule.runOnIdle { stale(); assertTrue(fixture.calls.isEmpty()) }
        composeRule.runOnIdle { fixture.queueVisible.value = false; fixture.horizonNavigation.showNowPlaying() }
        composeRule.onNodeWithTag("pocketHorizonQueue").performClick()
        composeRule.onNodeWithTag("pocketHorizonMore").performClick()
        composeRule.runOnIdle { assertEquals(listOf("queue", "more"), fixture.calls) }
    }

    @Test fun horizonRealBoundariesSettleDragsRetireEpochsAndPreserveFallback() {
        val fixture = horizonFixture(PlayerPresentation.Expanded)
        composeRule.setContent { fixture.Content() }
        val old = awaitHorizon(fixture)
        val retiredAction = composeRule.onNodeWithTag("pocketHorizonPlayPause").fetchSemanticsNode()
            .config[SemanticsActions.OnClick].action!!
        val retiredShoulder = composeRule.onNodeWithTag("horizonL").fetchSemanticsNode()
            .config[SemanticsActions.OnClick].action!!
        composeRule.runOnIdle {
            fixture.horizonNavigation.openAlbum("/music")
            fixture.morph.beginDragWithRange(200f); fixture.morph.dragBy(70f)
            fixture.tabletLandscapeTheme.value = TabletLandscapeTheme.POCKET_ADVANCE
        }
        composeRule.runOnIdle {
            assertEquals(PlayerPresentationIdentity.PocketAdvance, fixture.resolvedIdentity)
            assertEquals(PlayerPresentation.Expanded, fixture.morph.settledPresentation)
            assertFalse(fixture.morph.isDragging)
            assertEquals(PocketHorizonCategory.NowPlaying, fixture.horizonNavigation.category)
            assertNull(old.mini.geometry())
            retiredAction()
            retiredShoulder()
            assertTrue(fixture.calls.isEmpty())
            fixture.tabletLandscapeTheme.value = TabletLandscapeTheme.POCKET_HORIZON
        }
        awaitHorizon(fixture)
        val epoch = fixture.presentationEpoch
        composeRule.runOnIdle { fixture.hostStartInset.value = 24.dp; fixture.viewport.value = DpSize(1600.dp, 900.dp); fixture.fontScale.value = 2f }
        awaitHorizon(fixture)
        composeRule.runOnIdle {
            assertTrue(fixture.presentationEpoch > epoch)
            fixture.viewport.value = DpSize(600.dp, 400.dp)
        }
        composeRule.runOnIdle {
            assertEquals(PlayerPresentationIdentity.Existing(fixture.theme.value), fixture.resolvedIdentity)
            assertFalse(fixture.morph.isDragging)
            fixture.viewport.value = DpSize(1600.dp, 900.dp)
        }
        awaitHorizon(fixture)
    }

    @Test fun horizonRestoresExpandedDetailsAndPremeasurementNeverConfirmsTemporaryRemoval() {
        val fixture = horizonFixture(PlayerPresentation.Expanded)
        val restoration = StateRestorationTester(composeRule)
        restoration.setContent { fixture.Content() }
        awaitHorizon(fixture)
        composeRule.runOnIdle { fixture.horizonNavigation.openAlbum("/music") }
        awaitHorizon(fixture)
        restoration.emulateSavedInstanceStateRestore()
        awaitHorizon(fixture)
        composeRule.runOnIdle {
            assertEquals(PlayerPresentation.Expanded, fixture.morph.settledPresentation)
            assertEquals("/music", fixture.horizonNavigation.albumKey)
            fixture.libraryReady.value = false; fixture.librarySongs.value = emptyList()
        }
        awaitHorizon(fixture)
        composeRule.runOnIdle {
            assertEquals("/music", fixture.horizonNavigation.albumKey)
            fixture.libraryReady.value = true; fixture.librarySongs.value = fixture.songs
        }
        composeRule.onNodeWithTag("pocketHorizonLibraryBack").performClick()
        composeRule.runOnIdle { assertNull(fixture.horizonNavigation.albumKey) }
    }

    @Test fun horizonProgressAndStructuralReplacementDuringMotionDoNotReuseStaleScopes() {
        val fixture = horizonFixture(PlayerPresentation.Expanded)
        composeRule.setContent { fixture.Content() }
        val originalSong = requireNotNull(fixture.current.value)
        val before = awaitHorizon(fixture)
        composeRule.runOnIdle { fixture.progress.value = fixture.progress.value.copy(currentPosition = 40_000) }
        val tick = awaitHorizon(fixture)
        assertSame(before.mini, tick.mini); assertSame(before.expanded, tick.expanded)
        composeRule.mainClock.autoAdvance = false
        try {
            composeRule.runOnIdle { fixture.morph.beginDragWithRange(200f); fixture.morph.updateProgressFromDrag(.6f) }
            composeRule.mainClock.advanceTimeByFrame()
            fun replaceStructuralContent(song: Song, outgoing: HorizonSnapshot): HorizonSnapshot {
                composeRule.runOnIdle { fixture.current.value = song }
                // runOnIdle does not drive recomposition with autoAdvance disabled. Apply the
                // structural change on the controlled frame before awaiting its actual placement.
                composeRule.mainClock.advanceTimeByFrame()
                val incoming = awaitHorizon(fixture)
                assertNotSame(outgoing.mini, incoming.mini)
                assertNotSame(outgoing.expanded, incoming.expanded)
                assertSame(outgoing.mini.owner, incoming.mini.owner)
                assertSame(fixture.endpoints, incoming.expanded.owner)
                assertEquals(fixture.endpoints.layoutFrame, incoming.mini.frame)
                assertEquals(incoming.mini.frame, incoming.expanded.frame)
                assertEquals(incoming.mini.frame, incoming.pair.frame)
                val expected = pocketHorizonMeasurementKey(song, fixture.playerLayoutDirection)
                assertEquals(expected, incoming.mini.contentKey)
                assertEquals(expected, incoming.expanded.contentKey)
                composeRule.runOnIdle {
                    assertNull(outgoing.mini.geometry())
                    assertNull(outgoing.expanded.geometry())
                    assertNull(resolvePocketHorizonEndpointPair(fixture.endpoints, outgoing.mini, outgoing.expanded))
                    assertNull(resolvePocketHorizonEndpointPair(fixture.endpoints, outgoing.mini, incoming.expanded))
                    assertNull(resolvePocketHorizonEndpointPair(fixture.endpoints, incoming.mini, outgoing.expanded))
                    assertEquals(.6f, fixture.morph.progress, .001f)
                    assertTrue(fixture.morph.isDragging)
                }
                return incoming
            }
            val metadata = replaceStructuralContent(originalSong.copy(title = "Changed during transition"), before)
            val artwork = replaceStructuralContent(requireNotNull(fixture.current.value).copy(
                albumArtUri = Uri.parse("content://fixture/artwork/replacement")), metadata)
            val revision = replaceStructuralContent(requireNotNull(fixture.current.value).copy(
                artworkEnrichmentVersion = originalSong.artworkEnrichmentVersion + 1), artwork)
            val track = replaceStructuralContent(fixture.songs.first(), revision)
            val restored = replaceStructuralContent(originalSong, track)
            assertNotSame(before.mini, restored.mini)
            assertNotSame(before.expanded, restored.expanded)
            composeRule.runOnIdle {
                // Returning to the old content key must not resurrect its old scope or anchors.
                assertNull(before.mini.geometry()); assertNull(before.expanded.geometry())
                fixture.morph.expand(); fixture.morph.collapse(); fixture.morph.expand()
            }
            composeRule.mainClock.advanceTimeBy(500)
        } finally {
            composeRule.mainClock.autoAdvance = true
        }
        composeRule.runOnIdle {
            assertEquals(PlayerPresentation.Expanded, fixture.morph.settledPresentation)
            assertTrue(fixture.calls.isEmpty())
        }
    }

    @Test fun horizonOverlayCancelsPendingDirectSeekThroughTheRealPresentationHost() {
        val fixture = horizonFixture(PlayerPresentation.Expanded)
        val preview = mutableStateOf<Int?>(null)
        val environment = DirectSeekGestureEnvironment({ DirectScrubAuthority(true, 1L, 0L, true) }) { preview.value = it }
        composeRule.setContent {
            CompositionLocalProvider(LocalDirectSeekGestureEnvironment provides environment, LocalDirectSeekPreview provides preview.value) {
                fixture.Content()
            }
        }
        awaitHorizon(fixture)
        composeRule.onNodeWithTag("pocketHorizonSeek").performTouchInput { down(center); moveBy(Offset(12f, 0f)) }
        composeRule.runOnIdle {
            assertTrue(preview.value != null)
            assertTrue(fixture.seeks.isEmpty())
            fixture.queueVisible.value = true
        }
        composeRule.onNodeWithTag("player-host").performTouchInput { up() }
        composeRule.runOnIdle {
            assertNull(preview.value)
            assertTrue(fixture.seeks.isEmpty())
            assertEquals(PlayerPresentation.Expanded, fixture.morph.settledPresentation)
        }
    }

    @Test fun horizonSystemBackLeavesDetailsBeforeNowPlayingWithoutCollapsingThePlayer() {
        val fixture = horizonFixture(PlayerPresentation.Expanded)
        composeRule.setContent { fixture.Content() }
        awaitHorizon(fixture)
        composeRule.runOnIdle { fixture.horizonNavigation.openAlbum("/music") }
        awaitHorizon(fixture)
        composeRule.waitUntil(5_000) { composeRule.runOnUiThread { composeRule.activity.window.decorView.hasWindowFocus() } }
        InstrumentationRegistry.getInstrumentation().sendKeyDownUpSync(KeyEvent.KEYCODE_BACK)
        composeRule.runOnIdle {
            assertNull(fixture.horizonNavigation.albumKey)
            assertEquals(PocketHorizonCategory.Albums, fixture.horizonNavigation.category)
        }
        InstrumentationRegistry.getInstrumentation().sendKeyDownUpSync(KeyEvent.KEYCODE_BACK)
        composeRule.runOnIdle {
            assertEquals(PocketHorizonCategory.NowPlaying, fixture.horizonNavigation.category)
            assertEquals(PlayerPresentation.Expanded, fixture.morph.settledPresentation)
            assertTrue(fixture.calls.isEmpty())
        }
    }

    private fun horizonFixture(initial: PlayerPresentation = PlayerPresentation.Collapsed) = tabletFixture(initial).apply {
        viewport.value = DpSize(1200.dp, 900.dp)
        adaptiveDefaultLayout.value = false
        deviceKind.value = PlayerDeviceKind.TABLET
        tabletLandscapeTheme.value = TabletLandscapeTheme.POCKET_HORIZON
        observeHorizonGeometry = true
    }

    private data class HorizonSnapshot(val pair: PocketHorizonEndpointPair,
        val mini: PocketHorizonEndpointMeasurements, val expanded: PocketHorizonEndpointMeasurements)

    private fun awaitHorizon(fixture: Fixture): HorizonSnapshot {
        var found: HorizonSnapshot? = null
        composeRule.waitUntil(5_000) {
            found = composeRule.runOnIdle {
                val scopes = mutableSetOf<PocketHorizonEndpointMeasurements>()
                fun collect(data: CompositionData) {
                    data.compositionGroups.forEach { group ->
                        scopes.addAll(group.data.filterIsInstance<PocketHorizonEndpointMeasurements>())
                        collect(group)
                    }
                }
                fixture.playerComposition?.let(::collect)
                // A complete pair may still be for the previously rendered song, especially with
                // a paused test clock. Never report readiness for content the fixture has replaced.
                val expectedContent = pocketHorizonMeasurementKey(fixture.current.value, fixture.playerLayoutDirection)
                val currentScopes = scopes.filter { it.contentKey == expectedContent }
                currentScopes.firstNotNullOfOrNull { mini -> currentScopes.firstNotNullOfOrNull { expanded ->
                    resolvePocketHorizonEndpointPair(fixture.endpoints, mini, expanded)?.let { HorizonSnapshot(it, mini, expanded) }
                } }
            }
            found != null
        }
        return requireNotNull(found)
    }

    private fun tabletFixture(initial: PlayerPresentation = PlayerPresentation.Expanded,
        transformSong: (Song) -> Song = { it }) =
        Fixture(initial, transformSong).apply {
            miniVisible.value = true
            adaptiveNavigation.value = true
            adaptiveDefaultLayout.value = true
            viewport.value = DpSize(1200.dp, 720.dp)
            shellLayout.value = MusicShellLayout(MusicNavigationMode.Rail)
        }

    @Test fun liveDefaultStatusBarFollowsSettledAndResolvedWindowOwners() {
        val fixture = liveDefaultFixture().apply {
            deviceKind.value = PlayerDeviceKind.TABLET
            playerInsets.value = DefaultPlayerInsets(top = 24.dp)
            provideLyricsForCurrentSong = true
        }
        val visible = DefaultPlayerConfigurationSnapshot.fromLegacy(ModernPlayerAppearance.Default.let {
            it.copy(background = it.background.copy(style = ModernBackgroundStyle.SOLID_COLOR, solidColorArgb = 0xFFFFFFFFL))
        })
        val hidden = visible.copy(appearance = visible.appearance.copy(showStatusBar = false))
        composeRule.activityRule.scenario.onActivity { it.enableEdgeToEdge() }
        val window = composeRule.activity.window
        fixture.committedDefault.value = visible
        composeRule.setContent {
            CompositionLocalProvider(LocalSystemBarSurfaceSetter provides
                rememberSystemBarSurfaceSetter(window, shellIsDark = false)) {
                fixture.Content()
            }
        }
        for ((arrangement, viewport, preference) in listOf(
            Triple(DefaultPlayerArrangement.Balanced, DpSize(1280.dp, 800.dp), ModernLandscapeLayout.BALANCED),
            Triple(DefaultPlayerArrangement.WideWaveform, DpSize(1280.dp, 800.dp), ModernLandscapeLayout.WIDE_WAVEFORM),
            Triple(DefaultPlayerArrangement.Vertical, DpSize(412.dp, 900.dp), ModernLandscapeLayout.BALANCED)
        )) {
            composeRule.runOnIdle {
                fixture.viewport.value = viewport
                fixture.landscapeLayout.value = preference
                fixture.committedDefault.value = visible
            }
            awaitLiveApplied(fixture, visible)
            val shown = awaitExpandedSnapshot(fixture, requireLiveArtwork = true)
            assertEquals(arrangement, shown.arrangement)
            val shownBars = awaitWindowBars(statusVisible = true, darkStatusIcons = true, darkNavigationIcons = false)
            val shownLayout = composeRule.runOnIdle { fixture.resolvedPlayerLayout }
            composeRule.runOnIdle { fixture.committedDefault.value = hidden }
            awaitLiveApplied(fixture, hidden)
            val hiddenBars = awaitWindowBars(statusVisible = false, darkNavigationIcons = false)
            assertEquals(shownBars.behavior, hiddenBars.behavior)
            val hiddenGeometry = awaitExpandedSnapshot(fixture, requireLiveArtwork = true)
            assertEquals(shown.frame.generation, hiddenGeometry.frame.generation)
            assertEquals(shown.expanded, hiddenGeometry.expanded)
            assertEquals(shownLayout, composeRule.runOnIdle { fixture.resolvedPlayerLayout })
        }

        val immersiveVisible = visible.copy(appearance = visible.appearance.copy(
            artwork = visible.appearance.artwork.copy(presentation = ModernArtworkPresentation.IMMERSIVE)
        ))
        val immersiveHidden = immersiveVisible.copy(appearance = immersiveVisible.appearance.copy(showStatusBar = false))
        composeRule.runOnIdle { fixture.committedDefault.value = immersiveVisible }
        awaitLiveApplied(fixture, immersiveVisible)
        val immersiveShownGeometry = awaitExpandedSnapshot(fixture, requireLiveArtwork = true)
        awaitWindowBars(statusVisible = true, darkStatusIcons = false, darkNavigationIcons = false)
        composeRule.runOnIdle { fixture.committedDefault.value = immersiveHidden }
        awaitLiveApplied(fixture, immersiveHidden)
        awaitWindowBars(statusVisible = false, darkNavigationIcons = false)
        val immersiveHiddenGeometry = awaitExpandedSnapshot(fixture, requireLiveArtwork = true)
        assertEquals(immersiveShownGeometry.frame.generation, immersiveHiddenGeometry.frame.generation)
        assertEquals(immersiveShownGeometry.expanded, immersiveHiddenGeometry.expanded)
        composeRule.runOnIdle { fixture.committedDefault.value = hidden }
        awaitLiveApplied(fixture, hidden)
        awaitExpandedSnapshot(fixture)

        composeRule.runOnIdle {
            fixture.morph.beginDragWithRange(100f)
            fixture.morph.dragBy(45f)
        }
        composeRule.waitUntil(5_000) { fixture.morph.progress in 0.1f..0.9f }
        awaitWindowBars(statusVisible = false)
        composeRule.runOnIdle { fixture.morph.cancelDrag() }
        awaitExpandedSnapshot(fixture)
        awaitWindowBars(statusVisible = false)

        composeRule.runOnIdle { fixture.lyrics.openLyrics() }
        composeRule.waitUntil(5_000) { fixture.lyrics.lyricsInteractive }
        awaitWindowBars(statusVisible = true, darkStatusIcons = false)
        composeRule.runOnIdle { fixture.lyrics.returnToExpanded() }
        awaitWindowBars(statusVisible = false)

        for ((tablet, identity) in listOf(
            TabletLandscapeTheme.POCKET_ADVANCE to PlayerPresentationIdentity.PocketAdvance,
            TabletLandscapeTheme.POCKET_HORIZON to PlayerPresentationIdentity.PocketHorizon
        )) {
            composeRule.runOnIdle {
                fixture.viewport.value = DpSize(1280.dp, 800.dp)
                fixture.tabletLandscapeTheme.value = tablet
            }
            composeRule.waitUntil(5_000) { fixture.resolvedIdentity == identity }
            awaitWindowBars(statusVisible = false, navigationVisible = false)
            composeRule.runOnIdle { fixture.tabletLandscapeTheme.value = TabletLandscapeTheme.NORMAL_PLAYER }
            awaitLiveApplied(fixture, hidden)
            awaitWindowBars(statusVisible = false)
        }

        composeRule.runOnIdle { fixture.morph.collapse() }
        composeRule.waitUntil(5_000) { fixture.morph.isCollapsedAndIdle }
        awaitWindowBars(statusVisible = true, darkStatusIcons = true, darkNavigationIcons = true)
        mini(fixture).performClick()
        awaitExpandedSnapshot(fixture)
        awaitWindowBars(statusVisible = false, darkNavigationIcons = false)
    }

    @OptIn(ExperimentalTestApi::class)
    @Test fun settingsEditorSaveAsNewAndApplyReachTheLiveDefaultPlayer() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val name = "settings_editor_live_${System.nanoTime()}.preferences_pb"
        val file = context.preferencesDataStoreFile(name)
        val job = SupervisorJob()
        try {
            val scope = CoroutineScope(job + Dispatchers.IO)
            val preferences = AppPreferencesRepository.create(context, scope, name, emptyList())
            val presets = preferences.defaultPlayerPresets
            val authority = DefaultPlayerPresetAuthority(presets, scope)
            val showingSettings = mutableStateOf(true)
            val fixture = tabletFixture(PlayerPresentation.Collapsed).apply {
                useLiveDefaultConfiguration = true
                observeDefaultMorphGeometry = true
                deviceKind.value = PlayerDeviceKind.TABLET
                playing.value = true
                shuffle.value = true
                repeat.value = RepeatMode.ALL
                progress.value = PlaybackProgressUiState(currentPosition = 37_000, duration = 180_000)
                queuedSongs.value = listOf(songs[2], songs[0])
            }
            val original = DefaultPlayerBuiltInPreset.DEFAULT.configurationSnapshot()
            val builtIn = BuiltIn(DefaultPlayerBuiltInPreset.DEFAULT)
            val sourceLayout = original.layout.toRequest()
            val sections = listOf("artwork", "progress", "metadata", "utility_actions", "playback_controls")
                .map { id -> sourceLayout.sections.single { it.sectionId == id } }
                .map { if (it.sectionId == "artwork") it.copy(regionId = "artwork_trailing") else it }
            val intendedLayout = sourceLayout.copy(sections = sections, hiddenElementIds = listOf("artist"))
            val savedTypography = ModernMetadataAppearance(ModernMetadataSize.LARGE, ModernTitleWeight.REGULAR,
                ModernSecondaryMetadataEmphasis.PROMINENT, ModernMetadataSpacing.SPACIOUS)
            val appliedTypography = ModernMetadataAppearance(ModernMetadataSize.COMPACT, ModernTitleWeight.MEDIUM,
                ModernSecondaryMetadataEmphasis.SUBTLE, ModernMetadataSpacing.COMPACT)
            val borderColor = 0xFF49351FL
            val gradientStart = 0xFF243B53L
            val savedControls = original.appearance.controls.copy(
                style = ModernControlStyle.CAPSULE, emphasis = ModernPlayPauseEmphasis.PROMINENT,
                distribution = ModernControlDistribution.SPREAD
            )
            val savedProgress = original.appearance.seekbar.copy(
                style = ModernSeekbarStyle.WAVEFORM_HORIZON, durationDisplay = ModernDurationDisplay.REMAINING,
                timingSize = ModernTimingSize.LARGE, timingPlacement = ModernTimingPlacement.ABOVE
            )
            val appliedControls = original.appearance.controls.copy(
                style = ModernControlStyle.KEYCAPS, emphasis = ModernPlayPauseEmphasis.UNIFORM,
                distribution = ModernControlDistribution.COMPACT
            )
            val appliedProgress = original.appearance.seekbar.copy(
                style = ModernSeekbarStyle.DOT_TRAIL, timingSize = ModernTimingSize.COMPACT
            )
            val savedAppearance = original.appearance.copy(
                background = original.appearance.background.let {
                    it.copy(style = ModernBackgroundStyle.CUSTOM_GRADIENT, gradient = it.gradient.copy(
                        startColorArgb = gradientStart, direction = ModernGradientDirection.HORIZONTAL
                    ))
                },
                artwork = original.appearance.artwork.copy(
                    cornerRounding = ModernArtworkCornerRounding.GENEROUS,
                    borderThickness = ModernArtworkBorderThickness.THICK,
                    borderColorMode = ModernArtworkBorderColorMode.CUSTOM,
                    borderColorArgb = borderColor,
                    presentation = ModernArtworkPresentation.IMMERSIVE,
                    immersiveCoverage = ModernImmersiveArtworkCoverage.COMPACT,
                    immersiveFade = ModernImmersiveArtworkFade.LONG
                ),
                showStatusBar = false,
                metadata = savedTypography,
                controls = savedControls,
                seekbar = savedProgress
            )
            val intended = DefaultPlayerConfigurationSnapshot(
                savedAppearance, normalizeDefaultPlayerLayout(intendedLayout).configuration
            )
            fun catalog() = runBlocking {
                val storage = withTimeout(5_000) { presets.storage.first { it is DefaultPlayerPresetStorage.Writable } }
                (storage as DefaultPlayerPresetStorage.Writable).catalog.state
            }
            fun editTypography(options: ModernMetadataAppearance) {
                composeRule.onNodeWithTag("default_player_editor_appearance_group_track_details")
                    .performScrollTo().performClick()
                val choices = mapOf<String, Enum<*>>(
                    "metadata_size" to options.size,
                    "title_weight" to options.titleWeight,
                    "secondary_metadata_emphasis" to options.secondaryEmphasis,
                    "metadata_spacing" to options.spacing
                )
                for ((field, option) in choices) {
                    composeRule.onNodeWithTag("default_player_appearance_${field}_${option.name}")
                        .performScrollTo().performClick().assertIsSelected()
                }
            }
            fun chooseAppearance(tag: String) = composeRule
                .onNodeWithTag("default_player_appearance_$tag").performScrollTo().performClick().assertIsSelected()
            fun editTransport(controls: ModernControlAppearance, progress: ModernSeekbarAppearance) {
                composeRule.onNodeWithTag("default_player_editor_appearance_group_playback").performScrollTo().performClick()
                chooseAppearance("controls_style_${controls.style.name}")
                chooseAppearance("play_pause_emphasis_${controls.emphasis.name}")
                chooseAppearance("control_distribution_${controls.distribution.name}")
                composeRule.onNodeWithTag("default_player_editor_appearance_group_seekbar").performScrollTo().performClick()
                chooseAppearance("seekbar_style_${progress.style.name}")
                chooseAppearance("duration_display_${progress.durationDisplay.name}")
                chooseAppearance("timing_size_${progress.timingSize.name}")
                chooseAppearance("timing_placement_${progress.timingPlacement.name}")
            }
            fun controlDistance(): Float {
                val previous = composeRule.onNodeWithContentDescription(text(R.string.player_previous_song))
                    .fetchSemanticsNode().boundsInRoot
                val next = composeRule.onNodeWithContentDescription(text(R.string.player_next_song))
                    .fetchSemanticsNode().boundsInRoot
                return next.center.x - previous.center.x
            }
            fun assertRenderedColor(expected: Color, observed: Color) {
                assertEquals(expected.red, observed.red, .03f)
                assertEquals(expected.green, observed.green, .03f)
                assertEquals(expected.blue, observed.blue, .03f)
            }
            composeRule.setContent {
                val storage = authority.storage.collectAsStateWithLifecycle().value
                val settingsContent: (@Composable () -> Unit)? = if (showingSettings.value) {
                    { PresetEditorSettings(fixture.landscapeLayout.value) { showingSettings.value = false } }
                } else null
                CompositionLocalProvider(
                    LocalDefaultPlayerPresetSettings provides DefaultPlayerPresetSettings(
                        storage = storage,
                        onOperation = { action, epoch -> presets.applyManagementAction(action, epoch) },
                        onEditorCommit = presets::commitEditor,
                        onRetry = authority::retry
                    )
                ) {
                    fixture.Content(storage, settingsContent)
                }
            }
            awaitWindowBars(statusVisible = true)
            val initial = catalog()
            assertEquals(builtIn, initial.selectedIdentity)
            assertTrue(initial.customPresets.isEmpty())
            awaitLiveApplied(fixture, original)
            openPresetManagerFromSettings()
            val defaultRow = "defaultPlayerPreset-builtIn-default"
            openProductionEditor(defaultRow, R.string.default_player_presets_customize_copy)
            assertEquals(initial, catalog())
            composeRule.onNodeWithTag("default_player_editor_preview_Balanced").assertIsDisplayed()
            composeRule.onNodeWithTag("default_player_editor_apply").assertDoesNotExist()
            composeRule.onNodeWithTag("default_player_editor_close").performClick()
            awaitProductionPresetManager()
            openProductionEditor(defaultRow, R.string.default_player_presets_customize_copy)
            val song = fixture.current.value!!
            mini(fixture).assertDoesNotExist()
            composeRule.onNodeWithContentDescription(text(R.string.default_player_editor_sample_pause)).performClick()
            composeRule.onNodeWithContentDescription(text(R.string.default_player_editor_sample_play)).assertIsDisplayed()
            composeRule.onNodeWithTag("default_player_editor_sample_seek")
                .performSemanticsAction(SemanticsActions.SetProgress) { it(49_000f) }

            selectEditorCategory(DefaultPlayerEditorCategory.Layout)
            repeat(2) {
                composeRule.onNodeWithTag("default_player_editor_move_up_progress").performScrollTo().performClick()
            }
            composeRule.onNodeWithTag("default_player_editor_placement_artwork_trailing")
                .performScrollTo().performClick().assertIsSelected()
            selectEditorCategory(DefaultPlayerEditorCategory.Visibility)
            composeRule.onNodeWithTag("default_player_editor_visibility_artist").performScrollTo().performClick()
            selectEditorCategory(DefaultPlayerEditorCategory.Appearance)
            composeRule.onNodeWithTag("default_player_editor_appearance_group_background").performScrollTo().performClick()
            val customGradient = chooseAppearance("background_style_CUSTOM_GRADIENT")
            chooseAppearance("gradient_start_swatch_FF243B53")
            chooseAppearance("gradient_direction_HORIZONTAL")
            composeRule.onNodeWithTag("default_player_editor_appearance_group_artwork").performScrollTo().performClick()
            chooseAppearance("corner_rounding_GENEROUS")
            chooseAppearance("border_thickness_THICK")
            chooseAppearance("border_color_mode_CUSTOM")
            chooseAppearance("artwork_border_swatch_FF49351F")
            chooseAppearance("artwork_presentation_IMMERSIVE")
            chooseAppearance("immersive_artwork_coverage_COMPACT")
            chooseAppearance("immersive_artwork_fade_LONG")
            editTypography(savedTypography)
            editTransport(savedControls, savedProgress)
            composeRule.onNodeWithTag("default_player_editor_appearance_group_screen").performScrollTo().performClick()
            composeRule.onNodeWithTag("default_player_editor_show_status_bar")
                .performScrollTo().assertIsOn().performClick().assertIsOff()
            awaitWindowBars(statusVisible = true)
            assertEquals(initial, catalog())
            awaitLiveApplied(fixture, original)

            val save = composeRule.onNodeWithTag("default_player_editor_save_as_new")
            save.performClick()
            composeRule.onNodeWithText(text(R.string.settings_cancel)).performClick()
            customGradient.performScrollTo().assertIsSelected()
            assertEquals(initial, catalog())
            save.performClick()
            composeRule.onNodeWithTag("defaultPlayerPresetName").performTextReplacement("Panel test")
            composeRule.onNodeWithTag("defaultPlayerPresetConfirm").performClick()
            awaitProductionPresetManager()
            val saved = catalog()
            val created = saved.customPresets.single()
            assertEquals("Panel test", created.name)
            assertEquals(created.identity, saved.selectedIdentity)
            assertEquals(intended, created.configuration)
            assertEquals(original, saved.resolve(builtIn)?.configuration)
            awaitLiveApplied(fixture, intended)
            leavePresetSettings()
            mini(fixture).assertIsDisplayed().performClick()
            val balanced = awaitExpandedSnapshot(fixture, requireLiveArtwork = true)
            awaitWindowBars(statusVisible = false)
            assertEquals(DefaultPlayerArrangement.Balanced, balanced.arrangement)
            assertTrue(balanced.expanded.artwork.left > balanced.expanded.text.right)
            assertTrue(placedProgressBounds().bottom <= balanced.expanded.text.top)
            val density = composeRule.onNodeWithTag("player-host").fetchSemanticsNode().layoutInfo.density
            assertEquals(with(density) { 98.4.dp.roundToPx() }.toFloat(), balanced.expanded.playPause.width, 1f)
            val spreadDistance = controlDistance()
            val remaining = composeRule.onNodeWithText("−2:23", useUnmergedTree = true).assertIsDisplayed()
            assertEquals(14.4f, renderedDefaultMetadataLayout("−2:23").layoutInput.style.fontSize.value, .01f)
            assertTrue(remaining.fetchSemanticsNode().boundsInRoot.bottom <= placedProgressBounds().top)
            val background = composeRule.onNodeWithTag("player-host").captureToImage().toPixelMap()
            val gradient = savedAppearance.background.gradient
            // Both mid-height edge pixels are outside the live foreground's horizontal padding.
            assertRenderedColor(Color(gradient.startColorArgb.toInt()), background[1, background.height / 2])
            assertRenderedColor(Color(gradient.endColorArgb.toInt()), background[background.width - 2, background.height / 2])
            val artwork = composeRule.onNodeWithTag(ArtworkViewerEntryTag).assertIsDisplayed().captureToImage().toPixelMap()
            assertRenderedColor(Color(borderColor.toInt()), artwork[artwork.width / 2, 0])
            val horizontalViewport = composeRule.runOnIdle {
                fixture.viewport.value.also { fixture.viewport.value = DpSize(412.dp, 900.dp) }
            }
            val immersive = awaitExpandedSnapshot(fixture, requireLiveArtwork = true)
            assertEquals(DefaultPlayerArrangement.Vertical, immersive.arrangement)
            assertEquals(immersive.expanded.surface.width, immersive.expanded.artwork.width, 1f)
            assertEquals(immersive.expanded.surface.top, immersive.expanded.artwork.top, 1f)
            assertTrue(placedProgressBounds().top >= immersive.expanded.artwork.bottom)
            composeRule.onAllNodesWithTag(ArtworkViewerEntryTag).assertCountEquals(1)
            composeRule.runOnIdle { fixture.viewport.value = horizontalViewport }
            awaitExpandedSnapshot(fixture, requireLiveArtwork = true)
            composeRule.onNodeWithText(song.title).assertIsDisplayed()
            val savedTitleStyle = renderedDefaultMetadataLayout(song.title).layoutInput.style
            assertEquals(28.8f, savedTitleStyle.fontSize.value, 0.01f)
            assertEquals(FontWeight.Normal, savedTitleStyle.fontWeight)
            val savedAlbumStyle = renderedDefaultMetadataLayout(song.album).layoutInput.style
            assertEquals(16.8f, savedAlbumStyle.fontSize.value, 0.01f)
            assertTrue(savedAlbumStyle.color.alpha > 0.68f)
            composeRule.onNodeWithText(song.artist).assertDoesNotExist()
            composeRule.onAllNodesWithContentDescription(text(R.string.player_pause)).assertCountEquals(1)

            composeRule.runOnIdle { fixture.morph.collapse() }
            composeRule.waitUntil(5_000) { composeRule.runOnIdle { fixture.morph.isCollapsedAndIdle } }
            composeRule.runOnIdle { showingSettings.value = true }
            openPresetManagerFromSettings()
            composeRule.onNodeWithTag("defaultPlayerPresetList").performScrollToNode(hasTestTag(defaultRow))
            composeRule.onNodeWithTag(defaultRow).performClick()
            awaitLiveApplied(fixture, original)
            composeRule.onNodeWithTag(defaultRow).assertIsSelected()
            val inactive = catalog()
            val customRow = "defaultPlayerPreset-user-${created.identity.id}"
            openProductionEditor(customRow, R.string.default_player_presets_customize)
            composeRule.onNodeWithText(created.name).assertIsDisplayed()
            assertEquals(inactive, catalog())
            composeRule.onNodeWithTag("default_player_editor_apply").assertIsNotEnabled()
            selectEditorCategory(DefaultPlayerEditorCategory.Visibility)
            composeRule.onNodeWithTag("default_player_editor_visibility_artwork").performScrollTo().performClick()
            selectEditorCategory(DefaultPlayerEditorCategory.Appearance)
            composeRule.onNodeWithTag("default_player_editor_reset_appearance").performScrollTo().performClick()
            editTypography(appliedTypography)
            editTransport(appliedControls, appliedProgress)
            val appliedIntent = DefaultPlayerConfigurationSnapshot(original.appearance.copy(
                metadata = appliedTypography, controls = appliedControls, seekbar = appliedProgress), normalizeDefaultPlayerLayout(
                intendedLayout.copy(hiddenElementIds = listOf("artwork", "artist"))
            ).configuration)
            composeRule.onNodeWithTag("default_player_editor_apply").performClick()
            awaitProductionPresetManager()
            val applied = catalog()
            assertEquals(created.identity, applied.selectedIdentity)
            assertEquals(created.copy(configuration = appliedIntent), applied.customPresets.single())
            assertEquals(original, applied.resolve(builtIn)?.configuration)
            awaitLiveApplied(fixture, appliedIntent)

            openProductionEditor(customRow, R.string.default_player_presets_customize)
            selectEditorCategory(DefaultPlayerEditorCategory.Visibility)
            composeRule.onNodeWithTag("default_player_editor_visibility_artist").performScrollTo().performClick()
            selectEditorCategory(DefaultPlayerEditorCategory.Appearance)
            composeRule.onNodeWithTag("default_player_editor_appearance_group_screen").performScrollTo().performClick()
            composeRule.onNodeWithTag("default_player_editor_show_status_bar")
                .performScrollTo().assertIsOn().performClick().assertIsOff()
            composeRule.onNodeWithTag("default_player_editor_close").performClick()
            composeRule.onNode(hasClickAction() and hasText(text(R.string.default_player_editor_discard)) and
                hasAnyAncestor(isDialog())).performClick()
            awaitProductionPresetManager()
            assertEquals(applied, catalog())
            openProductionEditor(customRow, R.string.default_player_presets_customize)
            composeRule.onNodeWithTag("default_player_editor_category_Layout").assertIsSelected()
            composeRule.onNodeWithTag("default_player_editor_apply").assertIsNotEnabled()
            selectEditorCategory(DefaultPlayerEditorCategory.Visibility)
            composeRule.onNodeWithTag("default_player_editor_visibility_artist").assertIsDisplayed().assertIsOff()
            composeRule.onNodeWithTag("default_player_editor_close").performClick()
            awaitProductionPresetManager()
            assertEquals(applied, catalog())
            leavePresetSettings()
            mini(fixture).assertIsDisplayed().performClick()
            val withoutArtwork = awaitExpandedSnapshot(fixture)
            awaitWindowBars(statusVisible = true)
            assertEquals(DefaultPlayerArrangement.Balanced, withoutArtwork.arrangement)
            assertEquals(with(density) { 52.dp.roundToPx() }.toFloat(), withoutArtwork.expanded.playPause.width, 1f)
            assertTrue(controlDistance() < spreadDistance)
            val total = composeRule.onNodeWithText("3:00", useUnmergedTree = true).assertIsDisplayed()
            assertEquals(10.2f, renderedDefaultMetadataLayout("3:00").layoutInput.style.fontSize.value, .01f)
            assertTrue(total.fetchSemanticsNode().boundsInRoot.top >= placedProgressBounds().bottom)
            val appliedTitleStyle = renderedDefaultMetadataLayout(song.title).layoutInput.style
            assertEquals(20.4f, appliedTitleStyle.fontSize.value, 0.01f)
            assertEquals(FontWeight.Medium, appliedTitleStyle.fontWeight)
            val appliedAlbumStyle = renderedDefaultMetadataLayout(song.album).layoutInput.style
            assertEquals(11.9f, appliedAlbumStyle.fontSize.value, 0.01f)
            assertTrue(appliedAlbumStyle.color.alpha < Color.White.copy(alpha = 0.68f).alpha)
            composeRule.onAllNodesWithTag(ArtworkViewerEntryTag).assertCountEquals(0)
            composeRule.onNodeWithText(song.artist).assertDoesNotExist()
            composeRule.runOnIdle {
                assertEquals(DefaultMorphDestination.Absent,
                    rememberedDefaultMorphBounds(fixture.playerComposition).single().artworkDestination)
                fixture.landscapeLayout.value = ModernLandscapeLayout.WIDE_WAVEFORM
            }
            val wide = awaitExpandedSnapshot(fixture)
            assertEquals(DefaultPlayerArrangement.WideWaveform, wide.arrangement)
            assertTrue(placedProgressBounds().top >= wide.expanded.playPause.bottom)
            composeRule.runOnIdle { fixture.viewport.value = DpSize(412.dp, 900.dp) }
            val vertical = awaitExpandedSnapshot(fixture)
            assertEquals(DefaultPlayerArrangement.Vertical, vertical.arrangement)
            assertTrue(placedProgressBounds().bottom <= vertical.expanded.text.top)
            assertEquals(applied, catalog())
            composeRule.runOnIdle {
                assertSame(song, fixture.current.value)
                assertEquals(37_000, fixture.progress.value.currentPosition)
                assertTrue(fixture.playing.value && fixture.shuffle.value)
                assertEquals(RepeatMode.ALL, fixture.repeat.value)
                assertEquals(listOf(fixture.songs[2], fixture.songs[0]), fixture.queuedSongs.value)
                assertTrue(fixture.calls.isEmpty() && fixture.seeks.isEmpty() && fixture.songSelections.isEmpty())
            }
        } finally {
            runBlocking { job.cancelAndJoin() }
            check(!file.exists() || file.delete())
        }
    }

    private fun renderedDefaultMetadataLayout(expectedText: String): TextLayoutResult {
        val layout = metadataTextLayout(renderedDefaultMetadataNode(expectedText))
        assertEquals("The layout action must measure the requested metadata", expectedText, layout.layoutInput.text.text)
        return layout
    }

    private fun renderedDefaultMetadataNode(expectedText: String): SemanticsNodeInteraction {
        // The clickable player container merges labels and can expose the seekbar clock's text action.
        // Find the text leaf while honoring the semantics cleared on hidden morph and carousel copies.
        val clearsSemantics = SemanticsMatcher("clears semantics") { it.config.isClearingSemantics }
        val exactText = SemanticsMatcher("renders only '$expectedText'") {
            it.config.getOrNull(SemanticsProperties.Text)?.singleOrNull()?.text == expectedText
        }
        return composeRule.onNode(
            exactText and SemanticsMatcher.keyIsDefined(SemanticsActions.GetTextLayoutResult) and
                !clearsSemantics and !hasAnyAncestor(clearsSemantics),
            useUnmergedTree = true
        ).assertIsDisplayed()
    }

    private fun metadataTextLayout(node: SemanticsNodeInteraction): TextLayoutResult {
        val layouts = mutableListOf<TextLayoutResult>()
        node.performSemanticsAction(SemanticsActions.GetTextLayoutResult) { assertTrue(it(layouts)) }
        return layouts.single()
    }

    private fun awaitWindowBars(
        statusVisible: Boolean,
        navigationVisible: Boolean = true,
        darkStatusIcons: Boolean? = null,
        darkNavigationIcons: Boolean? = null
    ): SystemBarPresentation {
        val window = composeRule.activity.window
        var observed: SystemBarPresentation? = null
        try {
            composeRule.waitUntil(5_000) {
                composeRule.runOnUiThread {
                    observed = readSystemBarPresentation(window).takeIf { window.decorView.hasWindowFocus() }
                }
                observed?.let {
                    it.statusBarsVisible == statusVisible && it.navigationBarsVisible == navigationVisible &&
                        (darkStatusIcons == null || it.lightStatusBars == darkStatusIcons) &&
                        (darkNavigationIcons == null || it.lightNavigationBars == darkNavigationIcons)
                } == true
            }
        } catch (error: ComposeTimeoutException) {
            throw AssertionError("Expected focused Activity window status=$statusVisible navigation=$navigationVisible " +
                "darkStatusIcons=$darkStatusIcons darkNavigationIcons=$darkNavigationIcons, observed $observed", error)
        }
        return requireNotNull(observed)
    }

    @Test fun factoryImmersiveSelectionAndEditorCopyReachTheLivePlayer() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val name = "immersive_factory_${System.nanoTime()}.preferences_pb"
        val file = context.preferencesDataStoreFile(name)
        val job = SupervisorJob()
        try {
            val scope = CoroutineScope(job + Dispatchers.IO)
            val presets = AppPreferencesRepository.create(context, scope, name, emptyList()).defaultPlayerPresets
            val authority = DefaultPlayerPresetAuthority(presets, scope)
            val settings = mutableStateOf(true)
            val fixture = tabletFixture(PlayerPresentation.Collapsed).apply {
                useLiveDefaultConfiguration = true
                observeDefaultMorphGeometry = true
                viewport.value = DpSize(412.dp, 900.dp)
            }
            val identity = BuiltIn(DefaultPlayerBuiltInPreset.IMMERSIVE)
            val recipe = identity.preset.configurationSnapshot()
            fun state() = runBlocking {
                val storage = withTimeout(5_000) { authority.storage.first { it is DefaultPlayerPresetStorage.Writable } }
                (storage as DefaultPlayerPresetStorage.Writable).catalog.state
            }
            composeRule.setContent {
                val storage = authority.storage.collectAsStateWithLifecycle().value
                val settingsContent: (@Composable () -> Unit)? = if (settings.value) {
                    { PresetEditorSettings(fixture.landscapeLayout.value) { settings.value = false } }
                } else null
                CompositionLocalProvider(LocalDefaultPlayerPresetSettings provides DefaultPlayerPresetSettings(
                    storage = storage,
                    onOperation = { action, epoch -> presets.applyManagementAction(action, epoch) },
                    onEditorCommit = presets::commitEditor,
                    onRetry = authority::retry
                )) {
                    fixture.Content(storage, settingsContent)
                }
            }
            assertEquals(BuiltIn(DefaultPlayerBuiltInPreset.DEFAULT), state().selectedIdentity)
            openPresetManagerFromSettings()
            val factoryRow = "defaultPlayerPreset-builtIn-immersive"
            composeRule.onNodeWithTag("defaultPlayerPresetList").performScrollToNode(hasTestTag(factoryRow))
            composeRule.onNodeWithText(text(R.string.modern_preset_immersive)).assertIsDisplayed()
            composeRule.onNodeWithTag(factoryRow).performClick()
            awaitLiveApplied(fixture, recipe)
            composeRule.onNodeWithTag(factoryRow).assertIsSelected()
            leavePresetSettings()
            mini(fixture).performClick()
            val below = awaitExpandedSnapshot(fixture, requireLiveArtwork = true)
            assertTrue(below.expanded.text.top > below.expanded.artwork.bottom)

            composeRule.runOnIdle { fixture.morph.collapse() }
            composeRule.waitUntil(5_000) { fixture.morph.isCollapsedAndIdle }
            composeRule.runOnIdle { settings.value = true }
            openPresetManagerFromSettings()
            openProductionEditor(factoryRow, R.string.default_player_presets_customize_copy)
            selectEditorCategory(DefaultPlayerEditorCategory.Appearance)
            composeRule.onNodeWithTag("default_player_editor_appearance_group_artwork")
                .performScrollTo().performClick()
            composeRule.onNodeWithTag("default_player_appearance_immersive_track_details_placement_OVER_FADE")
                .performScrollTo().performClick().assertIsSelected()
            assertEquals(identity, state().selectedIdentity)
            composeRule.onNodeWithTag("default_player_editor_save_as_new").performClick()
            composeRule.onNodeWithTag("defaultPlayerPresetName").performTextReplacement("Stationary cover")
            composeRule.onNodeWithTag("defaultPlayerPresetConfirm").performClick()
            awaitProductionPresetManager()
            val saved = state()
            assertEquals(saved.customPresets.single().identity, saved.selectedIdentity)
            assertEquals(recipe, saved.resolve(identity)?.configuration)
            val overlapRecipe = recipe.copy(appearance = recipe.appearance.copy(artwork = recipe.appearance.artwork.copy(
                immersiveTrackDetailsPlacement = ModernImmersiveTrackDetailsPlacement.OVER_FADE)))
            assertEquals(overlapRecipe, saved.selectedPreset.configuration)
            awaitLiveApplied(fixture, overlapRecipe)
            leavePresetSettings()
            mini(fixture).performClick()
            val over = awaitExpandedSnapshot(fixture, requireLiveArtwork = true)
            assertTrue(over.expanded.text.top < over.expanded.artwork.bottom)
            val viewer = composeRule.onNodeWithTag(ArtworkViewerEntryTag).assertIsDisplayed()
            assertEquals(over.expanded.text.top, viewer.fetchSemanticsNode().boundsInRoot.bottom, 1f)
            composeRule.onAllNodesWithTag(ArtworkViewerEntryTag).assertCountEquals(1)
            viewer.performClick()
            composeRule.runOnIdle {
                assertEquals(listOf(fixture.current.value), fixture.artworks)
                assertTrue(fixture.calls.isEmpty() && fixture.seeks.isEmpty())
            }
        } finally {
            runBlocking { job.cancelAndJoin() }
            file.delete()
        }
    }

    @Test fun persistedPresetSelectionReachesLiveDefaultThroughTheProductionAdapter() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val name = "live_default_presets_${System.nanoTime()}.preferences_pb"
        val file = context.preferencesDataStoreFile(name)
        val job = SupervisorJob()
        try {
            val scope = CoroutineScope(job + Dispatchers.IO)
            val preferences = AppPreferencesRepository.create(
                context = context,
                scope = scope,
                dataStoreFileName = name,
                legacyStores = emptyList()
            )
            val presets = preferences.defaultPlayerPresets
            val fixture = liveDefaultFixture().apply {
                deviceKind.value = PlayerDeviceKind.TABLET
                playing.value = true
                shuffle.value = true
                repeat.value = RepeatMode.ALL
                progress.value = PlaybackProgressUiState(currentPosition = 37_000, duration = 180_000)
            }
            val default = BuiltIn(DefaultPlayerBuiltInPreset.DEFAULT)
            val custom = User("live-layout")
            val authority = DefaultPlayerPresetAuthority(presets, scope)
            val intended = liveRequest(
                fixture, listOf("artist", "total_time"), reorder = true, trailing = true
            ).copy(appearance = ModernAppearancePreset.COLORFUL.appearance())
            runBlocking {
                withTimeout(5_000) {
                    val initialized = authority.storage.first { it is DefaultPlayerPresetStorage.Writable }
                        as DefaultPlayerPresetStorage.Writable
                    assertEquals(default, initialized.catalog.state.selectedIdentity)
                    assertTrue(initialized.catalog.state.customPresets.isEmpty())
                    val created = presets.create(custom.id, "Tablet colors", intended.appearance, intended.layout.toRequest())
                    assertTrue(created is DefaultPlayerPresetWriteResult.Success)
                }
            }
            fun commit(action: DefaultPlayerPresetManagementAction) = runBlocking {
                withTimeout(5_000) {
                    val storage = authority.storage.value as DefaultPlayerPresetStorage.Writable
                    val result = presets.applyManagementAction(action, storage.replacementEpoch)
                    assertTrue("Expected persisted preset operation: $result", result is DefaultPlayerPresetWriteResult.Success)
                }
            }
            var observedCatalog: DefaultPlayerPresetState? = null
            composeRule.setContent {
                val storage = authority.storage.collectAsStateWithLifecycle().value
                SideEffect { observedCatalog = (storage as? DefaultPlayerPresetStorage.Writable)?.catalog?.state }
                fixture.Content(storage)
            }
            composeRule.waitUntil(5_000) { composeRule.runOnIdle { observedCatalog?.selectedIdentity == default } }
            val original = DefaultPlayerConfigurationSnapshot.fromLegacy(ModernPlayerAppearance.Default)
            awaitLiveApplied(fixture, original)
            val before = awaitExpandedSnapshot(fixture, requireLiveArtwork = true)
            assertEquals(DefaultPlayerArrangement.Balanced, before.arrangement)
            assertTrue(before.expanded.artwork.right < before.expanded.text.left)
            val song = fixture.current.value!!
            composeRule.onNodeWithText(song.artist).assertIsDisplayed()

            composeRule.runOnIdle { fixture.morph.updateProgressFromDrag(.55f) }
            commit(DefaultPlayerPresetManagementAction.Select(custom))
            composeRule.waitUntil(5_000) {
                composeRule.runOnIdle { observedCatalog?.selectedIdentity == custom }
            }
            composeRule.runOnIdle {
                assertEquals(intended, observedCatalog?.selectedPreset?.configuration)
                assertTrue(fixture.morph.isDragging)
                assertEquals(original, fixture.liveDefault!!.applied)
                fixture.morph.snapTo(PlayerPresentation.Expanded)
            }
            awaitLiveApplied(fixture, intended)
            val after = awaitExpandedSnapshot(fixture, requireLiveArtwork = true)
            assertTrue(after.expanded.artwork.left > after.expanded.text.right)
            assertTrue(placedProgressBounds().bottom <= after.expanded.playPause.top)
            composeRule.onNodeWithText(song.title).assertIsDisplayed()
            composeRule.onNodeWithText(song.artist).assertDoesNotExist()
            composeRule.onNodeWithText(formatDuration(180_000)).assertDoesNotExist()
            composeRule.onAllNodesWithContentDescription(text(R.string.player_pause)).assertCountEquals(1)

            commit(DefaultPlayerPresetManagementAction.Rename(custom, "Renamed colors"))
            composeRule.waitUntil(5_000) {
                composeRule.runOnIdle { observedCatalog?.customPresets?.singleOrNull()?.name == "Renamed colors" }
            }
            assertEquals(after.frame, awaitExpandedSnapshot(fixture, requireLiveArtwork = true).frame)
            composeRule.runOnIdle { fixture.morph.collapse() }
            composeRule.waitUntil(5_000) { composeRule.runOnIdle { fixture.morph.isCollapsedAndIdle } }
            commit(DefaultPlayerPresetManagementAction.Select(default))
            awaitLiveApplied(fixture, original)
            mini(fixture).assertIsDisplayed().performClick()
            val restored = awaitExpandedSnapshot(fixture, requireLiveArtwork = true)
            assertTrue(restored.expanded.artwork.right < restored.expanded.text.left)
            composeRule.runOnIdle {
                assertEquals(intended, observedCatalog?.resolve(custom)?.configuration)
                assertSame(song, fixture.current.value)
                assertEquals(37_000, fixture.progress.value.currentPosition)
                assertTrue(fixture.calls.isEmpty() && fixture.seeks.isEmpty() && fixture.songSelections.isEmpty())
            }
        } finally {
            runBlocking { job.cancelAndJoin() }
            check(!file.exists() || file.delete())
        }
    }

    private fun openPresetManagerFromSettings() {
        composeRule.onNodeWithContentDescription(text(R.string.default_player_presets_manage))
            .performScrollTo().performClick()
        awaitProductionPresetManager()
    }

    private fun awaitProductionPresetManager() {
        composeRule.waitUntil(5_000) {
            composeRule.onAllNodesWithTag("defaultPlayerPresetList").fetchSemanticsNodes().isNotEmpty()
        }
    }

    private fun openProductionEditor(rowTag: String, action: Int) {
        val usesShortcut = action == R.string.default_player_presets_customize
        val tag = if (usesShortcut) "$rowTag-customize" else "$rowTag-actions"
        composeRule.onNodeWithTag("defaultPlayerPresetList").performScrollToNode(hasTestTag(tag))
        composeRule.onNodeWithTag(tag).performClick()
        if (!usesShortcut) composeRule.onNodeWithText(text(action)).performClick()
    }

    private fun selectEditorCategory(category: DefaultPlayerEditorCategory) {
        composeRule.onNodeWithTag("default_player_editor_category_${category.name}").performClick().assertIsSelected()
    }

    private fun leavePresetSettings() {
        composeRule.runOnIdle { composeRule.activity.onBackPressedDispatcher.onBackPressed() }
        composeRule.onNodeWithContentDescription(text(R.string.settings_back)).performScrollTo().performClick()
    }

    @Composable
    private fun PresetEditorSettings(arrangement: ModernLandscapeLayout, onBack: () -> Unit) {
        SettingsScreen(
            totalSongCount = 3,
            availableFolderCount = 1,
            folderSelectionMode = FolderSelectionMode.ALL,
            selectedFolderCount = 0,
            excludedFolderCount = 0,
            isLibraryRefreshing = false,
            lastLibraryRefreshSummary = null,
            libraryErrorMessage = null,
            onBackClick = onBack,
            onLibraryFoldersClick = {},
            onScanLibraryClick = {},
            onExportBackupClick = {},
            onRestoreBackupClick = {},
            onDiagnosticsClick = {},
            equalizerSummary = "",
            onEqualizerClick = {},
            isSleepTimerActive = false,
            sleepTimerDisplayText = "",
            onSleepTimerClick = {},
            selectedPlayerTheme = PlayerTheme.DEFAULT,
            selectedPlayerThemeTokens = PlayerTheme.DEFAULT.defaultTokens(),
            onPlayerThemeSelected = {},
            onUpdatePlayerThemeTokenOverride = { _, _, _ -> },
            onResetPlayerThemeTokenOverrides = {},
            selectedModernArtworkTransitionStyle = ModernArtworkTransitionStyle.SLIDE,
            onModernArtworkTransitionStyleSelected = {},
            selectedModernLandscapeLayout = arrangement,
            selectedReplayGainMode = ReplayGainMode.OFF,
            onReplayGainModeSelected = {},
            selectedAudioOffloadPreference = AudioOffloadPreference.DISABLED,
            onAudioOffloadPreferenceSelected = {}
        )
    }

    @OptIn(ExperimentalTestApi::class)
    @Test fun liveDefaultKeepsExpandedOwnersWhileReplacementGeometryIsPending() {
        val fixture = liveDefaultFixture()
        composeRule.setContent { fixture.Content() }
        val initial = awaitExpandedSnapshot(fixture, requireLiveArtwork = true)
        val endpoints = fixture.endpoints
        val carousel = composeRule.runOnIdle { fixture.liveDefault!!.carousel!!.state }
        val owner = composeRule.runOnIdle { rememberedDefaultMorphBounds(fixture.playerComposition).single() }
        val obsolete = composeRule.runOnIdle { owner.expandedMeasurements() }
        val song = fixture.current.value!!
        val hidden = liveRequest(fixture, listOf("artwork", "title", "artist", "elapsed_time"), reorder = true)
        composeRule.runOnIdle {
            // Withhold the mini source using the real screen lifetime, keeping the new expanded
            // measurements in the live host but preventing promotion of a complete geometry.
            fixture.miniVisible.value = false
        }
        composeRule.waitForIdle()
        composeRule.runOnIdle { fixture.committedDefault.value = hidden }
        awaitLiveApplied(fixture, hidden)
        composeRule.onAllNodesWithTag(ArtworkViewerEntryTag).assertCountEquals(0)
        composeRule.onNodeWithText(song.title).assertDoesNotExist()
        composeRule.onNodeWithText(song.artist).assertDoesNotExist()
        composeRule.onNodeWithText(song.album).assertIsDisplayed().performClick()
        composeRule.onAllNodesWithContentDescription(text(R.string.player_play)).assertCountEquals(1)
        composeRule.onNodeWithContentDescription(text(R.string.player_play)).performClick()
        composeRule.onNodeWithContentDescription(text(R.string.player_open_queues)).performClick()
        composeRule.onNodeWithContentDescription(text(R.string.player_more_actions)).performClick()
        composeRule.runOnIdle {
            assertEquals(0.dp, fixture.liveDefault!!.layout.artworkSize)
            assertEquals(DefaultMorphDestination.Absent, owner.artworkDestination)
            assertEquals(DefaultMorphDestination.Absent, owner.metadataDestination)
            assertFalse(owner.hasRequiredElements)
            obsolete.artwork(initial.expanded.artwork)
            assertNull(owner.expandedArtwork)
            assertEquals(listOf(song), fixture.openedAlbums)
            assertEquals(listOf("play-pause", "queue", "more"), fixture.calls)
            assertTrue(fixture.seeks.isEmpty())
        }
        val restored = liveRequest(fixture, listOf("artist", "total_time"), trailing = true)
        composeRule.runOnIdle { fixture.committedDefault.value = restored }
        awaitLiveApplied(fixture, restored)
        val artwork = composeRule.onNodeWithTag(ArtworkViewerEntryTag).assertIsDisplayed()
        val pixels = artwork.captureToImage().toPixelMap()
        assertTrue("The pending artwork draws against the pure-black backdrop",
            (0 until pixels.height).any { y -> (0 until pixels.width).any { x ->
                val pixel = pixels[x, y]
                pixel.red > .08f || pixel.green > .08f || pixel.blue > .08f
            } })
        artwork.performClick()
        composeRule.onNodeWithText(song.title).assertIsDisplayed()
        composeRule.onNodeWithText(song.artist).assertDoesNotExist()
        composeRule.runOnIdle {
            assertFalse(owner.hasRequiredElements)
            assertSame(endpoints, fixture.endpoints)
            assertSame(carousel, fixture.liveDefault!!.carousel!!.state)
            fixture.miniVisible.value = true
        }
        val ready = awaitExpandedSnapshot(fixture, requireLiveArtwork = true)
        assertTrue(ready.expanded.artwork.left > ready.expanded.text.right)
        composeRule.onAllNodesWithContentDescription(text(R.string.player_play)).assertCountEquals(1)
        artwork.performClick()
        composeRule.runOnIdle {
            assertEquals(listOf(song, song), fixture.artworks)
            assertSame(song, fixture.current.value)
            assertSame(owner, rememberedDefaultMorphBounds(fixture.playerComposition).single())
            fixture.committedDefault.value = DefaultPlayerConfigurationSnapshot.fromLegacy(fixture.appearance.value)
        }
        awaitLiveApplied(fixture, DefaultPlayerConfigurationSnapshot.fromLegacy(fixture.appearance.value))
        val returned = awaitExpandedSnapshot(fixture, requireLiveArtwork = true)
        assertTrue(returned.expanded.artwork.right < returned.expanded.text.left)
        composeRule.runOnIdle {
            val playPause = owner.expandedPlayPause
            obsolete.playPause(initial.expanded.playPause.translate(0f, 20f))
            assertEquals(playPause, owner.expandedPlayPause)
        }
    }

    @Test fun actualEditorAndLivePortraitAgreeOnNormalizedArtworkAndLargeKeepsItsScaleOnAShorterPhone() {
        val preset = requireNotNull(DefaultPlayerPresetState.empty().resolve(BuiltIn(DefaultPlayerBuiltInPreset.DEFAULT)))
        val session = DefaultPlayerEditorSession(DefaultPlayerEditorDraft.open(preset, "Artwork fixture", 0L))
        val profile = DefaultPlayerEditorPreviewArrangement.Vertical
        val shorterViewport = DpSize(profile.viewport.width, 850.dp)
        val fixture = liveDefaultFixture().apply {
            shellLayout.value = MusicShellLayout()
            playerInsets.value = editorPreviewInsets
            previous.value = null
            next.value = null
        }
        val showingPreview = mutableStateOf(true)
        val useNewPreviewRow = mutableStateOf(true)
        composeRule.setContent {
            if (showingPreview.value) {
                val sample = rememberEditorSample()
                SideEffect {
                    val song = sample.song.copy(displayName = "editor-sample.flac")
                    fixture.current.value = song
                    fixture.librarySongs.value = listOf(song)
                }
                val working = requireNotNull(session.draft).working
                CompositionLocalProvider(LocalDensity provides Density(.5f)) {
                    SazanamiTheme {
                        val resolved = if (useNewPreviewRow.value) profile.rememberProfile(working) else profile.resolve(working)
                        EditorPreviewCanvas(session, working, profile, resolved,
                            Modifier.requiredSize(300.dp, 360.dp))
                    }
                }
            } else fixture.Content()
        }
        // Both renderers reserve the same 16 dp horizontal content margin on each side.
        val usableWidthFraction = (profile.viewport.width - 32.dp) / profile.viewport.width
        fun normalizedWidth(artworkWidth: Float, viewportWidth: Float) =
            artworkWidth / (viewportWidth * usableWidthFraction)

        data class ArtworkGeometry(val width: Float, val gapDp: Float, val usablePixels: Float)

        fun liveArtworkAt(viewport: DpSize): ArtworkGeometry {
            composeRule.runOnIdle {
                fixture.viewport.value = viewport
                showingPreview.value = false
            }
            val live = awaitExpandedSnapshot(fixture, requireLiveArtwork = true)
            assertEquals(DefaultPlayerArrangement.Vertical, live.arrangement)
            val rendered = composeRule.onNodeWithTag(ArtworkViewerEntryTag)
                .assertIsDisplayed().fetchSemanticsNode().boundsInRoot
            assertEquals(rendered.width, live.expanded.artwork.width, 1f)
            assertEquals(rendered.height, rendered.width, 1f)
            val title = renderedDefaultMetadataNode(requireNotNull(fixture.current.value).title)
                .fetchSemanticsNode().boundsInRoot
            val frame = live.frame.boundsInRoot
            return ArtworkGeometry(normalizedWidth(rendered.width, frame.width),
                (title.top - rendered.bottom) * viewport.width.value / frame.width, frame.width * usableWidthFraction)
        }

        fun previewArtwork(): ArtworkGeometry {
            val frame = composeRule.onNodeWithTag("default_player_editor_preview_Vertical")
                .assertIsDisplayed().fetchSemanticsNode().boundsInRoot
            val art = composeRule.onNodeWithTag("default_player_preview_artwork", useUnmergedTree = true)
                .assertIsDisplayed().fetchSemanticsNode().boundsInRoot
            val title = composeRule.onNodeWithText(requireNotNull(fixture.current.value).title, useUnmergedTree = true)
                .assertIsDisplayed().fetchSemanticsNode().boundsInRoot
            return ArtworkGeometry(normalizedWidth(art.width, frame.width),
                (title.top - art.bottom) * profile.viewport.width.value / frame.width, frame.width * usableWidthFraction)
        }

        fun previewProgressAndTransport(): Pair<Float, Float> {
            val progress = composeRule.onNodeWithTag("default_player_preview_progress", useUnmergedTree = true)
                .fetchSemanticsNode().boundsInRoot.top
            val transportLabel = if (composeRule.runOnIdle { session.isSamplePlaying }) {
                R.string.player_pause
            } else R.string.player_play
            val transport = composeRule.onNodeWithContentDescription(text(transportLabel), useUnmergedTree = true)
                .fetchSemanticsNode().boundsInRoot.center.y
            return progress to transport
        }

        val shorterWidths = ModernArtworkSize.entries.associateWith { size ->
            composeRule.runOnIdle {
                session.editAppearance { it.copy(artwork = it.artwork.copy(size = size)) }
                fixture.committedDefault.value = requireNotNull(session.draft).working
                showingPreview.value = true
                useNewPreviewRow.value = false
            }
            val before = previewArtwork()
            val (previousProgress, previousTransport) = previewProgressAndTransport()
            composeRule.runOnIdle { useNewPreviewRow.value = true }
            val after = previewArtwork()
            val (updatedProgress, updatedTransport) = previewProgressAndTransport()
            assertEquals("$size preview progress remains anchored", previousProgress, updatedProgress, 2f)
            assertEquals("$size preview transport remains anchored", previousTransport, updatedTransport, 2f)
            val previewRow = composeRule.onNodeWithTag(DefaultPlayerUtilityRowTag, useUnmergedTree = true)
                .fetchSemanticsNode().boundsInRoot
            val metadataPill = composeRule.onNodeWithTag(DefaultPlayerMetadataPillTag, useUnmergedTree = true)
            val previewPill = metadataPill
                .fetchSemanticsNode().boundsInRoot
            val album = requireNotNull(fixture.current.value).album
            val previewAlbum = composeRule.onNodeWithText(album, useUnmergedTree = true)
                .fetchSemanticsNode().boundsInRoot
            assertEquals(previewRow.left, previewPill.left, 1f)
            assertTrue(previewPill.top >= previewAlbum.bottom - 1f && previewPill.bottom <= previewRow.top + 1f)
            val live = liveArtworkAt(profile.viewport)
            val liveRow = composeRule.onNodeWithTag(DefaultPlayerUtilityRowTag, useUnmergedTree = true)
                .assertIsDisplayed().fetchSemanticsNode().boundsInRoot
            composeRule.waitUntil(5_000) {
                composeRule.onAllNodesWithTag(DefaultPlayerMetadataPillTag, useUnmergedTree = true)
                    .fetchSemanticsNodes().size == 1
            }
            val livePill = metadataPill.assertIsDisplayed().fetchSemanticsNode().boundsInRoot
            val liveAlbum = renderedDefaultMetadataNode(album).fetchSemanticsNode().boundsInRoot
            assertEquals(liveRow.left, livePill.left, 1f)
            assertTrue(livePill.top >= liveAlbum.bottom - 1f && livePill.bottom <= liveRow.top + 1f)
            // The two fitted pixel grids can each round the artwork and frame independently.
            val tolerance = 2f / minOf(after.usablePixels, live.usablePixels)
            assertEquals("$size preview artwork before and after the row", before.width, after.width, tolerance)
            assertEquals("$size matching portrait viewport", after.width, live.width, tolerance)
            assertTrue("$size preview gap before=${before.gapDp} after=${after.gapDp}", after.gapDp > before.gapDp + 5f)
            assertTrue("$size live gap before=${before.gapDp} after=${live.gapDp}", live.gapDp > before.gapDp + 5f)
            // The gap spans two rounded layout edges and the fitted preview uses its own pixel grid.
            val gapTolerance = 3f * profile.viewport.width.value * usableWidthFraction /
                minOf(after.usablePixels, live.usablePixels)
            assertEquals("$size gap at matching viewport", after.gapDp, live.gapDp, gapTolerance)

            val shorterWidth = liveArtworkAt(shorterViewport).width
            if (size == ModernArtworkSize.LARGE) {
                assertEquals("Large on the shorter phone", after.width, shorterWidth, .045f)
            }
            shorterWidth
        }
        assertTrue(shorterWidths.getValue(ModernArtworkSize.STANDARD) > shorterWidths.getValue(ModernArtworkSize.COMPACT))
        assertTrue(shorterWidths.getValue(ModernArtworkSize.LARGE) - shorterWidths.getValue(ModernArtworkSize.STANDARD) > .11f)
    }

    @Test fun previewAndLiveDefaultAgreeOnArtworkAndTransportAtMatchingViewports() =
        assertPreviewAndLiveGeometry(ModernArtworkPresentation.TRADITIONAL)

    @Test fun previewAndLiveImmersiveAgreeAtMatchingViewportsAndBothHorizontalFallbacks() =
        assertPreviewAndLiveGeometry(ModernArtworkPresentation.IMMERSIVE)

    @Test fun previewAndLiveOverFadeShareTheActualOverlapAndHorizontalFallbacks() =
        assertPreviewAndLiveGeometry(ModernArtworkPresentation.IMMERSIVE, ModernImmersiveTrackDetailsPlacement.OVER_FADE)

    private fun assertPreviewAndLiveGeometry(
        presentation: ModernArtworkPresentation,
        placement: ModernImmersiveTrackDetailsPlacement = ModernImmersiveTrackDetailsPlacement.BELOW_ARTWORK
    ) {
        val fixture = liveDefaultFixture()
        val base = fixture.appearance.value
        val request = DefaultPlayerConfigurationSnapshot.fromLegacy(base.copy(
            artwork = base.artwork.copy(presentation = presentation, immersiveTrackDetailsPlacement = placement),
            layout = base.layout.copy(showAudioQualityBadge = false),
            controls = base.controls.copy(
                size = ModernControlSize.LARGE,
                emphasis = ModernPlayPauseEmphasis.PROMINENT,
                distribution = ModernControlDistribution.SPREAD
            ),
            seekbar = base.seekbar.copy(
                style = ModernSeekbarStyle.WAVEFORM_HORIZON,
                waveformSize = ModernWaveformSize.TALL,
                timingSize = ModernTimingSize.LARGE
            )
        ))
        fixture.committedDefault.value = request
        fixture.playerInsets.value = editorPreviewInsets
        val showingPreview = mutableStateOf(true)
        val profileChoice = mutableStateOf(DefaultPlayerEditorPreviewArrangement.Vertical)
        var previewLayout: DefaultPlayerLayout? = null
        composeRule.setContent {
            if (showingPreview.value) {
                val choice = profileChoice.value
                CompositionLocalProvider(LocalDensity provides Density(.25f)) {
                    SazanamiTheme {
                        val profile = choice.rememberProfile(request)
                        SideEffect { previewLayout = profile.layout }
                        Box(Modifier.requiredSize(choice.viewport.width, choice.viewport.height)) {
                            DefaultPlayerPreview(
                                data = DefaultPlayerPreviewData(
                                    song = requireNotNull(fixture.current.value),
                                    currentPosition = 0,
                                    duration = 180_000,
                                    isPlaying = false
                                ),
                                appearance = request.appearance,
                                layout = profile.layout,
                                runtimePlan = profile.plan
                            )
                        }
                    }
                }
            } else fixture.Content()
        }
        fun transportOffsets(preview: Boolean): Pair<Float, Float> {
            // The preview deliberately clears its merged semantics. In live playback measure
            // the actual eligible actions, including the settled primary morph owner.
            fun center(label: Int) = composeRule.onNodeWithContentDescription(text(label), useUnmergedTree = preview)
                .assertIsDisplayed().fetchSemanticsNode().boundsInRoot.center.x
            val play = center(R.string.player_play)
            return play - center(R.string.player_previous_song) to center(R.string.player_next_song) - play
        }
        for (choice in DefaultPlayerEditorPreviewArrangement.entries) {
            composeRule.runOnIdle {
                profileChoice.value = choice
                fixture.viewport.value = choice.viewport
                fixture.landscapeLayout.value = if (choice == DefaultPlayerEditorPreviewArrangement.WideWaveform) {
                    ModernLandscapeLayout.WIDE_WAVEFORM
                } else ModernLandscapeLayout.BALANCED
                showingPreview.value = true
            }
            val previewArtwork = composeRule.onNodeWithTag("default_player_preview_artwork", useUnmergedTree = true)
                .assertIsDisplayed().fetchSemanticsNode().boundsInRoot
            val previewTitle = composeRule.onNodeWithText(requireNotNull(fixture.current.value).title, useUnmergedTree = true)
                .assertIsDisplayed().fetchSemanticsNode().boundsInRoot
            val previewArtist = composeRule.onNodeWithText(requireNotNull(fixture.current.value).artist, useUnmergedTree = true)
                .assertIsDisplayed().fetchSemanticsNode().boundsInRoot
            val previewOffsets = transportOffsets(preview = true)
            composeRule.runOnIdle { showingPreview.value = false }
            val live = awaitExpandedSnapshot(fixture, requireLiveArtwork = true)
            assertEquals(choice.arrangement, live.arrangement)
            composeRule.runOnIdle {
                assertEquals(choice.viewport, fixture.constrainedPlayerViewport)
                assertEquals(previewLayout, fixture.liveDefault!!.layout)
            }
            if (choice == DefaultPlayerEditorPreviewArrangement.Vertical) {
                composeRule.onNodeWithTag(DefaultPlayerUtilityRowTag, useUnmergedTree = true).assertExists()
            } else {
                composeRule.onNodeWithTag(DefaultPlayerUtilityRowTag, useUnmergedTree = true).assertDoesNotExist()
            }
            val renderedArtwork = composeRule.onNodeWithTag(ArtworkViewerEntryTag)
                .assertIsDisplayed().fetchSemanticsNode().boundsInRoot
            val song = requireNotNull(fixture.current.value)
            val liveTitle = renderedDefaultMetadataNode(song.title).fetchSemanticsNode().boundsInRoot
            val liveArtist = renderedDefaultMetadataNode(song.artist).fetchSemanticsNode().boundsInRoot
            assertEquals("$choice title-to-artist spacing", previewArtist.top - previewTitle.bottom,
                liveArtist.top - liveTitle.bottom, 1f)
            assertEquals("$choice artwork width in pixels", previewArtwork.width, live.expanded.artwork.width, 1f)
            assertEquals("$choice rendered artwork width in pixels", previewArtwork.width, renderedArtwork.width, 1f)
            assertEquals("$choice artwork height in pixels", previewArtwork.height, live.expanded.artwork.height, 1f)
            if (choice == DefaultPlayerEditorPreviewArrangement.Vertical &&
                placement == ModernImmersiveTrackDetailsPlacement.OVER_FADE) {
                val previewOverlap = previewArtwork.bottom - previewTitle.top
                val liveOverlap = live.expanded.artwork.bottom - live.expanded.text.top
                assertTrue(previewOverlap > 0f)
                assertEquals(previewOverlap, liveOverlap, 1f)
                assertEquals(live.expanded.text.top, renderedArtwork.bottom, 1f)
            } else {
                assertEquals("$choice rendered artwork height in pixels", previewArtwork.height, renderedArtwork.height, 1f)
            }
            if (presentation == ModernArtworkPresentation.IMMERSIVE &&
                choice == DefaultPlayerEditorPreviewArrangement.Vertical) {
                assertEquals(live.expanded.surface.width, live.expanded.artwork.width, 1f)
                assertEquals(live.expanded.surface.top, live.expanded.artwork.top, 1f)
                assertTrue(live.expanded.artwork.bottom < placedProgressBounds().top)
            }
            val (before, after) = transportOffsets(preview = false)
            // At the fixture density, independently rounded child placements can differ by one pixel.
            assertEquals("$choice previous to primary", previewOffsets.first, before, 1f)
            assertEquals("$choice primary to next", previewOffsets.second, after, 1f)
            composeRule.onAllNodesWithContentDescription(text(R.string.player_play)).assertCountEquals(1)
        }
    }

    @Test fun liveDefaultLegacyRecipesKeepTheEstablishedResolvedGeometry() {
        val fixture = liveDefaultFixture()
        composeRule.setContent { fixture.Content() }
        for ((size, preference, arrangement) in listOf(
            Triple(DpSize(412.dp, 850.dp), ModernLandscapeLayout.BALANCED, DefaultPlayerArrangement.Vertical),
            Triple(DpSize(1200.dp, 720.dp), ModernLandscapeLayout.BALANCED, DefaultPlayerArrangement.Balanced),
            Triple(DpSize(1200.dp, 720.dp), ModernLandscapeLayout.WIDE_WAVEFORM, DefaultPlayerArrangement.WideWaveform)
        )) for (recipe in ModernAppearancePreset.entries) {
            val appearance = recipe.appearance()
            composeRule.runOnIdle {
                fixture.appearance.value = appearance
                fixture.viewport.value = size
                fixture.landscapeLayout.value = preference
            }
            awaitLiveApplied(fixture, DefaultPlayerConfigurationSnapshot.fromLegacy(appearance))
            val rendered = awaitExpandedSnapshot(fixture, requireLiveArtwork = true)
            assertEquals(arrangement, rendered.arrangement)
            composeRule.runOnIdle {
                // requiredSize rounds the requested dp to pixels before BoxWithConstraints
                // converts the constraints back to dp. Compare both paths at that same viewport.
                val viewport = fixture.constrainedPlayerViewport
                val legacyLayout = resolveDefaultPlayerLayout(
                    viewport.width, viewport.height,
                    insets = fixture.playerInsets.value,
                    fontScale = fixture.fontScale.value,
                    appearance = appearance,
                    preferredLandscapeLayout = preference
                )
                val liveLayout = fixture.liveDefault!!.layout
                if (arrangement == DefaultPlayerArrangement.Vertical) {
                    assertNotNull(liveLayout.verticalUtilityHeight)
                    assertEquals(legacyLayout.artworkSize, liveLayout.artworkSize)
                    assertEquals(legacyLayout.safePadding, liveLayout.safePadding)
                    assertEquals(legacyLayout.topContentPadding, liveLayout.topContentPadding)
                } else {
                    assertEquals("$recipe in $arrangement at $viewport", legacyLayout, liveLayout)
                }
                assertTrue(fixture.calls.isEmpty())
            }
        }
    }

    @Test fun liveDefaultDefersLatestRequestThroughReversalAndAppliesItWhileCollapsed() =
        assertLatestRequestThroughReversal(ModernArtworkPresentation.TRADITIONAL)

    @Test fun immersiveMorphDefersLatestConfigurationAcrossReversal() =
        assertLatestRequestThroughReversal(ModernArtworkPresentation.IMMERSIVE)

    private fun assertLatestRequestThroughReversal(presentation: ModernArtworkPresentation) {
        val fixture = liveDefaultFixture().apply {
            if (presentation == ModernArtworkPresentation.IMMERSIVE) {
                viewport.value = DpSize(412.dp, 900.dp)
                appearance.value = appearance.value.copy(artwork = appearance.value.artwork.copy(
                    presentation = presentation,
                    immersiveTrackDetailsPlacement = ModernImmersiveTrackDetailsPlacement.OVER_FADE
                ))
            }
        }
        composeRule.setContent { fixture.Content() }
        val original = awaitExpandedSnapshot(fixture, requireLiveArtwork = true)
        if (presentation == ModernArtworkPresentation.IMMERSIVE) {
            assertTrue(original.expanded.text.top < original.expanded.artwork.bottom)
        }
        val legacy = composeRule.runOnIdle { fixture.liveDefault!!.applied }
        val first = liveRequest(fixture, listOf("artwork"))
        val latest = liveRequest(fixture, listOf("title", "artist", "album"), reorder = true).let {
            it.copy(appearance = it.appearance.copy(
                controls = it.appearance.controls.copy(emphasis = ModernPlayPauseEmphasis.PROMINENT,
                    style = ModernControlStyle.CAPSULE, distribution = ModernControlDistribution.SPREAD),
                seekbar = it.appearance.seekbar.copy(timingSize = ModernTimingSize.LARGE),
                artwork = if (presentation == ModernArtworkPresentation.IMMERSIVE) {
                    it.appearance.artwork.copy(immersiveCoverage = ModernImmersiveArtworkCoverage.EXTENDED)
                } else it.appearance.artwork
            ))
        }
        composeRule.runOnIdle {
            fixture.morph.updateProgressFromDrag(.5f)
            fixture.committedDefault.value = first
        }
        composeRule.runOnIdle {
            assertEquals(legacy, fixture.liveDefault!!.applied)
            fixture.morph.updateProgressFromDrag(.8f)
            fixture.committedDefault.value = latest
            fixture.landscapeLayout.value = ModernLandscapeLayout.WIDE_WAVEFORM
        }
        composeRule.runOnIdle {
            assertEquals(legacy, fixture.liveDefault!!.applied)
            fixture.morph.collapse()
        }
        awaitLiveApplied(fixture, latest)
        mini(fixture).assertIsDisplayed().performClick()
        val expanded = awaitExpandedSnapshot(fixture, requireLiveArtwork = true)
        if (presentation == ModernArtworkPresentation.IMMERSIVE) {
            assertEquals(original.expanded.artwork.width, expanded.expanded.artwork.width, 1f)
            assertTrue(expanded.expanded.artwork.height > original.expanded.artwork.height)
            composeRule.runOnIdle { assertEquals(0.dp, fixture.liveDefault!!.layout.immersiveTrackDetailsInset) }
        }
        val density = composeRule.onNodeWithTag("player-host").fetchSemanticsNode().layoutInfo.density
        assertEquals(with(density) { 98.4.dp.roundToPx() }.toFloat(), expanded.expanded.playPause.width, 1f)
        composeRule.onAllNodesWithContentDescription(text(R.string.player_play)).assertCountEquals(1)
        composeRule.runOnIdle {
            assertEquals(DefaultMorphDestination.Absent,
                rememberedDefaultMorphBounds(fixture.playerComposition).single().metadataDestination)
        }
        composeRule.onAllNodesWithTag(ArtworkViewerEntryTag).assertCountEquals(1)
        composeRule.onNodeWithText(fixture.current.value!!.album).assertDoesNotExist()
        composeRule.runOnIdle { assertTrue(fixture.calls.isEmpty() && fixture.seeks.isEmpty()) }
    }

    @Test fun liveDefaultAdaptsTheSameIntentAcrossArrangementsAndResolvedTabletThemes() {
        val fixture = liveDefaultFixture().apply { deviceKind.value = PlayerDeviceKind.TABLET }
        val request = liveRequest(fixture, listOf("elapsed_time", "total_time"), reorder = true, trailing = true)
        fixture.committedDefault.value = request
        composeRule.setContent { fixture.Content() }
        val balanced = awaitExpandedSnapshot(fixture, requireLiveArtwork = true)
        assertEquals(DefaultPlayerArrangement.Balanced, balanced.arrangement)
        assertTrue(balanced.expanded.artwork.left > balanced.expanded.text.right)
        assertTrue(placedProgressBounds().bottom <= balanced.expanded.playPause.top)
        composeRule.runOnIdle { fixture.landscapeLayout.value = ModernLandscapeLayout.WIDE_WAVEFORM }
        val wide = awaitExpandedSnapshot(fixture, requireLiveArtwork = true)
        assertEquals(DefaultPlayerArrangement.WideWaveform, wide.arrangement)
        assertTrue(placedProgressBounds().top >= wide.expanded.playPause.bottom)
        composeRule.runOnIdle { fixture.viewport.value = DpSize(412.dp, 850.dp) }
        val vertical = awaitExpandedSnapshot(fixture)
        assertEquals(DefaultPlayerArrangement.Vertical, vertical.arrangement)
        assertTrue(placedProgressBounds().bottom <= vertical.expanded.playPause.top)
        composeRule.runOnIdle {
            assertEquals(request.layout.toRequest(), fixture.liveDefault!!.applied.layout.toRequest())
            fixture.viewport.value = DpSize(1280.dp, 800.dp)
            fixture.tabletLandscapeTheme.value = TabletLandscapeTheme.POCKET_ADVANCE
        }
        composeRule.waitUntil(5_000) { fixture.resolvedIdentity == PlayerPresentationIdentity.PocketAdvance }
        val latest = liveRequest(fixture, listOf("artwork", "title"))
        composeRule.runOnIdle {
            assertNull(fixture.liveDefault)
            fixture.committedDefault.value = latest
            fixture.tabletLandscapeTheme.value = TabletLandscapeTheme.POCKET_HORIZON
        }
        composeRule.waitUntil(5_000) { fixture.resolvedIdentity == PlayerPresentationIdentity.PocketHorizon }
        composeRule.runOnIdle {
            assertNull(fixture.liveDefault)
            fixture.tabletLandscapeTheme.value = TabletLandscapeTheme.NORMAL_PLAYER
        }
        awaitLiveApplied(fixture, latest)
        awaitExpandedSnapshot(fixture)
        composeRule.runOnIdle {
            assertEquals(DefaultMorphDestination.Absent,
                rememberedDefaultMorphBounds(fixture.playerComposition).single().artworkDestination)
            assertTrue(fixture.calls.isEmpty() && fixture.seeks.isEmpty())
            assertSame(fixture.songs[1], fixture.current.value)
        }
    }

    @Test fun liveDefaultWaitsForTheActualDirectSeekTransactionBeforeApplying() {
        val fixture = liveDefaultFixture()
        val environment = DirectSeekGestureEnvironment({ DirectScrubAuthority(true, 1, 0, true) }) {}
        composeRule.setContent {
            CompositionLocalProvider(LocalDirectSeekGestureEnvironment provides environment) { fixture.Content() }
        }
        awaitExpandedSnapshot(fixture)
        val latest = liveRequest(fixture, listOf("elapsed_time", "total_time"), reorder = true).let {
            it.copy(appearance = it.appearance.copy(
                seekbar = it.appearance.seekbar.copy(style = ModernSeekbarStyle.DOT_TRAIL,
                    durationDisplay = ModernDurationDisplay.REMAINING, timingPlacement = ModernTimingPlacement.ABOVE)
            ))
        }
        val seek = composeRule.onNode(SemanticsMatcher.keyIsDefined(SemanticsActions.SetProgress), useUnmergedTree = true)
        seek.performTouchInput { down(Offset(width * .25f, centerY)); moveTo(Offset(width * .5f, centerY)) }
        composeRule.runOnIdle { assertTrue(environment.hasActiveDirectSeek); fixture.committedDefault.value = latest }
        composeRule.runOnIdle {
            assertTrue(fixture.seeks.isEmpty())
            assertTrue(fixture.liveDefault!!.applied != latest)
        }
        seek.performTouchInput { moveTo(Offset(width * .7f, centerY)); up() }
        awaitLiveApplied(fixture, latest)
        awaitExpandedSnapshot(fixture)
        composeRule.runOnIdle {
            assertFalse(environment.hasActiveDirectSeek)
            assertEquals(1, fixture.seeks.size)
            assertTrue(fixture.calls.isEmpty())
        }
        seek.performSemanticsAction(SemanticsActions.SetProgress) { it(45_000f) }
        composeRule.runOnIdle { assertEquals(2, fixture.seeks.size); assertEquals(45_000, fixture.seeks.last()) }
    }

    @Test fun liveDefaultRestoresCommittedIntentAndMeasuresAfterStationaryLyricsCloses() {
        val fixture = liveDefaultFixture()
        val restoration = StateRestorationTester(composeRule)
        restoration.setContent { fixture.Content() }
        awaitExpandedSnapshot(fixture)
        composeRule.runOnIdle { fixture.lyrics.openLyrics() }
        composeRule.waitUntil(5_000) { composeRule.runOnIdle { fixture.lyrics.progress == 1f } }
        val latest = liveRequest(fixture, listOf("album", "artist"), trailing = true)
        composeRule.runOnIdle { fixture.committedDefault.value = latest }
        awaitLiveApplied(fixture, latest)
        composeRule.runOnIdle {
            val bounds = rememberedDefaultMorphBounds(fixture.playerComposition).single()
            assertEquals(DefaultMorphDestination.Pending, bounds.playPauseDestination)
            fixture.lyrics.returnToExpanded()
        }
        val current = awaitExpandedSnapshot(fixture, requireLiveArtwork = true)
        val oldOwner = composeRule.runOnIdle { fixture.endpoints }
        restoration.emulateSavedInstanceStateRestore()
        awaitLiveApplied(fixture, latest)
        val restored = awaitExpandedSnapshot(fixture, requireLiveArtwork = true)
        assertRectNear(current.expanded.artwork, restored.expanded.artwork)
        assertRectNear(current.expanded.playPause, restored.expanded.playPause)
        composeRule.runOnIdle {
            assertNotSame(oldOwner, fixture.endpoints)
            assertTrue(fixture.calls.isEmpty() && fixture.seeks.isEmpty())
        }
    }

    @Test fun liveDefaultFloatingArtworkMatchesItsPhysicalDestinationInRtl() {
        val fixture = liveDefaultFixture()
        fixture.committedDefault.value = liveRequest(fixture, emptyList(), trailing = true)
        composeRule.setContent {
            CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Rtl) { fixture.Content() }
        }
        val snapshot = awaitExpandedSnapshot(fixture, requireLiveArtwork = true)
        assertTrue(snapshot.expanded.artwork.right < snapshot.expanded.text.left)
        val artwork = composeRule.onNodeWithTag(ArtworkViewerEntryTag).fetchSemanticsNode().boundsInRoot
        assertRectNear(snapshot.expanded.artwork, artwork)
    }

    @Test fun liveDefaultFittingVerticalSupportsRealCollapseAndLyricsGestures() {
        val fixture = liveDefaultFixture().apply {
            viewport.value = DpSize(412.dp, 940.dp)
            provideLyricsForCurrentSong = true
        }
        composeRule.setContent { fixture.Content() }
        val legacy = awaitExpandedSnapshot(fixture, requireLiveArtwork = true)
        assertEquals(DefaultPlayerArrangement.Vertical, legacy.arrangement)
        val root = composeRule.onRoot()
        val origin = root.fetchSemanticsNode().positionInRoot
        val host = legacy.frame.boundsInRoot
        val center = host.center - origin
        root.performTouchInput {
            swipe(center - Offset(0f, host.height * .20f), center + Offset(0f, host.height * .25f))
        }
        awaitDragCollapseAndReopen(fixture, host.height, requireArtwork = true)

        val reordered = liveRequest(fixture, emptyList(), reorder = true)
        val artworkHidden = liveRequest(fixture, listOf("artwork"))
        for ((intent, hasArtwork) in listOf(reordered to true, artworkHidden to false)) {
            composeRule.runOnIdle { fixture.committedDefault.value = intent }
            awaitLiveApplied(fixture, intent)
            awaitExpandedSnapshot(fixture, requireLiveArtwork = hasArtwork)
            val scroll = defaultVerticalScrollNode()
            val (value, maximum) = defaultVerticalScrollRange(scroll)
            assertEquals(0f, value, 0f)
            assertEquals("The measured content must fit for this case", 0f, maximum, 0f)
            val start = scroll.fetchSemanticsNode().boundsInRoot.center - origin

            root.performTouchInput {
                down(start)
                moveBy(Offset(0f, host.height * .21f))
            }
            composeRule.runOnIdle {
                assertTrue(fixture.morph.isDragging)
                assertTrue(fixture.morph.progress > 0f && fixture.morph.progress < 1f)
            }
            root.performTouchInput { cancel() }
            awaitExpandedSnapshot(fixture, requireLiveArtwork = hasArtwork)
            composeRule.runOnIdle { assertFalse(fixture.morph.isDragging) }

            if (hasArtwork) {
                root.performTouchInput {
                    down(start)
                    moveBy(Offset(0f, host.height * .26f))
                }
                val intermediate = composeRule.runOnIdle { fixture.morph.progress }
                root.performTouchInput { moveBy(Offset(0f, -host.height * .22f)) }
                composeRule.runOnIdle {
                    assertTrue(fixture.morph.isDragging && fixture.morph.progress > intermediate)
                    assertEquals(0f, fixture.lyrics.progress, 0f)
                }
                root.performTouchInput { advanceEventTime(150); up() }
                awaitExpandedSnapshot(fixture, requireLiveArtwork = true)
            }

            fun beginLyricsDrag() {
                root.performTouchInput {
                    down(start)
                    moveBy(Offset(0f, -host.height * .20f))
                }
                composeRule.runOnIdle {
                    assertTrue(fixture.lyrics.isDragging)
                    assertTrue(fixture.lyrics.progress > 0f && fixture.lyrics.progress < 1f)
                    assertEquals(1f, fixture.morph.progress, 0f)
                }
            }
            if (!hasArtwork) {
                beginLyricsDrag()
                root.performTouchInput { cancel() }
                awaitExpandedSnapshot(fixture)
                composeRule.runOnIdle {
                    assertFalse(fixture.lyrics.isDragging)
                    assertEquals(PlayerSurfaceState.EXPANDED, fixture.lyrics.settledSurface)
                }
            }
            beginLyricsDrag()
            // The next event arrives after the lyrics input fence is composed.
            root.performTouchInput {
                moveBy(Offset(0f, -host.height * .20f))
                up()
            }
            awaitGestureLyricsAndReturn(fixture, requireArtwork = hasArtwork)
            composeRule.runOnIdle { assertEquals(intent, fixture.liveDefault?.applied) }

            root.performTouchInput {
                down(start - Offset(0f, host.height * .15f))
                moveBy(Offset(0f, host.height * .24f))
            }
            composeRule.runOnIdle {
                assertTrue(fixture.morph.isDragging)
                assertTrue(fixture.morph.progress > 0f && fixture.morph.progress < 1f)
            }
            root.performTouchInput {
                moveBy(Offset(0f, host.height * .23f))
                up()
            }
            awaitDragCollapseAndReopen(fixture, host.height, requireArtwork = hasArtwork)
        }
        composeRule.runOnIdle { assertTrue(fixture.calls.isEmpty() && fixture.seeks.isEmpty()) }
    }

    @Test fun liveDefaultNonScrollableReversalAndCancellationKeepLyricsAndPlayerInputConsistent() {
        val fixture = liveDefaultFixture().apply {
            viewport.value = DpSize(412.dp, 940.dp)
            provideLyricsForCurrentSong = true
        }
        composeRule.setContent { fixture.Content() }
        val expanded = awaitExpandedSnapshot(fixture, requireLiveArtwork = true)
        composeRule.runOnIdle {
            assertEquals(DefaultPlayerArrangement.Vertical, expanded.arrangement)
            assertFalse(requireNotNull(fixture.liveDefault).usesVerticalScroll)
        }
        val root = composeRule.onRoot()
        val host = expanded.frame.boundsInRoot
        val center = host.center - root.fetchSemanticsNode().positionInRoot
        val play = composeRule.onNodeWithContentDescription(text(R.string.player_play))

        fun assertLyricsClosed(expectedRequests: Int) {
            composeRule.runOnIdle {
                assertEquals(expectedRequests, fixture.lyricsOpeningRequests)
                assertEquals(PlayerSurfaceState.EXPANDED, fixture.lyrics.settledSurface)
                assertEquals(0f, fixture.lyrics.progress, 0f)
                assertFalse(fixture.lyrics.isDragging)
                assertFalse(fixture.lyrics.lyricsOwnsInput)
                assertFalse(fixture.lyricsVisible.value)
            }
            composeRule.onNodeWithTag(LyricsScreenTag).assertDoesNotExist()
        }

        root.performTouchInput {
            down(center)
            moveBy(Offset(0f, host.height * .14f))
        }
        composeRule.runOnIdle {
            assertTrue(fixture.morph.isDragging)
            assertTrue(fixture.morph.progress > 0f && fixture.morph.progress < 1f)
        }
        root.performTouchInput { moveBy(Offset(0f, -host.height * .22f)) }
        composeRule.runOnIdle {
            assertTrue(fixture.morph.isDragging)
            assertEquals(1f, fixture.morph.progress, 0f)
        }
        // Deliver another upward sample after the morph has visibly returned to full expansion.
        root.performTouchInput { moveBy(Offset(0f, -host.height * .08f)) }
        assertLyricsClosed(expectedRequests = 0)
        root.performTouchInput { advanceEventTime(150); up() }
        awaitExpandedSnapshot(fixture, requireLiveArtwork = true)
        assertLyricsClosed(expectedRequests = 0)
        play.assertIsDisplayed().assertIsEnabled().performTouchInput { click() }
        composeRule.runOnIdle { assertEquals(listOf("play-pause"), fixture.calls) }

        root.performTouchInput {
            down(center - Offset(0f, host.height * .15f))
            moveBy(Offset(0f, host.height * .36f))
        }
        composeRule.runOnIdle {
            assertTrue(fixture.morph.isDragging)
            assertTrue(fixture.morph.progress < 1f)
        }
        root.performTouchInput { cancel() }
        awaitExpandedSnapshot(fixture, requireLiveArtwork = true)
        assertLyricsClosed(expectedRequests = 0)

        root.performTouchInput {
            down(center)
            moveBy(Offset(0f, -host.height * .28f))
        }
        composeRule.runOnIdle {
            assertTrue(fixture.lyrics.isDragging)
            assertTrue(fixture.lyrics.progress >= PlayerLyricsTransitionState.OPEN_THRESHOLD)
            assertEquals(1, fixture.lyricsOpeningRequests)
        }
        root.performTouchInput { cancel() }
        composeRule.waitUntil("cancelled lyrics drag returns to the expanded player", 5_000) {
            fixture.lyrics.progress == 0f && !fixture.lyricsVisible.value
        }
        awaitExpandedSnapshot(fixture, requireLiveArtwork = true)
        assertLyricsClosed(expectedRequests = 1)
        play.assertIsDisplayed().assertIsEnabled().performTouchInput { click() }

        root.performTouchInput {
            swipe(center, center - Offset(0f, host.height * .40f))
        }
        awaitGestureLyricsAndReturn(fixture, requireArtwork = true)
        assertLyricsClosed(expectedRequests = 2)
        composeRule.runOnIdle {
            assertEquals(listOf("play-pause", "play-pause"), fixture.calls)
            assertTrue(fixture.seeks.isEmpty())
        }
    }

    @OptIn(ExperimentalTestApi::class)
    @Test fun ordinaryImmersiveFittingKeepsRealControlsStationaryAndBothVerticalGesturesWork() {
        val fixture = liveDefaultFixture { song ->
            song.copy(title = "A long track title that wraps all the way to the next line in the stationary player",
                displayName = "${song.id}.flac", dateModifiedEpochSeconds = 8001L)
        }.apply {
            viewport.value = DpSize(412.dp, 760.dp)
            playerInsets.value = DefaultPlayerInsets(top = 24.dp, bottom = 24.dp)
            provideLyricsForCurrentSong = true
            val base = DefaultPlayerBuiltInPreset.IMMERSIVE.configurationSnapshot().appearance
            appearance.value = base.copy(
                artwork = base.artwork.copy(immersiveCoverage = ModernImmersiveArtworkCoverage.EXTENDED,
                    immersiveTrackDetailsPlacement = ModernImmersiveTrackDetailsPlacement.BELOW_ARTWORK),
                controls = base.controls.copy(size = ModernControlSize.LARGE)
            )
        }
        composeRule.setContent { fixture.Content() }
        val expanded = awaitExpandedSnapshot(fixture, requireLiveArtwork = true)
        assertEquals(DefaultPlayerArrangement.Vertical, expanded.arrangement)
        val title = requireNotNull(fixture.current.value).title
        assertEquals(2, renderedDefaultMetadataLayout(title).lineCount)
        composeRule.waitUntil(5_000) {
            composeRule.onAllNodesWithText("FLAC", substring = true).fetchSemanticsNodes().isNotEmpty()
        }
        composeRule.onNodeWithText("FLAC", substring = true).assertIsDisplayed()
        assertTrue(expanded.expanded.text.top > expanded.expanded.artwork.bottom)
        assertTrue(placedProgressBounds().top > expanded.expanded.artwork.bottom)
        val host = expanded.frame.boundsInRoot
        val scrolls = composeRule.onAllNodes(
            SemanticsMatcher.keyIsDefined(SemanticsProperties.VerticalScrollAxisRange) and
                hasAnyAncestor(hasTestTag("player-host")), useUnmergedTree = true).fetchSemanticsNodes()
        composeRule.runOnIdle {
            assertTrue(scrolls.all { it.config[SemanticsProperties.VerticalScrollAxisRange].maxValue() == 0f })
        }
        for (action in listOf(R.string.player_previous_song, R.string.player_play, R.string.player_next_song)) {
            val node = composeRule.onNodeWithContentDescription(text(action)).assertIsDisplayed()
            assertInside(host, node.fetchSemanticsNode().boundsInRoot)
        }
        composeRule.onAllNodesWithContentDescription(text(R.string.player_play)).assertCountEquals(1)
        composeRule.runOnIdle {
            fixture.progress.value = PlaybackProgressUiState(currentPosition = 73_000, duration = 180_000)
        }
        val afterPositionChange = awaitExpandedSnapshot(fixture, requireLiveArtwork = true)
        assertEquals(expanded.frame.generation, afterPositionChange.frame.generation)
        assertEquals(expanded.expanded, afterPositionChange.expanded)
        val root = composeRule.onRoot()
        val center = host.center - root.fetchSemanticsNode().positionInRoot
        root.performTouchInput {
            down(center + Offset(0f, host.height * .12f))
            moveBy(Offset(0f, -host.height * .20f))
        }
        composeRule.runOnIdle { assertTrue(fixture.lyrics.isDragging) }
        root.performTouchInput { moveBy(Offset(0f, -host.height * .21f)); up() }
        awaitGestureLyricsAndReturn(fixture, requireArtwork = true)
        assertEquals(expanded.expanded, awaitExpandedSnapshot(fixture, requireLiveArtwork = true).expanded)
        root.performTouchInput {
            down(center - Offset(0f, host.height * .15f))
            moveBy(Offset(0f, host.height * .24f))
        }
        composeRule.runOnIdle { assertTrue(fixture.morph.isDragging) }
        root.performTouchInput { moveBy(Offset(0f, host.height * .23f)); up() }
        awaitDragCollapseAndReopen(fixture, host.height, requireArtwork = true)
        composeRule.runOnIdle { assertTrue(fixture.calls.isEmpty() && fixture.seeks.isEmpty()) }
    }

    @Test fun liveDefaultOverflowScrollKeepsOwnershipAndBothBoundaryGesturesWork() =
        assertOverflowBoundaryGestures(ModernArtworkPresentation.TRADITIONAL)

    @Test fun immersiveArtworkScrollsWithContentAndPreservesBothBoundaryGestures() =
        assertOverflowBoundaryGestures(ModernArtworkPresentation.IMMERSIVE)

    private fun assertOverflowBoundaryGestures(presentation: ModernArtworkPresentation) {
        val fixture = liveDefaultFixture().apply {
            viewport.value = DpSize(412.dp, 308.dp)
            fontScale.value = 1.6f
            val appearance = tallerPlayerAppearance()
            this.appearance.value = appearance.copy(artwork = appearance.artwork.copy(
                presentation = presentation,
                immersiveCoverage = ModernImmersiveArtworkCoverage.EXTENDED
            ))
            provideLyricsForCurrentSong = true
        }
        val request = DefaultPlayerLayoutRequest(hiddenElementIds = listOf("artist", "total_time"))
        val order = listOf("artwork", "utility_actions", "metadata", "progress", "playback_controls")
        fixture.committedDefault.value = DefaultPlayerConfigurationSnapshot(
            fixture.appearance.value, normalizeDefaultPlayerLayout(request.copy(
                sections = order.map { id -> request.sections.single { it.sectionId == id } }
            )).configuration
        )
        fun stage(message: String) {
            Log.i("DefaultPlayerGesture", "overflow: $message")
        }
        stage("mounting and waiting for expanded geometry")
        composeRule.setContent { fixture.Content() }
        val snapshot = awaitExpandedSnapshot(fixture, requireLiveArtwork = true)
        assertEquals(DefaultPlayerArrangement.Vertical, snapshot.arrangement)
        stage("reading measured overflow and checking offscreen play/pause")
        val scroll = defaultVerticalScrollNode()
        val scrollSemantics = scroll.fetchSemanticsNode()
        val range = scrollSemantics.config[SemanticsProperties.VerticalScrollAxisRange]
        val (top, maximum) = composeRule.runOnIdle { range.value() to range.maxValue() }
        assertEquals(0f, top, 0f)
        assertTrue("Expected enough measured overflow to start one pixel from the bottom", maximum > 1f)
        val root = composeRule.onRoot()
        val bounds = scrollSemantics.boundsInRoot
        val scrollCenter = bounds.center - root.fetchSemanticsNode().positionInRoot
        val travel = Offset(0f, bounds.height * .39f)
        val play = composeRule.onNodeWithContentDescription(text(R.string.player_play))
        play.assert(hasAnyAncestor(hasScrollAction())).assertIsNotDisplayed()

        fun assertStillExpanded(previousLyricsRequests: Int) {
            composeRule.runOnIdle {
                assertFalse(fixture.morph.isDragging)
                assertFalse(fixture.lyrics.isDragging)
                assertEquals(1f, fixture.morph.progress, 0f)
                assertEquals(PlayerPresentation.Expanded, fixture.morph.targetPresentation)
                assertEquals(0f, fixture.lyrics.progress, 0f)
                assertEquals(PlayerSurfaceState.EXPANDED, fixture.lyrics.settledSurface)
                assertEquals(previousLyricsRequests, fixture.lyricsOpeningRequests)
            }
        }

        fun dragTowardEdge(towardBottom: Boolean) {
            val previousLyricsRequests = composeRule.runOnIdle { fixture.lyricsOpeningRequests }
            val delta = if (towardBottom) -travel else travel
            root.performTouchInput {
                down(scrollCenter - delta)
                moveBy(delta, delayMillis = 120)
                moveBy(delta, delayMillis = 120)
                advanceEventTime(150)
                up()
            }
            assertStillExpanded(previousLyricsRequests)
        }

        fun accessibilityScrollTo(offset: Float) {
            val previousLyricsRequests = composeRule.runOnIdle { fixture.lyricsOpeningRequests }
            val delta = offset - range.value()
            stage("accessibility scroll to $offset of $maximum (delta $delta)")
            if (delta != 0f) {
                scroll.performSemanticsAction(SemanticsActions.ScrollBy) { assertTrue(it(0f, delta)) }
            }
            // performScrollTo retries until geometry aligns. ScrollBy requests the known offset
            // once, and polling the captured state never nests a semantics lookup or idle wait.
            composeRule.waitUntil("scroll offset $offset of $maximum", 5_000) { range.value() == offset }
            assertStillExpanded(previousLyricsRequests)
        }

        stage("ordinary touch scroll from top")
        dragTowardEdge(towardBottom = true)
        assertTrue(range.value() > top)

        accessibilityScrollTo(maximum)
        stage("checking offscreen play/pause after accessibility scroll")
        play.assertIsDisplayed()
        if (presentation == ModernArtworkPresentation.IMMERSIVE) {
            composeRule.onNodeWithTag(ArtworkViewerEntryTag).assertIsNotDisplayed()
        }
        accessibilityScrollTo(maximum - 1f)
        // This drag starts with content left to scroll. Reaching the bottom during that
        // same drag must not turn the rest of its movement into opening lyrics.
        stage("touch scroll across bottom edge")
        dragTowardEdge(towardBottom = true)
        assertEquals(maximum, range.value(), 0f)

        stage("fresh upward drag at bottom")
        root.performTouchInput { swipe(scrollCenter + travel, scrollCenter - travel) }
        awaitGestureLyricsAndReturn(fixture, requireArtwork = false, onStage = ::stage)
        assertEquals(maximum, range.value(), 0f)

        if (presentation == ModernArtworkPresentation.IMMERSIVE) {
            stage("resize scrolled content to a fitting viewport and back")
            composeRule.runOnIdle {
                fixture.viewport.value = DpSize(412.dp, 1_020.dp)
                fixture.fontScale.value = 1f
            }
            val fitted = awaitExpandedSnapshot(fixture, requireLiveArtwork = true)
            assertEquals(fitted.expanded.surface.top, fitted.expanded.artwork.top, 1f)
            composeRule.onNodeWithTag(ArtworkViewerEntryTag).assertIsDisplayed()
            composeRule.runOnIdle {
                fixture.viewport.value = DpSize(412.dp, 308.dp)
                fixture.fontScale.value = 1.6f
            }
            awaitExpandedSnapshot(fixture, requireLiveArtwork = true)
            val restoredRange = defaultVerticalScrollRange(defaultVerticalScrollNode())
            assertEquals(0f, restoredRange.first, 0f)
            assertEquals(maximum, restoredRange.second, 0f)
            accessibilityScrollTo(maximum)
        }

        stage("ordinary touch scroll from bottom")
        dragTowardEdge(towardBottom = false)
        assertTrue(range.value() < maximum)
        accessibilityScrollTo(0f)
        composeRule.onNodeWithTag(ArtworkViewerEntryTag).assertIsDisplayed()

        stage("fresh downward drag at top")
        root.performTouchInput { swipe(scrollCenter - travel, scrollCenter + travel) }
        composeRule.waitUntil("player collapsed after fresh top-edge drag", 5_000) {
            fixture.morph.isCollapsedAndIdle
        }
        composeRule.runOnIdle { assertTrue(fixture.calls.isEmpty() && fixture.seeks.isEmpty()) }
        stage("completed")
    }

    @Test fun liveDefaultTypographyOverflowKeepsControlsReachableAndBoundaryGesturesWorking() {
        val fixture = liveDefaultFixture { song ->
            song.copy(title = "波の記憶 · Canción del océano · 바다의 기억 · ${song.title} · ".repeat(3),
                album = "Recuerdos junto al mar · 海辺の記憶 · 바닷가의 기억 · ${song.title}")
        }.apply {
            viewport.value = DpSize(412.dp, 360.dp)
            fontScale.value = 1.7f
            provideLyricsForCurrentSong = true
            committedDefault.value = DefaultPlayerConfigurationSnapshot.fromLegacy(appearance.value.copy(
                metadata = ModernMetadataAppearance(size = ModernMetadataSize.LARGE, spacing = ModernMetadataSpacing.SPACIOUS)
            ))
        }
        composeRule.setContent { fixture.Content() }
        assertEquals(DefaultPlayerArrangement.Vertical, awaitExpandedSnapshot(fixture, requireLiveArtwork = true).arrangement)
        composeRule.runOnIdle {
            val live = requireNotNull(fixture.liveDefault)
            assertEquals(DefaultPlayerConfigurationSnapshot.fromLegacy(live.applied.appearance).layout, live.applied.layout)
            assertTrue(live.layout.scrollVertical)
        }
        val song = requireNotNull(fixture.current.value)
        val scrollChild = hasAnyAncestor(hasScrollAction())
        val expandedTitle = metadataTextLayout(composeRule.onNode(hasText(song.title) and scrollChild, useUnmergedTree = true))
        assertEquals(2, expandedTitle.lineCount)
        assertEquals(28.8f, expandedTitle.layoutInput.style.fontSize.value, 0.01f)
        val expandedAlbum = metadataTextLayout(composeRule.onNode(hasText(song.album) and scrollChild, useUnmergedTree = true))
        assertEquals(1, expandedAlbum.lineCount)

        val scroll = defaultVerticalScrollNode()
        val scrollNode = scroll.fetchSemanticsNode()
        val range = scrollNode.config[SemanticsProperties.VerticalScrollAxisRange]
        val (top, max) = composeRule.runOnIdle { range.value() to range.maxValue() }
        assertEquals(0f, top, 0f)
        assertTrue(max > 0f)
        val play = composeRule.onNodeWithContentDescription(text(R.string.player_play))
        play.assert(scrollChild).assertIsNotDisplayed()
        fun scrollTo(offset: Float) {
            scroll.performSemanticsAction(SemanticsActions.ScrollBy) { assertTrue(it(0f, offset - range.value())) }
            composeRule.waitUntil("typography scroll position $offset", 5_000) { range.value() == offset }
            composeRule.runOnIdle {
                assertEquals(PlayerPresentation.Expanded, fixture.morph.settledPresentation)
                assertEquals(PlayerSurfaceState.EXPANDED, fixture.lyrics.settledSurface)
            }
        }
        val root = composeRule.onRoot()
        val center = scrollNode.boundsInRoot.center - root.fetchSemanticsNode().positionInRoot
        val travel = Offset(0f, scrollNode.boundsInRoot.height * .39f)
        scrollTo(max)
        play.assertIsDisplayed()
        composeRule.onAllNodesWithContentDescription(text(R.string.player_play)).assertCountEquals(1)
        root.performTouchInput { swipe(center + travel, center - travel) }
        awaitGestureLyricsAndReturn(fixture, requireArtwork = false)
        scrollTo(0f)
        root.performTouchInput { swipe(center - travel, center + travel) }
        composeRule.waitUntil("collapsed after a fresh top-edge drag", 5_000) { fixture.morph.isCollapsedAndIdle }
        val miniTitle = metadataTextLayout(composeRule.onNodeWithText(song.title))
        assertEquals(16f, miniTitle.layoutInput.style.fontSize.value, 0.01f)
        composeRule.runOnIdle { assertTrue(fixture.calls.isEmpty() && fixture.seeks.isEmpty()) }
    }

    @Test fun liveDefaultTransportOverflowKeepsOneReachablePlayPauseOwner() {
        val fixture = liveDefaultFixture().apply {
            viewport.value = DpSize(412.dp, 360.dp)
            fontScale.value = 1.5f
            val base = appearance.value
            committedDefault.value = DefaultPlayerConfigurationSnapshot.fromLegacy(base.copy(
                controls = base.controls.copy(style = ModernControlStyle.CAPSULE, size = ModernControlSize.LARGE,
                    emphasis = ModernPlayPauseEmphasis.PROMINENT, distribution = ModernControlDistribution.COMPACT),
                seekbar = base.seekbar.copy(style = ModernSeekbarStyle.WAVEFORM_HORIZON, waveformSize = ModernWaveformSize.TALL,
                    timingPlacement = ModernTimingPlacement.ABOVE, timingSize = ModernTimingSize.LARGE)
            ))
        }
        composeRule.setContent { fixture.Content() }
        val snapshot = awaitExpandedSnapshot(fixture, requireLiveArtwork = true)
        assertEquals(DefaultPlayerArrangement.Vertical, snapshot.arrangement)
        composeRule.runOnIdle {
            val live = requireNotNull(fixture.liveDefault)
            assertEquals(DefaultPlayerConfigurationSnapshot.fromLegacy(live.applied.appearance).layout, live.applied.layout)
            assertTrue(live.layout.scrollVertical)
        }
        val scroll = defaultVerticalScrollNode()
        val range = scroll.fetchSemanticsNode().config[SemanticsProperties.VerticalScrollAxisRange]
        assertTrue(composeRule.runOnIdle { range.maxValue() > 0f })
        val play = composeRule.onNodeWithContentDescription(text(R.string.player_play))
        play.assert(hasAnyAncestor(hasScrollAction())).assertIsNotDisplayed()
        scroll.performSemanticsAction(SemanticsActions.ScrollBy) { assertTrue(it(0f, range.maxValue())) }
        composeRule.waitUntil("transport reaches the end of the actual scroll flow", 5_000) {
            range.value() == range.maxValue()
        }
        play.assertIsDisplayed().performClick()
        composeRule.onAllNodesWithContentDescription(text(R.string.player_play)).assertCountEquals(1)
        composeRule.runOnIdle {
            assertEquals(listOf("play-pause"), fixture.calls)
            assertEquals(PlayerPresentation.Expanded, fixture.morph.settledPresentation)
            assertEquals(PlayerSurfaceState.EXPANDED, fixture.lyrics.settledSurface)
            assertTrue(fixture.seeks.isEmpty())
        }
    }

    @Test fun liveDefaultCustomVerticalPreservesDirectSeekAndArtworkSwipe() =
        assertCustomVerticalSeekAndSwipe(ModernArtworkPresentation.TRADITIONAL)

    @Test fun liveImmersiveVerticalPreservesDirectSeekAndArtworkSwipe() =
        assertCustomVerticalSeekAndSwipe(ModernArtworkPresentation.IMMERSIVE)

    @Test fun liveImmersiveOverFadePreservesDirectSeekAndArtworkSwipe() =
        assertCustomVerticalSeekAndSwipe(ModernArtworkPresentation.IMMERSIVE,
            ModernImmersiveTrackDetailsPlacement.OVER_FADE)

    private fun assertCustomVerticalSeekAndSwipe(
        presentation: ModernArtworkPresentation,
        placement: ModernImmersiveTrackDetailsPlacement = ModernImmersiveTrackDetailsPlacement.BELOW_ARTWORK
    ) {
        val fixture = liveDefaultFixture().apply { viewport.value = DpSize(412.dp, 940.dp) }
        val request = liveRequest(fixture, emptyList(), reorder = placement == ModernImmersiveTrackDetailsPlacement.BELOW_ARTWORK)
        fixture.committedDefault.value = request.copy(appearance = request.appearance.copy(
            artwork = request.appearance.artwork.copy(
                presentation = presentation, immersiveCoverage = ModernImmersiveArtworkCoverage.COMPACT,
                immersiveTrackDetailsPlacement = placement
            )
        ))
        val environment = DirectSeekGestureEnvironment({ DirectScrubAuthority(true, 1, 0, true) }) {}
        composeRule.setContent {
            CompositionLocalProvider(LocalDirectSeekGestureEnvironment provides environment) { fixture.Content() }
        }
        val snapshot = awaitExpandedSnapshot(fixture, requireLiveArtwork = true)
        if (presentation == ModernArtworkPresentation.IMMERSIVE) {
            composeRule.onAllNodes(SemanticsMatcher.keyIsDefined(SemanticsProperties.VerticalScrollAxisRange) and
                hasAnyAncestor(hasTestTag("player-host")), useUnmergedTree = true).assertCountEquals(0)
            if (placement == ModernImmersiveTrackDetailsPlacement.OVER_FADE) {
                assertTrue(snapshot.expanded.text.top < snapshot.expanded.artwork.bottom)
            }
        } else assertEquals(0f, defaultVerticalScrollRange(defaultVerticalScrollNode()).second, 0f)
        val seek = composeRule.onNode(SemanticsMatcher.keyIsDefined(SemanticsActions.SetProgress), useUnmergedTree = true)
        seek.performTouchInput {
            down(Offset(width * .25f, centerY))
            moveBy(Offset(width * .25f, snapshot.frame.boundsInRoot.height * .25f))
        }
        composeRule.runOnIdle {
            assertTrue(environment.hasActiveDirectSeek)
            assertTrue(fixture.seeks.isEmpty())
            assertFalse(fixture.morph.isDragging)
            assertFalse(fixture.lyrics.isDragging)
        }
        seek.performTouchInput { up() }
        composeRule.runOnIdle {
            assertEquals(1, fixture.seeks.size)
            assertFalse(environment.hasActiveDirectSeek)
        }
        composeRule.onNodeWithTag(ArtworkViewerEntryTag).performTouchInput {
            swipe(Offset(width * .88f, centerY), Offset(width * .12f, centerY))
        }
        composeRule.runOnIdle {
            assertEquals(listOf("next"), fixture.calls)
            assertEquals(1, fixture.seeks.size)
            assertEquals(1f, fixture.morph.progress, 0f)
            assertEquals(0f, fixture.lyrics.progress, 0f)
        }
    }

    private fun defaultVerticalScrollNode() = composeRule.onNode(
        SemanticsMatcher.keyIsDefined(SemanticsProperties.VerticalScrollAxisRange), useUnmergedTree = true
    )

    private fun defaultVerticalScrollRange(node: SemanticsNodeInteraction): Pair<Float, Float> {
        val range = node.fetchSemanticsNode().config[SemanticsProperties.VerticalScrollAxisRange]
        return composeRule.runOnIdle { range.value() to range.maxValue() }
    }

    private fun awaitDragCollapseAndReopen(fixture: Fixture, height: Float, requireArtwork: Boolean) {
        composeRule.waitUntil(5_000) { composeRule.runOnIdle { fixture.morph.isCollapsedAndIdle } }
        mini(fixture).assertIsDisplayed().performTouchInput {
            swipe(center, center - Offset(0f, height * .52f))
        }
        awaitExpandedSnapshot(fixture, requireLiveArtwork = requireArtwork)
    }

    private fun awaitGestureLyricsAndReturn(
        fixture: Fixture, requireArtwork: Boolean, onStage: (String) -> Unit = {}
    ) {
        onStage("waiting for lyrics to settle")
        composeRule.waitUntil("lyrics settled after upward drag", 5_000) {
            fixture.lyrics.settledSurface == PlayerSurfaceState.LYRICS && fixture.lyrics.progress == 1f
        }
        onStage("checking visible lyrics and pressing its Back button")
        composeRule.onNodeWithTag(LyricsScreenTag).assertIsDisplayed()
        composeRule.onNodeWithTag(LyricsBackTag).assertIsDisplayed().assertIsEnabled().performClick()
        onStage("waiting for expanded player after lyrics Back")
        composeRule.waitUntil("expanded player after lyrics Back", 5_000) {
            fixture.lyrics.settledSurface == PlayerSurfaceState.EXPANDED && fixture.lyrics.progress == 0f
        }
        composeRule.onNodeWithTag(LyricsScreenTag).assertDoesNotExist()
        onStage("waiting for expanded geometry after lyrics Back")
        awaitExpandedSnapshot(fixture, requireLiveArtwork = requireArtwork)
    }

    @Test fun liveDefaultScrollableVerticalKeepsTheRealActionsInTheReorderedScrollFlow() {
        val fixture = liveDefaultFixture { song ->
            song.copy(title = "${song.title} with a long title to exercise wrapping in the player")
        }.apply {
            viewport.value = DpSize(412.dp, 308.dp)
            fontScale.value = 1.6f
        }
        val requested = DefaultPlayerLayoutRequest(hiddenElementIds = listOf("artist", "total_time"))
        val order = listOf("artwork", "utility_actions", "metadata", "progress", "playback_controls")
        fixture.committedDefault.value = DefaultPlayerConfigurationSnapshot(
            fixture.appearance.value,
            normalizeDefaultPlayerLayout(requested.copy(
                sections = order.map { id -> requested.sections.single { it.sectionId == id } }
            )).configuration
        )
        composeRule.setContent { fixture.Content() }
        val measured = awaitExpandedSnapshot(fixture, requireLiveArtwork = true)
        assertEquals(DefaultPlayerArrangement.Vertical, measured.arrangement)

        val song = fixture.current.value!!
        val scrollChild = hasAnyAncestor(hasScrollAction())
        val artwork = composeRule.onNodeWithTag(ArtworkViewerEntryTag)
        val more = composeRule.onNodeWithContentDescription(text(R.string.player_more_actions))
        val title = composeRule.onNode(hasText(song.title) and scrollChild, useUnmergedTree = true)
        val seekAction = SemanticsMatcher.keyIsDefined(SemanticsActions.SetProgress)
        val seek = composeRule.onNode(seekAction, useUnmergedTree = true)
        val play = composeRule.onNodeWithContentDescription(text(R.string.player_play))
        val actionOrder = listOf(artwork, more, title, seek, play)

        // Check the real semantic owners after measurement handoff, including controls initially
        // outside the viewport. Bringing the play button into view requires an actual scroll ancestor.
        actionOrder.forEach { it.assert(scrollChild) }
        val tops = actionOrder.map { it.fetchSemanticsNode().positionInRoot.y }
        assertTrue("Expected artwork, actions, metadata, seek and transport in that order: $tops",
            tops.zipWithNext().all { (before, after) -> before < after })
        composeRule.onAllNodesWithTag(ArtworkViewerEntryTag).assertCountEquals(1)
        composeRule.onAllNodesWithContentDescription(text(R.string.player_play)).assertCountEquals(1)
        // The unmerged tree retains mini-player text below its semantics-clearing parent.
        composeRule.onNode(hasText(song.artist) and scrollChild, useUnmergedTree = true).assertDoesNotExist()
        composeRule.onAllNodes(hasText(song.title)).assertCountEquals(1)
        composeRule.onNodeWithText(song.artist).assertDoesNotExist()
        composeRule.onNodeWithText(fixture.next.value!!.title).assertDoesNotExist()
        composeRule.onNodeWithText(formatDuration(180_000)).assertDoesNotExist()
        play.assertIsNotDisplayed().performScrollTo().assertIsDisplayed().performClick()
        for (description in listOf(R.string.player_previous_song, R.string.player_next_song,
            R.string.player_shuffle_off, R.string.player_repeat_off)) {
            composeRule.onNodeWithContentDescription(text(description)).assert(scrollChild).assertIsDisplayed()
        }
        seek.performScrollTo().assertIsDisplayed()
            .performSemanticsAction(SemanticsActions.SetProgress) { it(60_000f) }
        artwork.performScrollTo().assertIsDisplayed().performClick()
        composeRule.runOnIdle {
            assertEquals(listOf("play-pause"), fixture.calls)
            assertEquals(listOf(60_000), fixture.seeks)
            assertEquals(listOf(song), fixture.artworks)
            assertEquals(1f, fixture.morph.progress, 0f)
        }
    }

    @Test fun liveDefaultBusyReturnToAppliedIntentKeepsPlaybackAcrossViewportChangesAndReopen() {
        val fixture = liveDefaultFixture().apply {
            playing.value = true
            shuffle.value = true
            repeat.value = RepeatMode.ALL
            progress.value = PlaybackProgressUiState(currentPosition = 37_000, duration = 180_000)
        }
        composeRule.setContent { fixture.Content() }
        awaitExpandedSnapshot(fixture)
        val original = composeRule.runOnIdle { fixture.liveDefault!!.applied }
        val owner = composeRule.runOnIdle { rememberedDefaultMorphBounds(fixture.playerComposition).single() }
        val endpointOwner = composeRule.runOnIdle { fixture.endpoints }
        val oldPublisher = composeRule.runOnIdle { owner.expandedMeasurements() }
        val update = liveRequest(fixture, listOf("artwork", "artist"), reorder = true)

        composeRule.runOnIdle {
            fixture.morph.updateProgressFromDrag(.55f)
            fixture.committedDefault.value = update
        }
        composeRule.runOnIdle {
            assertSame(original, fixture.liveDefault!!.applied)
            fixture.viewport.value = DpSize(412.dp, 850.dp)
            fixture.progress.value = fixture.progress.value.copy(currentPosition = 49_000)
        }
        composeRule.runOnIdle {
            assertTrue(fixture.morph.isDragging)
            assertEquals(DefaultPlayerArrangement.Vertical, fixture.liveDefault!!.layout.arrangement)
            assertSame(original, fixture.liveDefault!!.applied)
            fixture.committedDefault.value = original.copy()
        }
        composeRule.runOnIdle { fixture.morph.snapTo(PlayerPresentation.Expanded) }
        awaitExpandedSnapshot(fixture, requireLiveArtwork = true)
        composeRule.runOnIdle {
            assertSame(original, fixture.liveDefault!!.applied)
            assertSame(endpointOwner, fixture.endpoints)
            val currentPlayPause = requireNotNull(owner.expandedPlayPause)
            oldPublisher.playPause(currentPlayPause.translate(0f, 20f))
            assertEquals(currentPlayPause, owner.expandedPlayPause)
            fixture.morph.collapse()
        }
        composeRule.waitUntil(5_000) { composeRule.runOnIdle { fixture.morph.isCollapsedAndIdle } }
        mini(fixture).assertIsDisplayed().performClick()
        awaitExpandedSnapshot(fixture, requireLiveArtwork = true)
        composeRule.onNodeWithContentDescription(text(R.string.player_pause)).assertIsDisplayed()
        composeRule.onNodeWithContentDescription(text(R.string.player_shuffle_on)).assertIsDisplayed()
        composeRule.onNodeWithContentDescription(text(R.string.player_repeat_all)).assertIsDisplayed()
        composeRule.onNodeWithText(formatDuration(49_000)).assertIsDisplayed()
        composeRule.runOnIdle {
            assertSame(original, fixture.liveDefault!!.applied)
            assertSame(fixture.songs[1], fixture.current.value)
            assertTrue(fixture.calls.isEmpty() && fixture.seeks.isEmpty() && fixture.songSelections.isEmpty())
        }
        composeRule.onNodeWithContentDescription(text(R.string.player_open_queues)).performClick()
        composeRule.runOnIdle { assertEquals(listOf("queue"), fixture.calls) }
    }

    private fun liveDefaultFixture(transformSong: (Song) -> Song = { it }) = tabletFixture(transformSong = transformSong).apply {
        useLiveDefaultConfiguration = true
        observeDefaultMorphGeometry = true
        appearance.value = appearance.value.copy(background = appearance.value.background.copy(
            style = ModernBackgroundStyle.PURE_BLACK))
    }

    private fun awaitLiveApplied(fixture: Fixture, expected: DefaultPlayerConfigurationSnapshot) {
        composeRule.waitUntil(5_000) { composeRule.runOnIdle { fixture.liveDefault?.applied == expected } }
        composeRule.waitForIdle()
    }

    private fun liveRequest(fixture: Fixture, hidden: List<String>, reorder: Boolean = false, trailing: Boolean = false):
        DefaultPlayerConfigurationSnapshot {
        val request = DefaultPlayerLayoutRequest()
        val sections = if (reorder) listOf("progress", "playback_controls", "metadata", "utility_actions", "artwork")
            .map { id -> request.sections.single { it.sectionId == id } } else request.sections
        return DefaultPlayerConfigurationSnapshot(fixture.appearance.value,
            normalizeDefaultPlayerLayout(request.copy(hiddenElementIds = hidden, sections = sections.map {
                if (trailing && it.sectionId == "artwork") it.copy(regionId = "artwork_trailing") else it
            })).configuration)
    }

    private fun tallerPlayerAppearance() = ModernPlayerAppearance.Default.let { appearance ->
        appearance.copy(
            controls = appearance.controls.copy(size = ModernControlSize.LARGE),
            seekbar = appearance.seekbar.copy(waveformSize = ModernWaveformSize.TALL),
            layout = appearance.layout.copy(density = ModernLayoutDensity.RELAXED)
        )
    }

    private fun assertInside(host: Rect, child: Rect) {
        assertTrue("Expected $child inside $host", child.width > 0f && child.height > 0f &&
            child.left >= host.left - 1f && child.top >= host.top - 1f &&
            child.right <= host.right + 1f && child.bottom <= host.bottom + 1f)
    }

    private fun mount(initial: PlayerPresentation = PlayerPresentation.Collapsed) =
        Fixture(initial).also { fixture -> composeRule.setContent { fixture.Content() } }

    private fun mountExpandedDefault() = Fixture(PlayerPresentation.Expanded).apply {
        miniVisible.value = true
        observeDefaultMorphGeometry = true
    }.also { fixture ->
        composeRule.setContent { fixture.Content() }
        awaitExpandedSnapshot(fixture, requireLiveArtwork = true)
    }

    private fun text(id: Int) = composeRule.activity.getString(id)
    private fun mini(fixture: Fixture) = composeRule.onNodeWithContentDescription(
        composeRule.activity.getString(R.string.player_open_for, fixture.current.value!!.title)
    )

    private fun tags(node: SemanticsNode): List<String> =
        listOfNotNull(node.config.getOrNull(SemanticsProperties.TestTag)) + node.children.flatMap(::tags)

    private class LifetimeProbe {
        val theme = mutableStateOf(PlayerTheme.CLASSIC_WHEEL)
        val tick = mutableStateOf(0)
        lateinit var morph: PlayerMorphState
        lateinit var default: DefaultPlayerMorphBounds
        lateinit var menu: ClassicWheelMenuState
        var bounds: List<Any> = emptyList()

        @Composable
        fun Content() {
            morph = rememberPlayerMorphState()
            default = rememberMusicPlayerDefaultMorphBounds()
            val classic = rememberMusicPlayerClassicMorphBounds()
            menu = rememberMusicPlayerClassicWheelMenuState(theme.value, morph)
            val rack = rememberMusicPlayerRetroRackMorphBounds()
            val flip = rememberMusicPlayerPocketFlipMorphBounds()
            val cassette = rememberMusicPlayerPocketCassetteMorphBounds()
            val disc = rememberMusicPlayerPocketDiscMorphBounds()
            bounds = listOf(default, classic, rack, flip, cassette, disc)
            Text(tick.value.toString())
        }
    }

    private class Fixture(val initial: PlayerPresentation, transformSong: (Song) -> Song = { it }) {
        val songs = (1L..3L).map { id ->
            Song(id, "Track $id", "Artist $id", "Album $id", id.toInt(), 180_000L,
                Uri.parse("content://media/external/audio/media/$id"), "/music/$id.mp3", "/music",
                Uri.parse("content://fixture/artwork/$id")).let(transformSong)
        }
        val librarySongs = mutableStateOf(songs)
        val libraryReady = mutableStateOf(true)
        val artistSortState = mutableStateOf(LibrarySortState(LibrarySortOption.NAME, LibrarySortDirection.ASCENDING))
        val albumSortState = mutableStateOf(LibrarySortState(LibrarySortOption.TITLE, LibrarySortDirection.ASCENDING))
        val songSelections = mutableListOf<Pair<Song, List<Song>>>()
        val current = mutableStateOf<Song?>(songs[1])
        val previous = mutableStateOf<Song?>(songs[0])
        val next = mutableStateOf<Song?>(songs[2])
        val theme = mutableStateOf(PlayerTheme.DEFAULT)
        val nominatedTheme = mutableStateOf<PlayerTheme?>(null)
        val horizonAppearance = mutableStateOf(PocketHorizonAppearance.Default)
        var observeHorizonGeometry = false
        val tabletLandscapeTheme = mutableStateOf(TabletLandscapeTheme.NORMAL_PLAYER)
        val advanceAppearance = mutableStateOf(PocketAdvanceAppearance.Default)
        val primaryTokenOverrides = mutableStateOf(PlayerThemeTokenOverrides())
        val deviceKind = mutableStateOf(PlayerDeviceKind.UNKNOWN)
        val miniVisible = mutableStateOf(false)
        val navigationVisible = mutableStateOf(true)
        val metadataVisible = mutableStateOf(false)
        val overlaysVisible = mutableStateOf(true)
        val queueVisible = mutableStateOf(false)
        var observeShellBack = false
        var shellBacks = 0
        val timerActive = mutableStateOf(false)
        val lyricsVisible = mutableStateOf(false)
        var provideLyricsForCurrentSong = false
        var lyricsStateForSong: ((Song) -> LyricsPlaybackUiState)? = null
        var lyricsOpeningRequests = 0
            private set
        val padding = mutableStateOf(37.dp)
        val hostStartInset = mutableStateOf(0.dp)
        val hostTopInset = mutableStateOf(0.dp)
        val hostEndInset = mutableStateOf(0.dp)
        val shellLayout = mutableStateOf(MusicShellLayout())
        val adaptiveNavigation = mutableStateOf(false)
        val adaptiveDefaultLayout = mutableStateOf(false)
        val viewport = mutableStateOf<DpSize?>(null)
        var viewportDensity = 0.25f
        val fontScale = mutableStateOf(1f)
        val appearance = mutableStateOf(ModernPlayerAppearance.Default)
        val landscapeLayout = mutableStateOf(ModernLandscapeLayout.BALANCED)
        val playerInsets = mutableStateOf(DefaultPlayerInsets())
        var useLiveDefaultConfiguration = false
        val committedDefault = mutableStateOf<DefaultPlayerConfigurationSnapshot?>(null)
        var liveDefault: LiveDefaultPlayerConfiguration? = null
        // Opt-in observation of the existing bounds owner; never compose a second owner.
        var observeDefaultMorphGeometry = false
        var observeAdvanceMorphGeometry = false
        var resolvedIdentity: PlayerPresentationIdentity? = null
        var presentationEpoch = 0L
        var boundaryResetCount = 0
        var playerComposition: CompositionData? = null
        var playerLayoutDirection = LayoutDirection.Ltr
        var resolvedPlayerLayout: DefaultPlayerLayout? = null
        var constrainedPlayerViewport = DpSize(0.dp, 0.dp)
            private set
        var contentPaddingPx = 0f
        var receivedPadding: Dp? = null
        var observedShellAccent: Color? = null
        val progress = MutableStateFlow(PlaybackProgressUiState(duration = 180_000))
        val queuedSongs = mutableStateOf(emptyList<Song>())
        val playing = mutableStateOf(false)
        val shuffle = mutableStateOf(false)
        val repeat = mutableStateOf(RepeatMode.OFF)
        val calls = mutableListOf<String>()
        val openedArtists = mutableListOf<Song>()
        val openedAlbums = mutableListOf<Song>()
        val artworks = mutableListOf<Song>()
        val trackInfo = mutableListOf<Song>()
        val favorites = mutableListOf<Song>()
        val seeks = mutableListOf<Int>()
        lateinit var morph: PlayerMorphState
        lateinit var lyrics: PlayerLyricsTransitionState
        lateinit var endpoints: PlayerEndpointBounds
        lateinit var advanceNavigation: PocketAdvanceNavigationState
        lateinit var horizonNavigation: PocketHorizonNavigationState

        @Composable
        fun Content(
            presetStorage: DefaultPlayerPresetStorage? = null,
            settingsContent: (@Composable () -> Unit)? = null
        ) {
            val inheritedDensity = LocalDensity.current
            val advancePalette = remember(advanceAppearance.value) { PocketAdvancePalette.from(advanceAppearance.value) }
            CompositionLocalProvider(LocalPocketAdvancePalette provides advancePalette, LocalDensity provides if (viewport.value != null) {
                // Fit a deterministic tablet-sized logical window on phone test devices.
                Density(viewportDensity, fontScale.value)
            } else inheritedDensity) {
                ContentInViewport(presetStorage, settingsContent)
            }
        }

        @Composable
        @OptIn(ExperimentalLayoutApi::class)
        private fun ContentInViewport(
            presetStorage: DefaultPlayerPresetStorage?,
            settingsContent: (@Composable () -> Unit)?
        ) {
            playerLayoutDirection = LocalLayoutDirection.current
            contentPaddingPx = with(LocalDensity.current) { 16.dp.toPx() }
            advanceNavigation = rememberPocketAdvanceNavigationState()
            horizonNavigation = rememberPocketHorizonNavigationState()
            morph = rememberPlayerMorphState(initial)
            lyrics = rememberPlayerLyricsTransitionState(lyricsVisible.value) { visible ->
                if (provideLyricsForCurrentSong && visible && !lyricsVisible.value) lyricsOpeningRequests++
                lyricsVisible.value = visible
            }
            SazanamiTheme {
                BoxWithConstraints(
                    (viewport.value?.let { Modifier.requiredSize(it.width, it.height) }
                        ?: Modifier.fillMaxSize())
                        .padding(start = hostStartInset.value, top = hostTopInset.value,
                            end = hostEndInset.value)
                        .then(if (viewport.value != null) {
                            // Synthetic hosts have no system bars within their logical viewport.
                            Modifier.consumeWindowInsets(WindowInsets.systemBars)
                        } else Modifier)
                        .then(if (tabletLandscapeTheme.value != TabletLandscapeTheme.NORMAL_PLAYER && viewport.value != null) {
                            Modifier.consumeWindowInsets(WindowInsets.systemBarsIgnoringVisibility.union(WindowInsets.displayCutout))
                        } else Modifier)
                ) {
                    constrainedPlayerViewport = DpSize(maxWidth, maxHeight)
                    val playerLayout = if (adaptiveDefaultLayout.value && !useLiveDefaultConfiguration) {
                        resolveDefaultPlayerLayout(maxWidth, maxHeight,
                            insets = playerInsets.value,
                            fontScale = LocalDensity.current.fontScale, appearance = appearance.value,
                            preferredLandscapeLayout = landscapeLayout.value)
                    } else null
                    val primaryTokens = theme.value.defaultTokens().applyOverrides(primaryTokenOverrides.value)
                    val requestedPresentation = resolvePlayerPresentation(
                        primaryTheme = theme.value,
                        primaryThemeTokens = primaryTokens,
                        context = TabletLandscapePlayerContext(deviceKind.value, 800, DpSize(maxWidth, maxHeight)),
                        landscapeCandidate = tabletLandscapePlayerCandidate(tabletLandscapeTheme.value,
                            primaryTokens, LocalDensity.current.fontScale) ?: nominatedTheme.value?.let { nominated ->
                            TabletLandscapePlayerCandidate(
                                ResolvedPlayerPresentation(PlayerPresentationIdentity.Existing(nominated), nominated.defaultTokens()),
                                DpSize(840.dp, 480.dp)
                            )
                        }
                    )
                    val density = LocalDensity.current
                    val boundary = rememberPlayerPresentationBoundary(
                        requested = requestedPresentation,
                        viewport = PlayerPresentationViewport(constraints.maxWidth, constraints.maxHeight,
                            density.density, density.fontScale, 0, 0, 0, 0),
                        morphState = morph,
                        resetPresentationOverlays = {
                            lyrics.snapToExpanded()
                            boundaryResetCount++
                        }
                    )
                    val presentation = boundary.presentation
                    val live = if (useLiveDefaultConfiguration) rememberLiveDefaultPlayerConfiguration(
                        identity = presentation.identity,
                        committed = committedDefault.value
                            ?: presetStorage.committedDefaultPlayerConfiguration(appearance.value),
                        morph = morph,
                        width = maxWidth,
                        height = maxHeight,
                        preferredLandscapeLayout = landscapeLayout.value,
                        insets = playerInsets.value,
                        currentSong = current.value,
                        previousSong = previous.value,
                        nextSong = next.value,
                        onPreviousClick = { calls += "previous" },
                        onNextClick = { calls += "next" },
                        composePlayerOverlays = overlaysVisible.value
                    ) else null
                    liveDefault = live
                    resolvedPlayerLayout = live?.layout ?: playerLayout
                    resolvedIdentity = presentation.identity
                    presentationEpoch = boundary.epoch
                    val player = prepareMusicPlayerPresentation(
                        songs = librarySongs.value,
                        currentSong = current.value,
                        previousPreviewSong = previous.value,
                        nextPreviewSong = next.value,
                        isPlaying = playing.value,
                        isShuffleEnabled = shuffle.value,
                        repeatMode = repeat.value,
                        playbackProgressUiState = progress,
                        lyricsPlaybackUiState = current.value?.takeIf {
                            provideLyricsForCurrentSong && lyricsVisible.value
                        }?.let { song ->
                            lyricsStateForSong?.invoke(song)
                                ?: LyricsPlaybackUiState.Unavailable(song, LyricsUnavailableReason.NotFound)
                        }
                            ?: LyricsPlaybackUiState.Hidden,
                        onSongClick = { selected, context -> songSelections += selected to context.toList() },
                        onPlayPauseClick = { calls += "play-pause" },
                        onPreviousClick = { calls += "previous" },
                        onNextClick = { calls += "next" },
                        onSeekChange = { seeks += it },
                        onSuspendLyricsAutoFollow = {},
                        onReturnLyricsToCurrentLine = {},
                        onRescanLyrics = {},
                        onShuffleClick = { calls += "shuffle" },
                        onRepeatClick = { calls += "repeat" },
                        queuedSongs = queuedSongs.value,
                        upcomingSongs = emptyList(),
                        playbackQueueHubUiState = PlaybackQueueHubUiState(isLoading = false),
                        favoriteMembershipKeys = emptySet(),
                        onToggleFavoriteClick = { favorites += it },
                        isSleepTimerActive = timerActive.value,
                        sleepTimerDisplayText = "Timer fixture",
                        playerPresentation = presentation,
                        selectedModernArtworkTransitionStyle = ModernArtworkTransitionStyle.SLIDE,
                        selectedModernPlayerAppearance = appearance.value,
                        playerMorphState = morph,
                        lyricsTransitionState = lyrics,
                        isLyricsVisible = lyricsVisible.value,
                        isExpandedUpNextSheetVisible = false,
                        isQueueHubVisible = queueVisible.value,
                        isNowPlayingMorePresented = false,
                        isCreatePlaylistDialogVisible = false,
                        hasPendingPlaylistAdd = false,
                        hasPendingBulkPlaylistAdd = false,
                        isSleepTimerDialogVisible = false,
                        isArtworkViewerVisible = false,
                        shouldShowBottomMiniPlayer = miniVisible.value && settingsContent == null,
                        shouldShowMetadataEditor = metadataVisible.value,
                        shouldComposePlayerOverlays = overlaysVisible.value,
                        targetBottomContentPadding = padding.value,
                        bodyPresentation = { value ->
                            BackHandler(enabled = observeShellBack) { shellBacks++ }
                            observedShellAccent = AppShellAccent
                            receivedPadding = value
                            Box(Modifier.fillMaxSize().testTag("body-pane")) {
                                if (settingsContent == null) {
                                    Text("Body", Modifier.testTag("body"))
                                } else {
                                    CompositionLocalProvider(
                                        LocalDefaultPlayerEditorInitialArrangement provides
                                            (live?.layout?.arrangement ?: DefaultPlayerArrangement.Vertical),
                                        content = settingsContent
                                    )
                                }
                            }
                        },
                        metadataEditorContent = { Text("Editor", Modifier.testTag("editor")) },
                        metadataDialogContent = { Text("Metadata dialog", Modifier.testTag("metadata-dialog")) },
                        transientOverlayContent = { Text("Transient", Modifier.testTag("transient")) },
                        bottomNavigationContent = {
                            if (settingsContent == null && adaptiveNavigation.value) {
                                AppNavigationChrome(
                                    shellLayout.value,
                                    navigationVisible.value && !morph.isExpandedOrTransitioning,
                                    MainDestination.HOME
                                ) { calls += "navigate-$it" }
                            } else if (settingsContent == null && navigationVisible.value) {
                                Text("Navigation", Modifier.align(Alignment.BottomCenter).testTag("navigation"))
                            }
                        },
                        onOpenMiniUpNext = { calls += "up-next" },
                        onShowQueueHub = { calls += "queue" },
                        onOpenSleepTimer = { calls += "sleep" },
                        onOpenLyricsSettings = { calls += "lyrics-settings" },
                        onShowExpandedMore = { calls += "more" },
                        onOpenCurrentAlbumClick = { openedAlbums += it },
                        onOpenCurrentArtistClick = { openedArtists += it },
                        onTrackInfoClick = { trackInfo += it },
                        onViewArtwork = { artworks += it },
                        shellLayout = shellLayout.value,
                        defaultPlayerLayout = playerLayout,
                        liveDefault = live,
                        defaultWindowAllowed = settingsContent == null,
                        pocketAdvanceNavigationState = advanceNavigation,
                        pocketHorizonNavigationState = horizonNavigation,
                        isLibraryReady = libraryReady.value,
                        artistSortState = artistSortState.value,
                        albumSortState = albumSortState.value,
                        playerPresentationEpoch = boundary.epoch,
                        playerPresentationInputEnabled = boundary.inputEnabled,
                        dismissActivePlayerOverlay = if (queueVisible.value) ({ queueVisible.value = false }) else null,
                    )
                    val playerContent: @Composable BoxScope.(PlayerEndpointBounds) -> Unit = { measuredEndpoints ->
                        endpoints = measuredEndpoints
                        CompositionLocalProvider(LocalPocketHorizonStyle provides remember(horizonAppearance.value) { PocketHorizonStyle.from(horizonAppearance.value) }) {
                            player(measuredEndpoints)
                        }
                        if (observeDefaultMorphGeometry || observeAdvanceMorphGeometry || observeHorizonGeometry) {
                            playerComposition = currentComposer.compositionData
                        }
                    }
                    val hostModifier = Modifier.fillMaxSize().testTag("player-host")
                    if (useLiveDefaultConfiguration) {
                        MusicScreenPlayerHost(morph, hostModifier, boundary.epoch, shellLayout.value, live, playerContent)
                    } else {
                        PlayerMorphHost(
                            morph, hostModifier,
                            if (adaptiveDefaultLayout.value) Pair(shellLayout.value, playerLayout)
                            else shellLayout.value,
                            measurementIdentity = boundary.epoch,
                            content = playerContent
                        )
                    }
                }
            }
        }
    }
}
