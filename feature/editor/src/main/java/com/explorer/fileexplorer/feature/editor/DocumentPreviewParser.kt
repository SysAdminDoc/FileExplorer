package com.explorer.fileexplorer.feature.editor

import java.io.File
import java.util.zip.ZipFile
import org.w3c.dom.Document

object DocumentPreviewParser {
    private const val MAX_EPUB_CHAPTERS = 100
    private const val MAX_EPUB_PARAGRAPHS = 10_000
    private val EPUB_HTML_MEDIA_TYPES = setOf("application/xhtml+xml", "text/html")

    fun parse(path: String): DocumentPreviewData {
        val file = File(path)
        val type = PreviewDocumentType.fromExtension(file.extension)
            ?: error("Unsupported preview format: ${file.extension}")
        val modernOffice = type == PreviewDocumentType.DOCX || type == PreviewDocumentType.XLSX || type == PreviewDocumentType.PPTX
        if (modernOffice && CompoundFile.isCompoundFile(file)) return parseCompoundModern(file, type)
        return when (type) {
            PreviewDocumentType.PDF -> error("PDF files are rendered, not parsed")
            PreviewDocumentType.DOC, PreviewDocumentType.XLS, PreviewDocumentType.PPT -> parseLegacy(file, type)
            else -> ZipFile(file).use { zip ->
                when (type) {
                    PreviewDocumentType.DOCX -> OoxmlParsers.parseDocx(zip)
                    PreviewDocumentType.XLSX -> OoxmlParsers.parseXlsx(zip)
                    PreviewDocumentType.PPTX -> OoxmlParsers.parsePptx(zip)
                    PreviewDocumentType.ODT -> OdfParsers.parseOdt(zip)
                    PreviewDocumentType.ODS -> OdfParsers.parseOds(zip)
                    PreviewDocumentType.ODP -> OdfParsers.parseOdp(zip)
                    else -> parseEpub(zip)
                }
            }
        }
    }

    /** Reads an image stored inside a document package, refusing anything over [limit] bytes. */
    fun readPackageEntry(path: String, entry: String, limit: Int = 16 * 1024 * 1024): ByteArray? =
        ZipFile(path).use { zip ->
            zip.getEntry(entry)?.let { zipEntry -> zip.getInputStream(zipEntry).use { it.readBounded(limit) } }
        }

    /**
     * A .docx, .xlsx or .pptx that isn't a zip is either password protected (Office wraps the encrypted
     * package in a compound file) or an older binary file saved under the newer extension.
     */
    private fun parseCompoundModern(file: File, type: PreviewDocumentType): DocumentPreviewData =
        CompoundFile(file).use { compound ->
            when {
                compound.hasStream("EncryptedPackage") || compound.hasStream("EncryptionInfo") -> throw ProtectedDocumentException()
                type == PreviewDocumentType.DOCX -> LegacyWordParser.parse(compound)
                type == PreviewDocumentType.XLSX -> LegacyExcelParser.parse(compound)
                else -> LegacyPowerPointParser.parse(compound)
            }
        }

    private fun parseLegacy(file: File, type: PreviewDocumentType): DocumentPreviewData {
        if (!CompoundFile.isCompoundFile(file)) {
            // Older Office versions save some files with the legacy extension but the newer zip format.
            val modern = when (type) {
                PreviewDocumentType.DOC -> PreviewDocumentType.DOCX
                PreviewDocumentType.XLS -> PreviewDocumentType.XLSX
                else -> PreviewDocumentType.PPTX
            }
            return runCatching {
                ZipFile(file).use { zip ->
                    when (modern) {
                        PreviewDocumentType.DOCX -> OoxmlParsers.parseDocx(zip)
                        PreviewDocumentType.XLSX -> OoxmlParsers.parseXlsx(zip)
                        else -> OoxmlParsers.parsePptx(zip)
                    }
                }
            }.getOrElse { error("This file isn't a readable Office document") }
        }
        return CompoundFile(file).use { compound ->
            when (type) {
                PreviewDocumentType.DOC -> LegacyWordParser.parse(compound)
                PreviewDocumentType.XLS -> LegacyExcelParser.parse(compound)
                else -> LegacyPowerPointParser.parse(compound)
            }
        }
    }

    private fun parseEpub(zip: ZipFile): DocumentPreviewData {
        val container = zip.readXml("META-INF/container.xml")
            ?: error("EPUB container.xml is missing")
        val packagePath = container.descendants("rootfile")
            .firstOrNull()
            ?.getAttribute("full-path")
            ?.takeIf(String::isNotBlank)
            ?.let(::normalizePackagePath)
            ?: error("EPUB package document is missing")
        val packageDocument = zip.readXml(packagePath)
            ?: error("EPUB package document is missing")
        val packageDirectory = packagePath.substringBeforeLast('/', "")
        val manifest = packageDocument.descendants("item").associateBy(
            keySelector = { it.getAttribute("id") },
            valueTransform = { item -> item.getAttribute("href") to item.getAttribute("media-type") },
        )
        val spineItems = packageDocument.descendants("itemref")
            .mapNotNull { manifest[it.getAttribute("idref")] }
            .filter { (href, mediaType) -> mediaType in EPUB_HTML_MEDIA_TYPES && href.isNotBlank() }
        val fallbackItems = manifest.values
            .filter { (href, mediaType) -> mediaType in EPUB_HTML_MEDIA_TYPES && href.isNotBlank() }
        val orderedItems = spineItems.ifEmpty { fallbackItems }.take(MAX_EPUB_CHAPTERS)
        val chapters = orderedItems.mapIndexedNotNull { index, (href, _) ->
            val chapterPath = resolvePackagePath(packageDirectory, href)
            val chapterDocument = zip.readXml(chapterPath) ?: return@mapIndexedNotNull null
            val blocks = epubBlocks(chapterDocument)
            if (blocks.isEmpty()) return@mapIndexedNotNull null
            val heading = blocks.firstOrNull { it.first }?.second ?: "Chapter ${index + 1}"
            EpubChapter(title = heading, paragraphs = blocks.map { it.second })
        }
        require(chapters.isNotEmpty()) { "EPUB contains no readable chapters" }
        return DocumentPreviewData(
            type = PreviewDocumentType.EPUB,
            title = packageDocument.descendants("title").firstOrNull()?.textContent?.trim().orEmpty(),
            epubChapters = chapters,
        )
    }

    private fun epubBlocks(document: Document): List<Pair<Boolean, String>> {
        val blockNames = setOf("h1", "h2", "h3", "h4", "h5", "h6", "p", "li", "blockquote", "pre")
        val blocks = document.descendants("*")
            .asSequence()
            .filter { it.localNameOrTag() in blockNames }
            .mapNotNull { element ->
                val text = collectText(element).cleanPreviewText().trim()
                text.takeIf(String::isNotEmpty)?.let { element.localNameOrTag().startsWith("h") to it }
            }
            .take(MAX_EPUB_PARAGRAPHS)
            .toList()
        if (blocks.isNotEmpty()) return blocks
        val fallback = document.descendants("body")
            .firstOrNull()
            ?.let(::collectText)
            ?.cleanPreviewText()
            ?.trim()
            ?.takeIf(String::isNotEmpty)
        return fallback?.let { listOf(false to it) }.orEmpty()
    }
}
