package io.github.rsgarrido.sazanami.data

import java.io.File
import java.io.RandomAccessFile
import java.nio.file.Files
import java.nio.file.StandardCopyOption

/** The ID3v2 tag at the start of an MP3 file and the ID3v1 tag at its end, each null where there is none. */
internal class StoredMp3Tags(val version2: Id3StoredTag?, val version1: StoredId3v1Tag?)

/**
 * Writes an edited ID3v2 tag ([Id3TagEdit]) into a private copy of an MP3 or AIFF file; WAV files,
 * which have an INFO list as well, are written by [WavMetadataWriter]. Everything outside the
 * tag is copied as it is, the ID3v1 tag at the end of an MP3 file included.
 */
internal object Id3FileWriter {
    /**
     * Fails as [writeMp3] would for the tags [file] has, whatever the edit: with
     * [AudioContainerMismatchException] if they cannot be kept exactly.
     */
    fun requireMp3Editable(file: File) {
        RandomAccessFile(file, "r").use { input ->
            if (mp3Tag(input) == null) version1Tag(input)?.frames(version = 3, edited = emptySet())
        }
    }

    /**
     * A file without an ID3v2 tag is given one that repeats its ID3v1 tag ([StoredId3v1Tag]). The
     * audio stays in place when the edited tag fits where the old one was.
     */
    fun writeMp3(staged: File, edit: Id3TagEdit) {
        val rebuilt = File(staged.path + ".rebuilt")
        RandomAccessFile(staged, "rw").use { file ->
            val current = mp3Tag(file)
            val edited = edit.applyTo(current, if (current == null) version1Tag(file) else null) ?: return
            val size = current?.storedBytes ?: 0
            val bytes = edited.toBytes(size)
            if (bytes.size == size) {
                file.seek(0)
                file.write(bytes)
                return
            }
            RandomAccessFile(rebuilt, "rw").use { output ->
                output.setLength(0)
                output.write(bytes)
                IffFileRebuilder.copy(file, size.toLong(), file.length() - size, output)
            }
        }
        Files.move(rebuilt.toPath(), staged.toPath(), StandardCopyOption.REPLACE_EXISTING)
    }

    /** The tag stays in its chunk, under the identifier it has; a file without one is given an `ID3 ` chunk at its end. */
    fun writeAiff(staged: File, edit: Id3TagEdit, maximumSize: Long = IffForm.AIFF.maximumSize) =
        IffFileRebuilder.rebuild(staged, IffForm.AIFF, maximumSize) { chunks ->
            val chunk = chunks.id3()
            val body = editedChunk(chunks, chunk, edit)
            when {
                body == null -> null
                chunk != null -> IffChanges(mapOf(chunk to body), emptyList())
                else -> IffChanges(emptyMap(), listOf("ID3 " to body))
            }
        }

    /** The body of the ID3 [chunk] (null for none) after [edit]; null when there is no tag and nothing to store in one. */
    fun editedChunk(chunks: IffChunks, chunk: IffChunk?, edit: Id3TagEdit): ByteArray? {
        val current = chunk?.takeIf { it.size > 0 }?.let { Id3StoredTag.parse(chunks.body(it)) }
        return edit.applyTo(current)?.toBytes((chunk?.size ?: 0L).toInt())
    }

    /** The tags an edit of the MP3 [file] starts from. An ID3v2 tag of more than [maximumBytes] is not read. */
    fun storedMp3Tags(file: File, maximumBytes: Long): StoredMp3Tags = RandomAccessFile(file, "r").use { input ->
        StoredMp3Tags(mp3Tag(input, maximumBytes), version1Tag(input))
    }

    private fun mp3Tag(input: RandomAccessFile, maximumBytes: Long = Long.MAX_VALUE): Id3StoredTag? {
        val header = ByteArray(Id3StoredTag.HEADER_BYTES)
        if (input.length() < header.size) return null
        input.seek(0)
        input.readFully(header)
        if (String(header, 0, 3, Charsets.ISO_8859_1) != "ID3") return null
        val size = (6 until 10).fold(0L) { total, index -> (total shl 7) or (header[index].toLong() and 0x7f) }
        if (size > input.length() - header.size) throw AudioContainerMismatchException("Truncated ID3v2 tag")
        if (size > maximumBytes) throw AudioContainerMismatchException("ID3v2 tag too large to review")
        val content = ByteArray(size.toInt())
        input.readFully(content)
        return Id3StoredTag.parse(header + content)
    }

    private fun version1Tag(input: RandomAccessFile): StoredId3v1Tag? {
        val tail = ByteArray(minOf(input.length(), StoredId3v1Tag.LOOKED_AT.toLong()).toInt())
        input.seek(input.length() - tail.size)
        input.readFully(tail)
        return StoredId3v1Tag.parse(tail)
    }
}
