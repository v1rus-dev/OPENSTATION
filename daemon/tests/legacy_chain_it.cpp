// Integration (real sockets): the production ChainRequestRouter over the generated route table (every row bound to
// one stub handler), with the real NoTokenAuthenticator built twice (anon compiled in / out). AC-13 loopback part:
// anonymous_local on/off, Authorization -> 401, /ws and static are not authenticated in either build, limits 1:1
// with the pre-router server, host/origin rules. Built with OPENSTATION_TEST_COUNTERS.
#include <arpa/inet.h>
#include <atomic>
#include <cassert>
#include <cstdio>
#include <cstdlib>
#include <netinet/in.h>
#include <optional>
#include <string>
#include <sys/socket.h>
#include <sys/stat.h>
#include <unistd.h>
#include <vector>

#include "api/legacy_chain.hpp"
#include "api/middleware/audit.hpp"
#include "api/middleware/auth.hpp"
#include "api/middleware/rate_limit_ip.hpp"
#include "api/middleware/step_up.hpp"
#include "api/v1/info_routes.hpp"
#include "web/http_ws_server.hpp"

using namespace openstation;
using namespace openstation::api;

namespace {
const LegacyRouteRow kRows[] = {
#include "legacy_route_table.inc"
};
constexpr size_t kRowCount = sizeof(kRows) / sizeof(kRows[0]);

// One full production-shaped stack; `anon_compiled` stands for OPENSTATION_ALLOW_ANON_LOOPBACK, `loopback_auth`
// for security.legacyLoopbackAuth.
struct Stack {
    Stack(bool anon_compiled, std::string loopback_auth)
        : loopback_auth_(std::move(loopback_auth)),
          auth_([this] { return loopback_auth_; }, anon_compiled),
          router_(kRows, kRowCount),
          chain_(ChainPorts{&auth_, &step_, &lim_, &lim_, &audit_}),
          request_router_(router_, chain_) {
        router_.add_table(kRows, kRowCount);
        for (const auto& row : kRows) {
            router_.bind_handler(row.route_id, [this](const HttpRequest& r, const AuthContext&) {
                calls.fetch_add(1);
                last_path = r.path;
                struct stat st {};
                last_file_size = !r.body_file.empty() && ::stat(r.body_file.c_str(), &st) == 0 ? st.st_size : -1;
                last_body_size = r.body.size();
                return HttpResponse::json("{\"ok\":true}");
            });
        }
        // v1 (T-9): the real /api/v1/info plus two fixtures: a protected route (scope=read) and a public POST route
        // (body limit / 413). Neither fixture exists in the daemon; they stand for M2a routes.
        api::v1::register_v1_info_routes(router_, info_);
        RouteSpec prot;
        prot.route_id = "v1_fixture_protected";
        prot.method = "GET";
        prot.path = "/api/v1/fixture/protected";
        prot.required_scope = [](const HttpRequest&, const RequestMeta&) { return scope::kRead; };
        prot.handler = [this](const HttpRequest&, const AuthContext&) { calls.fetch_add(1); return HttpResponse::json("{\"ok\":true}"); };
        router_.add_v1(std::move(prot));
        RouteSpec pub;
        pub.route_id = "v1_fixture_public_post";
        pub.method = "POST";
        pub.path = "/api/v1/fixture/public";
        pub.required_scope = [](const HttpRequest&, const RequestMeta&) { return scope::kNone; };
        pub.handler = [](const HttpRequest&, const AuthContext&) { return HttpResponse::json("{\"ok\":true}"); };
        router_.add_v1(std::move(pub));
        router_.verify_complete();
    }
    std::atomic<int> calls{0};
    std::atomic<long long> last_file_size{0};
    std::atomic<size_t> last_body_size{0};
    std::string last_path;
    IRequestRouter* router() { return &request_router_; }

private:
    struct FixedInfo : IStationInfo {
        StationInfo get() const override {
            StationInfo i;
            i.id = "a1b2c3d4";
            i.name = "station-max";
            i.fw = "1.6.48";
            return i;
        }
    } info_;
    std::string loopback_auth_;
    NoTokenAuthenticator auth_;
    UnavailableStepUp step_;
    PassThroughLimiter lim_;
    NullAuditSink audit_;
    Router router_;
    Chain chain_;
    ChainRequestRouter request_router_;
};

int connect_to(int port) {
    int fd = socket(AF_INET, SOCK_STREAM, 0);
    assert(fd >= 0);
    sockaddr_in a{};
    a.sin_family = AF_INET;
    a.sin_port = htons(static_cast<uint16_t>(port));
    a.sin_addr.s_addr = htonl(INADDR_LOOPBACK);
    assert(connect(fd, reinterpret_cast<sockaddr*>(&a), sizeof(a)) == 0);
    timeval tv{20, 0};
    setsockopt(fd, SOL_SOCKET, SO_RCVTIMEO, &tv, sizeof(tv));
    return fd;
}
bool send_all(int fd, const char* p, size_t n) {
    while (n > 0) {
        ssize_t w = send(fd, p, n, MSG_NOSIGNAL);
        if (w <= 0) return false;
        p += w;
        n -= static_cast<size_t>(w);
    }
    return true;
}
std::string read_response(int fd) {
    std::string out;
    char buf[4096];
    for (;;) {
        ssize_t n = recv(fd, buf, sizeof(buf), 0);
        if (n <= 0) break;
        out.append(buf, static_cast<size_t>(n));
        if (out.find("101 Switching") != std::string::npos && out.find("\r\n\r\n") != std::string::npos) break;
    }
    return out;
}
int status_of(const std::string& r) { return r.size() < 12 ? -1 : std::atoi(r.c_str() + 9); }

struct Client {
    int port;
    std::string host() const { return "Host: 127.0.0.1:" + std::to_string(port) + "\r\n"; }
    std::string request(const std::string& method, const std::string& path, const std::string& extra, const std::string& body,
                        long long claimed_len = -1) const {
        int fd = connect_to(port);
        std::string req = method + " " + path + " HTTP/1.1\r\n" + host() + extra;
        const long long len = claimed_len >= 0 ? claimed_len : static_cast<long long>(body.size());
        if (len > 0 || method == "POST") req += "Content-Length: " + std::to_string(len) + "\r\n";
        req += "\r\n";
        assert(send_all(fd, req.data(), req.size()));
        if (!body.empty()) send_all(fd, body.data(), body.size());
        std::string r = read_response(fd);
        close(fd);
        return r;
    }
    std::string stream(const std::string& path, size_t total) const {
        int fd = connect_to(port);
        std::string req = "POST " + path + " HTTP/1.1\r\n" + host() + "Content-Length: " + std::to_string(total) + "\r\n\r\n";
        assert(send_all(fd, req.data(), req.size()));
        std::vector<char> chunk(1 << 20, 'a');
        size_t sent = 0;
        while (sent < total) {
            const size_t n = std::min(chunk.size(), total - sent);
            if (!send_all(fd, chunk.data(), n)) break;
            sent += n;
        }
        std::string r = read_response(fd);
        close(fd);
        return r;
    }
    std::string ws(const std::string& extra = "") const {
        int fd = connect_to(port);
        const std::string h = "GET /ws HTTP/1.1\r\n" + host() + extra +
                              "Upgrade: websocket\r\nConnection: Upgrade\r\nSec-WebSocket-Key: dGhlIHNhbXBsZSBub25jZQ==\r\n"
                              "Sec-WebSocket-Version: 13\r\n\r\n";
        assert(send_all(fd, h.data(), h.size()));
        std::string r = read_response(fd);
        close(fd);
        return r;
    }
};

void expect(const std::string& resp, int status, const char* needle, const char* what) {
    if (status_of(resp) != status || (needle && resp.find(needle) == std::string::npos)) {
        std::fprintf(stderr, "FAIL %s: want %d '%s', got:\n%.300s\n", what, status, needle ? needle : "", resp.c_str());
        std::abort();
    }
}

const std::string kBearer = "Authorization: Bearer x\r\n";
constexpr size_t kMiB = 1024 * 1024;

// Everything that must not depend on the build: /ws and static are not authenticated, Authorization -> 401,
// host/origin rules.
void check_build_independent(Stack& s, const Client& c, const char* tag) {
    std::string t(tag);
    expect(c.ws(), 101, nullptr, (t + " ws upgrade").c_str());
    expect(c.request("GET", "/", "", ""), 200, nullptr, (t + " static /").c_str());
    expect(c.request("OPTIONS", "/api/status", "", ""), 204, nullptr, (t + " OPTIONS").c_str());
    const int calls = s.calls;
    // Authorization header: no token store in M1 -> 401 on any route, known or not, before the body.
    HttpWsServer::test_reset_counters();
    expect(c.request("GET", "/api/status", kBearer, ""), 401, "unauthorized", (t + " bearer known").c_str());
    expect(c.request("GET", "/api/nope", kBearer, ""), 401, "unauthorized", (t + " bearer unknown").c_str());
    expect(c.request("POST", "/api/config", kBearer, std::string(100, 'x')), 401, "unauthorized", (t + " bearer POST").c_str());
    assert(HttpWsServer::test_body_bytes_read() == 0);
    // Host / Origin (M0 invariant): refused before the chain's auth, in both builds.
    expect(c.request("GET", "/api/status", "Origin: http://evil.example\r\n", ""), 403, "origin_forbidden", (t + " origin").c_str());
    expect(c.ws("Origin: http://evil.example\r\n"), 403, "origin_forbidden", (t + " ws origin").c_str());
    int fd = connect_to(c.port);
    const std::string evil = "GET /api/status HTTP/1.1\r\nHost: evil.example:" + std::to_string(c.port) + "\r\n\r\n";
    assert(send_all(fd, evil.data(), evil.size()));
    expect(read_response(fd), 403, "host_forbidden", (t + " host").c_str());
    close(fd);
    assert(s.calls == calls);  // none of the refusals reached the legacy lambda
}

// AC-13 v1 part (M1) + AC-17: /api/v1/info is public; every other /api/v1/* answers with the v1 envelope, and
// anonymous_local never applies (also in the ANON=ON build). Identical in every build.
void check_v1(Stack& s, const Client& c, const char* tag) {
    const std::string t(tag);
    const std::string ok_false = "\"ok\":false";
    expect(c.request("GET", "/api/v1/info", "", ""), 200, "\"ok\":true,\"data\":{\"id\":\"a1b2c3d4\"", (t + " v1 info").c_str());
    // Protected fixture (scope=read) without a token: 401 even where anonymous_local exists for legacy.
    const int calls = s.calls;
    HttpWsServer::test_reset_counters();
    const std::string r = c.request("GET", "/api/v1/fixture/protected", "", "");
    expect(r, 401, "\"code\":\"unauthorized\"", (t + " v1 protected -> 401").c_str());
    expect(r, 401, ok_false.c_str(), (t + " v1 envelope").c_str());
    assert(r.find("\"message\":\"") != std::string::npos && s.calls == calls);
    // Unmounted v1 paths (M2a routes), unknown paths and a method mismatch: v1 404 not_found.
    for (const char* path : {"/api/v1/pair/start", "/api/v1/identify", "/api/v1/cert/x", "/api/v1/nope"}) {
        expect(c.request("POST", path, "", "{}"), 404, "\"code\":\"not_found\"", (t + " v1 404 " + path).c_str());
    }
    expect(c.request("POST", "/api/v1/info", "", "{}"), 404, "\"code\":\"not_found\"", (t + " v1 info POST").c_str());
    // Authorization (no token store in M1): v1 envelope too.
    expect(c.request("GET", "/api/v1/info", kBearer, ""), 401, "\"code\":\"unauthorized\"", (t + " v1 bearer").c_str());
    // Host / Origin refusals and 413 on v1 paths use the v1 envelope as well (server-level refusals).
    expect(c.request("GET", "/api/v1/info", "Origin: http://evil.example\r\n", ""), 403, "\"code\":\"origin_forbidden\"", (t + " v1 origin").c_str());
    expect(c.request("POST", "/api/v1/fixture/public", "", "", 2 * kMiB + 1), 413, "\"code\":\"body_too_large\"", (t + " v1 413").c_str());
    int fd = connect_to(c.port);
    const std::string evil = "GET /api/v1/info HTTP/1.1\r\nHost: evil.example:" + std::to_string(c.port) + "\r\n\r\n";
    assert(send_all(fd, evil.data(), evil.size()));
    expect(read_response(fd), 403, "\"code\":\"host_forbidden\"", (t + " v1 host").c_str());
    close(fd);
    // Legacy forms are untouched.
    expect(c.request("GET", "/api/v1x", "Origin: http://evil.example\r\n", ""), 403, "{\"error\":\"origin_forbidden\"}", (t + " legacy form kept").c_str());
}
}  // namespace

