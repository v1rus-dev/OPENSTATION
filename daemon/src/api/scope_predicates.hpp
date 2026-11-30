#pragma once

// Body-dependent scope / step-up decisions named by `predicate:<name>` in legacy-route-policy.json.
// Pure functions over the request body (parsed with utils/json_min.hpp, the parser the handlers use).

#include <string>

#include "api/route_context.hpp"

namespace openstation::api {

struct ConfigKeysDecision {
    ScopeSet scope;  // admin when any admin key is present, else config
    bool step_up;    // true exactly when scope is admin
};

// POST /api/config. Admin keys (spec §5): ota.*, network.* (also the flat legacy wifiAdbEnabled|wifiAdbPort|wifiPowerSaveOff), security.*, mqtt.*, homeAssistant.*,
// assistant.agentMode|geminiApiKey|geminiProxyHost, wyoming.enabled. An unparsable or non-object body is
// treated as admin (fail closed): the handler would answer 400 anyway, but the decision must not depend on that.
ConfigKeysDecision config_keys(const std::string& body);

// POST /api/ota/check: step-up when the body names `repo` or `branch` (any type); plain check/autoCheck is not.
// Empty body = plain check. Unparsable non-empty body -> step-up (fail closed).
bool ota_check_repo(const std::string& body);

// POST /api/music/receivers: step-up when action == "install". Unparsable body -> step-up (fail closed).
bool receivers_install(const std::string& body);

// Lookup by the name used in the policy (`predicate:<name>`); null when unknown.
// scope predicates give the required scope; step-up predicates give needs_step_up.
using ScopePredicateFn = ScopeSet (*)(const std::string& body, bool body_ready);
using StepUpPredicateFn = bool (*)(const std::string& body, bool body_ready);
ScopePredicateFn find_scope_predicate(const std::string& name);
StepUpPredicateFn find_step_up_predicate(const std::string& name);

}  // namespace openstation::api
