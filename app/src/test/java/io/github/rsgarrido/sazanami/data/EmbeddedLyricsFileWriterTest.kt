package io.github.rsgarrido.sazanami.data

import io.github.rsgarrido.sazanami.lyrics.FileEmbeddedLyricsReader
import java.io.File
import java.io.IOException
import java.io.RandomAccessFile
import org.jaudiotagger.tag.FieldKey
import org.jaudiotagger.tag.flac.FlacTag
import org.jaudiotagger.tag.id3.AbstractID3v2Frame
import org.jaudiotagger.tag.id3.AbstractID3v2Tag
import org.jaudiotagger.tag.id3.framebody.FrameBodyUSLT
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeFalse
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

/**
 * The embedded lyrics writer against generated MP3, FLAC and M4A files ([LyricsAudioFixtures]):
 * exact read-back through the existing reader, preservation of every other metadata item, the
 * artwork and the audio bytes, the narrow replacement policy, and the failure, verification and
 * recovery paths. All files live in a temporary folder; no personal music file is involved.
 */
class EmbeddedLyricsFileWriterTest {
    @get:Rule val temporary = TemporaryFolder()

    private lateinit var music: File
    private lateinit var work: File
    private val reader = FileEmbeddedLyricsReader()
    private val locks = MetadataFileWriteLocks()
    private val playback = PlaybackFileUsage()

    @Before fun setUp() {
        music = temporary.newFolder("music")
        work = temporary.newFolder("work")
    }

    private fun writer(hooks: EmbeddedLyricsWriteHooks = EmbeddedLyricsWriteHooks.NONE) =
        EmbeddedLyricsFileWriter(work, locks, reader, hooks, playback)

    private val allow = object : EmbeddedLyricsWriteGuard {
        override fun isCurrent() = true
        override fun beginCommit() = true
    }

    private fun writable(file: File, synchronized: Boolean, writer: EmbeddedLyricsFileWriter = writer()) =
        writer.inspect(file, synchronized) as EmbeddedLyricsInspection.Writable

    private fun write(
        file: File,
        text: String,
        synchronized: Boolean = text.startsWith("["),
        guard: EmbeddedLyricsWriteGuard = allow,
        writer: EmbeddedLyricsFileWriter = writer()
    ): EmbeddedLyricsWriteResult {
        val revision = writable(file, synchronized, writer).revision
        return writer.write(file, text, synchronized, revision, guard)
    }

    private fun lyricsOf(file: File): List<String> = reader.read(file, "track").candidates.map { it.text }

    private fun payload(file: File, format: EmbeddedLyricsFileFormat): List<ByteArray> {
        val layout = AudioContainerLayout.read(file, format)
        return RandomAccessFile(file, "r").use { input ->
            layout.payload.map { region ->
                ByteArray(region.length.toInt()).also { input.seek(region.start); input.readFully(it) }
            }
        }
    }

    private fun assertPayloadEqual(expected: List<ByteArray>, actual: List<ByteArray>) {
        assertEquals(expected.size, actual.size)
        expected.zip(actual).forEach { (a, b) -> assertArrayEquals(a, b) }
    }

    private fun assertUntouched(file: File, before: ByteArray) {
        assertArrayEquals(before, file.readBytes())
        assertEquals(listOf(file.name), music.list()!!.toList())
    }

    // --- MP3 -----------------------------------------------------------------------------------

