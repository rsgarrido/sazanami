package io.github.rsgarrido.sazanami.online.metadata

import io.github.rsgarrido.sazanami.data.AudioMetadataFormat
import io.github.rsgarrido.sazanami.data.LeadingTag
import io.github.rsgarrido.sazanami.data.ReviewedEmbeddedMetadata
import io.github.rsgarrido.sazanami.data.ReviewedMetadataField
import io.github.rsgarrido.sazanami.data.StoredFieldProblem
import io.github.rsgarrido.sazanami.data.StoredMetadataField
import io.github.rsgarrido.sazanami.data.StoredMetadataValue
import io.github.rsgarrido.sazanami.data.StoredValuePlace
import io.github.rsgarrido.sazanami.data.toBatchMetadataTargetId
import io.github.rsgarrido.sazanami.online.metadata.OnlineMetadataFixtures.credit
import io.github.rsgarrido.sazanami.online.metadata.OnlineMetadataFixtures.medium
import io.github.rsgarrido.sazanami.online.metadata.OnlineMetadataFixtures.release
import io.github.rsgarrido.sazanami.online.metadata.OnlineMetadataFixtures.reviewed
import io.github.rsgarrido.sazanami.online.metadata.OnlineMetadataFixtures.reviewedStored
import io.github.rsgarrido.sazanami.online.metadata.OnlineMetadataFixtures.track
import io.github.rsgarrido.sazanami.online.metadata.OnlineMetadataFixtures.tracks
import io.github.rsgarrido.sazanami.online.musicbrainz.MusicBrainzRelease
import io.github.rsgarrido.sazanami.online.musicbrainz.MusicBrainzReleaseGroup
import io.github.rsgarrido.sazanami.online.musicbrainz.MusicBrainzTrackKind
import io.github.rsgarrido.sazanami.online.musicbrainz.MusicBrainzTrackMedium
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

class OnlineMetadataComparisonTest {
    private val origin = OnlineMetadataOrigin("test", isSynthetic = false)

    private fun compare(
        local: ReviewedEmbeddedMetadata = reviewed(),
        medium: MusicBrainzTrackMedium = medium(1, track(3)),
        release: MusicBrainzRelease = release()
    ): OnlineMetadataComparison {
        val found = tracks(medium, release = release)
        val place = found.occurrencesOf(OnlineMetadataFixtures.recordingId(1)).first()
        val target = OnlineMetadataFixtures.song().toBatchMetadataTargetId(local.baseline)
        return OnlineMetadataComparer.compare(origin, target, local, found, OnlineTrackMatch(place, OnlineDurationEvidence(1L, 2L)))
    }

    private fun OnlineMetadataComparison.field(field: ReviewedMetadataField) = fields.single { it.field == field }
    private fun OnlineMetadataComparison.values(field: ReviewedMetadataField) = field(field).proposals.map { it.kind to it.value }
    private fun OnlineMetadataComparison.only(field: ReviewedMetadataField) = field(field).proposals.single()

    // --- What is proposed --------------------------------------------------------------------------

    @Test fun valuesAreThoseOfTheReleaseAndItsTrackNotOfTheRecording() {
        val comparison = compare()
        assertEquals(
            mapOf(
                ReviewedMetadataField.TITLE to listOf(OnlineMetadataValueKind.TRACK_TITLE to "Track title"),
                ReviewedMetadataField.ARTIST to listOf(OnlineMetadataValueKind.TRACK_ARTIST to "Track artist feat. Guest"),
                ReviewedMetadataField.ALBUM to listOf(OnlineMetadataValueKind.RELEASE_TITLE to "Release title"),
                ReviewedMetadataField.ALBUM_ARTIST to listOf(OnlineMetadataValueKind.RELEASE_ARTIST to "Release artist"),
                ReviewedMetadataField.TRACK_NUMBER to listOf(OnlineMetadataValueKind.TRACK_POSITION to "3"),
                ReviewedMetadataField.TRACK_TOTAL to listOf(OnlineMetadataValueKind.MEDIUM_TRACK_COUNT to "12"),
                ReviewedMetadataField.DISC_NUMBER to listOf(OnlineMetadataValueKind.MEDIUM_POSITION to "1"),
                ReviewedMetadataField.DISC_TOTAL to listOf(OnlineMetadataValueKind.MEDIUM_COUNT to "2"),
                ReviewedMetadataField.DATE to listOf(
                    OnlineMetadataValueKind.RELEASE_DATE to "2018-10", OnlineMetadataValueKind.ORIGINAL_RELEASE_DATE to "1998-10-05"
                ),
                ReviewedMetadataField.PUBLISHER to listOf(OnlineMetadataValueKind.RELEASE_LABEL to "Label")
            ),
            ReviewedMetadataField.entries.associateWith { comparison.values(it) }
        )
    }

