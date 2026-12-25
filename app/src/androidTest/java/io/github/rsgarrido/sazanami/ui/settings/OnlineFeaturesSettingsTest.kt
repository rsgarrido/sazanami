package io.github.rsgarrido.sazanami.ui.settings

import androidx.activity.ComponentActivity
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.requiredSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.assertHasClickAction
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertIsOff
import androidx.compose.ui.test.assertIsOn
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasScrollAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isDialog
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import androidx.test.espresso.Espresso
import io.github.rsgarrido.sazanami.R
import io.github.rsgarrido.sazanami.online.OnlineConsentLoadStatus
import io.github.rsgarrido.sazanami.online.OnlineDisclosure
import io.github.rsgarrido.sazanami.online.OnlineFeature
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test

/** The screen is stateless; consent behavior is covered by OnlineSettingsControllerTest. */
class OnlineFeaturesSettingsTest {
    @get:Rule val compose = createAndroidComposeRule<ComponentActivity>()

    private val current = OnlineDisclosure.CURRENT_VERSION
    private val loadedOff = OnlineSettingsUiState(
        loadStatus = OnlineConsentLoadStatus.LOADED,
        disclosureVersion = current
    )
    private val state = mutableStateOf(loadedOff)
    private val widthState = mutableStateOf(1400.dp)
    private val enables = mutableListOf<Int>()
    private val actions = mutableListOf<String>()

    private fun text(id: Int) = compose.activity.getString(id)

    private fun show(windowed: Boolean = false) {
        compose.setContent {
            MaterialTheme {
                val content = @Composable {
                    OnlineFeaturesSettingsContent(
                        state = state.value,
                        onBack = { actions += "back" },
                        onEnable = { enables += it },
                        onDisable = { actions += "disable" },
                        onUnmeteredOnlyChanged = { actions += "unmetered:$it" },
                        onFeatureChanged = { feature, on -> actions += "feature:${feature.storageId}:$on" },
                        onClearTemporaryData = { actions += "clear" }
                    )
                }
                if (!windowed) {
                    content()
                } else {
                    // Fit logical tablet constraints onto a phone test device, as in SettingsAdaptiveLayoutTest.
                    CompositionLocalProvider(LocalDensity provides Density(0.25f, 1.5f)) {
                        Box(Modifier.requiredSize(widthState.value, 320.dp).testTag("online-window")) { content() }
                    }
                }
            }
        }
    }

    private fun masterSwitch() = compose.onNodeWithContentDescription(text(R.string.online_settings_master))

    private fun disclosureTitle() =
        compose.onNode(hasText(text(R.string.online_disclosure_title)) and hasAnyAncestor(isDialog()))

    @Test fun defaultOffShowsNoNetworkOrFeatureControls() {
        show()
        masterSwitch().assertIsOff().assertIsEnabled()
        compose.onNodeWithText(text(R.string.online_settings_master_off)).assertIsDisplayed()
        compose.onNodeWithText(text(R.string.online_settings_no_features)).performScrollTo().assertIsDisplayed()
        compose.onNodeWithText(text(R.string.online_settings_unmetered_only)).assertDoesNotExist()
        compose.onNodeWithText(text(R.string.online_settings_features_section)).assertDoesNotExist()
        compose.onNodeWithText(text(R.string.online_settings_temporary_section)).assertDoesNotExist()
        disclosureTitle().assertDoesNotExist()
    }

    @Test fun enablingShowsTheDisclosureAndDecliningLeavesOnlineOff() {
        show()
        masterSwitch().performClick()
        disclosureTitle().assertIsDisplayed()
        listOf(
            R.string.online_disclosure_intro,
            R.string.online_disclosure_user_initiated,
            R.string.online_disclosure_shared,
            R.string.online_disclosure_not_uploaded,
            R.string.online_disclosure_offline,
            R.string.online_disclosure_disable
        ).forEach { compose.onNode(hasText(text(it)) and hasAnyAncestor(isDialog())).assertExists() }
        masterSwitch().assertIsOff()

        compose.onNodeWithText(text(R.string.online_disclosure_decline)).performClick()
        disclosureTitle().assertDoesNotExist()
        masterSwitch().assertIsOff()

        masterSwitch().performClick()
        disclosureTitle().assertIsDisplayed()
        Espresso.pressBack()
        disclosureTitle().assertDoesNotExist()
        masterSwitch().assertIsOff()
        compose.runOnIdle {
            assertTrue("Closing or declining never grants consent", enables.isEmpty())
            assertTrue(actions.isEmpty())
        }
    }

