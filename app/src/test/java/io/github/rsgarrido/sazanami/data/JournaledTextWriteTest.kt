package io.github.rsgarrido.sazanami.data

import android.content.Context
import android.net.Uri
import io.github.rsgarrido.sazanami.data.EmbeddedArtworkFixtures.BACK
import io.github.rsgarrido.sazanami.data.EmbeddedArtworkFixtures.FRONT
import io.github.rsgarrido.sazanami.data.EmbeddedArtworkFixtures.REPLACEMENT
import java.io.File
import java.io.FileNotFoundException
import java.io.IOException
import java.io.RandomAccessFile
import org.jaudiotagger.audio.wav.WavOptions
import org.jaudiotagger.audio.wav.WavSaveOptions
import org.jaudiotagger.tag.FieldKey
import org.jaudiotagger.tag.Tag
import org.jaudiotagger.tag.TagOptionSingleton
import org.jaudiotagger.tag.id3.AbstractID3v2Frame
import org.jaudiotagger.tag.id3.AbstractID3v2Tag
import org.jaudiotagger.tag.id3.framebody.FrameBodyCOMM
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.mockito.Mockito.mock
import org.mockito.Mockito.`when`

/**
 * Text edits, from the single and the batch editor, go through the shared journaled commit: the
 * edit is verified in a private copy before the music file is touched, everything it did not ask
 * to change is proven unchanged, and a file for which that is not possible is refused untouched.
 * Generated fixtures in a temporary folder only.
 */
class JournaledTextWriteTest {
    @get:Rule val temporary = TemporaryFolder()

    private lateinit var music: File
    private lateinit var work: File
    private val locks = MetadataFileWriteLocks()
    private val playback = PlaybackFileUsage()
    private val identity = EmbeddedLyricsTargetIdentity("", "track-1", "synthetic")
    private val titleEdit = mapOf(FieldKey.TITLE to MetadataTextEdit(listOf("Edited title")))

    @Before fun setUp() {
        music = temporary.newFolder("music")
        work = temporary.newFolder("work")
        // As the tag editor configures them.
        TagOptionSingleton.getInstance().apply {
            setWavOptions(WavOptions.READ_ID3_UNLESS_ONLY_INFO)
            setWavSaveOptions(WavSaveOptions.SAVE_BOTH)
        }
    }

    // --- Helpers ----------------------------------------------------------------------------------

    private fun writer(hooks: EmbeddedLyricsWriteHooks = EmbeddedLyricsWriteHooks.NONE) =
        ArtworkMetadataFileWriter(work, hooks, playback)

    private fun repository(hooks: EmbeddedLyricsWriteHooks = EmbeddedLyricsWriteHooks.NONE) =
        TagEditorRepository(EmbeddedLyricsRecovery(work, locks, playback = playback)::isPending, writer(hooks))

    private fun song(file: File): Song {
        val uri = mock(Uri::class.java)
        `when`(uri.toString()).thenReturn("content://media/external/audio/media/${file.name.hashCode()}")
        return Song(
            id = file.name.hashCode().toLong(),
            title = "Synthetic",
            artist = "Synthetic Artist",
            album = "Synthetic Album",
            trackNumber = 0,
            duration = 100L,
            uri = uri,
            filePath = file.absolutePath,
            folderPath = file.parent.orEmpty(),
            albumArtUri = null,
            volumeName = "external",
            displayName = file.name,
            relativePath = "Music/"
        )
    }

    /** As the editor saves: the file's current values with only [change] applied. */
    private fun saveSingle(
        file: File,
        repository: TagEditorRepository = repository(),
        change: EditableSongTags.() -> EditableSongTags = { copy(title = "Edited title") }
    ): TagEditorResult = repository.writeTagsAndArtwork(
        mock(Context::class.java), song(file), repository.readTags(song(file)).change(), artworkUri = null
    )

    private fun saveBatch(
        file: File,
        repository: TagEditorRepository = repository(),
        edits: Map<FieldKey, MetadataTextEdit> = titleEdit
    ): ExplicitMetadataPatchResult =
        repository.writeExplicitMetadataPatch(mock(Context::class.java), song(file), edits, BatchArtworkExecutionEdit.Untouched)

