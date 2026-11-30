package com.openstation.launcher.app.nav

import com.openstation.launcher.app.Destination
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update

/** Запись стека: [id] уникален в рамках жизни стека (ключ перехода), [focusKey] — элемент, с которого ушли. */
data class StackEntry(val id: Int, val screen: Screen, val focusKey: String? = null)

data class NavState(val entries: List<StackEntry>, val layers: List<Layer> = emptyList()) {
    val top: StackEntry get() = entries.last()
    val topLayer: Layer? get() = layers.lastOrNull()
}

/** Результат Back: что именно закрылось. */
enum class BackResult { LAYER_CLOSED, SCREEN_POPPED, IGNORED }

/**
 * Стек экранов без библиотеки навигации (AC-109): push, pop, home, открытие по алиасу, слои над экраном и ключ
 * фокуса в каждой записи. Все вызовы — с главного потока; состояние неизменяемо и читается через [state].
 */
class ScreenStack(initial: Screen = Screen.HOME) {
    private var nextId = 0
    private val _state = MutableStateFlow(NavState(listOf(StackEntry(nextId++, initial))))
    val state: StateFlow<NavState> = _state.asStateFlow()

    /** Открывает экран поверх текущего; повторное открытие того же экрана и открытие под слоем игнорируются. */
    fun push(screen: Screen) = _state.update { s ->
        if (s.top.screen == screen || s.layers.isNotEmpty()) s else s.copy(entries = s.entries + StackEntry(nextId++, screen))
    }

    /** Снимает верхний экран; на корне ничего не делает. Возвращает `true`, если экран был снят. */
    fun pop(): Boolean {
        var popped = false
        _state.update { s ->
            if (s.entries.size <= 1) s else { popped = true; s.copy(entries = s.entries.dropLast(1), layers = emptyList()) }
        }
        return popped
    }

    /** Home: закрывает все слои и возвращает на главный экран (его запомненный фокус сохраняется). */
    fun home() = _state.update { s ->
        val root = s.entries.first()
        if (s.entries.size == 1 && s.layers.isEmpty() && root.screen == Screen.HOME) s
        else s.copy(entries = listOf(if (root.screen == Screen.HOME) root else StackEntry(nextId++, Screen.HOME)), layers = emptyList())
    }

    /** Открытие по имени алиаса (AC-141/143): стек «главный → экран», чтобы Back возвращал домой. */
    fun openByAlias(destination: Destination) {
        when (destination) {
            Destination.HOME -> home()
            Destination.YANDEX_MUSIC -> openOverHome(Screen.YANDEX_MUSIC)
            Destination.REMOTE_SETUP -> openOverHome(Screen.REMOTE_SETUP)
        }
    }

    private fun openOverHome(screen: Screen) = _state.update { s ->
        if (s.top.screen == screen && s.entries.size == 2 && s.layers.isEmpty()) s
        else {
            val home = s.entries.first().takeIf { it.screen == Screen.HOME } ?: StackEntry(nextId++, Screen.HOME)
            NavState(listOf(home, StackEntry(nextId++, screen)))
        }
    }

    /** Открывает слой. Диалог — верхний (один за раз); меню под диалогом не открывается. */
    fun pushLayer(layer: Layer) = _state.update { s ->
        val hasDialog = s.layers.any { it is Layer.Dialog }
        when {
            layer is Layer.Dialog && hasDialog -> s
            layer is Layer.Menu && s.layers.isNotEmpty() -> s
            else -> s.copy(layers = s.layers + layer)
        }
    }

    fun dismissLayer() = _state.update { s -> if (s.layers.isEmpty()) s else s.copy(layers = s.layers.dropLast(1)) }

    /** Back: слой (диалог → меню) → экран; на главном экране без слоёв — ничего (AC-109). */
    fun back(): BackResult {
        val s = _state.value
        return when {
            s.layers.isNotEmpty() -> { dismissLayer(); BackResult.LAYER_CLOSED }
            pop() -> BackResult.SCREEN_POPPED
            else -> BackResult.IGNORED
        }
    }

    /** Запоминает элемент, получивший фокус, в записи [entryId] (если она ещё в стеке). */
    fun rememberFocus(entryId: Int, key: String) = _state.update { s ->
        if (s.entries.none { it.id == entryId && it.focusKey != key }) s
        else s.copy(entries = s.entries.map { if (it.id == entryId) it.copy(focusKey = key) else it })
    }

    fun focusKeyOf(entryId: Int): String? = _state.value.entries.firstOrNull { it.id == entryId }?.focusKey
}
