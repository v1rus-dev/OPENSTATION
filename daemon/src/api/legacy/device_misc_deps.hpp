#pragma once

// Dependencies of the legacy HTTP API domain `device_misc` (M1 T-8): objects and callbacks that main() owns and the
// domain's handlers used to capture by [&] (listed per handler by tools/api_baseline/list_captures.py).

#include "api/router.hpp"
#include "config.hpp"
#include "hw/framebuffer_hw.hpp"
#include "ota/ota_manager.hpp"

#include <atomic>
#include <chrono>
#include <cstdint>
#include <ctime>
#include <functional>
#include <mutex>
#include <string>
#include <vector>

namespace openstation::api::legacy {

struct DeviceMiscDeps {
    DaemonConfig& cfg;
    std::mutex& cfg_mu;
    FramebufferHw& leds;
    OtaManager& ota;
    std::function<void(const DaemonConfig&)> save_cfg;
    std::chrono::steady_clock::time_point& start_tp;
};

void register_device_misc_routes(Router& router, DeviceMiscDeps& deps);

}  // namespace openstation::api::legacy
