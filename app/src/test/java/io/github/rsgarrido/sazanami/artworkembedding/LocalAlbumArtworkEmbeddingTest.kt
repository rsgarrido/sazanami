package io.github.rsgarrido.sazanami.artworkembedding

import android.net.Uri
import androidx.compose.ui.graphics.ImageBitmap
import io.github.rsgarrido.sazanami.artworkembedding.AlbumArtworkEmbeddingAcknowledgement.REPLACES_EMBEDDED_BACK
import io.github.rsgarrido.sazanami.artworkembedding.AlbumArtworkEmbeddingAcknowledgement.REPLACES_EMBEDDED_FRONT
import io.github.rsgarrido.sazanami.data.AlbumArtworkFixtures.identityOf
import io.github.rsgarrido.sazanami.data.AlbumArtworkFixtures.song
import io.github.rsgarrido.sazanami.data.AlbumArtworkSide
import io.github.rsgarrido.sazanami.data.AlbumArtworkSide.BACK
import io.github.rsgarrido.sazanami.data.AlbumArtworkSide.FRONT
import io.github.rsgarrido.sazanami.data.AlbumArtworkTracks
import io.github.rsgarrido.sazanami.data.ArtworkContainerFixtures
import io.github.rsgarrido.sazanami.data.ArtworkMetadataFileWriter
import io.github.rsgarrido.sazanami.data.AudioFileBaseline
import io.github.rsgarrido.sazanami.data.AudioFileRevision
import io.github.rsgarrido.sazanami.data.EmbeddedLyricsFileDigests
import io.github.rsgarrido.sazanami.data.EmbeddedLyricsRecovery
import io.github.rsgarrido.sazanami.data.EmbeddedLyricsWriteHooks
import io.github.rsgarrido.sazanami.data.EmbeddedPictureInventory
import io.github.rsgarrido.sazanami.data.FrontArtworkEmbedResult
import io.github.rsgarrido.sazanami.data.FrontArtworkEmbedResult.CANCELLED
import io.github.rsgarrido.sazanami.data.FrontArtworkEmbedResult.FILE_CHANGED
import io.github.rsgarrido.sazanami.data.FrontArtworkEmbedResult.PLAYBACK_CONFLICT
import io.github.rsgarrido.sazanami.data.FrontArtworkEmbedResult.RECOVERY_REQUIRED
import io.github.rsgarrido.sazanami.data.FrontArtworkEmbedResult.WRITTEN
import io.github.rsgarrido.sazanami.data.FrontArtworkFiles
import io.github.rsgarrido.sazanami.data.LyricsAudioFixtures
import io.github.rsgarrido.sazanami.data.MetadataFileWriteLocks
import io.github.rsgarrido.sazanami.data.MetadataTagIO
import io.github.rsgarrido.sazanami.data.PlaybackFileUsage
import io.github.rsgarrido.sazanami.data.TagEditorRepository
import io.github.rsgarrido.sazanami.data.membershipKey
import io.github.rsgarrido.sazanami.online.albumartworkembedding.FakeFrontArtworkFiles
import io.github.rsgarrido.sazanami.online.artistpictures.ArtistPictureFixtures.jpeg
import io.github.rsgarrido.sazanami.online.artistpictures.ArtistPictureFixtures.png
import io.github.rsgarrido.sazanami.online.artistpictures.ArtistPictureFixtures.webpLossy
import java.io.ByteArrayInputStream
import java.io.File
import java.util.concurrent.CopyOnWriteArrayList
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.jaudiotagger.tag.FieldKey
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.mockito.Mockito.mock

/**
 * Embedding an image from the device, as both entry points drive it. There is no online policy,
 * consent or operation manager anywhere in it, which is how it is composed in every build.
 */
class LocalAlbumArtworkEmbeddingTest {
    @get:Rule val folder = TemporaryFolder()

