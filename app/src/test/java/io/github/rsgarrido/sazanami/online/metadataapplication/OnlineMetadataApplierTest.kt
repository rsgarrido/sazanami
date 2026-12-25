package io.github.rsgarrido.sazanami.online.metadataapplication

import io.github.rsgarrido.sazanami.data.AlbumArtworkFixtures
import io.github.rsgarrido.sazanami.data.ArtworkContainerFixtures
import io.github.rsgarrido.sazanami.data.ArtworkMetadataFileWriter
import io.github.rsgarrido.sazanami.data.EmbeddedLyricsRecovery
import io.github.rsgarrido.sazanami.data.EmbeddedLyricsWriteHooks
import io.github.rsgarrido.sazanami.data.EmbeddedMetadataReview
import io.github.rsgarrido.sazanami.data.EmbeddedMetadataReviewer
import io.github.rsgarrido.sazanami.data.LyricsAudioFixtures
import io.github.rsgarrido.sazanami.data.MetadataFileWriteLocks
import io.github.rsgarrido.sazanami.data.MetadataWriteTimings
import io.github.rsgarrido.sazanami.data.PlaybackFileUsage
import io.github.rsgarrido.sazanami.data.ReviewedEmbeddedMetadata
import io.github.rsgarrido.sazanami.data.ReviewedMetadataField
import io.github.rsgarrido.sazanami.data.ReviewedTextWriteResult
import io.github.rsgarrido.sazanami.data.Song
import io.github.rsgarrido.sazanami.data.TagEditorRepository
import io.github.rsgarrido.sazanami.online.OnlineClientTestEnvironment
import io.github.rsgarrido.sazanami.online.OnlineClientTestEnvironment.Companion.consented
import io.github.rsgarrido.sazanami.online.OnlineFeature
import io.github.rsgarrido.sazanami.online.metadata.FakeOnlineMetadataSource
import io.github.rsgarrido.sazanami.online.metadata.OnlineMetadataComparison
import io.github.rsgarrido.sazanami.online.metadata.OnlineMetadataFeatureAvailability
import io.github.rsgarrido.sazanami.online.metadata.OnlineMetadataFixtures.recordingId
import io.github.rsgarrido.sazanami.online.metadata.OnlineMetadataFixtures.releaseId
import io.github.rsgarrido.sazanami.online.metadata.OnlineMetadataFixtures.trackId
import io.github.rsgarrido.sazanami.online.metadata.OnlineMetadataSelectionShortcut
import io.github.rsgarrido.sazanami.online.metadatasearch.OnlineLocalTrackStatus
import io.github.rsgarrido.sazanami.online.metadatasearch.OnlineMetadataComparisonStatus
import io.github.rsgarrido.sazanami.online.metadatasearch.OnlineMetadataSearchController
import io.github.rsgarrido.sazanami.online.metadatasearch.OnlineMetadataStep
import io.github.rsgarrido.sazanami.online.onlineClientTest
import java.io.File
import java.io.IOException
import java.util.concurrent.CopyOnWriteArrayList
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

/**
 * Selected proposals from a real discovery session into a real file, through the metadata editors'
 * journaled writer. Only the provider is scripted; generated fixtures in a temporary folder only.
 */
class OnlineMetadataApplierTest {
    @get:Rule val temporary = TemporaryFolder()

    private lateinit var music: File
    private lateinit var work: File
    private val metadata = OnlineFeature.METADATA

    @Before fun setUp() {
        music = temporary.newFolder("music")
        work = temporary.newFolder("work")
    }

    private fun flac() = LyricsAudioFixtures.flac(
        music,
        comments = listOf(
            "TITLE" to "Old title", "TITLE" to "Older title", "ARTIST" to "Old artist", "ALBUM" to "Kept album",
            "TRACKNUMBER" to "7", "TRACKTOTAL" to "9", "DATE" to "1998", "LYRICS" to "Kept lyrics"
        )
    )

