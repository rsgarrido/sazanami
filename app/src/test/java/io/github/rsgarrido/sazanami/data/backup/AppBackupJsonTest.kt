package io.github.rsgarrido.sazanami.data.backup

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import io.github.rsgarrido.sazanami.data.PlaylistPickerSort
import io.github.rsgarrido.sazanami.player.audio.AudioOffloadPreference
import io.github.rsgarrido.sazanami.ui.player.modern.ModernArtworkTransitionStyle
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonObject
import org.junit.Assert.fail
import org.junit.Test

class AppBackupJsonTest {
    @Test
    fun pickerSortIsOptionalInOlderBackupsAndRoundTripsIndependently() {
        val backup = emptyBackup().copy(preferences = BackupPreferences(playlistsViewMode = "grid"))
        val currentJson = Json.parseToJsonElement(AppBackupJson.encodeBackup(backup)).jsonObject
        val oldPreferences = JsonObject(currentJson.getValue("preferences").jsonObject - "playlistPickerSort")
        val oldJson = JsonObject(currentJson + ("preferences" to oldPreferences)).toString()
        val old = AppBackupJson.decodeBackup(oldJson)
        assertEquals(PlaylistPickerSort.RECENTLY_MODIFIED, PlaylistPickerSort.fromStorageValue(old.preferences.playlistPickerSort))
        val updated = emptyBackup().copy(
            preferences = old.preferences.copy(playlistPickerSort = PlaylistPickerSort.NAME_ASCENDING.storageValue)
        )
        val restored = AppBackupJson.decodeBackup(AppBackupJson.encodeBackup(updated))
        assertEquals("grid", restored.preferences.playlistsViewMode)
        assertEquals(PlaylistPickerSort.NAME_ASCENDING, PlaylistPickerSort.fromStorageValue(restored.preferences.playlistPickerSort))
    }

    @Test
    fun legacyParallaxBackupDecodesAndResolvesToDefaultSlide() {
        val backup = emptyBackup().copy(
            preferences = BackupPreferences(modernArtworkTransitionStyle = "parallax")
        )
        val decoded = AppBackupJson.decodeBackup(AppBackupJson.encodeBackup(backup))

        assertEquals("parallax", decoded.preferences.modernArtworkTransitionStyle)
        assertEquals(
            ModernArtworkTransitionStyle.SLIDE,
            ModernArtworkTransitionStyle.fromStorageValue(
                decoded.preferences.modernArtworkTransitionStyle
            )
        )
    }

    @Test
    fun encodeBackup_includesCurrentSchemaVersion() {
        val encoded = AppBackupJson.encodeBackup(emptyBackup())

        assertTrue(
            encoded.contains("\"schemaVersion\":${AppBackupJson.CURRENT_SCHEMA_VERSION}")
        )
    }

    @Test
    fun encodeBackup_includesAllBackupSections() {
        val encoded = AppBackupJson.encodeBackup(emptyBackup())

        listOf(
            "schemaVersion",
            "favorites",
            "playlists",
            "listeningHistory",
            "canonicalListeningHistory",
            "songRatings",
            "lyricsOverrides",
            "preferences",
            "visualAssets"
        ).forEach { key ->
            assertTrue("Missing JSON key: $key", encoded.contains("\"$key\""))
        }
    }

    @Test
    fun decodeBackup_decodesValidBackupAndIgnoresUnknownKeys() {
        val decoded = AppBackupJson.decodeBackup(
            """
            {
              "schemaVersion": 2,
              "createdAt": 123,
              "appName": "Sazanami",
              "favorites": [],
              "playlists": [],
              "listeningHistory": [],
              "preferences": {
                "selectedLibraryFolders": ["/Music"],
                "selectedPlayerThemeId": "classic",
                "replayGainMode": "album",
                "futurePreference": true
              },
              "futureField": "ignored"
            }
            """.trimIndent()
        )

        assertEquals(123L, decoded.createdAt)
        assertEquals(listOf("/Music"), decoded.preferences.selectedLibraryFolders)
        assertEquals("classic", decoded.preferences.selectedPlayerThemeId)
        assertEquals("album", decoded.preferences.replayGainMode)
        assertEquals(
            AudioOffloadPreference.DISABLED,
            AudioOffloadPreference.fromStorageValue(decoded.preferences.audioOffloadPreference)
        )
        assertFalse(decoded.preferences.crossfadeEnabled)
        assertEquals(5_000, decoded.preferences.crossfadeDurationMs)
        assertTrue(decoded.preferences.preserveAlbumTransitions)
    }

