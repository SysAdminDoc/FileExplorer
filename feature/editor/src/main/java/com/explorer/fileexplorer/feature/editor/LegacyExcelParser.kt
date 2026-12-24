package com.explorer.fileexplorer.feature.editor

/** Excel 97-2003 (.xls, BIFF8) reader for sheet names, shared strings and cell values. */
internal object LegacyExcelParser {
    private const val BOF = 0x0809
    private const val EOF = 0x000A
    private const val BOUNDSHEET = 0x0085
    private const val SST = 0x00FC
    private const val CONTINUE = 0x003C
    private const val LABELSST = 0x00FD
    private const val LABEL = 0x0204
    private const val NUMBER = 0x0203
    private const val RK = 0x027E
    private const val MULRK = 0x00BD
    private const val BOOLERR = 0x0205
    private const val FORMULA = 0x0006
    private const val STRING = 0x0207
    private const val FILEPASS = 0x002F
    private const val FORMAT = 0x041E
    private const val XF = 0x00E0
    private const val DATE1904 = 0x0022

    private class Record(val type: Int, val offset: Int, val data: ByteArray)

    private data class SheetInfo(val name: String, val offset: Int, val visible: Boolean)

    fun parse(compound: CompoundFile): DocumentPreviewData {
        val stream = compound.readStream("Workbook") ?: compound.readStream("Book")
            ?: error("Excel workbook stream is missing")
        val records = readRecords(stream)
        require(records.firstOrNull()?.type == BOF) { "Unsupported Excel file version" }
        val firstBofVersion = records.first().data.takeIf { it.size >= 2 }?.readShort(0)
        require(firstBofVersion == 0x0600) { "Only Excel 97-2003 workbooks can be previewed" }

        val sheetInfos = ArrayList<SheetInfo>()
        val formats = HashMap<Int, String>()
        val cellFormats = ArrayList<Int>()
        var sharedStrings: List<String> = emptyList()
        var date1904 = false
        var index = 1
        while (index < records.size && records[index].type != EOF) {
            val record = records[index]
            when (record.type) {
                FILEPASS -> throw ProtectedDocumentException()
                BOUNDSHEET -> if (record.data.size >= 8) {
                    val sheetType = record.data[5].toInt() and 0xFF
                    val hidden = (record.data[4].toInt() and 0x03) != 0
                    if (sheetType == 0) {
                        val (name, _) = readShortString(record.data, 6)
                        sheetInfos += SheetInfo(name, record.data.readInt(0), !hidden)
                    }
                }
                SST -> {
                    val chunks = arrayListOf(record.data)
                    var next = index + 1
                    while (next < records.size && records[next].type == CONTINUE) {
                        chunks += records[next].data
                        next++
                    }
                    sharedStrings = runCatching { readSharedStrings(chunks) }.getOrDefault(emptyList())
                    index = next - 1
                }
                FORMAT -> if (record.data.size >= 5) {
                    formats[record.data.readShort(0)] = readUnicodeString(record.data, 2).first
                }
                XF -> if (record.data.size >= 4) cellFormats += record.data.readShort(2)
                DATE1904 -> if (record.data.size >= 2) date1904 = record.data.readShort(0) == 1
            }
            index++
        }
        val dateStyles = cellFormats.mapIndexedNotNull { xf, format ->
            xf.takeIf { SpreadsheetValues.isDateFormat(format, formats[format]) }
        }.toSet()

        val byOffset = records.withIndex().associate { it.value.offset to it.index }
        val sheets = sheetInfos.filter { it.visible }.take(MAX_SHEETS).map { info ->
            val start = byOffset[info.offset]
            val rows = if (start == null) emptyList() else readSheet(records, start, sharedStrings, dateStyles, date1904)
            Sheet(info.name, rows)
        }
        require(sheets.isNotEmpty()) { "Excel workbook has no worksheets" }
        return DocumentPreviewData(type = PreviewDocumentType.XLS, sheets = sheets)
    }

