package com.explorer.fileexplorer.feature.editor

import java.util.zip.ZipFile
import org.w3c.dom.Element

internal const val MAX_PREVIEW_BLOCKS = 5_000
internal const val MAX_SHEET_ROWS = 1_000
internal const val MAX_SHEET_COLUMNS = 50
internal const val MAX_SHEETS = 64
internal const val MAX_SLIDES = 500
internal const val MAX_TABLE_ROWS = 500

/** Word, Excel and PowerPoint 2007+ packages. */
internal object OoxmlParsers {
    private const val EMU_PER_POINT = 12_700f
    private const val DEFAULT_SLIDE_WIDTH_EMU = 12_192_000f
    private const val DEFAULT_SLIDE_HEIGHT_EMU = 6_858_000f

    // ---------------------------------------------------------------- DOCX

    fun parseDocx(zip: ZipFile): DocumentPreviewData {
        val documentPath = zip.officeDocumentPath("word/document.xml")
        val document = zip.readXml(documentPath) ?: error("DOCX document.xml is missing")
        val relationships = zip.readRelationships(documentPath)
        val partDirectory = documentPath.substringBeforeLast('/', "")
        val styles = readDocxStyles(zip, relationships, partDirectory)
        val numbering = DocxNumbering(zip, relationships, partDirectory)
        val body = document.documentElement.child("body") ?: error("DOCX body is missing")
        val blocks = ArrayList<DocBlock>()
        walkDocxContainer(body, blocks, DocxContext(relationships, styles, numbering))
        return DocumentPreviewData(type = PreviewDocumentType.DOCX, blocks = blocks)
    }

    private class DocxContext(
        val relationships: Map<String, PackageRelationship>,
        val styles: Map<String, DocxStyle>,
        val numbering: DocxNumbering,
    )

    private data class DocxStyle(
        val name: String,
        val basedOn: String?,
        val outlineLevel: Int?,
        val numId: String?,
        val numLevel: Int?,
    )

    private fun walkDocxContainer(container: Element, blocks: MutableList<DocBlock>, context: DocxContext) {
        for (child in container.childElements()) {
            if (blocks.size >= MAX_PREVIEW_BLOCKS) return
            when (child.localNameOrTag()) {
                "p" -> docxParagraph(child, blocks, context)
                "tbl" -> docxTable(child)?.let(blocks::add)
                "sdt" -> child.child("sdtContent")?.let { walkDocxContainer(it, blocks, context) }
                "customXml", "ins", "smartTag" -> walkDocxContainer(child, blocks, context)
            }
        }
    }

    private fun docxParagraph(paragraph: Element, blocks: MutableList<DocBlock>, context: DocxContext) {
        val properties = paragraph.child("pPr")
        val styleId = properties?.child("pStyle")?.attr("val")
        val spans = docxRuns(paragraph)
        val images = paragraph.descendants("blip").mapNotNull { it.relationshipAttr("embed") } +
            paragraph.descendants("imagedata").mapNotNull { it.relationshipAttr("id") }
        val text = spans.joinToString("") { it.text }
        if (text.isNotBlank()) {
            val headingLevel = properties?.child("outlineLvl")?.attr("val")?.toIntOrNull()?.let { it + 1 }
                ?: docxHeadingLevel(styleId, context.styles)
            val numberProperties = properties?.child("numPr")
            val numId = numberProperties?.child("numId")?.attr("val") ?: docxStyleNumbering(styleId, context.styles)?.first
            val level = numberProperties?.child("ilvl")?.attr("val")?.toIntOrNull()
                ?: docxStyleNumbering(styleId, context.styles)?.second
                ?: 0
            when {
                headingLevel != null && headingLevel in 1..9 -> blocks += DocBlock.Heading(headingLevel, spans)
                numId != null && numId != "0" -> blocks += DocBlock.Paragraph(
                    spans = spans,
                    listLevel = level.coerceIn(0, 8),
                    listMarker = context.numbering.nextMarker(numId, level.coerceIn(0, 8)),
                )
                else -> blocks += DocBlock.Paragraph(spans)
            }
        }
        images.distinct().forEach { id ->
            context.relationships[id]?.target?.let { blocks += DocBlock.Image(it) }
        }
    }

