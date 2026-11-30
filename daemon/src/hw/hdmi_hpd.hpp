#pragma once
// TV presence from the HDMI hot-plug-detect line (AC-8: the upgrade phrase is only for stations without a TV).
#include <array>
#include <cctype>
#include <functional>
#include <string>

namespace openstation {

enum class TvPresence { Present, Absent, Unknown };

// Pure. Sysfs HPD value: "1"/"connected" (also "HDMI=1"-style switch states) -> Present, "0"/"disconnected" -> Absent.
inline TvPresence parse_hpd_text(const std::string& raw) {
    std::string s;
    for (unsigned char c : raw) {
        if (c == ' ' || c == '\t' || c == '\r' || c == '\n') continue;
        s.push_back(static_cast<char>(std::tolower(c)));
    }
    if (s.empty()) return TvPresence::Unknown;
    if (s == "1" || s == "connected" || s == "hdmi=1") return TvPresence::Present;
    if (s == "0" || s == "disconnected" || s == "hdmi=0") return TvPresence::Absent;
    return TvPresence::Unknown;
}

// Candidate HPD nodes, first readable one with a recognised value wins. The exact node on Station Max is
// unverified (HW-4); on the emulator none exists, so the result is Unknown.
inline const std::array<const char*, 4>& hdmi_hpd_paths() {
    static const std::array<const char*, 4> paths = {
        "/sys/class/amhdmitx/amhdmitx0/hpd_state", "/sys/class/switch/hdmi/state",
        "/sys/class/drm/card0-HDMI-A-1/status", "/sys/class/extcon/hdmi/state"};
    return paths;
}

// `read` returns false when the node cannot be read.
inline TvPresence probe_tv_presence(const std::function<bool(const std::string&, std::string&)>& read) {
    for (const char* path : hdmi_hpd_paths()) {
        std::string text;
        if (!read(path, text)) continue;
        const TvPresence p = parse_hpd_text(text);
        if (p != TvPresence::Unknown) return p;
    }
    return TvPresence::Unknown;
}

} // namespace openstation
