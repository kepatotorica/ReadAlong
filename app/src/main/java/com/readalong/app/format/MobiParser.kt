package com.readalong.app.format

import com.readalong.app.data.Chapter
import java.io.File
import java.nio.charset.Charset

/**
 * Reads Mobipocket (MOBI) books. A MOBI file is a Palm Database holding an HTML
 * document split over 4 KiB records and compressed with either PalmDOC LZ77 or
 * Kindle's HUFF/CDIC codec. Text is handed to the same block machinery as the
 * other markup formats, so headings and paragraphs behave like an EPUB's.
 */
object MobiParser {

    private const val COMPRESSION_NONE = 1
    private const val COMPRESSION_PALMDOC = 2
    private const val COMPRESSION_HUFFCDIC = 0x4448 // 'DH'

    fun parse(file: File): ParsedBook {
        val database = PalmDatabase.read(file.readBytes())
        val record0 = database.records.firstOrNull()
            ?: throw BookParseException("This MOBI file is empty.")
        if (record0.size < 20 || record0.text(16, 4) != "MOBI") {
            throw BookParseException("This is not a MOBI book.")
        }
        val compression = record0.u16(0)
        val textLength = record0.u32(4)
        val textRecordCount = record0.u16(8)
        if (record0.u16(12) != 0) {
            throw BookParseException(
                "This MOBI book is DRM-protected, so its text cannot be read.",
            )
        }
        val headerLength = record0.u32(20)
        if (headerLength < 0x18 || 16 + headerLength > record0.size) {
            throw BookParseException("This MOBI file is damaged.")
        }
        val charset = charsetFor(record0.u32(28))
        val version = record0.u32(36)
        val minVersion = record0.u32(104)
        val firstImage = record0.u32(108)
        val exthFlags = record0.u32(128)
        val trailingFlags = if (headerLength >= 0xE4 && (version >= 5 || minVersion >= 5)) {
            record0.u16(0xF2)
        } else {
            0
        }

        val metadata = if (exthFlags and 0x40L != 0L) {
            readExth(record0, 16 + headerLength.toInt(), charset)
        } else {
            emptyList()
        }
        val updatedTitle = metadata.firstOrNull { it.id == 503 }?.text(charset)
            ?.takeIf { it.isNotBlank() }
        val title = readTitle(record0, charset)
            ?: updatedTitle
            ?: file.nameWithoutExtension
        val author = metadata.firstOrNull { it.id == 100 }?.text(charset)
            ?.takeIf { it.isNotBlank() }

        val huff = if (compression == COMPRESSION_HUFFCDIC) {
            HuffCdicReader(database.records, record0.u32(112), record0.u32(116))
        } else {
            null
        }

        val raw = ByteSink(textLength.toInt().coerceIn(16, 8 shl 20))
        for (index in 1..textRecordCount) {
            val record = database.records.getOrNull(index) ?: break
            val trimmed = trimTrailingData(record, trailingFlags)
            raw.write(
                when (compression) {
                    COMPRESSION_NONE -> trimmed
                    COMPRESSION_PALMDOC -> decompressPalmDoc(trimmed)
                    COMPRESSION_HUFFCDIC -> huff!!.decompress(trimmed)
                    else -> throw BookParseException(
                        "This MOBI book uses a compression method ReadAlong cannot read.",
                    )
                },
            )
        }
        if (raw.size == 0) throw BookParseException("This MOBI book has no readable text.")

        var bytes = raw.toByteArray()
        if (textLength in 1..bytes.size.toLong()) bytes = bytes.copyOf(textLength.toInt())
        var html = decodeText(bytes, charset)
        if (html.startsWith('\uFEFF')) html = html.substring(1)

        val chapters = buildChapters(html, title)
        return ParsedBook(
            title = title,
            author = author,
            chapters = chapters,
            cover = readCover(database, metadata, firstImage),
        )
    }

