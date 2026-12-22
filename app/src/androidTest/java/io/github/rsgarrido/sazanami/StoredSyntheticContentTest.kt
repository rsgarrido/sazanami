package io.github.rsgarrido.sazanami

import android.net.Uri
import android.util.Base64
import androidx.datastore.preferences.preferencesDataStoreFile
import androidx.room.Room
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import io.github.rsgarrido.sazanami.data.AlbumArtworkAssignment
import io.github.rsgarrido.sazanami.data.AlbumArtworkRepository
import io.github.rsgarrido.sazanami.data.AlbumArtworkSide
import io.github.rsgarrido.sazanami.data.ArtistPictureAssignment
import io.github.rsgarrido.sazanami.data.ArtistPictureRepository
import io.github.rsgarrido.sazanami.data.FavoritesRepository
import io.github.rsgarrido.sazanami.data.ListeningHistoryRepository
import io.github.rsgarrido.sazanami.data.ManagedAlbumArtworkUris
import io.github.rsgarrido.sazanami.data.PlaylistsRepository
import io.github.rsgarrido.sazanami.data.SavedAlbumArtworkProvenance
import io.github.rsgarrido.sazanami.data.SavedArtistPictureProvenance
import io.github.rsgarrido.sazanami.data.Song
import io.github.rsgarrido.sazanami.data.SongReference
import io.github.rsgarrido.sazanami.data.albumArtworkIdentities
import io.github.rsgarrido.sazanami.data.artistIdentity
import io.github.rsgarrido.sazanami.data.backup.BackupArchive
import io.github.rsgarrido.sazanami.data.backup.BackupRepository
import io.github.rsgarrido.sazanami.data.local.AppDatabase
import io.github.rsgarrido.sazanami.data.local.LyricsOverrideEntity
import io.github.rsgarrido.sazanami.data.preferences.AppPreferencesRepository
import io.github.rsgarrido.sazanami.data.resolveLibraryAlbums
import io.github.rsgarrido.sazanami.data.visual.VisualAssetOwnerType
import io.github.rsgarrido.sazanami.data.visual.VisualAssetStore
import io.github.rsgarrido.sazanami.data.visual.VisualAssetVariant
import io.github.rsgarrido.sazanami.lyrics.LrcParser
import io.github.rsgarrido.sazanami.lyrics.LyricsOverrideStore
import io.github.rsgarrido.sazanami.lyrics.LyricsTiming
import io.github.rsgarrido.sazanami.player.AndroidAutoCatalogRepository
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
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith

/** Synthetic lyrics in a restored backup, and synthetic artwork already stored, as each build type treats them. */
@RunWith(AndroidJUnit4::class)
class StoredSyntheticContentTest {
    private val context = InstrumentationRegistry.getInstrumentation().targetContext.applicationContext
    private lateinit var database: AppDatabase
    private lateinit var preferences: AppPreferencesRepository
    private lateinit var preferencesJob: Job
    private lateinit var preferencesFile: File
    private val store = VisualAssetStore(context)
    private val createdAssets = mutableListOf<Triple<VisualAssetOwnerType, String, String>>()
    private val png = Base64.decode(
        "iVBORw0KGgoAAAANSUhEUgAAAAEAAAABCAQAAAC1HAwCAAAAC0lEQVR42mNk+A8AAQUBAScY42YAAAAASUVORK5CYII=",
        Base64.DEFAULT
    )

    @Before
    fun setUp() = runBlocking {
        val fileName = "stored_synthetic_${System.nanoTime()}.preferences_pb"
        preferencesFile = context.preferencesDataStoreFile(fileName)
        preferencesJob = SupervisorJob()
        preferences = AppPreferencesRepository.create(
            context = context,
            scope = CoroutineScope(preferencesJob + Dispatchers.IO),
            dataStoreFileName = fileName,
            legacyStores = emptyList()
        )
        withTimeout(5_000) { preferences.awaitLoadedState() }
        database = Room.inMemoryDatabaseBuilder(context, AppDatabase::class.java).build()
    }

    @After
    fun tearDown() = runBlocking {
        createdAssets.forEach { (type, key, reference) -> store.delete(type, key, reference) }
        if (::database.isInitialized) database.close()
        if (::preferencesJob.isInitialized) preferencesJob.cancelAndJoin()
        if (::preferencesFile.isInitialized) {
            check(!preferencesFile.exists() || preferencesFile.delete()) { "Could not delete the test-owned preferences file" }
        }
    }

    private fun asset(type: VisualAssetOwnerType, key: String): String =
        store.restoreVariants(type, key, png, png).reference.also { createdAssets += Triple(type, key, it) }

    // --- Lyrics -----------------------------------------------------------------------------------------

    private fun lyrics(id: String, originId: String): LyricsOverrideEntity {
        val source = LrcParser().parseSource("Words of $id")
        val reference = SongReference(
            mediaStoreId = 7, volumeName = "external_primary", contentUri = "content://media/7",
            displayName = "$id.flac", relativePath = "Music/", duration = 10_000, fileSizeBytes = 1024
        )
        return LyricsOverrideEntity(
            id, LyricsOverrideStore.encodeReference(reference), null, source.serializeUnchanged(), "revision-$id",
            source.revision, LyricsTiming.PLAIN.name, originId, "", 1, 2, "PENDING"
        )
    }

    private fun backups(restoresSyntheticArtwork: Boolean) = BackupRepository(
        context = context,
        favoritesRepository = FavoritesRepository(database.favoriteSongDao()),
        playlistsRepository = PlaylistsRepository(database.playlistDao()),
        listeningHistoryRepository = ListeningHistoryRepository(database.songPlayStatsDao()),
        appDatabase = database,
        appPreferencesRepository = preferences,
        restoresSyntheticArtwork = restoresSyntheticArtwork
    )

