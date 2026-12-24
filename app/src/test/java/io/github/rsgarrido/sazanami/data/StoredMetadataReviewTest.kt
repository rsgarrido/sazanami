package io.github.rsgarrido.sazanami.data

import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

/**
 * A review tells of every value an edit would replace, wherever the format keeps it, and a change of
 * any of them makes another file of it. Generated fixtures in a temporary folder only.
 */
class StoredMetadataReviewTest {
    @get:Rule val folder = TemporaryFolder()

    @Before fun setUp() {
        // Sets how the tag library reads WAV files, as in the app.
        TagEditorRepository()
    }

    private fun read(file: File): ReviewedEmbeddedMetadata {
        val review = EmbeddedMetadataReviewer.review(file)
        assertTrue("Expected values, got $review", review is EmbeddedMetadataReview.Read)
        return (review as EmbeddedMetadataReview.Read).metadata
    }

    private fun digest(file: File) = requireNotNull(read(file).baseline.metadataDigest)

    private fun ReviewedEmbeddedMetadata.all(field: ReviewedMetadataField) =
        storedIn(field).values.map { Triple(it.text, it.place, it.isReplaced) }

    private fun ReviewedEmbeddedMetadata.problem(field: ReviewedMetadataField) = storedIn(field).problem

    private fun mp3(version: Int, vararg frames: ByteArray, id3v1: Boolean = false) =
        LyricsAudioFixtures.mp3(folder.root, version = version, frames = frames.toList(), id3v1 = id3v1)

    private fun text(version: Int, id: String, value: String) = LyricsAudioFixtures.id3Text(version, id, value)

    private fun flac(vararg comments: Pair<String, String>) = LyricsAudioFixtures.flac(folder.root, comments = comments.toList())

    private fun wav(id3: List<ByteArray>?, vararg info: Pair<String, String>) = ArtworkContainerFixtures.wav(
        folder.root,
        id3 = id3?.let { ArtworkContainerFixtures.id3Tag(it) },
        info = info.map { (id, value) -> ArtworkContainerFixtures.infoItem(id, value) }
    )

    // --- What is reported ------------------------------------------------------------------------------

    @Test fun repeatedId3FramesAndTheOldTagAreAllReported() {
        for (version in 3..4) {
            val reviewed = read(mp3(version, text(version, "TIT2", "First"), text(version, "TIT2", "Second"), id3v1 = true))
            assertEquals(
                listOf(
                    Triple("First", StoredValuePlace.ID3V2, true),
                    Triple("Second", StoredValuePlace.ID3V2, true),
                    Triple("Synthetic v1 title", StoredValuePlace.ID3V1, false)
                ),
                reviewed.all(ReviewedMetadataField.TITLE)
            )
            assertEquals(listOf("First", "Second"), reviewed.valuesOf(ReviewedMetadataField.TITLE))
            assertNull(reviewed.problem(ReviewedMetadataField.TITLE))
        }
    }

    @Test fun anOldTagAloneIsWhatAnEditStartsFrom() {
        val reviewed = read(LyricsAudioFixtures.mp3(folder.root, id3v2 = false))
        assertEquals(listOf(Triple("Synthetic v1 title", StoredValuePlace.ID3V1, true)), reviewed.all(ReviewedMetadataField.TITLE))
        assertEquals(listOf("2024"), reviewed.valuesOf(ReviewedMetadataField.DATE))
        assertEquals(listOf("3"), reviewed.valuesOf(ReviewedMetadataField.TRACK_NUMBER))
    }

