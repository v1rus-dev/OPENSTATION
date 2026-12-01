package com.openstation.launcher.app.confirm

import androidx.annotation.StringRes
import com.openstation.launcher.R

/** Чип платы станции и его штатная ревизия misc (AC-147). */
enum class MiscChip(@StringRes val nameRes: Int, val revision: String) {
    INTEL(R.string.chip_intel, "0008_00052"),
    REALTEK(R.string.chip_realtek, "00053"),
    UNISOC(R.string.chip_unisoc, "00053"),
}

/**
 * Единый источник диалогов подтверждения лаунчера (AC-145, платформенный AC-48): ключи — `route_id` из
 * `docs/api/legacy-route-policy.json` с `local_admin=true` (сверяет `ConfirmDialogPolicyTest`). У каждого —
 * заголовок, параметры тела и безопасное действие «Отмена» (фокус по умолчанию — в компоненте диалога).
 * Вид с удержанием — только `post_misc_flash`.
 */
object ConfirmDialogPolicy {
    /** Параметр тела: значение берётся из аргументов операции по [key] либо задано фиксированной строкой [fixed]. */
    class ParamDef(@StringRes val label: Int, val key: String? = null, @StringRes val fixed: Int? = null) {
        init { require((key == null) != (fixed == null)) { "ровно одно из key/fixed" } }
    }

    class Entry(@StringRes val title: Int, val params: List<ParamDef>, val kind: DialogKind = DialogKind.NORMAL, val danger: Boolean = false)

    const val ROUTE_MISC_FLASH = "post_misc_flash"
    const val ROUTE_APPS_UNINSTALL = "post_apps_uninstall"

    /** Тайм-аут ожидания решения пользователя: равен отмене (AC-145). */
    const val TIMEOUT_MS = 30_000L

    val entries: Map<String, Entry> = mapOf(
        "post_config" to Entry(R.string.confirm_config_title, listOf(
            ParamDef(R.string.confirm_param_key, "key"), ParamDef(R.string.confirm_param_value, "value"),
        )),
        "post_misc_dismiss" to Entry(R.string.confirm_misc_dismiss_title, listOf(
            ParamDef(R.string.confirm_param_effect, fixed = R.string.confirm_misc_dismiss_effect),
        )),
        ROUTE_MISC_FLASH to Entry(R.string.confirm_misc_flash_title, listOf(
            ParamDef(R.string.confirm_param_revision, "revision"), ParamDef(R.string.confirm_param_chip, "chip"),
            ParamDef(R.string.confirm_param_effect, fixed = R.string.confirm_misc_flash_effect),
        ), DialogKind.HOLD, danger = true),
        "post_system_dns" to Entry(R.string.confirm_dns_title, listOf(
            ParamDef(R.string.confirm_param_dns, "dns"),
        )),
        "post_system_wifi_adb" to Entry(R.string.confirm_wifi_adb_title, listOf(
            ParamDef(R.string.confirm_param_state, "state"),
        )),
        "post_ota_check" to Entry(R.string.confirm_ota_check_title, listOf(
            ParamDef(R.string.confirm_param_effect, fixed = R.string.confirm_ota_check_effect),
        )),
        "post_ota_install" to Entry(R.string.confirm_ota_install_title, listOf(
            ParamDef(R.string.confirm_param_version, "version"),
            ParamDef(R.string.confirm_param_effect, fixed = R.string.confirm_ota_install_effect),
        )),
        "post_apps_install_path" to Entry(R.string.confirm_install_title, listOf(
            ParamDef(R.string.confirm_param_file, "path"),
        )),
        ROUTE_APPS_UNINSTALL to Entry(R.string.confirm_uninstall_title, listOf(
            ParamDef(R.string.confirm_param_app, "name"),
            ParamDef(R.string.confirm_param_data, fixed = R.string.confirm_uninstall_data),
        )),
    )

    /** Диалог для операции [routeId]; [args] — значения параметров по ключам [ParamDef.key] (нет значения — «—»). */
    fun spec(routeId: String, args: Map<String, String> = emptyMap()): DialogSpec {
        val e = requireNotNull(entries[routeId]) { "операция $routeId не требует локального подтверждения" }
        return DialogSpec(
            id = routeId,
            title = StrRes(e.title),
            params = e.params.map { p ->
                ParamSpec(StrRes(p.label), if (p.fixed != null) StrRes(p.fixed) else StrRes(R.string.confirm_value, args[p.key] ?: "—"))
            },
            kind = e.kind,
            eyebrow = if (e.danger) StrRes(R.string.confirm_eyebrow_danger) else null,
            danger = e.danger,
        )
    }

    // Чисто локальные действия лаунчера (не `local_admin` демона): обычный вид.
    const val LOCAL_FORGET_REMOTE = "local_forget_remote"
    const val LOCAL_EXIT_YANDEX_MUSIC = "local_exit_yandex_music"

    val forgetRemote = DialogSpec(
        id = LOCAL_FORGET_REMOTE,
        title = StrRes(R.string.confirm_forget_remote_title),
        params = listOf(ParamSpec(StrRes(R.string.confirm_param_effect), StrRes(R.string.confirm_forget_remote_effect))),
    )

    val exitYandexMusic = DialogSpec(
        id = LOCAL_EXIT_YANDEX_MUSIC,
        title = StrRes(R.string.confirm_exit_ym_title),
        params = listOf(ParamSpec(StrRes(R.string.confirm_param_effect), StrRes(R.string.confirm_exit_ym_effect))),
    )

    /**
     * Шаги диалога ремонта misc (AC-130, AC-147): обычное удержание; если выбранная ревизия не равна ревизии
     * обнаруженного чипа — вторым шагом предупреждение, тоже с удержанием. [chip] `null` — чип не определён:
     * сверить нельзя, предупреждение показывается всегда (AC-149). Результат [ConfirmGate.confirmAll] содержит
     * `overrideMismatch = true` только после второго подтверждения.
     */
    fun miscFlashSteps(selectedRevision: String, chip: MiscChip?): List<DialogSpec> {
        val chipName = chip?.let { StrRes(it.nameRes) } ?: StrRes(R.string.chip_unknown)
        val first = spec(
            ROUTE_MISC_FLASH,
            mapOf("revision" to selectedRevision, "chip" to ""),
        ).let { s ->
            // Значение чипа — локализованное название, а не строка аргумента.
            s.copy(params = s.params.map { p -> if (p.label.res == R.string.confirm_param_chip) p.copy(value = chipName) else p })
        }
        if (chip != null && chip.revision == selectedRevision) return listOf(first)
        val warning = first.copy(
            id = ROUTE_MISC_FLASH + ".mismatch",
            message = StrRes(R.string.confirm_misc_mismatch, selectedRevision, chipName),
            overridesMismatch = true,
        )
        return listOf(first, warning)
    }
}
