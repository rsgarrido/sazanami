package io.github.rsgarrido.sazanami.ui.library

import io.github.rsgarrido.sazanami.R
import io.github.rsgarrido.sazanami.data.ArtistPictureAssignment
import io.github.rsgarrido.sazanami.data.SavedArtistPictureProvenance
import io.github.rsgarrido.sazanami.data.SavedArtistPictureProvenanceFixtures.provenance
import io.github.rsgarrido.sazanami.online.artistpictureassignment.ArtistPictureAssignmentProblem
import io.github.rsgarrido.sazanami.online.artistpictureassignment.ExistingArtistPicture
import io.github.rsgarrido.sazanami.online.artistpictures.ArtistPictureFixtures.ARTIST
import io.github.rsgarrido.sazanami.online.artistpictures.ArtistPictureUnavailability
import io.github.rsgarrido.sazanami.online.artistpicturesearch.ArtistPicturePreviewStatus
import io.github.rsgarrido.sazanami.online.artistpicturesearch.ArtistPictureSaveStatus
import io.github.rsgarrido.sazanami.online.artistpicturesearch.ArtistPictureSearchFailure
import io.github.rsgarrido.sazanami.online.artistpicturesearch.ArtistPictureSearchFailureKind
import io.github.rsgarrido.sazanami.online.artistpicturesearch.ArtistSearchStatus
import io.github.rsgarrido.sazanami.online.catalog.OnlineCatalogQueryProblem
import io.github.rsgarrido.sazanami.online.musicbrainz.MusicBrainzArtistCandidate
import io.github.rsgarrido.sazanami.ui.lyrics.OnlineLyricsSearchLayout
import java.util.Locale
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class OnlineArtistPicturePresentationTest {
    private fun candidate(
        type: String? = "Person",
        country: String? = "GB",
        area: String? = null,
        begin: String? = null,
        end: String? = null,
        ended: Boolean = false,
        disambiguation: String? = null
    ) = MusicBrainzArtistCandidate(ARTIST, "Synthetic Artist", null, disambiguation, type, country, area, begin, end, ended, 90)

    @Test
    fun theSearchAlwaysSaysWhatHappens() {
        assertEquals(R.string.online_artist_picture_idle, artistSearchMessage(ArtistSearchStatus.Idle)?.res)
        assertEquals(R.string.online_artist_picture_searching, artistSearchMessage(ArtistSearchStatus.Searching(1))?.res)
        val results = artistSearchMessage(ArtistSearchStatus.Results(1, listOf(candidate(), candidate()), truncated = true, skippedRecords = 1))
        assertEquals(R.plurals.online_artist_picture_results, results?.plural)
        assertEquals(2, results?.quantity)
        assertEquals(
            listOf(R.string.online_artist_picture_truncated, R.string.online_artist_picture_skipped),
            artistSearchNotes(ArtistSearchStatus.Results(1, listOf(candidate()), truncated = true, skippedRecords = 1))
        )
        assertEquals(R.string.online_artist_picture_no_results, artistSearchMessage(ArtistSearchStatus.NoResults(1, 0))?.res)
        assertEquals(R.string.online_artist_picture_cancelled, artistSearchMessage(ArtistSearchStatus.Cancelled)?.res)
        val invalid = artistSearchMessage(ArtistSearchStatus.InvalidQuery(OnlineCatalogQueryProblem.TEXT_TOO_LONG))
        assertEquals(R.string.online_artist_picture_problem_too_long, invalid?.res)
        assertTrue(invalid!!.error)
        val notAuthorized = artistSearchMessage(ArtistSearchStatus.NotAuthorized)
        assertEquals(R.string.online_artist_picture_not_authorized, notAuthorized?.res)
        assertTrue(notAuthorized!!.error)
    }

    @Test
    fun cooldownsStateTheWaitWhenKnown() {
        val known = failureMessage(ArtistPictureSearchFailure(ArtistPictureSearchFailureKind.COOLDOWN, retryAfterMillis = 90_000L))
        assertEquals(R.plurals.online_artist_picture_cooldown_minutes, known.plural)
        assertEquals(2, known.quantity)
        assertEquals(1, failureMessage(ArtistPictureSearchFailure(ArtistPictureSearchFailureKind.COOLDOWN, 1L)).quantity)
        assertEquals(R.string.online_artist_picture_cooldown, failureMessage(ArtistPictureSearchFailure(ArtistPictureSearchFailureKind.COOLDOWN)).res)
        // Every failure has its own message and is shown as an error.
        val messages = ArtistPictureSearchFailureKind.entries
            .filter { it != ArtistPictureSearchFailureKind.COOLDOWN }
            .map { failureMessage(ArtistPictureSearchFailure(it)) }
        assertTrue(messages.all { it.error && it.res != 0 })
        assertEquals(messages.size, messages.map { it.res }.toSet().size)
    }

    @Test
    fun everyUnavailabilityAndSaveProblemIsExplained() {
        val unavailable = ArtistPictureUnavailability.entries.map(::unavailabilityRes)
        assertEquals(unavailable.size, unavailable.toSet().size)
        val notSaved = ArtistPictureAssignmentProblem.entries.map(::notSavedRes)
        assertTrue(notSaved.all { it != 0 })
        assertEquals(R.string.online_artist_picture_saved, saveMessage(ArtistPictureSaveStatus.Saved)?.res)
        assertEquals(R.string.online_artist_picture_saving, saveMessage(ArtistPictureSaveStatus.Saving)?.res)
        assertNull(saveMessage(ArtistPictureSaveStatus.Idle))
        assertTrue(saveMessage(ArtistPictureSaveStatus.NotSaved(ArtistPictureAssignmentProblem.EXISTING_PICTURE_CHANGED))!!.error)
    }

    @Test
    fun aPreviewThatDidNotLoadCanBeRetriedUnlessAuthorizationEnded() {
        assertTrue(previewCanRetry(ArtistPicturePreviewStatus.Cancelled))
        assertTrue(previewCanRetry(ArtistPicturePreviewStatus.Failed(ArtistPictureSearchFailure(ArtistPictureSearchFailureKind.OFFLINE))))
        assertFalse(previewCanRetry(ArtistPicturePreviewStatus.NotAuthorized))
        assertFalse(previewCanRetry(ArtistPicturePreviewStatus.NotFound))
        assertNull(previewMessage(ArtistPicturePreviewStatus.Ready(io.github.rsgarrido.sazanami.online.artistpicturesearch.ArtistPicturePreview("x", 1, 1))))
    }

    @Test
    fun theReplacementConfirmationNamesWhatIsReplacedAndThatNothingWasDownloaded() {
        assertEquals(
            listOf(R.string.online_artist_picture_replace_manual, R.string.online_artist_picture_replace_download),
            replacementLines(setOf(ExistingArtistPicture.MANUAL_PICTURE))
        )
        assertEquals(
            listOf(
                R.string.online_artist_picture_replace_online,
                R.string.online_artist_picture_replace_folder,
                R.string.online_artist_picture_replace_download
            ),
            replacementLines(setOf(ExistingArtistPicture.FOLDER_ARTWORK, ExistingArtistPicture.ONLINE_PICTURE))
        )
    }

    @Test
    fun sameNamedArtistsAreToldApart() {
        val details = artistCandidateDetails(
            candidate(type = "Group", country = "GB", area = "London", begin = "1990", end = "2001", disambiguation = "synthetic band"),
            Locale.ENGLISH
        )
        assertEquals("synthetic band", details.disambiguation)
        assertEquals(R.string.online_artist_picture_type_group, details.typeRes)
        assertEquals("London, United Kingdom", details.place)
        assertEquals(ArtistLifeSpan.Between("1990", "2001"), details.lifeSpan)

        assertEquals(ArtistLifeSpan.Since("1990"), artistCandidateDetails(candidate(begin = "1990"), Locale.ENGLISH).lifeSpan)
        assertEquals(ArtistLifeSpan.Ended, artistCandidateDetails(candidate(ended = true), Locale.ENGLISH).lifeSpan)
        assertNull(artistCandidateDetails(candidate(), Locale.ENGLISH).lifeSpan)
        // "Worldwide" and unknown codes are not shown as countries; unknown types are "Other".
        assertNull(artistCandidateDetails(candidate(country = "XW"), Locale.ENGLISH).place)
        assertEquals(R.string.online_artist_picture_type_other, artistCandidateDetails(candidate(type = "Unexpected"), Locale.ENGLISH).typeRes)
        assertNull(artistCandidateDetails(candidate(type = null), Locale.ENGLISH).typeRes)
        // Country names follow the interface language.
        assertEquals("Reino Unido", artistCandidateDetails(candidate(), Locale("es")).place)
    }

    @Test
    fun knownRestrictionsAndChangesAreLocalized() {
        assertEquals(R.string.online_artist_picture_restriction_personality, restrictionRes("personality"))
        assertNull(restrictionRes("unlisted"))
    }

    // --- Picture info ------------------------------------------------------------------------

    private val key = "artist_key"

    @Test
    fun pictureOriginsAreAlwaysToldApart() {
        assertEquals(ArtistPictureOrigin.None, ArtistPictureOrigin.of(null, hasFolderArtwork = false))
        assertEquals(ArtistPictureOrigin.FolderArtwork, ArtistPictureOrigin.of(null, hasFolderArtwork = true))
        val manual = ArtistPictureAssignment(key, "synthetic artist", "manual.image", 1L)
        // The artist's own picture is shown over folder artwork, and described as such.
        assertEquals(ArtistPictureOrigin.Manual, ArtistPictureOrigin.of(manual, hasFolderArtwork = true))
        val online = ArtistPictureOrigin.of(manual.copy(provenance = provenance()), hasFolderArtwork = false)
        assertTrue(online is ArtistPictureOrigin.Online)
        assertFalse((online as ArtistPictureOrigin.Online).attribution.isSynthetic)
    }

    @Test
    fun anOnlinePictureWithUnreadableProvenanceIsNeverShownAsManual() {
        val unreadable = ArtistPictureAssignment(key, "synthetic artist", "online.image", 1L, provenance = null, hasUnreadableProvenance = true)
        assertEquals(ArtistPictureOrigin.OnlineUnreadable, ArtistPictureOrigin.of(unreadable, hasFolderArtwork = false))
        assertEquals(ArtistPictureOrigin.OnlineUnreadable, ArtistPictureOrigin.of(unreadable, hasFolderArtwork = true))
    }

    @Test
    fun aSyntheticSavedPictureIsMarkedAndHasNoLinks() {
        val synthetic = provenance().copy(sourceId = SavedArtistPictureProvenance.SOURCE_SYNTHETIC)
        val origin = ArtistPictureOrigin.of(
            ArtistPictureAssignment(key, "synthetic artist", "online.image", 1L, provenance = synthetic),
            hasFolderArtwork = false
        ) as ArtistPictureOrigin.Online
        assertTrue(origin.attribution.isSynthetic)
        assertNull(origin.attribution.sourceUrl)
        assertNull(origin.attribution.licenseUrl)
    }

    @Test
    fun theDevelopmentNoticeIsShownOncePerScreen() {
        // Any resource id: the notice itself exists only in debug builds.
        val notice = R.string.online_artist_picture_title
        // Side by side, the artists pane carries the notice; the detail pane does not repeat it.
        assertNull(detailPaneNoticeRes(notice, OnlineLyricsSearchLayout.EXPANDED))
        // Alone on screen, the pictures or inspection pane keeps it.
        assertEquals(notice, detailPaneNoticeRes(notice, OnlineLyricsSearchLayout.COMPACT))
        assertEquals(notice, detailPaneNoticeRes(notice, OnlineLyricsSearchLayout.MEDIUM))
        // A real source has no notice anywhere.
        OnlineLyricsSearchLayout.entries.forEach { layout -> assertNull(detailPaneNoticeRes(null, layout)) }
    }
}
