package com.explorer.fileexplorer.feature.editor

import java.io.Closeable
import java.io.File
import java.io.RandomAccessFile

/**
 * Read-only reader for OLE2 compound files, the container behind .doc, .xls and .ppt.
 * Only the root storage's streams are exposed; embedded objects live in sub-storages and are ignored.
 */
internal class CompoundFile(file: File) : Closeable {
    private val input = RandomAccessFile(file, "r")
    private val fileLength = input.length()
    private val sectorSize: Int
    private val miniSectorSize: Int
    private val miniStreamCutoff: Long
    private val fat: IntArray
    private val miniFat: IntArray
    private val entries: List<Entry>
    private val rootChildren: Map<String, Entry>
    private var miniStream: ByteArray? = null

    private class Entry(
        val name: String,
        val type: Int,
        val left: Int,
        val right: Int,
        val child: Int,
        val start: Int,
        val size: Long,
    )

    init {
        try {
            val header = ByteArray(512)
            input.seek(0)
            input.readFully(header)
            require(header.readLong(0) == SIGNATURE) { "Not an Office 97-2003 file" }
            val sectorShift = header.readShort(0x1E)
            require(sectorShift == 9 || sectorShift == 12) { "Unsupported compound file sector size" }
            sectorSize = 1 shl sectorShift
            miniSectorSize = 1 shl header.readShort(0x20).coerceIn(6, 12)
            miniStreamCutoff = header.readInt(0x38).toLong() and 0xFFFFFFFFL
            val fatSectorCount = header.readInt(0x2C)
            val firstDirectorySector = header.readInt(0x30)
            val firstMiniFatSector = header.readInt(0x3C)
            val firstDifatSector = header.readInt(0x44)
            val difatSectorCount = header.readInt(0x48)
            val maxSectors = (fileLength / sectorSize).toInt() + 1
            require(fatSectorCount in 0..maxSectors && difatSectorCount in 0..maxSectors) { "Damaged compound file header" }

            val fatSectors = ArrayList<Int>()
            for (index in 0 until minOf(109, fatSectorCount)) fatSectors += header.readInt(0x4C + index * 4)
            var difatSector = firstDifatSector
            var difatVisited = 0
            while (fatSectors.size < fatSectorCount && difatSector >= 0 && difatVisited < difatSectorCount + 1) {
                val sector = readSector(difatSector)
                val perSector = sectorSize / 4 - 1
                for (index in 0 until perSector) {
                    if (fatSectors.size >= fatSectorCount) break
                    fatSectors += sector.readInt(index * 4)
                }
                difatSector = sector.readInt(perSector * 4)
                difatVisited++
            }
            val entriesPerSector = sectorSize / 4
            fat = IntArray(fatSectors.size * entriesPerSector)
            fatSectors.forEachIndexed { sectorIndex, sectorNumber ->
                val sector = readSector(sectorNumber)
                for (index in 0 until entriesPerSector) fat[sectorIndex * entriesPerSector + index] = sector.readInt(index * 4)
            }

            val directory = readChain(firstDirectorySector, Long.MAX_VALUE, MAX_DIRECTORY_BYTES)
            entries = (0 until directory.size / 128).map { index ->
                val offset = index * 128
                val nameLength = directory.readShort(offset + 0x40).coerceIn(0, 64)
                val name = String(directory, offset, (nameLength - 2).coerceAtLeast(0), Charsets.UTF_16LE)
                Entry(
                    name = name,
                    type = directory[offset + 0x42].toInt() and 0xFF,
                    left = directory.readInt(offset + 0x44),
                    right = directory.readInt(offset + 0x48),
                    child = directory.readInt(offset + 0x4C),
                    start = directory.readInt(offset + 0x74),
                    size = directory.readInt(offset + 0x78).toLong() and 0xFFFFFFFFL,
                )
            }
            require(entries.isNotEmpty() && entries[0].type == ROOT_TYPE) { "Compound file has no root storage" }
            miniFat = if (firstMiniFatSector >= 0) {
                val bytes = readChain(firstMiniFatSector, Long.MAX_VALUE, MAX_STREAM_BYTES)
                IntArray(bytes.size / 4) { bytes.readInt(it * 4) }
            } else {
                IntArray(0)
            }
            rootChildren = collectChildren(entries[0].child)
        } catch (error: Throwable) {
            input.close()
            throw error
        }
    }

    fun hasStream(name: String): Boolean = rootChildren[name.lowercase()]?.type == STREAM_TYPE