    private fun docxRuns(paragraph: Element): List<TextSpan> {
        val spans = ArrayList<TextSpan>()
        for (run in paragraph.descendants("r")) {
            if (run.hasAncestor("del", paragraph) ||
                run.hasAncestor("txbxContent", paragraph) ||
                run.hasAncestor("Fallback", paragraph)
            ) {
                continue
            }
            val properties = run.child("rPr")
            val bold = properties?.child("b").isOn()
            val italic = properties?.child("i").isOn()
            val underline = properties?.child("u")?.let { it.attr("val") != "none" } ?: false
            val text = StringBuilder()
            for (part in run.childElements()) {
                when (part.localNameOrTag()) {
                    "t" -> text.append(part.textContent)
                    "tab", "ptab" -> text.append('\t')
                    "br", "cr" -> text.append('\n')
                    "noBreakHyphen" -> text.append('-')
                }
            }
            if (text.isEmpty()) continue
            spans.appendMerged(TextSpan(text.toString().cleanPreviewText(), bold, italic, underline))
        }
        return spans
    }

    private fun Element?.isOn(): Boolean {
        if (this == null) return false
        val value = attr("val") ?: return true
        return value == "1" || value.equals("true", ignoreCase = true) || value.equals("on", ignoreCase = true)
    }

    private fun docxTable(table: Element): DocBlock.Table? {
        val rows = table.descendants("tr")
            .asSequence()
            .filter { it.nearestAncestor("tbl") === table }
            .take(MAX_TABLE_ROWS)
            .map { row ->
                row.descendants("tc")
                    .filter { it.nearestAncestor("tr") === row }
                    .take(MAX_SHEET_COLUMNS)
                    .map { cell ->
                        cell.descendants("p")
                            .map { paragraph -> docxRuns(paragraph).joinToString("") { it.text } }
                            .filter(String::isNotBlank)
                            .joinToString("\n")
                    }
            }
            .filter { row -> row.isNotEmpty() }
            .toList()
        return rows.takeIf { it.isNotEmpty() }?.let { DocBlock.Table(it) }
    }

    private fun readDocxStyles(
        zip: ZipFile,
        relationships: Map<String, PackageRelationship>,
        partDirectory: String,
    ): Map<String, DocxStyle> {
        val path = relationships.values.firstOrNull { it.type.endsWith("/styles") }?.target
            ?: listOf(partDirectory, "styles.xml").filter(String::isNotEmpty).joinToString("/")
        val document = zip.readXml(path) ?: return emptyMap()
        return document.descendants("style")
            .filter { it.attr("type") == "paragraph" }
            .associate { style ->
                val properties = style.child("pPr")
                style.attr("styleId").orEmpty() to DocxStyle(
                    name = style.child("name")?.attr("val").orEmpty().lowercase(),
                    basedOn = style.child("basedOn")?.attr("val"),
                    outlineLevel = properties?.child("outlineLvl")?.attr("val")?.toIntOrNull(),
                    numId = properties?.childPath("numPr", "numId")?.attr("val"),
                    numLevel = properties?.childPath("numPr", "ilvl")?.attr("val")?.toIntOrNull(),
                )
            }
    }

    private fun docxHeadingLevel(styleId: String?, styles: Map<String, DocxStyle>): Int? {
        var current = styleId
        repeat(10) {
            val id = current ?: return null
            val style = styles[id]
            val name = style?.name ?: id.lowercase()
            HEADING_NAME.matchEntire(name)?.let { return it.groupValues[1].toInt() }
            if (name == "title") return 1
            style?.outlineLevel?.let { return it + 1 }
            current = style?.basedOn
        }
        return null
    }

