package com.openstation.launcher.app.screensaver

import androidx.compose.runtime.Stable
import com.openstation.launcher.app.nav.ScreenStack
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow

/** Всё, что нужно корню приложения для заставки. */
@Stable
class SaverSetup(
    val controller: ScreensaverController,
    val config: SaverConfig,
    val wallpapers: StateFlow<List<Wallpaper>>,
    val decoder: WallpaperDecoder,
)

/**
 * Запреты запуска заставки (AC-112). Диалог/меню берутся из стека экранов; остальное выставляют владельцы
 * соответствующих функций (мастер, обновление, ввод текста — L4; ассистент, будильник — L3) через [external].
 */
class SaverBlockSources(private val stack: ScreenStack) {
    val external = MutableStateFlow(SaverBlockers())

    fun current(): SaverBlockers = external.value.copy(dialogOrMenuOpen = stack.state.value.layers.isNotEmpty())
}
