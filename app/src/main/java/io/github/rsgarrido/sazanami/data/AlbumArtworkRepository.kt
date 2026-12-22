package io.github.rsgarrido.sazanami.data

import io.github.rsgarrido.sazanami.data.local.AlbumArtworkAssignmentDao
import io.github.rsgarrido.sazanami.data.local.AlbumArtworkAssignmentEntity
import io.github.rsgarrido.sazanami.data.local.AppDatabase
import io.github.rsgarrido.sazanami.data.visual.VisualAssetReplacementCoordinator
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map

/**
 * One side of one album's app-managed artwork.
 *
 * [descriptor] is null only for a stored row whose descriptor cannot be read; such a row is still
 * reported (so its asset is never lost track of) but cannot be written back as it is.
 *
 * [provenance] is set for artwork saved from an online source and null for manual artwork.
 * [hasUnreadableProvenance] marks a row that records provenance which is incomplete, malformed or
 * of an unknown source or version: it is never treated, or rewritten, as manual artwork.
 */
data class AlbumArtworkAssignment(
    val albumKey: String,
    val side: AlbumArtworkSide,
    val assetReference: String,
    val updatedAt: Long,
    val descriptor: AlbumArtworkDescriptor?,
    val provenance: SavedAlbumArtworkProvenance? = null,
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

/** Every stored assignment and one side's baseline, as they were at the same moment. */
data class AlbumArtworkReviewState(
    val assignments: List<AlbumArtworkAssignment>,
    val baseline: AlbumArtworkBaseline
)

sealed class AlbumArtworkWriteResult {
    /**
     * Written. [previous] is the assignment it replaced on the same side, and [superseded] the
     * rows of other owner keys removed with it; the caller now owns all of their assets.
     */
    data class Written(
        val previous: AlbumArtworkAssignment?,
        val superseded: List<AlbumArtworkAssignment> = emptyList()
    ) : AlbumArtworkWriteResult()

    /** The caller's guard refused; nothing was written. */
    data object Refused : AlbumArtworkWriteResult()

    /** The side's assignment changed since the baseline was read; nothing was written. */
    data class Changed(val current: AlbumArtworkAssignment?) : AlbumArtworkWriteResult()

    /** A backup was restored since the baseline was read; nothing was written. */
    data object Restored : AlbumArtworkWriteResult()
}

/** How a guarded removal of one album side ended. */
sealed class AlbumArtworkRemovalResult {
    /** Removed. Every removed row is listed (possibly none), so its asset can be released. */
    data class Removed(val removed: List<AlbumArtworkAssignment>) : AlbumArtworkRemovalResult()

    /** The caller's guard refused; nothing was removed. */
    data object Refused : AlbumArtworkRemovalResult()

    /** A backup was restored since the removal was planned; nothing was removed. */
    data object Restored : AlbumArtworkRemovalResult()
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
     * What a replacement of [side] of [albumKey] is planned from and shown to the user with. Read
     * in one transaction, so the plan and the baseline that later guards it always agree.
     */
    suspend fun readForReview(albumKey: String, side: AlbumArtworkSide): AlbumArtworkReviewState =
        transactions.inTransaction {
            val rows = dao.getAll()
            val current = rows.firstOrNull { it.albumKey == albumKey && it.side == side.name }
            AlbumArtworkReviewState(
                assignments = rows.mapNotNull { it.toDomain() },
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
     *
     * [supersede] lists rows of the same side under other owner keys (for example, the row of a
     * moved album that applied to this album by rebinding) to remove in the same transaction, so
     * that none of them can apply to the album again later. Each is removed only while it is
     * still exactly as listed; if any changed or disappeared, nothing is written.
     */
    suspend fun replaceIfUnchanged(
        assignment: AlbumArtworkAssignment,
        baseline: AlbumArtworkBaseline,
        // Before [guard], so existing callers keep passing the guard as a trailing lambda.
        supersede: Collection<AlbumArtworkAssignment> = emptyList(),
        guard: () -> Boolean
    ): AlbumArtworkWriteResult {
        require(baseline.albumKey == assignment.albumKey && baseline.side == assignment.side) {
            "The baseline belongs to another album side"
        }
        requireSupersedable(assignment.albumKey, assignment.side, supersede)
        val entity = assignment.toEntity()
        return transactions.inTransaction {
            if (transactions.restoreEpoch() != baseline.restoreEpoch) return@inTransaction AlbumArtworkWriteResult.Restored
            val previous = dao.get(assignment.albumKey, assignment.side.name)
            if (!baseline.matches(previous)) return@inTransaction AlbumArtworkWriteResult.Changed(previous?.toDomain())
            if (supersede.any { !isStillStored(it) }) {
                return@inTransaction AlbumArtworkWriteResult.Changed(previous?.toDomain())
            }
            if (!guard()) return@inTransaction AlbumArtworkWriteResult.Refused
            dao.upsert(entity)
            supersede.forEach { dao.delete(it.albumKey, it.side.name) }
            AlbumArtworkWriteResult.Written(previous?.toDomain(), supersede.toList())
        }
    }

    /**
     * Removes [side] of [albumKey] (whatever it is now) and every row of [supersede] that is still
     * exactly as listed, in one transaction, if no backup was restored since [restoreEpoch] was
     * read and [guard] (evaluated inside the transaction) allows it. A listed row that another
     * writer changed meanwhile is left as it is: nothing is removed that was not seen.
     *
     * The album's own row is removed only if [ownApplies] (evaluated in the transaction on the
     * row as it is then) allows it: a row recorded for a different album that used to occupy the
     * same folders does not apply to this album, and is kept dormant rather than removed.
     */
    suspend fun removeApplied(
        albumKey: String,
        side: AlbumArtworkSide,
        supersede: Collection<AlbumArtworkAssignment>,
        restoreEpoch: String,
        // Before [guard], so existing callers keep passing the guard as a trailing lambda.
        ownApplies: (AlbumArtworkAssignment) -> Boolean = { true },
        guard: () -> Boolean = { true }
    ): AlbumArtworkRemovalResult {
        requireSupersedable(albumKey, side, supersede)
        return transactions.inTransaction {
            if (transactions.restoreEpoch() != restoreEpoch) return@inTransaction AlbumArtworkRemovalResult.Restored
            if (!guard()) return@inTransaction AlbumArtworkRemovalResult.Refused
            val removed = mutableListOf<AlbumArtworkAssignment>()
            dao.get(albumKey, side.name)?.let { own ->
                val domain = own.toDomain()
                if (domain != null && !ownApplies(domain)) return@let
                dao.delete(albumKey, side.name)
                domain?.let(removed::add)
            }
            supersede.forEach { row ->
                if (isStillStored(row)) {
                    dao.delete(row.albumKey, row.side.name)
                    removed += row
                }
            }
            AlbumArtworkRemovalResult.Removed(removed)
        }
    }

    private suspend fun isStillStored(row: AlbumArtworkAssignment): Boolean {
        val current = dao.get(row.albumKey, row.side.name) ?: return false
        return current.assetReference == row.assetReference && current.updatedAt == row.updatedAt
    }

    private fun requireSupersedable(albumKey: String, side: AlbumArtworkSide, supersede: Collection<AlbumArtworkAssignment>) {
        require(supersede.all { it.side == side && it.albumKey != albumKey }) {
            "Only rows of the same side under other owner keys can be superseded"
        }
        require(supersede.distinctBy(AlbumArtworkAssignment::albumKey).size == supersede.size) { "Superseded rows are distinct" }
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
    val provenance = SavedAlbumArtworkProvenanceFormat.decode(provenanceSourceId, provenanceFormatVersion, provenancePayload)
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
    val recorded = provenance?.let(SavedAlbumArtworkProvenanceFormat::encode)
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
        provenanceSourceId = recorded?.sourceId,
        provenanceFormatVersion = recorded?.formatVersion,
        provenancePayload = recorded?.payload
    )
}
