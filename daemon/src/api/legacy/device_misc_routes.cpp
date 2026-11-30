// Legacy HTTP API domain `device_misc`: handlers moved verbatim from main.cpp (M1 T-8), captured locals are now `deps.<name>`.
// Diff against the old main.cpp with `git diff --color-moved=plain --color-moved-ws=allow-indentation-change`.
#include "api/legacy/device_misc_deps.hpp"

#include "hw/hardvol_policy.hpp"
#include "system/station_helpers.hpp"
#include "utils/logger.hpp"

#include <algorithm>
#include <chrono>
#include <cstdlib>
#include <functional>
#include <mutex>
#include <thread>
#include <unistd.h>

namespace openstation::api::legacy {

void register_device_misc_routes(Router& router, DeviceMiscDeps& deps) {
    auto bind_route = [&](const char* route_id, std::function<HttpResponse(const HttpRequest&)> fn) {
        router.bind_handler(route_id, [fn = std::move(fn)](const HttpRequest& r, const AuthContext&) { return fn(r); });
    };
    auto h_post_led_calibrate = [&](const HttpRequest& req) -> HttpResponse {
        json::Value v;
        int mode = -2;
        if (json::Parser::parse(req.body, v) && v.get("mode")) {
            mode = v.get("mode")->as_int(-2);
        }
        deps.leds.trigger_calibration(mode, 4500);
        return HttpResponse::json("{\"ok\":true}");
    };
    auto h_post_leds_recover = [&](const HttpRequest& req) -> HttpResponse {
        deps.leds.force_recover_screen();
        json::Value resp = json::Value::make_obj();
        resp["ok"] = json::Value::make_bool(true);
        resp["recoveries"] = json::Value::make_int(deps.leds.screen_recoveries());
        return HttpResponse::json(resp.dump(-1));
    };
    auto h_get_misc_status = [&](const HttpRequest& req) -> HttpResponse {
        refresh_misc_repair_status(/*allow_power_up=*/false);
        auto up_s = std::chrono::duration_cast<std::chrono::seconds>(
                        std::chrono::steady_clock::now() - deps.start_tp)
                        .count();
        return HttpResponse::json(build_misc_repair_json(up_s).dump(-1));
    };
    auto h_post_misc_dismiss = [&](const HttpRequest& req) -> HttpResponse {
        {
            std::lock_guard<std::mutex> lk(g_misc_repair_state.mu);
            g_misc_repair_state.dismissed = true;
        }
        return HttpResponse::json("{\"ok\":true}");
    };
    auto h_post_misc_flash = [&](const HttpRequest& req) -> HttpResponse {
        json::Value v;
        if (!json::Parser::parse(req.body, v) || !v.is_obj()) {
            return HttpResponse::json("{\"ok\":false,\"error\":\"invalid json\"}", 400);
        }
        const bool confirmed = v.get("confirm") && v.get("confirm")->as_bool(false);
        if (!confirmed) {
            return HttpResponse::json("{\"ok\":false,\"error\":\"explicit user confirmation required\"}", 400);
        }
        std::string rev = v.get("revision") && v.get("revision")->is_str()
            ? v.get("revision")->as_str() : "";
        auto target = openstation::hw::parse_misc_revision(rev);
        if (target == openstation::hw::MiscTarget::None) {
            return HttpResponse::json("{\"ok\":false,\"error\":\"unknown hardware revision (use 0008_00052 or 00053)\"}", 400);
        }
        {
            std::lock_guard<std::mutex> lk(g_misc_repair_state.mu);
            if (g_misc_repair_state.flashing) {
                return HttpResponse::json("{\"ok\":false,\"error\":\"misc flash already in progress\"}", 409);
            }
            g_misc_repair_state.flashing = true;
            g_misc_repair_state.flash_status = "flashing";
            g_misc_repair_state.flash_error.clear();
        }
        auto rep = openstation::hw::flash_verified_misc_target(
            target,
            openstation::hw::MiscPaths{},
            /*allow_reboot=*/false);
        if (rep.action == openstation::hw::MiscRepairAction::Failed || !rep.wrote_flash) {
            {
                std::lock_guard<std::mutex> lk(g_misc_repair_state.mu);
                g_misc_repair_state.flashing = false;
                g_misc_repair_state.flash_status = "failed";
                g_misc_repair_state.flash_error = rep.detail;
            }
            json::Value er = json::Value::make_obj();
            er["ok"] = json::Value::make_bool(false);
            er["error"] = json::Value::make_str(rep.detail.empty() ? "misc flash failed" : rep.detail);
            return HttpResponse::json(er.dump(-1), 500);
        }
        {
            std::lock_guard<std::mutex> lk(g_misc_repair_state.mu);
            g_misc_repair_state.report = rep;
            g_misc_repair_state.initialized = true;
            g_misc_repair_state.dismissed = true;
            g_misc_repair_state.flash_status = "flashed_rebooting";
            g_misc_repair_state.flash_error.clear();
        }
        LOGW("Hardware", "User-confirmed misc flash complete (%s -> %s); rebooting...",
             openstation::hw::revision_id_for_target(target).c_str(), rep.target_dt_id.c_str());
        std::thread([]() {
            ::sync();
            std::this_thread::sleep_for(std::chrono::milliseconds(800));
            ::sync();
            const int rc = std::system("/system/bin/reboot >/dev/null 2>&1");
            if (rc != 0) {
                std::lock_guard<std::mutex> lk(g_misc_repair_state.mu);
                g_misc_repair_state.flashing = false;
                g_misc_repair_state.flash_status = "reboot_failed";
                g_misc_repair_state.flash_error = "Reboot command returned non-zero status";
            }
        }).detach();
        json::Value okr = json::Value::make_obj();
        okr["ok"] = json::Value::make_bool(true);
        okr["rebooting"] = json::Value::make_bool(true);
        okr["revision"] = json::Value::make_str(openstation::hw::revision_id_for_target(target));
        okr["targetDtId"] = json::Value::make_str(rep.target_dt_id);
        okr["detail"] = json::Value::make_str(rep.detail);
        return HttpResponse::json(okr.dump(-1));
    };
    auto h_post_leds_task_icon = [&](const HttpRequest& req) -> HttpResponse {
        json::Value v;
        if (!json::Parser::parse(req.body, v) || !v.is_obj()) {
            return HttpResponse::json("{\"error\":\"invalid json\"}", 400);
        }
        std::string icon = v.get("icon") ? v.get("icon")->as_str("star") : "star";
        std::string col = v.get("color") ? v.get("color")->as_str() : "";
        std::string pixels = v.get("pixels") ? v.get("pixels")->as_str() : "";
        int dur = v.get("durationMs") ? std::clamp(v.get("durationMs")->as_int(5500), 1200, 15000) : 5500;
        uint8_t r = 0, g = 220, b = 255;
        if (icon == "youtube") { r = 255; g = 42; b = 42; }
        else if (icon == "music") { r = 255; g = 200; b = 48; }
        else if (icon == "telegram") { r = 38; g = 178; b = 255; }
        else if (icon == "terminal") { r = 72; g = 240; b = 165; }
        if (!col.empty()) parse_hex_rgb(col, r, g, b);
        deps.leds.trigger_task_icon(icon, r, g, b, dur, pixels);
        json::Value resp = json::Value::make_obj();
        resp["ok"] = json::Value::make_bool(true);
        resp["icon"] = json::Value::make_str(icon);
        return HttpResponse::json(resp.dump(-1));
    };
    auto h_get_bootanim_status = [&](const HttpRequest& req) -> HttpResponse {
        return HttpResponse::json(deps.ota.get_bootanim_status_json().dump(-1));
    };
    auto h_post_bootanim_upload = [&](const HttpRequest& req) -> HttpResponse {
        BootAnimOpResult r = deps.ota.apply_uploaded_bootanimation(req.body.data(), req.body.size());
        if (r.ok) {
            DaemonConfig c;
            {
                std::lock_guard<std::mutex> lk(deps.cfg_mu);
                deps.cfg.ota.sync_bootanimation = false;
                c = deps.cfg;
            }
            deps.ota.update_config(c.ota);
            deps.save_cfg(c);
        }
        json::Value out = json::Value::make_obj();
        out["ok"] = json::Value::make_bool(r.ok);
        out["message"] = json::Value::make_str(r.message);
        out["bootanim"] = deps.ota.get_bootanim_status_json();
        return HttpResponse::json(out.dump(-1), r.ok ? 200 : 400);
    };
    auto h_post_bootanim_restore = [&](const HttpRequest& req) -> HttpResponse {
        BootAnimOpResult r = deps.ota.restore_stock_bootanimation();
        if (r.ok) {
            DaemonConfig c;
            {
                std::lock_guard<std::mutex> lk(deps.cfg_mu);
                deps.cfg.ota.sync_bootanimation = false;
                c = deps.cfg;
            }
            deps.ota.update_config(c.ota);
            deps.save_cfg(c);
        }
        json::Value out = json::Value::make_obj();
        out["ok"] = json::Value::make_bool(r.ok);
        out["message"] = json::Value::make_str(r.message);
        out["bootanim"] = deps.ota.get_bootanim_status_json();
        return HttpResponse::json(out.dump(-1), r.ok ? 200 : 400);
    };
    auto h_post_bootanim_install_ota = [&](const HttpRequest& req) -> HttpResponse {
        DaemonConfig c;
        {
            std::lock_guard<std::mutex> lk(deps.cfg_mu);
            deps.cfg.ota.sync_bootanimation = true;
            c = deps.cfg;
        }
        deps.ota.update_config(c.ota);
        deps.save_cfg(c);
        BootAnimOpResult r = deps.ota.install_openstation_bootanimation_sync();
        json::Value out = json::Value::make_obj();
        out["ok"] = json::Value::make_bool(r.ok);
        out["message"] = json::Value::make_str(r.message);
        out["bootanim"] = deps.ota.get_bootanim_status_json();
        out["ota"] = deps.ota.get_status_json();
        return HttpResponse::json(out.dump(-1), r.ok ? 200 : 400);
    };
    auto h_post_bootanim_preview = [&](const HttpRequest& req) -> HttpResponse {
        spawn_detached({
            "/system/bin/sh", "-c",
            "setprop service.bootanim.exit 0; setprop ctl.start bootanim; sleep 5; "
            "setprop service.bootanim.exit 1; sleep 1; setprop ctl.stop bootanim"
        });
        return HttpResponse::json("{\"ok\":true,\"message\":\"Предпросмотр заставки запущен на экране ТВ (5 сек)\"}");
    };
    auto h_post_screen_text = [&](const HttpRequest& req) -> HttpResponse {
        json::Value v;
        if (!json::Parser::parse(req.body, v) || !v.get("text") || !v.get("text")->is_str()) {
            return HttpResponse::json("{\"error\":\"missing text\"}", 400);
        }
        std::string txt = v.get("text")->as_str();
        int dur = v.get("durationMs") ? v.get("durationMs")->as_int(4000) : 4000;
        uint8_t r = static_cast<uint8_t>(std::clamp(v.get("r") ? v.get("r")->as_int(0) : 0, 0, 255));
        uint8_t g = static_cast<uint8_t>(std::clamp(v.get("g") ? v.get("g")->as_int(220) : 220, 0, 255));
        uint8_t b = static_cast<uint8_t>(std::clamp(v.get("b") ? v.get("b")->as_int(255) : 255, 0, 255));
        deps.leds.trigger_screen_text(txt, r, g, b, dur);
        return HttpResponse::json("{\"ok\":true}");
    };

    bind_route("post_led_calibrate", h_post_led_calibrate);
    bind_route("post_leds_recover", h_post_leds_recover);
    bind_route("get_misc_status", h_get_misc_status);
    bind_route("post_misc_dismiss", h_post_misc_dismiss);
    bind_route("post_misc_flash", h_post_misc_flash);
    bind_route("post_leds_task_icon", h_post_leds_task_icon);
    bind_route("get_bootanim_status", h_get_bootanim_status);
    bind_route("post_bootanim_upload", h_post_bootanim_upload);
    bind_route("post_bootanim_restore", h_post_bootanim_restore);
    bind_route("post_bootanim_install_ota", h_post_bootanim_install_ota);
    bind_route("post_bootanim_preview", h_post_bootanim_preview);
    bind_route("post_screen_text", h_post_screen_text);
}

}  // namespace openstation::api::legacy
