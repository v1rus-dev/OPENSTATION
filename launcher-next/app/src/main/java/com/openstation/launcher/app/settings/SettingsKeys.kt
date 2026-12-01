package com.openstation.launcher.app.settings

/**
 * Имя файла и ключи единственного `SharedPreferences` процесса UI (AC-105). Файл не пересекается с именами файлов
 * `launcher/` (`openstation_ui` и др.): миграция читает их, а пишет сюда. Из процесса `:player` этот файл не открывается.
 */
object SettingsKeys {
    const val FILE_NAME = "openstation_settings"

    /** Таймер заставки, минуты: 0 — выключена; допустимые значения — [SettingsStore.SCREENSAVER_OPTIONS]. */
    const val SCREENSAVER_IDLE_MINUTES = "screensaver_idle_minutes"

    /** Переключатель «Signal · точечные цифры» (AC-107). */
    const val SIGNAL_DIGITS = "signal_digits"

    /** Версия мастера, закрытого пользователем; снимается, когда демон сообщил о сбросе настройки. */
    const val WIZARD_DISMISSED_VERSION = "wizard_dismissed_ver"

    /** Скрытые приложения (множество пакетов). */
    const val HIDDEN_APPS = "hidden_apps"

    /** Порядок приложений: JSON-массив пакетов. */
    const val APP_ORDER = "app_order"

    /** Закреплённые на главном: JSON-массив пакетов в порядке закрепления (новое в `next`, из `launcher/` не переносится). */
    const val PINNED_APPS = "pinned_apps"

    /** Время последнего запуска из лаунчера: JSON-объект «пакет → мс» (новое в `next`). */
    const val APP_LAST_USED = "app_last_used"

    /** Запомненный BLE-пульт (AC-130): MAC и имя. */
    const val REMOTE_MAC = "yndx_remote_mac"
    const val REMOTE_NAME = "yndx_remote_name"

    /** Признак выполненного переноса настроек `legacy` → `next`. */
    const val LEGACY_MIGRATION_DONE = "legacy_migration_v1_done"
}