    private fun buildChapters(html: String, fallbackTitle: String): List<Chapter> {
        val paragraphs = htmlParagraphs(html)
        if (paragraphs.isEmpty()) throw BookParseException("This MOBI book has no readable text.")
        return ChapterAssembler.fromParagraphs(paragraphs, fallbackTitle)
    }

    // -- Record 0 metadata ---------------------------------------------------

    private class ExthRecord(val id: Int, val data: ByteArray) {
        fun text(charset: Charset): String =
            decodeText(data, charset).trim('\u0000', ' ')

        fun number(): Long = if (data.size >= 4) readU32(data, 0) else 0L
    }

    private fun readExth(record0: ByteArray, start: Int, charset: Charset): List<ExthRecord> {
        if (start < 0 || start + 12 > record0.size) return emptyList()
        if (record0.text(start, 4) != "EXTH") return emptyList()
        val count = record0.u32(start + 8)
        val records = ArrayList<ExthRecord>()
        var position = start + 12
        var remaining = count
        while (remaining > 0 && position + 8 <= record0.size) {
            val id = record0.u32(position)
            val length = record0.u32(position + 4)
            if (length < 8 || position.toLong() + length > record0.size) break
            val end = (position + length).toInt()
            records += ExthRecord(id.toInt(), record0.copyOfRange(position + 8, end))
            position = end
            remaining--
        }
        return records
    }

    private fun readTitle(record0: ByteArray, charset: Charset): String? {
        val offset = record0.u32(84)
        val length = record0.u32(88)
        if (length <= 0 || offset < 0 || offset + length > record0.size) return null
        return decodeText(record0.copyOfRange(offset.toInt(), (offset + length).toInt()), charset)
            .trim('\u0000', ' ')
            .takeIf { it.isNotBlank() }
    }

    private fun readCover(
        database: PalmDatabase,
        metadata: List<ExthRecord>,
        firstImage: Long,
    ): ByteArray? {
        if (firstImage == 0xFFFFFFFFL || firstImage < 0) return null
        val offset = metadata.firstOrNull { it.id == 201 }?.number()
            ?: metadata.firstOrNull { it.id == 202 }?.number()
            ?: return null
        val index = firstImage + offset
        if (index !in 1 until database.records.size.toLong()) return null
        return imageBytes(database.records[index.toInt()])
    }

    /** Image records may carry a MOBI header before the image data itself. */
    private fun imageBytes(record: ByteArray): ByteArray? {
        val jpeg = byteArrayOf(0xFF.toByte(), 0xD8.toByte(), 0xFF.toByte())
        val png = byteArrayOf(0x89.toByte(), 0x50, 0x4E, 0x47)
        val gif = "GIF8".toByteArray(Charsets.ISO_8859_1)
        val limit = minOf(record.size - jpeg.size, 31)
        for (start in 0..limit) {
            val matches = record.startsWith(jpeg, start) ||
                record.startsWith(png, start) ||
                record.startsWith(gif, start)
            if (matches) return record.copyOfRange(start, record.size)
        }
        return null
    }

    private fun ByteArray.startsWith(prefix: ByteArray, offset: Int): Boolean {
        if (offset + prefix.size > size) return false
        for (index in prefix.indices) {
            if (this[offset + index] != prefix[index]) return false
        }
        return true
    }

    // -- Text records --------------------------------------------------------

    /**
     * MOBI appends index and multibyte-overlap entries after the compressed
     * text of a record. Their sizes are stored backwards from the end.
     */
    private fun trimTrailingData(data: ByteArray, flags: Int): ByteArray {
        if (flags == 0) return data
        var end = data.size
        var remainingFlags = flags ushr 1
        while (remainingFlags != 0) {
            if (remainingFlags and 1 != 0) {
                val size = trailingEntrySize(data, end)
                if (size <= 0 || size > end) break
                end -= size
            }
            remainingFlags = remainingFlags ushr 1
        }
        if (flags and 1 != 0 && end > 0) {
            end -= (data[end - 1].toInt() and 3) + 1
        }
        return if (end < data.size) data.copyOf(end.coerceAtLeast(0)) else data
    }

