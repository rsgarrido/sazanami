package io.github.rsgarrido.sazanami.online.albumartworkembedding

import io.github.rsgarrido.sazanami.artworkembedding.AlbumArtworkEmbeddingAcknowledgement.REPLACES_EMBEDDED_BACK
import io.github.rsgarrido.sazanami.artworkembedding.AlbumArtworkEmbeddingAcknowledgement.REPLACES_EMBEDDED_FRONT
import io.github.rsgarrido.sazanami.artworkembedding.AlbumArtworkEmbeddingAcknowledgement.SIDE_NOT_REPORTED
import io.github.rsgarrido.sazanami.artworkembedding.AlbumArtworkEmbeddingAcknowledgement.SYNTHETIC_BECOMES_PART_OF_FILES
import io.github.rsgarrido.sazanami.artworkembedding.AlbumArtworkEmbeddingOutcome
import io.github.rsgarrido.sazanami.artworkembedding.AlbumArtworkEmbeddingProblem
import io.github.rsgarrido.sazanami.artworkembedding.AlbumArtworkEmbeddingReview
import io.github.rsgarrido.sazanami.artworkembedding.AlbumArtworkEmbeddingReviewOutcome
import io.github.rsgarrido.sazanami.artworkembedding.AlbumArtworkFileChanges
import io.github.rsgarrido.sazanami.artworkembedding.AlbumArtworkTrackObstacle
import io.github.rsgarrido.sazanami.data.AlbumArtworkFixtures.identityOf
import io.github.rsgarrido.sazanami.data.AlbumArtworkFixtures.song
import io.github.rsgarrido.sazanami.data.AlbumArtworkSide
import io.github.rsgarrido.sazanami.data.AlbumArtworkTracks
import io.github.rsgarrido.sazanami.data.ArtworkContainerFixtures
import io.github.rsgarrido.sazanami.data.ArtworkMetadataFileWriter
import io.github.rsgarrido.sazanami.data.EmbeddedLyricsRecovery
import io.github.rsgarrido.sazanami.data.EmbeddedLyricsWriteHooks
import io.github.rsgarrido.sazanami.data.EmbeddedPictureInventory
import io.github.rsgarrido.sazanami.data.FrontArtworkEmbedResult
import io.github.rsgarrido.sazanami.data.FrontArtworkEmbedResult.CANCELLED
import io.github.rsgarrido.sazanami.data.FrontArtworkEmbedResult.FILE_CHANGED
import io.github.rsgarrido.sazanami.data.FrontArtworkEmbedResult.RECOVERY_REQUIRED
import io.github.rsgarrido.sazanami.data.FrontArtworkEmbedResult.RESTORED
import io.github.rsgarrido.sazanami.data.FrontArtworkEmbedResult.UNCHANGED
import io.github.rsgarrido.sazanami.data.FrontArtworkEmbedResult.WRITTEN
import io.github.rsgarrido.sazanami.data.FrontArtworkFiles
import io.github.rsgarrido.sazanami.data.FrontArtworkInspection
import io.github.rsgarrido.sazanami.data.LyricsAudioFixtures
import io.github.rsgarrido.sazanami.data.MetadataFileWriteLocks
import io.github.rsgarrido.sazanami.data.MetadataTagIO
import io.github.rsgarrido.sazanami.data.PlaybackFileUsage
import io.github.rsgarrido.sazanami.data.Song
import io.github.rsgarrido.sazanami.data.TagEditorRepository
import io.github.rsgarrido.sazanami.data.membershipKey
import io.github.rsgarrido.sazanami.online.OnlineClientTestEnvironment
import io.github.rsgarrido.sazanami.online.OnlineClientTestEnvironment.Companion.consented
import io.github.rsgarrido.sazanami.online.OnlineFeature
import io.github.rsgarrido.sazanami.online.albumartwork.FakeOnlineAlbumArtworkSource
import io.github.rsgarrido.sazanami.online.albumartwork.OnlineAlbumArtworkFeatureAvailability
import io.github.rsgarrido.sazanami.online.albumartwork.OnlineAlbumArtworkFixtures.image
import io.github.rsgarrido.sazanami.online.albumartwork.OnlineAlbumArtworkFixtures.imageId
import io.github.rsgarrido.sazanami.online.albumartwork.OnlineAlbumArtworkFixtures.listing
import io.github.rsgarrido.sazanami.online.albumartwork.OnlineAlbumArtworkFixtures.page
import io.github.rsgarrido.sazanami.online.albumartwork.OnlineAlbumArtworkFixtures.release
import io.github.rsgarrido.sazanami.online.albumartwork.OnlineAlbumArtworkPreview
import io.github.rsgarrido.sazanami.online.albumartworksearch.OnlineAlbumArtworkPreviewStatus
import io.github.rsgarrido.sazanami.online.albumartworksearch.OnlineAlbumArtworkSearchController
import io.github.rsgarrido.sazanami.online.albumartworksearch.OnlineReleaseArtworkStatus
import io.github.rsgarrido.sazanami.online.albumartworksearch.OnlineReleaseSearchStatus
import io.github.rsgarrido.sazanami.online.artistpictures.ArtistPictureFixtures.jpeg
import io.github.rsgarrido.sazanami.online.artistpictures.ArtistPictureFixtures.png
import io.github.rsgarrido.sazanami.online.catalog.MusicBrainzId
import io.github.rsgarrido.sazanami.online.catalog.OnlineCatalogResult
import io.github.rsgarrido.sazanami.online.onlineClientTest
import java.io.File
import java.util.concurrent.CopyOnWriteArrayList
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.mapNotNull
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

