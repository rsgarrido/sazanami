package io.github.rsgarrido.sazanami.data

import java.io.ByteArrayOutputStream
import java.io.File
import java.io.RandomAccessFile
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.CharBuffer
import java.nio.charset.CharacterCodingException
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import org.jaudiotagger.audio.wav.chunk.WavInfoIdentifier
import org.jaudiotagger.tag.FieldKey
import org.jaudiotagger.tag.id3.AbstractID3v2Tag

/**
 * Writes metadata into a private copy of a WAV file by rebuilding it from its own chunks. The tag
 * library's WAV writer is not used: it deletes every `LIST` chunk (cue labels included), moves the
 * metadata to the end, decodes all INFO text as UTF-8 and keeps one item per field.
 *
 * Every chunk is copied as it is, pad byte included and in its place, except:
 *
 * - the INFO list, of which only the items of edited fields change. The first item of an edited
 *   field is replaced and its duplicates are removed (all of them when it is cleared); every other
 *   item keeps its bytes and its place. A field without an item is added after the others;
 * - the ID3 chunk, which holds the edited tag as the tag library serializes it. It keeps its size
 *   when the tag's padding has room.
 *
 * Either is added at the end of a file that lacks it, if there is something to store in it, and
 * neither is ever removed. INFO text is written as NUL-terminated UTF-8, which is how it is read.
 *
 * The chunks are parsed here on their own and not through [AudioContainerLayout], so that
 * verifying the result with it is independent of how the result was made.
 */
internal object WavMetadataWriter {
    private const val RIFF_HEADER_BYTES = 12L
    private const val CHUNK_HEADER_BYTES = 8
    private const val MAX_RIFF_SIZE = 0xffffffffL
    private const val INFO = "INFO"

    /** As the RIFF specification separates several names in one INFO text, and the editor its values. */
    private const val VALUE_SEPARATOR = "; "

    /** A chunk at [start]; [end] is after its pad byte, if it has one. */
    private class Chunk(val id: String, val start: Long, val size: Long, val end: Long) {
        val body: Long get() = start + CHUNK_HEADER_BYTES
    }

    /**
     * What the INFO list holds for a field with these [values]. It has one text per field, so
     * several values share it, separated; the ID3 tag, which is read first, holds each on its own.
     */
    fun infoValues(values: List<String>): List<String> =
        if (values.size <= 1) values else listOf(values.joinToString(VALUE_SEPARATOR))

    /**
     * Whether every value can be stored exactly: a NUL would end it early, unpaired surrogates
     * have no encoding, and one of several INFO values that holds the separator would read as two.
     */
    fun canStore(edits: Map<FieldKey, MetadataTextEdit>): Boolean = edits.all { (key, edit) ->
        edit.values.all { value -> '\u0000' !in value && encodedOrNull(value) != null } &&
            (edit.values.size <= 1 || infoCode(key) == null || edit.values.none { ';' in it })
    }

    /**
     * Rewrites [staged] with [id3], the already edited tag, and with [textEdits] applied to its
     * INFO list. The audio is streamed; only the metadata is held in memory.
     */
    fun write(staged: File, id3: AbstractID3v2Tag, textEdits: Map<FieldKey, MetadataTextEdit>) {
        val rebuilt = File(staged.path + ".rebuilt")
        RandomAccessFile(staged, "r").use { input ->
            val chunks = chunks(input)
            val infoChunk = single(chunks) { it.id == "LIST" && it.size >= 4 && input.text(it.body, 4) == INFO }
            val id3Chunk = single(chunks) { it.id == "id3 " || it.id == "ID3 " }
            val info = editedInfo(infoChunk?.let { input.bytes(it.body, it.size) }, textEdits)
            val tag = if (id3Chunk == null && id3.isEmpty()) null else serialized(id3, id3Chunk?.size ?: 0)
            RandomAccessFile(rebuilt, "rw").use { output ->
                output.setLength(0)
                copy(input, 0, RIFF_HEADER_BYTES, output)
                chunks.forEach { chunk ->
                    val replacement = when {
                        chunk === infoChunk -> info
                        chunk === id3Chunk -> tag
                        else -> null
                    }
                    if (replacement != null) {
                        writeChunk(output, chunk.id, replacement)
                    } else {
                        align(output)
                        copy(input, chunk.start, chunk.end - chunk.start, output)
                    }
                }
                if (infoChunk == null && info != null) writeChunk(output, "LIST", info)
                if (id3Chunk == null && tag != null) writeChunk(output, "id3 ", tag)
                val size = output.length() - CHUNK_HEADER_BYTES
                if (size > MAX_RIFF_SIZE) throw AudioContainerMismatchException("Too large for a RIFF file")
                output.seek(4)
                output.write(littleEndian(size))
            }
        }
        Files.move(rebuilt.toPath(), staged.toPath(), StandardCopyOption.REPLACE_EXISTING)
    }

    private fun chunks(input: RandomAccessFile): List<Chunk> {
        val length = input.length()
        if (length < RIFF_HEADER_BYTES || input.text(0, 4) != "RIFF" || input.text(8, 4) != "WAVE") {
            throw AudioContainerMismatchException("Not a RIFF WAVE file")
        }
        val chunks = mutableListOf<Chunk>()
        var position = RIFF_HEADER_BYTES
        while (position < length) {
            if (length - position < CHUNK_HEADER_BYTES) throw AudioContainerMismatchException("Truncated chunk")
            val size = ByteBuffer.wrap(input.bytes(position + 4, 4)).order(ByteOrder.LITTLE_ENDIAN).getInt().toLong() and MAX_RIFF_SIZE
            val bodyEnd = position + CHUNK_HEADER_BYTES + size
            if (bodyEnd > length) throw AudioContainerMismatchException("Chunk extends past the file")
            // The last chunk may lack its pad byte.
            val end = minOf(bodyEnd + (size and 1), length)
            chunks += Chunk(input.text(position, 4), position, size, end)
            position = end
        }
        return chunks
    }

