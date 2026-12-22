package io.github.rsgarrido.sazanami.data

import io.github.rsgarrido.sazanami.data.AlbumArtworkFixtures.identityOf
import io.github.rsgarrido.sazanami.data.AlbumArtworkFixtures.song
import io.github.rsgarrido.sazanami.data.AlbumArtworkSide.BACK
import io.github.rsgarrido.sazanami.data.AlbumArtworkSide.FRONT
import io.github.rsgarrido.sazanami.data.visual.VisualAssetReplacementCoordinator
import java.io.IOException
import java.util.Collections
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Changing one side of an album's artwork: every outcome releases exactly one asset of that side
 * (the replaced one after a commit, otherwise the imported one), and nothing of the other side.
 */
class AlbumArtworkChangeTest {
    private val storage = FakeAlbumArtworkStorage()
    private val repository = AlbumArtworkRepository(storage, storage)
    private val replacements = VisualAssetReplacementCoordinator()
    private val album = identityOf(listOf(song(1, "Music/Artist/Album"), song(2, "Music/Artist/Album")))

    /** Asset files by side and reference; deletions are recorded as "SIDE:reference". */
    private inner class Assets : AlbumArtworkAssetStore {
        val files: MutableSet<String> = Collections.synchronizedSet(linkedSetOf())
        val deleted: MutableList<String> = Collections.synchronizedList(mutableListOf())
        var next = 0

        override fun newReference(albumKey: String, side: AlbumArtworkSide): String = "${side.name.lowercase()}-${++next}.image"

        override fun delete(albumKey: String, side: AlbumArtworkSide, reference: String) {
            deleted += "${side.name}:$reference"
            files -= "${side.name}:$reference"
        }

        fun publish(side: AlbumArtworkSide, reference: String) {
            files += "${side.name}:$reference"
        }
    }

    private val assets = Assets()

    private fun existing(side: AlbumArtworkSide, reference: String, updatedAt: Long = 1L) = AlbumArtworkAssignment(
        album.ownerKey, side, reference, updatedAt, album.descriptor
    )

    private fun given(vararg assignments: AlbumArtworkAssignment) = runBlocking {
        assignments.forEach { assignment ->
            repository.upsert(assignment)
            assets.publish(assignment.side, assignment.assetReference)
        }
    }

    private suspend fun change(
        side: AlbumArtworkSide,
        generation: Long = replacements.begin(AlbumArtworkReplacements.key(album.ownerKey, side)),
        guard: () -> Boolean = { true },
        reviewedBaseline: AlbumArtworkBaseline? = null,
        duringImport: suspend (reference: String) -> Unit = {}
    ): AlbumArtworkChangeOutcome = AlbumArtworkChange.replace(
        repository = repository,
        assets = assets,
        replacements = replacements,
        target = album,
        side = side,
        generation = generation,
        importAsset = { reference ->
            assets.publish(side, reference)
            duringImport(reference)
        },
        guard = guard,
        reviewedBaseline = reviewedBaseline,
        now = { 50L },
        ioDispatcher = Dispatchers.Unconfined
    )

    @Test
    fun theFirstFrontArtworkIsAssignedAndNothingIsDeleted() = runBlocking {
        val outcome = change(FRONT)
        assertEquals(AlbumArtworkChangeOutcome.Assigned(existing(FRONT, "front-1.image", 50L), null), outcome)
        assertEquals(existing(FRONT, "front-1.image", 50L), repository.get(album.ownerKey, FRONT))
        assertTrue(assets.deleted.isEmpty())
    }

    @Test
    fun replacingTheFrontDeletesOnlyTheReplacedFrontAssetAfterTheCommit() = runBlocking {
        given(existing(FRONT, "old-front.image"), existing(BACK, "old-back.image"))
        val outcome = change(FRONT) {
            // Not yet committed: the replaced asset is still there.
            assertTrue("FRONT:old-front.image" in assets.files)
        }

        assertEquals(AlbumArtworkChangeOutcome.Assigned(existing(FRONT, "front-1.image", 50L), existing(FRONT, "old-front.image")), outcome)
        assertEquals(listOf("FRONT:old-front.image"), assets.deleted)
        assertEquals(existing(BACK, "old-back.image"), repository.get(album.ownerKey, BACK))
        assertEquals(setOf("BACK:old-back.image", "FRONT:front-1.image"), assets.files.toSet())
    }