/**
 * Embedding a session's verified preview in an album's files, through the real session, operation
 * manager and staging. The files are fakes, except where the journaled writer itself takes part.
 */
class OnlineAlbumArtworkEmbedderTest {
    @get:Rule val folder = TemporaryFolder()

    private val feature = OnlineFeature.ALBUM_ARTWORK
    private val edition = MusicBrainzId.parse("00000000-0000-4000-9000-000000000001")!!
    private val songs = listOf(song(1, FOLDER), song(2, FOLDER), song(3, FOLDER))
    private val album = identityOf(songs)

    private inner class Fixture(
        val env: OnlineClientTestEnvironment,
        val source: FakeOnlineAlbumArtworkSource,
        val session: OnlineAlbumArtworkSearchController,
        val scope: CoroutineScope
    ) {
        val files = FakeFrontArtworkFiles()
        @Volatile var library: AlbumArtworkTracks? = AlbumArtworkTracks(album, songs)
        val changes = CopyOnWriteArrayList<AlbumArtworkFileChanges>()
        @Volatile var refresh: () -> Boolean = { true }
        lateinit var embedder: OnlineAlbumArtworkEmbedder

        fun embedder(
            files: FrontArtworkFiles = this.files,
            allowsSynthetic: Boolean = true,
            availability: OnlineAlbumArtworkFeatureAvailability =
                OnlineAlbumArtworkFeatureAvailability.decide(providerApproved = false, development = source)
        ) = OnlineAlbumArtworkEmbedder(
            env.manager, session, availability, files,
            tracks = { key -> library?.takeIf { it.album.ownerKey == key } },
            afterWrites = { changed ->
                changes += changed
                refresh()
            },
            scope = scope, allowsSynthetic = allowsSynthetic, ioDispatcher = Dispatchers.IO
        )
    }

    private fun embedderTest(
        source: FakeOnlineAlbumArtworkSource =
            FakeOnlineAlbumArtworkSource(OnlineAlbumArtworkFeatureAvailability.SYNTHETIC_SOURCE_ID, isSynthetic = true),
        block: suspend Fixture.() -> Unit
    ) = onlineClientTest(folder.root, record = consented(setOf(feature))) { env ->
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        try {
            source.search = { page(release(edition)) }
            source.listing = {
                listing(image(1, release = edition), image(2, listOf("Back"), release = edition), release = edition)
            }
            val session = OnlineAlbumArtworkSearchController(env.manager, source, scope, Dispatchers.IO, env.clock)
            val fixture = Fixture(env, source, session, scope)
            fixture.embedder = fixture.embedder()
            fixture.block()
            assertTrue("Nothing is ever requested to embed an image", env.connector.requests.isEmpty())
        } finally {
            scope.cancel()
        }
    }

    // --- Steps -----------------------------------------------------------------------------------------

