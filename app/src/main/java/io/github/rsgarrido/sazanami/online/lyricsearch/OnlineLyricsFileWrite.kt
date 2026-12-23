package io.github.rsgarrido.sazanami.online.lyricsearch

import android.content.Context
import io.github.rsgarrido.sazanami.data.EmbeddedLyricsFileFormat
import io.github.rsgarrido.sazanami.data.EmbeddedLyricsFileRevision
import io.github.rsgarrido.sazanami.data.EmbeddedLyricsFileWriter
import io.github.rsgarrido.sazanami.data.EmbeddedLyricsInspection
import io.github.rsgarrido.sazanami.data.EmbeddedLyricsTargetIdentity
import io.github.rsgarrido.sazanami.data.EmbeddedLyricsWriteGuard
import io.github.rsgarrido.sazanami.data.EmbeddedLyricsWriteProblem
import io.github.rsgarrido.sazanami.data.EmbeddedLyricsWriteResult
import io.github.rsgarrido.sazanami.data.PlaybackFileUsage
import io.github.rsgarrido.sazanami.data.Song
import io.github.rsgarrido.sazanami.data.scanBatchMetadataFiles
import io.github.rsgarrido.sazanami.lyrics.LyricsOverrideStore
import io.github.rsgarrido.sazanami.lyrics.SongLyricsIdentity
import io.github.rsgarrido.sazanami.online.lyrics.OnlineLyricsProvenance
import io.github.rsgarrido.sazanami.recovery.fileWriteWorkRoot
import java.io.File
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/** Whether the session's target can be offered "Write to music file", from its file name alone. */
enum class OnlineLyricsFileWriteSupport {
    /** File writing is not composed here; the action is not shown. */
    UNAVAILABLE,
    /** The action is shown disabled, with the reason. */
    UNSUPPORTED_FORMAT,
    /**
     * A playback-bound (Now Playing) session: its target is the loaded track, whose file the
     * player may hold, so the action is shown disabled with the explanation.
     */
    IN_USE,
    /** Offered; the file itself is still inspected before anything is confirmed. */
    SUPPORTED
}

/** Why lyrics were not written. In every case the music file was left unmodified. */
enum class OnlineLyricsFileWriteProblem {
    /** No validated document is selected (still preparing, instrumental, unavailable or invalid). */
    NOT_WRITABLE,
    /** The confirmation is not the current one, or its selection, session or file changed. */
    STALE_CONFIRMATION,
    /** The search that produced the selection is no longer authorized. */
    NOT_AUTHORIZED,
    /** The user declined or cancelled the system's permission request. */
    PERMISSION_DENIED,
    UNSUPPORTED_FORMAT,
    /** The file is certainly another format than its extension names. */
    EXTENSION_MISMATCH,
    UNREADABLE_METADATA,
    /** An embedded picture, or a part of the tag that could hold one, can't be read and could be lost. */
    UNREADABLE_PICTURE,
    UNSUPPORTED_EXISTING_LYRICS,
    AMBIGUOUS_EXISTING_LYRICS,
    FILE_UNAVAILABLE,
    FILE_CHANGED,
    PLAYBACK_CONFLICT,
    RECOVERY_PENDING,
    WRITE_IN_PROGRESS,
    CANCELLED,
    WRITE_FAILED,
    VERIFICATION_FAILED;

