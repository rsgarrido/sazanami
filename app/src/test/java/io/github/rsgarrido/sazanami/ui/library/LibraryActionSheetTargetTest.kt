package io.github.rsgarrido.sazanami.ui.library

import android.net.Uri
import io.github.rsgarrido.sazanami.R
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.PushPin
import io.github.rsgarrido.sazanami.data.ArtistIdentity
import io.github.rsgarrido.sazanami.data.Song
import io.github.rsgarrido.sazanami.data.artistIdentity
import io.github.rsgarrido.sazanami.data.UNKNOWN_ARTIST_IDENTITY
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.mockito.Mockito.mock

class LibraryActionSheetTargetTest {
    @Test
    fun artistPictureActionsReflectAssignmentAndUnknownArtistPolicy() {
        val song = testSong()
        val noOp: (String, List<Song>) -> Unit = { _, _ -> }
        var chosen = false
        var removed = false
        val customTarget = artistActionSheetTarget(
            artistName = "Artist",
            subtitle = "1 song",
            artworkUri = null,
            artistIdentity = artistIdentity("Artist"),
            hasCustomPicture = true,
            onChoosePicture = { chosen = true },
            onRemovePicture = { removed = true },
            artistSongs = listOf(song),
            onPlayClick = noOp,
            onShuffleClick = noOp,
            onPlayNextClick = noOp,
            onAddToQueueClick = noOp,
            onAddToPlaylistClick = noOp,
            resolveString = ::testActionString,
            resolveArtworkDescription = { "Artwork for $it" }
        )
        customTarget.actions.first { it.label == "Change artist picture" }.onClick()
        customTarget.actions.first { it.label == "Remove artist picture" }.onClick()
        assertEquals(true, chosen)
        assertEquals(true, removed)

        val unknownTarget = artistActionSheetTarget(
            artistName = "Unknown Artist",
            subtitle = "1 song",
            artworkUri = null,
            artistIdentity = UNKNOWN_ARTIST_IDENTITY,
            hasCustomPicture = false,
            onChoosePicture = {},
            onRemovePicture = {},
            artistSongs = listOf(song),
            onPlayClick = noOp,
            onShuffleClick = noOp,
            onPlayNextClick = noOp,
            onAddToQueueClick = noOp,
            onAddToPlaylistClick = noOp,
            resolveString = ::testActionString,
            resolveArtworkDescription = { "Artwork for $it" }
        )
        assertEquals(
            emptyList<String>(),
            unknownTarget.actions.map { it.label }.filter { "artist picture" in it.lowercase() }
        )
    }

    private fun pictureTarget(
        identity: ArtistIdentity = artistIdentity("Artist"),
        hasCustomPicture: Boolean = false,
        onFindPictureOnline: (() -> Unit)? = null,
        onShowPictureInfo: (() -> Unit)? = null
    ): LibraryItemActionSheetTarget {
        val noOp: (String, List<Song>) -> Unit = { _, _ -> }
        return artistActionSheetTarget(
            artistName = "Artist",
            subtitle = "1 song",
            artworkUri = null,
            artistIdentity = identity,
            hasCustomPicture = hasCustomPicture,
            onChoosePicture = {},
            onRemovePicture = {},
            artistSongs = listOf(testSong()),
            onPlayClick = noOp,
            onShuffleClick = noOp,
            onPlayNextClick = noOp,
            onAddToQueueClick = noOp,
            onAddToPlaylistClick = noOp,
            resolveString = ::testActionString,
            resolveArtworkDescription = { "Artwork for $it" },
            onFindPictureOnline = onFindPictureOnline,
            onShowPictureInfo = onShowPictureInfo
        )
    }

