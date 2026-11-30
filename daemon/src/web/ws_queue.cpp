#include "web/ws_queue.hpp"

#include <algorithm>
#include <cstring>

namespace openstation {

namespace {
constexpr size_t kFrameOverhead = 10;  // worst-case WS header, counted per queued message
}

size_t ws_encode_header(uint8_t opcode, size_t len, uint8_t out[10]) {
    out[0] = static_cast<uint8_t>(0x80 | (opcode & 0x0F));
    if (len <= 125) {
        out[1] = static_cast<uint8_t>(len);
        return 2;
    }
    if (len <= 65535) {
        out[1] = 126;
        out[2] = static_cast<uint8_t>((len >> 8) & 0xFF);
        out[3] = static_cast<uint8_t>(len & 0xFF);
        return 4;
    }
    out[1] = 127;
    for (int i = 0; i < 8; ++i) out[2 + i] = static_cast<uint8_t>((static_cast<uint64_t>(len) >> ((7 - i) * 8)) & 0xFF);
    return 10;
}

WsQueue::WsQueue(std::function<void()> wake, Config cfg)
    : cfg_(cfg),
      wake_(std::move(wake)),
      pcm_buf_(cfg.pcm_slots * cfg.pcm_slot_bytes),
      pcm_len_(cfg.pcm_slots, 0),
      pcm_cur_(cfg.pcm_slot_bytes) {}

bool WsQueue::any_queued_locked() const {
    return !events_.empty() || status_.msg || !control_.empty() || pcm_count_ > 0;
}

void WsQueue::touch_nonempty_locked(bool& need_wake) {
    if (!nonempty_) {
        nonempty_ = true;
        progress_ = Clock::now();  // the stall clock starts when data appears, not when the client was last idle
        need_wake = true;
    }
}

WsQueue::Push WsQueue::push_text(core::Topic topic, core::Payload msg) {
    bool need_wake = false;
    Push result = Push::Queued;
    {
        std::lock_guard<std::mutex> lk(mu_);
        if (closed_) return Push::Closed;
        if (core::topic_coalesces(topic)) {
            result = status_.msg ? Push::Coalesced : Push::Queued;
            if (!status_.msg) status_.ticket = ++ticket_;  // keeps its place in line while it is overwritten
            status_.msg = std::move(msg);
            touch_nonempty_locked(need_wake);
        } else {
            const size_t sz = msg->size() + kFrameOverhead;
            const size_t status_sz = status_.msg ? status_.msg->size() + kFrameOverhead : 0;
            if (sz > cfg_.limit_bytes || events_bytes_ + status_sz + sz > cfg_.limit_bytes) {
                // Overflow: pending non-coalescing events are discarded (the client resyncs from a snapshot).
                events_.clear();
                events_bytes_ = 0;
                resyncs_.fetch_add(1, std::memory_order_relaxed);
                const auto now = Clock::now();
                if (resync_seen_ && now - last_resync_ < cfg_.resync_window) {
                    storm_ = true;
                    need_wake = true;  // the writer may be asleep with nothing pending: tell it to look at verdict()
                } else {
                    resync_seen_ = true;
                    last_resync_ = now;
                }
                result = Push::ResyncNeeded;
            } else {
                events_.push_back(Entry{++ticket_, std::move(msg), 0x01});
                events_bytes_ += sz;
                touch_nonempty_locked(need_wake);
            }
        }
    }
    if (need_wake && wake_) wake_();
    return result;
}

void WsQueue::apply_resync(core::Payload snapshot) {
    bool need_wake = false;
    {
        std::lock_guard<std::mutex> lk(mu_);
        if (closed_ || !snapshot || status_.msg) return;  // a pending status is at least as fresh
        status_.ticket = ++ticket_;
        status_.msg = std::move(snapshot);
        touch_nonempty_locked(need_wake);
    }
    if (need_wake && wake_) wake_();
}

bool WsQueue::push_pcm(const int16_t* pcm, size_t samples) {
    const size_t bytes = samples * sizeof(int16_t);
    if (bytes == 0 || bytes > cfg_.pcm_slot_bytes || cfg_.pcm_slots == 0) {
        pcm_dropped_.fetch_add(1, std::memory_order_relaxed);
        return false;
    }
    bool need_wake = false;
    {
        std::unique_lock<std::mutex> lk(mu_, std::try_to_lock);
        if (!lk.owns_lock()) {
            pcm_dropped_.fetch_add(1, std::memory_order_relaxed);  // never wait on the capture thread
            return false;
        }
        if (closed_) return false;
        if (pcm_count_ == cfg_.pcm_slots) {  // overwrite the oldest WHOLE frame (the one in flight lives in pcm_cur_)
            pcm_head_ = (pcm_head_ + 1) % cfg_.pcm_slots;
            --pcm_count_;
            pcm_dropped_.fetch_add(1, std::memory_order_relaxed);
        }
        const size_t slot = (pcm_head_ + pcm_count_) % cfg_.pcm_slots;
        std::memcpy(pcm_buf_.data() + slot * cfg_.pcm_slot_bytes, pcm, bytes);
        pcm_len_[slot] = static_cast<uint32_t>(bytes);
        ++pcm_count_;
        touch_nonempty_locked(need_wake);
    }
    if (need_wake && wake_) wake_();
    return true;
}

bool WsQueue::push_control(uint8_t opcode, const void* data, size_t len) {
    if (len > 125) return false;
    bool need_wake = false;
    {
        std::lock_guard<std::mutex> lk(mu_);
        if (closed_ || control_.size() >= cfg_.max_control) return false;
        control_.push_back(Entry{0, std::make_shared<const std::string>(static_cast<const char*>(data), len), opcode});
        touch_nonempty_locked(need_wake);
    }
    if (need_wake && wake_) wake_();
    return true;
}

void WsQueue::close() {
    std::lock_guard<std::mutex> lk(mu_);
    closed_ = true;
}

void WsQueue::begin_close(uint16_t code) {
    bool need_wake = false;
    {
        std::lock_guard<std::mutex> lk(mu_);
        if (closed_) return;
        events_.clear();
        events_bytes_ = 0;
        status_.msg.reset();
        control_.clear();
        pcm_count_ = 0;
        const char body[2] = {static_cast<char>(code >> 8), static_cast<char>(code & 0xFF)};
        control_.push_back(Entry{0, std::make_shared<const std::string>(body, 2), 0x08});
        closed_ = true;
        touch_nonempty_locked(need_wake);
    }
    if (need_wake && wake_) wake_();
}

bool WsQueue::pick_next_locked() {
    auto start_text = [&](const Entry& e) {
        cur_.text = e.msg;
        cur_.hlen = ws_encode_header(e.opcode, e.msg->size(), cur_.hdr);
        cur_.body = reinterpret_cast<const uint8_t*>(e.msg->data());
        cur_.blen = e.msg->size();
    };
    if (!control_.empty()) {
        start_text(control_.front());
        control_.pop_front();
    } else {
        const bool text_avail = !events_.empty() || status_.msg;
        const bool pcm_avail = pcm_count_ > 0;
        if (!text_avail && !pcm_avail) return false;
        if (pcm_avail && (!text_avail || prefer_pcm_)) {
            const size_t len = pcm_len_[pcm_head_];
            std::memcpy(pcm_cur_.data(), pcm_buf_.data() + pcm_head_ * cfg_.pcm_slot_bytes, len);
            pcm_head_ = (pcm_head_ + 1) % cfg_.pcm_slots;
            --pcm_count_;
            cur_.text.reset();
            cur_.hlen = ws_encode_header(0x02, len, cur_.hdr);
            cur_.body = pcm_cur_.data();
            cur_.blen = len;
            prefer_pcm_ = false;
        } else {
            const bool take_status = status_.msg && (events_.empty() || status_.ticket < events_.front().ticket);
            if (take_status) {
                start_text(status_);
                status_.msg.reset();
            } else {
                start_text(events_.front());
                events_bytes_ -= events_.front().msg->size() + kFrameOverhead;
                events_.pop_front();
            }
            prefer_pcm_ = true;
        }
    }
    cur_.hoff = 0;
    cur_.boff = 0;
    cur_.active = true;
    return true;
}

bool WsQueue::next_chunk(Chunk& out) {
    if (!cur_.active) {
        std::lock_guard<std::mutex> lk(mu_);
        if (!pick_next_locked()) {
            nonempty_ = false;  // under the same mutex as the producers' check: the next push re-signals
            return false;
        }
    }
    if (cur_.hoff < cur_.hlen) {
        out = Chunk{cur_.hdr + cur_.hoff, cur_.hlen - cur_.hoff, cur_.blen > 0};
    } else {
        out = Chunk{cur_.body + cur_.boff, cur_.blen - cur_.boff, false};
    }
    return true;
}

void WsQueue::advance(size_t n) {
    if (!cur_.active || n == 0) return;
    if (cur_.hoff < cur_.hlen) {
        const size_t h = std::min(n, cur_.hlen - cur_.hoff);
        cur_.hoff += h;
        n -= h;
    }
    cur_.boff += std::min(n, cur_.blen - cur_.boff);
    if (cur_.hoff == cur_.hlen && cur_.boff == cur_.blen) {
        cur_.active = false;
        cur_.text.reset();
    }
    std::lock_guard<std::mutex> lk(mu_);
    progress_ = Clock::now();
}

bool WsQueue::has_pending() const {
    std::lock_guard<std::mutex> lk(mu_);
    return cur_.active || any_queued_locked();
}

WsQueue::Verdict WsQueue::verdict() {
    std::lock_guard<std::mutex> lk(mu_);
    if (storm_) return Verdict::ResyncStorm;
    if ((cur_.active || any_queued_locked()) && Clock::now() - progress_ > cfg_.stall) return Verdict::Stalled;
    return Verdict::Ok;
}

size_t WsQueue::queued_bytes() const {
    std::lock_guard<std::mutex> lk(mu_);
    return events_bytes_ + (status_.msg ? status_.msg->size() + kFrameOverhead : 0);
}

}  // namespace openstation
