package io.github.rsgarrido.sazanami.ui.player.modern

import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.displayCutout
import androidx.compose.foundation.layout.systemBarsIgnoringVisibility
import androidx.compose.foundation.layout.union
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import io.github.rsgarrido.sazanami.player.customization.DefaultPlayerElement
import io.github.rsgarrido.sazanami.player.customization.DefaultPlayerLayoutConfiguration
import io.github.rsgarrido.sazanami.player.customization.DefaultPlayerRegion
import io.github.rsgarrido.sazanami.player.customization.DefaultPlayerSection

enum class DefaultPlayerArrangement { Vertical, Balanced, WideWaveform }

/** Resolved full-player geometry, also used as the host's measurement boundary. No UI state. */
@Immutable
data class DefaultPlayerLayout(
    val arrangement: DefaultPlayerArrangement,
    /** Zero only for an intentionally artwork-free, opt-in layout; not an image request size. */
    val artworkSize: Dp,
    val detailsWidth: Dp,
    val regionGap: Dp,
    val safePadding: PaddingValues,
    val minimumDetailsHeight: Dp,
    val density: ModernLayoutDensity,
    val scrollVertical: Boolean,
    /** Reserved only by Wide Waveform, including the Slider input area and visible timestamps. */
    val progressRegionHeight: Dp = 0.dp,
    /** The resolved rectangular foreground uses [artworkSize] for its width. */
    val immersiveArtworkHeight: Dp? = null,
    /** The distance from the artwork's lower edge to the start of Track details. */
    val immersiveTrackDetailsInset: Dp = 0.dp,
    val topContentPadding: Dp = ModernPlayerDefaults.ContentVerticalPadding,
    val artworkDetailsGap: Dp = DefaultVerticalArtworkDetailsGap,
    val verticalUtilityHeight: Dp? = null,
    val utilityProgressGapReduction: Dp = 0.dp,
    val utilityControlsGapReduction: Dp = 0.dp
) {
    internal val immersiveStatusBarInset: Dp
        get() = if (immersiveArtworkHeight != null) safePadding.calculateTopPadding() else 0.dp

    internal val immersiveArtworkViewportPadding: PaddingValues get() = PaddingValues.Absolute(
        left = safePadding.calculateLeftPadding(LayoutDirection.Ltr),
        right = safePadding.calculateRightPadding(LayoutDirection.Ltr),
        bottom = safePadding.calculateBottomPadding() + ModernPlayerDefaults.ContentVerticalPadding
    )

    internal val foregroundPadding: PaddingValues get() = PaddingValues.Absolute(
        safePadding.calculateLeftPadding(LayoutDirection.Ltr) + ModernPlayerDefaults.ContentHorizontalPadding,
        safePadding.calculateTopPadding() + if (immersiveArtworkHeight == null) {
            topContentPadding
        } else 0.dp,
        safePadding.calculateRightPadding(LayoutDirection.Ltr) + ModernPlayerDefaults.ContentHorizontalPadding,
        safePadding.calculateBottomPadding() + ModernPlayerDefaults.ContentVerticalPadding
    )
}

internal data class DefaultPlayerInsets(
    val left: Dp = 0.dp,
    val top: Dp = 0.dp,
    val right: Dp = 0.dp,
    val bottom: Dp = 0.dp
)

private val MinimumVerticalArtwork = 112.dp
private val SharedVerticalArtworkHeight = 160.dp
private val MinimumHorizontalArtwork = 240.dp
internal val DefaultVerticalArtworkDetailsGap = 24.dp
private val LargeArtworkTopPaddingAllowance = 8.dp
private val LargeArtworkDetailsGapAllowance = 16.dp
private val VerticalArtworkTitleExtra = 12.dp
private val MinimumRemainingProgressGap = 4.dp
private val MinimumUtilityControlsGap = 8.dp

