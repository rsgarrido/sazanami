package io.github.rsgarrido.sazanami.ui.library

import android.net.Uri
import io.github.rsgarrido.sazanami.R
import io.github.rsgarrido.sazanami.data.AlbumArtworkActionOutcome
import io.github.rsgarrido.sazanami.data.AlbumArtworkManagedSide
import io.github.rsgarrido.sazanami.data.AlbumArtworkManagementSnapshot
import io.github.rsgarrido.sazanami.data.AlbumArtworkOccupant
import io.github.rsgarrido.sazanami.data.AlbumArtworkOrigin
import io.github.rsgarrido.sazanami.data.AlbumArtworkSide
import io.github.rsgarrido.sazanami.data.AlbumArtworkTarget
import io.github.rsgarrido.sazanami.data.ResolvedAlbumArtwork
import io.github.rsgarrido.sazanami.ui.player.ArtworkViewerSideContent
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.mockito.Mockito.mock

/** Photo picker results, source labels and outcome messages of album artwork management. */
class AlbumArtworkUiLogicTest {
    private val album = AlbumArtworkTarget(albumKey = "/storage/emulated/0/Music/Album", ownerKey = "album_" + "a".repeat(64))
    private val image = mock(Uri::class.java)

    @Test
    fun aCancelledPickerChangesNothing() {
        val pending = AlbumArtworkPickRequest(album, AlbumArtworkSide.FRONT)
        assertEquals(AlbumArtworkPickResult.Cancelled, resolveAlbumArtworkPick(pending, null, album))
        assertEquals(AlbumArtworkPickResult.Cancelled, resolveAlbumArtworkPick(null, null, album))
    }

    @Test
    fun aChosenImageIsPreviewedForExactlyTheSideItWasRequestedFor() {
        AlbumArtworkSide.entries.forEach { side ->
            val pending = AlbumArtworkPickRequest(album, side)
            val result = resolveAlbumArtworkPick(pending, image, album)
            assertEquals(AlbumArtworkPickResult.Chosen(pending, image), result)
            assertEquals(side, (result as AlbumArtworkPickResult.Chosen).request.side)
        }
    }

    @Test
    fun aResultForAnAlbumThatChangedOrWasNotAwaitedIsStale() {
        val pending = AlbumArtworkPickRequest(album, AlbumArtworkSide.BACK)
        // The album was regrouped or moved while the picker was open: another owner key.
        val moved = album.copy(ownerKey = "album_" + "b".repeat(64))
        assertEquals(AlbumArtworkPickResult.Stale, resolveAlbumArtworkPick(pending, image, moved))
        // The album is no longer in the library.
        assertEquals(AlbumArtworkPickResult.Stale, resolveAlbumArtworkPick(pending, image, null))
        // Nothing was awaited (for example, the request did not survive).
        assertEquals(AlbumArtworkPickResult.Stale, resolveAlbumArtworkPick(null, image, album))
        // Only the owner key identifies the album: a new title (grouping key) is the same album.
        assertTrue(resolveAlbumArtworkPick(pending, image, album.copy(albumKey = "renamed")) is AlbumArtworkPickResult.Chosen)
    }

    @Test
    fun appManagedArtworkIsNeverLabelledAsEmbeddedOrFolderArtwork() {
        val labels = (AlbumArtworkOrigin.entries + listOf(null)).map(::albumArtworkSourceLabel)
        assertEquals(labels.size, labels.distinct().size)
        assertEquals(R.string.album_artwork_source_managed, albumArtworkSourceLabel(AlbumArtworkOrigin.APP_MANAGED))
        assertEquals(R.string.album_artwork_source_embedded, albumArtworkSourceLabel(AlbumArtworkOrigin.EMBEDDED))
        assertEquals(R.string.album_artwork_source_folder, albumArtworkSourceLabel(AlbumArtworkOrigin.FOLDER))
        assertEquals(R.string.album_artwork_source_none, albumArtworkSourceLabel(null))
    }

    @Test
    fun outcomeMessagesNameTheSideAndTellSavesFromRemovals() {
        assertEquals(R.string.album_artwork_saved_front, albumArtworkOutcomeMessage(AlbumArtworkActionOutcome.SAVED, AlbumArtworkSide.FRONT, false))
        assertEquals(R.string.album_artwork_saved_back, albumArtworkOutcomeMessage(AlbumArtworkActionOutcome.SAVED, AlbumArtworkSide.BACK, false))
        assertEquals(R.string.album_artwork_removed_front, albumArtworkOutcomeMessage(AlbumArtworkActionOutcome.REMOVED, AlbumArtworkSide.FRONT, true))
        assertEquals(R.string.album_artwork_removed_back, albumArtworkOutcomeMessage(AlbumArtworkActionOutcome.REMOVED, AlbumArtworkSide.BACK, true))
        assertEquals(R.string.album_artwork_save_failed, albumArtworkOutcomeMessage(AlbumArtworkActionOutcome.FAILED, AlbumArtworkSide.FRONT, false))
        assertEquals(R.string.album_artwork_remove_failed, albumArtworkOutcomeMessage(AlbumArtworkActionOutcome.FAILED, AlbumArtworkSide.FRONT, true))
        assertEquals(R.string.album_artwork_album_changed, albumArtworkOutcomeMessage(AlbumArtworkActionOutcome.ALBUM_CHANGED, AlbumArtworkSide.BACK, false))
        assertEquals(R.string.album_artwork_backup_restored, albumArtworkOutcomeMessage(AlbumArtworkActionOutcome.BACKUP_RESTORED, AlbumArtworkSide.BACK, true))
        // Every outcome has its own message for each side.
        AlbumArtworkSide.entries.forEach { side ->
            val messages = AlbumArtworkActionOutcome.entries.filter { it != AlbumArtworkActionOutcome.FAILED }
                .map { albumArtworkOutcomeMessage(it, side, removing = false) }
            assertEquals(messages.size, messages.distinct().size)
        }
    }

