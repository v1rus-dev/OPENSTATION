// T-13: thread role table and application to the calling thread (host, usually without root).
#include <cassert>
#include <cerrno>
#include <cstdio>
#include <cstring>
#include <fstream>
#include <string>
#include <thread>

#include <sys/resource.h>
#include <sys/syscall.h>
#include <unistd.h>

#include "core/thread_priority.hpp"

using namespace openstation::core;

namespace {

std::string current_comm() {
    std::ifstream f("/proc/thread-self/comm");
    std::string s;
    std::getline(f, s);
    return s;
}

int current_nice() {
    errno = 0;
    return ::getpriority(PRIO_PROCESS, static_cast<id_t>(::syscall(SYS_gettid)));
}

void test_table() {
    constexpr ThreadRoleSpec cap = thread_role_spec(ThreadRole::AudioCapture);
    constexpr ThreadRoleSpec play = thread_role_spec(ThreadRole::AudioPlayback);
    constexpr ThreadRoleSpec bus = thread_role_spec(ThreadRole::Bus);
    constexpr ThreadRoleSpec http = thread_role_spec(ThreadRole::Http);
    assert(std::string(cap.name) == "os-audio-cap" && cap.nice == -16);
    assert(std::string(play.name) == "os-audio-play" && play.nice == -16);
    assert(std::string(bus.name) == "os-bus" && bus.nice == 0);
    assert(std::string(http.name) == "os-http" && http.nice == 0);
    for (ThreadRole r : {ThreadRole::AudioCapture, ThreadRole::AudioPlayback, ThreadRole::Bus, ThreadRole::Http}) {
        assert(std::strlen(thread_role_spec(r).name) <= 15);  // kernel comm limit: a longer name would be truncated
    }
}

// Each role runs in its own thread: nice is per thread, the test thread's priority must stay untouched.
void test_apply(ThreadRole role) {
    const ThreadRoleSpec spec = thread_role_spec(role);
    int rc = -1, nice_before = 99, nice_after = 99;
    std::string comm;
    std::thread t([&] {
        nice_before = current_nice();  // inherited from the creator (not necessarily 0 under a niced runner)
        rc = apply_thread_role(role);
        comm = current_comm();
        nice_after = current_nice();
    });
    t.join();
    assert(comm == spec.name);
    if (rc == 0) {
        assert(nice_after == spec.nice);  // root (or CAP_SYS_NICE)
    } else {
        // Without privileges raising priority fails with EACCES/EPERM: reported, not fatal, nice unchanged.
        assert(rc == EACCES || rc == EPERM);
        assert(spec.nice < 0 || nice_before > 0);  // nice 0 can fail only when the runner itself is niced
        assert(nice_after == nice_before);
    }
}

}  // namespace

int main() {
    test_table();
    for (ThreadRole r : {ThreadRole::AudioCapture, ThreadRole::AudioPlayback, ThreadRole::Bus, ThreadRole::Http}) test_apply(r);
    std::puts("thread_priority_test: ok");
    return 0;
}
