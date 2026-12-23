package io.github.rsgarrido.sazanami.data

import java.io.File
import java.security.MessageDigest
import org.jaudiotagger.tag.Tag

/**
 * The audio file an editor read its values from, so that its edits are written to that file or to none.
 *
 * [revision] was taken before anything was read. A file can be changed without that showing it, so what
 * its tag holds is compared as well, on the private copy a write makes anyway ([describes]): the music
 * file is never read in full just for this. Together they say that nothing known of the file changed.
 * Only [contentSha256] identifies every byte: without it, a change of nothing but the audio that keeps
 * the size and the modification time is noticed by [AudioFileRevision.changedNanos] alone, where known.
 */
data class AudioFileBaseline(
    val revision: AudioFileRevision,
    /**
     * Identifies the embedded text as read, with every stored value and not only those that are shown
     * ([StoredMetadataText.digest]); null when it was not reviewed.
     */
    val metadataDigest: String? = null,
    /** The exact content, known only for a file this app wrote and verified itself. */
    val contentSha256: String? = null,
    /** [embeddedPicturesDigest] of the embedded pictures as read; null when they were not reviewed. */
    val picturesDigest: String? = null
)

/** What an editor shows of a track, with the file it was read from; no [baseline] when there was no file. */
data class ReviewedSongTags(
    val tags: EditableSongTags,
    val baseline: AudioFileBaseline?
)

/** What one read of a file's tag found: its values, null when it could not be read, and what identifies them. */
internal class EmbeddedTagContents private constructor(
    val metadata: EmbeddedMetadataReadResult?,
    /** Everything the file stores for its fields; null when that is not known. */
    val stored: StoredMetadataText?,
    private val textDigest: String,
    private val picturesDigest: String
) {
    /** The file with [revision], which was taken before the tag was read, as holding this. */
    fun baseline(revision: AudioFileRevision) =
        AudioFileBaseline(revision, metadataDigest = textDigest, picturesDigest = picturesDigest)

    fun isWhat(baseline: AudioFileBaseline): Boolean =
        (baseline.metadataDigest == null || baseline.metadataDigest == textDigest) &&
            (baseline.picturesDigest == null || baseline.picturesDigest == picturesDigest)

    companion object {
        fun read(file: File): EmbeddedTagContents = of(file) { MetadataTagIO.readTag(file) }

        /** What [tag], as just read from [file], holds. */
        fun of(tag: Tag?, file: File): EmbeddedTagContents = of(file) { tag }

        private fun of(file: File, readTag: () -> Tag?): EmbeddedTagContents = try {
            val tag = readTag()
            val metadata = EmbeddedMetadataReader().interpret(tag, file)
            val stored = StoredMetadataText.read(file)
            val textDigest = digestOf(listOf(listOf(embeddedTextDigest(metadata.metadata)), listOf(stored?.digest ?: NOT_LISTED_CONTENT)))
            EmbeddedTagContents(metadata, stored, textDigest, embeddedPicturesDigest(tag))
        } catch (_: Exception) {
            unreadable()
        } catch (_: LinkageError) {
            unreadable()
        }

        private fun unreadable() = EmbeddedTagContents(null, null, UNREADABLE_CONTENT, UNREADABLE_CONTENT)
    }
}

/** Whether [copy], a complete copy with the digest [copySha256], holds what was reviewed. */
internal fun AudioFileBaseline.describes(copy: File, copySha256: String): Boolean =
    (contentSha256 == null || contentSha256 == copySha256) &&
        ((metadataDigest == null && picturesDigest == null) || EmbeddedTagContents.read(copy).isWhat(this))

/** Whether nothing known of the files the two were taken of differs. */
internal fun AudioFileBaseline.agreesWith(other: AudioFileBaseline): Boolean {
    fun same(one: String?, another: String?) = one == null || another == null || one == another
    return revision.agreesWith(other.revision) && same(metadataDigest, other.metadataDigest) &&
        same(picturesDigest, other.picturesDigest) && same(contentSha256, other.contentSha256)
}

/**
 * This baseline after a write of this app left the file as [settled]. The text that was reviewed is
 * still what the file has to hold: a write that keeps it (of a picture) does not vouch for a change
 * of it that nobody noticed before. The pictures are those the write left.
 */
internal fun AudioFileBaseline.after(settled: AudioFileBaseline): AudioFileBaseline =
    copy(revision = settled.revision, contentSha256 = settled.contentSha256, picturesDigest = settled.picturesDigest)

/**
 * The file a finished write left behind: its state, and the digest of the bytes that were verified in
 * it. Its change time is left out: some shared storage settles that only some time after a write, and
 * the exact content says more.
 */
internal fun settledBaseline(file: File, contentSha256: String): AudioFileBaseline? =
    AudioFileRevision.of(file)?.let { AudioFileBaseline(it.copy(changedNanos = null), contentSha256 = contentSha256) }

/** Identifies the text values of [metadata], which are those that are shown. */
internal fun embeddedTextDigest(metadata: AudioMetadata): String = with(metadata) {
    digestOf(
        listOf(
            listOfNotNull(title), artists, listOfNotNull(album), albumArtists,
            listOfNotNull(trackNumber), listOfNotNull(trackTotal), listOfNotNull(discNumber), listOfNotNull(discTotal),
            listOfNotNull(date), genres, composers, listOfNotNull(comment),
            listOfNotNull(publisher), listOfNotNull(copyright), listOfNotNull(bpm)
        )
    )
}

/** Identifies every picture of [tag] in order: its type, descriptions and exact content. The tag reader holds them already. */
internal fun embeddedPicturesDigest(tag: Tag?): String =
    digestOf(listOf(tag?.let(EmbeddedPictureInventory::list).orEmpty().map { "${it.signature}|${it.mimeType}" }))

/** Identifies [groups] and what is in each, in order. */
internal fun digestOf(groups: List<List<String>>): String {
    val digest = MessageDigest.getInstance("SHA-256")
    // Every value with its length, so that different values never read the same in a row.
    groups.forEach { values ->
        digest.update("${values.size};".toByteArray())
        values.forEach { value ->
            val bytes = value.toByteArray()
            digest.update("${bytes.size}:".toByteArray())
            digest.update(bytes)
        }
    }
    return EmbeddedLyricsFileDigests.hex(digest.digest())
}

/** For a tag that could not be read. */
private const val UNREADABLE_CONTENT = "unreadable"

/** For a tag of which only what the tag library reads is known. */
private const val NOT_LISTED_CONTENT = "not listed"
