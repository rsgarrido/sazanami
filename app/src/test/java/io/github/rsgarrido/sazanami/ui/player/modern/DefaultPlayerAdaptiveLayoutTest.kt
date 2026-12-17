package io.github.rsgarrido.sazanami.ui.player.modern

import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import io.github.rsgarrido.sazanami.player.customization.*
import io.github.rsgarrido.sazanami.player.customization.DefaultPlayerElement.*
import org.junit.Assert.*
import org.junit.Test

class DefaultPlayerAdaptiveLayoutTest {
    @Test fun prominentVerticalArtworkUsesTheBudgetForTheResolvedControlRow() {
        val base = ModernPlayerAppearance.Default
        val appearance = base.copy(
            artwork = base.artwork.copy(size = ModernArtworkSize.LARGE),
            metadata = ModernMetadataAppearance(size = ModernMetadataSize.COMPACT, spacing = ModernMetadataSpacing.COMPACT),
            seekbar = base.seekbar.copy(waveformSize = ModernWaveformSize.TALL),
            controls = base.controls.copy(emphasis = ModernPlayPauseEmphasis.PROMINENT)
        )
        val insets = DefaultPlayerInsets(top = 24.dp)
        for (height in listOf(720.dp, 760.dp)) for (size in ModernControlSize.entries) {
            val customized = appearance.copy(controls = appearance.controls.copy(size = size))
            val layout = resolveDefaultPlayerLayout(320.dp, height, insets, appearance = customized)
            assertEquals(DefaultPlayerArrangement.Vertical, layout.arrangement)
            assertFalse(layout.scrollVertical)
            // Use the same resolved padding as the foreground, including Large's top-padding allowance.
            val padding = layout.foregroundPadding
            val usableHeight = height - padding.calculateTopPadding() - padding.calculateBottomPadding()
            assertDp(minOf(288.dp, usableHeight - layout.minimumDetailsHeight), layout.artworkSize)
            if (height == 720.dp) assertTrue(layout.artworkSize < 288.dp)
        }
        val large = appearance.copy(controls = appearance.controls.copy(size = ModernControlSize.LARGE))
        assertEquals(288.dp, resolveDefaultPlayerLayout(320.dp, 760.dp, insets, appearance = large).artworkSize)
        val short = resolveDefaultPlayerLayout(320.dp, 430.dp, insets, appearance = large)
        assertTrue(short.scrollVertical)
        assertEquals(112.dp, short.artworkSize)
        assertEquals(357.dp, resolveDefaultPlayerLayout(412.dp, 850.dp).artworkSize)
    }

    @Test fun explicitLegacyAndTrailingLayoutsRetainGeometryAcrossBoundaryInputs() {
        val viewports = listOf(412 to 850, 740 to 600, 791 to 600, 792 to 600,
            800 to 600, 1280 to 432, 1280 to 433, 1280 to 446, 1280 to 447, 1280 to 720)
        for (density in ModernLayoutDensity.entries) for (size in ModernArtworkSize.entries)
            for (scale in listOf(1f, 1.8f)) for (preference in ModernLandscapeLayout.entries) {
                val appearance = ModernPlayerAppearance.Default.copy(artwork = ModernArtworkAppearance(size = size),
                    layout = ModernLayoutAppearance(density = density))
                for ((width, height) in viewports) for (insets in listOf(DefaultPlayerInsets(),
                    DefaultPlayerInsets(20.dp, 24.dp, 16.dp, 48.dp))) {
                    val legacy = resolveDefaultPlayerLayout(width.dp, height.dp, insets, scale, appearance,
                        preferredLandscapeLayout = preference)
                    for (side in listOf(DefaultPlayerRegion.ARTWORK_LEADING, DefaultPlayerRegion.ARTWORK_TRAILING)) {
                        val snapshot = configuration(appearance = appearance, side = side)
                        assertEquals(legacy, resolveDefaultPlayerLayout(width.dp, height.dp, insets, scale,
                            appearance, preferredLandscapeLayout = preference, layoutConfiguration = snapshot.layout))
                    }
                }
            }
        // Frozen pre-5D values; comparing two new call paths alone would not establish compatibility.
        assertEquals(357.dp, resolveDefaultPlayerLayout(412.dp, 850.dp).artworkSize)
        assertEquals(409.dp, resolveDefaultPlayerLayout(1280.dp, 800.dp).minimumDetailsHeight)
        val compact = ModernPlayerAppearance.Default.copy(layout = ModernLayoutAppearance(density = ModernLayoutDensity.COMPACT))
        assertEquals(403.dp, resolveDefaultPlayerLayout(1280.dp, 800.dp, appearance = compact).minimumDetailsHeight)
        assertEquals(DefaultPlayerArrangement.Vertical, resolveDefaultPlayerLayout(791.dp, 600.dp).arrangement)
        assertEquals(DefaultPlayerArrangement.Balanced, resolveDefaultPlayerLayout(792.dp, 600.dp).arrangement)
        assertEquals(DefaultPlayerArrangement.WideWaveform, resolveDefaultPlayerLayout(1280.dp, 447.dp,
            preferredLandscapeLayout = ModernLandscapeLayout.WIDE_WAVEFORM).arrangement)
        assertEquals(DefaultPlayerArrangement.Balanced, resolveDefaultPlayerLayout(1280.dp, 446.dp,
            preferredLandscapeLayout = ModernLandscapeLayout.WIDE_WAVEFORM).arrangement)
    }