    @Test
    fun replacingTheBackNeverReachesTheFront() = runBlocking {
        given(existing(FRONT, "old-front.image"), existing(BACK, "old-back.image"))
        change(BACK)
        assertEquals(listOf("BACK:old-back.image"), assets.deleted)
        assertEquals(existing(FRONT, "old-front.image"), repository.get(album.ownerKey, FRONT))
    }

    @Test
    fun removingOneSideDeletesOnlyThatSidesAsset() = runBlocking {
        given(existing(FRONT, "old-front.image"), existing(BACK, "old-back.image"))
        val removed = AlbumArtworkChange.remove(repository, assets, replacements, album.ownerKey, FRONT, Dispatchers.Unconfined)
        assertEquals(existing(FRONT, "old-front.image"), removed)
        assertEquals(listOf("FRONT:old-front.image"), assets.deleted)
        assertNull(repository.get(album.ownerKey, FRONT))
        assertEquals(existing(BACK, "old-back.image"), repository.get(album.ownerKey, BACK))
        assertNull(AlbumArtworkChange.remove(repository, assets, replacements, album.ownerKey, FRONT, Dispatchers.Unconfined))
    }

    @Test
    fun aLaterChangeOfTheSameSideSupersedesThisOne() = runBlocking {
        given(existing(FRONT, "old-front.image"))
        val outcome = change(FRONT) { replacements.begin(AlbumArtworkReplacements.key(album.ownerKey, FRONT)) }
        assertEquals(AlbumArtworkChangeOutcome.Superseded, outcome)
        assertEquals(existing(FRONT, "old-front.image"), repository.get(album.ownerKey, FRONT))
        assertEquals(listOf("FRONT:front-1.image"), assets.deleted)
    }

    @Test
    fun aRemovalOfTheSameSideDuringTheImportSupersedesThisChange() = runBlocking {
        given(existing(FRONT, "old-front.image"))
        val outcome = change(FRONT) {
            AlbumArtworkChange.remove(repository, assets, replacements, album.ownerKey, FRONT, Dispatchers.Unconfined)
        }
        // The removal changed the row too; either way nothing is assigned and the removal stands.
        assertTrue(outcome is AlbumArtworkChangeOutcome.ChangedConcurrently || outcome == AlbumArtworkChangeOutcome.Superseded)
        assertNull(repository.get(album.ownerKey, FRONT))
        assertEquals(listOf("FRONT:old-front.image", "FRONT:front-1.image"), assets.deleted)
    }

    @Test
    fun aChangeOfTheOtherSideDoesNotSupersedeThisOne() = runBlocking {
        given(existing(FRONT, "old-front.image"), existing(BACK, "old-back.image"))
        val outcome = change(FRONT) {
            replacements.begin(AlbumArtworkReplacements.key(album.ownerKey, BACK))
            AlbumArtworkChange.remove(repository, assets, replacements, album.ownerKey, BACK, Dispatchers.Unconfined)
        }
        assertTrue(outcome is AlbumArtworkChangeOutcome.Assigned)
        assertEquals("front-1.image", repository.get(album.ownerKey, FRONT)!!.assetReference)
        assertEquals(listOf("BACK:old-back.image", "FRONT:old-front.image"), assets.deleted)
    }

    @Test
    fun aConcurrentWriterOfTheSameSideWins() = runBlocking {
        given(existing(FRONT, "old-front.image"))
        val outcome = change(FRONT) {
            // A writer that does not use the shared generations (e.g. a future restore path).
            repository.replace(existing(FRONT, "concurrent.image", 7L))
        }
        assertEquals(AlbumArtworkChangeOutcome.ChangedConcurrently(existing(FRONT, "concurrent.image", 7L)), outcome)
        assertEquals("concurrent.image", repository.get(album.ownerKey, FRONT)!!.assetReference)
        assertEquals(listOf("FRONT:front-1.image"), assets.deleted)
    }

