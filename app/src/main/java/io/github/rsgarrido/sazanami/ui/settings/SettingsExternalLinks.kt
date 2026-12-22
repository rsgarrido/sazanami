package io.github.rsgarrido.sazanami.ui.settings

import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.widget.Toast
import io.github.rsgarrido.sazanami.R
import io.github.rsgarrido.sazanami.data.AlbumArtworkCatalogReference

internal object SettingsLinks {
    const val REPOSITORY = "https://github.com/rsgarrido/sazanami"
    const val BUG_REPORT = "$REPOSITORY/issues/new?template=bug_report.md"
    const val FEATURE_REQUEST = "$REPOSITORY/issues/new?template=feature_request.md"

    /** LRCLIB's own privacy policy, opened in the user's browser only when they ask for it. */
    const val LRCLIB_PRIVACY = "https://lrclib.net/privacy"

    /** MetaBrainz's (MusicBrainz's) and Wikimedia's privacy policies, opened only on request. */
    const val METABRAINZ_PRIVACY = "https://metabrainz.org/privacy"
    const val WIKIMEDIA_PRIVACY = "https://foundation.wikimedia.org/wiki/Policy:Privacy_policy"

    /** The Internet Archive's terms, which include its privacy policy; it stores the Cover Art Archive's images. */
    const val INTERNET_ARCHIVE_PRIVACY = "https://archive.org/about/terms.php"

    /**
     * The public MusicBrainz pages of saved online artwork, opened in the user's browser only on
     * request. Built only from an [AlbumArtworkCatalogReference], which synthetic artwork never has.
     */
    fun albumArtworkRelease(reference: AlbumArtworkCatalogReference): String =
        "https://musicbrainz.org/release/${reference.musicBrainzReleaseId}"

    fun albumArtworkReleaseImages(reference: AlbumArtworkCatalogReference): String =
        "https://musicbrainz.org/release/${reference.musicBrainzReleaseId}/cover-art"
}

internal fun openSettingsUrl(context: Context, url: String) {
    try {
        context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url)).apply {
            addCategory(Intent.CATEGORY_BROWSABLE)
        })
    } catch (_: ActivityNotFoundException) {
        Toast.makeText(context, R.string.settings_help_link_failure, Toast.LENGTH_SHORT).show()
    } catch (_: SecurityException) {
        Toast.makeText(context, R.string.settings_help_link_failure, Toast.LENGTH_SHORT).show()
    }
}
