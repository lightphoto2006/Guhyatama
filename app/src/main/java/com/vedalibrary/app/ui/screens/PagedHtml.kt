package com.vedalibrary.app.ui.screens

import android.os.Build
import android.text.SpannableString
import android.view.Gravity
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.pager.VerticalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.text.HtmlCompat
import com.vedalibrary.app.ui.components.GbHtml
import com.vedalibrary.app.ui.components.JustifyTextView
import com.vedalibrary.app.ui.components.enableNoteSelection
import com.vedalibrary.app.ui.components.newJustifyTextView
import com.vedalibrary.app.ui.theme.readTypeface
import kotlinx.coroutines.launch

/** Один блок постраничного текста. Ключ совпадает с ключом item в LazyColumn:
 *  по нему переключаемся между лентой и страницами без потери места. */
internal data class PagedHtmlSection(
    val key: String,
    val text: CharSequence,
    val center: Boolean = false,
    val justify: Boolean = false,
    val bold: Boolean = false,
    val fontSizeSp: Float
)

/** HTML -> Spanned с сохранением курсива/жирного/абзацев (как HtmlText). */
internal fun htmlToSpanned(html: String): CharSequence = try {
    GbHtml.normalizeSpanned(
        HtmlCompat.fromHtml(GbHtml.rich(html), HtmlCompat.FROM_HTML_MODE_LEGACY, null, null).trim()
    )
} catch (_: Exception) {
    SpannableString(GbHtml.plain(html))
}

private data class PagedBlock(
    val key: String,
    val startChar: Int,
    val text: CharSequence,
    val center: Boolean,
    val justify: Boolean,
    val bold: Boolean,
    val fontSizeSp: Float,
    val heightPx: Int,
    val softBreaks: Set<Int> = emptySet(),
    val justifyLastLine: Boolean = false
)

private data class HtmlPage(
    val key: String,
    val startChar: Int,
    val blocks: List<PagedBlock>
)

/**
 * Постраничное чтение произвольного набора HTML-секций (стих + комментарий,
 * лекция). Секции упаковываются подряд на одну страницу до заполнения высоты,
 * с переносами слов по слогам и оправкой по ширине.
 * Горизонтальный свайп переключает соседние стихи/лекции, двойной тап — фулскрин.
 */