    @Test fun conflictingWavRepresentationsAreBothReported() {
        val reviewed = read(
            wav(
                listOf(text(3, "TIT2", "Tag title"), text(3, "TPE1", "Same artist"), text(3, "TRCK", "3/12")),
                "INAM" to "Info title", "IART" to "Same artist", "ITRK" to "3", "itrk" to "3"
            )
        )
        assertEquals(
            listOf(Triple("Tag title", StoredValuePlace.ID3V2, true), Triple("Info title", StoredValuePlace.RIFF_INFO, true)),
            reviewed.all(ReviewedMetadataField.TITLE)
        )
        assertEquals("Searched for as it is shown", listOf("Tag title"), reviewed.storedIn(ReviewedMetadataField.TITLE).primary)
        assertEquals("One value in two places", listOf("Same artist"), reviewed.valuesOf(ReviewedMetadataField.ARTIST))
        assertEquals(2, reviewed.all(ReviewedMetadataField.ARTIST).size)
        assertEquals(listOf("3"), reviewed.valuesOf(ReviewedMetadataField.TRACK_NUMBER))
        assertNull(reviewed.problem(ReviewedMetadataField.TRACK_NUMBER))
        assertEquals(listOf("12"), reviewed.valuesOf(ReviewedMetadataField.TRACK_TOTAL))
    }

    @Test fun otherNamesOfVorbisFieldsAreReportedAsWhatBecomesOfThem() {
        val conflicting = read(flac("DATE" to "2018-10", "YEAR" to "1998", "TOTALTRACKS" to "12", "ORGANIZATION" to "Old label"))
        assertEquals(listOf("2018-10"), conflicting.valuesOf(ReviewedMetadataField.DATE))
        assertTrue(Triple("1998", StoredValuePlace.OTHER_NAME, false) in conflicting.all(ReviewedMetadataField.DATE))
        assertEquals(listOf(Triple("12", StoredValuePlace.OTHER_NAME, false)), conflicting.all(ReviewedMetadataField.TRACK_TOTAL))
        assertEquals(listOf(Triple("Old label", StoredValuePlace.OTHER_NAME, false)), conflicting.all(ReviewedMetadataField.PUBLISHER))

        val repeating = read(flac("DATE" to "2018-10", "YEAR" to "2018", "ALBUM ARTIST" to "Only here"))
        assertEquals(listOf("2018-10", "2018"), repeating.valuesOf(ReviewedMetadataField.DATE))
        assertEquals(listOf("Only here"), repeating.valuesOf(ReviewedMetadataField.ALBUM_ARTIST))
    }

    @Test fun oggAiffAndMp4ReportRepeatedValuesAsWell() {
        val ogg = ArtworkContainerFixtures.oggVorbis(folder.root, comments = listOf("TITLE=One", "title=Two"))
        assertEquals(listOf("One", "Two"), read(ogg).valuesOf(ReviewedMetadataField.TITLE))
        val aiff = ArtworkContainerFixtures.aiff(
            folder.root, id3 = ArtworkContainerFixtures.id3Tag(listOf(text(3, "TALB", "One"), text(3, "TALB", "Two")))
        )
        assertEquals(listOf("One", "Two"), read(aiff).valuesOf(ReviewedMetadataField.ALBUM))
        val m4a = LyricsAudioFixtures.m4a(
            folder.root,
            extraItems = listOf(
                LyricsAudioFixtures.mp4Item("\u00a9nam", "Second title"),
                LyricsAudioFixtures.mp4Item("\u00a9alb", "One", "Two"),
                LyricsAudioFixtures.mp4Freeform("LABEL", 1, "Label".toByteArray())
            )
        )
        val reviewed = read(m4a)
        assertEquals(listOf("Synthetic wave 波", "Second title"), reviewed.valuesOf(ReviewedMetadataField.TITLE))
        assertEquals(listOf("One", "Two"), reviewed.valuesOf(ReviewedMetadataField.ALBUM))
        assertEquals(listOf("Label"), reviewed.valuesOf(ReviewedMetadataField.PUBLISHER))
    }

    // --- What cannot be replaced safely ------------------------------------------------------------------

