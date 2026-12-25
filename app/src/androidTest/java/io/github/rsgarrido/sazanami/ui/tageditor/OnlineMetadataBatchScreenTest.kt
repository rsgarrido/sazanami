package io.github.rsgarrido.sazanami.ui.tageditor

import android.app.Activity
import android.app.PendingIntent
import android.content.Intent
import androidx.activity.ComponentActivity
import androidx.activity.compose.LocalActivityResultRegistryOwner
import androidx.activity.compose.setContent
import androidx.activity.result.ActivityResultRegistry
import androidx.activity.result.ActivityResultRegistryOwner
import androidx.activity.result.IntentSenderRequest
import androidx.activity.result.contract.ActivityResultContract
import androidx.compose.foundation.layout.Column
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.SemanticsNodeInteraction
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertHeightIsAtLeast
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertIsOff
import androidx.compose.ui.test.assertIsOn
import androidx.compose.ui.test.assertTextContains
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isEnabled
import androidx.compose.ui.test.isOn
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performScrollToNode
import androidx.compose.ui.test.performTextReplacement
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import androidx.core.app.ActivityOptionsCompat
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.test.espresso.Espresso
import io.github.rsgarrido.sazanami.R
import io.github.rsgarrido.sazanami.data.BatchPostWriteStageResult
import io.github.rsgarrido.sazanami.data.BatchPostWriteStageStatus
import io.github.rsgarrido.sazanami.data.ReviewedMetadataField
import io.github.rsgarrido.sazanami.data.ReviewedTextWriteResult
import io.github.rsgarrido.sazanami.online.metadata.OnlineMetadataSelectionShortcut
import io.github.rsgarrido.sazanami.online.metadatabatch.OnlineMetadataBatchAcknowledgement
import io.github.rsgarrido.sazanami.online.metadatabatch.OnlineMetadataBatchOutcome
import io.github.rsgarrido.sazanami.online.metadatabatch.OnlineMetadataBatchState
import io.github.rsgarrido.sazanami.online.metadatasearch.OnlineLocalTrackStatus
import io.github.rsgarrido.sazanami.online.metadataworkflow.OnlineMetadataBatchDecision
import io.github.rsgarrido.sazanami.testing.EnglishComposeTestActivity
import io.github.rsgarrido.sazanami.ui.lyrics.OnlineLyricsSearchLayout
import java.io.File
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test

/** The search for an album or for several songs as shown, over [OnlineMetadataBatchDevice]. */
class OnlineMetadataBatchScreenTest {
    @get:Rule val compose = createAndroidComposeRule<EnglishComposeTestActivity>()

    private lateinit var device: OnlineMetadataBatchDevice

    @After fun closeDevice() {
        if (::device.isInitialized) device.close()
    }

    private fun createDevice(
        albums: Map<String, List<Int>> = mapOf("Album" to listOf(1, 2, 3, 4)),
        isAuthorized: Boolean = true,
        isAvailable: Boolean = true,
        needsAccess: Boolean = false,
        accessGroupSize: Int = 500
    ): OnlineMetadataBatchDevice {
        val root = File(compose.activity.cacheDir, "online_metadata_batch_${System.nanoTime()}")
        return OnlineMetadataBatchDevice(root, albums, isAuthorized, isAvailable, needsAccess, accessGroupSize).also { device = it }
    }

    private val severalAlbums = mapOf("Album" to listOf(1, 2), "Second album" to listOf(3, 4))

    // --- What is shown --------------------------------------------------------------------------------------

    /** The content alone, in the given layout whatever the device has. */
    @Composable
    private fun Content(layout: OnlineLyricsSearchLayout, isShort: Boolean) {
        val host = device.host
        val notice = host.source?.developmentNoticeRes
        val shown by host.view.collectAsStateWithLifecycle()
        var position by remember { mutableStateOf(BatchPosition()) }
        val view = shown ?: return
        val panes = view.session?.let { session ->
            BatchPanes(
                session, layout, notice, isShort, position,
                move = { change -> position = change(position) },
                ifNothingIsLost = { _, action -> action() },
                act = host::act
            )
        }
        val actions = remember {
            OnlineMetadataBatchActions(host::requestClose, host::stopBatch, host::backToSongs, host::retryLibraryRefresh, host::act)
        }
        OnlineMetadataBatchContent(view, panes, notice, isShort, actions, onClose = host::requestClose)
    }

    private fun show(
        layout: OnlineLyricsSearchLayout = OnlineLyricsSearchLayout.COMPACT,
        fontScale: Float = 1f,
        isShort: Boolean = false
    ) = compose.setContent {
        val density = LocalDensity.current
        CompositionLocalProvider(LocalDensity provides Density(density.density, fontScale)) {
            MaterialTheme { Content(layout, isShort) }
        }
    }