    @Test fun mp3WithoutLyricsGainsOneUsltFrameAndKeepsEverythingElse() {
        val file = LyricsAudioFixtures.mp3(music)
        val format = EmbeddedLyricsFileFormat.MP3
        val audio = payload(file, format)
        val field = writable(file, synchronized = false).field
        val metadata = EmbeddedLyricsFields.fingerprint(file, format, field)
        val layoutBefore = AudioContainerLayout.read(file, format)

        val result = write(file, PLAIN) as EmbeddedLyricsWriteResult.Written

        assertTrue(result.changed)
        assertFalse(result.replacedExisting)
        assertEquals(listOf(PLAIN), lyricsOf(file))
        assertEquals(metadata, EmbeddedLyricsFields.fingerprint(file, format, field))
        assertPayloadEqual(audio, payload(file, format))
        // Short lyrics fit the tag's padding: the audio stays where it was.
        assertTrue(layoutBefore.payloadInPlace(AudioContainerLayout.read(file, format)))
        val tag = MetadataTagIO.readTag(file, "mp3") as AbstractID3v2Tag
        assertEquals("Synthetic Artist", tag.getFirst(FieldKey.ARTIST))
        assertEquals(1, tag.artworkList.size)
        assertArrayEquals(LyricsAudioFixtures.ARTWORK, tag.firstArtwork.binaryData)
        val body = (tag.getFields(FieldKey.LYRICS).single() as AbstractID3v2Frame).body as FrameBodyUSLT
        assertEquals(EmbeddedLyricsFields.UNKNOWN_LANGUAGE, body.language)
        assertEquals("", body.description)
        assertTrue(work.list()!!.isEmpty())
        assertEquals(listOf(file.name), music.list()!!.toList())
    }

    @Test fun synchronizedLrcIsStoredVerbatimInAnExistingId3v23Frame() {
        val file = LyricsAudioFixtures.mp3(music, version = 3,
            frames = LyricsAudioFixtures.defaultId3Frames(3) + LyricsAudioFixtures.id3Uslt(3, "eng", "", "Old words"))
        val audio = payload(file, EmbeddedLyricsFileFormat.MP3)

        val result = write(file, SYNCED) as EmbeddedLyricsWriteResult.Written

        assertTrue(result.replacedExisting)
        // Timestamps, offset, metadata tags, word timing and non-Latin text are byte-for-byte the document.
        assertEquals(listOf(SYNCED), lyricsOf(file))
        val tag = MetadataTagIO.readTag(file, "mp3") as AbstractID3v2Tag
        val body = (tag.getFields(FieldKey.LYRICS).single() as AbstractID3v2Frame).body as FrameBodyUSLT
        assertEquals("eng", body.language)
        assertPayloadEqual(audio, payload(file, EmbeddedLyricsFileFormat.MP3))
    }

    @Test fun onlyTheLanguageNeutralFrameIsReplacedAmongSeveral() {
        val file = LyricsAudioFixtures.mp3(music, frames = LyricsAudioFixtures.defaultId3Frames(4) +
            LyricsAudioFixtures.id3Uslt(4, "jpn", "Japanese", "日本語の歌詞") +
            LyricsAudioFixtures.id3Uslt(4, "XXX", "", "Old default"))

        assertTrue((write(file, PLAIN) as EmbeddedLyricsWriteResult.Written).replacedExisting)

        assertEquals(setOf("日本語の歌詞", PLAIN), lyricsOf(file).toSet())
    }

    @Test fun ambiguousSyltAndVersion22TagsAreRefusedWithoutTouchingTheFile() {
        val ambiguous = LyricsAudioFixtures.mp3(music, name = "a.mp3", frames =
            listOf(LyricsAudioFixtures.id3Uslt(4, "eng", "", "English"), LyricsAudioFixtures.id3Uslt(4, "spa", "", "Español")))
        val sylt = LyricsAudioFixtures.mp3(music, name = "b.mp3", frames = listOf(LyricsAudioFixtures.id3Sylt(4)))
        val cases = mapOf(
            ambiguous to EmbeddedLyricsWriteProblem.AMBIGUOUS_EXISTING_LYRICS,
            sylt to EmbeddedLyricsWriteProblem.UNSUPPORTED_EXISTING_LYRICS
        )
        cases.forEach { (file, problem) ->
            val before = file.readBytes()
            assertEquals(problem, (writer().inspect(file, false) as EmbeddedLyricsInspection.NotWritable).problem)
            assertArrayEquals(before, file.readBytes())
        }
    }

    @Test fun aWriteThatMovesTheAudioShiftsItIntact() {
        // No padding: any new frame grows the tag and moves the audio.
        val file = LyricsAudioFixtures.mp3(music, padding = 0)
        val layoutBefore = AudioContainerLayout.read(file, EmbeddedLyricsFileFormat.MP3)
        val audio = payload(file, EmbeddedLyricsFileFormat.MP3)

        write(file, PLAIN) as EmbeddedLyricsWriteResult.Written

        assertEquals(listOf(PLAIN), lyricsOf(file))
        assertFalse(layoutBefore.payloadInPlace(AudioContainerLayout.read(file, EmbeddedLyricsFileFormat.MP3)))
        assertPayloadEqual(audio, payload(file, EmbeddedLyricsFileFormat.MP3))
    }

