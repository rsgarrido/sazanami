package io.github.rsgarrido.sazanami.data

import io.github.rsgarrido.sazanami.data.SavedAlbumArtworkProvenanceFixtures.IMAGE
import io.github.rsgarrido.sazanami.data.SavedAlbumArtworkProvenanceFixtures.RELEASE
import io.github.rsgarrido.sazanami.data.SavedAlbumArtworkProvenanceFixtures.provenance
import io.github.rsgarrido.sazanami.data.SavedAlbumArtworkProvenanceFixtures.synthetic
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

class SavedAlbumArtworkProvenanceTest {
    private fun rejects(build: () -> SavedAlbumArtworkProvenance) {
        assertThrows(IllegalArgumentException::class.java) { build() }
    }

    private fun decode(record: AlbumArtworkProvenanceRecord) =
        SavedAlbumArtworkProvenanceFormat.decode(record.sourceId, record.formatVersion, record.payload)

    /** Decodes the valid payload after replacing [old], which must be in it, with [new]. */
    private fun decodeEdited(old: String, new: String): SavedAlbumArtworkProvenance? {
        val record = SavedAlbumArtworkProvenanceFormat.encode(provenance())
        val payload = record.payload.replace(old, new)
        assertNotEquals("The edit must change the payload", record.payload, payload)
        return decode(record.copy(payload = payload))
    }

    // ---- Model ----

    @Test fun identifiersMustBeExact() {
        rejects { provenance().copy(sourceId = "elsewhere") }
        rejects { provenance().copy(musicBrainzReleaseId = "AAAAAAAA-2222-4333-8444-555555555555") }
        rejects { provenance().copy(musicBrainzReleaseId = "$RELEASE/front") }
        rejects { provenance(imageId = "0123") }
        rejects { provenance(imageId = "12a") }
        rejects { provenance(imageId = "1".repeat(20)) }
    }

    @Test fun whatWasReportedIsKeptAsReportedWithinItsBounds() {
        // Several, repeated or unknown types, or none at all, are all possible reports.
        assertEquals(listOf("Front", "Back", "Front"), provenance(types = listOf("Front", "Back", "Front")).reportedTypes)
        assertTrue(provenance(types = emptyList()).reportedTypes.isEmpty())
        assertEquals(" padded ", provenance(comment = " padded ").comment)
        assertFalse(provenance().copy(communityApproved = false).communityApproved)
        rejects { provenance(types = List(SavedAlbumArtworkProvenance.MAX_TYPES + 1) { "Booklet" }) }
        rejects { provenance(types = listOf(" ")) }
        rejects { provenance(types = listOf("a".repeat(SavedAlbumArtworkProvenance.MAX_TYPE_LENGTH + 1))) }
        rejects { provenance(comment = "") }
        rejects { provenance(comment = "Line\nbreak") }
        rejects { provenance(comment = "Unpaired \uD83D") }
        rejects { provenance(comment = "a".repeat(SavedAlbumArtworkProvenance.MAX_COMMENT_LENGTH + 1)) }
    }

    @Test fun whatWasDownloadedMustBeSomethingThatIsAccepted() {
        rejects { provenance().copy(requestedSizePixels = 1_201) }
        rejects { provenance().copy(retrievedMediaType = "image/gif") }
        rejects { provenance().copy(retrievedWidth = 0) }
        rejects { provenance().copy(retrievedHeight = SavedAlbumArtworkProvenance.MAX_RETRIEVED_DIMENSION + 1) }
        rejects { provenance().copy(retrievedWidth = 8_000, retrievedHeight = 8_000) }
        rejects { provenance().copy(acquiredAtEpochMillis = 0L) }
    }

    @Test fun onlyRealImagesHaveACatalogReference() {
        assertEquals(AlbumArtworkCatalogReference(RELEASE, IMAGE), provenance().catalogReference)
        assertTrue(synthetic().isSynthetic)
        assertNull("Nothing a link could be made from", synthetic().catalogReference)
    }

    @Test fun neitherKindCanBeRelabeledAsTheOther() {
        rejects { synthetic().copy(sourceId = SavedAlbumArtworkProvenance.SOURCE_MUSICBRAINZ_COVER_ART) }
        rejects { provenance().copy(sourceId = SavedAlbumArtworkProvenance.SOURCE_SYNTHETIC) }
    }

