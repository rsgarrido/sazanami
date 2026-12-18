package io.github.rsgarrido.sazanami.online

import io.github.rsgarrido.sazanami.data.backup.AppBackup
import io.github.rsgarrido.sazanami.data.backup.BackupPreferences
import java.io.File
import javax.xml.parsers.DocumentBuilderFactory
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.w3c.dom.Element

class OnlineConsentBackupExclusionTest {
    private val resources = listOf(File("src/main/res"), File("app/src/main/res")).first { it.isDirectory }
    private val consentPath = "datastore/${DataStoreOnlineConsentPersistence.DATASTORE_FILE}"
    private val preservedExclusions = setOf(
        "sharedpref:installation_media_access_permissions.xml",
        "sharedpref:media_access_permissions.xml",
        "sharedpref:now_playing_widget_snapshot.xml",
        "file:datastore/GlanceAppWidgetManager.preferences_pb"
    )

    @Test
    fun consentUsesItsOwnFileApartFromGeneralPreferences() {
        assertEquals("online_features.preferences_pb", DataStoreOnlineConsentPersistence.DATASTORE_FILE)
    }

    @Test
    fun legacyFullBackupExcludesConsentAndKeepsExistingExclusions() {
        val root = readXml("xml/backup_rules.xml")
        assertEquals("full-backup-content", root.tagName)
        assertExclusions(root)
    }

    @Test
    fun cloudBackupAndDeviceTransferExcludeConsentAndKeepExistingExclusions() {
        val root = readXml("xml/data_extraction_rules.xml")
        listOf("cloud-backup", "device-transfer").forEach { section ->
            val elements = root.getElementsByTagName(section)
            assertEquals(section, 1, elements.length)
            assertExclusions(elements.item(0) as Element)
        }
    }

    @Test
    fun appBackupPreferencesCarryNoOnlineConsent() {
        listOf(AppBackup::class.java, BackupPreferences::class.java).forEach { type ->
            val names = type.declaredFields.map { it.name.lowercase() }
            assertFalse("${type.simpleName} must not carry online consent: $names",
                names.any { "online" in it || "consent" in it || "disclosure" in it })
        }
    }

    private fun assertExclusions(section: Element) {
        val excludes = section.getElementsByTagName("exclude")
        val entries = (0 until excludes.length).map { index ->
            val element = excludes.item(index) as Element
            "${element.getAttribute("domain")}:${element.getAttribute("path")}"
        }.toSet()
        assertTrue("$entries must exclude online consent", "file:$consentPath" in entries)
        assertTrue("$entries must keep existing exclusions", entries.containsAll(preservedExclusions))
        assertEquals(entries.toString(), 0, section.getElementsByTagName("include").length)
    }

    private fun readXml(relativePath: String): Element = DocumentBuilderFactory.newInstance()
        .newDocumentBuilder()
        .parse(resources.resolve(relativePath))
        .documentElement
}
