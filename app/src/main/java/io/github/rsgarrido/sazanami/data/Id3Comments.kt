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
 * language and description: the same comment may exist in several languages, and applications keep
 * their own values there (iTunes volume normalization and gapless playback, MediaMonkey and
 * MusicMatch fields). The tag library reads all of them as one field.
 *
 * The comment is the first frame without a description that has text, with any other such frame in
 * its language; without one, it is the first described frame that is not an application's. Editing
 * the comment leaves every other frame as it is.
 */
internal object Id3Comments {
    private val APPLICATION_PREFIXES = listOf("iTun", "Songs-DB", "MusicMatch")

    /** One comment frame, as far as choosing among them needs. */
    class Candidate(val language: String, val description: String, val text: String)

    /** The positions in [candidates], which are in the order the tag stores them, that make up the comment. */
    fun chosen(candidates: List<Candidate>): List<Int> {
        val undescribed = candidates.indices.filter { candidates[it].description.isBlank() }
        if (undescribed.isEmpty()) {
            return candidates.indices.filterNot { isApplications(candidates[it].description) }.take(1)
        }
        val shown = undescribed.firstOrNull { candidates[it].text.isNotBlank() } ?: undescribed.first()
        return undescribed.filter { candidates[it].language.equals(candidates[shown].language, ignoreCase = true) }
    }

    /** The frames of [tag] that make up its comment, as stored in it. */
    fun of(tag: AbstractID3v2Tag): List<TagField> {
        val frames = tag.getFields(FieldKey.COMMENT).toList()
        return chosen(frames.map(::candidate)).map(frames::get)
    }

    fun textOf(tag: AbstractID3v2Tag): List<String> = of(tag).map(::text)

    fun isCommentFrame(field: TagField): Boolean = (field as? AbstractID3v2Frame)?.body is FrameBodyCOMM

    private fun candidate(field: TagField): Candidate {
        val body = (field as? AbstractID3v2Frame)?.body as? FrameBodyCOMM
        return Candidate(body?.language.orEmpty(), body?.description.orEmpty(), text(field).trimEnd('\u0000'))
    }

    private fun text(field: TagField): String = (field as? TagTextField)?.content.orEmpty()

    private fun isApplications(description: String): Boolean =
        APPLICATION_PREFIXES.any { description.startsWith(it, ignoreCase = true) }
}
