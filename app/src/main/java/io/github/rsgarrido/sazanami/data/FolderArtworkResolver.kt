package io.github.rsgarrido.sazanami.data

import android.content.Context
import android.net.Uri
import android.provider.DocumentsContract
import java.util.ArrayDeque
import java.util.Locale

internal data class LocalArtworkCandidate(
    val relativeDirectory: String,
    val uri: Uri,
    val sizeBytes: Long?,
    val modifiedMillis: Long?
)

internal data class FolderArtworkSnapshot(
    val covers: Map<String, Uri>,
    val artists: List<LocalArtworkCandidate>,
    val complete: Boolean = true,
    /**
     * Back cover files per relative directory, found by the same walk (see
     * [albumBackArtworkFilenamePriority]). Used only for back artwork, never as a front cover.
     */
    val backCovers: Map<String, Uri> = emptyMap()
) {
    companion object { val EMPTY = FolderArtworkSnapshot(emptyMap(), emptyList()) }
}

/** A single SAF walk supplies both existing album covers and local artist candidates. */
internal class FolderArtworkResolver(
    private val context: Context,
    private val treeUri: Uri?,
    private val suppliedSnapshot: FolderArtworkSnapshot? = null
) {
    private val snapshot: FolderArtworkSnapshot by lazy(LazyThreadSafetyMode.NONE) {
        suppliedSnapshot ?: scan(context, treeUri) ?: FolderArtworkSnapshot.EMPTY
    }

    fun resolve(song: Song): Uri? {
        if (treeUri == null || snapshot.covers.isEmpty()) return null
        return matchFolderArtwork(snapshot.covers, song)
    }

    /**
     * The back cover file in the song's folder, matched exactly as [resolve] matches the front
     * cover. Read-only: folder files are never modified or deleted.
     */
    fun resolveBack(song: Song): Uri? {
        if (treeUri == null || snapshot.backCovers.isEmpty()) return null
        return matchFolderArtwork(snapshot.backCovers, song)
    }

    companion object {
        /** Null means the traversal failed; callers must not publish a partial artist index. */
        fun scan(context: Context, treeUri: Uri?): FolderArtworkSnapshot? {
            treeUri ?: return FolderArtworkSnapshot.EMPTY
            val rootDocumentId = runCatching {
                DocumentsContract.getTreeDocumentId(treeUri)
            }.getOrNull() ?: return null
            val covers = linkedMapOf<String, Uri>()
            val artists = linkedMapOf<String, Pair<Int, LocalArtworkCandidate>>()
            val backCovers = linkedMapOf<String, FolderBackArtworkCandidate>()
            var complete = true
            val pending = ArrayDeque<Pair<String, String>>()
            pending.add(rootDocumentId to "")
            while (pending.isNotEmpty()) {
                val (documentId, directory) = pending.removeFirst()
                val childrenUri = DocumentsContract.buildChildDocumentsUriUsingTree(treeUri, documentId)
                val basicColumns = arrayOf(
                    DocumentsContract.Document.COLUMN_DOCUMENT_ID,
                    DocumentsContract.Document.COLUMN_DISPLAY_NAME,
                    DocumentsContract.Document.COLUMN_MIME_TYPE
                )
                val cursor = try {
                    context.contentResolver.query(
                        childrenUri,
                        basicColumns + arrayOf(
                            DocumentsContract.Document.COLUMN_SIZE,
                            DocumentsContract.Document.COLUMN_LAST_MODIFIED
                        ), null, null, null
                    ) ?: context.contentResolver.query(childrenUri, basicColumns, null, null, null)
                } catch (_: SecurityException) { return null }
                catch (_: Exception) {
                    try {
                        context.contentResolver.query(childrenUri, basicColumns, null, null, null)
                    } catch (_: Exception) { return null }
                }
                if (cursor == null) {
                    complete = false
                    continue
                }
                try {
                    cursor.use {
                        val idColumn = it.getColumnIndexOrThrow(DocumentsContract.Document.COLUMN_DOCUMENT_ID)
                        val nameColumn = it.getColumnIndexOrThrow(DocumentsContract.Document.COLUMN_DISPLAY_NAME)
                        val mimeColumn = it.getColumnIndexOrThrow(DocumentsContract.Document.COLUMN_MIME_TYPE)
                        val sizeColumn = it.getColumnIndex(DocumentsContract.Document.COLUMN_SIZE)
                        val modifiedColumn = it.getColumnIndex(DocumentsContract.Document.COLUMN_LAST_MODIFIED)
                        while (it.moveToNext()) {
                            val childId = it.getString(idColumn) ?: continue
                            val name = it.getString(nameColumn).orEmpty()
                            if (it.getString(mimeColumn) == DocumentsContract.Document.MIME_TYPE_DIR) {
                                pending.add(childId to listOf(directory, name).filter(String::isNotBlank).joinToString("/"))
                            } else {
                                val uri = DocumentsContract.buildDocumentUriUsingTree(treeUri, childId)
                                if (isLikelyAlbumCoverFile(name) && directory !in covers) {
                                    covers[directory] = uri
                                }
                                albumBackArtworkFilenamePriority(name)?.let { backPriority ->
                                    backCovers[directory] = preferFolderBackArtwork(
                                        backCovers[directory],
                                        FolderBackArtworkCandidate(backPriority, uri.toString(), uri)
                                    )
                                }
                                val priority = artistArtworkFilenamePriority(name)
                                if (priority != null) {
                                    val candidate = LocalArtworkCandidate(
                                        directory, uri,
                                        sizeColumn.takeIf { column -> column >= 0 && !it.isNull(column) }
                                            ?.let(it::getLong),
                                        modifiedColumn.takeIf { column -> column >= 0 && !it.isNull(column) }
                                            ?.let(it::getLong)
                                    )
                                    artists[directory] = preferArtistCandidate(
                                        artists[directory], priority to candidate
                                    )
                                }
                            }
                        }
                    }
                } catch (_: Exception) { return null }
            }
            return FolderArtworkSnapshot(
                covers, if (complete) artists.values.map { it.second } else emptyList(), complete,
                backCovers.mapValuesTo(linkedMapOf()) { (_, candidate) -> candidate.uri }
            )
        }
    }
}

