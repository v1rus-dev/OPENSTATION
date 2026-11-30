// /api/v1/* error envelope (AC-17): every code of the spec's "Error codes" table has the table's status, the
// {"ok":false,"error":{"code","message",...}} shape, a non-empty Russian message, and extras INSIDE `error`.
#include <cassert>
#include <cstdio>
#include <set>
#include <string>

#include "api/error_messages.hpp"
#include "api/v1/errors.hpp"
#include "utils/json_min.hpp"

using namespace openstation;
using namespace openstation::api::v1;

namespace {
struct Row {
    ErrorCode code;
    const char* name;
    int status;
};
// Copy of the spec table (docs/specs/2026-11-30-platform-foundation-secure-api.md, "Error codes").
const Row kTable[] = {
    {ErrorCode::bad_request, "bad_request", 400},
    {ErrorCode::pairing_commit_mismatch, "pairing_commit_mismatch", 400},
    {ErrorCode::body_hash_mismatch, "body_hash_mismatch", 400},
    {ErrorCode::unauthorized, "unauthorized", 401},
    {ErrorCode::token_expired, "token_expired", 401},
    {ErrorCode::insufficient_scope, "insufficient_scope", 403},
    {ErrorCode::confirmation_invalid, "confirmation_invalid", 403},
    {ErrorCode::confirmation_rejected, "confirmation_rejected", 403},
    {ErrorCode::origin_forbidden, "origin_forbidden", 403},
    {ErrorCode::host_forbidden, "host_forbidden", 403},
    {ErrorCode::pairing_window_closed, "pairing_window_closed", 403},
    {ErrorCode::pairing_proof_invalid, "pairing_proof_invalid", 403},
    {ErrorCode::pairing_spki_mismatch, "pairing_spki_mismatch", 403},
    {ErrorCode::not_found, "not_found", 404},
    {ErrorCode::pairing_not_found, "pairing_not_found", 404},
    {ErrorCode::pairing_queue_full, "pairing_queue_full", 409},
    {ErrorCode::clients_limit, "clients_limit", 409},
    {ErrorCode::confirmation_busy, "confirmation_busy", 409},
    {ErrorCode::pairing_expired, "pairing_expired", 410},
    {ErrorCode::pairing_cancelled, "pairing_cancelled", 410},
    {ErrorCode::body_too_large, "body_too_large", 413},
    {ErrorCode::physical_confirmation_required, "physical_confirmation_required", 428},
    {ErrorCode::rate_limited, "rate_limited", 429},
    {ErrorCode::internal, "internal", 500},
};

json::Value parse(const HttpResponse& r) {
    json::Value v;
    const std::string body(r.body.begin(), r.body.end());
    assert(json::Parser::parse(body, v));
    return v;
}
}  // namespace

int main() {
    assert(sizeof(kTable) / sizeof(kTable[0]) == sizeof(kAllErrorCodes) / sizeof(kAllErrorCodes[0]));
    std::set<std::string> seen;
    for (const Row& row : kTable) {
        assert(std::string(code_name(row.code)) == row.name);
        assert(http_status(row.code) == row.status);
        ErrorCode back{};
        assert(code_from_name(row.name, back) && back == row.code);
        assert(seen.insert(row.name).second);

        const HttpResponse r = v1_error(row.code);
        assert(r.status == row.status);
        assert(r.content_type.rfind("application/json", 0) == 0);
        assert(r.retry_after_sec == 0);
        const json::Value v = parse(r);
        assert(v.get("ok") && v.get("ok")->is_bool() && !v.get("ok")->as_bool(true));
        const json::Value* e = v.get("error");
        assert(e && e->is_obj());
        assert(e->get("code")->as_str() == row.name);
        assert(!e->get("message")->as_str().empty());
        assert(e->get("message")->as_str() == error_message(row.code));
        assert(!e->get("confirmId") && !e->get("retryAfterSec") && !e->get("operation"));
        assert(v.obj_val.size() == 2);  // nothing outside ok/error
    }
    ErrorCode dummy{};
    assert(!code_from_name("unknown endpoint", dummy) && !code_from_name("", dummy));

    {  // 428: confirmId, expiresInSec, operation inside `error`
        ErrorExtras x;
        x.confirm_id = "c1";
        x.expires_in_sec = 60;
        x.operation = "adb.enable";
        const HttpResponse r = v1_error(ErrorCode::physical_confirmation_required, x);
        assert(r.status == 428 && r.retry_after_sec == 0);
        const json::Value v = parse(r);
        const json::Value* e = v.get("error");
        assert(e->get("confirmId")->as_str() == "c1" && e->get("expiresInSec")->as_int() == 60);
        assert(e->get("operation")->as_str() == "adb.enable");
        assert(!v.get("confirmId") && !v.get("expiresInSec"));
    }
    {  // 429: retryAfterSec inside `error` and as the Retry-After header value
        ErrorExtras x;
        x.retry_after_sec = 7;
        const HttpResponse r = v1_error(ErrorCode::rate_limited, x);
        assert(r.status == 429 && r.retry_after_sec == 7);
        const json::Value v = parse(r);
        assert(v.get("error")->get("retryAfterSec")->as_int() == 7 && !v.get("retryAfterSec"));
    }
    {  // refusal_response: v1 envelope on /api/v1/*, legacy form elsewhere
        const HttpResponse v1r = refusal_response("/api/v1/x", 403, "host_forbidden");
        assert(v1r.status == 403 && parse(v1r).get("error")->get("code")->as_str() == "host_forbidden");
        const HttpResponse nf = refusal_response("/api/v1/x", 404, "unknown endpoint");
        assert(nf.status == 404 && parse(nf).get("error")->get("code")->as_str() == "not_found");
        const HttpResponse legacy = refusal_response("/api/status", 403, "host_forbidden");
        assert(std::string(legacy.body.begin(), legacy.body.end()) == "{\"error\":\"host_forbidden\"}");
        assert(is_v1_path("/api/v1") && is_v1_path("/api/v1/info") && !is_v1_path("/api/v10") && !is_v1_path("/api/status"));
    }
    std::puts("v1_errors_test: OK");
    return 0;
}
