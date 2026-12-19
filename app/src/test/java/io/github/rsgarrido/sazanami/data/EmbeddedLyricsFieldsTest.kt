package io.github.rsgarrido.sazanami.data

import org.jaudiotagger.tag.FieldKey
import org.jaudiotagger.tag.flac.FlacTag
import org.jaudiotagger.tag.id3.ID3v1Tag
import org.jaudiotagger.tag.id3.ID3v22Tag
import org.jaudiotagger.tag.id3.ID3v23Frame
import org.jaudiotagger.tag.id3.ID3v23Tag
import org.jaudiotagger.tag.id3.ID3v24Frame
import org.jaudiotagger.tag.id3.ID3v24Tag
import org.jaudiotagger.tag.id3.framebody.FrameBodySYLT
import org.jaudiotagger.tag.id3.framebody.FrameBodyUSLT
import org.jaudiotagger.tag.id3.valuepair.TextEncoding
import org.jaudiotagger.tag.mp4.Mp4Tag
import org.jaudiotagger.tag.vorbiscomment.VorbisCommentTag
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/** The replacement policy on in-memory tags: which single field receives lyrics, or why none. */
class EmbeddedLyricsFieldsTest {
    private val mp3 = EmbeddedLyricsFileFormat.MP3
    private val flac = EmbeddedLyricsFileFormat.FLAC
    private val mp4 = EmbeddedLyricsFileFormat.MP4

    private fun ready(plan: EmbeddedLyricsFieldPlan) = plan as EmbeddedLyricsFieldPlan.Ready

    private fun problem(plan: EmbeddedLyricsFieldPlan) = (plan as EmbeddedLyricsFieldPlan.Rejected).problem

    private fun ID3v24Tag.uslt(language: String, description: String, text: String) = apply {
        addField(ID3v24Frame("USLT").also { it.body = FrameBodyUSLT(TextEncoding.UTF_8, language, description, text) })
    }

    @Test fun id3WithoutLyricsCreatesAnUndescribedUnknownLanguageFrame() {
        for (tag in listOf(null, ID3v1Tag(), ID3v23Tag(), ID3v24Tag())) {
            val plan = ready(EmbeddedLyricsFields.plan(tag, mp3, synchronized = true))
            assertEquals(EmbeddedLyricsField.Id3Uslt(EmbeddedLyricsFields.UNKNOWN_LANGUAGE, "", false), plan.field)
            assertNull(plan.existingText)
        }
    }

    @Test fun aSingleId3FrameIsReplacedKeepingItsIdentifiers() {
        val plan = ready(EmbeddedLyricsFields.plan(ID3v24Tag().uslt("eng", "Lyrics", "Old"), mp3, false))
        assertEquals(EmbeddedLyricsField.Id3Uslt("eng", "Lyrics", true), plan.field)
        assertEquals("Old", plan.existingText)
    }

    @Test fun amongSeveralId3FramesOnlyTheNeutralOneIsChosen() {
        for (neutral in listOf("XXX", "und", "")) {
            val tag = ID3v24Tag().uslt("jpn", "", "日本語").uslt(neutral, "", "Default")
            val plan = ready(EmbeddedLyricsFields.plan(tag, mp3, false))
            assertEquals(neutral, (plan.field as EmbeddedLyricsField.Id3Uslt).language.trim())
            assertEquals("Default", plan.existingText)
        }
        val described = ID3v24Tag().uslt("jpn", "", "A").uslt("XXX", "Karaoke", "B")
        assertEquals(EmbeddedLyricsWriteProblem.AMBIGUOUS_EXISTING_LYRICS, problem(EmbeddedLyricsFields.plan(described, mp3, false)))
        val twoNeutral = ID3v24Tag().uslt("XXX", "", "A").uslt("und", "", "B")
        assertEquals(EmbeddedLyricsWriteProblem.AMBIGUOUS_EXISTING_LYRICS, problem(EmbeddedLyricsFields.plan(twoNeutral, mp3, false)))
    }

