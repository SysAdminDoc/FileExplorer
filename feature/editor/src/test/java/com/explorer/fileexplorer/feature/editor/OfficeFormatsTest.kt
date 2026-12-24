package com.explorer.fileexplorer.feature.editor

import java.io.File
import java.util.zip.GZIPInputStream
import java.util.zip.ZipEntry
import java.util.zip.ZipFile
import java.util.zip.ZipOutputStream
import javax.xml.parsers.DocumentBuilder
import javax.xml.parsers.DocumentBuilderFactory
import javax.xml.parsers.ParserConfigurationException
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertTrue

/**
 * The fixtures were written once in LibreOffice from one flat ODF source per kind and saved in every format,
 * so each family must read back the same content.
 */
class OfficeFormatsTest {
    @Test
    fun wordProcessorFormatsKeepHeadingsStylesListsAndTables() {
        for (extension in listOf("docx", "odt", "doc")) {
            val data = parseFixture(extension)

            val headings = data.blocks.filterIsInstance<DocBlock.Heading>().map { it.level to it.plainText() }
            assertEquals(listOf(1 to "Quarterly Report", 2 to "Highlights"), headings, extension)

            val paragraphs = data.blocks.filterIsInstance<DocBlock.Paragraph>()
            val styled = paragraphs.first { it.plainText().startsWith("The first paragraph") }
            assertEquals("The first paragraph has bold words and italic words in it.", styled.plainText(), extension)
            assertTrue(styled.spans.any { it.bold && it.text.contains("bold words") }, "$extension bold run")
            assertTrue(styled.spans.any { it.italic && it.text.contains("italic words") }, "$extension italic run")
            assertTrue(styled.spans.none { it.bold && it.text.contains("has") }, "$extension plain run stays plain")

            val listItems = paragraphs.filter { it.listMarker != null }.map { it.plainText() }
            assertEquals(listOf("Revenue grew", "Costs fell"), listItems, extension)

            val table = data.blocks.filterIsInstance<DocBlock.Table>().single()
            assertEquals(listOf(listOf("Region", "Sales"), listOf("North", "1200")), table.rows, extension)

            assertTrue(data.paragraphs.contains("Größe und Grüße, 日本語 text survives."), "$extension non-Latin text")
        }
    }

    @Test
    fun spreadsheetFormatsKeepEverySheetAndCellPosition() {
        for (extension in listOf("xlsx", "ods", "xls")) {
            val data = parseFixture(extension)

            assertEquals(listOf("Budget", "Notes"), data.sheets.map(Sheet::name), extension)
            val budget = data.sheets[0].rows.associate { it.number to it.cells }
            assertEquals(listOf("Item", "Cost", "Paid"), budget[1], extension)
            assertEquals(listOf("Rent", "1500", "TRUE"), budget[2], extension)
            assertEquals(listOf("Power", "150"), budget[3]?.trimEnd(), extension)
            assertEquals(listOf("", "", "gap row C4"), budget[4], extension)

            val notes = data.sheets[1].rows.map { it.cells.trimEnd() }
            assertEquals(listOf(listOf("Second sheet"), listOf("Ünïcode ✓")), notes, extension)
        }
    }

    @Test
    fun presentationFormatsKeepSlideOrderTitlesAndBullets() {
        for (extension in listOf("pptx", "odp", "ppt")) {
            val data = parseFixture(extension)

            assertEquals(listOf("Welcome Slide", "Plans Ahead", "Thanks Everyone"), data.slides.map(Slide::title), extension)
            val firstSlideText = data.slides[0].elements.filterNot { it.isTitle }.flatMap { it.paragraphs }.map { paragraph ->
                paragraph.spans.joinToString("") { it.text }
            }
            assertEquals(listOf("First point", "Second point"), firstSlideText, extension)
            assertTrue(data.slideAspectRatio in 1.3f..1.8f, "$extension aspect ${data.slideAspectRatio}")
            data.slides.flatMap { it.elements }.forEach { element ->
                assertTrue(element.x in -0.01f..1.01f && element.y in -0.01f..1.01f, "$extension element inside the slide: $element")
            }
        }
    }

    @Test
    fun legacyFormatsFallBackToZipContentWhenRenamed() {
        val docx = fixture("docx")
        val renamed = File.createTempFile("renamed", ".doc")
        try {
            docx.copyTo(renamed, overwrite = true)
            val data = DocumentPreviewParser.parse(renamed.path)
            assertTrue(data.paragraphs.contains("Quarterly Report"))
        } finally {
            renamed.delete()
            docx.delete()
        }
    }

