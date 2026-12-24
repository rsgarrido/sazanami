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
import io.github.rsgarrido.sazanami.data.TagEditorOutcome
import io.github.rsgarrido.sazanami.data.TagEditorResult
import io.github.rsgarrido.sazanami.data.UNKNOWN_ARTIST_IDENTITY
import io.github.rsgarrido.sazanami.player.equalizer.EqualizerBuiltInPresetId
import io.github.rsgarrido.sazanami.player.equalizer.EqualizerPreferencesState
import io.github.rsgarrido.sazanami.player.equalizer.EqualizerPresetMatch
import io.github.rsgarrido.sazanami.ui.equalizer.EqualizerScreenState
import io.github.rsgarrido.sazanami.ui.equalizer.localizedSettingsSummary
import io.github.rsgarrido.sazanami.ui.library.buildLibraryAlbumGroups
import io.github.rsgarrido.sazanami.ui.library.buildLibraryArtistGroups
import io.github.rsgarrido.sazanami.ui.library.localizedName
import io.github.rsgarrido.sazanami.ui.library.localizedTitle
import io.github.rsgarrido.sazanami.ui.playlist.committedPlaylistAdditionMessage
import io.github.rsgarrido.sazanami.ui.tageditor.localizedMessage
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
            "Todas as músicas selecionadas já estão em 1 playlist.",
            committedPlaylistAdditionMessage(
                resources, PlaylistAdditionResult.Committed(listOf(one.copy(insertedCount = 0)))
            )
        )
        assertEquals(
            "Todas as músicas selecionadas já estão nas 2 playlists escolhidas.",
            committedPlaylistAdditionMessage(
                resources, PlaylistAdditionResult.Committed(listOf(one.copy(insertedCount = 0), two.copy(insertedCount = 0)))
            )
        )
        assertEquals("Adicionar a playlists", resources.getString(R.string.playlist_picker_confirm_empty))
        assertEquals("Adicionar a 1 playlist",
            resources.getQuantityString(R.plurals.playlist_picker_confirm_destinations, 1, 1))
        assertEquals("Adicionar a 2 playlists",
            resources.getQuantityString(R.plurals.playlist_picker_confirm_destinations, 2, 2))
        assertEquals(
            "Playlists selecionadas: 0",
            resources.getQuantityString(R.plurals.playlist_picker_selected_destinations, 0, 0)
        )
        assertEquals(
            "1.234 músicas selecionadas",
            resources.getQuantityString(R.plurals.onboarding_music_selected_songs, 1234, 1234)
        )
        assertEquals(
            "1.000.000 músicas selecionadas",
            resources.getQuantityString(R.plurals.onboarding_music_selected_songs, 1_000_000, 1_000_000)
        )
    }

    @Test
    fun historyLinkFeedbackUsesTheCountAndKeepsASeparateEmptyResult() {
        val resources = localizedResources("pt-BR")
        assertEquals("Nenhum histórico selecionado foi alterado.",
            resources.getString(R.string.history_match_batch_no_change))
        assertEquals("1 histórico vinculado. As Estatísticas vão combiná-lo com o da faixa local.",
            resources.getQuantityString(R.plurals.history_match_linked_result, 1, 1))
        assertEquals("2 históricos vinculados. As Estatísticas vão combiná-los com o da faixa local.",
            resources.getQuantityString(R.plurals.history_match_linked_result, 2, 2))
    }

    @Test
    fun emptyLibraryAndFolderSummariesUseNaturalCountLabels() {
        val resources = localizedResources("pt-BR")
        assertEquals("Músicas na biblioteca: 0",
            resources.getQuantityString(R.plurals.settings_library_song_count, 0, 0))
        assertEquals("Subpastas: 0", resources.getQuantityString(R.plurals.library_folder_child_count, 0, 0))
        assertEquals("Playlist · Músicas: 0",
            resources.getQuantityString(R.plurals.library_search_playlist_subtitle, 0, 0))
        assertEquals("Pastas excluídas: 3 · Origens: 0",
            resources.getQuantityString(R.plurals.settings_all_except_folder_sources, 0, 3, 0))
    }

    @Test
    fun advancedSurfacesAndSettingsSummaryResolveBrazilianPortuguese() {
        val resources = localizedResources("pt-BR")
        val expected = mapOf(
            R.string.eq_mode_parametric to "Paramétrico",
            R.string.eq_preamp to "Pré-amplificação",
            R.string.eq_automatic_headroom to "Margem de segurança automática",
            R.string.settings_crossfade to "Transição gradual",
            R.string.usb_settings_preparing to "Preparando USB direto…",
            R.string.usb_diagnostics_copy to "Copiar relatório de áudio USB",
            R.string.lyrics_editor_title to "Editor de letras",
            R.string.history_match_title to "Vincular faixas importadas",
            R.string.history_import_title to "Importar histórico de reprodução",
            R.string.default_player_editor_title to "Personalizar player",
            R.string.backup_restore_confirm_title to "Restaurar backup?"
        )
        expected.forEach { (id, text) -> assertEquals(text, resources.getString(id)) }
        val state = EqualizerScreenState(
            editablePreferences = EqualizerPreferencesState(enabled = true, limiterEnabled = true),
            presetMatch = EqualizerPresetMatch("Bass Lift", builtInId = EqualizerBuiltInPresetId.BASS_LIFT)
        )
        assertEquals("Gráfico · Reforço de graves · Limitador", state.localizedSettingsSummary(resources))
        val userPreset = state.copy(presetMatch = EqualizerPresetMatch("Bass Lift", userPresetId = "custom"))
        assertEquals("Gráfico · Bass Lift · Limitador", userPreset.localizedSettingsSummary(resources))
        assertEquals(
            "1.234 quadros (1,25 ms) / 2,5 ms",
            resources.getQuantityString(R.plurals.diag_limiter_lookahead_release_value, 1234, 1234, 1.25, 2.5)
        )
    }

    @Test
    fun metadataOutcomePresentationLocalizesFailuresWithoutChangingPayloads() {
        val resources = localizedResources("pt-BR")
        val expected = mapOf(
            TagEditorOutcome.SAVED to "Tags salvas.",
            TagEditorOutcome.ARTWORK_UNREADABLE to "Não foi possível ler a capa selecionada.",
            TagEditorOutcome.ARTWORK_EXISTING_UNREADABLE to
                "Não é possível ler uma parte dos metadados deste arquivo, que pode incluir uma imagem, e ela poderia ser perdida, " +
                "então nada foi salvo. O arquivo de música não foi alterado.",
            TagEditorOutcome.PERMISSION_DENIED to "A permissão para gravar foi negada.",
            TagEditorOutcome.FILE_MISSING to "Não foi possível encontrar o arquivo de áudio.",
            TagEditorOutcome.WRITE_FAILED to "Não foi possível salvar as alterações neste arquivo de áudio."
        )
        expected.forEach { (outcome, text) ->
            assertEquals(text, TagEditorResult(outcome).localizedMessage(resources))
        }
        assertEquals(
            "A edição de tags não está disponível para arquivos .xyz.",
            TagEditorResult(TagEditorOutcome.UNSUPPORTED_FORMAT, "xyz").localizedMessage(resources)
        )
        assertEquals(
            "Este arquivo tem a extensão .mp3, mas o conteúdo é MP4, então nada foi salvo. " +
                "O arquivo de música não foi alterado nem renomeado.",
            TagEditorResult(TagEditorOutcome.EXTENSION_MISMATCH, "mp3", "MP4").localizedMessage(resources)
        )
        assertEquals(
            "Não foi possível definir a imagem do artista.",
            resources.getString(R.string.library_artist_picture_set_failed)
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
