package com.vedalibrary.app.ui.coach

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import androidx.navigation.NavHostController
import com.vedalibrary.app.data.local.AppDatabase
import com.vedalibrary.app.data.settings.ReaderSettings
import com.vedalibrary.app.ui.navigation.Routes
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import javax.inject.Inject

/**
 * Состояние тура. ViewModel, чтобы тур переживал поворот экрана:
 * NavController пересоздаётся, а attach() подхватывает новый.
 */
@HiltViewModel
class CoachController @Inject constructor(
    private val settings: ReaderSettings,
    private val db: AppDatabase,
    private val resolver: CoachDataResolver
) : ViewModel() {
    private var nav: NavHostController? = null

    /** Данные для автозапуска и gating шагов M1. */
    val tourVersion: Flow<Int> = settings.tourVersion
    val hasBooks: Flow<Boolean> = db.library().booksFlow().map { it.isNotEmpty() }
    val hasBookmarks: Flow<Boolean> = db.library().bookmarkedBooks().map { it.isNotEmpty() }

    var active by mutableStateOf(false)
        private set
    var index by mutableStateOf(0)
        private set
    var steps by mutableStateOf<List<CoachStep>>(emptyList())
        private set

    private var seenPersisted = false
    private var starting = false

    val current: CoachStep? get() = steps.getOrNull(index)

    /** Вызывается из NavGraph: после поворота подхватывает новый NavController. */
    fun attach(nav: NavHostController) {
        this.nav = nav
        if (active) navigateTo(current)
    }

    /**
     * Запуск тура. Данные читалки подбираются в фоне (Room), поэтому шаги
     * появляются чуть позже; на пустой библиотеке тур стартует сразу с M1-шагами.
     */
    fun start(hasBooks: Boolean, hasBookmarks: Boolean) {
        if (starting || active) return
        starting = true
        viewModelScope.launch {
            val data = runCatching { resolver.resolve() }.getOrNull()
            steps = CoachTour.steps(hasBooks, hasBookmarks, data)
            starting = false
            if (steps.isEmpty()) return@launch
            seenPersisted = false
            index = 0
            active = true
            navigateTo(current)
        }
    }

    fun next() {
        if (index < steps.lastIndex) {
            index++
            navigateTo(current)
        } else {
            finish()
        }
    }

    fun prev() {
        if (index > 0) {
            index--
            navigateTo(current)
        } else {
            skip()
        }
    }

    fun skip() {
        if (!active) return
        active = false
        persistSeen()
    }

    fun finish() {
        if (!active) return
        active = false
        persistSeen()
        returnToLibrary()
    }

    /** После завершения тура возвращаем на главную, а не оставляем на последнем экране. */
    private fun returnToLibrary() {
        val n = nav ?: return
        if (n.currentBackStackEntry?.destination?.route == Routes.LIB) return
        if (!n.popBackStack(Routes.LIB, inclusive = false)) {
            n.navigate(Routes.LIB) { launchSingleTop = true }
        }
    }

    private fun persistSeen() {
        if (seenPersisted) return
        seenPersisted = true
        viewModelScope.launch { settings.setTourVersion(CoachTour.CURRENT_VERSION) }
    }

    private fun navigateTo(step: CoachStep?) {
        val n = nav ?: return
        val route = step?.route ?: return
        val pattern = step.routePattern ?: route
        if (n.currentBackStackEntry?.destination?.route == pattern) return
        n.navigate(route) {
            launchSingleTop = true
            popUpTo(Routes.LIB)
        }
    }
}