    private fun tag(file: File): Tag = requireNotNull(MetadataTagIO.readTag(file))
    private fun value(file: File, key: FieldKey) = tag(file).getFirst(key).trim().trimEnd('\u0000').trim()
    private fun pictures(file: File) = EmbeddedPictureInventory.list(tag(file)).map { it.signature }

    private fun flipByteFromEnd(file: File, distance: Long) = RandomAccessFile(file, "rw").use { output ->
        val position = output.length() - distance
        output.seek(position)
        val value = output.read()
        output.seek(position)
        output.write(value xor 0xff)
    }

    private fun assertUntouched(file: File, write: () -> Unit) {
        val before = file.readBytes()
        file.setLastModified(1_600_000_000_000)
        val modified = file.lastModified()
        write()
        assertArrayEquals("${file.name}: byte for byte as it was", before, file.readBytes())
        assertEquals("${file.name}: never opened for writing", modified, file.lastModified())
        assertTrue("${file.name}: nothing is left behind", work.list()!!.isEmpty())
    }

    /** Both editors refuse [file] because the edited copy could not be verified. */
    private fun assertNotVerified(file: File) = assertUntouched(file) {
        assertEquals(file.name, TagEditorOutcome.ARTWORK_NOT_VERIFIED, saveSingle(file).outcome)
        val patched = saveBatch(file)
        assertFalse(file.name, patched.wasSuccessful)
        assertEquals("${file.name}: not retried", BatchTargetStatus.UNSUPPORTED, patched.failureKind.toTargetStatus())
    }

    /** Both editors refuse [file] before copying it, because its layout cannot be followed. */
    private fun assertLayoutRefused(file: File) = assertUntouched(file) {
        assertEquals(file.name, TagEditorOutcome.TEXT_LAYOUT_UNSUPPORTED, saveSingle(file).outcome)
        val patched = saveBatch(file)
        assertEquals(file.name, ExplicitPatchFailureKind.TEXT_UNSUPPORTED, patched.failureKind)
        assertEquals("${file.name}: not retried", BatchTargetStatus.UNSUPPORTED, patched.failureKind.toTargetStatus())
    }

    private fun assertWriteRefused(file: File, refusal: ArtworkWriteRefusal, write: () -> ArtworkWriteResult) =
        assertUntouched(file) { assertEquals(ArtworkWriteResult.NotWritten(refusal), write()) }

    /** One file of every supported format, each with lyrics, a front cover and a back cover. */
    private fun filesOfEveryFormat(suffix: String): List<File> {
        fun id3(version: Int) = listOf(
            LyricsAudioFixtures.id3Text(version, "TIT2", "Synthetic title"),
            LyricsAudioFixtures.id3Text(version, "TPE1", "Synthetic Artist"),
            LyricsAudioFixtures.id3Text(version, "TRCK", "3/9"),
            LyricsAudioFixtures.id3Comment(version, "A comment that must survive"),
            LyricsAudioFixtures.id3Uslt(version, "eng", "", "Lyrics that must survive"),
            LyricsAudioFixtures.id3Apic(version, FRONT, pictureType = 3, description = "Cover"),
            LyricsAudioFixtures.id3Apic(version, BACK, pictureType = 4, description = "Back side")
        )
        return listOf(
            LyricsAudioFixtures.mp3(music, "v3$suffix.mp3", version = 3, frames = id3(3)),
            LyricsAudioFixtures.mp3(music, "v4$suffix.mp3", version = 4, frames = id3(4)),
            LyricsAudioFixtures.flac(
                music, "flac$suffix.flac",
                comments = listOf("TITLE" to "Synthetic title", "ARTIST" to "Synthetic Artist", "LYRICS" to "Lyrics that must survive", "CUSTOM" to "Kept"),
                pictures = listOf(LyricsAudioFixtures.flacPicture(FRONT, 3), LyricsAudioFixtures.flacPicture(BACK, 4, "Back"))
            ),
            LyricsAudioFixtures.m4a(
                music, "mp4$suffix.m4a", lyrics = listOf("Lyrics that must survive"), covers = listOf(FRONT, BACK),
                extraItems = listOf(LyricsAudioFixtures.mp4Freeform("CUSTOM", 1, "Kept".toByteArray()))
            ),
            ArtworkContainerFixtures.wav(music, "wav$suffix.wav", id3 = ArtworkContainerFixtures.id3Tag(id3(3))),
            ArtworkContainerFixtures.aiff(music, "aiff$suffix.aiff", id3 = ArtworkContainerFixtures.id3Tag(id3(3))),
            ArtworkContainerFixtures.oggVorbis(
                music, "ogg$suffix.ogg",
                comments = ArtworkContainerFixtures.defaultVorbisComments() + listOf("LYRICS=Lyrics that must survive", "CUSTOM=Kept")
            )
        )
    }

