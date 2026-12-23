package io.github.rsgarrido.sazanami.data

import android.content.Context
import io.github.rsgarrido.sazanami.online.artistpictures.ArtistPictureFixtures
import java.io.File
import org.jaudiotagger.tag.FieldKey
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.mockito.Mockito.mock

/**
 * Unsaved text edits stay applicable after a back cover was embedded from within the editor, and only
 * then: real embeddings and batch writes, on generated fixtures in a temporary folder.
 */
class BatchMetadataOwnWritesTest {
    @get:Rule val temporary = TemporaryFolder()

    private lateinit var music: File
    private lateinit var work: File
    private val playback = PlaybackFileUsage()
    private val image = ArtistPictureFixtures.jpeg(1_200, 1_100).let { FrontArtworkImageData(it, "image/jpeg", 1_200, 1_100) }

    @Before fun setUp() {
        music = temporary.newFolder("music")
        work = temporary.newFolder("work")
    }

    private fun repository(hooks: EmbeddedLyricsWriteHooks = EmbeddedLyricsWriteHooks.NONE) = TagEditorRepository(
        EmbeddedLyricsRecovery(work, MetadataFileWriteLocks(), playback = playback)::isPending,
        ArtworkMetadataFileWriter(work, hooks, playback)
    )

    private fun librarySong(id: Long): Song {
        val file = LyricsAudioFixtures.flac(
            music, "$id.flac", comments = listOf("TITLE" to "First title", "ARTIST" to "Some artist", "COMMENT" to "A comment")
        )
        return AlbumArtworkFixtures.song(id, "Music/Album").copy(filePath = file.absolutePath, folderPath = file.parent.orEmpty())
    }

    private val Song.file get() = File(filePath)

    private fun editor(songs: List<Song>) = deriveReviewedBatchMetadataEditorState(songs, repository()::readForEditing)
        .set(BatchMetadataField.ALBUM, "Unsaved title").clear(BatchMetadataField.COMMENT)

    /** Embeds the back cover in the file as it is now, as the editor's card does; null unless it was written. */
    private fun embed(
        song: Song,
        hooks: EmbeddedLyricsWriteHooks = EmbeddedLyricsWriteHooks.NONE,
        artwork: FrontArtworkImageData = image
    ): OwnAudioFileWrite? {
        val files = repository(hooks).frontArtworkFiles()
        val from = (files.inspect(song, AlbumArtworkSide.BACK) as FrontArtworkInspection.Writable).baseline
        var settled: AudioFileBaseline? = null
        val guard = object : EmbeddedLyricsWriteGuard {
            override fun isCurrent() = true
            override fun beginCommit() = true
        }
        val result = files.embed(song, AlbumArtworkSide.BACK, artwork, from, guard) { settled = it }
        return settled.takeIf { result == FrontArtworkEmbedResult.WRITTEN }?.let { OwnAudioFileWrite(song.membershipKey(), from, it) }
    }

    /** Changes the text without the file's size or modification time showing it. */
    private fun changeUnnoticed(file: File, from: String = "Some artist", to: String = "Else artist") {
        val modified = file.lastModified()
        val content = String(file.readBytes(), Charsets.ISO_8859_1)
        assertTrue(from in content)
        file.writeBytes(content.replace(from, to).toByteArray(Charsets.ISO_8859_1))
        assertTrue(file.setLastModified(modified))
    }

    private fun apply(state: BatchMetadataEditorState, songs: List<Song>) = BatchMetadataExecutor(
        resolver = LibraryBatchTargetResolver(),
        capabilityReader = BatchCapabilityReader { MetadataFormatCapabilities.ALL_EDITABLE },
        writer = BatchTargetPatchWriter { target, song, edits, artwork ->
            repository().writeExplicitMetadataPatch(mock(Context::class.java), song, edits, artwork, target.baseline)
        }
    ).execute(state.plan(), songs, null, BatchCancellationSignal()).targetResults.map { it.status }

    private fun value(song: Song, key: FieldKey) = requireNotNull(MetadataTagIO.readTag(song.file)).getFirst(key)
    private fun hasBackCover(song: Song) =
        EmbeddedPictureInventory.list(requireNotNull(MetadataTagIO.readTag(song.file))).any { image.bytes.contentEquals(it.data) }

    @Test fun unsavedEditsStayAndAreThenAppliedBesideTheCover() {
        val songs = listOf(librarySong(1), librarySong(2))
        val before = editor(songs)
        val write = requireNotNull(embed(songs[0]))

        val after = before.followingOwnWrites(listOf(write))
        assertEquals(before.fields, after.fields)
        assertEquals(before.artwork, after.artwork)
        assertEquals(before.plan().fieldChanges, after.plan().fieldChanges)
        assertEquals("Nothing else about a track is taken over", before.targets[0].values, after.targets[0].values)
        assertEquals("The other file was not written", before.targets[1], after.targets[1])
        assertSame("Told twice, it changes nothing more", after, after.followingOwnWrites(listOf(write)))

        assertEquals(listOf(BatchTargetStatus.SUCCESS, BatchTargetStatus.SUCCESS), apply(after, songs))
        songs.forEach {
            assertEquals("Unsaved title", value(it, FieldKey.ALBUM))
            assertEquals("", value(it, FieldKey.COMMENT))
            assertEquals("Some artist", value(it, FieldKey.ARTIST))
        }
        assertEquals(listOf(true, false), songs.map(::hasBackCover))
    }