    private val songs = listOf(song(1, FOLDER), song(2, FOLDER), song(3, FOLDER))
    private val album = identityOf(songs)
    private val uri = mock(Uri::class.java)

    private inner class Fixture(val scope: CoroutineScope, files: FrontArtworkFiles?) {
        val fakes = FakeFrontArtworkFiles()
        @Volatile var library: AlbumArtworkTracks? = AlbumArtworkTracks(album, songs)
        @Volatile var chosenImage: ByteArray = jpeg(1_200, 900)
        @Volatile var whileLoading: suspend () -> Unit = {}
        val changes = CopyOnWriteArrayList<AlbumArtworkFileChanges>()
        val embedding = LocalAlbumArtworkEmbedding(
            AlbumArtworkEmbedder(
                files ?: fakes,
                tracks = { key -> library?.takeIf { it.album.ownerKey == key } },
                afterWrites = { changes += it; true },
                scope = scope
            ),
            LocalAlbumArtworkImages(
                open = {
                    runBlocking { whileLoading() }
                    ByteArrayInputStream(chosenImage)
                },
                decode = { mock(ImageBitmap::class.java) }
            ),
            scope
        )

        val embed get() = embedding.state.value?.embed

        suspend fun until(condition: (LocalAlbumArtworkEmbeddingState) -> Boolean) =
            withTimeout(TIMEOUT) { embedding.state.filterNotNull().first(condition) }

        suspend fun review(side: AlbumArtworkSide): AlbumArtworkEmbedStatus.Confirming {
            assertTrue(embedding.open(album, side, uri))
            return confirming()
        }

        suspend fun confirming() =
            until { it.embed is AlbumArtworkEmbedStatus.Confirming }.embed as AlbumArtworkEmbedStatus.Confirming

        /** Accepts everything required for [chosen], confirms, and returns the request for access. */
        fun confirm(review: AlbumArtworkEmbeddingReview, chosen: Set<String> = review.choosable): AlbumArtworkFileAccess {
            embedding.chooseTracks(review, chosen)
            review.required(chosen).forEach { embedding.acknowledge(review, it, true) }
            val access = embedding.confirm(review)
            assertNotNull("Everything was accepted", access)
            return access!!
        }

        suspend fun finished(): AlbumArtworkEmbeddingOutcome.Finished {
            val ended = until { it.embed is AlbumArtworkEmbedStatus.Finished || it.embed is AlbumArtworkEmbedStatus.NotEmbedded }.embed
            assertTrue("Expected results, got $ended", ended is AlbumArtworkEmbedStatus.Finished)
            return (ended as AlbumArtworkEmbedStatus.Finished).outcome
        }

        suspend fun notEmbedded() = (until { it.embed is AlbumArtworkEmbedStatus.NotEmbedded }.embed as AlbumArtworkEmbedStatus.NotEmbedded).problem

        fun assertNothingWritten() = assertTrue(fakes.asked.isEmpty() && changes.isEmpty())
    }

    private fun embeddingTest(files: FrontArtworkFiles? = null, block: suspend Fixture.() -> Unit) = runBlocking {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        try {
            Fixture(scope, files).block()
        } finally {
            scope.cancel()
        }
    }

    private fun key(id: Long) = songs.single { it.id == id }.membershipKey()

    private fun AlbumArtworkEmbeddingOutcome.Finished.byTrack(): Map<Long, FrontArtworkEmbedResult> =
        results.associate { it.track.song.id to it.result }

    // --- Choosing and deciding -------------------------------------------------------------------------