    @Test
    fun encryptedOfficeFilesReportProtection() {
        val file = File.createTempFile("protected", ".docx")
        try {
            // Password-protected OOXML files are OLE2 containers holding EncryptionInfo and EncryptedPackage.
            file.writeBytes(compoundFile(mapOf("EncryptionInfo" to ByteArray(4096), "EncryptedPackage" to ByteArray(4096))))
            assertFailsWith<ProtectedDocumentException> { DocumentPreviewParser.parse(file.path) }
        } finally {
            file.delete()
        }
    }

    @Test
    fun spreadsheetDatesUseTheirNumberFormat() {
        val file = zipFile(
            ".xlsx",
            "xl/workbook.xml" to """
                <workbook xmlns="http://schemas.openxmlformats.org/spreadsheetml/2006/main"
                          xmlns:r="http://schemas.openxmlformats.org/officeDocument/2006/relationships">
                  <sheets><sheet name="Dates" sheetId="1" r:id="rId1"/></sheets>
                </workbook>
            """.trimIndent(),
            "xl/_rels/workbook.xml.rels" to """
                <Relationships xmlns="http://schemas.openxmlformats.org/package/2006/relationships">
                  <Relationship Id="rId1" Type="http://schemas.openxmlformats.org/officeDocument/2006/relationships/worksheet" Target="worksheets/sheet1.xml"/>
                </Relationships>
            """.trimIndent(),
            "xl/styles.xml" to """
                <styleSheet xmlns="http://schemas.openxmlformats.org/spreadsheetml/2006/main">
                  <numFmts count="1"><numFmt numFmtId="164" formatCode="yyyy\-mm\-dd\ hh:mm"/></numFmts>
                  <cellXfs count="3"><xf numFmtId="0"/><xf numFmtId="14"/><xf numFmtId="164"/></cellXfs>
                </styleSheet>
            """.trimIndent(),
            "xl/worksheets/sheet1.xml" to """
                <worksheet xmlns="http://schemas.openxmlformats.org/spreadsheetml/2006/main">
                  <sheetData>
                    <row r="1"><c r="A1"><v>45000</v></c><c r="B1" s="1"><v>45000</v></c><c r="C1" s="2"><v>45000.5</v></c></row>
                  </sheetData>
                </worksheet>
            """.trimIndent(),
        )
        try {
            val cells = DocumentPreviewParser.parse(file.path).sheets.single().rows.single().cells
            assertEquals(listOf("45000", "2023-03-15", "2023-03-15 12:00"), cells)
        } finally {
            file.delete()
        }
    }

    @Test
    fun partsParseWithAndroidsStricterXmlFactory() {
        val file = fixture("docx")
        val part = try {
            ZipFile(file).use { zip -> zip.getInputStream(zip.getEntry("word/document.xml")).readBytes() }
        } finally {
            file.delete()
        }

        val document = parseSecureXml(part, AndroidLikeFactory())

        assertTrue(document.descendants("p").isNotEmpty(), "paragraphs parsed")
    }

    @Test
    fun partsDeclaringADtdAreRefused() {
        val entities = """<?xml version="1.0"?><!DOCTYPE a [<!ENTITY x "xx">]><a>&x;</a>""".toByteArray()
        assertFailsWith<IllegalArgumentException> { parseSecureXml(entities, AndroidLikeFactory()) }

        val utf16 = """<?xml version="1.0" encoding="UTF-16"?><!DOCTYPE a><a/>""".toByteArray(Charsets.UTF_16LE)
        assertFailsWith<IllegalArgumentException> { parseSecureXml(byteArrayOf(0xFF.toByte(), 0xFE.toByte()) + utf16) }
    }

    /** Behaves like Android's DocumentBuilderFactory, which refuses every feature except the two SAX ones. */
    private class AndroidLikeFactory : DocumentBuilderFactory() {
        private val delegate = DocumentBuilderFactory.newInstance()

        override fun newDocumentBuilder(): DocumentBuilder {
            delegate.isNamespaceAware = isNamespaceAware
            return delegate.newDocumentBuilder()
        }

        override fun setFeature(name: String?, value: Boolean) {
            when (name) {
                "http://xml.org/sax/features/namespaces" -> isNamespaceAware = value
                "http://xml.org/sax/features/validation" -> isValidating = value
                else -> throw ParserConfigurationException(name)
            }
        }

        override fun getFeature(name: String?): Boolean = throw ParserConfigurationException(name)

        override fun setAttribute(name: String?, value: Any?): Unit = throw IllegalArgumentException(name)

        override fun getAttribute(name: String?): Any = throw IllegalArgumentException(name)
    }

    private fun List<String>.trimEnd(): List<String> = dropLastWhile(String::isEmpty)

