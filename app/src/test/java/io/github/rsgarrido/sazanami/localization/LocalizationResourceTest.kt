package io.github.rsgarrido.sazanami.localization

import java.io.File
import javax.xml.parsers.DocumentBuilderFactory
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.w3c.dom.Element

class LocalizationResourceTest {
    private val resources = listOf(File("src/main/res"), File("app/src/main/res"))
        .first { it.isDirectory }

    @Test
    fun advertisedLanguagesAndBrazilianAutonymMatchTheLanguageModel() {
        val listedLocales = readXml(resources.resolve("xml/locales_config.xml")).childElements()
            .map { it.getAttributeNS("http://schemas.android.com/apk/res/android", "name") }
        assertEquals(listOf("en", "es", "pt-BR"), listedLocales)
        assertEquals(AppLanguage.entries.mapNotNull(AppLanguage::localeTag), listedLocales)

        val key = ResourceKey("string", "app_language_brazilian_portuguese")
        val english = readValues("values").getValue(key)
        assertEquals("false", english.getAttribute("translatable"))
        assertEquals("Português (Brasil)", english.textContent)
        assertFalse(key in readValues("values-es"))
        assertFalse(key in readValues("values-pt-rBR"))
    }

    @Test
    fun allAdvertisedTranslationsHaveFullEligibleResourceParity() {
        val defaults = readValues("values").filterValues { it.getAttribute("translatable") != "false" }
        val spanish = readValues("values-es")
        val portuguese = readValues("values-pt-rBR")

        assertEquals("Spanish keys missing from the locale", emptySet<ResourceKey>(), defaults.keys - spanish.keys)
        assertEquals("Unexpected Spanish keys", emptySet<ResourceKey>(), spanish.keys - defaults.keys)
        assertEquals("Portuguese keys missing from the locale", emptySet<ResourceKey>(), defaults.keys - portuguese.keys)
        assertEquals("Unexpected Portuguese keys", emptySet<ResourceKey>(), portuguese.keys - defaults.keys)
        val everydayResources = setOf(
            ResourceKey("string", "settings_choose_language"),
            ResourceKey("string", "onboarding_music_preparing"),
            ResourceKey("string", "library_search_no_results"),
            ResourceKey("string", "playlist_song_removed"),
            ResourceKey("plurals", "playlist_picker_confirm_destinations"),
            ResourceKey("string", "smart_new_smart_playlist"),
            ResourceKey("string", "player_open_queues"),
            ResourceKey("string", "external_audio_cannot_open"),
            ResourceKey("string", "widget_configure_title"),
            ResourceKey("string", "widget_artwork_player_name"),
            ResourceKey("plurals", "auto_browse_song_count")
        )
        assertEquals(emptySet<ResourceKey>(), everydayResources - portuguese.keys)

        verifyFormats(defaults, spanish, "es")
        verifyFormats(defaults, portuguese, "pt-BR")
    }

    private fun verifyFormats(
        defaults: Map<ResourceKey, Element>,
        localized: Map<ResourceKey, Element>,
        language: String
    ) {
        for ((key, element) in localized) {
            val original = defaults.getValue(key)
            if (key.type == "plurals") {
                val sourceItems = pluralItems(original, key)
                val translatedItems = pluralItems(element, key)
                if (language == "pt-BR") {
                    assertTrue("$key requires Brazilian Portuguese one, many and other forms",
                        translatedItems.keys.containsAll(listOf("one", "many", "other")))
                    assertTrue("$key must format the quantity in 'one', which also matches zero in pt-BR",
                        placeholders(translatedItems.getValue("one")).any { it != "%%" && it != "%n" })
                }
                for ((quantity, text) in translatedItems) {
                    val source = sourceItems[quantity] ?: sourceItems.getValue("other")
                    verifyTextContract("$language $key ($quantity)", source, text)
                }
                // Android falls back to the locale's 'other' item for an omitted quantity.
                for ((quantity, text) in sourceItems) {
                    val translated = translatedItems[quantity] ?: translatedItems.getValue("other")
                    verifyTextContract("$language $key ($quantity)", text, translated)
                }
            } else {
                verifyTextContract("$language $key", original.textContent, element.textContent)
            }
        }
    }

    private fun pluralItems(element: Element, key: ResourceKey): Map<String, String> {
        val items = element.childElements()
        val quantities = items.map { it.getAttribute("quantity") }
        assertTrue("$key must contain only valid quantity items", items.all {
            it.tagName == "item" && it.getAttribute("quantity") in pluralQuantities && it.textContent.isNotBlank()
        })
        assertEquals("$key has duplicate quantities", quantities.size, quantities.toSet().size)
        assertTrue("$key requires 'other'", "other" in quantities)
        return items.associate { it.getAttribute("quantity") to it.textContent }
    }

    private fun readValues(directory: String): Map<ResourceKey, Element> = buildMap {
        for (file in resources.resolve(directory).listFiles().orEmpty().filter { it.extension == "xml" }) {
            for (resource in readXml(file).childElements()) {
                if (resource.tagName !in setOf("string", "plurals")) continue
                val key = ResourceKey(resource.tagName, resource.getAttribute("name"))
                assertTrue("$file contains an unnamed or empty $key", key.name.isNotBlank() &&
                    resource.textContent.isNotBlank())
                assertFalse("Duplicate $key in $directory", containsKey(key))
                put(key, resource)
            }
        }
    }

    private fun readXml(file: File): Element = DocumentBuilderFactory.newInstance().apply {
        isNamespaceAware = true
        setFeature("http://apache.org/xml/features/disallow-doctype-decl", true)
    }.newDocumentBuilder().parse(file).documentElement

    private fun Element.childElements(): List<Element> =
        (0 until childNodes.length).mapNotNull { childNodes.item(it) as? Element }

    private fun placeholders(text: String): List<String> =
        printfPattern.findAll(text).map { it.value }.sorted().toList()

    private fun verifyTextContract(label: String, source: String, translated: String) {
        assertEquals(label, placeholders(source), placeholders(translated))
        assertEquals("$label has mismatched percentage signs", source.count { it == '%' },
            translated.count { it == '%' })
        assertFalse("$label has an invalid Android escape", invalidEscape.containsMatchIn(translated))
        assertEquals("$label has mismatched line-break escapes",
            escapedLineBreak.findAll(source).count(), escapedLineBreak.findAll(translated).count())
    }

    private data class ResourceKey(val type: String, val name: String)

    private companion object {
        val pluralQuantities = setOf("zero", "one", "two", "few", "many", "other")
        val printfPattern = Regex("""%(?:\d+\$)?[-#+ 0,(<]*\d*(?:\.\d+)?(?:[tT][a-zA-Z]|[a-zA-Z%])""")
        val invalidEscape = Regex("""(?<!\\)\\(?![ntr'"\\@?]|u[\da-fA-F]{4})""")
        val escapedLineBreak = Regex("""(?<!\\)\\n""")
    }
}