    /** What the system was asked for, which outlives a screen as its own registry does. */
    private class Requests : ActivityResultRegistry() {
        val codes = mutableListOf<Int>()
        val songs = mutableListOf<List<Int>>()
        override fun <I, O> onLaunch(requestCode: Int, contract: ActivityResultContract<I, O>, input: I, options: ActivityOptionsCompat?) {
            codes += requestCode
        }
    }

    private val requests = Requests()

    /** The entry points, the bar and the dialog as the library has them. */
    @Composable
    private fun Library() {
        val owner = remember {
            object : ActivityResultRegistryOwner {
                override val activityResultRegistry: ActivityResultRegistry = requests
            }
        }
        CompositionLocalProvider(LocalOnlineMetadataBatch provides device.host, LocalActivityResultRegistryOwner provides owner) {
            MaterialTheme {
                Column {
                    val findAlbum = rememberFindAlbumMetadataAction()
                    if (findAlbum != null) Button(onClick = { findAlbum("none") }, Modifier.testTag(ALBUM)) { Text("Album") }
                    val findSongs = rememberFindSongsMetadataAction(onOpened = {})
                    if (findSongs != null) Button(onClick = { findSongs(device.library) }, Modifier.testTag(SONGS)) { Text("Songs") }
                    OnlineMetadataBatchBanner()
                }
                OnlineMetadataBatchDialogHost { context, songs ->
                    requests.songs += songs.map { it.id.toInt() }
                    val intent = Intent(context, ComponentActivity::class.java)
                    IntentSenderRequest.Builder(PendingIntent.getActivity(context, 0, intent, PendingIntent.FLAG_IMMUTABLE).intentSender).build()
                }
            }
        }
    }

    /** Always from here, so that a recreated activity finds the state its predecessor saved. */
    private fun showLibrary() = compose.activityRule.scenario.onActivity { activity -> activity.setContent { Library() } }

    private fun answer(granted: Boolean) = compose.runOnUiThread {
        requests.dispatchResult(requests.codes.last(), if (granted) Activity.RESULT_OK else Activity.RESULT_CANCELED, null)
    }

    // --- Finding things ---------------------------------------------------------------------------------------

    private fun text(id: Int, vararg args: Any) = compose.activity.getString(id, *args)
    private fun count(id: Int, count: Int, vararg args: Any) = compose.activity.resources.getQuantityString(id, count, *args)

    /** How a batch and its results name a song: with its artist, unlike the list of an album's songs. */
    private fun songBy(title: String, artist: String = "Artist") = text(R.string.album_artwork_occupant_album_by, title, artist)

    private fun await(what: String, condition: () -> Boolean) = compose.waitUntil(what, 5_000) { condition() }

    private fun await(matcher: SemanticsMatcher): SemanticsNodeInteraction {
        await(matcher.description) { compose.onAllNodes(matcher).fetchSemanticsNodes().isNotEmpty() }
        return compose.onNode(matcher)
    }

    private fun await(tag: String) = await(hasTestTag(tag))
    private fun awaitNone(tag: String) = await("No $tag") { compose.onAllNodesWithTag(tag).fetchSemanticsNodes().isEmpty() }

    /** Something in one of the lists, which compose only what is on screen, once it is there. */
    private fun listed(list: String, item: SemanticsMatcher): SemanticsNodeInteraction {
        await(item.description) { runCatching { compose.onNodeWithTag(list).performScrollToNode(item) }.isSuccess }
        return compose.onNode(item).performScrollTo()
    }

    private fun onPage(tag: String) = listed(OnlineMetadataBatchPageTag, hasTestTag(tag))
    private fun inGroups(index: Int) = listed(OnlineMetadataBatchGroupsTag, hasTestTag(onlineMetadataBatchGroupTag(index)))
    private fun pageSays(text: String) = listed(OnlineMetadataBatchPageTag, hasText(text))
    private fun reviewSays(text: String) {
        await(text) { runCatching { compose.onNodeWithTag(OnlineMetadataBatchReviewTag).performScrollToNode(hasText(text)) }.isSuccess }
    }

    /** What is said of the match of the song at [index]. */
    private fun assertMatch(index: Int, vararg texts: Int) {
        val card = onlineMetadataBatchMatchTag(index)
        onPage(card)
        texts.forEach { await(hasText(text(it)) and hasAnyAncestor(hasTestTag(card))) }
    }

    private fun awaitCount(text: String) = await(hasTestTag(OnlineMetadataBatchCountTag) and hasText(text))

    private fun assertResult(outcome: OnlineMetadataBatchOutcome, files: Int) {
        val said = text(R.string.online_metadata_batch_outcome_count, text(batchOutcomeRes(outcome)), files)
        listed(OnlineMetadataBatchRunTag, hasTestTag(onlineMetadataBatchResultTag(outcome)) and hasText(said))
    }

