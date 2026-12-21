package io.github.rsgarrido.sazanami.online.artistpicturesearch

import android.graphics.BitmapFactory
import androidx.compose.ui.graphics.asImageBitmap
import java.io.File

/**
 * Decodes a verified download into an in-memory preview, subsampled so its longer side is at most
 * about twice the requested maximum. The file has already been checked to be a still JPEG, PNG or
 * WebP image with safe dimensions; anything that still fails to decode has no preview.
 */
internal object AndroidArtistPicturePreviewDecoder : ArtistPicturePreviewDecoder {
    override fun decode(file: File, maxDimension: Int): ArtistPicturePreview? = runCatching {
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeFile(file.path, bounds)
        if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return null
        var sample = 1
        while (maxOf(bounds.outWidth, bounds.outHeight) / (sample * 2) >= maxDimension) sample *= 2
        val bitmap = BitmapFactory.decodeFile(file.path, BitmapFactory.Options().apply { inSampleSize = sample }) ?: return null
        ArtistPicturePreview(bitmap.asImageBitmap(), bitmap.width, bitmap.height)
    }.getOrNull()
}
