package io.github.rsgarrido.sazanami.architecture

import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Test

/**
 * A music file's tags are only changed by the journaled commit. The tag library reads files and never
 * writes one; an ID3 tag, Vorbis comments or MP4 items are rewritten only in a private copy, by the two
 * writers that own such copies.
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

    @Test fun theTagLibraryNeverWritesAFile() {
        assertEquals(
            emptySet<String>(),
            filesMatching("""AudioFileIO\s*\.\s*(write|writeAs|delete)\b|\bMp4TagWriter\b|\.audio\.\w+\.\w*(TagWriter|FileWriter)\b""")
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

    @Test fun mp4ItemsAreRewrittenOnlyInTheJournaledWritersPrivateCopies() {
        assertEquals(
            setOf("data/ArtworkMetadataFileWriter.kt", "data/EmbeddedLyricsFileWriter.kt"),
            filesMatching("""\bMp4FileWriter\s*\.\s*write\(""")
        )
    }
}
