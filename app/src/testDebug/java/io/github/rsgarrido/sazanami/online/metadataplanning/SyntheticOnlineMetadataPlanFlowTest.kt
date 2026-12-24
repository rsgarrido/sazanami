package io.github.rsgarrido.sazanami.online.metadataplanning

import io.github.rsgarrido.sazanami.data.AlbumArtworkFixtures
import io.github.rsgarrido.sazanami.data.BatchTargetResolution
import io.github.rsgarrido.sazanami.data.BatchTargetResolver
import io.github.rsgarrido.sazanami.data.EmbeddedMetadataReview
import io.github.rsgarrido.sazanami.data.ReviewedMetadataField
import io.github.rsgarrido.sazanami.data.resolveLibraryAlbums
import io.github.rsgarrido.sazanami.online.OnlineClientTestEnvironment
import io.github.rsgarrido.sazanami.online.OnlineClientTestEnvironment.Companion.consented
import io.github.rsgarrido.sazanami.online.OnlineFeature
import io.github.rsgarrido.sazanami.online.catalog.OnlineCatalogFailureReason
import io.github.rsgarrido.sazanami.online.metadata.OnlineMetadataFixtures.baseline
import io.github.rsgarrido.sazanami.online.metadata.OnlineMetadataFixtures.reviewed
import io.github.rsgarrido.sazanami.online.metadata.SyntheticOnlineMetadataSource
import io.github.rsgarrido.sazanami.online.metadatasearch.OnlineMetadataMismatch
import io.github.rsgarrido.sazanami.online.metadatasearch.OnlineMetadataStep
import io.github.rsgarrido.sazanami.online.onlineClientTest
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import org.junit.Assert.assertEquals
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

/** Albums planned with the debug build's synthetic releases, as the interface will drive it. Nothing is sent. */
class SyntheticOnlineMetadataPlanFlowTest {
    @get:Rule val folder = TemporaryFolder()

    private val source = SyntheticOnlineMetadataSource

    /** What one local file holds of its track. */
    private class Local(val title: String?, val number: Int?, val seconds: Int, val disc: Int? = null, val artist: String? = "Synthetic Artist")

    private inner class Fixture(val env: OnlineClientTestEnvironment, scope: CoroutineScope, private val files: List<Local>) {
        private val songs = files.mapIndexed { index, file ->
            AlbumArtworkFixtures.song(index + 1L, "Music/Synthetic", title = "File ${index + 1}", duration = file.seconds * 1_000L)
        }
        val controller = OnlineMetadataPlanController(
            env.manager, source, scope,
            reviewTrack = { song -> EmbeddedMetadataReview.Read(held(song.id.toInt())) },
            resolver = BatchTargetResolver { _, current -> BatchTargetResolution.Resolved(current.first()) }
        )
        val group: OnlinePlanGroup get() = controller.state.value.groups.single()
        val matching: OnlineAlbumMatching get() = (group.matching as OnlineMetadataStep.Done).value
        val statuses: List<OnlineTrackMatchStatus> get() = matching.files.map { it.assessment.status }

        private fun held(number: Int) = with(files[number - 1]) {
            reviewed(
                *listOfNotNull(
                    title?.let { ReviewedMetadataField.TITLE to listOf(it) },
                    artist?.let { ReviewedMetadataField.ARTIST to listOf(it) },
                    this.number?.let { ReviewedMetadataField.TRACK_NUMBER to listOf("$it") },
                    disc?.let { ReviewedMetadataField.DISC_NUMBER to listOf("$it") }
                ).toTypedArray(),
                baseline = baseline("file $number")
            )
        }

        suspend fun choose(release: Int) {
            assertEquals(OnlinePlanOpening.OPENED, controller.openAlbum(resolveLibraryAlbums(songs).single()))
            env.eventually { group.suggested != null }
            assertTrue(controller.search(group.id, "Synthetic Album", null))
            env.eventually { group.releases is OnlineMetadataStep.Done }
            if ((group.releases as OnlineMetadataStep.Done).value.matches.none { it.release.id == source.releaseId(release) }) {
                assertTrue(controller.loadMoreReleases(group.id))
                env.eventually { (group.releases as OnlineMetadataStep.Done).value.matches.any { it.release.id == source.releaseId(release) } }
            }
            assertTrue(controller.selectRelease(group.id, source.releaseId(release)))
            env.eventually { group.matching != OnlineMetadataStep.Running }
        }

        /** The place each file is mapped to, as disc and position. */
        fun places() = matching.files.map { file -> file.mapping?.occurrence?.let { it.medium.position to it.track.position } }
    }

