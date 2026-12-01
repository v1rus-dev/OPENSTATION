package com.openstation.launcher.app.apps

/** Источник из памяти: список можно менять между обновлениями; запоминает потоки, на которых его опрашивали. */
class FakeAppsSource(var list: List<DiscoveredApp> = emptyList(), var fail: Boolean = false) : InstalledAppsSource {
    val threads = java.util.concurrent.CopyOnWriteArrayList<String>()
    override fun queryAll(): List<DiscoveredApp> {
        threads.add(Thread.currentThread().name)
        if (fail) error("нет доступа")
        return list
    }
}

class MemPrefs : AppsPrefs {
    override var hiddenApps: Set<String> = emptySet()
    override var appOrder: List<String> = emptyList()
    override var pinnedApps: List<String> = emptyList()
    override var lastUsed: Map<String, Long> = emptyMap()
}

class FakePlatform : AppsPlatform {
    val launched = mutableListOf<String>()
    val details = mutableListOf<String>()
    override fun launch(pkg: String): Boolean { launched.add(pkg); return true }
    override fun showDetails(pkg: String): Boolean { details.add(pkg); return true }
}

fun app(pkg: String, label: String = pkg, leanback: Boolean = true) = DiscoveredApp(pkg, label, leanback)

fun apps(n: Int) = (1..n).map { app("p$it", "Приложение %02d".format(it)) }

/** Хост для Compose-тестов (диспетчер «фона» — Main Robolectric: цикл главного потока в тесте приостановлен, настоящий фон не дождаться; диспетчер проверяет AppsStateHolderTest): настоящий [AppsStateHolder] с фейковыми источником/настройками, стек с главным и «Приложениями». */
class AppsUiHarness(n: Int = 14, pinned: List<String> = emptyList(), val uninstalled: MutableList<String> = mutableListOf()) {
    val scope = kotlinx.coroutines.CoroutineScope(kotlinx.coroutines.SupervisorJob() + kotlinx.coroutines.Dispatchers.Main)
    val source = FakeAppsSource(apps(n))
    val prefs = MemPrefs().also { it.pinnedApps = pinned }
    val platform = FakePlatform()
    val stack = com.openstation.launcher.app.nav.ScreenStack()
    val gate = com.openstation.launcher.app.confirm.ConfirmGate(stack, timeoutMs = 60_000)
    val repo = AppsRepository(
        scope, kotlinx.coroutines.Dispatchers.Main, source, prefs, cacheSync = {}, launcherPackage = "launcher", warn = {},
    )
    val holder = AppsStateHolder(
        scope, repo, gate,
        uninstall = { uninstalled.add(it); com.openstation.launcher.daemon.DaemonResult.Ok(Unit) },
        platform = platform, io = kotlinx.coroutines.Dispatchers.Main,
    )

    fun setContent(rule: androidx.compose.ui.test.junit4.ComposeContentTestRule, start: Boolean = true) {
        rule.setContent {
            androidx.compose.runtime.CompositionLocalProvider(com.openstation.launcher.design.focus.LocalAnimatorScale provides 0f) {
                com.openstation.launcher.design.PaperSignalTheme {
                    com.openstation.launcher.app.LauncherApp(stack, gate = gate, apps = holder)
                }
            }
        }
        stack.push(com.openstation.launcher.app.nav.Screen.APPS)
        if (start) holder.start()
    }
}

/** Ожидание условия: `waitUntil` не прокручивает приостановленный цикл главного потока Robolectric, `waitForIdle` — прокручивает. */
fun androidx.compose.ui.test.junit4.ComposeContentTestRule.await(cond: () -> Boolean) {
    repeat(200) {
        waitForIdle()
        if (cond()) return
        Thread.sleep(10)
    }
    throw AssertionError("условие не выполнено за 2 с")
}
