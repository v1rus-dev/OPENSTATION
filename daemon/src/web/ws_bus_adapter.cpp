#include "web/ws_bus_adapter.hpp"

#include <sys/eventfd.h>
#include <sys/socket.h>
#include <unistd.h>

#include "utils/json_min.hpp"

namespace openstation {

using core::Payload;
using core::Topic;

WsClient::WsClient(int fd)
    : conn_fd(fd), wake_fd(::eventfd(0, EFD_NONBLOCK | EFD_CLOEXEC)), queue([this] { wake(); }) {}

WsClient::~WsClient() {
    if (wake_fd >= 0) ::close(wake_fd);
}

void WsClient::wake() {
    const uint64_t one = 1;
    ssize_t r = ::write(wake_fd, &one, sizeof(one));
    (void)r;  // EAGAIN means the counter is saturated: the fd is readable anyway
}

WsBusAdapter::~WsBusAdapter() {
    std::lock_guard<std::mutex> lk(sub_mu_);
    if (subscribed_ && bus_) {
        for (size_t i = 0; i < core::kTopicCount; ++i) bus_->unsubscribe(static_cast<Topic>(i), subs_[i]);
    }
}

std::string WsBusAdapter::legacy_message(Topic topic, const std::string& payload) {
    // Keys are alphabetical, exactly like json::Value::dump() produced them before the bus ("data" < "type").
    switch (topic) {
        case Topic::Status: return "{\"data\":" + payload + ",\"type\":\"telemetry\"}";
        case Topic::Assistant: return payload;  // the assistant event object, as published
        case Topic::Ota: return "{\"data\":" + payload + ",\"type\":\"ota\"}";
        case Topic::Weather: return "{\"data\":" + payload + ",\"type\":\"weather_event\"}";
        case Topic::Log: return "{\"line\":" + payload + ",\"type\":\"log\"}";  // payload is a JSON string literal
        case Topic::Timers:
        case Topic::Alarms: {
            json::Value v;
            if (!json::Parser::parse(payload, v) || !v.is_obj()) v = json::Value::make_obj();
            v["type"] = json::Value::make_str(topic == Topic::Timers ? "timer_fired" : "alarm_fired");
            return v.dump(-1);
        }
        case Topic::Count: break;
    }
    return payload;
}

std::shared_ptr<WsClient> WsBusAdapter::add_client(int conn_fd) {
    auto c = std::make_shared<WsClient>(conn_fd);
    std::lock_guard<std::mutex> sub(sub_mu_);
    {
        std::lock_guard<std::mutex> lk(clients_mu_);
        clients_.push_back(c);
        count_.store(clients_.size(), std::memory_order_relaxed);
    }
    // Subscribe only while a client exists: with no `status` subscriber the main loop skips build_status_json() (AC-15).
    if (bus_ && !subscribed_) {
        for (size_t i = 0; i < core::kTopicCount; ++i) {
            subs_[i] = bus_->subscribe(static_cast<Topic>(i), [this](const core::Event& e) { on_bus_event(e); });
        }
        subscribed_ = true;
    }
    return c;
}

void WsBusAdapter::remove_client(const std::shared_ptr<WsClient>& c) {
    std::lock_guard<std::mutex> sub(sub_mu_);
    size_t left = 0;
    {
        std::lock_guard<std::mutex> lk(clients_mu_);
        for (auto it = clients_.begin(); it != clients_.end(); ++it) {
            if (*it == c) {
                clients_.erase(it);
                break;
            }
        }
        left = clients_.size();
        count_.store(left, std::memory_order_relaxed);
    }
    c->dead.store(true);
    c->queue.close();
    if (left == 0 && subscribed_ && bus_) {
        for (size_t i = 0; i < core::kTopicCount; ++i) bus_->unsubscribe(static_cast<Topic>(i), subs_[i]);
        subscribed_ = false;
    }
}

void WsBusAdapter::shutdown_all() {
    std::lock_guard<std::mutex> lk(clients_mu_);
    for (const auto& c : clients_) {
        c->dead.store(true);
        c->wake();
        ::shutdown(c->conn_fd, SHUT_RDWR);  // fd is closed only after remove_client() (same mutex)
    }
}

void WsBusAdapter::on_bus_event(const core::Event& e) {
    if (count_.load(std::memory_order_relaxed) == 0 || !e.data) return;
    dispatch(e.topic, std::make_shared<const std::string>(legacy_message(e.topic, *e.data)));  // once per publication
}

void WsBusAdapter::dispatch(Topic topic, Payload msg) {
    std::vector<std::shared_ptr<WsClient>> snap;
    {
        std::lock_guard<std::mutex> lk(clients_mu_);
        snap = clients_;
    }
    if (core::topic_coalesces(topic)) {
        std::lock_guard<std::mutex> lk(status_mu_);
        last_status_ = msg;
    }
    for (const auto& c : snap) {
        if (c->dead.load(std::memory_order_relaxed)) continue;
        if (c->queue.push_text(topic, msg) == WsQueue::Push::ResyncNeeded) {
            // Legacy has no `resync` op: the web UI's equivalent is a fresh telemetry message.
            Payload snapshot;
            {
                std::lock_guard<std::mutex> lk(status_mu_);
                snapshot = last_status_;
            }
            c->queue.apply_resync(std::move(snapshot));
        }
    }
}

void WsBusAdapter::broadcast_text(const std::string& text) {
    if (count_.load(std::memory_order_relaxed) == 0) return;
    static const char kTelemetryTail[] = ",\"type\":\"telemetry\"}";
    const size_t tl = sizeof(kTelemetryTail) - 1;
    const bool telemetry = text.size() >= tl && text.compare(text.size() - tl, tl, kTelemetryTail) == 0;
    dispatch(telemetry ? Topic::Status : Topic::Assistant, std::make_shared<const std::string>(text));
}

void WsBusAdapter::broadcast_pcm(const int16_t* pcm, size_t samples) {
    if (!pcm || samples == 0) return;
    std::unique_lock<std::mutex> lk(clients_mu_, std::try_to_lock);
    if (!lk.owns_lock()) return;  // a client is joining/leaving: skip this frame rather than block capture
    for (const auto& c : clients_) {
        if (c->want_audio.load(std::memory_order_relaxed) && !c->dead.load(std::memory_order_relaxed)) {
            c->queue.push_pcm(pcm, samples);
        }
    }
}

}  // namespace openstation
