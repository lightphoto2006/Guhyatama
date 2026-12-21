@file:OptIn(androidx.compose.material3.ExperimentalMaterial3Api::class)

package com.vedalibrary.app.ui.screens

import android.content.Context
import android.content.res.Configuration
import android.content.Intent
import android.net.Uri
import android.text.SpannableStringBuilder
import android.text.style.StyleSpan
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.scrollBy
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.vedalibrary.app.ui.components.BookmarkButton
import com.vedalibrary.app.ui.components.FavoriteStarButton
import com.vedalibrary.app.ui.components.GbHtml
import com.vedalibrary.app.ui.components.HtmlText
import com.vedalibrary.app.ui.components.SynonymLine
import com.vedalibrary.app.ui.components.VerseShare
import com.vedalibrary.app.ui.coach.LocalCoachRegistry
import com.vedalibrary.app.ui.coach.coachAnchor
import com.vedalibrary.app.ui.util.ReadingFullscreen
import com.vedalibrary.app.ui.util.VolumeFont
import com.vedalibrary.app.ui.vm.VerseDetailViewModel
import kotlinx.coroutines.launch

/** Детали стиха: санскрит по центру -> транслит -> пословник -> перевод -> комментарий.
 *  Свайп влево/вправо или кнопки — соседние стихи. */
