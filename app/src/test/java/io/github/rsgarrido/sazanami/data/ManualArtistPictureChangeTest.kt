package io.github.rsgarrido.sazanami.data

import io.github.rsgarrido.sazanami.data.SavedArtistPictureProvenanceFixtures.provenance
import io.github.rsgarrido.sazanami.data.visual.VisualAssetReplacementCoordinator
import java.io.IOException
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The manual artist picture commit: a pick started before a backup restore must not overwrite
 * what the restore wrote, and every outcome deletes exactly one asset that is no longer used.
 */
class ManualArtistPictureChangeTest {
    private val storage = FakeArtistPictureStorage()
    private val repository = ArtistPictureRepository(storage, storage)
    private val replacements = VisualAssetReplacementCoordinator()
    private val identity = artistIdentity("Artist A")
    private val deleted = mutableListOf<String>()

    private fun assignment(reference: String, updatedAt: Long, online: Boolean = false) = ArtistPictureAssignment(
        identity.key, identity.normalizedName, reference, updatedAt, provenance = if (online) provenance() else null
    )

    /** Picks "picked.image"; [duringImport] runs while the file is imported, as a concurrent writer would. */
    private fun pick(duringImport: suspend () -> Unit = {}): ArtistPictureWriteResult = runBlocking {
        val generation = replacements.begin(identity.key)
        ManualArtistPictureChange.apply(
            repository = repository,
            replacements = replacements,
            identity = identity,
            generation = generation,
            importAsset = {
                duringImport()
                "picked.image"
            },
            deleteAsset = { deleted += it },
            now = { 50L }
        )
    }

    /** What an in-app restore does: its transaction changes the epoch and clears the table, then pictures are written back. */
    private suspend fun restore(vararg restored: ArtistPictureAssignment) {
        storage.epoch = "restored"
        storage.deleteAll()
        restored.forEach { repository.replace(it) }
    }

    @Test
    fun aPickWithNothingConcurrentReplacesThePictureAndDeletesTheOldAsset() {
        runBlocking { repository.upsert(assignment("old.image", 1L, online = true)) }
        val written = pick()
        assertEquals(ArtistPictureWriteResult.Written(assignment("old.image", 1L, online = true)), written)
        // A manual picture clears the online provenance with its asset.
        assertEquals(assignment("picked.image", 50L), runBlocking { repository.get(identity.key) })
        assertEquals(listOf("old.image"), deleted)
    }

    @Test
    fun aRestoreDuringThePickKeepsTheRestoredPicture() {
        runBlocking { repository.upsert(assignment("before-restore.image", 1L)) }
        val written = pick { restore(assignment("restored.image", 2L, online = true)) }
        assertEquals(ArtistPictureWriteResult.Restored, written)
        // Before the fix this pick overwrote the restored picture and deleted its asset.
        assertEquals(assignment("restored.image", 2L, online = true), runBlocking { repository.get(identity.key) })
        assertEquals(listOf("picked.image"), deleted)
    }

    @Test
    fun aRestoreThatLeavesTheArtistWithoutAPictureIsNotUndoneByThePick() {
        runBlocking { repository.upsert(assignment("before-restore.image", 1L)) }
        assertEquals(ArtistPictureWriteResult.Restored, pick { restore() })
        assertNull(runBlocking { repository.get(identity.key) })
        assertEquals(listOf("picked.image"), deleted)
    }

    @Test
    fun aPictureRestoredAfterThePickStartedIsNotOverwrittenEvenWithTheNewEpoch() {
        // The restore's transaction ran just before the pick read its baseline; the restored
        // picture itself is written while the file is still importing.
        runBlocking {
            storage.epoch = "restored"
            storage.deleteAll()
        }
        val written = pick { repository.replace(assignment("restored.image", 2L)) }
        assertTrue(written is ArtistPictureWriteResult.Changed)
        assertEquals("restored.image", runBlocking { repository.get(identity.key) }!!.assetReference)
        assertEquals(listOf("picked.image"), deleted)
    }

    @Test
    fun aLaterChangeOrRemovalSupersedesThePick() {
        runBlocking { repository.upsert(assignment("old.image", 1L)) }
        assertEquals(ArtistPictureWriteResult.Refused, pick { replacements.invalidate(identity.key) })
        assertEquals(assignment("old.image", 1L), runBlocking { repository.get(identity.key) })
        assertEquals(listOf("picked.image"), deleted)
    }

    @Test
    fun aFailedCommitDeletesOnlyTheImportedAsset() {
        val failing = object : ArtistPictureTransactions by storage {
            override suspend fun <T> inTransaction(block: suspend () -> T): T {
                // The baseline read succeeds; the commit's transaction fails.
                if (storage.transactions++ > 0) throw IOException("disk full")
                return block()
            }
        }
        val failingRepository = ArtistPictureRepository(storage, failing)
        runBlocking { storage.upsert(assignment("old.image", 1L).toEntity()) }
        assertThrows(IOException::class.java) {
            runBlocking {
                ManualArtistPictureChange.apply(
                    failingRepository, replacements, identity, replacements.begin(identity.key),
                    importAsset = { "picked.image" }, deleteAsset = { deleted += it }
                )
            }
        }
        assertEquals("old.image", runBlocking { repository.get(identity.key) }!!.assetReference)
        assertEquals(listOf("picked.image"), deleted)
    }

    @Test
    fun unknownArtistImportsNothing() {
        var imported = false
        assertThrows(IllegalArgumentException::class.java) {
            runBlocking {
                ManualArtistPictureChange.apply(
                    repository, replacements, UNKNOWN_ARTIST_IDENTITY, 1L,
                    importAsset = { imported = true; "x.image" }, deleteAsset = { deleted += it }
                )
            }
        }
        assertEquals(false, imported)
        assertTrue(deleted.isEmpty())
    }
}
