package io.github.rsgarrido.sazanami.online.artistpictures

import io.github.rsgarrido.sazanami.online.wikimedia.CommonsImageMetadata
import java.net.URI
import java.net.URISyntaxException
import java.util.Locale

/** The license families an online artist picture may have. Anything else is never offered. */
enum class ArtistPictureLicenseFamily(
    /** Whether the creator must be credited wherever the picture is shown or shared. */
    val requiresAttribution: Boolean,
    /** Whether adaptations may only be shared under the same license. */
    val requiresShareAlike: Boolean
) {
    /** Creative Commons Zero: dedicated to the public domain. */
    CC0(requiresAttribution = false, requiresShareAlike = false),

    /** Stated by Commons to be in the public domain (e.g. by age or by the creator's release). */
    PUBLIC_DOMAIN(requiresAttribution = false, requiresShareAlike = false),

    CC_BY(requiresAttribution = true, requiresShareAlike = false),
    CC_BY_SA(requiresAttribution = true, requiresShareAlike = true)
}

/**
 * One recognized license, normalized from the file's Commons metadata. [deedUrl] is derived from
 * the license itself (never copied from the file description), so it always names exactly the
 * recognized license; public domain statements have none.
 */
class ArtistPictureLicense internal constructor(
    val family: ArtistPictureLicenseFamily,
    /** "1.0" for CC0, the CC BY/BY-SA version, or null for public domain. */
    val version: String?,
    /** Two-letter jurisdiction of a ported Creative Commons license, e.g. "de", or null. */
    val jurisdiction: String?
) {
    /** E.g. "CC BY-SA 4.0", "CC BY 3.0 DE", "CC0 1.0" or "Public domain". */
    val shortName: String
        get() = when (family) {
            ArtistPictureLicenseFamily.CC0 -> "CC0 $version"
            ArtistPictureLicenseFamily.PUBLIC_DOMAIN -> "Public domain"
            ArtistPictureLicenseFamily.CC_BY, ArtistPictureLicenseFamily.CC_BY_SA ->
                "CC ${ArtistPictureLicensing.creativeCommonsName(family)} $version" +
                    jurisdiction?.let { " ${it.uppercase(Locale.ROOT)}" }.orEmpty()
        }

    /** The license deed on creativecommons.org, for the user's browser only. */
    val deedUrl: String?
        get() = when (family) {
            ArtistPictureLicenseFamily.CC0 -> "${ArtistPictureLicensing.CREATIVE_COMMONS_BASE_URL}/publicdomain/zero/$version/"
            ArtistPictureLicenseFamily.PUBLIC_DOMAIN -> null
            ArtistPictureLicenseFamily.CC_BY, ArtistPictureLicenseFamily.CC_BY_SA ->
                "${ArtistPictureLicensing.CREATIVE_COMMONS_BASE_URL}/licenses/${ArtistPictureLicensing.creativeCommonsPath(family)}/" +
                    "$version/" + jurisdiction?.let { "$it/" }.orEmpty()
        }

    override fun equals(other: Any?): Boolean =
        other is ArtistPictureLicense && other.family == family && other.version == version && other.jurisdiction == jurisdiction

    override fun hashCode(): Int = (family.hashCode() * 31 + version.hashCode()) * 31 + jurisdiction.hashCode()

    override fun toString(): String = "ArtistPictureLicense($shortName)"
}

/** Why a file's licensing was not accepted. */
enum class ArtistPictureLicenseProblem {
    /** Neither a license code nor a license name was given. */
    MISSING,

    /** A license was named but is not one Sazanami recognizes (e.g. GFDL only, or a custom text). */
    UNRECOGNIZED,

    /** A recognized license that does not allow this use, e.g. NonCommercial or NoDerivatives. */
    NOT_PERMITTED,

    /** The code, name and link name different licenses or versions. */
    CONFLICTING,

    /** A Creative Commons license without a version. */
    VERSION_MISSING,

    /** The description says attribution is not required, contradicting an attribution license. */
    ATTRIBUTION_CONTRADICTED
}

sealed class ArtistPictureLicenseDecision {
    class Accepted internal constructor(val license: ArtistPictureLicense) : ArtistPictureLicenseDecision() {
        override fun toString(): String = "Accepted($license)"
    }

