package io.github.rsgarrido.sazanami.online.artistpictures

import io.github.rsgarrido.sazanami.online.artistpictures.ArtistPictureFixtures.metadata
import io.github.rsgarrido.sazanami.online.wikimedia.CommonsImageMetadata
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ArtistPictureLicensingTest {
    private fun accepted(metadata: CommonsImageMetadata): ArtistPictureLicense {
        val decision = ArtistPictureLicensing.classify(metadata)
        assertTrue("Expected acceptance, got $decision", decision is ArtistPictureLicenseDecision.Accepted)
        return (decision as ArtistPictureLicenseDecision.Accepted).license
    }

    private fun problem(metadata: CommonsImageMetadata): ArtistPictureLicenseProblem {
        val decision = ArtistPictureLicensing.classify(metadata)
        assertTrue("Expected rejection, got $decision", decision is ArtistPictureLicenseDecision.Rejected)
        return (decision as ArtistPictureLicenseDecision.Rejected).problem
    }

    @Test fun creativeCommonsAttributionLicensesAreRecognizedWithTheirVersion() {
        val bySa = accepted(metadata())
        assertEquals(ArtistPictureLicenseFamily.CC_BY_SA, bySa.family)
        assertEquals("4.0", bySa.version)
        assertNull(bySa.jurisdiction)
        assertEquals("CC BY-SA 4.0", bySa.shortName)
        assertEquals("https://creativecommons.org/licenses/by-sa/4.0/", bySa.deedUrl)
        assertTrue(bySa.family.requiresAttribution)
        assertTrue(bySa.family.requiresShareAlike)

        val by = accepted(metadata("CC BY 2.5", "https://creativecommons.org/licenses/by/2.5/deed.en", "cc-by-2.5", usageTerms = null))
        assertEquals(ArtistPictureLicenseFamily.CC_BY, by.family)
        assertEquals("CC BY 2.5", by.shortName)
        assertEquals("https://creativecommons.org/licenses/by/2.5/", by.deedUrl)
        assertFalse(by.family.requiresShareAlike)

        listOf("1.0", "2.0", "3.0").forEach { version ->
            assertEquals(version, accepted(metadata("CC BY-SA $version", null, "cc-by-sa-$version")).version)
        }
    }

    @Test fun portedLicensesKeepTheirJurisdiction() {
        val ported = accepted(metadata("CC BY-SA 3.0 de", "https://creativecommons.org/licenses/by-sa/3.0/de/deed.en", "cc-by-sa-3.0-de"))
        assertEquals("de", ported.jurisdiction)
        assertEquals("CC BY-SA 3.0 DE", ported.shortName)
        assertEquals("https://creativecommons.org/licenses/by-sa/3.0/de/", ported.deedUrl)
        // There are no ported 4.0 licenses.
        assertEquals(ArtistPictureLicenseProblem.UNRECOGNIZED, problem(metadata("CC BY 4.0 de", null, "cc-by-4.0-de")))
        // The unported and the ported license are different licenses.
        assertEquals(
            ArtistPictureLicenseProblem.CONFLICTING,
            problem(metadata("CC BY-SA 3.0", null, "cc-by-sa-3.0-de"))
        )
    }

    @Test fun publicDomainAndCc0NeedNoAttribution() {
        val cc0 = accepted(metadata("CC0", "https://creativecommons.org/publicdomain/zero/1.0/deed.en", "cc0", artist = null, attributionRequired = false))
        assertEquals(ArtistPictureLicenseFamily.CC0, cc0.family)
        assertEquals("CC0 1.0", cc0.shortName)
        assertEquals("https://creativecommons.org/publicdomain/zero/1.0/", cc0.deedUrl)
        assertFalse(cc0.family.requiresAttribution)

        val pd = accepted(metadata("Public domain", null, "pd", artist = null, attributionRequired = false, copyrighted = false))
        assertEquals(ArtistPictureLicenseFamily.PUBLIC_DOMAIN, pd.family)
        assertEquals("Public domain", pd.shortName)
        assertNull(pd.deedUrl)
        assertNull(pd.version)
        // A public domain statement may link to an explanation instead of a deed.
        accepted(metadata("Public domain", "https://commons.wikimedia.org/wiki/Commons:Public_domain", "pd"))
        accepted(metadata("Public domain", "https://creativecommons.org/publicdomain/mark/1.0/", "pd"))
    }

    @Test fun eitherTheCodeOrTheNameIsEnough() {
        assertEquals("4.0", accepted(metadata(licenseShortName = null, licenseUrl = null)).version)
        assertEquals("4.0", accepted(metadata(licenseCode = null, licenseUrl = null)).version)
        assertEquals("4.0", accepted(metadata(licenseShortName = "cc-by-sa-4.0", licenseCode = "CC BY-SA 4.0")).version)
    }

    @Test fun missingOrUnknownLicensesAreRejected() {
        assertEquals(ArtistPictureLicenseProblem.MISSING, problem(metadata(null, null, null)))
        // A link alone does not identify a license.
        assertEquals(ArtistPictureLicenseProblem.MISSING, problem(metadata(null, "https://creativecommons.org/licenses/by/4.0/", null)))
        listOf(
            "GFDL" to "gfdl",
            "Attribution" to "attribution",
            "Copyrighted free use" to "copyrighted-free-use",
            "CC BY-SA 5.0" to "cc-by-sa-5.0",
            "CC BY-SA 4.0 International" to "cc-by-sa-4.0",
            "FAL" to "fal",
            "Custom license" to null
        ).forEach { (name, code) ->
            assertEquals("Accepted $name", ArtistPictureLicenseProblem.UNRECOGNIZED, problem(metadata(name, null, code)))
        }
    }

    @Test fun nonCommercialAndNoDerivativesLicensesAreNotPermitted() {
        listOf(
            metadata("CC BY-NC-SA 4.0", "https://creativecommons.org/licenses/by-nc-sa/4.0/", "cc-by-nc-sa-4.0"),
            metadata("CC BY-ND 4.0", null, "cc-by-nd-4.0"),
            metadata("CC BY-NC 2.0", null, null),
            // A permissive name with a restrictive link is not trusted.
            metadata("CC BY 4.0", "https://creativecommons.org/licenses/by-nc/4.0/", "cc-by-4.0")
        ).forEach { assertEquals(ArtistPictureLicenseProblem.NOT_PERMITTED, problem(it)) }
    }

    @Test fun contradictoryDetailsAreRejectedNeverGuessed() {
        listOf(
            metadata("CC BY-SA 4.0", null, "cc-by-4.0"),
            metadata("CC BY-SA 3.0", null, "cc-by-sa-4.0"),
            metadata("CC BY-SA 4.0", "https://creativecommons.org/licenses/by-sa/3.0/", "cc-by-sa-4.0"),
            metadata("CC BY 4.0", "https://example.org/license", "cc-by-4.0"),
            metadata("CC0", "https://creativecommons.org/licenses/by/4.0/", "cc0"),
            metadata("Public domain", null, "cc-by-4.0")
        ).forEach { assertEquals("Accepted $it", ArtistPictureLicenseProblem.CONFLICTING, problem(it)) }
    }

    @Test fun attributionLicensesNeedAVersionAndMayNotWaiveAttribution() {
        assertEquals(ArtistPictureLicenseProblem.VERSION_MISSING, problem(metadata("CC BY-SA", null, null)))
        assertEquals(ArtistPictureLicenseProblem.VERSION_MISSING, problem(metadata(null, null, "cc-by")))
        assertEquals(
            ArtistPictureLicenseProblem.ATTRIBUTION_CONTRADICTED,
            problem(metadata(attributionRequired = false))
        )
        // Unknown attribution flags do not count against an otherwise clear license.
        accepted(metadata(attributionRequired = null))
    }
}
