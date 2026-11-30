#pragma once

// Value types shared by the router, the middleware chain and the ports (core/ports.hpp).
// Header-only and host-buildable: no hw/* and no main.cpp symbols.

#include <cstdint>
#include <string>

#include "web/http_ws_server.hpp"

namespace openstation::api {

// A token carries a set of scopes; a route requires "any of" a set (e.g. assistant/trigger: control,spotter).
// An empty required set (kNone) is an explicit "no authentication needed" (e.g. /api/v1/info).
using ScopeSet = uint32_t;
namespace scope {
constexpr ScopeSet kNone = 0;
constexpr ScopeSet kRead = 1u << 0;
constexpr ScopeSet kControl = 1u << 1;
constexpr ScopeSet kConfig = 1u << 2;
constexpr ScopeSet kAdmin = 1u << 3;
constexpr ScopeSet kInternal = 1u << 4;
constexpr ScopeSet kSpotter = 1u << 5;
constexpr ScopeSet kAll = kRead | kControl | kConfig | kAdmin | kInternal | kSpotter;
}  // namespace scope

enum class Listener { loopback, tls };

// What the server knows about a request beyond HttpRequest; filled by HttpWsServer (T-4).
struct RequestMeta {
    Listener listener = Listener::loopback;
    int listen_port = 0;
    std::string peer_ip;
    bool http10 = false;
    std::string sec_fetch_site;
    std::string authorization;  // raw header value, empty if absent
    // false while only the headers are known (phase 1); predicates that look at the body then give
    // their static floor. true once HttpRequest::body is complete (phase 3).
    bool body_ready = false;
};

struct AuthContext {
    // invalid: credentials were presented but not accepted -> 401 (fail closed).
    enum class Kind { anonymous, anonymous_local, token, invalid };
    Kind kind = Kind::anonymous;
    ScopeSet scopes = scope::kNone;
    std::string client_id;
};

// Outcome of a chain step: status 0 = continue, otherwise the response to send (and close the connection
// when it is given before the body was read, see HttpWsServer).
struct Decision {
    int status = 0;
    std::string code;  // legacy {"error":"<code>"}
    std::string confirm_id;      // 428
    int expires_in_sec = 0;      // 428
    int retry_after_sec = 0;     // 429
    bool ok() const { return status == 0; }
    static Decision reject(int status, std::string code) {
        Decision d;
        d.status = status;
        d.code = std::move(code);
        return d;
    }
    // Legacy error body; 428 also carries the confirmation id (v1 envelope: M2a/T-9).
    std::string legacy_json() const;
};

struct AuditEvent {
    std::string method;
    std::string path;
    std::string route_id;  // empty when no route matched
    AuthContext::Kind auth_kind = AuthContext::Kind::anonymous;
    std::string client_id;
    int status = 0;        // final or rejecting status
    std::string code;      // rejection code, empty on success
};

}  // namespace openstation::api
