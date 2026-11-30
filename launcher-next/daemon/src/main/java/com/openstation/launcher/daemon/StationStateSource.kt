package com.openstation.launcher.daemon

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch

/**
 * Состояние станции из опроса `/api/status` (источник L0–L1; UDP-слушатель 8086 — L3).
 *
 * Интервалы — как в `launcher/` (`MainActivity.pollRunnable`): [idleIntervalMs] 5 с, [activeIntervalMs] 2 с, пока
 * ассистент не `idle`. Критерии «активности» `launcher/` про музыку и страницу главного (UI) не переносятся.
 * Интервалы сверены с `daemon-contract.md` (раздел «Опрос /api/status»: 2 с / 5 с). Потеря связи → [StationState.Disconnected], повтор каждые
 * [retryIntervalMs] (AC-110).
 */
class StationStateSource(
    private val client: DaemonClient,
    private val scope: CoroutineScope,
    private val idleIntervalMs: Long = 5_000L,
    private val activeIntervalMs: Long = 2_000L,
    private val retryIntervalMs: Long = 5_000L,
) {
    private val mutableState = MutableStateFlow<StationState>(StationState.Connecting)
    val state: StateFlow<StationState> = mutableState

    private var job: Job? = null

    /** Запускает опрос; повторный вызов при работающем опросе ничего не делает. */
    @Synchronized
    fun start() {
        if (job?.isActive == true) return
        job = scope.launch {
            while (isActive) {
                val result = client.status()
                // stop()/start() между ответом и записью: устаревший результат не публикуется.
                ensureActive()
                val wait = when (result) {
                    is DaemonResult.Ok -> {
                        val status = StationStatus.fromJson(result.value)
                        mutableState.value = StationState.Connected(status)
                        if (status.assistant.state != "idle") activeIntervalMs else idleIntervalMs
                    }
                    is DaemonError -> {
                        mutableState.value = StationState.Disconnected(result)
                        retryIntervalMs
                    }
                }
                delay(wait)
            }
        }
    }

    @Synchronized
    fun stop() {
        job?.cancel()
        job = null
    }
}
