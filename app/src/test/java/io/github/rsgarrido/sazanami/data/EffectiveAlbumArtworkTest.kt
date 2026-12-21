package io.github.rsgarrido.sazanami.data

import android.net.Uri
import io.github.rsgarrido.sazanami.data.AlbumArtworkFixtures.song
import io.github.rsgarrido.sazanami.data.visual.VisualAssetVariant
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotSame
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test
import org.mockito.Mockito.mock

/** App-managed front artwork applied to the library: precedence, identity and fallback. */
class EffectiveAlbumArtworkTest {
    private val embedded = mock(Uri::class.java)
    private val otherEmbedded = mock(Uri::class.java)
    private val managedA = mock(Uri::class.java)
    private val managedB = mock(Uri::class.java)

    private val album = listOf(
        song(1, "Music/Artist/Album").copy(albumArtUri = embedded),
        song(2, "Music/Artist/Album").copy(albumArtUri = embedded)
    )
    private val otherAlbum = listOf(
        song(3, "Music/Other/Record", album = "Record", artist = "Other").copy(albumArtUri = otherEmbedded),
        // Per-track artwork without an album assignment is kept as it is.
        song(4, "Music/Other/Record", album = "Record", artist = "Other").copy(albumArtUri = embedded)
    )
    private val library = album + otherAlbum

    private fun keyOf(songs: List<Song>) = AlbumArtworkFixtures.identityOf(songs).ownerKey

    private fun assignment(
        songs: List<Song>,
        side: AlbumArtworkSide,
        reference: String,
        albumKey: String = keyOf(songs)
    ) = AlbumArtworkAssignment(
        albumKey = albumKey,
        side = side,
        assetReference = reference,
        updatedAt = 1L,
        descriptor = AlbumArtworkFixtures.identityOf(songs).descriptor
    )

    private fun uris(vararg pairs: Pair<String, Uri>): (AlbumArtworkAssignment) -> Uri? {
        val byReference = pairs.toMap()
        return { assignment -> byReference[assignment.assetReference] }
    }

    private fun effective(
        songs: List<Song>,
        assignments: List<AlbumArtworkAssignment>,
        available: (AlbumArtworkAssignment) -> Uri?
    ): List<Song> = songs.withManagedAlbumArtwork(managedFrontArtworkByMembership(songs, assignments, available))

    @Test fun managedFrontTakesPrecedenceForEverySongOfItsAlbumOnly() {
        val result = effective(library, listOf(assignment(album, AlbumArtworkSide.FRONT, "a")), uris("a" to managedA))

        result.take(2).forEach { song ->
            assertSame(managedA, song.displayArtworkUri)
            // The file-derived artwork is kept apart, unchanged.
            assertSame(embedded, song.albumArtUri)
        }
        assertSame(otherEmbedded, result[2].displayArtworkUri)
        assertSame(embedded, result[3].displayArtworkUri)
        assertNull(result[2].managedAlbumArtworkUri)
    }

    @Test fun withoutAnyAssignmentTheLibraryIsReturnedUnchanged() {
        val result = effective(library, emptyList(), uris())
        assertSame(library, result)
        result.forEach { song -> assertSame(song.albumArtUri, song.displayArtworkUri) }
    }

    @Test fun aBackAssignmentIsNeverAppliedAsTheFront() {
        val result = effective(library, listOf(assignment(album, AlbumArtworkSide.BACK, "b")), uris("b" to managedB))
        assertSame(library, result)
        assertSame(embedded, result.first().displayArtworkUri)
    }

    @Test fun frontAndBackAssignmentsAreIndependent() {
        val assignments = listOf(
            assignment(album, AlbumArtworkSide.FRONT, "a"),
            assignment(album, AlbumArtworkSide.BACK, "b")
        )
        val result = effective(library, assignments, uris("a" to managedA, "b" to managedB))
        assertSame(managedA, result.first().displayArtworkUri)
        val bound = AlbumArtworkBindings.bind(AlbumArtworkSide.BACK, assignments, AlbumArtworkFixtures.identities(library))
        assertEquals("b", bound.getValue(keyOf(album)).assetReference)
    }