    @Test
    fun findPictureOnlineFollowsSetArtistPictureOnlyWhereOffered() {
        // Unavailable, unauthorized or a release build: not offered, and nothing else moves.
        val withoutOnline = pictureTarget()
        assertEquals(null, withoutOnline.actions.firstOrNull { it.id == LibraryActionId.FIND_ARTIST_PICTURE_ONLINE })

        var opened = 0
        val offered = pictureTarget(onFindPictureOnline = { opened++ })
        val labels = offered.actions.map { it.label }
        assertEquals(labels.indexOf("Set artist picture") + 1, labels.indexOf("Find picture online"))
        assertEquals(withoutOnline.actions.map { it.label }, labels.filterNot { it == "Find picture online" })
        offered.actions.single { it.id == LibraryActionId.FIND_ARTIST_PICTURE_ONLINE }.onClick()
        assertEquals(1, opened)

        // Also directly below the choice when it reads "Change", and before removing.
        val changing = pictureTarget(hasCustomPicture = true, onFindPictureOnline = {}).actions.map { it.label }
        assertEquals(changing.indexOf("Change artist picture") + 1, changing.indexOf("Find picture online"))
        assertTrue(changing.indexOf("Find picture online") < changing.indexOf("Remove artist picture"))

        // Unknown Artist has no picture of its own to find, even if a caller supplied the action.
        val unknown = pictureTarget(identity = UNKNOWN_ARTIST_IDENTITY, onFindPictureOnline = {})
        assertEquals(null, unknown.actions.firstOrNull { it.id == LibraryActionId.FIND_ARTIST_PICTURE_ONLINE })
    }

    @Test
    fun pictureInfoIsOfferedWhenApplicableIncludingForUnknownArtist() {
        assertEquals(null, pictureTarget().actions.firstOrNull { it.id == LibraryActionId.ARTIST_PICTURE_INFO })

        var shown = 0
        // A saved online picture: info is offered whether or not online search is (e.g. offline).
        val saved = pictureTarget(hasCustomPicture = true, onShowPictureInfo = { shown++ })
        val labels = saved.actions.map { it.label }
        assertTrue("Picture info" in labels)
        assertTrue(labels.indexOf("Change artist picture") < labels.indexOf("Picture info"))
        assertTrue(labels.indexOf("Picture info") < labels.indexOf("Remove artist picture"))
        saved.actions.single { it.id == LibraryActionId.ARTIST_PICTURE_INFO }.onClick()
        assertEquals(1, shown)

        // Online search sits between choosing and info when both are offered.
        val both = pictureTarget(onFindPictureOnline = {}, onShowPictureInfo = {}).actions.map { it.label }
        assertEquals(
            listOf("Set artist picture", "Find picture online", "Picture info"),
            both.filter { it in setOf("Set artist picture", "Find picture online", "Picture info") }
        )
        assertEquals(both.indexOf("Set artist picture") + 2, both.indexOf("Picture info"))

        // Unknown Artist's folder artwork can still be described; nothing else is added for it.
        val unknown = pictureTarget(identity = UNKNOWN_ARTIST_IDENTITY, onShowPictureInfo = {}).actions.map { it.label }
        assertEquals(listOf("Picture info"), unknown.filter { "picture" in it.lowercase() })
    }

    @Test
    fun songTargetPreservesExistingActionsAndCallbacks() {
        val song = testSong()
        val invokedActions = mutableListOf<String>()

        val target = songActionSheetTarget(
            song = song,
            wasRecentlyAdded = false,
            isFavorite = false,
            onPlayNextClick = { invokedActions += "play_next" },
            onAddToQueueClick = { invokedActions += "queue" },
            onAddToAnotherQueueClick = { invokedActions += "another" },
            onPlayInNewQueueClick = { invokedActions += "new" },
            onToggleFavoriteClick = { invokedActions += "favorite" },
            onAddToPlaylistClick = { invokedActions += "playlist" },
            onEditSongTagsClick = { invokedActions += "edit" },
            rateSongLabel = "Rate song",
            onRateSongClick = { invokedActions += "rate" },
            resolveString = Int::toString,
            resolveArtworkDescription = { it }
        )

        assertEquals(
            listOf(
                R.string.playlist_play_next.toString(),
                R.string.playlist_add_to_queue.toString(),
                R.string.playlist_add_to_another_queue.toString(),
                R.string.playlist_play_in_new_queue.toString(),
                R.string.playlist_add_favorites.toString(),
                "Rate song",
                R.string.library_song_add_to_playlist.toString(),
                R.string.playlist_edit_tags.toString()
            ),
            target.actions.map { action -> action.label }
        )

        target.actions.forEach { action -> action.onClick() }
        assertEquals(
            listOf("play_next", "queue", "another", "new", "favorite", "rate", "playlist", "edit"),
            invokedActions
        )
    }

