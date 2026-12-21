package io.github.rsgarrido.sazanami.ui.library

import io.github.rsgarrido.sazanami.ui.readableContentWidth

import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.tween
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.PlaylistAdd
import androidx.compose.material.icons.automirrored.filled.QueueMusic
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Image
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.outlined.Info
import androidx.compose.material.icons.filled.Shuffle
import androidx.compose.material.icons.filled.SkipNext
import androidx.compose.material3.ListItem
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.Dp
import io.github.rsgarrido.sazanami.data.ArtistIdentity
import io.github.rsgarrido.sazanami.data.Song
import io.github.rsgarrido.sazanami.data.visual.VisualAssetVariant
import io.github.rsgarrido.sazanami.ui.home.LocalHomePinUi
import io.github.rsgarrido.sazanami.R as AppR

@Composable
fun ArtistListScreen(
    songs: List<Song>,
    onArtistClick: (String) -> Unit,
    onArtistPlayClick: (String, List<Song>) -> Unit,
    onArtistShuffleClick: (String, List<Song>) -> Unit,
    onArtistPlayNextClick: (String, List<Song>) -> Unit,
    onArtistAddToQueueClick: (String, List<Song>) -> Unit,
    onArtistAddToPlaylistClick: (String, List<Song>) -> Unit,
    modifier: Modifier = Modifier,
    sortState: LibrarySortState = LibrarySortState(
        LibrarySortOption.NAME,
        LibrarySortDirection.ASCENDING
    ),
    listState: LazyListState? = null,
    bottomContentPadding: Dp = 0.dp,
    fastScrollSessionKey: Any? = null
) {
    val resources = LocalResources.current
    val artists = remember(songs, sortState) {
        sortedLibraryArtistGroups(songs, sortState)
    }
    var actionSheetTarget by remember {
        mutableStateOf<LibraryItemActionSheetTarget?>(null)
    }
    val homePinUi = LocalHomePinUi.current
    val artistPictureUi = LocalArtistPictureUi.current
    val libraryQueueUi = LocalLibraryQueueUi.current
    val rememberedListState = rememberLazyListState()
    val activeListState = listState ?: rememberedListState

    LibraryFastScrollViewport(
        state = activeListState,
        enabled = true,
        sessionKey = sortState to fastScrollSessionKey,
        modifier = modifier.fillMaxSize().readableContentWidth()
    ) {
    LazyColumn(
        state = activeListState,
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(bottom = bottomContentPadding)
    ) {
        items(
            items = artists,
            key = { artist -> artist.key }
        ) { artist ->
            val name = artist.localizedName(resources)
            val firstSong = artist.songs.firstOrNull()
            val songCountText = pluralStringResource(
                AppR.plurals.song_count,
                artist.songs.size,
                artist.songs.size
            )

            ListItem(
                leadingContent = {
                    LibrarySharedArtworkSource(
                        key = LibrarySharedArtworkKey.Artist(
                            artistKey = artist.key,
                            sourceScope =
                                LibrarySharedArtworkSourceScope.LIBRARY_COLLECTION
                        ),
                        shape = RoundedCornerShape(8.dp),
                        modifier = Modifier.size(56.dp),
                        slotTreatment =
                            LibrarySharedArtworkSourceSlotTreatment.NEUTRAL_SURFACE,
                        hasResolvedArtwork = artist.key in artistPictureUi.assignments ||
                                artist.key in artistPictureUi.localArtwork ||
                                firstSong?.displayArtworkUri != null
                    ) { artworkModifier ->
                        ArtistPicture(
                            identity = artist.identity,
                            fallbackModel = firstSong?.displayArtworkUri,
                            unresolvedFallbackArtwork = firstSong.hasUnresolvedLibraryArtwork(),
                            neutralWhileLoading = true,
                            contentDescription = stringResource(AppR.string.library_artist_artwork_for, name),
                            modifier = artworkModifier,
                            variant = VisualAssetVariant.THUMBNAIL
                        )
                    }
                },
                headlineContent = {
                    Text(text = name)
                },
                supportingContent = {
                    Text(text = songCountText)
                },
                modifier = Modifier
                    .animateItem(
                        placementSpec = tween(
                            durationMillis = LibraryLayoutMotionDurationMillis,
                            easing = FastOutSlowInEasing
                        )
                    )
                    .libraryItemActions(
                        clickLabel = stringResource(AppR.string.library_artist_open, name),
                        onClick = {
                            onArtistClick(artist.name)
                        },
                        onShowActions = {
                            actionSheetTarget = artistActionSheetTarget(
                                artistName = artist.name,
                                subtitle = songCountText,
                                artworkUri = firstSong?.displayArtworkUri,
                                artistIdentity = artist.identity,
                                hasCustomPicture = artist.key in artistPictureUi.assignments,
                                onChoosePicture = artistPictureUi.onChoosePicture,
                                onRemovePicture = artistPictureUi.onRemovePicture,
                                artistSongs = artist.songs,
                                onPlayClick = onArtistPlayClick,
                                onShuffleClick = onArtistShuffleClick,
                                onPlayNextClick = onArtistPlayNextClick,
                                onAddToQueueClick = onArtistAddToQueueClick,
                                onAddToAnotherQueueClick = libraryQueueUi.onAddToAnotherQueue,
                                onPlayInNewQueueClick = { name, selectedSongs ->
                                    libraryQueueUi.onPlayInNewQueue(name, selectedSongs)
                                },
                                onAddToPlaylistClick = onArtistAddToPlaylistClick,
                                homePinAction = homePinUi.actionForArtist(artist),
                                resolveString = resources::getString,
                                resolveArtworkDescription = { resources.getString(AppR.string.library_artist_artwork_for, it) }
                            )
                        }
                    )
            )
        }
    }
    }

    actionSheetTarget?.let { target ->
        LibraryItemActionSheet(
            target = target,
            onDismissRequest = {
                actionSheetTarget = null
            }
        )
    }
}

