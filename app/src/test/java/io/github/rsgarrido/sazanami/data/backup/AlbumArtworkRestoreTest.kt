package io.github.rsgarrido.sazanami.data.backup

import io.github.rsgarrido.sazanami.data.AlbumArtworkAssetLeases
import io.github.rsgarrido.sazanami.data.AlbumArtworkAssignment
import io.github.rsgarrido.sazanami.data.AlbumArtworkFixtures.identityOf
import io.github.rsgarrido.sazanami.data.AlbumArtworkFixtures.song
import io.github.rsgarrido.sazanami.data.AlbumArtworkIdentity
import io.github.rsgarrido.sazanami.data.AlbumArtworkSide
import io.github.rsgarrido.sazanami.data.AlbumArtworkSide.BACK
import io.github.rsgarrido.sazanami.data.AlbumArtworkSide.FRONT
import io.github.rsgarrido.sazanami.data.SavedAlbumArtworkProvenance
import io.github.rsgarrido.sazanami.data.SavedAlbumArtworkProvenanceFixtures.provenance
import io.github.rsgarrido.sazanami.data.SavedAlbumArtworkProvenanceFixtures.synthetic
import io.github.rsgarrido.sazanami.data.local.AlbumArtworkAssignmentEntity
import io.github.rsgarrido.sazanami.data.toDomain
import io.github.rsgarrido.sazanami.data.toEntity
import java.io.IOException
import java.util.Collections
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

/** Staging a restore's album artwork before its transaction, and releasing assets around it. */
class AlbumArtworkRestoreTest {
    private val album = identityOf(listOf(song(1, "Music/Artist/Album"), song(2, "Music/Artist/Album")))
    // The same songs as each other (same titles, artist, album and durations), in other folders.
    private val moved = identityOf(listOf(song(1, "Music/Moved/Album", duration = 180_001L), song(2, "Music/Moved/Album", duration = 180_002L)))
    private val formerLocation = identityOf(listOf(song(1, "Music/Before/Album", duration = 180_001L), song(2, "Music/Before/Album", duration = 180_002L)))
    private val absent = identityOf(listOf(song(5, "Music/Gone/Record", album = "Record"), song(6, "Music/Gone/Record", album = "Record")))
    private val leases = AlbumArtworkAssetLeases

    /** Asset files as "SIDE:ownerKey:reference"; the test decides which writes fail. */
    private class Assets : AlbumArtworkRestoreAssets {
        val files: MutableSet<String> = Collections.synchronizedSet(linkedSetOf())
        val deleted: MutableList<String> = Collections.synchronizedList(mutableListOf())
        var deleteFails = false
        private var next = 0

        override fun newReference(side: AlbumArtworkSide, ownerKey: String): String = "restored-${++next}.image"

        override fun restore(side: AlbumArtworkSide, ownerKey: String, reference: String, thumbnail: ByteArray, display: ByteArray) {
            if (thumbnail.contentEquals(BROKEN)) throw IOException("not an image")
            files += "${side.name}:$ownerKey:$reference"
        }

        override fun delete(side: AlbumArtworkSide, ownerKey: String, reference: String) {
            if (deleteFails) throw IOException("busy")
            deleted += "${side.name}:$ownerKey:$reference"
            files -= "${side.name}:$ownerKey:$reference"
        }
    }

    private val assets = Assets()

    private fun entry(
        identity: AlbumArtworkIdentity,
        side: AlbumArtworkSide,
        reference: String,
        provenance: SavedAlbumArtworkProvenance? = null
    ) = checkNotNull(
        AlbumArtworkBackup.metadataFor(AlbumArtworkAssignment(identity.ownerKey, side, reference, 1L, identity.descriptor, provenance))
    )

    private fun backup(vararg payloads: Pair<BackupVisualAsset, ByteArray>, extra: List<BackupVisualAsset> = emptyList()) = AppBackup(
        createdAt = 1L,
        canonicalListeningHistory = BackupListeningHistoryV2(),
        visualAssets = payloads.map { it.first } + extra,
        visualAssetPayloads = payloads.map { (metadata, bytes) -> BackupVisualAssetPayload(metadata, bytes, bytes) }
    )

