package com.vedalibrary.app.data.settings

import android.content.Context
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flowOf
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Позиция чтения, переживающая смерть процесса (EMUI/Huawei чистит приложение
 * при выключении экрана). Хранится синхронно в SharedPreferences, чтобы:
 * 1) чтение в ViewModel.init было мгновенным (без асинхронного кадра с 0);
 * 2) commit() в ON_STOP гарантированно сбрасывал данные на диск до заморозки процесса.
 */
@Singleton
class ReadingPositions @Inject constructor(@ApplicationContext ctx: Context) {
    data class Pos(
        val index: Int = 0,
        val offset: Int = 0,
        val page: Int = 0,
        val char: Int = -1
    )

    private val prefs = ctx.getSharedPreferences("reading_positions", Context.MODE_PRIVATE)

    private fun key(id: String) = "pos:$id"

    fun loadSync(id: String): Pos? {
        if (id.isBlank()) return null
        return try {
            decode(prefs.getString(key(id), null))
        } catch (_: Exception) {
            null
        }
    }

    suspend fun load(id: String): Pos? = loadSync(id)

    fun flow(id: String): Flow<Pos?> = flowOf(loadSync(id))

    /** Синхронная запись на диск — вызывается из ON_STOP / onDispose. */
    fun saveNow(id: String, pos: Pos) {
        if (id.isBlank()) return
        try {
            prefs.edit().putString(key(id), encode(pos)).commit()
        } catch (_: Exception) { }
    }

    suspend fun save(id: String, pos: Pos) {
        if (id.isBlank()) return
        try {
            prefs.edit().putString(key(id), encode(pos)).apply()
        } catch (_: Exception) { }
    }

    private fun encode(p: Pos): String = "${p.index}|${p.offset}|${p.page}|${p.char}"

    private fun decode(raw: String?): Pos? {
        if (raw.isNullOrBlank()) return null
        val a = raw.split("|")
        if (a.size < 4) return null
        return Pos(
            index = a[0].toIntOrNull() ?: 0,
            offset = a[1].toIntOrNull() ?: 0,
            page = a[2].toIntOrNull() ?: 0,
            char = a[3].toIntOrNull() ?: -1
        )
    }
}
