package com.openstation.launcher.daemon

import android.content.Context
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import java.net.Inet4Address
import java.net.NetworkInterface

/**
 * IPv4-адрес станции в локальной сети (Wi-Fi/Ethernet) для экранов «Сеть» и мастера. Копия `LocalNetworkAddress`
 * и `SetupAddress.isUsableIpv4` из `launcher/` (`d82751706b`) без изменения поведения.
 */
object LocalNetworkAddress {
    /** Пустая строка, если подходящего адреса нет. */
    fun find(context: Context): String {
        try {
            val manager = context.getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager
            if (manager != null) {
                val networks = LinkedHashSet<Network>()
                manager.activeNetwork?.let { networks.add(it) }
                networks.addAll(manager.allNetworks)
                for (network in networks) {
                    val caps = manager.getNetworkCapabilities(network) ?: continue
                    if (!caps.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) &&
                        !caps.hasTransport(NetworkCapabilities.TRANSPORT_ETHERNET)
                    ) continue
                    val addresses = manager.getLinkProperties(network)?.linkAddresses ?: continue
                    for (link in addresses) {
                        val address = link.address
                        if (address is Inet4Address) {
                            val ip = address.hostAddress ?: continue
                            if (isUsableIpv4(ip)) return ip
                        }
                    }
                }
                return ""
            }
        } catch (_: Exception) { }
        // Запасной путь — только если служба связи Android недоступна (как в legacy).
        try {
            val interfaces = NetworkInterface.getNetworkInterfaces()
            while (interfaces.hasMoreElements()) {
                val iface = interfaces.nextElement()
                if (!iface.isUp || iface.isLoopback ||
                    !(iface.name.startsWith("wlan") || iface.name.startsWith("eth"))
                ) continue
                val addresses = iface.inetAddresses
                while (addresses.hasMoreElements()) {
                    val address = addresses.nextElement()
                    if (address is Inet4Address) {
                        val ip = address.hostAddress ?: continue
                        if (isUsableIpv4(ip)) return ip
                    }
                }
            }
        } catch (_: Exception) { }
        return ""
    }

    /** Годный unicast-адрес: не loopback (127.x), не link-local (169.254.x), первый октет 1..223. */
    fun isUsableIpv4(value: String): Boolean {
        val parts = value.split('.')
        if (parts.size != 4) return false
        val bytes = parts.map { part ->
            if (part.isEmpty() || part.length > 3 || part.any { it !in '0'..'9' }) return false
            part.toIntOrNull()?.takeIf { it in 0..255 } ?: return false
        }
        return bytes[0] in 1..223 && bytes[0] != 127 && !(bytes[0] == 169 && bytes[1] == 254)
    }
}