    private inner class Fixture(
        val env: OnlineClientTestEnvironment,
        val file: File,
        val source: FakeOnlineMetadataSource,
        val scope: CoroutineScope,
        asksForAccess: Boolean,
        allowsSynthetic: Boolean
    ) {
        /** What happens while the private copy is prepared, and after the file was written. */
        @Volatile var whilePreparing: () -> Unit = {}
        @Volatile var afterCommit: () -> Unit = {}
        @Volatile var beforeRestore: () -> Unit = {}
        val playback = PlaybackFileUsage()
        private val hooks = object : EmbeddedLyricsWriteHooks {
            override fun afterStagedWrite(staged: File) = whilePreparing()
            override fun afterCommit(original: File) = afterCommit.invoke()
            override fun beforeRestore(original: File) = beforeRestore.invoke()
        }
        private val repository = TagEditorRepository(
            EmbeddedLyricsRecovery(work, MetadataFileWriteLocks(), playback = playback)::isPending,
            ArtworkMetadataFileWriter(work, hooks, playback)
        )
        val song: Song = AlbumArtworkFixtures.song(1, "Music/Album").copy(filePath = file.absolutePath)
        @Volatile var library: List<Song> = listOf(AlbumArtworkFixtures.song(2, "Music/Album"), song)

        /** What was published: the settled songs, and whether one is left for recovery. */
        val published = CopyOnWriteArrayList<Pair<List<Song>, Boolean>>()
        val timed = CopyOnWriteArrayList<MetadataWriteTimings>()
        val discovery = OnlineMetadataSearchController(env.manager, source, scope, Dispatchers.IO)
        val applier = OnlineMetadataApplier(
            manager = env.manager,
            discovery = discovery,
            availability = OnlineMetadataFeatureAvailability.Available(source),
            files = repository.reviewedTextFiles(),
            library = { library },
            afterWrite = { settled, needsRecovery -> published += settled to needsRecovery; true },
            scope = scope,
            asksForAccess = asksForAccess,
            allowsSynthetic = allowsSynthetic,
            ioDispatcher = Dispatchers.IO,
            onTimed = { timed += it }
        )
        val original: ByteArray = file.readBytes()
        val comparison: OnlineMetadataComparison
            get() = (discovery.state.value.comparison as OnlineMetadataComparisonStatus.Ready).comparison

        suspend fun compare() {
            assertTrue(discovery.open(song))
            env.eventually { discovery.state.value.local is OnlineLocalTrackStatus.Ready }
            assertTrue(discovery.search("Title", "Artist", null))
            env.eventually { discovery.state.value.recordings is OnlineMetadataStep.Done }
            assertTrue(discovery.selectRecording(recordingId(1)))
            env.eventually { discovery.state.value.releases is OnlineMetadataStep.Done }
            assertTrue(discovery.selectRelease(releaseId(1)))
            env.eventually { discovery.state.value.tracks is OnlineMetadataStep.Done }
            assertTrue(discovery.selectTrack(trackId(1)))
            env.eventually { discovery.state.value.comparison is OnlineMetadataComparisonStatus.Ready }
        }

        fun select(vararg fields: ReviewedMetadataField, selected: Boolean = true) = fields.forEach { field ->
            val proposal = comparison.fields.single { it.field == field }.proposals.first()
            assertTrue("$field: ${proposal.problem}", discovery.setSelected(proposal, selected))
        }

        suspend fun review(): OnlineMetadataApplicationReview {
            val outcome = applier.review(comparison)
            assertTrue("Expected a review, got $outcome", outcome is OnlineMetadataReviewOutcome.Ready)
            return (outcome as OnlineMetadataReviewOutcome.Ready).review
        }

        /** A comparison with a new title selected, reviewed. */
        suspend fun reviewedTitle(): OnlineMetadataApplicationReview {
            compare()
            select(ReviewedMetadataField.TITLE)
            return review()
        }

        /** Confirms with everything accepted that [review] asks for. */
        fun confirm(review: OnlineMetadataApplicationReview) = applier.confirm(review, review.required)

        fun read(): ReviewedEmbeddedMetadata = (EmbeddedMetadataReviewer.review(file) as EmbeddedMetadataReview.Read).metadata

        fun assertUntouched() {
            assertArrayEquals(original, file.readBytes())
            assertTrue("Nothing to publish", published.isEmpty())
            assertTrue("Nothing is left behind", work.list()!!.isEmpty())
        }

        fun setAccess(enabled: Boolean) = runBlocking { env.policy.setFeatureEnabled(metadata, enabled) }
    }

