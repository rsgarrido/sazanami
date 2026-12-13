package io.github.rsgarrido.sazanami.ui

import androidx.activity.ComponentActivity
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import io.github.rsgarrido.sazanami.R
import io.github.rsgarrido.sazanami.mediaaccess.MediaAccessPolicy
import io.github.rsgarrido.sazanami.mediaaccess.MediaAccessState
import io.github.rsgarrido.sazanami.mediaaccess.MediaPermissions
import io.github.rsgarrido.sazanami.ui.theme.SazanamiTheme
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test

class LibraryStartupWelcomeTest {
    @get:Rule
    val composeRule = createAndroidComposeRule<ComponentActivity>()

    @Test
    fun firstRequestKeepsReassuranceAndActionReachableAtLargeTextSize() {
        var requests = 0
        composeRule.setContent {
            SazanamiTheme {
                CompositionLocalProvider(
                    LocalDensity provides Density(LocalDensity.current.density, fontScale = 2f)
                ) {
                    Box(Modifier.size(width = 320.dp, height = 240.dp)) {
                        Welcome(onRequest = { requests++ })
                    }
                }
            }
        }

        node(R.string.app_name).assertIsDisplayed()
        node(R.string.startup_tagline).performScrollTo().assertIsDisplayed()
        node(R.string.startup_audio_privacy).performScrollTo().assertIsDisplayed()
        composeRule.runOnIdle { assertEquals(0, requests) }
        node(R.string.startup_grant_music_access).performScrollTo().assertIsDisplayed().performClick()
        composeRule.runOnIdle { assertEquals(1, requests) }
    }

    @Test
    fun aRetryableDenialOffersAnotherPermissionRequest() {
        var requests = 0
        var settingsOpens = 0
        composeRule.setContent {
            SazanamiTheme {
                Welcome(
                    state = audioAccessState(requested = true),
                    onRequest = { requests++ },
                    onOpenSettings = { settingsOpens++ }
                )
            }
        }

        node(R.string.startup_audio_denied).performScrollTo().assertIsDisplayed()
        node(R.string.startup_try_again).performScrollTo().performClick()
        composeRule.runOnIdle {
            assertEquals(1, requests)
            assertEquals(0, settingsOpens)
        }
    }

    @Test
    fun aPermanentDenialOpensAppSettings() {
        var requests = 0
        var settingsOpens = 0
        composeRule.setContent {
            SazanamiTheme {
                Welcome(
                    state = audioAccessState(requested = true, permanentlyDenied = true),
                    onRequest = { requests++ },
                    onOpenSettings = { settingsOpens++ }
                )
            }
        }

        node(R.string.startup_audio_settings).performScrollTo().assertIsDisplayed()
        node(R.string.settings_open_app_settings).performScrollTo().performClick()
        composeRule.runOnIdle {
            assertEquals(0, requests)
            assertEquals(1, settingsOpens)
        }
    }

    @Test
    fun revokedPermissionShowsRecoveryCopyWithoutClaimingDenial() {
        var requests = 0
        composeRule.setContent {
            SazanamiTheme {
                Welcome(state = audioAccessState(previouslyGranted = true), onRequest = { requests++ })
            }
        }

        node(R.string.startup_audio_revoked).performScrollTo().assertIsDisplayed()
        node(R.string.startup_audio_denied).assertDoesNotExist()
        node(R.string.startup_grant_music_access).performScrollTo().performClick()
        composeRule.runOnIdle { assertEquals(1, requests) }
    }

    @Composable
    private fun Welcome(
        state: MediaAccessState = audioAccessState(),
        onRequest: () -> Unit,
        onOpenSettings: () -> Unit = {}
    ) {
        LibraryStartupScreen(
            stage = LibraryStartupStage.PERMISSION,
            mediaAccessState = state,
            onRequestAudioAccess = onRequest,
            onOpenAppSettings = onOpenSettings,
            onRetry = {}
        )
    }

    private fun node(resource: Int) = composeRule.onNodeWithText(composeRule.activity.getString(resource))

    private fun audioAccessState(
        requested: Boolean = false,
        permanentlyDenied: Boolean = false,
        previouslyGranted: Boolean = false
    ): MediaAccessState {
        val audioPermission = setOf(MediaPermissions.READ_MEDIA_AUDIO)
        return MediaAccessPolicy.evaluate(
            sdkInt = 33,
            grantedPermissions = emptySet(),
            requestedPermissions = if (requested) audioPermission else emptySet(),
            permissionsWithRationale = if (requested && !permanentlyDenied) audioPermission else emptySet(),
            permanentlyDeniedPermissions = if (permanentlyDenied) audioPermission else emptySet(),
            previouslyGrantedPermissions = if (previouslyGranted) audioPermission else emptySet()
        )
    }
}