@Composable
internal fun PagedHtml(
    sections: List<PagedHtmlSection>,
    modifier: Modifier,
    lineSpacing: Float = 1.0f,
    startPage: Int,
    startChar: Int,
    startKey: String?,
    onPageChange: (page: Int, char: Int, key: String) -> Unit,
    fullscreen: Boolean,
    onToggleFullscreen: () -> Unit,
    onPrevVerse: () -> Unit = {},
    onNextVerse: () -> Unit = {},
    onSaveNote: ((String) -> Unit)? = null,
    onAsk: ((String) -> Unit)? = null,
    headerContent: (@Composable () -> Unit)? = null,
    /** Постоянная кнопка озвучки поверх страницы (не привязана к page 0). */
    audioControl: (@Composable () -> Unit)? = null,
) {
    if (sections.isEmpty()) return
    val density = LocalDensity.current
    val ctx = LocalContext.current
    val onVar = MaterialTheme.colorScheme.onSurfaceVariant
    val onVarArgb = onVar.toArgb()
    val bgArgb = MaterialTheme.colorScheme.background.toArgb()
    val topPad = 14.dp
    val botPad = if (fullscreen) 14.dp else 22.dp
    val sectionGapPx = with(density) { 8.dp.toPx() }.toInt()
    var headerHeightPx by remember(headerContent != null) { mutableStateOf(0) }

    BoxWithConstraints(modifier.fillMaxSize()) {
        val padH = with(density) { 8.dp.toPx() }.toInt()
        val padTop = with(density) { topPad.toPx() }.toInt()
        val padBot = with(density) { botPad.toPx() }.toInt()
        val availW = (constraints.maxWidth - 2 * padH).coerceAtLeast(1)
        val availH = (constraints.maxHeight - padTop - padBot).coerceAtLeast(1)

        val pages = remember(sections, availW, availH, lineSpacing, bgArgb, onVarArgb, headerHeightPx) {
            buildHtmlPages(
                ctx = ctx,
                sections = sections,
                widthPx = availW,
                heightPx = availH,
                firstPageHeaderPx = if (headerContent != null) headerHeightPx else 0,
                sectionGapPx = sectionGapPx,
                lineSpacing = lineSpacing,
                bgArgb = bgArgb,
                textColorArgb = onVarArgb
            )
        }
        if (pages.isEmpty()) return@BoxWithConstraints

        val initial = remember(pages, startKey, startPage, startChar) {
            when {
                startKey != null -> pages.indexOfFirst { it.key == startKey }.takeIf { it >= 0 }
                startChar >= 0 -> pages.indexOfLast { it.startChar <= startChar }.takeIf { it >= 0 }
                else -> null
            } ?: startPage.coerceIn(0, pages.lastIndex)
        }
        val pagerState = rememberPagerState(pageCount = { pages.size }, initialPage = initial)
        LaunchedEffect(pages, startKey) {
            val target = when {
                startKey != null -> pages.indexOfFirst { it.key == startKey }
                startChar >= 0 -> pages.indexOfLast { it.startChar <= startChar }
                else -> -1
            }
            if (target >= 0) pagerState.scrollToPage(target.coerceIn(0, pages.lastIndex))
        }
        LaunchedEffect(pagerState.currentPage, pages.size) {
            if (pages.isNotEmpty()) {
                val p = pagerState.currentPage.coerceIn(0, pages.lastIndex)
                val pg = pages[p]
                onPageChange(p, pg.startChar, pg.key)
            }
        }
        val scope = rememberCoroutineScope()
        val latestPrev by rememberUpdatedState(onPrevVerse)
        val latestNext by rememberUpdatedState(onNextVerse)
        val latestToggleFs by rememberUpdatedState(onToggleFullscreen)
        val noteCb = rememberUpdatedState(onSaveNote)
        val askCb = rememberUpdatedState(onAsk)

        Box(
            Modifier
                .fillMaxSize()
                .pointerInput(Unit) {
                    var dx = 0f
                    detectHorizontalDragGestures(
                        onDragStart = { dx = 0f },
                        onHorizontalDrag = { _, d -> dx += d },
                        onDragEnd = {
                            val threshold = 48.dp.toPx()
                            if (dx < -threshold) latestNext()
                            else if (dx > threshold) latestPrev()
                            dx = 0f
                        }
                    )
                }
        ) {
            VerticalPager(state = pagerState, modifier = Modifier.fillMaxSize()) { p ->
                val page = pages[p]
                Column(
                    Modifier
                        .fillMaxSize()
                        .pointerInput(Unit) {
                            detectTapGestures(onDoubleTap = { latestToggleFs() })
                        }
                        .padding(start = 8.dp, end = 8.dp, top = topPad, bottom = botPad)
                ) {
                    if (p == 0 && headerContent != null) {
                        Box(
                            Modifier
                                .fillMaxWidth()
                                .onSizeChanged { if (it.height != headerHeightPx) headerHeightPx = it.height }
                                .padding(bottom = 6.dp)
                        ) {
                            headerContent()
                        }
                    }
                    page.blocks.forEachIndexed { idx, block ->
                        if (idx > 0) Spacer(Modifier.height(8.dp))
                        AndroidView(
                            modifier = Modifier.fillMaxWidth(),
                            factory = { c ->
                                newJustifyTextView(c).apply {
                                    enableNoteSelection(noteCb, askCb)
                                }
                            },
                            update = { tv ->
                                tv.onDoubleTap = { latestToggleFs() }
                                bindBlock(tv, block, onVarArgb, bgArgb, lineSpacing)
                            }
                        )
                    }
                }
            }
            // Тап-зоны по краям: листание без свайпа + переход на соседний стих на краях
            Box(
                Modifier
                    .align(Alignment.CenterStart)
                    .width(64.dp)
                    .fillMaxHeight()
                    .clickable(
                        interactionSource = remember { MutableInteractionSource() },
                        indication = null
                    ) {
                        if (pagerState.currentPage > 0) {
                            scope.launch { pagerState.animateScrollToPage(pagerState.currentPage - 1) }
                        } else {
                            latestPrev()
                        }
                    }
            )
            Box(
                Modifier
                    .align(Alignment.CenterEnd)
                    .width(64.dp)
                    .fillMaxHeight()
                    .clickable(
                        interactionSource = remember { MutableInteractionSource() },
                        indication = null
                    ) {
                        if (pagerState.currentPage < pages.size - 1) {
                            scope.launch { pagerState.animateScrollToPage(pagerState.currentPage + 1) }
                        } else {
                            latestNext()
                        }
                    }
            )
            if (!fullscreen) Text(
                "${pagerState.currentPage + 1}/${pages.size}",
                modifier = Modifier.align(Alignment.BottomCenter).padding(bottom = 4.dp),
                style = MaterialTheme.typography.labelSmall,
                color = onVar,
            )
            // Озвучка доступна на любой странице, а не только на первой:
            // в постраничном режиме текстовой кнопки из ленты нет.
            if (audioControl != null) {
                Box(
                    Modifier
                        .align(Alignment.TopEnd)
                        .padding(top = 6.dp, end = 6.dp)
                ) { audioControl() }
            }
        }
    }
}