private fun artworkHeightForPreference(availableHeight: Dp, sharedHeight: Dp, size: ModernArtworkSize): Dp {
    // Keep the base usable in a tight window. Apply the preset's scale to the extra height
    // so Standard and Large do not both consume the entire flexible artwork budget.
    val extraHeight = (availableHeight - sharedHeight).coerceAtLeast(0.dp)
    return availableHeight - extraHeight * (1f - size.maximumScale / ModernArtworkSize.LARGE.maximumScale)
}

/** Preserve the established portrait budget, including its pre-inset height calculation. */
internal fun verticalDefaultArtworkSize(
    width: Dp,
    height: Dp,
    appearance: ModernPlayerAppearance,
    albumArtSize: Dp = ModernPlayerDefaults.MaximumArtworkSize
): Dp = minOf(
    albumArtSize * appearance.artwork.size.maximumScale,
    (width - 32.dp).coerceAtLeast(1.dp),
    height * appearance.artwork.size.maximumHeightFraction,
    artworkHeightForPreference(
        (height - verticalDefaultReservedHeight(appearance)).coerceAtLeast(MinimumVerticalArtwork),
        SharedVerticalArtworkHeight,
        appearance.artwork.size
    )
)

private fun verticalDefaultReservedHeight(appearance: ModernPlayerAppearance): Dp =
    210.dp + appearance.controls.preferredPrimarySizeDp.dp +
        (if (appearance.seekbar.style.usesWaveformData) {
            (appearance.seekbar.waveformSize.trackHeightDp + 36).dp
        } else 64.dp) + (20f * (appearance.seekbar.timingSize.scale - 1f)).dp +
        appearance.layout.density.minimumFlexibleGapDp.dp +
        (if (appearance.layout.showAudioQualityBadge) 36.dp else 0.dp)

/**
 * [layoutConfiguration] is already normalized intent, opt-in for isolated adapters until live
 * application is integrated. Resolve geometry first, then derive the runtime plan for its selected
 * arrangement from the SAME snapshot. [verticalPillHeight] supplies the measured metadata pill
 * reservation for the split-action layout in the live player and editor.
 */
