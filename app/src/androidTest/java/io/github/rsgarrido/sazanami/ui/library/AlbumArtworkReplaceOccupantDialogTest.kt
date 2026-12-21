package io.github.rsgarrido.sazanami.ui.library

import android.net.Uri
import androidx.activity.ComponentActivity
import androidx.compose.material3.MaterialTheme
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import io.github.rsgarrido.sazanami.R
import io.github.rsgarrido.sazanami.data.AlbumArtworkOccupant
import io.github.rsgarrido.sazanami.data.AlbumArtworkSide
import io.github.rsgarrido.sazanami.data.AlbumArtworkTarget
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test

/**
 * The confirmation before replacing another album's saved artwork in the same place: it names the
 * side and, when recorded, the album; cancelling decides nothing, and only the explicit Replace
 * confirms. A pending decision survives recreation exactly, or not at all.
 */
class AlbumArtworkReplaceOccupantDialogTest {
    @get:Rule val composeRule = createAndroidComposeRule<ComponentActivity>()
    private val ownerKey = "album_" + "c".repeat(64)
    private var confirmations = 0
    private var cancellations = 0

    private fun string(id: Int, vararg args: Any) = composeRule.activity.getString(id, *args)

    private fun occupant(side: AlbumArtworkSide, title: String? = "Old Album", artist: String? = "Old Artist") =
        AlbumArtworkOccupant(ownerKey, side, "saved.image", 7L, "epoch-1", title, artist)

    private fun show(occupant: AlbumArtworkOccupant) {
        composeRule.setContent {
            MaterialTheme {
                AlbumArtworkReplaceOccupantDialog(occupant, onConfirm = { confirmations++ }, onCancel = { cancellations++ })
            }
        }
    }

    @Test fun namesTheSideAndThePreviousAlbum() {
        show(occupant(AlbumArtworkSide.BACK))
        composeRule.onNodeWithText(string(R.string.album_artwork_occupied_title_back)).assertIsDisplayed()
        val album = string(R.string.album_artwork_occupant_album_by, "Old Album", "Old Artist")
        composeRule.onNodeWithText(string(R.string.album_artwork_occupied_body_back_named, album)).assertIsDisplayed()
        composeRule.onNodeWithText(string(R.string.album_artwork_occupied_consequence)).assertIsDisplayed()
    }

    @Test fun withoutRecordedDetailsItSaysOnlyWhatIsKnown() {
        show(occupant(AlbumArtworkSide.FRONT, title = null, artist = null))
        composeRule.onNodeWithText(string(R.string.album_artwork_occupied_title_front)).assertIsDisplayed()
        composeRule.onNodeWithText(string(R.string.album_artwork_occupied_body_front)).assertIsDisplayed()
    }

    @Test fun cancelDecidesNothingAndReplaceConfirms() {
        show(occupant(AlbumArtworkSide.FRONT, artist = null))
        val album = string(R.string.album_artwork_occupant_album, "Old Album")
        composeRule.onNodeWithText(string(R.string.album_artwork_occupied_body_front_named, album)).assertIsDisplayed()
        composeRule.onNodeWithText(string(R.string.album_artwork_cancel)).performClick()
        composeRule.runOnIdle { assertEquals(0, confirmations); assertEquals(1, cancellations) }
        composeRule.onNodeWithTag(AlbumArtworkReplaceOccupantConfirmTag).performClick()
        composeRule.runOnIdle { assertEquals(1, confirmations) }
    }

    @Test fun aPendingDecisionIsSavedAndRestoredExactly() {
        val target = AlbumArtworkTarget("/storage/emulated/0/Music/Album", ownerKey)
        val confirmation = AlbumArtworkReplacementConfirmation(
            AlbumArtworkPickResult.Chosen(AlbumArtworkPickRequest(target, AlbumArtworkSide.FRONT), Uri.parse("content://picked/1")),
            occupant(AlbumArtworkSide.FRONT)
        )
        val saver = AlbumArtworkReplacementConfirmation.StateSaver
        val saved = with(saver) { androidx.compose.runtime.saveable.SaverScope { true }.save(confirmation) }
        assertEquals(confirmation, saver.restore(requireNotNull(saved)))
        val unnamed = confirmation.copy(occupant = occupant(AlbumArtworkSide.FRONT, title = null, artist = null))
        val savedUnnamed = with(saver) { androidx.compose.runtime.saveable.SaverScope { true }.save(unnamed) }
        assertEquals(unnamed, saver.restore(requireNotNull(savedUnnamed)))
    }
}