private fun bindBlock(
    tv: JustifyTextView,
    block: PagedBlock,
    textColorArgb: Int,
    bgArgb: Int,
    lineSpacing: Float
) {
    tv.setTextSize(android.util.TypedValue.COMPLEX_UNIT_SP, block.fontSizeSp)
    tv.setTextColor(textColorArgb)
    tv.setLineSpacing(0f, lineSpacing)
    readTypeface(tv.context, block.bold)?.let { tv.typeface = it }
        ?: tv.setTypeface(
            null,
            if (block.bold) android.graphics.Typeface.BOLD else android.graphics.Typeface.NORMAL
        )
    tv.gravity = if (block.center) Gravity.CENTER_HORIZONTAL else Gravity.START
    tv.textAlignment =
        if (block.center) android.view.View.TEXT_ALIGNMENT_CENTER
        else android.view.View.TEXT_ALIGNMENT_INHERIT
    tv.hyphenationFrequency = android.text.Layout.HYPHENATION_FREQUENCY_NONE
    tv.justifyManual = block.justify && !block.center
    // Текст уже содержит слоговые переносы с этапа замера
    tv.wrapHyphens = false
    tv.prewrappedSoftBreaks = block.softBreaks
    tv.justifyLastLine = block.justifyLastLine
    tv.eraseArgb = bgArgb
    if (Build.VERSION.SDK_INT >= 26) {
        tv.breakStrategy = android.graphics.text.LineBreaker.BREAK_STRATEGY_SIMPLE
        tv.justificationMode = android.graphics.text.LineBreaker.JUSTIFICATION_MODE_NONE
    }
    if (tv.getTag() !== block.text) {
        tv.setTag(block.text)
        tv.text = block.text
    }
}

