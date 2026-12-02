package com.readalong.app.format

import com.readalong.app.data.Chapter
import java.nio.ByteBuffer
import java.nio.charset.CharacterCodingException
import java.nio.charset.Charset

object PlainTextParser {

    fun decode(bytes: ByteArray): String {
        if (bytes.size >= 3 &&
            bytes[0] == 0xEF.toByte() && bytes[1] == 0xBB.toByte() && bytes[2] == 0xBF.toByte()
        ) {
            return String(bytes, 3, bytes.size - 3, Charsets.UTF_8)
        }
        if (bytes.size >= 2 && bytes[0] == 0xFF.toByte() && bytes[1] == 0xFE.toByte()) {
            return String(bytes, 2, bytes.size - 2, Charsets.UTF_16LE)
        }
        if (bytes.size >= 2 && bytes[0] == 0xFE.toByte() && bytes[1] == 0xFF.toByte()) {
            return String(bytes, 2, bytes.size - 2, Charsets.UTF_16BE)
        }
        return try {
            Charsets.UTF_8.newDecoder().decode(ByteBuffer.wrap(bytes)).toString()
        } catch (error: CharacterCodingException) {
            String(bytes, Charset.forName("windows-1252"))
        }
    }

    fun parsePlainText(bytes: ByteArray, fallbackTitle: String): ParsedBook {
        val raw = decode(bytes).replace("\r\n", "\n").replace('\r', '\n')
        return ParsedBook(
            title = fallbackTitle,
            author = null,
            chapters = splitPlainText(raw, fallbackTitle),
        )
    }

    /**
     * Splits on chapter headings ("Chapter IV", "Part Two") when the file has them,
     * otherwise slices into large paragraph-aligned chapters.
     */
    fun splitPlainText(raw: String, fallbackTitle: String): List<Chapter> {
        val lines = raw.split('\n')
        val headingIndexes = ArrayList<Int>()
        for (index in lines.indices) {
            val line = lines[index].trim()
            if (line.length in 1..80 && ChapterAssembler.isChapterHeading(line)) {
                val previousBlank = index == 0 || lines[index - 1].isBlank()
                if (previousBlank || index == 0) headingIndexes += index
            }
        }

        if (headingIndexes.size >= 2) {
            val chapters = ArrayList<Chapter>()
            val prefaceEnd = headingIndexes.first()
            val preface = lines.subList(0, prefaceEnd).joinToString("\n")
            val prefaceText = TextNormalizer.normalize(preface)
            if (prefaceText.isNotBlank()) chapters += Chapter(fallbackTitle, prefaceText)

            for ((position, start) in headingIndexes.withIndex()) {
                val end = headingIndexes.getOrNull(position + 1) ?: lines.size
                val title = lines[start].trim()
                val body = lines.subList(start + 1, end).joinToString("\n")
                val text = TextNormalizer.normalize(body)
                if (text.isNotBlank()) chapters += Chapter(title, text)
            }
            if (chapters.isNotEmpty()) return chapters
        }

        val normalized = TextNormalizer.normalize(raw)
        if (normalized.isBlank()) throw BookParseException("This file has no readable text.")
        val chunks = TextChunker.chunk(normalized, 30_000)
        return if (chunks.size == 1) {
            listOf(Chapter(fallbackTitle, chunks.first()))
        } else {
            chunks.mapIndexed { index, chunk -> Chapter("Chapter ${index + 1}", chunk) }
        }
    }

    fun parseMarkdown(bytes: ByteArray, fallbackTitle: String): ParsedBook {
        val raw = decode(bytes).replace("\r\n", "\n").replace('\r', '\n')
        val blocks = ArrayList<RawParagraph>()
        var currentHeading: String? = null
        var buffer = StringBuilder()
        var inFence = false

        fun flushBody(level: Int) {
            val text = buffer.toString().trim()
            buffer = StringBuilder()
            if (text.isNotEmpty()) blocks += RawParagraph(text, level)
        }

        for (line in raw.split('\n')) {
            val trimmed = line.trim()
            if (trimmed.startsWith("```")) {
                inFence = !inFence
                continue
            }
            if (inFence) {
                if (trimmed.isNotEmpty()) buffer.appendLine(trimmed)
                continue
            }
            val headingMatch = Regex("^(#{1,3})\\s+(.*)$").find(trimmed)
            if (headingMatch != null) {
                flushBody(0)
                val title = stripInline(headingMatch.groupValues[2]).trim()
                currentHeading = title.ifBlank { null }
                if (title.isNotBlank()) blocks += RawParagraph(title, headingMatch.groupValues[1].length)
                continue
            }
            if (trimmed.isEmpty()) {
                flushBody(0)
                continue
            }
            if (ChapterAssembler.isChapterHeading(trimmed) && buffer.isBlank()) {
                blocks += RawParagraph(trimmed, 1)
                continue
            }
            val cleaned = stripInline(trimmed)
            if (cleaned.isNotBlank()) buffer.appendLine(cleaned)
        }
        flushBody(0)

        val title = blocks.firstOrNull { it.headingLevel == 1 }?.text ?: fallbackTitle
        return ParsedBook(
            title = title,
            author = null,
            chapters = ChapterAssembler.fromParagraphs(blocks, fallbackTitle),
        )
    }

    fun parseHtml(bytes: ByteArray, fallbackTitle: String): ParsedBook {
        val blocks = Markup.htmlBlocks(bytes)
        val title = Markup.htmlHeading(bytes)?.takeIf { it.length < 120 } ?: fallbackTitle
        return ParsedBook(
            title = title,
            author = null,
            chapters = ChapterAssembler.fromParagraphs(blocks, fallbackTitle),
        )
    }

    private fun stripInline(line: String): String = line
        .replace(Regex("!\\[[^\\]]*]\\([^)]*\\)"), "")
        .replace(Regex("\\[([^\\]]+)]\\([^)]*\\)"), "$1")
        .replace(Regex("`([^`]*)`"), "$1")
        .replace(Regex("(\\*\\*|__)(.*?)\\1"), "$2")
        .replace(Regex("(\\*|_)(.*?)\\1"), "$2")
        .replace(Regex("^\\s*>\\s?"), "")
        .replace(Regex("^\\s*[-*+]\\s+"), "")
        .replace(Regex("^\\s*\\d+[.)]\\s+"), "")
        .replace(Regex("<[^>]+>"), "")
        .trim()
}
