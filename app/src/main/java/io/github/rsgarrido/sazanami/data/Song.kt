package io.github.rsgarrido.sazanami.data

import android.net.Uri

data class Song(
    val id: Long,
    val title: String,
    val artist: String,
    val album: String,
    val trackNumber: Int,
    val duration: Long,
    val uri: Uri,
    val filePath: String,
    val folderPath: String,
    val albumArtUri: Uri?,
    val albumArtist: String = "",
    val volumeName: String = "",
    val displayName: String = "",
    val relativePath: String = "",
    val fileSizeBytes: Long = 0L,
    val dateAddedEpochSeconds: Long = 0L,
    val dateModifiedEpochSeconds: Long = 0L,
    val year: Int? = null,
    val artworkEnrichmentVersion: Int = 0,
    /** Embedded Genre values, kept as distinct tag values rather than reparsed UI text. */
    val genres: List<String> = emptyList(),
    /** Embedded Composer values, retained separately for metadata-backed Smart Playlists. */
    val composers: List<String> = emptyList(),
    val publisher: String = "",
    /** A validated positive embedded BPM value, or null when unavailable/malformed. */
    val bpm: Int? = null,
    val embeddedMetadataEnrichmentVersion: Int = 0,
    /** Embedded disc number when available. MediaStore track-number encoding remains supported. */
    val discNumber: Int? = null,
    /** Embedded total disc count when available. */
    val discTotal: Int? = null,
    /**
     * The app-managed front artwork of the song's album, applied for display only (see
     * [withManagedAlbumArtwork]). Never persisted, exported or written to files: [albumArtUri]
     * always remains the file-derived (embedded or folder) artwork, which metadata editors use.
     */
    val managedAlbumArtworkUri: Uri? = null
) {
    /**
     * The front artwork to display: the album's app-managed artwork, otherwise the file-derived
     * artwork, otherwise none (the caller's placeholder).
     */
    val displayArtworkUri: Uri?
        get() = managedAlbumArtworkUri ?: albumArtUri

    /** Warmed by [SongReferenceIndex] off the main thread for cheap UI membership checks. */
    internal val cachedIdentity: SongIdentity by lazy(LazyThreadSafetyMode.PUBLICATION) {
        buildSongIdentity(this)
    }
}