    private fun docxStyleNumbering(styleId: String?, styles: Map<String, DocxStyle>): Pair<String, Int>? {
        var current = styleId
        repeat(10) {
            val style = styles[current ?: return null] ?: return null
            style.numId?.let { return it to (style.numLevel ?: 0) }
            current = style.basedOn
        }
        return null
    }

    private class DocxNumbering(zip: ZipFile, relationships: Map<String, PackageRelationship>, partDirectory: String) {
        private data class Level(val format: String, val text: String, val start: Int)

        private val levels: Map<String, Map<Int, Level>>
        private val counters = HashMap<String, IntArray>()

        init {
            val path = relationships.values.firstOrNull { it.type.endsWith("/numbering") }?.target
                ?: listOf(partDirectory, "numbering.xml").filter(String::isNotEmpty).joinToString("/")
            val document = zip.readXml(path)
            levels = if (document == null) {
                emptyMap()
            } else {
                val abstracts = document.descendants("abstractNum").associate { abstract ->
                    abstract.attr("abstractNumId").orEmpty() to abstract.children("lvl").associate { level ->
                        (level.attr("ilvl")?.toIntOrNull() ?: 0) to Level(
                            format = level.child("numFmt")?.attr("val") ?: "decimal",
                            text = level.child("lvlText")?.attr("val") ?: "%1.",
                            start = level.child("start")?.attr("val")?.toIntOrNull() ?: 1,
                        )
                    }
                }
                document.descendants("num").associate { num ->
                    num.attr("numId").orEmpty() to (abstracts[num.child("abstractNumId")?.attr("val")] ?: emptyMap())
                }
            }
        }

        fun nextMarker(numId: String, level: Int): String {
            val definitions = levels[numId].orEmpty()
            val definition = definitions[level] ?: return bullet(level)
            if (definition.format == "bullet") return bullet(level)
            if (definition.format == "none") return ""
            val counter = counters.getOrPut(numId) { IntArray(9) { -1 } }
            counter[level] = if (counter[level] < 0) definitions[level]?.start ?: 1 else counter[level] + 1
            for (deeper in level + 1 until counter.size) counter[deeper] = -1
            var marker = definition.text
            for (index in 0..level) {
                val value = counter[index].takeIf { it >= 0 } ?: definitions[index]?.start ?: 1
                marker = marker.replace("%${index + 1}", formatNumber(value, definitions[index]?.format ?: "decimal"))
            }
            return marker
        }

        private fun formatNumber(value: Int, format: String): String = when (format) {
            "lowerLetter" -> letters(value).lowercase()
            "upperLetter" -> letters(value)
            "lowerRoman" -> roman(value).lowercase()
            "upperRoman" -> roman(value)
            else -> value.toString()
        }
    }

    // ---------------------------------------------------------------- XLSX

