#pragma once

// Transitional wiring of M1 (T-5): the production IRequestRouter over Router + Chain, and the three temporary
// routes that wrap the pre-router `/api/*` lambda of main.cpp. Header-only and host-buildable so that
// legacy_chain_it exercises the same code main.cpp runs. T-7 replaces register_transitional_routes() with the
// per-route_id registration and deletes the transitional policy row; the adapter stays.

#include <memory>
#include <vector>

#include "api/router.hpp"
#include "web/http_ws_server.hpp"

namespace openstation::api {

// Per-request state handed from on_headers to on_body.
struct ChainRequestState {
    const RouteSpec* route = nullptr;
    AuthContext ctx;
};

class ChainRequestRouter : public IRequestRouter {
public:
    ChainRequestRouter(Router& router, Chain& chain) : router_(router), chain_(chain) {}

    RouteDecision on_headers(const HttpRequest& req, const RequestMeta& meta) override {
        const RouteSpec* route = router_.match(req.method, req.path);
        auto st = std::make_shared<ChainRequestState>();
        st->route = route;
        const Decision d = chain_.on_headers(req, meta, route, st->ctx);
        RouteDecision out;
        if (!d.ok()) {
            out.status = d.status;
            out.response = HttpResponse::json(d.legacy_json(), d.status);
            return out;
        }
        out.body_limit = route->body_limit;
        out.body_file = route->body_file;
        out.state = std::move(st);
        return out;
    }

    HttpResponse on_body(const HttpRequest& req, const RequestMeta& meta, RouteDecision& d) override {
        auto* st = static_cast<ChainRequestState*>(d.state.get());
        const Decision dec = chain_.on_body(req, meta, *st->route, st->ctx);
        if (!dec.ok()) return HttpResponse::json(dec.legacy_json(), dec.status);
        HttpResponse resp = st->route->handler ? st->route->handler(req, st->ctx)
                                               : HttpResponse::json("{\"error\":\"not_implemented\"}", 501);
        chain_.complete(req, *st->route, st->ctx, resp.status);
        return resp;
    }

private:
    Router& router_;
    Chain& chain_;
};

// The prefix `/api/` has no row in the generated policy table (it is not a legacy route, only the transitional
// catch-all), and Router::add() refuses ids outside the table. The id lives in this extra row, appended to a copy of
// the generated table that the Router is built from; nothing outside T-5..T-7 may use it. Default-deny is untouched:
// the row only makes the id known, the route still needs the mandatory required_scope (admin) below.
inline constexpr const char* kTransitionalPrefixId = "legacy_api_transitional";

inline std::vector<LegacyRouteRow> with_transitional_row(const LegacyRouteRow* table, size_t n) {
    std::vector<LegacyRouteRow> rows(table, table + n);
    rows.push_back(LegacyRouteRow{"ANY", "/api/", "prefix", kTransitionalPrefixId, "admin", "no", 2097152ULL, false});
    return rows;
}

// exact POST /api/apps/install (160 MiB, body_file), exact POST /api/bootanim/upload (24 MiB, memory), prefix /api/
// (2 MiB): all scope=admin and no step-up (the generated rows say `yes`, which would deny anonymous_local), all
// calling `legacy` unchanged. Limits and paths are 1:1 with the pre-router server.
inline void register_transitional_routes(Router& router, std::function<HttpResponse(const HttpRequest&)> legacy,
                                         const LegacyRouteRow* table, size_t n) {
    auto call = [legacy = std::move(legacy)](const HttpRequest& r, const AuthContext&) { return legacy(r); };
    for (size_t i = 0; i < n; ++i) {
        const std::string id = table[i].route_id;
        if (id != "post_apps_install" && id != "post_bootanim_upload") continue;
        RouteSpec s = spec_from_row(table[i], call);
        s.needs_step_up = nullptr;  // transitional: the old lambda has no step-up; M2b adds it with the handlers' own migration
        router.add(std::move(s));
    }
    RouteSpec any;
    any.route_id = kTransitionalPrefixId;
    any.method = "ANY";
    any.path = "/api/";
    any.kind = RouteKind::prefix;
    any.required_scope = [](const HttpRequest&, const RequestMeta&) { return scope::kAdmin; };
    any.body_limit = 2097152;
    any.handler = call;
    router.add(std::move(any));
}

}  // namespace openstation::api
