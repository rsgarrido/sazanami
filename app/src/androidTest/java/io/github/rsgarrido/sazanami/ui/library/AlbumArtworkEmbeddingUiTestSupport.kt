package io.github.rsgarrido.sazanami.ui.library

import android.net.Uri
import io.github.rsgarrido.sazanami.artworkembedding.AlbumArtworkEmbeddingClaim
import io.github.rsgarrido.sazanami.artworkembedding.AlbumArtworkEmbeddingProblem
import io.github.rsgarrido.sazanami.artworkembedding.AlbumArtworkEmbeddingRun
import io.github.rsgarrido.sazanami.artworkembedding.AlbumArtworkEmbeddingSource
import io.github.rsgarrido.sazanami.artworkembedding.AlbumArtworkEmbeddingTrack
import io.github.rsgarrido.sazanami.artworkembedding.AlbumArtworkTrackObstacle
import io.github.rsgarrido.sazanami.data.AlbumArtworkSide
import io.github.rsgarrido.sazanami.data.AudioFileBaseline
import io.github.rsgarrido.sazanami.data.AudioFileRevision
import io.github.rsgarrido.sazanami.data.Song
import kotlinx.coroutines.Job

/** The facts of an image as a review shows them. It is never embedded. */
internal class SyntheticEmbeddingSource(
    override val mediaType: String,
    override val width: Int,
    override val height: Int,
    override val isSynthetic: Boolean = false,
    private val reportedAs: (AlbumArtworkSide) -> Boolean = { true }
) : AlbumArtworkEmbeddingSource {
    override val isAuthorized: Boolean get() = true
    override val isAvailable: Boolean get() = true

    override fun isReportedAs(side: AlbumArtworkSide): Boolean = reportedAs(side)

    override fun start(owner: Job?, work: suspend (isAuthorized: () -> Boolean) -> Unit): AlbumArtworkEmbeddingRun =
        error("Nothing is embedded here")

    override fun claim(): AlbumArtworkEmbeddingClaim = AlbumArtworkEmbeddingClaim.Refused(AlbumArtworkEmbeddingProblem.FAILED)
}

internal fun syntheticAlbumSong(number: Int) = Song(
    id = number.toLong(), title = "Synthetic track $number", artist = "Synthetic Artist", album = "Synthetic Tides",
    trackNumber = number, duration = 1_000L, uri = Uri.parse("content://media/external_primary/audio/media/$number"),
    filePath = "/storage/emulated/0/Music/Album/$number.flac", folderPath = "/storage/emulated/0/Music/Album", albumArtUri = null,
    volumeName = "external_primary", displayName = "$number.flac", relativePath = "Music/Album/"
)

internal fun embeddingTrack(
    number: Int,
    hasFrontCover: Boolean = false,
    obstacle: AlbumArtworkTrackObstacle? = null,
    hasBackCover: Boolean = false
) = AlbumArtworkEmbeddingTrack(
    syntheticAlbumSong(number), AudioFileBaseline(AudioFileRevision(1L, 1L)).takeIf { obstacle == null }, hasFrontCover, obstacle, hasBackCover
)
