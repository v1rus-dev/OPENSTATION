#pragma once

// Pure ADB-over-TCP policy (M0 / AC-4). No Android or filesystem state beyond sync_adb_marker,
// so host tests can cover every input combination.

#include <cstdlib>
#include <fcntl.h>
#include <string>
#include <sys/stat.h>
#include <unistd.h>

namespace openstation {

// Positive marker: exists if and only if network.wifiAdbEnabled. rc_local scripts gate 5555 on it.
inline constexpr const char* kAdbTcpMarkerPath = "/data/local/openstation/adb_tcp_enabled";
// Pre-M0 negative marker ("ADB TCP disabled"); removed at startup, never created again.
inline constexpr const char* kLegacyAdbDisabledMarkerPath = "/data/local/openstation/wifi_adb_disabled";

enum class AdbAction {
    None,                 // nothing to do
    ClearPropsAndRestart, // disabled but TCP props/listener present: clear both props, restart adbd without TCP
    EnsureEnabled,        // enabled but not converged: bring props and listener up
};

// A TCP-port property counts as "set" only when it holds a positive number. Empty, "0" and "-1"
// (the pre-M0 "disabled" value of service.adb.tcp.port) all mean "no TCP listener requested".
inline bool adb_tcp_prop_set(const std::string& value) {
    return std::atoi(value.c_str()) > 0;
}

inline bool tcp_enable_allowed(bool wifi_adb_enabled) { return wifi_adb_enabled; }

inline bool marker_expected(bool wifi_adb_enabled) { return wifi_adb_enabled; }

inline AdbAction decide(bool wifi_adb_enabled,
                        const std::string& svc_port,
                        const std::string& persist_port,
                        bool tcp_listening) {
    const bool props_set = adb_tcp_prop_set(svc_port) || adb_tcp_prop_set(persist_port);
    if (!tcp_enable_allowed(wifi_adb_enabled)) {
        return (props_set || tcp_listening) ? AdbAction::ClearPropsAndRestart : AdbAction::None;
    }
    return (!tcp_listening || !adb_tcp_prop_set(svc_port) || !adb_tcp_prop_set(persist_port))
               ? AdbAction::EnsureEnabled
               : AdbAction::None;
}

// Creates/removes the positive marker according to marker_expected() and always removes the legacy
// negative marker. Paths are parameters so tests can use a temp directory.
inline void sync_adb_marker(bool wifi_adb_enabled, const char* marker_path, const char* legacy_path) {
    if (marker_expected(wifi_adb_enabled)) {
        int fd = ::open(marker_path, O_WRONLY | O_CREAT | O_TRUNC, 0644);
        if (fd >= 0) ::close(fd);
    } else {
        ::unlink(marker_path);
    }
    ::unlink(legacy_path);
}

} // namespace openstation
