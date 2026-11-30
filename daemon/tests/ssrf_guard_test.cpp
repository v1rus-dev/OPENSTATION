#include "net/http_client.hpp"
#include "net/ssrf_guard.hpp"

#include <arpa/inet.h>
#include <atomic>
#include <cassert>
#include <cstdio>
#include <map>
#include <netinet/in.h>
#include <string>
#include <sys/socket.h>
#include <thread>
#include <unistd.h>
#include <vector>

// http_client.cpp references ensure_sntp_time (tls_ws_client.cpp); stubbed as in plugin_manager_test.
namespace openstation { bool ensure_sntp_time(int) { return false; } }

using namespace openstation;
using namespace openstation::ssrf;

namespace {

IpAddr ip4(const char* s) {
    IpAddr a;
    assert(parse_ip_literal(s, a));
    return a;
}

class FakeEnv final : public Environment {
public:
    std::map<std::string, std::vector<IpAddr>> dns;
    std::vector<IpAddr> station;
    std::string exempt;
    mutable int lookups = 0;
    bool resolve(const std::string& host, std::vector<IpAddr>& out) const override {
        ++lookups;
        auto it = dns.find(host);
        if (it == dns.end()) return false;
        out = it->second;
        return true;
    }
    std::vector<IpAddr> station_addresses() const override { return station; }
    bool exempt_for_test(const std::string& host) const override { return !exempt.empty() && host == exempt; }
};

bool forbidden_host(const FakeEnv& env, const char* host) {
    std::vector<IpAddr> out;
    std::string err;
    bool ok = resolve_checked(host, env, out, err);
    if (!ok) assert(err == kForbiddenError || err == "DNS failed");
    return !ok && err == kForbiddenError;
}

// One-shot loopback HTTP server: answers every connection with `reply`, counts connections.
struct Server {
    int fd = -1;
    int port = 0;
    std::atomic<int> hits{0};
    std::atomic<bool> stop{false};
    std::string reply;
    std::thread th;

    void start(std::string r) {
        reply = std::move(r);
        fd = socket(AF_INET, SOCK_STREAM, 0);
        int one = 1;
        setsockopt(fd, SOL_SOCKET, SO_REUSEADDR, &one, sizeof(one));
        sockaddr_in a {};
        a.sin_family = AF_INET;
        a.sin_addr.s_addr = htonl(INADDR_LOOPBACK);
        a.sin_port = 0;
        assert(bind(fd, reinterpret_cast<sockaddr*>(&a), sizeof(a)) == 0);
        socklen_t l = sizeof(a);
        getsockname(fd, reinterpret_cast<sockaddr*>(&a), &l);
        port = ntohs(a.sin_port);
        assert(listen(fd, 4) == 0);
        th = std::thread([this] {
            while (!stop) {
                sockaddr_in c {};
                socklen_t cl = sizeof(c);
                int s = accept(fd, reinterpret_cast<sockaddr*>(&c), &cl);
                if (s < 0) break;
                if (stop) { close(s); break; }
                ++hits;
                char buf[2048];
                (void)!read(s, buf, sizeof(buf));
                (void)!write(s, reply.data(), reply.size());
                close(s);
            }
        });
    }
    void finish() {
        stop = true;
        int s = socket(AF_INET, SOCK_STREAM, 0);
        sockaddr_in a {};
        a.sin_family = AF_INET;
        a.sin_addr.s_addr = htonl(INADDR_LOOPBACK);
        a.sin_port = htons(static_cast<uint16_t>(port));
        connect(s, reinterpret_cast<sockaddr*>(&a), sizeof(a));
        close(s);
        th.join();
        close(fd);
    }
};

} // namespace