    @Test fun aMissingOrUnreadableManagedAssetFallsBackToTheFileArtwork() {
        val result = effective(library, listOf(assignment(album, AlbumArtworkSide.FRONT, "gone")), uris())
        assertSame(library, result)
        assertSame(embedded, result.first().displayArtworkUri)

        val failing = effective(library, listOf(assignment(album, AlbumArtworkSide.FRONT, "a"))) {
            throw IllegalStateException("unreadable")
        }
        assertSame(embedded, failing.first().displayArtworkUri)
    }

    @Test fun aDormantAssignmentIsNotAppliedAndNotChanged() {
        val absent = listOf(song(9, "Music/Gone/Album", album = "Gone"))
        val dormant = assignment(absent, AlbumArtworkSide.FRONT, "a")
        val result = effective(library, listOf(dormant), uris("a" to managedA))
        assertSame(library, result)
        assertEquals(keyOf(absent), dormant.albumKey)
    }

    @Test fun aMultiDiscAlbumIsOneIdentityForAllOfItsDiscFolders() {
        val discs = listOf(
            song(11, "Music/Band/Set/CD1", album = "Set", disc = 1),
            song(12, "Music/Band/Set/CD2", album = "Set", disc = 2)
        )
        val merged = assignment(discs, AlbumArtworkSide.FRONT, "a")
        val result = effective(discs, listOf(merged), uris("a" to managedA))
        result.forEach { song -> assertSame(managedA, song.displayArtworkUri) }

        // An assignment of one disc folder alone only partly overlaps the album: it stays dormant.
        val discOnly = assignment(discs.take(1), AlbumArtworkSide.FRONT, "b")
        assertSame(discs, effective(discs, listOf(discOnly), uris("b" to managedB)))
    }

    @Test fun aSingleFolderAlbumIsIdentifiedByItsFolder() {
        val sameNameElsewhere = listOf(song(21, "Music/Elsewhere/Album"))
        val songs = album + sameNameElsewhere
        val result = effective(songs, listOf(assignment(album, AlbumArtworkSide.FRONT, "a")), uris("a" to managedA))
        assertSame(managedA, result[0].displayArtworkUri)
        assertNull(result[2].managedAlbumArtworkUri)
    }

    @Test fun anAlbumThatMovedIsShownWithItsArtworkWhenExactlyOneAlbumMatches() {
        val before = listOf(song(31, "Music/Old/Album", album = "Moved", duration = 1000L))
        val after = listOf(song(31, "Music/New/Album", album = "Moved", duration = 1000L))
        val stored = assignment(before, AlbumArtworkSide.FRONT, "a")

        val result = effective(after, listOf(stored), uris("a" to managedA))

        assertSame(managedA, result.single().displayArtworkUri)
        // Display only: the stored assignment keeps its key and descriptor.
        assertEquals(keyOf(before), stored.albumKey)
    }

    @Test fun aDifferentAlbumInTheFolderOfASavedAlbumDoesNotInheritItsArtwork() {
        val saved = assignment(album, AlbumArtworkSide.FRONT, "a")
        val occupant = listOf(
            song(71, "Music/Artist/Album", album = "Something Else", artist = "Someone Else").copy(albumArtUri = otherEmbedded)
        )
        assertEquals("Same folder, same owner key", saved.albumKey, keyOf(occupant))

        val result = effective(occupant, listOf(saved), uris("a" to managedA))
        assertSame(occupant, result)
        assertSame(otherEmbedded, result.single().displayArtworkUri)
        // Kept dormant: it applies again as soon as the album it was saved for is back.
        assertSame(managedA, effective(album, listOf(saved), uris("a" to managedA)).first().displayArtworkUri)
    }

