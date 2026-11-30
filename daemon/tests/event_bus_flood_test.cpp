// EventBus flood test (T-11, AC-14): an "audio thread" calls try_publish 50 000 times/s for 5 s. On that thread
// malloc/calloc/realloc (and therefore operator new) and pthread_mutex_lock are interposed: any call while the
// thread_local "forbidden" flag is set is counted, and the test requires 0. Then a slow dispatcher side proves
// that overflow returns false and bus.dropped grows. Built WITHOUT sanitizers (they own malloc and the mutex hooks).
#include "core/event_bus.hpp"

#include <atomic>
#include <cassert>
#include <chrono>
#include <cstdio>
#include <cstdlib>
#include <dlfcn.h>
#include <mutex>
#include <string>
#include <pthread.h>
#include <thread>

using namespace openstation::core;
using Clock = std::chrono::steady_clock;

namespace {
thread_local int t_forbidden = 0;
std::atomic<uint64_t> g_allocs{0};
std::atomic<uint64_t> g_locks{0};
}  // namespace

extern "C" {
void* __libc_malloc(size_t);
void* __libc_calloc(size_t, size_t);
void* __libc_realloc(void*, size_t);
void __libc_free(void*);

void* malloc(size_t n) {
    if (t_forbidden) g_allocs.fetch_add(1, std::memory_order_relaxed);
    return __libc_malloc(n);
}
void* calloc(size_t a, size_t b) {
    if (t_forbidden) g_allocs.fetch_add(1, std::memory_order_relaxed);
    return __libc_calloc(a, b);
}
void* realloc(void* p, size_t n) {
    if (t_forbidden) g_allocs.fetch_add(1, std::memory_order_relaxed);
    return __libc_realloc(p, n);
}
void free(void* p) { __libc_free(p); }

int pthread_mutex_lock(pthread_mutex_t* m) {
    using Fn = int (*)(pthread_mutex_t*);
    static Fn real = reinterpret_cast<Fn>(dlsym(RTLD_NEXT, "pthread_mutex_lock"));
    if (t_forbidden) g_locks.fetch_add(1, std::memory_order_relaxed);
    return real(m);
}
}

namespace {

struct RunResult {
    uint64_t sent_ok = 0, sent_fail = 0;
    double max_call_us = 0;
};

RunResult run_audio_thread(EventBus& bus, int seconds, int per_sec) {
    RunResult r;
    const int batch = per_sec / 100;  // one batch per 10 ms
    auto next = Clock::now();
    const auto end = next + std::chrono::seconds(seconds);
    CriticalEvent ce;
    ce.type_id = 1;
    ce.nfields = 1;
    while (next < end) {
        for (int i = 0; i < batch; ++i) {
            ce.f[0] = static_cast<int64_t>(r.sent_ok + r.sent_fail);
            t_forbidden = 1;
            const auto t0 = Clock::now();
            const bool ok = bus.try_publish(ce);
            const auto t1 = Clock::now();
            t_forbidden = 0;
            (ok ? r.sent_ok : r.sent_fail)++;
            r.max_call_us = std::max(r.max_call_us, std::chrono::duration<double, std::micro>(t1 - t0).count());
        }
        next += std::chrono::milliseconds(10);
        std::this_thread::sleep_until(next);
    }
    return r;
}

}  // namespace

int main() {
    (void)dlsym(RTLD_NEXT, "pthread_mutex_lock");  // resolve before any worker thread exists

    {  // Detector self-check: the interposers really see malloc and mutex locks on a forbidden thread.
        std::mutex probe;
        t_forbidden = 1;
        void* mem = std::malloc(64);
        probe.lock();
        probe.unlock();
        t_forbidden = 0;
        std::free(mem);
        assert(g_allocs.load() > 0 && g_locks.load() > 0);
    }

    {  // Phase 1: nominal load, dispatcher keeps up.
        EventBus bus;
        std::atomic<uint64_t> delivered{0};
        bus.set_critical_formatter(1, Topic::Assistant,
                                   [](const CriticalEvent& e) { return std::to_string(e.f[0]); });
        bus.subscribe(Topic::Assistant, [&](const Event&) { delivered.fetch_add(1, std::memory_order_relaxed); });
        bus.start_dispatcher();
        g_allocs = 0;
        g_locks = 0;
        const RunResult r = run_audio_thread(bus, 5, 50000);
        const uint64_t allocs = g_allocs.load(), locks = g_locks.load();
        for (int i = 0; i < 500 && delivered.load() < r.sent_ok; ++i) std::this_thread::sleep_for(std::chrono::milliseconds(10));
        bus.stop_dispatcher();
        std::printf("phase1: sent_ok=%llu fail=%llu delivered=%llu max_call=%.1fus allocs=%llu locks=%llu dropped=%llu\n",
                    (unsigned long long)r.sent_ok, (unsigned long long)r.sent_fail, (unsigned long long)delivered.load(),
                    r.max_call_us, (unsigned long long)allocs, (unsigned long long)locks,
                    (unsigned long long)bus.dropped());
        assert(r.sent_ok + r.sent_fail >= 240000);
        assert(allocs == 0);  // no malloc / operator new on the audio thread
        assert(locks == 0);   // no mutex wait on the audio thread
        assert(delivered.load() == r.sent_ok);
        assert(bus.dropped() == r.sent_fail);
    }

    {  // Phase 2: the consumer side is slow (1 ms per event under the topic mutex): the ring overflows.
        EventBus bus;
        bus.set_critical_formatter(1, Topic::Assistant,
                                   [](const CriticalEvent& e) { return std::to_string(e.f[0]); });
        bus.subscribe(Topic::Assistant, [](const Event&) { std::this_thread::sleep_for(std::chrono::milliseconds(1)); });
        bus.start_dispatcher();
        g_allocs = 0;
        g_locks = 0;
        const RunResult r = run_audio_thread(bus, 1, 50000);
        const uint64_t allocs = g_allocs.load(), locks = g_locks.load();
        bus.stop_dispatcher();
        std::printf("phase2: sent_ok=%llu fail=%llu dropped=%llu allocs=%llu locks=%llu max_call=%.1fus\n",
                    (unsigned long long)r.sent_ok, (unsigned long long)r.sent_fail, (unsigned long long)bus.dropped(),
                    (unsigned long long)allocs, (unsigned long long)locks, r.max_call_us);
        assert(r.sent_fail > 0);
        assert(bus.dropped() >= r.sent_fail);
        assert(allocs == 0 && locks == 0);
    }
    std::puts("event_bus_flood_test: ok");
    return 0;
}
