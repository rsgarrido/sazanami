package io.github.rsgarrido.sazanami.online.albumartworkassignment

import io.github.rsgarrido.sazanami.data.AlbumArtworkAssignment
import io.github.rsgarrido.sazanami.data.AlbumArtworkBaseline
import io.github.rsgarrido.sazanami.data.AlbumArtworkIdentity
import io.github.rsgarrido.sazanami.data.AlbumArtworkManagementPlanner
import io.github.rsgarrido.sazanami.data.AlbumArtworkOccupant
import io.github.rsgarrido.sazanami.data.AlbumArtworkReviewState
import io.github.rsgarrido.sazanami.data.AlbumArtworkSide
import io.github.rsgarrido.sazanami.data.AlbumArtworkSidePlan
import io.github.rsgarrido.sazanami.data.SavedAlbumArtworkProvenance
import io.github.rsgarrido.sazanami.online.OnlineAuthorizationTicket
import io.github.rsgarrido.sazanami.online.albumartwork.OnlineAlbumArtworkCandidate
import io.github.rsgarrido.sazanami.online.albumartwork.OnlineAlbumArtworkKind
import io.github.rsgarrido.sazanami.online.albumartwork.OnlineAlbumArtworkPreview
import io.github.rsgarrido.sazanami.online.catalog.MusicBrainzId
import io.github.rsgarrido.sazanami.online.coverart.CoverArtImageId

/** Something about a reviewed assignment that the user must explicitly accept before it is saved. */
internal enum class OnlineAlbumArtworkAcknowledgement {
    /** Artwork saved in the app for this album side is deleted; see [OnlineAlbumArtworkReview.replaced]. */
    REPLACES_SAVED_ARTWORK,

    /** Artwork kept for a different album is deleted; see [OnlineAlbumArtworkReview.occupant]. */
    REPLACES_ANOTHER_ALBUMS_ARTWORK,

    /** The image is not reported to show the side it would be saved as (or nothing is reported). */
    SIDE_NOT_REPORTED
}

/**
 * One proposed assignment, exactly as the user is asked to decide on it: this image as this side
 * of this album, in place of what was saved there when it was reviewed. Nothing in it can be
 * changed, and it is what [OnlineAlbumArtworkAssigner.confirm] takes, so a confirmation can never
 * be used for another album, side or image, or for artwork the user was not shown.
 */
internal class OnlineAlbumArtworkReview internal constructor(
    /** The library album as it was when reviewed. */
    val album: AlbumArtworkIdentity,
    val side: AlbumArtworkSide,
    val preview: OnlineAlbumArtworkPreview,
    /** What will be recorded about the image. */
    val provenance: SavedAlbumArtworkProvenance,
    private val saved: AlbumArtworkReviewState,
    library: Collection<AlbumArtworkIdentity>
) {
    val release: MusicBrainzId get() = preview.candidate.release
    val image: CoverArtImageId get() = preview.candidate.id

    /** What is held to be unchanged when it is saved. */
    internal val baseline: AlbumArtworkBaseline get() = saved.baseline
    internal val ticket: OnlineAuthorizationTicket get() = preview.ticket
    internal val plan: AlbumArtworkSidePlan = planIn(library)

    /**
     * The album's own saved artwork for this side, manual or online, which saving deletes: what
     * applies now, and anything kept from the album's earlier locations. Artwork embedded in music
     * files or found in their folder is not listed: it is never changed, only no longer shown.
     */
    val replaced: List<AlbumArtworkAssignment> = (listOfNotNull(plan.applied) + plan.superseded).distinct()

    /** Artwork kept for a different album in this album's place, which saving deletes. */
    val occupant: AlbumArtworkOccupant? = plan.dormantOwn?.let { AlbumArtworkOccupant.of(it, baseline.restoreEpoch) }

    /** What the user has to accept. Empty when an explicit decision to save is all that is needed. */
    val required: Set<OnlineAlbumArtworkAcknowledgement> = buildSet {
        if (replaced.isNotEmpty()) add(OnlineAlbumArtworkAcknowledgement.REPLACES_SAVED_ARTWORK)
        if (occupant != null) add(OnlineAlbumArtworkAcknowledgement.REPLACES_ANOTHER_ALBUMS_ARTWORK)
        if (!preview.candidate.isReportedAs(side)) add(OnlineAlbumArtworkAcknowledgement.SIDE_NOT_REPORTED)
    }

    /** Whether [library] still has exactly the reviewed album, with the same saved artwork applying to it. */
    internal fun matches(library: Collection<AlbumArtworkIdentity>): Boolean =
        library.any { it == album } && planIn(library) == plan

    private fun planIn(library: Collection<AlbumArtworkIdentity>): AlbumArtworkSidePlan =
        AlbumArtworkManagementPlanner.plan(album, side, saved.assignments, library)

    override fun toString(): String = "OnlineAlbumArtworkReview($side, $preview, required=$required)"
}

