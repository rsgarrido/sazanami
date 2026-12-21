package io.github.rsgarrido.sazanami.data

import java.io.File
import java.nio.file.Files
import java.nio.file.Paths
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Source guards for where effective (display) artwork and file-derived artwork are used:
 * presentation shows [Song.displayArtworkUri]; persistence and metadata editors only ever see
 * [Song.albumArtUri]. Static inspection only.
 */
class EffectiveArtworkPresentationSourceTest {
    private val mainRoot: File = listOf(Paths.get("src/main/java"), Paths.get("app/src/main/java"))
        .first { Files.isDirectory(it) }
        .resolve("io/github/rsgarrido/sazanami")
        .toFile()

    private fun source(path: String) = File(mainRoot, path).readText().replace("\r\n", "\n")

    @Test fun mediaItemsNotificationsAndWidgetsShowTheDisplayArtwork() {
        // Notifications, MediaSession and the widget all read the media item's artwork.
        val mediaItem = source("player/ListeningMediaItemMetadata.kt")
            .substringAfter("fun Song.toPlayableMediaItem(").substringBefore("return MediaItem.Builder()")
        assertTrue(mediaItem.contains(".setArtworkUri(displayArtworkUri)"))
        assertFalse(source("player/PlaybackService.kt").contains(".setArtworkUri(albumArtUri)"))
        val browseTree = source("player/AndroidAutoBrowseTree.kt")
        assertFalse(browseTree.contains("albumArtUri"))
    }

    @Test fun presentationCodeReadsOnlyTheDisplayArtwork() {
        // Files whose albumArtUri reads are intentionally file-derived or are not Song reads.
        val allowed = setOf(
            "ui/tageditor/TagEditorScreen.kt",
            "ui/tageditor/BatchSongSelectionScreen.kt",
            "ui/MusicScreen.kt",
            "ui/player/classicwheel/ClassicWheelAlbumCarouselDisplay.kt"
        )
        val offenders = File(mainRoot, "ui").walkTopDown()
            .filter { it.isFile && it.extension == "kt" }
            .map { it.relativeTo(mainRoot).invariantSeparatorsPath }
            .filter { path -> path !in allowed && Regex("""\.albumArtUri\b|::albumArtUri\b""").containsMatchIn(source(path)) }
            .toList()
        assertEquals(emptyList<String>(), offenders)
    }

    @Test fun metadataEditorsUseTheFileDerivedArtwork() {
        assertTrue(source("ui/tageditor/TagEditorScreen.kt").contains("selectedArtworkUri ?: song.albumArtUri"))
        assertFalse(source("ui/tageditor/TagEditorScreen.kt").contains("displayArtworkUri"))
        assertFalse(source("ui/tageditor/BatchSongSelectionScreen.kt").contains("displayArtworkUri"))
        assertTrue(source("data/BatchMetadata.kt").contains("artwork = albumArtUri?.let"))
        assertFalse(source("data/BatchMetadata.kt").contains("displayArtworkUri"))
        val albumEditor = source("ui/MusicScreen.kt")
            .substringAfter("BatchMetadataEditorContext.Album(").substringBefore(")\n")
        assertTrue(albumEditor.contains("album.songs.firstOrNull()?.albumArtUri"))
    }

    @Test fun appManagedArtworkIsNeverPersistedAsFileArtwork() {
        val cache = source("data/LibraryCacheRepository.kt")
        assertTrue(cache.contains("albumArtUriString = albumArtUri?.toString()"))
        listOf("data/local", "data/backup").forEach { directory ->
            File(mainRoot, directory).walkTopDown().filter { it.isFile && it.extension == "kt" }.forEach { file ->
                val text = file.readText()
                assertFalse(file.path, text.contains("managedAlbumArtworkUri") || text.contains("displayArtworkUri"))
            }
        }
        assertFalse(cache.contains("managedAlbumArtworkUri"))
        assertFalse(cache.contains("displayArtworkUri"))
    }

    @Test fun libraryPublicationAppliesManagedArtworkOnEveryPath() {
        val controller = source("controller/LibraryController.kt")
        val publish = controller.substringAfter("private suspend fun publishLibraryData(")
            .substringBefore("private fun republishEffectiveAlbumArtwork()")
        assertTrue(publish.contains("libraryData = withEffectiveAlbumArtwork(libraryData)"))
        val batch = controller.substringAfter("private fun publishProgressiveEnrichmentBatch(")
            .substringBefore("private fun launchProtectedRefresh(")
        assertTrue(batch.contains("updatedSongs.withManagedAlbumArtwork(managed)"))
        assertTrue(batch.contains("playbackController.handleLibrarySongsChanged(effectiveSongs)"))
        val republish = controller.substringAfter("private fun republishEffectiveAlbumArtwork()")
            .substringBefore("private suspend fun withEffectiveAlbumArtwork(")
        // Refreshes presentation in place: playback reconciles the same songs, it is not restarted.
        assertTrue(republish.contains("reconcilePlayback = true"))
        assertTrue(republish.contains("artworkOnly = true"))
        assertTrue(controller.contains("albumArtworkRepository.observeAll()"))
    }
}