    fun parseXlsx(zip: ZipFile): DocumentPreviewData {
        val workbookPath = zip.officeDocumentPath("xl/workbook.xml")
        val workbook = zip.readXml(workbookPath)
        val relationships = zip.readRelationships(workbookPath)
        val sharedStringsPath = relationships.values.firstOrNull { it.type.endsWith("/sharedStrings") }?.target
            ?: "xl/sharedStrings.xml"
        val sharedStrings = zip.readXml(sharedStringsPath)?.descendants("si")?.map { item ->
            item.descendants("t")
                .filter { !it.hasAncestor("rPh", item) }
                .joinToString("") { it.textContent }
                .cleanPreviewText()
        }.orEmpty()
        val stylesPath = relationships.values.firstOrNull { it.type.endsWith("/styles") }?.target ?: "xl/styles.xml"
        val dateStyles = readXlsxDateStyles(zip, stylesPath)
        val date1904 = workbook?.descendants("workbookPr")?.firstOrNull()?.attr("date1904")
            ?.let { it == "1" || it.equals("true", ignoreCase = true) } == true
        val sheetParts: List<Pair<String, String>> = workbook?.descendants("sheet")
            ?.filter { it.attr("state") != "hidden" && it.attr("state") != "veryHidden" }
            ?.mapNotNull { sheet ->
                val target = sheet.relationshipAttr("id")?.let(relationships::get)?.target ?: return@mapNotNull null
                sheet.attr("name").orEmpty() to target
            }
            .orEmpty()
            .ifEmpty {
                zip.entries().asSequence()
                    .mapNotNull { entry -> SHEET_ENTRY.matchEntire(entry.name)?.let { entry.name to it.groupValues[1].toInt() } }
                    .sortedBy { it.second }
                    .map { (name, number) -> "Sheet$number" to name }
                    .toList()
            }
        require(sheetParts.isNotEmpty()) { "XLSX worksheet is missing" }
        val sheets = sheetParts.take(MAX_SHEETS).mapNotNull { (name, path) ->
            val document = zip.readXml(path) ?: return@mapNotNull null
            Sheet(name, xlsxRows(document.documentElement, sharedStrings, dateStyles, date1904))
        }
        require(sheets.isNotEmpty()) { "XLSX worksheet is unreadable" }
        return DocumentPreviewData(type = PreviewDocumentType.XLSX, sheets = sheets)
    }

    private fun xlsxRows(
        worksheet: Element,
        sharedStrings: List<String>,
        dateStyles: Set<Int>,
        date1904: Boolean,
    ): List<SheetRow> {
        val rows = ArrayList<SheetRow>()
        var previousNumber = 0
        for (row in worksheet.descendants("row")) {
            if (rows.size >= MAX_SHEET_ROWS) break
            val number = row.attr("r")?.toIntOrNull() ?: (previousNumber + 1)
            previousNumber = number
            val values = ArrayList<String>()
            for (cell in row.children("c")) {
                val column = cell.attr("r")?.let(SpreadsheetValues::columnIndex) ?: values.size
                if (column >= MAX_SHEET_COLUMNS) continue
                while (values.size <= column) values += ""
                values[column] = xlsxCellValue(cell, sharedStrings, dateStyles, date1904)
            }
            while (values.isNotEmpty() && values.last().isEmpty()) values.removeAt(values.lastIndex)
            if (values.any(String::isNotEmpty)) rows += SheetRow(number, values)
        }
        return rows
    }

    private fun xlsxCellValue(cell: Element, sharedStrings: List<String>, dateStyles: Set<Int>, date1904: Boolean): String {
        val raw = cell.child("v")?.textContent?.trim().orEmpty()
        return when (cell.attr("t")) {
            "s" -> raw.toIntOrNull()?.let(sharedStrings::getOrNull).orEmpty()
            "inlineStr" -> cell.child("is")?.let(::collectText).orEmpty().cleanPreviewText()
            "b" -> if (raw == "1") "TRUE" else "FALSE"
            "str", "e", "d" -> raw
            else -> {
                val number = raw.toDoubleOrNull() ?: return raw
                val style = cell.attr("s")?.toIntOrNull() ?: 0
                if (style in dateStyles) SpreadsheetValues.formatSerialDate(number, date1904) else SpreadsheetValues.formatNumber(number)
            }
        }
    }

    private fun readXlsxDateStyles(zip: ZipFile, path: String): Set<Int> {
        val document = zip.readXml(path) ?: return emptySet()
        val customFormats = document.descendants("numFmt").associate {
            (it.attr("numFmtId")?.toIntOrNull() ?: -1) to it.attr("formatCode").orEmpty()
        }
        val cellFormats = document.descendants("cellXfs").firstOrNull()?.children("xf").orEmpty()
        return cellFormats.mapIndexedNotNull { index, format ->
            val id = format.attr("numFmtId")?.toIntOrNull() ?: 0
            index.takeIf { SpreadsheetValues.isDateFormat(id, customFormats[id]) }
        }.toSet()
    }

    // ---------------------------------------------------------------- PPTX

