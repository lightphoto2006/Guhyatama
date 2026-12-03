# Постраничный режим и фулскрин чтения — журнал попыток (передать другой модели)

Дата: 2026-12-03. Автор: Kilo. Цель: чтобы следующая модель не начинала с нуля.

## Состояние git
- Последний **опубликованный** релиз на GitHub: **v1.3.40** (vc86), коммит `ce373ab`.
- Всё, что после (vc87…vc112, версии 1.3.41…1.3.64) — **не закоммичено**, только локальные APK в `releases\` и установлено на устройство (HUAWEI, Android 7.0, SDK 24).
- Незакоммиченные изменения: `app/build.gradle.kts` (versionCode 112 / 1.3.64), `ChapterScreen.kt`, `HtmlText.kt`, `ReaderScreen.kt`, `NavGraph.kt`, `ReadingFullscreen.kt` (новый), `ReaderSettings.kt`, `SettingsScreen.kt`, `Theme.kt`, `MainActivity.kt`, `EpubImporter.kt` и др.

## Что уже РАБОТАЕТ (не трогать)
- **Фулскрин**: двойной тап по центру включает/выключает. Скрываются: шапка ChapterScreen, нижняя панель ChapterScreen, **внешняя навигация NavGraph** (через `ReadingFullscreen.active`), системные полосы (`WindowCompat.getInsetsController().hide(systemBars())`). Внешний Scaffold и ChapterScreen Scaffold ставят `contentWindowInsets = WindowInsets(0)` в фулскрине. Выход — двойной тап или «назад» (`BackHandler`).
- **Позиция при переключении** прокрутка<->постранично и при повороте — сохраняется (`rememberSaveable` для `pagedStart`/`currentPage`; `pendingListPos` для возврата в список).
- **Закладка** в EPUB сохраняется (старт из `vm.startIndex`).
- **Тёмная тема** тёмно-серая (#2B2B2B) + выбор темы (system/light/dark).
- **Импорт EPUB**: глава=файл, проза, оправка, интервал 0.9, фикс TextCleaner.

## ПРОБЛЕМА (не решена): постраничный режим для ПРОЗЫ (EPUB/GC)
Симптом: при перелистывании через несколько страниц **режутся строки сверху и/или снизу**, теряется связанность текста. Иногда «полстроки снизу». Пользователь требует: страница = ровно целое число строк, без обрезки, без потерь, с justify и переносами.

### Ключевая причина неудач
Рассогласование между **замером** высоты/раскладки и **рендером**:
- `JustifiedPreviewText` (AndroidView, `JustifyTextView`) на SDK<26 рисует текст с `setLineSpacing(0, mult)` и ручной оправкой; гифенация (`wrapWithHyphens`) вставляет «-\n», меняя раскладку.
- Любой замер (TextMeasurer / StaticLayout / коэффициент 1.2) не совпадает с реальным рендером → накапливается дрейф → обрезка.

### Перечисление попыток (все неудачные)
1. `TextMeasurer` + коэффициент 1.2 + запас 1–4 строк → то «полстроки», то «дыра», то потери.
2. `justifyPageChunks` через `JustifyTextView` с `wrapHyphens=false`, substring из исходного текста → краш `StringIndexOutOfBounds` (смещения раздуты вставками «-\n»).
3. То же с `wrapHyphens=true`, substring из изменённого текста → **терялись целые предложения** (смещения/границы не бьются с исходником).
4. `staticPageChunks` (StaticLayout, без гифенации) + render без гифенации → терялась 1 строка.
5. `ProsePaged` (один непрерывный `JustifiedPreviewText` в `verticalScroll`, скролл на высоту экрана) → «не ровно строки», т.к. высота не кратна строке + отступы.
6. `ProsePaged` с вьюпортом из целых строк (StaticLayout height) → микро-дрейф, обрезка.
7. `ProsePaged` с высотой строки у `JustifyTextView` (`justifiedLineHeight`) → большие отступы + обрезка.
8. **Текущая (vc112)**: `ProsePaged` через `JustifyTextView` + **построчное** листание `scrollTo(lineTop)`, страница = целые строки, `rememberSaveable page`. → НЕ проверено пользователем (собрано/установлено как 1.3.64).

### Текущая реализация (vc112, файл `ChapterScreen.kt`, `ProsePaged`)
- Создаёт `JustifyTextView` (через `newJustifyTextView`), `justifyManual=true`, `eraseArgb=bg`, `setText(text)`, `measure(width, AT_MOST height)`.
- `linesPerPage = height / (lineTop(1)-lineTop(0))`.
- Листание: `page--/++`, `firstLine=page*linesPerPage`, `update{ v.scrollTo(v.scrollX, layout.getLineTop(firstLine)) }`.
- Плюс: `AndroidView(factory={tv})`. Тап-зоны слева/справа. Счётчик скрыт в фулскрине.

### Что попробовать дальше (идеи)
- **A. Проверить vc112**: если построчный `scrollTo(lineTop)` работает — оставить, убрать «дыру» (уменьшить `linesPerPage` на 1, если последняя строка не влезает).
- **B. Единый источник раскладки**: рендерить не `JustifiedPreviewText`, а **тот же** `JustifyTextView` (AndroidView) и брать `layout` из него; страницы = диапазоны строк; `scrollTo(lineTop)`. Никаких Side-by-side замеров.
- **C. Отказаться от justify в постраничном для прозы**: `Text` (Compose) для measure И render (то точное), `textAlign=Start` (SDK24 не умеет Justify в Compose). Потери/обрезки исчезнут, но justify пропадёт — только в постраничном прозы.
- **D. Гифенация**: если нужна — использовать `JustifyTextView` с `wrapHyphens=true` и substring из `tv.text` (изменённого), НО тогда करना рендер с `wrapHyphens=false` (иначе двойная гифенация) и не резать по исходным смещениям.
- **E. Альтернатива**: для прозы в постраничном показывать по одному «экрану» через `LazyColumn` с item=экран, но считать экраны тем же `JustifyTextView.layout` (диапазоны строк), рендер — `JustifiedPreviewText` по подстроке изменённого текста.

## Файлы, которые задействованы
- `app/src/main/java/com/vedalibrary/app/ui/screens/ChapterScreen.kt` — `ChapterScreen`, `PagedReader` (стихи), `ProsePaged` (проза), `splitPages`, `staticPageChunks` (в HtmlText).
- `app/src/main/java/com/vedalibrary/app/ui/components/HtmlText.kt` — `JustifyTextView` (internal), `JustifiedPreviewText`, `justifyPageChunks`, `staticPageChunks`, `justifiedLineHeight`, `newJustifyTextView`.
- `app/src/main/java/com/vedalibrary/app/ui/util/ReadingFullscreen.kt` — глобальный флаг фулскрина.
- `app/src/main/java/com/vedalibrary/app/ui/navigation/NavGraph.kt` — скрытие внешней нижней панели.
- `app/src/main/java/com/vedalibrary/app/data/settings/ReaderSettings.kt` — `pagedMode`, `themeMode`.
- `app/src/main/java/com/vedalibrary/app/ui/screens/SettingsScreen.kt` — переключатель темы.
- `app/src/main/java/com/vedalibrary/app/ui/theme/Theme.kt` — тёмно-серая палитра.

## Как собирать/публиковать
- Сборка: `./gradlew :app:assembleRelease` → `app/build/outputs/apk/release/app-release.apk`, копировать в `releases/Guhyatama-<ver>.apk`.
- Установка: `adb install -r ...`.
- Публикация: `tools/dbcomposer/gh_release.py` (токен из Credential Manager), `create_release` + `upload_asset` + `publish_release`.
- **Не публиковать без команды пользователя.**

## Важно
- Пользователь требует: НЕ публиковать без явной команды.
- Устройство: HUAWEI, Android 7.0 (SDK 24) — Compose `TextAlign.Justify` НЕ работает (только AndroidView/JustifyTextView).
- Для стихов (не проза) постраничный `PagedReader` (страница=стих) работает нормально — проблема ТОЛЬКО в прозе.