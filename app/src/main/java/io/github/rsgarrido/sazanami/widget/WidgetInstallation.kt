package io.github.rsgarrido.sazanami.widget

import android.content.Context
import android.util.AtomicFile
import java.io.File
import java.io.IOException
import java.util.UUID

/** A restored preference file cannot carry this installation's identity with it. */
internal object WidgetInstallation {
    private var cachedIdentity: Pair<File, String>? = null

    @Synchronized
    fun identity(context: Context): String? {
        val path = File(context.noBackupFilesDir, "widget_installation")
        cachedIdentity?.let { (storedPath, identity) -> if (storedPath == path) return identity }
        val marker = AtomicFile(path)
        try {
            val existing = String(marker.readFully(), Charsets.UTF_8)
            if (existing.isNotBlank()) {
                cachedIdentity = path to existing
                return existing
            }
        } catch (_: IOException) {
            // A new installation has no marker yet.
        }
        val identity = UUID.randomUUID().toString()
        val stream = try {
            marker.startWrite()
        } catch (_: IOException) {
            return null
        }
        try {
            stream.write(identity.toByteArray(Charsets.UTF_8))
            marker.finishWrite(stream)
        } catch (_: IOException) {
            marker.failWrite(stream)
            return null
        }
        val persisted = runCatching { String(marker.readFully(), Charsets.UTF_8) }.getOrNull()
        if (persisted != identity) return null
        cachedIdentity = path to identity
        return identity
    }
}
