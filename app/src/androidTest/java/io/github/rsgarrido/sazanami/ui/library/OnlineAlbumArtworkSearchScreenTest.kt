package io.github.rsgarrido.sazanami.ui.library

import android.graphics.Bitmap
import android.net.Uri
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.test.SemanticsNodeInteraction
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertIsOff
import androidx.compose.ui.test.assertIsOn
import androidx.compose.ui.test.assertTextContains
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performScrollToNode
import androidx.compose.ui.test.performTextReplacement
import androidx.compose.ui.unit.Density
import androidx.test.espresso.Espresso
import io.github.rsgarrido.sazanami.R
import io.github.rsgarrido.sazanami.data.AlbumArtworkAssignment
import io.github.rsgarrido.sazanami.data.AlbumArtworkBaseline
import io.github.rsgarrido.sazanami.data.AlbumArtworkDescriptor
import io.github.rsgarrido.sazanami.data.AlbumArtworkIdentities
import io.github.rsgarrido.sazanami.data.AlbumArtworkIdentity
import io.github.rsgarrido.sazanami.data.AlbumArtworkReviewState
import io.github.rsgarrido.sazanami.data.AlbumArtworkSide
import io.github.rsgarrido.sazanami.data.AudioFileRevision
import io.github.rsgarrido.sazanami.data.FrontArtworkEmbedResult
import io.github.rsgarrido.sazanami.data.SavedAlbumArtworkProvenance
import io.github.rsgarrido.sazanami.data.Song
import io.github.rsgarrido.sazanami.online.OnlineAuthorizationTicket
import io.github.rsgarrido.sazanami.online.OnlineDownloadStaging
import io.github.rsgarrido.sazanami.online.OnlineFeature
import io.github.rsgarrido.sazanami.online.OnlineStagedFile
import io.github.rsgarrido.sazanami.online.albumartwork.OnlineAlbumArtworkCandidate
import io.github.rsgarrido.sazanami.online.albumartwork.OnlineAlbumArtworkDiscovery
import io.github.rsgarrido.sazanami.online.albumartwork.OnlineAlbumArtworkOrigin
import io.github.rsgarrido.sazanami.online.albumartwork.OnlineAlbumArtworkPreview
import io.github.rsgarrido.sazanami.online.albumartwork.OnlineAlbumArtworkWithholding
import io.github.rsgarrido.sazanami.online.albumartworkassignment.OnlineAlbumArtworkAcknowledgement
import io.github.rsgarrido.sazanami.online.albumartworkassignment.OnlineAlbumArtworkReview
import io.github.rsgarrido.sazanami.online.albumartworkembedding.OnlineAlbumArtworkEmbeddingAcknowledgement
import io.github.rsgarrido.sazanami.online.albumartworkembedding.OnlineAlbumArtworkEmbeddingOutcome
import io.github.rsgarrido.sazanami.online.albumartworkembedding.OnlineAlbumArtworkEmbeddingProblem
import io.github.rsgarrido.sazanami.online.albumartworkembedding.OnlineAlbumArtworkEmbeddingReview
import io.github.rsgarrido.sazanami.online.albumartworkembedding.OnlineAlbumArtworkEmbeddingTrack
import io.github.rsgarrido.sazanami.online.albumartworkembedding.OnlineAlbumArtworkTrackObstacle
import io.github.rsgarrido.sazanami.online.albumartworkembedding.OnlineAlbumArtworkTrackResult
import io.github.rsgarrido.sazanami.online.albumartworksearch.OnlineAlbumArtworkPreviewStatus
import io.github.rsgarrido.sazanami.online.albumartworksearch.OnlineAlbumArtworkSearchState
import io.github.rsgarrido.sazanami.online.albumartworksearch.OnlineAlbumArtworkSearchTarget
import io.github.rsgarrido.sazanami.online.albumartworksearch.OnlineAlbumArtworkSelection
import io.github.rsgarrido.sazanami.online.albumartworksearch.OnlineReleaseArtworkStatus
import io.github.rsgarrido.sazanami.online.albumartworksearch.OnlineReleaseSearchStatus
import io.github.rsgarrido.sazanami.online.albumartworkworkflow.OnlineAlbumArtworkClosedEmbedding
import io.github.rsgarrido.sazanami.online.albumartworkworkflow.OnlineAlbumArtworkEmbedStatus
import io.github.rsgarrido.sazanami.online.albumartworkworkflow.OnlineAlbumArtworkImage
import io.github.rsgarrido.sazanami.online.albumartworkworkflow.OnlineAlbumArtworkImageStatus
import io.github.rsgarrido.sazanami.online.albumartworkworkflow.OnlineAlbumArtworkSaveStatus
import io.github.rsgarrido.sazanami.online.albumartworkworkflow.OnlineAlbumArtworkWorkflowState
import io.github.rsgarrido.sazanami.online.catalog.MusicBrainzId
import io.github.rsgarrido.sazanami.online.coverart.CoverArtDownload
import io.github.rsgarrido.sazanami.online.coverart.CoverArtImage
import io.github.rsgarrido.sazanami.online.coverart.CoverArtImageId
import io.github.rsgarrido.sazanami.online.coverart.CoverArtSize
import io.github.rsgarrido.sazanami.online.images.OnlineImageFacts
import io.github.rsgarrido.sazanami.online.images.OnlineImageFormat
import io.github.rsgarrido.sazanami.online.musicbrainz.MusicBrainzMedium
import io.github.rsgarrido.sazanami.online.musicbrainz.MusicBrainzRelease
import io.github.rsgarrido.sazanami.online.musicbrainz.MusicBrainzReleaseCandidate
import io.github.rsgarrido.sazanami.online.musicbrainz.MusicBrainzReleaseLabel
import io.github.rsgarrido.sazanami.online.musicbrainz.MusicBrainzReleaseSearchQuery
import io.github.rsgarrido.sazanami.testing.EnglishComposeTestActivity
import io.github.rsgarrido.sazanami.ui.lyrics.OnlineLyricsSearchLayout
import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test