    // --- Entry points -------------------------------------------------------------------------------------------

    @Test fun nothingIsOfferedWhereTheFeatureDoesNotExist() {
        createDevice(isAvailable = false)
        showLibrary()
        listOf(ALBUM, SONGS, OnlineMetadataBatchBannerTag, OnlineMetadataBatchTag).forEach { compose.onNodeWithTag(it).assertDoesNotExist() }
    }

    @Test fun bothEntryPointsFollowTheAuthorizationAndSendNothing() {
        createDevice(isAuthorized = false)
        showLibrary()
        listOf(ALBUM, SONGS).forEach { compose.onNodeWithTag(it).assertDoesNotExist() }
        device.setAuthorized(true)
        await(ALBUM)
        await(SONGS).performClick()
        await(OnlineMetadataBatchTag).assertIsDisplayed()
        await(hasTestTag(OnlineMetadataBatchAlbumFieldTag) and hasText("Album"))
        assertTrue("Opening sends nothing", device.source.calls.isEmpty())
        device.setAuthorized(false)
        awaitNone(OnlineMetadataBatchTag)
        awaitNone(ALBUM)
        compose.onNodeWithTag(SONGS).assertDoesNotExist()
    }

    // --- Finding a release -----------------------------------------------------------------------------------------

    @Test fun anAlbumIsSearchedAsEditedAndItsEditionIsLeftToTheUser() {
        createDevice().open()
        show()
        onPage(OnlineMetadataBatchArtistFieldTag).assertTextContains("Artist")
        onPage(OnlineMetadataBatchAlbumFieldTag).assertTextContains("Album")
        compose.onNodeWithTag(OnlineMetadataBatchAlbumFieldTag).performTextReplacement("Edited")
        assertTrue("Typing sends nothing", device.source.calls.isEmpty())
        onPage(OnlineMetadataBatchSearchTag).performClick()
        onPage(onlineMetadataBatchReleaseTag(0)).assertTextContains("2011-10 · Japan · Official")
        onPage(onlineMetadataBatchReleaseTag(1)).assertTextContains("2012-10 · Japan · Official")
        assertNull("None is chosen", device.session!!.discovery.groups.single().selectedRelease)
        onPage(OnlineMetadataMoreTag).performClick()
        onPage(onlineMetadataBatchReleaseTag(2))
        assertEquals(listOf("releases Edited by Artist from 0", "releases Edited by Artist from 2"), device.source.calls)
        onPage(onlineMetadataBatchReleaseTag(1)).performClick()
        onPage(onlineMetadataBatchMatchTag(0))
        assertEquals("tracks of ${OnlineMetadataBatchDevice.COMPLETE}", device.source.calls.last())
    }

    @Test fun everyAlbumHasItsOwnSearchReleaseAndProgress() {
        createDevice(severalAlbums).open()
        show()
        inGroups(0).assertTextContains(text(R.string.online_metadata_batch_group_unresolved))
        inGroups(1).performClick()
        onPage(OnlineMetadataBatchSearchTag).performClick()
        onPage(onlineMetadataBatchReleaseTag(1)).performClick()
        onPage(onlineMetadataBatchMatchTag(0))
        pageSays(text(R.string.online_metadata_batch_back_to_albums)).performClick()
        inGroups(1).assertTextContains(text(R.string.online_metadata_batch_group_incomplete))
            .assertTextContains(text(R.string.online_metadata_batch_group_release, "Release 2"))
        inGroups(0).assertTextContains(text(R.string.online_metadata_batch_group_unresolved))
        assertEquals("Only what was asked for", listOf("releases Second album by Artist from 0", "tracks of 2"), device.source.calls)

        inGroups(1).performClick()
        compose.onNodeWithTag(OnlineMetadataBatchCompareButtonTag).assertIsEnabled().performClick()
        onPage(onlineMetadataBatchSongTag(1))
        pageSays(text(R.string.online_metadata_batch_back_to_albums)).performClick()
        inGroups(1).assertTextContains(text(R.string.online_metadata_batch_group_ready))
    }

    // --- Matching ---------------------------------------------------------------------------------------------------

