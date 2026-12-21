package io.github.rsgarrido.sazanami.data.local

import androidx.room.Dao
import androidx.room.Entity
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.PrimaryKey
import androidx.room.Query
import androidx.room.migration.Migration
import androidx.sqlite.db.SupportSQLiteDatabase
import kotlinx.coroutines.flow.Flow

/**
 * One artist's app-managed picture. The provenance columns (all nullable, added in version 22)
 * are set only for a picture saved from an online source, together with its asset reference, and
 * are cleared by replacing the row, e.g. with a manually chosen picture. A row without them is a
 * manual picture; see [io.github.rsgarrido.sazanami.data.ArtistPictureRepository] for how they
 * are read and validated.
 */
@Entity(tableName = "artist_picture_assignments")
data class ArtistPictureAssignmentEntity(
    @PrimaryKey val artistKey: String,
    val normalizedArtistName: String,
    val assetReference: String,
    val updatedAt: Long,
    val provenanceSourceId: String? = null,
    val provenanceMusicBrainzArtistId: String? = null,
    val provenanceWikidataEntityId: String? = null,
    val provenanceCommonsFileName: String? = null,
    val provenanceSourcePageUrl: String? = null,
    val provenanceLicenseFamily: String? = null,
    val provenanceLicenseVersion: String? = null,
    val provenanceLicenseJurisdiction: String? = null,
    val provenanceAuthor: String? = null,
    val provenanceCredit: String? = null,
    val provenanceUsageTerms: String? = null,
    val provenanceAttributionRequired: Boolean? = null,
    val provenanceRestrictions: String? = null,
    val provenanceOriginalMediaType: String? = null,
    val provenanceOriginalWidth: Int? = null,
    val provenanceOriginalHeight: Int? = null,
    val provenanceOriginalSizeBytes: Long? = null,
    val provenanceRetrievalProviderId: String? = null,
    val provenanceRetrievedAt: Long? = null,
    val provenanceRequestedWidth: Int? = null,
    val provenanceRetrievedMediaType: String? = null,
    val provenanceRetrievedWidth: Int? = null,
    val provenanceRetrievedHeight: Int? = null,
    val provenanceRetrievedSizeBytes: Long? = null,
    val provenanceRetrievedSha256: String? = null,
    val provenanceTransformations: String? = null
)

@Dao
interface ArtistPictureAssignmentDao {
    @Query("SELECT * FROM artist_picture_assignments ORDER BY artistKey")
    fun observeAll(): Flow<List<ArtistPictureAssignmentEntity>>

    @Query("SELECT * FROM artist_picture_assignments ORDER BY artistKey")
    suspend fun getAll(): List<ArtistPictureAssignmentEntity>

    @Query("SELECT * FROM artist_picture_assignments WHERE artistKey = :artistKey")
    suspend fun get(artistKey: String): ArtistPictureAssignmentEntity?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsert(assignment: ArtistPictureAssignmentEntity)

    @Query("DELETE FROM artist_picture_assignments WHERE artistKey = :artistKey")
    suspend fun delete(artistKey: String)

    @Query("DELETE FROM artist_picture_assignments")
    suspend fun deleteAll()
}

/** Columns added by [ARTIST_PICTURE_PROVENANCE_MIGRATION_21_22], in declaration order. */
internal val ARTIST_PICTURE_PROVENANCE_COLUMNS: List<Pair<String, String>> = listOf(
    "provenanceSourceId" to "TEXT",
    "provenanceMusicBrainzArtistId" to "TEXT",
    "provenanceWikidataEntityId" to "TEXT",
    "provenanceCommonsFileName" to "TEXT",
    "provenanceSourcePageUrl" to "TEXT",
    "provenanceLicenseFamily" to "TEXT",
    "provenanceLicenseVersion" to "TEXT",
    "provenanceLicenseJurisdiction" to "TEXT",
    "provenanceAuthor" to "TEXT",
    "provenanceCredit" to "TEXT",
    "provenanceUsageTerms" to "TEXT",
    "provenanceAttributionRequired" to "INTEGER",
    "provenanceRestrictions" to "TEXT",
    "provenanceOriginalMediaType" to "TEXT",
    "provenanceOriginalWidth" to "INTEGER",
    "provenanceOriginalHeight" to "INTEGER",
    "provenanceOriginalSizeBytes" to "INTEGER",
    "provenanceRetrievalProviderId" to "TEXT",
    "provenanceRetrievedAt" to "INTEGER",
    "provenanceRequestedWidth" to "INTEGER",
    "provenanceRetrievedMediaType" to "TEXT",
    "provenanceRetrievedWidth" to "INTEGER",
    "provenanceRetrievedHeight" to "INTEGER",
    "provenanceRetrievedSizeBytes" to "INTEGER",
    "provenanceRetrievedSha256" to "TEXT",
    "provenanceTransformations" to "TEXT"
)

/**
 * Adds nullable provenance columns to the existing assignments. Existing rows, all of them
 * manual pictures, keep their asset reference and gain no provenance; no asset is touched.
 */
val ARTIST_PICTURE_PROVENANCE_MIGRATION_21_22 = object : Migration(21, 22) {
    override fun migrate(db: SupportSQLiteDatabase) {
        ARTIST_PICTURE_PROVENANCE_COLUMNS.forEach { (name, type) ->
            db.execSQL("ALTER TABLE `artist_picture_assignments` ADD COLUMN `$name` $type")
        }
    }
}
