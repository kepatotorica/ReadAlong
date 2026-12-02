package com.readalong.app.format

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Color
import android.graphics.pdf.PdfRenderer
import android.os.ParcelFileDescriptor
import com.readalong.app.data.Chapter
import com.tom_roush.pdfbox.android.PDFBoxResourceLoader
import com.tom_roush.pdfbox.pdmodel.PDDocument
import com.tom_roush.pdfbox.text.PDFTextStripper
import java.io.ByteArrayOutputStream
import java.io.File

/**
 * PDFs keep their page boundaries as chapters, which gives audiobook mode a clear
 * "page 12" position. Text comes from the PDF text layer; scanned image-only PDFs
 * have no text and are reported instead of silently becoming blank pages.
 */
object PdfParser {

    fun parse(context: Context, file: File, fallbackTitle: String): ParsedBook {
        PDFBoxResourceLoader.init(context.applicationContext)
        val document = try {
            PDDocument.load(file)
        } catch (error: Exception) {
            throw BookParseException(
                "This PDF could not be opened. It may be damaged or password protected.",
                error,
            )
        }
        document.use {
            if (it.isEncrypted) {
                throw BookParseException("Password-protected PDFs are not supported yet.")
            }
            val chapters = ArrayList<Chapter>()
            val pageCount = it.numberOfPages
            for (page in 1..pageCount) {
                val stripper = PDFTextStripper().apply {
                    startPage = page
                    endPage = page
                    sortByPosition = true
                }
                val raw = runCatching { stripper.getText(it) }.getOrDefault("")
                val text = TextNormalizer.normalize(raw)
                if (text.count { char -> char.isLetterOrDigit() } >= 2) {
                    chapters += Chapter("Page $page", text)
                }
            }
            if (chapters.isEmpty()) {
                throw BookParseException(
                    "This PDF has no text layer. Scanned PDFs need OCR before they can be read aloud.",
                )
            }
            val info = it.documentInformation
            val title = info?.title?.takeIf { value -> value.isNotBlank() && value.length < 160 }
                ?: fallbackTitle
            val author = info?.author?.takeIf { value -> value.isNotBlank() }
            return ParsedBook(
                title = title,
                author = author,
                chapters = chapters,
                cover = renderFirstPage(file),
            )
        }
    }

    private fun renderFirstPage(file: File): ByteArray? = runCatching {
        val descriptor = ParcelFileDescriptor.open(file, ParcelFileDescriptor.MODE_READ_ONLY)
        descriptor.use { parcel ->
            PdfRenderer(parcel).use { renderer ->
                if (renderer.pageCount == 0) return@use null
                renderer.openPage(0).use { page ->
                    val width = 600
                    val height = (width.toFloat() * page.height / page.width)
                        .toInt()
                        .coerceIn(1, 4000)
                    val bitmap = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
                    try {
                        bitmap.eraseColor(Color.WHITE)
                        page.render(bitmap, null, null, PdfRenderer.Page.RENDER_MODE_FOR_DISPLAY)
                        val output = ByteArrayOutputStream()
                        bitmap.compress(Bitmap.CompressFormat.JPEG, 82, output)
                        output.toByteArray()
                    } finally {
                        bitmap.recycle()
                    }
                }
            }
        }
    }.getOrNull()
}
