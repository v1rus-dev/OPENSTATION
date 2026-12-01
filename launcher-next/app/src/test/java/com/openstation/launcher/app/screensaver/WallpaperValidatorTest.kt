package com.openstation.launcher.app.screensaver

import java.io.File
import java.nio.file.Files
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class WallpaperValidatorTest {
    @get:Rule val tmp = TemporaryFolder()

    private val logs = ArrayList<String>()
    private var dims: (File) -> Pair<Int, Int>? = { 1920 to 1080 }
    private val validator get() = WallpaperValidator({ dims(it) }, { logs += it })

    private fun file(root: File, name: String, size: Int = 10) = File(root, name).apply { writeBytes(ByteArray(size)) }

    @Test fun acceptsJpgPngWebpCaseInsensitive() {
        val root = tmp.newFolder()
        listOf("a.jpg", "b.JPEG", "c.png", "d.WebP").forEach { file(root, it) }
        val scan = validator.scan(root)
        assertEquals(4, scan.accepted.size)
        assertTrue(scan.skipped.isEmpty())
    }

    @Test fun otherExtensionsAndDirectoriesSkipped() {
        val root = tmp.newFolder()
        file(root, "v.mp4"); file(root, "n.txt"); File(root, "sub.png").mkdir(); file(root, "ok.png")
        val scan = validator.scan(root)
        assertEquals(listOf("ok.png"), scan.accepted.map { it.name })
        assertEquals(SkipReason.NotImage, scan.skipped["v.mp4"])
        assertEquals(SkipReason.NotImage, scan.skipped["sub.png"])
    }

    @Test fun fileOver20MbSkippedBeforeDecoding() {
        val root = tmp.newFolder()
        File(root, "big.jpg").outputStream().use { it.channel.truncate(0); it.channel.position(WallpaperValidator.MAX_BYTES); it.write(1) }
        var read = false
        dims = { read = true; 100 to 100 }
        val scan = validator.scan(root)
        assertEquals(SkipReason.TooLarge, scan.skipped["big.jpg"])
        assertTrue("размеры не читались", !read)
    }

    @Test fun exactly20MbIsAccepted() {
        val root = tmp.newFolder()
        File(root, "edge.png").outputStream().use { it.channel.position(WallpaperValidator.MAX_BYTES - 1); it.write(1) }
        assertEquals(1, validator.scan(root).accepted.size)
    }

    @Test fun sideOver8192Skipped() {
        val root = tmp.newFolder()
        file(root, "wide.png"); file(root, "tall.png"); file(root, "max.png")
        dims = { f -> when (f.name) { "wide.png" -> 8193 to 100; "tall.png" -> 100 to 8193; else -> 8192 to 8192 } }
        val scan = validator.scan(root)
        assertEquals(setOf("wide.png", "tall.png"), scan.skipped.keys)
        assertEquals(SkipReason.TooBig, scan.skipped["wide.png"])
        assertEquals(listOf("max.png"), scan.accepted.map { it.name })
    }

    @Test fun corruptFileSkippedWithLog() {
        val root = tmp.newFolder()
        file(root, "broken.jpg"); file(root, "throws.png"); file(root, "zero.png"); file(root, "good.png")
        dims = { f -> when (f.name) { "broken.jpg" -> null; "throws.png" -> throw IllegalStateException("x"); "zero.png" -> 0 to 0; else -> 10 to 10 } }
        val scan = validator.scan(root)
        assertEquals(listOf("good.png"), scan.accepted.map { it.name })
        assertEquals(SkipReason.Unreadable, scan.skipped["broken.jpg"])
        assertEquals(SkipReason.Unreadable, scan.skipped["throws.png"])
        assertEquals(SkipReason.Unreadable, scan.skipped["zero.png"])
        assertEquals(3, logs.size)
        assertTrue("в логе нет полного пути", logs.none { it.contains(root.path) })
    }

    @Test fun symlinkSkippedEvenToValidFileInside() {
        val root = tmp.newFolder()
        val real = file(root, "real.png")
        Files.createSymbolicLink(File(root, "link.png").toPath(), real.toPath())
        val scan = validator.scan(root)
        assertEquals(SkipReason.Symlink, scan.skipped["link.png"])
        assertEquals(listOf("real.png"), scan.accepted.map { it.name })
    }

    @Test fun symlinkOutsideRootSkipped() {
        val root = tmp.newFolder()
        val outside = file(tmp.newFolder(), "secret.png")
        Files.createSymbolicLink(File(root, "escape.png").toPath(), outside.toPath())
        val scan = validator.scan(root)
        assertTrue(scan.accepted.isEmpty())
        assertEquals(SkipReason.Symlink, scan.skipped["escape.png"])
    }

    @Test fun limitOf200Files() {
        val root = tmp.newFolder()
        repeat(205) { file(root, "w%03d.png".format(it)) }
        val scan = validator.scan(root)
        assertEquals(200, scan.accepted.size)
        assertEquals(5, scan.skipped.values.count { it == SkipReason.LimitReached })
    }

    @Test fun missingDirectoryGivesEmpty() {
        val scan = validator.scan(File(tmp.root, "nope"))
        assertTrue(scan.accepted.isEmpty())
    }
}

class WallpaperCatalogTest {
    @get:Rule val tmp = TemporaryFolder()
    private val builtin = listOf(1, 2, 3, 4)
    private val validator = WallpaperValidator({ 10 to 10 })

    @Test fun emptyOrMissingDirectoryGivesBuiltin() {
        val expected = builtin.map { Wallpaper.Builtin(it) }
        assertEquals(expected, WallpaperCatalog(tmp.newFolder(), builtin, validator).load())
        assertEquals(expected, WallpaperCatalog(null, builtin, validator).load())
        assertEquals(expected, WallpaperCatalog(File(tmp.root, "none"), builtin, validator).load())
    }

    @Test fun ownFilesReplaceBuiltin() {
        val dir = tmp.newFolder()
        File(dir, "a.png").writeBytes(ByteArray(3)); File(dir, "b.webp").writeBytes(ByteArray(3))
        assertEquals(listOf("a.png", "b.webp"), WallpaperCatalog(dir, builtin, validator).load().map { (it as Wallpaper.Own).file.name })
    }

    @Test fun allOwnRejectedFallsBackToBuiltin() {
        val dir = tmp.newFolder()
        File(dir, "a.txt").writeBytes(ByteArray(3))
        assertEquals(builtin.size, WallpaperCatalog(dir, builtin, validator).load().size)
        assertTrue(WallpaperCatalog(dir, builtin, validator).load().all { it is Wallpaper.Builtin })
    }
}