    @Test fun lyricsAlreadyInTheFileAreNotWrittenAgain() {
        val file = LyricsAudioFixtures.mp3(music, frames = listOf(LyricsAudioFixtures.id3Uslt(4, "XXX", "", PLAIN)))
        val before = file.readBytes()
        val result = write(file, PLAIN) as EmbeddedLyricsWriteResult.Written
        assertFalse(result.changed)
        assertUntouched(file, before)
    }

    // --- FLAC ----------------------------------------------------------------------------------

    @Test fun flacGainsALyricsCommentAndKeepsBlocksVendorPictureAndFrames() {
        val file = LyricsAudioFixtures.flac(music)
        val format = EmbeddedLyricsFileFormat.FLAC
        val audio = payload(file, format)
        val field = writable(file, synchronized = true).field
        val metadata = EmbeddedLyricsFields.fingerprint(file, format, field)

        val result = write(file, SYNCED) as EmbeddedLyricsWriteResult.Written

        assertFalse(result.replacedExisting)
        assertEquals(listOf(SYNCED), lyricsOf(file))
        assertEquals(metadata, EmbeddedLyricsFields.fingerprint(file, format, field))
        assertPayloadEqual(audio, payload(file, format))
        val tag = MetadataTagIO.readTag(file, "flac") as FlacTag
        assertEquals("Synthetic vendor 1.0", tag.vorbisCommentTag.vendor)
        assertEquals(SYNCED, tag.vorbisCommentTag.getFirst("LYRICS"))
        assertArrayEquals(LyricsAudioFixtures.ARTWORK, tag.images.single().imageData)
    }

    @Test fun flacUnsyncedLyricsAreReplacedOnlyWithPlainText() {
        val file = LyricsAudioFixtures.flac(music, comments = listOf("TITLE" to "Synthetic", "UNSYNCEDLYRICS" to "Old words"))
        val before = file.readBytes()
        val refused = writer().inspect(file, synchronized = true) as EmbeddedLyricsInspection.NotWritable
        assertEquals(EmbeddedLyricsWriteProblem.UNSUPPORTED_EXISTING_LYRICS, refused.problem)
        assertArrayEquals(before, file.readBytes())

        assertTrue((write(file, PLAIN, synchronized = false) as EmbeddedLyricsWriteResult.Written).replacedExisting)
        val tag = MetadataTagIO.readTag(file, "flac") as FlacTag
        assertEquals(PLAIN, tag.vorbisCommentTag.getFirst("UNSYNCEDLYRICS"))
        assertTrue(tag.vorbisCommentTag.getFields("LYRICS").isEmpty())
    }

    @Test fun flacWithTwoLyricsCommentsIsAmbiguous() {
        val file = LyricsAudioFixtures.flac(music, comments = listOf("LYRICS" to "One", "UNSYNCEDLYRICS" to "Two"))
        val problem = (writer().inspect(file, false) as EmbeddedLyricsInspection.NotWritable).problem
        assertEquals(EmbeddedLyricsWriteProblem.AMBIGUOUS_EXISTING_LYRICS, problem)
    }

    // --- MP4 -----------------------------------------------------------------------------------

    @Test fun m4aLyricsAtomIsReplacedAndTheMediaDataKept() {
        val file = LyricsAudioFixtures.m4a(music, lyrics = listOf("Old words"))
        val format = EmbeddedLyricsFileFormat.MP4
        val audio = payload(file, format)
        val field = writable(file, synchronized = true).field
        val metadata = EmbeddedLyricsFields.fingerprint(file, format, field)

        assertTrue((write(file, SYNCED) as EmbeddedLyricsWriteResult.Written).replacedExisting)

        assertEquals(listOf(SYNCED), lyricsOf(file))
        assertEquals(metadata, EmbeddedLyricsFields.fingerprint(file, format, field))
        assertPayloadEqual(audio, payload(file, format))
        val tag = MetadataTagIO.readTag(file, "m4a")!!
        assertEquals("Synthetic Artist", tag.getFirst(FieldKey.ARTIST))
        assertArrayEquals(LyricsAudioFixtures.ARTWORK, tag.firstArtwork.binaryData)
    }