    private fun assertOnlyTheTitleChanges(file: File, title: String, save: () -> Unit) {
        val name = file.name
        val original = file.copyTo(File(temporary.newFolder(), name))
        val tags = repository().readTags(song(file))
        val pictures = pictures(file)
        assertEquals("$name: fixture", 2, pictures.size)

        save()

        assertEquals("$name: every other field", tags.copy(title = title), repository().readTags(song(file)))
        assertEquals("$name: pictures", pictures, pictures(file))
        assertEquals("$name: lyrics", "Lyrics that must survive", value(file, FieldKey.LYRICS))
        assertTrue("$name: audio", AudioContainerLayout.contentPreserved(original, file, AudioContainerKind.forExtension(file.extension)!!))
        assertTrue("$name: no copies or journal are left", work.list()!!.isEmpty())
        playback.awaitUnfenced(PlaybackFileUsage.keys(null, file))
    }

    // --- Saved --------------------------------------------------------------------------------------

    @Test fun theSingleEditorChangesOnlyWhatWasAskedInEveryFormat() {
        filesOfEveryFormat("-single").forEach { file ->
            assertOnlyTheTitleChanges(file, "Edited title") {
                assertEquals(file.name, TagEditorOutcome.SAVED, saveSingle(file).outcome)
            }
        }
    }

    @Test fun theBatchEditorChangesOnlyWhatWasAskedInEveryFormat() {
        filesOfEveryFormat("-batch").forEach { file ->
            assertOnlyTheTitleChanges(file, "Edited title") {
                val patched = saveBatch(file)
                assertTrue("${file.name}: ${patched.message}", patched.wasSuccessful)
            }
        }
    }

    @Test fun severalFieldsAreSetAndClearedTogether() {
        listOf(
            LyricsAudioFixtures.mp3(music, "several.mp3"),
            LyricsAudioFixtures.flac(music, "several.flac", comments = listOf("TITLE" to "Synthetic", "COMMENT" to "To be removed")),
            ArtworkContainerFixtures.oggVorbis(music, "several.ogg")
        ).forEach { file ->
            val saved = saveSingle(file) {
                copy(album = "New album", albumArtist = "First; Second", composer = "New composer", comment = "", copyright = "New copyright")
            }

            assertEquals(file.name, TagEditorOutcome.SAVED, saved.outcome)
            val tags = repository().readTags(song(file))
            assertEquals(file.name, "New album", tags.album)
            assertEquals(file.name, "First; Second", tags.albumArtist)
            assertEquals(file.name, "New composer", tags.composer)
            assertEquals(file.name, "", tags.comment)
            assertEquals(file.name, "New copyright", tags.copyright)
        }
    }

    @Test fun anEditThatChangesNothingNeverTouchesTheFileEvenWhileItPlays() {
        filesOfEveryFormat("-same").forEach { file ->
            playback.acquire(PlaybackFileUsage.keys(null, file)).use {
                assertUntouched(file) {
                    assertEquals(file.name, TagEditorOutcome.NO_CHANGES, saveSingle(file) { this }.outcome)
                    // The WAV fixture's INFO title differs from its ID3 title, and the MP4 one's is another.
                    val same = mapOf(FieldKey.TITLE to MetadataTextEdit(listOf("Synthetic title")))
                    if (!file.name.endsWith(".wav") && !file.name.endsWith(".m4a")) {
                        assertTrue(file.name, saveBatch(file, edits = same).wasSuccessful)
                    }
                }
            }
        }
    }

