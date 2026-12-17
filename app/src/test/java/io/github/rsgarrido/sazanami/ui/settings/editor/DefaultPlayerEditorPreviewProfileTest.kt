package io.github.rsgarrido.sazanami.ui.settings.editor

import androidx.compose.ui.unit.DpSize
import androidx.compose.ui.unit.dp
import io.github.rsgarrido.sazanami.player.customization.DefaultPlayerElement
import io.github.rsgarrido.sazanami.player.customization.DefaultPlayerLayoutRequest
import io.github.rsgarrido.sazanami.player.customization.DefaultPlayerRegion
import io.github.rsgarrido.sazanami.player.customization.DefaultPlayerSection
import io.github.rsgarrido.sazanami.player.customization.DefaultPlayerSectionRequest
import io.github.rsgarrido.sazanami.player.customization.normalizeDefaultPlayerLayout
import io.github.rsgarrido.sazanami.ui.player.modern.DefaultPlayerConfigurationSnapshot
import io.github.rsgarrido.sazanami.ui.player.modern.DefaultPlayerMorphStructure
import io.github.rsgarrido.sazanami.ui.player.modern.ModernAppearancePreset
import io.github.rsgarrido.sazanami.ui.player.modern.ModernArtworkSize
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class DefaultPlayerEditorPreviewProfileTest {
    @Test fun representativeViewportsStayIndependentOfEditorAllocation() {
        assertEquals(DpSize(412.dp, 900.dp), DefaultPlayerEditorPreviewArrangement.Vertical.viewport)
        assertEquals(DpSize(1280.dp, 720.dp), DefaultPlayerEditorPreviewArrangement.Balanced.viewport)
        assertEquals(DpSize(1280.dp, 720.dp), DefaultPlayerEditorPreviewArrangement.WideWaveform.viewport)
    }

    @Test fun compactScaleRangeUsesTheSameFittedWidthForBothHorizontalProfiles() {
        val width = 412.dp
        val availableCanvas = 360.dp
        val vertical = DefaultPlayerEditorPreviewArrangement.Vertical
        val balanced = DefaultPlayerEditorPreviewArrangement.Balanced
        val wide = DefaultPlayerEditorPreviewArrangement.WideWaveform
        val verticalRange = requireNotNull(vertical.compactPreviewScaleRange(width, availableCanvas))
        val horizontal = requireNotNull(balanced.compactPreviewScaleRange(width, availableCanvas))
        assertEquals(availableCanvas / vertical.viewport.height, verticalRange.endInclusive, .0001f)
        assertEquals((width - editorPreviewCanvasInset * 2) / balanced.viewport.width, horizontal.endInclusive, .0001f)
        assertEquals(horizontal, wide.compactPreviewScaleRange(width, availableCanvas))
        assertTrue(requireNotNull(balanced.compactPreviewScaleRange(320.dp, availableCanvas))
            .endInclusive < horizontal.endInclusive)
    }

    @Test fun constrainedCanvasStaysSmallAndStillFitsWideProfilesToTheAvailableWidth() {
        val narrowWidth = 280.dp
        val vertical = DefaultPlayerEditorPreviewArrangement.Vertical.constrainedCanvasHeight(narrowWidth)
        val wide = DefaultPlayerEditorPreviewArrangement.WideWaveform.constrainedCanvasHeight(narrowWidth)
        assertTrue(vertical in 120.dp..200.dp)
        assertEquals((narrowWidth - editorPreviewCanvasInset * 2) * (720f / 1280f), wide)
        assertTrue(wide < vertical)
    }

    @Test fun representativeProfilesResolveAllThreeLayoutsWithBuiltInRecipes() {
        for (recipe in ModernAppearancePreset.entries) {
            val snapshot = DefaultPlayerConfigurationSnapshot.fromLegacy(recipe.appearance())
            for (arrangement in DefaultPlayerEditorPreviewArrangement.entries) {
                assertEquals("${recipe.name} / ${arrangement.name}", arrangement.arrangement,
                    arrangement.resolve(snapshot).layout.arrangement)
            }
        }
    }

    @Test fun typicalSystemInsetsLeaveDistinctDefaultArtworkTiersInEveryPreviewArrangement() {
        val original = DefaultPlayerConfigurationSnapshot.fromLegacy(ModernAppearancePreset.DEFAULT.appearance())
        for (arrangement in DefaultPlayerEditorPreviewArrangement.entries) {
            val (compact, standard, large) = ModernArtworkSize.entries.map { size ->
                val appearance = original.appearance.copy(artwork = original.appearance.artwork.copy(size = size))
                arrangement.resolve(original.copy(appearance = appearance)).layout
            }
            assertEquals(arrangement.arrangement, large.arrangement)
            assertTrue("$arrangement Compact to Standard", standard.artworkSize > compact.artworkSize)
            assertTrue("$arrangement Standard to Large", large.artworkSize - standard.artworkSize >= 16.dp)
            assertEquals(standard.minimumDetailsHeight, large.minimumDetailsHeight)
        }
    }

    @Test fun previewProfilesInterpretTheSameCanonicalOrderPlacementAndVisibility() {
        val snapshot = DefaultPlayerConfigurationSnapshot(
            ModernAppearancePreset.COLORFUL.appearance(),
            normalizeDefaultPlayerLayout(DefaultPlayerLayoutRequest(
                sections = listOf(DefaultPlayerSectionRequest("progress"), DefaultPlayerSectionRequest("artwork", "artwork_trailing")),
                hiddenElementIds = listOf("artist", "elapsed_time")
            )).configuration
        )
        val captured = snapshot.layout.toRequest()
        val vertical = DefaultPlayerEditorPreviewArrangement.Vertical.resolve(snapshot).plan
        assertEquals(listOf(DefaultPlayerSection.PROGRESS, DefaultPlayerSection.ARTWORK),
            vertical.sectionsIn(DefaultPlayerRegion.CONTENT).take(2))
        val balanced = DefaultPlayerEditorPreviewArrangement.Balanced.resolve(snapshot).plan
        assertEquals(listOf(DefaultPlayerSection.ARTWORK), balanced.sectionsIn(DefaultPlayerRegion.ARTWORK_TRAILING))
        assertEquals(DefaultPlayerSection.PROGRESS, balanced.sectionsIn(DefaultPlayerRegion.CONTENT).first())
        val wide = DefaultPlayerEditorPreviewArrangement.WideWaveform.resolve(snapshot).plan
        assertEquals(listOf(DefaultPlayerSection.PROGRESS), wide.sectionsIn(DefaultPlayerRegion.LOWER_PROGRESS))
        assertFalse(wide.isVisible(DefaultPlayerElement.ARTIST))
        assertFalse(wide.isVisible(DefaultPlayerElement.ELAPSED_TIME))
        assertEquals(captured, snapshot.layout.toRequest())
    }

    @Test fun statusBarVisibilityKeepsTheSameInsetAndMorphGeometryInEveryArrangement() {
        for (recipe in ModernAppearancePreset.entries) {
            val visible = DefaultPlayerConfigurationSnapshot.fromLegacy(recipe.appearance())
            val hidden = visible.copy(appearance = visible.appearance.copy(showStatusBar = false))
            for (arrangement in DefaultPlayerEditorPreviewArrangement.entries) {
                val shownProfile = arrangement.resolve(visible)
                assertEquals(arrangement.arrangement, shownProfile.layout.arrangement)
                assertEquals(editorPreviewStatusBarHeight, shownProfile.layout.safePadding.calculateTopPadding())
                assertEquals(editorPreviewInsets.bottom, shownProfile.layout.safePadding.calculateBottomPadding())
                assertEquals(shownProfile, arrangement.resolve(hidden))
            }
            assertEquals(DefaultPlayerMorphStructure.from(visible), DefaultPlayerMorphStructure.from(hidden))
        }
    }

    @Test fun shellReservesControlSpaceUsingActualWidthHeightAndFontScale() {
        assertEquals(DefaultPlayerEditorShell.Compact, resolveDefaultPlayerEditorShell(412.dp, 820.dp, 1f))
        assertEquals(DefaultPlayerEditorShell.Expanded, resolveDefaultPlayerEditorShell(1100.dp, 640.dp, 1.5f))
        assertEquals(DefaultPlayerEditorShell.Constrained, resolveDefaultPlayerEditorShell(1100.dp, 380.dp, 1f))
        assertEquals(DefaultPlayerEditorShell.Constrained, resolveDefaultPlayerEditorShell(370.dp, 640.dp, 1.8f))
    }
}
