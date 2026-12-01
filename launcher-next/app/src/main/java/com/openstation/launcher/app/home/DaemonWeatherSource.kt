package com.openstation.launcher.app.home

import androidx.compose.runtime.Stable
import com.openstation.launcher.daemon.DaemonClient
import com.openstation.launcher.daemon.DaemonResult
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import org.json.JSONObject

/**
 * Погода из `GET /api/weather?silent=1` не чаще раза в 120 с (контракт). Формат ответа — как читал `launcher/`
 * (`SpatialScreensaverOverlay.fetchSilentWeatherIfNeeded`): `current.tempC`, `current.conditionText`, `city`.
 * Ошибка или ответ без температуры оставляют предыдущее значение (мигания блока нет); до первого успеха — `null`.
 */
@Stable
class DaemonWeatherSource(
    private val client: DaemonClient,
    scope: CoroutineScope,
    private val intervalMs: Long = 120_000L,
) : WeatherSource {
    private val flow = MutableStateFlow<WeatherInfo?>(null)
    override val weather: StateFlow<WeatherInfo?> get() = flow

    init {
        scope.launch {
            while (isActive) {
                (client.weather() as? DaemonResult.Ok)?.let { parse(it.value) }?.let { flow.value = it }
                delay(intervalMs)
            }
        }
    }

    companion object {
        fun parse(json: JSONObject): WeatherInfo? {
            val cur = json.optJSONObject("current") ?: json
            if (!cur.has("tempC")) return null
            return WeatherInfo(
                tempC = cur.optInt("tempC"),
                conditionText = cur.optString("conditionText", ""),
                city = json.optString("city", cur.optString("city", "")),
            )
        }
    }
}
