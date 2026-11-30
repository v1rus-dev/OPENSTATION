#pragma once

#include <atomic>
#include <cstddef>
#include <cstdint>
#include <memory>
#include <type_traits>

namespace openstation::core {

// Bounded lock-free multi-producer / single-consumer ring (Vyukov bounded queue, one sequence word per slot).
// try_push never allocates and never blocks: a full ring makes it return false. pop() is for the single dispatcher
// thread; a slot claimed by a producer that has not published yet reads as "empty" until it does.
// T is a trivially copyable record of fixed size; the slot array is allocated once in the constructor.
template <typename T, size_t N>
class MpscRing {
    static_assert(N >= 2 && (N & (N - 1)) == 0, "N must be a power of two");
    static_assert(std::is_trivially_copyable_v<T>, "ring records are POD");

public:
    MpscRing() : slots_(new Slot[N]) {
        for (size_t i = 0; i < N; ++i) slots_[i].seq.store(i, std::memory_order_relaxed);
    }

    bool try_push(const T& v) {
        size_t pos = head_.load(std::memory_order_relaxed);
        for (;;) {
            Slot& s = slots_[pos & (N - 1)];
            const size_t seq = s.seq.load(std::memory_order_acquire);
            const intptr_t dif = static_cast<intptr_t>(seq) - static_cast<intptr_t>(pos);
            if (dif == 0) {
                if (head_.compare_exchange_weak(pos, pos + 1, std::memory_order_relaxed)) {
                    s.value = v;
                    s.seq.store(pos + 1, std::memory_order_release);
                    return true;
                }
            } else if (dif < 0) {
                return false;  // full: the consumer has not freed this slot yet
            } else {
                pos = head_.load(std::memory_order_relaxed);
            }
        }
    }

    // Single consumer only.
    bool pop(T& out) {
        Slot& s = slots_[tail_ & (N - 1)];
        const size_t seq = s.seq.load(std::memory_order_acquire);
        if (static_cast<intptr_t>(seq) - static_cast<intptr_t>(tail_ + 1) < 0) return false;
        out = s.value;
        s.seq.store(tail_ + N, std::memory_order_release);
        ++tail_;
        return true;
    }

    static constexpr size_t capacity() { return N; }

private:
    struct Slot {
        std::atomic<size_t> seq;
        T value;
    };
    std::unique_ptr<Slot[]> slots_;
    alignas(64) std::atomic<size_t> head_{0};
    alignas(64) size_t tail_ = 0;
};

}  // namespace openstation::core
