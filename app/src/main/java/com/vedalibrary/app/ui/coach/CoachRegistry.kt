package com.vedalibrary.app.ui.coach

import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInRoot
import androidx.compose.ui.unit.toSize

/**
 * Реестр якорей: прямоугольники в координатах Compose root (при edge-to-edge
 * root совпадает с окном). Оверлей рисуется в том же root, поэтому координаты
 * не нужно пересчитывать.
 */
class CoachRegistry {
    val bounds = mutableStateMapOf<String, Rect>()

    /** Владелец ключа: старый экран не должен стирать свежий якорь нового. */
    private val owners = HashMap<String, Any>()

    /** Прокрутка к якорю на экранах со списком (LazyColumn/LazyVerticalGrid). */
    private val scrollActions = HashMap<String, (String) -> Unit>()
    private val scrollOwners = HashMap<String, Any>()

    fun put(key: String, rect: Rect, owner: Any) {
        owners[key] = owner
        if (bounds[key] != rect) bounds[key] = rect
    }

    fun removeIfOwner(key: String, owner: Any) {
        if (owners[key] === owner) {
            owners.remove(key)
            bounds.remove(key)
        }
    }

    fun registerScroll(key: String, action: (String) -> Unit, owner: Any) {
        scrollActions[key] = action
        scrollOwners[key] = owner
    }

    fun removeScroll(key: String, owner: Any) {
        if (scrollOwners[key] === owner) {
            scrollOwners.remove(key)
            scrollActions.remove(key)
        }
    }

    /** Прокрутить, только если якорь ещё не на экране. */
    fun scrollTo(key: String) {
        if (bounds[key] == null) scrollActions[key]?.invoke(key)
    }
}

/** null — пригодится в preview/тестах, где реестр не провайдится. */
val LocalCoachRegistry = compositionLocalOf<CoachRegistry?> { null }

/**
 * Помечает элемент как якорь тура. Пишет boundsInRoot через onGloballyPositioned.
 * Composable-extension: обычный Modifier не умеет читать CompositionLocal.
 */
@Composable
fun Modifier.coachAnchor(key: String): Modifier {
    val registry = LocalCoachRegistry.current ?: return this
    val owner = remember(key) { Any() }

    DisposableEffect(key, registry) {
        onDispose { registry.removeIfOwner(key, owner) }
    }

    return this.onGloballyPositioned { coords ->
        if (coords.isAttached) {
            val rect = Rect(coords.positionInRoot(), coords.size.toSize())
            if (rect.width > 0f && rect.height > 0f) registry.put(key, rect, owner)
        }
    }
}
