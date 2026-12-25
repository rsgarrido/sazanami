package io.github.rsgarrido.sazanami.data

import android.content.Context
import android.content.SharedPreferences
import java.io.File
import java.io.IOException
import javax.xml.parsers.DocumentBuilderFactory
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.mockito.ArgumentMatchers.anyString
import org.mockito.ArgumentMatchers.nullable
import org.mockito.Mockito.doAnswer
import org.mockito.Mockito.mock
import org.mockito.Mockito.never
import org.mockito.Mockito.verify
import org.mockito.Mockito.`when`
import org.w3c.dom.Element

/** The marks of batches under way: they outlive the process, but come with neither a backup nor a transfer. */
class BatchInterruptionStoreTest {
    @get:Rule val temporary = TemporaryFolder()

    /** What the preferences of earlier versions hold. */
    private val earlier = mutableMapOf<String, String?>()
    private val editor: SharedPreferences.Editor = mock(SharedPreferences.Editor::class.java)
    private val context: Context = mock(Context::class.java)
    private val directory get() = File(temporary.root, "batch_interruptions")

    @Before fun setUp() {
        val preferences = mock(SharedPreferences::class.java)
        `when`(context.applicationContext).thenReturn(context)
        `when`(context.noBackupFilesDir).thenReturn(temporary.root)
        `when`(context.getSharedPreferences("batch_metadata_recovery", Context.MODE_PRIVATE)).thenReturn(preferences)
        `when`(preferences.edit()).thenReturn(editor)
        doAnswer { call -> earlier[call.getArgument<String>(0)] ?: call.getArgument<String?>(1) }
            .`when`(preferences).getString(anyString(), nullable(String::class.java))
        doAnswer { call -> earlier.remove(call.getArgument<String>(0)); editor }.`when`(editor).remove(anyString())
    }

    /** As each process makes its own. */
    private fun store() = FileBatchInterruptionStore(context)

    @Test fun aMarkOutlivesTheProcessWhereAndroidBacksNothingUp() {
        assertNull(store().interruptedOperationId())
        assertFalse("Looking for one stores nothing", directory.exists())
        store().markActive("one")
        assertTrue(File(directory, "one").isFile)
        verify(editor, never()).putString(anyString(), nullable(String::class.java))
        assertEquals("one", store().interruptedOperationId())
        store().clear("one")
        assertNull(store().interruptedOperationId())
        assertEquals(0, directory.list()!!.size)
    }

    @Test fun noBatchOverwritesOrClearsTheMarkOfAnother() {
        store().markActive("interrupted")
        // The next process has a batch before the user was told of that one.
        val next = store()
        next.markActive("next")
        next.clear("another")
        assertEquals(setOf("interrupted", "next"), directory.list()!!.toSet())
        next.clear("next")
        assertEquals("interrupted", store().interruptedOperationId())
        next.clear("interrupted")
        assertNull(store().interruptedOperationId())
    }

    @Test fun theMarkOfAnEarlierVersionIsToldAndCleared() {
        earlier["active_operation_id"] = "earlier"
        val updated = store()
        assertEquals("earlier", updated.interruptedOperationId())
        updated.markActive("next")
        updated.clear("next")
        assertEquals("Not by another batch", "earlier", store().interruptedOperationId())
        updated.clear("earlier")
        assertNull(store().interruptedOperationId())
        assertTrue(earlier.isEmpty())
    }

    @Test fun aMarkThatCannotBeStoredIsNotPassedOver() {
        directory.writeText("In the way")
        assertThrows(IOException::class.java) { store().markActive("one") }
        assertNull(store().interruptedOperationId())
    }

    // --- Backups ------------------------------------------------------------------------------------------

    /** The rules of the installed version also hold for what is restored, such as from a backup of an earlier one. */
    @Test fun theMarkOfAnEarlierVersionIsInNoBackupOrTransfer() {
        val everywhere = readXml("backup_rules.xml")
        val rules = readXml("data_extraction_rules.xml")
        val sections = listOf("cloud-backup", "device-transfer").map { rules.getElementsByTagName(it).item(0) as Element }
        (sections + everywhere).forEach { section ->
            val excludes = section.getElementsByTagName("exclude")
            val paths = (0 until excludes.length).map { excludes.item(it) as Element }
                .filter { it.getAttribute("domain") == "sharedpref" }.map { it.getAttribute("path") }
            assertTrue("${section.tagName}: $paths", "batch_metadata_recovery.xml" in paths)
        }
    }

    @Test fun theAppsOwnBackupsKnowOfNoBatch() {
        val sources = listOf(File("src/main"), File("app/src/main")).first { it.isDirectory }
            .resolve("java/io/github/rsgarrido/sazanami/data/backup").listFiles { file -> file.extension == "kt" }!!
        assertTrue("Expected the backup sources", sources.any { it.name == "BackupRepository.kt" })
        val state = Regex("""\w*BatchInterruption\w*|\bBatchMetadata\w*|\bSharedPreferences\b|\bnoBackupFilesDir\b|batch_metadata_recovery""")
        assertEquals(emptyList<String>(), sources.filter { state.containsMatchIn(it.readText()) }.map { it.name })
    }

    private fun readXml(name: String): Element = DocumentBuilderFactory.newInstance().newDocumentBuilder()
        .parse(listOf(File("src/main/res/xml"), File("app/src/main/res/xml")).first { it.isDirectory }.resolve(name))
        .documentElement
}
