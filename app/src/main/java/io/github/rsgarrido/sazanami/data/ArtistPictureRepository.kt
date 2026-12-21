package io.github.rsgarrido.sazanami.data

import androidx.room.withTransaction
import io.github.rsgarrido.sazanami.data.local.AppDatabase
import io.github.rsgarrido.sazanami.data.local.ArtistPictureAssignmentDao
import io.github.rsgarrido.sazanami.data.local.ArtistPictureAssignmentEntity
import io.github.rsgarrido.sazanami.data.visual.VisualAssetReplacementCoordinator
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map

/**
 * One artist's app-managed picture. [provenance] is set for a picture saved from an online
 * source; it is null for a manual picture. [hasUnreadableProvenance] marks a row whose recorded
 * online provenance cannot be read: the picture is still shown, but it is never treated as
 * manual, so its attribution is never silently dropped (e.g. by a backup).
 */
data class ArtistPictureAssignment(
    val artistKey: String,
    val normalizedArtistName: String,
    val assetReference: String,
    val updatedAt: Long,
    val provenance: SavedArtistPictureProvenance? = null,
    val hasUnreadableProvenance: Boolean = false
) {
    init {
        require(!(provenance != null && hasUnreadableProvenance)) { "Provenance is either readable or not" }
    }

    val isFromOnlineSource: Boolean get() = provenance != null || hasUnreadableProvenance
}

/** What a guarded write expects to find: the assignment it replaces (or none) and the restore epoch. */
data class ArtistPictureBaseline(
    /** The asset reference of the assignment expected to be replaced; null when none is expected. */
    val assetReference: String?,
    val updatedAt: Long?,
    /** The restore epoch when the baseline was read; every backup restore changes it. */
    val restoreEpoch: String
) {
    internal fun matches(current: ArtistPictureAssignmentEntity?): Boolean =
        current?.assetReference == assetReference && current?.updatedAt == updatedAt
}

data class ArtistPictureReplacementState(
    val current: ArtistPictureAssignment?,
    val baseline: ArtistPictureBaseline
)

sealed class ArtistPictureWriteResult {
    /** Written. [previous] is the assignment it replaced, whose asset the caller now owns. */
    data class Written(val previous: ArtistPictureAssignment?) : ArtistPictureWriteResult()

    /** The caller's guard refused; nothing was written. */
    data object Refused : ArtistPictureWriteResult()

    /** The assignment changed since the baseline was read; nothing was written. */
    data class Changed(val current: ArtistPictureAssignment?) : ArtistPictureWriteResult()

    /** A backup was restored since the baseline was read; nothing was written. */
    data object Restored : ArtistPictureWriteResult()
}

/** The database transaction and restore epoch that guarded writes run under. */
interface ArtistPictureTransactions {
    suspend fun <T> inTransaction(block: suspend () -> T): T

    /** Changes atomically with every backup restore (inside the restore's own transaction). */
    suspend fun restoreEpoch(): String

    /** For read-only users: guarded writes fail instead of running without a transaction. */
    object Unavailable : ArtistPictureTransactions {
        override suspend fun <T> inTransaction(block: suspend () -> T): T =
            throw UnsupportedOperationException("Guarded artist picture writes need a database")

        override suspend fun restoreEpoch(): String =
            throw UnsupportedOperationException("Guarded artist picture writes need a database")
    }
}

/**
 * Room transactions. The restore epoch is the library's backup restore epoch, kept in the
 * lyrics storage epoch row: every in-app restore regenerates it in the same transaction that
 * replaces the library's tables, including these assignments.
 */
class RoomArtistPictureTransactions(private val database: AppDatabase) : ArtistPictureTransactions {
    override suspend fun <T> inTransaction(block: suspend () -> T): T = database.withTransaction { block() }

    override suspend fun restoreEpoch(): String = database.lyricsDao().epoch() ?: INITIAL_EPOCH

    private companion object {
        const val INITIAL_EPOCH = "initial"
    }
}

/**
 * Replacement generations shared by every writer of artist pictures in this process (the manual
 * picker and online assignment), so the newest replacement or removal of an artist's picture
 * supersedes any other still in progress for that artist.
 */
object ArtistPictureReplacements {
    val coordinator = VisualAssetReplacementCoordinator()
}

