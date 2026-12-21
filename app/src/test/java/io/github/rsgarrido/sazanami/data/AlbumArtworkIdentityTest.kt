package io.github.rsgarrido.sazanami.data

import io.github.rsgarrido.sazanami.data.AlbumArtworkFixtures.identities
import io.github.rsgarrido.sazanami.data.AlbumArtworkFixtures.identityOf
import io.github.rsgarrido.sazanami.data.AlbumArtworkFixtures.song
import io.github.rsgarrido.sazanami.ui.library.buildLibraryAlbumGroups
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

/** Album artwork identities follow the library's album grouping exactly and never expose paths. */
class AlbumArtworkIdentityTest {
    @Test
    fun theUiAlbumGroupsAreExactlyTheDataLayerGroups() {
        val songs = listOf(
            song(1, "Music/A/Album/CD1", album = "Album", disc = 1, discTotal = 2),
            song(2, "Music/A/Album/CD2", album = "Album", disc = 2, discTotal = 2),
            song(3, "Music/B/Other", album = "Other"),
            song(4, "Music/C/Mix", album = "Mix", artist = "X", albumArtist = ""),
            song(5, "Music/C/Mix", album = "Mix", artist = "Y", albumArtist = "")
        )
        val resolved = resolveLibraryAlbums(songs)
        val presented = buildLibraryAlbumGroups(songs)
        assertEquals(resolved.map { it.key }, presented.map { it.key })
        assertEquals(resolved.map { it.title }, presented.map { it.title })
        assertEquals(resolved.map { it.artistText }, presented.map { it.artistText })
        assertEquals(resolved.map { it.songs }, presented.map { it.songs })
    }

    @Test
    fun aSingleFolderAlbumHasAnOpaqueStableOwnerKey() {
        val songs = listOf(song(1, "Music/Artist/Secret Album"), song(2, "Music/Artist/Secret Album"))
        val identity = identityOf(songs)

        assertTrue(AlbumArtworkIdentities.isOwnerKey(identity.ownerKey))
        assertFalse(identity.ownerKey.contains("Secret", ignoreCase = true))
        assertFalse(identity.ownerKey.contains("/"))
        assertTrue("Safe for file names and provider URIs", Regex("[A-Za-z0-9_-]+").matches(identity.ownerKey))
        assertEquals(identity, identityOf(songs.reversed()))
        assertEquals(identity.ownerKey, identityOf(listOf(song(1, "Music/Artist/Secret Album"))).ownerKey)
        assertEquals(listOf("rel:external_primary|Music/Artist/Secret Album"), identity.descriptor.folderLocations)
    }

    @Test
    fun theDescriptorRecordsVolumeRelativeFoldersRatherThanFullPaths() {
        val identity = identityOf(listOf(song(1, "Music/Album", volume = "1A2B-3C4D")))
        assertEquals(listOf("rel:1a2b-3c4d|Music/Album"), identity.descriptor.folderLocations)
        assertTrue(identity.descriptor.folderLocations.none { it.contains("/storage/") })

        val legacy = identityOf(listOf(song(1, "Music/Album", relative = false)))
        assertEquals(listOf("path:storage/emulated/0/Music/Album"), legacy.descriptor.folderLocations)
        assertNotEquals(identity.ownerKey, legacy.ownerKey)
    }

    @Test
    fun albumsWithTheSameNameInDifferentFoldersHaveDifferentIdentities() {
        val songs = listOf(
            song(1, "Music/Artist A/Greatest Hits", album = "Greatest Hits", artist = "Artist A"),
            song(2, "Music/Artist B/Greatest Hits", album = "Greatest Hits", artist = "Artist B"),
            song(3, "Music/Artist A/Greatest Hits (copy)", album = "Greatest Hits", artist = "Artist A")
        )
        val found = identities(songs)

        assertEquals(3, found.size)
        assertEquals(3, found.map { it.ownerKey }.distinct().size)
        assertTrue(found.all { it.descriptor.normalizedTitle == "greatest hits" })
    }

    @Test
    fun aCompilationInOneFolderIsOneAlbumWithoutAnAlbumArtist() {
        val songs = listOf(
            song(1, "Music/Compilations/Summer", album = "Summer", artist = "One", albumArtist = ""),
            song(2, "Music/Compilations/Summer", album = "Summer", artist = "Two", albumArtist = ""),
            song(3, "Music/Compilations/Summer", album = "Summer", artist = "Three", albumArtist = "")
        )
        val identity = identityOf(songs)

        assertEquals("Various Artists", identity.descriptor.displayArtist)
        assertNull(identity.descriptor.normalizedAlbumArtist)
        assertEquals(listOf("rel:external_primary|Music/Compilations/Summer"), identity.descriptor.folderLocations)
    }

