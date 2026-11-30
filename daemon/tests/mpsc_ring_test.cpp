// MpscRing (T-11, AC-14): capacity/full/empty semantics and 4 producers x 100 000 records (run under TSan too).
#include "core/mpsc_ring.hpp"

#include <atomic>
#include <cassert>
#include <cstdint>
#include <cstdio>
#include <thread>
#include <vector>

using openstation::core::MpscRing;

namespace {

struct Rec {
    uint32_t producer;
    uint32_t n;
};

void test_basic() {
    MpscRing<Rec, 8> r;
    Rec out{};
    assert(!r.pop(out));
    for (uint32_t i = 0; i < 8; ++i) assert(r.try_push({0, i}));
    assert(!r.try_push({0, 99}));  // full: false, nothing overwritten
    for (uint32_t i = 0; i < 8; ++i) {
        assert(r.pop(out));
        assert(out.n == i);
    }
    assert(!r.pop(out));
    for (int round = 0; round < 100; ++round) {  // wrap-around
        assert(r.try_push({1, static_cast<uint32_t>(round)}));
        assert(r.pop(out) && out.n == static_cast<uint32_t>(round));
    }
}

void test_mpsc() {
    constexpr uint32_t kProducers = 4, kPerProducer = 100000;
    MpscRing<Rec, 4096> r;
    std::atomic<uint64_t> rejected{0};
    std::atomic<int> done{0};
    std::vector<std::thread> prod;
    for (uint32_t p = 0; p < kProducers; ++p) {
        prod.emplace_back([&, p] {
            for (uint32_t n = 0; n < kPerProducer; ++n) {
                while (!r.try_push({p, n})) {  // full ring: retry (a real publisher would count a drop)
                    rejected.fetch_add(1, std::memory_order_relaxed);
                    std::this_thread::yield();
                }
            }
            done.fetch_add(1);
        });
    }
    uint32_t next[kProducers] = {};
    uint64_t total = 0;
    Rec x{};
    while (total < static_cast<uint64_t>(kProducers) * kPerProducer) {
        if (r.pop(x)) {
            assert(x.producer < kProducers);
            assert(x.n == next[x.producer]);  // per-producer FIFO, no loss, no duplicates
            ++next[x.producer];
            ++total;
        } else {
            std::this_thread::yield();
        }
    }
    for (auto& t : prod) t.join();
    assert(!r.pop(x));
    for (uint32_t p = 0; p < kProducers; ++p) assert(next[p] == kPerProducer);
    std::printf("mpsc_ring_test: ok (full-ring retries: %llu)\n", static_cast<unsigned long long>(rejected.load()));
}

}  // namespace

int main() {
    test_basic();
    test_mpsc();
    return 0;
}
