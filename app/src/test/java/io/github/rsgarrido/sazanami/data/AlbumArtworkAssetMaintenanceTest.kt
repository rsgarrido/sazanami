package io.github.rsgarrido.sazanami.data

import io.github.rsgarrido.sazanami.data.visual.VisualAssetOwnerType
import java.io.File
import java.io.IOException
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

/** Orphan cleanup of app-managed album artwork: conservative about everything it is not sure of. */
class AlbumArtworkAssetMaintenanceTest {
    @get:Rule val temporary = TemporaryFolder()

    private val now = 100L * DAY
    private val old = now - DAY
    private val ownerKey = AlbumArtworkIdentities.ownerKeyFor(listOf("rel:external_primary|Music/Album"))
    private val otherOwnerKey = AlbumArtworkIdentities.ownerKeyFor(listOf("rel:external_primary|Music/Other"))
    private val root: File by lazy { temporary.newFolder("visual_assets") }

    private fun reference(type: VisualAssetOwnerType, key: String = ownerKey, n: Int) = "${type.cacheNamespace}-$key-$n.image"

    /** An asset directory with both variants, last modified at [modified]. */
    private fun asset(type: VisualAssetOwnerType, key: String, name: String, modified: Long = old): File {
        val directory = File(File(File(root, type.cacheNamespace), key), name)
        directory.mkdirs()
        listOf("thumbnail.webp", "display.webp").forEach { File(directory, it).apply { writeBytes(byteArrayOf(1)); setLastModified(modified) } }
        directory.setLastModified(modified)
        return directory
    }

    private fun maintenance(
        stored: suspend () -> Set<String>,
        delete: (File) -> Boolean = { it.deleteRecursively() }
    ) = AlbumArtworkAssetMaintenance(
        visualAssetRoot = root,
        storedReferences = stored,
        now = { now },
        minimumAgeMillis = DAY / 2,
        deleteDirectory = delete,
        warn = { _, _ -> }
    )

    @Test
    fun onlyOldUnassignedAlbumArtworkIsDeleted() = runBlocking {
        val front = VisualAssetOwnerType.ALBUM_FRONT_ARTWORK
        val back = VisualAssetOwnerType.ALBUM_BACK_ARTWORK
        val active = asset(front, ownerKey, reference(front, n = 1))
        val dormant = asset(back, otherOwnerKey, reference(back, otherOwnerKey, 2))
        val orphanFront = asset(front, ownerKey, reference(front, n = 3))
        val orphanBack = asset(back, ownerKey, reference(back, n = 4))

        val report = maintenance({ setOf(active.name, dormant.name) }).run()

        assertEquals(AlbumArtworkMaintenanceReport(deleted = 2, deferred = 0, failed = 0), report)
        assertTrue("An active assignment's asset is kept", active.isDirectory)
        assertTrue("A dormant assignment's asset is kept", dormant.isDirectory)
        assertFalse(orphanFront.exists())
        assertFalse(orphanBack.exists())
        assertFalse("An emptied owner directory is removed", orphanBack.parentFile!!.exists())
    }

    @Test
    fun anInterruptedStagingDirectoryIsCollectedOnceOld() = runBlocking {
        val front = VisualAssetOwnerType.ALBUM_FRONT_ARTWORK
        val staging = asset(front, ownerKey, ".${reference(front, n = 5)}-123456.tmp")
        val fresh = asset(front, ownerKey, ".${reference(front, n = 6)}-123457.tmp", modified = now)
        val report = maintenance({ emptySet() }).run()
        assertEquals(1, report.deleted)
        assertFalse(staging.exists())
        assertTrue("A staging directory may still be in use", fresh.exists())
    }

