package com.readalong.app

import com.readalong.app.format.ChapterAssembler
import com.readalong.app.format.DocxParser
import com.readalong.app.format.EpubParser
import com.readalong.app.format.MobiParser
import com.readalong.app.format.PlainTextParser
import com.readalong.app.format.RtfParser
import com.readalong.app.format.TextNormalizer
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

class ParserTest {

    @Test
    fun normalizerJoinsSoftWrappedLines() {
        val normalized = TextNormalizer.normalize("Line one\nwrapped here.\n\nNext para.")

        assertEquals("Line one wrapped here.\n\nNext para.", normalized)
    }

    @Test
    fun plainTextSplitsAtChapterHeadings() {
        val text = """
            Preface words.

            CHAPTER I

            First chapter body.

            CHAPTER II

            Second chapter body.
        """.trimIndent()

        val chapters = PlainTextParser.splitPlainText(text, "Book")

        assertEquals(3, chapters.size)
        assertEquals("CHAPTER I", chapters[1].title)
        assertTrue(chapters[1].text.contains("First chapter body."))
    }

    @Test
    fun markdownHeadingsBecomeChapters() {
        val markdown = """
            # Opening

            Hello **world**.

            ## Second

            Another [link](https://example.com) here.
        """.trimIndent()

        val book = PlainTextParser.parseMarkdown(markdown.toByteArray(), "Fallback")

        assertEquals("Opening", book.title)
        assertEquals(2, book.chapters.size)
        assertEquals("Opening", book.chapters[0].title)
        assertEquals("Second", book.chapters[1].title)
        assertEquals("Hello world.", book.chapters[0].text)
        assertTrue(book.chapters[1].text.contains("Another link here."))
    }

    @Test
    fun htmlHeadingsBecomeChapters() {
        val html = """
            <html><body>
            <h1>Book Title</h1>
            <p>Intro paragraph.</p>
            <h2>Chapter One</h2>
            <p>Body one.</p>
            <h2>Chapter Two</h2>
            <p>Body two.</p>
            </body></html>
        """.trimIndent()

        val book = PlainTextParser.parseHtml(html.toByteArray(), "Fallback")

        assertEquals("Book Title", book.title)
        assertEquals(3, book.chapters.size)
        assertEquals("Chapter Two", book.chapters[2].title)
    }

    @Test
    fun epubReadsMetadataSpineTocAndCover() {
        val file = buildEpub()
        try {
            val book = EpubParser.parse(file)

            assertEquals("Test Book", book.title)
            assertEquals("Ada Author", book.author)
            assertEquals(2, book.chapters.size)
            assertEquals("Opening", book.chapters[0].title)
            assertEquals("The End", book.chapters[1].title)
            assertTrue(book.chapters[0].text.contains("First paragraph."))
            assertTrue(book.chapters[0].text.contains("Second paragraph."))
            assertTrue(book.chapters[1].text.contains("Final words."))
            assertNotNull(book.cover)
        } finally {
            file.delete()
        }
    }

    @Test
    fun docxReadsHeadingStylesAndCoreProperties() {
        val file = buildDocx()
        try {
            val book = DocxParser.parse(file)

            assertEquals("Docx Novel", book.title)
            assertEquals("Grace Writer", book.author)
            assertEquals(2, book.chapters.size)
            assertEquals("Chapter One", book.chapters[0].title)
            assertEquals("Hello world.", book.chapters[0].text)
            assertEquals("Second body.", book.chapters[1].text)
        } finally {
            file.delete()
        }
    }

    @Test
    fun mobiReadsPalmdocTextMetadataAndCover() {
        val html = """
            <html><body>
            <h1>Chapter One</h1>
            <p>First paragraph of the mobi.</p>
            <h1>Chapter Two</h1>
            <p>Second paragraph here.</p>
            </body></html>
        """.trimIndent()
        val cover = byteArrayOf(0xFF.toByte(), 0xD8.toByte(), 0xFF.toByte(), 0xE0.toByte(), 1, 2, 3)

        val file = buildMobi("Mobi Book", "Mobi Author", html, compression = 2, cover = cover)
        try {
            val book = MobiParser.parse(file)

            assertEquals("Mobi Book", book.title)
            assertEquals("Mobi Author", book.author)
            assertEquals(2, book.chapters.size)
            assertEquals("Chapter One", book.chapters[0].title)
            assertTrue(book.chapters[0].text.contains("First paragraph of the mobi."))
            assertEquals("Chapter Two", book.chapters[1].title)
            assertTrue(book.chapters[1].text.contains("Second paragraph here."))
            assertNotNull(book.cover)
            assertTrue(book.cover!!.contentEquals(cover))
        } finally {
            file.delete()
        }
    }

