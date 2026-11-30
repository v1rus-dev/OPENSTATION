#pragma once

// Compile-time build flags. Pure header (no includes beyond <cstring>) so host tests can use it.
// Values come from CMake options via -D definitions; the defaults below apply when a macro is absent.

#include <cstring>

#ifndef OPENSTATION_SIM
#define OPENSTATION_SIM 0
#endif
#ifndef OPENSTATION_DEV_AGENT_SHELL
#define OPENSTATION_DEV_AGENT_SHELL 0
#endif
#ifndef OPENSTATION_ALLOW_ANON_LOOPBACK
#define OPENSTATION_ALLOW_ANON_LOOPBACK 0
#endif
#ifndef OPENSTATION_SAS_DIGITS
#define OPENSTATION_SAS_DIGITS 6
#endif

#define OPENSTATION_BF_STR2(x) #x
#define OPENSTATION_BF_STR(x) OPENSTATION_BF_STR2(x)

namespace openstation {

// Extern-linkage inline variable (+ used) so the marker stays in the binary and is greppable via `strings`.
__attribute__((used)) inline constexpr char kBuildFlagsMarker[] =
    "OPENSTATION_BUILD_FLAGS=SIM:" OPENSTATION_BF_STR(OPENSTATION_SIM)
    ";SHELL:" OPENSTATION_BF_STR(OPENSTATION_DEV_AGENT_SHELL)
    ";ANON:" OPENSTATION_BF_STR(OPENSTATION_ALLOW_ANON_LOOPBACK)
    ";SAS:" OPENSTATION_BF_STR(OPENSTATION_SAS_DIGITS);

// A sim build may only run on the Android emulator (ro.kernel.qemu == "1").
// Takes the property value so the decision is testable without Android.
inline bool sim_target_allowed(const char* ro_kernel_qemu) {
    return ro_kernel_qemu != nullptr && std::strcmp(ro_kernel_qemu, "1") == 0;
}

}  // namespace openstation
