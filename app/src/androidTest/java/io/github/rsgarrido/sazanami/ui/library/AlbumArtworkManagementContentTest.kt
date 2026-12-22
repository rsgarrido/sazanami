package io.github.rsgarrido.sazanami.ui.library

import android.net.Uri
import androidx.activity.ComponentActivity
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertTextEquals
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.unit.Density
import io.github.rsgarrido.sazanami.R
import io.github.rsgarrido.sazanami.data.AlbumArtworkManagedSide
import io.github.rsgarrido.sazanami.data.AlbumArtworkManagementSnapshot
import io.github.rsgarrido.sazanami.data.AlbumArtworkOrigin
import io.github.rsgarrido.sazanami.data.AlbumArtworkSide
import io.github.rsgarrido.sazanami.data.AlbumArtworkTarget
import io.github.rsgarrido.sazanami.data.ResolvedAlbumArtwork
import io.github.rsgarrido.sazanami.data.ResolvedAlbumArtworkSides
import io.github.rsgarrido.sazanami.data.Song
import io.github.rsgarrido.sazanami.ui.player.ArtworkViewerMissingTag
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test

/**
 * Album artwork management content: honest source labels, independent sides, what a removal
 * reveals, busy states, adaptive arrangement and font scaling.
 */
class AlbumArtworkManagementContentTest {
    @get:Rule val composeRule = createAndroidComposeRule<ComponentActivity>()

    private val managedFront = Uri.parse("content://io.github.rsgarrido.sazanami.visual/album_front/a")
    private val embeddedFront = Uri.parse("content://media/external/audio/albumart/1")
    private val folderBack = Uri.parse("content://tree/back.jpg")
    private val target = AlbumArtworkTarget("/storage/emulated/0/Music/Album", "album_" + "a".repeat(64))

    private val chosen = mutableListOf<AlbumArtworkSide>()
    private val removed = mutableListOf<AlbumArtworkSide>()
    private val viewed = mutableListOf<AlbumArtworkSide>()
    private var closed = 0

    private val actions = AlbumArtworkManagementActions(
        onChoose = { chosen += it },
        onRemove = { removed += it },
        onView = { viewed += it },
        onClose = { closed++ }
    )

    private fun string(id: Int, vararg args: Any) = composeRule.activity.getString(id, *args)

    private fun snapshot(
        front: AlbumArtworkManagedSide = AlbumArtworkManagedSide(
            AlbumArtworkSide.FRONT,
            shown = ResolvedAlbumArtwork(AlbumArtworkSide.FRONT, managedFront, AlbumArtworkOrigin.APP_MANAGED),
            underlying = ResolvedAlbumArtwork(AlbumArtworkSide.FRONT, embeddedFront, AlbumArtworkOrigin.EMBEDDED),
            hasManagedArtwork = true,
            isCarriedOver = true
        ),
        back: AlbumArtworkManagedSide = AlbumArtworkManagedSide(
            AlbumArtworkSide.BACK,
            shown = ResolvedAlbumArtwork(AlbumArtworkSide.BACK, folderBack, AlbumArtworkOrigin.FOLDER),
            underlying = ResolvedAlbumArtwork(AlbumArtworkSide.BACK, folderBack, AlbumArtworkOrigin.FOLDER),
            hasManagedArtwork = false,
            isCarriedOver = false
        )
    ) = AlbumArtworkManagementSnapshot(target, front, back)

    private fun content(
        loaded: AlbumArtworkManagementLoad = AlbumArtworkManagementLoad.Ready(snapshot()),
        activity: Map<AlbumArtworkSide, AlbumArtworkSideActivity> = emptyMap(),
        message: Int? = null,
        sideBySide: Boolean = false,
        fontScale: Float? = null,
        actions: AlbumArtworkManagementActions = this.actions
    ) {
        composeRule.setContent {
            val density = LocalDensity.current
            CompositionLocalProvider(LocalDensity provides Density(density.density, fontScale ?: density.fontScale)) {
                MaterialTheme {
                    AlbumArtworkManagementContent("Album", loaded, activity, message, sideBySide, actions)
                }
            }
        }
    }

    private fun source(origin: AlbumArtworkOrigin?) =
        string(R.string.album_artwork_source_label, string(albumArtworkSourceLabel(origin)))

