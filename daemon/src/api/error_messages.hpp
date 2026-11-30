#pragma once

// Russian `message` texts of the v1 error envelope (AC-17), one per code of the spec's "Error codes" table.

#include "api/v1/errors.hpp"

namespace openstation::api::v1 {

inline const char* error_message(ErrorCode c) {
    switch (c) {
        case ErrorCode::bad_request: return "Некорректный запрос";
        case ErrorCode::pairing_commit_mismatch: return "Обязательство сопряжения не совпало";
        case ErrorCode::body_hash_mismatch: return "Хеш тела запроса не совпал";
        case ErrorCode::unauthorized: return "Требуется аутентификация";
        case ErrorCode::token_expired: return "Срок действия токена истёк";
        case ErrorCode::insufficient_scope: return "Недостаточно прав для этой операции";
        case ErrorCode::confirmation_invalid: return "Неверный или устаревший идентификатор подтверждения";
        case ErrorCode::confirmation_rejected: return "Подтверждение на станции отклонено";
        case ErrorCode::origin_forbidden: return "Источник запроса не разрешён";
        case ErrorCode::host_forbidden: return "Адрес узла запроса не разрешён";
        case ErrorCode::pairing_window_closed: return "Окно сопряжения закрыто";
        case ErrorCode::pairing_proof_invalid: return "Подтверждение сопряжения неверно";
        case ErrorCode::pairing_spki_mismatch: return "Отпечаток сертификата не совпал с ожидаемым";
        case ErrorCode::not_found: return "Не найдено";
        case ErrorCode::pairing_not_found: return "Сессия сопряжения не найдена";
        case ErrorCode::pairing_queue_full: return "Очередь сопряжения заполнена";
        case ErrorCode::clients_limit: return "Достигнут лимит сопряжённых клиентов";
        case ErrorCode::confirmation_busy: return "Другое подтверждение на станции ещё не завершено";
        case ErrorCode::pairing_expired: return "Сессия сопряжения истекла";
        case ErrorCode::pairing_cancelled: return "Сессия сопряжения отменена";
        case ErrorCode::body_too_large: return "Тело запроса слишком большое";
        case ErrorCode::physical_confirmation_required: return "Требуется подтверждение на станции";
        case ErrorCode::rate_limited: return "Слишком много запросов, повторите позже";
        case ErrorCode::internal: return "Внутренняя ошибка станции";
    }
    return "Внутренняя ошибка станции";
}

}  // namespace openstation::api::v1
