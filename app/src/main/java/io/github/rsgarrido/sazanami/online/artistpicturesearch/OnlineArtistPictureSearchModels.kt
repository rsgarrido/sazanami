package io.github.rsgarrido.sazanami.online.artistpicturesearch

import io.github.rsgarrido.sazanami.data.ArtistIdentity
import io.github.rsgarrido.sazanami.online.artistpictureassignment.ArtistPictureAssignmentProblem
import io.github.rsgarrido.sazanami.online.artistpictureassignment.ArtistPictureReplacementConfirmation
import io.github.rsgarrido.sazanami.online.artistpictures.ArtistPictureImageProblem
import io.github.rsgarrido.sazanami.online.artistpictures.ArtistPictureOption
import io.github.rsgarrido.sazanami.online.artistpictures.ArtistPictureUnavailability
import io.github.rsgarrido.sazanami.online.catalog.OnlineCatalogFailure
import io.github.rsgarrido.sazanami.online.catalog.OnlineCatalogFailureReason
import io.github.rsgarrido.sazanami.online.catalog.OnlineCatalogQueryProblem
import io.github.rsgarrido.sazanami.online.musicbrainz.MusicBrainzArtistCandidate

/**
 * The library artist one session finds a picture for, as the user chose it. [displayName] is the
 * local name as shown in the library: the suggested search text, which the user may edit.
 */
class ArtistPictureSearchTarget internal constructor(
    val sessionId: Long,
    val identity: ArtistIdentity,
    val displayName: String
) {
    override fun toString(): String = "ArtistPictureSearchTarget($sessionId)"
}

/** Why a step produced no usable answer; shown with fixed, localized messages. */
enum class ArtistPictureSearchFailureKind {
    OFFLINE,

    /** The unmetered-only preference cannot be satisfied. */
    NETWORK_RESTRICTED,

    /** A provider is limiting requests; see [ArtistPictureSearchFailure.retryAfterMillis]. */
    COOLDOWN,

    /** A provider could not be reached or failed temporarily. */
    PROVIDER_UNAVAILABLE,

    /** A provider refused the request. */
    PROVIDER_REJECTED,

    /** A provider's answer could not be interpreted. */
    RESPONSE,

    /** The temporary download area has no room. */
    STORAGE_LIMIT,

    /** Something unexpected went wrong locally. */
    INTERNAL
}

class ArtistPictureSearchFailure internal constructor(
    val kind: ArtistPictureSearchFailureKind,
    /** How long the provider asked to wait, when it said so. */
    val retryAfterMillis: Long? = null
) {
    override fun toString(): String = "ArtistPictureSearchFailure($kind)"

    internal companion object {
        /** Null for an authorization failure, which is reported as such rather than as a failure. */
        fun of(failure: OnlineCatalogFailure): ArtistPictureSearchFailure? {
            val kind = when (failure.reason) {
                OnlineCatalogFailureReason.NOT_AUTHORIZED,
                OnlineCatalogFailureReason.AUTHORIZATION_REVOKED -> return null
                OnlineCatalogFailureReason.OFFLINE -> ArtistPictureSearchFailureKind.OFFLINE
                OnlineCatalogFailureReason.NETWORK_RESTRICTED -> ArtistPictureSearchFailureKind.NETWORK_RESTRICTED
                OnlineCatalogFailureReason.RATE_LIMITED,
                OnlineCatalogFailureReason.PROVIDER_COOLDOWN -> ArtistPictureSearchFailureKind.COOLDOWN
                OnlineCatalogFailureReason.CONNECTION_FAILED,
                OnlineCatalogFailureReason.PROVIDER_UNAVAILABLE -> ArtistPictureSearchFailureKind.PROVIDER_UNAVAILABLE
                OnlineCatalogFailureReason.INVALID_REQUEST -> ArtistPictureSearchFailureKind.PROVIDER_REJECTED
                OnlineCatalogFailureReason.MALFORMED_RESPONSE,
                OnlineCatalogFailureReason.UNSUPPORTED_RESPONSE -> ArtistPictureSearchFailureKind.RESPONSE
                OnlineCatalogFailureReason.STORAGE_LIMIT -> ArtistPictureSearchFailureKind.STORAGE_LIMIT
            }
            return ArtistPictureSearchFailure(kind, failure.retryAfter?.delayMillis)
        }

        val INTERNAL = ArtistPictureSearchFailure(ArtistPictureSearchFailureKind.INTERNAL)
    }
}

/** The artist search: text-only candidates, never selected or looked up automatically. */
sealed class ArtistSearchStatus {
    /** Nothing sent yet: the field holds the suggested name until the user searches. */
    data object Idle : ArtistSearchStatus()

    class Searching internal constructor(val requestId: Long) : ArtistSearchStatus()