    @Test
    fun appliedSidesAreStagedForTheCurrentAlbumAndDormantOnesAsRecorded() = runBlocking {
        val second = identityOf(listOf(song(20, "Music/Second/Disc", album = "Second"), song(21, "Music/Second/Disc", album = "Second")))
        val staged = AlbumArtworkRestore.prepare(
            backup(
                entry(formerLocation, FRONT, "f.image") to IMAGE,
                entry(second, BACK, "b.image") to IMAGE,
                entry(absent, FRONT, "gone.image") to IMAGE
            ),
            library = listOf(moved, second),
            assets = assets,
            now = { 9L }
        )
        val rows = staged.rows.associateBy { it.albumKey to it.side }
        // Restored for the album where it is now, with its current identity.
        assertEquals(moved.descriptor.folderLocations.single(), rows.getValue(moved.ownerKey to "FRONT").folderLocations)
        assertEquals(9L, rows.getValue(moved.ownerKey to "FRONT").updatedAt)
        assertEquals(second.ownerKey, rows.getValue(second.ownerKey to "BACK").albumKey)
        // Kept, as recorded, for an album that is not in the library.
        assertEquals(absent.ownerKey, rows.getValue(absent.ownerKey to "FRONT").albumKey)
        assertEquals(AlbumArtworkRestoreCounts(restored = 2, dormant = 1), staged.counts)
        assertTrue("Fresh references only", staged.rows.none { it.assetReference in setOf("f.image", "b.image", "gone.image") })
        assertEquals(3, assets.files.size)
        staged.rows.forEach { assertTrue(leases.isLeased(it.assetReference)) }
        staged.releaseLeases()
        staged.rows.forEach { assertFalse(leases.isLeased(it.assetReference)) }
    }

    @Test
    fun anImageThatCannotBeWrittenIsCountedAndLeavesNothingBehind() = runBlocking {
        val staged = AlbumArtworkRestore.prepare(
            backup(entry(album, FRONT, "f.image") to BROKEN, entry(album, BACK, "b.image") to IMAGE),
            library = listOf(album),
            assets = assets
        )
        assertEquals(AlbumArtworkRestoreCounts(restored = 1, unreadable = 1), staged.counts)
        assertEquals(listOf("BACK"), staged.rows.map { it.side })
        assertEquals(listOf("FRONT:${album.ownerKey}:restored-1.image"), assets.deleted)
        assertFalse(leases.isLeased("restored-1.image"))
        staged.releaseLeases()
    }

    @Test
    fun missingInvalidAndIncompatibleEntriesAreCountedSeparately() = runBlocking {
        val noImages = entry(album, BACK, "nothing.image")
        val impostor = identityOf(listOf(song(1, "Music/Artist/Album", album = "Other", artist = "Else", title = "X"), song(2, "Music/Artist/Album", album = "Other", artist = "Else", title = "Y")))
        val staged = AlbumArtworkRestore.prepare(
            backup(
                entry(album, FRONT, "f.image") to IMAGE,
                entry(album, FRONT, "f.image").copy(ownerKey = "album_" + "1".repeat(64)) to IMAGE,
                extra = listOf(noImages)
            ),
            library = listOf(impostor),
            assets = assets
        )
        // A different album in its folder: kept dormant as recorded, never restored for that album.
        assertEquals(AlbumArtworkRestoreCounts(dormant = 1, unreadable = 2), staged.counts)
        val kept = staged.rows.single()
        assertEquals(album.ownerKey, kept.albumKey)
        assertEquals(album.descriptor.normalizedTitle, kept.normalizedTitle)
        assertEquals(1, assets.files.size)
        staged.releaseLeases()
    }