    @Test fun eachSideIsEmbeddedInTheChosenFilesExactlyAsReviewed() {
        listOf(FRONT, BACK).forEach { side ->
            embeddingTest {
                val original = chosenImage
                val review = review(side).review
                assertNothingWritten()
                assertEquals(Triple("image/jpeg", 1_200, 900), review.source.let { Triple(it.mediaType, it.width, it.height) })
                assertFalse(review.isSynthetic)
                assertTrue("The user chose the image for this side", review.required(review.choosable).isEmpty())
                // The original is replaced after it was reviewed.
                chosenImage = png(10, 10)

                val access = confirm(review, setOf(key(1), key(3)))
                assertEquals("Only the chosen files are asked for", listOf(1L, 3L), access.songs.map { it.id })
                assertNothingWritten()
                embedding.onFileAccess(access.id, granted = true)

                assertEquals(mapOf(1L to WRITTEN, 3L to WRITTEN), finished().byTrack())
                assertEquals(List(2) { side }, fakes.sides.toList())
                fakes.committed.forEach { (_, artwork) -> assertArrayEquals(original, artwork.bytes) }
                assertEquals(listOf(1L, 3L), changes.single().settled.map { it.id })
            }
        }
    }

    @Test fun replacingAnEmbeddedCoverIsAcceptedFirstAndAgainForMoreFiles() {
        listOf(FRONT to REPLACES_EMBEDDED_FRONT, BACK to REPLACES_EMBEDDED_BACK).forEach { (side, replaces) ->
            embeddingTest {
                songs.forEach { fakes.inspections[it.id] = FakeFrontArtworkFiles.writable(hasFrontCover = true, hasBackCover = true) }
                val review = review(side).review
                assertEquals(setOf(replaces), review.required(review.choosable))
                assertNull(embedding.confirm(review))
                embedding.chooseTracks(review, setOf(key(1)))
                embedding.acknowledge(review, replaces, true)
                assertTrue(confirming().canConfirm)
                embedding.chooseTracks(review, setOf(key(1), key(2)))
                assertFalse("It was accepted for one file only", confirming().canConfirm)
                assertNull(embedding.confirm(review))
                assertNothingWritten()
            }
        }
    }

    @Test fun anImageThatCannotBeEmbeddedIsNeverReviewed() = embeddingTest {
        chosenImage = webpLossy(500, 500)
        assertTrue(embedding.open(album, BACK, uri))
        val refused = until { it.image is LocalAlbumArtworkImageStatus.Refused }
        assertEquals(LocalAlbumArtworkImageStatus.Refused(LocalAlbumArtworkImageProblem.UNSUPPORTED_FORMAT), refused.image)
        assertFalse(refused.canReviewAgain)
        embedding.review()
        assertEquals(AlbumArtworkEmbedStatus.Idle, embed)
        assertNothingWritten()
    }

    @Test fun closingDropsTheImageAndItsReview() = embeddingTest {
        val review = review(FRONT).review
        val access = confirm(review)
        embedding.close()
        assertNull(embedding.state.value)
        embedding.onFileAccess(access.id, granted = true)
        assertNull(embedding.confirm(review))
        assertNull(embedding.state.value)
        assertNothingWritten()
    }

    @Test fun anImageThatArrivesAfterItWasClosedOrReplacedIsDropped() = embeddingTest {
        val arrives = CompletableDeferred<Unit>()
        whileLoading = { arrives.await() }
        assertTrue(embedding.open(album, FRONT, uri))
        embedding.close()
        whileLoading = {}
        chosenImage = png(640, 640)
        val review = review(BACK).review
        arrives.complete(Unit)
        delay(50)
        assertEquals("image/png", review.source.mediaType)
        assertEquals(BACK, embedding.state.value?.side)
        assertTrue((embed as AlbumArtworkEmbedStatus.Confirming).review === review)
    }

    // --- Access, stale reviews and stopping -------------------------------------------------------------

