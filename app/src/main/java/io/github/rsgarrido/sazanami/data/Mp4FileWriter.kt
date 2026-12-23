package io.github.rsgarrido.sazanami.data

import java.io.ByteArrayOutputStream
import java.io.File
import java.io.RandomAccessFile
import java.nio.ByteBuffer
import java.nio.file.Files
import java.nio.file.StandardCopyOption

/**
 * The movie box of an open MP4 file and where its iTunes item list is, or belongs. They are found here
 * on their own and not through [AudioContainerLayout], so that verifying a rewritten file with it is
 * independent of how it was made.
 *
 * Of several item lists it is not certain which applies, so a file that has them is refused, as is one
 * whose only list is of another kind (such as the keyed one phones record).
 */
private class Mp4Movie(input: RandomAccessFile, maximumBytes: Int = Int.MAX_VALUE) {
    /** A box of the file itself. */
    class Top(val type: String, val start: Long, val header: Int, val size: Long) {
        val end: Long get() = start + size
    }

    val top: List<Top> = topLevel(input)
    val box: Top = top.singleOrNull { it.type == "moov" } ?: throw AudioContainerMismatchException("Not one MP4 movie")

    /** All of the movie box. */
    val bytes: ByteArray

    /** The boxes around the item list, outermost first, whose sizes include it. */
    val around: List<Mp4Box>

    /** The item list, if there is one. */
    private val list: Mp4Box?

    /** Zero-filled space directly after the item list, for it to grow into. */
    private val space: Mp4Box?

    val items: List<Mp4StoredItem>

    init {
        if (box.header != Mp4Boxes.HEADER_BYTES || box.size > Int.MAX_VALUE) throw AudioContainerMismatchException("Unsupported MP4 movie size")
        if (box.size > maximumBytes) throw AudioContainerMismatchException("MP4 movie too large to review")
        bytes = ByteArray(box.size.toInt())
        input.seek(box.start)
        input.readFully(bytes)
        val movie = Mp4Box("moov", 0, box.header, bytes.size, plain = ByteBuffer.wrap(bytes).getInt() == bytes.size)
        val children = Mp4Boxes.of(bytes, movie.body, movie.end, complete = true)
        val users = children.filter { it.type == "udta" }
        val metadata = users.flatMap { user -> Mp4Boxes.of(bytes, user.body, user.end).filter { it.type == "meta" }.map { listOf(user, it) } } +
            children.filter { it.type == "meta" }.map { listOf(it) }
        val lists = metadata.flatMap { path ->
            val inside = insideMetadata(path.last())
            if (inside.any { it.type == "keys" }) emptyList() else inside.filter { it.type == "ilst" }.map { path to it }
        }
        if (lists.size > 1) throw AudioContainerMismatchException("Several MP4 item lists")
        val found = lists.singleOrNull()
        list = found?.second
        around = listOf(movie) + when {
            found != null -> found.first
            users.isEmpty() && metadata.isEmpty() -> emptyList()
            users.isEmpty() -> throw AudioContainerMismatchException("MP4 metadata of another kind")
            else -> metadata.firstOrNull { it.first() === users.first() } ?: listOf(users.first())
        }
        if (list == null && around.last().type == "meta" && !holdsItems(around.last())) {
            throw AudioContainerMismatchException("MP4 metadata of another kind")
        }
        if ((around + listOfNotNull(list)).any { !it.plain }) throw AudioContainerMismatchException("Unsupported MP4 box size")
        space = list?.let { stored ->
            insideMetadata(around.last()).firstOrNull { it.start == stored.end }
                ?.takeIf { it.type == "free" && it.plain && (it.body until it.end).all { at -> bytes[at] == 0.toByte() } }
        }
        items = list?.let { stored ->
            Mp4Boxes.of(bytes, stored.body, stored.end, complete = true).map { item ->
                if (!item.plain) throw AudioContainerMismatchException("Unsupported MP4 item size")
                Mp4StoredItem(bytes.copyOfRange(item.start, item.end))
            }
        }.orEmpty()
    }

    /** How much room the item list has to grow into. */
    val spaceBytes: Int get() = space?.size ?: 0

    /** A metadata box starts with a version, of which there is one, and flags. */
    private fun insideMetadata(box: Mp4Box): List<Mp4Box> {
        if (box.end - box.body < 4 || ByteBuffer.wrap(bytes).getInt(box.body) != 0) throw AudioContainerMismatchException("Unsupported MP4 metadata")
        return Mp4Boxes.of(bytes, box.body + 4, box.end)
    }

