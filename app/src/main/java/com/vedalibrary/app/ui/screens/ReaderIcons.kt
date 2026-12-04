package com.vedalibrary.app.ui.screens

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.vector.path
import androidx.compose.ui.unit.dp

/** Общие иконки режимов чтения: глава и экран стиха/лекции. */
internal val IconPagedBook: ImageVector by lazy {
    ImageVector.Builder(
        name = "PagedBook",
        defaultWidth = 24.dp,
        defaultHeight = 24.dp,
        viewportWidth = 24f,
        viewportHeight = 24f
    ).apply {
        val stroke = SolidColor(Color.Black)
        path(
            stroke = stroke,
            strokeLineWidth = 1.9f,
            strokeLineCap = StrokeCap.Round,
            strokeLineJoin = StrokeJoin.Round
        ) {
            // Левая и правая страницы раскрытой книги + корешок
            moveTo(12f, 6f)
            curveTo(10f, 4.5f, 6.5f, 4f, 3f, 4.5f)
            lineTo(3f, 18.5f)
            curveTo(6.5f, 18f, 10f, 18.5f, 12f, 20f)
            moveTo(12f, 6f)
            curveTo(14f, 4.5f, 17.5f, 4f, 21f, 4.5f)
            lineTo(21f, 18.5f)
            curveTo(17.5f, 18f, 14f, 18.5f, 12f, 20f)
            moveTo(12f, 6f)
            lineTo(12f, 20f)
            // Строки текста на страницах
            moveTo(5.5f, 9f); lineTo(9.5f, 9f)
            moveTo(5.5f, 12f); lineTo(9.5f, 12f)
            moveTo(5.5f, 15f); lineTo(9.5f, 15f)
            moveTo(14.5f, 9f); lineTo(18.5f, 9f)
            moveTo(14.5f, 12f); lineTo(18.5f, 12f)
            moveTo(14.5f, 15f); lineTo(18.5f, 15f)
        }
    }.build()
}

internal val IconScrollList: ImageVector by lazy {
    ImageVector.Builder(
        name = "ScrollList",
        defaultWidth = 24.dp,
        defaultHeight = 24.dp,
        viewportWidth = 24f,
        viewportHeight = 24f
    ).apply {
        val stroke = SolidColor(Color.Black)
        path(
            stroke = stroke,
            strokeLineWidth = 1.9f,
            strokeLineCap = StrokeCap.Round,
            strokeLineJoin = StrokeJoin.Round
        ) {
            // Строки непрерывной ленты
            moveTo(4f, 6f); lineTo(13f, 6f)
            moveTo(4f, 10f); lineTo(13f, 10f)
            moveTo(4f, 14f); lineTo(13f, 14f)
            moveTo(4f, 18f); lineTo(11f, 18f)
            // Двойная вертикальная стрелка прокрутки
            moveTo(18f, 5.5f); lineTo(18f, 18.5f)
            moveTo(15.5f, 8f); lineTo(18f, 5.5f); lineTo(20.5f, 8f)
            moveTo(15.5f, 16f); lineTo(18f, 18.5f); lineTo(20.5f, 16f)
        }
    }.build()
}
