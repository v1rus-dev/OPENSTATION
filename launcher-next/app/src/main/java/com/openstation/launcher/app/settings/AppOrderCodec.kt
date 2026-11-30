package com.openstation.launcher.app.settings

import org.json.JSONArray
import org.json.JSONException

/** Порядок приложений хранится как JSON-массив имён пакетов (формат `launcher/`, ключ `app_order`). */
object AppOrderCodec {
    fun encode(packages: List<String>): String = JSONArray(packages.filter { it.isNotBlank() }).toString()

    /** Список пакетов; не-JSON и массив не из строк дают пустой список. */
    fun decode(raw: String?): List<String> {
        if (raw.isNullOrBlank()) return emptyList()
        return try {
            val arr = JSONArray(raw)
            (0 until arr.length()).mapNotNull { (arr.opt(it) as? String)?.takeIf { s -> s.isNotBlank() } }
        } catch (_: JSONException) {
            emptyList()
        }
    }

    /** Приводит сохранённую строку к каноническому виду; `null` — порядка нет. */
    fun normalize(raw: String): String? = decode(raw).takeIf { it.isNotEmpty() }?.let { encode(it) }
}
