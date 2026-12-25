package io.github.rsgarrido.sazanami.online.metadataplanning

import io.github.rsgarrido.sazanami.data.ReviewedEmbeddedMetadata
import io.github.rsgarrido.sazanami.data.ReviewedMetadataField
import io.github.rsgarrido.sazanami.data.StoredMetadataField
import io.github.rsgarrido.sazanami.data.StoredMetadataValue
import io.github.rsgarrido.sazanami.data.StoredValuePlace
import io.github.rsgarrido.sazanami.data.toBatchMetadataTargetId
import io.github.rsgarrido.sazanami.online.metadata.OnlineMetadataFixtures.credit
import io.github.rsgarrido.sazanami.online.metadata.OnlineMetadataFixtures.medium
import io.github.rsgarrido.sazanami.online.metadata.OnlineMetadataFixtures.release
import io.github.rsgarrido.sazanami.online.metadata.OnlineMetadataFixtures.reviewed
import io.github.rsgarrido.sazanami.online.metadata.OnlineMetadataFixtures.reviewedStored
import io.github.rsgarrido.sazanami.online.metadata.OnlineMetadataFixtures.song
import io.github.rsgarrido.sazanami.online.metadata.OnlineMetadataFixtures.track
import io.github.rsgarrido.sazanami.online.metadata.OnlineMetadataFixtures.trackId
import io.github.rsgarrido.sazanami.online.metadata.OnlineMetadataFixtures.tracks
import io.github.rsgarrido.sazanami.online.metadata.OnlineMetadataOrigin
import io.github.rsgarrido.sazanami.online.metadata.OnlineMetadataProblem
import io.github.rsgarrido.sazanami.online.metadata.OnlineMetadataProposalStatus
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

/** What a plan says of each file, put together from the comparison single songs have. */
class OnlineMetadataPlanTest {
    private val origin = OnlineMetadataOrigin("test", isSynthetic = true)
    private val found = tracks(
        medium(1, track(1, title = "Song", credit = credit("Artist"))), release = release(title = "Album", artistCredit = "One; Two")
    )

    private fun entry(metadata: ReviewedEmbeddedMetadata, isChosen: Boolean = true): OnlineMetadataPlanEntry {
        val target = song().toBatchMetadataTargetId(metadata.baseline)
        val matcher = OnlineTrackMatcher(found)
        val clues = OnlineTrackClues.of(target, metadata)
        val mapping = OnlineTrackMapping(matcher.evidence(clues, trackId(1))!!, isChosen)
        val comparison = OnlineMetadataPlanner.compare(origin, target, metadata, found, mapping)
        return OnlineMetadataPlanEntry(target, OnlinePlanFileStatus.READY, matcher.match(listOf(clues)).single(), mapping, comparison)
    }

    private fun unmapped() =
        OnlineMetadataPlanEntry(song().toBatchMetadataTargetId(null), OnlinePlanFileStatus.READY, null, mapping = null, comparison = null)

    private fun plan(vararg entries: OnlineMetadataPlanEntry, coversAlbum: Boolean = true) =
        OnlineMetadataPlan(origin, 1L, 2L, found.release, entries.toList(), mayBeIncomplete = false, coversAlbum = coversAlbum)

    @Test fun everyFieldOfAFileIsComparedAndNothingIsSelected() {
        val metadata = reviewed(
            ReviewedMetadataField.TITLE to listOf("Song"), ReviewedMetadataField.ARTIST to listOf("artist"),
            ReviewedMetadataField.ALBUM_ARTIST to listOf("Someone")
        )
        val entry = entry(metadata)
        val comparison = entry.comparison!!
        assertEquals(ReviewedMetadataField.entries.toList(), comparison.fields.map { it.field })
        assertEquals("The exact file and place", metadata.baseline to trackId(1), comparison.target.baseline to comparison.occurrence.track.id)
        assertTrue(comparison.selected.isEmpty())

        val eligible = entry.eligible.associate { it.field to it.status }
        assertEquals(OnlineMetadataProposalStatus.CHANGES, eligible[ReviewedMetadataField.ARTIST])
        assertEquals(OnlineMetadataProposalStatus.ADDS, eligible[ReviewedMetadataField.ALBUM])
        assertEquals("Of this edition and of the first one", 2, entry.eligible.count { it.field == ReviewedMetadataField.DATE })
        assertEquals("Its credit cannot be stored as it is", listOf(ReviewedMetadataField.ALBUM_ARTIST), entry.unsupported.map { it.field })
        assertEquals(OnlineMetadataProblem.CONTAINS_VALUE_SEPARATOR, entry.unsupported.single().problem)
        assertEquals(
            "The same, and what nothing usable is stated for",
            listOf(ReviewedMetadataField.TITLE, ReviewedMetadataField.ALBUM_ARTIST), entry.retained.map { it.field }
        )
        assertFalse("No values in logs", "$entry ${plan(entry)}".contains("Song") || "$entry".contains("Someone"))
    }