    @Test fun whatIsNotStatedProposesNothing() {
        val comparison = compare(
            local = reviewed(ReviewedMetadataField.TITLE to listOf("Kept")),
            medium = medium(1, track(1, title = null, credit = null, position = null, printed = "A1"), trackCount = null),
            release = release(artistCredit = null, date = null, labels = listOf(null, "[no label]"), mediaCount = null, group = null)
        )
        val proposed = comparison.fields.filter { it.proposals.isNotEmpty() }.map { it.field }
        assertEquals("Neither the recording nor the printed number is used", listOf(ReviewedMetadataField.ALBUM, ReviewedMetadataField.DISC_NUMBER), proposed)
        assertEquals("What the file has is still shown", listOf("Kept"), comparison.field(ReviewedMetadataField.TITLE).current)
    }

    @Test fun tracksOutsideTheCountHaveNoNumberOrTotal() {
        listOf(track(1, position = 0, kind = MusicBrainzTrackKind.PREGAP), track(1, position = 13, kind = MusicBrainzTrackKind.DATA)).forEach {
            val comparison = compare(medium = medium(1, it))
            assertTrue(comparison.values(ReviewedMetadataField.TRACK_NUMBER).isEmpty())
            assertTrue(comparison.values(ReviewedMetadataField.TRACK_TOTAL).isEmpty())
        }
        val beyond = compare(medium = medium(3, track(1, position = 13), trackCount = 12), release = release(mediaCount = 2))
        assertEquals("13", beyond.only(ReviewedMetadataField.TRACK_NUMBER).value)
        assertTrue("13 of 12 is never proposed", beyond.values(ReviewedMetadataField.TRACK_TOTAL).isEmpty())
        assertTrue("Nor disc 3 of 2", beyond.values(ReviewedMetadataField.DISC_TOTAL).isEmpty())
    }

    @Test fun severalLabelsAreAlternativesAndNeverJoined() {
        val comparison = compare(release = release(labels = listOf("One", "Two", "One")))
        val (one, two) = comparison.field(ReviewedMetadataField.PUBLISHER).proposals
        assertEquals("One" to "Two", one.value to two.value)
        val changed = comparison.withSelection(one, true)!!.withSelection(two, true)!!
        assertEquals(listOf(two), changed.selected)
    }

    // --- Comparing ---------------------------------------------------------------------------------

    @Test fun identicalChangedAndNewValuesAreToldApart() {
        val comparison = compare(
            reviewed(
                ReviewedMetadataField.TITLE to listOf("Track title"),
                ReviewedMetadataField.ALBUM to listOf("release title"),
                ReviewedMetadataField.ALBUM_ARTIST to listOf("Release artist."),
                ReviewedMetadataField.TRACK_NUMBER to listOf("03")
            )
        )
        assertEquals(OnlineMetadataProposalStatus.UNCHANGED, comparison.only(ReviewedMetadataField.TITLE).status)
        listOf(ReviewedMetadataField.ALBUM, ReviewedMetadataField.ALBUM_ARTIST, ReviewedMetadataField.TRACK_NUMBER).forEach {
            assertEquals("Case, punctuation and digits of $it", OnlineMetadataProposalStatus.CHANGES, comparison.only(it).status)
        }
        assertEquals(OnlineMetadataProposalStatus.ADDS, comparison.only(ReviewedMetadataField.ARTIST).status)
        assertFalse(comparison.only(ReviewedMetadataField.TITLE).isSelectable)
        assertNull(comparison.withSelection(comparison.only(ReviewedMetadataField.TITLE), true))
    }

