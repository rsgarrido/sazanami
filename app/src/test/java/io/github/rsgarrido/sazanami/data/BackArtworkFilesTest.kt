package io.github.rsgarrido.sazanami.data

import io.github.rsgarrido.sazanami.data.EmbeddedArtworkFixtures.BACK
import io.github.rsgarrido.sazanami.data.EmbeddedArtworkFixtures.FRONT
import io.github.rsgarrido.sazanami.data.EmbeddedArtworkFixtures.LEGACY
import io.github.rsgarrido.sazanami.data.EmbeddedArtworkFixtures.LEGACY_SECOND
import io.github.rsgarrido.sazanami.data.EmbeddedArtworkFixtures.MEDIA
import io.github.rsgarrido.sazanami.online.artistpictures.ArtistPictureFixtures
import java.io.File
import java.io.FileNotFoundException
import java.io.IOException
import java.io.RandomAccessFile
import org.jaudiotagger.tag.FieldKey
import org.jaudiotagger.tag.id3.AbstractID3v2Tag
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

/**
 * Embedding an image's exact bytes as the typed back cover of MP3 and FLAC files through
 * [TagEditorRepository.frontArtworkFiles]: only beside a front cover that can be told apart and is
 * kept with every other picture, and with the same journaled commit as a front cover. Generated
 * fixtures in a temporary folder only.
 */
class BackArtworkFilesTest {
    @get:Rule val temporary = TemporaryFolder()

    private lateinit var music: File
    private lateinit var work: File
    private val playback = PlaybackFileUsage()
    private val reader = TypedEmbeddedArtworkReader()

    private val jpeg = ArtistPictureFixtures.jpeg(1_200, 1_100).let { FrontArtworkImageData(it, "image/jpeg", 1_200, 1_100) }
    private val png = ArtistPictureFixtures.png(500, 400).let { FrontArtworkImageData(it, "image/png", 500, 400) }

    @Before fun setUp() {
        music = temporary.newFolder("music")
        work = temporary.newFolder("work")
    }

    private fun files(hooks: EmbeddedLyricsWriteHooks = EmbeddedLyricsWriteHooks.NONE) = TagEditorRepository(
        EmbeddedLyricsRecovery(work, MetadataFileWriteLocks(), playback = playback)::isPending,
        ArtworkMetadataFileWriter(work, hooks, playback)
    ).frontArtworkFiles()

    private fun song(file: File) =
        AlbumArtworkFixtures.song(1, "Music/Album").copy(filePath = file.absolutePath, folderPath = file.parent.orEmpty())

    private fun guard(current: () -> Boolean = { true }, begin: () -> Boolean = { true }) = object : EmbeddedLyricsWriteGuard {
        override fun isCurrent() = current()
        override fun beginCommit() = begin()
    }

    private fun inspect(file: File, side: AlbumArtworkSide = AlbumArtworkSide.BACK) = files().inspect(song(file), side)

    private fun embed(
        file: File,
        hooks: EmbeddedLyricsWriteHooks = EmbeddedLyricsWriteHooks.NONE,
        artwork: FrontArtworkImageData = jpeg,
        guard: EmbeddedLyricsWriteGuard = guard(),
        revision: AudioFileRevision = requireNotNull(AudioFileRevision.of(file)),
        side: AlbumArtworkSide = AlbumArtworkSide.BACK
    ): FrontArtworkEmbedResult = files(hooks).embed(song(file), side, artwork, revision, guard)

    private fun pictures(file: File) = EmbeddedPictureInventory.list(requireNotNull(MetadataTagIO.readTag(file)))

    private fun text(file: File): List<String> {
        val tag = requireNotNull(MetadataTagIO.readTag(file))
        return listOf(FieldKey.TITLE, FieldKey.ARTIST, FieldKey.COMMENT).map { tag.getFirst(it).trimEnd('\u0000') }
    }

    private fun assertUntouched(expected: FrontArtworkEmbedResult, file: File, embed: () -> FrontArtworkEmbedResult) {
        val before = file.readBytes()
        assertEquals(file.name, expected, embed())
        assertArrayEquals(file.name, before, file.readBytes())
        assertTrue("Nothing is left behind", work.list()!!.isEmpty())
    }

    private class Picture(val type: Int, val data: ByteArray, val description: String = "", val mimeType: String = "image/png")

    private val front = Picture(3, FRONT, "Cover")
    private val back = Picture(4, BACK, "Old back")
    private val disc = Picture(6, MEDIA, "Disc")

