package io.github.rsgarrido.sazanami.data.backup

import android.net.Uri
import io.github.rsgarrido.sazanami.data.AlbumArtworkAssetLeases
import io.github.rsgarrido.sazanami.data.AlbumArtworkAssignment
import io.github.rsgarrido.sazanami.data.AlbumArtworkBindings
import io.github.rsgarrido.sazanami.data.AlbumArtworkFixtures.identities
import io.github.rsgarrido.sazanami.data.AlbumArtworkFixtures.identityOf
import io.github.rsgarrido.sazanami.data.AlbumArtworkFixtures.song
import io.github.rsgarrido.sazanami.data.AlbumArtworkIdentity
import io.github.rsgarrido.sazanami.data.AlbumArtworkManagementPlanner
import io.github.rsgarrido.sazanami.data.AlbumArtworkCompatibility
import io.github.rsgarrido.sazanami.data.AlbumArtworkRemovalResult
import io.github.rsgarrido.sazanami.data.AlbumArtworkRepository
import io.github.rsgarrido.sazanami.data.AlbumArtworkSide
import io.github.rsgarrido.sazanami.data.AlbumArtworkSide.BACK
import io.github.rsgarrido.sazanami.data.AlbumArtworkSide.FRONT
import io.github.rsgarrido.sazanami.data.FakeAlbumArtworkStorage
import io.github.rsgarrido.sazanami.data.appliedAlbumArtworkAssignments
import io.github.rsgarrido.sazanami.data.managedFrontArtworkByMembership
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test
import org.mockito.Mockito.mock

/**
 * Album artwork restored while the library is not known yet, then the library loads: the
 * assignments stay dormant until a compatible album is identified, and a completely different
 * album now in the old folder never inherits them. Resolution, management and removal agree.
 */
class AlbumArtworkRestoredBeforeLibraryTest {
    private val folder = "Music/Artist/Album"
    private val saved = listOf(song(1, folder), song(2, folder))
    private val original = identityOf(saved)
    private val elsewhere = listOf(song(7, "Music/Elsewhere/Record", album = "Record", artist = "Elsewhere"))

    // A completely different album that now occupies the saved album's folder.
    private val different = listOf(
        song(31, folder, album = "Another Album", artist = "Someone Else", title = "Other 1"),
        song(32, folder, album = "Another Album", artist = "Someone Else", title = "Other 2")
    )

    private val storage = FakeAlbumArtworkStorage()
    private val repository = AlbumArtworkRepository(storage, storage)
    private val managed = mock(Uri::class.java)

    private class Assets : AlbumArtworkRestoreAssets {
        val files = linkedSetOf<String>()
        private var next = 0
        override fun newReference(side: AlbumArtworkSide, ownerKey: String): String = "restored-${++next}.image"
        override fun restore(side: AlbumArtworkSide, ownerKey: String, reference: String, thumbnail: ByteArray, display: ByteArray) {
            files += reference
        }
        override fun delete(side: AlbumArtworkSide, ownerKey: String, reference: String) {
            files -= reference
        }
    }

    private val assets = Assets()

    private fun entry(identity: AlbumArtworkIdentity, side: AlbumArtworkSide) = checkNotNull(
        AlbumArtworkBackup.metadataFor(AlbumArtworkAssignment(identity.ownerKey, side, "${side.name}.image", 1L, identity.descriptor))
    )

    /** Restores front and back of the saved album with no library known, as at an early restore. */
    private fun restoreBeforeLibraryLoads(vararg sides: AlbumArtworkSide): List<AlbumArtworkAssignment> = runBlocking {
        val payloads = sides.map { side -> BackupVisualAssetPayload(entry(original, side), IMAGE, IMAGE) }
        val backup = AppBackup(
            createdAt = 1L,
            canonicalListeningHistory = BackupListeningHistoryV2(),
            visualAssets = payloads.map(BackupVisualAssetPayload::metadata),
            visualAssetPayloads = payloads
        )
        val staged = AlbumArtworkRestore.prepare(backup, library = emptyList(), assets = assets)
        assertEquals(AlbumArtworkRestoreCounts(dormant = sides.size), staged.counts)
        staged.rows.forEach { storage.upsert(it) }
        staged.releaseLeases()
        repository.getAll().also { rows ->
            assertEquals(sides.size, rows.size)
            rows.forEach { row ->
                assertEquals("Kept under the album it was saved for", original.ownerKey, row.albumKey)
                assertEquals(original.descriptor, row.descriptor)
                assertFalse(AlbumArtworkAssetLeases.isLeased(row.assetReference))
            }
        }
    }

    @Test
    fun whenTheSavedAlbumIsDiscoveredBothSidesApply() {
        val rows = restoreBeforeLibraryLoads(FRONT, BACK)
        val library = saved + elsewhere
        val sides = appliedAlbumArtworkAssignments(original.ownerKey, rows, identities(library))
        assertEquals(setOf(FRONT, BACK), sides.keys)

        val front = managedFrontArtworkByMembership(library, rows) { managed }
        assertEquals("Only the saved album's two songs", 2, front.size)
        front.values.forEach { assertSame(managed, it) }
        assertTrue(AlbumArtworkManagementPlanner.plan(original, BACK, rows, identities(library)).hasManagedArtwork)
    }

