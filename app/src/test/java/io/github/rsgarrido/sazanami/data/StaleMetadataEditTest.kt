package io.github.rsgarrido.sazanami.data

import android.content.Context
import io.github.rsgarrido.sazanami.online.artistpictures.ArtistPictureFixtures
import java.io.File
import java.io.IOException
import org.jaudiotagger.tag.FieldKey
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.mockito.Mockito.mock

/**
 * An edit is made in the file its values were read from, or not at all: with the single editor and in
 * a batch, whatever changed the file, and also when neither its size nor its time shows it.
 * Generated fixtures in a temporary folder only.
 */
class StaleMetadataEditTest {
    @get:Rule val temporary = TemporaryFolder()

    private lateinit var music: File
    private lateinit var work: File
    private val playback = PlaybackFileUsage()

    @Before fun setUp() {
        music = temporary.newFolder("music")
        work = temporary.newFolder("work")
    }

    private fun repository(hooks: EmbeddedLyricsWriteHooks = EmbeddedLyricsWriteHooks.NONE) = TagEditorRepository(
        EmbeddedLyricsRecovery(work, MetadataFileWriteLocks(), playback = playback)::isPending,
        ArtworkMetadataFileWriter(work, hooks, playback)
    )

    private fun flac(name: String = "track.flac", title: String = "First title", artist: String = "Some artist") =
        LyricsAudioFixtures.flac(music, name, comments = listOf("TITLE" to title, "ARTIST" to artist))

    private fun song(file: File, id: Long = 1) = AlbumArtworkFixtures.song(id, "Music/Album")
        .copy(filePath = file.absolutePath, folderPath = file.parent.orEmpty(), album = "Library album")

    private fun value(file: File, key: FieldKey) = requireNotNull(MetadataTagIO.readTag(file)).getFirst(key)

    /** Changes [from] into [to], as long as it, leaving the file's size and modification time as they were. */
    private fun changeUnnoticed(file: File, from: String, to: String) {
        assertEquals(from.length, to.length)
        val modified = file.lastModified()
        val content = String(file.readBytes(), Charsets.ISO_8859_1)
        assertTrue(from in content)
        file.writeBytes(content.replace(from, to).toByteArray(Charsets.ISO_8859_1))
        assertTrue(file.setLastModified(modified))
    }

    private fun save(
        file: File,
        reviewed: ReviewedSongTags,
        hooks: EmbeddedLyricsWriteHooks = EmbeddedLyricsWriteHooks.NONE,
        change: EditableSongTags.() -> EditableSongTags = { copy(title = "Edited title") }
    ) = repository(hooks).writeTagsAndArtwork(mock(Context::class.java), song(file), reviewed.tags.change(), null, reviewed)

    private fun assertRefused(file: File, save: () -> TagEditorResult) {
        val before = file.readBytes()
        val result = save()
        assertEquals(TagEditorOutcome.FILE_CHANGED, result.outcome)
        assertNull("Nothing was written that could be vouched for", result.settled)
        assertArrayEquals(before, file.readBytes())
        assertTrue("Nothing is left behind", work.list()!!.isEmpty())
    }

    // --- The single editor ----------------------------------------------------------------------------

    @Test fun aFileChangedSinceItWasOpenedKeepsThatChange() {
        val file = flac()
        val reviewed = repository().readForEditing(song(file))
        // Another app gives a field nobody edits here a new, longer value.
        flac(artist = "An artist entered in another app")
        assertTrue(file.setLastModified(1_700_000_000_000L))
        assertRefused(file) { save(file, reviewed) }
        assertRefused(file) { save(file, reviewed) }

        val again = repository().readForEditing(song(file))
        assertEquals(TagEditorOutcome.SAVED, save(file, again).outcome)
        assertEquals("Edited title", value(file, FieldKey.TITLE))
        assertEquals("An artist entered in another app", value(file, FieldKey.ARTIST))
    }

    @Test fun aChangeThatNeitherSizeNorTimeShowsIsNoticed() {
        val file = flac()
        val reviewed = repository().readForEditing(song(file))
        changeUnnoticed(file, "Some artist", "Else artist")
        assertEquals(reviewed.baseline?.revision, AudioFileRevision.of(file))
        assertRefused(file) { save(file, reviewed) }
    }

    @Test fun aFileReplacedByAnotherOneIsRefused() {
        val file = flac()
        val reviewed = repository().readForEditing(song(file))
        val other = flac("other.flac", title = "A different recording")
        assertTrue(file.delete() && other.renameTo(file))
        assertRefused(file) { save(file, reviewed) }
    }

    @Test fun aChangeWhileTheWriteIsPreparedIsNoticedBeforeTheCommit() {
        val file = flac()
        val reviewed = repository().readForEditing(song(file))
        val changes = object : EmbeddedLyricsWriteHooks {
            override fun beforePreCommitCheck(original: File) = changeUnnoticed(original, "Some artist", "Else artist")
        }
        assertEquals(TagEditorOutcome.FILE_CHANGED, save(file, reviewed, changes).outcome)
        assertEquals("First title", value(file, FieldKey.TITLE))
        assertEquals("Else artist", value(file, FieldKey.ARTIST))
        assertTrue(work.list()!!.isEmpty())
    }

