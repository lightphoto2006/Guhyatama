# Интерактивный User Guide (coach-marks) — план реализации

**Проект:** Guhyatama / VedaLibrary (Kotlin + Compose, offline-читалка)
**Статус:** M1 и M2 реализованы, M3 — следующий этап
**Дата:** 2026-12-05
**Этапы:** M1 (без данных) → M2 (читалка) → M3 (словарь/иллюстрации/полировка)

## 0. Что уже сделано

### M1 — закрыт (сборка `assembleDebug` проходит)

- Новые файлы `ui/coach/CoachStep.kt`, `CoachRegistry.kt`, `CoachOverlay.kt`,
  `CoachController.kt`.
- Версионированный флаг `tour_version` в `ReaderSettings.kt`
  (`K_TOUR_VERSION`, `tourVersion`, `setTourVersion`).
- Пустое состояние библиотеки: текст, CTA «Импорт книг» → настройки.
- Секция «Обучение» в настройках: «Начать тур» / «Повторить тур».
- Автозапуск на первом экране библиотеки; ждёт первый emission данных и
  закрытия диалога обновления.
- Оверлей в root `Box` поверх `Scaffold` и нижней навигации; вырез `EvenOdd`,
  якоря через `positionInRoot()`.
- Якоря и шаги: библиотека (язык, секция, книга, ★ закладки, пустое состояние),
  поиск, заметки, вопросы, избранное, настройки.
- Подсказки на нижние вкладки: перед экраном показывается шаг «нажмите значок
  внизу» (`tab.search`, `tab.notes`, `tab.questions`, `tab.cards`).
- «Обновления» разделены на два шага: приложение и книги/аудио.
- Settings-шаги: импорт, обновления (2), тема, формат главного экрана,
  переключатели стиха, шрифт/выравнивание, книги по разделам, заметки и бэкап.
- Scroll-to-anchor: `CoachRegistry.registerScroll/removeScroll/scrollTo`;
  настройки прокручивают `LazyColumn`, библиотека — сетку до книги с закладкой.
- Якорь закладки ставится на первую книгу, у которой закладка реально есть.
- Ручной повтор и автозапуск работают; номер версии тура — `CoachTour.CURRENT_VERSION`.

### M2 — читалка (сборка проходит)

- `CoachDataResolver` (Room + Hilt) выбирает подходящую готовую книгу, первую главу
  с стихами и первый стих. Приоритет: книга со стихами → проза/лекции → плоская книга;
  русский язык раньше остальных.
- Флаги: `bookIsMultiLevel`, `bookIsFlat`, `hasProse`, `hasVerseBook`, `hasAudio`,
  `hasParallel`, `hasSynonyms`, `hasRefs`, `hasIllustrations`,
  `hasChapterNeighbors`, `hasVerseNeighbors`.
- Data-gated шаги с реальными id:
  - Reader: `rd.random`, `rd.song` / `rd.chapter`, `rd.illus`;
  - Chapter: `ch.verse`, `ch.find`, `ch.bookmark`, `ch.paged`, `ch.prevnext`;
  - Verse: `vd.star`, `vd.bookmark`, `vd.lang`, `vd.search`, `vd.paged`, `vd.audio`,
    `vd.text`, `vd.synonyms`, `vd.refs`, `vd.prevnext`.
- Якоря: `ReaderScreen` (🎲, разделы/главы, иллюстрации), `ChapterScreen`
  (первый стих, поиск, закладка, режим страниц, соседние главы),
  `VerseDetailScreen` (★, закладка, RU/EN, поиск, страницы, аудио, текст,
  пословник, цитаты, соседние стихи).
- Scroll-to-anchor в стихе: реестр прокручивает `LazyColumn` к секции
  `text` / `synonyms` / `audio` / `related`.
- Версия тура поднята до `3` — после обновления тур покажется повторно.

Проверено: `gradlew.bat compileDebugKotlin` и `gradlew.bat assembleDebug` — успешно.
Осталось проверить на устройстве: полный проход с реальной книгой, поворот,
проза/стихи, отсутствие данных.

## 1. Цель

Провести пользователя по всем функциям приложения: показать, куда нажимать, что делает
каждый элемент и какие есть способы управления (тап, долгое нажатие, двойной тап,
свайпы, edge-swipe, перетаскивание, клавиши громкости, меню выделения текста,
файл-пикеры).

## 2. Согласованные решения

- Формат: coach-marks поверх реального UI, кастомный оверлей, без сторонних библиотек.
- Архитектура: единый линейный тур, который сам ведёт `NavController` по экранам.
- «Все шаги» = **все применимые к текущим данным**. Шаги, которым нужны реальные
  `bookId` / `chapterId` / `verseId`, не показываются, пока данных нет (data-gated).