    @Test fun anAmbiguousAlbumIdentityIsNeverBound() {
        val before = listOf(song(41, "Music/Old/Album", album = "Twin", duration = 1000L))
        val twins = listOf(
            song(41, "Music/A/Album", album = "Twin", duration = 1000L),
            song(41, "Music/B/Album", album = "Twin", duration = 1000L, volume = "sdcard")
        )
        val result = effective(twins, listOf(assignment(before, AlbumArtworkSide.FRONT, "a")), uris("a" to managedA))
        assertSame(twins, result)
    }

    @Test fun conflictingAssignmentsForOneAlbumAreNotApplied() {
        val current = listOf(song(51, "Music/Now/Album", album = "Same", duration = 1000L))
        val first = assignment(listOf(song(51, "Music/One/Album", album = "Same", duration = 1000L)), AlbumArtworkSide.FRONT, "a")
        val second = assignment(listOf(song(51, "Music/Two/Album", album = "Same", duration = 1000L)), AlbumArtworkSide.FRONT, "b")
        assertSame(current, effective(current, listOf(first, second), uris("a" to managedA, "b" to managedB)))

        // The album's own assignment always wins over one bound by weaker evidence.
        val own = assignment(current, AlbumArtworkSide.FRONT, "own")
        val ownUri = mock(Uri::class.java)
        val result = effective(current, listOf(first, own), uris("a" to managedA, "own" to ownUri))
        assertSame(ownUri, result.single().displayArtworkUri)
    }

    @Test fun replacementAndRemovalRefreshTheSongsAndKeepTheirFileArtwork() {
        val assigned = effective(library, listOf(assignment(album, AlbumArtworkSide.FRONT, "a")), uris("a" to managedA))
        val replaced = effective(assigned, listOf(assignment(album, AlbumArtworkSide.FRONT, "b")), uris("b" to managedB))
        assertNotSame(assigned, replaced)
        assertSame(managedB, replaced.first().displayArtworkUri)
        assertTrue("A changed song is a new value, so playback refreshes it", assigned.first() != replaced.first())

        val removed = effective(replaced, emptyList(), uris())
        removed.forEachIndexed { index, song ->
            assertNull(song.managedAlbumArtworkUri)
            assertSame(library[index].albumArtUri, song.displayArtworkUri)
            assertEquals(library[index], song)
        }

        // Unchanged artwork does not produce a new list (no publication churn).
        assertSame(assigned, effective(assigned, listOf(assignment(album, AlbumArtworkSide.FRONT, "a")), uris("a" to managedA)))
    }

    @Test fun everyReplacementHasItsOwnCacheIdentityAndSidesNeverShareOne() {
        val first = assignment(album, AlbumArtworkSide.FRONT, "a").visualAssetIdentity()
        val replacement = assignment(album, AlbumArtworkSide.FRONT, "b").visualAssetIdentity()
        val back = assignment(album, AlbumArtworkSide.BACK, "a").visualAssetIdentity()
        VisualAssetVariant.entries.forEach { variant ->
            assertNotEquals(first.cacheKey(variant), replacement.cacheKey(variant))
            assertNotEquals(first.cacheKey(variant), back.cacheKey(variant))
        }
    }

    @Test fun libraryDataOverlayCoversVisibleAndReferenceSongs() {
        val hidden = song(61, "Hidden/Folder", album = "Hidden")
        val data = MusicLibraryData(songs = library, libraryFolders = emptyList(), referenceSongs = library + hidden)
        val managed = managedFrontArtworkByMembership(data.songs, listOf(assignment(album, AlbumArtworkSide.FRONT, "a")), uris("a" to managedA))

        val effective = data.withManagedAlbumArtwork(managed)

        assertSame(managedA, effective.songs.first().displayArtworkUri)
        assertSame(managedA, effective.referenceSongs.first().displayArtworkUri)
        assertNull(effective.referenceSongs.last().managedAlbumArtworkUri)
        assertSame(data, data.withManagedAlbumArtwork(emptyMap()))
    }
}
