package io.github.rsgarrido.sazanami

import android.net.Uri
import android.util.Base64
import androidx.datastore.preferences.preferencesDataStoreFile
import androidx.room.Room
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import io.github.rsgarrido.sazanami.data.AlbumArtworkAssetMaintenance
import io.github.rsgarrido.sazanami.data.AlbumArtworkAssignment
import io.github.rsgarrido.sazanami.data.AlbumArtworkCompatibility
import io.github.rsgarrido.sazanami.data.AlbumArtworkIdentity
import io.github.rsgarrido.sazanami.data.AlbumArtworkRepository
import io.github.rsgarrido.sazanami.data.AlbumArtworkSide
import io.github.rsgarrido.sazanami.data.AlbumArtworkWriteResult
import io.github.rsgarrido.sazanami.data.FavoritesRepository
import io.github.rsgarrido.sazanami.data.ListeningHistoryRepository
import io.github.rsgarrido.sazanami.data.PlaylistsRepository
import io.github.rsgarrido.sazanami.data.SavedAlbumArtworkProvenance
import io.github.rsgarrido.sazanami.data.Song
import io.github.rsgarrido.sazanami.data.albumArtworkIdentities
import io.github.rsgarrido.sazanami.data.backup.AlbumArtworkRestoreCounts
import io.github.rsgarrido.sazanami.data.backup.AppBackup
import io.github.rsgarrido.sazanami.data.backup.AppBackupJson
import io.github.rsgarrido.sazanami.data.backup.BackupArchive
import io.github.rsgarrido.sazanami.data.backup.BackupRepository
import io.github.rsgarrido.sazanami.data.local.AppDatabase
import io.github.rsgarrido.sazanami.data.preferences.AppPreferencesRepository
import io.github.rsgarrido.sazanami.data.resolveLibraryAlbums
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
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith

/**
 * App-managed album artwork through a real backup archive, a real database and the real visual
 * asset store: round trips with and without provenance, front/back independence, moved and cross-volume albums, a
 * different album in the old folder, older backups, the restore epoch, and orphan maintenance.
 */
@RunWith(AndroidJUnit4::class)
class AlbumArtworkBackupRestoreTest {
    private val context = InstrumentationRegistry.getInstrumentation().targetContext.applicationContext
    private lateinit var database: AppDatabase
    private lateinit var backups: BackupRepository

    /** Restores as release and benchmark builds do. */
    private lateinit var productionBackups: BackupRepository
    private lateinit var albums: AlbumArtworkRepository
    private lateinit var store: VisualAssetStore
    private lateinit var preferencesJob: Job
    private lateinit var preferencesFile: File
    private val maintenanceRoot = File(context.cacheDir, "album_artwork_maintenance_${System.nanoTime()}")

    private val run = System.nanoTime()
    private val png = Base64.decode(
        "iVBORw0KGgoAAAANSUhEUgAAAAEAAAABCAQAAAC1HAwCAAAAC0lEQVR42mNk+A8AAQUBAScY42YAAAAASUVORK5CYII=",
        Base64.DEFAULT
    )

    private fun songs(
        folder: String,
        volume: String = "external_primary",
        album: String = "Synthetic Album $run",
        artist: String = "Synthetic Artist",
        titlePrefix: String = "Track",
        idBase: Long = 1L
    ): List<Song> = (0 until 2).map { offset ->
        val id = idBase + offset
        val folderPath = "/storage/$volume/$folder"
        Song(
            id = id,
            title = "$titlePrefix ${offset + 1}",
            artist = artist,
            album = album,
            trackNumber = offset + 1,
            duration = 200_000L + offset,
            uri = Uri.parse("content://media/$volume/audio/media/$id"),
            filePath = "$folderPath/$id.flac",
            folderPath = folderPath,
            albumArtUri = null,
            albumArtist = artist,
            volumeName = volume,
            displayName = "$id.flac",
            relativePath = "$folder/"
        )
    }

    private fun identityOf(songs: List<Song>): AlbumArtworkIdentity =
        albumArtworkIdentities(resolveLibraryAlbums(songs)).values.single()

