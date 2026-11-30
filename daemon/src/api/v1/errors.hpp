#pragma once

// Error envelope of /api/v1/* (AC-17): {"ok":false,"error":{"code","message",...extras}} with the HTTP status of the
// spec's "Error codes" table. Extras (confirmId, expiresInSec, operation, retryAfterSec) live INSIDE `error`;
// retryAfterSec also becomes the Retry-After header. Host-buildable.

#include <cstddef>
#include <string>

#include "web/http_ws_server.hpp"

namespace openstation::api::v1 {

enum class ErrorCode {
    bad_request, pairing_commit_mismatch, body_hash_mismatch,
    unauthorized, token_expired,
    insufficient_scope, confirmation_invalid, confirmation_rejected, origin_forbidden, host_forbidden,
    pairing_window_closed, pairing_proof_invalid, pairing_spki_mismatch,
    not_found, pairing_not_found,
    pairing_queue_full, clients_limit, confirmation_busy,
    pairing_expired, pairing_cancelled,
    body_too_large,
    physical_confirmation_required,
    rate_limited,
    internal,
};

inline constexpr ErrorCode kAllErrorCodes[] = {
    ErrorCode::bad_request, ErrorCode::pairing_commit_mismatch, ErrorCode::body_hash_mismatch,
    ErrorCode::unauthorized, ErrorCode::token_expired,
    ErrorCode::insufficient_scope, ErrorCode::confirmation_invalid, ErrorCode::confirmation_rejected,
    ErrorCode::origin_forbidden, ErrorCode::host_forbidden, ErrorCode::pairing_window_closed,
    ErrorCode::pairing_proof_invalid, ErrorCode::pairing_spki_mismatch,
    ErrorCode::not_found, ErrorCode::pairing_not_found,
    ErrorCode::pairing_queue_full, ErrorCode::clients_limit, ErrorCode::confirmation_busy,
    ErrorCode::pairing_expired, ErrorCode::pairing_cancelled,
    ErrorCode::body_too_large,
    ErrorCode::physical_confirmation_required,
    ErrorCode::rate_limited,
    ErrorCode::internal,
};

const char* code_name(ErrorCode c);   // "bad_request", ...
int http_status(ErrorCode c);
bool code_from_name(const std::string& name, ErrorCode& out);

struct ErrorExtras {
    std::string confirm_id;    // 428: error.confirmId (+ expiresInSec)
    int expires_in_sec = 0;
    std::string operation;     // 428: error.operation
    int retry_after_sec = 0;   // 429: error.retryAfterSec + Retry-After header
};

HttpResponse v1_error(ErrorCode c, const ErrorExtras& extras = {});

// "/api/v1" or "/api/v1/...": the paths that answer with the v1 envelope.
inline bool is_v1_path(const std::string& path) {
    return path == "/api/v1" || path.compare(0, 8, "/api/v1/") == 0;
}

// Refusal for a request that never reached a handler: the v1 envelope on /api/v1/*, else the legacy
// {"error":"<code>"} (status as given). A code outside the table maps to 404 not_found when it is the legacy
// "unknown endpoint", otherwise to `internal`.
HttpResponse refusal_response(const std::string& path, int status, const std::string& code,
                              const ErrorExtras& extras = {});

}  // namespace openstation::api::v1
