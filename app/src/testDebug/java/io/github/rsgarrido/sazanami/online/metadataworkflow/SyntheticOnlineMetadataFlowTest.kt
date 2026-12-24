package io.github.rsgarrido.sazanami.online.metadataworkflow

import io.github.rsgarrido.sazanami.data.ArtworkContainerFixtures
import io.github.rsgarrido.sazanami.data.LeadingTag
import io.github.rsgarrido.sazanami.data.LyricsAudioFixtures
import io.github.rsgarrido.sazanami.data.ReviewedMetadataField
import io.github.rsgarrido.sazanami.data.ReviewedTextWriteResult
import io.github.rsgarrido.sazanami.data.StoredValuePlace
import io.github.rsgarrido.sazanami.online.metadata.OnlineMetadataProposalStatus
import io.github.rsgarrido.sazanami.online.metadata.OnlineMetadataSelectionShortcut
import io.github.rsgarrido.sazanami.online.metadata.SyntheticOnlineMetadataSource
import io.github.rsgarrido.sazanami.online.metadataapplication.OnlineMetadataAcknowledgement
import io.github.rsgarrido.sazanami.online.metadataapplication.OnlineMetadataApplicationOutcome
import io.github.rsgarrido.sazanami.online.metadatasearch.OnlineMetadataStep
import java.io.File
import kotlinx.coroutines.delay
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

/** The debug build's whole flow with its own synthetic source: search to a changed, verified music file. */
class SyntheticOnlineMetadataFlowTest {
    @get:Rule val folder = TemporaryFolder()

    private val source = SyntheticOnlineMetadataSource
    private val prefix = ArtworkContainerFixtures.id3Tag(listOf(LyricsAudioFixtures.id3Text(3, "TIT2", "Leading title")))

    private fun flac(directory: File) = LyricsAudioFixtures.flac(
        directory,
        comments = listOf("TITLE" to "Synthetic Song", "ARTIST" to "Synthetic Artist", "ALBUM" to "Old album", "LYRICS" to "Kept lyrics")
    )

    @Test fun syntheticValuesReachAFileOnlyWithTheirWarningAccepted() = metadataWorkflowTest(folder, source, asksForAccess = true, audio = ::flac) {
        compare(source.recordingId(1), source.releaseId(1), source.trackId(1, 1, 3))
        assertTrue(comparison.origin.isSynthetic)
        assertEquals(OnlineMetadataProposalStatus.UNCHANGED, proposal(ReviewedMetadataField.TITLE).status)
        select(ReviewedMetadataField.ALBUM, ReviewedMetadataField.TRACK_NUMBER)
        val confirming = review()
        assertEquals(
            setOf(OnlineMetadataAcknowledgement.REGROUPS_TRACK, OnlineMetadataAcknowledgement.WRITES_SYNTHETIC_DATA),
            confirming.review.required
        )
        host.acknowledge(confirming.review, OnlineMetadataAcknowledgement.REGROUPS_TRACK, true)
        host.confirm(confirming.review)
        delay(50)
        assertFalse((state!!.write as OnlineMetadataWriteStatus.Confirming).canConfirm)
        assertUntouched()

        confirm(confirming.review)
        val request = untilAsked()
        assertUntouched()
        host.takeAccessRequest(request)
        host.onAccessResult(request, granted = true)
        assertEquals(
            OnlineMetadataApplicationOutcome.Finished(ReviewedTextWriteResult.WRITTEN, libraryRefreshed = true), untilEnded().outcome
        )
        val after = read()
        assertEquals(listOf("Synthetic Album"), after.valuesOf(ReviewedMetadataField.ALBUM))
        assertEquals(listOf("3"), after.valuesOf(ReviewedMetadataField.TRACK_NUMBER))
        assertTrue("Not selected", after.valuesOf(ReviewedMetadataField.DATE).isEmpty())
        assertTrue("Lyrics stay", "Kept lyrics" in String(file.readBytes(), Charsets.UTF_8))
        assertEquals(listOf(song), published.single().first)
    }

