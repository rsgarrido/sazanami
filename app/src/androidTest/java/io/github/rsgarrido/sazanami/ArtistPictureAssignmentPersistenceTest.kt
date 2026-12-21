package io.github.rsgarrido.sazanami

import androidx.room.Room
import androidx.room.withTransaction
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import io.github.rsgarrido.sazanami.data.ArtistPictureAssignment
import io.github.rsgarrido.sazanami.data.ArtistPictureRepository
import io.github.rsgarrido.sazanami.data.ArtistPictureWriteResult
import io.github.rsgarrido.sazanami.data.SavedArtistPictureLicenseFamily
import io.github.rsgarrido.sazanami.data.SavedArtistPictureProvenance
import io.github.rsgarrido.sazanami.data.SavedArtistPictureTransformation
import io.github.rsgarrido.sazanami.data.backup.LyricsBackup
import io.github.rsgarrido.sazanami.data.local.AppDatabase
import io.github.rsgarrido.sazanami.data.local.ArtistPictureAssignmentEntity
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

/** Made-up provenance of an online artist picture, for device tests; no real records. */
internal fun syntheticArtistPictureProvenance(author: String? = "Synthetic Photographer") = SavedArtistPictureProvenance(
    sourceId = SavedArtistPictureProvenance.SOURCE_MUSICBRAINZ_WIKIMEDIA,
    musicBrainzArtistId = "0b30a7c9-3d47-4f5a-a6c6-5b5c0c0e7b88",
    wikidataEntityId = "Q42",
    commonsFileName = "Synthetic portrait.jpg",
    sourcePageUrl = "https" + "://commons.wikimedia.org/wiki/File:Synthetic_portrait.jpg",
    licenseFamily = SavedArtistPictureLicenseFamily.CC_BY_SA,
    licenseVersion = "4.0",
    licenseJurisdiction = null,
    author = author,
    credit = "Own work",
    usageTerms = "Creative Commons Attribution-Share Alike 4.0",
    attributionRequired = true,
    restrictions = listOf("personality"),
    originalMediaType = "image/jpeg",
    originalWidth = 4000,
    originalHeight = 3000,
    originalSizeBytes = 2_456_789L,
    retrievalProviderId = SavedArtistPictureProvenance.RETRIEVAL_PROVIDER_WIKIMEDIA,
    retrievedAtEpochMillis = 1_700_000_000_000L,
    requestedWidth = 1280,
    retrievedMediaType = "image/png",
    retrievedWidth = 1280,
    retrievedHeight = 960,
    retrievedSizeBytes = 123_456L,
    retrievedSha256 = "0123456789abcdef0123456789abcdef0123456789abcdef0123456789abcdef",
    transformations = listOf(
        SavedArtistPictureTransformation.SCALED_BY_PROVIDER,
        SavedArtistPictureTransformation.CONVERTED_BY_PROVIDER,
        SavedArtistPictureTransformation.SCALED_BY_APP,
        SavedArtistPictureTransformation.REENCODED_BY_APP
    )
)

@RunWith(AndroidJUnit4::class)
class ArtistPictureAssignmentPersistenceTest {
    private fun withDatabase(block: suspend (AppDatabase) -> Unit) = runBlocking {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val database = Room.inMemoryDatabaseBuilder(context, AppDatabase::class.java).build()
        try {
            block(database)
        } finally {
            database.close()
        }
    }

    @Test
    fun assignmentCanBeInsertedReplacedLookedUpAndRemoved() = withDatabase { database ->
        val dao = database.artistPictureAssignmentDao()
        val first = ArtistPictureAssignmentEntity(
            artistKey = "artist_abc",
            normalizedArtistName = "the warning",
            assetReference = "artist-abc-1.image",
            updatedAt = 1L
        )
        dao.upsert(first)
        assertEquals(first, dao.get(first.artistKey))

        val replacement = first.copy(
            assetReference = "artist-abc-2.image",
            updatedAt = 2L
        )
        dao.upsert(replacement)
        assertEquals(listOf(replacement), dao.getAll())

        dao.delete(first.artistKey)
        assertNull(dao.get(first.artistKey))
    }

    @Test
    fun provenanceIsPersistedWithItsAssetReferenceAndClearedByManualReplacement() = withDatabase { database ->
        val repository = ArtistPictureRepository(database)
        val online = ArtistPictureAssignment(
            "artist_abc", "the warning", "artist-abc-online.image", 2L, provenance = syntheticArtistPictureProvenance()
        )
        assertEquals(ArtistPictureWriteResult.Written(null), repository.replace(online))
        assertEquals(online, repository.get("artist_abc"))
        assertEquals(mapOf("artist_abc" to online), repository.observeAll().first())

        val manual = ArtistPictureAssignment("artist_abc", "the warning", "artist-abc-manual.image", 3L)
        assertEquals(ArtistPictureWriteResult.Written(online), repository.replace(manual))
        val row = database.artistPictureAssignmentDao().get("artist_abc")!!
        assertNull(row.provenanceSourceId)
        assertNull(row.provenanceAuthor)
        assertNull(row.provenanceRetrievedSha256)
        assertFalse(repository.get("artist_abc")!!.isFromOnlineSource)

        assertEquals(manual, repository.remove("artist_abc"))
        assertNull(repository.get("artist_abc"))
    }

    @Test
    fun incompleteStoredProvenanceIsReportedNotDropped() = withDatabase { database ->
        val repository = ArtistPictureRepository(database)
        repository.upsert(ArtistPictureAssignment("artist_abc", "the warning", "a.image", 1L, syntheticArtistPictureProvenance()))
        val dao = database.artistPictureAssignmentDao()
        dao.upsert(dao.get("artist_abc")!!.copy(provenanceAuthor = null))
        val read = repository.get("artist_abc")!!
        assertNull(read.provenance)
        assertTrue(read.hasUnreadableProvenance)
    }

    @Test
    fun aRestoreChangesTheEpochThatGuardedCommitsCheck() = withDatabase { database ->
        val repository = ArtistPictureRepository(database)
        val online = ArtistPictureAssignment("artist_abc", "the warning", "a.image", 1L, syntheticArtistPictureProvenance())
        val before = repository.readForReplacement("artist_abc")
        assertNull(before.current)

        database.withTransaction { LyricsBackup.restoreWithinTransaction(database, emptyList()) }

        assertEquals(ArtistPictureWriteResult.Restored, repository.replaceIfUnchanged(online, before.baseline) { true })
        assertNull(repository.get("artist_abc"))
        val after = repository.readForReplacement("artist_abc")
        assertTrue(repository.replaceIfUnchanged(online, after.baseline) { true } is ArtistPictureWriteResult.Written)
        assertEquals(online, repository.get("artist_abc"))
    }
}
