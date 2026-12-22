package io.github.rsgarrido.sazanami.data

import org.jaudiotagger.tag.FieldKey
import org.jaudiotagger.tag.Tag
import org.jaudiotagger.tag.TagField
import org.jaudiotagger.tag.TagTextField
import org.jaudiotagger.tag.id3.AbstractID3v2Frame
import org.jaudiotagger.tag.id3.AbstractID3v2Tag
import org.jaudiotagger.tag.id3.Id3SupportingTag
import org.jaudiotagger.tag.id3.framebody.FrameBodyCOMM

/** The ID3v2 tag this tag is or holds (in WAV and AIFF); null for every other kind of tag. */
internal fun Tag.id3v2TagOrNull(): AbstractID3v2Tag? =
    this as? AbstractID3v2Tag ?: (this as? Id3SupportingTag)?.getID3Tag()

/**
 * Which ID3v2 comment frame is the song's comment. A tag may hold several, told apart by their
 * description: applications keep their own values there (iTunes volume normalization and gapless
 * playback, MediaMonkey fields), and the tag library reads, replaces and deletes all of them as
 * one field. The comment is the frame without a description, otherwise the first described one that
 * is not an application's; editing the comment leaves every other frame as it is.
 */
internal object Id3Comments {
    private val APPLICATION_PREFIXES = listOf("iTun", "Songs-DB")

    /** The frames of [tag] that make up its comment, as stored in it. */
    fun of(tag: AbstractID3v2Tag): List<TagField> {
        val frames = tag.getFields(FieldKey.COMMENT).toList()
        return frames.filter { description(it).isBlank() }.ifEmpty {
            frames.filterNot(::isApplications).take(1)
        }
    }

    fun textOf(tag: AbstractID3v2Tag): List<String> = of(tag).map { (it as? TagTextField)?.content.orEmpty() }

    /** Replaces the comment of [tag] with [text]; null removes it. */
    fun set(tag: AbstractID3v2Tag, text: String?) {
        val replaced = of(tag)
        val kept = tag.getFields(FieldKey.COMMENT).filter { field -> replaced.none { it === field } }
        tag.deleteField(FieldKey.COMMENT)
        if (text != null) tag.setField(FieldKey.COMMENT, text)
        kept.forEach { tag.addField(it) }
    }

    fun isCommentFrame(field: TagField): Boolean = (field as? AbstractID3v2Frame)?.body is FrameBodyCOMM

    private fun isApplications(field: TagField): Boolean =
        APPLICATION_PREFIXES.any { description(field).startsWith(it, ignoreCase = true) }

    private fun description(field: TagField): String =
        ((field as? AbstractID3v2Frame)?.body as? FrameBodyCOMM)?.description.orEmpty()
}