    @Test fun replacingSeveralValuesSaysSo() {
        val artists = listOf("Track artist feat. Guest", "Another artist")
        val proposal = compare(reviewed(ReviewedMetadataField.ARTIST to artists)).only(ReviewedMetadataField.ARTIST)
        assertEquals("Equal to the first only", OnlineMetadataProposalStatus.CHANGES, proposal.status)
        assertEquals(artists, proposal.current)
        assertTrue(proposal.replacesSeveralValues)
        assertFalse(compare(reviewed(ReviewedMetadataField.ARTIST to listOf("Other"))).only(ReviewedMetadataField.ARTIST).replacesSeveralValues)
    }

    @Test fun valuesThatCannotBeStoredAsTheyAreAreMarkedNotAltered() {
        val comparison = compare(
            medium = medium(1, track(1, title = " Title", credit = credit("A; B"))),
            local = reviewed(format = AudioMetadataFormat.MP3, id3Version = 3)
        )
        fun check(proposal: OnlineMetadataProposal, value: String, problem: OnlineMetadataProblem) {
            assertEquals(value, proposal.value)
            assertEquals(OnlineMetadataProposalStatus.UNREPRESENTABLE to problem, proposal.status to proposal.problem)
            assertNull(comparison.withSelection(proposal, true))
        }
        check(comparison.only(ReviewedMetadataField.TITLE), " Title", OnlineMetadataProblem.SURROUNDING_WHITE_SPACE)
        check(comparison.only(ReviewedMetadataField.ARTIST), "A; B", OnlineMetadataProblem.CONTAINS_VALUE_SEPARATOR)
        val (edition, original) = comparison.field(ReviewedMetadataField.DATE).proposals
        check(edition, "2018-10", OnlineMetadataProblem.DATE_PRECISION)
        assertEquals("A full date has a place there", OnlineMetadataProposalStatus.ADDS, original.status)

        val unknown = compare(reviewed(format = AudioMetadataFormat.UNKNOWN))
        assertTrue(unknown.fields.flatMap { it.proposals }.all { it.problem == OnlineMetadataProblem.FIELD_NOT_SUPPORTED })
    }

    @Test fun partialDatesKeepTheirPrecision() {
        val local = reviewed(ReviewedMetadataField.DATE to listOf("2018"))
        val dates = compare(local, release = release(date = "2018-10", group = MusicBrainzReleaseGroup("Album", emptyList(), "2018")))
            .field(ReviewedMetadataField.DATE).proposals
        assertEquals(listOf("2018-10", "2018"), dates.map { it.value })
        assertEquals(listOf(OnlineMetadataProposalStatus.CHANGES, OnlineMetadataProposalStatus.UNCHANGED), dates.map { it.status })
    }

    // --- Selecting -----------------------------------------------------------------------------------

    @Test fun nothingIsSelectedAndOneFieldHasOneSelection() {
        val comparison = compare()
        assertTrue(comparison.selected.isEmpty())
        val (edition, original) = comparison.field(ReviewedMetadataField.DATE).proposals
        val first = comparison.withSelection(edition, true)!!
        val second = first.withSelection(original, true)!!
        assertEquals(listOf(original), second.selected)
        assertFalse(second.isSelected(edition))
        assertEquals("Deselecting the other one changes nothing", listOf(original), second.withSelection(edition, false)!!.selected)
        assertTrue(second.withSelection(original, false)!!.selected.isEmpty())
        assertTrue("The original stays as it was", comparison.selected.isEmpty())
        assertNull("Of another comparison", comparison.withSelection(compare().only(ReviewedMetadataField.TITLE), true))
    }

