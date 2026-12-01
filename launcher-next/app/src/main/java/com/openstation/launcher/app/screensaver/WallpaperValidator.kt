package com.openstation.launcher.app.screensaver

import java.io.File
import java.nio.file.Files

/** Размеры изображения до декодирования; `null` — файл не читается как изображение. */
fun interface ImageBoundsReader {
    fun read(file: File): Pair<Int, Int>?
}

/** Причина пропуска файла обоев (для лога и тестов). */
enum class SkipReason { NotImage, Symlink, OutsideRoot, TooLarge, TooBig, Unreadable, LimitReached }

data class WallpaperScan(val accepted: List<File>, val skipped: Map<String, SkipReason>)

/**
 * Проверка своих обоев (AC-112): jpg/png/webp, ≤ 200 шт., файл ≤ 20 МБ, сторона ≤ 8192 (читается заголовок — до
 * декодирования), символические ссылки и пути вне каталога отбрасываются. Подкаталоги не обходятся.
 * [log] получает только имя файла и причину — без путей.
 */
class WallpaperValidator(
    private val bounds: ImageBoundsReader,
    private val log: (String) -> Unit = {},
) {
    fun scan(root: File): WallpaperScan {
        val accepted = ArrayList<File>()
        val skipped = LinkedHashMap<String, SkipReason>()
        val rootReal = try { root.canonicalFile } catch (_: java.io.IOException) { return WallpaperScan(emptyList(), emptyMap()) }
        val names = root.listFiles()?.sortedBy { it.name.lowercase() } ?: return WallpaperScan(emptyList(), emptyMap())
        for (f in names) {
            val reason = check(f, rootReal, accepted.size)
            if (reason == null) accepted += f else {
                skipped[f.name] = reason
                log("обои: пропущен ${f.name}: $reason")
            }
        }
        return WallpaperScan(accepted, skipped)
    }

    private fun check(f: File, rootReal: File, acceptedCount: Int): SkipReason? {
        if (f.extension.lowercase() !in EXTENSIONS) return SkipReason.NotImage
        // Ссылку проверяем до чтения: иначе через неё читался бы файл вне каталога.
        if (Files.isSymbolicLink(f.toPath())) return SkipReason.Symlink
        if (!f.isFile) return SkipReason.NotImage
        val real = try { f.canonicalFile } catch (_: java.io.IOException) { return SkipReason.Unreadable }
        if (real.parentFile != rootReal) return SkipReason.OutsideRoot
        if (f.length() > MAX_BYTES) return SkipReason.TooLarge
        if (acceptedCount >= MAX_FILES) return SkipReason.LimitReached
        val (w, h) = try { bounds.read(f) } catch (_: Exception) { null } ?: return SkipReason.Unreadable
        if (w <= 0 || h <= 0) return SkipReason.Unreadable
        if (w > MAX_SIDE || h > MAX_SIDE) return SkipReason.TooBig
        return null
    }

    companion object {
        val EXTENSIONS = setOf("jpg", "jpeg", "png", "webp")
        const val MAX_FILES = 200
        const val MAX_BYTES = 20L * 1024 * 1024
        const val MAX_SIDE = 8192
    }
}