    @Test fun acceptingAcknowledgesTheShownDisclosureVersionOnly() {
        show()
        masterSwitch().performClick()
        compose.onNodeWithText(text(R.string.online_disclosure_accept)).performClick()
        disclosureTitle().assertDoesNotExist()
        compose.runOnIdle {
            assertEquals(listOf(current), enables)
            // The switch follows the effective state, not the tap.
            state.value = state.value.copy(masterChange = OnlineMasterChange.ENABLING)
        }
        masterSwitch().assertIsOff().assertIsNotEnabled()
        compose.onNodeWithText(text(R.string.online_settings_turning_on)).assertIsDisplayed()
        compose.runOnIdle { state.value = state.value.copy(masterChange = null, onlineEnabled = true) }
        masterSwitch().assertIsOn().assertIsEnabled()
        compose.onNodeWithText(text(R.string.online_settings_master_on)).assertIsDisplayed()
    }

    @Test fun aDisclosureThatIsNoLongerCurrentCannotBeAccepted() {
        show()
        masterSwitch().performClick()
        disclosureTitle().assertIsDisplayed()
        compose.runOnIdle { state.value = state.value.copy(disclosureVersion = current + 1) }
        disclosureTitle().assertDoesNotExist()
        compose.runOnIdle { assertTrue(enables.isEmpty()) }
    }

    @Test fun disablingRevokesWithoutAConfirmation() {
        state.value = loadedOff.copy(onlineEnabled = true)
        show()
        masterSwitch().assertIsOn().performClick()
        disclosureTitle().assertDoesNotExist()
        compose.runOnIdle { assertEquals(listOf("disable"), actions) }
    }

    @Test fun loadingAndLoadFailureKeepOnlineOff() {
        state.value = OnlineSettingsUiState(disclosureVersion = current)
        show()
        masterSwitch().assertIsOff().assertIsNotEnabled()
        compose.onNodeWithText(text(R.string.online_settings_loading)).assertIsDisplayed()

        compose.runOnIdle { state.value = loadedOff.copy(loadStatus = OnlineConsentLoadStatus.FAILED) }
        masterSwitch().assertIsOff().assertIsEnabled()
        compose.onNodeWithText(text(R.string.online_settings_load_failed)).assertIsDisplayed()
    }

    @Test fun failuresAreReportedAccurately() {
        state.value = loadedOff.copy(failure = OnlineSettingsFailure.ENABLE_FAILED)
        show()
        compose.onNodeWithText(text(R.string.online_settings_enable_failed)).assertIsDisplayed()
        masterSwitch().assertIsOff()

        compose.runOnIdle { state.value = loadedOff.copy(revocationNotSaved = true) }
        compose.onNodeWithText(text(R.string.online_settings_enable_failed)).assertDoesNotExist()
        compose.onNodeWithText(text(R.string.online_settings_disable_not_saved)).assertIsDisplayed()
        masterSwitch().assertIsOff()
        compose.onNodeWithText(text(R.string.online_settings_retry_save)).assertHasClickAction().performClick()
        compose.runOnIdle { assertEquals(listOf("disable"), actions) }

        compose.runOnIdle {
            state.value = loadedOff.copy(onlineEnabled = true, failure = OnlineSettingsFailure.NETWORK_NOT_SAVED)
        }
        compose.onNodeWithText(text(R.string.online_settings_save_failed)).performScrollTo().assertIsDisplayed()
    }

    @Test fun renewalIsExplainedWhenTheDisclosureChanged() {
        state.value = loadedOff.copy(disclosureRenewalRequired = true)
        show()
        compose.onNodeWithText(text(R.string.online_settings_disclosure_changed)).assertIsDisplayed()
        masterSwitch().assertIsOff().performClick()
        disclosureTitle().assertIsDisplayed()
    }

    @Test fun unmeteredOnlyReflectsStoredStateAndAppearsOnlyWhenOnline() {
        state.value = loadedOff.copy(onlineEnabled = true, unmeteredOnly = true)
        show()
        val unmetered = compose.onNodeWithContentDescription(text(R.string.online_settings_unmetered_only))
        unmetered.performScrollTo().assertIsOn().performClick()
        compose.onNodeWithText(text(R.string.online_settings_unmetered_only_summary)).assertIsDisplayed()
        compose.runOnIdle {
            assertEquals(listOf("unmetered:false"), actions)
            state.value = state.value.copy(savingUnmetered = true)
        }
        unmetered.assertIsNotEnabled()
        compose.runOnIdle { state.value = state.value.copy(onlineEnabled = false, savingUnmetered = false) }
        compose.onNodeWithContentDescription(text(R.string.online_settings_unmetered_only)).assertDoesNotExist()
    }

