package com.explorer.fileexplorer.feature.editor

import java.util.zip.ZipFile
import org.w3c.dom.Document
import org.w3c.dom.Element
import org.w3c.dom.Node

/** OpenDocument text, spreadsheet and presentation packages. */
internal object OdfParsers {
    private const val DEFAULT_PAGE_WIDTH_CM = 28f
    private const val DEFAULT_PAGE_HEIGHT_CM = 15.75f
    private const val POINTS_PER_CM = 72f / 2.54f

    private data class TextStyle(
        val bold: Boolean? = null,
        val italic: Boolean? = null,
        val underline: Boolean? = null,
        val sizePt: Float? = null,
        val parent: String? = null,
    )

    /** Text styles from content.xml and styles.xml, resolved through their parent chain. */
    private class StyleSheet(documents: List<Document>) {
        private val styles = HashMap<String, TextStyle>()
        private val listStyles = HashMap<String, Map<Int, Boolean>>()
        val masterPageLayouts = HashMap<String, String>()
        val pageSizes = HashMap<String, Pair<Float, Float>>()

        init {
            documents.forEach { document ->
                document.descendants("style").forEach { style ->
                    val name = style.attr("name") ?: return@forEach
                    val properties = style.child("text-properties")
                    styles[name] = TextStyle(
                        bold = properties?.attr("font-weight")?.let { it == "bold" || (it.toIntOrNull() ?: 0) >= 600 },
                        italic = properties?.attr("font-style")?.let { it == "italic" || it == "oblique" },
                        underline = properties?.attr("text-underline-style")?.let { it != "none" },
                        sizePt = properties?.attr("font-size")?.let(::lengthToPoints),
                        parent = style.attr("parent-style-name"),
                    )
                }
                document.descendants("list-style").forEach { listStyle ->
                    val name = listStyle.attr("name") ?: return@forEach
                    listStyles[name] = listStyle.childElements().associate { level ->
                        (level.attr("level")?.toIntOrNull() ?: 1) to (level.localNameOrTag() == "list-level-style-number")
                    }
                }
                document.descendants("master-page").forEach { master ->
                    val name = master.attr("name") ?: return@forEach
                    master.attr("page-layout-name")?.let { masterPageLayouts[name] = it }
                }
                document.descendants("page-layout").forEach { layout ->
                    val name = layout.attr("name") ?: return@forEach
                    val properties = layout.child("page-layout-properties") ?: return@forEach
                    val width = properties.attr("page-width")?.let(::lengthToCm) ?: return@forEach
                    val height = properties.attr("page-height")?.let(::lengthToCm) ?: return@forEach
                    pageSizes[name] = width to height
                }
            }
        }

        fun resolve(name: String?): TextStyle {
            var bold: Boolean? = null
            var italic: Boolean? = null
            var underline: Boolean? = null
            var size: Float? = null
            var current = name
            repeat(12) {
                val style = styles[current ?: return@repeat] ?: return@repeat
                if (bold == null) bold = style.bold
                if (italic == null) italic = style.italic
                if (underline == null) underline = style.underline
                if (size == null) size = style.sizePt
                current = style.parent
            }
            return TextStyle(bold, italic, underline, size)
        }

        fun isNumbered(listStyle: String?, level: Int): Boolean = listStyles[listStyle]?.get(level + 1) == true
    }

    private fun readPackage(zip: ZipFile): Pair<Document, StyleSheet> {
        val content = zip.readXml("content.xml") ?: error("OpenDocument content.xml is missing")
        val styles = zip.readXml("styles.xml")
        return content to StyleSheet(listOfNotNull(styles, content))
    }

    // ---------------------------------------------------------------- ODT

    fun parseOdt(zip: ZipFile): DocumentPreviewData {
        val (content, styles) = readPackage(zip)
        val text = content.descendants("text").firstOrNull { it.parentNode?.localNameOrTag() == "body" }
            ?: error("OpenDocument text body is missing")
        val blocks = ArrayList<DocBlock>()
        walkText(text, blocks, styles, listDepth = -1, listStyle = null, counters = IntArray(10))
        return DocumentPreviewData(type = PreviewDocumentType.ODT, blocks = blocks)
    }

