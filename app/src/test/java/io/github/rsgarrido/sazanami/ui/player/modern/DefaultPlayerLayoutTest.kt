package io.github.rsgarrido.sazanami.ui.player.modern

import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import io.github.rsgarrido.sazanami.player.customization.DefaultPlayerLayoutRequest
import io.github.rsgarrido.sazanami.player.customization.DefaultPlayerSection
import io.github.rsgarrido.sazanami.player.customization.normalizeDefaultPlayerLayout
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class DefaultPlayerLayoutTest {
    @Test
    fun phonePortraitKeepsTheEstablishedVerticalArtworkBudgets() {
        val ordinary = resolveDefaultPlayerLayout(412.dp, 850.dp)
        assertEquals(DefaultPlayerArrangement.Vertical, ordinary.arrangement)
        assertDp(357.dp, ordinary.artworkSize)
        assertFalse(ordinary.scrollVertical)

        val taller = resolveDefaultPlayerLayout(412.dp, 915.dp)
        assertEquals(DefaultPlayerArrangement.Vertical, taller.arrangement)
        assertDp(380.dp, taller.artworkSize)

        val compactArtwork = resolveDefaultPlayerLayout(
            412.dp, 850.dp,
            appearance = appearance(artworkSize = ModernArtworkSize.COMPACT)
        )
        assertDp(289.dp, compactArtwork.artworkSize)
    }

    @Test
    fun portraitArtworkChoicesShareTheStableDetailsBudgetAndKeepVisibleSizeSteps() {
        val height = 790.dp
        val insets = DefaultPlayerInsets(top = 24.dp, bottom = 24.dp)
        for (showQuality in listOf(false, true)) {
            val layouts = ModernArtworkSize.entries.map { size ->
                resolveDefaultPlayerLayout(412.dp, height, insets,
                    appearance = appearance(artworkSize = size, showQuality = showQuality))
            }
            assertTrue(layouts.all { it.arrangement == DefaultPlayerArrangement.Vertical && !it.scrollVertical })
            val (compact, standard, large) = layouts
            assertTrue(compact.artworkSize < standard.artworkSize)
            assertTrue(large.artworkSize - standard.artworkSize >= 16.dp)
            assertEquals(standard.minimumDetailsHeight, large.minimumDetailsHeight)
            val usableHeight = height - insets.top - insets.bottom -
                large.topContentPadding - ModernPlayerDefaults.ContentVerticalPadding
            assertTrue(large.artworkSize + large.artworkDetailsGap + large.minimumDetailsHeight <= usableHeight)
        }
    }

    @Test
    fun largePortraitArtworkUsesOnlyThePaddingNeededToApproachItsWidthCap() {
        val insets = DefaultPlayerInsets(top = 24.dp, bottom = 24.dp)
        fun portrait(height: Dp, size: ModernArtworkSize) =
            resolveDefaultPlayerLayout(412.dp, height, insets, appearance = appearance(artworkSize = size))

        val compact = portrait(850.dp, ModernArtworkSize.COMPACT)
        val standard = portrait(850.dp, ModernArtworkSize.STANDARD)
        assertDp(160.dp + 185.dp * (0.78f / 1.18f), compact.artworkSize)
        assertDp(160.dp + 185.dp * (1f / 1.18f), standard.artworkSize)
        for (layout in listOf(compact, standard)) {
            assertDp(12.dp, layout.topContentPadding)
            assertDp(24.dp, layout.artworkDetailsGap)
        }

        val large = portrait(850.dp, ModernArtworkSize.LARGE)
        assertFalse(large.scrollVertical)
        assertDp(369.dp, large.artworkSize)
        assertDp(4.dp, large.topContentPadding)
        assertDp(8.dp, large.artworkDetailsGap)
        // Large extends into its own margins, so the start of the details keeps its full budget.
        assertDp(12.dp + 345.dp + 24.dp, large.topContentPadding + large.artworkSize + large.artworkDetailsGap)

        val almostFits = portrait(880.dp, ModernArtworkSize.LARGE)
        assertDp(380.dp, almostFits.artworkSize)
        assertDp(7.dp, almostFits.topContentPadding)
        assertDp(24.dp, almostFits.artworkDetailsGap)
        val previewSized = portrait(900.dp, ModernArtworkSize.LARGE)
        assertDp(380.dp, previewSized.artworkSize)
        assertDp(12.dp, previewSized.topContentPadding)
        assertDp(24.dp, previewSized.artworkDetailsGap)
    }

    @Test
    fun verticalMetadataKeepsArtworkSizingAndRebalancesTheTitleAndProgressGaps() {
        val insets = DefaultPlayerInsets(top = 24.dp, bottom = 24.dp)
        val expectedWidths = listOf(306.dp, 160.dp + 235.dp * (1f / 1.18f), 380.dp)
        ModernArtworkSize.entries.zip(expectedWidths).forEach { (size, width) ->
            val appearance = appearance(artworkSize = size)
            val before = resolveDefaultPlayerLayout(412.dp, 900.dp, insets, appearance = appearance)
            val after = resolveDefaultPlayerLayout(412.dp, 900.dp, insets, appearance = appearance,
                verticalPillHeight = 26.dp)
            assertDp(width, before.artworkSize)
            assertDp(before.artworkSize, after.artworkSize)
            assertDp(24.dp, before.artworkDetailsGap)
            assertDp(36.dp, after.artworkDetailsGap)
            assertDp(10.dp, after.utilityProgressGapReduction)
            assertFalse(after.scrollVertical)
        }
    }

    @Test
    fun verticalTraditionalReservesItsDensityTitleGapBeforeCappingArtwork() {
        val insets = DefaultPlayerInsets(top = 24.dp, bottom = 24.dp)
        val minimums = ModernLayoutDensity.entries.zip(listOf(24.dp, 32.dp, 40.dp))
        for ((density, minimum) in minimums) for (showPill in listOf(false, true)) {
            val (standard, large) = listOf(ModernArtworkSize.STANDARD, ModernArtworkSize.LARGE).map { size ->
                resolveDefaultPlayerLayout(412.dp, 790.dp, insets,
                    appearance = appearance(artworkSize = size, showQuality = showPill, density = density),
                    verticalPillHeight = 26.dp).also { layout ->
                    assertFalse(layout.scrollVertical)
                    assertTrue(layout.artworkDetailsGap >= minimum)
                    val usableHeight = 790.dp - insets.top - insets.bottom -
                        layout.topContentPadding - ModernPlayerDefaults.ContentVerticalPadding
                    assertTrue(layout.artworkSize + layout.minimumDetailsHeight <= usableHeight)
                }
            }
            assertTrue(large.artworkSize >= standard.artworkSize + 16.dp)
        }

        val tight = appearance(artworkSize = ModernArtworkSize.LARGE)
        val fitted = resolveDefaultPlayerLayout(412.dp, 790.dp, insets, appearance = tight, verticalPillHeight = 26.dp)
        assertDp(32.dp, fitted.artworkDetailsGap)
        assertDp(14.dp, fitted.utilityProgressGapReduction)
        assertDp(307.dp, fitted.artworkSize)
        val scrolling = resolveDefaultPlayerLayout(412.dp, 420.dp, insets, appearance = tight, verticalPillHeight = 26.dp)
        assertTrue(scrolling.scrollVertical)
        assertDp(32.dp, scrolling.artworkDetailsGap)
    }

    @Test
    fun largePortraitReclaimsOnlyTheGapBeforeTransportWhenWaveformIsLast() {
        val insets = DefaultPlayerInsets(top = 24.dp, bottom = 24.dp)
        val order = listOf(DefaultPlayerSection.ARTWORK, DefaultPlayerSection.METADATA, DefaultPlayerSection.UTILITY_ACTIONS,
            DefaultPlayerSection.PLAYBACK_CONTROLS, DefaultPlayerSection.PROGRESS)
        val request = DefaultPlayerLayoutRequest().let { request ->
            request.copy(sections = order.map { section -> request.sections.single { it.sectionId == section.id } })
        }
        val plan = normalizeDefaultPlayerLayout(request).configuration
        fun resolve(height: Dp, size: ModernArtworkSize) =
            resolveDefaultPlayerLayout(412.dp, height, insets,
                appearance = appearance(artworkSize = size, controlSize = ModernControlSize.LARGE,
                    waveformSize = ModernWaveformSize.TALL).let {
                    it.copy(layout = it.layout.copy(metadataAlignment = ModernMetadataAlignment.CENTER))
                },
                layoutConfiguration = plan, verticalPillHeight = 26.dp)

        val standard = resolve(848.dp, ModernArtworkSize.STANDARD)
        val large = resolve(848.dp, ModernArtworkSize.LARGE)
        assertDp(160.dp + 173.dp / 1.18f, standard.artworkSize)
        assertDp(351.dp, large.artworkSize)
        assertDp(0.dp, standard.utilityControlsGapReduction)
        assertDp(10.dp, large.utilityControlsGapReduction)
        val utilityControlsGap = playerSectionGapDp(DefaultPlayerSection.UTILITY_ACTIONS, DefaultPlayerSection.PLAYBACK_CONTROLS,
            large.arrangement, large.density, utilityControlsGapReduction = large.utilityControlsGapReduction)
        assertDp(8.dp, utilityControlsGap)
        assertDp(341.dp + 18.dp, large.artworkSize + utilityControlsGap)
        assertDp(32.dp, large.artworkDetailsGap)
        assertDp(0.dp, large.utilityProgressGapReduction)
        assertFalse(large.scrollVertical)
        assertDp(848.dp - insets.top - insets.bottom - large.topContentPadding - ModernPlayerDefaults.ContentVerticalPadding,
            large.artworkSize + large.minimumDetailsHeight)

        val scrolling = resolve(560.dp, ModernArtworkSize.LARGE)
        assertTrue(scrolling.scrollVertical)
        assertDp(112.dp, scrolling.artworkSize)
        assertDp(32.dp, scrolling.artworkDetailsGap)
        assertDp(0.dp, scrolling.utilityControlsGapReduction)
        val widthCapped = resolve(920.dp, ModernArtworkSize.LARGE)
        assertDp(380.dp, widthCapped.artworkSize)
        assertDp(0.dp, widthCapped.utilityControlsGapReduction)
    }

    @Test
    fun verticalPillOnlyMetadataBudgetsThePillOnceAndKeepsUtilityHeightIndependent() {
        val hidden = listOf("artwork", "title", "artist", "album", "elapsed_time", "total_time")
        val layout = normalizeDefaultPlayerLayout(DefaultPlayerLayoutRequest(hiddenElementIds = hidden)).configuration
        fun resolve(showPill: Boolean) = resolveDefaultPlayerLayout(260.dp, 500.dp, fontScale = 1.8f,
            appearance = appearance(showQuality = showPill), layoutConfiguration = layout, verticalPillHeight = 30.dp)
        val withPill = resolve(true)
        val withoutPill = resolve(false)
        assertDp(48.dp, requireNotNull(withPill.verticalUtilityHeight))
        assertEquals(withPill.verticalUtilityHeight, withoutPill.verticalUtilityHeight)
        assertDp(30.dp, withPill.minimumDetailsHeight - withoutPill.minimumDetailsHeight)
        assertDp(48.dp, verticalUtilityActionHeight(96.dp))
        assertDp(96.dp, verticalUtilityActionHeight(95.dp))
    }

    @Test
    fun immersiveOverFadeOnlyOverlapsVisibleTextWithTheVerticalUtilityRow() {
        val base = ModernPlayerAppearance.Default
        val appearance = base.copy(artwork = base.artwork.copy(
            presentation = ModernArtworkPresentation.IMMERSIVE,
            fit = ModernArtworkFit.CROP,
            immersiveTrackDetailsPlacement = ModernImmersiveTrackDetailsPlacement.OVER_FADE
        ))
        fun resolve(hidden: List<String>, showPill: Boolean = true) = resolveDefaultPlayerLayout(
            412.dp, 900.dp, appearance = appearance.copy(layout = appearance.layout.copy(showAudioQualityBadge = showPill)),
            layoutConfiguration = normalizeDefaultPlayerLayout(DefaultPlayerLayoutRequest(hiddenElementIds = hidden)).configuration,
            verticalPillHeight = 26.dp)
        assertTrue(resolve(emptyList()).immersiveTrackDetailsInset > 0.dp)
        val albumOnly = listOf("title", "artist")
        assertDp(13.dp, resolve(albumOnly).immersiveTrackDetailsInset)
        assertDp(resolve(albumOnly, showPill = false).immersiveTrackDetailsInset, resolve(albumOnly).immersiveTrackDetailsInset)
        val hiddenText = resolve(listOf("title", "artist", "album"))
        assertDp(0.dp, hiddenText.immersiveTrackDetailsInset)
        assertDp(48.dp, requireNotNull(hiddenText.verticalUtilityHeight))
    }

    @Test
    fun safeWidthAndLargeTextCanStillClampStandardAndLargeToTheSameSize() {
        fun sizes(width: Dp, height: Dp, insets: DefaultPlayerInsets, fontScale: Float) =
            listOf(ModernArtworkSize.STANDARD, ModernArtworkSize.LARGE).map { artworkSize ->
                resolveDefaultPlayerLayout(width, height, insets, fontScale, appearance(artworkSize = artworkSize))
            }

        val widthLimited = sizes(312.dp, 900.dp, DefaultPlayerInsets(left = 16.dp, right = 16.dp), 1f)
        assertTrue(widthLimited.all { it.artworkSize == 248.dp })
        val (standard, large) = sizes(412.dp, 740.dp, DefaultPlayerInsets(top = 12.dp, bottom = 8.dp), 2f)
        assertDp(standard.artworkSize, large.artworkSize)
        assertDp(standard.topContentPadding, large.topContentPadding)
        assertDp(standard.artworkDetailsGap, large.artworkDetailsGap)
        assertEquals(standard.scrollVertical, large.scrollVertical)
    }

    @Test
    fun wideWaveformSizesItsArtworkInsideTheUpperRowWithoutTakingProgressSpace() {
        val (standard, large) = listOf(ModernArtworkSize.STANDARD, ModernArtworkSize.LARGE).map { artworkSize ->
            resolveDefaultPlayerLayout(1280.dp, 447.dp, appearance = appearance(artworkSize = artworkSize),
                preferredLandscapeLayout = ModernLandscapeLayout.WIDE_WAVEFORM)
        }
        assertEquals(DefaultPlayerArrangement.WideWaveform, standard.arrangement)
        assertEquals(standard.arrangement, large.arrangement)
        assertTrue(large.artworkSize - standard.artworkSize >= 8.dp)
        assertDp(standard.progressRegionHeight, large.progressRegionHeight)
        assertTrue(large.artworkSize + large.regionGap + large.progressRegionHeight <= 423.dp)
    }

    @Test
    fun largeFontFittingPortraitLeavesRoomForReservedMetadataAndTransport() {
        val height = 740.dp
        val insets = DefaultPlayerInsets(top = 12.dp, bottom = 8.dp)
        val layout = resolveDefaultPlayerLayout(412.dp, height, insets, fontScale = 2f)

        assertEquals(DefaultPlayerArrangement.Vertical, layout.arrangement)
        assertFalse(layout.scrollVertical)
        assertTrue(layout.artworkSize >= 112.dp)
        val usableHeight = height - insets.top - insets.bottom - ModernPlayerDefaults.ContentVerticalPadding * 2
        val artworkGap = playerSectionGapDp(
            DefaultPlayerSection.ARTWORK, DefaultPlayerSection.METADATA,
            layout.arrangement, layout.density
        )
        assertTrue(layout.artworkSize + artworkGap + layout.minimumDetailsHeight <= usableHeight)
    }

    @Test
    fun balancedRequiresBothWidthAndHeightRatherThanTheNavigationBreakpoint() {
        // This window is narrower than the shell's rail threshold but can fit both player regions.
        assertEquals(DefaultPlayerArrangement.Balanced,
            resolveDefaultPlayerLayout(800.dp, 600.dp).arrangement)
        assertEquals(DefaultPlayerArrangement.Vertical,
            resolveDefaultPlayerLayout(740.dp, 600.dp).arrangement)
        // A wide portrait window can use a rail without needing side-by-side player content.
        assertEquals(DefaultPlayerArrangement.Vertical,
            resolveDefaultPlayerLayout(900.dp, 1400.dp).arrangement)
        val short = resolveDefaultPlayerLayout(1280.dp, 380.dp)
        assertEquals(DefaultPlayerArrangement.Vertical, short.arrangement)
        assertTrue(short.scrollVertical)
    }

    @Test
    fun insetsAreAppliedOnceToBalancedGeometry() {
        val insets = DefaultPlayerInsets(20.dp, 24.dp, 16.dp, 48.dp)
        val inset = resolveDefaultPlayerLayout(1300.dp, 820.dp, insets)
        val alreadyUsable = resolveDefaultPlayerLayout(1264.dp, 748.dp)

        assertEquals(DefaultPlayerArrangement.Balanced, inset.arrangement)
        assertEquals(alreadyUsable.arrangement, inset.arrangement)
        assertDp(alreadyUsable.artworkSize, inset.artworkSize)
        assertDp(alreadyUsable.detailsWidth, inset.detailsWidth)
        assertEquals(alreadyUsable.minimumDetailsHeight, inset.minimumDetailsHeight)
        assertDp(24.dp, inset.safePadding.calculateTopPadding())
        assertDp(48.dp, inset.safePadding.calculateBottomPadding())
    }

    @Test
    fun taskbarAndCaptionInsetsCanMakeAnOtherwiseWideWindowTooShort() {
        assertEquals(DefaultPlayerArrangement.Balanced,
            resolveDefaultPlayerLayout(1280.dp, 480.dp).arrangement)
        val inset = resolveDefaultPlayerLayout(
            1280.dp, 480.dp, DefaultPlayerInsets(top = 32.dp, bottom = 64.dp)
        )
        assertEquals(DefaultPlayerArrangement.Vertical, inset.arrangement)
        assertTrue(inset.scrollVertical)
    }

    @Test
    fun largerTextRequiresEnoughMetadataWidthAndHeight() {
        assertEquals(DefaultPlayerArrangement.Balanced,
            resolveDefaultPlayerLayout(900.dp, 600.dp).arrangement)
        val largeText = resolveDefaultPlayerLayout(900.dp, 600.dp, fontScale = 1.8f)
        assertEquals(DefaultPlayerArrangement.Vertical, largeText.arrangement)

        val roomy = resolveDefaultPlayerLayout(1600.dp, 1000.dp, fontScale = 1.8f)
        assertEquals(DefaultPlayerArrangement.Balanced, roomy.arrangement)
        assertTrue(roomy.detailsWidth >= 360.dp * 1.8f)
        assertTrue(roomy.minimumDetailsHeight >
            resolveDefaultPlayerLayout(1600.dp, 1000.dp).minimumDetailsHeight)
    }

    @Test
    fun tallWaveformLargeControlsAndRelaxedSpacingRequireMoreHeight() {
        val standard = resolveDefaultPlayerLayout(1280.dp, 440.dp)
        assertEquals(DefaultPlayerArrangement.Balanced, standard.arrangement)
        val demanding = resolveDefaultPlayerLayout(
            1280.dp, 440.dp,
            appearance = appearance(
                controlSize = ModernControlSize.LARGE,
                waveformSize = ModernWaveformSize.TALL,
                density = ModernLayoutDensity.RELAXED
            )
        )
        assertEquals(DefaultPlayerArrangement.Vertical, demanding.arrangement)
        assertTrue(demanding.minimumDetailsHeight > standard.minimumDetailsHeight)

        val withoutBadge = resolveDefaultPlayerLayout(
            1280.dp, 440.dp,
            appearance = appearance(
                controlSize = ModernControlSize.LARGE,
                waveformSize = ModernWaveformSize.TALL,
                density = ModernLayoutDensity.RELAXED,
                showQuality = false
            )
        )
        assertEquals(DefaultPlayerArrangement.Balanced, withoutBadge.arrangement)
    }

    @Test
    fun artworkPreferenceChangesSizeWithoutExceedingTheAllocatedRegions() {
        val sizes = ModernArtworkSize.entries.map { size ->
            val layout = resolveDefaultPlayerLayout(
                1280.dp, 800.dp,
                appearance = appearance(artworkSize = size)
            )
            assertEquals(DefaultPlayerArrangement.Balanced, layout.arrangement)
            assertTrue(layout.artworkSize <= 776.dp)
            assertTrue(layout.artworkSize + layout.regionGap + layout.detailsWidth <= 1248.dp)
            layout.artworkSize
        }
        assertTrue(sizes[0] < sizes[1])
        assertTrue(sizes[1] < sizes[2])

        val heightLimited = resolveDefaultPlayerLayout(
            1280.dp, 460.dp,
            appearance = appearance(artworkSize = ModernArtworkSize.LARGE)
        )
        assertEquals(DefaultPlayerArrangement.Balanced, heightLimited.arrangement)
        assertTrue(heightLimited.artworkSize <= 436.dp)
    }

    @Test
    fun controlTargetsAndGapsFitForEveryExistingControlSize() {
        ModernControlSize.entries.forEach { size ->
            val layout = resolveDefaultPlayerLayout(
                820.dp, 650.dp, appearance = appearance(controlSize = size)
            )
            assertEquals(DefaultPlayerArrangement.Balanced, layout.arrangement)
            val targetsAndGaps = (size.primarySizeDp + 4 * size.modeContainerSizeDp + 48).dp
            assertTrue(layout.detailsWidth >= targetsAndGaps)
            assertTrue(layout.artworkSize >= 240.dp)
            assertTrue(layout.artworkSize + layout.regionGap + layout.detailsWidth <= 788.dp)
        }
    }

    @Test
    fun densityChangesTheRegionGapWithoutDiscardingArtworkPreferences() {
        val layouts = ModernLayoutDensity.entries.map { density ->
            resolveDefaultPlayerLayout(
                1400.dp, 900.dp,
                appearance = appearance(artworkSize = ModernArtworkSize.LARGE, density = density)
            )
        }
        assertTrue(layouts.all { it.arrangement == DefaultPlayerArrangement.Balanced })
        assertTrue(layouts[0].regionGap < layouts[1].regionGap)
        assertTrue(layouts[1].regionGap < layouts[2].regionGap)
        assertDp(layouts[0].artworkSize, layouts[1].artworkSize)
        assertDp(layouts[1].artworkSize, layouts[2].artworkSize)
    }

    @Test
    fun nonGeometricAppearanceOptionsDoNotChangeLayoutSelectionOrBounds() {
        val baseline = resolveDefaultPlayerLayout(1280.dp, 800.dp)
        val visualVariant = ModernPlayerAppearance.Default.copy(
            background = ModernBackgroundAppearance(
                style = ModernBackgroundStyle.PURE_BLACK,
                blurStrength = ModernBlurStrength.HIGH,
                dimmingStrength = ModernDimmingStrength.HIGH
            ),
            artwork = ModernArtworkAppearance(
                shape = ModernArtworkShape.SQUARE,
                fit = ModernArtworkFit.SHOW_FULL,
                shadow = ModernArtworkShadow.STRONG
            ),
            controls = ModernControlAppearance(
                style = ModernControlStyle.OUTLINE,
                accent = ModernControlAccent.ALBUM_DERIVED
            ),
            seekbar = ModernSeekbarAppearance(
                waveformDensity = ModernWaveformDensity.DETAILED,
                colorMode = ModernSeekbarColorMode.APP_ACCENT
            ),
            layout = ModernLayoutAppearance(metadataAlignment = ModernMetadataAlignment.CENTER)
        )
        assertEquals(baseline, resolveDefaultPlayerLayout(1280.dp, 800.dp, appearance = visualVariant))
    }

    @Test
    fun balancedDefaultAndPortraitGeometryAreIndependentOfTheSavedWideChoice() {
        assertEquals(resolveDefaultPlayerLayout(1280.dp, 800.dp), resolveDefaultPlayerLayout(
            1280.dp, 800.dp, preferredLandscapeLayout = ModernLandscapeLayout.BALANCED))
        assertEquals(resolveDefaultPlayerLayout(412.dp, 850.dp), wide(412.dp, 850.dp))
        assertEquals(DefaultPlayerArrangement.Vertical, wide(900.dp, 1400.dp).arrangement)
    }

    @Test
    fun wideReservesProgressBeforeSizingTheUpperRegions() {
        val layout = wide(1280.dp, 720.dp)
        assertEquals(DefaultPlayerArrangement.WideWaveform, layout.arrangement)
        val upperHeight = 696.dp - layout.progressRegionHeight - layout.regionGap
        assertTrue(layout.artworkSize <= upperHeight)
        assertTrue(layout.minimumDetailsHeight <= upperHeight)
        assertTrue(layout.artworkSize + layout.regionGap + layout.detailsWidth <= 1248.dp)
        assertTrue(layout.artworkSize >= 240.dp)
    }

    @Test
    fun wideHeightBoundaryFallsBackToBalancedThenVerticalAndRestores() {
        val roomy = wide(1280.dp, 720.dp)
        val requiredHostHeight = maxOf(240.dp, roomy.minimumDetailsHeight) +
            roomy.progressRegionHeight + roomy.regionGap + 24.dp
        assertEquals(DefaultPlayerArrangement.WideWaveform, wide(1280.dp, requiredHostHeight).arrangement)
        assertEquals(DefaultPlayerArrangement.Balanced, wide(1280.dp, requiredHostHeight - 1.dp).arrangement)
        assertEquals(DefaultPlayerArrangement.Vertical, wide(1280.dp, 380.dp).arrangement)
        assertEquals(roomy, wide(1280.dp, 720.dp))
        repeat(4) {
            assertEquals(DefaultPlayerArrangement.Vertical, wide(740.dp, 600.dp).arrangement)
            assertEquals(DefaultPlayerArrangement.WideWaveform, wide(800.dp, 600.dp).arrangement)
        }
    }

    @Test
    fun wideAppliesRemainingInsetsOnceAndRejectsInsufficientUpperHeight() {
        val insets = DefaultPlayerInsets(20.dp, 24.dp, 16.dp, 48.dp)
        val inset = wide(1300.dp, 820.dp, insets = insets)
        val usable = wide(1264.dp, 748.dp)
        assertEquals(DefaultPlayerArrangement.WideWaveform, inset.arrangement)
        assertDp(usable.artworkSize, inset.artworkSize)
        assertDp(usable.detailsWidth, inset.detailsWidth)
        assertEquals(usable.progressRegionHeight, inset.progressRegionHeight)
        assertEquals(DefaultPlayerArrangement.Vertical,
            wide(1280.dp, 480.dp, insets = DefaultPlayerInsets(top = 32.dp, bottom = 64.dp)).arrangement)
    }

    @Test
    fun wideBudgetsEveryControlWaveformAndDensityWithoutShrinkingTargets() {
        for (controls in ModernControlSize.entries) for (waveform in ModernWaveformSize.entries)
            for (density in ModernLayoutDensity.entries) {
                val appearance = appearance(controlSize = controls, waveformSize = waveform,
                    artworkSize = ModernArtworkSize.LARGE, density = density)
                val layout = wide(1600.dp, 1000.dp, appearance = appearance, fontScale = 1.8f)
                assertEquals(DefaultPlayerArrangement.WideWaveform, layout.arrangement)
                assertTrue(layout.detailsWidth >= (controls.primarySizeDp + 4 * controls.modeContainerSizeDp + 48).dp)
                assertTrue(layout.progressRegionHeight >= waveform.trackHeightDp.dp + 20.dp * 1.8f)
                assertTrue(layout.artworkSize <= 472.dp)
                assertTrue(layout.artworkSize + layout.regionGap + layout.detailsWidth <= 1568.dp)
                val requiredHeight = maxOf(240.dp, layout.minimumDetailsHeight) +
                    layout.progressRegionHeight + layout.regionGap + 24.dp
                assertEquals(DefaultPlayerArrangement.WideWaveform,
                    wide(1600.dp, requiredHeight, appearance = appearance, fontScale = 1.8f).arrangement)
                assertTrue(wide(1600.dp, requiredHeight - 1.dp, appearance = appearance,
                    fontScale = 1.8f).arrangement != DefaultPlayerArrangement.WideWaveform)
            }
    }

    @Test
    fun wideSupportsEverySeekbarWithoutChangingItsAppearanceOrSampling() {
        for (style in ModernSeekbarStyle.entries) {
            val appearance = ModernPlayerAppearance.Default.copy(
                seekbar = ModernSeekbarAppearance(style = style, waveformSize = ModernWaveformSize.TALL))
            val layout = wide(1280.dp, 720.dp, appearance = appearance)
            assertEquals(DefaultPlayerArrangement.WideWaveform, layout.arrangement)
            assertDp((if (style.usesWaveformData) 64.dp else 48.dp) + 20.dp, layout.progressRegionHeight)
        }
    }

    private fun wide(width: Dp, height: Dp, insets: DefaultPlayerInsets = DefaultPlayerInsets(),
        fontScale: Float = 1f, appearance: ModernPlayerAppearance = ModernPlayerAppearance.Default) =
        resolveDefaultPlayerLayout(width, height, insets, fontScale, appearance,
            preferredLandscapeLayout = ModernLandscapeLayout.WIDE_WAVEFORM)

    private fun appearance(
        artworkSize: ModernArtworkSize = ModernArtworkSize.STANDARD,
        controlSize: ModernControlSize = ModernControlSize.STANDARD,
        waveformSize: ModernWaveformSize = ModernWaveformSize.STANDARD,
        density: ModernLayoutDensity = ModernLayoutDensity.BALANCED,
        showQuality: Boolean = true
    ) = ModernPlayerAppearance.Default.copy(
        artwork = ModernArtworkAppearance(size = artworkSize),
        controls = ModernControlAppearance(size = controlSize),
        seekbar = ModernSeekbarAppearance(waveformSize = waveformSize),
        layout = ModernLayoutAppearance(density = density, showAudioQualityBadge = showQuality)
    )

    private fun assertDp(expected: Dp, actual: Dp) =
        assertEquals(expected.value, actual.value, 0.01f)
}