- Пустая библиотека: добавляем нормальное пустое состояние с CTA «Импорт книг».
  На чистой установке тур короткий; полный тур по читалке доступен после импорта
  через «Повторить тур» в настройках.
- Сложные жесты (долгое нажатие, выделение, свайп) не выполняются автоматически.
  Текст шага формулируется как «После тура попробуйте: нажмите и удерживайте…»,
  потому что скрим блокирует касания.
- Элементы ниже сгиба в `LazyColumn` (настройки, секции стиха): scroll-to-anchor.
  Если якоря нет — центральная подсказка без выреза (fallback).
- Реализация разбита на 3 этапа; каждый этап оставляет приложение в рабочем состоянии.

## 3. Архитектура

### 3.1 Модель шага — `ui/coach/CoachStep.kt`

```kotlin
enum class CoachPlacement { Above, Below, Auto }

/** Почему шаг может быть недоступен на текущих данных */
enum class CoachRequirement {
    ALWAYS,              // экран достижим без данных
    NEEDS_BOOK,          // нужна хотя бы одна готовая книга
    NEEDS_CHAPTER,       // нужна книга с главами
    NEEDS_VERSE,         // нужна глава со стихами
    NEEDS_PROSE,         // постраничный режим есть только у прозы
    NEEDS_AUDIO,         // у стиха есть аудио
    NEEDS_PARALLEL,      // есть параллельный перевод (RU/EN)
    NEEDS_SYNONYMS,      // у стиха есть пословник
    NEEDS_ILLUSTRATIONS, // у книги есть иллюстрации
    NEEDS_DICT_ROWS      // слово словаря имеет вхождения
}

data class CoachStep(
    val id: String,
    /** Полный маршрут с аргументами; null — шаг только про текущий экран */
    val route: String?,
    /** Шаблон маршрута для сравнения (Routes.VERSE и т.п.) */
    val routePattern: String?,
    /** Ключ якоря; null — подсказка по центру */
    val targetKey: String?,
    val title: String,
    val body: String,
    val placement: CoachPlacement = CoachPlacement.Auto,
    /** Текст, если экран/коллекция пусты */
    val emptyHint: String? = null,
    val requirement: CoachRequirement = CoachRequirement.ALWAYS,
    /** Ключ для scroll-to-anchor; обычно совпадает с targetKey */
    val scrollKey: String? = null
)

object CoachTour {
    /** Единственный источник правды. Фильтрует недоступные шаги по данным. */
    fun steps(data: CoachData?): List<CoachStep> = buildList {
        // Library / Search / Notes / Questions / Favorites / Settings — ALWAYS
        // Reader / Chapter / Verse / Dict / Illustrations — по requirement
    }
}
```

Требования:
- все тексты и порядок шагов — только в `CoachTour`;
- `id` уникален (юнит-тест на целостность);
- `routePattern` нужен, чтобы не пересоздавать экран на каждом шаге.

### 3.2 Реестр якорей — `ui/coach/CoachRegistry.kt`

```kotlin
class CoachRegistry {
    /** Прямоугольники в координатах root (при edge-to-edge root = окно) */
    val bounds = mutableStateMapOf<String, Rect>()
    private val owners = mutableMapOf<String, Any>()

    fun put(key: String, rect: Rect, owner: Any) { ... }
    fun removeIfOwner(key: String, owner: Any) { ... }

    /** Экран регистрирует обработчик прокрутки к якорю */
    fun registerScroller(screenKey: String, scroll: (String) -> Boolean)
    fun unregisterScroller(screenKey: String)
    suspend fun scrollTo(key: String): Boolean

    /** READY / EMPTY / LOADING — чтобы отличать «пусто» от «ещё грузится» */
    fun setScreenState(screenKey: String, state: CoachScreenState)
}

val LocalCoachRegistry = compositionLocalOf<CoachRegistry> { error("no registry") }
```

`Modifier.coachAnchor(key)`:
- пишет `boundsInRoot()` в реестр через `onGloballyPositioned`;
- при `onDispose` удаляет **только свой** прямоугольник по owner-token
  (иначе старый экран стирает свежий якорь нового);
- для `AndroidView` (WebView/TextView в `HtmlText`) — обёртка-якорь вокруг view.

Замечание: обычный `Modifier` extension не читает `CompositionLocal`.
Использовать `@Composable fun Modifier.coachAnchor(...)` / `composed { ... }`
или передавать реестр явно.

### 3.3 Оверлей — `ui/coach/CoachOverlay.kt`