    // --- Selecting several at once ---------------------------------------------------------------------

    private val all = OnlineMetadataSelectionShortcut.ALL_AVAILABLE
    private val missing = OnlineMetadataSelectionShortcut.MISSING
    private val none = OnlineMetadataSelectionShortcut.NONE
    private fun OnlineMetadataComparison?.selectedFields() = this?.selected.orEmpty().map { it.field }.toSet()

    @Test fun allAvailableSelectsWhatDiffersAndHasNoAlternative() {
        val comparison = compare(
            reviewed(
                ReviewedMetadataField.TITLE to listOf("Track title"), ReviewedMetadataField.ARTIST to listOf("Old artist"),
                ReviewedMetadataField.TRACK_NUMBER to listOf("1"), ReviewedMetadataField.TRACK_TOTAL to listOf("9")
            )
        )
        assertNull("Nothing to clear", comparison.withShortcut(none))
        val selected = comparison.withShortcut(all)!!
        assertEquals(ReviewedMetadataField.entries.toSet() - ReviewedMetadataField.TITLE - ReviewedMetadataField.DATE, selected.selectedFields())
        assertTrue("The original stays as it was", comparison.selected.isEmpty())
        assertTrue("The dates", selected.leavesChoicesToTheUser)
        assertNull("Nothing more to select", selected.withShortcut(all))
        assertTrue(selected.withShortcut(none)!!.selected.isEmpty())
    }

    @Test fun alternativesAreOnlySelectedByTheUserAndThenKept() {
        val comparison = compare(release = release(labels = listOf("One", "Two")))
        listOf(all, missing).forEach { shortcut ->
            val fields = comparison.withShortcut(shortcut).selectedFields()
            assertFalse(ReviewedMetadataField.PUBLISHER in fields || ReviewedMetadataField.DATE in fields)
        }
        val second = comparison.field(ReviewedMetadataField.PUBLISHER).proposals[1]
        val date = comparison.field(ReviewedMetadataField.DATE).proposals[1]
        val chosen = comparison.withSelection(second, true)!!.withSelection(date, true)!!
        listOf(all, missing).forEach { shortcut ->
            val selected = chosen.withShortcut(shortcut)!!
            assertTrue(selected.isSelected(second) && selected.isSelected(date))
            assertFalse(selected.leavesChoicesToTheUser)
        }
    }

    @Test fun anAlternativeThatCannotBeSelectedDoesNotDecideForTheOther() {
        // The edition's date has no place in this tag and the album's first one has: still another date.
        val dates = compare(reviewed(format = AudioMetadataFormat.MP3, id3Version = 3))
        assertEquals(1, dates.field(ReviewedMetadataField.DATE).proposals.count { it.isSelectable })
        // One is in the file already, and only the other would change it.
        val held = compare(reviewed(ReviewedMetadataField.DATE to listOf("2018-10")))
        assertEquals(1, held.field(ReviewedMetadataField.DATE).proposals.count { it.isSelectable })
        listOf(dates, held).forEach { assertFalse(ReviewedMetadataField.DATE in it.withShortcut(all).selectedFields()) }
    }