    @Test fun strongAmbiguousConflictingAndUnmatchedSongsAreToldApart() {
        createDevice().run {
            open()
            match(OnlineMetadataBatchDevice.MIXED)
        }
        show()
        assertMatch(0, R.string.online_metadata_batch_track_suggested)
        assertMatch(
            1, R.string.online_metadata_batch_track_ambiguous, R.string.online_metadata_batch_several_places,
            R.string.online_metadata_batch_closest
        )
        assertMatch(2, R.string.online_metadata_batch_track_conflict, R.string.online_metadata_batch_closest)
        compose.onNode(
            hasText(text(R.string.online_metadata_batch_differs, text(R.string.online_metadata_batch_signal_length))) and
                hasAnyAncestor(hasTestTag(onlineMetadataBatchMatchTag(2)))
        ).assertExists()
        assertMatch(3, R.string.online_metadata_batch_track_unmatched)
        onPage(onlineMetadataBatchChooseTag(3)).assertIsEnabled().assertHeightIsAtLeast(48.dp)
        compose.onNode(
            hasContentDescription(text(R.string.online_metadata_batch_action_for, text(R.string.online_metadata_batch_choose_track), "Library 4"))
        ).assertExists()
    }

    @Test fun strongMatchesAreAcceptedTogetherAndConflictingOnesOnlyOneByOne() {
        createDevice().run {
            open()
            match(OnlineMetadataBatchDevice.MIXED)
        }
        show()
        onPage(OnlineMetadataBatchAcceptAllTag).assertTextContains(count(R.plurals.online_metadata_batch_accept_strong, 1, 1)).performClick()
        assertMatch(0, R.string.online_metadata_batch_track_confirmed)
        assertMatch(1, R.string.online_metadata_batch_track_ambiguous)
        assertMatch(2, R.string.online_metadata_batch_track_conflict)
        assertMatch(3, R.string.online_metadata_batch_track_unmatched)
        compose.onNodeWithTag(OnlineMetadataBatchAcceptAllTag).assertDoesNotExist()

        onPage(onlineMetadataBatchChooseTag(2)).performClick()
        onPage(onlineMetadataBatchPlaceTag(OnlineMetadataBatchDevice.trackId(3))).performClick()
        assertMatch(2, R.string.online_metadata_batch_track_confirmed_conflict)
        onPage(onlineMetadataBatchClearTag(0)).performClick()
        assertMatch(0, R.string.online_metadata_batch_track_cleared)
        assertEquals(mapOf(3 to OnlineMetadataBatchDevice.trackId(3)), device.places())
    }

    @Test fun aTrackOfAnotherSongIsTakenFromItOnlyOnceTheUserAgrees() {
        createDevice().run {
            open()
            match()
        }
        val before = device.places()
        show()
        val first = OnlineMetadataBatchDevice.trackId(1)
        onPage(onlineMetadataBatchChooseTag(1)).performClick()
        onPage(onlineMetadataBatchPlaceTag(first)).assertTextContains(text(R.string.online_metadata_batch_taken_by, "Library 1")).performClick()
        compose.onNodeWithText(text(R.string.online_metadata_batch_taken_body, "Library 1")).assertIsDisplayed()
        compose.onNodeWithText(text(R.string.album_artwork_cancel)).performClick()
        assertEquals(before, device.places())
        onPage(onlineMetadataBatchPlaceTag(first)).performClick()
        compose.onNodeWithTag(OnlineMetadataBatchTakeTag).performClick()
        assertMatch(0, R.string.online_metadata_batch_track_cleared)
        assertEquals(before - 1 + (2 to first), device.places())
    }

    @Test fun aSongWithoutATrackIsLookedUpAloneAndJoinsTheOthersUnwritten() {
        createDevice().run {
            open()
            match(OnlineMetadataBatchDevice.MIXED)
        }
        show()
        onPage(onlineMetadataBatchLookUpTag(3)).performClick()
        await("Its file is read") { device.session?.lookup?.session?.local is OnlineLocalTrackStatus.Ready }
        await(hasTestTag(OnlineMetadataTitleFieldTag) and hasText("song 4"))
        assertTrue("Only the album was searched", device.source.calls.none { it.startsWith("recordings") })
        await(hasTestTag(OnlineMetadataSearchButtonTag) and isEnabled()).performScrollTo().performClick()
        listed(OnlineMetadataRecordingsTag, hasTestTag(onlineMetadataRecordingTag(0))).performClick()
        listed(OnlineMetadataDetailTag, hasTestTag(onlineMetadataReleaseTag(0))).performClick()
        listed(OnlineMetadataDetailTag, hasTestTag(onlineMetadataTrackTag(0))).performClick()
        listed(OnlineMetadataDetailTag, hasTestTag(OnlineMetadataUseTrackTag)).assertIsEnabled()
        compose.onNodeWithTag(OnlineMetadataReviewButtonTag).assertDoesNotExist()
        compose.onNodeWithTag(OnlineMetadataUseTrackTag).performClick()
        inGroups(1).assertTextContains(text(R.string.online_metadata_batch_looked_up))
            .assertTextContains(text(R.string.online_metadata_batch_group_release, "Release 3"))
        assertNull(device.session!!.lookup)
        assertTrue("It is a proposal like the others", device.files.written.isEmpty())
    }

    // --- Selecting ----------------------------------------------------------------------------------------------------