    class Rejected internal constructor(val problem: ArtistPictureLicenseProblem) : ArtistPictureLicenseDecision() {
        override fun toString(): String = "Rejected($problem)"
    }
}

/**
 * Fail-closed license classification of Commons file metadata. A file is accepted only when its
 * license code or name identifies one of the [ArtistPictureLicenseFamily] licenses, and every
 * signal the description gives (code, name and license link) agrees on the family, version and
 * jurisdiction. Unknown, ambiguous or contradictory licensing is rejected, never guessed.
 */
internal object ArtistPictureLicensing {
    internal const val CREATIVE_COMMONS_HOST = "creativecommons.org"
    internal const val CREATIVE_COMMONS_BASE_URL = "https://$CREATIVE_COMMONS_HOST"

    private val VERSIONS = setOf("1.0", "2.0", "2.5", "3.0", "4.0")
    /** Ported licenses exist for versions before 4.0 only. */
    private val PORTED_VERSIONS = setOf("1.0", "2.0", "2.5", "3.0")
    private val VERSION = Regex("^[0-9]\\.[0-9]$")
    private val JURISDICTION = Regex("^[a-z]{2}$")
    private val TOKEN_SEPARATORS = Regex("[\\s_-]+")
    private val CC0_TOKENS = setOf(listOf("cc0"), listOf("cc0", "1.0"), listOf("cc", "zero"))
    private val PUBLIC_DOMAIN_TOKENS = setOf(listOf("pd"), listOf("public", "domain"))
    private val DEED_SUFFIX = "(?:/(?:deed|legalcode)(?:\\.[a-z-]{2,10})?)?/?"
    private val DEED_PATH = Regex("^/licenses/(by|by-sa)/([0-9]\\.[0-9])(?:/([a-z]{2}))?$DEED_SUFFIX$")
    private val RESTRICTIVE_DEED_PATH = Regex("^/licenses/by-(?:nc|nd)[a-z-]*(?:/.*)?$")
    private val CC0_PATH = Regex("^/publicdomain/zero/1\\.0$DEED_SUFFIX$")
    private val PUBLIC_DOMAIN_MARK_PATH = Regex("^/publicdomain/mark/1\\.0$DEED_SUFFIX$")

    private sealed class Signal {
        data class Known(val family: ArtistPictureLicenseFamily, val version: String?, val jurisdiction: String?) : Signal()

        /** A Creative Commons license with NonCommercial or NoDerivatives terms. */
        data object Restrictive : Signal()

        /** CC BY or BY-SA without a version: which license text applies is unknown. */
        data object Versionless : Signal()

        data object Unknown : Signal()
    }

    fun classify(metadata: CommonsImageMetadata): ArtistPictureLicenseDecision {
        val code = metadata.licenseCode?.let(::fromText)
        val name = metadata.licenseShortName?.let(::fromText)
        val link = metadata.licenseUrl?.let(::fromLink)
        if (code == null && name == null) return rejected(ArtistPictureLicenseProblem.MISSING)
        val signals = listOfNotNull(code, name, link)
        if (Signal.Restrictive in signals) return rejected(ArtistPictureLicenseProblem.NOT_PERMITTED)
        // A license is identified by its code or name; a link alone never decides it.
        if (code == Signal.Unknown || name == Signal.Unknown) return rejected(ArtistPictureLicenseProblem.UNRECOGNIZED)
        if (Signal.Versionless in signals) return rejected(ArtistPictureLicenseProblem.VERSION_MISSING)
        val identified = listOfNotNull(code, name).filterIsInstance<Signal.Known>().distinct()
        if (identified.size != 1) return rejected(ArtistPictureLicenseProblem.CONFLICTING)
        val license = identified.single()
        when (link) {
            null, license -> Unit
            // Public domain statements often link to an explanatory page rather than a deed.
            Signal.Unknown -> if (license.family != ArtistPictureLicenseFamily.PUBLIC_DOMAIN) {
                return rejected(ArtistPictureLicenseProblem.CONFLICTING)
            }
            else -> return rejected(ArtistPictureLicenseProblem.CONFLICTING)
        }
        if (license.family.requiresAttribution && metadata.attributionRequired == false) {
            return rejected(ArtistPictureLicenseProblem.ATTRIBUTION_CONTRADICTED)
        }
        return ArtistPictureLicenseDecision.Accepted(ArtistPictureLicense(license.family, license.version, license.jurisdiction))
    }

