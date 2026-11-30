// Legacy HTTP API domain `input_bt`: handlers moved verbatim from main.cpp (M1 T-8), captured locals are now `deps.<name>`.
// Diff against the old main.cpp with `git diff --color-moved=plain --color-moved-ws=allow-indentation-change`.
#include "api/legacy/input_bt_deps.hpp"

#include "system/station_helpers.hpp"

#include <algorithm>
#include <functional>

namespace openstation::api::legacy {

void register_input_bt_routes(Router& router, InputBtDeps& deps) {
    auto bind_route = [&](const char* route_id, std::function<HttpResponse(const HttpRequest&)> fn) {
        router.bind_handler(route_id, [fn = std::move(fn)](const HttpRequest& r, const AuthContext&) { return fn(r); });
    };
    auto h_post_bluetooth_toggle = [&](const HttpRequest& req) -> HttpResponse {
        deps.toggle_bluetooth_mode();
        json::Value resp = json::Value::make_obj();
        resp["ok"] = json::Value::make_bool(true);
        resp["enabled"] = json::Value::make_bool(deps.bluetooth_enabled.load());
        resp["discoverable"] = json::Value::make_bool(deps.bluetooth_discoverable.load());
        return HttpResponse::json(resp.dump(-1));
    };
    auto h_post_bluetooth_discoverable = [&](const HttpRequest& req) -> HttpResponse {
        int dur = 300;
        json::Value v;
        if (json::Parser::parse(req.body, v) && v.is_obj() && v.get("durationSec")) {
            dur = v.get("durationSec")->as_int(300);
        }
        deps.apply_bluetooth_mode(true, true, dur);
        json::Value resp = json::Value::make_obj();
        resp["ok"] = json::Value::make_bool(true);
        resp["enabled"] = json::Value::make_bool(true);
        resp["discoverable"] = json::Value::make_bool(true);
        return HttpResponse::json(resp.dump(-1));
    };
    auto h_post_bluetooth_disable = [&](const HttpRequest& req) -> HttpResponse {
        deps.apply_bluetooth_mode(false, false, 0);
        json::Value resp = json::Value::make_obj();
        resp["ok"] = json::Value::make_bool(true);
        resp["enabled"] = json::Value::make_bool(false);
        resp["discoverable"] = json::Value::make_bool(false);
        return HttpResponse::json(resp.dump(-1));
    };
    auto h_post_bluetooth_adapter_state = [&](const HttpRequest& req) -> HttpResponse {
        json::Value v;
        if (!json::Parser::parse(req.body, v) || !v.is_obj() ||
            !v.get("enabled") || !v.get("enabled")->is_bool() ||
            !v.get("discoverable") || !v.get("discoverable")->is_bool()) {
            return HttpResponse::json("{\"error\":\"invalid adapter state\"}", 400);
        }
        bool enabled = v.get("enabled")->as_bool();
        bool discoverable = enabled && v.get("discoverable")->as_bool();
        deps.bluetooth_enabled.store(enabled);
        deps.bluetooth_discoverable.store(discoverable);
        if (!discoverable) deps.bt_discoverable_until_ms.store(0);
        return HttpResponse::json("{\"ok\":true}");
    };
    auto h_post_bluetooth_device_event = [&](const HttpRequest& req) -> HttpResponse {
        json::Value v;
        if (json::Parser::parse(req.body, v)) {
            std::string ev = v.get("event") ? v.get("event")->as_str("") : "";
            if (ev == "connected") {
                deps.leds.trigger_bluetooth_visual("connected", 5000);
                deps.leds.trigger_flash(40, 255, 195, 1100);
                deps.audio.play_bt_chime("connected");
            } else if (ev == "disconnected") {
                deps.leds.trigger_bluetooth_visual("disconnected", 3500);
                deps.leds.trigger_flash(255, 140, 90, 900);
                deps.audio.play_bt_chime("disconnected");
            }
        }
        return HttpResponse::json("{\"ok\":true}");
    };
    auto h_get_bluetooth_status = [&](const HttpRequest& req) -> HttpResponse {
        json::Value bt = json::Value::make_obj();
        bt["ok"] = json::Value::make_bool(true);
        bt["enabled"] = json::Value::make_bool(deps.bluetooth_enabled.load());
        bt["discoverable"] = json::Value::make_bool(deps.bluetooth_discoverable.load());
        bt["discoverableRemainingSec"] = json::Value::make_int(
            std::max<int64_t>(0, (deps.bt_discoverable_until_ms.load() - deps.steady_ms_now()) / 1000)
        );
        bt["deviceName"] = json::Value::make_str("OpenStation Max");
        return HttpResponse::json(bt.dump(-1));
    };
    auto h_post_remote_key = [&](const HttpRequest& req) -> HttpResponse {
        json::Value v;
        if (!json::Parser::parse(req.body, v)) {
            return HttpResponse::json("{\"error\":\"invalid json\"}", 400);
        }
        bool ok = false;
        if (auto* act = v.get("action"); act && act->is_str()) {
            if (act->as_str() == "home") {
                deps.trigger_go_home();
                ok = true;
            } else {
                ok = deps.uinput.send_android_action(act->as_str());
            }
        } else if (auto* kc = v.get("keycode"); kc && kc->is_num()) {
            ok = deps.uinput.send_key(kc->as_int());
        }
        return HttpResponse::json(ok ? "{\"ok\":true}" : "{\"ok\":false}");
    };
    auto h_post_remote_mouse = [&](const HttpRequest& req) -> HttpResponse {
        json::Value v;
        if (!json::Parser::parse(req.body, v)) {
            return HttpResponse::json("{\"error\":\"invalid json\"}", 400);
        }
        bool ok = true;
        int dx = v.get("dx") ? v.get("dx")->as_int(0) : 0;
        int dy = v.get("dy") ? v.get("dy")->as_int(0) : 0;
        if (dx != 0 || dy != 0) {
            ok &= deps.uinput.send_mouse_move(dx, dy);
        }
        if (auto* clk = v.get("click"); clk && clk->as_bool(false)) {
            int btn = v.get("button") ? v.get("button")->as_int(0) : 0;
            int cnt = v.get("count") ? v.get("count")->as_int(1) : 1;
            ok &= deps.uinput.send_mouse_click(btn, cnt);
        }
        if (auto* scr = v.get("scroll"); scr && scr->as_int(0) != 0) {
            ok &= deps.uinput.send_mouse_scroll(scr->as_int(0));
        }
        return HttpResponse::json(ok ? "{\"ok\":true}" : "{\"ok\":false}");
    };
    auto h_post_remote_find = [&](const HttpRequest& req) -> HttpResponse {
        json::Value payload = json::Value::make_obj();
        payload["cmd"] = json::Value::make_str("find_remote");
        bool sent = ensure_launcher_service_udp(8086) && send_udp_json(8086, payload.dump(-1));
        deps.leds.trigger_flash(232, 198, 134, 2200);
        deps.leds.trigger_screen_text("ПУЛЬТ!", 232, 198, 134, 4000);
        return HttpResponse::json(sent ? "{\"ok\":true}" : "{\"ok\":false,\"error\":\"launcher service unavailable\"}");
    };
    auto h_post_remote_pair = [&](const HttpRequest& req) -> HttpResponse {
        json::Value v;
        const bool force = (json::Parser::parse(req.body, v) && v.get("force"))
            ? v.get("force")->as_bool(true) : true;
        json::Value payload = json::Value::make_obj();
        payload["cmd"] = json::Value::make_str("pair_remote");
        payload["force"] = json::Value::make_bool(force);
        bool sent = ensure_launcher_service_udp(8086) && send_udp_json(8086, payload.dump(-1));
        deps.leds.trigger_flash(0, 212, 255, 1800);
        deps.leds.trigger_screen_text("BLE ПУЛЬТ", 0, 212, 255, 4000);
        return HttpResponse::json(sent ? "{\"ok\":true}" : "{\"ok\":false,\"error\":\"launcher service unavailable\"}");
    };
    auto h_post_remote_forget = [&](const HttpRequest& req) -> HttpResponse {
        json::Value payload = json::Value::make_obj();
        payload["cmd"] = json::Value::make_str("forget_remote");
        bool sent = ensure_launcher_service_udp(8086) && send_udp_json(8086, payload.dump(-1));
        deps.leds.trigger_flash(0, 212, 255, 1800);
        deps.leds.trigger_screen_text("BLE СБРОС", 0, 212, 255, 4000);
        return HttpResponse::json(sent ? "{\"ok\":true}" : "{\"ok\":false,\"error\":\"launcher service unavailable\"}");
    };
    auto h_post_remote_text = [&](const HttpRequest& req) -> HttpResponse {
        json::Value v;
        if (!json::Parser::parse(req.body, v) || !v.get("text")) {
            return HttpResponse::json("{\"error\":\"missing text\"}", 400);
        }
        dispatch_remote_text(v.get("text")->as_str());
        return HttpResponse::json("{\"ok\":true}");
    };
    auto h_post_remote_cec = [&](const HttpRequest& req) -> HttpResponse {
        json::Value v;
        if (!json::Parser::parse(req.body, v) || !v.get("cmd")) {
            return HttpResponse::json("{\"error\":\"missing cmd\"}", 400);
        }
        std::string act = normalize_cec_action(v.get("cmd")->as_str());
        exec_hdmi_cec_action(act);
        if (act == "wake") {
            deps.uinput.send_key(143); // KEY_WAKEUP
        }
        json::Value payload = json::Value::make_obj();
        payload["cmd"] = json::Value::make_str("cec");
        payload["action"] = json::Value::make_str(act);
        send_udp_json(8086, payload.dump(-1));
        return HttpResponse::json("{\"ok\":true}");
    };

    bind_route("post_bluetooth_toggle", h_post_bluetooth_toggle);
    bind_route("post_bluetooth_discoverable", h_post_bluetooth_discoverable);
    bind_route("post_bluetooth_disable", h_post_bluetooth_disable);
    bind_route("post_bluetooth_adapter_state", h_post_bluetooth_adapter_state);
    bind_route("post_bluetooth_device_event", h_post_bluetooth_device_event);
    bind_route("get_bluetooth_status", h_get_bluetooth_status);
    bind_route("post_remote_key", h_post_remote_key);
    bind_route("post_remote_mouse", h_post_remote_mouse);
    bind_route("post_remote_find", h_post_remote_find);
    bind_route("post_remote_pair", h_post_remote_pair);
    bind_route("post_remote_forget", h_post_remote_forget);
    bind_route("post_remote_text", h_post_remote_text);
    bind_route("post_remote_cec", h_post_remote_cec);
}

void handle_legacy_ws_command(InputBtDeps& deps, const std::string& ws_msg) {
    json::Value v;
    if (json::Parser::parse(ws_msg, v) && v.get("cmd")) {
        std::string cmd = v.get("cmd")->as_str();
        if (cmd == "key" && v.get("action")) {
            std::string act = v.get("action")->as_str();
            if (act == "home") deps.trigger_go_home();
            else deps.uinput.send_android_action(act);
        } else if (cmd == "mouse_move") {
            int dx = v.get("dx") ? v.get("dx")->as_int(0) : 0;
            int dy = v.get("dy") ? v.get("dy")->as_int(0) : 0;
            deps.uinput.send_mouse_move(dx, dy);
        } else if (cmd == "mouse_click") {
            int btn = v.get("button") ? v.get("button")->as_int(0) : 0;
            int cnt = v.get("count") ? v.get("count")->as_int(1) : 1;
            deps.uinput.send_mouse_click(btn, cnt);
        } else if (cmd == "mouse_scroll") {
            int dy = v.get("dy") ? v.get("dy")->as_int(0) : 0;
            deps.uinput.send_mouse_scroll(dy);
        } else if (cmd == "mute_toggle") {
            deps.toggle_mic_mute_state(false, nullptr);
        }
    }
}

}  // namespace openstation::api::legacy
