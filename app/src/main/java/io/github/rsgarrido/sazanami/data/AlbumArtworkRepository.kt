package io.github.rsgarrido.sazanami.data

import io.github.rsgarrido.sazanami.data.local.AlbumArtworkAssignmentDao
import io.github.rsgarrido.sazanami.data.local.AlbumArtworkAssignmentEntity
import io.github.rsgarrido.sazanami.data.local.AppDatabase
import io.github.rsgarrido.sazanami.data.visual.VisualAssetReplacementCoordinator
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map

/**
 * Where an online album artwork came from. Reserved for a later version, which defines the
 * payload format; nothing writes one yet. Every field is required together.
 */
data class AlbumArtworkProvenanceRecord(
    val sourceId: String,
    val formatVersion: Int,
    val payload: String
) {
    init {
        require(sourceId.isNotBlank())
        require(formatVersion > 0)
        require(payload.isNotBlank())
    }
}

/**
 * One side of one album's app-managed artwork.
 *
 * [descriptor] is null only for a stored row whose descriptor cannot be read; such a row is still
 * reported (so its asset is never lost track of) but cannot be written back as it is.
 * [hasUnreadableProvenance] marks a row whose recorded provenance cannot be read: it is never
 * treated, or rewritten, as manual artwork.
 */
data class AlbumArtworkAssignment(
    val albumKey: String,
    val side: AlbumArtworkSide,
    val assetReference: String,
    val updatedAt: Long,
    val descriptor: AlbumArtworkDescriptor?,
    val provenance: AlbumArtworkProvenanceRecord? = null,
    val hasUnreadableProvenance: Boolean = false
) {
    init {
        require(albumKey.isNotBlank())
        require(assetReference.isNotBlank())
        require(!(provenance != null && hasUnreadableProvenance)) { "Provenance is either readable or not" }
    }

    val isFromOnlineSource: Boolean get() = provenance != null || hasUnreadableProvenance
}

/** The assignment a guarded write expects to replace on one side (or none), and the restore epoch. */
data class AlbumArtworkBaseline(
    val albumKey: String,
    val side: AlbumArtworkSide,
    /** The asset reference of the assignment expected to be replaced; null when none is expected. */
    val assetReference: String?,
    val updatedAt: Long?,
    /** The restore epoch when the baseline was read; every backup restore changes it. */
    val restoreEpoch: String
) {
    internal fun matches(current: AlbumArtworkAssignmentEntity?): Boolean =
        current?.assetReference == assetReference && current?.updatedAt == updatedAt
}

data class AlbumArtworkReplacementState(
    val current: AlbumArtworkAssignment?,
    val baseline: AlbumArtworkBaseline
)

sealed class AlbumArtworkWriteResult {
    /** Written. [previous] is the assignment it replaced on the same side, whose asset the caller now owns. */
    data class Written(val previous: AlbumArtworkAssignment?) : AlbumArtworkWriteResult()

    /** The caller's guard refused; nothing was written. */
    data object Refused : AlbumArtworkWriteResult()

    /** The side's assignment changed since the baseline was read; nothing was written. */
    data class Changed(val current: AlbumArtworkAssignment?) : AlbumArtworkWriteResult()

    /** A backup was restored since the baseline was read; nothing was written. */
    data object Restored : AlbumArtworkWriteResult()
}

/** The database transaction and restore epoch that guarded album artwork writes run under. */
interface AlbumArtworkTransactions {
    suspend fun <T> inTransaction(block: suspend () -> T): T

    /** Changes atomically with every backup restore (inside the restore's own transaction). */
    suspend fun restoreEpoch(): String

    /** For read-only users: guarded writes fail instead of running without a transaction. */
    object Unavailable : AlbumArtworkTransactions {
        override suspend fun <T> inTransaction(block: suspend () -> T): T =
            throw UnsupportedOperationException("Guarded album artwork writes need a database")

        override suspend fun restoreEpoch(): String =
            throw UnsupportedOperationException("Guarded album artwork writes need a database")
    }
}

/** Room transactions, with the same library restore epoch as artist pictures. */
class RoomAlbumArtworkTransactions(database: AppDatabase) : AlbumArtworkTransactions {
    private val library = RoomArtistPictureTransactions(database)

    override suspend fun <T> inTransaction(block: suspend () -> T): T = library.inTransaction(block)

    override suspend fun restoreEpoch(): String = library.restoreEpoch()
}

/**
 * Replacement generations shared by every writer of album artwork in this process, one per album
 * side: the newest replacement or removal of a side supersedes any other still in progress for
 * that side, and never one for the other side.
 */
object AlbumArtworkReplacements {
    val coordinator = VisualAssetReplacementCoordinator()

    fun key(albumKey: String, side: AlbumArtworkSide): String = "$albumKey:${side.name}"
}

/**
 * App-managed front and back album artwork. Each side is stored, replaced and removed on its own;
 * no operation on one side reads its baseline from, writes or removes the other. Assignments of
 * albums that are not in the library are kept (dormant) and never deleted here.
 */
