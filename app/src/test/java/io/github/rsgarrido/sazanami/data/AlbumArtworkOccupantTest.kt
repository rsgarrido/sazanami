package io.github.rsgarrido.sazanami.data

import io.github.rsgarrido.sazanami.data.AlbumArtworkFixtures.identities
import io.github.rsgarrido.sazanami.data.AlbumArtworkFixtures.identityOf
import io.github.rsgarrido.sazanami.data.AlbumArtworkFixtures.song
import io.github.rsgarrido.sazanami.data.AlbumArtworkSide.BACK
import io.github.rsgarrido.sazanami.data.AlbumArtworkSide.FRONT
import io.github.rsgarrido.sazanami.data.visual.VisualAssetReplacementCoordinator
import java.io.IOException
import java.util.Collections
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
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
 * Saved artwork of a different album that occupies the same folders (the same owner key and
 * side) stays dormant, and choosing artwork for the album now there never replaces it silently:
 * only with a confirmation of exactly that artwork, under the same restore epoch, and through
 * every existing commit safeguard. Its asset is released only after a successful commit.
 */
class AlbumArtworkOccupantTest {
    private val folder = "Music/Artist/Album"
    private val saved = identityOf(listOf(song(1, folder), song(2, folder)))

    // A different album now in the saved album's folder: same owner key, not compatible.
    private val occupantSongs = listOf(
        song(31, folder, album = "Another Album", artist = "Someone Else", title = "Other 1"),
        song(32, folder, album = "Another Album", artist = "Someone Else", title = "Other 2")
    )
    private val album = identityOf(occupantSongs)
    private val library = identities(occupantSongs)

    private val storage = FakeAlbumArtworkStorage()
    private val repository = AlbumArtworkRepository(storage, storage)
    private val replacements = VisualAssetReplacementCoordinator()

    private inner class Assets : AlbumArtworkAssetStore {
        val files: MutableSet<String> = Collections.synchronizedSet(linkedSetOf())
        val deleted: MutableList<String> = Collections.synchronizedList(mutableListOf())
        var next = 0

        override fun newReference(albumKey: String, side: AlbumArtworkSide): String = "${side.name.lowercase()}-new-${++next}.image"

        override fun delete(albumKey: String, side: AlbumArtworkSide, reference: String) {
            deleted += "${side.name}:$reference"
            files -= "${side.name}:$reference"
        }
    }

    private val assets = Assets()
    private var imports = 0

    private fun dormant(side: AlbumArtworkSide, reference: String, updatedAt: Long = 1L) =
        AlbumArtworkAssignment(saved.ownerKey, side, reference, updatedAt, saved.descriptor)

    private fun given(vararg rows: AlbumArtworkAssignment) = runBlocking {
        rows.forEach { row ->
            repository.upsert(row)
            assets.files += "${row.side.name}:${row.assetReference}"
        }
    }

    /** What management shows the user for [side]: the occupant and the epoch it was read under. */
    private fun observe(side: AlbumArtworkSide): AlbumArtworkOccupant? = runBlocking {
        val epoch = repository.restoreEpoch()
        AlbumArtworkManagementPlanner.plan(album, side, repository.getAll(), library).dormantOwn
            ?.let { AlbumArtworkOccupant.of(it, epoch) }
    }

    private suspend fun change(
        side: AlbumArtworkSide,
        confirmed: AlbumArtworkOccupant? = null,
        repository: AlbumArtworkRepository = this.repository,
        generation: Long = replacements.begin(AlbumArtworkReplacements.key(album.ownerKey, side)),
        duringImport: suspend (reference: String) -> Unit = {}
    ): AlbumArtworkChangeOutcome = AlbumArtworkChange.replace(
        repository = repository,
        assets = assets,
        replacements = replacements,
        target = album,
        side = side,
        generation = generation,
        importAsset = { reference ->
            imports++
            assets.files += "${side.name}:$reference"
            duringImport(reference)
        },
        // The production rule: the album's own row recorded for an incompatible album.
        occupies = { own -> !AlbumArtworkCompatibility.appliesTo(own, album) },
        confirmedOccupant = confirmed,
        now = { 50L },
        ioDispatcher = Dispatchers.Unconfined
    )

    private fun assertUntouched(vararg rows: AlbumArtworkAssignment) = runBlocking {
        rows.forEach { row ->
            assertEquals(row, repository.get(row.albumKey, row.side))
            assertTrue("${row.side}:${row.assetReference} kept", "${row.side.name}:${row.assetReference}" in assets.files)
        }
    }

