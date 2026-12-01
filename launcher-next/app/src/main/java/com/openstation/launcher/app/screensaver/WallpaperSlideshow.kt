package com.openstation.launcher.app.screensaver

import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.graphics.ImageBitmap

/**
 * Два слота изображений для кроссфейда (AC-112: в памяти не больше двух): [current] — показанное,
 * [fading] — уходящее на время перехода. Новое изображение декодируется, пока [fading] пуст, поэтому
 * одновременно живут не больше двух ([liveCount]).
 */
@Stable
class WallpaperSlideshow {
    var current: ImageBitmap? by mutableStateOf(null)
        private set
    var fading: ImageBitmap? by mutableStateOf(null)
        private set

    val liveCount: Int get() = listOfNotNull(current, fading).size

    /** Новое изображение становится текущим, прежнее — уходящим. */
    fun swap(next: ImageBitmap?) {
        fading = current
        current = next
    }

    /** Переход закончен: уходящее освобождается. */
    fun finishFade() {
        fading = null
    }
}
