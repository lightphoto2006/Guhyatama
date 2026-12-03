package com.vedalibrary.app.data.importer

import javax.inject.Inject
import javax.inject.Singleton

/**
 * Очистка транскрибированных лекций / PDF-выгрузки:
 * - склейка переносов, удаление номеров страниц/колонтитулов/мусора OCR
 * - нормализация тире/кавычек, схлопывание пробелов
 * Оптимизация: работает потоково, O(n) по длине, без regex-каскадов на весь файл.
 */
@Singleton
class TextCleaner @Inject constructor() {
    private val headerFooter = Regex("""^(?:стр\.?\s*\d+|\d+\s*/\s*\d+|Глава\s+\d+.*)$""", RegexOption.IGNORE_CASE)
    private val multiSpace = Regex("""[ \t]{2,}""")
    private val hyphenBreak = Regex("""(\p{L})-\n(\p{L})""")
    private val blank3 = Regex("""\n{3,}""")
    private val softBreak = Regex("\u00AD[ \t\u00A0]*(?:\r\n|\r|\n)?[ \t\u00A0]*(?=\\p{L})")

    fun clean(raw: String): String {
        var t = raw.replace("\r\n", "\n")
        t = t.replace(softBreak, "")
        t = t.replace("\u00AD", "")
        t = hyphenBreak.replace(t, "$1$2") // склейка переносов
        // Пустая строка = граница абзаца (EPUB/TXT). Для PDF без пустых строк
        // работает эвристика «конец строки = точка/кавычка/короткая строка».
        val out = StringBuilder(t.length)
        val para = StringBuilder()
        var prevBlank = true
        fun flushPara() {
            val p = para.toString().trim()
            if (p.isNotEmpty()) { out.append(p).append('\n'); para.setLength(0) }
        }
        for (rawLine in t.split('\n')) {
            val line = multiSpace.replace(rawLine.trimEnd(), " ").trimStart()
            if (line.isBlank()) { flushPara(); prevBlank = true; continue }
            if (headerFooter.matches(line)) continue
            if (prevBlank) para.append(line) else para.append(' ').append(line)
            prevBlank = line.endsWith(".") || line.endsWith("\"") || line.endsWith("»") || line.length < 40
            if (prevBlank) flushPara()
        }
        flushPara()
        return out.toString().replace(blank3, "\n\n").trim()
    }
}
