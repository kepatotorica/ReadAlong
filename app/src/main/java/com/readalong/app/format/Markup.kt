package com.readalong.app.format

import org.w3c.dom.Document
import org.w3c.dom.Element
import org.w3c.dom.Node
import java.io.ByteArrayInputStream
import java.io.InputStream
import java.io.StringReader
import javax.xml.parsers.DocumentBuilderFactory
import org.xml.sax.InputSource

/**
 * Small DOM toolkit shared by the EPUB, DOCX, ODT and FB2 readers. We use the
 * platform DOM rather than android.util.Xml so the parsers can be unit tested
 * on the JVM.
 */
object Markup {

    fun parse(bytes: ByteArray): Document = parse(ByteArrayInputStream(bytes))

    fun parse(stream: InputStream): Document {
        val factory = DocumentBuilderFactory.newInstance()
        factory.isNamespaceAware = true
        factory.isExpandEntityReferences = false
        factory.isCoalescing = true
        factory.setFeatureQuietly("http://xml.org/sax/features/external-general-entities", false)
        factory.setFeatureQuietly("http://xml.org/sax/features/external-parameter-entities", false)
        val builder = factory.newDocumentBuilder()
        builder.setEntityResolver { _, _ -> InputSource(StringReader("")) }
        return builder.parse(stream)
    }

    private fun DocumentBuilderFactory.setFeatureQuietly(name: String, value: Boolean) {
        runCatching { setFeature(name, value) }
    }

    fun localName(node: Node): String {
        val raw = node.localName ?: node.nodeName
        return raw.substringAfter(':').lowercase()
    }

    fun elements(root: Node, name: String): List<Element> {
        val document = if (root.nodeType == Node.DOCUMENT_NODE) {
            root as Document
        } else {
            root.ownerDocument
        }
        val list = document.getElementsByTagNameNS("*", name)
        val rootElement = if (root is Document) null else root as? Element
        val result = ArrayList<Element>()
        for (index in 0 until list.length) {
            val element = list.item(index) as? Element ?: continue
            if (rootElement == null || rootElement === element || isDescendant(element, rootElement)) {
                result += element
            }
        }
        return result
    }

    private fun isDescendant(element: Element, ancestor: Element): Boolean {
        var parent = element.parentNode
        while (parent != null) {
            if (parent === ancestor) return true
            parent = parent.parentNode
        }
        return false
    }

    fun children(element: Element): List<Element> {
        val result = ArrayList<Element>()
        var child = element.firstChild
        while (child != null) {
            if (child is Element) result += child
            child = child.nextSibling
        }
        return result
    }

    fun textOf(node: Node): String {
        val builder = StringBuilder()
        appendCollapsed(node, builder)
        return builder.toString().trim()
    }

    private fun appendCollapsed(node: Node, builder: StringBuilder) {
        when (node.nodeType) {
            Node.TEXT_NODE, Node.CDATA_SECTION_NODE -> {
                val value = node.nodeValue ?: return
                for (char in value) {
                    if (char.isWhitespace()) {
                        if (builder.isNotEmpty() && builder.last() != ' ') builder.append(' ')
                    } else {
                        builder.append(char)
                    }
                }
            }

            Node.ELEMENT_NODE -> {
                var child = node.firstChild
                while (child != null) {
                    appendCollapsed(child, builder)
                    child = child.nextSibling
                }
            }
        }
    }

    fun firstText(root: Node, vararg names: String): String? {
        for (name in names) {
            val element = elements(root, name).firstOrNull() ?: continue
            val text = textOf(element)
            if (text.isNotBlank()) return text
        }
        return null
    }

    /**
     * Extracts paragraphs and heading levels from an XHTML/HTML document, keeping
     * block boundaries and dropping navigation, scripts and styles. Falls back to
     * tag stripping when the markup is not well-formed XML.
     */
    fun htmlBlocks(bytes: ByteArray): List<RawParagraph> {
        return runCatching {
            val document = parse(bytes)
            val sink = BlockSink()
            walkHtml(document.documentElement, sink)
            sink.result()
        }.getOrElse {
            tagStrippedParagraphs(repairEntities(decodeHtmlBytes(bytes))).map { RawParagraph(it) }
        }
    }

    fun htmlBlocks(html: String): List<RawParagraph> =
        htmlBlocks(repairEntities(html).toByteArray(Charsets.UTF_8))

    fun htmlParagraphs(bytes: ByteArray): List<String> = htmlBlocks(bytes).map { it.text }

    fun htmlHeading(bytes: ByteArray): String? =
        htmlBlocks(bytes).firstOrNull { it.headingLevel in 1..3 && it.text.isNotBlank() }?.text

    private val skipTags = setOf(
        "script", "style", "head", "title", "svg", "nav", "noscript", "template",
    )

    private val blockTags = setOf(
        "p", "div", "section", "article", "header", "footer", "aside", "main",
        "blockquote", "figure", "figcaption", "li", "ul", "ol", "dl", "dt", "dd",
        "tr", "td", "th", "table", "pre", "h1", "h2", "h3", "h4", "h5", "h6",
        "body", "html", "hr", "br",
    )