    @Test fun m4aWithoutLyricsGainsAnAtom() {
        val file = LyricsAudioFixtures.m4a(music, freeInMeta = 4096)
        val audio = payload(file, EmbeddedLyricsFileFormat.MP4)
        assertFalse((write(file, PLAIN) as EmbeddedLyricsWriteResult.Written).replacedExisting)
        assertEquals(listOf(PLAIN), lyricsOf(file))
        assertPayloadEqual(audio, payload(file, EmbeddedLyricsFileFormat.MP4))
    }

    @Test fun m4aWithTwoLyricsAtomsIsAmbiguous() {
        val file = LyricsAudioFixtures.m4a(music, lyrics = listOf("One", "Two"))
        val problem = (writer().inspect(file, false) as EmbeddedLyricsInspection.NotWritable).problem
        assertEquals(EmbeddedLyricsWriteProblem.AMBIGUOUS_EXISTING_LYRICS, problem)
    }

    // --- Capability and file checks ------------------------------------------------------------

    @Test fun formatsWithoutAVerifiedWritePathAreUnsupported() {
        for (name in listOf("synthetic.ogg", "synthetic.wav", "synthetic.aiff")) {
            val file = File(music, name)
            File(javaClass.classLoader!!.getResource("lyrics/$name")!!.toURI()).copyTo(file)
            val before = file.readBytes()
            val problem = (writer().inspect(file, false) as EmbeddedLyricsInspection.NotWritable).problem
            assertEquals(name, EmbeddedLyricsWriteProblem.UNSUPPORTED_FORMAT, problem)
            assertArrayEquals(before, file.readBytes())
        }
        assertNull(EmbeddedLyricsFileFormat.forExtension("m4b"))
        assertNull(EmbeddedLyricsFileFormat.forExtension("opus"))
        assertEquals(EmbeddedLyricsFileFormat.MP4, EmbeddedLyricsFileFormat.forExtension("M4A"))
    }

    @Test fun mismatchedDamagedAndMissingFilesAreRefused() {
        val flacNamedMp3 = LyricsAudioFixtures.flac(music).let { flac -> File(music, "disguised.mp3").also { flac.renameTo(it) } }
        val damaged = LyricsAudioFixtures.mp3(music, name = "damaged.mp3").also { file ->
            // Declares a tag larger than the file.
            RandomAccessFile(file, "rw").use { it.seek(6); it.write(byteArrayOf(0x7f, 0x7f, 0x7f, 0x7f)) }
        }
        listOf(flacNamedMp3, damaged).forEach { file ->
            val before = file.readBytes()
            assertTrue(file.name, writer().inspect(file, false) is EmbeddedLyricsInspection.NotWritable)
            assertArrayEquals(before, file.readBytes())
        }
        val missing = writer().inspect(File(music, "missing.mp3"), false) as EmbeddedLyricsInspection.NotWritable
        assertEquals(EmbeddedLyricsWriteProblem.FILE_UNAVAILABLE, missing.problem)
    }

    @Test fun aFileChangedAfterConfirmationIsNotWritten() {
        val file = LyricsAudioFixtures.mp3(music)
        val revision = writable(file, false).revision
        file.setLastModified(file.lastModified() - 10_000)
        val before = file.readBytes()

        val result = writer().write(file, PLAIN, false, revision, allow) as EmbeddedLyricsWriteResult.NotWritten

        assertEquals(EmbeddedLyricsWriteProblem.FILE_CHANGED, result.problem)
        assertUntouched(file, before)
    }

    @Test fun overlappingWritesToOneFileAreRefused() {
        val file = LyricsAudioFixtures.mp3(music)
        val before = file.readBytes()
        val revision = writable(file, false).revision
        locks.acquire(file).use {
            val result = writer().write(file, PLAIN, false, revision, allow) as EmbeddedLyricsWriteResult.NotWritten
            assertEquals(EmbeddedLyricsWriteProblem.WRITE_IN_PROGRESS, result.problem)
        }
        assertUntouched(file, before)
    }

