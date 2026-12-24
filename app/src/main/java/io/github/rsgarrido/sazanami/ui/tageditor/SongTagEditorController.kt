package io.github.rsgarrido.sazanami.ui.tageditor

import android.net.Uri
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import io.github.rsgarrido.sazanami.data.EditableSongTags
import io.github.rsgarrido.sazanami.data.ReviewedSongTags
import io.github.rsgarrido.sazanami.data.Song
import io.github.rsgarrido.sazanami.data.TagEditorOutcome
import io.github.rsgarrido.sazanami.data.TagEditorResult
import io.github.rsgarrido.sazanami.data.after
import io.github.rsgarrido.sazanami.data.agreesWith
import io.github.rsgarrido.sazanami.data.membershipKey
import java.util.UUID
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** The one save an editor has in progress. Until it ended nothing else is done with the editor. */
internal sealed interface SongTagSave {
    val id: String

    /** The system is, or is about to be, asked for access to the file. Nothing was written. */
    data class AwaitingAccess(override val id: String, val wasRequested: Boolean = false) : SongTagSave

    /** The file is being written, or the library is reading it again. */
    data class Writing(override val id: String) : SongTagSave
}

/** The single-track editor: what was read, what was entered, and what is being done with it. */
@Immutable
internal data class SongTagEditorState(
    val id: String,
    val song: Song,
    /** Why the track cannot be edited at all. */
    val issue: TagEditorResult? = null,
    /** The values every edit is measured against, with the file they came from; null while they are read. */
    val reviewed: ReviewedSongTags? = null,
    val draft: EditableSongTags? = null,
    val artworkUri: Uri? = null,
    /** An image had been chosen and access to it is gone: it has to be chosen again. */
    val isArtworkChoiceLost: Boolean = false,
    val isAdvancedExpanded: Boolean = false,
    val isDiscardConfirmationVisible: Boolean = false,
    val save: SongTagSave? = null,
    /** The file is no longer the reviewed one. What was entered stays, and nothing is saved until it was reloaded. */
    val isStale: Boolean = false,
    /** Metadata found online was written to the file, and the values were read again since. */
    val isAppliedOnline: Boolean = false
) {
    val isSaving: Boolean get() = save != null
    val hasUnsavedText: Boolean get() = draft != null && draft != reviewed?.tags
    val hasUnsavedChanges: Boolean get() = hasUnsavedText || artworkUri != null

    /**
     * Whether what is shown is what that write left, with nothing to save or to lose: closing the
     * editor is all there is to do. Ends with the first change, and returns if it is taken back.
     */
    val showsAppliedMetadata: Boolean
        get() = isAppliedOnline && reviewed != null && issue == null && !hasUnsavedChanges && !isSaving && !isStale

    /** The track an image can be chosen for right now, if any. */
    val artworkOwner: String? get() = if (reviewed != null && !isSaving) song.membershipKey() else null
}

/** Something to tell the user once, wherever they are by then. */
@Immutable
internal data class SongTagEditorNotice(val id: String, val result: TagEditorResult)

/**
 * The saves the user decided on, and what to tell about them. Shared by the editors of a process, so
 * that a save goes on when the interface it was started from is closed, and the next one tells its result.
 */
internal class SongTagSaves(val scope: CoroutineScope) {
    /** Oldest first; each stays until [onShown]. */
    var notices by mutableStateOf<List<SongTagEditorNotice>>(emptyList())
        private set

    fun tell(notice: SongTagEditorNotice) {
        notices = notices + notice
    }

    fun onShown(id: String) {
        notices = notices.filterNot { it.id == id }
    }
}

/**
 * Owns the single-track editor for as long as the ViewModel lives, so that neither what was entered
 * nor a save and its result depends on a screen being composed. Used on the main thread only; its
 * state is snapshot state, as text fields need to see their own input at once.
 *
 * An editor is bound to the file its values were read from ([ReviewedSongTags]). Only [reload] reads
 * them again; besides that, only what a save of this editor itself verifiably left is accepted as the
 * reviewed file, which happens when the file's original had to be restored.
 */