    // --- ID3 comments ---------------------------------------------------------------------------------

    private fun mp3WithApplicationComments(version: Int) = LyricsAudioFixtures.mp3(
        music, "comments-v$version.mp3", version = version,
        frames = listOf(
            LyricsAudioFixtures.id3Text(version, "TIT2", "Synthetic title"),
            LyricsAudioFixtures.id3Comment(version, " 0000036A 000002F4", description = "iTunNORM"),
            LyricsAudioFixtures.id3Comment(version, "The comment"),
            LyricsAudioFixtures.id3Comment(version, "Calm", description = "Songs-DB_Custom1")
        )
    )

    /** The description of every comment frame; the song's own comment has none. */
    private fun comments(file: File) = (tag(file) as AbstractID3v2Tag)
        .getFields(FieldKey.COMMENT).map { ((it as AbstractID3v2Frame).body as FrameBodyCOMM).description }

    @Test fun editingOrClearingTheCommentKeepsTheValuesApplicationsStoreBesideIt() {
        listOf(3, 4).forEach { version ->
            val file = mp3WithApplicationComments(version)
            assertEquals("The comment", repository().readTags(song(file)).comment)

            assertEquals(TagEditorOutcome.SAVED, saveSingle(file) { copy(comment = "New comment") }.outcome)
            assertEquals("New comment", repository().readTags(song(file)).comment)
            assertEquals(setOf("", "iTunNORM", "Songs-DB_Custom1"), comments(file).toSet())

            assertTrue(saveBatch(file, edits = mapOf(FieldKey.COMMENT to MetadataTextEdit(emptyList()))).wasSuccessful)
            assertEquals("", repository().readTags(song(file)).comment)
            assertEquals(listOf("Songs-DB_Custom1", "iTunNORM"), comments(file).sorted())
        }
    }

    // --- Refused before the music file is modified ---------------------------------------------------

    @Test fun aStagedCopyThatLostSomethingIsNeverCommitted() {
        fun edited(change: (AbstractID3v2Tag) -> Unit): (File) -> Unit = { staged ->
            val target = MetadataTagIO.openForWrite(staged)
            change(target.tag as AbstractID3v2Tag)
            target.write()
        }
        mapOf(
            "lyrics" to edited { it.deleteField(FieldKey.LYRICS) },
            "pictures" to edited { it.deleteArtworkField() },
            "another field" to edited { it.setField(FieldKey.ARTIST, "Someone else") },
            "a hidden field" to edited { it.setField(FieldKey.MOOD, "Added") },
            "the edit itself" to edited { it.setField(FieldKey.TITLE, "Something else") },
            // A byte of the MPEG frames, before the trailing 128-byte ID3v1 tag.
            "audio" to { staged: File -> flipByteFromEnd(staged, 128L + 64L) }
        ).forEach { (lost, tamper) ->
            val file = filesOfEveryFormat("-tampered").first { it.name.startsWith("v4") }
            val hooks = object : EmbeddedLyricsWriteHooks {
                override fun afterStagedWrite(staged: File) = tamper(staged)
            }
            assertUntouched(file) {
                assertEquals(lost, TagEditorOutcome.ARTWORK_NOT_VERIFIED, saveSingle(file, repository(hooks)).outcome)
            }
        }
    }

    @Test fun aTrackThatIsPlayingPausedOrPreloadedIsNotWritten() {
        val file = LyricsAudioFixtures.mp3(music)
        playback.acquire(PlaybackFileUsage.keys(null, file)).use {
            assertUntouched(file) {
                assertEquals(TagEditorOutcome.ARTWORK_IN_USE, saveSingle(file).outcome)
                val patched = saveBatch(file)
                assertEquals(BatchTargetStatus.IN_USE, patched.failureKind.toTargetStatus())
            }
        }
        // Once released, the same edit succeeds.
        assertTrue(saveBatch(file).wasSuccessful)
    }

