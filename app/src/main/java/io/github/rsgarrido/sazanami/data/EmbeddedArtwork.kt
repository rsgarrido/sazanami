package io.github.rsgarrido.sazanami.data

import android.content.Context
import android.media.MediaMetadataRetriever
import android.net.Uri
import org.jaudiotagger.audio.AudioFileIO
import java.io.File
import java.security.MessageDigest

/**
 * Version 3: embedded front covers are selected by picture type, so a typed back cover is never
 * the front cover. Songs enriched by an earlier version are resolved again once, which also
 * revalidates their cached embedded artwork (see [EmbeddedArtworkFileCache]).
 */
internal const val CURRENT_ARTWORK_ENRICHMENT_VERSION = 3

internal data class EmbeddedArtworkSource(
    val uri: Uri,
    val displayName: String,
    val dateModifiedEpochSeconds: Long,
    val fileSizeBytes: Long
) {
    val cacheKey: String
        get() = listOf(
            uri.toString(),
            dateModifiedEpochSeconds.toString(),
            fileSizeBytes.toString()
        ).joinToString("|").sha256()
}

internal data class EmbeddedArtworkReference(
    val source: EmbeddedArtworkSource,
    val artworkHash: String,
    val extension: String
) {
    val fileName: String get() = "${source.cacheKey}-$artworkHash.$extension"
}

internal object EmbeddedArtworkContract {
    private const val VERSION_PATH = "v2"
    private const val SOURCE_QUERY = "source"
    private const val DISPLAY_NAME_QUERY = "name"
    private const val MODIFIED_QUERY = "modified"
    private const val SIZE_QUERY = "size"
    private const val PROVIDER_SUFFIX = ".embeddedartwork"

    fun sourceFor(song: Song): EmbeddedArtworkSource? {
        val sourceUri = song.uri
        if (sourceUri.scheme != "content" || sourceUri.authority != "media") return null
        return EmbeddedArtworkSource(
            uri = sourceUri,
            displayName = song.displayName.ifBlank {
                song.filePath.substringAfterLast('/', song.filePath.substringAfterLast('\\'))
            },
            dateModifiedEpochSeconds = song.dateModifiedEpochSeconds,
            fileSizeBytes = song.fileSizeBytes
        )
    }

    fun buildUri(
        packageName: String,
        reference: EmbeddedArtworkReference
    ): Uri {
        return Uri.Builder()
            .scheme("content")
            .authority("$packageName$PROVIDER_SUFFIX")
            .appendPath(VERSION_PATH)
            .appendPath(reference.source.cacheKey)
            .appendPath("${reference.artworkHash}.${reference.extension}")
            .appendQueryParameter(SOURCE_QUERY, reference.source.uri.toString())
            .appendQueryParameter(DISPLAY_NAME_QUERY, reference.source.displayName)
            .appendQueryParameter(
                MODIFIED_QUERY,
                reference.source.dateModifiedEpochSeconds.toString()
            )
            .appendQueryParameter(SIZE_QUERY, reference.source.fileSizeBytes.toString())
            .build()
    }

    fun parse(uri: Uri, expectedAuthority: String? = null): EmbeddedArtworkReference? {
        return runCatching {
            val authority = uri.authority ?: return null
            if (uri.scheme != "content" || !authority.endsWith(PROVIDER_SUFFIX)) return null
            if (expectedAuthority != null && authority != expectedAuthority) return null

            val segments = uri.pathSegments
            if (segments.size != 3 || segments[0] != VERSION_PATH) return null
            val sourceUri = Uri.parse(uri.getQueryParameter(SOURCE_QUERY) ?: return null)
            if (sourceUri.scheme != "content" || sourceUri.authority != "media") return null
            val modified = uri.getQueryParameter(MODIFIED_QUERY)?.toLongOrNull() ?: return null
            val size = uri.getQueryParameter(SIZE_QUERY)?.toLongOrNull() ?: return null
            val artworkName = segments[2]
            val artworkHash = artworkName.substringBeforeLast('.', missingDelimiterValue = "")
            val extension = artworkName.substringAfterLast('.', missingDelimiterValue = "")
                .lowercase()
            if (!artworkHash.isSha256() || extension !in ARTWORK_EXTENSIONS) return null

            val source = EmbeddedArtworkSource(
                uri = sourceUri,
                displayName = uri.getQueryParameter(DISPLAY_NAME_QUERY).orEmpty(),
                dateModifiedEpochSeconds = modified,
                fileSizeBytes = size
            )
            if (segments[1] != source.cacheKey) return null
            EmbeddedArtworkReference(source, artworkHash, extension)
        }.getOrNull()
    }