    private fun single(chunks: List<Chunk>, matches: (Chunk) -> Boolean): Chunk? {
        val found = chunks.filter(matches)
        if (found.size > 1) throw AudioContainerMismatchException("Several WAV ${found.first().id} chunks")
        return found.firstOrNull()
    }

    /** The INFO list [body] (null for none) with [edits] applied; null when there is no list to write or change. */
    private fun editedInfo(body: ByteArray?, edits: Map<FieldKey, MetadataTextEdit>): ByteArray? {
        // Per identifier the new item, or null to clear the field.
        val replacements = LinkedHashMap<String, ByteArray?>()
        edits.forEach { (key, edit) ->
            infoCode(key)?.let { code -> replacements[code] = if (edit.isClear) null else infoItem(code, infoValues(edit.values).single()) }
        }
        if (replacements.isEmpty()) return null
        val out = ByteArrayOutputStream()
        fun append(bytes: ByteArray, from: Int = 0, to: Int = bytes.size) {
            // The last item of the original may lack its pad byte.
            if (out.size() % 2 == 1) out.write(0)
            out.write(bytes, from, to - from)
        }
        append(INFO.toByteArray(Charsets.ISO_8859_1))
        val written = HashSet<String>()
        var position = 4
        val list = body ?: ByteArray(0)
        while (position < list.size && !isPadding(list, position)) {
            if (list.size - position < CHUNK_HEADER_BYTES) throw AudioContainerMismatchException("Data after the WAV INFO items")
            val code = String(list, position, 4, Charsets.ISO_8859_1)
            val size = ByteBuffer.wrap(list, position + 4, 4).order(ByteOrder.LITTLE_ENDIAN).getInt()
            val content = position + CHUNK_HEADER_BYTES
            if (size < 0 || size > list.size - content) throw AudioContainerMismatchException("Truncated WAV INFO item")
            val end = minOf(content + size + size % 2, list.size)
            if (code !in replacements) {
                append(list, position, end)
            } else if (written.add(code)) {
                replacements[code]?.let { append(it) }
            }
            position = end
        }
        replacements.forEach { (code, item) -> if (item != null && written.add(code)) append(item) }
        // Zeros after the items stay after them: readers stop there.
        if (position < list.size) append(list, position, list.size)
        return if (body == null && out.size() == 4) null else out.toByteArray()
    }

    private fun isPadding(list: ByteArray, from: Int): Boolean = (from until list.size).all { list[it] == 0.toByte() }

    private fun infoItem(code: String, text: String): ByteArray {
        val encoded = encodedOrNull(text) ?: throw AudioContainerMismatchException("Text without an encoding")
        // A longer copy ends in zeros: the terminator, and the pad byte of an odd size.
        val size = encoded.size + 1
        return code.toByteArray(Charsets.ISO_8859_1) + littleEndian(size.toLong()) + encoded.copyOf(size + size % 2)
    }

    /** [text] in UTF-8; null where encoding it would silently replace something. */
    private fun encodedOrNull(text: String): ByteArray? = try {
        val encoded = Charsets.UTF_8.newEncoder().encode(CharBuffer.wrap(text))
        ByteArray(encoded.remaining()).also { encoded.get(it) }
    } catch (_: CharacterCodingException) {
        null
    }

    private fun infoCode(key: FieldKey): String? =
        if (key in wavInfoFieldKeys) WavInfoIdentifier.getByFieldKey(key)?.code else null

    /** [tag] with padding up to [currentSize], the size of the chunk it replaces, if it fits. */
    private fun serialized(tag: AbstractID3v2Tag, currentSize: Long): ByteArray {
        if (currentSize > Int.MAX_VALUE) throw AudioContainerMismatchException("WAV ID3 chunk too large")
        return ByteArrayOutputStream().also { tag.write(it, currentSize.toInt()) }.toByteArray()
    }

    private fun writeChunk(output: RandomAccessFile, id: String, body: ByteArray) {
        align(output)
        output.write(id.toByteArray(Charsets.ISO_8859_1) + littleEndian(body.size.toLong()))
        output.write(body)
        align(output)
    }

    /** Chunks start at even positions. */
    private fun align(output: RandomAccessFile) {
        if (output.filePointer % 2 == 1L) output.write(0)
    }

    private fun copy(input: RandomAccessFile, from: Long, count: Long, output: RandomAccessFile) {
        val buffer = ByteArray(64 * 1024)
        var remaining = count
        input.seek(from)
        while (remaining > 0) {
            val part = minOf(buffer.size.toLong(), remaining).toInt()
            input.readFully(buffer, 0, part)
            output.write(buffer, 0, part)
            remaining -= part
        }
    }

    private fun littleEndian(value: Long): ByteArray =
        ByteBuffer.allocate(4).order(ByteOrder.LITTLE_ENDIAN).putInt(value.toInt()).array()

    private fun RandomAccessFile.bytes(position: Long, count: Long): ByteArray {
        if (count > Int.MAX_VALUE) throw AudioContainerMismatchException("WAV metadata too large")
        seek(position)
        return ByteArray(count.toInt()).also { readFully(it) }
    }

    private fun RandomAccessFile.text(position: Long, count: Long): String = String(bytes(position, count), Charsets.ISO_8859_1)
}