    private fun mp3(vararg pictures: Picture, version: Int = 4, name: String = "v$version.mp3") = LyricsAudioFixtures.mp3(
        music, name, version = version,
        frames = LyricsAudioFixtures.defaultId3Frames(version).dropLast(1) +
            pictures.map { LyricsAudioFixtures.id3Apic(version, it.data, it.type, it.description, it.mimeType) }
    )

    private fun flac(vararg pictures: Picture) = LyricsAudioFixtures.flac(
        music, pictures = pictures.map { LyricsAudioFixtures.flacPicture(it.data, it.type, it.description, it.mimeType) }
    )

    /** The same pictures in ID3v2.3, ID3v2.4 and FLAC. */
    private fun everywhere(vararg pictures: Picture): List<File> =
        listOf(mp3(*pictures, version = 3), mp3(*pictures, version = 4), flac(*pictures))

    private fun kind(file: File) = requireNotNull(AudioContainerKind.forExtension(file.extension))

    /** Embeds [artwork] in [file] and checks that all but its typed back covers is as before. */
    private fun assertBackEmbedded(file: File, artwork: FrontArtworkImageData, types: List<Int>) {
        val name = "${file.name} ${artwork.mimeType}"
        val original = file.copyTo(File(temporary.newFolder(), file.name))

        assertEquals(name, FrontArtworkEmbedResult.WRITTEN, embed(file, artwork = artwork))

        val after = pictures(file)
        assertEquals(name, types, after.map { it.pictureType })
        val written = after.single { it.pictureType == EmbeddedPictureTypes.BACK_COVER }
        assertArrayEquals("$name: the downloaded bytes, unconverted", artwork.bytes, written.data)
        assertEquals(name, artwork.mimeType, written.mimeType)
        assertEquals(
            "$name: every other picture, in order",
            pictures(original).filter { it.pictureType != EmbeddedPictureTypes.BACK_COVER }.map { it.signature },
            (after - written).map { it.signature }
        )
        assertEquals("$name: text", text(original), text(file))
        assertTrue("$name: audio and structures", AudioContainerLayout.contentPreserved(original, file, kind(file)))
        assertTrue(work.list()!!.isEmpty())
    }

    // --- Adding and replacing ------------------------------------------------------------------------

    @Test fun aBackCoverIsAddedRightAfterTheFrontAndEverythingElseIsKept() {
        listOf(jpeg, png).forEach { artwork ->
            everywhere(front, disc).forEach { file ->
                val reviewed = inspect(file) as FrontArtworkInspection.Writable
                assertTrue(reviewed.hasFrontCover)
                assertFalse("Another picture is never taken for a back cover", reviewed.hasBackCover)
                assertBackEmbedded(file, artwork, types = listOf(3, 4, 6))
            }
        }
    }

    @Test fun onlyTypedBackCoversAreReplaced() {
        // Wherever they are, and however many: the new one follows the front cover.
        val second = Picture(4, LEGACY, "Another back")
        listOf(arrayOf(front, back, disc), arrayOf(back, front, disc), arrayOf(front, disc, back, second)).forEach { layout ->
            everywhere(*layout).forEach { file ->
                assertTrue((inspect(file) as FrontArtworkInspection.Writable).hasBackCover)
                assertBackEmbedded(file, jpeg, types = listOf(3, 4, 6))
            }
        }
    }

    @Test fun picturesBeforeTheFrontCoverStayBeforeIt() {
        everywhere(disc, front, Picture(5, LEGACY, "Leaflet")).forEach { assertBackEmbedded(it, jpeg, types = listOf(6, 3, 4, 5)) }
    }

    @Test fun aSingleUntypedFrontCoverStaysTheFront() {
        everywhere(Picture(0, LEGACY)).forEach { file ->
            assertBackEmbedded(file, jpeg, types = listOf(0, 4))
            val shown = requireNotNull(reader.read(file))
            assertArrayEquals(LEGACY, shown.front?.bytes)
            assertArrayEquals(jpeg.bytes, shown.back?.bytes)
        }
    }