    private fun holdsItems(box: Mp4Box): Boolean = insideMetadata(box).any {
        it.type == "hdlr" && it.end - it.body >= 12 && String(bytes, it.body + 8, 4, Charsets.ISO_8859_1) == "mdir"
    }

    /**
     * The movie box with [edited] as its items and [free] bytes of space after them. Every byte
     * outside the item list and that space is copied; what is missing around them is added.
     */
    fun with(edited: List<Mp4StoredItem>, free: Int): ByteArray {
        val room = when (free) {
            0 -> ByteArray(0)
            else -> Mp4Boxes.box("free", ByteArray(free - Mp4Boxes.HEADER_BYTES))
        }
        var added = Mp4Boxes.box("ilst", *edited.map { it.bytes }.toTypedArray()) + room
        val innermost = around.last()
        // The end of the last box: some applications end user data with a zero, which stays last.
        val from = list?.start ?: when (innermost.type) {
            "meta" -> insideMetadata(innermost).last().end
            "udta" -> innermost.body
            else -> innermost.end
        }
        val to = list?.let { space?.end ?: it.end } ?: from
        if (innermost.type != "meta") added = Mp4Boxes.box("meta", ByteArray(4), HANDLER, added)
        if (innermost.type == "moov") added = Mp4Boxes.box("udta", added)
        val out = ByteArrayOutputStream(bytes.size + added.size)
        out.write(bytes, 0, from)
        out.write(added, 0, added.size)
        out.write(bytes, to, bytes.size - to)
        val movie = out.toByteArray()
        val sizes = ByteBuffer.wrap(movie)
        around.forEach { sizes.putInt(it.start, it.size + movie.size - bytes.size) }
        return movie
    }

    private companion object {
        /** Says that the metadata is an iTunes item list. */
        val HANDLER = Mp4Boxes.box(
            "hdlr", ByteArray(8), "mdirappl".toByteArray(Charsets.ISO_8859_1), ByteArray(9)
        )

        fun topLevel(input: RandomAccessFile): List<Top> {
            val boxes = mutableListOf<Top>()
            val length = input.length()
            var position = 0L
            while (position < length) {
                if (length - position < Mp4Boxes.HEADER_BYTES) throw AudioContainerMismatchException("Truncated MP4 box")
                val prefix = ByteArray(Mp4Boxes.HEADER_BYTES)
                input.seek(position)
                input.readFully(prefix)
                var size = ByteBuffer.wrap(prefix).getInt().toLong() and 0xffffffffL
                var header = Mp4Boxes.HEADER_BYTES
                if (size == 1L) {
                    if (length - position < 2 * Mp4Boxes.HEADER_BYTES) throw AudioContainerMismatchException("Truncated MP4 box")
                    size = input.readLong()
                    header = 2 * Mp4Boxes.HEADER_BYTES
                } else if (size == 0L) {
                    size = length - position
                }
                if (size < header || size > length - position) throw AudioContainerMismatchException("Invalid MP4 box size")
                boxes += Top(String(prefix, 4, 4, Charsets.ISO_8859_1), position, header, size)
                position += size
            }
            return boxes
        }
    }
}

/**
 * Writes an edited item list into a private copy of an MP4 file. Every other box is copied as it is and
 * in its place. A change of size is taken up by the space after the item list or after the movie, so
 * that the audio stays where it is; otherwise what follows the movie moves as a whole, and the chunk
 * offsets of every track that point there move with it. Movie fragments, which [AudioContainerLayout]
 * accepts only where they locate their samples from their own position, need no such change.
 */
internal object Mp4FileWriter {
    /** Room for later edits when what follows the movie has to move. */
    private const val PADDING_BYTES = 2048

    /** Fails for a file whose item list is not one that can be written back exactly. */
    fun requireEditable(file: File) {
        RandomAccessFile(file, "r").use { Mp4Movie(it) }
    }

    /** The items an edit of [file] starts from. A movie box of more than [maximumBytes] is not read. */
    fun storedItems(file: File, maximumBytes: Int): List<Mp4StoredItem> =
        RandomAccessFile(file, "r").use { Mp4Movie(it, maximumBytes).items }