    @Test
    fun onlineLyricsSearchIsOfferedOnlyWhenAvailableAndTargetsTheChosenSong() {
        val song = testSong(id = 7L)
        fun target(search: ((Song) -> Unit)?) = songActionSheetTarget(
            song = song,
            wasRecentlyAdded = false,
            isFavorite = false,
            onPlayNextClick = {},
            onAddToQueueClick = {},
            onToggleFavoriteClick = {},
            onAddToPlaylistClick = {},
            onEditSongTagsClick = {},
            rateSongLabel = "Rate song",
            onRateSongClick = {},
            onSearchLyricsOnlineClick = search,
            resolveString = Int::toString,
            resolveArtworkDescription = { it }
        )

        // Unavailable, unauthorized or a release build: not offered at all.
        assertEquals(null, target(null).actions.firstOrNull { it.id == LibraryActionId.SEARCH_LYRICS_ONLINE })

        val searched = mutableListOf<Song>()
        val offered = target { searched += it }
        val action = offered.actions.single { it.id == LibraryActionId.SEARCH_LYRICS_ONLINE }
        assertEquals(R.string.online_lyrics_search_from_library.toString(), action.label)
        // Last, after the existing actions, which keep their order.
        assertEquals(LibraryActionId.SEARCH_LYRICS_ONLINE, offered.actions.last().id)
        assertEquals(target(null).actions.map { it.label }, offered.actions.dropLast(1).map { it.label })

        action.onClick()
        assertEquals(listOf(song), searched)
    }

    @Test
    fun collectionTargetsPreserveExistingActionOrder() {
        val song = testSong()
        val noOp: (String, List<Song>) -> Unit = { _, _ -> }

        val albumTarget = albumActionSheetTarget(
            albumTitle = "Album",
            subtitle = "Artist • 1 song",
            artworkUri = null,
            albumSongs = listOf(song),
            onPlayClick = noOp,
            onShuffleClick = noOp,
            onPlayNextClick = noOp,
            onAddToQueueClick = noOp,
            onAddToPlaylistClick = noOp,
            resolveString = ::testActionString,
            resolveArtworkDescription = { "Album art for $it" }
        )
        val artistTarget = artistActionSheetTarget(
            artistName = "Artist",
            subtitle = "1 song",
            artworkUri = null,
            artistIdentity = artistIdentity("Artist"),
            hasCustomPicture = false,
            onChoosePicture = {},
            onRemovePicture = {},
            artistSongs = listOf(song),
            onPlayClick = noOp,
            onShuffleClick = noOp,
            onPlayNextClick = noOp,
            onAddToQueueClick = noOp,
            onAddToPlaylistClick = noOp,
            resolveString = ::testActionString,
            resolveArtworkDescription = { "Artwork for $it" }
        )
        val expected = listOf(
            "Play",
            "Shuffle",
            "Play next",
            "Add to queue",
            "Add to another queue...",
            "Play in new queue",
            "Add to playlist"
        )

        assertEquals(expected, albumTarget.actions.map { action -> action.label })
        assertEquals(expected + "Set artist picture", artistTarget.actions.map { action -> action.label })
    }