    @Test
    fun theIncompatibleOwnRowIsReportedPerSideAndACompatibleOneIsNot() = runBlocking {
        assertEquals("Same folder, same owner key", saved.ownerKey, album.ownerKey)
        given(dormant(FRONT, "saved-front.image"))
        val front = AlbumArtworkManagementPlanner.plan(album, FRONT, repository.getAll(), library)
        assertEquals(dormant(FRONT, "saved-front.image"), front.dormantOwn)
        assertFalse("It does not apply to the album now there", front.hasManagedArtwork)
        assertNull("Sides are independent", AlbumArtworkManagementPlanner.plan(album, BACK, repository.getAll(), library).dormantOwn)

        // The saved album itself, back in its folder: its own row applies and is no occupant.
        val own = AlbumArtworkManagementPlanner.plan(saved, FRONT, repository.getAll(), listOf(saved))
        assertNull(own.dormantOwn)
        assertTrue(own.hasManagedArtwork)

        val occupant = AlbumArtworkOccupant.of(dormant(FRONT, "saved-front.image"), "initial")
        assertEquals(saved.descriptor.displayTitle, occupant.previousTitle)
        assertEquals(saved.descriptor.displayArtist, occupant.previousArtist)
    }

    @Test
    fun withoutConfirmationNothingIsImportedReplacedOrDeleted() = runBlocking {
        given(dormant(FRONT, "saved-front.image"))
        val outcome = change(FRONT)
        assertEquals(AlbumArtworkChangeOutcome.ConfirmationRequired(observe(FRONT)!!), outcome)
        assertEquals(0, imports)
        assertTrue(assets.deleted.isEmpty())
        assertUntouched(dormant(FRONT, "saved-front.image"))
    }

    @Test
    fun aConfirmedReplacementReplacesOnlyThatSideAndReleasesItsAssetAfterTheCommit() = runBlocking {
        given(dormant(FRONT, "saved-front.image"), dormant(BACK, "saved-back.image"))
        val confirmed = observe(FRONT)!!
        val outcome = change(FRONT, confirmed) {
            assertTrue("Still there until the commit", "FRONT:saved-front.image" in assets.files)
        }

        val written = AlbumArtworkAssignment(album.ownerKey, FRONT, "front-new-1.image", 50L, album.descriptor)
        assertEquals(AlbumArtworkChangeOutcome.Assigned(written, dormant(FRONT, "saved-front.image")), outcome)
        assertEquals(written, repository.get(album.ownerKey, FRONT))
        assertEquals(listOf("FRONT:saved-front.image"), assets.deleted)
        // The other side's dormant artwork is untouched and still needs its own decision.
        assertUntouched(dormant(BACK, "saved-back.image"))
        assertTrue(change(BACK) is AlbumArtworkChangeOutcome.ConfirmationRequired)
        assertUntouched(dormant(BACK, "saved-back.image"))
    }

    @Test
    fun aConfirmationOfOneSideCannotReplaceTheOther() = runBlocking {
        given(dormant(FRONT, "saved-front.image"), dormant(BACK, "saved-back.image"))
        val outcome = change(BACK, confirmed = observe(FRONT))
        assertEquals(AlbumArtworkChangeOutcome.ConfirmationRequired(observe(BACK)!!), outcome)
        assertEquals(0, imports)
        assertUntouched(dormant(FRONT, "saved-front.image"), dormant(BACK, "saved-back.image"))
    }

    @Test
    fun aStaleConfirmationCannotReplaceANewerAssignmentInTheSamePlace() = runBlocking {
        given(dormant(FRONT, "saved-front.image"))
        val confirmed = observe(FRONT)!!
        // Another writer puts different saved artwork in the same place (same epoch).
        val newer = dormant(FRONT, "newer-front.image", updatedAt = 9L)
        repository.replace(newer)
        assets.files += "FRONT:newer-front.image"

        val outcome = change(FRONT, confirmed)
        assertEquals(AlbumArtworkChangeOutcome.ConfirmationRequired(AlbumArtworkOccupant.of(newer, "initial")), outcome)
        assertEquals(0, imports)
        assertUntouched(newer)
    }

    @Test
    fun aChangeOfTheOccupantDuringTheImportRefusesTheCommit() = runBlocking {
        given(dormant(FRONT, "saved-front.image"))
        val newer = dormant(FRONT, "newer-front.image", updatedAt = 9L)
        val outcome = change(FRONT, observe(FRONT)) {
            repository.replace(newer)
            assets.files += "FRONT:newer-front.image"
        }
        assertEquals(AlbumArtworkChangeOutcome.ChangedConcurrently(newer), outcome)
        assertEquals(listOf("FRONT:front-new-1.image"), assets.deleted)
        assertUntouched(newer)
    }

