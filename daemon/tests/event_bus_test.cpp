// EventBus (T-11, AC-14). Meant to run under TSan: ordering by seq, subscribe/publish race, re-entrancy,
// try_publish through the dispatcher, ring overflow counters.
#include "core/event_bus.hpp"

#include <algorithm>
#include <atomic>
#include <cassert>
#include <chrono>
#include <cstdio>
#include <cstdlib>
#include <mutex>
#include <string>
#include <thread>
#include <vector>

using namespace openstation::core;
using namespace std::chrono_literals;

namespace {

template <typename Pred>
bool wait_for(Pred p, std::chrono::milliseconds limit = 5000ms) {
    const auto dl = std::chrono::steady_clock::now() + limit;
    while (std::chrono::steady_clock::now() < dl) {
        if (p()) return true;
        std::this_thread::sleep_for(1ms);
    }
    return p();
}

// 4 publishers x 10 000 events into a non-coalescing topic: strictly increasing seq, no loss, per-publisher order.
void test_order_and_no_loss() {
    EventBus bus;
    constexpr int kPub = 4, kEach = 10000;
    std::vector<uint64_t> seqs;
    int next[kPub] = {};
    bool order_ok = true;
    bus.subscribe(Topic::Assistant, [&](const Event& e) {  // runs under the topic mutex: no extra locking
        seqs.push_back(e.seq);
        const std::string& s = *e.data;  // "<publisher>:<n>"
        const int p = s[0] - '0';
        const int n = std::atoi(s.c_str() + 2);
        if (p < 0 || p >= kPub || n != next[p]) order_ok = false;
        ++next[p];
    });
    std::vector<std::thread> th;
    for (int p = 0; p < kPub; ++p) {
        th.emplace_back([&, p] {
            for (int n = 0; n < kEach; ++n) bus.publish_raw(Topic::Assistant, std::to_string(p) + ":" + std::to_string(n));
        });
    }
    for (auto& t : th) t.join();
    assert(seqs.size() == static_cast<size_t>(kPub * kEach));
    for (size_t i = 1; i < seqs.size(); ++i) assert(seqs[i] > seqs[i - 1]);
    assert(order_ok);
}

// Subscribers join while a publisher runs: snapshot value v, then exactly v+1, v+2, ... (no gap, no duplicate).
void test_subscribe_publish_race() {
    EventBus bus;
    std::atomic<bool> stop{false};
    std::atomic<int> published{0};
    std::thread pub([&] {
        int n = 0;
        while (!stop.load()) {
            bus.publish_raw(Topic::Timers, std::to_string(n++));
            published.store(n);
        }
    });
    std::atomic<int> bad{0};
    std::vector<std::thread> subs;
    for (int k = 0; k < 4; ++k) {
        subs.emplace_back([&] {
            for (int round = 0; round < 200; ++round) {
                std::vector<std::pair<uint64_t, int>> got;  // (seq, value); guarded by the topic mutex
                const auto id = bus.subscribe_with_snapshot(
                    Topic::Timers, [&](const Event& e) { got.emplace_back(e.seq, std::atoi(e.data->c_str())); },
                    [&](const Event& e) { got.emplace_back(e.seq, std::atoi(e.data->c_str())); });
                std::this_thread::sleep_for(std::chrono::microseconds(200));
                bus.unsubscribe(Topic::Timers, id);
                for (size_t i = 1; i < got.size(); ++i) {
                    if (got[i].second != got[i - 1].second + 1 || got[i].first <= got[i - 1].first) bad.fetch_add(1);
                }
            }
        });
    }
    for (auto& t : subs) t.join();
    stop.store(true);
    pub.join();
    assert(bad.load() == 0);
    assert(bus.subscriber_count(Topic::Timers) == 0);
}

// Publishing from inside a callback is deferred until the callback returned; no deadlock (same and other topic).
void test_reentrancy() {
    EventBus bus;
    std::atomic<bool> in_alarm_cb{false};
    std::vector<std::string> log;
    uint64_t seq_alarm = 0, seq_ota = 0, seq_alarm2 = 0;
    bool ota_saw_cb_inside = false;
    uint64_t reentrant_ret = 99;
    bus.subscribe(Topic::Alarms, [&](const Event& e) {
        if (*e.data == "first") {
            in_alarm_cb = true;
            seq_alarm = e.seq;
            reentrant_ret = bus.publish_raw(Topic::Ota, "from-cb");      // other topic
            bus.publish_raw(Topic::Alarms, "second");                     // same topic (would self-deadlock)
            log.push_back("alarm-first-returning");
            in_alarm_cb = false;
        } else {
            seq_alarm2 = e.seq;
            log.push_back("alarm-second");
        }
    });
    bus.subscribe(Topic::Ota, [&](const Event& e) {
        seq_ota = e.seq;
        ota_saw_cb_inside = in_alarm_cb.load();
        log.push_back("ota");
    });
    bus.publish_raw(Topic::Alarms, "first");
    assert(reentrant_ret == 0);
    assert(!ota_saw_cb_inside);
    assert((log == std::vector<std::string>{"alarm-first-returning", "ota", "alarm-second"}));
    assert(seq_ota > seq_alarm && seq_alarm2 > seq_ota);
}

void test_snapshot_semantics() {
    EventBus bus;
    int snaps = 0;
    bus.subscribe_with_snapshot(Topic::Weather, [&](const Event&) { ++snaps; }, [](const Event&) {});
    assert(snaps == 0);  // nothing published yet: no snapshot
    const uint64_t s = bus.publish_raw(Topic::Weather, "w1");
    uint64_t snap_seq = 0;
    std::string snap_val;
    std::vector<uint64_t> after;
    bus.subscribe_with_snapshot(
        Topic::Weather, [&](const Event& e) { snap_seq = e.seq; snap_val = *e.data; },
        [&](const Event& e) { after.push_back(e.seq); });
    assert(snap_seq == s && snap_val == "w1");
    const uint64_t s2 = bus.publish_raw(Topic::Weather, "w2");
    assert(after.size() == 1 && after[0] == s2 && s2 > snap_seq);
}

void test_try_publish_dispatch() {
    EventBus bus;
    static const char kName[] = "static-name";
    bus.set_critical_formatter(3, Topic::Assistant, [](const CriticalEvent& e) {
        return std::string("{\"v\":") + std::to_string(e.f[0]) + ",\"s\":\"" + e.str + "\"}";
    });
    std::mutex mu;
    std::vector<std::string> crit, logs;
    bus.subscribe(Topic::Assistant, [&](const Event& e) { std::lock_guard<std::mutex> lk(mu); crit.push_back(*e.data); });
    bus.subscribe(Topic::Log, [&](const Event& e) { std::lock_guard<std::mutex> lk(mu); logs.push_back(*e.data); });
    bus.start_dispatcher();
    CriticalEvent ce;
    ce.type_id = 3;
    ce.f[0] = 42;
    ce.str = kName;
    assert(bus.try_publish(ce));
    LogEvent le;
    const char text[] = "line \"q\"";
    le.len = sizeof(text) - 1;
    std::copy(text, text + le.len, le.text);
    assert(bus.try_publish_log(le));
    ce.type_id = 7;  // no formatter: counted as dropped
    assert(bus.try_publish(ce));
    assert(wait_for([&] { std::lock_guard<std::mutex> lk(mu); return !crit.empty() && !logs.empty(); }));
    assert(wait_for([&] { return bus.dropped() == 1; }));
    {
        std::lock_guard<std::mutex> lk(mu);
        assert(crit[0] == "{\"v\":42,\"s\":\"static-name\"}");
        assert(logs[0] == "\"line \\\"q\\\"\"");
    }
    bus.stop_dispatcher();
}

void test_overflow_counters() {
    EventBus bus;  // dispatcher not started: rings fill up
    CriticalEvent ce;
    LogEvent le;
    size_t ok = 0;
    for (size_t i = 0; i < kBusRingSize + 10; ++i) ok += bus.try_publish(ce) ? 1 : 0;
    assert(ok == kBusRingSize && bus.dropped() == 10);
    ok = 0;
    for (size_t i = 0; i < kBusRingSize + 5; ++i) ok += bus.try_publish_log(le) ? 1 : 0;
    assert(ok == kBusRingSize && bus.dropped_log() == 5);
}

void test_make_log_event() {
    LogEvent a = make_log_event("short line", 2);
    assert(a.len == 10 && a.level == 2 && std::string(a.text, a.len) == "short line");
    // 251 ASCII bytes + a 2-byte char straddling the 252-byte limit: the char is dropped whole, never split.
    std::string s(251, 'x');
    s += "\xD0\x96";
    LogEvent b = make_log_event(s);
    assert(b.len == 251 && std::string(b.text, b.len) == std::string(251, 'x'));
    LogEvent c = make_log_event(std::string(1000, 'y'));
    assert(c.len == sizeof(c.text));
    assert(make_log_event("").len == 0);
}

}  // namespace

int main() {
    assert(topic_coalesces(Topic::Status));
    for (size_t i = 1; i < kTopicCount; ++i) assert(!topic_coalesces(static_cast<Topic>(i)));
    test_order_and_no_loss();
    test_subscribe_publish_race();
    test_reentrancy();
    test_snapshot_semantics();
    test_try_publish_dispatch();
    test_overflow_counters();
    test_make_log_event();
    std::puts("event_bus_test: ok");
    return 0;
}