internal fun sortedLibraryArtistGroups(
    songs: List<Song>,
    sortState: LibrarySortState
): List<LibraryArtistGroup> {
    val artistGroups = buildLibraryArtistGroups(songs)

    return when (sortState.option) {
        LibrarySortOption.SONG_COUNT -> {
            artistGroups.sortedWith { left, right ->
                sortState.direction.applyTo(left.songs.size.compareTo(right.songs.size))
                    .takeUnless { it == 0 }
                    ?: compareLibraryText(
                        left.name,
                        right.name,
                        LibrarySortDirection.ASCENDING
                    )
            }
        }

        else -> {
            artistGroups.sortedWith { left, right ->
                compareLibraryText(
                    left.name.takeIf {
                        left.songs.any { song -> song.artist.isNotBlank() }
                    }.orEmpty(),
                    right.name.takeIf {
                        right.songs.any { song -> song.artist.isNotBlank() }
                    }.orEmpty(),
                    sortState.direction
                )
            }
        }
    }
}

internal fun artistActionSheetTarget(
    artistName: String,
    subtitle: String,
    artworkUri: Any?,
    artistIdentity: ArtistIdentity,
    hasCustomPicture: Boolean,
    onChoosePicture: (ArtistIdentity) -> Unit,
    onRemovePicture: (ArtistIdentity) -> Unit,
    artistSongs: List<Song>,
    onPlayClick: (String, List<Song>) -> Unit,
    onShuffleClick: (String, List<Song>) -> Unit,
    onPlayNextClick: (String, List<Song>) -> Unit,
    onAddToQueueClick: (String, List<Song>) -> Unit,
    onAddToAnotherQueueClick: (List<Song>) -> Unit = {},
    onPlayInNewQueueClick: (String, List<Song>) -> Unit = { _, _ -> },
    onAddToPlaylistClick: (String, List<Song>) -> Unit,
    homePinAction: LibraryItemAction? = null,
    resolveString: (Int) -> String,
    resolveArtworkDescription: (String) -> String,
    /**
     * Opens online picture search; null where it is not offered (see
     * [rememberOnlineArtistPictureSearchAction]). The search itself rechecks authorization.
     */
    onFindPictureOnline: (() -> Unit)? = null,
    /** Shows Picture info; null where it has nothing to say (see [hasArtistPictureInfo]). */
    onShowPictureInfo: (() -> Unit)? = null
): LibraryItemActionSheetTarget {
    return LibraryItemActionSheetTarget(
        title = artistName,
        subtitle = subtitle,
        artworkUri = artworkUri,
        artworkDescription = resolveArtworkDescription(artistName),
        artworkContent = {
            ArtistPicture(
                identity = artistIdentity,
                fallbackModel = artworkUri,
                contentDescription = resolveArtworkDescription(artistName),
                modifier = Modifier.fillMaxSize()
            )
        },
        actions = buildList {
            add(LibraryItemAction(
                label = resolveString(AppR.string.playlist_play),
                icon = Icons.Filled.PlayArrow,
                onClick = { onPlayClick(artistName, artistSongs) }
            ))
            add(LibraryItemAction(
                label = resolveString(AppR.string.playlist_shuffle),
                icon = Icons.Filled.Shuffle,
                onClick = { onShuffleClick(artistName, artistSongs) }
            ))
            add(LibraryItemAction(
                label = resolveString(AppR.string.playlist_play_next),
                icon = Icons.Filled.SkipNext,
                onClick = { onPlayNextClick(artistName, artistSongs) }
            ))
            add(LibraryItemAction(
                label = resolveString(AppR.string.playlist_add_to_queue),
                icon = Icons.AutoMirrored.Filled.QueueMusic,
                onClick = { onAddToQueueClick(artistName, artistSongs) }
            ))
            add(LibraryItemAction(
                label = resolveString(AppR.string.playlist_add_to_another_queue),
                icon = Icons.AutoMirrored.Filled.QueueMusic,
                onClick = { onAddToAnotherQueueClick(artistSongs) }
            ))
            add(LibraryItemAction(
                label = resolveString(AppR.string.playlist_play_in_new_queue),
                icon = Icons.Filled.PlayArrow,
                onClick = { onPlayInNewQueueClick(artistName, artistSongs) }
            ))
            add(LibraryItemAction(
                label = resolveString(AppR.string.library_song_add_to_playlist),
                icon = Icons.AutoMirrored.Filled.PlaylistAdd,
                onClick = { onAddToPlaylistClick(artistName, artistSongs) }
            ))
            if (artistIdentity.supportsCustomPicture) {
                add(LibraryItemAction(
                    label = resolveString(if (hasCustomPicture) AppR.string.library_artist_picture_change else AppR.string.library_artist_picture_set),
                    icon = Icons.Filled.Image,
                    onClick = { onChoosePicture(artistIdentity) }
                ))
                // Directly below choosing a picture from files, as in the picture's own menu.
                onFindPictureOnline?.let { find ->
                    add(LibraryItemAction(
                        label = resolveString(AppR.string.artist_picture_find_online),
                        icon = Icons.Filled.Search,
                        id = LibraryActionId.FIND_ARTIST_PICTURE_ONLINE,
                        onClick = find
                    ))
                }
            }
            // Also for Unknown Artist, whose folder artwork can still be described.
            onShowPictureInfo?.let { show ->
                add(LibraryItemAction(
                    label = resolveString(AppR.string.artist_picture_info),
                    icon = Icons.Outlined.Info,
                    id = LibraryActionId.ARTIST_PICTURE_INFO,
                    onClick = show
                ))
            }
            if (artistIdentity.supportsCustomPicture && hasCustomPicture) {
                add(LibraryItemAction(
                    label = resolveString(AppR.string.library_artist_picture_remove),
                    icon = Icons.Filled.Delete,
                    isDestructive = true,
                    onClick = { onRemovePicture(artistIdentity) }
                ))
            }
            homePinAction?.let(::add)
        }
    )
}
