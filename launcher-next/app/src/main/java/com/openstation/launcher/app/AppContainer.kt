package com.openstation.launcher.app

import android.content.Context
import android.graphics.drawable.BitmapDrawable
import com.openstation.launcher.app.home.DaemonWeatherSource
import com.openstation.launcher.app.apps.AndroidAppsPlatform
import com.openstation.launcher.app.apps.AppsRepository
import com.openstation.launcher.app.apps.AppsStateHolder
import com.openstation.launcher.app.apps.IconCache
import com.openstation.launcher.app.apps.PackageEventsReceiver
import com.openstation.launcher.app.apps.PackageManagerAppsSource
import com.openstation.launcher.app.apps.SettingsAppsPrefs
import com.openstation.launcher.app.apps.packageIconLoader
import com.openstation.launcher.app.confirm.ConfirmGate
import com.openstation.launcher.app.home.FixedNowPlayingSource
import com.openstation.launcher.app.home.HomeStateHolder
import com.openstation.launcher.app.home.WifiStatusSource
import com.openstation.launcher.app.nav.ScreenStack
import com.openstation.launcher.app.screensaver.BitmapBounds
import com.openstation.launcher.app.screensaver.SaverBlockSources
import com.openstation.launcher.app.screensaver.SaverConfig
import com.openstation.launcher.app.screensaver.SaverKeyRouter
import com.openstation.launcher.app.screensaver.SaverSetup
import com.openstation.launcher.app.screensaver.ScreensaverController
import com.openstation.launcher.app.screensaver.Wallpaper
import com.openstation.launcher.app.screensaver.WallpaperCatalog
import com.openstation.launcher.app.screensaver.WallpaperDecoder
import com.openstation.launcher.app.screensaver.WallpaperValidator
import com.openstation.launcher.R
import android.util.Log
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.launchIn
import kotlinx.coroutines.flow.onEach
import kotlinx.coroutines.launch
import com.openstation.launcher.app.settings.SettingsStore
import com.openstation.launcher.daemon.AssistButtonAction
import com.openstation.launcher.daemon.DaemonClient
import com.openstation.launcher.daemon.StationStateSource
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob

/**
 * Ручное DI (plan §6): одно место, где собираются держатели состояния. Живёт столько же, сколько процесс UI;
 * ViewModel-Compose не используется.
 */
class AppContainer(context: Context) {
    private val appContext = context.applicationContext
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)

    val settings: SettingsStore by lazy { SettingsStore.create(appContext) }

    /** Стек экранов: один на Activity (смена конфигурации обрабатывается без пересоздания, configChanges). */
    val screenStack = ScreenStack()

    val daemon: DaemonClient by lazy { DaemonClient() }

    /** Опрос `/api/status`; запускается и останавливается Activity (`onStart`/`onStop`). */
    val stationSource: StationStateSource by lazy { StationStateSource(daemon, scope) }

    /** Шлюз подтверждения (AC-145): диалог слоем поверх стека экранов. */
    val gate: ConfirmGate by lazy { ConfirmGate(screenStack) }

    /**
     * Список приложений (T-15): опрос системы, значки (LRU размера плитки 88 fpx), закрепление/скрытие/порядок и
     * `POST /api/apps/cache`; источник ряда «Приложения» главного. Значки и опрос — на `Dispatchers.IO`.
     */
    val appsRepository: AppsRepository by lazy {
        val tilePx = (appContext.resources.displayMetrics.widthPixels * 88f / 1920f).toInt().coerceAtLeast(1)
        AppsRepository(
            scope = scope,
            io = Dispatchers.IO,
            source = PackageManagerAppsSource(appContext.packageManager),
            prefs = SettingsAppsPrefs(settings),
            cacheSync = { daemon.appsCache(it) },
            launcherPackage = appContext.packageName,
            icons = IconCache(maxEntries = 64, load = packageIconLoader(appContext, tilePx)),
            homeIcon = { BitmapDrawable(appContext.resources, it) },
        )
    }

    val apps: AppsStateHolder by lazy {
        AppsStateHolder(
            scope = scope, repo = appsRepository, gate = gate,
            uninstall = { daemon.appsUninstall(it) },
            platform = AndroidAppsPlatform(appContext), io = Dispatchers.IO,
        )
    }

    private var appsStarted = false
    private val packageEvents by lazy { PackageEventsReceiver { appsRepository.onPackageEvent() } }

    /** Подписка на события пакетов и первая загрузка списка; вызывается один раз при создании Activity. */
    fun startApps() {
        if (appsStarted) return
        appsStarted = true
        packageEvents.register(appContext)
        appsRepository.refresh()
    }

    /** Главный экран (T-14). Трек — пустой источник до L3; приложения — [appsRepository]. */
    val home: HomeStateHolder by lazy {
        val assist = AssistButtonAction(daemon)
        HomeStateHolder(
            scope = scope,
            station = stationSource.state,
            nowPlaying = FixedNowPlayingSource(),
            apps = appsRepository,
            weather = DaemonWeatherSource(daemon, scope),
            wifi = WifiStatusSource(appContext).connected,
            assist = { assist.run() },
        )
    }

    /** Заставка (T-16): запреты, автомат простоя, маршрутизатор клавиш и список обоев (читается на IO при старте). */
    val saverBlockers by lazy { SaverBlockSources(screenStack) }
    private val saverWallpapers = MutableStateFlow<List<Wallpaper>>(emptyList())

    val saverController: ScreensaverController by lazy {
        ScreensaverController(
            scope = scope,
            idleMinutes = { settings.screensaverIdleMinutes },
            blockers = saverBlockers::current,
            wallpaperCount = { saverWallpapers.value.size },
            minutesOptions = SettingsStore.SCREENSAVER_OPTIONS,
        ).also { c -> saverBlockers.external.onEach { c.onBlockersChanged() }.launchIn(scope) }
    }

    val saverKeys: SaverKeyRouter by lazy { SaverKeyRouter(saverController) }

    private val wallpaperDecoder by lazy {
        WallpaperDecoder(
            openBuiltin = { appContext.resources.openRawResource(it) },
            io = Dispatchers.IO,
            log = { Log.w(TAG, it) },
        )
    }

    /** Вид заставки — снимок настроек на создание Activity (экран настроек — L4a); список обоев — один раз при старте. */
    val saverSetup: SaverSetup by lazy {
        SaverSetup(saverController, SaverConfig.from(settings), saverWallpapers, wallpaperDecoder)
    }

    /** Загрузка списка обоев (каталог и проверка файлов — на IO); вызывается при создании Activity. */
    fun startSaver() {
        scope.launch(Dispatchers.IO) {
            val catalog = WallpaperCatalog(
                dir = appContext.getExternalFilesDir(WALLPAPERS_DIR),
                builtin = BUILTIN_WALLPAPERS,
                validator = WallpaperValidator(BitmapBounds) { Log.w(TAG, it) },
            )
            saverWallpapers.value = catalog.load()
        }
    }

    private companion object {
        const val TAG = "Saver"
        const val WALLPAPERS_DIR = "wallpapers"
        val BUILTIN_WALLPAPERS = listOf(R.drawable.wall_builtin_1, R.drawable.wall_builtin_2, R.drawable.wall_builtin_3, R.drawable.wall_builtin_4)
    }
}