    @Test
    fun activeAndDormantRowsKeepTheirOwnProvenance() = runBlocking {
        val staged = AlbumArtworkRestore.prepare(
            backup(
                // Restored for the album where it is now; what the image is does not change.
                entry(formerLocation, FRONT, "f.image", provenance()) to IMAGE,
                entry(formerLocation, BACK, "b.image") to IMAGE,
                entry(absent, BACK, "gone.image", provenance(types = emptyList(), comment = null)) to IMAGE
            ),
            library = listOf(moved),
            assets = assets,
            now = { 9L }
        )
        assertEquals(AlbumArtworkRestoreCounts(restored = 2, dormant = 1), staged.counts)
        val rows = staged.rows.map { checkNotNull(it.toDomain()) }.associateBy { it.albumKey to it.side }
        assertEquals(provenance(), rows.getValue(moved.ownerKey to FRONT).provenance)
        val manual = rows.getValue(moved.ownerKey to BACK)
        assertNull(manual.provenance)
        assertFalse(manual.isFromOnlineSource)
        assertEquals(provenance(types = emptyList(), comment = null), rows.getValue(absent.ownerKey to BACK).provenance)
        staged.releaseLeases()
    }

    @Test
    fun artworkLeftOutForItsProvenanceIsNeverStaged() = runBlocking {
        val damaged = entry(album, BACK, "b.image", provenance()).let { online ->
            online.copy(albumArtworkProvenance = online.albumArtworkProvenance!!.copy(payload = "{}"))
        }
        val source = backup(entry(album, FRONT, "f.image", synthetic()) to IMAGE, damaged to IMAGE)

        // As in release and benchmark builds.
        val release = AlbumArtworkRestore.prepare(source, listOf(album), assets, restoresSynthetic = false)
        assertEquals(AlbumArtworkRestoreCounts(unreadableProvenance = 1, synthetic = 1), release.counts)
        assertTrue(release.rows.isEmpty() && assets.files.isEmpty())
        assertFalse("No reference was ever leased", leases.isLeased("restored-1.image"))

        val debug = AlbumArtworkRestore.prepare(source, listOf(album), assets, restoresSynthetic = true)
        assertEquals(AlbumArtworkRestoreCounts(restored = 1, unreadableProvenance = 1), debug.counts)
        assertEquals(synthetic(), debug.rows.single().toDomain()!!.provenance)
        debug.releaseLeases()
    }

    @Test
    fun aFailedRestoreOfOnlineArtworkLeavesNothingBehind() = runBlocking {
        val staged = AlbumArtworkRestore.prepare(
            backup(entry(album, FRONT, "f.image", provenance()) to IMAGE, entry(absent, BACK, "b.image", provenance()) to IMAGE),
            listOf(album),
            assets
        )
        assertEquals(2, assets.files.size)
        staged.discardUncommitted { emptySet() }
        assertTrue(assets.files.isEmpty())
        staged.rows.forEach { assertFalse(leases.isLeased(it.assetReference)) }
    }

    @Test
    fun aCancelledStagingDeletesEverythingItWroteAndReleasesItsLeases() = runBlocking {
        val many = (1..3).map { index ->
            val identity = identityOf(listOf(song(index * 10L, "Music/A$index/Album"), song(index * 10L + 1, "Music/A$index/Album")))
            entry(identity, FRONT, "f$index.image") to IMAGE
        }
        lateinit var job: Job
        val cancelling = object : AlbumArtworkRestoreAssets by assets {
            override fun restore(side: AlbumArtworkSide, ownerKey: String, reference: String, thumbnail: ByteArray, display: ByteArray) {
                assets.restore(side, ownerKey, reference, thumbnail, display)
                // The restore is cancelled after two assets were written.
                if (assets.files.size == 2) job.cancel()
            }
        }
        job = launch { AlbumArtworkRestore.prepare(backup(*many.toTypedArray()), emptyList(), cancelling) }
        job.join()
        assertTrue(job.isCancelled)
        assertTrue("Every asset it wrote is deleted", assets.files.isEmpty())
        assertEquals(2, assets.deleted.size)
        (1..3).forEach { assertFalse(leases.isLeased("restored-$it.image")) }
    }

