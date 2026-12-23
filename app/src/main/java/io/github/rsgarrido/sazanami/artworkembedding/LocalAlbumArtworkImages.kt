package io.github.rsgarrido.sazanami.artworkembedding

import android.content.Context
import android.graphics.BitmapFactory
import android.media.ExifInterface
import android.net.Uri
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import io.github.rsgarrido.sazanami.data.FrontArtworkImageData
import io.github.rsgarrido.sazanami.data.visual.VisualAssetStore
import io.github.rsgarrido.sazanami.online.images.OnlineImageFormat
import io.github.rsgarrido.sazanami.online.images.OnlineImageInspection
import io.github.rsgarrido.sazanami.online.images.OnlineImageInspector
import io.github.rsgarrido.sazanami.online.images.OnlineImageProblem
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.InputStream

/**
 * An image the user chose on the device, verified, in memory only. [picture] was decoded from the
 * very bytes that [artwork] hands over, so what is reviewed is what is embedded, even if the
 * original is changed or deleted meanwhile. Nothing is copied to storage, so nothing is left there.
 */
internal class LocalAlbumArtworkImage(
    private val bytes: ByteArray,
    val mediaType: String,
    val width: Int,
    val height: Int,
    val picture: ImageBitmap
) {
    fun artwork(): FrontArtworkImageData = FrontArtworkImageData(bytes, mediaType, width, height)

    override fun toString(): String = "LocalAlbumArtworkImage($mediaType, ${width}x$height, ${bytes.size} bytes)"
}

/** Why a chosen image cannot be embedded. It may still be possible to save it in the app, which converts it. */
internal enum class LocalAlbumArtworkImageProblem {
    /** It could not be opened, read or displayed. */
    UNREADABLE,

    /** More data, or larger dimensions, than is embedded in every file of an album. */
    TOO_LARGE,

    /** Neither a JPEG nor a (still) PNG image. Images are never converted to be embedded. */
    UNSUPPORTED_FORMAT,

    /** It ends early, or holds other data after the image. */
    INCOMPLETE
}

internal sealed interface LocalAlbumArtworkImageLoad {
    class Loaded(val image: LocalAlbumArtworkImage) : LocalAlbumArtworkImageLoad
    class Refused(val problem: LocalAlbumArtworkImageProblem) : LocalAlbumArtworkImageLoad
}

/**
 * Reads images the user chose on the device, for embedding. The amount read is bounded, whatever the
 * provider says about it; the format is told from the bytes, never from a name or a declared type;
 * and the structure and dimensions are checked, with the same limits as for any other image that is
 * embedded, before anything is decoded.
 */
internal class LocalAlbumArtworkImages(
    private val open: (Uri) -> InputStream?,
    /** Decodes a picture to show, whole and the right way up, or returns null if that is not possible. */
    private val decode: (ByteArray) -> ImageBitmap?
) {
    /** Blocking; call off the main thread. [source] is only read. */
    fun load(source: Uri): LocalAlbumArtworkImageLoad {
        val bytes = try {
            open(source)?.use { it.readAtMost(OnlineImageInspector.MAX_BYTES + 1) }
        } catch (_: Exception) {
            // Whatever a content provider throws, such as when it revoked access or lost the file.
            null
        } ?: return refused(LocalAlbumArtworkImageProblem.UNREADABLE)
        // The inspector compares with a declared type. Anything that is not the one named here is
        // refused, a WebP image as a mismatch.
        val declared = if (bytes.firstOrNull() == PNG_FIRST_BYTE) OnlineImageFormat.PNG else OnlineImageFormat.JPEG
        val facts = when (val found = OnlineImageInspector.inspect(bytes, declared.mediaType)) {
            is OnlineImageInspection.Valid -> found.facts
            is OnlineImageInspection.Invalid -> return refused(problemOf(found.problem))
        }
        val picture = try {
            decode(bytes)
        } catch (_: Exception) {
            null
        } catch (_: OutOfMemoryError) {
            null
        } ?: return refused(LocalAlbumArtworkImageProblem.UNREADABLE)
        return LocalAlbumArtworkImageLoad.Loaded(
            LocalAlbumArtworkImage(bytes, facts.format.mediaType, facts.width, facts.height, picture)
        )
    }

    private fun refused(problem: LocalAlbumArtworkImageProblem) = LocalAlbumArtworkImageLoad.Refused(problem)

    private fun problemOf(problem: OnlineImageProblem): LocalAlbumArtworkImageProblem = when (problem) {
        OnlineImageProblem.EMPTY,
        OnlineImageProblem.UNREADABLE -> LocalAlbumArtworkImageProblem.UNREADABLE
        OnlineImageProblem.TOO_LARGE,
        OnlineImageProblem.UNSAFE_DIMENSIONS -> LocalAlbumArtworkImageProblem.TOO_LARGE
        OnlineImageProblem.UNSUPPORTED_FORMAT,
        OnlineImageProblem.TYPE_MISMATCH,
        OnlineImageProblem.ANIMATED -> LocalAlbumArtworkImageProblem.UNSUPPORTED_FORMAT
        OnlineImageProblem.MALFORMED -> LocalAlbumArtworkImageProblem.INCOMPLETE
    }

    companion object {
        /** Enough to judge an image on a large screen; what is embedded is the file itself. */
        private const val MAX_PICTURE_DIMENSION = 1_200
        private const val PNG_FIRST_BYTE = 0x89.toByte()

        fun forApplication(context: Context): LocalAlbumArtworkImages {
            val resolver = context.applicationContext.contentResolver
            return LocalAlbumArtworkImages(open = resolver::openInputStream, decode = ::decodePicture)
        }

        /** Stops after [limit] bytes, so that a longer stream is noticed without being read. */
        private fun InputStream.readAtMost(limit: Long): ByteArray {
            val output = ByteArrayOutputStream()
            val buffer = ByteArray(DEFAULT_BUFFER_SIZE)
            while (output.size() < limit) {
                val count = read(buffer, 0, minOf(buffer.size.toLong(), limit - output.size()).toInt())
                if (count < 0) break
                output.write(buffer, 0, count)
            }
            return output.toByteArray()
        }

        /** Subsampled so its longer side stays below twice the maximum, and turned as the image says. */
        private fun decodePicture(bytes: ByteArray): ImageBitmap? {
            val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            BitmapFactory.decodeByteArray(bytes, 0, bytes.size, bounds)
            if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return null
            var sample = 1
            while (maxOf(bounds.outWidth, bounds.outHeight) / (sample * 2) >= MAX_PICTURE_DIMENSION) sample *= 2
            val decoded = BitmapFactory.decodeByteArray(
                bytes, 0, bytes.size, BitmapFactory.Options().apply { inSampleSize = sample }
            ) ?: return null
            val orientation = try {
                ExifInterface(ByteArrayInputStream(bytes))
                    .getAttributeInt(ExifInterface.TAG_ORIENTATION, ExifInterface.ORIENTATION_NORMAL)
            } catch (_: Exception) {
                ExifInterface.ORIENTATION_NORMAL
            }
            return VisualAssetStore.applyOrientation(decoded, orientation).asImageBitmap()
        }
    }
}