private fun buildHtmlPages(
    ctx: android.content.Context,
    sections: List<PagedHtmlSection>,
    widthPx: Int,
    heightPx: Int,
    firstPageHeaderPx: Int,
    sectionGapPx: Int,
    lineSpacing: Float,
    bgArgb: Int,
    textColorArgb: Int
): List<HtmlPage> {
    if (widthPx <= 0 || heightPx <= 0) return emptyList()
    val pages = ArrayList<HtmlPage>()
    var curBlocks = ArrayList<PagedBlock>()
    var curH = 0
    var pageAvailH = (heightPx - firstPageHeaderPx).coerceAtLeast(1)

    fun flushPage() {
        if (curBlocks.isNotEmpty()) {
            val first = curBlocks.first()
            pages.add(HtmlPage(first.key, first.startChar, curBlocks))
            curBlocks = ArrayList()
            curH = 0
            pageAvailH = heightPx
        }
    }

    var sectionOffset = 0
    for (section in sections) {
        val src = section.text
        if (src.isBlank()) {
            sectionOffset += src.length
            continue
        }
        val tv = newJustifyTextView(ctx)
        tv.setTextIsSelectable(false)
        tv.setPadding(0, 0, 0, 0)
        tv.hyphenationFrequency = android.text.Layout.HYPHENATION_FREQUENCY_NONE
        tv.setTextSize(android.util.TypedValue.COMPLEX_UNIT_SP, section.fontSizeSp)
        tv.setTextColor(textColorArgb)
        tv.setLineSpacing(0f, lineSpacing)
        readTypeface(ctx, section.bold)?.let { tv.typeface = it }
            ?: tv.setTypeface(
                null,
                if (section.bold) android.graphics.Typeface.BOLD else android.graphics.Typeface.NORMAL
            )
        tv.gravity = if (section.center) Gravity.CENTER_HORIZONTAL else Gravity.START
        tv.textAlignment =
            if (section.center) android.view.View.TEXT_ALIGNMENT_CENTER
            else android.view.View.TEXT_ALIGNMENT_INHERIT
        val useJustify = section.justify && !section.center
        tv.justifyManual = useJustify
        tv.wrapHyphens = useJustify
        tv.eraseArgb = bgArgb
        if (Build.VERSION.SDK_INT >= 26) {
            tv.breakStrategy = android.graphics.text.LineBreaker.BREAK_STRATEGY_SIMPLE
            tv.justificationMode = android.graphics.text.LineBreaker.JUSTIFICATION_MODE_NONE
        }
        tv.setText(src, android.widget.TextView.BufferType.SPANNABLE)
        tv.measure(
            android.view.View.MeasureSpec.makeMeasureSpec(widthPx, android.view.View.MeasureSpec.EXACTLY),
            android.view.View.MeasureSpec.makeMeasureSpec(0, android.view.View.MeasureSpec.UNSPECIFIED)
        )
        val l = tv.layout
        if (l == null || l.lineCount == 0) {
            sectionOffset += src.length
            continue
        }
        val mod = tv.text
        val softBreaksAll = tv.currentSoftBreaks()
        var line = 0
        while (line < l.lineCount) {
            val needGap = if (curBlocks.isNotEmpty()) sectionGapPx else 0
            val firstLineH = l.getLineBottom(line) - l.getLineTop(line)
            if (curBlocks.isNotEmpty() && curH + needGap + firstLineH > pageAvailH) {
                flushPage()
            }
            val availHere = (pageAvailH - curH - (if (curBlocks.isNotEmpty()) sectionGapPx else 0)).coerceAtLeast(1)
            val top = l.getLineTop(line)
            var end = line + 1
            while (end < l.lineCount && l.getLineBottom(end) - top <= availHere) {
                end++
            }
            val s = l.getLineStart(line)
            val e = l.getLineEnd(end - 1)
            val blockH = (l.getLineBottom(end - 1) - top).coerceAtLeast(1)
            if (e > s) {
                val chunk = SpannableString(mod.subSequence(s, e))
                if (chunk.isNotBlank()) {
                    val gap = if (curBlocks.isNotEmpty()) sectionGapPx else 0
                    val chunkBreaks = softBreaksAll.filter { it in s until e }.map { it - s }.toSet()
                    val lastLineContinues = end < l.lineCount &&
                        (mod[e - 1] != '\n' || (e - 1) in softBreaksAll)
                    curBlocks.add(
                        PagedBlock(
                            key = section.key,
                            startChar = sectionOffset + s,
                            text = chunk,
                            center = section.center,
                            justify = section.justify,
                            bold = section.bold,
                            fontSizeSp = section.fontSizeSp,
                            heightPx = blockH,
                            softBreaks = chunkBreaks,
                            justifyLastLine = lastLineContinues
                        )
                    )
                    curH += gap + blockH
                }
            }
            line = end
            if (line < l.lineCount) {
                flushPage()
            }
        }
        sectionOffset += src.length
    }
    flushPage()
    return pages
}