    private fun walkText(
        container: Element,
        blocks: MutableList<DocBlock>,
        styles: StyleSheet,
        listDepth: Int,
        listStyle: String?,
        counters: IntArray,
    ) {
        for (child in container.childElements()) {
            if (blocks.size >= MAX_PREVIEW_BLOCKS) return
            when (child.localNameOrTag()) {
                "h" -> {
                    val spans = odfSpans(child, styles, styles.resolve(child.attr("style-name")))
                    if (spans.any { it.text.isNotBlank() }) {
                        blocks += DocBlock.Heading((child.attr("outline-level")?.toIntOrNull() ?: 1).coerceIn(1, 9), spans)
                    }
                    odfImages(child, blocks)
                }
                "p" -> {
                    val spans = odfSpans(child, styles, styles.resolve(child.attr("style-name")))
                    if (spans.any { it.text.isNotBlank() }) blocks += DocBlock.Paragraph(spans)
                    odfImages(child, blocks)
                }
                "list" -> walkList(child, blocks, styles, (listDepth + 1).coerceAtMost(8), listStyle, if (listDepth < 0) IntArray(10) else counters)
                "table" -> odfTable(child)?.let(blocks::add)
                "section", "index-body", "table-of-content", "alphabetical-index", "illustration-index",
                "bibliography", "user-index", "object-index", "table-index",
                -> walkText(child, blocks, styles, listDepth, listStyle, counters)
            }
        }
    }

    private fun walkList(
        list: Element,
        blocks: MutableList<DocBlock>,
        styles: StyleSheet,
        depth: Int,
        inheritedStyle: String?,
        counters: IntArray,
    ) {
        val style = list.attr("style-name") ?: inheritedStyle
        counters[depth] = 0
        for (item in list.childElements()) {
            if (blocks.size >= MAX_PREVIEW_BLOCKS) return
            if (item.localNameOrTag() != "list-item" && item.localNameOrTag() != "list-header") continue
            counters[depth]++
            for (part in item.childElements()) {
                when (part.localNameOrTag()) {
                    "p", "h" -> {
                        val spans = odfSpans(part, styles, styles.resolve(part.attr("style-name")))
                        if (spans.any { it.text.isNotBlank() }) {
                            val marker = if (styles.isNumbered(style, depth)) "${counters[depth]}." else bullet(depth)
                            blocks += DocBlock.Paragraph(spans, listLevel = depth, listMarker = marker)
                        }
                        odfImages(part, blocks)
                    }
                    "list" -> walkList(part, blocks, styles, (depth + 1).coerceAtMost(8), style, counters)
                }
            }
        }
    }

    private fun odfSpans(paragraph: Element, styles: StyleSheet, base: TextStyle): List<TextSpan> {
        val spans = ArrayList<TextSpan>()
        fun visit(node: Node, style: TextStyle) {
            when {
                node.nodeType == Node.TEXT_NODE || node.nodeType == Node.CDATA_SECTION_NODE -> {
                    val text = node.nodeValue.orEmpty().cleanPreviewText()
                    if (text.isNotEmpty()) {
                        spans.appendMerged(
                            TextSpan(
                                text = text,
                                bold = style.bold == true,
                                italic = style.italic == true,
                                underline = style.underline == true,
                                sizePt = style.sizePt,
                            ),
                        )
                    }
                }
                node is Element -> when (node.localNameOrTag()) {
                    "s" -> spans.appendMerged(
                        TextSpan(" ".repeat((node.attr("c")?.toIntOrNull() ?: 1).coerceIn(1, 64)), style.bold == true, style.italic == true, style.underline == true, style.sizePt),
                    )
                    "tab" -> spans.appendMerged(TextSpan("\t", style.bold == true, style.italic == true, style.underline == true, style.sizePt))
                    "line-break" -> spans.appendMerged(TextSpan("\n", style.bold == true, style.italic == true, style.underline == true, style.sizePt))
                    "note", "annotation", "frame", "bookmark-ref", "soft-page-break", "change", "tracked-changes" -> Unit
                    else -> {
                        val nested = node.attr("style-name")
                            ?.takeIf { node.localNameOrTag() == "span" }
                            ?.let { name -> merge(styles.resolve(name), style) }
                            ?: style
                        val children = node.childNodes
                        for (index in 0 until children.length) visit(children.item(index), nested)
                    }
                }
            }
        }
        val children = paragraph.childNodes
        for (index in 0 until children.length) visit(children.item(index), base)
        return spans
    }

