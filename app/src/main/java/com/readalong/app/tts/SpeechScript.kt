package com.readalong.app.tts

data class SpeechWord(
    val text: String,
    val start: Int,
    val end: Int,
)

data class SpeechSentence(
    val text: String,
    val start: Int,
    val end: Int,
    val firstWord: Int,
    val wordCount: Int,
)

/**
 * Maps a chapter's text to the sentences sent to text-to-speech and to the word
 * ranges the reader highlights. Character offsets always refer to [text], so the
 * highlighted span is exactly the text on screen.
 *
 * Long sentences are split at clause boundaries: keeping every utterance short
 * makes highlighting responsive and lets pause/resume react quickly.
 */
class SpeechScript private constructor(
    val text: String,
    val sentences: List<SpeechSentence>,
    val words: List<SpeechWord>,
) {

    private val sentenceStarts = IntArray(sentences.size) { sentences[it].start }
    private val wordStarts = IntArray(words.size) { words[it].start }

    val isEmpty: Boolean get() = sentences.isEmpty()

    /** Index of the sentence containing [charOffset], clamped to a valid index. */
    fun sentenceAt(charOffset: Int): Int {
        if (sentences.isEmpty()) return 0
        var low = 0
        var high = sentenceStarts.lastIndex
        var result = 0
        while (low <= high) {
            val middle = (low + high) ushr 1
            if (sentenceStarts[middle] <= charOffset) {
                result = middle
                low = middle + 1
            } else {
                high = middle - 1
            }
        }
        return result
    }

    /** Index of the word containing [charOffset], clamped to a valid index. */
    fun wordAt(charOffset: Int): Int {
        if (words.isEmpty()) return -1
        var low = 0
        var high = wordStarts.lastIndex
        var result = 0
        while (low <= high) {
            val middle = (low + high) ushr 1
            if (wordStarts[middle] <= charOffset) {
                result = middle
                low = middle + 1
            } else {
                high = middle - 1
            }
        }
        return result
    }

    /** First and last word indexes spoken by [sentenceIndex], or an empty range. */
    fun wordsOf(sentenceIndex: Int): IntRange {
        val sentence = sentences.getOrNull(sentenceIndex) ?: return IntRange.EMPTY
        return sentence.firstWord until (sentence.firstWord + sentence.wordCount)
    }

    companion object {
        private const val MAX_SENTENCE_CHARS = 280
        private val ABBREVIATIONS = setOf(
            "mr", "mrs", "ms", "dr", "prof", "sr", "jr", "st", "vs", "etc", "fig",
            "no", "vol", "ch", "ca", "approx", "dept", "est", "inc", "ltd", "mt",
            "ft", "jan", "feb", "mar", "apr", "jun", "jul", "aug", "sep", "sept",
            "oct", "nov", "dec", "e.g", "i.e", "u.s", "u.k", "a.m", "p.m", "ph.d",
        )
        private const val CLOSERS = "\"'\u201D\u2019)]}"

        fun build(text: String): SpeechScript {
            val sentences = ArrayList<SpeechSentence>()
            val words = ArrayList<SpeechWord>()
            for (range in splitSentences(text)) {
                val end = range.last + 1
                val tokens = tokenize(text, range.first, end)
                if (tokens.isEmpty()) continue
                val sentenceText = text.substring(range.first, end)
                if (sentenceText.isBlank()) continue
                val firstWord = words.size
                for (token in tokens) {
                    words += SpeechWord(text.substring(token.first, token.last + 1), token.first, token.last + 1)
                }
                sentences += SpeechSentence(
                    text = sentenceText,
                    start = range.first,
                    end = end,
                    firstWord = firstWord,
                    wordCount = tokens.size,
                )
            }
            return SpeechScript(text, sentences, words)
        }

        private fun splitSentences(text: String): List<IntRange> {
            val raw = ArrayList<IntRange>()
            var start = 0
            var index = 0

            fun emit(endExclusive: Int) {
                trimmedRange(text, start, endExclusive)?.let { raw += it }
                start = endExclusive
            }

            while (index < text.length) {
                val char = text[index]
                if (char == '\n') {
                    var next = index
                    while (next < text.length && text[next] == '\n') next++
                    if (next - index >= 2) {
                        emit(index)
                        start = next
                        index = next
                        continue
                    }
                    index = next
                    continue
                }
                if (char == '.' || char == '!' || char == '?' || char == '\u2026') {
                    var after = index + 1
                    while (after < text.length && text[after] in CLOSERS) after++
                    var nextContent = after
                    while (nextContent < text.length && text[nextContent] == ' ') nextContent++
                    val following = text.getOrNull(nextContent)
                    val digitAfter = following != null && following.isDigit()
                    val previousIsDigit = index > 0 && text[index - 1].isDigit()
                    val sentenceBreak = following == null || following == '\n' ||
                        following.isUpperCase() || (digitAfter && !previousIsDigit) ||
                        following == '"' || following == '\u201C' || following == '\u2018' ||
                        following == '\'' || following == '('
                    val abbreviation = char == '.' && isAbbreviation(text, index)
                    if (sentenceBreak && !abbreviation) {
                        emit(after)
                        start = nextContent
                        index = nextContent
                        continue
                    }
                    index = after
                    continue
                }
                index++
            }
            emit(text.length)

            val result = ArrayList<IntRange>(raw.size)
            for (range in raw) {
                var from = range.first
                val end = range.last + 1
                while (end - from > MAX_SENTENCE_CHARS) {
                    val limit = from + MAX_SENTENCE_CHARS
                    var cut = text.lastIndexOf(' ', limit - 1)
                    if (cut < from + 60) cut = text.lastIndexOf(',', limit - 1)
                    if (cut < from + 60) cut = limit
                    trimmedRange(text, from, cut)?.let { result += it }
                    from = cut
                    while (from < end && text[from].isWhitespace()) from++
                }
                trimmedRange(text, from, end)?.let { result += it }
            }
            return result
        }

        private fun trimmedRange(text: String, from: Int, to: Int): IntRange? {
            var start = from
            while (start < to && text[start].isWhitespace()) start++
            var end = to
            while (end > start && text[end - 1].isWhitespace()) end--
            return if (end > start) start until end else null
        }

        private fun isAbbreviation(text: String, periodIndex: Int): Boolean {
            var start = periodIndex
            while (start > 0 && (text[start - 1].isLetter() || text[start - 1] == '.')) start--
            val token = text.substring(start, periodIndex).lowercase().trimEnd('.')
            if (token.isEmpty()) return false
            if (token.contains('.')) return token in ABBREVIATIONS
            if (token in ABBREVIATIONS) return true
            return token.length == 1 && token[0].isLetter()
        }

        private fun tokenize(text: String, from: Int, to: Int): List<IntRange> {
            val tokens = ArrayList<IntRange>()
            var index = from
            while (index < to) {
                if (text[index].isLetterOrDigit()) {
                    val start = index
                    index++
                    while (index < to && (
                            text[index].isLetterOrDigit() ||
                                text[index] == '\'' || text[index] == '\u2019' ||
                                text[index] == '-' || text[index] == '_'
                            )
                    ) {
                        index++
                    }
                    var end = index
                    while (end > start && !text[end - 1].isLetterOrDigit()) end--
                    if (end > start) tokens += start until end
                    index = end.coerceAtLeast(start + 1)
                } else {
                    index++
                }
            }
            return tokens
        }
    }
}
