@file:OptIn(androidx.compose.material3.ExperimentalMaterial3Api::class, androidx.compose.foundation.ExperimentalFoundationApi::class)

package com.vedalibrary.app.ui.screens

import android.content.ClipData
import android.content.ClipboardManager
import android.content.res.Configuration
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.pager.VerticalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.SolidColor
import androidx.activity.compose.BackHandler
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.platform.LocalView
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.TextMeasurer
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.hilt.navigation.compose.hiltViewModel
import com.vedalibrary.app.ui.components.BookmarkButton
import com.vedalibrary.app.ui.components.JustifiedPreviewText
import com.vedalibrary.app.ui.util.VolumeFont
import com.vedalibrary.app.ui.vm.ChapterViewModel
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/** Глава -> список стихов. Тап -> детали, долгое нажатие -> копировать с номером / в карточки.
 *  Свайп на краю списка — соседняя глава (влево в конце -> первая глава следующей песни). */
@Composable
fun ChapterScreen(
    onVerse: (String) -> Unit,
    onSettings: () -> Unit, onIllustrations: (String) -> Unit,
    onChapterReplace: (String) -> Unit = {},
    vm: ChapterViewModel = hiltViewModel()
) {
    val chapter by vm.chapter.collectAsState(null)
    val book by vm.book.collectAsState(null)
    val verses by vm.verses.collectAsState(emptyList())
    val illus by vm.illustrations.collectAsState(emptyList())
    val bm by vm.bookmark.collectAsState(null)
    val favoriteIds by vm.favoriteIds.collectAsState(emptySet())
    val ctx = LocalContext.current
    val land = androidx.compose.ui.platform.LocalConfiguration.current.orientation == Configuration.ORIENTATION_LANDSCAPE
    // Проза (Гопала-чампу, Чайтанья-Бхагавата): глава — длинный текст,
    // шапку показываем одной строкой «Произведение — Глава N»
    val isProse = remember(book?.id) {
        com.vedalibrary.app.ui.components.VerseShare.isProseBook(book?.id)
    }
    var findOpen by remember { mutableStateOf(false) }
    var findQ by remember { mutableStateOf("") }
    // Фулскрин-режим: только текст, без панелей и системных полос. Вкл/выкл — двойной тап по центру.
    var fullscreen by rememberSaveable { mutableStateOf(false) }
    val view = LocalView.current
    DisposableEffect(fullscreen) {
        val c = WindowCompat.getInsetsController((view.context as android.app.Activity).window, view)
        if (fullscreen) c.hide(WindowInsetsCompat.Type.systemBars())
        else c.show(WindowInsetsCompat.Type.systemBars())
        onDispose { c.show(WindowInsetsCompat.Type.systemBars()) }
    }
    BackHandler(enabled = fullscreen) { fullscreen = false }
    // Позиция при переключении прокрутка<->постранично
    var pagedStart by remember { mutableStateOf(0) }
    var currentPage by remember { mutableStateOf(0) }
    var pendingListPos by remember { mutableStateOf<Pair<Int, Int>?>(null) }
    val density = LocalDensity.current
    val screenH = androidx.compose.ui.platform.LocalConfiguration.current.screenHeightDp
    val pageHeightPx = remember(screenH, density) {
        with(density) { ((screenH - 120).dp).toPx().toInt().coerceAtLeast(1) }
    }
    val findFocus = remember { FocusRequester() }
    LaunchedEffect(findOpen) {
        if (findOpen) try { findFocus.requestFocus() } catch (_: Exception) { }
    }
    val findQuery = findQ.trim()
    // Поиск по видимому списку главы: тело стиха/абзаца + подпись.
    // Диакритика и регистр не важны (GbHtml.foldDia).
    val shownVerses = remember(verses, findQuery) {
        if (findQuery.length < 2) verses
        else {
            val needle = com.vedalibrary.app.ui.components.GbHtml.foldDia(findQuery).lowercase()
            verses.filter { v ->
                com.vedalibrary.app.ui.components.GbHtml.foldDia(v.full).lowercase().contains(needle) ||
                    com.vedalibrary.app.ui.components.GbHtml.foldDia(v.ref).lowercase().contains(needle)
            }
        }
    }
    val neighbors by vm.neighborChapters.collectAsState(null to null)
    val clipScope = rememberCoroutineScope()
    val fontL by vm.settings.fontList.collectAsState(15f)
    val align by vm.settings.paraAlign.collectAsState("justify")
    val paged by vm.settings.pagedMode.collectAsState(false)
    val listAlign = when (align) {
        "center" -> TextAlign.Center
        "justify" -> TextAlign.Justify
        else -> TextAlign.Start
    }
    // Кнопки громкости — размер шрифта списка (только пока открыт этот экран)
    val volOwner = remember { Any() }
    DisposableEffect(Unit) {
        VolumeFont.set(volOwner) { d -> clipScope.launch { vm.settings.bumpListFont(d) } }
        onDispose { VolumeFont.clear(volOwner) }
    }
    // Восстановление позиции скролла: якорь закладки — только при первом входе,
    // при возврате «назад» (со стиха) и после поворота — последняя позиция.
    // Ключ Unit (а не chapterId!): после поворота VM жива, chapterId тот же — эффект обязан
    // отработать заново, иначе список остаётся наверху. Повторы с паузой — список может
    // ещё не подгрузиться из базы к моменту первого прохода
    val listState = androidx.compose.foundation.lazy.rememberLazyListState()
    LaunchedEffect(Unit) {
        val pending = vm.anchorPending
        val i = if (pending) vm.startIndex to vm.startOffset
        else vm.lastIndex to vm.lastOffset
        if (i.first == 0 && i.second == 0) return@LaunchedEffect
        // Ждём появления стихов: scrollToItem по пустому списку не бросает
        // исключения — он применяется вхолостую, а якорь сгорает зря.
        // Не дождались — якорь НЕ гасим, повторим при следующем входе
        var waited = 0
        while (vm.verses.value.isEmpty() && waited < 5000) {
            delay(50)
            waited += 50
        }
        if (vm.verses.value.isEmpty()) return@LaunchedEffect
        repeat(4) {
            try {
                listState.scrollToItem(i.first, i.second)
                if (pending) vm.anchorDone()
                return@LaunchedEffect
            } catch (_: Exception) { }
            delay(250)
        }
    }
    // Возврат из постраничного режима: прокрутить список к сохранённой позиции
    LaunchedEffect(pendingListPos, paged) {
        val p = pendingListPos ?: return@LaunchedEffect
        if (!paged) {
            try { listState.scrollToItem(p.first, p.second); pendingListPos = null } catch (_: Exception) { }
        }
    }
    // Уход с экрана (на стих и т.п.) — запоминаем место для кнопки «назад»
    DisposableEffect(vm.chapterId) {
        onDispose {
            try { vm.savePos(listState.firstVisibleItemIndex, listState.firstVisibleItemScrollOffset) }
            catch (_: Exception) { }
        }
    }
    Scaffold(
        contentWindowInsets = if (fullscreen) WindowInsets(0, 0, 0, 0) else ScaffoldDefaults.contentWindowInsets,
        topBar = {
        if (!fullscreen) {
        if (findOpen) {
            Row(
                Modifier.fillMaxWidth().padding(start = 8.dp, end = 4.dp, top = 2.dp, bottom = 2.dp),
                verticalAlignment = androidx.compose.ui.Alignment.CenterVertically
            ) {
                BasicTextField(
                    value = findQ, onValueChange = { findQ = it }, singleLine = true,
                    textStyle = TextStyle(fontSize = 15.sp, lineHeight = 18.sp, color = MaterialTheme.colorScheme.onSurface),
                    cursorBrush = SolidColor(MaterialTheme.colorScheme.primary),
                    modifier = Modifier.weight(1f).focusRequester(findFocus)
                        .border(1.dp, MaterialTheme.colorScheme.outlineVariant, RoundedCornerShape(4.dp))
                        .padding(horizontal = 8.dp, vertical = 3.dp),
                    decorationBox = { inner ->
                        Box(contentAlignment = androidx.compose.ui.Alignment.CenterStart) {
                            if (findQ.isEmpty()) Text("Поиск по главе", fontSize = 15.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                            inner()
                        }
                    }
                )
                Text(
                    when {
                        findQuery.length < 2 -> ""
                        shownVerses.isEmpty() -> "нет"
                        else -> "${shownVerses.size}"
                    },
                    fontSize = 11.sp, maxLines = 1, modifier = Modifier.padding(horizontal = 4.dp)
                )
                Box(Modifier.size(34.dp).clickable { findOpen = false; findQ = "" },
                    contentAlignment = androidx.compose.ui.Alignment.Center) {
                    Text("✕", fontSize = 18.sp)
                }
            }
        } else {
            Column(
                Modifier.fillMaxWidth().padding(start = 12.dp, end = 12.dp, top = 8.dp),
                horizontalAlignment = androidx.compose.ui.Alignment.CenterHorizontally
            ) {
                val chapTxt = cleanChapterTitle(chapter?.title ?: "Глава")
                val bookTxt = book?.title?.let { com.vedalibrary.app.ui.components.VerseShare.cleanTitle(it) }?.takeIf { it.isNotBlank() }
                // Проза и ландшафт — одной строкой: «Гопала Чампу · Глава 16».
                // У стихов портрет оставляет две строки: длинные названия глав.
                if (land || isProse) {
                    Text(
                        if (bookTxt == null) chapTxt else "$bookTxt  ·  $chapTxt",
                        maxLines = 1, overflow = TextOverflow.Ellipsis,
                        textAlign = androidx.compose.ui.text.style.TextAlign.Center,
                        style = MaterialTheme.typography.labelLarge
                    )
                } else {
                    Text(chapTxt, maxLines = 3, overflow = TextOverflow.Ellipsis,
                        textAlign = androidx.compose.ui.text.style.TextAlign.Center,
                        style = MaterialTheme.typography.titleMedium)
                    bookTxt?.let { Text(it, maxLines = 1, overflow = TextOverflow.Ellipsis,
                        textAlign = androidx.compose.ui.text.style.TextAlign.Center,
                        style = MaterialTheme.typography.labelLarge) }
                }
                Row(
                    verticalAlignment = androidx.compose.ui.Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(4.dp)
                ) {
                    // Закладка: тап — поставить/переставить на текущее место,
                    // удержание 1с — снять (вибро)
                    BookmarkButton(
                        active = bm != null && bm?.verseId == null && bm?.chapterId == vm.chapterId,
                        style = MaterialTheme.typography.titleMedium,
                        onSave = {
                            if (paged) vm.saveChapterBookmark(currentPage, 0)
                            else vm.saveChapterBookmark(listState.firstVisibleItemIndex, listState.firstVisibleItemScrollOffset)
                        },
                        onRemove = { vm.removeChapterBookmark() }
                    )
                    IconButton(onClick = { findOpen = true }) {
                        Icon(Icons.Filled.Search, contentDescription = "Поиск по главе",
                            modifier = Modifier.size(26.dp))
                    }
                    // ⚙: тот же векторный значок, что у звезды, и тот же размер
                    IconButton(onClick = { onSettings() }) {
                        Icon(
                            Icons.Filled.Settings,
                            contentDescription = "Настройки",
                            modifier = Modifier.size(26.dp)
                        )
                    }
                    // Переключатель постраничного/прокруточного режима (с сохранением позиции)
                    IconButton(onClick = {
                        if (!paged) {
                            val idx = listState.firstVisibleItemIndex
                            val off = listState.firstVisibleItemScrollOffset
                            pagedStart = if (isProse) (off / pageHeightPx) else idx
                            currentPage = pagedStart
                            clipScope.launch { vm.settings.setPagedMode(true) }
                        } else {
                            pendingListPos = if (isProse) (0 to currentPage * pageHeightPx) else (currentPage to 0)
                            clipScope.launch { vm.settings.setPagedMode(false) }
                        }
                    }) {
                        Text(
                            if (paged) "📜" else "📑",
                            fontSize = 22.sp,
                            color = if (paged) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }
            }
        }
        }
    }, bottomBar = {
        // В постраничном и фулскрин-режимах стрелки скрываем
        if (!paged && !fullscreen) Row(
            Modifier.fillMaxWidth().padding(horizontal = 8.dp, vertical = 1.dp),
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            val prev = neighbors.first
            val next = neighbors.second
            Text(
                "← Пред", fontSize = 14.sp,
                color = if (prev != null) MaterialTheme.colorScheme.primary
                    else MaterialTheme.colorScheme.onSurface.copy(alpha = 0.38f),
                modifier = Modifier.clickable(enabled = prev != null) { prev?.let(onChapterReplace) }
                    .padding(horizontal = 8.dp, vertical = 2.dp)
            )
            Text(
                "След →", fontSize = 14.sp,
                color = if (next != null) MaterialTheme.colorScheme.primary
                    else MaterialTheme.colorScheme.onSurface.copy(alpha = 0.38f),
                modifier = Modifier.clickable(enabled = next != null) { next?.let(onChapterReplace) }
                    .padding(horizontal = 8.dp, vertical = 2.dp)
            )
        }
    }) { pad ->
        val lineSp = if (book?.id?.startsWith("epub-") == true) 0.9f else 1.35f
        val contentMod = if (fullscreen) Modifier else Modifier.padding(pad)
        if (paged) {
            PagedReader(
                modifier = contentMod,
                verses = shownVerses,
                isProse = isProse,
                fontSizeSp = fontL,
                align = listAlign,
                lineSpacing = lineSp,
                onVerse = onVerse,
                onToggleFullscreen = { fullscreen = !fullscreen },
                startPage = pagedStart,
                onPageChange = { currentPage = it },
            )
        } else LazyColumn(
            contentMod.pointerInput(neighbors) {
                var dx = 0f
                detectHorizontalDragGestures(
                    onHorizontalDrag = { _, d -> dx += d },
                    onDragEnd = {
                        // Только на краях списка, иначе мешаем обычному скроллу/выделению
                        val atStart = listState.firstVisibleItemIndex == 0 &&
                                listState.firstVisibleItemScrollOffset == 0
                        val vis = listState.layoutInfo.visibleItemsInfo
                        val atEnd = vis.isNotEmpty() &&
                                vis.last().index >= listState.layoutInfo.totalItemsCount - 1
                        if (dx < -120 && atEnd) neighbors.second?.let(onChapterReplace)
                        else if (dx > 120 && atStart) neighbors.first?.let(onChapterReplace)
                        dx = 0f
                    }
                )
            },
            state = listState
        ) {
            if (illus.isNotEmpty() && book != null) {
                val eng = book?.language == "eng"
                item(key = "illus") {
                    // Вместо ListItem: у M3-ListItem нет contentPadding (внутренние
                    // 16dp не отключить) — отступы строк 8dp по краям
                    Column(
                        Modifier.fillMaxWidth()
                            .clickable { onIllustrations(book!!.id) }
                            .padding(horizontal = 8.dp, vertical = 8.dp)
                    ) {
                        Text(
                            if (eng) "Illustrations (${illus.size})" else "Иллюстрации (${illus.size})",
                            style = MaterialTheme.typography.bodyLarge
                        )
                        Text(
                            if (eng) "Open chapter pictures" else "Открыть картинки главы",
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                    HorizontalDivider()
                }
            }
            verseItems(
                verses = shownVerses,
                fontSizeSp = fontL,
                textAlign = listAlign,
                favoriteIds = favoriteIds,
                onVerse = onVerse,
                onCopy = { id ->
                    clipScope.launch {
                        vm.copyVerse(id) { text ->
                            val cm = ctx.getSystemService(ClipboardManager::class.java)
                            cm.setPrimaryClip(ClipData.newPlainText("verse", text))
                        }
                    }
                },
                onCards = { vm.toCards(it) },
                onToggleFullscreen = { fullscreen = !fullscreen }
            )
        }
    }
}

/** «16. Глава 16» из старых импортов -> «Глава 16»: номер уже есть в слове. */
private fun cleanChapterTitle(t: String): String {
    val m = Regex("""^\s*\d+\.\s*(?=(?:Глава|Chapter)\s*\d+)""", RegexOption.IGNORE_CASE).find(t)
    return if (m != null) t.substring(m.range.last + 1).trim() else t
}

private data class PageItem(val ref: String?, val text: String, val id: String)

/** Постраничный режим: одна страница на экран, листание тап-зонами по краям + свайп.
 *  Стихи (не проза): страница = стих. Проза: страница = экран текста (авто-разбивка по высоте). */
@Composable
private fun PagedReader(
    modifier: Modifier,
    verses: List<com.vedalibrary.app.ui.vm.VerseItem>,
    isProse: Boolean,
    fontSizeSp: Float,
    align: TextAlign,
    lineSpacing: Float,
    onVerse: (String) -> Unit,
    onToggleFullscreen: () -> Unit,
    startPage: Int,
    onPageChange: (Int) -> Unit,
) {
    val measurer = rememberTextMeasurer()
    val style = remember(fontSizeSp, lineSpacing) {
        TextStyle(fontFamily = com.vedalibrary.app.ui.theme.ReadFont, fontSize = fontSizeSp.sp, lineHeight = fontSizeSp.sp * lineSpacing)
    }
    BoxWithConstraints(modifier) {
        val w = constraints.maxWidth
        val h = constraints.maxHeight
        val pages = remember(verses, isProse, w, h, fontSizeSp, lineSpacing) {
            if (isProse) {
                val text = verses.joinToString("\n") { it.full }
                val id = verses.firstOrNull()?.row?.id ?: ""
                splitPages(text, measurer, style, w, (h * 0.94f).toInt()).map { PageItem(null, it, id) }
            } else {
                verses.map { PageItem(it.ref, it.full, it.row.id) }
            }
        }
        val pagerState = rememberPagerState(pageCount = { pages.size }, initialPage = startPage.coerceIn(0, (pages.size - 1).coerceAtLeast(0)))
        LaunchedEffect(pages) { pagerState.scrollToPage(startPage.coerceIn(0, (pages.size - 1).coerceAtLeast(0))) }
        LaunchedEffect(pagerState.currentPage) { onPageChange(pagerState.currentPage) }
        val scope = rememberCoroutineScope()
        Box(Modifier.fillMaxSize()) {
            VerticalPager(state = pagerState, modifier = Modifier.fillMaxSize()) { p ->
                val item = pages[p]
                Column(
                    Modifier.fillMaxSize()
                        .combinedClickable(
                            onClick = { if (!isProse) onVerse(item.id) },
                            onLongClick = {},
                            onDoubleClick = { onToggleFullscreen() }
                        )
                        .padding(horizontal = 8.dp, vertical = 8.dp)
                ) {
                    if (!item.ref.isNullOrBlank()) {
                        Text(
                            item.ref,
                            style = MaterialTheme.typography.bodyLarge,
                            fontWeight = androidx.compose.ui.text.font.FontWeight.Bold
                        )
                    }
                    JustifiedPreviewText(
                        item.text,
                        modifier = Modifier.fillMaxWidth(),
                        fontSizeSp = fontSizeSp,
                        align = align,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        lineSpacing = lineSpacing,
                    )
                }
            }
            // Тап-зоны по краям
            Box(
                Modifier.align(androidx.compose.ui.Alignment.CenterStart)
                    .width(64.dp).fillMaxHeight()
                    .clickable {
                        scope.launch {
                            if (pagerState.currentPage > 0) pagerState.animateScrollToPage(pagerState.currentPage - 1)
                        }
                    }
            )
            Box(
                Modifier.align(androidx.compose.ui.Alignment.CenterEnd)
                    .width(64.dp).fillMaxHeight()
                    .clickable {
                        scope.launch {
                            if (pagerState.currentPage < pages.size - 1) pagerState.animateScrollToPage(pagerState.currentPage + 1)
                        }
                    }
            )
            Text(
                "${pagerState.currentPage + 1}/${pages.size}",
                modifier = Modifier.align(androidx.compose.ui.Alignment.BottomCenter).padding(bottom = 4.dp),
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}

/** Разбивка текста на страницы по высоте экрана (жадный бинарный поиск по длине). */
private fun splitPages(text: String, measurer: TextMeasurer, style: TextStyle, maxWidth: Int, maxHeight: Int): List<String> {
    if (maxWidth <= 0 || maxHeight <= 0) return listOf(text)
    val out = ArrayList<String>()
    var start = 0
    val n = text.length
    var guard = 0
    while (start < n && guard++ < 20000) {
        var lo = start + 1
        var hi = n
        var best = start + 1
        while (lo <= hi) {
            val mid = (lo + hi) / 2
            val r = measurer.measure(text.substring(start, mid), style, constraints = Constraints(maxWidth = maxWidth))
            if (r.size.height <= maxHeight) { best = mid; lo = mid + 1 } else hi = mid - 1
        }
        var end = best
        if (end < n) {
            val sp = text.lastIndexOf(' ', best)
            if (sp > start) end = sp
        }
        val chunk = text.substring(start, end).trim()
        if (chunk.isNotEmpty()) out += chunk
        start = end
        while (start < n && text[start] == ' ') start++
    }
    return out.ifEmpty { listOf(text) }
}

/** Общий список стихов главы: тап — детали, долгое нажатие — копировать/в избранное.
 *  Лекции: только название строкой + нумерация подписью (тела в списке нет).
 *  Состояние меню — на уровне ряда: открытие не рекомпозирует весь список. */
fun androidx.compose.foundation.lazy.LazyListScope.verseItems(
    verses: List<com.vedalibrary.app.ui.vm.VerseItem>,
    fontSizeSp: Float = 0f,
    textAlign: TextAlign = TextAlign.Start,
    favoriteIds: Set<String> = emptySet(),
    onVerse: (String) -> Unit,
    onCopy: (String) -> Unit,
    onCards: (String) -> Unit,
    onToggleFullscreen: () -> Unit
) {
    items(verses, key = { it.row.id }) { item ->
        // Лекции целиком живут в translation (десятки КБ): в списке их нет вообще,
        // только подпись с нумерацией (ЧЧ 2.8.134-149); полный текст — по тапу
        val isLecture = remember(item.row.id) {
            com.vedalibrary.app.ui.components.VerseShare.isLectureBook(item.row.bookId)
        }
        val isProse = remember(item.row.id) {
            com.vedalibrary.app.ui.components.VerseShare.isProseBook(item.row.bookId)
        }
        val full = remember(item.full, isProse) {
            val t = item.full
            if (!isProse && t.length > 800) t.take(800).trimEnd() + "… (открыть)" else t
        }
        val lectureRef = remember(item.row.id) {
            // Введение (номер 000): подписи нет — заголовка достаточно
            if (isLecture && item.row.number != "000") com.vedalibrary.app.ui.components.VerseShare.refLight(
                item.row.bookLang, item.row.bookId, item.row.chapterId, item.row.number)
            else ""
        }
        var showMenu by remember(item.row.id) { mutableStateOf(false) }
        // Box-якорь: иначе DropdownMenu в LazyColumn всплывает вверху экрана
        androidx.compose.foundation.layout.Box {
            // Вместо ListItem: у M3-ListItem нет contentPadding (внутренние 16dp
            // не отключить) — отступы строк 8dp по краям, 8dp сверху/снизу;
            // стили как у ListItem: headline = bodyLarge, supporting = bodyMedium
            Column(
                Modifier.fillMaxWidth()
                    .combinedClickable(
                        onClick = { if (!isProse) onVerse(item.row.id) },
                        onLongClick = { showMenu = true },
                        onDoubleClick = { onToggleFullscreen() }
                    )
                    .padding(horizontal = 8.dp, vertical = 8.dp)
            ) {
                if (isLecture) {
                    // Лекции — одной строкой: «БРС1.20-22 Лекция №18. Стихи 20-22»
                    val onVar = MaterialTheme.colorScheme.onSurfaceVariant
                    val line = buildAnnotatedString {
                        if (lectureRef.isNotBlank()) {
                            withStyle(SpanStyle(fontWeight = androidx.compose.ui.text.font.FontWeight.Bold)) {
                                // Без пробела после кода — как в поиске («БГ2.40»)
                                append(lectureRef.replace(Regex("""^(\p{Lu}{2,4}) (?=\d)"""), "$1"))
                            }
                            withStyle(SpanStyle(color = onVar)) {
                                // «Лекция №18 по стихам 20-22» → «Лекция №18. Стихи 20-22»
                                append(" " + item.ref.replace(" по стихам ", ". Стихи "))
                            }
                        } else {
                            // Введение (номер 000): только заголовок
                            withStyle(SpanStyle(fontWeight = androidx.compose.ui.text.font.FontWeight.Bold)) {
                                append(item.ref)
                            }
                        }
                    }
                    val lineSize = if (fontSizeSp > 0) fontSizeSp.sp else MaterialTheme.typography.bodyLarge.fontSize
                    Text(
                        line,
                        style = MaterialTheme.typography.bodyLarge,
                        fontSize = lineSize,
                        lineHeight = lineSize * 1.35f
                    )
                } else {
                    if (!isProse) {
                        Text(
                            item.ref,
                            style = MaterialTheme.typography.bodyLarge,
                            fontWeight = androidx.compose.ui.text.font.FontWeight.Bold
                        )
                    }
                    val listSize = if (fontSizeSp > 0) fontSizeSp.sp else MaterialTheme.typography.bodyMedium.fontSize
                    // EPUB: межстрочный интервал вдвое меньше (сплошной текст главы).
                    val lineSp = if (item.row.bookId.startsWith("epub-")) 0.9f else 1.35f
                    // На ColorOS Compose-Justify молча не работает — там бокс
                    // переключается на ручную доводку (JustifyTextView), на остальном
                    // — ровно этот Compose Text, что был
                    JustifiedPreviewText(
                        full,
                        modifier = Modifier.fillMaxWidth(),
                        fontSizeSp = listSize.value,
                        align = textAlign,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        lineSpacing = lineSp
                    )
                }
            }
            if (showMenu) {
                val isVerseBook = com.vedalibrary.app.ui.components.VerseShare.isVerseBook(item.row.bookId)
                val inFav = item.row.id in favoriteIds
                DropdownMenu(expanded = true, onDismissRequest = { showMenu = false }) {
                    DropdownMenuItem(
                        text = { Text("Скопировать") },
                        onClick = { showMenu = false; onCopy(item.row.id) }
                    )
                    if (isVerseBook) {
                        DropdownMenuItem(
                            text = { Text(if (inFav) "Удалить из избранного" else "В избранное") },
                            onClick = { showMenu = false; onCards(item.row.id) }
                        )
                    }
                }
            }
        }
        HorizontalDivider()
    }
}
