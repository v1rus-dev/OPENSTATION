#pragma once

#include <functional>
#include <string>

#include "build_flags.hpp"
#include "core/ports.hpp"

namespace openstation::api {

// M1 authenticator: there is no token store yet (M2a), so it fails closed.
//  - no Authorization header: anonymous_local ONLY when the build allows it (OPENSTATION_ALLOW_ANON_LOOPBACK=1),
//    the route is legacy (not /api/v1/*), the listener is loopback and security.legacyLoopbackAuth == "off";
//    otherwise anonymous (passes only routes that need no scope).
//  - Authorization header present: invalid -> 401 (nothing to verify it against).
// anonymous_local holds every scope and skips step-up (spec §2: all legacy routes stay open "as now" on a dev
// build; step_up applies to presented tokens, which do not exist before M2a).
class NoTokenAuthenticator : public IAuthenticator {
public:
    // anon_compiled defaults to the build flag; tests pass both values. legacy_loopback_auth returns
    // security.legacyLoopbackAuth ("off" = legacy API open on loopback); a null getter never yields anonymous_local.
    explicit NoTokenAuthenticator(std::function<std::string()> legacy_loopback_auth,
                                  bool anon_compiled = OPENSTATION_ALLOW_ANON_LOOPBACK != 0)
        : legacy_loopback_auth_(std::move(legacy_loopback_auth)), anon_compiled_(anon_compiled) {}

    AuthContext authenticate(const HttpRequest& req, const RequestMeta& meta) override;

private:
    std::function<std::string()> legacy_loopback_auth_;
    bool anon_compiled_;
};

// /api/v1/* is never legacy.
bool is_legacy_path(const std::string& path);

}  // namespace openstation::api
