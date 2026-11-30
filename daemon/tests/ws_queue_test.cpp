// WsQueue (T-12a, AC-15): partial writes, size limit + resync, status coalescing, stall verdict, PCM frame ring,
// wake-on-transition, and a producers-vs-writer stress run (meant for TSan).
#include "web/ws_queue.hpp"

#include <atomic>
#include <cassert>
#include <chrono>
#include <cstdio>
#include <cstring>
#include <string>
#include <thread>
#include <vector>

using namespace openstation;
using core::Topic;
using namespace std::chrono_literals;

namespace {

core::Payload P(const std::string& s) { return std::make_shared<const std::string>(s); }

// Drains everything the writer would send, `step` bytes per write (0 = whole chunk).
std::string drain(WsQueue& q, size_t step = 0) {
    std::string out;
    WsQueue::Chunk c;
    while (q.next_chunk(c)) {
        const size_t n = step ? std::min(step, c.len) : c.len;
        out.append(reinterpret_cast<const char*>(c.data), n);
        q.advance(n);
    }
    return out;
}

struct Frame {
    uint8_t opcode;
    std::string payload;
};

// Parses an unmasked server->client byte stream; asserts it is made of whole frames only.
std::vector<Frame> parse_frames(const std::string& s) {
    std::vector<Frame> v;
    size_t i = 0;
    while (i < s.size()) {
        assert(i + 2 <= s.size());
        const uint8_t b0 = static_cast<uint8_t>(s[i]), b1 = static_cast<uint8_t>(s[i + 1]);
        assert((b0 & 0x80) != 0 && (b1 & 0x80) == 0);
        size_t len = b1, h = 2;
        if (len == 126) {
            len = (static_cast<uint8_t>(s[i + 2]) << 8) | static_cast<uint8_t>(s[i + 3]);
            h = 4;
        } else if (len == 127) {
            len = 0;
            for (int k = 0; k < 8; ++k) len = (len << 8) | static_cast<uint8_t>(s[i + 2 + k]);
            h = 10;
        }
        assert(i + h + len <= s.size());
        v.push_back({static_cast<uint8_t>(b0 & 0x0F), s.substr(i + h, len)});
        i += h + len;
    }
    return v;
}

void test_header() {
    uint8_t h[10];
    assert(ws_encode_header(0x01, 5, h) == 2 && h[0] == 0x81 && h[1] == 5);
    assert(ws_encode_header(0x02, 125, h) == 2 && h[0] == 0x82 && h[1] == 125);
    assert(ws_encode_header(0x01, 126, h) == 4 && h[1] == 126 && h[2] == 0 && h[3] == 126);
    assert(ws_encode_header(0x01, 65535, h) == 4 && h[2] == 0xFF && h[3] == 0xFF);
    assert(ws_encode_header(0x01, 65536, h) == 10 && h[1] == 127 && h[7] == 1 && h[8] == 0 && h[9] == 0);
}

void test_partial_write_and_order() {
    WsQueue q([] {});
    q.push_text(Topic::Assistant, P("one"));
    q.push_text(Topic::Timers, P(std::string(70000, 'x')));  // 10-byte header
    q.push_text(Topic::Ota, P("three"));
    const auto fr = parse_frames(drain(q, 7));  // 7 bytes per write
    assert(fr.size() == 3 && fr[0].payload == "one" && fr[1].payload.size() == 70000 && fr[2].payload == "three");
    assert(!q.has_pending());
}

void test_status_coalescing() {
    WsQueue q([] {});
    assert(q.push_text(Topic::Status, P("s1")) == WsQueue::Push::Queued);
    q.push_text(Topic::Assistant, P("a"));
    assert(q.push_text(Topic::Status, P("s2")) == WsQueue::Push::Coalesced);
    assert(q.push_text(Topic::Status, P("s3")) == WsQueue::Push::Coalesced);
    const auto fr = parse_frames(drain(q));
    assert(fr.size() == 2);                 // one status, one event
    assert(fr[0].payload == "s3");          // last value, in the place of the first status
    assert(fr[1].payload == "a");
}

void test_overflow_resync_and_inflight_frame() {
    WsQueue::Config cfg;
    cfg.limit_bytes = 1000;
    cfg.resync_window = 10s;
    WsQueue q([] {}, cfg);
    assert(q.push_text(Topic::Assistant, P(std::string(400, 'a'))) == WsQueue::Push::Queued);
    // Start writing frame 1 (partial), then overflow the queue: the frame already on the wire must stay intact.
    WsQueue::Chunk c;
    assert(q.next_chunk(c));
    std::string wire(reinterpret_cast<const char*>(c.data), c.len);  // header
    q.advance(c.len);
    assert(q.next_chunk(c));
    wire.append(reinterpret_cast<const char*>(c.data), 100);
    q.advance(100);
    assert(q.push_text(Topic::Assistant, P(std::string(400, 'b'))) == WsQueue::Push::Queued);
    assert(q.push_text(Topic::Assistant, P(std::string(400, 'c'))) == WsQueue::Push::Queued);
    assert(q.push_text(Topic::Assistant, P(std::string(400, 'd'))) == WsQueue::Push::ResyncNeeded);
    assert(q.resyncs() == 1 && q.verdict() == WsQueue::Verdict::Ok);
    q.apply_resync(P("snapshot"));
    wire += drain(q);
    const auto fr = parse_frames(wire);
    assert(fr.size() == 2);
    assert(fr[0].payload == std::string(400, 'a'));  // partially written frame completed, never dropped
    assert(fr[1].payload == "snapshot");             // pending events discarded, fresh snapshot instead
    // Second resync within the window -> 1008.
    q.push_text(Topic::Assistant, P(std::string(400, 'e')));
    q.push_text(Topic::Assistant, P(std::string(400, 'f')));
    assert(q.push_text(Topic::Assistant, P(std::string(400, 'g'))) == WsQueue::Push::ResyncNeeded);
    assert(q.verdict() == WsQueue::Verdict::ResyncStorm);
    // A single oversize event is an overflow as well.
    WsQueue q2([] {}, cfg);
    assert(q2.push_text(Topic::Ota, P(std::string(5000, 'z'))) == WsQueue::Push::ResyncNeeded);
}

void test_resync_window_expires() {
    WsQueue::Config cfg;
    cfg.limit_bytes = 100;
    cfg.resync_window = 50ms;
    WsQueue q([] {}, cfg);
    assert(q.push_text(Topic::Log, P(std::string(200, 'x'))) == WsQueue::Push::ResyncNeeded);
    std::this_thread::sleep_for(80ms);
    assert(q.push_text(Topic::Log, P(std::string(200, 'x'))) == WsQueue::Push::ResyncNeeded);
    assert(q.verdict() == WsQueue::Verdict::Ok);
}

void test_stall() {
    WsQueue::Config cfg;
    cfg.stall = 60ms;
    WsQueue q([] {}, cfg);
    std::this_thread::sleep_for(100ms);
    assert(q.verdict() == WsQueue::Verdict::Ok);  // idle queue never stalls
    q.push_text(Topic::Assistant, P(std::string(1000, 'a')));
    WsQueue::Chunk c;
    assert(q.next_chunk(c));
    std::this_thread::sleep_for(40ms);
    q.advance(10);  // progress resets the clock
    std::this_thread::sleep_for(40ms);
    assert(q.verdict() == WsQueue::Verdict::Ok);
    std::this_thread::sleep_for(60ms);
    assert(q.verdict() == WsQueue::Verdict::Stalled);
}

void test_pcm_ring() {
    WsQueue::Config cfg;
    cfg.pcm_slots = 4;
    cfg.pcm_slot_bytes = 64;
    WsQueue q([] {}, cfg);
    int16_t f[8];
    for (int i = 0; i < 6; ++i) {
        for (auto& x : f) x = static_cast<int16_t>(i);
        assert(q.push_pcm(f, 8));
    }
    assert(q.pcm_dropped() == 2);  // frames 0 and 1 (oldest whole frames) were overwritten
    // In flight: frame 2 is half written when more frames overwrite the ring.
    WsQueue::Chunk c;
    assert(q.next_chunk(c));
    std::string wire(reinterpret_cast<const char*>(c.data), c.len);
    q.advance(c.len);
    assert(q.next_chunk(c));
    wire.append(reinterpret_cast<const char*>(c.data), 5);
    q.advance(5);
    for (int i = 6; i < 12; ++i) {
        for (auto& x : f) x = static_cast<int16_t>(i);
        assert(q.push_pcm(f, 8));
    }
    wire += drain(q);
    const auto fr = parse_frames(wire);
    assert(!fr.empty() && fr[0].opcode == 0x02 && fr[0].payload.size() == 16);
    int16_t first;
    std::memcpy(&first, fr[0].payload.data(), 2);
    assert(first == 2);  // the in-flight frame is intact
    int16_t prev = 2;
    for (size_t i = 1; i < fr.size(); ++i) {
        int16_t v;
        std::memcpy(&v, fr[i].payload.data(), 2);
        assert(v > prev);  // order kept, oldest dropped
        prev = v;
    }
    assert(prev == 11);
    assert(!q.push_pcm(f, 100));  // larger than a slot: refused, not truncated
}

void test_wake_on_transition() {
    std::atomic<int> wakes{0};
    WsQueue q([&] { wakes++; });
    q.push_text(Topic::Assistant, P("a"));
    q.push_text(Topic::Assistant, P("b"));
    int16_t s[4] = {};
    q.push_pcm(s, 4);
    assert(wakes == 1);  // empty -> non-empty only
    drain(q);
    assert(wakes == 1);
    q.push_text(Topic::Status, P("s"));
    assert(wakes == 2);
    q.push_control(0x09, nullptr, 0);
    assert(wakes == 2);
}

void test_begin_close() {
    WsQueue q([] {});
    q.push_text(Topic::Assistant, P(std::string(300, 'a')));
    WsQueue::Chunk c;
    assert(q.next_chunk(c));
    std::string wire(reinterpret_cast<const char*>(c.data), c.len);
    q.advance(c.len);
    q.push_text(Topic::Assistant, P("pending"));
    q.push_text(Topic::Status, P("st"));
    q.begin_close(1008);
    assert(q.push_text(Topic::Assistant, P("late")) == WsQueue::Push::Closed);
    wire += drain(q);
    const auto fr = parse_frames(wire);
    assert(fr.size() == 2);  // the frame in flight completes, unsent events are discarded, then Close(1008)
    assert(fr[0].payload == std::string(300, 'a'));
    assert(fr[1].opcode == 0x08 && fr[1].payload == std::string("\x03\xF0", 2));
}

void test_stress() {
    WsQueue q([] {});
    std::atomic<bool> stop{false};
    std::atomic<uint64_t> status_sent{0};
    std::vector<std::thread> prod;
    for (int p = 0; p < 3; ++p) {
        prod.emplace_back([&, p] {
            for (int i = 0; !stop.load(); ++i) {
                const std::string body = std::string("m") + std::to_string(p) + ":" + std::to_string(i) + std::string(i % 300, '.');
                if (q.push_text(Topic::Assistant, P(body)) == WsQueue::Push::ResyncNeeded) q.apply_resync(P("snap"));
                if (i % 5 == 0) q.push_text(Topic::Status, P("st"));
                std::this_thread::yield();
            }
        });
    }
    prod.emplace_back([&] {
        int16_t f[320];
        std::memset(f, 1, sizeof(f));
        while (!stop.load()) {
            q.push_pcm(f, 320);
            std::this_thread::sleep_for(200us);
        }
    });
    std::string wire;
    const auto end = std::chrono::steady_clock::now() + 1500ms;
    WsQueue::Chunk c;
    while (std::chrono::steady_clock::now() < end) {
        while (q.next_chunk(c)) {
            const size_t n = std::min<size_t>(c.len, 13);  // many partial writes
            wire.append(reinterpret_cast<const char*>(c.data), n);
            q.advance(n);
        }
        std::this_thread::sleep_for(100us);
    }
    stop = true;
    for (auto& t : prod) t.join();
    wire += drain(q);
    const auto fr = parse_frames(wire);  // asserts the stream is whole frames only
    size_t pcm = 0, text = 0;
    for (const auto& f : fr) {
        if (f.opcode == 0x02) {
            assert(f.payload.size() == 640);
            ++pcm;
        } else {
            assert(f.opcode == 0x01 && !f.payload.empty());
            ++text;
        }
    }
    assert(pcm > 0 && text > 0);
    std::printf("ws_queue_test: stress frames text=%zu pcm=%zu pcm_dropped=%llu\n", text, pcm,
                static_cast<unsigned long long>(q.pcm_dropped()));
}

}  // namespace

int main() {
    test_header();
    test_partial_write_and_order();
    test_status_coalescing();
    test_overflow_resync_and_inflight_frame();
    test_resync_window_expires();
    test_stall();
    test_pcm_ring();
    test_wake_on_transition();
    test_begin_close();
    test_stress();
    std::puts("ws_queue_test: ok");
    return 0;
}
