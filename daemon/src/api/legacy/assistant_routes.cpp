// Legacy HTTP API domain `assistant`: handlers moved verbatim from main.cpp (M1 T-8), captured locals are now `deps.<name>`.
// Diff against the old main.cpp with `git diff --color-moved=plain --color-moved-ws=allow-indentation-change`.
#include "api/legacy/assistant_deps.hpp"

#include "plugins/plugin_manager.hpp"
#include "system/station_helpers.hpp"

#include <algorithm>
#include <cmath>
#include <ctime>
#include <functional>
#include <mutex>

namespace openstation::api::legacy {

void register_assistant_routes(Router& router, AssistantDeps& deps) {
    auto bind_route = [&](const char* route_id, std::function<HttpResponse(const HttpRequest&)> fn) {
        router.bind_handler(route_id, [fn = std::move(fn)](const HttpRequest& r, const AuthContext&) { return fn(r); });
    };
    auto h_post_wyoming_trigger = [&](const HttpRequest& req) -> HttpResponse {
        int dur = 6000;
        json::Value v;
        if (json::Parser::parse(req.body, v) && v.get("duration")) {
            dur = v.get("duration")->as_int(6000);
        }
        deps.wyoming.trigger_button_session(dur);
        return HttpResponse::json("{\"ok\":true}");
    };
    auto h_post_assistant_trigger = [&](const HttpRequest& req) -> HttpResponse {
        std::string reason = "webui";
        std::string keyword = "stock";
        bool wake = false;
        json::Value v;
        if (json::Parser::parse(req.body, v)) {
            if (v.get("reason") && v.get("reason")->is_str()) {
                reason = v.get("reason")->as_str();
            }
            if (v.get("wake") && v.get("wake")->is_bool()) {
                wake = v.get("wake")->as_bool(false);
            }
            if (v.get("keyword") && v.get("keyword")->is_str()) {
                keyword = v.get("keyword")->as_str();
            }
        }
        bool ok = wake ? deps.assistant.trigger_wake_session(keyword)
                       : deps.assistant.trigger_session(reason);
        return HttpResponse::json(ok ? "{\"ok\":true}" : "{\"ok\":false}", ok ? 200 : 400);
    };
    auto h_post_assistant_stop = [&](const HttpRequest& req) -> HttpResponse {
        deps.assistant.stop_session("webui_stop");
        return HttpResponse::json("{\"ok\":true}");
    };
    auto h_post_assistant_text = [&](const HttpRequest& req) -> HttpResponse {
        json::Value v;
        if (!json::Parser::parse(req.body, v) || !v.get("text") || !v.get("text")->is_str()) {
            return HttpResponse::json("{\"error\":\"missing text\"}", 400);
        }
        bool ok = deps.assistant.send_text_prompt(v.get("text")->as_str());
        return HttpResponse::json(ok ? "{\"ok\":true}" : "{\"ok\":false}", ok ? 200 : 400);
    };
    auto h_post_assistant_update_announcement = [&](const HttpRequest& req) -> HttpResponse {
        if (read_first_line(deps.kPostOtaWizardPath).empty())
            return HttpResponse::json("{\"ok\":false}", 409);
        json::Value v;
        if (!json::Parser::parse(req.body, v) || !v.get("text") || !v.get("text")->is_str())
            return HttpResponse::json("{\"ok\":false}", 400);
        const std::string text = v.get("text")->as_str();
        if (text.empty() || text.size() > 1800)
            return HttpResponse::json("{\"ok\":false}", 400);
        const std::string prompt = "Прочитай вслух только следующее сообщение, без дополнений: " + text;
        bool ok = deps.assistant.announce_update(prompt);
        return HttpResponse::json(ok ? "{\"ok\":true}" : "{\"ok\":false}", ok ? 200 : 409);
    };
    auto h_post_assistant_test = [&](const HttpRequest& req) -> HttpResponse {
        json::Value v;
        json::Parser::parse(req.body, v);
        DaemonConfig c;
        {
            std::lock_guard<std::mutex> lk(deps.cfg_mu);
            c = deps.cfg;
        }
        std::string key = c.assistant.gemini_api_key;
        const std::string model = "gemini-3.8-live";
        std::string proxy = c.assistant.gemini_proxy_host;
        if (gemini_probe_requires_key(c.assistant.gemini_proxy_host, v)) {
            // AC-6: the stored key must not be sent to a proxy the user has not confirmed.
            return HttpResponse::json("{\"error\":\"proxy_requires_key\"}", 400);
        }
        if (v.is_obj()) {
            if (const auto* k = v.get("geminiApiKey"); k && k->is_str() && !trim_ws_copy(k->as_str()).empty()) {
                key = k->as_str();
            }
            if (const auto* p = v.get("geminiProxyHost"); p && p->is_str()) {
                proxy = p->as_str();
            }
        }
        json::Value pr = probe_gemini_live_json(key, model, proxy);
        return HttpResponse::json(pr.dump(-1), 200);
    };
    auto h_post_assistant_agent_mode = [&](const HttpRequest& req) -> HttpResponse {
        json::Value v;
        if (!json::Parser::parse(req.body, v) || !v.is_obj()) {
            return HttpResponse::json("{\"error\":\"invalid json\"}", 400);
        }
        const auto* en = v.get("enabled") ? v.get("enabled") : v.get("agentMode");
        if (!en || !en->is_bool()) {
            return HttpResponse::json("{\"error\":\"enabled boolean required\"}", 400);
        }
        std::lock_guard<std::mutex> apply_lk(deps.config_apply_mu);
        DaemonConfig c;
        {
            std::lock_guard<std::mutex> lk(deps.cfg_mu);
            deps.cfg.assistant.agent_mode = en->as_bool(false);
            deps.cfg.sanitize_and_validate();
            c = deps.cfg;
        }
        deps.assistant.update_config(c.assistant);
        deps.push_style_sync_to_launcher(c);
        deps.save_cfg(c);
        deps.leds.trigger_task_icon(c.assistant.agent_mode ? "terminal" : "check",
                               c.assistant.agent_mode ? 72 : 120,
                               c.assistant.agent_mode ? 240 : 215,
                               c.assistant.agent_mode ? 165 : 255,
                               3200);
        json::Value resp = json::Value::make_obj();
        resp["ok"] = json::Value::make_bool(true);
        resp["agentMode"] = json::Value::make_bool(c.assistant.agent_mode);
        return HttpResponse::json(resp.dump(-1));
    };
    // GET/POST /api/timers and POST /api/timers/cancel; `cancel` replaces the former path check.
    auto h_timers = [&](const HttpRequest& req, bool cancel) -> HttpResponse {
        json::Value out = json::Value::make_obj();
        if (req.method == "POST") {
            json::Value v;
            if (!json::Parser::parse(req.body, v) || !v.is_obj()) {
                return HttpResponse::json("{\"error\":\"invalid json\"}", 400);
            }
            if (!cancel) {
                const auto* s = v.get("seconds");
                int sec = (s && s->is_num()) ? s->as_int(0) : 0;
                if (sec < 1 || sec > 86400) {
                    return HttpResponse::json("{\"error\":\"seconds must be 1..86400\"}", 400);
                }
                std::string label = (v.get("label") && v.get("label")->is_str()) ? v.get("label")->as_str() : "";
                utf8_truncate(label, 64);
                int id = deps.timers.set_timer(sec, label);
                deps.leds.trigger_flash(255, 165, 0, 500);
                out["id"] = json::Value::make_int(id);
            } else {
                const auto* t = v.get("id");
                std::string target;
                if (t && t->is_num()) target = std::to_string(t->as_int(0));
                else if (t && t->is_str()) target = trim_ws_copy(t->as_str());
                if (target.empty()) {
                    return HttpResponse::json("{\"error\":\"missing id\"}", 400);
                }
                out["removed"] = json::Value::make_int(deps.timers.cancel_timer(target));
            }
            out["ok"] = json::Value::make_bool(true);
        } else if (req.method != "GET" || cancel) {
            return HttpResponse::json("{\"error\":\"method not allowed\"}", 405);
        }
        out["timers"] = deps.timers.list_timers_json();
        return HttpResponse::json(out.dump(-1));
    };
    auto h_get_alarms = [&](const HttpRequest& req) -> HttpResponse {
        DaemonConfig c;
        {
            std::lock_guard<std::mutex> lk(deps.cfg_mu);
            c = deps.cfg;
        }
        json::Value out = json::Value::make_obj();
        out["alarms"] = c.to_json()["alarms"];
        out["ringingAlarm"] = deps.ringing_alarm_json();
        return HttpResponse::json(out.dump(-1));
    };
    auto h_post_alarms = [&](const HttpRequest& req) -> HttpResponse {
        json::Value v;
        const json::Value* arr = nullptr;
        if (!json::Parser::parse(req.body, v) || !(arr = v.get("alarms")) || !arr->is_arr()) {
            return HttpResponse::json("{\"error\":\"missing alarms array\"}", 400);
        }
        DaemonConfig parsed;
        json::Value patch = json::Value::make_obj();
        patch["alarms"] = *arr;
        parsed.from_json(patch);
        if (parsed.alarms.size() != std::min<size_t>(arr->arr_val.size(), 20)) {
            return HttpResponse::json("{\"error\":\"invalid alarm (time must be HH:MM)\"}", 400);
        }
        DaemonConfig c;
        {
            std::lock_guard<std::mutex> lk(deps.cfg_mu);
            deps.cfg.alarms = parsed.alarms;
            c = deps.cfg;
        }
        deps.save_cfg(c);
        {
            std::lock_guard<std::mutex> lk(deps.alarm_mu);
            deps.snoozed_alarms.clear();
        }
        json::Value out = json::Value::make_obj();
        out["ok"] = json::Value::make_bool(true);
        out["alarms"] = c.to_json()["alarms"];
        return HttpResponse::json(out.dump(-1));
    };
    // POST /api/alarms/stop and /api/alarms/snooze; `snooze` replaces the former path check.
    auto h_alarms_stop = [&](const HttpRequest& req, bool snooze) -> HttpResponse {
        RingingAlarm stopped;
        if (!deps.stop_ringing_alarm(stopped)) {
            return HttpResponse::json("{\"ok\":false,\"error\":\"not_ringing\"}");
        }
        json::Value out = json::Value::make_obj();
        out["ok"] = json::Value::make_bool(true);
            if (snooze) {
                int minutes = 5;
                json::Value v;
                if (json::Parser::parse(req.body, v) && v.get("minutes") && v.get("minutes")->is_num()) {
                    minutes = std::clamp(v.get("minutes")->as_int(5), 1, 60);
                }
                if (stopped.is_timer) {
                    const int tid = deps.timers.set_timer(minutes * 60, stopped.label);
                    out["timerId"] = json::Value::make_int(tid);
                    out["snoozeMinutes"] = json::Value::make_int(minutes);
                } else {
                    SnoozedAlarm s;
                    s.alarm.id = stopped.id;
                    s.alarm.label = stopped.label;
                    s.alarm.time = stopped.time;
                    s.alarm.sound = stopped.sound;
                    s.fire_epoch = std::time(nullptr) + minutes * 60;
                    {
                        std::lock_guard<std::mutex> lk(deps.alarm_mu);
                        deps.snoozed_alarms.push_back(s);
                    }
                    out["snoozeMinutes"] = json::Value::make_int(minutes);
                    out["fireEpoch"] = json::Value::make_int(static_cast<int64_t>(s.fire_epoch));
                }
            }
        out["id"] = json::Value::make_int(stopped.id);
        out["ringingAlarm"] = json::Value::make_null();
        return HttpResponse::json(out.dump(-1));
    };
    // GET /api/ha/states and POST /api/ha/service; `service` replaces the former path check.
    auto h_ha = [&](const HttpRequest& req, bool service) -> HttpResponse {
        static const char* kHaDomains[] = {"light", "switch", "fan", "cover", "climate", "vacuum",
                                           "media_player", "scene", "script", "sensor", "binary_sensor"};
        auto ha_domain_ok = [](const std::string& d) {
            for (const char* x : kHaDomains) if (d == x) return true;
            return false;
        };
        auto err_json = [](const std::string& code, const std::string& detail, int http_code) {
            json::Value e = json::Value::make_obj();
            e["ok"] = json::Value::make_bool(false);
            e["error"] = json::Value::make_str(code);
            if (!detail.empty()) e["detail"] = json::Value::make_str(detail);
            return HttpResponse::json(e.dump(-1), http_code);
        };
        HomeAssistantConfig ha;
        {
            std::lock_guard<std::mutex> lk(deps.cfg_mu);
            ha = deps.cfg.home_assistant;
        }
        if (ha.url.empty() || ha.token.empty()) return err_json("not_configured", "", 200);
        if (ha.url.rfind("http://", 0) != 0 && ha.url.rfind("https://", 0) != 0) {
            return err_json("bad_url", "homeAssistant.url must start with http:// or https://", 200);
        }

        HttpClientRequest hreq;
        hreq.timeout_ms = 5000;
        hreq.max_redirects = 0; // never forward the bearer token elsewhere
        hreq.max_body_bytes = 4 * 1024 * 1024;
        hreq.headers["Authorization"] = "Bearer " + ha.token;
        hreq.headers["Accept"] = "application/json";

        if (service) {
            json::Value v;
            if (!json::Parser::parse(req.body, v) || !v.is_obj()) {
                return HttpResponse::json("{\"error\":\"invalid json\"}", 400);
            }
            auto str_of = [&](const char* k) {
                const auto* x = v.get(k);
                return (x && x->is_str()) ? x->as_str() : std::string();
            };
            auto charset_ok = [](const std::string& s, bool allow_dot_digits) {
                if (s.empty() || s.size() > 128) return false;
                for (char ch : s) {
                    bool ok = (ch >= 'a' && ch <= 'z') || ch == '_' ||
                              (allow_dot_digits && ((ch >= '0' && ch <= '9') || ch == '.'));
                    if (!ok) return false;
                }
                return true;
            };
            std::string domain = str_of("domain"), service = str_of("service"), entity = str_of("entity_id");
            if (!(ha_domain_ok(domain) || domain == "homeassistant")) {
                return HttpResponse::json("{\"error\":\"domain not allowed\"}", 400);
            }
            if (!charset_ok(service, false)) {
                return HttpResponse::json("{\"error\":\"invalid service\"}", 400);
            }
            if (!charset_ok(entity, true) || entity.find('.') == std::string::npos) {
                return HttpResponse::json("{\"error\":\"invalid entity_id\"}", 400);
            }
            json::Value body = json::Value::make_obj();
            if (const auto* d = v.get("data"); d && d->is_obj()) body = *d;
            body["entity_id"] = json::Value::make_str(entity);
            hreq.method = "POST";
            hreq.url = ha.url + "/api/services/" + domain + "/" + service;
            hreq.body = body.dump(-1);
        } else {
            hreq.method = "GET";
            hreq.url = ha.url + "/api/states";
        }

        HttpClientResponse hres = http_perform(hreq);
        if (!hres.ok) return err_json("network", hres.error, 502);
        if (hres.status_code == 401 || hres.status_code == 403) return err_json("unauthorized", "", 502);
        if (hres.status_code < 200 || hres.status_code >= 300) {
            return err_json("http_" + std::to_string(hres.status_code), hres.body.substr(0, 200), 502);
        }

        json::Value out = json::Value::make_obj();
        out["ok"] = json::Value::make_bool(true);
        if (service) {
            out["status"] = json::Value::make_int(hres.status_code);
            return HttpResponse::json(out.dump(-1));
        }

        json::Value states;
        if (!json::Parser::parse(hres.body, states) || !states.is_arr()) {
            return err_json("bad_response", hres.truncated ? "response too large" : "", 502);
        }
        json::Value ents = json::Value::make_arr();
        for (const auto& st : states.arr_val) {
            const auto* eid = st.get("entity_id");
            if (!eid || !eid->is_str()) continue;
            std::string id = eid->as_str();
            std::string domain = id.substr(0, id.find('.'));
            if (!ha_domain_ok(domain)) continue;
            static const json::Value kEmptyObj = json::Value::make_obj();
            const json::Value* attrs = st.get("attributes");
            if (!attrs || !attrs->is_obj()) attrs = &kEmptyObj;
            auto attr_str = [&](const char* k) {
                const auto* x = attrs->get(k);
                return (x && x->is_str()) ? x->as_str() : std::string();
            };
            std::string dc = attr_str("device_class");
            if (domain == "sensor" && dc != "temperature" && dc != "humidity") continue;
            if (domain == "binary_sensor" && dc != "door" && dc != "window" && dc != "motion") continue;
            json::Value e = json::Value::make_obj();
            e["entity_id"] = json::Value::make_str(id);
            e["domain"] = json::Value::make_str(domain);
            std::string name = attr_str("friendly_name");
            e["name"] = json::Value::make_str(name.empty() ? id : name);
            e["state"] = json::Value::make_str(st.get("state") ? st.get("state")->as_str() : "");
            std::string area = attr_str("area");
            e["area"] = json::Value::make_str(area.empty() ? attr_str("area_id") : area);
            if (const auto* b = attrs->get("brightness"); domain == "light" && b && b->is_num()) {
                e["brightness_pct"] = json::Value::make_int(std::lround(b->as_double(0.0) / 255.0 * 100.0));
            }
            std::string unit = attr_str("unit_of_measurement");
            if (!unit.empty()) e["unit"] = json::Value::make_str(unit);
            e["device_class"] = json::Value::make_str(dc);
            ents.push(std::move(e));
        }
        out["entities"] = std::move(ents);
        return HttpResponse::json(out.dump(-1));
    };

    bind_route("post_wyoming_trigger", h_post_wyoming_trigger);
    bind_route("post_assistant_trigger", h_post_assistant_trigger);
    bind_route("post_assistant_stop", h_post_assistant_stop);
    bind_route("post_assistant_text", h_post_assistant_text);
    bind_route("post_assistant_update_announcement", h_post_assistant_update_announcement);
    bind_route("post_assistant_test", h_post_assistant_test);
    bind_route("post_assistant_agent_mode", h_post_assistant_agent_mode);
    bind_route("get_timers", [h_timers](const HttpRequest& r) { return h_timers(r, false); });
    bind_route("post_timers", [h_timers](const HttpRequest& r) { return h_timers(r, false); });
    bind_route("post_timers_cancel", [h_timers](const HttpRequest& r) { return h_timers(r, true); });
    bind_route("get_alarms", h_get_alarms);
    bind_route("post_alarms", h_post_alarms);
    bind_route("post_alarms_stop", [h_alarms_stop](const HttpRequest& r) { return h_alarms_stop(r, false); });
    bind_route("post_alarms_snooze", [h_alarms_stop](const HttpRequest& r) { return h_alarms_stop(r, true); });
    bind_route("get_ha_states", [h_ha](const HttpRequest& r) { return h_ha(r, false); });
    bind_route("post_ha_service", [h_ha](const HttpRequest& r) { return h_ha(r, true); });
}

}  // namespace openstation::api::legacy