    @Test
    fun decodeBackup_migratesV1PreferencesReferencesAndHistoryToV8() {
        val decoded = AppBackupJson.decodeBackup(
            """
            {
              "schemaVersion": 1,
              "createdAt": 123,
              "preferences": {
                "selectedLibraryFolders": ["/Music"],
                "selectedPlayerThemeId": "classic_wheel",
                "replayGainMode": "OFF"
              }
            }
            """.trimIndent()
        )

        assertEquals(AppBackupJson.CURRENT_SCHEMA_VERSION, decoded.schemaVersion)
        assertEquals("slide", decoded.preferences.modernArtworkTransitionStyle)
        assertEquals("classic_bar", decoded.preferences.modernSeekbarStyle)
        assertEquals("standard", decoded.preferences.modernWaveformSize)
        assertEquals("balanced", decoded.preferences.modernWaveformDensity)
        assertEquals("white", decoded.preferences.modernSeekbarColorMode)
        assertEquals("blurred_artwork", decoded.preferences.modernBackgroundStyle)
        assertEquals("medium", decoded.preferences.modernBlurStrength)
        assertEquals("medium", decoded.preferences.modernDimmingStrength)
        assertEquals(0xFF17191F, decoded.preferences.modernSolidColorArgb)
        assertEquals("rounded", decoded.preferences.modernArtworkShape)
        assertEquals("standard", decoded.preferences.modernArtworkSize)
        assertEquals("crop", decoded.preferences.modernArtworkFit)
        assertEquals("soft", decoded.preferences.modernArtworkShadow)
        assertEquals("glass", decoded.preferences.modernControlStyle)
        assertEquals("standard", decoded.preferences.modernControlSize)
        assertEquals("white", decoded.preferences.modernControlAccent)
        assertEquals("balanced", decoded.preferences.modernLayoutDensity)
        assertEquals("left", decoded.preferences.modernMetadataAlignment)
        assertTrue(decoded.preferences.modernShowAudioQualityBadge)
        assertEquals(emptyMap<String, BackupPlayerThemeTokenOverrides>(), decoded.preferences.playerThemeTokenOverrides)
        assertEquals("list", decoded.preferences.songsViewMode)
        assertEquals(2, decoded.preferences.songsGridColumnCount)
        assertEquals("classic_wheel", decoded.preferences.selectedPlayerThemeId)
        assertEquals(
            BackupEqualizerPreferences(),
            decoded.preferences.equalizer
        )
    }