    private fun applying(
        file: File = flac(),
        source: FakeOnlineMetadataSource = FakeOnlineMetadataSource(),
        asksForAccess: Boolean = false,
        allowsSynthetic: Boolean = false,
        block: suspend Fixture.() -> Unit
    ) = onlineClientTest(temporary.root, record = consented(setOf(metadata))) { env ->
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        try {
            Fixture(env, file, source, scope, asksForAccess, allowsSynthetic).block()
        } finally {
            scope.cancel()
        }
    }

    private fun notApplied(problem: OnlineMetadataApplicationProblem) = OnlineMetadataApplicationOutcome.NotApplied(problem)
    private fun notReviewed(problem: OnlineMetadataApplicationProblem) = OnlineMetadataReviewOutcome.NotReviewed(problem)
    private val written = OnlineMetadataApplicationOutcome.Finished(ReviewedTextWriteResult.WRITTEN, libraryRefreshed = true)

    // --- What is applied ---------------------------------------------------------------------------------

    @Test fun onlyTheSelectedFieldsAreWrittenAndPublished() = applying {
        compare()
        assertEquals("Nothing is selected to begin with", notReviewed(OnlineMetadataApplicationProblem.NOTHING_SELECTED), applier.review(comparison))
        select(ReviewedMetadataField.TITLE, ReviewedMetadataField.ARTIST, ReviewedMetadataField.TRACK_NUMBER)
        val before = read()
        val requests = source.calls.size
        val review = review()
        assertEquals(listOf("Track title", "Track artist feat. Guest", "1"), review.changes.map { it.value })
        assertEquals("Every title that is removed", listOf("Old title", "Older title"), review.changes.first().current)
        assertEquals(
            setOf(OnlineMetadataAcknowledgement.REGROUPS_TRACK, OnlineMetadataAcknowledgement.REPLACES_SEVERAL_VALUES), review.required
        )
        assertFalse("No values in logs", "title" in review.toString())

        assertEquals(written, confirm(review).await())

        val after = read()
        assertEquals(listOf("Track title"), after.valuesOf(ReviewedMetadataField.TITLE))
        assertEquals(listOf("Track artist feat. Guest"), after.valuesOf(ReviewedMetadataField.ARTIST))
        assertEquals(listOf("1"), after.valuesOf(ReviewedMetadataField.TRACK_NUMBER))
        (ReviewedMetadataField.entries - review.changes.map { it.field }.toSet()).forEach { field ->
            assertEquals("$field", before.valuesOf(field), after.valuesOf(field))
        }
        assertEquals(before.baseline.picturesDigest, after.baseline.picturesDigest)
        assertEquals(listOf(listOf(song) to false), published.toList())
        assertEquals(listOf(1 to 1), timed.map { it.files to it.settled })
        assertEquals("No request is needed for it", requests, source.calls.size)
        assertTrue((applier.state.value as OnlineMetadataApplicationState.Ended).outcome == written)
        applier.dismissOutcome()
        assertSame(OnlineMetadataApplicationState.Idle, applier.state.value)
    }

    @Test fun bothRepresentationsOfAWavFileAreReviewedAndReplaced() {
        val wav = ArtworkContainerFixtures.wav(music)
        applying(file = wav) {
            val review = reviewedTitle()
            assertEquals(listOf("Synthetic title", "Info title"), review.changes.single().current)
            assertTrue(OnlineMetadataAcknowledgement.REPLACES_SEVERAL_VALUES in review.required)
            assertEquals(written, confirm(review).await())
            assertEquals(listOf("Track title"), read().valuesOf(ReviewedMetadataField.TITLE))
            assertEquals(2, read().storedIn(ReviewedMetadataField.TITLE).values.size)
        }
    }

