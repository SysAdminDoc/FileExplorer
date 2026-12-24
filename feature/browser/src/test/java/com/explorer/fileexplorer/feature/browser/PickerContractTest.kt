// The SAF picker started as Rohit Singh's (Rohiyaa) pull request #7.
package com.explorer.fileexplorer.feature.browser

import com.explorer.fileexplorer.core.model.FileItem
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class PickerContractTest {

    @Test
    fun wildcardAndEmptyFiltersMatchAllFiles() {
        val pdf = FileItem(name = "doc.pdf", path = "/storage/emulated/0/doc.pdf", mimeType = "application/pdf")
        assertTrue(MimeTypeMatcher.matches(pdf, emptyList()))
        assertTrue(MimeTypeMatcher.matches(pdf, listOf("*/*")))
    }

    @Test
    fun typePrefixAndExactFiltersMatchExpectedFiles() {
        val png = FileItem(name = "photo.png", path = "/storage/emulated/0/photo.png", mimeType = "image/png")
        val txt = FileItem(name = "notes.txt", path = "/storage/emulated/0/notes.txt", mimeType = "text/plain")
        val dir = FileItem(name = "Pictures", path = "/storage/emulated/0/Pictures", isDirectory = true)

        assertTrue(MimeTypeMatcher.matches(png, listOf("image/*")))
        assertFalse(MimeTypeMatcher.matches(txt, listOf("image/*")))
        assertTrue(MimeTypeMatcher.matches(txt, listOf("image/*", "text/plain")))
        assertTrue(MimeTypeMatcher.matches(dir, listOf("image/*")))
    }

    @Test
    fun extensionLookupUsedWhenMimeTypeIsGeneric() {
        val json = FileItem(
            name = "data.json",
            path = "/storage/emulated/0/data.json",
            mimeType = "application/octet-stream",
        )
        val lookup: (String) -> String? = { ext ->
            if (ext == "json") "application/json" else null
        }

        assertTrue(MimeTypeMatcher.matches(json, listOf("application/json"), lookup))
        assertFalse(MimeTypeMatcher.matches(json, listOf("image/*"), lookup))
    }

    @Test
    fun filenamePolicyRejectsTraversalAndBlankNames() {
        assertTrue(PickerFilenamePolicy.isValidFileName("backup.json"))
        assertTrue(PickerFilenamePolicy.isValidFileName("my notes (1).txt"))
        assertFalse(PickerFilenamePolicy.isValidFileName(""))
        assertFalse(PickerFilenamePolicy.isValidFileName("   "))
        assertFalse(PickerFilenamePolicy.isValidFileName("."))
        assertFalse(PickerFilenamePolicy.isValidFileName(".."))
        assertFalse(PickerFilenamePolicy.isValidFileName("sub/file.txt"))
        assertFalse(PickerFilenamePolicy.isValidFileName("sub\\file.txt"))
        assertFalse(PickerFilenamePolicy.isValidFileName("bad\u0000name.txt"))
    }

    @Test
    fun savingOverAnExistingNamePicksTheNextFreeOne() {
        val taken = setOf("report.txt", "report (1).txt", "notes", ".profile")
        assertEquals("fresh.txt", PickerFilenamePolicy.uniqueName("fresh.txt", taken::contains))
        assertEquals("report (2).txt", PickerFilenamePolicy.uniqueName("report.txt", taken::contains))
        assertEquals("notes (1)", PickerFilenamePolicy.uniqueName("notes", taken::contains))
        assertEquals(".profile (1)", PickerFilenamePolicy.uniqueName(".profile", taken::contains))
    }
}