    @Test fun missingSelectsOnlyWhatTheFileIsKnownNotToHold() {
        val stored = arrayOf(
            ReviewedMetadataField.TITLE to StoredMetadataField(listOf(StoredMetadataValue("Old", StoredValuePlace.TAG))),
            // Nothing an edit would replace, yet something the file holds.
            ReviewedMetadataField.ALBUM to
                StoredMetadataField(listOf(StoredMetadataValue("Elsewhere", StoredValuePlace.OTHER_NAME, isReplaced = false))),
            ReviewedMetadataField.ALBUM_ARTIST to StoredMetadataField(emptyList(), StoredFieldProblem.NOT_ALL_READABLE)
        )
        val comparison = compare(reviewedStored(*stored))
        val selected = comparison.withShortcut(missing)!!
        assertEquals(
            setOf(
                ReviewedMetadataField.ARTIST, ReviewedMetadataField.TRACK_NUMBER, ReviewedMetadataField.TRACK_TOTAL,
                ReviewedMetadataField.DISC_NUMBER, ReviewedMetadataField.DISC_TOTAL, ReviewedMetadataField.PUBLISHER
            ),
            selected.selectedFields()
        )
        val more = selected.withShortcut(all).selectedFields() - selected.selectedFields()
        assertEquals("What is unreadable stays out", setOf(ReviewedMetadataField.TITLE, ReviewedMetadataField.ALBUM), more)

        val behindATag = ReviewedEmbeddedMetadata(
            emptyMap(), AudioMetadataFormat.FLAC, OnlineMetadataFixtures.baseline(), null, leadingTag = LeadingTag.NOT_ALL_READABLE
        )
        assertNull("That tag may hold any of them", compare(behindATag).withShortcut(missing))
        assertNotNull(compare(behindATag).withShortcut(all))
    }

    @Test fun halfOfANumberAndTotalIsNotSelectedAgainstTheOtherHalf() {
        val track = setOf(ReviewedMetadataField.TRACK_NUMBER, ReviewedMetadataField.TRACK_TOTAL)
        // Track 3 of 12 online.
        fun selected(shortcut: OnlineMetadataSelectionShortcut, vararg values: Pair<ReviewedMetadataField, String>) =
            compare(reviewed(*values.map { it.first to listOf(it.second) }.toTypedArray())).withShortcut(shortcut).selectedFields() intersect track
        assertEquals("Another place", emptySet<ReviewedMetadataField>(), selected(missing, ReviewedMetadataField.TRACK_NUMBER to "15"))
        assertEquals("Another edition", emptySet<ReviewedMetadataField>(), selected(missing, ReviewedMetadataField.TRACK_TOTAL to "10"))
        assertEquals(setOf(ReviewedMetadataField.TRACK_TOTAL), selected(missing, ReviewedMetadataField.TRACK_NUMBER to "03"))
        assertEquals(track, selected(missing))
        assertEquals("Both are replaced together", track, selected(all, ReviewedMetadataField.TRACK_NUMBER to "15"))

        // The user has the last word, as for every single field.
        val conflicting = compare(reviewed(ReviewedMetadataField.TRACK_NUMBER to listOf("15")))
        val number = conflicting.withSelection(conflicting.only(ReviewedMetadataField.TRACK_NUMBER), true)!!
        assertTrue(ReviewedMetadataField.TRACK_TOTAL in number.withShortcut(missing).selectedFields())
    }

    @Test fun aNumberWithoutAStatedTotalHasToFitTheOneInTheFile() {
        fun selected(total: String) = compare(
            reviewed(ReviewedMetadataField.TRACK_TOTAL to listOf(total)), medium = medium(1, track(3), trackCount = null)
        ).withShortcut(all).selectedFields()
        assertTrue(ReviewedMetadataField.TRACK_NUMBER in selected("9"))
        assertFalse(ReviewedMetadataField.TRACK_NUMBER in selected("2"))
        assertFalse(ReviewedMetadataField.TRACK_NUMBER in selected("two"))
    }

    @Test fun aHalfWhoseOtherHalfCannotBeKeptIsNotSelected() {
        val comparison = compare(
            reviewedStored(
                ReviewedMetadataField.TRACK_NUMBER to
                    StoredMetadataField(listOf(StoredMetadataValue("7/9", StoredValuePlace.TAG)), StoredFieldProblem.LOSES_PAIRED_VALUE)
            )
        )
        val selected = comparison.withShortcut(all)!!.selectedFields()
        assertFalse(ReviewedMetadataField.TRACK_NUMBER in selected || ReviewedMetadataField.TRACK_TOTAL in selected)
        assertTrue(comparison.leavesChoicesToTheUser)
    }

