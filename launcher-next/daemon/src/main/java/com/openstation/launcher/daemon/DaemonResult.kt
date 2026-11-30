package com.openstation.launcher.daemon

/** Результат вызова демона: [Ok] либо один из [DaemonError] (исключения наружу не выбрасываются). */
sealed interface DaemonResult<out T> {
    data class Ok<out T>(val value: T) : DaemonResult<T>
}

/** Ошибки вызова демона. Тела ответов в сообщения не попадают. */
sealed interface DaemonError : DaemonResult<Nothing> {
    /** Нет соединения, обрыв, любая необъяснимая сетевая ошибка. */
    data object NoConnection : DaemonError

    data object Timeout : DaemonError

    /** Любой код, не имеющий отдельного типа; в том числе 3xx (редиректы не выполняются). */
    data class Http(val code: Int) : DaemonError

    /** Ответ 2xx не является JSON-объектом. */
    data object Parse : DaemonError

    data object Unauthorized401 : DaemonError

    /** 428 `physical_confirmation_required`: подтвердить на станции (поля `error.*`, если есть). */
    data class ConfirmationRequired428(
        val confirmId: String?,
        val expiresInSec: Int?,
        val operation: String?,
    ) : DaemonError

    data object Forbidden403 : DaemonError

    /** 409 `confirmation_busy`; прочие 409 — [Http]. */
    data object ConfirmationBusy409 : DaemonError

    /** 429 `rate_limited`; пауза из `error.retryAfterSec` или заголовка `Retry-After`. */
    data class Cooldown429(val retryAfterSec: Int?) : DaemonError

    /** Ответ превысил лимит размера (чтение оборвано). */
    data object TooLarge : DaemonError
}
