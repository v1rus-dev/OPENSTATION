package com.openstation.launcher.app.home

import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class DaemonWeatherSourceTest {
    @Test fun parsesCurrentBlock() {
        val w = DaemonWeatherSource.parse(JSONObject("""{"city":"Москва","current":{"tempC":-3,"conditionText":"Облачно"}}"""))
        assertEquals(WeatherInfo(-3, "Облачно", "Москва"), w)
    }

    @Test fun parsesFlatObjectAndCityFromCurrent() {
        assertEquals(WeatherInfo(5, "", "Омск"), DaemonWeatherSource.parse(JSONObject("""{"tempC":5,"city":"Омск"}""")))
    }

    @Test fun noTemperatureMeansNoWeather() {
        assertNull(DaemonWeatherSource.parse(JSONObject("""{"city":"Москва","current":{}}""")))
        assertNull(DaemonWeatherSource.parse(JSONObject("{}")))
    }

    @Test fun temperatureUsesRealMinus() {
        assertEquals("−3°", formatTemp(-3))
        assertEquals("21°", formatTemp(21))
        assertEquals("0°", formatTemp(0))
    }
}
