package com.vedalibrary.app.ui.coach

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.RoundRect
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathFillType
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.delay
import kotlinx.coroutines.withTimeoutOrNull
import kotlin.math.roundToInt

/**
 * Полноэкранный скрим + «вырез» вокруг якоря и карточка подсказки.
 * Рисуется в root Box, поэтому координаты реестра (boundsInRoot) совпадают.
 */
@Composable
fun CoachOverlay(
    step: CoachStep?,
    index: Int,
    total: Int,
    registry: CoachRegistry,
    onPrev: () -> Unit,
    onNext: () -> Unit,
    onSkip: () -> Unit,
    onFinish: () -> Unit
) {
    if (step == null) return

    BackHandler {
        if (index <= 0) onSkip() else onPrev()
    }

    val key = step.targetKey
    val liveTarget = key
        ?.let { registry.bounds[it] }
        ?.takeIf { it.width > 0f && it.height > 0f }

    // Ждём появления якоря (новый экран/секция успевают разложиться),
    // иначе показываем подсказку по центру. 1.2 с — с запасом на прокрутку/анимации.
    var settled by remember(step.id) { mutableStateOf(key == null) }
    LaunchedEffect(step.id, key) {
        if (key != null) {
            withTimeoutOrNull(1200) {
                while (true) {
                    val r = registry.bounds[key]
                    if (r != null && r.width > 0f && r.height > 0f) break
                    registry.scrollTo(key)
                    delay(120)
                }
            }
            settled = true
        }
    }
    val target = liveTarget
    val showTip = target != null || settled

    BoxWithConstraints(Modifier.fillMaxSize()) {
        val density = LocalDensity.current
        val screenW = with(density) { maxWidth.toPx() }
        val screenH = with(density) { maxHeight.toPx() }
        val margin = with(density) { 12.dp.toPx() }
        // Высота тела подсказки зависит от экрана: в ландшафте/при крупном шрифте
        // тело скроллится, а кнопки остаются видимыми.
        val bodyMaxH = with(density) { (screenH * 0.5f).toDp() }.coerceAtMost(220.dp)

        Scrim(target)

        var tipSize by remember { mutableStateOf(IntSize.Zero) }
        val bodyScroll = rememberScrollState()
        LaunchedEffect(step.id) { bodyScroll.scrollTo(0) }

        val tipW = tipSize.width.toFloat()
        val tipH = tipSize.height.toFloat()
        val placeAbove = when (step.placement) {
            CoachPlacement.Above -> true
            CoachPlacement.Below -> false
            CoachPlacement.Auto -> target != null && target.center.y > screenH / 2f
        }
        val x = if (target == null) {
            (screenW - tipW) / 2f
        } else {
            (target.center.x - tipW / 2f).coerceIn(margin, (screenW - tipW - margin).coerceAtLeast(margin))
        }
        val y = when {
            target == null -> (screenH - tipH) / 2f
            placeAbove -> (target.top - tipH - margin)
                .coerceIn(margin, (screenH - tipH - margin).coerceAtLeast(margin))
            else -> (target.bottom + margin)
                .coerceIn(margin, (screenH - tipH - margin).coerceAtLeast(margin))
        }

        if (showTip) Surface(
            shape = RoundedCornerShape(16.dp),
            color = MaterialTheme.colorScheme.surface,
            tonalElevation = 6.dp,
            shadowElevation = 10.dp,
            modifier = Modifier
                .onSizeChanged { tipSize = it }
                .offset { IntOffset(x.roundToInt(), y.roundToInt()) }
                .fillMaxWidth(0.9f)
                .widthIn(max = 420.dp)
                .semantics { liveRegion = LiveRegionMode.Polite }
        ) {
            Column(Modifier.padding(16.dp)) {
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        "${index + 1}/$total",
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    Spacer(Modifier.weight(1f))
                    TextButton(
                        onClick = onSkip,
                        modifier = Modifier.semantics { contentDescription = "Пропустить обучение" }
                    ) { Text("Пропустить") }
                }
                Text(
                    step.title,
                    style = MaterialTheme.typography.titleMedium,
                    modifier = Modifier.semantics { heading() }
                )
                Spacer(Modifier.height(6.dp))
                Text(
                    step.body,
                    style = MaterialTheme.typography.bodyMedium,
                    modifier = Modifier
                        .heightIn(max = bodyMaxH)
                        .verticalScroll(bodyScroll)
                )
                Spacer(Modifier.height(8.dp))
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    TextButton(
                        onClick = onPrev,
                        enabled = index > 0,
                        modifier = Modifier.semantics { contentDescription = "Назад" }
                    ) { Text("Назад") }
                    Spacer(Modifier.weight(1f))
                    if (index == total - 1) {
                        Button(
                            onClick = onFinish,
                            modifier = Modifier.semantics { contentDescription = "Завершить обучение" }
                        ) { Text("Готово") }
                    } else {
                        Button(
                            onClick = onNext,
                            modifier = Modifier.semantics { contentDescription = "Далее" }
                        ) { Text("Далее") }
                    }
                }
            }
        }
    }
}

/**
 * Скрим с дыркой. EvenOdd надёжнее BlendMode.Clear: не нужен offscreen-слой
 * и нет риска «проткнуть» окно до чёрного.
 */
@Composable
private fun Scrim(target: Rect?) {
    val scrim = MaterialTheme.colorScheme.scrim.copy(alpha = 0.62f)
    val accent = MaterialTheme.colorScheme.primary
    Canvas(
        Modifier
            .fillMaxSize()
            .pointerInput(Unit) {
                awaitPointerEventScope {
                    while (true) {
                        // Тап/свайп по скриму не должен доходить до UI под ним
                        // и не должен листать тур.
                        awaitPointerEvent().changes.forEach { it.consume() }
                    }
                }
            }
    ) {
        val r = 12.dp.toPx()
        val full = Rect(0f, 0f, size.width, size.height)
        val hole = target?.intersect(full)?.takeIf { it.width > 0f && it.height > 0f }
        val path = Path().apply {
            fillType = PathFillType.EvenOdd
            addRect(full)
            hole?.let { addRoundRect(RoundRect(it, CornerRadius(r))) }
        }
        drawPath(path, scrim)
        if (hole != null) {
            drawRoundRect(
                color = accent,
                topLeft = Offset(hole.left, hole.top),
                size = hole.size,
                cornerRadius = CornerRadius(r),
                style = Stroke(width = 2.dp.toPx())
            )
        }
    }
}