    @Test fun onlyWhatWasEditedIsWrittenAndNeverAValueOfTheLibrary() {
        val file = flac()
        val reviewed = repository().readForEditing(song(file))
        assertEquals("Shown, as the file has none", "Library album", reviewed.tags.album)
        val saved = save(file, reviewed)
        assertEquals(TagEditorOutcome.SAVED, saved.outcome)
        assertEquals("Edited title", value(file, FieldKey.TITLE))
        assertEquals("Some artist", value(file, FieldKey.ARTIST))
        assertEquals("", value(file, FieldKey.ALBUM))
        assertEquals(AudioFileRevision.of(file), saved.settled?.revision)
        assertEquals(EmbeddedLyricsFileDigests.sha256(file), saved.settled?.contentSha256)
    }

    @Test fun aFileThatWasNeverReadIsNotWritten() {
        val file = flac()
        val reviewed = repository().readForEditing(song(file)).copy(baseline = null)
        assertRefused(file) { save(file, reviewed) }
        val missing = song(File(music, "missing.flac"))
        assertNull(repository().readForEditing(missing).baseline)
    }

    @Test fun aRestoredFileIsTheReviewedOneUntilItChangesAgain() {
        val file = flac()
        val original = file.readBytes()
        val reviewed = repository().readForEditing(song(file))
        val fails = object : EmbeddedLyricsWriteHooks {
            override fun afterCommit(original: File): Unit = throw IOException("Synthetic")
        }
        val result = save(file, reviewed, fails)
        assertEquals(TagEditorOutcome.ARTWORK_RESTORED, result.outcome)
        assertArrayEquals(original, file.readBytes())
        val settled = requireNotNull(result.settled)
        assertEquals(EmbeddedLyricsFileDigests.sha256(file), settled.contentSha256)

        val restored = reviewed.copy(baseline = reviewed.baseline?.after(settled))
        changeUnnoticed(file, "Some artist", "Else artist")
        assertRefused(file) { save(file, restored) }
        changeUnnoticed(file, "Else artist", "Some artist")
        assertEquals(TagEditorOutcome.SAVED, save(file, restored).outcome)
    }

    // --- Pictures ---------------------------------------------------------------------------------------

    private val image = ArtistPictureFixtures.jpeg(1_200, 1_100).let { FrontArtworkImageData(it, "image/jpeg", 1_200, 1_100) }

    @Test fun anotherPictureThatNeitherSizeNorTimeShowsIsNoticedByEveryEditor() {
        val file = flac()
        val reviewed = repository().readForEditing(song(file))
        val plan = deriveReviewedBatchMetadataEditorState(listOf(song(file)), repository()::readForEditing)
            .set(BatchMetadataField.ALBUM, "Batch album").plan()
        changePictureUnnoticed(file)
        assertTrue("Size and time do not tell", reviewed.baseline!!.revision.matches(file))
        assertRefused(file) { save(file, reviewed) }

        val before = file.readBytes()
        assertEquals(BatchTargetStatus.IDENTITY_MISMATCH, plan.execute(listOf(song(file))).single().status)
        assertArrayEquals(before, file.readBytes())
    }

    @Test fun aCoverIsNeverEmbeddedOverAnotherPictureOrTextThanTheReviewedOne() {
        val guard = object : EmbeddedLyricsWriteGuard {
            override fun isCurrent() = true
            override fun beginCommit() = true
        }
        val changes = mapOf<String, (File) -> Unit>(
            "picture" to ::changePictureUnnoticed,
            "text" to { changeUnnoticed(it, "Some artist", "Else artist") }
        )
        for (side in AlbumArtworkSide.entries) for ((what, change) in changes) {
            val file = flac("$side-$what.flac")
            val files = repository().frontArtworkFiles()
            fun reviewed() = (files.inspect(song(file), side) as FrontArtworkInspection.Writable).baseline
            val stale = reviewed()
            change(file)
            val changed = file.readBytes()
            assertEquals("$side, $what", FrontArtworkEmbedResult.FILE_CHANGED, files.embed(song(file), side, image, stale, guard))
            assertArrayEquals("$side, $what", changed, file.readBytes())
            assertTrue(work.list()!!.isEmpty())
            // Reviewed again, it is the user's decision.
            assertEquals("$side, $what", FrontArtworkEmbedResult.WRITTEN, files.embed(song(file), side, image, reviewed(), guard))
        }
    }

