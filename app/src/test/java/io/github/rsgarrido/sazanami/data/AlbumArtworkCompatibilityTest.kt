package io.github.rsgarrido.sazanami.data

import io.github.rsgarrido.sazanami.data.AlbumArtworkFixtures.descriptor
import io.github.rsgarrido.sazanami.data.AlbumArtworkFixtures.identityOf
import io.github.rsgarrido.sazanami.data.AlbumArtworkFixtures.song
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** The one rule that resolution, management and restoration use to tell albums apart. */
class AlbumArtworkCompatibilityTest {
    private val folder = "Music/Artist/Album"
    private val saved = listOf(
        song(1, folder, album = "Greatest Hits", artist = "Artist A", title = "First", duration = 200_001L),
        song(2, folder, album = "Greatest Hits", artist = "Artist A", title = "Second", duration = 200_002L)
    )
    private val recorded = identityOf(saved).descriptor

    private fun compatible(songs: List<Song>, stored: AlbumArtworkDescriptor = recorded): Boolean {
        val album = identityOf(songs)
        assertEquals("These cases are all about the same reused folder", identityOf(saved).ownerKey, album.ownerKey)
        return AlbumArtworkCompatibility.isCompatible(stored, album)
    }

    @Test
    fun theSameSongsAreCompatible() {
        assertTrue(compatible(saved))
    }

    @Test
    fun aDifferentAlbumByTheSameAlbumArtistInTheReusedFolderIsNotCompatible() {
        val sameArtistOtherAlbum = listOf(
            song(11, folder, album = "Second Album", artist = "Artist A", title = "Another", duration = 240_011L),
            song(12, folder, album = "Second Album", artist = "Artist A", title = "Song", duration = 240_012L)
        )
        assertFalse(compatible(sameArtistOtherAlbum))
    }

    @Test
    fun aRetitledAlbumWithTheSameTracksIsCompatible() {
        val retitled = saved.map { it.copy(album = "Greatest Hits (Remastered)") }
        assertTrue(compatible(retitled))
    }

    @Test
    fun aRetitledAlbumWhoseTracksAlsoChangedIsKeptDormant() {
        // Only the album artist would still agree: not enough to tell it from another album.
        val retitledAndEdited = saved.mapIndexed { index, song -> song.copy(album = "Renamed", title = "Edited $index") }
        assertFalse(compatible(retitledAndEdited))
    }

    @Test
    fun editedTracksUnderTheSameAlbumTitleAreCompatible() {
        val editedTracks = saved.mapIndexed { index, song -> song.copy(title = "Edited $index") }
        assertTrue(compatible(editedTracks))
        // Album artist no longer known: the title still agrees.
        assertTrue(compatible(editedTracks.map { it.copy(albumArtist = "") }))
    }

    @Test
    fun theSameTitleByADifferentKnownAlbumArtistIsNotCompatible() {
        val namesake = listOf(
            song(21, folder, album = "Greatest Hits", artist = "Artist B", title = "Hit", duration = 190_021L),
            song(22, folder, album = "Greatest Hits", artist = "Artist B", title = "Other Hit", duration = 190_022L)
        )
        assertFalse(compatible(namesake))
    }

    @Test
    fun aCompletelyDifferentAlbumIsNotCompatible() {
        val different = listOf(
            song(31, folder, album = "Another Album", artist = "Someone Else", title = "Other", duration = 210_031L)
        )
        assertFalse(compatible(different))
    }

    @Test
    fun anAlbumWithNothingToTellItApartIsCompatibleOnlyWhileNothingChanged() {
        val untitled = AlbumArtworkIdentity(AlbumArtworkFixtures.ALBUM_KEY, descriptor(title = "", artist = null, fingerprint = null))
        assertTrue(AlbumArtworkCompatibility.isCompatible(untitled.descriptor, untitled))
        // The same unknown title and the same album artist, but other songs: a different album.
        val byArtist = descriptor(title = "", artist = "artist a", fingerprint = "songs-1")
        val otherSongs = AlbumArtworkIdentity(AlbumArtworkFixtures.ALBUM_KEY, byArtist.copy(contentFingerprint = "songs-2"))
        assertFalse(AlbumArtworkCompatibility.isCompatible(byArtist, otherSongs))
    }

    @Test
    fun anIdentityNotMadeFromLibrarySongsGivesNoRetitleEvidence() {
        val library = identityOf(saved.map { it.copy(album = "Renamed") })
        val bare = AlbumArtworkIdentity(library.ownerKey, library.descriptor)
        assertEquals("Equality ignores the evidence", library, bare)
        assertTrue(AlbumArtworkCompatibility.isCompatible(recorded, library))
        assertFalse(AlbumArtworkCompatibility.isCompatible(recorded, bare))
    }

    @Test
    fun anAssignmentWithoutAReadableDescriptorOnlyAppliesToItsOwnAlbum() {
        val album = identityOf(saved)
        val unreadable = AlbumArtworkAssignment(album.ownerKey, AlbumArtworkSide.FRONT, "a.image", 1L, descriptor = null)
        assertTrue(AlbumArtworkCompatibility.appliesTo(unreadable, album))
        assertFalse(AlbumArtworkCompatibility.appliesTo(unreadable.copy(albumKey = "album_" + "0".repeat(64)), album))
    }
}
