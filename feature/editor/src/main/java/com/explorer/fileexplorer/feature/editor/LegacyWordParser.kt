package com.explorer.fileexplorer.feature.editor

import java.nio.charset.Charset

/**
 * Word 97-2003 (.doc) reader: the piece table gives the text, paragraph and character
 * property pages give headings and bold, italic and underline runs.
 */
internal object LegacyWordParser {
    private const val WORD_IDENTIFIER = 0xA5EC
    private const val FKP_PAGE_SIZE = 512
    private const val SPRM_BOLD = 0x0835
    private const val SPRM_ITALIC = 0x0836
    private const val SPRM_UNDERLINE = 0x2A3E
    private const val SPRM_OUTLINE_LEVEL = 0x2640
    private const val SPRM_LIST_LEVEL = 0x260A
    private const val SPRM_LIST_ID = 0x460B

    private data class Piece(val cpStart: Int, val cpEnd: Int, val fc: Int, val compressed: Boolean)

    private data class FcRun<T>(val fcStart: Int, val fcEnd: Int, val value: T)

    private data class CharacterFormat(val bold: Boolean, val italic: Boolean, val underline: Boolean)

    /** [listId] is the paragraph's list (ilfo), 0 when it isn't in one. */
    private data class ParagraphFormat(val styleIndex: Int, val outlineLevel: Int?, val listId: Int = 0, val listLevel: Int = 0)

    fun parse(compound: CompoundFile): DocumentPreviewData {
        val word = compound.readStream("WordDocument") ?: error("Word document stream is missing")
        require(word.size >= 0x1AA && word.readShort(0) == WORD_IDENTIFIER) { "Unsupported Word document version" }
        val flags = word.readShort(0x0A)
        if (flags and 0x0100 != 0) throw ProtectedDocumentException()
        val tableName = if (flags and 0x0200 != 0) "1Table" else "0Table"
        val table = compound.readStream(tableName) ?: error("Word table stream is missing")
        val textLength = word.readInt(0x4C)
        val fcLcbBase = 0x9A
        fun fcLcb(index: Int): Pair<Int, Int> = word.readInt(fcLcbBase + index * 8) to word.readInt(fcLcbBase + index * 8 + 4)

        val (fcClx, lcbClx) = fcLcb(33)
        val pieces = readPieces(table, fcClx, lcbClx)
        val text = StringBuilder()
        val cpToFc = ArrayList<Int>()
        for (piece in pieces) {
            if (piece.cpStart >= textLength) break
            val end = minOf(piece.cpEnd, textLength)
            for (cp in piece.cpStart until end) {
                val offset = cp - piece.cpStart
                if (piece.compressed) {
                    val position = piece.fc + offset
                    if (position >= word.size) break
                    text.append(decodeCompressed(word[position]))
                    cpToFc += position
                } else {
                    val position = piece.fc + offset * 2
                    if (position + 1 >= word.size) break
                    text.append(word.readShort(position).toChar())
                    cpToFc += position
                }
            }
        }

        val styles = runCatching { readStyleHeadings(table, fcLcb(1)) }.getOrDefault(emptyMap())
        val paragraphFormats = runCatching { readParagraphRuns(word, table, fcLcb(13)) }.getOrDefault(emptyList())
        val characterFormats = runCatching { readCharacterRuns(word, table, fcLcb(12)) }.getOrDefault(emptyList())
        return DocumentPreviewData(
            type = PreviewDocumentType.DOC,
            blocks = buildBlocks(text, cpToFc, styles, paragraphFormats, characterFormats),
        )
    }

    private fun readPieces(table: ByteArray, fcClx: Int, lcbClx: Int): List<Piece> {
        require(fcClx >= 0 && lcbClx > 0 && fcClx + lcbClx <= table.size) { "Word piece table is missing" }
        var position = fcClx
        val end = fcClx + lcbClx
        while (position < end && table[position].toInt() == 0x01) {
            position += 3 + table.readShort(position + 1)
        }
        require(position < end && table[position].toInt() == 0x02) { "Word piece table is damaged" }
        val length = table.readInt(position + 1)
        val start = position + 5
        require(length >= 4 && start + length <= table.size) { "Word piece table is damaged" }
        val count = (length - 4) / 12
        val descriptors = start + (count + 1) * 4
        return (0 until count).map { index ->
            val rawFc = table.readInt(descriptors + index * 8 + 2)
            val compressed = rawFc and 0x40000000 != 0
            val fc = rawFc and 0x3FFFFFFF
            Piece(
                cpStart = table.readInt(start + index * 4),
                cpEnd = table.readInt(start + (index + 1) * 4),
                fc = if (compressed) fc / 2 else fc,
                compressed = compressed,
            )
        }
    }

