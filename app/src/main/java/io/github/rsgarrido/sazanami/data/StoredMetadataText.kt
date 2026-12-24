package io.github.rsgarrido.sazanami.data

import java.io.File
import java.io.IOException
import java.io.RandomAccessFile
import java.nio.ByteBuffer

/** Where a file keeps a value. Some formats have several such places, which need not agree. */
enum class StoredValuePlace {
    /** The Vorbis comments or MP4 items the field is read from. */
    TAG,
    ID3V2,

    /** The old tag at the end of an MP3 file. No edit changes it; it is read only without an ID3v2 tag. */
    ID3V1,

    /** The list a WAV file has beside its ID3 tag, or instead of one. */
    RIFF_INFO,

    /** Another name, or another field, that some applications keep the value in. */
    OTHER_NAME,

    /** The ID3v2 tag some applications put before a FLAC stream. No edit changes it, and FLAC readers skip it. */
    LEADING_ID3
}

/** What is known of the ID3v2 tag before a FLAC stream, which stays in the file whatever is edited. */
enum class LeadingTag {
    /** There is none, as in every other format. */
    NONE,

    /** Every value it has for a reviewed field is among the field's, as one that stays. */
    READ,

    /** There is one, and it may say more of the reviewed fields than could be read. */
    NOT_ALL_READABLE
}

/** One value a file holds for a field, as it is stored but for surrounding white space. */
class StoredMetadataValue internal constructor(
    val text: String,
    val place: StoredValuePlace,
    /** Whether setting the field removes it. Any other value stays in the file beside the new one. */
    val isReplaced: Boolean = true
) {
    /** Never includes the value. */
    override fun toString(): String = "StoredMetadataValue($place, replaced=$isReplaced)"
}

/** Why a field cannot be replaced without losing something nobody was shown. */
enum class StoredFieldProblem {
    /** Not everything the file holds for it could be read, so what an edit would remove is not known. */
    NOT_ALL_READABLE,

    /** Setting a number would lose the total stored with it, or setting a total the number. */
    LOSES_PAIRED_VALUE
}

/** Everything a file is known to hold for one field: duplicates, other representations and other names included. */
class StoredMetadataField internal constructor(
    /** The one readers show comes first. */
    val values: List<StoredMetadataValue>,
    val problem: StoredFieldProblem? = null
) {
    /** The different values an edit replaces, in order. */
    val replaced: List<String> = values.filter { it.isReplaced }.map { it.text }.distinct()

    /** What the first of the file's representations says, without the others. */
    val primary: List<String>
        get() {
            val first = values.firstOrNull { it.isReplaced }?.place
            return values.filter { it.isReplaced && it.place == first }.map { it.text }.distinct()
        }

    internal companion object {
        val EMPTY = StoredMetadataField(emptyList())
    }
}

/**
 * All the text a file's tags store, and not only what readers show of it: an edit replaces every value
 * of a field, wherever the format keeps them, while the tag library drops some repeated ones and the
 * editors show the first of most.
 *
 * It is found with the code edits are made with ([Id3StoredTag], [StoredVorbisHeader], [Mp4StoredItem],
 * [IffChunks]), so that it is what an edit would start from. Only metadata is read, never the audio.
 */
