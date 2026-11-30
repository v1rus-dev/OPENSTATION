#pragma once

#include <array>
#include <atomic>
#include <cstddef>
#include <cstdint>
#include <memory>
#include <mutex>
#include <string>
#include <vector>

#include "core/event_bus.hpp"
#include "web/ws_queue.hpp"

namespace openstation {

// One legacy /ws connection as seen by producers: its outgoing queue plus the eventfd that wakes the connection
// thread (the only writer of the socket).
struct WsClient {
    explicit WsClient(int conn_fd);
    ~WsClient();
    WsClient(const WsClient&) = delete;
    WsClient& operator=(const WsClient&) = delete;
    void wake();

    const int conn_fd;  // owned by the connection thread; used by the adapter only for shutdown under its lock
    int wake_fd = -1;
    WsQueue queue;
    std::atomic<bool> want_audio{false};
    std::atomic<bool> dead{false};
};

// EventBus -> legacy `/ws` (AC-16): every topic is mapped to the JSON the web UI always received and pushed into the
// queue of each connected client. PCM bypasses the bus (capture thread -> client rings). With no bus attached
// (T-12a: main.cpp still publishes through the temporary broadcast_* wrappers) only the wrappers feed the queues.
class WsBusAdapter {
public:
    explicit WsBusAdapter(core::EventBus* bus = nullptr) : bus_(bus) {}
    ~WsBusAdapter();
    WsBusAdapter(const WsBusAdapter&) = delete;
    WsBusAdapter& operator=(const WsBusAdapter&) = delete;

    void set_bus(core::EventBus* bus) { bus_ = bus; }  // before the first client

    std::shared_ptr<WsClient> add_client(int conn_fd);
    void remove_client(const std::shared_ptr<WsClient>& c);
    size_t client_count() const { return count_.load(std::memory_order_relaxed); }
    // Marks every client dead, wakes its thread and shuts its socket down (server stop).
    void shutdown_all();

    // Temporary wrappers for main.cpp until T-12b moves the publishers to the bus. `text` is a complete legacy
    // message; a telemetry message takes the coalescing path, everything else is a regular event.
    void broadcast_text(const std::string& text);
    // Capture thread: never blocks (try_lock everywhere), never allocates.
    void broadcast_pcm(const int16_t* pcm, size_t samples);

    // Legacy JSON of a bus payload (pure; AC-16 golden tests). `payload` is the topic's data JSON as published.
    static std::string legacy_message(core::Topic topic, const std::string& payload);

private:
    void dispatch(core::Topic topic, core::Payload msg);
    void on_bus_event(const core::Event& e);

    core::EventBus* bus_;
    mutable std::mutex sub_mu_;  // serializes bus (un)subscription; order: sub_mu_ -> clients_mu_ / topic mutex
    std::array<core::EventBus::SubId, core::kTopicCount> subs_{};
    bool subscribed_ = false;

    mutable std::mutex clients_mu_;  // taken by bus callbacks (under the topic mutex): never held while subscribing
    std::vector<std::shared_ptr<WsClient>> clients_;
    std::atomic<size_t> count_{0};

    std::mutex status_mu_;
    core::Payload last_status_;  // last telemetry message: the resync snapshot
};

}  // namespace openstation
