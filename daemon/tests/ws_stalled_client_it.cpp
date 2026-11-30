// Integration (real sockets): AC-15. The real HttpWsServer + EventBus + WsBusAdapter on loopback, a synthetic "main
// loop" thread publishing `status` every 10 ms, 8 legacy clients of which one never reads.
//   - p99 of the main-loop iteration with clients <= p99 without clients + 5 ms;
//   - p99 of publish -> receipt of the 7 reading clients <= 300 ms;
//   - the stalled client is disconnected; a client whose queue overflows twice within 10 s gets Close(1008).
// Receipt time (client side) is an upper bound of the "send returned" instant of the spec, so it is the stricter check.
// Env: OPENSTATION_STALL_RUN_SECS (default 60, AC: >= 60), OPENSTATION_STALL_RUNS (default 1; the AC wants 5 with
// the p99 thresholds passing in >= 4 of them; every other check must pass in each run).
// Built with OPENSTATION_STALLED_IT_CORRECTNESS=1 under TSan: 20 s, no timing thresholds.
#include <algorithm>
#include <atomic>
#include <cassert>
#include <chrono>
#include <cstdio>
#include <cstdlib>
#include <memory>
#include <string>
#include <thread>
#include <vector>

#include "core/event_bus.hpp"
#include "web/http_ws_server.hpp"
#include "ws_test_client.hpp"

using namespace openstation;
using core::Topic;
using Clock = std::chrono::steady_clock;

#ifndef OPENSTATION_STALLED_IT_CORRECTNESS
#define OPENSTATION_STALLED_IT_CORRECTNESS 0
#endif

