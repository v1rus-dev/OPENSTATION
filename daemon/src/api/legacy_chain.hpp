#pragma once

// The production IRequestRouter over Router + Chain (T-5). Header-only and host-buildable so that
// legacy_chain_it exercises the same code main.cpp runs.

#include <memory>
#include <vector>

#include "api/router.hpp"
#include "api/v1/errors.hpp"
#include "web/http_ws_server.hpp"

namespace openstation::api {

// Legacy {"error":"<code>"} on /api/*, the v1 envelope on /api/v1/* (error style by path).
inline HttpResponse rejection_response(const HttpRequest& req, const Decision& d) {
    if (!v1::is_v1_path(req.path)) return HttpResponse::json(d.legacy_json(), d.status);
    v1::ErrorExtras x;
    x.confirm_id = d.confirm_id;
    x.expires_in_sec = d.expires_in_sec;
    x.retry_after_sec = d.retry_after_sec;
    return v1::refusal_response(req.path, d.status, d.code, x);
}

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
            out.response = rejection_response(req, d);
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
        if (!dec.ok()) return rejection_response(req, dec);
        HttpResponse resp = run_route(*st->route, req, st->ctx);
        chain_.complete(req, *st->route, st->ctx, resp.status);
        return resp;
    }

private:
    Router& router_;
    Chain& chain_;
};

}  // namespace openstation::api
