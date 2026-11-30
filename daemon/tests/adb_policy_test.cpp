#include "config.hpp"
#include "net/adb_policy.hpp"

#include <cassert>
#include <cstdio>
#include <cstdlib>
#include <fstream>
#include <string>
#include <sys/stat.h>

using namespace openstation;

static bool exists(const std::string& p) {
    struct stat sb {};
    return ::stat(p.c_str(), &sb) == 0;
}

static void touch(const std::string& p) { std::ofstream(p).put('x'); }

int main() {
    // Default is opt-in: ADB over TCP off.
    assert(NetworkConfig{}.wifi_adb_enabled == false);

    // Prop "set" = positive number only; "-1" is the pre-M0 disabled value.
    assert(!adb_tcp_prop_set(""));
    assert(!adb_tcp_prop_set("0"));
    assert(!adb_tcp_prop_set("-1"));
    assert(!adb_tcp_prop_set("abc"));
    assert(adb_tcp_prop_set("5555"));

    // Pure functions: enabling and the marker follow the flag exactly.
    assert(tcp_enable_allowed(true) && !tcp_enable_allowed(false));
    assert(marker_expected(true) && !marker_expected(false));

    // decide(): all combinations for the disabled flag. Anything set or listening -> clear.
    const char* vals[] = {"", "-1", "5555"};
    for (const char* svc : vals) {
        for (const char* per : vals) {
            for (bool listening : {false, true}) {
                bool dirty = adb_tcp_prop_set(svc) || adb_tcp_prop_set(per) || listening;
                AdbAction a = decide(false, svc, per, listening);
                assert(a == (dirty ? AdbAction::ClearPropsAndRestart : AdbAction::None));
                // Never EnsureEnabled while disabled.
                assert(a != AdbAction::EnsureEnabled);
            }
        }
    }
    // Acceptance: both props 5555, flag off -> clear, even with no listener.
    assert(decide(false, "5555", "5555", false) == AdbAction::ClearPropsAndRestart);
    assert(decide(false, "5555", "", false) == AdbAction::ClearPropsAndRestart);
    assert(decide(false, "", "5555", false) == AdbAction::ClearPropsAndRestart);
    assert(decide(false, "", "", false) == AdbAction::None);
    assert(decide(false, "-1", "", false) == AdbAction::None);

    // Enabled: never clears; converged -> None, else EnsureEnabled.
    for (const char* svc : vals) {
        for (const char* per : vals) {
            for (bool listening : {false, true}) {
                AdbAction a = decide(true, svc, per, listening);
                assert(a != AdbAction::ClearPropsAndRestart);
                bool converged = listening && adb_tcp_prop_set(svc) && adb_tcp_prop_set(per);
                assert(a == (converged ? AdbAction::None : AdbAction::EnsureEnabled));
            }
        }
    }

    // Fake setprop: a startup pass with the flag off converges after one clear and stays idle.
    {
        std::string svc = "5555", per = "5555";
        bool listening = true;
        int restarts = 0;
        for (int tick = 0; tick < 5; ++tick) {
            if (decide(false, svc, per, listening) == AdbAction::ClearPropsAndRestart) {
                svc.clear();
                per.clear();
                listening = false;
                ++restarts;
            }
        }
        assert(restarts == 1 && svc.empty() && per.empty());
    }

    // Marker sync on a temp dir: exists iff enabled; legacy file always removed.
    char tmpl[] = "/tmp/adb_policy_test_XXXXXX";
    char* dir = mkdtemp(tmpl);
    assert(dir);
    const std::string marker = std::string(dir) + "/adb_tcp_enabled";
    const std::string legacy = std::string(dir) + "/wifi_adb_disabled";

    touch(legacy);
    sync_adb_marker(false, marker.c_str(), legacy.c_str());
    assert(!exists(marker) && !exists(legacy));

    touch(legacy);
    sync_adb_marker(true, marker.c_str(), legacy.c_str());
    assert(exists(marker) && !exists(legacy));
    sync_adb_marker(true, marker.c_str(), legacy.c_str()); // idempotent
    assert(exists(marker));

    sync_adb_marker(false, marker.c_str(), legacy.c_str());
    assert(!exists(marker) && !exists(legacy));
    sync_adb_marker(false, marker.c_str(), legacy.c_str()); // idempotent, no file
    assert(!exists(marker));

    std::remove(marker.c_str());
    std::remove(legacy.c_str());
    rmdir(dir);

    // Production marker paths.
    assert(std::string(kAdbTcpMarkerPath) == "/data/local/openstation/adb_tcp_enabled");
    assert(std::string(kLegacyAdbDisabledMarkerPath) == "/data/local/openstation/wifi_adb_disabled");

    std::puts("adb_policy_test: OK");
    return 0;
}
