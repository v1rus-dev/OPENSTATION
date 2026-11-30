package com.openstation.launcher.daemon

import org.json.JSONException
import org.json.JSONObject

/**
 * Разбор JSON-объекта с ограничением глубины вложенности: `org.json` разбирает рекурсивно, и тело из десятков тысяч
 * `[` переполняет стек потока (StackOverflowError — не Exception, обычные catch его не ловят).
 */
internal object JsonGuard {
    const val MAX_DEPTH = 64

    fun parseObject(text: String): JSONObject {
        if (exceedsDepth(text)) throw JSONException("too deep")
        return JSONObject(text)
    }

    /** Один проход без рекурсии; скобки внутри строк не считаются. */
    fun exceedsDepth(text: String, max: Int = MAX_DEPTH): Boolean {
        var depth = 0
        var inString = false
        var escaped = false
        for (ch in text) {
            if (inString) {
                if (escaped) escaped = false else if (ch == '\\') escaped = true else if (ch == '"') inString = false
                continue
            }
            when (ch) {
                '"' -> inString = true
                '{', '[' -> if (++depth > max) return true
                '}', ']' -> if (depth > 0) depth--
            }
        }
        return false
    }
}