    @Test fun aNumberWhoseTotalWouldBeLostIsUnavailable() {
        val conflicting = read(mp3(3, text(3, "TRCK", "3/12"), text(3, "TRCK", "3/10")))
        assertEquals(StoredFieldProblem.LOSES_PAIRED_VALUE, conflicting.problem(ReviewedMetadataField.TRACK_NUMBER))
        assertEquals(listOf("12", "10"), conflicting.valuesOf(ReviewedMetadataField.TRACK_TOTAL))
        assertNull("Both say the same number", conflicting.problem(ReviewedMetadataField.TRACK_TOTAL))

        val info = read(wav(listOf(text(3, "TRCK", "3/12")), "ITRK" to "3/9"))
        assertEquals(StoredFieldProblem.LOSES_PAIRED_VALUE, info.problem(ReviewedMetadataField.TRACK_NUMBER))

        assertEquals(StoredFieldProblem.LOSES_PAIRED_VALUE, read(flac("TRACKNUMBER" to "3/12")).problem(ReviewedMetadataField.TRACK_NUMBER))
        assertNull(read(flac("TRACKNUMBER" to "3/12", "TRACKTOTAL" to "12")).problem(ReviewedMetadataField.TRACK_NUMBER))
        assertNull(read(mp3(3, text(3, "TRCK", "3/12"))).problem(ReviewedMetadataField.TRACK_NUMBER))
    }

    @Test fun whatCannotBeReadIsNeverTakenForNothing() {
        // UTF-8 by its first byte, and not by the others.
        val malformed = "TALB".toByteArray() + byteArrayOf(0, 0, 0, 3, 0, 0, 3, 0xc3.toByte(), 0x28)
        val reviewed = read(mp3(4, text(4, "TIT2", "Title"), malformed))
        assertEquals(StoredFieldProblem.NOT_ALL_READABLE, reviewed.problem(ReviewedMetadataField.ALBUM))
        assertNull("Other fields are not concerned", reviewed.problem(ReviewedMetadataField.TITLE))

        val binary = LyricsAudioFixtures.mp4Freeform("LABEL", 0, byteArrayOf(1, 2, 3))
        assertEquals(
            StoredFieldProblem.NOT_ALL_READABLE,
            read(LyricsAudioFixtures.m4a(folder.root, extraItems = listOf(binary))).problem(ReviewedMetadataField.PUBLISHER)
        )
    }

    @Test fun aFileThatCannotBeFollowedHasNoFieldToReplace() {
        val secondList = "LIST" to ArtworkContainerFixtures.infoList(listOf(ArtworkContainerFixtures.infoItem("INAM", "Another")))
        val reviewed = read(ArtworkContainerFixtures.wav(folder.root, extraChunks = listOf(secondList)))
        ReviewedMetadataField.entries.forEach { field ->
            assertEquals("$field", StoredFieldProblem.NOT_ALL_READABLE, reviewed.problem(field))
        }
        assertTrue("What is shown is still told", "Synthetic title" in reviewed.valuesOf(ReviewedMetadataField.TITLE))
    }

    @Test fun onlyFilesAWriterSupportsHaveFieldsToSet() {
        val m4a = LyricsAudioFixtures.m4a(folder.root)
        assertTrue(read(m4a).supports(ReviewedMetadataField.TITLE))
        val protectedName = File(folder.root, "synthetic.m4p").also { m4a.copyTo(it) }
        (EmbeddedMetadataReviewer.review(protectedName) as? EmbeddedMetadataReview.Read)?.let {
            assertFalse(it.metadata.supports(ReviewedMetadataField.TITLE))
        }
    }

    @Test fun numbersAreHeldAsTheFormatStoresThem() {
        val m4a = read(LyricsAudioFixtures.m4a(folder.root))
        assertEquals(
            listOf(true, false, false, false),
            listOf("12", "0", "012", "70000").map { m4a.canHold(ReviewedMetadataField.TRACK_TOTAL, it) }
        )
        val flac = read(flac("TITLE" to "Title"))
        assertEquals(listOf(true, true, false), listOf("12", "70000", "0").map { flac.canHold(ReviewedMetadataField.TRACK_TOTAL, it) })
        assertFalse(flac.canHold(ReviewedMetadataField.TITLE, "Ends\u0000early"))
        assertFalse(flac.canHold(ReviewedMetadataField.TITLE, "Half a pair \ud83c"))
        assertTrue(flac.canHold(ReviewedMetadataField.TITLE, "Whole pair \ud83c\udfb5"))
    }

