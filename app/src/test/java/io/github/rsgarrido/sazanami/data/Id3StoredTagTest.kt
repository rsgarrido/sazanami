package io.github.rsgarrido.sazanami.data

import org.jaudiotagger.tag.FieldKey
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Test

/** ID3v2 tags as bytes: what is read from them, what is refused, and what an edit makes of them. */
class Id3StoredTagTest {
    private fun ascii(text: String) = text.toByteArray(Charsets.ISO_8859_1)

    /** A tag of [version] holding [body], with a size that does not need more than 14 bits. */
    private fun tag(version: Int, body: ByteArray, flags: Int = 0, revision: Int = 0) =
        ascii("ID3") + byteArrayOf(version.toByte(), revision.toByte(), flags.toByte(), 0, 0, (body.size shr 7).toByte(), (body.size and 0x7f).toByte()) + body

    private fun frame(id: String, content: ByteArray, format: Int = 0) =
        ascii(id) + byteArrayOf(0, 0, 0, content.size.toByte(), 0, format.toByte()) + content

    private fun text(id: String, value: String) = Id3StoredFrame(id, 0, 0, byteArrayOf(0) + ascii(value))

    private fun texts(tag: Id3StoredTag?) = tag!!.frames.map { it.id to Id3Text.firstValue(it.content) }

    private fun edited(tag: Id3StoredTag?, vararg edits: Pair<FieldKey, String?>) =
        Id3TagEdit(edits.associate { (key, value) -> key to MetadataTextEdit(listOfNotNull(value)) }).applyTo(tag)

    @Test fun aTagIsWrittenBackByteForByte() {
        listOf(0, 10, 300).forEach { padding ->
            val bytes = tag(3, frame("PRIV", byteArrayOf(1, 2)) + frame("TIT3", ByteArray(0)) + ByteArray(padding), flags = 0x20)
            assertArrayEquals(bytes, Id3StoredTag.parse(bytes).toBytes(bytes.size))
        }
    }

    @Test fun aTagThatNoLongerFitsIsGivenNewPadding() {
        val bytes = tag(3, frame("PRIV", byteArrayOf(1, 2)) + ByteArray(3))
        val grown = Id3StoredTag.parse(bytes).toBytes(bytes.size)
        assertEquals(10 + 12 + 1024, grown.size)
        assertEquals(1, Id3StoredTag.parse(grown).frames.size)
    }

    @Test fun plainFrameSizesInVersion24AreReadOnlyWhereNoOthersFit() {
        val content = ByteArray(200) { 65 }
        // 200 is not a valid syncsafe size, and iTunes wrote it as it is.
        val parsed = Id3StoredTag.parse(tag(4, frame("PRIV", content) + frame("TPE1", byteArrayOf(0, 65)) + ByteArray(20)))
        assertEquals(listOf("PRIV", "TPE1"), parsed.frames.map { it.id })
        assertArrayEquals(content, parsed.frames.first().content)
        assertArrayEquals(content, Id3StoredTag.parse(parsed.toBytes(0)).frames.first().content)
    }

    @Test fun whatCannotBeWrittenBackIsRefused() {
        val frame = frame("PRIV", byteArrayOf(1, 2))
        mapOf(
            "extended header" to tag(3, byteArrayOf(0, 0, 0, 6, 0, 0, 0, 0, 0, 0) + frame, flags = 0x40),
            "footer" to tag(4, frame, flags = 0x10),
            "compressed v2.2 tag" to tag(2, ByteArray(20), flags = 0x40),
            "revision" to tag(3, frame, revision = 1),
            "version" to tag(5, frame),
            "invalid frame" to tag(3, frame + frame("@@@@", byteArrayOf(1))),
            "frame past the tag" to tag(3, frame.copyOf(11)),
            "data in the padding" to tag(3, frame + ByteArray(20) + byteArrayOf(1)),
            "truncated tag" to tag(3, frame).copyOf(15)
        ).forEach { (name, bytes) ->
            assertThrows(name, AudioContainerMismatchException::class.java) { Id3StoredTag.parse(bytes) }
        }
    }