    private fun changes(): Int = device.session!!.selection.written.sumOf { it.comparison.selected.size }
    private fun written(songs: Int) =
        count(R.plurals.song_count, songs, songs) + " · " + count(R.plurals.online_metadata_batch_changes, changes(), changes())

    @Test fun nothingIsWrittenThatWasNotBothIncludedAndSelected() {
        createDevice().run {
            open()
            compare()
        }
        show()
        val nothing = text(R.string.online_metadata_batch_nothing_selected)
        repeat(4) { onPage(onlineMetadataBatchSongTag(it)).assertIsOff() }
        awaitCount(nothing)
        compose.onNodeWithTag(OnlineMetadataBatchReviewButtonTag).assertIsNotEnabled()

        onPage(onlineMetadataBatchShortcutTag("album", OnlineMetadataSelectionShortcut.ALL_AVAILABLE)).performClick()
        await("Selected") { device.session!!.selection.songs.all { it.comparison.selected.isNotEmpty() } }
        repeat(4) { onPage(onlineMetadataBatchSongTag(it)).assertIsOff() }
        awaitCount(nothing)

        onPage(onlineMetadataBatchIncludeTag("album", true)).performClick()
        await("Included") { device.session!!.selection.written.size == 4 }
        awaitCount(written(4))
        onPage(onlineMetadataBatchSongTag(0)).assertIsOn().performClick()
        await("Left out") { device.session!!.selection.written.size == 3 }
        awaitCount(written(3))
        await(hasTestTag(OnlineMetadataBatchReviewButtonTag) and isEnabled())

        onPage(onlineMetadataBatchShortcutTag("album", OnlineMetadataSelectionShortcut.NONE)).performClick()
        awaitCount(nothing)
        assertEquals("Still included", 3, device.session!!.selection.songs.count { it.isIncluded })
    }

    @Test fun datesAndLabelsAreChosenOneByOneInTheDetailsOfASong() {
        createDevice().run {
            open()
            compare()
        }
        show()
        val title = onlineMetadataProposalTag(proposals(ReviewedMetadataField.TITLE).single(), 0)
        compose.onNodeWithTag(title).assertDoesNotExist()
        onPage(onlineMetadataBatchDetailsTag(0)).performClick()
        onPage(onlineMetadataBatchShortcutTag("song", OnlineMetadataSelectionShortcut.ALL_AVAILABLE)).performClick()
        await(hasText(text(R.string.online_metadata_batch_scope_song, "Library 1")))
        listed(OnlineMetadataBatchPageTag, hasTestTag(title) and isOn())
        val dates = proposals(ReviewedMetadataField.DATE)
        assertEquals(listOf(2, 2), listOf(dates.size, proposals(ReviewedMetadataField.PUBLISHER).size))
        dates.forEachIndexed { index, date -> onPage(onlineMetadataProposalTag(date, index)).assertIsOff() }
        onPage(onlineMetadataProposalTag(dates[1], 1)).performClick()
        await("Chosen") { device.session!!.selection.songs.first().comparison.isSelected(dates[1]) }
        assertTrue("Of this song alone", device.session!!.selection.songs.drop(1).all { it.comparison.selected.isEmpty() })
        onPage(onlineMetadataBatchDetailsTag(0)).performClick()
        compose.onNodeWithTag(title).assertDoesNotExist()
    }

    private fun proposals(field: ReviewedMetadataField) =
        device.session!!.selection.songs.first().comparison.fields.single { it.field == field }.proposals

    @Test fun aShortcutForAllAlbumsReachesEveryComparedSong() {
        createDevice(severalAlbums).run {
            open()
            compare(index = 0)
            compare(index = 1)
        }
        show()
        listed(OnlineMetadataBatchGroupsTag, hasText(count(R.plurals.online_metadata_batch_scope_all, 4, 4)))
        listOf(
            onlineMetadataBatchIncludeTag("all", true), onlineMetadataBatchShortcutTag("all", OnlineMetadataSelectionShortcut.MISSING)
        ).forEach { listed(OnlineMetadataBatchGroupsTag, hasTestTag(it)).performClick() }
        await("All are to be written") { device.session!!.selection.written.size == 4 }
        assertTrue(
            "Only what the files lack",
            device.session!!.selection.written.all { song -> song.comparison.selected.all { it.stored.values.isEmpty() } }
        )
    }

    // --- Review ----------------------------------------------------------------------------------------------------------

