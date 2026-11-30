#pragma once

// Dependencies of the legacy HTTP API domain `input_bt` (M1 T-8): objects and callbacks that main() owns and the
// domain's handlers used to capture by [&] (listed per handler by tools/api_baseline/list_captures.py).

#include "api/router.hpp"
#include "hw/audio_engine.hpp"
#include "hw/framebuffer_hw.hpp"
#include "hw/uinput_keys.hpp"

#include <atomic>
#include <chrono>
#include <cstdint>
#include <ctime>
#include <functional>
#include <mutex>
#include <string>
#include <vector>

namespace openstation::api::legacy {

struct InputBtDeps {
    std::function<void(bool, bool, int)> apply_bluetooth_mode;
    AudioEngine& audio;
    std::atomic<bool>& bluetooth_discoverable;
    std::atomic<bool>& bluetooth_enabled;
    std::atomic<int64_t>& bt_discoverable_until_ms;
    FramebufferHw& leds;
    std::function<int64_t()> steady_ms_now;
    std::function<void()> toggle_bluetooth_mode;
    std::function<bool(bool, const bool*)> toggle_mic_mute_state;
    std::function<void()> trigger_go_home;
    UinputKeys& uinput;
};

void register_input_bt_routes(Router& router, InputBtDeps& deps);

// Legacy WebSocket commands (`key`, `mouse_*`, `mute_toggle`) of the web remote; moved from the ws callback of main().
// std::function drops the default of toggle_mic_mute_state(by_assistant, explicit_state = nullptr): passed explicitly.
void handle_legacy_ws_command(InputBtDeps& deps, const std::string& ws_msg);

}  // namespace openstation::api::legacy
