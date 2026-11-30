// Body-dependent scope / step-up predicates (config_keys, ota_check_repo, receivers_install).
#include <cassert>
#include <cstdio>

#include "api/scope_predicates.hpp"

using namespace openstation::api;

namespace {
int g_fail = 0;
void check(bool ok, const char* what, const std::string& body) {
    if (!ok) {
        std::fprintf(stderr, "scope_predicates_test FAIL: %s  body=%s\n", what, body.c_str());
        ++g_fail;
    }
}
void admin(const std::string& body) {
    const auto d = config_keys(body);
    check(d.scope == scope::kAdmin && d.step_up, "admin+step-up", body);
}
void config(const std::string& body) {
    const auto d = config_keys(body);
    check(d.scope == scope::kConfig && !d.step_up, "config, no step-up", body);
}
}  // namespace

int main() {
    // Admin sections (any member) and admin members of config-level sections (spec §5).
    admin(R"({"ota":{"repo":"x/y"}})");
    admin(R"({"ota":{"autoCheck":true}})");
    admin(R"({"network":{"wifiAdbEnabled":true}})");
    admin(R"({"security":{"legacyLoopbackAuth":"off"}})");
    admin(R"({"mqtt":{"host":"h"}})");
    admin(R"({"homeAssistant":{"url":"u"}})");
    admin(R"({"assistant":{"agentMode":true}})");
    admin(R"({"assistant":{"geminiApiKey":"k"}})");
    admin(R"({"assistant":{"geminiProxyHost":"p"}})");
    admin(R"({"wyoming":{"enabled":true}})");
    // Legacy flat network.* keys (DaemonConfig::from_json reads them at the top level).
    admin(R"({"wifiAdbEnabled":true})");
    admin(R"({"wifiAdbPort":5555})");
    admin(R"({"wifiPowerSaveOff":true})");
    // One admin key among config keys makes the whole request admin.
    admin(R"({"audio":{"volume":5},"ota":{"repo":"r"}})");
    admin(R"({"assistant":{"name":"n","agentMode":false}})");
    // A non-object admin section is not ignored.
    admin(R"({"ota":"x"})");
    admin(R"({"security":null})");
    // Config-level keys.
    config(R"({"audio":{"volume":5}})");
    config(R"({"assistant":{"name":"Computer"}})");
    config(R"({"wyoming":{"port":10300}})");
    config(R"({"ui":{"theme":"dark"},"ledRing":{"mode":"off"},"webPort":8080})");
    config(R"({"location":{"city":"Berlin"}})");
    // Nested objects: only the section / member level matters.
    config(R"({"audio":{"eq":{"ota":{"repo":"x"}}}})");
    config(R"({"ota":{}})");
    config("{}");
    // Empty / unparsable / non-object body fails closed.
    admin("");
    admin("not json");
    admin("[1,2]");
    admin(R"({"audio":)");

    // ota_check_repo: repo or branch (any type) -> step-up; a plain check is not.
    check(!ota_check_repo(""), "empty body = plain check", "");
    check(!ota_check_repo("{}"), "plain", "{}");
    check(!ota_check_repo(R"({"autoCheck":true,"syncBootanimation":false})"), "flags only", "");
    check(ota_check_repo(R"({"repo":"a/b"})"), "repo", "");
    check(ota_check_repo(R"({"branch":"dev"})"), "branch", "");
    check(ota_check_repo(R"({"repo":5})"), "repo non-string", "");
    check(ota_check_repo("garbage"), "unparsable fails closed", "garbage");

    // receivers_install: action == install.
    check(receivers_install(R"({"id":"x","action":"install"})"), "install", "");
    check(!receivers_install(R"({"id":"x","action":"start"})"), "start", "");
    check(!receivers_install(R"({"id":"x"})"), "no action", "");
    check(!receivers_install(R"({"action":5})"), "non-string action", "");
    check(receivers_install(""), "empty fails closed", "");

    // Registry: phase 1 (no body) gives the static floor / no step-up; unknown names are null.
    auto sp = find_scope_predicate("config_keys");
    assert(sp);
    check(sp(R"({"ota":{"repo":"r"}})", false) == (scope::kConfig | scope::kAdmin), "phase 1 floor", "");
    check(sp(R"({"ota":{"repo":"r"}})", true) == scope::kAdmin, "phase 3 decision", "");
    check(sp(R"({"audio":{"volume":1}})", true) == scope::kConfig, "phase 3 config", "");
    for (const char* n : {"config_keys", "ota_check_repo", "receivers_install"}) {
        auto su = find_step_up_predicate(n);
        assert(su);
        check(!su(R"({"repo":"r","action":"install","ota":{"repo":"r"}})", false), "phase 1: no step-up", n);
    }
    check(find_step_up_predicate("config_keys")(R"({"ota":{"repo":"r"}})", true), "config_keys step-up", "");
    check(find_step_up_predicate("ota_check_repo")(R"({"repo":"r"})", true), "ota step-up", "");
    check(find_step_up_predicate("receivers_install")(R"({"action":"install"})", true), "receivers step-up", "");
    assert(!find_scope_predicate("nope") && !find_step_up_predicate("nope"));
    return g_fail == 0 ? 0 : 1;
}