    private val original by lazy { identityOf(songs("Music/Synthetic $run/Album")) }
    private val absent by lazy { identityOf(songs("Music/Synthetic $run/Gone", album = "Gone $run", idBase = 50)) }

    @Before
    fun setUp() = runBlocking {
        val preferencesFileName = "album_artwork_backup_${System.nanoTime()}.preferences_pb"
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
        albums = AlbumArtworkRepository(database)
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
            if (::albums.isInitialized) {
                albums.getAll().forEach { store.delete(it.side.ownerType(), it.albumKey, it.assetReference) }
            }
            seeded.forEach { (side, key, reference) -> store.delete(side.ownerType(), key, reference) }
            maintenanceRoot.deleteRecursively()
            if (::database.isInitialized) database.close()
        } finally {
            if (::preferencesJob.isInitialized) preferencesJob.cancelAndJoin()
            if (::preferencesFile.isInitialized) {
                check(!preferencesFile.exists() || preferencesFile.delete()) { "Could not delete the test-owned preferences file" }
            }
        }
    }

    private val seeded = mutableListOf<Triple<AlbumArtworkSide, String, String>>()

    private fun AlbumArtworkSide.ownerType() = when (this) {
        AlbumArtworkSide.FRONT -> VisualAssetOwnerType.ALBUM_FRONT_ARTWORK
        AlbumArtworkSide.BACK -> VisualAssetOwnerType.ALBUM_BACK_ARTWORK
    }

    /** As a debug build's made-up source would record it. */
    private fun syntheticProvenance(image: Int, vararg types: String) = SavedAlbumArtworkProvenance(
        sourceId = SavedAlbumArtworkProvenance.SOURCE_SYNTHETIC,
        musicBrainzReleaseId = "00000000-0000-4000-9000-000000000001",
        imageId = "900000000000000100$image",
        reportedTypes = types.toList(),
        communityApproved = true,
        comment = "Synthetic \u00e9dition",
        requestedSizePixels = 500,
        retrievedMediaType = "image/png",
        retrievedWidth = 500,
        retrievedHeight = 500,
        acquiredAtEpochMillis = 1_700_000_000_000L
    )

    private suspend fun seed(
        identity: AlbumArtworkIdentity,
        side: AlbumArtworkSide,
        provenance: SavedAlbumArtworkProvenance? = null
    ): AlbumArtworkAssignment {
        val asset = store.restoreVariants(side.ownerType(), identity.ownerKey, png, png)
        seeded += Triple(side, identity.ownerKey, asset.reference)
        val assignment = AlbumArtworkAssignment(identity.ownerKey, side, asset.reference, 1L, identity.descriptor, provenance)
        albums.upsert(assignment)
        return assignment
    }

    private fun exists(assignment: AlbumArtworkAssignment) =
        store.file(assignment.side.ownerType(), assignment.albumKey, assignment.assetReference, VisualAssetVariant.DISPLAY) != null

    private fun roundTrip(backup: AppBackup): AppBackup {
        val output = ByteArrayOutputStream()
        BackupArchive.write(backup, output)
        return BackupArchive.read(ByteArrayInputStream(output.toByteArray()))
    }

    @Test
    fun frontBackAndDormantArtworkSurviveARoundTrip() = runBlocking {
        val front = seed(original, AlbumArtworkSide.FRONT)
        val back = seed(original, AlbumArtworkSide.BACK)
        val dormant = seed(absent, AlbumArtworkSide.FRONT)
        val backup = roundTrip(backups.createBackup())
        assertEquals(AppBackupJson.CURRENT_SCHEMA_VERSION, backup.schemaVersion)
        assertTrue(backup.includesAlbumArtwork)
        assertEquals(3, backup.visualAssetPayloads.count { it.metadata.albumArtwork != null })

        val result = backups.restoreBackup(backup, albumArtworkLibrary = { listOf(original) })

        assertEquals(AlbumArtworkRestoreCounts(restored = 2, dormant = 1), result.albumArtwork)
        val restoredFront = assertNotNull(albums.get(original.ownerKey, AlbumArtworkSide.FRONT))
        val restoredBack = assertNotNull(albums.get(original.ownerKey, AlbumArtworkSide.BACK))
        val restoredDormant = assertNotNull(albums.get(absent.ownerKey, AlbumArtworkSide.FRONT))
        listOf(front to restoredFront, back to restoredBack, dormant to restoredDormant).forEach { (before, after) ->
            assertNotEquals("Restored under a fresh reference", before.assetReference, after.assetReference)
            assertTrue(exists(after))
            assertFalse("The replaced asset is deleted after the commit", exists(before))
        }
        assertEquals(original.descriptor, restoredFront.descriptor)
        assertEquals(absent.descriptor, restoredDormant.descriptor)
    }

    @Test
    fun activeAndDormantProvenanceSurvivesARoundTripNextToManualArtwork() = runBlocking {
        val online = syntheticProvenance(1, "Front", "Spine")
        val dormant = syntheticProvenance(2)
        seed(original, AlbumArtworkSide.BACK, online)
        seed(original, AlbumArtworkSide.FRONT)
        seed(absent, AlbumArtworkSide.FRONT, dormant)

        val result = backups.restoreBackup(roundTrip(backups.createBackup()), albumArtworkLibrary = { listOf(original) })

        assertEquals(AlbumArtworkRestoreCounts(restored = 2, dormant = 1), result.albumArtwork)
        assertEquals("Whatever its types, on the side it was assigned to", online, albums.get(original.ownerKey, AlbumArtworkSide.BACK)?.provenance)
        assertFalse(assertNotNull(albums.get(original.ownerKey, AlbumArtworkSide.FRONT)).isFromOnlineSource)
        assertEquals(dormant, albums.get(absent.ownerKey, AlbumArtworkSide.FRONT)?.provenance)
    }

    @Test
    fun aProductionBuildRestoresEverythingButSyntheticArtwork() = runBlocking {
        val real = syntheticProvenance(1).copy(
            sourceId = SavedAlbumArtworkProvenance.SOURCE_MUSICBRAINZ_COVER_ART,
            musicBrainzReleaseId = "11111111-2222-4333-8444-555555555555"
        )
        seed(original, AlbumArtworkSide.FRONT, syntheticProvenance(1, "Front"))
        seed(original, AlbumArtworkSide.BACK)
        seed(absent, AlbumArtworkSide.FRONT, syntheticProvenance(2))
        seed(absent, AlbumArtworkSide.BACK, real)
        val exported = roundTrip(backups.createBackup())
        assertEquals(2, productionBackups.summarizeRestore(exported).albumArtworkSyntheticCount)

        val result = productionBackups.restoreBackup(exported, albumArtworkLibrary = { listOf(original) })

        assertEquals(AlbumArtworkRestoreCounts(restored = 1, dormant = 1, synthetic = 2), result.albumArtwork)
        assertFalse(assertNotNull(albums.get(original.ownerKey, AlbumArtworkSide.BACK)).isFromOnlineSource)
        assertEquals(real, albums.get(absent.ownerKey, AlbumArtworkSide.BACK)?.provenance)
        listOf(original, absent).forEach { album ->
            assertNull("Neither synthetic nor manual", albums.get(album.ownerKey, AlbumArtworkSide.FRONT))
            val directory = File(
                context.filesDir,
                "visual_assets/${AlbumArtworkSide.FRONT.ownerType().cacheNamespace}/${album.ownerKey}"
            )
            assertEquals("No image file was imported", emptyList<String>(), directory.list().orEmpty().toList())
        }
    }

    @Test
    fun artworkWithUnreadableProvenanceIsNeitherExportedNorRestoredAsManual() = runBlocking {
        seed(original, AlbumArtworkSide.FRONT, syntheticProvenance(1, "Front"))
        seed(original, AlbumArtworkSide.BACK)
        val exported = roundTrip(backups.createBackup())
        val damaged = exported.copy(
            visualAssetPayloads = exported.visualAssetPayloads.map { payload ->
                val recorded = payload.metadata.albumArtworkProvenance ?: return@map payload
                payload.copy(metadata = payload.metadata.copy(albumArtworkProvenance = recorded.copy(formatVersion = 99)))
            }
        ).let { it.copy(visualAssets = it.visualAssetPayloads.map { payload -> payload.metadata }) }

        val result = backups.restoreBackup(damaged, albumArtworkLibrary = { listOf(original) })
        assertEquals(AlbumArtworkRestoreCounts(restored = 1, unreadableProvenance = 1), result.albumArtwork)
        assertNull(albums.get(original.ownerKey, AlbumArtworkSide.FRONT))
        assertNotNull(albums.get(original.ownerKey, AlbumArtworkSide.BACK))

        // The same for a stored row: left out of the backup, and counted.
        val dao = database.albumArtworkAssignmentDao()
        dao.upsert(assertNotNull(dao.get(original.ownerKey, "BACK")).copy(provenanceSourceId = "future_source"))
        val incomplete = backups.createBackup()
        assertEquals(0, incomplete.visualAssets.count { it.albumArtwork != null })
        assertEquals(1, incomplete.albumArtworkNotExported)
    }

    @Test
    fun anAlbumOnAnotherVolumeReceivesItsArtworkAndADifferentAlbumInItsFolderDoesNot() = runBlocking {
        seed(original, AlbumArtworkSide.FRONT)
        seed(original, AlbumArtworkSide.BACK)
        val backup = roundTrip(backups.createBackup())

        val otherVolume = identityOf(songs("Music/Synthetic $run/Album", volume = "abcd-1234", idBase = 10))
        val moved = backups.restoreBackup(backup, albumArtworkLibrary = { listOf(otherVolume) })
        assertEquals(AlbumArtworkRestoreCounts(restored = 2), moved.albumArtwork)
        assertNotNull(albums.get(otherVolume.ownerKey, AlbumArtworkSide.FRONT))
        assertNull(albums.get(original.ownerKey, AlbumArtworkSide.FRONT))

        val impostor = identityOf(
            songs("Music/Synthetic $run/Album", album = "Different $run", artist = "Someone Else", titlePrefix = "Other", idBase = 20)
        )
        assertEquals(original.ownerKey, impostor.ownerKey)
        val kept = backups.restoreBackup(backup, albumArtworkLibrary = { listOf(impostor) })
        assertEquals(AlbumArtworkRestoreCounts(dormant = 2), kept.albumArtwork)
        // Kept dormant, as recorded; never applicable to the album now in that folder.
        AlbumArtworkSide.entries.forEach { side ->
            val dormant = assertNotNull(albums.get(original.ownerKey, side))
            assertEquals(original.descriptor, dormant.descriptor)
            assertFalse(AlbumArtworkCompatibility.appliesTo(dormant, impostor))
            assertTrue(AlbumArtworkCompatibility.appliesTo(dormant, original))
        }
    }

    @Test
    fun artworkRestoredBeforeTheLibraryLoadsStaysDormantUntilACompatibleAlbumIsFound() = runBlocking {
        val front = seed(original, AlbumArtworkSide.FRONT)
        seed(original, AlbumArtworkSide.BACK)
        val backup = roundTrip(backups.createBackup())

        // The library is not known yet: nothing is matched, everything is kept as recorded.
        val result = backups.restoreBackup(backup, albumArtworkLibrary = { null })
        assertEquals(AlbumArtworkRestoreCounts(dormant = 2), result.albumArtwork)
        val restoredFront = assertNotNull(albums.get(original.ownerKey, AlbumArtworkSide.FRONT))
        val restoredBack = assertNotNull(albums.get(original.ownerKey, AlbumArtworkSide.BACK))
        assertNotEquals(front.assetReference, restoredFront.assetReference)
        listOf(restoredFront, restoredBack).forEach { restored ->
            assertTrue(exists(restored))
            assertEquals(original.descriptor, restored.descriptor)
        }

        // The library loads with the album that was saved: both sides apply.
        val sameAlbum = identityOf(songs("Music/Synthetic $run/Album"))
        assertEquals(original.ownerKey, sameAlbum.ownerKey)
        assertTrue(AlbumArtworkCompatibility.appliesTo(restoredFront, sameAlbum))
        assertTrue(AlbumArtworkCompatibility.appliesTo(restoredBack, sameAlbum))

        // Or with a completely different album in that folder: neither side applies, and both
        // stay stored, unchanged, with their images.
        val different = identityOf(
            songs("Music/Synthetic $run/Album", album = "Different $run", artist = "Someone Else", titlePrefix = "Other", idBase = 30)
        )
        assertEquals(original.ownerKey, different.ownerKey)
        assertFalse(AlbumArtworkCompatibility.appliesTo(restoredFront, different))
        assertFalse(AlbumArtworkCompatibility.appliesTo(restoredBack, different))
        assertEquals(restoredFront, albums.get(original.ownerKey, AlbumArtworkSide.FRONT))
        assertTrue(exists(restoredFront) && exists(restoredBack))
    }

    @Test
    fun anOlderBackupKeepsTheAlbumArtworkAlreadyInTheApp() = runBlocking {
        val front = seed(original, AlbumArtworkSide.FRONT)
        val back = seed(original, AlbumArtworkSide.BACK)
        val current = backups.createBackup()
        val older = AppBackupJson.decodeBackup(
            AppBackupJson.encodeBackup(current.copy(schemaVersion = 20, visualAssets = emptyList(), visualAssetPayloads = emptyList()))
        )
        assertFalse(older.includesAlbumArtwork)

        val result = backups.restoreBackup(older, albumArtworkLibrary = { listOf(original) })

        assertEquals(AlbumArtworkRestoreCounts(keptFromBeforeRestore = 2), result.albumArtwork)
        assertEquals(front, albums.get(original.ownerKey, AlbumArtworkSide.FRONT))
        assertEquals(back, albums.get(original.ownerKey, AlbumArtworkSide.BACK))
        assertTrue(exists(front) && exists(back))
    }

    @Test
    fun aWriteStartedBeforeTheRestoreCannotOverwriteTheRestoredArtwork() = runBlocking {
        seed(original, AlbumArtworkSide.FRONT)
        val backup = roundTrip(backups.createBackup())
        // A change that read its baseline before the restore commits only after it.
        val baseline = albums.readForReplacement(original.ownerKey, AlbumArtworkSide.FRONT).baseline
        backups.restoreBackup(backup, albumArtworkLibrary = { listOf(original) })
        val restored = albums.get(original.ownerKey, AlbumArtworkSide.FRONT)

        val late = AlbumArtworkAssignment(original.ownerKey, AlbumArtworkSide.FRONT, "late.image", 99L, original.descriptor)
        assertEquals(AlbumArtworkWriteResult.Restored, albums.replaceIfUnchanged(late, baseline) { true })
        assertEquals(restored, albums.get(original.ownerKey, AlbumArtworkSide.FRONT))
    }

    @Test
    fun maintenanceDeletesOnlyUnassignedAlbumArtworkNamedByTheStore() = runBlocking {
        val front = VisualAssetOwnerType.ALBUM_FRONT_ARTWORK
        fun create(type: VisualAssetOwnerType, key: String, name: String) = File(maintenanceRoot, "${type.cacheNamespace}/$key/$name").apply {
            mkdirs()
            File(this, "display.webp").writeBytes(png)
        }
        val assigned = seed(original, AlbumArtworkSide.FRONT)
        val kept = create(front, original.ownerKey, assigned.assetReference)
        val orphan = create(front, original.ownerKey, VisualAssetStore.newReference(front, original.ownerKey))
        val artist = create(VisualAssetOwnerType.ARTIST_IMAGE, "artist_key", VisualAssetStore.newReference(VisualAssetOwnerType.ARTIST_IMAGE, "artist_key"))

        val report = AlbumArtworkAssetMaintenance(
            visualAssetRoot = maintenanceRoot,
            storedReferences = { database.albumArtworkAssignmentDao().getAll().mapTo(hashSetOf()) { it.assetReference } },
            minimumAgeMillis = 0L
        ).run()

        assertEquals(1, report.deleted)
        assertTrue(kept.exists())
        assertFalse(orphan.exists())
        assertTrue("Other visual assets are never examined", artist.exists())
    }

    private fun <T> assertNotNull(value: T?): T {
        org.junit.Assert.assertNotNull(value)
        return value!!
    }
}