    @Test fun eachSideIsEmbeddedWithoutTouchingTheOther() {
        everywhere(front, disc).forEach { file ->
            assertEquals(FrontArtworkEmbedResult.WRITTEN, embed(file, artwork = png))
            assertEquals(FrontArtworkEmbedResult.WRITTEN, embed(file, artwork = jpeg, side = AlbumArtworkSide.FRONT))
            assertEquals(listOf(3, 4, 6), pictures(file).map { it.pictureType })
            val shown = requireNotNull(reader.read(file))
            assertArrayEquals(jpeg.bytes, shown.front?.bytes)
            assertArrayEquals(png.bytes, shown.back?.bytes)
            // The same image may be both.
            assertEquals(FrontArtworkEmbedResult.WRITTEN, embed(file, artwork = jpeg))
            assertEquals(listOf(3, 4, 6), pictures(file).map { it.pictureType })
        }
    }

    @Test fun aBackCoverTheFileAlreadyHoldsIsNotWrittenAgain() {
        everywhere(front, disc).forEach { file ->
            assertEquals(FrontArtworkEmbedResult.WRITTEN, embed(file))
            val modified = file.lastModified()
            assertUntouched(FrontArtworkEmbedResult.UNCHANGED, file) { embed(file) }
            assertEquals(modified, file.lastModified())
        }
        // The image being the front cover does not make it the back cover.
        val asFront = mp3(Picture(3, jpeg.bytes, mimeType = "image/jpeg"), name = "as-front.mp3")
        assertBackEmbedded(asFront, jpeg, types = listOf(3, 4))
    }

    @Test fun lyricsWrittenAfterwardsKeepBothCovers() {
        everywhere(front, disc).forEach { file ->
            assertEquals(FrontArtworkEmbedResult.WRITTEN, embed(file))
            val before = pictures(file).map { it.signature }
            val lyrics = EmbeddedLyricsFileWriter(work, MetadataFileWriteLocks(), playback = playback)
            val revision = (lyrics.inspect(file, synchronized = false) as EmbeddedLyricsInspection.Writable).revision
            val written = lyrics.write(file, "Synthetic words", false, revision, guard())
            assertTrue("${file.name}: $written", written is EmbeddedLyricsWriteResult.Written)
            assertEquals(before, pictures(file).map { it.signature })

            // And a back cover written after lyrics keeps them.
            assertEquals(FrontArtworkEmbedResult.WRITTEN, embed(file, artwork = png))
            assertEquals("Synthetic words", MetadataTagIO.readTag(file)!!.getFirst(FieldKey.LYRICS))
        }
    }

    // --- Refused before the file is modified ----------------------------------------------------------

    @Test fun otherFormatsTakeNoBackCoverWhileTheirFrontStaysSupported() {
        listOf(
            LyricsAudioFixtures.m4a(music, covers = listOf(FRONT)), ArtworkContainerFixtures.wav(music),
            ArtworkContainerFixtures.aiff(music), ArtworkContainerFixtures.oggVorbis(music)
        ).forEach { file ->
            assertEquals(file.name, FrontArtworkInspection.UnsupportedFormat, inspect(file))
            assertUntouched(FrontArtworkEmbedResult.UNSUPPORTED_FORMAT, file) { embed(file) }
            assertTrue(file.name, inspect(file, AlbumArtworkSide.FRONT) is FrontArtworkInspection.Writable)
            assertEquals(file.name, FrontArtworkEmbedResult.WRITTEN, embed(file, side = AlbumArtworkSide.FRONT))
        }
        val opus = File(music, "synthetic.opus").apply { writeBytes(ByteArray(64)) }
        assertUntouched(FrontArtworkEmbedResult.UNSUPPORTED_FORMAT, opus) { embed(opus) }
    }

    @Test fun withoutAUsableFrontCoverNothingIsWritten() {
        val linkedFront = Picture(3, "https://example.invalid/front".toByteArray(), "Cover", mimeType = "-->")
        val layouts = listOf(emptyArray<Picture>(), arrayOf(back), arrayOf(disc), arrayOf(disc, back), arrayOf(linkedFront))
        val files = layouts.flatMap { layout -> listOf({ mp3(*layout, version = 3) }, { mp3(*layout) }, { flac(*layout) }) } +
            listOf({ LyricsAudioFixtures.mp3(music, "id3v1.mp3", id3v2 = false) })
        files.forEach { create ->
            val file = create()
            assertEquals(file.name, FrontArtworkInspection.NoFrontCover, inspect(file))
            assertUntouched(FrontArtworkEmbedResult.NO_FRONT_COVER, file) { embed(file) }
        }
    }

