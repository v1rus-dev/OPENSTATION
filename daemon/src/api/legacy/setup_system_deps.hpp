#pragma once

// Dependencies of the legacy HTTP API domain `setup_system` (M1 T-8): objects and callbacks that main() owns and the
// domain's handlers used to capture by [&] (listed per handler by tools/api_baseline/list_captures.py).

#include "api/router.hpp"
#include "config.hpp"
#include "net/adb_manager.hpp"
#include "utils/json_min.hpp"
#include "web/http_ws_server.hpp"

#include <atomic>
#include <chrono>
#include <cstdint>
#include <ctime>
#include <functional>
#include <mutex>
#include <string>
#include <vector>

namespace openstation::api::legacy {

struct SetupSystemDeps {
    AdbManager& adb_mgr;
    std::function<json::Value()> build_status_json;
    DaemonConfig& cfg;
    std::mutex& cfg_mu;
    std::mutex& config_apply_mu;
    std::mutex& dns_mu;
    HttpWsServer& http;
    std::function<bool()> is_startup_shown_flag;
    const char* kPostOtaWizardPath;
    std::string& private_dns_host_cache;
    std::string& private_dns_mode_cache;
    std::function<void()> refresh_private_dns_cache;
    std::function<void(const DaemonConfig&)> save_cfg;
    std::function<void(bool, bool)> trigger_startup_presentation;
};

void register_setup_system_routes(Router& router, SetupSystemDeps& deps);

}  // namespace openstation::api::legacy
