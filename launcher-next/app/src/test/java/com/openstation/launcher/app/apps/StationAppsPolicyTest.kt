package com.openstation.launcher.app.apps

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** Правила скопированы из `launcher/` (`StationAppsPolicyTest`): порядок, скрытие, служебные пакеты; без вставки маркета. */
class StationAppsPolicyTest {
    private val pkgOf = { a: DiscoveredApp -> a.pkg }
    private fun build(list: List<DiscoveredApp>, order: List<String> = emptyList(), hidden: Set<String> = emptySet()) =
        StationAppsPolicy.buildVisibleEntries(list, order, hidden, pkgOf).map { it.pkg }

    @Test fun savedOrderFirstThenRestInOriginalOrder() {
        assertEquals(listOf("c", "a", "b", "d"), build(listOf(app("a"), app("b"), app("c"), app("d")), order = listOf("c", "a")))
    }

    @Test fun hiddenAreRemoved() {
        assertEquals(listOf("a", "c"), build(listOf(app("a"), app("b"), app("c")), hidden = setOf("b")))
    }

    @Test fun marketIdsAreNeverShownNorKeptInPrefs() {
        val list = listOf(app(StationAppsPolicy.PKG_VIRTUAL_MARKET_API), app(StationAppsPolicy.PKG_OPENSTATION_APPS), app("x"))
        assertEquals(listOf("x"), build(list))
        assertFalse(StationAppsPolicy.sanitizeHiddenPackages(setOf(StationAppsPolicy.PKG_OPENSTATION_APPS, "y")).contains(StationAppsPolicy.PKG_OPENSTATION_APPS))
        assertEquals(listOf("a", "b"), StationAppsPolicy.sanitizeSavedOrder(listOf("a", StationAppsPolicy.PKG_OPENSTATION_APPS, " ", "a", "b")))
    }

    @Test fun duplicatePackagesAreDeduped() {
        assertEquals(listOf("a", "b"), build(listOf(app("a"), app("b"), app("a", "копия"))))
    }

    @Test fun serviceAndVendorPackagesAreSkipped() {
        val l = "com.openstation.launcher"
        assertTrue(StationAppsPolicy.shouldSkipDiscoveredPackage(l, l))
        assertTrue(StationAppsPolicy.shouldSkipDiscoveredPackage("com.openstation.ime", l))
        assertTrue(StationAppsPolicy.shouldSkipDiscoveredPackage("com.openstation.market", l))
        assertTrue(StationAppsPolicy.shouldSkipDiscoveredPackage("com.yandex.music", l))
        assertTrue(StationAppsPolicy.shouldSkipDiscoveredPackage("ru.yandex.x", l))
        assertTrue(StationAppsPolicy.shouldSkipDiscoveredPackage("  ", l))
        assertFalse(StationAppsPolicy.shouldSkipDiscoveredPackage("org.smarttube.stable", l))
    }
}