    private fun readRecords(stream: ByteArray): List<Record> {
        val records = ArrayList<Record>()
        var position = 0
        while (position + 4 <= stream.size) {
            val type = stream.readShort(position)
            val length = stream.readShort(position + 2)
            val start = position + 4
            if (start + length > stream.size) break
            records += Record(type, position, stream.copyOfRange(start, start + length))
            position = start + length
        }
        return records
    }

    private fun readSheet(
        records: List<Record>,
        start: Int,
        sharedStrings: List<String>,
        dateStyles: Set<Int>,
        date1904: Boolean,
    ): List<SheetRow> {
        val cells = java.util.TreeMap<Int, java.util.TreeMap<Int, String>>()
        fun put(row: Int, column: Int, value: String) {
            if (column >= MAX_SHEET_COLUMNS || value.isEmpty()) return
            if (cells.size >= MAX_SHEET_ROWS && !cells.containsKey(row)) return
            cells.getOrPut(row) { java.util.TreeMap() }[column] = value
        }
        fun number(value: Double, xf: Int) =
            if (xf in dateStyles) SpreadsheetValues.formatSerialDate(value, date1904) else SpreadsheetValues.formatNumber(value)

        var index = start + 1
        var depth = 0
        while (index < records.size) {
            val record = records[index]
            val data = record.data
            when (record.type) {
                BOF -> depth++
                EOF -> if (depth == 0) break else depth--
            }
            if (depth == 0 && data.size >= 6) {
                val row = data.readShort(0)
                val column = data.readShort(2)
                val xf = data.readShort(4)
                when (record.type) {
                    LABELSST -> if (data.size >= 10) put(row, column, sharedStrings.getOrNull(data.readInt(6)).orEmpty())
                    LABEL -> if (data.size >= 9) put(row, column, readUnicodeString(data, 6).first)
                    NUMBER -> if (data.size >= 14) put(row, column, number(data.readDouble(6), xf))
                    RK -> if (data.size >= 10) put(row, column, number(decodeRk(data.readInt(6)), xf))
                    MULRK -> {
                        val count = (data.size - 6) / 6
                        for (item in 0 until count) {
                            val offset = 4 + item * 6
                            put(row, column + item, number(decodeRk(data.readInt(offset + 2)), data.readShort(offset)))
                        }
                    }
                    BOOLERR -> if (data.size >= 8) {
                        val value = data[6].toInt() and 0xFF
                        put(row, column, if (data[7].toInt() == 0) (if (value != 0) "TRUE" else "FALSE") else errorText(value))
                    }
                    FORMULA -> if (data.size >= 14) {
                        val isSpecial = data.readShort(12) == 0xFFFF
                        if (!isSpecial) {
                            put(row, column, number(data.readDouble(6), xf))
                        } else {
                            when (data[6].toInt() and 0xFF) {
                                0 -> {
                                    val next = records.getOrNull(index + 1)
                                    if (next?.type == STRING && next.data.size >= 3) {
                                        put(row, column, readUnicodeString(next.data, 0).first)
                                    }
                                }
                                1 -> put(row, column, if (data[8].toInt() != 0) "TRUE" else "FALSE")
                                2 -> put(row, column, errorText(data[8].toInt() and 0xFF))
                            }
                        }
                    }
                }
            }
            index++
        }
        return cells.entries.take(MAX_SHEET_ROWS).map { (row, columns) ->
            val values = ArrayList<String>()
            columns.forEach { (column, value) ->
                while (values.size <= column) values += ""
                values[column] = value
            }
            SheetRow(row + 1, values)
        }
    }

    private fun decodeRk(rk: Int): Double {
        val value = if (rk and 0x02 != 0) {
            (rk shr 2).toDouble()
        } else {
            java.lang.Double.longBitsToDouble((rk and -0x4).toLong() shl 32)
        }
        return if (rk and 0x01 != 0) value / 100.0 else value
    }

    private fun errorText(code: Int): String = when (code) {
        0x00 -> "#NULL!"
        0x07 -> "#DIV/0!"
        0x0F -> "#VALUE!"
        0x17 -> "#REF!"
        0x1D -> "#NAME?"
        0x24 -> "#NUM!"
        0x2A -> "#N/A"
        else -> "#ERR"
    }

