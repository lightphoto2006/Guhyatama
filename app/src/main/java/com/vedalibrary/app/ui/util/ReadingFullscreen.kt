package com.vedalibrary.app.ui.util

import androidx.compose.runtime.mutableStateOf

/** Активен ли фулскрин-режим чтения. Внешняя навигация (NavGraph) скрывает нижнюю панель,
 *  пока флаг true. Ставит ChapterScreen / VerseDetailScreen, читает VedaNavGraph. */
object ReadingFullscreen {
    val active = mutableStateOf(false)
    /** Перенос фулскрина при свайпе на соседний стих/лекцию (replace в NavGraph). */
    var keepOnReplace: Boolean = false
}
