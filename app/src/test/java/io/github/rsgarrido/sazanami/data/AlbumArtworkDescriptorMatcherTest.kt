package io.github.rsgarrido.sazanami.data

import io.github.rsgarrido.sazanami.data.AlbumArtworkFixtures.identities
import io.github.rsgarrido.sazanami.data.AlbumArtworkFixtures.identityOf
import io.github.rsgarrido.sazanami.data.AlbumArtworkFixtures.song
import io.github.rsgarrido.sazanami.data.AlbumArtworkRebinding.Evidence
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** Stored album artwork is rebound only on unambiguous evidence, never on a title alone. */
class AlbumArtworkDescriptorMatcherTest {
    private fun match(stored: AlbumArtworkIdentity, library: List<AlbumArtworkIdentity>) =
        AlbumArtworkDescriptorMatcher.match(stored.ownerKey, stored.descriptor, library)

    private val album = listOf(song(1, "Music/Artist/Album"), song(2, "Music/Artist/Album"))

    @Test
    fun theSameAlbumBindsByItsOwnerKey() {
        val stored = identityOf(album)
        val library = identities(album + song(3, "Music/Other", album = "Other"))
        assertEquals(AlbumArtworkRebinding.Bound(stored, Evidence.OWNER_KEY), match(stored, library))
    }

    @Test
    fun theSameFoldersBindUnderAnotherIdentityVersion() {
        val current = identityOf(album)
        // A key derived differently by an earlier identity version, over the same folders.
        val stored = current.copy(ownerKey = "album_from_an_older_version")
        val result = match(stored, listOf(current))
        assertEquals(AlbumArtworkRebinding.Bound(current, Evidence.FOLDER_LOCATIONS), result)
    }

    @Test
    fun theSameRelativeFoldersOnAnotherVolumeBindWithTheSameTitle() {
        val stored = identityOf(album.map { song(it.id, "Music/Artist/Album", volume = "1111-2222") })
        val restoredDevice = identityOf(album.map { song(it.id, "Music/Artist/Album", volume = "3333-4444") })
        assertEquals(AlbumArtworkRebinding.Bound(restoredDevice, Evidence.RELATIVE_FOLDER_LOCATIONS), match(stored, listOf(restoredDevice)))

        // Relative folders alone are not enough when the title disagrees (and the songs differ too).
        val retitled = identityOf(listOf(song(7, "Music/Artist/Album", album = "Something Else", volume = "3333-4444")))
        assertEquals(AlbumArtworkRebinding.Unmatched, match(stored, listOf(retitled)))
    }

    @Test
    fun theSameRelativeFoldersOnTwoVolumesAreAmbiguous() {
        val stored = identityOf(album.map { song(it.id, "Music/Artist/Album", volume = "1111-2222") })
        val first = identityOf(listOf(song(5, "Music/Artist/Album", volume = "3333-4444")))
        val second = identityOf(listOf(song(6, "Music/Artist/Album", volume = "5555-6666")))
        val result = match(stored, listOf(first, second))
        assertEquals(AlbumArtworkRebinding.Ambiguous(listOf(first.ownerKey, second.ownerKey).sorted()), result)
    }

    @Test
    fun theSameSongsInAnotherFolderBindWithTheSameTitle() {
        val stored = identityOf(album)
        val moved = identityOf(album.map { song(it.id, "Archive/Album") })
        assertEquals(AlbumArtworkRebinding.Bound(moved, Evidence.CONTENT), match(stored, listOf(moved)))
    }

    @Test
    fun twoCopiesOfTheSameSongsAreAmbiguousAndNothingIsReassigned() {
        val stored = identityOf(album)
        val copyOne = identityOf(album.map { song(it.id, "Archive/Album") })
        val copyTwo = identityOf(album.map { song(it.id, "Old/Album") })
        val result = match(stored, listOf(copyOne, copyTwo))
        assertTrue(result is AlbumArtworkRebinding.Ambiguous)
        assertEquals(setOf(copyOne.ownerKey, copyTwo.ownerKey), (result as AlbumArtworkRebinding.Ambiguous).candidateOwnerKeys.toSet())
    }

    @Test
    fun aMatchingTitleAndArtistAloneNeverBind() {
        val stored = identityOf(album)
        // Same title and artist, other folder, other songs: a different release or a duplicate name.
        val sameName = identityOf(listOf(song(10, "Music/Elsewhere/Album"), song(11, "Music/Elsewhere/Album")))
        assertEquals(stored.descriptor.normalizedTitle, sameName.descriptor.normalizedTitle)
        assertEquals(stored.descriptor.normalizedAlbumArtist, sameName.descriptor.normalizedAlbumArtist)
        assertEquals(AlbumArtworkRebinding.Unmatched, match(stored, listOf(sameName)))
    }

    @Test
    fun anUnknownAlbumNeverBindsByContentOrRelativeFolders() {
        val unknown = listOf(song(1, "Music/Loose", album = ""), song(2, "Music/Loose", album = ""))
        val stored = identityOf(unknown)
        assertEquals("", stored.descriptor.normalizedTitle)
        val moved = identityOf(unknown.map { song(it.id, "Archive/Loose", album = "") })
        val otherVolume = identityOf(unknown.map { song(it.id, "Music/Loose", album = "", volume = "9999-0000") })
        assertEquals(AlbumArtworkRebinding.Unmatched, match(stored, listOf(moved, otherVolume)))
    }

    @Test
    fun aMultiDiscAlbumThatGainedOrLostADiscStaysDormant() {
        val twoDiscs = listOf(
            song(1, "Music/Artist/Album/CD1", disc = 1, discTotal = 3),
            song(2, "Music/Artist/Album/CD2", disc = 2, discTotal = 3)
        )
        val stored = identityOf(twoDiscs)
        val threeDiscs = identityOf(twoDiscs + song(3, "Music/Artist/Album/CD3", disc = 3, discTotal = 3))
        val oneDisc = identityOf(twoDiscs.take(1))
        assertEquals(AlbumArtworkRebinding.Unmatched, match(stored, listOf(threeDiscs)))
        assertEquals(AlbumArtworkRebinding.Unmatched, match(stored, listOf(oneDisc)))
    }

    @Test
    fun anAlbumNotInTheLibraryIsUnmatched() {
        assertEquals(AlbumArtworkRebinding.Unmatched, match(identityOf(album), emptyList()))
    }

    @Test
    fun strongerEvidenceDecidesBeforeWeakerEvidenceIsConsidered() {
        val stored = identityOf(album)
        // The original folders still exist, and a copy with the same songs exists elsewhere.
        val copy = identityOf(album.map { song(it.id, "Archive/Album") })
        assertEquals(AlbumArtworkRebinding.Bound(stored, Evidence.OWNER_KEY), match(stored, listOf(copy, stored)))
    }
}
