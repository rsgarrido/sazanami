package io.github.rsgarrido.sazanami.data

import android.net.Uri

/**
 * Where a resolved album side comes from. Each origin is its own source, never inferred from
 * the image: an app-managed asset is never reported (or stored) as embedded or folder artwork.
 */
enum class AlbumArtworkOrigin {
    /** Chosen in the app and kept as a visual asset (`album_artwork_assignments`). */
    APP_MANAGED,

    /** Embedded in a music file's tag, selected by its picture type. */
    EMBEDDED,

    /** An image file in the album's folder (e.g. `cover.jpg`, `back.jpg`). */
    FOLDER
}

/** One resolved side of an album's artwork. */
data class ResolvedAlbumArtwork(
    val side: AlbumArtworkSide,
    val uri: Uri,
    val origin: AlbumArtworkOrigin
)

/** Both sides of an album's artwork, each resolved on its own chain; null means none. */
data class ResolvedAlbumArtworkSides(
    val front: ResolvedAlbumArtwork?,
    val back: ResolvedAlbumArtwork?
)

/**
 * Which stored assignment applies to each library album, for one side, with the Session 3
 * identity rules ([AlbumArtworkDescriptorMatcher]). Read-only: nothing is rewritten or deleted.
 *
 * - An assignment whose owner key is a library album's applies to it, if the album is compatible
 *   with the one it recorded ([AlbumArtworkCompatibility]): a different album now occupying the
 *   same folders does not inherit it.
 * - Otherwise its descriptor is matched against the whole library; it applies only when it binds
 *   exactly one compatible album, and that album has no applicable assignment of its own for the
 *   side, and no other stored assignment binds the same album. Ambiguous, conflicting,
 *   incompatible and unmatched assignments stay dormant, as they are, with their assets.
 */
internal object AlbumArtworkBindings {
    fun bind(
        side: AlbumArtworkSide,
        assignments: Collection<AlbumArtworkAssignment>,
        library: Collection<AlbumArtworkIdentity>
    ): Map<String, AlbumArtworkAssignment> {
        val sideAssignments = assignments.filter { it.side == side }
        if (sideAssignments.isEmpty() || library.isEmpty()) return emptyMap()
        val libraryByKey = library.associateBy(AlbumArtworkIdentity::ownerKey)
        val bound = linkedMapOf<String, AlbumArtworkAssignment>()
        val rebound = linkedMapOf<String, MutableList<AlbumArtworkAssignment>>()
        sideAssignments.forEach { assignment ->
            val ownAlbum = libraryByKey[assignment.albumKey]
            if (ownAlbum != null) {
                // A different album now in its folders never inherits it: it stays dormant.
                if (AlbumArtworkCompatibility.appliesTo(assignment, ownAlbum)) bound[assignment.albumKey] = assignment
                return@forEach
            }
            val descriptor = assignment.descriptor ?: return@forEach
            val match = AlbumArtworkDescriptorMatcher.match(assignment.albumKey, descriptor, library)
            if (match is AlbumArtworkRebinding.Bound && AlbumArtworkCompatibility.appliesTo(assignment, match.identity)) {
                rebound.getOrPut(match.identity.ownerKey) { mutableListOf() } += assignment
            }
        }
        rebound.forEach { (ownerKey, candidates) ->
            if (ownerKey !in bound && candidates.size == 1) bound[ownerKey] = candidates.single()
        }
        return bound
    }
}

/**
 * The app-managed front artwork of each song in [songs] (the visible library, grouped exactly as
 * the library groups it), by membership key. Songs of albums without an applicable assignment, or
 * whose asset is missing or unreadable ([availableUri] returns null), are left out: they keep
 * their file-derived artwork. Cheap when there are no front assignments.
 */
internal fun managedFrontArtworkByMembership(
    songs: List<Song>,
    assignments: Collection<AlbumArtworkAssignment>,
    availableUri: (AlbumArtworkAssignment) -> Uri?
): Map<String, Uri> {
    if (songs.isEmpty() || assignments.none { it.side == AlbumArtworkSide.FRONT }) return emptyMap()
    val albums = resolveLibraryAlbums(songs)
    val identities = albumArtworkIdentities(albums)
    val bound = AlbumArtworkBindings.bind(AlbumArtworkSide.FRONT, assignments, identities.values)
    if (bound.isEmpty()) return emptyMap()
    val uris = hashMapOf<AlbumArtworkAssignment, Uri?>()
    val managed = hashMapOf<String, Uri>()
    albums.forEach { album ->
        val ownerKey = identities[album.key]?.ownerKey ?: return@forEach
        val assignment = bound[ownerKey] ?: return@forEach
        val uri = uris.getOrPut(assignment) { runCatching { availableUri(assignment) }.getOrNull() } ?: return@forEach
        album.songs.forEach { song -> managed[song.membershipKey()] = uri }
    }
    return managed
}

/**
 * [this] list with exactly [managed]'s app-managed artwork (by membership key) and none on any
 * other song. Returns the same list when nothing changes, so publication does not churn.
 */
