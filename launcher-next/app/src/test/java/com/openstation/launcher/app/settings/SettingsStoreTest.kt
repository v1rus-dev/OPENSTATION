package com.openstation.launcher.app.settings

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class SettingsStoreTest {
    private val prefs = FakeSharedPreferences()
    private val store = SettingsStore(prefs)

    @Test fun freshInstallDefaults() {
        assertEquals(5, store.screensaverIdleMinutes)
        assertTrue(store.signalDigits)
        assertNull(store.wizardDismissedVersion)
        assertTrue(store.hiddenApps.isEmpty())
        assertTrue(store.appOrder.isEmpty())
        assertNull(store.rememberedRemote)
        assertTrue("новая установка ничего не пишет", prefs.data.isEmpty())
    }

    @Test fun screensaverTimerAcceptsOnlyKnownValues() {
        for (v in SettingsStore.SCREENSAVER_OPTIONS) { store.screensaverIdleMinutes = v; assertEquals(v, store.screensaverIdleMinutes) }
        try { store.screensaverIdleMinutes = 7; throw AssertionError("ожидалось исключение") } catch (_: IllegalArgumentException) {}
        assertEquals(60, store.screensaverIdleMinutes)
    }

    @Test fun corruptStoredTimerFallsBackToDefault() {
        prefs.data[SettingsKeys.SCREENSAVER_IDLE_MINUTES] = 7
        assertEquals(5, store.screensaverIdleMinutes)
    }

    @Test fun signalDigitsIsPersisted() {
        store.signalDigits = false
        assertFalse(SettingsStore(prefs).signalDigits)
    }

    @Test fun wizardVersionSetAndCleared() {
        store.wizardDismissedVersion = 2
        assertEquals(2, store.wizardDismissedVersion)
        store.wizardDismissedVersion = null
        assertNull(store.wizardDismissedVersion)
        assertFalse(prefs.contains(SettingsKeys.WIZARD_DISMISSED_VERSION))
    }

    @Test fun hiddenAppsDropBlanksAndReturnIndependentCopy() {
        store.hiddenApps = setOf("a.b", " ", "")
        assertEquals(setOf("a.b"), store.hiddenApps)
        val copy = store.hiddenApps
        assertFalse(copy === store.hiddenApps)
    }

    @Test fun appOrderRoundTripsAndToleratesGarbage() {
        store.appOrder = listOf("b.b", "a.a")
        assertEquals(listOf("b.b", "a.a"), store.appOrder)
        prefs.data[SettingsKeys.APP_ORDER] = "not json"
        assertTrue(store.appOrder.isEmpty())
        prefs.data[SettingsKeys.APP_ORDER] = "[1, \"x.y\", \"\"]"
        assertEquals(listOf("x.y"), store.appOrder)
    }

    @Test fun rememberedRemoteLifecycle() {
        store.rememberRemote("AA:BB", "Yandex Remote")
        assertEquals("AA:BB" to "Yandex Remote", store.rememberedRemote)
        store.rememberRemote("CC:DD", null)
        assertEquals("CC:DD" to null, store.rememberedRemote)
        store.forgetRemote()
        assertNull(store.rememberedRemote)
        try { store.rememberRemote(" ", null); throw AssertionError("ожидалось исключение") } catch (_: IllegalArgumentException) {}
    }
}