class AlbumArtworkRepository(
    private val dao: AlbumArtworkAssignmentDao,
    private val transactions: AlbumArtworkTransactions = AlbumArtworkTransactions.Unavailable
) {
    constructor(database: AppDatabase) : this(database.albumArtworkAssignmentDao(), RoomAlbumArtworkTransactions(database))

    fun observeAll(): Flow<List<AlbumArtworkAssignment>> = dao.observeAll().map { rows -> rows.mapNotNull { it.toDomain() } }

    suspend fun getAll(): List<AlbumArtworkAssignment> = dao.getAll().mapNotNull { it.toDomain() }

    suspend fun getForAlbum(albumKey: String): List<AlbumArtworkAssignment> = dao.getForAlbum(albumKey).mapNotNull { it.toDomain() }

    suspend fun get(albumKey: String, side: AlbumArtworkSide): AlbumArtworkAssignment? = dao.get(albumKey, side.name)?.toDomain()

    suspend fun upsert(assignment: AlbumArtworkAssignment) {
        dao.upsert(assignment.toEntity())
    }

    /** The restore epoch, for a later [replaceIfUnchanged]. */
    suspend fun restoreEpoch(): String = transactions.restoreEpoch()

    /** The side's current assignment and the baseline a later [replaceIfUnchanged] expects, read together. */
    suspend fun readForReplacement(albumKey: String, side: AlbumArtworkSide): AlbumArtworkReplacementState =
        transactions.inTransaction {
            val current = dao.get(albumKey, side.name)
            AlbumArtworkReplacementState(
                current = current?.toDomain(),
                baseline = AlbumArtworkBaseline(albumKey, side, current?.assetReference, current?.updatedAt, transactions.restoreEpoch())
            )
        }

    /**
     * Replaces [assignment]'s side in one transaction if [guard], evaluated inside it immediately
     * before the write, returns true. Whatever it replaced is returned, so its asset is deleted by
     * exactly the writer that replaced it. Manual artwork (no provenance) clears any provenance.
     */
    suspend fun replace(assignment: AlbumArtworkAssignment, guard: () -> Boolean = { true }): AlbumArtworkWriteResult {
        val entity = assignment.toEntity()
        return transactions.inTransaction {
            val previous = dao.get(assignment.albumKey, assignment.side.name)
            if (!guard()) return@inTransaction AlbumArtworkWriteResult.Refused
            dao.upsert(entity)
            AlbumArtworkWriteResult.Written(previous?.toDomain())
        }
    }

    /**
     * [replace], only if the side's row and the restore epoch are still those of [baseline]: the
     * commit boundary for a replacement started from that baseline.
     */
    suspend fun replaceIfUnchanged(
        assignment: AlbumArtworkAssignment,
        baseline: AlbumArtworkBaseline,
        guard: () -> Boolean
    ): AlbumArtworkWriteResult {
        require(baseline.albumKey == assignment.albumKey && baseline.side == assignment.side) {
            "The baseline belongs to another album side"
        }
        val entity = assignment.toEntity()
        return transactions.inTransaction {
            if (transactions.restoreEpoch() != baseline.restoreEpoch) return@inTransaction AlbumArtworkWriteResult.Restored
            val previous = dao.get(assignment.albumKey, assignment.side.name)
            if (!baseline.matches(previous)) return@inTransaction AlbumArtworkWriteResult.Changed(previous?.toDomain())
            if (!guard()) return@inTransaction AlbumArtworkWriteResult.Refused
            dao.upsert(entity)
            AlbumArtworkWriteResult.Written(previous?.toDomain())
        }
    }

    /** Removes one side in one transaction and returns what was removed, for its asset. */
    suspend fun remove(albumKey: String, side: AlbumArtworkSide): AlbumArtworkAssignment? = transactions.inTransaction {
        val previous = dao.get(albumKey, side.name)
        if (previous != null) dao.delete(albumKey, side.name)
        previous?.toDomain()
    }
}

/** Null only for a row of a side this version does not know. */
internal fun AlbumArtworkAssignmentEntity.toDomain(): AlbumArtworkAssignment? {
    val knownSide = AlbumArtworkSide.entries.firstOrNull { it.name == side } ?: return null
    val recordsProvenance = provenanceSourceId != null || provenanceFormatVersion != null || provenancePayload != null
    val provenance = if (recordsProvenance) {
        runCatching { AlbumArtworkProvenanceRecord(provenanceSourceId!!, provenanceFormatVersion!!, provenancePayload!!) }.getOrNull()
    } else {
        null
    }
    return AlbumArtworkAssignment(
        albumKey = albumKey,
        side = knownSide,
        assetReference = assetReference,
        updatedAt = updatedAt,
        descriptor = readDescriptor(),
        provenance = provenance,
        hasUnreadableProvenance = recordsProvenance && provenance == null
    )
}

private fun AlbumArtworkAssignmentEntity.readDescriptor(): AlbumArtworkDescriptor? = runCatching {
    AlbumArtworkDescriptor(
        identityVersion = identityVersion,
        displayTitle = displayTitle,
        displayArtist = displayArtist,
        normalizedTitle = normalizedTitle,
        normalizedAlbumArtist = normalizedAlbumArtist,
        folderLocations = AlbumArtworkIdentities.decodeLocations(folderLocations)!!,
        contentFingerprint = contentFingerprint
    )
}.getOrNull()

/**
 * The row for [this] assignment. An assignment whose descriptor or provenance is unreadable cannot
 * be written back as it was: callers replace or remove it instead.
 */
internal fun AlbumArtworkAssignment.toEntity(): AlbumArtworkAssignmentEntity {
    require(!hasUnreadableProvenance) { "An assignment with unreadable provenance cannot be written" }
    val described = requireNotNull(descriptor) { "An assignment without a readable descriptor cannot be written" }
    return AlbumArtworkAssignmentEntity(
        albumKey = albumKey,
        side = side.name,
        assetReference = assetReference,
        updatedAt = updatedAt,
        identityVersion = described.identityVersion,
        displayTitle = described.displayTitle,
        displayArtist = described.displayArtist,
        normalizedTitle = described.normalizedTitle,
        normalizedAlbumArtist = described.normalizedAlbumArtist,
        folderLocations = AlbumArtworkIdentities.encodeLocations(described.folderLocations),
        contentFingerprint = described.contentFingerprint,
        provenanceSourceId = provenance?.sourceId,
        provenanceFormatVersion = provenance?.formatVersion,
        provenancePayload = provenance?.payload
    )
}