    @Test fun selectedChangesThatDecideTheAlbumAreReported() {
        val grouped = compare(reviewed(ReviewedMetadataField.ALBUM to listOf("Old"), ReviewedMetadataField.ALBUM_ARTIST to listOf("Release artist")))
        assertTrue(grouped.regroupingChanges.isEmpty())
        val album = grouped.only(ReviewedMetadataField.ALBUM)
        val selected = grouped.withSelection(album, true)!!.withSelection(grouped.only(ReviewedMetadataField.TITLE), true)!!
            .withSelection(grouped.only(ReviewedMetadataField.ARTIST), true)!!
        assertEquals(listOf(album), selected.regroupingChanges)
        assertEquals(listOf("Old") to "Release title", album.current to album.value)
        assertFalse("What stays the same regroups nothing", grouped.only(ReviewedMetadataField.ALBUM_ARTIST).mayRegroupAlbum)
        assertTrue("Without an album artist the artist stands for it", compare().only(ReviewedMetadataField.ARTIST).mayRegroupAlbum)
    }

    @Test fun aChangedArtistIsReportedWhateverTheAlbumArtist() {
        val comparison = compare(reviewed(ReviewedMetadataField.ALBUM_ARTIST to listOf("Release artist")))
        val artist = comparison.only(ReviewedMetadataField.ARTIST)
        assertTrue(artist.mayRegroupArtist)
        assertFalse(artist.mayRegroupAlbum)
        assertEquals(listOf(artist), comparison.withSelection(artist, true)!!.artistChanges)
    }

    // --- What replacing would remove -------------------------------------------------------------------

    @Test fun everythingAnEditWouldReplaceOrLeaveIsPartOfTheProposal() {
        val stored = StoredMetadataField(
            listOf(
                StoredMetadataValue("Tag title", StoredValuePlace.ID3V2),
                StoredMetadataValue("Info title", StoredValuePlace.RIFF_INFO),
                StoredMetadataValue("Older title", StoredValuePlace.ID3V1, isReplaced = false)
            )
        )
        val proposal = compare(reviewedStored(ReviewedMetadataField.TITLE to stored)).only(ReviewedMetadataField.TITLE)
        assertEquals(listOf("Tag title", "Info title"), proposal.current)
        assertEquals(listOf("Older title"), proposal.remaining.map { it.text })
        assertTrue(proposal.replacesSeveralValues)
    }

    @Test fun oneValueInEachRepresentationIsOneAndARepeatedOneIsSeveral() {
        fun title(vararg places: StoredValuePlace) = compare(
            reviewedStored(ReviewedMetadataField.TITLE to StoredMetadataField(places.map { StoredMetadataValue("Same", it) }))
        ).only(ReviewedMetadataField.TITLE)
        assertFalse(title(StoredValuePlace.ID3V2, StoredValuePlace.RIFF_INFO).replacesSeveralValues)
        assertTrue(title(StoredValuePlace.ID3V2, StoredValuePlace.ID3V2).replacesSeveralValues)
    }

    @Test fun aFieldWhoseLossesAreNotKnownOrAcceptableCannotBeSelected() {
        fun withProblem(problem: StoredFieldProblem, vararg texts: String) =
            StoredMetadataField(texts.map { StoredMetadataValue(it, StoredValuePlace.TAG) }, problem)
        val comparison = compare(
            reviewedStored(
                // The same as proposed, as far as is known, and nothing at all.
                ReviewedMetadataField.TITLE to withProblem(StoredFieldProblem.NOT_ALL_READABLE, "Track title"),
                ReviewedMetadataField.ALBUM to withProblem(StoredFieldProblem.NOT_ALL_READABLE),
                ReviewedMetadataField.TRACK_NUMBER to withProblem(StoredFieldProblem.LOSES_PAIRED_VALUE, "7/9")
            )
        )
        assertEquals(
            listOf(
                OnlineMetadataProblem.EXISTING_VALUES_UNREADABLE, OnlineMetadataProblem.EXISTING_VALUES_UNREADABLE,
                OnlineMetadataProblem.LOSES_PAIRED_VALUE
            ),
            listOf(ReviewedMetadataField.TITLE, ReviewedMetadataField.ALBUM, ReviewedMetadataField.TRACK_NUMBER).map { field ->
                val proposal = comparison.only(field)
                assertNull("$field", comparison.withSelection(proposal, true))
                proposal.problem
            }
        )
    }

