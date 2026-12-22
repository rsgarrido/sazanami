package io.github.rsgarrido.sazanami.ui.library

import androidx.compose.ui.graphics.ImageBitmap
import io.github.rsgarrido.sazanami.R
import io.github.rsgarrido.sazanami.data.AlbumArtworkFixtures.identityOf
import io.github.rsgarrido.sazanami.data.AlbumArtworkFixtures.song
import io.github.rsgarrido.sazanami.data.AlbumArtworkSide
import io.github.rsgarrido.sazanami.online.OnlineRetryAfter
import io.github.rsgarrido.sazanami.online.albumartwork.OnlineAlbumArtworkCandidate
import io.github.rsgarrido.sazanami.online.albumartwork.OnlineAlbumArtworkDiscovery
import io.github.rsgarrido.sazanami.online.albumartwork.OnlineAlbumArtworkFixtures
import io.github.rsgarrido.sazanami.online.albumartwork.OnlineAlbumArtworkOrigin
import io.github.rsgarrido.sazanami.online.albumartwork.OnlineAlbumArtworkUnavailability
import io.github.rsgarrido.sazanami.online.albumartwork.OnlineAlbumArtworkWithholding
import io.github.rsgarrido.sazanami.online.albumartworkassignment.OnlineAlbumArtworkAcknowledgement
import io.github.rsgarrido.sazanami.online.albumartworkassignment.OnlineAlbumArtworkAssignmentProblem
import io.github.rsgarrido.sazanami.online.albumartworksearch.OnlineAlbumArtworkPreviewStatus
import io.github.rsgarrido.sazanami.online.albumartworksearch.OnlineAlbumArtworkSearchState
import io.github.rsgarrido.sazanami.online.albumartworksearch.OnlineAlbumArtworkSearchTarget
import io.github.rsgarrido.sazanami.online.albumartworksearch.OnlineAlbumArtworkSelection
import io.github.rsgarrido.sazanami.online.albumartworksearch.OnlineReleaseArtworkStatus
import io.github.rsgarrido.sazanami.online.albumartworksearch.OnlineReleaseSearchStatus
import io.github.rsgarrido.sazanami.online.albumartworkworkflow.OnlineAlbumArtworkImage
import io.github.rsgarrido.sazanami.online.albumartworkworkflow.OnlineAlbumArtworkImageStatus
import io.github.rsgarrido.sazanami.online.albumartworkworkflow.OnlineAlbumArtworkSaveStatus
import io.github.rsgarrido.sazanami.online.albumartworkworkflow.OnlineAlbumArtworkWorkflowState
import io.github.rsgarrido.sazanami.online.catalog.OnlineCatalogFailure
import io.github.rsgarrido.sazanami.online.catalog.OnlineCatalogFailureReason
import io.github.rsgarrido.sazanami.online.catalog.OnlineCatalogQueryProblem
import io.github.rsgarrido.sazanami.online.musicbrainz.MusicBrainzMedium
import io.github.rsgarrido.sazanami.online.musicbrainz.MusicBrainzRelease
import io.github.rsgarrido.sazanami.online.musicbrainz.MusicBrainzReleaseCandidate
import io.github.rsgarrido.sazanami.online.musicbrainz.MusicBrainzReleaseLabel
import io.github.rsgarrido.sazanami.online.musicbrainz.MusicBrainzReleaseSearchQuery
import java.util.Locale
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.mockito.Mockito.mock

/** What the online album artwork interface says, and where Back leads. */
class OnlineAlbumArtworkPresentationTest {
    private val origin = OnlineAlbumArtworkOrigin("synthetic", isSynthetic = true)
    private val release = MusicBrainzReleaseCandidate(OnlineAlbumArtworkFixtures.release(), 100)
    private val candidate = OnlineAlbumArtworkCandidate(OnlineAlbumArtworkFixtures.image(), origin)