internal class StoredMetadataText private constructor(
    private val fields: Map<ReviewedMetadataField, StoredMetadataField>,
    /**
     * Identifies every stored item but pictures and lyrics, by its bytes: those of fields no review
     * shows, too. It is the same after a write of this app that changes pictures or lyrics alone,
     * also where that gave a file with only an ID3v1 tag an ID3v2 tag that repeats it. An ID3v2 tag
     * before a FLAC stream counts with every byte, as this app never writes to it.
     */
    val digest: String,
    val leadingTag: LeadingTag = LeadingTag.NONE
) {
    operator fun get(field: ReviewedMetadataField): StoredMetadataField = fields[field] ?: StoredMetadataField.EMPTY

    companion object {
        /** Larger metadata, pictures included, is not held in memory to look for values in it. */
        private const val MAXIMUM_BYTES = 64 * 1024 * 1024
        private const val MAXIMUM_INFO_BYTES = 4L * 1024 * 1024
        private const val INFO = "INFO"

        /** Frames, comments and items that this app writes separately from text. */
        private val ID3_NOT_TEXT = setOf("APIC", "PIC", "USLT", "ULT", "SYLT", "SLT")
        private val VORBIS_LYRICS = setOf(EmbeddedLyricsFields.VORBIS_LYRICS, EmbeddedLyricsFields.VORBIS_UNSYNCED_LYRICS)
        private val VORBIS_PICTURES = setOf(
            EmbeddedFrontArtworkEditor.VORBIS_PICTURE,
            EmbeddedFrontArtworkEditor.VORBIS_LEGACY_PICTURE,
            EmbeddedFrontArtworkEditor.VORBIS_LEGACY_MIME
        )
        private val MP4_NOT_TEXT = setOf(Mp4StoredItem.COVER, Mp4Fields.LYRICS)

        private val TEXT_FIELDS = listOf(
            ReviewedMetadataField.TITLE, ReviewedMetadataField.ARTIST, ReviewedMetadataField.ALBUM,
            ReviewedMetadataField.ALBUM_ARTIST, ReviewedMetadataField.PUBLISHER
        )

        /** A number and the total that may be stored with it. */
        private val PAIRS = listOf(
            ReviewedMetadataField.TRACK_NUMBER to ReviewedMetadataField.TRACK_TOTAL,
            ReviewedMetadataField.DISC_NUMBER to ReviewedMetadataField.DISC_TOTAL
        )

        /** Vorbis comments other applications use for a field. No edit changes them, nor are they read here otherwise. */
        private val VORBIS_OTHER_NAMES = mapOf(
            ReviewedMetadataField.TRACK_TOTAL to listOf("TOTALTRACKS"),
            ReviewedMetadataField.DISC_TOTAL to listOf("TOTALDISCS"),
            ReviewedMetadataField.PUBLISHER to listOf("PUBLISHER", "ORGANIZATION")
        )

        /** INFO items other applications use for a field; as with [VORBIS_OTHER_NAMES]. */
        private val INFO_OTHER_NAMES = mapOf(
            ReviewedMetadataField.TRACK_NUMBER to listOf("IPRT"),
            ReviewedMetadataField.TRACK_TOTAL to listOf("IFRM"),
            ReviewedMetadataField.ALBUM_ARTIST to listOf("ISTR")
        )

        private val YEAR = Regex("[0-9]{4}")

        /** The day and the month of the frame that completes a year. */
        private val DAY_AND_MONTH = Regex("(0[1-9]|[12][0-9]|3[01])(0[1-9]|1[0-2])")

        /**
         * What [file] stores, or null where that cannot be followed, or is too much. That is never to be
         * taken for a file without values: an edit of it is refused, or would lose what is not known.
         */
        fun read(file: File): StoredMetadataText? {
            val kind = AudioContainerKind.forExtension(file.extension) ?: return null
            return try {
                when (kind) {
                    AudioContainerKind.MP3 -> mp3(file)
                    AudioContainerKind.AIFF -> aiff(file)
                    AudioContainerKind.WAV -> wav(file)
                    AudioContainerKind.FLAC -> flac(file)
                    AudioContainerKind.OGG_VORBIS ->
                        vorbis(StoredVorbisHeader.parse(AudioContainerLayout.oggCommentHeader(file, MAXIMUM_BYTES)), picturesAreComments = true)
                    AudioContainerKind.MP4 -> mp4(Mp4FileWriter.storedItems(file, MAXIMUM_BYTES))
                }
            } catch (_: IOException) {
                null
            } catch (_: RuntimeException) {
                null
            } catch (_: OutOfMemoryError) {
                null
            }
        }

        // --- ID3 --------------------------------------------------------------------------------------

        private fun mp3(file: File): StoredMetadataText {
            val stored = Id3FileWriter.storedMp3Tags(file, MAXIMUM_BYTES.toLong())
            val version1 = stored.version1
            // Without an ID3v2 tag an edit starts from one that repeats the old tag, which is what readers show.
            val tag = stored.version2 ?: version1?.let(::repeated)
            val fields = id3Fields(tag, if (stored.version2 != null) StoredValuePlace.ID3V2 else StoredValuePlace.ID3V1)
            val left = if (stored.version2 != null && version1 != null) leftInVersion1(version1) else emptyMap()
            return StoredMetadataText(
                fields.mapValues { (field, found) -> StoredMetadataField(found.values + left[field].orEmpty(), found.problem) },
                digestOf(listOf(listOfNotNull(version1?.signature), signatures(tag)))
            )
        }

        private fun repeated(version1: StoredId3v1Tag) = Id3StoredTag(3, 0, version1.frames(3, emptySet()))

        /** The old tag beside an ID3v2 one: what it says stays there. One that no tag can repeat is not shown, as nobody reads it. */
        private fun leftInVersion1(version1: StoredId3v1Tag): Map<ReviewedMetadataField, List<StoredMetadataValue>> = try {
            id3Fields(repeated(version1), StoredValuePlace.ID3V1).mapValues { (_, found) -> staying(found) }
        } catch (_: AudioContainerMismatchException) {
            emptyMap()
        }

        private fun staying(found: StoredMetadataField) =
            found.values.map { StoredMetadataValue(it.text, it.place, isReplaced = false) }

        private fun aiff(file: File): StoredMetadataText = RandomAccessFile(file, "r").use { input ->
            val tag = id3Tag(IffChunks(input, IffForm.AIFF))
            StoredMetadataText(id3Fields(tag, StoredValuePlace.ID3V2), digestOf(listOf(signatures(tag))))
        }

        private fun id3Tag(chunks: IffChunks): Id3StoredTag? {
            val chunk = chunks.id3()?.takeIf { it.size > 0 } ?: return null
            if (chunk.size > MAXIMUM_BYTES) throw AudioContainerMismatchException("ID3v2 tag too large to review")
            return Id3StoredTag.parse(chunks.body(chunk))
        }

        private fun signatures(tag: Id3StoredTag?): List<String> =
            tag?.frames.orEmpty().filter { it.id !in ID3_NOT_TEXT }.map { it.signature }

        private fun id3Fields(tag: Id3StoredTag?, place: StoredValuePlace): Map<ReviewedMetadataField, StoredMetadataField> {
            if (tag == null) return emptyMap()
            val fields = HashMap<ReviewedMetadataField, StoredMetadataField>()
            fun frames(id: String) = tag.frames.filter { it.id == id }
            TEXT_FIELDS.forEach { field ->
                val texts = frames(Id3Fields.identifier(field.fieldKey, tag.version)!!).map { textsOf(tag, it) }
                fields[field] = fieldOf(texts, place)
            }
            fields[ReviewedMetadataField.DATE] = id3Date(tag, place)
            PAIRS.forEach { (number, total) ->
                // An empty frame is not the one an edit takes the other half from.
                val texts = frames(Id3Fields.identifier(number.fieldKey, tag.version)!!).filter { it.content.isNotEmpty() }
                    .map { frame -> textsOf(tag, frame)?.ifEmpty { listOf("") } }
                val (ofNumber, ofTotal) = id3Pair(texts, place)
                fields[number] = ofNumber
                fields[total] = ofTotal
            }
            return fields
        }

        /** Null where the frame cannot be read, or an edit refuses to replace it. */
        private fun textsOf(tag: Id3StoredTag, frame: Id3StoredFrame): List<String>? =
            if (tag.isGrouped(frame)) null else tag.plainContent(frame)?.let(Id3Text::values)

        /** Every frame an edited date takes the place of, whichever version of ID3 it belongs to. */
        private fun id3Date(tag: Id3StoredTag, place: StoredValuePlace): StoredMetadataField {
            fun texts(id: String) = tag.frames.filter { it.id == id }.map { textsOf(tag, it) }
            val years = texts(if (tag.version == 2) "TYE" else "TYER")
            val days = texts(if (tag.version == 2) "TDA" else "TDAT")
            val recorded = if (tag.version == 2) emptyList() else texts("TDRC")
            val year = years.singleOrNull()?.singleOrNull()?.takeIf(YEAR::matches)
            val day = days.singleOrNull()?.singleOrNull()?.let(DAY_AND_MONTH::matchEntire)
            // One date in two frames, as an edit stores it as well.
            val inTwo = if (year != null && day != null) {
                listOf(listOf("$year-${day.groupValues[2]}-${day.groupValues[1]}"))
            } else {
                years + days
            }
            return fieldOf(if (tag.version == 4) recorded + inTwo else inTwo + recorded, place)
        }

        /**
         * A number and its total from the frames they share. An edit of one keeps the other from the first
         * frame and drops the rest, so what those say of the other has to be the same.
         */
        private fun id3Pair(frames: List<List<String>?>, place: StoredValuePlace): Pair<StoredMetadataField, StoredMetadataField> {
            val texts = frames.filterNotNull().flatten()
            val parts = texts.map(Id3TagEdit.PART_OF_SET::matchEntire)
            if (null in frames || null in parts) {
                return fieldOf(listOf(texts, null), place) to StoredMetadataField(emptyList(), StoredFieldProblem.NOT_ALL_READABLE)
            }
            val totals = parts.map { it!!.groupValues[2] }
            // Zero beside a total says that there is no number.
            val numbers = parts.mapIndexed { index, part ->
                part!!.groupValues[1].takeUnless { totals[index].isNotEmpty() && isZero(it) }.orEmpty()
            }
            val zeroAlone = numbers.firstOrNull()?.let(::isZero) == true
            fun of(values: List<String>, loses: Boolean) = StoredMetadataField(
                values.filter(String::isNotEmpty).map { StoredMetadataValue(it, place) },
                StoredFieldProblem.LOSES_PAIRED_VALUE.takeIf { loses }
            )
            return of(numbers, totals.distinct().size > 1) to of(totals, numbers.distinct().size > 1 || zeroAlone)
        }

        private fun isZero(number: String) = number.isNotEmpty() && number.all { it == '0' }

        // --- WAV --------------------------------------------------------------------------------------

        private fun wav(file: File): StoredMetadataText = RandomAccessFile(file, "r").use { input ->
            val chunks = IffChunks(input, IffForm.WAVE)
            val tag = id3Tag(chunks)
            val list = chunks.single { it.id == "LIST" && chunks.listType(it) == INFO }
            if (list != null && list.size > MAXIMUM_INFO_BYTES) throw AudioContainerMismatchException("WAV INFO list too large to review")
            val items = list?.let { WavMetadataWriter.storedItems(chunks.body(it)) }.orEmpty()
            val inTag = id3Fields(tag, StoredValuePlace.ID3V2)
            StoredMetadataText(
                ReviewedMetadataField.entries.associateWith { withInfo(it, inTag, items) },
                digestOf(listOf(signatures(tag), items.map { "${it.code}:${it.content.size}:${sha256Hex(it.content)}" }))
            )
        }

        /** What both representations hold: the ID3 tag is read first, and an edit writes to both. */
        private fun withInfo(
            field: ReviewedMetadataField,
            inTag: Map<ReviewedMetadataField, StoredMetadataField>,
            items: List<WavMetadataWriter.StoredInfoItem>
        ): StoredMetadataField {
            fun texts(code: String) = items.filter { it.code == code }.map { infoText(it.content) }
            val tag = inTag[field] ?: StoredMetadataField.EMPTY
            val replaced = WavMetadataWriter.infoIdentifier(field.fieldKey)?.let(::texts).orEmpty()
            var info = fieldOf(replaced.map { text -> text?.let { listOf(it) } }, StoredValuePlace.RIFF_INFO)
            val left = INFO_OTHER_NAMES[field].orEmpty().flatMap(::texts).toMutableList()
            when (field) {
                ReviewedMetadataField.TRACK_NUMBER -> {
                    // The copy of the number follows an edited one; anything else in its place stays.
                    val (numbers, others) = texts(WavMetadataWriter.TRACK_COPY).partition { it != null && WavMetadataWriter.isTrackNumber(it) }
                    left += others
                    // A total written behind the number is lost with it, unless the ID3 tag has the same.
                    val totals = inTag[ReviewedMetadataField.TRACK_TOTAL]?.replaced.orEmpty()
                    val loses = replaced.any { text -> text != null && totalIn(text).let { it != null && it !in totals } }
                    info = StoredMetadataField(
                        info.values + numbers.map { StoredMetadataValue(it!!.trim(), StoredValuePlace.OTHER_NAME) },
                        info.problem ?: StoredFieldProblem.LOSES_PAIRED_VALUE.takeIf { loses }
                    )
                }
                ReviewedMetadataField.TRACK_TOTAL ->
                    left += WavMetadataWriter.infoIdentifier(ReviewedMetadataField.TRACK_NUMBER.fieldKey)?.let(::texts).orEmpty()
                        .mapNotNull { it?.let(::totalIn) }
                else -> Unit
            }
            return StoredMetadataField(tag.values + info.values + leftBeside(left), tag.problem ?: info.problem)
        }

        /** The text of an INFO item: UTF-8 up to its terminators, as it is read; null for anything else. */
        private fun infoText(content: ByteArray): String? {
            val end = content.indexOf(0).let { if (it < 0) content.size else it }
            if ((end until content.size).any { content[it] != 0.toByte() }) return null
            return strictlyDecoded(content.copyOf(end), Charsets.UTF_8)
        }

        // --- Vorbis comments ----------------------------------------------------------------------------

        private fun flac(file: File): StoredMetadataText = RandomAccessFile(file, "r").use { input ->
            val blocks = FlacBlocks(input)
            val comments = blocks.comments()?.let { StoredVorbisHeader.parse(blocks.body(it)) }
            if (blocks.streamStart > MAXIMUM_BYTES) throw AudioContainerMismatchException("ID3v2 tag too large to review")
            val leading = ByteArray(blocks.streamStart.toInt())
            input.seek(0)
            input.readFully(leading)
            vorbis(comments, picturesAreComments = false, leading = leading)
        }

        /**
         * What the ID3v2 tag before a FLAC stream says; null where it cannot be followed. It is not needed
         * for an edit, which copies it as it is, so that does not keep the comments from being edited.
         */
        private fun leadingFields(tag: ByteArray): Map<ReviewedMetadataField, StoredMetadataField>? = try {
            id3Fields(Id3StoredTag.parse(tag), StoredValuePlace.LEADING_ID3)
        } catch (_: AudioContainerMismatchException) {
            null
        } catch (_: RuntimeException) {
            null
        }

        /** [leading] is the tag before the stream, empty for none. */
        private fun vorbis(
            header: StoredVorbisHeader?,
            picturesAreComments: Boolean,
            leading: ByteArray = ByteArray(0)
        ): StoredMetadataText {
            val inLeading = if (leading.isEmpty()) emptyMap() else leadingFields(leading)
            val comments = header?.comments.orEmpty().map { StoredVorbisHeader.nameOf(it) to it }
            fun texts(name: String): List<String?> = comments.filter { it.first == name }.map { (_, comment) ->
                strictlyDecoded(comment.copyOfRange(comment.indexOf('='.code.toByte()) + 1, comment.size), Charsets.UTF_8)
            }
            val totals = PAIRS.toMap()
            val fields = ReviewedMetadataField.entries.associateWith { field ->
                val stored = texts(VorbisFields.name(field.fieldKey))
                val alternatives = VorbisFields.alternative(field.fieldKey)?.let(::texts).orEmpty()
                val repeats = VorbisFields.repeats(field.fieldKey, stored.filterNotNull(), alternatives.filterNotNull())
                val left = VORBIS_OTHER_NAMES[field].orEmpty().flatMap(::texts).toMutableList()
                if (!repeats) left += alternatives
                // A total is a comment of its own; one written behind the number as well is lost with it, or left there.
                PAIRS.firstOrNull { it.second == field }?.let { (number, _) ->
                    left += texts(VorbisFields.name(number.fieldKey)).mapNotNull { it?.let(::totalIn) }
                }
                val statedTotals = totals[field]?.let { texts(VorbisFields.name(it.fieldKey)) }.orEmpty().map { it?.trim() }
                val loses = field in totals && stored.any { text -> text != null && totalIn(text).let { it != null && it !in statedTotals } }
                val inTag = fieldOf(stored.map { text -> text?.let { listOf(it) } }, StoredValuePlace.TAG)
                val inOther = if (repeats) fieldOf(alternatives.map { text -> text?.let { listOf(it) } }, StoredValuePlace.OTHER_NAME) else StoredMetadataField.EMPTY
                StoredMetadataField(
                    inTag.values + inOther.values + leftBeside(left) + inLeading?.get(field)?.let(::staying).orEmpty(),
                    // Whether a name that cannot be read repeats the field, and so is replaced, is not known either.
                    StoredFieldProblem.NOT_ALL_READABLE.takeIf { inTag.problem != null || null in alternatives }
                        ?: StoredFieldProblem.LOSES_PAIRED_VALUE.takeIf { loses }
                )
            }
            val ignored = if (picturesAreComments) VORBIS_LYRICS + VORBIS_PICTURES else VORBIS_LYRICS
            val stored = comments.filter { it.first !in ignored }.map { sha256Hex(it.second) }
            return StoredMetadataText(
                fields,
                // Only where there is one: what identifies every other file stays as it was.
                digestOf(if (leading.isEmpty()) listOf(stored) else listOf(stored, listOf(sha256Hex(leading)))),
                when {
                    leading.isEmpty() -> LeadingTag.NONE
                    inLeading == null || inLeading.values.any { it.problem == StoredFieldProblem.NOT_ALL_READABLE } -> LeadingTag.NOT_ALL_READABLE
                    else -> LeadingTag.READ
                }
            )
        }

        // --- MP4 --------------------------------------------------------------------------------------

        private fun mp4(items: List<Mp4StoredItem>): StoredMetadataText {
            fun named(field: ReviewedMetadataField) = Mp4Fields.names(field.fieldKey).let { names -> items.filter { it.name in names } }
            val fields = HashMap<ReviewedMetadataField, StoredMetadataField>()
            (TEXT_FIELDS + ReviewedMetadataField.DATE).forEach { field ->
                fields[field] = fieldOf(named(field).map(::mp4Texts), StoredValuePlace.TAG)
            }
            PAIRS.forEach { (number, total) ->
                val stored = named(number)
                // Of several items it is not certain which applies, and an edit is refused.
                val numbers = if (stored.size > 1) null else if (stored.isEmpty()) 0 to 0 else mp4Numbers(stored.single())
                fun of(value: Int?) = when (value) {
                    null -> StoredMetadataField(emptyList(), StoredFieldProblem.NOT_ALL_READABLE)
                    0 -> StoredMetadataField.EMPTY
                    else -> StoredMetadataField(listOf(StoredMetadataValue(value.toString(), StoredValuePlace.TAG)))
                }
                fields[number] = of(numbers?.first)
                fields[total] = of(numbers?.second)
            }
            return StoredMetadataText(fields, digestOf(listOf(items.filter { it.name !in MP4_NOT_TEXT }.map { sha256Hex(it.bytes) })))
        }

        /** Every value of an item, or null where one is not text, or the item holds more than values. */
        private fun mp4Texts(item: Mp4StoredItem): List<String>? {
            val boxes = item.boxes()
            val named = if (item.type == Mp4StoredItem.FREEFORM) setOf("mean", "name") else emptySet()
            val values = boxes.filter { it.type == Mp4StoredItem.DATA }
            if (values.isEmpty() || boxes.any { it.type != Mp4StoredItem.DATA && it.type !in named }) return null
            return values.map { value ->
                if (value.end - value.body < MP4_DATA_PREFIX_BYTES || ByteBuffer.wrap(item.bytes).getInt(value.body) != MP4_TEXT) return null
                strictlyDecoded(item.bytes.copyOfRange(value.body + MP4_DATA_PREFIX_BYTES, value.end), Charsets.UTF_8) ?: return null
            }
        }

        /** The number and the total of a track or disc item, zero for none; null for an item that is not known to hold them. */
        private fun mp4Numbers(item: Mp4StoredItem): Pair<Int, Int>? {
            val value = item.boxes().singleOrNull()?.takeIf { it.type == Mp4StoredItem.DATA } ?: return null
            val content = value.body + MP4_DATA_PREFIX_BYTES
            if (value.end - content < 4) return null
            val bytes = ByteBuffer.wrap(item.bytes)
            if (bytes.getInt(value.body) !in MP4_NUMBERS) return null
            fun at(position: Int) = if (position + 2 <= value.end) bytes.getShort(position).toInt() and 0xffff else 0
            return at(content + 2) to at(content + 4)
        }

        /** The type and the locale before a value, and the types text and numbers have. */
        private const val MP4_DATA_PREFIX_BYTES = 8
        private const val MP4_TEXT = 1
        private val MP4_NUMBERS = setOf(0, 21)

        // --- Shared -------------------------------------------------------------------------------------

        /** The [stored] texts, each list from one item of the tag, null where that could not be read. */
        private fun fieldOf(stored: List<List<String>?>, place: StoredValuePlace) = StoredMetadataField(
            stored.filterNotNull().flatten().mapNotNull(::cleaned).map { StoredMetadataValue(it, place) },
            StoredFieldProblem.NOT_ALL_READABLE.takeIf { null in stored }
        )

        /** What an edit leaves under another name; text that cannot be read stays as well, and is not shown. */
        private fun leftBeside(texts: List<String?>): List<StoredMetadataValue> =
            texts.mapNotNull { it?.let(::cleaned) }.map { StoredMetadataValue(it, StoredValuePlace.OTHER_NAME, isReplaced = false) }

        /** As the tag reader shows it; null for nothing. */
        private fun cleaned(text: String): String? = text.trim().trimEnd('\u0000').trim().takeIf(String::isNotEmpty)

        /** The total in `3/12`, or null where [text] has none. */
        private fun totalIn(text: String): String? =
            if ('/' in text) text.substringAfter('/').trim().takeIf(String::isNotEmpty) else null
    }
}