    internal fun creativeCommonsName(family: ArtistPictureLicenseFamily): String = when (family) {
        ArtistPictureLicenseFamily.CC_BY -> "BY"
        ArtistPictureLicenseFamily.CC_BY_SA -> "BY-SA"
        else -> error("Not an attribution license")
    }

    internal fun creativeCommonsPath(family: ArtistPictureLicenseFamily): String = when (family) {
        ArtistPictureLicenseFamily.CC_BY -> "by"
        ArtistPictureLicenseFamily.CC_BY_SA -> "by-sa"
        else -> error("Not an attribution license")
    }

    private fun rejected(problem: ArtistPictureLicenseProblem) = ArtistPictureLicenseDecision.Rejected(problem)

    /**
     * A license code ("cc-by-sa-4.0", "cc0", "pd") or short name ("CC BY-SA 4.0", "CC BY 3.0 de",
     * "Public domain"), compared as lowercase tokens so both notations read alike.
     */
    private fun fromText(text: String): Signal {
        val tokens = text.trim().lowercase(Locale.ROOT).split(TOKEN_SEPARATORS).filter(String::isNotEmpty)
        if (tokens in CC0_TOKENS) return Signal.Known(ArtistPictureLicenseFamily.CC0, "1.0", null)
        if (tokens in PUBLIC_DOMAIN_TOKENS) return Signal.Known(ArtistPictureLicenseFamily.PUBLIC_DOMAIN, null, null)
        if (tokens.size < 2 || tokens[0] != "cc" || tokens[1] != "by") return Signal.Unknown
        if ("nc" in tokens || "nd" in tokens) return Signal.Restrictive
        val shareAlike = tokens.getOrNull(2) == "sa"
        val rest = tokens.drop(if (shareAlike) 3 else 2)
        val family = if (shareAlike) ArtistPictureLicenseFamily.CC_BY_SA else ArtistPictureLicenseFamily.CC_BY
        return when {
            rest.isEmpty() -> Signal.Versionless
            rest.size == 1 && VERSION.matches(rest[0]) -> creativeCommons(family, rest[0], null)
            rest.size == 2 && VERSION.matches(rest[0]) && JURISDICTION.matches(rest[1]) -> creativeCommons(family, rest[0], rest[1])
            else -> Signal.Unknown
        }
    }

    /** Only creativecommons.org deeds identify a license; any other link is [Signal.Unknown]. */
    private fun fromLink(text: String): Signal {
        val uri = try {
            URI(text.trim())
        } catch (_: URISyntaxException) {
            return Signal.Unknown
        }
        val host = uri.host?.lowercase(Locale.ROOT)
        if (uri.scheme?.lowercase(Locale.ROOT) != "https" || (host != CREATIVE_COMMONS_HOST && host != "www.$CREATIVE_COMMONS_HOST")) {
            return Signal.Unknown
        }
        val path = uri.path.orEmpty().lowercase(Locale.ROOT)
        if (RESTRICTIVE_DEED_PATH.matches(path)) return Signal.Restrictive
        if (CC0_PATH.matches(path)) return Signal.Known(ArtistPictureLicenseFamily.CC0, "1.0", null)
        if (PUBLIC_DOMAIN_MARK_PATH.matches(path)) return Signal.Known(ArtistPictureLicenseFamily.PUBLIC_DOMAIN, null, null)
        val match = DEED_PATH.matchEntire(path) ?: return Signal.Unknown
        val family = if (match.groupValues[1] == "by") ArtistPictureLicenseFamily.CC_BY else ArtistPictureLicenseFamily.CC_BY_SA
        return creativeCommons(family, match.groupValues[2], match.groupValues[3].ifEmpty { null })
    }

    private fun creativeCommons(family: ArtistPictureLicenseFamily, version: String, jurisdiction: String?): Signal = when {
        version !in VERSIONS -> Signal.Unknown
        jurisdiction != null && version !in PORTED_VERSIONS -> Signal.Unknown
        else -> Signal.Known(family, version, jurisdiction)
    }
}
