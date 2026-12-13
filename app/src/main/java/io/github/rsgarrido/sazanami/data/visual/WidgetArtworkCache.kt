package io.github.rsgarrido.sazanami.data.visual

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.media.ExifInterface
import android.net.Uri
import android.os.SystemClock
import io.github.rsgarrido.sazanami.R
import java.io.File
import java.io.IOException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

internal enum class WidgetArtworkTier(val maximumDimensionPx: Int) {
    EXPANDED(512),
    ARTWORK(960)
}

/** Bounded, read-only launcher derivatives shared by all instances of a widget family. */
internal object WidgetArtworkCache {
    private const val NAMESPACE = "widget-artwork"
    private const val MAX_ENTRIES = 32
    private const val DISK_LIMIT = 32L * 1024 * 1024
    private const val MAX_ORIGINAL_BYTES = 2L * 1024 * 1024
    private const val RETRY_MILLIS = 30_000L
    private val digestPattern = Regex("[0-9a-f]{64}\\.img")
    private val prepareMutex = Mutex()
    private val placeholderLock = Any()
    private val failed = LinkedHashMap<String, Long>()
    private val completed = LinkedHashMap<ArtworkRequest, ArtworkResult>()
    private var cleanedTemporaryFiles = false

    suspend fun prepare(context: Context, normalized: Uri, tier: WidgetArtworkTier): Uri? {
        val requestedAt = SystemClock.elapsedRealtimeNanos()
        return withContext(Dispatchers.IO) {
            prepareMutex.withLock {
                val request = ArtworkRequest(context.cacheDir, normalized, tier)
                val previous = completed[request]
                if (previous != null && previous.completedAt >= requestedAt &&
                    (previous.uri == null || providerFile(context, previous.uri) != null)
                ) {
                    return@withLock previous.uri
                }
                val prepared = prepareSource(context, normalized, tier)
                completed[request] = ArtworkResult(SystemClock.elapsedRealtimeNanos(), prepared)
                if (completed.size > MAX_ENTRIES) completed.remove(completed.keys.first())
                prepared
            }
        }
    }

    private suspend fun prepareSource(context: Context, normalized: Uri, tier: WidgetArtworkTier): Uri? {
        val sources = sources(context, normalized)
        if (sources.isEmpty()) return null
        val directory = directory(context)
        if (!directory.isDirectory && !directory.mkdirs()) return null
        if (!cleanedTemporaryFiles) {
            directory.listFiles { file -> file.name.endsWith(".tmp") }?.forEach(File::delete)
            cleanedTemporaryFiles = true
        }
        for ((source, revision) in sources) {
            val revisionKey = AndroidAutoArtworkCache.cacheKey("v1:${tier.maximumDimensionPx}:$revision")
            val file = File(directory, "$revisionKey.img")
            if (!file.isFile || file.length() == 0L) {
                if ((failed[revisionKey] ?: 0L) > SystemClock.elapsedRealtime()) continue
                if (!prepareFile(context, source, file, tier)) {
                    failed[revisionKey] = SystemClock.elapsedRealtime() + RETRY_MILLIS
                    if (failed.size > MAX_ENTRIES) failed.remove(failed.keys.first())
                    continue
                }
                failed.remove(revisionKey)
                evict(directory, file)
            }
            currentCoroutineContext().ensureActive()
            file.setLastModified(System.currentTimeMillis())
            return Uri.Builder()
                .scheme("content")
                .authority("${context.packageName}.visualassets")
                .appendPath(NAMESPACE)
                .appendPath(file.name)
                .build()
        }
        return null
    }

    internal fun isProviderUri(packageName: String, uri: Uri): Boolean {
        val parts = uri.pathSegments
        return uri.scheme == "content" && uri.authority == "$packageName.visualassets" &&
            parts.size == 2 && parts[0] == NAMESPACE && digestPattern.matches(parts[1])
    }

    internal fun providerFile(context: Context, uri: Uri): File? =
        if (isProviderUri(context.packageName, uri)) {
            File(directory(context), uri.pathSegments[1]).takeIf { it.isFile }
        } else {
            null
        }

