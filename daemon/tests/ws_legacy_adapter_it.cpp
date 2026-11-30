// Integration (real sockets): HttpWsServer + WsBusAdapter + EventBus -> legacy /ws (T-12a, AC-16 part, AC-15 PCM policy).
//  - every bus topic reaches the client as the byte-identical JSON recorded in daemon/tests/contract/ws-baseline;
//  - binary_audio (PCM, untriggerable in the emulator): host golden of the exact wire bytes, `want_audio` gating,
//    overflow of a client that stops reading (oldest whole frames dropped, framing intact, capture never blocked);
//  - the adapter subscribes to the bus only while a legacy client is connected (build_status_json gating, AC-15).
#include <algorithm>
#include <atomic>
#include <cassert>
#include <chrono>
#include <cstring>
#include <cstdio>
#include <fstream>
#include <sstream>
#include <thread>
#include <vector>

#include "core/event_bus.hpp"
#include "utils/json_min.hpp"
#include "web/http_ws_server.hpp"
#include "web/ws_bus_adapter.hpp"
#include "ws_test_client.hpp"

using namespace openstation;
using core::Topic;
using Clock = std::chrono::steady_clock;

namespace {

class NullRouter : public IRequestRouter {
public:
    RouteDecision on_headers(const HttpRequest&, const api::RequestMeta&) override { return {}; }
    HttpResponse on_body(const HttpRequest&, const api::RequestMeta&, RouteDecision&) override {
        return HttpResponse::json("{}");
    }
};

template <typename Pred>
bool wait_for(Pred p, int ms = 5000) {
    const auto dl = Clock::now() + std::chrono::milliseconds(ms);
    while (Clock::now() < dl) {
        if (p()) return true;
        std::this_thread::sleep_for(std::chrono::milliseconds(2));
    }
    return p();
}

json::Value load_sample(const std::string& file) {
    std::ifstream in(std::string(OPENSTATION_WS_BASELINE_DIR) + "/" + file);
    assert(in.good());
    std::stringstream ss;
    ss << in.rdbuf();
    json::Value root;
    assert(json::Parser::parse(ss.str(), root));
    const json::Value* s = root.get("sample");
    assert(s && s->is_obj());
    return *s;
}

struct Case {
    const char* file;
    Topic topic;
};

// Bus payload convention (see ws_bus_adapter.hpp): the topic's data JSON, without the legacy envelope.
std::string payload_of(Topic topic, const json::Value& msg) {
    switch (topic) {
        case Topic::Status:
        case Topic::Ota:
        case Topic::Weather: return msg.get("data")->dump(-1);
        case Topic::Log: return json::Value::escape(msg.get("line")->as_str());
        case Topic::Timers:
        case Topic::Alarms: {
            json::Value v = json::Value::make_obj();
            for (const auto& kv : msg.obj_val) {
                if (kv.first != "type") v[kv.first] = kv.second;
            }
            return v.dump(-1);
        }
        default: return msg.dump(-1);
    }
}

void test_baseline_golden(HttpWsServer& server, core::EventBus& bus) {
    const Case cases[] = {{"telemetry.json", Topic::Status},       {"ota.json", Topic::Ota},
                          {"log.json", Topic::Log},                {"weather_event.json", Topic::Weather},
                          {"timer_fired.json", Topic::Timers},     {"alarm_fired.json", Topic::Alarms},
                          {"assistant_event.state.json", Topic::Assistant},
                          {"assistant_event.error.json", Topic::Assistant}};
    WsTestClient cl;
    assert(cl.connect_to(server.port()));
    // main() keeps its own connected client alive during this test: wait for both, otherwise the event below can be
    // published before `cl` is registered and be lost (flaky under CPU load).
    assert(wait_for([&] { return server.ws_client_count() == 2; }));
    for (const Case& c : cases) {
        const json::Value msg = load_sample(c.file);
        const std::string expected = msg.dump(-1);
        const std::string payload = payload_of(c.topic, msg);
        assert(WsBusAdapter::legacy_message(c.topic, payload) == expected);  // pure mapping
        bus.publish_raw(c.topic, payload);
        WsTestFrame f;
        assert(cl.read_frame(f, 3000) == 1);
        if (f.opcode != 0x01 || f.payload != expected) {
            std::fprintf(stderr, "%s:\n want %s\n got  %s\n", c.file, expected.c_str(), f.payload.c_str());
            assert(false);
        }
    }
}

void test_pcm_golden_and_gating(HttpWsServer& server) {
    WsTestClient audio, plain;
    assert(audio.connect_to(server.port()) && plain.connect_to(server.port()));
    assert(wait_for([&] { return server.ws_client_count() == 2; }));
    int16_t pcm[320];
    for (int i = 0; i < 320; ++i) pcm[i] = static_cast<int16_t>(i * 3 - 100);

    // Nobody asked for audio yet: nothing is sent.
    server.broadcast_ws_audio(pcm, 320);
    WsTestFrame f;
    assert(audio.read_frame(f, 200) == 0);

    audio.send_text("{\"type\":\"mic_audio\",\"enabled\":true}");
    // The flag is set by the connection thread: retry until a frame arrives.
    bool got = false;
    for (int i = 0; i < 100 && !got; ++i) {
        server.broadcast_ws_audio(pcm, 320);
        got = audio.read_frame(f, 50) == 1;
    }
    assert(got);
    // Golden bytes: FIN|binary, 16-bit extended length 640, then the raw little-endian PCM.
    assert(f.opcode == 0x02 && f.payload.size() == 640);
    assert(std::memcmp(f.payload.data(), pcm, 640) == 0);
    {
        uint8_t hdr[10];
        const size_t hl = ws_encode_header(0x02, 640, hdr);
        const uint8_t golden[4] = {0x82, 0x7E, 0x02, 0x80};
        assert(hl == 4 && std::memcmp(hdr, golden, 4) == 0);
    }
    assert(plain.read_frame(f, 200) == 0);  // a client without want_audio never gets PCM

    audio.send_text("{\"type\":\"mic_audio\",\"enabled\":false}");
    std::this_thread::sleep_for(std::chrono::milliseconds(100));
    while (audio.read_frame(f, 50) == 1) {}  // drain frames queued before the flag flipped
    server.broadcast_ws_audio(pcm, 320);
    assert(audio.read_frame(f, 200) == 0);
}

void test_pcm_overflow_stalled_reader(HttpWsServer& server) {
    WsTestClient cl;
    assert(cl.connect_to(server.port(), 4096));  // tiny receive buffer: the server socket fills quickly
    assert(wait_for([&] { return server.ws_client_count() == 1; }));
    cl.send_text("{\"type\":\"mic_audio\",\"enabled\":true}");
    std::this_thread::sleep_for(std::chrono::milliseconds(200));

    int16_t pcm[320] = {};
    uint32_t sent = 0;
    double max_call_ms = 0;
    const auto end = Clock::now() + std::chrono::milliseconds(1000);  // the client does not read meanwhile (< 2 s stall)
    while (Clock::now() < end) {
        pcm[0] = static_cast<int16_t>(sent & 0x7FFF);
        pcm[1] = static_cast<int16_t>((sent >> 15) & 0x7FFF);
        const auto t0 = Clock::now();
        server.broadcast_ws_audio(pcm, 320);
        max_call_ms = std::max(max_call_ms, std::chrono::duration<double, std::milli>(Clock::now() - t0).count());
        ++sent;
        std::this_thread::sleep_for(std::chrono::microseconds(30));
    }
    assert(max_call_ms < 50);  // capture thread never waits for the slow client

    // Now read: every frame is whole (the parser would desync otherwise) and counters only go up.
    int64_t prev = -1;
    uint32_t got = 0;
    WsTestFrame f;
    while (cl.read_frame(f, 500) == 1) {
        if (f.opcode != 0x02) continue;
        assert(f.payload.size() == 640);
        int16_t a, b;
        std::memcpy(&a, f.payload.data(), 2);
        std::memcpy(&b, f.payload.data() + 2, 2);
        const int64_t idx = static_cast<int64_t>(a) | (static_cast<int64_t>(b) << 15);
        assert(idx > prev);
        prev = idx;
        ++got;
    }
    std::printf("ws_legacy_adapter_it: pcm sent=%u received=%u (%.0f%% dropped), max capture call %.2f ms\n", sent, got,
                100.0 * (sent - got) / sent, max_call_ms);
    assert(got > 0 && got < sent);  // the policy dropped whole frames instead of blocking
}

}  // namespace

int main() {
    core::EventBus bus;
    bus.start_dispatcher();
    HttpWsServer server;
    NullRouter router;
    server.set_event_bus(&bus);
    assert(server.start(0, &router, [](const std::string&) {}));

    // No legacy client -> no subscriber: the main loop would skip build_status_json().
    assert(bus.subscriber_count(Topic::Status) == 0);
    {
        WsTestClient c;
        assert(c.connect_to(server.port()));
        assert(wait_for([&] { return bus.subscriber_count(Topic::Status) == 1; }));
        test_baseline_golden(server, bus);
    }
    assert(wait_for([&] { return bus.subscriber_count(Topic::Status) == 0 && server.ws_client_count() == 0; }));

    test_pcm_golden_and_gating(server);
    assert(wait_for([&] { return server.ws_client_count() == 0; }));
    test_pcm_overflow_stalled_reader(server);

    server.stop();
    bus.stop_dispatcher();
    std::puts("ws_legacy_adapter_it: ok");
    return 0;
}
