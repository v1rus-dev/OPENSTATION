#include "core/event_bus.hpp"

#include <algorithm>
#include <cerrno>
#include <deque>
#include <poll.h>
#include <sys/eventfd.h>
#include <unistd.h>

#ifdef __linux__
#include <sys/prctl.h>
#endif

namespace openstation::core {

namespace {

struct Deferred {
    void* bus;
    Topic topic;
    Payload data;
};

// Per-thread re-entrancy state (AC-14): depth > 0 while this thread runs a subscriber callback.
struct ReentrancyState {
    int depth = 0;
    bool draining = false;
    std::deque<Deferred> deferred;
};
thread_local ReentrancyState t_state;

struct CallbackScope {
    CallbackScope() { ++t_state.depth; }
    ~CallbackScope() { --t_state.depth; }
};

}  // namespace

EventBus::EventBus() {
    efd_ = ::eventfd(0, EFD_NONBLOCK | EFD_CLOEXEC);
}

EventBus::~EventBus() {
    stop_dispatcher();
    if (efd_ >= 0) ::close(efd_);
}

uint64_t EventBus::publish(Topic topic, const json::Value& v) {
    return publish_raw(topic, v.dump(-1));
}

uint64_t EventBus::publish_raw(Topic topic, std::string json_text) {
    return deliver(topic, std::make_shared<const std::string>(std::move(json_text)));
}

uint64_t EventBus::deliver(Topic topic, Payload p) {
    if (t_state.depth > 0) {
        t_state.deferred.push_back({this, topic, std::move(p)});
        return 0;
    }
    uint64_t seq = 0;
    {
        TopicState& ts = topics_[static_cast<size_t>(topic)];
        std::lock_guard<std::mutex> lk(ts.mu);
        // seq is assigned and the event delivered under the topic mutex: delivery order == seq order inside a topic.
        seq = seq_.fetch_add(1, std::memory_order_relaxed) + 1;
        ts.last_seq = seq;
        ts.last = p;
        const Event e{topic, seq, p};
        CallbackScope scope;
        for (const Sub& s : ts.subs) s.cb(e);
    }
    // Publications made by callbacks run now, after the topic mutex is released (no self-deadlock).
    if (!t_state.draining) {
        t_state.draining = true;
        while (!t_state.deferred.empty()) {
            Deferred d = std::move(t_state.deferred.front());
            t_state.deferred.pop_front();
            static_cast<EventBus*>(d.bus)->deliver(d.topic, std::move(d.data));
        }
        t_state.draining = false;
    }
    return seq;
}

EventBus::SubId EventBus::subscribe(Topic topic, EventCb cb) {
    TopicState& ts = topics_[static_cast<size_t>(topic)];
    std::lock_guard<std::mutex> lk(ts.mu);
    const SubId id = next_sub_.fetch_add(1, std::memory_order_relaxed);
    ts.subs.push_back({id, std::move(cb)});
    ts.nsubs.store(ts.subs.size(), std::memory_order_relaxed);
    return id;
}

EventBus::SubId EventBus::subscribe_with_snapshot(Topic topic, const EventCb& on_snapshot, EventCb on_event) {
    TopicState& ts = topics_[static_cast<size_t>(topic)];
    std::lock_guard<std::mutex> lk(ts.mu);
    if (ts.last && on_snapshot) {
        CallbackScope scope;
        on_snapshot(Event{topic, ts.last_seq, ts.last});
    }
    const SubId id = next_sub_.fetch_add(1, std::memory_order_relaxed);
    ts.subs.push_back({id, std::move(on_event)});
    ts.nsubs.store(ts.subs.size(), std::memory_order_relaxed);
    return id;
}

void EventBus::unsubscribe(Topic topic, SubId id) {
    TopicState& ts = topics_[static_cast<size_t>(topic)];
    std::lock_guard<std::mutex> lk(ts.mu);
    ts.subs.erase(std::remove_if(ts.subs.begin(), ts.subs.end(), [id](const Sub& s) { return s.id == id; }),
                  ts.subs.end());
    ts.nsubs.store(ts.subs.size(), std::memory_order_relaxed);
}

size_t EventBus::subscriber_count(Topic topic) const {
    return topics_[static_cast<size_t>(topic)].nsubs.load(std::memory_order_relaxed);
}

void EventBus::wake() {
    // One eventfd write per dispatcher cycle (not per event): the flag is cleared by the dispatcher before it drains.
    if (efd_ >= 0 && !wake_pending_.exchange(true, std::memory_order_acq_rel)) {
        const uint64_t one = 1;
        ssize_t r = ::write(efd_, &one, sizeof(one));
        (void)r;  // EAGAIN (counter saturated) still leaves the fd readable
    }
}

bool EventBus::try_publish(const CriticalEvent& e) {
    if (!critical_.try_push(e)) {
        dropped_.fetch_add(1, std::memory_order_relaxed);
        return false;
    }
    wake();
    return true;
}

bool EventBus::try_publish_log(const LogEvent& e) {
    if (!log_.try_push(e)) {
        dropped_log_.fetch_add(1, std::memory_order_relaxed);
        return false;
    }
    wake();
    return true;
}

void EventBus::set_critical_formatter(uint16_t type_id, Topic topic, CriticalFormatter fn) {
    if (type_id >= kMaxCriticalTypes) return;
    formatters_[type_id] = Formatter{topic, std::move(fn)};
}

void EventBus::start_dispatcher() {
    if (running_.exchange(true)) return;
    dispatcher_ = std::thread(&EventBus::dispatch_loop, this);
}

void EventBus::stop_dispatcher() {
    if (!running_.exchange(false)) return;
    wake_pending_.store(true);
    if (efd_ >= 0) {
        const uint64_t one = 1;
        ssize_t r = ::write(efd_, &one, sizeof(one));
        (void)r;
    }
    if (dispatcher_.joinable()) dispatcher_.join();
    wake_pending_.store(false);
}

void EventBus::dispatch_loop() {
#ifdef __linux__
    prctl(PR_SET_NAME, "os-bus", 0, 0, 0);
#endif
    while (running_.load()) {
        struct pollfd pfd {efd_, POLLIN, 0};
        const int pr = ::poll(&pfd, 1, 1000);
        if (pr < 0 && errno != EINTR) break;
        if (pr > 0) {
            uint64_t cnt = 0;
            ssize_t r = ::read(efd_, &cnt, sizeof(cnt));
            (void)r;
        }
        // Clear before draining: a push after this point re-arms the eventfd.
        wake_pending_.store(false, std::memory_order_release);
        CriticalEvent ce;
        while (critical_.pop(ce)) {
            const Formatter* f = ce.type_id < kMaxCriticalTypes ? &formatters_[ce.type_id] : nullptr;
            if (!f || !f->fn) {
                dropped_.fetch_add(1, std::memory_order_relaxed);
                continue;
            }
            deliver(f->topic, std::make_shared<const std::string>(f->fn(ce)));
        }
        LogEvent le;
        while (log_.pop(le)) {
            const std::string line(le.text, std::min<size_t>(le.len, sizeof(le.text)));
            deliver(Topic::Log, std::make_shared<const std::string>(json::Value::escape(line)));
        }
    }
}

}  // namespace openstation::core
