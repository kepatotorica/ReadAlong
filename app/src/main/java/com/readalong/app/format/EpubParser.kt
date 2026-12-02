package com.readalong.app.format

import com.readalong.app.data.Chapter
import java.io.File
import java.net.URLDecoder
import java.util.zip.ZipEntry
import java.util.zip.ZipFile

/**
 * Reads reflowable EPUB 2/3 books: the OPF package, the spine reading order, the
 * NCX/nav table of contents, and the cover image.
 */
object EpubParser {

    private const val OPS_NS = "http://www.idpf.org/2007/ops"

    private data class ManifestItem(
        val id: String,
        val href: String,
        val path: String,
        val mediaType: String,
        val properties: String,
    )

    fun parse(file: File): ParsedBook {
        ZipFile(file).use { zip ->
            val byName = HashMap<String, ZipEntry>()
            val byLowerName = HashMap<String, ZipEntry>()
            val entries = zip.entries()
            while (entries.hasMoreElements()) {
                val entry = entries.nextElement()
                if (entry.isDirectory) continue
                val name = normalizeEntryName(entry.name)
                byName.putIfAbsent(name, entry)
                byLowerName.putIfAbsent(name.lowercase(), entry)
            }

            val read: (String) -> ByteArray? = { path ->
                val name = normalizeEntryName(path)
                val entry = byName[name] ?: byLowerName[name.lowercase()]
                entry?.let { found ->
                    zip.getInputStream(found).use { input -> input.readBytes() }
                }
            }

            val containerBytes = read("META-INF/container.xml")
                ?: throw BookParseException("This EPUB is missing its container.xml file.")
            val container = runCatching { Markup.parse(containerBytes) }.getOrElse {
                throw BookParseException("This EPUB's container file could not be read.", it)
            }
            val rootfile = Markup.elements(container, "rootfile").firstOrNull()
                ?: throw BookParseException("This EPUB has no package document.")
            val opfPath = rootfile.getAttribute("full-path").takeIf { it.isNotBlank() }
                ?: throw BookParseException("This EPUB has no package document path.")
            val opfDir = opfPath.substringBeforeLast('/', "")

            val opfBytes = read(opfPath)
                ?: throw BookParseException("This EPUB's package document is missing.")
            val opf = runCatching { Markup.parse(opfBytes) }.getOrElse {
                throw BookParseException("This EPUB's package document could not be read.", it)
            }
            val root = opf.documentElement
            val metadata = Markup.elements(root, "metadata").firstOrNull()

            val title = metadata?.let { Markup.firstText(it, "title") }?.takeIf { it.isNotBlank() }
            val author = metadata?.let { Markup.firstText(it, "creator") }?.takeIf { it.isNotBlank() }

            val items = Markup.elements(root, "item").mapNotNull { element ->
                val id = element.getAttribute("id")
                val href = element.getAttribute("href")
                if (id.isBlank() || href.isBlank()) return@mapNotNull null
                ManifestItem(
                    id = id,
                    href = href,
                    path = resolveHref(opfDir, href),
                    mediaType = element.getAttribute("media-type").lowercase(),
                    properties = element.getAttribute("properties"),
                )
            }
            val byId = items.associateBy { it.id }

            val spineElement = Markup.elements(root, "spine").firstOrNull()
            val spineIds = Markup.elements(root, "itemref")
                .mapNotNull { it.getAttribute("idref").takeIf(String::isNotBlank) }
                .ifEmpty {
                    items.filter { isHtml(it) }.map { it.id }
                }

            val tocTitles = readToc(read, spineElement, items, byId)

            val cover = readCover(metadata, items, byId, read)

            val htmlItems = spineIds.mapNotNull(byId::get).filter(::isHtml)
            val singleSpineItem = htmlItems.size == 1
            val chapters = ArrayList<Chapter>()
            var ordinal = 0

            for (item in htmlItems) {
                val bytes = read(item.path) ?: continue
                val blocks = Markup.htmlBlocks(bytes)
                if (singleSpineItem) {
                    val assembled = runCatching {
                        ChapterAssembler.fromParagraphs(blocks, title ?: "Chapter 1")
                    }.getOrNull()
                    if (assembled != null) {
                        chapters += assembled
                        break
                    }
                }
                val heading = blocks.firstOrNull {
                    it.headingLevel in 1..3 && it.text.isNotBlank()
                }?.text
                val paragraphs = blocks.map { it.text }.filter { it.isNotBlank() }.toMutableList()
                if (heading != null) {
                    val index = paragraphs.indexOf(heading)
                    if (index in 0..2) paragraphs.removeAt(index)
                }
                val text = TextNormalizer.normalize(paragraphs.joinToString("\n\n"))
                if (text.count { it.isLetterOrDigit() } < 2) continue
                ordinal++
                chapters += Chapter(
                    title = tocTitles[item.path] ?: heading ?: "Chapter $ordinal",
                    text = text,
                )
            }

            if (chapters.isEmpty()) {
                throw BookParseException("No readable chapters were found in this EPUB.")
            }
            return ParsedBook(
                title = title ?: file.nameWithoutExtension,
                author = author,
                chapters = chapters,
                cover = cover,
            )
        }
    }

