package io.github.rsgarrido.sazanami.data

import android.net.Uri
import org.mockito.Mockito.mock
import org.mockito.Mockito.`when`

/** Library songs and album artwork assignments for album artwork tests. */
internal object AlbumArtworkFixtures {
    /**
     * A song in [folder] (a volume-relative path such as `Music/Artist/Album`) on [volume]; with
     * [relative] false it is a legacy row that only knows its full path.
     */
    fun song(
        id: Long,
        folder: String,
        album: String = "Album",
        artist: String = "Artist",
        albumArtist: String = artist,
        track: Int = id.toInt(),
        disc: Int? = null,
        discTotal: Int? = null,
        title: String = "Track $id",
        duration: Long = 180_000L + id,
        volume: String = "external_primary",
        relative: Boolean = true
    ): Song {
        val uri = mock(Uri::class.java)
        `when`(uri.toString()).thenReturn("content://media/$volume/audio/media/$id")
        val folderPath = "/storage/${if (volume == "external_primary") "emulated/0" else volume.uppercase()}/$folder"
        return Song(
            id = id,
            title = title,
            artist = artist,
            album = album,
            trackNumber = track,
            duration = duration,
            uri = uri,
            filePath = "$folderPath/$id.flac",
            folderPath = folderPath,
            albumArtUri = null,
            albumArtist = albumArtist,
            volumeName = if (relative) volume else "",
            displayName = "$id.flac",
            relativePath = if (relative) "$folder/" else "",
            discNumber = disc,
            discTotal = discTotal
        )
    }

    fun identities(songs: List<Song>): List<AlbumArtworkIdentity> =
        albumArtworkIdentities(resolveLibraryAlbums(songs)).values.toList()

    fun identityOf(songs: List<Song>): AlbumArtworkIdentity = identities(songs).single()

    fun descriptor(
        locations: List<String> = listOf("rel:external_primary|Music/Album"),
        title: String = "album",
        artist: String? = "artist",
        fingerprint: String? = null
    ) = AlbumArtworkDescriptor(
        identityVersion = AlbumArtworkIdentities.CURRENT_VERSION,
        displayTitle = title,
        displayArtist = artist ?: "Various Artists",
        normalizedTitle = title,
        normalizedAlbumArtist = artist,
        folderLocations = locations.sorted(),
        contentFingerprint = fingerprint
    )

    fun assignment(
        side: AlbumArtworkSide,
        reference: String,
        updatedAt: Long = 1L,
        albumKey: String = ALBUM_KEY,
        provenance: AlbumArtworkProvenanceRecord? = null
    ) = AlbumArtworkAssignment(albumKey, side, reference, updatedAt, descriptor(), provenance)

    val ALBUM_KEY: String = AlbumArtworkIdentities.ownerKeyFor(listOf("rel:external_primary|Music/Album"))
}
