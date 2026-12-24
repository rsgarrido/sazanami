package io.github.rsgarrido.sazanami.data

import java.io.ByteArrayOutputStream
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.CharBuffer
import java.nio.charset.CharacterCodingException
import org.jaudiotagger.audio.wav.chunk.WavInfoIdentifier
import org.jaudiotagger.tag.FieldKey

/**
 * Writes metadata into a private copy of a WAV file by rebuilding it from its own chunks
 * ([IffFileRebuilder]). The tag library's WAV writer is not used: it deletes every `LIST` chunk (cue
 * labels included), moves the metadata to the end, decodes all INFO text as UTF-8 and keeps one
 * item per field.
 *
 * Every chunk is copied as it is, pad byte included and in its place, except:
 *
 * - the INFO list, of which only the items of edited fields change. The first item of an edited
 *   field is replaced and its duplicates are removed (all of them when it is cleared); every other
 *   item keeps its bytes and its place. A field without an item is added after the others. A copy
 *   of an edited track number under the nonstandard `itrk` follows it ([TRACK_COPY]);
 * - the ID3 chunk, which holds the edited tag ([Id3TagEdit]). It keeps its size when it has room.
 *
 * Either is added at the end of a file that lacks it, if there is something to store in it, and
 * neither is ever removed. INFO text is written as NUL-terminated UTF-8, which is how it is read.
 */
internal object WavMetadataWriter {
    private const val INFO = "INFO"

    /** As the RIFF specification separates several names in one INFO text, and the editor its values. */
    private const val VALUE_SEPARATOR = "; "

    /**
     * Twonky's name for the track number, which some applications write beside `ITRK`. The editor
     * does not show it, so a number left in it would silently contradict an edited one. It is never
     * added, and text in it that is not a number is not known to be one and stays.
     */
    const val TRACK_COPY = "itrk"
    private val PLAIN_NUMBER = Regex("[0-9]+")

    fun isTrackNumber(text: String): Boolean = PLAIN_NUMBER.matches(text.trim())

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

    /** An item of an INFO list: its identifier and its content, as they are stored. */
    class StoredInfoItem(val code: String, val content: ByteArray)

    /** The items of the INFO list [body], whose type comes first, in order; what is not one is an error, as in an edit. */
    fun storedItems(body: ByteArray): List<StoredInfoItem> {
        val items = mutableListOf<StoredInfoItem>()
        var position = 4
        while (position < body.size && !isPadding(body, position)) {
            if (body.size - position < IffChunk.HEADER_BYTES) throw AudioContainerMismatchException("Data after the WAV INFO items")
            val size = ByteBuffer.wrap(body, position + 4, 4).order(ByteOrder.LITTLE_ENDIAN).getInt()
            val content = position + IffChunk.HEADER_BYTES
            if (size < 0 || size > body.size - content) throw AudioContainerMismatchException("Truncated WAV INFO item")
            items += StoredInfoItem(String(body, position, 4, Charsets.ISO_8859_1), body.copyOfRange(content, content + size))
            position = minOf(content + size + size % 2, body.size)
        }
        return items
    }

    /** The identifier of the INFO items that hold [key]; null where the list has none for it. */
    fun infoIdentifier(key: FieldKey): String? = infoCode(key)

    /**
     * Rewrites [staged] with [id3] applied to its ID3 tag and [textEdits] to its INFO list. Only
     * the metadata is held in memory.
     */
    fun write(
        staged: File,
        id3: Id3TagEdit,
        textEdits: Map<FieldKey, MetadataTextEdit>,
        maximumSize: Long = IffForm.WAVE.maximumSize
    ) = IffFileRebuilder.rebuild(staged, IffForm.WAVE, maximumSize) { chunks ->
        val infoChunk = chunks.single { it.id == "LIST" && chunks.listType(it) == INFO }
        val id3Chunk = chunks.id3()
        val replaced = LinkedHashMap<IffChunk, ByteArray>()
        val added = mutableListOf<Pair<String, ByteArray>>()
        fun put(chunk: IffChunk?, id: String, body: ByteArray?) {
            if (body == null) return
            if (chunk != null) replaced[chunk] = body else added.add(id to body)
        }
        put(infoChunk, "LIST", editedInfo(infoChunk?.let(chunks::body), textEdits))
        put(id3Chunk, "id3 ", Id3FileWriter.editedChunk(chunks, id3Chunk, id3))
        IffChanges(replaced, added)
    }

    /** The INFO list [body] (null for none) with [edits] applied; null when there is no list to write or change. */
    private fun editedInfo(body: ByteArray?, edits: Map<FieldKey, MetadataTextEdit>): ByteArray? {
        // Per identifier the new item, or null to clear the field.
        val replacements = LinkedHashMap<String, ByteArray?>()
        edits.forEach { (key, edit) ->
            infoCode(key)?.let { code -> replacements[code] = if (edit.isClear) null else infoItem(code, infoValues(edit.values).single()) }
        }
        if (replacements.isEmpty()) return null
        val track = edits[FieldKey.TRACK]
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
            if (list.size - position < IffChunk.HEADER_BYTES) throw AudioContainerMismatchException("Data after the WAV INFO items")
            val code = String(list, position, 4, Charsets.ISO_8859_1)
            val size = ByteBuffer.wrap(list, position + 4, 4).order(ByteOrder.LITTLE_ENDIAN).getInt()
            val content = position + IffChunk.HEADER_BYTES
            if (size < 0 || size > list.size - content) throw AudioContainerMismatchException("Truncated WAV INFO item")
            val end = minOf(content + size + size % 2, list.size)
            if (track != null && code == TRACK_COPY && isTrackNumber(textIn(list, content, size))) {
                if (!track.isClear) append(infoItem(code, track.values.single()))
            } else if (code !in replacements) {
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

    private fun textIn(list: ByteArray, start: Int, size: Int): String =
        String(list, start, size, Charsets.ISO_8859_1).substringBefore('\u0000')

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

    private fun littleEndian(value: Long): ByteArray =
        ByteBuffer.allocate(4).order(ByteOrder.LITTLE_ENDIAN).putInt(value.toInt()).array()
}
