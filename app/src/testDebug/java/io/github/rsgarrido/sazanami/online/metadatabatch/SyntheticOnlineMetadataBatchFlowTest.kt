package io.github.rsgarrido.sazanami.online.metadatabatch

import io.github.rsgarrido.sazanami.BuildConfig
import io.github.rsgarrido.sazanami.data.AudioContainerKind
import io.github.rsgarrido.sazanami.data.AudioContainerLayout
import io.github.rsgarrido.sazanami.data.LyricsAudioFixtures
import io.github.rsgarrido.sazanami.data.ReviewedMetadataField
import io.github.rsgarrido.sazanami.data.Song
import io.github.rsgarrido.sazanami.data.membershipKey
import io.github.rsgarrido.sazanami.online.metadata.OnlineMetadataSelectionShortcut
import io.github.rsgarrido.sazanami.online.metadata.SyntheticOnlineMetadataSource
import io.github.rsgarrido.sazanami.online.metadataplanning.OnlineMetadataPlanWarning
import io.github.rsgarrido.sazanami.online.metadataplanning.OnlineTrackAssignment
import io.github.rsgarrido.sazanami.online.metadatasearch.OnlineMetadataStep
import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

/**
 * The debug build's whole flow for an album with its own synthetic source: from a search over the
 * user's own matching, selection and confirmation to changed, verified music files and a library that
 * followed them once. As the interface will drive it. Nothing is sent.
 */
class SyntheticOnlineMetadataBatchFlowTest {
    @get:Rule val folder = TemporaryFolder()

    private val source = SyntheticOnlineMetadataSource
    private val artist = "Synthetic Artist"

    private fun OnlineMetadataBatchFixture.flacSong(number: Int, title: String, millis: Long): Song = song(
        number, LyricsAudioFixtures.flac(
            music, "$number.flac",
            comments = listOf(
                "TITLE" to title, "ARTIST" to artist, "ALBUM" to "Old album", "TRACKNUMBER" to "$number", "COMMENT" to "Kept comment",
                "LYRICS" to "Kept lyrics"
            )
        )
    ).copy(duration = millis)

    private fun OnlineMetadataBatchFixture.mp3Song(number: Int, title: String): Song = song(
        number, LyricsAudioFixtures.mp3(
            music, "$number.mp3", version = 3, id3v1 = false,
            frames = listOf(
                LyricsAudioFixtures.id3Text(3, "TIT2", title), LyricsAudioFixtures.id3Text(3, "TPE1", artist),
                LyricsAudioFixtures.id3Text(3, "TALB", "Old album"), LyricsAudioFixtures.id3Text(3, "TRCK", "$number"),
                LyricsAudioFixtures.id3Uslt(3, "eng", "", "Kept lyrics"), LyricsAudioFixtures.id3Apic(3, LyricsAudioFixtures.ARTWORK)
            )
        )
    )

    /** The album in three formats. Nothing in the last file says which track it is. */
    private suspend fun OnlineMetadataBatchFixture.planAlbum() = plan(
        flacSong(1, "Synthetic Track 1-1", 180_000L), mp3Song(2, "Synthetic Track 1-2"), flacSong(3, "Synthetic Song", 213_000L), song(4, m4a(4)),
        releases = listOf(source.releaseId(1)), title = "Synthetic Album"
    )

    private fun flowTest(block: suspend OnlineMetadataBatchFixture.() -> Unit) =
        batchTest(folder.root, source, allowsSynthetic = BuildConfig.DEBUG, accessGroupSize = 3, needsAccess = { true }, block = block)