    @Test
    fun albumQueueActionsForwardTheDeterministicSongOrder() {
        val songs = listOf(testSong(3L), testSong(1L), testSong(2L))
        var newQueueSongs = emptyList<Song>()
        var anotherQueueSongs = emptyList<Song>()
        val noOp: (String, List<Song>) -> Unit = { _, _ -> }
        val target = albumActionSheetTarget(
            albumTitle = "Album",
            subtitle = "Artist",
            artworkUri = null,
            albumSongs = songs,
            onPlayClick = noOp,
            onShuffleClick = noOp,
            onPlayNextClick = noOp,
            onAddToQueueClick = noOp,
            onAddToAnotherQueueClick = { anotherQueueSongs = it },
            onPlayInNewQueueClick = { _, selectedSongs -> newQueueSongs = selectedSongs },
            onAddToPlaylistClick = noOp,
            resolveString = ::testActionString,
            resolveArtworkDescription = { "Album art for $it" }
        )

        target.actions.first { it.label == "Add to another queue..." }.onClick()
        target.actions.first { it.label == "Play in new queue" }.onClick()

        assertEquals(listOf(3L, 1L, 2L), anotherQueueSongs.map { it.id })
        assertEquals(listOf(3L, 1L, 2L), newQueueSongs.map { it.id })
    }

    @Test
    fun homePinActionCanBeInjectedWithoutChangingExistingCollectionActions() {
        val song = testSong()
        val noOp: (String, List<Song>) -> Unit = { _, _ -> }
        var pinInvoked = false
        val pinAction = LibraryItemAction(
            label = "Pin to Home",
            icon = Icons.Filled.PushPin,
            onClick = { pinInvoked = true }
        )

        val songTarget = songActionSheetTarget(
            song = song,
            wasRecentlyAdded = false,
            isFavorite = false,
            onPlayNextClick = {},
            onAddToQueueClick = {},
            onToggleFavoriteClick = {},
            onAddToPlaylistClick = {},
            onEditSongTagsClick = {},
            rateSongLabel = "Rate song",
            onRateSongClick = {},
            homePinAction = pinAction,
            resolveString = Int::toString,
            resolveArtworkDescription = { it }
        )
        val albumTarget = albumActionSheetTarget(
            albumTitle = "Album",
            subtitle = "Artist • 1 song",
            artworkUri = null,
            albumSongs = listOf(song),
            onPlayClick = noOp,
            onShuffleClick = noOp,
            onPlayNextClick = noOp,
            onAddToQueueClick = noOp,
            onAddToPlaylistClick = noOp,
            homePinAction = pinAction,
            resolveString = ::testActionString,
            resolveArtworkDescription = { "Album art for $it" }
        )
        val artistTarget = artistActionSheetTarget(
            artistName = "Artist",
            subtitle = "1 song",
            artworkUri = null,
            artistIdentity = artistIdentity("Artist"),
            hasCustomPicture = false,
            onChoosePicture = {},
            onRemovePicture = {},
            artistSongs = listOf(song),
            onPlayClick = noOp,
            onShuffleClick = noOp,
            onPlayNextClick = noOp,
            onAddToQueueClick = noOp,
            onAddToPlaylistClick = noOp,
            homePinAction = pinAction,
            resolveString = ::testActionString,
            resolveArtworkDescription = { "Artwork for $it" }
        )

        assertEquals(
            listOf(
                R.string.playlist_play_next.toString(),
                R.string.playlist_add_to_queue.toString(),
                R.string.playlist_add_to_another_queue.toString(),
                R.string.playlist_play_in_new_queue.toString(),
                R.string.playlist_add_favorites.toString(),
                "Pin to Home",
                "Rate song",
                R.string.library_song_add_to_playlist.toString(),
                R.string.playlist_edit_tags.toString()
            ),
            songTarget.actions.map { it.label }
        )
        assertEquals("Pin to Home", albumTarget.actions.last().label)
        assertEquals("Pin to Home", artistTarget.actions.last().label)

        songTarget.actions.first { it.label == "Pin to Home" }.onClick()
        assertEquals(true, pinInvoked)
    }

