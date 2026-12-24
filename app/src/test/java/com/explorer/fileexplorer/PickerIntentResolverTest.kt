// The SAF picker started as Rohit Singh's (Rohiyaa) pull request #7.
package com.explorer.fileexplorer

import android.content.Intent
import com.explorer.fileexplorer.feature.browser.PickerMode
import java.nio.file.FileSystemException
import java.nio.file.Files
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class PickerIntentResolverTest {

    @Test
    fun resolvePickerModeMapsSafActionsAndIgnoresOtherActions() {
        assertEquals(PickerMode.PICK_FILE, PickerIntentResolver.resolvePickerMode(Intent.ACTION_GET_CONTENT))
        assertEquals(PickerMode.PICK_FILE, PickerIntentResolver.resolvePickerMode(Intent.ACTION_OPEN_DOCUMENT))
        assertEquals(PickerMode.CREATE_FILE, PickerIntentResolver.resolvePickerMode(Intent.ACTION_CREATE_DOCUMENT))
        assertEquals(PickerMode.PICK_DIRECTORY, PickerIntentResolver.resolvePickerMode(Intent.ACTION_OPEN_DOCUMENT_TREE))
        assertEquals(PickerMode.NONE, PickerIntentResolver.resolvePickerMode(Intent.ACTION_MAIN))
        assertEquals(PickerMode.NONE, PickerIntentResolver.resolvePickerMode(null as String?))
    }

    @Test
    fun resolvePickerRequestExtractsExtrasAndDefaults() {
        val multiOpen = PickerIntentResolver.resolvePickerRequest(
            action = Intent.ACTION_OPEN_DOCUMENT,
            type = "*/*",
            extraMimeTypes = arrayOf("image/*", "application/pdf"),
            allowMultiple = true,
            title = null,
        )
        assertEquals(PickerMode.PICK_FILE, multiOpen.mode)
        assertEquals(listOf("image/*", "application/pdf"), multiOpen.mimeTypes)
        assertTrue(multiOpen.allowMultiple)
        assertFalse(multiOpen.requireLocalStorageRoot)

        val createDefault = PickerIntentResolver.resolvePickerRequest(
            action = Intent.ACTION_CREATE_DOCUMENT,
            type = "text/plain",
            title = "  ",
        )
        assertEquals(PickerMode.CREATE_FILE, createDefault.mode)
        assertEquals("untitled", createDefault.initialTitle)
        assertEquals(listOf("text/plain"), createDefault.mimeTypes)
        assertFalse(createDefault.allowMultiple)

        val createNamed = PickerIntentResolver.resolvePickerRequest(
            action = Intent.ACTION_CREATE_DOCUMENT,
            type = "application/json",
            title = "export.json",
        )
        assertEquals("export.json", createNamed.initialTitle)

        val tree = PickerIntentResolver.resolvePickerRequest(
            action = Intent.ACTION_OPEN_DOCUMENT_TREE,
            type = null,
            allowMultiple = true,
        )
        assertEquals(PickerMode.PICK_DIRECTORY, tree.mode)
        assertTrue(tree.requireLocalStorageRoot)
        assertFalse(tree.allowMultiple)
    }

    @Test
    fun documentsProviderRootCheckAcceptsDescendantsAndRejectsEscapes() {
        val tempDir = Files.createTempDirectory("picker-root-check")
        val outsideDir = Files.createTempDirectory("picker-outside")
        try {
            val root = tempDir.toFile()
            val nested = Files.createDirectories(tempDir.resolve("Download/sub")).toFile()
            // Files.writeString isn't on the Android unit-test classpath.
            val childFile = nested.resolve("sample.txt").apply { writeText("hi") }

            assertTrue(PickerIntentResolver.isWithinDocumentsProviderRoot(root, root))
            assertTrue(PickerIntentResolver.isWithinDocumentsProviderRoot(nested, root))
            assertTrue(PickerIntentResolver.isWithinDocumentsProviderRoot(childFile, root))
            assertFalse(PickerIntentResolver.isWithinDocumentsProviderRoot(outsideDir.toFile(), root))

            val symlink = tempDir.resolve("escape-link")
            try {
                Files.createSymbolicLink(symlink, outsideDir)
            } catch (_: UnsupportedOperationException) {
                return
            } catch (_: SecurityException) {
                return
            } catch (exception: FileSystemException) {
                if (System.getProperty("os.name").startsWith("Windows", ignoreCase = true)) {
                    return
                }
                throw exception
            }
            assertFalse(PickerIntentResolver.isWithinDocumentsProviderRoot(symlink.toFile(), root))
        } finally {
            tempDir.toFile().deleteRecursively()
            outsideDir.toFile().deleteRecursively()
        }
    }
}
