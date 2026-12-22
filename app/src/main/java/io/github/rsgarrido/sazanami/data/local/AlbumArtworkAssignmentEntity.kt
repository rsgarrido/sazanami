package io.github.rsgarrido.sazanami.data.local

import androidx.room.Dao
import androidx.room.Entity
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import androidx.room.migration.Migration
import androidx.sqlite.db.SupportSQLiteDatabase
import kotlinx.coroutines.flow.Flow

/**
 * One side ([side], `FRONT` or `BACK`) of one album's app-managed artwork. Each side is its own
 * row, so either can be replaced or removed without touching the other.
 *
 * [albumKey] is the album's opaque owner key; the descriptor columns record what the album was
 * when the side was assigned (identity version, titles, normalized album artist, encoded folder
 * locations and a content fingerprint), so that a later restore can rebind it conservatively. A
 * row whose album is not in the library is kept as it is (dormant), with its asset.
 *
 * The provenance columns are all null for manual artwork and all set together for artwork saved
 * from an online source, in the format of
 * [io.github.rsgarrido.sazanami.data.SavedAlbumArtworkProvenanceFormat]. See
 * [io.github.rsgarrido.sazanami.data.AlbumArtworkRepository] for how rows are read and validated.
 */
@Entity(tableName = "album_artwork_assignments", primaryKeys = ["albumKey", "side"])
data class AlbumArtworkAssignmentEntity(
    val albumKey: String,
    val side: String,
    val assetReference: String,
    val updatedAt: Long,
    val identityVersion: Int,
    val displayTitle: String,
    val displayArtist: String,
    val normalizedTitle: String,
    val normalizedAlbumArtist: String?,
    val folderLocations: String,
    val contentFingerprint: String?,
    val provenanceSourceId: String? = null,
    val provenanceFormatVersion: Int? = null,
    val provenancePayload: String? = null
)

@Dao
interface AlbumArtworkAssignmentDao {
    @Query("SELECT * FROM album_artwork_assignments ORDER BY albumKey, side")
    fun observeAll(): Flow<List<AlbumArtworkAssignmentEntity>>

    @Query("SELECT * FROM album_artwork_assignments ORDER BY albumKey, side")
    suspend fun getAll(): List<AlbumArtworkAssignmentEntity>

    @Query("SELECT * FROM album_artwork_assignments WHERE albumKey = :albumKey ORDER BY side")
    suspend fun getForAlbum(albumKey: String): List<AlbumArtworkAssignmentEntity>

    @Query("SELECT * FROM album_artwork_assignments WHERE albumKey = :albumKey AND side = :side")
    suspend fun get(albumKey: String, side: String): AlbumArtworkAssignmentEntity?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsert(assignment: AlbumArtworkAssignmentEntity)

    @Query("DELETE FROM album_artwork_assignments WHERE albumKey = :albumKey AND side = :side")
    suspend fun delete(albumKey: String, side: String)

    /** Only for a backup restore that replaces every assignment, inside its own transaction. */
    @Query("DELETE FROM album_artwork_assignments")
    suspend fun deleteAll()
}

/**
 * Adds the album artwork assignments table. No existing table, row or visual asset is touched:
 * artist pictures, playlist artwork and every other library table are carried over unchanged.
 */
val ALBUM_ARTWORK_MIGRATION_22_23 = object : Migration(22, 23) {
    override fun migrate(db: SupportSQLiteDatabase) {
        db.execSQL(
            """
            CREATE TABLE IF NOT EXISTS `album_artwork_assignments` (
                `albumKey` TEXT NOT NULL,
                `side` TEXT NOT NULL,
                `assetReference` TEXT NOT NULL,
                `updatedAt` INTEGER NOT NULL,
                `identityVersion` INTEGER NOT NULL,
                `displayTitle` TEXT NOT NULL,
                `displayArtist` TEXT NOT NULL,
                `normalizedTitle` TEXT NOT NULL,
                `normalizedAlbumArtist` TEXT,
                `folderLocations` TEXT NOT NULL,
                `contentFingerprint` TEXT,
                `provenanceSourceId` TEXT,
                `provenanceFormatVersion` INTEGER,
                `provenancePayload` TEXT,
                PRIMARY KEY(`albumKey`, `side`)
            )
            """.trimIndent()
        )
    }
}
