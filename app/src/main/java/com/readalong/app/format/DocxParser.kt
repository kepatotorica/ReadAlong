package com.readalong.app.format

import com.readalong.app.data.Chapter
import org.w3c.dom.Element
import org.w3c.dom.Node
import java.io.File
import java.util.zip.ZipFile

/** Reads Word .docx files: document.xml paragraphs, heading styles and core properties. */
object DocxParser {

    private const val W_NS = "http://schemas.openxmlformats.org/wordprocessingml/2006/main"

    fun parse(file: File): ParsedBook {
        ZipFile(file).use { zip ->
            val documentXml = zip.readEntry("word/document.xml")
                ?: throw BookParseException("This DOCX has no word/document.xml.")
            val document = runCatching { Markup.parse(documentXml) }.getOrElse {
                throw BookParseException("This DOCX could not be read.", it)
            }
            val paragraphs = Markup.elements(document, "p").mapNotNull { paragraph ->
                val text = paragraphText(paragraph)
                if (text.isBlank()) null else RawParagraph(text, headingLevel(paragraph))
            }

            val core = zip.readEntry("docProps/core.xml")?.let { bytes ->
                runCatching { Markup.parse(bytes) }.getOrNull()
            }
            val coreTitle = core?.let { Markup.firstText(it, "title") }?.takeIf { it.isNotBlank() }
            val author = core?.let { Markup.firstText(it, "creator") }?.takeIf { it.isNotBlank() }
            val title = coreTitle
                ?: paragraphs.firstOrNull { it.headingLevel in 1..3 }?.text
                ?: file.nameWithoutExtension

            val chapters: List<Chapter> = ChapterAssembler.fromParagraphs(paragraphs, title)
            val cover = zip.readEntry("docProps/thumbnail.jpeg")
                ?.takeIf { it.size > 16 }

            return ParsedBook(title = title, author = author, chapters = chapters, cover = cover)
        }
    }

    private fun ZipFile.readEntry(path: String): ByteArray? {
        val entry = getEntry(path) ?: return null
        return getInputStream(entry).use { it.readBytes() }
    }

    private fun paragraphText(paragraph: Element): String {
        val builder = StringBuilder()
        fun walk(node: Node) {
            when (node.nodeType) {
                Node.TEXT_NODE -> {
                    // Only <w:t> holds document text. Whitespace directly under <w:p>
                    // or <w:r> is XML pretty-printing, not part of the paragraph.
                    val parentName = node.parentNode?.let { Markup.localName(it) }
                    val value = node.nodeValue ?: ""
                    if (parentName == "t" || parentName == "delText" || value.any { !it.isWhitespace() }) {
                        builder.append(value)
                    }
                }

                Node.ELEMENT_NODE -> {
                    val name = Markup.localName(node)
                    if (name == "del" || name == "instrText" || name == "proofErr") return
                    if (name == "p" && node !== paragraph) return
                    when (name) {
                        "tab" -> {
                            builder.append(' ')
                            return
                        }

                        "br", "cr" -> {
                            builder.append('\n')
                            return
                        }
                    }
                    var child = node.firstChild
                    while (child != null) {
                        walk(child)
                        child = child.nextSibling
                    }
                }
            }
        }
        walk(paragraph)
        return builder.toString().replace('\u00A0', ' ').trim()
    }

    private fun headingLevel(paragraph: Element): Int {
        val properties = Markup.children(paragraph)
            .firstOrNull { Markup.localName(it) == "ppr" } ?: return 0
        val style = Markup.children(properties)
            .firstOrNull { Markup.localName(it) == "pstyle" } ?: return 0
        val value = sequenceOf(
            style.getAttributeNS(W_NS, "val"),
            style.getAttribute("w:val"),
            style.getAttribute("val"),
        ).firstOrNull { it.isNotBlank() }?.lowercase() ?: return 0
        if (value == "title") return 1
        if (value.startsWith("heading")) {
            val digits = value.filter(Char::isDigit)
            return (digits.toIntOrNull() ?: 1).coerceIn(1, 9)
        }
        return 0
    }
}