    fun parsePptx(zip: ZipFile): DocumentPreviewData {
        val presentationPath = zip.officeDocumentPath("ppt/presentation.xml")
        val presentation = zip.readXml(presentationPath) ?: error("PPTX presentation.xml is missing")
        val relationships = zip.readRelationships(presentationPath)
        val size = presentation.descendants("sldSz").firstOrNull()
        val width = size?.attr("cx")?.toFloatOrNull()?.takeIf { it > 0 } ?: DEFAULT_SLIDE_WIDTH_EMU
        val height = size?.attr("cy")?.toFloatOrNull()?.takeIf { it > 0 } ?: DEFAULT_SLIDE_HEIGHT_EMU
        val slidePaths = presentation.descendants("sldId")
            .mapNotNull { it.relationshipAttr("id")?.let(relationships::get)?.target }
            .ifEmpty {
                zip.entries().asSequence()
                    .mapNotNull { entry -> SLIDE_ENTRY.matchEntire(entry.name)?.let { entry.name to it.groupValues[1].toInt() } }
                    .sortedBy { it.second }
                    .map { it.first }
                    .toList()
            }
        val reader = PptxSlideReader(zip, width, height)
        val slides = slidePaths.take(MAX_SLIDES).mapIndexedNotNull { index, path ->
            reader.read(path, index + 1)
        }
        require(slides.isNotEmpty()) { "PPTX contains no slides" }
        return DocumentPreviewData(
            type = PreviewDocumentType.PPTX,
            slides = slides,
            slideAspectRatio = width / height,
            slideWidthPt = width / EMU_PER_POINT,
        )
    }

    private data class EmuBox(val x: Float, val y: Float, val width: Float, val height: Float)

    private data class Placeholder(val type: String, val index: String?, val box: EmuBox?, val listStyle: Element?)

    private class Layout(
        val placeholders: List<Placeholder>,
        val master: Master?,
    )

    private class Master(
        val placeholders: List<Placeholder>,
        val titleStyle: Element?,
        val bodyStyle: Element?,
        val otherStyle: Element?,
    )

    /** Maps a group's child coordinates onto the slide: slide = scale * child + offset. */
    private data class Transform(val scaleX: Float = 1f, val scaleY: Float = 1f, val offsetX: Float = 0f, val offsetY: Float = 0f) {
        fun apply(box: EmuBox) = EmuBox(
            x = box.x * scaleX + offsetX,
            y = box.y * scaleY + offsetY,
            width = box.width * scaleX,
            height = box.height * scaleY,
        )
    }