    @Test fun identifiersAndCommentsStayOutOfLogs() {
        val saved = provenance()
        listOf(saved.toString(), saved.catalogReference.toString()).forEach { text ->
            assertFalse(text.contains(RELEASE) || text.contains(IMAGE) || text.contains("pressing"))
        }
    }

    // ---- Stored format ----

    @Test fun versionOneIsStoredExactlyLikeThis() {
        val record = SavedAlbumArtworkProvenanceFormat.encode(provenance())
        assertEquals("musicbrainz_cover_art", record.sourceId)
        assertEquals(1, record.formatVersion)
        // Stored rows and backups contain this text: a change to it needs a new version. It states
        // no license, permission or author, because the source reports none.
        assertEquals(
            """{"synthetic":false,"releaseId":"$RELEASE","imageId":"$IMAGE","types":["Front","Spine"],""" +
                """"communityApproved":true,"comment":"Made-up scan, \"first\" pressing","requestedSize":1200,""" +
                """"mediaType":"image/jpeg","width":1200,"height":1190,"acquiredAt":1700000000000}""",
            record.payload
        )
    }

    @Test fun everythingSurvivesARoundTrip() {
        val longest = provenance(
            types = List(SavedAlbumArtworkProvenance.MAX_TYPES) { "\\".repeat(SavedAlbumArtworkProvenance.MAX_TYPE_LENGTH) },
            comment = "\"".repeat(SavedAlbumArtworkProvenance.MAX_COMMENT_LENGTH)
        )
        listOf(
            provenance(),
            provenance(types = emptyList(), comment = null),
            provenance(comment = "日本盤 \uD83D\uDCBF"),
            provenance().copy(communityApproved = false),
            synthetic(),
            longest
        ).forEach { saved -> assertEquals(saved, decode(SavedAlbumArtworkProvenanceFormat.encode(saved))) }
    }

    @Test fun incompleteUnknownAndNewerRecordsAreUnreadable() {
        val record = SavedAlbumArtworkProvenanceFormat.encode(provenance())
        assertEquals(provenance(), decode(record))
        assertNull(SavedAlbumArtworkProvenanceFormat.decode(null, record.formatVersion, record.payload))
        assertNull(SavedAlbumArtworkProvenanceFormat.decode(record.sourceId, null, record.payload))
        assertNull(SavedAlbumArtworkProvenanceFormat.decode(record.sourceId, record.formatVersion, null))
        assertNull(decode(record.copy(sourceId = "future_source")))
        listOf(0, SavedAlbumArtworkProvenanceFormat.VERSION + 1).forEach { version ->
            assertNull("Version $version", decode(record.copy(formatVersion = version)))
        }
    }

    @Test fun malformedPayloadsAreUnreadable() {
        val record = SavedAlbumArtworkProvenanceFormat.encode(provenance())
        listOf("", "{}", "null", "[]", "not json", record.payload.dropLast(1)).forEach { payload ->
            assertNull(payload, decode(record.copy(payload = payload)))
        }
        assertNull("Too long to be parsed", decode(record.copy(payload = record.payload + " ".repeat(SavedAlbumArtworkProvenanceFormat.MAX_PAYLOAD_LENGTH))))
        assertNull("A missing field is never assumed", decodeEdited("\"communityApproved\":true,", ""))
        assertNull("An unknown field is never dropped", decodeEdited("\"width\":1200", "\"width\":1200,\"license\":\"CC0\""))
        assertNull("A value of the wrong type", decodeEdited("\"width\":1200", "\"width\":\"wide\""))
        assertNull("A value the model refuses", decodeEdited("\"requestedSize\":1200", "\"requestedSize\":4000"))
        assertNull("Another release's identifier format", decodeEdited(RELEASE, "release-1"))
    }

    @Test fun theSyntheticMarkMustAgreeWithTheSource() {
        assertNull(decodeEdited("\"synthetic\":false", "\"synthetic\":true"))
        val made = SavedAlbumArtworkProvenanceFormat.encode(synthetic())
        assertTrue(made.payload.startsWith("{\"synthetic\":true,"))
        assertNull(decode(made.copy(sourceId = SavedAlbumArtworkProvenance.SOURCE_MUSICBRAINZ_COVER_ART)))
        assertNull(
            "Not even with its mark removed",
            decode(
                made.copy(
                    sourceId = SavedAlbumArtworkProvenance.SOURCE_MUSICBRAINZ_COVER_ART,
                    payload = made.payload.replace("\"synthetic\":true", "\"synthetic\":false")
                )
            )
        )
    }
}
