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
 * - [dormantOwn]: the album's own row (same owner key and side) when it was recorded for a
 *   different album that occupied the same folders: it does not apply, and stays dormant. A
 *   replacement writes exactly that row, so it must never replace it without the user's explicit
 *   confirmation ([AlbumArtworkOccupant]); a removal keeps it.
 */
internal data class AlbumArtworkSidePlan(
    val side: AlbumArtworkSide,
    val applied: AlbumArtworkAssignment?,
    val superseded: List<AlbumArtworkAssignment>,
    val dormantOwn: AlbumArtworkAssignment? = null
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
        val dormantOwn = assignments.firstOrNull { row -> row.side == side && row.albumKey == target.ownerKey }
            ?.takeUnless { own -> AlbumArtworkCompatibility.appliesTo(own, target) }
        return AlbumArtworkSidePlan(side, applied, superseded, dormantOwn)
    }
}

/**
 * Saved artwork of a different album, observed occupying one side of an album's location (its
 * owner key) without applying to it: replacing that side would delete it. A replacement may
 * proceed only with a confirmation naming exactly this row ([albumKey], [side], [assetReference],
 * [updatedAt]) as observed under [restoreEpoch]; any later row in its place, or any backup
 * restore since, needs a new decision.
 */
data class AlbumArtworkOccupant(
    val albumKey: String,
    val side: AlbumArtworkSide,
    val assetReference: String,
    val updatedAt: Long,
    val restoreEpoch: String,
    /** The album it was saved for, when recorded: descriptive only, never used to match. */
    val previousTitle: String?,
    val previousArtist: String?
) {
    /** Whether [row] is exactly the occupying row this confirmation was given for. */
    fun isExactly(row: AlbumArtworkAssignment): Boolean =
        row.albumKey == albumKey && row.side == side && row.assetReference == assetReference && row.updatedAt == updatedAt

    companion object {
        fun of(row: AlbumArtworkAssignment, restoreEpoch: String) = AlbumArtworkOccupant(
            albumKey = row.albumKey,
            side = row.side,
            assetReference = row.assetReference,
            updatedAt = row.updatedAt,
            restoreEpoch = restoreEpoch,
            previousTitle = row.descriptor?.displayTitle?.trim()?.takeIf(String::isNotEmpty),
            previousArtist = row.descriptor?.displayArtist?.trim()?.takeIf(String::isNotEmpty)
        )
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
    val isCarriedOver: Boolean,
    /** Saved artwork of a different album kept in this side's place, which saving would replace. */
    val occupant: AlbumArtworkOccupant? = null,
    /** Where the applied app-managed artwork came from, when it was saved from an online source. */
    val provenance: SavedAlbumArtworkProvenance? = null,
    /** The applied artwork was saved from an online source, but what was recorded about it cannot be read. */
    val hasUnreadableProvenance: Boolean = false,
    /**
     * The applied artwork is synthetic and this build does not display it ([isPresentable]), so
     * file artwork shows. It can still be replaced or removed.
     */
    val isSyntheticHidden: Boolean = false
) {
    /** App-managed artwork that did not come from the user's own files. */
    val isFromOnlineSource: Boolean get() = provenance != null || hasUnreadableProvenance

    /** App-managed artwork is assigned but its image is missing or unreadable, so file artwork shows. */
    val isManagedArtworkUnreadable: Boolean
        get() = hasManagedArtwork && !isSyntheticHidden && shown?.origin != AlbumArtworkOrigin.APP_MANAGED
}

/** Both sides of one album for the management screen, read together. */
data class AlbumArtworkManagementSnapshot(
    val target: AlbumArtworkTarget,
    val front: AlbumArtworkManagedSide,
    val back: AlbumArtworkManagedSide,
    /** The album as artwork is saved for it, read together with its sides. */
    val identity: AlbumArtworkIdentity? = null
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

    /**
     * Saved artwork of a different album occupies the side and no valid confirmation to replace
     * it was given (or it changed since): nothing was changed, and a new decision is needed.
     */
    CONFIRMATION_REQUIRED,

    /** The image could not be read or saved. */
    FAILED;

    val succeeded: Boolean get() = this == SAVED || this == REMOVED || this == NOTHING_TO_REMOVE

    companion object {
        fun of(outcome: AlbumArtworkChangeOutcome, albumStillCurrent: Boolean): AlbumArtworkActionOutcome = when (outcome) {
            is AlbumArtworkChangeOutcome.Assigned -> SAVED
            AlbumArtworkChangeOutcome.Superseded -> SUPERSEDED
            is AlbumArtworkChangeOutcome.ChangedConcurrently -> CHANGED_CONCURRENTLY
            AlbumArtworkChangeOutcome.BackupRestored -> BACKUP_RESTORED
            is AlbumArtworkChangeOutcome.ConfirmationRequired -> CONFIRMATION_REQUIRED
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
