@file:OptIn(androidx.compose.material3.ExperimentalMaterial3Api::class, androidx.compose.foundation.ExperimentalFoundationApi::class)

package com.vedalibrary.app.ui.screens

import android.content.ClipData
import android.content.ClipboardManager
import android.content.res.Configuration
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.rememberScrollState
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
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.graphics.vector.path
import androidx.compose.ui.viewinterop.AndroidView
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
import com.vedalibrary.app.ui.coach.coachAnchor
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
    val chapter by vm.chapter.collectAsState()
    val book by vm.book.collectAsState()
    val verses by vm.verses.collectAsState()
    val illus by vm.illustrations.collectAsState()
    val bm by vm.bookmark.collectAsState(null)
    val favoriteIds by vm.favoriteIds.collectAsState()
    val ctx = LocalContext.current
    val land = androidx.compose.ui.platform.LocalConfiguration.current.orientation == Configuration.ORIENTATION_LANDSCAPE
    // Проза (Гопала-чампу, Чайтанья-Бхагавата): глава — длинный текст,
    // шапку показываем одной строкой «Произведение — Глава N»
    val isProse = remember(book?.id, verses.firstOrNull()?.row?.bookId) {
        com.vedalibrary.app.ui.components.VerseShare.isProseBook(book?.id ?: verses.firstOrNull()?.row?.bookId)
    }
    var findOpen by remember { mutableStateOf(false) }
    var findQ by remember { mutableStateOf("") }
    // Фулскрин-режим: только текст, без панелей и системных полос. Вкл/выкл — двойной тап по центру.
    var fullscreen by rememberSaveable { mutableStateOf(false) }
    val view = LocalView.current
    DisposableEffect(fullscreen) {
        com.vedalibrary.app.ui.util.ReadingFullscreen.active.value = fullscreen
        val c = WindowCompat.getInsetsController((view.context as android.app.Activity).window, view)
        c.systemBarsBehavior = androidx.core.view.WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
        if (fullscreen) c.hide(WindowInsetsCompat.Type.systemBars())
        else c.show(WindowInsetsCompat.Type.systemBars())
        onDispose {
            com.vedalibrary.app.ui.util.ReadingFullscreen.active.value = false
            c.show(WindowInsetsCompat.Type.systemBars())
        }
    }
    BackHandler(enabled = fullscreen) { fullscreen = false }
    val pagedOpt by vm.settings.pagedMode.collectAsState(initial = null)
    val posLoaded by vm.posLoaded.collectAsState()
    // Постранично/фулскрин — только проза (EPUB, Гопала-чампу, Чайтанья-Бхагавата).
    // Списки стихов (ШБ/БГ) всегда лентой: страница = стих там не нужна.
    val paged = isProse && (pagedOpt ?: false)
    // Позиция при переключении прокрутка<->постранично (старт из закладки)
    var pagedStart by rememberSaveable { mutableStateOf(if (vm.anchorPending) vm.startIndex else vm.lastPage) }
    var currentPage by rememberSaveable { mutableStateOf(if (vm.anchorPending) vm.startIndex else vm.lastPage) }
    var posRestored by rememberSaveable { mutableStateOf(false) }
    // Позиция с диска приходит асинхронно: досстанавливаем страницу до первого рендера
    LaunchedEffect(posLoaded) {
        if (posLoaded && !posRestored) {
            val p = if (vm.anchorPending) vm.startIndex else vm.lastPage
            pagedStart = p
            currentPage = p
            posRestored = true
        }
    }
    var pendingListPos by remember { mutableStateOf<Pair<Int, Int>?>(null) }
    val density = LocalDensity.current
    val screenH = androidx.compose.ui.platform.LocalConfiguration.current.screenHeightDp
    val pageHeightPx = remember(screenH, density) {
        with(density) { ((screenH - 120).dp).toPx().toInt().coerceAtLeast(1) }
    }
    // Сохранение позиции при входе/выходе из фулскрина
    var fsPos by remember { mutableStateOf(0 to 0) }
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
    val toggleFullscreen = {
        if (!fullscreen) {
            fsPos = if (paged) (currentPage to 0)
            else (listState.firstVisibleItemIndex to listState.firstVisibleItemScrollOffset)
            fullscreen = true
        } else {
            if (!paged) pendingListPos = fsPos
            fullscreen = false
        }
    }
    LaunchedEffect(Unit) {
        // Ждём появления стихов и чтения позиции с диска:
        // на холодном старте vm.lastIndex/lastOffset ещё 0 до posLoaded.
        var waited = 0
        while ((vm.verses.value.isEmpty() || pagedOpt == null || !vm.posLoaded.value) && waited < 5000) {
            delay(50)
            waited += 50
        }
        if (vm.verses.value.isEmpty()) return@LaunchedEffect
        val pending = vm.anchorPending
        val i = if (pending) vm.startIndex to vm.startOffset
        else vm.lastIndex to vm.lastOffset
        if (i.first == 0 && i.second == 0) return@LaunchedEffect
        // Для прозы в постраничном режиме список не показываем — скроллить нечего.
        // Для стихов paged всегда false, даже если глобальная настройка включена.
        val proseNow = com.vedalibrary.app.ui.components.VerseShare.isProseBook(
            vm.book.value?.id ?: vm.verses.value.firstOrNull()?.row?.bookId
        )
        if (proseNow && pagedOpt == true) return@LaunchedEffect
        repeat(10) {
            try {
                listState.scrollToItem(i.first, i.second)
                val ok = listState.firstVisibleItemIndex == i.first &&
                    (i.second == 0 || listState.firstVisibleItemScrollOffset >= (i.second * 0.8f).toInt())
                if (ok) {
                    if (pending) vm.anchorDone()
                    return@LaunchedEffect
                }
            } catch (_: Exception) { }
            delay(100)
        }
    }
    // Возврат из постраничного режима: прокрутить список к сохранённой позиции
    LaunchedEffect(pendingListPos, paged) {
        val p = pendingListPos ?: return@LaunchedEffect
        if (!paged) {
            try { listState.scrollToItem(p.first, p.second); pendingListPos = null } catch (_: Exception) { }
        }
    }
    // Уход с экрана (на стих, в настройки и т.п.) — запоминаем место для возврата «назад»
    val latestPaged by rememberUpdatedState(paged)
    val latestPage by rememberUpdatedState(currentPage)
    // ON_STOP — ключевая точка для Huawei/EMUI: экран гаснет, приложение могут
    // убить сразу после этого. Пишем позицию на диск ДО возможной смерти процесса.
    val lifecycleOwner = androidx.lifecycle.compose.LocalLifecycleOwner.current
    DisposableEffect(lifecycleOwner) {
        val obs = androidx.lifecycle.LifecycleEventObserver { _, event ->
            if (event == androidx.lifecycle.Lifecycle.Event.ON_STOP) {
                try {
                    if (latestPaged) vm.persistNow(page = latestPage, char = vm.lastProseChar)
                    else vm.persistNow(
                        index = listState.firstVisibleItemIndex,
                        offset = listState.firstVisibleItemScrollOffset
                    )
                } catch (_: Exception) { }
            }
        }
        lifecycleOwner.lifecycle.addObserver(obs)
        onDispose { lifecycleOwner.lifecycle.removeObserver(obs) }
    }
    DisposableEffect(vm.chapterId) {
        onDispose {
            try {
                if (latestPaged) vm.persistNow(page = latestPage, char = vm.lastProseChar)
                else vm.persistNow(
                    index = listState.firstVisibleItemIndex,
                    offset = listState.firstVisibleItemScrollOffset
                )
            } catch (_: Exception) { }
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
                        onRemove = { vm.removeChapterBookmark() },
                        modifier = Modifier.coachAnchor("ch.bookmark")
                    )
                    IconButton(
                        onClick = { findOpen = true },
                        modifier = Modifier.coachAnchor("ch.find")
                    ) {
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
                    // Переключатель постраничного/прокруточного режима (с сохранением позиции).
                    // Только проза: спискам стихов страница = стих не нужна.
                    if (isProse) {
                        IconButton(
                            onClick = {
                                if (!paged) {
                                    val off = listState.firstVisibleItemScrollOffset
                                    pagedStart = off / pageHeightPx
                                    currentPage = pagedStart
                                    clipScope.launch { vm.settings.setPagedMode(true) }
                                } else {
                                    pendingListPos = 0 to currentPage * pageHeightPx
                                    clipScope.launch { vm.settings.setPagedMode(false) }
                                }
                            },
                            modifier = Modifier.coachAnchor("ch.paged")
                        ) {
                            Icon(
                                imageVector = if (paged) IconPagedBook else IconScrollList,
                                contentDescription = if (paged) "Постраничный режим" else "Режим прокрутки",
                                modifier = Modifier.size(26.dp),
                                tint = if (paged) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                    }
                }
            }
        }
        }
    }, bottomBar = {
        // В постраничном и фулскрин-режимах стрелки скрываем
        if (!paged && !fullscreen) Row(
            Modifier.fillMaxWidth().padding(horizontal = 8.dp, vertical = 1.dp)
                .coachAnchor("ch.prevnext"),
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
        val lineSp = if (book?.id?.startsWith("epub-") == true || shownVerses.firstOrNull()?.row?.bookId?.startsWith("epub-") == true) 0.9f else 1.35f
        val contentMod = if (fullscreen) Modifier else Modifier.padding(pad)
        if (pagedOpt == null || !posLoaded) {
            Box(contentMod.fillMaxSize())
        } else if (paged) {
            if (isProse) {
                ProsePaged(
                    modifier = contentMod,
                    verses = shownVerses,
                    fontSizeSp = fontL,
                    align = listAlign,
                    lineSpacing = lineSp,
                    startPage = pagedStart,
                    initialChar = vm.lastProseChar,
                    onCharChange = { vm.onPagedChange(currentPage, it) },
                    onPageChange = { currentPage = it; pagedStart = it; vm.onPagedChange(it, vm.lastProseChar) },
                    fullscreen = fullscreen,
                    onToggleFullscreen = toggleFullscreen,
                )
            } else PagedReader(
                modifier = contentMod,
                verses = shownVerses,
                isProse = isProse,
                fontSizeSp = fontL,
                align = listAlign,
                lineSpacing = lineSp,
                onVerse = onVerse,
                onToggleFullscreen = toggleFullscreen,
                startPage = pagedStart,
                onPageChange = { currentPage = it; pagedStart = it; vm.onPagedChange(it, vm.lastProseChar) },
                fullscreen = fullscreen,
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
                // Фулскрин по двойному тапу — только проза; у списков стихов
                // двойной тап не должен ничего переключать.
                onToggleFullscreen = if (isProse) toggleFullscreen else ({}),
                anchorKey = "ch.verse"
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
    fullscreen: Boolean,
) {
    val density = LocalDensity.current
    val ctx = LocalContext.current
    val padH = with(density) { 8.dp.toPx() }.toInt()
    val padV = with(density) { 16.dp.toPx() }.toInt()
    val onVar = MaterialTheme.colorScheme.onSurfaceVariant
    val textSizePx = with(density) { fontSizeSp.sp.toPx() }
    BoxWithConstraints(modifier) {
        val w = constraints.maxWidth
        val h = constraints.maxHeight
        val measureW = (w - 2 * padH).coerceAtLeast(1)
        val oneLine = (textSizePx * lineSpacing * 1.2f).toInt().coerceAtLeast(1)
        val measureH = (h - 2 * padV - oneLine).coerceAtLeast(1)
        val pages = remember(verses, isProse, measureW, measureH, fontSizeSp, lineSpacing) {
            if (isProse) {
                val text = verses.joinToString("\n") { it.full }
                val id = verses.firstOrNull()?.row?.id ?: ""
                com.vedalibrary.app.ui.components.staticPageChunks(ctx, text, measureW, measureH, textSizePx, lineSpacing)
                    .map { PageItem(null, it, id) }
            } else {
                verses.map { PageItem(it.ref, it.full, it.row.id) }
            }
        }
        val pagerState = rememberPagerState(pageCount = { pages.size }, initialPage = startPage.coerceIn(0, (pages.size - 1).coerceAtLeast(0)))
        LaunchedEffect(pages) { pagerState.scrollToPage(startPage.coerceIn(0, (pages.size - 1).coerceAtLeast(0))) }
        LaunchedEffect(pagerState.currentPage, pages.size) {
            if (pages.isNotEmpty()) onPageChange(pagerState.currentPage)
        }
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
                        .padding(start = 8.dp, end = 8.dp, top = 16.dp, bottom = 16.dp)
                ) {
                    if (!item.ref.isNullOrBlank()) {
                        Text(
                            item.ref,
                            style = MaterialTheme.typography.bodyLarge,
                            fontWeight = androidx.compose.ui.text.font.FontWeight.Bold
                        )
                    }
                    // Рендер с оправкой и штатным интервалом; замер выше с запасом
                    JustifiedPreviewText(
                        item.text,
                        modifier = Modifier.fillMaxWidth(),
                        fontSizeSp = fontSizeSp,
                        align = align,
                        color = onVar,
                        lineSpacing = lineSpacing,
                        wrapHyphens = false,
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
            if (!fullscreen) Text(
                "${pagerState.currentPage + 1}/${pages.size}",
                modifier = Modifier.align(androidx.compose.ui.Alignment.BottomCenter).padding(bottom = 4.dp),
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}

private data class ProsePage(val startLine: Int, val endLine: Int, val startChar: Int, val heightPx: Int)

/** Проза в постраничном режиме: один JustifyTextView как единый источник
 *  раскладки и рендера. Каждая страница — точный диапазон целых строк [startLine, endLine),
 *  а вьюпорт отсекается ровно по высоте этих строк -> ноль обрезки и ноль потерь. */
@Composable
private fun ProsePaged(
    modifier: Modifier,
    verses: List<com.vedalibrary.app.ui.vm.VerseItem>,
    fontSizeSp: Float,
    align: TextAlign,
    lineSpacing: Float,
    startPage: Int,
    initialChar: Int,
    onCharChange: (Int) -> Unit,
    onPageChange: (Int) -> Unit,
    fullscreen: Boolean,
    onToggleFullscreen: () -> Unit,
) {
    val text = remember(verses) { verses.joinToString("\n") { it.full } }
    if (text.isBlank()) return
    val density = LocalDensity.current
    val ctx = LocalContext.current
    val onVar = MaterialTheme.colorScheme.onSurfaceVariant
    val bgArgb = MaterialTheme.colorScheme.background.toArgb()
    val onVarArgb = onVar.toArgb()
    val topPadDp = 16.dp
    val botPadDp = if (fullscreen) 16.dp else 22.dp
    var page by rememberSaveable { mutableStateOf(startPage) }
    var anchorChar by rememberSaveable { mutableStateOf(initialChar) }

    val tv = remember {
        com.vedalibrary.app.ui.components.newJustifyTextView(ctx).apply {
            setTextIsSelectable(false)
            setPadding(0, 0, 0, 0)
            hyphenationFrequency = android.text.Layout.HYPHENATION_FREQUENCY_NONE
        }
    }

    BoxWithConstraints(modifier.fillMaxSize()) {
        val padH = with(density) { 8.dp.toPx() }.toInt()
        val padTop = with(density) { topPadDp.toPx() }.toInt()
        val padBot = with(density) { botPadDp.toPx() }.toInt()
        val availW = (constraints.maxWidth - 2 * padH).coerceAtLeast(1)
        val availH = (constraints.maxHeight - padTop - padBot).coerceAtLeast(1)

        val pages = remember(text, availW, availH, fontSizeSp, align, lineSpacing, bgArgb, onVarArgb) {
            val center = align == TextAlign.Center
            val justify = align == TextAlign.Justify
            tv.textSize = fontSizeSp
            tv.setTextColor(onVarArgb)
            tv.setLineSpacing(0f, lineSpacing)
            com.vedalibrary.app.ui.theme.readTypeface(ctx, false)?.let { tv.typeface = it }
                ?: tv.setTypeface(null, android.graphics.Typeface.NORMAL)
            tv.gravity = if (center) android.view.Gravity.CENTER_HORIZONTAL else android.view.Gravity.START
            tv.textAlignment = if (center) android.view.View.TEXT_ALIGNMENT_CENTER
                else android.view.View.TEXT_ALIGNMENT_INHERIT
            tv.justifyManual = justify && !center
            tv.wrapHyphens = justify && !center
            tv.eraseArgb = bgArgb
            if (android.os.Build.VERSION.SDK_INT >= 26) {
                tv.breakStrategy = android.graphics.text.LineBreaker.BREAK_STRATEGY_SIMPLE
                tv.justificationMode = android.graphics.text.LineBreaker.JUSTIFICATION_MODE_NONE
            }
            tv.setText(android.text.SpannableString(text), android.widget.TextView.BufferType.SPANNABLE)
            tv.measure(
                android.view.View.MeasureSpec.makeMeasureSpec(availW, android.view.View.MeasureSpec.EXACTLY),
                android.view.View.MeasureSpec.makeMeasureSpec(0, android.view.View.MeasureSpec.UNSPECIFIED)
            )
            val l = tv.layout
            if (l == null || l.lineCount == 0) {
                listOf(ProsePage(0, 0, 0, availH))
            } else {
                val out = ArrayList<ProsePage>()
                val n = l.lineCount
                var line = 0
                while (line < n) {
                    val top = l.getLineTop(line)
                    var end = line + 1
                    while (end < n && l.getLineBottom(end) - top <= availH) {
                        end++
                    }
                    val pageH = (l.getLineBottom(end - 1) - top).coerceAtLeast(1)
                    out.add(ProsePage(line, end, l.getLineStart(line), pageH))
                    line = end
                }
                out
            }
        }

        // При пересчёте страниц (поворот, фулскрин, смена шрифта) удерживаем место по символу
        LaunchedEffect(pages) {
            if (anchorChar >= 0) {
                val idx = pages.indexOfLast { it.startChar <= anchorChar }.coerceIn(0, pages.lastIndex)
                page = idx
            } else {
                page = page.coerceIn(0, pages.lastIndex)
                anchorChar = pages[page].startChar
            }
            onCharChange(anchorChar)
            onPageChange(page)
        }

        val safePage = page.coerceIn(0, pages.lastIndex)
        val cur = pages[safePage]
        val goTo: (Int) -> Unit = { target ->
            val next = target.coerceIn(0, pages.lastIndex)
            page = next
            anchorChar = pages[next].startChar
            onCharChange(anchorChar)
            onPageChange(next)
        }

        Box(
            Modifier
                .fillMaxSize()
                .combinedClickable(
                    interactionSource = remember { androidx.compose.foundation.interaction.MutableInteractionSource() },
                    indication = null,
                    onClick = {},
                    onDoubleClick = onToggleFullscreen
                )
                .pointerInput(pages.size, safePage) {
                    var dx = 0f
                    var dy = 0f
                    detectDragGestures(
                        onDragStart = { _ -> dx = 0f; dy = 0f },
                        onDrag = { _, drag -> dx += drag.x; dy += drag.y },
                        onDragEnd = {
                            val threshold = 48.dp.toPx()
                            if (kotlin.math.abs(dx) >= kotlin.math.abs(dy)) {
                                if (dx < -threshold) goTo(safePage + 1)
                                else if (dx > threshold) goTo(safePage - 1)
                            } else {
                                if (dy < -threshold) goTo(safePage + 1)
                                else if (dy > threshold) goTo(safePage - 1)
                            }
                        }
                    )
                }
        ) {
            val curHeightDp = with(density) { cur.heightPx.toDp() }
            Box(
                Modifier
                    .fillMaxSize()
                    .padding(start = 8.dp, end = 8.dp, top = topPadDp, bottom = botPadDp)
            ) {
                Box(
                    Modifier
                        .fillMaxWidth()
                        .height(curHeightDp)
                        .clipToBounds()
                ) {
                    AndroidView(
                        modifier = Modifier.fillMaxSize(),
                        factory = { tv },
                        update = { v ->
                            val l = v.layout
                            val topY = if (l != null && cur.startLine < l.lineCount) l.getLineTop(cur.startLine) else 0
                            if (v.scrollY != topY) v.scrollTo(0, topY)
                            v.post { if (v.scrollY != topY) v.scrollTo(0, topY) }
                        }
                    )
                }
            }
            Box(
                Modifier
                    .align(androidx.compose.ui.Alignment.CenterStart)
                    .width(64.dp)
                    .fillMaxHeight()
                    .clickable(
                        interactionSource = remember { androidx.compose.foundation.interaction.MutableInteractionSource() },
                        indication = null
                    ) { goTo(safePage - 1) }
            )
            Box(
                Modifier
                    .align(androidx.compose.ui.Alignment.CenterEnd)
                    .width(64.dp)
                    .fillMaxHeight()
                    .clickable(
                        interactionSource = remember { androidx.compose.foundation.interaction.MutableInteractionSource() },
                        indication = null
                    ) { goTo(safePage + 1) }
            )
            if (!fullscreen) Text(
                "${safePage + 1}/${pages.size}",
                modifier = Modifier.align(androidx.compose.ui.Alignment.BottomCenter).padding(bottom = 4.dp),
                style = MaterialTheme.typography.labelSmall,
                color = onVar,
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
    onToggleFullscreen: () -> Unit,
    /** Якорь тура на первом стихе списка (глава). */
    anchorKey: String? = null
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
                    .then(
                        if (anchorKey != null && item.row.id == verses.firstOrNull()?.row?.id)
                            Modifier.coachAnchor(anchorKey) else Modifier
                    )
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

