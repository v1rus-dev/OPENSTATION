package com.openstation.launcher.app.confirm

import androidx.annotation.StringRes
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.ui.res.stringResource

/**
 * Строка из ресурсов: id строки и аргументы формата (AC-145: текстов в коде нет). Аргумент — `String`, число
 * либо вложенный [StrRes] (например, название чипа внутри предупреждения).
 */
@Immutable
data class StrRes(@StringRes val res: Int, val args: List<Any> = emptyList()) {
    constructor(@StringRes res: Int, vararg args: Any) : this(res, args.toList())

    @Composable
    fun resolve(): String = stringResource(res, *args.map { if (it is StrRes) it.resolve() else it }.toTypedArray())
}

/** Параметр в теле диалога. */
@Immutable
data class ParamSpec(val label: StrRes, val value: StrRes)

/** Вид диалога: обычный или с удержанием OK 1,5 с (ремонт misc). */
enum class DialogKind { NORMAL, HOLD }

/**
 * Описание диалога подтверждения. [id] — идентификатор операции (`route_id` политики либо локальное действие),
 * [overridesMismatch] — подтверждение этого шага означает «записать несмотря на несовпадение ревизии» (AC-147).
 */
@Immutable
data class DialogSpec(
    val id: String,
    val title: StrRes,
    val params: List<ParamSpec>,
    val kind: DialogKind = DialogKind.NORMAL,
    val eyebrow: StrRes? = null,
    val message: StrRes? = null,
    val danger: Boolean = false,
    val overridesMismatch: Boolean = false,
)