Размещение:
- в `VedaNavGraph` обернуть `Scaffold` в `Box(Modifier.fillMaxSize())`;
- `CoachOverlay` — вторым ребёнком **после** `Scaffold`, чтобы накрыть и topBar,
  и bottomBar;
- координаты якорей — `boundsInRoot()`.

Скрим:
- `Path` с `PathFillType.EvenOdd`: весь экран минус скруглённый rect цели;
- без `BlendMode.Clear` (не нужен offscreen-слой и риск «проткнуть» окно);
- если якоря нет — обычный скрим + подсказка по центру.

Подсказка:
- `title` / `body`, счётчик `N/M`;
- кнопки `Назад`, `Далее`, `Пропустить`, `Готово`;
- позиционирование `Above` / `Below` / `Auto` с измерением размера и clamp по ширине;
- длинный `body` — скроллируемый, max-height;
- тап по скриму **не** продвигает тур;
- `BackHandler(enabled = active) { prev() }`, на первом шаге — закрыть тур;
- семантика для TalkBack: заголовок/текст читаются, кнопки с contentDescription.

### 3.4 Контроллер — `ui/coach/CoachController.kt`

Состояние: `currentIndex`, `active`, `visible` (после ожидания якоря), `finished`.

Логика:
- `next()` / `prev()` меняют индекс;
- если `routePattern` нового шага совпадает с текущим — **не** навигировать,
  только менять индекс;
- иначе `nav.navigate(step.route) { launchSingleTop = true; popUpTo(LIB) }`
  без `saveState` / `restoreState` (тур — onboarding);
- после навигации ждать якорь через `snapshotFlow { registry.bounds[key] }`
  с таймаутом 1.5–2 с;
- если якорь не появился:
  - `emptyHint` + `screenState == EMPTY` → показать emptyHint;
  - иначе → центральная подсказка;
- `finish()` / `skip()` пишут `tourVersion = CURRENT`;
- предусмотреть `reset()` для «Повторить тур».

### 3.5 Данные для тура — `ui/coach/CoachDataResolver.kt`

Hilt-класс поверх Room. Возвращает `CoachData?`:

```kotlin
data class CoachData(
    val bookId: String,          // предпочтительно одноуровневая книга со стихами
    val bookIsMultiLevel: Boolean,
    val chapterId: String?,
    val verseId: String?,
    val hasProse: Boolean,
    val hasAudio: Boolean,
    val hasParallel: Boolean,
    val hasSynonyms: Boolean,
    val illustrationBookId: String?,
    val dictWord: String?,
    val dictLang: String?
)
```

Запросы: `booksFlow()`, `chapters(bookId)`, `versesLight(chapterId)`,
`illustrations(bookId)` (при необходимости добавить `SELECT DISTINCT bookId ... LIMIT 1`).

Резолвер используется и для gating, и для подстановки аргументов в маршруты.

### 3.6 Флаг прохождения — `ReaderSettings.kt`

- `K_TOUR_VERSION: IntPreferencesKey`;
- `val tourVersion: Flow<Int>` (default 0);
- `suspend fun setTourVersion(v: Int)`;
- `CURRENT_TOUR_VERSION = 3` в `CoachTour` — при добавлении шагов увеличивайте,
  чтобы показать тур повторно.

## 4. Точки входа

1. **Первый запуск:** `LaunchedEffect` в `VedaNavGraph`, когда `tourVersion < CURRENT`,
   библиотека отдала первый emission и не открыт `UpdateDialog`.
2. **Настройки:** новая секция «Обучение»:
   - `▶ Начать тур` / `↻ Повторить тур` (по состоянию флага);
   - запускает `reset()` + навигацию на `Routes.LIB`.
3. **Интеграция:** контроллер и оверлей создаются в `VedaNavGraph`;
   `CoachOverlay` рисуется поверх `Scaffold`.

## 5. Шаги тура

Порядок и привязка к экранам. `ALWAYS` — доступно всегда, остальное — gated.

### Библиотека (`Routes.LIB`) — ALWAYS

| id | targetKey | Что объясняет |
|---|---|---|
| `lib.lang` | `lib.lang` | RU/EN/Все |
| `lib.settings` | `lib.settings` | ⚙ настройки |
| `lib.section` | `lib.section` | свернуть/развернуть секцию (при непустом списке) |
| `lib.book` | `lib.book` | тап — открыть, долгое — меню, перетаскивание |
| `lib.bookmark` | `lib.bookmark` | ★ — к закладке (если есть закладки) |
| `lib.empty` | `lib.empty` | пустое состояние + CTA «Импорт книг» (если книг нет) |

### Книга / Reader (`Routes.READER`) — NEEDS_BOOK

