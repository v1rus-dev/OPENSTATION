#pragma once

#include <string>

#include "api/route_context.hpp"

namespace openstation::api {

// Policy scope string -> required set: "read", "control,spotter" (any-of). false on an unknown name.
// `predicate:<name>` is not handled here (see scope_predicates.hpp).
bool parse_scope_set(const std::string& text, ScopeSet& out);

// Coarse/fine scope check: kNone = public. anonymous/invalid contexts hold no scopes; the caller maps
// "no credentials on a protected route" to 401 and "credentials without the scope" to 403 insufficient_scope.
Decision check_scope(const AuthContext& ctx, ScopeSet required);

}  // namespace openstation::api
