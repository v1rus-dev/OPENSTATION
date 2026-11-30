#pragma once
// Daemon side of the post-upgrade notice (AC-8): which of the LED lock / spoken phrases to run. Pure.
#include "hw/hdmi_hpd.hpp"

#include <functional>
#include <string>

namespace openstation {

struct UpgradeNoticePlan {
    bool led_lock = false;          // 5 s padlock on the LED screen
    bool phrase_web_remote = false; // "web remote disabled"
    bool phrase_reboot = false;     // "reboot to apply security settings"
};

// LED lock only on an upgrade boot (never on a fresh install or a plain restart). Phrases only on an upgrade
// boot with no TV known to be attached (Unknown counts as "no TV": a missed notice is worse than a spare phrase).
// The reboot phrase needs the rc_local migration outcome (security.rebootHint / adbTcpResidual).
inline UpgradeNoticePlan plan_upgrade_notice(bool upgrade_this_boot, TvPresence tv, bool reboot_hint,
                                             bool adb_tcp_residual) {
    UpgradeNoticePlan p;
    if (!upgrade_this_boot) return p;
    p.led_lock = true;
    const bool speak = tv != TvPresence::Present;
    p.phrase_web_remote = speak;
    p.phrase_reboot = speak && (reboot_hint || adb_tcp_residual);
    return p;
}

// First existing phrase file: the ROM copy wins over the /data override directory (plan §9 order). "" = missing.
inline std::string find_phrase(const std::string& name, const std::function<bool(const std::string&)>& exists) {
    for (const char* dir : {"/system/openstation/phrases/", "/data/local/openstation/phrases/"}) {
        const std::string path = std::string(dir) + name;
        if (exists(path)) return path;
    }
    return std::string();
}

} // namespace openstation
