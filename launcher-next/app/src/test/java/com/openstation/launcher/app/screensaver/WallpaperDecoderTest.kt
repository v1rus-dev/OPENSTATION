package com.openstation.launcher.app.screensaver

import android.graphics.Bitmap
import androidx.test.core.app.ApplicationProvider
import com.openstation.launcher.R
import java.io.ByteArrayInputStream
import java.io.File
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.asCoroutineDispatcher
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.GraphicsMode

@GraphicsMode(GraphicsMode.Mode.NATIVE)
@RunWith(RobolectricTestRunner::class)
class WallpaperDecoderTest {
    @get:Rule val tmp = TemporaryFolder()
    private val logs = ArrayList<String>()

    private fun decoder(open: (Int) -> java.io.InputStream = { ByteArrayInputStream(ByteArray(0)) }) =
        WallpaperDecoder(open, Dispatchers.Unconfined, log = { logs += it })

    private fun png(name: String, w: Int, h: Int): File = File(tmp.root, name).also { f ->
        val b = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        f.outputStream().use { b.compress(Bitmap.CompressFormat.PNG, 100, it) }
    }

    @Test fun sampleSizeKeepsImageNotSmallerThanTarget() {
        assertEquals(1, WallpaperDecoder.sampleSize(1920, 1080, 1920, 1080))
        assertEquals(1, WallpaperDecoder.sampleSize(2000, 1500, 1920, 1080))
        assertEquals(2, WallpaperDecoder.sampleSize(4000, 3000, 1920, 1080))
        assertEquals(4, WallpaperDecoder.sampleSize(8192, 8192, 1920, 1080))
        assertEquals(1, WallpaperDecoder.sampleSize(100, 100, 1920, 1080))
    }

    @Test fun largeImageDecodedWithinLimit() = runTest {
        val bmp = decoder().decode(Wallpaper.Own(png("big.png", 4000, 3000)))
        assertNotNull(bmp)
        assertTrue("${bmp!!.width}x${bmp.height}", bmp.width <= 1920 && bmp.height <= 1080)
        // Пропорции сохраняются (4:3).
        assertEquals(4f / 3f, bmp.width.toFloat() / bmp.height, 0.02f)
    }

    @Test fun smallImageKeptAsIs() = runTest {
        val bmp = decoder().decode(Wallpaper.Own(png("small.png", 800, 600)))!!
        assertEquals(800 to 600, bmp.width to bmp.height)
    }

    @Test fun corruptFileGivesNullAndLog() = runTest {
        val f = File(tmp.root, "bad.jpg").apply { writeBytes(ByteArray(64) { it.toByte() }) }
        assertNull(decoder().decode(Wallpaper.Own(f)))
        assertTrue(logs.isNotEmpty())
    }

    @Test fun missingFileGivesNull() = runTest {
        assertNull(decoder().decode(Wallpaper.Own(File(tmp.root, "gone.png"))))
        assertTrue(logs.isNotEmpty())
    }

    @Test fun outOfMemoryIsSkippedNotCrash() = runTest {
        val d = WallpaperDecoder({ throw OutOfMemoryError("test") }, Dispatchers.Unconfined, log = { logs += it })
        assertNull(d.decode(Wallpaper.Builtin(1)))
        assertTrue(logs.single().contains("памяти"))
    }

    @Test fun decodingRunsOnGivenDispatcherNotCaller() = runTest {
        val executor = java.util.concurrent.Executors.newSingleThreadExecutor { Thread(it, "saver-io-test") }
        try {
            var name: String? = null
            val d = WallpaperDecoder({ name = Thread.currentThread().name; ByteArrayInputStream(ByteArray(0)) }, executor.asCoroutineDispatcher())
            d.decode(Wallpaper.Builtin(1))
            assertEquals("saver-io-test", name)
        } finally {
            executor.shutdownNow()
        }
    }

    @Test fun builtinWallpapersDecodeAndFit() = runTest {
        val res = ApplicationProvider.getApplicationContext<android.content.Context>().resources
        val ids = listOf(R.drawable.wall_builtin_1, R.drawable.wall_builtin_2, R.drawable.wall_builtin_3, R.drawable.wall_builtin_4)
        val d = WallpaperDecoder({ res.openRawResource(it) }, Dispatchers.Unconfined, log = { logs += it })
        ids.forEach { id ->
            val b = d.decode(Wallpaper.Builtin(id))
            assertNotNull("id=$id logs=$logs", b)
            assertTrue(b!!.width <= 1920 && b.height <= 1080)
        }
    }

    @Test fun slideshowKeepsAtMostTwoBitmaps() {
        val s = WallpaperSlideshow()
        fun bmp() = androidx.compose.ui.graphics.ImageBitmap(4, 4)
        assertEquals(0, s.liveCount)
        s.swap(bmp()); assertEquals(1, s.liveCount)
        s.swap(bmp()); assertEquals("во время кроссфейда два", 2, s.liveCount)
        s.swap(bmp()); assertEquals("быстрая смена не накапливает", 2, s.liveCount)
        s.finishFade(); assertEquals(1, s.liveCount)
    }
}