    fun isCurrentReferenceFor(uri: Uri?, song: Song): Boolean {
        if (uri == null || !isEmbeddedArtworkUri(uri)) return true
        val reference = parse(uri) ?: return false
        val currentSource = sourceFor(song) ?: return false
        return reference.source.cacheKey == currentSource.cacheKey
    }

    fun isEmbeddedArtworkUri(uri: Uri?): Boolean {
        return uri?.scheme == "content" &&
                uri.authority?.endsWith(PROVIDER_SUFFIX) == true
    }
}

/** One extracted embedded image and the file extension it is cached with. */
internal class ExtractedArtwork(val bytes: ByteArray, val extension: String)

/**
 * The embedded front cover of one file: the typed reader's front cover when it could read the
 * file's pictures, otherwise [untyped] (the platform's embedded picture, as before). When the
 * typed reader saw pictures and none of them may be the front cover (e.g. only a typed back
 * cover), there is no front cover: an explicitly typed back cover never becomes the front.
 */
internal fun selectEmbeddedFrontArtwork(
    typed: TypedEmbeddedArtwork?,
    untyped: () -> ExtractedArtwork?
): ExtractedArtwork? {
    val front = typed?.front
    if (front != null) return ExtractedArtwork(front.bytes, embeddedArtworkExtension(front.bytes))
    if (typed != null && typed.pictureCount > 0) return null
    return untyped()
}

/**
 * Whether a file's embedded front cover is selected by picture type. MP4 records no picture
 * types, so MP4 keeps its existing (platform-first) extraction unchanged.
 */
internal fun usesTypedEmbeddedFrontSelection(displayName: String): Boolean =
    artworkSourceExtension(displayName).toAudioMetadataFormat() != AudioMetadataFormat.MP4

/** Whether a file can carry a reliably typed embedded back cover (see [selectEmbeddedArtwork]). */
internal fun supportsEmbeddedBackArtwork(displayName: String): Boolean =
    when (artworkSourceExtension(displayName).toAudioMetadataFormat()) {
        AudioMetadataFormat.MP3, AudioMetadataFormat.FLAC -> true
        else -> false
    }

internal fun artworkSourceExtension(displayName: String): String =
    displayName.substringAfterLast('.', missingDelimiterValue = "").lowercase()

/**
 * The on-disk cache of embedded artwork extracted from music files, one entry per file revision
 * ([EmbeddedArtworkSource.cacheKey]). Front covers keep their established layout and URIs.
 *
 * Entries written before front covers were selected by picture type may hold a back cover. Such
 * an entry carries no typed-selection mark, so the next resolution re-reads the file once:
 * the entry is kept (and marked) when its image is still the front cover, and replaced (or
 * removed) otherwise, so a back cover is never served as a front cover again.
 *
 * Typed back covers live in their own directory: whenever a file's pictures are read with their
 * types, its back cover (or a "no back cover" mark) is kept as well, so a later back-cover
 * request needs no second read.
 */
