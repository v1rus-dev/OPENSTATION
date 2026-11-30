package com.openstation.launcher.daemon

import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class StationCapabilitiesTest {
    @Test fun defaultsMatchLegacy() {
        val d = StationCapabilities()
        assertEquals(8, d.voices.size)
        assertEquals(listOf("auto", "speakers", "headphones", "both", "hdmi"), d.audioRoutes)
        assertEquals(12, d.inputActions.size)
    }

    @Test fun mergedTakesDaemonValuesAndFiltersSpecials() {
        val c = StationCapabilities().merged(JSONObject("""{
            "voices":[{"id":"Zed","gender":"male"},{"id":" "},{"id":"Amy"}],
            "audioRoutes":["auto","auto"," hdmi "],
            "eqPresets":["flat","custom"],
            "ledModes":["off","voice"],
            "inputActions":["none"]
        }"""))
        assertEquals(listOf("Zed" to "Zed (муж.)", "Amy" to "Amy (жен.)"), c.voices)
        assertEquals(listOf("auto", "hdmi"), c.audioRoutes)
        assertEquals(listOf("flat"), c.eqPresets)
        assertEquals(listOf("off"), c.ringModes)
        assertEquals(listOf("none"), c.inputActions)
    }

    @Test fun emptyOrMissingFieldsKeepPrevious() {
        val base = StationCapabilities()
        val c = base.merged(JSONObject("""{"voices":[],"audioRoutes":[],"eqPresets":["custom"],"ledModes":["voice"]}"""))
        assertEquals(base, c)
        assertTrue(base.merged(JSONObject()) == base)
    }
}
