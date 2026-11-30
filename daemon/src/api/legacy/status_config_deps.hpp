#pragma once

// Dependencies of the legacy HTTP API domain `status_config` (M1 T-8): objects and callbacks that main() owns and the
// domain's handlers used to capture by [&] (listed per handler by tools/api_baseline/list_captures.py).

#include "api/router.hpp"
#include "config.hpp"
#include "hw/input_monitor.hpp"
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

struct StatusConfigDeps {
    std::function<void(const DaemonConfig&, bool)> apply_hw_config;
    std::function<json::Value()> build_status_json;
    DaemonConfig& cfg;
    std::mutex& cfg_mu;
    std::mutex& config_apply_mu;
    InputMonitor& inputs;
    const char* kFirmwareVersion;
    std::function<void(const DaemonConfig&)> push_style_sync_to_launcher;
    std::function<void(const DaemonConfig&)> save_cfg;
    std::function<void(const json::Value&, bool)> trigger_weather_visuals;
};

void register_status_config_routes(Router& router, StatusConfigDeps& deps);

}  // namespace openstation::api::legacy