    @Test
    fun aBackupRestoreInvalidatesAnOutstandingConfirmation() = runBlocking {
        given(dormant(FRONT, "saved-front.image"))
        val confirmed = observe(FRONT)!!
        storage.epoch = "restored" // Even if the restore left the same row in place.

        assertEquals(AlbumArtworkChangeOutcome.BackupRestored, change(FRONT, confirmed))
        assertEquals(0, imports)
        assertUntouched(dormant(FRONT, "saved-front.image"))
        // A confirmation read after the restore is valid again.
        assertTrue(change(FRONT, observe(FRONT)) is AlbumArtworkChangeOutcome.Assigned)
    }

    @Test
    fun aBackupRestoreDuringTheImportRefusesTheCommit() = runBlocking {
        given(dormant(FRONT, "saved-front.image"))
        val outcome = change(FRONT, observe(FRONT)) { storage.epoch = "restored" }
        assertEquals(AlbumArtworkChangeOutcome.BackupRestored, outcome)
        assertEquals(listOf("FRONT:front-new-1.image"), assets.deleted)
        assertUntouched(dormant(FRONT, "saved-front.image"))
    }

    @Test
    fun aNewerChoiceForTheSameSideSupersedesAConfirmedReplacement() = runBlocking {
        given(dormant(FRONT, "saved-front.image"))
        val outcome = change(FRONT, observe(FRONT)) {
            replacements.begin(AlbumArtworkReplacements.key(album.ownerKey, FRONT))
        }
        assertEquals(AlbumArtworkChangeOutcome.Superseded, outcome)
        assertEquals(listOf("FRONT:front-new-1.image"), assets.deleted)
        assertUntouched(dormant(FRONT, "saved-front.image"))
    }

    @Test
    fun aFailedImportPreservesTheOccupant() {
        given(dormant(FRONT, "saved-front.image"))
        val confirmed = observe(FRONT)
        assertThrows(IOException::class.java) {
            runBlocking { change(FRONT, confirmed) { throw IOException("unreadable image") } }
        }
        assertEquals(listOf("FRONT:front-new-1.image"), assets.deleted)
        assertUntouched(dormant(FRONT, "saved-front.image"))
    }

    @Test
    fun aFailedCommitPreservesTheOccupant() {
        given(dormant(FRONT, "saved-front.image"))
        val confirmed = observe(FRONT)
        val failing = object : AlbumArtworkTransactions by storage {
            override suspend fun <T> inTransaction(block: suspend () -> T): T {
                // The baseline read succeeds; the commit's transaction fails.
                if (storage.transactions++ > 0) throw IOException("disk full")
                return block()
            }
        }
        storage.transactions = 0
        assertThrows(IOException::class.java) {
            runBlocking { change(FRONT, confirmed, repository = AlbumArtworkRepository(storage, failing)) }
        }
        assertEquals(listOf("FRONT:front-new-1.image"), assets.deleted)
        assertUntouched(dormant(FRONT, "saved-front.image"))
    }

    @Test
    fun aConfirmedChangeCancelledBeforeItsCommitPreservesTheOccupant() = runBlocking {
        given(dormant(FRONT, "saved-front.image"))
        val confirmed = observe(FRONT)
        val started = CompletableDeferred<Unit>()
        val running = async {
            change(FRONT, confirmed) {
                started.complete(Unit)
                CompletableDeferred<Unit>().await() // Imports until cancelled.
            }
        }
        started.await()
        running.cancel()
        assertTrue(runCatching { running.await() }.exceptionOrNull() is CancellationException)
        assertEquals(listOf("FRONT:front-new-1.image"), assets.deleted)
        assertUntouched(dormant(FRONT, "saved-front.image"))
    }

    @Test
    fun theAlbumsOwnCompatibleArtworkIsReplacedWithoutAnyConfirmation() = runBlocking {
        val own = AlbumArtworkAssignment(album.ownerKey, FRONT, "own-front.image", 1L, album.descriptor)
        given(own)
        assertNull(observe(FRONT))
        val outcome = change(FRONT)
        assertTrue(outcome is AlbumArtworkChangeOutcome.Assigned)
        assertEquals(listOf("FRONT:own-front.image"), assets.deleted)
    }

    @Test
    fun outcomesForTheUserAskForANewDecision() {
        val occupant = AlbumArtworkOccupant.of(dormant(FRONT, "saved-front.image"), "initial")
        assertEquals(
            AlbumArtworkActionOutcome.CONFIRMATION_REQUIRED,
            AlbumArtworkActionOutcome.of(AlbumArtworkChangeOutcome.ConfirmationRequired(occupant), albumStillCurrent = true)
        )
        assertFalse(AlbumArtworkActionOutcome.CONFIRMATION_REQUIRED.succeeded)
        assertTrue(occupant.isExactly(dormant(FRONT, "saved-front.image")))
        assertFalse(occupant.isExactly(dormant(FRONT, "saved-front.image", updatedAt = 2L)))
        assertFalse(occupant.isExactly(dormant(BACK, "saved-front.image")))
    }
}