    private suspend fun Fixture.preview(number: Int = 1): OnlineAlbumArtworkPreview {
        assertTrue(session.open(album))
        session.search("Synthetic Tides", null)
        session.state.first { it.search is OnlineReleaseSearchStatus.Results }
        assertTrue(session.selectRelease(edition))
        session.state.first { it.artwork is OnlineReleaseArtworkStatus.Found }
        return select(number)
    }

    private suspend fun Fixture.select(number: Int): OnlineAlbumArtworkPreview {
        assertTrue(session.selectArtwork(imageId(number)))
        return session.state.mapNotNull { (it.selection?.preview as? OnlineAlbumArtworkPreviewStatus.Ready)?.preview }.first()
    }

    private suspend fun Fixture.review(
        preview: OnlineAlbumArtworkPreview,
        side: AlbumArtworkSide = AlbumArtworkSide.FRONT
    ): AlbumArtworkEmbeddingReview {
        val outcome = embedder.review(preview, side)
        assertTrue("Expected a review, got $outcome", outcome is AlbumArtworkEmbeddingReviewOutcome.Ready)
        return (outcome as AlbumArtworkEmbeddingReviewOutcome.Ready).review
    }

    private suspend fun Fixture.reviewed(number: Int = 1) = review(preview(number))

    /** Confirms [review] for [chosen], accepting whatever that asks for. */
    private fun Fixture.accept(
        review: AlbumArtworkEmbeddingReview,
        chosen: Set<String> = review.choosable,
        onProgress: (Int) -> Unit = {}
    ): Deferred<AlbumArtworkEmbeddingOutcome> = embedder.confirm(review, chosen, review.required(chosen), onProgress)

    private fun AlbumArtworkEmbeddingOutcome.finished(): AlbumArtworkEmbeddingOutcome.Finished {
        assertTrue("Expected files to be processed, got $this", this is AlbumArtworkEmbeddingOutcome.Finished)
        return this as AlbumArtworkEmbeddingOutcome.Finished
    }

    private fun AlbumArtworkEmbeddingOutcome.problem() = (this as? AlbumArtworkEmbeddingOutcome.NotEmbedded)?.problem

    private fun AlbumArtworkEmbeddingReviewOutcome.problem() =
        (this as? AlbumArtworkEmbeddingReviewOutcome.NotReviewed)?.problem

    private fun AlbumArtworkEmbeddingOutcome.Finished.byTrack(): Map<Long, FrontArtworkEmbedResult> =
        results.associate { it.track.song.id to it.result }

    private fun key(id: Long) = songs.single { it.id == id }.membershipKey()

    private fun Fixture.assertNothingWritten() {
        assertTrue(files.committed.isEmpty())
        assertTrue("The library is not read again for nothing", changes.isEmpty())
    }

    private fun Fixture.stagedCount() = env.manager.staging().stagedCount

    // --- Embedding ----------------------------------------------------------------------------------------

    @Test fun exactlyTheVerifiedBytesAreEmbeddedInTheChosenTracksOnly() = embedderTest {
        val preview = preview()
        val verified = preview.file.readBytes()
        val review = review(preview)
        assertEquals(listOf(1L, 2L, 3L), review.tracks.map { it.song.id })
        assertNothingWritten()
        files.whilePreparing = { assertEquals("Released before any music file is touched", 0, stagedCount()) }

        val progress = CopyOnWriteArrayList<Int>()
        val finished = accept(review, setOf(key(1), key(3))) { progress += it }.await().finished()

        assertEquals(mapOf(1L to WRITTEN, 3L to WRITTEN), finished.byTrack())
        assertNull(finished.endedBy)
        assertTrue(finished.libraryRefreshed)
        assertEquals(listOf(1L, 3L), files.committed.map { it.first })
        files.committed.forEach { (_, artwork) ->
            assertArrayEquals(verified, artwork.bytes)
            assertEquals(Triple("image/jpeg", 1_200, 1_200), Triple(artwork.mimeType, artwork.width, artwork.height))
        }
        assertEquals(listOf(1, 2), progress.toList())
        assertEquals(listOf(1L, 3L), changes.single().settled.map { it.id })
        assertFalse(changes.single().needsRecovery)
        assertEquals("Downloaded once, for its preview", 1, source.staged.size)
        assertEquals(OnlineAlbumArtworkPreviewStatus.Claimed, session.state.value.selection?.preview)
    }