    fun write(staged: File, edit: Mp4ItemEdit) {
        val rebuilt = File(staged.path + ".rebuilt")
        RandomAccessFile(staged, "r").use { input ->
            val movie = Mp4Movie(input)
            val items = edit.applyTo(movie.items)
            val plan = planFor(input, movie, movie.with(items, 0).size)
            val bytes = movie.with(items, plan.space)
            val shift = bytes.size + plan.after - (plan.copiedFrom - movie.box.start)
            if (shift != 0L && plan.copiedFrom < input.length()) moveChunks(bytes, movie.box.end, shift)
            RandomAccessFile(rebuilt, "rw").use { output ->
                output.setLength(0)
                IffFileRebuilder.copy(input, 0, movie.box.start, output)
                output.write(bytes)
                if (plan.after > 0) output.write(Mp4Boxes.box("free", ByteArray(plan.after - Mp4Boxes.HEADER_BYTES)))
                IffFileRebuilder.copy(input, plan.copiedFrom, input.length() - plan.copiedFrom, output)
            }
        }
        Files.move(rebuilt.toPath(), staged.toPath(), StandardCopyOption.REPLACE_EXISTING)
    }

    /** [space] bytes of it after the item list and [after] the movie; the file is copied on from [copiedFrom]. */
    private class Plan(val space: Int, val after: Int, val copiedFrom: Long)

    /** Where the space goes when the movie takes up [needed] bytes without any after its item list. */
    private fun planFor(input: RandomAccessFile, movie: Mp4Movie, needed: Int): Plan {
        val inside = movie.bytes.size - needed
        if (isSpace(inside)) return Plan(inside, 0, movie.box.end)
        val next = movie.top.getOrNull(movie.top.indexOf(movie.box) + 1) ?: return Plan(movie.spaceBytes, 0, movie.box.end)
        // Positions in a fragmented file are compared from the end of the movie, so nothing there is resized.
        if (movie.top.none { it.type == "moof" } && next.type == "free" && next.header == Mp4Boxes.HEADER_BYTES && isZero(input, next)) {
            val outside = inside.toLong() - movie.spaceBytes + next.size
            if (outside <= Int.MAX_VALUE && isSpace(outside.toInt())) return Plan(movie.spaceBytes, outside.toInt(), next.end)
        }
        return Plan(maxOf(movie.spaceBytes, PADDING_BYTES), 0, movie.box.end)
    }

    /** Space is a box too, so fewer bytes than its header takes cannot be left over. */
    private fun isSpace(bytes: Int) = bytes == 0 || bytes >= Mp4Boxes.HEADER_BYTES

    private fun isZero(input: RandomAccessFile, box: Mp4Movie.Top): Boolean {
        val buffer = ByteArray(64 * 1024)
        input.seek(box.start + box.header)
        var left = box.size - box.header
        while (left > 0) {
            val count = minOf(left, buffer.size.toLong()).toInt()
            input.readFully(buffer, 0, count)
            if ((0 until count).any { buffer[it] != 0.toByte() }) return false
            left -= count
        }
        return true
    }

    private val TABLE_PATH = listOf("trak", "mdia", "minf", "stbl")

    /** Adds [shift] to every chunk offset in the [movie] box that is at or after [from], where the old movie ended. */
    private fun moveChunks(movie: ByteArray, from: Long, shift: Long) {
        var boxes = Mp4Boxes.of(movie, Mp4Boxes.HEADER_BYTES, movie.size)
        TABLE_PATH.forEach { type -> boxes = boxes.filter { it.type == type }.flatMap { Mp4Boxes.of(movie, it.body, it.end) } }
        val data = ByteBuffer.wrap(movie)
        boxes.filter { it.type == "stco" || it.type == "co64" }.forEach { table ->
            val width = if (table.type == "co64") 8 else 4
            val count = if (table.end - table.body >= 8) data.getInt(table.body + 4).toLong() and 0xffffffffL else -1
            if (count < 0 || count * width > table.end - table.body - 8) throw AudioContainerMismatchException("Invalid MP4 chunk offsets")
            repeat(count.toInt()) { index ->
                val at = table.body + 8 + index * width
                val offset = if (width == 8) data.getLong(at) else data.getInt(at).toLong() and 0xffffffffL
                if (offset >= from) {
                    val moved = offset + shift
                    if (width == 4 && moved > 0xffffffffL) throw AudioContainerMismatchException("Too large for 32-bit MP4 chunk offsets")
                    if (width == 8) data.putLong(at, moved) else data.putInt(at, moved.toInt())
                }
            }
        }
    }
}
