package com.openstation.launcher.daemon

/**
 * Источник значения заголовка `Authorization`; вызывается перед каждым запросом.
 * До M2a токена нет — [None]. Значение никогда не логируется.
 */
fun interface AuthHeaderProvider {
    fun authorization(): String?

    companion object {
        val None = AuthHeaderProvider { null }
    }
}
