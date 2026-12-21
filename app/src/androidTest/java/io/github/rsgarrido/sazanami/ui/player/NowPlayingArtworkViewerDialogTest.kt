package io.github.rsgarrido.sazanami.ui.player

import android.net.Uri
import android.util.Log
import android.view.KeyEvent
import android.view.View
import android.view.Window
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.State
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.window.DialogWindowProvider
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.test.platform.app.InstrumentationRegistry
import coil.request.ImageRequest
import coil.size.Scale
import io.github.rsgarrido.sazanami.R
import io.github.rsgarrido.sazanami.data.PlayerTheme
import io.github.rsgarrido.sazanami.data.Song
import io.github.rsgarrido.sazanami.ui.MusicOverlayState
import io.github.rsgarrido.sazanami.ui.MusicOverlayDestination
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test

class NowPlayingArtworkViewerDialogTest {
    @get:Rule val composeRule = createAndroidComposeRule<ComponentActivity>()
    private var playerClicks = 0
    private var playerBacks = 0
    private var viewerDismissals = 0
    private val visible = mutableStateOf(true)
    private val status = mutableStateOf(ArtworkViewerLoadStatus.READY)
    private val flip = ArtworkViewerFlipState()
    private var viewerWindow: Window? = null
    private var viewerView: View? = null
    private var hostVisibilityRequest: State<PlayerSystemBarVisibility?>? = null
    private var composedHostVisibility: PlayerSystemBarVisibility? = null

    private fun content(
        motion: ArtworkViewerMotionPolicy = ArtworkViewerMotionPolicy(true, false),
        hostVisibility: State<PlayerSystemBarVisibility?>? = null,
        useLightStatusIcons: Boolean = false
    ) {
        hostVisibilityRequest = hostVisibility
        val target = song(1)
        val request = NowPlayingArtworkViewerRequest(target, requireNotNull(target.albumArtUri))
        composeRule.setContent {
            MaterialTheme {
                val policy = hostVisibility?.value
                policy?.let { PlayerSystemBarVisibilityEffect(it) }
                SideEffect { composedHostVisibility = policy }
                BackHandler { playerBacks++ }
                Box(Modifier.fillMaxSize().clickable { playerClicks++ })
                if (visible.value) NowPlayingArtworkViewerDialog(request, {
                    viewerDismissals++
                    visible.value = false
                }, motion, flip, useLightStatusIcons = useLightStatusIcons,
                    imageContent = { _, modifier, description, onStatus ->
                        val view = LocalView.current
                        Box(modifier.background(Color.Blue).semantics { contentDescription = description })
                        DisposableEffect(view) {
                            viewerView = view
                            onDispose {
                                if (viewerView === view) {
                                    viewerView = null
                                    viewerWindow = null
                                }
                            }
                        }
                        SideEffect {
                            viewerWindow = (view.parent as? DialogWindowProvider)?.window
                            onStatus(status.value)
                        }
                    })
            }
        }
    }

    @Test fun closeDismissesOnlyTheViewerAndExposesLocalizedPaneAndArtwork() {
        content()
        val pane = composeRule.onNodeWithTag(ArtworkViewerDialogTag).fetchSemanticsNode()
        assertEquals(composeRule.activity.getString(R.string.player_artwork_viewer), pane.config[SemanticsProperties.PaneTitle])
        composeRule.onNodeWithContentDescription(composeRule.activity.getString(R.string.player_album_art_for, "Song 1")).assertExists()
        composeRule.onNodeWithContentDescription(composeRule.activity.getString(R.string.common_close)).performClick()
        composeRule.onNodeWithTag(ArtworkViewerDialogTag).assertDoesNotExist()
        composeRule.runOnIdle { assertEquals(0, playerClicks); assertEquals(0, playerBacks) }
    }

