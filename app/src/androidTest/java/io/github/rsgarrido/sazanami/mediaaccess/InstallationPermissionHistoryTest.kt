package io.github.rsgarrido.sazanami.mediaaccess

import android.content.Context
import android.content.ContextWrapper
import android.content.SharedPreferences
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import java.util.UUID
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class InstallationPermissionHistoryTest {
    private val base = ApplicationProvider.getApplicationContext<Context>()
    private val prefix = "permission-history-${UUID.randomUUID()}-"
    private val context = object : ContextWrapper(base) {
        override fun getSharedPreferences(name: String, mode: Int): SharedPreferences =
            super.getSharedPreferences(prefix + name, mode)
    }

    @After
    fun removeFixturePreferences() {
        base.deleteSharedPreferences(prefix + "media_access_permissions")
        base.deleteSharedPreferences(prefix + "installation_media_access_permissions")
    }

    @Test
    fun restoredLegacyDenialHistoryDoesNotAffectTheWelcome() {
        context.getSharedPreferences("media_access_permissions", Context.MODE_PRIVATE).edit()
            .putBoolean(permission, true)
            .putBoolean("permanently_denied:$permission", true)
            .commit()

        val state = InstallationPermissionHistory(context).evaluate(
            sdkInt = 33, grantedPermissions = emptySet(), permissionsWithRationale = setOf(permission)
        )
        assertEquals(PermissionAccess.REQUESTABLE, state.audioAccess)
        assertFalse(state.audioPermissionRequested)
        assertFalse(state.audioPermissionWasGranted)
    }

    @Test
    fun localDenialPersistsAndSettingsCanRestoreAccess() {
        val history = InstallationPermissionHistory(context)
        history.record(permission, PermissionOutcome.DENIED)
        assertEquals(PermissionAccess.DENIED, evaluate(history).audioAccess)

        history.record(permission, PermissionOutcome.PERMANENTLY_DENIED)
        val reopened = InstallationPermissionHistory(context)
        assertEquals(PermissionAccess.PERMANENTLY_DENIED, evaluate(reopened).audioAccess)

        reopened.allowRetryAfterSettings(permission)
        assertEquals(PermissionAccess.DENIED, evaluate(reopened).audioAccess)
        assertTrue(evaluate(reopened, granted = setOf(permission)).hasAudioAccess)

        val revoked = evaluate(InstallationPermissionHistory(context))
        assertEquals(PermissionAccess.REQUESTABLE, revoked.audioAccess)
        assertTrue(revoked.audioPermissionWasGranted)
        assertFalse(revoked.audioPermissionRequested)
    }

    private fun evaluate(history: InstallationPermissionHistory, granted: Set<String> = emptySet()) =
        history.evaluate(sdkInt = 33, grantedPermissions = granted, permissionsWithRationale = emptySet())

    private val permission = MediaPermissions.READ_MEDIA_AUDIO
}