internal fun List<Song>.withManagedAlbumArtwork(managed: Map<String, Uri>): List<Song> {
    if (managed.isEmpty() && none { it.managedAlbumArtworkUri != null }) return this
    var changed = false
    val updated = map { song ->
        val uri = if (managed.isEmpty()) null else managed[song.membershipKey()]
        if (uri == song.managedAlbumArtworkUri) {
            song
        } else {
            changed = true
            song.copy(managedAlbumArtworkUri = uri)
        }
    }
    return if (changed) updated else this
}

internal fun MusicLibraryData.withManagedAlbumArtwork(managed: Map<String, Uri>): MusicLibraryData {
    val visible = songs.withManagedAlbumArtwork(managed)
    val reference = if (referenceSongs === songs) visible else referenceSongs.withManagedAlbumArtwork(managed)
    return if (visible === songs && reference === referenceSongs) this else copy(songs = visible, referenceSongs = reference)
}

/**
 * The assignment that applies to each side of the album [ownerKey], bound against the whole
 * [library] (a single album is never bound in isolation, so ambiguity is always detected).
 */
internal fun appliedAlbumArtworkAssignments(
    ownerKey: String,
    assignments: Collection<AlbumArtworkAssignment>,
    library: Collection<AlbumArtworkIdentity>
): Map<AlbumArtworkSide, AlbumArtworkAssignment> = AlbumArtworkSide.entries.mapNotNull { side ->
    AlbumArtworkBindings.bind(side, assignments, library)[ownerKey]?.let { side to it }
}.toMap()

/**
 * Resolves both sides of one album for artwork viewers, each on its own chain:
 *
 * - Front: app-managed, then the file-derived artwork the library shows for the album (embedded
 *   front, else folder front), else none.
 * - Back: app-managed, then the first typed embedded back cover, then the first folder back
 *   cover, else none. Tracks (and so disc folders) are tried in album order (disc, track, title,
 *   then membership key), so the same album always resolves to the same back cover.
 *
 * A side's resolution never reads the other side's assignment or sources, and an explicitly
 * typed back cover never becomes a front cover (embedded front selection excludes it).
 */
internal class AlbumArtworkSideResolver(
    private val managedUri: (AlbumArtworkAssignment) -> Uri?,
    private val embeddedBack: (Song) -> Uri?,
    private val folderBack: (Song) -> Uri?,
    private val isEmbeddedArtwork: (Uri) -> Boolean = EmbeddedArtworkContract::isEmbeddedArtworkUri
) {
    fun resolve(
        album: ResolvedLibraryAlbum,
        applied: Map<AlbumArtworkSide, AlbumArtworkAssignment>
    ): ResolvedAlbumArtworkSides = ResolvedAlbumArtworkSides(
        front = resolveFront(album, applied[AlbumArtworkSide.FRONT]),
        back = resolveBack(album, applied[AlbumArtworkSide.BACK])
    )

    fun resolveFront(album: ResolvedLibraryAlbum, assignment: AlbumArtworkAssignment?): ResolvedAlbumArtwork? {
        managed(assignment, AlbumArtworkSide.FRONT)?.let { return it }
        // The same representative the library shows: the album's first song.
        val fileArtwork = album.songs.firstOrNull()?.albumArtUri ?: return null
        val origin = if (isEmbeddedArtwork(fileArtwork)) AlbumArtworkOrigin.EMBEDDED else AlbumArtworkOrigin.FOLDER
        return ResolvedAlbumArtwork(AlbumArtworkSide.FRONT, fileArtwork, origin)
    }

    fun resolveBack(album: ResolvedLibraryAlbum, assignment: AlbumArtworkAssignment?): ResolvedAlbumArtwork? {
        managed(assignment, AlbumArtworkSide.BACK)?.let { return it }
        val ordered = deterministicAlbumOrder(album.songs)
        ordered.firstNotNullOfOrNull { song -> runCatching { embeddedBack(song) }.getOrNull() }?.let { uri ->
            return ResolvedAlbumArtwork(AlbumArtworkSide.BACK, uri, AlbumArtworkOrigin.EMBEDDED)
        }
        val checkedFolders = hashSetOf<String>()
        ordered.firstNotNullOfOrNull { song ->
            if (checkedFolders.add(song.folderPath)) runCatching { folderBack(song) }.getOrNull() else null
        }?.let { uri ->
            return ResolvedAlbumArtwork(AlbumArtworkSide.BACK, uri, AlbumArtworkOrigin.FOLDER)
        }
        return null
    }

    private fun managed(assignment: AlbumArtworkAssignment?, side: AlbumArtworkSide): ResolvedAlbumArtwork? {
        if (assignment == null || assignment.side != side) return null
        val uri = runCatching { managedUri(assignment) }.getOrNull() ?: return null
        return ResolvedAlbumArtwork(side, uri, AlbumArtworkOrigin.APP_MANAGED)
    }
}

/** Album order, with the membership key breaking every remaining tie. */
internal fun deterministicAlbumOrder(songs: List<Song>): List<Song> =
    sortSongsInAlbumOrder(songs.sortedBy(Song::membershipKey))
