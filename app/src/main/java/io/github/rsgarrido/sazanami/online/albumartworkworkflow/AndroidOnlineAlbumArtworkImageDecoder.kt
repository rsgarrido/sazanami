package io.github.rsgarrido.sazanami.online.albumartworkworkflow

import android.graphics.BitmapFactory
import androidx.compose.ui.graphics.asImageBitmap
import io.github.rsgarrido.sazanami.data.visual.VisualAssetStore
import java.io.File

/**
 * Decodes a verified download, subsampled so its longer side stays below twice the requested
 * maximum, and turned the way the stored copy will be. It is never cropped or stretched.
 */
internal object AndroidOnlineAlbumArtworkImageDecoder : OnlineAlbumArtworkImageDecoder {
    override fun decode(file: File, maxDimension: Int): OnlineAlbumArtworkImage? {
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeFile(file.path, bounds)
        if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return null
        var sample = 1
        while (maxOf(bounds.outWidth, bounds.outHeight) / (sample * 2) >= maxDimension) sample *= 2
        val decoded = BitmapFactory.decodeFile(file.path, BitmapFactory.Options().apply { inSampleSize = sample }) ?: return null
        val bitmap = VisualAssetStore.applyOrientation(decoded, VisualAssetStore.readExifOrientation(file))
        return OnlineAlbumArtworkImage(bitmap.asImageBitmap(), bitmap.width, bitmap.height)
    }
}