    private fun trailingEntrySize(data: ByteArray, end: Int): Int {
        var size = 0
        for (index in maxOf(0, end - 4) until end) {
            val byte = data[index].toInt() and 0xFF
            if (byte and 0x80 != 0) size = 0
            size = (size shl 7) or (byte and 0x7F)
        }
        return size
    }

    private fun decompressPalmDoc(data: ByteArray): ByteArray {
        val output = ByteSink(data.size * 4)
        var index = 0
        while (index < data.size) {
            val byte = data[index++].toInt() and 0xFF
            when {
                byte == 0 || byte in 0x09..0x7F -> output.writeByte(byte)
                byte <= 0x08 -> {
                    val count = minOf(byte, data.size - index)
                    for (offset in 0 until count) {
                        output.writeByte(data[index + offset].toInt() and 0xFF)
                    }
                    index += count
                }
                byte <= 0xBF -> {
                    if (index >= data.size) break
                    val next = data[index++].toInt() and 0xFF
                    val pair = ((byte and 0x3F) shl 8) or next
                    val distance = pair ushr 3
                    val length = (pair and 0x07) + 3
                    if (distance in 1..output.size) output.copyBack(distance, length)
                }
                else -> {
                    output.writeByte(' '.code)
                    output.writeByte(byte xor 0x80)
                }
            }
        }
        return output.toByteArray()
    }

    /**
     * Kindle's Huffman coding: a HUFF record holds a code table and CDIC records
     * hold the phrases the codes expand to.
     */
    private class HuffCdicReader(records: List<ByteArray>, huffOffset: Long, huffCount: Long) {

        private class Phrase(val bytes: ByteArray, val expanded: Boolean)

        private val codeLengths = IntArray(256)
        private val terminals = BooleanArray(256)
        private val entryMaxCodes = LongArray(256)
        private val minCodes = LongArray(33)
        private val maxCodes = LongArray(33)
        private val phrases = ArrayList<Phrase?>()

        init {
            if (huffOffset < 0 || huffOffset > Int.MAX_VALUE) {
                throw BookParseException("This MOBI file is damaged.")
            }
            val first = huffOffset.toInt()
            val count = huffCount.toInt().coerceAtLeast(1)
            val huff = records.getOrNull(first)
                ?: throw BookParseException("This MOBI file is damaged.")
            loadHuff(huff)
            for (index in 1 until count) {
                val cdic = records.getOrNull(first + index) ?: break
                loadCdic(cdic)
            }
            if (phrases.isEmpty()) throw BookParseException("This MOBI file is damaged.")
        }

        private fun loadHuff(huff: ByteArray) {
            if (huff.size < 24 || huff.text(0, 8) != "HUFF\u0000\u0000\u0000\u0018") {
                throw BookParseException("This MOBI file is damaged.")
            }
            val table1 = huff.u32(8).toInt()
            val table2 = huff.u32(12).toInt()
            for (index in 0 until 256) {
                val value = huff.u32(table1 + index * 4)
                val codeLength = (value and 0x1F).toInt()
                if (codeLength !in 1..32) {
                    throw BookParseException("This MOBI file is damaged.")
                }
                val maxCode = (((value ushr 8) + 1) shl (32 - codeLength)) - 1
                codeLengths[index] = codeLength
                terminals[index] = value and 0x80 != 0L
                entryMaxCodes[index] = maxCode and 0xFFFFFFFFL
            }

            val dictionary = LongArray(64) { huff.u32(table2 + it * 4) }
            minCodes[0] = 0
            maxCodes[0] = 0xFFFFFFFFL
            for (length in 1..32) {
                val min = dictionary[(length - 1) * 2]
                minCodes[length] = (min shl (32 - length)) and 0xFFFFFFFFL
                val max = dictionary[(length - 1) * 2 + 1]
                maxCodes[length] = (((max + 1) shl (32 - length)) - 1) and 0xFFFFFFFFL
            }
        }

