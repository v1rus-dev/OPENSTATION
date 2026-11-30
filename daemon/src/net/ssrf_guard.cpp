#include "net/ssrf_guard.hpp"

#include <algorithm>
#include <arpa/inet.h>
#include <atomic>
#include <cctype>
#include <cstring>
#include <ifaddrs.h>
#include <netdb.h>
#include <netinet/in.h>
#include <sys/socket.h>

namespace openstation::ssrf {

namespace {

IpAddr v4(uint32_t host_order) {
    IpAddr a;
    a.b[0] = static_cast<uint8_t>(host_order >> 24);
    a.b[1] = static_cast<uint8_t>(host_order >> 16);
    a.b[2] = static_cast<uint8_t>(host_order >> 8);
    a.b[3] = static_cast<uint8_t>(host_order);
    return a;
}

// Returns the IPv4 embedded in ::ffff:a.b.c.d / 64:ff9b::a.b.c.d, if any.
bool embedded_v4(const IpAddr& ip, IpAddr& out) {
    static const uint8_t kMapped[12] = {0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0xff, 0xff};
    static const uint8_t kNat64[12] = {0, 0x64, 0xff, 0x9b, 0, 0, 0, 0, 0, 0, 0, 0};
    if (std::memcmp(ip.b, kMapped, 12) == 0 || std::memcmp(ip.b, kNat64, 12) == 0) {
        out = IpAddr{};
        std::memcpy(out.b, ip.b + 12, 4);
        return true;
    }
    return false;
}

bool same_addr(const IpAddr& a, const IpAddr& b) {
    if (a.v6 != b.v6) return false;
    return std::memcmp(a.b, b.b, a.v6 ? 16 : 4) == 0;
}

class SystemEnvironment final : public Environment {
public:
    bool resolve(const std::string& host, std::vector<IpAddr>& out) const override {
        struct addrinfo hints {};
        hints.ai_family = AF_UNSPEC;
        hints.ai_socktype = SOCK_STREAM;
        struct addrinfo* res = nullptr;
        if (getaddrinfo(host.c_str(), nullptr, &hints, &res) != 0 || !res) return false;
        for (struct addrinfo* p = res; p; p = p->ai_next) {
            IpAddr a;
            if (p->ai_family == AF_INET) {
                a.v6 = false;
                std::memcpy(a.b, &reinterpret_cast<sockaddr_in*>(p->ai_addr)->sin_addr, 4);
            } else if (p->ai_family == AF_INET6) {
                a.v6 = true;
                std::memcpy(a.b, &reinterpret_cast<sockaddr_in6*>(p->ai_addr)->sin6_addr, 16);
            } else {
                continue;
            }
            out.push_back(a);
        }
        freeaddrinfo(res);
        return !out.empty();
    }

