package com.explorer.fileexplorer.feature.editor

/**
 * PowerPoint 97-2003 (.ppt) reader. Slides come in presentation order from the slide list,
 * and each text box keeps the position its drawing anchor gives it.
 */
internal object LegacyPowerPointParser {
    private const val DOCUMENT = 0x03E8
    private const val DOCUMENT_ATOM = 0x03E9
    private const val SLIDE_LIST_WITH_TEXT = 0x0FF0
    private const val SLIDE_PERSIST_ATOM = 0x03F3
    private const val TEXT_HEADER_ATOM = 0x0F9F
    private const val TEXT_CHARS_ATOM = 0x0FA0
    private const val TEXT_BYTES_ATOM = 0x0FA8
    private const val OUTLINE_TEXT_REF_ATOM = 0x0F9E
    private const val PERSIST_DIRECTORY_ATOM = 0x1772
    private const val USER_EDIT_ATOM = 0x0FF5
    private const val CRYPT_SESSION = 0x2F14
    private const val SHAPE_CONTAINER = 0xF004
    private const val CLIENT_ANCHOR = 0xF010
    private const val CHILD_ANCHOR = 0xF00F
    private const val CLIENT_TEXTBOX = 0xF00D
    private const val MASTER_UNITS_PER_POINT = 8f
    private const val TITLE = 0
    private const val BODY = 1
    private const val CENTER_TITLE = 6
    private const val HALF_BODY = 7
    private const val QUARTER_BODY = 8

    private class Rec(val instance: Int, val type: Int, val start: Int, val dataStart: Int, val length: Int) {
        val end get() = dataStart + length
    }

    private class TextPart(val type: Int, val text: String)

    private class SlideGroup(val persistId: Int) {
        val texts = ArrayList<TextPart>()
    }

    fun parse(compound: CompoundFile): DocumentPreviewData {
        if (compound.hasStream("EncryptedSummary")) throw ProtectedDocumentException()
        val stream = compound.readStream("PowerPoint Document") ?: error("PowerPoint document stream is missing")
        val (persist, documentRef) = readPersistDirectory(compound, stream)
        val document = (documentRef?.let(persist::get)?.let { record(stream, it) }?.takeIf { it.type == DOCUMENT })
            ?: topLevel(stream).lastOrNull { it.type == DOCUMENT }
            ?: error("PowerPoint document container is missing")

        var slideWidth = 5760f
        var slideHeight = 4320f
        val groups = ArrayList<SlideGroup>()
        for (child in children(stream, document)) {
            when {
                child.type == DOCUMENT_ATOM && child.length >= 8 -> {
                    slideWidth = stream.readInt(child.dataStart).toFloat().takeIf { it > 0 } ?: slideWidth
                    slideHeight = stream.readInt(child.dataStart + 4).toFloat().takeIf { it > 0 } ?: slideHeight
                }
                child.type == SLIDE_LIST_WITH_TEXT && child.instance == 0 -> {
                    var textType = BODY
                    for (item in children(stream, child)) {
                        when (item.type) {
                            SLIDE_PERSIST_ATOM -> if (item.length >= 4) groups += SlideGroup(stream.readInt(item.dataStart))
                            TEXT_HEADER_ATOM -> if (item.length >= 4) textType = stream.readInt(item.dataStart)
                            TEXT_CHARS_ATOM, TEXT_BYTES_ATOM -> groups.lastOrNull()?.texts?.add(TextPart(textType, text(stream, item)))
                        }
                    }
                }
            }
        }
        require(groups.isNotEmpty()) { "PowerPoint file has no slides" }

        val slides = groups.take(MAX_SLIDES).mapIndexed { index, group ->
            val elements = ArrayList<SlideElement>()
            val used = HashSet<Int>()
            persist[group.persistId]?.let { offset -> record(stream, offset) }?.let { slide ->
                collectShapes(stream, slide, group, slideWidth, slideHeight, elements, used, depth = 0)
            }
            placeUnusedTexts(group, used, elements)
            Slide(index + 1, elements)
        }
        return DocumentPreviewData(
            type = PreviewDocumentType.PPT,
            slides = slides,
            slideAspectRatio = slideWidth / slideHeight,
            slideWidthPt = slideWidth / MASTER_UNITS_PER_POINT,
        )
    }