    @Test
    fun aProductionBuildRestoresAllLyricsButTheSyntheticOnesAndReportsThem() = runBlocking {
        val dao = database.lyricsDao()
        listOf(lyrics("made", "synthetic:7"), lyrics("manual", ""), lyrics("found", "lrclib:3141")).forEach { dao.putOverride(it) }
        val output = ByteArrayOutputStream()
        BackupArchive.write(backups(restoresSyntheticArtwork = true).createBackup(), output)
        val backup = BackupArchive.read(ByteArrayInputStream(output.toByteArray()))

        val production = backups(restoresSyntheticArtwork = false)
        val summary = production.summarizeRestore(backup)
        assertEquals(3 to 1, summary.lyricsOverrideCount to summary.lyricsSyntheticCount)
        val result = production.restoreBackup(backup)
        assertEquals(2 to 1, result.lyricsOverrideCount to result.lyricsSyntheticCount)
        assertEquals(mapOf("manual" to "", "found" to "lrclib"), dao.overrides().associate { it.id to it.originId })

        val debug = backups(restoresSyntheticArtwork = true).restoreBackup(backup)
        assertEquals(3 to 0, debug.lyricsOverrideCount to debug.lyricsSyntheticCount)
        assertEquals("synthetic", dao.overrides().single { it.id == "made" }.originId)
    }

    // --- Artwork ----------------------------------------------------------------------------------------

    private val artistName = "Synthetic Stored Artist ${System.nanoTime()}"
    private val artist = artistIdentity(artistName)

    /** Served by the app itself, so Android Auto takes it as it is. */
    private val embedded = Uri.parse("content://${context.packageName}.embeddedartwork/v2/source/art.png")
    private val songs = listOf(
        Song(
            id = 1, title = "Track", artist = artistName, album = "Stored Album ${System.nanoTime()}", trackNumber = 1,
            duration = 1_000, uri = Uri.parse("content://media/external_primary/audio/media/1"),
            filePath = "/storage/emulated/0/Music/Stored/1.flac", folderPath = "/storage/emulated/0/Music/Stored",
            albumArtUri = embedded, volumeName = "external_primary", displayName = "1.flac", relativePath = "Music/Stored/"
        )
    )

    private fun albumAssignment(): AlbumArtworkAssignment {
        val identity = albumArtworkIdentities(resolveLibraryAlbums(songs)).values.single()
        return AlbumArtworkAssignment(
            identity.ownerKey, AlbumArtworkSide.FRONT, asset(VisualAssetOwnerType.ALBUM_FRONT_ARTWORK, identity.ownerKey), 1L,
            identity.descriptor,
            SavedAlbumArtworkProvenance(
                sourceId = SavedAlbumArtworkProvenance.SOURCE_SYNTHETIC,
                musicBrainzReleaseId = "00000000-0000-4000-9000-000000000001",
                imageId = "9000000000000001001",
                reportedTypes = listOf("Front"),
                communityApproved = true,
                comment = null,
                requestedSizePixels = 1_200,
                retrievedMediaType = "image/png",
                retrievedWidth = 1_200,
                retrievedHeight = 1_200,
                acquiredAtEpochMillis = 1_700_000_000_000L
            )
        )
    }

    @Test
    fun syntheticAlbumArtworkHasNoUriWhereItIsNotDisplayedAndItsAssetIsKept() {
        val synthetic = albumAssignment()
        assertNotNull(ManagedAlbumArtworkUris(context, presentsSynthetic = true).uriFor(synthetic))
        val release = ManagedAlbumArtworkUris(context, presentsSynthetic = false)
        VisualAssetVariant.entries.forEach { variant ->
            assertNull(release.uriFor(synthetic, variant))
            assertNotNull(store.file(VisualAssetOwnerType.ALBUM_FRONT_ARTWORK, synthetic.albumKey, synthetic.assetReference, variant))
        }
        assertNotNull("The same image, chosen by the user", release.uriFor(synthetic.copy(provenance = null)))
    }

    @Test
    fun androidAutoShowsLocalArtworkInsteadAndKeepsTheRows() = runBlocking {
        val albums = AlbumArtworkRepository(database)
        val pictures = ArtistPictureRepository(database)
        albums.upsert(albumAssignment())
        pictures.upsert(
            ArtistPictureAssignment(
                artist.key, artist.normalizedName, asset(VisualAssetOwnerType.ARTIST_IMAGE, artist.key), 1L,
                syntheticArtistPictureProvenance().copy(sourceId = SavedArtistPictureProvenance.SOURCE_SYNTHETIC)
            )
        )
        val rows = albums.getAll() to pictures.getAll()
        fun catalog(presentsSynthetic: Boolean) = AndroidAutoCatalogRepository(
            context = context,
            database = database,
            preferencesRepository = preferences,
            liveSongsProvider = { emptyList() },
            cachedSongsLoader = { songs },
            presentsSyntheticArtwork = presentsSynthetic
        )

        val debug = catalog(presentsSynthetic = true).loadSnapshot()
        assertNotNull(debug.songs.single().managedAlbumArtworkUri)
        assertNotNull(debug.artistArtworkUris[artist.key])

        val release = catalog(presentsSynthetic = false).loadSnapshot()
        assertNull(release.songs.single().managedAlbumArtworkUri)
        assertEquals(embedded, release.songs.single().displayArtworkUri)
        assertNull(release.artistArtworkUris[artist.key])
        assertEquals(rows, albums.getAll() to pictures.getAll())
    }
}