    @Test fun eachSideNamesItsOwnSourceAndOnlyManagedArtworkCanBeRemoved() {
        content()
        val notice = composeRule.onNodeWithText(string(R.string.album_artwork_manage_notice))
        // It is always clear that nothing is written to the music files: the notice is the first
        // thing shown, before any scrolling.
        notice.assertIsDisplayed()
        composeRule.onNodeWithTag(albumArtworkSourceTag(AlbumArtworkSide.FRONT)).performScrollTo()
            .assertTextEquals(source(AlbumArtworkOrigin.APP_MANAGED))
        composeRule.onNodeWithTag(albumArtworkSourceTag(AlbumArtworkSide.BACK)).performScrollTo()
            .assertTextEquals(source(AlbumArtworkOrigin.FOLDER))
        // Saved artwork kept from the album's previous location says so, and what removal reveals.
        composeRule.onNodeWithText(string(R.string.album_artwork_carried_over)).performScrollTo().assertIsDisplayed()
        composeRule.onNodeWithText(string(R.string.album_artwork_reveals, string(R.string.album_artwork_source_embedded)))
            .performScrollTo().assertIsDisplayed()
        composeRule.onNodeWithTag(albumArtworkRemoveTag(AlbumArtworkSide.FRONT)).performScrollTo().assertIsDisplayed()
        composeRule.onNodeWithTag(albumArtworkRemoveTag(AlbumArtworkSide.BACK)).assertDoesNotExist()
        // Choosing replaces managed artwork, and adds it where there is none.
        composeRule.onNodeWithText(string(R.string.album_artwork_replace)).performScrollTo().assertIsDisplayed()
        composeRule.onNodeWithText(string(R.string.album_artwork_choose)).performScrollTo().assertIsDisplayed()
        // Scrolled down to the back side's actions, the notice has left the viewport, and it is
        // still reachable by scrolling back up.
        notice.performScrollTo().assertIsDisplayed()
    }

    @Test fun everyActionTargetsExactlyItsOwnSide() {
        content()
        composeRule.onNodeWithTag(albumArtworkChooseTag(AlbumArtworkSide.BACK)).performScrollTo().performClick()
        composeRule.onNodeWithTag(albumArtworkRemoveTag(AlbumArtworkSide.FRONT)).performScrollTo().performClick()
        // The preview opens the viewer on its own side.
        composeRule.onNodeWithContentDescription(string(R.string.artwork_viewer_back_cover_for, "Album")).performScrollTo().performClick()
        composeRule.onNodeWithContentDescription(string(R.string.album_artwork_manage_close)).performClick()
        composeRule.runOnIdle {
            assertEquals(listOf(AlbumArtworkSide.BACK), chosen)
            assertEquals(listOf(AlbumArtworkSide.FRONT), removed)
            assertEquals(listOf(AlbumArtworkSide.BACK), viewed)
            assertEquals(1, closed)
        }
    }

    @Test fun onlineSearchIsOfferedForEachSideOnlyWhereItIsAvailable() {
        val searched = mutableListOf<AlbumArtworkSide>()
        content(
            activity = mapOf(AlbumArtworkSide.FRONT to AlbumArtworkSideActivity.SAVING),
            actions = AlbumArtworkManagementActions({ chosen += it }, {}, {}, {}, onFindOnline = { searched += it })
        )
        composeRule.onNodeWithTag(albumArtworkFindOnlineTag(AlbumArtworkSide.FRONT)).performScrollTo().assertIsNotEnabled()
        val back = string(
            R.string.album_artwork_action_for_side,
            string(R.string.album_artwork_find_online), string(R.string.album_artwork_side_back_title)
        )
        composeRule.onNodeWithContentDescription(back).performScrollTo().performClick()
        // Choosing a file stays where it was.
        composeRule.onNodeWithTag(albumArtworkChooseTag(AlbumArtworkSide.BACK)).performScrollTo().performClick()
        composeRule.runOnIdle {
            assertEquals(listOf(AlbumArtworkSide.BACK), searched)
            assertEquals(listOf(AlbumArtworkSide.BACK), chosen)
        }
    }