    @Test fun theReviewShowsEverythingAndIsConfirmedOnlyPointByPoint() {
        createDevice(needsAccess = true).run {
            open()
            compare()
            select(1, 2)
        }
        showLibrary()
        await(hasTestTag(OnlineMetadataBatchReviewButtonTag) and isEnabled()).performClick()
        await(OnlineMetadataBatchReviewTag)
        await(OnlineMetadataBatchSyntheticTag).assertIsDisplayed()
        val review = (device.session!!.decision as OnlineMetadataBatchDecision.Confirming).review
        listOf(
            text(R.string.online_metadata_batch_review_body), text(R.string.online_metadata_batch_review_no_undo),
            text(R.string.online_metadata_batch_review_access), "Release 2", "2012-10 · Japan · Official",
            text(R.string.online_metadata_batch_review_divided), count(R.plurals.online_metadata_batch_review_left_out, 2, 2),
            text(R.string.online_metadata_review_file, device.library.first().filePath)
        ).forEach(::reviewSays)
        // The values of a change are read out together with its field.
        listOf(text(R.string.online_metadata_review_now, "song 1"), text(R.string.online_metadata_review_new, "Song 1")).forEach(::reviewSays)
        assertTrue(
            review.required.containsAll(
                listOf(
                    OnlineMetadataBatchAcknowledgement.DIVIDES_ALBUM, OnlineMetadataBatchAcknowledgement.REGROUPS_TRACKS,
                    OnlineMetadataBatchAcknowledgement.WRITES_SYNTHETIC_DATA
                )
            )
        )
        review.required.forEach { acknowledgement ->
            compose.onNodeWithTag(OnlineMetadataBatchConfirmTag).assertIsNotEnabled()
            listed(OnlineMetadataBatchReviewTag, hasTestTag(onlineMetadataBatchAcknowledgeTag(acknowledgement))).assertIsOff().performClick()
        }
        val confirm = await(hasTestTag(OnlineMetadataBatchConfirmTag) and isEnabled())
        assertTrue("No access is asked for before", requests.codes.isEmpty())
        confirm.performClick()
        await("The system is asked") { requests.codes.size == 1 }
        assertTrue("Nothing is written without it", device.files.written.isEmpty())
        answer(granted = true)
        await("Both are written") { device.files.written.size == 2 }
        assertEquals(listOf("Song 1", "Song 2"), device.files.written.map { it.second[ReviewedMetadataField.TITLE] })
    }

    // --- Permission -------------------------------------------------------------------------------------------------------

    @Test fun eachGroupOfFilesIsAskedForOnceAndWhatWasDeclinedIsLeftOut() {
        createDevice(needsAccess = true, accessGroupSize = 1).confirm(1, 2)
        showLibrary()
        await("The first group") { requests.codes.size == 1 }
        await(hasText(text(R.string.online_metadata_batch_awaiting_group, 1, 2)))
        answer(granted = true)
        await("The second group") { requests.codes.size == 2 }
        await(hasText(text(R.string.online_metadata_batch_awaiting_group, 2, 2)))
        assertTrue(device.files.written.isEmpty())
        answer(granted = false)
        assertResult(OnlineMetadataBatchOutcome.WRITTEN, 1)
        assertResult(OnlineMetadataBatchOutcome.PERMISSION_DENIED, 1)
        assertEquals(listOf(listOf(1), listOf(2)), requests.songs)
        assertEquals(listOf(1), device.files.written.map { it.first })
    }

    @Test fun anAnswerReachesTheScreenThatReplacedTheOneThatAsked() {
        createDevice(needsAccess = true).confirm(1, 2)
        showLibrary()
        await("The system is asked") { requests.codes.size == 1 }
        compose.activityRule.scenario.recreate()
        showLibrary()
        await(OnlineMetadataBatchRunTag)
        await(hasText(text(R.string.online_metadata_batch_awaiting)))
        assertEquals("It is not asked again", listOf(listOf(1, 2)), requests.songs)
        answer(granted = true)
        assertResult(OnlineMetadataBatchOutcome.WRITTEN, 2)
        assertEquals(listOf(1, 2), device.files.written.map { it.first })
    }

    // --- Progress and results --------------------------------------------------------------------------------------------------

    @Test fun aBatchGoesOnInTheBackgroundAndIsStoppedFromThere() {
        createDevice().files.heldFrom = 2
        device.confirm(1, 2, 3)
        showLibrary()
        await(hasText(count(R.plurals.online_metadata_batch_progress, 3, 1, 3)))
        await(OnlineMetadataBatchProgressTag)
        await(hasText(text(R.string.online_metadata_review_song, songBy("Library 2"))))
        await(OnlineMetadataBatchCloseTag).performClick()
        awaitNone(OnlineMetadataBatchTag)
        await(hasText(text(R.string.online_metadata_batch_banner_running, 1, 3)))
        assertTrue("It was not stopped", device.host.background.value is OnlineMetadataBatchState.Running)
        await(OnlineMetadataBatchBannerShowTag).performClick()
        await(OnlineMetadataBatchRunTag)
        await(OnlineMetadataBatchCloseTag).performClick()
        awaitNone(OnlineMetadataBatchTag)
        await(OnlineMetadataBatchBannerStopTag).performClick()
        await(hasText(text(R.string.online_metadata_batch_result_partly)))
        await(OnlineMetadataBatchBannerShowTag).performClick()
        assertResult(OnlineMetadataBatchOutcome.WRITTEN, 1)
        assertResult(OnlineMetadataBatchOutcome.NOT_PROCESSED, 2)
        listed(OnlineMetadataBatchRunTag, hasText(text(R.string.online_metadata_batch_stop_cancelled)))
        await(OnlineMetadataBatchDoneTag).performClick()
        awaitNone(OnlineMetadataBatchTag)
        awaitNone(OnlineMetadataBatchBannerTag)
    }

