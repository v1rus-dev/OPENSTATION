#pragma once

#include <algorithm>
#include <array>
#include <atomic>
#include <cstdint>
#include <cstring>
#include <functional>
#include <memory>
#include <mutex>
#include <string>
#include <thread>
#include <vector>

#include "core/mpsc_ring.hpp"
#include "utils/json_min.hpp"

namespace openstation::core {

// M1 topics (spec §3). Only `status` coalesces: its guarantee is "the last value", seq gaps are allowed
// (the per-client queue keeps one pending status message, see web/ws_queue.hpp).
enum class Topic : uint8_t { Status, Assistant, Timers, Alarms, Ota, Weather, Log, Count };
constexpr size_t kTopicCount = static_cast<size_t>(Topic::Count);
constexpr bool topic_coalesces(Topic t) { return t == Topic::Status; }

// Serialized once per publication; every subscriber shares the same immutable buffer.
using Payload = std::shared_ptr<const std::string>;

struct Event {
    Topic topic = Topic::Status;
    uint64_t seq = 0;
    Payload data;
};

// POD records for try_publish (audio / capture threads, Logger sink): no JSON, no allocation on the producer side.
struct CriticalEvent {
    uint16_t type_id = 0;  // index into the formatter table, < kMaxCriticalTypes
    uint8_t nfields = 0;
    uint8_t reserved8 = 0;
    uint32_t reserved32 = 0;
    int64_t f[6] = {};
    const char* str = nullptr;  // must point to a string with static storage duration
};
static_assert(sizeof(CriticalEvent) == 64, "critical ring record is 64 bytes");

struct LogEvent {
    uint8_t level = 0;
    uint8_t reserved8 = 0;
    uint16_t len = 0;
    char text[252] = {};  // truncated, not NUL-terminated by contract (len bytes)
};
static_assert(sizeof(LogEvent) == 256, "log ring record is 256 bytes");

// Logger sink helper: a line longer than LogEvent::text is cut on a UTF-8 boundary (never mid-sequence).
inline LogEvent make_log_event(const std::string& line, uint8_t level = 0) {
    LogEvent le;
    size_t n = std::min(line.size(), sizeof(le.text));
    while (n > 0 && n < line.size() && (static_cast<unsigned char>(line[n]) & 0xC0) == 0x80) --n;
    std::memcpy(le.text, line.data(), n);
    le.len = static_cast<uint16_t>(n);
    le.level = level;
    return le;
}

constexpr size_t kBusRingSize = 4096;
constexpr size_t kMaxCriticalTypes = 32;

class EventBus {
public:
    using EventCb = std::function<void(const Event&)>;
    using SubId = uint64_t;
    // Builds the JSON of a critical record; runs on the dispatcher thread only.
    using CriticalFormatter = std::function<std::string(const CriticalEvent&)>;

    EventBus();
    ~EventBus();
    EventBus(const EventBus&) = delete;
    EventBus& operator=(const EventBus&) = delete;

    // Ordinary threads. Serializes once; returns the assigned seq, or 0 when the event was deferred because it was
    // published from inside a subscriber callback (delivered after that callback returns, with a later seq).
    uint64_t publish(Topic topic, const json::Value& v);
    uint64_t publish_raw(Topic topic, std::string json_text);

    // Audio / capture threads and the Logger sink: never blocks, never allocates. false = ring full (counted).
    bool try_publish(const CriticalEvent& e);
    bool try_publish_log(const LogEvent& e);

    // Register before start_dispatcher(). A record whose type has no formatter is counted as dropped.
    void set_critical_formatter(uint16_t type_id, Topic topic, CriticalFormatter fn);
    void start_dispatcher();  // thread "os-bus"
    void stop_dispatcher();

    // Callbacks run under the topic mutex: they must be short and must not call (un)subscribe. A publish from
    // inside a callback is deferred (see publish()).
    SubId subscribe(Topic topic, EventCb cb);
    // Atomic w.r.t. publish: on_snapshot gets the last event of the topic (if any), then on_event only gets events
    // with seq > snapshot.seq; no loss, no duplicates.
    SubId subscribe_with_snapshot(Topic topic, const EventCb& on_snapshot, EventCb on_event);
    void unsubscribe(Topic topic, SubId id);
    size_t subscriber_count(Topic topic) const;

    uint64_t dropped() const { return dropped_.load(std::memory_order_relaxed); }
    uint64_t dropped_log() const { return dropped_log_.load(std::memory_order_relaxed); }

private:
    struct Sub {
        SubId id;
        EventCb cb;
    };
    struct TopicState {
        std::mutex mu;
        uint64_t last_seq = 0;
        Payload last;
        std::vector<Sub> subs;
        std::atomic<size_t> nsubs{0};
    };
    struct Formatter {
        Topic topic = Topic::Status;
        CriticalFormatter fn;
    };

    uint64_t deliver(Topic topic, Payload p);
    void wake();
    void dispatch_loop();

    std::array<TopicState, kTopicCount> topics_;
    std::atomic<uint64_t> seq_{0};
    std::atomic<SubId> next_sub_{1};

    MpscRing<CriticalEvent, kBusRingSize> critical_;
    MpscRing<LogEvent, kBusRingSize> log_;
    std::atomic<uint64_t> dropped_{0};
    std::atomic<uint64_t> dropped_log_{0};
    std::array<Formatter, kMaxCriticalTypes> formatters_;

    int efd_ = -1;
    std::atomic<bool> wake_pending_{false};
    std::atomic<bool> running_{false};
    std::thread dispatcher_;
};

}  // namespace openstation::core
