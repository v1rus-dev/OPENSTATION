package com.openstation.launcher.catalog

import androidx.compose.runtime.Composable
import com.openstation.launcher.app.nav.Screen
import com.openstation.launcher.design.PaperSignalTheme

/** Запись каталога: [id] одновременно `testTag` корня записи и значение `--es entry <id>`. */
class CatalogEntry(val id: String, val content: @Composable () -> Unit)

/**
 * Реестр записей. Список id продублирован в `res/raw/catalog_entries.txt` — его читает `tools/launcher_nav/shots.py`;
 * `CatalogEntriesTest` следит за совпадением.
 */
object CatalogEntries {
    val all: List<CatalogEntry> = buildList {
        add(CatalogEntry("l0-empty-screen") { CatalogEmptyScreen() })
        add(CatalogEntry("l1-tokens-colors") { CatalogColors() })
        add(CatalogEntry("l1-tokens-typography") { CatalogTypography() })
        add(CatalogEntry("l1-tokens-numerals-on") { PaperSignalTheme(signalNumerals = true) { CatalogNumerals() } })
        add(CatalogEntry("l1-focus-states") { CatalogFocusStates() })
        add(CatalogEntry("l1-nav-home") { CatalogNavScreen(Screen.HOME) })
        add(CatalogEntry("l1-nav-placeholder") { CatalogNavScreen(Screen.SETTINGS) })
        add(CatalogEntry("l1-nav-menu-layer") { CatalogNavScreen(Screen.HOME, withMenu = true) })
        add(CatalogEntry("dialog-normal") { PaperSignalTheme { CatalogDialog(catalogUninstall(), DIALOG_CANCEL) } })
        add(CatalogEntry("dialog-hold-ready") { PaperSignalTheme { CatalogDialog(catalogMiscFlash(), DIALOG_CANCEL) } })
        add(CatalogEntry("dialog-hold-progress") { PaperSignalTheme { CatalogDialog(catalogMiscFlash(), DIALOG_CONFIRM, holdProgress = 0.62f) } })
        add(CatalogEntry("l1-tokens-numerals-off") { PaperSignalTheme(signalNumerals = false) { CatalogNumerals() } })
    }

    fun find(id: String?): CatalogEntry? = all.firstOrNull { it.id == id }
}
