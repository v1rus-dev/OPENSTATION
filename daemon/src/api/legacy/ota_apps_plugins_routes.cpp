// Legacy HTTP API domain `ota_apps_plugins`: handlers moved verbatim from main.cpp (M1 T-8), captured locals are now `deps.<name>`.
// Diff against the old main.cpp with `git diff --color-moved=plain --color-moved-ws=allow-indentation-change`.
#include "api/legacy/ota_apps_plugins_deps.hpp"

#include "system/apps_catalog_policy.hpp"
#include "system/station_helpers.hpp"

#include <cctype>
#include <cstdio>
#include <fcntl.h>
#include <functional>
#include <mutex>
#include <optional>
#include <sys/stat.h>
#include <unistd.h>

namespace openstation::api::legacy {

void register_ota_apps_plugins_routes(Router& router, OtaAppsPluginsDeps& deps) {
    auto bind_route = [&](const char* route_id, std::function<HttpResponse(const HttpRequest&)> fn) {
        router.bind_handler(route_id, [fn = std::move(fn)](const HttpRequest& r, const AuthContext&) { return fn(r); });
    };
    auto h_get_plugins = [&](const HttpRequest& req) -> HttpResponse {
        return HttpResponse::json(deps.plugins.get_plugins_json().dump(-1));
    };
    // Guard of the POST /api/plugins/ subtree (JSON content type + same origin), called before the nested routes.
    auto plugins_same_origin = [&](const HttpRequest& req) -> std::optional<HttpResponse> {
        const bool json_request = req.content_type == "application/json" ||
                                  req.content_type.rfind("application/json;", 0) == 0;
        const bool same_origin = req.origin.empty() || req.origin == "http://" + req.host ||
                                 req.origin == "https://" + req.host;
        if (!json_request || !same_origin) {
            return HttpResponse::json("{\"ok\":false,\"error\":\"Откройте веб-пульт станции напрямую\"}", 403);
        }
        return std::nullopt;
    };
    auto h_post_plugins_install = [&](const HttpRequest& req, const json::Value& v, const auto& json_err) -> HttpResponse {
        const auto* mv = v.get("manifest");
        if (!mv || !mv->is_obj()) {
            return json_err("Передайте JSON-манифест плагина в поле manifest");
        }
        std::string err;
        std::string pid = mv->get("id") ? mv->get("id")->as_str() : "";
        if (!deps.plugins.install_from_manifest(*mv, "local://custom", {}, true, err)) {
            return json_err(err.empty() ? "Install failed" : err, 400);
        }
        json::Value out = json::Value::make_obj();
        out["ok"] = json::Value::make_bool(true);
        out["id"] = json::Value::make_str(pid);
        out["plugin"] = deps.plugins.get_plugin_json(pid);
        return HttpResponse::json(out.dump(-1));
    };
    auto h_post_plugins_toggle = [&](const HttpRequest& req, const json::Value& v, const auto& json_err) -> HttpResponse {
        const std::string pid = v.get("id") ? v.get("id")->as_str() : "";
        const bool enabled = v.get("enabled") ? v.get("enabled")->as_bool(false) : false;
        std::string err;
        if (!deps.plugins.set_enabled(pid, enabled, err)) return json_err(err, 404);
        json::Value out = json::Value::make_obj();
        out["ok"] = json::Value::make_bool(true);
        out["id"] = json::Value::make_str(pid);
        out["enabled"] = json::Value::make_bool(enabled);
        out["plugin"] = deps.plugins.get_plugin_json(pid);
        out["summary"] = deps.plugins.get_summary_json();
        return HttpResponse::json(out.dump(-1));
    };
    auto h_post_plugins_uninstall = [&](const HttpRequest& req, const json::Value& v, const auto& json_err) -> HttpResponse {
        const std::string pid = v.get("id") ? v.get("id")->as_str() : "";
        std::string err;
        if (!deps.plugins.uninstall(pid, err)) return json_err(err, 400);
        json::Value out = json::Value::make_obj();
        out["ok"] = json::Value::make_bool(true);
        out["id"] = json::Value::make_str(pid);
        out["summary"] = deps.plugins.get_summary_json();
        return HttpResponse::json(out.dump(-1));
    };
    auto h_post_plugins_settings = [&](const HttpRequest& req, const json::Value& v, const auto& json_err) -> HttpResponse {
        const std::string pid = v.get("id") ? v.get("id")->as_str() : "";
        const auto* sv = v.get("settings");
        if (!sv || !sv->is_obj()) return json_err("settings object is required");
        std::string err;
        if (!deps.plugins.update_settings(pid, *sv, err)) return json_err(err, 400);
        json::Value out = json::Value::make_obj();
        out["ok"] = json::Value::make_bool(true);
        out["id"] = json::Value::make_str(pid);
        out["plugin"] = deps.plugins.get_plugin_json(pid);
        return HttpResponse::json(out.dump(-1));
    };
    auto h_post_plugins_action = [&](const HttpRequest& req, const json::Value& v, const auto& json_err) -> HttpResponse {
        const std::string pid = v.get("id") ? v.get("id")->as_str() : "";
        const std::string aid = v.get("actionId") ? v.get("actionId")->as_str() : "";
        const json::Value args_obj = (v.get("args") && v.get("args")->is_obj())
                                         ? *v.get("args") : json::Value::make_obj();
        json::Value res = deps.plugins.run_action(pid, aid, args_obj, &g_stop);
        const bool ok = res.get("ok") ? res.get("ok")->as_bool(true) : true;
        json::Value pjson = deps.plugins.get_plugin_json(pid);
        if (!pjson.is_null()) res["plugin"] = std::move(pjson);
        return HttpResponse::json(res.dump(-1), ok ? 200 : 400);
    };
    auto h_get_ota_status = [&](const HttpRequest& req) -> HttpResponse {
        return HttpResponse::json(deps.ota.get_status_json().dump(-1));
    };
    auto h_post_ota_check = [&](const HttpRequest& req) -> HttpResponse {
        if (!req.body.empty()) {
            json::Value v;
            if (json::Parser::parse(req.body, v) && v.is_obj()) {
                std::lock_guard<std::mutex> apply_lk(deps.config_apply_mu);
                DaemonConfig c;
                bool updated = false;
                {
                    std::lock_guard<std::mutex> lk(deps.cfg_mu);
                    if (const auto* rp = v.get("repo"); rp && rp->is_str()) {
                        deps.cfg.ota.repo = rp->as_str();
                        updated = true;
                    }
                    if (const auto* br = v.get("branch"); br && br->is_str()) {
                        deps.cfg.ota.branch = br->as_str();
                        updated = true;
                    }
                    if (const auto* ac = v.get("autoCheck"); ac && ac->is_bool()) {
                        deps.cfg.ota.auto_check = ac->as_bool(deps.cfg.ota.auto_check);
                        updated = true;
                    }
                    if (const auto* sb = v.get("syncBootanimation"); sb && sb->is_bool()) {
                        deps.cfg.ota.sync_bootanimation = sb->as_bool(deps.cfg.ota.sync_bootanimation);
                        updated = true;
                    }
                    if (updated) {
                        deps.cfg.sanitize_and_validate();
                        c = deps.cfg;
                    }
                }
                if (updated) {
                    deps.ota.update_config(c.ota);
                    deps.save_cfg(c);
                }
            }
        }
        bool started = deps.ota.check_now();
        json::Value out = json::Value::make_obj();
        out["ok"] = json::Value::make_bool(started);
        out["started"] = json::Value::make_bool(started);
        out["ota"] = deps.ota.get_status_json();
        return HttpResponse::json(out.dump(-1));
    };
    auto h_post_ota_install = [&](const HttpRequest& req) -> HttpResponse {
        bool force = false;
        if (!req.body.empty()) {
            json::Value v;
            if (json::Parser::parse(req.body, v) && v.is_obj()) {
                if (const auto* fp = v.get("force"); fp) force = fp->as_bool(false);
            }
        }
        OtaInstallStartResult r = deps.ota.start_install(force);
        json::Value out = json::Value::make_obj();
        out["ok"] = json::Value::make_bool(r.accepted);
        out["message"] = json::Value::make_str(r.message);
        out["ota"] = deps.ota.get_status_json();
        return HttpResponse::json(out.dump(-1));
    };
    auto finalize_pm_mutation = [&](const ShellResult& sr) {
        bool ok = sr.output.find("Success") != std::string::npos;
        if (ok) {
            {
                std::lock_guard<std::mutex> lk(deps.apps_mu);
                deps.apps_cache = json::Value::make_arr();
            }
            json::Value rcmd = json::Value::make_obj();
            rcmd["cmd"] = json::Value::make_str("refresh_apps");
            send_udp_json(8086, rcmd.dump(-1));
            deps.leds.trigger_flash(16, 210, 129, 900);
        } else {
            deps.leds.trigger_flash(255, 85, 85, 700);
        }
        json::Value out = json::Value::make_obj();
        out["ok"] = json::Value::make_bool(ok);
        out["output"] = json::Value::make_str(sr.timed_out ? (sr.output + "\n[timeout]") : sr.output);
        return HttpResponse::json(out.dump(-1), ok ? 200 : 400);
    };
    auto h_post_apps_install = [&, finalize_pm_mutation](const HttpRequest& req) -> HttpResponse {
        const bool has_file = !req.body_file.empty();
        std::string apk_path = has_file ? req.body_file : "/data/local/openstation/app_upload_tmp/upload.apk";
        if (!has_file) {
            if (req.body.size() < 256 ||
                !(req.body[0] == 'P' && req.body[1] == 'K' && req.body[2] == 3 && req.body[3] == 4)) {
                return HttpResponse::json("{\"ok\":false,\"error\":\"Invalid APK file (expected ZIP/APK archive)\"}", 400);
            }
            mkdir("/data/local/openstation/app_upload_tmp", 0755);
            FILE* fp = fopen(apk_path.c_str(), "wb");
            if (!fp) {
                return HttpResponse::json("{\"ok\":false,\"error\":\"Failed to open temp APK path\"}", 500);
            }
            size_t written = fwrite(req.body.data(), 1, req.body.size(), fp);
            fflush(fp);
            fsync(fileno(fp));
            fclose(fp);
            if (written != req.body.size()) {
                unlink(apk_path.c_str());
                return HttpResponse::json("{\"ok\":false,\"error\":\"Incomplete APK write\"}", 500);
            }
        } else {
            struct stat ust {};
            uint8_t magic[4] = {};
            FILE* fp = fopen(apk_path.c_str(), "rb");
            const size_t n = fp ? fread(magic, 1, 4, fp) : 0;
            if (fp) fclose(fp);
            if (stat(apk_path.c_str(), &ust) != 0 || ust.st_size < 256 ||
                n < 4 || magic[0] != 'P' || magic[1] != 'K' || magic[2] != 3 || magic[3] != 4) {
                unlink(apk_path.c_str());
                return HttpResponse::json("{\"ok\":false,\"error\":\"Invalid APK file (expected ZIP/APK archive)\"}", 400);
            }
        }
        ShellResult sr = run_argv_with_timeout({"/system/bin/pm", "install", "-r", "-g", "-d", apk_path}, 90);
        unlink(apk_path.c_str());
        return finalize_pm_mutation(sr);
    };
    auto h_post_apps_install_path = [&, finalize_pm_mutation](const HttpRequest& req) -> HttpResponse {
        json::Value v;
        if (!json::Parser::parse(req.body, v) || !v.get("path") || !v.get("path")->is_str()) {
            return HttpResponse::json("{\"ok\":false,\"error\":\"missing path\"}", 400);
        }
        std::string raw_path = v.get("path")->as_str();
        bool delete_after = v.get("deleteAfter") && v.get("deleteAfter")->is_bool() && v.get("deleteAfter")->as_bool();
        if (raw_path.empty() || raw_path.size() > 512 || raw_path.find("..") != std::string::npos) {
            return HttpResponse::json("{\"ok\":false,\"error\":\"invalid APK path\"}", 400);
        }
        for (unsigned char ch : raw_path) {
            if (ch < 32) {
                return HttpResponse::json("{\"ok\":false,\"error\":\"invalid control chars in path\"}", 400);
            }
        }
        char resolved[PATH_MAX];
        if (!realpath(raw_path.c_str(), resolved)) {
            return HttpResponse::json("{\"ok\":false,\"error\":\"APK file not found\"}", 404);
        }
        std::string can_path(resolved);
        auto has_apk_ext = [](const std::string& p) {
            if (p.size() < 4) return false;
            std::string tail = p.substr(p.size() - 4);
            for (char& ch : tail) ch = static_cast<char>(std::tolower(static_cast<unsigned char>(ch)));
            return tail == ".apk";
        };
        const char* allowed_prefixes[] = {
            "/data/user/0/com.openstation.launcher/",
            "/data/data/com.openstation.launcher/",
            "/data/local/openstation/",
            "/data/media/0/",
            "/sdcard/",
            "/storage/",
            "/mnt/"
        };
        bool prefix_ok = false;
        for (const char* pfx : allowed_prefixes) {
            if (can_path.rfind(pfx, 0) == 0) {
                prefix_ok = true;
                break;
            }
        }
        if (!prefix_ok || !has_apk_ext(can_path)) {
            return HttpResponse::json("{\"ok\":false,\"error\":\"APK path outside allowed directories\"}", 403);
        }
        struct stat st {};
        if (stat(can_path.c_str(), &st) != 0 || !S_ISREG(st.st_mode) || st.st_size < 256) {
            return HttpResponse::json("{\"ok\":false,\"error\":\"Invalid or empty APK file\"}", 400);
        }
        uint8_t magic[4] = {0, 0, 0, 0};
        if (FILE* f = fopen(can_path.c_str(), "rb")) {
            size_t n = fread(magic, 1, 4, f);
            fclose(f);
            if (n < 4 || magic[0] != 'P' || magic[1] != 'K' || magic[2] != 3 || magic[3] != 4) {
                return HttpResponse::json("{\"ok\":false,\"error\":\"File is not a valid ZIP/APK archive\"}", 400);
            }
        } else {
            return HttpResponse::json("{\"ok\":false,\"error\":\"Unable to read APK file\"}", 403);
        }
        ShellResult sr = run_argv_with_timeout({"/system/bin/pm", "install", "-r", "-g", "-d", can_path}, 90);
        if (delete_after) {
            unlink(can_path.c_str());
        }
        return finalize_pm_mutation(sr);
    };
    auto h_post_apps_uninstall = [&, finalize_pm_mutation](const HttpRequest& req) -> HttpResponse {
        json::Value v;
        if (!json::Parser::parse(req.body, v) || !v.get("package") || !v.get("package")->is_str()) {
            return HttpResponse::json("{\"ok\":false,\"error\":\"missing package\"}", 400);
        }
        std::string pkg = v.get("package")->as_str();
        if (!is_valid_package_name(pkg)) {
            return HttpResponse::json("{\"ok\":false,\"error\":\"invalid package\"}", 400);
        }
        if (openstation::is_protected_app_package(pkg)) {
            return HttpResponse::json("{\"ok\":false,\"error\":\"Protected system package cannot be uninstalled\"}", 403);
        }
        ShellResult sr = run_argv_with_timeout({"/system/bin/pm", "uninstall", pkg}, 45);
        return finalize_pm_mutation(sr);
    };
    auto h_post_apps_cache = [&](const HttpRequest& req) -> HttpResponse {
        json::Value v;
        if (json::Parser::parse(req.body, v) && v.is_arr()) {
            std::lock_guard<std::mutex> lk(deps.apps_mu);
            deps.apps_cache = std::move(v);
        }
        return HttpResponse::json("{\"ok\":true}");
    };
    auto h_get_apps = [&](const HttpRequest& req) -> HttpResponse {
        json::Value out = json::Value::make_obj();
        out["apps"] = deps.list_apps_json_arr();
        return HttpResponse::json(out.dump(-1));
    };
    auto h_post_apps_launch = [&](const HttpRequest& req) -> HttpResponse {
        json::Value v;
        if (!json::Parser::parse(req.body, v) || !v.get("package") || !v.get("package")->is_str()) {
            return HttpResponse::json("{\"error\":\"missing package\"}", 400);
        }
        std::string pkg = v.get("package")->as_str();
        if (openstation::is_virtual_market_pkg(pkg)) {
            deps.launch_market_activity();
            return HttpResponse::json("{\"ok\":true}");
        }
        if (openstation::is_virtual_music_pkg(pkg)) {
            deps.launch_music_activity();
            return HttpResponse::json("{\"ok\":true}");
        }
        if (!is_valid_package_name(pkg)) {
            return HttpResponse::json("{\"error\":\"invalid package\"}", 400);
        }
        json::Value payload = json::Value::make_obj();
        payload["cmd"] = json::Value::make_str("launch");
        payload["package"] = json::Value::make_str(pkg);
        send_udp_json(8086, payload.dump(-1));
        if (!is_udp_port_bound(8086)) {
            spawn_detached({
                "/system/bin/monkey", "-p", pkg,
                "-c", "android.intent.category.LEANBACK_LAUNCHER",
                "-c", "android.intent.category.LAUNCHER",
                "1"
            });
        }
        return HttpResponse::json("{\"ok\":true}");
    };
    // POST /api/plugins/*: every route shares the JSON-body prologue; the guard (content type + same origin) runs
    // first, as before. An unknown /api/plugins/<x> keeps the former 404 {"ok":false,"error":"Unknown plugin endpoint"}.
    auto plugins_route = [&](auto handler) {
        return [handler](const HttpRequest& req, const api::AuthContext&) -> HttpResponse {
            json::Value v;
            if (!json::Parser::parse(req.body, v) || !v.is_obj()) {
                return HttpResponse::json("{\"ok\":false,\"error\":\"invalid json\"}", 400);
            }
            auto json_err = [](const std::string& msg, int code = 400) {
                json::Value e = json::Value::make_obj();
                e["ok"] = json::Value::make_bool(false);
                e["error"] = json::Value::make_str(msg);
                return HttpResponse::json(e.dump(-1), code);
            };
            return handler(req, v, json_err);
        };
    };
    auto h_post_plugins_prefix = [&](const HttpRequest&, const json::Value&, const auto& json_err) -> HttpResponse {
        return json_err("Unknown plugin endpoint", 404);
    };

    bind_route("get_plugins", h_get_plugins);
    bind_route("get_ota_status", h_get_ota_status);
    bind_route("post_ota_check", h_post_ota_check);
    bind_route("post_ota_install", h_post_ota_install);
    bind_route("post_apps_install", h_post_apps_install);
    bind_route("post_apps_install_path", h_post_apps_install_path);
    bind_route("post_apps_uninstall", h_post_apps_uninstall);
    bind_route("post_apps_cache", h_post_apps_cache);
    bind_route("get_apps", h_get_apps);
    bind_route("post_apps_launch", h_post_apps_launch);
    router.bind_handler("post_plugins_install", plugins_route(h_post_plugins_install));
    router.route_guard("post_plugins_install", plugins_same_origin);
    router.bind_handler("post_plugins_toggle", plugins_route(h_post_plugins_toggle));
    router.route_guard("post_plugins_toggle", plugins_same_origin);
    router.bind_handler("post_plugins_uninstall", plugins_route(h_post_plugins_uninstall));
    router.route_guard("post_plugins_uninstall", plugins_same_origin);
    router.bind_handler("post_plugins_settings", plugins_route(h_post_plugins_settings));
    router.route_guard("post_plugins_settings", plugins_same_origin);
    router.bind_handler("post_plugins_action", plugins_route(h_post_plugins_action));
    router.route_guard("post_plugins_action", plugins_same_origin);
    router.bind_handler("post_plugins_run", plugins_route(h_post_plugins_action));
    router.route_guard("post_plugins_run", plugins_same_origin);
    router.bind_handler("post_plugins_prefix", plugins_route(h_post_plugins_prefix));
    router.route_guard("post_plugins_prefix", plugins_same_origin);
}

}  // namespace openstation::api::legacy
