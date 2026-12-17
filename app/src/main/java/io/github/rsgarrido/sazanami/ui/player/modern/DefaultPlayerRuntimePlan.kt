package io.github.rsgarrido.sazanami.ui.player.modern

import io.github.rsgarrido.sazanami.player.customization.DefaultPlayerElement
import io.github.rsgarrido.sazanami.player.customization.DefaultPlayerRegion
import io.github.rsgarrido.sazanami.player.customization.DefaultPlayerSection
import io.github.rsgarrido.sazanami.player.customization.DefaultPlayerSectionPlacement
import java.util.Collections

/**
 * Derived semantic inventory for one selected arrangement. [sections] retains canonical relative
 * order with resolved regions, placing effective Immersive artwork first. [sectionsIn] supplies each
 * region's render order without placeholders.
 * Child order comes from the existing element catalog, not from section reordering.
 *
 * This is neither persisted intent nor measured geometry. It contains no loading state, spacing,
 * controllers or callbacks. In later integration, derive it from the APPLIED snapshot, and retain
 * that snapshot separately for styling and morph structure: plan equality describes semantics only.
 */
class DefaultPlayerRuntimePlan private constructor(
    val arrangement: DefaultPlayerArrangement,
    sections: List<DefaultPlayerSectionPlacement>,
    visibleElements: List<DefaultPlayerElement>,
    val metadataVisibility: DefaultMorphMetadataVisibility,
    val artworkPresentation: ModernArtworkPresentation
) {
    val sections: List<DefaultPlayerSectionPlacement> = Collections.unmodifiableList(sections.toList())
    val visibleElements: List<DefaultPlayerElement> = Collections.unmodifiableList(visibleElements.toList())

    fun contains(section: DefaultPlayerSection): Boolean = sections.any { it.section == section }

    fun isVisible(element: DefaultPlayerElement): Boolean = element in visibleElements

    fun sectionsIn(region: DefaultPlayerRegion): List<DefaultPlayerSection> =
        Collections.unmodifiableList(sections.filter { it.region == region }.map { it.section })

    fun isRegionEmpty(region: DefaultPlayerRegion): Boolean = sections.none { it.region == region }

    fun visibleElements(section: DefaultPlayerSection): List<DefaultPlayerElement> =
        Collections.unmodifiableList(visibleElements.filter { it.section == section })

    val hasArtwork: Boolean get() = contains(DefaultPlayerSection.ARTWORK)
    val hasImmersiveArtwork: Boolean get() = artworkPresentation == ModernArtworkPresentation.IMMERSIVE
    internal val hasVisibleMetadataText: Boolean get() =
        metadataVisibility.hasDestination || isVisible(DefaultPlayerElement.ALBUM)
    val trackDetailsFollowArtwork: Boolean get() =
        hasImmersiveArtwork && hasVisibleMetadataText && sections.getOrNull(1)?.section == DefaultPlayerSection.METADATA
    val hasMetadata: Boolean get() = contains(DefaultPlayerSection.METADATA)
    val hasMetadataDestination: Boolean get() = metadataVisibility.hasDestination

    override fun equals(other: Any?): Boolean = other is DefaultPlayerRuntimePlan &&
        arrangement == other.arrangement && sections == other.sections &&
        visibleElements == other.visibleElements && metadataVisibility == other.metadataVisibility &&
        artworkPresentation == other.artworkPresentation

    override fun hashCode(): Int {
        var result = arrangement.hashCode()
        result = 31 * result + sections.hashCode()
        result = 31 * result + visibleElements.hashCode()
        result = 31 * result + metadataVisibility.hashCode()
        return 31 * result + artworkPresentation.hashCode()
    }

    override fun toString(): String =
        "DefaultPlayerRuntimePlan(arrangement=$arrangement, sections=$sections, " +
            "visibleElements=$visibleElements, artworkPresentation=$artworkPresentation)"

    companion object {
        /**
         * [snapshot] already holds normalized intent. Normalization belongs at the request boundary;
         * deriving another arrangement must not normalize again or rewrite the canonical layout.
         * Badge presence uses its appearance preference, independent of asynchronous quality data.
         */
        fun from(
            snapshot: DefaultPlayerConfigurationSnapshot,
            arrangement: DefaultPlayerArrangement
        ): DefaultPlayerRuntimePlan {
            val presentation = if (snapshot.isVisible(DefaultPlayerElement.ARTWORK)) {
                snapshot.appearance.artwork.presentation.effectiveFor(arrangement)
            } else ModernArtworkPresentation.TRADITIONAL
            val sections = snapshot.sectionsFor(arrangement.configurationProfile())
            return DefaultPlayerRuntimePlan(
                arrangement = arrangement,
                sections = if (presentation == ModernArtworkPresentation.IMMERSIVE) sections.withArtworkFirst() else sections,
                visibleElements = DefaultPlayerElement.entries.filter(snapshot::isVisible),
                metadataVisibility = DefaultPlayerMorphStructure.from(snapshot).metadata,
                artworkPresentation = presentation
            )
        }
    }
}

internal fun List<DefaultPlayerSectionPlacement>.withArtworkFirst(): List<DefaultPlayerSectionPlacement> =
    filter { it.section == DefaultPlayerSection.ARTWORK } + filterNot { it.section == DefaultPlayerSection.ARTWORK }