    private fun isHtml(item: ManifestItem): Boolean {
        val path = item.path.lowercase()
        return item.mediaType.contains("html") ||
            path.endsWith(".xhtml") || path.endsWith(".html") || path.endsWith(".htm")
    }

    private fun readToc(
        read: (String) -> ByteArray?,
        spine: org.w3c.dom.Element?,
        items: List<ManifestItem>,
        byId: Map<String, ManifestItem>,
    ): Map<String, String> {
        val labels = LinkedHashMap<String, String>()

        val ncxPath = spine?.getAttribute("toc")?.takeIf { it.isNotBlank() }
            ?.let { byId[it]?.path }
            ?: items.firstOrNull { it.mediaType.contains("dtbncx") }?.path
        if (ncxPath != null) {
            val bytes = read(ncxPath)
            if (bytes != null) {
                runCatching {
                    val doc = Markup.parse(bytes)
                    val dir = ncxPath.substringBeforeLast('/', "")
                    for (navPoint in Markup.elements(doc, "navPoint")) {
                        val label = Markup.elements(navPoint, "text").firstOrNull()
                            ?.let { Markup.textOf(it) }
                        val src = Markup.elements(navPoint, "content").firstOrNull()
                            ?.getAttribute("src")
                        if (!label.isNullOrBlank() && !src.isNullOrBlank()) {
                            labels.putIfAbsent(resolveHref(dir, src), label)
                        }
                    }
                }
            }
        }

        val navItem = items.firstOrNull {
            it.properties.split(' ').any { property -> property.equals("nav", true) }
        }
        if (navItem != null) {
            val bytes = read(navItem.path)
            if (bytes != null) {
                runCatching {
                    val doc = Markup.parse(bytes)
                    val navs = Markup.elements(doc, "nav")
                    val toc = navs.firstOrNull { nav ->
                        nav.getAttributeNS(OPS_NS, "type").equals("toc", true)
                    } ?: navs.firstOrNull()
                    if (toc != null) {
                        val dir = navItem.path.substringBeforeLast('/', "")
                        for (link in Markup.elements(toc, "a")) {
                            val href = link.getAttribute("href")
                            val label = Markup.textOf(link)
                            if (href.isNotBlank() && label.isNotBlank()) {
                                labels.putIfAbsent(resolveHref(dir, href), label)
                            }
                        }
                    }
                }
            }
        }
        return labels
    }

    private fun readCover(
        metadata: org.w3c.dom.Element?,
        items: List<ManifestItem>,
        byId: Map<String, ManifestItem>,
        read: (String) -> ByteArray?,
    ): ByteArray? {
        val coverId = metadata?.let { meta ->
            Markup.elements(meta, "meta").firstOrNull {
                it.getAttribute("name").equals("cover", true)
            }?.getAttribute("content")
        }
        val item = coverId?.takeIf { it.isNotBlank() }?.let(byId::get)
            ?: items.firstOrNull {
                it.properties.split(' ').any { property -> property.equals("cover-image", true) }
            }
            ?: items.firstOrNull {
                it.mediaType.startsWith("image/") &&
                    (it.id.contains("cover", true) || it.href.contains("cover", true))
            }
            ?: return null
        if (item.mediaType.contains("svg")) return null
        val bytes = read(item.path) ?: return null
        return bytes.takeIf { it.size in 16..8_000_000 }
    }

    private fun normalizeEntryName(name: String): String =
        name.replace('\\', '/').removePrefix("./").trimStart('/')

    /** Resolves an href against the package directory and drops fragments/queries. */
    fun resolveHref(baseDir: String, href: String): String {
        val raw = href.substringBefore('#').substringBefore('?')
        val decoded = runCatching {
            URLDecoder.decode(raw.replace("+", "%2B"), "UTF-8")
        }.getOrDefault(raw)
        val combined = when {
            decoded.startsWith("/") -> decoded.trimStart('/')
            baseDir.isBlank() -> decoded
            else -> "$baseDir/$decoded"
        }
        val stack = ArrayDeque<String>()
        for (part in combined.replace('\\', '/').split('/')) {
            when (part) {
                "", "." -> Unit
                ".." -> if (stack.isNotEmpty()) stack.removeLast()
                else -> stack.addLast(part)
            }
        }
        return stack.joinToString("/")
    }
}
