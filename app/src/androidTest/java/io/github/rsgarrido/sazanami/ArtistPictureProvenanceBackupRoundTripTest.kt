package io.github.rsgarrido.sazanami

import android.util.Base64
import androidx.datastore.preferences.preferencesDataStoreFile
import androidx.room.Room
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import io.github.rsgarrido.sazanami.data.ArtistPictureAssignment
import io.github.rsgarrido.sazanami.data.ArtistPictureRepository
import io.github.rsgarrido.sazanami.data.FavoritesRepository
import io.github.rsgarrido.sazanami.data.ListeningHistoryRepository
import io.github.rsgarrido.sazanami.data.PlaylistsRepository
import io.github.rsgarrido.sazanami.data.SavedArtistPictureProvenance
import io.github.rsgarrido.sazanami.data.artistIdentity
import io.github.rsgarrido.sazanami.data.backup.AppBackup
import io.github.rsgarrido.sazanami.data.backup.AppBackupJson
import io.github.rsgarrido.sazanami.data.backup.BackupArchive
import io.github.rsgarrido.sazanami.data.backup.BackupRepository
import io.github.rsgarrido.sazanami.data.local.AppDatabase
import io.github.rsgarrido.sazanami.data.preferences.AppPreferencesRepository
import io.github.rsgarrido.sazanami.data.visual.VisualAssetOwnerType
import io.github.rsgarrido.sazanami.data.visual.VisualAssetStore
import io.github.rsgarrido.sazanami.data.visual.VisualAssetVariant
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.File
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class ArtistPictureProvenanceBackupRoundTripTest {
    private lateinit var database: AppDatabase
    private lateinit var backups: BackupRepository

    /** Restores as release and benchmark builds do. */
    private lateinit var productionBackups: BackupRepository
    private lateinit var pictures: ArtistPictureRepository
    private lateinit var store: VisualAssetStore
    private lateinit var preferencesJob: Job
    private lateinit var preferencesFile: File

    private val online = artistIdentity("Synthetic Online Artist ${System.nanoTime()}")
    private val manual = artistIdentity("Synthetic Manual Artist ${System.nanoTime()}")
    private val png = Base64.decode(
        "iVBORw0KGgoAAAANSUhEUgAAAAEAAAABCAQAAAC1HAwCAAAAC0lEQVR42mNk+A8AAQUBAScY42YAAAAASUVORK5CYII=",
        Base64.DEFAULT
    )

    @Before
    fun setUp() = runBlocking {
        val context = InstrumentationRegistry.getInstrumentation().targetContext.applicationContext
        val preferencesFileName = "artist_picture_backup_${System.nanoTime()}.preferences_pb"
        preferencesFile = context.preferencesDataStoreFile(preferencesFileName)
        preferencesJob = SupervisorJob()
        val preferences = AppPreferencesRepository.create(
            context = context,
            scope = CoroutineScope(preferencesJob + Dispatchers.IO),
            dataStoreFileName = preferencesFileName,
            legacyStores = emptyList()
        )
        withTimeout(5_000) { preferences.awaitLoadedState() }
        database = Room.inMemoryDatabaseBuilder(context, AppDatabase::class.java).build()
        pictures = ArtistPictureRepository(database)
        store = VisualAssetStore(context)
        fun repository(restoresSyntheticArtwork: Boolean) = BackupRepository(
            context = context,
            favoritesRepository = FavoritesRepository(database.favoriteSongDao()),
            playlistsRepository = PlaylistsRepository(database.playlistDao()),
            listeningHistoryRepository = ListeningHistoryRepository(database.songPlayStatsDao()),
            appDatabase = database,
            appPreferencesRepository = preferences,
            restoresSyntheticArtwork = restoresSyntheticArtwork
        )
        backups = repository(restoresSyntheticArtwork = true)
        productionBackups = repository(restoresSyntheticArtwork = false)
    }

    @After
    fun tearDown() = runBlocking {
        try {
            if (::pictures.isInitialized) {
                pictures.getAll().forEach { store.delete(VisualAssetOwnerType.ARTIST_IMAGE, it.artistKey, it.assetReference) }
            }
            if (::database.isInitialized) database.close()
        } finally {
            if (::preferencesJob.isInitialized) preferencesJob.cancelAndJoin()
            if (::preferencesFile.isInitialized) {
                check(!preferencesFile.exists() || preferencesFile.delete()) { "Could not delete the test-owned preferences file" }
            }
        }
    }

    private suspend fun seed() {
        val onlineAsset = store.restoreVariants(VisualAssetOwnerType.ARTIST_IMAGE, online.key, png, png)
        pictures.upsert(
            ArtistPictureAssignment(online.key, online.normalizedName, onlineAsset.reference, 1L, syntheticArtistPictureProvenance())
        )
        val manualAsset = store.restoreVariants(VisualAssetOwnerType.ARTIST_IMAGE, manual.key, png, png)
        pictures.upsert(ArtistPictureAssignment(manual.key, manual.normalizedName, manualAsset.reference, 1L))
    }

    private fun roundTrip(backup: AppBackup): AppBackup {
        val output = ByteArrayOutputStream()
        BackupArchive.write(backup, output)
        return BackupArchive.read(ByteArrayInputStream(output.toByteArray()))
    }

    @Test
    fun provenanceSurvivesABackupRoundTripWithItsPicture() = runBlocking {
        seed()
        val before = pictures.getAll().associateBy { it.artistKey }
        val backup = roundTrip(backups.createBackup())
        assertEquals(AppBackupJson.CURRENT_SCHEMA_VERSION, backup.schemaVersion)

        val result = backups.restoreBackup(backup)
        assertEquals(2, result.visualAssetCount)
        assertEquals(0, result.artistPicturesWithoutProvenanceCount)

        val restored = pictures.getAll().associateBy { it.artistKey }
        assertEquals(syntheticArtistPictureProvenance(), restored.getValue(online.key).provenance)
        assertNull(restored.getValue(manual.key).provenance)
        listOf(online.key, manual.key).forEach { key ->
            val reference = restored.getValue(key).assetReference
            assertNotEquals("Restored under a fresh reference", before.getValue(key).assetReference, reference)
            assertNotNull(store.file(VisualAssetOwnerType.ARTIST_IMAGE, key, reference, VisualAssetVariant.DISPLAY))
            // The replaced pre-restore assets are deleted.
            assertNull(store.file(VisualAssetOwnerType.ARTIST_IMAGE, key, before.getValue(key).assetReference, VisualAssetVariant.DISPLAY))
        }
    }

    @Test
    fun anOnlinePictureWithIncompleteAttributionIsNotRestoredAsManual() = runBlocking {
        seed()
        val exported = roundTrip(backups.createBackup())
        val damaged = exported.copy(
            visualAssets = exported.visualAssets.map { asset ->
                asset.artistPictureProvenance?.let { asset.copy(artistPictureProvenance = it.copy(author = null)) } ?: asset
            },
            visualAssetPayloads = exported.visualAssetPayloads.map { payload ->
                val provenance = payload.metadata.artistPictureProvenance ?: return@map payload
                payload.copy(metadata = payload.metadata.copy(artistPictureProvenance = provenance.copy(author = null)))
            }
        )

        val result = backups.restoreBackup(damaged)
        assertEquals(1, result.visualAssetCount)
        assertEquals(1, result.artistPicturesWithoutProvenanceCount)
        assertNull("Never restored without its attribution", pictures.get(online.key))
        assertNull(pictures.get(manual.key)!!.provenance)
    }

    private val made = artistIdentity("Synthetic Made Up Artist ${System.nanoTime()}")
    private val madeProvenance = syntheticArtistPictureProvenance().copy(sourceId = SavedArtistPictureProvenance.SOURCE_SYNTHETIC)

    private suspend fun seedMadeUpPicture() {
        val asset = store.restoreVariants(VisualAssetOwnerType.ARTIST_IMAGE, made.key, png, png)
        pictures.upsert(ArtistPictureAssignment(made.key, made.normalizedName, asset.reference, 1L, madeProvenance))
    }

    @Test
    fun aDebugBuildRestoresASyntheticPictureAsSynthetic() = runBlocking {
        seedMadeUpPicture()
        val result = backups.restoreBackup(roundTrip(backups.createBackup()))
        assertEquals(1 to 0, result.visualAssetCount to result.artistPicturesSyntheticCount)
        assertEquals(madeProvenance, pictures.get(made.key)!!.provenance)
    }

    @Test
    fun aProductionBuildRestoresEverythingButTheSyntheticPicture() = runBlocking {
        seed()
        seedMadeUpPicture()
        val exported = roundTrip(backups.createBackup())
        assertEquals(1, productionBackups.summarizeRestore(exported).artistPicturesSyntheticCount)
        // A second synthetic entry, for the artist whose manual picture is restored before it.
        val manualPayload = exported.visualAssetPayloads.single { it.metadata.ownerKey == manual.key }
        val madePayload = exported.visualAssetPayloads.single { it.metadata.ownerKey == made.key }
        val competing = manualPayload.copy(
            metadata = manualPayload.metadata.copy(artistPictureProvenance = madePayload.metadata.artistPictureProvenance)
        )

        val result = productionBackups.restoreBackup(
            exported.copy(visualAssetPayloads = exported.visualAssetPayloads + competing)
        )

        assertEquals(2, result.visualAssetCount)
        assertEquals(2, result.artistPicturesSyntheticCount)
        assertEquals(0, result.artistPicturesWithoutProvenanceCount)
        assertNull("Neither synthetic nor manual", pictures.get(made.key))
        assertEquals(syntheticArtistPictureProvenance(), pictures.get(online.key)!!.provenance)
        val kept = pictures.get(manual.key)!!
        assertFalse(kept.isFromOnlineSource)
        // No image file was imported for either rejected entry.
        assertEquals(emptyList<String>(), storedReferences(made.key))
        assertEquals(listOf(kept.assetReference), storedReferences(manual.key))
    }

    private fun storedReferences(artistKey: String): List<String> {
        val files = InstrumentationRegistry.getInstrumentation().targetContext.applicationContext.filesDir
        return File(files, "visual_assets/${VisualAssetOwnerType.ARTIST_IMAGE.cacheNamespace}/$artistKey").list().orEmpty().toList()
    }

    @Test
    fun aPictureWithUnreadableProvenanceIsLeftOutOfTheBackup() = runBlocking {
        seed()
        val dao = database.artistPictureAssignmentDao()
        dao.upsert(dao.get(online.key)!!.copy(provenanceLicenseFamily = "UNKNOWN"))
        val backup = roundTrip(backups.createBackup())
        assertEquals(listOf(manual.key), backup.visualAssets.map { it.ownerKey })
    }
}
