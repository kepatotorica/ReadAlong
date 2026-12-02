package com.readalong.app.format

import com.readalong.app.data.Chapter
import java.io.File

/**
 * Minimal RTF reader: strips formatting groups and control words but keeps
 * paragraph breaks, tabs, unicode escapes and Windows-1252 characters. It is
 * intentionally forgiving rather than a complete RTF implementation.
 */
object RtfParser {

    private val skippedDestinations = setOf(
        "fonttbl", "colortbl", "stylesheet", "info", "pict", "object", "header",
        "footer", "footnote", "annotation", "fldinst", "listtable", "listoverridetable",
        "rsidtbl", "generator", "xmlnstbl", "themedata", "colorschememapping",
    )

    fun parse(file: File, fallbackTitle: String): ParsedBook {
        val text = toText(PlainTextParser.decode(file.readBytes()))
        val normalized = TextNormalizer.normalize(text)
        if (normalized.isBlank()) throw BookParseException("This RTF has no readable text.")
        val chapters: List<Chapter> = ChapterAssembler.fromText(normalized, fallbackTitle)
        return ParsedBook(title = fallbackTitle, author = null, chapters = chapters)
    }

    fun toText(source: String): String {
        val stripped = stripSkippedGroups(source)
        val out = StringBuilder()
        var index = 0
        while (index < stripped.length) {
            val char = stripped[index]
            when {
                char == '{' || char == '}' -> index++
                char == '\r' || char == '\n' -> index++
                char == '\\' -> {
                    index++
                    if (index >= stripped.length) break
                    val next = stripped[index]
                    if (!next.isLetter()) {
                        when (next) {
                            '\\', '{', '}' -> out.append(next)
                            '\'' -> {
                                val hex = stripped.substring(
                                    index + 1,
                                    (index + 3).coerceAtMost(stripped.length),
                                )
                                index += 2
                                val value = hex.toIntOrNull(16)
                                if (value != null) out.append(cp1252(value))
                            }

                            '~' -> out.append(' ')
                            '_' -> out.append('\u2011')
                            '-' -> Unit
                            '\n', '\r' -> Unit
                        }
                        index++
                        continue
                    }
                    val start = index
                    while (index < stripped.length && stripped[index].isLetter()) index++
                    val word = stripped.substring(start, index)
                    var sign = 1
                    if (index < stripped.length && stripped[index] == '-') {
                        sign = -1
                        index++
                    }
                    var number = 0
                    var hasNumber = false
                    while (index < stripped.length && stripped[index].isDigit()) {
                        hasNumber = true
                        number = number * 10 + (stripped[index] - '0')
                        index++
                    }
                    if (index < stripped.length && stripped[index] == ' ') index++
                    val parameter = if (hasNumber) sign * number else null

                    when (word) {
                        "par", "line", "sect", "page" -> out.append("\n\n")
                        "tab" -> out.append(' ')
                        "emdash" -> out.append('\u2014')
                        "endash" -> out.append('\u2013')
                        "lquote" -> out.append('\u2018')
                        "rquote" -> out.append('\u2019')
                        "ldblquote" -> out.append('\u201C')
                        "rdblquote" -> out.append('\u201D')
                        "bullet" -> out.append('\u2022')
                        "u" -> {
                            val value = parameter ?: 0
                            val code = if (value < 0) value + 65536 else value
                            if (Character.isValidCodePoint(code)) {
                                out.appendCodePoint(code)
                            }
                            // The optional \uc fallback character directly after \uN.
                            if (index < stripped.length && stripped[index] == '?') index++
                        }
                    }
                }

                else -> {
                    out.append(char)
                    index++
                }
            }
        }
        return out.toString()
    }

    private fun stripSkippedGroups(source: String): String {
        val out = StringBuilder()
        var index = 0
        while (index < source.length) {
            if (source[index] == '{') {
                var cursor = index + 1
                while (cursor < source.length && source[cursor].isWhitespace()) cursor++
                var ignorable = false
                if (cursor + 1 < source.length && source[cursor] == '\\' && source[cursor + 1] == '*') {
                    ignorable = true
                    cursor += 2
                    while (cursor < source.length && source[cursor] == ' ') cursor++
                }
                if (cursor < source.length && source[cursor] == '\\') {
                    val nameStart = cursor + 1
                    var nameEnd = nameStart
                    while (nameEnd < source.length && source[nameEnd].isLetter()) nameEnd++
                    val name = source.substring(nameStart, nameEnd).lowercase()
                    if (ignorable || name in skippedDestinations) {
                        index = skipBalancedGroup(source, index)
                        continue
                    }
                }
            }
            out.append(source[index])
            index++
        }
        return out.toString()
    }

    private fun skipBalancedGroup(source: String, start: Int): Int {
        var depth = 0
        var index = start
        while (index < source.length) {
            val char = source[index]
            if (char == '\\') {
                index += 2
                continue
            }
            if (char == '{') depth++
            if (char == '}') {
                depth--
                if (depth == 0) return index + 1
            }
            index++
        }
        return source.length
    }

    private val cp1252Table = mapOf(
        0x80 to '\u20AC', 0x82 to '\u201A', 0x83 to '\u0192', 0x84 to '\u201E',
        0x85 to '\u2026', 0x86 to '\u2020', 0x87 to '\u2021', 0x88 to '\u02C6',
        0x89 to '\u2030', 0x8A to '\u0160', 0x8B to '\u2039', 0x8C to '\u0152',
        0x8E to '\u017D', 0x91 to '\u2018', 0x92 to '\u2019', 0x93 to '\u201C',
        0x94 to '\u201D', 0x95 to '\u2022', 0x96 to '\u2013', 0x97 to '\u2014',
        0x98 to '\u02DC', 0x99 to '\u2122', 0x9A to '\u0161', 0x9B to '\u203A',
        0x9C to '\u0153', 0x9E to '\u017E', 0x9F to '\u0178',
    )

    private fun cp1252(value: Int): Char =
        cp1252Table[value] ?: value.toChar()
}