internal class SongTagEditorController(
    private val scope: CoroutineScope,
    /** Reads a track's values and why it cannot be edited, if so. Blocking. */
    private val read: (Song) -> Pair<ReviewedSongTags, TagEditorResult?>,
    /** Writes what the tags change of the reviewed ones, with an image for the front cover, if any. Blocking. */
    private val write: (Song, EditableSongTags, Uri?, ReviewedSongTags) -> TagEditorResult,
    /** Brings the library in line with a finished save, whatever became of it; must not depend on the interface. */
    private val publish: suspend (Song, EditableSongTags, TagEditorResult) -> Unit,
    /** Whether the system has to be asked for access before each save. */
    private val asksForAccess: Boolean,
    private val saves: SongTagSaves = SongTagSaves(scope),
    private val ioDispatcher: CoroutineDispatcher = Dispatchers.IO,
    private val newId: () -> String = { UUID.randomUUID().toString() }
) {
    var state by mutableStateOf<SongTagEditorState?>(null)
        private set

    /** Oldest first; each stays until [onNoticeShown]. */
    val notices: List<SongTagEditorNotice> get() = saves.notices

    private var reading: Job? = null

    /** Whether an editor was open at any time: what an earlier process saved is then outdated. */
    private var wasUsed = false

    /** Opens [song]. False, and nothing changes, while an open editor has a save or unsaved changes. */
    fun open(song: Song): Boolean {
        if (state?.let { it.isSaving || it.hasUnsavedChanges } == true) return false
        begin(song)
        return true
    }

    /**
     * Reads the file's current values, as the user asked for after it changed. They replace the
     * reviewed ones and everything that was entered.
     */
    fun reload() {
        val current = state ?: return
        if (!current.isSaving) begin(current.song, current.isAdvancedExpanded)
    }

    /**
     * After something else than this editor wrote the file of [song], which is the track as the library
     * has it now: an open editor of it reads the file again. Anything entered stays as it is and is not
     * saved over that write; the user reloads it themselves. [isAppliedOnline] only for a verified write
     * of metadata found online.
     */
    fun follow(song: Song, isAppliedOnline: Boolean = false) {
        val current = state?.takeIf { it.song.membershipKey() == song.membershipKey() } ?: return
        when {
            // A save compares the file with the reviewed one itself.
            current.isSaving -> Unit
            current.hasUnsavedChanges -> state = current.copy(isStale = true)
            else -> begin(song, current.isAdvancedExpanded, isAppliedOnline)
        }
    }

    /**
     * A later attempt to write metadata found online to the file of [song] ended without a success: an
     * earlier one is not shown as its result.
     */
    fun forgetApplied(song: Song) {
        state?.takeIf { it.song.membershipKey() == song.membershipKey() }?.let { state = it.copy(isAppliedOnline = false) }
    }

    /**
     * After writes to the files at [paths] were settled, whoever began them: an earlier interface, for
     * one, whose editor is gone. [songs] is the library as it is now. An open editor that shows what
     * its file holds stays as it is. Otherwise it shows that, unless something was entered: that is
     * kept, and not saved over the write.
     */
    fun followSettled(paths: Collection<String>, songs: List<Song>) {
        val current = state?.takeIf { it.song.filePath in paths && !it.isSaving } ?: return
        val key = current.song.membershipKey()
        val song = songs.firstOrNull { it.membershipKey() == key } ?: current.song
        // What is being read may be from before the write.
        if (current.reviewed == null) return begin(song, current.isAdvancedExpanded, current.isAppliedOnline)
        scope.launch {
            val (found, issue) = withContext(ioDispatcher) { read(song) }
            val open = state?.takeIf { it.id == current.id } ?: return@launch
            val shown = open.reviewed?.baseline
            val isShown = shown != null && found.baseline != null && shown.agreesWith(found.baseline) && issue == open.issue
            when {
                isShown || open.isSaving -> Unit
                open.hasUnsavedChanges -> state = open.copy(isStale = true)
                else -> state = SongTagEditorState(
                    newId(), song, issue, reviewed = found, draft = found.tags, isAdvancedExpanded = open.isAdvancedExpanded
                )
            }
        }
    }

    private fun begin(song: Song, isAdvancedExpanded: Boolean = false, isAppliedOnline: Boolean = false) {
        wasUsed = true
        val opened = SongTagEditorState(
            newId(), song, isAdvancedExpanded = isAdvancedExpanded, isAppliedOnline = isAppliedOnline
        )
        state = opened
        reading?.cancel()
        reading = scope.launch {
            val (reviewed, issue) = withContext(ioDispatcher) { read(song) }
            update(opened.id) { it.copy(reviewed = reviewed, draft = reviewed.tags, issue = issue) }
        }
    }

    fun edit(tags: EditableSongTags) = change { it.copy(draft = tags) }

    fun chooseArtwork(uri: Uri) = change { it.copy(artworkUri = uri, isArtworkChoiceLost = false) }

    fun setAdvancedExpanded(expanded: Boolean) {
        state = state?.copy(isAdvancedExpanded = expanded)
    }

    /**
     * The user's one decision to save; ignored while one is in progress. If access has to be asked
     * for, the screen takes the request with [takeAccessRequest] and answers with [onAccessResult].
     */
    fun save() {
        val current = state ?: return
        if (current.isSaving || current.isStale || current.reviewed == null || current.issue != null) return
        val id = newId()
        if (asksForAccess) state = current.copy(save = SongTagSave.AwaitingAccess(id)) else startWriting(current, id)
    }

    /** The track the system is to be asked about for the save [id]. Handed out once, whichever screen asks. */
    fun takeAccessRequest(id: String): Song? {
        val current = state ?: return null
        val awaiting = current.save as? SongTagSave.AwaitingAccess ?: return null
        if (awaiting.id != id || awaiting.wasRequested) return null
        state = current.copy(save = awaiting.copy(wasRequested = true))
        return current.song
    }

    /** The system's answer for the save [id]; a second one, or one for another save, is ignored. */
    fun onAccessResult(id: String, granted: Boolean) {
        val current = awaitingAnswer(id) ?: return
        if (granted) startWriting(current, id) else endUnwritten(current, TagEditorOutcome.PERMISSION_DENIED)
    }

    /** The system could not be asked for the save [id]. */
    fun onAccessRequestFailed(id: String) {
        awaitingAnswer(id)?.let { endUnwritten(it, TagEditorOutcome.PERMISSION_REQUEST_FAILED) }
    }

    private fun awaitingAnswer(id: String): SongTagEditorState? = state?.takeIf { current ->
        (current.save as? SongTagSave.AwaitingAccess)?.let { it.id == id && it.wasRequested } == true
    }

    private fun endUnwritten(current: SongTagEditorState, outcome: TagEditorOutcome) {
        state = current.copy(save = null)
        tell(TagEditorResult(outcome))
    }

    private fun startWriting(current: SongTagEditorState, id: String) {
        val reviewed = current.reviewed ?: return
        val entered = current.draft ?: return
        state = current.copy(save = SongTagSave.Writing(id))
        // Not bound to this editor: what was begun is finished, published and told in any case.
        saves.scope.launch {
            val result = withContext(ioDispatcher) { write(current.song, entered, current.artworkUri, reviewed) }
            // What the file is now is settled; the library failing to read it again does not change that.
            try {
                publish(current.song, entered, result)
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
            }
            if (result.wasSuccessful) {
                if (state?.id == current.id) state = null
            } else {
                update(current.id) { open ->
                    open.copy(
                        save = null,
                        reviewed = result.settled?.let { reviewed.copy(baseline = reviewed.baseline?.after(it)) } ?: reviewed,
                        isStale = result.outcome == TagEditorOutcome.FILE_CHANGED
                    )
                }
            }
            tell(result)
        }
    }

    /**
     * Closes the editor, after asking if something would be lost. While a file is written it stays
     * open; a request for access whose answer never came is given up instead, and nothing is written.
     */
    fun requestClose() {
        val current = state ?: return
        when {
            current.save is SongTagSave.Writing -> Unit
            current.save != null -> state = current.copy(save = null)
            current.hasUnsavedChanges -> state = current.copy(isDiscardConfirmationVisible = true)
            else -> close()
        }
    }

    fun keepEditing() {
        state = state?.copy(isDiscardConfirmationVisible = false)
    }

    fun discard() {
        if (state?.isSaving == false) close()
    }

    private fun close() {
        reading?.cancel()
        state = null
    }

    fun onNoticeShown(id: String) = saves.onShown(id)

    private fun tell(result: TagEditorResult) = saves.tell(SongTagEditorNotice(newId(), result))

    private fun change(block: (SongTagEditorState) -> SongTagEditorState) {
        state?.takeIf { it.reviewed != null && !it.isSaving }?.let { state = block(it) }
    }

    /** Applies [block] if the editor [id] is still the open one. */
    private fun update(id: String, block: (SongTagEditorState) -> SongTagEditorState) {
        state?.takeIf { it.id == id }?.let { state = block(it) }
    }

    /**
     * What to keep in case the process ends, or null. Never a save: one that waits for access is
     * dropped, and an editor whose file is being written is not kept at all, as what became of that
     * is for the file's journal to say.
     */
    fun saved(): SavedSongTagDraft? {
        val current = state?.takeIf { it.hasUnsavedChanges && it.save !is SongTagSave.Writing } ?: return null
        val reviewed = current.reviewed ?: return null
        val baseline = reviewed.baseline ?: return null
        return SavedSongTagDraft(
            songKey = current.song.membershipKey(),
            reviewed = SavedTags.of(reviewed.tags),
            draft = SavedTags.of(current.draft ?: reviewed.tags),
            baseline = SavedBaseline.of(baseline),
            isAdvancedExpanded = current.isAdvancedExpanded,
            // The image's grant ends with the process.
            hadArtwork = current.artworkUri != null || current.isArtworkChoiceLost,
            isStale = current.isStale
        )
    }

    /**
     * Opens what an earlier process had [saved], with the values and the file reviewed then: a file
     * that changed since is refused when saving, as if the process had never ended.
     */
    fun restore(saved: SavedSongTagDraft, songs: List<Song>) {
        if (wasUsed) return
        val song = songs.firstOrNull { it.membershipKey() == saved.songKey }
            ?: return tell(TagEditorResult(TagEditorOutcome.FILE_MISSING))
        val reviewed = saved.reviewed.toTags() ?: return
        val draft = saved.draft.toTags() ?: return
        wasUsed = true
        state = SongTagEditorState(
            newId(), song,
            reviewed = ReviewedSongTags(reviewed, saved.baseline.toBaseline()),
            draft = draft,
            isArtworkChoiceLost = saved.hadArtwork,
            isAdvancedExpanded = saved.isAdvancedExpanded,
            isStale = saved.isStale
        )
    }
}