    @Test fun temporaryDataActionAppearsOnlyWhenThereIsData() {
        state.value = loadedOff.copy(onlineEnabled = true, hasTemporaryData = true)
        show()
        compose.onNodeWithText(text(R.string.online_settings_temporary_clear)).performScrollTo().performClick()
        compose.runOnIdle {
            assertEquals(listOf("clear"), actions)
            state.value = state.value.copy(clearingTemporaryData = true)
        }
        compose.onNodeWithText(text(R.string.online_settings_temporary_clearing)).assertIsNotEnabled()
        compose.runOnIdle {
            state.value = state.value.copy(
                clearingTemporaryData = false,
                hasTemporaryData = false,
                temporaryDataResult = OnlineTemporaryDataResult.CLEARED
            )
        }
        compose.onNodeWithText(text(R.string.online_settings_temporary_cleared)).performScrollTo().assertIsDisplayed()
        compose.onNodeWithText(text(R.string.online_settings_temporary_clear)).assertDoesNotExist()

        compose.runOnIdle { state.value = state.value.copy(temporaryDataResult = OnlineTemporaryDataResult.FAILED) }
        compose.onNodeWithText(text(R.string.online_settings_temporary_failed)).performScrollTo().assertIsDisplayed()
        compose.onNodeWithText(text(R.string.online_settings_temporary_clear)).assertIsEnabled()
    }

    // --- Lyrics category ------------------------------------------------------------------------

    private val lyricsSetting = OnlineFeatureSetting(
        feature = OnlineFeature.LYRICS,
        titleRes = R.string.online_settings_lyrics,
        summaryRes = R.string.online_settings_lyrics_summary,
        disclosure = OnlineLyricsDisclosure.content,
        // Any fixed main string stands in for the debug build's synthetic-results notice.
        developmentNoticeRes = R.string.online_lyrics_search_title
    )

    private fun lyricsSwitch() = compose.onNodeWithContentDescription(text(R.string.online_settings_lyrics))

    private fun lyricsDisclosureTitle() =
        compose.onNode(hasText(text(R.string.online_lyrics_disclosure_title)) and hasAnyAncestor(isDialog()))

    @Test fun turningLyricsOnRequiresAcceptingTheProviderDisclosure() {
        state.value = loadedOff.copy(onlineEnabled = true, features = listOf(OnlineFeatureSettingState(lyricsSetting, enabled = false, saving = false)))
        show()
        lyricsSwitch().performScrollTo().assertIsOff().performClick()
        lyricsDisclosureTitle().assertIsDisplayed()
        OnlineLyricsDisclosure.content.points.forEach {
            compose.onNode(hasText(text(it)) and hasAnyAncestor(isDialog())).assertExists()
        }
        compose.onNode(hasText(text(R.string.online_lyrics_search_title)) and hasAnyAncestor(isDialog())).assertExists()

        compose.onNodeWithText(text(R.string.online_disclosure_decline)).performClick()
        lyricsDisclosureTitle().assertDoesNotExist()
        lyricsSwitch().assertIsOff()
        compose.runOnIdle { assertTrue("Declining never enables the category", actions.isEmpty()) }

        lyricsSwitch().performClick()
        Espresso.pressBack()
        lyricsDisclosureTitle().assertDoesNotExist()
        compose.runOnIdle { assertTrue("Closing never enables the category", actions.isEmpty()) }

        lyricsSwitch().performClick()
        compose.onNodeWithText(text(R.string.online_disclosure_accept)).performClick()
        lyricsDisclosureTitle().assertDoesNotExist()
        compose.runOnIdle { assertEquals(listOf("feature:${OnlineFeature.LYRICS.storageId}:true"), actions) }
    }

    @Test fun aCategoryThatHasToBeAcceptedAnewSaysSoAndShowsItsDisclosureFirst() {
        val metadata = OnlineFeatureSetting(
            OnlineFeature.METADATA, R.string.online_settings_metadata, R.string.online_settings_metadata_summary,
            OnlineMetadataDisclosure.content
        )
        val item = OnlineFeatureSettingState(metadata, enabled = false, saving = false)
        state.value = loadedOff.copy(onlineEnabled = true, features = listOf(item))
        show()
        compose.onNodeWithText(text(R.string.online_settings_feature_disclosure_changed)).assertDoesNotExist()

        state.value = loadedOff.copy(onlineEnabled = true, features = listOf(item.copy(renewalRequired = true)))
        compose.onNodeWithText(text(R.string.online_settings_feature_disclosure_changed)).performScrollTo().assertIsDisplayed()
        compose.onNodeWithContentDescription(text(R.string.online_settings_metadata)).performScrollTo().assertIsOff().performClick()
        OnlineMetadataDisclosure.content.points.forEach {
            compose.onNode(hasText(text(it)) and hasAnyAncestor(isDialog())).assertExists()
        }
    }

