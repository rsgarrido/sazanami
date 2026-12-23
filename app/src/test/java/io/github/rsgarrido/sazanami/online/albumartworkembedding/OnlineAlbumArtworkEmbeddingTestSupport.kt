package io.github.rsgarrido.sazanami.online.albumartworkembedding

import io.github.rsgarrido.sazanami.artworkembedding.AlbumArtworkEmbeddingReview
import io.github.rsgarrido.sazanami.data.AlbumArtworkSide
import io.github.rsgarrido.sazanami.data.AudioFileBaseline
import io.github.rsgarrido.sazanami.data.AudioFileRevision
import io.github.rsgarrido.sazanami.data.EmbeddedLyricsWriteGuard
import io.github.rsgarrido.sazanami.data.FrontArtworkEmbedResult
import io.github.rsgarrido.sazanami.data.FrontArtworkFiles
import io.github.rsgarrido.sazanami.data.FrontArtworkImageData
import io.github.rsgarrido.sazanami.data.FrontArtworkInspection
import io.github.rsgarrido.sazanami.data.Song
import io.github.rsgarrido.sazanami.online.albumartwork.OnlineAlbumArtworkPreview
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.CopyOnWriteArrayList

/** The session's preview that a review of an online image is about. */
internal val AlbumArtworkEmbeddingReview.preview: OnlineAlbumArtworkPreview
    get() = (source as OnlineAlbumArtworkPreviewSource).preview

/**
 * Music files that exist only as records. A write honours its guard as the real one does: asked
 * before it is prepared, and once more at its commit boundary.
 */
internal class FakeFrontArtworkFiles : FrontArtworkFiles {
    /** By song id; any other song is writable, and has no cover for the side it is inspected for. */
    val inspections = ConcurrentHashMap<Long, FrontArtworkInspection>()

    /** How a write past its commit boundary ends, by song id; by default it is written. */
    val results = ConcurrentHashMap<Long, FrontArtworkEmbedResult>()

    /** Each write that was asked for, and each that passed its commit boundary, in order. */
    val asked = CopyOnWriteArrayList<Long>()
    val committed = CopyOnWriteArrayList<Pair<Long, FrontArtworkImageData>>()

    /** The side of each write that was asked for. */
    val sides = CopyOnWriteArrayList<AlbumArtworkSide>()

    /** Runs while a write is prepared, and after it passed its commit boundary. */
    @Volatile var whilePreparing: (Song) -> Unit = {}
    @Volatile var whileCommitting: (Song) -> Unit = {}

    override fun inspect(song: Song, side: AlbumArtworkSide): FrontArtworkInspection =
        inspections[song.id] ?: writable(hasFrontCover = side == AlbumArtworkSide.BACK)

    override fun embed(
        song: Song,
        side: AlbumArtworkSide,
        artwork: FrontArtworkImageData,
        reviewed: AudioFileBaseline,
        guard: EmbeddedLyricsWriteGuard,
        onSettled: (AudioFileBaseline) -> Unit
    ): FrontArtworkEmbedResult {
        asked += song.id
        sides += side
        if (!guard.isCurrent()) return FrontArtworkEmbedResult.CANCELLED
        whilePreparing(song)
        if (!guard.beginCommit()) return FrontArtworkEmbedResult.CANCELLED
        committed += song.id to artwork
        whileCommitting(song)
        val result = results[song.id] ?: FrontArtworkEmbedResult.WRITTEN
        if (result == FrontArtworkEmbedResult.WRITTEN || result == FrontArtworkEmbedResult.RESTORED) onSettled(settled)
        return result
    }

    companion object {
        /** What a write or a restoration reports to have left behind. */
        val settled = AudioFileBaseline(AudioFileRevision(2L, 2L), contentSha256 = "written")

        fun writable(hasFrontCover: Boolean, hasBackCover: Boolean = false) =
            FrontArtworkInspection.Writable(AudioFileBaseline(AudioFileRevision(1L, 1L)), hasFrontCover, hasBackCover)
    }
}