    @Test fun aPngStaysAPng() {
        val source = FakeOnlineAlbumArtworkSource(OnlineAlbumArtworkFeatureAvailability.SYNTHETIC_SOURCE_ID, isSynthetic = true)
        val image = png(700, 650)
        source.stage = { operation, _, _ -> OnlineCatalogResult.Found(operation.stageLocal(image, "image/png")!!) }
        embedderTest(source) {
            accept(reviewed(), setOf(key(1))).await().finished()
            val artwork = files.committed.single().second
            assertArrayEquals(image, artwork.bytes)
            assertEquals(Triple("image/png", 700, 650), Triple(artwork.mimeType, artwork.width, artwork.height))
        }
    }

    @Test fun realFilesOfEveryFormatAreWrittenThroughTheJournaledWriter() = embedderTest {
        val music = folder.newFolder("music")
        val work = folder.newFolder("work")
        val playback = PlaybackFileUsage()
        val paths = listOf(
            LyricsAudioFixtures.mp3(music), LyricsAudioFixtures.flac(music), LyricsAudioFixtures.m4a(music),
            ArtworkContainerFixtures.wav(music), ArtworkContainerFixtures.aiff(music), ArtworkContainerFixtures.oggVorbis(music),
            File(music, "synthetic.opus").apply { writeBytes(ByteArray(64)) }
        )
        val real = paths.mapIndexed { index, file -> song(index + 1L, FOLDER).copy(filePath = file.absolutePath) }
        library = AlbumArtworkTracks(album, real)
        embedder = embedder(
            TagEditorRepository(
                EmbeddedLyricsRecovery(work, MetadataFileWriteLocks(), playback = playback)::isPending,
                ArtworkMetadataFileWriter(work, EmbeddedLyricsWriteHooks.NONE, playback)
            ).frontArtworkFiles()
        )
        val preview = preview()
        val verified = preview.file.readBytes()
        val review = review(preview)
        val opus = review.tracks.last()
        assertEquals(AlbumArtworkTrackObstacle.UNSUPPORTED_FORMAT to "OPUS", opus.obstacle to opus.format)
        assertEquals("Each has an embedded front already", 6, review.replacing(review.choosable))

        val finished = accept(review).await().finished()
        assertEquals(finished.toString(), 6, finished.count(WRITTEN))
        paths.dropLast(1).forEach { file ->
            val first = EmbeddedPictureInventory.list(MetadataTagIO.readTag(file)!!).first()
            assertArrayEquals(file.name, verified, first.data)
        }
        assertArrayEquals(ByteArray(64), paths.last().readBytes())
        assertTrue(work.list()!!.isEmpty())
    }

    // --- Back covers ----------------------------------------------------------------------------------------

    @Test fun aBackCoverIsWrittenOnlyToMp3AndFlacFilesWithAFront() = embedderTest {
        val music = folder.newFolder("music")
        val work = folder.newFolder("work")
        val playback = PlaybackFileUsage()
        val paths = listOf(
            LyricsAudioFixtures.mp3(music),
            LyricsAudioFixtures.flac(
                music,
                pictures = listOf(
                    LyricsAudioFixtures.flacPicture(LyricsAudioFixtures.ARTWORK),
                    LyricsAudioFixtures.flacPicture(png(20, 20), pictureType = 4, description = "Old back")
                )
            ),
            LyricsAudioFixtures.mp3(music, "no-front.mp3", frames = LyricsAudioFixtures.defaultId3Frames(4).dropLast(1)),
            LyricsAudioFixtures.m4a(music), ArtworkContainerFixtures.wav(music)
        )
        library = AlbumArtworkTracks(
            album, paths.mapIndexed { index, file -> song(index + 1L, FOLDER).copy(filePath = file.absolutePath) }
        )
        embedder = embedder(
            TagEditorRepository(
                EmbeddedLyricsRecovery(work, MetadataFileWriteLocks(), playback = playback)::isPending,
                ArtworkMetadataFileWriter(work, EmbeddedLyricsWriteHooks.NONE, playback)
            ).frontArtworkFiles()
        )
        val preview = preview(number = 2)
        val verified = preview.file.readBytes()
        val review = review(preview, AlbumArtworkSide.BACK)
        assertEquals(
            listOf(
                null, null, AlbumArtworkTrackObstacle.NO_FRONT_COVER,
                AlbumArtworkTrackObstacle.UNSUPPORTED_FORMAT, AlbumArtworkTrackObstacle.UNSUPPORTED_FORMAT
            ),
            review.tracks.map { it.obstacle }
        )
        assertEquals("Only an existing back cover is replaced", 1, review.replacing(review.choosable))
        val untouched = paths.drop(2).map { it.readBytes() }

        assertEquals(mapOf(1L to WRITTEN, 2L to WRITTEN), accept(review).await().finished().byTrack())
        paths.take(2).forEach { file ->
            val pictures = EmbeddedPictureInventory.list(MetadataTagIO.readTag(file)!!)
            assertEquals(file.name, listOf(3, 4), pictures.map { it.pictureType })
            assertArrayEquals(file.name, LyricsAudioFixtures.ARTWORK, pictures[0].data)
            assertArrayEquals(file.name, verified, pictures[1].data)
        }
        paths.drop(2).zip(untouched).forEach { (file, before) -> assertArrayEquals(file.name, before, file.readBytes()) }
        assertEquals(listOf(1L, 2L), changes.single().settled.map { it.id })
        assertTrue(work.list()!!.isEmpty())
    }