    @Test fun lyricsTurnOffImmediatelyAndTheirDisclosureCanBeReread() {
        state.value = loadedOff.copy(onlineEnabled = true, features = listOf(OnlineFeatureSettingState(lyricsSetting, enabled = true, saving = false)))
        show()
        compose.onNodeWithText(text(R.string.online_lyrics_search_title)).performScrollTo().assertIsDisplayed()
        val privacy = text(R.string.online_settings_feature_privacy).format(text(R.string.online_settings_lyrics))
        compose.onNodeWithText(privacy).performScrollTo().assertHasClickAction().performClick()
        lyricsDisclosureTitle().assertIsDisplayed()
        // The provider's own policy is an explicit browser link; it is never opened or fetched here.
        compose.onNode(hasText(text(R.string.online_lyrics_privacy_policy_link)) and hasAnyAncestor(isDialog()))
            .assertHasClickAction()
        assertEquals("https://lrclib.net/privacy", OnlineLyricsDisclosure.content.privacyPolicy?.url)
        // Read-only once on: nothing to accept.
        compose.onNodeWithText(text(R.string.online_disclosure_accept)).assertDoesNotExist()
        compose.onNode(hasText(text(R.string.common_close)) and hasAnyAncestor(isDialog())).performClick()
        lyricsDisclosureTitle().assertDoesNotExist()

        lyricsSwitch().performScrollTo().assertIsOn().performClick()
        lyricsDisclosureTitle().assertDoesNotExist()
        compose.runOnIdle { assertEquals(listOf("feature:${OnlineFeature.LYRICS.storageId}:false"), actions) }
    }

    /**
     * This build's real catalog (empty in release builds; synthetic lyrics, artist pictures,
     * album artwork and metadata in debug builds), independent of the consent stored on the test device: the composed page in
     * SettingsAdaptiveLayoutTest follows whatever consent the device holds.
     */
    @Test fun thisBuildsCatalogIsListedOnlyWhileOnlineIsOn() {
        val catalog = OnlineFeatureSettingsCatalog.available()
        val features = catalog.map { OnlineFeatureSettingState(it, enabled = false, saving = false) }
        state.value = loadedOff.copy(features = features)
        show()
        compose.onNodeWithText(text(R.string.online_settings_features_section)).assertDoesNotExist()
        catalog.forEach { compose.onNodeWithContentDescription(text(it.titleRes)).assertDoesNotExist() }
        if (catalog.isEmpty()) {
            compose.onNodeWithText(text(R.string.online_settings_no_features)).performScrollTo().assertIsDisplayed()
        } else {
            compose.onNodeWithText(text(R.string.online_settings_no_features)).assertDoesNotExist()
        }

        compose.runOnIdle { state.value = loadedOff.copy(onlineEnabled = true, features = features) }
        if (catalog.isEmpty()) {
            compose.onNodeWithText(text(R.string.online_settings_features_section)).assertDoesNotExist()
            compose.onNodeWithText(text(R.string.online_settings_no_features)).performScrollTo().assertIsDisplayed()
        } else {
            compose.onNodeWithText(text(R.string.online_settings_features_section)).performScrollTo().assertIsDisplayed()
            catalog.forEach { compose.onNodeWithContentDescription(text(it.titleRes)).performScrollTo().assertIsOff() }
            compose.onNodeWithText(text(R.string.online_settings_no_features)).assertDoesNotExist()
        }
        // Showing the categories turns nothing on.
        compose.runOnIdle { assertTrue(actions.isEmpty() && enables.isEmpty()) }

        compose.runOnIdle { state.value = loadedOff.copy(features = features) }
        compose.onNodeWithText(text(R.string.online_settings_features_section)).assertDoesNotExist()
        catalog.forEach { compose.onNodeWithContentDescription(text(it.titleRes)).assertDoesNotExist() }
    }

    @Test fun wideLayoutsStayReadableAndKeepTheDisclosureOnResize() {
        show(windowed = true)
        // The readable maximum grows with the 1.5 font scale: 840dp * 1.5.
        assertEquals(1260f * 0.25f,
            compose.onNode(hasScrollAction()).fetchSemanticsNode().size.width.toFloat(), 1f)
        masterSwitch().performClick()
        disclosureTitle().assertIsDisplayed()
        compose.runOnIdle { widthState.value = 412.dp }
        disclosureTitle().assertIsDisplayed()
        compose.onNodeWithText(text(R.string.online_disclosure_decline)).performClick()
        masterSwitch().assertIsOff()
        compose.runOnIdle { assertTrue(enables.isEmpty()) }
    }
}
