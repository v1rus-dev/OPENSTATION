// Loopback bind + Host/Origin checks of HttpWsServer (M0 AC-5, AC-13 host_check).
#include "web/http_ws_server.hpp"

#include <arpa/inet.h>
#include <atomic>
#include <cassert>
#include <cstdio>
#include <netinet/in.h>
#include <string>
#include <sys/socket.h>
#include <unistd.h>

using namespace openstation;

namespace {
std::atomic<int> g_api_calls{0};

// Sends a raw request to 127.0.0.1:port and returns everything read until close (or the first
// headers of a 101 upgrade).
std::string raw_request(int port, const std::string& req) {
    int fd = socket(AF_INET, SOCK_STREAM, 0);
    assert(fd >= 0);
    sockaddr_in a{};
    a.sin_family = AF_INET;
    a.sin_port = htons(static_cast<uint16_t>(port));
    a.sin_addr.s_addr = htonl(INADDR_LOOPBACK);
    assert(connect(fd, reinterpret_cast<sockaddr*>(&a), sizeof(a)) == 0);
    timeval tv{2, 0};
    setsockopt(fd, SOL_SOCKET, SO_RCVTIMEO, &tv, sizeof(tv));
    assert(send(fd, req.data(), req.size(), 0) == static_cast<ssize_t>(req.size()));
    std::string out;
    char buf[2048];
    for (;;) {
        ssize_t n = recv(fd, buf, sizeof(buf), 0);
        if (n <= 0) break;
        out.append(buf, static_cast<size_t>(n));
        if (out.find("101 Switching") != std::string::npos && out.find("\r\n\r\n") != std::string::npos) break;
    }
    close(fd);
    return out;
}

int status_of(const std::string& resp) {
    if (resp.size() < 12) return -1;
    return std::atoi(resp.c_str() + 9);
}

std::string get(int port, const std::string& version, const std::string& headers) {
    return raw_request(port, "GET /api/ping " + version + "\r\n" + headers + "\r\n");
}

std::string ws(int port, const std::string& extra) {
    return raw_request(port, "GET /ws HTTP/1.1\r\nHost: 127.0.0.1:" + std::to_string(port) +
                                 "\r\nUpgrade: websocket\r\nConnection: Upgrade\r\n"
                                 "Sec-WebSocket-Key: dGhlIHNhbXBsZSBub25jZQ==\r\nSec-WebSocket-Version: 13\r\n" +
                                 extra + "\r\n");
}

// Accepts every /api/* request (no auth: this test is about the bind address and host/origin).
class CountingRouter : public IRequestRouter {
public:
    RouteDecision on_headers(const HttpRequest&, const api::RequestMeta&) override { return {}; }
    HttpResponse on_body(const HttpRequest&, const api::RequestMeta&, RouteDecision&) override {
        g_api_calls.fetch_add(1);
        return HttpResponse::json("{\"ok\":true}");
    }
};
} // namespace

