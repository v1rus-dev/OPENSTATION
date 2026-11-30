#include "api/middleware/scope.hpp"

namespace openstation::api {

bool parse_scope_set(const std::string& text, ScopeSet& out) {
    ScopeSet set = scope::kNone;
    size_t pos = 0;
    while (true) {
        const size_t bar = text.find(',', pos);
        const std::string name = text.substr(pos, bar == std::string::npos ? std::string::npos : bar - pos);
        ScopeSet bit;
        if (name == "read") bit = scope::kRead;
        else if (name == "control") bit = scope::kControl;
        else if (name == "config") bit = scope::kConfig;
        else if (name == "admin") bit = scope::kAdmin;
        else if (name == "internal") bit = scope::kInternal;
        else if (name == "spotter") bit = scope::kSpotter;
        else return false;
        set |= bit;
        if (bar == std::string::npos) break;
        pos = bar + 1;
    }
    out = set;
    return true;
}

Decision check_scope(const AuthContext& ctx, ScopeSet required) {
    if (required == scope::kNone) return {};
    if (ctx.kind == AuthContext::Kind::anonymous || ctx.kind == AuthContext::Kind::invalid) {
        return Decision::reject(401, "unauthorized");
    }
    if ((ctx.scopes & required) == 0) return Decision::reject(403, "insufficient_scope");
    return {};
}

}  // namespace openstation::api
