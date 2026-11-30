// AC-10 / AC-13 chain logic with fake ports: step order, what the audit sink sees, every rejection, and
// NoTokenAuthenticator's anonymous_local matrix.
#include <cassert>
#include <cstdio>
#include <string>
#include <vector>

#include "api/middleware/auth.hpp"
#include "api/middleware/audit.hpp"
#include "api/middleware/rate_limit_ip.hpp"
#include "api/middleware/step_up.hpp"
#include "api/router.hpp"

using namespace openstation;
using namespace openstation::api;

namespace {
const LegacyRouteRow kRows[] = {
#include "legacy_route_table.inc"
};
constexpr size_t kRowCount = sizeof(kRows) / sizeof(kRows[0]);

int g_seq = 0;  // global call counter: port calls are totally ordered

struct FakeAuth : IAuthenticator {
    AuthContext ctx;
    int called_at = 0;
    int calls = 0;
    AuthContext authenticate(const HttpRequest&, const RequestMeta&) override {
        called_at = ++g_seq;
        ++calls;
        return ctx;
    }
};
struct FakeLimiter : IRateLimiter {
    int retry = 0;
    int called_at = 0;
    int calls = 0;
    std::string last_key;
    int acquire(const std::string& key) override {
        called_at = ++g_seq;
        ++calls;
        last_key = key;
        return retry;
    }
};
struct FakeStepUp : IStepUpGate {
    StepUpResult res{StepUpResult::Kind::allow, "", 0};
    int called_at = 0;
    int calls = 0;
    StepUpResult check(const AuthContext&, const HttpRequest&, const RequestMeta&) override {
        called_at = ++g_seq;
        ++calls;
        return res;
    }
};
struct RecordingAudit : IAuditSink {
    std::vector<AuditEvent> events;
    void record(const AuditEvent& ev) override { events.push_back(ev); }
};

struct Rig {
    FakeAuth auth;
    FakeLimiter ip, tok;
    FakeStepUp step;
    RecordingAudit audit;
    std::vector<std::string> trace;
    int handler_calls = 0;
    Router router{kRows, kRowCount};
    Chain chain{ChainPorts{&auth, &step, &ip, &tok, &audit}, [this](const char* s) { trace.push_back(s); }};

    const RouteSpec* route(const char* id) {
        for (const auto& row : kRows) {
            if (std::string(row.route_id) == id) {
                return router.add(spec_from_row(row, [this](const HttpRequest&, const AuthContext&) {
                    ++handler_calls;
                    return HttpResponse::json("{\"ok\":true}");
                }));
            }
        }
        assert(false);
        return nullptr;
    }
    void clear() {
        trace.clear();
        audit.events.clear();
        handler_calls = 0;
        ip.calls = tok.calls = step.calls = auth.calls = 0;
        ip.retry = tok.retry = 0;
        step.res = {StepUpResult::Kind::allow, "", 0};
    }
};

AuthContext token(ScopeSet s, const char* id = "c1") {
    AuthContext c;
    c.kind = AuthContext::Kind::token;
    c.scopes = s;
    c.client_id = id;
    return c;
}

HttpRequest http(const char* method, const char* path, const char* body = "") {
    HttpRequest r;
    r.method = method;
    r.path = path;
    r.host = "127.0.0.1:8080";
    r.body = body;
    return r;
}
RequestMeta meta() {
    RequestMeta m;
    m.listen_port = 8080;
    m.peer_ip = "127.0.0.1";
    return m;
}

bool same(const std::vector<std::string>& a, const std::vector<std::string>& b) { return a == b; }
}  // namespace