    private fun parseFixture(extension: String): DocumentPreviewData {
        val file = fixture(extension)
        try {
            val data = DocumentPreviewParser.parse(file.path)
            assertEquals(PreviewDocumentType.fromExtension(extension), data.type, extension)
            return data
        } finally {
            file.delete()
        }
    }

    private fun fixture(extension: String): File {
        val plain = javaClass.getResourceAsStream("/office/sample.$extension")
        val stream = plain ?: javaClass.getResourceAsStream("/office/sample.$extension.gz")?.let(::GZIPInputStream)
        checkNotNull(stream) { "missing fixture sample.$extension" }
        val file = File.createTempFile("sample", ".$extension")
        stream.use { input -> file.outputStream().use { input.copyTo(it) } }
        return file
    }

    private fun zipFile(suffix: String, vararg entries: Pair<String, String>): File {
        val file = File.createTempFile("office", suffix)
        ZipOutputStream(file.outputStream()).use { zip ->
            entries.forEach { (name, content) ->
                zip.putNextEntry(ZipEntry(name))
                zip.write(content.toByteArray())
                zip.closeEntry()
            }
        }
        return file
    }

    /** A minimal version 3 compound file with the given root streams, each stored in regular sectors. */
    private fun compoundFile(streams: Map<String, ByteArray>): ByteArray {
        val sector = 512
        val names = streams.keys.toList()
        val dataSectors = streams.values.map { (it.size + sector - 1) / sector }
        val directorySectors = ((names.size + 1) * 128 + sector - 1) / sector
        val totalData = dataSectors.sum() + directorySectors
        val fatSectors = 1
        val fat = IntArray(sector / 4) { FREE }
        var next = 0
        val starts = dataSectors.map { count ->
            val start = next
            for (i in 0 until count) fat[next + i] = if (i == count - 1) END else next + i + 1
            next += count
            start
        }
        val directoryStart = next
        for (i in 0 until directorySectors) fat[next + i] = if (i == directorySectors - 1) END else next + i + 1
        next += directorySectors
        fat[next] = FAT_SECTOR
        val fatSectorNumber = next
        check(totalData + fatSectors <= sector / 4)

        val out = ByteArray(sector * (1 + next + 1))
        fun putInt(at: Int, value: Int) {
            for (b in 0 until 4) out[at + b] = (value ushr (8 * b)).toByte()
        }
        fun putShort(at: Int, value: Int) {
            out[at] = value.toByte()
            out[at + 1] = (value ushr 8).toByte()
        }
        val signature = longArrayOf(0xD0, 0xCF, 0x11, 0xE0, 0xA1, 0xB1, 0x1A, 0xE1)
        signature.forEachIndexed { index, value -> out[index] = value.toByte() }
        putShort(0x18, 0x3E)
        putShort(0x1A, 3)
        putShort(0x1C, 0xFFFE)
        putShort(0x1E, 9)
        putShort(0x20, 6)
        putInt(0x2C, fatSectors)
        putInt(0x30, directoryStart)
        putInt(0x38, 4096)
        putInt(0x3C, END)
        putInt(0x40, 0)
        putInt(0x44, END)
        putInt(0x48, 0)
        putInt(0x4C, fatSectorNumber)
        for (i in 1 until 109) putInt(0x4C + i * 4, FREE)

        fun sectorOffset(number: Int) = sector * (number + 1)
        streams.values.forEachIndexed { index, bytes -> bytes.copyInto(out, sectorOffset(starts[index])) }
        fat.forEachIndexed { index, value -> putInt(sectorOffset(fatSectorNumber) + index * 4, value) }

        fun directoryEntry(index: Int, name: String, type: Int, child: Int, right: Int, start: Int, size: Int) {
            val at = sectorOffset(directoryStart) + index * 128
            name.forEachIndexed { i, c -> putShort(at + i * 2, c.code) }
            putShort(at + 0x40, (name.length + 1) * 2)
            out[at + 0x42] = type.toByte()
            out[at + 0x43] = 1
            putInt(at + 0x44, NO_STREAM)
            putInt(at + 0x48, right)
            putInt(at + 0x4C, child)
            putInt(at + 0x74, start)
            putInt(at + 0x78, size)
        }
        directoryEntry(0, "Root Entry", 5, child = 1, right = NO_STREAM, start = END, size = 0)
        names.forEachIndexed { index, name ->
            val right = if (index + 2 <= names.size) index + 2 else NO_STREAM
            directoryEntry(index + 1, name, 2, child = NO_STREAM, right = right, start = starts[index], size = streams.getValue(name).size)
        }
        return out
    }

    private companion object {
        const val FREE = -1
        const val END = -2
        const val FAT_SECTOR = -3
        const val NO_STREAM = -1
    }
}
