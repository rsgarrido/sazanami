package io.github.rsgarrido.sazanami.ui.library

import android.content.res.Resources
import io.github.rsgarrido.sazanami.R

internal fun LibraryAlbumGroup.localizedTitle(resources: Resources): String =
    if (songs.firstOrNull()?.album?.isBlank() == true) {
        resources.getString(R.string.library_song_unknown_album)
    } else {
        title
    }

internal fun LibraryArtistGroup.localizedName(resources: Resources): String =
    // Older selections can carry the unknown identity when the display name matched a sentinel.
    if (identity.isUnknown && songs.isNotEmpty() && songs.all { it.artist.isBlank() }) {
        resources.getString(R.string.library_song_unknown_artist)
    } else {
        name
    }
