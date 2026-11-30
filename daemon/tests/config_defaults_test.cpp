// Defaults and JSON round-trip of the M0 security/ui config sections and agentMode (AC-3).
#include "config.hpp"
#include "security/audit_log.hpp"
#include "security/secrets_store.hpp"

#include <cassert>
#include <cstdio>
#include <string>
#include <unistd.h>

using namespace openstation;

int main() {
    audit_set_path("/dev/null");

    DaemonConfig d;
    assert(d.assistant.agent_mode == false);
    assert(d.security.migrations.empty());
    assert(d.security.rc_local_migration_attempts == 0);
    assert(d.security.legacy_loopback_auth == "off");
    assert(d.ui.last_run_version.empty());
    assert(d.wyoming.enabled == false);            // AC-5: opt-in
    assert(d.network.wifi_adb_enabled == false);   // AC-4: opt-in
    // The default is independent of the JSON round-trip: an empty config object keeps it off.
    {
        json::Value empty;
        assert(json::Parser::parse("{}", empty));
        DaemonConfig e;
        e.from_json(empty);
        assert(e.wyoming.enabled == false);
    }
    assert(d.ui.security_notice_shown == false);
    assert(d.ui.upgrade_notice_armed == false);
    assert(d.ota.repo == "v1rus-dev/OPENSTATION");  // AC-7: fork by default
    // The new default prompt must not advertise root access or shell_exec.
    assert(d.assistant.system_prompt.find("root") == std::string::npos);
    assert(d.assistant.system_prompt.find("shell_exec") == std::string::npos);

    // Round-trip through JSON text.
    DaemonConfig a;
    a.assistant.agent_mode = true;
    a.security.migrations = {"agent_mode_reset_v1", "system_prompt_default_v1"};
    a.security.legacy_loopback_auth = "on";
    a.security.rc_local_migration_attempts = 2;
    a.ui.last_run_version = "1.6.47";
    a.ui.security_notice_shown = true;
    a.ui.upgrade_notice_armed = true;
    a.ui.wyoming_disabled_by_migration = true;
    const json::Value j = a.to_json();
    assert(j.get("security") && j.get("security")->get("migrations")->arr_val.size() == 2);
    assert(j.get("ui")->get("lastRunVersion")->as_str() == "1.6.47");
    json::Value parsed;
    assert(json::Parser::parse(j.dump(2), parsed));
    DaemonConfig b;
    b.from_json(parsed);
    assert(b.assistant.agent_mode == true);
    assert(b.security.migrations == a.security.migrations);
    assert(b.security.legacy_loopback_auth == "on");
    assert(j.get("security")->get("rcLocalMigrationAttempts")->as_int() == 2);
    assert(b.security.rc_local_migration_attempts == 2);
    assert(b.ui.last_run_version == "1.6.47");
    assert(b.ui.security_notice_shown == true && b.ui.upgrade_notice_armed == true);
    assert(j.get("ui")->get("wyomingDisabledByMigration")->as_bool() == true);
    assert(b.ui.wyoming_disabled_by_migration == true);
    assert(DaemonConfig().ui.wyoming_disabled_by_migration == false);

    // Old config without the sections: defaults are kept, agentMode as stored.
    json::Value old = json::Value::make_obj();
    old["assistant"]["agentMode"] = json::Value::make_bool(true);
    DaemonConfig c;
    c.from_json(old);
    assert(c.assistant.agent_mode == true);
    assert(c.security.migrations.empty() && c.ui.last_run_version.empty());

    // Missing agentMode key keeps the (new) default false.
    DaemonConfig e;
    e.from_json(json::Value::make_obj());
    assert(e.assistant.agent_mode == false);

    // save()/load() persistence.
    char tmpl[] = "/tmp/config_defaults_XXXXXX";
    int fd = mkstemp(tmpl);
    assert(fd >= 0);
    close(fd);
    DaemonConfig s;
    s.path = tmpl;
    s.security.migrations = {"x_v1"};
    s.ui.last_run_version = "1.6.5";
    assert(s.save());
    DaemonConfig l;
    l.path = tmpl;
    assert(l.load());
    assert(l.security.migrations.size() == 1 && l.security.migrations[0] == "x_v1");
    assert(l.ui.last_run_version == "1.6.5");
    unlink(tmpl);

    // Secrets file: round-trip, 0600, existence signal (full coverage in secrets_store_test).
    char st[] = "/tmp/secrets_store_XXXXXX";
    fd = mkstemp(st);
    assert(fd >= 0);
    close(fd);
    unlink(st);
    assert(!secrets_file_exists(st));
    Secrets none;
    assert(secrets_read(st, none) == SecretsFileState::Absent);
    Secrets sv;
    sv.gemini_api_key = "k\"1\n";
    assert(save_atomic(st, secrets_serialize(sv)).ok());
    assert(secrets_file_exists(st));
    Secrets again;
    assert(secrets_read(st, again) == SecretsFileState::Valid && again.gemini_api_key == "k\"1\n");
    unlink(st);

    // Audit log: one JSON line per event, 0600.
    char au[] = "/tmp/audit_log_XXXXXX";
    fd = mkstemp(au);
    assert(fd >= 0);
    close(fd);
    audit_set_path(au);
    assert(audit_append("e1", {{"k", "a\nb"}}));
    assert(audit_append("e2"));
    FILE* fp = fopen(au, "rb");
    assert(fp);
    char buf[512] = {0};
    size_t n = fread(buf, 1, sizeof(buf) - 1, fp);
    fclose(fp);
    std::string content(buf, n);
    size_t lines = 0;
    for (char ch : content) lines += ch == '\n';
    assert(lines == 2);
    assert(content.find("\"event\":\"e1\"") != std::string::npos);
    assert(content.find("a\\nb") != std::string::npos);
    unlink(au);
    return 0;
}
