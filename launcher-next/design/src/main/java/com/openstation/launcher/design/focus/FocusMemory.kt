package com.openstation.launcher.design.focus

import androidx.compose.runtime.Stable
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.ui.focus.FocusRequester

/**
 * Память фокуса экрана: ключ элемента → [FocusRequester]. Позволяет вернуть фокус на элемент, с которого ушли
 * (AC-109). [onFocused] сообщает держателю стека ключ элемента, получившего фокус.
 */
@Stable
class FocusMemory(private val onFocused: (String) -> Unit = {}) {
    private val requesters = HashMap<String, FocusRequester>()

    fun requesterFor(key: String): FocusRequester = requesters.getOrPut(key) { FocusRequester() }

    fun report(key: String) = onFocused(key)

    /** Пытается выдать фокус элементу [key]; `false` — такого элемента нет на экране (тогда нужен запасной). */
    fun requestFocus(key: String): Boolean {
        val r = requesters[key] ?: return false
        return runCatching { r.requestFocus() }.getOrDefault(false)
    }
}

val LocalFocusMemory = compositionLocalOf<FocusMemory?> { null }
