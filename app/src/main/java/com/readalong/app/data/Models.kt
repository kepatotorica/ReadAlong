package com.readalong.app.data

import kotlinx.serialization.Serializable

/**
 * A reading format ReadAlong can open. [extensions] is matched case-insensitively
 * against the picked file's name.
 */
@Serializable
enum class BookFormat(
    val label: String,
    val extensions: List<String>,
) {
    EPUB("EPUB", listOf("epub")),
    MOBI("MOBI", listOf("mobi", "prc")),
    PDF("PDF", listOf("pdf")),
    DOCX("DOCX", listOf("docx")),
    ODT("ODT", listOf("odt")),
    TXT("Text", listOf("txt")),
    MARKDOWN("Markdown", listOf("md", "markdown")),
    HTML("HTML", listOf("html", "htm", "xhtml")),
    FB2("FictionBook", listOf("fb2")),
    RTF("RTF", listOf("rtf")),
    ;

    companion object {
        fun fromExtension(extension: String): BookFormat? {
            val wanted = extension.lowercase().removePrefix(".")
            return entries.firstOrNull { wanted in it.extensions }
        }
    }
}

@Serializable
data class Book(
    val id: String,
    val title: String,
    val author: String? = null,
    val format: BookFormat,
    /** File name inside the app's library directory. */
    val fileName: String,
    val coverFileName: String? = null,
    val addedAt: Long,
    val wordCount: Int,
    val chapterCount: Int,
)

@Serializable
data class Chapter(
    val title: String,
    val text: String,
)

@Serializable
data class BookContent(
    val chapters: List<Chapter>,
)

@Serializable
data class ReadingProgress(
    val chapter: Int = 0,
    val sentence: Int = 0,
    val updatedAt: Long = 0L,
)

@Serializable
enum class ReaderTheme {
    PAPER,
    SEPIA,
    NIGHT,
    SLATE,
}

@Serializable
enum class ReaderFont {
    SERIF,
    SANS,
}

data class ReadingPreferences(
    val fontSizeSp: Int = 19,
    val lineHeight: Float = 1.55f,
    val font: ReaderFont = ReaderFont.SERIF,
    val theme: ReaderTheme = ReaderTheme.PAPER,
    val keepScreenOn: Boolean = true,
    /** Keep the sentence being read in the middle of the screen. */
    val followReading: Boolean = true,
)

data class SpeechPreferences(
    /** null means the device's text-to-speech engine. */
    val modelId: String? = null,
    val systemVoice: String? = null,
    val neuralVoice: String? = null,
    val speed: Float = 1f,
)
