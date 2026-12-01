package com.openstation.launcher.app.apps

/**
 * LRU-кэш значков размером плитки: не больше [maxEntries] записей, при переполнении вытесняется давно не
 * запрашивавшийся. [load] вызывается вне главного потока (вызывающий отвечает за диспетчер); `null` из [load]
 * (значка нет) тоже не кэшируется — повторный запрос снова вызовет загрузку. Потокобезопасен.
 */
class IconCache<T : Any>(private val maxEntries: Int, private val load: (String) -> T?) {
    init { require(maxEntries > 0) }

    private val map = object : LinkedHashMap<String, T>(16, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, T>?): Boolean = size > maxEntries
    }

    /** Значок из кэша без загрузки (безопасно на главном потоке). */
    fun peek(key: String): T? = synchronized(map) { map[key] }

    /** Значок из кэша или загруженный. Блокирующая: вызывать на фоновом диспетчере. */
    fun get(key: String): T? {
        peek(key)?.let { return it }
        val loaded = load(key) ?: return null
        synchronized(map) { map[key] = loaded }
        return loaded
    }

    val size: Int get() = synchronized(map) { map.size }
    fun clear() = synchronized(map) { map.clear() }
    fun remove(key: String) { synchronized(map) { map.remove(key) } }
}