    @Test fun withoutOnlineAccessThereIsNoSearchButSavedOnlineArtworkKeepsItsInfo() {
        val shownInfo = mutableListOf<AlbumArtworkSide>()
        val manual = snapshot()
        content(
            loaded = AlbumArtworkManagementLoad.Ready(manual.copy(front = manual.front.copy(hasUnreadableProvenance = true))),
            actions = AlbumArtworkManagementActions({}, {}, {}, {}, onShowInfo = { shownInfo += it })
        )
        AlbumArtworkSide.entries.forEach { side ->
            composeRule.onNodeWithTag(albumArtworkFindOnlineTag(side)).assertDoesNotExist()
        }
        composeRule.onNodeWithTag(albumArtworkSourceTag(AlbumArtworkSide.FRONT)).performScrollTo()
            .assertTextEquals(string(R.string.album_artwork_source_label, string(R.string.album_artwork_source_online)))
        composeRule.onNodeWithTag(albumArtworkInfoButtonTag(AlbumArtworkSide.BACK)).assertDoesNotExist()
        composeRule.onNodeWithTag(albumArtworkInfoButtonTag(AlbumArtworkSide.FRONT)).performScrollTo().performClick()
        composeRule.runOnIdle { assertEquals(listOf(AlbumArtworkSide.FRONT), shownInfo) }
    }

    @Test fun aSideInProgressIsDisabledWhileTheOtherSideStaysUsable() {
        content(activity = mapOf(AlbumArtworkSide.FRONT to AlbumArtworkSideActivity.SAVING))
        composeRule.onNodeWithText(string(R.string.album_artwork_saving)).performScrollTo().assertIsDisplayed()
        composeRule.onNodeWithTag(albumArtworkChooseTag(AlbumArtworkSide.FRONT)).performScrollTo().assertIsNotEnabled()
        composeRule.onNodeWithTag(albumArtworkRemoveTag(AlbumArtworkSide.FRONT)).performScrollTo().assertIsNotEnabled()
        composeRule.onNodeWithTag(albumArtworkChooseTag(AlbumArtworkSide.BACK)).performScrollTo().assertIsEnabled()
    }

    @Test fun anUnreadableSavedImageAndMissingSidesAreExplained() {
        val embedded = ResolvedAlbumArtwork(AlbumArtworkSide.FRONT, embeddedFront, AlbumArtworkOrigin.EMBEDDED)
        content(loaded = AlbumArtworkManagementLoad.Ready(snapshot(
            front = AlbumArtworkManagedSide(AlbumArtworkSide.FRONT, embedded, embedded, hasManagedArtwork = true, isCarriedOver = false),
            back = AlbumArtworkManagedSide(AlbumArtworkSide.BACK, null, null, hasManagedArtwork = false, isCarriedOver = false)
        )))
        composeRule.onNodeWithText(string(R.string.album_artwork_managed_unreadable)).performScrollTo().assertIsDisplayed()
        composeRule.onNodeWithTag(albumArtworkSourceTag(AlbumArtworkSide.BACK)).performScrollTo()
            .assertTextEquals(source(null))
        composeRule.onNodeWithText(string(R.string.artwork_viewer_no_back_cover)).performScrollTo().assertIsDisplayed()
    }

    @Test fun hiddenSyntheticArtworkIsExplainedAndCanBeRemoved() {
        val embedded = ResolvedAlbumArtwork(AlbumArtworkSide.FRONT, embeddedFront, AlbumArtworkOrigin.EMBEDDED)
        content(loaded = AlbumArtworkManagementLoad.Ready(snapshot(
            front = AlbumArtworkManagedSide(
                AlbumArtworkSide.FRONT, embedded, embedded, hasManagedArtwork = true, isCarriedOver = false, isSyntheticHidden = true
            )
        )))
        composeRule.onNodeWithText(string(R.string.album_artwork_synthetic_hidden)).performScrollTo().assertIsDisplayed()
        composeRule.onNodeWithText(string(R.string.album_artwork_managed_unreadable)).assertDoesNotExist()
        composeRule.onNodeWithTag(albumArtworkSourceTag(AlbumArtworkSide.FRONT)).performScrollTo()
            .assertTextEquals(source(AlbumArtworkOrigin.EMBEDDED))
        composeRule.onNodeWithTag(albumArtworkRemoveTag(AlbumArtworkSide.FRONT)).performScrollTo().performClick()
        composeRule.runOnIdle { assertEquals(listOf(AlbumArtworkSide.FRONT), removed) }
    }