| id | targetKey | Условие |
|---|---|---|
| `rd.song` | `rd.song` | многоуровневая книга (песни/разделы) |
| `rd.random` | `rd.random` | всегда |
| `rd.chapter` | `rd.chapter` | одноуровневая книга или открытая песня |
| `rd.illus` | `rd.illus` | есть иллюстрации |

### Глава / Chapter (`Routes.CHAPTER`) — NEEDS_CHAPTER

| id | targetKey | Условие |
|---|---|---|
| `ch.verse` | `ch.verse` | тап → стих; долгое → меню |
| `ch.find` | `ch.find` | поиск-фильтр |
| `ch.bookmark` | `ch.bookmark` | тап = поставить, удержание 1 с = убрать |
| `ch.paged` | `ch.paged` | только проза |
| `ch.prevnext` | `ch.prevnext` | соседние главы; edge-swipe |

### Стих / VerseDetail (`Routes.VERSE`) — NEEDS_VERSE

| id | targetKey | Условие |
|---|---|---|
| `vd.star` | `vd.star` | ★ избранное |
| `vd.bookmark` | `vd.bookmark` | закладка |
| `vd.lang` | `vd.lang` | есть параллельный перевод |
| `vd.search` | `vd.search` | поиск в тексте, N/M, ‹› |
| `vd.paged` | `vd.paged` | лента/страницы |
| `vd.audio` | `vd.audio` | есть аудио |
| `vd.text` | `vd.text` | долгое нажатие → В заметку/Вопрос/Копировать/Перевести |
| `vd.synonyms` | `vd.synonyms` | есть пословник |
| `vd.refs` | `vd.refs` | ссылки-цитаты |
| `vd.prevnext` | `vd.prevnext` | свайп/кнопки |

### Поиск (`Routes.SEARCH`) — ALWAYS

`se.field`, `se.scope` (Везде/Санскрит/Стих/Коммент.), `se.lang`,
`se.bookfilter`.

### Словарь (`Routes.DICT`) — NEEDS_DICT_ROWS

`dict.filter` (Все языки), `dict.row` (→ стих).

### Настройки (`Routes.SETTINGS`) — ALWAYS

`set.import` (PDF/DOCX/EPUB), `set.updates.app` (обновление приложения),
`set.updates.books` (книги/аудио), `set.theme`, `set.view` (Плитки/Полка/Список),
`set.toggles` (что показывать в стихе), `set.fonts` (слайдеры и выравнивание),
`set.sections`, `set.backup`, плюс секция «Обучение».

### Вопросы / Заметки / Избранное — ALWAYS

Пустое состояние + × удаление, тап → стих.

### Иллюстрации (`Routes.ILLUS`) — NEEDS_ILLUSTRATIONS

`ill.card` (тап → полный экран), `ill.read` (→ Читать место).

### Система — text-only

- клавиши громкости = размер шрифта (на экране чтения можно реально нажать:
  аппаратные клавиши оверлей не блокирует);
- диалог обновления;
- уведомление загрузки.

## 6. Пустое состояние библиотеки

Добавить в `LibraryScreen`:

- текст «Библиотека пуста»;
- кнопка **«Импорт книг»** → `onSettings()`;
- при желании — ссылка «Проверить обновления»;
- якоря `lib.empty` и `lib.empty.import`.

Это и CTA для нового пользователя, и якорь для шага `lib.empty`.
При пустой библиотеке шаги `lib.section` / `lib.book` / `lib.bookmark`
не показываются.

## 7. Файлы

**Новые:**

- `ui/coach/CoachStep.kt`
- `ui/coach/CoachRegistry.kt`
- `ui/coach/CoachOverlay.kt`
- `ui/coach/CoachController.kt`
- `ui/coach/CoachDataResolver.kt`

**Правки:**

- `data/settings/ReaderSettings.kt` — `K_TOUR_VERSION`, flow, setter.
- `ui/navigation/NavGraph.kt` — root `Box`, контроллер, оверлей, автостарт,
  синхронизация `selected` с текущим route.
- `ui/screens/SettingsScreen.kt` — секция «Обучение» + якоря + scroll-to-anchor.
- `ui/screens/LibraryScreen.kt` — пустое состояние + якоря.
- `ui/screens/ReaderScreen.kt` — якоря + scroll-to-anchor при необходимости.
- `ui/screens/ChapterScreen.kt` — якоря.
- `ui/screens/VerseDetailScreen.kt` — якоря + scroll-to-anchor по `lazyKeys`.
- `ui/screens/SearchScreen.kt`, `DictScreen.kt`, `IllustrationsScreen.kt` — якоря.
- `ui/components/HtmlText.kt`, `SynonymLine.kt` — обёртки-якоря.

