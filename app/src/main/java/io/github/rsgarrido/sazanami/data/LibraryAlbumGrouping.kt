package io.github.rsgarrido.sazanami.data

import java.util.Locale

/**
 * One album as the library groups it: the songs of one folder, or of sibling disc folders that
 * merge into one multi-disc album. [key] is the in-memory grouping key (a folder path, or the
 * merged folder paths) used by navigation and presentation; it is never persisted or exported.
 * Persistent album identities are derived from these groups by [albumArtworkIdentity].
 *
 * These are the grouping rules every surface uses; the UI's `buildLibraryAlbumGroups` presents
 * exactly these groups, so no layer has a competing notion of an album.
 */
data class ResolvedLibraryAlbum(
    val key: String,
    val title: String,
    val artistText: String,
    val songs: List<Song>
) {
    val folderPaths: Set<String>
        get() = songs.mapTo(linkedSetOf(), Song::folderPath)
}

fun resolveLibraryAlbums(songs: List<Song>): List<ResolvedLibraryAlbum> {
    val folderGroups = songs
        .groupBy(Song::folderPath)
        .mapNotNull { (folderPath, folderSongs) ->
            buildFolderAlbumGroup(folderPath, folderSongs)
        }

    val mergeBuckets = folderGroups
        .mapNotNull { album ->
            multiDiscMergeIdentity(album)?.let { identity -> identity to album }
        }
        .groupBy(
            keySelector = { (identity, _) -> identity },
            valueTransform = { (_, album) -> album }
        )

    val mergedByFolderKey = mutableMapOf<String, ResolvedLibraryAlbum>()
    mergeBuckets.values.forEach { candidates ->
        val merged = mergeMultiDiscCandidates(candidates) ?: return@forEach
        candidates.forEach { candidate ->
            mergedByFolderKey[candidate.key] = merged
        }
    }

    val emittedKeys = mutableSetOf<String>()
    return buildList {
        folderGroups.forEach { folderGroup ->
            val resolved = mergedByFolderKey[folderGroup.key] ?: folderGroup
            if (emittedKeys.add(resolved.key)) {
                add(resolved)
            }
        }
    }
}

fun sortSongsInAlbumOrder(songs: List<Song>): List<Song> {
    val resolvedDiscNumbers = resolveAlbumDiscNumbers(songs)
    return songs.sortedWith(
        compareBy<Song> { song ->
            resolvedDiscNumbers[song.membershipKey()] ?: Int.MAX_VALUE
        }.thenBy { song ->
            song.trackNumberWithinDisc() ?: Int.MAX_VALUE
        }.thenBy { song ->
            song.title.lowercase()
        }
    )
}

fun libraryAlbumArtistText(
    albumSongs: List<Song>
): String = representativeAlbumArtistText(albumSongs) ?: "Various Artists"

internal fun representativeAlbumArtistText(albumSongs: List<Song>): String? {
    val albumArtistText = chooseMostRepresentativeArtist(
        albumSongs.map { song ->
            song.albumArtist
        }
    )

    if (albumArtistText != null) {
        return albumArtistText
    }

    return chooseMostRepresentativeArtist(
        albumSongs.map { song ->
            song.artist
        }
    )
}

/** The normalized album artist the songs agree on, or null (e.g. for a compilation). */
internal fun albumArtistIdentityEvidence(albumSongs: List<Song>): String? =
    chooseMostRepresentativeArtist(albumSongs.map(Song::albumArtist))
        ?.normalizedAlbumIdentityText()
        ?.takeIf { value -> value.isNotEmpty() }

/** The normalized album title, as multi-disc merging compares it; empty for an unknown album. */
internal fun normalizedAlbumTitle(title: String): String =
    title.normalizedAlbumIdentityText().takeUnless { it == UNKNOWN_ALBUM_NORMALIZED }.orEmpty()

private fun buildFolderAlbumGroup(
    folderPath: String,
    songs: List<Song>
): ResolvedLibraryAlbum? {
    val albumSongs = sortSongsInAlbumOrder(songs)
    val firstSong = albumSongs.firstOrNull() ?: return null
    return ResolvedLibraryAlbum(
        key = folderPath,
        title = firstSong.album.ifBlank { "Unknown Album" },
        artistText = libraryAlbumArtistText(albumSongs),
        songs = albumSongs
    )
}

private data class MultiDiscMergeIdentity(
    val parentPath: String,
    val albumTitle: String
)

