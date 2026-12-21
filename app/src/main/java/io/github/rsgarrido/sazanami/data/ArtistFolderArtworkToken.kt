package io.github.rsgarrido.sazanami.data

import android.content.Context
import android.net.Uri
import android.provider.DocumentsContract

/**
 * A cheap identity of the folder artwork the library shows for an artist, compared when a
 * replacement is confirmed and again immediately before the replacing picture is committed.
 *
 * It combines what the last folder artwork scan recorded (the file's address and its content
 * hash) with the file's current size and modification time, read from its document provider
 * without opening the file. So it changes when the artwork is removed, replaced or edited
 * since the scan, when the artist's music folder access ends, or when the file can no longer be
 * described, and nothing is hashed at confirmation or commit time.
 *
 * Limitations: a change that keeps the same size and modification time (some providers report
 * neither precisely, or not at all) is only seen once a rescan changes the recorded hash; artwork
 * added after the last scan is not known until the next scan (it is not shown either, so the
 * confirmation still matches what the user saw); and a provider that briefly fails to describe
 * the file makes the check refuse the assignment, which the user can simply retry.
 */
internal object ArtistFolderArtworkToken {
    /** The file's current size and modification time, where its provider reports them. */
    data class Metadata(val sizeBytes: Long?, val lastModified: Long?)

    /** The token of the artwork at [location], scanned with content hash [revision]; [metadata] is null when unreadable. */
    fun of(location: String, revision: String, metadata: Metadata?): String {
        val current = metadata?.let { "${it.sizeBytes ?: UNKNOWN}:${it.lastModified ?: UNKNOWN}" } ?: UNREADABLE
        return "$location|$revision|$current"
    }

    /** Null when the library shows no folder artwork for the artist. Quick, but not for the main thread. */
    fun read(context: Context, artwork: LocalArtistArtwork?): String? {
        artwork ?: return null
        return of(artwork.uri.toString(), artwork.revision, metadata(context, artwork.uri))
    }

    private fun metadata(context: Context, uri: Uri): Metadata? = runCatching {
        context.contentResolver.query(
            uri,
            arrayOf(DocumentsContract.Document.COLUMN_SIZE, DocumentsContract.Document.COLUMN_LAST_MODIFIED),
            null,
            null,
            null
        )?.use { cursor ->
            if (!cursor.moveToFirst()) return@use null
            Metadata(
                sizeBytes = if (cursor.isNull(0)) null else cursor.getLong(0),
                lastModified = if (cursor.isNull(1)) null else cursor.getLong(1)
            )
        }
    }.getOrNull()

    private const val UNKNOWN = "?"
    private const val UNREADABLE = "unreadable"
}
