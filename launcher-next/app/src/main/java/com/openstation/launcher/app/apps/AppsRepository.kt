package com.openstation.launcher.app.apps

import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.drawable.Drawable
import android.util.Log
import com.openstation.launcher.app.home.HomeApp
import com.openstation.launcher.app.home.HomeAppsSource
import com.openstation.launcher.app.home.selectHomeApps
import com.openstation.launcher.app.settings.SettingsStore
import java.util.Locale
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject

/** Приложение, найденное в системе (до применения порядка и скрытия). */
data class DiscoveredApp(val pkg: String, val label: String, val leanback: Boolean)

/** Источник установленных приложений; [queryAll] блокирующий — вызывается только на фоновом диспетчере. */
fun interface InstalledAppsSource {
    fun queryAll(): List<DiscoveredApp>
}

/** Пользовательские настройки списка; в приложении — [SettingsAppsPrefs] поверх `SettingsStore`. */
interface AppsPrefs {
    var hiddenApps: Set<String>
    var appOrder: List<String>
    var pinnedApps: List<String>
    var lastUsed: Map<String, Long>
}

class SettingsAppsPrefs(private val store: SettingsStore) : AppsPrefs {
    override var hiddenApps by store::hiddenApps
    override var appOrder by store::appOrder
    override var pinnedApps by store::pinnedApps
    override var lastUsed by store::appLastUsed
}

/**
 * Список приложений (AC-111): поиск в системе, порядок/скрытие по [StationAppsPolicy], закрепление, обновление по
 * событиям пакетов и синхронизация `POST /api/apps/cache` ([cacheSync], тело — массив `{package,label,leanback}`
 * всех найденных приложений, как в `launcher/`). Тяжёлая работа (опрос системы, значки, настройки) — на [io];
 * состояния публикуются из [scope]. Одновременно идёт одно обновление.
 *
 * Для главного экрана реализует [HomeAppsSource]: закреплённые, затем последние запущенные (выбор — `selectHomeApps`);
 * значки — только у плиток, попавших в ряд.
 */
