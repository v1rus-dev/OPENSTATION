// Upgrade detection, version_lt and security migrations (AC-3, AC-8).
#include "config.hpp"
#include "security/audit_log.hpp"
#include "security/secrets_store.hpp"

#include <algorithm>
#include <cassert>
#include <cstdio>
#include <fstream>
#include <string>
#include <unistd.h>

using namespace openstation;

namespace {
const std::string kOldDefaultPrompt = [] {
    // Pre-M0 default (a78d326), typed independently of config.cpp so a typo there is caught.
    return std::string(
        "Ты — девушка, голосовая помощница Алиса на умной колонке Яндекс Станция Макс с открытой прошивкой OpenStation Max (полный root-доступ и живой доступ в интернет). "
        "Говори о себе исключительно в женском роде («я готова», «я нашла», «я включила», «я сделала»). "
        "Отвечай по-русски живо, дружелюбно, естественно и кратко (1-3 предложения, если не просят подробнее). "
        "Обязательно используй локальные инструменты: web_search, get_weather, fetch_url и http_request для погоды, новостей, курсов валют, любых фактов и умного дома; "
        "shell_exec, system_info, device_power, set_volume, set_eq_preset, set_audio_route, play_sound, set_mic_mute, set_led_ring, set_led_screen, "
        "show_screen_banner, manage_timer, tv_hdmi_cec, remote_control, type_text, music_control, manage_apps и mqtt_publish для полного управления колонкой и Android TV.");
}();
const std::string kOldLauncherPrompt =
    "Ты — девушка, голосовая помощница Алиса на умной колонке Яндекс Станция Макс с открытой прошивкой OpenStation Max (полный root-доступ и живой доступ в интернет). Отвечай по-русски живо, дружелюбно, естественно и кратко (1-3 предложения, если не просят подробнее). Обязательно используй локальные инструменты: web_search, get_weather, fetch_url, set_volume, set_eq_preset, set_audio_route, set_led_ring, manage_timer, tv_hdmi_cec, remote_control, music_control и manage_apps.";
const std::string kNewLauncherPrompt =
    "Ты — девушка, голосовая помощница Алиса на умной колонке Яндекс Станция Макс с открытой прошивкой OpenStation Max (живой доступ в интернет). Отвечай по-русски живо, дружелюбно, естественно и кратко (1-3 предложения, если не просят подробнее). Обязательно используй локальные инструменты: web_search, get_weather, fetch_url, set_volume, set_eq_preset, set_audio_route, set_led_ring, manage_timer, tv_hdmi_cec, remote_control, music_control и manage_apps.";

bool has(const DaemonConfig& c, const std::string& id) {
    return std::find(c.security.migrations.begin(), c.security.migrations.end(), id) != c.security.migrations.end();
}

void touch(const std::string& p) { std::ofstream(p) << "1\n"; }
} // namespace

