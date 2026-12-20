package io.github.rsgarrido.sazanami.data.backup

import io.github.rsgarrido.sazanami.data.preferences.DefaultPlayerPresetCodec
import io.github.rsgarrido.sazanami.data.preferences.StoredDefaultPlayerPresets
import io.github.rsgarrido.sazanami.player.customization.DefaultPlayerBuiltInPreset
import io.github.rsgarrido.sazanami.player.customization.DefaultPlayerElement
import io.github.rsgarrido.sazanami.player.customization.DefaultPlayerLayoutConfiguration
import io.github.rsgarrido.sazanami.player.customization.DefaultPlayerLayoutRequest
import io.github.rsgarrido.sazanami.player.customization.DefaultPlayerPresetIdentity.BuiltIn
import io.github.rsgarrido.sazanami.player.customization.DefaultPlayerPresetIdentity.User
import io.github.rsgarrido.sazanami.player.customization.DefaultPlayerRegion
import io.github.rsgarrido.sazanami.player.customization.DefaultPlayerSection
import io.github.rsgarrido.sazanami.player.customization.DefaultPlayerSectionRequest
import io.github.rsgarrido.sazanami.ui.player.modern.DefaultPlayerPresetResult
import io.github.rsgarrido.sazanami.ui.player.modern.DefaultPlayerPresetState
import io.github.rsgarrido.sazanami.ui.player.modern.ModernAppearancePreset
import io.github.rsgarrido.sazanami.ui.player.modern.ModernBackgroundStyle
import io.github.rsgarrido.sazanami.ui.player.modern.ModernMetadataAppearance
import io.github.rsgarrido.sazanami.ui.player.modern.ModernImmersiveTrackDetailsPlacement
import io.github.rsgarrido.sazanami.ui.player.modern.ModernPlayerAppearance
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.ByteArrayOutputStream

class DefaultPlayerPresetBackupTest {
    @Test fun archiveRoundTripPreservesSelectedCustomAndInactiveConfigurations() {
        val layout = DefaultPlayerLayoutRequest(
            sections = listOf(DefaultPlayerSectionRequest("progress"),
                DefaultPlayerSectionRequest("artwork", "artwork_trailing")),
            hiddenElementIds = listOf("artwork", "title", "artist", "elapsed_time")
        )
        val first = DefaultPlayerPresetState.empty().create(
            "id-1", "夜 🌊", ModernAppearancePreset.ARTWORK_FOCUS.appearance(), layout, selectAfterSave = true
        ).state()
        val two = first.create(
            "id-2", "Second", ModernAppearancePreset.MINIMAL.appearance(),
            DefaultPlayerLayoutRequest(hiddenElementIds = listOf("total_time"))
        ).state()

        val selectedCustom = archiveRoundTrip(StoredDefaultPlayerPresets(two, User("id-1")))
        assertEquals(two, selectedCustom.state)
        assertEquals(User("id-1"), selectedCustom.legacySlot)
        val primary = selectedCustom.state.customPresets.first()
        val secondary = selectedCustom.state.customPresets.last()
        assertEquals("夜 🌊", primary.name)
        assertEquals(setOf(DefaultPlayerElement.ARTWORK, DefaultPlayerElement.TITLE, DefaultPlayerElement.ARTIST,
            DefaultPlayerElement.ELAPSED_TIME), primary.configuration.layout.hiddenElements)
        assertEquals(DefaultPlayerSection.PROGRESS, primary.configuration.layout.sections.first().section)
        assertEquals(DefaultPlayerRegion.ARTWORK_TRAILING,
            primary.configuration.layout.sections.single { it.section == DefaultPlayerSection.ARTWORK }.region)
        assertEquals(DefaultPlayerRegion.ARTWORK_LEADING, secondary.configuration.layout.sections.first().region)
        assertEquals(setOf(DefaultPlayerElement.TOTAL_TIME), secondary.configuration.layout.hiddenElements)
        val builtIn = two.select(BuiltIn(DefaultPlayerBuiltInPreset.COLORFUL)).state()
        assertEquals(StoredDefaultPlayerPresets(builtIn, User("id-1")),
            archiveRoundTrip(StoredDefaultPlayerPresets(builtIn, User("id-1"))))
        val empty = StoredDefaultPlayerPresets(DefaultPlayerPresetState.empty())
        assertEquals(empty, archiveRoundTrip(empty))
    }

    @Test fun historicalBackupsRestorePersonalizationAndTreatSynthesizedDefaultSelectionAsDefaults() {
        val prior = historicalBackup(15, """{"modernBackgroundStyle":"pure_black"}""")
        assertEquals(AppBackupJson.CURRENT_SCHEMA_VERSION, prior.schemaVersion)
        val migrated = prior.preferences.requirePresetCatalog(allowLegacy = false)
        val legacyId = User("legacy-my-player")
        assertEquals(legacyId, migrated.state.selectedIdentity)
        assertEquals(ModernBackgroundStyle.PURE_BLACK, migrated.state.selectedPreset.configuration.appearance.background.style)
        assertEquals(DefaultPlayerLayoutConfiguration.legacyEquivalent(), migrated.state.selectedPreset.configuration.layout)

        val inactive = historicalBackup(18,
            """{"modernActiveAppearanceChoice":"COLORFUL","modernBackgroundStyle":"pure_black"}""")
            .preferences.requirePresetCatalog(allowLegacy = false)
        assertEquals(BuiltIn(DefaultPlayerBuiltInPreset.COLORFUL), inactive.state.selectedIdentity)
        assertEquals(legacyId, inactive.state.customPresets.single().identity)
        val defaultOnly = historicalBackup(15, """{"modernActiveAppearanceChoice":"MY_PLAYER"}""")
            .preferences.requirePresetCatalog(allowLegacy = false)
        assertEquals(DefaultPlayerPresetState.empty(), defaultOnly.state)
    }