    /** Built-in style ids 1 to 9 are Heading 1 to Heading 9; the map goes from style index to heading level. */
    private fun readStyleHeadings(table: ByteArray, location: Pair<Int, Int>): Map<Int, Int> {
        val (fc, lcb) = location
        // Word usually writes the style sheet first, so offset 0 is a normal place for it.
        if (fc < 0 || lcb <= 0 || fc + lcb > table.size) return emptyMap()
        val headerSize = table.readShort(fc)
        val count = table.readShort(fc + 2)
        val baseSize = table.readShort(fc + 4)
        var position = fc + 2 + headerSize
        val result = HashMap<Int, Int>()
        for (index in 0 until count) {
            if (position + 2 > fc + lcb) break
            val size = table.readShort(position)
            if (size >= 2 && baseSize >= 2 && position + 2 + 2 <= table.size) {
                val styleId = table.readShort(position + 2) and 0x0FFF
                if (styleId in 1..9) result[index] = styleId
            }
            position += 2 + size
        }
        return result
    }

    private fun readParagraphRuns(word: ByteArray, table: ByteArray, location: Pair<Int, Int>): List<FcRun<ParagraphFormat>> =
        readFkpRuns(word, table, location, isParagraph = true) { page, offset ->
            if (offset == 0) return@readFkpRuns ParagraphFormat(0, null)
            var size = page[offset].toInt() and 0xFF
            var start = offset + 1
            if (size == 0) {
                size = page[offset + 1].toInt() and 0xFF
                start = offset + 2
                size *= 2
            } else {
                size = size * 2 - 1
            }
            if (start + 2 > page.size) return@readFkpRuns ParagraphFormat(0, null)
            val styleIndex = page.readShort(start)
            var outline: Int? = null
            var listId = 0
            var listLevel = 0
            forEachSprm(page, start + 2, minOf(page.size, start + size)) { sprm, operand ->
                when {
                    operand >= page.size -> Unit
                    sprm == SPRM_OUTLINE_LEVEL -> outline = page[operand].toInt() and 0xFF
                    sprm == SPRM_LIST_LEVEL -> listLevel = (page[operand].toInt() and 0xFF).coerceAtMost(8)
                    sprm == SPRM_LIST_ID && operand + 2 <= page.size -> listId = page.readShort(operand)
                }
            }
            ParagraphFormat(styleIndex, outline, listId, listLevel)
        }

    private fun readCharacterRuns(word: ByteArray, table: ByteArray, location: Pair<Int, Int>): List<FcRun<CharacterFormat>> =
        readFkpRuns(word, table, location, isParagraph = false) { page, offset ->
            if (offset == 0) return@readFkpRuns CharacterFormat(bold = false, italic = false, underline = false)
            val size = page[offset].toInt() and 0xFF
            var bold = false
            var italic = false
            var underline = false
            forEachSprm(page, offset + 1, minOf(page.size, offset + 1 + size)) { sprm, operand ->
                if (operand >= page.size) return@forEachSprm
                val value = page[operand].toInt() and 0xFF
                when (sprm) {
                    SPRM_BOLD -> bold = value == 1 || value == 0x81
                    SPRM_ITALIC -> italic = value == 1 || value == 0x81
                    SPRM_UNDERLINE -> underline = value != 0
                }
            }
            CharacterFormat(bold, italic, underline)
        }

    /** Walks a bin table of formatted disk pages (FKPs) and decodes each run's properties. */
    private fun <T> readFkpRuns(
        word: ByteArray,
        table: ByteArray,
        location: Pair<Int, Int>,
        isParagraph: Boolean,
        decode: (page: ByteArray, offset: Int) -> T,
    ): List<FcRun<T>> {
        val (fc, lcb) = location
        if (fc < 0 || lcb < 8 || fc + lcb > table.size) return emptyList()
        val count = (lcb - 4) / 8
        val runs = ArrayList<FcRun<T>>()
        for (index in 0 until count) {
            val pageNumber = table.readInt(fc + (count + 1) * 4 + index * 4) and 0x3FFFFF
            val pageStart = pageNumber * FKP_PAGE_SIZE
            if (pageStart < 0 || pageStart + FKP_PAGE_SIZE > word.size) continue
            val page = word.copyOfRange(pageStart, pageStart + FKP_PAGE_SIZE)
            val runCount = page[FKP_PAGE_SIZE - 1].toInt() and 0xFF
            val entrySize = if (isParagraph) 13 else 1
            for (run in 0 until runCount) {
                val fcStart = page.readInt(run * 4)
                val fcEnd = page.readInt((run + 1) * 4)
                val entry = (runCount + 1) * 4 + run * entrySize
                if (entry >= FKP_PAGE_SIZE) break
                val offset = (page[entry].toInt() and 0xFF) * 2
                runs += FcRun(fcStart, fcEnd, decode(page, offset.coerceAtMost(FKP_PAGE_SIZE - 1)))
            }
        }
        return runs.sortedBy { it.fcStart }
    }