    @Test fun withoutAccessNothingIsWrittenAndTheSameImageCanBeReviewedAgain() = embeddingTest {
        val access = confirm(review(BACK).review)
        embedding.onFileAccess(access.id + 1, granted = true)
        assertTrue("Another request's answer", embed is AlbumArtworkEmbedStatus.AwaitingAccess)
        embedding.onFileAccess(access.id, granted = false)
        assertEquals(AlbumArtworkEmbeddingProblem.ACCESS_DENIED, notEmbedded())
        embedding.onFileAccess(access.id, granted = true)
        assertNothingWritten()

        assertTrue(embedding.state.value!!.canReviewAgain)
        embedding.review()
        embedding.onFileAccess(confirm(confirming().review).id, granted = true)
        assertEquals(3, finished().count(WRITTEN))
    }

    @Test fun anAlbumThatChangedSinceTheReviewIsNotWritten() = embeddingTest {
        val access = confirm(review(FRONT).review)
        library = AlbumArtworkTracks(album, songs.dropLast(1))
        embedding.onFileAccess(access.id, granted = true)
        assertEquals(AlbumArtworkEmbeddingProblem.ALBUM_CHANGED, notEmbedded())
        assertNothingWritten()
        embedding.review()
        assertEquals("Reviewed as it is now", listOf(1L, 2L), confirming().review.tracks.map { it.song.id })
    }

    @Test fun stoppingSettlesTheCurrentFileAndReportsEveryOne() = embeddingTest {
        val writing = CompletableDeferred<Unit>()
        val proceed = CompletableDeferred<Unit>()
        fakes.whileCommitting = {
            writing.complete(Unit)
            runBlocking { proceed.await() }
        }
        embedding.onFileAccess(confirm(review(FRONT).review).id, granted = true)
        writing.await()
        // While files are changed it is neither left nor replaced by another one.
        embedding.close()
        assertFalse(embedding.open(album, BACK, uri))
        assertTrue(embedding.state.value!!.isEmbedding)

        embedding.stop()
        assertEquals(AlbumArtworkEmbedStatus.Embedding(done = 0, total = 3, stopping = true), embed)
        proceed.complete(Unit)
        val finished = finished()
        assertEquals(mapOf(1L to WRITTEN, 2L to CANCELLED, 3L to CANCELLED), finished.byTrack())
        assertEquals(AlbumArtworkEmbeddingProblem.CANCELLED, finished.endedBy)
        assertEquals(listOf(1L), changes.single().settled.map { it.id })
        embedding.close()
        assertNull(embedding.state.value)
    }

    @Test fun aFileLeftForRecoveryIsReportedBesideTheOthers() = embeddingTest {
        fakes.results[2] = RECOVERY_REQUIRED
        embedding.onFileAccess(confirm(review(BACK).review).id, granted = true)
        val finished = finished()
        assertEquals(mapOf(1L to WRITTEN, 2L to RECOVERY_REQUIRED, 3L to WRITTEN), finished.byTrack())
        assertNull(finished.endedBy)
        assertTrue(changes.single().needsRecovery)
        assertEquals(listOf(1L, 3L), changes.single().settled.map { it.id })
    }

    @Test fun anEndingOwnerStartsNoOtherFile() = embeddingTest {
        val committed = CompletableDeferred<Unit>()
        fakes.whileCommitting = {
            scope.cancel()
            committed.complete(Unit)
        }
        embedding.onFileAccess(confirm(review(FRONT).review).id, granted = true)
        withTimeout(TIMEOUT) { committed.await() }
        withTimeout(TIMEOUT) { while (changes.isEmpty()) delay(5) }
        delay(50)
        assertEquals(listOf(1L), fakes.committed.map { it.first })
        assertEquals(listOf(1L), fakes.asked.toList())
        assertEquals("What was written is still published, once", listOf(1L), changes.single().settled.map { it.id })
    }

    // --- Real files, through the journaled writer -----------------------------------------------------------

    private val playback = PlaybackFileUsage()
    private val work by lazy { folder.newFolder("work") }
    private val music by lazy { folder.newFolder("music") }