internal fun artistArtworkFilenamePriority(fileName: String): Int? = when (fileName.lowercase()) {
    "artist.jpg" -> 0
    "artist.jpeg" -> 1
    "artist.png" -> 2
    else -> null
}

internal fun preferArtistCandidate(
    previous: Pair<Int, LocalArtworkCandidate>?,
    incoming: Pair<Int, LocalArtworkCandidate>
): Pair<Int, LocalArtworkCandidate> = when {
    previous == null || incoming.first < previous.first -> incoming
    incoming.first > previous.first -> previous
    incoming.second.uri.toString() < previous.second.uri.toString() -> incoming
    else -> previous
}

internal fun isLikelyAlbumCoverFile(fileName: String): Boolean = when (fileName.lowercase()) {
    "cover.jpg", "cover.jpeg", "cover.png",
    "folder.jpg", "folder.jpeg", "folder.png",
    "front.jpg", "front.jpeg", "front.png",
    "album.jpg", "album.jpeg", "album.png" -> true
    else -> false
}

/**
 * Matches a song to the artwork of its folder: the longest relative folder that is the song's
 * relative or folder path (or a suffix of it), else the tree root's artwork for a song at the
 * root. Shared by front and back covers so both are matched identically.
 */
private fun matchFolderArtwork(artwork: Map<String, Uri>, song: Song): Uri? {
    val relativePath = normalizePath(song.relativePath)
    val folderPath = normalizePath(song.folderPath)
    return artwork.entries
        .sortedByDescending { it.key.length }
        .firstOrNull { (relativeFolder, _) ->
            relativeFolder.isNotBlank() && (
                relativePath == relativeFolder ||
                    relativePath.endsWith("/$relativeFolder") ||
                    folderPath == relativeFolder ||
                    folderPath.endsWith("/$relativeFolder")
                )
        }
        ?.value
        ?: artwork[""]?.takeIf {
            relativePath.isBlank() || !relativePath.contains('/')
        }
}

/**
 * The precedence of a back cover file name, case-insensitively: lower wins. back.jpg, back.jpeg,
 * back.png, then rear.jpg, rear.jpeg, rear.png; anything else is not a back cover.
 */
internal fun albumBackArtworkFilenamePriority(fileName: String): Int? = when (fileName.lowercase(Locale.ROOT)) {
    "back.jpg" -> 0
    "back.jpeg" -> 1
    "back.png" -> 2
    "rear.jpg" -> 3
    "rear.jpeg" -> 4
    "rear.png" -> 5
    else -> null
}

internal data class FolderBackArtworkCandidate(
    val priority: Int,
    /** Breaks ties between names of equal priority (e.g. "Back.jpg" and "back.JPG"). */
    val orderKey: String,
    val uri: Uri
)

/** Deterministic whatever order the provider lists files in: priority, then [FolderBackArtworkCandidate.orderKey]. */
internal fun preferFolderBackArtwork(
    previous: FolderBackArtworkCandidate?,
    incoming: FolderBackArtworkCandidate
): FolderBackArtworkCandidate = when {
    previous == null || incoming.priority < previous.priority -> incoming
    incoming.priority > previous.priority -> previous
    incoming.orderKey < previous.orderKey -> incoming
    else -> previous
}

private fun normalizePath(path: String): String = path.replace('\\', '/').trim().trim('/')