internal fun resolveDefaultPlayerLayout(
    width: Dp,
    height: Dp,
    insets: DefaultPlayerInsets = DefaultPlayerInsets(),
    fontScale: Float = 1f,
    appearance: ModernPlayerAppearance = ModernPlayerAppearance.Default,
    albumArtSize: Dp = ModernPlayerDefaults.MaximumArtworkSize,
    preferredLandscapeLayout: ModernLandscapeLayout = ModernLandscapeLayout.BALANCED,
    layoutConfiguration: DefaultPlayerLayoutConfiguration? = null,
    fittedArtworkAspect: Float? = null,
    verticalPillHeight: Dp? = null
): DefaultPlayerLayout {
    // Explicit compatibility boundary. Trailing artwork alone doesn't change legacy budgets.
    val legacy = layoutConfiguration == null || layoutConfiguration.hiddenElements.isEmpty() &&
        layoutConfiguration.sections.map { it.section } == DefaultPlayerSection.entries
    val snapshot = DefaultPlayerConfigurationSnapshot(appearance,
        layoutConfiguration ?: DefaultPlayerLayoutConfiguration.legacyEquivalent())
    fun plan(arrangement: DefaultPlayerArrangement) = DefaultPlayerRuntimePlan.from(snapshot, arrangement)
    val verticalPlan = plan(DefaultPlayerArrangement.Vertical)
    val hasArtwork = verticalPlan.hasArtwork
    val textScale = fontScale.coerceAtLeast(1f)
    val usableWidth = (width - insets.left - insets.right - 32.dp).coerceAtLeast(0.dp)
    val usableHeight = (height - insets.top - insets.bottom - 24.dp).coerceAtLeast(0.dp)
    val showElapsed = verticalPlan.isVisible(DefaultPlayerElement.ELAPSED_TIME)
    val showDuration = verticalPlan.isVisible(DefaultPlayerElement.TOTAL_TIME)
    val timingSize = appearance.seekbar.timingSize
    // Keep the established budgets for existing recipes. Large text and a larger primary may
    // require the same appearance-only overflow path as metadata sizing.
    val useLegacySizing = legacy && appearance.metadata.size == ModernMetadataSize.STANDARD &&
        appearance.metadata.spacing == ModernMetadataSpacing.STANDARD &&
        appearance.controls.emphasis == ModernPlayPauseEmphasis.STANDARD &&
        timingSize == ModernTimingSize.STANDARD &&
        !timingLabelsStack(usableWidth, textScale, timingSize, showElapsed, showDuration)
    val gap = when (appearance.layout.density) {
        ModernLayoutDensity.COMPACT -> 24.dp
        ModernLayoutDensity.BALANCED -> 32.dp
        ModernLayoutDensity.RELAXED -> 40.dp
    }
    // Four secondary targets plus the primary, with at least 12 dp between each target.
    val minimumControlsWidth = (appearance.controls.preferredControlWidthDp + 48f).dp
    val minimumDetailsWidth = maxOf(360.dp * textScale, minimumControlsWidth)
    // Two title lines, artist, album, optional quality badge, actions, seek/times and transport.
    // Budget worst-case metadata, not the current song: changing tracks cannot select a layout.
    val legacyMetadataTextHeight = 108.dp * textScale + 9.dp
    val metadataHeight = if (useLegacySizing) {
        legacyMetadataTextHeight + (if (appearance.layout.showAudioQualityBadge) 22.dp + 16.dp * textScale else 0.dp)
    } else {
        defaultPlayerMetadataBudget(verticalPlan, textScale, appearance.metadata)
    }
    val trackHeight = maxOf(48.dp,
        if (appearance.seekbar.style.usesWaveformData) appearance.seekbar.waveformSize.trackHeightDp.dp
        else 48.dp)
    fun seekHeight(width: Dp) = trackHeight + timingLabelsHeight(width, textScale, timingSize, showElapsed, showDuration)
    val balancedSeekHeight = seekHeight(minimumDetailsWidth)
    val wideSeekHeight = seekHeight(usableWidth)
    fun controlHeight(width: Dp) = resolveModernControlRowLayout(appearance.controls, width.value).primarySizeDp.dp
    fun contentHeight(arrangement: DefaultPlayerArrangement): Dp = defaultPlayerContentBudget(
        plan(arrangement), metadataHeight,
        if (arrangement == DefaultPlayerArrangement.Vertical) wideSeekHeight else balancedSeekHeight,
        controlHeight(if (arrangement == DefaultPlayerArrangement.Vertical) usableWidth else minimumDetailsWidth),
        appearance)
    val minimumDetailsHeight = if (!useLegacySizing) contentHeight(DefaultPlayerArrangement.Balanced) else metadataHeight + 48.dp +
        appearance.layout.density.minimumFlexibleGapDp.dp + balancedSeekHeight + 18.dp +
        appearance.controls.preferredPrimarySizeDp.dp + 20.dp
    val minimumHorizontalWidth = maxOf(760.dp,
        minimumDetailsWidth + (if (hasArtwork) MinimumHorizontalArtwork + gap else 0.dp))
    val size = appearance.artwork.size
    val nominalArtworkSize = albumArtSize * size.maximumScale
    val balanced = (!hasArtwork || nominalArtworkSize >= MinimumHorizontalArtwork) &&
        usableWidth >= minimumHorizontalWidth &&
        usableWidth >= usableHeight * 1.15f &&
        usableHeight >= maxOf(if (hasArtwork) 320.dp else 0.dp, minimumDetailsHeight)
    // The lower progress area is reserved before sizing the upper artwork/details row. Use the
    // rendered Compact gap (16 dp), without changing Balanced's established eligibility budget.
    val upperFlexibleGap = if (appearance.layout.density == ModernLayoutDensity.COMPACT) 16.dp
        else appearance.layout.density.minimumFlexibleGapDp.dp
    val minimumUpperDetailsHeight = if (!useLegacySizing) contentHeight(DefaultPlayerArrangement.WideWaveform) else metadataHeight + 48.dp + upperFlexibleGap +
        appearance.controls.preferredPrimarySizeDp.dp + 20.dp
    val upperHeight = (usableHeight - wideSeekHeight - gap).coerceAtLeast(0.dp)
    val minimumWideHeight = maxOf(if (hasArtwork) MinimumHorizontalArtwork else 0.dp, minimumUpperDetailsHeight) + wideSeekHeight + gap
    val wideWaveform = preferredLandscapeLayout == ModernLandscapeLayout.WIDE_WAVEFORM &&
        (!hasArtwork || nominalArtworkSize >= MinimumHorizontalArtwork) &&
        usableWidth >= minimumHorizontalWidth &&
        usableWidth >= usableHeight * 1.15f &&
        usableHeight >= minimumWideHeight
    val arrangement = when {
        wideWaveform -> DefaultPlayerArrangement.WideWaveform
        balanced -> DefaultPlayerArrangement.Balanced
        else -> DefaultPlayerArrangement.Vertical
    }
    val horizontal = arrangement != DefaultPlayerArrangement.Vertical
    val immersive = !horizontal && verticalPlan.hasImmersiveArtwork
    val previousVerticalReserve = if (immersive) defaultPlayerContentBudget(
        verticalPlan, defaultPlayerMetadataBudget(verticalPlan, textScale, appearance.metadata),
        wideSeekHeight, controlHeight(usableWidth), appearance
    ) else contentHeight(DefaultPlayerArrangement.Vertical)
    val verticalUtilityHeight = verticalPillHeight?.takeUnless { horizontal }?.let { verticalUtilityActionHeight(usableWidth) }
    val textBudget = defaultPlayerMetadataBudget(verticalPlan, textScale, appearance.metadata, includePill = false)
    val metadataBudget = if (verticalUtilityHeight == null) {
        defaultPlayerMetadataBudget(verticalPlan, textScale, appearance.metadata)
    } else {
        val pillBudget = if (appearance.layout.showAudioQualityBadge) {
            requireNotNull(verticalPillHeight) +
                (if (verticalPlan.hasVisibleMetadataText) VerticalAudioQualityPillTopGap else 0.dp)
        } else 0.dp
        (if (!immersive && useLegacySizing) legacyMetadataTextHeight else textBudget) + pillBudget
    }
    val verticalReserved = if (verticalUtilityHeight == null) previousVerticalReserve else defaultPlayerContentBudget(
        verticalPlan, metadataBudget, wideSeekHeight, controlHeight(usableWidth), appearance,
        utilityHeight = verticalUtilityHeight
    )
    val immersiveWidth = (width - insets.left - insets.right).coerceAtLeast(0.dp)
    val immersiveComposition = if (immersive) resolveImmersiveArtworkComposition(
        width = immersiveWidth,
        viewportHeight = height - insets.bottom,
        topInset = insets.top,
        detailsBudget = verticalReserved,
        metadataBudget = if (verticalUtilityHeight == null) metadataBudget else textBudget,
        belowArtworkGap = playerSectionGapDp(DefaultPlayerSection.ARTWORK, DefaultPlayerSection.METADATA,
            arrangement, appearance.layout.density, immersive = true),
        appearance = appearance.artwork,
        overlapEligible = verticalPlan.trackDetailsFollowArtwork &&
            appearance.artwork.immersiveTrackDetailsPlacement == ModernImmersiveTrackDetailsPlacement.OVER_FADE,
        fittedArtworkAspect = fittedArtworkAspect
    ) else null
    val minimumVerticalHeight = verticalReserved + (if (hasArtwork) MinimumVerticalArtwork else 0.dp)
    val legacyScrollMinimum = if (useLegacySizing) {
        maxOf(verticalDefaultReservedHeight(appearance) + MinimumVerticalArtwork, minimumDetailsHeight + 136.dp)
    } else 0.dp
    val baselineScroll = immersiveComposition?.scrolls
        ?: (!horizontal && usableHeight < maxOf(minimumVerticalHeight, legacyScrollMinimum))
    val artworkHeightBasis = if (legacy) height else usableHeight
    val verticalArtworkTarget = minOf(nominalArtworkSize, artworkHeightBasis * size.maximumHeightFraction,
        usableWidth.coerceAtLeast(1.dp))
    // Preserve the established artwork budget when metadata and utility spacing is more compact.
    val availableArtworkHeight = (usableHeight - maxOf(previousVerticalReserve, verticalReserved))
        .coerceAtLeast(MinimumVerticalArtwork)
    // Trade only the padding around leading Traditional Large artwork for a larger frame.
    // Once that padding is exhausted, the existing details budget still caps the frame.
    val sections = verticalPlan.sectionsIn(DefaultPlayerRegion.CONTENT)
    val artworkToMetadata = DefaultPlayerSection.ARTWORK to DefaultPlayerSection.METADATA
    val utilityToProgress = DefaultPlayerSection.UTILITY_ACTIONS to DefaultPlayerSection.PROGRESS
    val leadingArtworkAndDetails = sections.take(2) == listOf(artworkToMetadata.first, artworkToMetadata.second)
    val artworkPaddingAllowance = if (!horizontal && !immersive && !baselineScroll && width <= height &&
        size == ModernArtworkSize.LARGE && leadingArtworkAndDetails
    ) {
        minOf(
            (verticalArtworkTarget - availableArtworkHeight).coerceAtLeast(0.dp),
            (availableArtworkHeight - SharedVerticalArtworkHeight).coerceAtLeast(0.dp),
            LargeArtworkTopPaddingAllowance + LargeArtworkDetailsGapAllowance
        )
    } else 0.dp
    val preferredTopPaddingUsed = minOf(artworkPaddingAllowance, LargeArtworkTopPaddingAllowance)
    val preferredDetailsGapUsed = artworkPaddingAllowance - preferredTopPaddingUsed
    val visibleTitle = verticalPlan.isVisible(DefaultPlayerElement.TITLE)
    val neighbors = sections.zipWithNext()
    val protectTitleGap = verticalUtilityHeight != null && !immersive && visibleTitle && artworkToMetadata in neighbors
    // Use the density's existing region spacing as the minimum for adjacent artwork and title.
    val minimumTitleGap = if (protectTitleGap) gap else 0.dp
    val rebalanceMetadataSpacing = protectTitleGap && verticalUtilityHeight == DefaultPlayerUtilityActionSize &&
        appearance.layout.showAudioQualityBadge && !baselineScroll && leadingArtworkAndDetails &&
        sections.getOrNull(2) == utilityToProgress.first && sections.getOrNull(3) == utilityToProgress.second
    val titleExtra = if (rebalanceMetadataSpacing) VerticalArtworkTitleExtra else 0.dp
    val priorSpacingReduction = if (rebalanceMetadataSpacing) {
        titleExtra + DefaultPlayerUtilityActionSize - LegacyUtilityRowHeight +
            VerticalAudioQualityPillTopGap - AudioQualityPillMetadataTopGap
    } else 0.dp
    val preferredTitleGap = DefaultVerticalArtworkDetailsGap - preferredDetailsGapUsed + titleExtra
    val reservedTitleGap = maxOf(preferredTitleGap, minimumTitleGap)
    val flexReduction = if (protectTitleGap && !baselineScroll && utilityToProgress in neighbors) {
        val flexibleGap = playerSectionGapDp(utilityToProgress.first, utilityToProgress.second,
            arrangement, appearance.layout.density)
        minOf(priorSpacingReduction + reservedTitleGap - preferredTitleGap, flexibleGap - MinimumRemainingProgressGap)
    } else 0.dp
    val detailsWithTitleGap = verticalReserved + reservedTitleGap - DefaultVerticalArtworkDetailsGap - flexReduction
    val artworkSpaceWithTitleGap = usableHeight + preferredTopPaddingUsed - detailsWithTitleGap
    val scrollForTitleGap = protectTitleGap && !baselineScroll && artworkSpaceWithTitleGap < MinimumVerticalArtwork
    val scrollVertical = baselineScroll || scrollForTitleGap
    val artworkTopPaddingUsed = if (scrollForTitleGap) 0.dp else preferredTopPaddingUsed
    val artworkDetailsGap = if (scrollForTitleGap) maxOf(DefaultVerticalArtworkDetailsGap, minimumTitleGap) else reservedTitleGap
    val appliedGapReduction = if (scrollForTitleGap) 0.dp else flexReduction
    val verticalArtworkCap = artworkHeightForPreference(availableArtworkHeight, SharedVerticalArtworkHeight, size) +
        (if (scrollVertical) 0.dp else artworkPaddingAllowance)
    val controlsBeforeWaveform = leadingArtworkAndDetails &&
        sections.drop(2) == listOf(DefaultPlayerSection.UTILITY_ACTIONS, DefaultPlayerSection.PLAYBACK_CONTROLS,
            DefaultPlayerSection.PROGRESS) && appearance.seekbar.style.usesWaveformData
    val utilityControlsGapReduction = if (protectTitleGap && !scrollVertical && size == ModernArtworkSize.LARGE &&
        verticalUtilityHeight == DefaultPlayerUtilityActionSize && controlsBeforeWaveform
    ) {
        // Metadata meets the action row directly. The space after the pill within its section
        // is reserved for a second title line. Only borrow the actual spacer before transport.
        val existingGap = playerSectionGapDp(DefaultPlayerSection.UTILITY_ACTIONS, DefaultPlayerSection.PLAYBACK_CONTROLS,
            arrangement, appearance.layout.density)
        val artworkRoom = verticalArtworkTarget - minOf(verticalArtworkCap, artworkSpaceWithTitleGap)
        minOf(existingGap - MinimumUtilityControlsGap, artworkRoom).coerceAtLeast(0.dp)
    } else 0.dp
    val artwork = if (!hasArtwork) 0.dp else if (horizontal) {
        val availableRowHeight = if (wideWaveform) upperHeight else usableHeight
        minOf(nominalArtworkSize,
            artworkHeightForPreference(availableRowHeight, MinimumHorizontalArtwork, size),
            usableWidth - gap - minimumDetailsWidth)
    } else if (immersive) {
        immersiveWidth
    } else if (useLegacySizing && scrollVertical) {
        // The established scroll fallback can fit an artwork frame taller than the unscrolled budget.
        minOf(verticalDefaultArtworkSize(width, height, appearance, albumArtSize), usableWidth.coerceAtLeast(1.dp))
    } else {
        // Preserve the legacy height basis and size the artwork after reserving the stable
        // metadata and controls. Pass the same safe width to the artwork and its measured endpoint.
        val artworkCap = minOf(verticalArtworkTarget, verticalArtworkCap + utilityControlsGapReduction)
        if (protectTitleGap && !scrollVertical) {
            minOf(artworkCap, artworkSpaceWithTitleGap + utilityControlsGapReduction)
        } else artworkCap
    }
    return DefaultPlayerLayout(
        arrangement = arrangement,
        artworkSize = artwork,
        detailsWidth = if (horizontal) minOf(maxOf(520.dp * textScale, minimumControlsWidth),
            usableWidth - artwork - (if (hasArtwork) gap else 0.dp)) else 0.dp,
        regionGap = gap,
        safePadding = PaddingValues.Absolute(insets.left, insets.top, insets.right, insets.bottom),
        minimumDetailsHeight = when {
            wideWaveform -> minimumUpperDetailsHeight
            immersive -> verticalReserved
            !horizontal && (verticalUtilityHeight != null || !useLegacySizing) ->
                verticalReserved + artworkDetailsGap - DefaultVerticalArtworkDetailsGap -
                    appliedGapReduction - utilityControlsGapReduction
            else -> minimumDetailsHeight
        },
        density = appearance.layout.density,
        scrollVertical = scrollVertical,
        progressRegionHeight = if (wideWaveform) wideSeekHeight else 0.dp,
        immersiveArtworkHeight = immersiveComposition?.artworkHeight,
        immersiveTrackDetailsInset = immersiveComposition?.trackDetailsInset ?: 0.dp,
        topContentPadding = ModernPlayerDefaults.ContentVerticalPadding - artworkTopPaddingUsed,
        artworkDetailsGap = artworkDetailsGap,
        verticalUtilityHeight = verticalUtilityHeight,
        utilityProgressGapReduction = appliedGapReduction,
        utilityControlsGapReduction = utilityControlsGapReduction
    )
}