    @Test fun metadataBudgetsFollowVisibleLinesGapsAndTheLoadingBadgeReservation() {
        val cases = listOf(
            Triple(emptyList(), true, 155),
            Triple(listOf(TITLE), true, 85),
            Triple(listOf(ARTIST), true, 125),
            Triple(listOf(ALBUM), true, 132),
            Triple(listOf(ARTIST, ALBUM), false, 64),
            Triple(listOf(TITLE, ALBUM), false, 24),
            Triple(listOf(TITLE, ARTIST), false, 20),
            Triple(listOf(TITLE, ARTIST), true, 58),
            Triple(listOf(TITLE, ARTIST, ALBUM), true, 26),
            Triple(listOf(TITLE, ARTIST, ALBUM), false, 0))
        for ((hidden, badge, height) in cases) {
            val snapshot = configuration(hidden = hidden, badge = badge)
            val plan = DefaultPlayerRuntimePlan.from(snapshot, DefaultPlayerArrangement.Balanced)
            assertEquals(height.dp, defaultPlayerMetadataBudget(plan, 1f))
        }
        val badgeOnly = DefaultPlayerRuntimePlan.from(configuration(hidden = listOf(TITLE, ARTIST, ALBUM)),
            DefaultPlayerArrangement.WideWaveform)
        assertDp(42.dp, defaultPlayerMetadataBudget(badgeOnly, 2f))
        assertFalse(badgeOnly.hasMetadataDestination)
        assertTrue(badgeOnly.hasMetadata)
    }

    @Test fun timingRowsHaveOneAllowanceOrNoneAndNeverLoseTheInputHeight() {
        for (style in ModernSeekbarStyle.entries) {
            val appearance = ModernPlayerAppearance.Default.copy(seekbar = ModernSeekbarAppearance(style = style,
                waveformSize = ModernWaveformSize.TALL))
            fun layout(hidden: List<DefaultPlayerElement>) = resolve(configuration(hidden = listOf(ARTWORK) + hidden,
                appearance = appearance), width = 1600.dp, height = 800.dp, fontScale = 1.8f)
            val both = layout(emptyList())
            assertEquals(DefaultPlayerArrangement.WideWaveform, both.arrangement)
            assertEquals(both, layout(listOf(ELAPSED_TIME)))
            assertEquals(both, layout(listOf(TOTAL_TIME)))
            val neither = layout(listOf(ELAPSED_TIME, TOTAL_TIME))
            assertDp(both.progressRegionHeight - 36.dp, neither.progressRegionHeight)
            assertTrue(neither.progressRegionHeight >= 48.dp)
            assertEquals(0.dp, neither.artworkSize)
        }
    }

