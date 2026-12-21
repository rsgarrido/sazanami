package io.github.rsgarrido.sazanami.data

import io.github.rsgarrido.sazanami.data.AlbumArtworkFixtures.identities
import io.github.rsgarrido.sazanami.data.AlbumArtworkFixtures.identityOf
import io.github.rsgarrido.sazanami.data.AlbumArtworkFixtures.song
import io.github.rsgarrido.sazanami.data.AlbumArtworkSide.BACK
import io.github.rsgarrido.sazanami.data.AlbumArtworkSide.FRONT
import io.github.rsgarrido.sazanami.data.visual.VisualAssetReplacementCoordinator
import java.util.Collections
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Album artwork management against the whole library: which stored row applies to an album, and
 * that replacing or removing a side also takes away exactly the rows of the album's previous
 * location bound to it (so they never reappear), and nothing unrelated, ambiguous or of the
 * other side.
 */
class AlbumArtworkManagementTest {
    private val storage = FakeAlbumArtworkStorage()
    private val repository = AlbumArtworkRepository(storage, storage)
    private val replacements = VisualAssetReplacementCoordinator()

    // The album before and after it was moved to another folder (same songs, same title).
    private val before = listOf(
        song(1, "Music/Old/Moved", album = "Moved", duration = 1_000L),
        song(2, "Music/Old/Moved", album = "Moved", duration = 2_000L)
    )
    private val after = listOf(
        song(1, "Music/New/Moved", album = "Moved", duration = 1_000L),
        song(2, "Music/New/Moved", album = "Moved", duration = 2_000L)
    )
    private val other = listOf(song(3, "Music/Other/Record", album = "Record", artist = "Other"))
    private val library = identities(after + other)
    private val moved = identityOf(after)

    /** Assets by "albumKey/SIDE/reference"; deletions are recorded the same way. */
    private inner class Assets : AlbumArtworkAssetStore {
        val files: MutableSet<String> = Collections.synchronizedSet(linkedSetOf())
        val deleted: MutableList<String> = Collections.synchronizedList(mutableListOf())
        var next = 0

        override fun newReference(albumKey: String, side: AlbumArtworkSide): String = "${side.name.lowercase()}-new-${++next}.image"

        override fun delete(albumKey: String, side: AlbumArtworkSide, reference: String) {
            deleted += "$albumKey/${side.name}/$reference"
            files -= "$albumKey/${side.name}/$reference"
        }
    }

    private val assets = Assets()

    private fun row(songs: List<Song>, side: AlbumArtworkSide, reference: String, updatedAt: Long = 1L): AlbumArtworkAssignment {
        val identity = identityOf(songs)
        return AlbumArtworkAssignment(identity.ownerKey, side, reference, updatedAt, identity.descriptor)
    }

    private fun given(vararg rows: AlbumArtworkAssignment) = runBlocking {
        rows.forEach { assignment ->
            repository.upsert(assignment)
            assets.files += "${assignment.albumKey}/${assignment.side.name}/${assignment.assetReference}"
        }
    }

    private fun plan(side: AlbumArtworkSide, target: AlbumArtworkIdentity = moved, within: List<AlbumArtworkIdentity> = library) =
        runBlocking { AlbumArtworkManagementPlanner.plan(target, side, repository.getAll(), within) }

    private fun applied(side: AlbumArtworkSide): AlbumArtworkAssignment? = runBlocking {
        appliedAlbumArtworkAssignments(moved.ownerKey, repository.getAll(), library)[side]
    }

    private suspend fun replace(side: AlbumArtworkSide, guard: () -> Boolean = { true }): AlbumArtworkChangeOutcome {
        val supersede = plan(side).superseded
        return AlbumArtworkChange.replace(
            repository = repository,
            assets = assets,
            replacements = replacements,
            target = moved,
            side = side,
            generation = replacements.begin(AlbumArtworkReplacements.key(moved.ownerKey, side)),
            importAsset = { reference -> assets.files += "${moved.ownerKey}/${side.name}/$reference" },
            guard = guard,
            supersede = supersede,
            now = { 50L },
            ioDispatcher = Dispatchers.Unconfined
        )
    }