    @Test fun ambiguousLayoutsAreLeftAsTheyAre() {
        val layouts = listOf(
            arrayOf(front, Picture(3, LEGACY, "Second cover")),
            arrayOf(Picture(0, LEGACY), Picture(0, LEGACY_SECOND, "Second")),
            // Without a typed front cover the disc is shown as the front, not the untyped picture.
            arrayOf(disc, Picture(0, LEGACY))
        )
        val files = layouts.flatMap { layout -> listOf({ mp3(*layout, version = 3) }, { mp3(*layout) }, { flac(*layout) }) }
        files.forEach { create ->
            val file = create()
            assertEquals(file.name, FrontArtworkInspection.AmbiguousFrontCover, inspect(file))
            assertUntouched(FrontArtworkEmbedResult.AMBIGUOUS_FRONT_COVER, file) { embed(file) }
        }
    }

    @Test fun aPictureTheTagReaderSkipsIsNeverLost() {
        // An undefined picture type, which the FLAC reader ignores and a rewrite would drop.
        val flac = flac(front, Picture(99, MEDIA, "Undefined"))
        assertEquals(1, pictures(flac).size)
        // An invalid frame, at which the ID3 reader stops: a picture follows it.
        val invalid = "@@@@".toByteArray() + byteArrayOf(0, 0, 0, 4, 0, 0, 1, 2, 3, 4)
        val mp3 = LyricsAudioFixtures.mp3(
            music, frames = LyricsAudioFixtures.defaultId3Frames(4) + listOf(invalid, LyricsAudioFixtures.id3Apic(4, MEDIA, 6, "Disc"))
        )
        assertEquals(1, pictures(mp3).size)
        listOf(flac, mp3).forEach { file ->
            assertEquals(file.name, FrontArtworkInspection.AmbiguousFrontCover, inspect(file))
            assertUntouched(FrontArtworkEmbedResult.AMBIGUOUS_FRONT_COVER, file) { embed(file) }
        }
    }

    @Test fun onlyTheReviewedFileIsWritten() {
        val file = mp3(front)
        val reviewed = (inspect(file) as FrontArtworkInspection.Writable).revision
        file.appendBytes(byteArrayOf(0))
        assertUntouched(FrontArtworkEmbedResult.FILE_CHANGED, file) { embed(file, revision = reviewed) }
        assertTrue(file.delete())
        assertEquals(FrontArtworkEmbedResult.MISSING, embed(file, revision = reviewed))
        assertEquals(FrontArtworkInspection.Missing, inspect(file))
    }

    @Test fun aFileInUseByPlaybackIsNotWritten() {
        everywhere(front).forEach { file ->
            playback.acquire(PlaybackFileUsage.keys(null, file)).use {
                assertUntouched(FrontArtworkEmbedResult.PLAYBACK_CONFLICT, file) { embed(file) }
            }
            assertEquals("Once it is released it can be", FrontArtworkEmbedResult.WRITTEN, embed(file))
        }
    }

    @Test fun deniedAccessLeavesTheFileUnchangedAndUsable() {
        everywhere(front).forEach { file ->
            val denied = object : EmbeddedLyricsWriteHooks {
                override fun beforeOpen(original: File) = throw FileNotFoundException("open failed: EACCES (Permission denied)")
            }
            assertUntouched(FrontArtworkEmbedResult.PERMISSION_DENIED, file) { embed(file, denied) }
            assertEquals(FrontArtworkEmbedResult.WRITTEN, embed(file))
        }
    }

    @Test fun aStagedCopyWithOtherPicturesThanExpectedIsNotCommitted() {
        val file = mp3(front, disc)
        val dropsAPicture = object : EmbeddedLyricsWriteHooks {
            override fun afterStagedWrite(staged: File) {
                val target = MetadataTagIO.openForWrite(staged)
                val tag = target.tag as AbstractID3v2Tag
                tag.setFrame("APIC", EmbeddedPictureInventory.id3PictureFrames(tag).dropLast(1))
                target.write()
            }
        }
        assertUntouched(FrontArtworkEmbedResult.NOT_VERIFIED, file) { embed(file, dropsAPicture) }

        val makesItTheFront = object : EmbeddedLyricsWriteHooks {
            override fun afterStagedWrite(staged: File) {
                val target = MetadataTagIO.openForWrite(staged)
                EmbeddedFrontArtworkEditor.apply(target.tag, FrontArtworkChange.Replace(jpeg))
                target.write()
            }
        }
        assertUntouched(FrontArtworkEmbedResult.NOT_VERIFIED, file) { embed(file, makesItTheFront) }
    }

    // --- Cancellation, failure and recovery -------------------------------------------------------------

