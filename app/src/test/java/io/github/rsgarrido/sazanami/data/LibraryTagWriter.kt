package io.github.rsgarrido.sazanami.data

import java.io.File
import org.jaudiotagger.audio.AudioFileIO
import org.jaudiotagger.tag.Tag

/** Writes [file]'s tag with the tag library, as another application might and the app itself never does. */
internal class LibraryTagWriter(file: File) {
    private val audioFile = AudioFileIO.read(file)
    val tag: Tag = audioFile.tagOrCreateAndSetDefault

    fun write() = AudioFileIO.write(audioFile)
}