    /** ShortXLUnicodeString: one-byte length, option flags, then the characters. */
    private fun readShortString(data: ByteArray, offset: Int): Pair<String, Int> {
        val length = data[offset].toInt() and 0xFF
        val wide = data[offset + 1].toInt() and 0x01 != 0
        return decodeChars(data, offset + 2, length, wide)
    }

    /** XLUnicodeString: two-byte length, option flags, then the characters. */
    private fun readUnicodeString(data: ByteArray, offset: Int): Pair<String, Int> {
        val length = data.readShort(offset)
        val wide = data[offset + 2].toInt() and 0x01 != 0
        return decodeChars(data, offset + 3, length, wide)
    }

    private fun decodeChars(data: ByteArray, offset: Int, length: Int, wide: Boolean): Pair<String, Int> {
        val byteCount = if (wide) length * 2 else length
        val available = (data.size - offset).coerceAtLeast(0)
        val count = minOf(byteCount, available)
        val text = if (wide) String(data, offset, count - count % 2, Charsets.UTF_16LE) else String(data, offset, count, Charsets.ISO_8859_1)
        return text to offset + count
    }

    /** The shared string table, which may run on into CONTINUE records and switch width at each one. */
    private fun readSharedStrings(chunks: List<ByteArray>): List<String> {
        val reader = ChunkReader(chunks)
        reader.skip(4)
        val unique = reader.int()
        val strings = ArrayList<String>(minOf(unique, 100_000).coerceAtLeast(0))
        repeat(unique.coerceAtMost(1_000_000)) {
            if (reader.exhausted()) return strings
            val length = reader.short()
            val flags = reader.byte()
            var wide = flags and 0x01 != 0
            val runs = if (flags and 0x08 != 0) reader.short() else 0
            val extended = if (flags and 0x04 != 0) reader.int() else 0
            val builder = StringBuilder(length)
            var remaining = length
            while (remaining > 0 && !reader.exhausted()) {
                if (reader.atChunkEnd()) {
                    reader.nextChunk()
                    wide = reader.byte() and 0x01 != 0
                    continue
                }
                val available = reader.remainingInChunk()
                val take = minOf(remaining, if (wide) available / 2 else available)
                if (take == 0) {
                    reader.nextChunk()
                    wide = reader.byte() and 0x01 != 0
                    continue
                }
                builder.append(reader.chars(take, wide))
                remaining -= take
            }
            reader.skip(runs * 4 + extended)
            strings += builder.toString()
        }
        return strings
    }

    private class ChunkReader(private val chunks: List<ByteArray>) {
        private var chunk = 0
        private var position = 0

        fun exhausted() = chunk >= chunks.size || (chunk == chunks.lastIndex && position >= chunks[chunk].size)

        fun atChunkEnd() = chunk < chunks.size && position >= chunks[chunk].size

        fun remainingInChunk() = if (chunk < chunks.size) chunks[chunk].size - position else 0

        fun nextChunk() {
            chunk++
            position = 0
        }

        fun byte(): Int {
            while (atChunkEnd() && chunk < chunks.lastIndex) nextChunk()
            if (exhausted()) return 0
            return chunks[chunk][position++].toInt() and 0xFF
        }

        fun short() = byte() or (byte() shl 8)

        fun int() = short() or (short() shl 16)

        fun skip(count: Int) {
            var left = count
            while (left > 0 && !exhausted()) {
                if (atChunkEnd()) {
                    nextChunk()
                    continue
                }
                val step = minOf(left, remainingInChunk())
                position += step
                left -= step
            }
        }

        fun chars(count: Int, wide: Boolean): String {
            val bytes = chunks[chunk]
            val text = if (wide) {
                String(bytes, position, count * 2, Charsets.UTF_16LE)
            } else {
                String(bytes, position, count, Charsets.ISO_8859_1)
            }
            position += if (wide) count * 2 else count
            return text
        }
    }
}
