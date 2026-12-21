package io.github.rsgarrido.sazanami.data

/**
 * One side of one library album as album artwork management sees it, planned against the whole
 * library with the Session 3 identity rules.
 *
 * - [applied]: the app-managed assignment that applies to the album: its own row, or exactly one
 *   row of a moved album that rebinds to it ([AlbumArtworkBindings]); null when none applies.
 * - [superseded]: every row of the same side under another owner key that binds to exactly this
 *   album (it applies now, or would apply once the album's own row is gone). A replacement or
 *   removal removes them too, so an older dormant assignment never reappears afterwards. Rows of
 *   other library albums, ambiguous rows, unmatched rows, rows recorded for an incompatible
 *   album ([AlbumArtworkCompatibility]) and rows whose descriptor cannot be read are never listed.
 */
internal data class AlbumArtworkSidePlan(
    val side: AlbumArtworkSide,
    val applied: AlbumArtworkAssignment?,
    val superseded: List<AlbumArtworkAssignment>
) {
    /** Whether app-managed artwork applies to this side, so there is something to remove. */
    val hasManagedArtwork: Boolean get() = applied != null

    /** Whether the applied artwork is the row of a moved album, kept for this album by rebinding. */
    val isCarriedOver: Boolean get() = applied != null && applied in superseded
}

internal object AlbumArtworkManagementPlanner {
    fun plan(
        target: AlbumArtworkIdentity,
        side: AlbumArtworkSide,
        assignments: Collection<AlbumArtworkAssignment>,
        library: Collection<AlbumArtworkIdentity>
    ): AlbumArtworkSidePlan {
        val libraryKeys = library.mapTo(hashSetOf(), AlbumArtworkIdentity::ownerKey)
        if (target.ownerKey !in libraryKeys) return AlbumArtworkSidePlan(side, applied = null, superseded = emptyList())
        val applied = AlbumArtworkBindings.bind(side, assignments, library)[target.ownerKey]
        val superseded = assignments.filter { row ->
            row.side == side &&
                row.albumKey != target.ownerKey &&
                // Another library album's own row is that album's, whatever it describes.
                row.albumKey !in libraryKeys &&
                row.descriptor?.let { descriptor ->
                    val match = AlbumArtworkDescriptorMatcher.match(row.albumKey, descriptor, library)
                    match is AlbumArtworkRebinding.Bound && match.identity.ownerKey == target.ownerKey &&
                        // The same compatibility rule as resolution: only rows that would apply.
                        AlbumArtworkCompatibility.appliesTo(row, match.identity)
                } == true
        }.sortedBy(AlbumArtworkAssignment::albumKey)
        return AlbumArtworkSidePlan(side, applied, superseded)
    }
}

/** A library album as artwork management addresses it: its grouping key and its artwork owner key. */
data class AlbumArtworkTarget(
    val albumKey: String,
    val ownerKey: String
)

/**
 * One side of an album for the management screen: what it shows now ([shown]), the file-derived
 * artwork a removal would reveal ([underlying]), and whether app-managed artwork applies.
 */
data class AlbumArtworkManagedSide(
    val side: AlbumArtworkSide,
    val shown: ResolvedAlbumArtwork?,
    val underlying: ResolvedAlbumArtwork?,
    /** Whether app-managed artwork is assigned to this side (even if its image cannot be read). */
    val hasManagedArtwork: Boolean,
    /** Whether the applied app-managed artwork was kept from a previous location of this album. */
    val isCarriedOver: Boolean
) {
    /** App-managed artwork is assigned but its image is missing or unreadable, so file artwork shows. */
    val isManagedArtworkUnreadable: Boolean
        get() = hasManagedArtwork && shown?.origin != AlbumArtworkOrigin.APP_MANAGED
}

/** Both sides of one album for the management screen, read together. */
data class AlbumArtworkManagementSnapshot(
    val target: AlbumArtworkTarget,
    val front: AlbumArtworkManagedSide,
    val back: AlbumArtworkManagedSide
) {
    fun side(side: AlbumArtworkSide): AlbumArtworkManagedSide = when (side) {
        AlbumArtworkSide.FRONT -> front
        AlbumArtworkSide.BACK -> back
    }
}

/** How a management action on one album side ended, for the user. */
enum class AlbumArtworkActionOutcome {
    SAVED,
    REMOVED,
    NOTHING_TO_REMOVE,

    /** The album is no longer in the library as it was (moved, regrouped or removed). */
    ALBUM_CHANGED,

    /** A later action on the same side replaced this one. */
    SUPERSEDED,

    /** The side was changed elsewhere meanwhile; that change stands. */
    CHANGED_CONCURRENTLY,

    /** A backup was restored meanwhile; the restored artwork stands. */
    BACKUP_RESTORED,

    /** The image could not be read or saved. */
    FAILED;

    val succeeded: Boolean get() = this == SAVED || this == REMOVED || this == NOTHING_TO_REMOVE

    companion object {
        fun of(outcome: AlbumArtworkChangeOutcome, albumStillCurrent: Boolean): AlbumArtworkActionOutcome = when (outcome) {
            is AlbumArtworkChangeOutcome.Assigned -> SAVED
            AlbumArtworkChangeOutcome.Superseded -> SUPERSEDED
            is AlbumArtworkChangeOutcome.ChangedConcurrently -> CHANGED_CONCURRENTLY
            AlbumArtworkChangeOutcome.BackupRestored -> BACKUP_RESTORED
            // The only guard the management screen adds is that the album is still the same one.
            AlbumArtworkChangeOutcome.Refused -> if (albumStillCurrent) FAILED else ALBUM_CHANGED
        }

        fun of(result: AlbumArtworkRemovalResult, albumStillCurrent: Boolean): AlbumArtworkActionOutcome = when (result) {
            is AlbumArtworkRemovalResult.Removed -> if (result.removed.isEmpty()) NOTHING_TO_REMOVE else REMOVED
            AlbumArtworkRemovalResult.Restored -> BACKUP_RESTORED
            AlbumArtworkRemovalResult.Refused -> if (albumStillCurrent) FAILED else ALBUM_CHANGED
        }
    }
}
