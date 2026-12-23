package io.github.rsgarrido.sazanami.architecture

import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Test

/**
 * A music file's tags are only changed by the journaled commit. The tag writer is reached through
 * one object, which is opened for writing only on a private copy: the two writers that own such
 * copies are the only ones that call `write()` on it, or that rewrite an ID3 tag or Vorbis comments in one.
 */
class MetadataWriteArchitectureTest {
    private val root = listOf(
        File("src/main/java/io/github/rsgarrido/sazanami"),
        File("app/src/main/java/io/github/rsgarrido/sazanami")
    ).first { it.isDirectory }

    private fun filesMatching(pattern: String): Set<String> {
        val expression = Regex(pattern)
        return root.walkTopDown()
            .filter { it.isFile && it.extension == "kt" && expression.containsMatchIn(it.readText()) }
            .map { it.relativeTo(root).invariantSeparatorsPath }
            .toSet()
    }

    @Test fun theTagWriterIsReachedThroughOneObject() {
        assertEquals(
            setOf("data/MetadataTagIO.kt"),
            filesMatching("""AudioFileIO\s*\.\s*(write|writeAs|delete)\b|\bMp4TagWriter\s*\(""")
        )
    }

    @Test fun wavFilesAreRebuiltOnlyInTheJournaledWritersPrivateCopy() {
        assertEquals(setOf("data/ArtworkMetadataFileWriter.kt"), filesMatching("""\bWavMetadataWriter\s*\.\s*write\("""))
    }

    @Test fun id3TagsAreRewrittenOnlyInTheJournaledWritersPrivateCopies() {
        assertEquals(
            setOf("data/ArtworkMetadataFileWriter.kt", "data/EmbeddedLyricsFileWriter.kt"),
            filesMatching("""\bId3FileWriter\s*\.\s*write\w+\(""")
        )
        assertEquals(
            setOf("data/Id3FileWriter.kt", "data/WavMetadataWriter.kt"),
            filesMatching("""\bIffFileRebuilder\s*\.\s*rebuild\(""")
        )
    }

    @Test fun vorbisCommentsAreRewrittenOnlyInTheJournaledWritersPrivateCopies() {
        assertEquals(
            setOf("data/ArtworkMetadataFileWriter.kt", "data/EmbeddedLyricsFileWriter.kt"),
            filesMatching("""\bFlacFileWriter\s*\.\s*write\(""")
        )
        assertEquals(setOf("data/ArtworkMetadataFileWriter.kt"), filesMatching("""\bOggVorbisFileWriter\s*\.\s*write\("""))
    }

    @Test fun onlyTheJournaledWritersWriteAnOpenedTag() {
        assertEquals(
            setOf("data/ArtworkMetadataFileWriter.kt", "data/EmbeddedLyricsFileWriter.kt"),
            filesMatching("""\b(target|writeTarget)\s*\.\s*write\(\)|openForWrite\([^)]*\)\s*\.\s*write\(""")
        )
        // The editor opens tags as well, but only to read what an edit starts from.
        assertEquals(
            setOf("data/MetadataTagIO.kt", "data/ArtworkMetadataFileWriter.kt", "data/EmbeddedLyricsFileWriter.kt", "data/TagEditorRepository.kt"),
            filesMatching("""\bopenForWrite\(""")
        )
        val editor = File(root, "data/TagEditorRepository.kt").readText()
        assertEquals(
            "Every use in the editor reads the tag",
            Regex("""openForWrite\(\w+\)""").findAll(editor).count(),
            Regex("""openForWrite\(\w+\)\.tag\b""").findAll(editor).count()
        )
    }
}