internal class EmbeddedArtworkFileCache(
    val frontDirectory: File,
    private val backDirectory: File
) {
    fun frontFile(reference: EmbeddedArtworkReference): File = File(frontDirectory, reference.fileName)

    /** The source's front cover, extracting it (or revalidating an old entry) when needed. */
    fun resolveFront(
        source: EmbeddedArtworkSource,
        readTyped: () -> TypedEmbeddedArtwork?,
        readUntyped: () -> ExtractedArtwork?
    ): EmbeddedArtworkReference? = synchronized(LOCK) {
        ensureDirectories()
        resolveFrontLocked(source, readTyped, readUntyped)
    }

    /**
     * The cached file for a front-cover URI, as the provider serves it: only the image that
     * [reference] names, and only while it is still the file's front cover.
     */
    fun resolveReference(
        reference: EmbeddedArtworkReference,
        readTyped: () -> TypedEmbeddedArtwork?,
        readUntyped: () -> ExtractedArtwork?
    ): File? = synchronized(LOCK) {
        ensureDirectories()
        val source = reference.source
        val expected = frontFile(reference)
        val typedSelection = usesTypedEmbeddedFrontSelection(source.displayName)
        if (expected.isFile && (!typedSelection || typedMark(source).isFile)) return@synchronized expected
        if (!expected.isFile && noArtworkMarker(source).isFile) return@synchronized null
        val current = resolveFrontLocked(source, readTyped, readUntyped) ?: return@synchronized null
        if (current.artworkHash != reference.artworkHash) return@synchronized null
        frontFile(current).takeIf(File::isFile)
    }

    /** The source's typed embedded back cover, or null; never a front or untyped picture. */
    fun resolveBack(
        source: EmbeddedArtworkSource,
        readTyped: () -> TypedEmbeddedArtwork?
    ): File? {
        if (!supportsEmbeddedBackArtwork(source.displayName)) return null
        return synchronized(LOCK) {
            ensureDirectories()
            cachedBack(source)?.let { return@synchronized it }
            if (noBackMarker(source).isFile) return@synchronized null
            // An unreadable file is not marked: a later request may read it.
            val typed = readTyped() ?: return@synchronized null
            storeBack(source, typed)
            cachedBack(source)
        }
    }

    fun isMaterialized(reference: EmbeddedArtworkReference): Boolean = frontFile(reference).isFile

    fun invalidate(source: EmbeddedArtworkSource) {
        synchronized(LOCK) {
            ensureDirectories()
            listOf(frontDirectory, backDirectory).forEach { directory ->
                directory.listFiles()
                    ?.filter { it.name.startsWith(source.cacheKey) }
                    ?.forEach { it.delete() }
            }
        }
    }

    private fun resolveFrontLocked(
        source: EmbeddedArtworkSource,
        readTyped: () -> TypedEmbeddedArtwork?,
        readUntyped: () -> ExtractedArtwork?
    ): EmbeddedArtworkReference? {
        val typedSelection = usesTypedEmbeddedFrontSelection(source.displayName)
        val cached = findCachedFront(source)
        if (cached != null) {
            return if (!typedSelection || typedMark(source).isFile) cached else revalidate(source, cached, readTyped)
        }
        // Written when no picture was found at all; typed selection never finds more.
        if (noArtworkMarker(source).isFile) return null
        if (!typedSelection) return storeFront(source, readUntyped(), typedChecked = false)
        val typed = readTyped()
        storeBack(source, typed)
        return storeFront(source, selectEmbeddedFrontArtwork(typed, readUntyped), typedChecked = true)
    }

    private fun revalidate(
        source: EmbeddedArtworkSource,
        cached: EmbeddedArtworkReference,
        readTyped: () -> TypedEmbeddedArtwork?
    ): EmbeddedArtworkReference? {
        val typed = readTyped()
        storeBack(source, typed)
        if (typed == null || typed.pictureCount == 0) {
            // Nothing is known that the existing entry contradicts.
            markTyped(source)
            return cached
        }
        val front = typed.front
        if (front == null) {
            // The cached picture was a back cover (or otherwise never a front cover).
            deleteFront(source)
            return storeFront(source, null, typedChecked = true)
        }
        if (front.sha256 == cached.artworkHash) {
            markTyped(source)
            return cached
        }
        deleteFront(source)
        return storeFront(source, ExtractedArtwork(front.bytes, embeddedArtworkExtension(front.bytes)), typedChecked = true)
    }

    private fun storeFront(
        source: EmbeddedArtworkSource,
        extracted: ExtractedArtwork?,
        typedChecked: Boolean
    ): EmbeddedArtworkReference? {
        if (extracted == null) {
            writeMarker(noArtworkMarker(source), "no_embedded_artwork")
            return null
        }
        val reference = EmbeddedArtworkReference(
            source = source,
            artworkHash = extracted.bytes.sha256(),
            extension = extracted.extension
        )
        writeArtworkFile(frontDirectory, frontFile(reference), extracted.bytes)
        if (!frontFile(reference).isFile) return null
        if (typedChecked) markTyped(source)
        return reference
    }

    private fun storeBack(source: EmbeddedArtworkSource, typed: TypedEmbeddedArtwork?) {
        if (typed == null || !supportsEmbeddedBackArtwork(source.displayName)) return
        // One entry per file revision: the same revision always has the same back cover.
        val back = typed.back
        if (back == null) {
            writeMarker(noBackMarker(source), "no_embedded_back_artwork")
        } else {
            val name = "${source.cacheKey}-${back.sha256}.${embeddedArtworkExtension(back.bytes)}"
            writeArtworkFile(backDirectory, File(backDirectory, name), back.bytes)
        }
    }

    private fun findCachedFront(source: EmbeddedArtworkSource): EmbeddedArtworkReference? {
        val prefix = "${source.cacheKey}-"
        val file = frontDirectory.listFiles()?.filter { candidate ->
            candidate.isFile && candidate.name.startsWith(prefix) &&
                    candidate.extension.lowercase() in ARTWORK_EXTENSIONS
        }?.minByOrNull(File::getName) ?: return null
        val artworkHash = file.name.removePrefix(prefix).substringBeforeLast('.')
        if (!artworkHash.isSha256()) return null
        return EmbeddedArtworkReference(source, artworkHash, file.extension.lowercase())
    }

    private fun cachedBack(source: EmbeddedArtworkSource): File? {
        val prefix = "${source.cacheKey}-"
        return backDirectory.listFiles()?.filter { candidate ->
            candidate.isFile && candidate.name.startsWith(prefix) &&
                    candidate.extension.lowercase() in ARTWORK_EXTENSIONS
        }?.minByOrNull(File::getName)
    }

    private fun deleteFront(source: EmbeddedArtworkSource) {
        val prefix = "${source.cacheKey}-"
        frontDirectory.listFiles()
            ?.filter { it.name.startsWith(prefix) }
            ?.forEach { it.delete() }
    }

    private fun markTyped(source: EmbeddedArtworkSource) = writeMarker(typedMark(source), "typed_front_selection")

    private fun typedMark(source: EmbeddedArtworkSource) = File(frontDirectory, "${source.cacheKey}.typed_front")

    private fun noArtworkMarker(source: EmbeddedArtworkSource) = File(frontDirectory, "${source.cacheKey}.no_artwork")

    private fun noBackMarker(source: EmbeddedArtworkSource) = File(backDirectory, "${source.cacheKey}.no_back")

    private fun writeMarker(file: File, text: String) {
        runCatching { file.writeText(text) }
    }

    private fun writeArtworkFile(directory: File, file: File, bytes: ByteArray) {
        if (file.isFile) return
        val temporary = File(directory, "${file.name}.tmp")
        runCatching {
            temporary.writeBytes(bytes)
            if (!temporary.renameTo(file)) {
                file.writeBytes(bytes)
            }
        }
        temporary.delete()
    }

    private fun ensureDirectories() {
        if (!frontDirectory.exists()) frontDirectory.mkdirs()
        if (!backDirectory.exists()) backDirectory.mkdirs()
    }

    private companion object {
        val LOCK = Any()
    }
}