    @Test fun cancellationBeforeTheCommitBoundaryLeavesTheFileUntouched() {
        val file = LyricsAudioFixtures.mp3(music)
        val before = file.readBytes()
        val stale = object : EmbeddedLyricsWriteGuard {
            override fun isCurrent() = false
            override fun beginCommit() = false
        }
        val refusedAtBoundary = object : EmbeddedLyricsWriteGuard {
            override fun isCurrent() = true
            override fun beginCommit() = false
        }
        for (guard in listOf(stale, refusedAtBoundary)) {
            val result = write(file, PLAIN, guard = guard) as EmbeddedLyricsWriteResult.NotWritten
            assertEquals(EmbeddedLyricsWriteProblem.CANCELLED, result.problem)
            assertUntouched(file, before)
        }
        assertTrue(work.list()!!.isEmpty())
    }

    @Test fun aStagedCopyThatDoesNotVerifyIsNeverCommitted() {
        val file = LyricsAudioFixtures.mp3(music)
        val before = file.readBytes()
        val corruptAudio = object : EmbeddedLyricsWriteHooks {
            override fun afterStagedWrite(staged: File) = flipLastByte(staged)
        }
        val committed = intArrayOf(0)
        val guard = object : EmbeddedLyricsWriteGuard {
            override fun isCurrent() = true
            override fun beginCommit(): Boolean { committed[0]++; return true }
        }

        val result = write(file, PLAIN, guard = guard, writer = writer(corruptAudio)) as EmbeddedLyricsWriteResult.NotWritten

        assertEquals(EmbeddedLyricsWriteProblem.VERIFICATION_FAILED, result.problem)
        assertEquals(0, committed[0])
        assertUntouched(file, before)
    }

    @Test fun aFailureWhileCommittingRestoresTheOriginal() {
        val file = LyricsAudioFixtures.mp3(music)
        val before = file.readBytes()
        val failMidway = object : EmbeddedLyricsWriteHooks {
            override fun afterFirstCommitChunk(original: File) = throw IOException("Synthetic device failure")
        }

        val result = write(file, PLAIN, writer = writer(failMidway)) as EmbeddedLyricsWriteResult.Restored

        assertFalse(result.verificationFailed)
        assertUntouched(file, before)
        assertTrue(work.list()!!.isEmpty())
    }

    @Test fun aCommittedResultThatDoesNotVerifyIsRestored() {
        val file = LyricsAudioFixtures.mp3(music)
        val before = file.readBytes()
        val damageAfterCommit = object : EmbeddedLyricsWriteHooks {
            override fun afterCommit(original: File) = flipLastByte(original)
        }

        val result = write(file, PLAIN, writer = writer(damageAfterCommit)) as EmbeddedLyricsWriteResult.Restored

        assertTrue(result.verificationFailed)
        assertUntouched(file, before)
    }

    @Test fun aFailedRestoreIsReportedAndKeepsThePrivateRecoveryCopy() {
        val file = LyricsAudioFixtures.mp3(music)
        val before = file.readBytes()
        val failEverything = object : EmbeddedLyricsWriteHooks {
            override fun afterCommit(original: File) = flipLastByte(original)
            override fun beforeRestore(original: File) = throw IOException("Synthetic restore failure")
        }

        val result = write(file, PLAIN, writer = writer(failEverything))

        assertEquals(EmbeddedLyricsWriteResult.RecoveryFailed, result)
        assertNotEquals(before.toList(), file.readBytes().toList())
        // The fence is gone, but playback refuses the damaged file instead of reading it.
        playback.tryFence(PlaybackFileUsage.keys(null, file))!!.close()
        assertThrows(PlaybackFileUsage.UnresolvedFileWriteException::class.java) {
            playback.awaitUnfenced(PlaybackFileUsage.keys(null, file))
        }
        val kept = work.listFiles()!!.single()
        // The journal, the pre-write copy and the verified new file stay for recovery.
        val journal = EmbeddedLyricsWriteJournal.read(kept)!!
        assertEquals(file.absolutePath, journal.targetPath)
        assertArrayEquals(before, File(kept, "original.mp3").readBytes())
        assertTrue(File(kept, "written.mp3").isFile)
        assertFalse(File(kept, "staged").exists())
        // The recovery copy is never placed next to the music file, and survives later writes.
        assertEquals(listOf(file.name), music.list()!!.toList())
        val other = LyricsAudioFixtures.mp3(music, name = "other.mp3")
        write(other, PLAIN) as EmbeddedLyricsWriteResult.Written
        assertTrue(File(kept, "original.mp3").exists())
    }

