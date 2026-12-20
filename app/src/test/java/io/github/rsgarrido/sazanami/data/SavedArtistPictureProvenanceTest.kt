package io.github.rsgarrido.sazanami.data

import io.github.rsgarrido.sazanami.data.SavedArtistPictureProvenanceFixtures.provenance
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

class SavedArtistPictureProvenanceTest {
    private fun rejects(build: () -> SavedArtistPictureProvenance) {
        assertThrows(IllegalArgumentException::class.java) { build() }
    }

    @Test fun completeProvenanceIsAccepted() {
        val saved = provenance()
        assertTrue(saved.attributionRequired)
        assertFalse(saved.isSynthetic)
        assertFalse("Identifiers and credits stay out of logs", saved.toString().contains("Synthetic Photographer"))
        assertFalse(saved.toString().contains("Q42"))
    }

    @Test fun requiredAttributionIsNeverDropped() {
        rejects { provenance(author = null) }
        rejects { provenance(attributionRequired = false) }
        rejects { provenance(licenseFamily = SavedArtistPictureLicenseFamily.CC_BY, author = null) }
        rejects { provenance().copy(author = "  ") }
        // Public domain and CC0 need no credit, but one that is required by the description is kept.
        val publicDomain = provenance(
            licenseFamily = SavedArtistPictureLicenseFamily.PUBLIC_DOMAIN, licenseVersion = null, author = null, attributionRequired = false
        )
        assertNull(publicDomain.author)
        rejects { publicDomain.copy(attributionRequired = true) }
    }

    @Test fun licensesMustBeExactlyRecognized() {
        rejects { provenance(licenseVersion = null) }
        rejects { provenance(licenseVersion = "5.0") }
        rejects { provenance(licenseFamily = SavedArtistPictureLicenseFamily.CC0, licenseVersion = "4.0", attributionRequired = false) }
        rejects { provenance().copy(licenseJurisdiction = "de") } // no ported 4.0 licenses
        provenance(licenseVersion = "3.0").copy(licenseJurisdiction = "de")
        rejects { provenance(licenseVersion = "3.0").copy(licenseJurisdiction = "DE") }
    }

    @Test fun identifiersAndAddressesAreValidated() {
        rejects { provenance().copy(sourceId = "elsewhere") }
        rejects { provenance().copy(musicBrainzArtistId = "0B30A7C9-3D47-4F5A-A6C6-5B5C0C0E7B88") }
        rejects { provenance().copy(wikidataEntityId = "P18") }
        rejects { provenance().copy(commonsFileName = "No extension") }
        rejects { provenance().copy(commonsFileName = "a/b.jpg") }
        rejects { provenance().copy(sourcePageUrl = "http" + "://commons.wikimedia.org/wiki/File:A.jpg") }
        rejects { provenance().copy(sourcePageUrl = "https" + "://example.org/wiki/File:A.jpg") }
        rejects { provenance().copy(sourcePageUrl = "https" + "://commons.wikimedia.org/wiki/File:A.jpg?action=raw") }
        rejects { provenance().copy(sourcePageUrl = "https" + "://commons.wikimedia.org/w/index.php") }
        rejects { provenance().copy(retrievedSha256 = "XYZ") }
        rejects { provenance().copy(retrievalProviderId = "musicbrainz") }
        rejects { provenance().copy(retrievedMediaType = "image/gif") }
    }

    @Test fun textIsBoundedPlainText() {
        rejects { provenance().copy(credit = "a".repeat(SavedArtistPictureProvenance.MAX_CREDIT_LENGTH + 1)) }
        rejects { provenance().copy(author = "Name\u202Eevil") }
        rejects { provenance().copy(author = "Line\nbreak") }
        rejects { provenance().copy(usageTerms = " padded") }
    }

    @Test fun restrictionsAndModificationsAreRecordedFaithfully() {
        rejects { provenance(restrictions = listOf("trademarked", "personality")) } // must be sorted
        rejects { provenance(restrictions = listOf("personality", "personality")) }
        rejects { provenance(restrictions = listOf("Personality")) }
        rejects { provenance(transformations = listOf(SavedArtistPictureTransformation.SCALED_BY_PROVIDER)) }
        rejects {
            provenance(transformations = listOf(SavedArtistPictureTransformation.REENCODED_BY_APP, SavedArtistPictureTransformation.REENCODED_BY_APP))
        }
    }

    @Test fun columnEncodingsRoundTripAndUnknownModificationsAreNeverShortened() {
        val transformations = SavedArtistPictureTransformation.entries.toList()
        assertEquals(
            transformations,
            SavedArtistPictureProvenance.decodeTransformations(SavedArtistPictureProvenance.encodeTransformations(transformations))
        )
        assertNull(SavedArtistPictureProvenance.decodeTransformations("REENCODED_BY_APP,CROPPED"))
        assertEquals(emptyList<String>(), SavedArtistPictureProvenance.decodeRestrictions(""))
        assertEquals(
            listOf("personality", "trademarked"),
            SavedArtistPictureProvenance.decodeRestrictions(SavedArtistPictureProvenance.encodeRestrictions(listOf("personality", "trademarked")))
        )
    }
}