/** The online album artwork search as shown: every state is given, and nothing is requested. */
class OnlineAlbumArtworkSearchScreenTest {
    @get:Rule val compose = createAndroidComposeRule<EnglishComposeTestActivity>()

    private fun text(id: Int, vararg args: Any) = compose.activity.getString(id, *args)

    private val origin = OnlineAlbumArtworkOrigin(SavedAlbumArtworkProvenance.SOURCE_SYNTHETIC, isSynthetic = true)
    private val firstId = MusicBrainzId.parse("00000000-0000-4000-9000-000000000001")!!
    private val secondId = MusicBrainzId.parse("00000000-0000-4000-9000-000000000002")!!
    private val album = AlbumArtworkIdentity(
        AlbumArtworkIdentities.ownerKeyFor(listOf("rel:external_primary|Music/Album")),
        AlbumArtworkDescriptor(
            identityVersion = AlbumArtworkIdentities.CURRENT_VERSION,
            displayTitle = "Synthetic Tides",
            displayArtist = "Synthetic Artist",
            normalizedTitle = "synthetic tides",
            normalizedAlbumArtist = "synthetic artist",
            folderLocations = listOf("rel:external_primary|Music/Album"),
            contentFingerprint = null
        )
    )
    private val target = OnlineAlbumArtworkSearchTarget(1L, album, MusicBrainzReleaseSearchQuery("Synthetic Tides", "Synthetic Artist"))

    private fun release(id: MusicBrainzId, detailed: Boolean) = MusicBrainzReleaseCandidate(
        MusicBrainzRelease(
            id = id, releaseGroupId = null, title = "Synthetic Tides", artistCredit = null,
            date = "2001-05".takeIf { detailed }, country = "JP".takeIf { detailed }, status = "Official".takeIf { detailed },
            disambiguation = "synthetic edition".takeIf { detailed },
            labels = if (detailed) listOf(MusicBrainzReleaseLabel("Synthetic Label", "SYN-1")) else emptyList(),
            barcode = null,
            media = if (detailed) listOf(MusicBrainzMedium(1, "CD", 12), MusicBrainzMedium(2, "CD", 9)) else emptyList(),
            mediaCount = if (detailed) 2 else null, trackCount = if (detailed) 21 else null, artwork = null
        ),
        100
    )

    private fun image(number: Int, vararg types: String) = OnlineAlbumArtworkCandidate(
        CoverArtImage(
            firstId, CoverArtImageId.parse(number.toString())!!, types.toList(), null, null, true, null, setOf(CoverArtSize.SMALL)
        ),
        origin
    )

