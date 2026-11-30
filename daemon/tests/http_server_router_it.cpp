// Integration (real sockets): HttpWsServer + IRequestRouter (api::Router/Chain with fake ports).
// AC-10 (no body read before scope/auth refusals, 413 before the body), AC-11 (limits, streaming, chunked 501,
// 404, OPTIONS 204 without CORS), M0 invariant (host/origin decided for EVERY request: static, OPTIONS, chunked,
// unknown /api, /ws), body_file SHA-256, legacy-lambda overload. Built with OPENSTATION_TEST_COUNTERS.
#include "web/http_ws_server.hpp"

#include <arpa/inet.h>
#include <atomic>
#include <cassert>
#include <cstdio>
#include <cstdlib>
#include <dirent.h>
#include <netinet/in.h>
#include <sys/socket.h>
#include <sys/stat.h>
#include <thread>
#include <unistd.h>
#include <vector>

#include "api/middleware/rate_limit_ip.hpp"
#include "api/router.hpp"
#include "mbedtls/sha256.h"

using namespace openstation;
using namespace openstation::api;

namespace {
const LegacyRouteRow kRows[] = {
#include "legacy_route_table.inc"
};
constexpr size_t kRowCount = sizeof(kRows) / sizeof(kRows[0]);

// ---- fake ports -----------------------------------------------------------------------------------------
// Authorization: "Bearer <name>" -> token with scopes by name; no header -> anonymous.
struct FakeAuth : IAuthenticator {
    AuthContext authenticate(const HttpRequest&, const RequestMeta& m) override {
        AuthContext c;
        if (m.authorization.empty()) return c;
        c.kind = AuthContext::Kind::token;
        c.client_id = m.authorization;
        if (m.authorization == "Bearer read") c.scopes = scope::kRead;
        else if (m.authorization == "Bearer cfg") c.scopes = scope::kRead | scope::kConfig | scope::kControl;
        else if (m.authorization == "Bearer admin") c.scopes = scope::kAll;
        else c.kind = AuthContext::Kind::invalid;
        return c;
    }
};
struct AllowStepUp : IStepUpGate {
    StepUpResult check(const AuthContext&, const HttpRequest&, const RequestMeta&) override {
        return StepUpResult{StepUpResult::Kind::allow, "", 0};
    }
};

struct ChainState {
    const RouteSpec* route;
    AuthContext ctx;
};

// Test adapter: IRequestRouter on top of Router + Chain (T-5 builds the production one in main.cpp).
class TestRouter : public IRequestRouter {
public:
    TestRouter() {
        for (const auto& row : kRows) {
            const std::string id = row.route_id;
            if (id == "post_apps_install" || id == "post_bootanim_upload" || id == "post_assistant_text" ||
                id == "post_config" || id == "get_status") {
                router_.add(spec_from_row(row, [this](const HttpRequest& r, const AuthContext&) {
                    handler_calls.fetch_add(1);
                    last_body_size = r.body.size();
                    struct stat st {};
                    last_file_size = !r.body_file.empty() && ::stat(r.body_file.c_str(), &st) == 0 ? st.st_size : -1;
                    return HttpResponse::json("{\"ok\":true}");
                }));
            }
        }
    }
    RouteDecision on_headers(const HttpRequest& req, const RequestMeta& meta) override {
        headers_calls.fetch_add(1);
        const RouteSpec* route = router_.match(req.method, req.path);
        auto st = std::make_shared<ChainState>();
        st->route = route;
        Decision d = chain_.on_headers(req, meta, route, st->ctx);
        RouteDecision out;
        if (!d.ok()) {
            out.status = d.status;
            out.response = HttpResponse::json(d.legacy_json(), d.status);
            return out;
        }
        out.body_limit = route->body_limit;
        out.body_file = route->body_file;
        out.state = st;
        return out;
    }
    HttpResponse on_body(const HttpRequest& req, const RequestMeta& meta, RouteDecision& d) override {
        auto* st = static_cast<ChainState*>(d.state.get());
        Decision dec = chain_.on_body(req, meta, *st->route, st->ctx);
        if (!dec.ok()) return HttpResponse::json(dec.legacy_json(), dec.status);
        return st->route->handler(req, st->ctx);
    }