    class Results internal constructor(
        val requestId: Long,
        val candidates: List<MusicBrainzArtistCandidate>,
        /** More artists matched than are shown. */
        val truncated: Boolean,
        /** Records that were malformed or duplicated and left out. */
        val skippedRecords: Int
    ) : ArtistSearchStatus() {
        override fun toString(): String = "Results(${candidates.size})"
    }

    class NoResults internal constructor(val requestId: Long, val skippedRecords: Int) : ArtistSearchStatus()

    data object Cancelled : ArtistSearchStatus()

    /** Refused locally; nothing was sent. */
    class InvalidQuery internal constructor(val problem: OnlineCatalogQueryProblem) : ArtistSearchStatus()

    data object NotAuthorized : ArtistSearchStatus()

    class Failed internal constructor(val failure: ArtistPictureSearchFailure) : ArtistSearchStatus()
}

/** The pictures of the one artist the user selected. */
sealed class ArtistPicturesStatus {
    data object None : ArtistPicturesStatus()

    data object Loading : ArtistPicturesStatus()

    class Found internal constructor(
        val options: List<ArtistPictureOption>,
        /** Stated pictures that are not offered (license, format or source problems). */
        val rejectedCount: Int,
        /** The artist states more pictures than are considered. */
        val truncated: Boolean
    ) : ArtistPicturesStatus() {
        override fun toString(): String = "Found(${options.size})"
    }

    class Unavailable internal constructor(
        val reason: ArtistPictureUnavailability,
        val rejectedCount: Int
    ) : ArtistPicturesStatus() {
        override fun toString(): String = "Unavailable($reason)"
    }

    data object Cancelled : ArtistPicturesStatus()

    data object NotAuthorized : ArtistPicturesStatus()

    class Failed internal constructor(val failure: ArtistPictureSearchFailure) : ArtistPicturesStatus()
}

/**
 * A preview decoded in memory from a verified download. [image] is the platform image (an
 * `ImageBitmap` in the app); nothing about it is kept once the preview is dismissed.
 */
class ArtistPicturePreview internal constructor(val image: Any, val width: Int, val height: Int) {
    override fun toString(): String = "ArtistPicturePreview(${width}x$height)"
}

sealed class ArtistPicturePreviewStatus {
    data object Loading : ArtistPicturePreviewStatus()

    class Ready internal constructor(val preview: ArtistPicturePreview) : ArtistPicturePreviewStatus()

    /** The provider's file is not an acceptable picture; it cannot be saved either. */
    class Rejected internal constructor(val problem: ArtistPictureImageProblem?) : ArtistPicturePreviewStatus()

    data object NotFound : ArtistPicturePreviewStatus()

    data object Cancelled : ArtistPicturePreviewStatus()

    data object NotAuthorized : ArtistPicturePreviewStatus()

    class Failed internal constructor(val failure: ArtistPictureSearchFailure) : ArtistPicturePreviewStatus()
}

/** The candidate the user explicitly chose to inspect, with its attribution and preview. */
class ArtistPictureInspection internal constructor(
    val option: ArtistPictureOption,
    val preview: ArtistPicturePreviewStatus
) {
    override fun toString(): String = "ArtistPictureInspection($preview)"
}

sealed class ArtistPictureSaveStatus {
    data object Idle : ArtistPictureSaveStatus()

    /** Checking the artist's current picture, then downloading, verifying and saving. */
    data object Saving : ArtistPictureSaveStatus()

    /** Nothing was requested or changed; the user must confirm replacing what is shown now. */
    class Confirming internal constructor(val confirmation: ArtistPictureReplacementConfirmation) : ArtistPictureSaveStatus()

    /** Saved for offline use; it is now the artist's picture. */
    data object Saved : ArtistPictureSaveStatus()

    class NotSaved internal constructor(
        val problem: ArtistPictureAssignmentProblem,
        val imageProblem: ArtistPictureImageProblem? = null
    ) : ArtistPictureSaveStatus() {
        override fun toString(): String = "NotSaved($problem)"
    }
}

/** Everything one session shows. Each new session starts from [ArtistPictureSearchState()] again. */
data class ArtistPictureSearchState(
    val target: ArtistPictureSearchTarget? = null,
    val search: ArtistSearchStatus = ArtistSearchStatus.Idle,
    /** The artist the user selected from [search]'s results; never chosen automatically. */
    val selectedArtist: MusicBrainzArtistCandidate? = null,
    val pictures: ArtistPicturesStatus = ArtistPicturesStatus.None,
    val inspection: ArtistPictureInspection? = null,
    val save: ArtistPictureSaveStatus = ArtistPictureSaveStatus.Idle
) {
    /** A save may be started: a ready preview is shown and nothing is saving or awaiting confirmation. */
    val canSave: Boolean
        get() = inspection?.preview is ArtistPicturePreviewStatus.Ready &&
            (save is ArtistPictureSaveStatus.Idle || save is ArtistPictureSaveStatus.NotSaved)
}