    private val calls = mutableListOf<String>()
    private val actions = OnlineAlbumArtworkSearchActions(
        onClose = { calls += "close" },
        onSearch = { title, artist -> calls += "search:$title|$artist" },
        onCancelSearch = { calls += "cancel" },
        onSelectRelease = { calls += "release:${it.value}" },
        onBackToReleases = { calls += "toReleases" },
        onSelectArtwork = { calls += "image:${it.value}" },
        onBackToArtwork = { calls += "toArtwork" },
        onReview = { calls += "review" },
        onAcknowledge = { _, acknowledgement, accepted -> calls += "accept:$acknowledgement:$accepted" },
        onConfirm = { calls += "confirm" },
        onDismissReview = { calls += "dismiss" },
        onReviewEmbedding = { calls += "reviewEmbedding" },
        onChooseTracks = { _, chosen -> calls += "tracks:${chosen.size}" },
        onAcknowledgeEmbedding = { _, acknowledgement, accepted -> calls += "acceptEmbedding:$acknowledgement:$accepted" },
        onConfirmEmbedding = { calls += "confirmEmbedding" },
        onCancelEmbedding = { calls += "stopEmbedding" },
        onDismissEmbedding = { calls += "dismissEmbedding" }
    )

    private fun expectCalls(vararg expected: String) = compose.runOnIdle { assertEquals(expected.toList(), calls) }

    private fun state(
        search: OnlineReleaseSearchStatus = OnlineReleaseSearchStatus.Idle,
        artwork: OnlineReleaseArtworkStatus = OnlineReleaseArtworkStatus.None,
        selection: OnlineAlbumArtworkSelection? = null,
        image: OnlineAlbumArtworkImageStatus = OnlineAlbumArtworkImageStatus.None,
        save: OnlineAlbumArtworkSaveStatus = OnlineAlbumArtworkSaveStatus.Idle,
        side: AlbumArtworkSide = AlbumArtworkSide.FRONT
    ) = OnlineAlbumArtworkWorkflowState(
        target, side,
        OnlineAlbumArtworkSearchState(
            origin, target, search,
            selectedRelease = release(firstId, detailed = true).takeIf { artwork !is OnlineReleaseArtworkStatus.None },
            artwork = artwork, selection = selection
        ),
        image, save
    )

    private val results = OnlineReleaseSearchStatus.Results(
        listOf(release(firstId, detailed = true), release(secondId, detailed = false)), totalCount = 2, truncated = false, skippedRecords = 0
    )
    private val artwork = OnlineReleaseArtworkStatus.Found(
        OnlineAlbumArtworkDiscovery.Found(
            release(firstId, detailed = true).release,
            listOf(image(1, "Front"), image(2, "Back")),
            withheld = mapOf(OnlineAlbumArtworkWithholding.APPROVAL_PENDING to 1),
            skippedRecords = 0,
            truncated = false
        )
    )

    /** A preview that was downloaded, without a real file: only its facts are shown. */
    private fun preview(candidate: OnlineAlbumArtworkCandidate): OnlineAlbumArtworkPreview {
        val ticket = OnlineAuthorizationTicket(OnlineFeature.ALBUM_ARTWORK, Any(), 1L, 1L)
        val directory = File(compose.activity.cacheDir, "album_artwork_screen_test")
        val staged = OnlineStagedFile(OnlineDownloadStaging(directory, { true }), "none", File(directory, "none"), 1L, "image/png", ticket, 0L)
        return OnlineAlbumArtworkPreview(
            CoverArtDownload(staged, candidate.image, CoverArtSize.SMALL, OnlineImageFacts(OnlineImageFormat.PNG, 500, 250, 1L, "0")),
            candidate, 1_700_000_000_000L
        )
    }

