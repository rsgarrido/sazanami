package io.github.rsgarrido.sazanami.mediaaccess

import android.content.Context

internal enum class PermissionOutcome {
    GRANTED,
    DENIED,
    PERMANENTLY_DENIED
}

/** This store is excluded from cloud backup and device transfer. Legacy history may be restored. */
internal class InstallationPermissionHistory(context: Context) {
    private val preferences = context.getSharedPreferences(
        "installation_media_access_permissions",
        Context.MODE_PRIVATE
    )

    fun read(permission: String): PermissionOutcome? {
        val stored = preferences.getString(permission, null)
        return PermissionOutcome.entries.firstOrNull { it.name == stored }
    }

    fun record(permission: String, outcome: PermissionOutcome) {
        if (read(permission) != outcome) {
            preferences.edit().putString(permission, outcome.name).apply()
        }
    }

    fun allowRetryAfterSettings(permission: String) {
        if (read(permission) == PermissionOutcome.PERMANENTLY_DENIED) {
            record(permission, PermissionOutcome.DENIED)
        }
    }

    fun evaluate(
        sdkInt: Int,
        grantedPermissions: Set<String>,
        permissionsWithRationale: Set<String>
    ): MediaAccessState {
        grantedPermissions.forEach { record(it, PermissionOutcome.GRANTED) }
        val audioPermissions = MediaAccessPolicy.requirementsFor(sdkInt).requiredAudioPermissions
        val outcomes = audioPermissions.associateWith(::read)
        return MediaAccessPolicy.evaluate(
            sdkInt = sdkInt,
            grantedPermissions = grantedPermissions,
            requestedPermissions = outcomes.filterValues { outcome ->
                outcome == PermissionOutcome.DENIED || outcome == PermissionOutcome.PERMANENTLY_DENIED
            }.keys,
            permissionsWithRationale = permissionsWithRationale,
            permanentlyDeniedPermissions = outcomes.filterValues { it == PermissionOutcome.PERMANENTLY_DENIED }.keys,
            previouslyGrantedPermissions = outcomes.filterValues { it == PermissionOutcome.GRANTED }.keys
        )
    }
}