    @Test
    fun recentLeasedAndUnknownEntriesAreNeverDeleted() = runBlocking {
        val front = VisualAssetOwnerType.ALBUM_FRONT_ARTWORK
        val recent = asset(front, ownerKey, reference(front, n = 7), modified = now - 1_000L)
        val leased = asset(front, ownerKey, reference(front, n = 8))
        val unknownName = asset(front, ownerKey, "cover.jpg")
        val otherOwnerName = asset(front, ownerKey, reference(front, otherOwnerKey, 9))
        val notAnOwnerKey = asset(front, "Music", reference(front, "Music", 10))
        val wrongNamespace = asset(front, ownerKey, reference(VisualAssetOwnerType.ALBUM_BACK_ARTWORK, n = 11))
        val looseFile = File(File(File(root, front.cacheNamespace), ownerKey), "notes.txt").apply { writeText("x"); setLastModified(old) }
        val artist = asset(VisualAssetOwnerType.ARTIST_IMAGE, "artist_key", "artist-artist_key-1.image")
        val playlist = asset(VisualAssetOwnerType.PLAYLIST_IMAGE, "12", "playlist-12-1.image")

        AlbumArtworkAssetLeases.acquire(leased.name)
        val report = try {
            maintenance({ emptySet() }).run()
        } finally {
            AlbumArtworkAssetLeases.release(leased.name)
        }

        assertEquals(0, report.deleted)
        assertEquals(1, report.deferred)
        listOf(recent, leased, unknownName, otherOwnerName, notAnOwnerKey, wrongNamespace, looseFile, artist, playlist).forEach {
            assertTrue("$it must be kept", it.exists())
        }
    }

    @Test
    fun nothingIsDeletedWhenTheAssignmentsCannotBeRead() = runBlocking {
        val front = VisualAssetOwnerType.ALBUM_FRONT_ARTWORK
        val orphan = asset(front, ownerKey, reference(front, n = 12))
        val report = maintenance({ throw IOException("database unavailable") }).run()
        assertEquals(0, report.deleted)
        assertTrue(orphan.exists())
    }

    @Test
    fun aFailedDeletionIsReportedAndRetriedByALaterPass() = runBlocking {
        val front = VisualAssetOwnerType.ALBUM_FRONT_ARTWORK
        val orphan = asset(front, ownerKey, reference(front, n = 13))
        assertEquals(AlbumArtworkMaintenanceReport(0, 0, 1), maintenance({ emptySet() }, delete = { false }).run())
        assertTrue(orphan.exists())
        assertEquals(1, maintenance({ emptySet() }).run().deleted)
        assertFalse(orphan.exists())
    }

    @Test
    fun aMissingStoreIsNotAnError() = runBlocking {
        assertEquals(AlbumArtworkMaintenanceReport.NOTHING, maintenance({ emptySet() }).run())
    }

    @Test
    fun referencesAreReadOnlyFromNamesThisAppCreates() {
        val front = VisualAssetOwnerType.ALBUM_FRONT_ARTWORK
        val published = reference(front, n = 42)
        assertEquals(published, AlbumArtworkAssetMaintenance.referenceOf(front, ownerKey, published))
        assertEquals(published, AlbumArtworkAssetMaintenance.referenceOf(front, ownerKey, ".$published-987.tmp"))
        assertNull(AlbumArtworkAssetMaintenance.referenceOf(front, otherOwnerKey, published))
        assertNull(AlbumArtworkAssetMaintenance.referenceOf(VisualAssetOwnerType.ALBUM_BACK_ARTWORK, ownerKey, published))
        assertNull(AlbumArtworkAssetMaintenance.referenceOf(front, ownerKey, "$published.bak"))
        assertNull(AlbumArtworkAssetMaintenance.referenceOf(front, ownerKey, ".$published.tmp"))
    }

    @Test
    fun leasesAreCountedPerWriter() {
        val reference = "album-front-lease-test.image"
        AlbumArtworkAssetLeases.acquire(reference)
        AlbumArtworkAssetLeases.acquire(reference)
        AlbumArtworkAssetLeases.release(reference)
        assertTrue(AlbumArtworkAssetLeases.isLeased(reference))
        AlbumArtworkAssetLeases.release(reference)
        assertFalse(AlbumArtworkAssetLeases.isLeased(reference))
    }

    private companion object {
        const val DAY = 24L * 60L * 60L * 1000L
    }
}