    @Test fun typographyBudgetsVisibleTextAndSelectsScrollForAppearanceOnlyOverflow() {
        val base = ModernPlayerAppearance.Default
        val metadata = ModernMetadataAppearance(size = ModernMetadataSize.LARGE, spacing = ModernMetadataSpacing.SPACIOUS)
        val large = base.copy(metadata = metadata)
        val plan = DefaultPlayerRuntimePlan.from(configuration(hidden = listOf(ARTIST), appearance = large),
            DefaultPlayerArrangement.Vertical)
        assertDp(84.dp * 1.2f * 2f + 6.dp + 54.dp, defaultPlayerMetadataBudget(plan, 2f, metadata))
        val badgeOnly = DefaultPlayerRuntimePlan.from(configuration(hidden = listOf(TITLE, ARTIST, ALBUM), appearance = large),
            DefaultPlayerArrangement.Vertical)
        assertDp(42.dp, defaultPlayerMetadataBudget(badgeOnly, 2f, metadata))

        val standard = resolve(configuration(appearance = base), width = 412.dp, height = 740.dp, fontScale = 2f)
        val expanded = configuration(appearance = large)
        val short = resolve(expanded, width = 412.dp, height = 740.dp, fontScale = 2f)
        assertFalse(standard.scrollVertical)
        assertTrue(short.scrollVertical)
        val runtime = LiveDefaultPlayerConfiguration(expanded, short, null)
        assertFalse(runtime.plan.isCustomFlow(large))
        assertTrue(runtime.usesVerticalScroll)
        assertFalse(resolve(expanded, width = 412.dp, height = 930.dp).scrollVertical)

        val wide = resolve(expanded, width = 1280.dp, height = 720.dp, preference = ModernLandscapeLayout.WIDE_WAVEFORM)
        val balanced = resolve(expanded, width = 1280.dp, height = 720.dp, preference = ModernLandscapeLayout.BALANCED)
        assertEquals(DefaultPlayerArrangement.WideWaveform, wide.arrangement)
        assertEquals(DefaultPlayerArrangement.Balanced, balanced.arrangement)
        assertEquals(resolve(configuration(appearance = base), width = 1280.dp, height = 720.dp).progressRegionHeight,
            wide.progressRegionHeight)
    }

    @Test fun artworkFreeLayoutsReclaimWidthWithoutRequiringAnArtworkMinimum() {
        val appearance = ModernPlayerAppearance.Default.copy(artwork = ModernArtworkAppearance(size = ModernArtworkSize.COMPACT))
        val snapshot = configuration(hidden = listOf(ARTWORK), appearance = appearance)
        val without = resolve(snapshot, width = 800.dp, height = 600.dp, fontScale = 1.5f,
            preference = ModernLandscapeLayout.BALANCED, artCap = 80.dp)
        assertEquals(DefaultPlayerArrangement.Balanced, without.arrangement)
        assertEquals(0.dp, without.artworkSize)
        assertEquals(768.dp, without.detailsWidth)
        assertEquals(DefaultPlayerArrangement.Vertical, resolve(configuration(appearance = appearance),
            width = 800.dp, height = 600.dp, fontScale = 1.5f, preference = ModernLandscapeLayout.BALANCED).arrangement)
        val wide = resolve(snapshot, width = 1600.dp, height = 800.dp)
        assertEquals(520.dp, wide.detailsWidth)
        assertEquals(DefaultPlayerArrangement.WideWaveform, wide.arrangement)
        assertTrue(wide.progressRegionHeight > 0.dp)
    }

    @Test fun reducedInventoryHasSafeWideBalancedVerticalBoundariesAndDoesNotRewriteIntent() {
        val snapshot = configuration(hidden = DefaultPlayerElement.entries, badge = false)
        val intent = snapshot.layout.toRequest()
        val roomy = resolve(snapshot)
        val boundary = roomy.minimumDetailsHeight + roomy.progressRegionHeight + roomy.regionGap + 24.dp
        assertEquals(DefaultPlayerArrangement.WideWaveform, resolve(snapshot, height = boundary).arrangement)
        assertEquals(DefaultPlayerArrangement.Balanced, resolve(snapshot, height = boundary - 1.dp).arrangement)
        val short = resolve(snapshot, width = 740.dp, height = 180.dp, fontScale = 2f)
        assertEquals(DefaultPlayerArrangement.Vertical, short.arrangement)
        assertTrue(short.scrollVertical)
        assertEquals(0.dp, short.artworkSize)
        assertEquals(DefaultPlayerArrangement.Vertical, resolve(snapshot, width = 800.dp,
            height = 600.dp, fontScale = 3f).arrangement)
        assertEquals(roomy, resolve(snapshot))
        assertEquals(intent, snapshot.layout.toRequest())
    }

