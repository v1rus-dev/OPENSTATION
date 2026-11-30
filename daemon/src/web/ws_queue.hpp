#pragma once

#include <atomic>
#include <chrono>
#include <cstddef>
#include <cstdint>
#include <deque>
#include <functional>
#include <memory>
#include <mutex>
#include <vector>

#include "core/event_bus.hpp"

namespace openstation {

// Server->client WebSocket frame header (no mask). Returns the header length (2, 4 or 10).
size_t ws_encode_header(uint8_t opcode, size_t len, uint8_t out[10]);

// Outgoing queue of ONE WebSocket client (AC-15). Producers (bus subscribers, capture thread) only append under a
// short mutex and never touch the socket; the single writer (the connection thread) drains it through
// next_chunk()/advance(). A frame whose first byte was handed to the socket is never dropped.
//   - total pending size is capped (`limit_bytes`); `status` coalesces into one slot (last value wins);
//   - PCM lives in a preallocated frame ring: full -> the oldest whole frame is dropped; no malloc, try_lock only;
//   - other topics overflow into ResyncNeeded: the pending non-coalescing events are discarded and the caller
//     installs a fresh snapshot (apply_resync); a second resync within `resync_window` -> Verdict::ResyncStorm;
//   - no write progress for `stall` while data is pending -> Verdict::Stalled.
// Both verdicts mean "close with 1008" and are decided by the writer thread via verdict().
class WsQueue {
public:
    using Clock = std::chrono::steady_clock;

    struct Config {
        size_t limit_bytes = 256 * 1024;
        std::chrono::milliseconds stall{2000};
        std::chrono::milliseconds resync_window{10000};
        size_t pcm_slots = 16;
        size_t pcm_slot_bytes = 2048;  // capture frames are 320 samples = 640 bytes
        size_t max_control = 8;
    };
    enum class Push { Queued, Coalesced, ResyncNeeded, Closed };
    enum class Verdict { Ok, Stalled, ResyncStorm };
    struct Chunk {
        const uint8_t* data = nullptr;
        size_t len = 0;
        bool more = false;  // more bytes of the same frame follow (MSG_MORE hint)
    };

    // `wake` is called (outside the queue mutex) on the transition "nothing pending" -> "something pending".
    explicit WsQueue(std::function<void()> wake, Config cfg);
    explicit WsQueue(std::function<void()> wake) : WsQueue(std::move(wake), Config{}) {}

    // ---- producers (any thread) ----
    // `msg` is a complete text message (legacy JSON). Coalescing topics replace the pending value of their slot.
    Push push_text(core::Topic topic, core::Payload msg);
    // After ResyncNeeded: install the fresh snapshot (a status message) in the coalescing slot.
    void apply_resync(core::Payload snapshot);
    // Capture thread: try_lock only, no allocation. false = frame not queued (lock busy / oversize).
    bool push_pcm(const int16_t* pcm, size_t samples);
    // Ping/pong (<= 125 bytes), sent before queued data. Dropped when `max_control` are already pending.
    bool push_control(uint8_t opcode, const void* data, size_t len);
    void close();  // later pushes return Closed
    // Discards everything not yet started, queues a Close frame with `code` after the frame in flight and closes the
    // queue to further pushes. The writer flushes it and then drops the connection.
    void begin_close(uint16_t code);

    // ---- writer (connection thread only) ----
    bool next_chunk(Chunk& out);  // false: nothing to send (the next push signals `wake`)
    void advance(size_t n);       // n bytes of the last chunk were written
    bool has_pending() const;
    Verdict verdict();

    uint64_t pcm_dropped() const { return pcm_dropped_.load(std::memory_order_relaxed); }
    uint64_t resyncs() const { return resyncs_.load(std::memory_order_relaxed); }
    size_t queued_bytes() const;

private:
    struct Entry {
        uint64_t ticket = 0;
        core::Payload msg;
        uint8_t opcode = 0x01;
    };
    struct Cur {
        bool active = false;
        uint8_t hdr[10] = {};
        size_t hlen = 0, hoff = 0;
        core::Payload text;       // keeps the shared buffer alive while it is written
        const uint8_t* body = nullptr;
        size_t blen = 0, boff = 0;
    };

    bool pick_next_locked();  // fills cur_ from the queues
    bool any_queued_locked() const;
    void touch_nonempty_locked(bool& need_wake);

    Config cfg_;
    std::function<void()> wake_;
    mutable std::mutex mu_;
    std::deque<Entry> events_;  // non-coalescing text, FIFO
    size_t events_bytes_ = 0;
    Entry status_;              // coalescing slot (msg == nullptr: empty)
    std::deque<Entry> control_;
    uint64_t ticket_ = 0;
    // PCM frame ring (preallocated in the constructor)
    std::vector<uint8_t> pcm_buf_;
    std::vector<uint32_t> pcm_len_;
    size_t pcm_head_ = 0, pcm_count_ = 0;
    std::vector<uint8_t> pcm_cur_;  // the frame being written (copied out of the ring)
    bool prefer_pcm_ = false;

    Cur cur_;  // touched only by the writer thread
    bool nonempty_ = false;
    bool closed_ = false;
    Clock::time_point progress_{};
    bool resync_seen_ = false;
    Clock::time_point last_resync_{};
    bool storm_ = false;
    std::atomic<uint64_t> pcm_dropped_{0};
    std::atomic<uint64_t> resyncs_{0};
};

}  // namespace openstation