    @Test fun backClosesBeforeTheUnderlyingPlayerBackHandler() {
        content()
        composeRule.onNodeWithTag(ArtworkViewerDialogTag).assertIsDisplayed()
        // The native dialog owns focus. Espresso.pressBack() can select the activity root while
        // the dialog is opening, then time out waiting for that intentionally unfocused root.
        composeRule.waitUntil(5_000) {
            composeRule.runOnUiThread {
                currentViewerWindow()?.decorView?.hasWindowFocus() == true
            }
        }
        composeRule.runOnIdle {
            assertFalse(composeRule.activity.window.decorView.hasWindowFocus())
            assertEquals(0, viewerDismissals)
            assertEquals(0, playerBacks)
        }
        // Send one real system Back DOWN/UP pair to the focused window from the test thread.
        // This bypasses Espresso root selection, not the dialog's native Back dispatcher.
        InstrumentationRegistry.getInstrumentation().sendKeyDownUpSync(KeyEvent.KEYCODE_BACK)
        // Production keeps the modal mounted until its closing animation calls onDismiss.
        composeRule.waitUntil(5_000) { !visible.value }
        composeRule.onNodeWithTag(ArtworkViewerDialogTag).assertDoesNotExist()
        composeRule.runOnIdle {
            assertEquals(1, viewerDismissals)
            assertEquals(0, playerBacks)
            assertEquals(0, playerClicks)
        }
    }

    @Test fun dialogPreservesVisibleOrHiddenBarsAndDismissalLeavesThePlayerPresentationIntact() {
        visible.value = false
        val hostVisibility = mutableStateOf<PlayerSystemBarVisibility?>(null)
        content(hostVisibility = hostVisibility)
        val activityWindow = composeRule.activity.window
        val controller = WindowCompat.getInsetsController(activityWindow, activityWindow.decorView)
        val original = composeRule.runOnIdle {
            val insets = requireNotNull(viewAwareWindowInsets(activityWindow))
            SystemBarPresentation(
                statusBarsVisible = insets.isVisible(WindowInsetsCompat.Type.statusBars()),
                navigationBarsVisible = insets.isVisible(WindowInsetsCompat.Type.navigationBars()),
                behavior = controller.systemBarsBehavior,
                lightStatusBars = controller.isAppearanceLightStatusBars,
                lightNavigationBars = controller.isAppearanceLightNavigationBars
            )
        }
        try {
            listOf(false, true).forEach { barsVisible ->
                composeRule.runOnIdle {
                    // Keep the production host policy mounted through Dialog focus and dismissal.
                    hostVisibility.value = if (barsVisible) PlayerSystemBarVisibility.Ordinary else PlayerSystemBarVisibility.Immersive
                }
                assertSame(activityWindow, composeRule.activity.window)
                waitForSystemBars("activity-before-opening", barsVisible) { activityWindow }
                composeRule.runOnIdle {
                    // Verify the production capture independently of the viewer's observed result.
                    // The expected values come from this scenario, not from the reader itself.
                    val source = requireNotNull(readSystemBarPresentation(activityWindow))
                    assertEquals("Captured host status-bar visibility", barsVisible, source.statusBarsVisible)
                    assertEquals("Captured host navigation-bar visibility", barsVisible, source.navigationBarsVisible)
                    assertEquals("Captured host system-bar behavior",
                        WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE, source.behavior)
                    visible.value = true
                }
                composeRule.onNodeWithTag(ArtworkViewerDialogTag).assertExists()
                waitForSystemBars("viewer", barsVisible, currentWindow = ::currentViewerWindow)
                val close = composeRule.onNodeWithContentDescription(composeRule.activity.getString(R.string.common_close))
                close.assertIsDisplayed()
                val root = composeRule.onNodeWithTag(ArtworkViewerDialogTag).fetchSemanticsNode().boundsInRoot
                val bounds = close.fetchSemanticsNode().boundsInRoot
                val cutout = composeRule.runOnUiThread {
                    requireNotNull(viewAwareWindowInsets(requireNotNull(currentViewerWindow()))).displayCutout
                }
                assertTrue(bounds.top >= root.top + (cutout?.safeInsetTop ?: 0))
                assertTrue(bounds.right <= root.right - (cutout?.safeInsetRight ?: 0))
                close.performClick()
                composeRule.onNodeWithTag(ArtworkViewerDialogTag).assertDoesNotExist()
                assertSame(activityWindow, composeRule.activity.window)
                waitForSystemBars("activity-after-dismissal", barsVisible) { activityWindow }
                composeRule.runOnIdle { assertEquals(0, playerClicks); assertEquals(0, playerBacks) }
            }
        } finally {
            composeRule.runOnIdle {
                visible.value = false
                hostVisibility.value = null
            }
            // runOnIdle waits for both effects to dispose before restoring fixture-owned state.
            // These cleanup requests do not participate in the restoration assertion above.
            composeRule.runOnIdle {
                controller.systemBarsBehavior = original.behavior
                controller.isAppearanceLightStatusBars = original.lightStatusBars
                controller.isAppearanceLightNavigationBars = original.lightNavigationBars
                if (original.statusBarsVisible) controller.show(WindowInsetsCompat.Type.statusBars())
                else controller.hide(WindowInsetsCompat.Type.statusBars())
                if (original.navigationBarsVisible) controller.show(WindowInsetsCompat.Type.navigationBars())
                else controller.hide(WindowInsetsCompat.Type.navigationBars())
            }
        }
    }

