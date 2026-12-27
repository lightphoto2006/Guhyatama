package com.vedalibrary.app.ui.components

import android.text.SpannableStringBuilder

/**
 * Расстановщик мягких переносов (U+00AD) для рендера на ColorOS, где
 * системный hyphenationFrequency сломан (рвёт слова без дефиса).
 * Вставляется ТОЛЬКО в отображаемую копию текста; поиск и копирование не трогает.
 */
object Hyphenator {
    private const val SHY = '\u00AD'
    private const val RU_VOWELS = "аеёиоуыэюяАЕЁИОУЫЭЮЯ"
    private const val RU_SONORANT = "йрлмнЙРЛМН"
    private const val RU_NO_BREAK_BEFORE = "ьъйЬЪЙ"
    private const val EN_VOWELS = "aeiouyAEIOUY"
    private val EN_DIGRAPHS = setOf("ch", "sh", "th", "ph", "wh", "ck", "qu")

    private fun isRuLetter(c: Char): Boolean = c in 'а'..'я' || c in 'А'..'Я' || c == 'ё' || c == 'Ё'
    private fun isEnLetter(c: Char): Boolean = c in 'a'..'z' || c in 'A'..'Z'

    data class BreakPoint(val offset: Int, val needsHyphen: Boolean)

    private fun isBreakSeparator(c: Char): Boolean =
        c == '-' || c == '\u2010' || c == '–' || c == '—'

    /** Индексы внутри [word], куда можно вставить SHY. */
    fun breakPoints(word: String): List<Int> {
        if (word.length < 5) return emptyList()
        if (word.all { isRuLetter(it) }) return breakRu(word)
        if (word.length >= 6 && word.all { isEnLetter(it) }) return breakEn(word)
        return emptyList()
    }

    /** Точки переноса для произвольного токена (включая кавычки, пунктуацию и
     *  составные слова через дефис вроде «Бхакти-расамрита-синдху»,).
     *  После существующего дефиса ставится перенос БЕЗ добавления второго дефиса;
     *  внутри буквенных частей длиной ≥5 добавляются слоговые переносы с дефисом. */
    fun tokenBreakPoints(token: String): List<BreakPoint> {
        val n = token.length
        if (n < 4) return emptyList()
        val out = ArrayList<BreakPoint>()
        var i = 0
        while (i < n) {
            if (token[i].isLetter()) {
                val rStart = i
                while (i < n && token[i].isLetter()) i++
                val rEnd = i
                val part = token.substring(rStart, rEnd)
                for (bp in breakPoints(part)) {
                    out.add(BreakPoint(rStart + bp, needsHyphen = true))
                }
                // Если сразу за словом (≥2 букв) идёт дефис/тире и за ним есть буква —
                // разрешаем перенос сразу ПОСЛЕ разделителя без второго дефиса.
                if (rEnd - rStart >= 2 && i < n && isBreakSeparator(token[i]) &&
                    i + 1 < n && token[i + 1].isLetter()
                ) {
                    out.add(BreakPoint(i + 1, needsHyphen = false))
                }
            } else {
                i++
            }
        }
        return out
    }

    private fun breakRu(w: String): List<Int> {
        val n = w.length
        val out = ArrayList<Int>(4)
        var i = 0
        // Ищем пары соседних гласных и расставляем перенос между ними
        var prevVowel = -1
        while (i < n) {
            if (w[i] in RU_VOWELS) {
                if (prevVowel >= 0) {
                    val gap = i - prevVowel - 1
                    val bp = when {
                        gap == 0 -> i // две гласные подряд: на-ука, по-эт
                        gap == 1 -> prevVowel + 1 // V-CV: го-ло-сом
                        gap == 2 -> {
                            val c2 = w[prevVowel + 2]
                            if (c2 in RU_NO_BREAK_BEFORE) prevVowel + 1 // ста-тья, пла-тье
                            else prevVowel + 2 // глав-ных, Брах-мы, воз-мож-но, ван-на
                        }
                        else -> {
                            val c1 = w[prevVowel + 1]
                            val c2 = w[prevVowel + 2]
                            val c3 = w[prevVowel + 3]
                            when {
                                c1 in RU_NO_BREAK_BEFORE -> prevVowel + 2 // воль-ство
                                c2 in RU_NO_BREAK_BEFORE -> prevVowel + 3 // кресть-ян
                                c1 in RU_SONORANT && c3 !in RU_NO_BREAK_BEFORE -> prevVowel + 3 // жерт-во, серд-це
                                else -> prevVowel + 2 // об-ще-ство, от-кры-тие
                            }
                        }
                    }
                    if (bp in 2..(n - 2) && w[bp] !in RU_NO_BREAK_BEFORE && w[bp - 1] != SHY) {
                        if (out.isEmpty() || bp - out.last() >= 2) {
                            out.add(bp)
                        }
                    }
                }
                prevVowel = i
            }
            i++
        }
        return out
    }

    private fun breakEn(w: String): List<Int> {
        val n = w.length
        val out = ArrayList<Int>(4)
        var prevVowel = -1
        for (i in 0 until n) {
            if (w[i] in EN_VOWELS) {
                if (prevVowel >= 0) {
                    val gap = i - prevVowel - 1
                    val bp = when {
                        gap <= 1 -> prevVowel + 1
                        else -> {
                            val pair = w.substring(prevVowel + 1, prevVowel + 3).lowercase()
                            if (pair in EN_DIGRAPHS) prevVowel + 1 else prevVowel + 2
                        }
                    }
                    if (bp in 2..(n - 3)) {
                        if (out.isEmpty() || bp - out.last() >= 2) {
                            out.add(bp)
                        }
                    }
                }
                prevVowel = i
            }
        }
        return out
    }

    /** Вставляет SHY в слова текста, сохраняя все спаны (для Spannable / CharSequence). */
    fun hyphenate(cs: CharSequence): CharSequence {
        if (cs.length < 5) return cs
        val ssb = SpannableStringBuilder(cs)
        // Собираем вставки (позиция в исходном тексте) и применяем справа налево,
        // чтобы не сбивать индексы и корректно сдвигать спаны.
        val inserts = ArrayList<Int>()
        var i = 0
        val n = ssb.length
        while (i < n) {
            if (ssb[i].isLetter()) {
                val start = i
                while (i < n && ssb[i].isLetter()) i++
                val word = ssb.subSequence(start, i).toString()
                for (bp in breakPoints(word)) {
                    inserts.add(start + bp)
                }
            } else {
                i++
            }
        }
        if (inserts.isEmpty()) return cs
        for (k in inserts.indices.reversed()) {
            ssb.insert(inserts[k], SHY.toString())
        }
        return ssb
    }
}