    private fun flowTest(vararg files: Local, block: suspend Fixture.() -> Unit) =
        onlineClientTest(folder.root, record = consented(setOf(OnlineFeature.METADATA))) { env ->
            val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
            try {
                Fixture(env, scope, files.toList()).block()
                assertTrue("Nothing was sent", env.connector.requests.isEmpty())
            } finally {
                scope.cancel()
            }
        }

    private val wholeAlbum = arrayOf(
        Local("Synthetic Track 1-1", 1, 180), Local("Synthetic Track 1-2", 2, 180), Local("Synthetic Song", 3, 213), Local("Synthetic Track 1-4", 4, 181)
    )

    @Test fun aCompleteAlbumIsPlannedMarkedSynthetic() = flowTest(*wholeAlbum) {
        choose(1)
        assertEquals((1..4).map { 1 to it }, places())
        assertTrue(controller.preparePlan(group.id))
        env.eventually { group.plan is OnlineMetadataPlanStatus.Ready }
        val plan = (group.plan as OnlineMetadataPlanStatus.Ready).plan
        assertTrue(plan.origin.isSynthetic)
        assertEquals(4, plan.comparisons.size)
        assertTrue(plan.comparisons.all { it.selected.isEmpty() })
    }

    @Test fun anotherEditionIsMatchedByItsOwnOrder() = flowTest(*wholeAlbum) {
        choose(18)
        assertEquals("Its first two tracks changed places", listOf(1 to 2, 1 to 1, 1 to 3, 1 to 4), places())
        assertEquals("The bonus track", listOf(5), matching.freePlaces.map { it.track.position })
    }

    @Test fun discsAreToldApart() = flowTest(
        Local("Synthetic Theme", 1, 120, disc = 1), Local("Synthetic Interlude", 2, 61, disc = 1),
        Local("Synthetic Theme", 1, 120, disc = 2), Local("Synthetic Interlude", 2, 62, disc = 2)
    ) {
        choose(19)
        assertEquals(listOf(1 to 1, 1 to 2, 2 to 1, 2 to 2), places())
    }

    @Test fun repeatedTitlesWithoutNumbersAndStrangersAreLeftToTheUser() = flowTest(
        Local("Synthetic Interlude", null, 61), Local("Synthetic Theme", null, 120), Local("Something else", 9, 33), Local(null, 3, 240)
    ) {
        choose(19)
        assertEquals(
            mapOf(OnlineTrackMatchStatus.AMBIGUOUS to 3, OnlineTrackMatchStatus.UNMATCHED to 1), statuses.groupingBy { it }.eachCount()
        )
        assertTrue(places().all { it == null })
    }

    @Test fun compilationsAndConflictsAreJudgedTrackByTrack() = flowTest(
        Local("Synthetic Morning", 1, 201, artist = "Synthetic Duo"),
        Local("Synthetic Noon (feat. Synthetic Guest)", 2, 187, artist = "Synthetic Trio"),
        Local("Synthetic Song", 3, 213)
    ) {
        choose(17)
        assertEquals(listOf(OnlineTrackMatchStatus.STRONG, OnlineTrackMatchStatus.STRONG, OnlineTrackMatchStatus.CONFLICT), statuses)
        assertEquals(
            "Another artist, and another length",
            setOf(OnlineMatchSignal.ARTIST, OnlineMatchSignal.DURATION), matching.files[2].assessment.candidates.single().conflicting
        )
    }

    @Test fun aReleaseThatWasReplacedOrIsGoneIsNotUsed() = flowTest(*wholeAlbum) {
        choose(12)
        assertEquals(OnlineMetadataMismatch.DIFFERENT_RELEASE, (group.matching as OnlineMetadataStep.Rejected).mismatch)
        choose(14)
        assertSame(OnlineMetadataStep.NotFound, group.matching)
        choose(15)
        assertEquals(OnlineCatalogFailureReason.MALFORMED_RESPONSE, (group.matching as OnlineMetadataStep.Failed).failure?.reason)
    }
}