    /** Persist id to stream offset, newest edit first, plus the document container's persist id. */
    private fun readPersistDirectory(compound: CompoundFile, stream: ByteArray): Pair<Map<Int, Int>, Int?> {
        val persist = HashMap<Int, Int>()
        var documentRef: Int? = null
        val currentUser = compound.readStream("Current User")
        var edit = currentUser?.takeIf { it.size >= 20 }?.readInt(16) ?: -1
        val visited = HashSet<Int>()
        while (edit > 0 && edit + 8 <= stream.size && visited.add(edit)) {
            val atom = record(stream, edit) ?: break
            if (atom.type != USER_EDIT_ATOM || atom.length < 20) break
            if (documentRef == null) documentRef = stream.readInt(atom.dataStart + 16)
            readPersistEntries(stream, stream.readInt(atom.dataStart + 12), persist, overwrite = false)
            edit = stream.readInt(atom.dataStart + 8)
        }
        if (persist.isEmpty()) {
            topLevel(stream).filter { it.type == PERSIST_DIRECTORY_ATOM }.forEach { directory ->
                readPersistEntries(stream, directory.start, persist, overwrite = true)
            }
        }
        if (topLevel(stream).any { it.type == CRYPT_SESSION }) throw ProtectedDocumentException()
        return persist to documentRef
    }

    private fun readPersistEntries(stream: ByteArray, offset: Int, persist: MutableMap<Int, Int>, overwrite: Boolean) {
        val directory = record(stream, offset)?.takeIf { it.type == PERSIST_DIRECTORY_ATOM } ?: return
        var position = directory.dataStart
        while (position + 4 <= directory.end) {
            val header = stream.readInt(position)
            val firstId = header and 0xFFFFF
            val count = (header ushr 20) and 0xFFF
            position += 4
            for (index in 0 until count) {
                if (position + 4 > directory.end) return
                val id = firstId + index
                val target = stream.readInt(position)
                if (overwrite) persist[id] = target else persist.putIfAbsent(id, target)
                position += 4
            }
        }
    }

    private fun record(stream: ByteArray, offset: Int): Rec? {
        if (offset < 0 || offset + 8 > stream.size) return null
        val versionInstance = stream.readShort(offset)
        val length = stream.readInt(offset + 4)
        if (length < 0 || offset + 8 + length > stream.size) return null
        return Rec(
            instance = versionInstance ushr 4,
            type = stream.readShort(offset + 2),
            start = offset,
            dataStart = offset + 8,
            length = length,
        )
    }

    private fun isContainer(stream: ByteArray, record: Rec) = (stream.readShort(record.start) and 0x0F) == 0x0F

    private fun topLevel(stream: ByteArray): List<Rec> {
        val records = ArrayList<Rec>()
        var position = 0
        while (position + 8 <= stream.size) {
            val current = record(stream, position) ?: break
            records += current
            position = current.end
        }
        return records
    }

    private fun children(stream: ByteArray, parent: Rec): List<Rec> {
        if (!isContainer(stream, parent)) return emptyList()
        val records = ArrayList<Rec>()
        var position = parent.dataStart
        while (position + 8 <= parent.end) {
            val current = record(stream, position) ?: break
            if (current.end > parent.end) break
            records += current
            position = current.end
        }
        return records
    }

    private fun text(stream: ByteArray, record: Rec): String {
        val raw = if (record.type == TEXT_CHARS_ATOM) {
            String(stream, record.dataStart, record.length - record.length % 2, Charsets.UTF_16LE)
        } else {
            String(stream, record.dataStart, record.length, Charsets.ISO_8859_1)
        }
        return raw.cleanPreviewText()
    }

    private fun collectShapes(
        stream: ByteArray,
        container: Rec,
        group: SlideGroup,
        slideWidth: Float,
        slideHeight: Float,
        elements: MutableList<SlideElement>,
        used: MutableSet<Int>,
        depth: Int,
    ) {
        if (depth > 12) return
        for (child in children(stream, container)) {
            if (child.type == SHAPE_CONTAINER) {
                shape(stream, child, group, slideWidth, slideHeight, used)?.let(elements::add)
            } else if (isContainer(stream, child)) {
                collectShapes(stream, child, group, slideWidth, slideHeight, elements, used, depth + 1)
            }
        }
    }