    // --- What makes it another file ----------------------------------------------------------------------

    /** Changes one value without moving anything, and leaves what editors show as it was. */
    private fun assertNoticed(file: File, from: String, to: String, charset: java.nio.charset.Charset = Charsets.UTF_8) {
        assertEquals(from.length, to.length)
        val shown = embeddedTextDigest(requireNotNull(EmbeddedMetadataReader().readOrNull(file)).metadata)
        val before = digest(file)
        assertEquals("The same file reads the same", before, digest(file))
        val content = String(file.readBytes(), Charsets.ISO_8859_1)
        fun stored(text: String) = String(text.toByteArray(charset), Charsets.ISO_8859_1)
        assertTrue(stored(from) in content)
        file.writeBytes(content.replace(stored(from), stored(to)).toByteArray(Charsets.ISO_8859_1))
        assertEquals("What is shown did not change", shown, embeddedTextDigest(requireNotNull(EmbeddedMetadataReader().readOrNull(file)).metadata))
        assertNotEquals("${file.name}: $from", before, digest(file))
    }

    @Test fun aChangeOfAValueThatIsNotShownIsNoticedInEveryFormat() {
        assertNoticed(mp3(4, text(4, "TIT2", "First"), text(4, "TIT2", "Second")), "Second", "Hidden")
        assertNoticed(
            mp3(3, text(3, "TIT2", "First"), text(3, "TIT2", "Second")), "Second", "Hidden", Charsets.UTF_16LE
        )
        assertNoticed(mp3(4, text(4, "TIT2", "First"), id3v1 = true), "Synthetic v1 album", "Synthetic v1 other")
        assertNoticed(flac("TITLE" to "First", "TITLE" to "Second"), "Second", "Hidden")
        assertNoticed(flac("TITLE" to "First", "MOOD" to "Second"), "Second", "Hidden")
        assertNoticed(ArtworkContainerFixtures.aiff(
            folder.root, id3 = ArtworkContainerFixtures.id3Tag(listOf(text(3, "TIT2", "First"), text(3, "TIT2", "Second")))
        ), "Second", "Hidden", Charsets.UTF_16LE)
        assertNoticed(wav(listOf(text(3, "TIT2", "First")), "INAM" to "Second"), "Second", "Hidden")
        assertNoticed(
            LyricsAudioFixtures.m4a(folder.root, extraItems = listOf(LyricsAudioFixtures.mp4Item("\u00a9nam", "Second"))), "Second", "Hidden"
        )
    }

    // --- An ID3v2 tag before FLAC ---------------------------------------------------------------------------

    private fun withLeadingTag(vararg frames: ByteArray, comments: List<Pair<String, String>> = listOf("TITLE" to "Comment title")): File =
        flac(*comments.toTypedArray()).apply { writeBytes(ArtworkContainerFixtures.id3Tag(frames.toList()) + readBytes()) }

    @Test fun aTagBeforeAFlacStreamIsReportedAsWhatStays() {
        val reviewed = read(
            withLeadingTag(text(3, "TIT2", "Leading title"), text(3, "TALB", "Leading album"), text(3, "TRCK", "3/12"))
        )
        assertEquals(LeadingTag.READ, reviewed.leadingTag)
        assertEquals(
            listOf(Triple("Comment title", StoredValuePlace.TAG, true), Triple("Leading title", StoredValuePlace.LEADING_ID3, false)),
            reviewed.all(ReviewedMetadataField.TITLE)
        )
        assertEquals("Only what an edit replaces", listOf("Comment title"), reviewed.valuesOf(ReviewedMetadataField.TITLE))
        assertEquals(
            listOf(Triple("Leading album", StoredValuePlace.LEADING_ID3, false)), reviewed.all(ReviewedMetadataField.ALBUM)
        )
        assertTrue("Never taken for the comment that is missing", reviewed.valuesOf(ReviewedMetadataField.ALBUM).isEmpty())
        assertEquals(listOf(Triple("12", StoredValuePlace.LEADING_ID3, false)), reviewed.all(ReviewedMetadataField.TRACK_TOTAL))

        assertEquals(LeadingTag.NONE, read(flac("TITLE" to "Comment title")).leadingTag)
        assertEquals("The tag of an MP3 file is its own", LeadingTag.NONE, read(mp3(3, text(3, "TIT2", "Title"))).leadingTag)
    }