internal class EmbeddedArtworkResolver(private val context: Context) {
    private val cache = EmbeddedArtworkFileCache(
        frontDirectory = File(context.cacheDir, CACHE_DIRECTORY),
        backDirectory = File(context.cacheDir, BACK_CACHE_DIRECTORY)
    )
    private val typedReader = TypedEmbeddedArtworkReader()

    private val cacheDirectory: File
        get() = cache.frontDirectory

    /** The song's embedded front cover; an explicitly typed back cover is never returned. */
    fun resolve(song: Song): Uri? {
        val source = EmbeddedArtworkContract.sourceFor(song) ?: return null
        val reference = cache.resolveFront(
            source = source,
            readTyped = { readTyped(source, song.filePath) },
            readUntyped = { extractUntyped(source, song.filePath) }
        )
        return reference?.let { EmbeddedArtworkContract.buildUri(context.packageName, it) }
    }

    /**
     * The song's typed embedded back cover (MP3 and FLAC only), as an app-private file URI for
     * in-app viewers; null when there is none. Read on demand and cached per file revision.
     */
    fun resolveBack(song: Song): Uri? {
        val source = EmbeddedArtworkContract.sourceFor(song) ?: return null
        return cache.resolveBack(source) { readTyped(source, song.filePath) }?.let(Uri::fromFile)
    }