    @Test fun anAlbumIsPlannedMatchedSelectedConfirmedWrittenAndPublishedOnce() = flowTest {
        planAlbum()
        val album = groups.single().id
        val suggested = (group(album).matching as OnlineMetadataStep.Done).value.files.map { it.mapping?.track }
        assertEquals("The last one is left to the user", (1..3).map { source.trackId(1, 1, it) } + null, suggested)

        // The user knows which track it is.
        assertEquals(OnlineTrackAssignment.PLACE_TAKEN, discovery.assign(album, songOf(4).membershipKey(), source.trackId(1, 1, 1)))
        assertEquals(OnlineTrackAssignment.ASSIGNED, discovery.assign(album, songOf(4).membershipKey(), source.trackId(1, 1, 4)))
        preparePlan(album)
        assertTrue("Nothing is selected for them", selector.current().songs.none { it.isIncluded || it.comparison.selected.isNotEmpty() })

        val all = keys(1, 2, 3, 4)
        assertTrue(selector.selectFields(all, OnlineMetadataSelectionShortcut.ALL_AVAILABLE))
        assertTrue(selector.setIncluded(all, true))
        val date = proposals(1, ReviewedMetadataField.DATE)
        assertEquals("Stated for the edition and for the album", 2, date.size)
        assertTrue(selector.setSelected(key(1), date.first(), true))
        // One thing the user would rather keep.
        assertTrue(selector.setSelected(key(3), proposals(3, ReviewedMetadataField.PUBLISHER).single(), false))

        val review = review()
        assertEquals(
            setOf(
                OnlineMetadataBatchAcknowledgement.CONTRADICTED_MATCHES, OnlineMetadataBatchAcknowledgement.REGROUPS_TRACKS,
                OnlineMetadataBatchAcknowledgement.WRITES_SYNTHETIC_DATA
            ),
            review.required
        )
        assertTrue(OnlineMetadataPlanWarning.MATCH_CONTRADICTED in review.items.last().warnings)
        assertFalse("Every file of it is given the same album", review.albums.single().mayBeDivided)
        assertFalse(review.albums.single().isIncomplete)
        val synthetic = setOf(OnlineMetadataBatchAcknowledgement.WRITES_SYNTHETIC_DATA)
        assertEquals(OnlineMetadataBatchConfirmation.AcknowledgementRequired(synthetic), applier.confirm(review, review.required - synthetic))
        assertUntouched(1, 2, 3, 4)

        val id = confirm(review)
        assertEquals(listOf(1L, 2L, 3L), applier.takeAccessRequest(id, 0)?.map { it.id })
        applier.onAccessResult(id, 0, granted = true)
        assertUntouched(1, 2, 3, 4)
        val before = (1..4).associateWith { read(it) }
        val copies = (1..4).associateWith { File(folder.root, "copy-$it").apply { writeBytes(originals.getValue(it)) } }
        assertEquals(listOf(4L), applier.takeAccessRequest(id, 1)?.map { it.id })
        applier.onAccessResult(id, 1, granted = true)

        val report = report()
        assertEquals((1..4).associateWith { OnlineMetadataBatchOutcome.WRITTEN }, outcomes(report))
        assertNull(report.stop)
        assertFalse(report.publication.isIncomplete)
        review.items.forEach { item ->
            val number = item.song.id.toInt()
            val after = read(number)
            item.changes.forEach { assertEquals("$number ${it.field}", listOf(it.value), after.valuesOf(it.field)) }
            (ReviewedMetadataField.entries - item.changes.map { it.field }.toSet()).forEach { field ->
                assertEquals("$number $field", before.getValue(number).valuesOf(field), after.valuesOf(field))
            }
            val file = File(item.song.filePath)
            assertTrue(
                "$number keeps its audio",
                AudioContainerLayout.contentPreserved(copies.getValue(number), file, AudioContainerKind.forExtension(file.extension)!!)
            )
            assertEquals("$number keeps its pictures", before.getValue(number).baseline.picturesDigest, after.baseline.picturesDigest)
        }
        assertEquals(List(4) { listOf("Synthetic Album") }, (1..4).map { valuesOf(it, ReviewedMetadataField.ALBUM) })
        assertEquals(listOf("Synthetic Track 1-4"), valuesOf(4, ReviewedMetadataField.TITLE))
        assertEquals(listOf("4"), valuesOf(4, ReviewedMetadataField.TRACK_NUMBER))
        assertTrue("Kept comment" in String(File(songOf(1).filePath).readBytes(), Charsets.UTF_8))
        assertTrue("Left to the user", valuesOf(2, ReviewedMetadataField.DATE).isEmpty())
        assertTrue("Taken back", valuesOf(3, ReviewedMetadataField.PUBLISHER).isEmpty())

        assertEquals("One scan and one refresh for the album", listOf(listOf(1, 2, 3, 4)), scanned.toList())
        assertEquals(listOf(listOf(1, 2, 3, 4)), refreshed.toList())
        assertEquals("One duration for each phase", listOf(4 to 4), timed.map { it.files to it.settled })
        env.eventually { marks.active == null }
    }

    @Test fun withoutTheBuildsPermissionTheSameAlbumStaysAsItIs() = batchTest(folder.root, source, allowsSynthetic = false) {
        planAlbum()
        assertTrue(selector.selectFields(keys(1, 2, 3), OnlineMetadataSelectionShortcut.ALL_AVAILABLE))
        assertTrue(selector.setIncluded(keys(1, 2, 3), true))
        assertEquals(OnlineMetadataBatchProblem.SOURCE_NOT_AVAILABLE, problem())
        assertUntouched(1, 2, 3, 4)
    }
}