    @Test fun nothingStartsWithoutWhatHasToBeAccepted() = applying {
        val review = reviewedTitle()
        val required = setOf(OnlineMetadataAcknowledgement.REPLACES_SEVERAL_VALUES)
        assertEquals(OnlineMetadataApplicationOutcome.AcknowledgementRequired(required), applier.confirm(review).await())
        assertUntouched()
        assertTrue("The review stays open", applier.isCurrent(review))
        assertEquals(written, confirm(review).await())
    }

    // --- Outdated reviews ----------------------------------------------------------------------------------

    @Test fun anotherSelectionNeedsAnotherReview() = applying {
        val review = reviewedTitle()
        select(ReviewedMetadataField.DATE)
        assertFalse(applier.isCurrent(review))
        // Selecting the same again does not bring the confirmation back.
        select(ReviewedMetadataField.DATE, selected = false)
        assertEquals(notApplied(OnlineMetadataApplicationProblem.STALE_REVIEW), confirm(review).await())
        assertUntouched()
        assertEquals(written, confirm(review()).await())
        assertEquals("The date was not selected in the end", listOf("1998"), read().valuesOf(ReviewedMetadataField.DATE))
    }

    @Test fun selectingSeveralFieldsAtOnceNeedsAnotherReviewToo() = applying {
        val review = reviewedTitle()
        assertTrue(discovery.selectFields(OnlineMetadataSelectionShortcut.ALL_AVAILABLE))
        assertFalse(applier.isCurrent(review))
        assertEquals(notApplied(OnlineMetadataApplicationProblem.STALE_REVIEW), confirm(review).await())
        val second = review()
        assertTrue(discovery.selectFields(OnlineMetadataSelectionShortcut.NONE))
        assertEquals(notApplied(OnlineMetadataApplicationProblem.STALE_REVIEW), confirm(second).await())
        assertUntouched()
    }

    @Test fun anotherResultOrTheEndOfTheSessionEndsAReview() = applying {
        val review = reviewedTitle()
        discovery.clearTrack()
        assertEquals(notApplied(OnlineMetadataApplicationProblem.STALE_REVIEW), confirm(review).await())
        val second = reviewedTitle()
        val compared = comparison
        discovery.close()
        assertEquals(notApplied(OnlineMetadataApplicationProblem.STALE_REVIEW), confirm(second).await())
        assertEquals(notReviewed(OnlineMetadataApplicationProblem.STALE_REVIEW), applier.review(compared))
        assertUntouched()
    }

    @Test fun aFileOrTrackThatChangedIsNotWritten() = applying {
        val review = reviewedTitle()
        val modified = file.lastModified()
        val content = String(file.readBytes(), Charsets.ISO_8859_1)
        file.writeBytes(content.replace("Older title", "Other title").toByteArray(Charsets.ISO_8859_1))
        assertTrue(file.setLastModified(modified))
        val changed = file.readBytes()
        val outcome = confirm(review).await()
        assertTrue(
            "Not written over a hidden change: $outcome",
            outcome == notApplied(OnlineMetadataApplicationProblem.TRACK_CHANGED) ||
                outcome == OnlineMetadataApplicationOutcome.Finished(ReviewedTextWriteResult.FILE_CHANGED, libraryRefreshed = true)
        )
        assertArrayEquals(changed, file.readBytes())
        assertTrue(published.isEmpty())

        val again = reviewedTitle()
        library = library - song
        assertEquals(notApplied(OnlineMetadataApplicationProblem.TRACK_CHANGED), confirm(again).await())
        assertArrayEquals(changed, file.readBytes())
    }

    @Test fun aConfirmationIsUsedOnce() = applying(asksForAccess = true) {
        val review = reviewedTitle()
        val first = confirm(review)
        assertEquals(notApplied(OnlineMetadataApplicationProblem.IN_PROGRESS), confirm(review).await())
        val access = (applier.state.value as OnlineMetadataApplicationState.AwaitingAccess).access
        assertSame(song, applier.takeAccessRequest(access.id))
        applier.onAccessResult(access.id, granted = true)
        assertEquals(written, first.await())
        applier.onAccessResult(access.id, granted = true)
        assertEquals(notApplied(OnlineMetadataApplicationProblem.STALE_REVIEW), confirm(review).await())
        assertEquals("Written once", 1, published.size)
        // The comparison is of the file as it was before.
        assertEquals(notReviewed(OnlineMetadataApplicationProblem.TRACK_CHANGED), applier.review(comparison))
    }

