package com.openstation.launcher.daemon

import org.junit.Assert.assertEquals
import org.junit.Test

class LiveOrbStateTest {
    private var now = 1_000L
    private val state = LiveOrbState { now }
    private val s get() = state.snapshot.value

    @Test fun defaults() {
        assertEquals("idle", s.assistantState)
        assertEquals("Алиса", s.assistantName)
        assertEquals("Aoede", s.assistantVoice)
    }

    @Test fun personaIgnoresBlankAndTrims() {
        state.updateAssistantPersona("  Макс ", "")
        assertEquals("Макс", s.assistantName)
        assertEquals("Aoede", s.assistantVoice)
        state.updateAssistantPersona(null, " Puck ")
        assertEquals("Макс", s.assistantName)
        assertEquals("Puck", s.assistantVoice)
    }

    @Test fun activeStateStampsLastActive() {
        state.updateAssistantEvent("listening", "привет", "", "", "")
        assertEquals(1_000L, s.lastActiveAtMs)
        assertEquals("привет", s.liveUserText)
        now = 2_000
        state.updateAssistantEvent("error", "", "", "", "oops")
        assertEquals(1_000L, s.lastActiveAtMs) // error не считается активностью
        assertEquals("oops", s.lastError)
        assertEquals(2_000L, s.lastReplyAtMs)
    }

    @Test fun newModelReplyStampsLastReplyOnlyWhenChanged() {
        state.updateAssistantEvent("speaking", "", "", "ответ", "")
        assertEquals(1_000L, s.lastReplyAtMs)
        now = 3_000
        state.updateAssistantEvent("speaking", "", "", "ответ", "")
        assertEquals(1_000L, s.lastReplyAtMs)
        assertEquals("ответ", s.lastModelText)
    }

    @Test fun liveModelFallsBackToLastModel() {
        state.updateAssistantEvent("speaking", "", "частично", "", "")
        assertEquals("частично", s.lastModelText)
        assertEquals(1_000L, s.lastReplyAtMs)
    }

    @Test fun connectingFromIdleClearsStaleTextAndError() {
        state.updateAssistantEvent("speaking", "", "", "старый", "")
        state.updateAssistantEvent("idle", "", "", "", "")
        state.updateAssistantEvent("error", "", "", "", "ошибка")
        state.updateAssistantEvent("idle", "", "", "", "")
        state.updateAssistantEvent("connecting", "", "", "", "")
        assertEquals("", s.lastModelText)
        assertEquals("", s.lastError)
    }

    @Test fun idleResetsLevelsAndStampsReplyAfterActivity() {
        state.updateAssistantEvent("speaking", "", "", "ответ", "")
        state.updateVoiceLevel("", 0.8f, 0.4f)
        assertEquals(0.8f, s.ttsRms, 0f)
        now = 5_000
        state.updateAssistantEvent("idle", "", "", "", "")
        assertEquals(0f, s.ttsRms, 0f)
        assertEquals(0f, s.micRms, 0f)
        assertEquals(5_000L, s.lastReplyAtMs)
    }

    @Test fun voiceLevelClampsAndSwitchesState() {
        state.updateVoiceLevel("listening", 5f, -1f)
        assertEquals("listening", s.assistantState)
        assertEquals(1f, s.ttsRms, 0f)
        assertEquals(0f, s.micRms, 0f)
        assertEquals(1_000L, s.lastActiveAtMs)
    }

    @Test fun voiceLevelIdleAfterReplyStampsLastReply() {
        state.updateAssistantEvent("speaking", "", "", "текст", "")
        now = 9_000
        state.updateVoiceLevel("idle", 0f, 0f)
        assertEquals("idle", s.assistantState)
        assertEquals(9_000L, s.lastReplyAtMs)
    }

    @Test fun udpEventOverloadsDelegate() {
        state.updateAssistantEvent(UdpEvent.AssistantEvent("thinking", "u", "m", "", ""))
        assertEquals("thinking", s.assistantState)
        state.updateVoiceLevel(UdpEvent.VoiceLevel("", 0.1f, 0.2f))
        assertEquals(0.2f, s.micRms, 0f)
    }
}
