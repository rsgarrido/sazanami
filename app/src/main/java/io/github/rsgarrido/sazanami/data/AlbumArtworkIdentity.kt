package io.github.rsgarrido.sazanami.data

import java.security.MessageDigest
import java.util.Locale

/** The two independently managed sides of an album's app-managed artwork. */
enum class AlbumArtworkSide { FRONT, BACK }

/**
 * What a stored album artwork assignment remembers about its album, so that it can later be
 * matched to the library again (e.g. after a backup restore) without guessing.
 *
 * - [folderLocations]: where the album's songs are, one entry per folder, sorted. A folder is
 *   recorded by its storage volume and volume-relative path (`rel:<volume>|<path>`) when the
 *   media store provides them, and only otherwise by its full path (`path:<path>`). They stay in
 *   the private database; asset owner keys, file names and provider URIs use the opaque
 *   [AlbumArtworkIdentity.ownerKey] instead.
 * - [contentFingerprint]: a hash of the songs' portable identities (title, artist, album,
 *   duration), independent of where the files are; null when any song lacks one.
 * - Titles and artists are descriptive only: they are never enough on their own to match.
 */
data class AlbumArtworkDescriptor(
    val identityVersion: Int,
    val displayTitle: String,
    val displayArtist: String,
    val normalizedTitle: String,
    /** The album artist the songs agree on, normalized; null for a compilation or when unknown. */
    val normalizedAlbumArtist: String?,
    val folderLocations: List<String>,
    val contentFingerprint: String?
) {
    init {
        require(identityVersion > 0)
        require(folderLocations.isNotEmpty()) { "An album has at least one folder" }
        require(folderLocations == folderLocations.distinct().sorted()) { "Folder locations are sorted and distinct" }
        require(folderLocations.none(String::isBlank))
    }
}

/** A library album's persistent artwork identity: its opaque owner key and its descriptor. */
data class AlbumArtworkIdentity(
    val ownerKey: String,
    val descriptor: AlbumArtworkDescriptor
) {
    /**
     * For a library album only (never stored, and not part of equality or copies): the content
     * fingerprint its songs would have if their album title were another one. It is what tells a
     * retitled album (the same tracks under a new album title) from a different album.
     */
    @Volatile
    private var fingerprintTitled: ((String) -> String?)? = null

    internal constructor(
        ownerKey: String,
        descriptor: AlbumArtworkDescriptor,
        fingerprintTitled: (albumTitle: String) -> String?
    ) : this(ownerKey, descriptor) {
        this.fingerprintTitled = fingerprintTitled
    }

    /**
     * The content fingerprint of this album's songs as if their album title were [albumTitle];
     * null when it is not known (an identity not made from library songs) or cannot be computed.
     */
    internal fun contentFingerprintTitled(albumTitle: String): String? =
        fingerprintTitled?.let { compute -> runCatching { compute(albumTitle) }.getOrNull() }
}

object AlbumArtworkIdentities {
    const val CURRENT_VERSION = 1
    const val OWNER_KEY_PREFIX = "album_"
    private const val OWNER_KEY_DOMAIN = "album-artwork:v1"
    private const val CONTENT_DOMAIN = "album-content:v1"
    private const val RELATIVE_PREFIX = "rel:"
    private const val PATH_PREFIX = "path:"

    /**
     * The opaque owner key of the album in [folderLocations]: a hash of exactly those folders, so
     * the same folders always have the same key, and albums in different folders (including
     * albums with the same name) never share one. Safe for file names and provider URIs.
     */
    fun ownerKeyFor(folderLocations: List<String>): String {
        val canonical = folderLocations.distinct().sorted()
        require(canonical.isNotEmpty())
        return OWNER_KEY_PREFIX + sha256Hex("$OWNER_KEY_DOMAIN\n${encodeLocations(canonical)}")
    }

    fun isOwnerKey(value: String): Boolean = OWNER_KEY_PATTERN.matches(value)

    /** Where [song]'s folder is: volume and relative path when known, otherwise its full path. */
    fun folderLocation(song: Song): String {
        val relative = song.relativePath.locationPathNormalized()
        return if (relative.isNotEmpty()) {
            "$RELATIVE_PREFIX${song.volumeName.trim().lowercase(Locale.ROOT)}|$relative"
        } else {
            "$PATH_PREFIX${song.folderPath.locationPathNormalized()}"
        }
    }

    /** The volume-independent part of a `rel:` location, or null for a full-path location. */
    internal fun relativeLocationOrNull(location: String): String? =
        if (location.startsWith(RELATIVE_PREFIX)) location.substringAfter('|', missingDelimiterValue = "").ifEmpty { null } else null

    /** Locations joined one per line; `%` and line breaks in a location are escaped. */
    fun encodeLocations(locations: List<String>): String =
        locations.joinToString("\n") { location ->
            location.replace("%", "%25").replace("\n", "%0A").replace("\r", "%0D")
        }

