package com.openstation.launcher.catalog

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import com.openstation.launcher.R
import com.openstation.launcher.app.confirm.ConfirmDialogPolicy
import com.openstation.launcher.app.confirm.DialogKind
import com.openstation.launcher.app.confirm.DialogSpec
import com.openstation.launcher.app.confirm.MiscChip
import com.openstation.launcher.design.PaperSignalTheme
import com.openstation.launcher.design.dialog.ConfirmDialog
import com.openstation.launcher.design.dialog.ConfirmDialogKeys
import com.openstation.launcher.design.dialog.ConfirmKind
import com.openstation.launcher.design.dialog.DialogParam
import com.openstation.launcher.design.focus.FocusMemory
import com.openstation.launcher.design.focus.LocalFocusMemory

/** Диалоги подтверждения (AC-145): обычный и с удержанием (готов / идёт удержание, прогресс зафиксирован). */
@Composable
fun CatalogDialog(spec: DialogSpec, focusKey: String, holdProgress: Float? = null) {
    val t = PaperSignalTheme
    val memory = remember { FocusMemory() }
    LaunchedEffect(Unit) { memory.requestFocus(focusKey) }
    Box(Modifier.fillMaxSize().background(t.colors.background), contentAlignment = Alignment.Center) {
        CompositionLocalProvider(LocalFocusMemory provides memory) {
            ConfirmDialog(
                title = spec.title.resolve(),
                params = spec.params.map { DialogParam(it.label.resolve(), it.value.resolve()) },
                cancelLabel = stringResource(R.string.action_cancel),
                confirmLabel = stringResource(R.string.action_confirm),
                kind = if (spec.kind == DialogKind.HOLD) {
                    ConfirmKind.Hold(
                        stringResource(R.string.confirm_hold_label), stringResource(R.string.confirm_holding_label),
                        stringResource(R.string.confirm_hold_hint), previewProgress = holdProgress,
                    )
                } else ConfirmKind.Normal,
                onConfirm = {}, onCancel = {},
                eyebrow = spec.eyebrow?.resolve(), danger = spec.danger,
            )
        }
    }
}

internal fun catalogUninstall() = ConfirmDialogPolicy.spec(ConfirmDialogPolicy.ROUTE_APPS_UNINSTALL, mapOf("name" to "Фото"))
internal fun catalogMiscFlash() = ConfirmDialogPolicy.miscFlashSteps("00053", MiscChip.REALTEK).first()
internal const val DIALOG_CANCEL = ConfirmDialogKeys.Cancel
internal const val DIALOG_CONFIRM = ConfirmDialogKeys.Confirm