    /** An old RemoteViews may request its image again after the cache has been trimmed. */
    internal fun evictedArtworkPlaceholder(context: Context): File? = synchronized(placeholderLock) {
        val directory = directory(context)
        if (!directory.isDirectory && !directory.mkdirs()) return@synchronized null
        val file = File(directory, "placeholder.png")
        if (file.isFile && file.length() > 0L) return@synchronized file
        val drawable = context.getDrawable(R.drawable.ic_widget_artwork_placeholder) ?: return@synchronized null
        val bitmap = Bitmap.createBitmap(48, 48, Bitmap.Config.ARGB_8888)
        try {
            drawable.setBounds(0, 0, bitmap.width, bitmap.height)
            drawable.draw(Canvas(bitmap))
            if (file.outputStream().use { bitmap.compress(Bitmap.CompressFormat.PNG, 100, it) }) {
                file
            } else {
                file.delete()
                null
            }
        } catch (_: IOException) {
            file.delete()
            null
        } finally {
            bitmap.recycle()
        }
    }

    private fun directory(context: Context) = File(context.cacheDir, "widget_artwork")

    private fun sources(context: Context, uri: Uri): List<Pair<Uri, String>> {
        if (uri.scheme != "content") return emptyList()
        val packageName = context.packageName
        if (uri.authority == "$packageName.embeddedartwork") return listOf(uri to uri.toString())
        if (uri.authority != "$packageName.visualassets") return emptyList()
        if (AndroidAutoArtworkCache.isProviderUri(packageName, uri)) {
            return listOfNotNull(AndroidAutoArtworkCache.widgetSource(context, uri))
        }
        val parts = uri.pathSegments
        if (parts.size != 4 || VisualAssetOwnerType.entries.none { it.cacheNamespace == parts[0] }) {
            return emptyList()
        }
        if (parts[3] != VisualAssetVariant.THUMBNAIL.name.lowercase()) return listOf(uri to uri.toString())
        val display = uri.buildUpon().path(null).apply {
            parts.take(3).forEach { appendPath(it) }
            appendPath(VisualAssetVariant.DISPLAY.name.lowercase())
        }.build()
        return listOf(display to display.toString(), uri to uri.toString())
    }

    private suspend fun prepareFile(
        context: Context,
        source: Uri,
        target: File,
        tier: WidgetArtworkTier
    ): Boolean {
        val directory = checkNotNull(target.parentFile)
        val input = try {
            File.createTempFile("widget-source-", ".tmp", directory)
        } catch (_: IOException) {
            return false
        }
        var output: File? = null
        return try {
            val coroutine = currentCoroutineContext()
            AndroidAutoArtworkCache.copySource(context, source, input) { coroutine.ensureActive() }
            coroutine.ensureActive()
            val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            BitmapFactory.decodeFile(input.absolutePath, bounds)
            val maximum = tier.maximumDimensionPx
            val orientation = VisualAssetStore.readExifOrientation(input)
            val keepOriginal = maxOf(bounds.outWidth, bounds.outHeight) <= maximum &&
                orientation <= ExifInterface.ORIENTATION_NORMAL &&
                input.length() <= MAX_ORIGINAL_BYTES &&
                bounds.outMimeType in setOf("image/jpeg", "image/png", "image/webp")
            val bitmap = AndroidAutoArtworkCache.decodeBounded(input, maximum)
            try {
                val ready = if (keepOriginal) input else {
                    File.createTempFile("widget-image-", ".tmp", directory).also {
                        output = it
                        val oriented = VisualAssetStore.applyOrientation(bitmap, orientation)
                        try {
                            AndroidAutoArtworkCache.writeWebp(oriented, it, quality = 92)
                        } finally {
                            if (oriented !== bitmap) oriented.recycle()
                        }
                    }
                }
                coroutine.ensureActive()
                ready.renameTo(target)
            } finally {
                bitmap.recycle()
            }
        } catch (_: IOException) {
            false
        } catch (_: SecurityException) {
            false
        } catch (_: IllegalArgumentException) {
            false
        } finally {
            input.delete()
            output?.delete()
        }
    }

    private fun evict(directory: File, newest: File) {
        val files = directory.listFiles { file -> digestPattern.matches(file.name) } ?: return
        var bytes = 0L
        for ((index, file) in files.sortedByDescending {
            if (it == newest) Long.MAX_VALUE else it.lastModified()
        }.withIndex()) {
            bytes += file.length()
            if (index >= MAX_ENTRIES || bytes > DISK_LIMIT) file.delete()
        }
    }

    private data class ArtworkRequest(val directory: File, val source: Uri, val tier: WidgetArtworkTier)
    private data class ArtworkResult(val completedAt: Long, val uri: Uri?)
}
