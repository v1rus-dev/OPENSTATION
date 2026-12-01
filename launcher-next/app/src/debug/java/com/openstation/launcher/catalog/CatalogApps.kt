package com.openstation.launcher.catalog

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import com.openstation.launcher.app.LauncherApp
import com.openstation.launcher.app.apps.AppsKeys
import com.openstation.launcher.app.apps.AppsPlatform
import com.openstation.launcher.app.apps.AppsPrefs
import com.openstation.launcher.app.apps.AppsRepository
import com.openstation.launcher.app.apps.AppsState
import com.openstation.launcher.app.apps.AppsStateHolder
import com.openstation.launcher.app.apps.DiscoveredApp
import com.openstation.launcher.app.apps.InstalledAppsSource
import com.openstation.launcher.app.apps.MenuItem
import com.openstation.launcher.app.confirm.ConfirmGate
import com.openstation.launcher.app.nav.Layer
import com.openstation.launcher.app.nav.Screen
import com.openstation.launcher.app.nav.ScreenStack
import com.openstation.launcher.daemon.DaemonResult
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.first

/** Сценарии записей каталога экрана «Приложения» (AC-111, матрица A-*); данные фейковые, демон не вызывается. */
enum class AppsScenario { Grid, Loading, Empty, Error, Move, MenuPinned, MenuUnpinned, MenuDelete }

private val FakeInstalled = listOf(
    "Кинотека", "Фото", "Браузер", "Файлы", "Календарь", "Игры", "Подкасты", "Погода", "Часы", "Калькулятор", "Рисование", "Терминал",
    "Плеер", "Диск", "Новости", "Книги", "Караоке", "Камеры", "Здоровье", "Заметки", "Радио", "Видеозвонки", "Диктофон", "Справка",
).mapIndexed { i, name -> DiscoveredApp("demo.app$i", name, leanback = true) }

private class CatalogPrefs(pinned: List<String>) : AppsPrefs {
    override var hiddenApps: Set<String> = emptySet()
    override var appOrder: List<String> = emptyList()
    override var pinnedApps: List<String> = pinned
    override var lastUsed: Map<String, Long> = emptyMap()
}

/** Запись каталога: настоящий экран «Приложений» с фейковым списком; `apps-loading` не запускает загрузку. */
@Composable
fun CatalogApps(s: AppsScenario) {
    val scope = rememberCoroutineScope()
    val stack = remember { ScreenStack().also { it.push(Screen.APPS) } }
    val gate = remember(stack) { ConfirmGate(stack) }
    val pinnedPkg = FakeInstalled.first { it.label == "Фото" }.pkg
    val holder = remember(scope, s) {
        val source = InstalledAppsSource {
            when (s) {
                AppsScenario.Empty -> emptyList()
                AppsScenario.Error -> error("каталог: ошибка загрузки")
                else -> FakeInstalled
            }
        }
        val prefs = CatalogPrefs(if (s == AppsScenario.MenuPinned || s == AppsScenario.Grid) listOf(pinnedPkg) else emptyList())
        val repo = AppsRepository(scope, Dispatchers.Default, source, prefs, cacheSync = {}, launcherPackage = "")
        val platform = object : AppsPlatform {
            override fun launch(pkg: String) = false
            override fun showDetails(pkg: String) = false
        }
        AppsStateHolder(scope, repo, gate, uninstall = { DaemonResult.Ok(Unit) }, platform = platform, io = Dispatchers.Default)
    }
    LaunchedEffect(holder) {
        if (s == AppsScenario.Loading) return@LaunchedEffect
        holder.start().join()
        if (holder.state.first { it !is AppsState.Loading } !is AppsState.Content) return@LaunchedEffect
        when (s) {
            AppsScenario.Move -> holder.startMove(FakeInstalled.first().pkg)
            AppsScenario.MenuPinned -> openMenu(holder, stack, pinnedPkg)
            AppsScenario.MenuUnpinned -> openMenu(holder, stack, FakeInstalled.first().pkg)
            AppsScenario.MenuDelete -> holder.onMenuItem(MenuItem.Delete, pinnedPkg)
            else -> Unit
        }
    }
    LauncherApp(stack, gate = gate, apps = holder)
}

private fun openMenu(holder: AppsStateHolder, stack: ScreenStack, pkg: String) {
    holder.openMenu(pkg)
    stack.pushLayer(Layer.Menu(AppsKeys.MENU_LAYER))
}
