#include "api/v1/errors.hpp"

#include "api/error_messages.hpp"
#include "utils/json_min.hpp"

namespace openstation::api::v1 {

const char* code_name(ErrorCode c) {
    switch (c) {
        case ErrorCode::bad_request: return "bad_request";
        case ErrorCode::pairing_commit_mismatch: return "pairing_commit_mismatch";
        case ErrorCode::body_hash_mismatch: return "body_hash_mismatch";
        case ErrorCode::unauthorized: return "unauthorized";
        case ErrorCode::token_expired: return "token_expired";
        case ErrorCode::insufficient_scope: return "insufficient_scope";
        case ErrorCode::confirmation_invalid: return "confirmation_invalid";
        case ErrorCode::confirmation_rejected: return "confirmation_rejected";
        case ErrorCode::origin_forbidden: return "origin_forbidden";
        case ErrorCode::host_forbidden: return "host_forbidden";
        case ErrorCode::pairing_window_closed: return "pairing_window_closed";
        case ErrorCode::pairing_proof_invalid: return "pairing_proof_invalid";
        case ErrorCode::pairing_spki_mismatch: return "pairing_spki_mismatch";
        case ErrorCode::not_found: return "not_found";
        case ErrorCode::pairing_not_found: return "pairing_not_found";
        case ErrorCode::pairing_queue_full: return "pairing_queue_full";
        case ErrorCode::clients_limit: return "clients_limit";
        case ErrorCode::confirmation_busy: return "confirmation_busy";
        case ErrorCode::pairing_expired: return "pairing_expired";
        case ErrorCode::pairing_cancelled: return "pairing_cancelled";
        case ErrorCode::body_too_large: return "body_too_large";
        case ErrorCode::physical_confirmation_required: return "physical_confirmation_required";
        case ErrorCode::rate_limited: return "rate_limited";
        case ErrorCode::internal: return "internal";
    }
    return "internal";
}

int http_status(ErrorCode c) {
    switch (c) {
        case ErrorCode::bad_request:
        case ErrorCode::pairing_commit_mismatch:
        case ErrorCode::body_hash_mismatch: return 400;
        case ErrorCode::unauthorized:
        case ErrorCode::token_expired: return 401;
        case ErrorCode::insufficient_scope:
        case ErrorCode::confirmation_invalid:
        case ErrorCode::confirmation_rejected:
        case ErrorCode::origin_forbidden:
        case ErrorCode::host_forbidden:
        case ErrorCode::pairing_window_closed:
        case ErrorCode::pairing_proof_invalid:
        case ErrorCode::pairing_spki_mismatch: return 403;
        case ErrorCode::not_found:
        case ErrorCode::pairing_not_found: return 404;
        case ErrorCode::pairing_queue_full:
        case ErrorCode::clients_limit:
        case ErrorCode::confirmation_busy: return 409;
        case ErrorCode::pairing_expired:
        case ErrorCode::pairing_cancelled: return 410;
        case ErrorCode::body_too_large: return 413;
        case ErrorCode::physical_confirmation_required: return 428;
        case ErrorCode::rate_limited: return 429;
        case ErrorCode::internal: return 500;
    }
    return 500;
}

bool code_from_name(const std::string& name, ErrorCode& out) {
    for (ErrorCode c : kAllErrorCodes) {
        if (name == code_name(c)) {
            out = c;
            return true;
        }
    }
    return false;
}

HttpResponse v1_error(ErrorCode c, const ErrorExtras& x) {
    std::string s = std::string("{\"ok\":false,\"error\":{\"code\":") + json::Value::escape(code_name(c)) +
                    ",\"message\":" + json::Value::escape(error_message(c));
    if (!x.confirm_id.empty()) {
        s += ",\"confirmId\":" + json::Value::escape(x.confirm_id) + ",\"expiresInSec\":" + std::to_string(x.expires_in_sec);
    }
    if (!x.operation.empty()) s += ",\"operation\":" + json::Value::escape(x.operation);
    if (x.retry_after_sec > 0) s += ",\"retryAfterSec\":" + std::to_string(x.retry_after_sec);
    s += "}}";
    HttpResponse r = HttpResponse::json(s, http_status(c));
    r.retry_after_sec = x.retry_after_sec;
    return r;
}

HttpResponse refusal_response(const std::string& path, int status, const std::string& code, const ErrorExtras& extras) {
    if (!is_v1_path(path)) return HttpResponse::json("{\"error\":\"" + code + "\"}", status);
    ErrorCode c = ErrorCode::internal;
    if (code == "unknown endpoint") c = ErrorCode::not_found;  // legacy chain wording for "no route"
    else code_from_name(code, c);
    return v1_error(c, extras);
}

}  // namespace openstation::api::v1
