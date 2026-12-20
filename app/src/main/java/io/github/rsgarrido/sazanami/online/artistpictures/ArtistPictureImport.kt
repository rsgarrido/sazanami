package io.github.rsgarrido.sazanami.online.artistpictures

import android.content.Context
import io.github.rsgarrido.sazanami.data.visual.ImportedVisualAsset
import io.github.rsgarrido.sazanami.data.visual.VisualAssetOwnerType
import io.github.rsgarrido.sazanami.data.visual.VisualAssetStore
import io.github.rsgarrido.sazanami.data.visual.VisualAssetVariant
import io.github.rsgarrido.sazanami.online.OnlineFeature
import io.github.rsgarrido.sazanami.online.OnlineOperationScope
import java.io.File
import java.io.IOException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext

/** Where imported artist pictures are stored: the app's own visual asset store. */
internal interface ArtistPictureAssetStore {
    /** Copies [source] into new app-owned variants; [source] itself is only read. */
    fun importFile(ownerKey: String, source: File): ImportedVisualAsset

    fun delete(ownerKey: String, reference: String)
}

/** The artist picture namespace of [VisualAssetStore]. */
internal class VisualAssetArtistPictureStore(private val store: VisualAssetStore) : ArtistPictureAssetStore {
    /** The app's own store, where manual artist pictures are kept too. */
    constructor(context: Context) : this(VisualAssetStore(context))

    override fun importFile(ownerKey: String, source: File): ImportedVisualAsset =
        store.importFile(VisualAssetOwnerType.ARTIST_IMAGE, ownerKey, source)

    override fun delete(ownerKey: String, reference: String) =
        store.delete(VisualAssetOwnerType.ARTIST_IMAGE, ownerKey, reference)
}

/**
 * An online picture stored as app-owned visual asset variants, with its complete provenance.
 * It is not assigned to any artist: the caller decides, and must delete the asset if it is not
 * kept (for example when the operation's result is discarded).
 */
class ImportedArtistPicture internal constructor(
    val asset: ImportedVisualAsset,
    val provenance: ArtistPictureProvenance
) {
    override fun toString(): String = "ImportedArtistPicture(${asset.reference}, $provenance)"
}

/**
 * Imports a verified download into the visual asset store, inside the operation that downloaded
 * it. The staged file is always released afterwards; the store copies it and never touches any
 * user-owned file. If authorization ends or the operation is cancelled while importing, the new
 * asset is deleted again, so nothing outlives the decision that allowed it.
 */
internal object ArtistPictureImporter {
    suspend fun import(
        operation: OnlineOperationScope,
        download: ArtistPictureDownload,
        ownerKey: String,
        store: ArtistPictureAssetStore,
        ioDispatcher: CoroutineDispatcher = Dispatchers.IO
    ): ImportedArtistPicture {
        require(operation.feature == OnlineFeature.ARTIST_PICTURES) { "Not an artist pictures operation" }
        try {
            operation.ensureAuthorized()
            if (!download.isAvailable) throw IOException("The downloaded picture is no longer available.")
            // The import itself is not cancellable. Its result is recorded inside the block:
            // withContext discards a returned value when the caller was cancelled meanwhile, and a
            // finished import must always be seen here so it can be undone below.
            var imported: ImportedVisualAsset? = null
            try {
                withContext(NonCancellable + ioDispatcher) {
                    imported = store.importFile(ownerKey, download.staged.file)
                }
                currentCoroutineContext().ensureActive()
                operation.ensureAuthorized()
            } catch (failure: Throwable) {
                imported?.let { asset ->
                    withContext(NonCancellable + ioDispatcher) {
                        runCatching { store.delete(ownerKey, asset.reference) }
                    }
                }
                throw failure
            }
            val asset = checkNotNull(imported)
            return ImportedArtistPicture(asset, download.provenance.transformed(appTransformations(download.image)))
        } finally {
            download.release()
        }
    }

    /** The store keeps WebP variants bounded by [VisualAssetVariant.maximumDimensionPx]. */
    internal fun appTransformations(image: ArtistPictureImageFacts): List<ArtistPictureTransformation> = buildList {
        val largest = maxOf(image.width, image.height)
        if (VisualAssetVariant.entries.any { largest > it.maximumDimensionPx }) add(ArtistPictureTransformation.SCALED_BY_APP)
        add(ArtistPictureTransformation.REENCODED_BY_APP)
    }
}
