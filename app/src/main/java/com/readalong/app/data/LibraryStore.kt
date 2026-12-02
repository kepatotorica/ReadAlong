package com.readalong.app.data

import android.content.Context
import android.net.Uri
import android.provider.OpenableColumns
import com.readalong.app.format.BookParser
import com.readalong.app.format.TextStats
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.json.Json
import java.io.File
import java.util.UUID

data class ImportProgress(
    val index: Int,
    val total: Int,
    val currentTitle: String,
)

data class ImportSummary(
    val imported: Int,
    val failures: List<String>,
)

/**
 * Owns imported book files. Everything stays in app-private storage:
 * `<files>/library/<id>.<ext>` for the original, `<id>.json` for extracted
 * chapters, and `<id>.cover.jpg` for the cover.
 */
class LibraryStore(context: Context) {

    private val appContext = context.applicationContext
    private val contentResolver = appContext.contentResolver
    private val root = File(appContext.filesDir, "library")
    private val indexFile = File(root, "index.json")
    private val json = Json {
        ignoreUnknownKeys = true
        encodeDefaults = true
    }
    private val mutex = Mutex()
    // Imports are owned by the repository, not the screen that started them.
    private val importScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    private val _books = MutableStateFlow(readIndex())
    val books: StateFlow<List<Book>> = _books.asStateFlow()

    private val _importProgress = MutableStateFlow<ImportProgress?>(null)
    val importProgress: StateFlow<ImportProgress?> = _importProgress.asStateFlow()

    private var cachedId: String? = null
    private var cachedContent: BookContent? = null

    /** Starts an import that keeps running if the caller goes away; await the result. */
    fun importInBackground(uris: List<Uri>) = importScope.async { import(uris) }

    suspend fun import(uris: List<Uri>): ImportSummary = withContext(Dispatchers.IO) {
        if (uris.isEmpty()) return@withContext ImportSummary(0, emptyList())
        try {
            mutex.withLock {
            root.mkdirs()
            val failures = ArrayList<String>()
            var imported = 0
            val books = _books.value.toMutableList()

            for ((position, uri) in uris.withIndex()) {
                val displayName = displayName(uri) ?: "Book ${position + 1}"
                _importProgress.value = ImportProgress(
                    index = position + 1,
                    total = uris.size,
                    currentTitle = displayName,
                )
                val extension = extensionFor(uri, displayName)
                val temporary = File(root, "incoming-${UUID.randomUUID()}.${extension.ifBlank { "bin" }}")
                try {
                    val input = contentResolver.openInputStream(uri)
                        ?: throw IllegalStateException("The file could not be opened.")
                    input.use { source ->
                        temporary.outputStream().use { target -> source.copyTo(target) }
                    }
                    if (temporary.length() == 0L) {
                        throw IllegalStateException("The file is empty.")
                    }
                    val fallbackTitle = displayName.substringBeforeLast('.')
                        .replace('_', ' ')
                        .trim()
                        .ifBlank { "Untitled" }
                    val parsed = BookParser.parse(
                        context = appContext,
                        file = temporary,
                        extension = extension,
                        fallbackTitle = fallbackTitle,
                    )
                    val chapters = parsed.chapters.filter { it.text.isNotBlank() }
                    if (chapters.isEmpty()) {
                        throw IllegalStateException("No readable text was found.")
                    }
                    val id = UUID.randomUUID().toString()
                    val format = parsed.format
                    val suffix = extension.ifBlank { format.extensions.first() }
                    val fileName = "$id.$suffix"
                    val destination = File(root, fileName)
                    if (!temporary.renameTo(destination)) {
                        temporary.copyTo(destination, overwrite = true)
                        temporary.delete()
                    }

                    var coverName: String? = null
                    val cover = parsed.cover
                    if (cover != null && cover.isNotEmpty()) {
                        val coverFile = File(root, "$id.cover.jpg")
                        runCatching { coverFile.writeBytes(cover) }
                            .onSuccess { coverName = coverFile.name }
                    }

                    val content = BookContent(chapters)
                    File(root, "$id.json").writeText(
                        json.encodeToString(BookContent.serializer(), content),
                    )

                    books += Book(
                        id = id,
                        title = parsed.title.trim().take(200).ifBlank { fallbackTitle },
                        author = parsed.author?.trim()?.take(160)?.takeIf { it.isNotBlank() },
                        format = format,
                        fileName = fileName,
                        coverFileName = coverName,
                        addedAt = System.currentTimeMillis(),
                        wordCount = chapters.sumOf { TextStats.wordCount(it.text) },
                        chapterCount = chapters.size,
                    )
                    imported++
                } catch (error: Exception) {
                    temporary.delete()
                    failures += "$displayName: ${error.message ?: "could not be read"}"
                }
            }

            _books.value = books.sortedByDescending { it.addedAt }
            writeIndex(_books.value)
            ImportSummary(imported, failures)
            }
        } finally {
            _importProgress.value = null
        }
    }