    private fun merge(top: TextStyle, base: TextStyle) = TextStyle(
        bold = top.bold ?: base.bold,
        italic = top.italic ?: base.italic,
        underline = top.underline ?: base.underline,
        sizePt = top.sizePt ?: base.sizePt,
    )

    private fun odfImages(paragraph: Element, blocks: MutableList<DocBlock>) {
        paragraph.descendants("image").forEach { image ->
            val href = image.attr("href") ?: return@forEach
            if (href.contains("://")) return@forEach
            runCatching { resolvePackagePath("", href) }.getOrNull()?.let { blocks += DocBlock.Image(it) }
        }
    }

    private fun odfTable(table: Element): DocBlock.Table? {
        val rows = odfRows(table)
            .take(MAX_TABLE_ROWS)
            .map { row -> odfCells(row).map { it.second } }
            .filter { row -> row.any(String::isNotEmpty) }
        return rows.takeIf { it.isNotEmpty() }?.let { DocBlock.Table(it) }
    }

    /** Rows of a table, including those inside header and row groups, with their repeat count. */
    private fun odfRows(table: Element): List<Element> {
        val rows = ArrayList<Element>()
        fun visit(container: Element) {
            for (child in container.childElements()) {
                when (child.localNameOrTag()) {
                    "table-row" -> rows += child
                    "table-header-rows", "table-rows", "table-row-group" -> visit(child)
                }
            }
        }
        visit(table)
        return rows
    }

    /** Non-empty cells of a row as (column, text), expanding repeated cells up to the column limit. */
    private fun odfCells(row: Element): List<Pair<Int, String>> {
        val cells = ArrayList<Pair<Int, String>>()
        var column = 0
        for (cell in row.childElements()) {
            val name = cell.localNameOrTag()
            if (name != "table-cell" && name != "covered-table-cell") continue
            val repeat = (cell.attr("number-columns-repeated")?.toIntOrNull() ?: 1).coerceAtLeast(1)
            val text = cell.children("p").joinToString("\n") { collectText(it) }.cleanPreviewText().trim()
            if (text.isEmpty()) {
                column += repeat
            } else {
                repeat(repeat.coerceAtMost(MAX_SHEET_COLUMNS)) {
                    if (column < MAX_SHEET_COLUMNS) cells += column to text
                    column++
                }
            }
            if (column >= MAX_SHEET_COLUMNS) break
        }
        return cells
    }

    // ---------------------------------------------------------------- ODS

    fun parseOds(zip: ZipFile): DocumentPreviewData {
        val (content, _) = readPackage(zip)
        val spreadsheet = content.descendants("spreadsheet").firstOrNull()
            ?: error("OpenDocument spreadsheet body is missing")
        val sheets = spreadsheet.children("table").take(MAX_SHEETS).map { table ->
            val rows = ArrayList<SheetRow>()
            var number = 1
            for (row in odfRows(table)) {
                if (rows.size >= MAX_SHEET_ROWS) break
                val repeat = (row.attr("number-rows-repeated")?.toIntOrNull() ?: 1).coerceAtLeast(1)
                val cells = odfCells(row)
                if (cells.isEmpty()) {
                    number += repeat
                    continue
                }
                val values = ArrayList<String>()
                cells.forEach { (column, text) ->
                    while (values.size <= column) values += ""
                    values[column] = text
                }
                repeat(repeat.coerceAtMost(MAX_SHEET_ROWS - rows.size)) {
                    rows += SheetRow(number, values)
                    number++
                }
            }
            Sheet(table.attr("name").orEmpty(), rows)
        }
        require(sheets.isNotEmpty()) { "OpenDocument spreadsheet has no sheets" }
        return DocumentPreviewData(type = PreviewDocumentType.ODS, sheets = sheets)
    }

    // ---------------------------------------------------------------- ODP

    fun parseOdp(zip: ZipFile): DocumentPreviewData {
        val (content, styles) = readPackage(zip)
        val presentation = content.descendants("presentation").firstOrNull { it.parentNode?.localNameOrTag() == "body" }
            ?: error("OpenDocument presentation body is missing")
        val pages = presentation.children("page").take(MAX_SLIDES)
        require(pages.isNotEmpty()) { "OpenDocument presentation has no slides" }
        val firstLayout = pages.first().attr("master-page-name")?.let(styles.masterPageLayouts::get)
        val (pageWidth, pageHeight) = firstLayout?.let(styles.pageSizes::get) ?: (DEFAULT_PAGE_WIDTH_CM to DEFAULT_PAGE_HEIGHT_CM)
        val slides = pages.mapIndexed { index, page ->
            val elements = ArrayList<SlideElement>()
            odpShapes(page, styles, pageWidth, pageHeight, elements)
            Slide(index + 1, elements)
        }
        return DocumentPreviewData(
            type = PreviewDocumentType.ODP,
            slides = slides,
            slideAspectRatio = pageWidth / pageHeight,
            slideWidthPt = pageWidth * POINTS_PER_CM,
        )
    }