    /** Reads a root-level stream, or returns null when it doesn't exist. */
    fun readStream(name: String, limit: Int = MAX_STREAM_BYTES): ByteArray? {
        val entry = rootChildren[name.lowercase()]?.takeIf { it.type == STREAM_TYPE } ?: return null
        require(entry.size <= limit) { "$name is too large to preview" }
        if (entry.size < miniStreamCutoff) {
            val mini = miniStream ?: readChain(entries[0].start, entries[0].size, MAX_STREAM_BYTES).also { miniStream = it }
            return readMiniChain(mini, entry.start, entry.size)
        }
        return readChain(entry.start, entry.size, limit)
    }

    private fun collectChildren(first: Int): Map<String, Entry> {
        val result = HashMap<String, Entry>()
        val pending = ArrayDeque<Int>()
        val visited = HashSet<Int>()
        if (first >= 0) pending += first
        while (pending.isNotEmpty()) {
            val index = pending.removeLast()
            if (index !in entries.indices || !visited.add(index)) continue
            val entry = entries[index]
            result.putIfAbsent(entry.name.lowercase(), entry)
            if (entry.left >= 0) pending += entry.left
            if (entry.right >= 0) pending += entry.right
        }
        return result
    }

    private fun readSector(sector: Int): ByteArray {
        val offset = (sector.toLong() + 1) * sectorSize
        require(sector >= 0 && offset + sectorSize <= fileLength + sectorSize) { "Compound file sector out of range" }
        val buffer = ByteArray(sectorSize)
        input.seek(offset)
        val available = (fileLength - offset).coerceIn(0, sectorSize.toLong()).toInt()
        input.readFully(buffer, 0, available)
        return buffer
    }

    private fun readChain(start: Int, size: Long, limit: Int): ByteArray {
        val output = java.io.ByteArrayOutputStream()
        var sector = start
        var steps = 0
        val maxSteps = fat.size + 1
        while (sector >= 0 && output.size() < size) {
            require(sector < fat.size || fat.isEmpty()) { "Compound file chain is damaged" }
            require(steps++ <= maxSteps) { "Compound file chain loops" }
            require(output.size() + sectorSize <= limit + sectorSize) { "Stream is too large to preview" }
            output.write(readSector(sector))
            sector = if (sector < fat.size) fat[sector] else END_OF_CHAIN
        }
        val bytes = output.toByteArray()
        return if (size != Long.MAX_VALUE && bytes.size > size) bytes.copyOf(size.toInt()) else bytes
    }

    private fun readMiniChain(mini: ByteArray, start: Int, size: Long): ByteArray {
        val output = ByteArray(size.toInt())
        var written = 0
        var sector = start
        var steps = 0
        while (sector >= 0 && written < size) {
            require(sector < miniFat.size && steps++ <= miniFat.size) { "Compound file mini chain is damaged" }
            val offset = sector * miniSectorSize
            require(offset < mini.size) { "Compound file mini sector out of range" }
            val count = minOf(miniSectorSize, output.size - written, mini.size - offset)
            System.arraycopy(mini, offset, output, written, count)
            written += count
            sector = miniFat[sector]
        }
        return output
    }

    override fun close() = input.close()

    companion object {
        private const val SIGNATURE = -0x1ee54e5e1fee3030L
        private const val STREAM_TYPE = 2
        private const val ROOT_TYPE = 5
        private const val END_OF_CHAIN = -2
        private const val MAX_DIRECTORY_BYTES = 4 * 1024 * 1024
        const val MAX_STREAM_BYTES = 64 * 1024 * 1024

        fun isCompoundFile(file: File): Boolean = runCatching {
            RandomAccessFile(file, "r").use { input ->
                if (input.length() < 512) return@use false
                val header = ByteArray(8)
                input.readFully(header)
                header.readLong(0) == SIGNATURE
            }
        }.getOrDefault(false)
    }
}

internal fun ByteArray.readShort(offset: Int): Int =
    (this[offset].toInt() and 0xFF) or ((this[offset + 1].toInt() and 0xFF) shl 8)

internal fun ByteArray.readInt(offset: Int): Int =
    (this[offset].toInt() and 0xFF) or
        ((this[offset + 1].toInt() and 0xFF) shl 8) or
        ((this[offset + 2].toInt() and 0xFF) shl 16) or
        ((this[offset + 3].toInt() and 0xFF) shl 24)

internal fun ByteArray.readLong(offset: Int): Long =
    (readInt(offset).toLong() and 0xFFFFFFFFL) or (readInt(offset + 4).toLong() shl 32)

internal fun ByteArray.readDouble(offset: Int): Double = java.lang.Double.longBitsToDouble(readLong(offset))
