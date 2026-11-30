package com.openstation.launcher.app.settings

import android.content.SharedPreferences

/** Хранилище в памяти: настоящий `SharedPreferences` в JVM-тестах недоступен. [failCommit] имитирует сбой записи. */
class FakeSharedPreferences(initial: Map<String, Any> = emptyMap()) : SharedPreferences {
    val data = LinkedHashMap<String, Any>(initial)
    var failCommit = false
    var commitCount = 0
    var applyCount = 0

    override fun getAll(): MutableMap<String, *> = LinkedHashMap(data)
    override fun getString(key: String?, defValue: String?): String? = data[key] as? String ?: defValue
    @Suppress("UNCHECKED_CAST")
    override fun getStringSet(key: String?, defValues: MutableSet<String>?): MutableSet<String>? =
        (data[key] as? Set<String>)?.toMutableSet() ?: defValues
    override fun getInt(key: String?, defValue: Int): Int = data[key] as? Int ?: defValue
    override fun getLong(key: String?, defValue: Long): Long = data[key] as? Long ?: defValue
    override fun getFloat(key: String?, defValue: Float): Float = data[key] as? Float ?: defValue
    override fun getBoolean(key: String?, defValue: Boolean): Boolean = data[key] as? Boolean ?: defValue
    override fun contains(key: String?): Boolean = data.containsKey(key)
    override fun edit(): SharedPreferences.Editor = Editor()
    override fun registerOnSharedPreferenceChangeListener(listener: SharedPreferences.OnSharedPreferenceChangeListener?) = Unit
    override fun unregisterOnSharedPreferenceChangeListener(listener: SharedPreferences.OnSharedPreferenceChangeListener?) = Unit

    private inner class Editor : SharedPreferences.Editor {
        private val puts = LinkedHashMap<String, Any>()
        private val removes = LinkedHashSet<String>()
        private var clear = false

        override fun putString(key: String, value: String?) = apply { stage(key, value) }
        override fun putStringSet(key: String, values: MutableSet<String>?) = apply { stage(key, values?.toSet()) }
        override fun putInt(key: String, value: Int) = apply { stage(key, value) }
        override fun putLong(key: String, value: Long) = apply { stage(key, value) }
        override fun putFloat(key: String, value: Float) = apply { stage(key, value) }
        override fun putBoolean(key: String, value: Boolean) = apply { stage(key, value) }
        override fun remove(key: String) = apply { puts.remove(key); removes.add(key) }
        override fun clear() = apply { clear = true }

        private fun stage(key: String, value: Any?) {
            if (value == null) { puts.remove(key); removes.add(key) } else { removes.remove(key); puts[key] = value }
        }

        private fun write() {
            if (clear) data.clear()
            removes.forEach { data.remove(it) }
            data.putAll(puts)
        }

        override fun commit(): Boolean {
            commitCount++
            if (failCommit) return false
            write()
            return true
        }

        override fun apply() { applyCount++; write() }
    }
}
