// Legacy HTTP API domain `setup_system`: handlers moved verbatim from main.cpp (M1 T-8), captured locals are now `deps.<name>`.
// Diff against the old main.cpp with `git diff --color-moved=plain --color-moved-ws=allow-indentation-change`.
#include "api/legacy/setup_system_deps.hpp"

#include "net/mdns_responder.hpp"
#include "system/station_helpers.hpp"

#include <cmath>
#include <functional>
#include <mutex>
#include <thread>
#include <unistd.h>
#include <vector>

namespace openstation::api::legacy {

void register_setup_system_routes(Router& router, SetupSystemDeps& deps) {
    auto bind_route = [&](const char* route_id, std::function<HttpResponse(const HttpRequest&)> fn) {
        router.bind_handler(route_id, [fn = std::move(fn)](const HttpRequest& r, const AuthContext&) { return fn(r); });
    };
    auto h_post_system_startup_show = [&](const HttpRequest& req) -> HttpResponse {
        bool force = (get_query_param(req.query, "force") == "1");
        bool silent = (get_query_param(req.query, "silent") == "1");
        json::Value bv;
        if (!req.body.empty() && json::Parser::parse(req.body, bv) && bv.is_obj()) {
            if (const auto* f = bv.get("force"); f && f->is_bool()) force = f->as_bool(force);
            if (const auto* s = bv.get("silent"); s && s->is_bool()) silent = s->as_bool(silent);
        }
        bool already = deps.is_startup_shown_flag();
        if (!already || force) {
            deps.trigger_startup_presentation(!silent, false);
        }
        json::Value resp = json::Value::make_obj();
        resp["ok"] = json::Value::make_bool(true);
        resp["alreadyShown"] = json::Value::make_bool(already);
        return HttpResponse::json(resp.dump(-1));
    };
    auto h_post_setup_complete = [&](const HttpRequest& req) -> HttpResponse {
        DaemonConfig c;
        {
            std::lock_guard<std::mutex> lk(deps.cfg_mu);
            deps.cfg.setup_completed = true;
            c = deps.cfg;
        }
        ::unlink(deps.kPostOtaWizardPath);
        deps.save_cfg(c);
        json::Value st = deps.build_status_json();
        std::string out = st.dump(-1);
        if (deps.http.ws_client_count() > 0) {
            json::Value msg = json::Value::make_obj();
            msg["type"] = json::Value::make_str("telemetry");
            msg["data"] = std::move(st);
            deps.http.broadcast_ws_text(msg.dump(-1));
        }
        return HttpResponse::json(out);
    };
    auto h_post_setup_dismiss_ota_wizard = [&](const HttpRequest& req) -> HttpResponse {
        ::unlink(deps.kPostOtaWizardPath);
        json::Value st = deps.build_status_json();
        std::string out = st.dump(-1);
        if (deps.http.ws_client_count() > 0) {
            json::Value msg = json::Value::make_obj();
            msg["type"] = json::Value::make_str("telemetry");
            msg["data"] = std::move(st);
            deps.http.broadcast_ws_text(msg.dump(-1));
        }
        return HttpResponse::json(out);
    };
    auto h_post_setup_reset = [&](const HttpRequest& req) -> HttpResponse {
        DaemonConfig c;
        {
            std::lock_guard<std::mutex> lk(deps.cfg_mu);
            deps.cfg.setup_completed = false;
            c = deps.cfg;
        }
        deps.save_cfg(c);
        json::Value st = deps.build_status_json();
        std::string out = st.dump(-1);
        if (deps.http.ws_client_count() > 0) {
            json::Value msg = json::Value::make_obj();
            msg["type"] = json::Value::make_str("telemetry");
            msg["data"] = std::move(st);
            deps.http.broadcast_ws_text(msg.dump(-1));
        }
        return HttpResponse::json(out);
    };
    auto h_get_system_dns_latency = [&](const HttpRequest& req) -> HttpResponse {
        // Probe a fixed allowlist: hostnames supplied by clients must never reach a shell.
        struct Probe { const char* host; const char* target; double ms = -1; };
        Probe probes[] = {{"dns.comss.one", "dns.comss.one"},
                          {"one.one.one.one", "1.1.1.1"},
                          {"dns.google", "8.8.8.8"},
                          {"dns.quad9.net", "9.9.9.9"}};
        std::vector<std::thread> workers;
        for (auto& probe : probes) {
            workers.emplace_back([&probe]() {
                auto result = run_argv_with_timeout(
                    {"/system/bin/ping", "-c", "2", "-W", "2", probe.target}, 5, 2048);
                if (result.timed_out || result.exit_code != 0) return;
                const auto pos = result.output.find(" = ");
                if (pos == std::string::npos) return;
                const char* p = result.output.c_str() + pos + 3;
                char* end = nullptr;
                (void)strtod(p, &end); // min/avg/max/mdev
                if (!end || *end != '/') return;
                probe.ms = strtod(end + 1, &end);
                if (probe.ms < 0 || probe.ms > 60000) probe.ms = -1;
            });
        }
        for (auto& worker : workers) worker.join();
        json::Value out = json::Value::make_obj();
        for (const auto& probe : probes) {
            out[probe.host] = json::Value::make_int(probe.ms >= 0 ? static_cast<int>(std::round(probe.ms)) : -1);
        }
        return HttpResponse::json(out.dump(-1));
    };
    auto h_post_system_dns = [&](const HttpRequest& req) -> HttpResponse {
        json::Value v;
        if (!json::Parser::parse(req.body, v) || !v.is_obj()) {
            return HttpResponse::json("{\"error\":\"invalid json\"}", 400);
        }
        std::string mode = "hostname";
        if (const auto* mp = v.get("mode"); mp && mp->is_str()) mode = mp->as_str();
        if (mode != "hostname" && mode != "opportunistic" && mode != "off") {
            return HttpResponse::json("{\"error\":\"invalid mode\"}", 400);
        }
        std::string host;
        if (const auto* hp = v.get("host"); hp && hp->is_str()) host = trim_ws_copy(hp->as_str());
        if (mode == "hostname" && !is_valid_dns_host(host)) {
            return HttpResponse::json("{\"error\":\"invalid dns host\"}", 400);
        }
        std::string cmd;
        if (mode == "hostname" && !host.empty()) {
            cmd = "/system/bin/settings put global private_dns_specifier " + host + " && ";
        }
        cmd += "/system/bin/settings put global private_dns_mode " + mode;
        ShellResult sr = run_shell_with_timeout(cmd, 4, 256);
        deps.refresh_private_dns_cache();
        json::Value out = json::Value::make_obj();
        {
            std::lock_guard<std::mutex> lk(deps.dns_mu);
            out["ok"] = json::Value::make_bool(!sr.timed_out && sr.exit_code == 0 &&
                deps.private_dns_mode_cache == mode && (mode != "hostname" || deps.private_dns_host_cache == host));
            out["mode"] = json::Value::make_str(deps.private_dns_mode_cache);
            out["host"] = json::Value::make_str(deps.private_dns_host_cache);
        }
        if (!sr.output.empty()) out["output"] = json::Value::make_str(sr.output);
        return HttpResponse::json(out.dump(-1));
    };
    auto h_get_system_wifi_adb = [&](const HttpRequest& req) -> HttpResponse {
        DaemonConfig c;
        {
            std::lock_guard<std::mutex> lk(deps.cfg_mu);
            c = deps.cfg;
        }
        std::string local_ip = MdnsResponder::detect_local_ipv4();
        json::Value out = json::Value::make_obj();
        out["ok"] = json::Value::make_bool(true);
        out["wifiAdb"] = deps.adb_mgr.get_status_json(local_ip, c.device_hostname);
        return HttpResponse::json(out.dump(-1));
    };
    auto h_post_system_wifi_adb = [&](const HttpRequest& req) -> HttpResponse {
        std::string action = "repair";
        bool cfg_dirty = false;
        std::lock_guard<std::mutex> apply_lk(deps.config_apply_mu);
        DaemonConfig c;
        if (!req.body.empty()) {
            json::Value v;
            if (!json::Parser::parse(req.body, v) || !v.is_obj()) {
                return HttpResponse::json("{\"error\":\"invalid json\"}", 400);
            }
            std::lock_guard<std::mutex> lk(deps.cfg_mu);
            if (const auto* ap = v.get("action"); ap && ap->is_str()) {
                action = ap->as_str();
                if (action != "repair" && action != "restart" &&
                    action != "enable" && action != "disable") {
                    return HttpResponse::json("{\"error\":\"invalid action\"}", 400);
                }
                if (action == "enable") {
                    deps.cfg.network.wifi_adb_enabled = true;
                    cfg_dirty = true;
                } else if (action == "disable") {
                    deps.cfg.network.wifi_adb_enabled = false;
                    cfg_dirty = true;
                }
            }
            if (const auto* ep = v.get("enabled"); ep && ep->is_bool()) {
                deps.cfg.network.wifi_adb_enabled = ep->as_bool(deps.cfg.network.wifi_adb_enabled);
                cfg_dirty = true;
            }
            if (const auto* pp = v.get("port"); pp && pp->is_num()) {
                int port_val = pp->as_int(deps.cfg.network.wifi_adb_port);
                if (port_val < 1024 || port_val > 65535) {
                    return HttpResponse::json("{\"error\":\"invalid port (1024..65535)\"}", 400);
                }
                deps.cfg.network.wifi_adb_port = port_val;
                cfg_dirty = true;
            }
            if (const auto* pw = v.get("wifiPowerSaveOff"); pw && pw->is_bool()) {
                deps.cfg.network.wifi_power_save_off = pw->as_bool(deps.cfg.network.wifi_power_save_off);
                cfg_dirty = true;
            }
            if (cfg_dirty) {
                deps.cfg.sanitize_and_validate();
            }
            c = deps.cfg;
        } else {
            std::lock_guard<std::mutex> lk(deps.cfg_mu);
            c = deps.cfg;
        }

        if (cfg_dirty) {
            deps.adb_mgr.update_config(c.network, c.device_hostname);
            deps.save_cfg(c);
        }

        bool force_restart = (action == "restart");
        bool ok = deps.adb_mgr.repair_now("webui_" + action, force_restart);
        json::Value st = deps.build_status_json();
        st["ok"] = json::Value::make_bool(ok);
        std::string out = st.dump(-1);
        if (deps.http.ws_client_count() > 0) {
            json::Value msg = json::Value::make_obj();
            msg["type"] = json::Value::make_str("telemetry");
            msg["data"] = std::move(st);
            deps.http.broadcast_ws_text(msg.dump(-1));
        }
        return HttpResponse::json(out);
    };
    auto h_post_system_restart_daemon = [&](const HttpRequest& req) -> HttpResponse {
        bool spawned = schedule_daemon_restart(500);
        return HttpResponse::json(spawned ? "{\"ok\":true}" : "{\"ok\":false}", spawned ? 200 : 500);
    };
    auto h_post_system_reboot = [&](const HttpRequest& req) -> HttpResponse {
        spawn_detached({
            "/system/bin/sh", "-c",
            "sleep 0.6; /system/bin/svc power reboot || /system/bin/reboot"
        });
        return HttpResponse::json("{\"ok\":true}");
    };

    bind_route("post_system_startup_show", h_post_system_startup_show);
    bind_route("post_setup_complete", h_post_setup_complete);
    bind_route("post_setup_dismiss_ota_wizard", h_post_setup_dismiss_ota_wizard);
    bind_route("post_setup_reset", h_post_setup_reset);
    bind_route("get_system_dns_latency", h_get_system_dns_latency);
    bind_route("post_system_dns", h_post_system_dns);
    bind_route("get_system_wifi_adb", h_get_system_wifi_adb);
    bind_route("post_system_wifi_adb", h_post_system_wifi_adb);
    bind_route("post_system_restart_daemon", h_post_system_restart_daemon);
    bind_route("post_system_reboot", h_post_system_reboot);
}

}  // namespace openstation::api::legacy