/** Whether the image's reported types include [side]. Nothing else about the image counts. */
internal fun OnlineAlbumArtworkCandidate.isReportedAs(side: AlbumArtworkSide): Boolean = types.contains(
    when (side) {
        AlbumArtworkSide.FRONT -> OnlineAlbumArtworkKind.FRONT_TYPE
        AlbumArtworkSide.BACK -> OnlineAlbumArtworkKind.BACK_TYPE
    }
)

/** Why an assignment could not be reviewed or saved. */
internal enum class OnlineAlbumArtworkAssignmentProblem {
    /** This build does not offer online album artwork, or not from the image's source. */
    SOURCE_NOT_AVAILABLE,

    /** Online album artwork is not, or no longer, authorized. Allowing it again does not revive a review. */
    NOT_AUTHORIZED,

    /** The preview has expired, was replaced or deleted, or was already used. */
    PREVIEW_UNAVAILABLE,

    /** The preview's file is no longer the image that was verified. */
    PREVIEW_ALTERED,

    /** What is known about the image cannot be recorded, so it is not saved without it. */
    PROVENANCE_UNUSABLE,

    /** The image could not be decoded, or its copy could not be stored. */
    IMAGE_NOT_IMPORTED,

    /** The album is no longer in the library as it was. */
    ALBUM_CHANGED,

    /** The saved artwork that was reviewed has changed since; that change stands. */
    EXISTING_ARTWORK_CHANGED,

    /** A later change or removal of the same side replaced this one, and stands. */
    REPLACED_CONCURRENTLY,

    /** A backup was restored since the review. */
    BACKUP_RESTORED,

    /** Not the current review: superseded, dismissed, cleared or already used. */
    STALE_REVIEW,

    /** Another assignment is being saved; it was not interrupted. */
    SAVE_IN_PROGRESS,

    CANCELLED,

    /** Saved artwork could not be read or written. */
    STORAGE_FAILED
}

internal sealed class OnlineAlbumArtworkReviewOutcome {
    /** Nothing has been saved: the user decides next. */
    class Ready internal constructor(val review: OnlineAlbumArtworkReview) : OnlineAlbumArtworkReviewOutcome() {
        override fun toString(): String = "Ready($review)"
    }

    class NotReviewed internal constructor(val problem: OnlineAlbumArtworkAssignmentProblem) : OnlineAlbumArtworkReviewOutcome() {
        override fun toString(): String = "NotReviewed($problem)"
    }
}

internal sealed class OnlineAlbumArtworkSaveOutcome {
    /** Committed, with its provenance. It is the album's artwork from now on, offline too. */
    class Saved internal constructor(val assignment: AlbumArtworkAssignment) : OnlineAlbumArtworkSaveOutcome() {
        override fun toString(): String = "Saved(${assignment.side})"
    }

    /** Nothing was started: [missing] still has to be accepted. [review] can still be confirmed. */
    class AcknowledgementRequired internal constructor(
        val review: OnlineAlbumArtworkReview,
        val missing: Set<OnlineAlbumArtworkAcknowledgement>
    ) : OnlineAlbumArtworkSaveOutcome() {
        override fun toString(): String = "AcknowledgementRequired($missing)"
    }

    /** Nothing was saved, and nothing stored for it remains. What was saved before is unchanged. */
    class NotSaved internal constructor(val problem: OnlineAlbumArtworkAssignmentProblem) : OnlineAlbumArtworkSaveOutcome() {
        override fun toString(): String = "NotSaved($problem)"
    }
}