        private fun loadCdic(cdic: ByteArray) {
            if (cdic.size < 16 || cdic.text(0, 8) != "CDIC\u0000\u0000\u0000\u0010") {
                throw BookParseException("This MOBI file is damaged.")
            }
            val phraseCount = cdic.u32(8)
            val bits = cdic.u32(12).toInt()
            if (bits !in 0..16) throw BookParseException("This MOBI file is damaged.")
            val available = (phraseCount - phrases.size).toInt().coerceAtLeast(0)
            val count = minOf(1 shl bits, available)
            if (count <= 0) return
            if (16 + count * 2 > cdic.size) throw BookParseException("This MOBI file is damaged.")
            for (index in 0 until count) {
                val offset = cdic.u16(16 + index * 2)
                val lengthField = cdic.u16(16 + offset)
                val length = lengthField and 0x7FFF
                val start = 16 + offset + 2
                if (start + length > cdic.size) {
                    throw BookParseException("This MOBI file is damaged.")
                }
                phrases += Phrase(
                    bytes = cdic.copyOfRange(start, start + length),
                    expanded = lengthField and 0x8000 != 0,
                )
            }
        }

        fun decompress(data: ByteArray): ByteArray {
            val padded = ByteArray(data.size + 8)
            data.copyInto(padded)
            val output = ByteSink(data.size * 2 + 16)
            var bitsLeft = data.size * 8
            var position = 0
            var window = readU64(padded, position)
            var available = 32
            while (true) {
                if (available <= 0) {
                    position += 4
                    window = readU64(padded, position)
                    available += 32
                }
                val code = (window ushr available) and 0xFFFFFFFFL
                val slot = (code ushr 24).toInt()
                var codeLength = codeLengths[slot]
                var maxCode = entryMaxCodes[slot]
                if (!terminals[slot]) {
                    while (codeLength < 32 && code < minCodes[codeLength]) codeLength++
                    maxCode = maxCodes[codeLength]
                }
                available -= codeLength
                bitsLeft -= codeLength
                if (bitsLeft < 0) break
                val index = ((maxCode - code) ushr (32 - codeLength)).toInt()
                output.write(phraseAt(index))
            }
            return output.toByteArray()
        }

        private fun phraseAt(index: Int): ByteArray {
            val phrase = phrases.getOrNull(index)
                ?: throw BookParseException("This MOBI file is damaged.")
            if (phrase.expanded) return phrase.bytes
            // Null the entry first: a phrase must not expand into itself.
            phrases[index] = null
            val expanded = decompress(phrase.bytes)
            phrases[index] = Phrase(expanded, true)
            return expanded
        }
    }

    // -- HTML ----------------------------------------------------------------

    private val skipBlocks = Regex("(?is)<(script|style|head)[^>]*>.*?</\\1>")
    private val pageBreaks = Regex("(?i)<mbp:pagebreak[^>]*>")
    private val lineBreaks = Regex("(?i)<br\\s*/?>")
    private val paragraphOpens = Regex("(?i)<p\\b[^>]*>")
    private val blockEnds = Regex("(?i)</(?:p|div|h[1-6]|li|tr|td|blockquote|section|article)>")
    private val headingOpen = Regex("<h([1-6])\\b[^>]*>", RegexOption.IGNORE_CASE)
    private val tags = Regex("<[^>]*>")

