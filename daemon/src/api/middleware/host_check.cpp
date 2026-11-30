#include "api/middleware/host_check.hpp"

#include <cctype>

namespace openstation::api {

namespace {
std::string lower(std::string x) {
    for (char& c : x) c = static_cast<char>(std::tolower(static_cast<unsigned char>(c)));
    return x;
}
}  // namespace

HostOriginResult host_origin_decision(const HostOriginInput& in) {
    const std::string pt = std::to_string(in.port);
    const std::string host = lower(in.host);
    const std::string origin = lower(in.origin);
    bool host_ok = host == "127.0.0.1:" + pt || host == "localhost:" + pt;
    // The spotter sends HTTP/1.0 with a bare "Host: 127.0.0.1" (no port) or no Host at all; a browser
    // sends a portless Host only for port 80, so this is not a DNS-rebinding hole for port 8080.
    if (in.http10 && (in.host.empty() || host == "127.0.0.1" || host == "localhost")) host_ok = true;
    if (in.host.empty() && !in.http10) return HostOriginResult::bad_request;
    if (!host_ok) return HostOriginResult::host_forbidden;
    const bool origin_ok = in.origin.empty() || origin == "http://127.0.0.1:" + pt || origin == "http://localhost:" + pt;
    if (!origin_ok || lower(in.sec_fetch_site) == "cross-site") return HostOriginResult::origin_forbidden;
    return HostOriginResult::ok;
}

int host_origin_status(HostOriginResult r) {
    switch (r) {
        case HostOriginResult::ok: return 0;
        case HostOriginResult::bad_request: return 400;
        default: return 403;
    }
}

const char* host_origin_code(HostOriginResult r) {
    switch (r) {
        case HostOriginResult::ok: return "";
        case HostOriginResult::bad_request: return "bad_request";
        case HostOriginResult::host_forbidden: return "host_forbidden";
        case HostOriginResult::origin_forbidden: return "origin_forbidden";
    }
    return "";
}

}  // namespace openstation::api
