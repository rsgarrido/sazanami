package io.github.rsgarrido.sazanami.data

import java.io.File

/** The state of an audio file a decision was made about: a write decided for it applies to no other one. */
internal data class AudioFileRevision(val sizeBytes: Long, val modifiedMillis: Long) {
    fun matches(file: File): Boolean =
        file.isFile && file.length() == sizeBytes && file.lastModified() == modifiedMillis

    companion object {
        /** Null when there is no such file. */
        fun of(file: File): AudioFileRevision? =
            if (file.isFile) AudioFileRevision(file.length(), file.lastModified()) else null
    }
}

/** Whether a file's front cover can be replaced, as far as can be told without changing anything. */
internal sealed interface FrontArtworkInspection {
    /**
     * Its format is supported and its tag readable. The write itself may still refuse the file
     * (its layout, or playback using it), before changing it.
     */
    data class Writable(
        val revision: AudioFileRevision,
        /** An embedded front cover would be replaced. Other pictures are always kept. */
        val hasFrontCover: Boolean
    ) : FrontArtworkInspection

    data object UnsupportedFormat : FrontArtworkInspection
    data object Missing : FrontArtworkInspection
    data object Unreadable : FrontArtworkInspection

    /** An interrupted write to the file is unresolved; it is not modified until that is settled. */
    data object RecoveryPending : FrontArtworkInspection
}

/** What became of one file. Unless stated otherwise it was never modified. */
internal enum class FrontArtworkEmbedResult {
    /** The new front cover was verified in a private copy and then in the file itself. */
    WRITTEN,

    /** The file's front cover was already exactly this image. */
    UNCHANGED,
    MISSING,

    /** It is not the file that was reviewed, or changed while the write was prepared. */
    FILE_CHANGED,
    UNSUPPORTED_FORMAT,
    AMBIGUOUS_FRONT_COVER,

    /** The edited private copy did not hold exactly the intended change. */
    NOT_VERIFIED,
    PLAYBACK_CONFLICT,
    PERMISSION_DENIED,
    RECOVERY_PENDING,

    /** Ended by the caller before the file was written. */
    CANCELLED,
    WRITE_FAILED,

    /** Writing began but failed; the original bytes were written back and verified. */
    RESTORED,

    /** The original could not be restored: the file may be damaged, and a copy is kept for recovery. */
    RECOVERY_REQUIRED
}

/**
 * Embeds a front cover in music files, one at a time, through the metadata editors' own write
 * locks, recovery checks and journaled commit. Blocking; call off the main thread.
 */
internal interface FrontArtworkFiles {
    /** Reads [song]'s file only. */
    fun inspect(song: Song): FrontArtworkInspection

    /**
     * Makes [artwork]'s exact bytes the front cover of [song]'s file, if it is still [reviewed].
     * [guard] may end the write until its commit boundary; from there it is always settled.
     */
    fun embed(
        song: Song,
        artwork: FrontArtworkImageData,
        reviewed: AudioFileRevision,
        guard: EmbeddedLyricsWriteGuard
    ): FrontArtworkEmbedResult
}

/** One library album with its current songs, as one snapshot. */
internal class AlbumArtworkTracks(val album: AlbumArtworkIdentity, val songs: List<Song>)

/** Each album in [albums] by its artwork owner key; one whose identity is shared is left out. */
internal fun albumArtworkTracksByOwner(albums: List<ResolvedLibraryAlbum>): Map<String, AlbumArtworkTracks> {
    val identities = albumArtworkIdentities(albums)
    return albums.mapNotNull { album ->
        identities[album.key]?.let { identity -> identity.ownerKey to AlbumArtworkTracks(identity, album.songs) }
    }.toMap()
}
