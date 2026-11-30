// host_origin_decision(): the M0 Host/Origin table (http_bind_test covers the same rules through a socket).
#include <cassert>
#include <cstdio>
#include <string>

#include "api/middleware/host_check.hpp"

using namespace openstation::api;

namespace {
int g_fail = 0;
void expect(HostOriginResult got, HostOriginResult want, const char* what) {
    if (got != want) {
        std::fprintf(stderr, "host_check_test FAIL: %s\n", what);
        ++g_fail;
    }
}
HostOriginInput in(bool http10, const std::string& host, const std::string& origin = "", const std::string& sfs = "") {
    return HostOriginInput{8080, http10, host, origin, sfs};
}
}  // namespace

int main() {
    using R = HostOriginResult;
    // Allowed Host (case-insensitive).
    expect(host_origin_decision(in(false, "127.0.0.1:8080")), R::ok, "127.0.0.1:port");
    expect(host_origin_decision(in(false, "localhost:8080")), R::ok, "localhost:port");
    expect(host_origin_decision(in(false, "LocalHost:8080")), R::ok, "LocalHost:port");
    // Forbidden Host.
    for (const char* h : {"evil.example:8080", "evil.example", "127.0.0.1:8081", "127.0.0.1", "192.168.1.50:8080",
                          "127.0.0.1.evil.example:8080", "localhost"}) {
        expect(host_origin_decision(in(false, h)), R::host_forbidden, h);
    }
    // HTTP/1.1 without Host -> 400; HTTP/1.0 (spotter): no Host or a bare loopback Host is fine.
    expect(host_origin_decision(in(false, "")), R::bad_request, "1.1 no host");
    expect(host_origin_decision(in(true, "")), R::ok, "1.0 no host");
    expect(host_origin_decision(in(true, "127.0.0.1")), R::ok, "1.0 bare 127.0.0.1");
    expect(host_origin_decision(in(true, "localhost")), R::ok, "1.0 bare localhost");
    expect(host_origin_decision(in(true, "evil.example")), R::host_forbidden, "1.0 evil");
    expect(host_origin_decision(in(true, "127.0.0.1:8081")), R::host_forbidden, "1.0 wrong port");
    // Origin.
    expect(host_origin_decision(in(false, "127.0.0.1:8080", "http://127.0.0.1:8080")), R::ok, "own origin");
    expect(host_origin_decision(in(false, "127.0.0.1:8080", "http://localhost:8080")), R::ok, "localhost origin");
    for (const char* o : {"http://evil.example", "http://127.0.0.1", "https://127.0.0.1:8080", "null"}) {
        expect(host_origin_decision(in(false, "127.0.0.1:8080", o)), R::origin_forbidden, o);
    }
    // Sec-Fetch-Site.
    expect(host_origin_decision(in(false, "127.0.0.1:8080", "", "cross-site")), R::origin_forbidden, "cross-site");
    expect(host_origin_decision(in(false, "127.0.0.1:8080", "", "same-origin")), R::ok, "same-origin");
    // Host is checked before Origin.
    expect(host_origin_decision(in(false, "evil.example:8080", "http://evil.example")), R::host_forbidden, "host first");
    // Status/code mapping used by the server and the chain.
    assert(host_origin_status(R::bad_request) == 400 && std::string(host_origin_code(R::bad_request)) == "bad_request");
    assert(host_origin_status(R::host_forbidden) == 403 && std::string(host_origin_code(R::host_forbidden)) == "host_forbidden");
    assert(host_origin_status(R::origin_forbidden) == 403 &&
           std::string(host_origin_code(R::origin_forbidden)) == "origin_forbidden");
    assert(host_origin_status(R::ok) == 0);
    return g_fail == 0 ? 0 : 1;
}