    // --- Access to the file ----------------------------------------------------------------------------------

    @Test fun accessAloneStartsNothing() = applying(asksForAccess = true) {
        val review = reviewedTitle()
        applier.onAccessResult(1L, granted = true)
        assertUntouched()

        val declined = confirm(review)
        val request = (applier.state.value as OnlineMetadataApplicationState.AwaitingAccess).access
        applier.onAccessResult(request.id, granted = true)
        assertFalse("Nobody was asked yet", declined.isCompleted)
        assertSame(song, applier.takeAccessRequest(request.id))
        assertNull("Handed out once", applier.takeAccessRequest(request.id))
        applier.onAccessResult(request.id + 1, granted = true)
        assertFalse("The answer to another request", declined.isCompleted)
        applier.onAccessResult(request.id, granted = false)
        assertEquals(notApplied(OnlineMetadataApplicationProblem.PERMISSION_DECLINED), declined.await())

        val outdated = confirm(review())
        val second = (applier.state.value as OnlineMetadataApplicationState.AwaitingAccess).access
        applier.takeAccessRequest(second.id)
        select(ReviewedMetadataField.DATE)
        applier.onAccessResult(second.id, granted = true)
        assertEquals(notApplied(OnlineMetadataApplicationProblem.STALE_REVIEW), outdated.await())

        val unasked = confirm(review())
        val third = (applier.state.value as OnlineMetadataApplicationState.AwaitingAccess).access
        applier.takeAccessRequest(third.id)
        applier.onAccessRequestFailed(third.id)
        assertEquals(notApplied(OnlineMetadataApplicationProblem.PERMISSION_REQUEST_FAILED), unasked.await())
        assertUntouched()
    }

    // --- Authorization ------------------------------------------------------------------------------------------

    @Test fun turningOnlineAccessOnAgainRevivesNoReview() = applying {
        val review = reviewedTitle()
        val compared = comparison
        setAccess(false)
        assertEquals(notReviewed(OnlineMetadataApplicationProblem.NOT_AUTHORIZED), applier.review(compared))
        setAccess(true)
        assertFalse(applier.isCurrent(review))
        assertEquals(notApplied(OnlineMetadataApplicationProblem.NOT_AUTHORIZED), confirm(review).await())
        assertUntouched()
    }

    @Test fun aChangeWaitingForAccessEndsWithTheAuthorization() = applying(asksForAccess = true) {
        val outcome = confirm(reviewedTitle())
        val request = (applier.state.value as OnlineMetadataApplicationState.AwaitingAccess).access
        applier.takeAccessRequest(request.id)
        setAccess(false)
        setAccess(true)
        applier.onAccessResult(request.id, granted = true)
        assertEquals(notApplied(OnlineMetadataApplicationProblem.NOT_AUTHORIZED), outcome.await())
        assertUntouched()
    }

    @Test fun revocationWhileTheWriteIsPreparedLeavesTheFile() = applying {
        val review = reviewedTitle()
        whilePreparing = { setAccess(false) }
        assertEquals(notApplied(OnlineMetadataApplicationProblem.NOT_AUTHORIZED), confirm(review).await())
        assertUntouched()
    }

    @Test fun closingTheSessionWhileTheWriteIsPreparedLeavesTheFile() = applying {
        val review = reviewedTitle()
        whilePreparing = { discovery.close() }
        assertEquals(notApplied(OnlineMetadataApplicationProblem.STALE_REVIEW), confirm(review).await())
        assertUntouched()
    }

    // --- After the commit boundary ----------------------------------------------------------------------------------

    /** Whatever [interrupt] does once the file was written, the write is finished, published and reported. */
    private fun assertSettled(interrupt: Fixture.() -> Unit) = applying {
        val review = reviewedTitle()
        afterCommit = { interrupt() }
        val outcome = confirm(review).await()
        assertEquals("What became of the library is known as well", written, outcome)
        assertEquals(listOf("Track title"), read().valuesOf(ReviewedMetadataField.TITLE))
        assertEquals(listOf(listOf(song) to false), published.toList())
    }

