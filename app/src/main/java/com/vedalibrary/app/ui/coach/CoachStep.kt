package com.vedalibrary.app.ui.coach

import com.vedalibrary.app.ui.navigation.Routes

/** Куда ставить подсказку относительно якоря. */
enum class CoachPlacement { Above, Below, Auto }

/** Почему шаг может быть недоступен на текущих данных. */
enum class CoachRequirement {
    ALWAYS,
    NEEDS_BOOK,
    NEEDS_CHAPTER,
    NEEDS_VERSE,
    NEEDS_PROSE,
    NEEDS_AUDIO,
    NEEDS_PARALLEL,
    NEEDS_SYNONYMS,
    NEEDS_ILLUSTRATIONS,
    NEEDS_DICT_ROWS
}

data class CoachStep(
    val id: String,
    /** Полный маршрут; null — шаг только про текущий экран. */
    val route: String?,
    /** Шаблон маршрута для сравнения (Routes.VERSE и т.п.). */
    val routePattern: String?,
    /** Ключ якоря; null — подсказка по центру. */
    val targetKey: String?,
    val title: String,
    val body: String,
    val placement: CoachPlacement = CoachPlacement.Auto,
    /** Текст, если экран/коллекция пусты. */
    val emptyHint: String? = null,
    val requirement: CoachRequirement = CoachRequirement.ALWAYS,
    /** Ключ для scroll-to-anchor; обычно совпадает с targetKey. */
    val scrollKey: String? = null
)

/**
 * Единственный источник правды по шагам тура.
 *
 * Библиотека / поиск / заметки / вопросы / избранное / настройки доступны всегда.
 * Шаги читалки подключаются только если [CoachDataResolver] нашёл книгу, главу и стих.
 */
object CoachTour {
    /** 2 — вкладки и разделы настроек; 3 — читалка (M2); 4 — словарь/иллюстрации/система (M3). */
    const val CURRENT_VERSION = 4

    private fun step(
        id: String,
        route: String?,
        targetKey: String?,
        title: String,
        body: String,
        placement: CoachPlacement = CoachPlacement.Auto,
        routePattern: String? = route
    ) = CoachStep(
        id = id,
        route = route,
        routePattern = routePattern,
        targetKey = targetKey,
        title = title,
        body = body,
        placement = placement
    )

