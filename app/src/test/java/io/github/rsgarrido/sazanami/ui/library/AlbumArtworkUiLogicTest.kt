package io.github.rsgarrido.sazanami.ui.library

import android.net.Uri
import io.github.rsgarrido.sazanami.R
import io.github.rsgarrido.sazanami.data.AlbumArtworkActionOutcome
import io.github.rsgarrido.sazanami.data.AlbumArtworkManagedSide
import io.github.rsgarrido.sazanami.data.AlbumArtworkOrigin
import io.github.rsgarrido.sazanami.data.AlbumArtworkSide
import io.github.rsgarrido.sazanami.data.AlbumArtworkTarget
import io.github.rsgarrido.sazanami.data.ResolvedAlbumArtwork
import io.github.rsgarrido.sazanami.ui.player.ArtworkViewerSideContent
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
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
}