    @Test
    fun aStagingFailureMidwayDeletesOnlyWhatItWrote() = runBlocking {
        assets.files += "FRONT:${album.ownerKey}:unrelated.image"
        val failing = object : AlbumArtworkRestoreAssets by assets {
            override fun newReference(side: AlbumArtworkSide, ownerKey: String): String {
                val reference = assets.newReference(side, ownerKey)
                if (reference == "restored-2.image") throw IllegalStateException("storage gone")
                return reference
            }
        }
        val other = identityOf(listOf(song(30, "Music/Other/Thing", album = "Thing"), song(31, "Music/Other/Thing", album = "Thing")))
        assertThrows(IllegalStateException::class.java) {
            runBlocking {
                AlbumArtworkRestore.prepare(
                    backup(entry(album, FRONT, "f.image") to IMAGE, entry(other, FRONT, "o.image") to IMAGE),
                    listOf(album, other),
                    failing
                )
            }
        }
        assertEquals(setOf("FRONT:${album.ownerKey}:unrelated.image"), assets.files.toSet())
        assertFalse(leases.isLeased("restored-1.image"))
    }

    @Test
    fun aFailedTransactionDiscardsOnlyNewAssetsNoCommittedRowUses() = runBlocking {
        assets.files += "FRONT:${album.ownerKey}:previous.image"
        val staged = AlbumArtworkRestore.prepare(
            backup(entry(album, FRONT, "f.image") to IMAGE, entry(album, BACK, "b.image") to IMAGE),
            listOf(album),
            assets
        )
        // Suppose the transaction did commit the back row before the failure surfaced.
        val committedBack = staged.rows.single { it.side == "BACK" }.assetReference
        staged.discardUncommitted { setOf("previous.image", committedBack) }
        assertEquals(
            setOf("FRONT:${album.ownerKey}:previous.image", "BACK:${album.ownerKey}:$committedBack"),
            assets.files.toSet()
        )
        staged.rows.forEach { assertFalse(leases.isLeased(it.assetReference)) }
    }

    @Test
    fun whenStoredRowsCannotBeReadNothingIsDiscarded() = runBlocking {
        val staged = AlbumArtworkRestore.prepare(backup(entry(album, FRONT, "f.image") to IMAGE), listOf(album), assets)
        staged.discardUncommitted { null }
        assertEquals(1, assets.files.size)
        assertFalse(leases.isLeased(staged.rows.single().assetReference))
    }

    @Test
    fun replacedAssetsAreReleasedAfterTheCommitExceptUnknownSides() = runBlocking {
        val previous = listOf(
            row(album, FRONT, "old-front.image"),
            row(album, BACK, "old-back.image"),
            row(absent, FRONT, "old-dormant.image"),
            row(album, FRONT, "future.image").copy(side = "SPINE")
        )
        val failed = AlbumArtworkRestore.releaseReplaced(previous, restoredReferences = setOf("kept.image"), assets = assets)
        assertEquals(0, failed)
        assertEquals(
            listOf(
                "FRONT:${album.ownerKey}:old-front.image",
                "BACK:${album.ownerKey}:old-back.image",
                "FRONT:${absent.ownerKey}:old-dormant.image"
            ),
            assets.deleted
        )
    }

    @Test
    fun aFailedDeletionOfAReplacedAssetIsCountedNotThrown() = runBlocking {
        assets.deleteFails = true
        assertEquals(1, AlbumArtworkRestore.releaseReplaced(listOf(row(album, FRONT, "old.image")), emptySet(), assets))
    }

    private fun row(identity: AlbumArtworkIdentity, side: AlbumArtworkSide, reference: String): AlbumArtworkAssignmentEntity =
        AlbumArtworkAssignment(identity.ownerKey, side, reference, 1L, identity.descriptor).toEntity()

    private companion object {
        val IMAGE = byteArrayOf(1, 2, 3)
        val BROKEN = byteArrayOf(0)
    }
}
