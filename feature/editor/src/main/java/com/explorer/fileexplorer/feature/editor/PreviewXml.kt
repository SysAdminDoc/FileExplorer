package com.explorer.fileexplorer.feature.editor

import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.InputStream
import java.net.URLDecoder
import java.util.zip.ZipEntry
import java.util.zip.ZipFile
import javax.xml.parsers.DocumentBuilderFactory
import javax.xml.parsers.ParserConfigurationException
import org.w3c.dom.Document
import org.w3c.dom.Element
import org.w3c.dom.Node

internal const val MAX_XML_BYTES = 8 * 1024 * 1024

/**
 * Parses one package part. Office and OpenDocument parts never carry a DTD, so any DOCTYPE is refused
 * before parsing. Android's DocumentBuilderFactory rejects every feature outside the SAX namespace,
 * so the hardening features below are best effort and the DOCTYPE check is what actually guards.
 */
internal fun parseSecureXml(
    bytes: ByteArray,
    factory: DocumentBuilderFactory = DocumentBuilderFactory.newInstance(),
): Document {
    if (declaresDoctype(bytes)) throw IllegalArgumentException("Preview refused a part that declares a DTD")
    factory.isNamespaceAware = true
    factory.isExpandEntityReferences = false
    listOf(
        "http://apache.org/xml/features/disallow-doctype-decl" to true,
        "http://xml.org/sax/features/external-general-entities" to false,
        "http://xml.org/sax/features/external-parameter-entities" to false,
        "http://apache.org/xml/features/nonvalidating/load-external-dtd" to false,
    ).forEach { (feature, enabled) ->
        try {
            factory.setFeature(feature, enabled)
        } catch (_: ParserConfigurationException) {
            // Android's parser has no such switch; the DOCTYPE check above covers it.
        }
    }
    return factory.newDocumentBuilder().parse(ByteArrayInputStream(bytes))
}

/** True when the XML declares a DTD, read as UTF-16 when it starts like UTF-16 and as single bytes otherwise. */
internal fun declaresDoctype(bytes: ByteArray): Boolean {
    val head = if (bytes.size >= 2) (bytes[0].toInt() and 0xFF) to (bytes[1].toInt() and 0xFF) else 0 to 0
    val charset = when (head) {
        0xFE to 0xFF, 0x00 to 0x3C -> Charsets.UTF_16BE
        0xFF to 0xFE, 0x3C to 0x00 -> Charsets.UTF_16LE
        else -> Charsets.ISO_8859_1
    }
    return String(bytes, charset).contains("<!DOCTYPE")
}

internal fun InputStream.readBounded(limit: Int): ByteArray {
    val output = ByteArrayOutputStream()
    val buffer = ByteArray(DEFAULT_BUFFER_SIZE)
    var total = 0
    while (true) {
        val read = read(buffer)
        if (read < 0) break
        total += read
        require(total <= limit) { "Preview data exceeds ${limit / (1024 * 1024)} MiB" }
        output.write(buffer, 0, read)
    }
    return output.toByteArray()
}

internal fun ZipFile.readXml(name: String): Document? = getEntry(name)?.let(::readXml)

internal fun ZipFile.readXml(entry: ZipEntry): Document =
    getInputStream(entry).use { input -> parseSecureXml(input.readBounded(MAX_XML_BYTES)) }

/** Reads an OOXML relationships part into a map of relationship id to the target's path inside the package. */
internal fun ZipFile.readRelationships(partPath: String): Map<String, PackageRelationship> {
    val directory = partPath.substringBeforeLast('/', "")
    val relsPath = listOf(directory, "_rels", partPath.substringAfterLast('/') + ".rels")
        .filter(String::isNotEmpty)
        .joinToString("/")
    val document = readXml(relsPath) ?: return emptyMap()
    return document.documentElement.descendants("Relationship")
        .filter { it.getAttribute("TargetMode") != "External" }
        .mapNotNull { relationship ->
            val target = runCatching { resolvePackagePath(directory, relationship.getAttribute("Target")) }.getOrNull()
                ?: return@mapNotNull null
            relationship.getAttribute("Id") to PackageRelationship(target, relationship.getAttribute("Type"))
        }
        .toMap()
}

internal data class PackageRelationship(
    val target: String,
    val type: String,
)

/** The main part named by the package's root relationships, or [fallback] when the package has none. */
internal fun ZipFile.officeDocumentPath(fallback: String): String =
    readRelationships("").values
        .firstOrNull { it.type.endsWith("/officeDocument") && getEntry(it.target) != null }
        ?.target
        ?: fallback