    // --- Immediately before the commit boundary ---------------------------------------------------

    @Test fun aSameSizeSameTimeChangeJustBeforeTheBoundaryIsDetectedByContent() {
        val file = LyricsAudioFixtures.mp3(music)
        var changed: ByteArray? = null
        val externalEdit = object : EmbeddedLyricsWriteHooks {
            // Another app rewrites one audio byte and restores the modification time.
            override fun beforePreCommitCheck(original: File) {
                val modified = original.lastModified()
                flipLastByte(original)
                original.setLastModified(modified)
                changed = original.readBytes()
            }
        }
        val committed = intArrayOf(0)
        val guard = object : EmbeddedLyricsWriteGuard {
            override fun isCurrent() = true
            override fun beginCommit(): Boolean { committed[0]++; return true }
        }

        val result = write(file, PLAIN, guard = guard, writer = writer(externalEdit)) as EmbeddedLyricsWriteResult.NotWritten

        assertEquals(EmbeddedLyricsWriteProblem.FILE_CHANGED, result.problem)
        assertEquals(0, committed[0])
        // The other app's change is kept, not overwritten.
        assertArrayEquals(changed, file.readBytes())
        assertTrue(work.list()!!.isEmpty())
    }

    @Test fun cancellationDuringThePreCommitComparisonWritesNothing() {
        val file = LyricsAudioFixtures.mp3(music)
        val before = file.readBytes()
        val current = booleanArrayOf(true)
        val cancelThere = object : EmbeddedLyricsWriteHooks {
            override fun beforePreCommitCheck(original: File) { current[0] = false }
        }
        val committed = intArrayOf(0)
        val guard = object : EmbeddedLyricsWriteGuard {
            override fun isCurrent() = current[0]
            override fun beginCommit(): Boolean { committed[0]++; return current[0] }
        }

        val result = write(file, PLAIN, guard = guard, writer = writer(cancelThere)) as EmbeddedLyricsWriteResult.NotWritten

        assertEquals(EmbeddedLyricsWriteProblem.CANCELLED, result.problem)
        assertEquals(0, committed[0])
        assertUntouched(file, before)
        assertTrue(work.list()!!.isEmpty())
    }

    // --- Playback sources ---------------------------------------------------------------------------

    @Test fun aFileHeldByPlaybackIsNeverWritten() {
        val file = LyricsAudioFixtures.mp3(music)
        val before = file.readBytes()
        val revision = writable(file, false).revision
        // Paused or preloaded: a held file is not released by pausing.
        playback.acquire(PlaybackFileUsage.keys(null, file)).use {
            val result = writer().write(file, PLAIN, false, revision, allow) as EmbeddedLyricsWriteResult.NotWritten
            assertEquals(EmbeddedLyricsWriteProblem.PLAYBACK_CONFLICT, result.problem)
        }
        assertUntouched(file, before)
        assertTrue(work.list()!!.isEmpty())
    }

    @Test fun aFileThatPlaybackAcquiresWhileTheCopyIsPreparedIsNeverWritten() {
        val file = LyricsAudioFixtures.mp3(music)
        val before = file.readBytes()
        var hold: PlaybackFileUsage.Holder? = null
        val acquireDuringStaging = object : EmbeddedLyricsWriteHooks {
            override fun afterStagedWrite(staged: File) { hold = playback.acquire(PlaybackFileUsage.keys(null, file)) }
        }
        val committed = intArrayOf(0)
        val guard = object : EmbeddedLyricsWriteGuard {
            override fun isCurrent() = true
            override fun beginCommit(): Boolean { committed[0]++; return true }
        }
        try {
            val result = write(file, PLAIN, guard = guard, writer = writer(acquireDuringStaging)) as EmbeddedLyricsWriteResult.NotWritten
            assertEquals(EmbeddedLyricsWriteProblem.PLAYBACK_CONFLICT, result.problem)
        } finally {
            hold?.close()
        }
        assertEquals(0, committed[0])
        assertUntouched(file, before)
        assertTrue(work.list()!!.isEmpty())
    }