    @Test
    fun v5Backup_roundTripsAllDurablePreferenceAndReferenceFields() {
        val preferences = BackupPreferences(
            selectedLibraryFolders = listOf("Music"),
            selectedPlayerThemeId = "retro_rack",
            replayGainMode = "TRACK",
            audioOffloadPreference = "AUTOMATIC",
            smoothPlayPauseEnabled = false,
            crossfadeEnabled = true,
            crossfadeDurationMs = 12_000,
            preserveAlbumTransitions = false,
            modernArtworkTransitionStyle = "cover_flow",
            modernSeekbarStyle = "waveform_glow",
            modernWaveformSize = "tall",
            modernWaveformDensity = "detailed",
            modernSeekbarColorMode = "app_accent",
            modernBackgroundStyle = "pure_black",
            modernBlurStrength = "high",
            modernDimmingStrength = "low",
            modernSolidColorArgb = 0xFF345678,
            modernArtworkShape = "extra_rounded",
            modernArtworkSize = "large",
            modernArtworkFit = "show_full",
            modernArtworkShadow = "strong",
            modernControlStyle = "tonal",
            modernControlSize = "large",
            modernControlAccent = "album_derived",
            modernLayoutDensity = "relaxed",
            modernMetadataAlignment = "center",
            modernShowAudioQualityBadge = false,
            playerThemeTokenOverrides = mapOf(
                "retro_rack" to BackupPlayerThemeTokenOverrides(
                    shellArgb = 0xFF010203L,
                    accentArgb = 0xFFAABBCCL,
                    secondaryAccentArgb = 0xFF102030L
                )
            ),
            songsViewMode = "grid",
            albumsViewMode = "list",
            artistsViewMode = "grid",
            playlistsViewMode = "grid",
            playlistPresentation = "grid_3",
            songsGridColumnCount = 4,
            albumsGridColumnCount = 3,
            artistsGridColumnCount = 2,
            playlistsGridColumnCount = 3
        )
        val reference = BackupSongReference(
            relativePath = "Music/Album/",
            displayName = "track.flac",
            fileSizeBytes = 42L,
            duration = 1_000L,
            title = "Track",
            artist = "Artist",
            album = "Album",
            legacyStableKey = "legacy",
            portableKey = "portable:v1:key"
        )
        val backup = emptyBackup().copy(
            preferences = preferences,
            favorites = listOf(
                BackupFavoriteSong("legacy", "Track", "Artist", "Album", 1_000L, 3L, reference)
            )
        )

        val decoded = AppBackupJson.decodeBackup(AppBackupJson.encodeBackup(backup))

        assertEquals(preferences.withPresetCatalogForExport(allowLegacy = true), decoded.preferences)
        assertEquals(reference, decoded.favorites.single().reference)
    }

    @Test
    fun portablePlaylistPresentationRoundTripsAndOlderBackupsMayOmitIt() {
        val old = AppBackupJson.decodeBackup(
            """{"schemaVersion":1,"createdAt":1,"preferences":{"playlistsViewMode":"grid","playlistsGridColumnCount":2}}"""
        )
        assertEquals("grid", old.preferences.playlistsViewMode)
        assertEquals(2, old.preferences.playlistsGridColumnCount)
        assertEquals(null, old.preferences.playlistPresentation)
        assertEquals(null, old.preferences.rememberedPlaylistGrid)
        for (value in listOf("list", "compact_list", "adaptive_grid", "grid_2", "grid_3", "grid_4")) {
            val current = emptyBackup().copy(preferences = old.preferences.copy(playlistPresentation = value))
            assertEquals(value, AppBackupJson.decodeBackup(AppBackupJson.encodeBackup(current)).preferences.playlistPresentation)
        }
        for (grid in listOf("adaptive_grid", "grid_2", "grid_3", "grid_4")) {
            val current = emptyBackup().copy(preferences = old.preferences.copy(
                playlistPresentation = "compact_list",
                rememberedPlaylistGrid = grid
            ))
            val decoded = AppBackupJson.decodeBackup(AppBackupJson.encodeBackup(current)).preferences
            assertEquals("compact_list", decoded.playlistPresentation)
            assertEquals(grid, decoded.rememberedPlaylistGrid)
        }
    }

    @Test
    fun restoredCrossfadeDurationIsClampedToSupportedRange() {
        val tooShort = emptyBackup().copy(
            preferences = BackupPreferences(crossfadeDurationMs = -1)
        )
        val tooLong = emptyBackup().copy(
            preferences = BackupPreferences(crossfadeDurationMs = 99_000)
        )

        assertEquals(
            1_000,
            AppBackupJson.decodeBackup(AppBackupJson.encodeBackup(tooShort))
                .preferences.crossfadeDurationMs
        )
        assertEquals(
            12_000,
            AppBackupJson.decodeBackup(AppBackupJson.encodeBackup(tooLong))
                .preferences.crossfadeDurationMs
        )
    }

