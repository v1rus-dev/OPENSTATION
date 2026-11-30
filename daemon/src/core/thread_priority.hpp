#pragma once

namespace openstation::core {

// Thread roles of the daemon (M1 T-13). Role -> /proc comm name and nice value (a priority, never a scheduling
// policy: SCHED_FIFO/SCHED_RR are deliberately not used).
enum class ThreadRole { AudioCapture, AudioPlayback, Bus, Http };

struct ThreadRoleSpec {
    const char* name;  // <= 15 bytes: the kernel truncates comm to TASK_COMM_LEN - 1
    int nice;
};

constexpr ThreadRoleSpec thread_role_spec(ThreadRole r) {
    switch (r) {
        case ThreadRole::AudioCapture: return {"os-audio-cap", -16};
        case ThreadRole::AudioPlayback: return {"os-audio-play", -16};
        case ThreadRole::Bus: return {"os-bus", 0};
        case ThreadRole::Http: return {"os-http", 0};
    }
    return {"os-thread", 0};
}

// Names the calling thread and sets its nice value (setpriority(PRIO_PROCESS, gettid(), nice)).
// Returns 0, or the errno of a failed setpriority (a WARN is logged; not fatal: lowering nice needs root/CAP_SYS_NICE).
int apply_thread_role(ThreadRole role);

}  // namespace openstation::core
