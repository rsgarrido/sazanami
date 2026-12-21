package io.github.rsgarrido.sazanami.online.artistpicturesearch

import io.github.rsgarrido.sazanami.data.SavedArtistPictureLicenseFamily
import io.github.rsgarrido.sazanami.data.SavedArtistPictureProvenance
import io.github.rsgarrido.sazanami.data.SavedArtistPictureProvenanceFixtures.provenance
import io.github.rsgarrido.sazanami.online.artistpictures.ArtistPictureEligibility
import io.github.rsgarrido.sazanami.online.artistpictures.ArtistPictureFixtures.ARTIST
import io.github.rsgarrido.sazanami.online.artistpictures.ArtistPictureFixtures.ENTITY
import io.github.rsgarrido.sazanami.online.artistpictures.ArtistPictureFixtures.file
import io.github.rsgarrido.sazanami.online.artistpictures.ArtistPictureFixtures.info
import io.github.rsgarrido.sazanami.online.artistpictures.ArtistPictureOption
import io.github.rsgarrido.sazanami.online.artistpictures.MusicBrainzWikimediaArtistPictureSource
import io.github.rsgarrido.sazanami.online.artistpictures.OnlineArtistPicturesFeatureAvailability
import io.github.rsgarrido.sazanami.online.wikimedia.WikimediaUrls
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ArtistPictureAttributionTest {
    private val portrait = file("Synthetic portrait.jpg")

    private fun option(sourceId: String = MusicBrainzWikimediaArtistPictureSource.SOURCE_ID): ArtistPictureOption =
        (ArtistPictureEligibility.evaluate(sourceId, ARTIST, ENTITY, info(portrait)) as ArtistPictureEligibility.Decision.Eligible).option

    @Test
    fun aSavedPictureIsCreditedFromItsStoredProvenance() {
        val attribution = ArtistPictureAttribution.of(provenance())
        assertEquals("CC BY-SA 4.0", attribution.licenseName)
        assertFalse(attribution.publicDomain)
        assertEquals("Synthetic Photographer", attribution.author)
        assertEquals("Own work", attribution.credit)
        assertTrue(attribution.attributionRequired)
        assertEquals(listOf("personality"), attribution.restrictions)
        assertEquals(
            listOf(ArtistPictureModification.SCALED_BY_PROVIDER, ArtistPictureModification.REENCODED_BY_APP),
            attribution.modifications
        )
        assertEquals(1_700_000_000_000L, attribution.retrievedAtEpochMillis)
        assertEquals("Synthetic portrait.jpg", attribution.fileName)
        // Links for the user's browser: the file's page and the deed derived from the license itself.
        assertEquals(provenance().sourcePageUrl, attribution.sourceUrl)
        assertEquals("https://" + "creativecommons.org/licenses/by-sa/4.0/", attribution.licenseUrl)
        assertFalse(attribution.isSynthetic)
    }

    @Test
    fun publicDomainHasNoLicenseDeed() {
        val attribution = ArtistPictureAttribution.of(
            provenance(licenseFamily = SavedArtistPictureLicenseFamily.PUBLIC_DOMAIN, licenseVersion = null, attributionRequired = false)
        )
        assertTrue(attribution.publicDomain)
        assertNull(attribution.licenseUrl)
        assertFalse(attribution.attributionRequired)
    }

    @Test
    fun aSyntheticPictureOffersNoLinksAndIsMarked() {
        val saved = ArtistPictureAttribution.of(provenance().copy(sourceId = SavedArtistPictureProvenance.SOURCE_SYNTHETIC))
        assertTrue(saved.isSynthetic)
        assertNull("Synthetic pictures never link to Commons", saved.sourceUrl)
        assertNull(saved.licenseUrl)

        val offered = ArtistPictureAttribution.of(option(OnlineArtistPicturesFeatureAvailability.SYNTHETIC_SOURCE_ID))
        assertTrue(offered.isSynthetic)
        assertNull(offered.sourceUrl)
        assertNull(offered.licenseUrl)
    }

    @Test
    fun anOfferedPictureIsCreditedBeforeItIsSaved() {
        val attribution = ArtistPictureAttribution.of(option())
        assertEquals("CC BY-SA 4.0", attribution.licenseName)
        assertEquals("Synthetic Photographer", attribution.author)
        assertEquals(WikimediaUrls.filePage(portrait), attribution.sourceUrl)
        assertNull("Not downloaded yet", attribution.retrievedAtEpochMillis)
        assertEquals(portrait.value, attribution.fileName)
        assertFalse(attribution.isSynthetic)
    }
}