    @Test fun everyFileIsToldApartWithWhatNeedsAttention() {
        createDevice().files.results += mapOf(
            2 to ReviewedTextWriteResult.PLAYBACK_CONFLICT, 3 to ReviewedTextWriteResult.RECOVERY_REQUIRED
        )
        device.confirm(1, 2, 3, 4)
        show()
        assertResult(OnlineMetadataBatchOutcome.WRITTEN, 1)
        assertResult(OnlineMetadataBatchOutcome.IN_USE, 1)
        assertResult(OnlineMetadataBatchOutcome.RECOVERY_REQUIRED, 1)
        assertResult(OnlineMetadataBatchOutcome.NOT_PROCESSED, 1)
        listed(OnlineMetadataBatchRunTag, hasText(text(R.string.online_metadata_batch_recovery_note)))
        listed(OnlineMetadataBatchRunTag, hasText(songBy("Library 3")) and hasText(text(R.string.online_metadata_batch_outcome_recovery)))
        listed(OnlineMetadataBatchRunTag, hasText(songBy("Library 1")) and hasText(text(R.string.online_metadata_batch_outcome_written)))
    }

    @Test fun aLibraryThatDidNotFollowIsRefreshedAgainWithoutWritingAgain() {
        createDevice().scanned = BatchPostWriteStageResult(BatchPostWriteStageStatus.FAILED)
        device.confirm(1, 2)
        show()
        assertResult(OnlineMetadataBatchOutcome.WRITTEN, 2)
        listed(OnlineMetadataBatchRunTag, hasText(text(R.string.online_metadata_batch_result_done)))
        listed(OnlineMetadataBatchRunTag, hasText(text(R.string.online_metadata_batch_library_pending)))
        device.scanned = BatchPostWriteStageResult.Success
        listed(OnlineMetadataBatchRunTag, hasTestTag(OnlineMetadataBatchRetryRefreshTag)).performClick()
        listed(OnlineMetadataBatchRunTag, hasText(text(R.string.online_metadata_batch_library_done)))
        compose.onNodeWithTag(OnlineMetadataBatchRetryRefreshTag).assertDoesNotExist()
        assertEquals("Each once", listOf(1, 2), device.files.written.map { it.first })
        compose.onNodeWithTag(OnlineMetadataBatchBackTag).performClick()
        listOf("Library 1", "Library 2").forEach { song ->
            listed(OnlineMetadataBatchPageTag, hasText(song) and hasText(text(R.string.online_metadata_batch_file_written)))
        }
    }

    @Test fun turningOnlineMetadataOffEndsTheSearchAndKeepsWhatBecameOfTheFiles() {
        createDevice().files.heldFrom = 2
        device.confirm(1, 2, 3)
        showLibrary()
        await(hasText(count(R.plurals.online_metadata_batch_progress, 3, 1, 3)))
        device.setAuthorized(false)
        assertResult(OnlineMetadataBatchOutcome.WRITTEN, 1)
        assertResult(OnlineMetadataBatchOutcome.NOT_PROCESSED, 2)
        listed(OnlineMetadataBatchRunTag, hasText(text(R.string.online_metadata_batch_stop_not_authorized)))
        await("The search ended") { device.session == null }
        awaitNone(OnlineMetadataBatchBackTag)
        await(OnlineMetadataBatchDoneTag).performClick()
        awaitNone(OnlineMetadataBatchTag)
        compose.onNodeWithTag(SONGS).assertDoesNotExist()
    }

    // --- Leaving ---------------------------------------------------------------------------------------------------------------

    @Test fun whatWasChosenIsDiscardedOnlyOnPurpose() {
        createDevice().run {
            open()
            compare()
            select(1)
        }
        showLibrary()
        await(OnlineMetadataBatchCloseTag).performClick()
        await(hasText(text(R.string.online_metadata_batch_keep))).performClick()
        assertNotNull(device.session)
        compose.onNodeWithTag(OnlineMetadataBatchTag).assertIsDisplayed()
        Espresso.pressBack()
        await(OnlineMetadataBatchDiscardTag).performClick()
        onPage(onlineMetadataBatchMatchTag(0))
        assertTrue("Only the comparison was given up", device.places().size == 4)
        Espresso.pressBack()
        onPage(OnlineMetadataBatchSearchTag)
        Espresso.pressBack()
        awaitNone(OnlineMetadataBatchTag)
        assertNull(device.session)
    }