    @Test fun aWriteIsCancelledOnlyBeforeItsCommitBoundary() {
        val file = mp3(front)
        assertUntouched(FrontArtworkEmbedResult.CANCELLED, file) { embed(file, guard = guard(current = { false })) }
        assertUntouched(FrontArtworkEmbedResult.CANCELLED, file) { embed(file, guard = guard(begin = { false })) }

        var cancelled = false
        val cancelsWhileWriting = object : EmbeddedLyricsWriteHooks {
            override fun afterFirstCommitChunk(original: File) { cancelled = true }
        }
        assertEquals(FrontArtworkEmbedResult.WRITTEN, embed(file, cancelsWhileWriting, guard = guard(current = { !cancelled })))
        assertTrue(cancelled)
        assertArrayEquals(jpeg.bytes, pictures(file)[1].data)
    }

    @Test fun aWriteThatFailsItsVerificationIsRestored() {
        everywhere(front, back).forEach { file ->
            val damages = object : EmbeddedLyricsWriteHooks {
                override fun afterCommit(original: File) = RandomAccessFile(original, "rw").use { output ->
                    output.seek(output.length() - 1)
                    val value = output.read()
                    output.seek(output.length() - 1)
                    output.write(value xor 0xff)
                }
            }
            assertUntouched(FrontArtworkEmbedResult.RESTORED, file) { embed(file, damages) }
        }
    }

    @Test fun anUnresolvedWriteIsKeptForRecoveryAndBlocksBothSides() {
        val file = mp3(front, back)
        val original = file.readBytes()
        val failing = object : EmbeddedLyricsWriteHooks {
            override fun afterCommit(original: File) = throw IOException("Synthetic verification failure")
            override fun beforeRestore(original: File) = throw IOException("Synthetic restore failure")
        }
        assertEquals(FrontArtworkEmbedResult.RECOVERY_REQUIRED, embed(file, failing))
        assertEquals(JournaledWriteOperation.ARTWORK, EmbeddedLyricsWriteJournal.read(work.listFiles()!!.single())?.operation)
        AlbumArtworkSide.entries.forEach { side ->
            assertEquals(FrontArtworkInspection.RecoveryPending, inspect(file, side))
            assertEquals(FrontArtworkEmbedResult.RECOVERY_PENDING, embed(file, side = side))
        }

        val recovery = EmbeddedLyricsRecovery(work, MetadataFileWriteLocks(), playback = playback)
        assertEquals(EmbeddedLyricsRecoveryResult.Restored, recovery.restore(recovery.pending().single().id, verifiedTarget = file))
        assertArrayEquals(original, file.readBytes())
        assertEquals(FrontArtworkEmbedResult.WRITTEN, embed(file))
    }

    // --- The rule alone ------------------------------------------------------------------------------------

    private fun entry(type: Int?, data: ByteArray = FRONT, readable: Boolean = true) =
        EmbeddedPictureEntry(pictureType = type, mimeType = "image/png", description = "", data = data, readable = readable)

    private fun plan(vararg pictures: EmbeddedPictureEntry, container: EmbeddedPictureContainer = EmbeddedPictureContainer.FLAC) =
        planBackArtwork(container, pictures.toList())

    @Test fun aBackCoverIsPlacedOnlyBesideOneUsableFront() {
        assertEquals(BackArtworkPlan.Place(front = 1, replaced = setOf(0, 3)), plan(entry(4), entry(3), entry(6), entry(4)))
        assertEquals(BackArtworkPlan.Place(front = 0, replaced = emptySet()), plan(entry(null), entry(6)))

        fun refused(plan: BackArtworkPlan) = (plan as BackArtworkPlan.Refuse).reason
        assertEquals(FrontArtworkRefusal.NO_FRONT_COVER, refused(plan()))
        assertEquals(FrontArtworkRefusal.NO_FRONT_COVER, refused(plan(entry(3, ByteArray(0)))))
        assertEquals(FrontArtworkRefusal.NO_FRONT_COVER, refused(plan(entry(3, ByteArray(MAX_EMBEDDED_PICTURE_BYTES + 1)))))
        assertEquals(FrontArtworkRefusal.UNREADABLE_PICTURE, refused(plan(entry(3), entry(null, readable = false))))
        listOf(EmbeddedPictureContainer.MP4, EmbeddedPictureContainer.VORBIS, EmbeddedPictureContainer.OTHER).forEach { other ->
            assertEquals(FrontArtworkRefusal.SELECTIVE_EDIT_UNSUPPORTED, refused(plan(entry(3), container = other)))
        }
    }
}
