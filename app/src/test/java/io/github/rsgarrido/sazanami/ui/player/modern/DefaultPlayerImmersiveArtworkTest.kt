package io.github.rsgarrido.sazanami.ui.player.modern

import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.unit.dp
import io.github.rsgarrido.sazanami.player.customization.DefaultPlayerElement
import io.github.rsgarrido.sazanami.player.customization.DefaultPlayerLayoutRequest
import io.github.rsgarrido.sazanami.player.customization.DefaultPlayerSection
import io.github.rsgarrido.sazanami.player.customization.DefaultPlayerSectionRequest
import io.github.rsgarrido.sazanami.player.customization.normalizeDefaultPlayerLayout
import org.junit.Assert.*
import org.junit.Test

class DefaultPlayerImmersiveArtworkTest {
    private val factory = ModernPlayerAppearance.Default
    private val immersive = factory.copy(artwork = factory.artwork.copy(presentation = ModernArtworkPresentation.IMMERSIVE))

    @Test fun effectiveOrderAndHorizontalFallbackLeaveCanonicalIntentUntouched() {
        val canonical = normalizeDefaultPlayerLayout(DefaultPlayerLayoutRequest(sections = listOf(
            DefaultPlayerSectionRequest("progress"), DefaultPlayerSectionRequest("artwork", "artwork_trailing")
        ))).configuration
        val snapshot = DefaultPlayerConfigurationSnapshot(immersive, canonical)
        val order = canonical.sections.map { it.section }
        val vertical = DefaultPlayerRuntimePlan.from(snapshot, DefaultPlayerArrangement.Vertical)
        assertTrue(vertical.hasImmersiveArtwork)
        assertEquals(listOf(DefaultPlayerSection.ARTWORK) + order.filterNot { it == DefaultPlayerSection.ARTWORK },
            vertical.sections.map { it.section })
        for (arrangement in listOf(DefaultPlayerArrangement.Balanced, DefaultPlayerArrangement.WideWaveform)) {
            val fallback = DefaultPlayerRuntimePlan.from(snapshot, arrangement)
            val traditional = DefaultPlayerRuntimePlan.from(snapshot.copy(appearance = factory), arrangement)
            assertEquals(traditional, fallback)
            assertEquals(order, fallback.sections.map { it.section })
        }
        assertEquals(vertical, DefaultPlayerRuntimePlan.from(snapshot, DefaultPlayerArrangement.Vertical))
        assertEquals(order, snapshot.layout.sections.map { it.section })
        for (preset in ModernAppearancePreset.entries) {
            assertEquals(ModernArtworkPresentation.TRADITIONAL, preset.appearance().artwork.presentation)
        }
        assertEquals(357.dp, resolveDefaultPlayerLayout(412.dp, 850.dp).artworkSize)
    }