    @Test fun withoutKnowingOfItTheWrittenFileIsRefused() {
        val songs = listOf(librarySong(1), librarySong(2))
        val state = editor(songs)
        embed(songs[0])
        assertEquals(listOf(BatchTargetStatus.IDENTITY_MISMATCH, BatchTargetStatus.SUCCESS), apply(state, songs))
    }

    @Test fun aChangeRightBeforeTheEmbeddingIsNotAcceptedWithIt() {
        val noticeable = librarySong(1)
        val unnoticed = librarySong(2)
        val songs = listOf(noticeable, unnoticed)
        val before = editor(songs)
        assertTrue(noticeable.file.setLastModified(1_700_000_000_000L))
        changeUnnoticed(unnoticed.file)
        // The embedding reviews the files as they are by then, so it writes both.
        val writes = songs.map { requireNotNull(embed(it)) }

        val after = before.followingOwnWrites(writes)
        assertEquals("They were written from another state than the reviewed one", before.targets, after.targets)
        assertEquals("The text it held is not the text that was reviewed", List(2) { BatchTargetStatus.IDENTITY_MISMATCH }, apply(after, songs))
        assertEquals("Else artist", value(unnoticed, FieldKey.ARTIST))
        songs.forEach { assertEquals("", value(it, FieldKey.ALBUM)) }
    }

    @Test fun anotherPictureRightBeforeTheEmbeddingIsNotAcceptedWithIt() {
        val song = librarySong(1)
        val before = editor(listOf(song))
        changePictureUnnoticed(song.file)
        val write = requireNotNull(embed(song))
        assertSame("Its text alone would not tell", before, before.followingOwnWrites(listOf(write)))
        assertEquals(listOf(BatchTargetStatus.IDENTITY_MISMATCH), apply(before, listOf(song)))
    }

    @Test fun aSecondEmbeddingOfItsOwnIsFollowedAsWell() {
        val song = librarySong(1)
        val once = editor(listOf(song)).followingOwnWrites(listOf(requireNotNull(embed(song))))
        val another = ArtistPictureFixtures.jpeg(1_000, 900).let { FrontArtworkImageData(it, "image/jpeg", 1_000, 900) }
        val twice = once.followingOwnWrites(listOf(requireNotNull(embed(song, artwork = another))))
        assertEquals(EmbeddedLyricsFileDigests.sha256(song.file), twice.targets.single().id.baseline?.contentSha256)
        assertEquals(listOf(BatchTargetStatus.SUCCESS), apply(twice, listOf(song)))
    }

    @Test fun aChangeRightAfterTheEmbeddingIsNotAcceptedWithIt() {
        val songs = listOf(librarySong(1), librarySong(2), librarySong(3))
        val writes = editor(songs).let { before -> before to songs.map { requireNotNull(embed(it)) } }
        // Before the editor learns of the embedding: noticeable, only its text, and only its audio.
        songs[0].file.appendBytes(ByteArray(8))
        changeUnnoticed(songs[1].file)
        val modified = songs[2].file.lastModified()
        songs[2].file.writeBytes(songs[2].file.readBytes().also { it[it.lastIndex] = (it.last() + 1).toByte() })
        assertTrue(songs[2].file.setLastModified(modified))
        val changed = songs.map { it.file.readBytes() }

        val after = writes.first.followingOwnWrites(writes.second)
        assertEquals(List(3) { BatchTargetStatus.IDENTITY_MISMATCH }, apply(after, songs))
        songs.zip(changed).forEach { (song, bytes) -> assertArrayEquals(bytes, song.file.readBytes()) }
    }

    @Test fun aChangeDuringTheEmbeddingLeavesNothingToFollow() {
        val song = librarySong(1)
        val before = editor(listOf(song))
        val changes = object : EmbeddedLyricsWriteHooks {
            override fun beforePreCommitCheck(original: File) = changeUnnoticed(original)
        }
        assertNull(embed(song, changes))
        assertEquals(listOf(BatchTargetStatus.IDENTITY_MISMATCH), apply(before, listOf(song)))
    }

    @Test fun nothingIsMadeUpForATrackWithoutAReviewedFileOrOutsideTheEditor() {
        val song = librarySong(1)
        val unread = deriveBatchMetadataEditorState(listOf(song)) { repository().readTags(it) }
        val reviewed = editor(listOf(song))
        val write = requireNotNull(embed(song))
        assertSame(unread, unread.followingOwnWrites(listOf(write)))
        assertSame(reviewed, reviewed.followingOwnWrites(emptyList()))
        assertSame(reviewed, reviewed.followingOwnWrites(listOf(OwnAudioFileWrite("another track", write.from, write.to))))
    }
}