    private suspend fun remove(side: AlbumArtworkSide, guard: () -> Boolean = { true }): AlbumArtworkRemovalResult {
        val epoch = repository.restoreEpoch()
        val supersede = plan(side).superseded
        return AlbumArtworkChange.removeApplied(
            repository = repository,
            assets = assets,
            replacements = replacements,
            albumKey = moved.ownerKey,
            side = side,
            supersede = supersede,
            restoreEpoch = epoch,
            guard = guard,
            ioDispatcher = Dispatchers.Unconfined
        )
    }

    // --- Planning -------------------------------------------------------------------------------

    @Test
    fun theAlbumsOwnRowAppliesAndNothingIsSuperseded() {
        val own = row(after, FRONT, "own.image")
        given(own)

        val planned = plan(FRONT)

        assertEquals(own, planned.applied)
        assertTrue(planned.superseded.isEmpty())
        assertTrue(planned.hasManagedArtwork)
        assertFalse(planned.isCarriedOver)
    }

    @Test
    fun aMovedAlbumsRowAppliesByRebindingAndIsCarriedOver() {
        val old = row(before, FRONT, "old.image")
        given(old)

        val planned = plan(FRONT)

        assertEquals(old, planned.applied)
        assertEquals(listOf(old), planned.superseded)
        assertTrue(planned.isCarriedOver)
        // The other side has nothing of its own.
        assertNull(plan(BACK).applied)
    }

    @Test
    fun aDormantRowShadowedByTheAlbumsOwnRowIsSupersededSoItCannotReappear() {
        val own = row(after, FRONT, "own.image")
        val old = row(before, FRONT, "old.image")
        given(own, old)

        val planned = plan(FRONT)

        assertEquals(own, planned.applied)
        assertEquals(listOf(old), planned.superseded)
        assertFalse(planned.isCarriedOver)
    }

    @Test
    fun ambiguousUnmatchedOtherAlbumsAndOtherSideRowsAreNeverSuperseded() {
        // The same songs (by title, artist, album and duration) in two folders.
        fun twin(folder: String, firstId: Long) = listOf(
            song(firstId, folder, album = "Moved", title = "Track 1", duration = 1_000L),
            song(firstId + 1, folder, album = "Moved", title = "Track 2", duration = 2_000L)
        )
        val twinA = twin("Music/A/Moved", 11)
        val twinB = twin("Music/B/Moved", 21)
        val twins = identities(twinA + twinB + other)
        val old = row(before, FRONT, "old.image")
        val unmatched = row(listOf(song(9, "Music/Gone/Elsewhere", album = "Elsewhere")), FRONT, "gone.image")
        val otherAlbumsOwn = row(other, FRONT, "record.image")
        val oldBack = row(before, BACK, "old-back.image")
        val unreadable = row(before, FRONT, "unreadable.image").copy(albumKey = AlbumArtworkIdentities.ownerKeyFor(listOf("path:/x")), descriptor = null)
        given(old, unmatched, otherAlbumsOwn, oldBack)

        // Two albums match the moved album equally well: nothing applies and nothing is superseded.
        val ambiguous = plan(FRONT, target = identityOf(twinA), within = twins)
        assertNull(ambiguous.applied)
        assertTrue(ambiguous.superseded.isEmpty())

        val planned = AlbumArtworkManagementPlanner.plan(moved, FRONT, runBlocking { repository.getAll() } + unreadable, library)
        assertEquals(listOf(old), planned.superseded)
        assertFalse(unmatched in planned.superseded)
        assertFalse(otherAlbumsOwn in planned.superseded)
        assertFalse(oldBack in planned.superseded)
        assertEquals(listOf(oldBack), plan(BACK).superseded)
    }

    @Test
    fun anAlbumNoLongerInTheLibraryHasNothingToManage() {
        given(row(before, FRONT, "old.image"))
        val planned = plan(FRONT, target = identityOf(before), within = identities(other))
        assertNull(planned.applied)
        assertTrue(planned.superseded.isEmpty())
    }

    // --- Repository commit boundary --------------------------------------------------------------