    @Test fun coverageUsesStableInsetsAndAllowsOverflowWithoutChangingHorizontalBreakpoints() {
        val insets = DefaultPlayerInsets(left = 12.dp, top = 24.dp, right = 8.dp, bottom = 24.dp)
        for ((coverage, percent) in ModernImmersiveArtworkCoverage.entries.zip(listOf(.40f, .48f, .56f))) {
            val appearance = immersive.copy(artwork = immersive.artwork.copy(immersiveCoverage = coverage))
            val layout = resolveDefaultPlayerLayout(412.dp, 1_020.dp, insets, appearance = appearance)
            assertEquals(392.dp, layout.artworkSize)
            assertEquals(972f * percent, requireNotNull(layout.immersiveArtworkHeight).value, .01f)
            assertFalse(layout.scrollVertical)
            assertEquals(24.dp, layout.immersiveStatusBarInset)
            assertEquals(layout, resolveDefaultPlayerLayout(412.dp, 1_020.dp, insets,
                appearance = appearance.copy(showStatusBar = false)))
            val tall = resolveDefaultPlayerLayout(720.dp, 1500.dp, insets, appearance = appearance)
            assertEquals(1000f * percent, requireNotNull(tall.immersiveArtworkHeight).value, .01f)
        }
        val extended = immersive.copy(
            artwork = immersive.artwork.copy(immersiveCoverage = ModernImmersiveArtworkCoverage.EXTENDED),
            metadata = ModernMetadataAppearance(size = ModernMetadataSize.LARGE, spacing = ModernMetadataSpacing.SPACIOUS),
            controls = immersive.controls.copy(size = ModernControlSize.LARGE, emphasis = ModernPlayPauseEmphasis.PROMINENT)
        )
        val short = resolveDefaultPlayerLayout(360.dp, 460.dp, insets, fontScale = 1.6f, appearance = extended)
        assertTrue(short.scrollVertical)
        assertEquals(112.dp, short.immersiveArtworkHeight)
        for (preferred in ModernLandscapeLayout.entries) {
            assertEquals(
                resolveDefaultPlayerLayout(1280.dp, 720.dp, appearance = factory, preferredLandscapeLayout = preferred),
                resolveDefaultPlayerLayout(1280.dp, 720.dp, appearance = immersive, preferredLandscapeLayout = preferred)
            )
        }
        val hidden = normalizeDefaultPlayerLayout(DefaultPlayerLayoutRequest(hiddenElementIds = listOf("artwork"))).configuration
        val hiddenLayout = resolveDefaultPlayerLayout(412.dp, 900.dp, insets, appearance = immersive,
            layoutConfiguration = hidden)
        assertEquals(0.dp, hiddenLayout.artworkSize)
        assertNull(hiddenLayout.immersiveArtworkHeight)
        assertEquals(0.dp, hiddenLayout.immersiveStatusBarInset)
    }

    @Test fun stationaryCompositionShrinksArtworkBeforeControlsAndHiddenMetadataReleasesSpace() {
        val insets = DefaultPlayerInsets(top = 24.dp, bottom = 24.dp)
        val roomy = immersive.copy(controls = immersive.controls.copy(
            size = ModernControlSize.LARGE, emphasis = ModernPlayPauseEmphasis.PROMINENT))
        val fitting = ModernImmersiveArtworkCoverage.entries.map { coverage ->
            resolveDefaultPlayerLayout(412.dp, 760.dp, insets,
                appearance = roomy.copy(artwork = roomy.artwork.copy(immersiveCoverage = coverage)))
        }
        assertTrue(fitting.none { it.scrollVertical })
        val heights = fitting.map { requireNotNull(it.immersiveArtworkHeight).value }
        assertEquals(heights[1], heights[2], .15f)
        assertTrue(heights.all { it > 112f && it + fitting[0].minimumDetailsHeight.value <= 724f })
        val extended = roomy.copy(artwork = roomy.artwork.copy(immersiveCoverage = ModernImmersiveArtworkCoverage.EXTENDED))
        val simpler = normalizeDefaultPlayerLayout(DefaultPlayerLayoutRequest(
            hiddenElementIds = listOf("artist", "album"))).configuration
        assertTrue(resolveDefaultPlayerLayout(412.dp, 760.dp, insets, appearance = extended,
            layoutConfiguration = simpler).immersiveArtworkHeight!! > fitting.last().immersiveArtworkHeight!!)
        val tablet = resolveDefaultPlayerLayout(800.dp, 1200.dp, insets, appearance = extended)
        assertEquals(560.dp, tablet.immersiveArtworkHeight)
        assertFalse(tablet.scrollVertical)
    }

