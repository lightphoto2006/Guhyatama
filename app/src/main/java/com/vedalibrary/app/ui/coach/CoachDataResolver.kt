package com.vedalibrary.app.ui.coach

import com.vedalibrary.app.data.local.AppDatabase
import com.vedalibrary.app.data.local.Book
import com.vedalibrary.app.data.local.Chapter
import com.vedalibrary.app.data.local.Verse
import com.vedalibrary.app.ui.components.GbHtml
import com.vedalibrary.app.ui.components.VerseShare
import com.vedalibrary.app.ui.vm.SearchQuery
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Данные, которые нужны туру для M2.
 *
 * Одна «подходящая» книга/глава/стих + флаги, по которым включаются шаги.
 * Резолвер используется и для gating (показывать шаг или нет), и для подстановки
 * реальных id в маршруты навигации.
 */
data class CoachData(
    val bookId: String,
    val bookIsMultiLevel: Boolean,
    /** Книга без глав: в читалке сразу список стихов, плиток глав нет. */
    val bookIsFlat: Boolean,
    val chapterId: String,
    val verseId: String,
    val hasProse: Boolean,
    val hasVerseBook: Boolean,
    val hasAudio: Boolean,
    val hasParallel: Boolean,
    val hasSynonyms: Boolean,
    val hasRefs: Boolean,
    val hasIllustrations: Boolean,
    val hasChapterNeighbors: Boolean,
    val hasVerseNeighbors: Boolean,
    /** Слово с реальными вхождениями — для экрана словаря. */
    val dictWord: String?,
    val dictLang: String,
    val dictType: String,
    /** Книга с иллюстрациями для шага тура (может быть не та, что открыта). */
    val illustrationBookId: String?,
    /** У выбранной книги есть иллюстрация с привязкой к стиху («Читать место»). */
    val hasIllustrationVerse: Boolean
)

/**
 * Выбирает данные для тура: готовую книгу со стихами, её первую главу и первый стих.
 *
 * Приоритет: обычная книга со стихами (не проза, не лекции), затем проза/лекции,
 * затем «плоская» книга из одного раздела. Внутри — русский язык раньше остальных.
 */