    @Test
    fun whenADifferentAlbumOccupiesTheOldFolderNothingIsInheritedAndTheArtworkIsKept() = runBlocking {
        val rows = restoreBeforeLibraryLoads(FRONT, BACK)
        val library = different + elsewhere
        val occupant = identityOf(different)
        assertEquals("Same folder, same owner key", original.ownerKey, occupant.ownerKey)

        AlbumArtworkSide.entries.forEach { side ->
            assertTrue(AlbumArtworkBindings.bind(side, rows, identities(library)).isEmpty())
            val plan = AlbumArtworkManagementPlanner.plan(occupant, side, rows, identities(library))
            assertFalse("Nothing to show or remove for the album now there", plan.hasManagedArtwork)
            assertTrue(plan.superseded.isEmpty())
        }
        assertTrue(appliedAlbumArtworkAssignments(occupant.ownerKey, rows, identities(library)).isEmpty())
        assertTrue(managedFrontArtworkByMembership(library, rows) { managed }.isEmpty())

        // Even a stale removal for the album now there does not take the dormant artwork away.
        val removal = repository.removeApplied(
            albumKey = occupant.ownerKey,
            side = FRONT,
            supersede = emptyList(),
            restoreEpoch = storage.epoch,
            ownApplies = { own -> AlbumArtworkCompatibility.appliesTo(own, occupant) }
        )
        assertEquals(AlbumArtworkRemovalResult.Removed(emptyList()), removal)
        assertEquals(rows.toSet(), repository.getAll().toSet())
        assertEquals("Their images are kept too", 2, assets.files.size)

        // When the saved album comes back to its folder, the same rows apply again.
        assertEquals(setOf(FRONT, BACK), appliedAlbumArtworkAssignments(original.ownerKey, rows, identities(saved)).keys)
    }

    @Test
    fun aDifferentAlbumByTheSameArtistInTheOldFolderDoesNotInheritTheArtwork() = runBlocking {
        val rows = restoreBeforeLibraryLoads(FRONT, BACK)
        // Same folder, same album artist ("Artist"), but another album with other tracks.
        val sameArtist = listOf(
            song(41, folder, album = "Second Album", title = "New 1"),
            song(42, folder, album = "Second Album", title = "New 2")
        )
        val occupant = identityOf(sameArtist)
        assertEquals(original.ownerKey, occupant.ownerKey)
        assertEquals(original.descriptor.normalizedAlbumArtist, occupant.descriptor.normalizedAlbumArtist)
        val library = identities(sameArtist + elsewhere)

        AlbumArtworkSide.entries.forEach { side ->
            assertTrue(AlbumArtworkBindings.bind(side, rows, library).isEmpty())
            assertFalse(AlbumArtworkManagementPlanner.plan(occupant, side, rows, library).hasManagedArtwork)
        }
        assertTrue(managedFrontArtworkByMembership(sameArtist + elsewhere, rows) { managed }.isEmpty())
        // Kept dormant, with its images.
        assertEquals(rows.toSet(), repository.getAll().toSet())
        assertEquals(2, assets.files.size)
    }

    @Test
    fun legitimateMetadataEditsAndMovesStillReceiveTheRestoredArtwork() {
        val rows = restoreBeforeLibraryLoads(FRONT, BACK)

        // Retitled in place (the same tracks under a new album title): still the same album.
        val retitled = saved.map { it.copy(album = "Album (Deluxe)") }
        assertEquals(setOf(FRONT, BACK), appliedAlbumArtworkAssignments(original.ownerKey, rows, identities(retitled + elsewhere)).keys)

        // Tracks edited under the same album title: still the same album.
        val editedTracks = saved.mapIndexed { index, song -> song.copy(title = "Edited $index") }
        assertEquals(setOf(FRONT, BACK), appliedAlbumArtworkAssignments(original.ownerKey, rows, identities(editedTracks + elsewhere)).keys)

        // Moved to another folder with the same songs: rebinds by content.
        val moved = listOf(song(1, "Music/Moved/Album"), song(2, "Music/Moved/Album"))
        val movedIdentity = identityOf(moved)
        val sides = appliedAlbumArtworkAssignments(movedIdentity.ownerKey, rows, identities(moved + elsewhere))
        assertEquals(setOf(FRONT, BACK), sides.keys)
    }

    @Test
    fun frontAndBackStayIndependent() = runBlocking {
        // Only the front was saved; the album now in the folder has a back of its own.
        val rows = restoreBeforeLibraryLoads(FRONT)
        val occupant = identityOf(different)
        val ownBack = AlbumArtworkAssignment(occupant.ownerKey, BACK, "own-back.image", 2L, occupant.descriptor)
        repository.upsert(ownBack)
        val all = repository.getAll()
        val library = identities(different + elsewhere)

        assertNull(AlbumArtworkBindings.bind(FRONT, all, library)[occupant.ownerKey])
        assertEquals(ownBack, AlbumArtworkBindings.bind(BACK, all, library)[occupant.ownerKey])
        assertNotNull("The dormant front is kept", all.singleOrNull { it.side == FRONT && it in rows })
    }

    private companion object {
        val IMAGE = byteArrayOf(1, 2, 3)
    }
}
