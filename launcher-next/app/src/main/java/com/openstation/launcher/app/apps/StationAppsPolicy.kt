package com.openstation.launcher.app.apps

/**
 * Правила списка приложений станции — КОПИЯ `launcher/.../StationAppsPolicy.kt` (`launcher-next` от него не зависит,
 * `check_isolation.py`). Перенесены: пропуск служебных пакетов, очистка скрытых и сохранённого порядка, порядок
 * (сохранённый → остальные в исходном порядке после него), скрытие.
 * Отличие от оригинала: плитки «Маркет приложений» и «Музыка» в сетке нет (маркет скрыт, AC-129; музыка — отдельный
 * экран), поэтому `buildVisibleEntries` ничего не вставляет первым; служебные идентификаторы маркета по-прежнему
 * отбрасываются из старых настроек. Закрепление на главном — новое понятие `next`, хранится отдельно ([AppsRepository]).
 */
object StationAppsPolicy {
    const val PKG_OPENSTATION_APPS = "__openstation_apps__"
    const val PKG_VIRTUAL_MARKET_API = "com.openstation.market"
    const val PKG_VIRTUAL_MUSIC_API = "com.openstation.music"

    private val MARKET_IDS = setOf(PKG_OPENSTATION_APPS, PKG_VIRTUAL_MARKET_API)

    fun isMarketPackage(pkg: String?): Boolean = !pkg.isNullOrBlank() && MARKET_IDS.contains(pkg.trim())

    /** Пакеты, которые в сетку не попадают: сам лаунчер, клавиатура станции, виртуальные маркет/музыка, Яндекс. */
    fun shouldSkipDiscoveredPackage(pkg: String?, launcherPackage: String): Boolean {
        if (pkg.isNullOrBlank()) return true
        val p = pkg.trim()
        return p == launcherPackage ||
            p == "com.openstation.ime" ||
            p == PKG_VIRTUAL_MARKET_API ||
            p == PKG_VIRTUAL_MUSIC_API ||
            p.startsWith("com.yandex.") ||
            p.startsWith("ru.yandex.")
    }

    fun sanitizeHiddenPackages(raw: Set<String>): Set<String> =
        raw.mapNotNull { it.trim().takeIf { p -> p.isNotEmpty() && !isMarketPackage(p) } }.toSet()

    /** Порядок без пустых, дублей и служебных идентификаторов маркета. */
    fun sanitizeSavedOrder(rawOrder: List<String>): List<String> {
        val seen = HashSet<String>(rawOrder.size)
        return rawOrder.mapNotNull { it.trim().takeIf { p -> p.isNotEmpty() && !isMarketPackage(p) && seen.add(p) } }
    }

    /**
     * Видимый список: пакеты из [savedOrder] — в сохранённом порядке, остальные — после них в порядке [installedEntries];
     * скрытые убраны; дубли пакета и служебные идентификаторы маркета отброшены.
     */
    fun <T> buildVisibleEntries(
        installedEntries: List<T>,
        savedOrder: List<String>,
        hiddenPackages: Set<String>,
        pkgOf: (T) -> String,
    ): List<T> {
        val hidden = sanitizeHiddenPackages(hiddenPackages)
        val orderIdx = HashMap<String, Int>()
        sanitizeSavedOrder(savedOrder).forEachIndexed { i, p -> orderIdx[p] = i }
        val seen = HashSet<String>()
        val unique = installedEntries.filter { val p = pkgOf(it); p.isNotEmpty() && !isMarketPackage(p) && seen.add(p) }
        // Стабильная сортировка: пакеты без сохранённой позиции идут после сохранённых и держат исходный порядок.
        return unique.sortedBy { orderIdx[pkgOf(it)] ?: (OFFSET_UNSAVED) }.filter { pkgOf(it) !in hidden }
    }

    private const val OFFSET_UNSAVED = 10_000
}
