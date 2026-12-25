package io.github.rsgarrido.sazanami.online.metadataworkflow

import io.github.rsgarrido.sazanami.BuildConfig
import io.github.rsgarrido.sazanami.data.LyricsAudioFixtures
import io.github.rsgarrido.sazanami.data.ReviewedMetadataField
import io.github.rsgarrido.sazanami.data.Song
import io.github.rsgarrido.sazanami.data.resolveLibraryAlbums
import io.github.rsgarrido.sazanami.online.metadata.OnlineMetadataFeatureAvailability
import io.github.rsgarrido.sazanami.online.metadata.OnlineMetadataSelectionShortcut
import io.github.rsgarrido.sazanami.online.metadata.SyntheticOnlineMetadataSource
import io.github.rsgarrido.sazanami.online.metadatabatch.OnlineMetadataBatchAcknowledgement
import io.github.rsgarrido.sazanami.online.metadatabatch.OnlineMetadataBatchOutcome
import io.github.rsgarrido.sazanami.online.metadatabatch.OnlineMetadataBatchState
import io.github.rsgarrido.sazanami.online.metadataplanning.OnlineMetadataPlanStatus
import io.github.rsgarrido.sazanami.online.metadatasearch.OnlineLocalTrackStatus
import io.github.rsgarrido.sazanami.online.metadatasearch.OnlineMetadataComparisonStatus
import io.github.rsgarrido.sazanami.online.metadatasearch.OnlineMetadataStep
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

/**
 * The debug build's whole flow for an album as its interface drives it, through the host alone: from the
 * album's menu over its release, its tracks and one song looked up by itself to music files that the
 * guarded writer changed and verified, and a library that followed once. Nothing is sent.
 */
class SyntheticOnlineMetadataBatchWorkflowTest {
    @get:Rule val temporary = TemporaryFolder()

    private val source = SyntheticOnlineMetadataSource
    private val synthetic = OnlineMetadataBatchAcknowledgement.WRITES_SYNTHETIC_DATA

    private fun OnlineMetadataBatchWorkflowFixture.tagged(number: Int, title: String, millis: Long): Song = files.song(
        number, LyricsAudioFixtures.flac(
            files.music, "$number.flac",
            comments = listOf(
                "TITLE" to title, "ARTIST" to "Synthetic Artist", "ALBUM" to "Old album", "TRACKNUMBER" to "$number", "LYRICS" to "Kept lyrics"
            )
        )
    ).copy(duration = millis)

    @Test fun thisBuildOffersItsSyntheticSource() {
        assertSame(source, OnlineMetadataFeatureAvailability.current.sourceOrNull)
    }

    @Test fun anAlbumGoesFromItsMenuToVerifiedFilesAndALibraryThatFollowedOnce() = batchWorkflowTest(
        temporary.root, source, accessGroupSize = 3, needsAccess = { true }, allowsSynthetic = BuildConfig.DEBUG
    ) {
        shelve(
            tagged(1, "Synthetic Track 1-1", 180_000L), tagged(2, "Synthetic Track 1-2", 180_000L), tagged(3, "Synthetic Song", 213_000L),
            // On another release than the rest of the album.
            tagged(8, "Synthetic Refrain", 214_000L)
        )
        openAlbum(resolveLibraryAlbums(files.library).single().key)
        val album = group().id
        act { search(album, "Synthetic Album", "Synthetic Artist") }
        until { it.discovery.groups.single().releases is OnlineMetadataStep.Done }
        assertNull("Several editions, and none is chosen", group().selectedRelease)
        act { selectRelease(album, source.releaseId(1)) }
        until { it.discovery.groups.single().matching is OnlineMetadataStep.Done }
        assertEquals((1..3).associateWith { source.trackId(1, 1, it) } + (8 to null), places())
        act { confirmSuggestions(album) }
        assertEquals("Song 8 is still the user's to decide on", listOf(true, true, true, null), matching().files.map { it.mapping?.isChosen })

        // The one song by itself, whose track then belongs to the same plan.
        act { lookUp(key(8)) }
        until { it.lookup?.session?.local is OnlineLocalTrackStatus.Ready }
        act { searchSong("Synthetic Refrain", "Synthetic Artist", null) }
        until { it.lookup?.session?.recordings is OnlineMetadataStep.Done }
        act { selectRecording(source.recordingId(5)) }
        until { it.lookup?.session?.releases is OnlineMetadataStep.Done }
        act { selectReleaseOfRecording(source.releaseId(7)) }
        until { it.lookup?.session?.tracks is OnlineMetadataStep.Done }
        act { selectTrack(source.trackId(7, 1, 2)) }
        until { it.lookup?.session?.comparison is OnlineMetadataComparisonStatus.Ready }
        act { useFinding() }
        until { it.lookup == null && it.discovery.groups.getOrNull(1)?.plan is OnlineMetadataPlanStatus.Ready }
        compare()
        files.assertUntouched(1, 2, 3, 8)

        val all = keys(1, 2, 3, 8)
        assertEquals(all, state.selection.songs.map { it.key }.toSet())
        assertTrue("Nothing is selected for the user", state.selection.songs.none { it.isIncluded || it.comparison.selected.isNotEmpty() })
        act { selectFields(all, OnlineMetadataSelectionShortcut.ALL_AVAILABLE) }
        act { setIncluded(all, true) }
        val review = review()
        assertTrue(synthetic in review.required)
        (review.required - synthetic).forEach { act { acknowledge(review, it, true) } }
        act { confirm(review) }
        assertSame("Not without knowing that the values are made up", OnlineMetadataBatchState.Idle, batches.current)
        act { acknowledge(review, synthetic, true) }
        act { confirm(review) }

        assertEquals(listOf(1, 2, 3), answer(granted = true))
        files.assertUntouched(1, 2, 3, 8)
        assertEquals(listOf(8), answer(granted = true))
        val report = report()
        assertEquals(listOf(1, 2, 3, 8).associateWith { OnlineMetadataBatchOutcome.WRITTEN }, files.outcomes(report))
        assertNull(report.stop)
        assertFalse(report.publication.isIncomplete)
        review.items.forEach { item ->
            item.changes.forEach { change ->
                assertEquals("${item.song.id} ${change.field}", listOf(change.value), files.valuesOf(item.song.id.toInt(), change.field))
            }
        }
        assertEquals(List(3) { listOf("Synthetic Album") }, (1..3).map { files.valuesOf(it, ReviewedMetadataField.ALBUM) })
        assertEquals(listOf("Synthetic Box"), files.valuesOf(8, ReviewedMetadataField.ALBUM))
        assertEquals("One scan and one refresh for all of them", listOf(listOf(1, 2, 3, 8)), files.scanned.toList())
        assertEquals(listOf(listOf(1, 2, 3, 8)), files.refreshed.toList())
        assertEquals(4, files.commits.get())

        assertEquals(all, state.written)
        host.requestClose()
        untilShown { it == null }
        assertSame(OnlineMetadataBatchState.Idle, batches.current)
    }
}