    private fun odpShapes(
        container: Element,
        styles: StyleSheet,
        pageWidth: Float,
        pageHeight: Float,
        elements: MutableList<SlideElement>,
    ) {
        for (shape in container.childElements()) {
            when (shape.localNameOrTag()) {
                "g" -> odpShapes(shape, styles, pageWidth, pageHeight, elements)
                "frame", "custom-shape", "rect", "ellipse", "polygon", "path", "caption" -> {
                    val x = shape.attr("x")?.let(::lengthToCm) ?: continue
                    val y = shape.attr("y")?.let(::lengthToCm) ?: continue
                    val width = shape.attr("width")?.let(::lengthToCm) ?: continue
                    val height = shape.attr("height")?.let(::lengthToCm) ?: continue
                    val presentationClass = shape.attr("class")
                    val isTitle = presentationClass == "title"
                    val frameStyle = styles.resolve(shape.attr("style-name"))
                    val fallbackSize = frameStyle.sizePt ?: if (isTitle) 40f else 20f
                    val textContainer = shape.child("text-box") ?: shape
                    val image = shape.child("image")?.attr("href")?.takeIf { !it.contains("://") }
                        ?.let { runCatching { resolvePackagePath("", it) }.getOrNull() }
                    val table = shape.child("table")?.let(::odfTable)?.rows.orEmpty()
                    val paragraphs = if (image == null && table.isEmpty()) {
                        odpParagraphs(textContainer, styles, fallbackSize, bulletByDefault = presentationClass == "outline")
                    } else {
                        emptyList()
                    }
                    if (image == null && table.isEmpty() && paragraphs.none { p -> p.spans.any { it.text.isNotBlank() } }) continue
                    elements += SlideElement(
                        x = x / pageWidth,
                        y = y / pageHeight,
                        width = width / pageWidth,
                        height = height / pageHeight,
                        paragraphs = paragraphs,
                        imageEntry = image,
                        table = table,
                        isTitle = isTitle,
                    )
                }
            }
        }
    }

    private fun odpParagraphs(container: Element, styles: StyleSheet, fallbackSize: Float, bulletByDefault: Boolean): List<SlideParagraph> {
        val paragraphs = ArrayList<SlideParagraph>()
        fun visit(element: Element, level: Int, inList: Boolean) {
            for (child in element.childElements()) {
                when (child.localNameOrTag()) {
                    "p", "h" -> {
                        val style = styles.resolve(child.attr("style-name"))
                        val spans = odfSpans(child, styles, style).map { span -> span.copy(sizePt = span.sizePt ?: fallbackSize) }
                        paragraphs += SlideParagraph(spans, level, bullet = (inList || bulletByDefault) && spans.any { it.text.isNotBlank() })
                    }
                    "list" -> visit(child, if (inList) level + 1 else level, inList = true)
                    "list-item", "list-header" -> visit(child, level, inList)
                }
            }
        }
        visit(container, 0, inList = false)
        return paragraphs.dropLastWhile { paragraph -> paragraph.spans.none { it.text.isNotBlank() } }
    }

    private val LENGTH = Regex("(-?[0-9]*\\.?[0-9]+)\\s*(cm|mm|in|inch|pt|pc|px)?")

    private fun lengthToCm(value: String): Float? {
        val match = LENGTH.matchEntire(value.trim()) ?: return null
        val number = match.groupValues[1].toFloatOrNull() ?: return null
        return when (match.groupValues[2]) {
            "mm" -> number / 10f
            "in", "inch" -> number * 2.54f
            "pt" -> number / POINTS_PER_CM
            "pc" -> number * 12f / POINTS_PER_CM
            "px" -> number * 0.75f / POINTS_PER_CM
            else -> number
        }
    }

    private fun lengthToPoints(value: String): Float? {
        if (value.trim().endsWith("%")) return null
        return lengthToCm(value)?.times(POINTS_PER_CM)
    }
}