    @Test fun theChangeTimeTellsWhereItIsKnownAndDecidesNothingElsewhere() {
        val known = AudioFileRevision(10L, 20L, changedNanos = 30L)
        assertTrue(known.agreesWith(known.copy()))
        assertFalse(known.agreesWith(known.copy(changedNanos = 31L)))
        assertTrue(known.agreesWith(AudioFileRevision(10L, 20L)))
        assertTrue(AudioFileRevision(10L, 20L).agreesWith(known))
        assertFalse(AudioFileRevision(11L, 20L).agreesWith(known))
        assertFalse(AudioFileRevision(10L, 21L).agreesWith(known))
    }

    // --- Batches ----------------------------------------------------------------------------------------

    private fun executor(hooks: EmbeddedLyricsWriteHooks = EmbeddedLyricsWriteHooks.NONE) = BatchMetadataExecutor(
        resolver = LibraryBatchTargetResolver(),
        capabilityReader = BatchCapabilityReader { MetadataFormatCapabilities.ALL_EDITABLE },
        writer = BatchTargetPatchWriter { target, song, edits, artwork ->
            repository(hooks).writeExplicitMetadataPatch(mock(Context::class.java), song, edits, artwork, target.baseline)
        }
    )

    private fun BatchMetadataPlan.execute(songs: List<Song>, hooks: EmbeddedLyricsWriteHooks = EmbeddedLyricsWriteHooks.NONE) =
        executor(hooks).execute(this, songs, null, BatchCancellationSignal()).targetResults

    @Test fun aBatchWritesTheReviewedFilesAndLeavesTheChangedOnes() {
        val files = listOf("kept.flac", "resized.flac", "unnoticed.flac").map { flac(it) }
        val songs = files.mapIndexed { index, file -> song(file, index + 1L) }
        val plan = deriveReviewedBatchMetadataEditorState(songs, repository()::readForEditing)
            .set(BatchMetadataField.ALBUM, "Batch album").plan()
        flac("resized.flac", artist = "An artist entered in another app")
        changeUnnoticed(files[2], "Some artist", "Else artist")
        val changed = files.drop(1).map { it.readBytes() }

        val results = plan.execute(songs)
        assertEquals(
            listOf(BatchTargetStatus.SUCCESS, BatchTargetStatus.IDENTITY_MISMATCH, BatchTargetStatus.IDENTITY_MISMATCH),
            results.map { it.status }
        )
        assertEquals("Batch album", value(files[0], FieldKey.ALBUM))
        files.drop(1).zip(changed).forEach { (file, bytes) -> assertArrayEquals(file.name, bytes, file.readBytes()) }
        assertFalse("Trying again would not make them the reviewed files", results.drop(1).any { it.isRetryableFailure() })
        assertEquals("What they were reviewed as stays", plan.selectedTargets.drop(1), results.drop(1).map { it.target })
    }

    @Test fun aRetryStartsFromTheRestoredFileAndFromNoOther() {
        val file = flac()
        val songs = listOf(song(file))
        val plan = deriveReviewedBatchMetadataEditorState(songs, repository()::readForEditing)
            .set(BatchMetadataField.ALBUM, "Batch album").plan()
        val fails = object : EmbeddedLyricsWriteHooks {
            override fun afterCommit(original: File): Unit = throw IOException("Synthetic")
        }
        val restored = plan.execute(songs, fails).single()
        assertEquals(BatchTargetStatus.RESTORED, restored.status)
        val retry = plan.copy(selectedTargets = listOf(restored.target))

        changeUnnoticed(file, "Some artist", "Else artist")
        assertEquals(BatchTargetStatus.IDENTITY_MISMATCH, retry.execute(songs).single().status)
        changeUnnoticed(file, "Else artist", "Some artist")
        assertEquals(BatchTargetStatus.SUCCESS, retry.execute(songs).single().status)
    }

    @Test fun aFailedAttemptDoesNotAcceptWhatHappenedToTheFileMeanwhile() {
        val file = flac()
        val songs = listOf(song(file))
        val plan = deriveReviewedBatchMetadataEditorState(songs, repository()::readForEditing)
            .set(BatchMetadataField.ALBUM, "Batch album").plan()
        val blocked = playback.acquire(PlaybackFileUsage.keys(null, file)).use { plan.execute(songs).single() }
        assertEquals(BatchTargetStatus.IN_USE, blocked.status)
        flac(artist = "An artist entered in another app")
        assertEquals(
            BatchTargetStatus.IDENTITY_MISMATCH,
            plan.copy(selectedTargets = listOf(blocked.target)).execute(songs).single().status
        )
    }

    @Test fun aTrackWithoutAReviewedFileIsNotWritten() {
        val file = flac()
        val songs = listOf(song(file))
        val plan = deriveBatchMetadataEditorState(songs) { repository().readTags(it) }
            .set(BatchMetadataField.ALBUM, "Batch album").plan()
        val before = file.readBytes()
        assertEquals(BatchTargetStatus.IDENTITY_MISMATCH, plan.execute(songs).single().status)
        assertArrayEquals(before, file.readBytes())
    }
}
