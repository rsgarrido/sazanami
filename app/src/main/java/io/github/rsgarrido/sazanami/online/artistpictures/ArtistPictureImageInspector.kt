package io.github.rsgarrido.sazanami.online.artistpictures

import io.github.rsgarrido.sazanami.online.images.OnlineImageFacts
import io.github.rsgarrido.sazanami.online.images.OnlineImageFormat
import io.github.rsgarrido.sazanami.online.images.OnlineImageInspection
import io.github.rsgarrido.sazanami.online.images.OnlineImageInspector
import io.github.rsgarrido.sazanami.online.images.OnlineImageProblem
import java.io.File

/** Image formats an online artist picture may be downloaded in. */
typealias ArtistPictureImageFormat = OnlineImageFormat

/** What a downloaded file actually is, read from its bytes. */
typealias ArtistPictureImageFacts = OnlineImageFacts

/** Why downloaded bytes are not accepted as an artist picture. */
enum class ArtistPictureImageProblem {
    EMPTY,
    TOO_LARGE,

    /** Not a JPEG, PNG or WebP image, or a variant Android cannot reliably decode. */
    UNSUPPORTED_FORMAT,

    /** The bytes are a different format than the response declared. */
    TYPE_MISMATCH,

    /** The structure is broken or the file ends early. */
    MALFORMED,

    /** Animated images are not accepted as pictures. */
    ANIMATED,

    /** Zero, or larger than an artist picture may be decoded at. */
    UNSAFE_DIMENSIONS,

    /** Not the size the file description said the thumbnail would have. */
    DIMENSIONS_MISMATCH,

    /** The file disappeared or could not be read. */
    UNREADABLE
}

sealed class ArtistPictureImageInspection {
    class Valid internal constructor(val facts: ArtistPictureImageFacts) : ArtistPictureImageInspection() {
        override fun toString(): String = "Valid($facts)"
    }

    class Invalid internal constructor(val problem: ArtistPictureImageProblem) : ArtistPictureImageInspection() {
        override fun toString(): String = "Invalid($problem)"
    }
}

/**
 * [OnlineImageInspector] in artist picture terms. The checks and limits are the shared ones;
 * [ArtistPictureImageProblem.DIMENSIONS_MISMATCH] is found by [ArtistPictureDownloader], which
 * knows the size the file description announced.
 */
internal object ArtistPictureImageInspector {
    const val MAX_BYTES = OnlineImageInspector.MAX_BYTES
    const val MAX_DIMENSION = OnlineImageInspector.MAX_DIMENSION
    const val MAX_PIXELS = OnlineImageInspector.MAX_PIXELS

    fun inspect(file: File, declaredMediaType: String?, maxBytes: Long = MAX_BYTES): ArtistPictureImageInspection =
        OnlineImageInspector.inspect(file, declaredMediaType, maxBytes).forArtistPicture()

    fun inspect(bytes: ByteArray, declaredMediaType: String?, maxBytes: Long = MAX_BYTES): ArtistPictureImageInspection =
        OnlineImageInspector.inspect(bytes, declaredMediaType, maxBytes).forArtistPicture()

    private fun OnlineImageInspection.forArtistPicture(): ArtistPictureImageInspection = when (this) {
        is OnlineImageInspection.Valid -> ArtistPictureImageInspection.Valid(facts)
        is OnlineImageInspection.Invalid -> ArtistPictureImageInspection.Invalid(
            when (problem) {
                OnlineImageProblem.EMPTY -> ArtistPictureImageProblem.EMPTY
                OnlineImageProblem.TOO_LARGE -> ArtistPictureImageProblem.TOO_LARGE
                OnlineImageProblem.UNSUPPORTED_FORMAT -> ArtistPictureImageProblem.UNSUPPORTED_FORMAT
                OnlineImageProblem.TYPE_MISMATCH -> ArtistPictureImageProblem.TYPE_MISMATCH
                OnlineImageProblem.MALFORMED -> ArtistPictureImageProblem.MALFORMED
                OnlineImageProblem.ANIMATED -> ArtistPictureImageProblem.ANIMATED
                OnlineImageProblem.UNSAFE_DIMENSIONS -> ArtistPictureImageProblem.UNSAFE_DIMENSIONS
                OnlineImageProblem.UNREADABLE -> ArtistPictureImageProblem.UNREADABLE
            }
        )
    }
}
