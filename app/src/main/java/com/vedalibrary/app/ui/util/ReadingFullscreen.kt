package com.vedalibrary.app.ui.util

import androidx.compose.runtime.mutableStateOf

/** Активен ли фулскрин-режим чтения. Внешняя навигация (NavGraph) скрывает нижнюю панель,
 *  пока флаг true. Ставит ChapterScreen, читает VedaNavGraph. */
object ReadingFullscreen {
    val active = mutableStateOf(false)
}