    fun isMaterialized(uri: Uri?): Boolean {
        if (!EmbeddedArtworkContract.isEmbeddedArtworkUri(uri)) return true
        val reference = uri?.let { EmbeddedArtworkContract.parse(it) } ?: return false
        return cache.isMaterialized(reference)
    }

    fun requiresReconstruction(song: Song): Boolean {
        val uri = song.albumArtUri
        if (!EmbeddedArtworkContract.isEmbeddedArtworkUri(uri)) return false
        val reference = uri?.let { EmbeddedArtworkContract.parse(it) } ?: return false
        return !cache.isMaterialized(reference)
    }

    fun invalidate(song: Song) {
        val source = EmbeddedArtworkContract.sourceFor(song) ?: return
        cache.invalidate(source)
    }

    fun resolveReference(reference: EmbeddedArtworkReference): File? = cache.resolveReference(
        reference = reference,
        readTyped = { readTyped(reference.source, legacyFilePath = null) },
        readUntyped = { extractUntyped(reference.source, legacyFilePath = null) }
    )

    /** The file's pictures with their types, or null when its tag cannot be read. */
    private fun readTyped(source: EmbeddedArtworkSource, legacyFilePath: String?): TypedEmbeddedArtwork? {
        val extension = artworkSourceExtension(source.displayName)
        runCatching {
            context.contentResolver.openFileDescriptor(source.uri, "r")?.use { descriptor ->
                typedReader.read(File("/proc/self/fd/${descriptor.fd}"), extension)
            }
        }.getOrNull()?.let { return it }

        val safeExtension = extension.takeIf { it.matches(SAFE_EXTENSION) } ?: "audio"
        val temporaryFile = runCatching {
            File.createTempFile("embedded_source_", ".$safeExtension", cacheDirectory)
        }.getOrNull()
        if (temporaryFile != null) {
            try {
                val copied = context.contentResolver.openInputStream(source.uri)?.use { input ->
                    temporaryFile.outputStream().use { output -> input.copyTo(output) }
                    true
                } == true
                if (copied) typedReader.read(temporaryFile, extension)?.let { return it }
            } catch (_: Exception) {
                Unit
            } catch (_: LinkageError) {
                Unit
            } finally {
                temporaryFile.delete()
            }
        }

        val legacyFile = legacyFilePath?.let(::File)?.takeIf { it.isFile } ?: return null
        return typedReader.read(legacyFile, extension.ifBlank { legacyFile.extension })
    }

    /** The established untyped extraction: the platform's embedded picture, then the first tag artwork. */
    private fun extractUntyped(
        source: EmbeddedArtworkSource,
        legacyFilePath: String?
    ): ExtractedArtwork? {
        readThroughContentResolver(source)?.let { return it }
        val legacyFile = legacyFilePath?.let(::File)
            ?.takeIf { it.isFile }
            ?: return null
        return readArtwork(legacyFile, legacyFile.extension)
    }