    @Test
    fun replacingSupersedesTheListedRowsInTheSameTransactionOnly() = runBlocking {
        val old = row(before, FRONT, "old.image")
        val otherAlbumsOwn = row(other, FRONT, "record.image")
        given(old, otherAlbumsOwn)
        val baseline = repository.readForReplacement(moved.ownerKey, FRONT).baseline
        val transactionsBefore = storage.transactions

        val written = repository.replaceIfUnchanged(row(after, FRONT, "new.image", 2L), baseline, guard = { true }, supersede = listOf(old))

        assertEquals(AlbumArtworkWriteResult.Written(previous = null, superseded = listOf(old)), written)
        assertEquals(transactionsBefore + 1, storage.transactions)
        assertNull(repository.get(old.albumKey, FRONT))
        assertEquals(otherAlbumsOwn, repository.get(otherAlbumsOwn.albumKey, FRONT))
        assertEquals("new.image", repository.get(moved.ownerKey, FRONT)?.assetReference)
    }

    @Test
    fun aSupersededRowThatChangedMeanwhileStopsTheReplacement() = runBlocking {
        val old = row(before, FRONT, "old.image")
        given(old)
        val baseline = repository.readForReplacement(moved.ownerKey, FRONT).baseline
        repository.upsert(row(before, FRONT, "restored.image", 7L))

        val written = repository.replaceIfUnchanged(row(after, FRONT, "new.image", 2L), baseline, guard = { true }, supersede = listOf(old))

        assertEquals(AlbumArtworkWriteResult.Changed(null), written)
        assertNull(repository.get(moved.ownerKey, FRONT))
        assertEquals("restored.image", repository.get(old.albumKey, FRONT)?.assetReference)
    }

    @Test
    fun removalTakesTheOwnRowAndUnchangedSupersededRowsOnly() = runBlocking {
        val own = row(after, FRONT, "own.image")
        val old = row(before, FRONT, "old.image")
        val back = row(after, BACK, "back.image")
        val otherAlbumsOwn = row(other, FRONT, "record.image")
        given(own, old, back, otherAlbumsOwn)
        val stale = old.copy(updatedAt = 99L) // Listed as it was before another writer changed it.

        val removed = repository.removeApplied(moved.ownerKey, FRONT, listOf(stale), repository.restoreEpoch())

        assertEquals(AlbumArtworkRemovalResult.Removed(listOf(own)), removed)
        assertEquals(old, repository.get(old.albumKey, FRONT))
        assertEquals(back, repository.get(moved.ownerKey, BACK))
        assertEquals(otherAlbumsOwn, repository.get(otherAlbumsOwn.albumKey, FRONT))
    }

    @Test
    fun removalAfterABackupRestoreOrARefusalRemovesNothing() = runBlocking {
        val own = row(after, FRONT, "own.image")
        given(own)
        val epoch = repository.restoreEpoch()
        storage.epoch = "restored"
        assertEquals(AlbumArtworkRemovalResult.Restored, repository.removeApplied(moved.ownerKey, FRONT, emptyList(), epoch))
        assertEquals(own, repository.get(moved.ownerKey, FRONT))

        assertEquals(
            AlbumArtworkRemovalResult.Refused,
            repository.removeApplied(moved.ownerKey, FRONT, emptyList(), repository.restoreEpoch()) { false }
        )
        assertEquals(own, repository.get(moved.ownerKey, FRONT))
    }

    // --- Changes of a moved (rebound) album ------------------------------------------------------

    @Test
    fun replacingCarriedOverArtworkReleasesTheOldAssetAndRemovalNeverRevivesIt() = runBlocking {
        val old = row(before, FRONT, "old.image")
        given(old)

        val outcome = replace(FRONT)

        assertTrue(outcome is AlbumArtworkChangeOutcome.Assigned)
        assertEquals(listOf("${old.albumKey}/FRONT/old.image"), assets.deleted)
        assertEquals(moved.ownerKey, applied(FRONT)?.albumKey)

        // Removing the replacement leaves the file-derived artwork, not the older dormant one.
        val removed = remove(FRONT)
        assertTrue(removed is AlbumArtworkRemovalResult.Removed)
        assertNull(applied(FRONT))
        assertTrue(repository.getAll().isEmpty())
        assertTrue(assets.files.isEmpty())
    }

