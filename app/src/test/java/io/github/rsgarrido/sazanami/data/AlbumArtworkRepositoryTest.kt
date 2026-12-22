package io.github.rsgarrido.sazanami.data

import io.github.rsgarrido.sazanami.data.AlbumArtworkFixtures.ALBUM_KEY
import io.github.rsgarrido.sazanami.data.AlbumArtworkFixtures.assignment
import io.github.rsgarrido.sazanami.data.AlbumArtworkSide.BACK
import io.github.rsgarrido.sazanami.data.AlbumArtworkSide.FRONT
import io.github.rsgarrido.sazanami.data.local.AlbumArtworkAssignmentDao
import io.github.rsgarrido.sazanami.data.local.AlbumArtworkAssignmentEntity
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

/** An in-memory table and transaction runner with the same contract as Room's. */
internal class FakeAlbumArtworkStorage : AlbumArtworkAssignmentDao, AlbumArtworkTransactions {
    val rows = MutableStateFlow<Map<Pair<String, String>, AlbumArtworkAssignmentEntity>>(emptyMap())
    @Volatile var epoch = "initial"
    @Volatile var transactions = 0

    private fun sorted() = rows.value.values.sortedWith(compareBy({ it.albumKey }, { it.side }))

    override fun observeAll(): Flow<List<AlbumArtworkAssignmentEntity>> = MutableStateFlow(sorted())

    override suspend fun getAll(): List<AlbumArtworkAssignmentEntity> = sorted()

    override suspend fun getForAlbum(albumKey: String): List<AlbumArtworkAssignmentEntity> = sorted().filter { it.albumKey == albumKey }

    override suspend fun get(albumKey: String, side: String): AlbumArtworkAssignmentEntity? = rows.value[albumKey to side]

    override suspend fun upsert(assignment: AlbumArtworkAssignmentEntity) {
        rows.value = rows.value + ((assignment.albumKey to assignment.side) to assignment)
    }

    override suspend fun delete(albumKey: String, side: String) {
        rows.value = rows.value - (albumKey to side)
    }

    override suspend fun deleteAll() {
        rows.value = emptyMap()
    }

    override suspend fun <T> inTransaction(block: suspend () -> T): T {
        transactions++
        return block()
    }

    override suspend fun restoreEpoch(): String = epoch
}

class AlbumArtworkRepositoryTest {
    private val storage = FakeAlbumArtworkStorage()
    private val repository = AlbumArtworkRepository(storage, storage)
    private val online = SavedAlbumArtworkProvenanceFixtures.provenance()

    @Test
    fun frontAndBackAreStoredAsIndependentRows() = runBlocking {
        repository.upsert(assignment(FRONT, "front-1.image"))
        repository.upsert(assignment(BACK, "back-1.image"))

        assertEquals(listOf(assignment(BACK, "back-1.image"), assignment(FRONT, "front-1.image")), repository.getForAlbum(ALBUM_KEY))
        assertEquals("front-1.image", repository.get(ALBUM_KEY, FRONT)!!.assetReference)
        assertEquals("back-1.image", repository.get(ALBUM_KEY, BACK)!!.assetReference)
        val row = storage.rows.value.getValue(ALBUM_KEY to "FRONT")
        assertEquals(AlbumArtworkIdentities.CURRENT_VERSION, row.identityVersion)
        assertEquals("rel:external_primary|Music/Album", row.folderLocations)
        assertEquals("artist", row.normalizedAlbumArtist)
    }

    @Test
    fun replacingOneSideNeverTouchesTheOther() = runBlocking {
        repository.upsert(assignment(FRONT, "front-1.image"))
        repository.upsert(assignment(BACK, "back-1.image"))

        val written = repository.replace(assignment(FRONT, "front-2.image", updatedAt = 2L))

        assertEquals(AlbumArtworkWriteResult.Written(assignment(FRONT, "front-1.image")), written)
        assertEquals(assignment(BACK, "back-1.image"), repository.get(ALBUM_KEY, BACK))
    }

    @Test
    fun removingOneSideReturnsExactlyThatSideAndKeepsTheOther() = runBlocking {
        assertNull(repository.remove(ALBUM_KEY, FRONT))
        repository.upsert(assignment(FRONT, "front-1.image"))
        repository.upsert(assignment(BACK, "back-1.image"))

        assertEquals(assignment(BACK, "back-1.image"), repository.remove(ALBUM_KEY, BACK))
        assertNull(repository.get(ALBUM_KEY, BACK))
        assertEquals(assignment(FRONT, "front-1.image"), repository.get(ALBUM_KEY, FRONT))
    }

    @Test
    fun aBaselineCoversOnlyItsOwnSide() = runBlocking {
        repository.upsert(assignment(FRONT, "front-1.image"))
        val front = repository.readForReplacement(ALBUM_KEY, FRONT).baseline

        // The other side changes meanwhile: the front's baseline still holds.
        repository.upsert(assignment(BACK, "back-1.image"))
        repository.remove(ALBUM_KEY, BACK)

        val written = repository.replaceIfUnchanged(assignment(FRONT, "front-2.image", 2L), front) { true }
        assertEquals(AlbumArtworkWriteResult.Written(assignment(FRONT, "front-1.image")), written)
    }