/** Default Material line heights used by the existing leaves: two title lines, artist, album.
 * Budgets are independent of song contents and asynchronous badge data.
 */
internal fun defaultPlayerMetadataBudget(
    plan: DefaultPlayerRuntimePlan,
    fontScale: Float,
    appearance: ModernMetadataAppearance = ModernMetadataAppearance(),
    includePill: Boolean = true
): Dp {
    val systemScale = fontScale.coerceAtLeast(1f)
    val textScale = systemScale * appearance.size.scale
    val title = plan.isVisible(DefaultPlayerElement.TITLE)
    val artist = plan.isVisible(DefaultPlayerElement.ARTIST)
    val album = plan.isVisible(DefaultPlayerElement.ALBUM)
    val text = title || artist || album
    return (if (title) 32.dp * DefaultPlayerTitleLineCount * textScale else 0.dp) +
        (if (artist) 24.dp * textScale else 0.dp) +
        (if (album) 20.dp * textScale else 0.dp) +
        (if (title && artist) appearance.spacing.titleArtistGapDp.dp else 0.dp) +
        (if (album && (title || artist)) appearance.spacing.albumGapDp.dp else 0.dp) +
        (if (includePill && plan.isVisible(DefaultPlayerElement.AUDIO_QUALITY))
            16.dp * systemScale + 10.dp + (if (text) AudioQualityPillMetadataTopGap else 0.dp) else 0.dp)
}