    std::atomic<int> handler_calls{0};
    std::atomic<int> headers_calls{0};
    std::atomic<size_t> last_body_size{0};
    std::atomic<long long> last_file_size{0};

private:
    FakeAuth auth_;
    AllowStepUp step_;
    PassThroughLimiter lim_;
    Router router_{kRows, kRowCount};
    Chain chain_{ChainPorts{&auth_, &step_, &lim_, &lim_, nullptr}};
};

// ---- raw client -----------------------------------------------------------------------------------------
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

// Reads the response until the server closes (or a 101's headers). `closed` tells whether EOF was seen.
std::string read_response(int fd, bool* closed = nullptr) {
    std::string out;
    char buf[4096];
    if (closed) *closed = false;
    for (;;) {
        ssize_t n = recv(fd, buf, sizeof(buf), 0);
        if (n == 0) {
            if (closed) *closed = true;
            break;
        }
        if (n < 0) break;
        out.append(buf, static_cast<size_t>(n));
        if (out.find("101 Switching") != std::string::npos && out.find("\r\n\r\n") != std::string::npos) break;
    }
    return out;
}

int status_of(const std::string& r) { return r.size() < 12 ? -1 : std::atoi(r.c_str() + 9); }

struct Client {
    int port;
    std::string host() const { return "Host: 127.0.0.1:" + std::to_string(port) + "\r\n"; }

    // Headers + `body` (sent as is), response read to close.
    std::string request(const std::string& method, const std::string& path, const std::string& extra,
                        const std::string& body, bool* closed = nullptr, long long claimed_len = -1) const {
        int fd = connect_to(port);
        std::string req = method + " " + path + " HTTP/1.1\r\n" + host() + extra;
        const long long len = claimed_len >= 0 ? claimed_len : static_cast<long long>(body.size());
        if (len > 0 || method == "POST") req += "Content-Length: " + std::to_string(len) + "\r\n";
        req += "\r\n";
        assert(send_all(fd, req.data(), req.size()));
        if (!body.empty()) send_all(fd, body.data(), body.size());  // may fail if the server already refused
        std::string r = read_response(fd, closed);
        close(fd);
        return r;
    }

