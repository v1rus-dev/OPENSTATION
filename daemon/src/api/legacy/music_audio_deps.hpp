#pragma once

// Dependencies of the legacy HTTP API domain `music_audio` (M1 T-8): objects and callbacks that main() owns and the
// domain's handlers used to capture by [&] (listed per handler by tools/api_baseline/list_captures.py).

#include "api/router.hpp"
#include "config.hpp"
#include "hw/alsa_mixer.hpp"
#include "hw/audio_engine.hpp"
#include "hw/framebuffer_hw.hpp"
#include "net/media_receivers.hpp"
#include "net/spotify_music.hpp"
#include "system/station_helpers.hpp"

#include <atomic>
#include <chrono>
#include <cstdint>
#include <ctime>
#include <functional>
#include <mutex>
#include <string>
#include <vector>

namespace openstation::api::legacy {

// std::function does not carry default arguments: the lambdas in main() declare apply_curve_unlocked(.., force=false,
// manage_route_switches=true, force_route_apply=false, out_woo/out_twe/out_hp=nullptr) and
// set_android_volume_pct(.., out_*=nullptr, from_ramp=false); the handlers pass the defaults they relied on explicitly.
struct MusicAudioDeps {
    std::atomic<int>& android_vol_max;
    std::function<void(int, bool, bool, bool, int*, int*, int*)> apply_curve_unlocked;
    AudioEngine& audio;
    DaemonConfig& cfg;
    std::mutex& cfg_mu;
    std::mutex& config_apply_mu;
    std::atomic<bool>& first_vol_state_seen;
    std::string& last_announced_music_banner;
    std::atomic<int64_t>& last_daemon_vol_cmd_ms;
    FramebufferHw& leds;
    MediaReceiverManager& media_receivers;
    AlsaMixer& mixer;
    std::mutex& music_mu;
    MusicPlaybackState& music_state;
    std::function<void(int, bool)> note_user_volume;
    std::function<void(const DaemonConfig&)> push_eq_to_launcher;
    std::function<void(const DaemonConfig&)> push_style_sync_to_launcher;
    std::function<void(bool, bool)> reapply_current_volume_and_route;
    std::function<void()> reconcile_unlocked;
    std::function<void(const DaemonConfig&)> save_cfg;
    std::function<int(int, bool, int*, int*, int*, bool)> set_android_volume_pct;
    SpotifyMusic& spotify_music;
    std::atomic<bool>& startup_ramp_pending;
    std::function<int64_t()> steady_ms_now;
    std::function<int(int, bool, int*, int*, int*)> step_android_volume_pct;
    std::function<void()> update_led_music_playing;
    std::mutex& vol_apply_mu;
    std::atomic<int>& volume_osd_pct;
};

void register_music_audio_routes(Router& router, MusicAudioDeps& deps);

}  // namespace openstation::api::legacy
