#include "api/v1/info_routes.hpp"

#include "utils/json_min.hpp"

namespace openstation::api::v1 {

namespace {
std::string info_json(const StationInfo& i) {
    auto str = [](const std::string& s) { return json::Value::escape(s); };
    return "{\"ok\":true,\"data\":{\"id\":" + str(i.id) + ",\"name\":" + str(i.name) + ",\"model\":" + str(i.model) +
           ",\"fw\":" + str(i.fw) + ",\"apiVersion\":" + std::to_string(i.api_version) + ",\"tls\":" + str(i.tls) +
           ",\"pairing\":{\"windowOpen\":" + (i.pairing_window_open ? "true" : "false") +
           ",\"clients\":" + std::to_string(i.pairing_clients) + ",\"maxClients\":" + std::to_string(i.pairing_max_clients) +
           "},\"provisioning\":{\"bleAvailable\":" +
           (i.ble_available ? (*i.ble_available ? "true" : "false") : "null") +
           "},\"ota\":{\"repoTrusted\":" + (i.ota_repo_trusted ? "true" : "false") +
           "},\"spkiSha256\":" + str(i.spki_sha256) + "}}";
}
}  // namespace

void register_v1_info_routes(Router& router, const IStationInfo& info) {
    RouteSpec s;
    s.route_id = "v1_get_info";
    s.method = "GET";
    s.path = "/api/v1/info";
    // Explicitly public: no authentication (clients read tls/spkiSha256 before they can pair).
    s.required_scope = [](const HttpRequest&, const RequestMeta&) { return scope::kNone; };
    s.handler = [&info](const HttpRequest&, const AuthContext&) { return HttpResponse::json(info_json(info.get())); };
    router.add_v1(std::move(s));
}

}  // namespace openstation::api::v1