    @Test fun defaultViewerKeepsTheStatusOnlyPolicyAndUsesLightIconsOnItsScrim() {
        val hostVisibility = mutableStateOf<PlayerSystemBarVisibility?>(PlayerSystemBarVisibility.Ordinary)
        visible.value = false
        val activityWindow = composeRule.activity.window
        val controller = WindowCompat.getInsetsController(activityWindow, activityWindow.decorView)
        content(hostVisibility = hostVisibility, useLightStatusIcons = true)
        for (showStatusBar in listOf(true, false)) {
            composeRule.runOnIdle {
                hostVisibility.value = if (showStatusBar) PlayerSystemBarVisibility.Ordinary
                    else PlayerSystemBarVisibility.StatusBarHidden
                controller.isAppearanceLightStatusBars = true
            }
            waitForSystemBars("Default Activity", showStatusBar, navigationVisible = true) { activityWindow }
            composeRule.runOnIdle { visible.value = true }
            waitForSystemBars("Default viewer", showStatusBar, navigationVisible = true,
                currentWindow = ::currentViewerWindow)
            composeRule.runOnUiThread {
                val window = requireNotNull(currentViewerWindow())
                assertFalse(WindowCompat.getInsetsController(window, window.decorView).isAppearanceLightStatusBars)
            }
            composeRule.onNodeWithContentDescription(composeRule.activity.getString(R.string.common_close)).performClick()
            composeRule.onNodeWithTag(ArtworkViewerDialogTag).assertDoesNotExist()
            waitForSystemBars("Default Activity after viewer", showStatusBar, navigationVisible = true) { activityWindow }
            composeRule.runOnUiThread { assertTrue(controller.isAppearanceLightStatusBars) }
        }
    }

    private fun waitForSystemBars(
        stage: String,
        statusBarVisible: Boolean,
        navigationVisible: Boolean = statusBarVisible,
        currentWindow: () -> Window?
    ) {
        val activityWindow = composeRule.activity.window
        var firstObservation: String? = null
        var lastObservation: String? = null
        try {
            composeRule.waitUntil(5_000) {
                composeRule.runOnUiThread {
                    val window = currentWindow()
                    val decor = window?.decorView
                    val focused = decor?.hasWindowFocus() == true
                    val insets = window?.let(::viewAwareWindowInsets)
                    val statusVisible = insets?.isVisible(WindowInsetsCompat.Type.statusBars())
                    val observedNavigation = insets?.isVisible(WindowInsetsCompat.Type.navigationBars())
                    if (window != null && focused && insets != null &&
                        statusVisible == statusBarVisible && observedNavigation == navigationVisible
                    ) return@runOnUiThread true

                    val target = when {
                        window == null -> "unavailable"
                        window === activityWindow -> "Activity"
                        window === viewerWindow -> "viewer"
                        else -> "unexpected"
                    }
                    val controller = window?.let { WindowCompat.getInsetsController(it, it.decorView) }
                    val observation = "target=$target window=$window attached=${decor?.isAttachedToWindow} " +
                        "focused=$focused token=${decor?.windowToken != null} decorIsRoot=${decor != null && decor.rootView === decor} " +
                        "readyInsets=${insets != null} statusVisible=$statusVisible navigationVisible=$observedNavigation " +
                        "behavior=${controller?.systemBarsBehavior} darkStatusIcons=${controller?.isAppearanceLightStatusBars} " +
                        "darkNavigationIcons=${controller?.isAppearanceLightNavigationBars} " +
                        "requestedActivityPolicy=${hostVisibilityRequest?.value} composedActivityPolicy=$composedHostVisibility " +
                        "viewerComposed=${viewerView != null} viewerAttached=${viewerView?.isAttachedToWindow}"
                    if (firstObservation == null) firstObservation = observation
                    lastObservation = observation
                    false
                }
            }
        } catch (timeout: ComposeTimeoutException) {
            val message = "$stage expectedStatus=$statusBarVisible expectedNavigation=$navigationVisible " +
                "after 5000 ms\nFirst observation: $firstObservation\nLast observation: $lastObservation"
            Log.e("SazanamiSystemBarsTest", message)
            throw AssertionError(message, timeout)
        }
    }

