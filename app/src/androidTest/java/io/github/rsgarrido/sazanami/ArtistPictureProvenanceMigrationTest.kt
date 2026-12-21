package io.github.rsgarrido.sazanami

import androidx.room.Room
import androidx.sqlite.db.SupportSQLiteDatabase
import androidx.sqlite.db.SupportSQLiteOpenHelper
import androidx.sqlite.db.framework.FrameworkSQLiteOpenHelperFactory
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import io.github.rsgarrido.sazanami.data.ArtistPictureAssignment
import io.github.rsgarrido.sazanami.data.ArtistPictureRepository
import io.github.rsgarrido.sazanami.data.local.AppDatabase
import io.github.rsgarrido.sazanami.data.local.DatabaseProvider
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class ArtistPictureProvenanceMigrationTest {
    @Test
    fun room21To22AddsNullableProvenanceAndPreservesManualAssignments() = runBlocking {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val name = "artist-picture-provenance-21-22-${System.nanoTime()}.db"
        val configuration = SupportSQLiteOpenHelper.Configuration.builder(context)
            .name(name)
            .callback(object : SupportSQLiteOpenHelper.Callback(21) {
                override fun onCreate(db: SupportSQLiteDatabase) {
                    db.execSQL(
                        "CREATE TABLE `database_marker` " +
                            "(`id` INTEGER NOT NULL, `name` TEXT NOT NULL, PRIMARY KEY(`id`))"
                    )
                    migrationsThroughTwentyOne().forEach { it.migrate(db) }
                    db.execSQL(
                        "INSERT INTO artist_picture_assignments " +
                            "(artistKey, normalizedArtistName, assetReference, updatedAt) " +
                            "VALUES ('artist_one', 'artist one', 'artist-one-1.image', 123), " +
                            "('artist_two', 'artist two', 'artist-two-1.image', 456)"
                    )
                }

                override fun onUpgrade(db: SupportSQLiteDatabase, oldVersion: Int, newVersion: Int) = Unit
            })
            .build()
        FrameworkSQLiteOpenHelperFactory().create(configuration).use { it.writableDatabase }

        val database = Room.databaseBuilder(context, AppDatabase::class.java, name)
            .addMigrations(DatabaseProvider.MIGRATION_21_22, DatabaseProvider.MIGRATION_22_23)
            .build()
        try {
            val sqlite = database.openHelper.writableDatabase
            val columns = sqlite.query("PRAGMA table_info(artist_picture_assignments)").use { cursor ->
                buildMap {
                    while (cursor.moveToNext()) {
                        put(cursor.getString(cursor.getColumnIndexOrThrow("name")), cursor.getInt(cursor.getColumnIndexOrThrow("notnull")))
                    }
                }
            }
            listOf("artistKey", "normalizedArtistName", "assetReference", "updatedAt").forEach { column ->
                assertEquals("$column stays required", 1, columns[column])
            }
            val provenanceColumns = columns.keys.filter { it.startsWith("provenance") }
            assertEquals(26, provenanceColumns.size)
            provenanceColumns.forEach { column -> assertEquals("$column is nullable", 0, columns[column]) }
            assertEquals(
                0L,
                sqlite.query("SELECT COUNT(*) FROM artist_picture_assignments WHERE provenanceSourceId IS NOT NULL").use {
                    it.moveToFirst()
                    it.getLong(0)
                }
            )

            val assignments = ArtistPictureRepository(database).getAll()
            assertEquals(
                listOf(
                    ArtistPictureAssignment("artist_one", "artist one", "artist-one-1.image", 123L),
                    ArtistPictureAssignment("artist_two", "artist two", "artist-two-1.image", 456L)
                ),
                assignments
            )
            assertTrue(assignments.none { it.isFromOnlineSource })
            assertFalse(assignments.any { it.hasUnreadableProvenance })
        } finally {
            database.close()
            context.deleteDatabase(name)
        }
    }

    private fun migrationsThroughTwentyOne() = listOf(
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
        DatabaseProvider.MIGRATION_20_21
    )
}