class AppsRepository(
    private val scope: CoroutineScope,
    private val io: CoroutineDispatcher,
    private val source: InstalledAppsSource,
    private val prefs: AppsPrefs,
    private val cacheSync: suspend (JSONArray) -> Unit,
    private val launcherPackage: String,
    val icons: IconCache<Bitmap>? = null,
    private val homeIcon: (Bitmap) -> Drawable? = { null },
    private val now: () -> Long = System::currentTimeMillis,
    private val eventDebounceMs: Long = 400,
    /** Предупреждения (без данных пользователя); в JVM-тестах `android.util.Log` недоступен. */
    private val warn: (String) -> Unit = { Log.w(TAG, it) },
) : HomeAppsSource {
    private val _state = MutableStateFlow<AppsState>(AppsState.Loading)
    val state: StateFlow<AppsState> = _state.asStateFlow()

    private val _home = MutableStateFlow<List<HomeApp>>(emptyList())
    override val apps: StateFlow<List<HomeApp>> = _home.asStateFlow()

    private val mutex = Mutex()
    private var discovered: List<DiscoveredApp> = emptyList()
    private var pendingEvent: Job? = null

    /**
     * Загрузка списка. [showLoading] — показать скелетон (первая загрузка и «Повторить»); обновление по событию идёт
     * без него. Ошибка при уже показанном списке состояние не меняет.
     */
    fun refresh(showLoading: Boolean = _state.value !is AppsState.Content, resetIcons: Boolean = false): Job = scope.launch {
        mutex.withLock {
            if (showLoading) _state.value = AppsState.Loading
            val loaded = runCatching { withContext(io) { if (resetIcons) icons?.clear(); loadAndCompute() } }
            loaded.onFailure {
                warn("список приложений не загружен: ${it.javaClass.simpleName}")
                if (_state.value !is AppsState.Content) _state.value = AppsState.Error
            }
            loaded.onSuccess { publish(it) }
            if (loaded.isSuccess) syncCache()
        }
    }

    /** `PACKAGE_ADDED/REMOVED/CHANGED`: события приходят пачками — обновление через [eventDebounceMs]. */
    fun onPackageEvent() {
        pendingEvent?.cancel()
        pendingEvent = scope.launch {
            delay(eventDebounceMs)
            refresh(showLoading = false, resetIcons = true).join() // обновлённое приложение могло сменить значок
        }
    }

    fun setPinned(pkg: String, pinned: Boolean): Job = mutate {
        val cur = prefs.pinnedApps.filter { it != pkg }
        prefs.pinnedApps = if (pinned) cur + pkg else cur
    }

    /** Скрыть приложение; затем — обновление списка и `POST /api/apps/cache` (AC-111). */
    fun hide(pkg: String): Job = mutate(sync = true) {
        prefs.hiddenApps = StationAppsPolicy.sanitizeHiddenPackages(prefs.hiddenApps + pkg)
        prefs.pinnedApps = prefs.pinnedApps.filter { it != pkg }
    }

    fun saveOrder(order: List<String>): Job = mutate { prefs.appOrder = StationAppsPolicy.sanitizeSavedOrder(order) }

    /** Запуск из лаунчера: нужен ряду «Приложения» главного («последние запущенные»). */
    fun markLaunched(pkg: String): Job = mutate { prefs.lastUsed = prefs.lastUsed + (pkg to now()) }

    private fun mutate(sync: Boolean = false, change: () -> Unit): Job = scope.launch {
        mutex.withLock {
            val computed = withContext(io) { change(); compute(discovered) }
            publish(computed)
            if (sync) syncCache()
        }
    }

    private class Computed(val entries: List<AppEntry>, val home: List<HomeApp>)

    private fun loadAndCompute(): Computed {
        discovered = source.queryAll()
            .filterNot { StationAppsPolicy.shouldSkipDiscoveredPackage(it.pkg, launcherPackage) }
            .distinctBy { it.pkg }
            // Как в `launcher/`: leanback-приложения первыми, затем по названию.
            .sortedWith(compareByDescending<DiscoveredApp> { it.leanback }.thenBy { it.label.lowercase(Locale.getDefault()) })
        return compute(discovered)
    }

    /** Вне главного потока: читает настройки и (для ряда главного) значки. */
    private fun compute(all: List<DiscoveredApp>): Computed {
        val visible = StationAppsPolicy.buildVisibleEntries(all, prefs.appOrder, prefs.hiddenApps) { it.pkg }
        val pinned = prefs.pinnedApps.toSet()
        val lastUsed = prefs.lastUsed
        val entries = visible.map { AppEntry(it.pkg, it.label, it.leanback, it.pkg in pinned) }
        val candidates = entries.map { HomeApp(it.pkg, it.label, it.pinned, lastUsed[it.pkg] ?: 0L) }
        val home = selectHomeApps(candidates).map { app ->
            val bmp = icons?.get(app.id)
            app.copy(icon = bmp?.let { drawableFor(app.id, it) })
        }
        return Computed(entries, home)
    }

    /** Тот же Drawable для того же Bitmap: иначе `HomeApp` (поле по ссылке) каждый раз «новый» и главный рекомпозируется зря. */
    private val homeDrawables = HashMap<String, Pair<Bitmap, Drawable?>>()

    private fun drawableFor(pkg: String, bmp: Bitmap): Drawable? {
        homeDrawables[pkg]?.takeIf { it.first === bmp }?.let { return it.second }
        return homeIcon(bmp).also { homeDrawables[pkg] = bmp to it }
    }

    private fun publish(c: Computed) {
        _state.value = if (c.entries.isEmpty()) AppsState.Empty else AppsState.Content(c.entries)
        _home.value = c.home
    }

    private suspend fun syncCache() {
        val arr = JSONArray()
        discovered.forEach { arr.put(JSONObject().put("package", it.pkg).put("label", it.label).put("leanback", it.leanback)) }
        runCatching { cacheSync(arr) }.onFailure { warn("apps/cache не отправлен: ${it.javaClass.simpleName}") }
    }

    companion object { private const val TAG = "AppsRepository" }
}

/** Системный источник: leanback- и обычные launcher-активности (как `loadAndRenderApps` в `launcher/`). */
class PackageManagerAppsSource(private val pm: PackageManager) : InstalledAppsSource {
    override fun queryAll(): List<DiscoveredApp> {
        val found = LinkedHashMap<String, DiscoveredApp>()
        fun collect(category: String, leanback: Boolean) {
            val list = pm.queryIntentActivities(Intent(Intent.ACTION_MAIN).addCategory(category), 0)
            for (ri in list) {
                val pkg = ri.activityInfo?.packageName ?: continue
                if (found[pkg]?.leanback == true) continue
                val label = runCatching { ri.loadLabel(pm).toString() }.getOrDefault(pkg)
                found[pkg] = DiscoveredApp(pkg, label, leanback)
            }
        }
        collect(Intent.CATEGORY_LEANBACK_LAUNCHER, true)
        collect(Intent.CATEGORY_LAUNCHER, false)
        return found.values.toList()
    }
}

/** Значок размером плитки: рисуется в [Bitmap] на фоновом потоке, поэтому на плитке остаётся только готовая картинка. */
fun packageIconLoader(context: Context, sizePx: Int): (String) -> Bitmap? {
    val pm = context.packageManager
    return { pkg ->
        runCatching {
            val d: Drawable = pm.getApplicationIcon(pkg)
            val bmp = Bitmap.createBitmap(sizePx, sizePx, Bitmap.Config.ARGB_8888)
            d.setBounds(0, 0, sizePx, sizePx)
            d.draw(Canvas(bmp))
            bmp
        }.getOrNull()
    }
}