## 8. Этапы

### M1 — без данных (shipable) ✅

- `CoachStep`, `CoachRegistry`, `CoachOverlay`, `CoachController`.
- Флаг `tourVersion` в `ReaderSettings`.
- Пустое состояние библиотеки + CTA.
- Секция «Обучение» в настройках.
- Автостарт на чистой установке.
- Шаги: библиотека, поиск, заметки, вопросы, избранное, верх настроек.
- Проверка: чистая установка → тур; пустая библиотека не падает; поворот и «назад».
- Дополнительно закрыто: подсказки на нижние вкладки, разделение «Обновлений»,
  расширенные шаги настроек, scroll-to-anchor, якорь первой книги с закладкой.

### M2 — данные (shipable) ✅

- `CoachDataResolver` + gating.
- Шаги Reader / Chapter / Verse.
- Scroll-to-anchor для Settings и VerseDetail.
- Синхронизация вкладок, `BackHandler`, тайминги.
- Проверка: импорт книги → «Повторить тур» → полный проход;
  многоуровневая и одноуровневая книга; проза и стихи.
- Сделано: якоря на всех перечисленных экранах, прокрутка к секциям стиха,
  реальные id в маршрутах, флаги данных. Сборка проходит; ручной прогон на
  устройстве — за пользователем.

### M3 — остальное ✅

- Dict / Illustrations: якоря `dict.filter`, `dict.row` (DictScreen) и `ill.card`,
  `ill.read` (IllustrationsScreen) + scroll-to-anchor к первой картинке/к первой
  с привязкой к стиху.
- Системные text-only шаги: `sys.volume`, `sys.update`, `sys.download`.
- Доступность: `liveRegion = Polite` на карточке (озвучка при смене шага),
  `heading()` на заголовке, `contentDescription` на кнопках (Пропустить/Назад/Далее/Готово).
- Ландшафт/крупный шрифт: высота тела подсказки адаптивная
  (`min(220dp, 50% высоты экрана)`), тело скроллится, кнопки остаются видимыми;
  тёмная тема — через `MaterialTheme.colorScheme`.
- `assembleDebug` проходит.

Проверено: `gradlew.bat compileDebugKotlin` и `gradlew.bat assembleDebug` — успешно.
Осталось: ручной прогон на устройстве (полный тур, поворот, тёмная тема, крупный
шрифт, TalkBack, иллюстрации/словарь).

## 9. Риски и решения

| Риск | Решение |
|---|---|
| Параметризованные маршруты без данных | `CoachDataResolver` + data-gated шаги; на пустой библиотеке короткий тур |
| Смещение выреза из-за `padding` | оверлей в root `Box`, `boundsInRoot()` |
| `BlendMode.Clear` «протыкает» окно | `Path` + `PathFillType.EvenOdd` |
| Якоря ниже сгиба в `LazyColumn` | scroll-to-anchor; fallback — центральная подсказка |
| Условные элементы (аудио, RU/EN, пословник) | gating по данным; иначе центральная подсказка |
| 500 мс мало, мигание emptyHint | `snapshotFlow` + 1.5–2 с + `READY/EMPTY/LOADING` |
| Пересоздание экрана на каждом шаге | навигация только при смене `routePattern` |
| Старый якорь стирает новый | owner-token в реестре |
| Скрим блокирует жест | текст «После тура попробуйте…»; кнопка «Попробовать» — вне M1 |
| Тур стартует под диалогом обновления | ждать, пока `UpdateDialog` закрыт |
| Вкладка подсвечена неверно | `LaunchedEffect(cur)` синхронизирует `selected` |
| Поворот/ландшафт | пересчёт bounds, fallback `Below`, clamp по ширине |

## 10. Проверка

- `gradlew.bat compileDebugKotlin` после каждого этапа.
- `gradlew.bat assembleDebug` в конце.
- Чистая установка: тур стартует, пустая библиотека показывает CTA,
  тур не ведёт в несуществующие экраны.
- После импорта «Повторить тур» проходит Reader → Chapter → Verse.
- Поворот, системный «назад», ландшафт, тёмная тема — без смещения и падений.
- Юнит-тест на целостность `CoachTour` (уникальные id, route pattern, gating).
- Ручной прогон на устройстве: Next / Back / Skip / Готово, повтор тура.

## 11. Вне области

- Отдельная контекстная кнопка «?» на каждом экране.
- Авто-выполнение жестов (долгое нажатие / выделение / свайп).
- Локализация тура на английский (тексты на русском; позже — в ресурсы).
