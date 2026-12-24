package io.github.rsgarrido.sazanami.ui.library

import android.graphics.Bitmap
import android.net.Uri
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertTextContains
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performScrollToNode
import androidx.compose.ui.unit.Density
import androidx.test.espresso.Espresso
import io.github.rsgarrido.sazanami.R
import io.github.rsgarrido.sazanami.artworkembedding.AlbumArtworkEmbedStatus
import io.github.rsgarrido.sazanami.artworkembedding.AlbumArtworkEmbedder
import io.github.rsgarrido.sazanami.artworkembedding.AlbumArtworkEmbeddingOutcome
import io.github.rsgarrido.sazanami.artworkembedding.AlbumArtworkEmbeddingProblem
import io.github.rsgarrido.sazanami.artworkembedding.AlbumArtworkEmbeddingReview
import io.github.rsgarrido.sazanami.artworkembedding.AlbumArtworkTrackObstacle
import io.github.rsgarrido.sazanami.artworkembedding.AlbumArtworkTrackResult
import io.github.rsgarrido.sazanami.artworkembedding.LocalAlbumArtworkEmbedding
import io.github.rsgarrido.sazanami.artworkembedding.LocalAlbumArtworkEmbeddingState
import io.github.rsgarrido.sazanami.artworkembedding.LocalAlbumArtworkImage
import io.github.rsgarrido.sazanami.artworkembedding.LocalAlbumArtworkImageProblem
import io.github.rsgarrido.sazanami.artworkembedding.LocalAlbumArtworkImageStatus
import io.github.rsgarrido.sazanami.artworkembedding.LocalAlbumArtworkImages
import io.github.rsgarrido.sazanami.data.AlbumArtworkDescriptor
import io.github.rsgarrido.sazanami.data.AlbumArtworkIdentities
import io.github.rsgarrido.sazanami.data.AlbumArtworkIdentity
import io.github.rsgarrido.sazanami.data.AlbumArtworkManagedSide
import io.github.rsgarrido.sazanami.data.AlbumArtworkManagementSnapshot
import io.github.rsgarrido.sazanami.data.AlbumArtworkOrigin
import io.github.rsgarrido.sazanami.data.AlbumArtworkSide
import io.github.rsgarrido.sazanami.data.AlbumArtworkTarget
import io.github.rsgarrido.sazanami.data.AlbumArtworkTracks
import io.github.rsgarrido.sazanami.data.AudioFileBaseline
import io.github.rsgarrido.sazanami.data.AudioFileRevision
import io.github.rsgarrido.sazanami.data.BatchEditIntent
import io.github.rsgarrido.sazanami.data.BatchMetadataField
import io.github.rsgarrido.sazanami.data.BatchMetadataPlan
import io.github.rsgarrido.sazanami.data.EditableSongTags
import io.github.rsgarrido.sazanami.data.EmbeddedLyricsWriteGuard
import io.github.rsgarrido.sazanami.data.FrontArtworkEmbedResult
import io.github.rsgarrido.sazanami.data.FrontArtworkFiles
import io.github.rsgarrido.sazanami.data.FrontArtworkImageData
import io.github.rsgarrido.sazanami.data.FrontArtworkInspection
import io.github.rsgarrido.sazanami.data.ResolvedAlbumArtwork
import io.github.rsgarrido.sazanami.data.ReviewedSongTags
import io.github.rsgarrido.sazanami.data.Song
import io.github.rsgarrido.sazanami.testing.EnglishComposeTestActivity
import io.github.rsgarrido.sazanami.ui.tageditor.BatchMetadataEditorContext
import io.github.rsgarrido.sazanami.ui.tageditor.BatchMetadataEditorController
import io.github.rsgarrido.sazanami.ui.tageditor.BatchMetadataEditorScreen
import java.io.ByteArrayOutputStream
import java.io.File
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.withContext
import org.junit.After
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test