class ArtistPictureRepository(
    private val dao: ArtistPictureAssignmentDao,
    private val transactions: ArtistPictureTransactions = ArtistPictureTransactions.Unavailable
) {
    constructor(database: AppDatabase) : this(database.artistPictureAssignmentDao(), RoomArtistPictureTransactions(database))

    fun observeAll(): Flow<Map<String, ArtistPictureAssignment>> = dao.observeAll().map { rows ->
        rows.associate { row -> row.artistKey to row.toDomain() }
    }

    suspend fun get(artistKey: String): ArtistPictureAssignment? = dao.get(artistKey)?.toDomain()

    suspend fun getAll(): List<ArtistPictureAssignment> = dao.getAll().map { it.toDomain() }

    suspend fun upsert(assignment: ArtistPictureAssignment) {
        dao.upsert(assignment.toEntity())
    }

    suspend fun delete(artistKey: String) = dao.delete(artistKey)

    suspend fun replaceAll(assignments: List<ArtistPictureAssignment>) {
        dao.deleteAll()
        assignments.forEach { dao.upsert(it.toEntity()) }
    }

    /** The restore epoch, for a later [replaceIfUnchanged]. */
    suspend fun restoreEpoch(): String = transactions.restoreEpoch()

    /** The current assignment and the baseline a later [replaceIfUnchanged] expects, read together. */
    suspend fun readForReplacement(artistKey: String): ArtistPictureReplacementState = transactions.inTransaction {
        val current = dao.get(artistKey)
        ArtistPictureReplacementState(
            current = current?.toDomain(),
            baseline = ArtistPictureBaseline(current?.assetReference, current?.updatedAt, transactions.restoreEpoch())
        )
    }

    /**
     * Replaces [assignment]'s artist's row in one transaction if [guard], evaluated inside it
     * immediately before the write, returns true. Whatever it replaced is returned, so its asset
     * is deleted by exactly the writer that replaced it, never one still assigned. A manual
     * assignment (no provenance) clears any online provenance the row had.
     */
    suspend fun replace(assignment: ArtistPictureAssignment, guard: () -> Boolean = { true }): ArtistPictureWriteResult =
        transactions.inTransaction {
            val previous = dao.get(assignment.artistKey)
            if (!guard()) return@inTransaction ArtistPictureWriteResult.Refused
            dao.upsert(assignment.toEntity())
            ArtistPictureWriteResult.Written(previous?.toDomain())
        }

    /**
     * [replace], only if the row and the restore epoch are still those of [baseline]: the commit
     * boundary for a replacement the user confirmed (or that found no picture to replace).
     */
    suspend fun replaceIfUnchanged(
        assignment: ArtistPictureAssignment,
        baseline: ArtistPictureBaseline,
        guard: () -> Boolean
    ): ArtistPictureWriteResult = transactions.inTransaction {
        if (transactions.restoreEpoch() != baseline.restoreEpoch) return@inTransaction ArtistPictureWriteResult.Restored
        val previous = dao.get(assignment.artistKey)
        if (!baseline.matches(previous)) return@inTransaction ArtistPictureWriteResult.Changed(previous?.toDomain())
        if (!guard()) return@inTransaction ArtistPictureWriteResult.Refused
        dao.upsert(assignment.toEntity())
        ArtistPictureWriteResult.Written(previous?.toDomain())
    }

    /** Removes the artist's row in one transaction and returns what was removed, for its asset. */
    suspend fun remove(artistKey: String): ArtistPictureAssignment? = transactions.inTransaction {
        val previous = dao.get(artistKey)
        if (previous != null) dao.delete(artistKey)
        previous?.toDomain()
    }
}

internal fun ArtistPictureAssignmentEntity.toDomain(): ArtistPictureAssignment {
    val recordsProvenance = listOf<Any?>(
        provenanceSourceId, provenanceMusicBrainzArtistId, provenanceWikidataEntityId, provenanceCommonsFileName,
        provenanceSourcePageUrl, provenanceLicenseFamily, provenanceLicenseVersion, provenanceLicenseJurisdiction,
        provenanceAuthor, provenanceCredit, provenanceUsageTerms, provenanceAttributionRequired, provenanceRestrictions,
        provenanceOriginalMediaType, provenanceOriginalWidth, provenanceOriginalHeight, provenanceOriginalSizeBytes,
        provenanceRetrievalProviderId, provenanceRetrievedAt, provenanceRequestedWidth, provenanceRetrievedMediaType,
        provenanceRetrievedWidth, provenanceRetrievedHeight, provenanceRetrievedSizeBytes, provenanceRetrievedSha256,
        provenanceTransformations
    ).any { it != null }
    val provenance = if (recordsProvenance) readProvenance() else null
    return ArtistPictureAssignment(
        artistKey = artistKey,
        normalizedArtistName = normalizedArtistName,
        assetReference = assetReference,
        updatedAt = updatedAt,
        provenance = provenance,
        hasUnreadableProvenance = recordsProvenance && provenance == null
    )
}

