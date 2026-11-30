#pragma once

// Host/Origin check of the loopback listener (M0 AC-13 host_check), moved 1:1 from http_ws_server.cpp.
// Blocks DNS rebinding and cross-site requests from a browser on this device.
// INVARIANT (M0): HttpWsServer calls host_origin_decision() for EVERY request right after the headers are
// parsed, before the WS upgrade, static files, OPTIONS, chunked 501 and any route. The chain's host_check step
// repeats it (idempotent) so the AC-13 order is testable and non-loopback listeners (M2a) can opt out.

#include <string>

namespace openstation::api {

struct HostOriginInput {
    int port = 0;                // the port of the listening socket
    bool http10 = false;         // request line ends with HTTP/1.0
    std::string host;            // Host header as received (empty if absent)
    std::string origin;          // Origin header as received (empty if absent)
    std::string sec_fetch_site;  // Sec-Fetch-Site as received (empty if absent)
};

enum class HostOriginResult { ok, bad_request, host_forbidden, origin_forbidden };

HostOriginResult host_origin_decision(const HostOriginInput& in);

// {"error":"<code>"} status for a non-ok result (400 bad_request, 403 host_forbidden|origin_forbidden).
int host_origin_status(HostOriginResult r);
const char* host_origin_code(HostOriginResult r);

}  // namespace openstation::api