int main() {
    char tmpl[] = "/tmp/os_legacy_chain_XXXXXX";
    const std::string upload_dir = mkdtemp(tmpl);

    // ---------------- ANON=ON, security.legacyLoopbackAuth = "off" (dev default) ----------------
    {
        Stack s(true, "off");
        HttpWsServer server;
        server.set_upload_dir(upload_dir);
        assert(server.start(0, s.router(), [](const std::string&) {}));
        const Client c{server.port()};
        // anonymous_local: legacy behavior, the lambda answers (including its own 404 for unknown paths).
        expect(c.request("GET", "/api/status", "", ""), 200, "\"ok\":true", "on: status anon");
        assert(s.calls == 1 && s.last_path == "/api/status");
        // Unknown path / method mismatch: no route -> the legacy 404 body (from the chain now, not a handler).
        expect(c.request("GET", "/api/nope", "", ""), 404, "{\"error\":\"unknown endpoint\"}", "on: unknown -> 404");
        expect(c.request("GET", "/api/apps/install", "", ""), 404, "unknown endpoint", "on: GET install -> no route");
        assert(s.calls == 1);
        // A step_up=yes route (post_apps_install_path) is open for anonymous_local: legacy behavior "as now".
        expect(c.request("POST", "/api/apps/install_path", "", "{}"), 200, "\"ok\":true", "on: step-up route for anonymous_local");
        // Limits 1:1 with the pre-router server.
        expect(c.request("POST", "/api/assistant/text", "", "", 2 * kMiB + 1), 413, "body_too_large", "on: 2 MiB");
        expect(c.request("POST", "/api/bootanim/upload", "", "", 24 * kMiB + 1), 413, "body_too_large", "on: 24 MiB");
        expect(c.request("POST", "/api/apps/install", "", "", 160 * kMiB + 1), 413, "body_too_large", "on: 160 MiB");
        expect(c.stream("/api/assistant/text", 2 * kMiB), 200, "\"ok\":true", "on: 2 MiB passes");
        assert(s.last_body_size == 2 * kMiB && s.last_file_size == -1);
        expect(c.stream("/api/bootanim/upload", 24 * kMiB), 200, "\"ok\":true", "on: 24 MiB in memory");
        assert(s.last_body_size == 24 * kMiB && s.last_file_size == -1);
        expect(c.stream("/api/apps/install", 3 * kMiB), 200, "\"ok\":true", "on: install body_file");
        assert(s.last_body_size == 0 && s.last_file_size == static_cast<long long>(3 * kMiB));
        check_build_independent(s, c, "on");
        check_v1(s, c, "on");
        server.stop();
    }
    // ---------------- ANON=ON but security.legacyLoopbackAuth != "off" -> anonymous ----------------
    {
        Stack s(true, "on");
        HttpWsServer server;
        server.set_upload_dir(upload_dir);
        assert(server.start(0, s.router(), [](const std::string&) {}));
        const Client c{server.port()};
        HttpWsServer::test_reset_counters();
        expect(c.request("POST", "/api/config", "", std::string(100, 'x')), 401, "unauthorized", "cfg-on: anon refused");
        assert(HttpWsServer::test_body_bytes_read() == 0 && s.calls == 0);
        check_v1(s, c, "cfg-on");
        server.stop();
    }
    // ---------------- ANON=OFF (default build): 401 before the body on every /api route ----------------
    {
        Stack s(false, "off");
        HttpWsServer server;
        server.set_upload_dir(upload_dir);
        assert(server.start(0, s.router(), [](const std::string&) {}));
        const Client c{server.port()};
        HttpWsServer::test_reset_counters();
        for (const char* path : {"/api/status", "/api/config", "/api/apps/install", "/api/bootanim/upload", "/api/nope"}) {
            expect(c.request("POST", path, "", std::string(100, 'x')), 401, "{\"error\":\"unauthorized\"}", path);
        }
        expect(c.request("GET", "/api/status", "", ""), 401, "unauthorized", "off: GET status");
        expect(c.request("POST", "/api/apps/install", "", "", 100000000), 401, "unauthorized", "off: install");
        assert(HttpWsServer::test_body_bytes_read() == 0 && s.calls == 0);
        check_build_independent(s, c, "off");
        check_v1(s, c, "off");
        server.stop();
    }
    std::puts("legacy_chain_it: OK");
    return 0;
}
