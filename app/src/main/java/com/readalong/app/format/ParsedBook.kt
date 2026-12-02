package com.readalong.app.format

import com.readalong.app.data.BookFormat
import com.readalong.app.data.Chapter

class BookParseException(message: String, cause: Throwable? = null) : Exception(message, cause)

/** The result of reading one file from disk, before it is stored in the library. */
data class ParsedBook(
    val title: String,
    val author: String?,
    val chapters: List<Chapter>,
    val cover: ByteArray? = null,
    val format: BookFormat = BookFormat.TXT,
)

/** One paragraph with an optional heading level, used while assembling chapters. */
data class RawParagraph(
    val text: String,
    val headingLevel: Int = 0,
)

object TextStats {
    fun wordCount(text: String): Int =
        text.split(Regex("\\s+")).count { token -> token.any(Char::isLetterOrDigit) }
}

object TextNormalizer {

    /**
     * Normalises extracted text so the reader can treat every blank-line separated
     * block as one flowing paragraph. Line wraps inside a paragraph become spaces,
     * which is what reflowable readers do anyway.
     */
    fun normalize(raw: String): String {
        var text = raw.replace("\r\n", "\n").replace('\r', '\n')
        text = text.replace('\u00A0', ' ')
        text = text.replace(Regex("[\\u0000-\\u0008\\u000B\\u000C\\u000E-\\u001F]"), "")
        val paragraphs = text.split(Regex("\\n\\s*\\n"))
        return paragraphs
            .map { paragraph ->
                paragraph
                    .replace(Regex("\\s*\\n\\s*"), " ")
                    .replace(Regex("[ \\t]+"), " ")
                    .trim()
            }
            .filter { it.isNotEmpty() }
            .joinToString("\n\n")
            .let(::splitLongParagraphs)
    }

    /** Keeps every rendered paragraph small enough for a LazyColumn item to stay cheap. */
    fun splitLongParagraphs(text: String, maxChars: Int = 1_200): String {
        if (text.length <= maxChars) return text
        val out = ArrayList<String>()
        for (paragraph in text.split("\n\n")) {
            var remaining = paragraph
            while (remaining.length > maxChars) {
                val window = remaining.substring(0, maxChars)
                var cut = window.lastIndexOfAny(charArrayOf('.', '!', '?', ';', ',', ' '))
                if (cut < maxChars / 3) cut = window.lastIndexOf(' ')
                if (cut <= 0) cut = maxChars
                out += remaining.substring(0, cut).trim()
                remaining = remaining.substring(cut).trim()
            }
            if (remaining.isNotEmpty()) out += remaining
        }
        return out.joinToString("\n\n")
    }
}

object ChapterAssembler {

    private val chapterPattern = Regex(
        "^\\s*(?:chapter|part|book|act|section|canto)\\s+" +
            "(?:[0-9]+|[ivxlcdm]+|[a-z]+)\\b.*$",
        RegexOption.IGNORE_CASE,
    )

    /**
     * Groups paragraphs into chapters. Explicit headings win; otherwise the text is
     * sliced at paragraph boundaries so audiobook mode has natural stopping points.
     */
    fun fromParagraphs(
        paragraphs: List<RawParagraph>,
        fallbackTitle: String,
        chunkChars: Int = 24_000,
    ): List<Chapter> {
        val usable = paragraphs.filter { it.text.isNotBlank() }
        if (usable.isEmpty()) throw BookParseException("No readable text was found in this file.")

        val hasHeadings = usable.count { it.headingLevel in 1..2 } >= 1
        if (!hasHeadings) {
            val joined = usable.joinToString("\n\n") { it.text }
            val chunks = TextChunker.chunk(joined, chunkChars)
            return if (chunks.size <= 1) {
                listOf(Chapter(title = fallbackTitle, text = chunks.first()))
            } else {
                chunks.mapIndexed { index, chunk -> Chapter("Chapter ${index + 1}", chunk) }
            }
        }

        val chapters = ArrayList<Chapter>()
        var title: String? = null
        var buffer = StringBuilder()

        fun flush() {
            val text = buffer.toString().trim()
            buffer = StringBuilder()
            if (text.isNotEmpty()) {
                chapters += Chapter(title = title ?: fallbackTitle, text = text)
            }
            title = null
        }

        for (paragraph in usable) {
            if (paragraph.headingLevel in 1..2) {
                flush()
                title = paragraph.text
            } else {
                if (buffer.isNotEmpty()) buffer.append("\n\n")
                buffer.append(paragraph.text)
            }
        }
        flush()

        if (chapters.isEmpty()) throw BookParseException("No readable text was found in this file.")
        return chapters
    }

    /** Splits already-joined text that has no heading information. */
    fun fromText(text: String, fallbackTitle: String, chunkChars: Int = 24_000): List<Chapter> =
        fromParagraphs(
            paragraphs = text.split(Regex("\\n\\s*\\n")).map { RawParagraph(it.trim()) },
            fallbackTitle = fallbackTitle,
            chunkChars = chunkChars,
        )

    /** True for lines such as "CHAPTER IV", "Part Two", "Book 3". */
    fun isChapterHeading(line: String): Boolean = chapterPattern.matches(line.trim())
}

object TextChunker {
    fun chunk(text: String, maxChars: Int): List<String> {
        if (text.length <= maxChars) return listOf(text)
        val paragraphs = text.split("\n\n").filter { it.isNotBlank() }
        val chunks = ArrayList<String>()
        val current = StringBuilder()
        for (paragraph in paragraphs) {
            if (current.isNotEmpty() && current.length + paragraph.length + 2 > maxChars) {
                chunks += current.toString().trim()
                current.clear()
            }
            if (paragraph.length > maxChars) {
                var remaining = paragraph
                while (remaining.length > maxChars) {
                    val cut = remaining.lastIndexOf(' ', maxChars).takeIf { it > maxChars / 2 }
                        ?: maxChars
                    chunks += remaining.substring(0, cut).trim()
                    remaining = remaining.substring(cut).trim()
                }
                if (remaining.isNotEmpty()) {
                    if (current.isNotEmpty()) {
                        chunks += current.toString().trim()
                        current.clear()
                    }
                    current.append(remaining)
                }
            } else {
                if (current.isNotEmpty()) current.append("\n\n")
                current.append(paragraph)
            }
        }
        if (current.isNotEmpty()) chunks += current.toString().trim()
        return chunks.filter { it.isNotBlank() }
    }
}