    private fun state(
        preview: OnlineAlbumArtworkPreviewStatus? = null,
        releaseChosen: Boolean = preview != null,
        image: OnlineAlbumArtworkImageStatus = OnlineAlbumArtworkImageStatus.None,
        save: OnlineAlbumArtworkSaveStatus = OnlineAlbumArtworkSaveStatus.Idle
    ): OnlineAlbumArtworkWorkflowState {
        val target = OnlineAlbumArtworkSearchTarget(
            1L, identityOf(listOf(song(1, "Music/Artist/Album"))), MusicBrainzReleaseSearchQuery("Album", "Artist")
        )
        return OnlineAlbumArtworkWorkflowState(
            target = target,
            side = AlbumArtworkSide.FRONT,
            session = OnlineAlbumArtworkSearchState(
                origin = origin,
                target = target,
                selectedRelease = release.takeIf { releaseChosen },
                selection = preview?.let { OnlineAlbumArtworkSelection(candidate, candidate.largestSize, it) }
            ),
            image = image,
            save = save
        )
    }

    private fun failure(reason: OnlineCatalogFailureReason, retryAfterMillis: Long? = null) =
        OnlineCatalogFailure(reason, retryAfter = retryAfterMillis?.let(::OnlineRetryAfter))

    @Test fun backLeadsOneStepUpAndNeverInterruptsASave() {
        val loading = OnlineAlbumArtworkPreviewStatus.Loading
        assertEquals(OnlineAlbumArtworkBack.CLOSE, onlineAlbumArtworkBack(state()))
        assertEquals(OnlineAlbumArtworkBack.TO_RELEASES, onlineAlbumArtworkBack(state(releaseChosen = true)))
        assertEquals(OnlineAlbumArtworkBack.TO_ARTWORK, onlineAlbumArtworkBack(state(loading)))
        assertEquals(OnlineAlbumArtworkBack.STAY, onlineAlbumArtworkBack(state(loading, save = OnlineAlbumArtworkSaveStatus.Saving)))
        assertEquals(
            OnlineAlbumArtworkBack.CLOSE,
            onlineAlbumArtworkBack(state(loading, save = OnlineAlbumArtworkSaveStatus.Saved(AlbumArtworkSide.FRONT)))
        )
    }

    @Test fun searchOutcomesAreToldApart() {
        val results = OnlineReleaseSearchStatus.Results(listOf(release), totalCount = 1, truncated = false, skippedRecords = 0)
        assertEquals(
            ArtistPictureMessage.count(R.plurals.online_album_artwork_results, 1),
            releaseSearchMessage(results)
        )
        assertTrue(releaseSearchNotes(results).isEmpty())
        val partial = OnlineReleaseSearchStatus.Results(listOf(release), totalCount = 250, truncated = false, skippedRecords = 2)
        assertEquals(
            listOf(R.string.online_album_artwork_truncated, R.string.online_artist_picture_skipped),
            releaseSearchNotes(partial)
        )
        val messages = listOf(
            OnlineReleaseSearchStatus.Idle, OnlineReleaseSearchStatus.Searching, OnlineReleaseSearchStatus.NoResults(0),
            OnlineReleaseSearchStatus.Cancelled, OnlineReleaseSearchStatus.NotAuthorized, OnlineReleaseSearchStatus.Failed(null)
        ).map { releaseSearchMessage(it).res }
        assertEquals(messages.size, messages.distinct().size)
        assertEquals(
            R.string.online_album_artwork_problem_title,
            releaseSearchMessage(OnlineReleaseSearchStatus.InvalidQuery(OnlineCatalogQueryProblem.MISSING_SEARCH_TEXT)).res
        )
    }