    @Test fun aTrackLoadedWhileTheEditIsPreparedIsNotWritten() {
        val file = LyricsAudioFixtures.mp3(music)
        var holder: PlaybackFileUsage.Holder? = null
        val loads = object : EmbeddedLyricsWriteHooks {
            override fun beforePreCommitCheck(original: File) {
                holder = playback.acquire(PlaybackFileUsage.keys(null, original))
            }
        }
        assertUntouched(file) { assertEquals(TagEditorOutcome.ARTWORK_IN_USE, saveSingle(file, repository(loads)).outcome) }
        holder!!.close()
    }

    @Test fun aRefusedPermissionLeavesTheFileUntouchedAndIsReportedAsSuch() {
        val file = LyricsAudioFixtures.mp3(music)
        val denied = object : EmbeddedLyricsWriteHooks {
            override fun beforeOpen(original: File) = throw FileNotFoundException("open failed: EACCES (Permission denied)")
        }
        assertUntouched(file) {
            assertEquals(TagEditorOutcome.PERMISSION_DENIED, saveSingle(file, repository(denied)).outcome)
            assertEquals(ExplicitPatchFailureKind.PERMISSION_DENIED, saveBatch(file, repository(denied)).failureKind)
        }
        assertFalse(EmbeddedLyricsRecovery(work, locks, playback = playback).isPending(file))
    }

    @Test fun withoutPrivateWorkSpaceNothingIsWritten() {
        val file = LyricsAudioFixtures.mp3(music)
        val before = file.readBytes()
        val notADirectory = temporary.newFile("not-a-directory")

        val result = ArtworkMetadataFileWriter(notADirectory, playback = playback).writeText(file, identity, titleEdit) { true }

        assertEquals(ArtworkWriteResult.NotWritten(ArtworkWriteRefusal.WRITE_FAILED), result)
        assertArrayEquals(before, file.readBytes())
    }

    @Test fun runningOutOfMemoryWhileVerifyingNeverCommits() {
        val file = LyricsAudioFixtures.mp3(music)
        assertWriteRefused(file, ArtworkWriteRefusal.VERIFICATION_FAILED) {
            writer().writeText(file, identity, titleEdit) { throw OutOfMemoryError("Synthetic") }
        }
    }

    // --- Cancellation -----------------------------------------------------------------------------------

    private class Guard(var current: Boolean = true, private val mayCommit: Boolean = true) : EmbeddedLyricsWriteGuard {
        override fun isCurrent() = current
        override fun beginCommit() = mayCommit
    }

    @Test fun aWriteCancelledBeforeItsCommitBoundaryNeverTouchesTheFile() {
        val file = LyricsAudioFixtures.mp3(music)
        listOf(Guard(current = false), Guard(mayCommit = false)).forEach { guard ->
            assertWriteRefused(file, ArtworkWriteRefusal.CANCELLED) { writer().writeText(file, identity, titleEdit, guard) { true } }
        }
    }

    @Test fun aCancellationAfterTheCommitBoundaryDoesNotHideACompletedWrite() {
        val file = LyricsAudioFixtures.mp3(music)
        val guard = Guard()
        val cancels = object : EmbeddedLyricsWriteHooks {
            override fun afterFirstCommitChunk(original: File) {
                guard.current = false
            }
        }
        assertEquals(ArtworkWriteResult.Written, writer(cancels).writeText(file, identity, titleEdit, guard) { true })
        assertEquals("Edited title", value(file, FieldKey.TITLE))
    }

    // --- After the music file was opened for writing --------------------------------------------------

    @Test fun aFailedCommitIsRestoredAndNeverReportedAsSaved() {
        val file = LyricsAudioFixtures.mp3(music)
        val before = file.readBytes()
        val failures = listOf(
            object : EmbeddedLyricsWriteHooks {
                override fun afterFirstCommitChunk(original: File) = throw IOException("Synthetic device failure")
            },
            object : EmbeddedLyricsWriteHooks {
                override fun afterCommit(original: File) = flipByteFromEnd(original, 1)
            }
        )
        failures.forEach { hooks ->
            val single = saveSingle(file, repository(hooks))
            assertEquals(TagEditorOutcome.ARTWORK_RESTORED, single.outcome)
            assertFalse(single.wasSuccessful)
            assertArrayEquals(before, file.readBytes())
            assertEquals(BatchTargetStatus.RESTORED, saveBatch(file, repository(hooks)).failureKind.toTargetStatus())
            assertArrayEquals(before, file.readBytes())
            assertTrue(work.list()!!.isEmpty())
        }
    }