@Singleton
class CoachDataResolver @Inject constructor(
    private val db: AppDatabase
) {
    suspend fun resolve(): CoachData? = try {
        val books = db.library().booksWithVerses()
        val ordered = books.sortedWith(
            compareBy(
                { if (VerseShare.isProseBook(it.id)) 1 else 0 },
                { if (VerseShare.isLectureLike(it.id)) 1 else 0 },
                { if (VerseShare.isVerseBook(it.id)) 0 else 1 },
                { if (it.language == "rus") 0 else 1 }
            )
        )
        // Иллюстрации могут быть у другой книги, чем выбранная для чтения.
        val illusBookId = try { db.library().anyBookWithIllustrations() } catch (_: Exception) { null }
        val illusWithVerse = illusBookId?.let {
            try { db.library().firstIllustrationWithVerse(it) != null } catch (_: Exception) { false }
        } ?: false
        ordered.firstNotNullOfOrNull { resolveFor(it, illusBookId, illusWithVerse) }
    } catch (_: Exception) {
        null
    }

    private suspend fun resolveFor(
        book: Book,
        illustrationBookId: String?,
        hasIllustrationVerse: Boolean
    ): CoachData? {
        val chapters: List<Chapter> = try { db.library().chapters(book.id) } catch (_: Exception) { emptyList() }
        if (chapters.isEmpty()) return null
        val chapterId = try { db.library().firstChapterWithVerses(book.id) } catch (_: Exception) { null } ?: return null
        val verseId = try { db.library().firstVerseId(chapterId) } catch (_: Exception) { null } ?: return null
        val verse: Verse = try { db.library().verse(verseId) } catch (_: Exception) { null } ?: return null

        val flat = chapters.size == 1 &&
            (chapters[0].id.endsWith("/ch-1-0") || chapters[0].title == "Текст")
        // «Многоуровневая» ровно так, как её понимает ReaderScreen: есть номера глав
        // и получилось 2+ раздела (песни/темы/годы).
        val multiLevel = !flat && chapters.any { VerseShare.chapterNum(it.id) != null } &&
            chapters.mapNotNull { VerseShare.chapterSong(it.id) }.distinct().size >= 2

        val siblings = try { db.library().versesLight(chapterId) } catch (_: Exception) { emptyList() }
        val neighborIdx = chapters.indexOfFirst { it.id == chapterId }
        val adjacent = buildList {
            chapters.getOrNull(neighborIdx - 1)?.let(::add)
            chapters.getOrNull(neighborIdx + 1)?.let(::add)
        }
        val verseNeighbors = siblings.size > 1 || adjacent.any {
            try { db.library().firstVerseId(it.id) != null } catch (_: Exception) { false }
        }

        val refs = try {
            db.library().incomingRefs(verseId).isNotEmpty() ||
                db.library().outgoingRefs(verseId).isNotEmpty()
        } catch (_: Exception) { false }

        val illus = try { db.library().illustrations(book.id).isNotEmpty() } catch (_: Exception) { false }
        val parallel = hasParallel(book, verse)

        return CoachData(
            bookId = book.id,
            bookIsMultiLevel = multiLevel,
            bookIsFlat = flat,
            chapterId = chapterId,
            verseId = verseId,
            hasProse = VerseShare.isProseBook(book.id),
            hasVerseBook = VerseShare.isVerseBook(book.id),
            hasAudio = VerseShare.isVerseBook(book.id) || !GbHtml.plain(verse.sanskrit).isBlank(),
            hasParallel = parallel,
            hasSynonyms = !verse.synonyms.isNullOrBlank(),
            hasRefs = refs,
            hasIllustrations = illus,
            hasChapterNeighbors = chapters.size > 1,
            hasVerseNeighbors = verseNeighbors,
            dictWord = resolveDictWord(verse),
            dictLang = book.language,
            dictType = book.id.split("-").getOrNull(1)?.takeIf { it.isNotBlank() } ?: "sb",
            illustrationBookId = illustrationBookId,
            hasIllustrationVerse = hasIllustrationVerse
        )
    }

    /**
     * Слово из пословника выбранного стиха, у которого реально есть вхождения.
     * Словарь ищет целый токен, поэтому берём первое слово заголовка строки
     * («śrī-bhagavān — …» → «śrī») и проверяем выдачу тем же FTS-запросом.
     */
    private suspend fun resolveDictWord(verse: Verse): String? = try {
        GbHtml.synonymLines(verse.synonyms).asSequence().take(10).firstNotNullOfOrNull { line ->
            val head = GbHtml.splitHead(line).first
            val candidate = SearchQuery.words(head).firstOrNull()?.takeIf { it.isNotBlank() }
                ?: return@firstNotNullOfOrNull null
            val expr = SearchQuery.ftsExpr(candidate, exact = true) ?: return@firstNotNullOfOrNull null
            val hit = db.library().dictLight(expr).any { row ->
                GbHtml.synonymLines(row.synonyms).any { GbHtml.wholeWord(it, candidate) }
            }
            candidate.takeIf { hit }
        }
    } catch (_: Exception) {
        null
    }

    /** Есть ли тот же стих в книге-паре на другом языке (кнопка RU/EN). */
    private suspend fun hasParallel(book: Book, verse: Verse): Boolean = try {
        val key = VerseShare.verseKey(verse) ?: return false
        val type = book.id.split("-").getOrNull(1) ?: return false
        db.library().booksByType(type).any { cand ->
            if (cand.id == book.id || cand.language == book.language) return@any false
            val id = "${cand.id}/${key.first}/${key.second}/${key.third}"
            try { db.library().verse(id) != null } catch (_: Exception) { false }
        }
    } catch (_: Exception) {
        false
    }
}