    private fun readThroughContentResolver(source: EmbeddedArtworkSource): ExtractedArtwork? {
        val extension = artworkSourceExtension(source.displayName)

        when (val frameworkResult = readThroughFrameworkMetadata(source)) {
            is FrameworkArtworkResult.Read -> return frameworkResult.artwork
            FrameworkArtworkResult.Failed -> Unit
        }

        runCatching {
            context.contentResolver.openFileDescriptor(source.uri, "r")?.use { descriptor ->
                readArtwork(
                    file = File("/proc/self/fd/${descriptor.fd}"),
                    extension = extension
                )
            }
        }.getOrNull()?.let { return it }

        val safeExtension = extension.takeIf { it.matches(SAFE_EXTENSION) } ?: "audio"
        val temporaryFile = runCatching {
            if (!cacheDirectory.exists()) cacheDirectory.mkdirs()
            File.createTempFile("embedded_source_", ".$safeExtension", cacheDirectory)
        }.getOrNull() ?: return null
        return try {
            val copied = context.contentResolver.openInputStream(source.uri)?.use { input ->
                temporaryFile.outputStream().use { output -> input.copyTo(output) }
                true
            } == true
            if (copied) readArtwork(temporaryFile, extension) else null
        } catch (_: Exception) {
            null
        } catch (_: LinkageError) {
            null
        } finally {
            temporaryFile.delete()
        }
    }

    private fun readThroughFrameworkMetadata(
        source: EmbeddedArtworkSource
    ): FrameworkArtworkResult = runCatching {
        val retriever = MediaMetadataRetriever()
        try {
            retriever.setDataSource(context, source.uri)
            val artwork = retriever.embeddedPicture
                ?.takeIf { bytes -> bytes.isNotEmpty() }
                ?.let { bytes ->
                    ExtractedArtwork(
                        bytes = bytes,
                        extension = embeddedArtworkExtension(bytes)
                    )
                }
            FrameworkArtworkResult.Read(artwork)
        } finally {
            retriever.release()
        }
    }.getOrElse { FrameworkArtworkResult.Failed }

    private fun readArtwork(file: File, extension: String): ExtractedArtwork? {
        return try {
            val audioFile = if (extension.isNotBlank()) {
                AudioFileIO.readAs(file, extension)
            } else {
                AudioFileIO.readMagic(file)
            }
            val artwork = MetadataTagIO.tagOf(audioFile)?.firstArtwork ?: return null
            val bytes = artwork.binaryData?.takeIf { it.isNotEmpty() } ?: return null
            ExtractedArtwork(bytes, artworkExtension(artwork.mimeType))
        } catch (_: Exception) {
            null
        } catch (_: LinkageError) {
            null
        }
    }

    private sealed interface FrameworkArtworkResult {
        data class Read(val artwork: ExtractedArtwork?) : FrameworkArtworkResult
        data object Failed : FrameworkArtworkResult
    }

    private companion object {
        const val CACHE_DIRECTORY = "embedded_album_art"
        const val BACK_CACHE_DIRECTORY = "embedded_album_back_art"
        val SAFE_EXTENSION = Regex("[a-z0-9]{1,8}")
    }
}

private val ARTWORK_EXTENSIONS = setOf("jpg", "png", "webp")

private fun artworkExtension(mimeType: String?): String = when (mimeType?.lowercase()) {
    "image/png" -> "png"
    "image/webp" -> "webp"
    else -> "jpg"
}

internal fun embeddedArtworkExtension(bytes: ByteArray): String = when {
    bytes.size >= 8 &&
            bytes[0].toInt() and 0xff == 0x89 &&
            bytes[1] == 0x50.toByte() &&
            bytes[2] == 0x4e.toByte() &&
            bytes[3] == 0x47.toByte() -> "png"
    bytes.size >= 12 &&
            bytes.copyOfRange(0, 4).contentEquals("RIFF".toByteArray()) &&
            bytes.copyOfRange(8, 12).contentEquals("WEBP".toByteArray()) -> "webp"
    else -> "jpg"
}

private fun String.isSha256(): Boolean = length == 64 && all { it in "0123456789abcdef" }

private fun String.sha256(): String = toByteArray().sha256()

private fun ByteArray.sha256(): String {
    return MessageDigest.getInstance("SHA-256")
        .digest(this)
        .joinToString("") { byte -> "%02x".format(byte) }
}