    private class PptxSlideReader(
        private val zip: ZipFile,
        private val slideWidth: Float,
        private val slideHeight: Float,
    ) {
        private val layouts = HashMap<String, Layout?>()
        private val masters = HashMap<String, Master?>()

        fun read(path: String, number: Int): Slide? {
            val document = zip.readXml(path) ?: return null
            val relationships = zip.readRelationships(path)
            val layout = relationships.values.firstOrNull { it.type.endsWith("/slideLayout") }?.target?.let(::layout)
            val tree = document.documentElement.firstDescendant("spTree") ?: return Slide(number, emptyList())
            val elements = ArrayList<SlideElement>()
            walk(tree, Transform(), relationships, layout, elements)
            return Slide(number, elements)
        }

        private fun layout(path: String): Layout? = layouts.getOrPut(path) {
            val document = zip.readXml(path) ?: return@getOrPut null
            val masterPath = zip.readRelationships(path).values.firstOrNull { it.type.endsWith("/slideMaster") }?.target
            Layout(placeholders(document.documentElement), masterPath?.let(::master))
        }

        private fun master(path: String): Master? = masters.getOrPut(path) {
            val document = zip.readXml(path) ?: return@getOrPut null
            val styles = document.documentElement.child("txStyles")
            Master(
                placeholders = placeholders(document.documentElement),
                titleStyle = styles?.child("titleStyle"),
                bodyStyle = styles?.child("bodyStyle"),
                otherStyle = styles?.child("otherStyle"),
            )
        }

        private fun placeholders(root: Element): List<Placeholder> = root.descendants("sp").mapNotNull { shape ->
            val placeholder = shape.childPath("nvSpPr", "nvPr", "ph") ?: return@mapNotNull null
            Placeholder(
                type = placeholder.attr("type") ?: "body",
                index = placeholder.attr("idx"),
                box = shape.childPath("spPr", "xfrm")?.let(::box),
                listStyle = shape.childPath("txBody", "lstStyle"),
            )
        }

        private fun walk(
            container: Element,
            transform: Transform,
            relationships: Map<String, PackageRelationship>,
            layout: Layout?,
            elements: MutableList<SlideElement>,
        ) {
            for (child in container.childElements()) {
                when (child.localNameOrTag()) {
                    "sp" -> shape(child, transform, layout)?.let(elements::add)
                    "pic" -> picture(child, transform, relationships, layout)?.let(elements::add)
                    "graphicFrame" -> graphicFrame(child, transform)?.let(elements::add)
                    "grpSp" -> walk(child, groupTransform(child, transform), relationships, layout, elements)
                    "AlternateContent" -> {
                        val branch = child.child("Fallback") ?: child.child("Choice")
                        branch?.let { walk(it, transform, relationships, layout, elements) }
                    }
                }
            }
        }

        private fun groupTransform(group: Element, parent: Transform): Transform {
            val transform = group.childPath("grpSpPr", "xfrm") ?: return parent
            val offset = transform.child("off")
            val extent = transform.child("ext")
            val childOffset = transform.child("chOff")
            val childExtent = transform.child("chExt")
            val offX = offset?.attr("x")?.toFloatOrNull() ?: 0f
            val offY = offset?.attr("y")?.toFloatOrNull() ?: 0f
            val extX = extent?.attr("cx")?.toFloatOrNull() ?: 0f
            val extY = extent?.attr("cy")?.toFloatOrNull() ?: 0f
            val chOffX = childOffset?.attr("x")?.toFloatOrNull() ?: offX
            val chOffY = childOffset?.attr("y")?.toFloatOrNull() ?: offY
            val chExtX = childExtent?.attr("cx")?.toFloatOrNull()?.takeIf { it > 0 } ?: extX.takeIf { it > 0 } ?: 1f
            val chExtY = childExtent?.attr("cy")?.toFloatOrNull()?.takeIf { it > 0 } ?: extY.takeIf { it > 0 } ?: 1f
            val kx = if (extX > 0) extX / chExtX else 1f
            val ky = if (extY > 0) extY / chExtY else 1f
            val localOffsetX = offX - chOffX * kx
            val localOffsetY = offY - chOffY * ky
            return Transform(
                scaleX = parent.scaleX * kx,
                scaleY = parent.scaleY * ky,
                offsetX = parent.scaleX * localOffsetX + parent.offsetX,
                offsetY = parent.scaleY * localOffsetY + parent.offsetY,
            )
        }

        private fun box(transform: Element): EmuBox? {
            val offset = transform.child("off") ?: return null
            val extent = transform.child("ext") ?: return null
            return EmuBox(
                x = offset.attr("x")?.toFloatOrNull() ?: return null,
                y = offset.attr("y")?.toFloatOrNull() ?: return null,
                width = extent.attr("cx")?.toFloatOrNull() ?: return null,
                height = extent.attr("cy")?.toFloatOrNull() ?: return null,
            )
        }

        private fun normalizedType(type: String?): String = when (type) {
            "title", "ctrTitle" -> "title"
            null, "body", "obj", "subTitle" -> "body"
            else -> type
        }

        private fun layoutPlaceholder(type: String?, index: String?, layout: Layout?): Placeholder? {
            val candidates = layout?.placeholders.orEmpty()
            return candidates.firstOrNull { index != null && it.index == index }
                ?: candidates.firstOrNull { it.type == (type ?: "body") }
                ?: candidates.firstOrNull { normalizedType(it.type) == normalizedType(type) }
        }

        private fun masterPlaceholder(type: String?, layout: Layout?): Placeholder? =
            layout?.master?.placeholders?.firstOrNull { normalizedType(it.type) == normalizedType(type) }

        private fun shape(shape: Element, transform: Transform, layout: Layout?): SlideElement? {
            val body = shape.child("txBody") ?: return null
            val placeholder = shape.childPath("nvSpPr", "nvPr", "ph")
            val placeholderType = placeholder?.attr("type")
            val placeholderIndex = placeholder?.attr("idx")
            val layoutPlaceholder = placeholder?.let { layoutPlaceholder(placeholderType, placeholderIndex, layout) }
            val masterPlaceholder = placeholder?.let { masterPlaceholder(placeholderType ?: layoutPlaceholder?.type, layout) }
            val ownBox = shape.childPath("spPr", "xfrm")?.let(::box)?.let(transform::apply)
            val box = ownBox ?: layoutPlaceholder?.box ?: masterPlaceholder?.box ?: return null
            val isTitle = placeholder != null && normalizedType(placeholderType ?: layoutPlaceholder?.type) == "title"
            val category = when {
                placeholder == null -> layout?.master?.otherStyle
                isTitle -> layout?.master?.titleStyle
                else -> layout?.master?.bodyStyle
            }
            val sizeChain = listOfNotNull(body.child("lstStyle"), layoutPlaceholder?.listStyle, masterPlaceholder?.listStyle, category)
            val fontScale = body.childPath("bodyPr", "normAutofit")?.attr("fontScale")?.toFloatOrNull()?.div(100_000f) ?: 1f
            val bulletByDefault = placeholder != null && !isTitle &&
                normalizedType(placeholderType ?: layoutPlaceholder?.type) == "body" && placeholderType != "subTitle"
            val paragraphs = slideParagraphs(body, sizeChain, fontScale, bulletByDefault, if (isTitle) 44f else 18f)
            if (paragraphs.none { paragraph -> paragraph.spans.any { it.text.isNotBlank() } }) return null
            return element(box, paragraphs = paragraphs, isTitle = isTitle)
        }

        private fun slideParagraphs(
            body: Element,
            sizeChain: List<Element>,
            fontScale: Float,
            bulletByDefault: Boolean,
            fallbackSize: Float,
        ): List<SlideParagraph> {
            val paragraphs = body.children("p").map { paragraph ->
                val properties = paragraph.child("pPr")
                val level = properties?.attr("lvl")?.toIntOrNull()?.coerceIn(0, 8) ?: 0
                val inheritedSize = sizeChain.firstNotNullOfOrNull { style ->
                    style.child("lvl${level + 1}pPr")?.child("defRPr")?.attr("sz")?.toFloatOrNull()?.div(100f)
                } ?: fallbackSize
                val bullet = when {
                    properties?.child("buNone") != null -> false
                    properties?.child("buChar") != null || properties?.child("buAutoNum") != null -> true
                    else -> bulletByDefault
                }
                val spans = ArrayList<TextSpan>()
                for (part in paragraph.childElements()) {
                    when (part.localNameOrTag()) {
                        "r", "fld" -> {
                            val runProperties = part.child("rPr")
                            val text = part.child("t")?.textContent.orEmpty().cleanPreviewText()
                            if (text.isEmpty()) continue
                            val size = runProperties?.attr("sz")?.toFloatOrNull()?.div(100f) ?: inheritedSize
                            spans.appendMerged(
                                TextSpan(
                                    text = text,
                                    bold = runProperties?.attr("b").let { it == "1" || it == "true" },
                                    italic = runProperties?.attr("i").let { it == "1" || it == "true" },
                                    underline = runProperties?.attr("u").let { it != null && it != "none" },
                                    sizePt = size * fontScale,
                                ),
                            )
                        }
                        "br" -> spans.appendMerged(TextSpan("\n", sizePt = inheritedSize * fontScale))
                    }
                }
                SlideParagraph(spans = spans, level = level, bullet = bullet && spans.any { it.text.isNotBlank() })
            }
            return paragraphs.dropLastWhile { paragraph -> paragraph.spans.none { it.text.isNotBlank() } }
        }

        private fun picture(
            picture: Element,
            transform: Transform,
            relationships: Map<String, PackageRelationship>,
            layout: Layout?,
        ): SlideElement? {
            val embed = picture.firstDescendant("blip")?.relationshipAttr("embed") ?: return null
            val target = relationships[embed]?.target ?: return null
            val placeholder = picture.childPath("nvPicPr", "nvPr", "ph")
            val box = picture.childPath("spPr", "xfrm")?.let(::box)?.let(transform::apply)
                ?: placeholder?.let { layoutPlaceholder(it.attr("type"), it.attr("idx"), layout)?.box }
                ?: return null
            return element(box, imageEntry = target)
        }

        private fun graphicFrame(frame: Element, transform: Transform): SlideElement? {
            val box = frame.child("xfrm")?.let(::box)?.let(transform::apply) ?: return null
            val table = frame.firstDescendant("tbl") ?: return null
            val rows = table.children("tr").take(MAX_TABLE_ROWS).map { row ->
                row.children("tc").take(MAX_SHEET_COLUMNS).map { cell ->
                    cell.descendants("p").joinToString("\n") { paragraph ->
                        paragraph.descendants("t").joinToString("") { it.textContent }
                    }.trim().cleanPreviewText()
                }
            }
            if (rows.isEmpty()) return null
            return element(box, table = rows)
        }

        private fun element(
            box: EmuBox,
            paragraphs: List<SlideParagraph> = emptyList(),
            imageEntry: String? = null,
            table: List<List<String>> = emptyList(),
            isTitle: Boolean = false,
        ) = SlideElement(
            x = box.x / slideWidth,
            y = box.y / slideHeight,
            width = box.width / slideWidth,
            height = box.height / slideHeight,
            paragraphs = paragraphs,
            imageEntry = imageEntry,
            table = table,
            isTitle = isTitle,
        )
    }