    @Test fun aRestorationThatFailsIsKeptForRecoveryAsAMetadataEditAndBlocksTheFile() {
        val file = LyricsAudioFixtures.mp3(music)
        val before = file.readBytes()
        val failing = object : EmbeddedLyricsWriteHooks {
            override fun afterCommit(original: File) = throw IOException("Synthetic verification failure")
            override fun beforeRestore(original: File) = throw IOException("Synthetic restore failure")
        }

        assertEquals(TagEditorOutcome.ARTWORK_RECOVERY_REQUIRED, saveSingle(file, repository(failing)).outcome)

        val recovery = EmbeddedLyricsRecovery(work, locks, playback = playback)
        val item = recovery.pending().single()
        assertEquals(JournaledWriteOperation.METADATA, item.operation)
        val unresolved = file.readBytes()
        assertEquals(TagEditorOutcome.RECOVERY_PENDING, saveSingle(file).outcome)
        assertEquals(ExplicitPatchFailureKind.RECOVERY_PENDING, saveBatch(file).failureKind)
        assertArrayEquals(unresolved, file.readBytes())
        assertThrows(PlaybackFileUsage.UnresolvedFileWriteException::class.java) {
            playback.awaitUnfenced(PlaybackFileUsage.keys(null, file))
        }

        assertEquals(EmbeddedLyricsRecoveryResult.Restored, recovery.restore(item.id, verifiedTarget = file))
        assertArrayEquals(before, file.readBytes())
        assertEquals("Editable again once resolved", TagEditorOutcome.SAVED, saveSingle(file).outcome)
    }

    // --- Files whose preservation cannot be established ------------------------------------------------

    @Test fun layoutsTheAudioCheckCannotFollowAreRefused() {
        val junk = File(music, "junk.mp3").apply {
            writeBytes(ArtworkContainerFixtures.defaultId3() + ByteArray(64) { 0x55 } + LyricsAudioFixtures.mpegFrames())
        }
        val secondList = ArtworkContainerFixtures.infoList(listOf(ArtworkContainerFixtures.infoItem("ICMT", "Unread second list")))
        val lists = ArtworkContainerFixtures.wav(music, "lists.wav", extraChunks = listOf("LIST" to secondList))
        listOf(junk, lists).forEach(::assertLayoutRefused)
    }

    @Test fun anId3v2TagCreatedBesideAnId3v1TagHidesNoneOfItsValues() {
        val single = LyricsAudioFixtures.mp3(music, "v1-only-single.mp3", id3v2 = false)
        val batch = LyricsAudioFixtures.mp3(music, "v1-only-batch.mp3", id3v2 = false)
        val tags = repository().readTags(song(single))

        assertEquals(TagEditorOutcome.SAVED, saveSingle(single).outcome)
        assertTrue(saveBatch(batch).wasSuccessful)

        listOf(single, batch).forEach { assertEquals(it.name, tags.copy(title = "Edited title"), repository().readTags(song(it))) }
    }

    @Test fun aFrameTheTagReaderSkippedAsADuplicateIsKeptUnlessItsFieldIsEdited() {
        val file = LyricsAudioFixtures.mp3(
            music, "duplicate.mp3",
            frames = LyricsAudioFixtures.defaultId3Frames(4) + LyricsAudioFixtures.id3Text(4, "TALB", "Another album")
        )
        fun albums() = Id3StoredTag.parse(AudioContainerLayout.id3Tag(file, AudioContainerKind.MP3)!!).frames
            .filter { it.id == "TALB" }.map { Id3Text.firstValue(it.content) }

        assertEquals(TagEditorOutcome.SAVED, saveSingle(file).outcome)
        assertEquals(listOf("Synthetic Album", "Another album"), albums())
        // Editing that very field replaces both.
        assertEquals(TagEditorOutcome.SAVED, saveSingle(file) { copy(album = "New album") }.outcome)
        assertEquals(listOf("New album"), albums())
    }

