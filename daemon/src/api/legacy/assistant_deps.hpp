#pragma once

// Dependencies of the legacy HTTP API domain `assistant` (M1 T-8): objects and callbacks that main() owns and the
// domain's handlers used to capture by [&] (listed per handler by tools/api_baseline/list_captures.py).

#include "api/router.hpp"
#include "assistant/assistant_manager.hpp"
#include "assistant/timer_manager.hpp"
#include "config.hpp"
#include "hw/framebuffer_hw.hpp"
#include "utils/json_min.hpp"
#include "wyoming/wyoming_server.hpp"

#include <atomic>
#include <chrono>
#include <cstdint>
#include <ctime>
#include <functional>
#include <mutex>
#include <string>
#include <vector>

namespace openstation::api::legacy {

struct RingingAlarm {
    int id = 0;
    std::string label, time, sound;
    std::chrono::steady_clock::time_point started{}, next_beep{};
    bool is_timer = false;
};
struct SnoozedAlarm {
    AlarmEntry alarm;
    time_t fire_epoch = 0;
};

struct AssistantDeps {
    std::mutex& alarm_mu;
    AssistantManager& assistant;
    DaemonConfig& cfg;
    std::mutex& cfg_mu;
    std::mutex& config_apply_mu;
    const char* kPostOtaWizardPath;
    FramebufferHw& leds;
    std::function<void(const DaemonConfig&)> push_style_sync_to_launcher;
    std::function<json::Value()> ringing_alarm_json;
    std::function<void(const DaemonConfig&)> save_cfg;
    std::vector<SnoozedAlarm>& snoozed_alarms;
    std::function<bool(RingingAlarm&)> stop_ringing_alarm;
    TimerManager& timers;
    WyomingServer& wyoming;
};

void register_assistant_routes(Router& router, AssistantDeps& deps);

}  // namespace openstation::api::legacy