    @Test
    fun aReviewReadsEveryAssignmentAndTheBaselineInOneTransaction() = runBlocking {
        val rows = listOf(assignment(BACK, "back-1.image"), assignment(FRONT, "front-1.image", provenance = online))
        rows.forEach { repository.upsert(it) }
        val before = storage.transactions
        val front = repository.readForReview(ALBUM_KEY, FRONT)
        assertEquals(before + 1, storage.transactions)
        assertEquals(rows, front.assignments)
        assertEquals(repository.readForReplacement(ALBUM_KEY, FRONT).baseline, front.baseline)
        val none = repository.readForReview("album_other", BACK).baseline
        assertNull(none.assetReference)
        assertNull(none.updatedAt)
    }

    @Test
    fun aBaselineCannotBeUsedForAnotherSideOrAlbum() {
        val front = runBlocking { repository.readForReplacement(ALBUM_KEY, FRONT).baseline }
        assertThrows(IllegalArgumentException::class.java) {
            runBlocking { repository.replaceIfUnchanged(assignment(BACK, "back.image"), front) { true } }
        }
        assertThrows(IllegalArgumentException::class.java) {
            runBlocking { repository.replaceIfUnchanged(assignment(FRONT, "front.image", albumKey = "album_other"), front) { true } }
        }
        assertTrue(storage.rows.value.isEmpty())
    }

    @Test
    fun replaceIfUnchangedCommitsOnlyAgainstItsBaseline() = runBlocking {
        repository.upsert(assignment(FRONT, "front-1.image"))
        val state = repository.readForReplacement(ALBUM_KEY, FRONT)
        assertEquals(assignment(FRONT, "front-1.image"), state.current)

        // Another writer replaced the side since the baseline was read.
        repository.upsert(assignment(FRONT, "front-9.image", 9L))
        val changed = repository.replaceIfUnchanged(assignment(FRONT, "front-2.image", 2L), state.baseline) { true }
        assertEquals(AlbumArtworkWriteResult.Changed(assignment(FRONT, "front-9.image", 9L)), changed)

        // A backup restore changed the epoch.
        val fresh = repository.readForReplacement(ALBUM_KEY, FRONT).baseline
        storage.epoch = "restored"
        assertEquals(AlbumArtworkWriteResult.Restored, repository.replaceIfUnchanged(assignment(FRONT, "front-2.image", 2L), fresh) { true })

        // The guard is evaluated last, inside the transaction.
        val current = repository.readForReplacement(ALBUM_KEY, FRONT).baseline
        var guardCalls = 0
        assertEquals(
            AlbumArtworkWriteResult.Refused,
            repository.replaceIfUnchanged(assignment(FRONT, "front-2.image", 2L), current) { guardCalls++; false }
        )
        assertEquals(1, guardCalls)
        assertEquals("front-9.image", repository.get(ALBUM_KEY, FRONT)!!.assetReference)
    }

    @Test
    fun aBaselineForNoArtworkRefusesOnceSomeAppears() = runBlocking {
        val none = repository.readForReplacement(ALBUM_KEY, BACK)
        assertNull(none.current)
        repository.upsert(assignment(BACK, "back-1.image"))
        assertTrue(repository.replaceIfUnchanged(assignment(BACK, "back-2.image", 2L), none.baseline) { true } is AlbumArtworkWriteResult.Changed)
        assertEquals("back-1.image", repository.get(ALBUM_KEY, BACK)!!.assetReference)
    }

    @Test
    fun provenanceIsStoredTogetherAndClearedByManualArtwork() = runBlocking {
        repository.upsert(assignment(FRONT, "front-1.image", provenance = online))
        assertTrue(repository.get(ALBUM_KEY, FRONT)!!.isFromOnlineSource)
        assertEquals(online, repository.get(ALBUM_KEY, FRONT)!!.provenance)

        repository.replace(assignment(FRONT, "front-2.image", 2L))
        val row = storage.rows.value.getValue(ALBUM_KEY to "FRONT")
        assertNull(row.provenanceSourceId)
        assertNull(row.provenanceFormatVersion)
        assertNull(row.provenancePayload)
        assertFalse(repository.get(ALBUM_KEY, FRONT)!!.isFromOnlineSource)
    }

    @Test
    fun incompleteProvenanceIsNeverReadOrRewrittenAsManual() = runBlocking {
        storage.upsert(assignment(FRONT, "front-1.image", provenance = online).toEntity().copy(provenancePayload = null))
        val read = repository.get(ALBUM_KEY, FRONT)!!
        assertNull(read.provenance)
        assertTrue(read.hasUnreadableProvenance)
        assertTrue(read.isFromOnlineSource)
        assertThrows(IllegalArgumentException::class.java) { runBlocking { repository.upsert(read) } }
        // It can still be replaced or removed, and reports its asset when it is.
        assertEquals(read, repository.remove(ALBUM_KEY, FRONT))
    }