    @Test
    fun removingCarriedOverArtworkKeepsTheOtherSideIndependent() = runBlocking {
        val oldFront = row(before, FRONT, "old-front.image")
        val oldBack = row(before, BACK, "old-back.image")
        given(oldFront, oldBack)

        val removed = remove(FRONT)

        assertEquals(AlbumArtworkRemovalResult.Removed(listOf(oldFront)), removed)
        assertEquals(listOf("${oldFront.albumKey}/FRONT/old-front.image"), assets.deleted)
        assertNull(applied(FRONT))
        assertEquals(oldBack, applied(BACK))
    }

    @Test
    fun replacingOneSideNeverSupersedesTheOtherSidesCarriedOverArtwork() = runBlocking {
        val oldBack = row(before, BACK, "old-back.image")
        given(oldBack)

        assertTrue(replace(FRONT) is AlbumArtworkChangeOutcome.Assigned)

        assertTrue(assets.deleted.isEmpty())
        assertEquals(oldBack, applied(BACK))
    }

    @Test
    fun aRefusedChangeOfAStaleAlbumKeepsTheCarriedOverArtworkAndReleasesOnlyTheImport() = runBlocking {
        val old = row(before, FRONT, "old.image")
        given(old)

        val outcome = replace(FRONT) { false } // The album is no longer the one the user chose.

        assertEquals(AlbumArtworkChangeOutcome.Refused, outcome)
        assertEquals(old, applied(FRONT))
        assertEquals(listOf("${moved.ownerKey}/FRONT/front-new-1.image"), assets.deleted)
        assertEquals(AlbumArtworkActionOutcome.ALBUM_CHANGED, AlbumArtworkActionOutcome.of(outcome, albumStillCurrent = false))
    }

    @Test
    fun nothingToRemoveIsReportedAsSuch() = runBlocking {
        val removed = remove(BACK)
        assertEquals(AlbumArtworkRemovalResult.Removed(emptyList()), removed)
        assertEquals(AlbumArtworkActionOutcome.NOTHING_TO_REMOVE, AlbumArtworkActionOutcome.of(removed, albumStillCurrent = true))
    }

    @Test
    fun everyOutcomeHasAUserFacingMeaning() {
        val assigned = AlbumArtworkChangeOutcome.Assigned(row(after, FRONT, "a"), null)
        assertEquals(AlbumArtworkActionOutcome.SAVED, AlbumArtworkActionOutcome.of(assigned, true))
        assertEquals(AlbumArtworkActionOutcome.SUPERSEDED, AlbumArtworkActionOutcome.of(AlbumArtworkChangeOutcome.Superseded, true))
        assertEquals(AlbumArtworkActionOutcome.CHANGED_CONCURRENTLY, AlbumArtworkActionOutcome.of(AlbumArtworkChangeOutcome.ChangedConcurrently(null), true))
        assertEquals(AlbumArtworkActionOutcome.BACKUP_RESTORED, AlbumArtworkActionOutcome.of(AlbumArtworkChangeOutcome.BackupRestored, true))
        assertEquals(AlbumArtworkActionOutcome.FAILED, AlbumArtworkActionOutcome.of(AlbumArtworkChangeOutcome.Refused, true))
        assertEquals(AlbumArtworkActionOutcome.REMOVED, AlbumArtworkActionOutcome.of(AlbumArtworkRemovalResult.Removed(listOf(row(after, BACK, "b"))), true))
        assertEquals(AlbumArtworkActionOutcome.BACKUP_RESTORED, AlbumArtworkActionOutcome.of(AlbumArtworkRemovalResult.Restored, true))
        assertEquals(AlbumArtworkActionOutcome.ALBUM_CHANGED, AlbumArtworkActionOutcome.of(AlbumArtworkRemovalResult.Refused, false))
        assertTrue(AlbumArtworkActionOutcome.SAVED.succeeded)
        assertFalse(AlbumArtworkActionOutcome.CHANGED_CONCURRENTLY.succeeded)
    }
}