    @Test fun whatWasChosenForAnotherAlbumIsNotLostUnnoticedByClosingABatch() {
        createDevice(severalAlbums).run {
            open()
            match(index = 1)
            host.act { confirmSuggestions(session!!.discovery.groups[1].id) }
            compare()
            select(1, 2)
            confirmSelected()
        }
        showLibrary()
        assertResult(OnlineMetadataBatchOutcome.WRITTEN, 2)
        await(OnlineMetadataBatchDoneTag).performClick()
        await(hasText(text(R.string.online_metadata_batch_discard_others_body))).assertIsDisplayed()
        await(hasText(text(R.string.online_metadata_batch_keep))).performClick()
        await(OnlineMetadataBatchRunTag)
        assertEquals("Still there", setOf(3, 4), device.places(1).keys)
        await(OnlineMetadataBatchCloseTag).performClick()
        await(OnlineMetadataBatchDiscardTag).performClick()
        awaitNone(OnlineMetadataBatchTag)
        assertNull(device.session)
        assertEquals("Closing changes no file", listOf(1, 2), device.files.written.map { it.first })
    }

    // --- Layouts ----------------------------------------------------------------------------------------------------------------

    @Test fun sideBySideTheAlbumsStayBesideTheOneThatIsWorkedOn() {
        createDevice(severalAlbums).open()
        show(OnlineLyricsSearchLayout.EXPANDED)
        await(hasText(text(R.string.online_metadata_batch_choose_album))).assertIsDisplayed()
        inGroups(0).performClick()
        onPage(OnlineMetadataBatchSearchTag)
        compose.onNodeWithTag(OnlineMetadataBatchGroupsTag).assertIsDisplayed()
        compose.onNodeWithText(text(R.string.online_metadata_batch_back_to_albums)).assertDoesNotExist()
        compose.onNodeWithTag(OnlineMetadataBatchGroupsTag).performScrollToNode(hasTestTag(OnlineMetadataSyntheticNoticeTag))
        compose.onAllNodesWithTag(OnlineMetadataSyntheticNoticeTag).assertCountEquals(1)
    }

    @Test fun withLargeTextInALowWindowEverythingCanBeReached() = assertReachable(OnlineLyricsSearchLayout.COMPACT, isShort = true)

    @Test fun withLargeTextSideBySideEverythingCanBeReached() = assertReachable(OnlineLyricsSearchLayout.EXPANDED, isShort = false)

    private fun assertReachable(layout: OnlineLyricsSearchLayout, isShort: Boolean) {
        createDevice().run {
            open()
            match()
        }
        show(layout, fontScale = 2f, isShort = isShort)
        compose.onNodeWithTag(OnlineMetadataBatchSyntheticTag).assertIsDisplayed()
        onPage(OnlineMetadataSyntheticNoticeTag)
        onPage(OnlineMetadataBatchAcceptAllTag).assertHeightIsAtLeast(48.dp).performClick()
        onPage(onlineMetadataBatchClearTag(3)).assertIsDisplayed()
        await(hasTestTag(OnlineMetadataBatchCompareButtonTag) and isEnabled()).assertIsDisplayed().performClick()
        onPage(onlineMetadataBatchIncludeTag("album", true)).assertHeightIsAtLeast(48.dp).performClick()
        onPage(onlineMetadataBatchShortcutTag("album", OnlineMetadataSelectionShortcut.ALL_AVAILABLE)).performClick()
        await(hasTestTag(OnlineMetadataBatchReviewButtonTag) and isEnabled()).assertIsDisplayed().performClick()
        await(OnlineMetadataBatchReviewTag)
        compose.onNodeWithTag(OnlineMetadataBatchSyntheticTag).assertIsDisplayed()
        val review = (device.session!!.decision as OnlineMetadataBatchDecision.Confirming).review
        review.required.forEach {
            listed(OnlineMetadataBatchReviewTag, hasTestTag(onlineMetadataBatchAcknowledgeTag(it))).assertIsDisplayed().performClick()
        }
        await(hasTestTag(OnlineMetadataBatchConfirmTag) and isEnabled()).assertIsDisplayed().performClick()
        assertResult(OnlineMetadataBatchOutcome.WRITTEN, 4)
        compose.onNodeWithTag(OnlineMetadataBatchDoneTag).assertIsDisplayed()
    }

    private companion object {
        const val ALBUM = "test_find_album"
        const val SONGS = "test_find_songs"
    }
}