    private inline fun forEachSprm(bytes: ByteArray, start: Int, end: Int, action: (sprm: Int, operand: Int) -> Unit) {
        var position = start
        while (position + 2 <= end) {
            val sprm = bytes.readShort(position)
            val operand = position + 2
            val size = when (sprm shr 13) {
                0, 1 -> 1
                2, 4, 5 -> 2
                3 -> 4
                7 -> 3
                else -> when (sprm) {
                    0xD608, 0xC615 -> if (operand + 2 <= end) bytes.readShort(operand) + 2 else return
                    else -> if (operand < end) (bytes[operand].toInt() and 0xFF) + 1 else return
                }
            }
            action(sprm, operand)
            position = operand + size
        }
    }

    private fun <T> List<FcRun<T>>.lookup(fc: Int, cache: IntArray): T? {
        if (isEmpty()) return null
        var index = cache[0].coerceIn(0, lastIndex)
        if (fc < this[index].fcStart) index = 0
        while (index < size && this[index].fcEnd <= fc) index++
        cache[0] = index.coerceAtMost(lastIndex)
        return getOrNull(index)?.takeIf { fc >= it.fcStart }?.value
    }

    private fun buildBlocks(
        text: CharSequence,
        cpToFc: List<Int>,
        styles: Map<Int, Int>,
        paragraphFormats: List<FcRun<ParagraphFormat>>,
        characterFormats: List<FcRun<CharacterFormat>>,
    ): List<DocBlock> {
        val blocks = ArrayList<DocBlock>()
        val spans = ArrayList<TextSpan>()
        val tableRows = ArrayList<List<String>>()
        val currentRow = ArrayList<String>()
        val fieldStack = ArrayList<Boolean>()
        val paragraphCache = IntArray(1)
        val characterCache = IntArray(1)
        var lastWasCellMark = false

        fun flushTable() {
            if (currentRow.isNotEmpty()) tableRows += currentRow.toList()
            currentRow.clear()
            if (tableRows.isNotEmpty()) blocks += DocBlock.Table(tableRows.take(MAX_TABLE_ROWS).map { it.take(MAX_SHEET_COLUMNS) })
            tableRows.clear()
        }

        fun spanText() = spans.joinToString("") { it.text }

        fun endParagraph(cp: Int) {
            val content = spanText()
            if (content.isNotBlank()) {
                flushTable()
                val format = cpToFc.getOrNull(cp)?.let { paragraphFormats.lookup(it, paragraphCache) }
                val level = format?.outlineLevel?.takeIf { it in 0..8 }?.plus(1) ?: format?.styleIndex?.let(styles::get)
                // Word 97 keeps list numbering formats in separate tables, so list items get a bullet for their level.
                val listFormat = format?.takeIf { it.listId != 0 }
                blocks += when {
                    level != null -> DocBlock.Heading(level, spans.toList())
                    listFormat != null -> DocBlock.Paragraph(spans.toList(), listLevel = listFormat.listLevel, listMarker = bullet(listFormat.listLevel))
                    else -> DocBlock.Paragraph(spans.toList())
                }
            }
            spans.clear()
        }

        for (cp in text.indices) {
            if (blocks.size >= MAX_PREVIEW_BLOCKS) break
            val character = text[cp]
            when (character.code) {
                0x13 -> {
                    fieldStack += true
                    continue
                }
                0x14 -> {
                    if (fieldStack.isNotEmpty()) fieldStack[fieldStack.lastIndex] = false
                    continue
                }
                0x15 -> {
                    if (fieldStack.isNotEmpty()) fieldStack.removeAt(fieldStack.lastIndex)
                    continue
                }
            }
            if (fieldStack.any { it }) continue
            when (character.code) {
                0x0D, 0x0C -> {
                    endParagraph(cp)
                    lastWasCellMark = false
                }
                0x07 -> {
                    if (lastWasCellMark && spans.isEmpty()) {
                        tableRows += currentRow.toList()
                        currentRow.clear()
                        lastWasCellMark = false
                    } else {
                        currentRow += spanText().trim()
                        spans.clear()
                        lastWasCellMark = true
                    }
                }
                0x01, 0x02, 0x05, 0x08, 0x1F -> Unit
                else -> {
                    lastWasCellMark = false
                    val output = when (character.code) {
                        0x0B -> "\n"
                        0x09 -> "\t"
                        0x1E -> "-"
                        0xA0 -> " "
                        in 0x00..0x1F -> ""
                        else -> character.toString()
                    }
                    if (output.isEmpty()) continue
                    val format = cpToFc.getOrNull(cp)?.let { characterFormats.lookup(it, characterCache) }
                    spans.appendMerged(TextSpan(output, format?.bold == true, format?.italic == true, format?.underline == true))
                }
            }
        }
        endParagraph(text.length - 1)
        flushTable()
        return blocks
    }

    private val WINDOWS_1252: Charset = Charset.forName("windows-1252")

    private fun decodeCompressed(byte: Byte): Char = String(byteArrayOf(byte), WINDOWS_1252).firstOrNull() ?: ' '
}
