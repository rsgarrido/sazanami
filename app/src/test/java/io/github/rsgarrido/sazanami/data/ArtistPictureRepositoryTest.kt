package io.github.rsgarrido.sazanami.data

import io.github.rsgarrido.sazanami.data.SavedArtistPictureProvenanceFixtures.provenance
import io.github.rsgarrido.sazanami.data.local.ArtistPictureAssignmentDao
import io.github.rsgarrido.sazanami.data.local.ArtistPictureAssignmentEntity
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
internal class FakeArtistPictureStorage : ArtistPictureAssignmentDao, ArtistPictureTransactions {
    val rows = MutableStateFlow<Map<String, ArtistPictureAssignmentEntity>>(emptyMap())
    @Volatile var epoch = "initial"
    @Volatile var transactions = 0

    override fun observeAll(): Flow<List<ArtistPictureAssignmentEntity>> = MutableStateFlow(rows.value.values.sortedBy { it.artistKey })

    override suspend fun getAll(): List<ArtistPictureAssignmentEntity> = rows.value.values.sortedBy { it.artistKey }

    override suspend fun get(artistKey: String): ArtistPictureAssignmentEntity? = rows.value[artistKey]

    override suspend fun upsert(assignment: ArtistPictureAssignmentEntity) {
        rows.value = rows.value + (assignment.artistKey to assignment)
    }

    override suspend fun delete(artistKey: String) {
        rows.value = rows.value - artistKey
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

class ArtistPictureRepositoryTest {
    private val storage = FakeArtistPictureStorage()
    private val repository = ArtistPictureRepository(storage, storage)

    private fun manual(reference: String = "artist-a-1.image", updatedAt: Long = 1L) =
        ArtistPictureAssignment("artist_a", "artist a", reference, updatedAt)

    private fun online(reference: String = "artist-a-2.image", updatedAt: Long = 2L) =
        manual(reference, updatedAt).copy(provenance = provenance())

    @Test fun provenanceIsPersistedTogetherWithItsAssetReference() = runBlocking {
        repository.upsert(online())
        val row = storage.rows.value.getValue("artist_a")
        assertEquals("artist-a-2.image", row.assetReference)
        assertEquals("CC_BY_SA", row.provenanceLicenseFamily)
        assertEquals("personality", row.provenanceRestrictions)
        assertEquals("SCALED_BY_PROVIDER,REENCODED_BY_APP", row.provenanceTransformations)
        assertEquals(online(), repository.get("artist_a"))
        assertTrue(repository.get("artist_a")!!.isFromOnlineSource)
    }

    @Test fun existingManualAssignmentsReadAsManual() = runBlocking {
        storage.upsert(ArtistPictureAssignmentEntity("artist_a", "artist a", "artist-a-1.image", 1L))
        val read = repository.get("artist_a")!!
        assertNull(read.provenance)
        assertFalse(read.hasUnreadableProvenance)
        assertFalse(read.isFromOnlineSource)
    }

    @Test fun manualReplacementClearsOnlineProvenance() = runBlocking {
        repository.upsert(online())
        val written = repository.replace(manual(reference = "artist-a-3.image", updatedAt = 3L))
        assertEquals(ArtistPictureWriteResult.Written(online()), written)
        val row = storage.rows.value.getValue("artist_a")
        assertNull(row.provenanceSourceId)
        assertNull(row.provenanceAuthor)
        assertNull(row.provenanceTransformations)
        assertFalse(repository.get("artist_a")!!.isFromOnlineSource)
    }

    @Test fun incompleteStoredProvenanceIsNeverReadAsManual() = runBlocking {
        val complete = online().toEntity()
        storage.upsert(complete.copy(provenanceAuthor = null))
        val read = repository.get("artist_a")!!
        assertNull(read.provenance)
        assertTrue(read.hasUnreadableProvenance)
        assertTrue(read.isFromOnlineSource)
        // It cannot be written back as it is, so it can never silently become a manual picture.
        assertThrows(IllegalArgumentException::class.java) { runBlocking { repository.upsert(read) } }
        storage.upsert(complete.copy(provenanceTransformations = "REENCODED_BY_APP,UNKNOWN"))
        assertTrue(repository.get("artist_a")!!.hasUnreadableProvenance)
    }

    @Test fun guardedReplaceRefusesWithoutWriting() = runBlocking {
        repository.upsert(manual())
        assertEquals(ArtistPictureWriteResult.Refused, repository.replace(online()) { false })
        assertEquals(manual(), repository.get("artist_a"))
    }

    @Test fun replaceIfUnchangedCommitsOnlyAgainstItsBaseline() = runBlocking {
        repository.upsert(manual())
        val state = repository.readForReplacement("artist_a")
        assertEquals(manual(), state.current)

        // Another writer replaced the picture since the baseline was read.
        repository.upsert(manual(reference = "artist-a-9.image", updatedAt = 9L))
        val changed = repository.replaceIfUnchanged(online(), state.baseline) { true }
        assertTrue(changed is ArtistPictureWriteResult.Changed)
        assertEquals("artist-a-9.image", repository.get("artist_a")!!.assetReference)

        // A backup restore changed the epoch.
        val fresh = repository.readForReplacement("artist_a").baseline
        storage.epoch = "restored"
        assertEquals(ArtistPictureWriteResult.Restored, repository.replaceIfUnchanged(online(), fresh) { true })

        // The guard is evaluated last, inside the transaction.
        val current = repository.readForReplacement("artist_a").baseline
        var guardCalls = 0
        assertEquals(ArtistPictureWriteResult.Refused, repository.replaceIfUnchanged(online(), current) { guardCalls++; false })
        assertEquals(1, guardCalls)

        val written = repository.replaceIfUnchanged(online(), current) { true }
        assertEquals(ArtistPictureWriteResult.Written(manual(reference = "artist-a-9.image", updatedAt = 9L)), written)
        assertEquals(online(), repository.get("artist_a"))
    }

    @Test fun baselineForNoPictureRefusesOnceOneAppears() = runBlocking {
        val none = repository.readForReplacement("artist_a")
        assertNull(none.current)
        repository.upsert(manual())
        assertTrue(repository.replaceIfUnchanged(online(), none.baseline) { true } is ArtistPictureWriteResult.Changed)
        assertEquals(manual(), repository.get("artist_a"))
    }

    @Test fun removalReturnsExactlyWhatItRemoved() = runBlocking {
        assertNull(repository.remove("artist_a"))
        repository.upsert(online())
        assertEquals(online(), repository.remove("artist_a"))
        assertNull(repository.get("artist_a"))
    }

    @Test fun guardedWritesNeedATransactionRunner() {
        val readOnly = ArtistPictureRepository(storage)
        assertThrows(UnsupportedOperationException::class.java) { runBlocking { readOnly.replace(manual()) } }
    }
}