    @Test fun vorbisCommentsTheTagWriterWouldConvertAreRefused() {
        fun patched(name: String, value: String, change: (ByteArray, Int) -> Unit): File {
            val file = LyricsAudioFixtures.flac(music, name, comments = listOf("TITLE" to "Synthetic", "NOTE" to value))
            val bytes = file.readBytes()
            change(bytes, String(bytes, Charsets.ISO_8859_1).indexOf("NOTE=$value"))
            return file.apply { writeBytes(bytes) }
        }
        // Latin-1 text, and a comment without a name.
        assertNotVerified(patched("latin1.flac", "Cafe") { bytes, at -> bytes[at + "NOTE=Caf".length] = 0xe9.toByte() })
        assertNotVerified(patched("nameless.flac", "abc") { bytes, at -> bytes[at + "NOTE".length] = ' '.code.toByte() })
    }

    @Test fun mp4ItemsTheTagWriterWouldConvertOrDropAreRefused() {
        val binary = LyricsAudioFixtures.mp4Freeform("Encoding Params", 0, "vers".toByteArray() + byteArrayOf(0, 0, 0, 1))
        val several = LyricsAudioFixtures.mp4Item("\u00a9wrt", "First composer", "Second composer")
        assertNotVerified(LyricsAudioFixtures.m4a(music, "binary.m4a", extraItems = listOf(binary)))
        assertNotVerified(LyricsAudioFixtures.m4a(music, "several.m4a", extraItems = listOf(several)))
    }

    @Test fun textSavedWithACoverIsHeldToTheSameChecks() {
        val binary = LyricsAudioFixtures.mp4Freeform("Encoding Params", 0, "vers".toByteArray() + byteArrayOf(0, 0, 0, 1))
        val file = LyricsAudioFixtures.m4a(music, "binary-cover.m4a", extraItems = listOf(binary))
        assertWriteRefused(file, ArtworkWriteRefusal.VERIFICATION_FAILED) {
            writer().write(
                file, identity, titleEdit, FrontArtworkChange.Replace(FrontArtworkImageData(REPLACEMENT, "image/jpeg", 1, 1))
            ) { true }
        }
    }

    // --- What the tag reader cannot show ------------------------------------------------------------------

    private fun preserved(before: File, after: File, vararg edited: String) = UneditedMetadataCheck.preserved(
        before, after, AudioContainerKind.forExtension(before.extension)!!, emptySet(), edited.toSet()
    )

    @Test fun lostChaptersAndChangedFreeformTypesAreNoticed() {
        val text = LyricsAudioFixtures.mp4Freeform("CUSTOM", 1, "Kept".toByteArray())
        val number = LyricsAudioFixtures.mp4Freeform("CUSTOM", 0, "Kept".toByteArray())
        val chapters = LyricsAudioFixtures.mp4Chapters("Intro")
        val original = LyricsAudioFixtures.m4a(music, "a.m4a", extraItems = listOf(number), userData = chapters)

        assertTrue(preserved(original, LyricsAudioFixtures.m4a(music, "b.m4a", extraItems = listOf(number), userData = chapters)))
        // Space for later edits may come and go.
        assertTrue(preserved(original, LyricsAudioFixtures.m4a(music, "c.m4a", extraItems = listOf(number), userData = chapters, freeInMeta = 64)))
        assertFalse(preserved(original, LyricsAudioFixtures.m4a(music, "d.m4a", extraItems = listOf(number))))
        val retyped = LyricsAudioFixtures.m4a(music, "e.m4a", extraItems = listOf(text), userData = chapters)
        assertFalse(preserved(original, retyped))
        assertTrue("Only an edited item may change", preserved(original, retyped, "----:com.apple.iTunes:CUSTOM"))
    }

