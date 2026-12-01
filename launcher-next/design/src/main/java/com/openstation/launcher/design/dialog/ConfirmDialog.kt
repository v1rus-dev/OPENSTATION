package com.openstation.launcher.design.dialog

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.text.BasicText
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.style.TextAlign
import com.openstation.launcher.design.PaperSignalTheme
import com.openstation.launcher.design.Tokens
import com.openstation.launcher.design.focus.tvFocusable
import com.openstation.launcher.design.fpx

/** Строка тела диалога: подпись параметра и его значение (оба уже локализованы). */
@Immutable
class DialogParam(val label: String, val value: String)

/** Вид диалога: [Normal] — «Подтвердить»; [Hold] — удержание OK. */
@Immutable
sealed interface ConfirmKind {
    data object Normal : ConfirmKind

    /**
     * С удержанием: [holdLabel] — «Удерживайте OK», [holdingLabel] — «Удерживайте…», [hint] — подсказка под кнопками.
     * [previewProgress] — зафиксированный прогресс для каталога/скриншотов (при null кольцо живое).
     */
    @Immutable
    class Hold(
        val holdLabel: String,
        val holdingLabel: String,
        val hint: String? = null,
        val previewProgress: Float? = null,
        val durationMs: Long = HoldProgress.DEFAULT_DURATION_MS,
    ) : ConfirmKind
}

/** Ключи фокуса кнопок диалога (по ним тесты и `walk.py` находят элементы). */
object ConfirmDialogKeys {
    const val Root = "dialog"
    const val Cancel = "dialog.cancel"
    const val Confirm = "dialog.confirm"
    const val Progress = "dialog.hold.progress"
}

/**
 * Диалог подтверждения (AC-145), один компонент двух видов по кадрам ТВ 09/10: ширина 1040 fpx, отступы 48/56/56,
 * «Отмена» — безопасное действие с фокусом по умолчанию. Back обрабатывает хост слоя (диалог → отмена).
 *
 * [danger] — рамка и метка «опасного действия» ([eyebrow]); [message] — абзац-предупреждение над параметрами.
 * [cancelFocusKey] — ключ фокуса «Отмены»: слой-хост выдаёт фокус элементу со своим ключом начального фокуса.
 */
@Composable
fun ConfirmDialog(
    title: String,
    params: List<DialogParam>,
    cancelLabel: String,
    confirmLabel: String,
    kind: ConfirmKind,
    onConfirm: () -> Unit,
    onCancel: () -> Unit,
    modifier: Modifier = Modifier,
    eyebrow: String? = null,
    message: String? = null,
    danger: Boolean = false,
    cancelFocusKey: String = ConfirmDialogKeys.Cancel,
) {
    val t = PaperSignalTheme
    val frame = if (danger) Modifier.border(3.fpx, t.colors.errorContainer, t.shapes.panel) else Modifier
    Column(
        modifier.testTag(ConfirmDialogKeys.Root).width(Tokens.DialogWidth.fpx).then(frame)
            .background(t.colors.card, t.shapes.panel)
            .padding(start = Tokens.PadDialogX.fpx, end = Tokens.PadDialogX.fpx, top = Tokens.PadDialogTop.fpx, bottom = Tokens.PadDialogBottom.fpx),
    ) {
        if (eyebrow != null) {
            BasicText(eyebrow, style = t.typography.label.copy(color = if (danger) t.colors.error else t.colors.textSecondary))
        }
        BasicText(
            title,
            style = t.typography.display.copy(color = t.colors.text),
            modifier = Modifier.padding(top = Tokens.Gap12.fpx, bottom = Tokens.Gap28.fpx),
        )
        if (message != null) {
            BasicText(message, style = t.typography.body.copy(color = t.colors.warning), modifier = Modifier.padding(bottom = Tokens.Gap24.fpx))
        }
        if (params.isNotEmpty()) {
            Column(verticalArrangement = Arrangement.spacedBy(Tokens.Gap16.fpx)) {
                params.forEach { p ->
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                        BasicText(p.label, style = t.typography.body.copy(color = t.colors.textSecondary), modifier = Modifier.padding(end = Tokens.Gap24.fpx))
                        BasicText(p.value, style = t.typography.bodyStrong.copy(color = t.colors.text))
                    }
                }
            }
        }
        Row(
            Modifier.fillMaxWidth().padding(top = Tokens.Gap48.fpx),
            horizontalArrangement = Arrangement.spacedBy(Tokens.Gap16.fpx),
        ) {
            DialogPill(cancelLabel, cancelFocusKey, onCancel)
            when (kind) {
                ConfirmKind.Normal -> DialogPill(confirmLabel, ConfirmDialogKeys.Confirm, onConfirm, accent = true)
                is ConfirmKind.Hold -> HoldToConfirm(
                    label = kind.holdLabel,
                    holdingLabel = kind.holdingLabel,
                    onConfirm = onConfirm,
                    focusKey = ConfirmDialogKeys.Confirm,
                    durationMs = kind.durationMs,
                    previewProgress = kind.previewProgress,
                )
            }
        }
        if (kind is ConfirmKind.Hold && kind.hint != null) {
            BasicText(
                kind.hint,
                style = t.typography.body.copy(color = t.colors.textSecondary, textAlign = TextAlign.Center),
                modifier = Modifier.fillMaxWidth().padding(top = Tokens.Gap28.fpx),
            )
        }
    }
}

@Composable
private fun DialogPill(text: String, focusKey: String, onClick: () -> Unit, accent: Boolean = false) {
    val t = PaperSignalTheme
    Box(
        Modifier.height(Tokens.PillHeight.fpx)
            .tvFocusable(t.shapes.pill, onClick, focusKey = focusKey)
            .background(if (accent) t.colors.accent else t.colors.button, t.shapes.pill)
            .padding(horizontal = Tokens.PillPadX.fpx),
        contentAlignment = Alignment.Center,
    ) {
        BasicText(text, style = t.typography.bodyStrong.copy(color = if (accent) t.colors.onAccent else t.colors.text))
    }
}