    @Test fun aBackCoverHasItsOwnAcknowledgements() = embedderTest {
        files.inspections[1] = FakeFrontArtworkFiles.writable(hasFrontCover = true)
        files.inspections[2] = FakeFrontArtworkFiles.writable(hasFrontCover = true, hasBackCover = true)
        files.inspections[3] = FrontArtworkInspection.AmbiguousFrontCover
        val review = review(preview(number = 1), AlbumArtworkSide.BACK)
        assertEquals(AlbumArtworkTrackObstacle.AMBIGUOUS_FRONT_COVER, review.tracks.last().obstacle)
        assertEquals(setOf(SIDE_NOT_REPORTED, SYNTHETIC_BECOMES_PART_OF_FILES), review.required(setOf(key(1))))
        val all = setOf(REPLACES_EMBEDDED_BACK, SIDE_NOT_REPORTED, SYNTHETIC_BECOMES_PART_OF_FILES)
        assertEquals("A front cover is never replaced", all, review.required(review.choosable))
        all.forEach { left ->
            val asked = embedder.confirm(review, review.choosable, all - left).await()
            assertEquals(setOf(left), (asked as AlbumArtworkEmbeddingOutcome.AcknowledgementRequired).missing)
        }
        assertNothingWritten()

        val back = review(select(2), AlbumArtworkSide.BACK)
        assertEquals("A reported back cover", setOf(SYNTHETIC_BECOMES_PART_OF_FILES), back.required(setOf(key(1))))
        accept(back).await().finished()
        assertEquals(List(2) { AlbumArtworkSide.BACK }, files.sides.toList())
    }

    @Test fun aStoppedBackCoverEmbeddingReportsEachFile() = embedderTest {
        files.results[1] = RESTORED
        files.whileCommitting = { if (it.id == 2L) embedder.cancel() }
        val finished = accept(review(preview(number = 2), AlbumArtworkSide.BACK)).await().finished()
        assertEquals(mapOf(1L to RESTORED, 2L to WRITTEN, 3L to CANCELLED), finished.byTrack())
        assertEquals(AlbumArtworkEmbeddingProblem.CANCELLED, finished.endedBy)
        assertEquals("Restored files are read again too", listOf(1L, 2L), changes.single().settled.map { it.id })
    }

    // --- The decision ---------------------------------------------------------------------------------------

    @Test fun everythingRequiredIsAcceptedBeforeAnyFileIsTouched() = embedderTest {
        files.inspections[2] = FakeFrontArtworkFiles.writable(hasFrontCover = true)
        val review = reviewed(number = 2)
        assertTrue(review.isSynthetic)
        assertEquals(
            "Only replacing depends on the choice",
            setOf(SIDE_NOT_REPORTED, SYNTHETIC_BECOMES_PART_OF_FILES), review.required(setOf(key(1)))
        )
        val all = setOf(REPLACES_EMBEDDED_FRONT, SIDE_NOT_REPORTED, SYNTHETIC_BECOMES_PART_OF_FILES)
        assertEquals(all, review.required(review.choosable))
        assertEquals(1, review.replacing(review.choosable))

        all.forEach { left ->
            val asked = embedder.confirm(review, review.choosable, all - left).await()
            assertEquals(setOf(left), (asked as AlbumArtworkEmbeddingOutcome.AcknowledgementRequired).missing)
        }
        assertNothingWritten()
        assertTrue(review.preview.isAvailable)
        assertEquals("The decision stayed open", 3, embedder.confirm(review, review.choosable, all).await().finished().count(WRITTEN))
    }