    @Test
    fun v2FixtureStillRestoresAsLegacyReference() {
        val decoded = AppBackupJson.decodeBackup(
            """
            {
              "schemaVersion": 2,
              "createdAt": 123,
              "favorites": [{
                "songKey": "old-key",
                "title": "Track",
                "artist": "Artist",
                "album": "Album",
                "duration": 1000,
                "createdAt": 9
              }]
            }
            """.trimIndent()
        )

        assertEquals(AppBackupJson.CURRENT_SCHEMA_VERSION, decoded.schemaVersion)
        assertEquals("old-key", decoded.favorites.single().reference?.legacyStableKey)
    }

    @Test
    fun decodeBackup_rejectsUnsupportedSchemaVersion() {
        val exception = expectIllegalArgumentException {
            AppBackupJson.decodeBackup(
                AppBackupJson.encodeBackup(
                    emptyBackup().copy(schemaVersion = AppBackupJson.CURRENT_SCHEMA_VERSION + 1)
                )
            )
        }

        assertTrue(
            exception.message.orEmpty().contains(
                "Unsupported Sazanami backup schema version " +
                    (AppBackupJson.CURRENT_SCHEMA_VERSION + 1)
            )
        )
    }

    @Test
    fun decodeBackup_rejectsVersion7WithoutCanonicalHistorySection() {
        val exception = expectIllegalArgumentException {
            AppBackupJson.decodeBackup("{\"schemaVersion\":7,\"createdAt\":1}")
        }

        assertTrue(exception.message.orEmpty().contains("requires canonical listening history"))
    }

    @Test
    fun emptyBackup_roundTrips() {
        val base = emptyBackup()
        val backup = base.copy(preferences = base.preferences.withPresetCatalogForExport(allowLegacy = true))

        assertEquals(backup, AppBackupJson.decodeBackup(AppBackupJson.encodeBackup(backup)))
    }

    @Test
    fun backup9MigratesToBackup10WithFormat2AndNoInferredReconciliations() {
        val backup9 = emptyBackup().copy(
            schemaVersion = 9,
            canonicalListeningHistory = BackupListeningHistoryV2(formatVersion = 1)
        )

        val decoded = AppBackupJson.decodeBackup(AppBackupJson.encodeBackup(backup9))

        assertEquals(AppBackupJson.CURRENT_SCHEMA_VERSION, decoded.schemaVersion)
        assertEquals(2, decoded.canonicalListeningHistory?.formatVersion)
        assertTrue(decoded.canonicalListeningHistory?.reconciliations.orEmpty().isEmpty())
    }

    @Test
    fun backup10SerializesReconciliationThroughBackupIdentityIdsOnly() {
        val encoded = AppBackupJson.encodeBackup(
            emptyBackup().copy(
                canonicalListeningHistory = BackupListeningHistoryV2(
                    reconciliations = listOf(
                        BackupListeningIdentityReconciliation(
                            sourceIdentityBackupId = 7L,
                            targetIdentityBackupId = 9L,
                            reconciledAt = 123L
                        )
                    )
                )
            )
        )

        assertTrue(encoded.contains("\"sourceIdentityBackupId\":7"))
        assertTrue(encoded.contains("\"targetIdentityBackupId\":9"))
        assertTrue(encoded.contains("\"reconciledAt\":123"))
        assertFalse(encoded.contains("\"sourceIdentityId\""))
        assertFalse(encoded.contains("\"targetIdentityId\""))
    }