int main() {
    FakeEnv env;
    env.station = {ip4("192.168.1.10"), ip4("fd00::5")};
    env.dns["public.example"] = {ip4("93.184.216.34")};
    env.dns["lan-nas.local"] = {ip4("192.168.1.50")};
    env.dns["mixed.example"] = {ip4("93.184.216.34"), ip4("127.0.0.1")};
    env.dns["self.example"] = {ip4("192.168.1.10")};

    // Forbidden forms (no DNS involved for literals).
    const char* forbidden[] = {
        "127.0.0.1", "127.1.2.3", "0.0.0.0", "0.1.2.3", "169.254.169.254", "169.254.0.1",
        "::ffff:127.0.0.1", "::ffff:7f00:1", "::ffff:169.254.1.1", "::ffff:192.168.1.10",
        "2130706433", "0177.0.0.1", "0x7f.1", "0x7f.0.0.1", "127.1",
        "localhost", "localhost.", "foo.localhost", "LOCALHOST", "a.b.Localhost.",
        "::1", "[::1]", "fe80::1%eth0", "fe80::1", "febf::1", "::", "[fe80::1%25eth0]x",
        "192.168.1.10", "fd00::5", "::ffff:192.168.1.10", "64:ff9b::7f00:1",
    };
    for (const char* h : forbidden) {
        // "[fe80::1%25eth0]x" is not a valid literal and not a resolvable name: must not be allowed either.
        std::vector<IpAddr> out;
        std::string err;
        bool ok = resolve_checked(h, env, out, err);
        if (ok) { std::fprintf(stderr, "allowed but should be forbidden: %s\n", h); return 1; }
    }
    // The ones that must report destination_forbidden specifically.
    for (const char* h : {"127.0.0.1", "2130706433", "0177.0.0.1", "0x7f.1", "localhost.", "::1",
                          "fe80::1%eth0", "::ffff:127.0.0.1", "192.168.1.10", "mixed.example"}) {
        assert(forbidden_host(env, h));
    }
    // Static (no-DNS) check used on redirect hops.
    assert(is_forbidden_host_static("127.0.0.1", env));
    assert(is_forbidden_host_static("localhost.", env));
    assert(!is_forbidden_host_static("public.example", env));

    // Allowed: public, LAN of other hosts, names resolving to them.
    for (const char* h : {"93.184.216.34", "192.168.1.50", "10.0.0.7", "172.16.5.5", "public.example",
                          "lan-nas.local", "2001:4860:4860::8888", "fd00::6"}) {
        std::vector<IpAddr> out;
        std::string err;
        if (!resolve_checked(h, env, out, err)) { std::fprintf(stderr, "forbidden but should be allowed: %s (%s)\n", h, err.c_str()); return 1; }
    }
    // Name resolving to the station's own address is forbidden.
    assert(forbidden_host(env, "self.example"));

    // DNS rebinding: first answer public, next answer 127.0.0.1. The address vetted by
    // resolve_checked is the one that is connected to; a later lookup is never consulted.
    {
        struct Rebind final : Environment {
            mutable int n = 0;
            bool resolve(const std::string&, std::vector<IpAddr>& out) const override {
                out = {n++ == 0 ? ip4("93.184.216.34") : ip4("127.0.0.1")};
                return true;
            }
            std::vector<IpAddr> station_addresses() const override { return {}; }
        } rb;
        std::vector<IpAddr> out;
        std::string err;
        assert(resolve_checked("rebind.example", rb, out, err));   // first answer: public
        assert(!out.front().v6 && out.front().b[0] == 93);
        assert(!resolve_checked("rebind.example", rb, out, err));  // would-be second answer: loopback
        assert(err == kForbiddenError);
    }

    // http_perform with the flag: loopback destinations are refused without a connection.
    {
        Server srv;
        srv.start("HTTP/1.1 200 OK\r\nContent-Length: 2\r\nConnection: close\r\n\r\nhi");
        set_environment_for_test(&env);
        HttpClientRequest req;
        req.url = "http://127.0.0.1:" + std::to_string(srv.port) + "/";
        req.forbid_local_destinations = true;
        HttpClientResponse r = http_perform(req);
        assert(!r.ok && r.error == kForbiddenError);
        assert(srv.hits == 0);

        // Same URL without the flag (OTA/weather/plugins path) is untouched.
        req.forbid_local_destinations = false;
        r = http_perform(req);
        assert(r.ok && r.body == "hi");
        assert(srv.hits == 1);
        set_environment_for_test(nullptr);
        srv.finish();
    }

    // Redirect to 127.0.0.1: the first hop (exempted fixture host) is served, the target is
    // refused and never contacted.
    {
        Server target;
        target.start("HTTP/1.1 200 OK\r\nContent-Length: 6\r\nConnection: close\r\n\r\nsecret");
        Server redir;
        redir.start("HTTP/1.1 302 Found\r\nLocation: http://127.0.0.1:" + std::to_string(target.port) +
                    "/secret\r\nContent-Length: 0\r\nConnection: close\r\n\r\n");
        FakeEnv e2;
        e2.exempt = "redirector.test";
        e2.dns["redirector.test"] = {ip4("127.0.0.1")};
        set_environment_for_test(&e2);
        HttpClientRequest req;
        req.url = "http://redirector.test:" + std::to_string(redir.port) + "/";
        req.forbid_local_destinations = true;
        HttpClientResponse r = http_perform(req);
        assert(redir.hits == 1);
        assert(!r.ok && r.error == kForbiddenError);
        assert(target.hits == 0);

        // Same chain without the flag follows the redirect (proves the refusal came from the guard).
        req.forbid_local_destinations = false;
        req.url = "http://127.0.0.1:" + std::to_string(redir.port) + "/";
        r = http_perform(req);
        assert(r.ok && r.body == "secret");
        assert(target.hits == 1);
        set_environment_for_test(nullptr);
        redir.finish();
        target.finish();
    }

    std::puts("ssrf_guard_test OK");
    return 0;
}
