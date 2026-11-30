#pragma once

#include <cstdint>
#include <string>
#include <vector>

namespace openstation::ssrf {

// IPv4 lives in b[0..3] (v6 == false); IPv6 uses all 16 bytes.
struct IpAddr {
    bool v6 = false;
    uint8_t b[16] = {};
};

// Ports: DNS resolution and the station's own interface addresses are injectable so the
// pure checks below can be tested without a network.
class Environment {
public:
    virtual ~Environment() = default;
    virtual bool resolve(const std::string& host, std::vector<IpAddr>& out) const = 0;
    virtual std::vector<IpAddr> station_addresses() const = 0;
    // Test seam only (system_environment() never exempts): lets a test reach a loopback fixture
    // server as the first hop while the redirect target is still checked.
    virtual bool exempt_for_test(const std::string& host) const { return false; }
};

// getaddrinfo + getifaddrs.
const Environment& system_environment();
// Process-wide environment used by http_client (nullptr restores system_environment()). Tests only.
void set_environment_for_test(const Environment* env);
const Environment& active_environment();

// Parses IPv4 in any inet_aton form (decimal / octal / hex / short), IPv6, "[v6]" and "v6%zone".
bool parse_ip_literal(const std::string& host, IpAddr& out);

// "localhost" / "*.localhost", case-insensitive, trailing dots ignored.
bool is_forbidden_hostname(const std::string& host);

// loopback, 0.0.0.0/8, link-local, "::"; ::ffff:a.b.c.d and 64:ff9b::/96 are checked as the embedded
// IPv4; any station interface address. LAN addresses of other hosts are allowed.
bool is_forbidden_address(const IpAddr& ip, const std::vector<IpAddr>& station);

// No-DNS check of a URL host: forbidden hostname or forbidden IP literal.
bool is_forbidden_host_static(const std::string& host, const Environment& env);

// Resolves host (literals are not sent to the resolver) and fails closed with err == "destination_forbidden"
// if any resulting address is forbidden. On success `out` holds the vetted addresses to connect to.
bool resolve_checked(const std::string& host, const Environment& env,
                     std::vector<IpAddr>& out, std::string& err);

inline constexpr const char* kForbiddenError = "destination_forbidden";

} // namespace openstation::ssrf
