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
        add(CatalogEntry("home-playing") { CatalogHome(HomeScenario.Playing) })
        add(CatalogEntry("home-idle") { CatalogHome(HomeScenario.Idle) })
        add(CatalogEntry("home-offline") { CatalogHome(HomeScenario.Offline) })
        add(CatalogEntry("home-no-weather") { CatalogHome(HomeScenario.NoWeather) })
        add(CatalogEntry("home-mic-muted") { CatalogHome(HomeScenario.MicMuted) })
        add(CatalogEntry("home-no-apps") { CatalogHome(HomeScenario.NoApps) })
        add(CatalogEntry("home-clock-fast") { CatalogHome(HomeScenario.ClockFast) })
        add(CatalogEntry("home-smart-rows") { CatalogHome(HomeScenario.SmartRows) })
        add(CatalogEntry("home-banner") { CatalogHome(HomeScenario.Banner) })
        add(CatalogEntry("apps-grid") { CatalogApps(AppsScenario.Grid) })
        add(CatalogEntry("apps-loading") { CatalogApps(AppsScenario.Loading) })
        add(CatalogEntry("apps-empty") { CatalogApps(AppsScenario.Empty) })
        add(CatalogEntry("apps-error") { CatalogApps(AppsScenario.Error) })
        add(CatalogEntry("apps-move") { CatalogApps(AppsScenario.Move) })
        add(CatalogEntry("apps-menu-pinned") { CatalogApps(AppsScenario.MenuPinned) })
        add(CatalogEntry("apps-menu-unpinned") { CatalogApps(AppsScenario.MenuUnpinned) })
        add(CatalogEntry("apps-menu-delete") { CatalogApps(AppsScenario.MenuDelete) })
        add(CatalogEntry("saver-dots") { CatalogSaver(SaverScenario.Dots) })
        add(CatalogEntry("saver-thin") { CatalogSaver(SaverScenario.Thin) })
        add(CatalogEntry("saver-mono") { CatalogSaver(SaverScenario.Mono) })
        add(CatalogEntry("saver-light") { CatalogSaver(SaverScenario.Light) })
        add(CatalogEntry("saver-night") { CatalogSaver(SaverScenario.Night) })
        add(CatalogEntry("saver-shift") { CatalogSaver(SaverScenario.Shift) })
        add(CatalogEntry("saver-show-now") { CatalogSaver(SaverScenario.ShowNow) })
        add(CatalogEntry("saver-own-walls") { CatalogSaver(SaverScenario.OwnWalls) })
        add(CatalogEntry("l1-tokens-numerals-off") { PaperSignalTheme(signalNumerals = false) { CatalogNumerals() } })
    }

    fun find(id: String?): CatalogEntry? = all.firstOrNull { it.id == id }
}
