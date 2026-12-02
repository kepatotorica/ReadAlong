package com.readalong.app.format

import com.readalong.app.data.Chapter
import org.w3c.dom.Element
import org.w3c.dom.Node
import java.io.File
import java.util.zip.ZipFile

/** Reads OpenDocument Text files from content.xml. */
object OdtParser {

    fun parse(file: File): ParsedBook {
        ZipFile(file).use { zip ->
            val contentXml = zip.readEntry("content.xml")
                ?: throw BookParseException("This ODT has no content.xml.")
            val document = runCatching { Markup.parse(contentXml) }.getOrElse {
                throw BookParseException("This ODT could not be read.", it)
            }
            val paragraphs = ArrayList<RawParagraph>()
            collectParagraphs(document.documentElement, paragraphs)

            val meta = zip.readEntry("meta.xml")?.let { bytes ->
                runCatching { Markup.parse(bytes) }.getOrNull()
            }
            val title = meta?.let { Markup.firstText(it, "title") }?.takeIf { it.isNotBlank() }
                ?: paragraphs.firstOrNull { it.headingLevel > 0 }?.text
                ?: file.nameWithoutExtension
            val author = meta?.let { Markup.firstText(it, "creator") }?.takeIf { it.isNotBlank() }
            val cover = zip.readEntry("Thumbnails/thumbnail.png")?.takeIf { it.size > 16 }
                ?: zip.readEntry("Thumbnails/thumbnail.jpeg")?.takeIf { it.size > 16 }

            val chapters: List<Chapter> = ChapterAssembler.fromParagraphs(paragraphs, title)
            return ParsedBook(title = title, author = author, chapters = chapters, cover = cover)
        }
    }

    private fun ZipFile.readEntry(path: String): ByteArray? {
        val entry = getEntry(path) ?: return null
        return getInputStream(entry).use { it.readBytes() }
    }

    private fun collectParagraphs(node: Node, out: MutableList<RawParagraph>) {
        if (node is Element) {
            val name = Markup.localName(node)
            when (name) {
                "annotation", "note", "tracked-changes" -> return
                "p", "h" -> {
                    val text = odtText(node)
                    if (text.isNotBlank()) {
                        out += RawParagraph(text, if (name == "h") 1 else 0)
                    }
                    return
                }
            }
        }
        var child = node.firstChild
        while (child != null) {
            collectParagraphs(child, out)
            child = child.nextSibling
        }
    }

    private fun odtText(paragraph: Element): String {
        val builder = StringBuilder()
        fun walk(node: Node) {
            when (node.nodeType) {
                Node.TEXT_NODE -> builder.append(node.nodeValue ?: "")
                Node.ELEMENT_NODE -> {
                    val name = Markup.localName(node)
                    when (name) {
                        "s" -> {
                            val count = node.attributes?.getNamedItemNS("*", "c")?.nodeValue
                                ?.toIntOrNull() ?: 1
                            repeat(count.coerceIn(1, 12)) { builder.append(' ') }
                            return
                        }

                        "tab" -> {
                            builder.append(' ')
                            return
                        }

                        "line-break" -> {
                            builder.append('\n')
                            return
                        }

                        "note", "annotation" -> return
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
        return builder.toString()
            .replace('\u00A0', ' ')
            .replace(Regex("\\s+"), " ")
            .trim()
    }
}