    @Test
    fun malformedUnsupportedAndUnknownProvenanceIsNeverReadOrRewrittenAsManual() = runBlocking {
        val row = assignment(FRONT, "front-1.image", provenance = online).toEntity()
        mapOf(
            "malformed" to row.copy(provenancePayload = "{}"),
            "newer version" to row.copy(provenanceFormatVersion = SavedAlbumArtworkProvenanceFormat.VERSION + 1),
            "unknown source" to row.copy(provenanceSourceId = "future_source"),
            "source only" to row.copy(provenanceFormatVersion = null, provenancePayload = null),
            "payload only" to row.copy(provenanceSourceId = null, provenanceFormatVersion = null)
        ).forEach { (problem, stored) ->
            storage.upsert(stored)
            val read = repository.get(ALBUM_KEY, FRONT)!!
            assertNull(problem, read.provenance)
            assertTrue(problem, read.hasUnreadableProvenance && read.isFromOnlineSource)
            assertThrows(problem, IllegalArgumentException::class.java) { runBlocking { repository.replace(read) } }
            assertEquals("$problem: the row is left as it was", stored, storage.rows.value.getValue(ALBUM_KEY to "FRONT"))
        }
    }

    @Test
    fun eachSideKeepsItsOwnProvenanceWhateverTypesItReports() = runBlocking {
        // The user chose an image reported as a front cover for the back, and the reverse.
        val reportedFront = SavedAlbumArtworkProvenanceFixtures.provenance(types = listOf("Front"), imageId = "1")
        val reportedBack = SavedAlbumArtworkProvenanceFixtures.provenance(types = listOf("Back"), imageId = "2")
        repository.replace(assignment(BACK, "back-1.image", provenance = reportedFront))
        repository.replace(assignment(FRONT, "front-1.image", provenance = reportedBack))
        assertEquals(reportedFront, repository.get(ALBUM_KEY, BACK)!!.provenance)
        assertEquals(reportedBack, repository.get(ALBUM_KEY, FRONT)!!.provenance)

        repository.replace(assignment(FRONT, "front-2.image", 2L))
        assertFalse(repository.get(ALBUM_KEY, FRONT)!!.isFromOnlineSource)
        assertEquals(reportedFront, repository.get(ALBUM_KEY, BACK)!!.provenance)
    }

    @Test
    fun onlineArtworkIsHeldToTheSameBaselineAndRestoreEpoch() = runBlocking {
        val baseline = repository.readForReplacement(ALBUM_KEY, FRONT).baseline
        storage.epoch = "restored"
        val late = assignment(FRONT, "front-1.image", provenance = online)
        assertEquals(AlbumArtworkWriteResult.Restored, repository.replaceIfUnchanged(late, baseline) { true })
        assertNull(repository.get(ALBUM_KEY, FRONT))

        val fresh = repository.readForReplacement(ALBUM_KEY, FRONT).baseline
        assertEquals(AlbumArtworkWriteResult.Written(null), repository.replaceIfUnchanged(late, fresh) { true })
        assertEquals(late, repository.get(ALBUM_KEY, FRONT))
    }

    @Test
    fun aRowWithAnUnreadableDescriptorIsStillReportedWithItsAsset() = runBlocking {
        storage.upsert(assignment(BACK, "back-1.image").toEntity().copy(folderLocations = ""))
        val read = repository.get(ALBUM_KEY, BACK)!!
        assertNull(read.descriptor)
        assertEquals("back-1.image", read.assetReference)
        assertThrows(IllegalArgumentException::class.java) { runBlocking { repository.upsert(read) } }

        val written = repository.replace(assignment(BACK, "back-2.image", 2L))
        assertEquals(AlbumArtworkWriteResult.Written(read), written)
    }

    @Test
    fun aRowForAnUnknownSideIsNeitherReadNorChanged() = runBlocking {
        storage.upsert(assignment(FRONT, "spine.image").toEntity().copy(side = "SPINE"))
        repository.upsert(assignment(FRONT, "front-1.image"))
        assertEquals(listOf(assignment(FRONT, "front-1.image")), repository.getAll())
        repository.remove(ALBUM_KEY, FRONT)
        assertEquals(setOf(ALBUM_KEY to "SPINE"), storage.rows.value.keys)
    }

    @Test
    fun assignmentsOfAlbumsMissingFromTheLibraryAreKept() = runBlocking {
        // The repository knows nothing of the library: a dormant row stays until explicitly removed.
        val dormant = assignment(FRONT, "front-1.image", albumKey = AlbumArtworkIdentities.ownerKeyFor(listOf("rel:gone|Music/Gone")))
        repository.upsert(dormant)
        repository.upsert(assignment(FRONT, "front-2.image"))
        assertEquals(2, repository.getAll().size)
        assertEquals(dormant, repository.get(dormant.albumKey, FRONT))
    }

    @Test
    fun guardedWritesNeedATransactionRunner() {
        val readOnly = AlbumArtworkRepository(storage)
        assertThrows(UnsupportedOperationException::class.java) {
            runBlocking { readOnly.replace(assignment(FRONT, "front.image")) }
        }
    }
}
