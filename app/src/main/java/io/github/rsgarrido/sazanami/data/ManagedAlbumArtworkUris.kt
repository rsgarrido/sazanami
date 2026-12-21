package io.github.rsgarrido.sazanami.data

import android.content.Context
import android.graphics.BitmapFactory
import android.net.Uri
import io.github.rsgarrido.sazanami.data.visual.VisualAssetProvider
import io.github.rsgarrido.sazanami.data.visual.VisualAssetStore
import io.github.rsgarrido.sazanami.data.visual.VisualAssetVariant
import java.io.File
import java.util.concurrent.ConcurrentHashMap

/**
 * The display URI of an app-managed album artwork asset, served by [VisualAssetProvider] (which
 * widgets, notifications and Android Auto can already read). The URI names the asset reference,
 * so every replacement has a new URI and every URI-keyed cache (Coil, widget, Android Auto,
 * palettes, playlist collages) treats it as a new image; removal leaves no URI to show.
 *
 * Returns null for an asset that is missing or cannot be decoded, so callers fall back to the
 * file-derived artwork instead of showing a broken image. Call off the main thread: it checks
 * the file (and, once per asset reference, decodes its bounds only).
 */
class ManagedAlbumArtworkUris(context: Context) {
    private val appContext = context.applicationContext ?: context
    private val store = VisualAssetStore(appContext)
    private val decodable = ConcurrentHashMap<String, Boolean>()

    fun uriFor(
        assignment: AlbumArtworkAssignment,
        variant: VisualAssetVariant = VisualAssetVariant.DISPLAY
    ): Uri? {
        val identity = assignment.visualAssetIdentity()
        val cacheKey = identity.cacheKey(variant)
        val file = store.file(identity.ownerType, identity.ownerKey, identity.revision, variant)
        if (file == null) {
            decodable.remove(cacheKey)
            return null
        }
        if (!decodable.getOrPut(cacheKey) { hasDecodableBounds(file) }) return null
        return VisualAssetProvider.uriFor(appContext.packageName, identity, variant)
    }

    private fun hasDecodableBounds(file: File): Boolean = runCatching {
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeFile(file.absolutePath, bounds)
        bounds.outWidth > 0 && bounds.outHeight > 0
    }.getOrDefault(false)
}
