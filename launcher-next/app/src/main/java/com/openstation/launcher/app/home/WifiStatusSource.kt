package com.openstation.launcher.app.home

import android.content.Context
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow

/**
 * Подключена ли приставка к Wi-Fi (значок в верхней строке). Читает только транспорт сети по умолчанию
 * (`ACCESS_NETWORK_STATE`, объявлен в `:daemon`): имя сети (SSID) требует геолокации и не запрашивается.
 * Callback живёт до конца процесса; источник создаётся один раз в `AppContainer`.
 */
class WifiStatusSource(context: Context) {
    private val flow = MutableStateFlow(false)
    val connected: StateFlow<Boolean> get() = flow

    init {
        val cm = context.applicationContext.getSystemService(ConnectivityManager::class.java)
        cm?.registerDefaultNetworkCallback(object : ConnectivityManager.NetworkCallback() {
            override fun onCapabilitiesChanged(network: Network, caps: NetworkCapabilities) {
                flow.value = caps.hasTransport(NetworkCapabilities.TRANSPORT_WIFI)
            }

            override fun onLost(network: Network) { flow.value = false }
        })
    }
}