int main() {
    HttpWsServer server;
    CountingRouter router;
    assert(server.start(0, &router, [](const std::string&) {}));

    // Bind address: asked of the server socket itself (getsockname), not probed from outside.
    assert(server.listen_address() == "127.0.0.1");
    const int port = server.port();
    assert(port > 0);
    const std::string p = std::to_string(port);

    auto expect = [&](const std::string& resp, int status, const char* err) {
        if (status_of(resp) != status || (err && resp.find(err) == std::string::npos)) {
            std::fprintf(stderr, "unexpected response (want %d %s):\n%s\n", status, err ? err : "", resp.c_str());
            assert(false);
        }
    };

    // Allowed Host values (case-insensitive).
    expect(get(port, "HTTP/1.1", "Host: 127.0.0.1:" + p + "\r\n"), 200, nullptr);
    expect(get(port, "HTTP/1.1", "Host: localhost:" + p + "\r\n"), 200, nullptr);
    expect(get(port, "HTTP/1.1", "Host: LocalHost:" + p + "\r\n"), 200, nullptr);

    // Forbidden Host: DNS-rebinding name, wrong port, bare host on HTTP/1.1, LAN IP.
    const int calls_before = g_api_calls.load();
    expect(get(port, "HTTP/1.1", "Host: evil.example:" + p + "\r\n"), 403, "host_forbidden");
    expect(get(port, "HTTP/1.1", "Host: evil.example\r\n"), 403, "host_forbidden");
    expect(get(port, "HTTP/1.1", "Host: 127.0.0.1:" + std::to_string(port + 1) + "\r\n"), 403, "host_forbidden");
    expect(get(port, "HTTP/1.1", "Host: 127.0.0.1\r\n"), 403, "host_forbidden");
    expect(get(port, "HTTP/1.1", "Host: 192.168.1.50:" + p + "\r\n"), 403, "host_forbidden");
    expect(get(port, "HTTP/1.1", "Host: 127.0.0.1.evil.example:" + p + "\r\n"), 403, "host_forbidden");

    // HTTP/1.1 without Host -> 400; HTTP/1.0 without Host or with a bare loopback Host (spotter) -> allowed.
    expect(get(port, "HTTP/1.1", ""), 400, "bad_request");
    expect(get(port, "HTTP/1.0", ""), 200, nullptr);
    expect(get(port, "HTTP/1.0", "Host: 127.0.0.1\r\n"), 200, nullptr);
    expect(get(port, "HTTP/1.0", "Host: localhost\r\n"), 200, nullptr);
    expect(get(port, "HTTP/1.0", "Host: evil.example\r\n"), 403, "host_forbidden");
    expect(get(port, "HTTP/1.0", "Host: 127.0.0.1:" + std::to_string(port + 1) + "\r\n"), 403, "host_forbidden");

    // Origin.
    const std::string h = "Host: 127.0.0.1:" + p + "\r\n";
    expect(get(port, "HTTP/1.1", h + "Origin: http://127.0.0.1:" + p + "\r\n"), 200, nullptr);
    expect(get(port, "HTTP/1.1", h + "Origin: http://localhost:" + p + "\r\n"), 200, nullptr);
    expect(get(port, "HTTP/1.1", h + "Origin: http://evil.example\r\n"), 403, "origin_forbidden");
    expect(get(port, "HTTP/1.1", h + "Origin: http://127.0.0.1\r\n"), 403, "origin_forbidden");
    expect(get(port, "HTTP/1.1", h + "Origin: https://127.0.0.1:" + p + "\r\n"), 403, "origin_forbidden");
    expect(get(port, "HTTP/1.1", h + "Origin: null\r\n"), 403, "origin_forbidden");

    // Sec-Fetch-Site: cross-site without Origin is rejected; same-origin / absent is fine.
    expect(get(port, "HTTP/1.1", h + "Sec-Fetch-Site: cross-site\r\n"), 403, "origin_forbidden");
    expect(get(port, "HTTP/1.1", h + "Sec-Fetch-Site: same-origin\r\n"), 200, nullptr);

    // Only the six accepted requests after calls_before (three HTTP/1.0, two Origin, one same-origin)
    // reached the API handler; every rejected one was stopped earlier.
    assert(g_api_calls.load() - calls_before == 6);

    // WebSocket: upgrade with the right Host and no/own Origin succeeds; a foreign Origin is refused.
    expect(ws(port, ""), 101, nullptr);
    expect(ws(port, "Origin: http://127.0.0.1:" + p + "\r\n"), 101, nullptr);
    expect(ws(port, "Origin: http://evil.example\r\n"), 403, "origin_forbidden");
    expect(raw_request(port, "GET /ws HTTP/1.1\r\nHost: evil.example:" + p +
                                 "\r\nUpgrade: websocket\r\nConnection: Upgrade\r\n"
                                 "Sec-WebSocket-Key: dGhlIHNhbXBsZSBub25jZQ==\r\nSec-WebSocket-Version: 13\r\n\r\n"),
           403, "host_forbidden");

    server.stop();
    return 0;
}