    @Test fun tracksThatCannotBeChangedCannotBeChosen() = embedderTest {
        files.inspections[1] = FrontArtworkInspection.UnsupportedFormat
        files.inspections[2] = FrontArtworkInspection.RecoveryPending
        val review = reviewed()
        assertEquals(setOf(key(3)), review.choosable)
        assertEquals(
            listOf(AlbumArtworkTrackObstacle.UNSUPPORTED_FORMAT, AlbumArtworkTrackObstacle.RECOVERY_PENDING, null),
            review.tracks.map { it.obstacle }
        )
        listOf(emptySet(), setOf(key(1)), setOf(key(2), key(3)), setOf("unknown")).forEach { chosen ->
            assertEquals(AlbumArtworkEmbeddingProblem.NO_TRACKS_CHOSEN, accept(review, chosen).await().problem())
        }
        assertNothingWritten()
        assertEquals(mapOf(3L to WRITTEN), accept(review).await().finished().byTrack())
    }

    @Test fun aReviewIsUsedOnceAndOnlyWhileItIsTheCurrentOne() = embedderTest {
        val preview = preview()
        val superseded = review(preview)
        val declined = review(preview)
        assertEquals(AlbumArtworkEmbeddingProblem.STALE_REVIEW, accept(superseded).await().problem())
        embedder.dismiss(declined)
        assertEquals(AlbumArtworkEmbeddingProblem.STALE_REVIEW, accept(declined).await().problem())
        assertNothingWritten()
        assertTrue("The session still holds the preview", preview.isAvailable)

        val review = review(preview)
        accept(review).await().finished()
        assertEquals(AlbumArtworkEmbeddingProblem.STALE_REVIEW, accept(review).await().problem())
        assertEquals(3, files.committed.size)
    }

    // --- The preview -------------------------------------------------------------------------------------------

    @Test fun aUsedPreviewNeedsANewSelection() = embedderTest {
        val preview = preview()
        accept(review(preview), setOf(key(1))).await().finished()
        assertEquals(AlbumArtworkEmbeddingProblem.PREVIEW_UNAVAILABLE, embedder.review(preview, AlbumArtworkSide.FRONT).problem())
        assertEquals("Not downloaded again by itself", 1, source.staged.size)
        accept(review(select(1)), setOf(key(2))).await().finished()
        assertEquals(2, source.staged.size)
    }

    @Test fun aPreviewUsedByAnotherOperationMeanwhileIsNotEmbedded() = embedderTest {
        val review = reviewed()
        assertTrue(session.claimPreview(review.preview))
        try {
            assertEquals(AlbumArtworkEmbeddingProblem.PREVIEW_UNAVAILABLE, accept(review).await().problem())
        } finally {
            review.preview.release()
        }
        assertNothingWritten()
        assertEquals(1, source.staged.size)
    }

    @Test fun anExpiredOrDeletedPreviewIsNotEmbedded() = embedderTest {
        val expired = reviewed()
        env.clock.advance(OnlineAlbumArtworkSearchController.PREVIEW_LIFETIME_MILLIS)
        assertEquals(AlbumArtworkEmbeddingProblem.PREVIEW_UNAVAILABLE, accept(expired).await().problem())
        val deleted = review(select(1))
        assertTrue(deleted.preview.file.delete())
        assertEquals(AlbumArtworkEmbeddingProblem.PREVIEW_UNAVAILABLE, accept(deleted).await().problem())
        assertNothingWritten()
        assertEquals(0, stagedCount())
    }

    @Test fun onlyTheVerifiedImageIsEmbedded() = embedderTest {
        listOf(jpeg(900, 900), "not an image".toByteArray(), ByteArray(0)).forEach { other ->
            val review = reviewed()
            review.preview.file.writeBytes(other)
            assertEquals(AlbumArtworkEmbeddingProblem.PREVIEW_ALTERED, accept(review).await().problem())
            assertNothingWritten()
            assertEquals(0, stagedCount())
        }
    }