    @Test fun warningsSayWhatTheUserShouldLookAt() {
        val clean = entry(reviewed(ReviewedMetadataField.TITLE to listOf("Song"), ReviewedMetadataField.ARTIST to listOf("Artist")))
        assertEquals(setOf(OnlineMetadataPlanWarning.MAY_REGROUP_ALBUM), clean.warnings)

        val suggested = entry(reviewed(ReviewedMetadataField.TITLE to listOf("Song"), ReviewedMetadataField.ARTIST to listOf("Artist")), isChosen = false)
        assertTrue(OnlineMetadataPlanWarning.MATCH_ONLY_SUGGESTED in suggested.warnings)

        val doubted = entry(
            reviewed(
                ReviewedMetadataField.TITLE to listOf("Song (Live)"), ReviewedMetadataField.ARTIST to listOf("Another", "Artists"),
                ReviewedMetadataField.TRACK_NUMBER to listOf("5")
            )
        )
        assertTrue(
            doubted.warnings.containsAll(
                setOf(
                    OnlineMetadataPlanWarning.MATCH_DOUBTFUL, OnlineMetadataPlanWarning.MATCH_CONTRADICTED,
                    OnlineMetadataPlanWarning.REPLACES_SEVERAL_VALUES, OnlineMetadataPlanWarning.MAY_REGROUP_ARTIST
                )
            )
        )

        val inOlderTag = StoredMetadataValue("Older", StoredValuePlace.LEADING_ID3, isReplaced = false)
        val remaining = entry(
            reviewedStored(ReviewedMetadataField.TITLE to StoredMetadataField(listOf(StoredMetadataValue("Sang", StoredValuePlace.TAG), inOlderTag)))
        )
        assertTrue(OnlineMetadataPlanWarning.VALUES_REMAIN in remaining.warnings)
    }

    @Test fun aFileWithoutAPlaceHasAnEntryAndNoProposals() {
        val plan = plan(unmapped())
        val entry = plan.entries.single()
        assertNull(entry.comparison)
        assertTrue(entry.eligible.isEmpty() && entry.unsupported.isEmpty() && entry.retained.isEmpty() && entry.warnings.isEmpty())
        assertTrue(plan.comparisons.isEmpty())
        assertFalse(plan.mayDivideAlbum)
    }

    @Test fun onlyAMappedAndUnchangedFileCanHaveAComparison() {
        val whole = entry(reviewed(ReviewedMetadataField.TITLE to listOf("Song")))
        assertThrows(IllegalArgumentException::class.java) {
            OnlineMetadataPlanEntry(whole.target, OnlinePlanFileStatus.CHANGED, whole.assessment, whole.mapping, whole.comparison)
        }
        assertThrows(IllegalArgumentException::class.java) {
            OnlineMetadataPlanEntry(whole.target, OnlinePlanFileStatus.READY, whole.assessment, null, whole.comparison)
        }
    }

    @Test fun changingOnlyPartOfAnAlbumIsWarnedOf() {
        val mapped = entry(reviewed(ReviewedMetadataField.TITLE to listOf("Song")))
        assertFalse(plan(mapped).mayDivideAlbum)
        assertTrue("Another file of it has no proposal", plan(mapped, unmapped()).mayDivideAlbum)
        assertTrue("Only some of its songs were selected", plan(mapped, coversAlbum = false).mayDivideAlbum)
    }

    // --- The suggested search -------------------------------------------------------------------------

    private fun suggested(vararg files: ReviewedEmbeddedMetadata) =
        OnlineMetadataPlanner.suggestedQuery(files.toList(), limit = 7).let { listOf(it.title, it.artist, it.limit) }

    @Test fun onlyWhatTheFilesAgreeOnIsSuggested() {
        fun file(album: String?, albumArtist: String?, artist: String?) = reviewed(
            *listOfNotNull(
                album?.let { ReviewedMetadataField.ALBUM to listOf(it) },
                albumArtist?.let { ReviewedMetadataField.ALBUM_ARTIST to listOf(it) },
                artist?.let { ReviewedMetadataField.ARTIST to listOf(it) }
            ).toTypedArray()
        )
        assertEquals(listOf("Album", "Band", 7), suggested(file("Album", "Band", "One"), file("ALBUM", null, "Two"), file(null, null, null)))
        assertEquals("Not one of several", listOf("", null, 7), suggested(file("Album", null, "One"), file("Other", null, "Two")))
        assertEquals("One artist throughout", listOf("Album", "One", 7), suggested(file("Album", null, "One"), file("Album", null, "One")))
        assertEquals("No name of a person", listOf("Album", null, 7), suggested(file("Album", "Various Artists", "One")))
        assertEquals("Placeholders", listOf("", null, 7), suggested(file("Unknown Album", "Unknown Artist", null)))
        assertEquals("Nothing was read", listOf("", null, 7), suggested())
    }
}