    @Test
    fun aMergedMultiDiscAlbumIsOneIdentityOverAllOfItsDiscFolders() {
        val songs = listOf(
            song(1, "Music/Artist/Album/CD1", disc = 1, discTotal = 2),
            song(2, "Music/Artist/Album/CD1", disc = 1, discTotal = 2),
            song(3, "Music/Artist/Album/CD2", disc = 2, discTotal = 2)
        )
        val identity = identityOf(songs)
        val locations = listOf("rel:external_primary|Music/Artist/Album/CD1", "rel:external_primary|Music/Artist/Album/CD2")

        assertEquals(locations, identity.descriptor.folderLocations)
        assertEquals(AlbumArtworkIdentities.ownerKeyFor(locations), identity.ownerKey)
        assertEquals(AlbumArtworkIdentities.ownerKeyFor(locations.reversed()), identity.ownerKey)
        // Neither disc alone is the same album.
        assertNotEquals(identityOf(songs.take(2)).ownerKey, identity.ownerKey)
        assertEquals("artist", identity.descriptor.normalizedAlbumArtist)
    }

    @Test
    fun discFoldersThatTheGroupingDoesNotMergeStaySeparateAlbums() {
        // Conflicting album artists: the grouping keeps the folders apart, so does the identity.
        val songs = listOf(
            song(1, "Music/Album/CD1", disc = 1, discTotal = 2, artist = "A"),
            song(2, "Music/Album/CD2", disc = 2, discTotal = 2, artist = "B")
        )
        assertEquals(2, identities(songs).map { it.ownerKey }.distinct().size)
    }

    @Test
    fun theContentFingerprintIgnoresLocationAndNeedsEverySong() {
        val here = identityOf(listOf(song(1, "Music/Album"), song(2, "Music/Album")))
        val moved = identityOf(listOf(song(1, "Backup/Album", volume = "1A2B-3C4D"), song(2, "Backup/Album", volume = "1A2B-3C4D")))

        assertNotNull(here.descriptor.contentFingerprint)
        assertEquals(here.descriptor.contentFingerprint, moved.descriptor.contentFingerprint)
        assertNotEquals(here.ownerKey, moved.ownerKey)

        val withoutDuration = identityOf(listOf(song(1, "Music/Album"), song(2, "Music/Album", duration = 0L)))
        assertNull(withoutDuration.descriptor.contentFingerprint)
    }

    @Test
    fun anIdentityTwoAlbumsWouldShareIsAttributedToNeither() {
        val songs = listOf(song(1, "Music/Album"))
        val one = ResolvedLibraryAlbum("first", "Album", "Artist", songs)
        val other = ResolvedLibraryAlbum("second", "Album", "Artist", songs)
        val alone = ResolvedLibraryAlbum("third", "Other", "Artist", listOf(song(2, "Music/Other")))

        assertEquals(setOf("third"), albumArtworkIdentities(listOf(one, other, alone)).keys)
        assertNull(albumArtworkIdentity(ResolvedLibraryAlbum("empty", "Album", "Artist", emptyList())))
    }

    @Test
    fun folderLocationsRoundTripThroughTheirStoredEncoding() {
        val locations = listOf("path:odd%name", "rel:external_primary|Music/50%", "rel:external_primary|Music/line\nbreak").sorted()
        val encoded = AlbumArtworkIdentities.encodeLocations(locations)

        assertEquals(locations.size, encoded.split('\n').size)
        assertEquals(locations, AlbumArtworkIdentities.decodeLocations(encoded))
        assertNull(AlbumArtworkIdentities.decodeLocations(""))
        assertNull("Not canonical", AlbumArtworkIdentities.decodeLocations("rel:b|x\nrel:a|x"))
        assertNull("Duplicated", AlbumArtworkIdentities.decodeLocations("rel:a|x\nrel:a|x"))
        assertNull("Blank", AlbumArtworkIdentities.decodeLocations("rel:a|x\n "))
    }

    @Test
    fun descriptorsMustBeCanonical() {
        assertThrows(IllegalArgumentException::class.java) {
            AlbumArtworkFixtures.descriptor(locations = emptyList())
        }
        assertThrows(IllegalArgumentException::class.java) {
            AlbumArtworkFixtures.descriptor().copy(folderLocations = listOf("rel:b|x", "rel:a|x"))
        }
    }
}