    /**
     * MOBI's HTML is usually tag soup that no XML parser accepts, so blocks are
     * split on tag boundaries and headings are read from their opening tag. When
     * a book has no heading tags at all (many MobiPocket originals), its page
     * breaks become the chapters and the first line of each page names it.
     */
    private fun htmlParagraphs(html: String): List<RawParagraph> {
        val cleaned = html.replace(skipBlocks, "")
        val pages = cleaned.split(pageBreaks)
        val pageChapters = pages.size > 1 && !headingOpen.containsMatchIn(cleaned)
        val paragraphs = ArrayList<RawParagraph>()
        var section = 0
        for (page in pages) {
            val blocks = pageParagraphs(page)
            if (blocks.isEmpty()) continue
            if (pageChapters) {
                paragraphs += RawParagraph(chapterTitle(blocks.first().text, section), 1)
                paragraphs += blocks.drop(1)
            } else {
                paragraphs += blocks
            }
            section++
        }
        return paragraphs
    }

    private fun chapterTitle(firstLine: String, section: Int): String =
        firstLine.takeIf { it.length in 1..90 } ?: "Chapter ${section + 1}"

    private fun pageParagraphs(html: String): List<RawParagraph> {
        val prepared = html
            .replace(lineBreaks, " ")
            .replace(paragraphOpens, "</p>")
        val paragraphs = ArrayList<RawParagraph>()
        for (chunk in prepared.split(blockEnds)) {
            val heading = headingOpen.find(chunk)
            val headingPrefix = heading?.let {
                tags.replace(chunk.substring(0, it.range.first), "")
            }
            val level = if (heading != null && headingPrefix?.isBlank() == true) {
                heading.groupValues[1].toIntOrNull() ?: 0
            } else {
                0
            }
            val text = Markup.repairEntities(tags.replace(chunk, " "))
                .replace(Regex("[\\s\\u00A0]+"), " ")
                .trim()
            if (text.isNotEmpty()) paragraphs += RawParagraph(text, level)
        }
        return paragraphs
    }

    // -- Bytes ---------------------------------------------------------------

    private class PalmDatabase(val records: List<ByteArray>) {
        companion object {
            fun read(bytes: ByteArray): PalmDatabase {
                if (bytes.size < 78) throw BookParseException("This MOBI file is damaged.")
                val count = bytes.u16(76)
                if (count <= 0) throw BookParseException("This MOBI file is empty.")
                val listStart = 78
                if (listStart + count * 8 > bytes.size) {
                    throw BookParseException("This MOBI file is damaged.")
                }
                val offsets = LongArray(count) { bytes.u32(listStart + it * 8) }
                val records = ArrayList<ByteArray>(count)
                for (index in 0 until count) {
                    val start = offsets[index]
                    val end = if (index + 1 < count) offsets[index + 1] else bytes.size.toLong()
                    if (start < 0 || end < start || end > bytes.size) {
                        throw BookParseException("This MOBI file is damaged.")
                    }
                    records += bytes.copyOfRange(start.toInt(), end.toInt())
                }
                return PalmDatabase(records)
            }
        }
    }

    private class ByteSink(initialCapacity: Int = 64) {
        private var buffer = ByteArray(initialCapacity.coerceAtLeast(16))
        var size = 0
            private set

        fun writeByte(value: Int) {
            ensure(1)
            buffer[size++] = value.toByte()
        }

        fun write(bytes: ByteArray) {
            ensure(bytes.size)
            bytes.copyInto(buffer, size)
            size += bytes.size
        }

        /** Copies an overlapping LZ77 back-reference within the output. */
        fun copyBack(distance: Int, length: Int) {
            ensure(length)
            var from = size - distance
            var to = size
            repeat(length) {
                buffer[to++] = buffer[from++]
            }
            size = to
        }

        fun toByteArray(): ByteArray = buffer.copyOf(size)

        private fun ensure(extra: Int) {
            if (size + extra <= buffer.size) return
            var capacity = buffer.size * 2
            while (capacity < size + extra) capacity *= 2
            buffer = buffer.copyOf(capacity)
        }
    }

    private fun charsetFor(codepage: Long): Charset = when (codepage.toInt()) {
        65001 -> Charsets.UTF_8
        1252, 0 -> Charset.forName("windows-1252")
        else -> Charsets.UTF_8
    }

