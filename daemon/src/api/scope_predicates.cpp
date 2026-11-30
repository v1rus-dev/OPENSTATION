#include "api/scope_predicates.hpp"

#include <set>

#include "utils/json_min.hpp"

namespace openstation::api {

namespace {

// Whole sections that are admin: any member present (the handler's from_json reads these sections as objects).
const std::set<std::string> kAdminSections = {"ota", "network", "security", "mqtt", "homeAssistant"};

// DaemonConfig::from_json also accepts the network.* keys flat at the top level (legacy shape); they are admin too.
const std::set<std::string> kAdminFlatKeys = {"wifiAdbEnabled", "wifiAdbPort", "wifiPowerSaveOff"};

// Admin keys inside otherwise config-level sections.
bool is_admin_member(const std::string& section, const std::string& key) {
    if (section == "assistant") return key == "agentMode" || key == "geminiApiKey" || key == "geminiProxyHost";
    if (section == "wyoming") return key == "enabled";
    return false;
}

bool parse_object(const std::string& body, json::Value& out) {
    return json::Parser::parse(body, out) && out.is_obj();
}

}  // namespace

ConfigKeysDecision config_keys(const std::string& body) {
    const ConfigKeysDecision admin{scope::kAdmin, true};
    const ConfigKeysDecision config{scope::kConfig, false};
    json::Value v;
    if (!parse_object(body, v)) return admin;
    for (const auto& [section, val] : v.obj_val) {
        if (kAdminFlatKeys.count(section)) return admin;
        if (kAdminSections.count(section)) {
            // An empty section object changes nothing; anything else (including a non-object) is admin.
            if (!(val.is_obj() && val.obj_val.empty())) return admin;
            continue;
        }
        if (val.is_obj()) {
            for (const auto& member : val.obj_val) {
                if (is_admin_member(section, member.first)) return admin;
            }
        }
    }
    return config;
}

bool ota_check_repo(const std::string& body) {
    if (body.empty()) return false;
    json::Value v;
    if (!parse_object(body, v)) return true;
    return v.get("repo") != nullptr || v.get("branch") != nullptr;
}

bool receivers_install(const std::string& body) {
    json::Value v;
    if (!parse_object(body, v)) return true;
    const auto* a = v.get("action");
    return a && a->is_str() && a->as_str() == "install";
}

ScopePredicateFn find_scope_predicate(const std::string& name) {
    if (name == "config_keys") {
        // Phase 1 (no body yet): the floor, config OR admin (a token for either may still be right once the keys
        // are known). Phase 3: the decision by the actual keys.
        return [](const std::string& body, bool ready) -> ScopeSet {
            return ready ? config_keys(body).scope : (scope::kConfig | scope::kAdmin);
        };
    }
    return nullptr;
}

StepUpPredicateFn find_step_up_predicate(const std::string& name) {
    if (name == "config_keys") {
        return [](const std::string& body, bool ready) { return ready && config_keys(body).step_up; };
    }
    if (name == "ota_check_repo") {
        return [](const std::string& body, bool ready) { return ready && ota_check_repo(body); };
    }
    if (name == "receivers_install") {
        return [](const std::string& body, bool ready) { return ready && receivers_install(body); };
    }
    return nullptr;
}

}  // namespace openstation::api