    // --- The album ------------------------------------------------------------------------------------------------

    @Test fun aChangedAlbumIsNotWrittenAndThePreviewIsKept() = embedderTest {
        val preview = preview()
        listOf(
            AlbumArtworkTracks(album, songs + song(4, FOLDER)), AlbumArtworkTracks(album, songs.drop(1)), null
        ).forEach { changed ->
            library = AlbumArtworkTracks(album, songs)
            val review = review(preview)
            library = changed
            assertEquals(AlbumArtworkEmbeddingProblem.ALBUM_CHANGED, accept(review).await().problem())
        }
        assertEquals(AlbumArtworkEmbeddingProblem.ALBUM_CHANGED, embedder.review(preview, AlbumArtworkSide.FRONT).problem())
        assertNothingWritten()
        library = AlbumArtworkTracks(album, songs)
        assertEquals(3, accept(review(preview)).await().finished().count(WRITTEN))
    }

    @Test fun aTrackThatMovedOrLeftMeanwhileIsNotWritten() = embedderTest {
        fun moved(song: Song) = song.copy(filePath = song.filePath + ".moved")
        val review = reviewed()
        files.whilePreparing = { song ->
            // The second is elsewhere before its turn; the third leaves while its write is prepared.
            if (song.id == 1L) library = AlbumArtworkTracks(album, listOf(songs[0], moved(songs[1]), songs[2]))
            if (song.id == 3L) library = AlbumArtworkTracks(album, songs.take(2))
        }
        val finished = accept(review).await().finished()
        assertEquals(mapOf(1L to WRITTEN, 2L to FILE_CHANGED, 3L to FILE_CHANGED), finished.byTrack())
        assertNull("Nobody stopped it", finished.endedBy)
        assertEquals(listOf(1L, 3L), files.asked.toList())
        assertEquals(listOf(1L), files.committed.map { it.first })
    }

    // --- Several files -----------------------------------------------------------------------------------------------

    @Test fun eachFileHasItsOwnResultAndNoneIsTriedTwice() {
        FrontArtworkEmbedResult.entries.filter { it != CANCELLED }.forEach { result ->
            embedderTest {
                files.results[2] = result
                val finished = accept(reviewed()).await().finished()
                assertEquals(mapOf(1L to WRITTEN, 2L to result, 3L to WRITTEN), finished.byTrack())
                assertNull(finished.endedBy)
                assertEquals(listOf(1L, 2L, 3L), files.asked.toList())
                val settled = if (result == WRITTEN || result == RESTORED) listOf(1L, 2L, 3L) else listOf(1L, 3L)
                assertEquals("$result", settled, changes.single().settled.map { it.id })
                assertEquals(
                    "$result", result == RECOVERY_REQUIRED || result == FrontArtworkEmbedResult.RECOVERY_PENDING,
                    changes.single().needsRecovery
                )
            }
        }
    }

    @Test fun unchangedFilesNeedNoRefresh() = embedderTest {
        songs.forEach { files.results[it.id] = UNCHANGED }
        val finished = accept(reviewed()).await().finished()
        assertEquals(3, finished.count(UNCHANGED))
        assertTrue(finished.libraryRefreshed && changes.isEmpty())
    }

    @Test fun aRefreshThatDidNotHappenIsReportedAndTheWritesStand() = embedderTest {
        listOf<() -> Boolean>({ false }, { error("Synthetic refresh failure") }).forEach { failing ->
            refresh = failing
            val finished = accept(reviewed()).await().finished()
            assertEquals(3, finished.count(WRITTEN))
            assertFalse(finished.libraryRefreshed)
        }
    }

    // --- Cancellation and authorization ---------------------------------------------------------------------------------

    @Test fun cancellingKeepsWhatIsWrittenAndStopsTheRest() = embedderTest {
        val review = reviewed()
        files.whilePreparing = { if (it.id == 2L) embedder.cancel() }
        val finished = accept(review).await().finished()
        assertEquals(mapOf(1L to WRITTEN, 2L to CANCELLED, 3L to CANCELLED), finished.byTrack())
        assertEquals(AlbumArtworkEmbeddingProblem.CANCELLED, finished.endedBy)
        assertEquals(listOf(1L, 2L), files.asked.toList())
        assertEquals(listOf(1L), changes.single().settled.map { it.id })
        assertEquals(0, stagedCount())
    }