    @Test
    fun aMissingSideIsShownAsMissingNotHidden() {
        assertEquals(ArtworkViewerSideContent.Missing, ArtworkViewerSideContent.of(null))
        assertEquals(ArtworkViewerSideContent.Available(image), ArtworkViewerSideContent.of(image))
        assertNotEquals(ArtworkViewerSideContent.Loading, ArtworkViewerSideContent.of(null))
    }

    @Test
    fun anUnreadableManagedImageIsReportedWhileTheFileArtworkShows() {
        val file = ResolvedAlbumArtwork(AlbumArtworkSide.FRONT, image, AlbumArtworkOrigin.EMBEDDED)
        val managed = ResolvedAlbumArtwork(AlbumArtworkSide.FRONT, mock(Uri::class.java), AlbumArtworkOrigin.APP_MANAGED)
        assertTrue(AlbumArtworkManagedSide(AlbumArtworkSide.FRONT, file, file, hasManagedArtwork = true, isCarriedOver = false).isManagedArtworkUnreadable)
        assertFalse(AlbumArtworkManagedSide(AlbumArtworkSide.FRONT, managed, file, hasManagedArtwork = true, isCarriedOver = false).isManagedArtworkUnreadable)
        assertFalse(AlbumArtworkManagedSide(AlbumArtworkSide.FRONT, file, file, hasManagedArtwork = false, isCarriedOver = false).isManagedArtworkUnreadable)
    }

    private fun occupant(side: AlbumArtworkSide, albumKey: String = album.ownerKey) =
        AlbumArtworkOccupant(albumKey, side, "saved-${side.name}.image", 7L, "epoch-1", "Old Album", "Old Artist")

    private fun snapshot(target: AlbumArtworkTarget = album, frontOccupant: AlbumArtworkOccupant? = null) = AlbumArtworkManagementSnapshot(
        target = target,
        front = AlbumArtworkManagedSide(AlbumArtworkSide.FRONT, null, null, hasManagedArtwork = false, isCarriedOver = false, occupant = frontOccupant),
        back = AlbumArtworkManagedSide(AlbumArtworkSide.BACK, null, null, hasManagedArtwork = false, isCarriedOver = false)
    )

    @Test
    fun savingOverAnotherAlbumsArtworkNeedsAConfirmationOfExactlyThatSide() {
        val front = AlbumArtworkPickResult.Chosen(AlbumArtworkPickRequest(album, AlbumArtworkSide.FRONT), image)
        val back = AlbumArtworkPickResult.Chosen(AlbumArtworkPickRequest(album, AlbumArtworkSide.BACK), image)
        val occupied = snapshot(frontOccupant = occupant(AlbumArtworkSide.FRONT))

        assertEquals(AlbumArtworkReplacementConfirmation(front, occupant(AlbumArtworkSide.FRONT)),
            albumArtworkReplacementConfirmationFor(front, occupied))
        assertNull("The other side saves directly", albumArtworkReplacementConfirmationFor(back, occupied))
        assertNull("Nothing occupies it", albumArtworkReplacementConfirmationFor(front, snapshot()))
        assertNull("Unknown album: never confirmed blindly", albumArtworkReplacementConfirmationFor(front, null))
        // An occupant read for another album or side is never offered for this one.
        val elsewhere = AlbumArtworkTarget("/other", "album_" + "b".repeat(64))
        assertNull(albumArtworkReplacementConfirmationFor(front, snapshot(target = elsewhere, frontOccupant = occupant(AlbumArtworkSide.FRONT))))
        assertNull(albumArtworkReplacementConfirmationFor(front, snapshot(frontOccupant = occupant(AlbumArtworkSide.BACK))))
        assertNull(albumArtworkReplacementConfirmationFor(front, snapshot(frontOccupant = occupant(AlbumArtworkSide.FRONT, elsewhere.ownerKey))))
    }

    @Test
    fun anIncompleteOrInconsistentSavedConfirmationIsDiscardedNotGuessed() {
        val valid = listOf(album.albumKey, album.ownerKey, "FRONT", "content://picked", album.ownerKey, "FRONT",
            "saved-FRONT.image", "7", "epoch-1", "Old Album", "Old Artist")
        assertNull(AlbumArtworkReplacementConfirmation.restore(emptyList()))
        assertNull(AlbumArtworkReplacementConfirmation.restore(valid.dropLast(1)))
        assertNull("Unknown side", AlbumArtworkReplacementConfirmation.restore(valid.toMutableList().also { it[2] = "SPINE" }))
        assertNull("Another side's occupant", AlbumArtworkReplacementConfirmation.restore(valid.toMutableList().also { it[5] = "BACK" }))
        assertNull("Another album's occupant", AlbumArtworkReplacementConfirmation.restore(valid.toMutableList().also { it[4] = "album_other" }))
        assertNull("Unreadable time", AlbumArtworkReplacementConfirmation.restore(valid.toMutableList().also { it[7] = "soon" }))
        assertNull("No asset", AlbumArtworkReplacementConfirmation.restore(valid.toMutableList().also { it[6] = " " }))
    }

    @Test
    fun anUnconfirmedReplacementHasItsOwnMessage() {
        AlbumArtworkSide.entries.forEach { side ->
            assertEquals(R.string.album_artwork_occupied_unconfirmed,
                albumArtworkOutcomeMessage(AlbumArtworkActionOutcome.CONFIRMATION_REQUIRED, side, removing = false))
        }
    }
}