    internal companion object {
        fun of(problem: EmbeddedLyricsWriteProblem): OnlineLyricsFileWriteProblem = when (problem) {
            EmbeddedLyricsWriteProblem.UNSUPPORTED_FORMAT -> UNSUPPORTED_FORMAT
            EmbeddedLyricsWriteProblem.EXTENSION_MISMATCH -> EXTENSION_MISMATCH
            EmbeddedLyricsWriteProblem.UNREADABLE_METADATA -> UNREADABLE_METADATA
            EmbeddedLyricsWriteProblem.UNREADABLE_PICTURE -> UNREADABLE_PICTURE
            EmbeddedLyricsWriteProblem.UNSUPPORTED_EXISTING_LYRICS -> UNSUPPORTED_EXISTING_LYRICS
            EmbeddedLyricsWriteProblem.AMBIGUOUS_EXISTING_LYRICS -> AMBIGUOUS_EXISTING_LYRICS
            EmbeddedLyricsWriteProblem.FILE_UNAVAILABLE -> FILE_UNAVAILABLE
            EmbeddedLyricsWriteProblem.PERMISSION_DENIED -> PERMISSION_DENIED
            EmbeddedLyricsWriteProblem.FILE_CHANGED -> FILE_CHANGED
            EmbeddedLyricsWriteProblem.PLAYBACK_CONFLICT -> PLAYBACK_CONFLICT
            EmbeddedLyricsWriteProblem.RECOVERY_PENDING -> RECOVERY_PENDING
            EmbeddedLyricsWriteProblem.WRITE_IN_PROGRESS -> WRITE_IN_PROGRESS
            EmbeddedLyricsWriteProblem.CANCELLED -> CANCELLED
            EmbeddedLyricsWriteProblem.WRITE_FAILED -> WRITE_FAILED
            EmbeddedLyricsWriteProblem.VERIFICATION_FAILED -> VERIFICATION_FAILED
        }
    }
}

/**
 * Issued after the target file was inspected, before anything is written or any permission is
 * requested. It authorizes one write of exactly this selection (candidate, format and document)
 * into this session's target file, and only while the file still matches the inspected revision.
 */
class OnlineLyricsFileWriteConfirmation internal constructor(
    internal val id: Long,
    internal val sessionId: Long,
    internal val selectionId: Long,
    /** The session's local track; its file is resolved again through the library before writing. */
    val song: Song,
    val provenance: OnlineLyricsProvenance,
    /** Digest of the exact document that would be written. */
    val documentRevision: String,
    /** The file already holds embedded lyrics in the field that would be replaced. */
    val replacesEmbedded: Boolean,
    /** App-managed lyrics are shown for the song; writing the file leaves them as they are. */
    val appManagedShown: Boolean,
    /** The document is made-up text from a debug build's synthetic source. */
    val synthetic: Boolean,
    internal val revision: EmbeddedLyricsFileRevision
) {
    override fun toString(): String = "OnlineLyricsFileWriteConfirmation($id, $provenance, replaces=$replacesEmbedded)"
}

/**
 * The confirmed write waiting for the platform's permission to modify [song]'s file. Only the
 * permission result reported with this [id] can start it; a later or earlier result is ignored.
 */
class OnlineLyricsFileWriteAuthorization internal constructor(val id: Long, val song: Song) {
    override fun toString(): String = "OnlineLyricsFileWriteAuthorization($id)"
}

/** Where the lyrics the app shows for the track come from, by the existing precedence. */
enum class OnlineLyricsDisplayedSource { APP_MANAGED, EXTERNAL_FILE, EMBEDDED, UNKNOWN }

/** Identifies the app-managed override, as it was when offered, that a removal may delete. */
class OnlineLyricsOverrideRemovalOffer internal constructor(
    internal val sessionId: Long,
    internal val overrideId: String,
    internal val overrideRevision: String,
    internal val epoch: String
) {
    override fun toString(): String = "OnlineLyricsOverrideRemovalOffer($overrideId)"
}

/** The app-managed override after a verified write; it is only ever removed on request. */
sealed class OnlineLyricsOverrideRemoval {
    /** No app-managed override is shown for the track. */
    data object NotApplicable : OnlineLyricsOverrideRemoval()

    /** An override is shown, but it is not the document just written; it is left untouched. */
    data object Differs : OnlineLyricsOverrideRemoval()

    /** The shown override is the document just written, so it may be removed on request. */
    class Offered internal constructor(val offer: OnlineLyricsOverrideRemovalOffer) : OnlineLyricsOverrideRemoval()

    data object Removing : OnlineLyricsOverrideRemoval()