    @Test
    fun albumArtworkManagementIsOfferedOnlyWhereAvailableAndOpensTheAlbumsManagement() {
        val noOp: (String, List<Song>) -> Unit = { _, _ -> }
        fun target(onManage: (() -> Unit)?) = albumActionSheetTarget(
            albumTitle = "Album",
            subtitle = "Artist",
            artworkUri = null,
            albumSongs = listOf(testSong()),
            onPlayClick = noOp,
            onShuffleClick = noOp,
            onPlayNextClick = noOp,
            onAddToQueueClick = noOp,
            onAddToPlaylistClick = noOp,
            onEditMetadataClick = {},
            resolveString = ::testActionString,
            resolveArtworkDescription = { "Album art for $it" },
            onManageArtworkClick = onManage
        )

        assertTrue(target(null).actions.none { it.id == LibraryActionId.MANAGE_ALBUM_ARTWORK })

        var opened = 0
        val actions = target { opened++ }.actions
        val manage = actions.single { it.id == LibraryActionId.MANAGE_ALBUM_ARTWORK }
        assertEquals("Manage artwork", manage.label)
        assertFalse("Managing artwork is not destructive", manage.isDestructive)
        // Next to the album's other editing action.
        assertEquals(actions.indexOfFirst { it.id == LibraryActionId.EDIT_ALBUM_METADATA } + 1, actions.indexOf(manage))
        manage.onClick()
        assertEquals(1, opened)
    }

    @Test
    fun findingMetadataOnlineIsOfferedForAnAlbumOnlyWhereAvailableAndStartsNothingByItself() {
        val noOp: (String, List<Song>) -> Unit = { _, _ -> }
        fun target(onFind: (() -> Unit)?) = albumActionSheetTarget(
            albumTitle = "Album",
            subtitle = "Artist",
            artworkUri = null,
            albumSongs = listOf(testSong()),
            onPlayClick = noOp,
            onShuffleClick = noOp,
            onPlayNextClick = noOp,
            onAddToQueueClick = noOp,
            onAddToPlaylistClick = noOp,
            onEditMetadataClick = {},
            resolveString = ::testActionString,
            resolveArtworkDescription = { "Album art for $it" },
            onManageArtworkClick = {},
            onFindMetadataClick = onFind
        )

        assertTrue(target(null).actions.none { it.id == LibraryActionId.FIND_METADATA_ONLINE })

        var opened = 0
        val actions = target { opened++ }.actions
        val find = actions.single { it.id == LibraryActionId.FIND_METADATA_ONLINE }
        assertEquals("Find metadata online", find.label)
        assertFalse(find.isDestructive)
        assertEquals("Opening the menu opens no search", 0, opened)
        find.onClick()
        assertEquals(1, opened)
    }

    private fun testActionString(id: Int): String = when (id) {
        R.string.playlist_play -> "Play"
        R.string.playlist_shuffle -> "Shuffle"
        R.string.playlist_play_next -> "Play next"
        R.string.playlist_add_to_queue -> "Add to queue"
        R.string.playlist_add_to_another_queue -> "Add to another queue..."
        R.string.playlist_play_in_new_queue -> "Play in new queue"
        R.string.library_song_add_to_playlist -> "Add to playlist"
        R.string.library_artist_picture_change -> "Change artist picture"
        R.string.library_artist_picture_set -> "Set artist picture"
        R.string.library_artist_picture_remove -> "Remove artist picture"
        R.string.artist_picture_find_online -> "Find picture online"
        R.string.artist_picture_info -> "Picture info"
        R.string.library_album_edit_metadata -> "Edit album metadata"
        R.string.album_artwork_manage -> "Manage artwork"
        R.string.online_metadata_find -> "Find metadata online"
        else -> error("Unexpected resource: $id")
    }

    private fun testSong(id: Long = 1L): Song {
        return Song(
            id = id,
            title = "Song",
            artist = "Artist",
            album = "Album",
            trackNumber = 1,
            duration = 120_000L,
            uri = mock(Uri::class.java),
            filePath = "/music/song.flac",
            folderPath = "/music",
            albumArtUri = null
        )
    }
}
