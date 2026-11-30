#include "api/router.hpp"

#include <cstdio>
#include <cstdlib>

#include "api/middleware/auth.hpp"
#include "api/middleware/host_check.hpp"
#include "api/middleware/scope.hpp"
#include "api/scope_predicates.hpp"

namespace openstation::api {

std::string Decision::legacy_json() const {
    std::string s = "{\"error\":\"" + code + "\"";
    if (!confirm_id.empty()) {
        s += ",\"confirmId\":\"" + confirm_id + "\",\"expiresInSec\":" + std::to_string(expires_in_sec);
    }
    if (retry_after_sec > 0) s += ",\"retryAfterSec\":" + std::to_string(retry_after_sec);
    return s + "}";
}

void fatal(const std::string& msg) {
    std::fprintf(stderr, "FATAL router: %s\n", msg.c_str());
    std::abort();
}

namespace {
const std::string kPredicatePrefix = "predicate:";

bool has_prefix(const std::string& s, const std::string& p) { return s.compare(0, p.size(), p) == 0; }
}  // namespace

RouteSpec spec_from_row(const LegacyRouteRow& row, Handler handler) {
    RouteSpec s;
    s.route_id = row.route_id;
    s.method = row.method;
    s.path = row.path;
    s.kind = std::string(row.kind) == "prefix" ? RouteKind::prefix : RouteKind::exact;
    s.body_limit = static_cast<size_t>(row.body_limit);
    s.body_file = row.body_file;
    s.handler = std::move(handler);

    const std::string scope_text = row.scope;
    if (has_prefix(scope_text, kPredicatePrefix)) {
        const auto fn = find_scope_predicate(scope_text.substr(kPredicatePrefix.size()));
        if (!fn) fatal("route " + s.route_id + ": unknown scope predicate " + scope_text);
        s.required_scope = [fn](const HttpRequest& r, const RequestMeta& m) { return fn(r.body, m.body_ready); };
    } else {
        ScopeSet set = scope::kNone;
        if (!parse_scope_set(scope_text, set) || set == scope::kNone) fatal("route " + s.route_id + ": bad scope " + scope_text);
        s.required_scope = [set](const HttpRequest&, const RequestMeta&) { return set; };
    }

    const std::string step_text = row.step_up;
    if (step_text == "yes") {
        s.needs_step_up = [](const HttpRequest&, const RequestMeta&) { return true; };
    } else if (has_prefix(step_text, kPredicatePrefix)) {
        const auto fn = find_step_up_predicate(step_text.substr(kPredicatePrefix.size()));
        if (!fn) fatal("route " + s.route_id + ": unknown step_up predicate " + step_text);
        s.needs_step_up = [fn](const HttpRequest& r, const RequestMeta& m) { return fn(r.body, m.body_ready); };
    } else if (step_text != "no") {
        fatal("route " + s.route_id + ": bad step_up " + step_text);
    }
    return s;
}

Router::Router(const LegacyRouteRow* policy, size_t n) {
    for (size_t i = 0; i < n; ++i) policy_ids_.insert(policy[i].route_id);
}

const RouteSpec* Router::add(RouteSpec spec) {
    if (!spec.required_scope) fatal("route " + spec.route_id + " registered without required_scope (default-deny)");
    if (!policy_ids_.count(spec.route_id)) fatal("route_id " + spec.route_id + " is not in the policy table");
    if (by_id_.count(spec.route_id)) fatal("route_id " + spec.route_id + " registered twice");
    specs_.push_back(std::make_unique<RouteSpec>(std::move(spec)));
    by_id_[specs_.back()->route_id] = specs_.back().get();
    return specs_.back().get();
}

const RouteSpec* Router::add_v1(RouteSpec spec) {
    if (!spec.required_scope) fatal("route " + spec.route_id + " registered without required_scope (default-deny)");
    if (is_legacy_path(spec.path)) fatal("v1 route " + spec.route_id + " has a path outside /api/v1/: " + spec.path);
    if (policy_ids_.count(spec.route_id) || by_id_.count(spec.route_id)) fatal("route_id " + spec.route_id + " registered twice");
    specs_.push_back(std::make_unique<RouteSpec>(std::move(spec)));
    by_id_[specs_.back()->route_id] = specs_.back().get();
    return specs_.back().get();
}

void Router::add_table(const LegacyRouteRow* rows, size_t n) {
    for (size_t i = 0; i < n; ++i) {
        add(spec_from_row(rows[i]));
        scope_text_[rows[i].route_id] = rows[i].scope;
    }
}

void Router::bind_handler(const std::string& route_id, Handler handler) {
    const auto it = by_id_.find(route_id);
    if (it == by_id_.end()) fatal("handler bound to route_id " + route_id + " which has no row in the route table");
    if (it->second->handler) fatal("handler for route_id " + route_id + " bound twice");
    it->second->handler = std::move(handler);
}

void Router::route_guard(const std::string& route_id, RouteGuard guard) {
    const auto it = by_id_.find(route_id);
    if (it == by_id_.end()) fatal("guard bound to route_id " + route_id + " which has no row in the route table");
    it->second->guard = std::move(guard);
}

void Router::verify_complete() const {
    for (const auto& up : specs_) {
        if (!up->handler) fatal("route " + up->route_id + " has a row in the route table but no handler (default-deny)");
    }
}

std::vector<std::string> Router::list_routes() const {
    std::vector<std::string> out;
    for (const auto& up : specs_) {
        const auto sc = scope_text_.find(up->route_id);
        out.push_back(up->method + " " + up->path + " " + up->route_id + " " + (sc == scope_text_.end() ? "-" : sc->second));
    }
    return out;
}

HttpResponse run_route(const RouteSpec& route, const HttpRequest& req, const AuthContext& ctx) {
    if (route.guard) {
        if (auto denied = route.guard(req)) return *denied;
    }
    return route.handler ? route.handler(req, ctx) : HttpResponse::json("{\"error\":\"not_implemented\"}", 501);
}

const RouteSpec* Router::match(const std::string& method, const std::string& path) const {
    const RouteSpec* best_prefix = nullptr;
    for (const auto& up : specs_) {
        const RouteSpec& s = *up;
        if (s.method != "ANY" && s.method != method) continue;
        if (s.kind == RouteKind::exact) {
            if (s.path == path) return &s;
        } else if (has_prefix(path, s.path) && (!best_prefix || s.path.size() > best_prefix->path.size())) {
            best_prefix = &s;
        }
    }
    return best_prefix;
}

bool Router::mount(const RouteSpec* spec, const std::string& prefix, Listener listener, bool compat) {
    if (compat && auth_mode_ != AuthMode::tokens) return false;
    mounts_.push_back(Mount{prefix, listener, spec, compat});
    return true;
}

Decision Chain::reject(const HttpRequest& req, const RouteSpec* route, const AuthContext& ctx, Decision d) {
    AuditEvent ev;
    ev.method = req.method;
    ev.path = req.path;
    ev.route_id = route ? route->route_id : "";
    ev.auth_kind = ctx.kind;
    ev.client_id = ctx.client_id;
    ev.status = d.status;
    ev.code = d.code;
    if (p_.audit) p_.audit->record(ev);
    return d;
}

Decision Chain::on_headers(const HttpRequest& req, const RequestMeta& meta, const RouteSpec* route, AuthContext& ctx) {
    ctx = AuthContext{};
    step("audit");  // the audit wrapper opens the chain; every rejection below is recorded through reject()

    step("rate_limit_ip");
    if (p_.rate_limit_ip) {
        const int retry = p_.rate_limit_ip->acquire(meta.peer_ip);
        if (retry > 0) {
            Decision d = Decision::reject(429, "rate_limited");
            d.retry_after_sec = retry;
            return reject(req, route, ctx, d);
        }
    }

    step("host_check");
    if (meta.listener == Listener::loopback) {
        const auto r = host_origin_decision({meta.listen_port, meta.http10, req.host, req.origin, meta.sec_fetch_site});
        if (r != HostOriginResult::ok) {
            return reject(req, route, ctx, Decision::reject(host_origin_status(r), host_origin_code(r)));
        }
    }

    step("auth");
    ctx = p_.auth ? p_.auth->authenticate(req, meta) : AuthContext{};
    if (ctx.kind == AuthContext::Kind::invalid) return reject(req, route, ctx, Decision::reject(401, "unauthorized"));

    if (!route && !is_legacy_path(req.path)) {
        // v1: the route set is public (OpenAPI), nothing to hide behind a 401; unmounted v1 paths are plain 404.
        return reject(req, route, ctx, Decision::reject(404, "not_found"));
    }
    if (!route) {
        // After auth: an unauthenticated caller learns nothing about which paths exist.
        if (ctx.kind == AuthContext::Kind::anonymous) return reject(req, route, ctx, Decision::reject(401, "unauthorized"));
        return reject(req, route, ctx, Decision::reject(404, "unknown endpoint"));
    }

    step("scope_coarse");
    Decision d = check_scope(ctx, route->required_scope(req, meta));
    if (!d.ok()) return reject(req, route, ctx, d);
    return {};
}

Decision Chain::on_body(const HttpRequest& req, const RequestMeta& meta, const RouteSpec& route, const AuthContext& ctx) {
    step("scope_fine");
    Decision d = check_scope(ctx, route.required_scope(req, meta));
    if (!d.ok()) return reject(req, &route, ctx, d);

    step("needs_step_up");
    // anonymous_local (dev build only, no token) keeps every legacy route "as now" (spec §2: step_up applies to
    // presented tokens); without this the dev/emulator build could not call any step-up route.
    const bool need = ctx.kind != AuthContext::Kind::anonymous_local && route.needs_step_up &&
                      route.needs_step_up(req, meta);

    step("rate_limit_token");
    if (p_.rate_limit_token) {
        const int retry = p_.rate_limit_token->acquire(ctx.client_id.empty() ? meta.peer_ip : ctx.client_id);
        if (retry > 0) {
            Decision r = Decision::reject(429, "rate_limited");
            r.retry_after_sec = retry;
            return reject(req, &route, ctx, r);
        }
    }

    step("step_up");
    if (need) {
        const StepUpResult res = p_.step_up ? p_.step_up->check(ctx, req, meta) : StepUpResult{};
        if (res.kind == StepUpResult::Kind::challenge) {
            Decision c = Decision::reject(428, "physical_confirmation_required");
            c.confirm_id = res.confirm_id;
            c.expires_in_sec = res.expires_in_sec;
            return reject(req, &route, ctx, c);
        }
        if (res.kind == StepUpResult::Kind::deny) {
            return reject(req, &route, ctx, Decision::reject(403, "confirmation_rejected"));
        }
    }
    return {};
}

void Chain::complete(const HttpRequest& req, const RouteSpec& route, const AuthContext& ctx, int status) {
    AuditEvent ev;
    ev.method = req.method;
    ev.path = req.path;
    ev.route_id = route.route_id;
    ev.auth_kind = ctx.kind;
    ev.client_id = ctx.client_id;
    ev.status = status;
    if (p_.audit) p_.audit->record(ev);
}

HttpResponse Chain::dispatch(HttpRequest req, RequestMeta meta, const RouteSpec* route, Decision* decision_out) {
    auto fail = [&](const Decision& d) {
        if (decision_out) *decision_out = d;
        return HttpResponse::json(d.legacy_json(), d.status);
    };
    const std::string body = std::move(req.body);
    req.body.clear();
    meta.body_ready = false;
    AuthContext ctx;
    Decision d = on_headers(req, meta, route, ctx);
    if (!d.ok()) return fail(d);

    req.body = body;
    meta.body_ready = true;
    d = on_body(req, meta, *route, ctx);
    if (!d.ok()) return fail(d);

    step("handler");
    HttpResponse resp = run_route(*route, req, ctx);
    complete(req, *route, ctx, resp.status);
    if (decision_out) *decision_out = Decision{};
    return resp;
}

}  // namespace openstation::api
