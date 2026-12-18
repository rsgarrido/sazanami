package io.github.rsgarrido.sazanami.online

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.w3c.dom.Element
import java.io.File
import javax.xml.parsers.DocumentBuilderFactory

/** Static checks of the manifest and network security configuration sources. */
class OnlineNetworkConfigurationTest {
    private val main = listOf(File("src/main"), File("app/src/main")).first { it.isDirectory }
    private val androidNs = "http://schemas.android.com/apk/res/android"

    private fun parse(file: File): Element = DocumentBuilderFactory.newInstance()
        .apply { isNamespaceAware = true }
        .newDocumentBuilder()
        .parse(file)
        .documentElement

    private fun Element.children(tag: String): List<Element> {
        val nodes = getElementsByTagName(tag)
        return (0 until nodes.length).map { nodes.item(it) as Element }
    }

    @Test fun manifestDeclaresNetworkPermissionsAndTheSecurityConfig() {
        val manifest = parse(File(main, "AndroidManifest.xml"))
        val permissions = manifest.children("uses-permission").map { it.getAttributeNS(androidNs, "name") }
        assertTrue("android.permission.INTERNET" in permissions)
        assertTrue("android.permission.ACCESS_NETWORK_STATE" in permissions)

        val application = manifest.children("application").single()
        assertEquals("@xml/network_security_config", application.getAttributeNS(androidNs, "networkSecurityConfig"))
        // Cleartext must not be re-enabled from the manifest either.
        assertTrue(application.getAttributeNS(androidNs, "usesCleartextTraffic") != "true")
    }

    @Test fun networkSecurityConfigForbidsCleartextAndUserCertificates() {
        val config = parse(File(main, "res/xml/network_security_config.xml"))
        val base = config.children("base-config").single()
        assertEquals("false", base.getAttribute("cleartextTrafficPermitted"))
        val sources = base.children("certificates").map { it.getAttribute("src") }
        assertEquals(listOf("system"), sources)
        assertTrue("No per-domain exceptions", config.children("domain-config").isEmpty())
        assertTrue("No debug overrides", config.children("debug-overrides").isEmpty())
        assertTrue("No pinning that could brick future providers", config.children("pin-set").isEmpty())
    }
}