/** Embedding an image from the device as shown by artwork management and the album metadata editor. No music file is real. */
class LocalAlbumArtworkEmbeddingUiTest {
    @get:Rule val compose = createAndroidComposeRule<EnglishComposeTestActivity>()

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)
    private val calls = mutableListOf<String>()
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
    private val picture = Bitmap.createBitmap(60, 30, Bitmap.Config.ARGB_8888)
    private val pictureBytes = ByteArrayOutputStream().also { picture.compress(Bitmap.CompressFormat.PNG, 100, it) }.toByteArray()
    private val pictureUri by lazy {
        Uri.fromFile(File(compose.activity.cacheDir, "local_artwork_ui_test.png").apply { writeBytes(pictureBytes) })
    }

    @After fun tearDown() {
        scope.cancel()
    }

    private fun text(id: Int, vararg args: Any) = compose.activity.getString(id, *args)

    private fun expectCalls(vararg expected: String) = compose.runOnIdle { assertEquals(expected.toList(), calls) }

    private fun show(fontScale: Float = 1f, content: @Composable () -> Unit) = compose.setContent {
        val density = LocalDensity.current
        CompositionLocalProvider(LocalDensity provides Density(density.density, fontScale)) { MaterialTheme { content() } }
    }

    // --- Choosing what to do with an image in artwork management ------------------------------------------

    private fun showPreview(side: AlbumArtworkSide, offersEmbedding: Boolean = true, fontScale: Float = 1f) {
        val uri = pictureUri
        show(fontScale) {
            AlbumArtworkPreviewDialog(
                side, uri,
                onSave = { calls += "save" },
                onEmbed = if (offersEmbedding) ({ calls += "embed" }) else null,
                onCancel = { calls += "cancel" }
            )
        }
    }

    @Test fun savingAndEmbeddingAreTwoExplainedChoices() {
        showPreview(AlbumArtworkSide.BACK)
        compose.onNodeWithText(text(R.string.album_artwork_preview_title_back)).assertIsDisplayed()
        compose.onNodeWithTag(AlbumArtworkPreviewSaveTag).performScrollTo().assertTextContains(text(R.string.album_artwork_save_in_app))
        compose.onNodeWithText(text(R.string.album_artwork_preview_body)).performScrollTo().assertIsDisplayed()
        compose.onNodeWithTag(AlbumArtworkPreviewEmbedTag).performScrollTo()
            .assertTextContains(text(R.string.online_album_artwork_embed_action)).performClick()
        expectCalls("embed")
        compose.onNodeWithText(text(R.string.album_artwork_preview_embed_note)).performScrollTo().assertIsDisplayed()
        compose.onNodeWithTag(AlbumArtworkPreviewSaveTag).performScrollTo().performClick()
        expectCalls("embed", "save")
    }

    @Test fun bothChoicesAreReachableWithLargeText() {
        showPreview(AlbumArtworkSide.FRONT, fontScale = 2f)
        compose.onNodeWithTag(AlbumArtworkPreviewSaveTag).performScrollTo().assertIsDisplayed().assertIsEnabled()
        compose.onNodeWithTag(AlbumArtworkPreviewEmbedTag).performScrollTo().assertIsDisplayed().assertIsEnabled()
    }

    @Test fun whereEmbeddingIsNotComposedOnlySavingIsOffered() {
        showPreview(AlbumArtworkSide.FRONT, offersEmbedding = false)
        compose.onNodeWithTag(AlbumArtworkPreviewSaveTag).assertExists()
        compose.onAllNodesWithTag(AlbumArtworkPreviewEmbedTag).assertCountEquals(0)
    }

    // --- The embedding itself -------------------------------------------------------------------------------

    private val ready = LocalAlbumArtworkImageStatus.Ready(
        LocalAlbumArtworkImage(pictureBytes, "image/png", 60, 30, picture.asImageBitmap())
    )

    private val actions = AlbumArtworkEmbeddingActions(
        onChooseTracks = { _, chosen -> calls += "tracks:${chosen.size}" },
        onAcknowledge = { _, acknowledgement, accepted -> calls += "accept:$acknowledgement:$accepted" },
        onConfirm = { calls += "confirm" },
        onDismiss = { calls += "dismiss" }
    )

    private fun showEmbedding(state: LocalAlbumArtworkEmbeddingState, fontScale: Float = 1f) = show(fontScale) {
        LocalAlbumArtworkEmbeddingDialog(
            state, actions, onRetry = { calls += "retry" }, onStop = { calls += "stop" }, onClose = { calls += "close" }
        )
    }

    private fun state(
        embed: AlbumArtworkEmbedStatus = AlbumArtworkEmbedStatus.Idle,
        image: LocalAlbumArtworkImageStatus = ready,
        side: AlbumArtworkSide = AlbumArtworkSide.BACK
    ) = LocalAlbumArtworkEmbeddingState(album, side, image, embed)

    @Test fun theReviewShowsTheImageAndExplainsWhatIsNotSupported() {
        val review = AlbumArtworkEmbeddingReview(
            album, AlbumArtworkSide.BACK, SyntheticEmbeddingSource("image/png", 60, 30),
            listOf(
                embeddingTrack(1, hasFrontCover = true, hasBackCover = true),
                embeddingTrack(2, obstacle = AlbumArtworkTrackObstacle.NO_FRONT_COVER),
                embeddingTrack(3, obstacle = AlbumArtworkTrackObstacle.UNSUPPORTED_FORMAT)
            )
        )
        showEmbedding(state(AlbumArtworkEmbedStatus.Confirming(review, review.choosable)))
        fun inReview(tag: String) = compose.onNodeWithTag(AlbumArtworkEmbedListTag).performScrollToNode(hasTestTag(tag))
        fun says(text: String) = compose.onNodeWithTag(AlbumArtworkEmbedListTag).performScrollToNode(hasText(text))
        compose.onNodeWithText(text(R.string.online_album_artwork_embed_title_back)).assertIsDisplayed()
        inReview(LocalAlbumArtworkEmbeddingPictureTag)
        says(text(R.string.online_album_artwork_embed_body_back, "PNG", 60, 30))
        says(text(R.string.album_artwork_embed_local_exact))
        says(text(R.string.online_album_artwork_embed_saved_note_back))
        says(text(R.string.online_album_artwork_embed_formats_back))
        inReview(albumArtworkEmbedTrackTag(1))
        compose.onNodeWithTag(albumArtworkEmbedTrackTag(1)).assertIsNotEnabled()
        inReview(albumArtworkEmbedTrackTag(2))
        compose.onNodeWithTag(albumArtworkEmbedTrackTag(2)).assertIsNotEnabled()
        // Its back cover would be replaced, which was not accepted yet.
        compose.onNodeWithTag(AlbumArtworkEmbedConfirmTag).assertIsNotEnabled()
    }

    @Test fun whileFilesAreChangedItCanOnlyBeStopped() {
        showEmbedding(state(AlbumArtworkEmbedStatus.Embedding(1, 3)))
        compose.onAllNodesWithTag(LocalAlbumArtworkEmbeddingCloseTag).assertCountEquals(0)
        Espresso.pressBack()
        expectCalls()
        compose.onNodeWithTag(AlbumArtworkEmbedStopTag).performClick()
        expectCalls("stop")
    }

    @Test fun aRefusedImageSaysWhyAndCanOnlyBeClosed() {
        showEmbedding(state(image = LocalAlbumArtworkImageStatus.Refused(LocalAlbumArtworkImageProblem.UNSUPPORTED_FORMAT)), fontScale = 2f)
        compose.onNodeWithText(text(R.string.album_artwork_embed_local_format)).performScrollTo().assertIsDisplayed()
        compose.onAllNodesWithTag(LocalAlbumArtworkEmbeddingRetryTag).assertCountEquals(0)
        compose.onNodeWithTag(LocalAlbumArtworkEmbeddingCloseTag).performClick()
        expectCalls("close")
    }

    @Test fun deniedAccessCanBeTriedAgain() {
        showEmbedding(state(AlbumArtworkEmbedStatus.NotEmbedded(AlbumArtworkEmbeddingProblem.ACCESS_DENIED)))
        compose.onNodeWithText(text(R.string.online_album_artwork_embed_problem_access)).assertExists()
        compose.onNodeWithTag(LocalAlbumArtworkEmbeddingRetryTag).performClick()
        expectCalls("retry")
    }

    @Test fun everyFileIsNamedUnderItsResult() {
        val outcome = AlbumArtworkEmbeddingOutcome.Finished(
            listOf(
                AlbumArtworkTrackResult(embeddingTrack(1), FrontArtworkEmbedResult.WRITTEN),
                AlbumArtworkTrackResult(embeddingTrack(2), FrontArtworkEmbedResult.PLAYBACK_CONFLICT)
            ),
            endedBy = null, libraryRefreshed = true
        )
        showEmbedding(state(AlbumArtworkEmbedStatus.Finished(outcome)))
        compose.onNodeWithText(text(R.string.online_album_artwork_embed_result_written, 1)).assertExists()
        compose.onNodeWithText("Synthetic track 1").assertExists()
        compose.onNodeWithText(text(R.string.online_album_artwork_embed_result_in_use, 1)).assertExists()
        compose.onNodeWithText("Synthetic track 2").assertExists()
        compose.onNodeWithTag(LocalAlbumArtworkEmbeddingCloseTag).performClick()
        expectCalls("close")
    }

    // --- The album metadata editor ----------------------------------------------------------------------------

    /** Grows each file it "writes", as a new picture does. */
    private class GrowingFiles : FrontArtworkFiles {
        val written = mutableListOf<Pair<AlbumArtworkSide, ByteArray>>()

        override fun inspect(song: Song, side: AlbumArtworkSide): FrontArtworkInspection =
            FrontArtworkInspection.Writable(AudioFileBaseline(AudioFileRevision.of(File(song.filePath))!!), hasFrontCover = true)

        override fun embed(
            song: Song,
            side: AlbumArtworkSide,
            artwork: FrontArtworkImageData,
            reviewed: AudioFileBaseline,
            guard: EmbeddedLyricsWriteGuard,
            onSettled: (AudioFileBaseline) -> Unit
        ): FrontArtworkEmbedResult {
            if (!guard.beginCommit()) return FrontArtworkEmbedResult.CANCELLED
            written += side to artwork.bytes
            val file = File(song.filePath)
            file.appendBytes(artwork.bytes)
            onSettled(AudioFileBaseline(AudioFileRevision.of(file)!!, contentSha256 = "written"))
            return FrontArtworkEmbedResult.WRITTEN
        }
    }

    private fun managedSide(side: AlbumArtworkSide, saved: Boolean) = AlbumArtworkManagedSide(
        side,
        shown = ResolvedAlbumArtwork(side, pictureUri, if (saved) AlbumArtworkOrigin.APP_MANAGED else AlbumArtworkOrigin.EMBEDDED),
        underlying = null, hasManagedArtwork = saved, isCarriedOver = false
    )

    @Test fun aBackCoverIsEmbeddedFromTheEditorWithoutTouchingUnsavedText() {
        val file = File(compose.activity.cacheDir, "local_artwork_ui_test.flac").apply { writeBytes(ByteArray(64)) }
        val song = syntheticAlbumSong(1).copy(
            filePath = file.absolutePath, fileSizeBytes = file.length(), dateModifiedEpochSeconds = file.lastModified() / 1_000L
        )
        val files = GrowingFiles()
        val reviewed = AudioFileBaseline(AudioFileRevision.of(file)!!, metadataDigest = "reviewed")
        // Owned outside the screen, as the ViewModel does; the writes reach it without the screen.
        val batch = BatchMetadataEditorController(
            CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate),
            read = {
                ReviewedSongTags(
                    EditableSongTags(title = it.title, artist = it.artist, album = it.album, trackNumber = "1", year = "2001"), reviewed
                )
            },
            ioDispatcher = Dispatchers.Main.immediate
        )
        val embedding = LocalAlbumArtworkEmbedding(
            AlbumArtworkEmbedder(files, { AlbumArtworkTracks(album, listOf(song)) }, { changes ->
                withContext(Dispatchers.Main.immediate) { batch.followOwnWrites(changes.ownWrites) }
                true
            }, scope),
            LocalAlbumArtworkImages({ pictureBytes.inputStream() }, { picture.asImageBitmap() }),
            scope
        )
        // Access is granted at once; the request itself belongs to the system.
        val embeddingUi = DeviceArtworkEmbeddingUi(embedding) { embedding.onFileAccess(it.id, granted = true) }
        val environment = AlbumArtworkUiEnvironment(
            readManagement = {
                AlbumArtworkManagementSnapshot(
                    AlbumArtworkTarget(it, album.ownerKey), managedSide(AlbumArtworkSide.FRONT, saved = false),
                    managedSide(AlbumArtworkSide.BACK, saved = true), album
                )
            }
        )
        val edited = compose.runOnUiThread {
            batch.prepare(listOf(song), BatchMetadataEditorContext.Album("album", "Synthetic Tides", artworkUri = null))
            batch.update(batch.editor!!.set(BatchMetadataField.ALBUM, "Unsaved title"))
            batch.editor!!
        }
        val applied = mutableListOf<BatchMetadataPlan>()
        show {
            CompositionLocalProvider(
                LocalAlbumArtworkUi provides environment,
                LocalDeviceArtworkEmbedding provides embeddingUi
            ) {
                BatchMetadataEditorScreen(
                    state = batch.editor!!,
                    context = batch.context,
                    onStateChanged = batch::update,
                    onChooseArtwork = {},
                    onApply = { applied += it },
                    onBack = { calls += "back" }
                )
            }
        }
        compose.waitUntil(TIMEOUT) {
            compose.onAllNodesWithTag(AlbumBackCoverChooseTag).fetchSemanticsNodes().isNotEmpty()
        }
        compose.onNodeWithText(text(R.string.album_back_cover_embed_separate)).performScrollTo().assertIsDisplayed()
        compose.waitUntil(TIMEOUT) {
            compose.onAllNodes(hasText(text(R.string.album_back_cover_embed_precedence))).fetchSemanticsNodes().isNotEmpty()
        }

        // As the picker's result does; the picker itself belongs to the system.
        compose.runOnIdle { assertTrue(embedding.open(album, AlbumArtworkSide.BACK, pictureUri)) }
        compose.waitUntil(TIMEOUT) { compose.onAllNodesWithTag(AlbumArtworkEmbedConfirmTag).fetchSemanticsNodes().isNotEmpty() }
        compose.runOnIdle {
            assertTrue("Choosing and reviewing write nothing", files.written.isEmpty())
            assertEquals(edited, batch.editor)
        }
        compose.onNodeWithTag(AlbumArtworkEmbedConfirmTag).assertIsEnabled().performClick()
        compose.waitUntil(TIMEOUT) { embedding.state.value?.embed is AlbumArtworkEmbedStatus.Finished }
        compose.onNodeWithTag(LocalAlbumArtworkEmbeddingCloseTag).performClick()

        compose.runOnIdle {
            val editor = batch.editor!!
            assertNull(embedding.state.value)
            assertEquals(AlbumArtworkSide.BACK, files.written.single().first)
            assertArrayEquals(pictureBytes, files.written.single().second)
            assertEquals("The unsaved text is as it was entered", edited.fields, editor.fields)
            assertTrue(editor.fields.getValue(BatchMetadataField.ALBUM).intent is BatchEditIntent.Set)
            assertEquals(edited.artwork, editor.artwork)
            assertEquals(
                "It can still be applied to exactly the file the embedding left",
                AudioFileBaseline(AudioFileRevision.of(file)!!, "reviewed", "written"), editor.targets.single().id.baseline
            )
            assertTrue("Nothing was applied, and the editor is still open", applied.isEmpty() && calls.isEmpty())
        }
        // The planned changes name it too.
        compose.onNode(hasSetTextAction() and hasText("Unsaved title")).performScrollTo().assertIsDisplayed()
    }

    @Test fun theEditorOffersNothingWhereEmbeddingIsNotComposed() {
        show { AlbumBackCoverEmbeddingCard("album") }
        compose.onAllNodesWithTag(AlbumBackCoverCardTag).assertCountEquals(0)
    }

    private companion object {
        const val TIMEOUT = 10_000L
    }
}