    // Streams `total` bytes of body in 1 MiB chunks (a server that refuses early may stop reading: ignore errors).
    std::string stream(const std::string& path, const std::string& extra, size_t total) const {
        int fd = connect_to(port);
        std::string req = "POST " + path + " HTTP/1.1\r\n" + host() + extra + "Content-Length: " + std::to_string(total) + "\r\n\r\n";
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
};

std::string sha256_hex(const std::string& data) {
    unsigned char d[32];
    assert(mbedtls_sha256(reinterpret_cast<const unsigned char*>(data.data()), data.size(), d, 0) == 0);
    static const char* hx = "0123456789abcdef";
    std::string s;
    for (unsigned char c : d) {
        s.push_back(hx[c >> 4]);
        s.push_back(hx[c & 15]);
    }
    return s;
}

int count_files(const std::string& dir) {
    int n = 0;
    if (DIR* d = opendir(dir.c_str())) {
        while (dirent* e = readdir(d)) {
            if (e->d_name[0] != '.') ++n;
        }
        closedir(d);
    }
    return n;
}

void expect(const std::string& resp, int status, const char* needle, const char* what) {
    if (status_of(resp) != status || (needle && resp.find(needle) == std::string::npos)) {
        std::fprintf(stderr, "FAIL %s: want %d '%s', got:\n%.300s\n", what, status, needle ? needle : "", resp.c_str());
        std::abort();
    }
}
const std::string kRead = "Authorization: Bearer read\r\n";
const std::string kCfg = "Authorization: Bearer cfg\r\n";
const std::string kAdmin = "Authorization: Bearer admin\r\n";
}  // namespace

int main() {
    char tmpl[] = "/tmp/os_router_it_XXXXXX";
    const std::string upload_dir = mkdtemp(tmpl);

    TestRouter router;
    HttpWsServer server;
    server.set_upload_dir(upload_dir);
    assert(server.start(0, &router, [](const std::string&) {}));
    const Client c{server.port()};
    const std::string p = std::to_string(c.port);
    const size_t kMiB = 1024 * 1024;

    // ---- AC-10: body_file refused before the body is read (no scope -> 403, anonymous -> 401) ----
    for (const auto& [auth, status] : {std::pair<std::string, int>{kRead, 403}, {"", 401}}) {
        HttpWsServer::test_reset_counters();
        bool closed = false;
        const std::string r = c.request("POST", "/api/apps/install", auth, std::string(65536, 'x'), &closed, 100000000);
        expect(r, status, nullptr, "body_file refused");
        assert(HttpWsServer::test_body_bytes_read() <= 65536);
        assert(closed);  // connection closed after the refusal
    }
    assert(count_files(upload_dir) == 0);

    // ---- AC-10: not body_file, no token -> 401, 0 body bytes read ----
    {
        HttpWsServer::test_reset_counters();
        bool closed = false;
        expect(c.request("POST", "/api/config", "", std::string(100, 'x'), &closed), 401, "unauthorized", "no token");
        assert(HttpWsServer::test_body_bytes_read() == 0 && closed);
    }
    // ---- AC-10: token without admin, admin key -> 403 AFTER the body (<= body_limit) was read ----
    {
        const std::string body = R"({"ota":{"repo":"x/y"}})";
        HttpWsServer::test_reset_counters();
        expect(c.request("POST", "/api/config", kCfg + "Content-Type: application/json\r\n", body), 403, "insufficient_scope",
               "fine scope");
        assert(HttpWsServer::test_body_bytes_read() == body.size() && router.handler_calls == 0);
        // The same token with a plain key passes.
        expect(c.request("POST", "/api/config", kCfg, R"({"audio":{"volume":3}})"), 200, "\"ok\":true", "config key");
        assert(router.handler_calls == 1);
    }
    // ---- AC-10: Content-Length > body_limit -> 413 before the body ----
    {
        HttpWsServer::test_reset_counters();
        expect(c.request("POST", "/api/assistant/text", kAdmin, std::string(1000, 'x'), nullptr, 2 * kMiB + 1), 413,
               "body_too_large", "413 2 MiB");
        assert(HttpWsServer::test_body_bytes_read() == 0);
        expect(c.request("POST", "/api/bootanim/upload", kAdmin, "", nullptr, 24 * kMiB + 1), 413, "body_too_large", "413 24 MiB");
        expect(c.request("POST", "/api/apps/install", kAdmin, "", nullptr, 160 * kMiB + 1), 413, "body_too_large", "413 160 MiB");
    }
    // ---- AC-11: limits pass at the limit; streaming 160 MiB into body_file, 24 MiB in memory ----
    {
        router.handler_calls = 0;
        expect(c.stream("/api/assistant/text", kAdmin, 2 * kMiB), 200, "\"ok\":true", "2 MiB route");
        assert(router.last_body_size == 2 * kMiB && router.last_file_size == -1);
        expect(c.stream("/api/bootanim/upload", kAdmin, 24 * kMiB), 200, "\"ok\":true", "24 MiB in memory");
        assert(router.last_body_size == 24 * kMiB && router.last_file_size == -1);
        expect(c.stream("/api/apps/install", kAdmin, 160 * kMiB), 200, "\"ok\":true", "160 MiB body_file");
        assert(router.last_body_size == 0 && router.last_file_size == static_cast<long long>(160 * kMiB));
        assert(count_files(upload_dir) == 0);  // staging file removed after the response
    }
    // ---- body_file + X-Content-SHA256 ----
    {
        const std::string body(300000, 'z');
        router.handler_calls = 0;
        expect(c.request("POST", "/api/apps/install", kAdmin + "X-Content-SHA256: " + sha256_hex(body) + "\r\n", body), 200,
               "\"ok\":true", "hash ok");
        assert(router.handler_calls == 1);
        expect(c.request("POST", "/api/apps/install", kAdmin + "X-Content-SHA256: " + std::string(64, '0') + "\r\n", body), 400,
               "body_hash_mismatch", "hash mismatch");
        assert(router.handler_calls == 1);       // handler not reached
        assert(count_files(upload_dir) == 0);    // staging file deleted
    }
    // ---- chunked -> 501, unknown legacy path -> 404, OPTIONS -> 204 without CORS ----
    {
        expect(c.request("POST", "/api/config", kAdmin + "Transfer-Encoding: chunked\r\n", "", nullptr, 0), 501, "chunked", "chunked");
        const std::string nf = c.request("GET", "/api/nope", kRead, "");
        expect(nf, 404, "{\"error\":\"unknown endpoint\"}", "unknown path");
        const std::string opt = c.request("OPTIONS", "/api/status", "", "");
        expect(opt, 204, nullptr, "OPTIONS");
        assert(opt.find("Access-Control") == std::string::npos);
    }

    // ---- M0 invariant: host/origin decided for EVERY request, before static/OPTIONS/chunked/unknown/WS ----
    {
        const int calls_before = router.headers_calls;
        HttpWsServer::test_reset_counters();
        const std::string evil_host = "Host: evil.example:" + p + "\r\n";
        auto raw = [&](const std::string& head) {
            int fd = connect_to(c.port);
            assert(send_all(fd, head.data(), head.size()));
            std::string r = read_response(fd);
            close(fd);
            return r;
        };
        const std::string ws_hdr = "Upgrade: websocket\r\nConnection: Upgrade\r\nSec-WebSocket-Key: dGhlIHNhbXBsZSBub25jZQ==\r\n"
                                   "Sec-WebSocket-Version: 13\r\n\r\n";
        // Foreign Host.
        expect(raw("GET / HTTP/1.1\r\n" + evil_host + "\r\n"), 403, "host_forbidden", "static, evil Host");
        expect(raw("OPTIONS /api/status HTTP/1.1\r\n" + evil_host + "\r\n"), 403, "host_forbidden", "OPTIONS, evil Host");
        expect(raw("POST /api/config HTTP/1.1\r\n" + evil_host + "Transfer-Encoding: chunked\r\n\r\n"), 403, "host_forbidden",
               "chunked, evil Host");
        expect(raw("GET /api/nope HTTP/1.1\r\n" + evil_host + "\r\n"), 403, "host_forbidden", "unknown /api, evil Host");
        expect(raw("GET /ws HTTP/1.1\r\n" + evil_host + ws_hdr), 403, "host_forbidden", "/ws, evil Host");
        // Foreign Origin with a valid Host.
        const std::string ok_host = c.host() + "Origin: http://evil.example\r\n";
        expect(raw("GET / HTTP/1.1\r\n" + ok_host + "\r\n"), 403, "origin_forbidden", "static, evil Origin");
        expect(raw("OPTIONS /api/status HTTP/1.1\r\n" + ok_host + "\r\n"), 403, "origin_forbidden", "OPTIONS, evil Origin");
        expect(raw("POST /api/config HTTP/1.1\r\n" + ok_host + "Transfer-Encoding: chunked\r\n\r\n"), 403, "origin_forbidden",
               "chunked, evil Origin");
        expect(raw("GET /api/nope HTTP/1.1\r\n" + ok_host + "\r\n"), 403, "origin_forbidden", "unknown /api, evil Origin");
        expect(raw("GET /ws HTTP/1.1\r\n" + ok_host + ws_hdr), 403, "origin_forbidden", "/ws, evil Origin");
        // Sec-Fetch-Site: cross-site likewise.
        expect(raw("GET / HTTP/1.1\r\n" + c.host() + "Sec-Fetch-Site: cross-site\r\n\r\n"), 403, "origin_forbidden", "cross-site");
        // A refused request neither reached the router nor read a body byte.
        assert(router.headers_calls == calls_before && HttpWsServer::test_body_bytes_read() == 0);
        // The legitimate counterparts still work: static asset, WS upgrade.
        expect(raw("GET / HTTP/1.1\r\n" + c.host() + "\r\n"), 200, nullptr, "static ok");
        expect(raw("GET /ws HTTP/1.1\r\n" + c.host() + ws_hdr), 101, nullptr, "/ws ok");
    }

    // ---- TSan: concurrent clients on mixed routes (counters, router, slots) ----
    {
        std::atomic<int> bad{0};
        std::vector<std::thread> ts;
        for (int i = 0; i < 8; ++i) {
            ts.emplace_back([&, i] {
                for (int k = 0; k < 10; ++k) {
                    const std::string a = (i % 2) ? kAdmin : "";
                    const std::string r = c.request("POST", "/api/assistant/text", a, std::string(2000, 'x'));
                    if (status_of(r) != ((i % 2) ? 200 : 401)) ++bad;
                    if (status_of(c.request("GET", "/api/status", kRead, "")) != 200) ++bad;
                }
            });
        }
        for (auto& t : ts) t.join();
        assert(bad == 0);
    }
    server.stop();

    // ---- Legacy overload: one lambda, pre-router limits, no scope ----
    {
        std::atomic<int> calls{0};
        std::atomic<long long> file_size{0};
        HttpWsServer legacy;
        legacy.set_upload_dir(upload_dir);
        assert(legacy.start(0, [&](const HttpRequest& r) {
            ++calls;
            struct stat st {};
            file_size = !r.body_file.empty() && ::stat(r.body_file.c_str(), &st) == 0 ? st.st_size : -1;
            return HttpResponse::json("{\"legacy\":true}");
        }, [](const std::string&) {}));
        const Client lc{legacy.port()};
        expect(lc.request("POST", "/api/anything", "", "{}"), 200, "legacy", "legacy anon");
        expect(lc.request("POST", "/api/anything", "", "", nullptr, 2 * kMiB + 1), 413, "body_too_large", "legacy 2 MiB");
        expect(lc.request("POST", "/api/bootanim/upload", "", "", nullptr, 24 * kMiB + 1), 413, nullptr, "legacy 24 MiB");
        expect(lc.request("POST", "/api/apps/install", "", "", nullptr, 160 * kMiB + 1), 413, nullptr, "legacy 160 MiB");
        expect(lc.stream("/api/apps/install", "", 3 * kMiB), 200, "legacy", "legacy body_file");
        assert(file_size == static_cast<long long>(3 * kMiB));
        expect(lc.request("OPTIONS", "/api/status", "", ""), 204, nullptr, "legacy OPTIONS");
        legacy.stop();
    }
    return 0;
}
