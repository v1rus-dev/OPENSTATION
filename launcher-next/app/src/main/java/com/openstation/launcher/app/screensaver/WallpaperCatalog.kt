package com.openstation.launcher.app.screensaver

import java.io.File

/** Один кадр обоев: встроенный ресурс или свой файл. */
sealed interface Wallpaper {
    data class Builtin(val resId: Int) : Wallpaper
    data class Own(val file: File) : Wallpaper
}

/**
 * Список обоев для показа: свои проверенные файлы; нет ни одного (каталога нет, он пуст, все отброшены) —
 * встроенный набор (AC-112). Чтение каталога — блокирующее, вызывать вне главного потока.
 */
class WallpaperCatalog(
    private val dir: File?,
    private val builtin: List<Int>,
    private val validator: WallpaperValidator,
) {
    init { require(builtin.isNotEmpty()) { "встроенных обоев нет" } }

    fun load(): List<Wallpaper> {
        val own = dir?.takeIf { it.isDirectory }?.let { validator.scan(it).accepted } ?: emptyList()
        return if (own.isEmpty()) builtin.map { Wallpaper.Builtin(it) } else own.map { Wallpaper.Own(it) }
    }
}