    @Test fun repeatedVorbisCommentsAreComparedInOrder() {
        fun flac(name: String, vararg notes: String) =
            LyricsAudioFixtures.flac(music, name, comments = listOf("TITLE" to "Synthetic") + notes.map { "NOTE" to it })
        val original = flac("a.flac", "One", "Two")
        assertTrue(preserved(original, flac("b.flac", "One", "Two")))
        assertFalse(preserved(original, flac("c.flac", "Two", "One")))
        assertFalse(preserved(original, flac("d.flac", "One")))
        assertTrue(preserved(original, flac("e.flac", "One"), "NOTE"))
    }

    // --- Batches of real files ------------------------------------------------------------------------------

    private fun executor(repository: TagEditorRepository) = BatchMetadataExecutor(
        resolver = BatchTargetResolver { target, songs ->
            songs.firstOrNull { it.membershipKey() == target.referenceKey }?.let(BatchTargetResolution::Resolved)
                ?: BatchTargetResolution.Missing("missing")
        },
        capabilityReader = BatchCapabilityReader { MetadataFormatCapabilities.ALL_EDITABLE },
        writer = BatchTargetPatchWriter { song, edits, artwork ->
            repository.writeExplicitMetadataPatch(mock(Context::class.java), song, edits, artwork)
        }
    )

    private fun albumPlan(songs: List<Song>) = BatchMetadataPlan(
        selectedTargets = songs.map { song ->
            BatchMetadataTargetId(
                referenceKey = song.membershipKey(),
                mediaStoreId = song.id,
                filePath = song.filePath,
                volumeName = song.volumeName,
                displayName = song.displayName
            )
        },
        fieldChanges = mapOf(
            BatchMetadataField.ALBUM to BatchMetadataFieldChange(BatchInitialValue.Mixed, BatchEditIntent.Set(BatchMetadataValue.Text("New album")))
        ),
        artworkChange = null
    )

    @Test fun aBatchReportsEachFileAndContinuesPastTheOnesItRefuses() {
        val first = LyricsAudioFixtures.mp3(music, "first.mp3")
        // A header flag that is not defined.
        val refused = LyricsAudioFixtures.mp3(music, "refused.mp3", version = 3).apply { writeBytes(readBytes().also { it[5] = 0x10 }) }
        val playing = LyricsAudioFixtures.mp3(music, "playing.mp3")
        val last = LyricsAudioFixtures.flac(music, "last.flac")
        val songs = listOf(first, refused, playing, last).map(::song)
        val untouched = listOf(refused, playing).associateWith { it.readBytes() }

        val result = playback.acquire(PlaybackFileUsage.keys(null, playing)).use {
            executor(repository()).execute(albumPlan(songs), songs, null, BatchCancellationSignal())
        }

        assertEquals(
            listOf(BatchTargetStatus.SUCCESS, BatchTargetStatus.UNSUPPORTED, BatchTargetStatus.IN_USE, BatchTargetStatus.SUCCESS),
            result.targetResults.map { it.status }
        )
        listOf(first, last).forEach { assertEquals(it.name, "New album", value(it, FieldKey.ALBUM)) }
        untouched.forEach { (file, bytes) -> assertArrayEquals(file.name, bytes, file.readBytes()) }
        assertTrue(work.list()!!.isEmpty())
    }

    @Test fun stoppingABatchCompletesTheFileBeingWrittenAndLeavesTheRest() {
        val files = listOf("one.mp3", "two.mp3", "three.mp3").map { LyricsAudioFixtures.mp3(music, it) }
        val songs = files.map(::song)
        val rest = files.drop(1).map { it.readBytes() }
        val signal = BatchCancellationSignal()
        val stops = object : EmbeddedLyricsWriteHooks {
            override fun afterFirstCommitChunk(original: File) = signal.cancel()
        }

        val result = executor(repository(stops)).execute(albumPlan(songs), songs, null, signal)

        assertTrue(result.wasCancelled)
        assertEquals("The completed write is reported as such", 1, result.successCount)
        assertEquals(2, result.notProcessedCount)
        assertEquals("New album", value(files[0], FieldKey.ALBUM))
        files.drop(1).zip(rest).forEach { (file, bytes) -> assertArrayEquals(file.name, bytes, file.readBytes()) }
    }
}