    @Test fun factorySelectionAndDistinctInactivePlacementSurviveArchiveRestore() {
        val immersive = BuiltIn(DefaultPlayerBuiltInPreset.IMMERSIVE)
        val copy = User("immersive-copy")
        val state = DefaultPlayerPresetState.empty().duplicate(immersive, copy.id, "Coastal copy").state()
        val configuration = requireNotNull(state.resolve(copy)).configuration
        val below = configuration.appearance.copy(artwork = configuration.appearance.artwork.copy(
            immersiveTrackDetailsPlacement = ModernImmersiveTrackDetailsPlacement.BELOW_ARTWORK))
        val edited = state.update(copy, below, configuration.layout.toRequest()).state()
        val base = ModernPlayerAppearance.Default
        val dormant = base.copy(artwork = base.artwork.copy(
            immersiveTrackDetailsPlacement = ModernImmersiveTrackDetailsPlacement.OVER_FADE))
        val withDormant = edited.create("dormant", "Dormant placement", dormant,
            DefaultPlayerLayoutRequest(hiddenElementIds = listOf("artwork"))).state()
        val selected = withDormant.select(immersive).state()
        val restored = archiveRoundTrip(StoredDefaultPlayerPresets(selected))
        assertEquals(selected, restored.state)
        assertEquals(immersive, restored.state.selectedIdentity)
        assertEquals(below, restored.state.resolve(copy)?.configuration?.appearance)
        assertEquals(dormant, restored.state.resolve(User("dormant"))?.configuration?.appearance)
    }

    @Test fun schema19ArchiveWrittenBeforeTypographyRetainsItsSelectionAndStatusBarPreference() {
        val archive = historicalBackup(19, """
            {"defaultPlayerPresets":{"formatVersion":1,
              "selected":{"kind":"custom","id":"pre-typography"},
              "customPresets":[{"id":"pre-typography","name":"Earlier preset",
                "appearance":{"showStatusBar":false},
                "layout":{"schemaVersion":1,"sections":[
                  {"sectionId":"artwork","regionId":"artwork_leading"},
                  {"sectionId":"metadata","regionId":"content"},
                  {"sectionId":"utility_actions","regionId":"content"},
                  {"sectionId":"progress","regionId":"content"},
                  {"sectionId":"playback_controls","regionId":"content"}
                ],"hiddenElementIds":[]}
              }]
            }}
        """.trimIndent())
        val catalog = archive.preferences.requirePresetCatalog(allowLegacy = false)
        assertEquals(User("pre-typography"), catalog.state.selectedIdentity)
        assertFalse(catalog.state.selectedPreset.configuration.appearance.showStatusBar)
        assertEquals(ModernMetadataAppearance(), catalog.state.selectedPreset.configuration.appearance.metadata)
    }

    @Test fun currentSchemaRequiresCatalogAndMalformedSuppliedPayloadNeverBecomesLegacy() {
        for (schema in listOf(18, 19, AppBackupJson.CURRENT_SCHEMA_VERSION)) {
            for (invalid in listOf(JsonNull, JsonPrimitive("invalid"), Json.parseToJsonElement(
                """{"formatVersion":2,"customPresets":[]}"""
            ))) {
                assertThrows(IllegalArgumentException::class.java) {
                    AppBackupJson.decodeBackup(rawBackup(schema, mapOf("defaultPlayerPresets" to invalid)))
                }
            }
        }
        for (schema in listOf(19, AppBackupJson.CURRENT_SCHEMA_VERSION)) {
            assertThrows(IllegalArgumentException::class.java) {
                AppBackupJson.decodeBackup(rawBackup(schema, emptyMap()))
            }
        }
        assertTrue(AppBackupJson.decodeBackup(rawBackup(18, emptyMap())).preferences
            .requirePresetCatalog(allowLegacy = false).state.customPresets.isEmpty())
    }

    private fun historicalBackup(schema: Int, preferences: String) =
        AppBackupJson.decodeBackup(rawBackup(schema, Json.parseToJsonElement(preferences).jsonObject))

    private fun rawBackup(schema: Int, preferences: Map<String, JsonElement>) = JsonObject(mapOf(
        "schemaVersion" to JsonPrimitive(schema),
        "createdAt" to JsonPrimitive(1),
        "canonicalListeningHistory" to Json.parseToJsonElement("""{"formatVersion":2}"""),
        "preferences" to JsonObject(preferences)
    )).toString()

    private fun archiveRoundTrip(catalog: StoredDefaultPlayerPresets): StoredDefaultPlayerPresets {
        val backup = AppBackup(createdAt = 1, preferences = BackupPreferences(
            // A valid initialized empty catalog must win over any surviving legacy fields.
            modernBackgroundStyle = "pure_black",
            defaultPlayerPresets = BackupDefaultPlayerPresets.Present(DefaultPlayerPresetCodec.encode(catalog))
        ))
        val bytes = ByteArrayOutputStream()
        BackupArchive.write(backup, bytes)
        return BackupArchive.read(bytes.toByteArray().inputStream()).preferences.requirePresetCatalog(allowLegacy = false)
    }

    private fun DefaultPlayerPresetResult.state() = (this as DefaultPlayerPresetResult.Success).state
}
