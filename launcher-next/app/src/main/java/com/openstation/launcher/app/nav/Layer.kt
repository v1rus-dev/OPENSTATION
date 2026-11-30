package com.openstation.launcher.app.nav

/** Слой поверх экрана: меню или диалог. Порядок закрытия Back — диалог → меню → экран (AC-109). */
sealed interface Layer {
    /** Идентификатор содержимого слоя (по нему [NavHost] выбирает, что рисовать). */
    val id: String

    data class Menu(override val id: String) : Layer
    data class Dialog(override val id: String) : Layer
}
