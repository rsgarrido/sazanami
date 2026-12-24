package io.github.rsgarrido.sazanami.online.metadata

import io.github.rsgarrido.sazanami.R
import io.github.rsgarrido.sazanami.data.EmbeddedMetadataReview
import io.github.rsgarrido.sazanami.data.ReviewedMetadataField
import io.github.rsgarrido.sazanami.online.OnlineClientTestEnvironment
import io.github.rsgarrido.sazanami.online.OnlineClientTestEnvironment.Companion.completed
import io.github.rsgarrido.sazanami.online.OnlineClientTestEnvironment.Companion.consented
import io.github.rsgarrido.sazanami.online.OnlineFeature
import io.github.rsgarrido.sazanami.online.OnlineOperationResult
import io.github.rsgarrido.sazanami.online.catalog.OnlineCatalogFailureReason
import io.github.rsgarrido.sazanami.online.catalog.OnlineCatalogResult
import io.github.rsgarrido.sazanami.online.metadatasearch.OnlineLocalTrackStatus
import io.github.rsgarrido.sazanami.online.metadatasearch.OnlineMetadataComparisonStatus
import io.github.rsgarrido.sazanami.online.metadatasearch.OnlineMetadataSearchController
import io.github.rsgarrido.sazanami.online.metadatasearch.OnlineMetadataStep
import io.github.rsgarrido.sazanami.online.musicbrainz.MusicBrainzRecordingSearchPage
import io.github.rsgarrido.sazanami.online.musicbrainz.MusicBrainzRecordingSearchQuery
import io.github.rsgarrido.sazanami.online.musicbrainz.MusicBrainzReleaseBrowsePage
import io.github.rsgarrido.sazanami.online.musicbrainz.MusicBrainzReleaseSearchPage
import io.github.rsgarrido.sazanami.online.musicbrainz.MusicBrainzReleaseSearchQuery
import io.github.rsgarrido.sazanami.online.musicbrainz.MusicBrainzReleaseTracks
import io.github.rsgarrido.sazanami.online.musicbrainz.MusicBrainzReleaseTracksLookup
import io.github.rsgarrido.sazanami.online.onlineClientTest
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

/** The debug build's synthetic source inside real operations. Every scripted connector stays empty. */
class SyntheticOnlineMetadataSourceTest {
    @get:Rule val folder = TemporaryFolder()

    private val metadata = OnlineFeature.METADATA
    private val source = SyntheticOnlineMetadataSource

    private fun syntheticTest(block: suspend OnlineClientTestEnvironment.() -> Unit) =
        onlineClientTest(folder.root, record = consented(setOf(metadata))) { env ->
            env.block()
            assertTrue("Nothing was sent", env.connector.requests.isEmpty())
        }

    private suspend fun OnlineClientTestEnvironment.search(tags: String = "", offset: Int = 0) = completed(
        start(metadata) { source.findRecordings(this, MusicBrainzRecordingSearchQuery("Edited $tags", "Edited"), offset) }.await()
    )

    private suspend fun OnlineClientTestEnvironment.recordings(tags: String = "", offset: Int = 0): MusicBrainzRecordingSearchPage =
        (search(tags, offset) as OnlineCatalogResult.Found).value

    private suspend fun OnlineClientTestEnvironment.releases(recording: Int, offset: Int = 0): MusicBrainzReleaseBrowsePage =
        (completed(start(metadata) { source.releasesOf(this, source.recordingId(recording), offset) }.await()) as OnlineCatalogResult.Found).value

    private suspend fun OnlineClientTestEnvironment.lookup(release: Int) =
        completed(start(metadata) { source.tracksOf(this, source.releaseId(release)) }.await())

    private suspend fun OnlineClientTestEnvironment.tracks(release: Int): MusicBrainzReleaseTracks =
        ((lookup(release) as OnlineCatalogResult.Found).value as MusicBrainzReleaseTracksLookup.Matched).tracks

    @Test fun theDevelopmentHookOffersOnlyTheMarkedSyntheticSource() {
        assertSame(source, OnlineMetadataDevelopment.source)
        assertSame(source, OnlineMetadataFeatureAvailability.current.sourceOrNull)
        assertEquals(OnlineMetadataOrigin("synthetic", isSynthetic = true), source.origin)
        assertEquals(R.string.online_metadata_synthetic_notice, source.developmentNoticeRes)
        assertTrue(source.recordingId(1).value.startsWith("00000000-0000-4000-"))
    }

