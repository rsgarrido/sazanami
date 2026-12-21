package io.github.rsgarrido.sazanami

import androidx.room.Room
import androidx.room.migration.Migration
import androidx.sqlite.db.SupportSQLiteOpenHelper
import androidx.sqlite.db.framework.FrameworkSQLiteOpenHelperFactory
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import io.github.rsgarrido.sazanami.data.local.AppDatabase
import io.github.rsgarrido.sazanami.data.local.DatabaseProvider
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class AllDatabaseMigrationsTest {
    @Test
    fun everySupportedDatabaseVersionMigratesToCurrentWithoutDestructiveReset() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val migrations = allMigrations()

        for (startVersion in 1..22) {
            val databaseName = "all-migrations-$startVersion-${System.nanoTime()}.db"
            val configuration = SupportSQLiteOpenHelper.Configuration.builder(context)
                .name(databaseName)
                .callback(object : SupportSQLiteOpenHelper.Callback(startVersion) {
                    override fun onCreate(db: androidx.sqlite.db.SupportSQLiteDatabase) {
                        db.execSQL(
                            "CREATE TABLE `database_marker` (`id` INTEGER NOT NULL, `name` TEXT NOT NULL, PRIMARY KEY(`id`))"
                        )
                        db.execSQL("INSERT INTO database_marker (id, name) VALUES (1, 'preserve-existing-data')")
                        migrations.filter { it.endVersion <= startVersion }.forEach { migration ->
                            migration.migrate(db)
                        }
                    }

                    override fun onUpgrade(
                        db: androidx.sqlite.db.SupportSQLiteDatabase,
                        oldVersion: Int,
                        newVersion: Int
                    ) = Unit
                })
                .build()
            FrameworkSQLiteOpenHelperFactory().create(configuration).use { helper ->
                helper.writableDatabase
            }

            val database = Room.databaseBuilder(context, AppDatabase::class.java, databaseName)
                .addMigrations(*migrations.toTypedArray())
                .build()
            try {
                database.openHelper.writableDatabase
                assertTrue(database.isOpen)
                assertTrue(database.openHelper.writableDatabase.query(
                    "SELECT name FROM database_marker WHERE id = 1 AND name = 'preserve-existing-data'"
                ).use { it.moveToFirst() })
                assertTrue(database.openHelper.writableDatabase.query(
                    "SELECT name FROM sqlite_master WHERE type = 'table' AND name = 'lyrics_overrides'"
                ).use { it.moveToFirst() })
                assertTrue(database.openHelper.writableDatabase.query(
                    "SELECT name FROM sqlite_master WHERE type = 'table' AND name = 'lyrics_drafts'"
                ).use { it.moveToFirst() })
                assertTrue(database.openHelper.writableDatabase.query(
                    "SELECT name FROM sqlite_master WHERE type = 'table' AND name = 'smart_playlist_definitions'"
                ).use { it.moveToFirst() })
                assertTrue(database.openHelper.writableDatabase.query(
                    "SELECT name FROM sqlite_master WHERE type = 'table' AND name = 'artist_picture_assignments'"
                ).use { it.moveToFirst() })
                assertTrue(database.openHelper.writableDatabase.query(
                    "SELECT name FROM sqlite_master WHERE type = 'table' AND name = 'album_artwork_assignments'"
                ).use { it.moveToFirst() })
                assertTrue(database.openHelper.writableDatabase.query(
                    "SELECT name FROM sqlite_master WHERE type = 'table' AND name = 'playback_queues'"
                ).use { it.moveToFirst() })
                assertTrue(database.openHelper.writableDatabase.query(
                    "PRAGMA table_info(cached_songs)"
                ).use { cursor ->
                    val nameIndex = cursor.getColumnIndexOrThrow("name")
                    val foundColumns = mutableSetOf<String>()
                    while (cursor.moveToNext()) {
                        foundColumns += cursor.getString(nameIndex)
                    }
                    "year" in foundColumns &&
                            "genresJson" in foundColumns &&
                            "normalizedGenresJson" in foundColumns &&
                            "composersJson" in foundColumns &&
                            "composerText" in foundColumns &&
                            "publisher" in foundColumns &&
                            "bpm" in foundColumns &&
                            "discNumber" in foundColumns &&
                            "discTotal" in foundColumns &&
                            "embeddedMetadataEnrichmentVersion" in foundColumns
                })
            } finally {
                database.close()
                context.deleteDatabase(databaseName)
            }
        }
    }

    private fun allMigrations(): List<Migration> = listOf(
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
                DatabaseProvider.MIGRATION_21_22,
                DatabaseProvider.MIGRATION_22_23
    )
}