    /**
     * Some MOBI files declare UTF-8 but still contain Windows-1252 punctuation
     * from their source, so invalid bytes are decoded as 1252 instead of making
     * the whole book fall back to it.
     */
    private fun decodeText(bytes: ByteArray, charset: Charset): String {
        if (charset != Charsets.UTF_8) return String(bytes, charset)
        val text = StringBuilder(bytes.size)
        var index = 0
        while (index < bytes.size) {
            val first = bytes[index].toInt() and 0xFF
            if (first < 0x80) {
                text.append(first.toChar())
                index++
                continue
            }
            val count = when (first) {
                in 0xC2..0xDF -> 2
                in 0xE0..0xEF -> 3
                in 0xF0..0xF4 -> 4
                else -> 0
            }
            val codePoint = if (count > 0) decodeUtf8(bytes, index, count) else -1
            if (codePoint >= 0) {
                text.appendCodePoint(codePoint)
                index += count
            } else {
                text.append(cp1252Char(first))
                index++
            }
        }
        return text.toString()
    }

    private fun decodeUtf8(bytes: ByteArray, index: Int, count: Int): Int {
        if (index + count > bytes.size) return -1
        var value = (bytes[index].toInt() and 0xFF) and (0x7F shr count)
        for (offset in 1 until count) {
            val next = bytes[index + offset].toInt() and 0xFF
            if (next and 0xC0 != 0x80) return -1
            value = (value shl 6) or (next and 0x3F)
        }
        val minimum = when (count) {
            2 -> 0x80
            3 -> 0x800
            else -> 0x10000
        }
        if (value < minimum || value > 0x10FFFF || value in 0xD800..0xDFFF) return -1
        return value
    }

    private fun cp1252Char(byte: Int): Char =
        if (byte in 0x80..0x9F) cp1252Controls[byte - 0x80] else byte.toChar()

    private val cp1252Controls = charArrayOf(
        '\u20AC', '\uFFFD', '\u201A', '\u0192', '\u201E', '\u2026', '\u2020', '\u2021',
        '\u02C6', '\u2030', '\u0160', '\u2039', '\u0152', '\uFFFD', '\u017D', '\uFFFD',
        '\uFFFD', '\u2018', '\u2019', '\u201C', '\u201D', '\u2022', '\u2013', '\u2014',
        '\u02DC', '\u2122', '\u0161', '\u203A', '\u0153', '\uFFFD', '\u017E', '\u0178',
    )

    private fun ByteArray.u8(offset: Int): Int {
        if (offset !in indices) throw BookParseException("This MOBI file is damaged.")
        return this[offset].toInt() and 0xFF
    }

    private fun ByteArray.u16(offset: Int): Int = (u8(offset) shl 8) or u8(offset + 1)

    private fun ByteArray.u32(offset: Int): Long =
        (u8(offset).toLong() shl 24) or
            (u8(offset + 1).toLong() shl 16) or
            (u8(offset + 2).toLong() shl 8) or
            u8(offset + 3).toLong()

    private fun ByteArray.text(offset: Int, length: Int): String {
        if (offset < 0 || length < 0 || offset + length > size) {
            throw BookParseException("This MOBI file is damaged.")
        }
        return String(this, offset, length, Charsets.ISO_8859_1)
    }

    private fun readU64(bytes: ByteArray, offset: Int): Long {
        var value = 0L
        for (index in 0 until 8) {
            val at = offset + index
            val byte = if (at in bytes.indices) bytes[at].toInt() and 0xFF else 0
            value = (value shl 8) or byte.toLong()
        }
        return value
    }

    private fun readU32(bytes: ByteArray, offset: Int): Long {
        var value = 0L
        for (index in 0 until 4) {
            val at = offset + index
            if (at !in bytes.indices) return 0L
            value = (value shl 8) or (bytes[at].toLong() and 0xFF)
        }
        return value
    }
}