    private fun shape(
        stream: ByteArray,
        container: Rec,
        group: SlideGroup,
        slideWidth: Float,
        slideHeight: Float,
        used: MutableSet<Int>,
    ): SlideElement? {
        // Left, top, right, bottom in master units.
        var anchor: FloatArray? = null
        var parts = ArrayList<TextPart>()
        for (child in children(stream, container)) {
            when (child.type) {
                CLIENT_ANCHOR -> anchor = when (child.length) {
                    8 -> floatArrayOf(
                        stream.readShort(child.dataStart + 2).toShort().toFloat(),
                        stream.readShort(child.dataStart).toShort().toFloat(),
                        stream.readShort(child.dataStart + 4).toShort().toFloat(),
                        stream.readShort(child.dataStart + 6).toShort().toFloat(),
                    )
                    16 -> floatArrayOf(
                        stream.readInt(child.dataStart + 4).toFloat(),
                        stream.readInt(child.dataStart).toFloat(),
                        stream.readInt(child.dataStart + 8).toFloat(),
                        stream.readInt(child.dataStart + 12).toFloat(),
                    )
                    else -> anchor
                }
                CHILD_ANCHOR -> if (anchor == null && child.length >= 16) {
                    anchor = floatArrayOf(
                        stream.readInt(child.dataStart).toFloat(),
                        stream.readInt(child.dataStart + 4).toFloat(),
                        stream.readInt(child.dataStart + 8).toFloat(),
                        stream.readInt(child.dataStart + 12).toFloat(),
                    )
                }
                CLIENT_TEXTBOX -> parts = textboxParts(stream, child, group, used)
            }
        }
        val box = anchor ?: return null
        if (parts.none { it.text.isNotBlank() }) return null
        val type = parts.first().type
        val isTitle = type == TITLE || type == CENTER_TITLE
        return SlideElement(
            x = box[0] / slideWidth,
            y = box[1] / slideHeight,
            width = (box[2] - box[0]) / slideWidth,
            height = (box[3] - box[1]) / slideHeight,
            paragraphs = paragraphs(parts, isTitle),
            isTitle = isTitle,
        )
    }

    private fun textboxParts(stream: ByteArray, textbox: Rec, group: SlideGroup, used: MutableSet<Int>): ArrayList<TextPart> {
        val parts = ArrayList<TextPart>()
        var textType = 4
        for (item in children(stream, textbox)) {
            when (item.type) {
                TEXT_HEADER_ATOM -> if (item.length >= 4) textType = stream.readInt(item.dataStart)
                TEXT_CHARS_ATOM, TEXT_BYTES_ATOM -> parts += TextPart(textType, text(stream, item))
                OUTLINE_TEXT_REF_ATOM -> if (item.length >= 4) {
                    val index = stream.readInt(item.dataStart)
                    group.texts.getOrNull(index)?.let {
                        used += index
                        parts += it
                    }
                }
            }
        }
        return parts
    }

    private fun paragraphs(parts: List<TextPart>, isTitle: Boolean): List<SlideParagraph> {
        val type = parts.firstOrNull()?.type ?: BODY
        val bullet = type == BODY || type == HALF_BODY || type == QUARTER_BODY
        val size = when {
            isTitle -> 40f
            bullet -> 24f
            else -> 18f
        }
        return parts.flatMap { part -> part.text.split('\r') }
            .map { line ->
                val text = line.replace(Char(0x0B), '\n')
                SlideParagraph(
                    spans = if (text.isEmpty()) emptyList() else listOf(TextSpan(text, sizePt = size)),
                    bullet = bullet && text.isNotBlank(),
                )
            }
            .dropLastWhile { it.spans.isEmpty() }
    }

    /** Text the slide list holds that no drawn shape points at goes in standard title and body areas. */
    private fun placeUnusedTexts(group: SlideGroup, used: Set<Int>, elements: MutableList<SlideElement>) {
        val unused = group.texts.withIndex().filter { it.index !in used && it.value.text.isNotBlank() }.map { it.value }
        if (unused.isEmpty()) return
        val (titles, bodies) = unused.partition { it.type == TITLE || it.type == CENTER_TITLE }
        if (titles.isNotEmpty() && elements.none { it.isTitle }) {
            elements += SlideElement(0.06f, 0.05f, 0.88f, 0.18f, paragraphs(titles, isTitle = true), isTitle = true)
        }
        if (bodies.isNotEmpty()) {
            elements += SlideElement(0.06f, 0.27f, 0.88f, 0.66f, paragraphs(bodies, isTitle = false))
        }
    }
}