    private fun currentViewerWindow(): Window? {
        val view = viewerView ?: return null
        val window = (view.parent as? DialogWindowProvider)?.window ?: return null
        return window.takeIf {
            it === viewerWindow && it !== composeRule.activity.window &&
                view.isAttachedToWindow && view.rootView === it.decorView &&
                view.windowToken != null && view.windowToken == it.decorView.windowToken
        }
    }

    private fun viewAwareWindowInsets(window: Window): WindowInsetsCompat? {
        val decor = window.decorView
        if (!decor.isAttachedToWindow || decor.windowToken == null || decor.rootView !== decor) return null
        // The View-aware overload includes window visibility on API 29; raw stable insets alone do not.
        return decor.rootWindowInsets?.let { WindowInsetsCompat.toWindowInsetsCompat(it, decor) }
    }

    @Test fun backdropClosesWithoutClickingTheUnderlyingPlayer() {
        content()
        composeRule.onNodeWithTag(ArtworkViewerBackdropTag).performTouchInput { click(Offset(5f, 5f)) }
        composeRule.onNodeWithTag(ArtworkViewerDialogTag).assertDoesNotExist()
        composeRule.runOnIdle { assertEquals(0, playerClicks) }
    }

    @Test fun artworkTapsAndDragsWithoutABackSideNeitherDismissNorTurnTheArtwork() {
        content()
        composeRule.onNodeWithTag(ArtworkViewerInputTag).performTouchInput { click(center) }
        composeRule.onNodeWithTag(ArtworkViewerDialogTag).assertExists()
        // The single-image viewer has nothing to turn over to: no decorative motion either.
        composeRule.onNodeWithTag(ArtworkViewerInputTag).performTouchInput {
            down(center)
            moveBy(Offset(width * 0.75f, 100f))
        }
        composeRule.runOnIdle { assertFalse(flip.dragging); assertEquals(0f, flip.rotation, 0f) }
        composeRule.onNodeWithTag(ArtworkViewerInputTag).performTouchInput { up() }
        composeRule.onNodeWithTag(ArtworkViewerSideSelectorTag).assertDoesNotExist()
        composeRule.onNodeWithTag(ArtworkViewerDialogTag).assertExists()
        composeRule.runOnIdle { assertEquals(0, playerClicks); assertEquals(0, viewerDismissals) }
    }

    @Test fun closeKeepsTheModalMountedUntilItsAnimationCompletes() {
        content()
        composeRule.mainClock.autoAdvance = false
        composeRule.onNodeWithContentDescription(composeRule.activity.getString(R.string.common_close)).performClick()
        composeRule.onNodeWithTag(ArtworkViewerDialogTag).assertExists()
        composeRule.onNodeWithTag(ArtworkViewerBackdropTag).performTouchInput { click(Offset(5f, 5f)) }
        composeRule.runOnIdle { assertEquals(0, playerClicks) }
        composeRule.mainClock.advanceTimeBy(200)
        composeRule.mainClock.autoAdvance = true
        composeRule.onNodeWithTag(ArtworkViewerDialogTag).assertDoesNotExist()
    }

    @Test fun failureShowsLocalizedErrorAndKeepsCloseWorking() {
        status.value = ArtworkViewerLoadStatus.ERROR
        content()
        composeRule.onNodeWithText(composeRule.activity.getString(R.string.player_artwork_unavailable)).assertExists()
        composeRule.onNodeWithTag(ArtworkViewerInputTag).performTouchInput { swipe(center, center + Offset(width * 0.75f, 0f)) }
        composeRule.runOnIdle { assertFalse(flip.dragging); assertEquals(0f, flip.rotation, 0f) }
        composeRule.onNodeWithContentDescription(composeRule.activity.getString(R.string.common_close)).performClick()
        composeRule.onNodeWithTag(ArtworkViewerDialogTag).assertDoesNotExist()
    }