    @Test
    fun mobiReadsUncompressedText() {
        val html = "<html><body><h1>Only Chapter</h1><p>Plain records.</p></body></html>"

        val file = buildMobi("Raw Mobi", null, html, compression = 1)
        try {
            val book = MobiParser.parse(file)

            assertEquals("Only Chapter", book.chapters[0].title)
            assertTrue(book.chapters[0].text.contains("Plain records."))
            assertEquals(null, book.author)
        } finally {
            file.delete()
        }
    }

    @Test
    fun mobiReadsHuffcdicText() {
        val html = "<html><body><h1>Huff Chapter</h1><p>Compressed with huff/cdic.</p></body></html>"

        val file = buildMobi("Huff Mobi", "Huff Author", html, compression = 0x4448)
        try {
            val book = MobiParser.parse(file)

            assertEquals("Huff Chapter", book.chapters[0].title)
            assertTrue(book.chapters[0].text.contains("Compressed with huff/cdic."))
            assertEquals("Huff Author", book.author)
        } finally {
            file.delete()
        }
    }

    @Test
    fun rtfKeepsTextAndParagraphs() {
        val rtf = "{\\rtf1\\ansi\\deff0{\\fonttbl{\\f0 Arial;}}\\f0 Hello, world!\\par Second line.\\par}"

        val text = RtfParser.toText(rtf)

        assertTrue(text.contains("Hello, world!"))
        assertTrue(text.contains("Second line."))
        assertTrue(!text.contains("fonttbl"))
    }

    @Test
    fun rtfDecodesEscapedCharacters() {
        val text = RtfParser.toText("{\\rtf1 caf\\'e9 \\u8212? dash}")

        assertTrue(text.contains("caf\u00E9"))
        assertTrue(text.contains("\u2014"))
    }

    @Test
    fun chapterAssemblerChunksLongTextWithoutHeadings() {
        val paragraphs = (1..40).map {
            com.readalong.app.format.RawParagraph("Paragraph $it has a few words in it.")
        }

        val chapters = ChapterAssembler.fromParagraphs(paragraphs, "Long Book", chunkChars = 200)

        assertTrue(chapters.size > 1)
        assertTrue(chapters.all { it.text.isNotBlank() })
    }

    private fun buildMobi(
        title: String,
        author: String?,
        html: String,
        compression: Int,
        cover: ByteArray? = null,
    ): File {
        val text = html.toByteArray(Charsets.UTF_8)
        val chunks = if (compression == 0x4448) {
            listOf(text)
        } else {
            text.toList().chunked(4096).map { it.toByteArray() }
        }
        val textRecords = chunks.map { chunk ->
            when (compression) {
                1 -> chunk
                2 -> palmDocCompress(chunk)
                else -> chunk
            }
        }
        val huffRecords = if (compression == 0x4448) buildHuffCdicRecords() else emptyList()
        val huffOffset = 1 + textRecords.size
        val firstImage = huffOffset + huffRecords.size

        val exth = buildExth(
            listOfNotNull(
                author?.let { 100 to it.toByteArray(Charsets.UTF_8) },
                cover?.let { 201 to byteArrayOf(0, 0, 0, 0) },
            ),
        )
        val titleBytes = title.toByteArray(Charsets.UTF_8)
        val headerLength = 232
        val exthStart = 16 + headerLength
        val titleOffset = exthStart + exth.size
        val record0 = ByteArray(titleOffset + titleBytes.size)
        putU16(record0, 0, compression)
        putU32(record0, 4, text.size)
        putU16(record0, 8, textRecords.size)
        putU16(record0, 10, 4096)
        putText(record0, 16, "MOBI")
        putU32(record0, 20, headerLength)
        putU32(record0, 24, 2)
        putU32(record0, 28, 65001)
        putU32(record0, 32, 42)
        putU32(record0, 36, 6)
        putU32(record0, 84, titleOffset)
        putU32(record0, 88, titleBytes.size)
        putU32(record0, 108, firstImage)
        putU32(record0, 112, huffOffset)
        putU32(record0, 116, huffRecords.size)
        putU32(record0, 128, 0x40)
        exth.copyInto(record0, exthStart)
        titleBytes.copyInto(record0, titleOffset)

        val records = ArrayList<ByteArray>()
        records += record0
        records += textRecords
        records += huffRecords
        cover?.let { records += it }

        val offsets = IntArray(records.size)
        var position = 78 + records.size * 8
        for (index in records.indices) {
            offsets[index] = position
            position += records[index].size
        }
        val bytes = ByteArray(position)
        putText(bytes, 0, title.take(31))
        putText(bytes, 60, "BOOK")
        putText(bytes, 64, "MOBI")
        putU16(bytes, 76, records.size)
        for (index in records.indices) {
            putU32(bytes, 78 + index * 8, offsets[index])
            records[index].copyInto(bytes, offsets[index])
        }

        val file = File.createTempFile("readalong-test", ".mobi")
        file.writeBytes(bytes)
        return file
    }