    class Removed internal constructor(val displayed: OnlineLyricsDisplayedSource) : OnlineLyricsOverrideRemoval()

    /** Not removed; [changed] when the override changed (or a backup was restored) since the offer. */
    class NotRemoved internal constructor(val changed: Boolean) : OnlineLyricsOverrideRemoval()
}

/** A verified write, with what the app shows afterwards; that need not be the embedded lyrics. */
class OnlineLyricsFileWritten internal constructor(
    /** False when the file already held exactly this document, so nothing was written. */
    val changed: Boolean,
    val replacedEmbedded: Boolean,
    val displayed: OnlineLyricsDisplayedSource,
    val removal: OnlineLyricsOverrideRemoval
) {
    internal fun with(removal: OnlineLyricsOverrideRemoval) = OnlineLyricsFileWritten(changed, replacedEmbedded, displayed, removal)

    override fun toString(): String = "OnlineLyricsFileWritten(changed=$changed, $displayed, $removal)"
}

sealed class OnlineLyricsFileWriteStatus {
    data object Idle : OnlineLyricsFileWriteStatus()

    /** Inspecting the file before asking for confirmation; nothing is written. */
    data object Checking : OnlineLyricsFileWriteStatus()

    class ConfirmationRequired internal constructor(val confirmation: OnlineLyricsFileWriteConfirmation) : OnlineLyricsFileWriteStatus()

    class AwaitingPermission internal constructor(val authorization: OnlineLyricsFileWriteAuthorization) : OnlineLyricsFileWriteStatus()

    /** Preparing and verifying a private copy, then writing; cancellation works until the commit boundary. */
    data object Writing : OnlineLyricsFileWriteStatus()

    /** Verified in the music file. Reported even if the selection changed after the commit boundary. */
    class Written internal constructor(val written: OnlineLyricsFileWritten) : OnlineLyricsFileWriteStatus()

    /** The music file was not modified. */
    class NotWritten internal constructor(val problem: OnlineLyricsFileWriteProblem) : OnlineLyricsFileWriteStatus()

    /** Writing began but failed or did not verify; the original bytes were restored and verified. */
    class Restored internal constructor(val verificationFailed: Boolean) : OnlineLyricsFileWriteStatus()

    /** The music file could not be restored after a failed write and may be damaged. */
    data object RecoveryFailed : OnlineLyricsFileWriteStatus()
}

/**
 * Told when a write that modified, or may have modified, a music file has settled: a verified
 * change ([OnlineLyricsFileWriteStatus.Written] with `changed`), a restored original
 * ([OnlineLyricsFileWriteStatus.Restored]) or a failed restoration
 * ([OnlineLyricsFileWriteStatus.RecoveryFailed]). It is called whether or not the session that
 * started the write is still open, so what must follow the change (offering recovery, refreshing
 * the library) never depends on that session's dialog still being shown. Called on the
 * controller's scope, once per write, after the MediaStore rescan of a verified change; it must
 * not block.
 */
internal fun interface OnlineLyricsFileWriteFollowUp {
    fun onFileWriteSettled(song: Song, outcome: OnlineLyricsFileWriteStatus)

    companion object {
        val NONE = OnlineLyricsFileWriteFollowUp { _, _ -> }
    }
}

/**
 * Writes into the session target's own music file. The file is always the one the local library
 * resolves for the target's identity; nothing a provider returns can name a path or URI.
 */
internal interface OnlineLyricsFileWriting {
    /** From the file name alone; does no I/O. */
    fun support(song: Song): OnlineLyricsFileWriteSupport

    suspend fun inspect(target: SongLyricsIdentity, song: Song, synchronized: Boolean): EmbeddedLyricsInspection

    suspend fun write(
        target: SongLyricsIdentity,
        song: Song,
        text: String,
        synchronized: Boolean,
        expected: EmbeddedLyricsFileRevision,
        guard: EmbeddedLyricsWriteGuard
    ): EmbeddedLyricsWriteResult