    /** The inverse of [encodeLocations]; null if [encoded] is not a valid canonical list. */
    fun decodeLocations(encoded: String): List<String>? {
        if (encoded.isEmpty()) return null
        val decoded = encoded.split('\n').map { line ->
            line.replace("%0D", "\r").replace("%0A", "\n").replace("%25", "%")
        }
        return decoded.takeIf { it.none(String::isBlank) && it == it.distinct().sorted() }
    }

    internal fun contentFingerprint(songs: List<Song>): String? {
        if (songs.isEmpty()) return null
        val keys = songs.map { song ->
            portableMetadataKey(song.title, song.artist, song.album, song.duration) ?: return null
        }
        return sha256Hex("$CONTENT_DOMAIN\n" + keys.distinct().sorted().joinToString("\n"))
    }

    private fun String.locationPathNormalized(): String = replace('\\', '/').trim().trim('/')

    private fun sha256Hex(value: String): String = MessageDigest.getInstance("SHA-256")
        .digest(value.toByteArray(Charsets.UTF_8))
        .joinToString("") { byte -> "%02x".format(byte) }

    private val OWNER_KEY_PATTERN = Regex("album_[0-9a-f]{64}")
}

/**
 * The artwork identity of one album exactly as the library groups it: a single-folder album
 * (including a compilation) is identified by its folder, a merged multi-disc album by all of its
 * disc folders. Null for an album with no songs.
 */
fun albumArtworkIdentity(album: ResolvedLibraryAlbum): AlbumArtworkIdentity? {
    if (album.songs.isEmpty()) return null
    val locations = album.songs.map(AlbumArtworkIdentities::folderLocation).distinct().sorted()
    return AlbumArtworkIdentity(
        ownerKey = AlbumArtworkIdentities.ownerKeyFor(locations),
        descriptor = AlbumArtworkDescriptor(
            identityVersion = AlbumArtworkIdentities.CURRENT_VERSION,
            displayTitle = album.title,
            displayArtist = album.artistText,
            normalizedTitle = normalizedAlbumTitle(album.title),
            normalizedAlbumArtist = albumArtistIdentityEvidence(album.songs),
            folderLocations = locations,
            contentFingerprint = AlbumArtworkIdentities.contentFingerprint(album.songs)
        ),
        fingerprintTitled = { albumTitle ->
            AlbumArtworkIdentities.contentFingerprint(album.songs.map { song -> song.copy(album = albumTitle) })
        }
    )
}

/**
 * The artwork identity of each album in [albums], by album grouping key. An identity that more
 * than one album would share (which the grouping rules should never produce) is left out for
 * all of them rather than attributed to either.
 */
fun albumArtworkIdentities(albums: List<ResolvedLibraryAlbum>): Map<String, AlbumArtworkIdentity> {
    val identities = albums.mapNotNull { album -> albumArtworkIdentity(album)?.let { album.key to it } }
    val shared = identities.groupingBy { (_, identity) -> identity.ownerKey }.eachCount().filterValues { it > 1 }.keys
    return identities.filterNot { (_, identity) -> identity.ownerKey in shared }.toMap()
}

/** How a stored album artwork assignment relates to the current library. */
sealed interface AlbumArtworkRebinding {
    /** Exactly one album matches, by [evidence]. */
    data class Bound(val identity: AlbumArtworkIdentity, val evidence: Evidence) : AlbumArtworkRebinding

    /** More than one album matches equally well: nothing is reassigned. */
    data class Ambiguous(val candidateOwnerKeys: List<String>) : AlbumArtworkRebinding

    /** No album matches: the assignment stays dormant, with its asset, until one does. */
    data object Unmatched : AlbumArtworkRebinding

    /** Declared strongest first: [AlbumArtworkDescriptorMatcher] tries them in this order. */
    enum class Evidence {
        /** The same owner key: the same folders. */
        OWNER_KEY,

        /** The same folders, recorded under another identity version. */
        FOLDER_LOCATIONS,

        /** The same volume-relative folders on another storage volume, and the same title. */
        RELATIVE_FOLDER_LOCATIONS,

        /** The same songs (by portable identity) in other folders, and the same title. */
        CONTENT
    }
}

/**
 * Whether a stored assignment's recorded album can still be the library album it would apply to.
 * Every application of stored artwork to a library album checks it: normal resolution
 * ([AlbumArtworkBindings]), artwork management and backup restoration, so that all three agree.
 *
 * Folders (and so owner keys) identify where an album is, not which album it is: a different
 * album, even one by the same album artist, can occupy a folder that an album with saved artwork
 * used to occupy. Compatible only with evidence beyond the folder and the album artist:
 *
 * 1. The same songs (content fingerprint), wherever they are.
 * 2. The same known album title, unless both album artists are known and differ (the tracks
 *    were edited, the album was not).
 * 3. A retitled album: the library album's own songs, given the recorded album title, have
 *    exactly the recorded fingerprint (every track's title, artist and duration unchanged), and
 *    the album artists do not differ.
 * 4. Nothing recorded differs at all (title, album artist and fingerprint, even when unknown):
 *    there is nothing that could tell the albums apart.
 *
 * Anything else, notably another album by the same album artist, is not compatible: the
 * assignment is not applied and stays dormant, unchanged, with its asset.
 */
