package io.github.rsgarrido.sazanami

import androidx.room.Room
import androidx.sqlite.db.SupportSQLiteDatabase
import androidx.sqlite.db.SupportSQLiteOpenHelper
import androidx.sqlite.db.framework.FrameworkSQLiteOpenHelperFactory
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import io.github.rsgarrido.sazanami.data.AlbumArtworkAssignment
import io.github.rsgarrido.sazanami.data.AlbumArtworkDescriptor
import io.github.rsgarrido.sazanami.data.AlbumArtworkIdentities
import io.github.rsgarrido.sazanami.data.AlbumArtworkRepository
import io.github.rsgarrido.sazanami.data.AlbumArtworkSide
import io.github.rsgarrido.sazanami.data.AlbumArtworkWriteResult
import io.github.rsgarrido.sazanami.data.ArtistPictureRepository
import io.github.rsgarrido.sazanami.data.local.AppDatabase
import io.github.rsgarrido.sazanami.data.local.DatabaseProvider
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

/** Room 22 to 23 adds the album artwork table and carries every existing row over unchanged. */
@RunWith(AndroidJUnit4::class)
class AlbumArtworkMigrationTest {
    @Test
    fun room22To23AddsAlbumArtworkAndPreservesArtistAndPlaylistArtwork() = runBlocking {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val name = "album-artwork-22-23-${System.nanoTime()}.db"
        val configuration = SupportSQLiteOpenHelper.Configuration.builder(context)
            .name(name)
            .callback(object : SupportSQLiteOpenHelper.Callback(22) {
                override fun onCreate(db: SupportSQLiteDatabase) {
                    db.execSQL(
                        "CREATE TABLE `database_marker` " +
                            "(`id` INTEGER NOT NULL, `name` TEXT NOT NULL, PRIMARY KEY(`id`))"
                    )
                    db.execSQL("INSERT INTO database_marker (id, name) VALUES (1, 'preserve-existing-data')")
                    migrationsThroughTwentyTwo().forEach { it.migrate(db) }
                    db.execSQL(
                        "INSERT INTO artist_picture_assignments " +
                            "(artistKey, normalizedArtistName, assetReference, updatedAt, provenanceSourceId) " +
                            "VALUES ('artist_one', 'artist one', 'artist-artist_one-1.image', 123, NULL)"
                    )
                    db.execSQL(
                        "INSERT INTO playlists (playlistId, name, type, artworkMode, artworkReference, folderId, createdAt, updatedAt) " +
                            "VALUES (7, 'Mix', 'MANUAL', 'CUSTOM', 'playlist-7-1.image', NULL, 1, 2)"
                    )
                }

                override fun onUpgrade(db: SupportSQLiteDatabase, oldVersion: Int, newVersion: Int) = Unit
            })
            .build()
        FrameworkSQLiteOpenHelperFactory().create(configuration).use { it.writableDatabase }

        val database = Room.databaseBuilder(context, AppDatabase::class.java, name)
            .addMigrations(DatabaseProvider.MIGRATION_22_23)
            .build()
        try {
            val sqlite = database.openHelper.writableDatabase
            val columns = sqlite.query("PRAGMA table_info(album_artwork_assignments)").use { cursor ->
                buildMap {
                    while (cursor.moveToNext()) {
                        put(
                            cursor.getString(cursor.getColumnIndexOrThrow("name")),
                            cursor.getInt(cursor.getColumnIndexOrThrow("notnull")) to cursor.getInt(cursor.getColumnIndexOrThrow("pk"))
                        )
                    }
                }
            }
            assertEquals(1 to 1, columns["albumKey"])
            assertEquals(1 to 2, columns["side"])
            listOf("assetReference", "updatedAt", "identityVersion", "displayTitle", "displayArtist", "normalizedTitle", "folderLocations")
                .forEach { column -> assertEquals("$column is required", 1 to 0, columns[column]) }
            listOf("normalizedAlbumArtist", "contentFingerprint", "provenanceSourceId", "provenanceFormatVersion", "provenancePayload")
                .forEach { column -> assertEquals("$column is nullable", 0 to 0, columns[column]) }
            assertEquals(0L, sqlite.query("SELECT COUNT(*) FROM album_artwork_assignments").use { it.moveToFirst(); it.getLong(0) })

            // Existing data and visual asset assignments are untouched.
            assertTrue(sqlite.query("SELECT name FROM database_marker WHERE id = 1 AND name = 'preserve-existing-data'").use { it.moveToFirst() })
            assertEquals(
                listOf("artist-artist_one-1.image"),
                ArtistPictureRepository(database).getAll().map { it.assetReference }
            )
            sqlite.query("SELECT artworkMode, artworkReference FROM playlists WHERE playlistId = 7").use { cursor ->
                assertTrue(cursor.moveToFirst())
                assertEquals("CUSTOM", cursor.getString(0))
                assertEquals("playlist-7-1.image", cursor.getString(1))
            }

            // Both sides are written and read independently through Room.
            val locations = listOf("rel:external_primary|Music/Artist/Album")
            val albumKey = AlbumArtworkIdentities.ownerKeyFor(locations)
            val descriptor = AlbumArtworkDescriptor(1, "Album", "Artist", "album", "artist", locations, null)
            val repository = AlbumArtworkRepository(database)
            val front = AlbumArtworkAssignment(albumKey, AlbumArtworkSide.FRONT, "front.image", 10L, descriptor)
            val back = AlbumArtworkAssignment(albumKey, AlbumArtworkSide.BACK, "back.image", 11L, descriptor)
            val baseline = repository.readForReplacement(albumKey, AlbumArtworkSide.FRONT).baseline
            assertEquals(AlbumArtworkWriteResult.Written(null), repository.replaceIfUnchanged(front, baseline) { true })
            assertEquals(AlbumArtworkWriteResult.Written(null), repository.replace(back))
            assertEquals(listOf(back, front), repository.getForAlbum(albumKey))
            assertEquals(back, repository.remove(albumKey, AlbumArtworkSide.BACK))
            assertNull(repository.get(albumKey, AlbumArtworkSide.BACK))
            assertEquals(front, repository.get(albumKey, AlbumArtworkSide.FRONT))
        } finally {
            database.close()
            context.deleteDatabase(name)
        }
    }

    private fun migrationsThroughTwentyTwo() = listOf(
        DatabaseProvider.MIGRATION_1_2,
        DatabaseProvider.MIGRATION_2_3,
        DatabaseProvider.MIGRATION_3_4,
        DatabaseProvider.MIGRATION_4_5,
        DatabaseProvider.MIGRATION_5_6,
        DatabaseProvider.MIGRATION_6_7,
        DatabaseProvider.MIGRATION_7_8,
        DatabaseProvider.MIGRATION_8_9,
        DatabaseProvider.MIGRATION_9_10,
        DatabaseProvider.MIGRATION_10_11,
        DatabaseProvider.MIGRATION_11_12,
        DatabaseProvider.MIGRATION_12_13,
        DatabaseProvider.MIGRATION_13_14,
        DatabaseProvider.MIGRATION_14_15,
        DatabaseProvider.MIGRATION_15_16,
        DatabaseProvider.MIGRATION_16_17,
        DatabaseProvider.MIGRATION_17_18,
        DatabaseProvider.MIGRATION_18_19,
        DatabaseProvider.MIGRATION_19_20,
        DatabaseProvider.MIGRATION_20_21,
        DatabaseProvider.MIGRATION_21_22
    )
}
