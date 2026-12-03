package com.vedalibrary.app.data.importer

import android.content.Context
import android.net.Uri
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.xmlpull.v1.XmlPullParserFactory
import java.util.zip.ZipInputStream
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Импорт .epub без тяжёлых библиотек: epub это zip.
 * Структура: META-INF/container.xml -> OPF (manifest+spine) -> XHTML-файлы в порядке spine.
 * Один spine-файл = одна глава (без нарезки ChapterSplitter). Заголовок главы —
 * первый короткий абзац/заголовок файла ("ГЛАВА 15. ..."), иначе "Глава N".
 * Картинки/шрифты/скрипты игнорируются — импортируется только текст.
 * Если OPF сломан — fallback: все .xhtml/.html по алфавиту.
 */
@Singleton
class EpubImporter @Inject constructor(
    @ApplicationContext private val ctx: Context,
    private val txtImporter: TxtImporter
) {
    companion object {
        private val CHAPTER_RE = Regex("""^(?:глава|лекция|часть|раздел|chapter|lecture|canto|текст|пролог|эпилог|введение|введение)\s+[\d\w\-–.]+.*$""", RegexOption.IGNORE_CASE)
    }

    suspend fun import(uri: Uri, titleHint: String? = null): String = withContext(Dispatchers.IO) {
        val name = titleHint ?: "Импорт EPUB"
        val inp = ctx.contentResolver.openInputStream(uri) ?: throw IllegalStateException("Нет доступа к файлу")
        val entries = inp.use { readZip(it) }
        if (entries.isEmpty()) error("EPUB пустой или повреждён (zip без файлов)")

        val opfPath = findOpfPath(entries)
        val parsed: Pair<List<String>, String?> = if (opfPath != null) parseOpf(entries, opfPath) else (emptyList<String>() to null)
        val docs = parsed.first
        val metaTitle = parsed.second
        val order = docs.ifEmpty { fallbackDocs(entries) }
        if (order.isEmpty()) error("В EPUB не найдены XHTML-файлы с текстом")

        val base = opfPath?.substringBeforeLast('/', "") ?: ""
        val chapters = ArrayList<ParsedChapter>(order.size)
        for (href in order) {
            val path = resolve(base, href)
            val bytes = entries[path] ?: continue
            val raw = extractXhtml(bytes)
            // Абзацы разделены пустой строкой; убираем маркер "## " у заголовков.
            val paras = raw.split("\n\n").map { it.trim().removePrefix("## ").trim() }.filter { it.isNotEmpty() }
            if (paras.isEmpty()) continue
            var title = "Глава ${chapters.size + 1}"
            var body = paras
            val first = paras.first()
            if (first.length <= 80 && (first == first.uppercase() || CHAPTER_RE.matches(first))) {
                title = first
                body = paras.drop(1)
            }
            if (body.isNotEmpty()) {
                // Глава — один цельный блок (без разбивки на стихи/абзацы).
                // Абзацы разделяем одинарным переводом строки (без пустой строки),
                // чтобы межстрочный интервал был как в других книгах.
                chapters += ParsedChapter(title, listOf(body.joinToString("\n")))
            }
        }
        if (chapters.isEmpty()) error("EPUB пустой — нет текстовых параграфов")
        val title = titleHint ?: metaTitle?.takeIf { it.isNotBlank() } ?: name.substringBeforeLast('.', name)
        txtImporter.importParsed(title, chapters, idPrefix = "epub", truncateText = false)
    }

    private fun readZip(inp: java.io.InputStream): Map<String, ByteArray> {
        val map = LinkedHashMap<String, ByteArray>()
        ZipInputStream(inp).use { zin ->
            var e = zin.nextEntry
            while (e != null) {
                if (!e.isDirectory) map[e.name] = zin.readBytes()
                zin.closeEntry()
                e = zin.nextEntry
            }
        }
        return map
    }

    /** container.xml -> full-path к OPF */
    private fun findOpfPath(entries: Map<String, ByteArray>): String? {
        val c = entries["META-INF/container.xml"] ?: return null
        return try {
            val f = XmlPullParserFactory.newInstance().apply { isNamespaceAware = false }
            val p = f.newPullParser().apply { setInput(c.inputStream(), "UTF-8") }
            var ev = p.eventType
            while (ev != org.xmlpull.v1.XmlPullParser.END_DOCUMENT) {
                if (ev == org.xmlpull.v1.XmlPullParser.START_TAG && p.name == "rootfile") {
                    return p.getAttributeValue(null, "full-path")
                }
                ev = p.next()
            }
            null
        } catch (_: Throwable) { null }
    }

    /** OPF -> (список href в порядке spine, dc:title) */
    private fun parseOpf(entries: Map<String, ByteArray>, opfPath: String): Pair<List<String>, String?> {
        val bytes = entries[opfPath] ?: return (emptyList<String>() to null)
        val f = XmlPullParserFactory.newInstance().apply { isNamespaceAware = false }
        val p = f.newPullParser().apply { setInput(bytes.inputStream(), "UTF-8") }
        val idToHref = HashMap<String, String>()
        val order = ArrayList<String>()
        var title: String? = null
        var ev = p.eventType
        while (ev != org.xmlpull.v1.XmlPullParser.END_DOCUMENT) {
            when (ev) {
                org.xmlpull.v1.XmlPullParser.START_TAG -> when (p.name) {
                    "item" -> {
                        val id = p.getAttributeValue(null, "id")
                        val href = p.getAttributeValue(null, "href")
                        if (id != null && href != null) idToHref[id] = href
                    }
                    "itemref" -> {
                        val idref = p.getAttributeValue(null, "idref")
                        val href = idref?.let { idToHref[it] }
                        if (href != null) order += href
                    }
                    "title" -> if (title == null) title = p.nextText()?.trim()
                }
            }
            ev = p.next()
        }
        return (order to title)
    }

    private fun fallbackDocs(entries: Map<String, ByteArray>): List<String> =
        entries.keys.filter { it.endsWith(".xhtml", true) || it.endsWith(".html", true) || it.endsWith(".htm", true) }
            .sorted()

    private fun resolve(base: String, href: String): String {
        val clean = href.substringBefore('#')
        if (base.isEmpty()) return clean
        val parts = (base + "/" + clean).split('/')
        val stack = ArrayDeque<String>()
        for (part in parts) {
            when (part) {
                "", "." -> {}
                ".." -> { if (stack.isNotEmpty()) stack.removeLast() }
                else -> stack.addLast(part)
            }
        }
        return stack.joinToString("/")
    }

    private fun extractXhtml(xml: ByteArray): String {
        val out = StringBuilder(xml.size / 4)
        val f = XmlPullParserFactory.newInstance().apply { isNamespaceAware = false }
        val p = f.newPullParser().apply { setInput(xml.inputStream(), "UTF-8") }
        val para = StringBuilder()
        var skip = 0
        fun flush() {
            val t = para.toString().trim()
            if (t.isNotEmpty()) out.append(t).append("\n\n")
            para.setLength(0)
        }
        fun local() = p.name.substringAfter(':')
        var ev = p.eventType
        while (ev != org.xmlpull.v1.XmlPullParser.END_DOCUMENT) {
            when (ev) {
                org.xmlpull.v1.XmlPullParser.START_TAG -> {
                    val n = local()
                    when (n) {
                        "head", "script", "style", "nav" -> skip++
                        "h1", "h2", "h3", "h4", "h5", "h6" -> {
                            flush()
                            para.append("## ")
                        }
                        "p", "div", "li", "blockquote", "section", "article" -> flush()
                        "br" -> para.append('\n')
                    }
                }
                org.xmlpull.v1.XmlPullParser.END_TAG -> {
                    val n = local()
                    when (n) {
                        "head", "script", "style", "nav" -> if (skip > 0) skip--
                        "h1", "h2", "h3", "h4", "h5", "h6", "p", "div", "li", "blockquote", "section", "article" -> flush()
                    }
                }
                org.xmlpull.v1.XmlPullParser.TEXT -> if (skip == 0) para.append(p.text)
            }
            ev = p.next()
        }
        flush()
        return out.toString().trim()
    }
}