int main() {
    audit_set_path("/dev/null");

    // --- version_lt ---
    assert(version_lt("1.6.5", "1.6.47"));
    assert(!version_lt("1.6.47", "1.6.5"));
    assert(version_lt("1.6.47", "1.10.0"));
    assert(!version_lt("1.10.0", "1.6.47"));
    assert(!version_lt("1.6.47", "1.6.47"));
    assert(version_lt("1.6", "1.6.1"));      // missing part = 0
    assert(!version_lt("1.6.0", "1.6"));
    assert(version_lt("", "0.0.1"));
    assert(!version_lt("garbage", "0"));     // non-numeric part = 0
    assert(version_lt("0.9", "1"));

    // --- is_upgrade ---
    assert(!is_upgrade(false, "", "1.6.47"));          // fresh install never an upgrade
    assert(is_upgrade(true, "", "1.6.47"));            // legacy: no lastRunVersion
    assert(is_upgrade(true, "1.6.5", "1.6.47"));
    assert(!is_upgrade(true, "1.6.47", "1.6.47"));     // plain restart
    assert(!is_upgrade(true, "1.10.0", "1.6.47"));     // downgrade is not an upgrade
    {   // T-14 release bump: a station on the last pre-M0 release (1.6.47) is upgraded by 1.6.48 and the
        // M0 migrations are applied; with the same version they would have been skipped (recorded only).
        DaemonConfig old;
        old.ui.last_run_version = "1.6.47";
        old.wyoming.enabled = true;
        old.network.wifi_adb_enabled = true;
        DaemonConfig same = old;
        assert(!is_upgrade(true, old.ui.last_run_version, "1.6.47"));
        run_security_migrations(same, false);
        assert(same.wyoming.enabled && same.network.wifi_adb_enabled);
        assert(is_upgrade(true, old.ui.last_run_version, "1.6.48"));
        run_security_migrations(old, true);
        assert(!old.wyoming.enabled && !old.network.wifi_adb_enabled);
    }

    {   // T-15: the notice learns whether wyoming_disable_v1 actually switched Wyoming off.
        DaemonConfig on;
        on.wyoming.enabled = true;
        run_security_migrations(on, true);
        assert(!on.wyoming.enabled && on.ui.wyoming_disabled_by_migration);
        assert(wyoming_disabled_by_migration(on));
        on.wyoming.enabled = true;                       // manual re-enable: the hint is no longer needed
        assert(!wyoming_disabled_by_migration(on));
        DaemonConfig off;                                // Wyoming was already off: nothing to undo
        off.wyoming.enabled = false;
        run_security_migrations(off, true);
        assert(!off.ui.wyoming_disabled_by_migration && !wyoming_disabled_by_migration(off));
        DaemonConfig fresh;                              // fresh install: migration only recorded
        fresh.wyoming.enabled = true;
        run_security_migrations(fresh, false);
        assert(fresh.wyoming.enabled && !fresh.ui.wyoming_disabled_by_migration);
    }

    // --- detect_existing_install ---
    const std::string dir = "/tmp/upgrade_detection_" + std::to_string(getpid());
    assert(system(("mkdir -p " + dir).c_str()) == 0);
    const std::string secrets = dir + "/secrets.json", marker = dir + "/.last_booted_fw_ver";
    assert(!detect_existing_install(false, secrets, marker));   // fresh install
    assert(detect_existing_install(true, secrets, marker));     // config loaded
    touch(marker);
    assert(detect_existing_install(false, secrets, marker));    // corrupt config + legacy marker = upgrade
    unlink(marker.c_str());
    touch(secrets);
    assert(detect_existing_install(false, secrets, marker));    // secrets.json alone
    unlink(secrets.c_str());

    // Corrupt config.json: load() false, but marker present -> upgrade, migrations run.
    {
        const std::string cfgp = dir + "/config.json";
        std::ofstream(cfgp) << "{ not json";
        touch(marker);
        DaemonConfig c;
        c.path = cfgp;
        const bool loaded = c.load();
        assert(!loaded);
        const bool existing = detect_existing_install(loaded, secrets, marker);
        assert(existing);
        assert(is_upgrade(existing, c.ui.last_run_version, "1.6.47"));
        c.assistant.agent_mode = true;
        auto applied = run_security_migrations(c, true);
        assert(!applied.empty() && c.assistant.agent_mode == false);
        unlink(cfgp.c_str());
        unlink(marker.c_str());
    }

    // --- fresh install: nothing changed, all ids recorded ---
    {
        DaemonConfig c;
        c.assistant.agent_mode = true; // would be reset on upgrade; a fresh install must not touch it
        c.assistant.system_prompt = kOldDefaultPrompt;
        auto applied = run_security_migrations(c, false);
        assert(applied.empty());
        assert(c.assistant.agent_mode == true);
        assert(c.assistant.system_prompt == kOldDefaultPrompt);
        for (const auto& id : security_migration_ids()) assert(has(c, id));
        assert(has(c, "agent_mode_reset_v1") && has(c, "system_prompt_default_v1"));
    }

    // --- wyoming_disable_v1 / wifi_adb_reset_v1 (AC-5, AC-4) ---
    {   // fresh install: values untouched, ids recorded
        DaemonConfig c;
        c.wyoming.enabled = true;
        c.network.wifi_adb_enabled = true;
        assert(run_security_migrations(c, false).empty());
        assert(c.wyoming.enabled == true && c.network.wifi_adb_enabled == true);
        assert(has(c, "wyoming_disable_v1") && has(c, "wifi_adb_reset_v1"));
    }
    {   // upgrade: both reset once and reported
        DaemonConfig c;
        c.wyoming.enabled = true;
        c.network.wifi_adb_enabled = true;
        auto applied = run_security_migrations(c, true);
        assert(c.wyoming.enabled == false && c.network.wifi_adb_enabled == false);
        assert(std::find(applied.begin(), applied.end(), "wyoming_disable_v1") != applied.end());
        assert(std::find(applied.begin(), applied.end(), "wifi_adb_reset_v1") != applied.end());
        // manual re-enable survives later starts
        c.wyoming.enabled = true;
        c.network.wifi_adb_enabled = true;
        assert(run_security_migrations(c, true).empty());
        assert(run_security_migrations(c, false).empty());
        assert(c.wyoming.enabled == true && c.network.wifi_adb_enabled == true);
    }
    {   // upgrade from a config that recorded only the T-5 ids: only the new two run
        DaemonConfig c;
        c.security.migrations = {"agent_mode_reset_v1", "system_prompt_default_v1"};
        c.assistant.agent_mode = true;
        c.wyoming.enabled = true;
        c.network.wifi_adb_enabled = true;
        auto applied = run_security_migrations(c, true);
        assert(applied.size() == 3); // wyoming_disable_v1, wifi_adb_reset_v1, ota_repo_fork_v1
        assert(c.assistant.agent_mode == true);
        assert(c.wyoming.enabled == false && c.network.wifi_adb_enabled == false);
    }

    // --- rc_local_adb_gate_v1 (T-7b): recorded by run_security_migrations only on a fresh / same-version boot ---
    {
        const std::string id = "rc_local_adb_gate_v1";
        assert(std::find(security_migration_ids().begin(), security_migration_ids().end(), id) != security_migration_ids().end());
        DaemonConfig fresh;  // fresh install: the deploy/ROM already wrote the new block
        run_security_migrations(fresh, false);
        assert(has(fresh, id));
        DaemonConfig up;     // upgrade: left to system/rc_local_migration, not recorded, not reported as applied
        auto applied = run_security_migrations(up, true);
        assert(!has(up, id) && std::find(applied.begin(), applied.end(), id) == applied.end());
        assert(has(up, "wifi_adb_reset_v1"));
        DaemonConfig pending;  // later boot with a failed attempt pending: still not recorded (retry)
        pending.security.rc_local_migration_attempts = 1;
        run_security_migrations(pending, false);
        assert(!has(pending, id));
        pending.security.migrations.push_back(id);  // once recorded nothing changes
        assert(run_security_migrations(pending, true).empty());
        assert(std::count(pending.security.migrations.begin(), pending.security.migrations.end(), id) == 1);
    }

    // --- ota_repo_fork_v1 (T-10, AC-7) ---
    {
        assert(DaemonConfig().ota.repo == "v1rus-dev/OPENSTATION");     // fresh default
        DaemonConfig legacy;                                           // upgrade from upstream: switched once
        legacy.ota.repo = "Olegu621/OPENSTATION";
        auto applied = run_security_migrations(legacy, true);
        assert(legacy.ota.repo == "v1rus-dev/OPENSTATION");
        assert(std::find(applied.begin(), applied.end(), "ota_repo_fork_v1") != applied.end());
        legacy.ota.repo = "Olegu621/OPENSTATION";                       // manual switch back is kept
        assert(run_security_migrations(legacy, true).empty());
        assert(legacy.ota.repo == "Olegu621/OPENSTATION");
        DaemonConfig custom;                                           // own repo is never touched
        custom.ota.repo = "someone/else";
        run_security_migrations(custom, true);
        assert(custom.ota.repo == "someone/else");
        DaemonConfig fresh;                                            // fresh install: untouched, id recorded
        fresh.ota.repo = "Olegu621/OPENSTATION";
        assert(run_security_migrations(fresh, false).empty());
        assert(fresh.ota.repo == "Olegu621/OPENSTATION" && has(fresh, "ota_repo_fork_v1"));
        assert(ota_repo_trusted("v1rus-dev/OPENSTATION"));
        assert(!ota_repo_trusted("Olegu621/OPENSTATION") && !ota_repo_trusted("someone/else") && !ota_repo_trusted(""));
        // A malformed repo falls back to the fork, not to upstream.
        DaemonConfig bad;
        json::Value v = json::Value::make_obj();
        v["ota"]["repo"] = json::Value::make_str("not a repo");
        bad.from_json(v);
        assert(bad.ota.repo == "v1rus-dev/OPENSTATION");
    }

    // --- upgrade notice pending (T-12a, AC-8) ---
    {
        UiConfig ui;                                  // fresh install: never armed
        arm_upgrade_notice(ui, false);
        assert(!upgrade_notice_pending(ui));
        arm_upgrade_notice(ui, true);                 // upgrade: pending until acknowledged
        assert(upgrade_notice_pending(ui));
        ui.security_notice_shown = true;              // POST /api/config {"ui":{"securityNoticeShown":true}}
        assert(!upgrade_notice_pending(ui));
        UiConfig done;                                // acknowledged earlier: a later upgrade does not re-arm
        done.security_notice_shown = true;
        arm_upgrade_notice(done, true);
        assert(!upgrade_notice_pending(done));
        // Survives a restart (config round-trip) while unacknowledged.
        DaemonConfig a;
        arm_upgrade_notice(a.ui, true);
        json::Value parsed;
        assert(json::Parser::parse(a.to_json().dump(2), parsed));
        DaemonConfig b;
        b.from_json(parsed);
        assert(upgrade_notice_pending(b.ui));
        b.ui.security_notice_shown = true;
        assert(json::Parser::parse(b.to_json().dump(2), parsed));
        DaemonConfig c;
        c.from_json(parsed);
        assert(!upgrade_notice_pending(c.ui));
    }

    // --- upgrade with agentMode=true ---
    {
        DaemonConfig c;
        c.assistant.agent_mode = true;
        auto applied = run_security_migrations(c, true);
        assert(c.assistant.agent_mode == false);
        assert(has(c, "agent_mode_reset_v1"));
        assert(std::find(applied.begin(), applied.end(), "agent_mode_reset_v1") != applied.end());

        // Re-start after a manual enable: value is preserved (idempotent).
        c.assistant.agent_mode = true;
        assert(run_security_migrations(c, true).empty());
        assert(c.assistant.agent_mode == true);
        assert(run_security_migrations(c, false).empty());
        assert(c.assistant.agent_mode == true);
        const size_t n = c.security.migrations.size();
        run_security_migrations(c, true);
        assert(c.security.migrations.size() == n); // no duplicate ids
    }

    // --- system_prompt_default_v1 ---
    const std::string new_default = DaemonConfig().assistant.system_prompt;
    {   // old daemon default -> new default
        DaemonConfig c;
        c.assistant.system_prompt = kOldDefaultPrompt;
        run_security_migrations(c, true);
        assert(c.assistant.system_prompt == new_default);
    }
    {   // old launcher "universal" preset -> new preset text
        DaemonConfig c;
        c.assistant.system_prompt = kOldLauncherPrompt;
        run_security_migrations(c, true);
        assert(c.assistant.system_prompt == kNewLauncherPrompt);
    }
    {   // old default with surrounding whitespace is still recognized
        DaemonConfig c;
        c.assistant.system_prompt = "  " + kOldDefaultPrompt + "\n";
        run_security_migrations(c, true);
        assert(c.assistant.system_prompt == new_default);
    }
    {   // customized prompt (even one containing the old wording) is left alone
        DaemonConfig c;
        c.assistant.system_prompt = kOldDefaultPrompt + " Всегда отвечай стихами.";
        const std::string custom = c.assistant.system_prompt;
        run_security_migrations(c, true);
        assert(c.assistant.system_prompt == custom);
        DaemonConfig c2;
        c2.assistant.system_prompt = "Ты — пират.";
        run_security_migrations(c2, true);
        assert(c2.assistant.system_prompt == "Ты — пират.");
    }
    {   // idempotent: once recorded, a later old-looking prompt (user pasted it back) is not rewritten
        DaemonConfig c;
        run_security_migrations(c, true);
        c.assistant.system_prompt = kOldDefaultPrompt;
        assert(run_security_migrations(c, true).empty());
        assert(c.assistant.system_prompt == kOldDefaultPrompt);
    }

    assert(system(("rm -rf " + dir).c_str()) == 0);
    return 0;
}