namespace {

class NullRouter : public IRequestRouter {
public:
    RouteDecision on_headers(const HttpRequest&, const api::RequestMeta&) override { return {}; }
    HttpResponse on_body(const HttpRequest&, const api::RequestMeta&, RouteDecision&) override {
        return HttpResponse::json("{}");
    }
};

int64_t now_ns() { return std::chrono::duration_cast<std::chrono::nanoseconds>(Clock::now().time_since_epoch()).count(); }

double pct(std::vector<double> v, double p) {
    if (v.empty()) return 0;
    std::sort(v.begin(), v.end());
    return v[std::min(v.size() - 1, static_cast<size_t>(p * static_cast<double>(v.size())))];
}

// Status payload ~8 KB (telemetry is a few KB): a client that stops reading fills its socket within seconds.
std::string status_payload(int64_t ts) {
    return "{\"ts\":" + std::to_string(ts) + ",\"pad\":\"" + std::string(8000, 'x') + "\"}";
}

// The synthetic main loop: one iteration = build the status payload + publish it, every 10 ms.
std::vector<double> run_main_loop(core::EventBus& bus, std::chrono::seconds dur) {
    std::vector<double> iter_ms;
    auto next = Clock::now();
    const auto end = next + dur;
    int i = 0;
    while (next < end) {
        const auto t0 = Clock::now();
        bus.publish_raw(Topic::Status, status_payload(now_ns()));
        if (++i % 10 == 0) bus.publish_raw(Topic::Assistant, "{\"type\":\"assistant_event\",\"kind\":\"state\"}");
        iter_ms.push_back(std::chrono::duration<double, std::milli>(Clock::now() - t0).count());
        next += std::chrono::milliseconds(10);
        std::this_thread::sleep_until(next);
    }
    return iter_ms;
}

struct RunResult {
    double base_p99 = 0, with_p99 = 0, lat_p99 = 0;
    size_t iterations = 0;
};

RunResult one_run(int run_secs) {
    RunResult r;
    {   // Baseline: the same loop with no client connected.
        core::EventBus bus;
        const auto base = run_main_loop(bus, std::chrono::seconds(std::min(run_secs, 10)));
        r.base_p99 = pct(base, 0.99);
    }

    core::EventBus bus;
    HttpWsServer server;
    NullRouter router;
    server.set_event_bus(&bus);
    assert(server.start(0, &router, [](const std::string&) {}));

    WsTestClient stalled;
    assert(stalled.connect_to(server.port(), 4096));  // never read
    std::vector<std::unique_ptr<WsTestClient>> readers;
    for (int i = 0; i < 7; ++i) {
        readers.push_back(std::make_unique<WsTestClient>());
        assert(readers.back()->connect_to(server.port()));
    }
    for (int i = 0; i < 2000 && server.ws_client_count() != 8; ++i) std::this_thread::sleep_for(std::chrono::milliseconds(1));
    assert(server.ws_client_count() == 8);

    std::atomic<bool> stop{false};
    std::vector<std::vector<double>> lat(7);
    std::vector<std::thread> rd;
    for (int i = 0; i < 7; ++i) {
        rd.emplace_back([&, i] {
            WsTestFrame f;
            while (!stop.load()) {
                const int rc = readers[static_cast<size_t>(i)]->read_frame(f, 100);
                if (rc < 0) break;
                if (rc == 0 || f.opcode != 0x01) continue;
                const size_t p = f.payload.find("\"ts\":");
                if (p == std::string::npos) continue;
                const int64_t ts = std::atoll(f.payload.c_str() + p + 5);
                lat[static_cast<size_t>(i)].push_back(static_cast<double>(now_ns() - ts) / 1e6);
            }
        });
    }

    const auto with = run_main_loop(bus, std::chrono::seconds(run_secs));
    r.iterations = with.size();
    r.with_p99 = pct(with, 0.99);

    // The stalled client must be gone by now (no write progress > 2 s), the 7 readers still connected.
    if (server.ws_client_count() != 7) std::fprintf(stderr, "ws_client_count=%zu, want 7\n", server.ws_client_count());
    assert(server.ws_client_count() == 7);
    {
        WsTestFrame f;
        int rc;
        const auto dl = Clock::now() + std::chrono::seconds(10);
        while ((rc = stalled.read_frame(f, 200)) >= 0 && Clock::now() < dl) {}  // drains its buffer, then EOF
        assert(rc < 0);
    }

    stop = true;
    for (auto& t : rd) t.join();
    std::vector<double> all;
    for (auto& v : lat) all.insert(all.end(), v.begin(), v.end());
    assert(!all.empty());
    r.lat_p99 = pct(all, 0.99);
    readers.clear();

    {   // Second resync within 10 s -> Close(1008): a client that stops reading while non-coalescing events pile up.
        WsTestClient storm;
        assert(storm.connect_to(server.port(), 4096));
        for (int i = 0; i < 2000 && server.ws_client_count() < 1; ++i) std::this_thread::sleep_for(std::chrono::milliseconds(1));
        const std::string ev = "{\"type\":\"assistant_event\",\"pad\":\"" + std::string(1000, 'y') + "\"}";
        bus.publish_raw(Topic::Status, status_payload(now_ns()));  // the snapshot a resync installs
        for (int i = 0; i < 20000; ++i) bus.publish_raw(Topic::Assistant, ev);  // ~20 MB: socket + 256 KB queue overflow twice
        WsTestFrame f, last;
        int rc;
        bool any = false;
        while ((rc = storm.read_frame(f, 2000)) == 1) {
            last = f;
            any = true;
        }
        assert(any && last.opcode == 0x08 && last.payload.size() == 2);
        assert(static_cast<uint8_t>(last.payload[0]) == 0x03 && static_cast<uint8_t>(last.payload[1]) == 0xF0);
    }
    server.stop();
    return r;
}

}  // namespace

int main() {
    const bool correctness = OPENSTATION_STALLED_IT_CORRECTNESS != 0;
    int run_secs = correctness ? 20 : 60;
    if (const char* e = std::getenv("OPENSTATION_STALL_RUN_SECS")) run_secs = std::max(1, std::atoi(e));
    int runs = 1;
    if (const char* e = std::getenv("OPENSTATION_STALL_RUNS")) runs = std::max(1, std::atoi(e));

    int iter_ok = 0, lat_ok = 0;
    for (int r = 0; r < runs; ++r) {
        const RunResult res = one_run(run_secs);
        const bool it = res.with_p99 <= res.base_p99 + 5.0;
        const bool lt = res.lat_p99 <= 300.0;
        iter_ok += it;
        lat_ok += lt;
        std::printf("run %d/%d: iterations=%zu iter_p99 base=%.3f ms with=%.3f ms (%s) | publish->recv p99=%.1f ms (%s)\n",
                    r + 1, runs, res.iterations, res.base_p99, res.with_p99, it ? "ok" : "OVER", res.lat_p99,
                    lt ? "ok" : "OVER");
        assert(res.iterations >= 300);
    }
    if (!correctness) {
        const int need = runs >= 5 ? 4 : runs;  // AC-15: >= 4 of 5 runs for the timing thresholds
        assert(iter_ok >= need);
        assert(lat_ok >= need);
    }
    std::puts("ws_stalled_client_it: ok");
    return 0;
}
