package com.openstation.launcher.app.screensaver

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import java.io.File
import java.io.InputStream
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.withContext

/** Чтение размеров изображения без декодирования (для [WallpaperValidator]). */
object BitmapBounds : ImageBoundsReader {
    override fun read(file: File): Pair<Int, Int>? {
        val o = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        file.inputStream().use { BitmapFactory.decodeStream(it, null, o) }
        return if (o.outWidth > 0 && o.outHeight > 0) o.outWidth to o.outHeight else null
    }
}

/**
 * Декодирование обоев вне главного потока (AC-112) до размера не больше [maxWidth]×[maxHeight]: грубое
 * уменьшение `inSampleSize` (степень двойки, не ниже целевого размера) и точное — масштабированием. Нечитаемый
 * файл и нехватка памяти — `null` и строка в [log]; приложение не падает.
 */
class WallpaperDecoder(
    private val openBuiltin: (Int) -> InputStream,
    private val io: CoroutineDispatcher,
    private val maxWidth: Int = 1920,
    private val maxHeight: Int = 1080,
    private val log: (String) -> Unit = {},
) {
    suspend fun decode(w: Wallpaper): ImageBitmap? = withContext(io) {
        try {
            val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            open(w).use { BitmapFactory.decodeStream(it, null, bounds) }
            if (bounds.outWidth <= 0 || bounds.outHeight <= 0) {
                log("обои: не изображение")
                return@withContext null
            }
            val opts = BitmapFactory.Options().apply {
                inSampleSize = sampleSize(bounds.outWidth, bounds.outHeight, maxWidth, maxHeight)
                inPreferredConfig = Bitmap.Config.ARGB_8888
            }
            val raw = open(w).use { BitmapFactory.decodeStream(it, null, opts) }
            if (raw == null) {
                log("обои: не декодируется")
                return@withContext null
            }
            fit(raw).asImageBitmap()
        } catch (e: OutOfMemoryError) {
            log("обои: не хватило памяти")
            null
        } catch (e: Exception) {
            log("обои: ошибка декодирования ${e.javaClass.simpleName}")
            null
        }
    }

    private fun open(w: Wallpaper): InputStream = when (w) {
        is Wallpaper.Builtin -> openBuiltin(w.resId)
        is Wallpaper.Own -> w.file.inputStream()
    }

    private fun fit(raw: Bitmap): Bitmap {
        val scale = minOf(maxWidth.toFloat() / raw.width, maxHeight.toFloat() / raw.height, 1f)
        if (scale >= 1f) return raw
        val out = Bitmap.createScaledBitmap(raw, (raw.width * scale).toInt().coerceAtLeast(1), (raw.height * scale).toInt().coerceAtLeast(1), true)
        if (out !== raw) raw.recycle()
        return out
    }

    companion object {
        /** Наибольшая степень двойки, при которой изображение всё ещё не меньше целевого размера по обеим сторонам. */
        fun sampleSize(w: Int, h: Int, maxW: Int, maxH: Int): Int {
            var s = 1
            while (w / (s * 2) >= maxW && h / (s * 2) >= maxH) s *= 2
            return s
        }
    }
}
