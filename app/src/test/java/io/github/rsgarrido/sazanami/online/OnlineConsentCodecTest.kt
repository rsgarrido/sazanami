package io.github.rsgarrido.sazanami.online

import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.emptyPreferences
import androidx.datastore.preferences.core.intPreferencesKey
import androidx.datastore.preferences.core.longPreferencesKey
import androidx.datastore.preferences.core.mutablePreferencesOf
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.core.stringSetPreferencesKey
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.fail
import org.junit.Test

class OnlineConsentCodecTest {
    @Test
    fun missingValuesDecodeToDeniedDefaults() {
        assertEquals(OnlineConsentRecord(), OnlineConsentCodec.decode(emptyPreferences()))
    }

    @Test
    fun recordsRoundTrip() {
        val record = OnlineConsentRecord(
            masterEnabled = true,
            enabledFeatures = setOf(OnlineFeature.LYRICS, OnlineFeature.ARTIST_PICTURES),
            acknowledgedDisclosureVersion = 3,
            unmeteredOnly = true,
            revision = 42L,
            acknowledgedFeatureDisclosures = mapOf(OnlineFeature.LYRICS to 1, OnlineFeature.METADATA to 2)
        )
        val preferences = mutablePreferencesOf()
        OnlineConsentCodec.encode(record, preferences)
        assertEquals(record, OnlineConsentCodec.decode(preferences))
    }

    @Test
    fun featureStorageIdentifiersAreStable() {
        assertEquals(
            listOf("lyrics", "artist_pictures", "album_artwork", "metadata"),
            OnlineFeature.entries.map { it.storageId }
        )
        OnlineFeature.entries.forEach { assertEquals(it, OnlineFeature.fromStorageId(it.storageId)) }
        assertNull(OnlineFeature.fromStorageId("LYRICS"))
    }

    @Test
    fun unknownFeaturesAndNegativeNumbersGrantNothing() {
        val preferences = mutablePreferencesOf(
            stringSetPreferencesKey("online_enabled_features") to setOf("lyrics", "future_feature", ""),
            intPreferencesKey("online_acknowledged_disclosure_version") to -4,
            longPreferencesKey("online_consent_revision") to -9L
        )
        val record = OnlineConsentCodec.decode(preferences)
        assertEquals(setOf(OnlineFeature.LYRICS), record.enabledFeatures)
        assertEquals(0, record.acknowledgedDisclosureVersion)
        assertEquals(0L, record.revision)
    }

    @Test
    fun acceptedCategoryDisclosuresThatCannotBeReadCountAsNoneAndNeverAsMore() {
        val key = stringSetPreferencesKey("online_acknowledged_feature_disclosures")
        fun decoded(vararg entries: String) =
            OnlineConsentCodec.decode(mutablePreferencesOf(key to entries.toSet())).acknowledgedFeatureDisclosures
        assertEquals(mapOf(OnlineFeature.METADATA to 2), decoded("metadata:2"))
        listOf("metadata", "metadata:", "metadata:two", "metadata:-1", "metadata:2:3", "metadata:99999999999").forEach { entry ->
            assertEquals(entry, mapOf(OnlineFeature.METADATA to 0), decoded(entry))
        }
        assertEquals("The earliest of several", mapOf(OnlineFeature.METADATA to 1), decoded("metadata:2", "metadata:1"))
        assertEquals(emptyMap<OnlineFeature, Int>(), decoded("future_feature:7", "METADATA:2", "", ":2"))
    }

    @Test
    fun aCategoryStoredWithoutItsDisclosureWasTurnedOnWithTheFirstOne() {
        val record = OnlineConsentCodec.decode(
            mutablePreferencesOf(stringSetPreferencesKey("online_enabled_features") to setOf("lyrics", "metadata"))
        )
        OnlineFeature.entries.forEach { assertEquals(OnlineDisclosure.FIRST_FEATURE_VERSION, record.acknowledgedDisclosureOf(it)) }
    }

    @Test
    fun wronglyTypedValuesAreRejectedRatherThanInterpreted() {
        val invalid = listOf(
            mutablePreferencesOf(stringPreferencesKey("online_master_enabled") to "true"),
            mutablePreferencesOf(stringPreferencesKey("online_enabled_features") to "lyrics"),
            mutablePreferencesOf(longPreferencesKey("online_acknowledged_disclosure_version") to 1L),
            mutablePreferencesOf(intPreferencesKey("online_unmetered_only") to 1),
            mutablePreferencesOf(booleanPreferencesKey("online_consent_revision") to true),
            mutablePreferencesOf(stringPreferencesKey("online_acknowledged_feature_disclosures") to "metadata:2")
        )
        invalid.forEach { preferences ->
            try {
                OnlineConsentCodec.decode(preferences)
                fail("Expected $preferences to be rejected")
            } catch (_: IllegalStateException) {
            }
        }
    }

    @Test
    fun resetRevisionReadToleratesInvalidStoredValues() {
        assertEquals(0L, OnlineConsentCodec.readRevisionOrZero(
            mutablePreferencesOf(stringPreferencesKey("online_consent_revision") to "7")
        ))
        assertEquals(7L, OnlineConsentCodec.readRevisionOrZero(
            mutablePreferencesOf(longPreferencesKey("online_consent_revision") to 7L)
        ))
    }
}