    @Test
    fun v5EqualizerLimiterAndUserPresetsRoundTripWithoutRuntimeState() {
        val equalizer = BackupEqualizerPreferences(
            enabled = true,
            preampDb = -2.5,
            automaticHeadroomEnabled = false,
            bandGainsDb = listOf(
                4.0, 3.5, 2.5, 1.0, 0.0,
                -0.5, -1.0, -1.5, -2.0, -2.5
            ),
            limiterEnabled = true,
            limiterCeilingDbfs = -2.3,
            userPresets = listOf(
                BackupEqualizerPreset(
                    id = "stable-id",
                    name = "Road",
                    preampDb = -1.0,
                    automaticHeadroomEnabled = true,
                    bandGainsDb = List(10) { index ->
                        index / 10.0
                    }
                )
            )
        )
        val encoded = AppBackupJson.encodeBackup(
            emptyBackup().copy(
                preferences = BackupPreferences(
                    equalizer = equalizer
                )
            )
        )
        val decoded = AppBackupJson.decodeBackup(encoded)

        assertEquals(
            equalizer,
            decoded.preferences.equalizer
        )
        assertTrue(!encoded.contains("comparisonBypassed"))
        assertTrue(!encoded.contains("runtimeState"))
        assertTrue(!encoded.contains("Bass Lift"))
        assertTrue(!encoded.contains("preLimiterPeakDbfs"))
        assertTrue(!encoded.contains("limiterPrimed"))
    }

    @Test
    fun v4BackupMigratesToDisabledDefaultLimiter() {
        val decoded = AppBackupJson.decodeBackup(
            """
            {
              "schemaVersion": 4,
              "createdAt": 123,
              "preferences": {
                "equalizer": {
                  "enabled": true,
                  "preampDb": -2.0,
                  "automaticHeadroomEnabled": false,
                  "bandGainsDb": [0,0,0,0,0,0,0,0,0,0],
                  "userPresets": []
                }
              }
            }
            """.trimIndent()
        )

        assertEquals(AppBackupJson.CURRENT_SCHEMA_VERSION, decoded.schemaVersion)
        assertFalse(decoded.preferences.equalizer.limiterEnabled)
        assertEquals(
            -1.0,
            decoded.preferences.equalizer.limiterCeilingDbfs,
            0.0
        )
        assertEquals(-2.0, decoded.preferences.equalizer.preampDb, 0.0)
        assertEquals("GRAPHIC", decoded.preferences.equalizer.mode)
        assertTrue(decoded.preferences.equalizer.parametricFilters.isEmpty())
    }

    @Test
    fun v6ParametricEqualizerRoundTripsEveryFilterTypeAndOrder() {
        val filters = listOf(
            BackupParametricFilter(
                "peak", "PEAKING", true, 1_000.0,
                gainDb = 3.5, q = 1.25
            ),
            BackupParametricFilter(
                "low-shelf", "LOW_SHELF", true, 100.0,
                gainDb = 4.0, slope = 0.8
            ),
            BackupParametricFilter(
                "high-shelf", "HIGH_SHELF", false, 8_000.0,
                gainDb = -2.0, slope = 1.0
            ),
            BackupParametricFilter(
                "low-pass", "LOW_PASS", true, 16_000.0, q = 0.71
            ),
            BackupParametricFilter(
                "high-pass", "HIGH_PASS", true, 40.0, q = 0.8
            ),
            BackupParametricFilter(
                "notch", "NOTCH", true, 2_000.0, q = 8.0
            ),
            BackupParametricFilter(
                "band-pass", "BAND_PASS", true, 500.0, q = 2.0
            )
        )
        val equalizer = BackupEqualizerPreferences(
            enabled = true,
            mode = "PARAMETRIC",
            parametricPreampDb = -2.5,
            parametricAutomaticHeadroomEnabled = false,
            parametricFilters = filters,
            parametricUserPresets = listOf(
                BackupParametricEqualizerPreset(
                    id = "preset-id",
                    name = "Headphones",
                    preampDb = -1.0,
                    automaticHeadroomEnabled = true,
                    filters = filters.reversed()
                )
            )
        )

        val decoded = AppBackupJson.decodeBackup(
            AppBackupJson.encodeBackup(
                emptyBackup().copy(
                    preferences = BackupPreferences(
                        equalizer = equalizer
                    )
                )
            )
        )

        assertEquals(equalizer, decoded.preferences.equalizer)
        assertEquals(
            filters.map { it.id },
            decoded.preferences.equalizer.parametricFilters
                .map { it.id }
        )
    }