private fun multiDiscMergeIdentity(album: ResolvedLibraryAlbum): MultiDiscMergeIdentity? {
    val normalizedTitle = album.title.normalizedAlbumIdentityText()
    if (normalizedTitle.isEmpty() || normalizedTitle == UNKNOWN_ALBUM_NORMALIZED) return null

    val normalizedFolder = album.key.normalizedAlbumPath()
    val parentPath = normalizedFolder.substringBeforeLast('/', missingDelimiterValue = "")
    if (parentPath.isBlank()) return null

    return MultiDiscMergeIdentity(
        parentPath = parentPath,
        albumTitle = normalizedTitle
    )
}

private fun mergeMultiDiscCandidates(
    candidates: List<ResolvedLibraryAlbum>
): ResolvedLibraryAlbum? {
    if (candidates.size < 2) return null

    val discNumbers = candidates.map { album -> folderDiscNumber(album) }
    if (discNumbers.any { it == null }) return null
    val knownDiscNumbers = discNumbers.filterNotNull()
    if (knownDiscNumbers.distinct().size != candidates.size) return null

    val discTotals = candidates
        .flatMap(ResolvedLibraryAlbum::songs)
        .mapNotNull(Song::discTotal)
        .filter { it > 0 }
        .distinct()
    if (discTotals.size > 1) return null
    discTotals.singleOrNull()?.let { total ->
        if (knownDiscNumbers.any { disc -> disc > total }) return null
    }

    val artistEvidence = candidates.mapNotNull { album -> albumArtistIdentityEvidence(album.songs) }.distinct()
    if (artistEvidence.size > 1) return null

    val mergedSongs = sortSongsInAlbumOrder(candidates.flatMap(ResolvedLibraryAlbum::songs))
    val firstSong = mergedSongs.firstOrNull() ?: return null
    val folderPaths = candidates
        .map(ResolvedLibraryAlbum::key)
        .sortedBy { path -> path.normalizedAlbumPath() }

    return ResolvedLibraryAlbum(
        key = MULTI_DISC_ALBUM_KEY_PREFIX + folderPaths.joinToString(MULTI_DISC_KEY_SEPARATOR),
        title = firstSong.album.ifBlank { "Unknown Album" },
        artistText = libraryAlbumArtistText(mergedSongs),
        songs = mergedSongs
    )
}

private fun folderDiscNumber(album: ResolvedLibraryAlbum): Int? = album.songs
    .mapNotNull(Song::knownDiscNumber)
    .distinct()
    .singleOrNull()

private fun chooseMostRepresentativeArtist(
    artists: List<String>
): String? {
    val cleanedArtists = artists
        .map { artist ->
            artist.trim()
        }
        .filter { artist ->
            isUsableArtistText(artist)
        }

    if (cleanedArtists.isEmpty()) {
        return null
    }

    val exactArtists = cleanedArtists.distinctBy { artist ->
        artist.lowercase()
    }

    if (exactArtists.size == 1) {
        return exactArtists.first()
    }

    val primaryArtists = cleanedArtists
        .map { artist ->
            extractPrimaryArtist(artist)
        }
        .filter { artist ->
            isUsableArtistText(artist)
        }

    if (primaryArtists.isEmpty()) {
        return null
    }

    val artistGroups = primaryArtists.groupBy { artist ->
        artist.lowercase()
    }

    val largestArtistGroup = artistGroups.maxByOrNull { entry ->
        entry.value.size
    } ?: return null

    val requiredCount = if (primaryArtists.size <= 2) {
        2
    } else {
        primaryArtists.size / 2 + 1
    }

    return if (largestArtistGroup.value.size >= requiredCount) {
        largestArtistGroup.value.first()
    } else {
        null
    }
}

private fun extractPrimaryArtist(
    artist: String
): String {
    return artist
        .trim()
        .replace(featuredArtistPattern, "")
        .trim()
        .trimEnd(
            ' ',
            '-',
            '–',
            '—',
            ',',
            '(',
            '['
        )
        .trim()
}

private fun isUsableArtistText(
    artist: String
): Boolean {
    return artist.isNotBlank() &&
            !artist.equals("Unknown Artist", ignoreCase = true) &&
            !artist.equals("<unknown>", ignoreCase = true)
}

private fun String.normalizedAlbumIdentityText(): String = trim().lowercase(Locale.ROOT)

private fun String.normalizedAlbumPath(): String =
    trim().replace('\\', '/').trimEnd('/').lowercase(Locale.ROOT)

private val featuredArtistPattern = Regex(
    pattern = """\s+[\(\[]?\s*(feat\.?|ft\.?|featuring|with)\s+.*$""",
    option = RegexOption.IGNORE_CASE
)

private const val UNKNOWN_ALBUM_NORMALIZED = "unknown album"
private const val MULTI_DISC_ALBUM_KEY_PREFIX = "multi-disc:"
private const val MULTI_DISC_KEY_SEPARATOR = "\u001F"