object AlbumArtworkCompatibility {
    fun isCompatible(recorded: AlbumArtworkDescriptor, album: AlbumArtworkIdentity): Boolean {
        val current = album.descriptor
        val fingerprint = recorded.contentFingerprint
        if (fingerprint != null && fingerprint == current.contentFingerprint) return true
        val artistsKnown = recorded.normalizedAlbumArtist != null && current.normalizedAlbumArtist != null
        val artistsConflict = artistsKnown && recorded.normalizedAlbumArtist != current.normalizedAlbumArtist
        val titlesKnown = recorded.normalizedTitle.isNotEmpty() && current.normalizedTitle.isNotEmpty()
        if (titlesKnown && recorded.normalizedTitle == current.normalizedTitle) return !artistsConflict
        if (fingerprint != null && !artistsConflict && album.contentFingerprintTitled(recorded.displayTitle) == fingerprint) return true
        return recorded.normalizedTitle == current.normalizedTitle &&
            recorded.normalizedAlbumArtist == current.normalizedAlbumArtist &&
            fingerprint == current.contentFingerprint
    }

    /**
     * Whether [assignment] may apply to [album]. An assignment whose descriptor cannot be read
     * gives no evidence either way and keeps the earlier behaviour (its own album only).
     */
    fun appliesTo(assignment: AlbumArtworkAssignment, album: AlbumArtworkIdentity): Boolean =
        assignment.descriptor?.let { isCompatible(it, album) } ?: (assignment.albumKey == album.ownerKey)
}

/**
 * Conservative matching of a stored descriptor against the current library, strongest evidence
 * first. The first tier with any candidate decides: one candidate binds, several are ambiguous
 * and never fall through to weaker evidence. A title, with or without an artist, never binds on
 * its own, and an album that only partly overlaps (e.g. a multi-disc album that gained or lost a
 * disc folder) does not bind either; such assignments stay dormant.
 */
object AlbumArtworkDescriptorMatcher {
    fun match(
        storedOwnerKey: String,
        stored: AlbumArtworkDescriptor,
        library: Collection<AlbumArtworkIdentity>
    ): AlbumArtworkRebinding {
        val candidates = library.distinctBy(AlbumArtworkIdentity::ownerKey)
        val storedRelative = relativeLocations(stored)
        for (evidence in AlbumArtworkRebinding.Evidence.entries) {
            val matched = candidates.filter { candidate ->
                matches(evidence, storedOwnerKey, stored, storedRelative, candidate)
            }
            when {
                matched.size == 1 -> return AlbumArtworkRebinding.Bound(matched.single(), evidence)
                matched.size > 1 -> return AlbumArtworkRebinding.Ambiguous(matched.map(AlbumArtworkIdentity::ownerKey).sorted())
            }
        }
        return AlbumArtworkRebinding.Unmatched
    }

    private fun matches(
        evidence: AlbumArtworkRebinding.Evidence,
        storedOwnerKey: String,
        stored: AlbumArtworkDescriptor,
        storedRelative: List<String>?,
        candidate: AlbumArtworkIdentity
    ): Boolean = when (evidence) {
        AlbumArtworkRebinding.Evidence.OWNER_KEY -> candidate.ownerKey == storedOwnerKey
        AlbumArtworkRebinding.Evidence.FOLDER_LOCATIONS ->
            candidate.descriptor.folderLocations == stored.folderLocations
        AlbumArtworkRebinding.Evidence.RELATIVE_FOLDER_LOCATIONS ->
            storedRelative != null && storedRelative == relativeLocations(candidate.descriptor) &&
                titlesAgree(stored, candidate.descriptor)
        AlbumArtworkRebinding.Evidence.CONTENT ->
            stored.contentFingerprint != null &&
                stored.contentFingerprint == candidate.descriptor.contentFingerprint &&
                titlesAgree(stored, candidate.descriptor)
    }

    /** Every folder's volume-relative path, or null if any folder was recorded by full path. */
    private fun relativeLocations(descriptor: AlbumArtworkDescriptor): List<String>? =
        descriptor.folderLocations
            .map { location -> AlbumArtworkIdentities.relativeLocationOrNull(location) ?: return null }
            .sorted()

    /** Known and equal titles; an unknown album's title is never evidence. */
    private fun titlesAgree(stored: AlbumArtworkDescriptor, candidate: AlbumArtworkDescriptor): Boolean =
        stored.normalizedTitle.isNotEmpty() && stored.normalizedTitle == candidate.normalizedTitle
}