    fun steps(
        hasBooks: Boolean,
        hasBookmarks: Boolean,
        data: CoachData? = null
    ): List<CoachStep> = buildList {
        // --- Библиотека ---
        add(
            step(
                "lib.lang", Routes.LIB, "lib.lang",
                "Язык библиотеки",
                "Кнопка переключает фильтр книг: Все → RU → EN."
            )
        )
        if (hasBooks) {
            add(
                step(
                    "lib.section", Routes.LIB, "lib.section",
                    "Секции библиотеки",
                    "Заголовок секции. Тап сворачивает или разворачивает список книг."
                )
            )
            add(
                step(
                    "lib.book", Routes.LIB, "lib.book",
                    "Книга",
                    "Тап открывает книгу. Долгое нажатие — меню: переместить или удалить. Плитку можно перетаскивать."
                )
            )
            if (hasBookmarks) {
                add(
                    step(
                        "lib.bookmark", Routes.LIB, "lib.bookmark",
                        "Закладка книги",
                        "★ на книге открывает её последнюю закладку."
                    )
                )
            }
        } else {
            add(
                step(
                    "lib.empty", Routes.LIB, "lib.empty",
                    "Библиотека пуста",
                    "Книг пока нет. Кнопка «Импорт книг» откроет настройки, где можно добавить PDF, DOCX или EPUB. Книги из каталога ставятся через «Обновления»."
                )
            )
        }

        // --- Читалка: книга ---
        if (data != null) {
            val reader = Routes.reader(data.bookId)
            add(
                step(
                    "rd.random", reader, "rd.random",
                    "Случайный стих",
                    "🎲 открывает случайный стих этой книги — удобно, когда не знаете, с чего начать.",
                    routePattern = Routes.READER
                )
            )
            if (data.bookIsMultiLevel) {
                add(
                    step(
                        "rd.song", reader, "rd.song",
                        "Разделы книги",
                        "Песни, темы или годы. Тап открывает главы выбранного раздела. Назад — по названию книги вверху.",
                        routePattern = Routes.READER
                    )
                )
            } else {
                if (!data.bookIsFlat) add(
                    step(
                        "rd.chapter", reader, "rd.chapter",
                        "Главы книги",
                        "Плитки глав. Тап открывает главу; если глава состоит из одной лекции — сразу её текст.",
                        routePattern = Routes.READER
                    )
                )
            }
            if (data.hasIllustrations) {
                add(
                    step(
                        "rd.illus", reader, "rd.illus",
                        "Иллюстрации",
                        "Все картинки книги в одном месте. Тап открывает галерею.",
                        routePattern = Routes.READER
                    )
                )
            }
            // Системный шаг: аппаратные клавиши работают и под оверлеем.
            add(
                step(
                    "sys.volume", reader, null,
                    "Громкость = шрифт",
                    "На экране чтения клавиши громкости меняют размер текста. Работает в главе и в стихе — попробуйте после тура.",
                    routePattern = Routes.READER
                )
            )

            // --- Глава ---
            val chapter = Routes.chapter(data.chapterId)
            add(
                step(
                    "ch.verse", chapter, "ch.verse",
                    "Стихи главы",
                    "Тап открывает стих. Долгое нажатие — меню: скопировать стих или добавить в избранное.",
                    routePattern = Routes.CHAPTER
                )
            )
            add(
                step(
                    "ch.find", chapter, "ch.find",
                    "Поиск по главе",
                    "🔍 фильтрует стихи этой главы. Введите 2+ буквы; счётчик покажет число совпадений.",
                    routePattern = Routes.CHAPTER
                )
            )
            add(
                step(
                    "ch.bookmark", chapter, "ch.bookmark",
                    "Закладка главы",
                    "Тап ставит закладку на текущее место. Удержание 1 секунду — снять её.",
                    routePattern = Routes.CHAPTER
                )
            )
            if (data.hasProse) {
                add(
                    step(
                        "ch.paged", chapter, "ch.paged",
                        "Страницы или лента",
                        "Для прозы можно листать постранично. Двойной тап по тексту включает полноэкранное чтение.",
                        routePattern = Routes.CHAPTER
                    )
                )
            }
            if (data.hasChapterNeighbors) {
                add(
                    step(
                        "ch.prevnext", chapter, "ch.prevnext",
                        "Соседние главы",
                        "«← Пред» и «След →» внизу. На краю списка также работает свайп влево/вправо.",
                        routePattern = Routes.CHAPTER
                    )
                )
            }

            // --- Стих ---
            val verse = Routes.verse(data.verseId)
            if (data.hasVerseBook) {
                add(
                    step(
                        "vd.star", verse, "vd.star",
                        "Избранное",
                        "★ добавляет стих в избранное. Повторный тап убирает его.",
                        routePattern = Routes.VERSE
                    )
                )
            }
            add(
                step(
                    "vd.bookmark", verse, "vd.bookmark",
                    "Закладка стиха",
                    "Тап ставит закладку на этот стих. Удержание 1 секунду — снять.",
                    routePattern = Routes.VERSE
                )
            )
            if (data.hasParallel) {
                add(
                    step(
                        "vd.lang", verse, "vd.lang",
                        "Другой перевод",
                        "Кнопка RU/EN открывает тот же стих в книге на другом языке.",
                        routePattern = Routes.VERSE
                    )
                )
            }
            add(
                step(
                    "vd.search", verse, "vd.search",
                    "Поиск по тексту",
                    "🔍 ищет слово внутри стиха. Кнопки ‹ › переключают совпадения, счётчик показывает N/M.",
                    routePattern = Routes.VERSE
                )
            )
            add(
                step(
                    "vd.paged", verse, "vd.paged",
                    "Лента или страницы",
                    "Переключатель режима чтения. В постраничном режиме листайте тапом по краям экрана.",
                    routePattern = Routes.VERSE
                )
            )
            if (data.hasAudio) {
                add(
                    step(
                        "vd.audio", verse, "vd.audio",
                        "Прослушать стих",
                        "Иконка динамика (в ленте также кнопка «Слушать») — озвучка санскрита. Если файла нет, используется системный синтез речи (TTS).",
                        routePattern = Routes.VERSE
                    )
                )
            }
            add(
                step(
                    "vd.text", verse, "vd.text",
                    "Работа с текстом",
                    "Нажмите и удерживайте текст: «В заметку», «Вопрос», «Копировать», «Перевести». Двойной тап — полноэкранный режим.",
                    routePattern = Routes.VERSE
                )
            )
            if (data.hasSynonyms) {
                add(
                    step(
                        "vd.synonyms", verse, "vd.synonyms",
                        "Пословный перевод",
                        "Тап по слову открывает словарь: все стихи, где оно встречается.",
                        routePattern = Routes.VERSE
                    )
                )
            }
            if (data.hasRefs) {
                add(
                    step(
                        "vd.refs", verse, "vd.refs",
                        "Связанные стихи",
                        "Цитаты внутри стиха и места, где цитировался этот стих. Тап ведёт к источнику.",
                        routePattern = Routes.VERSE
                    )
                )
            }
            if (data.hasVerseNeighbors) {
                add(
                    step(
                        "vd.prevnext", verse, "vd.prevnext",
                        "Соседние стихи",
                        "«← Пред» и «След →» внизу, а также свайп влево/вправо по тексту.",
                        routePattern = Routes.VERSE
                    )
                )
            }

            // --- Словарь ---
            val dictWord = data.dictWord
            if (dictWord != null) {
                val dict = Routes.dict(data.dictLang, data.dictType, dictWord)
                add(
                    step(
                        "dict.filter", dict, "dict.filter",
                        "Фильтр языков",
                        "«Все языки» показывает вхождения из книг на всех языках. По умолчанию — только язык исходной книги.",
                        routePattern = Routes.DICT
                    )
                )
                add(
                    step(
                        "dict.row", dict, "dict.row",
                        "Вхождения слова",
                        "Каждая строка — стих, где встречается слово. Тап открывает этот стих.",
                        routePattern = Routes.DICT
                    )
                )
            }

            // --- Иллюстрации ---
            val illusBook = data.illustrationBookId
            if (illusBook != null) {
                val illus = Routes.illus(illusBook)
                add(
                    step(
                        "ill.card", illus, "ill.card",
                        "Иллюстрация",
                        "Тап по картинке открывает её на весь экран. Закрыть — тап или «назад».",
                        routePattern = Routes.ILLUS
                    )
                )
                if (data.hasIllustrationVerse) {
                    add(
                        step(
                            "ill.read", illus, "ill.read",
                            "Читать место",
                            "Кнопка ведёт к стиху, где стоит иллюстрация. Оттуда можно вернуться назад.",
                            routePattern = Routes.ILLUS
                        )
                    )
                }
            }
        }

        // --- Поиск: сначала показываем вкладку внизу ---
        add(
            step(
                "tab.search", null, "tab.search",
                "Вкладка «Поиск»",
                "Внизу — значок лупы 🔍. Нажмите, чтобы искать по всем книгам.",
                routePattern = null
            )
        )
        add(
            step(
                "se.field", Routes.SEARCH, "se.field",
                "Поиск",
                "Строка поиска по всем книгам. Введите слово — результаты появятся ниже."
            )
        )
        add(
            step(
                "se.scope", Routes.SEARCH, "se.scope",
                "Где искать",
                "Везде, только санскрит, текст стиха или комментарий."
            )
        )
        add(
            step(
                "se.lang", Routes.SEARCH, "se.lang",
                "Язык результатов",
                "Фильтр языка найденных книг: Все → RU → EN."
            )
        )
        add(
            step(
                "se.bookfilter", Routes.SEARCH, "se.bookfilter",
                "Везде или в книге",
                "Искать во всех книгах или только в одной выбранной."
            )
        )

        // --- Заметки ---
        add(
            step(
                "tab.notes", null, "tab.notes",
                "Вкладка «Заметки»",
                "Внизу — значок блокнота 📓. Здесь ваши заметки из стихов.",
                routePattern = null
            )
        )
        add(
            step(
                "notes.title", Routes.NOTES, "notes.title",
                "Заметки",
                "Фрагменты из стихов. Тап по заметке открывает стих, × удаляет её."
            )
        )

        // --- Вопросы ---
        add(
            step(
                "tab.questions", null, "tab.questions",
                "Вкладка «Вопросы»",
                "Внизу — значок вопроса ❓. Здесь вопросы по стихам.",
                routePattern = null
            )
        )
        add(
            step(
                "q.title", Routes.QUESTIONS, "q.title",
                "Вопросы",
                "Вопросы по стихам. Тап открывает редактор, › ведёт к стиху, × удаляет."
            )
        )

        // --- Избранное ---
        add(
            step(
                "tab.cards", null, "tab.cards",
                "Вкладка «Избранное»",
                "Внизу — звезда ⭐. Здесь избранные стихи.",
                routePattern = null
            )
        )
        add(
            step(
                "fav.title", Routes.CARDS, "fav.title",
                "Избранное",
                "Избранные стихи. Тап открывает стих, × убирает его из избранного."
            )
        )

        // --- Настройки: сначала показываем шестерёнку на библиотеке ---
        add(
            step(
                "lib.settings", Routes.LIB, "lib.settings",
                "Настройки",
                "Шестерёнка вверху библиотеки. Здесь импорт книг, обновления, тема, шрифты и повтор обучения."
            )
        )
        add(
            step(
                "set.import", Routes.SETTINGS, "set.import",
                "Импорт книг",
                "Свои файлы: PDF, DOCX, EPUB. Кнопки откроют файловый менеджер."
            )
        )
        add(
            step(
                "set.updates.app", Routes.SETTINGS, "set.updates.app",
                "Обновление приложения",
                "Проверяет и ставит новую версию приложения."
            )
        )
        add(
            step(
                "set.updates.books", Routes.SETTINGS, "set.updates.books",
                "Книги и аудио",
                "Проверяет каталог книг и аудио, скачивает новые версии."
            )
        )
        add(
            step(
                "set.theme", Routes.SETTINGS, "set.theme",
                "Тема",
                "Системная, светлая или тёмная."
            )
        )
        add(
            step(
                "set.view", Routes.SETTINGS, "set.view",
                "Формат главного экрана",
                "Плитки, полка или список — как показывать библиотеку."
            )
        )
        add(
            step(
                "set.toggles", Routes.SETTINGS, "set.toggles",
                "Что показывать в стихе",
                "Санскрит, транслитерация, пословный перевод, перевод и комментарий."
            )
        )
        add(
            step(
                "set.fonts", Routes.SETTINGS, "set.fonts",
                "Шрифт и выравнивание",
                "Размер шрифта стиха и списка, выравнивание текста. Громкость тоже меняет шрифт в читалке."
            )
        )
        add(
            step(
                "set.sections", Routes.SETTINGS, "set.sections",
                "Книги по разделам",
                "Разложите книги по разделам и удаляйте лишние."
            )
        )
        add(
            step(
                "set.backup", Routes.SETTINGS, "set.backup",
                "Заметки и бэкап",
                "Экспорт и импорт заметок, тем и карточек в JSON."
            )
        )

        // --- Системные подсказки: без якоря, только текст ---
        add(
            step(
                "sys.update", null, null,
                "Диалог обновления",
                "Если при запуске доступна новая версия, поверх появится диалог. «Обновить» скачает APK и откроет установку. Тур ждёт, пока диалог закроют.",
                routePattern = null
            )
        )
        add(
            step(
                "sys.download", null, null,
                "Загрузка книг",
                "Книги и аудио качаются в фоне. Прогресс виден в настройках и в уведомлении — чтение можно не прерывать.",
                routePattern = null
            )
        )
    }
}
