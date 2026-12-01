package com.openstation.launcher.catalog

import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** Список id в debug-ресурсе (его читает `shots.py`) совпадает с реестром записей; id уникальны. */
class CatalogEntriesTest {
    @Test fun resourceListMatchesRegistry() {
        val file = generateSequence(File(System.getProperty("user.dir"))) { it.parentFile }
            .map { File(it, "app/src/debug/res/raw/catalog_entries.txt") }.first { it.isFile }
        val listed = file.readLines().map { it.trim() }.filter { it.isNotEmpty() }
        assertEquals(CatalogEntries.all.map { it.id }, listed)
    }

    @Test fun idsAreUnique() {
        val ids = CatalogEntries.all.map { it.id }
        assertEquals(ids.toSet().size, ids.size)
        assertTrue(ids.all { it.matches(Regex("[a-z0-9-]+")) })
    }

    /** Записи диалогов нужны матрице состояний (D-04, D-05). */
    @Test fun dialogEntriesExist() {
        val ids = CatalogEntries.all.map { it.id }
        assertTrue(ids.containsAll(listOf("dialog-normal", "dialog-hold-ready", "dialog-hold-progress")))
    }

    /** Записи главного экрана нужны матрице состояний (H-01…H-12) и метрике рекомпозиций (`home-clock-fast`). */
    @Test fun homeEntriesExist() {
        val ids = CatalogEntries.all.map { it.id }
        assertTrue(
            ids.containsAll(
                listOf(
                    "home-playing", "home-idle", "home-offline", "home-no-weather", "home-mic-muted",
                    "home-no-apps", "home-clock-fast", "home-smart-rows", "home-banner",
                ),
            ),
        )
    }

    /** Записи «Приложений» нужны матрице состояний (A-01…A-09). */
    @Test fun appsEntriesExist() {
        val ids = CatalogEntries.all.map { it.id }
        assertTrue(
            ids.containsAll(
                listOf(
                    "apps-grid", "apps-loading", "apps-empty", "apps-error", "apps-move",
                    "apps-menu-pinned", "apps-menu-unpinned", "apps-menu-delete",
                ),
            ),
        )
    }

    /** Записи заставки нужны матрице состояний (S-01…S-11). */
    @Test fun saverEntriesExist() {
        val ids = CatalogEntries.all.map { it.id }
        assertTrue(
            ids.containsAll(
                listOf("saver-dots", "saver-thin", "saver-mono", "saver-light", "saver-night", "saver-shift", "saver-show-now", "saver-own-walls"),
            ),
        )
    }
}