/** The relationship id attribute (r:id, r:embed, r:link) whatever prefix and OOXML flavor wrote it. */
internal fun Element.relationshipAttr(localName: String): String? {
    val attributes = attributes
    for (index in 0 until attributes.length) {
        val attribute = attributes.item(index)
        if (attribute.localNameOrTag() == localName && attribute.namespaceURI?.contains("relationships") == true) {
            return attribute.nodeValue
        }
    }
    return null
}

internal fun Element.nearestAncestor(localName: String): Element? {
    var current = parentNode
    while (current != null) {
        if (current is Element && current.localNameOrTag() == localName) return current
        current = current.parentNode
    }
    return null
}

internal fun resolvePackagePath(baseDirectory: String, href: String): String {
    val decoded = URLDecoder.decode(href.substringBefore('#').replace("+", "%2B"), Charsets.UTF_8.name())
        .replace('\\', '/')
    val combined = if (decoded.startsWith("/")) decoded else listOf(baseDirectory, decoded).filter(String::isNotBlank).joinToString("/")
    return normalizePackagePath(combined)
}

internal fun normalizePackagePath(path: String): String {
    val parts = mutableListOf<String>()
    path.replace('\\', '/').split('/').forEach { part ->
        when (part) {
            "", "." -> Unit
            ".." -> {
                require(parts.isNotEmpty()) { "Package path escapes the archive" }
                parts.removeAt(parts.lastIndex)
            }
            else -> parts += part
        }
    }
    return parts.joinToString("/").also { require(it.isNotBlank()) { "Package path is empty" } }
}

internal fun Node.localNameOrTag(): String = localName ?: nodeName.substringAfter(':')

internal fun Element.childElements(): List<Element> {
    val result = ArrayList<Element>()
    val children = childNodes
    for (index in 0 until children.length) {
        (children.item(index) as? Element)?.let(result::add)
    }
    return result
}

internal fun Element.children(localName: String): List<Element> = childElements().filter { it.localNameOrTag() == localName }

internal fun Element.child(localName: String): Element? = childElements().firstOrNull { it.localNameOrTag() == localName }

internal fun Element.childPath(vararg localNames: String): Element? {
    var current: Element? = this
    for (name in localNames) current = current?.child(name)
    return current
}

internal fun Element.descendants(localName: String): List<Element> {
    val list = getElementsByTagNameNS("*", localName)
    return (0 until list.length).map { list.item(it) as Element }
}

internal fun Document.descendants(localName: String): List<Element> {
    val list = getElementsByTagNameNS("*", localName)
    return (0 until list.length).map { list.item(it) as Element }
}

internal fun Element.firstDescendant(localName: String): Element? =
    getElementsByTagNameNS("*", localName).item(0) as? Element

/** Attribute lookup by local name, ignoring which namespace prefix the producer used. */
internal fun Element.attr(localName: String): String? {
    val attributes = attributes
    for (index in 0 until attributes.length) {
        val attribute = attributes.item(index)
        if (attribute.localNameOrTag() == localName) return attribute.nodeValue
    }
    return null
}

internal fun Element.hasAncestor(localName: String, stopAt: Element): Boolean {
    var current = parentNode
    while (current != null && current !== stopAt) {
        if (current is Element && current.localNameOrTag() == localName) return true
        current = current.parentNode
    }
    return false
}

internal fun collectText(node: Node): String {
    if (node.nodeType == Node.TEXT_NODE || node.nodeType == Node.CDATA_SECTION_NODE) {
        return node.nodeValue.orEmpty()
    }
    val output = StringBuilder()
    val children = node.childNodes
    for (index in 0 until children.length) {
        val child = children.item(index)
        when (child.localNameOrTag()) {
            "tab" -> output.append('\t')
            "br", "cr", "line-break" -> output.append('\n')
            "s" -> if (child is Element && child.namespaceURI == ODF_TEXT_NS) {
                output.append(" ".repeat((child.getAttributeNS(ODF_TEXT_NS, "c").toIntOrNull() ?: 1).coerceIn(1, 64)))
            } else {
                output.append(collectText(child))
            }
            else -> output.append(collectText(child))
        }
    }
    return output.toString()
}

internal fun String.cleanPreviewText(): String = replace(Char(0xA0), ' ')

internal const val ODF_TEXT_NS = "urn:oasis:names:tc:opendocument:xmlns:text:1.0"
