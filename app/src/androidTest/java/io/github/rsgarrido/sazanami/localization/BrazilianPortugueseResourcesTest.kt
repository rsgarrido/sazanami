package io.github.rsgarrido.sazanami.localization

import android.content.Context
import android.content.res.Configuration
import android.content.res.Resources
import android.net.Uri
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import io.github.rsgarrido.sazanami.R
import io.github.rsgarrido.sazanami.data.PlaylistAdditionResult
import io.github.rsgarrido.sazanami.data.PlaylistDestinationAddition
import io.github.rsgarrido.sazanami.data.Song
import io.github.rsgarrido.sazanami.data.UNKNOWN_ARTIST_IDENTITY
import io.github.rsgarrido.sazanami.ui.library.buildLibraryAlbumGroups
import io.github.rsgarrido.sazanami.ui.library.buildLibraryArtistGroups
import io.github.rsgarrido.sazanami.ui.library.localizedName
import io.github.rsgarrido.sazanami.ui.library.localizedTitle
import io.github.rsgarrido.sazanami.ui.playlist.committedPlaylistAdditionMessage
import java.util.Locale
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class BrazilianPortugueseResourcesTest {
    @Test
    fun everydayAndBackgroundSurfacesResolvePortugueseResources() {
        val resources = localizedResources("pt-BR")
        assertEquals("Português (Brasil)", resources.getString(R.string.app_language_brazilian_portuguese))
        assertEquals("Português (Brasil)", localizedResources("es").getString(R.string.app_language_brazilian_portuguese))
        assertEquals("Início", resources.getString(R.string.navigation_home))
        assertEquals("Biblioteca", resources.getString(R.string.navigation_library))
        assertEquals("Tocar a seguir", resources.getString(R.string.playlist_play_next))
        assertEquals("Adicionar à fila", resources.getString(R.string.playlist_add_to_queue))
        assertEquals("Áudio externo", resources.getString(R.string.external_audio_title))
        assertEquals("Aparência do widget", resources.getString(R.string.widget_configure_title))
        assertEquals("Player compacto", resources.getString(R.string.widget_name))
        assertEquals("Player expandido", resources.getString(R.string.widget_expanded_player_name))
        assertEquals("Player com capa", resources.getString(R.string.widget_artwork_player_name))
        assertEquals("Músicas", resources.getString(R.string.auto_browse_songs))
        assertEquals("Aleatório ativado", resources.getString(R.string.auto_shuffle_on))
    }

    @Test
    fun playlistFeedbackUsesCommittedCountsAndPreservesThePlaylistName() {
        val resources = localizedResources("pt-BR")
        val one = PlaylistDestinationAddition(1L, "Acústico & Live", 1, 1)
        val two = PlaylistDestinationAddition(2L, "Mix", 1, 0)
        assertEquals(
            "1 música adicionada a “Acústico & Live”.",
            committedPlaylistAdditionMessage(resources, PlaylistAdditionResult.Committed(listOf(one)))
        )
        assertEquals(
            "1 música adicionada a 2 playlists.",
            committedPlaylistAdditionMessage(
                resources, PlaylistAdditionResult.Committed(listOf(one.copy(alreadyPresentCount = 0), two))
            )
        )
        assertEquals(
            "Todas as músicas selecionadas já estão nesta playlist.",
            committedPlaylistAdditionMessage(
                resources, PlaylistAdditionResult.Committed(listOf(one.copy(insertedCount = 0)))
            )
        )
        assertEquals(
            "Playlists selecionadas: 0",
            resources.getQuantityString(R.plurals.playlist_picker_selected_destinations, 0, 0)
        )
        assertEquals(
            "1.234 músicas selecionadas",
            resources.getQuantityString(R.plurals.onboarding_music_selected_songs, 1234, 1234)
        )
    }

    @Test
    fun unknownMetadataUsesEvidenceInsteadOfMatchingEnglishText() {
        val resources = localizedResources("pt-BR")
        val song = Song(
            id = 1, title = "Faixa", artist = "", album = "", trackNumber = 1, duration = 1000L,
            uri = Uri.parse("content://test/1"), filePath = "/music/song.flac",
            folderPath = "/music", albumArtUri = null
        )
        val named = song.copy(artist = "Unknown Artist", album = "Unknown Album")

        assertEquals("Artista desconhecido", buildLibraryArtistGroups(listOf(song)).single().localizedName(resources))
        assertEquals("Álbum desconhecido", buildLibraryAlbumGroups(listOf(song)).single().localizedTitle(resources))
        val namedArtist = buildLibraryArtistGroups(listOf(named)).single()
        assertEquals("Unknown Artist", namedArtist.localizedName(resources))
        assertEquals("Unknown Artist", namedArtist.copy(identity = UNKNOWN_ARTIST_IDENTITY).localizedName(resources))
        assertEquals("Unknown Album", buildLibraryAlbumGroups(listOf(named)).single().localizedTitle(resources))
    }

    private fun localizedResources(language: String): Resources {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val config = Configuration(context.resources.configuration)
        config.setLocale(Locale.forLanguageTag(language))
        return context.createConfigurationContext(config).resources
    }
}
