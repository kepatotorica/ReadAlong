package com.readalong.app.format

import android.content.Context
import com.readalong.app.data.BookFormat
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.util.zip.ZipFile

/** Detects the file's format and routes it to the matching parser. */
object BookParser {

    suspend fun parse(
        context: Context,
        file: File,
        extension: String?,
        fallbackTitle: String,
    ): ParsedBook = withContext(Dispatchers.IO) {
        val format = BookFormat.fromExtension(extension.orEmpty()) ?: detectFormat(file)
            ?: throw BookParseException("This file type is not supported.")
        val parsed = when (format) {
            BookFormat.EPUB -> EpubParser.parse(file)
            BookFormat.MOBI -> MobiParser.parse(file)
            BookFormat.PDF -> PdfParser.parse(context, file, fallbackTitle)
            BookFormat.DOCX -> DocxParser.parse(file)
            BookFormat.ODT -> OdtParser.parse(file)
            BookFormat.TXT -> PlainTextParser.parsePlainText(file.readBytes(), fallbackTitle)
            BookFormat.MARKDOWN -> PlainTextParser.parseMarkdown(file.readBytes(), fallbackTitle)
            BookFormat.HTML -> PlainTextParser.parseHtml(file.readBytes(), fallbackTitle)
            BookFormat.FB2 -> Fb2Parser.parse(file)
            BookFormat.RTF -> RtfParser.parse(file, fallbackTitle)
        }
        parsed.copy(format = format)
    }

    private fun detectFormat(file: File): BookFormat? {
        val header = ByteArray(68)
        val read = file.inputStream().use { it.read(header) }
        if (read >= 68 && String(header, 60, 8, Charsets.ISO_8859_1) == "BOOKMOBI") {
            return BookFormat.MOBI
        }
        if (read >= 5 && String(header, 0, 5, Charsets.ISO_8859_1) == "%PDF-") {
            return BookFormat.PDF
        }
        if (read >= 5 && String(header, 0, 5, Charsets.ISO_8859_1) == "{\\rtf") {
            return BookFormat.RTF
        }
        val isZip = read >= 4 &&
            header[0] == 0x50.toByte() && header[1] == 0x4B.toByte() &&
            (header[2] == 0x03.toByte() || header[2] == 0x05.toByte())
        if (isZip) {
            return runCatching {
                ZipFile(file).use { zip ->
                    when {
                        zip.getEntry("META-INF/container.xml") != null -> BookFormat.EPUB
                        zip.getEntry("word/document.xml") != null -> BookFormat.DOCX
                        zip.getEntry("content.xml") != null -> BookFormat.ODT
                        else -> null
                    }
                }
            }.getOrNull()
        }
        val text = runCatching {
            val buffer = ByteArray(4096)
            val count = file.inputStream().use { it.read(buffer) }
            PlainTextParser.decode(if (count > 0) buffer.copyOf(count) else ByteArray(0)).trimStart()
        }.getOrDefault("")
        return when {
            text.startsWith("<?xml") && text.contains("<FictionBook", ignoreCase = true) -> BookFormat.FB2
            text.startsWith("<!doctype html", ignoreCase = true) ||
                text.startsWith("<html", ignoreCase = true) -> BookFormat.HTML
            text.isNotBlank() -> BookFormat.TXT
            else -> null
        }
    }
}