    @Test fun aNumberTheFormatCannotStoreCannotBeSelected() {
        val comparison = compare(reviewed(format = AudioMetadataFormat.MP4), medium = medium(1, track(3), trackCount = 70_000))
        assertEquals(OnlineMetadataProblem.VALUE_NOT_STORABLE, comparison.only(ReviewedMetadataField.TRACK_TOTAL).problem)
        assertNull(comparison.only(ReviewedMetadataField.TRACK_NUMBER).problem)
    }

    @Test fun aComparisonIsBoundToWhatWasChosenAndRead() {
        val local = reviewed()
        val comparison = compare(local)
        assertEquals(OnlineMetadataFixtures.recordingId(1), comparison.recording)
        assertEquals(OnlineMetadataFixtures.releaseId(1), comparison.release)
        assertEquals(OnlineMetadataFixtures.trackId(3), comparison.occurrence.track.id)
        assertEquals(local.baseline, comparison.target.baseline)
        assertNotNull(comparison.target.referenceKey)
        val found = tracks(medium(1, track(1)))
        val match = OnlineTrackMatch(found.occurrencesOf(OnlineMetadataFixtures.recordingId(1)).single(), OnlineDurationEvidence(null, null))
        listOf(null, OnlineMetadataFixtures.baseline("another file")).forEach { other ->
            assertThrows(IllegalArgumentException::class.java) {
                OnlineMetadataComparer.compare(origin, OnlineMetadataFixtures.song().toBatchMetadataTargetId(other), local, found, match)
            }
        }
        assertFalse("No values in logs", "title" in "$comparison ${comparison.fields}")
    }

    // --- Evidence --------------------------------------------------------------------------------------

    @Test fun lengthsAreEvidenceInBothDirections() {
        fun agreement(local: Long?, stated: Long?) = OnlineDurationEvidence(local, stated).agreement
        assertEquals(OnlineDurationAgreement.CLOSE, agreement(200_000L, 203_000L))
        assertEquals(OnlineDurationAgreement.DIFFERENT, agreement(200_000L, 196_999L))
        assertEquals(OnlineDurationAgreement.DIFFERENT, agreement(200_000L, 215_000L))
        assertEquals(OnlineDurationAgreement.FAR_APART, agreement(200_000L, 215_001L))
        listOf(null to 1L, 1L to null, 0L to 200_000L).forEach { (local, stated) ->
            assertEquals(OnlineDurationAgreement.UNKNOWN, agreement(local, stated))
        }
        assertEquals(-3_001L, OnlineDurationEvidence(200_000L, 196_999L).differenceMillis)
    }

    @Test fun variantsAreOnlyWhatTheProviderStates() {
        fun of(primary: String?, vararg secondary: String) = OnlineMetadataVariant.of(MusicBrainzReleaseGroup(primary, secondary.toList(), null))
        assertEquals(setOf(OnlineMetadataVariant.STANDARD), of("Album"))
        assertEquals(setOf(OnlineMetadataVariant.LIVE, OnlineMetadataVariant.COMPILATION), of("Album", "Live", "Compilation"))
        assertEquals(setOf(OnlineMetadataVariant.REMIX), of("Single", "Remix"))
        assertEquals(setOf(OnlineMetadataVariant.OTHER), of("Broadcast"))
        assertEquals(setOf(OnlineMetadataVariant.OTHER), of(null, "Field recording"))
        assertTrue(of(null).isEmpty())
        assertTrue(OnlineMetadataVariant.of(null).isEmpty())
    }
}