    @Test
    fun aBackupRestoreDuringTheImportWins() = runBlocking {
        given(existing(FRONT, "old-front.image"))
        val outcome = change(FRONT) { storage.epoch = "restored" }
        assertEquals(AlbumArtworkChangeOutcome.BackupRestored, outcome)
        assertEquals(existing(FRONT, "old-front.image"), repository.get(album.ownerKey, FRONT))
        assertEquals(listOf("FRONT:front-1.image"), assets.deleted)
    }

    @Test
    fun theCallersGuardIsCheckedAtTheCommitBoundary() = runBlocking {
        given(existing(FRONT, "old-front.image"))
        val outcome = change(FRONT, guard = { false })
        assertEquals(AlbumArtworkChangeOutcome.Refused, outcome)
        assertEquals(existing(FRONT, "old-front.image"), repository.get(album.ownerKey, FRONT))
        assertEquals(listOf("FRONT:front-1.image"), assets.deleted)
    }

    @Test
    fun aFailedImportDeletesWhateverItPublished() {
        given(existing(FRONT, "old-front.image"))
        assertThrows(IOException::class.java) {
            runBlocking { change(FRONT) { throw IOException("decode failed after publishing") } }
        }
        assertEquals(listOf("FRONT:front-1.image"), assets.deleted)
        assertEquals(setOf("FRONT:old-front.image"), assets.files.toSet())
        assertEquals(existing(FRONT, "old-front.image"), runBlocking { repository.get(album.ownerKey, FRONT) })
    }

    @Test
    fun aFailedCommitDeletesOnlyTheImportedAsset() {
        given(existing(FRONT, "old-front.image"))
        val failing = object : AlbumArtworkTransactions by storage {
            override suspend fun <T> inTransaction(block: suspend () -> T): T {
                // The baseline read succeeds; the commit's transaction fails.
                if (storage.transactions++ > 0) throw IOException("disk full")
                return block()
            }
        }
        storage.transactions = 0
        assertThrows(IOException::class.java) {
            runBlocking {
                AlbumArtworkChange.replace(
                    AlbumArtworkRepository(storage, failing), assets, replacements, album, FRONT,
                    replacements.begin(AlbumArtworkReplacements.key(album.ownerKey, FRONT)),
                    importAsset = { assets.publish(FRONT, it) }, ioDispatcher = Dispatchers.Unconfined
                )
            }
        }
        assertEquals(listOf("FRONT:front-1.image"), assets.deleted)
        assertEquals("old-front.image", runBlocking { repository.get(album.ownerKey, FRONT) }!!.assetReference)
    }

    @Test
    fun aChangeCancelledDuringTheImportCommitsNothingAndDeletesItsAsset() = runBlocking {
        given(existing(FRONT, "old-front.image"))
        val started = CompletableDeferred<Unit>()
        val running = async {
            change(FRONT) {
                started.complete(Unit)
                CompletableDeferred<Unit>().await() // Imports until cancelled.
            }
        }
        started.await()
        running.cancel()
        assertTrue(runCatching { running.await() }.exceptionOrNull() is CancellationException)

        assertEquals(existing(FRONT, "old-front.image"), repository.get(album.ownerKey, FRONT))
        assertEquals(listOf("FRONT:front-1.image"), assets.deleted)
        assertEquals(setOf("FRONT:old-front.image"), assets.files.toSet())
    }

    @Test
    fun aChangeCancelledAtTheCommitBoundaryCommitsNothingAndDeletesItsAsset() = runBlocking {
        given(existing(FRONT, "old-front.image"))
        lateinit var running: Deferred<AlbumArtworkChangeOutcome>
        val cancelling = object : AlbumArtworkTransactions by storage {
            override suspend fun <T> inTransaction(block: suspend () -> T): T {
                // The commit's transaction starts after the caller was cancelled, before the write.
                if (storage.transactions++ > 0) running.cancel()
                return block()
            }
        }
        storage.transactions = 0
        running = async(start = CoroutineStart.LAZY) {
            AlbumArtworkChange.replace(
                AlbumArtworkRepository(storage, cancelling), assets, replacements, album, FRONT,
                replacements.begin(AlbumArtworkReplacements.key(album.ownerKey, FRONT)),
                importAsset = { assets.publish(FRONT, it) }, ioDispatcher = Dispatchers.Unconfined
            )
        }
        running.start()
        assertTrue(runCatching { running.await() }.exceptionOrNull() is CancellationException)

        assertEquals(existing(FRONT, "old-front.image"), repository.get(album.ownerKey, FRONT))
        assertEquals(listOf("FRONT:front-1.image"), assets.deleted)
    }