    private fun walkHtml(node: Node, sink: BlockSink) {
        when (node.nodeType) {
            Node.TEXT_NODE, Node.CDATA_SECTION_NODE -> sink.append(node.nodeValue ?: "")
            Node.ELEMENT_NODE -> {
                val tag = localName(node)
                if (tag in skipTags) return
                if (tag == "br") {
                    sink.breakParagraph()
                    return
                }
                if (tag.length == 2 && tag[0] == 'h' && tag[1] in '1'..'6') {
                    sink.breakParagraph()
                    val text = textOf(node)
                    if (text.isNotBlank()) sink.add(text, tag[1] - '0')
                    sink.breakParagraph()
                    return
                }
                val block = tag in blockTags
                if (block) sink.breakParagraph()
                var child = node.firstChild
                while (child != null) {
                    walkHtml(child, sink)
                    child = child.nextSibling
                }
                if (block) sink.breakParagraph()
            }
        }
    }

    private class BlockSink {
        private val paragraphs = ArrayList<RawParagraph>()
        private val current = StringBuilder()
        private var headingLevel = 0

        fun append(text: String) {
            for (char in text) {
                if (char == '\u00A0' || char.isWhitespace()) {
                    if (current.isNotEmpty() && current.last() != ' ') current.append(' ')
                } else {
                    current.append(char)
                }
            }
        }

        fun add(text: String, level: Int) {
            orEmpty()
            paragraphs += RawParagraph(text.trim(), level)
        }

        fun breakParagraph() {
            val text = current.toString().trim()
            current.clear()
            if (text.isNotEmpty()) paragraphs += RawParagraph(text, headingLevel)
            headingLevel = 0
        }

        fun result(): List<RawParagraph> {
            breakParagraph()
            return paragraphs
        }

        private fun orEmpty() {
            val text = current.toString().trim()
            current.clear()
            if (text.isNotEmpty()) paragraphs += RawParagraph(text, headingLevel)
            headingLevel = 0
        }
    }

    private val namedEntities = mapOf(
        "nbsp" to "\u00A0", "amp" to "&", "lt" to "<", "gt" to ">", "quot" to "\"",
        "apos" to "'", "mdash" to "\u2014", "ndash" to "\u2013", "hellip" to "\u2026",
        "lsquo" to "\u2018", "rsquo" to "\u2019", "ldquo" to "\u201C", "rdquo" to "\u201D",
        "bull" to "\u2022", "copy" to "\u00A9", "deg" to "\u00B0", "middot" to "\u00B7",
        "agrave" to "\u00E0", "eacute" to "\u00E9", "egrave" to "\u00E8",
        "laquo" to "\u00AB", "raquo" to "\u00BB", "shy" to "",
    )

    /** Makes loose HTML parseable by replacing named and numeric entities. */
    internal fun repairEntities(html: String): String {
        var result = html
        for ((name, value) in namedEntities) {
            result = result.replace("&$name;", value)
        }
        result = result.replace(Regex("&#([0-9]{1,7});")) { match ->
            entityCharacter(match.groupValues[1].toIntOrNull(10))
        }
        result = result.replace(Regex("&#[xX]([0-9a-fA-F]{1,6});")) { match ->
            entityCharacter(match.groupValues[1].toIntOrNull(16))
        }
        return result.replace(Regex("&[A-Za-z][A-Za-z0-9]+;"), " ")
    }

    private fun entityCharacter(codePoint: Int?): String {
        if (codePoint == null || codePoint !in 1..0x10FFFF) return " "
        return String(Character.toChars(codePoint))
    }

    private fun tagStrippedParagraphs(html: String): List<String> {
        val text = html
            .replace(Regex("(?is)<(script|style)[^>]*>.*?</\\1>"), " ")
            .replace(Regex("(?i)<br\\s*/?>"), "\n\n")
            .replace(Regex("(?i)</(p|div|h[1-6]|li|tr|blockquote|section|article)>"), "\n\n")
            .replace(Regex("<[^>]+>"), " ")
        return text.split(Regex("\\n\\s*\\n"))
            .map { it.replace(Regex("[ \\t]+"), " ").trim() }
            .filter { it.isNotEmpty() }
    }

    fun decodeHtmlBytes(bytes: ByteArray): String {
        if (bytes.size >= 2 && bytes[0] == 0xFF.toByte() && bytes[1] == 0xFE.toByte()) {
            return String(bytes, 2, bytes.size - 2, Charsets.UTF_16LE)
        }
        if (bytes.size >= 2 && bytes[0] == 0xFE.toByte() && bytes[1] == 0xFF.toByte()) {
            return String(bytes, 2, bytes.size - 2, Charsets.UTF_16BE)
        }
        val start = if (bytes.size >= 3 &&
            bytes[0] == 0xEF.toByte() && bytes[1] == 0xBB.toByte() && bytes[2] == 0xBF.toByte()
        ) 3 else 0
        val utf8 = runCatching {
            Charsets.UTF_8.newDecoder().decode(java.nio.ByteBuffer.wrap(bytes, start, bytes.size - start))
                .toString()
        }.getOrNull()
        if (utf8 != null) return utf8
        return String(bytes, start, bytes.size - start, java.nio.charset.Charset.forName("windows-1252"))
    }
}