    std::vector<IpAddr> station_addresses() const override {
        std::vector<IpAddr> out;
        struct ifaddrs* ifa = nullptr;
        if (getifaddrs(&ifa) != 0) return out;
        for (struct ifaddrs* p = ifa; p; p = p->ifa_next) {
            if (!p->ifa_addr) continue;
            IpAddr a;
            if (p->ifa_addr->sa_family == AF_INET) {
                a.v6 = false;
                std::memcpy(a.b, &reinterpret_cast<sockaddr_in*>(p->ifa_addr)->sin_addr, 4);
            } else if (p->ifa_addr->sa_family == AF_INET6) {
                a.v6 = true;
                std::memcpy(a.b, &reinterpret_cast<sockaddr_in6*>(p->ifa_addr)->sin6_addr, 16);
            } else {
                continue;
            }
            out.push_back(a);
        }
        freeifaddrs(ifa);
        return out;
    }
};

std::atomic<const Environment*> g_env_override{nullptr};

} // namespace

const Environment& system_environment() {
    static const SystemEnvironment env;
    return env;
}

void set_environment_for_test(const Environment* env) { g_env_override.store(env); }

const Environment& active_environment() {
    const Environment* e = g_env_override.load();
    return e ? *e : system_environment();
}

bool parse_ip_literal(const std::string& host_in, IpAddr& out) {
    std::string h = host_in;
    if (h.size() >= 2 && h.front() == '[' && h.back() == ']') h = h.substr(1, h.size() - 2);
    size_t zone = h.find('%');
    if (zone != std::string::npos) h.resize(zone);
    if (h.empty()) return false;
    if (h.find(':') != std::string::npos) {
        struct in6_addr a6;
        if (inet_pton(AF_INET6, h.c_str(), &a6) != 1) return false;
        out = IpAddr{};
        out.v6 = true;
        std::memcpy(out.b, &a6, 16);
        return true;
    }
    // inet_aton accepts the legacy forms (2130706433, 0177.0.0.1, 0x7f.1) that resolvers
    // may also accept, so they must be classified here rather than trusted to getaddrinfo.
    struct in_addr a4;
    if (inet_aton(h.c_str(), &a4) == 0) return false;
    out = v4(ntohl(a4.s_addr));
    return true;
}

bool is_forbidden_hostname(const std::string& host_in) {
    std::string h = host_in;
    while (!h.empty() && h.back() == '.') h.pop_back();
    std::transform(h.begin(), h.end(), h.begin(),
                   [](unsigned char c) { return static_cast<char>(std::tolower(c)); });
    if (h == "localhost") return true;
    static const std::string kSuffix = ".localhost";
    return h.size() > kSuffix.size() &&
           h.compare(h.size() - kSuffix.size(), kSuffix.size(), kSuffix) == 0;
}

bool is_forbidden_address(const IpAddr& ip_in, const std::vector<IpAddr>& station) {
    IpAddr ip = ip_in;
    IpAddr inner;
    if (ip.v6 && embedded_v4(ip, inner)) ip = inner;

    if (!ip.v6) {
        if (ip.b[0] == 127 || ip.b[0] == 0) return true;
        if (ip.b[0] == 169 && ip.b[1] == 254) return true;
    } else {
        static const uint8_t kZero[16] = {};
        if (std::memcmp(ip.b, kZero, 16) == 0) return true;          // ::
        if (std::memcmp(ip.b, kZero, 15) == 0 && ip.b[15] == 1) return true; // ::1
        if (ip.b[0] == 0xfe && (ip.b[1] & 0xc0) == 0x80) return true; // fe80::/10
    }
    for (const IpAddr& s : station) {
        IpAddr sn = s;
        if (sn.v6 && embedded_v4(sn, inner)) sn = inner;
        if (same_addr(ip, sn)) return true;
    }
    return false;
}

bool is_forbidden_host_static(const std::string& host, const Environment& env) {
    if (env.exempt_for_test(host)) return false;
    if (is_forbidden_hostname(host)) return true;
    IpAddr ip;
    if (!parse_ip_literal(host, ip)) return false;
    return is_forbidden_address(ip, env.station_addresses());
}

bool resolve_checked(const std::string& host, const Environment& env,
                     std::vector<IpAddr>& out, std::string& err) {
    out.clear();
    const bool exempt = env.exempt_for_test(host);
    if (!exempt && is_forbidden_hostname(host)) {
        err = kForbiddenError;
        return false;
    }
    IpAddr lit;
    if (parse_ip_literal(host, lit)) {
        out.push_back(lit);
    } else if (!env.resolve(host, out) || out.empty()) {
        err = "DNS failed";
        return false;
    }
    const std::vector<IpAddr> station = env.station_addresses();
    // Fail closed: one forbidden answer rejects the whole name, so a mixed A record set cannot
    // steer the connect loop to a forbidden address.
    for (const IpAddr& a : out) {
        if (!exempt && is_forbidden_address(a, station)) {
            out.clear();
            err = kForbiddenError;
            return false;
        }
    }
    return true;
}

} // namespace openstation::ssrf