private fun ArtistPictureAssignmentEntity.readProvenance(): SavedArtistPictureProvenance? = runCatching {
    SavedArtistPictureProvenance(
        sourceId = provenanceSourceId!!,
        musicBrainzArtistId = provenanceMusicBrainzArtistId!!,
        wikidataEntityId = provenanceWikidataEntityId!!,
        commonsFileName = provenanceCommonsFileName!!,
        sourcePageUrl = provenanceSourcePageUrl!!,
        licenseFamily = SavedArtistPictureProvenance.licenseFamilyOrNull(provenanceLicenseFamily)!!,
        licenseVersion = provenanceLicenseVersion,
        licenseJurisdiction = provenanceLicenseJurisdiction,
        author = provenanceAuthor,
        credit = provenanceCredit,
        usageTerms = provenanceUsageTerms,
        attributionRequired = provenanceAttributionRequired!!,
        restrictions = SavedArtistPictureProvenance.decodeRestrictions(provenanceRestrictions!!),
        originalMediaType = provenanceOriginalMediaType,
        originalWidth = provenanceOriginalWidth,
        originalHeight = provenanceOriginalHeight,
        originalSizeBytes = provenanceOriginalSizeBytes,
        retrievalProviderId = provenanceRetrievalProviderId!!,
        retrievedAtEpochMillis = provenanceRetrievedAt!!,
        requestedWidth = provenanceRequestedWidth!!,
        retrievedMediaType = provenanceRetrievedMediaType!!,
        retrievedWidth = provenanceRetrievedWidth!!,
        retrievedHeight = provenanceRetrievedHeight!!,
        retrievedSizeBytes = provenanceRetrievedSizeBytes!!,
        retrievedSha256 = provenanceRetrievedSha256!!,
        transformations = SavedArtistPictureProvenance.decodeTransformations(provenanceTransformations!!)!!
    )
}.getOrNull()

/**
 * The row for [this] assignment. A row whose provenance is unreadable cannot be written back as
 * it was (it is never rewritten as a manual picture): callers replace or remove it instead.
 */
internal fun ArtistPictureAssignment.toEntity(): ArtistPictureAssignmentEntity {
    require(!hasUnreadableProvenance) { "An assignment with unreadable provenance cannot be written" }
    val saved = provenance
    return ArtistPictureAssignmentEntity(
        artistKey = artistKey,
        normalizedArtistName = normalizedArtistName,
        assetReference = assetReference,
        updatedAt = updatedAt,
        provenanceSourceId = saved?.sourceId,
        provenanceMusicBrainzArtistId = saved?.musicBrainzArtistId,
        provenanceWikidataEntityId = saved?.wikidataEntityId,
        provenanceCommonsFileName = saved?.commonsFileName,
        provenanceSourcePageUrl = saved?.sourcePageUrl,
        provenanceLicenseFamily = saved?.licenseFamily?.name,
        provenanceLicenseVersion = saved?.licenseVersion,
        provenanceLicenseJurisdiction = saved?.licenseJurisdiction,
        provenanceAuthor = saved?.author,
        provenanceCredit = saved?.credit,
        provenanceUsageTerms = saved?.usageTerms,
        provenanceAttributionRequired = saved?.attributionRequired,
        provenanceRestrictions = saved?.restrictions?.let(SavedArtistPictureProvenance::encodeRestrictions),
        provenanceOriginalMediaType = saved?.originalMediaType,
        provenanceOriginalWidth = saved?.originalWidth,
        provenanceOriginalHeight = saved?.originalHeight,
        provenanceOriginalSizeBytes = saved?.originalSizeBytes,
        provenanceRetrievalProviderId = saved?.retrievalProviderId,
        provenanceRetrievedAt = saved?.retrievedAtEpochMillis,
        provenanceRequestedWidth = saved?.requestedWidth,
        provenanceRetrievedMediaType = saved?.retrievedMediaType,
        provenanceRetrievedWidth = saved?.retrievedWidth,
        provenanceRetrievedHeight = saved?.retrievedHeight,
        provenanceRetrievedSizeBytes = saved?.retrievedSizeBytes,
        provenanceRetrievedSha256 = saved?.retrievedSha256,
        provenanceTransformations = saved?.transformations?.let(SavedArtistPictureProvenance::encodeTransformations)
    )
}