    @Test
    fun v6RejectsDuplicateOverLimitAndMalformedParametricFilters() {
        val filter = BackupParametricFilter(
            "same", "PEAKING", true, 1_000.0,
            gainDb = 3.0, q = 1.0
        )
        listOf(
            listOf(filter, filter),
            List(11) { index -> filter.copy(id = "$index") },
            listOf(
                filter.copy(
                    id = "bad",
                    type = "LOW_PASS",
                    gainDb = 3.0
                )
            )
        ).forEach { filters ->
            val malformed = emptyBackup().copy(
                preferences = BackupPreferences(
                    equalizer = BackupEqualizerPreferences(
                        parametricFilters = filters
                    )
                )
            )
            expectIllegalArgumentException {
                AppBackupJson.decodeBackup(
                    AppBackupJson.encodeBackup(malformed)
                )
            }
        }
    }

    @Test
    fun invalidLimiterCeilingIsRejected() {
        val malformed = emptyBackup().copy(
            preferences = BackupPreferences(
                equalizer = BackupEqualizerPreferences(
                    limiterEnabled = true,
                    limiterCeilingDbfs = -3.1
                )
            )
        )

        expectIllegalArgumentException {
            AppBackupJson.decodeBackup(
                AppBackupJson.encodeBackup(malformed)
            )
        }
    }

    @Test
    fun malformedEqualizerBandCountsAndReservedNamesAreRejected() {
        val malformed = emptyBackup().copy(
            preferences = BackupPreferences(
                equalizer = BackupEqualizerPreferences(
                    bandGainsDb = List(9) { 0.0 }
                )
            )
        )
        expectIllegalArgumentException {
            AppBackupJson.decodeBackup(
                AppBackupJson.encodeBackup(malformed)
            )
        }

        val reserved = emptyBackup().copy(
            preferences = BackupPreferences(
                equalizer = BackupEqualizerPreferences(
                    userPresets = listOf(
                        BackupEqualizerPreset(
                            id = "id",
                            name = "bass lift",
                            preampDb = 0.0,
                            automaticHeadroomEnabled = true,
                            bandGainsDb = List(10) { 0.0 }
                        )
                    )
                )
            )
        )
        expectIllegalArgumentException {
            AppBackupJson.decodeBackup(
                AppBackupJson.encodeBackup(reserved)
            )
        }
    }

    @Test
    fun decodeBackup_rejectsInvalidJsonWithClearMessage() {
        val exception = expectIllegalArgumentException {
            AppBackupJson.decodeBackup("not json")
        }

        assertEquals("Invalid Sazanami backup JSON.", exception.message)
    }

    @Test
    fun encodedBackup_containsAppearanceButNotWaveformAnalysisOrDerivedCacheData() {
        val encoded = AppBackupJson.encodeBackup(emptyBackup())

        assertTrue(encoded.contains("modernWaveformSize"))
        assertTrue(!encoded.contains("waveformData", ignoreCase = true))
        assertTrue(!encoded.contains("amplitudes", ignoreCase = true))
        assertTrue(!encoded.contains("sourceKey", ignoreCase = true))
        assertTrue(!encoded.contains("cache", ignoreCase = true))
    }

    @Test
    fun encodeBackupIncludesAllModernAppearanceFields() {
        val encoded = AppBackupJson.encodeBackup(emptyBackup())

        listOf(
            "modernSolidColorArgb",
            "modernArtworkShape",
            "modernArtworkSize",
            "modernArtworkFit",
            "modernArtworkShadow",
            "modernControlStyle",
            "modernControlSize",
            "modernControlAccent",
            "modernLayoutDensity",
            "modernMetadataAlignment",
            "modernShowAudioQualityBadge"
        ).forEach { key ->
            assertTrue("Missing Modern appearance backup key: $key", encoded.contains("\"$key\""))
        }
    }