    @Test fun overlapFollowsEffectiveVisibleOrderAndKeepsBelowArtworkWhenContainCannotSupportIt() {
        val appearance = immersive.copy(artwork = immersive.artwork.copy(
            immersiveTrackDetailsPlacement = ModernImmersiveTrackDetailsPlacement.OVER_FADE))
        val insets = DefaultPlayerInsets(top = 24.dp)
        fun layout(
            appearance: ModernPlayerAppearance = immersive,
            request: DefaultPlayerLayoutRequest = DefaultPlayerLayoutRequest(),
            aspect: Float? = null
        ) = resolveDefaultPlayerLayout(412.dp, 780.dp, insets, appearance = appearance,
            layoutConfiguration = normalizeDefaultPlayerLayout(request).configuration, fittedArtworkAspect = aspect)
        val below = layout()
        val over = layout(appearance)
        assertTrue(over.immersiveTrackDetailsInset >= 12.dp)
        assertTrue(over.immersiveArtworkHeight!! > below.immersiveArtworkHeight!!)
        assertFalse(over.scrollVertical)
        val reordered = DefaultPlayerLayoutRequest(sections = listOf(
            DefaultPlayerSectionRequest("artwork"), DefaultPlayerSectionRequest("progress"),
            DefaultPlayerSectionRequest("metadata")))
        assertEquals(0.dp, layout(appearance, reordered).immersiveTrackDetailsInset)
        assertEquals(0.dp, layout(appearance,
            DefaultPlayerLayoutRequest(hiddenElementIds = listOf("artwork"))).immersiveTrackDetailsInset)
        val hiddenText = DefaultPlayerLayoutRequest(hiddenElementIds = listOf("title", "artist", "album"))
        val pillOnlyAppearance = appearance.copy(layout = appearance.layout.copy(showAudioQualityBadge = true))
        val pillOnlyPlan = DefaultPlayerRuntimePlan.from(
            DefaultPlayerConfigurationSnapshot(pillOnlyAppearance, normalizeDefaultPlayerLayout(hiddenText).configuration),
            DefaultPlayerArrangement.Vertical
        )
        assertEquals(listOf(DefaultPlayerElement.AUDIO_QUALITY),
            pillOnlyPlan.visibleElements(DefaultPlayerSection.METADATA))
        assertEquals(0.dp, layout(pillOnlyAppearance, hiddenText).immersiveTrackDetailsInset)
        assertEquals(0.dp, layout(appearance.copy(layout = appearance.layout.copy(showAudioQualityBadge = false)),
            hiddenText).immersiveTrackDetailsInset)
        val contain = appearance.copy(artwork = appearance.artwork.copy(fit = ModernArtworkFit.SHOW_FULL))
        assertEquals(0.dp, layout(contain).immersiveTrackDetailsInset)
        assertTrue(layout(contain, aspect = 1f).immersiveTrackDetailsInset > 0.dp)
        assertTrue(layout(contain, aspect = 1.3f).immersiveTrackDetailsInset > 0.dp)
        assertEquals(0.dp, layout(contain, aspect = 5f).immersiveTrackDetailsInset)
        for (preferred in ModernLandscapeLayout.entries) {
            assertEquals(0.dp, resolveDefaultPlayerLayout(1280.dp, 800.dp, insets, appearance = contain,
                preferredLandscapeLayout = preferred, fittedArtworkAspect = 1f).immersiveTrackDetailsInset)
        }
    }

    @Test fun shorterFadeLimitsOverlapAndOnlyResolvedOverlapInvalidatesGeometry() {
        val short = immersive.artwork.copy(immersiveFade = ModernImmersiveArtworkFade.SHORT,
            immersiveTrackDetailsPlacement = ModernImmersiveTrackDetailsPlacement.OVER_FADE)
        val longer = short.copy(immersiveFade = ModernImmersiveArtworkFade.LONG)
        val free = DefaultPlayerInsets(top = 24.dp)
        fun config(artwork: ModernArtworkAppearance): LiveDefaultPlayerConfiguration {
            val appearance = immersive.copy(artwork = artwork)
            return LiveDefaultPlayerConfiguration(DefaultPlayerConfigurationSnapshot.fromLegacy(appearance),
                resolveDefaultPlayerLayout(412.dp, 820.dp, free, appearance = appearance), carousel = null)
        }
        val shortLayout = config(short)
        val longLayout = config(longer)
        assertTrue(shortLayout.layout.immersiveTrackDetailsInset < longLayout.layout.immersiveTrackDetailsInset)
        assertNotEquals(shortLayout.layoutBoundary, longLayout.layoutBoundary)
    }

