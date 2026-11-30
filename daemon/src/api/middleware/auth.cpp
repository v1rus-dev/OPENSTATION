#include "api/middleware/auth.hpp"

namespace openstation::api {

bool is_legacy_path(const std::string& path) {
    return !(path == "/api/v1" || path.rfind("/api/v1/", 0) == 0);
}

AuthContext NoTokenAuthenticator::authenticate(const HttpRequest& req, const RequestMeta& meta) {
    AuthContext ctx;
    if (!meta.authorization.empty()) {
        ctx.kind = AuthContext::Kind::invalid;  // no token store in M1: fail closed
        return ctx;
    }
    if (anon_compiled_ && is_legacy_path(req.path) && meta.listener == Listener::loopback && legacy_loopback_auth_ &&
        legacy_loopback_auth_() == "off") {
        ctx.kind = AuthContext::Kind::anonymous_local;
        ctx.scopes = scope::kAll;
        return ctx;
    }
    ctx.kind = AuthContext::Kind::anonymous;
    return ctx;
}

}  // namespace openstation::api