    /** Asks MediaStore to rescan the file after a verified change. */
    suspend fun publish(song: Song)

    object Unavailable : OnlineLyricsFileWriting {
        override fun support(song: Song) = OnlineLyricsFileWriteSupport.UNAVAILABLE

        override suspend fun inspect(target: SongLyricsIdentity, song: Song, synchronized: Boolean): EmbeddedLyricsInspection =
            EmbeddedLyricsInspection.NotWritable(EmbeddedLyricsWriteProblem.UNSUPPORTED_FORMAT)

        override suspend fun write(
            target: SongLyricsIdentity,
            song: Song,
            text: String,
            synchronized: Boolean,
            expected: EmbeddedLyricsFileRevision,
            guard: EmbeddedLyricsWriteGuard
        ): EmbeddedLyricsWriteResult = EmbeddedLyricsWriteResult.NotWritten(EmbeddedLyricsWriteProblem.UNSUPPORTED_FORMAT)

        override suspend fun publish(song: Song) = Unit
    }
}

/**
 * Resolves the target through the lyrics override store's library catalog (the resolver a commit
 * uses) and writes with [EmbeddedLyricsFileWriter], whose private work files live in
 * no-backup app storage, never in the music library.
 */
internal class AndroidOnlineLyricsFileWriting(
    private val context: Context,
    private val overrides: LyricsOverrideStore,
    private val playbackUsage: PlaybackFileUsage = PlaybackFileUsage.shared,
    private val writer: EmbeddedLyricsFileWriter = EmbeddedLyricsFileWriter(fileWriteWorkRoot(context), playback = playbackUsage),
    private val io: CoroutineDispatcher = Dispatchers.IO
) : OnlineLyricsFileWriting {
    override fun support(song: Song): OnlineLyricsFileWriteSupport =
        if (EmbeddedLyricsFileFormat.forExtension(File(song.filePath.ifBlank { song.displayName }).extension) != null) {
            OnlineLyricsFileWriteSupport.SUPPORTED
        } else {
            OnlineLyricsFileWriteSupport.UNSUPPORTED_FORMAT
        }

    override suspend fun inspect(target: SongLyricsIdentity, song: Song, synchronized: Boolean): EmbeddedLyricsInspection =
        withContext(io) {
            val file = resolve(target, song)
                ?: return@withContext EmbeddedLyricsInspection.NotWritable(EmbeddedLyricsWriteProblem.FILE_UNAVAILABLE)
            if (playbackUsage.isHeld(PlaybackFileUsage.keys(song.uri.toString(), file))) {
                return@withContext EmbeddedLyricsInspection.NotWritable(EmbeddedLyricsWriteProblem.PLAYBACK_CONFLICT)
            }
            writer.inspect(file, synchronized)
        }

    override suspend fun write(
        target: SongLyricsIdentity,
        song: Song,
        text: String,
        synchronized: Boolean,
        expected: EmbeddedLyricsFileRevision,
        guard: EmbeddedLyricsWriteGuard
    ): EmbeddedLyricsWriteResult = withContext(io) {
        val file = resolve(target, song)
            ?: return@withContext EmbeddedLyricsWriteResult.NotWritten(EmbeddedLyricsWriteProblem.FILE_UNAVAILABLE)
        // Recorded in the write's journal, so an interrupted commit's target can be verified again.
        val identity = EmbeddedLyricsTargetIdentity(song.uri.toString(), target.trackKey, song.displayName.ifBlank { file.name })
        writer.write(file, text, synchronized, expected, guard, identity)
    }

    override suspend fun publish(song: Song) {
        scanBatchMetadataFiles(context, listOf(song))
    }

    /** The target's file only if the library still resolves the target to this very song. */
    private fun resolve(target: SongLyricsIdentity, song: Song): File? {
        val current = overrides.resolveCurrent(target) ?: return null
        if (current.filePath.isBlank() || current.filePath != song.filePath || current.uri != song.uri) return null
        return File(current.filePath)
    }
}