/** Sum surviving sections and the SAME minimum adjacency tokens used by the dispatcher. */
private fun defaultPlayerContentBudget(plan: DefaultPlayerRuntimePlan, metadata: Dp,
    progress: Dp, controls: Dp, appearance: ModernPlayerAppearance,
    utilityHeight: Dp = 48.dp
): Dp {
    val sections = plan.sectionsIn(DefaultPlayerRegion.CONTENT)
    val children = sections.fold(0.dp) { height, section -> height + when (section) {
        DefaultPlayerSection.ARTWORK -> 0.dp // Budgeted independently from the remaining Vertical flow.
        DefaultPlayerSection.METADATA -> metadata
        DefaultPlayerSection.UTILITY_ACTIONS -> utilityHeight
        DefaultPlayerSection.PROGRESS -> progress
        DefaultPlayerSection.PLAYBACK_CONTROLS -> controls
    } }
    val gaps = sections.zipWithNext().fold(0.dp) { height, (before, after) ->
        height + playerSectionGapDp(before, after, plan.arrangement, appearance.layout.density, plan.hasImmersiveArtwork)
    }
    return children + gaps + if (sections.lastOrNull() == DefaultPlayerSection.PLAYBACK_CONTROLS) 20.dp else 0.dp
}

@Composable
@OptIn(ExperimentalLayoutApi::class)
internal fun defaultPlayerInsets(topInsetAlreadyReserved: Boolean): DefaultPlayerInsets {
    val density = LocalDensity.current
    val safeInsets = WindowInsets.systemBarsIgnoringVisibility.union(WindowInsets.displayCutout)
    return with(density) {
        DefaultPlayerInsets(
            safeInsets.getLeft(this, LayoutDirection.Ltr).toDp(),
            if (topInsetAlreadyReserved) 0.dp else safeInsets.getTop(this).toDp(),
            safeInsets.getRight(this, LayoutDirection.Ltr).toDp(),
            safeInsets.getBottom(this).toDp()
        )
    }
}