    @Test fun aWritePastItsCommitBoundaryIsSettledBeforeStopping() = embedderTest {
        val review = reviewed()
        files.results[2] = RESTORED
        files.whileCommitting = { if (it.id == 2L) embedder.cancel() }
        val finished = accept(review).await().finished()
        assertEquals(mapOf(1L to WRITTEN, 2L to RESTORED, 3L to CANCELLED), finished.byTrack())
        assertEquals(listOf(1L, 2L), changes.single().settled.map { it.id })
    }

    @Test fun cancellingBeforeTheFirstCommitChangesNothing() = embedderTest {
        val review = reviewed()
        files.whilePreparing = { embedder.cancel() }
        assertEquals(AlbumArtworkEmbeddingProblem.CANCELLED, accept(review).await().problem())
        assertNothingWritten()
        assertEquals(0, stagedCount())
    }

    @Test fun revocationStopsTheRestEvenIfAccessReturns() {
        listOf(false, true).forEach { returns ->
            embedderTest {
                val review = reviewed()
                files.whilePreparing = {
                    if (it.id == 2L) runBlocking {
                        env.policy.setFeatureEnabled(feature, false)
                        if (returns) env.policy.setFeatureEnabled(feature, true)
                    }
                }
                val finished = accept(review).await().finished()
                assertEquals(mapOf(1L to WRITTEN, 2L to CANCELLED, 3L to CANCELLED), finished.byTrack())
                assertEquals(AlbumArtworkEmbeddingProblem.NOT_AUTHORIZED, finished.endedBy)
                assertEquals(listOf(1L), changes.single().settled.map { it.id })
            }
        }
    }

    @Test fun revocationEndsAReviewForGood() = embedderTest {
        val review = reviewed()
        env.policy.setFeatureEnabled(feature, false)
        env.policy.setFeatureEnabled(feature, true)
        assertEquals(AlbumArtworkEmbeddingProblem.NOT_AUTHORIZED, accept(review).await().problem())
        assertEquals(AlbumArtworkEmbeddingProblem.NOT_AUTHORIZED, embedder.review(review.preview, AlbumArtworkSide.FRONT).problem())
        assertNothingWritten()
        assertEquals(0, stagedCount())
    }

    @Test fun anEndingOwnerStillLearnsWhatWasWritten() = embedderTest {
        val review = reviewed()
        files.whilePreparing = { if (it.id == 2L) scope.cancel() }
        val finished = accept(review).await().finished()
        assertEquals(mapOf(1L to WRITTEN, 2L to CANCELLED, 3L to CANCELLED), finished.byTrack())
        assertEquals(AlbumArtworkEmbeddingProblem.CANCELLED, finished.endedBy)
    }

    @Test fun nothingElseStartsWhileFilesAreChanged() = embedderTest {
        val review = reviewed()
        val seen = CopyOnWriteArrayList<AlbumArtworkEmbeddingProblem?>()
        files.whileCommitting = {
            if (it.id == 1L) runBlocking {
                seen += accept(review).await().problem()
                seen += embedder.review(review.preview, AlbumArtworkSide.FRONT).problem()
            }
        }
        assertEquals(3, accept(review).await().finished().count(WRITTEN))
        assertEquals(List(2) { AlbumArtworkEmbeddingProblem.IN_PROGRESS }, seen.toList())
        assertEquals(3, files.committed.size)
    }

    // --- Synthetic images ------------------------------------------------------------------------------------------------

    @Test fun syntheticImagesAreNotEmbeddedOutsideDebugBuildsOrWithoutTheSource() = embedderTest {
        val preview = preview()
        listOf(
            embedder(allowsSynthetic = false),
            embedder(availability = OnlineAlbumArtworkFeatureAvailability.decide(providerApproved = false, development = null))
        ).forEach { restricted ->
            assertEquals(AlbumArtworkEmbeddingProblem.SOURCE_NOT_AVAILABLE, restricted.review(preview, AlbumArtworkSide.FRONT).problem())
        }
        assertNothingWritten()
        assertTrue(preview.isAvailable)
    }

    private companion object {
        const val FOLDER = "Music/Artist/Album"
    }
}
