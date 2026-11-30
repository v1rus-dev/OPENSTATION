package com.openstation.launcher.catalog

import androidx.compose.runtime.Composable

/** Запись каталога: [id] одновременно `testTag` корня записи и значение `--es entry <id>`. */
class CatalogEntry(val id: String, val content: @Composable () -> Unit)

/**
 * Реестр записей. Список id продублирован в `res/raw/catalog_entries.txt` — его читает `tools/launcher_nav/shots.py`;
 * `CatalogEntriesTest` следит за совпадением.
 */
object CatalogEntries {
    val all: List<CatalogEntry> = buildList {
        add(CatalogEntry("l0-empty-screen") { CatalogEmptyScreen() })
    }

    fun find(id: String?): CatalogEntry? = all.firstOrNull { it.id == id }
}