    suspend fun contentFor(book: Book): BookContent = withContext(Dispatchers.IO) {
        cachedId?.let { id ->
            if (id == book.id) cachedContent?.let { return@withContext it }
        }
        val file = File(root, "${book.id}.json")
        if (!file.isFile) throw IllegalStateException("This book's text is missing.")
        val content = runCatching {
            json.decodeFromString(BookContent.serializer(), file.readText())
        }.getOrElse {
            throw IllegalStateException("This book could not be opened. Import it again.", it)
        }
        cachedId = book.id
        cachedContent = content
        content
    }

    suspend fun delete(book: Book) = withContext(Dispatchers.IO) {
        mutex.withLock {
            File(root, book.fileName).delete()
            File(root, "${book.id}.json").delete()
            book.coverFileName?.let { File(root, it).delete() }
            if (cachedId == book.id) {
                cachedId = null
                cachedContent = null
            }
            _books.value = _books.value.filterNot { it.id == book.id }
            writeIndex(_books.value)
        }
    }

    fun coverFile(book: Book): File? {
        val name = book.coverFileName ?: return null
        return File(root, name).takeIf { it.isFile }
    }

    fun fileFor(book: Book): File = File(root, book.fileName)

    private fun readIndex(): List<Book> {
        if (!indexFile.isFile) return emptyList()
        return runCatching {
            json.decodeFromString(ListSerializer(Book.serializer()), indexFile.readText())
        }.getOrDefault(emptyList())
    }

    private fun writeIndex(books: List<Book>) {
        runCatching {
            root.mkdirs()
            val temporary = File(root, "index.json.tmp")
            temporary.writeText(json.encodeToString(ListSerializer(Book.serializer()), books))
            if (!temporary.renameTo(indexFile)) {
                temporary.copyTo(indexFile, overwrite = true)
                temporary.delete()
            }
        }
    }

    private fun displayName(uri: Uri): String? {
        runCatching {
            contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)
                ?.use { cursor ->
                    if (cursor.moveToFirst()) {
                        val index = cursor.getColumnIndex(OpenableColumns.DISPLAY_NAME)
                        if (index >= 0) {
                            val value = cursor.getString(index)
                            if (!value.isNullOrBlank()) return value
                        }
                    }
                }
        }
        return uri.lastPathSegment?.substringAfterLast('/')?.takeIf { it.isNotBlank() }
    }

    private fun extensionFor(uri: Uri, displayName: String): String {
        val fromName = displayName.substringAfterLast('.', "").lowercase()
        if (fromName.isNotBlank() && BookFormat.fromExtension(fromName) != null) return fromName
        val mime = runCatching { contentResolver.getType(uri) }.getOrNull()?.lowercase()
        return when (mime) {
            "application/epub+zip" -> "epub"
            "application/x-mobipocket-ebook", "application/mobipocket" -> "mobi"
            "application/pdf" -> "pdf"
            "application/vnd.openxmlformats-officedocument.wordprocessingml.document" -> "docx"
            "application/vnd.oasis.opendocument.text" -> "odt"
            "text/markdown", "text/x-markdown" -> "md"
            "text/html" -> "html"
            "application/x-fictionbook+xml", "application/fb2" -> "fb2"
            "application/rtf", "text/rtf" -> "rtf"
            "text/plain" -> if (fromName == "md") "md" else "txt"
            else -> fromName
        }
    }
}
