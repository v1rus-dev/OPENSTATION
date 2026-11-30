package com.openstation.launcher.app

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class IntentRouterTest {
    /** Запуск с произвольными extras: интерфейс [IncomingLaunch] их не отдаёт, поэтому повлиять на выбор они не могут. */
    private class Launch(override val componentClassName: String?, @Suppress("unused") val extras: Map<String, Any> = emptyMap()) : IncomingLaunch

    private fun route(name: String?, extras: Map<String, Any> = emptyMap()) = IntentRouter.route(Launch(name, extras))

    @Test fun aliasesSelectTheirScreens() {
        assertEquals(Destination.YANDEX_MUSIC, route("com.openstation.launcher.YandexMusicActivity"))
        assertEquals(Destination.REMOTE_SETUP, route("com.openstation.launcher.RemoteSetupActivity"))
        assertEquals(Destination.YANDEX_MUSIC, route(".YandexMusicActivity"))
        assertEquals(Destination.YANDEX_MUSIC, route("YandexMusicActivity"))
    }

    @Test fun mainActivityNoComponentAndUnknownNamesGoHome() {
        assertEquals(Destination.HOME, route("com.openstation.launcher.MainActivity"))
        assertEquals(Destination.HOME, route(null))
        assertEquals(Destination.HOME, route(""))
        assertEquals(Destination.HOME, route("com.openstation.launcher.MarketActivity"))
        assertEquals(Destination.HOME, route("com.evil.YandexMusicActivityX"))
    }

    @Test fun extrasNeverChangeTheScreen() {
        val extras = mapOf<String, Any>("go_home" to true, "screen" to "settings", "tab" to "auth", "open_login" to true)
        assertEquals(route("com.openstation.launcher.MainActivity"), route("com.openstation.launcher.MainActivity", extras))
        assertEquals(Destination.HOME, route(null, extras))
        assertEquals(Destination.YANDEX_MUSIC, route(".YandexMusicActivity", extras))
        assertEquals(Destination.REMOTE_SETUP, route(".RemoteSetupActivity", extras))
    }

    @Test fun returnHomeUsesHomeCategoryNotExtras() {
        assertEquals("android.intent.action.MAIN", HomeIntent.action)
        assertEquals("android.intent.category.HOME", HomeIntent.category)
        assertEquals(0x10000000, HomeIntent.FLAGS)
    }

    @Test fun bootReceiverAcceptsOnlyBootActions() {
        assertTrue(BootReceiver.isBootAction("android.intent.action.BOOT_COMPLETED"))
        assertTrue(BootReceiver.isBootAction("android.intent.action.LOCKED_BOOT_COMPLETED"))
        assertFalse(BootReceiver.isBootAction(null))
        assertFalse(BootReceiver.isBootAction("android.intent.action.MAIN"))
        assertFalse(BootReceiver.isBootAction("com.evil.BOOT_COMPLETED"))
    }
}
