package io.github.rsgarrido.sazanami.ui.settings.editor

import android.view.KeyEvent
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.consumeWindowInsets
import androidx.compose.foundation.layout.requiredSize
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.graphics.toPixelMap
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.ProgressBarRangeInfo
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.SemanticsNodeInteraction
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotDisplayed
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertIsOff
import androidx.compose.ui.test.assertIsOn
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.click
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasScrollAction
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isDialog
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performScrollToNode
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.performTextReplacement
import androidx.compose.ui.test.swipe
import androidx.compose.ui.test.swipeUp
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.DpSize
import androidx.compose.ui.unit.dp
import androidx.lifecycle.ViewModelProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import io.github.rsgarrido.sazanami.R
import io.github.rsgarrido.sazanami.data.preferences.DefaultPlayerPresetStorage
import io.github.rsgarrido.sazanami.data.preferences.DefaultPlayerPresetWriteResult
import io.github.rsgarrido.sazanami.data.preferences.StoredDefaultPlayerPresets
import io.github.rsgarrido.sazanami.player.customization.DefaultPlayerBuiltInPreset
import io.github.rsgarrido.sazanami.player.customization.DefaultPlayerElement
import io.github.rsgarrido.sazanami.player.customization.DefaultPlayerLayoutConfiguration
import io.github.rsgarrido.sazanami.player.customization.DefaultPlayerLayoutRequest
import io.github.rsgarrido.sazanami.player.customization.DefaultPlayerPresetIdentity.BuiltIn
import io.github.rsgarrido.sazanami.player.customization.DefaultPlayerRegion
import io.github.rsgarrido.sazanami.player.customization.DefaultPlayerSection
import io.github.rsgarrido.sazanami.player.customization.DefaultPlayerSectionRequest
import io.github.rsgarrido.sazanami.player.customization.DefaultPlayerVisibilityRule
import io.github.rsgarrido.sazanami.ui.formatDuration
import io.github.rsgarrido.sazanami.ui.player.readSystemBarPresentation
import io.github.rsgarrido.sazanami.ui.player.modern.DefaultPlayerPreset
import io.github.rsgarrido.sazanami.ui.player.modern.DefaultPlayerPresetEditorCommit
import io.github.rsgarrido.sazanami.ui.player.modern.DefaultPlayerPresetEditorCommit.Operation
import io.github.rsgarrido.sazanami.ui.player.modern.DefaultPlayerPresetError
import io.github.rsgarrido.sazanami.ui.player.modern.DefaultPlayerPresetResult
import io.github.rsgarrido.sazanami.ui.player.modern.DefaultPlayerPresetState
import io.github.rsgarrido.sazanami.ui.player.modern.DefaultPlayerMetadataPillTag
import io.github.rsgarrido.sazanami.ui.player.modern.DefaultPlayerUtilityRowTag
import io.github.rsgarrido.sazanami.ui.player.modern.ModernAppearancePreset
import io.github.rsgarrido.sazanami.ui.player.modern.ModernArtworkBorderColorMode
import io.github.rsgarrido.sazanami.ui.player.modern.ModernArtworkBorderThickness
import io.github.rsgarrido.sazanami.ui.player.modern.ModernArtworkCornerRounding
import io.github.rsgarrido.sazanami.ui.player.modern.ModernArtworkFit
import io.github.rsgarrido.sazanami.ui.player.modern.ModernArtworkPresentation
import io.github.rsgarrido.sazanami.ui.player.modern.ModernImmersiveArtworkCoverage
import io.github.rsgarrido.sazanami.ui.player.modern.ModernImmersiveArtworkFade
import io.github.rsgarrido.sazanami.ui.player.modern.ModernImmersiveTrackDetailsPlacement
import io.github.rsgarrido.sazanami.ui.player.modern.ModernArtworkShape
import io.github.rsgarrido.sazanami.ui.player.modern.ModernArtworkShadow
import io.github.rsgarrido.sazanami.ui.player.modern.ModernArtworkSize
import io.github.rsgarrido.sazanami.ui.player.modern.ModernBackgroundStyle
import io.github.rsgarrido.sazanami.ui.player.modern.ModernBlurStrength
import io.github.rsgarrido.sazanami.ui.player.modern.ModernControlAccent
import io.github.rsgarrido.sazanami.ui.player.modern.ModernControlDistribution
import io.github.rsgarrido.sazanami.ui.player.modern.ModernDurationDisplay
import io.github.rsgarrido.sazanami.ui.player.modern.ModernPlayPauseEmphasis
import io.github.rsgarrido.sazanami.ui.player.modern.ModernTimingPlacement
import io.github.rsgarrido.sazanami.ui.player.modern.ModernTimingSize
import io.github.rsgarrido.sazanami.ui.player.modern.ModernControlSize
import io.github.rsgarrido.sazanami.ui.player.modern.ModernControlStyle
import io.github.rsgarrido.sazanami.ui.player.modern.ModernDimmingStrength
import io.github.rsgarrido.sazanami.ui.player.modern.ModernGradientDirection
import io.github.rsgarrido.sazanami.ui.player.modern.ModernLayoutDensity
import io.github.rsgarrido.sazanami.ui.player.modern.ModernMetadataAlignment
import io.github.rsgarrido.sazanami.ui.player.modern.ModernMetadataAppearance
import io.github.rsgarrido.sazanami.ui.player.modern.ModernMetadataSize
import io.github.rsgarrido.sazanami.ui.player.modern.ModernMetadataSpacing
import io.github.rsgarrido.sazanami.ui.player.modern.ModernSecondaryMetadataEmphasis
import io.github.rsgarrido.sazanami.ui.player.modern.ModernTitleWeight
import io.github.rsgarrido.sazanami.ui.player.modern.ModernPlayerAppearance
import io.github.rsgarrido.sazanami.ui.player.modern.ModernSeekbarColorMode
import io.github.rsgarrido.sazanami.ui.player.modern.ModernSeekbarStyle
import io.github.rsgarrido.sazanami.ui.player.modern.ModernWaveformDensity
import io.github.rsgarrido.sazanami.ui.player.modern.ModernWaveformSize
import io.github.rsgarrido.sazanami.ui.player.modern.modernArgbToHsv
import io.github.rsgarrido.sazanami.ui.player.modern.modernHsvToArgb
import io.github.rsgarrido.sazanami.ui.state.DirectScrubAuthority
import io.github.rsgarrido.sazanami.ui.state.DirectSeekGestureControl
import io.github.rsgarrido.sazanami.ui.state.DirectSeekGestureEnvironment
import io.github.rsgarrido.sazanami.ui.state.LocalDirectSeekGestureEnvironment
import io.github.rsgarrido.sazanami.ui.state.LocalDirectSeekPreview
import io.github.rsgarrido.sazanami.ui.state.LocalPlaybackPlayPauseIntent
import io.github.rsgarrido.sazanami.ui.theme.SazanamiTheme
import java.io.IOException
import kotlinx.coroutines.CompletableDeferred
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class DefaultPlayerEditorTest {
    @get:Rule val compose = createAndroidComposeRule<ComponentActivity>()

    private val catalog = (DefaultPlayerPresetState.empty().create(
        "editor-fixture", "Evening · 夜", ModernAppearancePreset.COLORFUL.appearance(),
        DefaultPlayerLayoutRequest(
            sections = listOf(
                DefaultPlayerSectionRequest("progress"),
                DefaultPlayerSectionRequest("artwork", "artwork_trailing")
            ),
            hiddenElementIds = listOf("artist", "total_time")
        )
    ) as DefaultPlayerPresetResult.Success).state
    private val custom = catalog.customPresets.single()
    private val epoch = 7L
    private val storage = mutableStateOf(DefaultPlayerPresetStorage.Writable(StoredDefaultPlayerPresets(catalog),
        replacementEpoch = epoch))
    private val viewport = mutableStateOf(DpSize(412.dp, 870.dp))
    private val fontScale = mutableFloatStateOf(1f)
    private val darkTheme = mutableStateOf(true)
    private var themeForeground = Color.Unspecified
    private val submissions = mutableListOf<DefaultPlayerPresetEditorCommit>()
    private var submit: suspend (DefaultPlayerPresetEditorCommit) -> DefaultPlayerPresetWriteResult = {
        DefaultPlayerPresetWriteResult.StorageFailed(IOException("Test storage unavailable"))
    }
    private var closed = 0
    private lateinit var session: DefaultPlayerEditorSession
    private lateinit var factory: ViewModelProvider.Factory
    private val liveCommits = mutableListOf<Int>()
    private val livePublications = mutableListOf<Int?>()
    private val live = DirectSeekGestureEnvironment({ DirectScrubAuthority(true, 1, 0, true) }) {
        livePublications += it
    }

    @Test fun compactAndExpandedKeepPreviewVisibleWhileControlsScroll() {
        mount()
        compose.onNodeWithTag("default_player_editor_Compact").assertIsDisplayed()
        val preview = compose.onNodeWithTag("default_player_editor_preview")
        val controls = compose.onNodeWithTag("default_player_editor_controls")
        assertTrue(preview.fetchSemanticsNode().boundsInRoot.bottom <= controls.fetchSemanticsNode().boundsInRoot.top)
        controls.performScrollToNode(hasTestTag("default_player_editor_reset_layout"))
        compose.onNodeWithTag("default_player_editor_reset_layout").assertIsDisplayed()
        preview.assertIsDisplayed()
        compose.onNodeWithTag("default_player_editor_actions").assertIsDisplayed()
        compose.onNodeWithTag("default_player_editor_category_Visibility").performClick().assertIsSelected()
        compose.runOnIdle {
            assertTrue(session.controlScroll(DefaultPlayerEditorCategory.Layout).value > 0)
            assertEquals(0, session.controlScroll(DefaultPlayerEditorCategory.Visibility).value)
            viewport.value = DpSize(1200.dp, 720.dp)
        }

        compose.onNodeWithTag("default_player_editor_Expanded").assertIsDisplayed()
        assertTrue(preview.fetchSemanticsNode().boundsInRoot.right <= controls.fetchSemanticsNode().boundsInRoot.left)
        compose.onNodeWithTag("default_player_editor_preview_Vertical").assertIsDisplayed()
        compose.onNodeWithTag("default_player_editor_toggle_preview").assertDoesNotExist()
        resizeGrip().assertDoesNotExist()
        compose.onNodeWithTag("default_player_editor_category_Visibility").assertIsSelected()
        assertFalse(requireNotNull(session.draft).isDirty)
    }

    @Test fun compactHorizontalArrangementsReclaimUnusedHeight() {
        mount()
        val canvas = compose.onNodeWithTag("default_player_editor_preview_canvas")
        val controls = compose.onNodeWithTag("default_player_editor_controls")
        val verticalHeight = canvas.fetchSemanticsNode().boundsInRoot.height
        val verticalControlsTop = controls.fetchSemanticsNode().boundsInRoot.top
        for (arrangement in listOf(
            DefaultPlayerEditorPreviewArrangement.Balanced, DefaultPlayerEditorPreviewArrangement.WideWaveform
        )) {
            chooseArrangement(arrangement)
            val frame = compose.onNodeWithTag("default_player_editor_preview_${arrangement.name}").assertIsDisplayed()
            val canvasHeight = canvas.fetchSemanticsNode().boundsInRoot.height
            // A fitted frame can be a pixel shorter after the dp-to-pixel conversion.
            assertEquals(canvasHeight, frame.fetchSemanticsNode().boundsInRoot.height, 1f)
            assertTrue(canvasHeight < verticalHeight)
            assertTrue(controls.fetchSemanticsNode().boundsInRoot.top < verticalControlsTop)
            controls.performScrollToNode(hasTestTag("default_player_editor_reset_layout"))
            compose.onNodeWithTag("default_player_editor_reset_layout").assertIsDisplayed()
            compose.onNodeWithTag("default_player_editor_actions").assertIsDisplayed()
        }
    }

    @Test fun compactPreviewGripDragsBothWaysAndPreservesTheSettingsScroll() {
        mount()
        val original = compose.runOnIdle { requireNotNull(session.draft) }
        val controls = compose.onNodeWithTag("default_player_editor_controls")
        val controlsHeight = controls.fetchSemanticsNode().boundsInRoot.height
        val initialHeight = previewHeight()
        val density = resizeGrip().assertIsDisplayed().fetchSemanticsNode().layoutInfo.density
        assertTrue(controlsHeight >= with(density) { 240.dp.toPx() })
        assertEquals(DEFAULT_COMPACT_EDITOR_PREVIEW_SCALE, resizeRange().current, .0001f)
        controls.performScrollToNode(hasTestTag("default_player_editor_reset_layout"))
        val scrollPosition = compose.runOnIdle { session.controlScroll(DefaultPlayerEditorCategory.Layout).value }
        assertTrue(scrollPosition > 0)

        dragPreviewBy((-180).dp)
        assertTrue(previewHeight() < initialHeight)
        assertTrue(controls.fetchSemanticsNode().boundsInRoot.height > controlsHeight)
        assertPreviewAspectRatio(DefaultPlayerEditorPreviewArrangement.Vertical)
        compose.runOnIdle {
            val scroll = session.controlScroll(DefaultPlayerEditorCategory.Layout)
            assertEquals(minOf(scrollPosition, scroll.maxValue), scroll.value)
        }

        dragPreviewBy(320.dp)
        assertTrue(previewHeight() > initialHeight)
        val minimumSettingsHeight = with(density) { compactEditorMinimumControlsHeight(1f).roundToPx() }
        assertTrue(controls.fetchSemanticsNode().boundsInRoot.height >= minimumSettingsHeight)
        assertPreviewAspectRatio(DefaultPlayerEditorPreviewArrangement.Vertical)
        controls.performScrollToNode(hasTestTag("default_player_editor_reset_layout"))
        compose.onNodeWithTag("default_player_editor_reset_layout").assertIsDisplayed()
        compose.onNodeWithTag("default_player_editor_actions").assertIsDisplayed()
        compose.runOnIdle {
            assertSame(original, session.draft)
            assertFalse(original.isDirty)
            assertFalse(session.isResizingPreview)
        }
    }

    @Test fun accessibleResizeKeepsItsPreferenceAcrossClampsCategoriesAndCollapse() {
        mount()
        val original = compose.runOnIdle { requireNotNull(session.draft) }
        val initial = resizeRange()
        val min = initial.range.start
        val max = initial.range.endInclusive
        compose.onNodeWithContentDescription(text(R.string.default_player_editor_resize_preview)).assertIsDisplayed()
        resizeGrip().assert(SemanticsMatcher.expectValue(
            SemanticsProperties.StateDescription,
            compose.activity.getString(R.string.default_player_editor_preview_scale, 28)
        ))
        resizePreviewTo(min - 1f)
        assertEquals(min, resizeRange().current, 0f)
        resizeGrip().performSemanticsAction(SemanticsActions.SetProgress) { assertFalse(it(min)) }
        resizePreviewTo(max + 1f)
        assertEquals(max, resizeRange().current, 0f)
        resizeGrip().performSemanticsAction(SemanticsActions.SetProgress) { assertFalse(it(max)) }
        val largeHeight = previewHeight()

        compose.runOnIdle { viewport.value = DpSize(412.dp, 665.dp) }
        assertTrue(resizeRange().current < max)
        resizeGrip().performSemanticsAction(SemanticsActions.SetProgress) { assertFalse(it(max)) }
        compose.runOnIdle {
            assertEquals(max, session.preferredPreviewScale, 0f)
            viewport.value = DpSize(412.dp, 870.dp)
        }
        assertEquals(max, resizeRange().current, 0f)
        assertEquals(largeHeight, previewHeight(), 1f)

        for (category in listOf(DefaultPlayerEditorCategory.Visibility, DefaultPlayerEditorCategory.Appearance)) {
            compose.onNodeWithTag("default_player_editor_category_${category.name}").performClick()
            assertEquals(largeHeight, previewHeight(), 1f)
        }
        val toggle = compose.onNodeWithTag("default_player_editor_toggle_preview")
        toggle.performClick()
        resizeGrip().assertDoesNotExist()
        toggle.performClick()
        assertEquals(largeHeight, previewHeight(), 1f)

        for (arrangement in listOf(DefaultPlayerEditorPreviewArrangement.Balanced, DefaultPlayerEditorPreviewArrangement.WideWaveform)) {
            chooseArrangement(arrangement)
            assertTrue(resizeRange().current < max)
            assertPreviewAspectRatio(arrangement)
        }

        compose.runOnIdle { viewport.value = DpSize(240.dp, 870.dp) }
        resizeGrip().assertDoesNotExist()
        compose.onNodeWithTag("default_player_editor_preview").assertDoesNotExist()
        compose.onNodeWithText(text(R.string.default_player_editor_preview_needs_space)).assertIsDisplayed()
        compose.onNodeWithTag("default_player_editor_actions").assertIsDisplayed()
        compose.runOnIdle { viewport.value = DpSize(412.dp, 870.dp) }
        assertPreviewAspectRatio(DefaultPlayerEditorPreviewArrangement.WideWaveform)

        chooseArrangement(DefaultPlayerEditorPreviewArrangement.Vertical)
        assertEquals(largeHeight, previewHeight(), 1f)
        compose.runOnIdle {
            assertEquals(max, session.preferredPreviewScale, 0f)
            assertSame(original, session.draft)
            assertFalse(original.isDirty)
        }
    }

    @Test fun compactCollapseRetainsEditingAndSampleStateAcrossShells() {
        mount()
        val preview = compose.onNodeWithTag("default_player_editor_preview")
        val toggle = compose.onNodeWithTag("default_player_editor_toggle_preview")
        val controls = compose.onNodeWithTag("default_player_editor_controls")
        val category = compose.onNodeWithTag("default_player_editor_category_Visibility")
        preview.assertIsDisplayed()
        category.performClick().assertIsSelected()
        chooseArrangement(DefaultPlayerEditorPreviewArrangement.Balanced)
        compose.onNodeWithTag("default_player_editor_sample_seek")
            .performSemanticsAction(SemanticsActions.SetProgress) { assertTrue(it(96_000f)) }
        compose.onNodeWithContentDescription(text(R.string.default_player_editor_sample_pause)).performClick()
        visibility(DefaultPlayerElement.ARTWORK).performScrollTo().assertIsOn().performClick().assertIsOff()
        val workingDraft = compose.runOnIdle { requireNotNull(session.draft).also { assertTrue(it.isDirty) } }

        val expandedControlsTop = controls.fetchSemanticsNode().boundsInRoot.top
        toggle.performClick()
        preview.assertDoesNotExist()
        assertTrue(controls.fetchSemanticsNode().boundsInRoot.top < expandedControlsTop)
        category.assertIsSelected()
        controls.performScrollToNode(hasTestTag("default_player_editor_reset_visibility"))
        compose.onNodeWithTag("default_player_editor_reset_visibility").assertIsDisplayed()

        compose.runOnIdle { viewport.value = DpSize(1200.dp, 720.dp) }
        compose.onNodeWithTag("default_player_editor_preview_Balanced").assertIsDisplayed()
        toggle.assertDoesNotExist()
        compose.runOnIdle { viewport.value = DpSize(360.dp, 460.dp) }
        preview.assertDoesNotExist()
        compose.runOnIdle { viewport.value = DpSize(412.dp, 870.dp) }
        preview.assertDoesNotExist()
        toggle.performClick()
        compose.onNodeWithTag("default_player_editor_preview_Balanced").assertIsDisplayed()
        compose.onNodeWithContentDescription(text(R.string.default_player_editor_sample_play)).assertIsDisplayed()
        category.assertIsSelected()
        compose.runOnIdle {
            assertSame(workingDraft, session.draft)
            assertEquals(96_000, session.samplePositionMs)
            assertFalse(session.isSamplePlaying)
        }
    }

    @Test fun editorSuppliesTheThemeForegroundToCategoryContentInDarkAndLightThemes() {
        mount()
        compose.onNodeWithTag("default_player_editor_category_Appearance").performClick()
        val artworkLabel = compose.onNodeWithText(text(R.string.modern_artwork), useUnmergedTree = true)
        val darkForeground = artworkLabel.textColor()
        compose.runOnIdle {
            assertEquals(themeForeground, darkForeground)
            assertNotEquals(Color.Magenta, darkForeground)
            darkTheme.value = false
        }
        val lightForeground = artworkLabel.textColor()
        compose.runOnIdle { assertEquals(themeForeground, lightForeground) }
        assertNotEquals(darkForeground, lightForeground)
    }

    @Test fun shortLargeTextKeepsActionsReachableAndCanCollapseTheSample() {
        viewport.value = DpSize(360.dp, 460.dp)
        fontScale.floatValue = 1.8f
        mount()
        compose.onNodeWithTag("default_player_editor_Constrained").assertIsDisplayed()
        compose.onNodeWithTag("default_player_editor_preview").assertDoesNotExist()
        compose.onNodeWithTag("default_player_editor_toggle_preview").performClick()
        compose.onNodeWithTag("default_player_editor_preview_Vertical").assertIsDisplayed()
        resizeGrip().assertDoesNotExist()
        compose.runOnIdle { session.seekSample(100_000) }
        compose.onNodeWithTag("default_player_editor_toggle_preview").performClick()
        compose.onNodeWithTag("default_player_editor_preview").assertDoesNotExist()
        compose.onNodeWithTag("default_player_editor_save_as_new").performScrollTo().assertIsDisplayed().assertIsEnabled()
        compose.runOnIdle {
            assertEquals(100_000, session.samplePositionMs)
            assertFalse(requireNotNull(session.draft).isDirty)
        }
    }

    @Test fun constrainedApplyFailureKeepsFeedbackAndNamingReachable() {
        viewport.value = DpSize(360.dp, 460.dp)
        fontScale.floatValue = 1.8f
        submit = { DefaultPlayerPresetWriteResult.StorageFailed(java.io.IOException("Test write failure")) }
        mount()
        moveDown(DefaultPlayerSection.PROGRESS).assertIsDisplayed().performClick()
        val working = compose.runOnIdle { requireNotNull(session.draft).working }
        val page = compose.onNodeWithTag("default_player_editor_Constrained")
        val range = page.fetchSemanticsNode().config[SemanticsProperties.VerticalScrollAxisRange]
        page.performSemanticsAction(SemanticsActions.ScrollBy) { assertTrue(it(0f, range.maxValue())) }
        compose.waitUntil(5_000) { range.value() == range.maxValue() }

        val apply = compose.onNodeWithTag("default_player_editor_apply")
        apply.assertIsDisplayed().assertIsEnabled().performClick()
        val feedback = compose.onNodeWithTag("default_player_editor_commit_error")
        feedback.assert(hasText(text(R.string.default_player_presets_write_failed)))
            .assert(SemanticsMatcher.expectValue(SemanticsProperties.LiveRegion, LiveRegionMode.Polite))
            .assertIsDisplayed()
        apply.assertIsEnabled()
        compose.runOnIdle {
            assertSame(working, requireNotNull(session.draft).working)
            assertEquals(1, submissions.size)
            assertEquals(0, closed)
        }

        // Bring the action row fully into view after its feedback has expanded the page.
        page.performSemanticsAction(SemanticsActions.ScrollBy) { assertTrue(it(0f, range.maxValue())) }
        compose.waitUntil(5_000) { range.value() == range.maxValue() }
        apply.assertIsDisplayed().assertIsEnabled()
        compose.onNodeWithTag("default_player_editor_save_as_new").assertIsDisplayed().performClick()
        val name = compose.onNodeWithTag("defaultPlayerPresetName")
        name.assert(hasAnyAncestor(hasScrollAction())).performTextReplacement("x".repeat(41))
        val confirm = compose.onNodeWithTag("defaultPlayerPresetConfirm")
        confirm.assertIsDisplayed().performClick()
        compose.onNodeWithText(text(R.string.default_player_presets_name_too_long))
            .assert(hasAnyAncestor(hasScrollAction())).assertIsDisplayed()
        compose.onNodeWithText(text(R.string.settings_cancel)).assertIsDisplayed().performClick()
        compose.onNode(isDialog()).assertDoesNotExist()
        compose.runOnIdle {
            assertSame(working, requireNotNull(session.draft).working)
            assertEquals(1, submissions.size)
            assertEquals(catalog, storage.value.catalog.state)
        }
    }

    @Test fun activityRecreationRetainsDraftCategoryAndPreviewState() {
        mount()
        moveDown(DefaultPlayerSection.PROGRESS).performScrollTo().performClick()
        compose.onNodeWithTag("default_player_editor_category_Visibility").performClick()
        visibility(DefaultPlayerElement.ARTIST).performScrollTo().assertIsOff().performClick().assertIsOn()
        compose.onNodeWithTag("default_player_editor_category_Appearance").performClick()
        chooseArrangement(DefaultPlayerEditorPreviewArrangement.WideWaveform)
        resizePreviewTo(resizeRange().range.start)
        compose.onNodeWithContentDescription(text(R.string.default_player_editor_sample_pause)).performClick()
        compose.runOnIdle { session.seekSample(102_000) }
        openAppearanceGroup("artwork")
        selectAppearance("artwork_shape", ModernArtworkShape.SQUARE)
        val working = requireNotNull(session.draft).working
        compose.onNodeWithTag("default_player_editor_toggle_preview").performClick()
        viewport.value = DpSize(1200.dp, 720.dp)
        recreateEditor()

        compose.onNodeWithTag("default_player_editor_Expanded").assertIsDisplayed()
        compose.onNodeWithTag("default_player_editor_category_Appearance").assertIsSelected()
        appearanceChoice("artwork_shape", ModernArtworkShape.SQUARE).performScrollTo().assertIsSelected()
        compose.onNodeWithTag("default_player_editor_preview_WideWaveform").assertIsDisplayed()
        compose.onNodeWithContentDescription(text(R.string.default_player_editor_sample_play)).assertIsDisplayed()
        compose.runOnIdle {
            assertEquals(102_000, session.samplePositionMs)
            assertEquals(working, requireNotNull(session.draft).working)
            assertSame(custom.configuration, requireNotNull(session.draft).original)
            viewport.value = DpSize(412.dp, 870.dp)
        }
        compose.onNodeWithTag("default_player_editor_preview").assertDoesNotExist()
        compose.onNodeWithTag("default_player_editor_toggle_preview").performClick()
        compose.onNodeWithTag("default_player_editor_preview_WideWaveform").assertIsDisplayed()
        assertEquals(MIN_COMPACT_EDITOR_PREVIEW_SCALE, resizeRange().current, 0f)
    }

    @Test fun appearanceControlsEditEveryPresetFieldAndRestoreConditionalValues() {
        mount()
        selectCategory(DefaultPlayerEditorCategory.Appearance)
        val original = custom.configuration
        val groups = listOf("artwork", "background", "seekbar", "playback", "track_details", "spacing", "screen")
        for (group in groups) appearanceGroup(group).performScrollTo().assertIsDisplayed()
        compose.onNodeWithTag("default_player_appearance_artwork_shape").assertDoesNotExist()

        openAppearanceGroup("artwork")
        compose.runOnIdle { assertFalse(requireNotNull(session.draft).isDirty) }
        selectAppearance("artwork_shape", ModernArtworkShape.SQUARE)
        selectAppearance("artwork_size", ModernArtworkSize.COMPACT)
        selectAppearance("artwork_fit", ModernArtworkFit.SHOW_FULL)
        selectAppearance("artwork_shadow", ModernArtworkShadow.NONE)
        appearanceGroup("artwork").performScrollTo().performClick()
        compose.onNodeWithTag("default_player_appearance_artwork_shape").assertDoesNotExist()

        openAppearanceGroup("background")
        val blur = compose.onNodeWithTag("default_player_appearance_blur_strength")
        val dimming = compose.onNodeWithTag("default_player_appearance_dimming")
        val color = compose.onNodeWithTag("default_player_appearance_background_color")
        blur.assertDoesNotExist()
        color.assertDoesNotExist()
        selectAppearance("dimming", ModernDimmingStrength.HIGH)
        selectAppearance("background_style", ModernBackgroundStyle.DETAILED_ARTWORK)
        selectAppearance("blur_strength", ModernBlurStrength.LOW)
        selectAppearance("background_style", ModernBackgroundStyle.SOLID_COLOR)
        blur.assertDoesNotExist()
        dimming.assertDoesNotExist()
        color.assertExists()
        val swatch = 0xFF173A35L
        val swatchControl = compose.onNodeWithTag("default_player_appearance_background_swatch_FF173A35")
        val swatchNode = swatchControl.performScrollTo().assertIsDisplayed().fetchSemanticsNode()
        val minimumTarget = with(swatchNode.layoutInfo.density) { 48.dp.roundToPx() }
        assertTrue(swatchNode.size.width >= minimumTarget && swatchNode.size.height >= minimumTarget)
        swatchControl.assert(hasContentDescription("#FF173A35"))
            .performTouchInput { click(Offset(2f, 2f)) }
        swatchControl.assertIsSelected()
        assertEquals(swatch, compose.runOnIdle { requireNotNull(session.draft).working.appearance.background.solidColorArgb })

        setAppearanceColorChannel("hue", 225f)
        val afterHue = modernHsvToArgb(modernArgbToHsv(swatch).copy(hue = 225f))
        setAppearanceColorChannel("saturation", .8f)
        val afterSaturation = modernHsvToArgb(modernArgbToHsv(afterHue).copy(saturation = .8f))
        setAppearanceColorChannel("brightness", .48f)
        val editedColor = modernHsvToArgb(modernArgbToHsv(afterSaturation).copy(value = .48f))
        compose.onNode(isDialog()).assertDoesNotExist()

        selectAppearance("background_style", ModernBackgroundStyle.PURE_BLACK)
        color.assertDoesNotExist()
        blur.assertDoesNotExist()
        dimming.assertDoesNotExist()
        selectAppearance("background_style", ModernBackgroundStyle.DETAILED_ARTWORK)
        appearanceChoice("blur_strength", ModernBlurStrength.LOW).performScrollTo().assertIsSelected()
        appearanceChoice("dimming", ModernDimmingStrength.HIGH).performScrollTo().assertIsSelected()
        selectAppearance("background_style", ModernBackgroundStyle.SOLID_COLOR)
        color.assertExists()

        openAppearanceGroup("seekbar")
        selectAppearance("waveform_size", ModernWaveformSize.TALL)
        selectAppearance("waveform_density", ModernWaveformDensity.SPARSE)
        selectAppearance("progress_color", ModernSeekbarColorMode.WHITE)
        selectAppearance("seekbar_style", ModernSeekbarStyle.CLASSIC_BAR)
        compose.onNodeWithTag("default_player_appearance_waveform_size").assertDoesNotExist()
        compose.onNodeWithTag("default_player_appearance_waveform_density").assertDoesNotExist()
        appearanceChoice("progress_color", ModernSeekbarColorMode.WHITE).performScrollTo().assertIsSelected()
        selectAppearance("seekbar_style", ModernSeekbarStyle.WAVEFORM_GLOW)
        appearanceChoice("waveform_size", ModernWaveformSize.TALL).performScrollTo().assertIsSelected()
        appearanceChoice("waveform_density", ModernWaveformDensity.SPARSE).performScrollTo().assertIsSelected()

        openAppearanceGroup("playback")
        selectAppearance("controls_style", ModernControlStyle.OUTLINE)
        selectAppearance("controls_size", ModernControlSize.LARGE)
        selectAppearance("controls_accent", ModernControlAccent.APP_ACCENT)
        openAppearanceGroup("track_details")
        selectAppearance("metadata_alignment", ModernMetadataAlignment.LEFT)
        openAppearanceGroup("spacing")
        selectAppearance("layout_density", ModernLayoutDensity.COMPACT)
        // The badge has only one presentation in this editor, under Visibility.
        compose.onNodeWithText(text(R.string.modern_audio_quality_badge)).assertDoesNotExist()

        val appearanceScroll = compose.runOnIdle { session.controlScroll(DefaultPlayerEditorCategory.Appearance).value }
        assertTrue(appearanceScroll > 0)
        selectCategory(DefaultPlayerEditorCategory.Layout)
        selectCategory(DefaultPlayerEditorCategory.Appearance)
        compose.runOnIdle { assertEquals(appearanceScroll, session.controlScroll(DefaultPlayerEditorCategory.Appearance).value) }
        appearanceChoice("layout_density", ModernLayoutDensity.COMPACT).performScrollTo().assertIsSelected()
        appearanceChoice("controls_style", ModernControlStyle.OUTLINE).performScrollTo().assertIsSelected()
        compose.onNodeWithTag("default_player_appearance_artwork_shape").assertDoesNotExist()
        compose.onNodeWithTag("default_player_editor_preview_Vertical").assertIsDisplayed()

        val base = original.appearance
        val expected = base.copy(
            artwork = base.artwork.copy(
                shape = ModernArtworkShape.SQUARE, size = ModernArtworkSize.COMPACT,
                fit = ModernArtworkFit.SHOW_FULL, shadow = ModernArtworkShadow.NONE
            ),
            background = base.background.copy(
                style = ModernBackgroundStyle.SOLID_COLOR, blurStrength = ModernBlurStrength.LOW,
                dimmingStrength = ModernDimmingStrength.HIGH, solidColorArgb = editedColor
            ),
            controls = base.controls.copy(
                style = ModernControlStyle.OUTLINE, size = ModernControlSize.LARGE, accent = ModernControlAccent.APP_ACCENT
            ),
            seekbar = base.seekbar.copy(
                style = ModernSeekbarStyle.WAVEFORM_GLOW, waveformSize = ModernWaveformSize.TALL,
                waveformDensity = ModernWaveformDensity.SPARSE, colorMode = ModernSeekbarColorMode.WHITE
            ),
            layout = base.layout.copy(density = ModernLayoutDensity.COMPACT, metadataAlignment = ModernMetadataAlignment.LEFT)
        )
        compose.runOnIdle {
            val draft = requireNotNull(session.draft)
            assertEquals(expected, draft.working.appearance)
            assertSame(original.layout, draft.working.layout)
            assertTrue(draft.isDirty)
        }

        compose.runOnIdle { compose.activity.onBackPressedDispatcher.onBackPressed() }
        compose.onNodeWithText(text(R.string.default_player_editor_discard_title)).assertIsDisplayed()
        compose.waitUntil(timeoutMillis = 5_000) {
            compose.runOnUiThread { !compose.activity.window.decorView.hasWindowFocus() }
        }
        InstrumentationRegistry.getInstrumentation().sendKeyDownUpSync(KeyEvent.KEYCODE_BACK)
        compose.onNodeWithText(text(R.string.default_player_editor_discard_title)).assertDoesNotExist()
        compose.runOnIdle {
            assertEquals(expected, requireNotNull(session.draft).working.appearance)
            assertEquals(0, closed)
            assertTrue(submissions.isEmpty())
        }
    }

    @Test fun trackDetailsTypographyEditsTheSharedPreviewAndSurvivesRecreation() {
        viewport.value = DpSize(1200.dp, 720.dp)
        mount()
        selectCategory(DefaultPlayerEditorCategory.Appearance)
        appearanceChoice("metadata_size", ModernMetadataSize.STANDARD).assertDoesNotExist()
        openAppearanceGroup("track_details")
        appearanceChoice("metadata_alignment", custom.configuration.appearance.layout.metadataAlignment)
            .performScrollTo().assertIsSelected()
        selectAppearance("metadata_size", ModernMetadataSize.COMPACT)
        val title = compose.onNodeWithText(text(R.string.default_player_editor_sample_track), useUnmergedTree = true)
        val artist = compose.onNodeWithText("Sazanami", useUnmergedTree = true)
        val album = compose.onNodeWithText(text(R.string.default_player_editor_sample_album), useUnmergedTree = true)
        assertEquals(20.4f, title.textLayout().layoutInput.style.fontSize.value, 0.01f)
        val standardAlbumColor = album.textColor()
        artist.assertDoesNotExist()

        selectAppearance("metadata_size", ModernMetadataSize.LARGE)
        selectAppearance("title_weight", ModernTitleWeight.REGULAR)
        selectAppearance("secondary_metadata_emphasis", ModernSecondaryMetadataEmphasis.PROMINENT)
        selectAppearance("metadata_spacing", ModernMetadataSpacing.SPACIOUS)
        val expected = ModernMetadataAppearance(ModernMetadataSize.LARGE, ModernTitleWeight.REGULAR,
            ModernSecondaryMetadataEmphasis.PROMINENT, ModernMetadataSpacing.SPACIOUS)
        assertTrue(album.textColor().alpha > standardAlbumColor.alpha)
        compose.runOnIdle {
            val draft = requireNotNull(session.draft)
            assertEquals(expected, draft.working.appearance.metadata)
            assertEquals(custom.configuration.layout, draft.working.layout)
            assertEquals(custom.configuration, storage.value.catalog.state.resolve(custom.identity)?.configuration)
            assertTrue(draft.isDirty && submissions.isEmpty())
        }

        selectCategory(DefaultPlayerEditorCategory.Visibility)
        visibility(DefaultPlayerElement.ARTIST).performScrollTo().performClick().assertIsOn()
        selectCategory(DefaultPlayerEditorCategory.Appearance)
        for (arrangement in DefaultPlayerEditorPreviewArrangement.entries) {
            chooseArrangement(arrangement)
            val titleStyle = title.textLayout().layoutInput.style
            assertEquals(28.8f, titleStyle.fontSize.value, 0.01f)
            assertEquals(FontWeight.Normal, titleStyle.fontWeight)
            val artistNode = artist.fetchSemanticsNode()
            val expectedGap = with(artistNode.layoutInfo.density) { 10.dp.roundToPx().toFloat() }
            assertEquals(expectedGap, artistNode.boundsInRoot.top - title.fetchSemanticsNode().boundsInRoot.bottom, 0.5f)
            assertEquals(19.2f, artist.textLayout().layoutInput.style.fontSize.value, 0.01f)
            assertEquals(16.8f, album.textLayout().layoutInput.style.fontSize.value, 0.01f)
        }
        recreateEditor()
        compose.onNodeWithTag("default_player_editor_preview_WideWaveform").assertIsDisplayed()
        appearanceChoice("metadata_spacing", ModernMetadataSpacing.SPACIOUS).performScrollTo().assertIsSelected()
        assertEquals(28.8f, title.textLayout().layoutInput.style.fontSize.value, 0.01f)
        compose.onNodeWithTag("default_player_editor_reset_appearance").performScrollTo().performClick()
        assertEquals(24f, title.textLayout().layoutInput.style.fontSize.value, 0.01f)
        assertEquals(ModernMetadataAppearance(), compose.runOnIdle { requireNotNull(session.draft).working.appearance.metadata })
    }

    @Test fun screenSwitchSimulatesTheBarAcrossArrangementsWithoutChangingTheEditorWindow() {
        viewport.value = DpSize(1200.dp, 720.dp)
        mount()
        selectCategory(DefaultPlayerEditorCategory.Appearance)
        openAppearanceGroup("screen")
        val switch = compose.onNodeWithTag("default_player_editor_show_status_bar")
        val sampleBar = compose.onNodeWithTag("default_player_editor_sample_status_bar", useUnmergedTree = true)
        val progress = compose.onNodeWithTag("default_player_preview_progress", useUnmergedTree = true)
        val window = compose.activity.window
        val initialBars = compose.runOnIdle { requireNotNull(readSystemBarPresentation(window)) }
        switch.performScrollTo().assertIsOn().assert(
            SemanticsMatcher.expectValue(SemanticsProperties.Role, Role.Switch) and
                hasText(text(R.string.default_player_editor_show_status_bar))
        )

        for (arrangement in DefaultPlayerEditorPreviewArrangement.entries) {
            chooseArrangement(arrangement)
            sampleBar.assertIsDisplayed().assert(!hasClickAction())
            compose.onNodeWithText("9:41").assertDoesNotExist()
            val shownBounds = progress.fetchSemanticsNode().boundsInRoot
            switch.performScrollTo().performClick().assertIsOff()
            sampleBar.assertDoesNotExist()
            assertEquals(shownBounds, progress.fetchSemanticsNode().boundsInRoot)
            compose.runOnIdle {
                assertTrue(requireNotNull(session.draft).isDirty)
                assertEquals(initialBars, readSystemBarPresentation(window))
                assertEquals(custom.configuration, storage.value.catalog.state.resolve(custom.identity)?.configuration)
                assertTrue(submissions.isEmpty())
            }
            switch.performClick().assertIsOn()
        }

        switch.performScrollTo().performClick().assertIsOff()
        recreateEditor()
        switch.performScrollTo().assertIsOff()
        sampleBar.assertDoesNotExist()
        compose.onNodeWithTag("default_player_editor_reset_appearance").performScrollTo().performClick()
        switch.performScrollTo().assertIsOn()
        sampleBar.assertIsDisplayed()
    }

    @Test fun artworkSizeChoicesUpdateTheFittedEditorPreviewInEveryArrangement() {
        viewport.value = DpSize(1200.dp, 720.dp)
        mount(requireNotNull(catalog.resolve(BuiltIn(DefaultPlayerBuiltInPreset.DEFAULT))))
        selectCategory(DefaultPlayerEditorCategory.Appearance)
        openAppearanceGroup("artwork")
        val artwork = compose.onNodeWithTag("default_player_preview_artwork", useUnmergedTree = true)
        for (choice in DefaultPlayerEditorPreviewArrangement.entries) {
            chooseArrangement(choice)
            val frame = compose.onNodeWithTag("default_player_editor_preview_${choice.name}").assertIsDisplayed()
            val frameSize = frame.fetchSemanticsNode().boundsInRoot.size
            val (compact, standard, large) = ModernArtworkSize.entries.map { size ->
                selectAppearance("artwork_size", size)
                val width = artwork.assertIsDisplayed().fetchSemanticsNode().boundsInRoot.width
                val expected = compose.runOnIdle {
                    val working = requireNotNull(session.draft).working
                    assertEquals(size, working.appearance.artwork.size)
                    choice.resolve(working).layout.artworkSize.value * frameSize.width / choice.viewport.width.value
                }
                assertEquals("$choice / $size", expected, width, 1.5f)
                assertEquals(frameSize, frame.fetchSemanticsNode().boundsInRoot.size)
                width
            }
            assertTrue(compact < standard && standard < large)
        }
        compose.runOnIdle { assertTrue(submissions.isEmpty()) }
    }

    @Test fun artworkAndGradientControlsRenderAndRetainIndependentDraftValues() {
        viewport.value = DpSize(1200.dp, 720.dp)
        mount()
        val arrangement = DefaultPlayerEditorPreviewArrangement.Vertical
        chooseArrangement(arrangement)
        selectCategory(DefaultPlayerEditorCategory.Appearance)
        fun swatch(field: String, hex: String) =
            compose.onNodeWithTag("default_player_appearance_${field}_swatch_FF$hex")
        fun selectSwatch(field: String, hex: String) {
            swatch(field, hex).performScrollTo().performClick().assertIsSelected()
        }
        val artwork = compose.onNodeWithTag("default_player_preview_artwork", useUnmergedTree = true).assertIsDisplayed()
        val artworkBounds = artwork.fetchSemanticsNode().boundsInRoot
        openAppearanceGroup("artwork")
        appearanceChoice("border_color_mode", ModernArtworkBorderColorMode.CUSTOM).assertDoesNotExist()
        selectAppearance("artwork_shape", ModernArtworkShape.ROUNDED)
        selectAppearance("corner_rounding", ModernArtworkCornerRounding.GENEROUS)
        selectAppearance("artwork_shape", ModernArtworkShape.SQUARE)
        appearanceChoice("corner_rounding", ModernArtworkCornerRounding.GENEROUS).assertDoesNotExist()
        selectAppearance("artwork_shape", ModernArtworkShape.ROUNDED)
        appearanceChoice("corner_rounding", ModernArtworkCornerRounding.GENEROUS).performScrollTo().assertIsSelected()
        selectAppearance("border_thickness", ModernArtworkBorderThickness.THICK)
        selectAppearance("border_color_mode", ModernArtworkBorderColorMode.CUSTOM)
        selectSwatch("artwork_border", "49351F")
        val images = artwork.captureToImage().toPixelMap()
        assertEquals(artworkBounds.size, artwork.fetchSemanticsNode().boundsInRoot.size)
        val borderPixel = images[images.width / 2, 0]
        assertEquals(Color(0xFF49351F).red, borderPixel.red, .03f)
        assertEquals(Color(0xFF49351F).green, borderPixel.green, .03f)
        assertEquals(Color(0xFF49351F).blue, borderPixel.blue, .03f)
        selectAppearance("border_thickness", ModernArtworkBorderThickness.OFF)
        swatch("artwork_border", "49351F").assertDoesNotExist()
        selectAppearance("border_thickness", ModernArtworkBorderThickness.THICK)
        swatch("artwork_border", "49351F").performScrollTo().assertIsSelected()

        openAppearanceGroup("background")
        selectAppearance("background_style", ModernBackgroundStyle.CUSTOM_GRADIENT)
        appearanceChoice("dimming", ModernDimmingStrength.HIGH).assertDoesNotExist()
        selectAppearance("gradient_direction", ModernGradientDirection.HORIZONTAL)
        selectSwatch("gradient_start", "49351F")
        selectSwatch("gradient_end", "243B53")
        val beforeSwap = Color(previewBackgroundColor(arrangement))
        assertTrue(beforeSwap.red > beforeSwap.blue)
        compose.onNodeWithTag("default_player_appearance_gradient_swap").performScrollTo().performClick()
        val afterSwap = Color(previewBackgroundColor(arrangement))
        assertTrue(afterSwap.blue > afterSwap.red)
        swatch("gradient_start", "243B53").performScrollTo().assertIsSelected()
        swatch("gradient_end", "49351F").performScrollTo().assertIsSelected()
        selectAppearance("background_style", ModernBackgroundStyle.ALBUM_GRADIENT)
        swatch("gradient_start", "243B53").assertDoesNotExist()
        selectAppearance("background_style", ModernBackgroundStyle.CUSTOM_GRADIENT)
        recreateEditor()
        appearanceChoice("gradient_direction", ModernGradientDirection.HORIZONTAL).performScrollTo().assertIsSelected()
        swatch("gradient_start", "243B53").performScrollTo().assertIsSelected()
        swatch("gradient_end", "49351F").performScrollTo().assertIsSelected()
        for (field in listOf("gradient_start", "gradient_end")) {
            compose.onNodeWithTag("default_player_appearance_${field}_color_saturation").performScrollTo()
                .performSemanticsAction(SemanticsActions.SetProgress) { assertTrue(it(0f)) }
            compose.onNodeWithTag("default_player_appearance_${field}_color_brightness").performScrollTo()
                .performSemanticsAction(SemanticsActions.SetProgress) { assertTrue(it(1f)) }
        }
        compose.runOnIdle {
            val appearance = checkNotNull(session.draft).working.appearance
            assertEquals(0xFFFFFFFFL, appearance.background.gradient.startColorArgb)
            assertEquals(0xFFFFFFFFL, appearance.background.gradient.endColorArgb)
            assertEquals(0xFF49351FL, appearance.artwork.borderColorArgb)
        }
        // The actual shared text uses the light-gradient foreground, including established alpha roles.
        val title = compose.onNodeWithText(text(R.string.default_player_editor_sample_track), useUnmergedTree = true)
        val album = compose.onNodeWithText(text(R.string.default_player_editor_sample_album), useUnmergedTree = true)
        assertEquals(Color.Black, title.textColor())
        assertEquals(Color.Black.copy(alpha = .68f), album.textColor())
        val statusBand = compose.onNodeWithTag("default_player_editor_sample_status_bar", useUnmergedTree = true)
        val bandCenterY = statusBand.assertIsDisplayed().fetchSemanticsNode().size.height / 2
        val pixels = compose.onNodeWithTag("default_player_editor_preview_${arrangement.name}")
            .assertIsDisplayed().captureToImage().toPixelMap()
        // Between the status indicators, above the player content and its artwork shadow.
        assertEquals(Color.White.toArgb(), pixels[pixels.width / 2, bandCenterY].toArgb())
        assertTrue(submissions.isEmpty())
    }

    @Test fun immersiveEditorLocksTheArtworkRowAcrossFallbackAndRetainsDormantValues() {
        viewport.value = DpSize(1200.dp, 720.dp)
        mount()
        chooseArrangement(DefaultPlayerEditorPreviewArrangement.Vertical)
        selectCategory(DefaultPlayerEditorCategory.Appearance)
        openAppearanceGroup("artwork")
        selectAppearance("border_thickness", ModernArtworkBorderThickness.THICK)
        selectAppearance("artwork_presentation", ModernArtworkPresentation.IMMERSIVE)
        appearanceChoice("border_thickness", ModernArtworkBorderThickness.THICK).assertDoesNotExist()
        appearanceChoice("artwork_fit", ModernArtworkFit.CROP).assertExists()
        val artwork = compose.onNodeWithTag("default_player_preview_artwork", useUnmergedTree = true)
        selectAppearance("immersive_artwork_coverage", ModernImmersiveArtworkCoverage.COMPACT)
        val compact = artwork.assertIsDisplayed().fetchSemanticsNode().boundsInRoot
        selectAppearance("immersive_artwork_coverage", ModernImmersiveArtworkCoverage.EXTENDED)
        selectAppearance("immersive_artwork_fade", ModernImmersiveArtworkFade.LONG)
        val extended = artwork.assertIsDisplayed().fetchSemanticsNode().boundsInRoot
        assertEquals(compact.width, extended.width, 1f)
        assertTrue(extended.height > compact.height)
        selectCategory(DefaultPlayerEditorCategory.Layout)
        val section = DefaultPlayerSection.ARTWORK
        orderHint(section).performScrollTo().assertIsDisplayed()
        handle(section).assertDoesNotExist()
        moveUp(section).assertDoesNotExist()
        moveDown(section).assertDoesNotExist()
        val canonical = currentOrder()
        moveDown(DefaultPlayerSection.PROGRESS).performScrollTo().assertIsEnabled().performClick()
        val reordered = currentOrder()
        assertEquals(canonical.indexOf(section), reordered.indexOf(section))
        assertTrue(canonical != reordered)
        chooseArrangement(DefaultPlayerEditorPreviewArrangement.Balanced)
        orderHint(section).performScrollTo().assertIsDisplayed()
        handle(section).assertDoesNotExist()
        moveDown(section).assertDoesNotExist()
        assertEquals(reordered, currentOrder())
        selectCategory(DefaultPlayerEditorCategory.Appearance)
        selectAppearance("artwork_presentation", ModernArtworkPresentation.TRADITIONAL)
        appearanceChoice("immersive_artwork_fade", ModernImmersiveArtworkFade.LONG).assertDoesNotExist()
        appearanceChoice("border_thickness", ModernArtworkBorderThickness.THICK).performScrollTo().assertIsSelected()
        selectCategory(DefaultPlayerEditorCategory.Layout)
        handle(section).performScrollTo().assertIsDisplayed()
        moveUp(section).assertIsEnabled()
        compose.runOnIdle {
            val draft = requireNotNull(session.draft)
            assertEquals(custom.configuration, draft.original)
            assertEquals(ModernImmersiveArtworkCoverage.EXTENDED, draft.working.appearance.artwork.immersiveCoverage)
            assertEquals(ModernImmersiveArtworkFade.LONG, draft.working.appearance.artwork.immersiveFade)
            assertTrue(submissions.isEmpty() && liveCommits.isEmpty())
        }
    }

    @Test fun transportChoicesUpdateTheSharedPreviewAndRetainHiddenTimingIntent() {
        viewport.value = DpSize(1200.dp, 720.dp)
        mount()
        chooseArrangement(DefaultPlayerEditorPreviewArrangement.WideWaveform)
        selectCategory(DefaultPlayerEditorCategory.Visibility)
        visibility(DefaultPlayerElement.TOTAL_TIME).performScrollTo().assertIsOff().performClick().assertIsOn()
        selectCategory(DefaultPlayerEditorCategory.Appearance)
        openAppearanceGroup("playback")
        selectAppearance("controls_style", ModernControlStyle.KEYCAPS)
        selectAppearance("controls_style", ModernControlStyle.CAPSULE)
        selectAppearance("play_pause_emphasis", ModernPlayPauseEmphasis.PROMINENT)
        selectAppearance("control_distribution", ModernControlDistribution.COMPACT)
        openAppearanceGroup("seekbar")
        for (style in listOf(ModernSeekbarStyle.STEPPED_RAIL, ModernSeekbarStyle.DOT_TRAIL)) {
            selectAppearance("seekbar_style", style)
            appearanceChoice("waveform_size", ModernWaveformSize.TALL).assertDoesNotExist()
        }
        selectAppearance("seekbar_style", ModernSeekbarStyle.WAVEFORM_HORIZON)
        selectAppearance("waveform_size", ModernWaveformSize.TALL)
        selectAppearance("seekbar_style", ModernSeekbarStyle.DOT_TRAIL)
        selectAppearance("seekbar_style", ModernSeekbarStyle.WAVEFORM_HORIZON)
        appearanceChoice("waveform_size", ModernWaveformSize.TALL).performScrollTo().assertIsSelected()
        selectAppearance("duration_display", ModernDurationDisplay.REMAINING)
        selectAppearance("timing_size", ModernTimingSize.LARGE)
        selectAppearance("timing_placement", ModernTimingPlacement.ABOVE)

        compose.onNodeWithContentDescription(text(R.string.default_player_editor_sample_pause)).performClick()
        compose.onNodeWithTag("default_player_editor_sample_seek")
            .performSemanticsAction(SemanticsActions.SetProgress) { assertTrue(it(96_000f)) }
        val progress = compose.onNodeWithTag("default_player_preview_progress", useUnmergedTree = true)
        val remaining = compose.onNodeWithText("−1:58", useUnmergedTree = true).assertIsDisplayed()
        val elapsed = compose.onNodeWithText("1:36", useUnmergedTree = true)
        assertEquals(14.4f, remaining.textLayout().layoutInput.style.fontSize.value, .01f)
        val withLabels = progress.fetchSemanticsNode().boundsInRoot
        assertTrue(remaining.fetchSemanticsNode().boundsInRoot.bottom < withLabels.center.y)
        selectAppearance("timing_placement", ModernTimingPlacement.BELOW)
        assertTrue(remaining.fetchSemanticsNode().boundsInRoot.top > progress.fetchSemanticsNode().boundsInRoot.center.y)
        selectCategory(DefaultPlayerEditorCategory.Visibility)
        visibility(DefaultPlayerElement.TOTAL_TIME).performScrollTo().performClick().assertIsOff()
        remaining.assertDoesNotExist()
        elapsed.assertIsDisplayed()
        visibility(DefaultPlayerElement.ELAPSED_TIME).performScrollTo().performClick().assertIsOff()
        elapsed.assertDoesNotExist()
        assertTrue(progress.fetchSemanticsNode().boundsInRoot.height < withLabels.height)
        recreateEditor()
        val draft = compose.runOnIdle { requireNotNull(session.draft) }
        assertEquals(ModernDurationDisplay.REMAINING, draft.working.appearance.seekbar.durationDisplay)
        assertEquals(ModernTimingSize.LARGE, draft.working.appearance.seekbar.timingSize)
        assertEquals(ModernTimingPlacement.BELOW, draft.working.appearance.seekbar.timingPlacement)
        assertEquals(ModernControlStyle.CAPSULE, draft.working.appearance.controls.style)
        assertEquals(ModernPlayPauseEmphasis.PROMINENT, draft.working.appearance.controls.emphasis)
        assertEquals(ModernControlDistribution.COMPACT, draft.working.appearance.controls.distribution)
        val appearance = draft.working.appearance
        assertEquals(appearance, draft.resetLayout().working.appearance)
        assertEquals(appearance.seekbar, draft.resetVisibility().working.appearance.seekbar)
        assertEquals(ModernPlayerAppearance.Default.seekbar, draft.resetAppearance().working.appearance.seekbar)
        assertEquals(ModernPlayerAppearance.Default.controls, draft.resetAppearance().working.appearance.controls)
        assertTrue(submissions.isEmpty())
    }

    @Test fun immersiveDetailsPlacementUsesActualPreviewOrderAndRetainsItsDraftSelection() {
        viewport.value = DpSize(1200.dp, 720.dp)
        mount()
        chooseArrangement(DefaultPlayerEditorPreviewArrangement.Vertical)
        selectCategory(DefaultPlayerEditorCategory.Appearance)
        openAppearanceGroup("artwork")
        val field = "immersive_track_details_placement"
        val overFade = ModernImmersiveTrackDetailsPlacement.OVER_FADE
        appearanceChoice(field, overFade).assertDoesNotExist()
        selectAppearance("artwork_presentation", ModernArtworkPresentation.IMMERSIVE)
        appearanceChoice(field, ModernImmersiveTrackDetailsPlacement.BELOW_ARTWORK)
            .performScrollTo().assertIsSelected()
        selectAppearance(field, overFade)
        val orderHint = compose.onNodeWithText(text(R.string.default_player_editor_over_fade_order))
        orderHint.performScrollTo().assertIsDisplayed()
        val artwork = compose.onNodeWithTag("default_player_preview_artwork", useUnmergedTree = true)
        val title = compose.onNodeWithText(text(R.string.default_player_editor_sample_track), useUnmergedTree = true)
        fun assertOverlap(expected: Boolean) {
            val artworkBounds = artwork.assertIsDisplayed().fetchSemanticsNode().boundsInRoot
            val titleBounds = title.assertIsDisplayed().fetchSemanticsNode().boundsInRoot
            assertEquals(expected, titleBounds.top < artworkBounds.bottom)
        }
        assertOverlap(false)
        selectCategory(DefaultPlayerEditorCategory.Layout)
        moveDown(DefaultPlayerSection.PROGRESS).performScrollTo().performClick()
        assertOverlap(true)
        handle(DefaultPlayerSection.ARTWORK).assertDoesNotExist()
        handle(DefaultPlayerSection.METADATA).performScrollTo().assertIsDisplayed()
        chooseArrangement(DefaultPlayerEditorPreviewArrangement.WideWaveform)
        selectCategory(DefaultPlayerEditorCategory.Appearance)
        appearanceChoice(field, overFade).performScrollTo().assertIsSelected()
        chooseArrangement(DefaultPlayerEditorPreviewArrangement.Vertical)
        assertOverlap(true)
        compose.runOnIdle {
            assertEquals(custom.configuration, session.draft?.original)
            assertTrue(submissions.isEmpty() && liveCommits.isEmpty())
        }
    }

    @Test fun albumGradientPreviewRemovesOnlyTheStatusBarProtectionWhenHidden() {
        viewport.value = DpSize(1200.dp, 720.dp)
        mount() // The Colorful fixture uses Album Gradient with medium dimming.
        chooseArrangement(DefaultPlayerEditorPreviewArrangement.Vertical)
        selectCategory(DefaultPlayerEditorCategory.Appearance)
        openAppearanceGroup("screen")
        val switch = compose.onNodeWithTag("default_player_editor_show_status_bar")
        switch.performScrollTo().assertIsOn()
        val preview = compose.onNodeWithTag("default_player_editor_preview_Vertical").assertIsDisplayed()
        val bandCenterY = compose.onNodeWithTag("default_player_editor_sample_status_bar", useUnmergedTree = true)
            .fetchSemanticsNode().size.height / 2
        fun sampleGradient(): Pair<Color, Color> {
            val pixels = preview.captureToImage().toPixelMap()
            // Sample between the status indicators and near the side at mid-height to avoid player content.
            return pixels[pixels.width / 2, bandCenterY] to pixels[1, pixels.height / 2]
        }

        val (shownTop, shownMiddle) = sampleGradient()
        switch.performClick().assertIsOff()
        val (hiddenTop, hiddenMiddle) = sampleGradient()
        assertTrue("Hiding the bar should lighten its reserved band", hiddenTop.luminance() > shownTop.luminance())
        assertEquals("Dimming outside the band should stay the same", shownMiddle, hiddenMiddle)
    }

    @Test fun combinedStructureAndAppearanceReachEveryPreviewAndResetOnlyVisualFields() {
        mount()
        val artwork = compose.onNodeWithTag("default_player_preview_artwork", useUnmergedTree = true)
        val progress = compose.onNodeWithTag("default_player_preview_progress", useUnmergedTree = true)
        val title = compose.onNodeWithText(text(R.string.default_player_editor_sample_track), useUnmergedTree = true)
        val playIcon = compose.onNode(
            hasContentDescription(text(R.string.player_play)) and
                hasAnyAncestor(hasTestTag("default_player_editor_preview_Vertical")),
            useUnmergedTree = true
        )
        val samplePosition = 96_000
        compose.onNodeWithTag("default_player_editor_sample_seek")
            .performSemanticsAction(SemanticsActions.SetProgress) { assertTrue(it(samplePosition.toFloat())) }
        compose.onNodeWithContentDescription(text(R.string.default_player_editor_sample_pause)).performClick()

        moveDown(DefaultPlayerSection.PROGRESS).performScrollTo().performClick()
        selectCategory(DefaultPlayerEditorCategory.Visibility)
        visibility(DefaultPlayerElement.TITLE).performScrollTo().performClick().assertIsOff()
        visibility(DefaultPlayerElement.AUDIO_QUALITY).performScrollTo().performClick().assertIsOff()
        val originalArtworkWidth = artwork.assertIsDisplayed().fetchSemanticsNode().boundsInRoot.width
        visibility(DefaultPlayerElement.ARTWORK).performScrollTo().performClick().assertIsOff()
        val hiddenLayout = compose.runOnIdle { requireNotNull(session.draft).working.layout }
        artwork.assertDoesNotExist()
        title.assertDoesNotExist()
        selectCategory(DefaultPlayerEditorCategory.Appearance)
        openAppearanceGroup("artwork")
        selectAppearance("artwork_shape", ModernArtworkShape.SQUARE)
        selectAppearance("artwork_size", ModernArtworkSize.COMPACT)
        artwork.assertDoesNotExist()
        openAppearanceGroup("background")
        assertNotEquals(Color.Black.toArgb(), previewBackgroundColor(DefaultPlayerEditorPreviewArrangement.Vertical))
        selectAppearance("background_style", ModernBackgroundStyle.PURE_BLACK)
        assertEquals(Color.Black.toArgb(), previewBackgroundColor(DefaultPlayerEditorPreviewArrangement.Vertical))
        openAppearanceGroup("seekbar")
        selectAppearance("seekbar_style", ModernSeekbarStyle.WAVEFORM_PREVIEW)
        val standardProgressHeight = progress.fetchSemanticsNode().boundsInRoot.height
        selectAppearance("waveform_size", ModernWaveformSize.TALL)
        assertTrue(progress.fetchSemanticsNode().boundsInRoot.height > standardProgressHeight)
        openAppearanceGroup("playback")
        val standardPlayIconWidth = playIcon.assertIsDisplayed().fetchSemanticsNode().boundsInRoot.width
        selectAppearance("controls_style", ModernControlStyle.OUTLINE)
        selectAppearance("controls_size", ModernControlSize.LARGE)
        assertTrue(playIcon.assertIsDisplayed().fetchSemanticsNode().boundsInRoot.width > standardPlayIconWidth)

        compose.runOnIdle {
            val draft = requireNotNull(session.draft)
            assertSame(hiddenLayout, draft.working.layout)
            assertTrue(draft.isDirty)
        }
        selectCategory(DefaultPlayerEditorCategory.Visibility)
        visibility(DefaultPlayerElement.ARTWORK).performScrollTo().performClick().assertIsOn()
        val combined = compose.runOnIdle { requireNotNull(session.draft).working }
        assertTrue(artwork.assertIsDisplayed().fetchSemanticsNode().boundsInRoot.width < originalArtworkWidth)
        assertTrue(artwork.fetchSemanticsNode().boundsInRoot.bottom <= progress.fetchSemanticsNode().boundsInRoot.top)
        val before = custom.configuration.appearance
        assertEquals(before.copy(
            artwork = before.artwork.copy(shape = ModernArtworkShape.SQUARE, size = ModernArtworkSize.COMPACT),
            background = before.background.copy(style = ModernBackgroundStyle.PURE_BLACK),
            controls = before.controls.copy(style = ModernControlStyle.OUTLINE, size = ModernControlSize.LARGE),
            seekbar = before.seekbar.copy(style = ModernSeekbarStyle.WAVEFORM_PREVIEW, waveformSize = ModernWaveformSize.TALL),
            layout = before.layout.copy(showAudioQualityBadge = false)
        ), combined.appearance)
        assertEquals(DefaultPlayerSection.ARTWORK, combined.layout.sections.first().section)
        assertEquals(DefaultPlayerRegion.ARTWORK_TRAILING, combined.layout.sections.first().region)
        title.assertDoesNotExist()
        resizePreviewTo(resizeRange().range.start)

        chooseArrangement(DefaultPlayerEditorPreviewArrangement.Balanced)
        assertTrue(progress.fetchSemanticsNode().boundsInRoot.right <= artwork.fetchSemanticsNode().boundsInRoot.left)
        assertEquals(Color.Black.toArgb(), previewBackgroundColor(DefaultPlayerEditorPreviewArrangement.Balanced))
        chooseArrangement(DefaultPlayerEditorPreviewArrangement.WideWaveform)
        assertTrue(artwork.fetchSemanticsNode().boundsInRoot.bottom <= progress.fetchSemanticsNode().boundsInRoot.top)
        assertEquals(Color.Black.toArgb(), previewBackgroundColor(DefaultPlayerEditorPreviewArrangement.WideWaveform))
        chooseArrangement(DefaultPlayerEditorPreviewArrangement.Vertical)
        assertTrue(artwork.fetchSemanticsNode().boundsInRoot.bottom <= progress.fetchSemanticsNode().boundsInRoot.top)
        selectCategory(DefaultPlayerEditorCategory.Appearance)
        compose.runOnIdle { assertEquals(combined, requireNotNull(session.draft).working) }
        compose.onNodeWithTag("default_player_editor_reset_appearance").performScrollTo().performClick()
        compose.runOnIdle {
            val draft = requireNotNull(session.draft)
            val defaults = ModernPlayerAppearance.Default
            assertEquals(defaults.copy(layout = defaults.layout.copy(showAudioQualityBadge = false)),
                draft.working.appearance)
            assertSame(combined.layout, draft.working.layout)
            assertSame(custom.configuration, draft.original)
            assertSame(custom.configuration, storage.value.catalog.state.resolve(custom.identity)?.configuration)
            assertTrue(draft.isDirty)
            assertTrue(submissions.isEmpty())
            assertEquals(samplePosition, session.samplePositionMs)
            assertFalse(session.isSamplePlaying)
        }
        title.assertDoesNotExist()
        assertEquals(MIN_COMPACT_EDITOR_PREVIEW_SCALE, resizeRange().current, 0f)
    }

    @Test fun sharedPreviewRendersDraftAndUsesOnlySampleInputs() {
        mount()
        val scrub = DirectSeekGestureControl(live) { liveCommits += it }
        val before = compose.runOnIdle {
            scrub.beginDirectTouch()
            scrub.sampleDirectTouch(45_000)
            livePublications.toList()
        }

        val title = text(R.string.default_player_editor_sample_track)
        val album = text(R.string.default_player_editor_sample_album)
        compose.onNodeWithText(title, useUnmergedTree = true).assertExists()
        compose.onNodeWithText(album, useUnmergedTree = true).assertExists()
        compose.onNodeWithText("Sazanami", useUnmergedTree = true).assertDoesNotExist()
        compose.onNodeWithText("FLAC", substring = true, useUnmergedTree = true).assertExists()
        compose.onAllNodes(hasClickAction() and hasAnyAncestor(hasTestTag("default_player_editor_preview_Vertical")))
            .assertCountEquals(0)
        val sampleSeek = compose.onNodeWithTag("default_player_editor_sample_seek").assertIsDisplayed()
        // Semantics bounds exclude the expanded touch area. Tap just inside both edges of the 48 dp target.
        val nearEdge = with(sampleSeek.fetchSemanticsNode().layoutInfo.density) { 23.dp.toPx() }
        for ((fraction, offset) in listOf(0.25f to -nearEdge, 0.75f to nearEdge)) {
            val positionBeforeTap = compose.runOnIdle { session.samplePositionMs }
            sampleSeek.performTouchInput { click(Offset(width * fraction, centerY + offset)) }
            compose.runOnIdle {
                assertNotEquals("Tap near the sample seek target edge must seek", positionBeforeTap, session.samplePositionMs)
            }
        }
        sampleSeek.performSemanticsAction(SemanticsActions.SetProgress) { assertTrue(it(105_000f)) }
        compose.onNodeWithContentDescription(text(R.string.default_player_editor_sample_pause)).performClick()
        resizePreviewTo(resizeRange().range.start)
        chooseArrangement(DefaultPlayerEditorPreviewArrangement.Balanced)
        compose.onNodeWithTag("default_player_editor_preview_Balanced").assertIsDisplayed()
        chooseArrangement(DefaultPlayerEditorPreviewArrangement.WideWaveform)
        compose.onNodeWithTag("default_player_editor_preview_WideWaveform").assertIsDisplayed()
        compose.runOnIdle {
            assertFalse(requireNotNull(session.draft).isDirty)
            session.editAppearance { it.copy(layout = it.layout.copy(showAudioQualityBadge = false)) }
            session.replaceLayout(DefaultPlayerLayoutRequest(hiddenElementIds = listOf("title", "artist", "total_time")))
        }
        compose.onNodeWithTag("default_player_editor_category_Visibility").performClick()
        compose.onNodeWithText(title, useUnmergedTree = true).assertDoesNotExist()
        compose.onNodeWithText(album, useUnmergedTree = true).assertExists()
        compose.onNodeWithText("FLAC", substring = true, useUnmergedTree = true).assertDoesNotExist()
        compose.runOnIdle {
            assertEquals(105_000, session.samplePositionMs)
            assertFalse(session.isSamplePlaying)
            assertEquals(before, livePublications)
            assertTrue(liveCommits.isEmpty())
            assertSame(custom.configuration, storage.value.catalog.state.resolve(custom.identity)?.configuration)
            scrub.completeDirectTouch()
            assertEquals(listOf(45_000), liveCommits)
            scrub.dispose()
        }
    }

    @Test fun layoutButtonsMoveTheStableSectionAndDisableBoundaryActions() {
        mount()
        val original = custom.configuration.layout.sections.map { it.section }
        moveUp(DefaultPlayerSection.PROGRESS).performScrollTo().assertIsNotEnabled()
        moveDown(DefaultPlayerSection.PLAYBACK_CONTROLS).performScrollTo().assertIsNotEnabled()

        val artworkName = text(R.string.modern_artwork)
        val upLabel = compose.activity.getString(R.string.queue_move_up, artworkName)
        compose.onNodeWithContentDescription(upLabel).performScrollTo().assertIsEnabled().performClick()
        assertOrder(listOf(DefaultPlayerSection.ARTWORK, DefaultPlayerSection.PROGRESS) + original.drop(2))
        moveUp(DefaultPlayerSection.ARTWORK).performScrollTo().assertIsNotEnabled()

        moveDown(DefaultPlayerSection.ARTWORK).performScrollTo().assertIsEnabled().performClick()
        assertOrder(original)
        compose.runOnIdle { assertFalse(requireNotNull(session.draft).isDirty) }
    }

    @Test fun handleDragAutoScrollsAndRetainsAcceptedOrderWhenInterrupted() {
        viewport.value = DpSize(412.dp, 820.dp)
        mount()
        resizePreviewTo(resizeRange().range.endInclusive)
        val original = custom.configuration.layout.sections.map { it.section }
        val progress = DefaultPlayerSection.PROGRESS
        handle(DefaultPlayerSection.PLAYBACK_CONTROLS).assertIsNotDisplayed()
        compose.onNodeWithTag("default_player_editor_controls").performTouchInput { swipeUp() }
        compose.runOnIdle { assertTrue(session.controlScroll(DefaultPlayerEditorCategory.Layout).value > 0) }
        assertOrder(original)

        handle(progress).performScrollTo()
        val scrollBeforeDrag = compose.runOnIdle { session.controlScroll(DefaultPlayerEditorCategory.Layout).value }
        dragToEdge(progress, downward = true, expectedIndex = original.lastIndex, cancelGesture = true)
        assertOrder(original.drop(1) + progress)
        compose.runOnIdle {
            assertTrue(session.controlScroll(DefaultPlayerEditorCategory.Layout).value > scrollBeforeDrag)
        }
        compose.onNodeWithTag("default_player_editor_preview_Vertical").assertIsDisplayed()

        compose.runOnIdle { fontScale.floatValue = 1.6f }
        chooseArrangement(DefaultPlayerEditorPreviewArrangement.WideWaveform)
        resizePreviewTo(resizeRange().range.start)
        orderHint(DefaultPlayerSection.PROGRESS).assertExists()
        dragToEdge(progress, downward = false, expectedIndex = 0, cancelGesture = false)
        assertOrder(original)
        compose.runOnIdle { assertFalse(requireNotNull(session.draft).isDirty) }
    }

    @Test fun resizingDuringSectionDragStopsTheGestureAndKeepsAcceptedMoves() {
        mount()
        val progress = DefaultPlayerSection.PROGRESS
        val artwork = DefaultPlayerSection.ARTWORK
        val original = currentOrder()
        val handleNode = handle(progress).performScrollTo().assertIsDisplayed().fetchSemanticsNode()
        val origin = handleNode.boundsInRoot.center
        val artworkRow = compose.onNodeWithTag("default_player_editor_section_artwork", useUnmergedTree = true)
            .fetchSemanticsNode().boundsInRoot
        val crossing = with(handleNode.layoutInfo.density) { 16.dp.toPx() }
        val accepted = listOf(artwork, progress) + original.drop(2)

        compose.mainClock.autoAdvance = false
        try {
            compose.onRoot().performTouchInput {
                down(origin)
                moveTo(Offset(origin.x, artworkRow.center.y + crossing))
            }
            try {
                compose.mainClock.advanceTimeUntil(timeoutMillis = 1_000) { currentOrder() == accepted }
                resizePreviewTo(resizeRange().range.start)
                compose.mainClock.advanceTimeByFrame()
                val bottom = compose.onNodeWithTag("default_player_editor_controls")
                    .fetchSemanticsNode().boundsInRoot.bottom
                compose.onRoot().performTouchInput { moveTo(Offset(origin.x, bottom + crossing)) }
                compose.mainClock.advanceTimeBy(240)
                assertOrder(accepted)
            } finally {
                compose.onRoot().performTouchInput { cancel() }
            }
        } finally {
            compose.mainClock.autoAdvance = true
        }
        moveUp(progress).performScrollTo().performClick()
        assertOrder(original)
    }

    @Test fun arrangementGuidanceFollowsRowsWithoutLockingCanonicalOrder() {
        mount()
        val artwork = DefaultPlayerSection.ARTWORK
        val progress = DefaultPlayerSection.PROGRESS
        orderHint(artwork).assertDoesNotExist()
        orderHint(progress).assertDoesNotExist()

        chooseArrangement(DefaultPlayerEditorPreviewArrangement.Balanced)
        orderHint(artwork).performScrollTo().assertIsDisplayed()
        orderHint(progress).assertDoesNotExist()
        moveUp(artwork).performScrollTo().assertIsEnabled().performClick()
        compose.runOnIdle { assertEquals(artwork, currentOrder().first()) }

        chooseArrangement(DefaultPlayerEditorPreviewArrangement.WideWaveform)
        orderHint(artwork).performScrollTo().assertIsDisplayed()
        orderHint(progress).performScrollTo().assertIsDisplayed()
        moveDown(progress).performScrollTo().assertIsEnabled().performClick()
        val reordered = listOf(
            artwork, DefaultPlayerSection.METADATA, progress,
            DefaultPlayerSection.UTILITY_ACTIONS, DefaultPlayerSection.PLAYBACK_CONTROLS
        )
        assertOrder(reordered)
        chooseArrangement(DefaultPlayerEditorPreviewArrangement.Vertical)
        orderHint(artwork).assertDoesNotExist()
        orderHint(progress).assertDoesNotExist()
        assertOrder(reordered)
    }

    @Test fun structuralControlsUpdateTheSharedPreviewAcrossArrangements() {
        mount()
        val artwork = compose.onNodeWithTag("default_player_preview_artwork", useUnmergedTree = true)
        val progress = compose.onNodeWithTag("default_player_preview_progress", useUnmergedTree = true)
        fun artworkBounds() = artwork.assertIsDisplayed().fetchSemanticsNode().boundsInRoot
        fun progressBounds() = progress.assertIsDisplayed().fetchSemanticsNode().boundsInRoot
        val title = compose.onNodeWithText(text(R.string.default_player_editor_sample_track), useUnmergedTree = true)
        val artist = compose.onNodeWithText("Sazanami", useUnmergedTree = true)
        val album = compose.onNodeWithText(text(R.string.default_player_editor_sample_album), useUnmergedTree = true)
        val badge = compose.onNodeWithText("FLAC", substring = true, useUnmergedTree = true)
        val utility = compose.onNodeWithTag(DefaultPlayerUtilityRowTag, useUnmergedTree = true)
        val pill = compose.onNodeWithTag(DefaultPlayerMetadataPillTag, useUnmergedTree = true)
        val samplePosition = 96_000
        val elapsed = compose.onNodeWithText(formatDuration(samplePosition), useUnmergedTree = true)
        val total = compose.onNodeWithText(formatDuration(EDITOR_SAMPLE_DURATION_MS), useUnmergedTree = true)
        compose.onNodeWithTag("default_player_editor_sample_seek")
            .performSemanticsAction(SemanticsActions.SetProgress) { assertTrue(it(samplePosition.toFloat())) }
        compose.onNodeWithContentDescription(text(R.string.default_player_editor_sample_pause)).performClick()

        assertTrue(progressBounds().bottom <= artworkBounds().top)
        moveDown(DefaultPlayerSection.PROGRESS).performScrollTo().performClick()
        assertTrue(artworkBounds().bottom <= progressBounds().top)
        val canonicalOrder = currentOrder()
        assertEquals(DefaultPlayerSection.ARTWORK, canonicalOrder.first())

        compose.onNodeWithTag("default_player_editor_category_Visibility").performClick()
        val switchRole = SemanticsMatcher.expectValue(SemanticsProperties.Role, Role.Switch)
        compose.onAllNodes(switchRole and hasAnyAncestor(hasTestTag("default_player_editor_controls")))
            .assertCountEquals(DefaultPlayerElement.entries.count { it.visibilityRule != DefaultPlayerVisibilityRule.REQUIRED })
        for (element in DefaultPlayerElement.entries.filter { it.visibilityRule == DefaultPlayerVisibilityRule.REQUIRED }) {
            visibility(element).assertDoesNotExist()
        }
        title.assertExists()
        artist.assertDoesNotExist()
        album.assertExists()
        badge.assertExists()
        val pillBounds = pill.fetchSemanticsNode().boundsInRoot
        assertTrue(pillBounds.top >= album.fetchSemanticsNode().boundsInRoot.bottom - 1f)
        assertTrue(pillBounds.bottom <= utility.fetchSemanticsNode().boundsInRoot.top + 1f)
        elapsed.assertExists()
        total.assertDoesNotExist()

        visibility(DefaultPlayerElement.TITLE).performScrollTo().assertIsOn().performClick().assertIsOff()
        visibility(DefaultPlayerElement.ARTIST).performScrollTo().assertIsOff().performClick().assertIsOn()
        title.assertDoesNotExist()
        artist.assertExists()
        visibility(DefaultPlayerElement.ALBUM).performScrollTo().assertIsOn().performClick().assertIsOff()
        album.assertDoesNotExist()
        artist.assertExists()
        visibility(DefaultPlayerElement.ELAPSED_TIME).performScrollTo().assertIsOn().performClick().assertIsOff()
        elapsed.assertDoesNotExist()
        total.assertDoesNotExist()
        progress.assertExists()
        visibility(DefaultPlayerElement.TOTAL_TIME).performScrollTo().assertIsOff().performClick().assertIsOn()
        total.assertExists()
        visibility(DefaultPlayerElement.AUDIO_QUALITY).performScrollTo().assertIsOn().performClick().assertIsOff()
        badge.assertDoesNotExist()
        pill.assertDoesNotExist()
        utility.assertExists()
        visibility(DefaultPlayerElement.ARTIST).performScrollTo().performClick().assertIsOff()
        artist.assertDoesNotExist()
        visibility(DefaultPlayerElement.ARTIST).performClick().assertIsOn()
        artist.assertExists()
        compose.runOnIdle {
            val working = requireNotNull(session.draft).working
            assertFalse(working.appearance.layout.showAudioQualityBadge)
            assertFalse(DefaultPlayerElement.AUDIO_QUALITY in working.layout.hiddenElements)
        }

        chooseArrangement(DefaultPlayerEditorPreviewArrangement.Balanced)
        utility.assertDoesNotExist()
        assertTrue(progressBounds().right <= artworkBounds().left)
        visibility(DefaultPlayerElement.ARTWORK).performScrollTo().performClick().assertIsOff()
        artwork.assertDoesNotExist()
        compose.onNodeWithTag("default_player_editor_category_Layout").performClick()
        compose.onNodeWithTag("default_player_editor_hidden_artwork", useUnmergedTree = true)
            .performScrollTo().assertIsDisplayed()
        placement(DefaultPlayerRegion.ARTWORK_TRAILING).performScrollTo().assertIsSelected()
        placement(DefaultPlayerRegion.ARTWORK_LEADING).performScrollTo().performClick().assertIsSelected()
        artwork.assertDoesNotExist()
        assertOrder(canonicalOrder)
        compose.onNodeWithTag("default_player_editor_category_Visibility").performClick()
        visibility(DefaultPlayerElement.ARTWORK).performScrollTo().assertIsOff().performClick().assertIsOn()
        assertTrue(artworkBounds().right <= progressBounds().left)

        chooseArrangement(DefaultPlayerEditorPreviewArrangement.WideWaveform)
        utility.assertDoesNotExist()
        compose.onNodeWithTag("default_player_editor_preview_WideWaveform").assertIsDisplayed()
        assertTrue(artworkBounds().bottom <= progressBounds().top)
        chooseArrangement(DefaultPlayerEditorPreviewArrangement.Vertical)
        utility.assertExists()
        assertTrue(artworkBounds().bottom <= progressBounds().top)

        compose.onNodeWithTag("default_player_editor_category_Layout").performClick().assertIsSelected()
        assertOrder(canonicalOrder)
        for (section in canonicalOrder) {
            handle(section).performScrollTo().assertIsDisplayed()
        }
        compose.runOnIdle {
            val draft = requireNotNull(session.draft)
            assertEquals(DefaultPlayerRegion.ARTWORK_LEADING, draft.working.layout.sections.first().region)
            assertSame(custom.configuration, draft.original)
            assertSame(custom.configuration, storage.value.catalog.state.resolve(custom.identity)?.configuration)
            assertEquals(samplePosition, session.samplePositionMs)
            assertFalse(session.isSamplePlaying)
        }
    }

    @Test fun resetButtonsRestoreOnlyTheirCategory() {
        mount()
        val defaults = DefaultPlayerLayoutConfiguration.legacyEquivalent()
        compose.onNodeWithTag("default_player_editor_category_Visibility").performClick()
        visibility(DefaultPlayerElement.ARTWORK).performScrollTo().performClick().assertIsOff()
        visibility(DefaultPlayerElement.AUDIO_QUALITY).performScrollTo().performClick().assertIsOff()

        val beforeLayoutReset = compose.runOnIdle { requireNotNull(session.draft).working }
        compose.onNodeWithTag("default_player_editor_category_Layout").performClick()
        compose.onNodeWithTag("default_player_editor_reset_layout").performScrollTo().performClick()
        compose.runOnIdle {
            val draft = requireNotNull(session.draft)
            assertEquals(defaults.sections, draft.working.layout.sections)
            assertEquals(beforeLayoutReset.layout.hiddenElements, draft.working.layout.hiddenElements)
            assertEquals(beforeLayoutReset.appearance, draft.working.appearance)
            assertTrue(draft.isDirty)
        }

        placement(DefaultPlayerRegion.ARTWORK_TRAILING).performScrollTo().performClick().assertIsSelected()
        val beforeVisibilityReset = compose.runOnIdle { requireNotNull(session.draft).working }
        compose.onNodeWithTag("default_player_editor_category_Visibility").performClick()
        compose.onNodeWithTag("default_player_editor_reset_visibility").performScrollTo().performClick()
        visibility(DefaultPlayerElement.ARTWORK).performScrollTo().assertIsOn()
        visibility(DefaultPlayerElement.AUDIO_QUALITY).performScrollTo().assertIsOn()
        compose.onNodeWithTag("default_player_preview_artwork", useUnmergedTree = true).assertIsDisplayed()
        compose.onNodeWithText("FLAC", substring = true, useUnmergedTree = true).assertExists()
        compose.runOnIdle {
            val draft = requireNotNull(session.draft)
            assertEquals(beforeVisibilityReset.layout.sections, draft.working.layout.sections)
            assertEquals(defaults.hiddenElements, draft.working.layout.hiddenElements)
            assertEquals(custom.configuration.appearance, draft.working.appearance)
            assertTrue(draft.isDirty)
        }
    }

    @Test fun dirtyBackAndTransactionHandlersUseTheIntendedDraftWithoutSavingIt() {
        mount()
        compose.onNodeWithTag("default_player_editor_apply").assertIsNotEnabled()
        moveDown(DefaultPlayerSection.PROGRESS).performScrollTo().performClick()
        compose.onNodeWithTag("default_player_editor_apply").performClick()
        compose.onNodeWithText(text(R.string.default_player_presets_write_failed)).assertIsDisplayed()
        compose.runOnIdle {
            val draft = requireNotNull(session.draft)
            assertEquals(draft.commit(Operation.Apply), submissions.single())
            assertEquals(custom.identity, draft.sourceId)
            assertEquals(epoch, draft.replacementEpoch)
            assertEquals(custom.configuration, draft.original)
            assertSame(custom, catalog.resolve(custom.identity))
        }
        compose.onNodeWithTag("default_player_editor_save_as_new").performClick()
        compose.onNodeWithTag("defaultPlayerPresetName").performTextReplacement("Unsaved copy")
        compose.onNodeWithText(text(R.string.settings_cancel)).performClick()
        compose.onNodeWithTag("defaultPlayerPresetName").assertDoesNotExist()
        compose.onNodeWithTag("default_player_editor_back").performClick()
        compose.onNodeWithText(text(R.string.default_player_editor_discard_title)).assertIsDisplayed()
        compose.onNodeWithText(text(R.string.default_player_editor_keep_editing)).performClick()
        compose.runOnIdle {
            assertTrue(requireNotNull(session.draft).isDirty)
            storage.value = storage.value.copy(replacementEpoch = epoch + 1)
        }
        compose.onNodeWithTag("default_player_editor_apply").assertIsNotEnabled()
        compose.onNodeWithTag("default_player_editor_save_as_new").assertIsNotEnabled()
        compose.onNodeWithText(text(R.string.default_player_editor_catalog_replaced)).assertIsDisplayed()
        compose.runOnIdle { compose.activity.onBackPressedDispatcher.onBackPressed() }
        compose.onNodeWithText(text(R.string.default_player_editor_discard_title)).assertIsDisplayed()
        // Match the dialog button by its action ancestry rather than the identically named footer.
        compose.onNode(hasClickAction() and hasText(text(R.string.default_player_editor_discard)) and
            hasAnyAncestor(isDialog())).performClick()
        compose.runOnIdle {
            assertNull(session.draft)
            assertEquals(1, closed)
            assertEquals(1, submissions.size)
        }
    }

    @Test fun builtInDraftOffersCopyButCleanBackClosesWithoutConfirmation() {
        val builtIn = requireNotNull(catalog.resolve(BuiltIn(DefaultPlayerBuiltInPreset.MINIMAL)))
        mount(builtIn)
        compose.onNodeWithTag("default_player_editor_apply").assertDoesNotExist()
        compose.onNodeWithTag("default_player_editor_save_as_new").performClick()
        compose.onNodeWithTag("defaultPlayerPresetName").assertIsDisplayed()
        compose.onNodeWithText(text(R.string.settings_cancel)).performClick()
        compose.onNodeWithTag("default_player_editor_back").performClick()
        compose.onNodeWithText(text(R.string.default_player_editor_discard_title)).assertDoesNotExist()
        compose.runOnIdle {
            assertTrue(submissions.isEmpty())
            assertNull(session.draft)
            assertEquals(1, closed)
        }
    }

    @Test fun submittingApplySurvivesRecreationAndClosesOnlyOnce() {
        val result = CompletableDeferred<DefaultPlayerPresetWriteResult>()
        submit = { result.await() }
        mount()
        moveDown(DefaultPlayerSection.PROGRESS).performScrollTo().performClick()
        compose.onNodeWithTag("default_player_editor_apply").performClick()
        compose.onNodeWithTag("default_player_editor_saving").assertIsDisplayed()
        compose.onNodeWithTag("default_player_editor_apply").assertIsNotEnabled()
        compose.onNodeWithTag("default_player_editor_save_as_new").assertIsNotEnabled()
        compose.onNodeWithTag("default_player_editor_close").assertIsNotEnabled()
        compose.onNodeWithTag("default_player_editor_back").assertIsNotEnabled()
        compose.runOnIdle { compose.activity.onBackPressedDispatcher.onBackPressed() }
        compose.onNodeWithText(text(R.string.default_player_editor_discard_title)).assertDoesNotExist()
        recreateEditor()
        compose.onNodeWithTag("default_player_editor_saving").assertIsDisplayed()
        compose.runOnIdle {
            val request = submissions.single()
            assertEquals(requireNotNull(session.draft).commit(Operation.Apply), request)
            val committed = catalog.update(request.sourceId, request.working.appearance,
                request.working.layout.toRequest(), selectAfterSave = true) as DefaultPlayerPresetResult.Success
            storage.value = storage.value.copy(catalog = StoredDefaultPlayerPresets(committed.state))
            result.complete(DefaultPlayerPresetWriteResult.Success(committed.state))
        }
        compose.onNodeWithTag("default_player_editor_apply").assertDoesNotExist()
        recreateEditor()
        compose.runOnIdle {
            assertNull(session.draft)
            assertEquals(1, closed)
            assertEquals(1, submissions.size)
            assertEquals(custom.identity, storage.value.catalog.state.selectedIdentity)
        }
    }

    @Test fun saveAsNewKeepsCandidateAcrossRecreationAndRetriesAfterNameConflict() {
        val allowCommit = CompletableDeferred<Unit>()
        submit = { request ->
            val op = request.operation as Operation.SaveAsNew
            when (val result = catalog.create(op.id.id, op.name, request.working.appearance,
                request.working.layout.toRequest(), selectAfterSave = true)) {
                is DefaultPlayerPresetResult.Rejected -> DefaultPlayerPresetWriteResult.Rejected(result.reason)
                is DefaultPlayerPresetResult.Success -> {
                    allowCommit.await()
                    storage.value = storage.value.copy(catalog = StoredDefaultPlayerPresets(result.state))
                    DefaultPlayerPresetWriteResult.Success(result.state)
                }
            }
        }
        mount()
        compose.onNodeWithTag("default_player_editor_reset_layout").performScrollTo().performClick()
        selectCategory(DefaultPlayerEditorCategory.Visibility)
        visibility(DefaultPlayerElement.TITLE).performScrollTo().performClick().assertIsOff()
        selectCategory(DefaultPlayerEditorCategory.Appearance)
        openAppearanceGroup("background")
        selectAppearance("background_style", ModernBackgroundStyle.PURE_BLACK)
        val working = compose.runOnIdle { requireNotNull(session.draft).working }
        compose.onNodeWithTag("default_player_editor_save_as_new").performClick()
        val nameInput = compose.onNodeWithTag("defaultPlayerPresetName")
        val confirm = compose.onNodeWithTag("defaultPlayerPresetConfirm")
        confirm.performClick()
        compose.onNodeWithText(text(R.string.default_player_presets_name_blank)).assertIsDisplayed()
        compose.runOnIdle { assertTrue(submissions.isEmpty()) }
        nameInput.performTextReplacement(custom.name)
        recreateEditor()
        nameInput.assert(hasText(custom.name))
        confirm.performClick()
        compose.onNodeWithText(text(R.string.default_player_presets_name_duplicate)).assertIsDisplayed()
        compose.runOnIdle {
            assertSame(working, requireNotNull(session.draft).working)
            assertEquals(1, submissions.size)
            assertEquals(catalog, storage.value.catalog.state)
        }
        nameInput.performTextReplacement("After dark")
        confirm.performClick()
        compose.onNodeWithText(text(R.string.default_player_editor_saving)).assertIsDisplayed()
        nameInput.assertIsNotEnabled()
        confirm.assertIsNotEnabled()
        compose.onNodeWithText(text(R.string.settings_cancel)).assertIsNotEnabled()
        compose.runOnIdle { compose.activity.onBackPressedDispatcher.onBackPressed() }
        nameInput.assertIsDisplayed()
        compose.runOnIdle { allowCommit.complete(Unit) }
        nameInput.assertDoesNotExist()
        compose.runOnIdle {
            val accepted = submissions.last()
            assertEquals(2, submissions.size)
            assertEquals(working, accepted.working)
            val stored = storage.value.catalog.state
            assertEquals(custom, stored.resolve(custom.identity))
            val saved = stored.selectedPreset as DefaultPlayerPreset.Custom
            assertEquals((accepted.operation as Operation.SaveAsNew).id, saved.identity)
            assertEquals("After dark", saved.name)
            assertEquals(working, saved.configuration)
            assertEquals(1, closed)
        }
    }

    private fun mount(preset: DefaultPlayerPreset = custom) {
        factory = DefaultPlayerEditorSession.factory(DefaultPlayerEditorDraft.open(preset, custom.name, epoch)) { request ->
            submissions += request
            submit(request)
        }
        compose.runOnUiThread { session = ViewModelProvider(compose.activity, factory)[DefaultPlayerEditorSession::class.java] }
        compose.setContent { Content() }
    }

    private fun recreateEditor() {
        val owner = session
        compose.activityRule.scenario.recreate()
        compose.activityRule.scenario.onActivity { activity ->
            session = ViewModelProvider(activity, factory)[DefaultPlayerEditorSession::class.java]
            assertSame(owner, session)
            activity.setContent { Content() }
        }
    }

    private fun SemanticsNodeInteraction.textColor(): Color = textLayout().layoutInput.style.color

    private fun SemanticsNodeInteraction.textLayout(): TextLayoutResult {
        val layouts = mutableListOf<TextLayoutResult>()
        performSemanticsAction(SemanticsActions.GetTextLayoutResult) { assertTrue(it(layouts)) }
        return layouts.single()
    }

    private fun chooseArrangement(arrangement: DefaultPlayerEditorPreviewArrangement) {
        compose.onNodeWithTag("default_player_editor_preview_arrangement").performClick()
        compose.onNodeWithTag("default_player_editor_arrangement_${arrangement.name}").performClick()
    }

    private fun selectCategory(category: DefaultPlayerEditorCategory) {
        compose.onNodeWithTag("default_player_editor_category_${category.name}").performClick().assertIsSelected()
    }

    private fun appearanceGroup(group: String) = compose.onNodeWithTag("default_player_editor_appearance_group_$group")

    private fun openAppearanceGroup(group: String) {
        appearanceGroup(group).performScrollTo().performClick().assert(
            SemanticsMatcher.expectValue(
                SemanticsProperties.StateDescription, text(R.string.default_player_editor_group_expanded)
            )
        )
    }

    private fun appearanceChoice(field: String, option: Enum<*>) =
        compose.onNodeWithTag("default_player_appearance_${field}_${option.name}")

    private fun selectAppearance(field: String, option: Enum<*>) {
        appearanceChoice(field, option).performScrollTo().performClick().assertIsSelected()
    }

    private fun setAppearanceColorChannel(channel: String, value: Float) {
        compose.onNodeWithTag("default_player_appearance_background_color_$channel")
            .performScrollTo().performSemanticsAction(SemanticsActions.SetProgress) { assertTrue(it(value)) }
    }

    private fun previewBackgroundColor(arrangement: DefaultPlayerEditorPreviewArrangement): Int {
        val pixels = compose.onNodeWithTag("default_player_editor_preview_${arrangement.name}")
            .assertIsDisplayed().captureToImage().toPixelMap()
        // The player's content padding leaves this mid-height edge pixel clear of foreground controls.
        return pixels[1, pixels.height / 2].toArgb()
    }

    private fun resizeGrip() = compose.onNodeWithTag("default_player_editor_resize_preview")

    private fun resizeRange(): ProgressBarRangeInfo =
        resizeGrip().fetchSemanticsNode().config[SemanticsProperties.ProgressBarRangeInfo]

    private fun resizePreviewTo(scale: Float) {
        resizeGrip().performSemanticsAction(SemanticsActions.SetProgress) { assertTrue(it(scale)) }
    }

    private fun dragPreviewBy(distance: Dp) {
        val node = resizeGrip().assertIsDisplayed().fetchSemanticsNode()
        val start = node.boundsInRoot.center
        val delta = with(node.layoutInfo.density) { distance.toPx() }
        compose.onRoot().performTouchInput { swipe(start, start + Offset(0f, delta), durationMillis = 450) }
    }

    private fun previewHeight(): Float =
        compose.onNodeWithTag("default_player_editor_preview_canvas").fetchSemanticsNode().boundsInRoot.height

    private fun assertPreviewAspectRatio(arrangement: DefaultPlayerEditorPreviewArrangement) {
        val frame = compose.onNodeWithTag("default_player_editor_preview_${arrangement.name}")
            .assertIsDisplayed().fetchSemanticsNode().boundsInRoot
        assertEquals(previewHeight(), frame.height, 1f)
        assertEquals(frame.height * (arrangement.viewport.width / arrangement.viewport.height), frame.width, 1f)
    }

    private fun orderHint(section: DefaultPlayerSection) =
        compose.onNodeWithTag("default_player_editor_order_hint_${section.id}", useUnmergedTree = true)

    private fun moveUp(section: DefaultPlayerSection): SemanticsNodeInteraction =
        compose.onNodeWithTag("default_player_editor_move_up_${section.id}")

    private fun moveDown(section: DefaultPlayerSection): SemanticsNodeInteraction =
        compose.onNodeWithTag("default_player_editor_move_down_${section.id}")

    private fun handle(section: DefaultPlayerSection): SemanticsNodeInteraction =
        compose.onNodeWithTag("default_player_editor_drag_${section.id}", useUnmergedTree = true)

    private fun visibility(element: DefaultPlayerElement): SemanticsNodeInteraction =
        compose.onNodeWithTag("default_player_editor_visibility_${element.id}")

    private fun placement(region: DefaultPlayerRegion): SemanticsNodeInteraction =
        compose.onNodeWithTag("default_player_editor_placement_${region.id}")

    private fun currentOrder(): List<DefaultPlayerSection> =
        requireNotNull(session.draft).working.layout.sections.map { it.section }

    private fun assertOrder(expected: List<DefaultPlayerSection>) {
        compose.runOnIdle { assertEquals(expected, currentOrder()) }
        for (section in DefaultPlayerSection.entries) {
            compose.onAllNodes(hasTestTag("default_player_editor_section_${section.id}"), useUnmergedTree = true)
                .assertCountEquals(1)
        }
    }

    private fun dragToEdge(section: DefaultPlayerSection, downward: Boolean, expectedIndex: Int, cancelGesture: Boolean) {
        val handleNode = handle(section).performScrollTo().assertIsDisplayed().fetchSemanticsNode()
        val start = handleNode.boundsInRoot.center
        val pane = compose.onNodeWithTag("default_player_editor_controls").fetchSemanticsNode().boundsInRoot
        val overEdge = with(handleNode.layoutInfo.density) { 16.dp.toPx() }
        val end = Offset(start.x, if (downward) pane.bottom + overEdge else pane.top - overEdge)
        compose.mainClock.autoAdvance = false
        try {
            compose.onRoot().performTouchInput {
                down(start)
                moveTo(end)
            }
            try {
                compose.mainClock.advanceTimeUntil(timeoutMillis = 3_000) {
                    currentOrder().getOrNull(expectedIndex) == section
                }
            } finally {
                compose.onRoot().performTouchInput { if (cancelGesture) cancel() else up() }
            }
        } finally {
            compose.mainClock.autoAdvance = true
        }
    }

    private fun text(id: Int): String = compose.activity.getString(id)

    @Composable
    private fun Content() {
        CompositionLocalProvider(
            LocalDensity provides Density(.5f, fontScale.floatValue),
            LocalDirectSeekGestureEnvironment provides live,
            LocalDirectSeekPreview provides 90_000,
            LocalPlaybackPlayPauseIntent provides false
        ) {
            SazanamiTheme(darkTheme = darkTheme.value) {
                val foreground = MaterialTheme.colorScheme.onBackground
                SideEffect { themeForeground = foreground }
                Box(Modifier.requiredSize(viewport.value.width, viewport.value.height)
                    .consumeWindowInsets(WindowInsets.safeDrawing)) {
                    CompositionLocalProvider(LocalContentColor provides Color.Magenta) {
                        DefaultPlayerEditor(
                            session = session,
                            storage = storage.value,
                            onClose = { closed++ }
                        )
                    }
                }
            }
        }
    }
}