    @Test
    fun aChangeCancelledAfterItsCommitIsReportedAsAssigned() = runBlocking {
        given(existing(FRONT, "old-front.image"))
        lateinit var running: Deferred<Unit>
        var outcome: AlbumArtworkChangeOutcome? = null
        val cancelledAfterWrite = object : AlbumArtworkTransactions by storage {
            override suspend fun <T> inTransaction(block: suspend () -> T): T {
                val result = block()
                // The write has happened; the caller is cancelled before the transaction returns.
                if (storage.transactions++ > 0) running.cancel()
                return result
            }
        }
        storage.transactions = 0
        running = async(start = CoroutineStart.LAZY) {
            outcome = AlbumArtworkChange.replace(
                AlbumArtworkRepository(storage, cancelledAfterWrite), assets, replacements, album, FRONT,
                replacements.begin(AlbumArtworkReplacements.key(album.ownerKey, FRONT)),
                importAsset = { assets.publish(FRONT, it) }, now = { 50L }, ioDispatcher = Dispatchers.Unconfined
            )
        }
        running.start()
        running.join()

        assertEquals(AlbumArtworkChangeOutcome.Assigned(existing(FRONT, "front-1.image", 50L), existing(FRONT, "old-front.image")), outcome)
        assertEquals("front-1.image", repository.get(album.ownerKey, FRONT)!!.assetReference)
        // The committed asset is kept; only the replaced one is released.
        assertEquals(listOf("FRONT:old-front.image"), assets.deleted)
    }

    @Test
    fun aReviewedBaselineIsUsedInPlaceOfAFreshOne() = runBlocking {
        given(existing(FRONT, "old-front.image"))
        val reviewed = repository.readForReview(album.ownerKey, FRONT).baseline
        assertTrue(change(FRONT, reviewedBaseline = reviewed) is AlbumArtworkChangeOutcome.Assigned)

        // The same review again: the side now shows something else, so nothing is even imported.
        val current = existing(FRONT, "front-1.image", 50L)
        var imports = 0
        assertEquals(AlbumArtworkChangeOutcome.ChangedConcurrently(current), change(FRONT, reviewedBaseline = reviewed) { imports++ })
        val before = repository.readForReview(album.ownerKey, FRONT).baseline
        storage.epoch = "restored"
        assertEquals(AlbumArtworkChangeOutcome.BackupRestored, change(FRONT, reviewedBaseline = before) { imports++ })
        assertEquals(0, imports)
        assertEquals(current, repository.get(album.ownerKey, FRONT))
        assertEquals(listOf("FRONT:old-front.image"), assets.deleted)
    }

    @Test
    fun aReviewedBaselineOfTheOtherSideIsRefused() {
        val back = runBlocking { repository.readForReview(album.ownerKey, BACK).baseline }
        assertThrows(IllegalArgumentException::class.java) { runBlocking { change(FRONT, reviewedBaseline = back) } }
        assertTrue(assets.files.isEmpty())
    }

    @Test
    fun theNewAssetIsLeasedAgainstMaintenanceUntilTheChangeEnds() = runBlocking {
        var imported = ""
        var leasedDuringImport = false
        change(FRONT) { reference ->
            imported = reference
            leasedDuringImport = AlbumArtworkAssetLeases.isLeased(reference)
        }
        assertTrue(leasedDuringImport)
        assertFalse("Released once the committed row protects it", AlbumArtworkAssetLeases.isLeased(imported))

        var failedImport = ""
        assertThrows(IOException::class.java) {
            runBlocking { change(BACK) { reference -> failedImport = reference; throw IOException("unreadable") } }
        }
        assertFalse("Released after its asset is deleted", AlbumArtworkAssetLeases.isLeased(failedImport))
    }
}