    @Test
    fun portableSongReferenceOmitsAbsoluteAndDeviceLocalPaths() {
        val reference = io.github.rsgarrido.sazanami.data.SongReference(
            mediaStoreId = 44L,
            contentUri = "content://media/external/audio/44",
            relativePath = "/storage/emulated/0/Music",
            displayName = "track.flac",
            title = "Track",
            artist = "Artist",
            album = "Album",
            duration = 1_000L,
            portableKey = "portable:v1:key"
        ).toBackupSongReference()
        val encoded = AppBackupJson.encodeBackup(
            emptyBackup().copy(
                preferences = BackupPreferences(
                    selectedLibraryFolders = listOf("/private/music"),
                    homePins = listOf(
                        BackupHomePin(
                            id = "pin-private",
                            type = "SONG",
                            title = "Track",
                            anchor = BackupSongReference(
                                relativePath = "/private/pinned",
                                displayName = "track.flac"
                            )
                        )
                    )
                ),
                favorites = listOf(
                    BackupFavoriteSong("legacy", "Track", "Artist", "Album", 1_000L, 1L, reference)
                )
            )
        )

        assertEquals("", reference.relativePath)
        assertTrue(!encoded.contains("/storage/"))
        assertTrue(!encoded.contains("/private/"))
        assertTrue(encoded.contains("private/music"))
        assertTrue(!encoded.contains("content://"))
        assertTrue(!encoded.contains("mediaStoreId"))
    }

    @Test
    fun folderSelectionsBecomePortableRelativeTokens() {
        assertEquals("Music/Rock", "/storage/emulated/0/Music/Rock".toPortableFolderSelection())
        assertEquals("Music/Rock", "/storage/ABCD-1234/Music/Rock".toPortableFolderSelection())
        assertEquals("Music/Rock", "/sdcard/Music/Rock".toPortableFolderSelection())
    }


    @Test
    fun homePinsAndPresentationVisibilityRoundTripWithPreferences() {
        val pin = BackupHomePin(
            id = "pin-1",
            type = "ALBUM",
            title = "Pinned Album",
            subtitle = "Pinned Artist",
            anchor = BackupSongReference(
                relativePath = "Music/Pinned Album/",
                displayName = "01.flac",
                title = "Track",
                artist = "Pinned Artist",
                album = "Pinned Album"
            )
        )
        val backup = emptyBackup().copy(
            preferences = BackupPreferences(
                homePins = listOf(pin),
                showRecentlyAddedOnHome = false,
                showNotCountedPlays = true
            )
        )

        val decoded = AppBackupJson.decodeBackup(AppBackupJson.encodeBackup(backup))

        assertEquals(listOf(pin), decoded.preferences.homePins)
        assertFalse(decoded.preferences.showRecentlyAddedOnHome)
        assertTrue(decoded.preferences.showNotCountedPlays)
    }

    @Test
    fun playlistPinAndStableBackupPlaylistIdRoundTrip() {
        val playlistPin = BackupHomePin(
            id = "playlist-pin",
            type = "PLAYLIST",
            title = "Pinned playlist",
            playlistId = 72L
        )
        val backup = emptyBackup().copy(
            playlists = listOf(
                BackupPlaylist(
                    playlistId = 72L,
                    name = "Pinned playlist",
                    createdAt = 1L,
                    updatedAt = 2L
                )
            ),
            preferences = BackupPreferences(homePins = listOf(playlistPin))
        )

        val decoded = AppBackupJson.decodeBackup(AppBackupJson.encodeBackup(backup))

        assertEquals(72L, decoded.playlists.single().playlistId)
        assertEquals(playlistPin, decoded.preferences.homePins.single())
    }

    private fun emptyBackup() = AppBackup(
        createdAt = 123L,
        canonicalListeningHistory = BackupListeningHistoryV2()
    )

    private fun expectIllegalArgumentException(block: () -> Unit): IllegalArgumentException {
        try {
            block()
            fail("Expected IllegalArgumentException")
        } catch (exception: IllegalArgumentException) {
            return exception
        }

        throw AssertionError("Expected IllegalArgumentException")
    }
}
