package io.github.rsgarrido.sazanami.data

import io.github.rsgarrido.sazanami.data.AlbumArtworkFixtures.song
import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

/** Unsaved text edits stay applicable after a back cover was embedded from within the editor, and only then. */
class BatchMetadataOwnWritesTest {
    @get:Rule val folder = TemporaryFolder()

    private val resolver = LibraryBatchTargetResolver()

    private fun librarySong(id: Long): Song {
        val file = File(folder.root, "$id.flac").apply { writeBytes(ByteArray(100)) }
        assertTrue(file.setLastModified(1_700_000_000_000L))
        return song(id, "Music/Album").copy(filePath = file.absolutePath).scanned()
    }

    /** As the library knows the file after scanning it. */
    private fun Song.scanned(): Song = File(filePath).let {
        copy(fileSizeBytes = it.length(), dateModifiedEpochSeconds = it.lastModified() / 1_000L)
    }

    private fun editor(songs: List<Song>) = deriveBatchMetadataEditorState(songs) {
        EditableSongTags(title = it.title, artist = it.artist, album = "Album", trackNumber = "1", year = "2001")
    }.set(BatchMetadataField.ALBUM, "Unsaved title").clear(BatchMetadataField.COMMENT)

    private fun embed(song: Song, size: Int = 150, at: Long = 1_700_000_600_500L): OwnAudioFileWrite {
        val file = File(song.filePath)
        val from = AudioFileRevision.of(file)!!
        file.writeBytes(ByteArray(size))
        assertTrue(file.setLastModified(at))
        return OwnAudioFileWrite(song.membershipKey(), from, AudioFileRevision.of(file)!!)
    }

    private fun resolves(state: BatchMetadataEditorState, songs: List<Song>) =
        state.targets.map { resolver.resolve(it.id, songs) is BatchTargetResolution.Resolved }

    @Test fun unsavedEditsStayAndCanStillBeAppliedToTheFilesThatWereWritten() {
        val songs = listOf(librarySong(1), librarySong(2))
        val before = editor(songs)
        val write = embed(songs[0])
        val library = songs.map { it.scanned() }
        assertEquals("Without knowing of it the file would be refused", listOf(false, true), resolves(before, library))

        val after = before.followingOwnWrites(listOf(write))
        assertEquals(listOf(true, true), resolves(after, library))
        assertEquals(before.fields, after.fields)
        assertEquals(before.artwork, after.artwork)
        assertEquals(before.capabilities, after.capabilities)
        assertEquals(before.plan().fieldChanges, after.plan().fieldChanges)
        assertEquals("Nothing else about a track is taken over", before.targets[0].values, after.targets[0].values)
        assertEquals(before.targets[1], after.targets[1])
        assertSame("Told twice, it changes nothing more", after, after.followingOwnWrites(listOf(write)))
    }

    @Test fun aFileChangedByAnythingElseIsStillRefused() {
        val songs = listOf(librarySong(1), librarySong(2))
        val before = editor(songs)
        // Changed by something else before the back cover was reviewed and embedded.
        embed(songs[0], size = 120, at = 1_700_000_100_000L)
        val afterOther = embed(songs[0])
        // Changed by something else after it was embedded.
        val own = embed(songs[1])
        embed(songs[1], size = 170, at = 1_700_000_900_000L)

        val after = before.followingOwnWrites(listOf(afterOther, own))
        assertEquals(before.targets[0], after.targets[0])
        assertEquals(listOf(false, false), resolves(after, songs.map { it.scanned() }))
    }

    @Test fun nothingIsMadeUpForATrackWithoutEvidenceOrOutsideTheEditor() {
        val known = librarySong(1)
        val unknown = known.copy(fileSizeBytes = 0L, dateModifiedEpochSeconds = 0L)
        val state = editor(listOf(unknown))
        val write = embed(known)
        val id = state.followingOwnWrites(listOf(write)).targets.single().id
        assertEquals(0L to 0L, id.fileSizeBytes to id.dateModifiedEpochSeconds)
        assertSame(state, state.followingOwnWrites(emptyList()))
        assertSame(state, state.followingOwnWrites(listOf(OwnAudioFileWrite("another track", write.from, write.to))))
    }
}