    private fun realFiles() = TagEditorRepository(
        EmbeddedLyricsRecovery(work, MetadataFileWriteLocks(), playback = playback)::isPending,
        ArtworkMetadataFileWriter(work, EmbeddedLyricsWriteHooks.NONE, playback)
    ).frontArtworkFiles()

    private fun Fixture.use(paths: List<File>) {
        library = AlbumArtworkTracks(
            album, paths.mapIndexed { index, file -> song(index + 1L, FOLDER).copy(filePath = file.absolutePath) }
        )
    }

    private fun pictures(file: File) = EmbeddedPictureInventory.list(MetadataTagIO.readTag(file)!!)

    private fun text(file: File) = MetadataTagIO.readTag(file)!!.let { tag ->
        listOf(FieldKey.TITLE, FieldKey.ARTIST, FieldKey.ALBUM, FieldKey.COMMENT, FieldKey.LYRICS).map { tag.getFirst(it).trimEnd('\u0000') }
    }

    /** An MP3 with lyrics, a front cover, a picture of another type and a back cover, and a FLAC with a front. */
    private fun taggedFiles(): List<File> {
        val frames = LyricsAudioFixtures.defaultId3Frames(4) + listOf(
            LyricsAudioFixtures.id3Uslt(4, "eng", "", "Lyrics that must survive"),
            LyricsAudioFixtures.id3Apic(4, png(30, 30), pictureType = 5, description = "Leaflet"),
            LyricsAudioFixtures.id3Apic(4, png(20, 20), pictureType = 4, description = "Old back")
        )
        return listOf(
            LyricsAudioFixtures.mp3(music, frames = frames),
            LyricsAudioFixtures.flac(
                music,
                comments = listOf("TITLE" to "Synthetic wave", "ARTIST" to "Synthetic Artist", "LYRICS" to "Lyrics that must survive")
            )
        )
    }

    private fun assertAudioKept(paths: List<File>) {
        listOf(LyricsAudioFixtures.mpegFrames(), LyricsAudioFixtures.flacFrames()).zip(paths).forEach { (audio, file) ->
            val content = String(file.readBytes(), Charsets.ISO_8859_1)
            assertTrue("${file.name} keeps its audio", String(audio, Charsets.ISO_8859_1) in content)
        }
    }

    @Test fun aBackCoverIsWrittenOnlyToMp3AndFlacAndKeepsEverythingElse() = embeddingTest(realFiles()) {
        val tagged = taggedFiles()
        val others = listOf(
            LyricsAudioFixtures.mp3(music, "no-front.mp3", frames = LyricsAudioFixtures.defaultId3Frames(4).dropLast(1)),
            LyricsAudioFixtures.m4a(music), ArtworkContainerFixtures.wav(music), ArtworkContainerFixtures.oggVorbis(music)
        )
        use(tagged + others)
        val textBefore = tagged.map(::text)
        val othersBefore = others.map { it.readBytes() }
        val review = review(BACK).review
        assertEquals(
            listOf(null, null, AlbumArtworkTrackObstacle.NO_FRONT_COVER) + List(3) { AlbumArtworkTrackObstacle.UNSUPPORTED_FORMAT },
            review.tracks.map { it.obstacle }
        )
        assertEquals(1, review.replacing(review.choosable))

        embedding.onFileAccess(confirm(review).id, granted = true)
        val finished = finished()
        assertEquals(finished.toString(), 2, finished.count(WRITTEN))
        tagged.forEach { file ->
            val pictures = pictures(file)
            assertArrayEquals(file.name, LyricsAudioFixtures.ARTWORK, pictures.single { it.pictureType == 3 }.data)
            assertArrayEquals(file.name, chosenImage, pictures.single { it.pictureType == 4 }.data)
        }
        assertArrayEquals("Other pictures stay", png(30, 30), pictures(tagged[0]).single { it.pictureType == 5 }.data)
        assertEquals(textBefore, tagged.map(::text))
        assertAudioKept(tagged)
        others.zip(othersBefore).forEach { (file, before) -> assertArrayEquals(file.name, before, file.readBytes()) }
        assertTrue("Nothing is left behind", work.list()!!.isEmpty())
        // What an open metadata editor needs to recognize the files again.
        assertEquals(tagged.map { AudioFileRevision.of(it) }, finished.results.ownWrites().map { it.to.revision })
        assertEquals(review.tracks.take(2).map { it.key }, finished.results.ownWrites().map { it.referenceKey })
        assertEquals(tagged.map { EmbeddedLyricsFileDigests.sha256(it) }, finished.results.ownWrites().map { it.to.contentSha256 })
        assertEquals(review.tracks.take(2).map { it.baseline }, finished.results.ownWrites().map { it.from })
    }