    @Test fun searchesOfferDistinguishableRecordings() = syntheticTest {
        val found = recordings()
        assertEquals(9, found.candidates.map { it.recording.id }.distinct().size)
        assertTrue("What was typed is not echoed", found.candidates.none { "Edited" in it.recording.title })
        val (exact, namesake, live, remix) = found.candidates
        assertEquals(exact.recording.title, namesake.recording.title)
        assertTrue(exact.recording.credit?.text != namesake.recording.credit?.text)
        fun variants(index: Int) = OnlineRecordingMatch(found.candidates[index], OnlineDurationEvidence(213_000L, null)).variants
        assertEquals(setOf(OnlineMetadataVariant.STANDARD, OnlineMetadataVariant.COMPILATION), variants(0))
        assertEquals(setOf(OnlineMetadataVariant.LIVE), variants(2))
        assertEquals(setOf(OnlineMetadataVariant.REMIX), variants(3))
        assertTrue(live.recording.disambiguation != null && remix.recording.disambiguation != null)
        assertEquals("Synthetic Artist feat. Synthetic Guest & Synthetic Choir", found.candidates[5].recording.credit?.text)
        with(found.candidates[6].recording) { assertNull(credit ?: lengthMillis ?: disambiguation ?: firstReleaseDate) }
        assertEquals(OnlineDurationAgreement.FAR_APART, OnlineDurationEvidence(213_000L, found.candidates[7].recording.lengthMillis).agreement)
        assertEquals(found.candidates.map { it.recording.id }, recordings().candidates.map { it.recording.id })
    }

    @Test fun tagsChooseTheOutcomeOfASearch() = syntheticTest {
        assertTrue(recordings("#empty").candidates.isEmpty())
        assertEquals(1, recordings("#single").candidates.size)
        val first = recordings("#many")
        assertEquals(5 to 5, first.candidates.size to first.nextOffset)
        assertNull(recordings("#many", offset = 5).nextOffset)
        mapOf(
            "#offline" to OnlineCatalogFailureReason.OFFLINE,
            "#cooldown" to OnlineCatalogFailureReason.RATE_LIMITED,
            "#malformed" to OnlineCatalogFailureReason.MALFORMED_RESPONSE
        ).forEach { (tag, reason) -> assertEquals(reason, (search(tag) as OnlineCatalogResult.Failed).failure.reason) }
        val crash = start(metadata) { source.findRecordings(this, MusicBrainzRecordingSearchQuery("#crash", "a"), 0) }.await()
        assertTrue(crash is OnlineOperationResult.Failed)
        val slow = start(metadata) { source.findRecordings(this, MusicBrainzRecordingSearchQuery("#slow", "a"), 0) }
        slow.cancel()
        assertSame(OnlineOperationResult.Cancelled, slow.await())
    }

    @Test fun releasesComeInShortPages() = syntheticTest {
        val first = releases(1)
        assertEquals(listOf(4, 2, 2), listOf(first.totalCount, first.releases.size, first.nextOffset))
        val second = releases(1, offset = 2)
        assertNull(second.nextOffset)
        val all = first.releases + second.releases
        assertEquals("Three editions of one album and a compilation", listOf(3, 1), all.groupBy { it.releaseGroupId }.map { it.value.size })
        assertEquals("1998-11", all[1].date)
        assertEquals("Various Artists", all[3].artistCredit)
        assertEquals(2, releases(6).releases.single().labels.size)
        with(releases(7).releases.single()) {
            assertNull(artistCredit ?: country ?: status ?: group)
            assertEquals("1999-05", date)
        }
    }

    @Test fun tracksShowTheExactPlaces() = syntheticTest {
        val vinyl = tracks(2).occurrencesOf(source.recordingId(1)).single().track
        assertEquals("B1" to 3, vinyl.number to vinyl.position)
        assertEquals(
            "Both discs",
            listOf(1 to 2, 2 to 4),
            tracks(7).occurrencesOf(source.recordingId(5)).map { it.medium.position to it.track.position }
        )
        assertEquals("Synthetic Song (single edit)", tracks(5).occurrencesOf(source.recordingId(1)).single().track.title)
        assertTrue(tracks(13).occurrencesOf(source.recordingId(9)).isEmpty())
        assertTrue((lookup(12) as OnlineCatalogResult.Found).value is MusicBrainzReleaseTracksLookup.DifferentRelease)
        assertSame(OnlineCatalogResult.NotFound, lookup(14))
        assertEquals(OnlineCatalogFailureReason.MALFORMED_RESPONSE, (lookup(15) as OnlineCatalogResult.Failed).failure.reason)
    }

    private suspend fun OnlineClientTestEnvironment.searchAlbums(tags: String = "", offset: Int = 0) = completed(
        start(metadata) { source.findReleases(this, MusicBrainzReleaseSearchQuery("Edited $tags", "Edited"), offset) }.await()
    )