    @Test fun overlapMaskEasesIntoTextProtectionWithoutAnOpacityShoulder() {
        for (textStart in listOf(.45f, .63f, .86f)) {
            val step = .002f
            for (strength in listOf(0f, .5f, 1f)) {
                fun alpha(position: Float) = immersiveTextMaskAlpha(position, textStart, strength)
                assertEquals(1f, alpha(0f), .001f)
                assertEquals(1f - strength, alpha(1f), .001f)
                assertEquals(1f - strength + strength * (1f - textStart) * .23f, alpha(textStart), .001f)
                val before = (alpha(textStart) - alpha(textStart - step)) / step
                val after = (alpha(textStart + step) - alpha(textStart)) / step
                assertEquals("Slope where text begins at $textStart", before, after, .025f)
                assertTrue((0..100).map { alpha(it / 100f) }.zipWithNext().all { (a, b) -> a >= b })
            }
        }
    }

    @Test fun coverageChangesMeasurementBoundaryWhileFadeLeavesPublishedGeometryValid() {
        fun config(appearance: ModernPlayerAppearance) = LiveDefaultPlayerConfiguration(
            DefaultPlayerConfigurationSnapshot.fromLegacy(appearance),
            resolveDefaultPlayerLayout(412.dp, 900.dp, appearance = appearance),
            carousel = null
        )
        val base = config(immersive)
        val tall = config(immersive.copy(artwork = immersive.artwork.copy(
            immersiveCoverage = ModernImmersiveArtworkCoverage.EXTENDED)))
        val longerFade = config(immersive.copy(artwork = immersive.artwork.copy(
            immersiveFade = ModernImmersiveArtworkFade.LONG)))
        assertNotEquals(config(factory).layoutBoundary, base.layoutBoundary)
        assertNotEquals(tall.layoutBoundary, base.layoutBoundary)
        assertEquals(longerFade.layoutBoundary, base.layoutBoundary)
        assertNotEquals(longerFade.applied, base.applied)
        assertEquals(10f, modernImmersiveArtworkCornerRadiusDp(0f), .01f)
        assertEquals(5f, modernImmersiveArtworkCornerRadiusDp(.5f), .01f)
        assertEquals(0f, modernImmersiveArtworkCornerRadiusDp(1f), .01f)
    }

    @Test fun cropAndContainedBoundsRetainAspectRatioForNonSquareArtwork() {
        val frame = Size(300f, 200f)
        assertEquals(Rect(0f, 25f, 300f, 175f),
            immersiveArtworkImageBounds(Size(200f, 100f), frame, ModernArtworkFit.SHOW_FULL))
        assertEquals(Rect(-50f, 0f, 350f, 200f),
            immersiveArtworkImageBounds(Size(200f, 100f), frame, ModernArtworkFit.CROP))
        assertEquals(Rect(-50f, 0f, 350f, 200f),
            immersiveArtworkImageBounds(Size(200f, 100f), frame, ModernArtworkFit.SHOW_FULL, 0f))
        assertEquals(Rect(-25f, 12.5f, 325f, 187.5f),
            immersiveArtworkImageBounds(Size(200f, 100f), frame, ModernArtworkFit.SHOW_FULL, .5f))
        assertEquals(Rect(100f, 0f, 200f, 200f),
            immersiveArtworkImageBounds(Size(100f, 200f), frame, ModernArtworkFit.SHOW_FULL))
        assertEquals(Rect(0f, 0f, 300f, 200f),
            immersiveArtworkImageBounds(Size.Unspecified, frame, ModernArtworkFit.SHOW_FULL))
    }
}
