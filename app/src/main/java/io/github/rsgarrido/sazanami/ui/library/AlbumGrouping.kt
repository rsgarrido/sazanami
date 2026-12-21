package io.github.rsgarrido.sazanami.ui.library

import io.github.rsgarrido.sazanami.data.Song
import io.github.rsgarrido.sazanami.data.libraryAlbumArtistText
import io.github.rsgarrido.sazanami.data.membershipKey
import io.github.rsgarrido.sazanami.data.representativeAlbumArtistText
import io.github.rsgarrido.sazanami.data.resolveAlbumDiscNumbers
import io.github.rsgarrido.sazanami.data.resolveLibraryAlbums
import io.github.rsgarrido.sazanami.ui.sortSongsByAlbumOrder

data class LibraryAlbumGroup(
    val key: String,
    val title: String,
    val artistText: String,
    val songs: List<Song>
) {
    val folderPaths: Set<String>
        get() = songs.mapTo(linkedSetOf(), Song::folderPath)
}

data class LibraryAlbumDiscSection(
    val discNumber: Int?,
    val songs: List<Song>
)

/** Returns the exact songs owned by this resolved album group. */
internal fun LibraryAlbumGroup.metadataEditingSongs(): List<Song> =
    songs.distinctBy(Song::membershipKey)

internal fun LibraryAlbumGroup.containsSong(song: Song): Boolean {
    val membershipKey = song.membershipKey()
    return songs.any { candidate -> candidate.membershipKey() == membershipKey }
}

internal fun findLibraryAlbumGroupForSong(
    song: Song,
    albums: List<LibraryAlbumGroup>
): LibraryAlbumGroup? = albums.firstOrNull { album -> album.containsSong(song) }

internal fun isAlbumGroupAvailable(albumKey: String, songs: List<Song>): Boolean =
    buildLibraryAlbumGroups(songs).any { album -> album.key == albumKey }

/** The library's albums, as grouped by [resolveLibraryAlbums] in the data layer. */
fun buildLibraryAlbumGroups(
    songs: List<Song>
): List<LibraryAlbumGroup> = resolveLibraryAlbums(songs).map { album ->
    LibraryAlbumGroup(
        key = album.key,
        title = album.title,
        artistText = album.artistText,
        songs = album.songs
    )
}

fun buildLibraryAlbumDiscSections(
    songs: List<Song>
): List<LibraryAlbumDiscSection> {
    val orderedSongs = sortSongsByAlbumOrder(songs)
    if (orderedSongs.isEmpty()) return emptyList()

    val resolvedDiscNumbers = resolveAlbumDiscNumbers(orderedSongs)
    val sections = linkedMapOf<Int?, MutableList<Song>>()
    orderedSongs.forEach { song ->
        val discNumber = resolvedDiscNumbers[song.membershipKey()]
        sections.getOrPut(discNumber) { mutableListOf() }.add(song)
    }

    return sections.map { (discNumber, sectionSongs) ->
        LibraryAlbumDiscSection(discNumber = discNumber, songs = sectionSongs)
    }
}

fun buildLibraryAlbumArtistText(
    albumSongs: List<Song>
): String = libraryAlbumArtistText(albumSongs)

internal fun LibraryAlbumGroup.hasRepresentativeArtist(): Boolean =
    representativeAlbumArtistText(songs) != null
