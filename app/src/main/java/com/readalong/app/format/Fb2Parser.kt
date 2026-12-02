package com.readalong.app.format

import com.readalong.app.data.Chapter
import org.w3c.dom.Element
import java.io.File
import java.io.ByteArrayInputStream

/** Reads FictionBook 2 XML, including its embedded cover image. */
object Fb2Parser {

    fun parse(file: File): ParsedBook {
        val bytes = file.readBytes()
        val document = runCatching { Markup.parse(ByteArrayInputStream(bytes)) }.getOrElse {
            throw BookParseException("This FictionBook could not be read.", it)
        }
        val root = document.documentElement

        val title = Markup.firstText(root, "book-title")?.takeIf { it.isNotBlank() }
            ?: file.nameWithoutExtension
        val author = parseAuthor(Markup.elements(root, "author").firstOrNull())

        val bodies = Markup.elements(root, "body")
        val body = bodies.firstOrNull { !it.getAttribute("name").equals("notes", true) }
            ?: bodies.firstOrNull()

        val chapters = ArrayList<Chapter>()
        if (body != null) {
            val sections = Markup.children(body).filter { Markup.localName(it) == "section" }
            if (sections.isEmpty()) {
                val paragraphs = Markup.elements(body, "p").map { Markup.textOf(it) }
                    .filter { it.isNotBlank() }
                val text = TextNormalizer.normalize(paragraphs.joinToString("\n\n"))
                if (text.isNotBlank()) chapters += Chapter(title, text)
            } else {
                for (section in sections) collectSection(section, chapters)
            }
        }
        if (chapters.isEmpty()) throw BookParseException("No readable text was found in this book.")

        val cover = readCover(root)
        return ParsedBook(title = title, author = author, chapters = chapters, cover = cover)
    }

    private fun collectSection(section: Element, out: MutableList<Chapter>) {
        val children = Markup.children(section)
        val title = children.firstOrNull { Markup.localName(it) == "title" }
            ?.let { Markup.textOf(it) }
            ?.takeIf { it.isNotBlank() }
        val paragraphs = children.filter { Markup.localName(it) == "p" }
            .map { Markup.textOf(it) }
            .filter { it.isNotBlank() }
        val nested = children.filter { Markup.localName(it) == "section" }

        if (paragraphs.isNotEmpty()) {
            val text = TextNormalizer.normalize(paragraphs.joinToString("\n\n"))
            if (text.isNotBlank()) out += Chapter(title ?: "Chapter ${out.size + 1}", text)
        }
        for (child in nested) collectSection(child, out)
    }

    private fun parseAuthor(author: Element?): String? {
        if (author == null) return null
        val first = Markup.firstText(author, "first-name").orEmpty()
        val middle = Markup.firstText(author, "middle-name").orEmpty()
        val last = Markup.firstText(author, "last-name").orEmpty()
        val nickname = Markup.firstText(author, "nickname").orEmpty()
        val full = listOf(first, middle, last).filter { it.isNotBlank() }.joinToString(" ")
        return full.ifBlank { nickname }.takeIf { it.isNotBlank() }
    }

    private fun readCover(root: Element): ByteArray? {
        val coverPage = Markup.elements(root, "coverpage").firstOrNull() ?: return null
        val image = Markup.elements(coverPage, "image").firstOrNull() ?: return null
        val href = sequenceOf(
            image.getAttributeNS("http://www.w3.org/1999/xlink", "href"),
            image.getAttribute("xlink:href"),
            image.getAttribute("href"),
        ).firstOrNull { it.isNotBlank() } ?: return null
        val id = href.removePrefix("#")
        val binary = Markup.elements(root, "binary").firstOrNull { it.getAttribute("id") == id }
            ?: return null
        return runCatching {
            val encoded = binary.textContent?.filterNot(Char::isWhitespace) ?: return null
            java.util.Base64.getMimeDecoder().decode(encoded).takeIf { it.size > 64 }
        }.getOrNull()
    }
}
