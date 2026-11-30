#pragma once

// The production IRequestRouter over Router + Chain (T-5). Header-only and host-buildable so that
// legacy_chain_it exercises the same code main.cpp runs.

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
        HttpResponse resp = run_route(*st->route, req, st->ctx);
        chain_.complete(req, *st->route, st->ctx, resp.status);
        return resp;
    }

private:
    Router& router_;
    Chain& chain_;
};

}  // namespace openstation::api