    @Test fun reducedMotionAndTouchExplorationLeaveArtworkNeutral() {
        content(ArtworkViewerMotionPolicy(false, true))
        composeRule.onNodeWithTag(ArtworkViewerInputTag).performTouchInput { swipe(center, center + Offset(width * 0.75f, 0f)) }
        composeRule.runOnIdle { assertFalse(flip.dragging); assertEquals(0f, flip.rotation, 0f) }
        composeRule.onNodeWithContentDescription(composeRule.activity.getString(R.string.common_close)).performClick()
        composeRule.onNodeWithTag(ArtworkViewerDialogTag).assertDoesNotExist()
    }

    @Test fun reopeningUsesCapturedUriAndOldImageCompletionCannotFillTheNewViewer() {
        val first = song(1)
        val second = song(2)
        val request = mutableStateOf(NowPlayingArtworkViewerRequest(first, requireNotNull(first.albumArtUri)))
        val callbacks = mutableMapOf<Uri, (ArtworkViewerLoadStatus) -> Unit>()
        var model: ImageRequest? = null
        composeRule.setContent {
            MaterialTheme {
                NowPlayingArtworkViewerDialog(request.value, {}, ArtworkViewerMotionPolicy(false, false),
                    imageContent = { value, modifier, description, onStatus ->
                        Box(modifier.semantics { contentDescription = description })
                        SideEffect { model = value; callbacks[value.data as Uri] = onStatus }
                    })
            }
        }
        composeRule.runOnIdle {
            assertSame(first.albumArtUri, model?.data)
            assertEquals(Scale.FIT, model?.scale)
            request.value = NowPlayingArtworkViewerRequest(second, requireNotNull(second.albumArtUri))
        }
        composeRule.runOnIdle { callbacks.getValue(requireNotNull(first.albumArtUri))(ArtworkViewerLoadStatus.ERROR) }
        composeRule.onNodeWithText(composeRule.activity.getString(R.string.player_artwork_unavailable)).assertDoesNotExist()
        composeRule.runOnIdle { assertSame(second.albumArtUri, model?.data); callbacks.getValue(requireNotNull(second.albumArtUri))(ArtworkViewerLoadStatus.ERROR) }
        composeRule.onNodeWithText(composeRule.activity.getString(R.string.player_artwork_unavailable)).assertExists()
    }

    @Test fun sharedOpenerIsStableRejectsStaleTargetsAndLeavesAnOpenRequestPinned() {
        val first = song(1)
        val current = mutableStateOf(first)
        val available = mutableStateOf(true)
        lateinit var overlay: MusicOverlayState
        lateinit var open: (Song) -> Unit
        composeRule.setContent {
            val scope = rememberCoroutineScope()
            overlay = remember { MusicOverlayState(PlayerMorphState(PlayerPresentation.Expanded, scope), mutableStateOf(null), mutableStateOf(null)) }
            val lyrics = rememberPlayerLyricsTransitionState(false) {}
            open = rememberNowPlayingArtworkViewerOpener(current.value, overlay, lyrics, available.value)
        }
        lateinit var initial: (Song) -> Unit
        composeRule.runOnIdle { initial = open; open(first); current.value = song(2) }
        composeRule.runOnIdle {
            assertSame(initial, open)
            assertSame(first, overlay.artworkViewerRequest?.song)
            overlay.dismissArtworkViewer()
            open(first)
            assertNull(overlay.artworkViewerRequest)
            open(current.value.copy(albumArtUri = null))
            assertNull(overlay.artworkViewerRequest)
            available.value = false
        }
        composeRule.runOnIdle { open(current.value); assertNull(overlay.artworkViewerRequest) }
    }

    @Test fun restoredDestinationWithoutCapturedArtworkIsDismissed() {
        lateinit var overlay: MusicOverlayState
        composeRule.setContent {
            val scope = rememberCoroutineScope()
            overlay = remember { MusicOverlayState(PlayerMorphState(PlayerPresentation.Expanded, scope),
                mutableStateOf(null), mutableStateOf(MusicOverlayDestination.ARTWORK_VIEWER)) }
            NowPlayingArtworkViewerOverlay(overlay, true, PlayerPresentationIdentity.Existing(PlayerTheme.DEFAULT))
        }
        composeRule.runOnIdle { assertFalse(overlay.isArtworkViewerVisible.value); assertNull(overlay.artworkViewerRequest) }
        composeRule.onNodeWithTag(ArtworkViewerDialogTag).assertDoesNotExist()
    }

    private fun song(id: Long) = Song(id, "Song $id", "Artist", "Album", 1, 120_000,
        Uri.parse("content://media/$id"), "/music/$id.flac", "/music", Uri.parse("content://art/$id"))
}
