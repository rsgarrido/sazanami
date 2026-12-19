package io.github.rsgarrido.sazanami.ui.lyrics

import io.github.rsgarrido.sazanami.R
import io.github.rsgarrido.sazanami.online.lyrics.LrclibLookupQuery
import io.github.rsgarrido.sazanami.online.lyrics.LrclibQueryProblem
import io.github.rsgarrido.sazanami.online.lyrics.LrclibSearchQuery
import io.github.rsgarrido.sazanami.online.lyrics.OnlineLyricsMatchLevel
import io.github.rsgarrido.sazanami.online.lyrics.OnlineLyricsPreparationProblem
import io.github.rsgarrido.sazanami.online.lyrics.OnlineLyricsRecordingVersion
import io.github.rsgarrido.sazanami.online.lyricsearch.OnlineLyricsDisplayedSource
import io.github.rsgarrido.sazanami.online.lyricsearch.OnlineLyricsFileWriteProblem
import io.github.rsgarrido.sazanami.online.lyricsearch.OnlineLyricsFileWriteStatus
import io.github.rsgarrido.sazanami.online.lyricsearch.OnlineLyricsFileWritten
import io.github.rsgarrido.sazanami.online.lyricsearch.OnlineLyricsOverrideRemoval
import io.github.rsgarrido.sazanami.online.lyricsearch.OnlineLyricsQuery
import io.github.rsgarrido.sazanami.online.lyricsearch.OnlineLyricsSearchParameters
import io.github.rsgarrido.sazanami.online.lyricsearch.OnlineLyricsSearchRequest
import io.github.rsgarrido.sazanami.online.lyricsearch.OnlineLyricsSearchStatus
import java.util.Locale
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class OnlineLyricsSearchPresentationTest {
    @Test fun layoutsFollowWindowSizeAndLargeText() {
        assertEquals(OnlineLyricsSearchLayout.COMPACT, onlineLyricsSearchLayout(411f, 891f, 1f))
        assertEquals(OnlineLyricsSearchLayout.MEDIUM, onlineLyricsSearchLayout(700f, 1000f, 1f))
        assertEquals(OnlineLyricsSearchLayout.EXPANDED, onlineLyricsSearchLayout(1280f, 800f, 1f))
        // A wide but short window (a phone in landscape) never splits into two cramped panes.
        assertEquals(OnlineLyricsSearchLayout.MEDIUM, onlineLyricsSearchLayout(891f, 411f, 1f))
        // Large text needs more width before the layout widens.
        assertEquals(OnlineLyricsSearchLayout.COMPACT, onlineLyricsSearchLayout(700f, 1000f, 2f))
        assertEquals(OnlineLyricsSearchLayout.MEDIUM, onlineLyricsSearchLayout(1280f, 800f, 2f))
        // Small text never makes a narrow window wide.
        assertEquals(OnlineLyricsSearchLayout.COMPACT, onlineLyricsSearchLayout(500f, 900f, 0.85f))
    }

    @Test fun fieldsBuildOneStructuredSearchFromWhatTheUserTyped() {
        val fields = OnlineLyricsSearchFields("  Tide ", " Sazanami Test Ensemble", "")
        assertTrue(fields.canSearch)
        val query = (fields.query() as OnlineLyricsQuery.Search).query as LrclibSearchQuery.Fields
        assertEquals("Tide", query.trackName)
        assertEquals("Sazanami Test Ensemble", query.artistName)
        assertNull("An empty album is not sent", query.albumName)

        val broader = (fields.broaderQuery() as OnlineLyricsQuery.Search).query as LrclibSearchQuery.Keywords
        assertEquals("Tide Sazanami Test Ensemble", broader.text)
        assertEquals("Tide", ((OnlineLyricsSearchFields("Tide", " ", "Album").broaderQuery() as OnlineLyricsQuery.Search)
            .query as LrclibSearchQuery.Keywords).text)

        assertFalse(OnlineLyricsSearchFields("   ", "Artist", "Album").canSearch)
    }

    @Test fun fieldsStartFromTheSuggestedParametersOnly() {
        assertEquals(OnlineLyricsSearchFields("Tide", "", ""), OnlineLyricsSearchFields.from(OnlineLyricsSearchParameters(title = "Tide")))
        assertEquals(
            OnlineLyricsSearchFields("Tide", "Ensemble", "Shoreline"),
            OnlineLyricsSearchFields.from(OnlineLyricsSearchParameters("Tide", "Ensemble", "Shoreline", 215_000L))
        )
    }

    @Test fun idleAndUnauthorizedStatesExplainThemselvesWithoutSending() {
        val idle = searchStatusMessage(OnlineLyricsSearchStatus.Idle, "LRCLIB")!!
        assertEquals(R.string.online_lyrics_idle, idle.res)
        assertTrue("Concise guidance; the provider is attributed separately", idle.args.isEmpty())
        assertFalse(idle.error)
        assertFalse(offersBroaderSearch(OnlineLyricsSearchStatus.Idle))
        assertNull(resultsCaveat(OnlineLyricsSearchStatus.Idle))
        assertFalse(saveNeedsReview(null))
    }

    private val fieldsRequest = OnlineLyricsSearchRequest(1L, 1L,
        OnlineLyricsQuery.Search(LrclibSearchQuery.Fields("Mouth for War", "Pantera", "Vulgar Display of Power")))

    @Test fun theFormCollapsesOnlyOverResults() {
        val results = OnlineLyricsSearchStatus.Results(fieldsRequest, emptyList(), 0, 0, false)
        assertTrue(searchFormCollapsible(results))
        // Everything the user may need to correct keeps the form open.
        listOf(
            OnlineLyricsSearchStatus.Idle,
            OnlineLyricsSearchStatus.Searching(fieldsRequest),
            OnlineLyricsSearchStatus.NoResults(fieldsRequest, 0, false),
            OnlineLyricsSearchStatus.InvalidRequest(fieldsRequest, LrclibQueryProblem.MISSING_TRACK_NAME),
            OnlineLyricsSearchStatus.NotAuthorized(fieldsRequest),
            OnlineLyricsSearchStatus.Cancelled(fieldsRequest),
            OnlineLyricsSearchStatus.Failed(fieldsRequest, failure = null)
        ).forEach { assertFalse(it.toString(), searchFormCollapsible(it)) }
    }

    @Test fun theSummaryShowsTheSubmittedValuesOnly() {
        assertEquals(listOf("Mouth for War", "Pantera", "Vulgar Display of Power"), querySummary(fieldsRequest.query))
        assertEquals(listOf("17", "Avril Lavigne"),
            querySummary(OnlineLyricsQuery.Search(LrclibSearchQuery.Fields("17", " Avril Lavigne ", " "))))
        assertEquals(listOf("Tide Ensemble"), querySummary(OnlineLyricsQuery.keywords("Tide Ensemble")))
        assertEquals(listOf("波の音", "サザナミ"),
            querySummary(OnlineLyricsQuery.Lookup(LrclibLookupQuery("波の音", "サザナミ", null, 215_000L))))
    }

    @Test fun everyProblemHasItsOwnFixedMessage() {
        val queryMessages = LrclibQueryProblem.entries.map(::queryProblemMessage)
        assertEquals(LrclibQueryProblem.entries.size, queryMessages.toSet().size)

        val preparation = OnlineLyricsPreparationProblem.entries.associateWith(::preparationProblemMessage)
        assertEquals(R.string.online_lyrics_preview_not_synced, preparation[OnlineLyricsPreparationProblem.NOT_SYNCHRONIZED])
        assertEquals(R.string.online_lyrics_preview_instrumental, preparation[OnlineLyricsPreparationProblem.INSTRUMENTAL])
        assertEquals(R.string.online_lyrics_preview_format_unavailable, preparation[OnlineLyricsPreparationProblem.FORMAT_UNAVAILABLE])

        assertEquals(OnlineLyricsMatchLevel.entries.size, OnlineLyricsMatchLevel.entries.map(::matchLevelLabel).toSet().size)
        assertEquals(OnlineLyricsRecordingVersion.entries.size, OnlineLyricsRecordingVersion.entries.map(::versionLabel).toSet().size)
    }

    @Test fun durationsUseMinutesAndSeconds() {
        assertEquals("3:35", formatLyricsDuration(215_000L, Locale.US))
        assertEquals("3:36", formatLyricsDuration(215_600L, Locale.US))
        assertEquals("0:00", formatLyricsDuration(0L, Locale.US))
        assertEquals("1:02:03", formatLyricsDuration(3_723_000L, Locale.US))
    }

    // --- Writing to the music file -------------------------------------------------------------

    private fun written(displayed: OnlineLyricsDisplayedSource, changed: Boolean = true,
                        removal: OnlineLyricsOverrideRemoval = OnlineLyricsOverrideRemoval.NotApplicable) =
        OnlineLyricsFileWriteStatus.Written(OnlineLyricsFileWritten(changed, false, displayed, removal))

    @Test fun aVerifiedWriteSaysWhichLyricsAreShownAfterwards() {
        assertEquals(
            listOf(R.string.online_lyrics_write_done, R.string.online_lyrics_write_shown_app_managed),
            fileWriteOutcomeMessages(written(OnlineLyricsDisplayedSource.APP_MANAGED)).map { it.res }
        )
        assertEquals(
            listOf(R.string.online_lyrics_write_done, R.string.online_lyrics_write_shown_external),
            fileWriteOutcomeMessages(written(OnlineLyricsDisplayedSource.EXTERNAL_FILE)).map { it.res }
        )
        assertEquals(
            listOf(R.string.online_lyrics_write_already),
            fileWriteOutcomeMessages(written(OnlineLyricsDisplayedSource.UNKNOWN, changed = false)).map { it.res }
        )
        assertTrue(fileWriteOutcomeMessages(written(OnlineLyricsDisplayedSource.EMBEDDED)).none { it.error })
        val removalFailed = written(OnlineLyricsDisplayedSource.APP_MANAGED, removal = OnlineLyricsOverrideRemoval.NotRemoved(changed = true))
        assertEquals(R.string.online_lyrics_remove_override_changed, fileWriteOutcomeMessages(removalFailed).last().res)
    }

    @Test fun failuresAreErrorsAndNeverLookWritten() {
        val restored = fileWriteOutcomeMessages(OnlineLyricsFileWriteStatus.Restored(verificationFailed = false)).single()
        assertEquals(R.string.online_lyrics_write_restored, restored.res)
        assertTrue(restored.error)
        assertTrue(fileWriteOutcomeMessages(OnlineLyricsFileWriteStatus.RecoveryFailed).single().error)
        assertFalse(fileWriteOutcomeMessages(OnlineLyricsFileWriteStatus.NotWritten(OnlineLyricsFileWriteProblem.CANCELLED)).single().error)
        assertTrue(fileWriteOutcomeMessages(OnlineLyricsFileWriteStatus.NotWritten(OnlineLyricsFileWriteProblem.PERMISSION_DENIED)).single().error)
        assertTrue(fileWriteOutcomeMessages(OnlineLyricsFileWriteStatus.Idle).isEmpty())
    }

    @Test fun everyFileWriteProblemHasItsOwnMessage() {
        val messages = OnlineLyricsFileWriteProblem.entries.map(::fileWriteProblemMessage)
        assertEquals(messages.size, messages.toSet().size)
    }

    @Test fun pendingFileWritesBlockOtherActions() {
        assertTrue(fileWriteBusy(OnlineLyricsFileWriteStatus.Checking))
        assertTrue(fileWriteBusy(OnlineLyricsFileWriteStatus.Writing))
        assertFalse(fileWriteBusy(OnlineLyricsFileWriteStatus.Idle))
        assertFalse(fileWriteBusy(OnlineLyricsFileWriteStatus.RecoveryFailed))
        assertEquals(R.string.online_lyrics_write_writing, fileWriteProgressMessage(OnlineLyricsFileWriteStatus.Writing))
        assertNull(fileWriteProgressMessage(OnlineLyricsFileWriteStatus.Idle))
    }
}
