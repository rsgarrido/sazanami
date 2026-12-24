package io.github.rsgarrido.sazanami.data

import android.content.Context
import android.net.Uri
import java.io.File
import org.jaudiotagger.tag.FieldKey

/*
 * Writes for tests that are not about the reviewed file: they review the file as it is right before
 * writing it. What a file that changed since its review does is covered by StaleMetadataEditTest.
 */

internal fun currentBaseline(file: File) =
    AudioFileBaseline(AudioFileRevision(file.length(), file.lastModified()))

/** Puts another picture in the place of [LyricsAudioFixtures.ARTWORK]; neither the file's size nor its time shows it. */
internal fun changePictureUnnoticed(file: File) {
    val modified = file.lastModified()
    val picture = LyricsAudioFixtures.ARTWORK
    val other = picture.copyOf().also { it[it.lastIndex] = (it.last() + 1).toByte() }
    val content = String(file.readBytes(), Charsets.ISO_8859_1)
    check(String(picture, Charsets.ISO_8859_1) in content)
    file.writeBytes(
        content.replace(String(picture, Charsets.ISO_8859_1), String(other, Charsets.ISO_8859_1)).toByteArray(Charsets.ISO_8859_1)
    )
    check(file.setLastModified(modified))
}

internal fun TagEditorRepository.writeTagsAndArtwork(
    context: Context,
    song: Song,
    editedTags: EditableSongTags,
    artworkUri: Uri?
): TagEditorResult = writeTagsAndArtwork(context, song, editedTags, artworkUri, readForEditing(song))

internal fun TagEditorRepository.writeExplicitMetadataPatch(
    context: Context,
    song: Song,
    edits: Map<FieldKey, MetadataTextEdit>,
    artworkEdit: BatchArtworkExecutionEdit
): ExplicitMetadataPatchResult =
    writeExplicitMetadataPatch(context, song, edits, artworkEdit, readForEditing(song).baseline)

internal fun ArtworkMetadataFileWriter.write(
    file: File,
    identity: EmbeddedLyricsTargetIdentity,
    textEdits: Map<FieldKey, MetadataTextEdit>,
    change: FrontArtworkChange,
    textEditsMatch: (File) -> Boolean
): ArtworkWriteResult = write(file, identity, textEdits, change, currentBaseline(file), textEditsMatch = textEditsMatch)

internal fun ArtworkMetadataFileWriter.writeText(
    file: File,
    identity: EmbeddedLyricsTargetIdentity,
    textEdits: Map<FieldKey, MetadataTextEdit>,
    guard: EmbeddedLyricsWriteGuard = AlwaysCurrent,
    textEditsMatch: (File) -> Boolean
): ArtworkWriteResult = writeText(file, identity, textEdits, currentBaseline(file), guard, textEditsMatch = textEditsMatch)

internal fun ArtworkMetadataFileWriter.writeReviewed(
    file: File,
    identity: EmbeddedLyricsTargetIdentity,
    change: FrontArtworkChange,
    reviewed: AudioFileRevision,
    guard: EmbeddedLyricsWriteGuard
): ArtworkWriteResult = writeReviewed(file, identity, change, AudioFileBaseline(reviewed), guard)

internal fun ArtworkMetadataFileWriter.writeReviewedBack(
    file: File,
    identity: EmbeddedLyricsTargetIdentity,
    artwork: FrontArtworkImageData,
    reviewed: AudioFileRevision,
    guard: EmbeddedLyricsWriteGuard
): ArtworkWriteResult = writeReviewedBack(file, identity, artwork, AudioFileBaseline(reviewed), guard)

internal fun FrontArtworkFiles.embed(
    song: Song,
    side: AlbumArtworkSide,
    artwork: FrontArtworkImageData,
    reviewed: AudioFileRevision,
    guard: EmbeddedLyricsWriteGuard
): FrontArtworkEmbedResult = embed(song, side, artwork, AudioFileBaseline(reviewed), guard)

private object AlwaysCurrent : EmbeddedLyricsWriteGuard {
    override fun isCurrent() = true
    override fun beginCommit() = true
}