    private val HEADING_NAME = Regex("heading\\s*([1-9])")
    private val SHEET_ENTRY = Regex("xl/worksheets/sheet(\\d+)\\.xml")
    private val SLIDE_ENTRY = Regex("ppt/slides/slide(\\d+)\\.xml")
}

/** Joins a span onto the previous one when the formatting matches, so text isn't split into needless pieces. */
internal fun MutableList<TextSpan>.appendMerged(span: TextSpan) {
    val last = lastOrNull()
    if (last != null && last.bold == span.bold && last.italic == span.italic &&
        last.underline == span.underline && last.sizePt == span.sizePt
    ) {
        this[lastIndex] = last.copy(text = last.text + span.text)
    } else {
        add(span)
    }
}

internal fun bullet(level: Int): String = when (level % 3) {
    0 -> "•"
    1 -> "◦"
    else -> "▪"
}

internal fun letters(value: Int): String {
    var remaining = value.coerceAtLeast(1)
    val builder = StringBuilder()
    while (remaining > 0) {
        val index = (remaining - 1) % 26
        builder.append('A' + index)
        remaining = (remaining - 1) / 26
    }
    return builder.reverse().toString()
}

internal fun roman(value: Int): String {
    if (value !in 1..3999) return value.toString()
    val numerals = listOf(
        1000 to "M", 900 to "CM", 500 to "D", 400 to "CD", 100 to "C", 90 to "XC",
        50 to "L", 40 to "XL", 10 to "X", 9 to "IX", 5 to "V", 4 to "IV", 1 to "I",
    )
    var remaining = value
    val builder = StringBuilder()
    for ((amount, numeral) in numerals) {
        while (remaining >= amount) {
            builder.append(numeral)
            remaining -= amount
        }
    }
    return builder.toString()
}
