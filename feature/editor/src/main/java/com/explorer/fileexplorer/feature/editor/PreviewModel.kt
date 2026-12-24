package com.explorer.fileexplorer.feature.editor

enum class PreviewKind {
    PDF,
    TEXT_DOCUMENT,
    SPREADSHEET,
    PRESENTATION,
    EBOOK,
}

enum class PreviewDocumentType(val kind: PreviewKind) {
    PDF(PreviewKind.PDF),
    DOCX(PreviewKind.TEXT_DOCUMENT),
    DOC(PreviewKind.TEXT_DOCUMENT),
    ODT(PreviewKind.TEXT_DOCUMENT),
    XLSX(PreviewKind.SPREADSHEET),
    XLS(PreviewKind.SPREADSHEET),
    ODS(PreviewKind.SPREADSHEET),
    PPTX(PreviewKind.PRESENTATION),
    PPT(PreviewKind.PRESENTATION),
    ODP(PreviewKind.PRESENTATION),
    EPUB(PreviewKind.EBOOK),
    ;

    companion object {
        fun fromExtension(extension: String): PreviewDocumentType? =
            entries.firstOrNull { it.name.equals(extension, ignoreCase = true) }

        val extensions: Set<String> = entries.map { it.name.lowercase() }.toSet()
    }
}

data class TextSpan(
    val text: String,
    val bold: Boolean = false,
    val italic: Boolean = false,
    val underline: Boolean = false,
    val sizePt: Float? = null,
)

sealed interface DocBlock {
    data class Heading(val level: Int, val spans: List<TextSpan>) : DocBlock

    /** [listMarker] is the bullet or number shown before a list item, null for plain paragraphs. */
    data class Paragraph(
        val spans: List<TextSpan>,
        val listLevel: Int = 0,
        val listMarker: String? = null,
    ) : DocBlock

    data class Table(val rows: List<List<String>>) : DocBlock

    /** [entry] is the image's path inside the document package. */
    data class Image(val entry: String) : DocBlock
}

data class SheetRow(
    val number: Int,
    val cells: List<String>,
)

data class Sheet(
    val name: String,
    val rows: List<SheetRow>,
)

data class SlideParagraph(
    val spans: List<TextSpan>,
    val level: Int = 0,
    val bullet: Boolean = false,
)

/** Position and size are fractions of the slide, so 0.5 means half way across or down. */
data class SlideElement(
    val x: Float,
    val y: Float,
    val width: Float,
    val height: Float,
    val paragraphs: List<SlideParagraph> = emptyList(),
    val imageEntry: String? = null,
    val table: List<List<String>> = emptyList(),
    val isTitle: Boolean = false,
    val defaultSizePt: Float = 18f,
)

data class Slide(
    val number: Int,
    val elements: List<SlideElement>,
) {
    val title: String
        get() = elements.firstOrNull { it.isTitle }?.plainText().orEmpty()
}

fun DocBlock.plainText(): String = when (this) {
    is DocBlock.Heading -> spans.joinToString("") { it.text }
    is DocBlock.Paragraph -> spans.joinToString("") { it.text }
    is DocBlock.Table -> rows.joinToString("\n") { it.joinToString("\t") }
    is DocBlock.Image -> ""
}

fun SlideElement.plainText(): String = paragraphs.joinToString("\n") { paragraph ->
    paragraph.spans.joinToString("") { it.text }
}.ifEmpty { table.joinToString("\n") { it.joinToString("\t") } }

data class EpubChapter(
    val title: String,
    val paragraphs: List<String>,
)

data class DocumentPreviewData(
    val type: PreviewDocumentType,
    val blocks: List<DocBlock> = emptyList(),
    val sheets: List<Sheet> = emptyList(),
    val slides: List<Slide> = emptyList(),
    /** Slide width divided by slide height. */
    val slideAspectRatio: Float = 16f / 9f,
    /** Slide width in points, used to scale text sizes to the drawn slide. */
    val slideWidthPt: Float = 960f,
    val title: String = "",
    val epubChapters: List<EpubChapter> = emptyList(),
) {
    /** Plain text of every non-empty text block, in reading order. */
    val paragraphs: List<String>
        get() = blocks.filter { it !is DocBlock.Image }.map(DocBlock::plainText).filter(String::isNotEmpty)

    /** Cells of the first sheet, one list per stored row. */
    val rows: List<List<String>>
        get() = sheets.firstOrNull()?.rows?.map(SheetRow::cells).orEmpty()
}

class ProtectedDocumentException : IllegalStateException("This file is password protected")
