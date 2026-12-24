package io.github.rsgarrido.sazanami.data

import java.io.File
import java.io.RandomAccessFile
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.file.Files
import java.nio.file.StandardCopyOption

/**
 * The chunked containers whose metadata is written here, and how much the header of one can
 * describe. AIFF sizes are signed.
 */
internal enum class IffForm(val identifier: String, val types: Set<String>, val order: ByteOrder, val maximumSize: Long) {
    WAVE("RIFF", setOf("WAVE"), ByteOrder.LITTLE_ENDIAN, 0xffffffffL),
    AIFF("FORM", setOf("AIFF", "AIFC"), ByteOrder.BIG_ENDIAN, 0x7fffffffL)
}

/** A chunk at [start]; [end] is after its pad byte, if it has one. */
internal class IffChunk(val id: String, val start: Long, val size: Long, val end: Long) {
    val body: Long get() = start + HEADER_BYTES

    companion object {
        const val HEADER_BYTES = 8
    }
}

/** New bodies for chunks the file has, which keep their identifier and place, and chunks to add after all others. */
internal class IffChanges(val replaced: Map<IffChunk, ByteArray>, val added: List<Pair<String, ByteArray>>)

/**
 * The chunks of an open file, in order. They are followed here on their own and not through
 * [AudioContainerLayout], so that verifying a rebuilt file with it is independent of how it was made.
 */
internal class IffChunks(private val input: RandomAccessFile, form: IffForm) {
    val all: List<IffChunk>

    init {
        val length = input.length()
        if (length < FILE_HEADER_BYTES || text(0, 4) != form.identifier || text(8, 4) !in form.types) {
            throw AudioContainerMismatchException("Not a ${form.identifier} audio file")
        }
        val chunks = mutableListOf<IffChunk>()
        var position = FILE_HEADER_BYTES
        while (position < length) {
            if (length - position < IffChunk.HEADER_BYTES) throw AudioContainerMismatchException("Truncated chunk")
            val size = ByteBuffer.wrap(bytes(position + 4, 4)).order(form.order).getInt().toLong() and 0xffffffffL
            val bodyEnd = position + IffChunk.HEADER_BYTES + size
            if (bodyEnd > length) throw AudioContainerMismatchException("Chunk extends past the file")
            // The last chunk may lack its pad byte.
            val end = minOf(bodyEnd + (size and 1), length)
            chunks += IffChunk(text(position, 4), position, size, end)
            position = end
        }
        all = chunks
    }

    /** The one chunk that [matches], or null; which of several applies is not certain. */
    fun single(matches: (IffChunk) -> Boolean): IffChunk? {
        val found = all.filter(matches)
        if (found.size > 1) throw AudioContainerMismatchException("Several ${found.first().id} chunks")
        return found.firstOrNull()
    }

    fun id3(): IffChunk? = single { it.id == "ID3 " || it.id == "id3 " }

    fun body(chunk: IffChunk): ByteArray = bytes(chunk.body, chunk.size)

    /** The kind of a `LIST` chunk; null where it has none. */
    fun listType(chunk: IffChunk): String? = if (chunk.size >= 4) text(chunk.body, 4) else null

    private fun bytes(position: Long, count: Long): ByteArray {
        if (count > Int.MAX_VALUE) throw AudioContainerMismatchException("Metadata chunk too large")
        input.seek(position)
        return ByteArray(count.toInt()).also { input.readFully(it) }
    }

    private fun text(position: Long, count: Long): String = String(bytes(position, count), Charsets.ISO_8859_1)

    companion object {
        const val FILE_HEADER_BYTES = 12L
    }
}

/**
 * Rebuilds a private copy of a WAV or AIFF file from its own chunks. Every chunk that is not
 * replaced is copied as it is, pad byte included and in its place; the audio is streamed.
 */
internal object IffFileRebuilder {
    /**
     * Applies the changes that [changes] makes of the file's chunks to [staged]; null leaves it as it
     * is. A file that would not fit in [maximumSize] is refused, and always will be.
     */
    fun rebuild(staged: File, form: IffForm, maximumSize: Long, changes: (IffChunks) -> IffChanges?) {
        val rebuilt = File(staged.path + ".rebuilt")
        RandomAccessFile(staged, "r").use { input ->
            val chunks = IffChunks(input, form)
            val change = changes(chunks) ?: return
            val size = sizeAfter(chunks, change) - IffChunk.HEADER_BYTES
            if (size > minOf(maximumSize, form.maximumSize)) throw AudioContainerMismatchException("Too large for a ${form.identifier} file")
            RandomAccessFile(rebuilt, "rw").use { output ->
                output.setLength(0)
                copy(input, 0, IffChunks.FILE_HEADER_BYTES, output)
                chunks.all.forEach { chunk ->
                    val body = change.replaced[chunk]
                    if (body != null) {
                        write(output, form, chunk.id, body)
                    } else {
                        align(output)
                        copy(input, chunk.start, chunk.end - chunk.start, output)
                    }
                }
                change.added.forEach { (id, body) -> write(output, form, id, body) }
                val written = output.length() - IffChunk.HEADER_BYTES
                check(written == size) { "Rebuilt file of $written instead of $size bytes" }
                output.seek(4)
                output.write(sizeField(form, written))
            }
        }
        Files.move(rebuilt.toPath(), staged.toPath(), StandardCopyOption.REPLACE_EXISTING)
    }

    /** Known before anything is written. */
    private fun sizeAfter(chunks: IffChunks, change: IffChanges): Long {
        fun aligned(position: Long) = position + (position and 1)
        var position = IffChunks.FILE_HEADER_BYTES
        chunks.all.forEach { chunk ->
            val body = change.replaced[chunk]
            position = aligned(position) + if (body != null) aligned(IffChunk.HEADER_BYTES + body.size.toLong()) else chunk.end - chunk.start
        }
        change.added.forEach { (_, body) -> position = aligned(position) + aligned(IffChunk.HEADER_BYTES + body.size.toLong()) }
        return position
    }

    private fun write(output: RandomAccessFile, form: IffForm, id: String, body: ByteArray) {
        align(output)
        output.write(id.toByteArray(Charsets.ISO_8859_1) + sizeField(form, body.size.toLong()))
        output.write(body)
        align(output)
    }

    /** Chunks start at even positions. */
    private fun align(output: RandomAccessFile) {
        if (output.filePointer % 2 == 1L) output.write(0)
    }

    private fun sizeField(form: IffForm, value: Long): ByteArray =
        ByteBuffer.allocate(4).order(form.order).putInt(value.toInt()).array()

    /** Appends [count] bytes of [input] at [from] to [output]. */
    fun copy(input: RandomAccessFile, from: Long, count: Long, output: RandomAccessFile) {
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
}
