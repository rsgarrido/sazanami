package io.github.rsgarrido.sazanami.data

import android.os.Build
import android.system.Os
import java.io.File

/**
 * What the file system tells of an audio file a decision was made about: a write decided for it
 * applies to no other one. It is evidence of a change, never proof that there was none: what the file
 * holds is compared as well ([AudioFileBaseline]).
 */
data class AudioFileRevision(
    val sizeBytes: Long,
    val modifiedMillis: Long,
    /**
     * When the file system last recorded any change of the file ([fileChangeTimeNanos]). Unlike the
     * modification time no application can set it, so it also tells of a file that was replaced, or
     * edited and given its old time back. Null where it is not known; it then decides nothing.
     */
    val changedNanos: Long? = null
) {
    fun matches(file: File): Boolean = of(file)?.let(::agreesWith) == true

    /** Whether nothing known of the two differs. */
    fun agreesWith(other: AudioFileRevision): Boolean =
        sizeBytes == other.sizeBytes && modifiedMillis == other.modifiedMillis &&
            (changedNanos == null || other.changedNanos == null || changedNanos == other.changedNanos)

    companion object {
        /** Null when there is no such file. Reads nothing of its content. */
        fun of(file: File): AudioFileRevision? =
            if (file.isFile) AudioFileRevision(file.length(), file.lastModified(), fileChangeTimeNanos(file)) else null
    }
}

/** The change time (`ctime`) of [file], or null where the platform does not tell it. */
private fun fileChangeTimeNanos(file: File): Long? = try {
    val status = Os.stat(file.path)
    val nanos = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O_MR1) {
        status.st_ctim.tv_sec * NANOS_PER_SECOND + status.st_ctim.tv_nsec
    } else {
        status.st_ctime * NANOS_PER_SECOND
    }
    nanos.takeIf { it > 0L }
} catch (_: Exception) {
    null
} catch (_: LinkageError) {
    null
}

private const val NANOS_PER_SECOND = 1_000_000_000L

/** Whether a cover can be embedded in a file, as far as can be told without changing anything. */
internal sealed interface FrontArtworkInspection {
    /**
     * Its format is supported and its tag readable. The write itself may still refuse the file
     * (its layout, or playback using it), before changing it.
     */
    data class Writable(
        /** The file as it was inspected, with what its tag held then. */
        val baseline: AudioFileBaseline,
        /** An embedded front cover, which a new front cover replaces and a new back cover never touches. */
        val hasFrontCover: Boolean,
        /**
         * An explicitly typed back cover, which a new back cover replaces. Reported only when
         * inspecting for one; a new front cover keeps it, as it does all other pictures.
         */
        val hasBackCover: Boolean = false
    ) : FrontArtworkInspection

    data object UnsupportedFormat : FrontArtworkInspection
    data object Missing : FrontArtworkInspection
    data object Unreadable : FrontArtworkInspection

    /** An interrupted write to the file is unresolved; it is not modified until that is settled. */
    data object RecoveryPending : FrontArtworkInspection

    /** For a back cover: it has no usable front cover, so a back cover could be taken for one. */
    data object NoFrontCover : FrontArtworkInspection

    /** Not every embedded picture can be read; or, for a back cover, which one is the front cover is unclear. */
    data object AmbiguousFrontCover : FrontArtworkInspection
}

/** What became of one file. Unless stated otherwise it was never modified. */
internal enum class FrontArtworkEmbedResult {
    /** The new cover was verified in a private copy and then in the file itself. */
    WRITTEN,

    /** The file's cover was already exactly this image. */
    UNCHANGED,
    MISSING,

    /** It is not the file that was reviewed, or changed while the write was prepared. */
    FILE_CHANGED,
    UNSUPPORTED_FORMAT,
    AMBIGUOUS_FRONT_COVER,

    /** An embedded picture cannot be read, so writing the file could lose it. */
    UNREADABLE_PICTURE,

    /** A back cover is only embedded beside a usable front cover, and there is none. */
    NO_FRONT_COVER,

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
 * Embeds a front cover, or a back cover beside an existing front cover (MP3 and FLAC only), in
 * music files, one at a time, through the metadata editors' own write locks, recovery checks and
 * journaled commit. Blocking; call off the main thread.
 */
internal interface FrontArtworkFiles {
    /** Reads [song]'s file only, to tell whether it can take a cover for [side]. */
    fun inspect(song: Song, side: AlbumArtworkSide): FrontArtworkInspection

    /**
     * Makes [artwork]'s exact bytes the cover for [side] of [song]'s file, if it is still
     * [reviewed]. The other side and every other picture are kept. [guard] may end the write
     * until its commit boundary; from there it is always settled. [onSettled] receives the file as
     * a write (or a restoration) left it and verified it, and nothing when it was not modified.
     */
    fun embed(
        song: Song,
        side: AlbumArtworkSide,
        artwork: FrontArtworkImageData,
        reviewed: AudioFileBaseline,
        guard: EmbeddedLyricsWriteGuard,
        onSettled: (AudioFileBaseline) -> Unit = {}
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