    @Test fun everyFailureHasAMessageAndACooldownSaysHowLong() {
        OnlineCatalogFailureReason.entries.forEach { reason ->
            val message = albumArtworkFailureMessage(failure(reason))
            assertTrue("$reason", message.error && (message.res != 0 || message.plural != 0))
        }
        fun minutes(millis: Long) =
            albumArtworkFailureMessage(failure(OnlineCatalogFailureReason.RATE_LIMITED, millis)).quantity
        assertEquals(1, minutes(1L))
        assertEquals(2, minutes(60_001L))
        assertEquals("Never an unbounded wait", 60, minutes(10L * 60 * 60 * 1_000))
        assertEquals(
            R.string.online_artist_picture_cooldown,
            albumArtworkFailureMessage(failure(OnlineCatalogFailureReason.PROVIDER_COOLDOWN)).res
        )
        assertEquals(R.string.online_artist_picture_internal_failure, albumArtworkFailureMessage(null).res)
    }

    @Test fun missingArtworkAndWithheldImagesAreExplained() {
        val reasons = OnlineAlbumArtworkUnavailability.entries.map(::artworkUnavailabilityRes)
        assertEquals(reasons.size, reasons.distinct().size)
        val withheld = mapOf(
            OnlineAlbumArtworkWithholding.NO_SUPPORTED_SIZE to 1,
            OnlineAlbumArtworkWithholding.APPROVAL_PENDING to 2,
            OnlineAlbumArtworkWithholding.APPROVAL_UNKNOWN to 0
        )
        val expected = listOf(
            ArtistPictureMessage.count(R.plurals.online_album_artwork_withheld_pending, 2),
            ArtistPictureMessage.count(R.plurals.online_album_artwork_withheld_size, 1)
        )
        val found = OnlineAlbumArtworkDiscovery.Found(release.release, listOf(candidate), withheld, 0, false)
        val nothing = OnlineAlbumArtworkDiscovery.Unavailable(OnlineAlbumArtworkUnavailability.NOTHING_OFFERED, release.release, withheld)
        assertEquals(expected, withheldArtworkNotes(OnlineReleaseArtworkStatus.Found(found)))
        assertEquals("Also when nothing is offered", expected, withheldArtworkNotes(OnlineReleaseArtworkStatus.Unavailable(nothing)))
        assertTrue(withheldArtworkNotes(OnlineReleaseArtworkStatus.Loading).isEmpty())

        assertTrue(releaseArtworkCanRetry(OnlineReleaseArtworkStatus.Failed(null)))
        assertTrue(releaseArtworkCanRetry(OnlineReleaseArtworkStatus.Cancelled))
        assertFalse(releaseArtworkCanRetry(OnlineReleaseArtworkStatus.Unavailable(nothing)))
    }

    @Test fun aPreviewThatDidNotArriveSaysWhy() {
        val statuses = listOf(
            OnlineAlbumArtworkPreviewStatus.Loading, OnlineAlbumArtworkPreviewStatus.NotFound,
            OnlineAlbumArtworkPreviewStatus.Expired, OnlineAlbumArtworkPreviewStatus.Cancelled,
            OnlineAlbumArtworkPreviewStatus.NotAuthorized, OnlineAlbumArtworkPreviewStatus.Failed(null)
        )
        val messages = statuses.map { albumArtworkPreviewMessage(state(it))!!.res }
        assertEquals(messages.size, messages.distinct().size)
        assertNull(albumArtworkPreviewMessage(state()))
        assertTrue(albumArtworkPreviewIsBusy(state(OnlineAlbumArtworkPreviewStatus.Loading)))
        assertFalse(albumArtworkPreviewIsBusy(state(OnlineAlbumArtworkPreviewStatus.Expired)))
    }

