package com.openstation.launcher.app.apps

import androidx.compose.runtime.Immutable

/** Направление стрелки в режиме перемещения. */
enum class MoveDir { Left, Right, Up, Down }

/**
 * Режим перемещения плитки (AC-111): чистая логика без UI. [order] — текущий порядок пакетов, [pkg] — плитка в руке,
 * [original] — порядок до начала (Back возвращает его). Сетка из [columns] колонок: ←/→ — на одну позицию,
 * ↑/↓ — на строку; у края плитка стоит на месте.
 */
@Immutable
data class MoveMode(val pkg: String, val order: List<String>, val original: List<String>, val columns: Int = GRID_COLUMNS) {
    init { require(pkg in order) { "плитки $pkg нет в порядке" } }

    val index: Int get() = order.indexOf(pkg)

    fun move(dir: MoveDir): MoveMode {
        val from = index
        val to = when (dir) {
            MoveDir.Left -> if (from % columns == 0) from else from - 1
            MoveDir.Right -> if (from % columns == columns - 1 || from == order.lastIndex) from else from + 1
            MoveDir.Up -> if (from - columns >= 0) from - columns else from
            // Вниз: на строку ниже; если последняя строка неполная — в самый конец.
            MoveDir.Down -> when {
                from + columns <= order.lastIndex -> from + columns
                from / columns < order.lastIndex / columns -> order.lastIndex
                else -> from
            }
        }
        if (to == from) return this
        val next = order.toMutableList().also { it.add(to, it.removeAt(from)) }
        return copy(order = next)
    }

    /** Порядок для сохранения по OK. */
    fun commit(): List<String> = order

    /** Порядок после Back. */
    fun cancel(): List<String> = original

    companion object {
        const val GRID_COLUMNS = 6
    }
}
