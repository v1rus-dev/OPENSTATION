#pragma once

// Route table, matching and the three-step middleware chain (AC-10, AC-12, AC-13).
// Host-buildable: no hw/* and no main.cpp symbols.

#include <cstddef>
#include <functional>
#include <map>
#include <memory>
#include <set>
#include <string>
#include <vector>

#include "api/route_context.hpp"
#include "core/ports.hpp"
#include "web/http_ws_server.hpp"

namespace openstation::api {

// One row of the generated legacy_route_table.inc (tools/api_baseline/gen_route_table.py):
// {method, path, kind, route_id, scope, step_up, body_limit, body_file}.
struct LegacyRouteRow {
    const char* method;
    const char* path;
    const char* kind;  // "exact" | "prefix"
    const char* route_id;
    const char* scope;    // "read|control|config|admin|internal|spotter" (any-of with ',') or "predicate:<name>"
    const char* step_up;  // "no" | "yes" | "predicate:<name>"
    unsigned long long body_limit;
    bool body_file;
};

enum class RouteKind { exact, prefix };

using Handler = std::function<HttpResponse(const HttpRequest&, const AuthContext&)>;
using ScopeFn = std::function<ScopeSet(const HttpRequest&, const RequestMeta&)>;
using StepUpFn = std::function<bool(const HttpRequest&, const RequestMeta&)>;

struct RouteSpec {
    std::string route_id;
    std::string method;  // "ANY" matches every method
    std::string path;
    RouteKind kind = RouteKind::exact;
    // Mandatory (default-deny): called with meta.body_ready == false in the coarse step (headers only) and
    // true in the fine step (after the body). Return kNone only for an explicitly public route.
    ScopeFn required_scope;
    StepUpFn needs_step_up;  // null = never
    size_t body_limit = 2097152;
    bool body_file = false;
    Handler handler;  // null in a pure-table registration -> 501 when dispatched
};

// Registration errors (missing required_scope, route_id not in the policy table, unknown predicate, compat mount
// before tokens) are programming errors: log and abort at startup (AC-12), never a runtime fallback.
[[noreturn]] void fatal(const std::string& msg);

// RouteSpec built from a policy-table row (scope/step-up strings resolved, predicates looked up; fatal on an
// unknown scope or predicate name). The handler is attached by the caller.
RouteSpec spec_from_row(const LegacyRouteRow& row, Handler handler = nullptr);

enum class AuthMode { none, tokens };  // M1: none; M2a switches to tokens at runtime

struct Mount {
    std::string prefix;  // e.g. "/api" on loopback, "/api/v1/compat" on TLS (M2a)
    Listener listener = Listener::loopback;
    const RouteSpec* spec = nullptr;
    bool compat = false;
};

class Router {
public:
    // `policy` is the generated table; every registered route_id must be in it.
    Router(const LegacyRouteRow* policy, size_t n);

    // Takes ownership; returns a pointer that stays valid for the Router's lifetime. fatal() on violations.
    const RouteSpec* add(RouteSpec spec);

    // Exact path first, then the longest prefix; a method mismatch is "no route" (legacy 404, not 405).
    const RouteSpec* match(const std::string& method, const std::string& path) const;

    void set_auth_mode(AuthMode m) { auth_mode_ = m; }
    AuthMode auth_mode() const { return auth_mode_; }
    // The same RouteSpec (pointer) under several prefixes. A compat mount is refused (false) until tokens exist.
    bool mount(const RouteSpec* spec, const std::string& prefix, Listener listener, bool compat);
    const std::vector<Mount>& mounts() const { return mounts_; }

private:
    std::set<std::string> policy_ids_;
    std::vector<std::unique_ptr<RouteSpec>> specs_;
    std::vector<Mount> mounts_;
    AuthMode auth_mode_ = AuthMode::none;
};

struct ChainPorts {
    IAuthenticator* auth = nullptr;
    IStepUpGate* step_up = nullptr;
    IRateLimiter* rate_limit_ip = nullptr;
    IRateLimiter* rate_limit_token = nullptr;
    IAuditSink* audit = nullptr;
};

// audit -> rate_limit_ip -> host_check (loopback) -> auth -> scope(coarse) | body |
// scope(fine) -> needs_step_up -> rate_limit_token -> step_up -> handler.
class Chain {
public:
    // trace (test seam, null in production) receives each step name as it runs.
    using Trace = std::function<void(const char* step)>;
    Chain(ChainPorts ports, Trace trace = nullptr) : p_(ports), trace_(std::move(trace)) {}

    // Step 1: after the headers (meta.body_ready == false). route may be null (no match). On a rejection the
    // caller answers and closes the connection (the body is not read). On success `ctx` is the auth context.
    Decision on_headers(const HttpRequest& req, const RequestMeta& meta, const RouteSpec* route, AuthContext& ctx);

    // Step 3: after the body (meta.body_ready == true; for body_file routes the body is never read and the fine
    // predicates see the headers-only request).
    Decision on_body(const HttpRequest& req, const RequestMeta& meta, const RouteSpec& route, const AuthContext& ctx);

    // Convenience for tests: all three steps with the body supplied up front, then the handler.
    // Returns the handler response on success, otherwise the legacy error response of the rejection.
    HttpResponse dispatch(HttpRequest req, RequestMeta meta, const RouteSpec* route, Decision* decision_out = nullptr);

    // Records the final status of an accepted request (the handler ran).
    void complete(const HttpRequest& req, const RouteSpec& route, const AuthContext& ctx, int status);

private:
    Decision reject(const HttpRequest& req, const RouteSpec* route, const AuthContext& ctx, Decision d);
    void step(const char* name) const { if (trace_) trace_(name); }

    ChainPorts p_;
    Trace trace_;
};

}  // namespace openstation::api