    @Test fun timedLyricsAndOldId3VersionsAreNotWritten() {
        val sylt = ID3v24Tag().apply {
            addField(ID3v24Frame("SYLT").also { it.body = FrameBodySYLT(0, "eng", 2, 1, "", byteArrayOf(65, 0, 0, 0, 0, 1)) })
        }
        assertEquals(EmbeddedLyricsWriteProblem.UNSUPPORTED_EXISTING_LYRICS, problem(EmbeddedLyricsFields.plan(sylt, mp3, false)))
        assertEquals(EmbeddedLyricsWriteProblem.UNSUPPORTED_FORMAT, problem(EmbeddedLyricsFields.plan(ID3v22Tag(), mp3, false)))
    }

    @Test fun vorbisCommentsUseLyricsAndNeverPutTimedTextInUnsyncedLyrics() {
        fun flacTag(vararg comments: Pair<String, String>) = FlacTag(VorbisCommentTag.createNewTag().apply {
            comments.forEach { (key, value) -> addField(createField(key, value)) }
        }, mutableListOf())

        assertEquals(EmbeddedLyricsField.VorbisComment("LYRICS", false), ready(EmbeddedLyricsFields.plan(flacTag(), flac, true)).field)
        assertEquals(EmbeddedLyricsField.VorbisComment("LYRICS", true),
            ready(EmbeddedLyricsFields.plan(flacTag("LYRICS" to "Old"), flac, true)).field)
        assertEquals(EmbeddedLyricsField.VorbisComment("UNSYNCEDLYRICS", true),
            ready(EmbeddedLyricsFields.plan(flacTag("UNSYNCEDLYRICS" to "Old"), flac, false)).field)
        assertEquals(EmbeddedLyricsWriteProblem.UNSUPPORTED_EXISTING_LYRICS,
            problem(EmbeddedLyricsFields.plan(flacTag("UNSYNCEDLYRICS" to "Old"), flac, true)))
        assertEquals(EmbeddedLyricsWriteProblem.AMBIGUOUS_EXISTING_LYRICS,
            problem(EmbeddedLyricsFields.plan(flacTag("LYRICS" to "A", "LYRICS" to "B"), flac, false)))
        assertEquals(EmbeddedLyricsWriteProblem.UNREADABLE_METADATA, problem(EmbeddedLyricsFields.plan(null, flac, false)))
    }

    @Test fun mp4UsesItsSingleLyricsAtom() {
        assertEquals(EmbeddedLyricsField.Mp4Lyrics(false), ready(EmbeddedLyricsFields.plan(Mp4Tag(), mp4, false)).field)
        val one = Mp4Tag().apply { setField(FieldKey.LYRICS, "Old") }
        assertEquals("Old", ready(EmbeddedLyricsFields.plan(one, mp4, false)).existingText)
        val two = Mp4Tag().apply { setField(FieldKey.LYRICS, "A"); addField(FieldKey.LYRICS, "B") }
        assertEquals(EmbeddedLyricsWriteProblem.AMBIGUOUS_EXISTING_LYRICS, problem(EmbeddedLyricsFields.plan(two, mp4, false)))
    }

    @Test fun applyingChangesOnlyTheChosenFieldAndUsesUnicode() {
        val tag = ID3v24Tag().uslt("jpn", "", "日本語").uslt("XXX", "", "Old")
        val field = ready(EmbeddedLyricsFields.plan(tag, mp3, false)).field
        EmbeddedLyricsFields.apply(tag, field, "新しい歌詞")
        assertEquals("新しい歌詞", EmbeddedLyricsFields.textOf(tag, field))
        assertEquals("日本語", EmbeddedLyricsFields.textOf(tag, EmbeddedLyricsField.Id3Uslt("jpn", "", true)))

        val v23 = ID3v23Tag()
        val created = ready(EmbeddedLyricsFields.plan(v23, mp3, false)).field
        EmbeddedLyricsFields.apply(v23, created, "Ünïcode")
        val frame = v23.getFields(FieldKey.LYRICS).single() as ID3v23Frame
        assertEquals(TextEncoding.UTF_16, (frame.body as FrameBodyUSLT).textEncoding)
        assertEquals("Ünïcode", EmbeddedLyricsFields.textOf(v23, created))
    }
}
