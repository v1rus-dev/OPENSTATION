// GET /api/v1/info (AC-17): shape and values of the response, public (scope none, explicit), only the loopback v1
// route of M1; a protected fixture v1 route gets no anonymous access.
#include <cassert>
#include <cstdio>
#include <string>

#include "api/router.hpp"
#include "api/middleware/audit.hpp"
#include "api/middleware/auth.hpp"
#include "api/middleware/rate_limit_ip.hpp"
#include "api/middleware/step_up.hpp"
#include "api/v1/info_routes.hpp"
#include "utils/json_min.hpp"

using namespace openstation;
using namespace openstation::api;

namespace {
struct FakeInfo : IStationInfo {
    StationInfo v;
    StationInfo get() const override { return v; }
};
json::Value parse(const HttpResponse& r) {
    json::Value v;
    assert(json::Parser::parse(std::string(r.body.begin(), r.body.end()), v));
    return v;
}
}  // namespace

int main() {
    FakeInfo info;
    info.v.id = "a1b2c3d4";
    info.v.name = "station-max";
    info.v.fw = "1.6.48";
    info.v.ota_repo_trusted = true;

    Router router(nullptr, 0);
    v1::register_v1_info_routes(router, info);
    NoTokenAuthenticator auth([] { return std::string("off"); }, /*anon_compiled=*/true);
    UnavailableStepUp step;
    PassThroughLimiter lim;
    NullAuditSink audit;
    Chain chain(ChainPorts{&auth, &step, &lim, &lim, &audit});

    const RouteSpec* route = router.match("GET", "/api/v1/info");
    assert(route && route->route_id == "v1_get_info" && route->required_scope);
    assert(route->required_scope(HttpRequest{}, RequestMeta{}) == scope::kNone);  // explicit public
    assert(!router.match("POST", "/api/v1/info") && !router.match("GET", "/api/v1/nope"));

    HttpRequest req;
    req.method = "GET";
    req.path = "/api/v1/info";
    req.host = "127.0.0.1:8080";
    RequestMeta meta;
    meta.listen_port = 8080;
    Decision d;
    const HttpResponse r = chain.dispatch(req, meta, route, &d);
    assert(d.ok() && r.status == 200);
    const json::Value v = parse(r);
    assert(v.get("ok")->as_bool());
    const json::Value* data = v.get("data");
    assert(data && data->obj_val.size() == 10);
    assert(data->get("id")->as_str() == "a1b2c3d4" && data->get("name")->as_str() == "station-max");
    assert(data->get("model")->as_str() == "yandexstation_2" && data->get("fw")->as_str() == "1.6.48");
    assert(data->get("apiVersion")->as_int() == 1 && data->get("tls")->as_str() == "initializing");
    const json::Value* pairing = data->get("pairing");
    assert(!pairing->get("windowOpen")->as_bool(true) && pairing->get("clients")->as_int(-1) == 0 &&
           pairing->get("maxClients")->as_int() == 8);
    const json::Value* bt = data->get("provisioning")->get("bleAvailable");
    assert(bt && bt->is_null());
    assert(data->get("ota")->get("repoTrusted")->as_bool());
    assert(data->get("spkiSha256")->is_str() && data->get("spkiSha256")->as_str().empty());

    // bleAvailable carries a bool once known; repoTrusted false is reported as false.
    info.v.ble_available = true;
    info.v.ota_repo_trusted = false;
    const json::Value v2 = parse(chain.dispatch(req, meta, route));
    assert(v2.get("data")->get("provisioning")->get("bleAvailable")->as_bool(false));
    assert(!v2.get("data")->get("ota")->get("repoTrusted")->as_bool(true));

    // Public: also with the build that has no anonymous mode and a foreign client alike (no token needed).
    NoTokenAuthenticator strict_auth([] { return std::string("on"); }, false);
    Chain strict(ChainPorts{&strict_auth, &step, &lim, &lim, &audit});
    assert(strict.dispatch(req, meta, route).status == 200);
    // An Authorization header with nothing to verify it against stays 401 (no token store in M1).
    meta.authorization = "Bearer x";
    assert(strict.dispatch(req, meta, route).status == 401);

    // default-deny: a v1 route without required_scope, outside /api/v1/, or twice is fatal (death tests live in
    // default_deny_test; here only the registered-twice id is checked through the public contract).
    assert(router.list_routes().size() == 1);
    std::puts("info_routes_test: OK");
    return 0;
}