    @Test fun revocationAfterTheCommitIsReportedAsWritten() = assertSettled { setAccess(false) }

    @Test fun cancellationAfterTheCommitIsReportedAsWritten() = assertSettled { applier.cancel() }

    @Test fun closingTheSessionAfterTheCommitIsReportedAsWritten() = assertSettled { discovery.close() }

    @Test fun aWriteIsPublishedAlsoWithoutTheInterfaceItCameFrom() = assertSettled { scope.cancel() }

    @Test fun cancellingBeforeTheCommitWritesNothing() = applying {
        val review = reviewedTitle()
        whilePreparing = { applier.cancel() }
        assertEquals(notApplied(OnlineMetadataApplicationProblem.CANCELLED), confirm(review).await())
        assertUntouched()
        val dropped = review()
        applier.cancel()
        assertEquals(notApplied(OnlineMetadataApplicationProblem.STALE_REVIEW), confirm(dropped).await())
        assertUntouched()
    }

    @Test fun aFileThatPlaysIsLeftAlone() = applying {
        val review = reviewedTitle()
        playback.acquire(PlaybackFileUsage.keys(null, file)).use {
            assertEquals(
                OnlineMetadataApplicationOutcome.Finished(ReviewedTextWriteResult.PLAYBACK_CONFLICT, libraryRefreshed = true),
                confirm(review).await()
            )
        }
        assertUntouched()
    }

    @Test fun aFailedWriteIsReportedWithWhatBecameOfTheFile() = applying {
        afterCommit = { throw IOException("Synthetic") }
        assertEquals(
            OnlineMetadataApplicationOutcome.Finished(ReviewedTextWriteResult.RESTORED, libraryRefreshed = true),
            confirm(reviewedTitle()).await()
        )
        assertArrayEquals(original, file.readBytes())
        assertEquals("Its modification time may have changed", listOf(listOf(song) to false), published.toList())

        beforeRestore = { throw IOException("Synthetic") }
        assertEquals(
            OnlineMetadataApplicationOutcome.Finished(ReviewedTextWriteResult.RECOVERY_REQUIRED, libraryRefreshed = true),
            confirm(reviewedTitle()).await()
        )
        assertEquals("Offered for recovery, not published", emptyList<Song>() to true, published.last())
    }

    // --- Synthetic values -----------------------------------------------------------------------------------------------

    private fun syntheticSource() = FakeOnlineMetadataSource(OnlineMetadataFeatureAvailability.SYNTHETIC_SOURCE_ID, isSynthetic = true)

    @Test fun syntheticValuesNeedTheirOwnAcknowledgement() = applying(source = syntheticSource(), allowsSynthetic = true) {
        val review = reviewedTitle()
        val synthetic = OnlineMetadataAcknowledgement.WRITES_SYNTHETIC_DATA
        assertTrue(synthetic in review.required)
        assertEquals(
            OnlineMetadataApplicationOutcome.AcknowledgementRequired(setOf(synthetic)),
            applier.confirm(review, review.required - synthetic).await()
        )
        assertUntouched()
        assertEquals(written, confirm(review).await())
    }

    @Test fun otherBuildsNeverWriteSyntheticValues() = applying(source = syntheticSource(), allowsSynthetic = false) {
        compare()
        select(ReviewedMetadataField.TITLE)
        assertEquals(notReviewed(OnlineMetadataApplicationProblem.SOURCE_NOT_AVAILABLE), applier.review(comparison))
        // Nor when a review reaches the backend in some other way.
        val forged = OnlineMetadataApplicationReview(comparison, song, requireNotNull(discovery.authorizationOf(comparison)))
        assertEquals(
            notApplied(OnlineMetadataApplicationProblem.SOURCE_NOT_AVAILABLE),
            applier.confirm(forged, OnlineMetadataAcknowledgement.entries.toSet()).await()
        )
        assertUntouched()
    }
}
