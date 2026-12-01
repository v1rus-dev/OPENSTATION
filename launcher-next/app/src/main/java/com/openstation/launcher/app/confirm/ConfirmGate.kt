package com.openstation.launcher.app.confirm

import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.collectAsState
import androidx.compose.ui.res.stringResource
import com.openstation.launcher.R
import com.openstation.launcher.app.nav.LAYER_INITIAL_FOCUS
import com.openstation.launcher.app.nav.Layer
import com.openstation.launcher.app.nav.ScreenStack
import com.openstation.launcher.design.dialog.ConfirmDialog
import com.openstation.launcher.design.dialog.ConfirmKind
import com.openstation.launcher.design.dialog.DialogParam
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.coroutines.coroutineScope

/** Решение пользователя. «Подтверждено» бывает только по действию пользователя в диалоге (AC-145). */
sealed interface ConfirmResult {
    /** [overrideMismatch] — подтверждён шаг AC-147 («записать несмотря на несовпадение ревизии»). */
    data class Confirmed(val overrideMismatch: Boolean = false) : ConfirmResult
    data object Cancelled : ConfirmResult
}

/** Показанный сейчас диалог и канал ответа. */
class PendingConfirm internal constructor(val spec: DialogSpec, internal val answer: CompletableDeferred<Boolean>)

/**
 * Шлюз подтверждения (AC-145): [confirm] показывает диалог слоем поверх [stack] и приостанавливается до решения.
 * Отмена — «Отмена», Back (слой закрыт стеком) и тайм-аут [timeoutMs] (по умолчанию 30 с); подтверждение — только
 * действие пользователя. Вызывающий обязан выполнять запрос к демону только после [ConfirmResult.Confirmed].
 * Диалог один за раз: вызов при открытом диалоге сразу даёт [ConfirmResult.Cancelled]. Вызовы — с главного потока.
 */
class ConfirmGate(
    private val stack: ScreenStack,
    private val timeoutMs: Long = ConfirmDialogPolicy.TIMEOUT_MS,
) {
    private val _pending = MutableStateFlow<PendingConfirm?>(null)
    val pending: StateFlow<PendingConfirm?> = _pending.asStateFlow()

    suspend fun confirm(spec: DialogSpec): ConfirmResult {
        if (_pending.value != null) return ConfirmResult.Cancelled
        val answer = CompletableDeferred<Boolean>()
        val layer = Layer.Dialog(LAYER_ID)
        _pending.value = PendingConfirm(spec, answer)
        stack.pushLayer(layer)
        return try {
            coroutineScope {
                // Back (или Home/pop) закрывает слой без нашего участия — это отмена.
                val watcher = launch {
                    stack.state.first { s -> s.layers.none { it == layer } }
                    answer.complete(false)
                }
                val decided = withTimeoutOrNull(timeoutMs) { answer.await() } ?: false
                watcher.cancel()
                if (decided) ConfirmResult.Confirmed(spec.overridesMismatch) else ConfirmResult.Cancelled
            }
        } finally {
            _pending.value = null
            if (stack.state.value.layers.any { it == layer }) stack.dismissLayer()
        }
    }

    /**
     * Последовательность шагов (ремонт misc, AC-147): отмена любого шага — отмена всего; итог — подтверждение
     * с `overrideMismatch`, если подтверждён шаг с [DialogSpec.overridesMismatch].
     */
    suspend fun confirmAll(steps: List<DialogSpec>): ConfirmResult {
        var override = false
        for (step in steps) {
            when (val r = confirm(step)) {
                is ConfirmResult.Confirmed -> override = override || r.overrideMismatch
                ConfirmResult.Cancelled -> return ConfirmResult.Cancelled
            }
        }
        return ConfirmResult.Confirmed(override)
    }

    internal fun respond(confirmed: Boolean) { _pending.value?.answer?.complete(confirmed) }

    companion object {
        const val LAYER_ID = "confirm"
    }
}

/** Содержимое слоя подтверждения для `NavHost.layerContent`: рисует [ConfirmGate.pending]. */
@Composable
fun ConfirmLayer(gate: ConfirmGate) {
    val pending by gate.pending.collectAsState()
    val p = pending ?: return
    val spec = p.spec
    ConfirmDialog(
        title = spec.title.resolve(),
        params = spec.params.map { DialogParam(it.label.resolve(), it.value.resolve()) },
        cancelLabel = stringResource(R.string.action_cancel),
        confirmLabel = stringResource(R.string.action_confirm),
        kind = when (spec.kind) {
            DialogKind.NORMAL -> ConfirmKind.Normal
            DialogKind.HOLD -> ConfirmKind.Hold(
                holdLabel = stringResource(R.string.confirm_hold_label),
                holdingLabel = stringResource(R.string.confirm_holding_label),
                hint = stringResource(R.string.confirm_hold_hint),
            )
        },
        onConfirm = { gate.respond(true) },
        onCancel = { gate.respond(false) },
        eyebrow = spec.eyebrow?.resolve(),
        message = spec.message?.resolve(),
        danger = spec.danger,
        // Фокус по умолчанию — на безопасной «Отмене»: слой-хост выдаёт фокус элементу с этим ключом.
        cancelFocusKey = LAYER_INITIAL_FOCUS,
    )
}
