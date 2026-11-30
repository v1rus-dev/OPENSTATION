// Legacy HTTP API domain `status_config`: handlers moved verbatim from main.cpp (M1 T-8), captured locals are now `deps.<name>`.
// Diff against the old main.cpp with `git diff --color-moved=plain --color-moved-ws=allow-indentation-change`.
#include "api/legacy/status_config_deps.hpp"

#include "net/web_tools.hpp"
#include "system/station_helpers.hpp"
#include "utils/logger.hpp"

#include <algorithm>
#include <cstdlib>
#include <ctime>
#include <functional>
#include <mutex>

namespace openstation::api::legacy {

void register_status_config_routes(Router& router, StatusConfigDeps& deps) {
    auto bind_route = [&](const char* route_id, std::function<HttpResponse(const HttpRequest&)> fn) {
        router.bind_handler(route_id, [fn = std::move(fn)](const HttpRequest& r, const AuthContext&) { return fn(r); });
    };
    auto h_get_status = [&](const HttpRequest& req) -> HttpResponse {
        return HttpResponse::json(deps.build_status_json().dump(-1));
    };
    auto h_get_capabilities = [&](const HttpRequest& req) -> HttpResponse {
        using json::Value;
        Value cap = Value::make_obj();
        cap["firmwareVersion"] = Value::make_str(deps.kFirmwareVersion);
        Value voices = Value::make_arr();
        struct VoiceMeta { const char* id; const char* label; const char* gender; };
        static constexpr VoiceMeta kVoices[] = {
            {"Aoede", "Аойда · мягкий, естественный", "female"},
            {"Kore", "Кора · уверенный, тёплый", "female"},
            {"Leda", "Леда · звонкий, молодой", "female"},
            {"Zephyr", "Зефир · лёгкий, дружелюбный", "female"},
            {"Puck", "Пак · живой, энергичный", "male"},
            {"Charon", "Харон · глубокий, спокойный", "male"},
            {"Fenrir", "Фенрир · выразительный, низкий", "male"},
            {"Orus", "Орус · твёрдый, ровный", "male"}
        };
        for (const auto& vm : kVoices) {
            Value o = Value::make_obj();
            o["id"] = Value::make_str(vm.id);
            o["label"] = Value::make_str(vm.label);
            o["gender"] = Value::make_str(vm.gender);
            voices.push(std::move(o));
        }
        cap["voices"] = std::move(voices);
        auto make_str_arr = [](std::initializer_list<const char*> items) {
            Value a = Value::make_arr();
            for (const char* s : items) a.push(Value::make_str(s));
            return a;
        };
        cap["audioRoutes"] = make_str_arr({"auto", "speakers", "headphones", "both", "hdmi"});
        cap["eqPresets"] = make_str_arr({"balanced", "flat", "bass_boost", "vocal", "night", "rock", "electronic", "custom"});
        cap["ledModes"] = make_str_arr({"off", "solid", "breathe", "rainbow", "spinner", "music", "voice"});
        cap["screenModes"] = make_str_arr({"off", "clock", "text", "spectrum", "snake"});
        cap["clockStyles"] = make_str_arr({"classic", "minimal", "bold", "seconds", "binary", "neon", "retro", "matrix", "yandex1", "yandex2", "yandex3"});
        cap["visualizerStyles"] = make_str_arr({"pulse_bars", "beat_wave", "bass_nova", "mirror_meter", "spark_burst", "vu_plasma", "track_title", "stock_wave", "stock_pads", "stock_bricks", "stock_fluid"});
        cap["inputActions"] = make_str_arr({"assistant", "play_pause", "next", "prev", "mic_mute", "led_cycle", "bt_toggle", "launcher", "stop_alarm", "vol_up", "vol_down", "none"});
        return HttpResponse::json(cap.dump(-1));
    };
    auto h_post_config = [&](const HttpRequest& req) -> HttpResponse {
        json::Value v;
        if (!json::Parser::parse(req.body, v)) {
            return HttpResponse::json("{\"error\":\"invalid json\"}", 400);
        }
        std::lock_guard<std::mutex> apply_lk(deps.config_apply_mu);
        DaemonConfig c;
        {
            std::lock_guard<std::mutex> lk(deps.cfg_mu);
            const std::string prev_name = deps.cfg.assistant.name;
            const std::string prev_kws = deps.cfg.assistant.kws_keywords;
            // AC-6: `before` is taken under cfg_mu ahead of from_json; the destination
            // binding runs under the same lock, ahead of apply_hw_config below.
            const DaemonConfig before = deps.cfg;
            deps.cfg.from_json(v);
            apply_secret_bindings(before, deps.cfg, v);
            if (deps.cfg.assistant.name != prev_name && deps.cfg.assistant.kws_keywords == prev_kws) {
                deps.cfg.assistant.kws_keywords = deps.cfg.assistant.name;
                deps.cfg.sanitize_and_validate();
            }
            c = deps.cfg;
        }
        deps.apply_hw_config(c, deps.inputs.headphone_plugged());
        {
            std::lock_guard<std::mutex> lk(deps.cfg_mu);
            c = deps.cfg;
        }
        deps.save_cfg(c);
        return HttpResponse::json(deps.build_status_json().dump(-1));
    };
    auto h_get_weather = [&](const HttpRequest& req) -> HttpResponse {
        std::string city = url_decode_str(get_query_param(req.query, "city"));
        int days = 3;
        std::string ds = get_query_param(req.query, "days");
        if (!ds.empty()) days = std::clamp(atoi(ds.c_str()), 1, 3);
        bool silent = (get_query_param(req.query, "silent") == "1");

        std::string fb_city;
        double fb_lat = 0.0, fb_lon = 0.0;
        bool auto_det = true;
        {
            std::lock_guard<std::mutex> lk(deps.cfg_mu);
            auto_det = deps.cfg.location.auto_detect;
            fb_city = !deps.cfg.location.city.empty() ? deps.cfg.location.city : deps.cfg.location.resolved_city;
            if (deps.cfg.location.city.empty()) {
                fb_lat = deps.cfg.location.lat;
                fb_lon = deps.cfg.location.lon;
            }
        }
        if (city.empty() && fb_city.empty() && fb_lat == 0.0 && fb_lon == 0.0 && auto_det) {
            GeoLocationResult geo = detect_location_by_ip(&g_stop);
            if (geo.ok) {
                fb_city = geo.city;
                fb_lat = geo.lat;
                fb_lon = geo.lon;
                DaemonConfig c;
                {
                    std::lock_guard<std::mutex> lk(deps.cfg_mu);
                    deps.cfg.location.resolved_city = geo.city;
                    deps.cfg.location.resolved_country = geo.country;
                    deps.cfg.location.resolved_epoch = static_cast<int64_t>(std::time(nullptr));
                    if (deps.cfg.location.city.empty()) {
                        deps.cfg.location.lat = geo.lat;
                        deps.cfg.location.lon = geo.lon;
                    }
                    deps.cfg.sanitize_and_validate();
                    c = deps.cfg;
                }
                deps.save_cfg(c);
                deps.push_style_sync_to_launcher(c);
            }
        }
        json::Value wres = tool_get_weather(city, days, fb_lat, fb_lon, fb_city, &g_stop);
        if (wres.get("ok") && wres.get("ok")->as_bool(false)) {
            deps.trigger_weather_visuals(wres, !silent);
        }
        return HttpResponse::json(wres.dump(-1), (wres.get("ok") && wres.get("ok")->as_bool(false)) ? 200 : 502);
    };
    auto h_post_location_detect = [&](const HttpRequest& req) -> HttpResponse {
        GeoLocationResult geo = detect_location_by_ip(&g_stop);
        if (!geo.ok) {
            json::Value err = json::Value::make_obj();
            err["ok"] = json::Value::make_bool(false);
            err["error"] = json::Value::make_str(geo.error.empty() ? "IP geolocation failed" : geo.error);
            return HttpResponse::json(err.dump(-1), 502);
        }
        DaemonConfig c;
        {
            std::lock_guard<std::mutex> lk(deps.cfg_mu);
            deps.cfg.location.auto_detect = true;
            deps.cfg.location.city.clear();
            deps.cfg.location.resolved_city = geo.city;
            deps.cfg.location.resolved_country = geo.country;
            deps.cfg.location.resolved_epoch = static_cast<int64_t>(std::time(nullptr));
            deps.cfg.location.lat = geo.lat;
            deps.cfg.location.lon = geo.lon;
            deps.cfg.sanitize_and_validate();
            c = deps.cfg;
        }
        deps.save_cfg(c);
        deps.push_style_sync_to_launcher(c);
        json::Value out = json::Value::make_obj();
        out["ok"] = json::Value::make_bool(true);
        out["city"] = json::Value::make_str(geo.city);
        out["country"] = json::Value::make_str(geo.country);
        out["lat"] = json::Value::make_num(geo.lat);
        out["lon"] = json::Value::make_num(geo.lon);
        out["location"] = c.to_json()["location"];
        return HttpResponse::json(out.dump(-1));
    };
    auto h_get_logs = [&](const HttpRequest& req) -> HttpResponse {
        json::Value arr = json::Value::make_arr();
        for (const auto& l : Logger::instance().recent(150)) {
            arr.push(json::Value::make_str(l));
        }
        json::Value out = json::Value::make_obj();
        out["logs"] = std::move(arr);
        return HttpResponse::json(out.dump(-1));
    };

    bind_route("get_status", h_get_status);
    bind_route("get_capabilities", h_get_capabilities);
    bind_route("post_config", h_post_config);
    bind_route("get_weather", h_get_weather);
    bind_route("post_location_detect", h_post_location_detect);
    bind_route("get_logs", h_get_logs);
}

}  // namespace openstation::api::legacy
