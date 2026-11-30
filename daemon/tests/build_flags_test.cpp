#include "build_flags.hpp"

#include <cassert>
#include <cstdio>
#include <cstring>

int main() {
    using namespace openstation;
    // Default options: no sim, no dev shell, no anonymous loopback.
    assert(std::strncmp(kBuildFlagsMarker, "OPENSTATION_BUILD_FLAGS=SIM:0;SHELL:0;ANON:0;SAS:", 49) == 0);
    assert(std::strcmp(kBuildFlagsMarker, "OPENSTATION_BUILD_FLAGS=SIM:0;SHELL:0;ANON:0;SAS:6") == 0);

    // Sim target guard: only the emulator ("1") is allowed.
    assert(sim_target_allowed("1"));
    assert(!sim_target_allowed("0"));
    assert(!sim_target_allowed(""));
    assert(!sim_target_allowed(nullptr));

    std::puts("build_flags_test: OK");
    return 0;
}
