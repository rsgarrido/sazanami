package io.github.rsgarrido.sazanami.ui.library

import androidx.compose.material3.MaterialTheme
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import io.github.rsgarrido.sazanami.R
import io.github.rsgarrido.sazanami.data.AlbumArtworkSide
import io.github.rsgarrido.sazanami.data.SavedAlbumArtworkProvenance
import io.github.rsgarrido.sazanami.testing.EnglishComposeTestActivity
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test

/** Artwork info from locally stored provenance alone: no online feature is composed here. */
class AlbumArtworkInfoDialogTest {
    @get:Rule val compose = createAndroidComposeRule<EnglishComposeTestActivity>()

    private fun text(id: Int, vararg args: Any) = compose.activity.getString(id, *args)

    private val real = SavedAlbumArtworkProvenance(
        sourceId = SavedAlbumArtworkProvenance.SOURCE_MUSICBRAINZ_COVER_ART,
        musicBrainzReleaseId = "11111111-2222-4333-8444-555555555555",
        imageId = "10000000001",
        reportedTypes = listOf("Front", "Spine", "Hologram"),
        communityApproved = true,
        comment = "Made-up scan",
        requestedSizePixels = 1_200,
        retrievedMediaType = "image/jpeg",
        retrievedWidth = 1_200,
        retrievedHeight = 1_190,
        acquiredAtEpochMillis = 1_700_000_000_000L
    )
    private val synthetic = real.copy(
        sourceId = SavedAlbumArtworkProvenance.SOURCE_SYNTHETIC,
        musicBrainzReleaseId = "00000000-0000-4000-9000-000000000001"
    )
    private val opened = mutableListOf<String>()

    private fun show(provenance: SavedAlbumArtworkProvenance?) = compose.setContent {
        MaterialTheme { AlbumArtworkInfoDialog(AlbumArtworkSide.FRONT, provenance, onOpenLink = { opened += it }, onDismiss = {}) }
    }

    private fun assertShown(value: String) = compose.onNodeWithText(value).performScrollTo().assertIsDisplayed()

    @Test fun realArtworkShowsWhatWasRecordedAndLinksOnlyOnRequest() {
        show(real)
        assertShown(text(R.string.album_artwork_info_online))
        assertShown(text(R.string.album_artwork_info_types, "Front, Spine, Hologram"))
        assertShown(text(R.string.album_artwork_info_comment, "Made-up scan"))
        assertShown(text(R.string.album_artwork_info_downloaded, "JPEG", 1_200, 1_190))
        // The community's acceptance is never presented as a permission.
        assertShown(text(R.string.album_artwork_info_approved))
        assertShown(text(R.string.album_artwork_info_rights))
        compose.runOnIdle { assertEquals(emptyList<String>(), opened) }
        compose.onNodeWithText(text(R.string.album_artwork_info_open_release)).performScrollTo().performClick()
        compose.runOnIdle { assertEquals(listOf("https://musicbrainz.org/release/${real.musicBrainzReleaseId}"), opened) }
    }

    @Test fun syntheticArtworkIsMarkedAndHasNoLinks() {
        show(synthetic)
        assertShown(text(R.string.album_artwork_info_synthetic))
        compose.onNodeWithText(text(R.string.album_artwork_info_online)).assertDoesNotExist()
        compose.onNodeWithText(text(R.string.album_artwork_info_approved)).assertDoesNotExist()
        compose.onNodeWithText(text(R.string.album_artwork_info_open_release)).assertDoesNotExist()
        compose.onNodeWithText(text(R.string.album_artwork_info_open_artwork)).assertDoesNotExist()
    }

    @Test fun unreadableInformationIsStatedAsSuch() {
        show(null)
        assertShown(text(R.string.album_artwork_info_unreadable))
    }
}