    @Test fun outcomesAndUnavailableAlbumsAreAnnounced() {
        content(loaded = AlbumArtworkManagementLoad.Unavailable, message = R.string.album_artwork_pick_stale)
        composeRule.onNodeWithTag(AlbumArtworkManagementStatusTag).assertIsDisplayed()
        composeRule.onNodeWithText(string(R.string.album_artwork_pick_stale)).assertIsDisplayed()
        composeRule.onNodeWithText(string(R.string.album_artwork_unavailable)).assertIsDisplayed()
        composeRule.onNodeWithTag(albumArtworkSideCardTag(AlbumArtworkSide.FRONT)).assertDoesNotExist()
    }

    @Test fun widerLayoutsShowBothSidesSideBySideAndCompactOnesStackThem() {
        content(sideBySide = true)
        val front = composeRule.onNodeWithTag(albumArtworkSideCardTag(AlbumArtworkSide.FRONT)).getUnclippedBoundsInRoot()
        val back = composeRule.onNodeWithTag(albumArtworkSideCardTag(AlbumArtworkSide.BACK)).getUnclippedBoundsInRoot()
        assertEquals(front.top, back.top)
        assertTrue(back.left >= front.right)
    }

    @Test fun compactLayoutsStackTheSides() {
        content(sideBySide = false)
        val front = composeRule.onNodeWithTag(albumArtworkSideCardTag(AlbumArtworkSide.FRONT)).getUnclippedBoundsInRoot()
        val back = composeRule.onNodeWithTag(albumArtworkSideCardTag(AlbumArtworkSide.BACK)).getUnclippedBoundsInRoot()
        assertTrue(back.top >= front.bottom)
    }

    @Test fun largeTextKeepsEveryActionReachable() {
        content(fontScale = 2f)
        AlbumArtworkSide.entries.forEach { side ->
            composeRule.onNodeWithTag(albumArtworkChooseTag(side)).performScrollTo().assertIsDisplayed()
        }
        composeRule.onNodeWithTag(albumArtworkRemoveTag(AlbumArtworkSide.FRONT)).performScrollTo().assertIsDisplayed()
    }

    @Test fun theAlbumViewerResolvesBothSidesAgainAfterAnArtworkChange() {
        val revision = mutableIntStateOf(0)
        var back: Uri? = null
        var resolutions = 0
        val album = LibraryAlbumGroup("/music/album", "Album", "Artist", listOf(
            Song(1, "Song 1", "Artist", "Album", 1, 120_000, Uri.parse("content://test/song"), "/music/album/1.flac",
                "/music/album", embeddedFront)
        ))
        composeRule.setContent {
            CompositionLocalProvider(
                LocalAlbumArtworkUi provides AlbumArtworkUiEnvironment(
                    revision = revision.intValue,
                    resolveForAlbum = { _ ->
                        resolutions++
                        ResolvedAlbumArtworkSides(
                            front = ResolvedAlbumArtwork(AlbumArtworkSide.FRONT, embeddedFront, AlbumArtworkOrigin.EMBEDDED),
                            back = back?.let { ResolvedAlbumArtwork(AlbumArtworkSide.BACK, it, AlbumArtworkOrigin.APP_MANAGED) }
                        )
                    }
                )
            ) {
                MaterialTheme {
                    AlbumArtworkViewer(album, AlbumArtworkViewerOpening(AlbumArtworkSide.BACK), onDismiss = {})
                }
            }
        }
        composeRule.onNodeWithTag(ArtworkViewerMissingTag).assertIsDisplayed()

        // A back cover is saved while the viewer is open: it appears without reopening.
        back = Uri.parse("content://io.github.rsgarrido.sazanami.visual/album_back/b")
        composeRule.runOnIdle { revision.intValue++ }
        composeRule.waitUntil(5_000) {
            composeRule.onAllNodesWithTag(ArtworkViewerMissingTag).fetchSemanticsNodes().isEmpty()
        }
        composeRule.runOnIdle { assertTrue(resolutions >= 2) }
    }
}