    private fun buildExth(entries: List<Pair<Int, ByteArray>>): ByteArray {
        val bytes = ByteArray(12 + entries.sumOf { 8 + it.second.size })
        putText(bytes, 0, "EXTH")
        putU32(bytes, 4, bytes.size)
        putU32(bytes, 8, entries.size)
        var position = 12
        for ((type, data) in entries) {
            putU32(bytes, position, type)
            putU32(bytes, position + 4, 8 + data.size)
            data.copyInto(bytes, position + 8)
            position += 8 + data.size
        }
        return bytes
    }

    /**
     * A HUFF table mapping each byte to a one-byte phrase, so the encoded stream
     * is the plain text and the decoder still has to walk the code tables.
     */
    private fun buildHuffCdicRecords(): List<ByteArray> {
        val huff = ByteArray(24 + 256 * 4 + 64 * 4)
        putText(huff, 0, "HUFF")
        putU32(huff, 4, 0x18)
        putU32(huff, 8, 0x18)
        putU32(huff, 12, 0x18 + 256 * 4)
        for (byte in 0..255) {
            putU32(huff, 0x18 + byte * 4, 0x80 or 0x08 or ((byte * 2) shl 8))
        }

        val count = 256
        val tableSize = count * 2
        val cdic = ByteArray(16 + tableSize + count * 3)
        putText(cdic, 0, "CDIC")
        putU32(cdic, 4, 0x10)
        putU32(cdic, 8, count)
        putU32(cdic, 12, 8)
        var dataOffset = tableSize
        for (byte in 0..255) {
            putU16(cdic, 16 + byte * 2, dataOffset)
            putU16(cdic, 16 + dataOffset, 0x8001)
            cdic[16 + dataOffset + 2] = byte.toByte()
            dataOffset += 3
        }
        return listOf(huff, cdic)
    }

    /** Greedy ASCII PalmDOC encoder, enough to exercise back-references. */
    private fun palmDocCompress(input: ByteArray): ByteArray {
        val out = java.io.ByteArrayOutputStream()
        var index = 0
        while (index < input.size) {
            var bestLength = 0
            var bestDistance = 0
            val windowStart = maxOf(0, index - 2047)
            for (candidate in windowStart until index) {
                var length = 0
                while (length < 10 &&
                    index + length < input.size &&
                    input[candidate + length] == input[index + length]
                ) {
                    length++
                }
                if (length > bestLength) {
                    bestLength = length
                    bestDistance = index - candidate
                }
            }
            if (bestLength >= 3) {
                val pair = (bestDistance shl 3) or (bestLength - 3)
                out.write(0x80 or ((pair shr 8) and 0x3F))
                out.write(pair and 0xFF)
                index += bestLength
            } else {
                val byte = input[index].toInt() and 0xFF
                require(byte == 0 || byte in 0x09..0x7F) { "test text must be ASCII" }
                out.write(byte)
                index++
            }
        }
        return out.toByteArray()
    }

    private fun putText(bytes: ByteArray, offset: Int, text: String) {
        text.toByteArray(Charsets.ISO_8859_1).copyInto(bytes, offset)
    }

    private fun putU16(bytes: ByteArray, offset: Int, value: Int) {
        bytes[offset] = (value ushr 8).toByte()
        bytes[offset + 1] = value.toByte()
    }

    private fun putU32(bytes: ByteArray, offset: Int, value: Int) {
        bytes[offset] = (value ushr 24).toByte()
        bytes[offset + 1] = (value ushr 16).toByte()
        bytes[offset + 2] = (value ushr 8).toByte()
        bytes[offset + 3] = value.toByte()
    }