    @Test fun whatCannotBeReadBeforeAFlacStreamIsSaidAndKeepsNothingFromBeingEdited() {
        // An encoding that does not exist, and a frame that cannot be followed.
        val unclear = text(3, "TALB", "Unclear").also { it[10] = 9 }
        val partly = read(withLeadingTag(text(3, "TIT2", "Leading title"), unclear))
        assertEquals(LeadingTag.NOT_ALL_READABLE, partly.leadingTag)
        assertTrue(Triple("Leading title", StoredValuePlace.LEADING_ID3, false) in partly.all(ReviewedMetadataField.TITLE))
        val broken = read(withLeadingTag(ByteArray(20) { 'A'.code.toByte() }))
        assertEquals(LeadingTag.NOT_ALL_READABLE, broken.leadingTag)
        listOf(partly, broken).forEach { reviewed ->
            assertEquals(listOf("Comment title"), reviewed.valuesOf(ReviewedMetadataField.TITLE))
            assertNull(reviewed.problem(ReviewedMetadataField.TITLE))
            assertNull("The comments are all known", reviewed.problem(ReviewedMetadataField.ALBUM))
            assertTrue(reviewed.canHold(ReviewedMetadataField.ALBUM, "New album"))
        }
    }

    @Test fun aChangeOfTheTagBeforeAFlacStreamIsNoticed() {
        assertNoticed(withLeadingTag(text(3, "TIT2", "Second")), "Second", "Hidden", Charsets.UTF_16LE)
        // Also where what it says cannot be read.
        val file = withLeadingTag(ByteArray(20) { 'A'.code.toByte() })
        val before = digest(file)
        file.writeBytes(file.readBytes().also { it[25] = 'B'.code.toByte() })
        assertNotEquals(before, digest(file))
    }

    @Test fun picturesAreNotPartOfTheTextOfAFile() {
        val file = flac("TITLE" to "Title")
        val before = read(file).baseline
        changePictureUnnoticed(file)
        val after = read(file).baseline
        assertEquals(before.metadataDigest, after.metadataDigest)
        assertNotEquals(before.picturesDigest, after.picturesDigest)
    }

    @Test fun aCoverThisAppAddsKeepsTheReviewedText() {
        val work = folder.newFolder("work")
        val playback = PlaybackFileUsage()
        val repository = TagEditorRepository(
            EmbeddedLyricsRecovery(work, MetadataFileWriteLocks(), playback = playback)::isPending,
            ArtworkMetadataFileWriter(work, EmbeddedLyricsWriteHooks.NONE, playback)
        )
        val always = object : EmbeddedLyricsWriteGuard {
            override fun isCurrent() = true
            override fun beginCommit() = true
        }
        // The first gets an ID3v2 tag that repeats its old one, the second its first ID3 tag.
        listOf(
            LyricsAudioFixtures.mp3(folder.root, "old.mp3", id3v2 = false),
            ArtworkContainerFixtures.wav(folder.root, "info.wav", id3 = null)
        ).forEach { file ->
            val song = AlbumArtworkFixtures.song(1, "Music/Album").copy(filePath = file.absolutePath)
            val reviewed = read(file).baseline
            val image = FrontArtworkImageData(LyricsAudioFixtures.ARTWORK, "image/png", 1, 1)
            assertEquals(
                file.name, FrontArtworkEmbedResult.WRITTEN,
                repository.frontArtworkFiles().embed(song, AlbumArtworkSide.FRONT, image, reviewed, always)
            )
            assertEquals("An editor that is open does not take it for a change", reviewed.metadataDigest, digest(file))
        }
    }
}