    @Test fun aSourceAcquiredDuringTheCommitReadsOnlyTheVerifiedResult() {
        val file = LyricsAudioFixtures.mp3(music, padding = 0)
        val keys = PlaybackFileUsage.keys(null, file)
        val readDone = java.util.concurrent.CountDownLatch(1)
        val seen = java.util.concurrent.atomic.AtomicReference<ByteArray?>()
        var blockedDuringCommit = false
        val reader = Thread {
            playback.acquire(keys).use {
                playback.awaitUnfenced(keys)
                seen.set(file.readBytes())
                readDone.countDown()
            }
        }
        val startPlaybackMidCommit = object : EmbeddedLyricsWriteHooks {
            override fun afterFirstCommitChunk(original: File) {
                reader.start()
                // Deterministic: proceed once the new source is provably blocked on the fence.
                val deadline = System.nanoTime() + java.util.concurrent.TimeUnit.SECONDS.toNanos(10)
                while (!playback.hasWaiters()) {
                    check(System.nanoTime() < deadline) { "The source never waited" }
                    Thread.yield()
                }
                blockedDuringCommit = seen.get() == null && playback.isHeld(keys)
            }
        }

        write(file, PLAIN, writer = writer(startPlaybackMidCommit)) as EmbeddedLyricsWriteResult.Written

        assertTrue(readDone.await(10, java.util.concurrent.TimeUnit.SECONDS))
        reader.join(10_000)
        assertTrue(blockedDuringCommit)
        // The verified result: what the source read is the finished file, which is readable again.
        assertArrayEquals(file.readBytes(), seen.get())
        playback.awaitUnfenced(keys)
        assertEquals(listOf(PLAIN), lyricsOf(file))
    }

    @Test fun abandonedWorkWithoutACommitMarkerIsSweptOnTheNextWrite() {
        val abandoned = File(work, "abandoned").apply { mkdirs(); File(this, "original.mp3").writeText("partial") }
        // Even an unreadable journal marks work as unresolved: it is never swept.
        val unreadable = File(work, "unreadable").apply { mkdirs(); File(this, EmbeddedLyricsWriteJournal.JOURNAL).writeText("damaged") }
        val file = LyricsAudioFixtures.mp3(music)
        write(file, PLAIN) as EmbeddedLyricsWriteResult.Written
        assertFalse(abandoned.exists())
        assertTrue(unreadable.exists())
    }

    @Test fun aReadOnlyFileIsReportedAsPermissionDenied() {
        val file = LyricsAudioFixtures.mp3(music)
        val before = file.readBytes()
        assertTrue(file.setWritable(false))
        assumeFalse("Running with permissions that ignore read-only files", file.canWrite())
        try {
            val result = write(file, PLAIN) as EmbeddedLyricsWriteResult.NotWritten
            assertEquals(EmbeddedLyricsWriteProblem.PERMISSION_DENIED, result.problem)
            assertUntouched(file, before)
            assertTrue(work.list()!!.isEmpty())
        } finally {
            file.setWritable(true)
        }
    }

    private fun flipLastByte(file: File) = RandomAccessFile(file, "rw").use { output ->
        // Inside the MPEG payload, before any ID3v1 tag.
        val position = output.length() - 129
        output.seek(position)
        val value = output.read()
        output.seek(position)
        output.write(value xor 0x01)
    }

    private companion object {
        const val PLAIN = "波の音 wave\nSecond line — «quoted»\n\nAfter a blank line"
        const val SYNCED = "[ti:Synthetic wave]\n[offset:+250]\n[00:01.00]波の音 <00:01.50>wave\n[00:03.50]Second line — «quoted»\n[00:05.00]"
    }
}