    private fun buildEpub(): File {
        val file = File.createTempFile("readalong-test", ".epub")
        ZipOutputStream(file.outputStream()).use { zip ->
            fun entry(name: String, content: String) {
                zip.putNextEntry(ZipEntry(name))
                zip.write(content.toByteArray(Charsets.UTF_8))
                zip.closeEntry()
            }

            entry("mimetype", "application/epub+zip")
            entry(
                "META-INF/container.xml",
                """<?xml version="1.0"?>
                <container version="1.0" xmlns="urn:oasis:names:tc:opendocument:xmlns:container">
                  <rootfiles>
                    <rootfile full-path="OEBPS/content.opf"
                      media-type="application/oebps-package+xml"/>
                  </rootfiles>
                </container>""",
            )
            entry(
                "OEBPS/content.opf",
                """<?xml version="1.0" encoding="utf-8"?>
                <package xmlns="http://www.idpf.org/2007/opf" version="2.0"
                  unique-identifier="bookid">
                  <metadata xmlns:dc="http://purl.org/dc/elements/1.1/">
                    <dc:title>Test Book</dc:title>
                    <dc:creator>Ada Author</dc:creator>
                    <meta name="cover" content="cover-img"/>
                  </metadata>
                  <manifest>
                    <item id="ncx" href="toc.ncx" media-type="application/x-dtbncx+xml"/>
                    <item id="c1" href="chapter1.xhtml" media-type="application/xhtml+xml"/>
                    <item id="c2" href="chapter2.xhtml" media-type="application/xhtml+xml"/>
                    <item id="cover-img" href="cover.jpg" media-type="image/jpeg"/>
                  </manifest>
                  <spine toc="ncx">
                    <itemref idref="c1"/>
                    <itemref idref="c2"/>
                  </spine>
                </package>""",
            )
            entry(
                "OEBPS/toc.ncx",
                """<?xml version="1.0"?>
                <ncx xmlns="http://www.daisy.org/z3986/2005/ncx/" version="2005-1">
                  <navMap>
                    <navPoint id="n1" playOrder="1">
                      <navLabel><text>Opening</text></navLabel>
                      <content src="chapter1.xhtml"/>
                    </navPoint>
                    <navPoint id="n2" playOrder="2">
                      <navLabel><text>The End</text></navLabel>
                      <content src="chapter2.xhtml"/>
                    </navPoint>
                  </navMap>
                </ncx>""",
            )
            entry(
                "OEBPS/chapter1.xhtml",
                """<?xml version="1.0"?>
                <html xmlns="http://www.w3.org/1999/xhtml">
                  <head><title>Chapter 1</title></head>
                  <body>
                    <h1>Opening</h1>
                    <p>First paragraph.</p>
                    <p>Second paragraph.</p>
                  </body>
                </html>""",
            )
            entry(
                "OEBPS/chapter2.xhtml",
                """<html xmlns="http://www.w3.org/1999/xhtml">
                  <body><h1>The End</h1><p>Final words.</p></body>
                </html>""",
            )
            zip.putNextEntry(ZipEntry("OEBPS/cover.jpg"))
            zip.write(ByteArray(64) { 7 })
            zip.closeEntry()
        }
        return file
    }

    private fun buildDocx(): File {
        val file = File.createTempFile("readalong-test", ".docx")
        ZipOutputStream(file.outputStream()).use { zip ->
            fun entry(name: String, content: String) {
                zip.putNextEntry(ZipEntry(name))
                zip.write(content.toByteArray(Charsets.UTF_8))
                zip.closeEntry()
            }

            entry(
                "word/document.xml",
                """<?xml version="1.0" encoding="utf-8"?>
                <w:document
                  xmlns:w="http://schemas.openxmlformats.org/wordprocessingml/2006/main">
                  <w:body>
                    <w:p>
                      <w:pPr><w:pStyle w:val="Heading1"/></w:pPr>
                      <w:r><w:t>Chapter One</w:t></w:r>
                    </w:p>
                    <w:p>
                      <w:r><w:t>Hello </w:t></w:r>
                      <w:r><w:t>world.</w:t></w:r>
                    </w:p>
                    <w:p>
                      <w:pPr><w:pStyle w:val="Heading1"/></w:pPr>
                      <w:r><w:t>Chapter Two</w:t></w:r>
                    </w:p>
                    <w:p><w:r><w:t>Second body.</w:t></w:r></w:p>
                    <w:p/>
                  </w:body>
                </w:document>""",
            )
            entry(
                "docProps/core.xml",
                """<?xml version="1.0" encoding="utf-8"?>
                <cp:coreProperties
                  xmlns:cp="http://schemas.openxmlformats.org/package/2006/metadata/core-properties"
                  xmlns:dc="http://purl.org/dc/elements/1.1/">
                  <dc:title>Docx Novel</dc:title>
                  <dc:creator>Grace Writer</dc:creator>
                </cp:coreProperties>""",
            )
        }
        return file
    }
}