    @Test fun aFrontCoverIsWrittenToEverySupportedFormatAndKeepsTheBack() = embeddingTest(realFiles()) {
        val tagged = taggedFiles()
        val paths = tagged + listOf(
            LyricsAudioFixtures.m4a(music), ArtworkContainerFixtures.wav(music), ArtworkContainerFixtures.aiff(music),
            ArtworkContainerFixtures.oggVorbis(music)
        )
        use(paths)
        val textBefore = tagged.map(::text)
        embedding.onFileAccess(confirm(review(FRONT).review).id, granted = true)
        val finished = finished()
        assertEquals(finished.toString(), paths.size, finished.count(WRITTEN))
        paths.forEach { file -> assertEquals(file.name, 1, pictures(file).count { chosenImage.contentEquals(it.data) }) }
        assertArrayEquals(png(20, 20), pictures(tagged[0]).single { it.pictureType == 4 }.data)
        assertArrayEquals(png(30, 30), pictures(tagged[0]).single { it.pictureType == 5 }.data)
        assertEquals(textBefore, tagged.map(::text))
        assertAudioKept(tagged)
    }

    @Test fun onlyWrittenFilesAreVouchedForWhateverBecameOfTheOthers() = embeddingTest {
        fakes.results[2L] = FrontArtworkEmbedResult.RESTORED
        fakes.results[3L] = RECOVERY_REQUIRED
        val review = review(BACK).review
        embedding.onFileAccess(confirm(review).id, granted = true)
        val finished = finished()
        val write = finished.results.ownWrites().single()
        assertEquals(key(1), write.referenceKey)
        assertEquals(AudioFileBaseline(AudioFileRevision(1L, 1L)), write.from)
        assertEquals("As the write reported it", FakeFrontArtworkFiles.settled, write.to)
        // The editor's owner is told with the writes themselves, whether or not a screen is there.
        assertEquals(listOf(key(1)), changes.single().ownWrites.map { it.referenceKey })
    }

    @Test fun aFileInPlaybackOrChangedSinceTheReviewIsLeftAloneAndTheOthersAreWritten() = embeddingTest(realFiles()) {
        val paths = listOf("playing.flac", "changed.flac", "free.flac").map { LyricsAudioFixtures.flac(music, it) }
        use(paths)
        val access = confirm(review(BACK).review)
        paths[1].appendBytes(ByteArray(8))
        val before = paths.take(2).map { it.readBytes() }
        playback.acquire(PlaybackFileUsage.keys(null, paths[0])).use {
            embedding.onFileAccess(access.id, granted = true)
            assertEquals(mapOf(1L to PLAYBACK_CONFLICT, 2L to FILE_CHANGED, 3L to WRITTEN), finished().byTrack())
        }
        paths.zip(before).forEach { (file, bytes) -> assertArrayEquals(file.name, bytes, file.readBytes()) }
        assertArrayEquals(chosenImage, pictures(paths[2]).single { it.pictureType == 4 }.data)
        assertEquals(1, finished().results.ownWrites().size)
    }

    private companion object {
        const val FOLDER = "Music/Album"
        const val TIMEOUT = 20_000L
    }
}