    @Test fun reorderedNeighborsContributeToBudgetsAndProgressReturnsToItsCanonicalPosition() {
        val order = listOf(DefaultPlayerSection.PROGRESS, DefaultPlayerSection.PLAYBACK_CONTROLS,
            DefaultPlayerSection.METADATA, DefaultPlayerSection.UTILITY_ACTIONS, DefaultPlayerSection.ARTWORK)
        val snapshot = configuration(hidden = listOf(ARTWORK), order = order)
        val wide = resolve(snapshot)
        val plan = DefaultPlayerRuntimePlan.from(snapshot, wide.arrangement)
        assertEquals(listOf(DefaultPlayerSection.PROGRESS), plan.sectionsIn(DefaultPlayerRegion.LOWER_PROGRESS))
        val balanced = resolve(snapshot, preference = ModernLandscapeLayout.BALANCED)
        // No footer when controls are not last; newly adjacent controls/metadata get the standard gap.
        assertEquals(155.dp + 48.dp + 68.dp + 82.dp + 18.dp + 18.dp, balanced.minimumDetailsHeight)
        val vertical = resolve(snapshot, width = 412.dp, height = 600.dp)
        assertEquals(order.filter { it != DefaultPlayerSection.ARTWORK },
            DefaultPlayerRuntimePlan.from(snapshot, vertical.arrangement).sectionsIn(DefaultPlayerRegion.CONTENT))
    }

    @Test fun visibleArtworkSideAndCustomInsetsDoNotChangeBudgetsOrApplySafeAreasTwice() {
        val leading = configuration(hidden = listOf(TITLE))
        val trailing = configuration(hidden = listOf(TITLE), side = DefaultPlayerRegion.ARTWORK_TRAILING)
        assertEquals(resolve(leading), resolve(trailing))
        for ((width, height) in listOf(1300.dp to 820.dp, 450.dp to 650.dp)) {
            val withInsets = resolve(leading, width, height, insets = DefaultPlayerInsets(20.dp, 24.dp, 16.dp, 48.dp))
            val without = resolve(leading, width - 36.dp, height - 72.dp)
            assertEquals(without.arrangement, withInsets.arrangement)
            assertEquals(without.artworkSize, withInsets.artworkSize)
            assertEquals(without.detailsWidth, withInsets.detailsWidth)
            assertEquals(without.progressRegionHeight, withInsets.progressRegionHeight)
        }
    }

    @Test fun hiddenForegroundDoesNotBecomeAClampedOnePixelExpandedPreload() {
        val appearance = ModernPlayerAppearance.Default
        val hidden = resolve(configuration(hidden = listOf(ARTWORK)))
        val policy = modernArtworkPreloadPolicy(2560, 1440, 2f, appearance, hidden)
        assertNull(policy.targetSizePx)
        assertFalse(policy.exactSize)
        assertTrue(modernArtworkPreloadPolicy(2560, 1440, 2f, appearance, resolve(configuration())).targetSizePx!! > 1)
    }

    private fun resolve(snapshot: DefaultPlayerConfigurationSnapshot, width: Dp = 1280.dp, height: Dp = 720.dp,
        fontScale: Float = 1f, preference: ModernLandscapeLayout = ModernLandscapeLayout.WIDE_WAVEFORM,
        artCap: Dp = ModernPlayerDefaults.MaximumArtworkSize, insets: DefaultPlayerInsets = DefaultPlayerInsets()) =
        resolveDefaultPlayerLayout(width, height, insets, fontScale, snapshot.appearance, artCap,
            preference, snapshot.layout)

    private fun configuration(hidden: List<DefaultPlayerElement> = emptyList(), badge: Boolean = true,
        side: DefaultPlayerRegion = DefaultPlayerRegion.ARTWORK_LEADING,
        appearance: ModernPlayerAppearance = ModernPlayerAppearance.Default,
        order: List<DefaultPlayerSection> = DefaultPlayerSection.entries) = DefaultPlayerConfigurationSnapshot(
        appearance.copy(layout = appearance.layout.copy(showAudioQualityBadge = badge)),
        normalizeDefaultPlayerLayout(DefaultPlayerLayoutRequest(
            sections = order.map { DefaultPlayerSectionRequest(it.id,
                if (it == DefaultPlayerSection.ARTWORK) side.id else DefaultPlayerRegion.CONTENT.id) },
            hiddenElementIds = hidden.map { it.id })).configuration)

    private fun assertDp(expected: Dp, actual: Dp) = assertEquals(expected.value, actual.value, 0.01f)
}