    @Test fun onlyAPictureStillHeldCanBeReviewed() {
        val shown = OnlineAlbumArtworkImageStatus.Shown(OnlineAlbumArtworkImage(mock(ImageBitmap::class.java), 1, 1))
        listOf(OnlineAlbumArtworkPreviewStatus.Claimed, OnlineAlbumArtworkPreviewStatus.Expired).forEach { preview ->
            assertFalse(state(preview, image = shown).canReview)
        }
        // A failed save has used the preview up; it takes another download to try again.
        val failed = OnlineAlbumArtworkSaveStatus.NotSaved(OnlineAlbumArtworkAssignmentProblem.STORAGE_FAILED)
        assertTrue(state(OnlineAlbumArtworkPreviewStatus.Claimed, image = shown, save = failed).canDownloadAgain)
        assertFalse(state(OnlineAlbumArtworkPreviewStatus.Claimed, image = shown).canDownloadAgain)
    }

    @Test fun everySaveOutcomeAndAcknowledgementHasItsOwnText() {
        val problems = OnlineAlbumArtworkAssignmentProblem.entries.map(::albumArtworkNotSavedRes)
        assertEquals(problems.size, problems.distinct().size)
        val sides = AlbumArtworkSide.entries.map { albumArtworkSaveMessage(OnlineAlbumArtworkSaveStatus.Saved(it))!!.res }
        assertEquals(2, sides.distinct().size)
        AlbumArtworkSide.entries.forEach { side ->
            val texts = OnlineAlbumArtworkAcknowledgement.entries.map { albumArtworkAcknowledgementRes(it, side) }
            assertEquals(texts.size, texts.distinct().size)
        }
        assertNull(albumArtworkSaveMessage(OnlineAlbumArtworkSaveStatus.Idle))
    }

    // --- Editions -----------------------------------------------------------------------------------

    private fun edition(
        media: List<MusicBrainzMedium> = emptyList(),
        mediaCount: Int? = null,
        labels: List<MusicBrainzReleaseLabel> = emptyList(),
        country: String? = null
    ) = MusicBrainzRelease(
        id = OnlineAlbumArtworkFixtures.RELEASE, releaseGroupId = null, title = "Synthetic Tides", artistCredit = null, date = null,
        country = country, status = null, disambiguation = null, labels = labels, barcode = null, media = media,
        mediaCount = mediaCount, trackCount = null, artwork = null
    )

    @Test fun anEditionStatesOnlyWhatIsKnown() {
        assertTrue(releaseEditionDetails(edition()).isBare)
        assertFalse(releaseEditionDetails(edition(country = "JP")).isBare)
        val labels = listOf(
            MusicBrainzReleaseLabel("Synthetic Label", "SYN-1"), MusicBrainzReleaseLabel(null, "SYN-2"), MusicBrainzReleaseLabel(null, null)
        )
        assertEquals(listOf("Synthetic Label SYN-1", "SYN-2"), releaseEditionDetails(edition(labels = labels)).labels)
    }

    @Test fun mediaAreCountedByFormatOnlyWhenEveryOneIsKnown() {
        fun medium(format: String?) = MusicBrainzMedium(null, format, null)
        val known = releaseEditionDetails(edition(listOf(medium("CD"), medium("CD"), medium("DVD")), mediaCount = 3))
        assertEquals(listOf(ReleaseMediaGroup("CD", 2), ReleaseMediaGroup("DVD", 1)), known.media)
        assertNull(known.mediaCount)

        val partly = releaseEditionDetails(edition(listOf(medium("CD"), medium("CD"), medium(null)), mediaCount = 4))
        assertEquals("The formats are named without a count that could be wrong", listOf(ReleaseMediaGroup("CD", 1)), partly.media)
        assertEquals(4, partly.mediaCount)
    }

    @Test fun countriesAndStatusesAreLocalizedWhereTheyAreKnown() {
        assertEquals("Japan", releaseCountryName("JP", Locale.ENGLISH))
        assertEquals(R.string.online_album_artwork_country_worldwide, releaseAreaRes("XW"))
        assertEquals(R.string.online_album_artwork_country_europe, releaseAreaRes("xe"))
        assertNull(releaseAreaRes("JP"))
        assertEquals(R.string.online_album_artwork_status_official, releaseStatusRes("Official"))
        assertNull(releaseStatusRes("Withdrawn"))
    }
}
