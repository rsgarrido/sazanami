package io.github.rsgarrido.sazanami.localonly

import android.content.Context
import android.graphics.Bitmap
import android.graphics.drawable.Drawable
import android.net.Uri
import coil.ImageLoader
import coil.intercept.Interceptor
import coil.request.ImageResult
import coil.request.NullRequestData
import okhttp3.Call
import okhttp3.HttpUrl
import okhttp3.Request
import java.io.File
import java.nio.ByteBuffer

/**
 * Sazanami's app-wide Coil [ImageLoader]: identical to Coil's default loader (memory cache, disk
 * cache, decoders, transformations), except that it can only load local images.
 *
 * - [LocalOnlyImageInterceptor] runs before Coil's engine, so a remote model is rejected before
 *   mapping, cache lookup or any fetcher is chosen.
 * - [RejectingCallFactory] replaces the OkHttp client Coil would otherwise create lazily, so the
 *   built-in HTTP fetcher cannot open a connection even if a remote URI got past the interceptor.
 *
 * Future online artwork previews are downloaded by the authorized online transport and rendered
 * from local files, so they do not need this loader to reach the network.
 */
fun newLocalOnlyImageLoader(context: Context): ImageLoader =
    ImageLoader.Builder(context.applicationContext)
        .components { add(LocalOnlyImageInterceptor) }
        .callFactory(RejectingCallFactory)
        .build()

/** Classifies Coil request models; covers every representation Coil 2 can map to a URI. */
object LocalImageModelPolicy {

    fun rejectionFor(data: Any?): RemoteResourceRejectedException? = when (data) {
        // Coil reports missing data itself.
        null, NullRequestData -> null
        // Coil maps strings with Uri.parse, so classify them exactly the same way.
        is String -> schemeRejection(Uri.parse(data).scheme)
        is Uri -> schemeRejection(data.scheme)
        is HttpUrl -> RemoteResourceRejectedException(data.scheme)
        is java.net.URL -> schemeRejection(data.protocol)
        is java.net.URI -> schemeRejection(data.scheme)
        // Local, already-in-memory or resource models: no URI and no network fetcher.
        is File, is Int, is Drawable, is Bitmap, is ByteBuffer, is ByteArray -> null
        // No custom fetchers are registered, so any other model could not load anyway.
        else -> RemoteResourceRejectedException(null, "Unsupported image model")
    }

    private fun schemeRejection(scheme: String?): RemoteResourceRejectedException? =
        if (LocalResourcePolicy.isLocalScheme(scheme)) null else RemoteResourceRejectedException(scheme)
}

/**
 * Throwing here lets Coil produce its normal [coil.request.ErrorResult] (error drawable, listeners
 * and target callbacks), so every existing artwork fallback keeps working.
 */
internal object LocalOnlyImageInterceptor : Interceptor {
    override suspend fun intercept(chain: Interceptor.Chain): ImageResult {
        LocalImageModelPolicy.rejectionFor(chain.request.data)?.let { throw it }
        return chain.proceed(chain.request)
    }
}

/** Backstop for Coil's HTTP fetcher: no call is ever created, so no connection is attempted. */
internal object RejectingCallFactory : Call.Factory {
    override fun newCall(request: Request): Call =
        throw RemoteResourceRejectedException(request.url.scheme)
}