    @Test fun whatWasSelectedAtOnceIsWrittenWithEveryWarningAndNothingElse() = metadataWorkflowTest(folder, source, audio = ::flac) {
        compare(source.recordingId(1), source.releaseId(1), source.trackId(1, 1, 3))
        assertTrue(comparison.selected.isEmpty())
        host.selectFields(OnlineMetadataSelectionShortcut.MISSING)
        until { it.comparison?.selected?.isNotEmpty() == true }
        assertFalse("The file has an album", comparison.selected.any { it.field == ReviewedMetadataField.ALBUM })
        host.selectFields(OnlineMetadataSelectionShortcut.ALL_AVAILABLE)
        until { state -> state.comparison?.selected?.any { it.field == ReviewedMetadataField.ALBUM } == true }
        assertEquals(
            // The title and the artist are the same already, and the date is given twice.
            ReviewedMetadataField.entries - setOf(ReviewedMetadataField.TITLE, ReviewedMetadataField.ARTIST, ReviewedMetadataField.DATE),
            comparison.selected.map { it.field }
        )
        val review = review().review
        assertEquals(
            setOf(OnlineMetadataAcknowledgement.REGROUPS_TRACK, OnlineMetadataAcknowledgement.WRITES_SYNTHETIC_DATA), review.required
        )
        assertUntouched()
        confirm(review)
        assertEquals(ReviewedTextWriteResult.WRITTEN, (untilEnded().outcome as OnlineMetadataApplicationOutcome.Finished).result)
        val after = read()
        review.changes.forEach { assertEquals("${it.field}", listOf(it.value), after.valuesOf(it.field)) }
        assertEquals(listOf("Synthetic Song"), after.valuesOf(ReviewedMetadataField.TITLE))
        assertTrue("Left to the user", after.valuesOf(ReviewedMetadataField.DATE).isEmpty())
        assertTrue("Lyrics stay", "Kept lyrics" in String(file.readBytes(), Charsets.UTF_8))
    }

    @Test fun aTagBeforeTheFlacStreamIsDisclosedAndStaysAsItIs() = metadataWorkflowTest(
        folder, source, audio = { directory -> flac(directory).apply { writeBytes(prefix + readBytes()) } }
    ) {
        compare(source.recordingId(1), source.releaseId(1), source.trackId(1, 1, 3))
        assertEquals(LeadingTag.READ, comparison.leadingTag)
        val title = proposal(ReviewedMetadataField.TITLE)
        assertEquals(listOf("Leading title" to StoredValuePlace.LEADING_ID3), title.remaining.map { it.text to it.place })
        select(ReviewedMetadataField.ALBUM)
        confirm(review().review)
        assertEquals(ReviewedTextWriteResult.WRITTEN, (untilEnded().outcome as OnlineMetadataApplicationOutcome.Finished).result)
        assertArrayEquals(prefix, file.readBytes().copyOf(prefix.size))
        assertEquals(listOf("Synthetic Album"), read().valuesOf(ReviewedMetadataField.ALBUM))
    }

    @Test fun moreReleasesAreListedOnlyOnRequestAndNoneReplacesAnother() = metadataWorkflowTest(folder, source) {
        open()
        host.search("Anything", "Anyone", null)
        until { it.session.recordings is OnlineMetadataStep.Done }
        host.selectRecording(source.recordingId(1))
        val first = until { it.session.releases is OnlineMetadataStep.Done }.session.releases as OnlineMetadataStep.Done
        assertTrue(first.value.hasMore)
        assertEquals(2, first.value.matches.size)
        host.loadMoreReleases()
        val all = until { ((it.session.releases as? OnlineMetadataStep.Done)?.value?.matches?.size ?: 0) > 2 }
        assertNull(all.session.selectedRelease)
        host.selectRecording(source.recordingId(9))
        val unusable = until {
            it.session.selectedRecording?.candidate?.recording?.id == source.recordingId(9) && it.session.releases is OnlineMetadataStep.Done
        }.session.releases as OnlineMetadataStep.Done
        // The first one is answered with another release, which is not shown in its place.
        host.selectRelease(unusable.value.matches.first().release.id)
        until { it.session.tracks is OnlineMetadataStep.Rejected }
        assertEquals(unusable.value.matches.first().release.id, state!!.session.selectedRelease?.release?.id)
        assertNull(state!!.comparison)
    }
}