    private suspend fun OnlineClientTestEnvironment.albums(tags: String = "", offset: Int = 0): MusicBrainzReleaseSearchPage =
        (searchAlbums(tags, offset) as OnlineCatalogResult.Found).value

    @Test fun albumSearchesOfferEditionsThatAreToldApart() = syntheticTest {
        val first = albums()
        assertEquals(listOf(13, 10, 10), listOf(first.totalCount, first.candidates.size, first.nextOffset))
        val rest = albums(offset = 10)
        assertNull(rest.nextOffset)
        val all = (first.candidates + rest.candidates).map { it.release }
        assertEquals(13, all.map { it.id }.distinct().size)
        assertTrue("What was typed is not echoed", all.none { "Edited" in it.title })
        assertEquals("Four editions of one album", 4, all.count { it.releaseGroupId == all.first().releaseGroupId })
        assertEquals(all.map { it.id }, (albums().candidates + albums(offset = 10).candidates).map { it.release.id })
        assertTrue(albums("#empty").candidates.isEmpty())
        assertEquals(1, albums("#single").candidates.size)
        assertEquals(5, albums("#many").nextOffset)
        assertEquals(OnlineCatalogFailureReason.MALFORMED_RESPONSE, (searchAlbums("#malformed") as OnlineCatalogResult.Failed).failure.reason)
        val slow = start(metadata) { source.findReleases(this, MusicBrainzReleaseSearchQuery("#slow"), 0) }
        slow.cancel()
        assertSame(OnlineOperationResult.Cancelled, slow.await())
    }

    @Test fun albumsHaveWhatMatchingHasToCopeWith() = syntheticTest {
        assertEquals("Another artist for each track", 5, tracks(17).media.single().tracks.map { it.credit?.text }.distinct().size)
        val variations = tracks(19)
        assertEquals("A repeated recording", 2, variations.media.flatMap { it.tracks }.groupBy { it.recording.id }.values.maxOf { it.size })
        assertEquals("A repeated title", 3, variations.media.flatMap { it.tracks }.count { it.title == "Synthetic Interlude" })
        assertTrue("Lengths that are not stated", tracks(20).media.single().tracks.any { it.lengthMillis == null && it.credit == null })
        val large = tracks(21).media.flatMap { it.tracks }
        assertEquals(495, large.map { it.id }.distinct().size)
        assertEquals("Another order and one more", 5, tracks(18).media.single().tracks.size)
    }

    /** The whole way through a session for one song, as the interface drives it. */
    @Test fun anExactMatchLeadsToAComparisonMarkedSynthetic() = syntheticTest {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        try {
            val local = OnlineMetadataFixtures.reviewed(
                ReviewedMetadataField.TITLE to listOf("Synthetic Song"), ReviewedMetadataField.ALBUM to listOf("synthetic album")
            )
            val controller = OnlineMetadataSearchController(manager, source, scope, reviewTrack = { EmbeddedMetadataReview.Read(local) })
            controller.open(OnlineMetadataFixtures.song(durationMillis = 213_400L))
            eventually { controller.state.value.local is OnlineLocalTrackStatus.Ready }
            assertTrue(controller.search("Synthetic Song", "Synthetic Artist", null))
            eventually { controller.state.value.recordings is OnlineMetadataStep.Done }
            assertTrue(controller.selectRecording(source.recordingId(1)))
            eventually { controller.state.value.releases is OnlineMetadataStep.Done }
            assertTrue(controller.selectRelease(source.releaseId(1)))
            eventually { controller.state.value.tracks is OnlineMetadataStep.Done }
            assertTrue(controller.selectTrack(source.trackId(release = 1, medium = 1, position = 3)))
            eventually { controller.state.value.comparison is OnlineMetadataComparisonStatus.Ready }
            val comparison = (controller.state.value.comparison as OnlineMetadataComparisonStatus.Ready).comparison
            assertTrue(comparison.origin.isSynthetic)
            assertEquals(OnlineDurationAgreement.CLOSE, comparison.duration.agreement)
            fun status(field: ReviewedMetadataField) = comparison.fields.single { it.field == field }.proposals.first().status
            assertEquals(OnlineMetadataProposalStatus.UNCHANGED, status(ReviewedMetadataField.TITLE))
            assertEquals(OnlineMetadataProposalStatus.CHANGES, status(ReviewedMetadataField.ALBUM))
            assertEquals(OnlineMetadataProposalStatus.ADDS, status(ReviewedMetadataField.TRACK_NUMBER))
            assertTrue(comparison.selected.isEmpty())
        } finally {
            scope.cancel()
        }
    }
}
