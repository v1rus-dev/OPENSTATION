// Legacy HTTP API domain `music_audio`: handlers moved verbatim from main.cpp (M1 T-8), captured locals are now `deps.<name>`.
// Diff against the old main.cpp with `git diff --color-moved=plain --color-moved-ws=allow-indentation-change`.
#include "api/legacy/music_audio_deps.hpp"

#include <algorithm>
#include <chrono>
#include <cstdlib>
#include <functional>
#include <mutex>

namespace openstation::api::legacy {

void register_music_audio_routes(Router& router, MusicAudioDeps& deps) {
    auto bind_route = [&](const char* route_id, std::function<HttpResponse(const HttpRequest&)> fn) {
        router.bind_handler(route_id, [fn = std::move(fn)](const HttpRequest& r, const AuthContext&) { return fn(r); });
    };
    auto h_any_music_spotify_prefix = [&](const HttpRequest& req) -> HttpResponse {
        return deps.spotify_music.handle(req);
    };
    // POST /api/music/spotify/command: the same call plus the former post-processing of `command` (pause the
    // other player on play/resume). It used to be a path check inside the shared prefix branch.
    auto h_post_music_spotify_command = [&](const HttpRequest& req) -> HttpResponse {
        auto response = deps.spotify_music.handle(req);
        if (response.status == 200) {
            json::Value input;
            if (json::Parser::parse(req.body, input)) {
                const auto* action = input.get("action");
                if (action && (action->as_str() == "play" || action->as_str() == "resume"))
                    send_udp_json(8086, "{\"cmd\":\"action\",\"action\":\"PAUSE\"}");
            }
        }
        return response;
    };
    auto h_get_music_receivers = [&](const HttpRequest& req) -> HttpResponse {
        return HttpResponse::json(deps.media_receivers.get_all_status().dump(-1));
    };
    auto h_post_music_receivers = [&](const HttpRequest& req) -> HttpResponse {
        return deps.media_receivers.handle_post(req, {});
    };
    auto h_post_audio_eq = [&](const HttpRequest& req) -> HttpResponse {
        json::Value v;
        if (!json::Parser::parse(req.body, v) || !v.is_obj()) {
            return HttpResponse::json("{\"error\":\"invalid json\"}", 400);
        }
        std::lock_guard<std::mutex> apply_lk(deps.config_apply_mu);
        DaemonConfig c;
        {
            std::lock_guard<std::mutex> lk(deps.cfg_mu);
            bool preset_given = false;
            bool bands_given = false;
            bool bass_given = false;
            std::string next_preset = deps.cfg.audio.eq_preset;
            if (const auto* p = v.get("preset"); p && p->is_str()) {
                if (!is_valid_eq_preset(p->as_str())) {
                    return HttpResponse::json("{\"error\":\"invalid preset\"}", 400);
                }
                next_preset = p->as_str();
                deps.cfg.audio.eq_preset = next_preset;
                preset_given = true;
            }
            if (const auto* eb = v.get("bands") ? v.get("bands") : v.get("eqBands");
                eb && eb->is_arr() && !eb->arr_val.empty()) {
                for (size_t i = 0; i < 10 && i < eb->arr_val.size(); ++i) {
                    deps.cfg.audio.eq_bands[i] = std::clamp(static_cast<float>(eb->arr_val[i].as_double(0.0)), -12.0f, 12.0f);
                }
                bands_given = true;
            }
            if (const auto* bb = v.get("bassBoost"); bb && bb->is_num()) {
                deps.cfg.audio.bass_boost = std::clamp(bb->as_int(deps.cfg.audio.bass_boost), 0, 100);
                bass_given = true;
            }
            if (preset_given && next_preset != "custom" && !bands_given) {
                int def_bass = deps.cfg.audio.bass_boost;
                apply_eq_preset_defaults(next_preset, deps.cfg.audio.eq_bands, def_bass);
                if (!bass_given) deps.cfg.audio.bass_boost = def_bass;
            } else if ((bands_given || bass_given) && !preset_given) {
                deps.cfg.audio.eq_preset = "custom";
            }
            deps.cfg.sanitize_and_validate();
            c = deps.cfg;
        }
        deps.audio.update_config(c.audio);
        deps.push_eq_to_launcher(c);
        deps.push_style_sync_to_launcher(c);
        deps.save_cfg(c);
        json::Value out = json::Value::make_obj();
        out["ok"] = json::Value::make_bool(true);
        out["preset"] = json::Value::make_str(c.audio.eq_preset);
        out["bassBoost"] = json::Value::make_int(c.audio.bass_boost);
        json::Value eb = json::Value::make_arr();
        for (float g : c.audio.eq_bands) eb.push(json::Value::make_num(g));
        out["eqBands"] = std::move(eb);
        return HttpResponse::json(out.dump(-1));
    };
    auto h_post_audio_route = [&](const HttpRequest& req) -> HttpResponse {
        json::Value v;
        if (json::Parser::parse(req.body, v) && v.get("route") && v.get("route")->is_str()) {
            std::string route = v.get("route")->as_str();
            if (!is_valid_output_route(route)) {
                return HttpResponse::json("{\"error\":\"invalid route\"}", 400);
            }
            std::lock_guard<std::mutex> apply_lk(deps.config_apply_mu);
            DaemonConfig c;
            {
                std::lock_guard<std::mutex> lk(deps.cfg_mu);
                deps.cfg.audio.output_route = route;
            }
            deps.reapply_current_volume_and_route(true, true);
            {
                std::lock_guard<std::mutex> lk(deps.cfg_mu);
                c = deps.cfg;
            }
            deps.save_cfg(c);
            return HttpResponse::json("{\"ok\":true}");
        }
        return HttpResponse::json("{\"error\":\"missing route\"}", 400);
    };
    auto h_post_audio_reload_eq = [&](const HttpRequest& req) -> HttpResponse {
        std::lock_guard<std::mutex> cfg_lock(deps.config_apply_mu);
        std::lock_guard<std::mutex> vol_lock(deps.vol_apply_mu);
        bool ok = deps.mixer.reload_amp_defaults();
        if (ok) {
            DaemonConfig c;
            {
                std::lock_guard<std::mutex> lk(deps.cfg_mu);
                c = deps.cfg;
            }
            deps.mixer.set_bool("Woofer EQ Switch", c.audio.woofer_eq);
            deps.mixer.set_bool("Woofer DRC Switch", c.audio.woofer_drc);
            deps.mixer.set_bool("Tweeters EQ Switch", c.audio.tweeters_eq);
            deps.mixer.set_bool("Tweeters DRC Switch", c.audio.tweeters_drc);
            deps.mixer.set_enum("Loopback Enable", c.audio.loopback_enable ? "Enable" : "Disable");
            deps.apply_curve_unlocked(deps.volume_osd_pct.load(), true, true, true, nullptr, nullptr, nullptr);
        }
        return HttpResponse::json(ok ? "{\"ok\":true}" : "{\"ok\":false}");
    };
    auto h_post_audio_test_tone = [&](const HttpRequest& req) -> HttpResponse {
        json::Value v;
        int freq = 440, dur = 700;
        bool sweep = false;
        if (json::Parser::parse(req.body, v)) {
            if (v.get("freq")) freq = v.get("freq")->as_int(440);
            if (v.get("duration")) dur = v.get("duration")->as_int(700);
            if (v.get("sweep")) sweep = v.get("sweep")->as_bool(false);
        }
        deps.audio.play_test_tone(freq, dur, sweep);
        return HttpResponse::json("{\"ok\":true}");
    };
    auto h_post_audio_capture_toggle = [&](const HttpRequest& req) -> HttpResponse {
        json::Value v;
        bool en = true;
        if (json::Parser::parse(req.body, v) && v.get("enabled")) {
            en = v.get("enabled")->as_bool(true);
        }
        deps.audio.set_capture_enabled(en);
        return HttpResponse::json("{\"ok\":true}");
    };
    auto h_post_audio_spectrum = [&](const HttpRequest& req) -> HttpResponse {
        json::Value v;
        if (json::Parser::parse(req.body, v)) {
            const json::Value* arr = v.get("bands");
            if (arr && arr->is_arr()) {
                std::array<float, 24> bands{};
                for (size_t i = 0; i < std::min<size_t>(24, arr->arr_val.size()); ++i) {
                    double dv = arr->arr_val[i].as_double(0.0);
                    float fv = std::isfinite(dv) ? static_cast<float>(dv) : 0.0f;
                    bands[i] = std::clamp(fv, 0.0f, 1.0f);
                }
                deps.audio.push_external_spectrum(bands);
            }
        }
        return HttpResponse::json("{\"ok\":true}");
    };
    auto h_get_audio_wav = [&](const HttpRequest& req) -> HttpResponse {
        int sec = 5;
        std::string qs = get_query_param(req.query, "sec");
        if (!qs.empty()) sec = atoi(qs.c_str());
        auto wav = deps.audio.export_recent_wav(sec);
        return HttpResponse::bytes(std::move(wav), "audio/wav", 200);
    };
    auto h_post_audio_volume = [&](const HttpRequest& req) -> HttpResponse {
        json::Value v;
        if (!json::Parser::parse(req.body, v)) {
            return HttpResponse::json("{\"error\":\"invalid json\"}", 400);
        }
        int woo = 3, twe = 3, hp = 0;
        int applied = 0;
        if (const auto* p = v.get("percent"); p && p->is_num()) {
            applied = deps.set_android_volume_pct(p->as_int(deps.volume_osd_pct.load()), true, &woo, &twe, &hp, false);
        } else if (const auto* d = v.get("delta"); d && d->is_num()) {
            applied = deps.step_android_volume_pct(d->as_int(0), true, &woo, &twe, &hp);
        } else {
            applied = deps.step_android_volume_pct(0, true, &woo, &twe, &hp);
        }
        json::Value out = json::Value::make_obj();
        out["ok"] = json::Value::make_bool(true);
        out["volumePercent"] = json::Value::make_int(applied);
        out["wooferVolume"] = json::Value::make_int(woo);
        out["tweetersVolume"] = json::Value::make_int(twe);
        out["headphoneVolume"] = json::Value::make_int(hp);
        return HttpResponse::json(out.dump(-1));
    };
    auto h_post_audio_volume_state = [&](const HttpRequest& req) -> HttpResponse {
        json::Value v;
        if (!json::Parser::parse(req.body, v)) {
            return HttpResponse::json("{\"error\":\"invalid json\"}", 400);
        }
        if (const auto* m = v.get("max"); m && m->is_num()) {
            deps.android_vol_max.store(std::clamp(m->as_int(15), 1, 200));
        }
        bool show_osd = v.get("showOsd") ? v.get("showOsd")->as_bool(true) : true;
        int applied_pct = 0;
        bool suppressed = false;
        bool should_note_user_vol = false;
        {
            std::lock_guard<std::mutex> lk(deps.vol_apply_mu);
            int64_t age_ms = deps.steady_ms_now() - deps.last_daemon_vol_cmd_ms.load();
            if (age_ms >= 0 && age_ms < 900) {
                suppressed = true;
            } else {
                int pct = deps.volume_osd_pct.load();
                bool first_sync = !deps.first_vol_state_seen.exchange(true);
                if (deps.startup_ramp_pending.load() && !show_osd) {
                    // Keep startup volume before the first sound; background Android sync must not bypass it.
                    pct = deps.volume_osd_pct.load();
                } else if (const auto* p = v.get("percent"); p && p->is_num()) {
                    pct = std::clamp(p->as_int(pct), 0, 100);
                    deps.volume_osd_pct.store(pct);
                    if (!first_sync || show_osd) should_note_user_vol = true;
                }
                deps.apply_curve_unlocked(pct, first_sync, true, false, nullptr, nullptr, nullptr);
                deps.reconcile_unlocked();
                applied_pct = pct;
            }
        }
        if (suppressed) {
            return HttpResponse::json("{\"ok\":true,\"suppressed\":true}");
        }
        if (should_note_user_vol) {
            deps.note_user_volume(applied_pct, false);
        }
        if (show_osd) {
            deps.leds.trigger_volume_osd(applied_pct);
        } else {
            deps.leds.update_volume_osd_if_active(applied_pct);
        }
        return HttpResponse::json("{\"ok\":true}");
    };
    auto h_post_music_state = [&](const HttpRequest& req) -> HttpResponse {
        json::Value v;
        if (!json::Parser::parse(req.body, v)) {
            return HttpResponse::json("{\"error\":\"invalid json\"}", 400);
        }
        int64_t now_ms = std::chrono::duration_cast<std::chrono::milliseconds>(
                             std::chrono::steady_clock::now().time_since_epoch())
                             .count();
        bool should_banner = false;
        bool keep_track_title = false;
        bool clear_track_title = false;
        bool started_yandex_playback = false;
        std::string full_track_title;
        {
            std::lock_guard<std::mutex> lk(deps.music_mu);
            const bool was_playing = deps.music_state.playing && !deps.music_state.paused;
            deps.music_state.update_from_json(v, now_ms);
            const bool active = deps.music_state.playing && !deps.music_state.paused;
            started_yandex_playback = !was_playing && active;
            if (!deps.music_state.title.empty()) {
                full_track_title = deps.music_state.artist.empty()
                    ? deps.music_state.title
                    : (deps.music_state.artist + " - " + deps.music_state.title);
            }
            if (active && !full_track_title.empty()) {
                keep_track_title = true;
                const std::string key =
                    (!deps.music_state.track_id.empty() ? deps.music_state.track_id : "") + "|" + full_track_title;
                if (key != deps.last_announced_music_banner) {
                    deps.last_announced_music_banner = key;
                    should_banner = true;
                }
            } else if (!deps.music_state.playing && !deps.music_state.paused && full_track_title.empty()) {
                deps.last_announced_music_banner.clear();
                clear_track_title = true;
            } else if (!full_track_title.empty()) {
                keep_track_title = true;
            }
        }
        if (started_yandex_playback) deps.spotify_music.pause_if_playing();
        deps.update_led_music_playing();
        if (keep_track_title) {
            deps.leds.set_music_track_title(full_track_title);
        } else if (clear_track_title) {
            deps.leds.set_music_track_title("");
        }
        if (should_banner) {
            bool skip_banner_for_track_vis = false;
            {
                std::lock_guard<std::mutex> clk(deps.cfg_mu);
                skip_banner_for_track_vis =
                    deps.cfg.led_screen.auto_music_visualizer &&
                    deps.cfg.led_screen.visualizer_style == "track_title" &&
                    deps.cfg.led_screen.mode != "off";
            }
            if (!skip_banner_for_track_vis) {
                deps.leds.trigger_music_track_banner(full_track_title);
            }
        }
        return HttpResponse::json("{\"ok\":true}");
    };
    auto h_post_music_command = [&](const HttpRequest& req) -> HttpResponse {
        json::Value v;
        if (!json::Parser::parse(req.body, v)) {
            return HttpResponse::json("{\"error\":\"invalid json\"}", 400);
        }
        bool udp_ok = ensure_launcher_service_udp(8086);
        std::string raw = v.dump(-1);
        bool sent = udp_ok && send_udp_json(8086, raw);
        if (const auto* cmd = v.get("cmd"); cmd && cmd->is_str() && cmd->as_str() == "launch_music") {
            if (!sent) {
                const auto* login = v.get("openLogin");
                if (login && login->is_bool() && login->as_bool()) {
                    sent = spawn_detached({"/system/bin/am", "start", "-n", "com.openstation.launcher/.YandexMusicActivity", "--es", "tab", "auth", "--ez", "open_login", "true"});
                } else {
                    sent = spawn_detached({"/system/bin/am", "start", "-n", "com.openstation.launcher/.YandexMusicActivity"});
                }
            }
        }
        return HttpResponse::json(sent ? "{\"ok\":true}" : "{\"ok\":false}");
    };

    bind_route("any_music_spotify_prefix", h_any_music_spotify_prefix);
    bind_route("get_music_receivers", h_get_music_receivers);
    bind_route("post_music_receivers", h_post_music_receivers);
    bind_route("post_audio_eq", h_post_audio_eq);
    bind_route("post_audio_route", h_post_audio_route);
    bind_route("post_audio_reload_eq", h_post_audio_reload_eq);
    bind_route("post_audio_test_tone", h_post_audio_test_tone);
    bind_route("post_audio_capture_toggle", h_post_audio_capture_toggle);
    bind_route("post_audio_spectrum", h_post_audio_spectrum);
    bind_route("get_audio_wav", h_get_audio_wav);
    bind_route("post_audio_volume", h_post_audio_volume);
    bind_route("post_audio_volume_state", h_post_audio_volume_state);
    bind_route("post_music_state", h_post_music_state);
    bind_route("post_music_command", h_post_music_command);
    bind_route("get_music_spotify_status", h_any_music_spotify_prefix);
    bind_route("get_music_spotify_callback", h_any_music_spotify_prefix);
    bind_route("get_music_provider", h_any_music_spotify_prefix);
    bind_route("post_music_provider", h_any_music_spotify_prefix);
    bind_route("post_music_spotify_login", h_any_music_spotify_prefix);
    bind_route("post_music_spotify_finish", h_any_music_spotify_prefix);
    bind_route("post_music_spotify_browse", h_any_music_spotify_prefix);
    bind_route("post_music_spotify_command", h_post_music_spotify_command);
    bind_route("post_music_spotify_logout", h_any_music_spotify_prefix);
}

}  // namespace openstation::api::legacy