    private fun previewing(
        width: Int = 200,
        height: Int = 100,
        save: OnlineAlbumArtworkSaveStatus = OnlineAlbumArtworkSaveStatus.Idle
    ): OnlineAlbumArtworkWorkflowState {
        val chosen = image(1, "Front")
        return state(
            results, artwork,
            OnlineAlbumArtworkSelection(chosen, CoverArtSize.SMALL, OnlineAlbumArtworkPreviewStatus.Ready(preview(chosen))),
            OnlineAlbumArtworkImageStatus.Shown(
                OnlineAlbumArtworkImage(Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888).asImageBitmap(), width, height)
            ),
            save
        )
    }

    private fun show(
        state: OnlineAlbumArtworkWorkflowState,
        layout: OnlineLyricsSearchLayout = OnlineLyricsSearchLayout.COMPACT,
        notice: Int? = null,
        fontScale: Float = 1f
    ) = compose.setContent {
        val density = LocalDensity.current
        CompositionLocalProvider(LocalDensity provides Density(density.density, fontScale)) {
            MaterialTheme {
                OnlineAlbumArtworkSearchContent(state, "Synthetic Tides", "Synthetic Artist", layout, notice, actions)
            }
        }
    }

    /** An item of one of the lists, which composes only what is on screen. */
    private fun listed(list: String, item: String): SemanticsNodeInteraction {
        compose.onNodeWithTag(list).performScrollToNode(hasTestTag(item))
        return compose.onNodeWithTag(item)
    }

    // --- Search -------------------------------------------------------------------------------------

    @Test fun theAlbumIsSuggestedEditableAndSearchedOnlyWhenAsked() {
        show(state())
        compose.onNodeWithTag(OnlineAlbumArtworkArtistFieldTag).assertTextContains("Synthetic Artist")
        compose.onNodeWithTag(OnlineAlbumArtworkTitleFieldTag).assertTextContains("Synthetic Tides")
        expectCalls()
        compose.onNodeWithTag(OnlineAlbumArtworkTitleFieldTag).performTextReplacement("Edited")
        compose.onNodeWithTag(OnlineAlbumArtworkArtistFieldTag).performTextReplacement("")
        compose.onNodeWithTag(OnlineAlbumArtworkSearchButtonTag).performClick()
        expectCalls("search:Edited|null")
    }

    @Test fun editionsAreToldApartAndChosenOnlyByTheUser() {
        show(state(results))
        listed(OnlineAlbumArtworkReleasesTag, onlineAlbumArtworkReleaseTag(0))
        compose.onNodeWithText("2001-05 · Japan · Official", useUnmergedTree = true).assertExists()
        compose.onNodeWithText("2 × CD · 21 tracks", useUnmergedTree = true).assertExists()
        compose.onNodeWithText(text(R.string.online_album_artwork_release_label, "Synthetic Label SYN-1"), useUnmergedTree = true).assertExists()
        expectCalls()
        listed(OnlineAlbumArtworkReleasesTag, onlineAlbumArtworkReleaseTag(1))
            .assertTextContains(text(R.string.online_album_artwork_release_no_details)).performClick()
        expectCalls("release:${secondId.value}")
    }

    @Test fun aSearchInProgressCanBeCancelled() {
        show(state(OnlineReleaseSearchStatus.Searching))
        compose.onNodeWithTag(OnlineAlbumArtworkSearchButtonTag).assertDoesNotExist()
        compose.onNodeWithText(text(R.string.online_artist_picture_cancel_search)).performClick()
        expectCalls("cancel")
    }

    // --- Artwork and preview ---------------------------------------------------------------------------

    @Test fun offeredImagesAreDescribedInTextAndWithheldOnesExplained() {
        show(state(results, artwork))
        listed(OnlineAlbumArtworkArtworkTag, onlineAlbumArtworkCandidateTag(1))
            .assertTextContains(text(R.string.online_album_artwork_not_reported_front))
        val withheld = compose.activity.resources.getQuantityString(R.plurals.online_album_artwork_withheld_pending, 1, 1)
        compose.onNodeWithTag(OnlineAlbumArtworkArtworkTag).performScrollToNode(hasText(withheld))
        compose.onNodeWithText(withheld).assertIsDisplayed()
        compose.onNodeWithTag(OnlineAlbumArtworkPreviewImageTag).assertDoesNotExist()
        expectCalls()
        listed(OnlineAlbumArtworkArtworkTag, onlineAlbumArtworkCandidateTag(0)).performClick()
        expectCalls("image:1")
    }

    @Test fun aWideImageIsShownWholeInItsOwnShape() {
        show(previewing(width = 200, height = 100))
        val bounds = compose.onNodeWithTag(OnlineAlbumArtworkPreviewImageTag).assertIsDisplayed().getUnclippedBoundsInRoot()
        val ratio = (bounds.right - bounds.left) / (bounds.bottom - bounds.top)
        assertEquals(2f, ratio, 0.05f)
        compose.onNodeWithTag(OnlineAlbumArtworkSaveTag).performScrollTo().assertIsEnabled().performClick()
        expectCalls("review")
    }

    @Test fun anImageThatCannotBeDisplayedCannotBeSaved() {
        show(previewing().copy(image = OnlineAlbumArtworkImageStatus.Unreadable))
        compose.onNodeWithText(text(R.string.online_album_artwork_preview_unreadable)).performScrollTo().assertIsDisplayed()
        compose.onNodeWithTag(OnlineAlbumArtworkSaveTag).performScrollTo().assertIsNotEnabled()
    }

    @Test fun anExpiredPreviewIsDownloadedAgainOnlyWhenAsked() {
        val chosen = image(1, "Front")
        show(state(results, artwork, OnlineAlbumArtworkSelection(chosen, CoverArtSize.SMALL, OnlineAlbumArtworkPreviewStatus.Expired)))
        compose.onNodeWithTag(OnlineAlbumArtworkSaveTag).performScrollTo().assertIsNotEnabled()
        expectCalls()
        compose.onNodeWithTag(OnlineAlbumArtworkDownloadAgainTag).performScrollTo().performClick()
        expectCalls("image:1")
    }

    @Test fun whileSavingNothingElseCanBeStarted() {
        show(previewing(save = OnlineAlbumArtworkSaveStatus.Saving), OnlineLyricsSearchLayout.EXPANDED)
        compose.onNodeWithTag(OnlineAlbumArtworkSaveTag).performScrollTo().assertIsNotEnabled()
        compose.onNodeWithTag(OnlineAlbumArtworkSearchButtonTag).assertIsNotEnabled()
        listed(OnlineAlbumArtworkReleasesTag, onlineAlbumArtworkReleaseTag(0)).assertIsNotEnabled()
    }

    // --- Layouts ------------------------------------------------------------------------------------

    @Test fun theSyntheticNoticeIsShownOnceInEveryLayout() {
        show(previewing(), OnlineLyricsSearchLayout.EXPANDED, R.string.online_album_artwork_synthetic_notice)
        // Both panes are on screen.
        compose.onNodeWithTag(OnlineAlbumArtworkTitleFieldTag).assertIsDisplayed()
        compose.onNodeWithTag(OnlineAlbumArtworkPreviewPaneTag).assertIsDisplayed()
        compose.onAllNodesWithTag(OnlineAlbumArtworkSyntheticNoticeTag).assertCountEquals(1)
    }

    @Test fun aloneOnScreenThePreviewKeepsTheSyntheticNotice() {
        show(previewing(), notice = R.string.online_album_artwork_synthetic_notice)
        compose.onNodeWithTag(OnlineAlbumArtworkTitleFieldTag).assertDoesNotExist()
        compose.onAllNodesWithTag(OnlineAlbumArtworkSyntheticNoticeTag).assertCountEquals(1)
    }

    @Test fun largeTextKeepsEveryActionReachable() {
        show(previewing(), fontScale = 2f)
        compose.onNodeWithTag(OnlineAlbumArtworkSaveTag).performScrollTo().assertIsDisplayed()
        compose.onNodeWithText(text(R.string.online_album_artwork_back_to_artwork)).performScrollTo().performClick()
        expectCalls("toArtwork")
    }

    @Test fun systemBackReturnsOneStep() {
        compose.setContent {
            MaterialTheme {
                OnlineAlbumArtworkSearchDialog(state(results, artwork), "Synthetic Tides", "Synthetic Artist", null, actions)
            }
        }
        compose.onNodeWithTag(OnlineAlbumArtworkSearchTag).assertIsDisplayed()
        Espresso.pressBack()
        expectCalls("toReleases")
    }

    // --- Review -------------------------------------------------------------------------------------

    /** Saving a back as the front, over another image saved for this album. */
    private fun review(): OnlineAlbumArtworkReview {
        val chosen = image(2, "Back")
        val saved = AlbumArtworkAssignment(album.ownerKey, AlbumArtworkSide.FRONT, "saved.image", 1L, album.descriptor)
        val provenance = SavedAlbumArtworkProvenance(
            sourceId = SavedAlbumArtworkProvenance.SOURCE_SYNTHETIC, musicBrainzReleaseId = firstId.value, imageId = "2",
            reportedTypes = listOf("Back"), communityApproved = true, comment = null, requestedSizePixels = 500,
            retrievedMediaType = "image/png", retrievedWidth = 500, retrievedHeight = 250, acquiredAtEpochMillis = 1_700_000_000_000L
        )
        return OnlineAlbumArtworkReview(
            album, AlbumArtworkSide.FRONT, preview(chosen), provenance,
            AlbumArtworkReviewState(listOf(saved), AlbumArtworkBaseline(album.ownerKey, AlbumArtworkSide.FRONT, "saved.image", 1L, "epoch")), listOf(album)
        )
    }

    private fun showReview(review: OnlineAlbumArtworkReview, accepted: Set<OnlineAlbumArtworkAcknowledgement>) = compose.setContent {
        MaterialTheme {
            OnlineAlbumArtworkReviewDialog(
                OnlineAlbumArtworkSaveStatus.Confirming(review, accepted), "Synthetic Tides", "Synthetic Artist", actions
            )
        }
    }

    @Test fun eachRequiredPointIsAcceptedOnItsOwnBeforeSaving() {
        val review = review()
        val replace = OnlineAlbumArtworkAcknowledgement.REPLACES_SAVED_ARTWORK
        val side = OnlineAlbumArtworkAcknowledgement.SIDE_NOT_REPORTED
        assertEquals(setOf(replace, side), review.required)
        showReview(review, setOf(replace))
        compose.onNodeWithText(text(R.string.online_album_artwork_review_title_front)).assertIsDisplayed()
        compose.onNodeWithTag(onlineAlbumArtworkAcceptTag(replace)).performScrollTo().assertIsOn()
        compose.onNodeWithTag(OnlineAlbumArtworkConfirmTag).assertIsNotEnabled()
        compose.onNodeWithTag(onlineAlbumArtworkAcceptTag(side)).performScrollTo().assertIsOff().performClick()
        expectCalls("accept:$side:true")
    }

    @Test fun oncePointsAreAcceptedTheReviewCanBeConfirmed() {
        val review = review()
        showReview(review, review.required)
        assertTrue(review.required.isNotEmpty())
        compose.onNodeWithTag(OnlineAlbumArtworkConfirmTag).assertIsEnabled().performClick()
        expectCalls("confirm")
    }

    // --- Embedding in music files -------------------------------------------------------------------

    private fun embeddingTrack(
        number: Int,
        hasFrontCover: Boolean = false,
        obstacle: OnlineAlbumArtworkTrackObstacle? = null,
        hasBackCover: Boolean = false
    ): OnlineAlbumArtworkEmbeddingTrack {
        val song = Song(
            id = number.toLong(), title = "Synthetic track $number", artist = "Synthetic Artist", album = "Synthetic Tides",
            trackNumber = number, duration = 1_000L, uri = Uri.parse("content://media/external_primary/audio/media/$number"),
            filePath = "/storage/emulated/0/Music/Album/$number.flac", folderPath = "/storage/emulated/0/Music/Album", albumArtUri = null,
            volumeName = "external_primary", displayName = "$number.flac", relativePath = "Music/Album/"
        )
        return OnlineAlbumArtworkEmbeddingTrack(song, AudioFileRevision(1L, 1L).takeIf { obstacle == null }, hasFrontCover, obstacle, hasBackCover)
    }

    private fun withEmbedding(embed: OnlineAlbumArtworkEmbedStatus) = previewing().copy(embed = embed)

    private fun showEmbeddingReview(
        chosen: (OnlineAlbumArtworkEmbeddingReview) -> Set<String> = { it.choosable },
        accepted: Set<OnlineAlbumArtworkEmbeddingAcknowledgement> = emptySet()
    ) {
        val tracks = listOf(
            embeddingTrack(1, hasFrontCover = true), embeddingTrack(2),
            embeddingTrack(3, obstacle = OnlineAlbumArtworkTrackObstacle.UNSUPPORTED_FORMAT)
        )
        showEmbeddingReview(
            OnlineAlbumArtworkEmbeddingReview(album, AlbumArtworkSide.FRONT, preview(image(2, "Back")), tracks), chosen, accepted
        )
    }

    /** An image reported as a front, to be embedded as the back cover. */
    private fun showBackEmbeddingReview() = showEmbeddingReview(
        OnlineAlbumArtworkEmbeddingReview(
            album, AlbumArtworkSide.BACK, preview(image(1, "Front")),
            listOf(
                embeddingTrack(1, hasFrontCover = true, hasBackCover = true), embeddingTrack(2, hasFrontCover = true),
                embeddingTrack(3, obstacle = OnlineAlbumArtworkTrackObstacle.NO_FRONT_COVER)
            )
        ),
        chosen = { it.choosable },
        accepted = emptySet()
    )

    private fun showEmbeddingReview(
        review: OnlineAlbumArtworkEmbeddingReview,
        chosen: (OnlineAlbumArtworkEmbeddingReview) -> Set<String>,
        accepted: Set<OnlineAlbumArtworkEmbeddingAcknowledgement>
    ) {
        compose.setContent {
            MaterialTheme {
                OnlineAlbumArtworkEmbeddingDialog(
                    OnlineAlbumArtworkEmbedStatus.Confirming(review, chosen(review), accepted), "Synthetic Tides", "Synthetic Artist", actions
                )
            }
        }
    }

    private fun inReview(tag: String): SemanticsNodeInteraction {
        compose.onNodeWithTag(OnlineAlbumArtworkEmbedListTag).performScrollToNode(hasTestTag(tag))
        return compose.onNodeWithTag(tag)
    }

    @Test fun embeddingIsOfferedApartFromSaving() {
        show(previewing())
        compose.onNodeWithTag(OnlineAlbumArtworkSaveTag).performScrollTo().assertIsEnabled()
        compose.onNodeWithText(text(R.string.online_album_artwork_embed_action_note)).performScrollTo().assertIsDisplayed()
        compose.onNodeWithTag(OnlineAlbumArtworkEmbedTag).performScrollTo().assertIsEnabled().performClick()
        expectCalls("reviewEmbedding")
    }

    @Test fun embeddingIsOfferedForABackCoverToo() {
        show(previewing().copy(side = AlbumArtworkSide.BACK))
        compose.onNodeWithTag(OnlineAlbumArtworkSaveTag).performScrollTo().assertIsEnabled()
        compose.onNodeWithTag(OnlineAlbumArtworkEmbedTag).performScrollTo().assertIsEnabled().performClick()
        expectCalls("reviewEmbedding")
    }

    @Test fun aBackCoverReviewNamesTheBackAndExplainsWhyAFrontIsNeeded() {
        showBackEmbeddingReview()
        compose.onNodeWithText(text(R.string.online_album_artwork_embed_title_back)).assertIsDisplayed()
        compose.onNodeWithText(compose.activity.resources.getQuantityString(R.plurals.online_album_artwork_embed_replacing_back, 1, 1))
            .assertExists()
        compose.onNodeWithText(text(R.string.online_album_artwork_embed_needs_front)).assertExists()
        compose.onNodeWithText(text(R.string.online_album_artwork_embed_formats_back)).assertExists()
        compose.onNodeWithTag(OnlineAlbumArtworkEmbedConfirmTag).assertIsNotEnabled()
        inReview(onlineAlbumArtworkEmbedAcceptTag(OnlineAlbumArtworkEmbeddingAcknowledgement.REPLACES_EMBEDDED_BACK))
            .assertIsOff().assertTextContains(text(R.string.online_album_artwork_embed_accept_replace_back))
        inReview(onlineAlbumArtworkEmbedAcceptTag(OnlineAlbumArtworkEmbeddingAcknowledgement.SIDE_NOT_REPORTED))
            .assertIsOff().assertTextContains(text(R.string.online_album_artwork_embed_accept_side_back))
        inReview(onlineAlbumArtworkEmbedTrackTag(0)).assertIsOn()
            .assertTextContains(text(R.string.online_album_artwork_embed_track_back, "FLAC"))
        inReview(onlineAlbumArtworkEmbedTrackTag(2)).assertIsOff().assertIsNotEnabled()
            .assertTextContains(text(R.string.online_album_artwork_embed_track_needs_front, "FLAC"))
    }

    @Test fun theReviewStatesWhatIsChangedAndEveryPointIsAccepted() {
        showEmbeddingReview()
        compose.onNodeWithText(compose.activity.resources.getQuantityString(R.plurals.online_album_artwork_embed_chosen, 3, 2, 3))
            .assertIsDisplayed()
        compose.onNodeWithText(compose.activity.resources.getQuantityString(R.plurals.online_album_artwork_embed_replacing, 1, 1))
            .assertExists()
        compose.onNodeWithTag(OnlineAlbumArtworkEmbedConfirmTag).assertIsNotEnabled()
        (OnlineAlbumArtworkEmbeddingAcknowledgement.entries - OnlineAlbumArtworkEmbeddingAcknowledgement.REPLACES_EMBEDDED_BACK).forEach { point ->
            inReview(onlineAlbumArtworkEmbedAcceptTag(point)).assertIsOff()
        }
        compose.onNodeWithText(text(R.string.online_album_artwork_embed_accept_synthetic)).assertExists()
        val synthetic = OnlineAlbumArtworkEmbeddingAcknowledgement.SYNTHETIC_BECOMES_PART_OF_FILES
        inReview(onlineAlbumArtworkEmbedAcceptTag(synthetic)).performClick()
        expectCalls("acceptEmbedding:$synthetic:true")
    }

    @Test fun tracksAreChosenOneByOneAndUnsupportedOnesCannotBe() {
        showEmbeddingReview()
        inReview(OnlineAlbumArtworkEmbedAllTag).assertIsOn()
        inReview(onlineAlbumArtworkEmbedTrackTag(2)).assertIsOff().assertIsNotEnabled()
        inReview(onlineAlbumArtworkEmbedTrackTag(0)).assertIsOn().performClick()
        expectCalls("tracks:1")
    }

    @Test fun anAcceptedReviewIsConfirmedForTheChosenTracks() {
        showEmbeddingReview(accepted = OnlineAlbumArtworkEmbeddingAcknowledgement.entries.toSet())
        compose.onNodeWithText(compose.activity.resources.getQuantityString(R.plurals.online_album_artwork_embed_confirm, 2, 2))
            .assertIsDisplayed()
        compose.onNodeWithTag(OnlineAlbumArtworkEmbedConfirmTag).assertIsEnabled().performClick()
        expectCalls("confirmEmbedding")
    }

    @Test fun withoutAChosenTrackNothingCanBeConfirmed() {
        showEmbeddingReview(chosen = { emptySet() }, accepted = OnlineAlbumArtworkEmbeddingAcknowledgement.entries.toSet())
        compose.onNodeWithTag(OnlineAlbumArtworkEmbedConfirmTag).assertIsNotEnabled()
    }

    @Test fun whileFilesAreChangedOnlyStoppingIsOffered() {
        show(withEmbedding(OnlineAlbumArtworkEmbedStatus.Embedding(1, 3)))
        compose.onNodeWithText(compose.activity.resources.getQuantityString(R.plurals.online_album_artwork_embed_progress, 3, 1, 3))
            .performScrollTo().assertIsDisplayed()
        compose.onAllNodesWithTag(OnlineAlbumArtworkSaveTag).assertCountEquals(0)
        compose.onAllNodesWithTag(OnlineAlbumArtworkEmbedTag).assertCountEquals(0)
        compose.onNodeWithTag(OnlineAlbumArtworkEmbedStopTag).performScrollTo().assertIsEnabled().performClick()
        expectCalls("stopEmbedding")
    }

    @Test fun resultsLeftByAClosedSearchNameEveryTrackAndOfferNothingElse() {
        val results = listOf(
            OnlineAlbumArtworkTrackResult(embeddingTrack(1), FrontArtworkEmbedResult.WRITTEN),
            OnlineAlbumArtworkTrackResult(embeddingTrack(2), FrontArtworkEmbedResult.RECOVERY_REQUIRED),
            OnlineAlbumArtworkTrackResult(embeddingTrack(3), FrontArtworkEmbedResult.CANCELLED)
        )
        val outcome = OnlineAlbumArtworkEmbeddingOutcome.Finished(results, OnlineAlbumArtworkEmbeddingProblem.NOT_AUTHORIZED, libraryRefreshed = true)
        compose.setContent {
            MaterialTheme {
                ClosedAlbumArtworkEmbeddingDialog(
                    OnlineAlbumArtworkClosedEmbedding("Synthetic Tides", "Synthetic Artist", OnlineAlbumArtworkEmbedStatus.Finished(outcome)),
                    onDone = { calls += "done" }
                )
            }
        }
        compose.onNodeWithTag(ClosedAlbumArtworkEmbeddingTag).assertIsDisplayed()
        compose.onNodeWithText(text(R.string.online_album_artwork_embed_finished_not_authorized)).performScrollTo().assertIsDisplayed()
        (1..3).forEach { compose.onNodeWithText("Synthetic track $it").performScrollTo().assertIsDisplayed() }
        compose.onAllNodesWithTag(OnlineAlbumArtworkEmbedTag).assertCountEquals(0)
        compose.onAllNodesWithTag(OnlineAlbumArtworkDownloadAgainTag).assertCountEquals(0)
        compose.onNodeWithTag(ClosedAlbumArtworkEmbeddingDoneTag).performClick()
        expectCalls("done")
    }

    @Test fun theResultsNameTheTracksThatNeedAttention() {
        val results = listOf(
            OnlineAlbumArtworkTrackResult(embeddingTrack(1), FrontArtworkEmbedResult.WRITTEN),
            OnlineAlbumArtworkTrackResult(embeddingTrack(2), FrontArtworkEmbedResult.PLAYBACK_CONFLICT),
            OnlineAlbumArtworkTrackResult(embeddingTrack(3), FrontArtworkEmbedResult.CANCELLED)
        )
        show(
            withEmbedding(
                OnlineAlbumArtworkEmbedStatus.Finished(
                    OnlineAlbumArtworkEmbeddingOutcome.Finished(results, OnlineAlbumArtworkEmbeddingProblem.CANCELLED, libraryRefreshed = false)
                )
            )
        )
        compose.onNodeWithText(text(R.string.online_album_artwork_embed_finished_stopped)).performScrollTo().assertIsDisplayed()
        compose.onNodeWithText(text(R.string.online_album_artwork_embed_result_written, 1)).performScrollTo().assertIsDisplayed()
        compose.onNodeWithText("Synthetic track 2").performScrollTo().assertIsDisplayed()
        compose.onNodeWithText("Synthetic track 3").performScrollTo().assertIsDisplayed()
        compose.onNodeWithText(text(R.string.online_album_artwork_embed_library_pending)).performScrollTo().assertIsDisplayed()
        compose.onNodeWithText(text(R.string.online_artist_picture_done)).performScrollTo().performClick()
        expectCalls("close")
    }
}