    @Test fun newContentIsUnsynchronisedInAnUnsynchronisedVersion24Tag() {
        val content = byteArrayOf(0, 0xff.toByte(), 0xe0.toByte(), 0xff.toByte(), 0, 0xff.toByte())
        val tag = Id3StoredTag(4, 0x80, emptyList())
        val frame = tag.newFrame("APIC", content)
        assertEquals(3, frame.formatFlags)
        assertArrayEquals(
            byteArrayOf(0, 0, 0, 6, 0, 0xff.toByte(), 0, 0xe0.toByte(), 0xff.toByte(), 0, 0, 0xff.toByte(), 0), frame.content
        )
        assertArrayEquals(content, tag.plainContent(frame))
        assertEquals("Other tags store it as it is", 0, Id3StoredTag(4, 0, emptyList()).newFrame("APIC", content).formatFlags)
    }

    @Test fun compressedAndEncryptedContentIsNotInterpreted() {
        val v3 = Id3StoredTag(3, 0, emptyList())
        assertNull(v3.plainContent(Id3StoredFrame("COMM", 0, 0x80, ByteArray(9))))
        assertNull(v3.plainContent(Id3StoredFrame("COMM", 0, 0x40, ByteArray(9))))
        assertArrayEquals(byteArrayOf(2, 3), v3.plainContent(Id3StoredFrame("COMM", 0, 0x20, byteArrayOf(1, 2, 3))))
    }

    @Test fun anEditedDateReplacesEverySpellingButNotTheTime() {
        val tag = Id3StoredTag(3, 0, listOf(text("TIME", "1230"), text("TDAT", "0101"), text("TIT2", "Title"), text("TYER", "2020"), text("TDRC", "2020")))
        assertEquals(
            listOf("TIME" to "1230", "TYER" to "2021", "TDAT" to "0605", "TIT2" to "Title"),
            texts(edited(tag, FieldKey.YEAR to "2021-05-06"))
        )
        assertEquals(listOf("TIME" to "1230", "TIT2" to "Title"), texts(edited(tag, FieldKey.YEAR to null)))
    }

    @Test fun datesAVersionCannotHoldAreRefused() {
        mapOf(2 to listOf("2021-05", "2021-05-06"), 3 to listOf("2021-05", "2021-05-06T10", "21"), 4 to listOf("2021-5", "May 2021"))
            .forEach { (version, dates) ->
                dates.forEach { date ->
                    assertThrows("$version $date", MetadataValueNotStorableException::class.java) {
                        edited(Id3StoredTag(version, 0, emptyList()), FieldKey.YEAR to date)
                    }
                }
            }
    }

    @Test fun textThatHasNoExactEncodingIsRefused() {
        listOf("Ends\u0000early", "Unpaired \ud83c").forEach { value ->
            listOf(FieldKey.TITLE, FieldKey.COMMENT).forEach { key ->
                assertThrows(MetadataValueNotStorableException::class.java) { edited(Id3StoredTag(3, 0, emptyList()), key to value) }
            }
        }
    }

    @Test fun nothingIsStoredWhereThereIsNothingToStore() {
        assertNull(edited(null, FieldKey.TITLE to null))
        assertEquals(listOf("TIT2" to "Title"), texts(edited(null, FieldKey.TITLE to "Title")))
    }

    @Test fun commentsKeepTheirPartsInEveryEncoding() {
        listOf(2, 3, 4).forEach { version ->
            listOf("Plain" to "Text", "" to "\u6ce2", "\u6ce2" to "Text").forEach { (description, text) ->
                val parts = Id3Text.described(Id3Text.describedContent(ascii("eng"), description, text, version))!!
                assertEquals(listOf("eng", description, text), listOf(parts.languageCode, parts.description, parts.text))
            }
        }
    }
}