int main() {
    // 1. Full order on the accepted path; audit sees the final status; ip limiter before auth.
    {
        Rig r;
        const RouteSpec* cfg = r.route("post_config");
        r.auth.ctx = token(scope::kAdmin);  // admin-only token: passes the coarse floor, then admin key -> admin
        Decision d;
        HttpResponse resp = r.chain.dispatch(http("POST", "/api/config", R"({"ota":{"repo":"x"}})"), meta(), cfg, &d);
        assert(d.ok() && resp.status == 200 && r.handler_calls == 1);
        assert(same(r.trace, {"audit", "rate_limit_ip", "host_check", "auth", "scope_coarse", "scope_fine",
                              "needs_step_up", "rate_limit_token", "step_up", "handler"}));
        assert(r.ip.called_at < r.auth.called_at && r.auth.called_at < r.tok.called_at && r.tok.called_at < r.step.called_at);
        assert(r.audit.events.size() == 1 && r.audit.events[0].status == 200 && r.audit.events[0].route_id == "post_config");
        assert(r.ip.last_key == "127.0.0.1" && r.tok.last_key == "c1");
    }
    // 2. No step-up needed -> the gate is not consulted (a read route; a plain config key).
    {
        Rig r;
        const RouteSpec* st = r.route("get_status");
        const RouteSpec* cfg = r.route("post_config");
        r.auth.ctx = token(scope::kRead | scope::kConfig);
        assert(r.chain.dispatch(http("GET", "/api/status"), meta(), st).status == 200);
        assert(r.chain.dispatch(http("POST", "/api/config", R"({"audio":{"volume":3}})"), meta(), cfg).status == 200);
        assert(r.step.calls == 0 && r.handler_calls == 2);
    }
    // 3. Rejections: each is audited, nothing after it runs.
    {
        Rig r;
        const RouteSpec* st = r.route("get_status");
        Decision d;
        // 429 from the IP limiter, before host_check and auth.
        r.ip.retry = 7;
        auto resp = r.chain.dispatch(http("GET", "/api/status"), meta(), st, &d);
        assert(resp.status == 429 && d.code == "rate_limited" && d.retry_after_sec == 7 && r.auth.calls == 0);
        assert(same(r.trace, {"audit", "rate_limit_ip"}));
        assert(r.audit.events.size() == 1 && r.audit.events[0].status == 429);
        r.clear();
        // 403 host_forbidden: the IP limiter ran, auth did not.
        HttpRequest bad = http("GET", "/api/status");
        bad.host = "evil.example:8080";
        resp = r.chain.dispatch(bad, meta(), st, &d);
        assert(resp.status == 403 && d.code == "host_forbidden" && r.ip.calls == 1 && r.auth.calls == 0);
        assert(r.audit.events.size() == 1 && r.audit.events[0].code == "host_forbidden");
        r.clear();
        // 403 origin_forbidden / 400 bad_request.
        bad = http("GET", "/api/status");
        bad.origin = "http://evil.example";
        assert(r.chain.dispatch(bad, meta(), st, &d).status == 403 && d.code == "origin_forbidden");
        bad = http("GET", "/api/status");
        bad.host.clear();
        assert(r.chain.dispatch(bad, meta(), st, &d).status == 400 && d.code == "bad_request");
        r.clear();
        // The TLS listener does not run the loopback host check.
        RequestMeta tls = meta();
        tls.listener = Listener::tls;
        r.auth.ctx = token(scope::kRead);
        HttpRequest foreign = http("GET", "/api/status");
        foreign.host = "station.local";
        assert(r.chain.dispatch(foreign, tls, st, &d).status == 200);
        r.clear();
        // 401: anonymous on a protected route; invalid credentials.
        r.auth.ctx = AuthContext{};
        resp = r.chain.dispatch(http("GET", "/api/status"), meta(), st, &d);
        assert(resp.status == 401 && d.code == "unauthorized" && r.handler_calls == 0);
        assert(r.audit.events.size() == 1 && r.audit.events[0].status == 401);
        r.clear();
        r.auth.ctx.kind = AuthContext::Kind::invalid;
        assert(r.chain.dispatch(http("GET", "/api/status"), meta(), st, &d).status == 401);
        r.clear();
        // 403 insufficient_scope in the coarse step: the body step never runs.
        r.auth.ctx = token(scope::kRead);
        const RouteSpec* dns = r.route("post_system_dns");
        resp = r.chain.dispatch(http("POST", "/api/system/dns", "{}"), meta(), dns, &d);
        assert(resp.status == 403 && d.code == "insufficient_scope" && r.trace.back() == "scope_coarse");
        assert(r.audit.events.size() == 1 && r.audit.events[0].code == "insufficient_scope");
        r.clear();
        // 403 insufficient_scope in the FINE step: config scope passes coarse, an admin key fails fine.
        const RouteSpec* cfg = r.route("post_config");
        r.auth.ctx = token(scope::kConfig);
        resp = r.chain.dispatch(http("POST", "/api/config", R"({"network":{"wifiAdbEnabled":true}})"), meta(), cfg, &d);
        assert(resp.status == 403 && d.code == "insufficient_scope" && r.trace.back() == "scope_fine");
        assert(r.step.calls == 0 && r.handler_calls == 0);
        r.clear();
        // 428 challenge with the confirmation id; 403 deny.
        r.auth.ctx = token(scope::kAdmin);
        r.step.res = {StepUpResult::Kind::challenge, "abc123", 30};
        resp = r.chain.dispatch(http("POST", "/api/system/dns", "{}"), meta(), dns, &d);
        assert(resp.status == 428 && d.code == "physical_confirmation_required" && d.confirm_id == "abc123" &&
               d.expires_in_sec == 30 && r.handler_calls == 0);
        assert(r.audit.events.size() == 1 && r.audit.events[0].status == 428);
        assert(resp.body.size() && std::string(resp.body.begin(), resp.body.end()).find("abc123") != std::string::npos);
        r.clear();
        r.auth.ctx = token(scope::kAdmin);
        r.step.res = {StepUpResult::Kind::deny, "", 0};
        resp = r.chain.dispatch(http("POST", "/api/system/dns", "{}"), meta(), dns, &d);
        assert(resp.status == 403 && d.code == "confirmation_rejected" && r.handler_calls == 0);
        r.clear();
        // 429 from the per-token limiter, before step-up.
        r.auth.ctx = token(scope::kAdmin);
        r.tok.retry = 3;
        resp = r.chain.dispatch(http("POST", "/api/system/dns", "{}"), meta(), dns, &d);
        assert(resp.status == 429 && d.retry_after_sec == 3 && r.step.calls == 0);
        r.clear();
        // Unknown route: 404 for an authenticated caller (after auth), 401 for an anonymous one.
        r.auth.ctx = token(scope::kRead);
        resp = r.chain.dispatch(http("GET", "/api/nope"), meta(), nullptr, &d);
        assert(resp.status == 404 && d.code == "unknown endpoint" && r.auth.calls == 1);
        assert(std::string(resp.body.begin(), resp.body.end()) == "{\"error\":\"unknown endpoint\"}");
        r.auth.ctx = AuthContext{};
        assert(r.chain.dispatch(http("GET", "/api/nope"), meta(), nullptr, &d).status == 401);
    }
    // 4. assistant/trigger: control OR spotter (R1-review), read-only is refused.
    {
        Rig r;
        const RouteSpec* trig = r.route("post_assistant_trigger");
        Decision d;
        r.auth.ctx = token(scope::kControl);
        assert(r.chain.dispatch(http("POST", "/api/assistant/trigger"), meta(), trig, &d).status == 200);
        r.auth.ctx = token(scope::kSpotter);
        assert(r.chain.dispatch(http("POST", "/api/assistant/trigger"), meta(), trig, &d).status == 200);
        r.auth.ctx = token(scope::kRead | scope::kConfig);
        assert(r.chain.dispatch(http("POST", "/api/assistant/trigger"), meta(), trig, &d).status == 403);
    }
    // 5. An explicitly public route (kNone) passes anonymously; a null handler is 501.
    {
        Rig r;
        RouteSpec pub;
        pub.route_id = "get_status";
        pub.method = "GET";
        pub.path = "/api/status";
        pub.required_scope = [](const HttpRequest&, const RequestMeta&) { return scope::kNone; };
        const RouteSpec* p = r.router.add(pub);
        r.auth.ctx = AuthContext{};
        Decision d;
        assert(r.chain.dispatch(http("GET", "/api/status"), meta(), p, &d).status == 501 && d.ok());
    }
    // 6. Production seams: pass-through limiter, null audit, unavailable step-up.
    {
        PassThroughLimiter l;
        assert(l.acquire("x") == 0);
        NullAuditSink a;
        a.record(AuditEvent{});
        UnavailableStepUp s;
        assert(s.check(AuthContext{}, HttpRequest{}, RequestMeta{}).kind == StepUpResult::Kind::deny);
    }
    // 7. NoTokenAuthenticator: anonymous_local only if compiled && legacy && loopback && legacyLoopbackAuth == "off".
    for (int compiled = 0; compiled <= 1; ++compiled) {
        for (const char* path : {"/api/status", "/api/v1/info", "/api/v1"}) {
            for (Listener l : {Listener::loopback, Listener::tls}) {
                for (const char* mode : {"off", "on", ""}) {
                    NoTokenAuthenticator a([mode] { return std::string(mode); }, compiled != 0);
                    HttpRequest req = http("GET", path);
                    RequestMeta m = meta();
                    m.listener = l;
                    const auto ctx = a.authenticate(req, m);
                    const bool legacy = std::string(path) == "/api/status";
                    const bool want_local = compiled && legacy && l == Listener::loopback && std::string(mode) == "off";
                    assert((ctx.kind == AuthContext::Kind::anonymous_local) == want_local);
                    assert(ctx.kind == (want_local ? AuthContext::Kind::anonymous_local : AuthContext::Kind::anonymous));
                    assert(ctx.scopes == (want_local ? scope::kAll : scope::kNone));
                    // Any Authorization header -> invalid (401), in every combination.
                    m.authorization = "Bearer x";
                    assert(a.authenticate(req, m).kind == AuthContext::Kind::invalid);
                }
            }
        }
    }
    {
        NoTokenAuthenticator no_getter(nullptr, true);
        assert(no_getter.authenticate(http("GET", "/api/status"), meta()).kind == AuthContext::Kind::anonymous);
    }
    // 8. anonymous_local passes scope checks but never step-up (UnavailableStepUp denies).
    {
        FakeLimiter ip;
        PassThroughLimiter tok;
        UnavailableStepUp su;
        RecordingAudit audit;
        NoTokenAuthenticator na([] { return std::string("off"); }, true);
        Chain chain(ChainPorts{&na, &su, &ip, &tok, &audit});
        Router router(kRows, kRowCount);
        const LegacyRouteRow* row = nullptr;
        for (const auto& rr : kRows) if (std::string(rr.route_id) == "post_system_dns") row = &rr;
        const RouteSpec* dns = router.add(spec_from_row(*row, [](const HttpRequest&, const AuthContext&) {
            return HttpResponse::json("{}");
        }));
        Decision d;
        auto resp = chain.dispatch(http("POST", "/api/system/dns", "{}"), meta(), dns, &d);
        assert(resp.status == 403 && d.code == "confirmation_rejected");
    }
    return 0;
}
