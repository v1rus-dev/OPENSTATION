#pragma once

// Dependencies of the legacy HTTP API domain `ota_apps_plugins` (M1 T-8): objects and callbacks that main() owns and the
// domain's handlers used to capture by [&] (listed per handler by tools/api_baseline/list_captures.py).

#include "api/router.hpp"
#include "config.hpp"
#include "hw/framebuffer_hw.hpp"
#include "ota/ota_manager.hpp"
#include "plugins/plugin_manager.hpp"
#include "utils/json_min.hpp"

#include <atomic>
#include <chrono>
#include <cstdint>
#include <ctime>
#include <functional>
#include <mutex>
#include <string>
#include <vector>

namespace openstation::api::legacy {

struct OtaAppsPluginsDeps {
    json::Value& apps_cache;
    std::mutex& apps_mu;
    DaemonConfig& cfg;
    std::mutex& cfg_mu;
    std::mutex& config_apply_mu;
    std::function<void()> launch_market_activity;
    std::function<void()> launch_music_activity;
    FramebufferHw& leds;
    std::function<json::Value()> list_apps_json_arr;
    OtaManager& ota;
    PluginManager& plugins;
    std::function<void(const DaemonConfig&)> save_cfg;
};

void register_ota_apps_plugins_routes(Router& router, OtaAppsPluginsDeps& deps);

}  // namespace openstation::api::legacy
