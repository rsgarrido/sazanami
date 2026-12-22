package io.github.rsgarrido.sazanami.online.albumartworkembedding

import io.github.rsgarrido.sazanami.data.AudioFileRevision
import io.github.rsgarrido.sazanami.data.EmbeddedLyricsWriteGuard
import io.github.rsgarrido.sazanami.data.FrontArtworkEmbedResult
import io.github.rsgarrido.sazanami.data.FrontArtworkFiles
import io.github.rsgarrido.sazanami.data.FrontArtworkImageData
import io.github.rsgarrido.sazanami.data.FrontArtworkInspection
import io.github.rsgarrido.sazanami.data.Song
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.CopyOnWriteArrayList

/**
 * Music files that exist only as records. A write honours its guard as the real one does: asked
 * before it is prepared, and once more at its commit boundary.
 */
internal class FakeFrontArtworkFiles : FrontArtworkFiles {
    /** By song id; any other song is writable and has no front cover. */
    val inspections = ConcurrentHashMap<Long, FrontArtworkInspection>()

    /** How a write past its commit boundary ends, by song id; by default it is written. */
    val results = ConcurrentHashMap<Long, FrontArtworkEmbedResult>()

    /** Each write that was asked for, and each that passed its commit boundary, in order. */
    val asked = CopyOnWriteArrayList<Long>()
    val committed = CopyOnWriteArrayList<Pair<Long, FrontArtworkImageData>>()

    /** Runs while a write is prepared, and after it passed its commit boundary. */
    @Volatile var whilePreparing: (Song) -> Unit = {}
    @Volatile var whileCommitting: (Song) -> Unit = {}

    override fun inspect(song: Song): FrontArtworkInspection = inspections[song.id] ?: writable(hasFrontCover = false)

    override fun embed(
        song: Song,
        artwork: FrontArtworkImageData,
        reviewed: AudioFileRevision,
        guard: EmbeddedLyricsWriteGuard
    ): FrontArtworkEmbedResult {
        asked += song.id
        if (!guard.isCurrent()) return FrontArtworkEmbedResult.CANCELLED
        whilePreparing(song)
        if (!guard.beginCommit()) return FrontArtworkEmbedResult.CANCELLED
        committed += song.id to artwork
        whileCommitting(song)
        return results[song.id] ?: FrontArtworkEmbedResult.WRITTEN
    }

    companion object {
        fun writable(hasFrontCover: Boolean) = FrontArtworkInspection.Writable(AudioFileRevision(1L, 1L), hasFrontCover)
    }
}