@Composable
fun VerseDetailScreen(
    onSettings: () -> Unit, onWord: (String, String, String) -> Unit,
    onNavigate: (String) -> Unit, onNavigateReplace: (String) -> Unit,
    onAskQuestion: (verseId: String, label: String, quote: String) -> Unit = { _, _, _ -> },
    vm: VerseDetailViewModel = hiltViewModel()
) {
    val v by vm.verse.collectAsState(null)
    val book by vm.book.collectAsState(null)
    val other by vm.otherLang.collectAsState(null)
    val bm by vm.bookmark.collectAsState(null)
    val isFavorite by vm.isFavorite.collectAsState(false)
    val audioSrc by vm.audio.collectAsState(null)
    val loaded by vm.loaded.collectAsState()
    val neighbors by vm.neighbors.collectAsState(null to null)
    val prevId = neighbors.first
    val nextId = neighbors.second
    val san by vm.settings.showSanskrit.collectAsState(true)
    val tra by vm.settings.showTranslit.collectAsState(true)
    val syn by vm.settings.showSynonyms.collectAsState(true)
    val trl by vm.settings.showTranslation.collectAsState(true)
    val pur by vm.settings.showPurport.collectAsState(true)
    val font by vm.settings.fontVerse.collectAsState(17f)
    val align by vm.settings.paraAlign.collectAsState("justify")
    // Выравнивание текстовых блоков: по ширине | по центру | влево (санскрит/транслит всегда по центру)
    val centerBlock = align == "center"
    val justifyBlock = align == "justify"
    var fullscreen by rememberSaveable {
        mutableStateOf(
            if (ReadingFullscreen.keepOnReplace) {
                ReadingFullscreen.keepOnReplace = false
                true
            } else false
        )
    }
    fun go(id: String?) {
        if (id != null) {
            ReadingFullscreen.keepOnReplace = fullscreen
            onNavigateReplace(id)
        }
    }
    val land = androidx.compose.ui.platform.LocalConfiguration.current.orientation == Configuration.ORIENTATION_LANDSCAPE
    // Лекции Шьямакунды: verse.text — служебное название лекции, а не текст для чтения
    val lectureBook = remember(book?.id) { VerseShare.isLectureBook(book?.id) }
    val isVerseBook = remember(book?.id) { VerseShare.isVerseBook(book?.id) }
    var findOpen by remember { mutableStateOf(false) }
    var findQ by remember { mutableStateOf("") }
    var findIdx by remember { mutableIntStateOf(0) }
    val findFocus = remember { FocusRequester() }
    LaunchedEffect(findOpen) { if (findOpen) try { findFocus.requestFocus() } catch (_: Exception) { } }
    val hl = vm.highlight
    // ── Аудио стиха ────────────────────────────────────────────────────────
    // Плеер и состояние живут на уровне экрана, а не внутри item'а ленты:
    // иначе прокрутка за экран убивала воспроизведение, а в постраничном
    // режиме кнопки не было вообще. Теперь одна и та же кнопка доступна
    // из шапки (лента), поверх страницы (PagedHtml) и в фуллскрине.
    val ctx = androidx.compose.ui.platform.LocalContext.current
    val scope = rememberCoroutineScope()
    val player = remember { com.vedalibrary.app.ui.audio.VerseAudioPlayer(ctx) }
    var playing by remember { mutableStateOf(false) }
    DisposableEffect(Unit) { onDispose { player.stop(); player.release() } }
    LaunchedEffect(v?.id) { player.stop(); playing = false; findQ = ""; findIdx = 0 }
    // Диалог TTS: нет движка/голоса — ведём устанавливать
    var ttsDlg by remember(v?.id) { mutableStateOf<String?>(null) }
    var ttsEngines by remember(v?.id) { mutableStateOf(emptyList<String>()) }
    // Кнопка аудио нужна и книге без санскрита (BG-SS): без файла она
    // объяснит, что пак не скачан, вместо полного отсутствия управления.
    val showAudio = isVerseBook || audioSrc != null
    // Аудиопак BG_Audio (book_type='BG') раздаётся книгам bg-* (BG, BG-SS, BG72).
    val bgBook = remember(book?.id) { book?.id?.startsWith("gb-bg-", ignoreCase = true) == true }
    fun toggleAudio() {
        val a = audioSrc
        if (a == null) {
            val num = v?.number?.trim().orEmpty()
            val msg = when {
                bgBook && num.contains('-') ->
                    "Объединённый стих $num: отдельной аудиозаписи нет. " +
                        "Озвучка есть у отдельных стихов пака «Аудио: Бхагавад-гита» " +
                        "(Настройки → Обновления → Книги и аудио)."
                bgBook ->
                    "Для этого стиха нет аудио. Проверьте пак «Аудио: Бхагавад-гита»: " +
                        "Настройки → Обновления → Книги и аудио."
                else -> "Для этого стиха нет аудио."
            }
            android.widget.Toast.makeText(ctx, msg, android.widget.Toast.LENGTH_LONG).show()
            return
        }
        if (playing) {
            player.stop(); playing = false
        } else if (a.path != null) {
            player.onDone = { playing = false }
            player.playFile(a.path)
            playing = true
        } else if (a.ttsText != null) {
            player.checkTts { st ->
                when (st) {
                    is com.vedalibrary.app.ui.audio.VerseAudioPlayer.TtsCheck.Ready -> {
                        player.onDone = { playing = false }
                        player.speak(a.ttsText)
                        playing = true
                    }
                    is com.vedalibrary.app.ui.audio.VerseAudioPlayer.TtsCheck.NoEngine -> {
                        ttsEngines = st.engines
                        ttsDlg = "engine"
                    }
                    is com.vedalibrary.app.ui.audio.VerseAudioPlayer.TtsCheck.NoVoice -> {
                        ttsEngines = st.engines
                        ttsDlg = "voice"
                    }
                }
            }
        }
    }
    val audioControl: (@Composable () -> Unit)? = if (showAudio) {
        {
            VerseAudioButton(
                playing = playing,
                available = audioSrc != null,
                onClick = { toggleAudio() },
                modifier = Modifier.coachAnchor("vd.audio"),
                filled = true
            )
        }
    } else null
    // ── Режимы чтения: фулскрин + постранично (стихи с комментарием, лекции) ──
    val pagedOpt by vm.settings.pagedMode.collectAsState(initial = null)
    val paged = pagedOpt ?: false
    val posLoaded by vm.posLoaded.collectAsState()
    val view = LocalView.current
    DisposableEffect(fullscreen) {
        ReadingFullscreen.active.value = fullscreen
        val c = WindowCompat.getInsetsController((view.context as android.app.Activity).window, view)
        c.systemBarsBehavior = androidx.core.view.WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
        if (fullscreen) c.hide(WindowInsetsCompat.Type.systemBars())
        else c.show(WindowInsetsCompat.Type.systemBars())
        onDispose {
            if (!ReadingFullscreen.keepOnReplace) {
                ReadingFullscreen.active.value = false
                c.show(WindowInsetsCompat.Type.systemBars())
            }
        }
    }
    BackHandler(enabled = fullscreen) { fullscreen = false }
    val listState = rememberLazyListState()
    val modeScope = rememberCoroutineScope()
    var pagedStartPage by rememberSaveable { mutableStateOf(0) }
    var pagedStartChar by rememberSaveable { mutableStateOf(-1) }
    var pagedAnchorKey by remember { mutableStateOf<String?>(null) }
    var currentPagedKey by remember { mutableStateOf<String?>(null) }
    var scrollTargetKey by remember { mutableStateOf<String?>(null) }
    var scrollRestored by rememberSaveable { mutableStateOf(false) }
    // Позиция с диска (после kill процесса) — до первого рендера
    LaunchedEffect(posLoaded) {
        if (posLoaded) {
            pagedStartPage = vm.lastPage
            pagedStartChar = vm.lastChar
        }
    }
    LaunchedEffect(posLoaded, v?.id) {
        val verse = v ?: return@LaunchedEffect
        if (!posLoaded || scrollRestored || hl.isNotBlank()) return@LaunchedEffect
        scrollRestored = true
        if (vm.lastIndex == 0 && vm.lastOffset == 0) return@LaunchedEffect
        repeat(12) {
            try {
                listState.scrollToItem(vm.lastIndex, vm.lastOffset)
                if (listState.firstVisibleItemIndex == vm.lastIndex) return@LaunchedEffect
            } catch (_: Exception) { }
            kotlinx.coroutines.delay(60)
        }
    }
    // Ключи item'ов ленты: по ним переключаемся страница <-> лента без потери места
    val lazyKeys = remember(v?.id, san, tra, syn, trl, pur, lectureBook, audioSrc != null) {
        val out = ArrayList<String>()
        val verse = v
        if (verse != null) {
            if (san && !verse.sanskrit.isNullOrBlank()) out += "sanskrit"
            if (audioSrc != null) out += "audio"
            if (tra && verse.text.isNotBlank() && !lectureBook) out += "text"
            if (syn && !verse.synonyms.isNullOrBlank()) out += "synonyms"
            if (trl && !verse.translation.isNullOrBlank()) out += "translation"
            if (pur && !verse.purport.isNullOrBlank()) out += "purport"
            out += "related"
            out += "similar"
        }
        out
    }
    LaunchedEffect(paged, scrollTargetKey, lazyKeys) {
        val key = scrollTargetKey ?: return@LaunchedEffect
        if (paged) return@LaunchedEffect
        val idx = lazyKeys.indexOf(key)
        if (idx < 0) { scrollTargetKey = null; return@LaunchedEffect }
        repeat(12) {
            try {
                listState.scrollToItem(idx)
                if (listState.firstVisibleItemIndex == idx) {
                    scrollTargetKey = null
                    return@LaunchedEffect
                }
            } catch (_: Exception) { }
            kotlinx.coroutines.delay(60)
        }
        scrollTargetKey = null
    }
    // Тур: прокрутка ленты к секции, на которую указывает шаг (текст/пословник/цитаты).
    val coachReg = LocalCoachRegistry.current
    DisposableEffect(coachReg, listState, lazyKeys, lectureBook) {
        val targets = buildMap {
            put("vd.text", if (lectureBook) "translation" else "text")
            put("vd.synonyms", "synonyms")
            put("vd.audio", "audio")
            put("vd.refs", "related")
        }
        if (coachReg != null) targets.forEach { (anchor, section) ->
            coachReg.registerScroll(anchor, {
                val idx = lazyKeys.indexOf(section)
                if (idx >= 0) modeScope.launch { runCatching { listState.scrollToItem(idx) } }
            }, listState)
        }
        onDispose { targets.keys.forEach { coachReg?.removeScroll(it, listState) } }
    }
    LaunchedEffect(listState.firstVisibleItemIndex, listState.firstVisibleItemScrollOffset) {
        if (!paged) vm.onScroll(listState.firstVisibleItemIndex, listState.firstVisibleItemScrollOffset)
    }
    val latestPaged by rememberUpdatedState(paged)
    val lifecycleOwner = LocalLifecycleOwner.current
    DisposableEffect(lifecycleOwner) {
        val obs = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_STOP) {
                try {
                    if (latestPaged) vm.persistNow(page = pagedStartPage, char = pagedStartChar)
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
    DisposableEffect(v?.id) {
        onDispose {
            try {
                if (latestPaged) vm.persistNow(page = pagedStartPage, char = pagedStartChar)
                else vm.persistNow(
                    index = listState.firstVisibleItemIndex,
                    offset = listState.firstVisibleItemScrollOffset
                )
            } catch (_: Exception) { }
        }
    }
    val findQuery = findQ.trim()
    val hlActive = if (findQuery.length >= 2) findQuery else hl
    val matches = remember(v?.id, findQuery, san, tra, syn, trl, pur, book?.language, audioSrc != null) {
        val verse = v
        if (verse == null || findQuery.length < 2) emptyList()
        else {
            val gb = com.vedalibrary.app.ui.components.GbHtml
            val rus = book?.language == "rus"
            val texts = arrayOf(
                if (san && !verse.sanskrit.isNullOrBlank()) gb.plain(verse.sanskrit) else null,
                if (audioSrc != null) "" else null,
                if (tra && verse.text.isNotBlank())
                    (if (rus) gb.cyrillicTranslit(verse.text) else gb.plain(verse.text)) else null,
                if (syn && !verse.synonyms.isNullOrBlank())
                    gb.synonymLines(verse.synonyms).joinToString("\n") { line ->
                        val (w, t) = gb.splitHead(line)
                        (if (rus) com.vedalibrary.app.ui.components.IastCyrillic.convert(w) else w) + " " + t
                    } else null,
                if (trl && !verse.translation.isNullOrBlank())
                    (if (rus) gb.cyrillicTerms(verse.translation) else gb.plain(verse.translation)) else null,
                if (pur && !verse.purport.isNullOrBlank())
                    (if (rus) gb.cyrillicTerms(verse.purport) else gb.plain(verse.purport)) else null
            )
            val needle = gb.foldDia(findQuery).lowercase()
            val out = ArrayList<Pair<Int, Float>>()
            var idx = 0
            for (i in texts.indices) {
                val t = texts[i] ?: continue
                val folded = gb.foldDia(t).lowercase()
                var at = folded.indexOf(needle)
                while (at >= 0) {
                    out += idx to (at.toFloat() / t.length).coerceIn(0f, 1f)
                    at = folded.indexOf(needle, at + needle.length)
                }
                idx++
            }
            out
        }
    }

    Scaffold(
        contentWindowInsets = if (fullscreen) WindowInsets(0, 0, 0, 0) else ScaffoldDefaults.contentWindowInsets,
        topBar = {
            if (!fullscreen) {
            if (findOpen) {
                Row(
                    Modifier.fillMaxWidth().padding(start = 8.dp, end = 4.dp, top = if (land) 0.dp else 2.dp, bottom = if (land) 0.dp else 2.dp),
                    verticalAlignment = androidx.compose.ui.Alignment.CenterVertically
                ) {
                    BasicTextField(
                        value = findQ, onValueChange = { findQ = it; findIdx = 0 }, singleLine = true,
                        textStyle = TextStyle(fontSize = 15.sp, lineHeight = 18.sp, color = MaterialTheme.colorScheme.onSurface),
                        cursorBrush = SolidColor(MaterialTheme.colorScheme.primary),
                        modifier = Modifier.weight(1f).focusRequester(findFocus)
                            .border(1.dp, MaterialTheme.colorScheme.outlineVariant, RoundedCornerShape(4.dp))
                            .padding(horizontal = 8.dp, vertical = 3.dp),
                        decorationBox = { inner ->
                            Box(contentAlignment = androidx.compose.ui.Alignment.CenterStart) {
                                if (findQ.isEmpty()) Text("Поиск по тексту", fontSize = 15.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                                inner()
                            }
                        }
                    )
                    Text(
                        when { findQuery.length < 2 -> ""; matches.isEmpty() -> "нет"; else -> "${findIdx.coerceIn(0, matches.size - 1) + 1}/${matches.size}" },
                        fontSize = 11.sp, maxLines = 1, modifier = Modifier.padding(horizontal = 4.dp)
                    )
                    val canNav = matches.isNotEmpty()
                    Box(Modifier.size(34.dp).clickable(enabled = canNav) { if (canNav) findIdx = (findIdx - 1 + matches.size) % matches.size },
                        contentAlignment = androidx.compose.ui.Alignment.Center) {
                        Text("‹", fontSize = 24.sp, color = if (canNav) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurface.copy(alpha = 0.38f))
                    }
                    Box(Modifier.size(34.dp).clickable(enabled = canNav) { if (canNav) findIdx = (findIdx + 1) % matches.size },
                        contentAlignment = androidx.compose.ui.Alignment.Center) {
                        Text("›", fontSize = 24.sp, color = if (canNav) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurface.copy(alpha = 0.38f))
                    }
                    Box(Modifier.size(34.dp).clickable { findOpen = false; findQ = ""; findIdx = 0 },
                        contentAlignment = androidx.compose.ui.Alignment.Center) { Text("✕", fontSize = 18.sp) }
                }
            } else {
                Column(
                    Modifier.fillMaxWidth()
                        .padding(top = if (land) 0.dp else 2.dp, bottom = if (land) 0.dp else 2.dp),
                    horizontalAlignment = androidx.compose.ui.Alignment.CenterHorizontally
                ) {
                val titleTxt = VerseShare.cleanTitle(book?.title ?: VerseShare.bookCode(book))
                val refTxt = v?.let { VerseShare.ref(book, it) } ?: ""
                // «ЧЧ 3.4.96-132 Лекция №226» — номер лекции берём из служебного
                // заголовка (verse.text), чтобы не занимать им отдельную строку
                val lecNum = if (lectureBook) lectureNumber(v?.text) else null
                val refLine = if (lecNum != null) "$refTxt Лекция №$lecNum" else refTxt
                if (land) {
                    Text(
                        if (refLine.isBlank()) titleTxt else "$titleTxt  $refLine",
                        maxLines = 1, overflow = TextOverflow.Ellipsis,
                        textAlign = androidx.compose.ui.text.style.TextAlign.Center,
                        style = MaterialTheme.typography.labelLarge
                    )
                } else {
                    Text(titleTxt, maxLines = 2, overflow = TextOverflow.Ellipsis,
                        textAlign = androidx.compose.ui.text.style.TextAlign.Center,
                        style = MaterialTheme.typography.titleMedium)
                    Text(refLine, textAlign = androidx.compose.ui.text.style.TextAlign.Center,
                        style = MaterialTheme.typography.labelLarge)
                }
                Row(
                    Modifier.offset(y = if (land) (-2).dp else 0.dp),
                    horizontalArrangement = Arrangement.Center,
                    verticalAlignment = androidx.compose.ui.Alignment.CenterVertically
                ) {
                    // ★ Избранное — только на книгах со стихами; повторный тап снимает
                    if (isVerseBook) {
                        FavoriteStarButton(
                            active = isFavorite,
                            style = MaterialTheme.typography.titleLarge,
                            iconSize = if (land) 15.dp else 26.dp,
                            modifier = (if (land) Modifier.size(26.dp) else Modifier)
                                .coachAnchor("vd.star"),
                            onToggle = { vm.toggleFavorite() }
                        )
                    }
                    // Закладка: тап — поставить/переставить на ТЕКУЩИЙ стих;
                    // удержание 1с — снять (вибро)
                    BookmarkButton(
                        active = v != null && bm?.verseId == v?.id,
                        style = MaterialTheme.typography.titleLarge,
                        iconSize = if (land) 15.dp else 26.dp,
                        modifier = (if (land) Modifier.size(26.dp) else Modifier)
                            .coachAnchor("vd.bookmark"),
                        onSave = { vm.setBookmark() },
                        onRemove = { vm.removeBookmark() }
                    )
                    // Аудио в шапке ленты. В постраничном режиме ту же кнопку
                    // рисует PagedHtml поверх страницы, чтобы не дублировать.
                    if (!paged && showAudio) {
                        VerseAudioButton(
                            playing = playing,
                            available = audioSrc != null,
                            onClick = { toggleAudio() },
                            modifier = Modifier.coachAnchor("vd.audio"),
                            compact = land
                        )
                    }
                    other?.let { (ov, ob) ->
                        if (land) {
                            Text(if (ob?.language == "rus") "RU" else "EN", fontSize = 11.sp,
                                color = MaterialTheme.colorScheme.primary,
                                modifier = Modifier.clickable { go(ov.id) }.padding(horizontal = 6.dp, vertical = 1.dp))
                        } else {
                            TextButton(onClick = { go(ov.id) }, contentPadding = PaddingValues(horizontal = 8.dp, vertical = 0.dp)) {
                                Text(if (ob?.language == "rus") "RU" else "EN", fontSize = 14.sp)
                            }
                        }
                    }
                    if (land) {
                        Box(Modifier.size(26.dp).coachAnchor("vd.search").clickable { findOpen = true }, contentAlignment = androidx.compose.ui.Alignment.Center) {
                            Icon(Icons.Filled.Search, contentDescription = "Поиск по главе", modifier = Modifier.size(15.dp))
                        }
                    } else {
                        IconButton(
                            onClick = { findOpen = true },
                            modifier = Modifier.coachAnchor("vd.search")
                        ) {
                            Icon(Icons.Filled.Search, contentDescription = "Поиск по главе", modifier = Modifier.size(26.dp))
                        }
                    }
                    // ⚙: тот же векторный значок и тот же размер, что у звезды —
                    // текстовый глиф и эмодзи по вертикали разъезжаются
                    if (land) {
                        Box(Modifier.size(26.dp).clickable { onSettings() }, contentAlignment = androidx.compose.ui.Alignment.Center) {
                            Icon(Icons.Filled.Settings, contentDescription = "Настройки", modifier = Modifier.size(15.dp))
                        }
                    } else {
                        IconButton(onClick = onSettings) {
                            Icon(
                                Icons.Filled.Settings,
                                contentDescription = "Настройки",
                                modifier = Modifier.size(26.dp)
                            )
                        }
                    }
                    // Постранично / лента (стихи с комментарием, лекции)
                    val togglePaged: () -> Unit = {
                        if (!paged) {
                            pagedAnchorKey =
                                listState.layoutInfo.visibleItemsInfo.firstOrNull()?.key as? String
                            modeScope.launch { vm.settings.setPagedMode(true) }
                        } else {
                            scrollTargetKey = currentPagedKey
                            modeScope.launch { vm.settings.setPagedMode(false) }
                        }
                    }
                    if (land) {
                        Box(
                            Modifier.size(26.dp).coachAnchor("vd.paged").clickable { togglePaged() },
                            contentAlignment = androidx.compose.ui.Alignment.Center
                        ) {
                            Icon(
                                imageVector = if (paged) IconPagedBook else IconScrollList,
                                contentDescription = if (paged) "Постраничный режим" else "Режим прокрутки",
                                modifier = Modifier.size(15.dp),
                                tint = if (paged) MaterialTheme.colorScheme.primary
                                else MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                    } else {
                        IconButton(
                            onClick = togglePaged,
                            modifier = Modifier.coachAnchor("vd.paged")
                        ) {
                            Icon(
                                imageVector = if (paged) IconPagedBook else IconScrollList,
                                contentDescription = if (paged) "Постраничный режим" else "Режим прокрутки",
                                modifier = Modifier.size(26.dp),
                                tint = if (paged) MaterialTheme.colorScheme.primary
                                else MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                    }
                }
            }
            }
        }
        },
        bottomBar = {
            if (!fullscreen) {
            // Компактная строка «Пред/След»: TextButton занимал 48dp при тексте 14sp.
            // В портрете — тот же приём, что в ландшафте: текст-ссылка с малым padding.
            Row(
                Modifier.fillMaxWidth().padding(
                    horizontal = if (land) 2.dp else 8.dp,
                    vertical = if (land) 0.dp else 1.dp
                ).coachAnchor("vd.prevnext"),
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                val prevColor = if (prevId != null) MaterialTheme.colorScheme.primary
                    else MaterialTheme.colorScheme.onSurface.copy(alpha = 0.38f)
                val nextColor = if (nextId != null) MaterialTheme.colorScheme.primary
                    else MaterialTheme.colorScheme.onSurface.copy(alpha = 0.38f)
                Text(
                    "← Пред",
                    fontSize = if (land) 12.sp else 14.sp,
                    modifier = Modifier.clickable(enabled = prevId != null) { go(prevId) }
                        .padding(horizontal = 8.dp, vertical = 2.dp),
                    color = prevColor
                )
                Text(
                    "След →",
                    fontSize = if (land) 12.sp else 14.sp,
                    modifier = Modifier.clickable(enabled = nextId != null) { go(nextId) }
                        .padding(horizontal = 8.dp, vertical = 2.dp),
                    color = nextColor
                )
            }
            }
        },
        // В фуллскрине шапка скрыта: кнопка аудио остаётся плавающей.
        floatingActionButton = {
            if (fullscreen && !paged && showAudio) {
                SmallFloatingActionButton(
                    onClick = { toggleAudio() },
                    modifier = Modifier.coachAnchor("vd.audio"),
                    containerColor = MaterialTheme.colorScheme.surfaceVariant,
                    contentColor = if (playing) MaterialTheme.colorScheme.primary
                    else MaterialTheme.colorScheme.onSurfaceVariant
                ) {
                    Icon(
                        imageVector = if (playing) IconStopAudio else IconListen,
                        contentDescription = if (playing) "Остановить озвучку" else "Слушать стих"
                    )
                }
            }
        }
    ) { pad ->
        val verse = v
        // Кнопки громкости — размер шрифта стиха (только пока открыт этот экран)
        val volOwner = remember { Any() }
        DisposableEffect(Unit) {
            VolumeFont.set(volOwner) { d -> scope.launch { vm.settings.bumpVerseFont(d) } }
            onDispose { VolumeFont.clear(volOwner) }
        }
        // Тап по цитате (БГ 2.13 / ШБ 1.2.3) -> тот стих; у gr://-ссылок язык зашит в URL.
        // Цели нет — тост с точной причиной (нет книги / нет стиха в книге).
        fun openRef(code: String, song: String, ch: String, txt: String, lang: String? = null) {
            scope.launch {
                val id = vm.resolveVerseRef(code, song, ch, txt, lang)
                if (id != null) onNavigate(id)
                else {
                    val b = vm.bookTitleFor(code, lang)
                    val msg = if (b == null) "Нет книги $code — импортируй её"
                    else "Нет стиха $code $song.$ch.$txt в «$b»"
                    android.widget.Toast.makeText(ctx, msg, android.widget.Toast.LENGTH_SHORT).show()
                }
            }
        }
        // Контекст лекции для голых номеров стихов («(8.134)», «1.6.82», «ЧЧ Ади Лила 1.1»):
        // песнь/глава — из самой лекции, произведение — из типа книги. Обычным книгам — null
        val lecCtx = remember(verse?.id, book?.id) {
            val k = verse?.let { com.vedalibrary.app.ui.components.VerseShare.verseKey(it) }
            val work = when (book?.id?.split("-")?.getOrNull(1)?.uppercase()) {
                "SCC" -> "CC"
                "SSB" -> "SB"
                "SBG" -> "BG"
                "SBRS" -> "BRS"
                "BBH" -> "BBH"
                else -> null
            }
            if (k != null && work != null) Triple(k.first, k.second, work) else null
        }
        // «Вопрос» из меню выделения -> редактор вопроса с цитатой
        fun askIt(q: String) {
            val vv = verse ?: return
            onAskQuestion(vv.id, com.vedalibrary.app.ui.components.VerseShare.ref(book, vv), q)
        }
        // Подсветка из поиска (?hl=): секция совпадения + доводка, чтобы совпадение
        // оказалось в видимой части (длинные секции: top.item показывает только верх).
        // Ищем по отображаемому тексту (rus = кириллица после cyrillicTranslit/Terms).
        // frac — доля позиции совпадения внутри секции (0 = начало).
        // audioSrc в КЛЮЧАХ: появление аудио-строки сдвигает номера секций вниз —
        // без пересчёта цель уезжала на секцию выше
        val hp = vm.highlightField
        val target = remember(verse?.id, hl, hp, san, tra, syn, trl, pur, book?.language, audioSrc != null) {
            data class T(val idx: Int, val frac: Float)
            if (verse == null || hl.isBlank()) T(-1, 0f)
            else {
                val gb = com.vedalibrary.app.ui.components.GbHtml
                val rus = book?.language == "rus"
                // Тексты present-секций один раз; имена = поля ?hp= из поиска.
                // audio в ключах: появление аудио-строки сдвигает номера секций.
                val names = arrayOf("sanskrit", "audio", "text", "synonyms", "translation", "purport")
                val texts = arrayOf(
                    if (san && !verse.sanskrit.isNullOrBlank()) gb.plain(verse.sanskrit) else null,
                    if (audioSrc != null) "" else null,
                    if (tra && verse.text.isNotBlank())
                        (if (rus) gb.cyrillicTranslit(verse.text) else gb.plain(verse.text)) else null,
                    if (syn && !verse.synonyms.isNullOrBlank())
                        gb.synonymLines(verse.synonyms).joinToString("\n") { line ->
                            val (w, t) = gb.splitHead(line)
                            (if (rus) com.vedalibrary.app.ui.components.IastCyrillic.convert(w) else w) + " " + t
                        } else null,
                    if (trl && !verse.translation.isNullOrBlank())
                        (if (rus) gb.cyrillicTerms(verse.translation) else gb.plain(verse.translation)) else null,
                    if (pur && !verse.purport.isNullOrBlank())
                        (if (rus) gb.cyrillicTerms(verse.purport) else gb.plain(verse.purport)) else null
                )
                val hlFold = gb.foldDia(hl).lowercase()
                fun fracAt(text: String): Float? {
                    if (text.isEmpty()) return null
                    val at = gb.foldDia(text).lowercase().indexOf(hlFold)
                    return if (at >= 0) (at.toFloat() / text.length).coerceIn(0f, 1f) else null
                }
                var res: T? = null
                // 1-й проход: поле-подсказка ?hp= — поиск нашёл слово в ЭТОЙ секции,
                // иначе первое вхождение в соседнем поле (шлока/пословник) цепляло
                // чужую секцию и скролл уезжал мимо комментария
                var idx = 0
                for (i in texts.indices) {
                    val text = texts[i] ?: continue
                    if (names[i] == hp) res = fracAt(text)?.let { T(idx, it) }
                    idx++
                }
                // 2-й проход: первая секция с совпадением (без ?hp= — как раньше)
                if (res == null) {
                    idx = 0
                    for (i in texts.indices) {
                        val text = texts[i] ?: continue
                        if (res == null) res = fracAt(text)?.let { T(idx, it) }
                        idx++
                    }
                }
                res ?: T(-1, 0f)
            }
        }
        LaunchedEffect(verse?.id, hl) {
            // takeHl: доводка только при первом входе — возврат «назад» со
            // связанного стиха не сбрасывает позицию чтения обратно к ?hl=
            if (target.idx >= 0 && vm.takeHl()) {
                try { listState.scrollToItem(target.idx) } catch (_: Exception) { return@LaunchedEffect }
                // Меряем РЕАЛЬНУЮ высоту секции и мотаем на её долю. Старая
                // эвристика «пол-экрана × доля» на длинных комментариях не
                // дотягивала — слово оставалось ниже экрана и приходилось
                // скроллить вручную. Слово целим на ~30% высоты экрана.
                var size = 0
                for (attempt in 0 until 10) {
                    val info = listState.layoutInfo.visibleItemsInfo
                        .firstOrNull { i -> i.index == target.idx }
                    if (info != null) { size = info.size; break }
                    try { kotlinx.coroutines.delay(32) } catch (_: Exception) { }
                }
                val vh = listState.layoutInfo.viewportEndOffset - listState.layoutInfo.viewportStartOffset
                val delta = size * target.frac - vh * 0.30f
                if (size > 0 && vh > 0 && delta > 0f) {
                    try { listState.scrollBy(delta) } catch (_: Exception) { }
                }
            }
        }

        LaunchedEffect(findIdx, matches, findOpen) {
            if (!findOpen || matches.isEmpty()) return@LaunchedEffect
            val (mi, mf) = matches[findIdx.coerceIn(0, matches.size - 1)]
            try { listState.scrollToItem(mi) } catch (_: Exception) { return@LaunchedEffect }
            var size = 0
            for (attempt in 0 until 10) {
                val info = listState.layoutInfo.visibleItemsInfo.firstOrNull { it.index == mi }
                if (info != null) { size = info.size; break }
                try { kotlinx.coroutines.delay(32) } catch (_: Exception) { }
            }
            val vh = listState.layoutInfo.viewportEndOffset - listState.layoutInfo.viewportStartOffset
            val delta = size * mf - vh * 0.30f
            if (size > 0 && vh > 0 && delta > 0f) { try { listState.scrollBy(delta) } catch (_: Exception) { } }
        }
        val lecRefPaged = remember(verse?.id, book?.id, syn, lecCtx) {
            val vs = verse
            if (vs != null && syn && !vs.synonyms.isNullOrBlank()) parseLectureRef(vs.synonyms!!, lecCtx)
            else null
        }
        val pagedSections = remember(verse?.id, book?.language, book?.id, lectureBook, san, tra, syn, trl, pur, align, font, lecRefPaged) {
            val vs = verse ?: return@remember emptyList()
            buildPagedSections(
                verse = vs, book = book, lectureBook = lectureBook,
                san = san, tra = tra, syn = syn && lecRefPaged == null, trl = trl, pur = pur,
                centerBlock = centerBlock, justifyBlock = justifyBlock, font = font
            )
        }
        if (verse == null) {
            Box(Modifier.padding(pad).fillMaxSize()) {
                Text(
                    // По реальному состоянию загрузки, а не по таймеру: таймер
                    // врал на медленной БД (ложное «Стих не найден»)
                    if (loaded) "Стих не найден — возможно, книга была удалена или импортирована заново под другим именем файла."
                    else "Загрузка…",
                    Modifier.padding(16.dp)
                )
            }
        }
        else if (pagedOpt == null || !posLoaded) {
            Box(Modifier.padding(pad).fillMaxSize())
        }
        else if (paged) {
            PagedHtml(
                sections = pagedSections,
                modifier = if (fullscreen) Modifier else Modifier.padding(pad),
                lineSpacing = 1.0f,
                startPage = pagedStartPage,
                startChar = pagedStartChar,
                startKey = pagedAnchorKey,
                onPageChange = { page, char, key ->
                    currentPagedKey = key
                    pagedStartPage = page
                    pagedStartChar = char
                    vm.onPaged(page, char)
                    if (pagedAnchorKey != null) pagedAnchorKey = null
                },
                fullscreen = fullscreen,
                onToggleFullscreen = { fullscreen = !fullscreen },
                onPrevVerse = { go(prevId) },
                onNextVerse = { go(nextId) },
                onSaveNote = { vm.addNote(verse!!.id, it) },
                onAsk = ::askIt,
                headerContent = if (lecRefPaged != null && verse != null) {
                    {
                        val isLecture = lectureBook
                        Row(
                            Modifier.fillMaxWidth().clickable {
                                openRef(lecRefPaged.code, lecRefPaged.song, lecRefPaged.ch, lecRefPaged.txt)
                            }.padding(vertical = if (isLecture) 4.dp else 8.dp),
                            verticalAlignment = androidx.compose.ui.Alignment.CenterVertically
                        ) {
                            Text(
                                if (isLecture) "Прочитать оригинальные стихи" else verse.synonyms!!.trim(),
                                fontWeight = if (isLecture) androidx.compose.ui.text.font.FontWeight.Normal
                                    else androidx.compose.ui.text.font.FontWeight.Bold,
                                fontSize = font.sp,
                                color = if (isLecture) MaterialTheme.colorScheme.primary
                                    else MaterialTheme.colorScheme.onSurface,
                                modifier = Modifier.weight(1f)
                            )
                            Text(
                                "→",
                                style = MaterialTheme.typography.titleLarge,
                                color = MaterialTheme.colorScheme.primary
                            )
                        }
                    }
                } else null,
                audioControl = audioControl,
            )
        }
        else LazyColumn(
            // 6dp вместо 16: больше текста на экране — как в поиске и списке главы
            (if (fullscreen) Modifier else Modifier.padding(pad)).padding(horizontal = 8.dp)
                .pointerInput(Unit) {
                    detectTapGestures(
                        onDoubleTap = { fullscreen = !fullscreen }
                    )
                }
                .pointerInput(prevId, nextId) {
                    var dx = 0f
                    detectHorizontalDragGestures(
                        onHorizontalDrag = { _, d -> dx += d },
                        onDragEnd = { if (dx < -120) go(nextId) else if (dx > 120) go(prevId); dx = 0f }
                    )
                },
            state = listState
        ) {
            if (san && !verse.sanskrit.isNullOrBlank()) item(key = "sanskrit") {
                HtmlText(verse.sanskrit!!, Modifier.fillMaxWidth().padding(vertical = 12.dp), center = true, fontSizeSp = font + 2, onSaveNote = { vm.addNote(verse.id, it) }, onAsk = ::askIt, highlight = hlActive, onDoubleTap = { fullscreen = !fullscreen })
            }
            if (audioSrc != null) item(key = "audio") {
                Row(
                    Modifier.fillMaxWidth().padding(bottom = 4.dp),
                    horizontalArrangement = Arrangement.Center
                ) {
                    // Якорь vd.audio — на иконке в шапке/PagedHtml: она есть
                    // в обоих режимах, а этот item виден только в ленте.
                    TextButton(onClick = { toggleAudio() }) {
                        Icon(
                            imageVector = if (playing) IconStopAudio else IconListen,
                            contentDescription = null,
                            modifier = Modifier.size(18.dp)
                        )
                        Spacer(Modifier.width(4.dp))
                        Text(
                            if (playing) "Стоп"
                            else if (audioSrc?.path != null) "Слушать"
                            else "Слушать (TTS)"
                        )
                    }
                }
            }
            // У лекций в text лежит «Лекция №226 по стихам 96-132» — это шапка,
            // уже показанная строкой «ЧЧ 3.4.96-132 Лекция №226» наверху
            if (tra && verse.text.isNotBlank() && !lectureBook) item(key = "text") {
                val translitHtml = remember(verse.id, book?.language) {
                    if (book?.language == "rus") GbHtml.cyrillicTranslit(verse.text) else verse.text
                }
                HtmlText(translitHtml, Modifier.fillMaxWidth().padding(vertical = 8.dp).coachAnchor("vd.text"), center = true, fontSizeSp = font, onSaveNote = { vm.addNote(verse.id, it) }, onAsk = ::askIt, highlight = hlActive, onDoubleTap = { fullscreen = !fullscreen })
            }
            if (syn && !verse.synonyms.isNullOrBlank()) item(key = "synonyms") {
                // Привязка лекции («ЧЧ 1.4.73-82») — кнопка перехода к первому стиху,
                // а не словарь (там по «ЧЧ» смотреть нечего)
                val lecRef = remember(verse.id, book?.id) {
                    parseLectureRef(verse.synonyms!!, lecCtx)
                }
                if (lecRef != null) {
                    // Для лекций ссылка «ЧЧ 3.4.96-132» дублирует шапку экрана —
                    // вместо неё одна строка-действие: к первому стиху лекции
                    val isLecture = lectureBook
                    Row(
                        Modifier.fillMaxWidth().coachAnchor("vd.synonyms").clickable {
                            openRef(lecRef.code, lecRef.song, lecRef.ch, lecRef.txt)
                        }.padding(vertical = if (isLecture) 6.dp else 10.dp),
                        verticalAlignment = androidx.compose.ui.Alignment.CenterVertically
                    ) {
                        Text(
                            if (isLecture) "Прочитать оригинальные стихи" else verse.synonyms!!.trim(),
                            fontWeight = if (isLecture) androidx.compose.ui.text.font.FontWeight.Normal
                                else androidx.compose.ui.text.font.FontWeight.Bold,
                            fontSize = font.sp,
                            color = if (isLecture) MaterialTheme.colorScheme.primary
                                else MaterialTheme.colorScheme.onSurface,
                            modifier = Modifier.weight(1f)
                        )
                        Text(
                            "→",
                            style = MaterialTheme.typography.titleLarge,
                            color = MaterialTheme.colorScheme.primary
                        )
                    }
                } else {
                    val synLines = remember(verse.id) { GbHtml.synonymLines(verse.synonyms) }
                    // Раздел пословника: межстрочный шаг как в обычных строках
                    // (−20% к прежним 3dp+темовому lineHeight — просят плотнее)
                    Column(Modifier.fillMaxWidth().padding(vertical = 8.dp).coachAnchor("vd.synonyms")) {
                        synLines.forEach { line ->
                            SynonymLine(line, font - 1, onWordClick = { w -> onWord(w, book?.language ?: "eng", book?.id?.split("-")?.getOrNull(1) ?: "") }, modifier = Modifier.fillMaxWidth().padding(vertical = 1.dp), cyrillic = book?.language == "rus", highlight = hlActive)
                        }
                    }
                }
            }
            if (trl && !verse.translation.isNullOrBlank()) item(key = "translation") {
                val translationHtml = remember(verse.id, book?.language, lectureBook) {
                    val h = if (book?.language == "rus") GbHtml.cyrillicTerms(verse.translation) else verse.translation!!
                    // «226 (3.4.96-132)» / «Лекция №226 …» в начале тела — служебная
                    // шапка файла, уже показанная сверху
                    if (lectureBook) stripLeadingLectureHeader(h) else h
                }
                val proseBody = remember(book?.id) { VerseShare.isProseBook(book?.id) }
                HtmlText(translationHtml, Modifier.fillMaxWidth().padding(top = 8.dp, bottom = if (land) 0.dp else 2.dp)
                    .then(if (lectureBook) Modifier.coachAnchor("vd.text") else Modifier), center = centerBlock && !proseBody, justify = justifyBlock, fontSizeSp = font, bold = !lectureBook && !proseBody, onSaveNote = { vm.addNote(verse.id, it) }, onAsk = ::askIt, highlight = hlActive, onVerseRef = ::openRef,
                    refSong = lecCtx?.first, refCh = lecCtx?.second, refWork = lecCtx?.third, onDoubleTap = { fullscreen = !fullscreen })
            }
            if (pur && !verse.purport.isNullOrBlank()) item(key = "purport") {
                val purportHtml = remember(verse.id, book?.language, lectureBook) {
                    val h = if (book?.language == "rus") GbHtml.cyrillicTerms(verse.purport) else verse.purport!!
                    // «Файл: 226 (3.4.96-132).docx» — тоже техническая шапка
                    if (lectureBook) stripLeadingFileLine(h) else h
                }
                val proseBody = remember(book?.id) { VerseShare.isProseBook(book?.id) }
                HtmlText(purportHtml, Modifier.fillMaxWidth().padding(top = 8.dp, bottom = if (land) 0.dp else 2.dp), center = centerBlock && !proseBody, justify = justifyBlock, fontSizeSp = font, onSaveNote = { vm.addNote(verse.id, it) }, onAsk = ::askIt, highlight = hlActive, onVerseRef = ::openRef,
                    refSong = lecCtx?.first, refCh = lecCtx?.second, refWork = lecCtx?.third, onDoubleTap = { fullscreen = !fullscreen })
            }
            item(key = "related") { RelatedSections(vm, onNavigate) }
            item(key = "similar") { SimilarSection(vm, verse, onNavigate, font) }
        }
        // Диалог нехватки TTS: вести устанавливать движок / скачивать голос
        if (ttsDlg != null) {
            val isEngine = ttsDlg == "engine"
            AlertDialog(
                onDismissRequest = { ttsDlg = null },
                title = { Text(if (isEngine) "Нет синтеза речи" else "Нет голоса хинди/санскрита") },
                text = {
                    Text(
                        (if (isEngine) "Для озвучки нужен движок синтеза речи (например Google TTS)."
                        else "Санскрит озвучивает хинди-голос (в Google TTS есть и голос санскрита). Скачай его: экран настроек речи → Google TTS → установка голосовых данных → хинди или санскрит (желательно офлайн-пакет).") +
                        (if (ttsEngines.isEmpty()) "\n\nДвижки в системе не найдены."
                        else "\n\nНайденные движки: " + ttsEngines.joinToString(", "))
                    )
                },
                confirmButton = {
                    TextButton(onClick = {
                        ttsDlg = null
                        if (isEngine) openPlayTts(ctx) else openTtsSettings(ctx)
                    }) { Text(if (isEngine) "Установить" else "Настройки речи") }
                },
                dismissButton = {
                    TextButton(onClick = {
                        ttsDlg = null
                        if (isEngine) openTtsSettings(ctx)
                    }) { Text(if (isEngine) "Настройки речи" else "Позже") }
                }
            )
        }
    }
}

/** Номер лекции из служебного заголовка («Лекция №226 по стихам 96-132» -> «226»). */
private val LEC_NUM_RE = Regex("""№\s*(\d+)""")
private fun lectureNumber(text: String?): String? =
    text?.let { LEC_NUM_RE.find(it)?.groupValues?.getOrNull(1) }

/** Ведущая служебная шапка тела лекции: «226 (3.4.96-132)», «Лекция №226 …».
 *  Убираем ТОЛЬКО в начале HTML — в середине текста это может быть по делу. */
private val LEC_HEAD_P_RE = Regex(
    """^\s*<p>\s*(?:\d+\s*\(\s*\d+\.\d+[^<]*?\)[.,]?|Лекция\s*№\s*\d+[^<]*)\s*</p>\s*""",
    setOf(RegexOption.IGNORE_CASE)
)
private val FILE_LINE_P_RE = Regex(
    """^\s*<p>\s*<i>\s*Файл:[^<]*?\.(?:docx?|txt)\s*</i>\s*</p>\s*""",
    setOf(RegexOption.IGNORE_CASE)
)

private fun stripLeading(html: String, re: Regex): String {
    var t = html
    while (true) {
        val m = re.find(t) ?: return t
        if (m.range.first != 0) return t
        t = t.removeRange(m.range)
    }
}

private fun stripLeadingLectureHeader(html: String): String = stripLeading(html, LEC_HEAD_P_RE)
private fun stripLeadingFileLine(html: String): String = stripLeading(html, FILE_LINE_P_RE)

/** Секции для постраничного режима: тот же HTML-контент, что в ленте
 *  (санскрит, транслит, пословник, перевод, комментарий), но без аудио,
 *  связанных стихов и прочих интерактивных блоков. */
private fun buildPagedSections(
    verse: com.vedalibrary.app.data.local.Verse,
    book: com.vedalibrary.app.data.local.Book?,
    lectureBook: Boolean,
    san: Boolean, tra: Boolean, syn: Boolean, trl: Boolean, pur: Boolean,
    centerBlock: Boolean, justifyBlock: Boolean, font: Float
): List<PagedHtmlSection> {
    val out = ArrayList<PagedHtmlSection>()
    val rus = book?.language == "rus"
    val proseBody = VerseShare.isProseBook(book?.id)
    if (san && !verse.sanskrit.isNullOrBlank()) {
        out += PagedHtmlSection(
            key = "sanskrit",
            text = htmlToSpanned(verse.sanskrit!!),
            center = true,
            fontSizeSp = font + 2
        )
    }
    if (tra && verse.text.isNotBlank() && !lectureBook) {
        val h = if (rus) GbHtml.cyrillicTranslit(verse.text) else verse.text
        out += PagedHtmlSection(
            key = "text",
            text = htmlToSpanned(h),
            center = true,
            fontSizeSp = font
        )
    }
    if (syn && !verse.synonyms.isNullOrBlank()) {
        val lines = GbHtml.synonymLines(verse.synonyms)
        val txt = lines.joinToString("\n") { line ->
            val (w, t) = GbHtml.splitHead(line)
            (if (rus) com.vedalibrary.app.ui.components.IastCyrillic.convert(w) else w) + " " + t
        }
        if (txt.isNotBlank()) {
            out += PagedHtmlSection(
                key = "synonyms",
                text = txt,
                fontSizeSp = font - 1
            )
        }
    }
    if (trl && !verse.translation.isNullOrBlank()) {
        val h0 = if (rus) GbHtml.cyrillicTerms(verse.translation) else verse.translation!!
        val h = if (lectureBook) stripLeadingLectureHeader(h0) else h0
        out += PagedHtmlSection(
            key = "translation",
            text = htmlToSpanned(h),
            center = centerBlock && !proseBody,
            justify = justifyBlock,
            bold = !lectureBook && !proseBody,
            fontSizeSp = font
        )
    }
    if (pur && !verse.purport.isNullOrBlank()) {
        val h0 = if (rus) GbHtml.cyrillicTerms(verse.purport) else verse.purport!!
        val h = if (lectureBook) stripLeadingFileLine(h0) else h0
        out += PagedHtmlSection(
            key = "purport",
            text = htmlToSpanned(h),
            center = centerBlock && !proseBody,
            justify = justifyBlock,
            fontSizeSp = font
        )
    }
    return out
}

/** Привязка лекции («ЧЧ 1.4.73-82», «БГ 2.13», «ШБ 1.8.34») -> цель для openRef.
 *  Диапазон режется до первого стиха («73-82» -> «73»): ведут на первый стих ссылки */
private data class LecRef(val code: String, val song: String, val ch: String, val txt: String)

private val LEC_REF_RE = Regex(
    """^\s*(?:(ЧЧ|ШБ|БГ|CC|SB|BG)\s+)?(\d{1,2})\s*[.]\s*(\d{1,3})(?:\s*[.]\s*([\d–—\-, ]+))?\s*$"""
)
private val LEC_CODE = mapOf(
    "ЧЧ" to "CC", "CC" to "CC", "ШБ" to "SB", "SB" to "SB", "БГ" to "BG", "BG" to "BG"
)

private fun parseLectureRef(
    ref: String, lecCtx: Triple<String, String, String>?
): LecRef? {
    val m = LEC_REF_RE.matchEntire(ref.trim()) ?: return null
    val code = m.groupValues[1].uppercase().let { if (it.isBlank()) null else LEC_CODE[it] }
        ?: lecCtx?.third ?: return null
    val a = m.groupValues[2]
    val b = m.groupValues[3]
    val rest = m.groupValues[4]
    val (song, ch, txtRaw) = if (rest.isBlank()) {
        // Две цифры: глава.стих в песне лекции («БГ 2.13»)
        Triple(lecCtx?.first ?: "1", a, b)
    } else {
        Triple(a, b, rest)
    }
    val txt = txtRaw.split(Regex("[-–—,\\s]+")).firstOrNull()?.trim().orEmpty()
    if (txt.isBlank()) return null
    return LecRef(code, song, ch, txt)
}

/** Play Маркет на Google TTS (движок синтеза).
 *  Если Маркета нет или ссылка мертва — запасной выход в настройки речи. */
private fun openPlayTts(ctx: Context) {
    try {
        ctx.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse("market://details?id=com.google.android.tts"))
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
    } catch (_: Exception) {
        try {
            ctx.startActivity(Intent(Intent.ACTION_VIEW,
                Uri.parse("https://play.google.com/store/apps/details?id=com.google.android.tts"))
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        } catch (_: Exception) {
            openTtsSettings(ctx)
        }
    }
}

/** Системные настройки речи (там же скачивание голосов) */
private fun openTtsSettings(ctx: Context) {
    try {
        ctx.startActivity(Intent("com.android.settings.TTS_SETTINGS")
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
    } catch (_: Exception) {
        try {
            ctx.startActivity(Intent(android.speech.tts.TextToSpeech.Engine.ACTION_INSTALL_TTS_DATA))
        } catch (_: Exception) { }
    }
}

/** Кнопка озвучки стиха: шапка ленты, страница PagedHtml и фуллскрин. */
@Composable
private fun VerseAudioButton(
    playing: Boolean,
    available: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    compact: Boolean = false,
    filled: Boolean = false
) {
    val tint = when {
        playing -> MaterialTheme.colorScheme.primary
        available -> MaterialTheme.colorScheme.onSurfaceVariant
        else -> MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.38f)
    }
    val desc = when {
        playing -> "Остановить озвучку"
        available -> "Слушать стих"
        else -> "Аудио недоступно"
    }
    val icon: @Composable () -> Unit = {
        Icon(
            imageVector = if (playing) IconStopAudio else IconListen,
            contentDescription = desc,
            tint = tint,
            modifier = Modifier.size(if (compact) 15.dp else 26.dp)
        )
    }
    if (compact) {
        Box(
            modifier.size(26.dp).clickable { onClick() },
            contentAlignment = androidx.compose.ui.Alignment.Center
        ) { icon() }
    } else if (filled) {
        Surface(
            modifier = modifier,
            shape = RoundedCornerShape(24.dp),
            color = MaterialTheme.colorScheme.surface.copy(alpha = 0.92f),
            tonalElevation = 2.dp
        ) {
            IconButton(onClick = onClick) { icon() }
        }
    } else {
        IconButton(onClick = onClick, modifier = modifier) { icon() }
    }
}

/** Сворачиваемая секция карточки стиха */
@Composable
private fun VerseSection(title: String, font: Float, defaultOpen: Boolean = true, content: @Composable () -> Unit) {
    var open by remember(title, defaultOpen) { mutableStateOf(defaultOpen) }
    Card(Modifier.fillMaxWidth().padding(vertical = 6.dp)) {
        Column(Modifier.padding(12.dp)) {
            Row(Modifier.fillMaxWidth().clickable { open = !open }, horizontalArrangement = Arrangement.SpaceBetween) {
                Text(title, style = MaterialTheme.typography.titleMedium)
                Text(if (open) "▾" else "▸", style = MaterialTheme.typography.titleMedium)
            }
            if (open) { Spacer(Modifier.height(6.dp)); content() }
        }
    }
}

/** Связанные стихи (ссылки из комментариев + упоминания) и другие переводы */
@Composable
private fun RelatedSections(vm: VerseDetailViewModel, onNavigate: (String) -> Unit) {
    val out by vm.relatedOut.collectAsState(emptyList())
    val inc by vm.relatedIn.collectAsState(emptyList())
    if (out.isNotEmpty()) {
        Card(Modifier.fillMaxWidth().padding(vertical = 6.dp).coachAnchor("vd.refs")) {
            Column(Modifier.padding(12.dp)) {
                Text("Цитаты в этом стихе", style = MaterialTheme.typography.titleMedium)
                out.forEach { r ->
                    val t = r.targetVerseId
                    if (t != null) {
                        ListItem(
                            headlineContent = { Text("→ ${r.targetRef ?: r.label}") },
                            supportingContent = { if (!r.snippet.isNullOrBlank()) Text(r.snippet!!, maxLines = 2) },
                            trailingContent = { Text("›", style = MaterialTheme.typography.titleLarge) },
                            modifier = Modifier.clickable { onNavigate(t) }
                        )
                    } else {
                        Text("→ ${r.label}", modifier = Modifier.fillMaxWidth().padding(vertical = 4.dp))
                    }
                }
            }
        }
    }
    if (inc.isNotEmpty()) {
        Card(Modifier.fillMaxWidth().padding(vertical = 6.dp)
            .then(if (out.isEmpty()) Modifier.coachAnchor("vd.refs") else Modifier)) {
            Column(Modifier.padding(12.dp)) {
                Text("Где цитировался данный стих (${inc.size})", style = MaterialTheme.typography.titleMedium)
                inc.take(20).forEach { r ->
                    val t = r.targetVerseId
                    if (t != null) {
                        ListItem(
                            headlineContent = { Text("→ ${r.targetRef ?: r.label}") },
                            supportingContent = { if (!r.snippet.isNullOrBlank()) Text(r.snippet!!, maxLines = 2) },
                            trailingContent = { Text("›", style = MaterialTheme.typography.titleLarge) },
                            modifier = Modifier.clickable { onNavigate(t) }
                        )
                    } else {
                        Text("→ ${r.label}", modifier = Modifier.fillMaxWidth().padding(vertical = 4.dp))
                    }
                }
            }
        }
    }
}

/** Похожие стихи главы: только номера, схлопнуто по умолчанию.
 *  Подбор — в Default-потоке (токенизация всей главы), не на Main. */
@Composable
private fun SimilarSection(vm: VerseDetailViewModel, cur: com.vedalibrary.app.data.local.Verse, onNavigate: (String) -> Unit, font: Float) {
    val siblings by vm.siblings.collectAsState(emptyList())
    var sim by remember(cur.id) { mutableStateOf(emptyList<com.vedalibrary.app.ui.vm.VerseItem>()) }
    LaunchedEffect(cur.id, siblings) {
        sim = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.Default) {
            vm.similar(cur, siblings)
        }
    }
    if (sim.isNotEmpty()) {
        VerseSection("Похожие в главе (${sim.size})", font, defaultOpen = false) {
            Column {
                sim.forEach { sv ->
                    ListItem(
                        headlineContent = { Text(sv.ref) },
                        modifier = Modifier.clickable { onNavigate(sv.row.id) }
                    )
                }
            }
        }
    }
}
